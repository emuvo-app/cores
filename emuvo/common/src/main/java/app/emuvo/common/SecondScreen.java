/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.widget.TextView;
import android.view.Gravity;
import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

/**
 * (owner 2026-12-17 «Енгіз», prototype EMUVO_SECOND_SCREEN.html) A television on HDMI or Miracast is a second screen
 * («presentation display») to Android: the game is shown there by itself, in the TV's own size (16:9, no black bars of
 * a mirrored 20:9 phone screen), and the phone's screen keeps the on-screen gamepad. Settings → «Второй экран»:
 * full screen on the TV (default), mirror the phone (as before), or ask when it is connected.
 */
@SuppressWarnings("deprecation") // PreferenceManager: the app's own default preferences, also read by the game screens
public final class SecondScreen {
	public static final String PREF = "mb_second_screen";
	public static final String FULL = "full", MIRROR = "mirror", ASK = "ask";

	private SecondScreen() {
	}

	public static String mode(Context c) {
		String m = prefs(c).getString(PREF, FULL);
		return MIRROR.equals(m) || ASK.equals(m) ? m : FULL;
	}

	public static void setMode(Context c, String m) {
		prefs(c).edit().putString(PREF, m).apply();
	}

	private static SharedPreferences prefs(Context c) {
		return PreferenceManager.getDefaultSharedPreferences(c.getApplicationContext());
	}

	/** The TV connected now (HDMI, Miracast, a wireless display), or null. Never on a television itself. */
	@Nullable
	public static Display find(Context c) {
		if (TvMode.is(c)) return null;
		DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
		if (dm == null) return null;
		Display[] ds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
		return ds.length > 0 ? ds[0] : null;
	}

	/** «📺 HDMI · 1920×1080» */
	public static String describe(Display d) {
		android.graphics.Point p = new android.graphics.Point();
		d.getRealSize(p);
		String name = d.getName() != null ? d.getName() : "TV";
		return "📺 " + name + " · " + Math.max(p.x, p.y) + "×" + Math.min(p.x, p.y);
	}

	/** The game's picture on the TV: a black full-screen window there holding the given view. */
	public static final class Screen extends Presentation {
		private final FrameLayout box;

		public Screen(Context outer, Display display) {
			super(outer, display);
			box = new FrameLayout(getContext());
			box.setBackgroundColor(0xFF000000);
		}

		@Override
		protected void onCreate(Bundle b) {
			super.onCreate(b);
			setContentView(box);
			if (getWindow() != null) {
				getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
				View decor = getWindow().getDecorView();
				decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
						| View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
			}
		}

		public void put(View v) {
			if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
			box.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		}
	}

	/**
	 * (owner 2026-12-19 21:32 «Бәріне қос») the same for the engines with their own game screen (PSP, N64, Dreamcast,
	 * PS2, GameCube / Wii, Java): their picture view moves to the TV when the game starts («Игра на весь экран
	 * телевизора»), the phone keeps the pad, the menu buttons and a short «Игра на телевизоре» label. When the TV goes
	 * (Miracast ended, cable out) the picture comes back to the phone in its old place; the engine sees its surface
	 * made again, as after a turn of the screen.
	 */
	public static final class Host {
		private final Activity a;
		private final View view;
		private final ViewGroup home;
		private final int index;
		private final ViewGroup.LayoutParams params;
		@Nullable private Screen screen;
		@Nullable private View label;
		@Nullable private DisplayManager.DisplayListener listener;

		private Host(Activity a, View view) {
			this.a = a;
			this.view = view;
			this.home = (ViewGroup) view.getParent();
			this.index = home.indexOfChild(view);
			this.params = view.getLayoutParams();
		}

		/** finds the picture view (null while the engine has not made it yet) */
		public interface Finder {
			@Nullable
			View find();
		}

		/** given the host once the picture is on the TV */
		public interface Got {
			void got(Host h);
		}

