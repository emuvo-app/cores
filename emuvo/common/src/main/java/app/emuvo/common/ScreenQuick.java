/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

/**
 * The pause menu's «Экран» (UI-49): the game's screen orientation, «Формат экрана» and «Широкий
 * обзор» in one window, on every engine. No settings of its own: the values are the game's own
 * settings (its settings file, as Settings → the game → Общие / Консоль → Графика show them), read
 * and written through {@link Orientation} (UI-36) and {@link ScreenFormats} (UI-44); the console's
 * and the other games' settings are not touched. What the engine can take at once it takes; else
 * the window says the game takes it at its next start (no restart by itself).
 */
public final class ScreenQuick {
	private ScreenQuick() {
	}

	/** The running game's values and what its engine does with them. */
	public interface Host {
		/** Orientation.AUTO / LANDSCAPE / PORTRAIT in effect for this game */
		int orientation();

		/** this game's own orientation, saved and applied */
		void setOrientation(int o);

		/** the formats the engine can show (ScreenFormats.formats) */
		int[] formats();

		/** the format in effect for this game */
		int format();

		/** the game's own format; true: shown at once, false: at the game's next start */
		boolean setFormat(int f);

		/** whether the engine has a wide view at all (WideView) */
		boolean wideSupported();

		/** the wide view in effect for this game */
		boolean wide();

		/** the game's own wide view; true: shown at once, false: at the next start */
		boolean setWide(boolean on);

		/**
		 * (owner, 2026-12-10: Assassin's Creed III draws itself turned) the picture turned back by 0 / 90 / 270
		 * degrees; null: the engine cannot turn its picture (the row is not shown)
		 */
		/** the on-screen keys row's title; null: no such row (the engine has its own controls screen) */
		default String keysLabel() {
			return null;
		}

		/** the two choices' names: on, off */
		default String[] keysChoices() {
			return null;
		}

		default boolean keys() {
			return true;
		}

		/** switched on / off in the game at once, kept for it */
		default void setKeys(boolean on) {
		}

		default int[] turns() {
			return null;
		}

		default int turn() {
			return 0;
		}

		/** the game's own turn, saved and shown at once */
		default void setTurn(int degrees) {
		}
	}

	// UI-68: graphite as the pause menu (no blue): the chosen choice a lighter grey, the gamepad's
	// focus one thin white frame. MASTER-06 (night 3): text, secondary text and the focus frame from the
	// shared graphite colours mb_g_text / mb_g_text2 / mb_g_focus (the same values as before)
	private static final int CHIP = 0x08FFFFFF, ON = 0x29FFFFFF, LINE = 0x17FFFFFF, LINE_ON = 0x59FFFFFF,
			WARN = 0xFFD2B48C;

