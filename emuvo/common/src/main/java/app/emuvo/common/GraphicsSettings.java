/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.RectF;


/**
 * Picture settings. The general values (Settings → Graphics) apply to every console game; a game
 * may override any of them in its own {@link RetroSettings} (a null / 0 value there means
 * "as in the general settings").
 */
public final class GraphicsSettings {
	public static final int FILTER_SHARP = 0, FILTER_SMOOTH = 1, FILTER_CRT = 2, FILTER_LCD = 3;
	public static final int[] SCALES = {100, 90, 80, 70};
	public static final int ASPECT_CORE = 0, ASPECT_WIDE = 1;
	/** 0 = the system's own default (2x for PSP/N64/DC/PS2, 1x for GameCube/Wii) */
	public static final int RESOLUTION_AUTO = 0;

	private static final String FILE = "mb_graphics";

	public int filter = FILTER_SHARP;
	public int scale = 100;
	public int aspect = ASPECT_CORE;
	public int resolution = RESOLUTION_AUTO;

	public static GraphicsSettings global(Context c) {
		GraphicsSettings g = new GraphicsSettings();
		if (SafeMode.active()) return g; // FEATURE-37: the defaults
		SharedPreferences p = prefs(c);
		g.filter = p.getInt("filter", FILTER_SHARP);
		g.scale = p.getInt("scale", 100);
		g.aspect = p.getInt("aspect", ASPECT_CORE);
		g.resolution = p.getInt("resolution", RESOLUTION_AUTO);
		return g;
	}

	public void saveGlobal(Context c) {
		prefs(c).edit()
				.putInt("filter", filter)
				.putInt("scale", scale)
				.putInt("aspect", aspect)
				.putInt("resolution", resolution)
				.commit();
	}

	@SuppressWarnings("deprecation")
	private static SharedPreferences prefs(Context c) {
		// read again when another process changed it: Settings (main process) writes, the game
		// screens (:retro, the engines' processes) read, and their process stays between games
		return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
	}

	// ---- values in effect for one game ----

	public static int filter(Context c, RetroSettings s) {
		if (s.gfxFilter != null) return s.gfxFilter;
		return s.platform != null ? filterFor(c, s.platform) : global(c).filter;
	}

	public static int scale(Context c, RetroSettings s) {
		if (s.gfxScale != null) return s.gfxScale;
		return s.platform != null ? scaleFor(c, s.platform) : global(c).scale;
	}

	public static int aspect(Context c, RetroSettings s) {
		if (s.gfxAspect != null) return s.gfxAspect;
		return s.platform != null ? aspectFor(c, s.platform) : global(c).aspect;
	}

	// ---- one console's values (Settings → Consoles → <console> → Graphics) ----
	// Keys "<name>.<platform id>"; missing = auto. Before the console pages there was one general
	// value for every console: when it was chosen it still applies until the console has its own.

	/** "Auto" in a console's picture setting. */
	public static final int AUTO = -1;

	/** The console's own value, or {@link #AUTO}. */
	public static int platformValue(Context c, Platform p, String name) {
		if (SafeMode.active()) return AUTO; // FEATURE-37: the console's choices are not used
		return prefs(c).getInt(name + "." + p.id, AUTO);
	}

	/**
	 * A console value picked in a list: the value that is already the automatic one is not stored
	 * (AUTO), so the console keeps following the automatic choice (MASTER-08 SD-01: one rule for the
	 * resolution, filter and volume rows).
	 */
	public static int orAuto(int value, int auto) {
		return value == auto ? AUTO : value;
	}

	public static void setPlatformValue(Context c, Platform p, String name, int value) {
		SharedPreferences.Editor e = prefs(c).edit();
		if (value == AUTO) e.remove(name + "." + p.id);
		else e.putInt(name + "." + p.id, value);
		e.commit();
	}

	/** The old general value (before the console pages), or AUTO when it was never chosen. */
	private static int oldGeneral(Context c, String name) {
		SharedPreferences p = prefs(c);
		return p.contains(name) ? p.getInt(name, AUTO) : AUTO;
	}

