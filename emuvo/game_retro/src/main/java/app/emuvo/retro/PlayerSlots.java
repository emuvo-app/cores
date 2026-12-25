/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import android.content.Context;
import android.content.SharedPreferences;
import app.emuvo.common.Platform;

/**
 * The player places of one game screen (as many as the system and its engine have: no fixed 1–4). A place holds one controller (a gamepad, later also a
 * phone used as a gamepad), identified by a stable key; Player N plays on the core's port N-1.
 * <p>
 * Rules: a new controller never moves anyone; it takes the place it had last time if that is free,
 * otherwise the first free place. A disconnected controller frees its place but is remembered, so
 * when it comes back and the place is still free it gets it again. The phone's own touch buttons
 * always play as Player 1 and take no place.
 */
public final class PlayerSlots {
	/**
	 * The players' places: 8 (owner, 2026-12-13: as many as the original console — PS1 with two Multitaps). LibretroDroid
	 * 0.14 keeps 4 ports (FP05 test: a key on a fifth port aborted the game process natively), so places 5–8 go to
	 * libmbgl (ExtraPads). The real number of a game is {@link #platformMax}, never more.
	 */
	public static final int MAX = 8;
	private static final String PREFS = "mb_players";

	private final SharedPreferences prefs;
	private final String[] occupant = new String[MAX];
	private int players;

	public PlayerSlots(Context c, int players) {
		prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
		this.players = Math.max(1, Math.min(MAX, players));
	}

	/** Places open in this game (1 for a one-player game). */
	public int players() {
		return players;
	}

	public void setPlayers(int n) {
		players = Math.max(1, Math.min(MAX, n));
		for (int i = players; i < MAX; i++) occupant[i] = null;
	}

	public synchronized int slotOf(String key) {
		for (int i = 0; i < players; i++) if (key.equals(occupant[i])) return i;
		return -1;
	}

	public synchronized String occupant(int slot) {
		return slot >= 0 && slot < MAX ? occupant[slot] : null;
	}

	/** A controller appeared: its place (unchanged if it already has one), or -1 if all are taken. */
	public synchronized int connect(String key) {
		int s = slotOf(key);
		if (s >= 0) return s;
		int last = prefs.getInt(key, -1);
		if (last >= 0 && last < players && occupant[last] == null) {
			occupant[last] = key;
			return last;
		}
		for (int i = 0; i < players; i++) {
			if (occupant[i] == null) {
				occupant[i] = key;
				remember(key, i);
				return i;
			}
		}
		return -1;
	}

	/**
	 * A second phone with the screen (StreamGuestActivity): the first free place after player 1,
	 * which stays the game phone's own (its touch buttons); -1 if none.
	 */
	public synchronized int connectAfterFirst(String key) {
		int s = slotOf(key);
		if (s >= 0) return s;
		for (int i = 1; i < players; i++) {
			if (occupant[i] == null) {
				occupant[i] = key;
				remember(key, i);
				return i;
			}
		}
		return -1;
	}

	/** A controller went away: its place is free, it is remembered for its return. */
	public synchronized int disconnect(String key) {
		int s = slotOf(key);
		if (s >= 0) occupant[s] = null;
		return s;
	}

	/**
	 * Puts a controller on a place chosen by the user. If someone is there, the two change places
	 * (or the other one is left without a place if the moved controller had none).
	 */
	public synchronized void assign(String key, int slot) {
		if (slot < 0 || slot >= players) return;
		int from = slotOf(key);
		String other = occupant[slot];
		occupant[slot] = key;
		remember(key, slot);
		if (from >= 0 && from != slot) {
			occupant[from] = other;
			if (other != null) remember(other, from);
		}
	}

	public synchronized void clear(int slot) {
		if (slot >= 0 && slot < MAX) occupant[slot] = null;
	}

	private void remember(String key, int slot) {
		prefs.edit().putInt(key, slot).apply();
	}

	/** Players a system can have on one screen (with the adapters Emuvo switches on). */
	public static int platformMax(Platform p) {
		return platformMax(p, app.emuvo.common.BuildConfig.PLAYERS_EXTENDED);
	}

	/**
	 * (owner, 2026-12-13: «оригиналға жеткіз») as many players as the original console with its own adapters: PS1 8 (two
	 * Multitaps), SNES 5 (the Super Multitap in port 2), Mega Drive / Mega-CD 8 (a Team Player in each port: clownmdemu
	 * patched to read the second tap's four, tools/cores/clownmdemu/team-player-8.py).
	 *
	 * (C-010, owner 2026-12-23: 8 players stay) editions.json players_extended is true in both editions, as the
	 * product is: the flag no longer differs between them and changes nothing here.
	 *
	 * @param extended (kept for the callers; every adapter is on in both editions now)
	 */
	public static int platformMax(Platform p, boolean extended) {
		switch (p) {
			case PSX: // the core's Multitaps: port 1 (players 1–4, 5 on port 2), both ports (1–8)
				return 8;
			case SNES: // bsnes's Super Multitap in port 2: players 2–5 on it
				return 5;
			case MEGADRIVE: // clownmdemu's Team Players (Sega's protocol: players 1–4 port 1, 5–8 port 2; EA's 4 Way Play
			case SEGACD:    // in the game's emulator options): Hyper Dunk, Super League CD
				return 8;
			case N64:
			case DREAMCAST:
			case GAMECUBE:
			case WII:
				return 4;
			case NES: // FCEUmm: two pads (the Four Score's four not switched on)
			case SMS: // Gearsystem: two pads
			case SG1000:
			// package B: the home consoles' second controller (the handhelds: one player)
			case PCE: case PCECD: case SGX: case A2600: case A7800: case A5200: case A800: case COLECO: case INTV: case CHANNELF: case ODYSSEY2: case UZEBOX: case PCFX: case SEGA32X: case PICO:
			// package C+D: two controllers (C64 / Amiga / Spectrum: the second joystick port)
			case SATURN: case NEOGEO: case NEOCD: case JAGUAR: case JAGUARCD: case CD32: case CDTV: case ATARIST: case MAC: case PC98: case C64: case C128: case VIC20: case PLUS4: case AMIGA: case VECTREX: case ARCADE: case CPC: case MSX: case APPLE2:
			case PS2: case NAMCO246:
			case DOS: // DOSBox Pure: the second joystick (two-player DOS games; owner, 2026-11-29)
				return 2;
			default: // GBA, DS, PSP (one screen per player), Java
				return 1;
		}
	}
}
