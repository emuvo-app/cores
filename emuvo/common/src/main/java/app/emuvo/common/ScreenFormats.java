/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.Map;


/**
 * One «Формат экрана» (Оригинал / 16:9 / Весь экран) and «Широкий обзор» on every console (owner's
 * brief UI-44), and what each emulator does with them:
 * <ul>
 * <li>where Emuvo draws the game (libretro cores) and Java: Emuvo's own format
 * (GraphicsSettings: libmbgl's aspect, Canvas.setForcedAspect); the wide view is the core's own
 * option (WideView);</li>
 * <li>PSP: PPSSPP's own display layout (DisplayStretch / DisplayAspectRatio, PspSettings);</li>
 * <li>the engines (ARMSX2, Play!, Dolphin, Mupen64Plus, Flycast): their own aspect / widescreen
 * options, written here — the format is read back from them, so older choices carry over.</li>
 * </ul>
 * The options this setting writes are kept out of the option lists ({@link #owned}): one setting,
 * not two. Here (common, UI-49) so that the game screens' pause menu («Экран») and the settings
 * screens use the same rules.
 */
public final class ScreenFormats {
	public static final int ORIGINAL = GraphicsSettings.FORMAT_ORIGINAL, WIDE = GraphicsSettings.FORMAT_16_9,
			FULL = GraphicsSettings.FORMAT_FULL;

	public enum Kind {EMUVO, PSP, JAVA, ARMSX2, PLAY, DOLPHIN, N64, FLYCAST}

	private ScreenFormats() {
	}

	private static boolean has(@Nullable CoreOptions o, String key) {
		if (o == null) return false;
		for (CoreOptions.Def d : o.defs) if (key.equals(d.key)) return true;
		return false;
	}

	@Nullable
	private static CoreOptions.Def def(@Nullable CoreOptions o, String key) {
		if (o == null) return null;
		for (CoreOptions.Def d : o.defs) if (key.equals(d.key)) return d;
		return null;
	}

	/**
	 * The way a console's format is shown; {@code emuvoDraws}: Emuvo draws the game (the libretro
	 * screen), the format is Emuvo's own there.
	 */
	public static Kind kind(Platform p, @Nullable CoreOptions o, boolean emuvoDraws) {
		if (p == Platform.PSP) return Kind.PSP;
		if (p == Platform.JAVA) return Kind.JAVA;
		if (emuvoDraws) return Kind.EMUVO;
		if (has(o, "armsx2_aspect_ratio")) return Kind.ARMSX2;
		if (has(o, "renderer.presentationmode")) return Kind.PLAY;
		if (has(o, "GFX|Settings|AspectRatio")) return Kind.DOLPHIN;
		if (has(o, "mupen64plus-aspect")) return Kind.N64;
		if (has(o, "rend.WideScreen")) return Kind.FLYCAST;
		return Kind.EMUVO;
	}

	/**
	 * The formats the console's emulator can show. Mupen64Plus and Flycast have no way to fill a
	 * screen wider than 16:9 without cropping: «Весь экран» is not offered there.
	 */
	public static int[] formats(Kind k) {
		switch (k) {
			case N64: case FLYCAST: return new int[]{ORIGINAL, WIDE};
			default: return GraphicsSettings.SCREEN_FORMATS.clone();
		}
	}

	/** The emulator options this setting writes: not shown as options of their own. */
	public static boolean owned(Platform p, String key) {
		switch (key) {
			case "armsx2_aspect_ratio": case "renderer.presentationmode": case "renderer.widescreen":
			case "GFX|Settings|AspectRatio": case "rend.ScreenStretching":
				return true;
			default:
				return WideView.isKey(p, key) || key.equals("mupen64plus-aspect");
		}
	}

	/** {key, on, off} of the console's wide view, or null where its emulator has none. */
	@Nullable
	public static String[] wideOption(Platform p, @Nullable CoreOptions o) {
		if (o == null) return null;
		java.util.List<String> keys = new java.util.ArrayList<>();
		for (CoreOptions.Def d : o.defs) if (!d.hidden && d.values != null && d.values.length > 0) keys.add(d.key);
		String[] w = WideView.option(p, keys);
		if (w == null) return null;
		CoreOptions.Def d = def(o, w[0]);
		if (d == null || !java.util.Arrays.asList(d.values).contains(w[1])) return null; // not the expected values
		return w;
	}

	/** A value in effect: the game's own, else the console's. */
	@Nullable
	private static String value(CoreOptions o, @Nullable Map<String, String> game, String key) {
		if (game != null && game.containsKey(key)) return game.get(key);
		CoreOptions.Def d = def(o, key);
		return d != null ? o.current(d) : null;
	}

	/** Whether the wide view is on (the game's value, else the console's). */
	public static boolean wide(Platform p, @Nullable CoreOptions o, @Nullable Map<String, String> game) {
		String[] w = wideOption(p, o);
		return w != null && w[1].equals(value(o, game, w[0]));
	}