	/** Opens the window (from the pause menu's «Экран»). {@code onClose}: the window went away. */
	public static void show(Activity a, Host h, @Nullable String subtitle, @Nullable Runnable onClose) {
		android.app.Dialog d = new android.app.Dialog(a);
		app.emuvo.common.GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		LinearLayout box = new LinearLayout(a);
		box.setOrientation(LinearLayout.VERTICAL);
		ScrollView scroll = new ScrollView(a);
		LinearLayout list = new LinearLayout(a);
		list.setOrientation(LinearLayout.VERTICAL);
		scroll.addView(list);
		box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
		final boolean[] later = {false};
		TextView restart = new TextView(a);
		restart.setText(R.string.mb_sq_restart);
		restart.setTextColor(WARN);
		restart.setTextSize(13);
		restart.setVisibility(View.GONE);
		restart.setPadding(0, dp(a, PlatformUi.GAP_S), 0, 0);
		box.addView(restart);
		// FP09 №6 (owner, 2026-12-14): no «Закрыть» — «‹» at the title closes the window (as Back / B)
		list.setPadding(0, 0, 0, dp(a, PlatformUi.GAP_XS));
		scroll.setClipToPadding(false);
		Runnable[] fill = new Runnable[1];
		fill[0] = () -> {
			list.removeAllViews();
			// Ориентация экрана: the three lines of UI-36
			header(list, a.getString(R.string.mb_orientation));
			String[] on = Orientation.names(a);
			int oi = Orientation.index(h.orientation());
			// UI-69: portrait — the three one under another (the name left, ✓ right: nothing cut or
			// broken); landscape — in one row, equal sizes
			boolean portrait = a.getResources().getConfiguration().orientation
					!= android.content.res.Configuration.ORIENTATION_LANDSCAPE;
			LinearLayout orow = portrait ? null : chips(list);
			for (int i = 0; i < on.length; i++) {
				int v = Orientation.value(i);
				Runnable pick = () -> {
					h.setOrientation(v);
					fill[0].run();
				};
				if (portrait) line(a, list, on[i], i == oi, "mb_sq_orient_" + i, pick);
				else chip(a, orow, on[i], i == oi, "mb_sq_orient_" + i, pick);
			}
			// Формат экрана: the engine's ones (UI-44)
			header(list, a.getString(R.string.mb_sf_title));
			int[] formats = h.formats();
			int f = h.format();
			LinearLayout frow = chips(list);
			for (int i = 0; i < formats.length; i++) {
				int v = formats[i];
				chip(a, frow, ScreenFormats.name(a, v), v == f, "mb_sq_format_" + i, () -> {
					if (!h.setFormat(v)) later[0] = true;
					fill[0].run();
				});
			}
			// Широкий обзор: only with 16:9 / Весь экран, only where the emulator has one
			// (owner, 2026-12-11 17:43: right under «Формат экрана», the setting it depends on)
			// (owner 2026-12-17 «қолдайтындарға ғана қос») shown only where this emulator has one
			boolean supported = h.wideSupported();
			boolean can = supported && f != ScreenFormats.ORIGINAL;
			if (supported) wideRow(a, list, can, can && h.wide(), f == ScreenFormats.ORIGINAL ? a.getString(R.string.mb_wide_original) : null, onOff -> {
				if (!h.setWide(onOff)) later[0] = true;
				fill[0].run();
			});
			// Экранные кнопки: on / off in the game (Java)
			String kl = h.keysLabel();
			String[] kc = h.keysChoices();
			if (kl != null && kc != null && kc.length == 2) {
				header(list, kl);
				boolean shown = h.keys();
				LinearLayout krow = chips(list);
				chip(a, krow, kc[0], shown, "mb_sq_keys_on", () -> {
					h.setKeys(true);
					fill[0].run();
				});
				chip(a, krow, kc[1], !shown, "mb_sq_keys_off", () -> {
					h.setKeys(false);
					fill[0].run();
				});
			}
			// Повернуть картинку: a game that draws itself turned (Java), 0° / 90° / 270°
			int[] turns = h.turns();
			if (turns != null) {
				header(list, a.getString(R.string.mb_sq_turn));
				int cur = h.turn();
				LinearLayout trow = chips(list);
				for (int i = 0; i < turns.length; i++) {
					int v = turns[i];
					chip(a, trow, v + "°", v == cur, "mb_sq_turn_" + i, () -> {
						h.setTurn(v);
						fill[0].run();
					});
				}
			}
			restart.setVisibility(later[0] ? View.VISIBLE : View.GONE);
		};
		fill[0].run();
		// MASTER-02-QA-004: turned while open — the orientation lines / chips follow the new layout
		PauseMenu.onTurn(box, () -> {
			View fv = box.findFocus();
			Object tag = fv != null ? fv.getTag() : null;
			fill[0].run();
			View again = tag != null ? box.findViewWithTag(tag) : null;
			if (again != null) again.requestFocus();
		});
		PauseMenu.dressBack(d, a.getString(R.string.mb_sq_title), PauseMenu.gameLine(a, subtitle), box);
		// the content is the scrolling list with the button under it: the button stays in view
		d.setOnDismissListener(x -> {
			if (onClose != null) onClose.run();
		});
		d.setOnKeyListener((dlg, keyCode, ev) -> {
			if (keyCode != android.view.KeyEvent.KEYCODE_BUTTON_A && keyCode != android.view.KeyEvent.KEYCODE_BUTTON_B) return false;
			if (ev.getAction() != android.view.KeyEvent.ACTION_UP) return true;
			if (keyCode == android.view.KeyEvent.KEYCODE_BUTTON_B) {
				dlg.dismiss();
			} else {
				View fv = box.findFocus();
				if (fv != null) fv.performClick();
			}
			return true;
		});
		d.show();
		View back = box.getRootView().findViewWithTag("mb_window_back");
		if (back != null) back.requestFocus();
	}

	private interface Toggle {
		void set(boolean on);
	}

