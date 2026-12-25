/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * (owner, 2026-12-13: «мұқаба мен атын 100 % қойсын, барлық эмуляторда») The last source of a game's picture: a game
 * nothing else has a picture of (homebrew, hacks: no box art anywhere) gets one from its own screen. While it is played
 * for the first time, from 10 s on, every 5 s the game's surface is copied (PixelCopy, the game's picture only — no
 * buttons, no menus); the first frame that is not black or one flat colour is kept as snap.jpg in the game's art folder
 * (modern_art/auto/&lt;id&gt;, GameArt), the library's last choice after the user's pictures, the game's own, the
 * download's and the box-art database's. Kept once; never over a cover found elsewhere. Same for every engine.
 * <p>
 * (owner, 2026-12-13: «ең түрлі-түстісін таңда», «жүктеме көп түспей ме?») Not the first frame worth keeping but the
 * best of the first minute: from 10 s to 60 s, one look every 5 s — at most 11 small copies (640 px), each a few ms,
 * only the best one held in memory — the frame with the most colour and detail wins (a title screen over a plain
 * logo or a page of text). Each new best is written at once (an engine's process may end with the game, nothing
 * is lost then): at most a few small writes, one game at a time, once.
 */
public final class CoverSnap {
	private static final String TAG = "CoverSnap";
	public static final String FILE = "snap.jpg";
	private static final long FIRST_MS = 10_000, EVERY_MS = 5_000, LAST_MS = 60_000;
	private static final int SIZE = 640;
	/** games already looked at in this process (a turn of the screen makes the activity again) */
	private static final java.util.Set<String> scheduled = new java.util.HashSet<>();

	private CoverSnap() {
	}

	/** The game's art folder (the same as the library's GameArt.dir). */
	public static File dir(android.content.Context c, String gameId) {
		return new File(c.getApplicationContext().getFilesDir(), "modern_art/auto/" + gameId);
	}

	/** A picture of the game already exists (found elsewhere, its own, or a snap): nothing to take. */
	private static boolean hasPicture(android.content.Context c, String gameId) {
		File d = dir(c, gameId);
		return new File(d, "cover.jpg").isFile() || new File(d, "pic1.png").isFile() || new File(d, FILE).isFile();
	}

	/** Called once the game screen is up; it waits and looks by itself. */
	public static void schedule(Activity a, String gameId) {
		if (a == null || gameId == null || gameId.isEmpty() || Build.VERSION.SDK_INT < 24) return;
		synchronized (scheduled) {
			if (!scheduled.add(gameId)) return;
		}
		if (hasPicture(a, gameId)) return;
		final java.lang.ref.WeakReference<Activity> ref = new java.lang.ref.WeakReference<>(a);
		final android.content.Context app = a.getApplicationContext();
		final Handler h = new Handler(Looper.getMainLooper());
		final long start = android.os.SystemClock.uptimeMillis();
		final Best best = new Best();
		h.postDelayed(new Runnable() {
			int looks;

			@Override
			public void run() {
				Activity act = ref.get();
				boolean left = act == null || act.isFinishing() || act.isDestroyed();
				if (left || foundElsewhere(app, gameId) || android.os.SystemClock.uptimeMillis() - start > LAST_MS || looks >= 11) {
					best.done(gameId, looks);
					return;
				}
				Runnable again = this;
				if (!act.hasWindowFocus()) { // a menu or another screen over the game: later
					h.postDelayed(again, EVERY_MS);
					return;
				}
				looks++;
				take(act, app, gameId, best, () -> h.postDelayed(again, EVERY_MS));
			}
		}, FIRST_MS);
	}

	/** one writer for the snaps: a better frame is written after the one before it */
	private static final java.util.concurrent.ExecutorService WRITE = java.util.concurrent.Executors.newSingleThreadExecutor();

	/** A cover found by the library meanwhile (not this game's own snap): nothing more to take. */
	private static boolean foundElsewhere(android.content.Context c, String gameId) {
		File d = dir(c, gameId);
		return new File(d, "cover.jpg").isFile() || new File(d, "pic1.png").isFile();
	}

	/** The score of the best frame so far (the most colour and detail); each better one is written at once. */
	private static final class Best {
		double score = -1;

		void offer(android.content.Context c, String gameId, Bitmap b) {
			double sc = score(b);
			if (sc < 0 || sc <= score) {
				b.recycle();
				return;
			}
			score = sc;
			WRITE.execute(() -> {
				boolean ok = save(c, gameId, b);
				log("cover snap: better frame, score " + Math.round(sc) + (ok ? " kept " : " not kept ") + gameId);
				b.recycle();
			});
		}

		void done(String gameId, int looks) {
			log("cover snap: " + looks + " looks done, " + (score < 0 ? "no picture worth keeping " : "best score " + Math.round(score) + " ") + gameId);
		}
	}

