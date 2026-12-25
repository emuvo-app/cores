/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Copies support files that some cores read from the libretro system directory
 * (PPSSPP fonts/atlas, Dolphin "Sys" data) out of the core's module assets.
 * These are open-source data files shipped with the cores, not console BIOS images.
 */
public final class SystemFiles {
	private static final String TAG = "SystemFiles";
	private static final int VERSION = 1;

	private SystemFiles() {
	}

	/**
	 * PSP games used to run in PPSSPP's own app, which kept the games' own saves in
	 * files/PSP/SAVEDATA. The PPSSPP core keeps them in the game's saves folder (its memory stick):
	 * copies the old saves there once, without replacing a save the core already has.
	 */
	public static void importPpssppSaves(Context context, File savesDir) {
		File ext = context.getExternalFilesDir(null);
		if (ext == null) return;
		File[] old = new File(ext, "PSP/SAVEDATA").listFiles(File::isDirectory);
		if (old == null || old.length == 0) return;
		File to = new File(savesDir, "PSP/SAVEDATA");
		int copied = 0;
		for (File d : old) {
			File t = new File(to, d.getName());
			if (t.exists()) continue;
			if (copyTree(d, t)) copied++;
		}
		if (copied > 0 && BuildConfig.DEBUG) {
			android.util.Log.d("MBTEST", "ppsspp saves imported " + copied);
		}
	}

	/** Copies a file tree; files keep their modification time (the save sync compares them). */
	private static boolean copyTree(File from, File to) {
		if (from.isDirectory()) {
			if (!to.mkdirs() && !to.isDirectory()) return false;
			File[] list = from.listFiles();
			if (list == null) return true;
			boolean ok = true;
			for (File f : list) ok &= copyTree(f, new File(to, f.getName()));
			return ok;
		}
		try (InputStream in = new FileInputStream(from);
			 OutputStream out = new FileOutputStream(to)) {
			byte[] buf = new byte[65536];
			int n;
			while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
		} catch (IOException e) {
			return false;
		}
		// may be refused on some external storage; the sync then relies on the content check
		//noinspection ResultOfMethodCallIgnored
		to.setLastModified(from.lastModified());
		return true;
	}

	// ---- PSP saves shared between the two PSP engines ------------------------------------------

	/** Where replaced save folders are kept, next to SAVEDATA (not inside: see {@link #syncPspSaves}). */
	public static final String PSP_BACKUP_DIR = "PSP/MB_SAVE_BACKUPS";
	/** In the game's saves folder: PSP game ids (e.g. ULUS10041) whose save folders belong to the game. */
	private static final String PSP_IDS_FILE = ".mb-psp-ids";
	/** In the memstick: "start-ms TAB game-saves-dir" per native session, newest last. */
	private static final String PSP_SESSIONS_FILE = "PSP/SYSTEM/mb_sessions.txt";
	private static final int PSP_SESSIONS_KEPT = 64;
	/** A save written just as the next game's session was being recorded still counts. */
	private static final long PSP_TIME_SLACK_MS = 3000;
	private static final Pattern PSP_GAME_ID = Pattern.compile("[A-Z]{4}[0-9]{5}");

