// Emuvo bridge for PPSSPP's Android app (libppsspp_jni.so).
// Copied by tools/cores/build-cores.sh to android/jni/mb_bridge.h in the PPSSPP source tree.
// When Emuvo starts PPSSPP (org.ppsspp.ppsspp.MbBridge called before the activity's
// onCreate), PPSSPP's own menus are never shown: a finished or failed game ends in a blank
// screen and Emuvo is told through MbBridge.Listener.
//
// Copyright (c) 2026 Emuvo
// SPDX-License-Identifier: GPL-2.0-or-later

#pragma once

#include "ppsspp_config.h"

class Screen;

#if PPSSPP_PLATFORM(ANDROID) && !defined(__LIBRETRO__)

// True once MbBridge (Java) has been set up in this process. Read from any thread.
bool MbBridge_Active();

// Screen shown instead of PPSSPP's main menu when the game has ended (or could not start).
// Its first update tells Emuvo (Listener.onGameStopped). Emu thread only.
Screen *MbBridge_CreateStoppedScreen(const char *reason);

// EmuScreen hooks, all on the emu thread.
void MbBridge_OnGameStarted();     // end of EmuScreen::bootComplete()
void MbBridge_OnEmuFrame();        // start of EmuScreen::RunEmulation(), every emulated frame
void MbBridge_OnPauseRequested();  // instead of pushing GamePauseScreen (Back key, pause virtual key)
void MbBridge_OnBootFailed(const char *error);
void MbBridge_RetryStopLater();    // REQUEST_GAME_STOP arrived during boot: ask again next frame

// Graphics backend diagnostics (Emuvo's PSP settings show them). Called by NativeInit /
// NativeApp.init whether or not MbBridge is active; they only store values.
void MbBridge_NoteRequestedBackend(int backend);   // g_Config.iGPUBackend as loaded from the ini
void MbBridge_NoteBackendFallback(const char *reason);  // PPSSPP left the requested backend

#else

inline bool MbBridge_Active() { return false; }
inline Screen *MbBridge_CreateStoppedScreen(const char *) { return nullptr; }
inline void MbBridge_OnGameStarted() {}
inline void MbBridge_OnEmuFrame() {}
inline void MbBridge_OnPauseRequested() {}
inline void MbBridge_OnBootFailed(const char *) {}
inline void MbBridge_RetryStopLater() {}
inline void MbBridge_NoteRequestedBackend(int) {}
inline void MbBridge_NoteBackendFallback(const char *) {}

#endif
