/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The gathering of the phones of a netplay game before it starts (N64, ARMSX2, Arcade: Emuvo's lockstep frontend;
 * owner, 2026-12-13: as many phones as the game has players). The host waits on the network for the guests — each
 * with the same game file — and starts once all players are in, or a while after the last one came; each guest learns
 * its player and how many play. android.* only (the engines' processes).
 *
 * Lines: guest → "TAG KEY", host → "TAG KEY" (the same file), then host → "START PLAYERS PORT ADDRESSES" when the
 * game starts (ADDRESSES: each player's address, comma separated, the host's empty — a guest knows it — for the engines
 * whose phones talk to each other directly: Flycast's GGPO).
 */
public final class NetLobby {
	/** how long the host waits for the first guest */
	public static final long FIRST_MS = 180_000;
	/** after a guest came: how long the host waits for one more before starting */
	public static final long MORE_MS = 15_000;
	/** how long a guest tries to reach the host */
	public static final long GUEST_MS = 60_000;

	/** the phones of the game: sockets (host: each guest's, in port order; guest: the host's), this phone's player */
	public static final class Result {
		public final Socket[] sockets;
		public final int localPort, players;
		public final List<String> peers;
		/** each player's address (index = player; this phone's own: as the others see it, or empty) */
		public final String[] addresses;

		Result(Socket[] sockets, int localPort, int players, List<String> peers, String[] addresses) {
			this.sockets = sockets;
			this.localPort = localPort;
			this.players = players;
			this.peers = peers;
			this.addresses = addresses;
		}
	}

	/** told on the lobby's thread */
	public interface Events {
		/** a guest came (host): its address, the players now */
		void onJoined(String peer, int players);

		/** the other phone has another game file */
		void onOtherFile();

		/** the gathering ends (stop waiting): checked between tries */
		boolean leaving();
	}

	/** a phone's hello comes at once; the others wait meanwhile */
	private static final int HELLO_MS = 5000;

	private NetLobby() {
	}

	/**
	 * Host: waits on {@code port} for guests with the same file ({@code tag key}), up to {@code max} players with this
	 * phone. Null when nobody came (the game runs alone).
	 */
	public static Result host(int port, String tag, String key, int max, Events ev) throws IOException {
		List<Socket> guests = new ArrayList<>();
		List<String> peers = new ArrayList<>();
		try (ServerSocket ss = new ServerSocket()) {
			ss.setReuseAddress(true);
			ss.bind(new InetSocketAddress(port));
			ss.setSoTimeout(1000);
			long until = SystemClock.uptimeMillis() + FIRST_MS;
			while (!ev.leaving() && guests.size() + 1 < max && SystemClock.uptimeMillis() < until) {
				if (dropLeft(guests, peers) && guests.isEmpty()) until = SystemClock.uptimeMillis() + FIRST_MS;
				Socket s;
				try {
					s = ss.accept();
				} catch (SocketTimeoutException e) {
					continue;
				}
				String other;
				try {
					s.setTcpNoDelay(true);
					s.setSoTimeout(HELLO_MS);
					other = readLine(s.getInputStream());
					s.getOutputStream().write((tag + " " + key + "\n").getBytes(StandardCharsets.UTF_8));
					s.getOutputStream().flush();
				} catch (IOException e) {
					// NET-004: one connection that says nothing or breaks off (a phone that gave up, another device of
					// the Wi-Fi) ended the gathering for everybody
					close(s);
					continue;
				}
				if (!(tag + " " + key).equals(other)) {
					if (other != null && other.startsWith(tag + " ")) ev.onOtherFile();
					close(s);
					continue;
				}
				guests.add(s);
				String peer = s.getInetAddress().getHostAddress();
				peers.add(peer);
				ev.onJoined(peer, guests.size() + 1);
				// one more may come a while yet
				until = SystemClock.uptimeMillis() + MORE_MS;
			}
		} catch (IOException | RuntimeException e) {
			for (Socket s : guests) close(s);
			throw e;
		}
		dropLeft(guests, peers);
		if (guests.isEmpty()) return null;
		int players = guests.size() + 1;
		String[] addresses = new String[players];
		addresses[0] = "";
		for (int i = 0; i < guests.size(); i++) addresses[i + 1] = peers.get(i);
		String list = android.text.TextUtils.join(",", addresses);
		try {
			for (int i = 0; i < guests.size(); i++) {
				Socket s = guests.get(i);
				s.getOutputStream().write(("START " + players + " " + (i + 1) + " " + list + "\n").getBytes(StandardCharsets.UTF_8));
				s.getOutputStream().flush();
				s.setSoTimeout(0);
			}
		} catch (IOException e) {
			for (Socket s : guests) close(s);
			throw e;
		}
		return new Result(guests.toArray(new Socket[0]), 0, players, peers, addresses);
	}

	/**
	 * Guest: reaches the host at {@code address}, checks the file, waits for the start (the host may wait for more
	 * phones). Null when the host has another file; an IOException when it was not reached.
	 */
	public static Result join(String address, int port, String tag, String key, Events ev) throws IOException, InterruptedException {
		long until = SystemClock.uptimeMillis() + GUEST_MS;
		while (!ev.leaving() && SystemClock.uptimeMillis() < until) {
			Socket s = new Socket();
			try {
				s.connect(new InetSocketAddress(address, port), 3000);
			} catch (IOException e) {
				s.close();
				Thread.sleep(1000);
				continue;
			}
			s.setTcpNoDelay(true);
			s.setSoTimeout(10_000);
			s.getOutputStream().write((tag + " " + key + "\n").getBytes(StandardCharsets.UTF_8));
			s.getOutputStream().flush();
			String other;
			try {
				other = readLine(s.getInputStream());
			} catch (IOException e) {
				other = null;
			}
			if (other == null || other.isEmpty()) {
				// nothing answered (the host's game was not listening yet): again
				s.close();
				Thread.sleep(1000);
				continue;
			}
			if (!other.equals(tag + " " + key)) {
				ev.onOtherFile();
				s.close();
				return null;
			}
			// the start: the host may wait for more phones (MORE_MS after each)
			s.setSoTimeout((int) (FIRST_MS + MORE_MS));
			String start = readLine(s.getInputStream());
			String[] p = start != null ? start.split(" ") : new String[0];
			if (p.length < 3 || !"START".equals(p[0])) {
				s.close();
				throw new IOException("no start (" + start + ")");
			}
			int players = Integer.parseInt(p[1]), me = Integer.parseInt(p[2]);
			s.setSoTimeout(0);
			String hostAddress = s.getInetAddress().getHostAddress();
			List<String> peers = new ArrayList<>();
			peers.add(hostAddress);
			String[] addresses = new String[players];
			String[] given = p.length > 3 ? p[3].split(",", -1) : new String[0];
			for (int i = 0; i < players; i++) addresses[i] = i < given.length ? given[i] : "";
			addresses[0] = hostAddress; // (the host's: the address this phone reached it at)
			return new Result(new Socket[]{s}, me, players, peers, addresses);
		}
		throw new IOException("the host was not reached");
	}

	/** NET-004: the phones that left while the host waited for more go from the list (a game with nobody there waits for ever) */
	private static boolean dropLeft(List<Socket> guests, List<String> peers) {
		boolean any = false;
		for (int i = guests.size() - 1; i >= 0; i--) {
			if (!left(guests.get(i))) continue;
			close(guests.get(i));
			guests.remove(i);
			peers.remove(i);
			any = true;
		}
		return any;
	}

	/** a guest sends nothing between its hello and the start: only the end of its connection can be read here */
	private static boolean left(Socket s) {
		try {
			s.setSoTimeout(1);
			return s.getInputStream().read() < 0;
		} catch (SocketTimeoutException e) {
			return false;
		} catch (IOException e) {
			return true;
		}
	}

	private static void close(Socket s) {
		try {
			s.close();
		} catch (IOException ignored) {
		}
	}

	private static String readLine(InputStream in) throws IOException {
		StringBuilder b = new StringBuilder();
		int c;
		while ((c = in.read()) >= 0 && c != '\n' && b.length() < 200) b.append((char) c);
		if (c < 0 && b.length() == 0) return null;
		return b.toString().trim();
	}
}
