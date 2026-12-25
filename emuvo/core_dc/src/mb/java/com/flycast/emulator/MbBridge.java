/*
 * Emuvo: glue between Emuvo and Flycast's Android engine (libflycast.so and Flycast's own
 * Java code) inside the Dreamcast module. Flycast's code reads the fields below through
 * tools/cores/flycast/flycast-mb.patch (BaseGLActivity, Emulator); the natives are added to
 * Flycast's Android.cpp by the same patch. See docs/flycast-engine.md.
 *
 * Copyright (c) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package com.flycast.emulator;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.io.File;

@Keep
public final class MbBridge {
	private static final String TAG = "MbBridge";
	/** Flycast's own preferences (its home directory key). */
	private static final String PREFS = "flycast_engine";

	static {
		System.loadLibrary("flycast");
	}

	/**
	 * Flycast's home directory (emu.cfg, data/: BIOS, VMU files, save states), set before Flycast's
	 * initEnvironment; null = Flycast's own choice.
	 */
	@Nullable
	public static volatile String homeDirectory;

	private static volatile boolean embedded;

	private MbBridge() {
	}

	/**
	 * Flycast runs inside Emuvo's process ":flycast": its home directory, its own preference
	 * file, no Application of its own. Call on the main thread before super.onCreate() of the game
	 * screen.
	 */
	public static synchronized void attach(Context context, String homeDir) {
		File h = new File(homeDir);
		File data = new File(h, "data");
		if (!data.isDirectory() && !data.mkdirs()) Log.e(TAG, "cannot create " + data);
		homeDirectory = h.getAbsolutePath();
		embedded = true;
		Emulator.get(context);
	}

	/** True once {@link #attach} ran in this process. */
	public static boolean isEmbedded() {
		return embedded;
	}

	/**
	 * The preferences Flycast's code uses instead of the app's default ones: Emuvo's own
	 * default preferences are written by the main process, which would overwrite Flycast's keys
	 * (and Flycast's writes would overwrite Emuvo's settings).
	 */
	public static SharedPreferences prefs(Context context) {
		return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	// ------------------------------------------------------------------ natives (Android.cpp)

	/**
	 * The name the running game's state files get ("mb-&lt;library id&gt;": "&lt;name&gt;_&lt;slot&gt;.state"
	 * in Flycast's data folder) instead of the game file's name, which many games share (disc.gdi).
	 * "" = Flycast's own naming.
	 */
	public static native void setStateName(String name);

	/** Emuvo: the game's sound for the second phone (a copy of what the speaker gets, while on). */
	public static native void audioTap(boolean on);

	/** the sound rate (Dreamcast: 44.1 kHz) */
	public static native int audioRate();

	/** the samples since the last read (stereo, interleaved): the number of frames */
	public static native int audioRead(short[] stereo);

	/** The 2× button: Flycast's fast-forward while held (as fast as it goes, no sound). */
	public static native void setFastForward(boolean on);

	/** FEATURE-08: percent of the console's speed (0 = as fast as it goes, 100 = normal). */
	public static native void setSpeed(int percent);

	/** FEATURE-08 tests: the emulated time (SH-4 clock) in milliseconds. */
	public static native long emulatedMillis();

	/**
	 * Saves the running game into Flycast's state slot (1..99): stops the emulation if it runs,
	 * saves, starts it again. Blocks; not on the main thread. True if the slot now holds a state.
	 */
	public static native boolean saveState(int slot);

	/** Loads the slot's state (same rules as {@link #saveState}). False if there is none. */
	public static native boolean loadState(int slot);

	/** Seconds since 1970 of the slot's state of the running game; 0 = none. */
	public static native long stateDate(int slot);

	/** Deletes the slot's state file of the running game. */
	public static native void deleteState(int slot);

	/** The running game's id (e.g. "MK-51035"), "" before a game runs. */
	public static native String gameId();

	/** {frames the game drew, frames shown, emulated SH4 cycles, SH4 clock in Hz}. */
	public static native long[] stats();
}
