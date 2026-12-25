/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import org.json.JSONObject;

import java.io.File;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per-game settings: orientation, graphics filter and the on-screen controller layout. */
public class RetroSettings {
	/** GraphicsSettings.FILTER_SMOOTH of the host (the default filter) */
	public static final int FILTER_SMOOTH = 1;

	public static final int ORIENTATION_AUTO = 0, ORIENTATION_PORTRAIT = 1, ORIENTATION_LANDSCAPE = 2;

	public int orientation = ORIENTATION_LANDSCAPE;
	/**
	 * This game's own orientation (Orientation.AUTO / PORTRAIT / LANDSCAPE), chosen in its pause
	 * menu; null = the general one (UI-36). The old {@link #orientation} is no longer read for the
	 * screen: every file had one, chosen or not.
	 */
	public Integer orientationOwn;
	/** Old per-game filter switch (before graphics settings); read once and moved to gfxFilter. */
	public boolean smooth = false;
	/** Per-game picture settings; null = as in Settings → Graphics (see GraphicsSettings). */
	public Integer gfxFilter, gfxScale, gfxAspect;
	/**
	 * The game's own screen format (GraphicsSettings.FORMAT_*) and aspect ratio (an index into
	 * GraphicsSettings.RATIOS); null = as the console's. gfxAspect (old: 1 = wide) now means the
	 * emulator's widescreen mode (owner's brief 2026-11-29).
	 */
	public Integer gfxFormat, gfxRatio;
	/** This game's own emulator options (key -> value); others come from the core's general settings. */
	public java.util.Map<String, String> coreOptions = new LinkedHashMap<>();
	public float padScale = 1f;
	public int padAlpha = 150;
	public boolean padVisible = true;
	/** Wii controller profile: sideways, nunchuk or classic */
	public String wiiController = WII_SIDEWAYS;
	/** Internal render resolution for 3D systems: 0 = as in the general settings, 1..3 = 1x..3x */
	public int resolution = 0;
	/** The camera (right stick, on screen and on a gamepad) turned the other way, this game only */
	public boolean camInvertX, camInvertY;
	/**
	 * This game's own values of the console's / app's settings (UI-48); null = as there (each one
	 * on its own: one changed keeps the others following). The game screen's corner line (Settings →
	 * General → «Информация в игре»), the game sound and volume (the console's Sound tab), the
	 * left stick as the d-pad and the two vibrations (the console's Controls tab).
	 */
	public Boolean perfFps, perfBattery, perfTemp, gameSound, stickDpad, vibPhone, vibPad;
	/** this game's own volume (0-100 %); null = the console's */
	public Integer volume;
	/** Players on this screen: 0 = as many as the system allows (PlayerSlots.platformMax) */
	public int players = 0;
	public static final String WII_SIDEWAYS = "sideways", WII_NUNCHUK = "nunchuk", WII_CLASSIC = "classic";

