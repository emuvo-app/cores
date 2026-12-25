/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import android.content.Context;
import android.util.Log;

import java.io.File;
import app.emuvo.common.BuildConfig;
import app.emuvo.common.Platform;

/**
 * Every core is given to LibretroDroid through libmbgl.so (tools/glshim/mbgl.c):
 * <ul>
 * <li>cores that draw with OpenGL (Dreamcast, GameCube/Wii, PS2, N64): it keeps the core's OpenGL
 * state aside while LibretroDroid draws the picture (without it: black screen on Adreno phones);
 * <li>all cores: its speed guard keeps a game at the fps the core asked for (LibretroDroid ignores
 * a later fps change, e.g. Flycast's PAL games, and follows the screen when it refreshes faster
 * than reported at the start, e.g. 120 Hz phones).
 * </ul>
 */
final class GlShim {
	private static final String TAG = "GlShim";
	private static boolean loaded, failed;

	private GlShim() {
	}

	/** The library LibretroDroid loads as the core: libmbgl.so (corePath when it is missing). */
	static String wrap(Context c, Platform p, String corePath) {
		if (corePath == null) return corePath;
		// extracted, or inside this module's split APK (Play installs): the path dlopen takes
		String shim = app.emuvo.common.CoreLocator.find(c, "libmbgl.so");
		if (shim == null || !load()) return corePath;
		try {
			if (!nativeSetCore(corePath)) return corePath;
			try {
				nativeSetDebug(BuildConfig.DEBUG);
			} catch (UnsatisfiedLinkError e) {
				// an older libmbgl
			}
		} catch (Throwable t) {
			Log.w(TAG, "set core", t);
			return corePath;
		}
		return shim;
	}

	static boolean usesOpenGl(Platform p) {
		return p == Platform.DREAMCAST || p == Platform.GAMECUBE || p == Platform.WII
				|| p == Platform.PS2 || p == Platform.N64 || p == Platform.DOOM3;
	}

	private static synchronized boolean load() {
		if (loaded) return true;
		if (failed) return false;
		try {
			System.loadLibrary("mbgl");
			loaded = true;
		} catch (Throwable t) {
			failed = true;
			Log.w(TAG, "libmbgl", t);
		}
		return loaded;
	}

	private static native boolean nativeSetCore(String path);

	// ---- stream sound (owner, 2026-12-11 23:12): the core's samples copied for the second phone

	/** an {@link app.emuvo.common.StreamHost.AudioSource} over libmbgl's tap; null without it (an older libmbgl) */
	static app.emuvo.common.StreamHost.AudioSource audioSource() {
		if (!loaded) return null;
		try {
			nativeAudioRate();
		} catch (UnsatisfiedLinkError e) {
			return null;
		}
		return new app.emuvo.common.StreamHost.AudioSource() {
			@Override
			public void tap(boolean on) {
				nativeAudioTap(on);
			}

			@Override
			public int rate() {
				return nativeAudioRate();
			}

			@Override
			public int read(short[] stereo) {
				return nativeAudioRead(stereo);
			}
		};
	}

	private static native void nativeAudioTap(boolean on);

	private static native int nativeAudioRate();

	private static native int nativeAudioRead(short[] stereo);

	// ---- «Сетевая игра» in lockstep (owner, 2026-12-11 23:23): both phones run every frame with both players'
	// buttons of that frame (libmbgl), so the two games never drift and nothing jumps

