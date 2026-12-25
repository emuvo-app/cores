/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.hardware.input.InputManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;

/**
 * Who plays as which player on the engines with their own game screens (Dolphin, N64, Flycast, ARMSX2, Play!, Arcade;
 * owner, 2026-12-13: «Бәріне қосшы» — as many players as each console takes). Player 1 is this phone: its on-screen
 * buttons and the first gamepad that is used. Every other gamepad, and the second phone with the screen, takes the
 * next free player as it comes (2, 3, 4 …, up to the engine's {@link #setMax}); a gamepad unplugged or the second phone
 * gone frees its player. One gamepad alone plays player 1 as before. android.* only (the engines' processes).
 */
public final class PlayerPorts {
	private static final String TAG = "MBTEST";
	/** the most any engine takes (ARMSX2 with both multitaps) */
	public static final int MAX = 8;
	/** the phones watching (each "stream:N", StreamHost's viewer key); STREAM alone: an engine's one viewer */
	public static final String STREAM = "stream";

	private static int max = 2;
	/**
	 * the players this phone may give besides its own (a netplay game: each phone its share of the console's ports —
	 * {@link #netShare}); null: every one up to {@link #max}
	 */
	private static int[] allowed;
	/** (owner, 2026-12-13) this game's own players (its list or the player's choice: GamePlayers), at most {@link #max} */
	private static int limit = MAX;
	/** owner[p]: who plays player p+1 (index 0: this phone, never given away) */
	private static final String[] OWNER = new String[MAX];
	/** the name shown for each player (a gamepad's, a phone's) */
	private static final String[] NAME = new String[MAX];
	/** the first gamepad's name (player 1 with the on-screen buttons), null: none used yet */
	private static String firstName;
	/** a netplay game: the phones, the game's ports, this phone, each phone's name (index = phone); phones 0: none */
	private static int netPhones, netPorts, netLocal;
	private static String[] netNames = new String[0];
	/** the gamepad playing player 1 (with the on-screen buttons) */
	private static String first;
	private static final android.util.SparseArray<String> KEY_OF_DEVICE = new android.util.SparseArray<>();
	private static boolean watching;
	private static Listener listener;
	/**
	 * (owner, 2026-12-13 17:36 «Енгіз»: the mockup «Игроки»: Wii / GameCube, N64, PS2, Dreamcast, Аркада) the ones that
	 * came when every place of the game was taken, in the order they came (key → name): their buttons play nobody
	 * ({@link #NONE}); a place set free goes to the first of them; a player can give its place to one of them.
	 */
	private static final java.util.LinkedHashMap<String, String> WAITING = new java.util.LinkedHashMap<>();
	/** a player's place can be given to one waiting (false: an engine that keeps a gamepad on its port, Flycast) */
	private static boolean swappable = true;
	/**
	 * (owner, 2026-12-13 18:01: «1 игрокты басып телефон как геймпад дегенде бірінші игрокты алу керек») the place
	 * chosen in «Игроки» for the next gamepad (KIND_PAD) or phone gamepad (KIND_PHONE): the next one of that kind takes
	 * it (who played it moves to that one's old place, else waits first in turn); -1: none chosen.
	 */
	private static int reservePort = -1;
	private static String reserveKind;
	public static final String KIND_PAD = "pad:";
	/** a phone gamepad playing player 1 (with the on-screen buttons), null: none */
	private static String one, oneName;
	/** player 1 is the on-screen buttons only: no gamepad becomes player 1 by itself */
	private static boolean touchOne;

	/** The next gamepad ({@link #KIND_PAD}) or phone gamepad ({@link PhonePads#KEY}) takes player {@code port}. */
	public static synchronized void reserve(int port, String kind) {
		reservePort = port;
		reserveKind = kind;
	}

	public static synchronized void cancelReserve() {
		reservePort = -1;
		reserveKind = null;
	}

	/** the reserved place and its kind ("port kind"), or null */
	public static synchronized String reservation() {
		return reservePort < 0 ? null : reservePort + " " + reserveKind;
	}

	/** «Игрок 1 · Экранные кнопки»: the gamepad or phone playing player 1 takes the next free place (else waits). */
	public static void touchOnly() {
		String k, n;
		synchronized (PlayerPorts.class) {
			touchOne = true;
			k = first != null ? first : one;
			n = first != null ? firstName : oneName;
			first = null;
			firstName = null;
			one = null;
			oneName = null;
		}
		if (k != null) take(k, n);
		Log.d(TAG, "players: player 1 plays the on-screen buttons only");
	}