	public float[] offsetX = new float[GamepadView.GROUPS];
	public float[] offsetY = new float[GamepadView.GROUPS];
	/**
	 * On-screen buttons taken out of their group ("Detach" while moving buttons): button id ->
	 * {centre x / width, centre y / height, size factor}. They move and are sized on their own.
	 */
	public java.util.Map<String, float[]> detached = new java.util.LinkedHashMap<>();
	/**
	 * The buttons' layout (places, detached buttons, size, opacity) belongs to this game; false: the
	 * layout chosen "for all games" of the system (settings/pad_&lt;system&gt;.json) is used.
	 */
	public Boolean ownLayout;
	/**
	 * The left on-screen control of a system with an analog stick: null = the system's own choice
	 * (stick), "dpad" = a d-pad only, "stick" = a stick only (docs/review-fixes.md 3.7).
	 */
	public String leftControl;
	/**
	 * Button editor (docs/review-fixes.md, pad editor): each element's own opacity and size.
	 * Element id (GamepadView: a button's id, "left", "mini", "rs") -> {opacity 0..1, size factor}.
	 */
	public java.util.Map<String, float[]> style = new java.util.LinkedHashMap<>();
	/** The small d-pad next to a stick: null = d-pad, "stick" = a small stick sending the d-pad. */
	public String miniMode;
	/**
	 * The right side: null = the system's own (right stick / N64 C buttons), "stick" = a stick,
	 * "cam" = a camera area (a finger sliding on the free right part of the screen).
	 */
	public String rightMode;
	/**
	 * Camera sensitivity of the on-screen right stick and the camera area (button editor), part of
	 * the scheme: 1 = as before, 0.25..3. The movement stick has none.
	 */
	public float camSens = 1f;
	/**
	 * Button layout schemes (Controls → On-screen buttons): five per system, kept in the system's
	 * file (pad_&lt;system&gt;.json: "schemes" [{name, layout}], "allScheme" = the one every game
	 * uses). gameScheme: this game's own choice (null = the all-games scheme). scheme: the one in
	 * use now (its layout is in the fields above).
	 */
	public Integer gameScheme;
	public int scheme;
	public int allScheme;
	public org.json.JSONArray schemes;
	/**
	 * UI-51: two sets of five schemes, one for the landscape game screen (the schemes of before:
	 * "schemes" / "allScheme" / "gameScheme") and one for the portrait one ("schemesPortrait" /
	 * "allSchemePortrait" / "gameSchemePortrait"). The fields above are the set in use
	 * ({@link #portrait}); the other set's game choice waits in {@link #gameSchemeOther}.
	 */
	public transient boolean portrait;
	private Integer gameSchemeOther;
	/** read in Safe Mode (FEATURE-37): defaults in effect, never saved */
	public transient boolean safe;
	/** where these settings came from (load): the editor's changes also go to the scheme */
	public transient File file;
	public transient Platform platform;
	private transient boolean allDirty, namesDirty;
	/** the files' times at load / last save (GamepadView reloads when another screen changed them) */
	public transient long stamp;
	/** two extra pad buttons that press two face buttons at once (fighting games; 3.8) */
	public boolean comboButtons;
	/** FEATURE-02 Rewind of this game: off by default; seconds kept and the memory it may use (MB) */
	public boolean rewind;
	public int rewindSeconds = 10, rewindMb = 64;
	/** fast-forward speed (1.5, 2, 3, 4) and the » button on the pad (docs/review-fixes.md 4.1) */
	public float ffSpeed = 2f;
	public boolean ffButton;


	/** The settings with the scheme set of a portrait or a landscape screen (UI-51). */
	public static RetroSettings load(File file, Platform platform, boolean portrait) {
		RetroSettings s = load(file, platform);
		s.useOrientation(portrait);
		return s;
	}