	/** libmbgl can play in lockstep (not an older one) */
	static boolean netLockAvailable() {
		if (!loaded) return false;
		try {
			nativeNetLockState();
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	/**
	 * Starts lockstep before the core's next frame: {@code s} a connected socket (libmbgl takes it; null: the same
	 * connection again, a restart from a new state), this phone's player (0 the game phone, 1 the other phone), the
	 * input delay in frames (the same on both phones), the start's number and the state both phones begin from.
	 */
	static boolean netLockStart(java.net.Socket s, int role, int delay, int epoch, byte[] state) {
		if (!loaded) return false;
		try {
			int fd = -1;
			if (s != null) {
				s.setTcpNoDelay(true);
				fd = android.os.ParcelFileDescriptor.fromSocket(s).detachFd();
			}
			nativeNetLockStart(fd, role, delay, epoch, state);
			return true;
		} catch (Throwable t) {
			Log.w(TAG, "net lock", t);
			return false;
		}
	}

	/** a socket's descriptor for libmbgl (it takes it; once per socket), -1 when it cannot */
	static int netLockFd(java.net.Socket s) {
		try {
			s.setTcpNoDelay(true);
			// (owner, 2026-12-13: the least delay) Wi-Fi's voice queue (DSCP EF): the buttons go before other traffic
			try {
				s.setTrafficClass(0xB8);
			} catch (java.net.SocketException ignored) {
			}
			return android.os.ParcelFileDescriptor.fromSocket(s).detachFd();
		} catch (Throwable t) {
			Log.w(TAG, "net lock fd", t);
			return -1;
		}
	}

	/**
	 * (owner, 2026-12-13) Lockstep of up to 8 phones: {@code fds} the connection to each phone by its number (the game
	 * phone: every other phone's, -1 for none; another phone: the game phone's at 0; null: the same connections, a
	 * restart from a new state), this phone's number (0 the game phone), each port's phone (-1 nobody's), the delay,
	 * the start's number and the state all phones begin from.
	 */
	static boolean netLockStartMany(int[] fds, int me, byte[] owners, int delay, int epoch, byte[] state) {
		if (!loaded) return false;
		try {
			nativeNetLockStartMany(fds, me, owners, delay, epoch, state);
			return true;
		} catch (Throwable t) {
			Log.w(TAG, "net lock", t);
			return false;
		}
	}

	/** a direct link to another phone (not the game phone) while lockstep runs: its buttons come without a detour */
	static boolean netLockLink(int phone, java.net.Socket s) {
		if (!loaded) return false;
		int fd = netLockFd(s);
		if (fd < 0) return false;
		try {
			nativeNetLockLink(phone, fd);
			return true;
		} catch (Throwable t) {
			Log.w(TAG, "net lock link", t);
			return false;
		}
	}

	/** the game paused (its menu, the other phone's menu): frames left out at once, never waited for */
	static void netLockHold(boolean hold) {
		try {
			if (loaded) nativeNetLockHold(hold);
		} catch (Throwable ignored) {
		}
	}

	static void netLockStop() {
		try {
			if (loaded) nativeNetLockStop();
		} catch (Throwable ignored) {
		}
	}

	/** 0 off, 1 on, 2 the phones differ, 3 the other phone is gone, -1 not available */
	static int netLockState() {
		try {
			return loaded ? nativeNetLockState() : -1;
		} catch (Throwable t) {
			return -1;
		}
	}

	private static native void nativeNetLockStart(int fd, int role, int delay, int epoch, byte[] state);

	private static native void nativeNetLockStartMany(int[] fds, int me, byte[] owners, int delay, int epoch, byte[] state);

	private static native void nativeNetLockLink(int phone, int fd);

	private static native void nativeNetLockHold(boolean hold);

	private static native void nativeNetLockStop();

	private static native int nativeNetLockState();

	/**
	 * Consoles linked together (DS wireless in melonDS DS, the GBA link cable in gpSP): the core's
	 * packets over this connected socket (libmbgl takes its descriptor); {@code id} 0 = host, 1 = guest.
	 */
	static boolean linkStart(java.net.Socket s, int id) {
		if (!loaded) return false;
		try {
			s.setTcpNoDelay(true);
			int fd = android.os.ParcelFileDescriptor.fromSocket(s).detachFd();
			nativeLinkStart(fd, id);
			return true;
		} catch (Throwable t) {
			Log.w(TAG, "link", t);
			return false;
		}
	}

	static void linkStop() {
		try {
			if (loaded) nativeLinkStop();
		} catch (Throwable ignored) {
		}
	}

	/** 0 off, 1 on, 2 ended, -1 the core cannot link consoles (or an older libmbgl) */
	static int linkState() {
		try {
			return loaded ? nativeLinkState() : -1;
		} catch (Throwable t) {
			return -1;
		}
	}

	/**
	 * (owner, 2026-12-13: as many consoles as the original links) the link of more phones: the host ({@code id} 0) gives
	 * each guest's socket (guest i plays console i+1), a guest (its console number) the host's. False: an older libmbgl.
	 */
	static boolean linkStartMany(int[] fds, int id) {
		try {
			if (!loaded) return false;
			nativeLinkStartMany(fds, id);
			return true;
		} catch (Throwable t) {
			return false;
		}
	}

	/**
	 * Players 5–8 (owner, 2026-12-13: PS1 with two Multitaps 8, SNES 5): LibretroDroid 0.14 keeps 4 ports, so a port's
	 * buttons (RetroPad bits) and sticks (-32767..32767) go to libmbgl, which answers the core for ports 4–7.
	 */
	static void extraPad(int port, int buttons, int lx, int ly, int rx, int ry) {
		try {
			if (loaded) nativeExtraPad(port, buttons, lx, ly, rx, ry);
		} catch (Throwable ignored) {
			// an older libmbgl: players 5–8 have no say
		}
	}

	private static native void nativeLinkStart(int fd, int id);

	private static native void nativeLinkStartMany(int[] fds, int id);

	private static native void nativeExtraPad(int port, int buttons, int lx, int ly, int rx, int ry);

	private static native void nativeLinkStop();

	private static native int nativeLinkState();

	/**
	 * The console's screen format, volume and speed (Settings → Emulators → a console; owner's brief
	 * 2026-11-29), set before the game loads: {@code aspect} > 0 is the picture's aspect given to
	 * LibretroDroid («На весь экран»: the screen's), {@code volume} 0..100, {@code speed} percent.
	 * False when this libmbgl cannot (an older one): the game runs as before.
	 */
	static boolean setPlay(float aspect, int volume, int speed) {
		try {
			if (!loaded) return false;
			nativeSetPlay(aspect, volume / 100f, speed / 100f);
			return true;
		} catch (Throwable t) {
			Log.w(TAG, "play", t);
			return false;
		}
	}

	/**
	 * The picture's aspect while the game runs: > 0 that aspect, 0 the core's, -1 square pixels.
	 * LibretroDroid takes it at the next frame (libmbgl tells it the core's geometry again).
	 */
	static void setAspect(float aspect) {
		try {
			if (loaded) nativeSetAspect(aspect);
		} catch (Throwable ignored) {
		}
	}

	/** {base width, base height, aspect given to LibretroDroid} of the running core; null if unknown. */
	@androidx.annotation.Nullable
	static float[] geometry() {
		try {
			float[] g = loaded ? nativeGeometry() : null;
			return g != null && g.length == 3 && g[0] > 0 && g[1] > 0 ? g : null;
		} catch (Throwable t) {
			return null;
		}
	}

	private static native void nativeSetAspect(float aspect);

	private static native float[] nativeGeometry();

	/** The game volume while it runs (0..100). */
	static void setVolume(int volume) {
		try {
			if (loaded) nativeSetVolume(volume / 100f);
		} catch (Throwable ignored) {
		}
	}

	/** Core runs per screen frame the app asks for (fast-forward, game speed above 100 %). */
	static void setRunSpeed(float mult) {
		try {
			if (loaded) nativeSetRunSpeed(mult);
		} catch (Throwable ignored) {
		}
	}

	private static native void nativeSetRunSpeed(float mult);

	private static native void nativeSetPlay(float aspect, float gain, float speed);

	private static native void nativeSetVolume(float gain);

	private static native String nativeOptionDefs();

	/**
	 * The core's option keys and names as it announced them (C+D completion): key / name pairs, or null when
	 * libmbgl is not loaded. Used instead of LibretroDroid's getVariables() on Android 6 / 7, where that call
	 * overflows the JNI local-reference table with a core of many options.
	 */
	static String[][] optionDefs() {
		try {
			String all = nativeOptionDefs();
			if (all == null || all.isEmpty()) return null;
			String[] lines = all.split("\n");
			String[][] out = new String[2][lines.length];
			for (int i = 0; i < lines.length; i++) {
				int t = lines[i].indexOf('\t');
				out[0][i] = t < 0 ? lines[i] : lines[i].substring(0, t);
				out[1][i] = t < 0 ? "" : lines[i].substring(t + 1).trim();
			}
			return out;
		} catch (Throwable t) {
			return null;
		}
	}

	/** Debug builds: the picture size / level log of libmbgl (MBTEST "glshim: picture ..."). */
	private static native void nativeSetDebug(boolean on);

	// ---- package C+D: keyboard and mouse of home computers (LibretroDroid 0.14 has neither)

	/** A key of the on-screen keyboard: libretro RETROK_* code, its character (0: none), RETROKMOD_* held. */
	static void key(int retrok, boolean down, int character, int mods) {
		try {
			if (loaded) nativeKey(retrok, down, character, mods);
		} catch (Throwable ignored) {
		}
	}

	/** The virtual mouse: movement in core pixels since the last call, buttons held (1 left, 2 right, 4 middle). */
	static void mouse(int dx, int dy, int buttons) {
		try {
			if (loaded) nativeMouse(dx, dy, buttons);
		} catch (Throwable ignored) {
		}
	}

	/** Every key and mouse button let go (keyboard closed, game paused or left). */
	static void keysUp() {
		try {
			if (loaded) nativeKeysUp();
		} catch (Throwable ignored) {
		}
	}

	private static native void nativeKey(int code, boolean down, int ch, int mods);

	private static native void nativeMouse(int dx, int dy, int buttons);

	private static native void nativeKeysUp();
}
