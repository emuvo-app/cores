/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.os.StatFs;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Save protection (FEATURE PACK 01: FEATURE-30 Advanced Save Manager, FEATURE-71 Undo Save / Load,
 * FEATURE-73 Save Lock). One mechanism for every engine: the engines keep their own state files in
 * their own places; this class keeps, next to them, in the app's private files
 * ({@code files/mb_save_vault}):
 * <pre>
 * index.json                         {"slots": {"&lt;absolute state file&gt;": {gameId, slot, engine, label,
 *                                       locked, lockSha, savedAt, size, sha256}}}
 * &lt;game&gt;/slot&lt;n&gt;-&lt;tag&gt;.undo / .json the slot file's previous version (before the last save into it);
 *                                       &lt;tag&gt; = the file's own (two engines of a system share slot numbers)
 * &lt;game&gt;/slot&lt;n&gt;-&lt;tag&gt;.locked      the locked version (the lock restores it if an engine wrote over it)
 * &lt;game&gt;/before-load.*               the session just before the last load (Undo Load), its persistent
 *                                       saves (SRAM) and what it was
 * &lt;game&gt;/trash/…                     deleted slots (Restore), the newest few
 * </pre>
 * Every copy is checked with SHA-256 before it counts; a copy that cannot be made (no space, error)
 * is reported, never ignored. The user's own files are never deleted by the clean-up (only this
 * folder's copies, and never a locked one). The index is changed under a file lock (the game
 * screens run in other processes than the library). Android/java/org.json only (CDC-9: also
 * used in ":n64").
 */
public final class SaveVault {
	private static final String TAG = "SaveVault";
	public static final String DIR = "mb_save_vault";
	/** a slot's copies are kept for this many deleted slots per game */
	private static final int TRASH_KEEP = 5;
	/** room left free on the disk after a copy */
	private static final long SPARE_BYTES = 8L * 1024 * 1024;

	private SaveVault() {
	}

	public enum Result {OK, NOTHING, LOCKED, NO_SPACE, ERROR}

	/** The test hook: a copy is refused as if the disk were full (tools/ci/save-protect-test.sh). */
	public static volatile boolean testNoSpace;

	// ------------------------------------------------------------------ places

	public static File root(Context c) {
		File d = new File(c.getApplicationContext().getFilesDir(), DIR);
		//noinspection ResultOfMethodCallIgnored
		d.mkdirs();
		return d;
	}

	private static String safe(String s) {
		return s == null ? "_" : s.replaceAll("[^A-Za-z0-9._-]", "_");
	}

	public static File gameDir(Context c, String gameId) {
		File d = new File(root(c), safe(gameId));
		//noinspection ResultOfMethodCallIgnored
		d.mkdirs();
		return d;
	}

