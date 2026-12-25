/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The look of «Игроки» and its windows (owner, 2026-12-11 21:48, the approved mockup players-full.html): player cards
 * with a coloured number, tiles of the ways to connect with their state, numbered steps, status lines. Views only;
 * the windows keep their own actions. android.* only (CDC-9: reached from the N64 screen through PauseMenu / GamepadPair).
 */
public final class PlayersUi {
	/** the players' colours: 1 blue, 2 orange, 3 green, 4 pink */
	public static final int[] PLAYER = {0xFF6F9BFF, 0xFFFFB46B, 0xFF7FDC9A, 0xFFF28FC2};
	public static final int GREEN = 0xFF7FDC9A;
	private static final int CARD = 0x12FFFFFF, CARD_PRESSED = 0x26FFFFFF, CARD_LINE = 0x1FFFFFFF;

	private PlayersUi() {
	}

	public static int dp(Context c, float v) {
		return Math.round(v * c.getResources().getDisplayMetrics().density);
	}

	private static int text(Context c) {
		return c.getColor(R.color.mb_g_text);
	}

	private static int text2(Context c) {
		return c.getColor(R.color.mb_g_text2);
	}

	public static TextView label(Context c, CharSequence s, float sp, boolean strong) {
		TextView t = new TextView(c);
		t.setText(s);
		t.setTextSize(sp);
		t.setTextColor(strong ? text(c) : text2(c));
		if (strong) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		Glyphs.iconize(t); // UX/UI decision 6: 👁 📶 ✓ 🎮 … as line icons
		return t;
	}

