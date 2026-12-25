/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Two phones playing a PSP game together over Wi-Fi or one phone's hotspot (owner, 2026-11-29,
 * mode 4): PSP «ad-hoc» as PPSSPP does it. One phone runs PPSSPP's own ad-hoc server (built in:
 * EnableAdhocServer, the server «localhost»), the other connects to it by its address; then the
 * game's own multiplayer menu finds the other player. The choice is kept in files/psp-adhoc.txt
 * ("host", "join ADDRESS" or nothing) and written into ppsspp.ini when the game starts
 * (PspSettings.apply), so it counts from the next start. The game phone is found on the network by
 * its NSD name ({@link #SERVICE_TYPE}).
 */
public final class PspAdhoc {
	public static final String SERVICE_TYPE = "_emuvo-psp._tcp.";
	/** PPSSPP's ad-hoc server port (Core/HLE/proAdhocServer.h SERVER_PORT) */
	public static final int SERVER_PORT = 27312;
	public static final int OFF = 0, HOST = 1, JOIN = 2;

	private PspAdhoc() {
	}

	private static File file(Context c) {
		return new File(c.getApplicationContext().getFilesDir(), "psp-adhoc.txt");
	}

	public static int mode(Context c) {
		String s = read(c);
		if (s.startsWith("host")) return HOST;
		if (s.startsWith("join ")) return JOIN;
		return OFF;
	}

	/** the other phone's address (JOIN), or null */
	public static String server(Context c) {
		String s = read(c);
		return s.startsWith("join ") ? s.substring(5).trim() : null;
	}

	public static void setHost(Context c) {
		write(c, "host");
	}

	public static void setJoin(Context c, String address) {
		write(c, "join " + address.trim());
	}

	/**
	 * A new start of a PSP game from the library (owner, 2026-12-13 21:32): on Wi-Fi the phone is its own ad-hoc server
	 * until another phone with the same game is found (MbPspActivity then joins the one with the smallest address);
	 * without Wi-Fi the game plays alone. A start again in place (joining, serving) keeps the choice.
	 */
	public static void freshStart(Context c) {
		if (localAddress() != null) setHost(c);
		else setOff(c);
	}

	public static void setOff(Context c) {
		//noinspection ResultOfMethodCallIgnored
		file(c).delete();
	}

	/**
	 * The ppsspp.ini Network keys for the choice: {section, key, value}; a null value removes the
	 * key (PPSSPP's default: no Wi-Fi play).
	 */
	public static String[][] iniValues(Context c) {
		int m = mode(c);
		// the host joins its own server by its Wi-Fi address: with «localhost» PPSSPP binds the
		// game's sockets to 127.0.0.1 (several copies on one PC), so the other phone never sees the
		// room (owner's two phones, 2026-12-12). No Wi-Fi address: localhost as before.
		String own = m == HOST ? localAddress() : null;
		String server = m == HOST ? (own != null ? own : "localhost") : m == JOIN ? server(c) : null;
		return new String[][]{
				{"Network", "EnableWlan", m == OFF ? null : "True"},
				{"Network", "EnableAdhocServer", m == HOST ? "True" : null},
				{"Network", "proAdhocServer", server},
		};
	}

	/**
	 * Puts {@link #iniValues} into PPSSPP's ppsspp.ini (only the [Network] keys; every other line
	 * stays as it is). Used by the PSP screen before its engine starts, so an in-place restart of
	 * the game sees a new choice. Returns true when the file was changed.
	 */
	public static boolean applyToIni(Context c, File ini) {
		String[][] values = iniValues(c);
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (ini.isFile()) {
			String t = LanPair.readText(ini);
			if (t == null) return false;
			for (String l : t.split("\r?\n", -1)) lines.add(l);
			if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
		} else if (mode(c) == OFF) {
			return false; // nothing to write; PPSSPP's defaults are «off»
		}
		java.util.List<String> before = new java.util.ArrayList<>(lines);
		for (String[] v : values) {
			int start = -1, end = lines.size();
			for (int i = 0; i < lines.size(); i++) {
				String l = lines.get(i).trim();
				if (l.startsWith("[") && l.endsWith("]")) {
					if (start >= 0) {
						end = i;
						break;
					}
					if (l.equalsIgnoreCase("[" + v[0] + "]")) start = i;
				}
			}
			int at = -1;
			if (start >= 0) {
				for (int i = start + 1; i < end; i++) {
					String l = lines.get(i);
					int eq = l.indexOf('=');
					if (eq > 0 && l.substring(0, eq).trim().equalsIgnoreCase(v[1])) {
						at = i;
						break;
					}
				}
			}
			if (v[2] == null) {
				if (at >= 0) lines.remove(at);
				continue;
			}
			String line = v[1] + " = " + v[2];
			if (at >= 0) {
				lines.set(at, line);
			} else if (start >= 0) {
				lines.add(start + 1, line);
			} else {
				lines.add("[" + v[0] + "]");
				lines.add(line);
			}
		}
		if (lines.equals(before)) return false;
		StringBuilder sb = new StringBuilder();
		for (String l : lines) sb.append(l).append('\n');
		File tmp = new File(ini.getPath() + ".adhoc.tmp");
		try (FileOutputStream out = new FileOutputStream(tmp)) {
			out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			return false;
		}
		if (!tmp.renameTo(ini)) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			return false;
		}
		return true;
	}

	/** this phone's address on the Wi-Fi or its own hotspot (what the other phone types), or null */
	public static String localAddress() {
		String wifi = null, hotspot = null, other = null;
		try {
			for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
				if (!ni.isUp() || ni.isLoopback()) continue;
				String n = ni.getName().toLowerCase(java.util.Locale.ROOT);
				for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
					if (!(a instanceof java.net.Inet4Address) || a.isLoopbackAddress()) continue;
					String ip = a.getHostAddress();
					if (n.startsWith("wlan")) {
						if (wifi == null) wifi = ip;
					} else if (n.startsWith("ap") || n.startsWith("swlan") || n.contains("softap") || n.startsWith("rndis")) {
						if (hotspot == null) hotspot = ip;
					} else if (a.isSiteLocalAddress() && !n.startsWith("rmnet") && !n.startsWith("ccmni")) {
						if (other == null) other = ip;
					}
				}
			}
		} catch (Exception ignored) {
		}
		return wifi != null ? wifi : hotspot != null ? hotspot : other;
	}

	private static String read(Context c) {
		// no java.nio.file here: Android 6 and 7 have none (every PSP start reads this)
		String t = file(c).isFile() ? LanPair.readText(file(c)) : null;
		return t != null ? t : "";
	}

	private static void write(Context c, String s) {
		try (FileOutputStream out = new FileOutputStream(file(c))) {
			out.write(s.getBytes(StandardCharsets.UTF_8));
		} catch (IOException ignored) {
		}
	}
}
