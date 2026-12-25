/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;

import java.io.File;

/**
 * Files the PSP game screen (PPSSPP's process) leaves for the host: the PSP game id of a library
 * game (psp_ids/&lt;id&gt;.txt) and the engine's last report (psp_engine_report.txt).
 */
public final class PspFiles {
	private static final String TAG = "PspFiles";
	public static final String REPORT = "psp_engine_report.txt";

	private PspFiles() {
	}

	public static File idFile(Context c, String libraryId) {
		return new File(c.getFilesDir(), "psp_ids/" + libraryId.replaceAll("[^A-Za-z0-9_.-]", "_") + ".txt");
	}

	/** The PSP game id (e.g. ULUS10041) of a library game, as the engine reported it. */
	public static void rememberGameId(Context c, String libraryId, String pspGameId) {
		if (libraryId == null || pspGameId == null || !pspGameId.matches("[A-Za-z0-9_]{4,32}")) return;
		File f = idFile(c, libraryId);
		if (pspGameId.equals(EngineSession.read(f))) return;
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		EngineSession.write(f, pspGameId);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "psp game id " + libraryId + " = " + pspGameId);
	}

	public static File reportFile(Context c) {
		return new File(c.getFilesDir(), REPORT);
	}

	/**
	 * Stores what the engine reported ("key=value" lines) with the time. Any process, any thread
	 * (written to a temporary file, then renamed).
	 */
	public static void saveEngineReport(Context c, String info) {
		if (info == null) return;
		String text = info + (info.endsWith("\n") ? "" : "\n") + "time=" + System.currentTimeMillis() + "\n";
		EngineSession.write(reportFile(c), text);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "psp diagnostics saved: " + info.replace('\n', ' ').trim());
	}
}
