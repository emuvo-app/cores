/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 *
 * Reads the full option list of a libretro core without starting a game: loads the core, gives it
 * an environment callback that says "options v2 and this language are supported", and records what
 * the core sends (categories, descriptions, explanations, value names, defaults, hidden options).
 * Runs in a separate process (CoreProbeService): a core that misbehaves cannot take the app down.
 */
#include <dlfcn.h>
#include <jni.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>

#include "libretro.h"

#define TAG "MBProbe"

/* ------------------------------------------------------------------ small JSON builder */

typedef struct {
	char *s;
	size_t len, cap;
} buf_t;

static void put(buf_t *b, const char *t, size_t n) {
	if (b->len + n + 1 > b->cap) {
		size_t c = b->cap ? b->cap * 2 : 65536;
		while (c < b->len + n + 1) c *= 2;
		char *ns = realloc(b->s, c);
		if (!ns) return;
		b->s = ns;
		b->cap = c;
	}
	memcpy(b->s + b->len, t, n);
	b->len += n;
	b->s[b->len] = 0;
}

static void raw(buf_t *b, const char *t) {
	put(b, t, strlen(t));
}

static void str(buf_t *b, const char *t) {
	if (!t) {
		raw(b, "null");
		return;
	}
	raw(b, "\"");
	for (const unsigned char *p = (const unsigned char *) t; *p; p++) {
		char esc[8];
		switch (*p) {
			case '"': raw(b, "\\\""); break;
			case '\\': raw(b, "\\\\"); break;
			case '\n': raw(b, "\\n"); break;
			case '\r': break;
			case '\t': raw(b, " "); break;
			default:
				if (*p < 0x20) {
					snprintf(esc, sizeof esc, "\\u%04x", *p);
					raw(b, esc);
				} else {
					put(b, (const char *) p, 1);
				}
		}
	}
	raw(b, "\"");
}

/* ------------------------------------------------------------------ what the core sends */

static unsigned g_language;
static bool g_no_game;
static char g_dir[512];

static const struct retro_core_options_v2 *g_v2_us, *g_v2_local;
static const struct retro_core_option_definition *g_v1_us, *g_v1_local;
static const struct retro_variable *g_vars;

#define MAX_HIDDEN 512
static char *g_hidden[MAX_HIDDEN];
static bool g_hidden_flag[MAX_HIDDEN];
static int g_hidden_n;

static void capture(void);

static void probe_log(enum retro_log_level level, const char *fmt, ...) {
	(void) level;
	(void) fmt;
}

static bool environment(unsigned cmd, void *data) {
	switch (cmd & ~RETRO_ENVIRONMENT_EXPERIMENTAL) {
		case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
			if (data) *(unsigned *) data = 2;
			return true;
		case RETRO_ENVIRONMENT_GET_LANGUAGE:
			if (data) *(unsigned *) data = g_language;
			return true;
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
			g_v2_us = (const struct retro_core_options_v2 *) data;
			g_v2_local = NULL;
			if (g_v2_us) capture();
			return true;
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL: {
			const struct retro_core_options_v2_intl *i = data;
			if (i && i->us) {
				g_v2_us = i->us;
				g_v2_local = i->local;
				capture();
			}
			return true;
		}
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
			g_v1_us = (const struct retro_core_option_definition *) data;
			if (g_v1_us) capture();
			return true;
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL: {
			const struct retro_core_options_intl *i = data;
			if (i && i->us) {
				g_v1_us = i->us;
				g_v1_local = i->local;
				capture();
			}
			return true;
		}
		case RETRO_ENVIRONMENT_SET_VARIABLES:
			g_vars = (const struct retro_variable *) data;
			if (g_vars) capture();
			return true;
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY: {
			const struct retro_core_option_display *d = data;
			if (d && d->key) {
				for (int i = 0; i < g_hidden_n; i++) {
					if (strcmp(g_hidden[i], d->key) == 0) {
						g_hidden_flag[i] = !d->visible;
						return true;
					}
				}
				if (g_hidden_n < MAX_HIDDEN) {
					g_hidden[g_hidden_n] = strdup(d->key);
					g_hidden_flag[g_hidden_n++] = !d->visible;
				}
			}
			return true;
		}
		case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
			if (data) g_no_game = *(const bool *) data;
			return true;
		case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
			return true;
		case RETRO_ENVIRONMENT_GET_VARIABLE: {
			struct retro_variable *v = data;
			if (v) v->value = NULL;
			return false;
		}
		case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: {
			struct retro_log_callback *cb = data;
			if (cb) cb->log = probe_log;
			return true;
		}
		case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
		case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
		case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
			if (data) *(const char **) data = g_dir;
			return true;
		default:
			return false;
	}
}

/* the option structs may live on the core's stack: they are written out while the call lasts */
static buf_t g_out;
static void dump(buf_t *b);

