/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Phones as gamepads: a small web server on the local network (Wi-Fi or the phone's own hotspot,
 * no internet needed). A phone opens the page by QR code or address, the page connects back over a
 * WebSocket and sends button presses. Each phone keeps an id in its browser, so after a reconnect it
 * comes back to its old place.
 *
 * Messages from the page: "hello ID NAME", "k CODE 1|0" (button), "s X Y" (left stick),
 * "c BIT 1|0" (N64 C-buttons), "p" (keep-alive, every second).
 * Messages to the page: "slot N" (Player N), "full" (no free place), "wait" (the host is asked),
 * "bye" (the room closed), "bye removed" / "bye denied" / "bye expired".
 * <p>
 * FEATURE-68, the local room: the invitation (the QR code's key) lets new phones in for
 * {@link #INVITE_MS} after the room opened or the QR code was shown again; a phone that is a member
 * may come back (lost Wi-Fi) while the room is open. New phones wait for the host's yes when
 * {@link #setAsk} is on. The host can remove a phone (it cannot come back into this room). Closing
 * the room drops every phone, and its key is never valid again (a new room has a new key).
 */
public final class PhonePadServer {
	private static final String TAG = "MBTEST";
	public static final int PORT = 8765;
	/** a page that sent nothing for this long has gone (closed tab, lost Wi-Fi, locked phone) */
	private static final int TIMEOUT_MS = 3000;

	public interface Listener {
		/** @return the place (0-based) or -1 when there is none */
		int onJoin(String id, String name);

		/** a button (on the phone's connection thread: thread-safe, quick) */
		void onKey(String id, int code, boolean down);

		void onStick(String id, boolean right, float x, float y);

		void onLeave(String id);

		/** A new phone asks to join (when the host wants to be asked): answer on the main thread. */
		default void onAsk(String id, String name, Answer answer) {
			answer.answer(true);
		}

		/**
		 * NET-002: the page that asked went away (or the room closed) before the host answered (main thread);
		 * answer: the one onAsk gave (a page loaded again asks with the same id, so the id does not tell them apart).
		 */
		default void onAskGone(Answer answer) {
		}
	}

	/** (no java.util.function on Android 6) */
	public interface Answer {
		void answer(boolean ok);
	}

	/** how long the room's invitation lets new phones in */
	public static final long INVITE_MS = 15 * 60_000L;
	private final java.util.Set<String> members = Collections.synchronizedSet(new java.util.HashSet<>());
	private final java.util.Set<String> removed = Collections.synchronizedSet(new java.util.HashSet<>());
	private final java.util.Set<String> denied = Collections.synchronizedSet(new java.util.HashSet<>());
	private volatile long inviteUntil;
	private volatile boolean ask = true;
	private volatile String roomName = "";

	/** owner 2026-12-16 («Пульт ТВ»): the TV's paired phones — members from the start, no invitation or host's yes */
	private final java.util.Set<String> trusted = Collections.synchronizedSet(new java.util.HashSet<>());

	public void trust(java.util.Collection<String> ids) {
		trusted.clear();
		if (ids != null) trusted.addAll(ids);
	}

	/** New phones wait for the host's yes (on by default). */
	public void setAsk(boolean on) {
		ask = on;
	}

	public boolean asks() {
		return ask;
	}

	public void setRoomName(String n) {
		roomName = n == null ? "" : n;
	}

	public String roomName() {
		return roomName;
	}

	/** The QR code shown again: new phones may join for another {@link #INVITE_MS}. */
	public void renewInvite() {
		inviteUntil = System.currentTimeMillis() + INVITE_MS;
		Log.d(TAG, "room invite renewed");
	}

	public long inviteLeftMs() {
		return Math.max(0, inviteUntil - System.currentTimeMillis());
	}

	/** debug tests: the invitation ends now */
	public void expireInvite() {
		inviteUntil = 0;
		Log.d(TAG, "room invite expired");
	}

	/** The host removes a phone from the room: it is dropped and cannot come back into this room. */
	public void remove(String id) {
		removed.add(id);
		members.remove(id);
		Client c = clients.get(id);
		if (c != null) {
			c.send("bye removed");
			c.closeLater();
		}
		Log.d(TAG, "room removed " + id);
	}

	private final Context context;
	private final Listener listener;
	private final Handler main = new Handler(Looper.getMainLooper());
	/** replies are written here: never on the main thread (Android forbids network there) */
	private final java.util.concurrent.ExecutorService writer = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "PhonePadWriter");
		t.setDaemon(true);
		return t;
	});
	private volatile String layoutJson = "{}";
	private volatile String title = "";
	private volatile ServerSocket server;
	private int port;
	private final Map<String, Client> clients = Collections.synchronizedMap(new HashMap<>());
	/** NET-002: every page connected now, also those not let in yet (waiting for the host's yes): closed with the room */
	private final java.util.Set<Client> open = Collections.synchronizedSet(new java.util.HashSet<>());

	public PhonePadServer(Context context, Listener listener) {
		this.context = context.getApplicationContext();
		this.listener = listener;
	}

	public void setLayout(String title, String json) {
		this.title = title;
		this.layoutJson = json;
	}

	/**
	 * Key of this run, in the QR code's address (2026-11-26 security check): without it the page and
	 * the WebSocket are refused, so another device on the same Wi-Fi cannot join by guessing the port.
	 */
	private String key = newKey();

	private static String newKey() {
		byte[] b = new byte[6];
		new java.security.SecureRandom().nextBytes(b);
		StringBuilder sb = new StringBuilder();
		for (byte x : b) sb.append(String.format("%02x", x & 0xFF));
		return sb.toString();
	}

	/** True when the request's query carries this run's key ("?k=KEY" or "&k=KEY"). */
	private boolean hasKey(String path) {
		int q = path.indexOf('?');
		if (q < 0) return false;
		for (String kv : path.substring(q + 1).split("&")) {
			if (kv.equals("k=" + key)) return true;
		}
		return false;
	}

	public synchronized boolean start() {
		if (server != null) return true;
		key = newKey();
		for (int p = PORT; p < PORT + 10; p++) {
			try {
				ServerSocket s = new ServerSocket();
				s.setReuseAddress(true);
				s.bind(new InetSocketAddress(p));
				server = s;
				port = p;
				break;
			} catch (IOException ignored) {
			}
		}
		if (server == null) return false;
		members.clear();
		removed.clear();
		denied.clear();
		inviteUntil = System.currentTimeMillis() + INVITE_MS;
		// debug tests: no host's yes needed
		if (BuildConfig.DEBUG && "auto".equals(sysProp("debug.emuvo.phoneapprove"))) ask = false;
		Thread t = new Thread(this::acceptLoop, "PhonePad");
		t.setDaemon(true);
		t.start();
		Log.d(TAG, "phone pad server on port " + port);
		return true;
	}

	private static String sysProp(String k) {
		try {
			return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k);
		} catch (Throwable t) {
			return null;
		}
	}

	public synchronized void stop() {
		ServerSocket s = server;
		server = null;
		if (s != null) writer.execute(() -> {
			try {
				s.close();
			} catch (IOException ignored) {
			}
		});
		// NET-002: also the pages still waiting for the host's yes (they kept "wait" for ever, and could be let in
		// after the room had closed)
		List<Client> all;
		synchronized (open) {
			all = new ArrayList<>(open);
		}
		for (Client c : all) {
			c.send("bye");
			c.closeLater();
		}
		members.clear();
		key = newKey(); // the closed room's invitation is never valid again
		Log.d(TAG, "room closed");
	}

	public boolean running() {
		return server != null;
	}

	public int port() {
		return port;
	}

	/** This run's key (tests read it from the log). */
	public String key() {
		return key;
	}

	public int phones() {
		return clients.size();
	}

	public String nameOf(String id) {
		Client c = clients.get(id);
		return c != null ? c.name : null;
	}

	public List<String> ids() {
		synchronized (clients) {
			return new ArrayList<>(clients.keySet());
		}
	}

	/** Tells a phone its place changed (after a swap in the Players screen). */
	public void tell(String id, String message) {
		Client c = clients.get(id);
		if (c != null) c.send(message);
	}

	/** Local network address phones can reach: Wi-Fi first, then this phone's own hotspot. */
	public static String localAddress() {
		String wifi = null, hotspot = null, other = null;
		try {
			for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!ni.isUp() || ni.isLoopback()) continue;
				String n = ni.getName().toLowerCase(Locale.ROOT);
				for (InetAddress a : Collections.list(ni.getInetAddresses())) {
					if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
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

	public String url() {
		String ip = localAddress();
		return ip == null ? null : "http://" + ip + ":" + port + "/?k=" + key;
	}

	private void acceptLoop() {
		ServerSocket s = server;
		while (s != null && !s.isClosed()) {
			try {
				Socket socket = s.accept();
				Thread t = new Thread(() -> handle(socket), "PhonePadClient");
				t.setDaemon(true);
				t.start();
			} catch (IOException e) {
				break;
			}
		}
	}

	// ------------------------------------------------------------------ HTTP

	private void handle(Socket socket) {
		try {
			socket.setTcpNoDelay(true);
			socket.setSoTimeout(10000);
			InputStream in = socket.getInputStream();
			String head = readHead(in);
			if (head == null) {
				socket.close();
				return;
			}
			String[] lines = head.split("\r\n");
			String path = requestPath(head);
			Map<String, String> headers = new HashMap<>();
			for (int i = 1; i < lines.length; i++) {
				int c = lines[i].indexOf(':');
				if (c > 0) headers.put(lines[i].substring(0, c).trim().toLowerCase(Locale.ROOT), lines[i].substring(c + 1).trim());
			}
			OutputStream out = socket.getOutputStream();
			if (!hasKey(path)) {
				out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
				out.flush();
				socket.close();
				return;
			}
			if (path.startsWith("/ws") && "websocket".equalsIgnoreCase(headers.get("upgrade"))) {
				webSocket(socket, headers.get("sec-websocket-key"));
				return;
			}
			if (path.startsWith("/?") || path.startsWith("/index")) {
				byte[] body = page().getBytes(StandardCharsets.UTF_8);
				out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n"
						+ "Content-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
				out.write(body);
			} else {
				out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
			}
			out.flush();
			socket.close();
		} catch (IOException | RuntimeException e) {
			// NET-003: whatever a device of this Wi-Fi sends, the connection ends, never the game
			try {
				socket.close();
			} catch (IOException ignored) {
			}
		}
	}

	/**
	 * NET-003: the address in a request's first line, "/" without one. (An empty request, only two line ends, has no
	 * first line at all: it threw in the connection's thread before the key was asked, which ended the game's process.)
	 */
	static String requestPath(String head) {
		int end = head.indexOf("\r\n");
		String[] req = (end < 0 ? head : head.substring(0, end)).split(" ");
		return req.length > 1 ? req[1] : "/";
	}

	private static String readHead(InputStream in) throws IOException {
		ByteArrayOutputStream b = new ByteArrayOutputStream();
		int state = 0, c;
		while ((c = in.read()) != -1) {
			b.write(c);
			if (b.size() > 16384) return null;
			if (c == '\r' && (state == 0 || state == 2)) state++;
			else if (c == '\n' && (state == 1 || state == 3)) state++;
			else state = 0;
			if (state == 4) return b.toString("ISO-8859-1");
		}
		return null;
	}

	private String page() {
		String html;
		try (InputStream is = context.getAssets().open("phonepad/index.html")) {
			ByteArrayOutputStream b = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
			html = b.toString("UTF-8");
		} catch (IOException e) {
			html = "<html><body>Emuvo</body></html>";
		}
		return html.replace("/*LAYOUT*/{}", layoutJson)
				.replace("%%TITLE%%", title.replace("&", "&amp;").replace("<", "&lt;"));
	}

	// ------------------------------------------------------------------ WebSocket

	private void webSocket(Socket socket, String key) throws IOException {
		if (key == null) {
			socket.close();
			return;
		}
		String accept;
		try {
			MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
			byte[] d = sha1.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
			accept = Base64.encodeToString(d, Base64.NO_WRAP);
		} catch (Exception e) {
			socket.close();
			return;
		}
		OutputStream out = socket.getOutputStream();
		out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
				+ "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		out.flush();
		socket.setSoTimeout(TIMEOUT_MS);
		Client client = new Client(socket);
		client.run();
	}

	private final class Client {
		final Socket socket;
		final OutputStream out;
		volatile String id, name;
		volatile boolean closed;
		/** this page's question to the host, while its answer is awaited */
		volatile Answer asking;

		Client(Socket socket) throws IOException {
			this.socket = socket;
			this.out = socket.getOutputStream();
		}

		void run() {
			open.add(this);
			try {
				InputStream in = socket.getInputStream();
				while (!closed) {
					String msg = readFrame(in);
					if (msg == null) break;
					if (!msg.isEmpty()) onMessage(msg);
				}
			} catch (SocketTimeoutException e) {
				Log.d(TAG, "phone timeout " + id);
			} catch (IOException ignored) {
			} catch (RuntimeException e) {
				// NET-001: a page's message never ends the game (this thread has no handler of its own)
				Log.w(TAG, "phone message " + id, e);
			}
			close();
		}

		private void onMessage(String msg) {
			String[] p = msg.split(" ", 3);
			switch (p[0]) {
				case "hello": {
					if (id != null || asking != null || p.length < 2) return;
					if (server == null) { // NET-002: the room closed meanwhile
						refuse("bye");
						return;
					}
					String newId = p[1].replaceAll("[^A-Za-z0-9_-]", "");
					if (newId.isEmpty()) return;
					String n = p.length > 2 ? p[2] : "";
					n = n.replaceAll("[\\p{Cntrl}<>]", "").trim();
					if (n.length() > 24) n = n.substring(0, 24);
					String nm = n.isEmpty() ? "Phone" : n;
					// FEATURE-68: removed phones stay out; new ones only while the invitation lasts
					if (removed.contains(newId) || denied.contains(newId)) {
						boolean was = denied.contains(newId);
						Log.d(TAG, "room refused " + (was ? "denied " : "removed ") + newId);
						refuse(was ? "bye denied" : "bye removed");
						return;
					}
					if (trusted.contains(newId)) members.add(newId); // the TV's paired phone («Пульт ТВ»)
					if (!members.contains(newId)) {
						if (System.currentTimeMillis() > inviteUntil) {
							Log.d(TAG, "room refused expired " + newId);
							refuse("bye expired");
							return;
						}
						if (ask) {
							send("wait");
							Log.d(TAG, "room asks " + newId + " " + nm);
							Answer answer = ok -> {
								asking = null;
								if (closed || server == null) return;
								if (!ok) {
									denied.add(newId);
									Log.d(TAG, "room denied " + newId);
									refuse("bye denied");
									return;
								}
								members.add(newId);
								admit(newId, nm);
							};
							asking = answer;
							main.post(() -> {
								// it left before the question was shown (its onAskGone may have come first)
								if (!closed) listener.onAsk(newId, nm, answer);
							});
							return;
						}
						members.add(newId);
					}
					admit(newId, nm);
					break;
				}
				case "k":
					if (id != null && p.length >= 3) {
						try {
							int code = Integer.parseInt(p[1]);
							boolean down = p[2].startsWith("1");
							// (owner, 2026-12-11 23:29: as little delay as possible) straight from this connection's
							// thread to the game, not through the main thread (which may be busy drawing the screen)
							listener.onKey(id, code, down);
						} catch (NumberFormatException ignored) {
						}
					}
					break;
				case "s":
				case "r":
					if (id != null && p.length >= 3) {
						try {
							float x = clamp(Float.parseFloat(p[1])), y = clamp(Float.parseFloat(p[2]));
							listener.onStick(id, p[0].equals("r"), x, y);
						} catch (NumberFormatException ignored) {
						}
					}
					break;
				default:
					break; // "p": keep-alive
			}
		}

		/** A member joins (or comes back): its place, from the host. */
		private void admit(String newId, String nm) {
			Client old = clients.get(newId);
			if (old != null && old != this) old.close(); // the same phone reconnected (new tab, reload)
			id = newId;
			name = nm;
			clients.put(id, this);
			String fid = id, fname = name;
			main.post(() -> {
				int s = listener.onJoin(fid, fname);
				send(s >= 0 ? "slot " + (s + 1) : "full");
			});
		}

		private void refuse(String why) {
			send(why);
			closeLater();
		}

		/** Closes after the last message went out. */
		void closeLater() {
			writer.execute(this::close);
		}

		void send(String text) {
			if (closed) return;
			writer.execute(() -> write(text));
		}

		private void write(String text) {
			if (closed) return;
			byte[] d = text.getBytes(StandardCharsets.UTF_8);
			synchronized (this) {
				try {
					out.write(0x81);
					if (d.length < 126) out.write(d.length);
					else {
						out.write(126);
						out.write(d.length >> 8);
						out.write(d.length & 0xFF);
					}
					out.write(d);
					out.flush();
				} catch (IOException ignored) {
				}
			}
		}

		private void pong(byte[] payload) {
			synchronized (this) {
				try {
					out.write(0x8A);
					out.write(payload.length);
					out.write(payload);
					out.flush();
				} catch (IOException ignored) {
				}
			}
		}

		/** One text message; "" for control frames; null when the page closed. */
		private String readFrame(InputStream in) throws IOException {
			int b0 = in.read();
			if (b0 < 0) return null;
			int b1 = in.read();
			if (b1 < 0) return null;
			int op = b0 & 0x0F;
			boolean masked = (b1 & 0x80) != 0;
			long len = frameLength(b1, in);
			if (len < 0) return null;
			byte[] mask = new byte[4];
			if (masked) for (int i = 0; i < 4; i++) mask[i] = (byte) readByte(in);
			byte[] data = new byte[(int) len];
			for (int i = 0; i < len; i++) data[i] = (byte) (readByte(in) ^ (masked ? mask[i & 3] : 0));
			if (op == 8) return null;
			if (op == 9) {
				writer.execute(() -> pong(data));
				return "";
			}
			if (op != 1) return "";
			return new String(data, StandardCharsets.UTF_8);
		}

		void close() {
			if (closed) return;
			closed = true;
			open.remove(this);
			Answer asked = asking;
			if (asked != null) {
				// NET-002: the host's question about this phone goes with it
				asking = null;
				main.post(() -> listener.onAskGone(asked));
			}
			writer.execute(() -> {
				try {
					socket.close();
				} catch (IOException ignored) {
				}
			});
			if (id != null && clients.get(id) == this) {
				clients.remove(id);
				String fid = id;
				main.post(() -> listener.onLeave(fid));
			}
		}
	}

	/** the longest message of a page (its messages are a few bytes) */
	static final int MAX_FRAME = 4096;

	/**
	 * NET-001: a frame's length from its second byte on, or -1 when it is longer than a page's message can be — also
	 * a 64-bit length with its top bit set (negative here: it passed "> 4096", and the array made for it threw in the
	 * connection's thread, which ended the game's process).
	 */
	static long frameLength(int b1, InputStream in) throws IOException {
		long len = b1 & 0x7F;
		if (len == 126) len = (readByte(in) << 8) | readByte(in);
		else if (len == 127) {
			len = 0;
			for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
		}
		return len < 0 || len > MAX_FRAME ? -1 : len;
	}

	private static int readByte(InputStream in) throws IOException {
		int c = in.read();
		if (c < 0) throw new IOException("closed");
		return c;
	}

	private static float clamp(float v) {
		if (Float.isNaN(v)) return 0;
		return Math.max(-1f, Math.min(1f, v));
	}
}
