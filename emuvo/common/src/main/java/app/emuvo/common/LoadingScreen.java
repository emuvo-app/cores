/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

/**
 * Emuvo's loading screen over a game screen, from its start until the game's first frame (owner, 2026-12-13: «әдемі
 * енгіз», the design of the HTML prototype «Emuvo — экран загрузки игры», after the PlayStation 5's way of opening a
 * game): the game's own picture, blurred and slowly moving, fills the screen; its cover stands on the left in a glow
 * of its own colour; on the right the system, the title, a large percentage with what is being done, a glowing bar
 * and the steps (file checked → emulator starting → game); a turning ring with the Emuvo mark in the corner; dust of
 * light drifts over it. At the first frame the cover grows into the game and everything fades. It replaces the black screen (and the engines' own
 * "Preparing" texts) of the emulators that take a few seconds to start: PSP, PS2, Dreamcast,
 * GameCube / Wii, N64. Plain views (android.* only: also in ":n64"); the picture is the library's
 * (files/modern_art/auto/&lt;game id&gt;/icon.png or cover.jpg, the same app's files).
 */
public final class LoadingScreen {
	private static final String TAG = "LoadingScreen";
	private static final int INK = 0xFFEEF2FF, INK2 = 0xFFA9B6E6, DIM = 0x73D6E0FF, ACCENT = 0xFF7AA2FF, BASE = 0xFF070B1C;
	/** The game screen is shown anyway after this long (an engine that never reports a frame). */
	private static final long MAX_MS = 45_000;
	/** how far the percentage may run while each step is going (it never stands still, never reaches 100 early) */
	private static final float[] CAP = {28f, 68f, 94f, 100f};
	/** the prototype's picture is 112 % of the screen (inset -6 %) before its own scale */
	private static final float ART = 1.12f;
	/** (owner, 2026-12-13 15:52: «дәл кешегі html сияқты») the prototype's four steps and what each says while it runs */
	private static final int[] STEP_NAMES = {R.string.mb_ld_file, R.string.mb_ld_engine, R.string.mb_ld_save, R.string.mb_loading_step_game};
	/**
	 * (owner, 2026-12-13 16:48: «загрузкида өтірік нәрсе көрсетпесін») «Сохранение» is shown only when the game screen
	 * really loads its resume point while this screen is up (saveStep); otherwise three steps
	 */
	private static final int SAVE = 2;
	private boolean saving, saveShown;
	private View saveGap;

	private final Activity activity;
	/** the safety limit (MAX_MS); a long copy with its own progress turns it off (noTimeout) */
	private final Runnable timeout = this::hide;
	private final FrameLayout root;
	private final TextView status, percent, cornerText;
	private final TextView[] steps = new TextView[4];
	private final View fill;
	private final FrameLayout track;
	private final ImageView backdrop;
	/** the cover's width / height (0: no cover): the card takes its shape, so nothing of the picture is cut off */
	private float coverAspect;
	private final View card, glow, ring;
	private final Dust dust;
	private final ValueAnimator anim;
	private float progress, cap = CAP[0];
	private int step;
	/** the window's cut-out mode before the loading screen (given back at hide), -1: not changed */
	private int cutoutBefore = -1;
	private boolean gone;
	private final long shownAt = SystemClock.uptimeMillis();
	/**
	 * (owner 2026-12-21 17:34 «Енгіз», prototype loading-standard.html) when the player pressed «Играть»: the library
	 * showed this screen at once and the game screen goes on with it (no entrance again, the percentage where it was);
	 * the screen stays at least {@link #MIN_MS} from the press
	 */
	private long startedAt = shownAt;
	/** the game screen carries on the library's screen (it was already up when its window came) */
	private boolean continued;
	/** the press this screen carries on from (0: none), applied once the views exist */
	private long carryOnAt;
	private boolean hidePending;
	/** the least time from «Играть» to the screen going (a fast game no longer only flashes it) */
	public static final long MIN_MS = 1500;
	/** a press older than this is not the one this screen belongs to */
	private static final long MARK_MS = 20_000;
	private static final String MARK = "mb_launch_mark";

	/** Notes the press of «Играть» (uptime: the same clock in every process) for the game's own screen. */
	public static void markLaunch(Context c, Platform p, String title, String gameId) {
		try (java.io.Writer w = new java.io.FileWriter(new java.io.File(c.getFilesDir(), MARK))) {
			w.write(SystemClock.uptimeMillis() + "\n" + (p != null ? p.name() : "") + "\n" + (title != null ? title.replace('\n', ' ') : "")
					+ "\n" + (gameId != null ? gameId : "") + "\n");
		} catch (java.io.IOException | RuntimeException e) {
			Log.w(TAG, "mark", e);
		}
	}

