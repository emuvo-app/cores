/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * UI-78: the look of the «Вдвоём по сети» windows (search, found games, typed address, the
 * engines' host / join / waiting windows): the game menu's graphite panel over the dimmed game,
 * graphite buttons (the main one a little lighter), the found phones in one card, the address
 * field with a thin line. Framework views only (the engines' processes have no AndroidX).
 * Only the look: what the windows do stays with their callers.
 */
public final class NetDialogs {
	// MASTER-06 (night 3): text, secondary text, icons and the focus frame from the shared graphite
	// colours (mb_g_text / mb_g_text2 / mb_g_icon / mb_g_focus: the same values); the button colours
	// and the line here have no shared resource of the same meaning
	private static final int LINE = 0x1FFFFFFF, BTN = 0xFF2A303B, BTN_MAIN = 0xFF4A5262;

	private NetDialogs() {
	}

	/** A row of {@link #deviceList} chosen (API 23: no IntConsumer). */
	public interface Pick {
		void picked(int index);
	}

	/** The graphite alert of the game screens (MbGraphiteDialogFw). */
	public static android.app.AlertDialog.Builder builder(Context c) {
		return new app.emuvo.common.MbAlertP(c, R.style.MbGraphiteDialogFw);
	}

	/** Shows the dialog in the net windows' look (see {@link #look}). */
	public static android.app.AlertDialog show(android.app.AlertDialog.Builder b) {
		android.app.AlertDialog d = b.create();
		panel(d);
		d.show();
		look(d);
		return d;
	}

	/** Shows any dialog (an AppCompat one too: the libretro screen) in the net windows' look. */
	public static <T extends Dialog> T showDialog(T d) {
		panel(d);
		d.show();
		look(d);
		return d;
	}

	/** Before show: the pause menu's graphite panel, the game behind dimmed as there (UI-68…UI-72). */
	public static void panel(Dialog d) {
		if (d.getWindow() == null) return;
		Context c = d.getContext();
		float dp = c.getResources().getDisplayMetrics().density;
		d.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(PauseMenu.panel(c), (int) (16 * dp)));
		d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
		d.getWindow().setDimAmount(0.45f);
		// the keyboard pushes the window up instead of covering the field (typed address)
		d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
	}

	/** After show: its buttons graphite (OK / the first one a little lighter), the gamepad's frame. */
	public static void look(Dialog d) {
		if (d.getWindow() == null) return;
		View root = d.getWindow().getDecorView();
		wrapTitle(d);
		button(root.findViewById(android.R.id.button1), true);
		button(root.findViewById(android.R.id.button2), false);
		button(root.findViewById(android.R.id.button3), false);
	}

	/**
	 * UI-87.3: the alert's title is one line with «…» in the framework and AppCompat layouts —
	 * a long one (a file's name, a long translation) was cut. Whole, on as many lines as it needs
	 * (up to 4; the size stays).
	 */
	public static void wrapTitle(Dialog d) {
		if (d.getWindow() == null) return;
		View root = d.getWindow().getDecorView();
		int[] ids = {root.getResources().getIdentifier("alertTitle", "id", "android"),
				root.getResources().getIdentifier("alertTitle", "id", d.getContext().getPackageName())};
		for (int id : ids) {
			View t = id != 0 ? root.findViewById(id) : null;
			if (t instanceof TextView) {
				TextView tv = (TextView) t;
				tv.setSingleLine(false);
				tv.setMaxLines(4);
				tv.setEllipsize(null);
				tv.setHorizontallyScrolling(false);
			}
		}
	}

	/** UI-81: a dialog button in the plain graphite (not the lighter main one). */
	public static void plain(Button b) {
		b.setBackground(focusable(b.getContext(), round(b.getContext(), BTN, 10, LINE), 10));
	}

	private static void button(View v, boolean main) {
		if (!(v instanceof Button) || v.getVisibility() != View.VISIBLE) return;
		Button b = (Button) v;
		Context c = b.getContext();
		b.setAllCaps(false);
		b.setTextColor(b.getContext().getColor(R.color.mb_g_text));
		b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		b.setTextSize(TypedValue.COMPLEX_UNIT_SP, PlatformUi.SP_BUTTON);
		b.setStateListAnimator(null);
		b.setBackground(focusable(c, round(c, main ? BTN_MAIN : BTN, 10, main ? 0x33FFFFFF : LINE), 10));
		// UI-87.4: 48 dp (the standard button and touch height; was 42), 8 dp above / below the
		// text so a wrapped label is not pressed to the edges
		int h = dp(c, PlatformUi.GAP_L), v8 = dp(c, PlatformUi.GAP_S);
		b.setPadding(h, v8, h, v8);
		b.setMinHeight(dp(c, 48));
		b.setMinimumHeight(dp(c, 48));
		ViewGroup.LayoutParams lp = b.getLayoutParams();
		if (lp instanceof ViewGroup.MarginLayoutParams) {
			((ViewGroup.MarginLayoutParams) lp).setMarginStart(dp(c, PlatformUi.GAP_S));
			b.setLayoutParams(lp);
		}
	}

	/** UI-79: the dialog's buttons side by side, each half of the row (same width and height). */
	public static void equalButtons(Dialog d) {
		if (d.getWindow() == null) return;
		View root = d.getWindow().getDecorView();
		for (String pkg : new String[]{"android", d.getContext().getPackageName()}) {
			int spacer = root.getResources().getIdentifier("spacer", "id", pkg);
			View sp = spacer != 0 ? root.findViewById(spacer) : null;
			if (sp != null) sp.setVisibility(View.GONE);
		}
		for (int id : new int[]{android.R.id.button3, android.R.id.button2, android.R.id.button1}) {
			View b = root.findViewById(id);
			if (b == null || b.getVisibility() != View.VISIBLE) continue;
			ViewGroup.LayoutParams lp = b.getLayoutParams();
			if (lp instanceof LinearLayout.LayoutParams) {
				LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) lp;
				l.width = 0;
				l.weight = 1f;
				// UI-87.4: 4 + 4 = 8 dp between the buttons (was 12)
				l.setMarginStart(dp(b.getContext(), PlatformUi.GAP_XS));
				l.setMarginEnd(dp(b.getContext(), PlatformUi.GAP_XS));
				b.setLayoutParams(l);
			}
			if (b.getParent() instanceof LinearLayout) {
				LinearLayout bar = (LinearLayout) b.getParent();
				bar.setOrientation(LinearLayout.HORIZONTAL);
				// 20 + 4: the buttons 24 dp from the window's sides, as before
				bar.setPadding(dp(b.getContext(), PlatformUi.GAP_XL), bar.getPaddingTop(), dp(b.getContext(), PlatformUi.GAP_XL), dp(b.getContext(), PlatformUi.GAP_L));
				followStacking(bar);
			}
		}
	}

	/**
	 * NIGHT 06 §6.2: the alert's button bar (ButtonBarLayout) puts its buttons one under another when they do not fit
	 * side by side (a small screen — 320 × 640 —, a large font, a long translation). With the side-by-side sizes above
	 * (width 0, weight 1) a stacked bar had buttons 0 px wide that shared the window's height: the window «Cancel
	 * download?» showed a tall empty area and no buttons. Stacked: each button the bar's whole width, its own
	 * height; side by side again (the screen turned, wider): half each, as above.
	 */
	private static void followStacking(LinearLayout bar) {
		if (bar.getTag(R.id.mb_ui_stack_follow) != null) return;
		bar.setTag(R.id.mb_ui_stack_follow, Boolean.TRUE);
		bar.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
			boolean stacked = bar.getOrientation() == LinearLayout.VERTICAL;
			boolean changed = false;
			for (int i = 0; i < bar.getChildCount(); i++) {
				View c = bar.getChildAt(i);
				if (!(c instanceof android.widget.Button) || !(c.getLayoutParams() instanceof LinearLayout.LayoutParams)) continue;
				LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
				int w = stacked ? ViewGroup.LayoutParams.MATCH_PARENT : 0;
				float weight = stacked ? 0f : 1f;
				if (lp.width != w || lp.weight != weight) {
					lp.width = w;
					lp.weight = weight;
					lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
					int gap = dp(c.getContext(), PlatformUi.GAP_XS);
					if (stacked) lp.setMargins(0, gap, 0, gap);
					else {
						lp.setMargins(0, 0, 0, 0);
						lp.setMarginStart(gap);
						lp.setMarginEnd(gap);
					}
					c.setLayoutParams(lp);
					changed = true;
				}
			}
			if (changed) bar.post(bar::requestLayout);
		});
	}

	/**
	 * UI-79: the window in the middle of the screen with the same margins on both sides: as wide as
	 * the screen allows less 16 dp each side, at most {@code maxDp} (landscape: a compact window).
	 */
	public static void centred(Dialog d, int maxDp) {
		if (d.getWindow() == null) return;
		Context c = d.getContext();
		// UI-87.6: the area the window may really use (status / navigation bars, a camera cutout
		// at the side in landscape, the keyboard) — the whole display's width was used before, so
		// in landscape with a side cutout the window could reach under it
		android.graphics.Rect area = usable(c);
		// the window's background is inset 16 dp on each side (PauseMenu panel): its width counts them
		int w = Math.min(area.width(), dp(c, maxDp + 32));
		d.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
		d.getWindow().setGravity(Gravity.CENTER);
		// taller than the area (landscape, long lists): the window is the area's height — the
		// alert's content part shrinks and scrolls, the title and the buttons stay in view
		View decor = d.getWindow().getDecorView();
		decor.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
			@Override
			public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
				int max = usable(c).height();
				if (max > 0 && v.getHeight() > max && d.getWindow() != null) {
					v.removeOnLayoutChangeListener(this);
					ScreenAlive.size(d.getWindow(), w, max);
				}
			}
		});
	}

	/**
	 * UI-87.6: the part of the screen a window may use: the owner activity's visible frame (no
	 * system bars, no keyboard) less a display cutout it reaches into; the display when there is no
	 * activity (or it is not laid out yet).
	 */
	public static android.graphics.Rect usable(Context c) {
		// (MANUAL-02, 2026-12-05: the same menu in the same orientation came out in two widths. The visible
		//  frame of the decor is in SCREEN coordinates and may still be the previous orientation's right after
		//  a turn, while it was clipped with the app window's DisplayMetrics — the window's own size, narrower
		//  than the screen by a side cut-out. Now: the window's real size as laid out NOW, minus its insets
		//  (cut-out, bars shown), all in the window's own coordinates; checked against the orientation.)
		android.graphics.Rect r = new android.graphics.Rect();
		Context x = c;
		while (x instanceof android.content.ContextWrapper && !(x instanceof android.app.Activity)) {
			x = ((android.content.ContextWrapper) x).getBaseContext();
		}
		boolean land = c.getResources().getConfiguration().orientation
				== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		if (x instanceof android.app.Activity && ((android.app.Activity) x).getWindow() != null) {
			android.app.Activity a = (android.app.Activity) x;
			int w = 0, h = 0;
			if (android.os.Build.VERSION.SDK_INT >= 30) {
				android.graphics.Rect b = a.getWindowManager().getCurrentWindowMetrics().getBounds();
				w = b.width();
				h = b.height();
			} else {
				View decor = a.getWindow().getDecorView();
				w = decor.getWidth();
				h = decor.getHeight();
			}
			// a size of the other orientation (not laid out again yet): its sides swapped
			if (w > 0 && h > 0 && (w > h) != land) {
				int t = w;
				w = h;
				h = t;
			}
			if (w > 0 && h > 0) {
				r.set(0, 0, w, h);
				View decor = a.getWindow().getDecorView();
				android.view.WindowInsets in = decor.getRootWindowInsets();
				if (in != null && (decor.getWidth() > decor.getHeight()) == land) {
					int l = in.getSystemWindowInsetLeft(), t = in.getSystemWindowInsetTop();
					int rr = in.getSystemWindowInsetRight(), bb = in.getSystemWindowInsetBottom();
					if (android.os.Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null) {
						android.view.DisplayCutout cut = in.getDisplayCutout();
						l = Math.max(l, cut.getSafeInsetLeft());
						t = Math.max(t, cut.getSafeInsetTop());
						rr = Math.max(rr, cut.getSafeInsetRight());
						bb = Math.max(bb, cut.getSafeInsetBottom());
					}
					r.set(l, t, w - rr, h - bb);
				}
			}
		}
		if (r.width() <= 0 || r.height() <= 0) {
			android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
			r.set(0, 0, m.widthPixels, m.heightPixels);
		}
		return r;
	}

	/**
	 * The found phones and «Ввести адрес» in one rounded card with thin lines between them: a
	 * line icon in a small box, the name, its address under it, ›. Scrolls when long.
	 * {@code names} / {@code addresses}: the found ones (an address may be null); the last row is
	 * {@code manual} (the keyboard icon). {@code pick} gets the row's index (names.size(): manual).
	 */
	public static View deviceList(Context c, List<String> names, List<String> addresses, String manual,
								  Pick pick) {
		LinearLayout card = rowCard(c);
		for (int i = 0; i <= names.size(); i++) {
			boolean typed = i == names.size();
			int index = i;
			card.addView(row(c, typed ? R.drawable.mb_p_ic_keyboard : R.drawable.mb_p_ic_phone,
					typed ? manual : names.get(i), typed ? null : addresses.get(i), v -> pick.picked(index)),
					new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		return rowScroll(c, card);
	}

	/**
	 * UI-86.4: a plain list of choices that each lead on (name and a chevron, no icon), in one card;
	 * {@code pick} gets the index. Put it in a dialog with setView.
	 */
	public static View linkList(Context c, List<String> names, Pick pick) {
		LinearLayout card = rowCard(c);
		for (int i = 0; i < names.size(); i++) {
			int index = i;
			card.addView(row(c, 0, names.get(i), null, v -> pick.picked(index)),
					new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		return rowScroll(c, card);
	}

	/**
	 * UI-86.7: a small menu of actions — each row a bare line icon, the name and a chevron — in one
	 * card; {@code pick} gets the index.
	 */
	public static View actionList(Context c, int[] icons, List<String> names, Pick pick) {
		LinearLayout card = rowCard(c);
		for (int i = 0; i < names.size(); i++) {
			int index = i;
			card.addView(row(c, icons[i], false, names.get(i), null, v -> pick.picked(index)),
					new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		return rowScroll(c, card);
	}

	private static LinearLayout rowCard(Context c) {
		LinearLayout card = new LinearLayout(c);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setBackground(round(c, 0x08FFFFFF, 14, LINE));
		GradientDrawable div = new GradientDrawable();
		div.setColor(LINE);
		div.setSize(1, Math.max(1, dp(c, 1)));
		card.setDividerDrawable(div);
		card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
		int p = Math.max(1, dp(c, 1));
		card.setPadding(p, p, p, p);
		return card;
	}

	private static View rowScroll(Context c, LinearLayout card) {
		ScrollView s = new ScrollView(c);
		s.setOverScrollMode(View.OVER_SCROLL_NEVER);
		s.setVerticalScrollBarEnabled(false);
		s.addView(card);
		FrameLayout f = new FrameLayout(c);
		int side = dp(c, PlatformUi.GAP_XL);
		f.setPadding(side, dp(c, PlatformUi.GAP_XS), side, dp(c, PlatformUi.GAP_XS));
		f.addView(s, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return f;
	}

	private static View row(Context c, int icon, String name, String sub, View.OnClickListener click) {
		return row(c, icon, true, name, sub, click);
	}

	private static View row(Context c, int icon, boolean boxed, String name, String sub,
							View.OnClickListener click) {
		LinearLayout r = new LinearLayout(c);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPadding(dp(c, PlatformUi.GAP_M), dp(c, PlatformUi.GAP_S), dp(c, PlatformUi.GAP_M), dp(c, PlatformUi.GAP_S));
		r.setMinimumHeight(dp(c, 60));
		r.setFocusable(true);
		r.setClickable(true);
		r.setBackground(focusable(c, round(c, Color.TRANSPARENT, 13, 0), 13));
		r.setOnClickListener(click);
		if (icon != 0 && !boxed) {
			// UI-86.7: a bare line icon, white-grey, before the name
			ImageView iv = new ImageView(c);
			iv.setImageResource(icon);
			iv.setColorFilter(iv.getContext().getColor(R.color.mb_g_icon));
			iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22));
			ilp.setMarginStart(dp(c, PlatformUi.GAP_XS));
			ilp.setMarginEnd(dp(c, PlatformUi.GAP_L));
			r.addView(iv, ilp);
			r.setMinimumHeight(dp(c, 56));
		} else if (icon != 0) {
			FrameLayout box = new FrameLayout(c);
			box.setBackground(round(c, 0x0AFFFFFF, 10, LINE));
			ImageView iv = new ImageView(c);
			iv.setImageResource(icon);
			iv.setColorFilter(iv.getContext().getColor(R.color.mb_g_icon));
			iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			box.addView(iv, new FrameLayout.LayoutParams(dp(c, 22), dp(c, 22), Gravity.CENTER));
			LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40));
			blp.setMarginEnd(dp(c, PlatformUi.GAP_L));
			r.addView(box, blp);
		} else {
			r.setMinimumHeight(dp(c, 52));
		}
		LinearLayout texts = new LinearLayout(c);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setText(name);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
		texts.addView(t);
		if (sub != null && !sub.isEmpty()) {
			TextView st = new TextView(c);
			st.setText(sub);
			st.setTextColor(st.getContext().getColor(R.color.mb_g_text2));
			st.setTextSize(TypedValue.COMPLEX_UNIT_SP, PlatformUi.SP_SECONDARY);
			LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			slp.topMargin = dp(c, PlatformUi.GAP_HAIR);
			texts.addView(st, slp);
		}
		r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		ImageView ch = new ImageView(c);
		ch.setImageResource(R.drawable.mb_g_chevron);
		ch.setColorFilter(ch.getContext().getColor(R.color.mb_g_text2));
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 16), dp(c, 16));
		clp.setMarginStart(dp(c, PlatformUi.GAP_S));
		r.addView(ch, clp);
		return r;
	}

	/** The address field: white text, grey hint, a thin line (white while it is the field typed in). */
	public static void field(EditText e) {
		Context c = e.getContext();
		e.setTextColor(e.getContext().getColor(R.color.mb_g_text));
		e.setHintTextColor(0xFF6E7787);
		e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
		StateListDrawable s = new StateListDrawable();
		s.addState(new int[]{android.R.attr.state_focused}, round(c, 0x33000000, 10, 0xE6FFFFFF));
		s.addState(new int[]{}, round(c, 0x33000000, 10, 0x2EFFFFFF));
		e.setBackground(s);
		int h = dp(c, PlatformUi.GAP_L);
		e.setPadding(h, dp(c, PlatformUi.GAP_M), h, dp(c, PlatformUi.GAP_M));
		e.setMinHeight(dp(c, 46));
	}

	/** UI-80: a PIN field (as {@link #field}): large white digits, evenly spaced, in the middle. */
	public static void pinField(EditText e) {
		field(e);
		e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
		e.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
		e.setLetterSpacing(0.4f);
		e.setGravity(Gravity.CENTER);
		e.setMinHeight(dp(e.getContext(), 56));
	}

	private static Drawable focusable(Context c, GradientDrawable bg, int radiusDp) {
		GradientDrawable f = PlatformUi.focusFrame(c, radiusDp);
		StateListDrawable s = new StateListDrawable();
		s.addState(new int[]{android.R.attr.state_focused}, new LayerDrawable(new Drawable[]{bg, f}));
		s.addState(new int[]{android.R.attr.state_pressed}, new LayerDrawable(new Drawable[]{bg, round(c, 0x14FFFFFF, radiusDp, 0)}));
		s.addState(new int[]{}, bg);
		return s;
	}

	private static GradientDrawable round(Context c, int color, int radiusDp, int stroke) {
		GradientDrawable g = new GradientDrawable();
		g.setColor(color);
		g.setCornerRadius(dp(c, radiusDp));
		if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
		return g;
	}

	private static int dp(Context c, float v) {
		return Math.round(v * c.getResources().getDisplayMetrics().density);
	}
}
