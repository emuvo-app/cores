/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.openhost;

import android.app.Activity;
import android.os.Bundle;

import java.io.File;

import app.emuvo.common.AppScreens;
import app.emuvo.common.Platform;

/** AppScreens.LAUNCH_GAME: a game screen asks for its game to start again (by id). */
public class RelaunchActivity extends Activity {
	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		String id = getIntent().getStringExtra(AppScreens.EXTRA_GAME_ID);
		String rec = id != null ? getSharedPreferences(LauncherActivity.PREFS, MODE_PRIVATE).getString(id, null) : null;
		if (rec != null) {
			String[] f = rec.split("\n", 4);
			Platform p = Platform.byId(f[0]);
			if (p != null && f.length == 4) EngineLaunch.start(this, p, f[1].isEmpty() ? null : f[1], id, f[2], new File(f[3]));
		}
		finish();
	}
}
