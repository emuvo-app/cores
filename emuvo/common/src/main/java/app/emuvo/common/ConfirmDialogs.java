/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Dialog;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/**
 * UI-81: one look for the windows that ask before an action (restart, delete, reset, clear,
 * replace…): the game menu's graphite panel (PauseMenu, UI-68) over the dimmed screen behind it,
 * the title white and the explanation grey, the buttons of one height (two of the same weight
 * side by side, one width), the usual confirm a little lighter; a delete / reset that cannot be
 * undone: its button graphite with muted red text (#FFB3B3), the gamepad's first focus on Cancel.
 * Only the look, after show(): what the buttons do, the texts and the order stay the caller's.
 */
public final class ConfirmDialogs {
	/** muted red of a delete / reset (no red fill) */
	public static final int DANGER = 0xFFFFB3B3;

	private ConfirmDialogs() {
	}

	/**
	 * UI-82: a notice / error window (a game that cannot start, a BIOS window) in the same look; a
	 * single button (OK) across the window's width.
	 */
	public static <T extends Dialog> T notice(T d) {
		MbNotice.track(d); // (MANUAL-05) notices over it, not under it
		GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		style(d, false);
		if (d == null || d.getWindow() == null) return d;
		try {
			View root = d.getWindow().getDecorView();
			View only = null;
			int shown = 0;
			for (int id : new int[]{android.R.id.button1, android.R.id.button2, android.R.id.button3}) {
				View b = root.findViewById(id);
				if (b != null && b.getVisibility() == View.VISIBLE) {
					shown++;
					only = b;
				}
			}
			if (shown == 1) NetDialogs.equalButtons(d);
		} catch (RuntimeException e) {
			android.util.Log.w("ConfirmDialogs", "notice", e);
		}
		return d;
	}

	/** Restyles a dialog that is showing; returns it (call on {@code builder.show()}). */
	/**
	 * Night 4 (§16, emulator n4f3b): A pressed twice quickly on «OK» of the reset dialog ran the reset twice —
	 * the second key reached the same button before the window had closed. After the first click of any of the
	 * window's buttons, further confirm keys to its buttons are used up (the window is closing; touch unchanged).
	 */
	private static void onePress(View root) {
		final boolean[] clicked = {false};
		// a button's click (performClick, by touch or key) always reports TYPE_VIEW_CLICKED: that marks it
		// (marking on a key's release would also eat the DPAD_CENTER a gamepad's A falls back to)
		View.AccessibilityDelegate mark = new View.AccessibilityDelegate() {
			@Override
			public void sendAccessibilityEvent(View host, int eventType) {
				if (eventType == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED) clicked[0] = true;
				super.sendAccessibilityEvent(host, eventType);
			}
		};
		View.OnKeyListener once = (v, code, e) -> clicked[0] && (code == android.view.KeyEvent.KEYCODE_BUTTON_A
				|| code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
				|| code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER || code == android.view.KeyEvent.KEYCODE_SPACE);
		for (int id : new int[]{android.R.id.button1, android.R.id.button2, android.R.id.button3}) {
			View b = root.findViewById(id);
			if (b == null) continue;
			// (a button that already has its own accessibility delegate is left as it is: no guard there)
			if (android.os.Build.VERSION.SDK_INT >= 29 && b.getAccessibilityDelegate() != null) continue;
			b.setAccessibilityDelegate(mark);
			b.setOnKeyListener(once);
		}
	}

