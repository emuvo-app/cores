// Emuvo bridge for PPSSPP's Android app: native side of org.ppsspp.ppsspp.MbBridge.
// Copied by tools/cores/build-cores.sh to android/jni/mb_bridge.cpp in the PPSSPP source tree and
// added to the ppsspp_jni target by tools/cores/ppsspp/ppsspp-mb.patch.
//
// Threads: the JNI entry points below run on Java threads (usually the UI thread). Anything that
// touches the emulator is handed to PPSSPP's emu thread with System_RunOnMainThread() (closures run
// in NativeFrame between frames) or System_PostUIMessage(); the hooks called from EmuScreen run on
// the emu thread. Calls into Java go to MbBridge.onNative(), which posts to the UI thread.
//
// Copyright (c) 2026 Emuvo
// SPDX-License-Identifier: GPL-2.0-or-later

#include "ppsspp_config.h"

#include <jni.h>
#include <android/log.h>
#include <sys/system_properties.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>

#include "Common/File/FileUtil.h"
#include "Common/File/Path.h"
#include "Common/Input/InputState.h"
#include "Common/System/System.h"
#include "Common/TimeUtil.h"
#include "Common/UI/Screen.h"
#include "Core/ConfigValues.h"
#include "Core/Core.h"
#include "Core/ELF/ParamSFO.h"
#include "Core/HW/Display.h"
#include "Core/SaveState.h"
#include "Core/System.h"
#include "Core/Config.h"
#include "Core/CoreParameter.h"
#include "UI/AudioCommon.h"

#include "android/jni/mb_bridge.h"

extern JavaVM *gJvm;  // Common/System/Request.cpp, set in JNI_OnLoad (app-android.cpp)

#define MBTEST(...) __android_log_print(ANDROID_LOG_INFO, "MBTEST", __VA_ARGS__)