	/** The settings with the landscape scheme set (as before UI-51). */
	public static RetroSettings load(File file, Platform platform) {
		RetroSettings s = null;
		if (file.exists()) {
			s = read(file);
		}
		if (s == null) {
			s = new RetroSettings();
			s.orientation = platform.landscape ? ORIENTATION_LANDSCAPE : ORIENTATION_PORTRAIT;
		}
		if (s.smooth) {
			if (s.gfxFilter == null) s.gfxFilter = FILTER_SMOOTH;
			s.smooth = false;
		}
		if (s.coreOptions == null) s.coreOptions = new java.util.LinkedHashMap<>();
		if (SafeMode.active()) {
			// FEATURE-37: this game's own picture settings and emulator options are not used, and
			// nothing is written back (save): the file stays as the user left it
			s.gfxFilter = s.gfxScale = s.gfxAspect = s.gfxFormat = s.gfxRatio = null;
			s.coreOptions = new java.util.LinkedHashMap<>();
			s.resolution = 0;
			s.safe = true;
		}
		if (s.wiiController == null) s.wiiController = WII_SIDEWAYS;
		// no "Show on-screen buttons" / combo buttons any more: the buttons hide themselves when not
		// touched (GamepadView), an older "off" or combos "on" would stay with no way to change them
		s.padVisible = true;
		s.comboButtons = false;
		s.offsetX = groups(s.offsetX);
		s.offsetY = groups(s.offsetY);
		if (s.style == null) s.style = new java.util.LinkedHashMap<>();
		if (s.detached == null) s.detached = new java.util.LinkedHashMap<>();
		// before this setting: a layout changed by hand stays the game's own
		if (s.ownLayout == null) s.ownLayout = s.hasCustomLayout();
		s.file = file;
		s.platform = platform;
		File dir = file.getParentFile();
		if (dir == null) return s;
		File all = platformLayoutFile(dir, platform);
		JSONObject sys = all.isFile() ? Json.readOrNull(all) : null;
		if (sys == null || !sys.has("schemes")) {
			// first time with schemes: the system's layout ("all games") becomes scheme 1
			s.schemes = new org.json.JSONArray();
			s.allScheme = 0;
			try {
				JSONObject first = new JSONObject();
				if (sys != null) {
					RetroSettings p = fromJson(sys);
					p.offsetX = groups(p.offsetX);
					p.offsetY = groups(p.offsetY);
					first.put("layout", p.layoutJson());
				}
				s.schemes.put(first);
			} catch (org.json.JSONException ignored) {
			}
			s.allDirty = s.namesDirty = true;
		} else {
			s.schemes = sys.optJSONArray("schemes");
			s.allScheme = Math.max(0, Math.min(SCHEMES - 1, sys.optInt("allScheme", 0)));
		}
		// a game whose buttons were moved for it alone (before schemes): its layout becomes a scheme
		if (s.ownLayout && s.gameScheme == null) {
			int free = -1;
			for (int i = 1; i < SCHEMES && free < 0; i++) if (s.schemeEntry(i).optJSONObject("layout") == null) free = i;
			if (free > 0) {
				try {
					s.schemeEntry(free).put("layout", s.layoutJson());
				} catch (org.json.JSONException ignored) {
				}
				s.gameScheme = free;
				s.namesDirty = true;
			}
		}
		s.ownLayout = false;
		s.scheme = s.gameScheme != null ? s.gameScheme : s.allScheme;
		s.applyLayoutJson(s.schemeEntry(s.scheme).optJSONObject("layout"));
		if (s.allDirty || s.namesDirty) s.writeSystem();
		s.stamp = Math.max(file.lastModified(), all.lastModified());
		return s;
	}

	/** Offsets of an older layout (fewer groups) keep their values; new groups start at 0. */
	static float[] groups(float[] a) {
		float[] out = new float[GamepadView.GROUPS];
		if (a != null) System.arraycopy(a, 0, out, 0, Math.min(a.length, out.length));
		return out;
	}

	public void save(File file) {
		if (safe) return; // Safe Mode: the user's settings stay untouched
		try {
			Json.write(file, toJson());
		} catch (Exception ignored) {
		}
		// the layout in use belongs to its scheme (shared by the games that use it)
		if (platform != null && file.equals(this.file)) writeSystem();
		if (this.file != null && platform != null && this.file.getParentFile() != null) {
			stamp = Math.max(this.file.lastModified(), platformLayoutFile(this.file.getParentFile(), platform).lastModified());
		}
	}

	/**
	 * The system's file: this scheme's layout, and the names / all-games choice when they were
	 * changed here. Read fresh first: the Controls screen may have changed other schemes meanwhile.
	 */
	private void writeSystem() {
		if (file == null || platform == null || file.getParentFile() == null) return;
		File all = platformLayoutFile(file.getParentFile(), platform);
		try {
			JSONObject sys = all.isFile() ? Json.readOrNull(all) : null;
			if (sys == null) sys = new JSONObject();
			org.json.JSONArray arr = sys.optJSONArray(keySchemes());
			if (arr == null) arr = new org.json.JSONArray();
			while (arr.length() < SCHEMES) arr.put(new JSONObject());
			JSONObject e = arr.getJSONObject(scheme);
			e.put("layout", layoutJson());
			if (namesDirty) {
				for (int i = 0; i < SCHEMES; i++) {
					JSONObject mine = schemeEntry(i), theirs = arr.getJSONObject(i);
					String n = mine.optString("name", "");
					if (n.isEmpty()) theirs.remove("name");
					else theirs.put("name", n);
					if (i != scheme && theirs.optJSONObject("layout") == null && mine.optJSONObject("layout") != null) {
						theirs.put("layout", mine.getJSONObject("layout"));
					}
				}
			}
			if (allDirty || !sys.has(keyAll())) sys.put(keyAll(), allScheme);
			sys.put(keySchemes(), arr);
			Json.write(all, sys);
			schemes = arr;
			allDirty = namesDirty = false;
		} catch (Exception ignored) {
		}
	}