	public static <T extends Dialog> T style(T d, boolean danger) {
		MbNotice.track(d); // (MANUAL-05) notices over it, not under it
		if (d == null || d.getWindow() == null) return d;
		try {
			NetDialogs.panel(d);
			NetDialogs.look(d);
			View root = d.getWindow().getDecorView();
			int title = root.getResources().getIdentifier("alertTitle", "id", "android");
			int titleCompat = root.getResources().getIdentifier("alertTitle", "id", d.getContext().getPackageName());
			for (int id : new int[]{title, titleCompat}) {
				View t = id != 0 ? root.findViewById(id) : null;
				if (t instanceof TextView) ((TextView) t).setTextColor(root.getContext().getColor(R.color.mb_g_text));
			}
			View m = root.findViewById(android.R.id.message);
			if (m instanceof TextView) {
				// FP09 №16: a warning's text easier to read — 14 sp, the lighter grey, more space between lines
				((TextView) m).setTextColor(0xFFC9CFDB);
				((TextView) m).setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
				((TextView) m).setLineSpacing(0, 1.3f);
			}
			int shown = 0;
			for (int id : new int[]{android.R.id.button1, android.R.id.button2, android.R.id.button3}) {
				View b = root.findViewById(id);
				if (b != null && b.getVisibility() == View.VISIBLE) shown++;
			}
			// two of the same weight: side by side, one width (three keep their own widths)
			if (shown == 2) NetDialogs.equalButtons(d);
			onePress(root);
			NetDialogs.centred(d, 440);
			// (owner, 2026-12-12 02:41: windows jump as they open, everywhere) styled after show(): its panel, width
			// and height change while it comes up. It is kept unseen until its size has settled, then fades in.
			if (d.isShowing()) settle(root);
			if (danger) {
				View ok = root.findViewById(android.R.id.button1);
				if (ok instanceof Button) {
					NetDialogs.plain((Button) ok);
					((Button) ok).setTextColor(DANGER);
				}
				// a gamepad starts on Cancel: one press of A does not delete
				View cancel = root.findViewById(android.R.id.button2);
				if (cancel != null && cancel.getVisibility() == View.VISIBLE) {
					cancel.requestFocus();
					// MASTER-12 (night 2, emulator n3zzz5gp3): opened with the gamepad, the window got
					// its focus after this call and Android put it on the button bar's scroll view, so
					// A did nothing; Cancel takes the focus again once the window has it
					root.getViewTreeObserver().addOnWindowFocusChangeListener(
							new android.view.ViewTreeObserver.OnWindowFocusChangeListener() {
								@Override
								public void onWindowFocusChanged(boolean hasFocus) {
									if (!hasFocus) return;
									root.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
									View f = root.findFocus();
									if (f == null || f instanceof android.widget.ScrollView
											|| f.getId() != android.R.id.button1 && f.getId() != android.R.id.button3) {
										cancel.requestFocus();
									}
								}
							});
				}
			}
		} catch (RuntimeException e) {
			android.util.Log.w("ConfirmDialogs", "style", e);
		}
		return d;
	}

	/**
	 * (owner, 2026-12-15 «Енгіз», EMUVO_OLD_WINDOWS.html) any alert that is showing in the windows' one look: a list
	 * (setItems / single / multi choice) as {@link #choices}, one button as {@link #notice}, else {@link #style}. Call on
	 * {@code builder.show()} or after {@code dialog.show()}; returns the dialog.
	 */
	public static <T extends Dialog> T auto(T d) {
		if (d == null || d.getWindow() == null) return d;
		if (alertList(d.getWindow().getDecorView()) != null) return choices(d);
		return notice(d);
	}

	/**
	 * The same for a dialog that is not shown yet (a DialogFragment's onCreateDialog): styled as it comes up.
	 * Keeps a show listener the dialog has (set it before calling this).
	 */
	public static <T extends Dialog> T onShow(T d, Dialog.OnShowListener was) {
		if (d == null) return null;
		d.setOnShowListener(x -> {
			if (was != null) was.onShow(x);
			auto(d);
		});
		return d;
	}

