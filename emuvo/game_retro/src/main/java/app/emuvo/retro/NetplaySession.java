/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import app.emuvo.common.StreamProtocol;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * «Вдвоём по сети» (owner, 2026-11-28, mode 5): two phones, each running the same game itself
 * (no picture over the network: each phone draws and sounds on its own), on the same Wi-Fi or
 * one's hotspot. The phone that created the game is player 1 and decides; the other is player 2.
 * Each phone's buttons go to the other at once and are pressed there for its player; the game
 * phone's state (the libretro core's save state, compressed) goes to the other phone at the start
 * and then every {@link #SYNC_MS}, so small differences (the network's delay) never add up.
 *
 * Lockstep (owner, 2026-12-11 23:23: «no delay, no jumps»): when both phones' libmbgl can (GlShim.netLockAvailable),
 * a second connection ({@link #LOCK_PORT}) is handed to libmbgl right after joining: both phones run every frame with
 * both players' buttons of that frame (each phone's sent a few frames ahead), from the same state, so the two games
 * never drift apart and nothing is corrected (no jumps). The delay (2-6 frames) is set from the measured network
 * round trip. A difference (rare: a core that is not exact) is found by RAM checksums and the game phone's state is
 * sent again. Without lockstep (an older phone): as before — the game phone's game kept on the other phone by its
 * state; a correction can be seen as a short jump when the two drifted apart. For light consoles (NES, SNES, Mega
 * Drive, Game Boy, GBA, PC Engine): their states are small (tens to hundreds of KB).
 *
 * Protocol (TCP, port {@link #PORT}): the other phone "EMUVO-NET1 PIN GAMEHASH NAME\n"; the game
 * phone "OK\n" or "NO reason\n"; then messages: byte type, int length, the bytes.
 * 'K' a button (byte port, int key code, byte down), 'M' a stick (byte port, byte right, float x,
 * float y), 'S' the state (deflated), 'H' halted / 'G' going on (the game phone's menu), 'P' ping.
 *
 * (owner, 2026-12-13: as many phones as the game has players) The game phone takes up to 7 other phones (each with the
 * same PIN); each is told its number ("OK n": player n + 1) and plays that player. In lockstep the game phone passes
 * every phone's buttons on to the others (libmbgl), and each new phone (or one gone) is a new start for all from the
 * game phone's state. The game phone's own players are every other port: its gamepads, phone gamepads and the stream's
 * viewers play in step too. Each phone may have several players ('W': how many play on it — its gamepads too); and
 * (the least delay) the other phones also link to each other directly ({@link #MESH_PORT}): a phone's buttons reach
 * every phone without a detour through the game phone (which still passes them on: the first to come is used).
 */
final class NetplaySession {
	private static final String TAG = "MBTEST";
	static final String MAGIC = "EMUVO-NET2";
	static final String SERVICE_TYPE = "_emuvo-net._tcp.";
	static final int PORT = 8767;
	static final int SYNC_MS = 1000;
	/** the lockstep connections (libmbgl's): offered by the game phone after each phone joined */
	static final int LOCK_PORT = 8769;
	/** the most phones (the game phone and 7) */
	static final int MAX_PHONES = 8;
	/** the most players (ports) in lockstep */
	static final int PORTS = 8;
	/** the direct links between the other phones (each listens here while in lockstep) */
	static final int MESH_PORT = 8771;

	interface Host {
		/** another phone's button, for its player (port) */
		void netKey(int port, int keyCode, boolean down);

		void netStick(int port, boolean right, float x, float y);

		/** the core's state now, or null (called off the main thread) */
		byte[] netState();

		/** the game phone's state: loaded here (called off the main thread) */
		void netLoadState(byte[] state);

		/** another phone paused (its menu) or went on (the game phone: any of the others) */
		void netHalt(boolean halted);

		/** a phone came (true) or left (false); number: its number (1–7 on the game phone, this phone's on another) */
		void netPeer(boolean connected, String name, int number);

		/** this phone can play in lockstep (libmbgl) */
		boolean netLockReady();

		/**
		 * lockstep starts (fds: the connection to each phone by number, handed to libmbgl; null: a restart on the same
		 * connections from a new state); me: this phone's number; owners: each port's phone (-1 nobody's)
		 * (called off the main thread)
		 */
		void netLock(int[] fds, int me, byte[] owners, int delay, int epoch, byte[] state);

		/** lockstep's state on this phone: 0 off, 1 on, 2 the phones differ, 3 the game phone gone */
		int netLockState();

		/** the players on this phone now (its own and its gamepads; at least 1) */
		int netLocalPlayers();

		/** a direct link to another phone (lockstep running): handed to libmbgl (called off the main thread) */
		void netLink(int phone, Socket s);

		/** another phone: the game phone's list of who plays which place changed (see {@link #rosterOwner}) */
		default void netRoster() {
		}
	}

	/** the host's answer to a phone that joins comes at once (it takes one at a time, 5 s each at most) */
	private static final int ANSWER_MS = 15_000;
	/** the longest state another phone may send, unpacked */
	private static final int MAX_STATE = 64 << 20;

	/** one other phone: its control connection (and, in lockstep, its lockstep connection's descriptor) */
	private final class Peer {
		final Socket socket;
		final String name;
		final int number;
		final DataOutputStream out;
		final LinkedBlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
		volatile boolean gone, halted, haltSent;
		/** in lockstep: libmbgl's descriptor of its lockstep connection, -1 not (yet) */
		volatile int lockFd = -1;
		volatile int delay = 2;
		/** the players on that phone ('W') */
		volatile int wants = 1;

		Peer(Socket socket, String name, int number) throws IOException {
			this.socket = socket;
			this.name = name;
			this.number = number;
			this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 65536));
		}

		/** a state ('S') is still in the queue */
		boolean stateWaits() {
			for (byte[] m : queue) if (m.length > 0 && m[0] == 'S') return true;
			return false;
		}
	}

	private final Host host;
	private final boolean server;
	private final String gameHash;
	private final Handler main = new Handler(Looper.getMainLooper());
	final String pin = String.format(java.util.Locale.ROOT, "%04d", new java.security.SecureRandom().nextInt(10000));
	/** R04-N01: wrong PINs of the phones that join (attempt limit, as the stream's) */
	private final app.emuvo.common.PinGuard pinGuard = new app.emuvo.common.PinGuard();
	private ServerSocket listen;
	/** the game phone: the other phones by number (1–7); another phone: the game phone at 0 */
	private final Peer[] peers = new Peer[MAX_PHONES];
	/** the game phone: how many other phones may come; the game's players (ports) */
	private int maxPeers = 1, maxPorts = 2;
	/** each port's phone in lockstep (this phone's ports: its players, in order) */
	private volatile byte[] lockOwners;
	/** the direct links: the game phone's token for them (in 'Z'); another phone: its listener */
	private final byte[] meshToken = new byte[8];
	private volatile byte[] meshKey;
	private ServerSocket meshListen;
	/** this phone's number (0 the game phone) */
	private volatile int me;
	private volatile boolean closed;
	private NsdManager.RegistrationListener nsd;
	private Context context;
	private volatile long statesSent, statesLoaded, keysIn;
	/** this phone plays in lockstep: no states sent every second, no buttons on the control connection */
	private volatile boolean lockstep;
	private volatile int lockEpoch, lockDelay;
	/** the game phone's own menu is open */
	private volatile boolean localHalt;
	private Thread lockWatch;

	private NetplaySession(Host host, boolean server, String gameHash) {
		this.host = host;
		this.server = server;
		this.gameHash = gameHash;
	}

	/** the game phone: waits for up to {@code others} phones, announced on the network */
	static NetplaySession serve(Context c, Host host, String gameHash, String title, int players) throws IOException {
		NetplaySession s = new NetplaySession(host, true, gameHash);
		s.context = c.getApplicationContext();
		s.maxPorts = Math.max(2, Math.min(PORTS, players));
		s.maxPeers = Math.max(1, Math.min(MAX_PHONES - 1, s.maxPorts - 1));
		new java.security.SecureRandom().nextBytes(s.meshToken);
		s.listen = new ServerSocket(PORT);
		Thread t = new Thread(s::acceptLoop, "EmuvoNetAccept");
		t.setDaemon(true);
		t.start();
		s.register(title);
		return s;
	}

	/** another phone: connects to the game phone (on a background thread; the result through Host.netPeer) */
	static NetplaySession join(Host host, String gameHash, String address, int port, String pin, String name) {
		NetplaySession s = new NetplaySession(host, false, gameHash);
		Thread t = new Thread(() -> s.connect(address, port, pin, name), "EmuvoNetJoin");
		t.setDaemon(true);
		t.start();
		return s;
	}

	boolean isServer() {
		return server;
	}

	/** another phone: the game phone's name as it told it when this one joined (null from an older Emuvo) */
	private volatile String serverName;
	/**
	 * (owner, 2026-12-13 21:57: one list on every phone, the game phone moves the places) the game phone: the place
	 * each phone's first player plays (0: its number); another phone: the list the game phone sends ('Y').
	 */
	private final int[] phonePort = new int[MAX_PHONES];
	private volatile byte[] roster;
	private volatile String[] rosterNames;

	/** another phone is connected (the game phone: any) */
	boolean connected() {
		return peers() > 0;
	}

	/** the phones connected to this one */
	synchronized int peers() {
		int n = 0;
		for (Peer p : peers) if (p != null && !p.gone) n++;
		return n;
	}

	/** the game phone: how many other phones may come */
	int maxPeers() {
		return maxPeers;
	}

	/** this phone's player (port): 0 on the game phone, its number on another */
	int myPort() {
		byte[] r = roster;
		if (!server && r != null) for (int p = 0; p < r.length; p++) if ((r[p] & 0xFF) == me) return p;
		return me;
	}

	/** the game phone: the place phone {@code number}'s (first) player plays */
	synchronized int portOfPhone(int number) {
		if (number <= 0 || number >= MAX_PHONES) return 0;
		return phonePort[number] > 0 ? phonePort[number] : number;
	}

	/**
	 * The game phone: phone {@code number}'s player to place {@code port} (another phone's player there gets its old
	 * place); in lockstep the phones start again from the same moment with the new places.
	 */
	void movePhone(int number, int port) {
		synchronized (this) {
			if (!server || number <= 0 || number >= MAX_PHONES || port <= 0 || port >= maxPorts) return;
			int from = portOfPhone(number);
			if (from == port) return;
			for (int j = 1; j < MAX_PHONES; j++) {
				if (j != number && peers[j] != null && !peers[j].gone && portOfPhone(j) == port) phonePort[j] = from;
			}
			phonePort[number] = port;
		}
		Log.d(TAG, "net: phone " + (number + 1) + " to place " + (port + 1));
		if (lockstep) new Thread(this::lockRestart, "EmuvoNetMove").start();
	}

	/**
	 * The game phone: each place's phone ({@code owners}: 0 this game phone, 1–7 another phone, 255 nobody) and the
	 * phones' names, to every other phone ('Y'), so they show the same list.
	 */
	void sendRoster(byte[] owners) {
		if (!server) return;
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		b.write(owners.length);
		b.write(owners, 0, owners.length);
		String own = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
		for (int i = 0; i < MAX_PHONES; i++) {
			String n = i == 0 ? own : phoneName(i);
			byte[] nb = (n == null ? "" : n).getBytes(StandardCharsets.UTF_8);
			int len = Math.min(60, nb.length);
			b.write(len);
			b.write(nb, 0, len);
		}
		byte[] d = b.toByteArray();
		for (Peer q : snapshot()) sendTo(q, 'Y', d);
	}

	/** another phone: place {@code port}'s phone in the game phone's list (0 the game phone, 255 nobody), -1 no list */
	int rosterOwner(int port) {
		byte[] r = roster;
		return r == null || port < 0 || port >= r.length ? -1 : r[port] & 0xFF;
	}

	/** another phone: how many places the game phone's list has (0 no list) */
	int rosterPlaces() {
		byte[] r = roster;
		return r == null ? 0 : r.length;
	}

	/** another phone: a phone's name from the game phone's list */
	String rosterName(int phone) {
		String[] n = rosterNames;
		return n == null || phone < 0 || phone >= n.length ? null : n[phone];
	}

	/** the phone a port belongs to (lockstep's; else port n is phone n), 0 this game phone */
	int ownerOf(int port) {
		byte[] o = lockOwners;
		if (o != null && lockstep && port >= 0 && port < o.length) return o[port];
		if (server) {
			synchronized (this) {
				for (int j = 1; j < MAX_PHONES; j++) if (peers[j] != null && !peers[j].gone && portOfPhone(j) == port) return j;
			}
			return 0;
		}
		return port > 0 && port < MAX_PHONES ? port : 0;
	}

	/** a phone's name as it joined (the game phone: its number), null when not connected */
	synchronized String phoneName(int number) {
		if (number == 0 && !server) return peers[0] != null && !peers[0].gone ? serverName : null;
		if (number <= 0 || number >= MAX_PHONES) return null;
		Peer p = peers[number];
		return p != null && !p.gone ? p.name : null;
	}

	/**
	 * Another phone: the port of its player {@code slot} (0 its own, 1… its gamepads): in lockstep its ports in order,
	 * else only its own; -1 none.
	 */
	int portOf(int slot) {
		if (server) return slot;
		byte[] o = lockOwners;
		if (o == null || !lockstep) return slot == 0 ? me : -1;
		int n = 0;
		for (int p = 0; p < o.length; p++) {
			if (o[p] != me) continue;
			if (n++ == slot) return p;
		}
		return -1;
	}

	boolean lockstep() {
		return lockstep;
	}

	String stats() {
		return "states sent " + statesSent + ", loaded " + statesLoaded + ", keys in " + keysIn + ", phones " + peers();
	}

	// ------------------------------------------------------------------ connecting

	private void acceptLoop() {
		while (!closed) {
			Socket s = null;
			try {
				s = listen.accept();
				s.setTcpNoDelay(true);
				s.setSoTimeout(5000);
				InputStream in = new BufferedInputStream(s.getInputStream());
				String line = StreamProtocol.readLine(in);
				String[] p = line != null ? line.split(" ", 4) : new String[0];
				OutputStream o = s.getOutputStream();
				if (p.length > 0 && p[0].startsWith("EMUVO-NET") && !MAGIC.equals(p[0])) {
					o.write("NO version\n".getBytes(StandardCharsets.UTF_8));
					s.close();
					continue;
				}
				// R04-N01 (as C-008 for the stream): every try counts before the PIN is compared; after 5
				// wrong ones every PIN is refused for 30 s, then longer ("NO locked <s>"), so the 4-digit
				// PIN cannot be found by trying all 10 000 in the same Wi-Fi
				boolean wellFormed = p.length >= 3 && MAGIC.equals(p[0]);
				long now = android.os.SystemClock.elapsedRealtime();
				boolean allowed = wellFormed && pinGuard.tryAttempt(now);
				if (!allowed || !app.emuvo.common.PinGuard.same(pin, p[1])) {
					long wait = wellFormed && !allowed ? pinGuard.lockedFor(now) : 0;
					o.write((wait > 0 ? "NO locked " + ((wait + 999) / 1000) + "\n" : "NO pin\n").getBytes(StandardCharsets.UTF_8));
					s.close();
					continue;
				}
				pinGuard.success();
				if (!gameHash.equals(p[2])) {
					o.write("NO game\n".getBytes(StandardCharsets.UTF_8));
					s.close();
					Log.d(TAG, "net: refused, another game file");
					continue;
				}
				int number = freeNumber();
				if (number < 0) {
					o.write("NO busy\n".getBytes(StandardCharsets.UTF_8));
					s.close();
					continue;
				}
				// (2026-12-13) this game phone's name after the number: the other phone shows it in «Игроки»
				String own = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL.replaceAll("[\\p{Cntrl}]", "");
				o.write(("OK " + number + " " + own + "\n").getBytes(StandardCharsets.UTF_8));
				o.flush();
				s.setSoTimeout(0);
				String name = p.length > 3 ? p[3] : "";
				start(s, in, name, number);
			} catch (IOException e) {
				closeQuietly(s); // NET-005: a connection that said nothing or broke off kept its descriptor
				if (closed) return;
			}
		}
	}

	private synchronized int freeNumber() {
		int n = 0;
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] != null && !peers[i].gone) n++;
		if (n >= maxPeers) return -1;
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] == null || peers[i].gone) return i;
		return -1;
	}

	/** a phone came or went, told on the main thread: never for a session closed meanwhile (NET-005: it ended the next one) */
	private void tellPeer(boolean connected, String name, int number) {
		main.post(() -> {
			if (!closed) host.netPeer(connected, name, number);
		});
	}

	private static void closeQuietly(Socket s) {
		if (s == null) return;
		try {
			s.close();
		} catch (IOException ignored) {
		}
	}

	private void connect(String address, int port, String pin, String name) {
		Socket s = new Socket();
		try {
			s.connect(new InetSocketAddress(address, port), 6000);
			s.setTcpNoDelay(true);
			// NET-005: a host that answers nothing (another service at that port, a phone just gone): «connecting» had no end
			s.setSoTimeout(ANSWER_MS);
			OutputStream o = s.getOutputStream();
			o.write((MAGIC + " " + pin + " " + gameHash + " " + name.replaceAll("[\\p{Cntrl}]", "") + "\n").getBytes(StandardCharsets.UTF_8));
			o.flush();
			InputStream in = new BufferedInputStream(s.getInputStream());
			String line = StreamProtocol.readLine(in);
			int number = -1;
			if (line != null && line.startsWith("OK ")) {
				String[] w = line.substring(3).trim().split(" ", 2);
				try {
					number = Integer.parseInt(w[0]);
				} catch (NumberFormatException ignored) {
				}
				serverName = w.length > 1 ? w[1].trim() : null;
			}
			if (number < 1 || number >= MAX_PHONES) {
				Log.d(TAG, "net: refused " + line);
				s.close();
				String why = line != null && line.startsWith("NO ") ? line.substring(3) : "";
				tellPeer(false, "refused " + why, 0);
				return;
			}
			if (closed) { // left while it connected
				s.close();
				return;
			}
			s.setSoTimeout(0);
			me = number;
			start(s, in, address, 0);
		} catch (IOException e) {
			Log.d(TAG, "net: connect " + e);
			closeQuietly(s);
			tellPeer(false, "unreachable", 0);
		}
	}

	/** a connection made: number the phone's (the game phone: 1–7; another phone: 0, the game phone) */
	private void start(Socket s, InputStream in, String name, int number) throws IOException {
		Peer p = new Peer(s, name, number);
		synchronized (this) {
			peers[number] = p;
			if (server) phonePort[number] = 0; // a phone that comes plays its number's place first
		}
		Log.d(TAG, "net: connected " + (server ? "(game phone) phone " + (number + 1) + " " : "(phone " + (me + 1) + ") ") + name);
		Thread w = new Thread(() -> writeLoop(p), "EmuvoNetWrite");
		w.setDaemon(true);
		w.start();
		Thread r = new Thread(() -> readLoop(p, new DataInputStream(in)), "EmuvoNetRead");
		r.setDaemon(true);
		r.start();
		int shown = server ? number : me;
		tellPeer(true, name, shown);
		if (!server) {
			// how many play on this phone: told now and whenever it changes
			Thread wt = new Thread(() -> wantsLoop(p), "EmuvoNetWants");
			wt.setDaemon(true);
			wt.start();
		}
		if (server) {
			// the others' pause goes on to it at once
			updateHalts();
			if (host.netLockReady()) {
				Thread l = new Thread(() -> lockHost(p), "EmuvoNetLock");
				l.setDaemon(true);
				l.start();
			}
			synchronized (this) {
				if (syncThread == null) {
					syncThread = new Thread(this::syncLoop, "EmuvoNetSync");
					syncThread.setDaemon(true);
					syncThread.start();
				}
			}
		}
	}

	private Thread syncThread;

	private void wantsLoop(Peer p) {
		int sent = 0;
		while (!closed && !p.gone) {
			int n;
			try {
				n = Math.max(1, Math.min(PORTS - 1, host.netLocalPlayers()));
			} catch (Throwable t) {
				n = 1;
			}
			if (n != sent) {
				ByteArrayOutputStream b = new ByteArrayOutputStream(4);
				writeInt(b, n);
				sendTo(p, 'W', b.toByteArray());
				sent = n;
			}
			try {
				Thread.sleep(500);
			} catch (InterruptedException e) {
				return;
			}
		}
	}

	// ------------------------------------------------------------------ lockstep

	/**
	 * The game phone: the lockstep connection offered to a phone that came ('L': its port and a one-time token), the
	 * round trip measured (5 pings), the delay chosen, then all phones start again from the game phone's state: the new
	 * phone by 'Z' on its lockstep connection, the others by 'R'. A phone that does not come within 5 s (an older one):
	 * it plays as before (the game phone's state every second; its buttons played here for its player).
	 */
	private void lockHost(Peer peer) {
		byte[] token = new byte[8];
		new java.security.SecureRandom().nextBytes(token);
		ServerSocket ls = null;
		try {
			// one at a time on the lockstep port (phones that come together wait for each other here)
			synchronized (lockPortLock) {
				ls = new ServerSocket();
				ls.setReuseAddress(true);
				ls.bind(new InetSocketAddress(LOCK_PORT));
				ls.setSoTimeout(5000);
				ByteArrayOutputStream b = new ByteArrayOutputStream(12);
				writeInt(b, LOCK_PORT);
				b.write(token, 0, token.length);
				sendTo(peer, 'L', b.toByteArray());
				Socket s = ls.accept();
				ls.close();
				ls = null;
				lockConnected(peer, s, token);
			}
		} catch (IOException | InterruptedException e) {
			Log.d(TAG, "net: lockstep not started for phone " + (peer.number + 1) + " (" + e + "): as before");
		} finally {
			if (ls != null) {
				try {
					ls.close();
				} catch (IOException ignored) {
				}
			}
		}
	}

	private final Object lockPortLock = new Object();

	private void lockConnected(Peer peer, Socket s, byte[] token) throws IOException, InterruptedException {
		s.setTcpNoDelay(true);
		s.setSoTimeout(5000);
		// unbuffered: nothing past this exchange may be read here — the phone's first buttons come right after it, and
		// they are libmbgl's (owner's phones, 2026-12-12 00:13: a buffer took them, the game stopped at frame 2)
		DataInputStream in = new DataInputStream(s.getInputStream());
		DataOutputStream o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
		byte[] got = new byte[8];
		in.readFully(got);
		if (!java.util.Arrays.equals(got, token)) {
			s.close();
			Log.d(TAG, "net: lockstep refused (token)");
			return;
		}
		// the round trip: the best of 5 (a stray slow one is the network's jitter, not its delay)
		long best = Long.MAX_VALUE;
		for (int i = 0; i < 5; i++) best = Math.min(best, ping(in, o));
		double rttMs = best / 1e6;
		// the state all start from: only while the game runs — the game phone is usually still in its menu
		// («Игроки» → «Сетевая игра»), so this waits for it to go on; meanwhile a ping every second keeps the phone
		byte[] st = null;
		long lastPing = System.nanoTime();
		while (!closed && !peer.gone) {
			try {
				st = host.netState();
			} catch (Throwable t) {
				st = null;
			}
			if (st != null) break;
			Thread.sleep(100);
			if (System.nanoTime() - lastPing > 1_000_000_000L) {
				best = Math.min(best, ping(in, o));
				rttMs = best / 1e6;
				lastPing = System.nanoTime();
			}
		}
		if (st == null || closed || peer.gone) {
			s.close();
			return;
		}
		// the buttons of a frame are sent this many frames ahead: half the round trip (twice for a phone that hears
		// another through the game phone) and a margin for Wi-Fi's jitter
		peer.delay = Math.max(2, Math.min(6, (int) Math.ceil((rttMs / 2 + 16) / 16.67)));
		synchronized (this) {
			if (closed || peer.gone) {
				s.close();
				return;
			}
			int epoch = nextEpoch();
			int fd = GlShim.netLockFd(s);
			if (fd < 0) return;
			peer.lockFd = fd;
			int delay = lockDelayNow();
			byte[] owners = owners();
			byte[] z = deflate(st);
			// 'Z' on the lockstep connection (libmbgl's descriptor is a copy: the socket's stream still writes to it;
			// libmbgl reads only from the start below)
			o.writeByte('Z');
			o.writeInt(delay);
			o.writeInt(epoch);
			o.writeInt(peer.number);
			o.write(owners);
			// the direct links: the token and the phones already playing (each listens on MESH_PORT)
			o.write(meshToken);
			java.util.ArrayList<Peer> others = new java.util.ArrayList<>();
			for (int i = 1; i < MAX_PHONES; i++) {
				Peer q = peers[i];
				if (q != null && q != peer && !q.gone && q.lockFd >= 0) others.add(q);
			}
			o.writeInt(others.size());
			for (Peer q : others) {
				o.writeInt(q.number);
				o.writeUTF(q.socket.getInetAddress().getHostAddress());
			}
			o.writeInt(z.length);
			o.write(z);
			o.flush();
			restartOthers(peer, epoch, delay, owners, z);
			lockDelay = delay;
			lockOwners = owners;
			lockstep = true;
			host.netLock(fds(), 0, owners, delay, epoch, st);
			Log.d(TAG, String.format(java.util.Locale.ROOT, "net: lockstep on: phone %d, round trip %.1f ms, delay %d frames, state %d B, %d phones",
					peer.number + 1, rttMs, delay, st.length, lockPeers() + 1));
			startLockWatch();
		}
	}

	private static long ping(DataInputStream in, DataOutputStream o) throws IOException {
		long t = System.nanoTime();
		o.writeByte('p');
		o.writeLong(t);
		o.flush();
		if (in.readUnsignedByte() != 'p' || in.readLong() != t) throw new IOException("bad ping");
		return System.nanoTime() - t;
	}

	private int nextEpoch() {
		int epoch = (lockEpoch + 1) & 0xFF;
		if (epoch == 0) epoch = 1;
		lockEpoch = epoch;
		return epoch;
	}

	/** the phones in lockstep (not this one) */
	private int lockPeers() {
		int n = 0;
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] != null && !peers[i].gone && peers[i].lockFd >= 0) n++;
		return n;
	}

	private int lockDelayNow() {
		int d = 2;
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] != null && !peers[i].gone && peers[i].lockFd >= 0) d = Math.max(d, peers[i].delay);
		// a phone hears another through the game phone: a little more when three or more play
		if (lockPeers() > 1) d = Math.min(6, d + 1);
		return d;
	}

	/**
	 * Each port's phone: port n the phone n in lockstep (its first player), its other players on the free ports from
	 * the last of the game's down; every other port the game phone's (its gamepads, phone gamepads, the stream).
	 */
	private byte[] owners() {
		byte[] o = new byte[PORTS];
		boolean[] taken = new boolean[PORTS];
		taken[0] = true;
		for (int i = 1; i < MAX_PHONES; i++) {
			Peer q = peers[i];
			int p = portOfPhone(i);
			if (q != null && !q.gone && q.lockFd >= 0 && p < PORTS) {
				o[p] = (byte) i;
				taken[p] = true;
			}
		}
		// (a port whose number's phone is connected but not yet in lockstep stays free for it)
		for (int i = 1; i < MAX_PHONES; i++) {
			Peer q = peers[i];
			if (q == null || q.gone || q.lockFd < 0) continue;
			for (int k = 1; k < q.wants; k++) {
				int free = -1;
				for (int p = maxPorts - 1; p > 0; p--) {
					if (taken[p]) continue;
					boolean own = false;
					for (int j = 1; j < MAX_PHONES; j++) if (peers[j] != null && !peers[j].gone && portOfPhone(j) == p) own = true;
					if (own) continue; // another phone's own place
					free = p;
					break;
				}
				if (free < 0) break;
				o[free] = (byte) i;
				taken[free] = true;
			}
		}
		return o;
	}

	/** libmbgl's connection to each phone in lockstep, by number */
	private int[] fds() {
		int[] f = new int[MAX_PHONES];
		java.util.Arrays.fill(f, -1);
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] != null && !peers[i].gone && peers[i].lockFd >= 0) f[i] = peers[i].lockFd;
		return f;
	}

	/** the phones already in lockstep start again from the same state ('R') */
	private void restartOthers(Peer except, int epoch, int delay, byte[] owners, byte[] z) {
		ByteArrayOutputStream b = new ByteArrayOutputStream(z.length + 24);
		writeInt(b, epoch);
		writeInt(b, delay);
		b.write(owners, 0, owners.length);
		b.write(z, 0, z.length);
		byte[] m = b.toByteArray();
		for (int i = 1; i < MAX_PHONES; i++) {
			Peer q = peers[i];
			if (q != null && q != except && !q.gone && q.lockFd >= 0) sendTo(q, 'R', m);
		}
	}

	/** the game phone: the phones differ (rare): its state again for all; lockstep ended on this phone: as before */
	private void startLockWatch() {
		if (lockWatch != null) return;
		lockWatch = new Thread(() -> {
			while (!closed && lockstep) {
				try {
					Thread.sleep(1000);
				} catch (InterruptedException e) {
					return;
				}
				int ls2 = host.netLockState();
				if (ls2 == 2) {
					Log.d(TAG, "net: lockstep: the phones differ, the state again");
					lockRestart();
				} else if (ls2 == 0 || ls2 == 3) {
					lockstep = false;
					Log.d(TAG, "net: lockstep ended (" + ls2 + "): as before");
				}
			}
			synchronized (NetplaySession.this) {
				lockWatch = null;
			}
		}, "EmuvoNetLockWatch");
		lockWatch.setDaemon(true);
		lockWatch.start();
	}

	/** another phone: the offered lockstep connection; pings answered; the delay, the start and the state read */
	private void lockGuest(int port, byte[] token) {
		Peer p = peers[0];
		if (p == null || !host.netLockReady()) return;
		try {
			Socket s = new Socket();
			s.connect(new InetSocketAddress(p.socket.getInetAddress(), port), 5000);
			s.setTcpNoDelay(true);
			s.setSoTimeout(8000);
			// unbuffered: nothing past this exchange may be read here (see lockConnected)
			DataInputStream in = new DataInputStream(s.getInputStream());
			DataOutputStream o = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
			o.write(token);
			o.flush();
			while (true) {
				int t = in.readUnsignedByte();
				if (t == 'p') {
					long v = in.readLong();
					o.writeByte('p');
					o.writeLong(v);
					o.flush();
				} else if (t == 'Z') {
					int delay = in.readInt(), epoch = in.readInt(), number = in.readInt();
					byte[] owners = new byte[PORTS];
					in.readFully(owners);
					byte[] key = new byte[8];
					in.readFully(key);
					int others = in.readInt();
					if (others < 0 || others >= MAX_PHONES) throw new IOException("bad phones " + others);
					int[] otherNumbers = new int[others];
					String[] otherAddresses = new String[others];
					for (int i = 0; i < others; i++) {
						otherNumbers[i] = in.readInt();
						otherAddresses[i] = in.readUTF();
					}
					int len = in.readInt();
					if (len < 0 || len > 64 << 20) throw new IOException("bad state " + len);
					byte[] z = new byte[len];
					in.readFully(z);
					byte[] st = inflate(z);
					if (st == null) throw new IOException("bad state");
					s.setSoTimeout(0);
					me = number;
					lockDelay = delay;
					lockEpoch = epoch;
					int fd = GlShim.netLockFd(s);
					if (fd < 0) throw new IOException("no descriptor");
					int[] fds = new int[MAX_PHONES];
					java.util.Arrays.fill(fds, -1);
					fds[0] = fd;
					lockstep = true;
					lockOwners = owners;
					host.netLock(fds, number, owners, delay, epoch, st);
					Log.d(TAG, "net: lockstep on (phone " + (number + 1) + "): delay " + delay + " frames, state " + st.length + " B");
					// the direct links: this phone listens for the phones that come later and links to those playing
					meshKey = key;
					meshListen();
					for (int i = 0; i < others; i++) meshConnect(otherNumbers[i], otherAddresses[i]);
					// lockstep ended here (the game phone gone from it, no buttons for 8 s): the old way again, not two
					// games apart (owner, 2026-12-12 00:15)
					while (!closed && peers[0] != null && lockstep) {
						try {
							Thread.sleep(1000);
						} catch (InterruptedException e) {
							return;
						}
						int ls2 = host.netLockState();
						if (ls2 == 0 || ls2 == 3) {
							lockstep = false;
							Log.d(TAG, "net: lockstep ended (" + ls2 + "): as before");
						}
					}
					return;
				} else {
					throw new IOException("bad lockstep message " + t);
				}
			}
		} catch (IOException e) {
			Log.d(TAG, "net: lockstep not started (" + e + "): as before");
		}
	}

	/** the game phone's state now as a new start for all phones (a state loaded in its menu; the phones differed; a phone left) */
	private synchronized void lockRestart() {
		if (!server || !lockstep) return;
		if (lockPeers() == 0) {
			lockstep = false;
			return;
		}
		byte[] st;
		try {
			st = host.netState();
		} catch (Throwable t) {
			st = null;
		}
		if (st == null) return;
		int epoch = nextEpoch();
		int delay = lockDelayNow();
		byte[] owners = owners();
		restartOthers(null, epoch, delay, owners, deflate(st));
		lockDelay = delay;
		lockOwners = owners;
		host.netLock(fds(), 0, owners, delay, epoch, st);
		Log.d(TAG, "net: lockstep restart " + epoch + " (" + st.length + " B, " + (lockPeers() + 1) + " phones)");
	}

	// ------------------------------------------------------------------ direct links (the least delay)

	/** another phone in lockstep: the phones that come later link here (the game phone's token, their number) */
	private synchronized void meshListen() {
		if (meshListen != null || closed) return;
		try {
			ServerSocket ss = new ServerSocket();
			ss.setReuseAddress(true);
			ss.bind(new InetSocketAddress(MESH_PORT));
			meshListen = ss;
		} catch (IOException e) {
			Log.d(TAG, "net: direct links: no listener (" + e + "): through the game phone");
			return;
		}
		ServerSocket ss = meshListen;
		Thread t = new Thread(() -> {
			while (!closed) {
				try {
					Socket s = ss.accept();
					s.setSoTimeout(5000);
					// unbuffered: libmbgl's packets come right after this
					DataInputStream in = new DataInputStream(s.getInputStream());
					byte[] got = new byte[8];
					in.readFully(got);
					int number = in.readInt();
					byte[] key = meshKey;
					if (key == null || !java.util.Arrays.equals(got, key) || number <= 0 || number >= MAX_PHONES || number == me) {
						s.close();
						continue;
					}
					s.setSoTimeout(0);
					host.netLink(number, s);
					Log.d(TAG, "net: direct link from phone " + (number + 1));
				} catch (IOException e) {
					if (closed) return;
				}
			}
		}, "EmuvoNetMesh");
		t.setDaemon(true);
		t.start();
	}

	/** another phone in lockstep: a direct link to a phone already playing */
	private void meshConnect(int number, String address) {
		Thread t = new Thread(() -> {
			try {
				Socket s = new Socket();
				s.connect(new InetSocketAddress(address, MESH_PORT), 3000);
				s.setTcpNoDelay(true);
				DataOutputStream o = new DataOutputStream(s.getOutputStream());
				o.write(meshKey);
				o.writeInt(me);
				o.flush();
				host.netLink(number, s);
				Log.d(TAG, "net: direct link to phone " + (number + 1));
			} catch (IOException e) {
				Log.d(TAG, "net: direct link to phone " + (number + 1) + " not made (" + e + "): through the game phone");
			}
		}, "EmuvoNetMeshTo");
		t.setDaemon(true);
		t.start();
	}

	// ------------------------------------------------------------------ messages

	void sendKey(int port, int keyCode, boolean down) {
		if (lockstep) return; // libmbgl sends this phone's buttons frame by frame
		ByteArrayOutputStream b = new ByteArrayOutputStream(6);
		b.write(port);
		writeInt(b, keyCode);
		b.write(down ? 1 : 0);
		sendNotLocked('K', b.toByteArray());
	}

	void sendStick(int port, boolean right, float x, float y) {
		if (lockstep) return;
		ByteArrayOutputStream b = new ByteArrayOutputStream(10);
		b.write(port);
		b.write(right ? 1 : 0);
		writeInt(b, Float.floatToIntBits(x));
		writeInt(b, Float.floatToIntBits(y));
		sendNotLocked('M', b.toByteArray());
	}

	/** this phone's menu opened or closed (the game phone: each other phone hears whether anyone else paused) */
	void sendHalt(boolean halted) {
		if (!server) {
			send(halted ? 'H' : 'G', new byte[0]);
			return;
		}
		localHalt = halted;
		updateHalts();
	}

	/** the game phone: each phone told whether this phone or any other phone is paused */
	private synchronized void updateHalts() {
		for (int i = 1; i < MAX_PHONES; i++) {
			Peer q = peers[i];
			if (q == null || q.gone) continue;
			boolean h = localHalt;
			for (int j = 1; j < MAX_PHONES; j++) if (j != i && peers[j] != null && !peers[j].gone && peers[j].halted) h = true;
			if (h != q.haltSent) {
				q.haltSent = h;
				sendTo(q, h ? 'H' : 'G', new byte[0]);
			}
		}
	}

	/** the game phone: any other phone paused */
	private synchronized boolean othersHalted() {
		for (int i = 1; i < MAX_PHONES; i++) if (peers[i] != null && !peers[i].gone && peers[i].halted) return true;
		return false;
	}

	/** the game phone's state now (e.g. after a state was loaded there) */
	void syncNow() {
		if (!server || !connected()) return;
		new Thread(lockstep ? this::lockRestart : this::sendState, "EmuvoNetSyncNow").start();
	}

	/** to the game phone, or (the game phone) to every other phone */
	private void send(char type, byte[] payload) {
		for (Peer q : snapshot()) sendTo(q, type, payload);
	}

	/** buttons: to the phones not in lockstep */
	private void sendNotLocked(char type, byte[] payload) {
		for (Peer q : snapshot()) if (q.lockFd < 0 || !server) sendTo(q, type, payload);
	}

	private synchronized Peer[] snapshot() {
		java.util.ArrayList<Peer> l = new java.util.ArrayList<>();
		for (Peer p : peers) if (p != null && !p.gone) l.add(p);
		return l.toArray(new Peer[0]);
	}

	private void sendTo(Peer p, char type, byte[] payload) {
		if (p == null || p.gone || closed) return;
		byte[] m = new byte[5 + payload.length];
		m[0] = (byte) type;
		m[1] = (byte) (payload.length >>> 24);
		m[2] = (byte) (payload.length >>> 16);
		m[3] = (byte) (payload.length >>> 8);
		m[4] = (byte) payload.length;
		System.arraycopy(payload, 0, m, 5, payload.length);
		p.queue.add(m);
	}

	private static void writeInt(ByteArrayOutputStream b, int v) {
		b.write(v >>> 24);
		b.write(v >>> 16);
		b.write(v >>> 8);
		b.write(v);
	}

	private static int readInt(byte[] d, int i) {
		return ((d[i] & 0xFF) << 24) | ((d[i + 1] & 0xFF) << 16) | ((d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF);
	}

	private void writeLoop(Peer p) {
		try {
			while (!closed && !p.gone) {
				byte[] m = p.queue.poll(1000, java.util.concurrent.TimeUnit.MILLISECONDS);
				if (m == null) m = new byte[]{'P', 0, 0, 0, 0};
				p.out.write(m);
				if (p.queue.isEmpty()) p.out.flush();
			}
		} catch (IOException | InterruptedException e) {
			Log.d(TAG, "net: write " + e);
		}
		gone(p);
	}

	private void readLoop(Peer p, DataInputStream in) {
		try {
			p.socket.setSoTimeout(5000); // a ping comes every second
			while (!closed && !p.gone) {
				int type = in.readUnsignedByte();
				int len = in.readInt();
				if (len < 0 || len > 16 << 20) throw new IOException("bad message " + len);
				byte[] d = new byte[len];
				in.readFully(d);
				switch (type) {
					case 'K': {
						if (lockstep && p.lockFd >= 0 || len < 6) break;
						// (the game phone) the phone's player is its number, whatever port it named
						int port = server ? portOfPhone(p.number) : d[0] & 0xFF;
						int code = readInt(d, 1);
						boolean down = d[5] != 0;
						keysIn++;
						main.post(() -> host.netKey(port, code, down));
						break;
					}
					case 'M': {
						if (lockstep && p.lockFd >= 0 || len < 10) break;
						int port = server ? portOfPhone(p.number) : d[0] & 0xFF;
						boolean right = d[1] != 0;
						float x = Float.intBitsToFloat(readInt(d, 2));
						float y = Float.intBitsToFloat(readInt(d, 6));
						main.post(() -> host.netStick(port, right, x, y));
						break;
					}
					case 'S':
						if (!server && !lockstep) {
							byte[] st = inflate(d);
							if (st != null) {
								host.netLoadState(st);
								statesLoaded++;
								if (statesLoaded == 1 || statesLoaded % 30 == 0) Log.d(TAG, "net: states loaded " + statesLoaded + " (" + st.length + " B)");
							}
						}
						break;
					case 'L':
						if (!server && d.length >= 12) {
							int port = readInt(d, 0);
							byte[] token = java.util.Arrays.copyOfRange(d, 4, 12);
							Thread l = new Thread(() -> lockGuest(port, token), "EmuvoNetLock");
							l.setDaemon(true);
							l.start();
						}
						break;
					case 'R':
						if (!server && lockstep && d.length > 8 + PORTS) {
							int epoch = readInt(d, 0), delay = readInt(d, 4);
							byte[] owners = java.util.Arrays.copyOfRange(d, 8, 8 + PORTS);
							byte[] st = inflate(java.util.Arrays.copyOfRange(d, 8 + PORTS, d.length));
							if (st != null) {
								lockEpoch = epoch;
								lockDelay = delay;
								lockOwners = owners;
								host.netLock(null, me, owners, delay, epoch, st);
								Log.d(TAG, "net: lockstep restart " + epoch + " (" + st.length + " B)");
							}
						}
						break;
					case 'W':
						if (server && len >= 4) {
							int n = Math.max(1, Math.min(PORTS - 1, readInt(d, 0)));
							if (n != p.wants) {
								p.wants = n;
								Log.d(TAG, "net: phone " + (p.number + 1) + " has " + n + " players");
								if (lockstep && p.lockFd >= 0) new Thread(this::lockRestart, "EmuvoNetRestart").start();
							}
						}
						break;
					case 'H':
					case 'G': {
						boolean h = type == 'H';
						if (server) {
							p.halted = h;
							updateHalts();
							boolean any = othersHalted();
							main.post(() -> host.netHalt(any));
						} else {
							main.post(() -> host.netHalt(h));
						}
						break;
					}
					case 'Y':
						if (!server && d.length > 0) {
							int n = d[0] & 0xFF;
							if (d.length < 1 + n) break;
							byte[] r = java.util.Arrays.copyOfRange(d, 1, 1 + n);
							String[] names = new String[MAX_PHONES];
							int at = 1 + n;
							for (int i = 0; i < MAX_PHONES && at < d.length; i++) {
								int nl = d[at++] & 0xFF;
								if (at + nl > d.length) break;
								names[i] = new String(d, at, nl, StandardCharsets.UTF_8);
								at += nl;
							}
							rosterNames = names;
							roster = r;
							main.post(host::netRoster);
						}
						break;
					default:
						break; // 'P'
				}
			}
		} catch (IOException | RuntimeException e) {
			// (NET-005: a message of a wrong shape ends that phone's connection, never the game)
			Log.d(TAG, "net: read " + e);
		}
		gone(p);
	}

	private void syncLoop() {
		while (!closed && connected()) {
			// the phones not in lockstep: the game phone's state every second
			boolean any = false;
			for (Peer q : snapshot()) if (q.lockFd < 0) any = true;
			if (any) sendState();
			try {
				Thread.sleep(SYNC_MS);
			} catch (InterruptedException e) {
				break;
			}
		}
		synchronized (this) {
			syncThread = null;
		}
	}

	private void sendState() {
		byte[] st;
		try {
			st = host.netState();
		} catch (Throwable t) {
			st = null;
		}
		if (st == null || st.length == 0) return;
		byte[] z = deflate(st);
		for (Peer q : snapshot()) {
			// NET-005: a phone whose Wi-Fi is slower than a state a second: the next one waits until the last went out
			// (they piled up in the queue, the game phone's memory ran out, and that phone saw an ever older picture)
			if (q.lockFd < 0 && !q.stateWaits()) sendTo(q, 'S', z);
		}
		statesSent++;
		if (statesSent == 1 || statesSent % 30 == 0) Log.d(TAG, "net: states sent " + statesSent + " (" + st.length + " B, " + z.length + " sent)");
	}

	private static byte[] deflate(byte[] d) {
		Deflater z = new Deflater(Deflater.BEST_SPEED);
		z.setInput(d);
		z.finish();
		ByteArrayOutputStream b = new ByteArrayOutputStream(d.length / 3 + 64);
		byte[] buf = new byte[65536];
		while (!z.finished()) b.write(buf, 0, z.deflate(buf));
		z.end();
		return b.toByteArray();
	}

	private static byte[] inflate(byte[] d) {
		try {
			Inflater z = new Inflater();
			z.setInput(d);
			ByteArrayOutputStream b = new ByteArrayOutputStream(d.length * 3);
			byte[] buf = new byte[65536];
			while (!z.finished()) {
				if (b.size() > MAX_STATE) { // (NET-005) no console's state is that long: not one
					z.end();
					return null;
				}
				int n = z.inflate(buf);
				if (n == 0 && (z.needsInput() || z.needsDictionary())) break;
				b.write(buf, 0, n);
			}
			z.end();
			return b.toByteArray();
		} catch (java.util.zip.DataFormatException e) {
			return null;
		}
	}

	private void gone(Peer p) {
		boolean wasLocked;
		synchronized (this) {
			if (p.gone) return;
			p.gone = true;
			wasLocked = p.lockFd >= 0;
			if (peers[p.number] == p && server) peers[p.number] = null;
			if (!server) peers[0] = null;
		}
		try {
			p.socket.close();
		} catch (IOException ignored) {
		}
		p.queue.clear();
		Log.d(TAG, "net: disconnected phone " + (p.number + 1) + " (" + stats() + ")");
		if (closed) return;
		int number = server ? p.number : me;
		tellPeer(false, p.name, number);
		if (server) {
			updateHalts();
			boolean any = othersHalted();
			main.post(() -> host.netHalt(any));
			// the others start again without it (its players stand still meanwhile)
			if (wasLocked && lockstep) new Thread(this::lockRestart, "EmuvoNetRestart").start();
		}
	}

	// ------------------------------------------------------------------ found on the network

	private void register(String title) {
		try {
			NsdServiceInfo si = new NsdServiceInfo();
			String t = title == null || title.isEmpty() ? "Emuvo" : title;
			si.setServiceName(t.length() > 40 ? t.substring(0, 40) : t);
			si.setServiceType(SERVICE_TYPE);
			si.setPort(PORT);
			si.setAttribute("h", gameHash);
			nsd = new NsdManager.RegistrationListener() {
				@Override public void onRegistrationFailed(NsdServiceInfo s, int e) { Log.d(TAG, "net: nsd failed " + e); }
				@Override public void onUnregistrationFailed(NsdServiceInfo s, int e) { }
				@Override public void onServiceRegistered(NsdServiceInfo s) { Log.d(TAG, "net: nsd " + s.getServiceName()); }
				@Override public void onServiceUnregistered(NsdServiceInfo s) { }
			};
			((NsdManager) context.getSystemService(Context.NSD_SERVICE)).registerService(si, NsdManager.PROTOCOL_DNS_SD, nsd);
		} catch (RuntimeException e) {
			nsd = null;
		}
	}

	void close() {
		closed = true;
		if (nsd != null && context != null) {
			try {
				((NsdManager) context.getSystemService(Context.NSD_SERVICE)).unregisterService(nsd);
			} catch (RuntimeException ignored) {
			}
			nsd = null;
		}
		try {
			if (listen != null) listen.close();
		} catch (IOException ignored) {
		}
		try {
			if (meshListen != null) meshListen.close();
		} catch (IOException ignored) {
		}
		for (Peer p : snapshot()) {
			p.gone = true;
			try {
				p.socket.close();
			} catch (IOException ignored) {
			}
		}
		Log.d(TAG, "net: closed (" + stats() + ")");
	}
}
