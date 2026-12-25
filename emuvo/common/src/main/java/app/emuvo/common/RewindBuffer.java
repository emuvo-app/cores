/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.util.ArrayDeque;

/**
 * FEATURE-02 Rewind: the game's recent states in memory only (never a file, never a save slot or a
 * battery save), newest last, within a byte budget and a number of states; the oldest go first.
 * Rewinding takes the newest back out. Everything is dropped with {@link #clear} (leaving the game).
 */
public final class RewindBuffer {
	private final ArrayDeque<byte[]> states = new ArrayDeque<>();
	private final long budget;
	private final int maxStates;
	private long bytes;

	public RewindBuffer(long budgetBytes, int maxStates) {
		this.budget = Math.max(1, budgetBytes);
		this.maxStates = Math.max(1, maxStates);
	}

	/**
	 * How many frames apart the states are taken so that {@code seconds} of play fit in the budget
	 * (at least every {@code minFrames}); 0 = not even 10 states fit (the state is too big).
	 */
	public static int framesBetween(int stateBytes, int seconds, long budgetBytes, int minFrames) {
		if (stateBytes <= 0) return 0;
		long fit = budgetBytes / stateBytes;
		if (fit < 10) return 0;
		long frames = seconds * 60L;
		long every = (frames + fit - 1) / fit;
		return (int) Math.max(minFrames, every);
	}

	public synchronized void push(byte[] state) {
		if (state == null || state.length == 0 || state.length > budget) return;
		states.addLast(state);
		bytes += state.length;
		while (states.size() > maxStates || bytes > budget) {
			byte[] old = states.pollFirst();
			if (old == null) break;
			bytes -= old.length;
		}
	}

	/** The newest state, taken out (null when empty). */
	public synchronized byte[] pop() {
		byte[] s = states.pollLast();
		if (s != null) bytes -= s.length;
		return s;
	}

	public synchronized int size() {
		return states.size();
	}

	public synchronized long bytes() {
		return bytes;
	}

	public synchronized void clear() {
		states.clear();
		bytes = 0;
	}
}
