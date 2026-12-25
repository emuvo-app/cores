/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.openhost;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import app.emuvo.common.CoreLocator;
import app.emuvo.common.EngineDirs;
import app.emuvo.common.EngineSession;
import app.emuvo.common.GameExtras;
import app.emuvo.common.Platform;

/**
 * Opens a game in its engine's screen with the same Intent Emuvo uses (app.emuvo.common
 * GameExtras; the screens are named by class, they are in the game modules).
 */
final class EngineLaunch {
	private static final String TAG = "OpenHost";
	static final String ENGINE_ARMSX2 = "armsx2";

	private EngineLaunch() {
	}

	/** Starts on a background thread (the previous screen of the engine may still be closing). */
	static void start(Activity a, Platform p, String engine, String id, String title, File file) {
		Context c = a.getApplicationContext();
		new Thread(() -> {
			Intent i;
			try {
				i = intent(c, p, engine, id, title, file);
			} catch (RuntimeException e) {
				Log.w(TAG, "launch", e);
				i = null;
			}
			Intent intent = i;
			a.runOnUiThread(() -> {
				if (intent == null) {
					Toast.makeText(a, "No engine for " + p.title + " in this build", Toast.LENGTH_LONG).show();
					return;
				}
				try {
					a.startActivity(intent);
					Log.d("MBTEST", "open host launch " + p.id + (engine != null ? "/" + engine : "") + " " + title);
				} catch (RuntimeException e) {
					Log.w(TAG, "start", e);
					Toast.makeText(a, String.valueOf(e.getMessage()), Toast.LENGTH_LONG).show();
				}
			});
		}, "open-host-launch").start();
	}

	static Intent intent(Context c, Platform p, String engine, String id, String title, File file) {
		Intent i = new Intent().putExtra(GameExtras.GAME_ID, id).putExtra(GameExtras.TITLE, title)
				.putExtra(GameExtras.GAME_PATH, file.getAbsolutePath());
		switch (p) {
			case PSP: {
				EngineSession.PSP.waitForPrevious(c, 4000);
				File memstick = EngineDirs.pspMemstick(c);
				// stock PPSSPP reads its memory stick folder from files/memstick_dir.txt
				write(new File(c.getFilesDir(), "memstick_dir.txt"), memstick.getAbsolutePath());
				return i.setAction(Intent.ACTION_VIEW).setData(Uri.fromFile(file))
						.setClassName(c, "org.ppsspp.ppsspp.MbPspActivity")
						.putExtra(GameExtras.MEMSTICK, memstick.getAbsolutePath());
			}
			case DREAMCAST:
				EngineSession.FLYCAST.waitForPrevious(c, 4000);
				return i.setClassName(c, "com.flycast.emulator.MbFlycastActivity")
						.putExtra(GameExtras.HOME_DIR, EngineDirs.flycastHome(c).getAbsolutePath());
			case GAMECUBE:
			case WII: {
				EngineSession.DOLPHIN.waitForPrevious(c, 4000);
				File user = new File(ext(c), "dolphin-user");
				//noinspection ResultOfMethodCallIgnored
				user.mkdirs();
				return i.setAction(Intent.ACTION_VIEW).setClassName(c, "org.dolphinemu.dolphinemu.MbDolphinActivity")
						.putExtra(GameExtras.USER_DIR, user.getAbsolutePath())
						.putExtra(GameExtras.CACHE_DIR, new File(c.getNoBackupFilesDir(), "dolphin-cache").getAbsolutePath())
						.putExtra(GameExtras.PLATFORM, p == Platform.WII ? "wii" : "gc");
			}
			case PS2:
				if (ENGINE_ARMSX2.equals(engine)) {
					EngineSession.ARMSX2.waitForPrevious(c, 4000);
					return i.setClassName(c, "app.emuvo.armsx2.MbArmsx2Activity")
							.putExtra(GameExtras.DATA_DIR, EngineDirs.armsx2Data(c).getAbsolutePath())
							.putExtra(GameExtras.BIOS_DIR, EngineDirs.armsx2Bios(c).getAbsolutePath());
				}
				// R03 (F-016): Play!'s screen ends its process after the game (like N64's)
				EngineSession.PLAY.waitForPrevious(c, 4000);
				return i.setClassName(c, "com.virtualapplications.play.MbPlayActivity")
						.putExtra(GameExtras.DATA_DIR, EngineDirs.playData(c).getAbsolutePath());
			case N64:
				EngineSession.N64.waitForPrevious(c, 4000);
				// the core's own defaults (GLideN64 with the HLE RSP) unless options are given
				return i.setClassName(c, "app.emuvo.n64.MbN64Activity");
			case ARCADE:
				// compact MAME in ":arcade" (GPL-2.0 as a whole, never in ":retro")
				EngineSession.ARCADE.waitForPrevious(c, 4000);
				return i.setClassName(c, "app.emuvo.arcade.MbArcadeActivity");
			default: {
				// the libretro screen (game_retro, ":retro") with the platform's core
				String core = CoreLocator.find(c, p);
				if (core == null) return null;
				return i.setClassName(c, "app.emuvo.retro.RetroGameActivity")
						.putExtra(GameExtras.PLATFORM, p.id)
						.putExtra("mb_core_path", core);
			}
		}
	}

	private static File ext(Context c) {
		File e = c.getExternalFilesDir(null);
		return e != null ? e : c.getFilesDir();
	}

	private static void write(File f, String s) {
		try (FileOutputStream out = new FileOutputStream(f)) {
			out.write(s.getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			Log.w(TAG, "write " + f, e);
		}
	}
}
