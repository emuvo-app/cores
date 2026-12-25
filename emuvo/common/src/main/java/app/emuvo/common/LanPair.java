/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Two phones find out each other's address before an engine's own netplay starts (Flycast's GGPO
 * needs the other phone's address on both sides): the host waits on a TCP port, the guest
 * connects with "EMUVO-PAIR platform key name"; "OK name" back when the key (the game file's
 * size) is the same, "NO" otherwise. One guest, then the socket closes.
 */
public final class LanPair {
	private static final String TAG = "MBTEST";
	public static final String MAGIC = "EMUVO-PAIR";

	public interface Paired {
		/** on the main thread: the other phone's address and name */
		void onPaired(String address, String name);

		/** on the main thread: "other file", "failed" or "timeout" */
		void onFailed(String why);
	}

	private final Handler main = new Handler(Looper.getMainLooper());
	private volatile ServerSocket server;
	private volatile boolean closed;

	/** Host: waits (up to 10 minutes) for one guest of the same game. */
	public static LanPair host(int port, String platform, String key, String name, Paired p) {
		LanPair l = new LanPair();
		Thread t = new Thread(() -> l.serve(port, platform, key, name, p), "EmuvoPairHost");
		t.setDaemon(true);
		t.start();
		return l;
	}

	/** Guest: connects to the host. */
	public static LanPair join(String host, int port, String platform, String key, String name, Paired p) {
		LanPair l = new LanPair();
		Thread t = new Thread(() -> l.connect(host, port, platform, key, name, p), "EmuvoPairJoin");
		t.setDaemon(true);
		t.start();
		return l;
	}

	public void close() {
		closed = true;
		ServerSocket s = server;
		if (s != null) {
			try {
				s.close();
			} catch (IOException ignored) {
			}
		}
	}

	private void serve(int port, String platform, String key, String name, Paired p) {
		try (ServerSocket ss = new ServerSocket()) {
			ss.setReuseAddress(true);
			ss.bind(new InetSocketAddress(port));
			ss.setSoTimeout(10 * 60 * 1000);
			server = ss;
			Log.d(TAG, "pair: waiting on " + port);
			while (!closed) {
				try (Socket s = ss.accept()) {
					s.setSoTimeout(5000);
					String line = readLine(s.getInputStream());
					String[] a = line == null ? new String[0] : line.split(" ", 4);
					OutputStream out = s.getOutputStream();
					if (a.length < 3 || !MAGIC.equals(a[0]) || !platform.equals(a[1])) {
						out.write("NO\n".getBytes(StandardCharsets.UTF_8));
						continue;
					}
					if (!key.equals(a[2])) {
						out.write("NO other-file\n".getBytes(StandardCharsets.UTF_8));
						out.flush();
						Log.d(TAG, "pair: other file " + a[2] + " vs " + key);
						main.post(() -> p.onFailed("other file"));
						continue;
					}
					out.write(("OK " + clean(name) + "\n").getBytes(StandardCharsets.UTF_8));
					out.flush();
					String peer = s.getInetAddress().getHostAddress();
					String peerName = a.length > 3 ? clean(a[3]) : peer;
					Log.d(TAG, "pair: guest " + peer + " " + peerName);
					main.post(() -> p.onPaired(peer, peerName));
					return;
				} catch (java.net.SocketTimeoutException e) {
					if (!closed) main.post(() -> p.onFailed("timeout"));
					return;
				}
			}
		} catch (IOException e) {
			Log.d(TAG, "pair: host " + e);
			if (!closed) main.post(() -> p.onFailed("failed"));
		}
	}

	private void connect(String host, int port, String platform, String key, String name, Paired p) {
		try (Socket s = new Socket()) {
			s.connect(new InetSocketAddress(host, port), 6000);
			s.setSoTimeout(6000);
			s.getOutputStream().write((MAGIC + " " + platform + " " + key + " " + clean(name) + "\n").getBytes(StandardCharsets.UTF_8));
			s.getOutputStream().flush();
			String line = readLine(s.getInputStream());
			Log.d(TAG, "pair: host says " + line);
			if (line != null && line.startsWith("OK")) {
				String peerName = line.length() > 3 ? line.substring(3) : host;
				main.post(() -> p.onPaired(host, peerName));
			} else {
				String why = line != null && line.contains("other-file") ? "other file" : "failed";
				main.post(() -> p.onFailed(why));
			}
		} catch (IOException e) {
			Log.d(TAG, "pair: join " + e);
			main.post(() -> p.onFailed("failed"));
		}
	}

	/** The pairing key of a game file (path or content URI): its size in bytes, "0" when unknown. */
	public static String fileKey(android.content.Context c, String pathOrUri) {
		if (pathOrUri == null) return "0";
		try {
			if (pathOrUri.startsWith("content:")) {
				try (android.content.res.AssetFileDescriptor fd = c.getContentResolver()
						.openAssetFileDescriptor(android.net.Uri.parse(pathOrUri), "r")) {
					return fd == null ? "0" : String.valueOf(fd.getLength());
				}
			}
			return String.valueOf(new java.io.File(pathOrUri).length());
		} catch (Exception e) {
			return "0";
		}
	}

	/** A small text file's content, trimmed; null when it cannot be read (no java.nio.file: Android 6). */
	public static String readText(java.io.File f) {
		try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
			ByteArrayOutputStream b = new ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			for (int n; (n = in.read(buf)) > 0; ) {
				b.write(buf, 0, n);
				if (b.size() > 1 << 20) break;
			}
			return b.toString(StandardCharsets.UTF_8.name()).trim();
		} catch (IOException e) {
			return null;
		}
	}

	private static String clean(String s) {
		return s == null ? "" : s.replaceAll("[\\p{Cntrl}]", "").trim();
	}

	private static String readLine(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int c;
		while ((c = in.read()) >= 0 && c != '\n') {
			if (b.size() > 512) return null;
			b.write(c);
		}
		if (c < 0 && b.size() == 0) return null;
		return b.toString(StandardCharsets.UTF_8.name()).trim();
	}
}
