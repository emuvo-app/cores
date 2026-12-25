/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

/**
 * The Intent extras the host puts on an engine's game screen (plain strings: the only things that
 * cross from the host's process to a game process, with the files of GamePaths and EngineDirs).
 */
public final class GameExtras {
	private GameExtras() {
	}

	public static final String GAME_PATH = "mb_game_path";
	/** a game kept in the user's Emuvo folder: its content:// URI */
	public static final String GAME_URI = "mb_game_uri";
	public static final String GAME_ID = "mb_game_id";
	public static final String TITLE = "mb_title";
	public static final String PLATFORM = "mb_platform";
	/** PSP: PPSSPP's memory stick folder */
	public static final String MEMSTICK = "mb_memstick";
	/** Dreamcast: Flycast's home folder */
	public static final String HOME_DIR = "mb_home_dir";
	/** PS2 (Play!, ARMSX2): the engine's data folder */
	public static final String DATA_DIR = "mb_data_dir";
	/** PS2 (ARMSX2): the BIOS folder */
	public static final String BIOS_DIR = "mb_bios_dir";
	/** GameCube/Wii (Dolphin) */
	public static final String USER_DIR = "mb_user_dir";
	public static final String CACHE_DIR = "mb_cache_dir";
	/** N64: the core's options (key, value, key, value, ...) as the host chose them */
	public static final String CORE_OPTIONS = "mb_core_options";
	/** The game's volume in percent, 0 = «Звук игры» off (an engine of its own: N64, PS2, Arcade; GraphicsSettings.engineVolume) */
	public static final String VOLUME = "mb_volume";
}
