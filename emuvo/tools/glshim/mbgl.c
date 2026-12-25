/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 *
 * libmbgl.so: puts the OpenGL state in order around the moment LibretroDroid (0.14) draws the
 * picture of a core that renders with OpenGL (Dreamcast, GameCube/Wii, PS2, N64).
 *
 * LibretroDroid draws the core's framebuffer to the screen inside the core's video_refresh call
 * (FramebufferRenderer::rendersInVideoCallback), with client-side vertex arrays and without
 * resetting what the core left set. A vertex array object or GL_ARRAY_BUFFER still bound (Flycast,
 * Dolphin, Play!), a scissor box, blending, culling, depth/stencil test or a color mask make that
 * draw fail: the game runs (sound, frames) behind a black screen.
 *
 * The game screen gives LibretroDroid this library as the "core". It loads the real core (path in
 * MB_REAL_CORE, set by GlShim.java) and forwards every retro_* call; only video_refresh with a
 * hardware frame is wrapped: the core's state is kept, LibretroDroid's defaults set, its draw
 * runs, and the core's state is put back exactly as it was.
 *
 * It is also the link between two phones for cores that emulate consoles linked together (the
 * DS's wireless in melonDS DS, the GBA's link cable in gpSP): the core's netpacket interface
 * (RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE, which LibretroDroid does not have) is kept here and
 * its packets go over a TCP socket to the other phone (GlShim.linkStart: this phone 0 = host,
 * 1 = guest), each one framed by its length.
 *
 * And it carries three of the console settings LibretroDroid has no way for (Settings v2, owner's
 * brief 2026-11-29; GlShim.setPlay before the game loads):
 *  - screen format «На весь экран»: the picture's aspect given to LibretroDroid is the screen's
 *    (retro_get_system_av_info, SET_GEOMETRY / SET_SYSTEM_AV_INFO), so it fills the screen;
 *  - game volume 0-100 %: the core's sound samples scaled on their way to LibretroDroid;
 *  - game speed 50-200 %: the fps and the sound rate the core reports are scaled together, so
 *    LibretroDroid paces the game at that speed and plays its sound at that rate (the pitch
 *    follows, as a console's own slow motion would).
 *
 * Package C+D (2026-12-07): the keyboard and the mouse of home computers (C64, Amiga, ZX Spectrum),
 * which LibretroDroid 0.14 does not pass on (joypad, analog and pointer only). Emuvo's on-screen
 * keyboard and virtual mouse (KeyboardView / MouseLayer) send their events here (GlShim.key,
 * GlShim.mouse); they are queued under a lock and handed to the core on its own thread when it
 * polls input: RETRO_DEVICE_KEYBOARD answered for any port (Fuse also reads the keyboard on port 2),
 * the core's keyboard callback (RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK) called, RETRO_DEVICE_MOUSE
 * answered on port 0 with the movement since the last poll and the buttons held. A key pressed and
 * released between two polls is still seen: one change per key per poll.
 *
 * Network play in lockstep (owner, 2026-12-11 23:20: no jumps, as little delay and stalling as possible): both
 * phones run the same game from the same state and every frame with the same buttons. Each phone reads its own
 * player's buttons from LibretroDroid at the start of a frame, sends them for the frame D frames later (the input
 * delay, chosen by the game phone from the network's round trip) and answers the core's input questions for the
 * two players from the buttons of this frame — its own and the other phone's. A frame starts only when the other
 * phone's buttons for it have come (usually long before: D frames of margin). The core's RAM checksum is compared
 * every 2 s; a difference is reported to Java (GlShim.netLockState), which has the game phone send its state again.
 * See GlShim.netLockStart. The game phone is player 1 (port 0), the other phone player 2 (port 1).
 *
 * Stream sound (owner, 2026-12-11 23:12): while the game's picture goes to a second phone, its sound goes with it.
 * The core's samples (before the game volume: the other phone has its own) are copied into a ring here as they
 * reach LibretroDroid (GlShim.audioTap); the stream reads them (GlShim.audioRead) and sends them on. Off: nothing
 * is copied.
 */
#include <dlfcn.h>
#include <stdarg.h>
#include <math.h>
#include <errno.h>
#include <pthread.h>
#include <sys/socket.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <GLES3/gl3.h>
#include <EGL/egl.h>
#include <jni.h>
#include <android/log.h>
#include "libretro.h"

#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, "MBTEST", __VA_ARGS__)
static int dbg_on; /* debug builds (GlShim.nativeSetCore with debug); declared first: used by the sound level and the log */
#define EXPORT __attribute__((visibility("default")))

/* ---------------------------------------------------------------- real core */

static void *core;
static char core_path[1024];
#define F(ret, name, args) static ret (*p_##name) args;
F(void, retro_set_environment, (retro_environment_t))
F(void, retro_set_video_refresh, (retro_video_refresh_t))
F(void, retro_set_audio_sample, (retro_audio_sample_t))
F(void, retro_set_audio_sample_batch, (retro_audio_sample_batch_t))
F(void, retro_set_input_poll, (retro_input_poll_t))
F(void, retro_set_input_state, (retro_input_state_t))
F(void, retro_init, (void))
F(void, retro_deinit, (void))
F(unsigned, retro_api_version, (void))
F(void, retro_get_system_info, (struct retro_system_info *))
F(void, retro_get_system_av_info, (struct retro_system_av_info *))
F(void, retro_set_controller_port_device, (unsigned, unsigned))
F(void, retro_reset, (void))
F(void, retro_run, (void))
F(size_t, retro_serialize_size, (void))
F(bool, retro_serialize, (void *, size_t))
F(bool, retro_unserialize, (const void *, size_t))
F(void, retro_cheat_reset, (void))
F(void, retro_cheat_set, (unsigned, bool, const char *))
F(bool, retro_load_game, (const struct retro_game_info *))
F(bool, retro_load_game_special, (unsigned, const struct retro_game_info *, size_t))
F(void, retro_unload_game, (void))
F(unsigned, retro_get_region, (void))
F(void *, retro_get_memory_data, (unsigned))
F(size_t, retro_get_memory_size, (unsigned))
#undef F

#define ALL(X) X(retro_set_environment) X(retro_set_video_refresh) X(retro_set_audio_sample) \
    X(retro_set_audio_sample_batch) X(retro_set_input_poll) X(retro_set_input_state) X(retro_init) \
    X(retro_deinit) X(retro_api_version) X(retro_get_system_info) X(retro_get_system_av_info) \
    X(retro_set_controller_port_device) X(retro_reset) X(retro_run) X(retro_serialize_size) \
    X(retro_serialize) X(retro_unserialize) X(retro_cheat_reset) X(retro_cheat_set) X(retro_load_game) \
    X(retro_load_game_special) X(retro_unload_game) X(retro_get_region) X(retro_get_memory_data) \
    X(retro_get_memory_size)

static int load_core(void) {
    const char *path = getenv("MB_REAL_CORE");
    if (core && (!path || strcmp(path, core_path) == 0)) return 1;
    if (!path) return 0;
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) {
        LOGD("glshim: cannot load %s: %s", path, dlerror());
        return 0;
    }
    core = h;
    snprintf(core_path, sizeof core_path, "%s", path);
#define L(name) *(void **) &p_##name = dlsym(core, #name);
    ALL(L)
#undef L
    LOGD("glshim: core %s", path);
    return 1;
}

/* the game ended: the real core is unloaded, so the next game starts on a fresh core (cores of
 * these systems cannot start a second game in the same loaded library) */
static void unload_core(void) {
    if (!core) return;
    dlclose(core);
    core = NULL;
    core_path[0] = 0;
#define N(name) p_##name = NULL;
    ALL(N)
#undef N
}

/* ---------------------------------------------------------------- GL state */

#define UNITS 4
typedef struct {
    GLint vao, abuf, prog, active, tex[UNITS], samp[UNITS], fb_draw, fb_read, vp[4], unpack;
    GLboolean scissor, blend, cull, stencil, depth, discard, dither, cmask[4];
} Keep;

static int hw;          /* the core asked for an OpenGL context */
static int logged;

static void keep_and_reset(Keep *K) {
    glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &K->vao);
    glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &K->abuf);
    glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING, &K->unpack);
    glGetIntegerv(GL_CURRENT_PROGRAM, &K->prog);
    glGetIntegerv(GL_ACTIVE_TEXTURE, &K->active);
    for (int i = 0; i < UNITS; i++) {
        glActiveTexture(GL_TEXTURE0 + i);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &K->tex[i]);
        glGetIntegerv(GL_SAMPLER_BINDING, &K->samp[i]);
    }
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &K->fb_draw);
    glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &K->fb_read);
    glGetIntegerv(GL_VIEWPORT, K->vp);
    glGetBooleanv(GL_COLOR_WRITEMASK, K->cmask);
    K->scissor = glIsEnabled(GL_SCISSOR_TEST);
    K->blend = glIsEnabled(GL_BLEND);
    K->cull = glIsEnabled(GL_CULL_FACE);
    K->stencil = glIsEnabled(GL_STENCIL_TEST);
    K->depth = glIsEnabled(GL_DEPTH_TEST);
    K->discard = glIsEnabled(GL_RASTERIZER_DISCARD);
    K->dither = glIsEnabled(GL_DITHER);
    if (!logged) {
        logged = 1;
        LOGD("glshim: core state at the picture: vao %d buffer %d program %d scissor %d blend %d cull %d "
             "stencil %d depth %d discard %d mask %d%d%d%d fb %d",
             K->vao, K->abuf, K->prog, K->scissor, K->blend, K->cull, K->stencil, K->depth, K->discard,
             K->cmask[0], K->cmask[1], K->cmask[2], K->cmask[3], K->fb_draw);
    }
    /* what LibretroDroid's drawing expects (a fresh context) */
    glBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
    for (int i = 0; i < UNITS; i++) glBindSampler(i, 0);
    glActiveTexture(GL_TEXTURE0);
    glDisable(GL_SCISSOR_TEST); glDisable(GL_BLEND); glDisable(GL_CULL_FACE);
    glDisable(GL_STENCIL_TEST); glDisable(GL_DEPTH_TEST); glDisable(GL_RASTERIZER_DISCARD);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
}

static void give_back(const Keep *K) {
    glBindVertexArray((GLuint) K->vao);
    glBindBuffer(GL_ARRAY_BUFFER, (GLuint) K->abuf);
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER, (GLuint) K->unpack);
    glUseProgram((GLuint) K->prog);
    for (int i = 0; i < UNITS; i++) {
        glActiveTexture(GL_TEXTURE0 + i);
        glBindTexture(GL_TEXTURE_2D, (GLuint) K->tex[i]);
        glBindSampler(i, (GLuint) K->samp[i]);
    }
    glActiveTexture((GLenum) K->active);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, (GLuint) K->fb_draw);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, (GLuint) K->fb_read);
    glViewport(K->vp[0], K->vp[1], K->vp[2], K->vp[3]);
    glColorMask(K->cmask[0], K->cmask[1], K->cmask[2], K->cmask[3]);
#define SET(cap, on) do { if (on) glEnable(cap); else glDisable(cap); } while (0)
    SET(GL_SCISSOR_TEST, K->scissor); SET(GL_BLEND, K->blend); SET(GL_CULL_FACE, K->cull);
    SET(GL_STENCIL_TEST, K->stencil); SET(GL_DEPTH_TEST, K->depth); SET(GL_RASTERIZER_DISCARD, K->discard);
    SET(GL_DITHER, K->dither);