static void capture(void) {
	g_out.len = 0;
	if (g_out.s) g_out.s[0] = 0;
	dump(&g_out);
	/* also on disk: a core that crashes right after this (e.g. in a thread started by its init)
	   still leaves its option list behind */
	char path[600];
	snprintf(path, sizeof path, "%s/probe.json", g_dir);
	FILE *f = fopen(path, "wb");
	if (f) {
		fwrite("{\"hidden\":[],", 1, 13, f);
		fwrite(g_out.s + 1, 1, g_out.len - 1, f);
		fclose(f);
	}
	g_v2_us = g_v2_local = NULL;
	g_v1_us = g_v1_local = NULL;
	g_vars = NULL;
}

/* translated text of a key/value, or NULL */
static const struct retro_core_option_v2_definition *v2_local(const char *key) {
	if (!g_v2_local || !g_v2_local->definitions) return NULL;
	for (const struct retro_core_option_v2_definition *d = g_v2_local->definitions; d->key; d++) {
		if (strcmp(d->key, key) == 0) return d;
	}
	return NULL;
}

static const struct retro_core_option_definition *v1_local(const char *key) {
	if (!g_v1_local) return NULL;
	for (const struct retro_core_option_definition *d = g_v1_local; d->key; d++) {
		if (strcmp(d->key, key) == 0) return d;
	}
	return NULL;
}

static const char *label_in(const struct retro_core_option_value *vals, const char *value) {
	if (!vals) return NULL;
	for (int i = 0; i < RETRO_NUM_CORE_OPTION_VALUES_MAX && vals[i].value; i++) {
		if (strcmp(vals[i].value, value) == 0) return vals[i].label;
	}
	return NULL;
}

static const char *pick(const char *local, const char *us) {
	return local && *local ? local : us;
}

static void values_json(buf_t *b, const struct retro_core_option_value *vals,
                        const struct retro_core_option_value *local_vals) {
	raw(b, "[");
	for (int i = 0; i < RETRO_NUM_CORE_OPTION_VALUES_MAX && vals[i].value; i++) {
		if (i) raw(b, ",");
		raw(b, "{\"v\":");
		str(b, vals[i].value);
		raw(b, ",\"l\":");
		str(b, pick(label_in(local_vals, vals[i].value), vals[i].label));
		raw(b, "}");
	}
	raw(b, "]");
}

static void dump(buf_t *b) {
	raw(b, "{\"format\":");
	if (g_v2_us) {
		raw(b, "\"v2\",\"categories\":[");
		int n = 0;
		if (g_v2_us->categories) {
			for (const struct retro_core_option_v2_category *c = g_v2_us->categories; c->key; c++) {
				const struct retro_core_option_v2_category *lc = NULL;
				if (g_v2_local && g_v2_local->categories) {
					for (const struct retro_core_option_v2_category *x = g_v2_local->categories; x->key; x++) {
						if (strcmp(x->key, c->key) == 0) lc = x;
					}
				}
				if (n++) raw(b, ",");
				raw(b, "{\"key\":");
				str(b, c->key);
				raw(b, ",\"desc\":");
				str(b, pick(lc ? lc->desc : NULL, c->desc));
				raw(b, ",\"info\":");
				str(b, pick(lc ? lc->info : NULL, c->info));
				raw(b, "}");
			}
		}
		raw(b, "],\"options\":[");
		n = 0;
		for (const struct retro_core_option_v2_definition *d = g_v2_us->definitions; d && d->key; d++) {
			const struct retro_core_option_v2_definition *l = v2_local(d->key);
			bool cat = d->category_key && *d->category_key;
			const char *desc = cat ? pick(l ? l->desc_categorized : NULL, pick(d->desc_categorized, NULL)) : NULL;
			if (!desc) desc = pick(l ? l->desc : NULL, d->desc);
			const char *info = cat ? pick(l ? l->info_categorized : NULL, pick(d->info_categorized, NULL)) : NULL;
			if (!info) info = pick(l ? l->info : NULL, d->info);
			if (n++) raw(b, ",");
			raw(b, "{\"key\":");
			str(b, d->key);
			raw(b, ",\"desc\":");
			str(b, desc);
			raw(b, ",\"info\":");
			str(b, info);
			raw(b, ",\"category\":");
			str(b, cat ? d->category_key : NULL);
			raw(b, ",\"default\":");
			str(b, d->default_value);
			raw(b, ",\"hidden\":");
			raw(b, "false");
			raw(b, ",\"values\":");
			values_json(b, d->values, l ? l->values : NULL);
			raw(b, "}");
		}
		raw(b, "]}");
	} else if (g_v1_us) {
		raw(b, "\"v1\",\"categories\":[],\"options\":[");
		int n = 0;
		for (const struct retro_core_option_definition *d = g_v1_us; d->key; d++) {
			const struct retro_core_option_definition *l = v1_local(d->key);
			if (n++) raw(b, ",");
			raw(b, "{\"key\":");
			str(b, d->key);
			raw(b, ",\"desc\":");
			str(b, pick(l ? l->desc : NULL, d->desc));
			raw(b, ",\"info\":");
			str(b, pick(l ? l->info : NULL, d->info));
			raw(b, ",\"category\":null,\"default\":");
			str(b, d->default_value);
			raw(b, ",\"hidden\":");
			raw(b, "false");
			raw(b, ",\"values\":");
			values_json(b, d->values, l ? l->values : NULL);
			raw(b, "}");
		}
		raw(b, "]}");
	} else if (g_vars) {
		/* oldest form: "Description; value1|value2|..." */
		raw(b, "\"variables\",\"categories\":[],\"options\":[");
		int n = 0;
		for (const struct retro_variable *v = g_vars; v->key; v++) {
			const char *semi = v->value ? strchr(v->value, ';') : NULL;
			if (!semi) continue;
			char desc[256];
			size_t dl = (size_t) (semi - v->value);
			if (dl >= sizeof desc) dl = sizeof desc - 1;
			memcpy(desc, v->value, dl);
			desc[dl] = 0;
			if (n++) raw(b, ",");
			raw(b, "{\"key\":");
			str(b, v->key);
			raw(b, ",\"desc\":");
			str(b, desc);
			raw(b, ",\"info\":null,\"category\":null,\"default\":null,\"hidden\":false");
			raw(b, ",\"values\":[");
			const char *p = semi + 1;
			while (*p == ' ') p++;
			int k = 0;
			while (*p) {
				const char *e = strchr(p, '|');
				size_t len = e ? (size_t) (e - p) : strlen(p);
				char val[256];
				if (len >= sizeof val) len = sizeof val - 1;
				memcpy(val, p, len);
				val[len] = 0;
				if (k++) raw(b, ",");
				raw(b, "{\"v\":");
				str(b, val);
				raw(b, ",\"l\":null}");
				if (!e) break;
				p = e + 1;
			}
			raw(b, "]}");
		}
		raw(b, "]}");
	} else {
		raw(b, "\"none\",\"categories\":[],\"options\":[]}");
	}
}

