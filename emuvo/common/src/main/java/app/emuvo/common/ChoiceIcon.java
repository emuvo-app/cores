/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * The drawn icons of the button editor's choices (d-pad, stick, free area, together, detached,
 * camera area). Text symbols were used before: some (◉) came out as a plain dot on Android's fonts.
 * Drawn on a 24-unit square in the given colour.
 */
final class ChoiceIcon extends Drawable {
	static final int DPAD = 0, STICK = 1, FREE = 2, TOGETHER = 3, DETACH = 4, CAMERA = 5;
	/** an eye (shown) and a crossed eye (hidden): PadEditTarget.ICON_SHOW / ICON_HIDE */
	static final int SHOW = 6, HIDE = 7;

	private final int kind, size;
	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Path path = new Path();
	private final RectF r = new RectF();

	ChoiceIcon(int kind, int color, int sizePx) {
		this.kind = kind;
		this.size = sizePx;
		fill.setStyle(Paint.Style.FILL);
		fill.setColor(color);
		line.setStyle(Paint.Style.STROKE);
		line.setColor(color);
		line.setStrokeCap(Paint.Cap.ROUND);
		line.setStrokeJoin(Paint.Join.ROUND);
		setBounds(0, 0, sizePx, sizePx);
	}

	@Override
	public int getIntrinsicWidth() {
		return size;
	}

	@Override
	public int getIntrinsicHeight() {
		return size;
	}

	@Override
	public void draw(Canvas canvas) {
		android.graphics.Rect b = getBounds();
		float u = Math.min(b.width(), b.height()) / 24f;
		canvas.save();
		canvas.translate(b.left + (b.width() - 24 * u) / 2f, b.top + (b.height() - 24 * u) / 2f);
		canvas.scale(u, u);
		line.setStrokeWidth(2f);
		line.setPathEffect(null);
		switch (kind) {
			case DPAD:
				// a cross with rounded ends
				path.reset();
				path.addRoundRect(new RectF(8.5f, 2f, 15.5f, 22f), 2f, 2f, Path.Direction.CW);
				path.addRoundRect(new RectF(2f, 8.5f, 22f, 15.5f), 2f, 2f, Path.Direction.CW);
				path.setFillType(Path.FillType.WINDING);
				canvas.drawPath(path, fill);
				break;
			case STICK:
				// the stick's ring and its knob
				canvas.drawCircle(12, 12, 9.5f, line);
				canvas.drawCircle(12, 12, 5f, fill);
				break;
			case FREE:
				// a dashed area with the stick inside: the stick appears where the finger lands
				line.setStrokeWidth(1.7f);
				line.setPathEffect(new DashPathEffect(new float[]{2.6f, 2.2f}, 0));
				r.set(2f, 3.5f, 22f, 20.5f);
				canvas.drawRoundRect(r, 3.5f, 3.5f, line);
				line.setPathEffect(null);
				canvas.drawCircle(14.5f, 13f, 4.2f, line);
				canvas.drawCircle(14.5f, 13f, 1.9f, fill);
				break;
			case TOGETHER:
				// four buttons close together in one frame
				line.setStrokeWidth(1.5f);
				r.set(2f, 2f, 22f, 22f);
				canvas.drawRoundRect(r, 5f, 5f, line);
				canvas.drawCircle(8.7f, 8.7f, 2.9f, fill);
				canvas.drawCircle(15.3f, 8.7f, 2.9f, fill);
				canvas.drawCircle(8.7f, 15.3f, 2.9f, fill);
				canvas.drawCircle(15.3f, 15.3f, 2.9f, fill);
				break;
			case DETACH:
				// the four buttons spread apart, each on its own
				canvas.drawCircle(4.5f, 4.5f, 3f, fill);
				canvas.drawCircle(19.5f, 4.5f, 3f, fill);
				canvas.drawCircle(4.5f, 19.5f, 3f, fill);
				canvas.drawCircle(19.5f, 19.5f, 3f, fill);
				line.setStrokeWidth(1.5f);
				canvas.drawLine(9f, 9f, 15f, 15f, line);
				canvas.drawLine(15f, 9f, 9f, 15f, line);
				break;
			case CAMERA:
				// arrows to all four sides around an eye: the finger turns the view
				canvas.drawCircle(12, 12, 3f, fill);
				arrow(canvas, 12, 1.5f, 0, -1);
				arrow(canvas, 12, 22.5f, 0, 1);
				arrow(canvas, 1.5f, 12, -1, 0);
				arrow(canvas, 22.5f, 12, 1, 0);
				break;
			case SHOW:
			case HIDE:
				// an eye; crossed when hidden
				line.setStrokeWidth(1.8f);
				path.reset();
				path.moveTo(2f, 12f);
				path.quadTo(12f, 2f, 22f, 12f);
				path.quadTo(12f, 22f, 2f, 12f);
				path.close();
				canvas.drawPath(path, line);
				canvas.drawCircle(12, 12, 3.2f, fill);
				if (kind == HIDE) canvas.drawLine(4f, 20f, 20f, 4f, line);
				break;
			default:
				break;
		}
		canvas.restore();
	}

	/** A small filled arrow head at (x, y) pointing in (dx, dy). */
	private void arrow(Canvas canvas, float x, float y, float dx, float dy) {
		float bx = x - dx * 4.5f, by = y - dy * 4.5f; // the head's base centre
		float px = -dy * 3.5f, py = dx * 3.5f;        // half the base, across the direction
		path.reset();
		path.moveTo(x, y);
		path.lineTo(bx + px, by + py);
		path.lineTo(bx - px, by - py);
		path.close();
		canvas.drawPath(path, fill);
	}

	@Override
	public void setAlpha(int alpha) {
		fill.setAlpha(alpha);
		line.setAlpha(alpha);
		invalidateSelf();
	}

	@Override
	public void setColorFilter(ColorFilter cf) {
		fill.setColorFilter(cf);
		line.setColorFilter(cf);
		invalidateSelf();
	}

	@Override
	public int getOpacity() {
		return PixelFormat.TRANSLUCENT;
	}
}
