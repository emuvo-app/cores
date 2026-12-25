/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.annotation.DrawableRes;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;


/**
 * Settings rows (title, current value, short explanation) in the console style: dark blue-grey
 * gradient, light text, thin lines between rows, a thin light border around the row that has
 * the D-pad / keyboard focus. Used by Settings, Graphics, Controls, the emulator options and the
 * PSP settings, so all of them look the same.
 * <p>
 * Containers made by {@link #screen} or {@link #page} (and everything inside them) get the console
 * look. Rows added to any other container (e.g. a dialog of the game screen) keep following the
 * app theme, as before.
 */
public final class SettingsRows {
	private SettingsRows() {
	}

	/**
	 * MASTER-06 text tokens (NIGHT 02): one name for the same size with the same purpose, values unchanged.
	 * The rows and the ✓ of the one-choice windows (UI-87.10 / UI-87.5: choice, actions, ConfirmDialogs.choiceRow).
	 */
	public static final float SP_CHOICE_ROW = PlatformUi.SP_CHOICE_ROW, SP_CHOICE_CHECK = PlatformUi.SP_CHOICE_CHECK;
	/**
	 * MASTER-06 spacing tokens (NIGHT 06, B8 — the owner's 4 / 8 dp grid), in dp: paddings, margins and the gaps
	 * between rows, cards, headings and groups. GAP_HAIR (2) is the one micro step kept off the 4 dp grid: the
	 * hairline gaps between stacked rows (4 would double them). Sizes that are not spacings (insets, the game
	 * picture, the controls' coordinates, 1 dp border insets, touch targets) are not on these tokens.
	 * tools/audit/spacing_grid.py puts the literals on the grid and on these names.
	 */
	public static final int GAP_HAIR = PlatformUi.GAP_HAIR, GAP_XS = PlatformUi.GAP_XS, GAP_S = PlatformUi.GAP_S,
			GAP_M = PlatformUi.GAP_M, GAP_L = PlatformUi.GAP_L, GAP_XL = PlatformUi.GAP_XL, GAP_XXL = PlatformUi.GAP_XXL,
			GAP_3XL = PlatformUi.GAP_3XL; // (CDC-9: the values live in PlatformUi, android.* only, for :n64)
	/**
	 * MASTER-06 text tokens (NIGHT 05, DS-3): the same values as before, one name per purpose (sp).
	 * SP_TITLE: a window's title (PauseMenu panel / dress). SP_SECONDARY: the muted line under a title or a
	 * row's name (subtitle, status, the console under a game's name). SP_ROW: a settings row's name (slider,
	 * one-choice line). SP_VALUE: a setting's current value. SP_ROW_NOTE: the explanation under a row.
	 * SP_BUTTON: the text of the dialogs' buttons (SettingsRows.button, NetDialogs). Sizes used once, or
	 * the same number for another purpose, stay where they are (map: docs/audit/NIGHT5/DS_NIGHT5.md).
	 */
	public static final float SP_TITLE = PlatformUi.SP_TITLE, SP_SECONDARY = PlatformUi.SP_SECONDARY,
			SP_ROW = PlatformUi.SP_ROW, SP_VALUE = PlatformUi.SP_VALUE, SP_ROW_NOTE = PlatformUi.SP_ROW_NOTE,
			SP_BUTTON = PlatformUi.SP_BUTTON;

	/**
	 * MASTER-06 (NIGHT 05, DS-6): the gamepad's focus frame of the app's controls — one thin white rounded frame
	 * (UI-76): transparent, corner {@code radiusDp}, a 1.5 dp line in mb_g_focus. One implementation for
	 * ConfirmDialogs, NetDialogs and PadEditor (three identical copies before).
	 */
	public static android.graphics.drawable.GradientDrawable focusFrame(Context c, float radiusDp) {
		return PlatformUi.focusFrame(c, radiusDp); // CDC-9: android.* only, also for :n64
	}

	/**
	 * MASTER-06 (NIGHT 05, DS-7): a card's / line's look with the three states the app's windows use: the
	 * gamepad's focus = the same fill with a thin white frame (1.5 dp, mb_g_focus); pressed = {@code pressed}
	 * fill; normal = {@code fill}; a 1 dp line in {@code line} on pressed and normal (0: no line). Corner
	 * {@code radiusPx}. One implementation for PauseMenu.selector, GamepadPair.card, ScreenQuick.choiceBg.
	 */
	public static android.graphics.drawable.StateListDrawable cardStates(Context c, float radiusPx, int fill,
																		int pressed, int line) {
		return PlatformUi.cardStates(c, radiusPx, fill, pressed, line); // CDC-9: android.* only, also for :n64
	}

	public static int dp(Context c, float v) {
		return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
	}

	// ------------------------------------------------------------------ screens

	/**
	 * Dark console look for an activity: gradient window background, transparent action bar, light
	 * text and controls, dark dialogs. Call after super.onCreate().
	 */
	public static void applyTheme(Activity a) {
		a.getTheme().applyStyle(R.style.MbUiOverlay, true);
		// UI-88.4: the app's one background (the main screen's palette, still), not mb_ui_bg
		a.getWindow().setBackgroundDrawable(AppBackground.create(a));
		if (a instanceof AppCompatActivity) {
			ActionBar ab = ((AppCompatActivity) a).getSupportActionBar();
			if (ab != null) {
				ab.setBackgroundDrawable(new ColorDrawable(0));
				ab.setElevation(0);
			}
		}
	}

	/** Makes a scrolling, width-limited console-style column the activity's content and returns it. */
	public static LinearLayout screen(Activity a) {
		applyTheme(a);
		ScrollView scroll = new ScrollView(a);
		scroll.setFillViewport(true);
		scroll.setClipToPadding(false);
		LinearLayout outer = new LinearLayout(a);
		outer.setGravity(Gravity.CENTER_HORIZONTAL);
		LinearLayout list = page(a);
		list.setPadding(dp(a, GAP_S), dp(a, GAP_XS), dp(a, GAP_S), dp(a, GAP_XXL));
		// keep lines readable on wide landscape screens
		int max = dp(a, 720);
		int width = a.getResources().getDisplayMetrics().widthPixels;
		outer.addView(list, new LinearLayout.LayoutParams(Math.min(max, width), ViewGroup.LayoutParams.WRAP_CONTENT));
		scroll.addView(outer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		a.setContentView(scroll);
		return list;
	}

	/** A vertical container whose rows get the console look (lines between rows). */
	public static LinearLayout page(Context c) {
		LinearLayout list = new LinearLayout(c);
		list.setOrientation(LinearLayout.VERTICAL);
		list.setTag(R.id.mb_ui_console, Boolean.TRUE);
		dividers(list);
		return list;
	}

	private static void dividers(LinearLayout list) {
		list.setDividerDrawable(ContextCompat.getDrawable(list.getContext(), R.drawable.mb_ui_divider));
		list.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
	}

	/** True if the view is inside a console-style container. */
	public static boolean isConsoleStyle(View v) {
		View cur = v;
		while (cur != null) {
			if (cur.getTag(R.id.mb_ui_console) != null) return true;
			ViewParent p = cur.getParent();
			cur = p instanceof View ? (View) p : null;
		}
		return false;
	}

	/** True inside the graphite settings (UI-56: SettingsActivity tags its panes). */
	public static boolean isGraphite(View v) {
		View cur = v;
		while (cur != null) {
			if (cur.getTag(R.id.mb_ui_graphite) != null) return true;
			ViewParent p = cur.getParent();
			cur = p instanceof View ? (View) p : null;
		}
		return false;
	}

	/** Console-style containers made by callers (e.g. a sub-list added to a page) also get lines. */
	private static void prepare(LinearLayout list) {
		if (list.getShowDividers() == LinearLayout.SHOW_DIVIDER_NONE
				&& list.getOrientation() == LinearLayout.VERTICAL) {
			dividers(list);
		}
		// graphite (UI-56): the thin lines only inside cards; none between a page's cards and headers
		if (list.getTag(R.id.mb_ui_graphite) != null && list.getOrientation() == LinearLayout.VERTICAL) {
			list.setDividerDrawable(ContextCompat.getDrawable(list.getContext(), R.drawable.mb_g_divider));
			// a page of cards: no lines between its headings and cards; a card, or a page of plain
			// rows (the sections not redrawn yet): thin lines between the rows
			list.setShowDividers(CARDS.equals(list.getTag(R.id.mb_ui_graphite))
					? LinearLayout.SHOW_DIVIDER_NONE : LinearLayout.SHOW_DIVIDER_MIDDLE);
		}
	}

	// ------------------------------------------------------------------ graphite (UI-56)

	/** Tag values: a card (lines between its rows); a page made of cards (none between them). */
	private static final String CARD = "card", CARDS = "cards";

	/** A graphite page or pane: its rows, switches, headers and cards in the graphite look. */
	public static void graphite(View v) {
		v.setTag(R.id.mb_ui_graphite, Boolean.TRUE);
		v.setTag(R.id.mb_ui_console, Boolean.TRUE);
	}

	/**
	 * A card in a graphite page: the rows added to it share one rounded, faintly lit box with thin
	 * lines between them. Returns the card (add rows to it with the usual calls).
	 */
	public static LinearLayout card(LinearLayout page) {
		Context c = page.getContext();
		if (page.getTag(R.id.mb_ui_graphite) != null) {
			page.setTag(R.id.mb_ui_graphite, CARDS);
			page.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
		}
		LinearLayout card = makeCard(c);
		page.addView(card, cardLp(c));
		return card;
	}

	private static LinearLayout makeCard(Context c) {
		LinearLayout card = new LinearLayout(c);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setTag(R.id.mb_ui_graphite, CARD);
		card.setTag(R.id.mb_ui_console, Boolean.TRUE);
		if (dustLook) card.setBackground(dustBox(c, false, 16));
		else card.setBackgroundResource(R.drawable.mb_g_card);
		card.setDividerDrawable(ContextCompat.getDrawable(c, R.drawable.mb_g_divider));
		card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
		card.setDividerPadding(dp(c, 16)); // FP09 №16: the lines between rows 16 dp in from both sides
		int p = dp(c, 1);
		card.setPadding(p, p, p, p);
		return card;
	}

	private static LinearLayout.LayoutParams cardLp(Context c) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		// UI-87.2: 2 + 6 = 8 dp between two cards, heading (6 dp under it) + 2 = 8 dp to its card
		lp.topMargin = dp(c, GAP_HAIR);
		lp.bottomMargin = dp(c, 12); // FP09 №16: 12 dp between cards (was 8)
		return lp;
	}

