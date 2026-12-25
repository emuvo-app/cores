/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;


import java.io.File;

/**
 * FEATURE-03: the theme window (Controls screen and a game's pause menu): a preview of the
 * controller in the chosen skin before it is applied, for this console or this game only, in this
 * orientation or both; «Default» is Emuvo's look. Applying writes {@link SkinStore}; the layout,
 * sizes and opacity of the buttons stay as they are (the button editor changes those).
 */
public final class SkinPicker {
	private static final String TAG = "SkinPicker";

	private SkinPicker() {
	}

	public static String variantName(Context c, String v) {
		switch (v) {
			case ConsoleSkin.CLASSIC: return c.getString(R.string.mb_skin_classic);
			case ConsoleSkin.RETRO: return c.getString(R.string.mb_skin_retro);
			case ConsoleSkin.MODERN: return c.getString(R.string.mb_skin_modern);
			case ConsoleSkin.TRANSPARENT: return c.getString(R.string.mb_skin_transparent);
			default: return c.getString(R.string.mb_skin_default);
		}
	}

	/**
	 * A picture of a game screen of the console with its controller in a skin (portrait or
	 * landscape), {@code scale} of the screen's size. Java: a keypad phone's keys.
	 */
	public static Bitmap preview(Context c, Platform p, String variant, boolean portrait, float scale) {
		android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
		int shortSide = Math.min(dm.widthPixels, dm.heightPixels), longSide = Math.max(dm.widthPixels, dm.heightPixels);
		int w = portrait ? shortSide : longSide, h = portrait ? longSide : shortSide;
		Bitmap bmp = Bitmap.createBitmap(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), Bitmap.Config.ARGB_8888);
		Canvas canvas = new Canvas(bmp);
		canvas.scale(scale, scale);
		canvas.drawColor(0xFF0B0D12);
		Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		// the game's picture (a placeholder) where the game screen puts it
		for (RectF r : gameRects(p, w, h, portrait)) {
			paint.setColor(0xFF1E2430);
			canvas.drawRect(r, paint);
			paint.setColor(0xFF2C3444);
			paint.setStrokeWidth(2);
			for (float y = r.top + r.height() / 8; y < r.bottom; y += r.height() / 8) canvas.drawLine(r.left, y, r.right, y, paint);
		}
		if (p == Platform.JAVA) {
			drawPhoneKeys(canvas, w, h, portrait, ConsoleSkin.of(variant, p));
			return bmp;
		}
		try {
			GamepadView v = new GamepadView(c);
			File tmp = new File(new File(c.getCacheDir(), "skin-preview"), "preview_" + p.id + ".json");
			//noinspection ResultOfMethodCallIgnored
			tmp.getParentFile().mkdirs();
			RetroSettings s = RetroSettings.load(tmp, p, portrait);
			v.lockOrientation(portrait);
			v.setup(p, s);
			v.keepShown();
			v.previewSkin(variant);
			v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
			v.layout(0, 0, w, h);
			v.refreshLayout();
			v.draw(canvas);
		} catch (RuntimeException e) {
			Log.w(TAG, "preview " + p.id, e);
		}
		return bmp;
	}

	/** Where the game picture roughly is: two screens for the DS, else one in the console's shape. */
	private static RectF[] gameRects(Platform p, int w, int h, boolean portrait) {
		float aspect = p == Platform.GBA ? 1.5f : p == Platform.PSP ? 16f / 9f : p == Platform.JAVA ? 0.75f
				: p == Platform.WII ? 16f / 9f : 4f / 3f;
		if (p == Platform.NDS) {
			if (portrait) {
				float sw = w, sh = sw * 0.75f;
				return new RectF[]{new RectF(0, 0, sw, sh), new RectF(0, sh, sw, sh * 2)};
			}
			float sh = h, sw = sh * 4f / 3f / 2f;
			float left = (w - sw * 2) / 2f;
			return new RectF[]{new RectF(left, h / 4f, left + sw, h / 4f + sw * 0.75f), new RectF(left + sw, h / 4f, left + sw * 2, h / 4f + sw * 0.75f)};
		}
		if (portrait) {
			float gw = w, gh = gw / aspect;
			if (gh > h * 0.55f) {
				gh = h * 0.55f;
				gw = gh * aspect;
			}
			return new RectF[]{new RectF((w - gw) / 2f, 0, (w + gw) / 2f, gh)};
		}
		float gh = h, gw = gh * aspect;
		if (gw > w) {
			gw = w;
			gh = gw / aspect;
		}
		return new RectF[]{new RectF((w - gw) / 2f, (h - gh) / 2f, (w + gw) / 2f, (h + gh) / 2f)};
	}

	/** Java: the phone's keypad in the skin's colours (the game screen's keyboard draws the same). */
	private static void drawPhoneKeys(Canvas c, int w, int h, boolean portrait, ConsoleSkin s) {
		Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
		float top = portrait ? h * 0.58f : h * 0.12f;
		float left = portrait ? w * 0.08f : w * 0.72f, right = portrait ? w * 0.92f : w * 0.98f;
		float bottom = portrait ? h * 0.98f : h * 0.95f;
		if (s != null && s.plate != 0) {
			p.setColor(s.plate);
			c.drawRoundRect(new RectF(left - 8, top - 8, right + 8, bottom + 8), 36, 36, p);
		}
		String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"};
		float kw = (right - left) / 3f, kh = (bottom - top) / 5f;
		Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
		t.setTextAlign(Paint.Align.CENTER);
		t.setTextSize(kh * 0.4f);
		t.setFakeBoldText(true);
		for (int i = 0; i < 12; i++) {
			RectF r = new RectF(left + (i % 3) * kw + 6, top + kh + (i / 3) * kh + 6, left + (i % 3 + 1) * kw - 6, top + kh + (i / 3 + 1) * kh - 6);
			p.setColor(s != null ? s.button : 0xFF2B2F36);
			c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, p);
			t.setColor(s != null ? s.buttonText : 0xFFFFFFFF);
			c.drawText(keys[i], r.centerX(), r.centerY() - (t.descent() + t.ascent()) / 2f, t);
		}
		RectF sl = new RectF(left + 6, top + 6, left + kw - 6, top + kh - 6), sr = new RectF(right - kw + 6, top + 6, right - 6, top + kh - 6);
		p.setColor(s != null ? s.center : 0xFF3D5AFE);
		c.drawRoundRect(sl, sl.height() / 2f, sl.height() / 2f, p);
		p.setColor(s != null ? s.shoulder : 0xFF3D5AFE);
		c.drawRoundRect(sr, sr.height() / 2f, sr.height() / 2f, p);
		p.setColor(s != null ? s.dpad : 0xFF2B2F36);
		c.drawCircle(left + kw * 1.5f, top + kh / 2f, kh * 0.45f, p);
	}

	/**
	 * The theme window. {@code live}: the game screen's own controller, which shows the skin
	 * while it is being chosen (null on the Controls screen). {@code done}: after Apply.
	 */
	public static void show(Activity a, Platform p, String gameId, boolean portrait,
							GamepadView live, Runnable done) {
		String[] variants = ConsoleSkin.variants();
		String own = gameId != null ? SkinStore.gameVariant(a, gameId, portrait) : null;
		final String[] chosen = {SkinStore.variant(a, p, gameId, portrait)};
		final boolean[] forGame = {own != null};
		LinearLayout box = new LinearLayout(a);
		box.setOrientation(LinearLayout.VERTICAL);
		int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
		box.setPadding(pad, pad / 2, pad, 0);
		ImageView img = new ImageView(a);
		img.setAdjustViewBounds(true);
		img.setScaleType(ImageView.ScaleType.FIT_CENTER);
		int maxH = Math.round(a.getResources().getDisplayMetrics().heightPixels * 0.32f);
		img.setMaxHeight(maxH);
		box.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		TextView orient = new TextView(a);
		orient.setText(a.getString(portrait ? R.string.mb_skin_for_portrait : R.string.mb_skin_for_landscape));
		orient.setTextColor(0xFFB8C0E0);
		orient.setTextSize(13);
		orient.setPadding(0, pad / 2, 0, pad / 4);
		box.addView(orient);
		LinearLayout card = ConfirmDialogs.choiceCard(a);
		box.addView(card);
		Runnable[] refresh = new Runnable[1];
		refresh[0] = () -> {
			card.removeAllViews();
			for (String v : variants) {
				TextView lead = new TextView(a);
				lead.setText(v.equals(chosen[0]) ? "◉" : "○");
				lead.setTextColor(0xFFFFFFFF);
				lead.setTextSize(18);
				lead.setGravity(Gravity.CENTER);
				View row = ConfirmDialogs.choiceRow(a, variantName(a, v), null, lead, Math.round(24 * a.getResources().getDisplayMetrics().density),
						ViewGroup.LayoutParams.WRAP_CONTENT, v.equals(chosen[0]), x -> {
							chosen[0] = v;
							refresh[0].run();
						});
				row.setTag("mb_skin_" + v);
				card.addView(row);
			}
			img.setImageBitmap(preview(a, p, chosen[0], portrait, 0.4f));
			if (live != null) live.previewSkin(chosen[0]);
		};
		refresh[0].run();
		CheckBox game = new CheckBox(a);
		game.setText(R.string.mb_skin_this_game);
		game.setTextColor(0xFFFFFFFF);
		game.setChecked(forGame[0]);
		game.setOnCheckedChangeListener((b, on) -> forGame[0] = on);
		if (gameId != null) box.addView(game);
		CheckBox both = new CheckBox(a);
		both.setText(R.string.mb_skin_both);
		both.setTextColor(0xFFFFFFFF);
		box.addView(both);
		CheckBox hide = new CheckBox(a);
		hide.setText(R.string.mb_skin_hide_pad);
		hide.setTextColor(0xFFFFFFFF);
		hide.setChecked(SkinStore.hideWithPad(a));
		box.addView(hide);
		ScrollView sv = new ScrollView(a);
		sv.addView(box);
		final boolean[] applied = {false};
		android.app.AlertDialog d = new app.emuvo.common.MbAlertP(a, R.style.MbGraphiteDialogFw)
				.setTitle(a.getString(R.string.mb_skin_title, p.title))
				.setView(sv)
				.setPositiveButton(R.string.mb_skin_apply, (x, w) -> {
					applied[0] = true;
					SkinStore.setHideWithPad(a, hide.isChecked());
					if (forGame[0] && gameId != null) {
						SkinStore.set(a, p, gameId, chosen[0], portrait, both.isChecked());
					} else {
						// the console's skin; a game's own choice is dropped (it follows the console again)
						if (gameId != null && own != null) SkinStore.set(a, p, gameId, null, portrait, both.isChecked());
						SkinStore.set(a, p, null, chosen[0], portrait, both.isChecked());
					}
					if (live != null) live.previewSkin(null);
					MbNotice.toast(a, a.getString(R.string.mb_skin_applied, variantName(a, chosen[0])), false);
					if (done != null) done.run();
				})
				.setNeutralButton(R.string.mb_skin_reset, (x, w) -> {
					applied[0] = true;
					if (gameId != null) SkinStore.set(a, p, gameId, null, portrait, true);
					SkinStore.set(a, p, null, ConsoleSkin.DEFAULT, portrait, true);
					if (live != null) live.previewSkin(null);
					MbNotice.toast(a, a.getString(R.string.mb_skin_applied, variantName(a, ConsoleSkin.DEFAULT)), false);
					if (done != null) done.run();
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		d.setOnDismissListener(x -> {
			if (!applied[0] && live != null) live.previewSkin(null);
		});
		d.show();
		ConfirmDialogs.choices(d);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "skin picker " + p.id + " game=" + gameId + " current=" + chosen[0]
				+ (portrait ? " portrait" : " landscape"));
	}
}
