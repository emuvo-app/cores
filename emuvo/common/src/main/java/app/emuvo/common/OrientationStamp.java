/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.io.File;
import java.io.IOException;

/**
 * (CORE-RETRO-001, 2026-12-24) The time of a game's own orientation choice against the time of the general setting's
 * (files/mb_orientation_at, {@link SystemBars#orientationChosenAt}): the newest choice wins. The general setting's file
 * is made at its first asking, which was after a game's first own choice — that choice then looked older than the
 * general setting and was not used (always from the game's settings screen, which never set its marker's time).
 * Files only (no Android classes): tested on the JVM.
 */
public final class OrientationStamp {
	static final String GENERAL = "mb_orientation_at";
	static final String JAVA_SINCE = "mb_java_orient_since";

	private OrientationStamp() {
	}

	/** when the general setting was last chosen; its file is made now when there is none yet */
	public static long generalAt(File filesDir) {
		File f = new File(filesDir, GENERAL);
		try {
			//noinspection ResultOfMethodCallIgnored
			if (!f.exists()) f.createNewFile();
		} catch (IOException | RuntimeException ignored) {
		}
		return f.lastModified();
	}

	/**
	 * (owner 2026-12-25 21:49) the general setting's time when the Java games got a setting of their own, kept from then
	 * on: a game's own choice older than it had given way already; later changes of the general one do not reach the games
	 */
	public static long javaSince(File filesDir) {
		File f = new File(filesDir, JAVA_SINCE);
		try {
			if (!f.exists()) {
				long general = generalAt(filesDir);
				//noinspection ResultOfMethodCallIgnored
				f.createNewFile();
				if (general > 0) //noinspection ResultOfMethodCallIgnored
					f.setLastModified(general);
			}
		} catch (IOException | RuntimeException ignored) {
		}
		return f.lastModified();
	}

	/**
	 * This game's own orientation is chosen now ({@code marker}: mb_orient_owner in its profile folder): the general
	 * setting's time exists first, the marker's time is now — never older than the general one.
	 */
	public static void ownChosenNow(File filesDir, File marker) {
		long general = generalAt(filesDir);
		try {
			//noinspection ResultOfMethodCallIgnored
			marker.createNewFile();
			if (!marker.setLastModified(System.currentTimeMillis()) && marker.lastModified() < general) {
				// a file system that does not take a set time: the marker made anew is of now
				//noinspection ResultOfMethodCallIgnored
				marker.delete();
				//noinspection ResultOfMethodCallIgnored
				marker.createNewFile();
			}
		} catch (IOException | RuntimeException ignored) {
		}
	}

	/** the game's own choice counts: chosen, and not before the general setting was last chosen */
	public static boolean ownCounts(File filesDir, File marker) {
		if (!marker.exists()) return false;
		long general = generalAt(filesDir);
		return general <= 0 || marker.lastModified() >= general;
	}
}