	/** a group's small heading */
	public static TextView heading(Context c, String s) {
		TextView t = label(c, s, 12, false);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setAllCaps(true);
		t.setLetterSpacing(0.075f);
		t.setMaxLines(1);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		t.setIncludeFontPadding(false);
		t.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, land(c) ? 6 : 10));
		return t;
	}

	/** a focusable card (the thin white focus frame), or a plain box when {@code onClick} is null */
	public static LinearLayout card(Context c, Runnable onClick) {
		LinearLayout v = new LinearLayout(c);
		if (onClick != null) {
			// FP09 №8–14 (owner, 2026-12-14 «Енгіз»): the premium menu's card (lighter at its top, one thin line, the white focus frame)
			v.setBackground(PauseMenu.premCard(c, dp(c, 14), false));
			v.setFocusable(true);
			v.setClickable(true);
			v.setOnClickListener(x -> {
				UiSound.play(c, UiSound.CONFIRM);
				onClick.run();
			});
		} else {
			v.setBackground(plainCard(c, 14));
		}
		return v;
	}

	/** the premium card's look without states (a box that is not pressed) */
	public static GradientDrawable plainCard(Context c, int radiusDp) {
		GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x0FFFFFFF, 0x08FFFFFF});
		bg.setStroke(Math.max(1, dp(c, 1)), 0x17FFFFFF);
		bg.setCornerRadius(dp(c, radiusDp));
		return bg;
	}

	public static boolean land(Context c) {
		return c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
	}

	/** a row's height: 46 dp in landscape (four ways fit), 56 in portrait */
	public static int rowDp(Context c) {
		return land(c) ? 46 : 56;
	}

	/** the gap between rows: 6 dp in landscape, 8 in portrait */
	public static int gapDp(Context c) {
		return land(c) ? 6 : 8;
	}

	/** the line icon drawn for a way's glyph (the colour emoji are gone; owner, FP09 №8), 0: none */
	public static int lineIcon(String glyph) {
		if (glyph == null) return 0;
		switch (glyph.trim()) {
			case "📺": return R.drawable.mb_p_ic_cast;
			case "＋": case "➕": case "+": return R.drawable.mb_p_ic_plus;
			case "→": return R.drawable.mb_p_ic_join;
			case "✕": return R.drawable.mb_p_ic_close;
			case "✋": return R.drawable.mb_p_ic_hand;
			case "ᛒ": return R.drawable.mb_p_ic_bt;
			default: return PauseMenu.iconFor(glyph);
		}
	}

	/** a line icon tinted in the text's colour */
	public static android.widget.ImageView lineIconView(Context c, int res, int color) {
		android.widget.ImageView v = new android.widget.ImageView(c);
		v.setImageResource(res);
		v.setImageTintList(android.content.res.ColorStateList.valueOf(color));
		v.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
		v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return v;
	}

	/** «›» as the line chevron */
	public static View chevron(Context c) {
		android.widget.ImageView v = lineIconView(c, R.drawable.mb_g_chevron, text2(c));
		v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16)));
		return v;
	}

	/** a round badge with a number or a glyph */
	public static TextView badge(Context c, String s, int color, boolean empty) {
		s = LocaleText.digits(c, s); // REPAIR-07: «٢» like the «اللاعب ٢» beside it (Arabic, Persian …)
		TextView b = label(c, s, 15, true);
		b.setGravity(Gravity.CENTER);
		b.setTypeface(Typeface.DEFAULT_BOLD);
		b.setTextColor(empty ? text2(c) : 0xFF0D1017);
		b.setText(s); // UX/UI decision 6: the sign again, now in the badge's own colour
		Glyphs.iconize(b);
		GradientDrawable d = new GradientDrawable();
		d.setShape(GradientDrawable.OVAL);
		d.setColor(empty ? 0x2EFFFFFF : color);
		b.setBackground(d);
		b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return b;
	}

	/** a rounded square with a glyph (the tiles' and steps' icons) */
	public static View icon(Context c, String glyph) {
		int res = lineIcon(glyph);
		if (res != 0) {
			android.widget.FrameLayout f = new android.widget.FrameLayout(c);
			GradientDrawable d = new GradientDrawable();
			d.setColor(0x12FFFFFF);
			d.setStroke(Math.max(1, dp(c, 1)), 0x1AFFFFFF);
			d.setCornerRadius(dp(c, 12));
			f.setBackground(d);
			android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(dp(c, 22), dp(c, 22), Gravity.CENTER);
			f.addView(lineIconView(c, res, text(c)), lp);
			f.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			return f;
		}
		TextView b = label(c, glyph, 18, true);
		b.setGravity(Gravity.CENTER);
		GradientDrawable d = new GradientDrawable();
		d.setColor(0x12FFFFFF);
		d.setStroke(Math.max(1, dp(c, 1)), 0x1AFFFFFF);
		d.setCornerRadius(dp(c, 12));
		b.setBackground(d);
		b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return b;
	}

	/**
	 * A player's card: the coloured number, «Игрок N», its device (green when one plays there). An empty place is a
	 * dashed outline. The title and value views get the tags {@code tag + "_title"} / {@code tag + "_value"}.
	 */
	public static LinearLayout player(Context c, int index, String title, String value, boolean device, boolean empty,
									  String note, Runnable onClick) {
		LinearLayout row = card(c, onClick);
		if (empty) {
			GradientDrawable dash = new GradientDrawable();
			dash.setCornerRadius(dp(c, 14));
			dash.setStroke(Math.max(1, dp(c, 1.5f)), 0x47FFFFFF, dp(c, 5), dp(c, 4));
			GradientDrawable focus = new GradientDrawable();
			focus.setCornerRadius(dp(c, 14));
			focus.setStroke(Math.max(1, dp(c, 1.5f)), c.getColor(R.color.mb_g_focus));
			android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
			st.addState(new int[]{android.R.attr.state_focused}, focus);
			st.addState(new int[]{}, dash);
			row.setBackground(st);
		}
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPadding(dp(c, 10), dp(c, 6), dp(c, 10), dp(c, 6));
		row.addView(badge(c, String.valueOf(index + 1), PLAYER[index % PLAYER.length], empty), new LinearLayout.LayoutParams(dp(c, 30), dp(c, 30)));
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.setPaddingRelative(dp(c, 10), 0, dp(c, 6), 0);
		col.addView(label(c, title, 14.5f, true));
		TextView v = label(c, value, 12.5f, false);
		v.setMaxLines(1);
		v.setEllipsize(android.text.TextUtils.TruncateAt.END);
		if (device) v.setTextColor(GREEN);
		v.setTag("mb_ui_value");
		col.addView(v);
		if (note != null) col.addView(label(c, note, 11.5f, false));
		row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		row.addView(label(c, "›", 18, false));
		return row;
	}

	/** A way to connect: its icon, name, one short line and its state (green when on). */
	public static LinearLayout tile(Context c, String glyph, String name, String note, String state, boolean on, Runnable onClick) {
		LinearLayout t = card(c, onClick);
		t.setOrientation(LinearLayout.HORIZONTAL);
		t.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
		t.addView(icon(c, glyph), new LinearLayout.LayoutParams(dp(c, 32), dp(c, 32)));
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.setPaddingRelative(dp(c, 8), 0, 0, 0);
		TextView n = label(c, name, 14, true);
		n.setMaxLines(2);
		col.addView(n);
		TextView s = label(c, note, 11.5f, false);
		s.setMaxLines(1);
		s.setEllipsize(android.text.TextUtils.TruncateAt.END);
		col.addView(s);
		TextView pill = label(c, state, 11, true);
		pill.setTextColor(on ? GREEN : text2(c));
		GradientDrawable pb = new GradientDrawable();
		pb.setColor(on ? 0x2E7FDC9A : 0x1FFFFFFF);
		pb.setCornerRadius(dp(c, 8));
		pill.setBackground(pb);
		pill.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
		pill.setTag("mb_ui_value");
		if (state == null || state.isEmpty()) pill.setVisibility(View.GONE); // a way without a state of its own
		LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		plp.topMargin = dp(c, 4);
		col.addView(pill, plp);
		t.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		return t;
	}

	/** tiles two in a row */
	public static LinearLayout grid(Context c, View... tiles) {
		LinearLayout g = new LinearLayout(c);
		g.setOrientation(LinearLayout.VERTICAL);
		LinearLayout line = null;
		for (int i = 0; i < tiles.length; i++) {
			if (i % 2 == 0) {
				line = new LinearLayout(c);
				line.setOrientation(LinearLayout.HORIZONTAL);
				LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
				if (i > 0) llp.topMargin = dp(c, 6);
				g.addView(line, llp);
			}
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
			if (i % 2 == 1) lp.setMarginStart(dp(c, 8));
			line.addView(tiles[i], lp);
		}
		if (tiles.length % 2 == 1 && line != null) line.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
		return g;
	}

	/** a numbered step («1», or «✓» for a condition): the text and a small line under it */
	public static LinearLayout step(Context c, String number, String text, String small) {
		LinearLayout s = new LinearLayout(c);
		s.setOrientation(LinearLayout.HORIZONTAL);
		TextView n = badge(c, number, 0, true);
		n.setTextSize(12.5f);
		n.setTextColor(text(c));
		LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24));
		s.addView(n, nlp);
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.setPaddingRelative(dp(c, 10), dp(c, 2), 0, 0);
		col.addView(label(c, text, 13.5f, false));
		((TextView) col.getChildAt(0)).setTextColor(text(c));
		if (small != null) col.addView(label(c, small, 11.5f, false));
		s.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		s.setPadding(0, dp(c, 1), 0, dp(c, 1));
		return s;
	}

	/** a status line in a box: a green dot (or none) and the text */
	public static LinearLayout status(Context c, CharSequence s, boolean ok) {
		LinearLayout b = card(c, null);
		b.setOrientation(LinearLayout.HORIZONTAL);
		b.setGravity(Gravity.CENTER_VERTICAL);
		b.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
		TextView t = label(c, s, 12.5f, false);
		t.setTextColor(text(c));
		if (ok) {
			GradientDrawable dot = new GradientDrawable();
			dot.setShape(GradientDrawable.OVAL);
			dot.setColor(GREEN);
			dot.setSize(dp(c, 8), dp(c, 8));
			t.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
			t.setCompoundDrawablePadding(dp(c, 8));
		}
		b.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		return b;
	}

	/**
	 * (FP09 №11, №13) a column: the heading (what the PIN is for, once), the PIN large in its card, and {@code under}
	 * (the state: «Ожидание подключения…») in the card under it, or null
	 */
	public static LinearLayout pinBox(Context c, String heading, String pin, View under) {
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.addView(columnHeading(c, heading));
		LinearLayout b = new LinearLayout(c);
		b.setBackground(plainCard(c, 16));
		b.setOrientation(LinearLayout.VERTICAL);
		b.setGravity(Gravity.CENTER);
		boolean land = land(c);
		b.setPadding(dp(c, land ? 12 : 16), dp(c, land ? 14 : 18), dp(c, land ? 12 : 16), dp(c, land ? 14 : 18));
		TextView p = label(c, pin, land ? 36 : 40, true);
		p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
		p.setLetterSpacing(0.25f);
		p.setGravity(Gravity.CENTER);
		p.setIncludeFontPadding(false);
		p.setTextIsSelectable(true);
		p.setTag("mb_ui_pin");
		b.addView(p);
		if (under != null) {
			LinearLayout.LayoutParams ul = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			ul.topMargin = dp(c, 12);
			ul.gravity = Gravity.CENTER_HORIZONTAL;
			b.addView(under, ul);
		}
		col.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return col;
	}

	/** a state line in a card: the spinner (waiting) or a green dot (ok), then the text */
	public static LinearLayout waitLine(Context c, CharSequence s, boolean ok) {
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER);
		View mark;
		if (ok) {
			mark = new View(c);
			GradientDrawable dot = new GradientDrawable();
			dot.setShape(GradientDrawable.OVAL);
			dot.setColor(GREEN);
			mark.setBackground(dot);
			r.addView(mark, new LinearLayout.LayoutParams(dp(c, 8), dp(c, 8)));
		} else {
			r.addView(spinner(c));
		}
		TextView t = label(c, s, 13, false);
		t.setTag("mb_ui_value");
		LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		tl.setMarginStart(dp(c, 8));
		r.addView(t, tl);
		return r;
	}

	/** a big PIN in its box, with a small heading */
	public static LinearLayout pin(Context c, String heading, String pin) {
		LinearLayout b = card(c, null);
		b.setOrientation(LinearLayout.VERTICAL);
		b.setGravity(Gravity.CENTER);
		b.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
		TextView h = label(c, heading, 12.5f, false);
		h.setGravity(Gravity.CENTER);
		b.addView(h);
		TextView p = label(c, pin, 34, true);
		p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
		p.setLetterSpacing(0.25f);
		p.setGravity(Gravity.CENTER);
		p.setTextIsSelectable(true);
		b.addView(p);
		return b;
	}

	/** a button in the windows' row at the bottom (the main one light) */
	public static TextView button(Context c, String s, boolean main, Runnable onClick) {
		TextView b = label(c, s, 15, true);
		b.setGravity(Gravity.CENTER);
		b.setPadding(dp(c, 22), 0, dp(c, 22), 0);
		b.setMinHeight(dp(c, land(c) ? 44 : 48));
		b.setMaxLines(1);
		// (w6 shots: «Back to the ga…») a long word smaller, never cut
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			b.setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
		} else {
			b.setMaxLines(2);
			b.setEllipsize(android.text.TextUtils.TruncateAt.END);
		}
		b.setFocusable(true);
		b.setClickable(true);
		// (FP09 №8–14) the premium menu's buttons: the main one the lighter card
		b.setBackground(PauseMenu.premCard(c, dp(c, 14), main));
		b.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			onClick.run();
		});
		return b;
	}

	/**
	 * (owner, 2026-12-15, EMUVO_DOLPHIN_GFX_ERROR.html / EMUVO_JOIN_GAME.html) the light main button of a premium window:
	 * near-white with dark text (the white focus frame: a blue line), the answer the window suggests
	 */
	public static TextView lightButton(Context c, String s, Runnable onClick) {
		TextView b = label(c, s, 14, true);
		b.setTextColor(0xFF14174A);
		b.setGravity(Gravity.CENTER);
		b.setMinHeight(dp(c, 46));
		b.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6));
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			b.setMaxLines(1);
			b.setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
		} else {
			b.setMaxLines(2);
		}
		b.setFocusable(true);
		b.setClickable(true);
		GradientDrawable n = new GradientDrawable();
		n.setColor(0xFFF0F1F5);
		n.setCornerRadius(dp(c, 14));
		GradientDrawable fo = new GradientDrawable();
		fo.setColor(0xFFF0F1F5);
		fo.setCornerRadius(dp(c, 14));
		fo.setStroke(dp(c, 2), 0xFF8FA2FF);
		GradientDrawable pr = new GradientDrawable();
		pr.setColor(0xFFD6D9E3);
		pr.setCornerRadius(dp(c, 14));
		android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
		st.addState(new int[]{android.R.attr.state_pressed}, pr);
		st.addState(new int[]{android.R.attr.state_focused}, fo);
		st.addState(new int[]{}, n);
		b.setBackground(st);
		b.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			onClick.run();
		});
		return b;
	}

	/** the buttons at the bottom right */
	public static LinearLayout buttons(Context c, View... bs) {
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.END);
		boolean grow = !land(c);
		for (int i = 0; i < bs.length; i++) {
			LinearLayout.LayoutParams lp = grow ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
					: new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			if (i > 0) lp.setMarginStart(dp(c, 10));
			r.addView(bs[i], lp);
		}
		return r;
	}

	/** two columns side by side in landscape (left {@code leftWeight} of the width), one under the other in portrait */
	public static LinearLayout columns(Context c, View left, View right, float leftWeight) {
		boolean land = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
		if (land) {
			r.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight));
			LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f - leftWeight);
			rlp.setMarginStart(dp(c, 16));
			r.addView(right, rlp);
		} else {
			r.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			rlp.topMargin = dp(c, 18);
			r.addView(right, rlp);
		}
		return r;
	}

	/** the height of every row of «Игроки» (owner, 2026-12-13: one size, nothing crooked) */
	public static final int ROW_DP = 56;

	private static void oneLine(TextView t) {
		t.setSingleLine(true);
		t.setMaxLines(1);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		t.setIncludeFontPadding(false);
		t.setPadding(0, 1, 0, 1);
	}

	/**
	 * A player's row of «Игроки» (the approved mockups emuvo-java-players / emuvo-console-players): one height for all,
	 * the number and the two lines centred together, each line one line («…» when long). {@code badge}: the number or a
	 * glyph; {@code empty}: dashed (a free place, the ones watching without a place).
	 */
	public static LinearLayout playerRow(Context c, int number, String badgeText, String title, String value, boolean green, boolean empty) {
		LinearLayout r = card(c, null);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPadding(dp(c, 12), 0, dp(c, 14), 0);
		r.setMinimumHeight(dp(c, rowDp(c)));
		TextView b;
		if (empty) {
			// (FP09 №8) a free place: a quiet dashed card and a dashed ring, no orange
			GradientDrawable dash = new GradientDrawable();
			dash.setCornerRadius(dp(c, 14));
			dash.setColor(0x05FFFFFF);
			dash.setStroke(Math.max(1, dp(c, 1)), 0x29FFFFFF, dp(c, 5), dp(c, 4));
			r.setBackground(dash);
			b = label(c, LocaleText.digits(c, badgeText), 14, true);
			b.setGravity(Gravity.CENTER);
			b.setTextColor(text2(c));
			GradientDrawable ring = new GradientDrawable();
			ring.setShape(GradientDrawable.OVAL);
			ring.setColor(0);
			ring.setStroke(Math.max(1, dp(c, 1.5f)), 0x59FFFFFF, dp(c, 4), dp(c, 3));
			b.setBackground(ring);
			b.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		} else {
			b = badge(c, badgeText, ROW_COLOURS[Math.max(0, Math.min(ROW_COLOURS.length - 1, number - 1))], false);
		}
		b.setIncludeFontPadding(false);
		r.addView(b, new LinearLayout.LayoutParams(dp(c, 30), dp(c, 30)));
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.setGravity(Gravity.CENTER_VERTICAL);
		TextView t = label(c, title, 15, true);
		oneLine(t);
		col.addView(t);
		TextView v = label(c, value, 12.5f, false);
		oneLine(v);
		if (green) v.setTextColor(GREEN);
		v.setTag("mb_ui_value");
		col.addView(v);
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		clp.setMarginStart(dp(c, 12));
		r.addView(col, clp);
		return r;
	}

	/**
	 * A row that opens a choice (owner, 2026-12-13 17:36: give or take a place): «⇄» on the right, the press and the
	 * gamepad's focus frame over it.
	 */
	public static void tappable(View row, Runnable onClick) {
		tappable(row, onClick, true);
	}

	/** {@code swap}: «⇄» on the right (giving a place), else «›» (choosing a place) */
	public static void tappable(View row, Runnable onClick, boolean swap) {
		Context c = row.getContext();
		if (!swap && row instanceof LinearLayout) {
			((LinearLayout) row).addView(chevron(c));
		} else if (row instanceof LinearLayout) {
			TextView sw = label(c, "⇄", 15, false);
			sw.setIncludeFontPadding(false);
			((LinearLayout) row).addView(sw);
		}
		row.setForeground(PlatformUi.cardStates(c, dp(c, 14), 0, 0x14FFFFFF, 0));
		row.setFocusable(true);
		row.setClickable(true);
		row.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			onClick.run();
		});
	}

	/** three dots that glow one after another: a place that waits for a phone (still when motion is off) */
	public static View dots(Context c) {
		LinearLayout l = new LinearLayout(c);
		l.setOrientation(LinearLayout.HORIZONTAL);
		l.setGravity(Gravity.CENTER_VERTICAL);
		boolean move = Motion.on(c);
		for (int i = 0; i < 3; i++) {
			View d = new View(c);
			GradientDrawable g = new GradientDrawable();
			g.setShape(GradientDrawable.OVAL);
			g.setColor(0xFFB9C3D9);
			d.setBackground(g);
			d.setAlpha(0.3f);
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 6), dp(c, 6));
			if (i > 0) lp.setMarginStart(dp(c, 4));
			l.addView(d, lp);
			if (move) {
				android.animation.ObjectAnimator an = android.animation.ObjectAnimator.ofFloat(d, View.ALPHA, 0.3f, 1f, 0.3f);
				an.setDuration(1200);
				an.setStartDelay(i * 200L);
				an.setRepeatCount(android.animation.ValueAnimator.INFINITE);
				an.start();
			}
		}
		return l;
	}

	/** a step not yet / now / done (the live steps of the connecting windows; owner, 2026-12-13 18:17) */
	public static final int TODO = 0, NOW = 1, DONE = 2;

	/** One card of live steps (add them with {@link #checkStep}). */
	public static LinearLayout checks(Context c) {
		LinearLayout box = new LinearLayout(c);
		box.setBackground(plainCard(c, 16));
		box.setOrientation(LinearLayout.VERTICAL);
		box.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4));
		return box;
	}

	/**
	 * A live step: its mark (a pale ring, blue «now», green ✓), its name and one short line; {@code extra} (a button)
	 * on the right, or null. A line between steps.
	 */
	public static void checkStep(LinearLayout box, int number, int state, String name, String line, View extra) {
		Context c = box.getContext();
		if (box.getChildCount() > 0) {
			View sep = new View(c);
			sep.setBackgroundColor(0x12FFFFFF);
			LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1)));
			sl.setMarginStart(dp(c, 36));
			box.addView(sep, sl);
		}
		LinearLayout st = new LinearLayout(c);
		st.setOrientation(LinearLayout.HORIZONTAL);
		st.setGravity(Gravity.CENTER_VERTICAL);
		int sp = dp(c, land(c) ? 6 : 10);
		st.setPadding(0, sp, 0, sp);
		TextView mk = label(c, state == DONE ? "✓" : LocaleText.integer(c, number), 12, true);
		mk.setIncludeFontPadding(false);
		mk.setGravity(Gravity.CENTER);
		mk.setTypeface(Typeface.DEFAULT_BOLD);
		GradientDrawable mb = new GradientDrawable();
		mb.setShape(GradientDrawable.OVAL);
		if (state == DONE) {
			mb.setColor(GREEN);
			mk.setTextColor(0xFF0B2A1A);
		} else if (state == NOW) {
			mb.setColor(0xFF7AA2FF);
			mb.setStroke(dp(c, 3), 0x337AA2FF);
			mk.setTextColor(0xFF0B1636);
		} else {
			mb.setColor(0);
			mb.setStroke(Math.max(1, dp(c, 2)), 0x73D6E0FF);
			mk.setTextColor(0x73D6E0FF);
		}
		if (state == DONE) Glyphs.check(mk); // (owner 2026-12-18) the tick as an icon
		mk.setBackground(mb);
		st.addView(mk, new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)));
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		TextView b = label(c, name, 14.5f, true);
		col.addView(b);
		if (line != null && !line.isEmpty()) {
			TextView sm = label(c, line, land(c) ? 12 : 12.5f, false);
			sm.setPadding(0, dp(c, land(c) ? 1 : 2), 0, 0);
			if (state == DONE) sm.setTextColor(0xFFB7F0CF);
			col.addView(sm);
			if (state == TODO) sm.setAlpha(0.5f);
		}
		if (state == TODO) b.setAlpha(0.5f);
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		clp.setMarginStart(dp(c, 12));
		st.addView(col, clp);
		if (extra != null) {
			LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			elp.setMarginStart(dp(c, 8));
			st.addView(extra, elp);
		}
		box.addView(st);
	}

	/** a small white pill button («Открыть», «Включить», «Подключить») */
	public static TextView pill(Context c, String s, Runnable onClick) {
		TextView b = label(c, s, 12.5f, true);
		b.setTextColor(0xFF0B1636);
		b.setIncludeFontPadding(false);
		b.setPadding(dp(c, 12), dp(c, 7), dp(c, 12), dp(c, 7));
		b.setBackground(PlatformUi.cardStates(c, dp(c, 16), 0xFFFFFFFF, 0xFFDDE3F0, 0));
		b.setFocusable(true);
		b.setClickable(true);
		b.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			onClick.run();
		});
		return b;
	}

	/** a heading of a column with one height (the two columns' first cards on one line) */
	public static TextView columnHeading(Context c, String s) {
		TextView t = heading(c, s);
		t.setGravity(Gravity.CENTER_VERTICAL);
		t.setPadding(dp(c, 2), 0, dp(c, 2), 0);
		t.setLayoutParams(headingParams(c));
		markHeading(t);
		return t;
	}

	/** (FP09 №8, owner 2026-12-14 17:02 «оң жақтағылар қисық») every column heading 30 dp high, then the gap: the two columns' first cards on one line */
	/** marks a column's heading (no divider gap under it in {@link #column}) */
	public static final String HEADING = "mb_ui_heading";

	public static void markHeading(View v) {
		v.setTag(R.id.mb_ui_device, HEADING);
	}

	public static LinearLayout.LayoutParams headingParams(Context c) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 30));
		lp.bottomMargin = dp(c, land(c) ? 6 : 10);
		return lp;
	}

	/** a column heading with something on its right (− / + / Авто, a chip), the same 30 dp */
	public static LinearLayout headingRow(Context c, String s, View... right) {
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		TextView t = heading(c, s);
		t.setPadding(dp(c, 2), 0, dp(c, 2), 0);
		r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		for (int i = 0; i < right.length; i++) {
			if (right[i] == null) continue;
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			lp.setMarginStart(dp(c, 6));
			r.addView(right[i], lp);
		}
		r.setLayoutParams(headingParams(c));
		markHeading(r);
		return r;
	}

	/** a small spinner (the search goes on); still when motion is off */
	public static View spinner(Context c) {
		android.widget.ProgressBar p = new android.widget.ProgressBar(c);
		p.setIndeterminate(true);
		p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(text(c)));
		if (!Motion.on(c)) p.setVisibility(View.GONE);
		p.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 14), dp(c, 14)));
		p.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return p;
	}

	/** the place chosen on the left of «Игроки»: framed in the accent blue */
	public static void markChosen(View row) {
		Context c = row.getContext();
		GradientDrawable g = new GradientDrawable();
		g.setColor(0x247AA2FF);
		g.setStroke(Math.max(1, dp(c, 2)), 0xFF7AA2FF);
		g.setCornerRadius(dp(c, 14));
		row.setBackground(g);
	}

	/** a small square (or word) button of a heading: − / + / Авто; {@code on}: the accent green (Авто in use) */
	public static TextView smallButton(Context c, String s, boolean enabled, boolean on, Runnable onClick) {
		TextView b = label(c, s, s.length() > 1 ? 12.5f : 16, true);
		b.setGravity(Gravity.CENTER);
		b.setIncludeFontPadding(false);
		b.setMinWidth(dp(c, 30));
		b.setMinHeight(dp(c, 30));
		b.setPadding(dp(c, s.length() > 1 ? 10 : 0), 0, dp(c, s.length() > 1 ? 10 : 0), 0);
		// (FP09 №8) − / + / Авто one look: the premium card, «Авто» in use the lighter one with ✓
		b.setBackground(PauseMenu.premCard(c, dp(c, 10), on));
		if (on) {
			android.graphics.drawable.Drawable ck = c.getDrawable(R.drawable.mb_p_ic_check);
			if (ck != null) {
				ck = ck.mutate();
				ck.setTint(text(c));
				ck.setBounds(0, 0, dp(c, 12), dp(c, 12));
				b.setCompoundDrawablesRelative(ck, null, null, null);
				b.setCompoundDrawablePadding(dp(c, 4));
			}
		}
		b.setEnabled(enabled);
		b.setAlpha(enabled ? 1f : 0.3f);
		b.setFocusable(enabled);
		b.setClickable(enabled);
		if (enabled) b.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			onClick.run();
		});
		return b;
	}

	/** the players' colours on the rows: 1 blue, 2 orange, 3 green, 4 pink, then yellow, sky, violet, coral */
	private static final int[] ROW_COLOURS = {0xFF6F9BFF, 0xFFFFB46B, 0xFF7FDC9A, 0xFFF28FC2, 0xFFFFD36B, 0xFF8FD0FF, 0xFFC4A0FF, 0xFFFF9A8F};

	/** A way to play together, one in a column: its icon, name, one line (green while it works), «›»; the row opens it. */
	public static LinearLayout wayRow(Context c, String glyph, String name, String note, boolean on, Runnable onClick) {
		LinearLayout r = card(c, onClick);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPadding(dp(c, 8), 0, dp(c, 14), 0);
		r.setMinimumHeight(dp(c, rowDp(c)));
		if (on) {
			android.graphics.drawable.Drawable bg = r.getBackground();
			if (bg instanceof GradientDrawable) ((GradientDrawable) bg).setStroke(Math.max(1, dp(c, 1)), 0x597FDC9A);
		}
		View ic = icon(c, glyph);
		if (ic instanceof TextView) ((TextView) ic).setIncludeFontPadding(false);
		r.addView(ic, new LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)));
		LinearLayout col = new LinearLayout(c);
		col.setOrientation(LinearLayout.VERTICAL);
		col.setGravity(Gravity.CENTER_VERTICAL);
		TextView t = label(c, name, 15, true);
		oneLine(t);
		col.addView(t);
		TextView v = label(c, note, 12.5f, false);
		oneLine(v);
		if (on) v.setTextColor(GREEN);
		v.setTag("mb_ui_value");
		if (note == null || note.isEmpty()) v.setVisibility(View.GONE);
		col.addView(v);
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		clp.setMarginStart(dp(c, 14));
		clp.setMarginEnd(dp(c, 6));
		r.addView(col, clp);
		r.addView(chevron(c));
		return r;
	}

	/** a vertical column with a gap between its children */
	public static LinearLayout column(Context c) {
		// a gap above each child (none under a column's heading: it has its own, the same in every window; FP09 №8)
		LinearLayout l = new LinearLayout(c);
		l.setOrientation(LinearLayout.VERTICAL);
		l.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
			@Override
			public void onChildViewAdded(View parent, View child) {
				int i = l.indexOfChild(child);
				if (i <= 0 || HEADING.equals(l.getChildAt(i - 1).getTag(R.id.mb_ui_device))) return;
				ViewGroup.LayoutParams p = child.getLayoutParams();
				if (p instanceof LinearLayout.LayoutParams) {
					LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) p;
					lp.topMargin = Math.max(lp.topMargin, dp(c, gapDp(c)));
				}
			}

			@Override
			public void onChildViewRemoved(View parent, View child) {
			}
		});
		return l;
	}

}
