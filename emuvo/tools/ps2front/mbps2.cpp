// Emuvo PS2 frontend (libmbps2.so): runs the ARMSX2 libretro core (armsx2_libretro, GPL-3.0+,
// built from ARMSX2's pcsx2-libretro for Android with its Vulkan renderer) inside Emuvo's PS2
// game screen (app.emuvo.armsx2.MbArmsx2Activity / Ps2Retro).
//
// What a libretro frontend such as RetroArch does for this core, and nothing more:
//  - the environment callback (folders, core options, Vulkan hardware rendering, rumble, logging);
//  - Vulkan: our own VkInstance; the core creates the VkDevice through the context negotiation
//    interface (it adopts our instance); the game screen's window is handed to the core
//    (mb_armsx2_set_window) and its GS presents each frame to it itself, in one step: the core
//    draws the picture (aspect, scale, black bars) straight into its own swapchain on that window,
//    with no copy here; frames are counted with mb_armsx2_presented_frames;
//  - audio: the core's 48 kHz stereo samples go through a ring buffer to an AAudio stream, and the
//    emulation is paced by that stream (no faster than the PS2: the 120 Hz screen of a phone does
//    not speed the game up);
//  - input: two pads (buttons and both sticks) set from Java: the phone's own on port 0, the
//    second phone with the screen on port 1;
//  - save states through retro_serialize / retro_unserialize, written to files chosen by Java;
//  - a file system (libretro VFS) for games kept only in the Emuvo folder: Java opens the
//    content:// document and passes "/mbfd/<fd>/game.<ext>"; that path is served from the open
//    descriptor (the core cannot open such a document by path). Every other path is left to the OS.
//
// One game per process. Every core call happens on the emulation thread started by start().
//
// The same file builds the N64 frontend (libmbn64.so, app.emuvo.n64.N64Retro, Mupen64Plus-Next
// with GLideN64): build-ps2front.sh compiles it a second time with MB_N64=1, which changes the
// core library, the JNI class, the log tag, and turns on what that core needs from a frontend:
// a frame clock (the core does not keep the console's speed itself), the game file read into
// memory (need_fullpath false) and the cartridge save (RETRO_MEMORY_SAVE_RAM) kept in a file.
//
// N64 runs GLideN64 (OpenGL ES): MB_N64 builds an EGL path next to the Vulkan one (PS2) and accepts
// only an OpenGL ES hardware context.
//
// Copyright 2026 Emuvo authors. SPDX-License-Identifier: MIT (Emuvo's own code; the N64 build
// runs in a process with GLideN64, GPL-2.0 only, so it carries no GPL-3.0 code)

#include <jni.h>
#include <link.h>
#include <sys/mman.h>
#include <unistd.h>
#include <cstring>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <aaudio/AAudio.h>
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <poll.h>
#include <pthread.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <unistd.h>

#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <vulkan/vulkan.h>


#include <EGL/egl.h>
#include <GLES3/gl3.h>

#include "libretro.h"
#include "libretro_vulkan.h"
#if !MB_N64
// PS2: the game's sound is time-stretched when the emulation runs below full speed (as ARMSX2's own
// app does with PCSX2's TimeStretch): SoundTouch, LGPL-2.1-or-later, a copy in soundtouch/
#include "SoundTouch.h"
#endif

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cerrno>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <functional>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <thread>
#include <vector>

#ifndef MB_N64
#define MB_N64 0
#endif
// The Arcade frontend (libmbarcade.so, app.emuvo.arcade.ArcadeRetro, package C+D completion): compact
// MAME's libretro core, which draws in software (no hardware context): the N64 build's OpenGL ES path
// (EGL context, frame clock, the window blit) with the core's pixels uploaded into its framebuffer
// each frame (MB_SOFT). MAME as a whole is GPL-2.0 (its libretro OSD files carry no licence of their
// own), so it runs in a process of its own (":arcade") with this MIT frontend and no GPL-3.0 code.
#ifndef MB_ARCADE
#define MB_ARCADE 0
#endif
// (Dev 2026-12-20, owner «барлық эмуляторларды қос») The PS Vita frontend (libmbvita.so, app.emuvo.vita.VitaRetro):
// Vita3K's libretro core draws with Vulkan the standard libretro way (set_image), so unlike ARMSX2 this frontend
// presents the picture itself: its own swapchain on the game screen's window, the core's image blitted into it
// (MB_PRESENT). The rest is the PS2 build (Vulkan negotiation, audio, input, states).
#ifndef MB_VITA
#define MB_VITA 0
#endif
#if MB_VITA
#define TAG "MbVita"
#define MB_CORE_TAG "MbVitaCore"
#define MB_CORE_LIB "libvita3k_libretro_android.so"
#define MB_JNI_PREFIX Java_app_emuvo_vita_VitaRetro_
#define MB_SYSTEM "PS Vita"
#define MB_CLOCK_PACED 1
#define MB_STATE_LEN_PREFIX 0
#define MB_PRESENT 1
#elif MB_ARCADE
#undef MB_N64
#define MB_N64 1
#define MB_SOFT 1
#define TAG "MbArcade"
#define MB_CORE_TAG "MbArcadeCore"
#define MB_CORE_LIB "libmame_compact_libretro_android.so"
#define MB_JNI_PREFIX Java_app_emuvo_arcade_ArcadeRetro_
#define MB_SYSTEM "Arcade"
#define MB_CLOCK_PACED 1
#define MB_STATE_LEN_PREFIX 0
#elif MB_N64
#define TAG "MbN64"
#define MB_CORE_LIB "libmupen64plus_next_gles3_libretro_android.so"
#define MB_JNI_PREFIX Java_app_emuvo_n64_N64Retro_
#define MB_SYSTEM "N64"
#define MB_CLOCK_PACED 1
#define MB_STATE_LEN_PREFIX 0
#else
#define TAG "MbPs2"
#define MB_CORE_LIB "libarmsx2_libretro_android.so"
#define MB_JNI_PREFIX Java_app_emuvo_armsx2_Ps2Retro_
#define MB_SYSTEM "PS2"
#define MB_CLOCK_PACED 0
#define MB_STATE_LEN_PREFIX 1
#endif
#ifndef MB_SOFT
#define MB_SOFT 0
#endif
#ifndef MB_PRESENT
#define MB_PRESENT 0
#endif
// PS2 (2026-12-28): on Qualcomm Adreno phones the game may run on the open Turnip driver Emuvo carries
// (tools/ps2front/turnip) instead of the phone's own, inside this process only (libadrenotools)
#define MB_TURNIP (!MB_N64 && !MB_VITA)
#if MB_TURNIP
#include <adrenotools/driver.h>
#include <sys/system_properties.h>
#endif
#ifndef MB_CORE_TAG
#define MB_CORE_TAG (MB_N64 ? "MbN64Core" : "MbPs2Core")
#endif
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

using Clock = std::chrono::steady_clock;

// ------------------------------------------------------------------ the core's entry points

struct Core {
	void* lib = nullptr;
	void (*set_environment)(retro_environment_t) = nullptr;
	void (*set_video_refresh)(retro_video_refresh_t) = nullptr;
	void (*set_audio_sample)(retro_audio_sample_t) = nullptr;
	void (*set_audio_sample_batch)(retro_audio_sample_batch_t) = nullptr;
	void (*set_input_poll)(retro_input_poll_t) = nullptr;
	void (*set_input_state)(retro_input_state_t) = nullptr;
	void (*init)(void) = nullptr;
	void (*deinit)(void) = nullptr;
	void (*get_system_av_info)(retro_system_av_info*) = nullptr;
	bool (*load_game)(const retro_game_info*) = nullptr;
	void (*unload_game)(void) = nullptr;
	void (*run)(void) = nullptr;
	void (*reset)(void) = nullptr;
	void (*get_system_info)(retro_system_info*) = nullptr;
	void* (*get_memory_data)(unsigned) = nullptr;
	size_t (*get_memory_size)(unsigned) = nullptr;
	size_t (*serialize_size)(void) = nullptr;
	bool (*serialize)(void*, size_t) = nullptr;
	bool (*unserialize)(const void*, size_t) = nullptr;
};
Core core;

bool readGame(const std::string& path, std::vector<uint8_t>& out);
void loadSaveRam();
void storeSaveRam();

template <typename T>
bool sym(T& out, const char* name) {
	out = reinterpret_cast<T>(dlsym(core.lib, name));
	if (!out) LOGE("core has no %s", name);
	return out != nullptr;
}
// Emuvo's ARMSX2 core: mb_armsx2_set_turbo (the 2× button), null in other cores
void (*g_setTurbo)(int) = nullptr;
// Emuvo's ARMSX2 core: mb_armsx2_set_speed (the speed buttons at any speed, percent); an older
// core has the turbo only
void (*g_setSpeedPct)(int) = nullptr;
// Emuvo's ARMSX2 core: mb_armsx2_set_free_running (the GS thread does not wait for this frontend)
void (*g_setFreeRun)(int) = nullptr;
void (*g_setPortDevice)(unsigned, unsigned) = nullptr; // retro_set_controller_port_device
// Emuvo's ARMSX2 core presents to the game screen's window itself (one step, no blit here):
// mb_armsx2_set_window (the window, or null), mb_armsx2_set_paused (the VM's pause),
// mb_armsx2_presented_frames (frames presented so far: this frontend's frame count)
void (*g_setWindow)(void*) = nullptr;
void (*g_setCorePaused)(int) = nullptr;
unsigned long long (*g_presented)() = nullptr;
std::mutex g_winMx;          // the window handed to the core: one change at a time, in order
bool g_windowHandedOver = false; // the emulation thread has given the core its first window


void coreExit(int code);
// The core's own calls of exit() / _exit() go to coreExit instead (its PLT slots rewritten after
// dlopen): Mupen64Plus-Next ends the process on an emulation error (N64 240p Test Suite), and
// exit() then runs every library's static destructors while the game screen still draws, which
// crashed in Android's own text layout (job 1126-2051-n64v3). Returns how many slots were changed.
int redirectCoreExit(const char* libName) {
	struct Ctx { const char* name; int n; } ctx{libName, 0};
	dl_iterate_phdr([](struct dl_phdr_info* info, size_t, void* data) -> int {
		auto* c = static_cast<Ctx*>(data);
		if (!info->dlpi_name || !std::strstr(info->dlpi_name, c->name)) return 0;
		const ElfW(Dyn)* dyn = nullptr;
		for (int i = 0; i < info->dlpi_phnum; i++)
			if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) dyn = reinterpret_cast<const ElfW(Dyn)*>(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
		if (!dyn) return 1;
		// (2026-12-22, w735: 32-bit ARM crashed here) 64-bit ARM relocates with Rela entries, 32-bit ARM with Rel
		// (DT_REL / DT_RELSZ, 8 bytes, ELF32_R_SYM); DT_PLTREL says which the PLT's use
#if defined(__LP64__)
		using Rel = ElfW(Rela);
		const ElfW(Sxword) relTag = DT_RELA, relSzTag = DT_RELASZ;
		auto symOf = [](ElfW(Xword) info) { return ELF64_R_SYM(info); };
#else
		using Rel = ElfW(Rel);
		const ElfW(Sword) relTag = DT_REL, relSzTag = DT_RELSZ;
		auto symOf = [](ElfW(Word) info) { return ELF32_R_SYM(info); };
#endif
		const ElfW(Sym)* symtab = nullptr; const char* strtab = nullptr; const Rel* jmprel = nullptr; size_t relsz = 0;
		const Rel* rela = nullptr; size_t relasz = 0;
		for (const ElfW(Dyn)* d = dyn; d->d_tag != DT_NULL; d++) {
			if (d->d_tag == DT_SYMTAB) symtab = reinterpret_cast<const ElfW(Sym)*>(info->dlpi_addr + d->d_un.d_ptr);
			else if (d->d_tag == DT_STRTAB) strtab = reinterpret_cast<const char*>(info->dlpi_addr + d->d_un.d_ptr);
			else if (d->d_tag == DT_JMPREL) jmprel = reinterpret_cast<const Rel*>(info->dlpi_addr + d->d_un.d_ptr);
			else if (d->d_tag == DT_PLTRELSZ) relsz = d->d_un.d_val;
			else if (d->d_tag == relTag) rela = reinterpret_cast<const Rel*>(info->dlpi_addr + d->d_un.d_ptr);
			else if (d->d_tag == relSzTag) relasz = d->d_un.d_val;
			else if (d->d_tag == DT_PLTREL && d->d_un.d_val != static_cast<decltype(d->d_un.d_val)>(relTag)) return 1; // not this ABI's kind
		}
		if (!symtab || !strtab) return 1;
		long page = sysconf(_SC_PAGESIZE);
		// PLT slots (calls) and GOT entries (a library built with -fno-plt)
		auto patch = [&](const Rel* r, size_t count) {
			for (size_t i = 0; r && i < count; i++) {
				const char* n = strtab + symtab[symOf(r[i].r_info)].st_name;
				if (std::strcmp(n, "exit") != 0 && std::strcmp(n, "_exit") != 0 && std::strcmp(n, "_Exit") != 0) continue;
				auto* slot = reinterpret_cast<void**>(info->dlpi_addr + r[i].r_offset);
				auto pg = reinterpret_cast<uintptr_t>(slot) & ~static_cast<uintptr_t>(page - 1);
				if (mprotect(reinterpret_cast<void*>(pg), page, PROT_READ | PROT_WRITE) != 0) continue;
				*slot = reinterpret_cast<void*>(&coreExit);
				c->n++;
			}
		};
		patch(jmprel, relsz / sizeof(Rel));
		patch(rela, relasz / sizeof(Rel));
		return 1;
	}, &ctx);
	return ctx.n;
}

bool loadCore() {
	if (core.lib) return true;
	// by name: the app's library folder is in this library's search path (the core is not loaded
	// through Java, see Ps2Retro)
	core.lib = dlopen(MB_CORE_LIB, RTLD_NOW | RTLD_GLOBAL);
	if (!core.lib) {
		LOGE("dlopen core: %s", dlerror());
		return false;
	}
	// Emuvo's ARMSX2 core: its turbo speed for the 2× button (missing in other cores: no 2× there
	// through the core; N64 runs faster through this frontend's own clock)
	g_setTurbo = reinterpret_cast<void (*)(int)>(dlsym(core.lib, "mb_armsx2_set_turbo"));
	g_setSpeedPct = reinterpret_cast<void (*)(int)>(dlsym(core.lib, "mb_armsx2_set_speed"));
	g_setFreeRun = reinterpret_cast<void (*)(int)>(dlsym(core.lib, "mb_armsx2_set_free_running"));
	g_setWindow = reinterpret_cast<void (*)(void*)>(dlsym(core.lib, "mb_armsx2_set_window"));
	g_setCorePaused = reinterpret_cast<void (*)(int)>(dlsym(core.lib, "mb_armsx2_set_paused"));
	g_presented = reinterpret_cast<unsigned long long (*)()>(dlsym(core.lib, "mb_armsx2_presented_frames"));
	g_setPortDevice = reinterpret_cast<void (*)(unsigned, unsigned)>(dlsym(core.lib, "retro_set_controller_port_device"));
	LOGI("core exit() calls redirected: %d", redirectCoreExit(MB_CORE_LIB));
	return sym(core.set_environment, "retro_set_environment") && sym(core.set_video_refresh, "retro_set_video_refresh")
		&& sym(core.set_audio_sample, "retro_set_audio_sample")
		&& sym(core.set_audio_sample_batch, "retro_set_audio_sample_batch")
		&& sym(core.set_input_poll, "retro_set_input_poll") && sym(core.set_input_state, "retro_set_input_state")
		&& sym(core.init, "retro_init") && sym(core.deinit, "retro_deinit")
		&& sym(core.get_system_av_info, "retro_get_system_av_info") && sym(core.load_game, "retro_load_game")
		&& sym(core.unload_game, "retro_unload_game") && sym(core.run, "retro_run") && sym(core.reset, "retro_reset")
		&& sym(core.serialize_size, "retro_serialize_size") && sym(core.serialize, "retro_serialize")
		&& sym(core.unserialize, "retro_unserialize") && sym(core.get_system_info, "retro_get_system_info")
		&& sym(core.get_memory_data, "retro_get_memory_data") && sym(core.get_memory_size, "retro_get_memory_size");
}

// ------------------------------------------------------------------ state shared with Java

JavaVM* g_vm = nullptr;
jclass g_cls = nullptr; // app.emuvo.armsx2.Ps2Retro (global ref)
jmethodID g_onRumble = nullptr, g_onStarted = nullptr, g_onEnded = nullptr;

std::string g_systemDir;
std::string g_gamePath;
std::string g_saveRamPath; // cartridge save file (MB_N64; empty: none)
std::vector<uint8_t> g_gameData; // the game read into memory, for a core with need_fullpath false
std::map<std::string, std::string> g_options;
/** the core's own defaults (the first value of each SET_VARIABLES entry), for keys not set above */
std::map<std::string, std::string> g_defaults;
std::mutex g_optionsMx;
std::atomic<bool> g_optionsDirty{false};


