/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Short messages and alerts of the game screens in Emuvo's look, instead of an engine's own
 * on-screen text, toasts and error windows (PPSSPP, Dolphin, Flycast, Play!, ARMSX2). android.*
 * only, so every game process can use it (":n64" too). Logs "notice <text>" (MBTEST, debug builds)
 * for the UI tests.
 */
public final class MbNotice {
	private static final Handler MAIN = new Handler(Looper.getMainLooper());
	private static final String TAG_VIEW = "mb_notice";

	private MbNotice() {
	}

	/** A short message at the bottom of the game screen, for about 2.5 s. Any thread. */
	public static void show(Activity a, CharSequence text) {
		if (a == null || text == null) return;
		if (BuildConfig.DEBUG) Log.d("MBTEST", "notice " + text);
		RecentActions.add(a, "notice: " + text);
		int kind = stateKind(a, text.toString());
		MAIN.post(() -> {
			// a quick save / load is seen on the game screen too (owner, 2026-11-29)
			if (kind != 0) Motion.flash(a, kind > 0);
			if (kind != 0) UiSound.play(a, kind > 0 ? UiSound.SAVE : UiSound.LOAD);
			showNow(a, text);
		});
		// (owner, 2026-12-23) a save / load chosen in the slots window is done: after its notice, a break for the ad
		if (kind != 0 && AdBreak.takeSaveLoad()) MAIN.postDelayed(() -> AdBreak.atGameBreak(a, kind > 0 ? "save" : "load"), 1500);
	}

	/** 1: a save was made, -1: a save was loaded, 0: another notice */
	private static int stateKind(Activity a, String t) {
		try {
			if (t.equals(a.getString(R.string.mb_state_saved))) return 1;
			String slot = a.getString(R.string.mb_notice_saved_slot);
			int cut = slot.indexOf('%');
			if (cut > 0 && t.startsWith(slot.substring(0, cut))) return 1;
			if (t.equals(a.getString(R.string.mb_state_loaded)) || t.equals(a.getString(R.string.mb_playeng_loaded))) return -1;
		} catch (RuntimeException ignored) {
		}
		return 0;
	}

	public static void show(Activity a, int textRes) {
		if (a == null) return;
		show(a, a.getString(textRes));
	}

