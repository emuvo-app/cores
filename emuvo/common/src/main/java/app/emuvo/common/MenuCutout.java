/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.Build;
import android.view.View;

/**
 * (night 2026-12-24, UIX-001) The game screen's ⋮ button stands at the top in the middle; the window reaches under
 * the camera cut-out (SystemBars.fullUnderCutout), so in portrait on a phone with the camera in the middle the three
 * dots stood behind the camera (the owner said so about the Java screen: «үш точка камераның дәл артында тұр»; the
 * consoles' screens place it the same way). Where the cut-out covers the button, the button is moved sideways, beside
 * the camera, away from the «… FPS» line at the other end of the strip; where there is no room beside it, down, under
 * the camera. A cut-out that does not reach the button (a corner camera, landscape) changes nothing.
 */
final class MenuCutout {
	private MenuCutout() {
	}

	/**
	 * How far to move a button to get it out from under the cut-outs.
	 *
	 * @param l, t, r, b the button as drawn, in the window
	 * @param cuts       the cut-outs' rectangles {left, top, right, bottom}, in the window
	 * @param width      the window's width
	 * @param margin     the space kept between the button and a cut-out or the window's edge
	 * @param towardLeft the side to try first (the «… FPS» line stands at the other one)
	 * @return {dx, dy}; {0, 0} when no cut-out touches the button
	 */
	static float[] shift(float l, float t, float r, float b, int[][] cuts, int width, float margin, boolean towardLeft) {
		float[] none = {0f, 0f};
		if (cuts == null || r <= l || b <= t) return none;
		int[] hit = null;
		for (int[] c : cuts) {
			if (c == null || c.length < 4 || c[2] <= c[0] || c[3] <= c[1]) continue;
			// only a cut-out at the top edge, over the button: the button's place is the top of the screen
			if (c[0] < r && c[2] > l && c[1] < b && c[3] > t && c[1] <= t) {
				if (hit == null) hit = new int[]{c[0], c[1], c[2], c[3]};
				else {
					hit[0] = Math.min(hit[0], c[0]);
					hit[2] = Math.max(hit[2], c[2]);
					hit[3] = Math.max(hit[3], c[3]);
				}
			}
		}
		if (hit == null) return none;
		float w = r - l;
		float left = hit[0] - margin - w;   // the button's left edge when it stands left of the camera
		float right = hit[2] + margin;      // … and right of it
		boolean leftFits = left >= margin, rightFits = right + w <= width - margin;
		if (towardLeft && leftFits) return new float[]{left - l, 0f};
		if (!towardLeft && rightFits) return new float[]{right - l, 0f};
		// no room beside the camera on that side (a wide notch): under it
		return new float[]{0f, Math.max(0f, hit[3] + margin - t)};
	}

	/** {dx, dy} for the ⋮ button {@code v} as laid out (its translation must be 0 when asked). */
	static float[] shiftFor(View v) {
		float[] none = {0f, 0f};
		if (v == null || Build.VERSION.SDK_INT < 28 || v.getWidth() == 0) return none;
		try {
			android.view.WindowInsets in = v.getRootWindowInsets();
			android.view.DisplayCutout c = in != null ? in.getDisplayCutout() : null;
			if (c == null) return none;
			java.util.List<android.graphics.Rect> rects = c.getBoundingRects();
			if (rects == null || rects.isEmpty()) return none;
			int[][] cuts = new int[rects.size()][];
			for (int i = 0; i < cuts.length; i++) {
				android.graphics.Rect q = rects.get(i);
				cuts[i] = new int[]{q.left, q.top, q.right, q.bottom};
			}
			int[] at = new int[2];
			v.getLocationInWindow(at); // the drawn (scaled) top-left corner
			float w = v.getWidth() * v.getScaleX(), h = v.getHeight() * v.getScaleY();
			View root = v.getRootView();
			int width = root != null ? root.getWidth() : 0;
			if (width <= 0) return none;
			float margin = 6 * v.getResources().getDisplayMetrics().density;
			// the «… FPS» line stands at the end of the strip (PerfOverlay: TOP | END): the button goes to the start
			boolean towardLeft = v.getLayoutDirection() != View.LAYOUT_DIRECTION_RTL;
			float[] s = shift(at[0], at[1], at[0] + w, at[1] + h, cuts, width, margin, towardLeft);
			if (BuildConfig.DEBUG && (s[0] != 0 || s[1] != 0)) {
				android.util.Log.d("MBTEST", "menu button moved clear of the cut-out: dx " + Math.round(s[0]) + " dy " + Math.round(s[1])
						+ " (button " + at[0] + "," + at[1] + " " + Math.round(w) + "x" + Math.round(h) + ")");
			}
			return s;
		} catch (RuntimeException e) {
			return none; // the button stays where the layout put it
		}
	}
}