	/** Auto filter: sharp pixels for 2D consoles, smooth for 3D ones (their picture is scaled). */
	public static int autoFilter(Platform p) {
		return defaultResolution(p) > 0 ? FILTER_SMOOTH : FILTER_SHARP;
	}

	public static int filterFor(Context c, Platform p) {
		int v = platformValue(c, p, "filter");
		if (v < 0) v = oldGeneral(c, "filter");
		return v >= 0 && v <= FILTER_LCD ? v : autoFilter(p);
	}

	public static int scaleFor(Context c, Platform p) {
		int v = platformValue(c, p, "scale");
		if (v <= 0) v = oldGeneral(c, "scale");
		return v > 0 ? v : 100;
	}

	/**
	 * A console's aspect: the emulator's own option on its page decides (the owner: no setting
	 * twice), so Emuvo no longer has a console-wide one; a game's own choice still applies.
	 */
	public static int aspectFor(Context c, Platform p) {
		return ASPECT_CORE;
	}

	/** The resolution chosen for the console (or the old general one), 0 = auto. */
	public static int chosenResolution(Context c, Platform p) {
		// N64's emulator has its own resolution options ("4:3 resolution"): Emuvo's console row
		// is not shown there (the owner: no setting twice) and an old choice no longer overrides
		if (emulatorHasResolution(p)) return 0;
		int v = platformValue(c, p, "resolution");
		if (v > 0) return v;
		if (p == Platform.PSP) return 0; // PSP never followed the general resolution
		v = oldGeneral(c, "resolution");
		return Math.max(0, v);
	}

	/** Internal resolution multiplier 1..3, or 0 for systems without the setting. */
	public static int resolution(Context c, Platform p, RetroSettings s) {
		if (!hasResolution(p, s)) return 0;
		if (SafeMode.active()) return 1; // FEATURE-37: the console's native resolution
		int max = maxResolution(p);
		if (s.resolution > 0) return Math.min(max, s.resolution);
		// the console's own resolution, else chosen for this phone (PSP like the official PPSSPP app)
		int g = chosenResolution(c, p);
		if (g > 0) return Math.min(max, g);
		return Math.min(max, p == Platform.PSP ? defaultResolution(p) : defaultResolution(c, p));
	}

	/**
	 * The console's emulator shows a resolution option of its own on the console page: N64
	 * (mupen64plus "4:3 resolution"). The engines of Dreamcast, GameCube/Wii and PS2 have none
	 * among their options (Emuvo's row sets it), PSP has PPSSPP's own page.
	 */
	public static boolean emulatorHasResolution(Platform p) {
		return p == Platform.N64;
	}

	/**
	 * Highest render resolution, each emulator's own limit (owner, 2026-11-29: up to what the
	 * emulator itself offers): Dreamcast 9x (Flycast's own screen: x9, 4320 lines), GameCube / Wii
	 * 6x (Dolphin's Android list: 6x Native), PS2 4 steps (ARMSX2 clamps its upscale to 4x; Play!'s
	 * factors 1, 2, 4, 8 on the same four steps), PSP 8x (Emuvo's general screen; PPSSPP's page has
	 * its own list), N64 3x (its emulator's own option decides).
	 */
	public static int maxResolution(Platform p) {
		switch (p) {
			case DREAMCAST: return 9;
			case GAMECUBE: case WII: return 6;
			case PS2: return 4;
			case PSP: return 8;
			default: return 3;
		}
	}

	public static boolean hasResolution(Platform p, RetroSettings s) {
		return defaultResolution(p) > 0;
	}


	// ---- screen format, game volume, game speed (Settings v2, owner's brief 2026-11-29): each
	// console its own; the game screen gives them to libmbgl (GlShim.setPlay) and LibretroDroid