#undef SET
}

/* ---------------------------------------------------------------- callbacks */

static retro_environment_t f_env;
static retro_video_refresh_t f_video;

/* ---------------------------------------------------------------- play settings (GlShim.setPlay) */

/* > 0: the picture's aspect given to LibretroDroid; 0: the core's; -1: square pixels (the frame's
 * width / height). It can change while the game runs (rotation, the pause menu): the next
 * retro_run tells LibretroDroid the core's geometry again with it (SET_GEOMETRY), which makes
 * LibretroDroid take the aspect again. */
static volatile float play_aspect;
static volatile int play_aspect_dirty;
/* the core's own geometry, as it last reported it (before any change here) */
static struct retro_game_geometry core_geom;

static float effective_aspect(void) {
    float a = play_aspect;
    if (a > 0) return a;
    if (a < 0 && core_geom.base_width && core_geom.base_height)
        return (float) core_geom.base_width / core_geom.base_height;
    if (core_geom.aspect_ratio > 0) return core_geom.aspect_ratio;
    if (core_geom.base_width && core_geom.base_height) return (float) core_geom.base_width / core_geom.base_height;
    return 0;
}
static volatile float play_gain = 1.0f; /* game volume */
static double play_speed = 1.0; /* game speed, read when the game loads */

static void play_av(struct retro_system_av_info *i) {
    core_geom = i->geometry;
    if (play_aspect != 0) i->geometry.aspect_ratio = effective_aspect();
    /* libretro: an aspect <= 0 means width / height. LibretroDroid 0.14 only replaces one < 0, so
     * with 0 (Gearsystem's "1:1 PAR", package A) it drew the picture 0 high: a black screen while
     * the game ran. Cores that give an aspect (every one before package A) are not touched. */
    else if (i->geometry.aspect_ratio <= 0 && i->geometry.base_width && i->geometry.base_height)
        i->geometry.aspect_ratio = (float) i->geometry.base_width / i->geometry.base_height;
    /* slower only: faster is more core frames per screen frame (RetroGameActivity), since the
     * screen's 60 Hz caps the frames (phone run 1130-0330) */
    if (play_speed > 0.2 && play_speed < 0.99) {
        i->timing.fps *= play_speed;
        i->timing.sample_rate *= play_speed;
    }
}

static retro_audio_sample_t f_sample;
static retro_audio_sample_batch_t f_batch;

static int16_t scaled(int16_t v, float g) {
    float f = v * g;
    return (int16_t) (f > 32767.f ? 32767.f : f < -32768.f ? -32768.f : f);
}

/* package C+D completion: the game's sound measured as it goes to the frontend (sum of squares of the
 * left channel and the sample count since the last "runs" line), so a test can tell sound from silence
 * without a microphone: "glshim: audio rms N" */
static double au_sq;
static unsigned long au_n;
static inline void au_add(const int16_t *lr, size_t frames) {
    for (size_t k = 0; k < frames; k += 4) { double v = lr[k * 2]; au_sq += v * v; au_n++; }
}

/* rollback: frames run again quietly (no picture, no sound) to correct a guess; see network play below */
static volatile int rb_quiet;

/* ---------------------------------------------------------------- stream sound (tap) */

#define TAP_FRAMES 16384               /* stereo frames, about 0.35 s at 48 kHz (a power of 2) */
static int16_t tap_buf[TAP_FRAMES * 2];
static volatile unsigned tap_w, tap_r; /* frames written / read (wrap around), one writer, one reader */
static volatile int tap_on;
static volatile double tap_rate;       /* the core's sound rate as LibretroDroid is told (speed included) */

static inline void tap_add(const int16_t *lr, size_t frames) {
    if (!tap_on || !lr) return;
    unsigned w = tap_w;
    for (size_t k = 0; k < frames; k++) {
        unsigned i = (w + (unsigned) k) & (TAP_FRAMES - 1);
        tap_buf[i * 2] = lr[k * 2];
        tap_buf[i * 2 + 1] = lr[k * 2 + 1];
    }
    __atomic_store_n(&tap_w, w + (unsigned) frames, __ATOMIC_RELEASE);
}

/* (owner 2026-12-22 «кейбіреулерінде дауыс шықпайды») what LibretroDroid is given, after the game volume (debug builds,
 * tools/ci/audio_test.sh): "glshim: audio out rms R (F frames to LibretroDroid, S of them one by one)" every ~5 s.
 * The "audio rms" line above measures the core's samples; this one what reaches the speaker's side. */
static double out_sq;
static unsigned long out_n, out_frames, au_single;

/* the samples to LibretroDroid's batch callback (the only one it plays), scaled by the game volume */
static size_t out_batch(const int16_t *data, size_t frames) {
    float g = play_gain;
    if (dbg_on && data) {
        for (size_t k = 0; k < frames; k += 4) { double v = data[k * 2] * (double) (g > 0.999f ? 1.f : g); out_sq += v * v; out_n++; }
        out_frames += frames;
    }
    if (g > 0.999f || !data) return f_batch(data, frames);
    static int16_t buf[4096 * 2];
    size_t done = 0;
    while (done < frames) {
        size_t n = frames - done;
        if (n > 4096) n = 4096;
        for (size_t k = 0; k < n * 2; k++) buf[k] = scaled(data[done * 2 + k], g);
        f_batch(buf, n);
        done += n;
    }
    return frames;
}

static size_t batch_cb(const int16_t *data, size_t frames) {
    if (rb_quiet) return frames;
    if (dbg_on && data) au_add(data, frames);
    if (tap_on && data) tap_add(data, frames);
    return out_batch(data, frames);
}

/* (owner 2026-12-22 «кейбіреулерінде дауыс шықпайды») A core that gives its sound one sample at a time
 * (retro_audio_sample) played nothing: LibretroDroid 0.14 takes only retro_audio_sample_batch (its
 * callback_audio_sample logs an error and drops the sample). Intellivision (FreeIntv), Macintosh (Mini vMac) and
 * the Dreamcast VMU (VeMUlator) use it, as Uzem did before tools/cores/uzem/audio-batch.py. Their samples are
 * collected here and handed on as one batch after each core frame (or when the buffer is full): every core sounds,
 * whichever of the two callbacks it uses. */
#define SB_FRAMES 2048
static int16_t sb_buf[SB_FRAMES * 2];
static size_t sb_n;

static void sample_flush(void) {
    size_t n = sb_n;
    sb_n = 0;
    if (n && f_batch) out_batch(sb_buf, n);
}

static void sample_cb(int16_t l, int16_t r) {
    if (rb_quiet) return;
    if (dbg_on) { au_sq += (double) l * l; au_n++; au_single++; }
    if (tap_on) { int16_t lr[2] = {l, r}; tap_add(lr, 1); }
    if (!f_batch) { /* (a frontend without the batch callback: as before) */
        float g = play_gain;
        if (g > 0.999f) { f_sample(l, r); return; }
        f_sample(scaled(l, g), scaled(r, g));
        return;
    }
    sb_buf[sb_n * 2] = l;
    sb_buf[sb_n * 2 + 1] = r;
    if (++sb_n == SB_FRAMES) sample_flush();
}

/* Speed guard. LibretroDroid 0.14 calls retro_run once per screen refresh when the core's fps
 * (retro_get_system_av_info) is close to the screen's rate as Android reported it when the game
 * started, else on its own timer at that fps. Two cases ran games too fast:
 *  - a core changing its fps later (RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO, which LibretroDroid
 *    ignores): Flycast's PAL games ask for 50 fps and ran at 59.94 (1.2x, crackling sound);
 *  - a screen that refreshes faster than reported (60 Hz at the start, 90/120 Hz later): 1.5-2x.
 * The guard measures how often retro_run comes; when that is more than 4% above the fps the core
 * asked for, runs are left out so the game keeps its own speed (the last picture is shown again;
 * no emulation and no sound for that refresh). Normal play (the rates agree) is not touched. */
static double base_fps, core_fps, tokens;
/* runs per screen frame the app asked for (fast-forward, «Скорость игры» above 100 %): the guard
 * lets that many through (it took the 2x away before: phone run 1130-0330) */
static volatile double run_mult = 1.0;
/* the slow-down button (UI-45): below 1 a run is left out now and then (0.5: every 2nd screen
 * frame runs the core), the last picture shown again; the app mutes the sound meanwhile */
static volatile double slow_mult = 1.0;
static double slow_acc;
static unsigned long real_runs, win_runs; static unsigned win_n;
static unsigned last_w, last_h;
static size_t last_pitch;
static int have_frame, governing;
static double win_start, last_call, prev_t;
static unsigned win_calls;

static double now_s(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

/* ---------------------------------------------------------------- link (netpacket) */

static struct retro_netpacket_callback np;  /* the core's, copied (it may pass a stack value) */
static int np_have;
/* (owner, 2026-12-13: as many consoles as the original links — GBA's link cable 4, the DS's wireless up to 16) the
 * host holds a socket to each guest (guest i: client id i+1), a guest one to the host; the core's packets go by the
 * netpacket rules: a guest's always to the host, the host's to one guest or to all (RETRO_NETPACKET_BROADCAST) */
#define LINK_MAX 16
static volatile int link_n, link_id, link_pending, link_stop, link_state; /* state: 0 off, 1 on, 2 ended */
static int link_fd[LINK_MAX] = {-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1};
static int link_started;
static unsigned char *rx[LINK_MAX];
static size_t rx_len[LINK_MAX], rx_cap[LINK_MAX];
static unsigned long link_sent, link_got;

static void link_close_one(int i) {
    if (link_fd[i] >= 0) { close(link_fd[i]); link_fd[i] = -1; }
    rx_len[i] = 0;
}

static void link_close(const char *why) {
    for (int i = 0; i < LINK_MAX; i++) link_close_one(i);
    link_n = 0;
    if (link_started) {
        link_started = 0;
        if (np.stop) np.stop();
        LOGD("glshim: link ended (%s): sent %lu, got %lu", why, link_sent, link_got);
    }
    link_state = 2;
}

/* a guest's socket broke (host): that console is gone, the others play on; the host's (guest): the link ends */
static void link_lost(int i, const char *why) {
    if (link_id != 0) { link_close(why); return; }
    link_close_one(i);
    LOGD("glshim: link: console %d left (%s)", i + 1, why);
    if (link_started && np.disconnected) np.disconnected((uint16_t) (i + 1));
    int any = 0;
    for (int k = 0; k < link_n; k++) if (link_fd[k] >= 0) any = 1;
    if (!any) link_close("every other phone left");
}

static int send_all_fd(int fd, const void *b, size_t n) {
    const unsigned char *p = (const unsigned char *) b;
    while (n > 0) {
        ssize_t w = send(fd, p, n, MSG_NOSIGNAL);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) return 0;
        p += w; n -= (size_t) w;
    }
    return 1;
}

static int send_frame(int i, const void *buf, size_t len) {
    if (link_fd[i] < 0) return 1;
    unsigned char h[4] = {(unsigned char) len, (unsigned char) (len >> 8), (unsigned char) (len >> 16), (unsigned char) (len >> 24)};
    if (!send_all_fd(link_fd[i], h, 4) || !send_all_fd(link_fd[i], buf, len)) { link_lost(i, "send"); return 0; }
    return 1;
}

