/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * UI-88.4: the app's one background colour. The main screen's animated background (the app's
 * BgAnimationView) takes its palette from here; every other screen shows its still layer as a
 * static gradient — the same base gradient, the same three glows at the same places and the
 * vignette — drawn once per size (no animation, no redraw loop). «Настройки → Внешний вид →
 * Цвет фона» (pref_black_background, the app's default preferences) chooses blue (this palette)
 * or black (black, as the main screen's black choice).
 */
public final class AppBackground {
	private AppBackground() {
	}

	/** The main screen's colours (BgAnimationView: rgb(0.05, 0.06, 0.30) … rounded to 8 bits). */
	public static final int BASE_TOP = 0xFF0D0F4D, BASE_MID = 0xFF171A8C, BASE_BOTTOM = 0xFF0D0D47;
	public static final float BASE_MID_AT = 0.55f;
	/** its three glows: indigo, blue, violet */
	public static final int GLOW_1 = 0xFF5240FF, GLOW_2 = 0xFF2666FF, GLOW_3 = 0xFF8C40F2;
	/** (owner 2026-12-23 04:40) the still «Космический синий»: top, upper, middle #21207F, lower, bottom, and its light */
	static final int[] STILL = {0xFF0B0D2E, 0xFF161750, 0xFF21207F, 0xFF16175E, 0xFF0B0C3F};
	static final int STILL_LIGHT = 0xFF2A2896;
	/** the dark edges (alpha 140 of #00000D at the rim) */
	public static final int VIGNETTE = Color.argb(140, 0, 0, 13);

	/** the colour setting (the same key and file as the settings page and the themes) */
	public static final String PREF_BLACK = "pref_black_background";
	/**
	 * «Цвет фона» beyond blue / black (owner, 2026-12-01): one of the PS5-style gradients, 0..14
	 * (-1: blue or black as PREF_BLACK says).
	 */
	public static final String PREF_PS5 = "mb_bg_ps5";
	/**
	 * The two backgrounds from before UI-88.4 (owner, 2026-12-01): 1 the settings' graphite
	 * (GraphiteBg), 2 the other screens' grey-blue (mb_ui_bg); 0: neither.
	 */
	public static final String PREF_OLD = "mb_bg_old";
	/**
	 * «Источник света» of the PS5 gradients (owner, 2026-12-01): 0 top left (as before), 1 top,
	 * 2 top right, 3 left, 4 right, 5 centre.
	 */
	public static final String PREF_LIGHT = "mb_bg_light";

	/** The chosen light position, 0..5 (0: top left). */
	public static int lightPos(Context c) {
		// fixed: top left (owner, 2026-12-01 19:49: the setting removed)
		return 0;
	}

	/**
	 * The PS5 settings screen's look (from the owner's photo: #6A5C5B light, #1E1E28, #0F111D):
	 * the left colour, the right colour, the soft light from the top left, the faint light low on
	 * the left. Gradients only, no rays.
	 */
	public static final int[][] PS5 = {
			{0xFF28272D, 0xFF10121E, 0xFF6A5C5B, 0xFF3B3E43}, // Оригинал
			{0xFF1A2036, 0xFF060B1E, 0xFF4E6694, 0xFF2A3756}, // Синий
			{0xFF16161B, 0xFF07080D, 0xFF4E4549, 0xFF26272C}, // Полночь
			{0xFF2C2226, 0xFF120E14, 0xFF8E6E62, 0xFF423A3C}, // Тёплый
			{0xFF222934, 0xFF0C1018, 0xFF66707F, 0xFF3A4250}, // Сталь
			{0xFF271F36, 0xFF0E0A1C, 0xFF76608A, 0xFF3C3450}, // Фиолет
			{0xFF1C2A30, 0xFF071219, 0xFF587A80, 0xFF30444A}, // Бирюза
			{0xFF262628, 0xFF111113, 0xFF5E5E62, 0xFF3A3A3E}, // Графит
			{0xFF0F1A3A, 0xFF030818, 0xFF3F62B4, 0xFF1E2E58}, // Ночной синий
			{0xFF2A2632, 0xFF0C0E1E, 0xFF9A7E70, 0xFF2C3A66}, // Рассвет
			// the owner's choice from the previews (2026-12-01, «8 · PS5 · Серый»): a brighter
			// light, five colours of it
			{0xFF2A2D33, 0xFF121318, 0xFF8A8F9A, 0xFF2C3038}, // Серебро
			{0xFF262C38, 0xFF0E1119, 0xFF8FA4C8, 0xFF283244}, // Жемчуг
			{0xFF302B26, 0xFF14120F, 0xFFB09A80, 0xFF3A342C}, // Шампань
			{0xFF2F282D, 0xFF141013, 0xFFB08C9C, 0xFF3A2E36}, // Розовый кварц
			{0xFF252E2D, 0xFF0E1312, 0xFF86A8A0, 0xFF2A3634}, // Мятный
	};

	private static android.content.SharedPreferences prefs(Context c) {
		return c.getSharedPreferences(c.getPackageName() + "_preferences", Context.MODE_PRIVATE);
	}

	/** (owner 2026-12-23 14:09 «Цвет фона: космический синий қалсын, қалғаны девте қалсын») only Development offers the
	 * other colours; Production always shows «Космический синий», also when a Dev backup restored another choice
	 * (checked here, at use, not only where the setting is shown: claude/dev-only-gate-2026-12-19.md). */
	public static boolean coloursAllowed() {
		return BuildConfig.BG_COLOURS;
	}

	public static boolean black(Context c) {
		if (!coloursAllowed()) return false;
		return ps5(c) < 0 && old(c) == 0 && prefs(c).getBoolean(PREF_BLACK, false);
	}

	/** What the windows show now, as one number: changes when the colour or an own background does. */
	public static int signature(Context c) {
		int v = variant(c);
		int sig = v * 31 + lightPos(c);
		return sig;
	}

	/** One of the backgrounds from before UI-88.4: 1 graphite, 2 grey-blue, 0 none. */
	public static int old(Context c) {
		if (!coloursAllowed()) return 0;
		int o = prefs(c).getInt(PREF_OLD, 0);
		// 3: «Премиум-статика» (owner 2026-12-19 18:31, to compare); 4..6 were «Матовый», removed (owner 18:45):
		// a phone that chose one shows the blue
		return o >= 1 && o <= 3 ? o : 0;
	}

	/** The PS5 gradient chosen (0..14), or -1. */
	public static int ps5(Context c) {
		if (!coloursAllowed()) return -1;
		int i = prefs(c).getInt(PREF_PS5, -1);
		return i >= 0 && i < PS5.length ? i : -1;
	}

	/** The chosen colour as one number: -4 grey-blue, -3 graphite, -2 black, -1 blue, 0..14 a PS5 gradient. */
	public static int variant(Context c) {
		int p = ps5(c);
		if (p >= 0) return p;
		int o = old(c);
		if (o == 1) return -3;
		if (o == 2) return -4;
		if (o == 3) return -5;
		return black(c) ? -2 : -1;
	}

	/**
	 * MANUAL-07 (owner, 2026-12-05: with «Цвет фона» blue the pause menu, «Экран», the dialogs and other
	 * windows stayed graphite). Emuvo's own panels (pause menu, its windows, the confirmations, the
	 * button editor's bars, the loading screen…) in the tone of the colour chosen now: {top, middle,
	 * bottom} of their gradient. Graphite as before for «Графит» (the old one); the text, icons and lines
	 * on them stay the light ones they are (all tones are dark).
	 */
	public static int[] panel(Context c) {
		int v = variant(c);
		int base;
		switch (v) {
			case -3: // graphite (the old background): the panels as they were
				return new int[]{0xFF2B313D, 0xFF20242E, 0xFF161920};
			case -2: // black
				base = 0xFF1C1D22;
				break;
			case -5: // «Премиум-статика»: as the blue
				base = 0xFF1C2063;
				break;
			case -4: // grey-blue
				base = 0xFF262E3C;
				break;
			case -1: // blue: the main screen's blue, darker and calmer
				base = 0xFF1C2063;
				break;
			default: // a PS5 gradient: its fourth (lighter) tone, darker
				base = v >= 0 && v < PS5.length ? mix(PS5[v][3], 0xFF000000, 0.28f) : 0xFF20242E;
		}
		return new int[]{mix(base, 0xFFFFFFFF, 0.07f), base, mix(base, 0xFF000000, 0.32f)};
	}

	/** {@link #panel} with an alpha (0..255) on each tone. */
	public static int[] panel(Context c, int alpha) {
		int[] p = panel(c);
		for (int i = 0; i < p.length; i++) p[i] = (p[i] & 0x00FFFFFF) | (alpha << 24);
		return p;
	}

	private static int mix(int a, int b, float t) {
		int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
		int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
		int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
		return Color.argb(255, r, g, bl);
	}

	/** The window background for a screen, in the colour chosen now. */
	@SuppressWarnings("deprecation")
	public static Drawable create(Context c) {
		int v = variant(c);
		Bg bg = new Bg(v);
		bg.lightPos = lightPos(c);
		bg.sig = signature(c);
		if (v == -3) bg.old = new GraphiteBg(c);
		else if (v == -4) bg.old = c.getResources().getDrawable(R.drawable.mb_ui_bg).mutate();
		else if (v == -5) bg.old = new PremiumStill();
		return bg;
	}

	/**
	 * A screen shown again (or the colour just changed): its window background follows the
	 * colour chosen now — only a window that has this background (others are left alone).
	 */
	public static void refresh(Activity a) {
		if (a == null || a.getWindow() == null) return;
		View decor = a.getWindow().getDecorView();
		Drawable cur = decor.getBackground();
		if (cur instanceof Bg && ((Bg) cur).sig != signature(a)) {
			a.getWindow().setBackgroundDrawable(create(a));
		}
	}

	/** The still background: the main screen's base, glows and vignette; or black. */
	static final class Bg extends Drawable {
		final int variant;
		final boolean black;
		private final Paint base = new Paint(Paint.DITHER_FLAG);
		private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
		private final Paint vignette = new Paint(Paint.DITHER_FLAG);
		private final Shader[] glows = new Shader[3];
		private final float[][] where = new float[3][4]; // x, y, radius, alpha

		/** the background from before UI-88.4 drawn instead (graphite / grey-blue), or null */
		Drawable old;

		/** «Источник света», 0..5 (PS5 gradients) */
		int lightPos;
		/** {@link #signature} when made */
		int sig;

		Bg(int variant) {
			this.variant = variant;
			this.black = variant == -2;
		}

		/** PS5: the two lights, sized and placed per bounds (ellipses: a radius-1 shader, scaled). */
		private final Paint light = new Paint(Paint.DITHER_FLAG), low = new Paint(Paint.DITHER_FLAG);

		private void ps5Bounds(Rect b, int[] p) {
			float w = b.width(), h = b.height();
			// the left colour to the right one, smoothly (smoothstep from 15 % to 90 % of the width)
			int[] cols = new int[5];
			float[] at = {0.15f, 0.34f, 0.525f, 0.71f, 0.9f};
			float[] k = {0f, 0.156f, 0.5f, 0.844f, 1f};
			for (int i = 0; i < 5; i++) cols[i] = mix(p[0], p[1], k[i]);
			// «Источник света»: the lighter colour on the light's side (left / right; top for the
			// top and centre lights), the light there and the low one under it
			int pos = lightPos;
			boolean right = pos == 2 || pos == 4, middle = pos == 1 || pos == 5;
			if (middle) {
				base.setShader(new LinearGradient(0, b.top, 0, b.bottom, cols, at, Shader.TileMode.CLAMP));
			} else if (right) {
				base.setShader(new LinearGradient(b.right, 0, b.left, 0, cols, at, Shader.TileMode.CLAMP));
			} else {
				base.setShader(new LinearGradient(b.left, 0, b.right, 0, cols, at, Shader.TileMode.CLAMP));
			}
			float[][] lights = {{0.21f, 0.06f}, {0.5f, 0f}, {0.79f, 0.06f}, {-0.02f, 0.42f}, {1.02f, 0.42f}, {0.5f, 0.45f}};
			float lx = lights[pos][0], ly = lights[pos][1];
			light.setShader(ellipse(p[2], new float[]{0.95f, 0.55f, 0.18f, 0f}, new float[]{0, 0.25f, 0.6f, 1f},
					b.left + lx * w, b.top + ly * h, 0.55f * w, 0.55f * h / 0.75f));
			float lowX = middle ? 0.5f : right ? 1f : 0f;
			low.setShader(ellipse(p[3], new float[]{0.8f, 0.3f, 0f}, new float[]{0, 0.5f, 1f},
					b.left + lowX * w, b.top + 1.05f * h, 0.6f * w, 0.6f * h / 0.8f));
		}

		private static Shader ellipse(int color, float[] alphas, float[] stops, float cx, float cy, float rx, float ry) {
			int[] c = new int[alphas.length];
			for (int i = 0; i < c.length; i++) c[i] = (Math.round(alphas[i] * 255) << 24) | (color & 0xFFFFFF);
			RadialGradient g = new RadialGradient(0, 0, 1f, c, stops, Shader.TileMode.CLAMP);
			android.graphics.Matrix m = new android.graphics.Matrix();
			m.setScale(rx, ry);
			m.postTranslate(cx, cy);
			g.setLocalMatrix(m);
			return g;
		}

		private static int mix(int a, int b, float t) {
			int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
			int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
			int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
			return Color.rgb(r, g, bl);
		}

		@Override
		protected void onBoundsChange(Rect b) {
			super.onBoundsChange(b);
			float w = b.width(), h = b.height();
			if (old != null) {
				old.setBounds(b);
				return;
			}
			if (black || w <= 0 || h <= 0) return;
			if (variant >= 0) {
				ps5Bounds(b, PS5[variant]);
				return;
			}
			// (owner 2026-12-23 04:40 «#21207F осы түсті настройкадағы анимация мен анимацияны алып тастағандағы фонға
			// қойш градиентке») «Космический синий» without the animation (Settings, the library with «Анимация фона»
			// off, the other screens): the colours measured on his phone over the main screen's animation under its
			// shade — #0B0D2E at the top, #21207F through the middle, #0B0C3F at the bottom — the middle lit a little
			// more than the sides, the dark edges as before. The old three glows (violet / blue) are gone: they
			// pulled the blue away from #21207F.
			base.setShader(new LinearGradient(0, b.top, 0, b.bottom, STILL,
					new float[]{0f, 0.28f, 0.55f, 0.78f, 1f}, Shader.TileMode.CLAMP));
			float s = Math.min(w, h);
			put(0, b.left + w * 0.5f, b.top + h * 0.56f, Math.max(w, h) * 0.55f, 0.55f, STILL_LIGHT);
			glows[1] = glows[2] = null;
			float vr = Math.max(w, h) * 0.75f;
			int clear = VIGNETTE & 0x00FFFFFF;
			vignette.setShader(new RadialGradient(b.left + w / 2f, b.top + h * 0.45f, vr, new int[]{clear, clear, VIGNETTE},
					new float[]{0, s * 0.35f / vr, 1}, Shader.TileMode.CLAMP));
		}

		private void put(int i, float x, float y, float r, float a, int color) {
			glows[i] = new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP);
			where[i][0] = x;
			where[i][1] = y;
			where[i][2] = r;
			where[i][3] = a;
		}

		@Override
		public void draw(Canvas c) {
			Rect b = getBounds();
			if (old != null) {
				old.draw(c);
				return;
			}
			if (black) {
				c.drawColor(Color.BLACK);
				return;
			}
			if (base.getShader() == null) return;
			c.drawRect(b, base);
			if (variant >= 0) {
				c.drawRect(b, light);
				c.drawRect(b, low);
				return;
			}
			for (int i = 0; i < 3; i++) {
				if (glows[i] == null) continue;
				glow.setShader(glows[i]);
				glow.setAlpha(Math.round(where[i][3] * 255));
				c.drawCircle(where[i][0], where[i][1], where[i][2], glow);
			}
			c.drawRect(b, vignette);
		}

		@Override
		public void setAlpha(int alpha) {
		}

		@Override
		public void setColorFilter(ColorFilter cf) {
		}

		@Override
		public int getOpacity() {
			return PixelFormat.OPAQUE;
		}
	}

	/**
	 * (owner 2026-12-19 18:31 «В ны бөлек енгіз, салыстырайын», EMUVO_STILL_BACKGROUND.html «B · Спокойная
	 * премиум-статика») a still background to compare with the blue: a deep blue, a soft light from the top, two
	 * faint glows, the horizon's light and a grid low down barely seen, the dark edges and a fine grain (no colour
	 * steps in the gradient). Chosen in «Внешний вид → Цвет фона» as its own colour.
	 */
	static final class PremiumStill extends Drawable {
		private final Paint p = new Paint(Paint.DITHER_FLAG | Paint.ANTI_ALIAS_FLAG);
		private final Paint grain = new Paint();
		private Shader base, top, glowA, glowB, horizon, edge;
		private float w, h;

		PremiumStill() {
			// the grain: a small tile of soft noise, repeated
			int n = 96;
			int[] px = new int[n * n];
			java.util.Random r = new java.util.Random(7);
			for (int i = 0; i < px.length; i++) {
				int v = r.nextInt(256);
				px[i] = Color.argb(r.nextInt(14), v, v, v);
			}
			android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888);
			grain.setShader(new android.graphics.BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
		}

		@Override
		protected void onBoundsChange(Rect b) {
			super.onBoundsChange(b);
			w = b.width();
			h = b.height();
			if (w <= 0 || h <= 0) return;
			float s = Math.min(w, h), x0 = b.left, y0 = b.top;
			base = new LinearGradient(0, y0, 0, y0 + h, new int[]{0xFF0B0D44, 0xFF141787, 0xFF090A33},
					new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
			top = new RadialGradient(x0 + w * .5f, y0 - h * .15f, w * .55f, 0x8C6A78FF, 0x006A78FF, Shader.TileMode.CLAMP);
			glowA = new RadialGradient(x0 + w * .18f, y0 + h * .35f, s * .7f, 0x475240FF, 0x005240FF, Shader.TileMode.CLAMP);
			glowB = new RadialGradient(x0 + w * .85f, y0 + h * .55f, s * .6f, 0x402666FF, 0x002666FF, Shader.TileMode.CLAMP);
			float hz = y0 + h * .7f;
			horizon = new LinearGradient(0, hz - s * .07f, 0, hz + s * .05f, new int[]{0x00788CFF, 0x4796A5FF, 0x00788CFF},
					new float[]{0f, .6f, 1f}, Shader.TileMode.CLAMP);
			float vr = Math.max(w, h) * .75f;
			edge = new RadialGradient(x0 + w / 2f, y0 + h * .45f, vr, new int[]{0x0000000D, 0x0000000D, 0x8C00000D},
					new float[]{0f, s * .35f / vr, 1f}, Shader.TileMode.CLAMP);
		}

		@Override
		public void draw(Canvas c) {
			Rect b = getBounds();
			if (base == null) return;
			p.setStyle(Paint.Style.FILL);
			for (Shader sh : new Shader[]{base, top, glowA, glowB, horizon}) {
				p.setShader(sh);
				c.drawRect(b, p);
			}
			// the grid low down, barely seen
			p.setShader(null);
			p.setStyle(Paint.Style.STROKE);
			p.setStrokeWidth(Math.max(1f, Math.min(w, h) / 540f));
			p.setColor(0x129EA8FF);
			float hz = b.top + h * .7f, cx = b.left + w / 2f;
			for (int i = -14; i <= 14; i++) c.drawLine(cx + i * w / 150f, hz, cx + i * w * .16f, b.bottom, p);
			for (int k = 1; k < 9; k++) {
				float t = (float) Math.pow(k / 9f, 2.1);
				float y = hz + (b.bottom - hz) * t;
				c.drawLine(b.left, y, b.right, y, p);
			}
			p.setStyle(Paint.Style.FILL);
			p.setShader(edge);
			c.drawRect(b, p);
			c.drawRect(b, grain);
		}

		@Override
		public void setAlpha(int alpha) {
		}

		@Override
		public void setColorFilter(ColorFilter cf) {
		}

		@Override
		public int getOpacity() {
			return PixelFormat.OPAQUE;
		}
	}
}