	/** «Оригинальный»: the console's own aspect, black bars around it. */
	public static final int FORMAT_ORIGINAL = 0;
	/** «Растянуть»: stretched to the whole screen. */
	public static final int FORMAT_FULL = 1;
	/** «Заполнить с обрезкой»: its own aspect, enlarged until the screen is full (the edges cut). */
	public static final int FORMAT_FILL = 2;
	/** «Целочисленный»: the frame times the largest whole number that fits (2×, 3×…), bars around. */
	public static final int FORMAT_INTEGER = 3;
	/**
	 * «16:9» (UI-44): the picture in 16:9, in the middle, bars where the screen is shaped otherwise.
	 * Since UI-44 the screen format is one of {@link #FORMAT_ORIGINAL} («Оригинал»),
	 * {@link #FORMAT_16_9} and {@link #FORMAT_FULL} («Весь экран»); FILL, INTEGER and the separate
	 * aspect ratios (RATIOS) are only read from older settings and turned into one of the three
	 * ({@link #screenFormat}).
	 */
	public static final int FORMAT_16_9 = 4;
	/** The screen formats of every console, in the order they are offered (UI-44). */
	public static final int[] SCREEN_FORMATS = {FORMAT_ORIGINAL, FORMAT_16_9, FORMAT_FULL};

	/**
	 * Older settings into UI-44's three formats, without losing what was seen: «Растянуть» and «С
	 * обрезкой» (no cropping now) → «Весь экран», the aspect ratio «Весь экран» (Java) too; the
	 * aspect ratio 16:9 → «16:9»; «Целочисленный» and the other aspect ratios (4:3, 3:2, 8:7, square
	 * pixels) → «Оригинал».
	 */
	public static int screenFormat(int format, int ratio) {
		if (format == FORMAT_16_9) return FORMAT_16_9;
		if (format == FORMAT_FULL || format == FORMAT_FILL || ratio == RATIO_SCREEN) return FORMAT_FULL;
		if (ratio == 2) return FORMAT_16_9;
		return FORMAT_ORIGINAL;
	}

	/** The picture's aspect for a screen format: 16/9, {@link #SCREEN_ASPECT} for the whole screen, 0 its own. */
	public static float formatAspect(int format) {
		switch (format) {
			case FORMAT_16_9: return 16f / 9f;
			case FORMAT_FULL: return SCREEN_ASPECT;
			default: return 0;
		}
	}

	/** A console's screen format (UI-44): «Оригинал» is stored as no value. */
	public static void setFormatFor(Context c, Platform p, int format) {
		SharedPreferences.Editor e = prefs(c).edit();
		if (format == FORMAT_16_9 || format == FORMAT_FULL) e.putInt("format." + p.id, format);
		else e.remove("format." + p.id);
		e.remove("ratio." + p.id); // part of the format now
		e.commit();
	}

	/** A game's own screen format (null: as the console's). The ratio 0 marks the UI-44 value. */
	public static void setFormat(RetroSettings s, @androidx.annotation.Nullable Integer format) {
		s.gfxFormat = format;
		s.gfxRatio = format != null ? 0 : null;
		s.gfxAspect = null; // (the old per-game «16:9»: part of the format now)
	}
	public static final int[] SPEEDS = {50, 100, 150, 200};
	/**
	 * Emuvo's own aspect ratio (consoles whose emulator has no such option): 0 the console's own,
	 * then 4:3, 16:9, 3:2 (width:height).
	 */
	public static final int[][] RATIOS = {{0, 0}, {4, 3}, {16, 9}, {3, 2}, {8, 7}, {1, 0}, {0, 1}};
	/** RATIOS index of «Весь экран» (Java, Windows: the whole screen, the picture stretched). */
	public static final int RATIO_SCREEN = 6;

	/**
	 * The shape of the game's picture on a console with its own engine (N64, PS2, Dreamcast,
	 * GameCube / Wii), for «С заполнением» there (EngineFill): its emulator's aspect option, kept by
	 * the console page (4:3 unless it is set to 16:9).
	 */
	public static float fillAspect(Context c, Platform p) {
		int v = p == null ? AUTO : platformValue(c, p, "fill_aspect");
		return v > 0 ? v / 1000f : 4f / 3f;
	}

