/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A small file that several processes of the app change (the host and the game screens, which run
 * in their own processes): every change is read – change – write under one lock that holds across
 * threads (a lock per file in this process) and processes (a file lock on "&lt;file&gt;.lock"), and the
 * new content replaces the old one at once (written to a temporary file of its own beside it, synced, renamed), so a
 * reader never sees half a file and no change of another process is lost.
 */
public final class SharedFile {
	private static final Map<String, ReentrantLock> LOCKS = new HashMap<>();

	public interface Change {
		/** the old content (null: no file yet) → the new one (null: leave the file as it is) */
		byte[] apply(byte[] old) throws Exception;
	}

	public interface JsonChange {
		/** changes the object in place; false: nothing to write */
		boolean apply(JSONObject o) throws Exception;
	}

	private SharedFile() {
	}

	private static ReentrantLock lockOf(File f) {
		synchronized (LOCKS) {
			String k = f.getAbsolutePath();
			ReentrantLock l = LOCKS.get(k);
			if (l == null) LOCKS.put(k, l = new ReentrantLock());
			return l;
		}
	}

	/** Reads, changes and writes the file under the lock; returns the content now in the file. */
	public static byte[] update(File f, Change change) throws IOException {
		ReentrantLock in = lockOf(f);
		in.lock();
		try {
			File dir = f.getParentFile();
			if (dir != null && !dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("no folder " + dir);
			try (RandomAccessFile raf = new RandomAccessFile(new File(f.getParentFile(), "." + f.getName() + ".lock"), "rw");
				 FileChannel ch = raf.getChannel();
				 FileLock ignored = ch.lock()) {
				byte[] old = f.isFile() ? read(f) : null;
				byte[] now;
				try {
					now = change.apply(old);
				} catch (IOException e) {
					throw e;
				} catch (Exception e) {
					throw new IOException(e);
				}
				if (now == null) return old;
				writeAtomic(f, now);
				return now;
			}
		} finally {
			in.unlock();
		}
	}

	/** {@link #update} of a JSON object file (a broken or missing file starts as {}). */
	public static JSONObject updateJson(File f, JsonChange change) throws IOException {
		final JSONObject[] out = new JSONObject[1];
		update(f, old -> {
			JSONObject o;
			try {
				o = old != null ? new JSONObject(new String(old, StandardCharsets.UTF_8)) : new JSONObject();
			} catch (Exception e) {
				o = new JSONObject();
			}
			out[0] = o;
			return change.apply(o) ? o.toString().getBytes(StandardCharsets.UTF_8) : null;
		});
		return out[0];
	}

	public static byte[] read(File f) throws IOException {
		try (FileInputStream in = new FileInputStream(f)) {
			java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
			return b.toByteArray();
		}
	}

	/**
	 * Writes beside the file (a temporary file of this write only), syncs, then renames over it (the old
	 * content stays whole until then). Two writers without update()'s lock: the last rename wins, whole.
	 */
	public static void writeAtomic(File f, byte[] data) throws IOException {
		File dir = f.getAbsoluteFile().getParentFile();
		// (QA n1) a temporary file of its own for every write ("." + name + "." + random + ".tmp", made with
		// O_EXCL): two processes or threads writing the same file without update()'s lock (Json.write,
		// ControlProfiles) no longer share one ".name.tmp" — the later rename then failed or renamed the other
		// writer's half-written file
		File tmp = File.createTempFile("." + f.getName() + ".", ".tmp", dir);
		boolean done = false;
		try {
			try (FileOutputStream out = new FileOutputStream(tmp)) {
				out.write(data);
				out.getFD().sync();
			}
			if (!tmp.renameTo(f)) throw new IOException("rename " + f);
			done = true;
		} finally {
			//noinspection ResultOfMethodCallIgnored
			if (!done) tmp.delete();
		}
		dropStaleTemporaries(dir, f.getName());
	}

	/** temporaries older than this are left by a process that died while writing (never one still being written) */
	static final long STALE_TMP_MS = 10 * 60 * 1000L;
	private static final java.util.Set<String> SWEPT = new java.util.HashSet<>();

	/** Once per folder and file in this process: the temporary files a killed writer left behind ("." + name + ".…tmp"). */
	private static void dropStaleTemporaries(File dir, String name) {
		if (dir == null) return;
		synchronized (SWEPT) {
			if (!SWEPT.add(new File(dir, name).getPath())) return;
		}
		final String head = "." + name + ".";
		File[] old = dir.listFiles((d, n) -> n.startsWith(head) && n.endsWith(".tmp"));
		if (old == null) return;
		long before = System.currentTimeMillis() - STALE_TMP_MS;
		for (File x : old) {
			//noinspection ResultOfMethodCallIgnored
			if (x.lastModified() < before) x.delete();
		}
	}
}
