/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package org.ppsspp.ppsspp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import app.emuvo.common.RetroSettings;

/**
 * The PSP analog stick of Emuvo's on-screen pad, drawn like GamepadView's stick and placed
 * above its d-pad (it moves with the d-pad group and follows the pad's size and opacity).
 * The view only covers the stick, so other fingers keep reaching the buttons of GamepadView.
 */
final class MbStickView extends View {
	interface Listener {
		/** Position in [-1, 1], y down = positive. */
		void onStick(float x, float y);
	}

	// GamepadView.GROUP_DPAD (package-private there)
	private static final int GROUP_DPAD = 0;

	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
	private Listener listener;
	private int alpha = 150;
	private float radius;
	private float knobX, knobY;
	private int pointer = -1;

	MbStickView(Context context) {
		super(context);
		stroke.setStyle(Paint.Style.STROKE);
		stroke.setStrokeWidth(3);
		setHapticFeedbackEnabled(true);
		if (app.emuvo.common.TvMode.noTouch(context)) super.setVisibility(GONE); // a television: no on-screen stick
	}

	/** (owner's TV 2026-12-17 02:35, photo: the PSP stick still on screen) never shown on a television */
	@Override
	public void setVisibility(int visibility) {
		if (visibility == VISIBLE && app.emuvo.common.TvMode.noTouch(getContext())) visibility = GONE;
		super.setVisibility(visibility);
	}

	void setListener(Listener l) {
		listener = l;
	}

	/**
	 * Places the stick for a pad area of w×h, with GamepadView's own measures (see its
	 * computeLayout): unit = 7.5 % of the short side × size, d-pad anchored bottom left.
	 */
	void place(int w, int h, RetroSettings s) {
		if (w <= 0 || h <= 0 || s == null) return;
		// MANUAL-14: the stick belongs to the d-pad element ("left") of the editor — its own size
		// and opacity there apply to the stick too (GamepadView.styleScale / styleAlpha)
		// (MANUAL QA 02 §8) its own size / opacity ("xs"); a layout of the first fix: the d-pad's
		float[] st = s.style != null ? s.style.get(s.style.containsKey("xs") ? "xs" : "left") : null;
		float own = st != null && st.length >= 2 && st[1] > 0 ? st[1] : 1f;
		alpha = st != null && st.length >= 1 && st[0] >= 0 ? Math.max(26, Math.round(st[0] * 255)) : s.padAlpha;
		float unit = Math.min(w, h) * 0.075f * s.padScale;
		boolean landscape = w > h;
		float margin = unit * 0.6f;
		float dpadRadius = unit * 2.4f;
		float dpadX = margin + dpadRadius;
		float dpadY = h - margin - dpadRadius - (landscape ? unit * 0.6f : unit * 1.4f);
		if (s.offsetX != null && s.offsetX.length > GROUP_DPAD) dpadX += s.offsetX[GROUP_DPAD] * w;
		if (s.offsetY != null && s.offsetY.length > GROUP_DPAD) dpadY += s.offsetY[GROUP_DPAD] * h;
		float[] ds = s.style != null ? s.style.get("left") : null;
		dpadRadius *= ds != null && ds.length >= 2 && ds[1] > 0 ? ds[1] : 1f; // the d-pad's own size
		dpadCX = dpadX;
		dpadCY = dpadY;
		radius = unit * 1.7f * own;
		float cx = dpadX;
		float cy = dpadY - dpadRadius - unit * 0.5f - radius;
		// (MANUAL QA 02 §8) moved on its own in the editor: its own place
		float[] at = s.detached != null ? s.detached.get("xs") : null;
		if (at != null && at.length >= 2) {
			cx = at[0] * w;
			cy = at[1] * h;
		}
		int size = Math.max(1, Math.round(radius * 2.5f));
		FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
		if (lp != null && (lp.width != size || lp.height != size)) {
			lp.width = size;
			lp.height = size;
			// called from a layout listener: apply on the next frame
			post(this::requestLayout);
		}
		setX(cx - size / 2f);
		setY(cy - size / 2f);
		if (app.emuvo.common.BuildConfig.DEBUG && editPad == null) {
			String at2 = Math.round(cx) + "," + Math.round(cy) + " r" + Math.round(radius) + " in " + w + "x" + h;
			if (!at2.equals(lastPlace)) android.util.Log.d("MBTEST", "psp stick at " + at2);
			lastPlace = at2;
		}
		if (pointer < 0) center();
		invalidate();
	}

	private String lastPlace;

	private void center() {
		knobX = Float.NaN;
		knobY = Float.NaN;
	}

	/** Debug builds: onDraw calls since the last call (overlay redraw measurement). */
	int takeDrawCount() {
		int n = draws;
		draws = 0;
		return n;
	}

	private int draws;

