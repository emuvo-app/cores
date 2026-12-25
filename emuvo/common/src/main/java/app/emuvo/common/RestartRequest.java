/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.util.Log;

import java.io.File;

/**
 * A setting that an engine reads only when the game starts was changed in the game's settings
 * (opened from the pause menu): the game screen, back in front, asks whether to start the game
 * again now (owner, 2026-11-28: «ask»). A file per game (files/retro/restart/&lt;id&gt;), so the
 * settings screen (main process) and the game screen (its own process) see the same request.
 */
public final class RestartRequest {
	private static final String TAG = "RestartRequest";

	private RestartRequest() {
	}

	private static File file(Context c, String gameId) {
		return new File(new File(new File(c.getFilesDir(), "retro"), "restart"), gameId);
	}

	/** The game's settings changed something read at the game's start. */
	public static void request(Context c, String gameId) {
		if (c == null || gameId == null || gameId.isEmpty()) return;
		File f = file(c, gameId);
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		try {
			//noinspection ResultOfMethodCallIgnored
			f.createNewFile();
		} catch (Exception e) {
			Log.w(TAG, "request", e);
		}
	}

	/** True once after a request (the request is dropped). */
	public static boolean take(Context c, String gameId) {
		if (c == null || gameId == null || gameId.isEmpty()) return false;
		File f = file(c, gameId);
		return f.isFile() && f.delete();
	}

	/**
	 * Back in the game: when its settings asked for it, «Restart now? Your place is saved.» —
	 * Restart: the game screen is left as usual ({@code leave} keeps the place) and the library
	 * starts the game again; Later: the settings work from the next start.
	 */
	public static void askIfNeeded(Activity a, String gameId, Runnable leave) {
		if (!take(a, gameId)) return;
		if (BuildConfig.DEBUG) Log.d("MBTEST", "restart asked " + gameId);
		app.emuvo.common.ConfirmDialogs.style(new app.emuvo.common.MbAlertP(a, R.style.MbGraphiteDialogFw)
				.setMessage(R.string.mb_coreopts_restart_now)
				.setPositiveButton(R.string.mb_gfx_restart, (d, w) -> GameSwitcher.restart(a, gameId, leave))
				.setNegativeButton(R.string.mb_gfx_later, null)
				.show(), false);
	}
}
