/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The app's screens with a gamepad (UI-53), one mechanism for every screen of the app (not the
 * game screens: there the pad plays; their pause menus have their own keys):
 * <ul>
 * <li>a frame around the focused element (UI-56: one thin white line in the element's shape, a
 * short glide to the next one), drawn over the screen so nothing changes size; only while the
 * pad is used;</li>
 * <li>A / ✕ chooses, B / ○ goes back (GamepadKeys), L1 / R1 (LB / RB) switch the tabs of
 * the screen (its row of tab chips); the d-pad and the left stick move the focus (Android's own
 * focus search; the stick comes as d-pad keys);</li>
 * </ul>
 * (UI-56: the hints line of UI-53 removed; the keys work as before.) A touch hides the frame; the
 * next pad key shows it again: no mode to switch.
 */
public final class GamepadNav {
	private final Activity activity;
	private final ViewGroup content;
	private final Frame frame;
	private final GamepadKeys keys = new GamepadKeys();
	private boolean padMode;
	/** the pad in hand is a PlayStation one (Sony): ✕ ○ L1/R1 */
	private boolean playStation;

	private GamepadNav(Activity a) {
		activity = a;
		content = a.findViewById(android.R.id.content);
		frame = new Frame(a);
		// a television has only the remote: the focus is shown from the start; (owner 2026-12-17 23:08) a screen opened
		// with the pad in hand shows it at once too (the store showed nothing until the next key)
		padMode = TvMode.is(a) || lastPad;
		ViewTreeObserver vto = content.getViewTreeObserver();
		vto.addOnGlobalFocusChangeListener((oldF, newF) -> {
			// a scrolling strip took the focus itself (it has items to focus): to its chosen item,
			// or its first — no frame round the whole strip
			if (newF instanceof android.widget.HorizontalScrollView || newF instanceof android.widget.ScrollView) {
				View item = itemOf((ViewGroup) newF);
				if (item != null) {
					content.post(item::requestFocus);
					return;
				}
			}
			follow(true);
		});
		vto.addOnScrollChangedListener(() -> follow(false));
		// (owner 2026-12-17 23:08) a dialog over the screen: the screen's own frame goes (it stayed on «+» behind the
		// dialog), and comes back when the dialog closes
		vto.addOnWindowFocusChangeListener(has -> follow(false));
		vto.addOnGlobalLayoutListener(() -> follow(false));
		// the focused element may slide in (Motion.enter: a translation, no new layout) — the frame
		// was left where the element was when its slide began; it follows it frame by frame
		vto.addOnPreDrawListener(() -> {
			if (padMode && frame.added && (frame.anim == null || !frame.anim.isRunning())) follow(false);
			return true;
		});
	}

	/** A strip's checked item (a tab), else its first focusable one; null when it has none. */
	@Nullable
	private static View itemOf(ViewGroup strip) {
		ArrayList<View> all = new ArrayList<>();
		strip.addFocusables(all, View.FOCUS_DOWN, View.FOCUSABLES_ALL);
		View first = null;
		for (View v : all) {
			if (v == strip || !v.isShown()) continue;
			if (v instanceof android.widget.Checkable && ((android.widget.Checkable) v).isChecked()) return v;
			if (first == null) first = v;
		}
		return first;
	}

	/**
	 * (MEM-003) The value holds its Activity, so held strongly here it kept every closed screen (library, settings,
	 * controls, store…) in memory for the life of the process, weak key or not. The screen's own field keeps it.
	 */
	private static final java.util.WeakHashMap<Activity, java.lang.ref.WeakReference<GamepadNav>> ALL = new java.util.WeakHashMap<>();

	/** Installed once per screen (BaseActivity, StoreActivity: the caller keeps the result in a field). */
	public static GamepadNav attach(Activity a) {
		GamepadNav n = new GamepadNav(a);
		ALL.put(a, new java.lang.ref.WeakReference<>(n));
		return n;
	}

	/** the screen's gamepad navigation, if it has one */
	@Nullable
	public static GamepadNav of(Activity a) {
		java.lang.ref.WeakReference<GamepadNav> r = ALL.get(a);
		return r != null ? r.get() : null;
	}