	/**
	 * Keeps the PSP games' own saves (PSP/SAVEDATA/&lt;folder&gt;) in step between the two PSP engines.
	 * <ul>
	 * <li>libretro core: per game, {@code gameSavesDir/PSP/SAVEDATA/<folder>} (the game's saves folder is
	 * the core's memory stick);</li>
	 * <li>native engine (PPSSPP's own Android runtime): one shared memory stick for all games,
	 * {@code memstick/PSP/SAVEDATA/<folder>}.</li>
	 * </ul>
	 * {@code toNative = true} (call before starting the native engine): every folder of the game's libretro
	 * saves, and of the old standalone PPSSPP memory stick ({@code <external files>/PSP/SAVEDATA}, the one
	 * {@link #importPpssppSaves} reads), is copied to the memory stick when it is missing there. When a folder
	 * exists on both sides, the target is replaced only if the newest file of the source is newer than the
	 * newest file of the target and the contents differ; the replaced folder is kept first as
	 * {@code <side>/PSP/MB_SAVE_BACKUPS/<folder>.mb-backup-<yyyyMMdd-HHmmss>}. Nothing is ever deleted.
	 * Backups are outside SAVEDATA on purpose: PPSSPP lists every SAVEDATA folder starting with the game id,
	 * so a backup there would show up in the game as one more save. The start of the native session is
	 * recorded in the memory stick ({@code PSP/SYSTEM/mb_sessions.txt}).
	 * <p>
	 * {@code toNative = false} (call after a native session, at the latest before the game next starts with
	 * the libretro core): the memory stick folders of this game go back to {@code gameSavesDir} by the same
	 * rule. Which folders are this game's, most reliable first:
	 * <ol>
	 * <li>folders starting with a PSP game id known for the game ({@link #rememberPspGameId}, e.g. from
	 * {@code MbBridge.gameId()} / {@code onGameStarted}): PPSSPP names save folders
	 * {@code <game id><save name>}, so this is exact for almost all games (a few share saves with another
	 * id, e.g. a sequel importing data; those folders still come over by rule 2 when written);</li>
	 * <li>folders whose newest file was written during one of this game's native sessions (from its recorded
	 * start up to the next recorded session of another game): exact as long as file times are right and
	 * nothing else writes into the memory stick meanwhile; the ids of such folders are remembered for rule 1.</li>
	 * </ol>
	 * Folders of the shared memory stick that are neither are left alone.
	 * <p>
	 * Save states are not converted: the libretro core keeps them in Emuvo's states folder, the native
	 * engine in {@code PSP/PPSSPP_STATE}; their formats differ by engine build, so a state only loads in the
	 * engine that made it. The games' own saves above are the way to move progress between engines.
	 *
	 * @return the number of folders copied
	 */
	public static int syncPspSaves(Context c, File gameSavesDir, File memstick, boolean toNative) {
		int copied = 0;
		try {
			File lib = new File(gameSavesDir, "PSP/SAVEDATA");
			File nat = new File(memstick, "PSP/SAVEDATA");
			if (toNative) {
				File old = null;
				File ext = c.getExternalFilesDir(null);
				if (ext != null) {
					old = new File(ext, "PSP/SAVEDATA");
					if (!old.isDirectory() || samePath(old, nat)) old = null;
				}
				for (File d : dirs(lib)) {
					// install data is the game's, not progress: each engine's game makes its own
					if (pspInstallData(d)) continue;
					// a copy of an old standalone save, made by importPpssppSaves for every PSP game: not
					// this game's progress, and its file times are the import time (would look newest)
					if (old != null && sameTree(d, new File(old, d.getName()))) continue;
					if (syncFolder(d, nat, memstick)) copied++;
				}
				if (old != null) {
					for (File d : dirs(old)) if (!pspInstallData(d) && syncFolder(d, nat, memstick)) copied++;
				}
				recordSession(memstick, gameSavesDir);
			} else {
				Set<String> ids = readIds(gameSavesDir);
				long[] window = sessionWindow(memstick, gameSavesDir);
				Set<String> learned = new LinkedHashSet<>();
				for (File d : dirs(nat)) {
					if (pspInstallData(d)) continue;
					String name = d.getName();
					boolean mine = false;
					for (String id : ids) if (name.startsWith(id)) mine = true;
					if (!mine && window != null) {
						long t = newest(d);
						// strictly after the start: the folders copied in just before it are not evidence
						if (t > window[0] && t <= window[1] + PSP_TIME_SLACK_MS) {
							mine = true;
							if (name.length() >= 9 && PSP_GAME_ID.matcher(name.substring(0, 9)).matches()) {
								learned.add(name.substring(0, 9));
							}
						}
					}
					if (mine && syncFolder(d, lib, gameSavesDir)) copied++;
				}
				if (!learned.isEmpty()) {
					for (String id : learned) rememberPspGameId(gameSavesDir, id);
				}
			}
		} catch (RuntimeException e) {
			Log.w(TAG, "syncPspSaves", e);
		}
		if (BuildConfig.DEBUG) {
			Log.d("MBTEST", "psp saves sync " + (toNative ? "to-native" : "to-libretro") + " " + copied + " copied");
		}
		// after a native session (toNative = false, called by MbPspActivity when the game screen
		// closes) the memory stick and the game's saves changed: write them to the Emuvo folder
		if (!toNative || copied > 0) {
			DataChanged.notify(c, toNative ? "saves" : "psp");
		}
		return copied;
	}

