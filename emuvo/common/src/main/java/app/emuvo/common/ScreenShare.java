/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;

/**
 * «Второй телефон с экраном» on a game screen other than libretro's (N64, GameCube / Wii, PS2,
 * Dreamcast): the pause menu's corner button asks Android for the screen capture, starts the
 * engine's {@link StreamHost} subclass and shows the PIN; the viewer's buttons go to the engine's
 * pad 2 through {@link StreamHost.Input}. The game screen passes its own activity result here.
 */
public final class ScreenShare {
	private static final String TAG = "MBTEST";
	public static final int REQUEST = 0x6D73;

	private ScreenShare() {
	}

	public static boolean on() {
		return StreamHost.instance != null;
	}

	/**
	 * The corner button: off → Android asks whether the screen may be shown; on → the PIN and Stop.
	 * {@code input}: the engine's pad 2.
	 */
	public static void toggle(Activity a, Class<? extends StreamHost> service, Platform platform, String title,
							  String wiiMode, StreamHost.Input input) {
		if (on()) {
			showPin(a);
			return;
		}
		StreamHost.platformId = platform.id;
		StreamHost.padPort = 0;
		StreamHost.padKey = "-";
		StreamHost.title = title == null ? "" : title;
		StreamHost.wiiMode = wiiMode;
		StreamHost.input = input;
		// (owner, 2026-12-12: like Mega Drive on every engine) Android 8+: the game's own picture, copied from its
		// surface (no screen capture, no capture question, only the game and none of this phone's buttons or
		// menus); its sound comes from the engine itself (the StreamHost subclass sets it). Android 7: the screen.
		View picture = pictureIn(a.getWindow().getDecorView());
		if (android.os.Build.VERSION.SDK_INT >= 26 && picture instanceof android.view.SurfaceView) {
			StreamHost.source = (android.view.SurfaceView) picture;
			StreamHost.sourceRect = null; // the whole surface: the engine's picture
			StreamHost.listener = (connected, name) -> MbNotice.show(a, a.getString(connected
					? R.string.mb_stream_viewer_on : R.string.mb_stream_viewer_off, name == null ? "" : name));
			watchCrop(a, picture);
			a.startService(new Intent(a, service));
			Log.d(TAG, "stream: started " + StreamHost.platformId + " (game picture)");
			if (BuildConfig.DEBUG) watchTestExit(a);
			new Handler(Looper.getMainLooper()).postDelayed(() -> {
				if (on() && !a.isFinishing()) showPin(a);
			}, 700);
			return;
		}
		if (android.os.Build.VERSION.SDK_INT >= 29) { // a capture would need the service type mediaProjection (StreamHost.foreground)
			Log.w(TAG, "stream: no game picture to send");
			MbNotice.show(a, R.string.mb_phone_failed);
			return;
		}
		StreamHost.source = null;
		pending = service;
		MediaProjectionManager m = (MediaProjectionManager) a.getSystemService(Activity.MEDIA_PROJECTION_SERVICE);
		try {
			a.startActivityForResult(m.createScreenCaptureIntent(), REQUEST);
		} catch (RuntimeException e) {
			Log.d(TAG, "stream: no capture screen " + e);
		}
	}

	private static Class<? extends StreamHost> pending;

	/** The game screen's onActivityResult; true when it was this request. {@code picture}: the game's view. */
	public static boolean onResult(Activity a, int requestCode, int resultCode, Intent data, View picture) {
		if (requestCode != REQUEST) return false;
		Class<? extends StreamHost> service = pending;
		pending = null;
		if (resultCode != Activity.RESULT_OK || data == null || service == null) {
			Log.d(TAG, "stream: capture refused");
			return true;
		}
		StreamHost.listener = (connected, name) -> MbNotice.show(a, a.getString(connected
				? R.string.mb_stream_viewer_on : R.string.mb_stream_viewer_off, name == null ? "" : name));
		watchCrop(a, picture);
		Intent i = new Intent(a, service).putExtra(StreamHost.EXTRA_CODE, resultCode).putExtra(StreamHost.EXTRA_DATA, data);
		if (android.os.Build.VERSION.SDK_INT >= 26) a.startForegroundService(i);
		else a.startService(i);
		Log.d(TAG, "stream: started " + StreamHost.platformId);
		// the PIN once the service is up (it makes the PIN)
		new Handler(Looper.getMainLooper()).postDelayed(() -> {
			if (on() && !a.isFinishing()) showPin(a);
		}, 700);
		return true;
	}