std::atomic<bool> g_running{false}, g_stop{false}, g_paused{false}, g_started{false};
// on the heap and never destroyed: a core that calls exit() (Mupen64Plus-Next does on an emulation
// error, e.g. with the N64 240p Test Suite) runs the static destructors, and a joinable std::thread
// there aborts the process with std::terminate (job 1126-1810-n64d); the exit is noted instead
std::thread& g_thread = *new std::thread();
std::atomic<bool> g_exitNoted{false};
JNIEnv* attachedEnv();
// the core asked to end the process (its exit() slot points here): the game screen is told the
// game cannot go on (error toast, back to the library, which ends the process) and this thread
// stays here; nothing of the process is torn down under the screen
#if MB_ARCADE
// MAME's lines about the ROM set it could not load ("pacman.6e NOT FOUND", "WRONG CHECKSUMS"), for the
// screen's message when the game does not start (Arcade: which files of the ROM set are missing)
std::mutex g_romMx;
std::string g_romProblems;
#endif

void coreExit(int code) {
	if (!g_exitNoted.exchange(true)) {
		LOGE("the core asked to end the process (exit %d) while the game was running", code);
		if (g_thread.joinable() && g_thread.get_id() == std::this_thread::get_id()) g_thread.detach();
		// told from a fresh thread of its own (the core's thread may be in a state where calls into
		// Java fail: "told: no" from a core thread, job 1127-0046-n64v5)
		std::string why;
		std::thread([&why]() {
			JNIEnv* env = nullptr;
			JavaVMAttachArgs args{JNI_VERSION_1_6, "n64-exit", nullptr};
			if (g_vm->AttachCurrentThread(&env, &args) != JNI_OK || !env) { why = "no JNI"; return; }
			if (!g_cls || !g_onEnded) { why = "no Java callback"; g_vm->DetachCurrentThread(); return; }
			std::string text = "the emulator stopped on this game";
#if MB_ARCADE
			{
				std::lock_guard<std::mutex> l(g_romMx);
				if (!g_romProblems.empty()) text = "ROM set incomplete: " + g_romProblems;
			}
#endif
			jstring msg = env->NewStringUTF(text.c_str());
			env->CallStaticVoidMethod(g_cls, g_onEnded, msg);
			if (env->ExceptionCheck()) {
				jthrowable t = env->ExceptionOccurred(); env->ExceptionClear();
				jclass tc = env->GetObjectClass(t);
				jmethodID ts = env->GetMethodID(tc, "toString", "()Ljava/lang/String;");
				auto js = static_cast<jstring>(env->CallObjectMethod(t, ts));
				if (env->ExceptionCheck()) env->ExceptionClear();
				if (js) { const char* c = env->GetStringUTFChars(js, nullptr); why = c ? c : "exception"; if (c) env->ReleaseStringUTFChars(js, c); }
			} else why = "yes";
			env->DeleteLocalRef(msg);
			g_vm->DetachCurrentThread();
		}).join();
		LOGE("game screen told: %s (from a %s thread)", why.c_str(),
				g_thread.get_id() == std::this_thread::get_id() ? "emulation" : "core");
		g_running = false;
	}
	for (;;) std::this_thread::sleep_for(std::chrono::seconds(60));
}
std::atomic<int> g_frames{0};
// measurements (nativeStats): core runs, long gaps between new frames, audio running dry / overflowing
std::atomic<int64_t> g_runs{0}, g_longFrames{0}, g_underruns{0}, g_overflowFrames{0}, g_audioIn{0};
auto g_statsSince = std::chrono::steady_clock::now();
std::atomic<int> g_maxGapUs{0}, g_lastGapUs{0};
std::atomic<bool> g_audioActive{false};
// ARMSX2: frames the core presented, the time between them (nativeStats)
std::atomic<int64_t> g_presentUs{0}, g_presentN{0}, g_presentMaxUs{0};
// the speed buttons (nativeSetSpeed, UI-45): percent of the console's speed (100 = its own; N64's
// frame clock runs any: 150-400 faster, 75-25 slower; ARMSX2's turbo is on above 100), no sound
// while it is not 100
std::atomic<int> g_speed{100};

std::atomic<uint32_t> g_buttons{0};
// (Dev 2026-12-20, retro computers) keys of a physical keyboard held (RETROK_*), for the cores that read the keyboard
std::atomic<uint8_t> g_keys[RETROK_LAST];
std::atomic<int16_t> g_axes[4];
// players 2-8 (gamepads of their own, the second phone with the screen; nativeSetPortButtons /
// nativeSetPortAxis): index = the core's port, 0 unused (port 0 is g_buttons / g_axes)
constexpr unsigned MB_PORTS = 8;
std::atomic<uint32_t> g_portButtons[MB_PORTS];
std::atomic<int16_t> g_portAxes[MB_PORTS][4];
// the ports the core was told have a controller (retro_set_controller_port_device), and how many
// the game screen asks for (nativeOpenPort): opened on the core's thread before its next frame
int g_portsOpen = 0;
std::atomic<int> g_portsWanted{2};

// «Сетевая игра» (nativeNetStart / nativeNetStartMany): lockstep netplay over connected TCP sockets.
// Every phone starts the game from the beginning and runs the same frames with the same input: each
// frame's local input is sent NET_DELAY frames ahead, a frame runs once every phone's input for it is
// here. The host is phone 0 and holds a socket to each guest (guest i: phone i+1); a guest holds one to
// the host, which passes each phone's input on to the others (owner, 2026-12-13: as many phones as
// the game has players). Phone k plays port k and, with netplay and streaming together, the ports past
// the phones in turn (two phones on four ports: 0 and 2, 1 and 3; PlayerPorts.netShare on the Java
// side): its packet of a frame carries every port it plays, the rest of the ports are idle that frame.
constexpr int NET_DELAY_TWO = 2, NET_DELAY_MORE = 3; // (owner, 2026-12-13: as little delay as possible)
int g_netDelay = NET_DELAY_TWO;
constexpr int NET_TIMEOUT_MS = 30000;
struct NetInput {
	uint16_t buttons = 0;
	int16_t axes[4] = {0, 0, 0, 0};
};
std::vector<int> g_netFds; // set before nativeStart (host: each guest's, in port order; guest: the host's); empty: no netplay
bool g_netHost = false;
int g_netLocal = 0;    // this phone (its own port)
int g_netPlayers = 2;  // phones playing (phones 0 … g_netPlayers-1)
int g_netPorts = 2;    // the console's ports in the game (each phone's own and its share of the rest)
bool g_netOn = false;  // during the game: input comes from g_netCur
std::atomic<int> g_netState{0}; // 0 off, 1 on, 2 ended (a phone left / a connection broke)
struct NetPort {
	uint8_t port;
	NetInput in;
};
std::deque<std::vector<NetPort>> g_netQ[MB_PORTS]; // each phone's packets (its ports' input) of the frames to come
NetInput g_netCur[MB_PORTS];
uint32_t g_netFrame = 0;

// rumble from the core's CPU thread, passed on to Java by the emulation thread
std::atomic<uint16_t> g_rumble[2][2]; // port 0/1: weak, strong
uint16_t g_rumbleSent[2][2];

double g_fps = 59.94;
double g_sampleRate = 48000.0;

// commands run on the emulation thread between frames (save, load, reset)
std::mutex g_cmdMx;
std::deque<std::function<void()>> g_cmds;

void runOnEmuThread(std::function<void()> f) {
	std::lock_guard<std::mutex> l(g_cmdMx);
	g_cmds.push_back(std::move(f));
}

void drainCommands() {
	for (;;) {
		std::function<void()> f;
		{
			std::lock_guard<std::mutex> l(g_cmdMx);
			if (g_cmds.empty()) return;
			f = std::move(g_cmds.front());
			g_cmds.pop_front();
		}
		f();
	}
}

// ------------------------------------------------------------------ audio: ring buffer + AAudio

constexpr int32_t kRingFrames = 16384; // stereo frames, ~340 ms
int16_t g_ring[kRingFrames * 2];
std::atomic<int64_t> g_ringWrite{0}, g_ringRead{0};
AAudioStream* g_stream = nullptr;
std::atomic<bool> g_streamDead{false};
std::mutex g_audioMx;
std::atomic<int32_t> g_burstFrames{192};

int64_t ringFill() { return g_ringWrite.load(std::memory_order_acquire) - g_ringRead.load(std::memory_order_acquire); }

aaudio_data_callback_result_t audioCallback(AAudioStream*, void*, void* audioData, int32_t numFrames) {
	int16_t* out = static_cast<int16_t*>(audioData);
	int64_t r = g_ringRead.load(std::memory_order_relaxed);
	int64_t avail = g_ringWrite.load(std::memory_order_acquire) - r;
	int32_t n = static_cast<int32_t>(std::min<int64_t>(avail, numFrames));
	for (int32_t i = 0; i < n; i++) {
		int32_t idx = static_cast<int32_t>((r + i) % kRingFrames) * 2;
		out[i * 2] = g_ring[idx];
		out[i * 2 + 1] = g_ring[idx + 1];
	}
	if (n < numFrames) {
		std::memset(out + n * 2, 0, static_cast<size_t>(numFrames - n) * 4);
		if (g_audioActive.load(std::memory_order_relaxed)) g_underruns.fetch_add(1, std::memory_order_relaxed);
	}
	g_ringRead.store(r + n, std::memory_order_release);
	return AAUDIO_CALLBACK_RESULT_CONTINUE;
}

void audioError(AAudioStream*, void*, aaudio_result_t error) {
	LOGW("audio stream error %d (device change?)", error);
	g_streamDead = true; // reopened by the emulation thread
}

void closeAudio() {
	std::lock_guard<std::mutex> l(g_audioMx);
	if (g_stream) {
		AAudioStream_requestStop(g_stream);
		AAudioStream_close(g_stream);
		g_stream = nullptr;
	}
}

bool openAudio() {
	closeAudio();
	std::lock_guard<std::mutex> l(g_audioMx);
	AAudioStreamBuilder* b = nullptr;
	if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return false;
	AAudioStreamBuilder_setSampleRate(b, static_cast<int32_t>(g_sampleRate + 0.5));
	AAudioStreamBuilder_setChannelCount(b, 2);
	AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
	AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
	AAudioStreamBuilder_setSharingMode(b, AAUDIO_SHARING_MODE_SHARED);
	AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
	AAudioStreamBuilder_setDataCallback(b, audioCallback, nullptr);
	AAudioStreamBuilder_setErrorCallback(b, audioError, nullptr);
	aaudio_result_t r = AAudioStreamBuilder_openStream(b, &g_stream);
	AAudioStreamBuilder_delete(b);
	if (r != AAUDIO_OK || !g_stream) {
		LOGE("audio open failed %d", r);
		g_stream = nullptr;
		return false;
	}
	g_streamDead = false;
	if (AAudioStream_requestStart(g_stream) != AAUDIO_OK) LOGW("audio start failed");
	int32_t burst = AAudioStream_getFramesPerBurst(g_stream);
	if (burst > 0) {
		g_burstFrames = burst;
		// two bursts in the device's own buffer (less glitching on busy phones, little latency)
		AAudioStream_setBufferSizeInFrames(g_stream, burst * 2);
	}
	LOGI("audio %d Hz, burst %d frames, buffer %d", AAudioStream_getSampleRate(g_stream), burst,
		AAudioStream_getBufferSizeInFrames(g_stream));
	return true;
}

void setAudioPaused(bool paused) {
	std::lock_guard<std::mutex> l(g_audioMx);
	if (!g_stream) return;
	if (paused) AAudioStream_requestPause(g_stream);
	else AAudioStream_requestStart(g_stream);
}

// Dynamic rate control (as RetroArch does): the game's samples are resampled by a ratio a little
// above or below 1 (at most 0.5 %) so the queue stays near its target although the device's clock
// and the PS2's 48 kHz never agree exactly. The game's speed is not changed for the sound.
std::atomic<double> g_drcRatio{1.0};
double g_resamplePos = 0.0; // position between g_prevL/R and the next input frame
int16_t g_prevL = 0, g_prevR = 0;

void ringPush(int16_t l, int16_t r, int64_t& w, int64_t limit, int64_t& dropped) {
	if (w >= limit) {
		dropped++;
		return;
	}
	int32_t idx = static_cast<int32_t>(w % kRingFrames) * 2;
	g_ring[idx] = l;
	g_ring[idx + 1] = r;
	w++;
}

#if !MB_N64
// ---- PS2: time stretch -------------------------------------------------------------------------
// The PS2's speed changes with the scene (a heavy one runs at 80 % on a phone): its sound then
// comes slower than the device plays it, the queue ran dry and the sound stuttered ("froze"); the
// ±0.5 % rate control below cannot cover that. As PCSX2 / ARMSX2's app do, the sound is stretched
// in time instead (same pitch, longer): the tempo follows the speed the game's sound comes at,
// corrected by how full the queue is, so the queue stays near its target and never runs dry.
soundtouch::SoundTouch* g_stretch = nullptr;
double g_tempo = 1.0, g_speedEst = 1.0;
int64_t g_rateFrames = 0;
std::chrono::steady_clock::time_point g_rateSince{};
std::vector<float> g_stIn, g_stOut;

/** Started again: after a pause, a load, at start (old sound and old speed are forgotten). */
void stretchReset() {
	if (!g_stretch) {
		g_stretch = new soundtouch::SoundTouch();
		g_stretch->setChannels(2);
		// PCSX2's settings for its TimeStretch (sequence 30 ms, seek window 20 ms, overlap 10 ms)
		g_stretch->setSetting(SETTING_USE_QUICKSEEK, 0);
		g_stretch->setSetting(SETTING_USE_AA_FILTER, 0);
		g_stretch->setSetting(SETTING_SEQUENCE_MS, 30);
		g_stretch->setSetting(SETTING_SEEKWINDOW_MS, 20);
		g_stretch->setSetting(SETTING_OVERLAP_MS, 10);
	}
	g_stretch->setSampleRate(static_cast<unsigned>(g_sampleRate + 0.5));
	g_stretch->clear();
	g_stretch->setTempo(1.0);
	g_tempo = 1.0;
	g_speedEst = 1.0;
	g_rateFrames = 0;
	g_rateSince = std::chrono::steady_clock::now();
}

void stretchPush(const int16_t* data, size_t frames) {
	if (!g_stretch) stretchReset();
	// the speed the game's sound comes at (1 = full speed), measured over ~0.2 s, smoothed
	auto now = std::chrono::steady_clock::now();
	g_rateFrames += static_cast<int64_t>(frames);
	double dt = std::chrono::duration<double>(now - g_rateSince).count();
	if (dt >= 0.2) {
		double rate = std::clamp(g_rateFrames / (dt * g_sampleRate), 0.05, 2.0);
		g_speedEst = dt > 1.0 ? rate : g_speedEst * 0.6 + rate * 0.4; // after a long gap: start from now
		g_rateFrames = 0;
		g_rateSince = now;
	}
	// queue above its target: a little faster, below: a little slower (at most ±20 %)
	double target = std::max(g_sampleRate * 0.060, 3.0 * g_burstFrames.load());
	double err = std::clamp((static_cast<double>(ringFill()) - target) / target, -1.0, 1.0);
	double tempo = std::clamp(g_speedEst * (1.0 + 0.2 * err), 0.25, 1.25);
	if (std::abs(tempo - g_tempo) > 0.005) {
		g_tempo = tempo;
		g_stretch->setTempo(tempo);
	}
	g_stIn.resize(frames * 2);
	for (size_t i = 0; i < frames * 2; i++) g_stIn[i] = data[i] * (1.0f / 32768.0f);
	g_stretch->putSamples(g_stIn.data(), static_cast<unsigned>(frames));
	int64_t w = g_ringWrite.load(std::memory_order_relaxed);
	int64_t limit = g_ringRead.load(std::memory_order_acquire) + kRingFrames;
	int64_t dropped = 0;
	g_stOut.resize(1024 * 2);
	unsigned got;
	while ((got = g_stretch->receiveSamples(g_stOut.data(), 1024)) > 0) {
		for (unsigned i = 0; i < got; i++) {
			int16_t l = static_cast<int16_t>(std::clamp(g_stOut[i * 2] * 32767.0f, -32768.0f, 32767.0f));
			int16_t r = static_cast<int16_t>(std::clamp(g_stOut[i * 2 + 1] * 32767.0f, -32768.0f, 32767.0f));
			ringPush(l, r, w, limit, dropped);
		}
	}
	g_ringWrite.store(w, std::memory_order_release);
	if (dropped) g_overflowFrames.fetch_add(dropped, std::memory_order_relaxed);
}
#endif

// the game's sound level since the last stats call (left channel, every 4th frame): tests tell sound
// from silence by it ("rms=" in nativeStats; package C+D completion)
// diagnostics of a black picture (owner, 2026-12-12: N64 romhacks run with sound but show black): how the core
// hands its frames over, and what its framebuffer holds (read now and then, in nativeStats)
std::atomic<long long> g_vrHw{0}, g_vrDupe{0}, g_vrSoft{0};
std::atomic<unsigned> g_vrW{0}, g_vrH{0};
std::atomic<uint32_t> g_px[5];
std::atomic<int> g_pxRead{0};
// how many of 64 points (an 8 x 8 grid over the whole frame) held any colour at the last read
std::atomic<int> g_pxLit{0};

std::atomic<double> g_auSq{0};
std::atomic<long long> g_auN{0};

// ------------------------------------------------------------------ stream sound (tap)
// The second phone's sound (owner, 2026-12-12: «Трансляция» with the game's sound on every engine, taken from the
// engine as in libmbgl, no Android permission): the core's own samples are copied into this ring only while a
// viewer listens; StreamHost reads them every few ms. One writer (the core's thread), one reader (the stream).
constexpr unsigned kTapFrames = 16384; // stereo frames, about 0.35 s at 48 kHz (a power of 2)
int16_t g_tap[kTapFrames * 2];
std::atomic<unsigned> g_tapW{0};
unsigned g_tapR = 0;
std::atomic<bool> g_tapOn{false};