	@Override
	protected void onDraw(Canvas canvas) {
		if (radius <= 0) return;
		draws++;
		float cx = getWidth() / 2f, cy = getHeight() / 2f;
		fill.setColor(0xFF2B2F36);
		fill.setAlpha(alpha);
		canvas.drawCircle(cx, cy, radius, fill);
		stroke.setColor(Color.WHITE);
		stroke.setAlpha(alpha / 2);
		canvas.drawCircle(cx, cy, radius, stroke);
		fill.setColor(0xFFB0B8C4);
		fill.setAlpha(alpha);
		float kx = Float.isNaN(knobX) ? cx : knobX, ky = Float.isNaN(knobY) ? cy : knobY;
		canvas.drawCircle(kx, ky, radius * 0.42f, fill);
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		if (editPad != null) return editTouch(e);
		int action = e.getActionMasked();
		int index = e.getActionIndex();
		float cx = getWidth() / 2f, cy = getHeight() / 2f;
		switch (action) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN: {
				if (pointer >= 0) return true; // one finger drives the stick
				float dx = e.getX(index) - cx, dy = e.getY(index) - cy;
				if (dx * dx + dy * dy > radius * radius * 1.6f) return action != MotionEvent.ACTION_DOWN;
				pointer = e.getPointerId(index);
				move(e.getX(index), e.getY(index));
				if (app.emuvo.common.BuildConfig.DEBUG) android.util.Log.d("MBTEST", "psp stick down " + lastX + "," + lastY);
				if (app.emuvo.common.Haptics.master(getContext()) && app.emuvo.common.Haptics.buttons(getContext()))
					performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); // FP06 §2: the global switch
				return true;
			}
			case MotionEvent.ACTION_MOVE: {
				int i = pointer >= 0 ? e.findPointerIndex(pointer) : -1;
				if (i >= 0) move(e.getX(i), e.getY(i));
				return true;
			}
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
				if (e.getPointerId(index) == pointer) release();
				return true;
			case MotionEvent.ACTION_CANCEL:
				release();
				return true;
			default:
				return false;
		}
	}

	/** The d-pad's centre in the parent's coordinates (where {@link #place} put it). */
	private float dpadCX, dpadCY;
	/** The button editor is open: the pad that edits (the stick's touches go to it). */
	private View editPad;
	private float editDx, editDy;

	/**
	 * MANUAL-14 (owner, 2026-12-05: the PSP stick could not be moved in the button editor — it
	 * is its own view above the pad and took the touch as a game stick). While editing, a touch
	 * on the stick is the pad editor's touch on the element the stick belongs to (the d-pad,
	 * "left"): it is chosen, moved, sized and faded with the d-pad; the stick follows (place is
	 * called again on every frame while editing). Never the game's stick then. Null: the game.
	 */
	void setEditPad(View pad) {
		if (pad != null) release();
		editPad = pad;
		removeCallbacks(follow);
		if (pad != null) postOnAnimation(follow);
	}

	interface Placer {
		void place();
	}

	private Placer placer;

	void setPlacer(Placer p) {
		placer = p;
	}

	private final Runnable follow = new Runnable() {
		@Override
		public void run() {
			if (editPad == null) return;
			if (placer != null) placer.place();
			postOnAnimation(this);
		}
	};

	private boolean editTouch(MotionEvent e) {
		float x = getX() + e.getX(), y = getY() + e.getY();
		// (MANUAL QA 02 §8) the pad's editor chooses the stick itself ("xs"): the touch where it is
		editDx = 0;
		editDy = 0;
		MotionEvent m = MotionEvent.obtain(e.getDownTime(), e.getEventTime(), e.getActionMasked() == MotionEvent.ACTION_DOWN
				|| e.getActionMasked() == MotionEvent.ACTION_MOVE || e.getActionMasked() == MotionEvent.ACTION_UP
				|| e.getActionMasked() == MotionEvent.ACTION_CANCEL ? e.getActionMasked() : MotionEvent.ACTION_MOVE,
				x + editDx - editPad.getLeft(), y + editDy - editPad.getTop(), e.getMetaState());
		try {
			editPad.dispatchTouchEvent(m);
		} finally {
			m.recycle();
		}
		if (placer != null) placer.place();
		return true;
	}

	private void move(float x, float y) {
		float cx = getWidth() / 2f, cy = getHeight() / 2f;
		float ax = (x - cx) / (radius * 0.8f), ay = (y - cy) / (radius * 0.8f);
		float len = (float) Math.hypot(ax, ay);
		if (len > 1) {
			ax /= len;
			ay /= len;
		}
		float nx = cx + ax * radius * 0.6f, ny = cy + ay * radius * 0.6f;
		// A finger resting on the stick still sends ACTION_MOVE at the touch rate (up to 240 Hz):
		// only a visible change redraws Emuvo's overlay window (an overlay redraw is a new
		// buffer of the app window for SurfaceFlinger, on top of the engine's surface, and can make
		// the display switch refresh rate), and only a changed position goes to the engine.
		boolean visible = Float.isNaN(knobX) || Math.abs(nx - knobX) >= 0.5f || Math.abs(ny - knobY) >= 0.5f;
		if (ax * ax + ay * ay > maxLen) maxLen = ax * ax + ay * ay;
		if (ax != lastX || ay != lastY) {
			lastX = ax;
			lastY = ay;
			if (listener != null) listener.onStick(ax, ay);
		}
		if (visible) {
			knobX = nx;
			knobY = ny;
			invalidate();
		}
	}

	/** debug: the farthest push of the gesture (squared) */
	private float maxLen;

	/** last position sent to the listener */
	private float lastX, lastY;

	/** Lets go of the stick (finger up, menu opened, pad hidden). */
	void release() {
		boolean wasHeld = pointer >= 0 || !Float.isNaN(knobX);
		pointer = -1;
		center();
		lastX = 0;
		lastY = 0;
		if (wasHeld && listener != null) listener.onStick(0, 0);
		if (wasHeld && app.emuvo.common.BuildConfig.DEBUG) {
			android.util.Log.d("MBTEST", "psp stick released (0,0), farthest " + Math.round(Math.sqrt(maxLen) * 100) + "%");
		}
		maxLen = 0;
		if (wasHeld) invalidate();
	}
}
