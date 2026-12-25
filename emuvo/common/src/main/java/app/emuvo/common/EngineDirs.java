/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;
import java.util.Locale;

/** The engines' working folders (the same in the host and in the game processes). */
public final class EngineDirs {
	private EngineDirs() {
	}

	private static File ext(Context c) {
		File ext = c.getExternalFilesDir(null);
		return ext != null ? ext : c.getFilesDir();
	}

	/** PSP: PPSSPP's memory stick */
	public static File pspMemstick(Context c) {
		File m = new File(ext(c), "psp-memstick");
		for (String d : new String[]{"PSP/SAVEDATA", "PSP/PPSSPP_STATE", "PSP/SYSTEM"}) {
			//noinspection ResultOfMethodCallIgnored
			new File(m, d).mkdirs();
		}
		return m;
	}

	/** Dreamcast: Flycast's home */
	public static File flycastHome(Context c) {
		File d = new File(ext(c), "flycast-user");
		//noinspection ResultOfMethodCallIgnored
		new File(d, "data").mkdirs();
		return d;
	}

	/** PS2 (ARMSX2): memory cards and states */
	public static File armsx2Data(Context c) {
		File d = new File(ext(c), "armsx2");
		for (String sub : new String[]{"memcards", "sstates"}) {
			//noinspection ResultOfMethodCallIgnored
			new File(d, sub).mkdirs();
		}
		return d;
	}

	/** PS2 (ARMSX2): the BIOS files the user chose */
	public static File armsx2Bios(Context c) {
		return new File(GamePaths.systemDir(c), "pcsx2/bios");
	}

	/** PS2 (Play!) */
	public static final String PLAY_DATA_SUBDIR = "Play Data Files";

	public static File playData(Context c) {
		File d = new File(ext(c), "ps2-play");
		//noinspection ResultOfMethodCallIgnored
		new File(d, PLAY_DATA_SUBDIR + "/vfs/mc0").mkdirs();
		//noinspection ResultOfMethodCallIgnored
		new File(d, PLAY_DATA_SUBDIR + "/vfs/mc1").mkdirs();
		return d;
	}

	/** An archive (a BIOS kept as .zip / .7z / .rar), not a ROM. */
	public static boolean isArchive(File f) {
		String n = f.getName().toLowerCase(Locale.ROOT);
		return n.endsWith(".zip") || n.endsWith(".7z") || n.endsWith(".rar");
	}
}