	/** A save folder at least this big is a game's install data, not progress (PSP saves are small). */
	public static final long PSP_INSTALL_MIN_BYTES = 24L << 20;
	private static final java.util.Map<String, Boolean> pspInstallSeen = new java.util.HashMap<>();

	/**
	 * A PSP/SAVEDATA folder that holds a game's optional data install («Installation Data»: e.g. Naruto UNH3's
	 * ULUS10518DATA, 437 MB, owner 2026-12-11 21:26) rather than its progress: its PARAM.SFO says so, or it is
	 * {@link #PSP_INSTALL_MIN_BYTES} or more. The game makes it again when it is missing, so it is not copied
	 * between the two PSP engines, not exported with the saves, not written to the Emuvo folder and not
	 * counted as saves. Remembered per folder and change time (the size is summed once).
	 */
	public static boolean pspInstallData(File dir) {
		if (dir == null || !dir.isDirectory()) return false;
		String key = dir.getAbsolutePath() + "@" + dir.lastModified();
		synchronized (pspInstallSeen) {
			Boolean known = pspInstallSeen.get(key);
			if (known != null) return known;
		}
		boolean is = false;
		File sfo = new File(dir, "PARAM.SFO");
		long n = sfo.length();
		if (n > 0 && n < 65536) {
			byte[] b = new byte[(int) n];
			try (java.io.FileInputStream in = new java.io.FileInputStream(sfo)) {
				int off = 0, r;
				while (off < b.length && (r = in.read(b, off, b.length - off)) > 0) off += r;
				String t = new String(b, 0, off, java.nio.charset.StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
				is = t.contains("installation data") || t.contains("install data");
			} catch (java.io.IOException ignored) {
			}
		}
		if (!is) is = treeSize(dir) >= PSP_INSTALL_MIN_BYTES;
		synchronized (pspInstallSeen) {
			pspInstallSeen.put(key, is);
		}
		return is;
	}

	private static long treeSize(File f) {
		if (!f.isDirectory()) return f.length();
		long t = 0;
		File[] list = f.listFiles();
		if (list != null) for (File x : list) t += treeSize(x);
		return t;
	}

	/**
	 * Remembers that save folders starting with this PSP game id (e.g. "ULUS10041") belong to the game
	 * whose saves folder is {@code gameSavesDir}. Safe to call from any process; ignores bad ids.
	 */
	public static void rememberPspGameId(File gameSavesDir, String id) {
		if (id == null) return;
		id = id.trim().toUpperCase(Locale.ROOT);
		if (!PSP_GAME_ID.matcher(id).matches()) return;
		Set<String> ids = readIds(gameSavesDir);
		if (!ids.add(id)) return;
		//noinspection ResultOfMethodCallIgnored
		gameSavesDir.mkdirs();
		writeLines(new File(gameSavesDir, PSP_IDS_FILE), new ArrayList<>(ids));
	}

	/** Copies {@code src} into {@code toParent} when missing or older there; returns true if it copied. */
	private static boolean syncFolder(File src, File toParent, File sideRoot) {
		String name = src.getName();
		File dst = new File(toParent, name);
		if (!dst.exists()) {
			//noinspection ResultOfMethodCallIgnored
			toParent.mkdirs();
			File tmp = new File(toParent, "." + name + ".mb-tmp");
			deleteTree(tmp);
			if (copyTree(src, tmp) && tmp.renameTo(dst)) return true;
			deleteTree(tmp);
			Log.w(TAG, "save copy failed: " + src);
			return false;
		}
		if (!dst.isDirectory()) return false;
		if (newest(src) <= newest(dst) || sameTree(src, dst)) return false;
		File backups = new File(sideRoot, PSP_BACKUP_DIR);
		//noinspection ResultOfMethodCallIgnored
		backups.mkdirs();
		String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT)
				.format(new java.util.Date());
		File bak = new File(backups, name + ".mb-backup-" + stamp);
		for (int i = 2; bak.exists(); i++) bak = new File(backups, name + ".mb-backup-" + stamp + "-" + i);
		// the old folder is moved aside only after the new one is fully copied next to it
		File tmp = new File(toParent, "." + name + ".mb-tmp");
		deleteTree(tmp);
		if (!copyTree(src, tmp)) {
			deleteTree(tmp);
			Log.w(TAG, "save copy failed: " + src);
			return false;
		}
		if (!dst.renameTo(bak)) {
			// other volume or refused: a copy as the backup, then the old folder can go
			if (!copyTree(dst, bak)) {
				deleteTree(tmp);
				Log.w(TAG, "save backup failed: " + dst);
				return false;
			}
			deleteTree(dst);
		}
		if (tmp.renameTo(dst)) {
			pruneBackups(backups, name);
			return true;
		}
		// put the old one back; the new one stays in the backups folder under its own name
		Log.w(TAG, "save replace failed: " + dst);
		if (!dst.exists() && !bak.renameTo(dst)) copyTree(bak, dst);
		File kept = new File(backups, name + ".mb-new-" + stamp);
		if (!tmp.renameTo(kept)) deleteTree(tmp);
		return false;
	}

