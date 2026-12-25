/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.Intent;
import android.util.Log;


/**
 * "Saves (or other data) changed": the host copies them to the user's Emuvo folder. In the
 * host's own process the host's storage takes it directly ({@link #setSink}); a game screen in
 * another process sends one explicit broadcast with the area name to the host's receiver (named in
 * the manifest: meta-data app.emuvo.screen.DATA_CHANGED). A host without one ignores it.
 */
public final class DataChanged {
	private static final String TAG = "DataChanged";
	public static final String ACTION = "app.emuvo.DATA_CHANGED";
	public static final String EXTRA_WHAT = "what";
	public static final String RECEIVER = "DATA_CHANGED";

	public interface Sink {
		void onDataChanged(String what);
	}

	private static volatile Sink sink;
	private static boolean watching;

	private DataChanged() {
	}

	/** The host's storage, in the process that runs it. */
	public static void setSink(Sink s) {
		sink = s;
	}

	public static void notify(Context c, String what) {
		Sink s = sink;
		if (s != null) {
			s.onDataChanged(what);
			return;
		}
		String cls = AppScreens.className(c, RECEIVER);
		if (cls == null) return;
		try {
			c.sendBroadcast(new Intent(ACTION).setClassName(c.getPackageName(), cls)
					.putExtra(EXTRA_WHAT, what != null ? what : "all"));
		} catch (RuntimeException e) {
			Log.w(TAG, "notify " + what, e);
		}
	}

	/**
	 * A game process: when a screen of it pauses (the engine has written its saves) or the process
	 * goes to the background, everything is sent to the folder ("all"), as the host does for its own
	 * screens. Call from the game screen's onCreate; once per process.
	 */
	public static synchronized void watch(android.app.Application app) {
		if (watching || sink != null) return;
		watching = true;
		android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
		app.registerActivityLifecycleCallbacks(new android.app.Application.ActivityLifecycleCallbacks() {
			private int started;

			@Override
			public void onActivityPaused(android.app.Activity a) {
				// before API 29 this runs inside the screen's own onPause, before it writes its saves
				if (android.os.Build.VERSION.SDK_INT < 29) main.postDelayed(() -> DataChanged.notify(app, null), 1500);
			}

			@Override
			public void onActivityPostPaused(android.app.Activity a) {
				DataChanged.notify(app, null);
			}

			@Override
			public void onActivityStarted(android.app.Activity a) {
				started++;
			}

			@Override
			public void onActivityStopped(android.app.Activity a) {
				if (started > 0) started--;
				if (started == 0) DataChanged.notify(app, null);
			}

			@Override
			public void onActivityCreated(android.app.Activity a, android.os.Bundle b) {
			}

			@Override
			public void onActivityResumed(android.app.Activity a) {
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