	/** player 1's gamepad or phone now (its key), or null: the on-screen buttons only */
	public static synchronized String oneKey() {
		return first != null ? first : one;
	}

	/** the phone gamepad's name playing player 1, or null */
	public static synchronized String onePhoneName() {
		return one != null ? oneName : null;
	}

	/**
	 * {@code key} takes the reserved place {@code port}: it leaves its own place; who played {@code port} goes to that
	 * place (a swap), else waits first in turn. Called with the class locked; the listener is told after.
	 */
	private static void takeReserved(String key, String name, int port, java.util.List<Object[]> told) {
		int from = key.equals(first) || key.equals(one) ? 0 : indexOf(key);
		WAITING.remove(key);
		String oldKey, oldName;
		if (port == 0) {
			oldKey = first != null ? first : one;
			oldName = first != null ? firstName : oneName;
			first = null;
			firstName = null;
			one = null;
			oneName = null;
			if (key.startsWith(KIND_PAD)) {
				first = key;
				firstName = name;
			} else {
				one = key;
				oneName = name;
			}
			touchOne = false;
		} else {
			oldKey = OWNER[port];
			oldName = NAME[port];
			OWNER[port] = key;
			NAME[port] = name;
			told.add(new Object[]{port, null});
			told.add(new Object[]{port, name});
		}
		if (from > 0) {
			OWNER[from] = null;
			NAME[from] = null;
			told.add(new Object[]{from, null});
		} else if (from == 0 && port != 0) {
			if (key.equals(first)) {
				first = null;
				firstName = null;
			} else {
				one = null;
				oneName = null;
			}
		}
		if (oldKey != null && !oldKey.equals(key)) {
			if (from > 0) {
				OWNER[from] = oldKey;
				NAME[from] = oldName;
				told.add(new Object[]{from, oldName});
			} else if (from == 0) {
				if (oldKey.startsWith(KIND_PAD)) {
					first = oldKey;
					firstName = oldName;
				} else {
					one = oldKey;
					oneName = oldName;
				}
			} else {
				java.util.LinkedHashMap<String, String> rest = new java.util.LinkedHashMap<>(WAITING);
				WAITING.clear();
				WAITING.put(oldKey, oldName == null ? "" : oldName);
				WAITING.putAll(rest);
			}
		}
		reservePort = -1;
		reserveKind = null;
		Log.d(TAG, "players: " + key + " (" + name + ") takes the chosen player " + (port + 1));
	}

	private static void tell(java.util.List<Object[]> told) {
		Listener l = listener;
		if (l == null) return;
		for (Object[] t : told) l.onPlayer((Integer) t[0], (String) t[1], t[1] != null);
	}

	/** «Освободить место»: who plays player {@code port} (not 1) waits, last in turn; the place is free. */
	public static void toWaiting(int port) {
		synchronized (PlayerPorts.class) {
			if (port <= 0 || port >= MAX || OWNER[port] == null) return;
			WAITING.put(OWNER[port], NAME[port] == null ? "" : NAME[port]);
			OWNER[port] = null;
			NAME[port] = null;
		}
		Listener l = listener;
		if (l != null) l.onPlayer(port, null, false);
	}

	/** where the game's number of places comes from: 0 not said, 1 the games list, 2 the console's most */
	private static int limitSource;

	public static synchronized void setLimitSource(int source) {
		limitSource = source;
	}

	public static synchronized int limitSource() {
		return limitSource;
	}

	/** a gamepad's or a phone's input that has no place in the game (it waits): play nobody */
	public static final int NONE = -1;

	/** told when a player comes or goes (on the thread that made the change) */
	public interface Listener {
		void onPlayer(int port, String who, boolean came);
	}

	private PlayerPorts() {
	}

	/**
	 * This game's most players (its console's ports). {@code fresh}: a new game — nobody but player 1; a new screen
	 * of the same game (a turn of the screen, back from the menu) keeps who plays whom.
	 */
	public static synchronized void setMax(Context c, int players, boolean fresh, Listener l) {
		max = Math.max(1, Math.min(MAX, players));
		if (fresh) {
			allowed = null;
			limit = MAX;
			java.util.Arrays.fill(NAME, null);
			firstName = null;
			netPhones = 0;
			netNames = new String[0];
			java.util.Arrays.fill(OWNER, null);
			first = null;
			KEY_OF_DEVICE.clear();
			WAITING.clear();
			swappable = true;
			limitSource = 0;
			reservePort = -1;
			reserveKind = null;
			one = null;
			oneName = null;
			touchOne = false;
		}
		listener = l;
		watch(c);
	}