	/**
	 * (owner, 2026-12-15, EMUVO_OLD_WINDOWS.html) the drop-down lists of a screen (Spinner) open on the premium panel
	 * (not the system's white one); every Spinner under {@code root}.
	 */
	public static void spinners(View root) {
		if (root instanceof android.widget.Spinner) {
			android.widget.Spinner sp = (android.widget.Spinner) root;
			sp.setPopupBackgroundDrawable(PauseMenu.panel(sp.getContext()));
			return;
		}
		if (root instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) root;
			for (int i = 0; i < g.getChildCount(); i++) spinners(g.getChildAt(i));
		}
	}

	/** an item of {@link #menu} chosen */
	public interface MenuPick {
		void picked(android.view.MenuItem item);
	}

	/**
	 * (owner, 2026-12-15 «Енгіз», EMUVO_OLD_WINDOWS.html) a popup menu's items as a choice window in the premium look
	 * (instead of the system's white popup): the visible items, in order; the chosen one goes to {@code pick}.
	 */
	public static Dialog menu(android.content.Context c, CharSequence title, android.view.Menu m, MenuPick pick) {
		java.util.List<android.view.MenuItem> items = new java.util.ArrayList<>();
		for (int i = 0; i < m.size(); i++) if (m.getItem(i).isVisible()) items.add(m.getItem(i));
		CharSequence[] names = new CharSequence[items.size()];
		for (int i = 0; i < names.length; i++) names[i] = String.valueOf(items.get(i).getTitle());
		android.app.AlertDialog.Builder b = new app.emuvo.common.MbAlertP(c, R.style.MbGraphiteDialogFw)
				.setItems(names, (d, w) -> pick.picked(items.get(w)))
				.setNegativeButton(android.R.string.cancel, null);
		if (title != null) b.setTitle(title);
		return auto(b.show());
	}

	// ------------------------------------------------------------------ UI-86.1: choice windows

	/**
	 * UI-86.1: a choice window's card — the values in one rounded card with thin lines between them.
	 * Add rows with {@link #choiceRow}; put it in the window with {@link #choiceScroll}.
	 */
	public static android.widget.LinearLayout choiceCard(android.content.Context c) {
		android.widget.LinearLayout card = new android.widget.LinearLayout(c);
		card.setOrientation(android.widget.LinearLayout.VERTICAL);
		card.setBackground(round(c, 0x08FFFFFF, 14, 0x1FFFFFFF));
		android.graphics.drawable.GradientDrawable div = new android.graphics.drawable.GradientDrawable();
		div.setColor(0x1FFFFFFF);
		div.setSize(1, Math.max(1, dp(c, 1)));
		card.setDividerDrawable(div);
		card.setShowDividers(android.widget.LinearLayout.SHOW_DIVIDER_MIDDLE);
		int p = Math.max(1, dp(c, 1));
		card.setPadding(p, p, p, p);
		card.setClipToOutline(true);
		return card;
	}

	/**
	 * UI-86.1: a value's row: an optional picture (lead), the name white, its note grey and smaller
	 * under it, a white ✓ at the chosen one (that row a little lighter); the gamepad's focus one thin
	 * white frame. {@code click} runs on a tap / A.
	 */
	public static View choiceRow(android.content.Context c, CharSequence name, CharSequence note, View lead,
								  int leadW, int leadH, boolean checked, View.OnClickListener click) {
		android.widget.LinearLayout row = new android.widget.LinearLayout(c);
		row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
		row.setGravity(android.view.Gravity.CENTER_VERTICAL);
		row.setPadding(dp(c, PlatformUi.GAP_L), dp(c, PlatformUi.GAP_M), dp(c, PlatformUi.GAP_L), dp(c, PlatformUi.GAP_M));
		row.setMinimumHeight(dp(c, 52));
		row.setFocusable(true);
		row.setClickable(true);
		row.setBackground(rowBg(c, checked));
		if (lead != null) {
			android.widget.LinearLayout.LayoutParams llp = new android.widget.LinearLayout.LayoutParams(leadW, leadH);
			llp.setMarginEnd(dp(c, PlatformUi.GAP_L));
			row.addView(lead, llp);
		}
		android.widget.LinearLayout texts = new android.widget.LinearLayout(c);
		texts.setOrientation(android.widget.LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setText(name);
		t.setTextColor(c.getColor(R.color.mb_g_text));
		t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, PlatformUi.SP_CHOICE_ROW);
		texts.addView(t);
		if (note != null && note.length() > 0) {
			TextView n = new TextView(c);
			n.setText(note);
			n.setTextColor(c.getColor(R.color.mb_g_text2));
			n.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, PlatformUi.SP_SECONDARY);
			android.widget.LinearLayout.LayoutParams nlp = new android.widget.LinearLayout.LayoutParams(
					android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
			nlp.topMargin = dp(c, PlatformUi.GAP_HAIR);
			texts.addView(n, nlp);
		}
		row.addView(texts, new android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		// FP09 №16: the line ✓ of the other windows (was the font's sign)
		android.widget.ImageView check = new android.widget.ImageView(c);
		check.setImageResource(R.drawable.mb_p_ic_check);
		check.setColorFilter(c.getColor(R.color.mb_g_text));
		check.setVisibility(checked ? View.VISIBLE : View.INVISIBLE);
		check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(dp(c, 18), dp(c, 18));
		clp.setMarginStart(dp(c, PlatformUi.GAP_M));
		row.addView(check, clp);
		row.setContentDescription(note != null && note.length() > 0 ? name + ". " + note : name);
		if (click != null) row.setOnClickListener(click);
		return row;
	}

	/** The card in a scrolling box with the window's side margins (a long list scrolls). */
	public static View choiceScroll(android.content.Context c, android.widget.LinearLayout card) {
		// (owner, 2026-12-12 02:39: «Цвет фона бассам секіріп кетеді») a long list was first laid out at its full
		// height and the window then cut to the screen (NetDialogs.centred) — a visible jump. The list is no taller
		// than the screen less the title and the button from the start, so the window keeps its first size.
		android.widget.ScrollView s = new android.widget.ScrollView(c) {
			@Override
			protected void onMeasure(int widthSpec, int heightSpec) {
				int max = NetDialogs.usable(c).height() - dp(c, 190);
				if (max > dp(c, 120)) {
					int mode = View.MeasureSpec.getMode(heightSpec), size = View.MeasureSpec.getSize(heightSpec);
					if (mode == View.MeasureSpec.UNSPECIFIED || size > max) heightSpec = View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST);
				}
				super.onMeasure(widthSpec, heightSpec);
			}
		};
		s.setVerticalScrollBarEnabled(false);
		s.setOverScrollMode(View.OVER_SCROLL_NEVER);
		android.widget.FrameLayout f = new android.widget.FrameLayout(c);
		f.setPadding(dp(c, PlatformUi.GAP_XL), dp(c, PlatformUi.GAP_XS), dp(c, PlatformUi.GAP_XL), dp(c, PlatformUi.GAP_XS));
		f.addView(card, new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
				android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
		s.addView(f);
		return s;
	}

	/**
	 * UI-86.1: a showing single-choice list (setSingleChoiceItems) in the same look: its values
	 * drawn as {@link #choiceRow}s in one card (the list, its clicks and its checked value are the
	 * dialog's own), the window graphite with Cancel across it. Returns the dialog.
	 */
	public static <T extends Dialog> T choices(T d) {
		MbNotice.track(d); // (MANUAL-05) notices over it, not under it
		notice(d);
		if (d == null || d.getWindow() == null) return d;
		try {
			android.widget.ListView lv = findList(d.getWindow().getDecorView());
			if (lv == null) return d;
			android.content.Context c = lv.getContext();
			android.widget.ListAdapter orig = lv.getAdapter();
			lv.setAdapter(new android.widget.BaseAdapter() {
				@Override public int getCount() { return orig.getCount(); }
				@Override public Object getItem(int i) { return orig.getItem(i); }
				@Override public long getItemId(int i) { return orig.getItemId(i); }

				@Override
				public View getView(int i, View old, android.view.ViewGroup parent) {
					String label = String.valueOf(orig.getItem(i));
					int nl = label.indexOf('\n');
					View v = choiceRow(c, nl > 0 ? label.substring(0, nl) : label, nl > 0 ? label.substring(nl + 1) : null,
							null, 0, 0, lv.isItemChecked(i), null);
					// the list handles the click (the dialog's own listener)
					v.setFocusable(false);
					v.setClickable(false);
					v.setBackground(rowBg(c, lv.isItemChecked(i)));
					return v;
				}
			});
			android.widget.AdapterView.OnItemClickListener was = lv.getOnItemClickListener();
			lv.setOnItemClickListener((parent, view, pos, id) -> {
				if (was != null) was.onItemClick(parent, view, pos, id);
				((android.widget.BaseAdapter) lv.getAdapter()).notifyDataSetChanged();
			});
			lv.setBackground(round(c, 0x08FFFFFF, 14, 0x1FFFFFFF));
			lv.setClipToOutline(true);
			android.graphics.drawable.GradientDrawable div = new android.graphics.drawable.GradientDrawable();
			div.setColor(0x1FFFFFFF);
			lv.setDivider(div);
			lv.setDividerHeight(Math.max(1, dp(c, 1)));
			android.graphics.drawable.StateListDrawable sel = new android.graphics.drawable.StateListDrawable();
			sel.addState(new int[]{android.R.attr.state_pressed}, round(c, 0x1AFFFFFF, 12, 0));
			sel.addState(new int[]{android.R.attr.state_focused}, focusFrame(c));
			sel.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0));
			lv.setSelector(sel);
			lv.setDrawSelectorOnTop(true);
			int p = Math.max(1, dp(c, 1));
			lv.setPadding(p, p, p, p);
			android.view.ViewGroup.LayoutParams lp = lv.getLayoutParams();
			if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
				((android.view.ViewGroup.MarginLayoutParams) lp).setMarginStart(dp(c, PlatformUi.GAP_XL));
				((android.view.ViewGroup.MarginLayoutParams) lp).setMarginEnd(dp(c, PlatformUi.GAP_XL));
				lv.setLayoutParams(lp);
			} else if (lv.getParent() instanceof View) {
				View par = (View) lv.getParent();
				par.setPadding(dp(c, PlatformUi.GAP_XL), par.getPaddingTop(), dp(c, PlatformUi.GAP_XL), par.getPaddingBottom());
			}
			int chosen = lv.getCheckedItemPosition();
			if (chosen >= 0) lv.setSelection(chosen);
		} catch (RuntimeException e) {
			android.util.Log.w("ConfirmDialogs", "choices", e);
		}
		return d;
	}

	/** the alert's own list (setItems / choice items), not a list in the window's own view (setView) */
	private static android.widget.ListView alertList(View v) {
		int custom = v.getResources().getIdentifier("custom", "id", v.getContext().getPackageName());
		if (v.getId() == android.R.id.custom || custom != 0 && v.getId() == custom) return null;
		if (v instanceof android.widget.ListView) return (android.widget.ListView) v;
		if (v instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) {
				android.widget.ListView l = alertList(g.getChildAt(i));
				if (l != null) return l;
			}
		}
		return null;
	}

	private static android.widget.ListView findList(View v) {
		if (v instanceof android.widget.ListView) return (android.widget.ListView) v;
		if (v instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) {
				android.widget.ListView l = findList(g.getChildAt(i));
				if (l != null) return l;
			}
		}
		return null;
	}

	/** a row: the chosen one a little lighter; pressed lighter still; the gamepad's focus one white frame */
	private static android.graphics.drawable.Drawable rowBg(android.content.Context c, boolean checked) {
		android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
		// FP09 №16: the chosen value the premium menus' lighter card (a little lighter at its top, one thin line)
		android.graphics.drawable.GradientDrawable base = round(c, 0x00000000, 12, 0);
		if (checked) {
			base = new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
					new int[]{0x29FFFFFF, 0x1AFFFFFF});
			base.setCornerRadius(dp(c, 12));
			base.setStroke(Math.max(1, dp(c, 1)), 0x38FFFFFF);
		}
		s.addState(new int[]{android.R.attr.state_focused}, new android.graphics.drawable.LayerDrawable(
				new android.graphics.drawable.Drawable[]{base, focusFrame(c)}));
		s.addState(new int[]{android.R.attr.state_pressed}, round(c, 0x1AFFFFFF, 12, 0));
		s.addState(new int[]{}, base);
		return s;
	}

	private static android.graphics.drawable.GradientDrawable focusFrame(android.content.Context c) {
		return PlatformUi.focusFrame(c, 12);
	}

	private static android.graphics.drawable.GradientDrawable round(android.content.Context c, int color, int r, int stroke) {
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setColor(color);
		g.setCornerRadius(dp(c, r));
		if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
		return g;
	}

	/** A window just shown and changed: unseen until its size is the same two frames running (at most ~10), then in. */
	private static void settle(View root) {
		if (root.getTag(R.id.mb_dialog_settle) != null) return;
		root.setTag(R.id.mb_dialog_settle, Boolean.TRUE);
		root.setAlpha(0f);
		root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
			int frames, same, w = -1, h = -1;

			@Override
			public boolean onPreDraw() {
				frames++;
				if (root.getWidth() == w && root.getHeight() == h) same++;
				else same = 0;
				w = root.getWidth();
				h = root.getHeight();
				if (same >= 2 || frames >= 10) {
					root.getViewTreeObserver().removeOnPreDrawListener(this);
					root.animate().alpha(1f).setDuration(Motion.ms(root.getContext(), 120)).start();
				}
				return true;
			}
		});
		// a window that is not drawn again (nothing changes) still comes in
		root.postDelayed(() -> {
			if (root.getAlpha() == 0f) root.animate().alpha(1f).setDuration(120).start();
		}, 250);
	}

	private static int dp(android.content.Context c, float v) {
		return Math.round(v * c.getResources().getDisplayMetrics().density);
	}
}