namespace {

// What MbBridge.onNative(what, text, slot, ok) is told.
enum MbEvent {
	MB_GAME_STARTED = 1,     // text = game id
	MB_GAME_STOPPED = 2,
	MB_STATE_RESULT = 3,     // text = "save" | "load", slot, ok
	MB_PAUSE_REQUESTED = 4,  // Back key / pause virtual key while in game
	MB_ENGINE_INFO = 5,      // text = "key=value" lines (backend, fallback, render size)
};

std::atomic<bool> g_active{false};
std::atomic<bool> g_wantPaused{false};
std::atomic<int64_t> g_vblanks{0};

std::mutex g_idLock;
std::string g_gameId;      // DISC_ID of the running game, "" when none
std::string g_gamePrefix;  // SaveState::GetGamePrefix() of the running game

jclass g_bridgeClass = nullptr;      // global ref to org.ppsspp.ppsspp.MbBridge
jmethodID g_onNative = nullptr;      // static void onNative(int, String, int, boolean)

// Per game (emu thread only)
int64_t g_frames = 0;
double g_lastLog = 0.0;


void CallJava(int what, const std::string &text, int slot, bool ok) {
	if (!g_bridgeClass || !g_onNative || !gJvm)
		return;
	JNIEnv *env = nullptr;
	bool attached = false;
	int status = gJvm->GetEnv((void **)&env, JNI_VERSION_1_6);
	if (status == JNI_EDETACHED) {
		JavaVMAttachArgs args{};
		args.version = JNI_VERSION_1_6;
		args.name = "MbBridge";
		if (gJvm->AttachCurrentThread(&env, &args) != JNI_OK)
			return;
		attached = true;
	} else if (status != JNI_OK) {
		return;
	}
	jstring jtext = env->NewStringUTF(text.c_str());
	env->CallStaticVoidMethod(g_bridgeClass, g_onNative, (jint)what, jtext, (jint)slot, (jboolean)ok);
	if (env->ExceptionCheck()) {
		env->ExceptionDescribe();
		env->ExceptionClear();
	}
	env->DeleteLocalRef(jtext);
	if (attached)
		gJvm->DetachCurrentThread();
}

std::string CurrentPrefix() {
	std::lock_guard<std::mutex> guard(g_idLock);
	return g_gamePrefix;
}

void StateResult(const char *op, int slot, bool ok) {
	MBTEST("psp engine state %s %d %s", op, slot, ok ? "ok" : "fail");
	CallJava(MB_STATE_RESULT, op, slot, ok);
}

// Runs on the emu thread (System_RunOnMainThread).
void DoStateOp(bool save, int slot) {
	const char *op = save ? "save" : "load";
	const std::string prefix = CurrentPrefix();
	if (!PSP_IsInited() || prefix.empty()) {
		StateResult(op, slot, false);
		return;
	}
	auto callback = [op, slot](SaveState::Status status, std::string_view message) {
		if (status == SaveState::Status::FAILURE)
			MBTEST("psp engine state-%s message: %.*s", op, (int)message.size(), message.data());
		StateResult(op, slot, status != SaveState::Status::FAILURE);
	};
	if (save)
		SaveState::SaveSlot(prefix, slot, callback);
	else
		SaveState::LoadSlot(prefix, slot, callback);
}

// ---- graphics backend diagnostics (written by NativeInit / NativeApp.init, before the game)
std::atomic<int> g_requestedBackend{-1};
std::mutex g_fallbackLock;
std::string g_fallbackReason;  // first reason PPSSPP left the requested backend, "" = none

const char *BackendName(int b) {
	switch (b) {
	case 0: return "OpenGL";
	case 2: return "Direct3D11";
	case 3: return "Vulkan";
	default: return "unknown";
	}
}

// Engine info for Emuvo's diagnostics (emu thread). Sent when the game starts and whenever
// the render size changes.
int g_infoRenderW = -1, g_infoRenderH = -1;

void SendEngineInfo() {
	std::string reason;
	{
		std::lock_guard<std::mutex> guard(g_fallbackLock);
		reason = g_fallbackReason;
	}
	const int actual = (int)GetGPUBackend();
	const int requested = g_requestedBackend.load();
	if (reason.empty() && requested >= 0 && requested != actual)
		reason = "unknown";
	const CoreParameter &cp = PSP_CoreParameter();
	char buf[512];
	snprintf(buf, sizeof(buf),
		"backend=%s\nrequested=%s\nfallback=%s\nrender=%dx%d\nscale=%d\nresolution_setting=%d\ndisplay=%dx%d\ngame=%s\n",
		BackendName(actual), BackendName(requested), reason.c_str(), cp.renderWidth, cp.renderHeight,
		cp.renderScaleFactor, g_Config.iInternalResolution,
		(int)System_GetPropertyInt(SYSPROP_DISPLAY_XRES), (int)System_GetPropertyInt(SYSPROP_DISPLAY_YRES),
		g_paramSFO.GetValueString("DISC_ID").c_str());
	MBTEST("psp engine render %dx%d (scale %d, setting %d) backend %s requested %s fallback %s",
		cp.renderWidth, cp.renderHeight, cp.renderScaleFactor, g_Config.iInternalResolution,
		BackendName(actual), BackendName(requested), reason.empty() ? "none" : reason.c_str());
	CallJava(MB_ENGINE_INFO, buf, 0, true);
}

// ---- frame timing recorder (only when switched on: MbBridge.setPerfEnabled(true), which
// Emuvo does in debug builds, or the system property debug.emuvo.pspperf=1, which adb can
// set on any build). Off: one relaxed atomic load per frame.
std::atomic<bool> g_perfJava{false};
std::atomic<bool> g_perfOn{false};

struct PerfState {
	static constexpr int CAP = 2048;
	float ms[CAP];
	int count = 0;
	double sumMs = 0.0;
	double last = 0.0;       // time of the previous running frame, 0 = none
	double windowStart = 0.0;
	int vblank0 = 0;
	int flips0 = 0;
	int underruns0 = -1;
};
PerfState g_perf;

bool PerfPropertySet() {
	char value[PROP_VALUE_MAX] = {};
	if (__system_property_get("debug.emuvo.pspperf", value) <= 0)
		return false;
	return value[0] == '1' || value[0] == 't' || value[0] == 'y';
}

// Cumulative audio underruns of the mixer in use (PPSSPP's own counters), -1 if unknown.
int AudioUnderruns() {
	if (g_Config.iAudioPlaybackMode == (int)AudioSyncMode::GRANULAR) {
		GranularStats stats{};
		g_granular.GetStats(&stats);
		return stats.underruns;
	}
	char buf[1024] = {};
	System_AudioGetDebugStats(buf, sizeof(buf));
	const char *u = strstr(buf, "Underruns: ");
	return u ? atoi(u + 11) : -1;
}

void PerfReset(double now) {
	g_perf.count = 0;
	g_perf.sumMs = 0.0;
	g_perf.last = 0.0;
	g_perf.windowStart = now;
	g_perf.vblank0 = __DisplayGetNumVblanks();
	g_perf.flips0 = __DisplayGetFlipCount();
	g_perf.underruns0 = AudioUnderruns();
}

void PerfReport(double now) {
	PerfState &p = g_perf;
	if (p.count > 0 && p.sumMs > 0.0) {
		float sorted[PerfState::CAP];
		const int n = p.count;
		std::copy(p.ms, p.ms + n, sorted);
		std::sort(sorted, sorted + n);
		auto pct = [&](double q) { return sorted[std::min(n - 1, (int)(q * (n - 1) + 0.5))]; };
		int longFrames = 0;
		for (int i = 0; i < n; i++) {
			if (sorted[i] > 25.0f)
				longFrames++;
		}
		const double secs = p.sumMs / 1000.0;
		const int vblanks = __DisplayGetNumVblanks() - p.vblank0;
		const int flips = __DisplayGetFlipCount() - p.flips0;
		const int underrunsNow = AudioUnderruns();
		const int underruns = (underrunsNow >= 0 && p.underruns0 >= 0) ? underrunsNow - p.underruns0 : -1;
		const CoreParameter &cp = PSP_CoreParameter();
		// fps: engine frames per second of running time; game_speed: PSP vblanks per second / 59.94
		// (1.00 = real time); game_fps: frames the game itself drew (30 for a 30 fps game).
		MBTEST("psp perf fps %.1f avg_ms %.2f p95_ms %.2f p99_ms %.2f long_frames(>25ms) %d game_speed %.3f audio_underruns %d max_ms %.1f game_fps %.1f frames %d backend %s render %dx%d",
			n / secs, p.sumMs / n, pct(0.95), pct(0.99), longFrames, vblanks / secs / 59.94, underruns,
			sorted[n - 1], flips / secs, n, BackendName((int)GetGPUBackend()), cp.renderWidth, cp.renderHeight);
	}
	PerfReset(now);
}

// Every engine frame (emu thread), only while the recorder is on.
void PerfFrame(double now, bool running) {
	PerfState &p = g_perf;
	if (p.windowStart == 0.0)
		PerfReset(now);
	if (running) {
		// A pause (menu, background) is not a long frame: the first frame after it starts anew.
		if (p.last > 0.0 && p.count < PerfState::CAP) {
			const float ms = (float)((now - p.last) * 1000.0);
			p.ms[p.count++] = ms;
			p.sumMs += ms;
		}
		p.last = now;
	} else {
		p.last = 0.0;
	}
	if (now - p.windowStart >= 5.0)
		PerfReport(now);
}

// Shown instead of PPSSPP's MainScreen (and its menus) when the game has ended: a black screen.
// The previous screen (EmuScreen) is deleted before our first update(), so the emulator is shut
// down and the config saved by then; that is when Emuvo is told.
class MbStoppedScreen : public Screen {
public:
	explicit MbStoppedScreen(const char *reason) : reason_(reason ? reason : "") {}

