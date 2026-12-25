/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Who else plays this game here» (owner, 2026-12-13 21:31: in «Игроки» the friend shows at once, as soon as he opens
 * the same game on the same Wi-Fi, before anyone taps anything in the game's own menu). While a game that can be played
 * together runs, this phone says so on the network (NSD {@link #TYPE}: the kind — java, psp —, the game, the phone's
 * name and address, its role) and listens for the other phones that say the same. One game at a time, process-wide.
 * Nothing is sent but these few words; the games themselves connect as before.
 */
public final class LanPresence {
	public static final String TYPE = "_emuvo-here._tcp.";
	private static final String TAG = "MBTEST";
	/** NSD needs a port: nothing listens on it */
	private static final int PORT = 27399;

	/** another phone with the same game */
	public static final class Peer {
		public final String name, address, role;
		/** when it was last heard (elapsedRealtime) */
		long seen;
		/** heard by UDP: then only UDP says it is still here (NSD answers from its cache long after it left) */
		boolean udp;

		Peer(String name, String address, String role) {
			this.name = name;
			this.address = address;
			this.role = role;
		}
	}

	private static final Map<String, Peer> PEERS = new LinkedHashMap<>();
	/** the phones that said they left, and when: NSD's cache does not bring them back for a while */
	private static final Map<String, Long> LEFT = new java.util.HashMap<>();
	private static final long LEFT_MS = 60_000;
	private static final Handler MAIN = new Handler(Looper.getMainLooper());
	private static Context app;
	private static String kind, game, role = "", id, registeredAddress;
	private static NsdManager.RegistrationListener reg;
	private static NsdManager.DiscoveryListener disc;

	private LanPresence() {
	}

	/**
	 * This phone plays {@code gameKey} of {@code kind} («java», «psp»): it is announced and the others are listened for.
	 * Called again with the same game: only a new role (or a new network) is announced again.
	 */
	public static synchronized void start(Context c, String kind, String gameKey, String role) {
		app = c.getApplicationContext();
		String g = key(gameKey);
		String r = role == null ? "" : role;
		boolean same = kind.equals(LanPresence.kind) && g.equals(game);
		if (same && r.equals(LanPresence.role) && reg != null && sameAddress()) return;
		if (!same) {
			stop();
			LanPresence.kind = kind;
			game = g;
		}
		LanPresence.role = r;
		announce();
		if (disc == null) listen();
		MAIN.removeCallbacks(LOOK);
		MAIN.postDelayed(LOOK, LOOK_MS);
		udpStart();
	}

	/** the network may have changed (Wi-Fi on, another Wi-Fi): announced again with the new address */
	public static synchronized void refresh() {
		if (kind == null || app == null) return;
		if (!sameAddress()) {
			announce();
			stopListening();
			listen();
		}
	}

	public static synchronized void stop() {
		if (app != null) {
			NsdManager nm = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
			if (reg != null) {
				try {
					nm.unregisterService(reg);
				} catch (RuntimeException ignored) {
				}
			}
		}
		reg = null;
		registeredAddress = null;
		MAIN.removeCallbacks(LOOK);
		udpStop();
		stopListening();
		kind = null;
		game = null;
		role = "";
	}

	/**
	 * (owner, 2026-12-13 23:04: a phone that left the game stayed on the other one's list) a phone not heard again
	 * this long is gone: the network is looked at again every {@link #LOOK_MS}, and a phone that left does not answer
	 */
	private static final long GONE_MS = 15_000, LOOK_MS = 6_000, UDP_GONE_MS = 7_000;

	/** the other phones with this game now (each once) */
	public static List<Peer> peers() {
		long now = android.os.SystemClock.elapsedRealtime();
		synchronized (PEERS) {
			List<Peer> l = new ArrayList<>();
			for (java.util.Iterator<Peer> it = PEERS.values().iterator(); it.hasNext(); ) {
				Peer p = it.next();
				if (now - p.seen > (p.udp ? UDP_GONE_MS : GONE_MS)) it.remove();
				else l.add(p);
			}
			return l;
		}
	}

	/** every {@link #LOOK_MS} the search starts again: the phones still here are found (and heard) again */
	private static final Runnable LOOK = new Runnable() {
		@Override
		public void run() {
			synchronized (LanPresence.class) {
				if (kind == null || app == null) return;
				if (disc != null) {
					try {
						((NsdManager) app.getSystemService(Context.NSD_SERVICE)).stopServiceDiscovery(disc);
					} catch (RuntimeException ignored) {
					}
					disc = null;
				}
				listen();
			}
			MAIN.postDelayed(this, LOOK_MS);
		}
	};

	// ------------------------------------------------------------------ inside

	private static String key(String s) {
		String t = s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
		return t.length() > 60 ? t.substring(0, 60) : t;
	}

	private static boolean sameAddress() {
		String a = PspAdhoc.localAddress();
		return a == null ? registeredAddress == null : a.equals(registeredAddress);
	}

	/** this install's own mark (never another phone's) */
	private static synchronized String id() {
		if (id == null) {
			java.io.File f = new java.io.File(app.getFilesDir(), "lan-id.txt");
			String t = f.isFile() ? LanPair.readText(f) : null;
			if (t == null || t.trim().length() < 8) {
				t = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
				try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
					out.write(t.getBytes(StandardCharsets.UTF_8));
				} catch (java.io.IOException ignored) {
				}
			}
			id = t.trim();
		}
		return id;
	}

	private static void announce() {
		NsdManager nm = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
		if (reg != null) {
			try {
				nm.unregisterService(reg);
			} catch (RuntimeException ignored) {
			}
			reg = null;
		}
		String address = PspAdhoc.localAddress();
		registeredAddress = address;
		if (address == null) return; // no Wi-Fi: nothing to say yet (refresh says it later)
		try {
			NsdServiceInfo si = new NsdServiceInfo();
			si.setServiceName("emuvo-" + id());
			si.setServiceType(TYPE);
			si.setPort(PORT);
			si.setAttribute("i", id());
			si.setAttribute("k", kind);
			si.setAttribute("g", game);
			String n = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL;
			si.setAttribute("n", n.length() > 40 ? n.substring(0, 40) : n);
			si.setAttribute("a", address);
			si.setAttribute("r", role);
			si.setAttribute("s", LanMark.mark(kind, game, nsdBody(id(), kind, game, n.length() > 40 ? n.substring(0, 40) : n, address, role)));
			reg = new NsdManager.RegistrationListener() {
				@Override public void onRegistrationFailed(NsdServiceInfo x, int e) { Log.d(TAG, "lan presence: failed " + e); }
				@Override public void onUnregistrationFailed(NsdServiceInfo x, int e) { }
				@Override public void onServiceRegistered(NsdServiceInfo x) { Log.d(TAG, "lan presence: " + kind + " «" + game + "» " + role + " at " + address); }
				@Override public void onServiceUnregistered(NsdServiceInfo x) { }
			};
			nm.registerService(si, NsdManager.PROTOCOL_DNS_SD, reg);
		} catch (RuntimeException e) {
			reg = null;
			Log.d(TAG, "lan presence: " + e);
		}
	}

	private static void listen() {
		NsdManager nm = (NsdManager) app.getSystemService(Context.NSD_SERVICE);
		disc = new NsdManager.DiscoveryListener() {
			@Override public void onStartDiscoveryFailed(String t, int e) { }
			@Override public void onStopDiscoveryFailed(String t, int e) { }
			@Override public void onDiscoveryStarted(String t) { }
			@Override public void onDiscoveryStopped(String t) { }

			@Override
			public void onServiceLost(NsdServiceInfo si) {
				// (the phone's mark is in its service name: emuvo-<mark>)
				String n = si.getServiceName();
				synchronized (PEERS) {
					PEERS.remove(n.startsWith("emuvo-") ? n.substring(6) : n);
				}
			}

			@Override
			public void onServiceFound(NsdServiceInfo si) {
				Log.d(TAG, "lan presence: found " + si.getServiceName());
				resolve(nm, si, 5);
			}
		};
		try {
			nm.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, disc);
		} catch (RuntimeException e) {
			disc = null;
		}
	}

	private static void stopListening() {
		if (disc != null && app != null) {
			try {
				((NsdManager) app.getSystemService(Context.NSD_SERVICE)).stopServiceDiscovery(disc);
			} catch (RuntimeException ignored) {
			}
		}
		disc = null;
		synchronized (PEERS) {
			PEERS.clear();
		}
	}

	/** (one resolve at a time on older Androids: a busy one is tried again a little later) */
	private static void resolve(NsdManager nm, NsdServiceInfo si, int tries) {
		try {
			nm.resolveService(si, new NsdManager.ResolveListener() {
				@Override
				public void onResolveFailed(NsdServiceInfo x, int e) {
					Log.d(TAG, "lan presence: resolve " + si.getServiceName() + " failed " + e + (tries > 0 ? ", again" : ""));
					if (tries > 0) MAIN.postDelayed(() -> resolve(nm, si, tries - 1), 700 + (long) (Math.random() * 600));
				}

				@Override
				public void onServiceResolved(NsdServiceInfo x) {
					String i = attr(x, "i");
					String k, g;
					synchronized (LanPresence.class) {
						k = kind;
						g = game;
					}
					if (i.isEmpty() || i.equals(id())) return;
					if (k == null || !k.equals(attr(x, "k")) || !g.equals(attr(x, "g"))) {
						Log.d(TAG, "lan presence: " + attr(x, "n") + " plays another game: " + attr(x, "k") + " «" + attr(x, "g") + "»");
						return;
					}

					String a = attr(x, "a");
					String n = attr(x, "n");
					if (!LanMark.marked(k, g, nsdBody(i, k, g, n, a, attr(x, "r")), attr(x, "s"))) {
						Log.d(TAG, "lan presence: unmarked announcement " + si.getServiceName() + " not taken");
						return;
					}
					if (a.isEmpty() && x.getHost() != null) a = x.getHost().getHostAddress();
					synchronized (PEERS) {
						// (owner, 2026-12-14 00:11: a phone that left stayed on Samsung's list) Samsung's NSD answers from its
						// cache for a long time after the phone left: a phone heard by UDP is kept only by UDP, and one
						// that said it left is not brought back by NSD for a minute
						long now = android.os.SystemClock.elapsedRealtime();
						Long left = LEFT.get(i);
						if (left != null && now - left < LEFT_MS) return;
						Peer had = PEERS.get(i);
						if (had != null && had.udp) return;
						Peer peer = new Peer(n.isEmpty() ? a : n, a, attr(x, "r"));
						peer.seen = now;
						if (had == null) Log.d(TAG, "lan presence: here " + peer.name + " at " + a + " " + peer.role);
						PEERS.put(i, peer);
					}
				}
			});
		} catch (RuntimeException ignored) {
		}
	}

	private static String nsdBody(String i, String k, String g, String n, String a, String r) {
		return "nsd\n" + i + "\n" + k + "\n" + g + "\n" + n + "\n" + a + "\n" + r;
	}

	private static String attr(NsdServiceInfo si, String k) {
		byte[] v = si.getAttributes() == null ? null : si.getAttributes().get(k);
		return v == null ? "" : new String(v, StandardCharsets.UTF_8);
	}

	// ------------------------------------------------------------------ the same words by UDP broadcast
	// (owner, 2026-12-13 23:15: one phone saw the other, the other did not: Android's NSD does not always resolve
	// another make's announcement) every 2 s each phone says it by broadcast on the Wi-Fi, and listens

	private static final int UDP_PORT = 27398;
	private static final String UDP_MAGIC = "EMUVO-HERE";
	private static java.net.DatagramSocket udp;
	private static Thread udpOut;
	private static android.net.wifi.WifiManager.MulticastLock multicast;

	private static synchronized void udpStart() {
		if (udp != null) return;
		java.net.DatagramSocket so;
		try {
			so = new java.net.DatagramSocket(null);
			so.setReuseAddress(true);
			so.setBroadcast(true);
			so.bind(new java.net.InetSocketAddress(UDP_PORT));
		} catch (java.io.IOException | RuntimeException e) {
			Log.d(TAG, "lan presence: udp " + e);
			return;
		}
		udp = so;
		// (owner, 2026-12-13 23:40: on Samsung the other phone came and went only after a while, on the Poco at once)
		// the Wi-Fi passes broadcast and multicast packets on to the app only while it holds this lock
		try {
			android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
			if (wm != null) {
				multicast = wm.createMulticastLock("emuvo:lan-presence");
				multicast.setReferenceCounted(false);
				multicast.acquire();
			}
		} catch (RuntimeException e) {
			multicast = null;
			Log.d(TAG, "lan presence: no multicast lock " + e);
		}
		Thread in = new Thread(() -> {
			byte[] buf = new byte[1024];
			while (!so.isClosed()) {
				try {
					java.net.DatagramPacket pk = new java.net.DatagramPacket(buf, buf.length);
					so.receive(pk);
					heard(new String(pk.getData(), 0, pk.getLength(), StandardCharsets.UTF_8), pk.getAddress());
				} catch (java.io.IOException | RuntimeException e) {
					if (so.isClosed()) return;
				}
			}
		}, "EmuvoLanHereIn");
		in.setDaemon(true);
		in.start();
		udpOut = new Thread(() -> {
			while (!so.isClosed()) {
				try {
					String msg;
					synchronized (LanPresence.class) {
						String a = PspAdhoc.localAddress();
						msg = kind == null || a == null ? null : UDP_MAGIC + "\n" + id() + "\n" + kind + "\n" + game + "\n"
								+ (android.os.Build.MODEL == null ? "" : android.os.Build.MODEL) + "\n" + a + "\n" + role
								+ "\n" + System.currentTimeMillis() / 1000;
						if (msg != null) msg = msg + "\n" + LanMark.mark(kind, game, msg);
					}
					if (msg != null) {
						byte[] d = msg.getBytes(StandardCharsets.UTF_8);
						for (java.net.InetAddress b : broadcasts()) {
							try {
								so.send(new java.net.DatagramPacket(d, d.length, b, UDP_PORT));
							} catch (java.io.IOException ignored) {
								// (one address refused: the others still)
							}
						}
					}
					Thread.sleep(2000);
				} catch (InterruptedException e) {
					return;
				} catch (RuntimeException e) {
					if (so.isClosed()) return;
				}
			}
		}, "EmuvoLanHereOut");
		udpOut.setDaemon(true);
		udpOut.start();
	}

	private static synchronized void udpStop() {
		if (multicast != null) {
			try {
				multicast.release();
			} catch (RuntimeException ignored) {
			}
			multicast = null;
		}
		java.net.DatagramSocket so = udp;
		if (so != null) {
			// «this phone left»: the others take it off their list at once (then the socket closes)
			String left = "EMUVO-BYE\n" + id() + "\n" + System.currentTimeMillis() / 1000;
			left = left + "\n" + (kind == null ? "" : LanMark.mark(kind, game, left));
			byte[] d = left.getBytes(StandardCharsets.UTF_8);
			Thread bye = new Thread(() -> {
				for (java.net.InetAddress b : broadcasts()) {
					try {
						so.send(new java.net.DatagramPacket(d, d.length, b, UDP_PORT));
					} catch (java.io.IOException | RuntimeException ignored) {
					}
				}
				so.close();
			}, "EmuvoLanBye");
			bye.setDaemon(true);
			bye.start();
		}
		udp = null;
		if (udpOut != null) udpOut.interrupt();
		udpOut = null;
	}

	/** the Wi-Fi's (and the hotspot's) broadcast addresses, and 255.255.255.255 */
	private static List<java.net.InetAddress> broadcasts() {
		List<java.net.InetAddress> l = new ArrayList<>();
		try {
			for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
				if (!ni.isUp() || ni.isLoopback()) continue;
				String n = ni.getName().toLowerCase(java.util.Locale.ROOT);
				if (n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("tun") || n.startsWith("dummy")) continue;
				for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
					if (ia.getBroadcast() != null && !l.contains(ia.getBroadcast())) l.add(ia.getBroadcast());
				}
			}
			l.add(java.net.InetAddress.getByName("255.255.255.255"));
		} catch (Exception ignored) {
		}
		return l;
	}

	/** a phone's words by UDP: the same as its NSD announcement */
	private static void heard(String msg, java.net.InetAddress from) {
		String[] w = msg.split("\n", -1);
		String k, g;
		synchronized (LanPresence.class) {
			k = kind;
			g = game;
		}
		if (k == null || g == null) return;
		// the last word is the mark over all the words before it
		int cut = msg.lastIndexOf('\n');
		if (cut < 0 || !LanMark.marked(k, g, msg.substring(0, cut), w[w.length - 1]) || !LanMark.fresh(w[w.length - 2])) return;
		if (w.length >= 4 && "EMUVO-BYE".equals(w[0])) {
			boolean was;
			synchronized (PEERS) {
				was = PEERS.remove(w[1]) != null;
				LEFT.put(w[1], android.os.SystemClock.elapsedRealtime());
			}
			if (was) Log.d(TAG, "lan presence: left " + w[1]);
			return;
		}
		if (w.length < 9 || !UDP_MAGIC.equals(w[0])) return;
		String i = w[1];
		if (i.isEmpty() || i.equals(id()) || !k.equals(w[2]) || !g.equals(w[3])) return;
		String a = !w[5].isEmpty() ? w[5] : from.getHostAddress();
		Peer peer = new Peer(w[4].isEmpty() ? a : w[4], a, w[6]);
		peer.seen = android.os.SystemClock.elapsedRealtime();
		peer.udp = true;
		boolean fresh;
		synchronized (PEERS) {
			fresh = !PEERS.containsKey(i);
			LEFT.remove(i); // it is here again
			PEERS.put(i, peer);
		}
		if (fresh) Log.d(TAG, "lan presence: here (udp) " + peer.name + " at " + a + " " + peer.role);
	}

	/** «192.168.1.9» before «192.168.1.10»: each part as a number; who has the smallest address leads */
	public static int compareAddress(String x, String y) {
		String[] a = x.split("\\."), b = y.split("\\.");
		for (int i = 0; i < Math.min(a.length, b.length); i++) {
			int d;
			try {
				d = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
			} catch (NumberFormatException e) {
				d = a[i].compareTo(b[i]);
			}
			if (d != 0) return d;
		}
		return Integer.compare(a.length, b.length);
	}
}
