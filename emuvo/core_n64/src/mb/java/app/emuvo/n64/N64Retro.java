/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.n64;

import android.content.Context;
import android.util.Log;
import android.view.Surface;

/**
 * Emuvo's frontend (libmbn64.so, tools/ps2front/mbps2.cpp built with MB_N64=1) around the Mupen64Plus-Next libretro core with GLideN64
 * (libmupen64plus_next_gles3_libretro_android.so). The frontend runs the core on a thread of its own: one game per
 * process. The game screen talks to it only through this class.
 */
public final class N64Retro {
	private static final String TAG = "MbN64";
	public static final String CORE = "mupen64plus_next_gles3_libretro_android";

	/** both libraries could be loaded */
	public static final boolean loaded;

	static {
		boolean ok;
		try {
			// only the frontend: it dlopens the core itself (as RetroArch does)
			System.loadLibrary("mbn64");
			ok = true;
		} catch (UnsatisfiedLinkError e) {
			Log.e(TAG, "cannot load the N64 frontend", e);
			ok = false;
		}
		loaded = ok;
	}

	/** What the game screen hears from the frontend (on the emulation thread). */
	public interface Listener {
		/** The game runs (graphics ready, first retro_run next). */
		void onStarted();

		/** The emulation thread ended; {@code error} is null after a normal stop. */
		void onEnded(String error);
	}

	private static volatile Listener listener;
	// Lint StaticFieldLeak: an application context (getApplicationContext() below), which lives as long as the process: no leak
	@android.annotation.SuppressLint("StaticFieldLeak")
	private static volatile Context context;

	private N64Retro() {
	}

	public static void setListener(Context c, Listener l) {
		context = c.getApplicationContext();
		listener = l;
	}

	public static void clearListener(Listener l) {
		if (listener == l) listener = null;
	}

	// ------------------------------------------------------------------ natives

	/** Starts the emulation thread: core options as key, value pairs. False if one runs. */
	static native boolean nativeStart(String systemDir, String gamePath, String[] options);
	/** The cartridge save file (RETRO_MEMORY_SAVE_RAM), read at the start and written while playing. */
	static native void nativeSetSaveRamFile(String path);
	static native void nativeStop();
	/** Waits until the emulation thread has ended; false on timeout. */
	static native boolean nativeJoin(int timeoutMs);
	/** The game runs (started, not yet ended). */
	static native boolean nativeRunning();
	static native void nativeSetSurface(Surface surface);
	static native void nativeSurfaceDestroyed();
	static native void nativeSetPaused(boolean paused);

	/** The 2× button: 2 = twice as fast without sound while held, 1 = normal again. */
	static native void nativeSetSpeed(int speed);

	/** the game's volume, percent (0: silent) */
	static native void nativeSetVolume(int percent);
	/** RetroPad buttons held (bit = RETRO_DEVICE_ID_JOYPAD_*). */
	static native void nativeSetButtons(int mask);
	/** 0 left x, 1 left y, 2 right x, 3 right y; -32767..32767, y positive = down. */
	static native void nativeSetAxis(int axis, int value);
	/** the second player's pad (port 1: the second phone with the screen); port 0 = nativeSetButtons */
	static native void nativeSetPortButtons(int port, int mask);

	/** a player on {@code port} (0-based) came: the core's ports up to it get a controller (players 3…) */
	static native void nativeOpenPort(int port);
	static native void nativeSetPortAxis(int port, int axis, int value);
	/** «Вдвоём по сети»: a connected socket (the frontend takes the descriptor) and this phone's port, before nativeStart */
	static native void nativeNetStart(int fd, int localPort);

	/** netplay of more phones (before nativeStart): host (localPort 0) each guest's socket in port order, a guest the host's; ports: the game's, all plugged in */
	static native void nativeNetStartMany(int[] fds, int localPort, int players, int ports);
	/** 0 no netplay, 1 playing together, 2 ended */
	static native int nativeNetState();
	/** On the emulation thread, waited for. False when no game runs or the core refuses. */
	static native boolean nativeSaveState(String path);
	static native boolean nativeLoadState(String path);
	static native void nativeReset();
	static native void nativeSetOption(String key, String value);
	/** Frames shown since the start. */
	static native int nativeFrames();
	/** Measurements since the last call (runs, long frames, audio running dry / overflowing). */
	static native String nativeStats();
	/** The game's frame rate (about 60 NTSC, 50 PAL). */
	static native float nativeTargetFps();

	// ---- stream sound (owner, 2026-12-12): the core's own samples for the second phone, as libmbgl does

	static native void nativeAudioTap(boolean on);

	static native int nativeAudioRate();

	static native int nativeAudioRead(short[] stereo);

	/** the game's sound for {@link app.emuvo.common.StreamHost}; null without the frontend (or an older one) */
	static app.emuvo.common.StreamHost.AudioSource audioSource() {
		if (!loaded) return null;
		try {
			nativeAudioRate();
		} catch (UnsatisfiedLinkError e) {
			return null;
		}
		return new app.emuvo.common.StreamHost.AudioSource() {
			@Override
			public void tap(boolean on) {
				nativeAudioTap(on);
			}

			@Override
			public int rate() {
				return nativeAudioRate();
			}

			@Override
			public int read(short[] stereo) {
				return nativeAudioRead(stereo);
			}
		};
	}

	// ------------------------------------------------------------------ callbacks from native

	static void onStarted() {
		Listener l = listener;
		if (l != null) l.onStarted();
	}

	static void onEnded(String error) {
		Listener l = listener;
		if (l != null) l.onEnded(error);
	}

	/** The game's pad motors (0..65535 each) for player [port]: the gamepad's motors, or the phone. */
	static void onRumble(int port, int weak, int strong) {
		try {
			app.emuvo.common.PadRumble.rumble(context, port, weak / 65535f, strong / 65535f);
		} catch (Throwable ignored) {
		}
	}
}