static void RETRO_CALLCONV np_send(int flags, const void *buf, size_t len, uint16_t client_id) {
    (void) flags; /* every packet reliably (TCP_NODELAY: a flush hint alone needs nothing) */
    if (link_n <= 0 || !buf || len == 0) return;
    if (link_id != 0) {
        send_frame(0, buf, len);              /* a guest: to the host */
    } else if (client_id == RETRO_NETPACKET_BROADCAST) {
        for (int i = 0; i < link_n; i++) send_frame(i, buf, len);
    } else if (client_id >= 1 && client_id <= link_n) {
        send_frame(client_id - 1, buf, len);  /* the host: to that guest */
    }
    link_sent++;
}

static void RETRO_CALLCONV np_poll_receive(void) {
    if (link_n <= 0 || !link_started) return;
    for (int i = 0; i < link_n && link_started; i++) {
        if (link_fd[i] < 0) continue;
        for (;;) {
            if (rx_cap[i] - rx_len[i] < 65536) {
                size_t nc = rx_cap[i] ? rx_cap[i] * 2 : 262144;
                unsigned char *n = (unsigned char *) realloc(rx[i], nc);
                if (!n) { link_close("memory"); return; }
                rx[i] = n; rx_cap[i] = nc;
            }
            ssize_t r = recv(link_fd[i], rx[i] + rx_len[i], rx_cap[i] - rx_len[i], MSG_DONTWAIT);
            if (r < 0 && errno == EINTR) continue;
            if (r < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) break;
            if (r <= 0) { link_lost(i, "the other phone left"); break; }
            rx_len[i] += (size_t) r;
        }
        if (link_fd[i] < 0) continue;
        size_t at = 0;
        while (rx_len[i] - at >= 4) {
            unsigned char *b = rx[i];
            size_t n = b[at] | (b[at + 1] << 8) | (b[at + 2] << 16) | ((size_t) b[at + 3] << 24);
            if (n > (16u << 20)) { link_lost(i, "bad packet"); break; }
            if (rx_len[i] - at - 4 < n) break;
            link_got++;
            /* the sender: a guest (on the host) by its socket, the host (on a guest) is 0 */
            if (np.receive) np.receive(b + at + 4, n, (uint16_t) (link_id == 0 ? i + 1 : 0));
            at += 4 + n;
        }
        if (link_fd[i] >= 0 && at > 0) { memmove(rx[i], rx[i] + at, rx_len[i] - at); rx_len[i] -= at; }
    }
}

/* on the core's thread, before each frame */
static void link_frame(void) {
    if (link_stop) { link_stop = 0; link_close("stopped"); }
    if (link_pending && np_have) {
        link_pending = 0;
        link_started = 1;
        link_state = 1;
        np.start((uint16_t) link_id, np_send, np_poll_receive);
        if (link_id == 0 && np.connected) for (int i = 0; i < link_n; i++) np.connected((uint16_t) (i + 1));
        LOGD("glshim: link on as %s (%d other consoles)", link_id == 0 ? "host" : "guest", link_id == 0 ? link_n : 1);
    }
    if (!link_started) return;
    np_poll_receive();
    if (link_started && np.poll) np.poll();
}

/* ---------------------------------------------------------------- players 5–8 */

/* (owner, 2026-12-13: as many players as the original console — PS1 with two Multitaps 8, SNES with the Super Multitap
 * 5) LibretroDroid 0.14 keeps 4 ports (a key on a fifth aborted the game): the players on ports 4–7 are answered here,
 * their buttons (RetroPad bits) and sticks set by the game screen (GlShim.extraPad), never asked of LibretroDroid */
#define XP_FIRST 4
#define XP_LAST 8
static volatile uint16_t xp_buttons[XP_LAST];
static volatile int16_t xp_axes[XP_LAST][4];

static int16_t xp_input(unsigned port, unsigned device, unsigned index, unsigned id) {
    switch (device & RETRO_DEVICE_MASK) {
        case RETRO_DEVICE_JOYPAD:
            if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t) xp_buttons[port];
            return (int16_t) (id < 16 && ((xp_buttons[port] >> id) & 1));
        case RETRO_DEVICE_ANALOG:
            if (index <= RETRO_DEVICE_INDEX_ANALOG_RIGHT && id <= RETRO_DEVICE_ID_ANALOG_Y) return xp_axes[port][index * 2 + id];
            return 0;
        default:
            return 0;
    }
}

static retro_keyboard_event_t kb_cb; /* (package C+D, see "keyboard and mouse" below) */
/*
 * Package C+D completion (2026-12-07): the core's log, at most LOG_PER_S lines a second. A core that
 * logs every bad memory read (ClownMDEmu's Sega CD sub-CPU on a broken disc: about 34 000 lines a
 * frame) spent most of each frame in Android's log and ran at a few frames a second; the lines beyond
 * the limit are counted and the count is logged once a second instead.
 */
#define LOG_PER_S 60
static retro_log_printf_t f_log;
static double log_win;
static int log_n;
static unsigned long log_dropped;
static void log_limited(enum retro_log_level level, const char *fmt, ...) {
    if (!f_log) return;
    double t = now_s();
    if (t - log_win >= 1.0) {
        if (log_dropped) f_log(RETRO_LOG_WARN, "glshim: %lu core log lines left out in the last second\n", log_dropped);
        log_win = t; log_n = 0; log_dropped = 0;
    }
    if (++log_n > LOG_PER_S) { log_dropped++; return; }
    char buf[1024];
    va_list va;
    va_start(va, fmt);
    vsnprintf(buf, sizeof buf, fmt, va);
    va_end(va);
    f_log(level, "%s", buf);
    /* debug builds: the core's own lines in the test logs too (LibretroDroid shows only its errors) */
    if (dbg_on) LOGD("core: %s", buf);
}

/* C+D completion: the core's option keys and names as the core announces them ("key\tname\n" ...), read by
 * GlShim.optionDefs(): LibretroDroid's getVariables() makes a JNI local reference per text and overflows
 * Android 6/7's fixed table of 512 with a core of ~120 options (VICE, PUAE, Virtual Jaguar: abort) */
static char opt_defs[96 * 1024];
static size_t opt_len;
static void defs_add(const char *key, const char *name) {
    if (!key) return;
    for (const char *t = key; *t && opt_len < sizeof opt_defs - 4; t++) opt_defs[opt_len++] = (*t & 0x80) ? '?' : *t;
    opt_defs[opt_len++] = '\t';
    for (const char *t = name ? name : ""; *t && *t != ';' && opt_len < sizeof opt_defs - 3; t++)
        opt_defs[opt_len++] = (*t & 0x80) ? '?' : (*t == '\n' || *t == '\t') ? ' ' : *t;
    opt_defs[opt_len++] = '\n';
    opt_defs[opt_len] = 0;
}
static void defs_note(unsigned c, void *data) {
    if (!data) return;
    if (c == RETRO_ENVIRONMENT_SET_VARIABLES) {
        opt_len = 0; opt_defs[0] = 0;
        for (const struct retro_variable *v = data; v->key; v++) defs_add(v->key, v->value);
    } else if (c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS || c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL) {
        const struct retro_core_option_definition *d = c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS ? data
                : ((const struct retro_core_options_intl *) data)->us;
        opt_len = 0; opt_defs[0] = 0;
        for (; d && d->key; d++) defs_add(d->key, d->desc);
    } else if (c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2 || c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL) {
        const struct retro_core_options_v2 *o = c == RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2 ? data
                : ((const struct retro_core_options_v2_intl *) data)->us;
        opt_len = 0; opt_defs[0] = 0;
        for (const struct retro_core_option_v2_definition *d = o ? o->definitions : NULL; d && d->key; d++) defs_add(d->key, d->desc);
    }
}

static bool env_cb(unsigned cmd, void *data) {
    defs_note(cmd & 0xFFFF, data);
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_GET_LOG_INTERFACE) {
        bool r = f_env(cmd, data);
        struct retro_log_callback *l = (struct retro_log_callback *) data;
        if (r && l && l->log && l->log != log_limited) { f_log = l->log; l->log = log_limited; }
        return r;
    }
    /* package C+D: the core's keyboard callback is kept here (LibretroDroid has no keyboard) */
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK) {
        kb_cb = data ? ((const struct retro_keyboard_callback *) data)->callback : NULL;
        return true;
    }
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_NETPACKET_INTERFACE) {
        if (!data) { np_have = 0; return true; }
        np = *(const struct retro_netpacket_callback *) data;
        np_have = np.start != NULL && np.receive != NULL;
        LOGD("glshim: core links consoles (netpacket%s%s)", np.protocol_version ? " " : "", np.protocol_version ? np.protocol_version : "");
        return true;
    }
    /* a core that looks for files next to itself gets its own path, not this library's */
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_GET_LIBRETRO_PATH && data && core_path[0]) {
        *(const char **) data = core_path;
        return true;
    }
    /* the screen format and the game speed: the core's new picture size or timing, adjusted */
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO && data) {
        struct retro_system_av_info i = *(const struct retro_system_av_info *) data;
        play_av(&i);
        bool r = f_env(cmd, &i);
        if (i.timing.fps > 1 && i.timing.fps != core_fps) {
            core_fps = i.timing.fps;
            LOGD("glshim: core fps %.3f (frontend paces %.3f)", core_fps, base_fps);
        }
        return r;
    }
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_GEOMETRY && data) {
        struct retro_game_geometry g = *(const struct retro_game_geometry *) data;
        core_geom = g;
        if (play_aspect != 0) g.aspect_ratio = effective_aspect();
        /* aspect 0 = width / height (Fuse, Geolith: package C+D), as in play_av */
        else if (g.aspect_ratio <= 0 && g.base_width && g.base_height) g.aspect_ratio = (float) g.base_width / g.base_height;
        return f_env(cmd, &g);
    }
    bool r = f_env(cmd, data);
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO && data) {
        double fps = ((const struct retro_system_av_info *) data)->timing.fps;
        if (fps > 1 && fps != core_fps) {
            core_fps = fps;
            LOGD("glshim: core fps %.3f (frontend paces %.3f)", core_fps, base_fps);
        }
    }
    if ((cmd & 0xFFFF) == RETRO_ENVIRONMENT_SET_HW_RENDER && r) {
        hw = 1;
        LOGD("glshim: core draws with OpenGL");
    }
    return r;
}

/* debug: the size of the pictures and, every 2 s, how bright a software picture is (a black
 * screen from the core vs a picture that does not reach the screen) */
static unsigned dbg_w, dbg_h, dbg_n, dbg_null;
static int dbg_on; /* debug builds (GlShim.nativeSetCore with debug) */
static void video_debug(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (!dbg_on) return;
    if (!data) { dbg_null++; return; }
    if (w != dbg_w || h != dbg_h) {
        LOGD("glshim: picture %ux%u pitch %zu", w, h, pitch);
        dbg_w = w; dbg_h = h;
    }
    if (++dbg_n % 120 == 0 && data != RETRO_HW_FRAME_BUFFER_VALID && pitch >= w * 2) {
        const unsigned char *p = (const unsigned char *) data;
        unsigned long sum = 0, n = 0;
        for (unsigned y = 0; y < h; y += 8)
            for (unsigned x = 0; x < w; x += 8) {
                unsigned v = p[y * pitch + x * (pitch >= w * 4 ? 4 : 2) + 1];
                sum += v; n++;
            }
        LOGD("glshim: picture %ux%u level %lu (dupes %u)", w, h, n ? sum / n : 0, dbg_null);
    }
}