	/** The format in effect: the console's (game == null) or the game's. */
	public static int format(Context c, Kind k, Platform p, @Nullable CoreOptions o, @Nullable RetroSettings game) {
		Map<String, String> g = game != null ? game.coreOptions : null;
		int stored = game != null ? GraphicsSettings.format(c, game) : GraphicsSettings.formatFor(c, p);
		if (o == null) return stored;
		switch (k) {
			case ARMSX2: {
				String v = value(o, g, "armsx2_aspect_ratio");
				if ("Stretch".equals(v)) return FULL;
				if ("16:9".equals(v)) return stored == FULL && wide(p, o, g) ? FULL : WIDE;
				return ORIGINAL;
			}
			case PLAY:
				if ("0".equals(value(o, g, "renderer.presentationmode"))) return FULL;
				return "true".equals(value(o, g, "renderer.widescreen")) ? WIDE : ORIGINAL;
			case DOLPHIN: {
				String v = value(o, g, "GFX|Settings|AspectRatio");
				if ("3".equals(v)) return FULL;
				if ("1".equals(v)) return stored == FULL && wide(p, o, g) ? FULL : WIDE;
				return ORIGINAL;
			}
			case N64: {
				String v = value(o, g, "mupen64plus-aspect");
				return v != null && v.startsWith("16:9") ? WIDE : ORIGINAL;
			}
			case FLYCAST:
				return "true".equals(value(o, g, "rend.WideScreen")) || "130".equals(value(o, g, "rend.ScreenStretching"))
						? WIDE : ORIGINAL;
			default:
				return stored;
		}
	}

	/**
	 * Writes a format and the wide view into the emulator's options ({@code values}: the console's
	 * option values, or a game's own ones) — and Emuvo's own format. The wide view only with
	 * «16:9» / «Весь экран», and «Весь экран» with the wide view stays 16:9 (not stretched further).
	 */
	public static void write(Kind k, Platform p, @Nullable CoreOptions o, Map<String, String> values, boolean console,
							 int format, boolean wideOn) {
		String[] w = wideOption(p, o);
		boolean wide = wideOn && format != ORIGINAL && w != null;
		switch (k) {
			case ARMSX2:
				put(o, values, console, "armsx2_aspect_ratio",
						format == ORIGINAL ? "Auto 4:3/3:2" : format == FULL && !wide ? "Stretch" : "16:9");
				break;
			case PLAY:
				put(o, values, console, "renderer.presentationmode", format == FULL ? "0" : "1");
				put(o, values, console, "renderer.widescreen", format == WIDE ? "true" : "false");
				break;
			case DOLPHIN:
				put(o, values, console, "GFX|Settings|AspectRatio", format == ORIGINAL ? "0" : format == FULL && !wide ? "3" : "1");
				break;
			case N64:
				// (its wide view is a value of the same option: written below)
				put(o, values, console, "mupen64plus-aspect", format == ORIGINAL ? "4:3" : "16:9");
				break;
			case FLYCAST:
				// 16:9 without the wide view: the 4:3 picture stretched 130 % (≈ 16:9, Flycast's nearest step)
				put(o, values, console, "rend.ScreenStretching", format == WIDE && !wide ? "130" : "100");
				break;
			default:
				break;
		}
		writeWide(k, p, o, values, console, format, wideOn);
	}

	/**
	 * Only the wide view (and what goes with it: «Весь экран» with the wide view stays 16:9 on
	 * ARMSX2 and Dolphin; Flycast's 16:9 is its wide view or its stretch, not both).
	 */
	public static void writeWide(Kind k, Platform p, @Nullable CoreOptions o, Map<String, String> values, boolean console,
								 int format, boolean on) {
		String[] w = wideOption(p, o);
		if (w == null) return;
		boolean wide = on && format != ORIGINAL;
		if (k == Kind.N64) {
			// one option: 4:3, 16:9 (stretched) or 16:9 adjusted (the wide view)
			put(o, values, console, w[0], wide ? w[1] : format == ORIGINAL ? "4:3" : "16:9");
			return;
		}
		put(o, values, console, w[0], wide ? w[1] : w[2]);
		if (format == FULL && k == Kind.ARMSX2) put(o, values, console, "armsx2_aspect_ratio", wide ? "16:9" : "Stretch");
		if (format == FULL && k == Kind.DOLPHIN) put(o, values, console, "GFX|Settings|AspectRatio", wide ? "1" : "3");
		if (format == WIDE && k == Kind.FLYCAST) put(o, values, console, "rend.ScreenStretching", wide ? "100" : "130");
	}

	/** A console's value equal to the emulator's default is not kept (it stays «as the emulator»). */
	private static void put(@Nullable CoreOptions o, Map<String, String> values, boolean console, String key, String v) {
		CoreOptions.Def d = def(o, key);
		if (d == null) return;
		if (console && v.equals(d.defaultValue())) values.remove(key);
		else values.put(key, v);
	}

	/** A game back to the console's format and wide view. */
	public static void clearGame(Platform p, RetroSettings s) {
		GraphicsSettings.setFormat(s, null);
		java.util.Iterator<String> it = s.coreOptions.keySet().iterator();
		while (it.hasNext()) if (owned(p, it.next())) it.remove();
	}

	/** The formats' names and explanations (common strings). */
	public static String name(Context c, int f) {
		switch (f) {
			case WIDE: return c.getString(R.string.mb_sf_16_9);
			case FULL: return c.getString(R.string.mb_sf_full);
			default: return c.getString(R.string.mb_sf_original);
		}
	}

	public static String note(Context c, int f) {
		switch (f) {
			case WIDE: return c.getString(R.string.mb_sf_16_9_note);
			case FULL: return c.getString(R.string.mb_sf_full_note);
			default: return c.getString(R.string.mb_sf_original_note);
		}
	}

	/** The engines take the format when the game starts (Emuvo's own format: at once). */
	public static boolean onRestart(Kind k) {
		return k != Kind.EMUVO && k != Kind.JAVA;
	}
}
