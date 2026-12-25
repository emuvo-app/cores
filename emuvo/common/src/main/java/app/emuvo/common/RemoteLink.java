/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * «Пульт ТВ» (owner 2026-12-16, prototype EMUVO_PHONE_REMOTE, «Енгіз»), the game screens' side. On a TV a paired phone
 * («Пульт ТВ» in Emuvo on the phone) is connected to the TV's library (TvRemoteServer, main process). Every game screen
 * runs in its own process: when it opens and such a phone is connected, it starts its phone gamepad server at once (no
 * QR window; the paired phone is let in without the invitation) and tells the library its console, title, port and key;
 * the library passes that to the phone, which opens this console's gamepad by itself. When the screen closes for good
 * the library hears that too («game over»: the phone goes back to the games). A phone that connects while a game runs
 * wakes the game screen ({@link #ACTION_WAKE}). android.* only (every process).
 */
public final class RemoteLink {
	private static final String TAG = "MBTEST";
	/** game process → library: extras state ("game" | "end"), platform, title, port, key */
	public static final String ACTION_GAME = "app.emuvo.remote.GAME";
	/** library → game processes: a paired phone connected now, start the phone gamepad if not yet */
	public static final String ACTION_WAKE = "app.emuvo.remote.WAKE";
	/** library → the game screen in front: a key of the phone's «Пульт» / Java keypad (extras code, action) or text */
	public static final String ACTION_KEY = "app.emuvo.remote.KEY";
	/** the connected paired phones' ids, one per line (written by the library, read by the game screens) */
	private static final String FILE = "mb_remote_phones";

	/** The starter of one game screen: starts its phone gamepad server, returns "port key" or null. */
	public interface Starter {
		String start(List<String> trusted);
	}

	private RemoteLink() {
	}

	// ------------------------------------------------------------------ the library's side

	/** The library: the paired phones connected now (empty: none). */
	public static void setPhones(Context c, List<String> ids) {
		File f = new File(c.getFilesDir(), FILE);
		try {
			if (ids == null || ids.isEmpty()) {
				//noinspection ResultOfMethodCallIgnored
				f.delete();
				return;
			}
			try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
				o.write(android.text.TextUtils.join("\n", ids).getBytes(StandardCharsets.UTF_8));
			}
		} catch (java.io.IOException e) {
			Log.w(TAG, "remote phones", e);
		}
		if (ids != null && !ids.isEmpty()) {
			c.sendBroadcast(new Intent(ACTION_WAKE).setPackage(c.getPackageName()));
		}
	}

	/** The connected paired phones (any process). */
	public static List<String> phones(Context c) {
		List<String> out = new ArrayList<>();
		File f = new File(c.getFilesDir(), FILE);
		if (!f.isFile()) return out;
		try {
			java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
			try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
				byte[] buf = new byte[1024];
				int n;
				while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
			}
			for (String s : new String(bo.toByteArray(), StandardCharsets.UTF_8).split("\n")) if (!s.trim().isEmpty()) out.add(s.trim());
		} catch (Throwable e) {
			Log.w(TAG, "remote phones read", e);
		}
		return out;
	}

	// ------------------------------------------------------------------ a game screen's side

	/**
	 * A game screen opened (call once its gamepad exists). On a TV with a paired phone connected now (or later):
	 * the phone gamepad server starts and the library hears the console; when the screen closes for good, «end».
	 */
	public static void attach(Activity a, Platform p, String title, Starter starter) {
		if (!TvMode.is(a) && !(BuildConfig.DEBUG && "1".equals(sysProp("debug.emuvo.remotehost")))) return;
		final Context app = a.getApplicationContext();
		final String[] started = {null};
		Runnable tryStart = () -> {
			if (started[0] != null) {
				tell(app, "game", p, title, started[0]);
				return;
			}
			List<String> ids = phones(app);
			if (ids.isEmpty()) return;
			String pk = null;
			try {
				pk = starter != null ? starter.start(ids) : "0 -";
			} catch (RuntimeException e) {
				Log.w(TAG, "remote pad start", e);
			}
			if (pk == null) {
				Log.d(TAG, "remote: phone pad did not start (" + (p != null ? p.id : "?") + ")");
				return;
			}
			started[0] = pk;
			Log.d(TAG, "remote: game " + (p != null ? p.id : "?") + " pad " + pk + " for " + ids);
			tell(app, "game", p, title, pk);
		};
		BroadcastReceiver wake = new BroadcastReceiver() {
			@Override
			public void onReceive(Context c, Intent i) {
				a.runOnUiThread(tryStart);
			}
		};
		IntentFilter f = new IntentFilter(ACTION_WAKE);
		// SEC-003: before Android 13 too only Emuvo's own broadcasts (its signature permission): any app could send these
		PlatformUi.registerOwn(app, wake, f);
		// the phone's keys (Назад → the pause menu, the Java keypad, text) as this screen's own key presses, while it is
		// in front (Android lets no app press keys in another process: the library hands them over here)
		final boolean[] front = {false};
		BroadcastReceiver keys = new BroadcastReceiver() {
			@Override
			public void onReceive(Context c, Intent i) {
				if (!front[0]) return;
				String text = i.getStringExtra("text");
				int code = i.getIntExtra("code", 0), action = i.getIntExtra("action", -1);
				a.runOnUiThread(() -> {
					if (text != null) {
						typeInto(a, text);
						return;
					}
					if (code <= 0 || action < 0) return;
					long t = android.os.SystemClock.uptimeMillis();
					a.dispatchKeyEvent(new android.view.KeyEvent(t, t, action, code, 0));
					Log.d(TAG, "remote key " + android.view.KeyEvent.keyCodeToString(code) + (action == 0 ? " down" : " up") + " to " + a.getClass().getSimpleName());
				});
			}
		};
		IntentFilter kf = new IntentFilter(ACTION_KEY);
		PlatformUi.registerOwn(app, keys, kf); // SEC-003
		a.runOnUiThread(tryStart);
		a.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityCreated(Activity x, Bundle b) { }
			@Override public void onActivityStarted(Activity x) { }
			@Override
			public void onActivityResumed(Activity x) {
				if (x == a) front[0] = true;
				// back from the pause menu's other screens, or from the library: the phone shows this game again
				if (x == a && started[0] != null) tell(app, "game", p, title, started[0]);
			}
			@Override public void onActivityPaused(Activity x) { if (x == a) front[0] = false; }
			@Override public void onActivityStopped(Activity x) { }
			@Override public void onActivitySaveInstanceState(Activity x, Bundle b) { }

			@Override
			public void onActivityDestroyed(Activity x) {
				if (x != a || !x.isFinishing()) return;
				try {
					app.unregisterReceiver(wake);
					app.unregisterReceiver(keys);
				} catch (RuntimeException ignored) {
				}
				a.getApplication().unregisterActivityLifecycleCallbacks(this);
				tell(app, "end", p, title, null);
			}
		});
	}

	/** Text from the phone into the focused field of {@code a}: a text field gets it at once, anything else as keys. */
	public static void typeInto(Activity a, String text) {
		android.view.View v = a.getCurrentFocus();
		if (v instanceof android.widget.EditText) {
			android.widget.EditText e = (android.widget.EditText) v;
			int s0 = Math.max(0, e.getSelectionStart()), s1 = Math.max(0, e.getSelectionEnd());
			e.getText().replace(Math.min(s0, s1), Math.max(s0, s1), text);
			Log.d(TAG, "remote text into a field: " + text.length() + " chars");
			return;
		}
		android.view.KeyEvent[] evs = android.view.KeyCharacterMap.load(android.view.KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
		if (evs != null) {
			for (android.view.KeyEvent ev : evs) a.dispatchKeyEvent(ev);
		} else {
			// letters the keyboard map has no keys for (Cyrillic): one event with the characters
			a.dispatchKeyEvent(new android.view.KeyEvent(android.os.SystemClock.uptimeMillis(), text, android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
		}
		Log.d(TAG, "remote text as keys: " + text.length() + " chars");
	}

	private static void tell(Context c, String state, Platform p, String title, String portKey) {
		Intent i = new Intent(ACTION_GAME).setPackage(c.getPackageName())
				.putExtra("state", state)
				.putExtra("platform", p != null ? p.id : "")
				.putExtra("title", title != null ? title : "");
		if (portKey != null) {
			String[] pk = portKey.split(" ");
			try {
				i.putExtra("port", Integer.parseInt(pk[0]));
			} catch (NumberFormatException ignored) {
			}
			if (pk.length > 1) i.putExtra("key", pk[1]);
		}
		c.sendBroadcast(i);
	}

	static String sysProp(String k) {
		try {
			return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k);
		} catch (Throwable t) {
			return null;
		}
	}
}