	/**
	 * The settings over an animated dust (owner, 2026-12-01): cards, section cards, tiles and the
	 * left pane's rows only a faint white (4 %), the chosen one 14 %, the line as before — nothing
	 * else over the dust. Set by the settings screen while a dust shows; false elsewhere.
	 */
	public static boolean dustLook;

	/** The dust look's box: white 4 % (14 % when activated / pressed), the usual thin line. */
	public static android.graphics.drawable.Drawable dustBox(Context c, boolean nav, int radiusDp) {
		// FP09 №16 (owner, 2026-12-14 «Енгіз»): the premium card of the menus — a little lighter at its top, one thin
		// line; the open section the lighter card with its line
		android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
		s.addState(new int[]{android.R.attr.state_pressed}, dustShape(c, 0x24FFFFFF, nav ? 0 : color(c, R.color.mb_g_line), radiusDp));
		s.addState(new int[]{android.R.attr.state_activated}, premShape(c, 0x29FFFFFF, 0x1AFFFFFF, 0x38FFFFFF, radiusDp));
		s.addState(new int[]{}, nav ? dustShape(c, 0, 0, radiusDp) : premShape(c, 0x0FFFFFFF, 0x08FFFFFF, color(c, R.color.mb_g_line), radiusDp));
		return s;
	}

	private static android.graphics.drawable.GradientDrawable premShape(Context c, int top, int bottom, int line, int radiusDp) {
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
				android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
		g.setCornerRadius(dp(c, radiusDp));
		if (line != 0) g.setStroke(Math.max(1, dp(c, 1)), line);
		return g;
	}

	private static boolean land(Context c) {
		return c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
	}

	private static android.graphics.drawable.GradientDrawable dustShape(Context c, int fill, int line, int radiusDp) {
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setColor(fill);
		g.setCornerRadius(dp(c, radiusDp));
		if (line != 0) g.setStroke(Math.max(1, dp(c, 1)), line);
		return g;
	}

	/** Marks a settings row (rows, switches, sliders): {@link #cardify} puts them into cards. */
	private static void markRow(View row) {
		row.setTag(R.id.mb_ui_row_kind, "row");
	}

