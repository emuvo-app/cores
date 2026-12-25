/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * One engine's game screen at a time: the screen (in its own process) writes its pid into a file
 * of the app ("&lt;pid&gt;" while open, "&lt;pid&gt; closing" while it shuts down); the host waits for
 * the previous screen before it starts the engine again. Only the file goes between processes.
 */
public final class EngineSession {
	private static final String TAG = "EngineSession";

	public static final EngineSession PSP = new EngineSession("psp_session", false, "PSP");
	public static final EngineSession DOLPHIN = new EngineSession("dolphin_session", false, "GameCube/Wii");
	public static final EngineSession FLYCAST = new EngineSession("flycast_session", true, "Dreamcast");
	/**
	 * ARMSX2's core cannot load a second game in the process that ran one (retro_load_game asserts:
	 * phone test 2026-11-26, job 1126-0126-px1): the host asks an open PS2 screen to close
	 * ({@link #ARMSX2_CLOSE}) and waits until its process is gone, so every game starts in a fresh one.
	 */
	public static final EngineSession ARMSX2 = new EngineSession("armsx2_session", false, "PS2");
	/** Broadcast (this app only) that closes an open ARMSX2 game screen as "back to the library" does. */
	public static final String ARMSX2_CLOSE = "app.emuvo.armsx2.CLOSE";

	/** The pid of an open (not closing) screen of this engine whose process is alive, or null. */
	public String openPid(Context c) {
		String s = read(file(c));
		if (s == null || !s.matches("\\d{1,7}")) return null;
		return new File("/proc/" + s).exists() ? s : null;
	}
	public static final EngineSession N64 = new EngineSession("n64_session", true, "N64");
	/** Arcade (compact MAME) in ":arcade" (package C+D completion), made like N64's */
	public static final EngineSession ARCADE = new EngineSession("arcade_session", true, "Arcade");
	/** (2026-12-22) PS Vita in ":vita", made like Arcade's */
	public static final EngineSession VITA = new EngineSession("vita_session", true, "PS Vita");
	/** (R03, F-016) PS2 on Play! in ":play": the process ends after the game screen closes, like N64's */
	public static final EngineSession PLAY = new EngineSession("play_session", true, "PS2 (Play!)");

	private final String file;
	/** true: only a closing screen is waited for (an open one hands over inside its own process) */
	private final boolean closingOnly;
	private final String name;

	private EngineSession(String file, boolean closingOnly, String name) {
		this.file = file;
		this.closingOnly = closingOnly;
		this.name = name;
	}

	private File file(Context c) {
		return new File(c.getFilesDir(), file);
	}

	public void opened(Context c) {
		write(file(c), String.valueOf(Process.myPid()));
	}

	public void closing(Context c) {
		write(file(c), Process.myPid() + " closing");
	}

	public void closed(Context c) {
		File f = file(c);
		String s = read(f);
		String me = String.valueOf(Process.myPid());
		if (s != null && (s.equals(me) || s.startsWith(me + " "))) {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}

	/** Waits (off the main thread) up to {@code maxMs} for the previous screen. Returns the ms waited. */
	public long waitForPrevious(Context c, long maxMs) {
		File f = file(c);
		long start = SystemClock.uptimeMillis();
		while (true) {
			String s = read(f);
			if (s == null) break;
			String pid;
			if (s.matches("\\d{1,7} closing")) pid = s.substring(0, s.indexOf(' '));
			else if (!closingOnly && s.matches("\\d{1,7}")) pid = s;
			else break;
			if (!new File("/proc/" + pid).exists()) break;
			if (SystemClock.uptimeMillis() - start > maxMs) {
				Log.w(TAG, "previous " + name + " game screen still open after " + maxMs + " ms");
				break;
			}
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return SystemClock.uptimeMillis() - start;
	}

	public static String read(File f) {
		if (!f.isFile()) return null;
		try (FileInputStream in = new FileInputStream(f)) {
			byte[] b = new byte[(int) Math.min(f.length(), 4096)];
			int n = in.read(b);
			return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8).trim() : null;
		} catch (IOException e) {
			return null;
		}
	}

	public static void write(File f, String text) {
		File tmp = new File(f.getPath() + ".tmp");
		try (FileOutputStream out = new FileOutputStream(tmp)) {
			out.write(text.getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			Log.w(TAG, "write " + f, e);
			return;
		}
		if (!tmp.renameTo(f)) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
		}
	}
}