	public static void setFillAspect(Context c, Platform p, float aspect) {
		int v = Math.round(aspect * 1000);
		if (platformValue(c, p, "fill_aspect") != v) setPlatformValue(c, p, "fill_aspect", v);
	}

	/** Index into {@link #RATIOS} for the console (UI-44: 16:9 for «16:9», «Весь экран» for it, else 0). */
	public static int ratioFor(Context c, Platform p) {
		int f = formatFor(c, p);
		return f == FORMAT_16_9 ? 2 : f == FORMAT_FULL && (p == Platform.JAVA || p == Platform.WINDOWS) ? RATIO_SCREEN : 0;
	}

	/** {@link #ratioValue} of «Весь экран»: the picture takes the whole screen. */
	public static final float SCREEN_ASPECT = -2f;

	/**
	 * The picture's aspect for the chosen ratio (Java, Windows): > 0, 0 for its own (and square
	 * pixels), {@link #SCREEN_ASPECT} for the whole screen.
	 */
	public static float ratioAspect(Context c, Platform p) {
		// UI-44: the screen format (Java: «Оригинал» its own shape, «16:9», «Весь экран»)
		return formatAspect(formatFor(c, p));
	}
	public static final int[] VOLUMES = {0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};

	/** The console's screen format (UI-44: «Оригинал», «16:9» or «Весь экран»; older values turned into one). */
	public static int formatFor(Context c, Platform p) {
		if (p == null) return FORMAT_ORIGINAL;
		return screenFormat(platformValue(c, p, "format"), platformValue(c, p, "ratio"));
	}

	/** The game's screen format: its own, else the console's (UI-44's three). */
	public static int format(Context c, RetroSettings s) {
		if (s.gfxFormat == null && s.gfxRatio == null) {
			// the old per-game «16:9» (the emulator's widescreen mode)
			if (s.gfxAspect != null && s.gfxAspect == ASPECT_WIDE) return FORMAT_16_9;
			return formatFor(c, s.platform);
		}
		int f = s.gfxFormat != null ? s.gfxFormat : s.platform != null ? platformValue(c, s.platform, "format") : AUTO;
		int r = s.gfxRatio != null ? s.gfxRatio : s.platform != null ? platformValue(c, s.platform, "ratio") : AUTO;
		return screenFormat(f, r);
	}

	/** The game's aspect ratio as a RATIOS index (UI-44: 16:9 for «16:9», else 0, its own). */
	public static int ratio(Context c, RetroSettings s) {
		return format(c, s) == FORMAT_16_9 ? 2 : 0;
	}

	/** RATIOS index → the aspect for libmbgl: > 0, 0 the core's, -1 square pixels. */
	public static float ratioValue(int i) {
		if (i <= 0 || i >= RATIOS.length) return 0;
		if (i == RATIO_SCREEN) return SCREEN_ASPECT;
		return RATIOS[i][1] == 0 ? -1 : (float) RATIOS[i][0] / RATIOS[i][1];
	}