/* UTF-8 bytes (not a Java string: JNI's modified UTF-8 would reject some characters) */
static jbyteArray result(JNIEnv *env) {
	if (!g_out.s || !g_out.len) return NULL;
	buf_t b = {0};
	raw(&b, "{\"hidden\":[");
	int n = 0;
	for (int i = 0; i < g_hidden_n; i++) {
		if (!g_hidden_flag[i]) continue;
		if (n++) raw(&b, ",");
		str(&b, g_hidden[i]);
	}
	raw(&b, "],");
	raw(&b, g_out.s + 1); /* the captured object without its "{" */
	jbyteArray r = (*env)->NewByteArray(env, (jsize) b.len);
	if (r && b.len) (*env)->SetByteArrayRegion(env, r, 0, (jsize) b.len, (const jbyte *) b.s);
	free(b.s);
	return r;
}

JNIEXPORT jbyteArray JNICALL
Java_app_emuvo_retro_CoreProbeService_probe(JNIEnv *env, jclass cls, jstring jpath,
                                                              jint language, jstring jdir) {
	(void) cls;
	const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
	const char *dir = (*env)->GetStringUTFChars(env, jdir, NULL);
	strncpy(g_dir, dir, sizeof g_dir - 1);
	/* fresh state, also if the process is reused for the next core */
	g_out.len = 0;
	if (g_out.s) g_out.s[0] = 0;
	g_v2_us = g_v2_local = NULL;
	g_v1_us = g_v1_local = NULL;
	g_vars = NULL;
	g_hidden_n = 0;
	g_no_game = false;
	g_language = (unsigned) language;
	(*env)->ReleaseStringUTFChars(env, jdir, dir);

	void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
	(*env)->ReleaseStringUTFChars(env, jpath, path);
	if (!h) {
		__android_log_print(ANDROID_LOG_WARN, TAG, "dlopen: %s", dlerror());
		return NULL;
	}
	void (*set_env)(retro_environment_t) = (void (*)(retro_environment_t)) dlsym(h, "retro_set_environment");
	void (*init)(void) = (void (*)(void)) dlsym(h, "retro_init");
	if (!set_env) return NULL;
	set_env(environment);
	if (!g_out.len && init) {
		/* some cores announce their options only when initialised */
		init();
		if (!g_out.len && g_no_game) {
			/* ... or when content is loaded (melonDS DS): cores that can start without a game
			   are started that way; the list is captured during the call */
			bool (*load)(const struct retro_game_info *) =
					(bool (*)(const struct retro_game_info *)) dlsym(h, "retro_load_game");
			if (load) load(NULL);
		}
		return result(env); /* no deinit: the probe process ends right after this */
	}
	jbyteArray r = result(env);
	/* the core stays loaded: the probe process ends right after this */
	return r;
}
