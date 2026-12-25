/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.util.Log;
import android.widget.CheckBox;
import android.widget.LinearLayout;

/**
 * Save into a used slot / load a slot: asks first ("Overwrite slot 2?" / "Load slot 2? What was
 * played since is lost"), with "Don't ask again". Settings → Games turns the question on again
 * ({@link #PREF}). Saving into an empty slot and loading an empty one never ask.
 */
public final class StateConfirm {
	/** true = save and load at once, without the question */
	public static final String PREF = "mb_state_no_confirm";

	private StateConfirm() {
	}

	public static void run(Activity a, boolean save, boolean used, int slotNumber, Runnable go) {
		if (!used || Prefs.of(a).getBoolean(PREF, false)) {
			go.run();
			return;
		}
		if (BuildConfig.DEBUG) Log.d("MBTEST", "state confirm " + (save ? "save" : "load") + " slot " + slotNumber);
		float dp = a.getResources().getDisplayMetrics().density;
		LinearLayout box = new LinearLayout(a);
		int pad = (int) (20 * dp);
		box.setPadding(pad, (int) (4 * dp), pad, 0);
		CheckBox never = new CheckBox(a);
		never.setText(R.string.mb_state_confirm_never);
		// UI-72: graphite — light grey text and box (no blue)
		never.setTextColor(a.getColor(R.color.mb_g_text));
		never.setButtonTintList(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
				new int[]{0xFFE1E5ED, 0xFFA0A9B9}));
		box.addView(never);
		AlertDialog d = new app.emuvo.common.MbAlertP(a, R.style.MbGraphiteDialogFw)
				.setTitle(a.getString(save ? R.string.mb_state_confirm_save : R.string.mb_state_confirm_load, slotNumber))
				.setMessage(save ? R.string.mb_state_confirm_save_note : R.string.mb_state_confirm_load_note)
				.setView(box)
				.setPositiveButton(save ? R.string.mb_state_confirm_save_yes : R.string.mb_state_confirm_load_yes, (dlg, w) -> {
					if (never.isChecked()) {
						Prefs.of(a).edit().putBoolean(PREF, true).apply();
						MbNotice.show(a, R.string.mb_state_confirm_never_note);
					}
					go.run();
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		if (d.getWindow() != null) {
			// the pause menu's graphite panel, the game behind dimmed as there (UI-68…UI-72)
			d.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(PauseMenu.panel(a), (int) (16 * dp)));
			d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
			d.getWindow().setDimAmount(0.45f);
		}
		d.show();
	}
}