	/** The aspect ratios that mean something for a console (RATIOS indexes, Авто first). */
	public static int[] ratiosFor(Platform p) {
		if (p == null) return new int[]{0, 1, 2, 3};
		switch (p) {
			case GBA: return new int[]{0, 3, 5};
			// package A: NES / Master System / SG-1000 on a TV (4:3, 8:7 pixels), the handhelds 10:9
			case NES: case SMS: case SG1000: return new int[]{0, 1, 4, 5, 2};
			case GB: case GBC: case GG: return new int[]{0, 5};
			// package B: TV consoles 4:3 (and their pixels), the handhelds their own screen
			case PCE: case PCECD: case SGX: case A2600: case A7800: case A5200: case A800: case COLECO: case INTV: case CHANNELF: case ODYSSEY2: case UZEBOX: case PCFX: case SEGA32X: case PICO:
				return new int[]{0, 1, 5, 2};
			case WSWAN: case WSWANC: case NGP: case NGPC: case VB: case POKEMINI: case LYNX: return new int[]{0, 5};
			case SNES: case MEGADRIVE: return new int[]{0, 1, 4, 5, 2};
			// package C+D: TV consoles and computers 4:3 (and their pixels); PICO-8's square screen
			case SEGACD: case SATURN: case NEOGEO: case NEOCD: case JAGUAR: case JAGUARCD: case CD32: case CDTV: case ATARIST: case MAC: case PC98: case C64: case C128: case VIC20: case PLUS4: case AMIGA: case ZX: case CPC: case ARCADE: case SCUMMVM: case MSX: case APPLE2:
				return new int[]{0, 1, 5, 2};
			case VECTREX: return new int[]{0, 5};
			case PICO8: return new int[]{0, 5};
			case NDS: return new int[]{0, 5};
			case PSP: return new int[]{0, 2, 1, 5};
			case JAVA: case WINDOWS: return new int[]{0, 1, 2, 3, RATIO_SCREEN};
			default: return new int[]{0, 1, 2, 5};
		}
	}

	/** The console's game volume, 0..100 (100: as the emulator plays it). */
	public static int volumeFor(Context c, Platform p) {
		int v = p == null ? AUTO : platformValue(c, p, "volume");
		return v < 0 || v > 100 ? 100 : v;
	}

	/**
	 * Settings → «Звук и вибрация» → «Общая громкость игр», 0..100 (owner's brief «Реорганизация настроек»,
	 * 2026-12-11): one more factor over each console's and game's own volume (50 % × 80 % = 40 %). Android's own
	 * volume is not touched. Not stored while at 100 % (as before it existed).
	 */
	public static final String GAME_VOLUME_ALL = "game_volume_all";

	/** The general game volume, 0..100 (100: each console's own volume as it is). */
	public static int gameVolumeAll(Context c) {
		return Math.max(0, Math.min(100, prefs(c).getInt(GAME_VOLUME_ALL, 100)));
	}

	public static void setGameVolumeAll(Context c, int v) {
		SharedPreferences.Editor e = prefs(c).edit();
		if (v >= 100) e.remove(GAME_VOLUME_ALL);
		else e.putInt(GAME_VOLUME_ALL, Math.max(0, v));
		e.commit();
	}

	/** A console's or game's own volume (0..100) with the general game volume over it. */
	public static int withGameVolumeAll(Context c, int own) {
		return Math.round(Math.max(0, Math.min(100, own)) * gameVolumeAll(c) / 100f);
	}

	/**
	 * (owner, 2026-12-12: N64 and PS2 had no «Звук») The volume an engine of its own plays a game at: 0 with «Звук
	 * игры» off (the game's own, else the console's), else the game's own volume or the console's, times «Общая
	 * громкость игр» — as RetroGameActivity does for the libretro games.
	 */
	public static int engineVolume(Context c, Platform p, @androidx.annotation.Nullable RetroSettings s) {
		boolean on = s != null && s.gameSound != null ? s.gameSound : Platform.gameSound(c, p);
		if (!on) return 0;
		int own = s != null && s.volume != null ? Math.max(0, Math.min(100, s.volume)) : volumeFor(c, p);
		return withGameVolumeAll(c, own);
	}

	/** The console's game speed in percent: 50, 100 (normal), 150 or 200. */
	public static int speedFor(Context c, Platform p) {
		int v = p == null ? AUTO : platformValue(c, p, "speed");
		for (int s : SPEEDS) if (s == v) return v;
		return 100;
	}

	/**
	 * Part of the screen the picture may use; smaller scales leave a border. «С заполнением» in
	 * landscape: a viewport far taller than the screen, so LibretroDroid fits the picture to the
	 * screen's width (its own aspect) and the top and bottom go past the screen's edges.
	 */
	public static RectF viewport(int scale, boolean top, int format) {
		if (format == FORMAT_FILL && !top) {
			float f = Math.max(0.3f, Math.min(1f, scale / 100f));
			float m = (1f - f) / 2f;
			return new RectF(m, -4f, 1f - m, 5f);
		}
		return viewport(scale, top);
	}

