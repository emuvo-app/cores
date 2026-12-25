/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The player's last actions (game opened or closed, pause menu choices, notices shown), for
 * "Report a problem". A small text file shared by the app's processes (the game screens run in
 * their own): files/mb_recent_actions.txt, one line per action, cut to the last {@link #KEEP}
 * lines. No file names or addresses are written, only what was chosen.
 */
public final class RecentActions {
	private static final String TAG = "RecentActions";
	private static final String FILE = "mb_recent_actions.txt";
	private static final int KEEP = 40;
	private static final long MAX_BYTES = 16 * 1024;

	private RecentActions() {
	}

	public static File file(Context c) {
		return new File(c.getFilesDir(), FILE);
	}

	public static void add(Context c, String what) {
		if (c == null || what == null) return;
		String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
				+ "  " + android.os.Process.myPid() + "  " + what.replace('\n', ' ') + "\n";
		File f = file(c.getApplicationContext() != null ? c.getApplicationContext() : c);
		synchronized (RecentActions.class) {
			try (FileOutputStream out = new FileOutputStream(f, true)) {
				out.write(line.getBytes(StandardCharsets.UTF_8));
			} catch (IOException e) {
				Log.w(TAG, "add", e);
				return;
			}
			if (f.length() > MAX_BYTES) trim(f);
		}
	}

	/** The last lines, oldest first ("(none)" when nothing was written). */
	public static String read(Context c) {
		File f = file(c);
		if (!f.isFile()) return "(none)\n";
		String[] lines = text(f).split("\n");
		StringBuilder sb = new StringBuilder();
		for (int i = Math.max(0, lines.length - KEEP); i < lines.length; i++) {
			if (!lines[i].isEmpty()) sb.append(lines[i]).append('\n');
		}
		return sb.length() == 0 ? "(none)\n" : sb.toString();
	}

	private static void trim(File f) {
		String[] lines = text(f).split("\n");
		StringBuilder sb = new StringBuilder();
		for (int i = Math.max(0, lines.length - KEEP); i < lines.length; i++) sb.append(lines[i]).append('\n');
		File tmp = new File(f.getPath() + ".tmp");
		try (FileOutputStream out = new FileOutputStream(tmp)) {
			out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			return;
		}
		//noinspection ResultOfMethodCallIgnored
		tmp.renameTo(f);
	}

	private static String text(File f) {
		try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
			long len = Math.min(r.length(), MAX_BYTES * 2);
			r.seek(r.length() - len);
			byte[] b = new byte[(int) len];
			r.readFully(b);
			return new String(b, StandardCharsets.UTF_8);
		} catch (IOException e) {
			return "";
		}
	}
}