	void update() override {
		if (!notified_) {
			notified_ = true;
			Notify();
		}
	}
	void sendMessage(UIMessage message, const char *value) override {
		// Asked to stop again (for example, Library chosen while the game was already ending).
		if (message == UIMessage::REQUEST_GAME_STOP)
			Notify();
	}
	ScreenRenderFlags render(ScreenRenderMode mode) override {
		// The back buffer has already been cleared by ScreenManager::render().
		return ScreenRenderFlags::NONE;
	}
	ScreenRenderRole renderRole(bool isTop) const override {
		// Keeps PPSSPP's animated background screen from being drawn behind us.
		return ScreenRenderRole::MUST_BE_FIRST;
	}
	bool UnsyncTouch(const TouchInput &touch) override { return false; }
	bool UnsyncKey(const KeyInput &key) override { return false; }
	void UnsyncAxis(const AxisInput *axes, size_t count) override {}
	const char *tag() const override { return "MbStopped"; }

private:
	void Notify() {
		{
			std::lock_guard<std::mutex> guard(g_idLock);
			g_gameId.clear();
			g_gamePrefix.clear();
		}
		g_wantPaused = false;
		MBTEST("psp engine stopped (%s)", reason_.c_str());
		CallJava(MB_GAME_STOPPED, "", 0, true);
	}

	std::string reason_;
	bool notified_ = false;
};

}  // namespace

bool MbBridge_Active() {
	return g_active.load();
}

Screen *MbBridge_CreateStoppedScreen(const char *reason) {
	return new MbStoppedScreen(reason);
}

