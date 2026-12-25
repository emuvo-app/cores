/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.retro;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Package C+D (2026-12-07): the virtual mouse of a home computer (Amiga). The game picture becomes a
 * touchpad: one finger moves the mouse (relative, like a laptop's touchpad, scaled by the sensitivity),
 * a short tap is a left click, a tap with two fingers a right click, a press held still for a moment
 * and then moved drags with the left button held. Two buttons (L, R) at the bottom corner can be
 * held too. Movement and buttons go to the core through libmbgl ({@link GlShim#mouse}).
 * <p>
 * Absolute pointing (the pointer jumps where the finger is) is not offered: PUAE's mouse is relative
 * and the core does not tell where its pointer is (settings map: UNSUPPORTED FRONTEND).
 */
public class MouseLayer extends View {

	public interface Sink {
		void mouse(int dx, int dy, int buttons);
	}

	static final String PREF_SENSITIVITY = "mb_mouse_sensitivity"; // 25..300 %, default 100
	private static final int TAP_MS = 180, DRAG_HOLD_MS = 350;

	private Sink sink = GlShim::mouse;
	private final float dp;
	private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final RectF left = new RectF(), right = new RectF();
	private float lastX, lastY, downX, downY, restX, restY;
	private long downAt;
	private boolean moved, dragging, twoFinger;
	private int padButtons, fingerButtons;
	private int leftPointer = -1, rightPointer = -1, movePointer = -1;
	private float fracX, fracY;
	private float scale;

	public MouseLayer(Context c, SharedPreferences prefs) {
		super(c);
		dp = c.getResources().getDisplayMetrics().density;
		// about one core pixel (Amiga low resolution: 320 wide) per 2.5 dp of finger at 100 %
		scale = prefs.getInt(PREF_SENSITIVITY, 100) / 100f / (2.5f * dp);
		text.setColor(0xFFE6E9EE);
		text.setTextAlign(Paint.Align.CENTER);
		text.setTextSize(13 * dp);
		setContentDescription("mouse");
	}

	public void setSink(Sink s) {
		sink = s;
	}

	public void setSensitivity(int percent) {
		scale = percent / 100f / (2.5f * dp);
	}

	@Override
	protected void onSizeChanged(int w, int h, int ow, int oh) {
		float s = 56 * dp, m = 10 * dp;
		left.set(m, h - s - m, m + s, h - m);
		right.set(m * 2 + s, h - s - m, m * 2 + s * 2, h - m);
	}

	@Override
	protected void onDraw(Canvas c) {
		float r = 10 * dp;
		paint.setColor((padButtons & 1) != 0 ? 0xE04F6E8F : 0x9A2A2E35);
		c.drawRoundRect(left, r, r, paint);
		paint.setColor((padButtons & 2) != 0 ? 0xE04F6E8F : 0x9A2A2E35);
		c.drawRoundRect(right, r, r, paint);
		float dy = -(text.descent() + text.ascent()) / 2;
		c.drawText("L", left.centerX(), left.centerY() + dy, text);
		c.drawText("R", right.centerX(), right.centerY() + dy, text);
	}

	private void push(float dxPx, float dyPx) {
		fracX += dxPx * scale;
		fracY += dyPx * scale;
		int ix = (int) fracX, iy = (int) fracY;
		fracX -= ix;
		fracY -= iy;
		if (ix != 0 || iy != 0) sink.mouse(ix, iy, buttons());
	}

	private int buttons() {
		return padButtons | fingerButtons;
	}

	private void buttonsChanged() {
		sink.mouse(0, 0, buttons());
		invalidate();
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		int a = e.getActionMasked(), i = e.getActionIndex();
		int id = e.getPointerId(i);
		float x = e.getX(i), y = e.getY(i);
		switch (a) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN:
				if (left.contains(x, y)) { leftPointer = id; padButtons |= 1; buttonsChanged(); return true; }
				if (right.contains(x, y)) { rightPointer = id; padButtons |= 2; buttonsChanged(); return true; }
				if (movePointer < 0) {
					movePointer = id;
					lastX = downX = restX = x;
					lastY = downY = restY = y;
					downAt = e.getEventTime();
					moved = dragging = twoFinger = false;
				} else {
					twoFinger = true; // a second finger on the pad: a right click when both lift quickly
				}
				return true;
			case MotionEvent.ACTION_MOVE:
				for (int p = 0; p < e.getPointerCount(); p++) {
					if (e.getPointerId(p) != movePointer) continue;
					float px = e.getX(p), py = e.getY(p);
					if (!moved && Math.hypot(px - downX, py - downY) > 8 * dp) {
						moved = true;
						// held still before moving: a drag with the left button
						if (e.getEventTime() - downAt >= DRAG_HOLD_MS && !twoFinger) {
							dragging = true;
							fingerButtons |= 1;
							buttonsChanged();
						}
					}
					if (moved) push(px - lastX, py - lastY);
					lastX = px;
					lastY = py;
				}
				return true;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
			case MotionEvent.ACTION_CANCEL:
				if (id == leftPointer || a == MotionEvent.ACTION_CANCEL) { leftPointer = -1; padButtons &= ~1; }
				if (id == rightPointer || a == MotionEvent.ACTION_CANCEL) { rightPointer = -1; padButtons &= ~2; }
				if (id == movePointer || a == MotionEvent.ACTION_CANCEL) {
					movePointer = -1;
					boolean tap = !moved && e.getEventTime() - downAt < TAP_MS + 250 && a != MotionEvent.ACTION_CANCEL;
					if (dragging) fingerButtons &= ~1;
					if (tap) click(twoFinger ? 2 : 1);
				}
				buttonsChanged();
				return true;
			default:
				return true;
		}
	}

	/** A click: the button down now and up a few frames later (the core sees both). */
	private void click(int button) {
		fingerButtons |= button;
		buttonsChanged();
		postDelayed(() -> {
			fingerButtons &= ~button;
			buttonsChanged();
		}, 60);
	}

	/** Tests: an on-screen mouse button (1 L, 2 R) held or let go, as a finger on it would. */
	public void pressPad(int button, boolean down) {
		RectF b = button == 2 ? right : left;
		long t = android.os.SystemClock.uptimeMillis();
		MotionEvent e = MotionEvent.obtain(t, t, down ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP, b.centerX(), b.centerY(), 0);
		dispatchTouchEvent(e);
		e.recycle();
	}

	/** Every button let go. */
	public void releaseAll() {
		padButtons = fingerButtons = 0;
		leftPointer = rightPointer = movePointer = -1;
		buttonsChanged();
	}
}