	/**
	 * The vault's copies of one slot FILE: two engines of one system (Play!/ARMSX2, mGBA/gpSP,
	 * PCSX/SwanStation) share a game's slot numbers, so each copy's name carries a tag of the
	 * file it belongs to ("slot1-3fa2c09b1e.undo") and one engine's copy never stands for another's.
	 */
	private static String tag(File target) {
		String k = key(target);
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			byte[] d = md.digest(k.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < 5; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i]));
			return sb.toString();
		} catch (Exception e) {
			return Integer.toHexString(k.hashCode());
		}
	}

	private static File copyFile(Context c, String gameId, int slot, File target, String kind) {
		return new File(gameDir(c, gameId), "slot" + slot + "-" + tag(target) + "." + kind);
	}

	private static File undoFile(Context c, String gameId, int slot, File target) {
		return copyFile(c, gameId, slot, target, "undo");
	}

	private static File lockedFile(Context c, String gameId, int slot, File target) {
		return copyFile(c, gameId, slot, target, "locked");
	}

	/** FP01 test builds kept one locked copy per slot number ("slot1.locked"): still honoured when its SHA is the lock's. */
	private static File legacyLocked(Context c, String gameId, int slot) {
		return new File(gameDir(c, gameId), "slot" + slot + ".locked");
	}

	// ------------------------------------------------------------------ the index (file lock)

	private interface Work<T> {
		T run(JSONObject slots) throws Exception;
	}

	private static final Object LOCAL = new Object();

	/** Reads the index, runs {@code w} on its "slots", writes it back if {@code write}. */
	private static <T> T index(Context c, boolean write, Work<T> w) {
		synchronized (LOCAL) {
			File idx = new File(root(c), "index.json");
			try (RandomAccessFile raf = new RandomAccessFile(new File(root(c), ".lock"), "rw");
				 FileChannel ch = raf.getChannel();
				 FileLock ignored = ch.lock()) {
				JSONObject j = idx.isFile() ? Json.readOrNull(idx) : null;
				if (j == null) j = new JSONObject();
				JSONObject slots = j.optJSONObject("slots");
				if (slots == null) {
					slots = new JSONObject();
					j.put("slots", slots);
				}
				T r = w.run(slots);
				if (write) {
					j.put("version", 1);
					File tmp = new File(idx.getPath() + ".tmp");
					writeBytes(tmp, j.toString(1).getBytes(StandardCharsets.UTF_8));
					if (!tmp.renameTo(idx)) throw new IOException("index rename");
				}
				return r;
			} catch (Exception e) {
				Log.w(TAG, "index", e);
				return null;
			}
		}
	}

	private static String key(File f) {
		try {
			return f.getCanonicalPath();
		} catch (IOException e) {
			return f.getAbsolutePath();
		}
	}

	/** What the vault knows about a state file (a copy; empty when nothing). */
	public static JSONObject info(Context c, File target) {
		JSONObject o = index(c, false, s -> {
			JSONObject e = s.optJSONObject(key(target));
			return e == null ? new JSONObject() : new JSONObject(e.toString());
		});
		return o == null ? new JSONObject() : o;
	}

	private static void put(Context c, File target, String gameId, int slot, Work<Void> change) {
		index(c, true, s -> {
			String k = key(target);
			JSONObject e = s.optJSONObject(k);
			if (e == null) {
				e = new JSONObject();
				s.put(k, e);
			}
			if (gameId != null) e.put("gameId", gameId);
			if (slot >= 0) e.put("slot", slot);
			change.run(e);
			return null;
		});
	}

	// ------------------------------------------------------------------ files

	public static String sha256(File f) {
		try (InputStream in = new FileInputStream(f)) {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			byte[] b = new byte[65536];
			int n;
			while ((n = in.read(b)) > 0) md.update(b, 0, n);
			StringBuilder sb = new StringBuilder();
			for (byte x : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", x));
			return sb.toString();
		} catch (Exception e) {
			return null;
		}
	}

	private static void writeBytes(File f, byte[] data) throws IOException {
		try (FileOutputStream out = new FileOutputStream(f)) {
			out.write(data);
			out.getFD().sync();
		}
	}

	/** Free room for a copy of {@code bytes} (and some spare). */
	public static boolean room(File dir, long bytes) {
		return room(dir, bytes, SPARE_BYTES);
	}

	private static boolean room(File dir, long bytes, long spare) {
		if (testNoSpace) return false;
		try {
			StatFs st = new StatFs(dir.getPath());
			return st.getAvailableBytes() > bytes + spare;
		} catch (RuntimeException e) {
			return true;
		}
	}

	/** (QA m2) a file this small (a battery save: 8–512 KB) is written with less spare room than a state */
	static final long SMALL_FILE = 1024L * 1024;
	static final long SMALL_SPARE = 1024L * 1024;

	/** (QA m2) writeDurable refused for lack of room: the old file is untouched, the player is to be told. */
	public static final class NoSpaceException extends IOException {
		public NoSpaceException(String what) {
			super("no space for " + what);
		}
	}

	/**
	 * Copies {@code from} to {@code to} through a temporary file, checks the copy's SHA-256 against
	 * the source's, then puts it in place. Returns the SHA-256, or null (nothing changed at {@code to}).
	 */
	public static String copyVerified(File from, File to) {
		File tmp = new File(to.getPath() + ".tmp");
		try {
			String want = sha256(from);
			if (want == null) return null;
			if (!room(to.getParentFile(), from.length())) return null;
			try (InputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(tmp)) {
				byte[] b = new byte[65536];
				int n;
				while ((n = in.read(b)) > 0) out.write(b, 0, n);
				out.getFD().sync();
			}
			if (!want.equals(sha256(tmp)) || !tmp.renameTo(to)) {
				//noinspection ResultOfMethodCallIgnored
				tmp.delete();
				return null;
			}
			return want;
		} catch (IOException e) {
			Log.w(TAG, "copy " + from + " -> " + to, e);
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			return null;
		}
	}

	/**
	 * (C-006) A file of the player's game (resume point, battery save) written as a slot is: refused
	 * (IOException, the old file untouched) without room; a temporary file, synced, its size checked,
	 * then renamed over the old file. The temporary file never stays behind.
	 * (QA m2) Without room the exception is a {@link NoSpaceException}, for the caller to tell the player;
	 * a small file (up to {@link #SMALL_FILE}, a battery save) needs only {@link #SMALL_SPARE} spare room,
	 * not a state's 8 MiB, so a nearly full phone still keeps the game's own save.
	 */
	public static void writeDurable(File target, byte[] data) throws IOException {
		if (data == null || data.length == 0) throw new IOException("nothing to write");
		File dir = target.getParentFile();
		//noinspection ResultOfMethodCallIgnored
		if (dir != null) dir.mkdirs();
		long spare = data.length <= SMALL_FILE ? SMALL_SPARE : SPARE_BYTES;
		if (dir != null && !room(dir, data.length, spare)) throw new NoSpaceException(target.getName());
		File tmp = new File(target.getPath() + ".tmp");
		try {
			writeBytes(tmp, data);
			if (tmp.length() != data.length) throw new IOException("short write " + tmp.length() + "/" + data.length);
			if (!tmp.renameTo(target)) throw new IOException("rename " + target.getName());
		} catch (IOException e) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			throw e;
		}
	}

	/**
	 * Writes a state the app itself made (libretro): a temporary file, synced, its size checked,
	 * then renamed over the slot. Refused (LOCKED) for a locked slot.
	 */
	public static Result writeState(Context c, String gameId, int slot, File target, byte[] data) {
		if (data == null || data.length == 0) return Result.ERROR;
		if (isLocked(c, target)) return Result.LOCKED;
		File tmp = new File(target.getPath() + ".tmp");
		try {
			File dir = target.getParentFile();
			//noinspection ResultOfMethodCallIgnored
			if (dir != null) dir.mkdirs();
			if (dir != null && !room(dir, data.length)) return Result.NO_SPACE;
			writeBytes(tmp, data);
			if (tmp.length() != data.length || !tmp.renameTo(target)) {
				//noinspection ResultOfMethodCallIgnored
				tmp.delete();
				return Result.ERROR;
			}
			tagAbi(target);
			return Result.OK;
		} catch (IOException e) {
			//noinspection ResultOfMethodCallIgnored
			tmp.delete();
			return Result.ERROR;
		}
	}

	// ------------------------------------------------------------------ the layout a state was made with

	/**
	 * (owner 2026-12-16: «Барлық эмуляторда телефон мен телевизорда жалғастыруға болатын болсын») A core's save state
	 * is its memory, so it is read right only by a build with the same layout. «&lt;state&gt;.abi» says which layout
	 * made it: "64" = the 64-bit (arm64) layout, which every 32-bit core of Emuvo now has too (tools/xabi: a state made
	 * by either build continues with the same frames in the other; clownmdemu built for 32-bit with 64-bit `long`
	 * types, tools/cores/clownmdemu/lp64-state.py); "32" = made by a 32-bit build before that (2026-12-16 morning).
	 * No tag = made before tags, by a 64-bit build.
	 */
	public static final String LAYOUT_64 = "64", LAYOUT_32 = "32";
	/** The 32-bit cores (armeabi-v7a, Platform.ABI32_PLATFORMS) whose states have the 64-bit layout (checked).
	 *  (2026-12-16 evening: clownmdemu out again — its 64-bit-layout build crashed on the owner's 32-bit TV; its
	 *  32-bit build keeps its own layout, a phone's Mega Drive state is skipped there, the game's saves still go) */
	private static final java.util.Set<String> LP64_ON_32 = new java.util.HashSet<>(java.util.Arrays.asList(
			"mgba", "gpsp", "pcsx_rearmed", "swanstation", "bsnes"));
	/** Of those, the ones whose older 32-bit states ("32") have the same layout as well (all but clownmdemu, whose
	 *  32-bit build had 4-byte `long` until lp64-state.py). */
	private static final java.util.Set<String> SAME_BEFORE = new java.util.HashSet<>(java.util.Arrays.asList(
			"mgba", "gpsp", "pcsx_rearmed", "swanstation", "bsnes"));
	/** the core of the game running in this process (its library name without lib…_libretro_android.so) */
	private static volatile String core = "";

	/** The game screen's core (its file path): the layout tags follow it. */
	public static void useCore(String corePath) {
		String n = corePath == null ? "" : new File(corePath.replace("!/", "/")).getName();
		if (n.startsWith("lib")) n = n.substring(3);
		int k = n.indexOf("_libretro");
		core = k > 0 ? n.substring(0, k) : n;
	}

	/** The layout this process's core writes its states with. */
	static String layoutHere() {
		return Platform.ABI64 || LP64_ON_32.contains(core) ? LAYOUT_64 : LAYOUT_32;
	}

	public static void tagAbi(File state) {
		try {
			// (C-006) through a synced temporary file: a cut-off tag (empty) would read as another layout
			SharedFile.writeAtomic(new File(state.getPath() + ".abi"), layoutHere().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
		} catch (IOException ignored) {
		}
	}

	/** A state this process's core cannot read right (another layout): not loaded (the game starts anew / the slot
	 *  says it cannot load); the file itself stays. */
	public static boolean otherAbi(File state) {
		File tag = new File(state.getPath() + ".abi");
		String made = LAYOUT_64;
		if (tag.isFile() && tag.length() <= 8) {
			try {
				byte[] b = new byte[(int) tag.length()];
				try (java.io.FileInputStream in = new java.io.FileInputStream(tag)) {
					int n = in.read(b);
					made = new String(b, 0, Math.max(0, n), java.nio.charset.StandardCharsets.US_ASCII).trim();
				}
			} catch (IOException | RuntimeException ignored) {
			}
		}
		if (made.equals(layoutHere())) return false;
		// an older 32-bit state where this core's layout did not change
		return !(LAYOUT_32.equals(made) && SAME_BEFORE.contains(core));
	}

	// ------------------------------------------------------------------ Undo Save (FEATURE-71)

	/**
	 * Before a save into a slot: the slot's current version is copied (checked) as its undo copy.
	 * NOTHING = the slot is empty (no copy needed); LOCKED, NO_SPACE, ERROR = no copy: the caller
	 * must not overwrite silently.
	 */
	public static Result beforeOverwrite(Context c, String gameId, int slot, File target) {
		if (isLocked(c, target)) return Result.LOCKED;
		if (!target.isFile() || target.length() == 0) return Result.NOTHING;
		File undo = undoFile(c, gameId, slot, target);
		if (!room(undo.getParentFile(), target.length())) return Result.NO_SPACE;
		String sha = copyVerified(target, undo);
		if (sha == null) return Result.ERROR;
		try {
			JSONObject m = new JSONObject().put("sha256", sha).put("size", undo.length())
					.put("time", System.currentTimeMillis()).put("target", key(target)).put("slot", slot);
			writeBytes(new File(undo.getPath() + ".json"), m.toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			return Result.ERROR;
		}
		log("vault undo copy " + gameId + " slot " + slot + " " + sha.substring(0, 12));
		return Result.OK;
	}

	/** After a save: what was written (engine, time, size, SHA-256); the slot is the last saved one. */
	public static void afterSave(Context c, String gameId, int slot, File target, String engine) {
		if (!target.isFile()) return;
		String sha = sha256(target);
		long size = target.length();
		put(c, target, gameId, slot, e -> {
			e.put("engine", engine).put("savedAt", System.currentTimeMillis()).put("size", size).put("sha256", sha);
			return null;
		});
		try {
			writeBytes(new File(gameDir(c, gameId), "last-save.json"), new JSONObject().put("slot", slot)
					.put("target", key(target)).put("sha256", sha).put("time", System.currentTimeMillis())
					.put("size", size).put("mtime", target.lastModified())
					.toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception ignored) {
		}
		log("vault saved " + gameId + " slot " + slot + " " + engine + " " + (sha != null ? sha.substring(0, 12) : "?"));
	}

	/**
	 * The slot whose last save can be undone (its undo copy exists and the slot still holds what
	 * that save wrote), or -1.
	 */
	public static int undoSaveSlot(Context c, String gameId) {
		JSONObject last = Json.readOrNull(new File(gameDir(c, gameId), "last-save.json"));
		if (last == null) return -1;
		int slot = last.optInt("slot", -1);
		File target = new File(last.optString("target", ""));
		if (slot < 0 || !target.isFile() || !undoOf(c, gameId, slot, target)) return -1;
		// size and time (cheap: called while the pause menu is built); undoSave checks the copies' SHA-256
		return target.length() == last.optLong("size", -1) && target.lastModified() == last.optLong("mtime", -1) ? slot : -1;
	}

	/**
	 * Undo the last save: the slot's present version is kept as the new undo copy (so the undo can be
	 * undone), the previous one is put back (checked). The engine must not be writing the slot
	 * (the pause menu: the game is paused).
	 */
	public static Result undoSave(Context c, String gameId, int slot, File target) {
		if (isLocked(c, target)) return Result.LOCKED;
		File undo = undoFile(c, gameId, slot, target);
		JSONObject um = Json.readOrNull(new File(undo.getPath() + ".json"));
		// only a copy of this same file goes back into it (fpt4: Play! and ARMSX2 share the game's slot 1;
		// another engine's copy is never written into this engine's file)
		if (!undoOf(c, gameId, slot, target)) return Result.NOTHING;
		if (!undo.isFile() || um == null || !um.optString("sha256").equals(sha256(undo))) return Result.ERROR;
		File keep = copyFile(c, gameId, slot, target, "redo");
		String newer = target.isFile() ? copyVerified(target, keep) : null;
		if (target.isFile() && newer == null) return room(keep.getParentFile(), target.length()) ? Result.ERROR : Result.NO_SPACE;
		String back = copyVerified(undo, target);
		if (back == null) return Result.ERROR;
		try {
			// the newer version becomes the undo copy: undoing again brings it back
			if (newer != null && keep.renameTo(undo)) {
				writeBytes(new File(undo.getPath() + ".json"), new JSONObject().put("sha256", newer).put("size", undo.length())
						.put("time", System.currentTimeMillis()).put("target", key(target)).put("slot", slot)
						.toString().getBytes(StandardCharsets.UTF_8));
			}
			writeBytes(new File(gameDir(c, gameId), "last-save.json"), new JSONObject().put("slot", slot)
					.put("target", key(target)).put("sha256", back).put("time", System.currentTimeMillis())
					.put("size", target.length()).put("mtime", target.lastModified())
					.put("undone", true).toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception ignored) {
		}
		put(c, target, gameId, slot, e -> {
			e.put("savedAt", target.lastModified()).put("size", target.length()).put("sha256", back);
			return null;
		});
		log("vault undo save " + gameId + " slot " + slot + " -> " + back.substring(0, 12));
		return Result.OK;
	}

	// ------------------------------------------------------------------ Undo Load (FEATURE-71)

	/** The file an engine writes the running session into before a load (engines that save to a path). */
	public static File beforeLoadState(Context c, String gameId) {
		return new File(gameDir(c, gameId), "before-load.state");
	}

	/**
	 * Notes a restore point made just before loading {@code slot}: {@code how} says where the session
	 * is (a file here, or an engine slot), {@code persistent} files (battery saves) are copied too.
	 * False if a copy failed (the load then goes on without Undo, and the caller says so).
	 */
	public static boolean noteBeforeLoad(Context c, String gameId, int slot, String how, File... persistent) {
		File dir = new File(gameDir(c, gameId), "before-load");
		RetroFiles.deleteTree(dir);
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		JSONArray files = new JSONArray();
		boolean ok = true;
		if (persistent != null) {
			int i = 0;
			for (File p : persistent) {
				if (p == null || !p.isFile()) continue;
				File copy = new File(dir, (i++) + "-" + p.getName());
				String sha = copyVerified(p, copy);
				if (sha == null) {
					ok = false;
					continue;
				}
				try {
					files.put(new JSONObject().put("path", p.getAbsolutePath()).put("copy", copy.getName()).put("sha256", sha));
				} catch (JSONException ignored) {
				}
			}
		}
		try {
			writeBytes(new File(gameDir(c, gameId), "before-load.json"), new JSONObject().put("slot", slot).put("how", how)
					.put("time", System.currentTimeMillis()).put("files", files).put("complete", ok)
					.toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			return false;
		}
		log("vault before load " + gameId + " slot " + slot + " " + how + " persistent " + files.length() + (ok ? "" : " (copy failed)"));
		return ok;
	}

	/** The restore point of the last load, made after {@code since} (this game screen), or null. */
	public static JSONObject beforeLoad(Context c, String gameId, long since) {
		JSONObject j = Json.readOrNull(new File(gameDir(c, gameId), "before-load.json"));
		if (j == null || j.optLong("time") < since || j.optBoolean("used")) return null;
		return j;
	}

	/**
	 * After the engine put the restore point back: marks it used. The persistent files (SRAM, memory
	 * cards, NVRAM, Controller Pak) are NOT written back (FP02 §1): the running engine holds them in
	 * memory or open — a file replaced under it is overwritten from memory at the next flush, or its
	 * later writes go to the replaced file and are lost. Their checked copies stay in
	 * {@code before-load/} (protection, never deleted by this). True when the restore point existed.
	 */
	public static boolean restoreBeforeLoad(Context c, String gameId) {
		File meta = new File(gameDir(c, gameId), "before-load.json");
		JSONObject j = Json.readOrNull(meta);
		if (j == null) return false;
		try {
			j.put("used", true);
			writeBytes(meta, j.toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception e) {
			log("vault undo load " + gameId + " mark failed");
			return false;
		}
		JSONArray files = j.optJSONArray("files");
		log("vault undo load " + gameId + " ok, persistent kept as copies " + (files != null ? files.length() : 0));
		return true;
	}

	// ------------------------------------------------------------------ Save Lock (FEATURE-73)

	public static boolean isLocked(Context c, File target) {
		Boolean b = index(c, false, s -> {
			JSONObject e = s.optJSONObject(key(target));
			return e != null && e.optBoolean("locked");
		});
		return b != null && b;
	}

	/**
	 * Locks a slot: its present version is copied (checked) as the locked one; from now on a save
	 * or an import into it is refused, it cannot be deleted, and a version written over it by an
	 * engine is replaced by the locked one ({@link #enforceLock}).
	 */
	public static Result lock(Context c, String gameId, int slot, File target) {
		if (!target.isFile()) return Result.NOTHING;
		File copy = lockedFile(c, gameId, slot, target);
		if (!room(copy.getParentFile(), target.length())) return Result.NO_SPACE;
		String sha = copyVerified(target, copy);
		if (sha == null) return Result.ERROR;
		put(c, target, gameId, slot, e -> {
			e.put("locked", true).put("lockSha", sha).put("lockedAt", System.currentTimeMillis());
			return null;
		});
		log("vault lock " + gameId + " slot " + slot + " " + sha.substring(0, 12));
		return Result.OK;
	}

	/** Unlocks (only by the user's explicit choice); the locked copy is removed, the slot stays. */
	public static void unlock(Context c, String gameId, int slot, File target) {
		put(c, target, gameId, slot, e -> {
			e.put("locked", false);
			e.remove("lockSha");
			return null;
		});
		//noinspection ResultOfMethodCallIgnored
		lockedFile(c, gameId, slot, target).delete();
		log("vault unlock " + gameId + " slot " + slot);
	}

	/**
	 * A locked slot changed on disk (an engine wrote it anyway, an old version of the app): the
	 * locked version is put back. True if it was restored.
	 */
	public static boolean enforceLock(Context c, String gameId, int slot, File target) {
		JSONObject e = info(c, target);
		if (!e.optBoolean("locked")) return false;
		String want = e.optString("lockSha");
		String now = target.isFile() ? sha256(target) : null;
		if (want.equals(now)) return false;
		File copy = lockedFile(c, gameId, slot, target);
		if (!want.equals(sha256(copy))) copy = legacyLocked(c, gameId, slot);
		if (!want.equals(sha256(copy))) return false;
		boolean ok = copyVerified(copy, target) != null;
		log("vault lock restored " + gameId + " slot " + slot + " " + ok);
		return ok;
	}

	/** Locked state files among {@code files} (import, delete). */
	public static List<File> locked(Context c, List<File> files) {
		List<File> out = new ArrayList<>();
		index(c, false, s -> {
			for (File f : files) {
				JSONObject e = s.optJSONObject(key(f));
				if (e != null && e.optBoolean("locked")) out.add(f);
			}
			return null;
		});
		return out;
	}

	/** A game has a locked slot (its saves are kept when the game is deleted). */
	public static boolean hasLocks(Context c, String gameId) {
		Boolean b = index(c, false, s -> {
			Iterator<String> it = s.keys();
			while (it.hasNext()) {
				JSONObject e = s.optJSONObject(it.next());
				if (e != null && e.optBoolean("locked") && gameId.equals(e.optString("gameId"))) return true;
			}
			return false;
		});
		return b != null && b;
	}

	/**
	 * Notes that a state file exists for a game's slot (the game screens tell it when their pause
	 * menu opens), so the save manager also lists the slots of engines whose file names only the
	 * running engine knows (Dolphin's disc id). Nothing is written when it is already known.
	 */
	public static void remember(Context c, String gameId, int slot, File target, String engine) {
		if (gameId == null || target == null || !target.isFile()) return;
		JSONObject e = info(c, target);
		if (e.has("gameId") && (engine == null || e.has("engine"))) return;
		put(c, target, gameId, slot, x -> {
			if (engine != null && !x.has("engine")) x.put("engine", engine);
			return null;
		});
	}

	/** The state files the vault knows for a game: {file, entry}. */
	public static List<Object[]> known(Context c, String gameId) {
		List<Object[]> out = new ArrayList<>();
		index(c, false, s -> {
			Iterator<String> it = s.keys();
			while (it.hasNext()) {
				String k = it.next();
				JSONObject e = s.optJSONObject(k);
				if (e != null && gameId.equals(e.optString("gameId"))) out.add(new Object[]{new File(k), new JSONObject(e.toString())});
			}
			return null;
		});
		return out;
	}

	// ------------------------------------------------------------------ names, trash (FEATURE-30)

	public static void setLabel(Context c, String gameId, int slot, File target, String label) {
		put(c, target, gameId, slot, e -> {
			if (label == null || label.trim().isEmpty()) e.remove("label");
			else e.put("label", label.trim());
			return null;
		});
	}

	/**
	 * Deletes a slot so it can be restored: the file goes to this game's trash (checked copy, then
	 * the slot file is removed). Refused for a locked slot.
	 */
	public static Result trash(Context c, String gameId, int slot, File target) {
		if (isLocked(c, target)) return Result.LOCKED;
		if (!target.isFile()) return Result.NOTHING;
		File dir = new File(gameDir(c, gameId), "trash");
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		long t = System.currentTimeMillis();
		File copy = new File(dir, t + "-slot" + slot);
		String sha = copyVerified(target, copy);
		if (sha == null) return room(dir, target.length()) ? Result.ERROR : Result.NO_SPACE;
		try {
			JSONObject e = info(c, target);
			writeBytes(new File(copy.getPath() + ".json"), e.put("target", target.getAbsolutePath()).put("slot", slot)
					.put("sha256", sha).put("deletedAt", t).toString().getBytes(StandardCharsets.UTF_8));
		} catch (Exception ex) {
			//noinspection ResultOfMethodCallIgnored
			copy.delete();
			return Result.ERROR;
		}
		if (!target.delete()) return Result.ERROR;
		// the engine's picture of the slot (PPSSPP .jpg) goes with it
		File pic = new File(target.getPath().replaceAll("\\.ppst$", ".jpg"));
		if (!pic.equals(target) && pic.isFile()) //noinspection ResultOfMethodCallIgnored
			pic.renameTo(new File(copy.getPath() + ".jpg"));
		index(c, true, s -> {
			s.remove(key(target));
			return null;
		});
		File[] all = dir.listFiles((d, n) -> !n.endsWith(".json") && !n.endsWith(".jpg"));
		if (all != null && all.length > TRASH_KEEP) {
			java.util.Arrays.sort(all, (a, b) -> a.getName().compareTo(b.getName()));
			for (int i = 0; i < all.length - TRASH_KEEP; i++) {
				//noinspection ResultOfMethodCallIgnored
				all[i].delete();
				//noinspection ResultOfMethodCallIgnored
				new File(all[i].getPath() + ".json").delete();
				//noinspection ResultOfMethodCallIgnored
				new File(all[i].getPath() + ".jpg").delete();
			}
		}
		log("vault trash " + gameId + " slot " + slot + " " + sha.substring(0, 12));
		return Result.OK;
	}

	/** This game's deleted slots, newest first: {file, meta}. */
	public static List<Object[]> trashed(Context c, String gameId) {
		List<Object[]> out = new ArrayList<>();
		File[] all = new File(gameDir(c, gameId), "trash").listFiles((d, n) -> !n.endsWith(".json") && !n.endsWith(".jpg"));
		if (all == null) return out;
		java.util.Arrays.sort(all, (a, b) -> b.getName().compareTo(a.getName()));
		for (File f : all) {
			JSONObject m = Json.readOrNull(new File(f.getPath() + ".json"));
			if (m != null) out.add(new Object[]{f, m});
		}
		return out;
	}

	/** Puts a deleted slot back (only into an empty slot: a used one is never replaced, NOTHING). */
	public static Result restoreTrashed(Context c, String gameId, File copy) {
		JSONObject m = Json.readOrNull(new File(copy.getPath() + ".json"));
		if (m == null || !m.optString("sha256").equals(sha256(copy))) return Result.ERROR;
		File target = new File(m.optString("target"));
		if (target.exists()) return Result.NOTHING; // the slot is used again: never replaced
		File dir = target.getParentFile();
		//noinspection ResultOfMethodCallIgnored
		if (dir != null) dir.mkdirs();
		if (copyVerified(copy, target) == null) return Result.ERROR;
		File pic = new File(copy.getPath() + ".jpg");
		if (pic.isFile()) //noinspection ResultOfMethodCallIgnored
			pic.renameTo(new File(target.getPath().replaceAll("\\.ppst$", ".jpg")));
		int slot = m.optInt("slot", -1);
		String label = m.optString("label", null);
		String engine = m.optString("engine", null);
		put(c, target, gameId, slot, e -> {
			if (label != null) e.put("label", label);
			if (engine != null) e.put("engine", engine);
			e.put("sha256", m.optString("sha256")).put("size", target.length()).put("savedAt", target.lastModified());
			return null;
		});
		//noinspection ResultOfMethodCallIgnored
		copy.delete();
		//noinspection ResultOfMethodCallIgnored
		new File(copy.getPath() + ".json").delete();
		log("vault restored " + gameId + " slot " + slot);
		return Result.OK;
	}

	/** FEATURE-40 Quick Save / Quick Load: the slot saved last for this game (1 if none yet), 1–3. */
	public static int quickSlot(Context c, String gameId) {
		if (gameId == null) return 1;
		JSONObject last = Json.readOrNull(new File(gameDir(c, gameId), "last-save.json"));
		int s = last != null ? last.optInt("slot", 1) : 1;
		return s >= 1 && s <= 3 ? s : 1;
	}

	/** The slot's undo copy exists and was taken from this very file (two engines of one system share slot numbers). */
	public static boolean hasUndo(Context c, String gameId, int slot, File target) {
		return undoOf(c, gameId, slot, target);
	}

	private static boolean undoOf(Context c, String gameId, int slot, File target) {
		File undo = undoFile(c, gameId, slot, target);
		if (!undo.isFile() || target == null) return false;
		JSONObject um = Json.readOrNull(new File(undo.getPath() + ".json"));
		return um != null && um.optString("target", "").equals(key(target));
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", s);
		else Log.i(TAG, s);
	}

	/** File helpers without the app module. */
	static final class RetroFiles {
		static void deleteTree(File f) {
			if (f == null || !f.exists()) return;
			File[] k = f.listFiles();
			if (k != null) for (File x : k) deleteTree(x);
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}
}