void MbBridge_OnGameStarted() {
	std::string id = g_paramSFO.GetValueString("DISC_ID");
	{
		std::lock_guard<std::mutex> guard(g_idLock);
		g_gameId = id;
		g_gamePrefix = SaveState::GetGamePrefix(g_paramSFO);
	}
	g_frames = 0;
	g_lastLog = time_now_d();
	g_vblanks = 0;
	MBTEST("psp engine backend %s", GetGPUBackend() == GPUBackend::VULKAN ? "Vulkan" : "OpenGL");
	MBTEST("psp engine game %s", id.c_str());
	// which engine this APK runs (built from tag v1.20.4 = commit fa50bb1, tools/cores/cores.lock)
	MBTEST("psp engine version PPSSPP %s", PPSSPP_GIT_VERSION);
	CallJava(MB_GAME_STARTED, id, 0, true);
	// The render size is known after the first frames (see MbBridge_OnEmuFrame).
	g_infoRenderW = -1;
	g_infoRenderH = -1;
	g_perf = PerfState();
	const bool perf = g_perfJava.load() || PerfPropertySet();
	g_perfOn.store(perf);
	if (perf)
		MBTEST("psp perf on (frame times every 5 s)");
}

void MbBridge_OnEmuFrame() {
	if (!g_active)
		return;
	// Pause without PPSSPP's pause menu: the same break the PAUSE_NO_MENU key uses
	// (EmuScreen::ProcessVKey). Applied here, between frames, where coreState is RUNNING_CPU.
	const bool want = g_wantPaused.load();
	if (want && coreState == CORE_RUNNING_CPU) {
		Core_Break(BreakReason::UIPause);
	} else if (!want && coreState == CORE_STEPPING_CPU && Core_BreakReason() == BreakReason::UIPause) {
		Core_Resume();
	}

	g_vblanks = __DisplayGetNumVblanks();
	if (coreState == CORE_RUNNING_CPU) {
		g_frames++;
		if (g_frames == 1)
			MBTEST("psp engine first frame");
	}
	const double now = time_now_d();
	if (g_perfOn.load(std::memory_order_relaxed))
		PerfFrame(now, coreState == CORE_RUNNING_CPU);
	// Diagnostics: the render size once the game has drawn (and again if it changes).
	if (g_frames >= 30 || g_frames == 2) {
		const CoreParameter &cp = PSP_CoreParameter();
		if (cp.renderWidth != g_infoRenderW || cp.renderHeight != g_infoRenderH) {
			g_infoRenderW = cp.renderWidth;
			g_infoRenderH = cp.renderHeight;
			SendEngineInfo();
		}
	}
	if (now - g_lastLog >= 5.0) {
		g_lastLog = now;
		// While paused (CORE_STEPPING_CPU) neither frames nor PSP vblanks advance.
		MBTEST("psp engine frames %lld vblanks %lld", (long long)g_frames, (long long)g_vblanks.load());
	}
}

void MbBridge_NoteRequestedBackend(int backend) {
	g_requestedBackend = backend;
	std::lock_guard<std::mutex> guard(g_fallbackLock);
	g_fallbackReason.clear();
}

void MbBridge_NoteBackendFallback(const char *reason) {
	std::lock_guard<std::mutex> guard(g_fallbackLock);
	if (g_fallbackReason.empty() && reason)
		g_fallbackReason = reason;
	MBTEST("psp engine backend fallback: %s", reason ? reason : "");
}

void MbBridge_OnPauseRequested() {
	CallJava(MB_PAUSE_REQUESTED, "", 0, true);
}

void MbBridge_OnBootFailed(const char *error) {
	MBTEST("psp engine boot failed: %s", error ? error : "");
}

void MbBridge_RetryStopLater() {
	// Closures run in NativeFrame before the queued messages; a message posted from one is seen
	// by the screens in the next frame.
	System_RunOnMainThread([]() {
		System_PostUIMessage(UIMessage::REQUEST_GAME_STOP);
	});
}