#if !defined(__LP64__)
/* (2026-12-22, w735) 32-bit ARM: a software picture at an odd address or with an odd pitch (TyrQuake) ended the game
 * with SIGBUS (BUS_ADRALN) in LibretroDroid's picture copy; such a picture is copied to an aligned buffer first */
static unsigned char *align_buf;
static size_t align_cap;
static const void *aligned_picture(const void *data, unsigned h, size_t *pitch) {
    if (!data || data == RETRO_HW_FRAME_BUFFER_VALID || h == 0) return data;
    if (((uintptr_t) data & 3) == 0 && (*pitch & 3) == 0) return data;
    size_t np = (*pitch + 3) & ~(size_t) 3, need = np * h;
    if (need > align_cap) {
        unsigned char *nb = realloc(align_buf, need);
        if (!nb) return data;
        align_buf = nb; align_cap = need;
    }
    for (unsigned y = 0; y < h; y++) memcpy(align_buf + y * np, (const unsigned char *) data + y * *pitch, *pitch);
    *pitch = np;
    return align_buf;
}
#endif

static void video_cb(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (rb_quiet) return;  /* a frame run again to correct a guess: not shown */
#if !defined(__LP64__)
    data = aligned_picture(data, h, &pitch);
#endif
    video_debug(data, w, h, pitch);
    if (data == RETRO_HW_FRAME_BUFFER_VALID) {
        last_w = w; last_h = h; last_pitch = pitch; have_frame = 1;
    }
    if (!hw || data != RETRO_HW_FRAME_BUFFER_VALID || eglGetCurrentContext() == EGL_NO_CONTEXT) {
        f_video(data, w, h, pitch);
        return;
    }
    Keep K;
    keep_and_reset(&K);
    f_video(data, w, h, pitch);
    give_back(&K);
}

/* ---------------------------------------------------------------- keyboard and mouse (C+D) */

static retro_input_state_t f_input;
static retro_input_poll_t f_poll;
static retro_keyboard_event_t kb_cb;
static pthread_mutex_t km_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned char key_down[RETROK_LAST];
struct kev { unsigned code; unsigned ch; unsigned mods; unsigned char down; };
#define KQ 128
static struct kev kq[KQ];
static int kq_n;
static int m_acc_x, m_acc_y, m_btn, m_dx, m_dy, m_btn_now;
static int km_used; /* the game screen sent keyboard or mouse events: answer them */

static void km_reset(void) {
    pthread_mutex_lock(&km_lock);
    memset(key_down, 0, sizeof key_down);
    kq_n = 0; m_acc_x = m_acc_y = m_btn = m_dx = m_dy = m_btn_now = 0;
    pthread_mutex_unlock(&km_lock);
}

/* ---------------------------------------------------------------- network play (lockstep) */

/* (owner, 2026-12-13: as many phones and players as the game has, mixed with gamepads and the stream) Up to 8 phones,
 * each with its own players (ports): the game phone (phone 0) is joined by every other phone and passes each one's
 * packets on to the others (a star: the other phones need only the game phone's address). Every phone runs every
 * frame with all players' buttons of that frame; a port belongs to one phone (lk_owner), whose buttons for it go to
 * all. The game phone's own players are every port no other phone has (its gamepads, phone gamepads, the stream's
 * viewers), so all of them play in step too. */
#define LK_RING 256
#define LK_PHONES 8
#define LK_PORTS 8
struct lk_in { uint16_t buttons; int16_t axes[4]; };
struct lk_hdr { uint8_t type, epoch, phone, count; uint32_t frame; };                     /* 8 bytes */
struct lk_ent { uint8_t port, pad; uint16_t buttons; int16_t axes[4]; };                  /* 12 bytes */
static volatile int lk_pending, lk_on, lk_lost, lk_desync;
static int lk_me, lk_delay;              /* this phone (0 the game phone) */
static uint8_t lk_owner[LK_PORTS];       /* the phone each port belongs to (0xFF: nobody's: no buttons) */
static volatile uint8_t lk_owner_next[LK_PORTS];
static volatile int lk_pfd[LK_PHONES] = {-1, -1, -1, -1, -1, -1, -1, -1};   /* the connection to each phone (the game phone: every other; another: phone 0) */
static pthread_mutex_t lk_wlock[LK_PHONES];
static volatile int lk_dead[LK_PHONES];  /* (game phone) that phone left: its players stand still till the next start */
static uint32_t lk_frame;                /* the frame about to run */
static struct lk_in lk_ring[LK_RING][LK_PORTS], lk_now[LK_PORTS];
/* (epoch << 24) | (frame + 1) of a phone's buttons in that slot: a restart (the game phone's state sent again) is a
 * new epoch; buttons of the new epoch that come before this phone restarted are kept */
static volatile uint32_t lk_have[LK_PHONES][LK_RING];
static volatile int lk_epoch;
#define LK_KEY(ep, f) ((((uint32_t) (ep) & 0xFF) << 24) | (((f) + 1) & 0xFFFFFF))
static void *lk_state; static size_t lk_state_len;
static volatile uint32_t lk_sum_frame[LK_PHONES], lk_sum_remote[LK_PHONES]; static volatile int lk_sum_have[LK_PHONES];
static uint32_t lk_sum_local;
static unsigned long lk_stalls, lk_stall_ms;
static volatile uint32_t lk_remote_max[LK_PHONES]; /* the newest frame each phone sent buttons for (this epoch) */
static int rb_on;                          /* rollback in use (see below) */
static unsigned long rb_rollbacks, rb_rolled, rb_waits, rb_syncs;

/* a phone whose buttons this phone waits for: another phone that has a port */
static int lk_waits_for(int ph) {
    if (ph == lk_me || lk_dead[ph]) return 0;
    for (int p = 0; p < LK_PORTS; p++) if (lk_owner[p] == ph) return 1;
    return 0;
}

static int lk_send_to(int ph, const void *buf, size_t n) {
    int fd = lk_pfd[ph];
    if (fd < 0) return 0;
    const char *b = (const char *) buf;
    pthread_mutex_lock(&lk_wlock[ph]);
    while (n > 0) {
        ssize_t w = send(fd, b, n, MSG_NOSIGNAL);
        if (w < 0) { if (errno == EINTR) continue; pthread_mutex_unlock(&lk_wlock[ph]); return -1; }
        b += w; n -= (size_t) w;
    }
    pthread_mutex_unlock(&lk_wlock[ph]);
    return 0;
}

/* to every connected phone but one (-1: all) */
static int lk_send_all(const void *buf, size_t n, int but) {
    int bad = 0;
    for (int ph = 0; ph < LK_PHONES; ph++) if (ph != but && ph != lk_me && lk_pfd[ph] >= 0 && lk_send_to(ph, buf, n) < 0) bad = 1;
    return bad ? -1 : 0;
}

static int recv_full(int fd, void *buf, size_t n) {
    size_t got = 0;
    while (got < n) {
        ssize_t r = recv(fd, ((char *) buf) + got, n - got, 0);
        if (r <= 0) { if (r < 0 && errno == EINTR) continue; return -1; }
        got += (size_t) r;
    }
    return 0;
}

struct lk_reader { int fd, ph; };

static void *lk_read_loop(void *arg) {
    struct lk_reader rd = *(struct lk_reader *) arg;
    free(arg);
    uint8_t buf[sizeof(struct lk_hdr) + LK_PORTS * sizeof(struct lk_ent)];
    for (;;) {
        struct lk_hdr *h = (struct lk_hdr *) buf;
        if (recv_full(rd.fd, h, sizeof *h) < 0) break;
        if (h->count > LK_PORTS || h->phone >= LK_PHONES) break;
        struct lk_ent *en = (struct lk_ent *) (buf + sizeof *h);
        if (h->count && recv_full(rd.fd, en, h->count * sizeof *en) < 0) break;
        size_t len = sizeof *h + h->count * sizeof *en;
        /* the game phone passes the others' packets on (each phone hears every phone) */
        if (lk_me == 0 && (h->type == 'I' || h->type == 'C')) lk_send_all(buf, len, rd.ph);
        int from = h->phone;
        if (h->type == 'I') {
            unsigned i = h->frame % LK_RING;
            for (int k = 0; k < h->count; k++) {
                unsigned p = en[k].port;
                if (p >= LK_PORTS) continue;
                lk_ring[i][p].buttons = en[k].buttons;
                memcpy(lk_ring[i][p].axes, en[k].axes, sizeof en[k].axes);
            }
            __atomic_store_n(&lk_have[from][i], LK_KEY(h->epoch, h->frame), __ATOMIC_RELEASE);
            if (h->epoch == (uint8_t) lk_epoch && h->frame > lk_remote_max[from]) lk_remote_max[from] = h->frame;
        } else if (h->type == 'C' && h->count == 1) {
            if (h->epoch != (uint8_t) lk_epoch) continue;
            uint32_t sum = ((uint32_t) (uint16_t) en[0].axes[0]) | ((uint32_t) (uint16_t) en[0].axes[1] << 16);
            lk_sum_remote[from] = sum; lk_sum_frame[from] = h->frame; __atomic_store_n(&lk_sum_have[from], 1, __ATOMIC_RELEASE);
        } else if (h->type == 'Q') {
            break;
        }
    }
    if (lk_pfd[rd.ph] == rd.fd) {
        if (lk_me != 0 && rd.ph != 0) {
            /* a direct link to another phone ended: its buttons still come through the game phone */
            lk_pfd[rd.ph] = -1; shutdown(rd.fd, SHUT_RDWR); close(rd.fd);
            LOGD("glshim: lockstep: the direct link to phone %d ended (through the game phone now)", rd.ph + 1);
        } else if (lk_on) {
            if (rd.ph == 0) { lk_lost = 1; LOGD("glshim: lockstep: the game phone is gone"); }
            else { lk_dead[rd.ph] = 1; LOGD("glshim: lockstep: phone %d is gone", rd.ph + 1); }
        }
    }
    return NULL;
}

/* this phone's players' buttons now: LibretroDroid's ports 0–3, this library's 4–7 */
static void lk_read_port(unsigned port, struct lk_in *in) {
    if (port >= XP_FIRST) {
        in->buttons = xp_buttons[port];
        for (int a = 0; a < 4; a++) in->axes[a] = xp_axes[port][a];
        return;
    }
    uint16_t m = 0;
    for (unsigned id = 0; id < 16; id++) if (f_input(port, RETRO_DEVICE_JOYPAD, 0, id)) m |= (uint16_t) (1u << id);
    in->buttons = m;
    in->axes[0] = f_input(port, RETRO_DEVICE_ANALOG, RETRO_DEVICE_INDEX_ANALOG_LEFT, RETRO_DEVICE_ID_ANALOG_X);
    in->axes[1] = f_input(port, RETRO_DEVICE_ANALOG, RETRO_DEVICE_INDEX_ANALOG_LEFT, RETRO_DEVICE_ID_ANALOG_Y);
    in->axes[2] = f_input(port, RETRO_DEVICE_ANALOG, RETRO_DEVICE_INDEX_ANALOG_RIGHT, RETRO_DEVICE_ID_ANALOG_X);
    in->axes[3] = f_input(port, RETRO_DEVICE_ANALOG, RETRO_DEVICE_INDEX_ANALOG_RIGHT, RETRO_DEVICE_ID_ANALOG_Y);
}