	/** the pad is in hand (its keys used since the last touch) */
	public boolean padMode() {
		return padMode;
	}

	// ------------------------------------------------------------------ (owner 2026-12-17, PS5) the hints line

	private Hints hints;
	@Nullable private View hintsAvoid;

	/** «A Выбрать · B Назад · L1 R1 Разделы» bottom right while the pad is in hand (the library), above {@code avoid} */
	public void hints(boolean on, @Nullable View avoid) {
		hintsAvoid = avoid;
		if (on && hints == null) hints = new Hints(activity);
		if (hints != null) hints.on = on;
		showHints();
	}

	private void showHints() {
		if (hints == null) return;
		boolean show = hints.on && padMode;
		if (show) {
			hints.ps = playStation;
			int bottom = content.getHeight();
			View av = hintsAvoid;
			if (av != null && av.isShown() && av.getHeight() > 0) {
				av.getLocationInWindow(at);
				content.getLocationInWindow(at2);
				bottom = Math.min(bottom, at[1] - at2[1]);
			}
			hints.place(content.getWidth(), bottom);
			if (!hints.added) {
				content.getOverlay().add(hints);
				hints.added = true;
			}
			hints.invalidateSelf();
		} else if (hints.added) {
			content.getOverlay().remove(hints);
			hints.added = false;
		}
	}

	private static final class Hints extends Drawable {
		boolean on, added, ps;
		private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG), badge = new Paint(Paint.ANTI_ALIAS_FLAG),
				badgeText = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final float d;
		private final String sel, back, secs;
		private float right, base;

		Hints(Context c) {
			d = c.getResources().getDisplayMetrics().density;
			text.setTextSize(11 * d);
			text.setColor(0xB3FFFFFF);
			badge.setColor(0xD9FFFFFF);
			badgeText.setTextSize(8.5f * d);
			badgeText.setColor(0xFF1B1F9A);
			badgeText.setFakeBoldText(true);
			badgeText.setTextAlign(Paint.Align.CENTER);
			sel = c.getString(R.string.mb_nav_select);
			back = c.getString(R.string.mb_nav_back);
			secs = c.getString(R.string.mb_nav_sections);
		}

		void place(int w, int bottom) {
			setBounds(0, 0, w, Math.max(bottom, 1));
			right = w - 22 * d;
			base = bottom - 12 * d;
		}

		/** one badge (a circle, or a rounded box for L1 / R1) and the gap after it */
		private float badge(Canvas c, float x, String k) {
			float h = 16 * d, w = k.length() > 1 ? 22 * d : h;
			RectF r = new RectF(x, base - h + 3 * d, x + w, base + 3 * d);
			c.drawRoundRect(r, h / 2, h / 2, badge);
			c.drawText(k, r.centerX(), r.centerY() + 3 * d, badgeText);
			return x + w + 4 * d;
		}

		@Override
		public void draw(@NonNull Canvas c) {
			String a = ps ? "✕" : "A", b = ps ? "○" : "B";
			float gap = 12 * d, k1 = 16 * d, k2 = 22 * d, sp = 4 * d;
			float total = k1 + sp + text.measureText(sel) + gap + k1 + sp + text.measureText(back) + gap
					+ k2 + sp + k2 + sp + text.measureText(secs);
			float x = right - total;
			x = badge(c, x, a);
			c.drawText(sel, x, base, text);
			x += text.measureText(sel) + gap;
			x = badge(c, x, b);
			c.drawText(back, x, base, text);
			x += text.measureText(back) + gap;
			x = badge(c, x, "L1");
			x = badge(c, x, "R1");
			c.drawText(secs, x, base, text);
		}

		@Override
		public void setAlpha(int alpha) {
		}

		@Override
		public void setColorFilter(@Nullable ColorFilter cf) {
		}

