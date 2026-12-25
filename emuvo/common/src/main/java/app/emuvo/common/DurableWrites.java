/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * (QA m3) The game's own files (resume point auto.state, battery save game.srm) written with
 * {@link SaveVault#writeDurable} on ONE thread of this process, in the order they were asked for.
 * <p>
 * {@link #later} lets onPause hand a state of several MB to that thread instead of syncing it on the
 * main thread (the system waits for onPause before it shows the next screen); {@link #now} writes in the
 * same queue and waits, so a later synchronous write can never be overtaken by an older queued one, and
 * {@link #drain} waits for everything queued (onStop, before the process may be cached and killed; before
 * a file is read or deleted). A write cut by the process's death leaves the old file whole
 * (writeDurable: temporary file, sync, rename): only that newest write is lost, never the older save.
 */
public final class DurableWrites {
	/** What a queued write reports when it could not be made (the old file is untouched). */
	public interface Failure {
		void failed(File target, IOException e);
	}

	private static final Object LOCK = new Object();
	private static int pending;
	private static ExecutorService queue;
	private static volatile Thread worker;

	private DurableWrites() {
	}

	private static ExecutorService queue() {
		synchronized (LOCK) {
			if (queue == null) {
				queue = Executors.newSingleThreadExecutor(r -> {
					Thread t = new Thread(r, "mb-durable-writes");
					t.setDaemon(true);
					worker = t;
					return t;
				});
			}
			return queue;
		}
	}

	private static void done() {
		synchronized (LOCK) {
			pending--;
			LOCK.notifyAll();
		}
	}

	private static Future<?> submit(File target, byte[] data, Runnable after, Failure failure, IOException[] out) {
		synchronized (LOCK) {
			pending++;
		}
		try {
			return queue().submit(() -> {
				try {
					SaveVault.writeDurable(target, data);
					if (after != null) after.run();
				} catch (IOException e) {
					if (out != null) out[0] = e;
					if (failure != null) failure.failed(target, e);
				} catch (RuntimeException e) {
					IOException x = new IOException(e);
					if (out != null) out[0] = x;
					if (failure != null) failure.failed(target, x);
				} finally {
					done();
				}
			});
		} catch (RuntimeException e) {
			done();
			throw e;
		}
	}

	/**
	 * Queues the write and returns at once. {@code after} runs on the queue's thread once the file is in
	 * place (e.g. its ABI tag); {@code failure} there when it was not written.
	 */
	public static void later(File target, byte[] data, Runnable after, Failure failure) {
		submit(target, data, after, failure, null);
	}

	/** Writes in the queue's order (after every write queued before) and waits for it. */
	public static void now(File target, byte[] data) throws IOException {
		if (Thread.currentThread() == worker) { // asked from a queued job itself: waiting would never end
			SaveVault.writeDurable(target, data);
			return;
		}
		IOException[] out = new IOException[1];
		Future<?> f = submit(target, data, null, null, out);
		boolean interrupted = false;
		while (true) {
			try {
				f.get();
				break;
			} catch (InterruptedException e) {
				interrupted = true; // the write goes on; it is waited for all the same
			} catch (java.util.concurrent.ExecutionException e) {
				throw new IOException(e.getCause());
			}
		}
		if (interrupted) Thread.currentThread().interrupt();
		if (out[0] != null) throw out[0];
	}

	/** Waits until every queued write is done, at most {@code timeoutMs}; true when none is left. */
	public static boolean drain(long timeoutMs) {
		long end = System.currentTimeMillis() + timeoutMs;
		synchronized (LOCK) {
			while (pending > 0) {
				long left = end - System.currentTimeMillis();
				if (left <= 0) return false;
				try {
					LOCK.wait(left);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return pending == 0;
				}
			}
			return true;
		}
	}

	/** Writes queued and not done yet (tests, logs). */
	public static int pending() {
		synchronized (LOCK) {
			return pending;
		}
	}
}