static uint32_t lk_ram_sum(void) {
    if (!p_retro_get_memory_data || !p_retro_get_memory_size) return 0;
    const uint8_t *m = p_retro_get_memory_data(RETRO_MEMORY_SYSTEM_RAM);
    size_t n = p_retro_get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
    if (!m || !n) return 0;
    uint32_t h = 2166136261u;                    /* FNV-1a */
    for (size_t i = 0; i < n; i++) { h ^= m[i]; h *= 16777619u; }
    return h;
}

static void lk_send_sum(uint32_t frame, uint32_t h) {
    uint8_t buf[sizeof(struct lk_hdr) + sizeof(struct lk_ent)];
    struct lk_hdr *hd = (struct lk_hdr *) buf; struct lk_ent *en = (struct lk_ent *) (buf + sizeof *hd);
    memset(buf, 0, sizeof buf);
    hd->type = 'C'; hd->epoch = (uint8_t) lk_epoch; hd->phone = (uint8_t) lk_me; hd->count = 1; hd->frame = frame;
    en->port = 0xFF; en->axes[0] = (int16_t) (h & 0xFFFF); en->axes[1] = (int16_t) (h >> 16);
    lk_send_all(buf, sizeof buf, -1);
}

static void lk_close_all(void) {
    for (int ph = 0; ph < LK_PHONES; ph++) {
        int fd = lk_pfd[ph];
        lk_pfd[ph] = -1;
        if (fd < 0) continue;
        struct lk_hdr q = {0}; q.type = 'Q'; q.phone = (uint8_t) lk_me;
        send(fd, &q, sizeof q, MSG_NOSIGNAL); shutdown(fd, SHUT_RDWR); close(fd);
    }
}

static void lk_stop(const char *why) {
    int any = 0;
    for (int ph = 0; ph < LK_PHONES; ph++) if (lk_pfd[ph] >= 0) any = 1;
    if (!lk_on && !any) return;
    lk_on = 0;
    lk_close_all();
    LOGD("glshim: lockstep off (%s) at frame %u, stalls %lu (%lu ms); rollback %d: %lu corrections, %lu left out", why, lk_frame,
         lk_stalls, lk_stall_ms, rb_on, rb_rollbacks, rb_waits);
    rb_quiet = 0;
}

/* ---- rollback (owner, 2026-12-12 00:36: lockstep waited for the other phone's buttons and the game hitched)
 * The game never waits for the other phones: their buttons of a frame not come yet are guessed (the last ones each
 * sent go on), the frame runs at once. Each frame's state is kept (the last RB_MAX); when a phone's real buttons of a
 * past frame differ from the guess, the state of that frame is loaded and the frames since run again at once,
 * quietly (no picture, no sound), with the real buttons — the picture shown is right again in the same refresh.
 * Only for cores drawn in software (their state is small and quick: NES, SNES, Mega Drive, GBA, PS1…); OpenGL
 * cores keep lockstep. All phones use the same rules (the same build), so all agree on it. */
#define RB_MAX 12
static void *rb_states[RB_MAX + 1];
static uint32_t rb_state_frame[RB_MAX + 1];
static size_t rb_size;
static struct lk_in rb_used[LK_RING][LK_PORTS];  /* the other phones' buttons a frame ran with */
static uint8_t rb_guessed[LK_RING];              /* ... some guessed (not come yet) */
static uint32_t rb_confirmed;                    /* every frame before it ran with every phone's real buttons */
static struct lk_in rb_last[LK_PORTS];           /* each port's newest real buttons: the guess */
static uint32_t rb_sync_n;
static uint32_t rb_sum_frame_l[8], rb_sum_l[8];

static int lk_have_frame(int ph, uint32_t f) {
    return lk_dead[ph] || __atomic_load_n(&lk_have[ph][f % LK_RING], __ATOMIC_ACQUIRE) == LK_KEY(lk_epoch, f);
}

/* every phone waited for has sent its buttons of frame f */
static int lk_have_all(uint32_t f) {
    for (int ph = 0; ph < LK_PHONES; ph++) if (lk_waits_for(ph) && !lk_have_frame(ph, f)) return 0;
    return 1;
}

static void rb_free(void) {
    for (int i = 0; i <= RB_MAX; i++) { free(rb_states[i]); rb_states[i] = NULL; }
    rb_size = 0; rb_on = 0;
}

/* rollback is possible here: a software core whose state can be kept every frame */
static int rb_setup(void) {
    rb_free();
    if (hw || !p_retro_serialize_size || !p_retro_serialize || !p_retro_unserialize) return 0;
    size_t n = p_retro_serialize_size();
    if (n == 0 || n > (24u << 20)) return 0;
    for (int i = 0; i <= RB_MAX; i++) {
        rb_states[i] = malloc(n);
        if (!rb_states[i]) { rb_free(); return 0; }
        rb_state_frame[i] = 0xFFFFFFFFu;
    }
    rb_size = n;
    rb_on = 1;
    return 1;
}

static int rb_save(uint32_t f) {
    int i = (int) (f % (RB_MAX + 1));
    if (!p_retro_serialize(rb_states[i], rb_size)) return 0;
    rb_state_frame[i] = f;
    return 1;
}

/* a port's buttons of a frame: this phone's, a dead phone's (none), or another phone's (real when come, else the
 * guess); 1 when guessed */
static int lk_port_in(unsigned p, uint32_t f, struct lk_in *out) {
    unsigned slot = f % LK_RING;
    int ph = lk_owner[p];
    if (ph == 0xFF || (ph != lk_me && lk_dead[ph])) { memset(out, 0, sizeof *out); return 0; }
    if (ph == lk_me || __atomic_load_n(&lk_have[ph][slot], __ATOMIC_ACQUIRE) == LK_KEY(lk_epoch, f)) { *out = lk_ring[slot][p]; return 0; }
    *out = rb_last[p];
    return 1;
}

/* this frame's buttons: this phone's, and the other phones' (real when come, else the guess) */
static void rb_inputs(uint32_t f) {
    unsigned slot = f % LK_RING;
    int g = 0;
    for (unsigned p = 0; p < LK_PORTS; p++) {
        g |= lk_port_in(p, f, &lk_now[p]);
        rb_used[slot][p] = lk_now[p];
    }
    rb_guessed[slot] = (uint8_t) g;
}

static uint32_t fnv(const void *d, size_t n) {
    const uint8_t *m = (const uint8_t *) d;
    uint32_t h = 2166136261u;
    for (size_t i = 0; i < n; i++) { h ^= m[i]; h *= 16777619u; }
    return h;
}

/* the checksums the other phones sent, against this phone's of the same frame */
static void lk_compare_sums(const uint32_t *frames, const uint32_t *sums, int n, uint32_t too_old) {
    for (int ph = 0; ph < LK_PHONES; ph++) {
        if (ph == lk_me || !__atomic_load_n(&lk_sum_have[ph], __ATOMIC_ACQUIRE)) continue;
        uint32_t fr = lk_sum_frame[ph];
        int j = (int) ((fr / 120) % (unsigned) n);
        if (frames[j] == fr) {
            lk_sum_have[ph] = 0;
            if (sums[j] != lk_sum_remote[ph] && sums[j] && lk_sum_remote[ph]) {
                if (!lk_desync) LOGD("glshim: lockstep: phone %d differs at frame %u", ph + 1, fr);
                lk_desync = 1;
            }
        } else if (fr + too_old < lk_frame) {
            lk_sum_have[ph] = 0; /* too old to compare */
        }
    }
}

/* 0: frame lk_frame may run (its state kept, its buttons set); 1: left out this time (too far ahead) */
static int rb_before_run(void) {
    uint32_t F = lk_frame;
    /* the other phones' real buttons come: frames that ran with a wrong guess */
    uint32_t bad = 0xFFFFFFFFu;
    while (rb_confirmed < F && lk_have_all(rb_confirmed)) {
        unsigned slot = rb_confirmed % LK_RING;
        for (unsigned p = 0; p < LK_PORTS; p++) {
            int ph = lk_owner[p];
            if (ph == 0xFF || ph == lk_me) continue;
            struct lk_in real;
            lk_port_in(p, rb_confirmed, &real);
            if (rb_guessed[slot] && bad == 0xFFFFFFFFu && memcmp(&real, &rb_used[slot][p], sizeof real) != 0) bad = rb_confirmed;
            rb_last[p] = real;
        }
        rb_confirmed++;
    }
    if (bad != 0xFFFFFFFFu) {
        int i = (int) (bad % (RB_MAX + 1));
        if (rb_state_frame[i] == bad && p_retro_unserialize(rb_states[i], rb_size)) {
            rb_quiet = 1;
            for (uint32_t f = bad; f < F; f++) {
                if (f != bad) rb_save(f);
                rb_inputs(f);
                p_retro_run();
            }
            rb_quiet = 0;
            rb_rollbacks++; rb_rolled += F - bad;
        } else {
            /* (cannot happen: a wrong guess is never older than RB_MAX frames) */
            lk_desync = 1;
        }
    }
    /* a checksum of a frame all phones now agree on (its state is final), every 2 s */
    uint32_t K = rb_confirmed - (rb_confirmed % 120) + 60;
    if (K > rb_confirmed) K -= 120;
    if ((int32_t) K > 0 && K <= rb_confirmed && F - K <= RB_MAX) {
        int i = (int) (K % (RB_MAX + 1)), j = (int) ((K / 120) % 8);
        if (rb_state_frame[i] == K && rb_sum_frame_l[j] != K) {
            uint32_t h = fnv(rb_states[i], rb_size);
            rb_sum_frame_l[j] = K; rb_sum_l[j] = h;
            lk_send_sum(K, h);
        }
    }
    lk_compare_sums(rb_sum_frame_l, rb_sum_l, 8, 4 * 120);
    /* never more than RB_MAX frames past the other phones' last real buttons: then a frame is left out (no wait) */
    if (F - rb_confirmed >= RB_MAX) { rb_waits++; return 1; }
    /* the phones' screens tick apart a little: the one ahead of the slowest leaves out a frame now and then, so none
     * drifts to the limit (a step too small to see) */
    int have = 0; uint32_t rmax = 0;
    for (int ph = 0; ph < LK_PHONES; ph++) if (lk_waits_for(ph)) { if (!have || lk_remote_max[ph] < rmax) rmax = lk_remote_max[ph]; have = 1; }
    if (have && rmax >= (uint32_t) lk_delay) {
        int32_t ahead = (int32_t) (F - (rmax - (uint32_t) lk_delay));
        if (ahead >= 3 && (++rb_sync_n % 12) == 0) { rb_syncs++; return 1; }
    }
    rb_save(F);
    rb_inputs(F);
    return 0;
}

/* before the core's frame: the start (the state all phones begin from), this phone's buttons sent once for the
 * frame D frames later, the other phones' buttons for this frame looked for. 0: the frame may run; 1: not yet (some
 * phone's buttons have not come, or the game is being paused): this call is left out and the last picture stays —
 * never more than 8 ms here, so the drawing thread is never held up long; -1: lockstep has ended */
static volatile int lk_hold;
static uint32_t lk_sent;
static double lk_wait_since;