	/** Backups kept per save folder and side; every native session that saved adds one. */
	public static final int KEEP_BACKUPS = 10;

	/**
	 * Keeps the {@link #KEEP_BACKUPS} newest "&lt;folder&gt;.mb-backup-&lt;time&gt;" of one save folder
	 * (the stamp sorts by time); without a limit they grow with every session. ".mb-new-" folders
	 * (a replace that failed) are never removed.
	 */
	private static void pruneBackups(File backups, String name) {
		String prefix = name + ".mb-backup-";
		File[] list = backups.listFiles((d, n) -> n.startsWith(prefix));
		if (list == null || list.length <= KEEP_BACKUPS) return;
		// yyyyMMdd-HHmmss[-n]: the name order is the order the backups were made
		java.util.Arrays.sort(list, (a, b) -> a.getName().compareTo(b.getName()));
		for (int i = 0; i < list.length - KEEP_BACKUPS; i++) deleteTree(list[i]);
	}

	private static File[] dirs(File parent) {
		File[] l = parent.listFiles(f -> f.isDirectory() && !f.getName().startsWith(".")
				&& !f.getName().contains(".mb-backup-"));
		if (l == null) return new File[0];
		Arrays.sort(l);
		return l;
	}

	private static long newest(File f) {
		if (!f.isDirectory()) return f.lastModified();
		long t = 0;
		File[] list = f.listFiles();
		if (list != null) for (File x : list) t = Math.max(t, newest(x));
		return t;
	}

	/** Same file names, sizes and bytes. */
	private static boolean sameTree(File a, File b) {
		if (a.isDirectory() != b.isDirectory() || !b.exists()) return false;
		if (!a.isDirectory()) {
			if (a.length() != b.length()) return false;
			try (InputStream x = new BufferedInputStream(new FileInputStream(a));
				 InputStream y = new BufferedInputStream(new FileInputStream(b))) {
				int p, q;
				do {
					p = x.read();
					q = y.read();
					if (p != q) return false;
				} while (p >= 0);
				return true;
			} catch (IOException e) {
				return false;
			}
		}
		String[] na = a.list(), nb = b.list();
		if (na == null || nb == null || na.length != nb.length) return false;
		Arrays.sort(na);
		Arrays.sort(nb);
		if (!Arrays.equals(na, nb)) return false;
		for (String n : na) if (!sameTree(new File(a, n), new File(b, n))) return false;
		return true;
	}

	private static void deleteTree(File f) {
		File[] list = f.listFiles();
		if (list != null) for (File x : list) deleteTree(x);
		//noinspection ResultOfMethodCallIgnored
		f.delete();
	}

	private static boolean samePath(File a, File b) {
		try {
			return a.getCanonicalPath().equals(b.getCanonicalPath());
		} catch (IOException e) {
			return a.getAbsolutePath().equals(b.getAbsolutePath());
		}
	}

	private static Set<String> readIds(File gameSavesDir) {
		Set<String> ids = new LinkedHashSet<>();
		for (String l : readLines(new File(gameSavesDir, PSP_IDS_FILE))) {
			l = l.trim();
			if (PSP_GAME_ID.matcher(l).matches()) ids.add(l);
		}
		return ids;
	}

	private static void recordSession(File memstick, File gameSavesDir) {
		File f = new File(memstick, PSP_SESSIONS_FILE);
		List<String> lines = readLines(f);
		lines.add(System.currentTimeMillis() + "\t" + gameSavesDir.getAbsolutePath());
		if (lines.size() > PSP_SESSIONS_KEPT) lines = lines.subList(lines.size() - PSP_SESSIONS_KEPT, lines.size());
		//noinspection ResultOfMethodCallIgnored
		f.getParentFile().mkdirs();
		writeLines(f, lines);
	}