	/**
	 * Instead of Toast.makeText(…).show() (owner, 2026-11-28: the system's white toast with the
	 * app's icon, everywhere in Emuvo's look): on a screen that is open, Emuvo's notice; with no
	 * screen (a service, the application) or one that is closing, the system's toast as before.
	 */
	public static void toast(android.content.Context c, CharSequence text, boolean longer) {
		if (c == null || text == null) return;
		Activity a = activityOf(c);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "notice " + text);
		MAIN.post(() -> {
			if (a != null && !a.isFinishing() && !a.isDestroyed() && a.getWindow() != null) {
				if (a != null) RecentActions.add(a, "notice: " + text);
				showNow(a, text, longer ? 4000 : 2500);
			} else {
				android.widget.Toast.makeText(c.getApplicationContext(), text,
						longer ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT).show();
			}
		});
	}

	public static void toast(android.content.Context c, int textRes, boolean longer) {
		if (c == null) return;
		toast(c, c.getString(textRes), longer);
	}

	private static Activity activityOf(android.content.Context c) {
		while (c instanceof android.content.ContextWrapper) {
			if (c instanceof Activity) return (Activity) c;
			c = ((android.content.ContextWrapper) c).getBaseContext();
		}
		return null;
	}

	private static void showNow(Activity a, CharSequence text) {
		showNow(a, text, 2500);
	}

	/**
	 * MANUAL-05 (owner's photo, 2026-12-05: «Быстрое сохранение» in a Java game — the message half hidden
	 * behind the pause menu). A notice used to go into the GAME window, under any dialog over it (the
	 * pause menu, a slot chooser) and its dimming. Emuvo's dialogs say they are shown here; a notice goes
	 * into the top one of them that is showing over this screen, on top of everything in it.
	 */
	private static final java.util.ArrayList<java.lang.ref.WeakReference<android.app.Dialog>> DIALOGS = new java.util.ArrayList<>();

	/** Emuvo's own dialog shown over {@code a}'s screen: notices go on top of it while it shows. Main thread. */
	public static void track(android.app.Dialog d) {
		if (d == null) return;
		for (int i = DIALOGS.size() - 1; i >= 0; i--) {
			android.app.Dialog x = DIALOGS.get(i).get();
			if (x == null || x == d) DIALOGS.remove(i);
		}
		DIALOGS.add(new java.lang.ref.WeakReference<>(d));
	}

	/**
	 * The window a notice goes on: the top one showing over {@code a}'s screen. (2026-12-15, the owner's photo: «Неверный
	 * PIN…» stayed behind the PIN window — «Барлық жерді қарап шық. Бұндай қателік болмасын».) Every window of this screen
	 * counts now, not only Emuvo's dialogs that said so (track): on Android 10+ the process's windows are listed by the
	 * system (WindowInspector, newest last); before that the tracked dialogs. Only a window already on screen (a token).
	 */
	private static ViewGroup topDecor(Activity a) {
		ViewGroup game = (ViewGroup) a.getWindow().getDecorView();
		if (android.os.Build.VERSION.SDK_INT >= 29) {
			try {
				java.util.List<View> all = android.view.inspector.WindowInspector.getGlobalWindowViews();
				for (int i = all.size() - 1; i >= 0; i--) {
					View v = all.get(i);
					if (v == game) return game;
					if (hostable(a, v)) return (ViewGroup) v;
				}
			} catch (RuntimeException e) {
				Log.w("MbNotice", "windows", e);
			}
		}
		for (int i = DIALOGS.size() - 1; i >= 0; i--) {
			android.app.Dialog d = DIALOGS.get(i).get();
			if (d == null) {
				DIALOGS.remove(i);
				continue;
			}
			if (!d.isShowing() || d.getWindow() == null) continue;
			View v = d.getWindow().getDecorView();
			if (hostable(a, v)) return (ViewGroup) v;
		}
		return game;
	}

	/** A dialog's window of {@code a}'s screen that is on screen now (not a popup, not a notice's own window). */
	private static boolean hostable(Activity a, View v) {
		if (!(v instanceof ViewGroup) || v.getVisibility() != View.VISIBLE || !v.isAttachedToWindow()
				|| v.getWindowToken() == null || v.getWindowVisibility() != View.VISIBLE) return false;
		String n = v.getClass().getName();
		if (!n.endsWith("DecorView") || n.contains("Popup")) return false;
		if (v.getTag(TAG_HOST) != null) return false;
		return activityOf(v.getContext()) == a;
	}

	/** marks a notice's own popup window */
	private static final int TAG_HOST = 0x7f0b7a11;

	/** A small window (a PIN or a question in the middle): the notice goes in its own window over it, not into it. */
	private static boolean small(Activity a, View host) {
		android.util.DisplayMetrics m = new android.util.DisplayMetrics();
		a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
		return host.getWidth() < m.widthPixels * 0.9f || host.getHeight() < m.heightPixels * 0.8f;
	}

	/** The notice on screen now (one at a time), and where it is. Main thread. */
	private static Shown shown;

	private static final class Shown {
		Activity a;
		CharSequence text;
		long until;
		ViewGroup host;
		View view;
		android.widget.PopupWindow popup;
		boolean closing;
		ViewGroup watched;
		android.view.ViewTreeObserver.OnWindowFocusChangeListener focus;
	}

	private static void showNow(Activity a, CharSequence text, long ms) {
		if (a.isFinishing() || a.isDestroyed()) return;
		// the same screen's notice before it goes; a new one in its place (MANUAL-05: never two)
		if (shown != null) drop(shown);
		Shown s = new Shown();
		s.a = a;
		s.text = text;
		s.until = android.os.SystemClock.uptimeMillis() + ms;
		shown = s;
		place(s, true);
	}

	/** Puts s on the top window of its screen; again when a window opens over it or its window closes. */
	private static void place(Shown s, boolean fadeIn) {
		Activity a = s.a;
		if (shown != s || a.isFinishing() || a.isDestroyed()) return;
		long left = s.until - android.os.SystemClock.uptimeMillis();
		if (left <= 0) return;
		ViewGroup decor = topDecor(a);
		float d = a.getResources().getDisplayMetrics().density;
		TextView t = new TextView(a);
		t.setTag(TAG_VIEW);
		t.setText(s.text);
		t.setTextColor(0xFFF2F4F8);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
		t.setMaxLines(4);
		int ph = (int) (16 * d), pv = (int) (10 * d);
		t.setPadding(ph, pv, ph, pv);
		GradientDrawable bg = new GradientDrawable();
		// (MANUAL QA 02 §9) the messages in the tone of «Цвет фона» too («Графит»: as before)
		bg.setColor(AppBackground.variant(a) == -3 ? 0xEE2A3350 : AppBackground.panel(a, 0xEE)[0]);
		bg.setCornerRadius(14 * d);
		bg.setStroke((int) Math.max(1, d), 0x33FFFFFF);
		t.setBackground(bg);
		s.host = decor;
		s.view = t;
		s.popup = null;
		if (decor != a.getWindow().getDecorView() && small(a, decor)) {
			// over a small window: a window of its own above it, at the bottom of the screen
			android.util.DisplayMetrics m = new android.util.DisplayMetrics();
			a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
			t.setMaxWidth(m.widthPixels - (int) (48 * d));
			android.widget.PopupWindow p = new android.widget.PopupWindow(t, ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT, false);
			p.setTouchable(false);
			p.setFocusable(false);
			p.setOutsideTouchable(false);
			p.setAnimationStyle(0);
			p.setBackgroundDrawable(null);
			if (android.os.Build.VERSION.SDK_INT >= 23) p.setElevation(0);
			t.setTag(TAG_HOST, Boolean.TRUE);
			try {
				// (w86 shot: over the PIN window's buttons) in the free space under the window, else above it, never
				// over its buttons; bottom of the screen only when neither has room
				t.measure(View.MeasureSpec.makeMeasureSpec(m.widthPixels - (int) (48 * d), View.MeasureSpec.AT_MOST),
						View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
				int nh = t.getMeasuredHeight();
				int[] at = new int[2];
				decor.getLocationOnScreen(at);
				int below = m.heightPixels - (at[1] + decor.getHeight()), above = at[1], gap = (int) (8 * d);
				if (below >= nh + 2 * gap) p.showAtLocation(decor, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, (below - nh) / 2);
				else if (above >= nh + 2 * gap) p.showAtLocation(decor, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, (above - nh) / 2);
				else p.showAtLocation(decor, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, (int) (28 * d));
				View root = t.getRootView();
				if (root != null) root.setTag(TAG_HOST, Boolean.TRUE);
				s.popup = p;
			} catch (RuntimeException e) {
				Log.w("MbNotice", "popup", e);
				decor = (ViewGroup) a.getWindow().getDecorView();
				s.host = decor;
			}
		}
		if (s.popup == null) {
			ViewGroup game = (ViewGroup) a.getWindow().getDecorView();
			if (decor != game) {
				View under = game.findViewWithTag(TAG_VIEW);
				if (under != null) game.removeView(under);
			}
			View old = decor.findViewWithTag(TAG_VIEW);
			if (old != null) decor.removeView(old);
			FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
			lp.bottomMargin = (int) (28 * d) + bottomCovered(a, decor);
			lp.leftMargin = lp.rightMargin = (int) (24 * d);
			decor.addView(t, lp);
		}
		if (BuildConfig.DEBUG) Log.d("MBTEST", "notice on " + (s.popup != null ? "own window over a small window"
				: decor == a.getWindow().getDecorView() ? "screen" : "top window"));
		// its window closes (the dialog it was on): the rest of the time on the window under it
		t.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View v) {
			}

			@Override
			public void onViewDetachedFromWindow(View v) {
				v.removeOnAttachStateChangeListener(this);
				if (shown == s && s.view == v && !s.closing) MAIN.post(() -> {
					if (shown == s && s.view == v) {
						unwatch(s);
						place(s, false);
					}
				});
			}
		});
		if (s.popup != null) {
			// the small window it is over closes: the notice's own window goes with it; the rest of the time below
			final ViewGroup over = decor;
			over.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
				@Override
				public void onViewAttachedToWindow(View v) {
				}

				@Override
				public void onViewDetachedFromWindow(View v) {
					v.removeOnAttachStateChangeListener(this);
					if (shown != s || s.host != over || s.closing) return;
					MAIN.post(() -> {
						if (shown != s || s.host != over || s.closing) return;
						remove(s);
						place(s, false);
					});
				}
			});
		}
		// a window opens over it (it was shown first, the window right after): moved onto that window
		unwatch(s);
		s.watched = decor;
		s.focus = has -> {
			if (has || shown != s) return;
			MAIN.postDelayed(() -> {
				if (shown != s || s.closing || topDecor(s.a) == s.host) return;
				View v = s.view;
				remove(s);
				if (v != null && BuildConfig.DEBUG) Log.d("MBTEST", "notice moved over a window");
				place(s, false);
			}, 120);
		};
		decor.getViewTreeObserver().addOnWindowFocusChangeListener(s.focus);
		if (fadeIn) {
			t.setAlpha(0f);
			// AN-01: the "Animations" switch is respected (0 ms: shown / removed at once)
			t.animate().alpha(1f).setDuration(Motion.ms(t.getContext(), 150)).start();
		}
		t.postDelayed(() -> {
			if (shown != s || s.view != t) return;
			s.closing = true;
			t.animate().alpha(0f).setDuration(Motion.ms(t.getContext(), 250)).withEndAction(() -> {
				drop(s);
				// MASTER-10 test (tools/ci/night2-anim.sh): the notice's end action ran
				if (BuildConfig.DEBUG) Log.d("MBTEST", "notice removed");
			}).start();
		}, left);
	}

	/** Takes away the notice shown now, if any: a card comes to its place. Main thread. */
	public static void clear() {
		if (shown != null) drop(shown);
	}

	private static void unwatch(Shown s) {
		if (s.watched != null && s.focus != null) {
			android.view.ViewTreeObserver o = s.watched.getViewTreeObserver();
			if (o.isAlive()) o.removeOnWindowFocusChangeListener(s.focus);
		}
		s.watched = null;
		s.focus = null;
	}

	/** Takes s's view off its window (s stays the notice: place() puts it elsewhere). */
	private static void remove(Shown s) {
		boolean was = s.closing;
		s.closing = true; // our own removal: not a closed window
		unwatch(s);
		if (s.popup != null) {
			try {
				s.popup.dismiss();
			} catch (RuntimeException ignored) {
			}
		} else if (s.view != null && s.host != null && s.view.getParent() == s.host) {
			s.host.removeView(s.view);
		}
		s.view = null;
		s.popup = null;
		s.closing = was;
	}

	/** s gone for good */
	private static void drop(Shown s) {
		s.closing = true;
		remove(s);
		s.closing = true;
		if (shown == s) shown = null;
	}

	/**
	 * MASTER-06 (FP06 FINAL FIX §5): the navigation bar at the bottom of {@code decor} (the decor reaches under
	 * it edge-to-edge: Android 15, the game screens): the notice goes above it, not over the system's buttons.
	 */
	private static int bottomCovered(Activity a, ViewGroup decor) {
		if (android.os.Build.VERSION.SDK_INT < 23) return 0;
		android.view.WindowInsets in = decor.getRootWindowInsets();
		if (in == null) return 0;
		// how much of the decor's bottom lies under the bar (a dialog's window ends higher: nothing)
		int bar = in.getSystemWindowInsetBottom(); // 0 while the bar is hidden (a game in full screen)
		if (bar <= 0) return 0;
		int[] at = new int[2];
		decor.getLocationOnScreen(at);
		android.util.DisplayMetrics m = new android.util.DisplayMetrics();
		a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
		int overlap = at[1] + decor.getHeight() - (m.heightPixels - bar);
		return Math.max(0, Math.min(bar, overlap));
	}

	/** The answer of an {@link #alert}. */
	public interface Answer {
		void onAnswer(boolean yes);
	}

	/**
	 * An error or a question of the engine in Emuvo's dialog (dark rounded window, Emuvo's
	 * words for the buttons). Main thread. {@code answer} gets true for OK / Yes.
	 */
	public static void alert(Activity a, CharSequence title, CharSequence text, boolean yesNo, Answer answer) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", "notice alert " + title + ": " + text);
		RecentActions.add(a, "alert: " + title);
		if (a == null || a.isFinishing() || a.isDestroyed()) {
			if (answer != null) answer.onAnswer(false);
			return;
		}
		final boolean[] done = {false};
		// UI-81 / UI-82: a question (yes / no) and an engine's error both in the graphite look
		AlertDialog.Builder b = new app.emuvo.common.MbAlertP(a, R.style.MbGraphiteDialogFw)
				.setTitle(title == null || title.length() == 0 ? a.getString(R.string.mb_notice_title) : title)
				.setMessage(text)
				.setCancelable(!yesNo);
		if (yesNo) {
			b.setPositiveButton(R.string.mb_notice_yes, (dlg, w) -> {
				done[0] = true;
				UiSound.play(a, UiSound.CONFIRM);
				if (answer != null) answer.onAnswer(true);
			});
			b.setNegativeButton(R.string.mb_notice_no, (dlg, w) -> {
				done[0] = true;
				UiSound.play(a, UiSound.BACK);
				if (answer != null) answer.onAnswer(false);
			});
		} else {
			b.setPositiveButton(android.R.string.ok, (dlg, w) -> {
				done[0] = true;
				if (answer != null) answer.onAnswer(true);
			});
		}
		b.setOnDismissListener(dlg -> {
			if (!done[0] && answer != null) {
				done[0] = true;
				answer.onAnswer(false);
			}
		});
		AlertDialog dialog = b.create();
		if (dialog.getWindow() != null) {
			dialog.getWindow().setBackgroundDrawableResource(R.drawable.mb_ui_dialog_bg);
		}
		dialog.show();
		if (yesNo) ConfirmDialogs.style(dialog, false);
		else ConfirmDialogs.notice(dialog);
		// an engine's error: the error sound (a question has none)
		if (!yesNo) UiSound.play(a, UiSound.ERROR);
	}
}