static int lk_before_run(void) {
    if (lk_pending) {
        lk_pending = 0;
        if (lk_state && p_retro_unserialize) p_retro_unserialize(lk_state, lk_state_len);
        free(lk_state); lk_state = NULL;
        for (int p = 0; p < LK_PORTS; p++) lk_owner[p] = lk_owner_next[p];
        lk_frame = 0; lk_stalls = lk_stall_ms = 0; lk_desync = 0; lk_lost = 0; lk_wait_since = 0;
        for (int ph = 0; ph < LK_PHONES; ph++) { lk_sum_have[ph] = 0; lk_remote_max[ph] = 0; lk_dead[ph] = 0; }
        /* rollback where the core allows it (the same on all phones): this phone's buttons 1 frame ahead only */
        if (rb_setup()) lk_delay = 1;
        rb_confirmed = 0; memset(rb_last, 0, sizeof rb_last); memset(rb_guessed, 0, sizeof rb_guessed);
        memset(rb_sum_frame_l, 0xFF, sizeof rb_sum_frame_l);
        rb_rollbacks = rb_rolled = rb_waits = rb_syncs = 0; rb_sync_n = 0;
        /* the first D frames: nobody pressed anything (all agree) */
        for (unsigned f = 0; f < (unsigned) lk_delay; f++) {
            memset(lk_ring[f % LK_RING], 0, sizeof lk_ring[0]);
            for (int ph = 0; ph < LK_PHONES; ph++) lk_have[ph][f % LK_RING] = LK_KEY(lk_epoch, f);
        }
        lk_sent = (uint32_t) lk_delay - 1;
        lk_on = 1;
        int mine = 0; for (int p = 0; p < LK_PORTS; p++) if (lk_owner[p] == lk_me) mine++;
        LOGD("glshim: %s on: phone %d (%d players here), delay %d frames, epoch %d (state %zu B)", rb_on ? "rollback" : "lockstep",
             lk_me + 1, mine, lk_delay, lk_epoch, rb_size);
    }
    if (!lk_on) return -1;
    if (lk_lost) { lk_stop("the game phone is gone"); return -1; }
    if (lk_hold) { lk_wait_since = 0; return 1; }
    /* this phone's players' buttons for frame + D: sent once (the other phones may have used them already) */
    uint32_t target = lk_frame + (uint32_t) lk_delay;
    if (target > lk_sent) {
        uint8_t buf[sizeof(struct lk_hdr) + LK_PORTS * sizeof(struct lk_ent)];
        struct lk_hdr *h = (struct lk_hdr *) buf; struct lk_ent *en = (struct lk_ent *) (buf + sizeof *h);
        memset(buf, 0, sizeof buf);
        h->type = 'I'; h->epoch = (uint8_t) lk_epoch; h->phone = (uint8_t) lk_me; h->frame = target;
        unsigned slot = target % LK_RING;
        for (unsigned p = 0; p < LK_PORTS; p++) {
            if (lk_owner[p] != lk_me) continue;
            struct lk_in in; lk_read_port(p, &in);
            lk_ring[slot][p] = in;
            struct lk_ent *e = &en[h->count++];
            e->port = (uint8_t) p; e->buttons = in.buttons; memcpy(e->axes, in.axes, sizeof e->axes);
        }
        if (lk_send_all(buf, sizeof *h + h->count * sizeof *en, -1) < 0 && lk_me != 0) { lk_stop("send failed"); return -1; }
        lk_sent = target;
    }
    if (rb_on) return rb_before_run();
    /* the other phones' buttons for this frame */
    if (!lk_have_all(lk_frame)) {
        double t0 = now_s();
        if (lk_wait_since == 0) { lk_wait_since = t0; lk_stalls++; }
        while (!lk_have_all(lk_frame)) {
            if (lk_pending) return 1;  /* a restart from a new state: on the next call */
            if (lk_lost || !lk_on) { lk_stop("the game phone is gone"); return -1; }
            double t = now_s();
            if (t - lk_wait_since > 8.0) {
                if (lk_me != 0) { lk_lost = 1; lk_stop("no buttons for 8 s"); return -1; }
                /* the game phone: the phones that sent nothing for 8 s are left out (their players stand still) */
                for (int ph = 1; ph < LK_PHONES; ph++) if (lk_waits_for(ph) && !lk_have_frame(ph, lk_frame)) { lk_dead[ph] = 1; LOGD("glshim: lockstep: phone %d silent", ph + 1); }
                continue;
            }
            if (lk_hold) { lk_wait_since = 0; return 1; }
            if (t - t0 > 0.008) return 1;  /* never hold the drawing thread long: the next refresh tries again */
            struct timespec ts = {0, 300000}; nanosleep(&ts, NULL);
        }
    }
    if (lk_wait_since > 0) { lk_stall_ms += (unsigned long) ((now_s() - lk_wait_since) * 1000); lk_wait_since = 0; }
    for (unsigned p = 0; p < LK_PORTS; p++) lk_port_in(p, lk_frame, &lk_now[p]);
    return 0;
}

static uint32_t lk_sumf_l[2], lk_sum_l2[2];

static void lk_after_run(void) {
    if (!lk_on) return;
    if (rb_on) {
        if (dbg_on && lk_frame % 600 == 60)
            LOGD("glshim: rollback frame %u: %lu corrections (%lu frames again), %lu left out at the limit, %lu to keep in step",
                 lk_frame, rb_rollbacks, rb_rolled, rb_waits, rb_syncs);
        lk_frame++;
        return;
    }
    /* every 2 s: the RAM's checksum of this frame, to the other phones and compared */
    if (lk_frame % 120 == 60) {
        uint32_t h = lk_ram_sum();
        lk_sum_local = h;
        int j = (int) ((lk_frame / 120) % 2);
        lk_sumf_l[j] = lk_frame; lk_sum_l2[j] = h;
        lk_send_sum(lk_frame, h);
        if (dbg_on && lk_frame % 600 == 60) LOGD("glshim: lockstep frame %u, stalls %lu (%lu ms)", lk_frame, lk_stalls, lk_stall_ms);
    }
    lk_compare_sums(lk_sumf_l, lk_sum_l2, 2, 240);
    lk_frame++;
}

static int16_t lk_input(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port >= LK_PORTS) return 0;
    const struct lk_in *in = &lk_now[port];
    unsigned base = device & RETRO_DEVICE_MASK;
    if (base == RETRO_DEVICE_JOYPAD) {
        if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return (int16_t) in->buttons;
        return id < 16 ? (int16_t) ((in->buttons >> id) & 1) : 0;
    }
    if (base == RETRO_DEVICE_ANALOG) {
        if (index == RETRO_DEVICE_INDEX_ANALOG_LEFT) return in->axes[id == RETRO_DEVICE_ID_ANALOG_Y ? 1 : 0];
        if (index == RETRO_DEVICE_INDEX_ANALOG_RIGHT) return in->axes[id == RETRO_DEVICE_ID_ANALOG_Y ? 3 : 2];
        if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) return id < 16 && ((in->buttons >> id) & 1) ? 0x7FFF : 0;
    }
    return 0;
}

static void poll_cb(void) {
    if (f_poll) f_poll();
    if (!km_used) return;
    struct kev now[KQ];
    int n = 0;
    pthread_mutex_lock(&km_lock);
    /* one change per key per poll, in the order they came */
    unsigned char seen[RETROK_LAST];
    memset(seen, 0, sizeof seen);
    int i = 0;
    for (; i < kq_n; i++) {
        unsigned c = kq[i].code < RETROK_LAST ? kq[i].code : 0;
        if (c && seen[c]) break;
        if (c) { seen[c] = 1; key_down[c] = kq[i].down; }
        now[n++] = kq[i];
    }
    memmove(kq, kq + i, (kq_n - i) * sizeof(struct kev));
    kq_n -= i;
    m_dx = m_acc_x; m_dy = m_acc_y; m_acc_x = m_acc_y = 0; m_btn_now = m_btn;
    pthread_mutex_unlock(&km_lock);
    if (kb_cb) for (int k = 0; k < n; k++) kb_cb(now[k].down, now[k].code, now[k].ch, (uint16_t) now[k].mods);
}

static int16_t input_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (lk_on) {
        unsigned b = device & RETRO_DEVICE_MASK;
        if (b == RETRO_DEVICE_JOYPAD || b == RETRO_DEVICE_ANALOG) return lk_input(port, device, index, id);
    }
    if (port >= XP_FIRST) return port < XP_LAST ? xp_input(port, device, index, id) : 0; /* never LibretroDroid's */
    int16_t v = f_input ? f_input(port, device, index, id) : 0;
    if (!km_used) return v;
    unsigned base = device & RETRO_DEVICE_MASK;
    if (base == RETRO_DEVICE_KEYBOARD) return (int16_t) (v || (id < RETROK_LAST && key_down[id]));
    if (base == RETRO_DEVICE_MOUSE && port == 0) {
        switch (id) {
            case RETRO_DEVICE_ID_MOUSE_X: return (int16_t) (v + m_dx);
            case RETRO_DEVICE_ID_MOUSE_Y: return (int16_t) (v + m_dy);
            case RETRO_DEVICE_ID_MOUSE_LEFT: return (int16_t) (v || (m_btn_now & 1));
            case RETRO_DEVICE_ID_MOUSE_RIGHT: return (int16_t) (v || (m_btn_now & 2));
            case RETRO_DEVICE_ID_MOUSE_MIDDLE: return (int16_t) (v || (m_btn_now & 4));
            default: return v;
        }
    }
    return v;
}

/* ---------------------------------------------------------------- libretro API */

EXPORT void retro_set_environment(retro_environment_t cb) { load_core(); f_env = cb; if (p_retro_set_environment) p_retro_set_environment(env_cb); }
EXPORT void retro_set_video_refresh(retro_video_refresh_t cb) { load_core(); f_video = cb; if (p_retro_set_video_refresh) p_retro_set_video_refresh(video_cb); }
EXPORT void retro_set_audio_sample(retro_audio_sample_t cb) { load_core(); f_sample = cb; if (p_retro_set_audio_sample) p_retro_set_audio_sample(cb ? sample_cb : NULL); }
EXPORT void retro_set_audio_sample_batch(retro_audio_sample_batch_t cb) { load_core(); f_batch = cb; if (p_retro_set_audio_sample_batch) p_retro_set_audio_sample_batch(cb ? batch_cb : NULL); }
EXPORT void retro_set_input_poll(retro_input_poll_t cb) { load_core(); f_poll = cb; if (p_retro_set_input_poll) p_retro_set_input_poll(cb ? poll_cb : NULL); }
EXPORT void retro_set_input_state(retro_input_state_t cb) { load_core(); f_input = cb; if (p_retro_set_input_state) p_retro_set_input_state(cb ? input_cb : NULL); }
EXPORT void retro_init(void) { load_core(); sb_n = 0; memset(&core_geom, 0, sizeof core_geom); play_aspect_dirty = 0; hw = 0; logged = 0; base_fps = core_fps = tokens = 0; have_frame = governing = 0; win_start = last_call = prev_t = 0; win_calls = 0; if (p_retro_init) p_retro_init(); }
EXPORT void retro_deinit(void) { lk_stop("the game ended"); kb_cb = NULL; km_used = 0; km_reset(); link_close("the game ended"); np_have = 0; if (p_retro_deinit) p_retro_deinit(); unload_core(); hw = 0; }
EXPORT unsigned retro_api_version(void) { load_core(); return p_retro_api_version ? p_retro_api_version() : RETRO_API_VERSION; }
/* (FP08, owner's phone: Kingdom Hearts 358/2 Days on the DS used 1.25 GB, 1.24 GB in the background) LibretroDroid
 * 0.14 reads a game whose core wants the bytes (need_fullpath false) with Utils::readFileAsBytes — new char[size]
 * that is never freed: the whole cartridge stays in the game's memory for the session, beside the core's own
 * copy (melonDS DS copies it in retro_load_game, as libretro asks). DS cartridges are up to 512 MB. For melonDS
 * DS the frontend is told the core wants the path; the bytes are then given to the core from a read-only mapping
 * of the file (page cache, not the app's memory), unmapped once the core has taken its copy. */