	/** (MEM-004) The game screen is gone: its listener (which holds the screen) goes; a newer screen's one stays. */
	public static synchronized void forget(Listener l) {
		if (l != null && listener == l) listener = null;
	}

	public static synchronized int max() {
		return max;
	}

	/** The players this game has (its own count, at most the console's). */
	public static synchronized int players() {
		return Math.max(1, Math.min(max, limit));
	}

	/**
	 * (owner, 2026-12-13: «ойында 2 ойыншы ғана болып 4-еу кіріп конфликт болмасын») this game's own number of players:
	 * no one joins past it, and players already past it let go.
	 */
	public static void setLimit(int players) {
		java.util.List<String> gone = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			limit = Math.max(1, Math.min(MAX, players));
			for (int p = limit; p < max; p++) if (OWNER[p] != null) gone.add(OWNER[p]);
		}
		for (String k : gone) {
			String name;
			synchronized (PlayerPorts.class) {
				int p = indexOf(k);
				name = p >= 0 ? NAME[p] : null;
			}
			release(k);
			synchronized (PlayerPorts.class) {
				WAITING.put(k, name == null ? "" : name);
			}
		}
		// more places than before (the games list found later): the ones waiting take them, in turn
		java.util.List<Object[]> came = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			for (int p = 1; p < Math.min(max, limit) && !WAITING.isEmpty(); p++) {
				if (OWNER[p] != null || !isAllowed(p)) continue;
				java.util.Map.Entry<String, String> w = WAITING.entrySet().iterator().next();
				WAITING.remove(w.getKey());
				OWNER[p] = w.getKey();
				NAME[p] = w.getValue();
				came.add(new Object[]{p, w.getValue()});
			}
		}
		Listener l = listener;
		if (l != null) for (Object[] x : came) l.onPlayer((Integer) x[0], (String) x[1], true);
		Log.d(TAG, "players: this game has " + players + " players");
	}

	/**
	 * The player (0-based port) of a gamepad's input: 0 for the first gamepad used, the player it was given otherwise,
	 * {@link #NONE} while it waits for a place (every place of the game taken).
	 */
	public static int padPort(InputDevice d) {
		if (d == null) return 0;
		String key = "pad:" + (d.getDescriptor() != null ? d.getDescriptor() : String.valueOf(d.getId()));
		int port;
		java.util.List<Object[]> told = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			KEY_OF_DEVICE.put(d.getId(), key);
			// the place chosen in «Игроки» for the next gamepad: this one, at its first press
			if (reservePort >= 0 && KIND_PAD.equals(reserveKind)) {
				int at = key.equals(first) ? 0 : indexOf(key);
				if (at != reservePort) {
					takeReserved(key, d.getName(), reservePort, told);
					port = key.equals(first) ? 0 : indexOf(key);
				} else {
					reservePort = -1;
					reserveKind = null;
					port = at;
				}
			} else {
				port = -2;
			}
			if (port == -2) {
				if (key.equals(first) || (first == null && one == null && !touchOne)) {
					first = key;
					firstName = d.getName();
					return 0;
				}
				port = indexOf(key);
				if (port >= 0) return port;
			}
		}
		if (port != -2) {
			tell(told);
			return port;
		}
		return take(key, d.getName());
	}

	/** A player for {@code key} (the next free one), or {@link #NONE} when none is free: it waits. */
	public static int take(String key, String name) {
		int port;
		java.util.List<Object[]> told = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			if (key.equals(one)) return 0;
			// the place chosen in «Игроки» for the next phone gamepad (or gamepad: «Экранные кнопки» moved it here)
			if (reservePort >= 0 && reserveKind != null && key.startsWith(reserveKind)) {
				takeReserved(key, name, reservePort, told);
				port = key.equals(one) || key.equals(first) ? 0 : indexOf(key);
			} else {
				port = -2;
			}
		}
		if (port != -2) {
			tell(told);
			return port;
		}
		synchronized (PlayerPorts.class) {
			port = indexOf(key);
			if (port >= 0) return port;
			port = -1;
			// one waiting already: a place set free went to the first of them, the others keep waiting in turn
			if (WAITING.containsKey(key)) {
				WAITING.put(key, name == null ? "" : name);
				return NONE;
			}
			for (int p = 1; p < Math.min(max, limit); p++) {
				if (OWNER[p] == null && isAllowed(p)) {
					OWNER[p] = key;
					NAME[p] = name;
					port = p;
					break;
				}
			}
		}
		if (port < 0) {
			synchronized (PlayerPorts.class) {
				WAITING.put(key, name == null ? "" : name);
			}
			Log.d(TAG, "players: no free player for " + key + " (" + players() + " taken): it waits");
			return NONE;
		}
		Log.d(TAG, "players: " + key + " (" + name + ") plays player " + (port + 1));
		Listener l = listener;
		if (l != null) l.onPlayer(port, name, true);
		return port;
	}

	/** The player of {@code key} now, or -1. */
	public static synchronized int portOf(String key) {
		if (key.equals(one)) return 0;
		return indexOf(key);
	}

	/** The player of gamepad {@code deviceId} now: its port, -1 while it waits for a place, -2 when never seen. */
	public static synchronized int portOfDevice(int deviceId) {
		String key = KEY_OF_DEVICE.get(deviceId);
		if (key == null) return -2;
		if (key.equals(first)) return 0;
		return indexOf(key);
	}

	/** {@code key} left: its player is free again. */
	public static void release(String key) {
		int port;
		String next = null, nextName = null;
		synchronized (PlayerPorts.class) {
			WAITING.remove(key);
			if (key.equals(one)) {
				one = null;
				oneName = null;
			}
			port = indexOf(key);
			if (port > 0) {
				OWNER[port] = null;
				NAME[port] = null;
				// the first one waiting takes the place set free
				if (!WAITING.isEmpty() && port < Math.min(max, limit) && isAllowed(port)) {
					java.util.Map.Entry<String, String> w = WAITING.entrySet().iterator().next();
					next = w.getKey();
					nextName = w.getValue();
					WAITING.remove(next);
					OWNER[port] = next;
					NAME[port] = nextName;
				}
			}
			if (key.equals(first)) {
				first = null;
				firstName = null;
			}
		}
		if (port > 0) {
			Log.d(TAG, "players: " + key + " left player " + (port + 1) + (next != null ? ", " + next + " takes it" : ""));
			Listener l = listener;
			if (l != null) {
				l.onPlayer(port, null, false);
				if (next != null) l.onPlayer(port, nextName, true);
			}
		}
	}

	/** The ones waiting for a place (key → name), in turn. */
	public static synchronized java.util.LinkedHashMap<String, String> waiting() {
		return new java.util.LinkedHashMap<>(WAITING);
	}

	/** The key playing player {@code port} (0-based), or null. */
	public static synchronized String ownerKey(int port) {
		return port >= 0 && port < MAX ? OWNER[port] : null;
	}

	/** (Flycast: a gamepad stays on its port) a player's place cannot be given to another. */
	public static synchronized void setSwappable(boolean can) {
		swappable = can;
	}

	public static synchronized boolean swappable() {
		return swappable;
	}

	/**
	 * Player {@code port} (0-based, not this phone's) gives its place to {@code waitingKey}: the one playing waits
	 * (first in turn), the one waiting plays. False when it cannot (no such player or one waiting, Flycast).
	 */
	public static boolean swap(int port, String waitingKey) {
		String oldName, newName;
		synchronized (PlayerPorts.class) {
			if (!swappable || port <= 0 || port >= MAX || OWNER[port] == null || !WAITING.containsKey(waitingKey)) return false;
			String old = OWNER[port];
			oldName = NAME[port];
			newName = WAITING.remove(waitingKey);
			java.util.LinkedHashMap<String, String> rest = new java.util.LinkedHashMap<>(WAITING);
			WAITING.clear();
			WAITING.put(old, oldName == null ? "" : oldName);
			WAITING.putAll(rest);
			OWNER[port] = waitingKey;
			NAME[port] = newName;
		}
		Log.d(TAG, "players: " + newName + " takes player " + (port + 1) + " from " + oldName);
		Listener l = listener;
		if (l != null) {
			l.onPlayer(port, null, false);
			l.onPlayer(port, newName, true);
		}
		return true;
	}

	/** Every player whose key starts with {@code prefix} left (the stream stopped: all its viewers). */
	public static void releaseAll(String prefix) {
		java.util.List<String> gone = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			for (int p = 1; p < max; p++) if (OWNER[p] != null && OWNER[p].startsWith(prefix)) gone.add(OWNER[p]);
			for (String k : WAITING.keySet()) if (k.startsWith(prefix)) gone.add(k);
		}
		for (String k : gone) release(k);
	}

	/** The keys of the players whose key starts with {@code prefix}, with their ports. */
	public static synchronized java.util.Map<String, Integer> portsOf(String prefix) {
		java.util.Map<String, Integer> m = new java.util.LinkedHashMap<>();
		for (int p = 1; p < max; p++) if (OWNER[p] != null && OWNER[p].startsWith(prefix)) m.put(OWNER[p], p);
		return m;
	}

	/** The names of the players taken now (index = port). */
	public static synchronized String[] names() {
		return NAME.clone();
	}

	/** The first gamepad's name (player 1 with the on-screen buttons), or null. */
	public static synchronized String firstPadName() {
		return firstName;
	}

	/** A netplay game started: the phones, the game's ports, this phone, each phone's name (for «Игроки»). */
	public static synchronized void setNet(int phones, int ports, int local, String[] names) {
		netPhones = phones;
		netPorts = ports;
		netLocal = local;
		netNames = names != null ? names.clone() : new String[0];
	}

	/** This phone's own player in the netplay game (its port), 0 the game phone or no netplay. */
	public static synchronized int netLocalPort() {
		return netPhones > 0 ? Math.max(0, netLocal) : 0;
	}

	/** The phones of the netplay game now, 0: none. */
	public static synchronized int netPhones() {
		return netPhones;
	}

	/**
	 * Who plays a port of a netplay game on another phone: {phone, isItsOwn} (its own port, or one of its share: a
	 * gamepad or a phone watching it), null: this phone's or no netplay.
	 */
	public static synchronized int[] netOwner(int port) {
		if (netPhones <= 0 || port >= netPorts) return null;
		int owner = port < netPhones ? port : (port - netPhones) % netPhones;
		if (owner == netLocal) return null;
		return new int[]{owner, port < netPhones ? 1 : 0};
	}

	/** A netplay phone's name (as the others see it), or null. */
	public static synchronized String netName(int phone) {
		return phone >= 0 && phone < netNames.length ? netNames[phone] : null;
	}

	/** The game's ports in a netplay game (0: none). */
	public static synchronized int netPorts() {
		return netPhones > 0 ? netPorts : 0;
	}

	/** The players taken now (index = port; 0 is this phone). */
	public static synchronized String[] owners() {
		return OWNER.clone();
	}

	private static boolean isAllowed(int p) {
		if (allowed == null) return true;
		for (int a : allowed) if (a == p) return true;
		return false;
	}

	/**
	 * (owner, 2026-12-13: netplay and streaming together) a netplay game: this phone gives only {@code ports} (its
	 * share); players it gave elsewhere before let go. Null: every player again.
	 */
	public static void setAllowed(int[] ports) {
		java.util.List<String> gone = new java.util.ArrayList<>();
		synchronized (PlayerPorts.class) {
			allowed = ports == null ? null : ports.clone();
			for (int p = 1; p < max; p++) if (OWNER[p] != null && !isAllowed(p)) gone.add(OWNER[p]);
		}
		for (String k : gone) release(k);
		Log.d(TAG, "players: this phone gives " + (ports == null ? "every player" : java.util.Arrays.toString(ports)));
	}

	/**
	 * The console's ports of one phone in a netplay game of {@code phones} phones, the console having {@code ports}:
	 * phone k plays port k, the ports past the phones go round the phones in turn (two phones on four ports: 0 and 2,
	 * 1 and 3). The same on every phone, so the game runs the same everywhere.
	 */
	public static int[] netShare(int phones, int ports, int phone) {
		java.util.List<Integer> l = new java.util.ArrayList<>();
		for (int p = 0; p < ports; p++) {
			int owner = p < phones ? p : (p - phones) % phones;
			if (owner == phone) l.add(p);
		}
		int[] a = new int[l.size()];
		for (int i = 0; i < a.length; i++) a[i] = l.get(i);
		return a;
	}

	private static int indexOf(String key) {
		for (int p = 1; p < max; p++) if (key.equals(OWNER[p])) return p;
		return -1;
	}

	/** an unplugged gamepad frees its player */
	private static void watch(Context c) {
		if (watching) return;
		try {
			InputManager im = (InputManager) c.getApplicationContext().getSystemService(Context.INPUT_SERVICE);
			im.registerInputDeviceListener(new InputManager.InputDeviceListener() {
				@Override
				public void onInputDeviceAdded(int id) {
				}

				@Override
				public void onInputDeviceRemoved(int id) {
					String key;
					synchronized (PlayerPorts.class) {
						key = KEY_OF_DEVICE.get(id);
						KEY_OF_DEVICE.remove(id);
					}
					if (key != null) release(key);
				}

				@Override
				public void onInputDeviceChanged(int id) {
				}
			}, new Handler(Looper.getMainLooper()));
			watching = true;
		} catch (RuntimeException e) {
			Log.w(TAG, "players: input devices", e);
		}
	}
}