inline void tapAdd(const int16_t* lr, size_t frames) {
	if (!lr || !g_tapOn.load(std::memory_order_relaxed)) return;
	unsigned w = g_tapW.load(std::memory_order_relaxed);
	for (size_t k = 0; k < frames; k++) {
		unsigned i = (w + static_cast<unsigned>(k)) & (kTapFrames - 1);
		g_tap[i * 2] = lr[k * 2];
		g_tap[i * 2 + 1] = lr[k * 2 + 1];
	}
	g_tapW.store(w + static_cast<unsigned>(frames), std::memory_order_release);
}

// the game's volume (owner, 2026-12-12: «Звук» of N64 / PS2 / Arcade: «Звук игры» and «Громкость», nativeSetVolume),
// percent; 0 = silent. The stream's tap keeps the game's own level (the second phone has its own volume).
std::atomic<int> g_volume{100};
thread_local std::vector<int16_t> t_volBuf;

size_t RETRO_CALLCONV audioBatch(const int16_t* data, size_t frames) {
	if (data) {
		double sq = 0;
		long long n = 0;
		for (size_t k = 0; k < frames; k += 4, n++) sq += static_cast<double>(data[k * 2]) * data[k * 2];
		g_auSq.store(g_auSq.load(std::memory_order_relaxed) + sq, std::memory_order_relaxed);
		g_auN.fetch_add(n, std::memory_order_relaxed);
	}
	// fast-forward: no sound (twice as many samples would only overflow the queue and stutter)
	if (g_speed.load(std::memory_order_relaxed) != 100) return frames;
	tapAdd(data, frames);
	const int vol = g_volume.load(std::memory_order_relaxed);
	if (data && vol != 100) {
		t_volBuf.resize(frames * 2);
		for (size_t k = 0; k < frames * 2; k++) t_volBuf[k] = static_cast<int16_t>(static_cast<int>(data[k]) * vol / 100);
		data = t_volBuf.data();
	}
#if !MB_N64
	g_audioIn.fetch_add(static_cast<int64_t>(frames), std::memory_order_relaxed);
	stretchPush(data, frames);
	return frames;
#endif
	int64_t w = g_ringWrite.load(std::memory_order_relaxed);
	int64_t limit = g_ringRead.load(std::memory_order_acquire) + kRingFrames;
	int64_t dropped = 0;
	g_audioIn.fetch_add(static_cast<int64_t>(frames), std::memory_order_relaxed);
	// output frames per input frame = ratio; step through the input by 1 / ratio
	double step = 1.0 / g_drcRatio.load(std::memory_order_relaxed);
	for (size_t i = 0; i < frames; i++) {
		int16_t l = data[i * 2], r = data[i * 2 + 1];
		while (g_resamplePos < 1.0) {
			double t = g_resamplePos;
			ringPush(static_cast<int16_t>(g_prevL + (l - g_prevL) * t), static_cast<int16_t>(g_prevR + (r - g_prevR) * t),
				w, limit, dropped);
			g_resamplePos += step;
		}
		g_resamplePos -= 1.0;
		g_prevL = l;
		g_prevR = r;
	}
	g_ringWrite.store(w, std::memory_order_release);
	if (dropped) g_overflowFrames.fetch_add(dropped, std::memory_order_relaxed);
	return frames;
}

void RETRO_CALLCONV audioSample(int16_t l, int16_t r) {
	int16_t s[2] = {l, r};
	audioBatch(s, 1);
}

// ------------------------------------------------------------------ input

/** The core's ports up to g_portsWanted get a controller (on the core's thread, between frames). */
void openPorts() {
	int want = std::min<int>(g_portsWanted.load(), MB_PORTS);
	if (!g_setPortDevice) {
		g_portsOpen = want;
		return;
	}
	for (int p = g_portsOpen; p < want; p++) {
		g_setPortDevice(static_cast<unsigned>(p), RETRO_DEVICE_JOYPAD);
		if (p >= 2) LOGI("port %d opened (player %d)", p, p + 1);
	}
	g_portsOpen = want;
}

void RETRO_CALLCONV inputPoll() {
}

int16_t RETRO_CALLCONV inputState(unsigned port, unsigned device, unsigned index, unsigned id) {
	if (port >= MB_PORTS) return 0;
	if (g_netOn) {
		if (static_cast<int>(port) >= g_netPorts) return 0;
		const NetInput& in = g_netCur[port];
		switch (device & RETRO_DEVICE_MASK) {
			case RETRO_DEVICE_JOYPAD:
				if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return static_cast<int16_t>(in.buttons);
				return id < 16 && (in.buttons >> id) & 1 ? 1 : 0;
			case RETRO_DEVICE_ANALOG:
				if (index <= RETRO_DEVICE_INDEX_ANALOG_RIGHT && id <= RETRO_DEVICE_ID_ANALOG_Y) return in.axes[index * 2 + id];
				return 0;
			default:
				return 0;
		}
	}
	if ((device & RETRO_DEVICE_MASK) == RETRO_DEVICE_KEYBOARD)
		return port == 0 && id < RETROK_LAST && g_keys[id].load() ? 1 : 0;
	std::atomic<uint32_t>& buttons = port == 0 ? g_buttons : g_portButtons[port];
	std::atomic<int16_t>* axes = port == 0 ? g_axes : g_portAxes[port];
	switch (device & RETRO_DEVICE_MASK) {
		case RETRO_DEVICE_JOYPAD:
			if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return static_cast<int16_t>(buttons.load() & 0xFFFF);
			return id < 16 && (buttons.load() >> id) & 1 ? 1 : 0;
		case RETRO_DEVICE_ANALOG:
			if (index <= RETRO_DEVICE_INDEX_ANALOG_RIGHT && id <= RETRO_DEVICE_ID_ANALOG_Y)
				return axes[index * 2 + id].load();
			return 0;
		default:
			return 0;
	}
}

// ---- netplay (lockstep)

bool netSendTo(int fd, const uint8_t* b, size_t n) {
	while (n > 0) {
		ssize_t w = send(fd, b, n, MSG_NOSIGNAL);
		if (w <= 0) {
			if (w < 0 && errno == EINTR) continue;
			return false;
		}
		b += w;
		n -= static_cast<size_t>(w);
	}
	return true;
}

/** n bytes from fd (a packet is written whole: once its first byte is here, the rest follows) */
bool netRecvFrom(int fd, uint8_t* b, size_t n) {
	auto until = Clock::now() + std::chrono::milliseconds(NET_TIMEOUT_MS);
	while (n > 0) {
		if (g_stop.load()) return false;
		pollfd pf{fd, POLLIN, 0};
		int r = poll(&pf, 1, 100);
		if (r < 0 && errno == EINTR) continue;
		if (r < 0) return false;
		if (r == 0) {
			if (Clock::now() > until) return false;
			continue;
		}
		ssize_t got = recv(fd, b, n, 0);
		if (got <= 0) {
			if (got < 0 && errno == EINTR) continue;
			return false;
		}
		b += got;
		n -= static_cast<size_t>(got);
	}
	return true;
}

void netCloseAll() {
	for (int fd : g_netFds) close(fd);
	g_netFds.clear();
}

void netEnd(const char* why) {
	if (!g_netOn) return;
	g_netOn = false;
	g_netState = 2;
	netCloseAll();
	LOGI("netplay ended at frame %u: %s", g_netFrame, why);
}

// one phone's input of a frame: phone (1 byte), frame (4, little endian), count (1), then per port it
// plays: port (1), buttons (2), four axes (2 each)
constexpr size_t NET_HEAD = 6, NET_ENTRY = 11;

/** the ports this phone plays: its own, then its share of the ports past the phones */
std::vector<int> netMyPorts() {
	std::vector<int> v;
	for (int p = 0; p < g_netPorts; p++) {
		int owner = p < g_netPlayers ? p : (p - g_netPlayers) % g_netPlayers;
		if (owner == g_netLocal) v.push_back(p);
	}
	return v;
}

/** this phone's ports' input of a frame: the host's to every guest, a guest's to the host */
bool netSendInput(uint32_t frame, const std::vector<NetPort>& mine) {
	uint8_t b[NET_HEAD + NET_ENTRY * MB_PORTS];
	b[0] = static_cast<uint8_t>(g_netLocal);
	std::memcpy(b + 1, &frame, 4);
	b[5] = static_cast<uint8_t>(mine.size());
	size_t n = NET_HEAD;
	for (const NetPort& e : mine) {
		b[n] = e.port;
		std::memcpy(b + n + 1, &e.in.buttons, 2);
		std::memcpy(b + n + 3, e.in.axes, 8);
		n += NET_ENTRY;
	}
	for (int fd : g_netFds)
		if (!netSendTo(fd, b, n)) return false;
	return true;
}

/**
 * One phone's packet from the network into its queue. The host passes a guest's on to the other guests (the guest is
 * the phone of its socket, whatever the packet says).
 */
bool netReceiveOne() {
	auto until = Clock::now() + std::chrono::milliseconds(NET_TIMEOUT_MS);
	std::vector<pollfd> pf(g_netFds.size());
	while (true) {
		if (g_stop.load()) return false;
		for (size_t i = 0; i < g_netFds.size(); i++) pf[i] = pollfd{g_netFds[i], POLLIN, 0};
		int r = poll(pf.data(), static_cast<nfds_t>(pf.size()), 100);
		if (r < 0 && errno == EINTR) continue;
		if (r < 0) return false;
		if (r == 0) {
			if (Clock::now() > until) return false;
			continue;
		}
		for (size_t i = 0; i < pf.size(); i++) {
			if (!(pf[i].revents & (POLLIN | POLLHUP | POLLERR))) continue;
			uint8_t b[NET_HEAD + NET_ENTRY * MB_PORTS];
			if (!netRecvFrom(g_netFds[i], b, NET_HEAD)) return false;
			size_t count = b[5];
			if (count > MB_PORTS) return false;
			if (count > 0 && !netRecvFrom(g_netFds[i], b + NET_HEAD, count * NET_ENTRY)) return false;
			int phone = g_netHost ? static_cast<int>(i) + 1 : b[0];
			if (phone < 0 || phone >= g_netPlayers || phone == g_netLocal) {
				LOGI("netplay: packet of phone %d dropped", phone);
				return true;
			}
			if (g_netHost) {
				b[0] = static_cast<uint8_t>(phone);
				for (size_t j = 0; j < g_netFds.size(); j++)
					if (j != i && !netSendTo(g_netFds[j], b, NET_HEAD + count * NET_ENTRY)) return false;
			}
			std::vector<NetPort> v(count);
			for (size_t k = 0; k < count; k++) {
				const uint8_t* e = b + NET_HEAD + k * NET_ENTRY;
				v[k].port = e[0];
				std::memcpy(&v[k].in.buttons, e + 1, 2);
				std::memcpy(v[k].in.axes, e + 3, 8);
			}
			g_netQ[phone].push_back(std::move(v));
			return true;
		}
	}
}

/** this phone's ports' input now: its own (on-screen buttons, first gamepad) and each of its share */
std::vector<NetPort> netMine(bool idle) {
	std::vector<NetPort> v;
	for (int p : netMyPorts()) {
		NetPort e{static_cast<uint8_t>(p), NetInput{}};
		if (!idle) {
			if (p == g_netLocal) {
				e.in.buttons = static_cast<uint16_t>(g_buttons.load() & 0xFFFF);
				for (int i = 0; i < 4; i++) e.in.axes[i] = g_axes[i].load();
			} else {
				e.in.buttons = static_cast<uint16_t>(g_portButtons[p].load() & 0xFFFF);
				for (int i = 0; i < 4; i++) e.in.axes[i] = g_portAxes[p][i].load();
			}
		}
		v.push_back(e);
	}
	return v;
}

void netBegin() {
	for (auto& q : g_netQ) q.clear();
	for (auto& c : g_netCur) c = NetInput{};
	g_netFrame = 0;
	g_netOn = !g_netFds.empty();
	if (!g_netOn) return;
	g_netState = 1;
	g_netDelay = g_netPlayers > 2 ? NET_DELAY_MORE : NET_DELAY_TWO;
	int one = 1;
	for (int fd : g_netFds) setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
	// the first frames of every phone: no buttons
	for (int i = 0; i < g_netDelay; i++) {
		std::vector<NetPort> idle = netMine(true);
		if (!netSendInput(static_cast<uint32_t>(i), idle)) {
			netEnd("send");
			return;
		}
		g_netQ[g_netLocal].push_back(std::move(idle));
	}
	LOGI("netplay on: phone %d of %d, %d ports, delay %d frames", g_netLocal, g_netPlayers, g_netPorts, g_netDelay);
}

/** before a frame: this frame's input of every port in g_netCur */
void netFrame() {
	if (!g_netOn) return;
	std::vector<NetPort> mine = netMine(false);
	if (!netSendInput(g_netFrame + g_netDelay, mine)) {
		netEnd("send");
		return;
	}
	g_netQ[g_netLocal].push_back(std::move(mine));
	for (int ph = 0; ph < g_netPlayers; ph++) {
		while (g_netQ[ph].empty()) {
			if (!netReceiveOne()) {
				netEnd("a phone does not answer");
				return;
			}
		}
	}
	NetInput next[MB_PORTS];
	for (int ph = 0; ph < g_netPlayers; ph++) {
		for (const NetPort& e : g_netQ[ph].front())
			if (e.port < g_netPorts) next[e.port] = e.in;
		g_netQ[ph].pop_front();
	}
	static int changes = 0;
	for (int p = 0; p < g_netPorts; p++) {
		// the other ports' buttons as they change (the first ones: checks and support logs)
		if (next[p].buttons != g_netCur[p].buttons && changes < 40) {
			changes++;
			LOGI("netplay: port %d buttons %04x at frame %u", p, next[p].buttons, g_netFrame);
		}
		g_netCur[p] = next[p];
	}
	g_netFrame++;
}

bool RETRO_CALLCONV setRumble(unsigned port, enum retro_rumble_effect effect, uint16_t strength) {
	if (port > 1) return false;
	g_rumble[port][effect == RETRO_RUMBLE_STRONG ? 1 : 0].store(strength, std::memory_order_relaxed);
	return true;
}

// ------------------------------------------------------------------ file system (libretro VFS v3)

} // namespace

struct retro_vfs_file_handle {
	int fd;
	std::string path;
};

struct retro_vfs_dir_handle {
	DIR* dir;
	struct dirent* entry;
	std::string path;
	bool hidden;
};