	/**
	 * From the start of this game's last recorded native session up to the start of the next session of
	 * another game (or now); null when the game never ran natively.
	 */
	private static long[] sessionWindow(File memstick, File gameSavesDir) {
		List<String> lines = readLines(new File(memstick, PSP_SESSIONS_FILE));
		String me = gameSavesDir.getAbsolutePath();
		long start = -1, end = Long.MAX_VALUE;
		for (String l : lines) {
			int tab = l.indexOf('\t');
			if (tab <= 0) continue;
			long t;
			try {
				t = Long.parseLong(l.substring(0, tab));
			} catch (NumberFormatException e) {
				continue;
			}
			if (l.substring(tab + 1).equals(me)) {
				start = t;
				end = Long.MAX_VALUE;
			} else if (start >= 0 && end == Long.MAX_VALUE) {
				end = t;
			}
		}
		if (start < 0) return null;
		return new long[]{start, end == Long.MAX_VALUE ? System.currentTimeMillis() : end};
	}

	private static List<String> readLines(File f) {
		List<String> out = new ArrayList<>();
		if (!f.isFile()) return out;
		try (BufferedReader r = new BufferedReader(new FileReader(f))) {
			String l;
			while ((l = r.readLine()) != null) if (!l.isEmpty()) out.add(l);
		} catch (IOException e) {
			Log.w(TAG, "read " + f, e);
		}
		return out;
	}

	private static void writeLines(File f, List<String> lines) {
		try (FileWriter w = new FileWriter(f)) {
			for (String l : lines) w.write(l + "\n");
		} catch (IOException e) {
			Log.w(TAG, "write " + f, e);
		}
	}

	/**
	 * True when {@link #prepare} still has to copy the engine's bundled files (first start of a
	 * GameCube/Wii or ARMSX2 game, tens of MB): the game screen does that off the main thread.
	 */
	/** As below; ScummVM's data is checked against the module's asset (its stamp needs the context). */
	public static boolean needsPrepare(Context c, Platform platform, RetroSettings settings, File systemDir) {
		if (platform == Platform.SCUMMVM) return scummvmStamp(c) != null && !scummvmCurrent(systemDir);
		return needsPrepare(platform, settings, systemDir);
	}

	public static boolean needsPrepare(Platform platform, RetroSettings settings, File systemDir) {
		String dir = assetDir(platform, settings);
		return dir != null && !new File(systemDir, "." + dir.replace('/', '_') + ".v" + VERSION).exists();
	}

	@androidx.annotation.Nullable
	private static String assetDir(Platform platform, RetroSettings settings) {
		switch (platform) {
			case PSP: return "PPSSPP";
			case GAMECUBE:
			case WII: return "dolphin-emu";
			default: return null;
		}
	}

	public static void prepare(Context context, Platform platform, RetroSettings settings, File systemDir) {
		if (platform == Platform.SCUMMVM) {
			prepareScummvm(context, systemDir);
			return;
		}
		String dir;
		switch (platform) {
			case PSP: dir = "PPSSPP"; break;
			case GAMECUBE:
			case WII: dir = "dolphin-emu"; break;
			// (Dev 2026-12-22) Namco System 246 / 256: Play!'s arcadedefs (core_ps2's assets) for its arcade boot
			case NAMCO246: dir = "play"; break;
			default: return;
		}
		File marker = new File(systemDir, "." + dir.replace('/', '_') + ".v" + VERSION);
		if (marker.exists()) return;
		try {
			copyTree(context.getAssets(), "system/" + dir, new File(systemDir, dir));
			//noinspection ResultOfMethodCallIgnored
			marker.createNewFile();
		} catch (IOException e) {
			Log.w(TAG, "prepare " + dir, e);
		}
	}

	private static void copyTree(AssetManager am, String path, File out) throws IOException {
		String[] children = am.list(path);
		if (children == null || children.length == 0) {
			// a file
			//noinspection ResultOfMethodCallIgnored
			out.getParentFile().mkdirs();
			try (InputStream in = am.open(path); OutputStream os = new FileOutputStream(out)) {
				byte[] buf = new byte[65536];
				int n;
				while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
			}
			return;
		}
		//noinspection ResultOfMethodCallIgnored
		out.mkdirs();
		for (String c : children) copyTree(am, path + "/" + c, new File(out, c));
	}

