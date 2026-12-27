/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/**
 * Emuvo's interface motion (the owner: a console-dashboard feel, everything moves smoothly).
 * One switch for all of it: Settings → Appearance → "Animations" ({@link #PREF}); Android's own
 * "remove animations" setting turns it off too. With motion off every change is immediate, as
 * before this class existed.
 */
public final class Motion {
	public static final String PREF = "mb_ui_motion";

	/** Fast start, long soft landing: things arriving on screen. */
	public static final Interpolator OUT = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
	/** Soft start and landing: things changing place or size. */
	public static final Interpolator IN_OUT = new PathInterpolator(0.45f, 0f, 0.2f, 1f);

	public static final int FAST = 160, NORMAL = 240, SLOW = 420;

	private Motion() {
	}

	public static boolean on(Context c) {
		if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return false;
		// asked by every cover and touch: the settings' file is looked at again (Prefs: another process may have changed it)
		// at most every 0.4 s (2026-12-25)
		long now = android.os.SystemClock.uptimeMillis();
		if (askedAt == 0 || now - askedAt > 400) {
			answer = Prefs.of(c).getBoolean(PREF, true);
			askedAt = now;
		}
		return answer;
	}

	private static volatile long askedAt;
	private static volatile boolean answer = true;

	/**
	 * {@code ms} with motion on, else 0: the end state is applied at once and the animation's end
	 * actions still run (AN-01…03: fades that ignored the "Animations" switch).
	 */
	public static int ms(Context c, int ms) {
		return on(c) ? ms : 0;
	}

	/** Comes in: fades in while moving from (dx, dy) to its place. */
	public static void enter(View v, float dx, float dy, int duration, long delay) {
		if (v == null) return;
		v.animate().cancel();
		if (!on(v.getContext())) {
			v.setAlpha(1f);
			v.setTranslationX(0f);
			v.setTranslationY(0f);
			return;
		}
		v.setAlpha(0f);
		v.setTranslationX(dx);
		v.setTranslationY(dy);
		v.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(duration).setStartDelay(delay)
				.setInterpolator(OUT).start();
	}

	/**
	 * Touch and gamepad feedback of a button: a little smaller while pressed, a little larger
	 * while it has the focus. The view's own click handling is untouched.
	 */
	public static void feedback(View v, float focusedScale) {
		if (v == null) return;
		v.setOnTouchListener((x, e) -> {
			if (!on(x.getContext())) return false;
			int a = e.getActionMasked();
			if (a == MotionEvent.ACTION_DOWN) scale(x, 0.93f, 90);
			else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) scale(x, x.isFocused() ? focusedScale : 1f, FAST);
			return false;
		});
		View.OnFocusChangeListener before = v.getOnFocusChangeListener();
		v.setOnFocusChangeListener((x, has) -> {
			if (before != null) before.onFocusChange(x, has);
			if (on(x.getContext())) scale(x, has ? focusedScale : 1f, FAST);
			else {
				x.setScaleX(1f);
				x.setScaleY(1f);
			}
		});
	}

	/**
	 * Pops up in place: fades in while growing a little (the view's own place and translation stay;
	 * menus, panels, cells). Off: shown at once.
	 */
	public static void pop(View v, float from, int duration, long delay) {
		if (v == null) return;
		v.animate().cancel();
		if (!on(v.getContext())) {
			v.setAlpha(1f);
			v.setScaleX(1f);
			v.setScaleY(1f);
			return;
		}
		v.setAlpha(0f);
		v.setScaleX(from);
		v.setScaleY(from);
		v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration).setStartDelay(delay)
				.setInterpolator(OUT).start();
	}

	/** The children of a list come in one after another (a little from below), at most {@code max}. */
	public static void stagger(android.view.ViewGroup g, int from, int max) {
		if (g == null || !on(g.getContext())) return;
		float dy = dp(g, 10);
		int n = 0;
		for (int i = from; i < g.getChildCount() && n < max; i++, n++) {
			enter(g.getChildAt(i), 0, dy, NORMAL, 25L * n);
		}
	}

	/** A text changed in place (a name, a value): the new one fades in. */
	public static void swap(View v) {
		if (v == null || !on(v.getContext())) return;
		v.animate().cancel();
		v.setAlpha(0.15f);
		v.animate().alpha(1f).setDuration(FAST).setInterpolator(OUT).start();
	}

	/**
	 * A quick save / load seen on the game screen: a soft white flash (saved, like a photo) or a
	 * short fade from dark (loaded: the game is back at that moment). Over the whole window.
	 */
	public static void flash(android.app.Activity a, boolean saved) {
		if (a == null || !on(a)) return;
		android.view.Window w = a.getWindow();
		if (w == null || !(w.getDecorView() instanceof android.view.ViewGroup)) return;
		android.view.ViewGroup decor = (android.view.ViewGroup) w.getDecorView();
		View f = new View(a);
		f.setBackgroundColor(saved ? 0xFFFFFFFF : 0xFF000000);
		f.setAlpha(saved ? 0.42f : 0.75f);
		f.setClickable(false);
		f.setFocusable(false);
		decor.addView(f, new android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
				android.view.ViewGroup.LayoutParams.MATCH_PARENT));
		f.animate().alpha(0f).setDuration(saved ? 420 : 380).setInterpolator(OUT)
				.withEndAction(() -> decor.removeView(f)).start();
	}

	public static void scale(View v, float to, int duration) {
		v.animate().scaleX(to).scaleY(to).setDuration(duration).setInterpolator(OUT).start();
	}

	public static int dp(View v, float dp) {
		return Math.round(dp * v.getResources().getDisplayMetrics().density);
	}
}
