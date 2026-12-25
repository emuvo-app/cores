/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;


import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;

/**
 * Settings → "Performance overlay": a small line in a corner of every game screen, once a second:
 * the game's frames per second (where the system tells them), the battery level and temperature,
 * and the GPU load and temperature when the phone lets apps read them (Adreno: kgsl in /sys;
 * many phones forbid it, then those parts are left out).
 */
public final class PerfOverlay {
	/** the frames per second (and the GPU's load); the overlay's first switch, kept from before */
	public static final String PREF = "mb_perf_overlay";
	/**
	 * Settings → General: the battery level and the temperatures have their own switches (settings
	 * v2). Not set yet: they follow {@link #PREF}, so the overlay of an update shows what it showed.
	 */
	public static final String PREF_BATTERY = "mb_perf_battery", PREF_TEMP = "mb_perf_temp";

	/** Frames counted by the game screen so far (any counter that only grows), or -1 if unknown. */
	public interface FrameCounter {
		long frames();
	}

	/** The engine's own frames per second (Dolphin counts them itself), or a negative number if unknown. */
	public interface FpsSource {
		double fps();
	}

	private FpsSource fpsSource;

	private static final String[] GPU_BUSY = {"/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"};
	private static final String GPU_BUSY_PAIR = "/sys/class/kgsl/kgsl-3d0/gpubusy";
	private static final String[] GPU_TEMP = {"/sys/class/kgsl/kgsl-3d0/temp"};

	private final Activity activity;
	private final TextView text;
	private final Handler handler = new Handler(Looper.getMainLooper());
	private final FrameCounter counter;
	private long lastFrames = -1, lastTime;
	private boolean gpuBusyReadable = true, gpuPairReadable = true, gpuTempReadable = true;
	/** the readable CPU temperature files (thermal zones whose type names the CPU); found once */
	private java.util.List<String> cpuZones;
	private boolean running;
	/** №19: the screen is not visible (Home, lock, another app over it): no tick then */
	private boolean stopped;
	/** №19 (owner 2026-12-16): every indicator off: no tick at all until one is switched on (or the line is let go) */
	private boolean idle;
	/** the overlays of the open game screens: woken when a switch changes (no polling for it) */
	private static final java.util.Set<PerfOverlay> LIVE = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
	private String shownText;
	private int shownVisibility = -1;
	private android.app.Application.ActivityLifecycleCallbacks life;

	private PerfOverlay(Activity a, FrameCounter counter) {
		this.activity = a;
		this.counter = counter;
		text = new TextView(a);
		text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
		text.setTextColor(0xFFFFFFFF);
		text.setShadowLayer(3, 0, 0, 0xFF000000);
		text.setBackgroundColor(0x66000000);
		int p = (int) (4 * a.getResources().getDisplayMetrics().density);
		text.setPadding(p * 2, p, p * 2, p);
		text.setTag("mb_perf_overlay");
		text.setVisibility(View.GONE); // until its first line (UI-48: added always)
		text.setClickable(false);
		text.setFocusable(false);
	}

	public static boolean enabled(Context c) {
		return fps(c) || battery(c) || temperature(c);
	}

	public static boolean fps(Context c) {
		return Prefs.of(c).getBoolean(PREF, false);
	}

	public static boolean battery(Context c) {
		android.content.SharedPreferences p = Prefs.of(c);
		return p.getBoolean(PREF_BATTERY, p.getBoolean(PREF, false));
	}

	public static boolean temperature(Context c) {
		android.content.SharedPreferences p = Prefs.of(c);
		return p.getBoolean(PREF_TEMP, p.getBoolean(PREF, false));
	}

	/** Sets one of the three switches; the other two keep what they show now. */
	public static void set(Context c, String key, boolean on) {
		boolean f = fps(c), b = battery(c), t = temperature(c);
		Prefs.of(c).edit().putBoolean(PREF, PREF.equals(key) ? on : f)
				.putBoolean(PREF_BATTERY, PREF_BATTERY.equals(key) ? on : b)
				.putBoolean(PREF_TEMP, PREF_TEMP.equals(key) ? on : t).apply();
		wakeAll();
	}

	/** A switch changed (general or the game's own): idle overlays look again. */
	public static void wakeAll() {
		new Handler(Looper.getMainLooper()).post(() -> {
			java.util.List<PerfOverlay> l;
			synchronized (LIVE) {
				l = new java.util.ArrayList<>(LIVE);
			}
			for (PerfOverlay o : l) o.wake();
		});
	}

	private void wake() {
		if (!running || stopped || !idle) return;
		idle = false;
		lastFrames = -1;
		android.util.Log.i("MBPERF", "overlay on");
		handler.removeCallbacks(tick);
		handler.post(tick);
	}