	/** The pause menu's «Игроки» line «Второй телефон» (second phone with the screen). */
	public static void addCorner(PauseMenu m, Activity a, Class<? extends StreamHost> service, Platform platform,
								 String title, String wiiMode, StreamHost.Input input) {
		m.player("\uD83D\uDCF1", a.getString(on() ? R.string.mb_stream_menu_on : R.string.mb_stream_corner),
				a.getString(R.string.mb_stream_corner_note), () -> toggle(a, service, platform, title, wiiMode, input));
	}

	/** A new game screen of the same game (rotation): it gets the viewer notices and the picture's place. */
	public static void reattach(Activity a, View picture) {
		if (!on()) return;
		// the game's own picture: the new screen's surface from now on (a turn of the screen makes a new one)
		if (StreamHost.source != null && picture instanceof android.view.SurfaceView) {
			StreamHost.source = (android.view.SurfaceView) picture;
		}
		StreamHost.listener = (connected, name) -> MbNotice.show(a, a.getString(connected
				? R.string.mb_stream_viewer_on : R.string.mb_stream_viewer_off, name == null ? "" : name));
		watchCrop(a, picture);
	}

	/** The Wii controller changed on the game phone: the viewer's buttons follow. */
	public static void setWiiMode(String mode) {
		StreamHost.wiiMode = mode;
		StreamHost.sendInfo("wii " + mode);
	}