	@android.annotation.TargetApi(24)
	private static void take(Activity a, android.content.Context app, String gameId, Best best, Runnable next) {
		SurfaceView sv = biggestSurface(a.getWindow().getDecorView());
		if (sv == null || sv.getWidth() < 64 || sv.getHeight() < 64 || !sv.getHolder().getSurface().isValid()) {
			next.run();
			return;
		}
		int w = sv.getWidth(), hgt = sv.getHeight();
		float s = Math.min(1f, (float) SIZE / Math.max(w, hgt));
		final Bitmap b;
		try {
			b = Bitmap.createBitmap(Math.max(1, Math.round(w * s)), Math.max(1, Math.round(hgt * s)), Bitmap.Config.ARGB_8888);
		} catch (OutOfMemoryError e) {
			next.run();
			return;
		}
		try {
			android.view.PixelCopy.request(sv, b, result -> {
				if (result == android.view.PixelCopy.SUCCESS) best.offer(app, gameId, b);
				else b.recycle();
				next.run();
			}, new Handler(Looper.getMainLooper()));
		} catch (RuntimeException e) {
			b.recycle();
			next.run();
		}
	}

	/**
	 * How good a frame is as the game's picture: -1 when not worth keeping at all (black, white, one flat colour),
	 * else its colourfulness (Hasler–Süsstrunk, over a 32 × 18 grid) plus its brightness contrast plus its detail
	 * (the difference between neighbouring points): a title screen scores over a plain logo or a page of text.
	 */
	static double score(Bitmap b) {
		if (!worthKeeping(b)) return -1;
		int w = b.getWidth(), h = b.getHeight(), gw = 32, gh = 18;
		double sRg = 0, sYb = 0, qRg = 0, qYb = 0, sL = 0, qL = 0, detail = 0;
		int n = 0, nd = 0;
		int[] prevRow = new int[gw];
		for (int j = 0; j < gh; j++) {
			int y = (int) ((j + 0.5f) * h / gh);
			int prev = -1;
			for (int i = 0; i < gw; i++) {
				int x = (int) ((i + 0.5f) * w / gw);
				int c = b.getPixel(x, y);
				int r = (c >> 16) & 255, g = (c >> 8) & 255, bl = c & 255;
				double rg = r - g, yb = 0.5 * (r + g) - bl;
				int l = (r * 3 + g * 6 + bl) / 10;
				sRg += rg; qRg += rg * rg; sYb += yb; qYb += yb * yb; sL += l; qL += l * l;
				n++;
				if (prev >= 0) { detail += Math.abs(l - prev); nd++; }
				if (j > 0) { detail += Math.abs(l - prevRow[i]); nd++; }
				prev = l;
				prevRow[i] = l;
			}
		}
		double mRg = sRg / n, mYb = sYb / n;
		double sdRg = Math.sqrt(Math.max(0, qRg / n - mRg * mRg)), sdYb = Math.sqrt(Math.max(0, qYb / n - mYb * mYb));
		double colour = Math.sqrt(sdRg * sdRg + sdYb * sdYb) + 0.3 * Math.sqrt(mRg * mRg + mYb * mYb);
		double mL = sL / n, contrast = Math.sqrt(Math.max(0, qL / n - mL * mL));
		return colour + 0.5 * contrast + 0.8 * (nd > 0 ? detail / nd : 0);
	}

	/** Not black, not one flat colour: a mean brightness between dark and white, and enough difference. */
	static boolean worthKeeping(Bitmap b) {
		int w = b.getWidth(), h = b.getHeight();
		int n = 0;
		double sum = 0, sq = 0;
		int[] hist = new int[16];
		for (int y = h / 24; y < h; y += Math.max(1, h / 12)) {
			for (int x = w / 32; x < w; x += Math.max(1, w / 16)) {
				int c = b.getPixel(x, y);
				int l = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
				sum += l;
				sq += l * l;
				hist[l >> 4]++;
				n++;
			}
		}
		if (n == 0) return false;
		double mean = sum / n, sd = Math.sqrt(Math.max(0, sq / n - mean * mean));
		int top = 0;
		for (int v : hist) top = Math.max(top, v);
		return mean >= 20 && mean <= 235 && sd >= 18 && top < n * 0.8;
	}

	private static boolean save(android.content.Context c, String gameId, Bitmap b) {
		File d = dir(c, gameId);
		//noinspection ResultOfMethodCallIgnored
		d.mkdirs();
		if (new File(d, "cover.jpg").isFile()) return false; // found elsewhere meanwhile: nothing to add
		File tmp = new File(d, FILE + ".tmp");
		try (OutputStream os = new FileOutputStream(tmp)) {
			if (!b.compress(Bitmap.CompressFormat.JPEG, 88, os)) return false;
		} catch (Exception e) {
			Log.w(TAG, "save", e);
			return false;
		}
		boolean ok = tmp.renameTo(new File(d, FILE));
		log("cover snap " + (ok ? "kept " : "not kept ") + gameId + " " + b.getWidth() + "x" + b.getHeight());
		return ok;
	}

	private static SurfaceView biggestSurface(View v) {
		if (v == null || v.getVisibility() != View.VISIBLE) return null;
		if (v instanceof SurfaceView) return (SurfaceView) v;
		SurfaceView best = null;
		if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) {
				SurfaceView s = biggestSurface(g.getChildAt(i));
				if (s != null && (best == null || (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight())) best = s;
			}
		}
		return best;
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", s);
	}
}