static int fullpath_forced;
EXPORT void retro_get_system_info(struct retro_system_info *i) {
    load_core();
    if (p_retro_get_system_info) p_retro_get_system_info(i);
    fullpath_forced = 0;
    if (i && !i->need_fullpath && i->library_name && strstr(i->library_name, "melonDS")) {
        i->need_fullpath = true;
        fullpath_forced = 1;
    }
}
EXPORT void retro_get_system_av_info(struct retro_system_av_info *i) {
    if (p_retro_get_system_av_info) p_retro_get_system_av_info(i);
    if (i) play_av(i);
    if (i && i->timing.fps > 1) base_fps = core_fps = i->timing.fps;
    if (i && i->timing.sample_rate > 1000) tap_rate = i->timing.sample_rate;
}
EXPORT void retro_set_controller_port_device(unsigned p, unsigned d) { if (p_retro_set_controller_port_device) p_retro_set_controller_port_device(p, d); }
EXPORT void retro_reset(void) { if (p_retro_reset) p_retro_reset(); }
/* one frame of the core: in network play only with both players' buttons of that frame */
static void run_core_frame(void);
static void run_core(void) {
    run_core_frame();
    sample_flush(); /* the frame's one-by-one samples as one batch (sample_cb) */
}
static void run_core_frame(void) {
    if (lk_pending || lk_on) {
        int r = lk_before_run();
        if (r < 0) { p_retro_run(); return; }
        if (r > 0) {
            /* left out: OpenGL cores draw their last picture again (as the speed guard does) */
            if (hw && have_frame) video_cb(RETRO_HW_FRAME_BUFFER_VALID, last_w, last_h, last_pitch);
            return;
        }
        p_retro_run();
        lk_after_run();
        return;
    }
    p_retro_run();
}

