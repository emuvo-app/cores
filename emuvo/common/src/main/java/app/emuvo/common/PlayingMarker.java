/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * A game screen (any process) has the game open: the host does not free the game's working copy
 * meanwhile (a core may open the file again at any time, e.g. disc changes). The marker is a file
 * named after the game id with the screen's pid in it (files/mb_storage/playing/&lt;id&gt;).
 */
public final class PlayingMarker {
	private static final String TAG = "PlayingMarker";

	private PlayingMarker() {
	}

	public static File dir(Context c) {
		return new File(new File(c.getFilesDir(), "mb_storage"), "playing");
	}

	public static File file(Context c, String id) {
		return new File(dir(c), id.replaceAll("[^A-Za-z0-9_.-]", "_"));
	}

	public static void set(Context c, String id, boolean playing) {
		if (id == null) return;
		File f = file(c, id);
		// FEATURE-22: the play time of this game counts in this process while its screen is in front
		if (playing) PlayClock.start(c, PlayClock.consoleKey(id));
		else PlayClock.stop(PlayClock.consoleKey(id));
		if (playing != f.exists()) {
			RecentActions.add(c, (playing ? "game open " : "game closed ") + id);
			GameHistory.note(c, id, playing ? "running" : "closed");
		}
		if (playing) {
			// a plain write, no fsync (only the file's time counts; a marker lost in a power cut
			// just means "not playing")
			File parent = f.getParentFile();
			//noinspection ResultOfMethodCallIgnored
			if (parent != null) parent.mkdirs();
			try (FileOutputStream out = new FileOutputStream(f)) {
				out.write(String.valueOf(Process.myPid()).getBytes());
			} catch (IOException e) {
				Log.w(TAG, "playing marker", e);
			}
		} else {
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}
}
