/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;
import java.io.IOException;

/**
 * The library's «Играть» on a game that has a «Продолжить»: the next start of that game begins
 * from the start, without loading Emuvo's automatic resume point (in-game saves and slots are not
 * touched; the old resume point stays until the game writes a new one). Game screens run in
 * several processes, so the request is a file (files/mb_storage/fresh/&lt;id&gt;), taken once by
 * the game screen at its first start. A request older than two minutes is ignored.
 */
public final class FreshStart {
	private static final long MAX_AGE_MS = 120_000;

	private FreshStart() {
	}

	private static File file(Context c, String id) {
		return new File(new File(new File(c.getFilesDir(), "mb_storage"), "fresh"),
				id.replaceAll("[^A-Za-z0-9_.-]", "_"));
	}

	/** set (fresh start) or cleared (a normal start, the resume point is loaded) */
	public static void request(Context c, String id, boolean fresh) {
		if (id == null) return;
		File f = file(c, id);
		if (!fresh) {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			return;
		}
		File parent = f.getParentFile();
		//noinspection ResultOfMethodCallIgnored
		if (parent != null) parent.mkdirs();
		try {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			//noinspection ResultOfMethodCallIgnored
			f.createNewFile();
		} catch (IOException ignored) {
		}
	}

	/** true once after {@link #request} with fresh: the game screen skips its resume point */
	public static boolean take(Context c, String id) {
		if (id == null) return false;
		File f = file(c, id);
		if (!f.exists()) return false;
		boolean recent = System.currentTimeMillis() - f.lastModified() < MAX_AGE_MS;
		//noinspection ResultOfMethodCallIgnored
		f.delete();
		if (recent) RecentActions.add(c, "fresh start " + id);
		return recent;
	}
}
