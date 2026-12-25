/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.util.Log;
import android.view.Display;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * (owner 2026-12-19 23:37: with the phone's screen on the TV over Wi-Fi, the sound only from the TV) a game screen whose
 * picture is on the app's own TV display ({@link StreamHost#OWN_DISPLAY_NAME}) sends its engine's samples, through its
 * process's StreamHost service, to the library's process on this phone (127.0.0.1); that one sends them to the TV
 * with the picture ({@link #SOURCE}). The phone is muted while it runs. Engines without their own samples keep their
 * sound on the phone.
 */
public final class AudioRelay {
	private static final String TAG = "MBTEST";
	static final int PORT = 8768;
	private static volatile ServerSocket server;
	private static final Object lock = new Object();
	/** the latest samples (interleaved stereo), as a ring */
	private static final short[] ring = new short[48000 * 2];
	private static int head, tail;
	private static volatile int rate;

	private AudioRelay() {
	}

	/** the sound the library's process streams to the TV */
	static final StreamHost.AudioSource SOURCE = new StreamHost.AudioSource() {
		@Override
		public void tap(boolean on) {
		}

		@Override
		public int rate() {
			return rate;
		}

		@Override
		public int read(short[] stereo) {
			synchronized (lock) {
				int avail = (head - tail + ring.length) % ring.length;
				int n = Math.min(avail, stereo.length) & ~1;
				for (int i = 0; i < n; i++) {
					stereo[i] = ring[tail];
					tail = (tail + 1) % ring.length;
				}
				return n / 2;
			}
		}
	};

	/** (the library's process, its TV stream on) the game screens' sound comes in here */
	static void listen(Context c) {
		close();
		try {
			ServerSocket ss = new ServerSocket(PORT, 2, InetAddress.getByName("127.0.0.1"));
			server = ss;
			Thread t = new Thread(() -> {
				while (!ss.isClosed()) {
					try {
						Socket s = ss.accept();
						Thread r = new Thread(() -> take(s), "EmuvoSoundIn");
						r.setDaemon(true);
						r.start();
					} catch (IOException e) {
						break;
					}
				}
			}, "EmuvoSoundServer");
			t.setDaemon(true);
			t.start();
		} catch (IOException e) {
			Log.w(TAG, "sound relay: no server", e);
		}
	}

	private static void take(Socket s) {
		Log.d(TAG, "sound relay: a game's sound to the TV");
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 32768))) {
			while (true) {
				int r = in.readInt(), n = in.readInt();
				if (n <= 0 || n > 65536) break;
				rate = r;
				synchronized (lock) {
					for (int i = 0; i < n * 2; i++) {
						ring[head] = Short.reverseBytes(in.readShort());
						head = (head + 1) % ring.length;
						if (head == tail) tail = (tail + 2) % ring.length; // full: the oldest goes
					}
				}
			}
		} catch (IOException e) {
			Log.d(TAG, "sound relay: game sound ended");
		}
		synchronized (lock) {
			head = tail = 0;
		}
	}

	static void close() {
		ServerSocket ss = server;
		server = null;
		if (ss != null) try {
			ss.close();
		} catch (IOException ignored) {
		}
	}

	/** (a game screen) its picture went to {@code d}: on the app's own TV display, its sound goes to the TV too */
	public static void start(Activity a, Display d) {
		if (d == null || !StreamHost.OWN_DISPLAY_NAME.equals(d.getName())) return;
		Class<?> c = serviceOfThisProcess(a);
		if (c == null) {
			Log.d(TAG, "sound relay: no stream service in this game's process — the phone keeps its sound");
			return;
		}
		try {
			a.startService(new Intent(a, c).putExtra(StreamHost.EXTRA_AUDIO_RELAY, true));
		} catch (RuntimeException e) {
			Log.w(TAG, "sound relay: start", e);
		}
	}

	/** the game screen closes or its picture comes back to the phone */
	public static void stop(Activity a) {
		Class<?> c = serviceOfThisProcess(a);
		if (c != null) try {
			a.stopService(new Intent(a, c));
		} catch (RuntimeException ignored) {
		}
	}

	/**
	 * (owner 2026-12-22 «кейбіреулерінде дауыс шықпайды») StreamHost mutes Android's music stream while a game's sound
	 * goes to the TV and unmutes it when that ends. Several engines end their process at once when the game closes
	 * (N64, PS2, Arcade, Vita, Dolphin: killProcess), so the unmute could never run: every game, every app silent until
	 * a volume key. The mute is marked in a file (with the process that set it) before it is set, removed after the unmute.
	 */
	private static final String MUTE_MARK = "mb_relay_muted";

	static void markMuted(Context c, boolean on) {
		java.io.File f = new java.io.File(c.getFilesDir(), MUTE_MARK);
		try {
			if (!on) {
				//noinspection ResultOfMethodCallIgnored
				f.delete();
				return;
			}
			try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) {
				o.write(String.valueOf(android.os.Process.myPid()).getBytes());
			}
		} catch (IOException | RuntimeException e) {
			Log.w(TAG, "sound relay: mute mark", e);
		}
	}

	/** (the library, on resume) a mute left by a game process that ended while relaying is undone */
	public static void undoLeftMute(Context c) {
		java.io.File f = new java.io.File(c.getFilesDir(), MUTE_MARK);
		if (!f.exists()) return;
		String pid = "";
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			byte[] b = new byte[16];
			int n = in.read(b);
			if (n > 0) pid = new String(b, 0, n).trim();
		} catch (IOException | RuntimeException ignored) {
		}
		// the process that muted is still relaying (its game on the TV): its own unmute comes when it ends
		if (!pid.isEmpty() && new java.io.File("/proc/" + pid).exists()) return;
		AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
		if (am != null) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
		//noinspection ResultOfMethodCallIgnored
		f.delete();
		Log.d(TAG, "sound relay: the phone's sound unmuted again (a game process ended while relaying, pid " + pid + ")");
	}

	/** this process's StreamHost service (each engine declares one in its own process) */
	private static Class<?> serviceOfThisProcess(Context c) {
		try {
			String proc = processName(c);
			PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_SERVICES);
			if (pi.services == null) return null;
			for (ServiceInfo si : pi.services) {
				if (proc != null && !proc.equals(si.processName)) continue;
				try {
					Class<?> k = Class.forName(si.name);
					if (StreamHost.class.isAssignableFrom(k)) return k;
				} catch (ClassNotFoundException | LinkageError ignored) {
				}
			}
		} catch (PackageManager.NameNotFoundException | RuntimeException e) {
			return null;
		}
		return null;
	}

	private static String processName(Context c) {
		if (android.os.Build.VERSION.SDK_INT >= 28) return android.app.Application.getProcessName();
		ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
		if (am != null && am.getRunningAppProcesses() != null) {
			int me = android.os.Process.myPid();
			for (ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) if (p.pid == me) return p.processName;
		}
		return null;
	}
}
