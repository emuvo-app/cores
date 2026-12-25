/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.nio.charset.StandardCharsets;

/**
 * C-008: the stream's 4-digit PIN cannot be found by trying. Every try is counted before the PIN is
 * compared (parallel connections included); after FREE_TRIES wrong ones every hello is refused for a
 * while, 30 s, then twice as long each time up to 15 min. The right PIN starts the count again.
 * About 10 000 / 2 / 5 lock periods are needed to guess it: days, not minutes.
 * R04-N01: also the PIN of a network game (game_retro NetplaySession), hence public.
 */
public final class PinGuard {
	static final int FREE_TRIES = 5;
	static final long FIRST_LOCK_MS = 30_000L;
	static final long MAX_LOCK_MS = 15 * 60_000L;

	private int tries;
	private int locks;
	private long lockedUntil = Long.MIN_VALUE;

	/** May one more PIN be compared now? (now: a monotonic clock, ms) */
	public synchronized boolean tryAttempt(long now) {
		if (now < lockedUntil) return false;
		if (++tries > FREE_TRIES) {
			lockedUntil = now + Math.min(MAX_LOCK_MS, FIRST_LOCK_MS << Math.min(locks, 5));
			locks++;
			tries = 0;
			return false;
		}
		return true;
	}

	/**
	 * QA m6: ms until hellos are taken again (0: not locked). While locked the hello is answered
	 * "BUSY", not "NO": the viewer is told to wait instead of being told the PIN is wrong.
	 */
	public synchronized long lockedFor(long now) {
		return now < lockedUntil ? lockedUntil - now : 0;
	}

	/** for tests: until when hellos are refused */
	synchronized long lockedUntil() {
		return lockedUntil;
	}

	/** The right PIN came: the count starts again. */
	public synchronized void success() {
		tries = 0;
		locks = 0;
	}

	/** Comparison in constant time (the time does not tell how many digits were right). */
	public static boolean same(String expected, String given) {
		if (expected == null || given == null) return false;
		return java.security.MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
				given.getBytes(StandardCharsets.UTF_8));
	}
}