namespace {

/** The descriptor of a "/mbfd/<fd>/..." path, or -1. */
int markerFd(const char* path) {
	if (!path || std::strncmp(path, "/mbfd/", 6) != 0) return -1;
	char* end = nullptr;
	long fd = std::strtol(path + 6, &end, 10);
	if (end == path + 6 || fd < 0) return -1;
	return static_cast<int>(fd);
}

const char* RETRO_CALLCONV vfsGetPath(retro_vfs_file_handle* h) { return h ? h->path.c_str() : nullptr; }

retro_vfs_file_handle* RETRO_CALLCONV vfsOpen(const char* path, unsigned mode, unsigned) {
	int src = markerFd(path);
	if (src < 0) return nullptr; // the OS opens every other file
	if (mode & RETRO_VFS_FILE_ACCESS_WRITE) return nullptr;
	int fd = dup(src);
	if (fd < 0) return nullptr;
	lseek(fd, 0, SEEK_SET);
	return new retro_vfs_file_handle{fd, path};
}

int RETRO_CALLCONV vfsClose(retro_vfs_file_handle* h) {
	if (!h) return -1;
	close(h->fd);
	delete h;
	return 0;
}

int64_t RETRO_CALLCONV vfsSize(retro_vfs_file_handle* h) {
	struct stat st;
	return h && fstat(h->fd, &st) == 0 ? static_cast<int64_t>(st.st_size) : -1;
}

int64_t RETRO_CALLCONV vfsTruncate(retro_vfs_file_handle* h, int64_t length) {
	return h && ftruncate(h->fd, length) == 0 ? 0 : -1;
}

int64_t RETRO_CALLCONV vfsTell(retro_vfs_file_handle* h) { return h ? lseek(h->fd, 0, SEEK_CUR) : -1; }

int64_t RETRO_CALLCONV vfsSeek(retro_vfs_file_handle* h, int64_t offset, int whence) {
	if (!h) return -1;
	int w = whence == RETRO_VFS_SEEK_POSITION_CURRENT ? SEEK_CUR : whence == RETRO_VFS_SEEK_POSITION_END ? SEEK_END : SEEK_SET;
	return lseek(h->fd, offset, w);
}

int64_t RETRO_CALLCONV vfsRead(retro_vfs_file_handle* h, void* buf, uint64_t len) {
	if (!h) return -1;
	uint64_t done = 0;
	while (done < len) {
		ssize_t r = read(h->fd, static_cast<char*>(buf) + done, len - done);
		if (r < 0) {
			if (errno == EINTR) continue;
			return done ? static_cast<int64_t>(done) : -1;
		}
		if (r == 0) break;
		done += static_cast<uint64_t>(r);
	}
	return static_cast<int64_t>(done);
}

int64_t RETRO_CALLCONV vfsWrite(retro_vfs_file_handle* h, const void* buf, uint64_t len) {
	return h ? write(h->fd, buf, len) : -1;
}

int RETRO_CALLCONV vfsFlush(retro_vfs_file_handle* h) { return h ? 0 : -1; }
int RETRO_CALLCONV vfsRemove(const char* path) { return path && unlink(path) == 0 ? 0 : -1; }
int RETRO_CALLCONV vfsRename(const char* a, const char* b) { return a && b && rename(a, b) == 0 ? 0 : -1; }

int RETRO_CALLCONV vfsStat(const char* path, int32_t* size) {
	struct stat st;
	int src = markerFd(path);
	if (src >= 0 ? fstat(src, &st) != 0 : (!path || stat(path, &st) != 0)) return 0;
	if (size) *size = static_cast<int32_t>(st.st_size);
	int r = RETRO_VFS_STAT_IS_VALID;
	if (S_ISDIR(st.st_mode)) r |= RETRO_VFS_STAT_IS_DIRECTORY;
	if (S_ISCHR(st.st_mode)) r |= RETRO_VFS_STAT_IS_CHARACTER_SPECIAL;
	return r;
}

int RETRO_CALLCONV vfsMkdir(const char* dir) {
	if (!dir) return -1;
	if (mkdir(dir, 0775) == 0) return 0;
	return errno == EEXIST ? -2 : -1;
}

retro_vfs_dir_handle* RETRO_CALLCONV vfsOpendir(const char* dir, bool includeHidden) {
	DIR* d = dir ? opendir(dir) : nullptr;
	if (!d) return nullptr;
	return new retro_vfs_dir_handle{d, nullptr, dir, includeHidden};
}

bool RETRO_CALLCONV vfsReaddir(retro_vfs_dir_handle* h) {
	if (!h) return false;
	for (;;) {
		h->entry = readdir(h->dir);
		if (!h->entry) return false;
		const char* n = h->entry->d_name;
		if (!std::strcmp(n, ".") || !std::strcmp(n, "..")) continue;
		if (!h->hidden && n[0] == '.') continue;
		return true;
	}
}

const char* RETRO_CALLCONV vfsDirentName(retro_vfs_dir_handle* h) { return h && h->entry ? h->entry->d_name : nullptr; }

bool RETRO_CALLCONV vfsDirentIsDir(retro_vfs_dir_handle* h) {
	if (!h || !h->entry) return false;
	if (h->entry->d_type == DT_DIR) return true;
	if (h->entry->d_type != DT_UNKNOWN && h->entry->d_type != DT_LNK) return false;
	struct stat st;
	std::string full = h->path + "/" + h->entry->d_name;
	return stat(full.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
}

int RETRO_CALLCONV vfsClosedir(retro_vfs_dir_handle* h) {
	if (!h) return -1;
	closedir(h->dir);
	delete h;
	return 0;
}

retro_vfs_interface g_vfs = {vfsGetPath, vfsOpen, vfsClose, vfsSize, vfsTell, vfsSeek, vfsRead, vfsWrite, vfsFlush,
	vfsRemove, vfsRename, vfsTruncate, vfsStat, vfsMkdir, vfsOpendir, vfsReaddir, vfsDirentName, vfsDirentIsDir,
	vfsClosedir};

// ------------------------------------------------------------------ logging

#if MB_N64
void parkAfterFatal(const char* why);
#endif

void RETRO_CALLCONV coreLog(enum retro_log_level level, const char* fmt, ...) {
	char buf[2048];
	va_list va;
	va_start(va, fmt);
	vsnprintf(buf, sizeof(buf), fmt, va);
	va_end(va);
	size_t n = strlen(buf);
	while (n > 0 && (buf[n - 1] == '\n' || buf[n - 1] == '\r')) buf[--n] = 0;
#if MB_ARCADE
	if (strstr(buf, "NOT FOUND") || strstr(buf, "not found in any of the following") || strstr(buf, "Required files are missing")) {
		std::lock_guard<std::mutex> l(g_romMx);
		if (g_romProblems.size() < 600) {
			std::string line(buf);
			while (!line.empty() && line[0] == ' ') line.erase(0, 1);
			g_romProblems += (g_romProblems.empty() ? "" : "; ") + line;
		}
	}
#endif
	int prio = level >= RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : level == RETRO_LOG_WARN ? ANDROID_LOG_WARN
		: level == RETRO_LOG_INFO ? ANDROID_LOG_INFO : ANDROID_LOG_DEBUG;
	__android_log_write(prio, MB_CORE_TAG, buf);
#if MB_N64
	// ParaLLEl-RDP could not make its device after all: the core's emulation coroutine returns
	// next, and a returning libco coroutine crashes the process in retro_run. The game ends here
	// with the reason; this thread then waits until the screen ends the process (MbN64Activity).
	if (level >= RETRO_LOG_ERROR && strstr(buf, "8/16-bit storage")) parkAfterFatal(buf);
#endif
}

// ------------------------------------------------------------------ Vulkan

struct Vk {
	VkInstance instance = VK_NULL_HANDLE;
	VkPhysicalDevice gpu = VK_NULL_HANDLE;
	VkDevice device = VK_NULL_HANDLE;
	VkQueue queue = VK_NULL_HANDLE;
	uint32_t queueFamily = 0;
	bool ready = false;

	// the game screen's window (guarded by surfMx): ARMSX2 presents to it itself (g_setWindow);
	// N64 (OpenGL ES) makes its EGL window surface on it
	ANativeWindow* window = nullptr;
	bool windowChanged = false;
	bool needRecreate = false;
};
Vk vk;

// OpenGL ES (N64 with GLideN64): an EGL context on the emulation thread, the core draws into our
// framebuffer object, each frame is blitted to the game screen's window surface.
struct Gl {
	EGLDisplay display = EGL_NO_DISPLAY;
	EGLConfig config = nullptr;
	EGLContext context = EGL_NO_CONTEXT;
	EGLSurface pbuffer = EGL_NO_SURFACE;
	EGLSurface window = EGL_NO_SURFACE;
	ANativeWindow* windowFor = nullptr; // the window the surface was made for
	GLuint fbo = 0, color = 0, depth = 0;
	int fw = 0, fh = 0;
	bool ready = false;
};
Gl gl;
bool g_glMode = false; // the core asked for OpenGL ES
std::mutex g_glDropMx;
std::condition_variable g_glDropCv;
bool g_glDropWindow = false; // Java's surface is going: the emulation thread lets go of it
std::mutex g_queueMx; // the graphics queue is shared with the core's GS thread
std::recursive_mutex g_surfMx;

// the core's current picture (set_image), kept for repeats
std::mutex g_imageMx;
bool g_haveImage = false;
retro_vulkan_image g_image{};
uint32_t g_imageW = 0, g_imageH = 0;
bool g_newFrame = false;
#if MB_SOFT
std::vector<uint8_t> g_soft;      // the core's last picture, RGBA (guarded by g_imageMx)
bool g_softDirty = false;          // not yet uploaded into the framebuffer
retro_pixel_format g_softFormat = RETRO_PIXEL_FORMAT_0RGB1555;
#endif
double g_aspect = 0;               // the picture's shape from the core (0: 4:3); MB_SOFT only
std::vector<VkCommandBuffer> g_coreCmds;
VkSemaphore g_signalSemaphore = VK_NULL_HANDLE;

retro_hw_render_callback g_hw{};
bool g_haveHw = false;
const retro_hw_render_context_negotiation_interface_vulkan* g_negotiation = nullptr;
retro_hw_render_interface_vulkan g_iface{};

#if MB_PRESENT
std::vector<VkSemaphore> g_imageWait; // the core's semaphores to wait for before its image is read (set_image)
#endif
void RETRO_CALLCONV vkSetImage(void*, const retro_vulkan_image* image, uint32_t numSemaphores, const VkSemaphore* sems, uint32_t) {
	std::lock_guard<std::mutex> l(g_imageMx);
#if MB_PRESENT
	g_imageWait.assign(sems, sems + numSemaphores);
#else
	(void) sems;
	if (numSemaphores) LOGW("set_image with %u semaphores (not waited on)", numSemaphores);
#endif
	if (image) {
		g_image = *image;
		g_haveImage = true;
	} else {
		g_haveImage = false;
	}
}

// the core submits and presents on its own: one sync slot, nothing of this frontend's to wait for
uint32_t RETRO_CALLCONV vkGetSyncIndex(void*) { return 0; }
uint32_t RETRO_CALLCONV vkGetSyncIndexMask(void*) { return 1u; }

void RETRO_CALLCONV vkSetCommandBuffers(void*, uint32_t num, const VkCommandBuffer* cmd) {
	std::lock_guard<std::mutex> l(g_imageMx);
	g_coreCmds.assign(cmd, cmd + num);
}

void RETRO_CALLCONV vkWaitSyncIndex(void*) {}

void RETRO_CALLCONV vkLockQueue(void*) { g_queueMx.lock(); }
void RETRO_CALLCONV vkUnlockQueue(void*) { g_queueMx.unlock(); }

void RETRO_CALLCONV vkSetSignalSemaphore(void*, VkSemaphore s) {
	std::lock_guard<std::mutex> l(g_imageMx);
	g_signalSemaphore = s;
}

const char* vkResultName(VkResult r) {
	switch (r) {
		case VK_SUCCESS: return "SUCCESS";
		case VK_SUBOPTIMAL_KHR: return "SUBOPTIMAL";
		case VK_ERROR_OUT_OF_DATE_KHR: return "OUT_OF_DATE";
		case VK_ERROR_SURFACE_LOST_KHR: return "SURFACE_LOST";
		case VK_ERROR_DEVICE_LOST: return "DEVICE_LOST";
		case VK_TIMEOUT: return "TIMEOUT";
		case VK_NOT_READY: return "NOT_READY";
		case VK_ERROR_INITIALIZATION_FAILED: return "INITIALIZATION_FAILED";
		case VK_ERROR_EXTENSION_NOT_PRESENT: return "EXTENSION_NOT_PRESENT";
		default: return "other";
	}
}

// the Vulkan entry point in use: the phone's, or Turnip's (the core gets everything through it too)
PFN_vkGetInstanceProcAddr g_gipa = vkGetInstanceProcAddr;
template <typename F>
F vkFn(VkInstance instance, const char* name) {
	return reinterpret_cast<F>(g_gipa(instance, name));
}

#if MB_TURNIP
// Turnip in use this time: the file that counts its starts that showed no picture yet (one byte each),
// removed after the first pictures. Two in a row (a crash inside the driver): the phone's driver from then on.
std::string g_turnipTries;
int g_turnipFrames = 0;
constexpr int TURNIP_GOOD_FRAMES = 60;

/** An Adreno 600-899 by the phone's own driver (Turnip's range), its name in {@code name}. */
bool turnipGpu(std::string& name) {
	VkApplicationInfo ai{VK_STRUCTURE_TYPE_APPLICATION_INFO};
	ai.apiVersion = VK_API_VERSION_1_1;
	VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
	ici.pApplicationInfo = &ai;
	VkInstance inst = VK_NULL_HANDLE;
	if (vkCreateInstance(&ici, nullptr, &inst) != VK_SUCCESS) return false;
	uint32_t n = 1;
	VkPhysicalDevice gpu = VK_NULL_HANDLE;
	vkEnumeratePhysicalDevices(inst, &n, &gpu);
	VkPhysicalDeviceProperties p{};
	if (n && gpu) vkGetPhysicalDeviceProperties(gpu, &p);
	vkDestroyInstance(inst, nullptr);
	name = p.deviceName;
	size_t at = name.find("Adreno");
	if (p.vendorID != 0x5143 || at == std::string::npos) return false;
	at = name.find_first_of("0123456789", at);
	int model = at == std::string::npos ? 0 : atoi(name.c_str() + at);
	return model >= 600 && model < 900;
}

/** Turnip's vkGetInstanceProcAddr, or null: the phone's driver stays. {@code dir}: the driver and the hooks. */
PFN_vkGetInstanceProcAddr openTurnip(std::string dir) {
	static PFN_vkGetInstanceProcAddr opened = nullptr; // one per process, never closed
	char prop[PROP_VALUE_MAX] = "";
	__system_property_get("debug.emuvo.ps2.driver", prop);
	if (std::strcmp(prop, "system") == 0) {
		LOGI("driver: the phone's (debug.emuvo.ps2.driver)");
		return nullptr;
	}
	if (dir.empty() || android_get_device_api_level() < 29) return nullptr;
	if (dir.back() != '/') dir.push_back('/');
	std::string gpu;
	if (!turnipGpu(gpu)) {
		LOGI("driver: the phone's (%s)", gpu.c_str());
		return nullptr;
	}
	std::string tries = dir + "tries";
	struct stat st{};
	if (stat(tries.c_str(), &st) == 0 && st.st_size >= 2) {
		LOGW("driver: the phone's (Turnip showed no picture twice)");
		return nullptr;
	}
	if (FILE* f = fopen(tries.c_str(), "ab")) {
		fputc('1', f);
		fclose(f);
	}
	g_turnipTries = tries;
	g_turnipFrames = 0;
	if (!opened) {
		void* lib = adrenotools_open_libvulkan(RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, nullptr, dir.c_str(), dir.c_str(),
			"libvulkan_freedreno.so", nullptr, nullptr);
		if (lib) opened = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(lib, "vkGetInstanceProcAddr"));
		if (!opened) LOGW("driver: Turnip did not open (%s)", dlerror());
	}
	return opened;
}

/** The first pictures are shown, or the game ended by itself: this driver is good here. */
void turnipGood() {
	if (g_turnipTries.empty()) return;
	unlink(g_turnipTries.c_str());
	g_turnipTries.clear();
}
#endif

/** The instance and its first GPU through g_gipa; false: neither is left. */
bool makeInstance(const VkInstanceCreateInfo& ici, std::string& error) {
	auto create = vkFn<PFN_vkCreateInstance>(VK_NULL_HANDLE, "vkCreateInstance");
	VkResult r = create ? create(&ici, nullptr, &vk.instance) : VK_ERROR_INITIALIZATION_FAILED;
	if (r != VK_SUCCESS) {
		vk.instance = VK_NULL_HANDLE;
		error = std::string("vkCreateInstance: ") + vkResultName(r);
		return false;
	}
	auto enumerate = vkFn<PFN_vkEnumeratePhysicalDevices>(vk.instance, "vkEnumeratePhysicalDevices");
	uint32_t n = 0;
	enumerate(vk.instance, &n, nullptr);
	if (n == 0) {
		error = "no Vulkan GPU";
		vkFn<PFN_vkDestroyInstance>(vk.instance, "vkDestroyInstance")(vk.instance, nullptr);
		vk.instance = VK_NULL_HANDLE;
		return false;
	}
	std::vector<VkPhysicalDevice> gpus(n);
	enumerate(vk.instance, &n, gpus.data());
	vk.gpu = gpus[0];
	return true;
}

/** Instance + the core's device (negotiation) + our command buffers. Emulation thread. */
bool initVulkan(std::string& error) {
	const VkApplicationInfo* app = nullptr;
	if (g_negotiation && g_negotiation->get_application_info) app = g_negotiation->get_application_info();
	VkApplicationInfo defApp{VK_STRUCTURE_TYPE_APPLICATION_INFO};
	defApp.pApplicationName = "Emuvo";
	defApp.pEngineName = "Emuvo";
	defApp.apiVersion = VK_API_VERSION_1_1;
	VkApplicationInfo appInfo = app ? *app : defApp;
	if (appInfo.apiVersion < VK_API_VERSION_1_1) appInfo.apiVersion = VK_API_VERSION_1_1;
	uint32_t loaderVersion = VK_API_VERSION_1_0;
	auto enumVersion = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
	if (enumVersion) enumVersion(&loaderVersion);
	if (loaderVersion < VK_API_VERSION_1_1) {
		error = "Vulkan 1.1 is not available on this phone";
		return false;
	}

	const char* exts[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
	VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
	ici.pApplicationInfo = &appInfo;
	ici.enabledExtensionCount = 2;
	ici.ppEnabledExtensionNames = exts;
	g_gipa = vkGetInstanceProcAddr;
#if MB_TURNIP
	{
		std::string dir;
		{
			std::lock_guard<std::mutex> l(g_optionsMx);
			auto it = g_options.find("mb_turnip_dir");
			if (it != g_options.end()) dir = it->second;
		}
		if (auto turnip = openTurnip(dir)) {
			g_gipa = turnip;
			if (!makeInstance(ici, error)) {
				LOGW("driver: Turnip gave no GPU (%s), the phone's instead", error.c_str());
				g_gipa = vkGetInstanceProcAddr;
				error.clear();
			}
		}
	}
#endif
	if (!vk.instance && !makeInstance(ici, error)) return false;
#if MB_N64
	{
		// ParaLLEl-RDP needs 8- and 16-bit storage buffers (it stops the emulation without them,
		// and the core then crashes): no game instead, and the reason for the screen
		VkPhysicalDevice8BitStorageFeatures s8{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_8BIT_STORAGE_FEATURES};
		VkPhysicalDevice16BitStorageFeatures s16{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_16BIT_STORAGE_FEATURES};
		s16.pNext = &s8;
		VkPhysicalDeviceFeatures2 f2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
		f2.pNext = &s16;
		auto getF2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(vkGetInstanceProcAddr(vk.instance, "vkGetPhysicalDeviceFeatures2"));
		if (getF2) getF2(vk.gpu, &f2);
		LOGI("storage 8-bit %d, 16-bit %d", s8.storageBuffer8BitAccess, s16.storageBuffer16BitAccess);
		if (!getF2 || !s8.storageBuffer8BitAccess || !s16.storageBuffer16BitAccess) {
			error = "this phone's Vulkan driver has no 8/16-bit storage, which the N64 renderer (ParaLLEl-RDP) needs";
			return false;
		}
	}
#endif
	VkPhysicalDeviceProperties props;
	vkFn<PFN_vkGetPhysicalDeviceProperties>(vk.instance, "vkGetPhysicalDeviceProperties")(vk.gpu, &props);
	LOGI("Vulkan GPU %s, API %u.%u.%u, driver %u", props.deviceName, VK_VERSION_MAJOR(props.apiVersion),
		VK_VERSION_MINOR(props.apiVersion), VK_VERSION_PATCH(props.apiVersion), props.driverVersion);

	if (!g_negotiation || !g_negotiation->create_device) {
		error = "the core did not offer Vulkan device negotiation";
		return false;
	}
	retro_vulkan_context ctx{};
	const char* devExts[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
	auto t0 = Clock::now();
	// no features of its own are required by the frontend, but the pointer is read (ParaLLEl-RDP
	// copies *required_features): an empty set, never null
	static const VkPhysicalDeviceFeatures noFeatures{};
	if (!g_negotiation->create_device(&ctx, vk.instance, vk.gpu, VK_NULL_HANDLE, g_gipa, devExts, 1,
			nullptr, 0, &noFeatures)) {
		error = "the core could not create its Vulkan device";
		return false;
	}
	LOGI("core device ready in %lld ms",
		static_cast<long long>(std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - t0).count()));
	vk.gpu = ctx.gpu;
	vk.device = ctx.device;
	vk.queue = ctx.queue;
	vk.queueFamily = ctx.queue_family_index;

	g_iface = {};
	g_iface.interface_type = RETRO_HW_RENDER_INTERFACE_VULKAN;
	g_iface.interface_version = RETRO_HW_RENDER_INTERFACE_VULKAN_VERSION;
	g_iface.handle = &vk;
	g_iface.instance = vk.instance;
	g_iface.gpu = vk.gpu;
	g_iface.device = vk.device;
	g_iface.get_device_proc_addr = vkFn<PFN_vkGetDeviceProcAddr>(vk.instance, "vkGetDeviceProcAddr");
	g_iface.get_instance_proc_addr = g_gipa;
	g_iface.queue = vk.queue;
	g_iface.queue_index = vk.queueFamily;
	g_iface.set_image = vkSetImage;
	g_iface.get_sync_index = vkGetSyncIndex;
	g_iface.get_sync_index_mask = vkGetSyncIndexMask;
	g_iface.set_command_buffers = vkSetCommandBuffers;
	g_iface.wait_sync_index = vkWaitSyncIndex;
	g_iface.lock_queue = vkLockQueue;
	g_iface.unlock_queue = vkUnlockQueue;
	g_iface.set_signal_semaphore = vkSetSignalSemaphore;
	vk.ready = true;
	return true;
}

void presentGl();

#if MB_PRESENT
// ------------------------------------------------------------------ MB_PRESENT: the frontend's own swapchain
// (PS Vita) The core's image (set_image) is blitted into a swapchain on the game screen's window, kept to the
// picture's shape and centred on black. Two frames in flight; everything on the emulation thread, the queue
// shared with the core under g_queueMx, the window guarded by g_surfMx.
struct Sw {
	ANativeWindow* window = nullptr;
	VkSurfaceKHR surface = VK_NULL_HANDLE;
	VkSwapchainKHR chain = VK_NULL_HANDLE;
	std::vector<VkImage> images;
	VkExtent2D extent{};
	VkCommandPool pool = VK_NULL_HANDLE;
	VkCommandBuffer cmd[2]{};
	VkFence fence[2]{};
	VkSemaphore acquired[2]{}, rendered[2]{};
	uint32_t slot = 0;
};
Sw sw;

void dropSwapchain() {
	if (!vk.device) return;
	if (sw.pool) {
		std::lock_guard<std::mutex> q(g_queueMx);
		vkQueueWaitIdle(vk.queue);
	}
	if (sw.chain) vkDestroySwapchainKHR(vk.device, sw.chain, nullptr);
	sw.chain = VK_NULL_HANDLE;
	sw.images.clear();
	if (sw.surface) vkDestroySurfaceKHR(vk.instance, sw.surface, nullptr);
	sw.surface = VK_NULL_HANDLE;
	sw.window = nullptr;
}

void dropPresenter() {
	dropSwapchain();
	if (!vk.device) return;
	for (int i = 0; i < 2; i++) {
		if (sw.fence[i]) vkDestroyFence(vk.device, sw.fence[i], nullptr);
		if (sw.acquired[i]) vkDestroySemaphore(vk.device, sw.acquired[i], nullptr);
		if (sw.rendered[i]) vkDestroySemaphore(vk.device, sw.rendered[i], nullptr);
		sw.fence[i] = VK_NULL_HANDLE;
		sw.acquired[i] = sw.rendered[i] = VK_NULL_HANDLE;
	}
	if (sw.pool) vkDestroyCommandPool(vk.device, sw.pool, nullptr);
	sw.pool = VK_NULL_HANDLE;
}

bool makeSwapchain() {
	if (!sw.pool) {
		VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
		pci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
		pci.queueFamilyIndex = vk.queueFamily;
		if (vkCreateCommandPool(vk.device, &pci, nullptr, &sw.pool) != VK_SUCCESS) return false;
		VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
		ai.commandPool = sw.pool;
		ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
		ai.commandBufferCount = 2;
		vkAllocateCommandBuffers(vk.device, &ai, sw.cmd);
		for (int i = 0; i < 2; i++) {
			VkFenceCreateInfo fci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
			fci.flags = VK_FENCE_CREATE_SIGNALED_BIT;
			vkCreateFence(vk.device, &fci, nullptr, &sw.fence[i]);
			VkSemaphoreCreateInfo sci{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
			vkCreateSemaphore(vk.device, &sci, nullptr, &sw.acquired[i]);
			vkCreateSemaphore(vk.device, &sci, nullptr, &sw.rendered[i]);
		}
	}
	VkSwapchainKHR old = VK_NULL_HANDLE;
	if (sw.window != vk.window) {
		dropSwapchain();
		VkAndroidSurfaceCreateInfoKHR asci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
		asci.window = vk.window;
		if (vkCreateAndroidSurfaceKHR(vk.instance, &asci, nullptr, &sw.surface) != VK_SUCCESS) {
			LOGW("present: no Vulkan surface for the window");
			return false;
		}
		sw.window = vk.window;
	} else {
		std::lock_guard<std::mutex> q(g_queueMx);
		vkQueueWaitIdle(vk.queue);
		old = sw.chain;
	}
	VkBool32 ok = VK_FALSE;
	vkGetPhysicalDeviceSurfaceSupportKHR(vk.gpu, vk.queueFamily, sw.surface, &ok);
	if (!ok) {
		LOGW("present: the core's queue cannot present to the window");
		return false;
	}
	VkSurfaceCapabilitiesKHR caps;
	vkGetPhysicalDeviceSurfaceCapabilitiesKHR(vk.gpu, sw.surface, &caps);
	uint32_t n = 0;
	vkGetPhysicalDeviceSurfaceFormatsKHR(vk.gpu, sw.surface, &n, nullptr);
	std::vector<VkSurfaceFormatKHR> formats(n ? n : 1);
	vkGetPhysicalDeviceSurfaceFormatsKHR(vk.gpu, sw.surface, &n, formats.data());
	VkSurfaceFormatKHR fmt = formats[0];
	for (auto& f : formats) if (f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == VK_FORMAT_B8G8R8A8_UNORM) { fmt = f; break; }
	VkExtent2D ext = caps.currentExtent;
	if (ext.width == 0xFFFFFFFFu || ext.width == 0) {
		ext.width = static_cast<uint32_t>(ANativeWindow_getWidth(vk.window));
		ext.height = static_cast<uint32_t>(ANativeWindow_getHeight(vk.window));
	}
	uint32_t count = std::max<uint32_t>(caps.minImageCount, 2);
	if (caps.maxImageCount && count > caps.maxImageCount) count = caps.maxImageCount;
	VkSwapchainCreateInfoKHR ci{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
	ci.surface = sw.surface;
	ci.minImageCount = count;
	ci.imageFormat = fmt.format;
	ci.imageColorSpace = fmt.colorSpace;
	ci.imageExtent = ext;
	ci.imageArrayLayers = 1;
	ci.imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
	ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
	ci.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : caps.currentTransform;
	ci.compositeAlpha = (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
	ci.presentMode = VK_PRESENT_MODE_FIFO_KHR;
	ci.clipped = VK_TRUE;
	ci.oldSwapchain = old;
	VkSwapchainKHR chain = VK_NULL_HANDLE;
	VkResult r = vkCreateSwapchainKHR(vk.device, &ci, nullptr, &chain);
	if (old) vkDestroySwapchainKHR(vk.device, old, nullptr);
	sw.chain = VK_NULL_HANDLE;
	if (r != VK_SUCCESS) {
		LOGW("present: swapchain %s", vkResultName(r));
		return false;
	}
	sw.chain = chain;
	sw.extent = ext;
	n = 0;
	vkGetSwapchainImagesKHR(vk.device, chain, &n, nullptr);
	sw.images.resize(n);
	vkGetSwapchainImagesKHR(vk.device, chain, &n, sw.images.data());
	LOGI("present: swapchain %ux%u, %u images, format %d", ext.width, ext.height, n, static_cast<int>(fmt.format));
	return true;
}

void imageBarrier(VkCommandBuffer cb, VkImage img, VkImageLayout from, VkImageLayout to, VkAccessFlags srcA, VkAccessFlags dstA,
		VkPipelineStageFlags srcS, VkPipelineStageFlags dstS) {
	VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
	b.oldLayout = from;
	b.newLayout = to;
	b.srcAccessMask = srcA;
	b.dstAccessMask = dstA;
	b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
	b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
	b.image = img;
	b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
	vkCmdPipelineBarrier(cb, srcS, dstS, 0, 0, nullptr, 0, nullptr, 1, &b);
}

/** The core's last image to the window (emulation thread). */
void presentVk() {
	std::lock_guard<std::recursive_mutex> sl(g_surfMx);
	if (!vk.ready || !vk.window) return;
	if (sw.window != vk.window || vk.needRecreate || !sw.chain) {
		if (!makeSwapchain()) return;
		vk.needRecreate = false;
	}
	retro_vulkan_image img;
	uint32_t iw, ih;
	std::vector<VkCommandBuffer> coreCmds;
	std::vector<VkSemaphore> waits;
	{
		std::lock_guard<std::mutex> l(g_imageMx);
		if (!g_haveImage || !g_imageW || !g_imageH) return;
		img = g_image;
		iw = g_imageW;
		ih = g_imageH;
		coreCmds.swap(g_coreCmds);
		waits.swap(g_imageWait);
	}
	uint32_t s0 = sw.slot;
	vkWaitForFences(vk.device, 1, &sw.fence[s0], VK_TRUE, 1000000000ull);
	uint32_t idx = 0;
	VkResult r = vkAcquireNextImageKHR(vk.device, sw.chain, 100000000ull, sw.acquired[s0], VK_NULL_HANDLE, &idx);
	if (r == VK_ERROR_OUT_OF_DATE_KHR) { vk.needRecreate = true; return; }
	if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) { LOGW("present: acquire %s", vkResultName(r)); return; }
	vkResetFences(vk.device, 1, &sw.fence[s0]);
	VkCommandBuffer cb = sw.cmd[s0];
	vkResetCommandBuffer(cb, 0);
	VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
	bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
	vkBeginCommandBuffer(cb, &bi);
	VkImage dst = sw.images[idx];
	VkImage src = img.create_info.image;
	imageBarrier(cb, dst, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT,
		VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
	VkClearColorValue black{};
	VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
	vkCmdClearColorImage(cb, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &range);
	imageBarrier(cb, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_ACCESS_TRANSFER_WRITE_BIT,
		VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
	imageBarrier(cb, src, img.image_layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
		VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT,
		VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
	// the picture kept to its shape (the core's size; PS Vita 960x544), centred
	double pa = static_cast<double>(iw) / ih, wa = static_cast<double>(sw.extent.width) / sw.extent.height;
	int32_t ow = static_cast<int32_t>(sw.extent.width), oh = static_cast<int32_t>(sw.extent.height);
	if (wa > pa) ow = static_cast<int32_t>(oh * pa); else oh = static_cast<int32_t>(ow / pa);
	int32_t ox = (static_cast<int32_t>(sw.extent.width) - ow) / 2, oy = (static_cast<int32_t>(sw.extent.height) - oh) / 2;
	VkImageBlit blit{};
	blit.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
	blit.srcOffsets[1] = {static_cast<int32_t>(iw), static_cast<int32_t>(ih), 1};
	blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
	blit.dstOffsets[0] = {ox, oy, 0};
	blit.dstOffsets[1] = {ox + ow, oy + oh, 1};
	vkCmdBlitImage(cb, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_LINEAR);
	imageBarrier(cb, src, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, img.image_layout, VK_ACCESS_TRANSFER_READ_BIT,
		VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
	imageBarrier(cb, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0,
		VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
	vkEndCommandBuffer(cb);
	std::vector<VkSemaphore> wait{sw.acquired[s0]};
	std::vector<VkPipelineStageFlags> stages{VK_PIPELINE_STAGE_TRANSFER_BIT};
	for (VkSemaphore w : waits) { wait.push_back(w); stages.push_back(VK_PIPELINE_STAGE_TRANSFER_BIT); }
	std::vector<VkCommandBuffer> cmds(coreCmds);
	cmds.push_back(cb);
	VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
	si.waitSemaphoreCount = static_cast<uint32_t>(wait.size());
	si.pWaitSemaphores = wait.data();
	si.pWaitDstStageMask = stages.data();
	si.commandBufferCount = static_cast<uint32_t>(cmds.size());
	si.pCommandBuffers = cmds.data();
	VkSemaphore signals[2] = {sw.rendered[s0], VK_NULL_HANDLE};
	uint32_t nSignals = 1;
	{
		std::lock_guard<std::mutex> l(g_imageMx);
		if (g_signalSemaphore) { signals[1] = g_signalSemaphore; nSignals = 2; g_signalSemaphore = VK_NULL_HANDLE; }
	}
	si.signalSemaphoreCount = nSignals;
	si.pSignalSemaphores = signals;
	{
		std::lock_guard<std::mutex> q(g_queueMx);
		r = vkQueueSubmit(vk.queue, 1, &si, sw.fence[s0]);
		if (r != VK_SUCCESS) { LOGW("present: submit %s", vkResultName(r)); return; }
		VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
		pi.waitSemaphoreCount = 1;
		pi.pWaitSemaphores = &sw.rendered[s0];
		pi.swapchainCount = 1;
		pi.pSwapchains = &sw.chain;
		pi.pImageIndices = &idx;
		r = vkQueuePresentKHR(vk.queue, &pi);
	}
	if (r == VK_ERROR_OUT_OF_DATE_KHR || r == VK_SUBOPTIMAL_KHR) vk.needRecreate = true;
	sw.slot ^= 1u;
}
#endif

/** N64 (OpenGL ES) shows its picture; ARMSX2 (Vulkan) presents to the window itself; PS Vita (MB_PRESENT) through
 * the frontend's own swapchain. Emulation thread. */
void present() {
	if (g_glMode) presentGl();
#if MB_PRESENT
	else presentVk();
#endif
}

void destroyVulkan() {
	std::lock_guard<std::recursive_mutex> sl(g_surfMx);
#if MB_TURNIP
	if (g_started) turnipGood(); // left before the first pictures were counted: no crash
	g_turnipTries.clear();
#endif
#if MB_PRESENT
	dropPresenter();
#endif
	if (vk.device) {
		// the frontend owns the negotiated device (the core's destroy_device frees its own parts)
		if (g_negotiation && g_negotiation->destroy_device) g_negotiation->destroy_device();
		vkFn<PFN_vkDestroyDevice>(vk.instance, "vkDestroyDevice")(vk.device, nullptr);
		vk.device = VK_NULL_HANDLE;
	}
	if (vk.instance) vkFn<PFN_vkDestroyInstance>(vk.instance, "vkDestroyInstance")(vk.instance, nullptr);
	vk.instance = VK_NULL_HANDLE;
	vk.ready = false;
}

// ------------------------------------------------------------------ the core's callbacks

uintptr_t RETRO_CALLCONV glCurrentFramebuffer() { return gl.fbo; }

/**
 * GL functions for the core: the GLES library's own symbol first (core ES 2/3 functions; some
 * drivers answer eglGetProcAddress for them with a wrong or missing entry), then
 * eglGetProcAddress (extensions).
 */
retro_proc_address_t RETRO_CALLCONV glProcAddress(const char* sym) {
	static void* gles = dlopen("libGLESv3.so", RTLD_NOW | RTLD_LOCAL);
	void* f = gles ? dlsym(gles, sym) : nullptr;
	if (!f) f = reinterpret_cast<void*>(eglGetProcAddress(sym));
	return reinterpret_cast<retro_proc_address_t>(f);
}

/** The framebuffer the core draws into, at least w x h (made again when larger is needed). */
bool glFramebuffer(int w, int h) {
	if (gl.fbo && w <= gl.fw && h <= gl.fh) return true;
	if (gl.fbo) {
		glDeleteFramebuffers(1, &gl.fbo);
		glDeleteTextures(1, &gl.color);
		if (gl.depth) glDeleteRenderbuffers(1, &gl.depth);
		gl.fbo = gl.color = gl.depth = 0;
	}
	gl.fw = std::max(w, gl.fw);
	gl.fh = std::max(h, gl.fh);
	glGenTextures(1, &gl.color);
	glBindTexture(GL_TEXTURE_2D, gl.color);
	glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, gl.fw, gl.fh);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
	glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
	glBindTexture(GL_TEXTURE_2D, 0);
	glGenFramebuffers(1, &gl.fbo);
	glBindFramebuffer(GL_FRAMEBUFFER, gl.fbo);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gl.color, 0);
	if (g_hw.depth || g_hw.stencil) {
		glGenRenderbuffers(1, &gl.depth);
		glBindRenderbuffer(GL_RENDERBUFFER, gl.depth);
		glRenderbufferStorage(GL_RENDERBUFFER, g_hw.stencil ? GL_DEPTH24_STENCIL8 : GL_DEPTH_COMPONENT24, gl.fw, gl.fh);
		glFramebufferRenderbuffer(GL_FRAMEBUFFER, g_hw.stencil ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT,
			GL_RENDERBUFFER, gl.depth);
	}
	GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
	glClearColor(0, 0, 0, 1);
	glClear(GL_COLOR_BUFFER_BIT);
	glBindFramebuffer(GL_FRAMEBUFFER, 0);
	LOGI("framebuffer %dx%d (%s)", gl.fw, gl.fh, st == GL_FRAMEBUFFER_COMPLETE ? "complete" : "INCOMPLETE");
	return st == GL_FRAMEBUFFER_COMPLETE;
}

/** EGL display, an OpenGL ES 3 context current on this (the emulation) thread, the framebuffer. */
bool initGl(std::string& error, int w, int h) {
	gl.display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
	if (gl.display == EGL_NO_DISPLAY || !eglInitialize(gl.display, nullptr, nullptr)) {
		error = "no EGL display";
		return false;
	}
	const EGLint attrs[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
		EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
	EGLint n = 0;
	if (!eglChooseConfig(gl.display, attrs, &gl.config, 1, &n) || n < 1) {
		error = "no OpenGL ES 3 configuration";
		return false;
	}
	const EGLint ctx[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
	gl.context = eglCreateContext(gl.display, gl.config, EGL_NO_CONTEXT, ctx);
	const EGLint pb[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
	gl.pbuffer = eglCreatePbufferSurface(gl.display, gl.config, pb);
	if (gl.context == EGL_NO_CONTEXT || gl.pbuffer == EGL_NO_SURFACE
		|| !eglMakeCurrent(gl.display, gl.pbuffer, gl.pbuffer, gl.context)) {
		error = "the OpenGL ES 3 context could not be made";
		return false;
	}
	LOGI("OpenGL ES %s, %s", reinterpret_cast<const char*>(glGetString(GL_VERSION)),
		reinterpret_cast<const char*>(glGetString(GL_RENDERER)));
	if (!glFramebuffer(std::max(w, 640), std::max(h, 480))) {
		error = "the OpenGL ES framebuffer could not be made";
		return false;
	}
	gl.ready = true;
	return true;
}

/** Back to the pbuffer and the window surface gone (emulation thread). */
void glDropWindowSurface() {
	if (gl.window == EGL_NO_SURFACE) return;
	eglMakeCurrent(gl.display, gl.pbuffer, gl.pbuffer, gl.context);
	eglDestroySurface(gl.display, gl.window);
	gl.window = EGL_NO_SURFACE;
	gl.windowFor = nullptr;
}

/** A surface change asked for by Java: answered on the emulation thread. */
void glService() {
	std::lock_guard<std::mutex> l(g_glDropMx);
	if (g_glDropWindow) {
		glDropWindowSurface();
		g_glDropWindow = false;
		g_glDropCv.notify_all();
	}
}

/** The core's last frame onto the game screen (aspect kept, black bars), then swapped. */
void presentGl() {
	glService();
	// the 2× button: every other frame is shown. Each swap waits for the display (60 Hz), so with
	// every frame shown the frame clock's 2× was held back to the normal speed and nothing changed
	{
		// faster: one frame in «speed» is shown (2×: every 2nd, 3×: every 3rd, 1,5×: 2 of 3);
		// slower: each frame (the clock gives fewer)
		static double shown = 0;
		int sp = g_speed.load(std::memory_order_relaxed);
		if (sp > 100) {
			shown += 100.0 / sp;
			if (shown < 1.0) return;
			shown -= 1.0;
		} else {
			shown = 0;
		}
	}
	std::lock_guard<std::recursive_mutex> sl(g_surfMx);
	if (!gl.ready) return;
	if (!vk.window) {
		glDropWindowSurface();
		return;
	}
	if (gl.window == EGL_NO_SURFACE || gl.windowFor != vk.window || vk.needRecreate) {
		glDropWindowSurface();
		gl.window = eglCreateWindowSurface(gl.display, gl.config, vk.window, nullptr);
		gl.windowFor = vk.window;
		vk.needRecreate = false;
		vk.windowChanged = false;
		if (gl.window == EGL_NO_SURFACE) {
			LOGW("eglCreateWindowSurface: 0x%x", eglGetError());
			return;
		}
	}
	if (!eglMakeCurrent(gl.display, gl.window, gl.window, gl.context)) {
		LOGW("eglMakeCurrent: 0x%x", eglGetError());
		glDropWindowSurface();
		return;
	}
	EGLint sw = 0, sh = 0;
	eglQuerySurface(gl.display, gl.window, EGL_WIDTH, &sw);
	eglQuerySurface(gl.display, gl.window, EGL_HEIGHT, &sh);
	uint32_t iw, ih;
	{
		std::lock_guard<std::mutex> l(g_imageMx);
		iw = g_imageW;
		ih = g_imageH;
	}
	glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
	glDisable(GL_SCISSOR_TEST);
	glViewport(0, 0, sw, sh);
	glClearColor(0, 0, 0, 1);
	glClear(GL_COLOR_BUFFER_BIT);
#if MB_SOFT
	{
		// the core's software picture into the framebuffer's texture (rows from the top: the blit
		// below turns them the right way up, as for a core without bottom_left_origin)
		std::lock_guard<std::mutex> l(g_imageMx);
		iw = g_imageW; // the size of the pixels held now (a size change since the look above)
		ih = g_imageH;
		if (g_softDirty && iw && ih && g_soft.size() >= static_cast<size_t>(iw) * ih * 4) {
			glFramebuffer(static_cast<int>(iw), static_cast<int>(ih));
			glBindTexture(GL_TEXTURE_2D, gl.color);
			glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
			glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, iw, ih, GL_RGBA, GL_UNSIGNED_BYTE, g_soft.data());
			glBindTexture(GL_TEXTURE_2D, 0);
			g_softDirty = false;
		}
	}
#endif
	if (iw && ih && g_pxRead.exchange(0) == 1) {
		// an 8 x 8 grid of the core's framebuffer (any colour anywhere: small text or a logo on black counts), and
		// five of those points for the log, for nativeStats
		glBindFramebuffer(GL_READ_FRAMEBUFFER, gl.fbo);
		int lit = 0;
		for (int gy = 0; gy < 8; gy++) {
			for (int gx = 0; gx < 8; gx++) {
				uint8_t p[4] = {0, 0, 0, 0};
				GLint x = static_cast<GLint>(iw * (2 * gx + 1) / 16), y = static_cast<GLint>(ih * (2 * gy + 1) / 16);
				glReadPixels(x, y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, p);
				uint32_t c = (uint32_t(p[0]) << 16) | (uint32_t(p[1]) << 8) | p[2];
				if (c) lit++;
				int k = (gx == 3 && gy == 3) ? 0 : (gx == 1 && gy == 1) ? 1 : (gx == 6 && gy == 1) ? 2 : (gx == 1 && gy == 6) ? 3 : (gx == 6 && gy == 6) ? 4 : -1;
				if (k >= 0) g_px[k].store(c, std::memory_order_relaxed);
			}
		}
		g_pxLit.store(lit, std::memory_order_relaxed);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
	}
	if (iw && ih && sw && sh) {
		// 4:3 of the console, fitted into the screen (MB_SOFT: the shape the core gives, a vertical
		// arcade screen 3:4)
		double aspect = g_aspect > 0.1 ? g_aspect : 4.0 / 3.0;
		int dw = sw, dh = static_cast<int>(sw / aspect);
		if (dh > sh) {
			dh = sh;
			dw = static_cast<int>(sh * aspect);
		}
		int dx = (sw - dw) / 2, dy = (sh - dh) / 2;
		glBindFramebuffer(GL_READ_FRAMEBUFFER, gl.fbo);
		// the core draws with OpenGL's bottom-left origin unless it said otherwise
		if (g_hw.bottom_left_origin)
			glBlitFramebuffer(0, 0, iw, ih, dx, dy, dx + dw, dy + dh, GL_COLOR_BUFFER_BIT, GL_LINEAR);
		else
			glBlitFramebuffer(0, ih, iw, 0, dx, dy, dx + dw, dy + dh, GL_COLOR_BUFFER_BIT, GL_LINEAR);
		glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
	}
	if (!eglSwapBuffers(gl.display, gl.window)) {
		EGLint e = eglGetError();
		LOGW("eglSwapBuffers: 0x%x", e);
		if (e == EGL_BAD_SURFACE || e == EGL_BAD_NATIVE_WINDOW) glDropWindowSurface();
	}
	// the core finds its own framebuffer bound again (it rebinds through get_current_framebuffer)
	glBindFramebuffer(GL_FRAMEBUFFER, gl.fbo);
}

void destroyGl() {
	if (gl.display == EGL_NO_DISPLAY) return;
	glDropWindowSurface();
	if (gl.fbo) {
		glDeleteFramebuffers(1, &gl.fbo);
		glDeleteTextures(1, &gl.color);
		if (gl.depth) glDeleteRenderbuffers(1, &gl.depth);
		gl.fbo = gl.color = gl.depth = 0;
	}
	eglMakeCurrent(gl.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
	if (gl.pbuffer != EGL_NO_SURFACE) eglDestroySurface(gl.display, gl.pbuffer);
	if (gl.context != EGL_NO_CONTEXT) eglDestroyContext(gl.display, gl.context);
	eglTerminate(gl.display);
	gl = Gl{};
}

void RETRO_CALLCONV videoRefresh(const void* data, unsigned width, unsigned height, size_t pitch) {
#if MB_SOFT
	// the core's pixels (XRGB8888 or RGB565, rows <pitch> bytes apart) as RGBA bytes for the upload
	if (data && data != RETRO_HW_FRAME_BUFFER_VALID && width && height) {
		std::lock_guard<std::mutex> l(g_imageMx);
		g_soft.resize(static_cast<size_t>(width) * height * 4);
		uint8_t* out = g_soft.data();
		for (unsigned y = 0; y < height; y++) {
			const uint8_t* row = static_cast<const uint8_t*>(data) + y * pitch;
			if (g_softFormat == RETRO_PIXEL_FORMAT_RGB565) {
				const uint16_t* p = reinterpret_cast<const uint16_t*>(row);
				for (unsigned x = 0; x < width; x++, out += 4) {
					uint16_t c = p[x];
					out[0] = static_cast<uint8_t>(((c >> 11) & 31) * 255 / 31);
					out[1] = static_cast<uint8_t>(((c >> 5) & 63) * 255 / 63);
					out[2] = static_cast<uint8_t>((c & 31) * 255 / 31);
					out[3] = 255;
				}
			} else {
				const uint32_t* p = reinterpret_cast<const uint32_t*>(row);
				for (unsigned x = 0; x < width; x++, out += 4) {
					uint32_t c = p[x];
					out[0] = static_cast<uint8_t>(c >> 16);
					out[1] = static_cast<uint8_t>(c >> 8);
					out[2] = static_cast<uint8_t>(c);
					out[3] = 255;
				}
			}
		}
		g_imageW = width;
		g_imageH = height;
		g_softDirty = true;
		g_newFrame = true;
		return;
	}
	if (!data && g_imageW) {
		// a duplicate frame: the last picture stays
		std::lock_guard<std::mutex> l(g_imageMx);
		g_newFrame = true;
		return;
	}
#endif
	if (data == RETRO_HW_FRAME_BUFFER_VALID) g_vrHw.fetch_add(1, std::memory_order_relaxed);
	else if (!data) g_vrDupe.fetch_add(1, std::memory_order_relaxed);
	else g_vrSoft.fetch_add(1, std::memory_order_relaxed);
	g_vrW.store(width, std::memory_order_relaxed);
	g_vrH.store(height, std::memory_order_relaxed);
	if (data == RETRO_HW_FRAME_BUFFER_VALID) {
		std::lock_guard<std::mutex> l(g_imageMx);
		g_imageW = width;
		g_imageH = height;
		g_newFrame = true;
	}
}

bool RETRO_CALLCONV environment(unsigned cmd, void* data) {
	switch (cmd) {
		case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
			static_cast<retro_log_callback*>(data)->log = coreLog;
			return true;
		case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
		case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
		case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
			*static_cast<const char**>(data) = g_systemDir.c_str();
			return true;
		case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
#if MB_SOFT
			if (*static_cast<const retro_pixel_format*>(data) == RETRO_PIXEL_FORMAT_RGB565) {
				g_softFormat = RETRO_PIXEL_FORMAT_RGB565;
				return true;
			}
			g_softFormat = RETRO_PIXEL_FORMAT_XRGB8888;
#endif
			return *static_cast<const retro_pixel_format*>(data) == RETRO_PIXEL_FORMAT_XRGB8888;
		case RETRO_ENVIRONMENT_GET_VARIABLE: {
			auto* v = static_cast<retro_variable*>(data);
			if (!v || !v->key) return false;
			std::lock_guard<std::mutex> l(g_optionsMx);
			// PHONE 08 / MASTER-03: once per option and game, what the core asked for and was answered —
			// the proof that an option chosen in Emuvo reaches the core (as the libretro screens log it)
			static std::set<std::string> asked;
			bool first = asked.insert(v->key).second;
			auto it = g_options.find(v->key);
			if (it == g_options.end()) {
				// a frontend answers with the core's default (Mupen64Plus-Next, for one, keeps 0
				// for a value it is not given: a texture cache of size 0 crashed GLideN64)
				auto d = g_defaults.find(v->key);
				if (d == g_defaults.end()) {
					if (first) LOGI("core option %s asked: no value", v->key);
					v->value = nullptr;
					return false;
				}
				if (first) LOGI("core option %s asked: %s (core default)", v->key, d->second.c_str());
				v->value = d->second.c_str();
				return true;
			}
			if (first) LOGI("core option %s asked: %s (set)", v->key, it->second.c_str());
			v->value = it->second.c_str(); // the map lives as long as the game
			return true;
		}
		case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
			*static_cast<bool*>(data) = g_optionsDirty.exchange(false);
			return true;
		case RETRO_ENVIRONMENT_SET_VARIABLES: {
			// "Description; default|other|..." per key: the first value is the default
			std::lock_guard<std::mutex> l(g_optionsMx);
			for (auto* v = static_cast<const retro_variable*>(data); v && v->key; v++) {
				if (!v->value) continue;
				const char* semi = strchr(v->value, ';');
				if (!semi) continue;
				std::string rest(semi + 1);
				size_t b = rest.find_first_not_of(' ');
				if (b == std::string::npos) continue;
				rest = rest.substr(b);
				g_defaults[v->key] = rest.substr(0, rest.find('|'));
			}
			return true;
		}
		case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY:
			return true;
		case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
			return false; // the core then registers plain variables
		case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE:
			static_cast<retro_rumble_interface*>(data)->set_rumble_state = setRumble;
			return true;
		case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
		case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
		case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
		case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
		case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
		case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
		case RETRO_ENVIRONMENT_SET_MEMORY_MAPS:
		case RETRO_ENVIRONMENT_SET_SUBSYSTEM_INFO:
		case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS:
		case RETRO_ENVIRONMENT_SET_MESSAGE:
		case RETRO_ENVIRONMENT_SET_MESSAGE_EXT:
		case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS:
		case RETRO_ENVIRONMENT_SET_CONTENT_INFO_OVERRIDE:
		case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT:
			return true;
		case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER:
			*static_cast<unsigned*>(data) = MB_N64 ? RETRO_HW_CONTEXT_OPENGLES3 : RETRO_HW_CONTEXT_VULKAN;
			return true;
		case RETRO_ENVIRONMENT_SET_HW_RENDER: {
			auto* hw = static_cast<retro_hw_render_callback*>(data);
#if MB_N64
			if (hw->context_type == RETRO_HW_CONTEXT_OPENGLES3 || hw->context_type == RETRO_HW_CONTEXT_OPENGLES2
				|| hw->context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION) {
				hw->get_current_framebuffer = glCurrentFramebuffer;
				hw->get_proc_address = glProcAddress;
				g_hw = *hw;
				g_haveHw = true;
				g_glMode = true;
				LOGI("hardware context OpenGL ES (%d)", hw->context_type);
				return true;
			}
			// N64 is GLideN64 only (the core is built without ParaLLEl-RDP)
			LOGI("refused hardware context %d", hw->context_type);
			return false;
#endif
			if (hw->context_type != RETRO_HW_CONTEXT_VULKAN) {
				LOGI("refused hardware context %d", hw->context_type);
				return false;
			}
			g_hw = *hw;
			g_haveHw = true;
			g_glMode = false;
			return true;
		}
		case RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE: {
			auto* n = static_cast<const retro_hw_render_context_negotiation_interface*>(data);
			if (!n || n->interface_type != RETRO_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_VULKAN) return false;
			g_negotiation = reinterpret_cast<const retro_hw_render_context_negotiation_interface_vulkan*>(n);
			return true;
		}
		case RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE:
			if (!vk.ready) return false;
			*static_cast<const retro_hw_render_interface**>(data) = reinterpret_cast<const retro_hw_render_interface*>(&g_iface);
			return true;
		case RETRO_ENVIRONMENT_SET_GEOMETRY: {
#if MB_SOFT
			auto* g = static_cast<const retro_game_geometry*>(data);
			if (g) g_aspect = g->aspect_ratio > 0.01f ? g->aspect_ratio : (g->base_height ? static_cast<double>(g->base_width) / g->base_height : 0);
#endif
			return true;
		}
		case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: {
			auto* av = static_cast<const retro_system_av_info*>(data);
			if (av->timing.fps > 1.0) g_fps = av->timing.fps;
#if MB_SOFT
			g_aspect = av->geometry.aspect_ratio > 0.01f ? av->geometry.aspect_ratio
				: (av->geometry.base_height ? static_cast<double>(av->geometry.base_width) / av->geometry.base_height : 0);
#endif
			LOGI("timing %.3f fps", g_fps);
			return true;
		}
		case RETRO_ENVIRONMENT_GET_VFS_INTERFACE: {
			auto* info = static_cast<retro_vfs_interface_info*>(data);
			if (info->required_interface_version > 3) return false;
			info->iface = &g_vfs;
			return true;
		}
		case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE:
			*static_cast<int*>(data) = 3;
			return true;
		case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
			*static_cast<bool*>(data) = false;
			return true;
		default:
			return false;
	}
}

// ------------------------------------------------------------------ Java

JNIEnv* attachedEnv() {
	JNIEnv* env = nullptr;
	if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return env;
	JavaVMAttachArgs args{JNI_VERSION_1_6, MB_ARCADE ? "arcade-emu" : MB_N64 ? "n64-emu" : "ps2-emu", nullptr};
	if (g_vm->AttachCurrentThread(&env, &args) != JNI_OK) return nullptr;
	return env;
}

void sendRumble(JNIEnv* env) {
	for (int p = 0; p < 2; p++) {
		uint16_t weak = g_rumble[p][0].load(std::memory_order_relaxed);
		uint16_t strong = g_rumble[p][1].load(std::memory_order_relaxed);
		if (weak == g_rumbleSent[p][0] && strong == g_rumbleSent[p][1]) continue;
		g_rumbleSent[p][0] = weak;
		g_rumbleSent[p][1] = strong;
		env->CallStaticVoidMethod(g_cls, g_onRumble, p, static_cast<jint>(weak), static_cast<jint>(strong));
		if (env->ExceptionCheck()) env->ExceptionClear();
	}
}

void ended(JNIEnv* env, const std::string& error) {
	if (!env) return;
	jstring e = error.empty() ? nullptr : env->NewStringUTF(error.c_str());
	env->CallStaticVoidMethod(g_cls, g_onEnded, e);
	if (env->ExceptionCheck()) env->ExceptionClear();
	if (e) env->DeleteLocalRef(e);
}

#if MB_N64
/** A core error after which the core cannot go on (see coreLog): report it, then never return. */
void parkAfterFatal(const char* why) {
	LOGI("core cannot go on: %s", why);
	ended(attachedEnv(), "this phone's Vulkan driver has no 8/16-bit storage, which the N64 renderer (ParaLLEl-RDP) needs: choose GLideN64 in the game menu");
	for (;;) std::this_thread::sleep_for(std::chrono::seconds(60));
}
#endif

// ------------------------------------------------------------------ the emulation thread

void emuMain() {
	JNIEnv* env = attachedEnv();
	std::string error;
	bool loaded = false;
	do {
		if (!loadCore()) {
			error = "the " MB_SYSTEM " core could not be loaded";
			break;
		}
		core.set_environment(environment);
		core.set_video_refresh(videoRefresh);
		core.set_audio_sample(audioSample);
		core.set_audio_sample_batch(audioBatch);
		core.set_input_poll(inputPoll);
		core.set_input_state(inputState);
		core.init();
		retro_system_av_info av{};
		core.get_system_av_info(&av);
		if (av.timing.fps > 1.0) g_fps = av.timing.fps;
		if (av.timing.sample_rate > 1000.0) g_sampleRate = av.timing.sample_rate;

		retro_game_info game{};
		game.path = g_gamePath.c_str();
		retro_system_info si{};
		core.get_system_info(&si);
		if (!si.need_fullpath) {
			// the core wants the bytes: read them (a "/mbfd/<fd>/..." path from its descriptor)
			if (!readGame(g_gamePath, g_gameData)) {
				error = "the game file could not be read";
				break;
			}
			game.data = g_gameData.data();
			game.size = g_gameData.size();
		}
		LOGI("load %s (%s)", g_gamePath.c_str(), si.need_fullpath ? "path" : "data");
		// netplay on ARMSX2: the multitap in before the console starts, on every phone the same (plugged in while the game
		// runs, the phones would each see it at a different frame)
		if (!MB_N64 && !g_netFds.empty() && g_setPortDevice)
			for (int p = 2; p < g_netPorts; p++) g_setPortDevice(static_cast<unsigned>(p), RETRO_DEVICE_JOYPAD);
		if (!core.load_game(&game)) {
			error = "the game could not be started (BIOS or game file)";
#if MB_ARCADE
			std::lock_guard<std::mutex> l(g_romMx);
			if (!g_romProblems.empty()) error = "ROM set incomplete: " + g_romProblems;
#endif
			break;
		}
		loaded = true;
		// the controllers plugged in (as RetroArch does for its ports): N64 games look for theirs at
		// their start, so all four are in (players 2-4: gamepads, the second phone); the others' third
		// and later ports open when a third player comes (nativeOpenPort; ARMSX2 plugs its multitap in)
		if (MB_N64) g_portsWanted = std::max(g_portsWanted.load(), 4);
		g_portsOpen = 0;
		openPorts();
		{
			// the game's own timing, known only now that it is loaded (owner, 2026-12-12: Perfect Dark (E), a PAL
			// game, ran at NTSC's 60 frames a second: 117 % speed and its sound overflowing into crackles; the
			// N64 core says 50 for a PAL cartridge once it has read the header)
			retro_system_av_info av1{};
			core.get_system_av_info(&av1);
#if MB_SOFT
			g_aspect = av1.geometry.aspect_ratio > 0.01f ? av1.geometry.aspect_ratio
				: (av1.geometry.base_height ? static_cast<double>(av1.geometry.base_width) / av1.geometry.base_height : 0);
#endif
			if (av1.timing.fps > 1.0) g_fps = av1.timing.fps;
			if (av1.timing.sample_rate > 1000.0) g_sampleRate = av1.timing.sample_rate;
			LOGI("game timing %.3f fps, sound %.0f Hz", g_fps, g_sampleRate);
		}
#if MB_SOFT
		// a software core: the picture goes through this frontend's own OpenGL ES framebuffer
		if (!g_haveHw) g_glMode = true;
#else
		if (!g_haveHw) {
			error = "the " MB_SYSTEM " core asked for no hardware (Vulkan / OpenGL ES) context";
			break;
		}
#endif
		if (g_glMode) {
			// GLideN64: the screen size it draws at is known once the game is loaded
			retro_system_av_info av2{};
			core.get_system_av_info(&av2);
			if (!initGl(error, static_cast<int>(av2.geometry.max_width), static_cast<int>(av2.geometry.max_height))) break;
		} else {
			// ARMSX2: the core gets the window before its GS opens (in the device negotiation
			// below), so its device is made for Android windows and presents to this one
			if (g_setWindow) {
				std::lock_guard<std::mutex> wl(g_winMx);
				ANativeWindow* w;
				{
					std::lock_guard<std::recursive_mutex> sl(g_surfMx);
					w = vk.window;
				}
				g_setWindow(w);
				g_windowHandedOver = true;
				LOGI("window handed to the core (%s)", w ? "screen" : "none yet");
			}
			if (!initVulkan(error)) break;
		}
		if (g_hw.context_reset) g_hw.context_reset();
		loadSaveRam();
		LOGI("context ready, running");
	} while (false);

	if (error.empty()) {
		openAudio();
		// PS2: the core's GS thread no longer waits until this frontend takes each frame (as in
		// ARMSX2's own app, which presents from the GS thread itself): the PS2's speed is kept by the
		// core's frame limiter alone, and the newest frame is shown when this loop gets to it
		if (g_setFreeRun) {
			g_setFreeRun(1);
			LOGI("free running (no frame pacing)");
		}
		g_started = true;
		env->CallStaticVoidMethod(g_cls, g_onStarted);
		if (env->ExceptionCheck()) env->ExceptionClear();

		auto lastFresh = Clock::time_point{};
		auto nextFrame = Clock::now(); // MB_CLOCK_PACED: when the next frame is due
#if MB_CLOCK_PACED
		auto lastSaveRam = Clock::now();
#endif
		netBegin();
		bool wasPaused = false;
		int lastSpeed = 100;
		unsigned long long lastPresented = g_presented ? g_presented() : 0;
		while (!g_stop.load()) {
			drainCommands();
			int speed = g_netOn ? 100 : g_speed.load(); // netplay: both phones at the console's speed
			if (speed != lastSpeed) {
				lastSpeed = speed;
				g_audioActive = false; // the silence while fast is no underrun
				if (g_setSpeedPct) g_setSpeedPct(speed);
				else if (g_setTurbo) g_setTurbo(speed > 100 ? 1 : 0);
#if !MB_N64
				stretchReset();
#endif
				nextFrame = Clock::now();
				LOGI("speed %d%%", speed);
			}
			if (g_streamDead.load()) openAudio();
			bool paused = g_paused.load();
			if (paused != wasPaused) {
				wasPaused = paused;
				if (g_setCorePaused) g_setCorePaused(paused ? 1 : 0); // ARMSX2: the VM stops / goes on
				g_audioActive = false;
				setAudioPaused(paused);
#if !MB_N64
				stretchReset();
#endif
				lastFresh = Clock::time_point{};
				nextFrame = Clock::now();
				if (paused) storeSaveRam(); // the game is left: its cartridge save is kept now
			}
			if (paused) {
				{
					// a new surface while paused shows the last picture again
					std::lock_guard<std::recursive_mutex> sl(g_surfMx);
					if (g_glMode) {
						glService();
						if (vk.window && (gl.windowFor != vk.window || vk.needRecreate)) present();
					}
#if MB_PRESENT
					else if (vk.window && (sw.window != vk.window || vk.needRecreate)) present();
#endif
				}
				std::this_thread::sleep_for(std::chrono::milliseconds(10));
				continue;
			}

			netFrame();
			if (g_portsWanted.load(std::memory_order_relaxed) > g_portsOpen) openPorts();
			core.run();
			g_runs.fetch_add(1, std::memory_order_relaxed);
			bool fresh;
			int newFrames = 1;
			{
				std::lock_guard<std::mutex> l(g_imageMx);
				fresh = g_newFrame;
				g_newFrame = false;
			}
			if (g_presented) {
				// ARMSX2: the frames its GS presented to the window since the last look
				unsigned long long n = g_presented();
				newFrames = static_cast<int>(n - lastPresented);
				lastPresented = n;
				fresh = newFrames > 0;
#if MB_TURNIP
				if (!g_turnipTries.empty() && (g_turnipFrames += newFrames) >= TURNIP_GOOD_FRAMES) turnipGood();
#endif
			}
			bool needShow;
			{
				std::lock_guard<std::recursive_mutex> sl(g_surfMx);
				// N64: a new window shows the picture again; ARMSX2 presents to its window itself
				needShow = g_glMode && vk.window && (gl.windowFor != vk.window || vk.needRecreate);
#if MB_PRESENT
				needShow = needShow || (!g_glMode && vk.window && (sw.window != vk.window || vk.needRecreate));
#endif
			}
			if (fresh || needShow) {
				present();
				if (fresh) {
					g_frames.fetch_add(newFrames);
					auto t = Clock::now();
					if (lastFresh != Clock::time_point{}) {
						int us = static_cast<int>(std::chrono::duration_cast<std::chrono::microseconds>(t - lastFresh).count());
						if (g_presented) {
							g_presentUs.fetch_add(us);
							g_presentN.fetch_add(newFrames);
							int per = us / newFrames;
							if (per > g_presentMaxUs.load()) g_presentMaxUs = per;
							if (newFrames > 1) us = per; // two frames between two looks: each its share
						}
						g_lastGapUs = us;
						if (us > g_maxGapUs.load()) g_maxGapUs = us;
						if (us > 1500000.0 / g_fps) g_longFrames.fetch_add(1); // more than 1.5 PS2 frames
					}
					lastFresh = t;
					// the audio counts as running once the game makes sound (not while it boots)
					if (!g_audioActive.load() && ringFill() > g_sampleRate * 0.03) g_audioActive = true;
				}
			}
			sendRumble(env);

			// pacing: the core keeps the PS2's own speed itself (PCSX2's frame limiter on the host
			// clock, FrameLimitEnable as in ARMSX2's app), and its GS thread waits until a finished
			// frame is taken here. So a frame is taken as soon as it is ready: when none was, look
			// again in a millisecond. (A fixed 59.94 Hz timer here as well made two clocks: a frame
			// finished just after the timer's call waited a whole period, and the game lost speed.)
			// The sound follows through the resampling ratio, which steers the queue to its target
			// (50 ms, at least three device bursts: ARMSX2's app runs a 50 ms buffer too).
			double target = std::max(g_sampleRate * 0.050, 3.0 * g_burstFrames.load());
			int64_t fill = ringFill();
			double err = (target - static_cast<double>(fill)) / target; // > 0: too little queued
			g_drcRatio = 1.0 + std::clamp(err * 0.005, -0.005, 0.005);
#if MB_CLOCK_PACED
			// the core runs one console frame per call as fast as it can: the frontend keeps the
			// console's rate (av_info fps) on the steady clock; far behind (a pause, a slow frame
			// burst) the clock starts again from now instead of rushing to catch up
			{
				// the 2× button: the frame clock runs twice as fast
				auto period = std::chrono::duration_cast<Clock::duration>(std::chrono::duration<double>(1.0 / (g_fps * lastSpeed / 100.0)));
				nextFrame += period;
				auto now = Clock::now();
				if (now > nextFrame + 4 * period) nextFrame = now;
				else if (nextFrame > now) std::this_thread::sleep_until(nextFrame);
			}
			// the cartridge save goes to its file now and then while playing (power loss, a kill)
			if (Clock::now() - lastSaveRam > std::chrono::seconds(30)) {
				storeSaveRam();
				lastSaveRam = Clock::now();
			}
#else
			// the core's GS thread waits until its finished frame is taken: look again soon (a 1 ms
			// sleep is often 1-2 ms on a phone, lost by the GS thread on every frame)
			if (!fresh) std::this_thread::sleep_for(std::chrono::microseconds(250));
#endif
		}
	}

	bool ran = g_started;
	g_started = false;
	// a game that was loaded but never ran (no hardware context, no 8/16-bit storage): the core's
	// unload / deinit are not safe then (Mupen64Plus-Next calls into a renderer it never set up),
	// and the process ends with this screen anyway
	bool skipCore = loaded && !ran && MB_N64;
	if (loaded && !skipCore) {
		storeSaveRam();
		LOGI("unload");
		core.unload_game();
	}
	if (g_hw.context_destroy && (vk.ready || gl.ready) && !skipCore) g_hw.context_destroy();
	closeAudio();
	// netplay: the connection ends with the game (the other phone sees it end)
	netEnd("the game ended");
	netCloseAll();
	if (core.lib && core.deinit && !skipCore) core.deinit();
	if (skipCore) LOGI("core left loaded (it never ran)");
	destroyVulkan();
	destroyGl();
	{
		std::lock_guard<std::mutex> wl(g_winMx);
		g_windowHandedOver = false; // the core's GS is gone: windows are not its business now
	}
	{
		// commands still waiting get no answer from the core: run them, they see no game
		std::lock_guard<std::mutex> l(g_cmdMx);
		g_cmds.clear();
	}
	if (!error.empty()) LOGE("%s", error.c_str());
	g_running = false;
	ended(env, error);
	g_vm->DetachCurrentThread();
}

// ------------------------------------------------------------------ states

bool writeFile(const char* path, const void* data, size_t n) {
	std::string tmp = std::string(path) + ".tmp";
	FILE* f = fopen(tmp.c_str(), "wb");
	if (!f) return false;
	bool ok = fwrite(data, 1, n, f) == n;
	ok = fflush(f) == 0 && ok;
	ok = fsync(fileno(f)) == 0 && ok;
	fclose(f);
	if (!ok || rename(tmp.c_str(), path) != 0) {
		remove(tmp.c_str());
		return false;
	}
	return true;
}

bool saveStateTo(const std::string& path) {
	size_t size = core.serialize_size();
	if (size == 0) return false;
	std::vector<uint8_t> buf(size);
	if (!core.serialize(buf.data(), size)) return false;
	// the core's block: a 64-bit length, then a zip of that length; the rest of the fixed-size
	// block is padding and is not written
	size_t used = size;
#if MB_STATE_LEN_PREFIX
	uint64_t len = 0;
	std::memcpy(&len, buf.data(), sizeof(len));
	if (len > 0 && len <= size - sizeof(len)) used = static_cast<size_t>(len) + sizeof(len);
#endif
	return writeFile(path.c_str(), buf.data(), used);
}

bool loadStateFrom(const std::string& path) {
	FILE* f = fopen(path.c_str(), "rb");
	if (!f) return false;
	fseek(f, 0, SEEK_END);
	long n = ftell(f);
	fseek(f, 0, SEEK_SET);
	if (n <= 8) {
		fclose(f);
		return false;
	}
	std::vector<uint8_t> buf(static_cast<size_t>(n));
	bool ok = fread(buf.data(), 1, buf.size(), f) == buf.size();
	fclose(f);
	return ok && core.unserialize(buf.data(), buf.size());
}

/** The whole game file (a "/mbfd/<fd>/..." path is read from that descriptor). */
bool readGame(const std::string& path, std::vector<uint8_t>& out) {
	int src = markerFd(path.c_str());
	int fd = src >= 0 ? dup(src) : open(path.c_str(), O_RDONLY | O_CLOEXEC);
	if (fd < 0) return false;
	if (src >= 0) lseek(fd, 0, SEEK_SET);
	out.clear();
	uint8_t chunk[1 << 16];
	ssize_t n;
	while ((n = read(fd, chunk, sizeof(chunk))) > 0) out.insert(out.end(), chunk, chunk + n);
	close(fd);
	return n == 0 && !out.empty();
}

/** The cartridge save (RETRO_MEMORY_SAVE_RAM) from its file into the core, if there is one. */
void loadSaveRam() {
	if (g_saveRamPath.empty()) return;
	size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
	void* data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
	if (!size || !data) return;
	FILE* f = fopen(g_saveRamPath.c_str(), "rb");
	if (!f) return;
	size_t n = fread(data, 1, size, f);
	fclose(f);
	LOGI("save ram: %zu of %zu bytes read", n, size);
}

/** The core's cartridge save into its file (written through a temporary file). */
void storeSaveRam() {
	if (g_saveRamPath.empty() || !core.get_memory_size) return;
	size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
	void* data = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
	if (!size || !data) return;
	if (!writeFile(g_saveRamPath.c_str(), data, size)) LOGW("save ram: could not write %s", g_saveRamPath.c_str());
}

/** Runs f on the emulation thread and waits for its answer (false when no game runs). */
bool callOnEmu(std::function<bool()> f, int timeoutMs) {
	if (!g_started.load()) return false;
	auto done = std::make_shared<std::pair<std::mutex, std::condition_variable>>();
	auto result = std::make_shared<int>(-1);
	runOnEmuThread([f, done, result]() {
		bool ok = f();
		std::lock_guard<std::mutex> l(done->first);
		*result = ok ? 1 : 0;
		done->second.notify_all();
	});
	std::unique_lock<std::mutex> l(done->first);
	done->second.wait_for(l, std::chrono::milliseconds(timeoutMs), [&]() { return *result >= 0 || !g_running.load(); });
	return *result == 1;
}

std::string str(JNIEnv* env, jstring s) {
	if (!s) return std::string();
	const char* c = env->GetStringUTFChars(s, nullptr);
	std::string r = c ? c : "";
	if (c) env->ReleaseStringUTFChars(s, c);
	return r;
}

} // namespace

// ------------------------------------------------------------------ JNI (app.emuvo.armsx2.Ps2Retro)

#define MB_CAT2(a, b) a##b
#define MB_CAT(a, b) MB_CAT2(a, b)
#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL MB_CAT(MB_JNI_PREFIX, name)

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
	g_vm = vm;
	return JNI_VERSION_1_6;
}

JNI(jboolean, nativeStart)(JNIEnv* env, jclass cls, jstring systemDir, jstring gamePath, jobjectArray options) {
	if (g_running.load()) return JNI_FALSE;
	if (g_thread.joinable()) g_thread.join();
	if (!g_cls) {
		g_cls = static_cast<jclass>(env->NewGlobalRef(cls));
		g_onRumble = env->GetStaticMethodID(cls, "onRumble", "(III)V");
		g_onStarted = env->GetStaticMethodID(cls, "onStarted", "()V");
		g_onEnded = env->GetStaticMethodID(cls, "onEnded", "(Ljava/lang/String;)V");
		if (!g_onRumble || !g_onStarted || !g_onEnded) return JNI_FALSE;
	}
	g_systemDir = str(env, systemDir);
	g_gamePath = str(env, gamePath);
	{
		std::lock_guard<std::mutex> l(g_optionsMx);
		g_options.clear();
		jsize n = options ? env->GetArrayLength(options) : 0;
		for (jsize i = 0; i + 1 < n; i += 2) {
			auto k = static_cast<jstring>(env->GetObjectArrayElement(options, i));
			auto v = static_cast<jstring>(env->GetObjectArrayElement(options, i + 1));
			g_options[str(env, k)] = str(env, v);
			env->DeleteLocalRef(k);
			env->DeleteLocalRef(v);
		}
	}
	g_stop = false;
	g_paused = false;
	g_frames = 0;
	g_buttons = 0;
	for (auto& a : g_axes) a = 0;
	for (unsigned p = 0; p < MB_PORTS; p++) {
		g_portButtons[p] = 0;
		for (auto& a : g_portAxes[p]) a = 0;
	}
	g_portsWanted = g_netFds.empty() ? 2 : g_netPorts; // (netplay: every port of the game from the start)
	for (auto& p : g_rumble) for (auto& m : p) m = 0;
	std::memset(g_rumbleSent, 0, sizeof(g_rumbleSent));
	g_ringRead = 0;
	g_ringWrite = 0;
	g_running = true;
	g_thread = std::thread(emuMain);
	return JNI_TRUE;
}

JNI(void, nativeSetSaveRamFile)(JNIEnv* env, jclass, jstring path) {
	g_saveRamPath = str(env, path);
}

JNI(void, nativeStop)(JNIEnv*, jclass) {
	g_stop = true;
}

JNI(jboolean, nativeJoin)(JNIEnv*, jclass, jint timeoutMs) {
	auto until = Clock::now() + std::chrono::milliseconds(timeoutMs);
	while (g_running.load() && Clock::now() < until) std::this_thread::sleep_for(std::chrono::milliseconds(5));
	if (!g_running.load() && g_thread.joinable()) g_thread.join();
	return g_running.load() ? JNI_FALSE : JNI_TRUE;
}

JNI(jboolean, nativeRunning)(JNIEnv*, jclass) {
	return g_started.load() ? JNI_TRUE : JNI_FALSE;
}

JNI(void, nativeSetSurface)(JNIEnv* env, jclass, jobject surface) {
	ANativeWindow* w = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
	// ARMSX2: the core presents to the window itself; once it has had its first window (the
	// emulation thread hands it over before the GS opens) every new window or size goes to it
	// here. Returns when the core's GS thread has taken it.
	std::lock_guard<std::mutex> wl(g_winMx);
	ANativeWindow* old = nullptr;
	{
		std::lock_guard<std::recursive_mutex> sl(g_surfMx);
		if (vk.window == w && w) {
			ANativeWindow_release(w); // same window, new size
			w = vk.window;
		} else {
			old = vk.window;
			vk.window = w;
			vk.windowChanged = false;
		}
		vk.needRecreate = true;
	}
	if (g_setWindow && g_windowHandedOver) g_setWindow(w);
	if (old) ANativeWindow_release(old);
}

JNI(void, nativeSurfaceDestroyed)(JNIEnv*, jclass) {
	// the core's swapchain (ARMSX2) / the EGL window surface (N64) must be gone before the
	// surface is (Android)
	std::lock_guard<std::mutex> wl(g_winMx);
	if (g_setWindow && g_windowHandedOver) g_setWindow(nullptr);
	ANativeWindow* w;
	{
		std::lock_guard<std::recursive_mutex> sl(g_surfMx);
#if MB_PRESENT
		dropSwapchain();
#endif
		w = vk.window;
		vk.window = nullptr;
		vk.windowChanged = false;
	}
	// OpenGL ES: the EGL window surface is current on the emulation thread, which lets go of it
	if (g_glMode && g_running.load()) {
		std::unique_lock<std::mutex> l(g_glDropMx);
		g_glDropWindow = true;
		g_glDropCv.wait_for(l, std::chrono::milliseconds(1000), []() { return !g_glDropWindow; });
		g_glDropWindow = false;
	}
	if (w) ANativeWindow_release(w);
}

JNI(void, nativeSetPaused)(JNIEnv*, jclass, jboolean paused) {
	g_paused = paused == JNI_TRUE;
}

// the speed buttons (UI-45): 1 or 100 = normal speed, 2 = twice as fast (an older app), else
// percent (no sound meanwhile)
JNI(void, nativeSetSpeed)(JNIEnv*, jclass, jint speed) {
	g_speed = speed <= 1 ? 100 : speed <= 4 ? speed * 100 : std::clamp<jint>(speed, 10, 1000);
}

JNI(void, nativeSetVolume)(JNIEnv*, jclass, jint percent) {
	g_volume = std::clamp<jint>(percent, 0, 100);
	LOGI("game volume %d %%", static_cast<int>(g_volume.load()));
}

// (Dev 2026-12-20) a physical keyboard's key (RETROK_*) pressed / released
JNI(void, nativeSetKey)(JNIEnv*, jclass, jint key, jboolean down) {
	if (key > 0 && key < RETROK_LAST) g_keys[key] = down ? 1 : 0;
}

JNI(void, nativeSetButtons)(JNIEnv*, jclass, jint mask) {
	g_buttons = static_cast<uint32_t>(mask);
}

JNI(void, nativeSetAxis)(JNIEnv*, jclass, jint axis, jint value) {
	if (axis >= 0 && axis < 4) g_axes[axis] = static_cast<int16_t>(std::clamp<jint>(value, -32767, 32767));
}

// netplay: a connected TCP socket (its descriptor, now the frontend's) and this phone's port,
// before nativeStart; the game then runs in lockstep with the other phone
JNI(void, nativeNetStart)(JNIEnv*, jclass, jint fd, jint localPort) {
	netCloseAll();
	g_netFds.push_back(fd);
	g_netLocal = localPort == 1 ? 1 : 0;
	g_netHost = g_netLocal == 0;
	g_netPlayers = 2;
	g_netPorts = 2;
	g_netState = 0;
}

// netplay of more phones: the host (localPort 0) gives each guest's socket in port order, a guest the host's
JNI(void, nativeNetStartMany)(JNIEnv* env, jclass, jintArray fds, jint localPort, jint players, jint ports) {
	netCloseAll();
	jsize n = env->GetArrayLength(fds);
	std::vector<jint> v(static_cast<size_t>(n));
	if (n > 0) env->GetIntArrayRegion(fds, 0, n, v.data());
	for (jint fd : v) g_netFds.push_back(fd);
	g_netLocal = std::clamp<jint>(localPort, 0, static_cast<jint>(MB_PORTS) - 1);
	g_netHost = g_netLocal == 0;
	g_netPlayers = std::clamp<jint>(players, 2, static_cast<jint>(MB_PORTS));
	// every port of the game plugged in from the start on every phone (the same console everywhere: ARMSX2's multitap
	// put in at different frames would make the phones' games differ)
	g_netPorts = std::clamp<jint>(ports, g_netPlayers, static_cast<jint>(MB_PORTS));
	g_portsWanted = g_netPorts;
	g_netState = 0;
}

/** 0 no netplay, 1 playing together, 2 ended */
JNI(jint, nativeNetState)(JNIEnv*, jclass) {
	return g_netState.load();
}

JNI(void, nativeSetPortButtons)(JNIEnv*, jclass, jint port, jint mask) {
	if (port == 0) g_buttons = static_cast<uint32_t>(mask);
	else if (port > 0 && port < static_cast<jint>(MB_PORTS)) g_portButtons[port] = static_cast<uint32_t>(mask);
}

JNI(void, nativeSetPortAxis)(JNIEnv*, jclass, jint port, jint axis, jint value) {
	if (axis < 0 || axis >= 4 || port < 0 || port >= static_cast<jint>(MB_PORTS)) return;
	(port == 0 ? g_axes : g_portAxes[port])[axis] = static_cast<int16_t>(std::clamp<jint>(value, -32767, 32767));
}

/** A player on {@code port} (0-based) came: the core's ports up to it get a controller. */
JNI(void, nativeOpenPort)(JNIEnv*, jclass, jint port) {
	if (port < 0 || port >= static_cast<jint>(MB_PORTS)) return;
	int want = port + 1, now = g_portsWanted.load();
	while (want > now && !g_portsWanted.compare_exchange_weak(now, want)) {
	}
}

JNI(jboolean, nativeSaveState)(JNIEnv* env, jclass, jstring path) {
	std::string p = str(env, path);
	return callOnEmu([p]() { return saveStateTo(p); }, 30000) ? JNI_TRUE : JNI_FALSE;
}

JNI(jboolean, nativeLoadState)(JNIEnv* env, jclass, jstring path) {
	std::string p = str(env, path);
	return callOnEmu([p]() { return loadStateFrom(p); }, 30000) ? JNI_TRUE : JNI_FALSE;
}

JNI(void, nativeReset)(JNIEnv*, jclass) {
	if (g_started.load()) runOnEmuThread([]() { core.reset(); });
}

JNI(void, nativeSetOption)(JNIEnv* env, jclass, jstring key, jstring value) {
	std::lock_guard<std::mutex> l(g_optionsMx);
	g_options[str(env, key)] = str(env, value);
	g_optionsDirty = true;
}

JNI(jint, nativeFrames)(JNIEnv*, jclass) {
	return g_frames.load();
}

/** "runs frames long maxGapMs underruns overflow fillMs" since the last call (counters reset). */
JNI(jstring, nativeStats)(JNIEnv* env, jclass) {
	char buf[480];
	int64_t fill = ringFill();
	// the PS2's own speed: the sound it made in this time against 48 kHz (100 = full speed)
	auto now = Clock::now();
	double secs = std::chrono::duration<double>(now - g_statsSince).count();
	g_statsSince = now;
	double speed = secs > 0 ? g_audioIn.exchange(0) * 100.0 / (g_sampleRate * secs) : 0;
	snprintf(buf, sizeof(buf), "speed=%.1f%% runs=%lld long=%lld maxGapMs=%.1f underruns=%lld overflow=%lld audioMs=%.0f drc=%.4f", speed,
		static_cast<long long>(g_runs.exchange(0)), static_cast<long long>(g_longFrames.exchange(0)),
		g_maxGapUs.exchange(0) / 1000.0, static_cast<long long>(g_underruns.exchange(0)),
		static_cast<long long>(g_overflowFrames.exchange(0)), fill * 1000.0 / g_sampleRate, g_drcRatio.load());
	{
		long long n = g_auN.exchange(0);
		double sq = g_auSq.exchange(0);
		size_t len = strlen(buf);
		snprintf(buf + len, sizeof(buf) - len, " rms=%.0f", n > 0 ? std::sqrt(sq / n) : 0.0);
		len = strlen(buf);
		snprintf(buf + len, sizeof(buf) - len, " vr=hw%lld/dupe%lld/soft%lld size=%ux%u img=%ux%u lit=%d/64 px=%06x,%06x,%06x,%06x,%06x",
			g_vrHw.exchange(0), g_vrDupe.exchange(0), g_vrSoft.exchange(0), g_vrW.load(), g_vrH.load(), g_imageW, g_imageH, g_pxLit.load(),
			g_px[0].load(), g_px[1].load(), g_px[2].load(), g_px[3].load(), g_px[4].load());
		g_pxRead.store(1);
	}
	// ARMSX2: the time between presented frames (the core presents to the window itself)
	int64_t pn = g_presentN.exchange(0), pus = g_presentUs.exchange(0), pmax = g_presentMaxUs.exchange(0);
	if (pn > 0) {
		size_t len = strlen(buf);
		snprintf(buf + len, sizeof(buf) - len, " frameMs=%.2f frameMaxMs=%.1f presented=%lld", pus / 1e3 / pn,
			pmax / 1e3, static_cast<long long>(pn));
	}
	return env->NewStringUTF(buf);
}

// stream sound: on (the ring starts empty) / off
JNI(void, nativeAudioTap)(JNIEnv*, jclass, jboolean on) {
	if (on) g_tapR = g_tapW.load(std::memory_order_acquire);
	g_tapOn.store(on, std::memory_order_release);
	LOGI("stream sound %s (rate %.0f)", on ? "on" : "off", g_sampleRate);
}

// the core's sound rate
JNI(jint, nativeAudioRate)(JNIEnv*, jclass) {
	return static_cast<jint>(g_sampleRate + 0.5);
}

// the samples since the last read (stereo, interleaved): the number of frames. A reader too far behind skips to
// the newest kTapFrames / 2, so the sound stays close to the picture.
JNI(jint, nativeAudioRead)(JNIEnv* env, jclass, jshortArray out) {
	if (!out) return 0;
	unsigned cap = static_cast<unsigned>(env->GetArrayLength(out) / 2);
	unsigned w = g_tapW.load(std::memory_order_acquire), r = g_tapR;
	unsigned n = w - r;
	if (n > kTapFrames / 2) { r = w - kTapFrames / 2; n = kTapFrames / 2; }
	if (n > cap) n = cap;
	if (n == 0) return 0;
	jshort* dst = env->GetShortArrayElements(out, nullptr);
	if (!dst) return 0;
	for (unsigned k = 0; k < n; k++) {
		unsigned i = (r + k) & (kTapFrames - 1);
		dst[k * 2] = g_tap[i * 2];
		dst[k * 2 + 1] = g_tap[i * 2 + 1];
	}
	env->ReleaseShortArrayElements(out, dst, 0);
	g_tapR = r + n;
	return static_cast<jint>(n);
}

JNI(jfloat, nativeTargetFps)(JNIEnv*, jclass) {
	return static_cast<jfloat>(g_fps);
}