	/*
	 * The file is the JSON object Gson used to write (field names, nulls left out), read and written
	 * with Android's own org.json so the game processes need no library for it.
	 */
	private static RetroSettings read(File file) {
		try {
			JSONObject o = Json.read(file);
			return o != null ? fromJson(o) : null;
		} catch (Exception e) {
			return null;
		}
	}

	static RetroSettings fromJson(JSONObject o) {
		RetroSettings s = new RetroSettings();
		s.orientation = o.optInt("orientation", s.orientation);
		s.orientationOwn = Json.optInteger(o, "orientationOwn");
		s.smooth = o.optBoolean("smooth", s.smooth);
		s.gfxFilter = Json.optInteger(o, "gfxFilter");
		s.gfxScale = Json.optInteger(o, "gfxScale");
		s.gfxAspect = Json.optInteger(o, "gfxAspect");
		s.gfxFormat = Json.optInteger(o, "gfxFormat");
		s.gfxRatio = Json.optInteger(o, "gfxRatio");
		JSONObject co = o.optJSONObject("coreOptions");
		if (co != null) {
			for (Iterator<String> it = co.keys(); it.hasNext(); ) {
				String k = it.next();
				if (!co.isNull(k)) s.coreOptions.put(k, co.optString(k));
			}
		}
		s.padScale = padScaleOf(o.optDouble("padScale", s.padScale));
		s.padAlpha = padAlphaOf(o.optInt("padAlpha", s.padAlpha));
		s.padVisible = o.optBoolean("padVisible", s.padVisible);
		s.wiiController = o.isNull("wiiController") ? null : o.optString("wiiController", s.wiiController);
		s.resolution = o.optInt("resolution", s.resolution);
		s.camInvertX = o.optBoolean("camInvertX", false);
		s.camInvertY = o.optBoolean("camInvertY", false);
		s.players = o.optInt("players", s.players);
		s.perfFps = optBool(o, "perfFps");
		s.perfBattery = optBool(o, "perfBattery");
		s.perfTemp = optBool(o, "perfTemp");
		s.gameSound = optBool(o, "gameSound");
		s.stickDpad = optBool(o, "stickDpad");
		s.vibPhone = optBool(o, "vibPhone");
		s.vibPad = optBool(o, "vibPad");
		s.volume = Json.optInteger(o, "volume");
		s.offsetX = Json.optFloats(o, "offsetX");
		s.offsetY = Json.optFloats(o, "offsetY");
		JSONObject d = o.optJSONObject("detached");
		s.detached = new LinkedHashMap<>();
		if (d != null) {
			for (Iterator<String> it = d.keys(); it.hasNext(); ) {
				String k = it.next();
				float[] v = Json.optFloats(d, k);
				if (v != null) s.detached.put(k, v);
			}
		}
		s.ownLayout = o.isNull("ownLayout") ? null : o.optBoolean("ownLayout");
		s.leftControl = o.isNull("leftControl") ? null : o.optString("leftControl", null);
		s.readEditorFields(o);
		s.gameScheme = schemeIndex(o, "gameScheme");
		s.gameSchemeOther = schemeIndex(o, "gameSchemePortrait");
		s.comboButtons = o.optBoolean("comboButtons", false);
		s.rewind = o.optBoolean("rewind", false);
		s.rewindSeconds = o.optInt("rewindSeconds", 10);
		s.rewindMb = o.optInt("rewindMb", 64);
		// night 4 §8.2: only the speeds the menu offers; a value no version wrote (0, ×50, text) is ×2
		float ff = (float) o.optDouble("ffSpeed", s.ffSpeed);
		s.ffSpeed = ff == 1.5f || ff == 2f || ff == 3f || ff == 4f ? ff : 2f;
		s.ffButton = o.optBoolean("ffButton", s.ffButton);
		return s;
	}

