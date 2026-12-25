/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.view.View;

/**
 * MANUAL QA 03 §4 (MANUAL QA 02 §9 done again, safely): a dialog window of an Emuvo screen whose background
 * is one of Emuvo's dialog backgrounds (graphite mb_g_dialog, blue-grey mb_ui_dialog: the dialog themes'
 * windowBackground) takes AppBackground.panel's middle tone of the «Цвет фона» chosen now — the same shape,
 * corners, outline, margins, text and buttons. «Графит» keeps the old colours; windows with a background of their
 * own (the pause menu, pop-ups, the game's picture) are not touched.
 * <p>
 * No system service is replaced (02 §9 wrapped the WindowManager: every Dialog crashed, Window.setWindowManager
 * casts it to WindowManagerImpl). The dialog windows are reached where SystemBars already reaches them (the
 * screen loses the focus to a dialog: its bars are hidden), and {@link #tone} only changes the colour of the
 * window's own background drawable.
 */
public final class DialogTone {
	private static final int GRAPHITE = 0xFF1B1F28, BLUE_GREY = 0xFF2A3350;

	private DialogTone() {
	}

	/** The dialog window's background in the tone now, if it is one of Emuvo's dialog backgrounds. */
	static void tone(Context c, View decor) {
		try {
			if (decor == null) return;
			if (AppBackground.variant(c) == -3) return; // «Графит»: as it was
			Drawable bg = decor.getBackground();
			if (!(bg instanceof InsetDrawable)) return;
			Drawable in = ((InsetDrawable) bg).getDrawable();
			if (!(in instanceof GradientDrawable)) return;
			GradientDrawable g = (GradientDrawable) in;
			int col;
			if (Build.VERSION.SDK_INT >= 24) {
				android.content.res.ColorStateList cs = g.getColor();
				if (cs == null) return;
				col = cs.getDefaultColor();
				if (col != GRAPHITE && col != BLUE_GREY) return;
			} else {
				// TC09 §6, Android 6 (no GradientDrawable.getColor): Emuvo's own dialog backgrounds known by their
				// drawable resource — a drawable loaded from a resource shares its ConstantState with every other
				// one loaded from it, so a system or another app's dialog is never matched
				col = ownBackground(c, bg);
				if (col == 0) return;
			}
			g.mutate();
			g.setColor(AppBackground.panel(c)[1]);
			bg.invalidateSelf();
			decor.invalidate();
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "dialog tone " + Integer.toHexString(col) + " -> "
					+ Integer.toHexString(AppBackground.panel(c)[1]));
		} catch (Throwable ignored) {
			// a look only: never in the way of the dialog
		}
	}

	/** Android 6: the colour of Emuvo's dialog background {@code bg} is (0: not one of Emuvo's backgrounds). */
	private static int ownBackground(Context c, Drawable bg) {
		Drawable.ConstantState s = bg.getConstantState();
		if (s == null) return 0;
		if (sameState(c, s, R.drawable.mb_ui_dialog_bg)) return BLUE_GREY;
		if (sameState(c, s, R.drawable.mb_g_dialog_bg)) return GRAPHITE;
		return 0;
	}

	@SuppressWarnings("deprecation")
	private static boolean sameState(Context c, Drawable.ConstantState s, int res) {
		Drawable d = c.getResources().getDrawable(res);
		return d != null && d.getConstantState() == s;
	}
}
