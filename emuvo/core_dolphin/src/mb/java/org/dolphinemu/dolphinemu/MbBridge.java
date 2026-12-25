/*
 * Emuvo: glue between Emuvo and Dolphin's Android engine (libdolphinmain.so and Dolphin's
 * own Kotlin code, release 2609) inside the GameCube/Wii module. Dolphin's code reads the fields
 * below through tools/cores/dolphin/dolphin-mb.patch (DirectoryInitialization, DolphinApplication,
 * the preference users). See docs/dolphin-engine.md.
 *
 * Copyright (c) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.dolphinemu.dolphinemu;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.io.File;

@Keep
public final class MbBridge {
	private static final String TAG = "MbBridge";
	/** Dolphin's own preferences (theme, Sys version, on-screen button layout). */
	private static final String PREFS = "dolphin_engine";

	/**
	 * Dolphin's user directory (Config, GC memory cards, Wii NAND, StateSaves, ...), set before
	 * Dolphin's directory initialisation; null = Dolphin's own choice (the app's external files dir).
	 */
	@Nullable
	public static volatile String userDirectory;
	/** Dolphin's cache directory (shader caches, game list cache); null = the app's external cache. */
	@Nullable
	public static volatile String cacheDirectory;

	private static volatile boolean embedded;

	private MbBridge() {
	}

	/**
	 * Starts Dolphin inside Emuvo's process ":dolphin" (what DolphinApplication.onCreate does in
	 * Dolphin's own app): user and cache directories, the native library, directory initialisation
	 * (Sys extracted from the module's assets, NativeLibrary.Initialize) on Dolphin's thread.
	 * Call on the main thread before super.onCreate() of the game screen. Only the first call in a
	 * process does anything; the directories cannot change afterwards.
	 */
	public static synchronized void attach(Activity activity, String userDir, @Nullable String cacheDir) {
		if (embedded) return;
		File u = new File(userDir);
		if (!u.isDirectory() && !u.mkdirs()) Log.e(TAG, "cannot create " + u);
		userDirectory = u.getAbsolutePath();
		if (cacheDir != null) {
			File c = new File(cacheDir);
			if (!c.isDirectory() && !c.mkdirs()) Log.e(TAG, "cannot create " + c);
			cacheDirectory = c.getAbsolutePath();
		}
		embedded = true;
		DolphinApplication.mbAttach(activity.getApplication());
	}

	/** True once {@link #attach} ran in this process. */
	/** The GameCube / Wii settings for the game being started ("File|Section|Key", value pairs). */
	public static volatile String[] pendingSettings;

	/**
	 * Sets the settings chosen in Emuvo (Settings → GameCube / Wii, and the game's own) in
	 * Dolphin's base layer, just before the game boots (EmulationFragment). A game's own Dolphin
	 * fixes (its game INI) are on a higher layer and still win.
	 */
	public static void applySettings() {
		String[] kv = pendingSettings;
		if (kv == null) return;
		int n = 0;
		for (int i = 0; i + 1 < kv.length; i += 2) {
			String[] k = kv[i] != null ? kv[i].split("\\|") : new String[0];
			String v = kv[i + 1];
			if (k.length != 3 || v == null) continue;
			try {
				int layer = org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.LAYER_BASE;
				if (v.equals("true") || v.equals("false")) {
					org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.setBoolean(layer, k[0], k[1], k[2], v.equals("true"));
				} else if (v.matches("-?\\d+")) {
					org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.setInt(layer, k[0], k[1], k[2], Integer.parseInt(v));
				} else if (v.matches("-?\\d*\\.\\d+")) {
					org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.setFloat(layer, k[0], k[1], k[2], Float.parseFloat(v));
				} else {
					org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.setString(layer, k[0], k[1], k[2], v);
				}
				n++;
				// NIGHT 07 / MASTER-03 (debug builds): what Dolphin's config now holds for the key — its active
				// layer (base + the game's own INI on top) — and whether Dolphin knows the key as one of its settings
				if (app.emuvo.common.BuildConfig.DEBUG) {
					String active = org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.getString(
							org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.LAYER_ACTIVE, k[0], k[1], k[2], "<none>");
					boolean known = org.dolphinemu.dolphinemu.features.settings.model.NativeConfig.isSettingSaveable(k[0], k[1], k[2]);
					Log.d("MBTEST", "dolphin setting " + kv[i] + " sent=" + v + " active=" + active + " saveable=" + known);
				}
			} catch (RuntimeException e) {
				Log.w(TAG, "setting " + kv[i], e);
			}
		}
		if (app.emuvo.common.BuildConfig.DEBUG) Log.d("MBTEST", "dolphin engine settings " + n);
	}

	public static boolean isEmbedded() {
		return embedded;
	}

	/**
	 * The preferences Dolphin's code uses instead of the app's default ones: Emuvo's own
	 * default preferences are written by the main process, which would overwrite Dolphin's keys
	 * (and Dolphin's writes would overwrite Emuvo's settings).
	 */
	public static SharedPreferences prefs(Context context) {
		return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	/** Dolphin's 0-based save state slot has a state for the running game. */
	public static boolean hasState(int slot) {
		try {
			return NativeLibrary.GetUnixTimeOfStateSlot(slot) > 0;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Disc id of the running game (e.g. "GALE01"), "" when none. */
	public static String gameId() {
		try {
			return NativeLibrary.IsGameMetadataValid() ? NativeLibrary.GetCurrentGameID() : "";
		} catch (Throwable t) {
			return "";
		}
	}

	/** The running game is a Wii game (false when unknown). */
	public static boolean isWii() {
		try {
			return NativeLibrary.IsGameMetadataValid() && NativeLibrary.IsEmulatingWii();
		} catch (Throwable t) {
			return false;
		}
	}

	// ------------------------------------------------------------------ Dolphin's messages

	/** The game screen while it runs (messages and alerts go there, in Emuvo's look). */
	@Nullable
	private static volatile java.lang.ref.WeakReference<Activity> screen;
	private static volatile boolean alertResult;
	private static volatile boolean alertHandled;

	public static void setScreen(@Nullable Activity a) {
		screen = a == null ? null : new java.lang.ref.WeakReference<>(a);
	}

	@Nullable
	private static Activity screen() {
		java.lang.ref.WeakReference<Activity> r = screen;
		Activity a = r == null ? null : r.get();
		return a == null || a.isFinishing() ? null : a;
	}

	/**
	 * Dolphin's toast (NativeLibrary.displayToastMsg, patched in by tools/cores/place-cores.sh):
	 * shown as Emuvo's notice while the game screen is open. False = Dolphin shows its own.
	 */
	public static boolean showNotice(String text) {
		Activity a = screen();
		if (a == null) return false;
		app.emuvo.common.MbNotice.show(a, text);
		return true;
	}

	/**
	 * Dolphin's alert (NativeLibrary.displayAlertMsg, patched in): Emuvo's dialog on the game
	 * screen. Dolphin's emulation thread waits on its semaphore until the answer is in
	 * {@link #alertResult()}. Called on the main thread. False = Dolphin shows its own.
	 */
	public static boolean showAlert(String caption, String text, boolean yesNo) {
		Activity a = screen();
		alertHandled = false;
		if (a == null) return false;
		alertHandled = true;
		alertResult = false;
		// (owner, 2026-12-15 «Енгіз», EMUVO_DOLPHIN_GFX_ERROR.html) «GFX FIFO: Unknown Opcode … Turn off "Dual Core"»: Emuvo's
		// window that turns «Dual Core» off for this game and starts it again
		if (text != null && text.contains("GFX FIFO") && a instanceof MbDolphinActivity) {
			((MbDolphinActivity) a).gfxError(firstLine(text), () -> {
				alertResult = true;
				NativeLibrary.NotifyAlertMessageLock();
			});
			return true;
		}
		// Dolphin's own wording (with the file's path) → Emuvo's, for the messages a player meets
		String own = ownText(a, text);
		if (own != null) {
			caption = a.getString(R.string.mb_dolphin_alert_title);
			text = own;
		}
		app.emuvo.common.MbNotice.alert(a, caption, text, yesNo, yes -> {
			alertResult = yes;
			NativeLibrary.NotifyAlertMessageLock();
		});
		return true;
	}

	private static String firstLine(String t) {
		int n = t.indexOf('\n');
		return (n > 0 ? t.substring(0, n) : t).trim();
	}

	private static String ownText(Activity a, String text) {
		if (text == null) return null;
		String t = text.toLowerCase(java.util.Locale.ROOT);
		if (t.contains("invalid gcm/iso") || t.contains("not a gc/wii") || t.contains("failed to load the disc")
				|| t.contains("could not recognize") || t.contains("unable to open")) {
			return a.getString(R.string.mb_dolphin_bad_disc);
		}
		return null;
	}

	/** The last alert was Emuvo's (its answer is {@link #alertResult()}). */
	public static boolean alertHandled() {
		return alertHandled;
	}

	public static boolean alertResult() {
		return alertResult;
	}
}