	/** the last press of «Играть» if recent: [uptime, platform, title, game id], else null */
	@androidx.annotation.Nullable
	public static String[] launchMark(Context c) {
		java.io.File f = new java.io.File(c.getFilesDir(), MARK);
		if (!f.isFile()) return null;
		try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f))) {
			String[] m = {r.readLine(), r.readLine(), r.readLine(), r.readLine()};
			if (m[0] == null) return null;
			long at = Long.parseLong(m[0].trim());
			long age = SystemClock.uptimeMillis() - at;
			return age >= 0 && age < MARK_MS ? m : null;
		} catch (java.io.IOException | RuntimeException e) {
			return null;
		}
	}

	/**
	 * The game screen goes on with the library's screen: no entrance (the picture, the lines, the cover already in
	 * place), the step «engine» and the percentage the library's screen had reached meanwhile.
	 */
	private void carryOn(long pressedAt) {
		continued = true;
		startedAt = pressedAt;
		step = Math.max(step, 1);
		cap = Math.max(cap, CAP[1]);
		// the library's screen ran towards the «engine» cap at 2.2 % of the rest per frame (60 fps)
		double frames = Math.max(0, SystemClock.uptimeMillis() - pressedAt) / 16.667;
		progress = (float) (CAP[1] * (1 - Math.pow(1 - 0.022, frames)));
		for (View v : new View[]{backdrop, glow, corner}) {
			v.animate().cancel();
		}
		backdrop.setAlpha(1f);
		glow.setAlpha(0.55f);
		corner.setAlpha(1f);
		for (int i = 0; i < text.getChildCount(); i++) {
			View line = text.getChildAt(i);
			line.animate().cancel();
			line.setAlpha(1f);
			line.setTranslationY(0f);
		}
		show();
	}

	/** the game this screen loads; Safe Mode notes the start and its first picture (FEATURE-37) */
	private String trackedGame;

	/** the views whose place depends on the orientation (arranged again when the screen turns) */
	private final LinearLayout box, text, stepRow;
	private final TextView name;
	/** the rest that arrange() sizes (from the screen height, as the prototype does) */
	private TextView system, sub, sign;
	private LinearLayout pctRow, corner;
	private View tip, barGlow, shine, flash, shadeSide, shadeLow;
	private ImageView cardImage;
	private GlowDot chipDot;
	/** where the library's cover was on the screen when «Играть» was pressed (null: not known) */
	private int[] coverFrom;
	private boolean arranged;

	/**
	 * (owner, 2026-12-13 16:01: «размерлері кешегі прототиптің размерімен») the prototype emuvo-loading (artifact
	 * 0053e0c2) as it is: sizes in parts of the screen's height, the cover from 7 % of the width and 19 % of the height,
	 * the text from 47 % (to 6 % from the right) and 14 %, the ring 4 % from the right and 6 % from the bottom.
	 */
	private void arrange(boolean portrait) {
		arranged = portrait;
		int w = root.getWidth() > 0 ? root.getWidth() : activity.getResources().getDisplayMetrics().widthPixels;
		int h = root.getHeight() > 0 ? root.getHeight() : activity.getResources().getDisplayMetrics().heightPixels;
		float u = Math.min(w, h) / 100f; // one prototype unit: 1 % of the screen's height
		box.setOrientation(portrait ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
		box.setGravity(portrait ? Gravity.CENTER : Gravity.TOP | Gravity.START);
		int size = Math.round(62 * u);
		float ar = coverAspect > 0 ? Math.max(0.5f, Math.min(2f, coverAspect)) : 1f;
		int cw = ar >= 1f ? size : Math.round(size * ar), ch = ar >= 1f ? Math.round(size / ar) : size;
		LinearLayout.LayoutParams artLp = (LinearLayout.LayoutParams) card.getLayoutParams();
		artLp.width = cw;
		artLp.height = ch;
		LinearLayout.LayoutParams textLp = (LinearLayout.LayoutParams) text.getLayoutParams();
		int textW;
		if (portrait) {
			box.setPadding(Math.round(6 * u), 0, Math.round(6 * u), Math.round(10 * u));
			artLp.setMargins(0, 0, 0, Math.round(5 * u));
			textW = Math.round(w - 12 * u);
			textLp.setMargins(0, 0, 0, 0);
		} else {
			// the square the cover sits in: left 7 % of the width, top 19 % of the height
			int sqLeft = Math.round(0.07f * w), sqTop = Math.round(0.19f * h);
			int textLeft = Math.round(0.47f * w), textTop = Math.round(0.14f * h);
			box.setPadding(0, 0, 0, 0);
			artLp.setMargins(sqLeft + (size - cw) / 2, sqTop + (size - ch) / 2, 0, 0);
			textW = Math.round(w * 0.94f - textLeft);
			textLp.setMargins(textLeft - (sqLeft + (size - cw) / 2 + cw), textTop, 0, 0);
		}
		textLp.width = textW;
		card.setLayoutParams(artLp);
		text.setLayoutParams(textLp);
		if (card.getBackground() instanceof GradientDrawable) ((GradientDrawable) card.getBackground()).setCornerRadius(2.8f * u);
		// the cover's shadow 0 3u 8u rgba(0,0,0,.6)
		card.setElevation(5f * u);
		// no cover: the Emuvo mark 40 % wide in the middle
		if (coverAspect <= 0) {
			int pad = Math.round(cw * 0.3f);
			cardImage.setPadding(pad, pad, pad, pad);
		}
		// the shine: a band of light the cover's size, passing over it
		ViewGroup.LayoutParams sl = shine.getLayoutParams();
		sl.width = cw;
		sl.height = ch;
		shine.setLayoutParams(sl);
		FrameLayout.LayoutParams gl = (FrameLayout.LayoutParams) glow.getLayoutParams();
		gl.width = gl.height = Math.round(size * 1.2f);
		glow.setLayoutParams(gl);
		if (android.os.Build.VERSION.SDK_INT >= 31) {
			glow.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(6f * u, 6f * u, android.graphics.Shader.TileMode.DECAL));
		} else if (glow.getBackground() instanceof GradientDrawable) {
			((GradientDrawable) glow.getBackground()).setGradientRadius(size * 0.6f + 6f * u);
		}
		text.setGravity(portrait ? Gravity.CENTER_HORIZONTAL : Gravity.START);
		// the chip: 2.3 units, spaced .22, padding .9 / 1.8, the dot 1.2
		px(system, 2.3f * u);
		chipDot.size(Math.round(1.2f * u), 1.5f / 1.2f);
		system.setCompoundDrawablesRelativeWithIntrinsicBounds(chipDot, null, null, null);
		system.setPadding(Math.round(1.8f * u), Math.round(.9f * u), Math.round(1.8f * u), Math.round(.9f * u));
		system.setCompoundDrawablePadding(Math.round(1f * u));
		if (system.getBackground() instanceof GradientDrawable) ((GradientDrawable) system.getBackground()).setCornerRadius(3f * u);
		// the name: 7.4 units, 2.4 above, 1.4 below
		px(name, 7.4f * u);
		// line-height 1.02; text-shadow 0 .6u 3u rgba(0,0,0,.5) (a CSS blur of 3u is a shadow radius of about 2.6u)
		if (android.os.Build.VERSION.SDK_INT >= 28) name.setLineHeight(Math.round(7.4f * u * 1.02f));
		else name.setLineSpacing(0f, 0.87f);
		name.setShadowLayer(2.6f * u, 0, 0.6f * u, 0x80000000);
		name.setGravity(portrait ? Gravity.CENTER_HORIZONTAL : Gravity.START);
		((LinearLayout.LayoutParams) name.getLayoutParams()).topMargin = Math.round(2.4f * u);
		if (sub != null) {
			px(sub, 2.9f * u);
			((LinearLayout.LayoutParams) sub.getLayoutParams()).topMargin = Math.round(1.4f * u);
		}
		// the steps block 4.5 below; the number 9, «%» 3.6, the state 3.2 (1.6 apart), 1.6 above the bar
		((LinearLayout.LayoutParams) pctRow.getLayoutParams()).topMargin = Math.round(4.5f * u);
		px(percent, 9f * u);
		px(sign, 3.6f * u);
		px(status, 3.2f * u);
		// gap 1.2 between the three, «%» pulled back .6, the state 1.6 further
		((LinearLayout.LayoutParams) sign.getLayoutParams()).leftMargin = Math.round(0.6f * u);
		((LinearLayout.LayoutParams) status.getLayoutParams()).leftMargin = Math.round(2.8f * u);
		LinearLayout.LayoutParams trackLp = (LinearLayout.LayoutParams) track.getLayoutParams();
		trackLp.width = textW;
		trackLp.height = Math.round(1.6f * u);
		trackLp.topMargin = Math.round(1.6f * u);
		track.setLayoutParams(trackLp);
		if (track.getBackground() instanceof GradientDrawable) ((GradientDrawable) track.getBackground()).setCornerRadius(1f * u);
		if (fill.getBackground() instanceof GradientDrawable) ((GradientDrawable) fill.getBackground()).setCornerRadius(1f * u);
		FrameLayout.LayoutParams bg = (FrameLayout.LayoutParams) barGlow.getLayoutParams();
		bg.width = Math.round(2f * u);
		barGlow.setLayoutParams(bg);
		FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) tip.getLayoutParams();
		tl.width = Math.round(3f * u);
		tl.height = Math.round(2.7f * u);
		tip.setLayoutParams(tl);
		if (tip.getBackground() instanceof GradientDrawable) ((GradientDrawable) tip.getBackground()).setGradientRadius(1.5f * u);
		// the four steps: 2.5 units, 2 below the bar, the dot 1.3 with a .25 ring, 1 apart
		LinearLayout.LayoutParams rowLp = (LinearLayout.LayoutParams) stepRow.getLayoutParams();
		rowLp.width = textW;
		rowLp.topMargin = Math.round(2f * u);
		stepRow.setLayoutParams(rowLp);
		for (TextView t : steps) {
			px(t, 2.5f * u);
			t.setCompoundDrawablePadding(Math.round(1f * u));
		}
		unit = u;
		step(step);
		// the corner: the ring 8 units, the state 2.6, 1.6 apart, 4 % from the right, 6 % from the bottom
		ViewGroup.LayoutParams rl = ring.getLayoutParams();
		rl.width = rl.height = Math.round(8f * u);
		ring.setLayoutParams(rl);
		px(cornerText, 2.6f * u);
		((LinearLayout.LayoutParams) cornerText.getLayoutParams()).leftMargin = Math.round(1.6f * u);
		FrameLayout.LayoutParams cl = (FrameLayout.LayoutParams) corner.getLayoutParams();
		cl.setMargins(0, 0, Math.round(0.04f * w), Math.round(0.06f * h));
		corner.setLayoutParams(cl);
		((Ring) ring).unit(u);
		// the glow follows the cover once laid out
		root.post(this::placeGlow);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "loading screen layout " + (portrait ? "portrait" : "landscape"));
	}

	/** one prototype unit in pixels (set by arrange) */
	private float unit;
	/** the running step's dot, which pulses as in the prototype */
	private GlowDot nowDot;
	private int nowDotSize;
	private TextView nowStep;

	private static void px(TextView t, float px) {
		t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
	}

	private void placeGlow() {
		if (gone || card.getWidth() == 0) return;
		int[] c = new int[2], r = new int[2];
		card.getLocationInWindow(c);
		root.getLocationInWindow(r);
		glow.setTranslationX(c[0] - r[0] + card.getWidth() / 2f - glow.getLayoutParams().width / 2f);
		glow.setTranslationY(c[1] - r[1] + card.getHeight() / 2f - glow.getLayoutParams().height / 2f);
	}

	private LoadingScreen(Activity a, Platform p, String title, String gameId, Bitmap coverGiven, String statsKey) {
		activity = a;
		float d = a.getResources().getDisplayMetrics().density;
		boolean portrait = a.getResources().getConfiguration().orientation
				== android.content.res.Configuration.ORIENTATION_PORTRAIT;
		root = new FrameLayout(a);
		root.setBackgroundColor(BASE);
		root.setClickable(true); // touches do not reach the engine below while it starts
		root.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
		root.setClipChildren(false);

		Bitmap cover = coverGiven != null ? coverGiven : coverBitmap(a, gameId);
		if (cover != null && cover.getHeight() > 0) coverAspect = cover.getWidth() / (float) cover.getHeight();
		int tone = cover != null ? tone(cover) : ACCENT;

		// 1. the game's picture over the whole screen, blurred, brighter colours, slowly moving
		backdrop = new ImageView(a);
		backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
		if (cover != null) {
			if (android.os.Build.VERSION.SDK_INT >= 31) {
				backdrop.setImageBitmap(cover);
				// the prototype's blur: 3.2 % of the screen's height (the picture stays recognisable)
				float blur = Math.min(a.getResources().getDisplayMetrics().widthPixels, a.getResources().getDisplayMetrics().heightPixels) * 0.032f;
				backdrop.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(blur, blur,
						android.graphics.Shader.TileMode.CLAMP));
			} else {
				// before Android 12: a tiny copy, scaled up with filtering, is a soft blur at no cost
				backdrop.setImageBitmap(Bitmap.createScaledBitmap(cover, 40, Math.max(1, 40 * cover.getHeight() / Math.max(1, cover.getWidth())), true));
			}
			ColorMatrix cm = new ColorMatrix();
			cm.setSaturation(1.4f);
			ColorMatrix dark = new ColorMatrix();
			dark.setScale(0.8f, 0.8f, 0.8f, 1f);
			cm.postConcat(dark);
			backdrop.setColorFilter(new ColorMatrixColorFilter(cm));
		} else {
			// the prototype's game without a cover: #16264a under the same filter (saturate 1.4, brightness .8)
			backdrop.setBackgroundColor(0xFF121E3B);
		}
		backdrop.setScaleX(ART * 1.08f);
		backdrop.setScaleY(ART * 1.08f);
		backdrop.setAlpha(0f);
		root.addView(backdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		// 2. darker towards the text (right) and the bottom
		// (the prototype: linear-gradient(90deg, .15 0 %, .1 35 %, .72 100 %) and (0deg, .85 0 %, 0 45 %))
		shadeSide = new Shade(a, true, new int[]{0x26040818, 0x1A040818, 0xB8040818}, new float[]{0f, 0.35f, 1f});
		root.addView(shadeSide, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		shadeLow = new Shade(a, false, new int[]{0xD9040818, 0x00040818}, new float[]{0f, 0.45f});
		root.addView(shadeLow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		// 3. dust of light
		dust = new Dust(a, d);
		dust.setAlpha(0.7f); // the prototype's canvas opacity
		root.addView(dust, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		// 4. a glow of the cover's own colour behind it
		// (the prototype: a disc of the game's colour, filter: blur(6 units), opacity .55)
		glow = new View(a);
		GradientDrawable g = new GradientDrawable();
		if (android.os.Build.VERSION.SDK_INT >= 31) {
			g.setShape(GradientDrawable.OVAL);
			g.setColor(tone | 0xFF000000);
		} else {
			// before Android 12: the blurred disc drawn as its own soft gradient
			g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
			g.setColors(new int[]{tone | 0xFF000000, tone | 0xFF000000, (tone & 0x00FFFFFF) | 0x80000000, tone & 0x00FFFFFF});
		}
		glow.setBackground(g);
		glow.setAlpha(0f);
		root.addView(glow, new FrameLayout.LayoutParams(0, 0));

		box = new LinearLayout(a);
		box.setGravity(Gravity.CENTER);
		box.setClipChildren(false);

		// 5. the cover
		FrameLayout cf = picture(a, cover, d);
		card = cf;
		cardImage = (ImageView) cf.getChildAt(0);
		shine = cf.getChildAt(1);
		box.addView(card, new LinearLayout.LayoutParams(0, 0));

		text = new LinearLayout(a);
		text.setOrientation(LinearLayout.VERTICAL);
		text.setClipChildren(false);
		text.setClipToPadding(false);

		system = label(a, p != null ? p.title.toUpperCase(java.util.Locale.ROOT) : "", 10, INK2, false);
		system.setLetterSpacing(0.22f);
		GradientDrawable chip = new GradientDrawable();
		chip.setColor(0x14FFFFFF);
		chip.setStroke((int) Math.max(1, d), 0x1FFFFFFF);
		chip.setCornerRadius(20 * d);
		system.setBackground(chip);
		system.setPadding((int) (10 * d), (int) (4 * d), (int) (10 * d), (int) (4 * d));
		system.setCompoundDrawablePadding((int) (8 * d));
		chipDot = new GlowDot(ACCENT, 0, ACCENT, (int) (6 * d), 1.25f);
		system.setCompoundDrawablesRelativeWithIntrinsicBounds(chipDot, null, null, null);
		text.addView(system, wrap());

		name = label(a, title != null ? title : "", 25, INK, true);
		name.setMaxLines(2);
		name.setEllipsize(android.text.TextUtils.TruncateAt.END);
		name.setLetterSpacing(-0.01f);
		name.setIncludeFontPadding(false);
		LinearLayout.LayoutParams nameLp = wrap();
		nameLp.topMargin = (int) (10 * d);
		text.addView(name, nameLp);

		// when the game was played last and how long in all, or «Новая игра» (as the prototype)
		String last = lastPlayed(a, statsKey != null ? statsKey : gameId != null ? PlayClock.consoleKey(gameId) : null);
		if (last != null) {
			sub = label(a, last, 11, INK2, false);
			sub.setSingleLine(true);
			LinearLayout.LayoutParams subLp = wrap();
			subLp.topMargin = (int) (4 * d);
			text.addView(sub, subLp);
		}

		// the large percentage, and what is being done beside it
		pctRow = new LinearLayout(a);
		pctRow.setBaselineAligned(true); // the prototype: align-items: baseline
		percent = label(a, "0", 30, INK, true);
		percent.setFontFeatureSettings("tnum");
		percent.setIncludeFontPadding(false);
		pctRow.addView(percent, wrap());
		sign = label(a, "%", 12, INK2, false);
		LinearLayout.LayoutParams signLp = wrap();
		signLp.leftMargin = (int) (2 * d);
		pctRow.addView(sign, signLp);
		status = label(a, a.getString(R.string.mb_ld_s_file), 12, INK, false);
		status.setMaxLines(1);
		status.setEllipsize(android.text.TextUtils.TruncateAt.END);
		LinearLayout.LayoutParams statusLp = wrap();
		statusLp.leftMargin = (int) (10 * d);
		pctRow.addView(status, statusLp);
		LinearLayout.LayoutParams pctLp = wrap();
		pctLp.topMargin = (int) (18 * d);
		text.addView(pctRow, pctLp);

		// the glowing bar
		track = new FrameLayout(a);
		GradientDrawable trackBg = new GradientDrawable();
		trackBg.setColor(0x24FFFFFF);
		trackBg.setCornerRadius(4 * d);
		track.setBackground(trackBg);
		track.setClipToOutline(true);
		fill = new View(a);
		GradientDrawable fillBg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF6F8CFF, 0xFFB7C8FF});
		fillBg.setCornerRadius(4 * d);
		fill.setBackground(fillBg);
		fill.setPivotX(0f);
		fill.setScaleX(0f);
		track.addView(fill, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		// the soft light at the bar's moving end (the prototype's .bar b::after)
		tip = new View(a);
		GradientDrawable tipBg = new GradientDrawable();
		tipBg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
		tipBg.setColors(new int[]{0xE6FFFFFF, 0x00FFFFFF});
		tip.setBackground(tipBg);
		track.addView(tip, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER_VERTICAL));
		// the fill's own glow (box-shadow 0 0 2 units, seen inside the bar only): beyond its end, fading
		barGlow = new View(a);
		barGlow.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xCC8CAAFF, 0x008CAAFF}));
		track.addView(barGlow, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
		LinearLayout.LayoutParams trackLp = new LinearLayout.LayoutParams(0, (int) (6 * d));
		trackLp.topMargin = (int) (8 * d);
		text.addView(track, trackLp);

		stepRow = new LinearLayout(a);
		stepRow.setOrientation(LinearLayout.HORIZONTAL);
		stepRow.setClipChildren(false);
		stepRow.setClipToPadding(false);
		stepRow.setGravity(Gravity.CENTER_VERTICAL);
		// (owner, 2026-12-13 15:42: «қисық», «жазулар бір бірінің астына түсіп жатыр», a stray circle at the bar's end)
		// each step on one line with its dot right before it; the free space goes between the steps, not into them
		for (int i = 0; i < 4; i++) {
			if (i > 0) {
				View gap = new View(a);
				stepRow.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
				if (i == SAVE) saveGap = gap;
			}
			steps[i] = label(a, "", 10, DIM, false);
			steps[i].setTag(a.getString(STEP_NAMES[i]));
			steps[i].setSingleLine(true);
			steps[i].setGravity(Gravity.CENTER_VERTICAL);
			steps[i].setCompoundDrawablePadding((int) (6 * d));
			stepRow.addView(steps[i], wrap());
		}
		steps[SAVE].setVisibility(View.GONE);
		saveGap.setVisibility(View.GONE);
		LinearLayout.LayoutParams stepLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
		stepLp.topMargin = (int) (9 * d);
		text.addView(stepRow, stepLp);
		box.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));

		// 6. bottom right: the turning ring with the Emuvo mark and what is being done now (as the prototype)
		corner = new LinearLayout(a);
		corner.setGravity(Gravity.CENTER_VERTICAL);
		ring = new Ring(a, d);
		corner.addView(ring, new LinearLayout.LayoutParams((int) (32 * d), (int) (32 * d)));
		cornerText = label(a, a.getString(R.string.mb_ld_s_file), 11, INK2, false);
		cornerText.setSingleLine(true);
		LinearLayout.LayoutParams ctLp = wrap();
		ctLp.leftMargin = (int) (10 * d);
		corner.addView(cornerText, ctLp);
		FrameLayout.LayoutParams cornerLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
		cornerLp.setMargins(0, 0, (int) (28 * d), (int) (20 * d));
		root.addView(corner, cornerLp);

		// 7. the soft white flash when the game comes (the prototype's .flash)
		flash = new View(a);
		flash.setBackgroundColor(0xFFFFFFFF);
		flash.setAlpha(0f);
		root.addView(flash, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		coverFrom = CoverFrom.take(a);
		arrange(portrait);
		root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			int w = r - l, h = b - t;
			if (w <= 0 || h <= 0) return;
			boolean nowPortrait = h > w;
			// the sizes are parts of the screen: arranged again when the screen's size or side changes
			if (nowPortrait != arranged || w != or - ol || h != ob - ot) v.post(() -> arrange(nowPortrait));
			else v.post(this::placeGlow);
		});

		// coming in, as the prototype: the picture fades up (.7 s after .15 s), the glow (1 s after .4 s, to .55), the
		// cover flies from its place in the library (.75 s) and a light passes over it (1.6 s after .5 s), the lines
		// of text rise one after another (.6 s after .45 / .55 / .7 / .85 s), the corner last (.6 s after 1 s)
		backdrop.animate().alpha(1f).setStartDelay(Motion.ms(a, 150)).setDuration(Motion.ms(a, 700)).start();
		glow.animate().alpha(0.55f).setStartDelay(Motion.ms(a, 400)).setDuration(Motion.ms(a, 1000)).start();
		root.post(this::flyIn);
		int[] delays = {450, 550, 700, 850};
		int li = 0;
		for (int i = 0; i < text.getChildCount(); i++) {
			View line = text.getChildAt(i);
			// the steps block (the number, the bar and the steps) is one line of the prototype
			int dl = line == track || line == stepRow ? delays[3] : delays[Math.min(li++, 3)];
			if (line == pctRow) dl = delays[3];
			line.setAlpha(0f);
			line.setTranslationY(2 * unitGuess(a));
			line.animate().alpha(1f).translationY(0f).setStartDelay(Motion.ms(a, dl)).setDuration(Motion.ms(a, 600))
					.setInterpolator(PROTO_EASE).start();
		}
		corner.setAlpha(0f);
		corner.animate().alpha(1f).setStartDelay(Motion.ms(a, 1000)).setDuration(Motion.ms(a, 600)).start();
		// (2026-12-21) the game's screen after the library's: carried on, not shown again from nothing
		if (MbApplication.isGameProcess(a)) {
			String[] mark = launchMark(a);
			if (mark != null && (gameId == null || mark[3] == null || mark[3].isEmpty() || gameId.equals(mark[3].trim()))) {
				try {
					carryOnAt = Long.parseLong(mark[0].trim());
				} catch (NumberFormatException ignored) {
				}
			}
		}

		// one clock for everything that moves: the slow drift of the picture, the percentage, the ring, the dust
		anim = ValueAnimator.ofFloat(0f, 1f);
		anim.setDuration(1000);
		anim.setRepeatCount(ValueAnimator.INFINITE);
		final long t0 = SystemClock.uptimeMillis();
		final boolean motion = Motion.on(a); // AN-02: animations off — the percentage still counts, nothing drifts
		anim.addUpdateListener(va -> {
			if (gone) return;
			long now = SystemClock.uptimeMillis() - t0;
			// the percentage runs towards the cap of the step it is in, slower the closer it gets
			progress += (cap - progress) * 0.022f;
			percent.setText(String.valueOf(Math.round(progress)));
			fill.setScaleX(progress / 100f);
			tip.setTranslationX(track.getWidth() * progress / 100f - tip.getWidth());
			barGlow.setTranslationX(track.getWidth() * progress / 100f);
			if (!motion) return;
			double k = (now % 28_000) / 28_000.0, wave = 0.5 - 0.5 * Math.cos(k * 2 * Math.PI);
			// the prototype's slow drift: 1.08 → 1.18 and 2 % left, 1.5 % up, 14 s each way
			float sc = (float) (ART * (1.08 + 0.10 * wave));
			backdrop.setScaleX(sc);
			backdrop.setScaleY(sc);
			backdrop.setTranslationX((float) (-0.02 * wave * root.getWidth()));
			backdrop.setTranslationY((float) (-0.015 * wave * root.getHeight()));
			ring.setRotation((now % 1100) * 360f / 1100f);
			if (nowDot != null && step < 3) {
				// grows to 1.35 and back once a second, round its own middle
				float pulse = (float) (1 + 0.35 * (0.5 - 0.5 * Math.cos((now % 1000) / 1000.0 * 2 * Math.PI)));
				int e = Math.round(nowDotSize * (pulse - 1) / 2);
				nowDot.setBounds(-e, -e, nowDotSize + e, nowDotSize + e);
				nowStep.invalidate();
			}
			dust.step();
		});
		anim.start();
		if (carryOnAt > 0) carryOn(carryOnAt);

		step(0);
		fillCutout(a);
	}

	/**
	 * Shows the loading screen over the activity's content (call after setContentView / the
	 * engine's own views). Returns it, to {@link #hide} at the first frame.
	 */
	/**
	 * (owner, 2026-12-13 16:46) the same loading screen for a Java game: its own icon as the cover (none: the Emuvo
	 * mark), its statistics under the library's key («j:<folder>»). Shown over the game screen until the game draws
	 * its first picture or shows its first screen.
	 */
	public static LoadingScreen showJava(Activity a, String title, Bitmap icon, String statsKey) {
		try {
			LoadingScreen s = new LoadingScreen(a, Platform.JAVA, title, null, icon, statsKey);
			a.addContentView(s.root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
			s.root.setTranslationZ(10000f);
			s.root.setElevation(10000f);
			new Handler(Looper.getMainLooper()).postDelayed(s.timeout, MAX_MS);
			if (BuildConfig.DEBUG) Log.d("MBTEST", "loading screen shown JAVA");
			return s;
		} catch (RuntimeException e) {
			Log.w(TAG, "showJava", e);
			return null;
		}
	}

	public static LoadingScreen show(Activity a, Platform p, String title, String gameId) {
		try {
			LoadingScreen s = new LoadingScreen(a, p, title, gameId, null, null);
			a.addContentView(s.root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
			// above everything the game screen adds after it (its buttons, ⋮, the battery line):
			// drawn and touched first by its height, whatever the order of the views
			s.root.setTranslationZ(10000f);
			s.root.setElevation(10000f);
			new Handler(Looper.getMainLooper()).postDelayed(s.timeout, MAX_MS);
			// the game screens' processes only (not the library's copy screen)
			if (gameId != null && MbApplication.isGameProcess(a)) {
				s.trackedGame = gameId;
				SafeMode.started(a, gameId);
			}
			if (BuildConfig.DEBUG) Log.d("MBTEST", "loading screen shown " + (p != null ? p.name() : ""));
			return s;
		} catch (RuntimeException e) {
			Log.w(TAG, "show", e);
			return null;
		}
	}

	/** No safety limit: the caller hides the screen itself (a long copy that shows its progress). */
	public void noTimeout() {
		new Handler(Looper.getMainLooper()).removeCallbacks(timeout);
	}

	/**
	 * Step 0 file, 1 emulator, 2 the game has booted (its first picture comes), 3 all done: earlier steps are done,
	 * this one runs.
	 */
	public void step(int n) {
		activity.runOnUiThread(() -> {
			step = Math.max(step, Math.max(0, Math.min(3, n)));
			if (step >= 3) saving = false;
			show();
		});
	}

	/**
	 * The game screen is loading the game's resume point now (it exists and is being read): «Сохранение» appears and
	 * runs until the game's first picture. Called only where that really happens.
	 */
	public void saveStep() {
		activity.runOnUiThread(() -> {
			if (gone || step >= 3) return;
			saving = true;
			saveShown = true;
			show();
		});
	}

	private void show() {
		cap = Math.max(cap, CAP[Math.min(step, 2)]);
		if (step >= 3) cap = 100f;
		float d = activity.getResources().getDisplayMetrics().density;
		steps[SAVE].setVisibility(saveShown ? View.VISIBLE : View.GONE);
		saveGap.setVisibility(saveShown ? View.VISIBLE : View.GONE);
		// the running item: 0 file, 1 emulator, 2 the save (only while it loads), 3 the game; 4: all done
		int running = step >= 3 ? 4 : saving ? SAVE : step >= 2 ? 3 : step;
		int stateRes = running == 0 ? R.string.mb_ld_s_file : running == 1 ? R.string.mb_ld_s_engine
				: running == SAVE ? R.string.mb_ld_s_save : running == 3 ? R.string.mb_ld_s_game : R.string.mb_ld_s_done;
		String state = activity.getString(stateRes);
		status.setText(state);
		cornerText.setText(state);
		nowDot = null;
		for (int i = 0; i < 4; i++) {
			steps[i].setText(String.valueOf(steps[i].getTag()));
			boolean done = i < running, now = i == running;
			steps[i].setTextColor(done ? INK2 : now ? INK : DIM);
			int ds = Math.round((unit > 0 ? 1.3f * unit : 7 * d));
			int ring = Math.max(1, Math.round(unit > 0 ? .25f * unit : 1.6f * d));
			// (the prototype: done — filled; running — accent ring with a 1.4-unit glow, pulsing; to come — dim ring)
			GlowDot dot = done ? new GlowDot(ACCENT, 0, 0, ds, 0f)
					: now ? new GlowDot(0, ring, ACCENT, ds, unit > 0 ? 1.4f * unit / ds : 1f)
					: new GlowDot(0, ring, DIM, ds, 0f);
			if (now) { nowDot = dot; nowDotSize = ds; nowStep = steps[i]; }
			steps[i].setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
		}
	}

	/** Another status line ("Preparing shaders: 62%"), from any thread. */
	public void status(String text) {
		activity.runOnUiThread(() -> {
			if (!gone) status.setText(text);
		});
	}

	/** Fades out and removes the screen; safe to call more than once and from any thread. */
	public void hide() {
		long since = SystemClock.uptimeMillis() - startedAt;
		if (!hidePending && since < MIN_MS && !gone) {
			// shown at least MIN_MS from «Играть»: the bar fills on, then the screen goes
			hidePending = true;
			activity.runOnUiThread(() -> {
				cap = 100f;
				root.postDelayed(this::hide, MIN_MS - since);
			});
			return;
		}
		if (trackedGame != null) {
			SafeMode.ok(activity, trackedGame);
			trackedGame = null;
		}
		activity.runOnUiThread(() -> {
			if (gone) return;
			gone = true;
			if (BuildConfig.DEBUG) {
				Log.d("MBTEST", "loading screen hidden after " + (SystemClock.uptimeMillis() - shownAt) + " ms");
			}
			step = 3;
			saving = false;
			show();
			cap = 100f;
			progress = 100f;
			percent.setText("100");
			fill.setScaleX(1f);
			root.setClickable(false);
			// as the prototype: the cover grows over the whole screen and fades (.75 s), a soft white flash (.7 s,
			// .55 at 30 %), the game shows through as everything else fades (.9 s), the screen goes at 1.1 s
			long fly = Motion.ms(activity, 750), fade = Motion.ms(activity, 900), end = Motion.ms(activity, 1100);
			float rw = root.getWidth(), rh = root.getHeight(), cw = card.getWidth(), ch = card.getHeight();
			if (cw > 0 && ch > 0 && rw > 0) {
				int[] c = new int[2], r = new int[2];
				card.getLocationInWindow(c);
				root.getLocationInWindow(r);
				card.setPivotX(0f);
				card.setPivotY(0f);
				card.animate().translationX(card.getTranslationX() - (c[0] - r[0])).translationY(card.getTranslationY() - (c[1] - r[1]))
						.scaleX(rw / cw).scaleY(rh / ch).alpha(0f).setDuration(fly).setInterpolator(PROTO_FLY).start();
			}
			flash.animate().alpha(0.55f).setDuration(Math.round(Motion.ms(activity, 700) * 0.3f)).withEndAction(() ->
					flash.animate().alpha(0f).setDuration(Math.round(Motion.ms(activity, 700) * 0.7f)).start()).start();
			for (int i = 0; i < root.getChildCount(); i++) {
				View v = root.getChildAt(i);
				if (v == flash || v == box) continue;
				v.animate().alpha(0f).setStartDelay(0).setDuration(fade).start();
			}
			text.animate().alpha(0f).setStartDelay(0).setDuration(fade).start();
			root.setBackgroundColor(0);
			root.postDelayed(() -> {
				if (anim != null) anim.cancel();
				restoreCutout();
				ViewGroup parent = (ViewGroup) root.getParent();
				if (parent != null) parent.removeView(root);
				// MASTER-10 test (tools/ci/night2-anim.sh): the end action ran, the screen is gone
				if (BuildConfig.DEBUG) Log.d("MBTEST", "loading screen removed after " + (SystemClock.uptimeMillis() - shownAt) + " ms");
			}, end);
		});
	}

	/** The screen goes away with its activity (made again on rotation): removed, nothing logged. */
	public void dispose() {
		if (trackedGame != null) {
			SafeMode.left(activity, trackedGame);
			trackedGame = null;
		}
		activity.runOnUiThread(() -> {
			if (gone) return;
			gone = true;
			if (anim != null) anim.cancel();
			restoreCutout();
			ViewGroup parent = (ViewGroup) root.getParent();
			if (parent != null) parent.removeView(root);
		});
	}

	/**
	 * The loading screen also covers the strip beside the camera cut-out (owner: a dark vertical
	 * strip at the left edge in landscape). The game screens keep their own mode (their picture and
	 * buttons are laid out for it), so it is given back once the loading screen is gone.
	 */
	private void fillCutout(Activity a) {
		if (android.os.Build.VERSION.SDK_INT < 28) return;
		try {
			android.view.WindowManager.LayoutParams wl = a.getWindow().getAttributes();
			// FP06 PRE-FIX §09: the window may already cover the strip (SystemBars gives every screen that mode when
			// it is made); the watch below is still needed: Dolphin sets its own mode («never») in onResume, while
			// the loading screen is up, and the strip by the camera came back black (owner's phone, GameCube/Wii)
			cutoutBefore = wl.layoutInDisplayCutoutMode;
			wl.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
			a.getWindow().setAttributes(wl);
			// a game screen that sets its own mode while it starts (Dolphin in onResume): that
			// mode is the one given back, the loading screen keeps the strip covered meanwhile
			keepCutout = this::keepCutout;
			root.getViewTreeObserver().addOnGlobalLayoutListener(keepCutout);
		} catch (RuntimeException e) {
			Log.w(TAG, "cutout", e);
		}
	}

	/** made in fillCutout (a field initializer could not use {@code activity}, set in the constructor) */
	private android.view.ViewTreeObserver.OnGlobalLayoutListener keepCutout;

	private void keepCutout() {
		// (lint NewApi, night 6: registered by fillCutout on Android 9+ only; said here too)
		if (android.os.Build.VERSION.SDK_INT < 28) return;
		if (gone || cutoutBefore < 0) return;
		android.view.WindowManager.LayoutParams wl = activity.getWindow().getAttributes();
		int mode = wl.layoutInDisplayCutoutMode;
		if (mode == android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) return;
		cutoutBefore = mode;
		wl.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		activity.getWindow().setAttributes(wl);
	}


	// (lint WrongConstant, night 6: cutoutBefore is the window's own earlier value of this same field)
	@android.annotation.SuppressLint("WrongConstant")
	private void restoreCutout() {
		if (cutoutBefore < 0 || android.os.Build.VERSION.SDK_INT < 28) return;
		try {
			if (keepCutout != null) root.getViewTreeObserver().removeOnGlobalLayoutListener(keepCutout);
			android.view.WindowManager.LayoutParams wl = activity.getWindow().getAttributes();
			// the game screen chose another mode meanwhile (Dolphin's own setting): it stays
			if (wl.layoutInDisplayCutoutMode == android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
				wl.layoutInDisplayCutoutMode = cutoutBefore;
				activity.getWindow().setAttributes(wl);
			}
		} catch (RuntimeException e) {
			Log.w(TAG, "cutout", e);
		}
		cutoutBefore = -1;
	}

	public boolean isShowing() {
		return !gone;
	}

	// ------------------------------------------------------------------ parts

	/** The game's cover (the library's: cover.jpg, else the screen's own picture, else its icon), or null. */
	/**
	 * «Последний раз: вчера · 2 ч 14 мин» from the library's statistics (files/mb_stats: the start before this one,
	 * written by PlayStats.launched, and the time played), «Новая игра» for a game never played; null when unknown.
	 */
	private static String lastPlayed(Context c, String key) {
		if (key == null) return null;
		try {
			long total = PlayClock.total(c, key), launches = 0, before = 0;
			File f = new File(PlayClock.dir(c), key.replaceAll("[^A-Za-z0-9_.-]", "_") + ".runs");
			if (f.isFile()) {
				try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
					byte[] b = new byte[128];
					int n = in.read(b);
					String[] q = new String(b, 0, Math.max(0, n), java.nio.charset.StandardCharsets.UTF_8).trim().split(" ");
					launches = Long.parseLong(q[0]);
					if (q.length > 2) before = Long.parseLong(q[2]);
				}
			}
			if (before > 0) {
				long now = System.currentTimeMillis();
				String day = String.valueOf(android.text.format.DateUtils.getRelativeTimeSpanString(before, now,
						android.text.format.DateUtils.DAY_IN_MILLIS, 0));
				if (!day.isEmpty()) day = day.substring(0, 1).toLowerCase(java.util.Locale.getDefault()) + day.substring(1);
				long min = total / 60000;
				if (min < 1) return c.getString(R.string.mb_ld_last_day, day);
				String time = min >= 60 ? c.getString(R.string.mb_ld_hm, min / 60, min % 60) : c.getString(R.string.mb_ld_m, min);
				return c.getString(R.string.mb_ld_last, day, time);
			}
			if (launches <= 1 && total < 60000) return c.getString(R.string.mb_ld_new);
		} catch (Exception ignored) {
		}
		return null;
	}

	private static Bitmap coverBitmap(Context c, String gameId) {
		if (gameId == null || gameId.isEmpty() || gameId.contains("/")) return null;
		File dir = new File(c.getFilesDir(), "modern_art/auto/" + gameId);
		for (String n : new String[]{"cover.jpg", CoverSnap.FILE, "icon.png"}) {
			File f = new File(dir, n);
			if (!f.isFile()) continue;
			try {
				BitmapFactory.Options o = new BitmapFactory.Options();
				o.inSampleSize = f.length() > 400_000 ? 2 : 1;
				Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
				if (b != null) return b;
			} catch (RuntimeException | OutOfMemoryError ignored) {
			}
		}
		return null;
	}

	/** The cover's own colour (its average, made bright enough to glow). */
	private static int tone(Bitmap b) {
		try {
			Bitmap one = Bitmap.createScaledBitmap(b, 1, 1, true);
			int c = one.getPixel(0, 0);
			float[] hsv = new float[3];
			android.graphics.Color.colorToHSV(c, hsv);
			hsv[1] = Math.min(1f, hsv[1] * 1.6f + 0.15f);
			hsv[2] = Math.max(0.75f, hsv[2]);
			return android.graphics.Color.HSVToColor(hsv);
		} catch (RuntimeException e) {
			return ACCENT;
		}
	}

	/** The cover in its frame (corners, shadow), with the band of light that passes over it once. */
	private static FrameLayout picture(Context c, Bitmap b, float d) {
		GradientDrawable frame = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF22335F, 0xFF16264A});
		frame.setCornerRadius(16 * d);
		FrameLayout f = new FrameLayout(c);
		f.setBackground(frame);
		f.setClipToOutline(true);
		f.setElevation(18 * d);
		ImageView iv = new ImageView(c);
		if (b != null) {
			iv.setImageBitmap(b);
			iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
		} else {
			// (owner, 2026-12-13) no picture of the game anywhere: the Emuvo mark, as in the library
			iv.setImageResource(R.drawable.mb_loading_mark);
			iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
		}
		f.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		// the prototype's .fly::after: linear-gradient(115deg, transparent 30 %, white .22 45 %, transparent 60 %)
		View shine = new View(c) {
			private final Paint sp = new Paint();

			@Override
			protected void onDraw(Canvas cv) {
				float w = getWidth(), h = getHeight();
				double a = Math.toRadians(115 - 90);
				float dx = (float) Math.cos(a), dy = (float) Math.sin(a), len = Math.abs(w * dx) + Math.abs(h * dy);
				float cx = w / 2, cy = h / 2;
				sp.setShader(new android.graphics.LinearGradient(cx - dx * len / 2, cy - dy * len / 2, cx + dx * len / 2, cy + dy * len / 2,
						new int[]{0x00FFFFFF, 0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF, 0x00FFFFFF}, new float[]{0f, .3f, .45f, .6f, 1f},
						android.graphics.Shader.TileMode.CLAMP));
				cv.drawRect(0, 0, w, h, sp);
			}
		};
		shine.setWillNotDraw(false);
		shine.setVisibility(View.INVISIBLE);
		f.addView(shine, new FrameLayout.LayoutParams(0, 0));
		return f;
	}

	/** cubic-bezier(.2,.8,.2,1) — the prototype's text and cards */
	private static final android.view.animation.Interpolator PROTO_EASE = new android.view.animation.PathInterpolator(0.2f, 0.8f, 0.2f, 1f);
	/** cubic-bezier(.2,.85,.15,1) — the prototype's flying cover */
	private static final android.view.animation.Interpolator PROTO_FLY = new android.view.animation.PathInterpolator(0.2f, 0.85f, 0.15f, 1f);

	/** 1 % of the screen's height before the screen is laid out */
	private static float unitGuess(Context c) {
		android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
		return Math.min(m.widthPixels, m.heightPixels) / 100f;
	}

	/**
	 * The cover comes from where it was in the library (the prototype's .fly: .75 s), or, when that is not known,
	 * grows in its place; then the light passes over it (1.6 s after .5 s).
	 */
	private void flyIn() {
		if (gone) return;
		if (continued) {
			card.setAlpha(1f);
			card.setScaleX(1f);
			card.setScaleY(1f);
			return;
		}
		int cw = card.getWidth(), ch = card.getHeight();
		boolean motion = Motion.on(activity);
		if (cw > 0 && ch > 0 && coverFrom != null && motion) {
			int[] c = new int[2];
			card.getLocationOnScreen(c);
			card.setPivotX(0f);
			card.setPivotY(0f);
			card.setTranslationX(coverFrom[0] - c[0]);
			card.setTranslationY(coverFrom[1] - c[1]);
			card.setScaleX(coverFrom[2] / (float) cw);
			card.setScaleY(coverFrom[3] / (float) ch);
			card.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
					.setDuration(Motion.ms(activity, 750)).setInterpolator(PROTO_FLY).start();
		} else if (motion) {
			card.setScaleX(0.86f);
			card.setScaleY(0.86f);
			card.setAlpha(0f);
			card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(Motion.ms(activity, 750)).setInterpolator(PROTO_FLY).start();
		}
		if (!motion || cw <= 0) return;
		shine.setVisibility(View.VISIBLE);
		shine.setTranslationX(-1.2f * cw);
		shine.animate().translationX(1.2f * cw).setStartDelay(Motion.ms(activity, 500)).setDuration(Motion.ms(activity, 1600))
				.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
				.withEndAction(() -> shine.setVisibility(View.INVISIBLE)).start();
	}

	/** A full-screen gradient with the prototype's colour stops (horizontal: left → right; else bottom → top). */
	private static final class Shade extends View {
		private final Paint sp = new Paint();
		private final boolean across;
		private final int[] colors;
		private final float[] stops;

		Shade(Context c, boolean across, int[] colors, float[] stops) {
			super(c);
			this.across = across;
			this.colors = colors;
			this.stops = stops;
		}

		@Override
		protected void onSizeChanged(int w, int h, int ow, int oh) {
			sp.setShader(across ? new android.graphics.LinearGradient(0, 0, w, 0, colors, stops, android.graphics.Shader.TileMode.CLAMP)
					: new android.graphics.LinearGradient(0, h, 0, 0, colors, stops, android.graphics.Shader.TileMode.CLAMP));
		}

		@Override
		protected void onDraw(Canvas cv) {
			cv.drawRect(0, 0, getWidth(), getHeight(), sp);
		}
	}

	/**
	 * A step's (or the chip's) dot as the prototype draws it: filled or a ring, and a soft glow round it (box-shadow
	 * 0 0 n), drawn beyond its bounds so the text does not move.
	 */
	private static final class GlowDot extends android.graphics.drawable.Drawable {
		private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG), ringP = new Paint(Paint.ANTI_ALIAS_FLAG), glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final int fillColor, ringWidth, glowColor;
		private int size;
		/** the glow's reach, in parts of the dot's size */
		private float glow;

		GlowDot(int fillColor, int ringWidth, int ringOrGlowColor, int size, float glow) {
			this.fillColor = fillColor;
			this.ringWidth = ringWidth;
			this.glowColor = ringOrGlowColor;
			this.size = size;
			this.glow = glow;
			fillP.setColor(fillColor);
			ringP.setStyle(Paint.Style.STROKE);
			ringP.setStrokeWidth(ringWidth);
			ringP.setColor(ringOrGlowColor);
		}

		void size(int px, float glowParts) {
			size = px;
			glow = glowParts;
			setBounds(0, 0, px, px);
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
		public void draw(Canvas cv) {
			android.graphics.Rect b = getBounds();
			float cx = b.exactCenterX(), cy = b.exactCenterY(), r = b.width() / 2f;
			if (glow > 0 && glowColor != 0) {
				float gr = r + glow * size;
				glowP.setShader(new android.graphics.RadialGradient(cx, cy, gr,
						new int[]{glowColor, (glowColor & 0x00FFFFFF) | 0x66000000, glowColor & 0x00FFFFFF},
						new float[]{r / gr, (r + (gr - r) * 0.35f) / gr, 1f}, android.graphics.Shader.TileMode.CLAMP));
				cv.drawCircle(cx, cy, gr, glowP);
			}
			if (fillColor != 0) cv.drawCircle(cx, cy, r, fillP);
			if (ringWidth > 0) cv.drawCircle(cx, cy, r - ringWidth / 2f, ringP);
		}

		@Override
		public void setAlpha(int a) {
		}

		@Override
		public void setColorFilter(android.graphics.ColorFilter cf) {
		}

		@Override
		public int getOpacity() {
			return android.graphics.PixelFormat.TRANSLUCENT;
		}
	}

	/** A ring that turns (drawn here; it is rotated by the screen's clock) with the Emuvo mark inside. */
	/**
	 * The prototype's spinner: a thin ring (0.45 units) whose colour runs once round from nothing to the accent
	 * (a conic gradient), turning; the Emuvo mark still in its middle (56 % of it).
	 */
	private static final class Ring extends View {
		private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final android.graphics.drawable.Drawable mark;
		private float stroke;
		private final RectF oval = new RectF();

		Ring(Context c, float d) {
			super(c);
			stroke = 1.8f * d;
			p.setStyle(Paint.Style.STROKE);
			p.setStrokeWidth(stroke);
			mark = c.getDrawable(R.drawable.mb_loading_mark);
			if (mark != null) mark.setTint(0xFFCFD9FF);
		}

		void unit(float u) {
			stroke = Math.max(1f, 0.45f * u);
			p.setStrokeWidth(stroke);
			invalidate();
		}

		@Override
		protected void onDraw(Canvas cv) {
			float w = getWidth(), h = getHeight();
			oval.set(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2);
			p.setShader(new android.graphics.SweepGradient(w / 2, h / 2, new int[]{0x007AA2FF, 0xFF7AA2FF}, null));
			cv.drawOval(oval, p);
			if (mark != null) {
				// the mark stands still while the ring turns: drawn against the view's rotation
				cv.save();
				cv.rotate(-getRotation(), w / 2, h / 2);
				int mw = Math.round(w * 0.56f), mh = Math.round(mw * 801.7f / 894.8f);
				mark.setBounds(Math.round((w - mw) / 2), Math.round((h - mh) / 2), Math.round((w + mw) / 2), Math.round((h + mh) / 2));
				mark.draw(cv);
				cv.restore();
			}
		}

		@Override
		public void setRotation(float r) {
			super.setRotation(r);
			invalidate();
		}
	}

	/** Specks of light drifting up, as on the library's background. */
	private static final class Dust extends View {
		private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final float[] x = new float[46], y = new float[46], r = new float[46], v = new float[46], a = new float[46];

		Dust(Context c, float d) {
			super(c);
			java.util.Random rnd = new java.util.Random();
			for (int i = 0; i < x.length; i++) {
				x[i] = rnd.nextFloat();
				y[i] = rnd.nextFloat();
				r[i] = (rnd.nextFloat() * 1.8f + 0.4f) * d;
				v[i] = rnd.nextFloat() * 0.00025f + 0.00008f;
				a[i] = rnd.nextFloat() * 0.6f + 0.2f;
			}
		}

		void step() {
			for (int i = 0; i < x.length; i++) {
				y[i] -= v[i];
				x[i] += (float) Math.sin((y[i] + i * 0.37f) * 12) * 0.00015f;
				if (y[i] < -0.02f) {
					y[i] = 1.02f;
					x[i] = (float) Math.random();
				}
			}
			invalidate();
		}

		@Override
		protected void onDraw(Canvas cv) {
			float w = getWidth(), h = getHeight();
			for (int i = 0; i < x.length; i++) {
				p.setColor(((int) (a[i] * 255) << 24) | 0xC8D7FF);
				cv.drawCircle(x[i] * w, y[i] * h, r[i], p);
			}
		}
	}

	private static TextView label(Context c, String s, int sp, int color, boolean bold) {
		TextView t = new TextView(c);
		t.setText(s);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
		t.setTextColor(color);
		if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
		return t;
	}

	private static LinearLayout.LayoutParams wrap() {
		return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
	}
}
