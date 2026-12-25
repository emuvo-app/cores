/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * How many players a game itself has (owner, 2026-12-13: «ойында 2 ойыншы ғана болып 4-еу кіріп конфликт болмасын»):
 * from a list of the games of its console, kept on the phone — downloaded once, like the covers, never in the app —
 * or the player's own choice («Игроков в этой игре»), which comes first. N64: libretro's maxusers list by the ROM's
 * CRC32; GameCube / Wii and PS2: GameTDB by the game's id / disc serial. A game not in a list (and Dreamcast, Arcade,
 * which have none): the console's number. Each list kept as "id\tplayers" lines (tens to hundreds of KB).
 * android.* only (the engines' processes).
 */
public final class GamePlayers {
	private static final String TAG = "MBTEST";
	private static final String PREFS = "mb_game_players";
	private static final String MAXUSERS = "https://raw.githubusercontent.com/libretro/libretro-database/master/metadat/maxusers/";
	private static final String GAMETDB = "https://www.gametdb.com/";
	/** the lists: N64 by CRC32, GameCube / Wii by game id, PS2 by disc serial */
	public static final String N64 = "n64", WII = "wii", PS2 = "ps2";
	/** libretro's maxusers lists of the libretro consoles (by the ROM's CRC32) */
	public static final String MD = "md", SNES = "snes";
	private static final Map<String, Map<String, Integer>> LOADED = new HashMap<>();
	private static final Handler MAIN = new Handler(Looper.getMainLooper());

	/** told on the main thread: the game's own players, 0 when no list knows it */
	public interface Found {
		void players(int n);
	}

	private GamePlayers() {
	}

	// ------------------------------------------------------------------ the player's own choice

	/** The player's choice for this game, 0: automatic (the list's, or the console's). */
	public static int chosen(Context c, String gameKey) {
		if (gameKey == null) return 0;
		return prefs(c).getInt("n_" + gameKey, 0);
	}

	public static void choose(Context c, String gameKey, int players) {
		if (gameKey == null) return;
		prefs(c).edit().putInt("n_" + gameKey, Math.max(0, players)).apply();
	}

	/** The list's number kept for this game (0: not known yet), so the next start needs no lookup. */
	public static int listed(Context c, String gameKey) {
		if (gameKey == null) return 0;
		return prefs(c).getInt("l_" + gameKey, 0);
	}

	private static SharedPreferences prefs(Context c) {
		return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
	}

	/** This game's players: the choice, else the list's, else the console's — never more than the console's. */
	public static int players(Context c, String gameKey, int console) {
		int n = chosen(c, gameKey);
		if (n <= 0) n = listed(c, gameKey);
		if (n <= 0) n = console;
		return Math.max(1, Math.min(console, n));
	}

	/** The game's players now (PlayerPorts), from what is known: called at the start and after a lookup or a choice. */
	public static void apply(Context c, String gameKey, int console) {
		// where the number comes from, said under «Кто играет»: 3 the player's own, 1 the games list, 2 the console's most
		PlayerPorts.setLimitSource(chosen(c, gameKey) > 0 ? 3 : listed(c, gameKey) > 0 ? 1 : 2);
		PlayerPorts.setLimit(players(c, gameKey, console));
	}

	/**
	 * «Игроков в этой игре» in the pause menu's «Игроки»: Автоматически (the list's or the console's number), or 1 …
	 * the console's.
	 */
	public static void showChoice(Activity a, String gameKey, int console, Runnable after) {
		int listed = listed(a, gameKey);
		int auto = listed > 0 ? Math.min(listed, console) : console;
		String[] items = new String[console + 1];
		items[0] = a.getString(listed > 0 ? R.string.mb_gp_auto_list : R.string.mb_gp_players_auto, auto);
		for (int i = 1; i <= console; i++) items[i] = a.getResources().getQuantityString(R.plurals.mb_gp_n, i, i);
		int now = chosen(a, gameKey);
		PauseMenu.choice(a, a.getString(R.string.mb_gp_players_title), a.getString(R.string.mb_gp_note), items,
				Math.max(0, Math.min(console, now)), which -> {
					choose(a, gameKey, which);
					apply(a, gameKey, console);
					if (after != null) after.run();
				}, null);
	}

	/** The menu line's text: «Игроков в этой игре: 2». */
	public static String line(Context c, String gameKey, int console) {
		return c.getString(R.string.mb_gp_line, players(c, gameKey, console));
	}

	// ------------------------------------------------------------------ the lists

	/** N64: the ROM's CRC32 (as the list has it: big-endian .z64) looked up, on a thread of its own. */
	public static void lookupN64(Context c, String gameKey, String path, Found found) {
		Context app = c.getApplicationContext();
		new Thread(() -> {
			int n = 0;
			try {
				String crc = prefs(app).getString("crc_" + gameKey, null);
				if (crc == null) {
					crc = n64Crc(app, path);
					if (crc != null) prefs(app).edit().putString("crc_" + gameKey, crc).apply();
				}
				Map<String, Integer> list = crc != null ? list(app, N64) : null;
				Integer v = list != null ? list.get(crc) : null;
				n = v != null ? v : 0;
				Log.d(TAG, "game players: n64 " + crc + " -> " + (n > 0 ? n : "not listed"));
			} catch (IOException | RuntimeException e) {
				Log.d(TAG, "game players: n64 " + e);
			}
			done(app, gameKey, n, found);
		}, "game-players").start();
	}

	/** GameCube / Wii (the game id: Dolphin's) or PS2 (the disc serial, «SLUS-20314»), on a thread of its own. */
	public static void lookupId(Context c, String gameKey, String kind, String id, Found found) {
		Context app = c.getApplicationContext();
		new Thread(() -> {
			int n = 0;
			try {
				Map<String, Integer> list = id != null && !id.isEmpty() ? list(app, kind) : null;
				if (list != null) {
					String k = id.toUpperCase(Locale.ROOT);
					Integer v = list.get(k);
					// GameTDB: GameCube / Wii by the six letters, some by the first four
					if (v == null && k.length() > 4) v = list.get(k.substring(0, 4));
					n = v != null ? v : 0;
				}
				Log.d(TAG, "game players: " + kind + " " + id + " -> " + (n > 0 ? n : "not listed"));
			} catch (RuntimeException e) {
				Log.d(TAG, "game players: " + kind + " " + e);
			}
			done(app, gameKey, n, found);
		}, "game-players").start();
	}

	/** PS2: the disc's serial (a plain ISO), then GameTDB, on a thread of its own. */
	public static void lookupPs2(Context c, String gameKey, String path, Found found) {
		Context app = c.getApplicationContext();
		new Thread(() -> {
			String key = "serial_" + gameKey;
			String serial = prefs(app).getString(key, null);
			if (serial == null) {
				serial = ps2Serial(app, path);
				if (serial != null) prefs(app).edit().putString(key, serial).apply();
			}
			if (serial == null) {
				Log.d(TAG, "game players: ps2 no serial (" + path + ")");
				done(app, gameKey, 0, found);
				return;
			}
			lookupId(app, gameKey, PS2, serial, found);
		}, "game-players").start();
	}

	/**
	 * (owner, 2026-12-13) A Mega Drive / SNES game's own players, at once, for the start (the adapter goes in only for a
	 * game that has more than two): the kept number, else the list's when it is on the phone (the ROM's CRC32 then, a
	 * few MB: milliseconds), else 0 — the list is fetched on a thread for the next start.
	 */
	public static int listedNow(Context c, String gameKey, String kind, String path) {
		int kept = listed(c, gameKey);
		if (kept > 0) return kept;
		Context app = c.getApplicationContext();
		File idx = new File(new File(app.getFilesDir(), "players"), kind + ".tsv");
		if (!idx.isFile()) {
			new Thread(() -> list(app, kind), "game-players").start();
			return 0;
		}
		try {
			String crc = romCrc(app, path, SNES.equals(kind));
			Map<String, Integer> list = crc != null ? list(app, kind) : null;
			Integer v = list != null ? list.get(crc) : null;
			int n = v != null ? v : 0;
			if (n > 0 && gameKey != null) prefs(app).edit().putInt("l_" + gameKey, n).apply();
			Log.d(TAG, "game players: " + kind + " " + crc + " -> " + (n > 0 ? n : "not listed"));
			return n;
		} catch (IOException | RuntimeException e) {
			Log.d(TAG, "game players: " + kind + " " + e);
			return 0;
		}
	}

	/** a cartridge's CRC32 (an SNES copier header of 512 bytes left out, as the lists have it) */
	private static String romCrc(Context c, String path, boolean snes) throws IOException {
		if (path == null) return null;
		long skip = 0;
		if (snes && !path.startsWith("content:")) {
			long len = new File(path).length();
			if (len % 1024 == 512) skip = 512;
		}
		try (InputStream in = new java.io.BufferedInputStream(openGame(c, path), 256 * 1024)) {
			long left = skip;
			while (left > 0) {
				long k = in.skip(left);
				if (k <= 0) break;
				left -= k;
			}
			byte[] buf = new byte[256 * 1024];
			CRC32 crc = new CRC32();
			int n;
			while ((n = readFull(in, buf)) > 0) crc.update(buf, 0, n);
			return String.format(Locale.ROOT, "%08X", crc.getValue());
		}
	}

	private static void done(Context app, String gameKey, int n, Found found) {
		if (n > 0 && gameKey != null) prefs(app).edit().putInt("l_" + gameKey, n).apply();
		final int r = n;
		MAIN.post(() -> found.players(r));
	}

	/** a list: kept, else downloaded once (null when not reachable now) */
	private static synchronized Map<String, Integer> list(Context c, String kind) {
		Map<String, Integer> m = LOADED.get(kind);
		if (m != null) return m;
		File dir = new File(c.getFilesDir(), "players");
		File idx = new File(dir, kind + ".tsv");
		if (!idx.isFile() && !download(c, kind, dir, idx)) return null;
		m = new HashMap<>();
		try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(idx), StandardCharsets.UTF_8))) {
			String line;
			while ((line = r.readLine()) != null) {
				int t = line.indexOf('\t');
				if (t <= 0) continue;
				try {
					m.put(line.substring(0, t), Integer.parseInt(line.substring(t + 1)));
				} catch (NumberFormatException ignored) {
				}
			}
		} catch (IOException e) {
			return null;
		}
		LOADED.put(kind, m);
		return m;
	}

	private static boolean download(Context c, String kind, File dir, File idx) {
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		File out = new File(dir, idx.getName() + ".tmp");
		int count = 0;
		try (Writer w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
			if (N64.equals(kind)) count = maxusers(MAXUSERS + "Nintendo%20-%20Nintendo%2064.dat", w);
			else if (MD.equals(kind)) count = maxusers(MAXUSERS + "Sega%20-%20Mega%20Drive%20-%20Genesis.dat", w);
			else if (SNES.equals(kind)) count = maxusers(MAXUSERS + "Nintendo%20-%20Super%20Nintendo%20Entertainment%20System.dat", w);
			else if (WII.equals(kind)) count = gametdb(GAMETDB + "wiitdb.zip?LANG=EN", w);
			else if (PS2.equals(kind)) count = gametdb(GAMETDB + "ps2tdb.zip?LANG=EN", w);
		} catch (IOException | RuntimeException e) {
			Log.d(TAG, "game players: list " + kind + " not reachable: " + e);
			count = 0;
		}
		if (count == 0 || !out.renameTo(idx)) {
			//noinspection ResultOfMethodCallIgnored
			out.delete();
			return false;
		}
		Log.d(TAG, "game players: list " + kind + " kept, " + count + " games");
		return true;
	}

	private static InputStream open(String url) throws IOException {
		HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
		h.setConnectTimeout(10_000);
		h.setReadTimeout(30_000);
		h.setRequestProperty("User-Agent", "Emuvo");
		if (h.getResponseCode() != 200) {
			h.disconnect();
			throw new IOException("HTTP " + h.getResponseCode());
		}
		return h.getInputStream();
	}

	/** libretro's maxusers DAT (clrmamepro text): «users N» then «rom ( crc XXXXXXXX )» of each game */
	private static int maxusers(String url, Writer w) throws IOException {
		int count = 0;
		Pattern users = Pattern.compile("^\\s*users (\\d+)\\s*$");
		Pattern crc = Pattern.compile("\\bcrc ([0-9A-Fa-f]{8})\\b");
		try (BufferedReader r = new BufferedReader(new InputStreamReader(open(url), StandardCharsets.UTF_8))) {
			String line;
			int n = 0;
			while ((line = r.readLine()) != null) {
				if (line.startsWith("game (")) {
					n = 0;
					continue;
				}
				Matcher um = users.matcher(line);
				if (um.matches()) {
					n = Integer.parseInt(um.group(1));
					continue;
				}
				if (n > 0 && line.trim().startsWith("rom (")) {
					Matcher cm = crc.matcher(line);
					if (cm.find()) {
						w.write(cm.group(1).toUpperCase(Locale.ROOT) + "\t" + n + "\n");
						count++;
					}
				}
			}
		}
		return count;
	}

	/** GameTDB's zipped XML: each <game>'s <id> and <input players="N"> (read as it comes, never whole in memory) */
	private static int gametdb(String url, Writer w) throws IOException {
		int count = 0;
		try (ZipInputStream z = new ZipInputStream(open(url))) {
			ZipEntry e;
			while ((e = z.getNextEntry()) != null) {
				if (!e.getName().toLowerCase(Locale.ROOT).endsWith(".xml")) continue;
				try {
					org.xmlpull.v1.XmlPullParser p = android.util.Xml.newPullParser();
					p.setInput(new InputStreamReader(z, StandardCharsets.UTF_8));
					String id = null;
					int players = 0, ev;
					boolean inId = false;
					while ((ev = p.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
						if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
							String tag = p.getName();
							if ("game".equals(tag)) {
								id = null;
								players = 0;
							} else if ("id".equals(tag)) {
								inId = true;
							} else if ("input".equals(tag)) {
								String v = p.getAttributeValue(null, "players");
								try {
									if (v != null) players = Integer.parseInt(v.trim());
								} catch (NumberFormatException ignored) {
								}
							}
						} else if (ev == org.xmlpull.v1.XmlPullParser.TEXT && inId) {
							if (id == null) id = p.getText().trim();
						} else if (ev == org.xmlpull.v1.XmlPullParser.END_TAG) {
							String tag = p.getName();
							if ("id".equals(tag)) inId = false;
							else if ("game".equals(tag) && id != null && !id.isEmpty() && players > 0) {
								w.write(id.toUpperCase(Locale.ROOT) + "\t" + players + "\n");
								count++;
							}
						}
					}
				} catch (org.xmlpull.v1.XmlPullParserException ex) {
					throw new IOException(ex);
				}
				break;
			}
		}
		return count;
	}

	// ------------------------------------------------------------------ the game's id

	private static InputStream openGame(Context c, String path) throws IOException {
		if (path.startsWith("content:") || path.startsWith("file:")) {
			InputStream in = c.getContentResolver().openInputStream(Uri.parse(path));
			if (in == null) throw new IOException("no game");
			return in;
		}
		return new FileInputStream(path);
	}

	/** an N64 ROM's CRC32 as big-endian .z64 (.v64 and .n64 byte orders turned), upper-case hex */
	static String n64Crc(Context c, String path) throws IOException {
		if (path == null) return null;
		try (InputStream in = new java.io.BufferedInputStream(openGame(c, path), 256 * 1024)) {
			byte[] buf = new byte[256 * 1024];
			CRC32 crc = new CRC32();
			int swap = -1;
			int n;
			while ((n = readFull(in, buf)) > 0) {
				if (swap < 0 && n >= 2) {
					int b0 = buf[0] & 255, b1 = buf[1] & 255;
					swap = b0 == 0x37 && b1 == 0x80 ? 2 : b0 == 0x40 && b1 == 0x12 ? 4 : 0;
				}
				if (swap == 2) for (int i = 0; i + 1 < n; i += 2) { byte t = buf[i]; buf[i] = buf[i + 1]; buf[i + 1] = t; }
				else if (swap == 4) for (int i = 0; i + 3 < n; i += 4) {
					byte t = buf[i]; buf[i] = buf[i + 3]; buf[i + 3] = t;
					t = buf[i + 1]; buf[i + 1] = buf[i + 2]; buf[i + 2] = t;
				}
				crc.update(buf, 0, n);
			}
			return String.format(Locale.ROOT, "%08X", crc.getValue());
		}
	}

	private static int readFull(InputStream in, byte[] b) throws IOException {
		int got = 0;
		while (got < b.length) {
			int r = in.read(b, got, b.length - got);
			if (r < 0) break;
			got += r;
		}
		return got;
	}

	/**
	 * A PS2 disc image's serial («SLUS-20314») from its SYSTEM.CNF (BOOT2 = cdrom0:\SLUS_203.14;1) — a plain ISO
	 * (2048-byte sectors) only; compressed images (CHD, CSO …): null.
	 */
	public static String ps2Serial(Context c, String path) {
		if (path == null) return null;
		String low = path.toLowerCase(Locale.ROOT);
		if (!low.endsWith(".iso") && !low.endsWith(".bin") && !low.endsWith(".img")) return null;
		try (java.io.RandomAccessFile f = path.startsWith("content:") ? null : new java.io.RandomAccessFile(path, "r")) {
			if (f == null) return null;
			byte[] pvd = new byte[2048];
			f.seek(16L * 2048);
			f.readFully(pvd);
			if (pvd[0] != 1 || pvd[1] != 'C' || pvd[2] != 'D' || pvd[3] != '0') return null;
			long rootLba = le32(pvd, 156 + 2), rootSize = le32(pvd, 156 + 10);
			byte[] dir = new byte[(int) Math.min(rootSize, 64 * 1024)];
			f.seek(rootLba * 2048);
			f.readFully(dir);
			for (int i = 0; i < dir.length; ) {
				int len = dir[i] & 255;
				if (len == 0) { // the rest of this sector is empty
					i = (i / 2048 + 1) * 2048;
					continue;
				}
				int nameLen = dir[i + 32] & 255;
				String name = new String(dir, i + 33, nameLen, StandardCharsets.US_ASCII);
				if (name.toUpperCase(Locale.ROOT).startsWith("SYSTEM.CNF")) {
					long lba = le32(dir, i + 2), size = le32(dir, i + 10);
					byte[] cnf = new byte[(int) Math.min(size, 4096)];
					f.seek(lba * 2048);
					f.readFully(cnf);
					Matcher m = Pattern.compile("BOOT2\\s*=\\s*cdrom0:\\\\?([A-Z]{4})_(\\d{3})\\.(\\d{2})").matcher(new String(cnf, StandardCharsets.US_ASCII));
					return m.find() ? m.group(1) + "-" + m.group(2) + m.group(3) : null;
				}
				i += len;
			}
		} catch (IOException | RuntimeException e) {
			Log.d(TAG, "game players: ps2 serial " + e);
		}
		return null;
	}

	private static long le32(byte[] b, int o) {
		return (b[o] & 255L) | (b[o + 1] & 255L) << 8 | (b[o + 2] & 255L) << 16 | (b[o + 3] & 255L) << 24;
	}

}
