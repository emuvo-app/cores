/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * UI-56: the settings' graphite background, as the approved CSS:
 * {@code radial-gradient(ellipse at 90% 0%, #303745, transparent 65%),
 * linear-gradient(140deg, #20242E, #11141C 85%)}. The linear part at 140° (CSS: 0° points up,
 * clockwise), the light ellipse at the top right over it. Independent of the main screen's colour.
 */
public final class GraphiteBg extends Drawable {
	// MASTER-06 (NIGHT 05, DS-4): the three colours are the graphite tokens themselves (same values as the
	// constants they replace: mb_g_bg #20242E, mb_g_bg_dark #11141C, mb_g_bg_light #303745)
	private final int BG, DARK, LIGHT;
	private final Paint linear = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
	private final Paint radial = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);

	public GraphiteBg(android.content.Context c) {
		BG = c.getColor(R.color.mb_g_bg);
		DARK = c.getColor(R.color.mb_g_bg_dark);
		LIGHT = c.getColor(R.color.mb_g_bg_light);
	}

	@Override
	protected void onBoundsChange(@NonNull Rect b) {
		super.onBoundsChange(b);
		float w = b.width(), h = b.height();
		if (w <= 0 || h <= 0) return;
		// CSS gradient line for 140deg: direction (sin 140°, -cos 140°) in screen coordinates, its
		// length so that the corners lie on 0 % and 100 %
		double a = Math.toRadians(140);
		float dx = (float) Math.sin(a), dy = (float) -Math.cos(a);
		float half = (Math.abs(w * dx) + Math.abs(h * dy)) / 2f;
		float cx = b.left + w / 2f, cy = b.top + h / 2f;
		linear.setShader(new LinearGradient(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half,
				new int[]{BG, DARK, DARK}, new float[]{0f, 0.85f, 1f}, Shader.TileMode.CLAMP));
		// the ellipse at (90 %, 0 %), farthest-corner size (CSS default), fading out at 65 %
		float ex = b.left + w * 0.9f, ey = b.top;
		float rx = Math.max(w * 0.9f, w * 0.1f) * 1.41421f, ry = h * 1.41421f;
		RadialGradient g = new RadialGradient(0, 0, 1f, new int[]{LIGHT, LIGHT & 0x00FFFFFF},
				new float[]{0f, 0.65f}, Shader.TileMode.CLAMP);
		Matrix m = new Matrix();
		m.setScale(rx, ry);
		m.postTranslate(ex, ey);
		g.setLocalMatrix(m);
		radial.setShader(g);
	}

	@Override
	public void draw(@NonNull Canvas c) {
		Rect b = getBounds();
		c.drawRect(b, linear);
		c.drawRect(b, radial);
	}

	@Override
	public void setAlpha(int alpha) {
	}

	@Override
	public void setColorFilter(@Nullable ColorFilter cf) {
	}

	@Override
	public int getOpacity() {
		return PixelFormat.OPAQUE;
	}
}