	JSONObject toJson() throws org.json.JSONException {
		JSONObject o = new JSONObject();
		o.put("orientation", orientation);
		if (orientationOwn != null) o.put("orientationOwn", (int) orientationOwn);
		o.put("smooth", smooth);
		if (gfxFilter != null) o.put("gfxFilter", (int) gfxFilter);
		if (gfxScale != null) o.put("gfxScale", (int) gfxScale);
		if (gfxAspect != null) o.put("gfxAspect", (int) gfxAspect);
		if (gfxFormat != null) o.put("gfxFormat", (int) gfxFormat);
		if (gfxRatio != null) o.put("gfxRatio", (int) gfxRatio);
		if (perfFps != null) o.put("perfFps", (boolean) perfFps);
		if (perfBattery != null) o.put("perfBattery", (boolean) perfBattery);
		if (perfTemp != null) o.put("perfTemp", (boolean) perfTemp);
		if (gameSound != null) o.put("gameSound", (boolean) gameSound);
		if (stickDpad != null) o.put("stickDpad", (boolean) stickDpad);
		if (vibPhone != null) o.put("vibPhone", (boolean) vibPhone);
		if (vibPad != null) o.put("vibPad", (boolean) vibPad);
		if (volume != null) o.put("volume", (int) volume);
		if (coreOptions != null) {
			JSONObject co = new JSONObject();
			for (Map.Entry<String, String> e : coreOptions.entrySet()) if (e.getValue() != null) co.put(e.getKey(), e.getValue());
			o.put("coreOptions", co);
		}
		o.put("padScale", Json.num(padScale));
		o.put("padAlpha", padAlpha);
		o.put("padVisible", padVisible);
		if (wiiController != null) o.put("wiiController", wiiController);
		o.put("resolution", resolution);
		if (camInvertX) o.put("camInvertX", true);
		if (camInvertY) o.put("camInvertY", true);
		o.put("players", players);
		if (offsetX != null) o.put("offsetX", Json.floats(offsetX));
		if (offsetY != null) o.put("offsetY", Json.floats(offsetY));
		if (detached != null) {
			JSONObject d = new JSONObject();
			for (Map.Entry<String, float[]> e : detached.entrySet()) if (e.getValue() != null) d.put(e.getKey(), Json.floats(e.getValue()));
			o.put("detached", d);
		}
		if (ownLayout != null) o.put("ownLayout", (boolean) ownLayout);
		if (leftControl != null) o.put("leftControl", leftControl);
		writeEditorFields(o);
		// each set's game choice under its own key (UI-51)
		Integer land = portrait ? gameSchemeOther : gameScheme, port = portrait ? gameScheme : gameSchemeOther;
		if (land != null) o.put("gameScheme", (int) land);
		if (port != null) o.put("gameSchemePortrait", (int) port);
		if (comboButtons) o.put("comboButtons", true);
		if (rewind) o.put("rewind", true);
		if (rewindSeconds != 10) o.put("rewindSeconds", rewindSeconds);
		if (rewindMb != 64) o.put("rewindMb", rewindMb);
		o.put("ffSpeed", Json.num(ffSpeed));
		o.put("ffButton", ffButton);
		return o;
	}

	/** "Reset game settings": the game's picture follows the general settings again. */
	public void resetGraphics() {
		gfxFilter = null;
		gfxScale = null;
		gfxAspect = null;
		gfxFormat = null;
		gfxRatio = null;
		resolution = 0;
	}

	/** This game's own values of the console's / app's settings back to «as there» (UI-48). */
	public void resetOverrides() {
		perfFps = perfBattery = perfTemp = gameSound = stickDpad = vibPhone = vibPad = null;
		volume = null;
	}

