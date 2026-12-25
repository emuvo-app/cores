/*
 * Emuvo: control of PPSSPP's Android engine (libppsspp_jni.so) from Emuvo's PSP screen.
 * Placed into the PSP module (core_psp/src/ppsspp/java) by tools/cores/place-cores.sh; the native
 * side is tools/cores/ppsspp/mb_bridge.cpp.
 *
 * Use from the activity that extends PpssppActivity, BEFORE super.onCreate():
 *   MbBridge.prepare(this, memstickDir);   // memstick + embedded mode (no PPSSPP menus)
 *   MbBridge.setListener(listener);
 * The game to boot is the intent's data URI (Uri.fromFile(game)), as with PPSSPP's shortcuts.
 *
 * Copyright (c) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.ppsspp.ppsspp;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Keep;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Keep
public final class MbBridge {
	private static final String TAG = "MbBridge";

	/** Callbacks, always on the UI thread. */
	public interface Listener {
		/** op is "save" or "load". */
		void onStateResult(String op, int slot, boolean ok);
		/** The game booted; id is its disc id, e.g. "ULUS10041". */
		void onGameStarted(String id);
		/** The game ended (stopGame, the game quit, or it could not be started). */
		void onGameStopped();
		/** Back key / a gamepad's pause button pressed in game (PPSSPP would open its pause menu). */
		default void onPauseRequested() {}
		/**
		 * What the engine runs with, as "key=value" lines: backend (Vulkan|OpenGL), requested
		 * (the backend in the config before any fallback), fallback (vulkan_unavailable,
		 * vulkan_init_failed, failed_last_time, unknown or empty), render (WxH of PSP frames),
		 * scale, resolution_setting, display, game. Sent after the game has drawn its first
		 * frames, and again when the render size changes.
		 */
		default void onEngineInfo(String info) {}
	}

	private static final Handler MAIN = new Handler(Looper.getMainLooper());
	private static volatile Listener listener;
	private static volatile boolean embedded;

	static {
		// PpssppActivity's static initializer loads libppsspp_jni.so.
		if (!PpssppActivity.libraryLoaded) {
			Log.e(TAG, "libppsspp_jni.so is not loaded");
		}
	}

	private MbBridge() {
	}

	/**
	 * Call before super.onCreate() of the PpssppActivity subclass. Makes PPSSPP use memstickDir as
	 * its memory stick (PSP/SAVEDATA, PSP/PPSSPP_STATE, PSP/SYSTEM/ppsspp.ini) through PPSSPP's own
	 * memstick_dir.txt in the app's files dir (read by NativeInit), and switches the engine to
	 * embedded mode: no PPSSPP menus, no storage permission prompt, game end -> onGameStopped.
	 * Returns false if the memstick dir or memstick_dir.txt could not be written.
	 */
	public static boolean prepare(Context context, String memstickDir) {
		setEmbedded();
		File dir = new File(memstickDir);
		if (!dir.isDirectory() && !dir.mkdirs()) {
			Log.e(TAG, "cannot create memstick dir " + memstickDir);
			return false;
		}
		File txt = new File(context.getFilesDir(), "memstick_dir.txt");
		try (FileOutputStream out = new FileOutputStream(txt)) {
			out.write(dir.getAbsolutePath().getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			Log.e(TAG, "cannot write " + txt, e);
			return false;
		}
		return true;
	}

	/** Listener for the callbacks (UI thread), null to stop them. A non-null one also switches the
	 * engine to embedded mode (which stays on for the process). */
	public static void setListener(Listener l) {
		listener = l;
		if (l != null) {
			setEmbedded();
		}
	}

	/** True once prepare() or setListener() was called in this process. */
	public static boolean isEmbedded() {
		return embedded;
	}

	private static synchronized void setEmbedded() {
		if (!embedded && PpssppActivity.libraryLoaded) {
			nativeSetActive();
			embedded = true;
		}
	}

	/** Emulation stops (true) or continues (false); the last picture stays on screen. */
	public static native void setPaused(boolean paused);

	/** The 2× button: 2 = twice as fast without sound while held, 1 = normal again. */
	public static native void setSpeed(int speed);

	/** Save state into PPSSPP's slot (0-based, as SaveState::SaveSlot); result via the listener. */
	public static native void saveState(int slot);

	/** Load state from PPSSPP's slot (0-based); result via the listener. */
	public static native void loadState(int slot);

	/** Whether the running game has a save state in the slot. */
	public static native boolean hasState(int slot);

	/** Ends the game cleanly (emulator shut down, config saved); then onGameStopped. */
	public static native void stopGame();

	/** Restarts the game (PPSSPP's Reset); onGameStarted is called again when it has booted. */
	public static native void resetGame();

	/** PSP vblanks since the game booted (59.94 per second at full speed). */
	public static native long vblanks();

	/** (2026-12-13) the ad-hoc server the game uses from its next multiplayer on, set while it runs (no restart) */
	public static native void setAdhocServer(String server);

	/** Disc id of the running game, "" before boot. */
	public static native String gameId();

	/**
	 * Frame timing recorder: from the next game start, MBTEST logs every 5 s
	 * "psp perf fps X avg_ms Y p95_ms Z p99_ms W long_frames(>25ms) N game_speed S audio_underruns U ...".
	 * Also switched on by the system property debug.emuvo.pspperf=1 (adb shell setprop, any
	 * build). Off: no work besides one flag check per frame.
	 */
	public static native void setPerfEnabled(boolean on);

	/** System property for adb-controlled test switches ("" when unset or unreadable). */
	public static String systemProperty(String name) {
		try {
			Class<?> c = Class.forName("android.os.SystemProperties");
			Object v = c.getMethod("get", String.class).invoke(null, name);
			return v != null ? v.toString() : "";
		} catch (Throwable t) {
			return "";
		}
	}

	/**
	 * Folder for PPSSPP's app cache (shader caches &lt;DISC_ID&gt;.glshadercache / .vkshadercache,
	 * FailedGraphicsBackends.txt) when embedded: &lt;no_backup files&gt;/ppsspp-cache. The app's
	 * cache dir is not used: Emuvo empties it (its J2ME loader clears it on every J2ME game
	 * start) and Android may trim it, and a lost shader cache means shaders are compiled again
	 * while the game is played (visible stutter). Caches left in the old place are moved over.
	 * With the system property debug.emuvo.pspcold=1 (psp-bench.sh cold runs) it is emptied.
	 * Called by the patched PpssppActivity.Initialize before NativeApp.init.
	 */
	public static String engineCacheDir(Context context) {
		File dir = new File(context.getNoBackupFilesDir(), "ppsspp-cache");
		if (!dir.isDirectory() && !dir.mkdirs()) {
			Log.e(TAG, "cannot create " + dir);
			return context.getCacheDir().getAbsolutePath();
		}
		File[] old = context.getCacheDir().listFiles();
		if (old != null) {
			for (File f : old) {
				String n = f.getName();
				if (f.isFile() && (n.endsWith(".glshadercache") || n.endsWith(".vkshadercache"))) {
					File to = new File(dir, n);
					if (to.exists() || !f.renameTo(to)) {
						//noinspection ResultOfMethodCallIgnored
						f.delete();
					}
				}
			}
		}
		if ("1".equals(systemProperty("debug.emuvo.pspcold"))) {
			File[] all = dir.listFiles();
			int n = 0;
			if (all != null) {
				for (File f : all) {
					if (f.isFile() && f.delete()) n++;
				}
			}
			Log.i("MBTEST", "psp shader cache cleared (" + n + " files): cold start");
		}
		return dir.getAbsolutePath();
	}

	private static native void nativeSetActive();

	// ---- state results for a waiting caller (Emuvo's automatic resume point)

	private static final Object STATE_LOCK = new Object();
	/** the last state results (newest last): {seq, slot, ok(1/0)} with their op */
	private static final java.util.ArrayDeque<Object[]> STATE_RESULTS = new java.util.ArrayDeque<>();
	private static long stateSeq;

	/** How many state results the engine has reported so far; pass it to {@link #awaitStateResult}. */
	public static long stateResultCount() {
		synchronized (STATE_LOCK) {
			return stateSeq;
		}
	}

	/**
	 * Waits (bounded, any thread) for the result of a save or load in the slot reported after the
	 * count {@code since} (taken with {@link #stateResultCount} before the request). Returns the
	 * result, or null when none came in time. The listener still gets the result on the UI thread.
	 * The result comes from PPSSPP's emu thread, so the UI thread may wait here (the screen's
	 * onPause does, before PPSSPP stops its render loop).
	 */
	public static Boolean awaitStateResult(String op, int slot, long since, long timeoutMs) {
		long end = android.os.SystemClock.uptimeMillis() + timeoutMs;
		synchronized (STATE_LOCK) {
			while (true) {
				for (Object[] r : STATE_RESULTS) {
					if ((Long) r[0] > since && op.equals(r[1]) && (Integer) r[2] == slot) return (Boolean) r[3];
				}
				long left = end - android.os.SystemClock.uptimeMillis();
				if (left <= 0) return null;
				try {
					STATE_LOCK.wait(left);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return null;
				}
			}
		}
	}

	private static void noteStateResult(String op, int slot, boolean ok) {
		synchronized (STATE_LOCK) {
			STATE_RESULTS.addLast(new Object[]{++stateSeq, op, slot, ok});
			while (STATE_RESULTS.size() > 16) STATE_RESULTS.removeFirst();
			STATE_LOCK.notifyAll();
		}
	}

	// Called by mb_bridge.cpp on PPSSPP's threads.
	@Keep
	@SuppressWarnings("unused")
	private static void onNative(int what, String text, int slot, boolean ok) {
		if (what == 3) noteStateResult(text, slot, ok);
		MAIN.post(() -> {
			Listener l = listener;
			if (l == null) {
				return;
			}
			switch (what) {
				case 1:
					l.onGameStarted(text);
					break;
				case 2:
					l.onGameStopped();
					break;
				case 3:
					l.onStateResult(text, slot, ok);
					break;
				case 4:
					l.onPauseRequested();
					break;
				case 5:
					l.onEngineInfo(text);
					break;
				default:
					break;
			}
		});
	}
}
