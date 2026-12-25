/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * «Телефон как геймпад» on the engines with their own game screens (Dolphin, N64, Flycast, ARMSX2, Play!, Arcade;
 * owner, 2026-12-13: «Қоссай»): the libretro games' phone gamepad — another phone opens a page in its browser by the
 * QR code, no app — each phone the next free player (PlayerPorts), its buttons to the engine as a watching phone's
 * («phone:ID» through the engine's StreamHost.Input). The server stops when the game screen is closed for good.
 * android.* only (the engines' processes).
 */
public final class PhonePads {
	private static final String TAG = "MBTEST";
	/** a phone's key in PlayerPorts and to the engine's input */
	public static final String KEY = "phone:";

	private static PhonePadServer server;
	private static volatile StreamHost.Input input;
	private static Activity owner;
	private static Application.ActivityLifecycleCallbacks watch;

	private PhonePads() {
	}

	/** The phones playing through the page now. */
	public static synchronized int phones() {
		return server != null ? server.phones() : 0;
	}

	/** The QR code window; the server starts with it (the engine's buttons layout on the page). */
	public static void show(Activity a, String title, GamepadView pad, StreamHost.Input in) {
		boolean ok = start(a, title, pad, in);
		if (!ok) {
			MbNotice.show(a, R.string.mb_phone_failed);
			return;
		}
		window(a, title);
	}

	private static synchronized boolean start(Activity a, String title, GamepadView pad, StreamHost.Input in) {
		input = in;
		if (server == null) {
			server = new PhonePadServer(a.getApplicationContext(), new PhonePadServer.Listener() {
				@Override
				public int onJoin(String id, String name) {
					int p = PlayerPorts.take(KEY + id, name);
					// (owner, 2026-12-13 18:01) player 1 too, when that place was chosen for the next phone in «Игроки»
					Log.d(TAG, "phone pad: " + name + " " + (p >= 0 ? "plays player " + (p + 1) : "no free player"));
					return p >= 0 ? p : -1;
				}

				@Override
				public void onKey(String id, int code, boolean down) {
					StreamHost.Input i = input;
					if (i != null) i.onKey(KEY + id, code, down);
				}

				@Override
				public void onStick(String id, boolean right, float x, float y) {
					StreamHost.Input i = input;
					if (i != null) i.onStick(KEY + id, right, x, y);
				}

				@Override
				public void onLeave(String id) {
					StreamHost.Input i = input;
					if (i != null) i.onGone(KEY + id);
					else PlayerPorts.release(KEY + id);
				}
			});
		}
		try {
			if (pad != null) server.setLayout(title, pad.phoneLayoutJson());
		} catch (RuntimeException e) {
			Log.w(TAG, "phone pad layout", e);
		}
		if (!server.running() && !server.start()) return false;
		watchOwner(a);
		return true;
	}

	/**
	 * owner 2026-12-16 («Пульт ТВ»): on a TV with a paired phone the server starts with the game, no window — the phone
	 * opens this console's gamepad by itself. Returns "port key", or null when it could not start.
	 */
	public static synchronized String startQuiet(Activity a, String title, GamepadView pad, StreamHost.Input in, java.util.Collection<String> trusted) {
		if (!start(a, title, pad, in)) return null;
		server.trust(trusted);
		// (owner's MiTV 2026-12-16: the TV's remote held player 1) the paired phone plays player 1
		PlayerPorts.reserve(0, KEY);
		return server.port() + " " + server.key();
	}

	/** Stops the server; every phone's player lets go. */
	public static synchronized void stop() {
		if (server == null) return;
		server.stop();
		server = null;
		StreamHost.Input i = input;
		input = null;
		if (i != null) for (String k : PlayerPorts.portsOf(KEY).keySet()) i.onGone(k);
		PlayerPorts.releaseAll(KEY);
		Log.d(TAG, "phone pad: stopped");
	}

	/** the game screen closed for good: the server goes with it (a turn of the screen keeps it) */
	private static void watchOwner(Activity a) {
		owner = a;
		if (watch != null) return;
		watch = new Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityCreated(Activity x, Bundle b) {
				// a new screen of the same game takes over (a turn of the screen)
				if (owner != null && x.getClass() == owner.getClass()) owner = x;
			}
			@Override public void onActivityStarted(Activity x) { }
			@Override public void onActivityResumed(Activity x) { }
			@Override public void onActivityPaused(Activity x) { }
			@Override public void onActivityStopped(Activity x) { }
			@Override public void onActivitySaveInstanceState(Activity x, Bundle b) { }

			@Override
			public void onActivityDestroyed(Activity x) {
				if (x == owner && x.isFinishing()) {
					stop();
					owner = null;
				}
			}
		};
		a.getApplication().registerActivityLifecycleCallbacks(watch);
	}

	/** «Телефон как геймпад»: the one window of every console (PhonePadWindow) */
	private static void window(Activity a, String title) {
		synchronized (PhonePads.class) {
			if (server == null) return;
			if (server.url() != null) {
				server.renewInvite();
				server.setRoomName(title);
			}
		}
		PhonePadWindow.show(a, title, new PhonePadWindow.Source() {
			@Override
			public String url() {
				synchronized (PhonePads.class) {
					return server == null ? null : server.url();
				}
			}

			@Override
			public int willBe() {
				String res = PlayerPorts.reservation();
				if (res == null || !res.endsWith(" " + KEY)) return -1;
				try {
					return Integer.parseInt(res.substring(0, res.indexOf(' ')));
				} catch (RuntimeException e) {
					return -1;
				}
			}

			@Override
			public java.util.List<String[]> connected() {
				java.util.List<String[]> l = new java.util.ArrayList<>();
				String oneKey = PlayerPorts.oneKey();
				if (oneKey != null && oneKey.startsWith(KEY)) l.add(new String[]{PlayerPorts.onePhoneName(), "0"});
				String[] names = PlayerPorts.names();
				for (java.util.Map.Entry<String, Integer> e : PlayerPorts.portsOf(KEY).entrySet()) {
					int port = e.getValue();
					l.add(new String[]{port >= 0 && port < names.length ? names[port] : null, String.valueOf(port)});
				}
				return l;
			}
		}, null);
		Log.d(TAG, "phone pad: qr window");
	}

}