		@Override
		public int getOpacity() {
			return PixelFormat.TRANSLUCENT;
		}
	}

	private static int dp(Context c, float v) {
		return Math.round(v * c.getResources().getDisplayMetrics().density);
	}

	// ------------------------------------------------------------------ input

	private static boolean fromPad(KeyEvent e) {
		int s = e.getSource();
		return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
				|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
				|| KeyEvent.isGamepadButton(e.getKeyCode());
	}

	/**
	 * Every key of the screen (after the screen's own handling): the pad's mode, A / B, L1 / R1.
	 * True when used here.
	 */
	public boolean dispatch(KeyEvent e) {
		seen(e);
		int k = e.getKeyCode();
		if (k == KeyEvent.KEYCODE_BUTTON_L1 || k == KeyEvent.KEYCODE_BUTTON_R1) {
			if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) switchTab(k == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : -1);
			return true;
		}
		return keys.dispatch(activity, e);
	}

	/**
	 * The pad is in hand by this key; it is not used up. For a screen that takes its arrows itself, before {@link #dispatch}
	 * sees them (the library: the frame never came there, only the tab's grey ground; owner's photo 2026-12-28 21:48).
	 */
	public void seen(KeyEvent e) {
		if (!fromPad(e) && !isDpad(e.getKeyCode())) return;
		InputDevice d = e.getDevice();
		if (d != null && fromPad(e)) playStation = d.getVendorId() == 0x054C; // Sony
		setPadMode(true);
	}

	/** told when the pad is taken in hand or put down (a touch) */
	public void onMode(@Nullable Runnable r) {
		onMode = r;
	}

	@Nullable private Runnable onMode;

	private static boolean isDpad(int k) {
		return k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_LEFT
				|| k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_CENTER;
	}

	/** A finger on the screen: the frame and the hints go (back with the next pad key). */
	public void touched(MotionEvent e) {
		if (e.getActionMasked() == MotionEvent.ACTION_DOWN && e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) setPadMode(false);
	}

	/** the pad was in hand on the last screen (its keys used since the last touch) */
	private static boolean lastPad;

	private void setPadMode(boolean on) {
		lastPad = on;
		if (padMode == on) return;
		padMode = on;
		if (onMode != null) onMode.run();
		follow(false);
		showHints();
	}

	// ------------------------------------------------------------------ tabs

	/** The screen's tab chips: the row nearest the focus (else the first one on screen). */
	@Nullable
	private RadioGroup tabRow() {
		List<RadioGroup> groups = new ArrayList<>();
		collectTabs(content, groups);
		if (groups.isEmpty()) return null;
		View f = activity.getCurrentFocus();
		if (f != null) {
			for (RadioGroup g : groups) if (isAncestor(g, f)) return g;
		}
		return groups.get(0);
	}

	private static boolean isAncestor(View parent, View v) {
		for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == parent) return true;
		return false;
	}

	private static void collectTabs(View v, List<RadioGroup> out) {
		if (v.getVisibility() != View.VISIBLE || !v.isShown()) return;
		if (v instanceof RadioGroup) {
			RadioGroup g = (RadioGroup) v;
			int n = 0;
			for (int i = 0; i < g.getChildCount(); i++) {
				View c = g.getChildAt(i);
				if (c instanceof RadioButton && c.getVisibility() == View.VISIBLE && c.isEnabled()) n++;
			}
			if (n >= 2) {
				out.add(g);
				return;
			}
		}
		if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) collectTabs(g.getChildAt(i), out);
		}
	}

	/** L1 / R1: the tab before / after the open one (as a tap on it). */
	private void switchTab(int step) {
		RadioGroup g = tabRow();
		if (g == null) return;
		List<RadioButton> tabs = new ArrayList<>();
		int now = -1;
		for (int i = 0; i < g.getChildCount(); i++) {
			View c = g.getChildAt(i);
			if (!(c instanceof RadioButton) || c.getVisibility() != View.VISIBLE || !c.isEnabled()) continue;
			if (((RadioButton) c).isChecked()) now = tabs.size();
			tabs.add((RadioButton) c);
		}
		if (tabs.size() < 2) return;
		int next = now < 0 ? 0 : Math.max(0, Math.min(tabs.size() - 1, now + step));
		if (next == now) return;
		RadioButton b = tabs.get(next);
		Object tag = b.getTag();
		boolean hadFocusInTabs = activity.getCurrentFocus() != null && isAncestor(g, activity.getCurrentFocus());
		b.performClick();
		UiSound.play(activity, UiSound.TAB);
		// the screen may draw its tabs again: the focus on the open tab (or kept in the rows)
		content.post(() -> {
			if (!hadFocusInTabs) return;
			View again = tag != null ? content.findViewWithTag(tag) : null;
			if (again != null && again.isShown()) again.requestFocus();
		});
	}

	// ------------------------------------------------------------------ the frame

	private final Rect target = new Rect(), last = new Rect();
	private final int[] at = new int[2], at2 = new int[2];

	/** The frame to the focused element (gliding when the focus moved, at once when it scrolled). */
	private void follow(boolean glide) {
		View f = activity.getCurrentFocus();
		boolean show = padMode && activity.hasWindowFocus() && f != null && f.isShown() && f != content && !(f instanceof ViewGroup && f == content.getChildAt(0))
				// UI-87.9: a strip that marks its own chosen item (the library's covers): no second
				// frame round the whole strip
				&& f.getTag(R.id.mb_own_focus) == null;
		if (hints != null && hints.on) showHints();
		// (owner 2026-12-17 21:03 «қисық белгілейді») the focused element is not scaled any more: a grown chip or row
		// went past its strip's edge (cut off) and the frame was measured before it finished growing (off its element)
		grow(null);
		if (!show) {
			frame.hide(content);
			return;
		}
		// UI-87.9: where the element is on screen now — its own and its parents' translations
		// counted (offsetDescendantRectToMyCoords leaves them out: a sliding «Play» got its frame
		// a button's height above it)
		// (owner 2026-12-17 23:08) a text field inside its own rounded box (the library's search): the frame round the
		// box, not round the text inside it (it cut through the magnifier)
		if (f instanceof android.widget.EditText && f.getParent() instanceof View) {
			View box = (View) f.getParent();
			if (box.getBackground() != null && box.getHeight() <= f.getHeight() * 2.5f && box.getWidth() < content.getWidth() * 0.98f) f = box;
		}
		f.getLocationInWindow(at);
		content.getLocationInWindow(at2);
		int x = at[0] - at2[0], y = at[1] - at2[1];
		target.set(x, y, x + Math.round(f.getWidth() * f.getScaleX()), y + Math.round(f.getHeight() * f.getScaleY()));
		int out = dp(activity, 2);
		target.inset(-out, -out);
		if (!glide && frame.added && target.equals(last)) return;
		last.set(target);
		frame.radius = radiusOf(f) + out;
		frame.moveTo(content, target, glide && Motion.on(activity));
	}

	@Nullable private View grown;

	/**
	 * (owner 2026-12-17, PS5) the focused element grows by 6 % — only a small one (a tab, an icon, a button, a chip),
	 * never a whole-width row of a list; the one before goes back to its size
	 */
	private void grow(@Nullable View f) {
		if (f != null && (f.getWidth() > content.getWidth() * 0.4f || f.getHeight() > dp(activity, 120)
				|| f instanceof android.widget.EditText)) f = null;
		if (f == grown) return;
		if (grown != null) grown.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
		grown = f;
		if (f != null) f.animate().scaleX(1.06f).scaleY(1.06f).setDuration(160)
				.setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
	}

	/** a GradientDrawable's corners in a background (a state list, an inset, a ripple's layers); -1 none */
	private static float cornersIn(@Nullable Drawable bg) {
		if (bg == null) return -1;
		if (bg instanceof android.graphics.drawable.StateListDrawable || bg instanceof android.graphics.drawable.InsetDrawable) {
			Drawable cur = bg.getCurrent();
			if (cur != bg) return cornersIn(cur);
		}
		if (bg instanceof GradientDrawable && android.os.Build.VERSION.SDK_INT >= 24) {
			float r = ((GradientDrawable) bg).getCornerRadius();
			return r > 0 ? r : -1;
		}
		if (bg instanceof android.graphics.drawable.LayerDrawable) {
			android.graphics.drawable.LayerDrawable l = (android.graphics.drawable.LayerDrawable) bg;
			for (int i = 0; i < l.getNumberOfLayers(); i++) {
				float r = cornersIn(l.getDrawable(i));
				if (r > 0) return r;
			}
		}
		return -1;
	}

	/**
	 * The corners of the focused element, so the frame follows its shape (owner 2026-12-17: no square frames round
	 * round things): its background's; a square one with round corners or none, small: a circle; text without a
	 * background (a tab): a capsule
	 */
	private float radiusOf(View f) {
		float w = f.getWidth() * f.getScaleX(), h = f.getHeight() * f.getScaleY();
		float r = cornersIn(f.getBackground());
		boolean square = Math.abs(w - h) <= dp(activity, 6);
		if (r > 0) {
			r *= f.getScaleY();
			if (square && r >= Math.min(w, h) * 0.35f) return Math.min(w, h) / 2f; // a round button
			return Math.min(r, Math.min(w, h) / 2f);
		}
		if (h <= dp(activity, 64)) return square ? Math.min(w, h) / 2f : h / 2f;
		return dp(activity, 12);
	}

	/**
	 * The frame (UI-56): one thin white line (#F0F1F5, 1.5 dp; UI-87.9) round the element, no fill, no
	 * glow, its corners as the element's.
	 */
	private static final class Frame extends Drawable {
		private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
		/** (owner 2026-12-17, PS5) a soft light round the white line */
		private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final float haloW;
		float radius;
		private final RectF now = new RectF();
		private final RectF from = new RectF(), to = new RectF();
		ValueAnimator anim;
		boolean added;

		Frame(Context c) {
			float d = c.getResources().getDisplayMetrics().density;
			radius = 12 * d;
			line.setStyle(Paint.Style.STROKE);
			// a television is seen from the sofa: a line twice as thick (owner, 2026-12-15: Emuvo on TV)
			line.setStrokeWidth((TvMode.is(c) ? 3f : 2f) * d);
			line.setColor(c.getColor(R.color.mb_g_focus)); // CDC-9: android.* only (API 23+)
			haloW = (TvMode.is(c) ? 7f : 5f) * d;
			halo.setStyle(Paint.Style.STROKE);
			halo.setStrokeWidth(haloW);
			halo.setColor(0x2EFFFFFF);
		}

		void moveTo(ViewGroup host, Rect r, boolean glide) {
			if (!added) {
				host.getOverlay().add(this);
				setBounds(0, 0, host.getWidth(), host.getHeight());
				added = true;
				glide = false;
			}
			setBounds(0, 0, host.getWidth(), host.getHeight());
			to.set(r);
			if (anim != null) anim.cancel();
			if (!glide || now.isEmpty()) {
				now.set(to);
				invalidateSelf();
				return;
			}
			from.set(now);
			anim = ValueAnimator.ofFloat(0f, 1f);
			anim.setDuration(120);
			anim.addUpdateListener(a -> {
				float t = (float) a.getAnimatedValue();
				now.set(from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
						from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t);
				invalidateSelf();
			});
			anim.start();
		}

		void hide(ViewGroup host) {
			if (!added) return;
			if (anim != null) anim.cancel();
			host.getOverlay().remove(this);
			added = false;
			now.setEmpty();
		}

		@Override
		public void draw(@NonNull Canvas c) {
			if (now.isEmpty()) return;
			float o = haloW / 2f + line.getStrokeWidth() / 2f;
			RectF out = new RectF(now.left - o, now.top - o, now.right + o, now.bottom + o);
			c.drawRoundRect(out, radius + o, radius + o, halo);
			c.drawRoundRect(now, radius, radius, line);
		}

		@Override
		public void setAlpha(int alpha) {
		}

		@Override
		public void setColorFilter(@Nullable ColorFilter cf) {
		}

		@Override
		public int getOpacity() {
			return PixelFormat.TRANSLUCENT;
		}
	}
}
