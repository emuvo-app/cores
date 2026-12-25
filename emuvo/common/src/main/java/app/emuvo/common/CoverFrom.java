/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * (owner, 2026-12-13 16:08: the loading screen «100 %» as the prototype emuvo-loading) the prototype's cover flies
 * from its tile in the library to its place on the loading screen. The game screen runs in another process, so the
 * library leaves where the cover was on the screen in a small file (files/mb_cover_from: x y width height time),
 * which the loading screen takes (and removes) when it opens within a few seconds.
 */
public final class CoverFrom {
	private static final long FRESH_MS = 6000;

	private CoverFrom() {
	}

	private static File file(Context c) {
		return new File(c.getFilesDir(), "mb_cover_from");
	}

	/** The library: the cover the game is started from. */
	public static void record(Context c, View cover) {
		if (cover == null || cover.getWidth() <= 0) return;
		int[] p = new int[2];
		cover.getLocationOnScreen(p);
		int w = Math.round(cover.getWidth() * cover.getScaleX()), h = Math.round(cover.getHeight() * cover.getScaleY());
		try (FileOutputStream out = new FileOutputStream(file(c))) {
			out.write((p[0] + " " + p[1] + " " + w + " " + h + " " + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
		} catch (Exception ignored) {
		}
	}

	/** The loading screen: x, y, width, height on the screen, or null (none, or too old). Read once. */
	static int[] take(Context c) {
		File f = file(c);
		if (!f.isFile()) return null;
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			byte[] b = new byte[96];
			int n = in.read(b);
			String[] q = new String(b, 0, Math.max(0, n), StandardCharsets.UTF_8).trim().split(" ");
			if (q.length < 5 || System.currentTimeMillis() - Long.parseLong(q[4]) > FRESH_MS) return null;
			return new int[]{Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2]), Integer.parseInt(q[3])};
		} catch (Exception e) {
			return null;
		} finally {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}
}
