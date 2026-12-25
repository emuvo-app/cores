/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.hardware.input.InputManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;

import java.util.HashSet;
import java.util.Set;

/**
 * Emuvo's interface sounds (the owner chose all 19 in ElevenLabs, 2026-11-29: a console-dashboard
 * feel). One switch and a volume: Settings → General → "Interface sounds" ({@link #PREF},
 * {@link #PREF_VOLUME}). Quiet while the phone is on silent or vibrate. The sounds are short
 * Ogg files of the app (res/raw/mb_sfx_*), loaded once into a SoundPool on the first sound of a
 * process.
 */
public final class UiSound {
	public static final String PREF = "mb_ui_sound";
	public static final String PREF_VOLUME = "mb_ui_sound_volume";
	public static final int DEFAULT_VOLUME = 60;

	public static final int MOVE = 0, SELECT = 1, LAUNCH = 2, MENU_OPEN = 3, MENU_CLOSE = 4, CONFIRM = 5,
			BACK = 6, TAB = 7, TOGGLE_ON = 8, TOGGLE_OFF = 9, SAVE = 10, LOAD = 11, DOWNLOAD_DONE = 12,
			ERROR = 13, PAD_ON = 14, PAD_OFF = 15, PICK = 16, DROP = 17, STARTUP = 18;

	/**
	 * The files, res/raw/mb_sfx_*.ogg of the app (not of this MIT module: the sounds are Emuvo's,
	 * all rights reserved), found by name; a build without them (open-host) is simply quiet.
	 */
	private static final String[] NAMES = {
			"move", "select", "launch", "menu_open", "menu_close", "confirm", "back", "tab", "toggle_on",
			"toggle_off", "save", "load", "download_done", "error", "pad_on", "pad_off", "pick", "drop", "startup",
	};

	/** The same sound again sooner than this is skipped (fast scrolling through covers). */
	private static final long REPEAT_MS = 45;

	private static SoundPool pool;
	private static final int[] ids = new int[NAMES.length];
	private static final boolean[] ready = new boolean[NAMES.length];
	private static final long[] last = new long[NAMES.length];
	/** a sound asked for before its file was loaded: played as soon as it is */
	private static int pending = -1;
	private static float pendingVolume;
	private static boolean padsWatched;

	private UiSound() {
	}

	/** debug builds: what master03-effects reads (a short click does not show in Android's player lists) */
	private static void dbg(String m) {
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", m);
	}

	public static boolean on(Context c) {
		return BuildConfig.UI_SOUNDS && c != null && Prefs.of(c).getBoolean(PREF, true);
	}

	/** 0..100 */
	public static int volume(Context c) {
		return Math.max(0, Math.min(100, Prefs.of(c).getInt(PREF_VOLUME, DEFAULT_VOLUME)));
	}

	/** Plays one of the sounds (any thread). Nothing when off, at volume 0 or on silent / vibrate. */
	public static void play(Context c, int sound) {
		if (!BuildConfig.UI_SOUNDS) return; // not in this edition (editions.json «ui_sounds»)
		if (c == null || sound < 0 || sound >= NAMES.length) return;
		Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
		if (!on(app)) {
			dbg("ui sound " + sound + " off (setting)");
			return;
		}
		int vol = volume(app);
		if (vol <= 0) return;
		AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
		if (am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return;
		float v = gain(vol);
		synchronized (UiSound.class) {
			long now = SystemClock.uptimeMillis();
			if (now - last[sound] < REPEAT_MS) return;
			last[sound] = now;
			if (pool == null) load(app);
			if (pool == null) return;
			if (ready[sound]) {
				int sid = pool.play(ids[sound], v, v, 1, 0, 1f);
				dbg("ui sound " + sound + " played (stream " + sid + ")");
			} else {
				pending = sound;
				pendingVolume = v;
			}
		}
	}

	/**
	 * The percent as the ear hears it (owner, 2026-12-12 00:55: «20% бен 100%-те көп айырмашылық жоқ, 20% қатты
	 * шығады»): 0 … 100 % spread over 40 dB — 100 % full, 50 % −20 dB, 20 % −32 dB, 5 % −38 dB — not the plain
	 * fraction, where 20 % was only −14 dB.
	 */
	static float gain(int percent) {
		if (percent <= 0) return 0f;
		if (percent >= 100) return 1f;
		return (float) Math.pow(10, -(100 - percent) * 0.4 / 20.0);
	}

	/** The volume row's own sound: what the new volume sounds like (ignores the repeat guard). */
	public static void preview(Context c) {
		if (c == null) return;
		synchronized (UiSound.class) {
			last[CONFIRM] = 0;
		}
		play(c, CONFIRM);
	}

	private static void load(Context app) {
		try {
			pool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(new AudioAttributes.Builder()
					.setUsage(AudioAttributes.USAGE_GAME)
					.setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
		} catch (RuntimeException e) {
			pool = null;
			return;
		}
		pool.setOnLoadCompleteListener((p, sampleId, status) -> {
			synchronized (UiSound.class) {
				for (int i = 0; i < ids.length; i++) {
					if (ids[i] != sampleId) continue;
					ready[i] = status == 0;
					if (ready[i] && pending == i) {
						int sid = p.play(sampleId, pendingVolume, pendingVolume, 1, 0, 1f);
						dbg("ui sound " + i + " played (stream " + sid + ", after loading)");
						pending = -1;
					}
				}
			}
		});
		for (int i = 0; i < NAMES.length; i++) {
			@SuppressWarnings("DiscouragedApi")
			int res = app.getResources().getIdentifier("mb_sfx_" + NAMES[i], "raw", app.getPackageName());
			ids[i] = res != 0 ? pool.load(app, res, 1) : 0;
		}
	}

	/**
	 * Gamepad connected / disconnected sounds (main process only, so a game's process does not
	 * play them a second time). Only real gamepads and joysticks count, not the phone's own keys.
	 */
	public static void watchGamepads(Context c) {
		if (!BuildConfig.UI_SOUNDS) return;
		if (padsWatched || c == null) return;
		InputManager im = (InputManager) c.getSystemService(Context.INPUT_SERVICE);
		if (im == null) return;
		padsWatched = true;
		Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
		Set<Integer> pads = new HashSet<>();
		for (int id : im.getInputDeviceIds()) if (isPad(InputDevice.getDevice(id))) pads.add(id);
		im.registerInputDeviceListener(new InputManager.InputDeviceListener() {
			@Override
			public void onInputDeviceAdded(int id) {
				if (isPad(InputDevice.getDevice(id)) && pads.add(id)) play(app, PAD_ON);
			}

			@Override
			public void onInputDeviceRemoved(int id) {
				if (pads.remove(id)) play(app, PAD_OFF);
			}

			@Override
			public void onInputDeviceChanged(int id) {
			}
		}, new Handler(Looper.getMainLooper()));
	}

	private static boolean isPad(InputDevice d) {
		if (d == null || d.isVirtual()) return false;
		int s = d.getSources();
		return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
				|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
	}
}