	/** Part of the screen the picture may use; smaller scales leave a border. */
	public static RectF viewport(int scale, boolean top) {
		float f = Math.max(0.3f, Math.min(1f, scale / 100f));
		float m = (1f - f) / 2f;
		return top ? new RectF(m, 0f, 1f - m, f) : new RectF(m, m, 1f - m, 1f - m);
	}

	// ---- aspect ratio: only cores that have such an option ----

	/** The core's aspect / widescreen option, or null if the core has none (or never ran). */
	public static CoreOptions.Def aspectDef(Context c, String core) {
		CoreOptions o = CoreOptions.load(c, core);
		CoreOptions.Def wide = null;
		for (CoreOptions.Def d : o.defs) {
			String k = d.key.toLowerCase(java.util.Locale.ROOT);
			if (k.contains("aspect") && wideValue(d) != null) return d;
			if (wide == null && k.contains("widescreen") && !k.contains("cheat") && wideValue(d) != null) wide = d;
		}
		return wide;
	}

	/** Value of the option that gives a 16:9 picture. */
	public static String wideValue(CoreOptions.Def d) {
		for (String v : d.values) if (v.contains("16:9")) return v;
		for (String v : d.values) {
			String l = v.toLowerCase(java.util.Locale.ROOT);
			if (l.equals("enabled") || l.equals("on") || l.equals("true")) return v;
		}
		return null;
	}

	/**
	 * PPSSPP 1.20.4's own choice on Android (Core/Config.cpp, DefaultInternalResolution): 2x when
	 * the longest side of the display is at least 1000 pixels, otherwise 1x.
	 */
	public static int pspAutoResolution() {
		android.util.DisplayMetrics m = android.content.res.Resources.getSystem().getDisplayMetrics();
		return Math.max(m.widthPixels, m.heightPixels) >= 1000 ? 2 : 1;
	}

	/**
	 * How strong the phone is for 3D emulation: 0 weak, 1 middle, 2 strong. From the memory
	 * (a phone with much RAM has a fast SoC and GPU in practice), the CPU cores and the 64-bit ABI.
	 * Poco X3 NFC (6 GB, 8 cores): middle.
	 */
	public static int deviceTier(Context c) {
		long ram = 0;
		try {
			android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
			android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
			am.getMemoryInfo(mi);
			ram = mi.totalMem;
		} catch (RuntimeException ignored) {
		}
		int cores = Runtime.getRuntime().availableProcessors();
		long gb = 1024L * 1024 * 1024;
		if (ram >= 7L * gb + gb / 2 && cores >= 8) return 2;
		if (ram >= 3L * gb + gb / 2 && cores >= 6) return 1;
		return 0;
	}

	/**
	 * The resolution a 3D system starts with when neither the game nor the general setting has
	 * one: chosen for this phone (deviceTier), like PPSSPP chooses PSP's. PS2 and GameCube / Wii
	 * are the heaviest, N64 and Dreamcast the lightest.
	 */
	public static int defaultResolution(Context c, Platform p) {
		int tier = deviceTier(c);
		switch (p) {
			case PSP:
				return pspAutoResolution();
			case N64:
			case DREAMCAST:
				return tier == 0 ? 1 : tier == 1 ? 2 : 3;
			case PS2:
			case GAMECUBE:
			case WII:
				return tier == 2 ? 2 : 1;
			default:
				return 0;
		}
	}

	/** Whether the system has a resolution setting at all (3D systems), and a phone-free default. */
	public static int defaultResolution(Platform p) {
		switch (p) {
			case PSP:
				return pspAutoResolution();
			case DREAMCAST:
			case PS2:
			case N64:
				return 2;
			case GAMECUBE:
			case WII:
				return 1; // 2x is too heavy for mid-range phones
			default:
				return 0; // 2D systems: no setting
		}
	}
}
