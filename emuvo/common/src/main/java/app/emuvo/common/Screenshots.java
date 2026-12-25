/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Game screenshots: the game's picture (its SurfaceView) as a PNG in Pictures/Emuvo, where the gallery shows it.
 * When Pictures cannot be written, the app's own Android/data/…/files/Pictures/Emuvo is used.
 * <p>Development only (owner 2026-12-19): called by the «Screenshot» hotkey action (GamepadView, PadPlus.HK_SCREENSHOT),
 * which belongs to the Input+ pack (editions.json input_plus): Production does not offer it in Controls and
 * GamepadView refuses it when done. The pause menu has no Screenshot item. (J2ME Loader's own
 * MicroActivity.takeScreenshot / MicroLoader.takeScreenshot is not called: kept, listed in the Development register.)
 */
public final class Screenshots {
	private static final String TAG = "Screenshots";
	public static final String FOLDER = "Emuvo";
	/** J2ME games saved here before (the J2ME Loader name); still listed */
	public static final String OLD_FOLDER = "J2ME-Loader";

	private Screenshots() {
	}

	public static File dir() {
		return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER);
	}

	public static File fallbackDir(Context c) {
		File p = c.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
		return p != null ? new File(p, FOLDER) : new File(c.getFilesDir(), "screenshots");
	}

	/** Takes the game's picture now; a notice says where it went (or that it failed). */
	public static void take(Activity a, String gameTitle) {
		take(a, gameTitle, 0);
	}

	/**
	 * Right after the pause menu closes the game's surface may not have a new frame yet
	 * (PixelCopy: no data, seen on the emulator): tried again a few times, 0.4 s apart.
	 */
	private static void take(Activity a, String gameTitle, int attempt) {
		SurfaceView sv = findSurface(a.getWindow().getDecorView());
		if (sv == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N || sv.getWidth() <= 0 || sv.getHeight() <= 0
				|| sv.getHolder().getSurface() == null || !sv.getHolder().getSurface().isValid()) {
			if (BuildConfig.DEBUG) Log.d("MBTEST", "screenshot failed: no picture");
			MbNotice.show(a, R.string.mb_shot_failed);
			return;
		}
		Bitmap bmp = Bitmap.createBitmap(sv.getWidth(), sv.getHeight(), Bitmap.Config.ARGB_8888);
		HandlerThread t = new HandlerThread("mb-shot");
		t.start();
		Context app = a.getApplicationContext();
		try {
			PixelCopy.request(sv, bmp, result -> {
				if (result != PixelCopy.SUCCESS && attempt < 4) {
					bmp.recycle();
					t.quitSafely();
					if (BuildConfig.DEBUG) Log.d("MBTEST", "screenshot try " + (attempt + 1) + ": " + result);
					sv.postDelayed(() -> {
						if (!a.isFinishing()) take(a, gameTitle, attempt + 1);
					}, 400);
					return;
				}
				if (result != PixelCopy.SUCCESS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
					// last try: the whole window as shown (the game's layer included where the
					// system composes it in)
					bmp.recycle();
					t.quitSafely();
					sv.post(() -> takeWindow(a, gameTitle));
					return;
				}
				File f = result == PixelCopy.SUCCESS ? save(app, bmp, gameTitle) : null;
				bmp.recycle();
				t.quitSafely();
				if (BuildConfig.DEBUG) Log.d("MBTEST", "screenshot " + (f != null ? "saved " + f.getAbsolutePath() : "failed " + result));
				if (f != null) {
					RecentActions.add(app, "screenshot");
					MbNotice.show(a, a.getString(R.string.mb_shot_saved, displayPath(f)));
				} else {
					MbNotice.show(a, R.string.mb_shot_failed);
				}
			}, new Handler(t.getLooper()));
		} catch (RuntimeException e) {
			Log.w(TAG, "copy", e);
			t.quitSafely();
			MbNotice.show(a, R.string.mb_shot_failed);
		}
	}

	@android.annotation.TargetApi(Build.VERSION_CODES.O)
	private static void takeWindow(Activity a, String gameTitle) {
		View d = a.getWindow().getDecorView();
		if (d.getWidth() <= 0 || d.getHeight() <= 0) {
			MbNotice.show(a, R.string.mb_shot_failed);
			return;
		}
		Bitmap bmp = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
		HandlerThread t = new HandlerThread("mb-shot-w");
		t.start();
		Context app = a.getApplicationContext();
		try {
			PixelCopy.request(a.getWindow(), bmp, result -> {
				File f = result == PixelCopy.SUCCESS ? save(app, bmp, gameTitle) : null;
				bmp.recycle();
				t.quitSafely();
				if (BuildConfig.DEBUG) Log.d("MBTEST", "screenshot (window) " + (f != null ? "saved " + f.getAbsolutePath() : "failed " + result));
				if (f != null) {
					RecentActions.add(app, "screenshot");
					MbNotice.show(a, a.getString(R.string.mb_shot_saved, displayPath(f)));
				} else {
					MbNotice.show(a, R.string.mb_shot_failed);
				}
			}, new Handler(t.getLooper()));
		} catch (RuntimeException e) {
			Log.w(TAG, "window copy", e);
			t.quitSafely();
			MbNotice.show(a, R.string.mb_shot_failed);
		}
	}

	/** "Pictures/Emuvo/name.png" rather than the full storage path. */
	public static String displayPath(File f) {
		String p = f.getAbsolutePath();
		String root = Environment.getExternalStorageDirectory().getAbsolutePath();
		return p.startsWith(root + "/") ? p.substring(root.length() + 1) : p;
	}

	static File save(Context c, Bitmap bmp, String gameTitle) {
		String safe = (gameTitle == null ? "game" : gameTitle).replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
		if (safe.isEmpty()) safe = "game";
		if (safe.length() > 40) safe = safe.substring(0, 40).trim();
		String name = safe + " " + new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(new Date()) + ".png";
		for (File d : new File[]{dir(), fallbackDir(c)}) {
			//noinspection ResultOfMethodCallIgnored
			d.mkdirs();
			File f = new File(d, name);
			try (FileOutputStream out = new FileOutputStream(f)) {
				if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new java.io.IOException("compress");
				out.getFD().sync();
			} catch (Exception e) {
				Log.w(TAG, "save " + d + ": " + e);
				//noinspection ResultOfMethodCallIgnored
				f.delete();
				continue;
			}
			MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, new String[]{"image/png"}, null);
			return f;
		}
		return null;
	}

	private static SurfaceView findSurface(View v) {
		if (v instanceof SurfaceView && v.getVisibility() == View.VISIBLE && v.getWidth() > 0) return (SurfaceView) v;
		if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			SurfaceView best = null;
			for (int i = 0; i < g.getChildCount(); i++) {
				SurfaceView s = findSurface(g.getChildAt(i));
				// the biggest one is the game (not a small overlay surface)
				if (s != null && (best == null || s.getWidth() * s.getHeight() > best.getWidth() * best.getHeight())) best = s;
			}
			return best;
		}
		return null;
	}
}
