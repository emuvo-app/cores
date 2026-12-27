/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The emulator cores' option texts (names, explanations, values, categories) in the app's language.
 *
 * <p>The cores describe their options in English, and only some of them have a Russian text, none
 * a Kazakh one: the settings screens showed N64 / DS / SNES options in English in a Russian or
 * Kazakh app. The options are therefore always read in English (CoreOptions.language) and turned
 * into the app's language here, from Emuvo's own tables (assets/core_options_i18n/&lt;lang&gt;.json:
 * "texts": English → translation, "rules": regular expressions for counted values such as
 * "-3 days", "5 PM"; "keepRules": patterns of names that stay as they are, such as "SGB 1-A";
 * single names map to themselves in "texts"). A text that is not in the table stays as the core wrote it; the CI check
 * coreopts-i18n lists such texts so the table can be completed.
 */
public final class CoreOptionTexts {
	private static final String TAG = "CoreOptionTexts";

	private static String lang;
	/** Tests: use this table ("ru", "kk") whatever the app's language; null = the app's. */
	public static volatile String forceLanguage;
	private static Map<String, String> texts = new HashMap<>();
	private static final List<Pattern> rulePatterns = new ArrayList<>();
	private static final List<String> ruleTargets = new ArrayList<>();
	private static final List<Pattern> keepPatterns = new ArrayList<>();

	private CoreOptionTexts() {
	}

	/** The app's language as the tables name it, or "" for English / a language without a table. */
	public static String language(Context c) {
		if (forceLanguage != null) return forceLanguage;
		@SuppressWarnings("deprecation")
		Locale l = android.os.Build.VERSION.SDK_INT >= 24 ? c.getResources().getConfiguration().getLocales().get(0)
				: c.getResources().getConfiguration().locale;
		String code = l.getLanguage();
		// old ISO codes Android still reports (Hebrew, Indonesian)
		if (code.equals("iw")) code = "he";
		if (code.equals("in")) code = "id";
		if (code.equals("no")) code = "nb";
		if (code.equals("fil")) code = "tl"; // Filipino: its table has the older code
		if (code.equals("en") || code.isEmpty()) return "";
		// Chinese and Portuguese have a table per script / country (zh-CN, zh-TW, pt, pt-BR)
		if (code.equals("zh")) {
			String script = Build.VERSION.SDK_INT >= 21 ? l.getScript() : "";
			String country = l.getCountry();
			boolean trad = "Hant".equals(script) || country.equals("TW") || country.equals("HK") || country.equals("MO");
			code = trad ? "zh-TW" : "zh-CN";
		} else if (code.equals("pt")) {
			code = l.getCountry().equals("BR") ? "pt-BR" : "pt";
		}
		return hasTable(c, code) ? code : "";
	}

	private static final Map<String, Boolean> tables = new HashMap<>();

	/** Whether assets/core_options_i18n has a table for the language. */
	private static synchronized boolean hasTable(Context c, String code) {
		Boolean known = tables.get(code);
		if (known != null) return known;
		boolean has;
		try (InputStream in = c.getAssets().open("core_options_i18n/" + code + ".json")) {
			has = true;
		} catch (java.io.IOException e) {
			has = false;
		}
		tables.put(code, has);
		return has;
	}

	/** The text in the app's language; the text itself when there is no translation for it. */
	public static String t(Context c, String s) {
		if (s == null || s.isEmpty()) return s;
		load(c);
		if (texts.isEmpty() && rulePatterns.isEmpty()) return s;
		String key = s.trim();
		String v = texts.get(key);
		if (v != null) return v;
		for (int i = 0; i < rulePatterns.size(); i++) {
			Matcher m = rulePatterns.get(i).matcher(key);
			if (m.matches()) {
				String to = ruleTargets.get(i);
				// "@N": the text of group N, itself translated ("(GLN64) Dithering" → "Dithering" → ...)
				if (to.startsWith("@")) return t(c, m.group(Integer.parseInt(to.substring(1))));
				return m.replaceAll(to);
			}
		}
		return s;
	}

	/** Whether the text has a translation (for the CI check; true in English). */
	public static boolean known(Context c, String s) {
		load(c);
		if (lang.isEmpty() || s == null || s.trim().isEmpty()) return true;
		if (!t(c, s).equals(s) || !s.matches(".*[A-Za-z]{2}.*")) return true;
		String key = s.trim();
		if (texts.containsKey(key)) return true; // names that map to themselves (HQ2X, NTSC...)
		for (Pattern p : keepPatterns) if (p.matcher(key).matches()) return true;
		return false;
	}

	private static synchronized void load(Context c) {
		String want = language(c);
		if (want.equals(lang)) return;
		lang = want;
		texts = new HashMap<>();
		rulePatterns.clear();
		ruleTargets.clear();
		keepPatterns.clear();
		if (want.isEmpty()) return;
		try (InputStream in = c.getAssets().open("core_options_i18n/" + want + ".json")) {
			ByteArrayOutputStream b = new ByteArrayOutputStream();
			byte[] buf = new byte[65536];
			int n;
			while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
			JSONObject o = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
			JSONObject t = o.optJSONObject("texts");
			if (t != null) {
				for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) {
					String k = it.next();
					texts.put(k.trim(), t.getString(k));
				}
			}
			JSONArray r = o.optJSONArray("rules");
			if (r != null) {
				for (int i = 0; i < r.length(); i++) {
					JSONArray pair = r.getJSONArray(i);
					rulePatterns.add(Pattern.compile(pair.getString(0)));
					ruleTargets.add(pair.getString(1));
				}
			}
			JSONArray kr = o.optJSONArray("keepRules");
			if (kr != null) for (int i = 0; i < kr.length(); i++) keepPatterns.add(Pattern.compile(kr.getString(i)));
		} catch (Exception e) {
			Log.w(TAG, "table " + want, e);
		}
	}
}
