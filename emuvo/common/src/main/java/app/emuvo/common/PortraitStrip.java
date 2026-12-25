/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

/**
 * Owner 2026-12-16 (prototype EMUVO_GAME_SCREEN_PORTRAIT_D, «Енгіз», «Барлығына енгізсей»): in portrait the game
 * picture starts right below one see-through strip under the camera, where the line («… FPS», battery,
 * temperature) stands on the right; the strip's place is kept when the line is off. The consoles with their own
 * engine (PSP, N64, Dreamcast, PS2, GameCube / Wii, arcade) draw the game in its shape in the middle of their
 * surface, so in portrait the surface is made the picture's shape (the screen's width) and put right below the
 * strip. Landscape: the surface as before (whole screen, or EngineFill's size).
 */
public final class PortraitStrip {
	private PortraitStrip() {
	}

	/** Call when the game screen's views exist (onResume is fine: it is done once). */
	public static void attach(Activity a, Platform p) {
		View root = a.getWindow().getDecorView();
		root.post(() -> attachTo(a, p, root));
	}

	/**
	 * From onCreate, right after the surface view was added: its shape is set within the screen's very first layout, so the
	 * surface is made once, in the right size. (PSP: PPSSPP's render thread started on the whole screen's surface, 320×640,
	 * and kept that buffer when the surface became the picture's 320×181 a moment later: the picture was squeezed to 51 lines.)
	 */
	public static void attachBeforeLayout(Activity a, Platform p) {
		attachTo(a, p, a.getWindow().getDecorView());
	}

	private static void attachTo(Activity a, Platform p, View root) {
		SurfaceView v = find(root);
		if (v == null || !(v.getParent() instanceof View)) return;
		View parent = (View) v.getParent();
		if (Boolean.TRUE.equals(v.getTag(R.id.mb_portrait_strip))) {
			// attached before the first layout: once more now, when the camera's cut-out is surely known
			place(a, p, v, parent, parent.getWidth(), parent.getHeight());
			return;
		}
		v.setTag(R.id.mb_portrait_strip, Boolean.TRUE);
		parent.addOnLayoutChangeListener((pv, l, t, r, b, ol, ot, or, ob) -> place(a, p, v, parent, r - l, b - t));
		place(a, p, v, parent, parent.getWidth(), parent.getHeight());
	}

	/** The picture's shape: PSP its 480×272; the others 16:9 when chosen, else the shape the engine draws (4:3). */
	static float aspect(Activity a, Platform p) {
		if (p == Platform.PSP) return 480f / 272f;
		if (GraphicsSettings.formatFor(a, p) == GraphicsSettings.FORMAT_16_9) return 16f / 9f;
		return GraphicsSettings.fillAspect(a, p);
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

	private static void place(Activity a, Platform p, SurfaceView v, View parent, int w, int h) {
		if (w <= 0 || h <= 0) return;
		ViewGroup.LayoutParams lp = v.getLayoutParams();
		if (lp == null) return;
		if (w >= h) {
			// landscape: back to the size it had (EngineFill's listener sizes it again for «С заполнением»)
			if (Boolean.TRUE.equals(v.getTag(R.id.mb_portrait_strip_set))) {
				v.setTag(R.id.mb_portrait_strip_set, Boolean.FALSE);
				v.setTranslationY(0);
				lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
				lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
				v.setLayoutParams(lp);
				log("portrait strip off (landscape) " + w + "x" + h);
			}
			return;
		}
		int top = PerfOverlay.portraitGameTop(a, parent);
		int ph = Math.min(h - top, Math.round(w / aspect(a, p)));
		if (ph <= 0) return;
		if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ph) {
			lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
			lp.height = ph;
			v.setTag(R.id.mb_portrait_strip_set, Boolean.TRUE);
			v.setLayoutParams(lp);
			log("portrait strip " + p.id + ": surface " + w + "x" + ph + " below " + top + " in " + w + "x" + h);
		}
		// whatever the parent's gravity / rules: the surface's top right below the strip
		v.post(() -> {
			float ty = top - v.getTop();
			if (v.getTranslationY() != ty) {
				v.setTranslationY(ty);
				log("portrait strip " + p.id + ": top " + top + " (view top " + v.getTop() + ")");
			}
		});
	}

	private static void log(String m) {
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", m);
	}
}