	/**
	 * NIGHT 05 §6.2 (MASTER-03): the on-screen pad's size from a file. The menus write 0.6…1.5; a value no
	 * version wrote — zero or negative (the pad shrank to nothing: no buttons to play with), not a number,
	 * or far too large (over 3: the pad off the screen) — is the default 1. Every value the menus offer stays.
	 */
	static float padScaleOf(double v) {
		return v > 0 && v <= 3 ? (float) v : 1f;
	}

	/**
	 * NIGHT 05 §6.2: the pad's opacity from a file. The menus write 1…255 (an alpha); below 0 (invisible) or
	 * over 255 is the default 150.
	 */
	static int padAlphaOf(int v) {
		return v >= 0 && v <= 255 ? v : 150;
	}

	/** A game's own scheme 0..SCHEMES-1, or null (the all-games scheme) when missing or out of range. */
	private static Integer schemeIndex(JSONObject o, String k) {
		if (!o.has(k) || o.isNull(k)) return null;
		int i = o.optInt(k, -1);
		return i >= 0 && i < SCHEMES ? i : null;
	}

	private static Boolean optBool(JSONObject o, String k) {
		return o.has(k) && !o.isNull(k) ? o.optBoolean(k) : null;
	}

	public boolean hasOwnGraphics() {
		return gfxFilter != null || gfxScale != null || gfxAspect != null || gfxFormat != null || gfxRatio != null || resolution > 0;
	}

	/** Layout used by every game of a system that has no layout of its own. */
	public static File platformLayoutFile(File settingsDir, Platform platform) {
		return new File(settingsDir, "pad_" + platform.id + ".json");
	}

	private boolean hasCustomLayout() {
		for (int i = 0; i < offsetX.length; i++) if (offsetX[i] != 0 || offsetY[i] != 0) return true;
		return !detached.isEmpty() || padScale != 1f || padAlpha != 150 || (style != null && !style.isEmpty())
				|| miniMode != null || rightMode != null || camSens != 1f;
	}

	private void copyLayoutFrom(RetroSettings p) {
		offsetX = groups(p.offsetX);
		offsetY = groups(p.offsetY);
		style = new java.util.LinkedHashMap<>();
		if (p.style != null) for (java.util.Map.Entry<String, float[]> e : p.style.entrySet()) style.put(e.getKey(), e.getValue().clone());
		leftControl = p.leftControl;
		miniMode = p.miniMode;
		rightMode = p.rightMode;
		camSens = p.camSens;

		detached = new java.util.LinkedHashMap<>();
		if (p.detached != null) for (java.util.Map.Entry<String, float[]> e : p.detached.entrySet()) detached.put(e.getKey(), e.getValue().clone());
		padScale = p.padScale;
		padAlpha = p.padAlpha;
	}

	/** "Only this game": the layout is kept in the game's settings. */
	public void saveLayoutForGame(File gameFile) {
		ownLayout = true;
		save(gameFile);
	}

	/** "All games of the system": the layout goes to the system's file; this game follows it. */
	public void saveLayoutForAll(File gameFile, Platform platform) {
		RetroSettings p = new RetroSettings();
		p.copyLayoutFrom(this);
		p.save(platformLayoutFile(gameFile.getParentFile(), platform));
		ownLayout = false;
		save(gameFile);
	}

	public void resetLayout() {
		offsetX = new float[GamepadView.GROUPS];
		offsetY = new float[GamepadView.GROUPS];
		detached = new java.util.LinkedHashMap<>();
		padScale = 1f;
		padAlpha = 150;
		style = new java.util.LinkedHashMap<>();
		leftControl = null;
		miniMode = null;
		rightMode = null;
		camSens = 1f;
	}

