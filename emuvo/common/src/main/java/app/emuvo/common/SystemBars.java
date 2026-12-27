/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.Build;
import android.view.View;
import android.view.Window;

import java.lang.reflect.Method;

/**
 * Hides the system bars of a game window (full screen, bars come back for a moment by a swipe).
 *
 * <p>The Android 11 calls (getWindowInsetsController, setSystemBarsBehavior, hide,
 * WindowInsets.Type.systemBars) go through reflection on purpose: called directly, R8 moves each
 * call into a generated "API outline" class and merges identical outlines across the whole app, so
 * in a minified build the N64 screen ran outlines named after AndroidX classes
 * (androidx.core.view.WindowInsetsControllerCompat$Impl30$$ExternalSyntheticApiModelOutline1, job
 * 1122-1642m), against the rule that ":n64" runs no AndroidX class (docs/licences.md).
 */
public final class SystemBars {
	private SystemBars() {
	}

	/** Same flags for both: immersive sticky, no status / navigation bar. */
	@SuppressWarnings("deprecation")
	public static void hide(Window w, boolean layoutFullscreen) {
		if (w == null) return;
		View decor = w.getDecorView(); // first: before setContentView the window has no decor yet
		if (Build.VERSION.SDK_INT >= 30) {
			// the layout over the whole display too: Android 11+ takes it from the window (the old
			// LAYOUT_FULLSCREEN flags below were never reached there, so «full» screens stopped
			// under the status bar's place: owner, 2026-12-01, a strip on top)
			if (layoutFullscreen) {
				try {
					Window.class.getMethod("setDecorFitsSystemWindows", boolean.class).invoke(w, false);
				} catch (Throwable ignored) {
					// (the flags below)
				}
			}
			if (hide30(decor, w)) return;
		}
		int flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
				| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
		if (layoutFullscreen) {
			flags |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
		}
		// a game screen's own full-screen layout stays when every screen's hiding comes after it
		flags |= decor.getSystemUiVisibility() & (View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
		decor.setSystemUiVisibility(flags);
	}

	private static boolean hide30(View decor) {
		return hide30(decor, null);
	}

	/**
	 * @param w the window: before its decor is attached (a screen being created) the window's own controller
	 *          takes the request, so the screen's first frame already has no bars (FP06 PRE-FIX §01)
	 */
	private static boolean hide30(View decor, Window w) {
		try {
			Object c = View.class.getMethod("getWindowInsetsController").invoke(decor);
			if (c == null && w != null) c = Window.class.getMethod("getInsetsController").invoke(w);
			if (c == null) return true; // not attached yet: nothing to do, as before
			Class<?> wic = Class.forName("android.view.WindowInsetsController");
			int swipe = wic.getField("BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE").getInt(null);
			int bars = (Integer) Class.forName("android.view.WindowInsets$Type").getMethod("systemBars").invoke(null);
			wic.getMethod("setSystemBarsBehavior", int.class).invoke(c, swipe);
			Method hide = wic.getMethod("hide", int.class);
			hide.invoke(c, bars);
			return true;
		} catch (Throwable e) {
			return false; // the old flags below
		}
	}

	/**
	 * Every screen of the app without the status and navigation bars (the owner: battery / clock
	 * and Back / Home only when pulled in by a swipe). Hidden again when a screen comes back or
	 * gets the focus back (after a dialog or a swipe).
	 */
	/**
	 * (owner, 2026-12-09, photo: Back / Home / Recents beside a full-screen ad) the ad's screen without the
	 * bars too — only the bars: its cut-out mode and insets stay the SDK's own (§08: with those changed the
	 * ad and its ✕ went off-centre). A swipe brings them for a moment, as on every screen; hidden again when
	 * the ad's window gets the focus back.
	 */
	private static void adBars(android.app.Activity a) {
		try {
			View decor = a.getWindow().getDecorView();
			decor.post(() -> hide(a.getWindow(), false));
			if (decor.getTag(R.id.mb_bars_watched) == null) {
				decor.setTag(R.id.mb_bars_watched, Boolean.TRUE);
				decor.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
					if (has) hide(a.getWindow(), false);
				});
			}
		} catch (RuntimeException ignored) {
			// the ad's screen as the SDK made it
		}
	}

	/** How long Google's full-screen ad may stay in front before it is closed by itself. */
	static final long AD_MAX_MS = 60_000;

	/**
	 * (owner, 2026-12-10, photo: the test ad left open, the phone got warm) the ad's page keeps drawing while it is
	 * in front, and the screen did not turn off: the ad's window does not keep the screen on, and after
	 * {@link #AD_MAX_MS} in front the ad is closed (the library comes back, as after its ✕). Leaving the ad
	 * (its link opened, the screen off) stops the count; coming back starts it again.
	 */
	private static void adTimer(android.app.Activity a, boolean front) {
		try {
			View decor = a.getWindow().getDecorView();
			Runnable close = (Runnable) decor.getTag(R.id.mb_ad_close);
			if (close == null) {
				close = () -> {
					if (a.isFinishing()) return;
					if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "ads interstitial closed after " + AD_MAX_MS / 1000 + " s in front");
					a.finish();
				};
				decor.setTag(R.id.mb_ad_close, close);
			}
			decor.removeCallbacks(close);
			if (front) {
				a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
				decor.setKeepScreenOn(false);
				decor.postDelayed(close, AD_MAX_MS);
			}
		} catch (RuntimeException ignored) {
			// the ad as the SDK made it
		}
	}

	/**
	 * Debug builds only, for measuring the ad's place on a phone (owner, 2026-12-10: the ad a little low):
	 * `setprop debug.emuvo.adwin full` lays the ad's window over the whole display (under the cut-out too).
	 * Without the property nothing changes.
	 */
	private static void adWindowTrial(android.app.Activity a) {
		if (!BuildConfig.DEBUG || !"full".equals(ProcessRules.sysProp("debug.emuvo.adwin"))) return;
		try {
			Window w = a.getWindow();
			if (Build.VERSION.SDK_INT >= 28) {
				android.view.WindowManager.LayoutParams lp = w.getAttributes();
				lp.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? 3 : 1;
				w.setAttributes(lp);
			}
			hide(w, true);
			android.util.Log.d("MBTEST", "ads window trial: full");
		} catch (RuntimeException ignored) {
			// as the SDK made it
		}
	}

	/** Google's full-screen ad screen */
	private static boolean foreign(android.app.Activity a) {
		return "AdActivity".equals(a.getClass().getSimpleName());
	}

	/**
	 * A dialog has a window of its own, and while it has the focus its window decides the bars:
	 * Back / Home showed beside every dialog (the owner, 2026-11-28: the game menu on the library).
	 * The screen loses the focus when a dialog opens; then every other dialog-type window of the
	 * app gets the same hidden bars, and again whenever it gets the focus back after a swipe.
	 * The window list is Android's own (no public way to reach a dialog's window from here);
	 * where it can't be read nothing changes.
	 */
	@SuppressWarnings("unchecked")
	private static void hideDialogs(View screen) {
		try {
			Class<?> g = Class.forName("android.view.WindowManagerGlobal");
			Object global = g.getMethod("getInstance").invoke(null);
			java.lang.reflect.Field f = g.getDeclaredField("mViews");
			f.setAccessible(true);
			java.util.List<View> views;
			synchronized (global) {
				views = new java.util.ArrayList<>((java.util.List<View>) f.get(global));
			}
			for (View v : views) {
				if (v == screen || !v.isAttachedToWindow()) continue;
				if (!(v.getLayoutParams() instanceof android.view.WindowManager.LayoutParams)) continue;
				int type = ((android.view.WindowManager.LayoutParams) v.getLayoutParams()).type;
				// FP06 PRE-FIX §03: also the pop-up windows (a ⋮ menu, a drop-down list: sub-windows of a screen). They
				// take the focus too, and with their own bar flags the phone showed Back / Home / Recents beside them
				boolean popup = type >= android.view.WindowManager.LayoutParams.FIRST_SUB_WINDOW
						&& type <= android.view.WindowManager.LayoutParams.LAST_SUB_WINDOW;
				if (type != android.view.WindowManager.LayoutParams.TYPE_APPLICATION && !popup) continue;
				hideView(v);
				Haptics.quietTree(v); // FP06 §2: dialogs and pop-up menus too
				if (!popup) DialogTone.tone(v.getContext(), v); // (MANUAL QA 03 §4) the dialog in the «Цвет фона» tone
				if (v.getTag(R.id.mb_bars_watched) == null) {
					v.setTag(R.id.mb_bars_watched, Boolean.TRUE);
					watchKeyboard(v);
					v.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
						if (has) hideView(v);
					});
				}
			}
		} catch (Throwable ignored) {
			// no window list on this Android: the bars stay as before
		}
	}

	/**
	 * The phone keyboard brings Back / Home with it, and stops short of them (a strip beside it):
	 * the owner, 2026-11-29, on the browser's address and a Java game. Whenever a window lays out
	 * with the keyboard and the navigation bar both shown, the navigation bar is hidden again;
	 * the keyboard then takes the whole width. Android 11+ (the insets API); older: as before.
	 */
	private static void watchKeyboard(View decor) {
		if (Build.VERSION.SDK_INT >= 30) watchKeyboard30(decor);
	}

	@android.annotation.TargetApi(30)
	private static void watchKeyboard30(View decor) {
		// a layout pass did not always come after the keyboard (owner, 2026-11-29: Back / Home still
		// beside it on the browser's address): also after the keyboard's own animation, and once
		// more a moment later (the phone's system may show the bar again right after)
		Runnable check = () -> keyboardCheck(decor);
		decor.getViewTreeObserver().addOnGlobalLayoutListener(check::run);
		decor.setWindowInsetsAnimationCallback(new android.view.WindowInsetsAnimation.Callback(
				android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
			@Override
			public android.view.WindowInsets onProgress(android.view.WindowInsets insets,
					java.util.List<android.view.WindowInsetsAnimation> running) {
				return insets;
			}

			@Override
			public void onEnd(android.view.WindowInsetsAnimation animation) {
				if ((animation.getTypeMask() & android.view.WindowInsets.Type.ime()) != 0) {
					check.run();
					decor.postDelayed(check, 350);
				}
			}
		});
	}

	@android.annotation.TargetApi(30)
	private static void keyboardCheck(View decor) {
		android.view.WindowInsets in = decor.getRootWindowInsets();
		if (in == null) return;
		if (in.isVisible(android.view.WindowInsets.Type.ime())
				&& in.isVisible(android.view.WindowInsets.Type.navigationBars())) {
			android.view.WindowInsetsController c = decor.getWindowInsetsController();
			if (c == null) return;
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "bars: keyboard with the navigation bar -> hidden");
			c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
			c.hide(android.view.WindowInsets.Type.navigationBars());
		}
	}

	@SuppressWarnings("deprecation")
	private static void hideView(View decor) {
		if (Build.VERSION.SDK_INT >= 30 && hide30(decor)) return;
		decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
				| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
	}

	/** Settings → General → orientation (UI-36, Orientation): 0 auto-rotate, 1 portrait, 2 landscape. */
	public static final String PREF_ORIENTATION = "mb_orientation";

	public static int orientation(android.content.Context c) {
		return Orientation.general(c);
	}

	/**
	 * (owner 2026-12-24 00:00 «настройкадағы вертикально/горизонтально істемейді») when the general setting was last
	 * chosen: the time of the file files/mb_orientation_at (a file, not a pref: the game process and the main one write
	 * the prefs each with its own copy). A game's own orientation chosen before that gives way to it (MicroActivity),
	 * the newest choice wins. No file yet (the first start of this version): made now, so the games' own choices made
	 * before — which kept the general Горизонтально / Вертикально from them — give way once.
	 */
	public static long orientationChosenAt(android.content.Context c) {
		java.io.File f = new java.io.File(c.getApplicationContext().getFilesDir(), "mb_orientation_at");
		try {
			//noinspection ResultOfMethodCallIgnored
			if (!f.exists()) f.createNewFile();
		} catch (java.io.IOException | RuntimeException ignored) {
		}
		return f.lastModified();
	}

	/** the time before which a Java game's own orientation had given way to the general setting (OrientationStamp) */
	public static long javaOrientationSince(android.content.Context c) {
		return OrientationStamp.javaSince(c.getApplicationContext().getFilesDir());
	}

	public static void orientationChosenNow(android.content.Context c) {
		javaOrientationSince(c); // kept before the general setting's time moves on
		java.io.File f = new java.io.File(c.getApplicationContext().getFilesDir(), "mb_orientation_at");
		try {
			//noinspection ResultOfMethodCallIgnored
			f.createNewFile();
			//noinspection ResultOfMethodCallIgnored
			f.setLastModified(System.currentTimeMillis());
		} catch (java.io.IOException | RuntimeException ignored) {
		}
	}

	/**
	 * (CORE-RETRO-001) a game's own orientation is chosen now (its marker file mb_orient_owner): not older than the
	 * general setting's time, whose file is made first — so the choice counts (OrientationStamp)
	 */
	public static void ownOrientationChosenNow(android.content.Context c, java.io.File marker) {
		OrientationStamp.ownChosenNow(c.getApplicationContext().getFilesDir(), marker);
	}

	public static void setOrientation(android.app.Activity a, int o) {
		Prefs.of(a).edit().putInt(PREF_ORIENTATION, o).apply();
		orientationChosenNow(a);
		applyOrientation(a);
	}

	/**
	 * The library, settings and the other screens of the main process follow the setting; a game
	 * screen (its own process) and a screen whose manifest fixes its orientation keep theirs.
	 */
	private static void applyOrientation(android.app.Activity a) {
		if (!a.getPackageName().equals(MbApplication.processName())) return;
		try {
			android.content.pm.ActivityInfo info = a.getPackageManager().getActivityInfo(a.getComponentName(), 0);
			// FP06 PRE-FIX §05: "behind" in the manifest (the screen opens in the orientation of the screen under it, no
			// turn to the phone's own rotation first) is not a fixed orientation: the setting applies as before
			if (info.screenOrientation != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
					&& info.screenOrientation != android.content.pm.ActivityInfo.SCREEN_ORIENTATION_BEHIND) return;
		} catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException e) {
			return;
		}
		// the one rule of every app screen (UI-36, Orientation): Автоповорот / Горизонтально / Вертикально
		Orientation.applyApp(a);
	}

	/**
	 * The window over the camera cutout. (owner 2026-12-21, Poco in landscape: a strip at the camera) Android 11+: ALWAYS, on
	 * any edge; short edges on Android 9-10 only, which have nothing else (Google Play, 2026-12-25: that mode is no longer
	 * supported on Android 15; the one place that names it).
	 */
	@android.annotation.TargetApi(28)
	public static int cutoutMode() {
		return Build.VERSION.SDK_INT >= 30 ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
				: android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
	}

	public static void underCutout(Window w) {
		if (w == null || Build.VERSION.SDK_INT < 28) return;
		android.view.WindowManager.LayoutParams lp = w.getAttributes();
		int want = cutoutMode();
		if (lp.layoutInDisplayCutoutMode == want) return;
		lp.layoutInDisplayCutoutMode = want;
		w.setAttributes(lp);
	}

	/**
	 * Every screen over the whole display, the camera cutout's edge too (owner, 2026-12-01: a strip
	 * stayed at the top on some screens, not on others). The window reaches under the cutout
	 * (short edges); a screen that keeps its content out of the cutout (BaseActivity, the settings)
	 * shows its own page's background there, not the theme's window colour: once laid out, the
	 * page's background (when it has one) becomes the window's.
	 */
	private static void fullUnderCutout(android.app.Activity a) {
		Window w = a.getWindow();
		underCutout(w);
		View decor = w.getDecorView();
		decor.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
			/** the page background the window's was last taken from (once per page background) */
			private android.graphics.drawable.Drawable source;

			@Override
			public void onGlobalLayout() {
				View content = decor.findViewById(android.R.id.content);
				if (!(content instanceof android.view.ViewGroup) || ((android.view.ViewGroup) content).getChildCount() == 0) return;
				View page = ((android.view.ViewGroup) content).getChildAt(0);
				// (owner 2026-12-21, «Игры на ТВ»: a strip at the camera) not only when the content itself is padded: a window
				// that fits the bars pads a parent of the content, and the theme's colour showed in the cut-out's strip
				android.graphics.drawable.Drawable bg = page.getBackground();
				if (bg == null || bg == source || bg.getConstantState() == null) return;
				source = bg;
				android.graphics.drawable.Drawable copy = bg.getConstantState().newDrawable(a.getResources()).mutate();
				if (copy instanceof android.graphics.drawable.ColorDrawable && w.getDecorView().getBackground() instanceof android.graphics.drawable.ColorDrawable
						&& ((android.graphics.drawable.ColorDrawable) copy).getColor()
						== ((android.graphics.drawable.ColorDrawable) w.getDecorView().getBackground()).getColor()) return;
				w.setBackgroundDrawable(copy);
				// (owner 2026-12-21 17:11, Premium on the Poco: the strip at the camera still showed) two copies of one
				// gradient, the window's over the whole display and the page's over the page only, met at the cut-out's
				// edge in two shades: a screen over (nearly) the whole display keeps the window's alone
				if (!translucent(a) && page.getWidth() >= decor.getWidth() * 0.85f && page.getHeight() >= decor.getHeight() * 0.85f
						&& !(bg instanceof android.graphics.drawable.ColorDrawable)) {
					page.setBackground(null);
					source = null;
				}
			}
		});
	}

	/** the activity's theme draws a see-through window (a dialog-like screen): its page is not the whole display */
	private static boolean translucent(android.app.Activity a) {
		android.content.res.TypedArray t = a.obtainStyledAttributes(new int[]{android.R.attr.windowIsTranslucent, android.R.attr.windowIsFloating});
		try {
			return t.getBoolean(0, false) || t.getBoolean(1, false);
		} finally {
			t.recycle();
		}
	}

	/**
	 * FP06 §3, research only (debug builds, the file files/mb_snap_test present): the screen covered in black when it
	 * goes to the background, so the picture Android keeps of it for the way back (the task snapshot, shown sideways
	 * by Android 12 while it turns the display from the portrait home screen) is black. Measured on the owner's
	 * phone against the plain way; never in a release build.
	 */
	private static void snapCover(android.app.Activity a, boolean on) {
		if (!BuildConfig.DEBUG || foreign(a)) return;
		try {
			android.view.ViewGroup decor = (android.view.ViewGroup) a.getWindow().getDecorView();
			View old = decor.findViewWithTag("mb_snap_cover");
			if (!on) {
				if (old != null) decor.removeView(old);
				return;
			}
			if (a.isFinishing() || old != null || !new java.io.File(a.getFilesDir(), "mb_snap_test").exists()) return;
			View v = new View(a);
			v.setTag("mb_snap_cover");
			v.setBackgroundColor(0xFF000000);
			decor.addView(v, new android.view.ViewGroup.LayoutParams(-1, -1));
			android.util.Log.d("MBTEST", "snap cover on " + a.getClass().getSimpleName());
		} catch (RuntimeException ignored) {
		}
	}

	/**
	 * FP06 §3: with a fixed orientation (Горизонтально / Вертикально) the display turns only when Emuvo comes over the
	 * portrait home screen; Android 12 then already draws the screen in its own orientation (fixed rotation) and, when
	 * the display follows, played one frame of its rotation animation (a picture of the screen turned and scaled:
	 * owner's phone, f9o1, 15 frames/s). Seamless: the display turns under the screen without that picture. Автоматически
	 * keeps Android's own turning animation (a real turn of the phone).
	 */
	private static void seamlessTurn(android.app.Activity a) {
		if (Build.VERSION.SDK_INT < 26) return;
		try {
			if (Orientation.general(a) == Orientation.AUTO) return;
			android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
			lp.rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS;
			a.getWindow().setAttributes(lp);
		} catch (RuntimeException ignored) {
		}
	}

	private static boolean windowHook;

	/**
	 * Owner, 2026-12-09 (photo: the browser's ⋮ menu — Back / Home / Recents for about a second, then gone): a pop-up
	 * menu or a dialog takes the focus as a window of its own, and the bars showed until {@link #hideDialogs} hid
	 * them after the focus had moved. Now every window of this process is caught as Android adds it
	 * (WindowManagerGlobal puts the view in its list before the window is created) and asks for hidden bars before
	 * its first frame: the bars are never shown. Google's ad screen is left alone (§08). Where the list can't be
	 * replaced, the old way (after the focus moved) stays.
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void hookWindows() {
		if (windowHook) return;
		windowHook = true;
		try {
			Class<?> g = Class.forName("android.view.WindowManagerGlobal");
			Object global = g.getMethod("getInstance").invoke(null);
			java.lang.reflect.Field f = g.getDeclaredField("mViews");
			f.setAccessible(true);
			synchronized (global) {
				java.util.ArrayList<View> old = (java.util.ArrayList<View>) f.get(global);
				java.util.ArrayList<View> mine = new java.util.ArrayList<View>(old) {
					@Override
					public boolean add(View v) {
						try {
							barsFromTheStart(v);
						} catch (Throwable ignored) {
						}
						return super.add(v);
					}
				};
				f.set(global, mine);
			}
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "bars: window hook on");
		} catch (Throwable e) {
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "bars: window hook not available: " + e);
		}
	}

	/** A new window (a dialog, a pop-up menu) of one of our screens: no bars from its first frame. */
	@SuppressWarnings("deprecation")
	private static void barsFromTheStart(View v) {
		if (!(v.getLayoutParams() instanceof android.view.WindowManager.LayoutParams)) return;
		int type = ((android.view.WindowManager.LayoutParams) v.getLayoutParams()).type;
		boolean popup = type >= android.view.WindowManager.LayoutParams.FIRST_SUB_WINDOW
				&& type <= android.view.WindowManager.LayoutParams.LAST_SUB_WINDOW;
		if (type != android.view.WindowManager.LayoutParams.TYPE_APPLICATION && !popup) return;
		android.content.Context c = v.getContext();
		while (c instanceof android.content.ContextWrapper && !(c instanceof android.app.Activity))
			c = ((android.content.ContextWrapper) c).getBaseContext();
		if (c instanceof android.app.Activity && foreign((android.app.Activity) c)) return;
		// before Android 11 the flags travel with the view into the window's first layout
		v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
				| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
		// FP09 (owner 2026-12-14 20:28: the game's menu «shakes» for a while after it opens): debug builds log
		// each change of a dialog window's size / place, so the CI measures it (fp16-dialog-motion.sh)
		if (BuildConfig.DEBUG) {
			final long born = android.os.SystemClock.uptimeMillis();
			final int[] at = new int[2];
			v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> {
				x.getLocationOnScreen(at);
				android.util.Log.d("MBTEST", "dialog motion +" + (android.os.SystemClock.uptimeMillis() - born) + "ms "
						+ (r - l) + "x" + (b - t) + " at " + at[0] + "," + at[1] + " was " + (or - ol) + "x" + (ob - ot)
						+ (popup ? " popup" : "") + " insets " + insetsOf(x));
			});
			// a move of the whole window (its size the same) is no layout change: each frame of its first 4 s
			final int[] last = {Integer.MIN_VALUE, 0, 0, 0};
			final int[] now = new int[2];
			v.getViewTreeObserver().addOnPreDrawListener(() -> {
				long age = android.os.SystemClock.uptimeMillis() - born;
				if (age > 4000) return true;
				v.getLocationOnScreen(now);
				int w = v.getWidth(), h = v.getHeight();
				if (now[0] != last[0] || now[1] != last[1] || w != last[2] || h != last[3]) {
					android.util.Log.d("MBTEST", "dialog frame +" + age + "ms " + w + "x" + h + " at " + now[0] + "," + now[1]
							+ " insets " + insetsOf(v));
					last[0] = now[0]; last[1] = now[1]; last[2] = w; last[3] = h;
				}
				return true;
			});
		}
		// Android 11+: the window's own controller exists once the view is attached, before the first frame
		v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View a) {
				hideView(a);
			}

			@Override
			public void onViewDetachedFromWindow(View a) {
			}
		});
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "bars: hidden from the start of a " + (popup ? "pop-up" : "dialog") + " window");
	}

	/** Debug: what the window was told about the bars, the cut-out and the keyboard (fp16-dialog-motion). */
	private static String insetsOf(View v) {
		try {
			android.view.WindowInsets wi = v.getRootWindowInsets();
			if (wi == null) return "none";
			StringBuilder b = new StringBuilder("sys=" + wi.getSystemWindowInsetLeft() + "," + wi.getSystemWindowInsetTop() + ","
					+ wi.getSystemWindowInsetRight() + "," + wi.getSystemWindowInsetBottom() + " stable=" + wi.getStableInsetTop()
					+ "," + wi.getStableInsetBottom());
			if (Build.VERSION.SDK_INT >= 30) {
				android.graphics.Insets s = wi.getInsets(android.view.WindowInsets.Type.systemBars());
				android.graphics.Insets g = wi.getInsets(android.view.WindowInsets.Type.systemGestures());
				android.graphics.Insets c = wi.getInsets(android.view.WindowInsets.Type.displayCutout());
				b.append(" bars=").append(s).append(" gest=").append(g).append(" cut=").append(c)
						.append(" fit=").append(((android.view.WindowManager.LayoutParams) v.getLayoutParams()).getFitInsetsTypes());
			}
			return b.toString();
		} catch (RuntimeException e) {
			return "err " + e;
		}
	}

	/**
	 * (owner 2026-12-21, photo of «Игровые системы»: the cards were cut by a hard line under the title, «тень
	 * орнатшы … басқа жерлерге де») every list and page that scrolls fades its content out at the edge it can still
	 * scroll to, instead of cutting it with a line: up/down lists at the top and bottom, sideways rows (chips) at their
	 * ends. The library's horizontal covers row keeps its own look. Emuvo's main process only (not a game's screen).
	 */
	private static void softEdges(android.app.Activity a) {
		if (!a.getPackageName().equals(MbApplication.processName())) return;
		View decor = a.getWindow().getDecorView();
		final int len = Math.round(28 * a.getResources().getDisplayMetrics().density);
		final boolean[] first = {true};
		final Runnable work = () -> soften(decor, len);
		decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
			if (first[0]) {
				first[0] = false;
				work.run();
				return;
			}
			// (2026-12-25) once the screen has come to rest, not in the middle of a movement: it goes through every view
			decor.removeCallbacks(work);
			decor.postDelayed(work, 350);
		});
	}

	private static void soften(View v, int len) {
		if (v.getTag(R.id.mb_soft_edges) == null) {
			boolean list = isA(v, "androidx.recyclerview.widget.RecyclerView") || isA(v, "androidx.core.widget.NestedScrollView");
			boolean vertical = v instanceof android.widget.ScrollView || v instanceof android.widget.AbsListView
					|| list && (v.canScrollVertically(1) || v.canScrollVertically(-1));
			boolean sideways = v instanceof android.widget.HorizontalScrollView;
			// (owner 2026-12-21 17:12, the library's tabs «Избр|анное» … «Driv|e»: a band through the words at the camera
			// and the other edge) a list that draws its content out into its padding (clipToPadding off: the row runs
			// under the camera on purpose) keeps no fading edge: the fade lies at the padding's line, over the words
			if (v instanceof android.view.ViewGroup && !((android.view.ViewGroup) v).getClipToPadding()
					&& (sideways ? v.getPaddingLeft() + v.getPaddingRight() : v.getPaddingTop() + v.getPaddingBottom()) > 0) {
				vertical = false;
				sideways = false;
			}
			if (vertical || sideways) {
				v.setTag(R.id.mb_soft_edges, Boolean.TRUE);
				if (vertical) {
					v.setVerticalFadingEdgeEnabled(true);
					// (owner 2026-12-21 18:50 «жоғары сырғытсаң … қайтадан жоғарыға көтеріп ұшып кетеді») no rubber-band
					// stretch at the ends: a list that has (almost) nothing more to show stays where the finger left it
					v.setOverScrollMode(View.OVER_SCROLL_NEVER);
				}
				else v.setHorizontalFadingEdgeEnabled(true);
				v.setFadingEdgeLength(len);
			}
		}
		if (v instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) soften(g.getChildAt(i), len);
		}
	}

	/** {@code v} is of the class {@code name} or of one made from it (by name: this module does not link them) */
	/** the answers by class: asked for every view of the screen */
	private static final java.util.HashMap<String, Boolean> IS_A = new java.util.HashMap<>();

	private static boolean isA(View v, String name) {
		String key = v.getClass().getName() + '>' + name;
		synchronized (IS_A) {
			Boolean b = IS_A.get(key);
			if (b == null) IS_A.put(key, b = isAnew(v, name));
			return b;
		}
	}

	private static boolean isAnew(View v, String name) {
		for (Class<?> c = v.getClass(); c != null && c != View.class; c = c.getSuperclass())
			if (c.getName().equals(name)) return true;
		return false;
	}

	public static void hideOnEveryScreen(android.app.Application app) {
		hookWindows();
		app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
			@Override
			public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
				// FP06 PRE-FIX §08: Google's ad screen is left entirely to Google's SDK. Measured on the owner's phone (f6p1):
				// with Emuvo's changes (under the cut-out, insets consumed, bars hidden) its window was the whole
				// 2400 px but the SDK laid the ad out for the app area (2179 px) from the left edge: the ad off-centre
				// and its ✕ at the far edge. The SDK sizes and places the ad (and its ✕) for the window it gets.
				if (foreign(a)) adWindowTrial(a);
				if (foreign(a) || a.isFinishing()) return; // (FP06 §3: the launcher entry that only passed the start on)
				View decor = a.getWindow().getDecorView();
				fullUnderCutout(a);
				seamlessTurn(a);
				softEdges(a);
				// FP06 PRE-FIX §01: the bars hidden before the screen's first frame (they were hidden only once
				// the screen was shown and had the focus: on the owner's phone they showed for a moment)
				hide(a.getWindow(), false);
				decor.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
					if (has) hide(a.getWindow(), false);
					else decor.post(() -> hideDialogs(decor));
				});
				applyOrientation(a);
				watchKeyboard(decor);
				// FP06 §2: «Вибрация» off — no touch feedback from any view of this screen (views added later too)
				// (2026-12-25) not with every frame of a movement that lays the screen out: at once, then again when it is over
				final long[] quietAt = {0};
				final Runnable quiet = () -> {
					quietAt[0] = android.os.SystemClock.uptimeMillis();
					Haptics.quietTree(decor);
				};
				decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
					decor.removeCallbacks(quiet);
					if (android.os.SystemClock.uptimeMillis() - quietAt[0] > 300) quiet.run();
					else decor.postDelayed(quiet, 300);
				});
				// every screen (a game, its settings, Управление…) opens with a soft fade and settle
				// (owner, 2026-11-29: animations everywhere); not when rebuilt (a turn of the phone)
				if (b == null && Motion.on(a)) a.overridePendingTransition(R.anim.mb_screen_in, R.anim.mb_screen_stay);
			}

			@Override
			public void onActivityStarted(android.app.Activity a) {
			}

			@Override
			public void onActivityResumed(android.app.Activity a) {
				if (foreign(a)) {
					adBars(a);
					adTimer(a, true);
					return;
				}
				View decor = a.getWindow().getDecorView();
				decor.post(() -> hide(a.getWindow(), false));
				Haptics.refresh(a);
				Haptics.quietTree(decor);
				snapCover(a, false);
				// UI-88.4: back on a screen after the colour changed: no old colour
				AppBackground.refresh(a);
				// back from a game (its own orientation) or from Settings (a new choice): the general one
				applyOrientation(a);
			}

			@Override
			public void onActivityPaused(android.app.Activity a) {
				if (foreign(a)) adTimer(a, false);
				snapCover(a, true);
				// and closes with a fade (back to the library from a game, for one) and the back sound
				if (!foreign(a) && a.isFinishing()) UiSound.play(a, UiSound.BACK);
				if (!foreign(a) && a.isFinishing() && Motion.on(a)) {
					a.overridePendingTransition(R.anim.mb_screen_stay, R.anim.mb_screen_out);
				}
			}

			@Override
			public void onActivityStopped(android.app.Activity a) {
			}

			@Override
			public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {
			}

			@Override
			public void onActivityDestroyed(android.app.Activity a) {
			}
		});
	}
}