	/** As {@link #attach(Activity, FrameCounter)}, with the frames per second the engine reports. */
	public static PerfOverlay attachFps(Activity a, FpsSource fps) {
		PerfOverlay o = attach(a, (FrameCounter) null);
		if (o != null) o.fpsSource = fps;
		return o;
	}

	/**
	 * Adds the line to the game screen. Always (UI-48): the game's own choices (GameScope) may be
	 * read after this; the line stays hidden, reading nothing, while it has nothing to show.
	 */
	public static PerfOverlay attach(Activity a, FrameCounter counter) {
		PerfOverlay o = new PerfOverlay(a, counter);
		FrameLayout box = new FrameLayout(a);
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
		int m = (int) (6 * a.getResources().getDisplayMetrics().density);
		lp.setMargins(m, m, m, m);
		box.addView(o.text, lp);
		// clear of the camera cut-out (portrait: the line sat next to / behind the camera hole at
		// the top; landscape: the cut-out side), whatever the game screen's own layout mode
		box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> keepClearOfCutout(box, o.text, m));
		a.addContentView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		o.watchVisibility();
		o.start();
		return o;
	}

	/**
	 * Owner 2026-12-16 (prototype EMUVO_GAME_SCREEN_PORTRAIT_D, «Енгіз»): in portrait the game picture starts
	 * below one see-through strip under the camera, where this line («… FPS», battery, temperature) stands on
	 * the right. The strip's place is kept even when the line is off, so the picture does not move up.
	 * Returns the strip's bottom, in pixels from the top of {@code v} (the game view).
	 */
	public static int portraitGameTop(Activity a, View v) {
		float d = a.getResources().getDisplayMetrics().density;
		int m = (int) (6 * d), p = (int) (4 * d);
		int top = m;
		if (android.os.Build.VERSION.SDK_INT >= 28) {
			android.view.WindowInsets in = v.getRootWindowInsets();
			android.view.DisplayCutout c = in != null ? in.getDisplayCutout() : null;
			if (c != null) {
				int[] at = new int[2];
				v.getLocationOnScreen(at);
				top = Math.max(m, c.getSafeInsetTop() - at[1] + m);
			}
		}
		android.text.TextPaint tp = new android.text.TextPaint();
		tp.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11, a.getResources().getDisplayMetrics()));
		android.graphics.Paint.FontMetricsInt fm = tp.getFontMetricsInt();
		int line = fm.bottom - fm.top + 2 * p;
		return top + line + m / 2;
	}

	private static void keepClearOfCutout(View box, View text, int m) {
		if (android.os.Build.VERSION.SDK_INT < 28) return;
		android.view.WindowInsets in = box.getRootWindowInsets();
		android.view.DisplayCutout c = in != null ? in.getDisplayCutout() : null;
		int top = m, end = m;
		if (c != null) {
			int[] at = new int[2];
			box.getLocationOnScreen(at);
			// the cut-out's insets count from the window's edge; the box may already start below it
			top = Math.max(m, c.getSafeInsetTop() - at[1] + m);
			int right = c.getSafeInsetRight();
			if (right > 0) end = Math.max(m, right + m);
		}
		FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) text.getLayoutParams();
		if (lp.topMargin == top && lp.getMarginEnd() == end) return;
		lp.topMargin = top;
		lp.setMarginEnd(end);
		lp.rightMargin = end;
		text.post(() -> text.setLayoutParams(lp));
	}

	/** true while the game has nothing on screen yet (its loading screen) or shows no picture of its own (a list):
	 *  the line («… FPS», battery, temperature) stays hidden then (owner, 2026-12-09) */
	private boolean held;

	public void hold(boolean h) {
		held = h;
		if (h) {
			text.setVisibility(View.GONE);
			shownVisibility = View.GONE;
		}
	}

	public void start() {
		if (running) return;
		running = true;
		synchronized (LIVE) {
			LIVE.add(this);
		}
		lastFrames = -1;
		handler.post(tick);
		if (BuildConfig.DEBUG && "1".equals(speedProp())) {
			speedFrames = -1;
			handler.postDelayed(speedTick, 2000);
		}
	}

	// (owner 2026-12-20 00:47: the speed buttons tested on every engine) debug builds with debug.emuvo.speedlog=1: the
	// game's frames per real second every 2 s in the log, whatever the overlay shows ("MBPERF rate N/s")
	private long speedFrames = -1, speedTime;
	private final Runnable speedTick = new Runnable() {
		@Override
		public void run() {
			if (!running) return;
			long now = android.os.SystemClock.elapsedRealtime();
			if (fpsSource != null) {
				double f = fpsSource.fps();
				if (f >= 0) android.util.Log.i("MBPERF", String.format(java.util.Locale.ROOT, "rate %.1f/s (engine fps)", f));
			} else if (counter != null) {
				long f = counter.frames();
				if (f >= 0 && speedFrames >= 0 && now > speedTime) {
					android.util.Log.i("MBPERF", String.format(java.util.Locale.ROOT, "rate %.1f/s", (f - speedFrames) * 1000.0 / (now - speedTime)));
				}
				speedFrames = f;
			}
			speedTime = now;
			handler.postDelayed(this, 2000);
		}
	};

	private static String speedProp() {
		try {
			return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "debug.emuvo.speedlog");
		} catch (Exception e) {
			return null;
		}
	}

	public void stop() {
		running = false;
		handler.removeCallbacks(tick);
		handler.removeCallbacks(speedTick);
		synchronized (LIVE) {
			LIVE.remove(this);
		}
		if (life != null) {
			activity.getApplication().unregisterActivityLifecycleCallbacks(life);
			life = null;
		}
	}

	/**
	 * №19 (optimization): the line is read once a second only while the game screen can be seen.
	 * Before, the tick went on in the background (Home, screen off) until the game was closed:
	 * a wake-up of the game process every second, sysfs reads and a layout pass for nothing.
	 */
	private void watchVisibility() {
		life = new android.app.Application.ActivityLifecycleCallbacks() {
			@Override public void onActivityStarted(Activity a) {
				if (a != activity || !stopped) return;
				stopped = false;
				android.util.Log.i("MBPERF", "overlay resumed");
				if (running) {
					idle = false;
					lastFrames = -1; // no frame rate over the time in the background
					handler.removeCallbacks(tick);
					handler.post(tick);
				}
			}
			@Override public void onActivityStopped(Activity a) {
				if (a != activity) return;
				stopped = true;
				handler.removeCallbacks(tick);
				android.util.Log.i("MBPERF", "overlay paused");
			}
			@Override public void onActivityDestroyed(Activity a) {
				if (a == activity) stop();
			}
			@Override public void onActivityCreated(Activity a, android.os.Bundle b) {}
			@Override public void onActivityResumed(Activity a) {}
			@Override public void onActivityPaused(Activity a) {}
			@Override public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {}
		};
		activity.getApplication().registerActivityLifecycleCallbacks(life);
	}

	private final Runnable tick = new Runnable() {
		@Override
		public void run() {
			if (!running || stopped) return;
			// №19: nothing switched on (the game's own choices, else the general ones): the line goes and the tick
			// stops; a switch turned on wakes it (wakeAll), so nothing is read or posted while all are off
			if (!GameScope.fps(activity) && !GameScope.battery(activity) && !GameScope.temperature(activity)) {
				if (shownVisibility != View.GONE) {
					shownVisibility = View.GONE;
					text.setVisibility(View.GONE);
				}
				shownText = null;
				idle = true;
				android.util.Log.i("MBPERF", "overlay idle (all indicators off)");
				return;
			}
			String l = line();
			// №19: the same line again is not set again (each setText of a wrap-content line asked
			// for a layout pass of the whole game window, once a second)
			if (!l.equals(shownText)) {
				shownText = l;
				text.setText(l);
				Glyphs.iconize(text); // UX/UI decision 6: 🔋 as the line icon
			}
			// nothing to show (every switch off, the game's own and the general ones): no box
			int vis = l.isEmpty() || held ? View.GONE : View.VISIBLE;
			if (vis != shownVisibility) {
				shownVisibility = vis;
				text.setVisibility(vis);
			}
			handler.postDelayed(this, 1000);
		}
	};

	private String line() {
		StringBuilder b = new StringBuilder();
		// the running game's own choices first (UI-48, GameScope), else Settings → General
		boolean showFps = GameScope.fps(activity), showBattery = GameScope.battery(activity),
				showTemp = GameScope.temperature(activity);
		if (!showFps) {
			// (nothing)
		} else if (fpsSource != null) {
			double fps = -1;
			try {
				fps = fpsSource.fps();
			} catch (RuntimeException | UnsatisfiedLinkError ignored) {
			}
			b.append(fps >= 0 ? String.format(Locale.ROOT, "%.0f FPS", fps) : "… FPS");
		} else if (counter != null) {
			long f = counter.frames();
			long now = SystemClock.uptimeMillis();
			if (f >= 0 && lastFrames >= 0 && now > lastTime) {
				double fps = (f - lastFrames) * 1000.0 / (now - lastTime);
				b.append(String.format(Locale.ROOT, "%.0f FPS", fps));
			} else {
				b.append("… FPS");
			}
			lastFrames = f;
			lastTime = now;
		}
		Intent bat = showBattery || showTemp ? activity.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)) : null;
		// (owner's TV 2026-12-17 photo «🔋 0.0°C») a device with no battery (a television) shows no battery part
		if (bat != null && !bat.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true)) bat = null;
		if (bat != null && bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE) == 0
				&& TvMode.is(activity)) bat = null;
		if (bat != null) {
			int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
			int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
			int temp = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
			if (showBattery && level >= 0) {
				if (b.length() > 0) b.append("  ·  ");
				b.append("🔋 ").append(level * 100 / Math.max(1, scale)).append('%');
				if (showTemp && temp != Integer.MIN_VALUE) b.append(String.format(Locale.ROOT, " %.1f°C", temp / 10.0));
			} else if (showTemp && temp != Integer.MIN_VALUE) {
				if (b.length() > 0) b.append("  ·  ");
				b.append("🔋 ").append(String.format(Locale.ROOT, "%.1f°C", temp / 10.0));
			}
		}
		if (!showTemp && !showFps) return b.toString();
		int ct = showTemp ? cpuTemp() : Integer.MIN_VALUE;
		if (ct != Integer.MIN_VALUE) {
			if (b.length() > 0) b.append("  ·  ");
			b.append("CPU ").append(ct).append("°C");
		}
		int busy = showFps ? gpuBusy() : -1;
		int gt = showTemp ? gpuTemp() : Integer.MIN_VALUE;
		if (busy >= 0 || gt != Integer.MIN_VALUE) {
			if (b.length() > 0) b.append("  ·  ");
			b.append("GPU");
			if (busy >= 0) b.append(' ').append(busy).append('%');
			if (gt != Integer.MIN_VALUE) b.append(' ').append(gt).append("°C");
		}
		return b.toString();
	}

	private int gpuBusy() {
		if (gpuBusyReadable) {
			String s = read(GPU_BUSY[0]);
			if (s != null) {
				try {
					return Integer.parseInt(s.replace("%", "").trim());
				} catch (NumberFormatException ignored) {
				}
			}
			gpuBusyReadable = false;
		}
		if (gpuPairReadable) {
			String s = read(GPU_BUSY_PAIR); // "busy total"
			if (s != null) {
				String[] p = s.trim().split("\\s+");
				try {
					long busy = Long.parseLong(p[0]), total = Long.parseLong(p[1]);
					return total > 0 ? (int) (busy * 100 / total) : 0;
				} catch (RuntimeException ignored) {
				}
			}
			gpuPairReadable = false;
		}
		return -1;
	}

	private int gpuTemp() {
		if (!gpuTempReadable) return Integer.MIN_VALUE;
		String s = read(GPU_TEMP[0]);
		if (s != null) {
			try {
				long v = Long.parseLong(s.trim());
				return (int) (v > 1000 ? v / 1000 : v); // millidegrees on most phones
			} catch (NumberFormatException ignored) {
			}
		}
		gpuTempReadable = false;
		return Integer.MIN_VALUE;
	}

	/**
	 * The CPU's temperature: the hottest of the thermal zones whose type names the CPU ("cpu-1-0-usr",
	 * "cpuss-0", "cpu0-silver"…; Snapdragon, MediaTek "mtktscpu"). Phones that let apps read them
	 * give it (the Poco X3 does); others: none, and the line leaves it out.
	 */
	private int cpuTemp() {
		if (cpuZones == null) {
			cpuZones = new java.util.ArrayList<>();
			java.util.List<String> soc = new java.util.ArrayList<>();
			int missing = 0;
			for (int i = 0; i < 160 && missing < 12; i++) {
				String dir = "/sys/class/thermal/thermal_zone" + i;
				String type = read(dir + "/type");
				if (type == null) {
					missing++;
					continue;
				}
				missing = 0;
				String t = type.trim().toLowerCase(Locale.ROOT);
				if (read(dir + "/temp") == null) continue;
				if (t.startsWith("cpu") || t.contains("mtktscpu") || t.startsWith("apc") || t.contains("cluster")) {
					cpuZones.add(dir + "/temp");
				} else if (t.equals("soc") || t.startsWith("tsens_tz_sensor") || t.contains("soc_thermal")) {
					soc.add(dir + "/temp");
				}
			}
			if (cpuZones.isEmpty()) cpuZones.addAll(soc);
		}
		int max = Integer.MIN_VALUE;
		for (String z : cpuZones) {
			String v = read(z);
			if (v == null) continue;
			try {
				long t = Long.parseLong(v.trim());
				int c = (int) (Math.abs(t) > 1000 ? t / 1000 : t); // millidegrees on most phones
				if (c > 0 && c < 150 && c > max) max = c;
			} catch (NumberFormatException ignored) {
			}
		}
		return max;
	}

	private static String read(String path) {
		File f = new File(path);
		if (!f.canRead()) return null;
		try (BufferedReader r = new BufferedReader(new FileReader(f))) {
			return r.readLine();
		} catch (Exception e) {
			return null;
		}
	}
}