		/**
		 * As {@link #attach}, for an engine whose picture view comes a little later (a fragment, a view made after the
		 * screen opened): looked for again every 100 ms, up to 3 s. Nothing at all without a TV or with «Как на телефоне».
		 */
		public static void attachSoon(Activity a, Finder finder, String who, Got got) {
			if (find(a) == null || !FULL.equals(mode(a))) return;
			final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
			final int[] tries = {0};
			h.post(new Runnable() {
				@Override
				public void run() {
					if (a.isFinishing() || a.isDestroyed()) return;
					View v = finder.find();
					if (v != null && v.getParent() instanceof ViewGroup) {
						Host host = attach(a, v, who);
						if (host != null) got.got(host);
						return;
					}
					if (++tries[0] < 30) h.postDelayed(this, 100);
				}
			});
		}

		/** Moves {@code view} to the TV if one is connected and «Игра на весь экран телевизора» is chosen; else null. */
		@Nullable
		public static Host attach(Activity a, @Nullable View view, String who) {
			if (view == null || !(view.getParent() instanceof ViewGroup)) return null;
			Display d = find(a);
			if (d == null || !FULL.equals(mode(a))) return null;
			Host h = new Host(a, view);
			if (!h.toTv(d)) return null;
			android.util.Log.i("MBTEST", "second screen: " + who + " on " + describe(d));
			return h;
		}

		private boolean toTv(Display d) {
			Screen s = new Screen(a, d);
			home.removeView(view);
			s.put(view);
			try {
				s.show();
			} catch (RuntimeException e) { // the display went meanwhile, or the window is refused: the phone keeps it
				android.util.Log.w("MBTEST", "second screen: " + e);
				back();
				return false;
			}
			screen = s;
			// (owner 2026-12-19 23:01) the phone, now the game's gamepad, stays landscape while the picture is on the TV
			// (every engine, also those that choose their orientation themselves)
			Orientation.hold(a, android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
			// (owner 2026-12-19 23:37) on the phone's own TV stream (Wi-Fi): the game's sound to the TV, the phone muted
			AudioRelay.start(a, d);
			TextView t = new TextView(a);
			t.setText(a.getString(R.string.mb_ss_on_tv) + "\n" + describe(d));
			t.setTextColor(0xFFCFD8FF);
			t.setTextSize(14);
			t.setGravity(Gravity.CENTER);
			Glyphs.iconize(t);
			FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
			if (home instanceof FrameLayout) home.addView(t, Math.min(index, home.getChildCount()), lp);
			else home.addView(t, Math.min(index, home.getChildCount()));
			label = t;
			DisplayManager dm = (DisplayManager) a.getSystemService(Context.DISPLAY_SERVICE);
			if (dm != null) {
				final int id = d.getDisplayId();
				listener = new DisplayManager.DisplayListener() {
					@Override
					public void onDisplayAdded(int displayId) {
					}

					@Override
					public void onDisplayRemoved(int displayId) {
						if (displayId != id) return;
						android.util.Log.i("MBTEST", "second screen removed: the picture comes back to the phone");
						release();
					}

					@Override
					public void onDisplayChanged(int displayId) {
					}
				};
				dm.registerDisplayListener(listener, null);
			}
			return true;
		}

		private void back() {
			if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
			if (view.getParent() == null) home.addView(view, Math.min(index, home.getChildCount()), params);
		}

		/** The picture back on the phone and the TV window closed (the TV went, or the game screen closes). */
		public void release() {
			if (listener != null) {
				DisplayManager dm = (DisplayManager) a.getSystemService(Context.DISPLAY_SERVICE);
				if (dm != null) dm.unregisterDisplayListener(listener);
				listener = null;
			}
			if (screen != null) AudioRelay.stop(a);
			if (label != null && label.getParent() instanceof ViewGroup) ((ViewGroup) label.getParent()).removeView(label);
			label = null;
			Screen s = screen;
			screen = null;
			if (s != null) {
				try {
					s.dismiss();
				} catch (RuntimeException ignored) {
				}
			}
			if (!a.isFinishing() && !a.isDestroyed()) {
				back();
				if (Orientation.held(a)) {
					Orientation.release(a);
					Orientation.apply(a, Orientation.general(a));
				}
			}
		}
	}
}
