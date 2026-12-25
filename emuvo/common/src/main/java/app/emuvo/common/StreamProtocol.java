/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The screen stream between two phones (StreamHost → StreamGuestActivity), over TCP:
 * viewer: "EMUVO1 PIN NAME\n"; game phone: "OK platform padPort padKey width height title\n" or
 * "NO\n"; then frames, each: int length, long time (µs), byte flags, the bytes (H.264 Annex B; the
 * codec's setup with FLAG_CONFIG, a key frame with FLAG_KEY; FLAG_INFO: a text line such as
 * "crop l t r b", the game's picture on the screen as fractions; "wii MODE", the game phone's Wii
 * controller). A game phone without a gamepad server (padPort 0: every engine but libretro) takes
 * the viewer's buttons on the same socket, one text line each: "k CODE 1|0" (a RetroPad key code of
 * GamepadView), "s X Y" / "r X Y" (left / right stick, -1..1, y positive = down).
 */
public final class StreamProtocol {
	public static final String MAGIC = "EMUVO1";
	public static final String SERVICE_TYPE = "_emuvo._tcp.";
	public static final int VIDEO_PORT = 8766;
	public static final int FLAG_CONFIG = 1, FLAG_KEY = 2, FLAG_INFO = 4;
	/**
	 * (owner, 2026-12-11 23:12) the game's sound: 16-bit stereo samples, interleaved, little-endian; its rate in an
	 * INFO line "audio RATE" first. Sent only to a viewer that asked with the line "audio" (older viewers get none).
	 */
	public static final int FLAG_AUDIO = 8;
	/** (owner, 2026-12-11 23:04: as little delay as possible) a smaller picture is quicker to encode, send and decode */
	public static final int MAX_SIDE = 960;
	public static final int BITRATE = 5_000_000;
	/** frames waiting for a slow network before the rest is dropped up to the next key frame */
	public static final int MAX_QUEUE = 2; // (owner, 2026-12-13: as little delay as possible: a slow network waits less)

	/**
	 * Wi-Fi kept awake and quick while a stream runs (its power saving holds packets back by up to a few hundred
	 * ms). Only when the app may (WAKE_LOCK); null otherwise. Released by the caller.
	 */
	public static android.net.wifi.WifiManager.WifiLock wifiLock(android.content.Context c) {
		try {
			if (c.checkSelfPermission(android.Manifest.permission.WAKE_LOCK) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null;
			android.net.wifi.WifiManager w = (android.net.wifi.WifiManager) c.getApplicationContext().getSystemService(android.content.Context.WIFI_SERVICE);
			if (w == null) return null;
			int mode = android.os.Build.VERSION.SDK_INT >= 29 ? android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
					: android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF;
			android.net.wifi.WifiManager.WifiLock l = w.createWifiLock(mode, "emuvo:stream");
			l.setReferenceCounted(false);
			l.acquire();
			return l;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private StreamProtocol() {
	}

	public static String readLine(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int c;
		while ((c = in.read()) >= 0 && c != '\n') {
			if (b.size() > 1024) return null;
			b.write(c);
		}
		if (c < 0 && b.size() == 0) return null;
		return b.toString(StandardCharsets.UTF_8.name()).trim();
	}
}