	// ------------------------------------------------------------------ ScummVM's data (package C+D completion)

	/** The asset of core_scummvm: ScummVM's themes, keyboard and engine data (tools/cores/scummvm/engine-data.py). */
	static final String SCUMMVM_DATA = "scummvm-data.zip";
	/** What was unpacked last: "&lt;asset length&gt;" in &lt;system&gt;/scummvm/.emuvo-data */
	static final String SCUMMVM_STAMP = ".emuvo-data";
	private static String scummvmAssetStamp;

	/** The asset's stamp (its length), or null when the module's asset is not there. */
	private static synchronized String scummvmStamp(Context c) {
		if (scummvmAssetStamp != null || c == null) return scummvmAssetStamp;
		try (android.content.res.AssetFileDescriptor fd = c.getAssets().openFd(SCUMMVM_DATA)) {
			scummvmAssetStamp = String.valueOf(fd.getLength());
		} catch (IOException e) {
			// a compressed asset (no descriptor): its length by reading it
			try (InputStream in = c.getAssets().open(SCUMMVM_DATA)) {
				long n = 0;
				byte[] buf = new byte[65536];
				int r;
				while ((r = in.read(buf)) > 0) n += r;
				scummvmAssetStamp = String.valueOf(n);
			} catch (IOException e2) {
				return null;
			}
		}
		return scummvmAssetStamp;
	}

	private static boolean scummvmCurrent(File systemDir) {
		String want = scummvmAssetStamp;
		if (want == null) return false;
		return want.equals(readFirstLine(new File(new File(systemDir, "scummvm"), SCUMMVM_STAMP)));
	}

	private static String readFirstLine(File f) {
		try (BufferedReader r = new BufferedReader(new FileReader(f))) {
			return r.readLine();
		} catch (IOException e) {
			return null;
		}
	}

	/**
	 * Unpacks the module's ScummVM data into &lt;system&gt;/scummvm (extra/, theme/), where the core looks
	 * (its extrapath / themepath): at the first start, and again when the module brought another
	 * version (the stamp differs: an update or a reinstall of the module). Only extra/ and theme/
	 * are replaced; the player's own files elsewhere in the folder (scummvm.ini, saves) stay. A name
	 * that would leave the folder is skipped.
	 */
	public static boolean prepareScummvm(Context context, File systemDir) {
		String stamp = scummvmStamp(context);
		if (stamp == null) {
			Log.w(TAG, "scummvm: no " + SCUMMVM_DATA + " in this build");
			return false;
		}
		File root = new File(systemDir, "scummvm");
		if (scummvmCurrent(systemDir)) return true;
		File stampFile = new File(root, SCUMMVM_STAMP);
		//noinspection ResultOfMethodCallIgnored
		stampFile.delete();
		deleteTree(new File(root, "extra"));
		deleteTree(new File(root, "theme"));
		int files = 0;
		try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(new BufferedInputStream(context.getAssets().open(SCUMMVM_DATA)))) {
			String base = root.getCanonicalPath() + File.separator;
			java.util.zip.ZipEntry e;
			byte[] buf = new byte[65536];
			while ((e = zin.getNextEntry()) != null) {
				String name = e.getName();
				// the zip holds scummvm/extra/... and scummvm/theme/...
				if (name.startsWith("scummvm/")) name = name.substring("scummvm/".length());
				if (!(name.startsWith("extra/") || name.startsWith("theme/"))) continue;
				File out = new File(root, name);
				if (!out.getCanonicalPath().startsWith(base)) continue;
				if (e.isDirectory()) {
					//noinspection ResultOfMethodCallIgnored
					out.mkdirs();
					continue;
				}
				//noinspection ResultOfMethodCallIgnored
				out.getParentFile().mkdirs();
				try (OutputStream os = new FileOutputStream(out)) {
					int n;
					while ((n = zin.read(buf)) > 0) os.write(buf, 0, n);
				}
				files++;
			}
			try (FileWriter w = new FileWriter(stampFile)) {
				w.write(stamp + "\n");
			}
		} catch (IOException e) {
			Log.w(TAG, "scummvm data", e);
			return false;
		}
		Log.i(TAG, "scummvm data unpacked: " + files + " files (" + stamp + ")");
		if (BuildConfig.DEBUG) Log.d("MBTEST", "scummvm data unpacked " + files + " files stamp " + stamp);
		return true;
	}

}