EXPORT void retro_run(void) {
    if (!p_retro_run) return;
    /* a new aspect from the game screen: the core's geometry again, with it */
    if (play_aspect_dirty && f_env && core_geom.base_width) {
        play_aspect_dirty = 0;
        struct retro_game_geometry g = core_geom;
        g.aspect_ratio = effective_aspect();
        f_env(RETRO_ENVIRONMENT_SET_GEOMETRY, &g);
    }
    link_frame();
    if (slow_mult < 0.99) {
        slow_acc += slow_mult;
        if (slow_acc < 1.0) {
            if (hw && have_frame) video_cb(RETRO_HW_FRAME_BUFFER_VALID, last_w, last_h, last_pitch);
            return;
        }
        slow_acc -= 1.0;
    }
    double t = now_s();
    /* the call rate over windows of about a second */
    if (win_start == 0 || t - last_call > 0.5) { win_start = t; win_calls = 0; tokens = 1; } /* a pause */
    last_call = t;
    win_calls++;
    if (t - win_start >= 1.0) {
        double rate = win_calls / (t - win_start);
        int g = core_fps > 1 && rate > core_fps * run_mult * 1.04;
        if (dbg_on && ++win_n % 5 == 0) {
            LOGD("glshim: runs %.1f/s (calls %.1f/s, x%.2f)", win_runs / (t - win_start), rate, run_mult);
            if (au_n) LOGD("glshim: audio rms %.0f (%lu samples)", sqrt(au_sq / (double) au_n), au_n);
            LOGD("glshim: audio out rms %.0f (%lu frames to LibretroDroid, %lu of them one by one)",
                 out_n ? sqrt(out_sq / (double) out_n) : 0.0, out_frames, au_single);
            au_sq = 0; au_n = 0; out_sq = 0; out_n = 0; out_frames = 0; au_single = 0;
        }
        if (g != governing) {
            governing = g;
            LOGD("glshim: speed guard %s (calls %.1f/s, core %.3f fps, frontend %.3f)", g ? "on" : "off", rate, core_fps, base_fps);
            tokens = 1;
        }
        win_start = t; win_calls = 0; win_runs = 0;
    }
    if (!governing) { win_runs++; run_core(); return; }
    double dt = prev_t > 0 ? t - prev_t : 0;
    prev_t = t;
    if (dt > 0.25) dt = 0.25;
    tokens += dt * core_fps * run_mult;
    if (tokens > 2) tokens = 2;
    if (tokens < 1) {
        /* left out: OpenGL cores draw their last picture again (LibretroDroid draws in the video
         * callback); software cores need nothing (LibretroDroid draws its last texture) */
        if (hw && have_frame) video_cb(RETRO_HW_FRAME_BUFFER_VALID, last_w, last_h, last_pitch);
        return;
    }
    tokens -= 1;
    win_runs++;
    run_core();
}
EXPORT size_t retro_serialize_size(void) { return p_retro_serialize_size ? p_retro_serialize_size() : 0; }
EXPORT bool retro_serialize(void *d, size_t s) { return p_retro_serialize ? p_retro_serialize(d, s) : false; }
EXPORT bool retro_unserialize(const void *d, size_t s) { return p_retro_unserialize ? p_retro_unserialize(d, s) : false; }
EXPORT void retro_cheat_reset(void) { if (p_retro_cheat_reset) p_retro_cheat_reset(); }
EXPORT void retro_cheat_set(unsigned i, bool e, const char *c) { if (p_retro_cheat_set) p_retro_cheat_set(i, e, c); }
EXPORT bool retro_load_game(const struct retro_game_info *g) {
    if (!p_retro_load_game) return false;
    if (!fullpath_forced || !g || g->data || !g->path) return p_retro_load_game(g);
    struct retro_game_info m = *g;
    void *map = MAP_FAILED, *heap = NULL;
    struct stat st;
    int fd = open(g->path, O_RDONLY | O_CLOEXEC);
    if (fd >= 0 && fstat(fd, &st) == 0 && st.st_size > 0) {
        map = mmap(NULL, (size_t) st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (map != MAP_FAILED) { m.data = map; m.size = (size_t) st.st_size; }
        else if ((heap = malloc((size_t) st.st_size)) != NULL) {
            size_t got = 0; ssize_t r;
            while (got < (size_t) st.st_size && (r = pread(fd, (char *) heap + got, (size_t) st.st_size - got, (off_t) got)) > 0) got += (size_t) r;
            m.data = heap; m.size = got;
        }
    }
    if (fd >= 0) close(fd);
    LOGD("glshim: game given to the core from a %s (%zu bytes), not kept by the frontend",
         map != MAP_FAILED ? "file mapping" : heap ? "read buffer" : "path only", m.size);
    bool ok = p_retro_load_game(&m);
    if (map != MAP_FAILED) munmap(map, m.size);
    free(heap);
    return ok;
}
EXPORT bool retro_load_game_special(unsigned t, const struct retro_game_info *g, size_t n) { return p_retro_load_game_special ? p_retro_load_game_special(t, g, n) : false; }
EXPORT void retro_unload_game(void) { if (p_retro_unload_game) p_retro_unload_game(); }
EXPORT unsigned retro_get_region(void) { return p_retro_get_region ? p_retro_get_region() : RETRO_REGION_NTSC; }
EXPORT void *retro_get_memory_data(unsigned id) { return p_retro_get_memory_data ? p_retro_get_memory_data(id) : NULL; }
EXPORT size_t retro_get_memory_size(unsigned id) { return p_retro_get_memory_size ? p_retro_get_memory_size(id) : 0; }

/* ---------------------------------------------------------------- Java side (GlShim) */

/* the real core's path is set from native code: under ARM translation (x86 emulators) native
 * code has its own environment, which Java's Os.setenv does not reach */
/* the screen format's aspect (0: the core's), the game volume (0..1), the game speed (1 = 100 %) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeSetPlay(JNIEnv *e, jclass c, jfloat aspect, jfloat gain, jfloat speed) {
    play_aspect = aspect > 0 ? aspect : aspect < 0 ? -1 : 0;
    play_gain = gain < 0 ? 0 : gain > 1 ? 1 : gain;
    play_speed = speed > 0.2f ? speed : 1.0;
    LOGD("glshim: play aspect %.3f volume %.2f speed %.2f", play_aspect, play_gain, play_speed);
}

/* the picture's aspect while the game runs (> 0, 0 the core's, -1 square pixels) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeSetAspect(JNIEnv *e, jclass c, jfloat aspect) {
    float a = aspect > 0 ? aspect : aspect < 0 ? -1 : 0;
    if (a != play_aspect) { play_aspect = a; play_aspect_dirty = 1; }
}

/* the core's frame: {base width, base height, the aspect LibretroDroid is given} (0s before the game) */
JNIEXPORT jfloatArray JNICALL Java_app_emuvo_retro_GlShim_nativeGeometry(JNIEnv *e, jclass c) {
    jfloatArray r = (*e)->NewFloatArray(e, 3);
    if (!r) return NULL;
    jfloat v[3] = {(jfloat) core_geom.base_width, (jfloat) core_geom.base_height, effective_aspect()};
    (*e)->SetFloatArrayRegion(e, r, 0, 3, v);
    return r;
}

/* the game volume while the game runs */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeSetVolume(JNIEnv *e, jclass c, jfloat gain) {
    play_gain = gain < 0 ? 0 : gain > 1 ? 1 : gain;
}

/* fast-forward / game speed: runs per screen frame (1, 1.5, 2 …) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeSetRunSpeed(JNIEnv *e, jclass c, jfloat mult) {
    run_mult = mult < 1 ? 1.0 : mult;
    slow_mult = mult > 0.05f && mult < 0.99f ? mult : 1.0;
    slow_acc = 0;
    tokens = 1;
}

/* network play in lockstep. fds: the connection to each phone, by phone (the game phone: every other phone's, -1 for
 * none; another phone: the game phone's at 0), null: the same connections (a restart from a new state); this library
 * takes the descriptors (a descriptor already held is kept, one no longer listed is closed). me: this phone (0 the
 * game phone); owners: each port's phone (0xFF nobody); the input delay in frames and the state all phones start
 * from (the game phone's, the same bytes on all): it starts before the core's next frame */
static void lk_start(const int *fds, int me, const uint8_t *owners, int delay, int epoch, void *st, size_t len) {
    static int locks_made;
    if (!locks_made) { for (int i = 0; i < LK_PHONES; i++) pthread_mutex_init(&lk_wlock[i], NULL); locks_made = 1; }
    if (fds) {
        if (me != lk_me) lk_stop("another phone number");
        for (int ph = 0; ph < LK_PHONES; ph++) {
            int nf = fds[ph];
            int of = lk_pfd[ph];
            if (nf == of) continue;
            if (of >= 0) { lk_pfd[ph] = -1; shutdown(of, SHUT_RDWR); close(of); }
            if (nf >= 0) {
                lk_pfd[ph] = nf;
                struct lk_reader *rd = malloc(sizeof *rd);
                if (!rd) continue;
                rd->fd = nf; rd->ph = ph;
                pthread_t t;
                if (pthread_create(&t, NULL, lk_read_loop, rd) == 0) pthread_detach(t); else free(rd);
            }
        }
    } else {
        int any = 0;
        for (int ph = 0; ph < LK_PHONES; ph++) if (lk_pfd[ph] >= 0) any = 1;
        if (!any) { free(st); return; }
    }
    lk_on = 0;
    free(lk_state); lk_state = st; lk_state_len = len;
    lk_me = me < 0 ? 0 : me >= LK_PHONES ? LK_PHONES - 1 : me;
    for (int p = 0; p < LK_PORTS; p++) lk_owner_next[p] = owners[p];
    lk_delay = delay < 1 ? 1 : delay > 8 ? 8 : delay;
    lk_epoch = epoch & 0xFF;
    lk_pending = 1;
}

/* (owner, 2026-12-13: the least delay) a direct link between two other phones (each phone's buttons reach the other
 * without the game phone in between; the game phone still passes them on too: the first to come is used) — added while
 * the game runs, no restart */
static void lk_link(int ph, int fd) {
    if (ph <= 0 || ph >= LK_PHONES || ph == lk_me || fd < 0) { if (fd >= 0) close(fd); return; }
    int of = lk_pfd[ph];
    if (of >= 0) { lk_pfd[ph] = -1; shutdown(of, SHUT_RDWR); close(of); }
    lk_pfd[ph] = fd;
    struct lk_reader *rd = malloc(sizeof *rd);
    if (!rd) return;
    rd->fd = fd; rd->ph = ph;
    pthread_t t;
    if (pthread_create(&t, NULL, lk_read_loop, rd) == 0) pthread_detach(t); else free(rd);
    LOGD("glshim: lockstep: direct link to phone %d", ph + 1);
}

JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockLink(JNIEnv *e, jclass c, jint ph, jint fd) {
    lk_link(ph, fd);
}

static void *jbytes(JNIEnv *e, jbyteArray a, size_t *len) {
    *len = 0;
    if (!a) return NULL;
    size_t n = (size_t) (*e)->GetArrayLength(e, a);
    void *st = malloc(n ? n : 1);
    if (st && n) (*e)->GetByteArrayRegion(e, a, 0, (jsize) n, (jbyte *) st);
    *len = n;
    return st;
}

/* two phones (older callers): role 0 the game phone (port 1 the other phone's, the rest its own), 1 the other phone */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockStart(JNIEnv *e, jclass c, jint fd, jint role, jint delay, jint epoch, jbyteArray state) {
    int fds[LK_PHONES]; for (int i = 0; i < LK_PHONES; i++) fds[i] = -1;
    if (fd >= 0) fds[role ? 0 : 1] = fd;
    uint8_t owners[LK_PORTS]; for (int p = 0; p < LK_PORTS; p++) owners[p] = p == 1 ? 1 : 0;
    size_t len; void *st = jbytes(e, state, &len);
    lk_start(fd >= 0 ? fds : NULL, role ? 1 : 0, owners, delay, epoch, st, len);
}

JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockStartMany(JNIEnv *e, jclass c, jintArray jfds, jint me, jbyteArray jowners, jint delay, jint epoch, jbyteArray state) {
    int fds[LK_PHONES]; for (int i = 0; i < LK_PHONES; i++) fds[i] = -1;
    if (jfds) {
        jsize n = (*e)->GetArrayLength(e, jfds);
        jint *v = (*e)->GetIntArrayElements(e, jfds, NULL);
        for (jsize i = 0; i < n && i < LK_PHONES; i++) fds[i] = v[i];
        (*e)->ReleaseIntArrayElements(e, jfds, v, JNI_ABORT);
    }
    uint8_t owners[LK_PORTS]; memset(owners, 0xFF, sizeof owners);
    if (jowners) {
        jsize n = (*e)->GetArrayLength(e, jowners);
        jbyte *v = (*e)->GetByteArrayElements(e, jowners, NULL);
        for (jsize i = 0; i < n && i < LK_PORTS; i++) owners[i] = (uint8_t) v[i];
        (*e)->ReleaseByteArrayElements(e, jowners, v, JNI_ABORT);
    }
    size_t len; void *st = jbytes(e, state, &len);
    lk_start(jfds ? fds : NULL, me, owners, delay, epoch, st, len);
}

/* the game is being paused (its menu, the app in the background): frames are left out at once, never waited for */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockHold(JNIEnv *e, jclass c, jboolean hold) {
    lk_hold = hold ? 1 : 0;
}

JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockStop(JNIEnv *e, jclass c) {
    lk_pending = 0;
    lk_stop("stopped");
}

/* 0 off, 1 on, 2 the phones differ (the game phone sends its state again), 3 the other phone is gone */
JNIEXPORT jint JNICALL Java_app_emuvo_retro_GlShim_nativeNetLockState(JNIEnv *e, jclass c) {
    if (lk_pending) return 1;
    if (lk_lost) return 3;
    if (!lk_on) return 0;
    return lk_desync ? 2 : 1;
}

/* stream sound: on (the ring starts empty) / off */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeAudioTap(JNIEnv *e, jclass c, jboolean on) {
    if (on) { tap_r = tap_w; }
    tap_on = on ? 1 : 0;
    LOGD("glshim: stream sound %s (rate %.0f)", on ? "on" : "off", tap_rate);
}

/* the core's sound rate (0 before the game) */
JNIEXPORT jint JNICALL Java_app_emuvo_retro_GlShim_nativeAudioRate(JNIEnv *e, jclass c) {
    return (jint) (tap_rate + 0.5);
}

/* the samples since the last read into out (stereo, interleaved): the number of frames. A reader too far behind
 * skips to the newest TAP_FRAMES / 2 (the sound stays close to the picture). */
JNIEXPORT jint JNICALL Java_app_emuvo_retro_GlShim_nativeAudioRead(JNIEnv *e, jclass c, jshortArray out) {
    if (!out) return 0;
    jsize cap = (*e)->GetArrayLength(e, out) / 2;
    unsigned w = __atomic_load_n(&tap_w, __ATOMIC_ACQUIRE), r = tap_r;
    unsigned n = w - r;
    if (n > TAP_FRAMES / 2) { r = w - TAP_FRAMES / 2; n = TAP_FRAMES / 2; }
    if (n > (unsigned) cap) n = (unsigned) cap;
    if (n == 0) return 0;
    jshort *dst = (*e)->GetShortArrayElements(e, out, NULL);
    if (!dst) return 0;
    for (unsigned k = 0; k < n; k++) {
        unsigned i = (r + k) & (TAP_FRAMES - 1);
        dst[k * 2] = tap_buf[i * 2];
        dst[k * 2 + 1] = tap_buf[i * 2 + 1];
    }
    (*e)->ReleaseShortArrayElements(e, out, dst, 0);
    tap_r = r + n;
    return (jint) n;
}

JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeSetDebug(JNIEnv *e, jclass c, jboolean on) {
    dbg_on = on ? 1 : 0;
}

JNIEXPORT jstring JNICALL Java_app_emuvo_retro_GlShim_nativeOptionDefs(JNIEnv *e, jclass c) {
    return (*e)->NewStringUTF(e, opt_defs);
}

JNIEXPORT jboolean JNICALL Java_app_emuvo_retro_GlShim_nativeSetCore(JNIEnv *e, jclass c, jstring path) {
    const char *p = (*e)->GetStringUTFChars(e, path, NULL);
    if (!p) return JNI_FALSE;
    setenv("MB_REAL_CORE", p, 1);
    (*e)->ReleaseStringUTFChars(e, path, p);
    return JNI_TRUE;
}

/* the link to the other phone: a connected TCP socket (this library takes the descriptor) and
 * this phone's id (0 host, 1 guest); it starts before the core's next frame */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeLinkStart(JNIEnv *e, jclass c, jint fd, jint id) {
    for (int i = 0; i < LINK_MAX; i++) link_close_one(i);
    link_fd[0] = fd;
    link_n = 1;
    link_id = id == 0 ? 0 : id;
    link_sent = link_got = 0;
    link_pending = 1;
}

/* the link of more consoles: the host (id 0) each guest's socket (guest i: client id i+1), a guest (id = its client
 * id) the host's */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeLinkStartMany(JNIEnv *e, jclass c, jintArray fds, jint id) {
    for (int i = 0; i < LINK_MAX; i++) link_close_one(i);
    jsize n = (*e)->GetArrayLength(e, fds);
    if (n > LINK_MAX) n = LINK_MAX;
    jint v[LINK_MAX];
    if (n > 0) (*e)->GetIntArrayRegion(e, fds, 0, n, v);
    for (jsize i = 0; i < n; i++) link_fd[i] = v[i];
    link_n = (int) n;
    link_id = id < 0 ? 0 : id;
    link_sent = link_got = 0;
    link_pending = 1;
}

/* players 5–8: a port's RetroPad buttons (bit = RETRO_DEVICE_ID_JOYPAD_*) and sticks (left x, y, right x, y) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeExtraPad(JNIEnv *e, jclass c, jint port, jint buttons, jint lx, jint ly, jint rx_, jint ry) {
    if (port < XP_FIRST || port >= XP_LAST) return;
    xp_buttons[port] = (uint16_t) buttons;
    xp_axes[port][0] = (int16_t) lx; xp_axes[port][1] = (int16_t) ly;
    xp_axes[port][2] = (int16_t) rx_; xp_axes[port][3] = (int16_t) ry;
}

JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeLinkStop(JNIEnv *e, jclass c) {
    link_stop = 1;
}

/* 0 off, 1 on, 2 ended; -1: the core cannot link consoles */
JNIEXPORT jint JNICALL Java_app_emuvo_retro_GlShim_nativeLinkState(JNIEnv *e, jclass c) {
    return np_have ? link_state : -1;
}

/* package C+D: a key of Emuvo's on-screen keyboard (RETROK_* code, its character, RETROKMOD_*) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeKey(JNIEnv *e, jclass c, jint code, jboolean down, jint ch, jint mods) {
    pthread_mutex_lock(&km_lock);
    km_used = 1;
    if (kq_n < KQ) { kq[kq_n].code = (unsigned) code; kq[kq_n].ch = (unsigned) ch; kq[kq_n].mods = (unsigned) mods; kq[kq_n].down = down ? 1 : 0; kq_n++; }
    pthread_mutex_unlock(&km_lock);
}

/* package C+D: the virtual mouse - movement since the last call (added up) and the buttons held now */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeMouse(JNIEnv *e, jclass c, jint dx, jint dy, jint buttons) {
    pthread_mutex_lock(&km_lock);
    km_used = 1;
    m_acc_x += dx; m_acc_y += dy; m_btn = buttons;
    pthread_mutex_unlock(&km_lock);
}

/* every key and button let go (the keyboard closed, the game paused) */
JNIEXPORT void JNICALL Java_app_emuvo_retro_GlShim_nativeKeysUp(JNIEnv *e, jclass c) {
    pthread_mutex_lock(&km_lock);
    for (unsigned k = 1; k < RETROK_LAST && kq_n < KQ; k++)
        if (key_down[k]) { kq[kq_n].code = k; kq[kq_n].ch = 0; kq[kq_n].mods = 0; kq[kq_n].down = 0; kq_n++; }
    m_btn = 0;
    pthread_mutex_unlock(&km_lock);
}