	private void readEditorFields(JSONObject o) {
		style = new LinkedHashMap<>();
		JSONObject st = o.optJSONObject("style");
		if (st != null) {
			for (Iterator<String> it = st.keys(); it.hasNext(); ) {
				String k = it.next();
				float[] v = Json.optFloats(st, k);
				if (v != null && v.length >= 2) style.put(k, v);
			}
		}
		miniMode = o.isNull("miniMode") ? null : o.optString("miniMode", null);
		rightMode = o.isNull("rightMode") ? null : o.optString("rightMode", null);
		camSens = Math.max(0.25f, Math.min(3f, (float) o.optDouble("camSens", 1)));
	}

	private void writeEditorFields(JSONObject o) throws org.json.JSONException {
		if (style != null && !style.isEmpty()) {
			JSONObject st = new JSONObject();
			for (Map.Entry<String, float[]> e : style.entrySet()) if (e.getValue() != null) st.put(e.getKey(), Json.floats(e.getValue()));
			o.put("style", st);
		}
		if (miniMode != null) o.put("miniMode", miniMode);
		if (rightMode != null) o.put("rightMode", rightMode);
		if (camSens != 1f) o.put("camSens", Json.num(camSens));
	}

	/** The layout part of the settings (what a scheme holds). */
	private JSONObject layoutJson() throws org.json.JSONException {
		JSONObject o = new JSONObject();
		o.put("offsetX", Json.floats(offsetX));
		o.put("offsetY", Json.floats(offsetY));
		JSONObject d = new JSONObject();
		for (Map.Entry<String, float[]> e : detached.entrySet()) if (e.getValue() != null) d.put(e.getKey(), Json.floats(e.getValue()));
		o.put("detached", d);
		o.put("padScale", Json.num(padScale));
		o.put("padAlpha", padAlpha);
		if (leftControl != null) o.put("leftControl", leftControl);
		writeEditorFields(o);
		return o;
	}

	private void applyLayoutJson(JSONObject o) {
		resetLayout();
		if (o == null) return;
		offsetX = groups(Json.optFloats(o, "offsetX"));
		offsetY = groups(Json.optFloats(o, "offsetY"));
		JSONObject d = o.optJSONObject("detached");
		if (d != null) {
			for (Iterator<String> it = d.keys(); it.hasNext(); ) {
				String k = it.next();
				float[] v = Json.optFloats(d, k);
				if (v != null) detached.put(k, v);
			}
		}
		padScale = padScaleOf(o.optDouble("padScale", padScale));
		padAlpha = padAlphaOf(o.optInt("padAlpha", padAlpha));
		leftControl = o.isNull("leftControl") ? null : o.optString("leftControl", null);
		readEditorFields(o);
	}

	public static final int SCHEMES = 5;

	private JSONObject schemeEntry(int i) {
		if (schemes == null) schemes = new org.json.JSONArray();
		try {
			while (schemes.length() <= i) schemes.put(new JSONObject());
			return schemes.getJSONObject(i);
		} catch (org.json.JSONException e) {
			return new JSONObject();
		}
	}

	/** The scheme's own name, or null for the default ("Scheme N"). */
	public String schemeName(int i) {
		String n = schemeEntry(i).optString("name", "");
		return n.isEmpty() ? null : n;
	}

	public void setSchemeName(int i, String name) {
		try {
			JSONObject e = schemeEntry(i);
			if (name == null || name.trim().isEmpty()) e.remove("name");
			else e.put("name", name.trim());
			namesDirty = true;
		} catch (org.json.JSONException ignored) {
		}
	}

	/** The scheme has a layout of its own (an empty one is made by "Edit"). */
	public boolean schemeUsed(int i) {
		return schemeEntry(i).optJSONObject("layout") != null || schemeEntry(i).has("name");
	}

	/** Controls → "Create": an empty slot becomes a scheme with the default layout. */
	public void createScheme(int i) {
		if (i < 0 || i >= SCHEMES || schemeUsed(i)) return;
		try {
			schemeEntry(i).put("layout", new JSONObject());
			namesDirty = true; // writeSystem copies the new layout into the system's file
		} catch (org.json.JSONException ignored) {
		}
	}

