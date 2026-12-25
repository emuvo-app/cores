/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;

/**
 * N64 games whose picture GLideN64's frame buffer emulation leaves black (owner, 2026-12-12: SM64 Multiplayer 1.4
 * ran with sound and 60 frames a second, every frame black; with «Эмуляция кадрового буфера» off it showed). The
 * N64 screen marks such a game once (a black picture with sound since the start, about 20 s); from then on the
 * game starts with the emulation off, unless the player set that option for the game himself. Commercial games
 * keep it on (their pause screens, photos and effects need it).
 */
public final class N64Picture {
	/** the core option */
	public static final String FB_EMULATION = "mupen64plus-EnableFBEmulation";

	private N64Picture() {
	}

	private static File file(Context c, String gameId) {
		return file(c, gameId, "n64-fb-off");
	}

	private static File file(Context c, String gameId, String dir) {
		String safe = gameId.replaceAll("[^A-Za-z0-9._-]", "_");
		return new File(new File(c.getApplicationContext().getFilesDir(), dir), safe);
	}

	/**
	 * (owner, 2026-12-12: Kraken64 never drew a frame) Games the HLE RSP cannot run (homebrew with its own RSP
	 * programs: no picture, no sound): marked by the N64 screen when no frame came in its first seconds; they start
	 * with the low-level RSP (cxd4) from then on.
	 */
	public static boolean lle(Context c, String gameId) {
		return gameId != null && !gameId.isEmpty() && file(c, gameId, "n64-lle").isFile();
	}

	public static void markLle(Context c, String gameId) {
		touch(gameId == null || gameId.isEmpty() ? null : file(c, gameId, "n64-lle"));
	}

	/**
	 * (owner, 2026-12-13: «алғаш ашылғанда ғана») The game's picture was checked once (a coloured frame seen with the
	 * frame buffer emulation on): its later starts are not watched — no silent loading screen, no restart.
	 */
	public static boolean pictureOk(Context c, String gameId) {
		return gameId != null && !gameId.isEmpty() && file(c, gameId, "n64-pic-ok").isFile();
	}

	public static void markPictureOk(Context c, String gameId) {
		touch(gameId == null || gameId.isEmpty() ? null : file(c, gameId, "n64-pic-ok"));
	}

	private static void touch(File f) {
		if (f == null) return;
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		try {
			//noinspection ResultOfMethodCallIgnored
			f.createNewFile();
		} catch (java.io.IOException ignored) {
		}
	}

	/**
	 * A homebrew cartridge by its header, read before the start (no waiting): both header checksums zero, or the
	 * country byte zero («Demo»). Commercial games never have either. Byte orders .z64 / .v64 / .n64.
	 */
	public static boolean homebrewHeader(File rom) {
		if (rom == null || !rom.isFile()) return false;
		byte[] h = new byte[64];
		try (java.io.InputStream in = new java.io.FileInputStream(rom)) {
			int n = 0;
			while (n < h.length) {
				int r = in.read(h, n, h.length - n);
				if (r < 0) break;
				n += r;
			}
			if (n < h.length) return false;
		} catch (java.io.IOException e) {
			return false;
		}
		int m = ((h[0] & 255) << 24) | ((h[1] & 255) << 16) | ((h[2] & 255) << 8) | (h[3] & 255);
		if (m == 0x37804012) { // .v64: bytes swapped in pairs
			for (int i = 0; i + 1 < h.length; i += 2) { byte t = h[i]; h[i] = h[i + 1]; h[i + 1] = t; }
		} else if (m == 0x40123780) { // .n64: little-endian words
			for (int i = 0; i + 3 < h.length; i += 4) {
				byte a = h[i], b = h[i + 1];
				h[i] = h[i + 3]; h[i + 1] = h[i + 2]; h[i + 2] = b; h[i + 3] = a;
			}
		} else if (m != 0x80371240) {
			return false; // not a cartridge image this check knows
		}
		boolean crcZero = true;
		for (int i = 0x10; i < 0x18; i++) if (h[i] != 0) { crcZero = false; break; }
		return crcZero || h[0x3E] == 0;
	}

	/** the game starts with the frame buffer emulation off (it showed no picture with it) */
	public static boolean fbOff(Context c, String gameId) {
		return gameId != null && !gameId.isEmpty() && file(c, gameId).isFile();
	}

	public static void markFbOff(Context c, String gameId) {
		touch(gameId == null || gameId.isEmpty() ? null : file(c, gameId));
	}
}
