/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * «Формат экрана → С заполнением» on the consoles with their own engine (N64, PS2, Dreamcast,
 * GameCube / Wii): the engine draws the game in its own shape inside its surface, so the surface is
 * made as large as the picture that covers the screen (in the picture's shape, the middle of it
 * on the screen); the top and bottom (or sides) go past the screen's edges. Landscape only, as on
 * the other consoles. Nothing changes for the other formats.
 */
public final class EngineFill {
	private EngineFill() {
	}

	/** Call when the game screen's views exist (onResume is fine: it is done once). */
	public static void attach(Activity a, Platform p) {
		if (GraphicsSettings.formatFor(a, p) != GraphicsSettings.FORMAT_FILL) return;
		float aspect = GraphicsSettings.fillAspect(a, p);
		View root = a.getWindow().getDecorView();
		root.post(() -> {
			SurfaceView v = find(root);
			if (v == null || !(v.getParent() instanceof View)) return;
			if (Boolean.TRUE.equals(v.getTag(R.id.mb_engine_fill))) return;
			v.setTag(R.id.mb_engine_fill, Boolean.TRUE);
			View parent = (View) v.getParent();
			parent.addOnLayoutChangeListener((pv, l, t, r, b, ol, ot, or, ob) -> fit(v, r - l, b - t, aspect));
			fit(v, parent.getWidth(), parent.getHeight(), aspect);
		});
	}

	private static SurfaceView find(View v) {
		if (v instanceof SurfaceView && v.getVisibility() != View.GONE) return (SurfaceView) v;
		if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) {
				SurfaceView s = find(g.getChildAt(i));
				if (s != null) return s;
			}
		}
		return null;
	}

	private static void fit(View v, int w, int h, float aspect) {
		if (w <= 0 || h <= 0 || h > w || aspect <= 0) return; // portrait: its own shape
		int fw = w, fh = Math.round(w / aspect);
		if (fh < h) {
			fh = h;
			fw = Math.round(h * aspect);
		}
		ViewGroup.LayoutParams lp = v.getLayoutParams();
		if (lp == null || lp.width == fw && lp.height == fh) return;
		lp.width = fw;
		lp.height = fh;
		if (lp instanceof FrameLayout.LayoutParams) {
			((FrameLayout.LayoutParams) lp).gravity = Gravity.CENTER;
		} else if (lp instanceof ViewGroup.MarginLayoutParams) {
			ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) lp;
			m.leftMargin = (w - fw) / 2;
			m.topMargin = (h - fh) / 2;
		}
		v.setLayoutParams(lp);
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "engine fill " + fw + "x" + fh + " in " + w + "x" + h);
	}
}