// ---------------------------------------------------------------- JNI (org.ppsspp.ppsspp.MbBridge)

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_nativeSetActive(JNIEnv *env, jclass clazz) {
	if (!g_bridgeClass) {
		g_bridgeClass = (jclass)env->NewGlobalRef(clazz);
		g_onNative = env->GetStaticMethodID(clazz, "onNative", "(ILjava/lang/String;IZ)V");
		if (!g_onNative && env->ExceptionCheck())
			env->ExceptionClear();
	}
	g_active = true;
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_setPaused(JNIEnv *, jclass, jboolean paused) {
	g_wantPaused = paused != JNI_FALSE;
}

// the speed buttons (UI-45): PPSSPP's alternative speed (CUSTOM1) at the asked speed — any
// percent (150, 200, 300, 400 faster; 75, 50, 25 slower: its frame limit is the emulation's pace)
// — with the game's sound off; 1 or 100: the normal speed and the saved values back (they are never
// written as the game's own). 2 (an older app): 200 %.
extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_setSpeed(JNIEnv *, jclass, jint speed) {
	const int percent = speed <= 1 ? 100 : speed <= 4 ? speed * 100 : std::clamp<int>(speed, 10, 1000);
	const bool changed = percent != 100;
	System_RunOnMainThread([changed, percent]() {
		static int savedLimit = -1, savedVolume = -1;
		if (changed) {
			if (savedLimit < 0) {
				savedLimit = g_Config.iFpsLimit1;
				savedVolume = g_Config.iGameVolume;
			}
			g_Config.iFpsLimit1 = std::max(1, 60 * percent / 100);
			g_Config.iGameVolume = 0;
			PSP_CoreParameter().fpsLimit = FPSLimit::CUSTOM1;
		} else {
			PSP_CoreParameter().fpsLimit = FPSLimit::NORMAL;
			if (savedLimit >= 0) {
				g_Config.iFpsLimit1 = savedLimit;
				g_Config.iGameVolume = savedVolume;
				savedLimit = savedVolume = -1;
			}
		}
	});
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_saveState(JNIEnv *, jclass, jint slot) {
	const int s = slot;
	System_RunOnMainThread([s]() { DoStateOp(true, s); });
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_loadState(JNIEnv *, jclass, jint slot) {
	const int s = slot;
	System_RunOnMainThread([s]() { DoStateOp(false, s); });
}

extern "C" JNIEXPORT jboolean JNICALL Java_org_ppsspp_ppsspp_MbBridge_hasState(JNIEnv *, jclass, jint slot) {
	const std::string prefix = CurrentPrefix();
	if (prefix.empty())
		return JNI_FALSE;
	// Same file SaveState::SaveSlot writes (STATE_EXTENSION "ppst"); checked on disk because
	// SaveState::HasSaveInSlot reads a cache owned by the emu thread.
	return File::Exists(SaveState::GenerateSaveSlotPath(prefix, (int)slot, "ppst")) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_stopGame(JNIEnv *, jclass) {
	// EmuScreen switches to MbStoppedScreen; its destructor shuts the emulator down
	// (PSP_Shutdown) and saves the config. Retried while a boot is pending.
	System_PostUIMessage(UIMessage::REQUEST_GAME_STOP);
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_resetGame(JNIEnv *, jclass) {
	// EmuScreen restarts the boot (ignored while a boot is pending); onGameStarted follows.
	System_PostUIMessage(UIMessage::REQUEST_GAME_RESET);
}

// (owner, 2026-12-13 23:32: «why restart the game?») two phones with the same game play together with no restart: every
// phone runs the built-in ad-hoc server from its start, and Emuvo tells the engine, while the game runs, which phone's
// server to use. The game connects to it when it opens its own multiplayer (sceNetAdhocctlInit reads it then).
extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_setAdhocServer(JNIEnv *env, jclass, jstring server) {
	if (server == nullptr) return;
	const char *c = env->GetStringUTFChars(server, nullptr);
	if (c == nullptr) return;
	std::string s(c);
	env->ReleaseStringUTFChars(server, c);
	if (s.empty() || s.size() > 64) return;
	g_Config.bEnableWlan = true;
	g_Config.sProAdhocServer = s;
	__android_log_print(ANDROID_LOG_DEBUG, "MBTEST", "psp adhoc server now %s", s.c_str());
}

extern "C" JNIEXPORT jlong JNICALL Java_org_ppsspp_ppsspp_MbBridge_vblanks(JNIEnv *, jclass) {
	return (jlong)g_vblanks.load();
}

extern "C" JNIEXPORT jstring JNICALL Java_org_ppsspp_ppsspp_MbBridge_gameId(JNIEnv *env, jclass) {
	std::string id;
	{
		std::lock_guard<std::mutex> guard(g_idLock);
		id = g_gameId;
	}
	return env->NewStringUTF(id.c_str());
}

extern "C" JNIEXPORT void JNICALL Java_org_ppsspp_ppsspp_MbBridge_setPerfEnabled(JNIEnv *, jclass, jboolean on) {
	// Read when the next game starts (MbBridge_OnGameStarted).
	g_perfJava = on != JNI_FALSE;
}
