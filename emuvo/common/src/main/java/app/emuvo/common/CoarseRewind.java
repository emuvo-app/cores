/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.util.concurrent.Executor;

/**
 * (owner 2026-12-20 00:52 «артқа қайтару барлық эмуляторда болу керек, істемес істетіп көр») Rewind for the engines
 * without libretro's frame-exact one (N64, Arcade, ARMSX2, Dreamcast, PSP, GameCube / Wii, Play!): every few seconds
 * the game's state is saved into a small ring of files in the cache (the engine's own save state, on its control
 * thread); holding Rewind loads them back one by one, newest first. Coarser than libretro's (a step is the interval),
 * the ring is deleted when the game screen closes. Edition gated as libretro's rewind (BuildConfig.REWIND).
 */
public final class CoarseRewind {
	private static final String TAG = "MBTEST";

	/** the engine's save / load of a whole state to a file; called on its control thread */
	public interface States {
		boolean save(String path);

		boolean load(String path);
	}

	/** false while the game must not be saved (pause menu, out of sight, loading) */
	public interface Active {
		boolean now();
	}

	private final File dir;
	private final int steps;
	private final long everyMs;
	private final Executor exec;
	private final States states;
	private final Active active;
	private final Handler h = new Handler(Looper.getMainLooper());
	private int head = -1, count;
	private boolean running, holding, busy;
	private Context ctx;

	/**
	 * @param steps   how many states are kept (the farthest step back is steps × everyMs)
	 * @param everyMs between two saved states (heavy engines: longer; a save may pause the game a moment)
	 */
	public CoarseRewind(Context c, String gameId, int steps, long everyMs, Executor exec, States states, Active active) {
		ctx = c.getApplicationContext();
		dir = new File(c.getCacheDir(), "rewind/" + (gameId == null ? "game" : gameId.replaceAll("[^A-Za-z0-9_.-]", "_")));
		this.steps = Math.max(2, steps);
		this.everyMs = Math.max(500, everyMs);
		this.exec = exec;
		this.states = states;
		this.active = active;
	}

	public static boolean enabled() {
		return BuildConfig.REWIND;
	}

	/** the game runs (its first frame): states are kept from now on */
	public void start() {
		if (!enabled() || running) return;
		running = true;
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		h.postDelayed(tick, everyMs);
		log("rewind (coarse): on, " + steps + " steps of " + everyMs + " ms");
	}

	private File file(int i) {
		return new File(dir, "r" + i + ".state");
	}

	private final Runnable tick = new Runnable() {
		@Override
		public void run() {
			if (!running) return;
			h.postDelayed(this, everyMs);
			if (holding || busy || !active.now()) return;
			busy = true;
			exec.execute(() -> {
				int next;
				synchronized (CoarseRewind.this) {
					next = (head + 1) % steps;
				}
				boolean ok = false;
				try {
					ok = states.save(file(next).getAbsolutePath());
				} catch (RuntimeException e) {
					Log.w(TAG, "rewind save", e);
				}
				synchronized (CoarseRewind.this) {
					if (ok) {
						head = next;
						count = Math.min(count + 1, steps);
					}
					busy = false;
				}
			});
		}
	};

	/** Rewind held (true) / let go (false): a step back now, then one every 600 ms while held */
	public void hold(boolean down) {
		if (!enabled() || !running) return;
		if (down == holding) return;
		holding = down;
		h.removeCallbacks(back);
		if (down) {
			log("rewind (coarse): held");
			h.post(back);
		} else {
			log("rewind (coarse): let go");
		}
	}

	private final Runnable back = new Runnable() {
		@Override
		public void run() {
			if (!holding || !running) return;
			final File f;
			synchronized (CoarseRewind.this) {
				// the newest state is now: one step back is the one before it
				if (count < 2) {
					if (ctx instanceof android.app.Activity) MbNotice.show((android.app.Activity) ctx, R.string.mb_rewind_end);
					else MbNotice.toast(ctx, R.string.mb_rewind_end, false);
					log("rewind (coarse): the oldest state reached");
					return;
				}
				head = (head - 1 + steps) % steps;
				count--;
				f = file(head);
			}
			exec.execute(() -> {
				boolean ok = false;
				try {
					ok = f.isFile() && states.load(f.getAbsolutePath());
				} catch (RuntimeException e) {
					Log.w(TAG, "rewind load", e);
				}
				log("rewind (coarse): step back " + (ok ? "ok" : "failed"));
			});
			h.postDelayed(this, 600);
		}
	};

	/** the game screen closes: nothing kept */
	public void stop() {
		running = false;
		holding = false;
		h.removeCallbacksAndMessages(null);
		File[] fs = dir.listFiles();
		if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
			f.delete();
		//noinspection ResultOfMethodCallIgnored
		dir.delete();
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d(TAG, s);
	}
}
