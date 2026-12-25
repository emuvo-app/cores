/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * How a game went on this phone, for the library's compatibility badge of heavy systems (PS2,
 * GameCube, Wii, Dreamcast): times started, times closed normally, times the game screen ended
 * without closing (crash, or the system ended it). Kept by game id in
 * files/mb_storage/history/&lt;id&gt;.json; written when a game screen opens and closes
 * ({@link PlayingMarker}) and when the library finds a marker of a screen whose process is gone.
 */
public final class GameHistory {
	private static final String TAG = "GameHistory";

	public static final class Record {
		public int starts, closed, ended;
		/** "running", "closed" or "ended" */
		public String last = "";
	}

	private GameHistory() {
	}

	private static File file(Context c, String id) {
		return new File(new File(new File(c.getFilesDir(), "mb_storage"), "history"),
				id.replaceAll("[^A-Za-z0-9_.-]", "_") + ".json");
	}

	public static Record read(Context c, String id) {
		Record r = new Record();
		File f = file(c, id);
		if (!f.isFile()) return r;
		try (FileInputStream in = new FileInputStream(f)) {
			byte[] b = new byte[(int) Math.min(f.length(), 4096)];
			int n = in.read(b);
			JSONObject o = new JSONObject(new String(b, 0, Math.max(n, 0), StandardCharsets.UTF_8));
			r.starts = o.optInt("starts");
			r.closed = o.optInt("closed");
			r.ended = o.optInt("ended");
			r.last = o.optString("last");
		} catch (Exception e) {
			Log.w(TAG, "read " + id + ": " + e);
		}
		return r;
	}

	static synchronized void note(Context c, String id, String what) {
		Record r = read(c, id);
		switch (what) {
			case "running": r.starts++; break;
			case "closed": r.closed++; break;
			case "ended": r.ended++; break;
			default: return;
		}
		r.last = what;
		File f = file(c, id);
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		try (FileOutputStream out = new FileOutputStream(f)) {
			JSONObject o = new JSONObject();
			o.put("starts", r.starts).put("closed", r.closed).put("ended", r.ended).put("last", r.last);
			out.write(o.toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			Log.w(TAG, "write " + id + ": " + e);
		}
	}

	/**
	 * The library is back: markers of game screens whose process is gone mean those games ended
	 * without closing. Noted once (the marker is removed). Background thread.
	 */
	public static void sweep(Context c) {
		File[] l = PlayingMarker.dir(c).listFiles();
		if (l == null) return;
		for (File m : l) {
			int pid = -1;
			try (FileInputStream in = new FileInputStream(m)) {
				byte[] b = new byte[16];
				int n = in.read(b);
				pid = Integer.parseInt(new String(b, 0, Math.max(n, 0), StandardCharsets.US_ASCII).trim());
			} catch (Exception ignored) {
			}
			if (pid > 0 && new File("/proc/" + pid).exists()) continue;
			if (m.delete()) {
				note(c, m.getName(), "ended");
				RecentActions.add(c, "game ended without closing " + m.getName());
				if (BuildConfig.DEBUG) Log.d("MBTEST", "history: game ended without closing " + m.getName());
			}
		}
	}
}