	/**
	 * UI-79: the second phone window's content: how to join (grey), the PIN in its own card (large
	 * white digits, evenly spaced, in the middle); scrolls on a low screen.
	 */
	public static View pinView(android.content.Context a, String pin) {
		float dp = a.getResources().getDisplayMetrics().density;
		android.widget.LinearLayout box = new android.widget.LinearLayout(a);
		box.setOrientation(android.widget.LinearLayout.VERTICAL);
		int side = Math.round(24 * dp);
		box.setPadding(side, Math.round(4 * dp), side, Math.round(8 * dp));
		android.widget.TextView note = new android.widget.TextView(a);
		// the text as before, its PIN (the end of the line) shown in the card under it
		note.setText(a.getString(R.string.mb_stream_how, "").trim());
		note.setTextColor(a.getColor(R.color.mb_g_text2));
		note.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14.5f);
		note.setLineSpacing(0, 1.2f);
		box.addView(note);
		android.widget.LinearLayout card = new android.widget.LinearLayout(a);
		card.setOrientation(android.widget.LinearLayout.VERTICAL);
		card.setGravity(android.view.Gravity.CENTER);
		android.graphics.drawable.GradientDrawable cbg = new android.graphics.drawable.GradientDrawable();
		cbg.setColor(0x33000000);
		cbg.setCornerRadius(14 * dp);
		cbg.setStroke(Math.max(1, Math.round(dp)), 0x24FFFFFF);
		card.setBackground(cbg);
		card.setPadding(side, Math.round(12 * dp), side, Math.round(14 * dp));
		android.widget.TextView label = new android.widget.TextView(a);
		label.setText(R.string.mb_stream_pin);
		label.setTextColor(a.getColor(R.color.mb_g_text2));
		label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
		label.setGravity(android.view.Gravity.CENTER);
		card.addView(label);
		android.widget.TextView digits = new android.widget.TextView(a);
		digits.setText(pin);
		digits.setTag("mb_stream_pin_value");
		digits.setTextColor(a.getColor(R.color.mb_g_text));
		digits.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 36);
		digits.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD));
		digits.setLetterSpacing(0.35f);
		digits.setGravity(android.view.Gravity.CENTER);
		digits.setSingleLine(true);
		android.widget.LinearLayout.LayoutParams dlp = new android.widget.LinearLayout.LayoutParams(
				android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
		dlp.topMargin = Math.round(4 * dp);
		card.addView(digits, dlp);
		android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(
				android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
		clp.topMargin = Math.round(16 * dp);
		box.addView(card, clp);
		// a low screen: the window's content scrolls (nothing cut)
		android.widget.ScrollView scroll = new android.widget.ScrollView(a);
		scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
		scroll.setVerticalScrollBarEnabled(false);
		scroll.addView(box);
		return scroll;
	}

	public static void showPin(Activity a) {
		String pin = StreamHost.pin();
		if (pin == null) return;
		// (owner, 2026-12-13 19:39) the one stream window of every engine: the PIN and who watches on the left (each
		// with the player it plays), how to join on the right
		StreamWindow.show(a, StreamHost.title, pin, a.getString(R.string.mb_sw_note_play), () -> {
			java.util.List<String[]> l = new java.util.ArrayList<>();
			for (String k : StreamHost.viewerKeys()) {
				String n = StreamHost.viewerName(k);
				int port = PlayerPorts.portOf(k);
				l.add(new String[]{n == null || n.isEmpty() ? "?" : n,
						port >= 0 ? a.getString(R.string.mb_sw_plays, port + 1) : a.getString(R.string.mb_sw_watch), port >= 0 ? "1" : "0"});
			}
			return l;
		}, () -> stop(a));
		// S-02: the PIN reaches the log in debug builds only (release logcat / bug reports must not carry it)
		if (BuildConfig.DEBUG) Log.d(TAG, "stream: pin " + pin);
	}

	private static android.content.BroadcastReceiver testExit;

	/** debug builds: tools/ci/stream-phone.sh leaves the game with app.emuvo.test.EXIT (as the libretro screen has) */
	private static void watchTestExit(Activity a) {
		if (testExit != null) return;
		testExit = new android.content.BroadcastReceiver() {
			@Override
			public void onReceive(android.content.Context c, Intent i) {
				Log.d(TAG, "stream: test exit");
				a.finish();
			}
		};
		android.content.IntentFilter f = new android.content.IntentFilter("app.emuvo.test.EXIT");
		try {
			// (exported test hook, debug builds only; android.* only - also in :n64, CDC-9)
			PlatformUi.registerExported(a.getApplicationContext(), testExit, f);
		} catch (RuntimeException e) {
			testExit = null;
		}
	}

	/** The game screen goes away (or Stop): the stream ends, pad 2 lets go. */
	public static void stop(Activity a) {
		if (testExit != null) {
			try {
				a.getApplicationContext().unregisterReceiver(testExit);
			} catch (RuntimeException ignored) {
			}
			testExit = null;
		}
		StreamHost.Input in = StreamHost.input;
		if (on()) StreamHost.stop(a);
		StreamHost.listener = null;
		StreamHost.input = null;
		if (in != null) in.onGone();
	}

	/** The game's picture view under {@code root} (the first SurfaceView), or {@code root}. */
	public static View pictureIn(View root) {
		if (root instanceof android.view.SurfaceView) return root;
		if (root instanceof android.view.ViewGroup) {
			android.view.ViewGroup g = (android.view.ViewGroup) root;
			for (int i = 0; i < g.getChildCount(); i++) {
				View v = pictureIn(g.getChildAt(i));
				if (v instanceof android.view.SurfaceView) return v;
			}
		}
		return root;
	}

	/** The game's view on the screen, sent to the viewer (it shows only that). */
	private static void watchCrop(Activity a, View v) {
		if (v == null) return;
		Runnable update = () -> {
			if (v.getWidth() == 0) return;
			android.util.DisplayMetrics m = new android.util.DisplayMetrics();
			a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
			int[] at = new int[2];
			v.getLocationOnScreen(at);
			float l = (float) at[0] / m.widthPixels, t = (float) at[1] / m.heightPixels;
			float r = (float) (at[0] + v.getWidth()) / m.widthPixels, b = (float) (at[1] + v.getHeight()) / m.heightPixels;
			StreamHost.setCrop(Math.max(0, l), Math.max(0, t), Math.min(1, r), Math.min(1, b));
		};
		update.run();
		if (v.getTag(R.id.mb_stream_crop_watched) == null) {
			v.setTag(R.id.mb_stream_crop_watched, Boolean.TRUE);
			v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> update.run());
		}
	}
}
