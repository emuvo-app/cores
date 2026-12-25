/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.content.pm.ActivityInfo;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;



/**
 * The parts of the pause menu that every game screen shares (RetroGameActivity and the engine
 * screens of PSP, PS2 Play!/ARMSX2, GameCube/Wii Dolphin), so each system offers the same items:
 * Controls, Orientation, Move buttons, Button size, Hide/Show buttons, Settings, Report a problem
 * (the host's screens, AppScreens).
 */
public final class EngineMenu {
	private static final String TAG = "EngineMenu";

	private EngineMenu() {
	}

	/** Called after a change of the game's settings (to save them). */
	public interface Save {
		void save();
	}

	/** Controls: the gamepad assignments of the game (ControlsActivity). */
	public static void openControls(Activity a, String gameId) {
		Bundle b = new Bundle();
		if (gameId != null) b.putString(AppScreens.EXTRA_GAME_ID, gameId);
		AppScreens.open(a, AppScreens.CONTROLS, b, 0);
	}

	/** Emuvo's settings. */
	public static void openAppSettings(Activity a) {
		AppScreens.open(a, AppScreens.SETTINGS);
	}

	/**
	 * The pause menu's Settings: this game's own settings screen (the one the library's ⋯ → Game
	 * settings opens, the owner's wish); Emuvo's settings when there is no game id or no such screen.
	 * True when the game's screen was opened (its settings are read again when the game comes back).
	 */
	public static boolean openGameSettings(Activity a, String gameId) {
		if (gameId != null) {
			Bundle b = new Bundle();
			b.putString(AppScreens.EXTRA_GAME_ID, gameId);
			b.putBoolean(AppScreens.EXTRA_FROM_GAME, true);
			if (AppScreens.open(a, AppScreens.GAME_SETTINGS, b, 0)) return true;
		}
		openAppSettings(a);
		return false;
	}

	/** Report a problem (e-mail with the details of the game and the phone). */
	public static void report(Activity a, String details) {
		Bundle b = new Bundle();
		b.putString(AppScreens.EXTRA_REPORT_DETAILS, details);
		AppScreens.open(a, AppScreens.REPORT, b, 0);
	}

	/** The game's own orientation, else the general one (UI-36, Orientation). */
	public static void applyOrientation(Activity a, RetroSettings s) {
		if (s == null) return;
		Orientation.applyGame(a, s);
	}

	/** The pause menu's «Ориентация экрана»: three lines, saved as this game's own (UI-36). */
	public static void chooseOrientation(Activity a, RetroSettings s, Save save) {
		Orientation.choose(a, s, null, save::save);
	}

	/** Move buttons: the pad's edit mode (Back or a tap outside the buttons ends it). */
	public static void editButtons(Activity a, GamepadView pad, RetroSettings s, Save save) {
		if (pad == null) return;
		s.padVisible = true;
		pad.setVisibility(android.view.View.VISIBLE);
		pad.setEditMode(true);
		save.save();
	}
	/** The common items, in RetroGameActivity's order, after the system's own ones. */
	public static void addCommonItems(PauseMenu m, Activity a, GamepadView pad, RetroSettings s,
	                                  Save save, Runnable startOver, String reportDetails,
	                                  Runnable onPadVisibility) {
		addCommonItems(m, a, pad, s, save, startOver, reportDetails, onPadVisibility, null);
	}

	/** {@code settings}: the Settings item (null: Emuvo's settings). */
	public static void addCommonItems(PauseMenu m, Activity a, GamepadView pad, RetroSettings s,
	                                  Save save, Runnable startOver, String reportDetails,
	                                  Runnable onPadVisibility, Runnable settings) {
		addCommonItems(m, a, pad, s, save, startOver, reportDetails, onPadVisibility, settings, null, null);
	}

	/** FEATURE-03: «Theme» — the controller's skin, previewed on this screen's own controller. */
	public static void addSkinItem(PauseMenu m, Activity a, GamepadView pad) {
		if (pad == null || pad.platform() == null) return;
		boolean portrait = a.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
		if (BuildConfig.SKINS) m.item(a.getString(R.string.mb_skin_menu), SkinPicker.variantName(a, pad.skinVariant()),
				() -> SkinPicker.show(a, pad.platform(), pad.gameId(), portrait, pad, null));
	}

	/**
	 * {@code platform}, {@code core}: the console and the engine's options (Dolphin "dolphin",
	 * Flycast "flycast", Play! "play") for «Экран» (UI-49); null: the orientation alone.
	 */
	public static void addCommonItems(PauseMenu m, Activity a, GamepadView pad, RetroSettings s,
	                                  Save save, Runnable startOver, String reportDetails,
	                                  Runnable onPadVisibility, Runnable settings, Platform platform, String core) {
		// the same four in the same order on every engine (owner, 2026-11-28); moving / sizing /
		// hiding the buttons: Controls → On-screen buttons (schemes, Edit)
		// always there; greyed (with why) while the game is not running yet (owner, 2026-12-01)
		m.item(a.getString(R.string.mb_start_over), null,
				startOver != null ? null : a.getString(R.string.mb_playeng_not_started), startOver);
		if (platform != null && core != null) {
			// «Экран» (UI-49, in the orientation's place): orientation, format, wide view of this
			// game; the engine takes the format and the wide view at its next start
			m.item(a.getString(R.string.mb_sq_title), null, () -> {
				CoreOptions o = ScreenQuick.engineOptions(a, core);
				ScreenQuick.show(a, ScreenQuick.forGame(a, platform, ScreenFormats.kind(platform, o, false), s, o,
						save::save, null), null, null);
			});
		} else {
			// «Экран» on every engine (owner, 2026-12-01): here the orientation only
			m.item(a.getString(R.string.mb_sq_title), null, () -> chooseOrientation(a, s, save));
		}
		addSkinItem(m, a, pad);
		m.item(a.getString(R.string.mb_pause_settings), null, settings != null ? settings : () -> openAppSettings(a));
		m.item(a.getString(R.string.mb_report_title), null, () -> report(a, reportDetails));
	}
}