	/** The layout and scheme choice of settings read again (another screen changed them). */
	public void takeLayoutFrom(RetroSettings f) {
		// the set of this screen's orientation (UI-51)
		if (f.portrait != portrait) f.useOrientation(portrait);
		gameSchemeOther = f.gameSchemeOther;
		offsetX = f.offsetX;
		offsetY = f.offsetY;
		detached = f.detached;
		padScale = f.padScale;
		padAlpha = f.padAlpha;
		style = f.style;
		leftControl = f.leftControl;
		miniMode = f.miniMode;
		rightMode = f.rightMode;
		camSens = f.camSens;
		comboButtons = f.comboButtons;
		padVisible = f.padVisible;
		gameScheme = f.gameScheme;
		scheme = f.scheme;
		allScheme = f.allScheme;
		schemes = f.schemes;
		stamp = f.stamp;
	}

	/** Every game of the system uses scheme i (unless a game has its own). */
	public void setAllScheme(int i) {
		allScheme = i;
		allDirty = true;
	}

	/** Keeps the current layout in its scheme and takes the other one's (empty: the default layout). */
	public void switchScheme(int to) {
		if (to < 0 || to >= SCHEMES || to == scheme) return;
		try {
			// the current layout stays in its scheme; the other one's layout is read fresh
			schemeEntry(scheme).put("layout", layoutJson());
			if (file != null) writeSystem();
			if (file != null && platform != null && file.getParentFile() != null) {
				JSONObject sys = Json.readOrNull(platformLayoutFile(file.getParentFile(), platform));
				if (sys != null && sys.optJSONArray(keySchemes()) != null) schemes = sys.optJSONArray(keySchemes());
			}
			applyLayoutJson(schemeEntry(to).optJSONObject("layout"));
			scheme = to;
			gameScheme = to == allScheme ? null : to;
		} catch (org.json.JSONException ignored) {
		}
	}

	// ---- UI-51: the landscape and the portrait scheme sets

	private String keySchemes() {
		return portrait ? "schemesPortrait" : "schemes";
	}

	private String keyAll() {
		return portrait ? "allSchemePortrait" : "allScheme";
	}

	/**
	 * The scheme set of a portrait / landscape game screen: the layout now stays in its scheme, the
	 * other set's choice (this game's, else the all-games one) is taken. A portrait set used for
	 * the first time: scheme 1 is the console's standard portrait layout (the buttons' own places
	 * for a tall screen, GamepadView), the other four empty. A chosen scheme that is gone: the
	 * standard layout of that orientation.
	 */
	public void useOrientation(boolean toPortrait) {
		if (toPortrait == portrait) return;
		try {
			if (file != null && platform != null) {
				schemeEntry(scheme).put("layout", layoutJson());
				writeSystem();
			}
		} catch (org.json.JSONException ignored) {
		}
		Integer g = gameScheme;
		gameScheme = gameSchemeOther;
		gameSchemeOther = g;
		portrait = toPortrait;
		JSONObject sys = null;
		if (file != null && platform != null && file.getParentFile() != null) {
			File all = platformLayoutFile(file.getParentFile(), platform);
			sys = all.isFile() ? Json.readOrNull(all) : null;
		}
		org.json.JSONArray arr = sys != null ? sys.optJSONArray(keySchemes()) : null;
		if (arr == null) {
			schemes = new org.json.JSONArray();
			try {
				schemes.put(new JSONObject().put("layout", new JSONObject()));
			} catch (org.json.JSONException ignored) {
			}
			allScheme = 0;
			allDirty = namesDirty = true;
		} else {
			schemes = arr;
			allScheme = Math.max(0, Math.min(SCHEMES - 1, sys.optInt(keyAll(), 0)));
		}
		if (gameScheme != null && (gameScheme < 0 || gameScheme >= SCHEMES)) gameScheme = null;
		scheme = gameScheme != null ? gameScheme : allScheme;
		applyLayoutJson(schemeEntry(scheme).optJSONObject("layout"));
		if ((allDirty || namesDirty) && file != null && platform != null) writeSystem();
	}
}