	private static void header(LinearLayout list, String text) {
		Context c = list.getContext();
		TextView t = new TextView(c);
		t.setText(text);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text2));
		t.setTextSize(13);
		t.setLetterSpacing(0.015f);
		boolean land = land(c);
		t.setPadding(dp(c, 2), list.getChildCount() == 0 ? 0 : dp(c, land ? 12 : 18), 0, dp(c, land ? 6 : 8));
		list.addView(t);
	}

	private static LinearLayout chips(LinearLayout list) {
		LinearLayout row = new LinearLayout(list.getContext());
		row.setOrientation(LinearLayout.HORIZONTAL);
		list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return row;
	}

	/** One choice of a row: the chosen one filled, the others outlined; equal widths. */
	private static void chip(Context c, LinearLayout row, String text, boolean on, String tag, Runnable click) {
		TextView b = new TextView(c);
		b.setText(text);
		if (on) {
			// the ✓ as a line, the same as the menu's (was a «✓ » glyph in the text)
			android.graphics.drawable.Drawable ck = c.getDrawable(R.drawable.mb_p_ic_check);
			if (ck != null) {
				ck = ck.mutate();
				ck.setTint(c.getColor(R.color.mb_g_text));
				ck.setBounds(0, 0, dp(c, 16), dp(c, 16));
				b.setCompoundDrawablesRelative(ck, null, null, null);
				b.setCompoundDrawablePadding(dp(c, 6));
			}
		}
		b.setTextColor(b.getContext().getColor(on ? R.color.mb_g_text : R.color.mb_g_text2));
		b.setTextSize(14.5f);
		b.setGravity(Gravity.CENTER);
		// the whole word on one line («Горизонтально» was broken in two, «✓ Автоповорот» cut off):
		// a little smaller where the chip is narrow, never cut
		b.setMaxLines(1);
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			b.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
		}
		b.setPadding(dp(c, PlatformUi.GAP_S), dp(c, PlatformUi.GAP_XS), dp(c, PlatformUi.GAP_S), dp(c, PlatformUi.GAP_XS));
		b.setFocusable(true);
		b.setClickable(true);
		b.setTag(tag);
		b.setContentDescription(text);
		b.setSelected(on);
		b.setBackground(card(c, on, 14));
		b.setOnClickListener(v -> {
			if (!on) click.run();
		});
		boolean land = land(c);
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, land ? 40 : 48), 1f);
		if (row.getChildCount() > 0) lp.setMarginStart(dp(c, land ? 8 : 10));
		row.addView(b, lp);
	}

	/**
	 * A choice as a whole line (portrait orientation, UI-69): its name on the left, ✓ on the right. B6 (SD-04 step 2,
	 * owner-approved night 6): the shared one-choice row of the graphite windows (ConfirmDialogs.choiceRow:
	 * 15.5 sp, ✓ 17 sp, the chosen row a little lighter, the focus one thin white frame) instead of a row of its own
	 * (15 sp); the tag, the order, the click (none on the chosen one) and the turn handling are the same.
	 */
	private static void line(Context c, LinearLayout list, String text, boolean on, String tag, Runnable click) {
		// FP09 №6: a card as the format's choices (one look of a choice in the window): the name left, ✓ right
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPadding(dp(c, 18), 0, dp(c, 18), 0);
		r.setFocusable(true);
		r.setClickable(true);
		r.setBackground(card(c, on, 16));
		r.setOnClickListener(v -> {
			if (!on) click.run();
		});
		TextView t = new TextView(c);
		t.setText(text);
		t.setTextSize(16);
		t.setTextColor(c.getColor(on ? R.color.mb_g_text : R.color.mb_g_text2));
		t.setMaxLines(1);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		if (on) {
			android.widget.ImageView ck = new android.widget.ImageView(c);
			ck.setImageResource(R.drawable.mb_p_ic_check);
			ck.setColorFilter(c.getColor(R.color.mb_g_text));
			r.addView(ck, new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
		}
		r.setTag(tag);
		r.setSelected(on);
		r.setContentDescription(text);
		boolean first = list.getChildCount() == 0 || !(list.getChildAt(list.getChildCount() - 1) instanceof LinearLayout);
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 52));
		if (!first) lp.topMargin = dp(c, 10);
		list.addView(r, lp);
	}

	/** «Широкий обзор»: a switch; greyed with the reason where it cannot be on. */
	private static void wideRow(Context c, LinearLayout list, boolean can, boolean on, @Nullable String reason, Toggle set) {
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		// a rounded card of its own (UI-69)
		boolean land = land(c);
		r.setPadding(dp(c, land ? 14 : 18), dp(c, land ? 8 : 14), dp(c, land ? 14 : 18), dp(c, land ? 8 : 14));
		r.setMinimumHeight(dp(c, land ? 44 : 60));
		r.setBackground(PauseMenu.premCard(c, dp(c, land ? 14 : 16), false));
		LinearLayout texts = new LinearLayout(c);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setText(R.string.mb_wide);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(land ? 15 : 16);
		texts.addView(t);
		if (reason != null) {
			TextView n = new TextView(c);
			n.setText(reason);
			n.setTextColor(n.getContext().getColor(R.color.mb_g_text2));
			n.setTextSize(12);
			texts.addView(n);
		}
		LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		tlp.setMarginEnd(dp(c, 12));
		r.addView(texts, tlp);
		android.widget.Switch sw = new android.widget.Switch(c);
		// the settings' graphite switch: on — light track, dark knob; off — dark track, light knob
		int[][] st = {{android.R.attr.state_checked}, {}};
		sw.setThumbTintList(new android.content.res.ColorStateList(st, new int[]{c.getColor(R.color.mb_g_on_thumb), c.getColor(R.color.mb_g_off_thumb)}));
		sw.setTrackTintList(new android.content.res.ColorStateList(st, new int[]{c.getColor(R.color.mb_g_on_track), c.getColor(R.color.mb_g_off_track)}));
		sw.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
		sw.setChecked(on);
		sw.setEnabled(can);
		sw.setTag("mb_sq_wide");
		sw.setContentDescription(c.getString(R.string.mb_wide));
		if (!can) {
			t.setAlpha(0.45f);
			sw.setAlpha(0.45f);
		} else {
			sw.setOnCheckedChangeListener((v, isOn) -> v.post(() -> set.set(isOn)));
		}
		r.addView(sw);
		LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		rlp.setMargins(0, dp(c, land ? 12 : 18), 0, 0);
		list.addView(r, rlp);
	}


	/** FP09 №6: a choice as the menu's card (radius {@code r} dp): chosen a lighter card, the focus one white frame. */
	private static android.graphics.drawable.Drawable card(Context c, boolean on, int r) {
		return PauseMenu.premCard(c, dp(c, r), on);
	}

	private static boolean land(Context c) {
		return c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
	}

	private static int dp(Context c, float v) {
		return Math.round(v * c.getResources().getDisplayMetrics().density);
	}

	// ------------------------------------------------------------------ the consoles' games

	/** What the engine does when the format or the wide view changed: true when shown at once. */
	public interface Apply {
		boolean apply();
	}

	/**
	 * A console game's values: its settings file ({@code s}, written by {@code save}), the engine's
	 * options {@code o} (the console's values with their definitions; null where the format is
	 * Emuvo's or PPSSPP's own) and the engine's way ({@code kind}). {@code apply}: null when the
	 * engine takes them only at its start.
	 */
	public static Host forGame(Activity a, Platform p, ScreenFormats.Kind kind, RetroSettings s, @Nullable CoreOptions o,
							   Runnable save, @Nullable Apply apply) {
		return new Host() {
			@Override
			public int orientation() {
				return Orientation.game(a, s);
			}

			@Override
			public void setOrientation(int v) {
				s.orientationOwn = v;
				s.orientation = v; // (the old field, for older builds reading the file)
				save.run();
				Orientation.applyGame(a, s);
			}

			@Override
			public int[] formats() {
				return ScreenFormats.formats(kind);
			}

			@Override
			public int format() {
				return ScreenFormats.format(a, kind, p, o, s);
			}

			@Override
			public boolean setFormat(int f) {
				// as the game's settings do (GameSettingsActivity): Emuvo's own format of the game and
				// the engine's options of it, the wide view kept
				GraphicsSettings.setFormat(s, f);
				if (o != null) ScreenFormats.write(kind, p, o, s.coreOptions, false, f, ScreenFormats.wide(p, o, s.coreOptions));
				save.run();
				return apply != null && apply.apply();
			}

			@Override
			public boolean wideSupported() {
				return ScreenFormats.wideOption(p, o) != null;
			}

			@Override
			public boolean wide() {
				return ScreenFormats.wide(p, o, s.coreOptions);
			}

			@Override
			public boolean setWide(boolean on) {
				if (o == null) return true;
				ScreenFormats.writeWide(kind, p, o, s.coreOptions, false, format(), on);
				save.run();
				return apply != null && apply.apply();
			}
		};
	}

	/** An engine's options for the window: the console's values with their definitions. */
	public static CoreOptions engineOptions(Context c, String core) {
		CoreOptions o = CoreOptions.load(c, core);
		o.fillEngine(c, core);
		return o;
	}
}