	/**
	 * UI-58: the rows of a page drawn the usual way (ConsolePage, PSP, Java) go into graphite cards —
	 * each run of rows one card; headings, notes, tabs and buttons stay between the cards. Every
	 * vertical list under {@code root}; again whenever the page drew new rows (no-op otherwise).
	 */
	public static void cardify(ViewGroup root) {
		if (root instanceof LinearLayout && ((LinearLayout) root).getOrientation() == LinearLayout.VERTICAL
				&& root.getTag(R.id.mb_ui_graphite) != CARD) {
			LinearLayout list = (LinearLayout) root;
			boolean any = false;
			for (int i = 0; i < list.getChildCount(); i++) if (list.getChildAt(i).getTag(R.id.mb_ui_row_kind) != null) any = true;
			if (any) {
				Context c = list.getContext();
				list.setTag(R.id.mb_ui_graphite, CARDS);
				list.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
				LinearLayout card = null;
				for (int i = 0; i < list.getChildCount(); i++) {
					View v = list.getChildAt(i);
					if (v.getTag(R.id.mb_ui_row_kind) == null) {
						card = null;
						continue;
					}
					list.removeViewAt(i);
					if (card == null) {
						card = makeCard(c);
						list.addView(card, i, cardLp(c));
					} else {
						i--;
					}
					card.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
							ViewGroup.LayoutParams.WRAP_CONTENT));
				}
			}
		}
		for (int i = 0; i < root.getChildCount(); i++) {
			View v = root.getChildAt(i);
			if (v instanceof ViewGroup && v.getTag(R.id.mb_ui_graphite) != CARD) cardify((ViewGroup) v);
		}
	}

	/** The screen is the graphite settings ({@link #markGraphiteScreen}). */
	public static boolean isGraphiteScreen(Context c) {
		if (!(c instanceof Activity)) return false;
		return "graphite".equals(((Activity) c).getWindow().getDecorView().getTag(R.id.mb_ui_row_kind));
	}

	/**
	 * A screen opened from the graphite settings in their look (UI-59: the gamepads' screens): the
	 * graphite background and dialogs, its choice lists {@link #choice} lists. Before the content.
	 */
	public static void graphiteScreen(Activity a) {
		a.getTheme().applyStyle(R.style.MbGraphiteOverlay, true);
		// UI-88.4: the app's one background (the main screen's palette, still), not GraphiteBg
		a.getWindow().setBackgroundDrawable(AppBackground.create(a));
		markGraphiteScreen(a);
	}

	/** Marks the graphite settings screen (its choice lists are {@link #choice} lists). */
	public static void markGraphiteScreen(Activity a) {
		a.getWindow().getDecorView().setTag(R.id.mb_ui_row_kind, "graphite");
	}

	/**
	 * A section as a card of its own (the settings' list, portrait): the outline icon, the name with
	 * a short description under it, › at the end.
	 */
	public static View sectionCard(LinearLayout list, @DrawableRes int icon, String title, String description, Runnable onClick) {
		Context c = list.getContext();
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		if (dustLook) row.setBackground(dustBox(c, false, 12));
		else row.setBackgroundResource(R.drawable.mb_g_card_item);
		// UI-87.2: 16 dp inside on both sides (the chevron's side was 12)
		row.setPadding(dp(c, GAP_L), dp(c, GAP_M), dp(c, GAP_L), dp(c, GAP_M));
		row.setMinimumHeight(dp(c, 67));
		ImageView iv = new ImageView(c);
		iv.setImageResource(icon);
		iv.setColorFilter(color(c, R.color.mb_g_icon));
		iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22));
		ilp.setMarginEnd(dp(c, GAP_M)); // UI-87.2: icon → text 12 dp, as in the rows (was 16)
		row.addView(iv, ilp);
		LinearLayout texts = new LinearLayout(c);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setText(title);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setTextColor(color(c, R.color.mb_g_text));
		texts.addView(t);
		if (description != null) {
			TextView d = new TextView(c);
			d.setText(description);
			d.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_ROW_NOTE);
			d.setTextColor(color(c, R.color.mb_g_text2));
			d.setPadding(0, dp(c, GAP_XS), 0, 0); // UI-87.2: name → description 4 dp (was 3)
			texts.addView(d);
		}
		row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		ImageView chevron = new ImageView(c);
		chevron.setImageResource(R.drawable.mb_g_chevron);
		chevron.setColorFilter(color(c, R.color.mb_g_text2));
		// UI-87.5: 16 dp as every other › of the settings (was 18)
		row.addView(chevron, new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16)));
		row.setFocusable(true);
		row.setClickable(true);
		row.setOnClickListener(v -> {
			if (!firstTap()) return; // MASTER-05: a quick second tap opened the window twice
			UiSound.play(v.getContext(), UiSound.CONFIRM);
			onClick.run();
		});
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		lp.bottomMargin = dp(c, GAP_S); // UI-87.2: 8 dp between the section cards (was 9)
		list.addView(row, lp);
		tv(row, 72);
		return row;
	}

	/** A section of the left pane (landscape): icon and name, the open one on a neutral grey. */
	public static View navItem(LinearLayout list, @DrawableRes int icon, String title, Runnable onClick) {
		Context c = list.getContext();
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		if (dustLook) row.setBackground(dustBox(c, true, 12));
		else row.setBackgroundResource(R.drawable.mb_g_nav_bg);
		// FP09 №16: 44 dp, the icon and the name on one line with «←» and the title above
		row.setPadding(dp(c, 12), dp(c, GAP_XS), dp(c, GAP_M), dp(c, GAP_XS));
		row.setMinimumHeight(dp(c, 44));
		ImageView iv = new ImageView(c);
		iv.setImageResource(icon);
		iv.setColorFilter(color(c, R.color.mb_g_icon));
		iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
		ilp.setMarginEnd(dp(c, GAP_L)); // the names start under the title above (12 + 12 + 20 + 16 = 60 dp)
		row.addView(iv, ilp);
		TextView t = new TextView(c);
		t.setText(title);
		t.setMaxLines(2);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setTextColor(color(c, R.color.mb_g_text));
		row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		row.setFocusable(true);
		row.setClickable(true);
		row.setOnClickListener(v -> {
			if (!firstTap()) return; // MASTER-05: a quick second tap opened the window twice
			UiSound.play(v.getContext(), UiSound.CONFIRM);
			onClick.run();
		});
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		lp.bottomMargin = dp(c, GAP_HAIR);
		list.addView(row, lp);
		tv(row, 52);
		return row;
	}

	/** A small colour circle (a thin light ring round it, so black shows on graphite). */
	public static android.graphics.drawable.GradientDrawable colorDot(Context c, int color) {
		android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
		d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
		d.setColor(color);
		d.setStroke(Math.max(1, dp(c, 1)), 0x33FFFFFF);
		int size = dp(c, 14);
		d.setSize(size, size);
		d.setBounds(0, 0, size, size);
		return d;
	}

	/** A small status dot without a ring (UI-59: «Подключён»). */
	public static android.graphics.drawable.GradientDrawable colorDot(Context c, int color, int size) {
		android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
		d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
		d.setColor(color);
		d.setSize(size, size);
		d.setBounds(0, 0, size, size);
		return d;
	}

	/** A row's value with a colour circle before it (UI-57: «Цвет фона»). */
	public static void valueDot(View row, int color) {
		TextView v = row.findViewWithTag("mb_ui_value");
		if (v == null) return;
		v.setCompoundDrawablesRelative(colorDot(row.getContext(), color), null, null, null);
		v.setCompoundDrawablePadding(dp(row.getContext(), 10));
		v.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
	}

	/**
	 * A graphite choice window (UI-57): one row per value — a colour circle (colors, or null for
	 * none), the name, ✓ at the current one. The gamepad moves through the rows (one thin white frame
	 * on the focused row: this window has no GamepadNav of its own), A chooses, B closes; the row it
	 * was opened from gets the focus back (Android).
	 */
	public static void choice(Activity a, String title, String[] names, @Nullable int[] colors, int checked, OnSlide pick) {
		View[] dots = null;
		if (colors != null) {
			dots = new View[names.length];
			for (int i = 0; i < names.length && i < colors.length; i++) {
				dots[i] = new View(a);
				dots[i].setBackground(colorDot(a, colors[i]));
			}
		}
		choice(a, title, names, dots, dp(a, 14), dp(a, 14), checked, pick);
	}

	/** {@link #choice} with a view before each name (a colour dot, a small preview…) of the given size. */
	public static void choice(Activity a, String title, String[] names, @Nullable View[] leads, int leadW, int leadH,
							  int checked, OnSlide pick) {
		// UI-86.1: the values in one card (ConfirmDialogs.choiceRow: name, note on a second line,
		// white ✓, the chosen row a little lighter), the graphite window with Cancel across it
		androidx.appcompat.app.AlertDialog[] dlg = new androidx.appcompat.app.AlertDialog[1];
		LinearLayout list = ConfirmDialogs.choiceCard(a);
		View first = null;
		for (int i = 0; i < names.length; i++) {
			int which = i;
			View dot = leads != null && i < leads.length ? leads[i] : null;
			String label = names[i];
			int nl = label.indexOf('\n');
			View row = ConfirmDialogs.choiceRow(a, nl > 0 ? label.substring(0, nl) : label, nl > 0 ? label.substring(nl + 1) : null,
					dot, leadW, leadH, i == checked, v -> {
						UiSound.play(v.getContext(), UiSound.CONFIRM);
						if (dlg[0] != null) dlg[0].dismiss();
						pick.slid(which);
					});
			row.setContentDescription(names[i]);
			if (i == checked) first = row;
			list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		dlg[0] = new app.emuvo.common.MbAlert.Builder(a, R.style.MbGraphiteDialog)
				.setTitle(title)
				.setView(ConfirmDialogs.choiceScroll(a, list))
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		// gamepad: A on the focused row, B closes (as the settings screens)
		dlg[0].setOnKeyListener((d, keyCode, ev) -> {
			if (keyCode == KeyEvent.KEYCODE_BUTTON_B && ev.getAction() == KeyEvent.ACTION_UP) {
				d.dismiss();
				return true;
			}
			if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
				if (ev.getAction() == KeyEvent.ACTION_UP) {
					View f = dlg[0].getCurrentFocus();
					if (f != null) f.performClick();
				}
				return true;
			}
			return false;
		});
		// styled before it is shown (owner, 2026-12-12 02:39): its panel, width and buttons set after show() changed
		// the window while it was coming up — it jumped. create() builds its views, so all of it is set first.
		dlg[0].create();
		ConfirmDialogs.notice(dlg[0]);
		boolean tvPanel = TvMode.is(a) && dlg[0].getWindow() != null;
		if (tvPanel) {
			// TV (EMUVO_TV_SETTINGS.html): the list as a panel along the right edge, full height, large lines
			for (int i = 0; i < list.getChildCount(); i++) tv(list.getChildAt(i), 56);
			dlg[0].getWindow().setGravity(Gravity.END | Gravity.FILL_VERTICAL);
		}
		dlg[0].show();
		if (tvPanel) dlg[0].getWindow().setLayout(dp(a, 420), ViewGroup.LayoutParams.MATCH_PARENT);
		View start = first != null ? first : list.getChildCount() > 0 ? list.getChildAt(0) : null;
		if (start != null) start.requestFocus();
	}

	/**
	 * A graphite window of lines (UI-60: a game in «Игры и память»): a name and its value on each
	 * line; a line with an action has › and closes the window before it runs. The gamepad moves
	 * through the lines with an action (one thin white frame), A runs, B closes.
	 */
	public static void actions(Activity a, String title, @Nullable String subtitle, String[] names, String[] values,
							   Runnable[] actions) {
		actions(a, title, subtitle, names, values, actions, android.R.string.cancel);
	}

	/** {@link #actions} with its own button (UI-61: «OK» under a list to read). */
	public static void actions(Activity a, String title, @Nullable String subtitle, String[] names, String[] values,
							   Runnable[] actions, int button) {
		androidx.appcompat.app.AlertDialog[] dlg = new androidx.appcompat.app.AlertDialog[1];
		LinearLayout list = new LinearLayout(a);
		list.setOrientation(LinearLayout.VERTICAL);
		list.setPadding(dp(a, GAP_M), dp(a, GAP_XS), dp(a, GAP_M), dp(a, GAP_XS));
		if (subtitle != null) {
			TextView sub = new TextView(a);
			sub.setText(subtitle);
			sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_SECONDARY);
			sub.setTextColor(color(a, R.color.mb_g_text2));
			sub.setPadding(dp(a, GAP_L), 0, dp(a, GAP_L), dp(a, GAP_S));
			list.addView(sub);
		}
		View first = null;
		for (int i = 0; i < names.length; i++) {
			Runnable run = actions[i];
			LinearLayout row = new LinearLayout(a);
			row.setOrientation(LinearLayout.HORIZONTAL);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setPadding(dp(a, GAP_L), dp(a, GAP_M), dp(a, GAP_L), dp(a, GAP_M));
			row.setMinimumHeight(dp(a, 50));
			row.setBackgroundResource(R.drawable.mb_g_choice_bg);
			TextView t = new TextView(a);
			t.setText(names[i]);
			// UI-87.10: 15.5 sp as the one-choice windows' rows (ConfirmDialogs.choiceRow; was 15)
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_CHOICE_ROW);
			t.setTextColor(color(a, R.color.mb_g_text));
			row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			if (values[i] != null) {
				TextView v = new TextView(a);
				v.setText(values[i]);
				v.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_VALUE);
				v.setTextColor(color(a, R.color.mb_g_text2));
				v.setGravity(Gravity.END);
				LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
						ViewGroup.LayoutParams.WRAP_CONTENT);
				vlp.setMarginStart(dp(a, GAP_M));
				row.addView(v, vlp);
			}
			if (run != null) {
				ImageView chevron = new ImageView(a);
				chevron.setImageResource(R.drawable.mb_g_chevron);
				chevron.setColorFilter(color(a, R.color.mb_g_text2));
				LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(a, 16), dp(a, 16));
				clp.setMarginStart(dp(a, GAP_S));
				row.addView(chevron, clp);
				row.setFocusable(true);
				row.setClickable(true);
				row.setOnClickListener(v -> {
					UiSound.play(v.getContext(), UiSound.CONFIRM);
					if (dlg[0] != null) dlg[0].dismiss();
					run.run();
				});
				if (first == null) first = row;
			}
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			lp.topMargin = dp(a, GAP_HAIR);
			list.addView(row, lp);
		}
		ScrollView scroll = new ScrollView(a);
		scroll.addView(list);
		dlg[0] = new app.emuvo.common.MbAlert.Builder(a, R.style.MbGraphiteDialog)
				.setTitle(title)
				.setView(scroll)
				.setNegativeButton(button, null)
				.create();
		dlg[0].setOnKeyListener((d, keyCode, ev) -> {
			if (keyCode == KeyEvent.KEYCODE_BUTTON_B && ev.getAction() == KeyEvent.ACTION_UP) {
				d.dismiss();
				return true;
			}
			if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
				if (ev.getAction() == KeyEvent.ACTION_UP) {
					View f = dlg[0].getCurrentFocus();
					if (f != null) f.performClick();
				}
				return true;
			}
			return false;
		});
		dlg[0].show();
		ConfirmDialogs.auto(dlg[0]); // (owner, 2026-12-15 «Енгіз», EMUVO_OLD_WINDOWS.html) the premium look
		if (first != null) first.requestFocus();
	}

	/**
	 * A graphite window of lines to keep or not (UI-61: the pinned sites): ✓ at the ones kept, a
	 * tap (or A) turns it on or off; OK applies, Cancel / B leaves all as it was.
	 */
	public static void multiChoice(Activity a, String title, String[] names, boolean[] checked, Runnable ok) {
		LinearLayout list = new LinearLayout(a);
		list.setOrientation(LinearLayout.VERTICAL);
		list.setPadding(dp(a, GAP_M), dp(a, GAP_XS), dp(a, GAP_M), dp(a, GAP_XS));
		for (int i = 0; i < names.length; i++) {
			int which = i;
			LinearLayout row = new LinearLayout(a);
			row.setOrientation(LinearLayout.HORIZONTAL);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setPadding(dp(a, GAP_L), dp(a, GAP_M), dp(a, GAP_L), dp(a, GAP_M));
			row.setMinimumHeight(dp(a, 50));
			row.setBackgroundResource(R.drawable.mb_g_choice_bg);
			row.setFocusable(true);
			row.setClickable(true);
			TextView t = new TextView(a);
			t.setText(names[i]);
			// UI-87.10: 15.5 sp as the one-choice windows' rows (ConfirmDialogs.choiceRow; was 15)
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_CHOICE_ROW);
			t.setTextColor(color(a, R.color.mb_g_text));
			row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			TextView check = new TextView(a);
			check.setText("\u2713");
			// UI-87.5: the same ✓ as the one-choice lists (ConfirmDialogs.choiceRow, 17; was 16)
			check.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_CHOICE_CHECK);
			check.setTextColor(color(a, R.color.mb_g_text));
			check.setVisibility(checked[i] ? View.VISIBLE : View.INVISIBLE);
			LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			clp.setMarginStart(dp(a, GAP_M));
			row.addView(check, clp);
			row.setContentDescription(names[i]);
			row.setOnClickListener(v -> {
				checked[which] = !checked[which];
				check.setVisibility(checked[which] ? View.VISIBLE : View.INVISIBLE);
				UiSound.play(v.getContext(), checked[which] ? UiSound.TOGGLE_ON : UiSound.TOGGLE_OFF);
			});
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			lp.topMargin = dp(a, GAP_HAIR);
			list.addView(row, lp);
		}
		ScrollView scroll = new ScrollView(a);
		scroll.addView(list);
		androidx.appcompat.app.AlertDialog d = new app.emuvo.common.MbAlert.Builder(a, R.style.MbGraphiteDialog)
				.setTitle(title)
				.setView(scroll)
				.setPositiveButton(android.R.string.ok, (x, w) -> ok.run())
				.setNegativeButton(android.R.string.cancel, null)
				.create();
		d.setOnKeyListener((x, keyCode, ev) -> {
			if (keyCode == KeyEvent.KEYCODE_BUTTON_B && ev.getAction() == KeyEvent.ACTION_UP) {
				x.dismiss();
				return true;
			}
			if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
				if (ev.getAction() == KeyEvent.ACTION_UP) {
					View f = d.getCurrentFocus();
					if (f != null) f.performClick();
				}
				return true;
			}
			return false;
		});
		d.show();
		ConfirmDialogs.auto(d); // (2026-12-15) the premium look
		if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
	}

	/**
	 * A choice list: on the graphite settings screen the graphite list with ✓ ({@link #choice});
	 * elsewhere false (the caller shows its own list).
	 */
	public static boolean graphiteChoice(Context c, String title, String[] names, int checked, OnSlide pick) {
		if (!isGraphiteScreen(c)) return false;
		choice((Activity) c, title, names, null, checked, pick);
		return true;
	}

	/**
	 * A device's row (UI-59, the gamepads' section): a line icon on the left, the device's whole
	 * name (on more lines when long, never cut), its state under the name with a small green dot
	 * when it is connected, › when the row opens something. The explanation (note) opens with a long
	 * press, as on the other rows, so the settings search still finds its words.
	 */
	public static View deviceRow(LinearLayout list, @DrawableRes int icon, String name, @Nullable String status,
								 boolean online, @Nullable String note, @Nullable Runnable onClick) {
		Context c = list.getContext();
		prepare(list);
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPadding(dp(c, GAP_L), dp(c, GAP_M), dp(c, GAP_L), dp(c, GAP_M));
		row.setMinimumHeight(dp(c, 60));
		row.setBackgroundResource(R.drawable.mb_g_row_bg);
		// (icon 0: no icon — UI-62's «ID установки», the value under the name)
		if (icon != 0) {
			ImageView iv = new ImageView(c);
			iv.setImageResource(icon);
			iv.setColorFilter(color(c, R.color.mb_g_icon));
			iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22));
			ilp.setMarginEnd(dp(c, GAP_M)); // UI-87.5: icon → text 12 dp as in the other rows (was 16)
			row.addView(iv, ilp);
		}
		LinearLayout texts = new LinearLayout(c);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_ROW);
		t.setTextColor(color(c, R.color.mb_g_text));
		t.setText(name);
		texts.addView(t);
		if (status != null) {
			TextView st = new TextView(c);
			st.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_SECONDARY);
			st.setTextColor(color(c, R.color.mb_g_text2));
			st.setText(status);
			st.setTag("mb_ui_value");
			if (online) {
				st.setCompoundDrawablesRelative(colorDot(c, 0xFF5FC98A, dp(c, 7)), null, null, null);
				st.setCompoundDrawablePadding(dp(c, 8));
			}
			st.setGravity(Gravity.CENTER_VERTICAL);
			LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			slp.topMargin = dp(c, GAP_XS);
			texts.addView(st, slp);
		}
		if (note != null) {
			TextView n = new TextView(c);
			n.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_ROW_NOTE);
			n.setTextColor(color(c, R.color.mb_g_text2));
			n.setText(note);
			n.setTag("mb_ui_note");
			n.setLineSpacing(0, 1.1f);
			n.setPadding(dp(c, GAP_S), dp(c, GAP_S), dp(c, GAP_S), dp(c, GAP_S));
			android.graphics.drawable.GradientDrawable nb = new android.graphics.drawable.GradientDrawable();
			nb.setColor(0x33000000);
			nb.setCornerRadius(dp(c, 8));
			nb.setStroke(Math.max(1, dp(c, 1)), color(c, R.color.mb_g_line));
			n.setBackground(nb);
			n.setVisibility(View.GONE);
			LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			nlp.topMargin = dp(c, GAP_S);
			texts.addView(n, nlp);
			row.setOnLongClickListener(v -> {
				n.setVisibility(n.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
				return true;
			});
		}
		row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		if (onClick != null) {
			ImageView chevron = new ImageView(c);
			chevron.setImageResource(R.drawable.mb_g_chevron);
			chevron.setColorFilter(color(c, R.color.mb_g_text2));
			LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16));
			clp.setMarginStart(dp(c, GAP_S));
			row.addView(chevron, clp);
			row.setFocusable(true);
			row.setOnClickListener(v -> {
				UiSound.play(v.getContext(), UiSound.CONFIRM);
				onClick.run();
			});
		}
		list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		tv(row, 64);
		return row;
	}

	/**
	 * UX/UI decision 16 (2026-12-19): a device whose state is known — the green dot and «Подключён» when
	 * connected (as {@link #deviceRow}), a grey dot beside the «not connected» text otherwise. The dot is a
	 * drawn circle (no emoji); the words say the state too, so the colour is never the only sign.
	 */
	public static View statusRow(LinearLayout list, @DrawableRes int icon, String name, String status,
								 boolean online, @Nullable String note, @Nullable Runnable onClick) {
		View row = deviceRow(list, icon, name, status, online, note, onClick);
		if (!online) {
			TextView st = row.findViewWithTag("mb_ui_value");
			if (st != null) {
				Context c = list.getContext();
				st.setCompoundDrawablesRelative(colorDot(c, 0xFF8A8F9A, dp(c, 7)), null, null, null);
				st.setCompoundDrawablePadding(dp(c, 8));
			}
		}
		return row;
	}

	/** The graphite switch colours: on — light track, dark knob; off — dark track, light knob. */
	public static void graphiteSwitch(SwitchCompat sw) {
		Context c = sw.getContext();
		int[][] st = {{android.R.attr.state_checked}, {}};
		sw.setThumbTintList(new android.content.res.ColorStateList(st,
				new int[]{color(c, R.color.mb_g_on_thumb), color(c, R.color.mb_g_off_thumb)}));
		sw.setTrackTintList(new android.content.res.ColorStateList(st,
				new int[]{color(c, R.color.mb_g_on_track), color(c, R.color.mb_g_off_track)}));
		sw.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
	}

	public interface OnSlide {
		void slid(int index);
	}

	/**
	 * A slider row (graphite): the name, a slider over the given values, the value at the end. The
	 * d-pad / stick ← → move it when the row is focused; the change is kept when let go.
	 */
	public static View slider(LinearLayout list, String title, String[] labels, int index, boolean enabled, OnSlide onSlide) {
		Context c = list.getContext();
		prepare(list);
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPadding(dp(c, GAP_L), dp(c, GAP_S), dp(c, GAP_L), dp(c, GAP_S));
		row.setMinimumHeight(dp(c, land(c) ? 52 : 56));
		TextView t = new TextView(c);
		t.setText(title);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_ROW);
		t.setTextColor(color(c, R.color.mb_g_text));
		row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		android.widget.SeekBar bar = new android.widget.SeekBar(c);
		bar.setMax(Math.max(1, labels.length - 1));
		bar.setProgress(Math.max(0, Math.min(labels.length - 1, index)));
		bar.setEnabled(enabled);
		int[][] st = {{}};
		bar.setProgressTintList(new android.content.res.ColorStateList(st, new int[]{color(c, R.color.mb_g_on_track)}));
		bar.setProgressBackgroundTintList(new android.content.res.ColorStateList(st, new int[]{color(c, R.color.mb_g_off_track)}));
		bar.setThumbTintList(new android.content.res.ColorStateList(st, new int[]{0xFFFFFFFF}));
		TextView v = new TextView(c);
		v.setText(labels[bar.getProgress()]);
		// UI-87.10: 13.5 sp as every other setting's value (was 13)
		v.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_VALUE);
		v.setTextColor(color(c, R.color.mb_g_text2));
		v.setGravity(Gravity.END);
		v.setMinWidth(dp(c, 40));
		bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(android.widget.SeekBar s, int p, boolean fromUser) {
				v.setText(labels[p]);
				// the d-pad's steps have no «let go»: kept at once
				if (fromUser && !s.isPressed()) onSlide.slid(p);
			}

			@Override
			public void onStartTrackingTouch(android.widget.SeekBar s) {
			}

			@Override
			public void onStopTrackingTouch(android.widget.SeekBar s) {
				onSlide.slid(s.getProgress());
			}
		});
		// FP09 №16: the slider a little narrower in portrait (its name was squeezed to two lines beside it)
		row.addView(bar, new LinearLayout.LayoutParams(dp(c, land(c) ? 160 : 96), ViewGroup.LayoutParams.WRAP_CONTENT));
		LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		vlp.setMarginStart(dp(c, GAP_S));
		row.addView(v, vlp);
		row.setAlpha(enabled ? 1f : 0.5f);
		markRow(row);
		list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return bar;
	}

	private static int selectable(Context c) {
		TypedArray t = c.obtainStyledAttributes(new int[]{android.R.attr.selectableItemBackground});
		int r = t.getResourceId(0, 0);
		t.recycle();
		return r;
	}

	public static int color(Context c, int res) {
		return ContextCompat.getColor(c, res);
	}

	// ------------------------------------------------------------------ rows

	public static View row(LinearLayout list, String title, String value, String note, boolean enabled, Runnable onClick) {
		if (!isConsoleStyle(list)) return themedRow(list, title, value, note, enabled, onClick);
		return consoleRow(list, 0, title, value, note, enabled, onClick, null);
	}

	/** Row with a line icon on the left (settings sections). */
	public static View row(LinearLayout list, @DrawableRes int icon, String title, String value, String note,
						   boolean enabled, Runnable onClick) {
		if (!isConsoleStyle(list)) return themedRow(list, title, value, note, enabled, onClick);
		return consoleRow(list, icon, title, value, note, enabled, onClick, null);
	}

	public interface OnToggle {
		void toggled(boolean on);
	}

	/**
	 * On/off row: the whole row toggles (touch, A / Enter); the switch on the right shows the
	 * state and the value line says "On" / "Off".
	 */
	public static View toggle(LinearLayout list, String title, boolean on, String note, OnToggle onToggle) {
		Context c = list.getContext();
		String onText = c.getString(R.string.mb_coreopts_on), offText = c.getString(R.string.mb_coreopts_off);
		if (!isConsoleStyle(list)) {
			View[] r = new View[1];
			boolean[] state = {on};
			r[0] = themedRow(list, title, on ? onText : offText, note, true, null);
			r[0].setOnClickListener(v -> {
				state[0] = !state[0];
				UiSound.play(c, state[0] ? UiSound.TOGGLE_ON : UiSound.TOGGLE_OFF);
				onToggle.toggled(state[0]);
			});
			return r[0];
		}
		SwitchCompat sw = new SwitchCompat(c);
		sw.setChecked(on);
		sw.setClickable(false);
		sw.setFocusable(false);
		sw.setDuplicateParentStateEnabled(false);
		boolean g = isGraphite(list);
		if (g) graphiteSwitch(sw);
		TextView[] valueView = new TextView[1];
		// graphite: the switch alone says on / off (no «Вкл.» beside it, as in the approved mockup)
		View row = consoleRow(list, 0, title, g ? null : on ? onText : offText, note, true, null, sw);
		valueView[0] = row.findViewWithTag("mb_ui_value");
		row.setOnClickListener(v -> {
			boolean now = !sw.isChecked();
			sw.setChecked(now);
			if (valueView[0] != null) valueView[0].setText(now ? onText : offText);
			UiSound.play(c, now ? UiSound.TOGGLE_ON : UiSound.TOGGLE_OFF);
			onToggle.toggled(now);
		});
		return row;
	}

	/**
	 * A settings row as in the mockup: the title (and a short explanation under it) on the left,
	 * the value on the right of the same line, compact so a page fits a phone in landscape.
	 */
	// (lint WrongConstant, night 6: android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY (API 23) — lint asks for
	//  LineBreaker's constant of the same value, which exists only from API 29)
	@android.annotation.SuppressLint("WrongConstant")
	private static View consoleRow(LinearLayout list, @DrawableRes int icon, String title, String value, String note,
							   boolean enabled, @Nullable Runnable onClick, @Nullable View end) {
		Context c = list.getContext();
		prepare(list);
		boolean g = isGraphite(list);
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPadding(dp(c, GAP_L), dp(c, GAP_S), dp(c, GAP_L), dp(c, GAP_S));
		row.setMinimumHeight(dp(c, g ? (land(c) ? 52 : 56) : icon != 0 ? 42 : 46)); // FP09 №16: one height (was 52)
		row.setBackgroundResource(g ? R.drawable.mb_g_row_bg : R.drawable.mb_ui_row_bg);
		if (icon != 0) {
			ImageView iv = new ImageView(c);
			iv.setImageResource(icon);
			iv.setColorFilter(color(c, g ? R.color.mb_g_icon : R.color.mb_ui_text));
			iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
			ilp.setMarginEnd(dp(c, GAP_M));
			row.addView(iv, ilp);
		}
		LinearLayout texts = new LinearLayout(c);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, g ? 15 : 14);
		t.setTypeface(Typeface.create(g ? "sans-serif" : "sans-serif-medium", Typeface.NORMAL));
		t.setTextColor(color(c, g ? R.color.mb_g_text : R.color.mb_ui_text));
		t.setText(title);
		Glyphs.iconize(t); // UX/UI decision 6
		texts.addView(t);
		TextView n = null;
		if (note != null) {
			// the explanation is hidden (the owner: the rows were long); a long press shows it
			n = new TextView(c);
			n.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_ROW_NOTE);
			n.setTextColor(g ? color(c, R.color.mb_g_text2) : 0xFFDDE5FF);
			n.setText(note);
			Glyphs.iconize(n); // UX/UI decision 6
			n.setTag("mb_ui_note");
			n.setLineSpacing(0, 1.1f);
			n.setPadding(dp(c, GAP_S), dp(c, GAP_S), dp(c, GAP_S), dp(c, GAP_S));
			android.graphics.drawable.GradientDrawable nb = new android.graphics.drawable.GradientDrawable();
			nb.setColor(g ? 0x33000000 : 0x730A103C);
			nb.setCornerRadius(dp(c, 8));
			nb.setStroke(Math.max(1, dp(c, 1)), g ? color(c, R.color.mb_g_line) : 0x599FD0FF);
			n.setBackground(nb);
			n.setVisibility(View.GONE);
			LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			nlp.topMargin = dp(c, GAP_S);
			texts.addView(n, nlp);
		}
		row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		// no "i" any more (owner, 2026-11-29: it stood on every row); the explanation opens with a
		// long press on the row and stays in it, so the settings search still finds its words
		if (n != null) {
			TextView noteView = n;
			row.setOnLongClickListener(v -> {
				noteView.setVisibility(noteView.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
				return true;
			});
		}
		if (value != null) {
			TextView v = new TextView(c);
			v.setTextSize(TypedValue.COMPLEX_UNIT_SP, g ? 13.5f : 12.5f);
			v.setTypeface(Typeface.create(g ? "sans-serif" : "sans-serif-medium", Typeface.NORMAL));
			v.setTextColor(color(c, g ? R.color.mb_g_text2 : R.color.mb_ui_text_value));
			v.setText(value);
			Glyphs.iconize(v); // UX/UI decision 6 (ResolutionText «⚠» etc.)
			v.setPaddingRelative(0, 0, dp(c, 2), 0); // decision 9: the last letter's own room (it was clipped: «Не подключенс»)
			v.setTag("mb_ui_value");
			v.setGravity(Gravity.END);
			// UX/UI decision 9 (2026-12-19): adaptive — the value stays beside the name while both fit on one
			// line; when they do not (a long name, a long value, a large font, a narrow screen, any language),
			// the value goes under the name, whole, and the row grows. Nothing is cut with «…» and the font is
			// not made smaller (it replaces the 220 dp / 40 % cap and the MASTER-11 narrow-phone rule).
			LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			vlp.setMarginStart(dp(c, GAP_M));
			row.addView(v, vlp);
			adaptive(row, texts, t, v);
		}
		if (end != null) {
			LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			elp.setMarginStart(dp(c, GAP_M)); // UI-87.2: text → switch 12 dp, as text → value (was 10)
			row.addView(end, elp);
		} else if (g && onClick != null && icon == 0) {
			// graphite: › at the end of a row that opens a choice or a page
			ImageView chevron = new ImageView(c);
			chevron.setImageResource(R.drawable.mb_g_chevron);
			chevron.setColorFilter(color(c, R.color.mb_g_text2));
			LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16));
			clp.setMarginStart(dp(c, GAP_S));
			row.addView(chevron, clp);
		}
		if (g && icon == 0) markRow(row);
		row.setEnabled(enabled);
		row.setAlpha(enabled ? 1f : 0.5f);
		boolean clickable = enabled && (onClick != null || end != null);
		row.setFocusable(clickable);
		if (enabled && onClick != null) row.setOnClickListener(v -> {
			if (!firstTap()) return; // MASTER-05: a quick second tap opened the window twice
			UiSound.play(v.getContext(), UiSound.CONFIRM);
			onClick.run();
		});
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		list.addView(row, lp);
		if (g) tv(row, 64);
		return row;
	}

	/**
	 * UX/UI decision 9: the value beside the name while «name + value» fits the row's width, else under the
	 * name (start-aligned, full width). Checked again when the row's width or the value's text changes.
	 */
	static void adaptive(LinearLayout row, LinearLayout texts, TextView title, TextView value) {
		Context c = row.getContext();
		int gap = dp(c, GAP_M);
		int[] underAt = {-1}; // the width at which the layout itself showed «does not fit»: no going back there
		// RTL (w371, ar: «Google Drive» stood on the left): a Latin-only name keeps its letters' direction but sits at
		// the row's start like the others
		title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
		Runnable check = () -> {
			int inner = row.getWidth() - row.getPaddingLeft() - row.getPaddingRight();
			if (inner <= 0) return;
			int others = 0;
			for (int i = 0; i < row.getChildCount(); i++) {
				View ch = row.getChildAt(i);
				if (ch == texts || ch == value || ch.getVisibility() == View.GONE) continue;
				ViewGroup.MarginLayoutParams mp = (ViewGroup.MarginLayoutParams) ch.getLayoutParams();
				others += ch.getWidth() + mp.leftMargin + mp.rightMargin;
			}
			float tw = title.getPaint().measureText(String.valueOf(title.getText()));
			// the value's whole width: its text, its padding and a dot drawn before it (valueDot)
			float vw = value.getPaint().measureText(String.valueOf(value.getText()))
					+ value.getCompoundPaddingLeft() + value.getCompoundPaddingRight();
			boolean under = value.getParent() == texts;
			boolean fits;
			if (under) {
				fits = row.getWidth() != underAt[0] && tw + gap + vw + others <= inner;
			} else {
				// beside: what the layout really did — a name or a value broken onto a second line does not fit
				android.text.Layout tl = title.getLayout(), vl = value.getLayout();
				if (tl == null || vl == null) return;
				// …and a word wider than its box is clipped, not wrapped («Не подключенс» in w362): that does not fit either
				float vText = value.getPaint().measureText(String.valueOf(value.getText()));
				boolean clipped = vText > value.getWidth() - value.getCompoundPaddingLeft() - value.getCompoundPaddingRight() - 0.5f
						|| vl.getLineWidth(0) > value.getWidth() - value.getCompoundPaddingLeft() - value.getCompoundPaddingRight() + 1
						|| tl.getLineWidth(0) > title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight() + 1;
				fits = !clipped && tl.getLineCount() <= 1 && vl.getLineCount() <= 1 && tw + gap + vw + others <= inner;
				if (!fits) underAt[0] = row.getWidth();
			}
			if (fits != under) return;
			((ViewGroup) value.getParent()).removeView(value);
			if (fits) {
				value.setTextAlignment(View.TEXT_ALIGNMENT_GRAVITY);
				value.setGravity(Gravity.END);
				LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
						ViewGroup.LayoutParams.WRAP_CONTENT);
				vlp.setMarginStart(gap);
				row.addView(value, row.indexOfChild(texts) + 1, vlp);
			} else {
				value.setGravity(Gravity.START);
				value.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
				LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.WRAP_CONTENT);
				sl.topMargin = dp(c, GAP_HAIR);
				texts.addView(value, Math.min(1, texts.getChildCount()), sl);
			}
		};
		int[] lastW = {-1};
		row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			if (r - l == lastW[0]) return;
			lastW[0] = r - l;
			row.post(check);
			row.post(() -> row.post(check)); // again after the first move's own layout (the lines are known then)
		});
		value.addTextChangedListener(new android.text.TextWatcher() {
			@Override public void beforeTextChanged(CharSequence s, int st, int co, int af) { }
			@Override public void onTextChanged(CharSequence s, int st, int be, int co) { }
			@Override public void afterTextChanged(android.text.Editable e) { row.post(check); }
		});
	}

	// ------------------------------------------------------------------ television (owner, 2026-12-15 17:35)

	private static final int TV_FOCUS_FILL = 0xFFF0F1F5, TV_FOCUS_TEXT = 0xFF14174A, TV_FOCUS_TEXT2 = 0xFF3B3F6B;

	/**
	 * The TV look of a row (TvMode only; a phone is never changed): taller ({@code minDp}), the text a fifth larger,
	 * and the row the remote is on filled white with dark text (EMUVO_TV_SETTINGS.html) instead of the thin frame —
	 * readable from the sofa. Switches and the long-press explanation keep their own look.
	 */
	public static void tv(View row, int minDp) {
		Context c = row.getContext();
		if (!TvMode.is(c)) return;
		row.setMinimumHeight(Math.max(row.getMinimumHeight(), dp(c, minDp)));
		android.graphics.drawable.GradientDrawable on = new android.graphics.drawable.GradientDrawable();
		on.setColor(TV_FOCUS_FILL);
		on.setCornerRadius(dp(c, 14));
		android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
		bg.addState(new int[]{android.R.attr.state_focused}, on);
		android.graphics.drawable.Drawable was = row.getBackground();
		bg.addState(new int[]{}, was != null ? was : new android.graphics.drawable.ColorDrawable(0));
		row.setBackground(bg);
		row.setTag(R.id.mb_own_focus, Boolean.TRUE); // GamepadNav: no second frame round it
		// the texts and icons turn dark while the row has the focus (set on each focus change: Android does not pass a
		// row's state on to views already in it — duplicateParentState only works before they are added)
		java.util.List<TextView> texts = new java.util.ArrayList<>();
		java.util.List<ImageView> icons = new java.util.ArrayList<>();
		tvChildren(row, texts, icons);
		int[] normal = new int[texts.size()];
		boolean[] second = new boolean[texts.size()];
		for (int i = 0; i < texts.size(); i++) {
			TextView t = texts.get(i);
			normal[i] = t.getCurrentTextColor();
			second[i] = "mb_ui_value".equals(t.getTag()) || android.graphics.Color.alpha(normal[i]) < 0xF0
					|| (android.graphics.Color.red(normal[i]) + android.graphics.Color.green(normal[i]) + android.graphics.Color.blue(normal[i])) < 3 * 0xD0;
		}
		android.graphics.ColorFilter[] iconNormal = new android.graphics.ColorFilter[icons.size()];
		for (int i = 0; i < icons.size(); i++) iconNormal[i] = icons.get(i).getColorFilter();
		View.OnFocusChangeListener before = row.getOnFocusChangeListener();
		row.setOnFocusChangeListener((v, has) -> {
			for (int i = 0; i < texts.size(); i++) texts.get(i).setTextColor(has ? (second[i] ? TV_FOCUS_TEXT2 : TV_FOCUS_TEXT) : normal[i]);
			for (int i = 0; i < icons.size(); i++) {
				if (has) icons.get(i).setColorFilter(TV_FOCUS_TEXT);
				else icons.get(i).setColorFilter(iconNormal[i]);
			}
			if (before != null) before.onFocusChange(v, has);
		});
	}

	private static void tvChildren(View v, java.util.List<TextView> texts, java.util.List<ImageView> icons) {
		if (v instanceof CompoundButton || "mb_ui_note".equals(v.getTag())) return;
		if (v instanceof TextView) {
			TextView t = (TextView) v;
			t.setTextSize(TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * 1.2f);
			texts.add(t);
		} else if (v instanceof ImageView) {
			icons.add((ImageView) v);
		} else if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) tvChildren(g.getChildAt(i), texts, icons);
		}
	}

	/** The old row look that follows the app theme (rows outside the settings screens). */
	private static View themedRow(LinearLayout list, String title, String value, String note, boolean enabled, Runnable onClick) {
		Context c = list.getContext();
		LinearLayout row = new LinearLayout(c);
		row.setOrientation(LinearLayout.VERTICAL);
		row.setPadding(dp(c, GAP_XL), dp(c, GAP_M), dp(c, GAP_XL), dp(c, GAP_M));
		row.setMinimumHeight(dp(c, 56));
		row.setBackgroundResource(selectable(c));
		TextView t = new TextView(c);
		TextViewCompat.setTextAppearance(t, androidx.appcompat.R.style.TextAppearance_AppCompat_Subhead);
		t.setText(title);
		row.addView(t);
		if (value != null) {
			TextView v = new TextView(c);
			TextViewCompat.setTextAppearance(v, androidx.appcompat.R.style.TextAppearance_AppCompat_Body1);
			v.setText(value);
			v.setTextColor(accent(c));
			v.setTag("mb_ui_value");
			row.addView(v);
		}
		if (note != null) {
			TextView n = new TextView(c);
			TextViewCompat.setTextAppearance(n, androidx.appcompat.R.style.TextAppearance_AppCompat_Caption);
			n.setText(note);
			row.addView(n);
		}
		row.setEnabled(enabled);
		row.setAlpha(enabled ? 1f : 0.5f);
		if (enabled && onClick != null) row.setOnClickListener(v -> {
			if (!firstTap()) return; // MASTER-05: a quick second tap opened the window twice
			UiSound.play(v.getContext(), UiSound.CONFIRM);
			onClick.run();
		});
		list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return row;
	}

	public static TextView header(LinearLayout list, String text) {
		Context c = list.getContext();
		TextView t = new TextView(c);
		if (isGraphite(list)) {
			prepare(list);
			// graphite: a small muted heading over its card
			// FP09 №16 (owner, 2026-12-14 «Енгіз»): as the headings of the other windows — 12 sp, capitals, the
			// same 30 dp over its card on every page
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
			t.setTextColor(color(c, R.color.mb_g_text2));
			t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
			t.setAllCaps(true);
			t.setLetterSpacing(0.075f);
			t.setGravity(Gravity.BOTTOM);
			t.setMinHeight(dp(c, 30));
			t.setPadding(dp(c, GAP_XS), dp(c, GAP_S), dp(c, GAP_XS), dp(c, GAP_S));
		} else if (isConsoleStyle(list)) {
			prepare(list);
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
			t.setTextColor(color(c, R.color.mb_ui_header));
			t.setTypeface(Typeface.DEFAULT_BOLD);
			t.setLetterSpacing(0.04f);
			t.setPadding(dp(c, GAP_L), dp(c, GAP_L), dp(c, GAP_L), dp(c, GAP_XS));
		} else {
			TextViewCompat.setTextAppearance(t, androidx.appcompat.R.style.TextAppearance_AppCompat_Body2);
			t.setTextColor(accent(c));
			t.setTypeface(Typeface.DEFAULT_BOLD);
			t.setPadding(dp(c, GAP_XL), dp(c, GAP_L), dp(c, GAP_XL), dp(c, GAP_XS));
		}
		t.setText(text);
		list.addView(t);
		return t;
	}

	public static TextView note(LinearLayout list, String text) {
		Context c = list.getContext();
		TextView t = new TextView(c);
		if (isGraphite(list)) {
			// graphite (UI-57): small, muted, under its card
			prepare(list);
			// FP09 №16: easier to read — 13 sp, the palette's lighter grey, more space between lines
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
			t.setTextColor(0xFFB4BCCB);
			t.setLineSpacing(0, 1.3f);
			// UI-87.2: 6 dp under its card + 2 = 8 dp (was 16: the note looked apart from its card)
			t.setPadding(dp(c, GAP_XS), dp(c, GAP_HAIR), dp(c, GAP_XS), dp(c, GAP_S));
		} else if (isConsoleStyle(list)) {
			prepare(list);
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
			t.setTextColor(color(c, R.color.mb_ui_text_dim));
			t.setPadding(dp(c, GAP_L), dp(c, GAP_HAIR), dp(c, GAP_L), dp(c, GAP_S));
		} else {
			TextViewCompat.setTextAppearance(t, androidx.appcompat.R.style.TextAppearance_AppCompat_Caption);
			t.setPadding(dp(c, GAP_XL), dp(c, GAP_S), dp(c, GAP_XL), dp(c, GAP_S));
		}
		t.setText(text);
		list.addView(t);
		return t;
	}

	private static long lastTapAt;

	/**
	 * MASTER-05 (night 2, emulator: two taps 50 ms apart on «Reset» left two windows, one under the
	 * other): a row or button tapped again within 400 ms of an accepted tap does nothing.
	 */
	static boolean firstTap() {
		long now = android.os.SystemClock.uptimeMillis();
		if (now - lastTapAt < 400) return false;
		lastTapAt = now;
		return true;
	}

	public static AppCompatButton button(LinearLayout list, String text, boolean enabled, Runnable onClick) {
		Context c = list.getContext();
		AppCompatButton b = new AppCompatButton(c);
		b.setText(text);
		b.setEnabled(enabled);
		b.setOnClickListener(v -> {
			if (!firstTap()) return; // MASTER-05: a quick second tap opened the window twice
			UiSound.play(v.getContext(), UiSound.CONFIRM);
			onClick.run();
		});
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		lp.setMargins(dp(c, GAP_L), dp(c, GAP_L), dp(c, GAP_L), 0);
		if (isGraphite(list)) {
			// graphite (UI-58): a neutral full-width button under the cards
			prepare(list);
			if (dustLook) b.setBackground(dustBox(c, false, 12));
			else b.setBackgroundResource(R.drawable.mb_g_card_item);
			b.setTextColor(color(c, R.color.mb_g_text));
			b.setAllCaps(false);
			// UI-87.10: button text as the dialogs' buttons — 14.5 sp medium (was 15 regular)
			b.setTextSize(TypedValue.COMPLEX_UNIT_SP, SP_BUTTON);
			b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
			b.setMinHeight(dp(c, 52));
			b.setStateListAnimator(null);
			b.setPadding(dp(c, GAP_XL), 0, dp(c, GAP_XL), 0);
			b.setAlpha(enabled ? 1f : 0.5f);
			lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
			// UI-87.2: 8 dp from the card above and between two buttons (was 16)
			lp.setMargins(0, dp(c, GAP_HAIR), 0, dp(c, GAP_S));
		} else if (isConsoleStyle(list)) {
			prepare(list);
			b.setBackgroundResource(R.drawable.mb_ui_button_bg);
			b.setTextColor(color(c, R.color.mb_ui_text));
			b.setAllCaps(false);
			b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
			b.setMinHeight(dp(c, 48));
			b.setPadding(dp(c, GAP_XXL), 0, dp(c, GAP_XXL), 0);
			b.setAlpha(enabled ? 1f : 0.5f);
			lp.setMargins(dp(c, GAP_L), dp(c, GAP_XL), dp(c, GAP_L), dp(c, GAP_S));
		}
		list.addView(b, lp);
		return b;
	}

	/** Restyles a chip / tab (RadioButton) for the dark settings screens. */
	public static void chip(CompoundButton b) {
		Context c = b.getContext();
		b.setButtonDrawable(null);
		b.setBackgroundResource(R.drawable.mb_ui_chip);
		b.setTextColor(color(c, R.color.mb_ui_text));
		b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
		b.setMinHeight(dp(c, 40));
		b.setGravity(Gravity.CENTER);
		b.setFocusable(true);
		int h = dp(c, GAP_L), v = dp(c, GAP_S);
		b.setPadding(h, v, h, v);
		// graphite (UI-58): restyled once it is in the graphite settings
		b.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View view) {
				if (isGraphite(view)) graphiteChip(b);
				view.removeOnAttachStateChangeListener(this);
			}

			@Override
			public void onViewDetachedFromWindow(View view) {
			}
		});
	}

	/** A graphite tab: neutral, the open one a little lighter; no blue, no focus look of its own. */
	public static void graphiteChip(CompoundButton b) {
		Context c = b.getContext();
		// FP09 №16 (owner, 2026-12-14 «Енгіз»): the tabs of a row are one segmented bar — the open one the premium
		// menus' lighter card, the others plain; they share the bar's width when they fit, else the bar scrolls (its
		// edge fades), no word cut in its middle
		android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
		st.addState(new int[]{android.R.attr.state_checked}, premShape(c, 0x29FFFFFF, 0x1AFFFFFF, 0x38FFFFFF, 11));
		st.addState(new int[]{android.R.attr.state_pressed}, dustShape(c, 0x14FFFFFF, 0, 11));
		st.addState(new int[]{}, dustShape(c, 0, 0, 11));
		b.setBackground(st);
		b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
				new int[]{color(c, R.color.mb_g_text), color(c, R.color.mb_g_text2)}));
		b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
		b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		b.setMaxLines(1);
		b.setGravity(Gravity.CENTER);
		b.setMinHeight(dp(c, 38));
		b.setMinimumHeight(dp(c, 38));
		int h = dp(c, 12);
		b.setPadding(h, 0, h, 0);
		segmentBar(b);
	}

	/**
	 * FP09 №16: a row of choice buttons (TextViews; the chosen one {@link View#isSelected}) made one segmented bar,
	 * as the tabs: the chosen one the lighter card, the others plain, sharing the bar's width (the bar's own
	 * HorizontalScrollView, if any, scrolls the rest with a faded edge). Call after the buttons are added.
	 */
	public static void segments(LinearLayout row) {
		Context c = row.getContext();
		for (int i = 0; i < row.getChildCount(); i++) {
			View v = row.getChildAt(i);
			boolean on = v.isSelected();
			android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
			st.addState(new int[]{android.R.attr.state_pressed}, dustShape(c, on ? 0x33FFFFFF : 0x14FFFFFF, 0, 11));
			st.addState(new int[]{}, on ? premShape(c, 0x29FFFFFF, 0x1AFFFFFF, 0x38FFFFFF, 11) : dustShape(c, 0, 0, 11));
			v.setBackground(st);
			if (v instanceof TextView) {
				TextView t = (TextView) v;
				t.setTextColor(color(c, on ? R.color.mb_g_text : R.color.mb_g_text2));
				t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
				t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
				t.setGravity(Gravity.CENTER);
				t.setPadding(dp(c, 12), 0, dp(c, 12), 0);
			}
			ViewGroup.LayoutParams lp = v.getLayoutParams();
			if (lp instanceof LinearLayout.LayoutParams) lp.height = dp(c, 38);
			segmentBar(v);
		}
	}

	/** the row holding {@code b} made one segmented bar (once): the premium card round it, the tabs sharing its width */
	private static void segmentBar(View b) {
		if (!(b.getParent() instanceof LinearLayout)) return;
		LinearLayout bar = (LinearLayout) b.getParent();
		Context c = b.getContext();
		if (bar.getTag(R.id.mb_ui_row_kind) == null) {
			bar.setTag(R.id.mb_ui_row_kind, "segments");
			bar.setBackground(premShape(c, 0x0FFFFFFF, 0x08FFFFFF, color(c, R.color.mb_g_line), 14));
			int p = dp(c, 3);
			bar.setPadding(p, p, p, p);
			if (bar.getParent() instanceof android.widget.HorizontalScrollView) {
				android.widget.HorizontalScrollView hs = (android.widget.HorizontalScrollView) bar.getParent();
				hs.setFillViewport(true);
				hs.setHorizontalFadingEdgeEnabled(true);
				hs.setFadingEdgeLength(dp(c, 24));
				ViewGroup.LayoutParams lp = bar.getLayoutParams();
				if (lp != null) {
					lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
					bar.setLayoutParams(lp);
				}
			}
		}
		ViewGroup.LayoutParams lp = b.getLayoutParams();
		if (lp instanceof LinearLayout.LayoutParams) {
			LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) lp;
			l.width = ViewGroup.LayoutParams.WRAP_CONTENT;
			l.weight = 1f;
			l.setMarginEnd(0);
			l.setMarginStart(bar.indexOfChild(b) > 0 ? dp(c, 3) : 0);
			l.topMargin = 0;
			l.bottomMargin = 0;
			b.setLayoutParams(l);
		}
	}

	public static int accent(Context c) {
		TypedValue tv = new TypedValue();
		if (c.getTheme().resolveAttribute(androidx.appcompat.R.attr.colorAccent, tv, true)) {
			return tv.resourceId != 0 ? ContextCompat.getColor(c, tv.resourceId) : tv.data;
		}
		return 0xFF2196F3;
	}

	// ------------------------------------------------------------------ gamepad / keyboard

	/**
	 * Gamepad keys on the settings screens: A clicks the focused row (as Enter / D-pad centre),
	 * B goes back. The D-pad and the hat move the focus (Android does that by itself) and the
	 * screen scrolls to the focused row. Only presses that started on this screen count, so the
	 * release of a button just assigned in "Press a button" does nothing here.
	 */
	/** (CDC-9: the keys themselves are {@link GamepadKeys}, android.* only, so :n64's menus can use them) */
	public static final class KeyNav extends GamepadKeys {
	}

}
