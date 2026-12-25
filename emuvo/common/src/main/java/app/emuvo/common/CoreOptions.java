/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;


/**
 * Settings of one emulator core (Dolphin, Flycast, ...), shared by all its games; a game may
 * override single options (RetroSettings.coreOptions).
 * <p>
 * The option list is the core's own, complete: it is read from the core library without a game
 * ({@link CoreProbeService}), with the core's categories, explanations, value names and defaults,
 * in Russian when the core has a translation. If that is not possible, the list the running core
 * reported through LibretroDroid ("Title; value1|value2|...") is used.
 */
public final class CoreOptions {
	/** The host's one-time work before options are read (Emuvo: the PSP profile reset). */
	public interface Hooks {
		void beforeLoad(Context c, String core);
	}

	public static volatile Hooks hooks;
	private static volatile long appVersion = -1;

	private static void appVersion(Context c) {
		if (appVersion >= 0) return;
		try {
			android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
			appVersion = android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
		} catch (Exception e) {
			appVersion = 0;
		}
	}

	private static final String TAG = "CoreOptions";
	/** libretro language codes */
	public static final int LANG_ENGLISH = 0, LANG_RUSSIAN = 9;

	public static final class Def {
		public String key;
		public String title;
		/** explanation of the option, may be null */
		public String info;
		/** key of its category, may be null */
		public String category;
		public String[] values;
		/** names shown for the values (same order); entries may be null */
		public String[] labels;
		/** the core's default value; null = the first value */
		public String def;
		public boolean hidden;

		public String defaultValue() {
			return def != null ? def : values[0];
		}

		public String label(String value) {
			if (labels != null) {
				for (int i = 0; i < values.length && i < labels.length; i++) {
					if (values[i].equals(value) && labels[i] != null && !labels[i].isEmpty()) return labels[i];
				}
			}
			return value;
		}

		public String[] valueLabels() {
			String[] l = new String[values.length];
			for (int i = 0; i < l.length; i++) l[i] = label(values[i]);
			return l;
		}

		/** The core's text says the game has to be started again for the change. */
		public boolean needsRestart() {
			String t = ((title != null ? title : "") + " " + (info != null ? info : "")).toLowerCase(Locale.ROOT);
			return t.contains("restart") || t.contains("перезапуск") || t.contains("перезагруз");
		}
	}

	public static final class Category {
		public String key;
		/** "title" in the file ("desc" in the probe's JSON and in older files) */
		public String title;
		public String info;
	}

	/** Values the user chose for all games of this core (key -> value). */
	public Map<String, String> values = new LinkedHashMap<>();
	/** The core's options. */
	public List<Def> defs = new ArrayList<>();
	public List<Category> categories = new ArrayList<>();
	/** core library (size/date) and language the list was read for; null if not read from the library */
	public String probedStamp;
	public int probedLanguage = -1;
	/** core library the probe could not read (the core lists its options only with a game) */
	public String probeFailedStamp;

	public interface OnChange {
		void onChange(String key, String value);
	}

	public static File dir(Context c) {
		File d = new File(GamePaths.root(c), "coreopts");
		//noinspection ResultOfMethodCallIgnored
		d.mkdirs();
		return d;
	}

	/**
	 * Emuvo's PSP profile = the defaults of the official PPSSPP 1.20.4 Android app
	 * (hrydgard/ppsspp v1.20.4, Core/Config.cpp), mapped to the core's options. Values the
	 * official app picks per device are picked the same way: the render resolution (see
	 * RetroGameActivity.pspAutoResolution). Differences that cannot be avoided in the core:
	 * graphics backend (Vulkan on Android 8.1+ in the app; the core here draws with OpenGL ES),
	 * in-flight frames (3 in the app, at most 2 in the core).
	 */
	public static final java.util.Map<String, String> PPSSPP_DEFAULTS = new LinkedHashMap<>();

	static {
		java.util.Map<String, String> m = PPSSPP_DEFAULTS;
		// Graphics
		m.put("ppsspp_backend", "opengl");
		m.put("ppsspp_software_rendering", "disabled");       // SoftwareRenderer false
		m.put("ppsspp_frameskip", "disabled");                // FrameSkip 0
		m.put("ppsspp_auto_frameskip", "disabled");           // AutoFrameSkip false
		m.put("ppsspp_frame_duplication", "enabled");         // see PPSSPP_FORCED
		m.put("ppsspp_inflight_frames", "Up to 2");           // InflightFrames 3 (core maximum 2)
		m.put("ppsspp_skip_buffer_effects", "disabled");      // SkipBufferEffects false
		m.put("ppsspp_disable_range_culling", "disabled");    // DisableRangeCulling false
		m.put("ppsspp_skip_gpu_readbacks", "disabled");       // SkipGPUReadbackMode 0
		m.put("ppsspp_lazy_texture_caching", "disabled");     // TextureBackoffCache false
		m.put("ppsspp_gpu_hardware_transform", "enabled");    // HardwareTransform true
		m.put("ppsspp_software_skinning", "enabled");         // SoftwareSkinning true
		m.put("ppsspp_hardware_tesselation", "disabled");     // HardwareTessellation false
		m.put("ppsspp_spline_quality", "High");               // SplineBezierQuality 2
		m.put("ppsspp_texture_replacement", "enabled");       // ReplaceTextures true
		m.put("ppsspp_texture_scaling_level", "disabled");    // TexScalingLevel 1 (off)
		m.put("ppsspp_texture_scaling_type", "xbrz");         // TexScalingType 0
		m.put("ppsspp_texture_deposterize", "disabled");      // TexDeposterize false
		m.put("ppsspp_texture_shader", "disabled");           // TextureShader Off
		m.put("ppsspp_texture_anisotropic_filtering", "4x");  // AnisotropyLevel 4
		m.put("ppsspp_texture_filtering", "Auto");            // TextureFiltering 1 (auto)
		m.put("ppsspp_smart_2d_texture_filtering", "disabled"); // Smart2DTexFiltering false
		m.put("ppsspp_mulitsample_level", "Disabled");        // MultiSampleLevel 0
		m.put("ppsspp_cropto16x9", "enabled");                // DisplayCropTo16x9 true
		// shown as the default; the value used comes from RetroGameActivity.pspAutoResolution
		m.put("ppsspp_internal_resolution", "960x544");
		// System / CPU
		m.put("ppsspp_cpu_core", "JIT");                      // JIT where the device allows it
		m.put("ppsspp_fast_memory", "enabled");               // FastMemoryAccess true
		m.put("ppsspp_ignore_bad_memory_access", "enabled");  // IgnoreBadMemAccess true
		m.put("ppsspp_io_timing_method", "Fast");             // IOTimingMethod fast
		m.put("ppsspp_force_lag_sync", "disabled");           // ForceLagSync2 false
		m.put("ppsspp_locked_cpu_speed", "disabled");         // CPUSpeed 0
		m.put("ppsspp_memstick_inserted", "enabled");         // MemStickInserted true
		m.put("ppsspp_cheats", "disabled");                   // EnableCheats false
		m.put("ppsspp_psp_model", "psp_2000_3000");           // PSPModel slim
		m.put("ppsspp_button_preference", "Cross");           // ButtonPreference cross
		// Network
		m.put("ppsspp_enable_wlan", "disabled");
		m.put("ppsspp_enable_builtin_pro_ad_hoc_server", "disabled");
		m.put("ppsspp_enable_upnp", "disabled");
		m.put("ppsspp_forced_first_connect", "disabled");
	}

	/** Shows Emuvo's defaults as the defaults of the option list (after loading or reading the core). */
	public void applyMbDefaults(String core) {
		java.util.Map<String, String> mb = mbDefaults(core);
		java.util.Map<String, String> fixed = forced(core);
		for (Def d : defs) {
			String v = mb.get(d.key);
			if (v != null && d.values != null && java.util.Arrays.asList(d.values).contains(v)) d.def = v;
			if (fixed.containsKey(d.key) || setByEngine(core, d.key)) d.hidden = true;
		}
	}

	/**
	 * N64: the renderer (GLideN64; ParaLLEl-RDP is not built), the RSP and GLideN64's thread are
	 * set by N64Engine on every start, so they are not offered (no renderer switch). The screen
	 * size («4:3 resolution», up to 3840×2880) is offered on the N64 page since 2026-11-29 (owner:
	 * the render resolution up to each emulator's limit); N64Engine uses the chosen one.
	 */
	static boolean setByEngine(String core, String key) {
		return "mupen64plus_next_gles3".equals(core) && ("mupen64plus-rdp-plugin".equals(key)
				|| "mupen64plus-rsp-plugin".equals(key) || "mupen64plus-ThreadedRenderer".equals(key));
	}

	/**
	 * Values Emuvo always passes and does not offer to change. PPSSPP's own app paces the game
	 * itself (it waits for each PSP vblank in real time), so its "render duplicate frames" only
	 * changes what is shown. The libretro core instead returns from retro_run at the next flip it
	 * presents: without duplicate frames a 30 fps game flips every second vblank, so every call
	 * (60 a second) emulates two vblanks and the game runs twice as fast. With it, every vblank
	 * is presented, one call is one vblank and 30 and 60 fps games keep real time.
	 */
	public static final java.util.Map<String, String> PPSSPP_FORCED =
			java.util.Collections.singletonMap("ppsspp_frame_duplication", "enabled");

	public static java.util.Map<String, String> forced(String core) {
		if ("swanstation".equals(core)) return SWAN_FORCED;
		// package B: the console of a shared library is fixed by its platform (not offered)
		if ("atari800@5200".equals(core)) return java.util.Collections.singletonMap("atari800_system", "5200");
		if ("geargrafx@sgx".equals(core)) return java.util.Collections.singletonMap("geargrafx_console_type", "SuperGrafx (JAP)");
		// package C: Emuvo ships no Atari boot ROM (tools/cores/virtualjaguar/no-bios.py): the HLE boot always
		if ("virtualjaguar".equals(Platform.libraryCore(core))) return java.util.Collections.singletonMap("virtualjaguar_bios", "disabled");
		// home consoles stage: PUAE's model is fixed by the platform
		if ("puae@cd32".equals(core)) return java.util.Collections.singletonMap("puae_model", "CD32 (2M Chip)");
		if ("puae@cdtv".equals(core)) return java.util.Collections.singletonMap("puae_model", "CDTV (1M Chip)");
		// BlastEm: the machine is fixed by the platform (its Auto guess is wrong for some Pico titles)
		if ("blastem@32x".equals(core)) return java.util.Collections.singletonMap("blastem_system_type", "32x");
		if ("blastem@pico".equals(core)) return java.util.Collections.singletonMap("blastem_system_type", "pico");
		return "ppsspp".equals(core) ? PPSSPP_FORCED : java.util.Collections.emptyMap();
	}

	/**
	 * SwanStation (PS1's second engine): the OpenGL renderer always — LibretroDroid gives an
	 * OpenGL ES surface only (Vulkan or D3D would not draw), and the software renderer cannot raise
	 * the resolution, which is why this engine is there.
	 */
	private static final java.util.Map<String, String> SWAN_FORCED =
			java.util.Collections.singletonMap("swanstation_GPU_Renderer", "OpenGL");

	/** Emuvo's own defaults for a core (empty map if none). */
	public static java.util.Map<String, String> mbDefaults(String core) {
		return "ppsspp".equals(core) ? PPSSPP_DEFAULTS : java.util.Collections.emptyMap();
	}

	public static CoreOptions load(Context c, String core) {
		Hooks h = hooks;
		if (h != null) h.beforeLoad(c, core);
		appVersion(c);
		File f = new File(dir(c), core + ".json");
		CoreOptions o = null;
		if (f.exists()) {
			try {
				JSONObject j = Json.read(f);
				if (j != null) o = fromJson(j);
			} catch (Exception ignored) {
			}
		}
		if (o == null) o = new CoreOptions();
		if (o.values == null || SafeMode.active()) o.values = new LinkedHashMap<>(); // FEATURE-37: the emulator's defaults
		if (o.defs == null) o.defs = new ArrayList<>();
		if (o.categories == null) o.categories = new ArrayList<>();
		o.applyMbDefaults(core);
		// N64: the screen size N64Engine starts with when none was chosen (this phone's own, as
		// before) is the default the list shows
		if ("mupen64plus_next_gles3".equals(core)) {
			int r = Math.max(1, Math.min(3, GraphicsSettings.defaultResolution(c, Platform.N64)));
			String v = new String[]{"640x480", "960x720", "1280x960"}[r - 1];
			for (Def d : o.defs) {
				if ("mupen64plus-43screensize".equals(d.key) && d.values != null && java.util.Arrays.asList(d.values).contains(v)) d.def = v;
			}
		}
		return o;
	}

	public void save(Context c, String core) {
		if (SafeMode.active()) return; // FEATURE-37: the user's choices stay
		File f = new File(dir(c), core + ".json");
		try {
			// (QA n2) Json.write is atomic itself (a synced temporary file renamed over the file)
			Json.write(f, toJson());
		} catch (Exception e) {
			return;
		}
		// a "<core>.json.tmp" of the old two-step write, left by a crash
		//noinspection ResultOfMethodCallIgnored
		new File(f.getPath() + ".tmp").delete();
	}

	// CDC-9 (Release 1.0): the file with Android's own org.json, as RetroSettings (Json): Gson
	// (Apache-2.0) must not run in ":n64" (GLideN64, GPL-2.0-only), which reads the N64 options.
	// The same file as Gson wrote: field names as before, nulls left out, "title" (also "desc").

	static CoreOptions fromJson(JSONObject j) {
		CoreOptions o = new CoreOptions();
		JSONObject v = j.optJSONObject("values");
		if (v != null) {
			java.util.Iterator<String> it = v.keys();
			while (it.hasNext()) {
				String k = it.next();
				if (!v.isNull(k)) o.values.put(k, v.optString(k));
			}
		}
		JSONArray ds = j.optJSONArray("defs");
		if (ds != null) {
			for (int i = 0; i < ds.length(); i++) {
				JSONObject x = ds.optJSONObject(i);
				if (x == null) continue;
				Def d = new Def();
				d.key = str(x, "key");
				d.title = str(x, "title");
				d.info = str(x, "info");
				d.category = str(x, "category");
				d.values = strings(x.optJSONArray("values"));
				d.labels = strings(x.optJSONArray("labels"));
				d.def = str(x, "def");
				d.hidden = x.optBoolean("hidden", false);
				o.defs.add(d);
			}
		}
		o.categories = categories(j.optJSONArray("categories"));
		o.probedStamp = str(j, "probedStamp");
		o.probedLanguage = j.optInt("probedLanguage", -1);
		o.probeFailedStamp = str(j, "probeFailedStamp");
		return o;
	}

	JSONObject toJson() throws JSONException {
		JSONObject j = new JSONObject();
		JSONObject v = new JSONObject();
		for (Map.Entry<String, String> e : values.entrySet()) if (e.getValue() != null) v.put(e.getKey(), e.getValue());
		j.put("values", v);
		JSONArray ds = new JSONArray();
		for (Def d : defs) {
			JSONObject x = new JSONObject();
			put(x, "key", d.key);
			put(x, "title", d.title);
			put(x, "info", d.info);
			put(x, "category", d.category);
			if (d.values != null) x.put("values", array(d.values));
			if (d.labels != null) x.put("labels", array(d.labels));
			put(x, "def", d.def);
			x.put("hidden", d.hidden);
			ds.put(x);
		}
		j.put("defs", ds);
		JSONArray cs = new JSONArray();
		for (Category c : categories) {
			JSONObject x = new JSONObject();
			put(x, "key", c.key);
			put(x, "title", c.title);
			put(x, "info", c.info);
			cs.put(x);
		}
		j.put("categories", cs);
		put(j, "probedStamp", probedStamp);
		j.put("probedLanguage", probedLanguage);
		put(j, "probeFailedStamp", probeFailedStamp);
		return j;
	}

	private static String str(JSONObject o, String k) {
		return o.has(k) && !o.isNull(k) ? o.optString(k) : null;
	}

	private static void put(JSONObject o, String k, String v) throws JSONException {
		if (v != null) o.put(k, v);
	}

	/** Strings; a JSON null entry stays null (labels may have gaps). */
	private static String[] strings(JSONArray a) {
		if (a == null) return null;
		String[] r = new String[a.length()];
		for (int i = 0; i < r.length; i++) r[i] = a.isNull(i) ? null : a.optString(i);
		return r;
	}

	private static JSONArray array(String[] v) {
		JSONArray a = new JSONArray();
		for (String x : v) a.put(x == null ? JSONObject.NULL : x);
		return a;
	}

	private static List<Category> categories(JSONArray a) {
		List<Category> list = new ArrayList<>();
		if (a == null) return list;
		for (int i = 0; i < a.length(); i++) {
			JSONObject x = a.optJSONObject(i);
			if (x == null) continue;
			Category c = new Category();
			c.key = str(x, "key");
			c.title = x.has("title") ? str(x, "title") : str(x, "desc");
			c.info = str(x, "info");
			list.add(c);
		}
		return list;
	}

	public Def find(String key) {
		for (Def d : defs) if (d.key.equals(key)) return d;
		return null;
	}

	/** Cores of the platforms in this build. */
	public static List<String> allCores() {
		List<String> list = new ArrayList<>();
		for (Platform p : Platform.enabledValues()) {
			// a console sharing its library with another one (Game Boy on mGBA) has settings of its own
			String o = p.optionsCore();
			if (o == null || list.contains(o)) continue;
			list.add(o);
		}
		return list;
	}

	/** Cores whose option list is known (a game of that core has been started once). */
	public static List<String> knownCores(Context c) {
		List<String> list = new ArrayList<>();
		String[] files = dir(c).list();
		if (files == null) return list;
		for (String f : files) {
			if (!f.endsWith(".json")) continue;
			String core = f.substring(0, f.length() - 5);
			if (!load(c, core).defs.isEmpty()) list.add(core);
		}
		return list;
	}

	/**
	 * Reads the option list the running core reported through LibretroDroid, unless the full
	 * list was already read from the library. Returns true if it changed.
	 */
	public boolean updateDefs(String[] keys, String[] descriptions) {
		if (probedStamp != null) return false;
		if (keys == null || keys.length == 0) return false;
		List<Def> list = new ArrayList<>();
		for (int i = 0; i < keys.length; i++) {
			String key = keys[i];
			String desc = descriptions[i];
			if (key == null || desc == null) continue;
			int semi = desc.indexOf(';');
			if (semi < 0) continue;
			Def d = new Def();
			d.key = key;
			d.title = desc.substring(0, semi).trim();
			d.values = desc.substring(semi + 1).trim().split("\\|");
			if (d.values.length < 2) continue;
			list.add(d);
		}
		if (list.isEmpty()) return false;
		boolean changed = list.size() != defs.size();
		defs = list;
		return changed;
	}

	public String current(Def d) {
		String v = values.get(d.key);
		return v != null ? v : d.defaultValue();
	}

	/** Name shown for a core's settings: the system only (no emulator names in Emuvo's screens). */
	public static String displayName(String core) {
		switch (core) {
			case "mgba": return "Game Boy Advance";
			case "mgba@gb": return "Game Boy";
			case "mgba@gbc": return "Game Boy Color";
			case "fceumm": return "NES / Famicom";
			case "gearsystem": return "Sega Master System";
			case "gearsystem@gg": return "Sega Game Gear";
			case "gearsystem@sg": return "Sega SG-1000";
			// package B
			case "beetle_wswan": return "Bandai WonderSwan";
			case "beetle_wswan@wsc": return "Bandai WonderSwan Color";
			case "beetle_ngp": return "Neo Geo Pocket";
			case "beetle_ngp@ngc": return "Neo Geo Pocket Color";
			case "geargrafx": return "PC Engine / TurboGrafx-16";
			case "geargrafx@cd": return "PC Engine CD / TurboGrafx-CD";
			case "geargrafx@sgx": return "SuperGrafx";
			case "beetle_vb": return "Nintendo Virtual Boy";
			case "pokemini": return "Pok\u00e9mon mini";
			case "stella": return "Atari 2600";
			case "prosystem": return "Atari 7800";
			case "atari800@5200": return "Atari 5200";
			case "atari800": return "Atari 800 / XL / XE";
			case "handy": return "Atari Lynx";
			case "gearcoleco": return "ColecoVision";
			case "freeintv": return "Intellivision";
			case "freechaf": return "Channel F";
			case "o2em": return "Odyssey 2";
			case "uzem": return "Uzebox";
			case "beetle_pcfx": return "PC-FX";
			case "blastem": return "Sega 32X / Pico";
			case "puae@cd32": return "Amiga CD32";
			case "puae@cdtv": return "Commodore CDTV";
			case "virtualjaguar@cd": return "Atari Jaguar CD";
			// package C+D
			case "clownmdemu@scd": return "Sega CD / Mega CD";
			case "yabause": return "Sega Saturn";
			case "geolith": return "Neo Geo AES / MVS";
			case "neocd": return "Neo Geo CD";
			case "virtualjaguar": return "Atari Jaguar";
			case "vice_x64sc": return "Commodore 64";
			case "vice_x128": return "Commodore 128";
			case "vice_xvic": return "Commodore VIC-20";
			case "vice_xplus4": return "Commodore Plus/4";
			case "puae": return "Amiga";
			case "hatari": return "Atari ST";
			case "minivmac": return "Apple Macintosh";
			case "np2kai": return "NEC PC-9801";
			case "prboom": return "Doom (PrBoom)";
			case "tyrquake": return "Quake (TyrQuake)";
			case "boom3": return "Doom 3 (dhewm3)";
			case "tic80": return "TIC-80";
			case "easyrpg": return "RPG Maker 2000 / 2003";
			case "onscripter": return "NScripter (ONScripter)";
			case "fuse": return "ZX Spectrum";
			case "vecx": return "Vectrex";
			case "fake08": return "PICO-8";
			case "crocods": return "Amstrad CPC";
			case "openmsx": return "MSX / MSX2";
			case "applewin": return "Apple II";
			case "mame_compact": return "Arcade";
			case "scummvm": return "ScummVM";
			case "pcsx_rearmed": case "swanstation": return "PlayStation";
			case "clownmdemu": return "Sega Mega Drive";
			case "bsnes": return "Super Nintendo";
			case "ppsspp": return "PSP";
			case "mupen64plus_next_gles3": return "Nintendo 64";
			case "melondsds": return "Nintendo DS";
			case "flycast": return "Dreamcast";
			case "play": case "armsx2": return "PlayStation 2";
			case "dolphin": return "GameCube / Wii";
			default: return core;
		}
	}

	// ------------------------------------------------------------------ reading the full list

	/** debug tests: read the lists in this language instead of the phone's (-1 = phone's) */
	public static int forceLanguage = -1;

	public static int language() {
		if (forceLanguage >= 0) return forceLanguage;
		// always English: CoreOptionTexts turns the English texts into the app's language (Russian
		// and Kazakh tables of Emuvo; few cores have Russian and none Kazakh texts of their own)
		return LANG_ENGLISH;
	}

	/** raised when the probe learns more cores, so earlier failures are tried again */
	private static final int PROBE_VERSION = 2;

	public static String libraryName(String core) {
		// a console's own settings name ("mgba@gb") reads the options of the shared library
		return "lib" + Platform.libraryCore(core) + "_libretro_android.so";
	}

	public static String stamp(String path) {
		String file = path.contains("!/") ? path.substring(0, path.indexOf("!/")) : path;
		File f = new File(file);
		return path + "|" + f.length() + "|" + f.lastModified() + "|" + appVersion + "|p" + PROBE_VERSION;
	}

	/** Fills the list from the probe's JSON (written by coreprobe.c). Returns false if it holds no options. */
	public boolean applyProbe(String json, String stamp, int lang) {
		JSONObject p;
		try {
			p = new JSONObject(json);
		} catch (Exception e) {
			Log.w(TAG, "probe json", e);
			return false;
		}
		JSONArray opts = p.optJSONArray("options");
		if (opts == null || opts.length() == 0) return false;
		List<String> hiddenKeys = new ArrayList<>();
		JSONArray h = p.optJSONArray("hidden");
		if (h != null) for (int i = 0; i < h.length(); i++) if (!h.isNull(i)) hiddenKeys.add(h.optString(i));
		List<Def> list = new ArrayList<>();
		for (int n = 0; n < opts.length(); n++) {
			JSONObject o = opts.optJSONObject(n);
			if (o == null) continue;
			String key = str(o, "key");
			JSONArray vals = o.optJSONArray("values");
			if (key == null || vals == null || vals.length() == 0) continue;
			Def d = new Def();
			d.key = key;
			String desc = str(o, "desc");
			d.title = desc != null ? desc : key;
			d.info = str(o, "info");
			d.category = str(o, "category");
			d.def = str(o, "default");
			d.hidden = o.optBoolean("hidden", false) || hiddenKeys.contains(key);
			d.values = new String[vals.length()];
			d.labels = new String[vals.length()];
			for (int i = 0; i < d.values.length; i++) {
				JSONObject x = vals.optJSONObject(i);
				d.values[i] = x != null ? str(x, "v") : null;
				d.labels[i] = x != null ? str(x, "l") : null;
			}
			list.add(d);
		}
		if (list.isEmpty()) return false;
		defs = list;
		categories = categories(p.optJSONArray("categories"));
		probedStamp = stamp;
		probedLanguage = lang;
		probeFailedStamp = null;
		return true;
	}


	/**
	 * PS2 on Play!'s own engine: Play!'s emulator settings (its preferences_emu.xml; values in
	 * Play!'s config.xml through SettingsManager), applied by MbPlayActivity before the game boots.
	 * Play!'s libretro core options (play_res_multi, ...) are not used by its engine.
	 */
	/**
	 * The settings of the systems that run on an engine of their own (ARMSX2, Play!, Flycast,
	 * Dolphin), known here; false for the libretro cores (their own list). One place for the
	 * settings screens and the game screens (UI-49).
	 */
	public boolean fillEngine(Context c, String core) {
		switch (core) {
			case "armsx2": fillArmsx2(); return true;
			case "play": fillPlay(c); return true;
			case "flycast": fillFlycastEngine(); return true;
			case "dolphin": fillDolphinEngine(); return true;
			default: return false;
		}
	}

	public void fillPlay(Context c) {
		List<Def> list = new ArrayList<>();
		list.add(cat(def("renderer.presentationmode", "Presentation Mode", null,
				new String[]{"1", "0", "2"}, new String[]{"Fit Screen", "Fill Screen", "Original Size"}, false), "video", "1"));
		list.add(cat(def("renderer.widescreen", "Resize Output to Widescreen", "Resizes video to 16:9 ratio",
				new String[]{"false", "true"}, null, false), "video", "false"));
		list.add(cat(def("renderer.opengl.forcebilineartextures", "Force Bilinear Filtering",
				"Forces usage of bilinear filtering on all textures", new String[]{"false", "true"}, null, false), "video", "false"));
		list.add(cat(def("ps2.limitframerate", "Cap Frame Rate", "Cap Frame Rate to Video Refresh Rate",
				new String[]{"true", "false"}, null, false), "system", "true"));
		list.add(cat(def("audio.spublockcount", "Audio Buffer Size",
				"Smaller buffers lower the sound delay, but the sound may crackle on slow phones.",
				new String[]{"400", "200", "100", "50", "10"}, null, false), "audio", "400"));
		// Play!'s Android screen also has "Enable Audio Output" (NativeInterop.cpp
		// PREF_AUDIO_ENABLEOUTPUT); its GS handler choice (Vulkan, experimental there) is not
		// offered: Emuvo's PS2 screen draws through Play!'s OpenGL view
		list.add(cat(def("audio.enableoutput", "Enable Audio Output", null,
				new String[]{"true", "false"}, null, false), "audio", "true"));
		defs = list;
		categories = new ArrayList<>();
		categories.add(category("video", "Video", "Rendering, scaling and display options."));
		categories.add(category("audio", "Audio", "Options related to sound operations."));
		categories.add(category("system", "System", "Boot behaviour."));
		probedStamp = "builtin";
		probedLanguage = language();
	}

	/**
	 * Dreamcast on Flycast's own engine: Flycast's settings (core/cfg/option.cpp, [config] of
	 * emu.cfg), written to emu.cfg by MbFlycastActivity before Flycast starts. Flycast's libretro
	 * core options (reicast_*) are not used by its engine. Defaults are Flycast's own.
	 */
	public void fillFlycastEngine() {
		List<Def> list = new ArrayList<>();
		String[] onOff = {"false", "true"};
		String[] offOn = {"true", "false"};
		list.add(cat(def("rend.WideScreen", "Widescreen",
				"Draw geometry outside of the normal 4:3 aspect ratio. May produce graphical glitches in the revealed areas.",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.WidescreenGameHacks", "Widescreen Game Cheats",
				"Modify the game so that it displays in 16:9 anamorphic format. Only some games are supported.",
				onOff, null, true), "video", "false"));
		list.add(cat(def("rend.AnisotropicFiltering", "Anisotropic Filtering",
				"Sharpens textures viewed at an angle. Cheap on the GPU, but can cause artifacts in games that rely on point sampling.",
				new String[]{"1", "2", "4", "8", "16"}, new String[]{"disabled", "2x", "4x", "8x", "16x"}, false), "video", "1"));
		list.add(cat(def("rend.TextureFiltering", "Texture Filtering", null,
				new String[]{"0", "1", "2"}, new String[]{"Default", "Force Nearest-Neighbor", "Force Linear"}, false), "video", "0"));
		list.add(cat(def("rend.TextureUpscale2", "Texture Upscaling",
				"Upscale textures with the xBRZ algorithm. Only on fast phones and for certain 2D games.",
				new String[]{"1", "2", "4", "6"}, new String[]{"disabled", "2x", "4x", "6x"}, false), "video", "1"));
		list.add(cat(def("rend.ModifierVolumes", "Shadows", "Enable modifier volumes, usually used for shadows",
				offOn, null, false), "video", "true"));
		list.add(cat(def("rend.Fog", "Fog", "Enable fog effects", offOn, null, false), "video", "true"));
		list.add(cat(def("rend.DelayFrameSwapping", "Delay Frame Swapping",
				"Useful to avoid flashing screen or glitchy videos. Not recommended on slow platforms",
				new String[]{"true", "false"}, null, false), "video", "true"));
		list.add(cat(def("rend.EmulateFramebuffer", "Full Framebuffer Emulation",
				"Fully accurate VRAM framebuffer emulation. Helps games that directly access the framebuffer for special effects. Could be very slow and incompatible with upscaling and widescreen.",
				onOff, null, false), "video", "false"));
		list.add(cat(def("pvr.AutoSkipFrame", "Automatic Frame Skipping", null,
				new String[]{"0", "1", "2"}, new String[]{"Disabled", "Normal", "Maximum"}, false), "performance", "0"));
		list.add(cat(def("Dynarec.Enabled", "CPU Mode",
				"Dynarec is much faster; the interpreter only helps a few games that do not run with it.",
				offOn, new String[]{"Dynarec", "Interpreter"}, true), "performance", "true"));
		list.add(cat(def("aica.DSPEnabled", "Enable DSP",
				"Enable the Dreamcast Digital Sound Processor. Only recommended on fast platforms",
				onOff, null, false), "audio", "false"));
		list.add(cat(def("Dreamcast.Region", "Region", "BIOS region",
				new String[]{"0", "1", "2", "3"}, new String[]{"Japan", "USA", "Europe", "Default"}, true), "system", "1"));
		list.add(cat(def("Dreamcast.Language", "Dreamcast Language", "The language as configured in the Dreamcast BIOS",
				new String[]{"0", "1", "2", "3", "4", "5", "6"},
				new String[]{"Japanese", "English", "German", "French", "Spanish", "Italian", "Default"}, true), "system", "1"));
		list.add(cat(def("Dreamcast.Broadcast", "Broadcast", "TV broadcasting standard for non-VGA modes",
				new String[]{"0", "1", "2", "3", "4"}, new String[]{"NTSC", "PAL", "PAL/M", "PAL/N", "Default"}, true), "system", "0"));
		list.add(cat(def("Dreamcast.Cable", "Cable", "Video connection type",
				new String[]{"0", "2", "3"}, new String[]{"VGA", "RGB Component", "TV Composite"}, true), "system", "3"));
		// ---- the rest of Flycast's own settings screen on Android (core/ui/settings_video.cpp,
		// settings_audio.cpp, settings.cpp); not here: the internal resolution (Emuvo's row),
		// FPS counter (Emuvo's overlay), paths, network, debugging, video routing, the UI
		list.add(cat(def("pvr.rend", "Graphics API",
				"Per-pixel: sorts transparent polygons per pixel. Slower but accurate.",
				new String[]{"0", "3", "4", "5"},
				new String[]{"OpenGL", "OpenGL (Per Pixel)", "Vulkan", "Vulkan (Per Pixel)"}, true), "video", "0"));
		list.add(cat(def("rend.PerStripSorting", "Transparent Sorting",
				"Per Strip: faster but may produce graphical glitches. Not used with a Per Pixel API.",
				onOff, new String[]{"Per Triangle", "Per Strip"}, false), "video", "false"));
		list.add(cat(def("rend.PerPixelLayers", "Maximum Layers",
				"Maximum number of transparent layers. May need to be increased for some complex scenes. Decreasing it may improve performance.",
				new String[]{"8", "16", "32", "64", "96", "128"}, null, false), "video", "32"));
		list.add(cat(def("rend.PixelBufferSize", "Pixel Buffer Size",
				"The size of the pixel buffer. May need to be increased when upscaling by a large factor.",
				new String[]{"536870912", "1073741824", "2147483648", "4294967296"},
				new String[]{"512 MB", "1 GB", "2 GB", "4 GB"}, true), "video", "536870912"));
		list.add(cat(def("rend.SuperWideScreen", "Super Widescreen",
				"Use the full width of the screen when its aspect ratio is greater than 16:9. Needs Widescreen.",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.ScreenStretching", "Horizontal Stretching", "Stretch the screen horizontally",
				new String[]{"100", "110", "120", "130", "140", "150", "175", "200", "250"},
				new String[]{"100%", "110%", "120%", "130%", "140%", "150%", "175%", "200%", "250%"}, false), "video", "100"));
		list.add(cat(def("rend.Rotate90", "Rotate Screen 90°", "Rotate the screen 90° counterclockwise",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.IntegerScale", "Integer Scaling",
				"Scales the output by the maximum integer multiple allowed by the display resolution.",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.LinearInterpolation", "Linear Interpolation",
				"Scales the output with linear interpolation. Will use nearest neighbor interpolation otherwise.",
				onOff, null, false), "video", "true"));
		list.add(cat(def("rend.vsync", "VSync",
				"Synchronizes the frame rate with the screen refresh rate. Recommended", onOff, null, false), "video", "true"));
		list.add(cat(def("rend.FramePacing", "Frame Pacing (Experimental)",
				"Provide the GPU with presentation timing for each frame to replicate original frame pacing. Needs VSync.",
				onOff, null, false), "video", "true"));
		list.add(cat(def("rend.DupeFrames", "Duplicate frames",
				"Duplicate frames on high refresh rate screens (120 Hz and higher). Vulkan only.", onOff, null, false), "video", "false"));
		list.add(cat(def("rend.FloatVMUs", "Show VMU In-game", "Show the VMU LCD screens while in-game",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.CustomTextures", "Load Custom Textures",
				"Load custom/high-res textures from data/textures/<game id>", onOff, null, false), "video", "false"));
		list.add(cat(def("rend.PreloadCustomTextures", "Preload Custom Textures",
				"Preload custom textures at game start. May improve performance but increases memory usage",
				onOff, null, false), "video", "false"));
		list.add(cat(def("rend.FixUpscaleBleedingEdge", "Fix Upscale Bleeding Edge",
				"Helps with texture bleeding when upscaling. Disabling it can help if pixels are warping when upscaling in 2D games.",
				onOff, null, false), "video", "true"));
		list.add(cat(def("rend.NativeDepthInterpolation", "Native Depth Interpolation",
				"Helps with texture corruption and depth issues on some GPUs.", onOff, null, false), "video", "false"));
		list.add(cat(def("rend.RenderToTextureBuffer", "Copy Rendered Textures to VRAM",
				"Copy rendered-to textures back to VRAM. Slower but accurate", onOff, null, false), "video", "false"));
		list.add(cat(def("ta.skip", "Frame Skipping",
				"Number of frames to skip between two actually rendered frames",
				new String[]{"0", "1", "2", "3", "4", "5", "6"}, null, false), "performance", "0"));
		list.add(cat(def("rend.ThreadedRendering", "Multi-threaded emulation",
				"Run the emulated CPU and GPU on different threads", onOff, null, true), "performance", "true"));
		list.add(cat(def("Sh4Clock", "SH4 Clock",
				"Over/Underclock the main SH4 CPU. Default is 200 MHz. Other values may crash or freeze games.",
				new String[]{"100", "120", "140", "160", "180", "200", "220", "240", "260", "280", "300"},
				new String[]{"100 MHz", "120 MHz", "140 MHz", "160 MHz", "180 MHz", "200 MHz", "220 MHz", "240 MHz",
						"260 MHz", "280 MHz", "300 MHz"}, true), "performance", "200"));
		list.add(cat(def("aica.Volume", "Volume Level", "Adjust the emulator's audio level",
				new String[]{"0", "10", "20", "30", "40", "50", "60", "70", "80", "90", "100"},
				new String[]{"0%", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%"}, false), "audio", "100"));
		list.add(cat(def("aica.AutoLatency", "Automatic Latency",
				"Automatically set audio latency. Recommended", onOff, null, false), "audio", "true"));
		list.add(cat(def("UseReios", "HLE BIOS", "Force high-level BIOS emulation", onOff, null, true), "system", "false"));
		list.add(cat(def("Dreamcast.RamMod32MB", "Dreamcast 32MB RAM Mod",
				"Enables 32MB RAM Mod for Dreamcast. May affect compatibility", onOff, null, true), "system", "false"));
		defs = list;
		categories = new ArrayList<>();
		categories.add(category("video", "Video", "Rendering, scaling and display options."));
		categories.add(category("performance", "Performance", "Speed hacks trading accuracy for framerate."));
		categories.add(category("audio", "Audio", "Options related to sound operations."));
		categories.add(category("system", "System", "Configure base hardware selection / BIOS parameters."));
		probedStamp = "builtin";
		probedLanguage = language();
	}

	/**
	 * GameCube / Wii on Dolphin's own engine: Dolphin's settings ("File|Section|Key" of its
	 * Dolphin.ini / GFX.ini, Core/Config/*Settings.cpp), set by the engine (MbBridge.applySettings)
	 * before the game boots; a game's own Dolphin fixes (its game INI) still win. Defaults are
	 * Dolphin's own on Android. Dolphin's libretro core options are not used by its engine.
	 */
	public void fillDolphinEngine() {
		List<Def> list = new ArrayList<>();
		String[] onOff = {"false", "true"};
		String[] offOn = {"true", "false"};
		list.add(cat(def("GFX|Settings|AspectRatio", "Aspect Ratio", null,
				new String[]{"0", "1", "2", "3"}, new String[]{"Auto", "Force 16:9", "Force 4:3", "Stretch"}, false), "video", "0"));
		list.add(cat(def("GFX|Settings|wideScreenHack", "Widescreen Hack",
				"Widens the display. Works well with some games, badly with others.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|MSAA", "Anti-Aliasing", null,
				new String[]{"1", "2", "4"}, new String[]{"None", "2x MSAA", "4x MSAA"}, false), "video", "1"));
		list.add(cat(def("GFX|Enhancements|MaxAnisotropy", "Anisotropic Filtering",
				"Sharpens textures viewed at an angle. Cheap on the GPU, but can cause artifacts in games that rely on point sampling.",
				new String[]{"-1", "1", "2", "3", "4"}, new String[]{"Default", "2x", "4x", "8x", "16x"}, false), "video", "-1"));
		list.add(cat(def("GFX|Enhancements|ForceTextureFiltering", "Texture Filtering", null,
				new String[]{"0", "1", "2"}, new String[]{"Default", "Force Nearest-Neighbor", "Force Linear"}, false), "video", "0"));
		list.add(cat(def("GFX|Settings|ShaderCompilationMode", "Shader Compilation",
				"Specialized: smooth later, but stutters while new effects are compiled. Ubershaders: less stutter, more GPU load. Skip Drawing: no stutter, but effects may be missing for a moment.",
				new String[]{"0", "1", "2", "3"},
				new String[]{"Specialized (Default)", "Exclusive Ubershaders", "Hybrid Ubershaders", "Skip Drawing"}, false), "video", "0"));
		list.add(cat(def("GFX|Settings|WaitForShadersBeforeStarting", "Compile Shaders Before Starting",
				"Longer start, less stutter during the game.", onOff, null, true), "video", "false"));
		list.add(cat(def("GFX|Hacks|EFBToTextureEnable", "Store EFB Copies to Texture Only",
				"Faster; turn off for games whose effects need the copies in memory.", offOn, null, false), "performance", "true"));
		list.add(cat(def("GFX|Hacks|SkipDuplicateXFBs", "Skip Presenting Duplicate Frames",
				"Faster; turn off if the picture stutters in some game.", offOn, null, false), "performance", "true"));
		list.add(cat(def("Dolphin|Core|CPUThread", "Dual Core",
				"Runs the emulated CPU and GPU on two threads: much faster, rarely causes glitches.", offOn, null, true),
				"performance", "true"));
		list.add(cat(def("Dolphin|Core|SyncGPU", "Synchronize GPU Thread",
				"Helps the few games that glitch with Dual Core, but slower.", onOff, null, true), "performance", "false"));
		list.add(cat(def("Dolphin|Core|DSPHLE", "Audio Emulation",
				"HLE is fast and fine for almost every game; LLE is exact but slow.",
				offOn, new String[]{"HLE (fast)", "LLE (accurate)"}, true), "audio", "true"));
		// ---- the rest of Dolphin's own Android settings (SettingsFragmentPresenter.kt: General,
		// Audio, GameCube, Wii, Advanced, Graphics, Enhancements, Color Correction, Hacks, Advanced
		// graphics, Stereoscopy); not here: the internal resolution (Emuvo's row), paths, slots
		// and serial port, achievements, logging, debugging, statistics, dumps, post-processing shaders,
		// emulated USB devices, WiiLink, emulation speed (Emuvo's 2× button)
		list.add(cat(def("Dolphin|Core|GFXBackend", "Video Backend",
				"Vulkan is usually faster on modern phones; OpenGL works on more devices.", new String[]{"OGL", "Vulkan"}, new String[]{"OpenGL", "Vulkan"}, false), "video", "OGL"));
		list.add(cat(def("GFX|Hacks|EFBScaledCopy", "Scaled EFB Copy",
				"Greatly increases the quality of textures made by rendering effects, at the internal resolution.", onOff, null, false), "video", "true"));
		list.add(cat(def("GFX|Settings|EnablePixelLighting", "Per-Pixel Lighting",
				"Lighting of 3D graphics per pixel instead of per vertex: smoother, slightly heavier.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Enhancements|ForceTrueColor", "Force 24-Bit Color",
				"Renders colors in 24 bits: removes color banding, rarely breaks something.", onOff, null, false), "video", "true"));
		list.add(cat(def("GFX|Settings|DisableFog", "Disable Fog",
				"Removes fog so distant objects are visible. Some games need fog to look right.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Enhancements|DisableCopyFilter", "Disable Copy Filter",
				"Sharper picture: no blending of neighbouring rows when copying the frame. Rarely blurs effects.", onOff, null, false), "video", "true"));
		list.add(cat(def("GFX|Enhancements|ArbitraryMipmapDetection", "Arbitrary Mipmap Detection",
				"Recognises special mipmaps some games use for effects; may help those games, slightly slower.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|HiresTextures", "Load Custom Textures",
				"Loads texture packs from Load/Textures/<game id>.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|CacheHiresTextures", "Prefetch Custom Textures",
				"Loads custom textures into memory at start: less stutter, more memory.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|EnableMods", "Graphics Mods",
				"Loads graphics mods from Load/GraphicsMods.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|Crop", "Crop to Aspect Ratio",
				"Crops the picture to exactly 4:3 or 16:9, cutting the black edges some games draw.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Hardware|VSync", "V-Sync",
				"Not needed on most phones: Android already syncs. Can add input lag.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|BackendMultithreading", "Backend Multithreading",
				"Vulkan only. Uses more processor cores for graphics; usually faster, sometimes less.", onOff, null, false), "video", "true"));
		list.add(cat(def("GFX|Settings|PreferVSForLinePointExpansion", "Prefer VS for Point/Line Expansion",
				"Draws points and lines with vertex shaders instead of geometry shaders; can be faster on some GPUs.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Settings|CPUCull", "Cull Vertices on the CPU",
				"Fewer draw calls for the GPU, more work for the processor. Helps some games.", onOff, null, false), "video", "false"));
		list.add(cat(def("SYSCONF|IPL|PGS", "Enable Progressive Scan",
				"Progressive (480p) picture in games that support it.", onOff, null, false), "video", "true"));
		list.add(cat(def("GFX|ColorCorrection|CorrectColorSpace", "Correct Color Space",
				"Converts the TV colors the consoles were made for to the phone screen's.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|ColorCorrection|GameColorSpace", "Game Color Space",
				"The TV standard the game was made for.", new String[]{"0", "1", "2"}, new String[]{"NTSC-M (SMPTE 170M)", "NTSC-J (ARIB TR-89)", "PAL (EBU)"}, false), "video", "0"));
		list.add(cat(def("GFX|ColorCorrection|GameGamma", "Game Gamma",
				"NTSC games target about 2.2, PAL about 2.8.", new String[]{"2.2", "2.35", "2.5", "2.65", "2.8"}, null, false), "video", "2.35"));
		list.add(cat(def("GFX|ColorCorrection|CorrectGamma", "Correct SDR Gamma",
				"Corrects the game's gamma to the screen's.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Stereoscopy|StereoMode", "Stereoscopy Mode",
				"3D picture: side by side or top and bottom for VR viewers, anaglyph for red-cyan glasses.", new String[]{"0", "1", "2", "3"}, new String[]{"Off", "Side-by-Side", "Top-and-Bottom", "Anaglyph"}, false), "video", "0"));
		list.add(cat(def("GFX|Stereoscopy|StereoDepth", "Depth",
				"Distance between the two virtual cameras: stronger 3D effect.", new String[]{"0.0", "10.0", "20.0", "30.0", "40.0", "60.0", "80.0", "100.0"}, null, false), "video", "20.0"));
		list.add(cat(def("GFX|Stereoscopy|StereoConvergence", "Convergence",
				"Distance of the plane that looks flat; objects nearer come out of the screen.", new String[]{"0.0", "10.0", "20.0", "40.0", "60.0", "100.0", "150.0", "200.0"}, null, false), "video", "20.0"));
		list.add(cat(def("GFX|Stereoscopy|StereoSwapEyes", "Swap Eyes",
				"Swaps the left and right picture.", onOff, null, false), "video", "false"));
		list.add(cat(def("GFX|Hacks|EFBAccessEnable", "EFB Access from CPU",
				"Off: faster, but some effects and features break (On is accurate).", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|EFBEmulateFormatChanges", "Emulate Format Changes",
				"Off: faster, needed on for a few games' effects.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|DeferEFBCopies", "Defer EFB Copies to RAM",
				"Waits for the game to sync before copying to memory: much faster, rarely glitches.", onOff, null, false), "performance", "true"));
		list.add(cat(def("GFX|Settings|SafeTextureCacheColorSamples", "Texture Cache Accuracy",
				"Safer: fewer missing textures, slower.", new String[]{"128", "512", "0"}, new String[]{"Fast", "Medium", "Safe"}, false), "performance", "128"));
		list.add(cat(def("GFX|Settings|EnableGPUTextureDecoding", "GPU Texture Decoding",
				"Decodes textures on the GPU. Faster on some phones, slower on others.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|XFBToTextureEnable", "Store XFB Copies to Texture Only",
				"Faster; turn off for games that need the frames in memory.", onOff, null, false), "performance", "true"));
		list.add(cat(def("GFX|Hacks|ImmediateXFBEnable", "Immediately Present XFB",
				"Shows frames as soon as they are made: less input lag, may glitch some games.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Settings|FastDepthCalc", "Fast Depth Calculation",
				"Less accurate depth: faster, rarely visible.", onOff, null, false), "performance", "true"));
		list.add(cat(def("GFX|Hacks|BBoxEnable", "Bounding Box",
				"Needed by a few games (Paper Mario). Off is faster.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|VertexRounding", "Vertex Rounding",
				"Rounds 2D graphics to whole pixels: fixes lines in some games at higher resolution.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|VISkip", "VBI Skip",
				"Skips frames when the game lags so it keeps full speed; the picture may be less smooth.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Settings|SaveTextureCacheToState", "Save Texture Cache to State",
				"Quick saves also keep the graphics caches: safer loading, bigger files.", onOff, null, false), "performance", "true"));
		list.add(cat(def("GFX|Hacks|EFBAccessDeferInvalidation", "Defer EFB Cache Invalidation",
				"Faster in games that read the frame often, rarely glitches.", onOff, null, false), "performance", "false"));
		list.add(cat(def("GFX|Hacks|FastTextureSampling", "Fast Texture Sampling",
				"Uses the GPU's own texture sampling: faster. Off is more accurate.", onOff, null, false), "performance", "true"));
		list.add(cat(def("Dolphin|Core|CPUCore", "CPU Core",
				"JIT is fastest; the interpreters only help games that fail with it.", new String[]{"4", "5", "0"}, new String[]{"JIT ARM64 (recommended)", "Cached Interpreter (slow)", "Interpreter (slowest)"}, false), "performance", "4"));
		list.add(cat(def("Dolphin|Core|MMU", "Enable MMU",
				"Needed by a few games, slower.", onOff, null, false), "performance", "false"));
		list.add(cat(def("Dolphin|Core|AccurateCPUCache", "Enable Write-Back Cache (slow)",
				"Emulates the CPU cache exactly: fixes a few games, much slower.", onOff, null, false), "performance", "false"));
		list.add(cat(def("Dolphin|Core|OverclockEnable", "Override Emulated CPU Clock Speed",
				"Use the clock speed below.", onOff, null, false), "performance", "false"));
		list.add(cat(def("Dolphin|Core|Overclock", "Emulated CPU Clock Speed",
				"Higher can smooth games that lag; lower saves battery. Needs the switch above.", new String[]{"0.5", "0.75", "1.0", "1.25", "1.5", "2.0", "2.5", "3.0", "4.0", "5.0"}, new String[]{"50%", "75%", "100%", "125%", "150%", "200%", "250%", "300%", "400%", "500%"}, false), "performance", "1.0"));
		list.add(cat(def("Dolphin|Core|VIOverclockEnable", "Override VBI Frequency",
				"Use the frame rate below.", onOff, null, false), "performance", "false"));
		list.add(cat(def("Dolphin|Core|VIOverclock", "VBI Frequency",
				"Runs the game at a different frame rate (game speed changes too). Needs the switch above.", new String[]{"0.5", "0.75", "1.0", "1.25", "1.5", "2.0"}, new String[]{"50%", "75%", "100%", "125%", "150%", "200%"}, false), "performance", "1.0"));
		list.add(cat(def("Dolphin|Core|FastDiscSpeed", "Emulate Disc Speed",
				"Off: faster loading, rarely crashes some games (On is like the real disc).", new String[]{"true", "false"}, new String[]{"Off", "On"}, false), "performance", "false"));
		list.add(cat(def("Dolphin|DSP|Volume", "Audio Volume",
				null, new String[]{"0", "10", "20", "30", "40", "50", "60", "70", "80", "90", "100"}, new String[]{"0%", "10%", "20%", "30%", "40%", "50%", "60%", "70%", "80%", "90%", "100%"}, false), "audio", "100"));
		list.add(cat(def("Dolphin|DSP|AudioBufferSize", "Audio Buffer Size",
				"Lower: less sound delay, more crackles.", new String[]{"32", "48", "64", "80", "96", "128", "160", "256", "512"}, new String[]{"32 ms", "48 ms", "64 ms", "80 ms", "96 ms", "128 ms", "160 ms", "256 ms", "512 ms"}, false), "audio", "80"));
		list.add(cat(def("Dolphin|Core|AudioFillGaps", "Fill Audio Gaps",
				"Repeats sound during lag so it does not stutter.", onOff, null, false), "audio", "true"));
		list.add(cat(def("Dolphin|Core|AudioPreservePitch", "Preserve Audio Pitch",
				"Keeps the sound's pitch when the game speed changes (2× button).", onOff, null, false), "audio", "false"));
		list.add(cat(def("Dolphin|Core|EnableCheats", "Enable Cheats",
				"Uses the game's Action Replay / Gecko codes.", onOff, null, false), "system", "false"));
		list.add(cat(def("Dolphin|Core|OverrideRegionSettings", "Allow Mismatched Region Settings",
				"Lets a game run with system settings of another region.", onOff, null, false), "system", "false"));
		// NIGHT 07 / MASTER-03 (dolphin-settings-chain n7d1): «NTSC-K» sent 3, which is DiscIO::Region::Unknown in
		// Dolphin (NTSC_K is 4; Dolphin's own Android list has the same slip): a game without a region of its own
		// then stopped on Dolphin's assert in GetDirectoryForRegion (SIGTRAP). NTSC-K now sends 4. A value 3 saved
		// earlier is not among the choices any more, so the default (PAL) is sent instead (engineValues).
		// (Dolphin still refuses NTSC-K for a GameCube game without a region: it is a Wii-only region.)
		list.add(cat(def("Dolphin|Core|FallbackRegion", "Fallback Region",
				"Region used when the game's own is unknown.", new String[]{"0", "1", "2", "4"}, new String[]{"NTSC-J", "NTSC-U", "PAL", "NTSC-K"}, false), "system", "2"));
		list.add(cat(def("Dolphin|Core|SkipIPL", "Skip Main Menu",
				"Starts the game directly, without the GameCube start screen (needs IPL files when off).", onOff, null, false), "system", "true"));
		list.add(cat(def("Dolphin|Core|SelectedLanguage", "System Language (GameCube)",
				null, new String[]{"0", "1", "2", "3", "4", "5"}, new String[]{"English", "German", "French", "Spanish", "Italian", "Dutch"}, false), "system", "0"));
		list.add(cat(def("SYSCONF|IPL|LNG", "System Language (Wii)",
				null, new String[]{"0", "1", "2", "3", "4", "5", "6", "7", "8", "9"}, new String[]{"Japanese", "English", "German", "French", "Spanish", "Italian", "Dutch", "Simplified Chinese", "Traditional Chinese", "Korean"}, false), "system", "1"));
		list.add(cat(def("SYSCONF|IPL|AR", "Widescreen (Wii)",
				"16:9 instead of 4:3 in Wii games that support it.", onOff, null, false), "system", "true"));
		list.add(cat(def("SYSCONF|IPL|E60", "Use PAL60 Mode (EuRGB60)",
				"60 Hz instead of 50 Hz in PAL Wii games that support it.", onOff, null, false), "system", "true"));
		list.add(cat(def("SYSCONF|IPL|SSV", "Enable Screen Saver (Wii)",
				"Dims the screen after five minutes without input.", onOff, null, false), "system", "false"));
		list.add(cat(def("SYSCONF|IPL|SND", "Sound (Wii)",
				null, new String[]{"0", "1", "2"}, new String[]{"Mono", "Stereo", "Surround"}, false), "audio", "1"));
		list.add(cat(def("Dolphin|Core|WiiSDCard", "Insert SD Card (Wii)",
				"An emulated SD card for Wii games and homebrew.", onOff, null, false), "system", "true"));
		list.add(cat(def("Dolphin|Core|WiiSDCardAllowWrites", "Allow Writes to SD Card",
				null, onOff, null, false), "system", "true"));
		list.add(cat(def("SYSCONF|BT|MOT", "Wii Remote Rumble",
				null, onOff, null, false), "input", "true"));
		list.add(cat(def("SYSCONF|BT|SPKV", "Wii Remote Speaker Volume",
				null, new String[]{"0", "16", "32", "48", "64", "88", "104", "127"}, new String[]{"0%", "13%", "25%", "38%", "50%", "69%", "82%", "100%"}, false), "input", "88"));
		list.add(cat(def("SYSCONF|BT|SENS", "Sensor Bar Sensitivity",
				null, new String[]{"1", "2", "3", "4", "5"}, null, false), "input", "3"));
		list.add(cat(def("SYSCONF|BT|BAR", "Sensor Bar Position",
				null, new String[]{"1", "0"}, new String[]{"Top", "Bottom"}, false), "input", "1"));
		list.add(cat(def("Dolphin|Core|WiimoteEnableSpeaker", "Wii Remote Speaker",
				"Sound through the speaker of a real Wii Remote.", onOff, null, false), "input", "false"));
		defs = list;
		categories = new ArrayList<>();
		categories.add(category("video", "Video", "Rendering, scaling and display options."));
		categories.add(category("performance", "Performance", "Speed hacks trading accuracy for framerate."));
		categories.add(category("audio", "Audio", "Options related to sound operations."));
		categories.add(category("system", "System", "Configure base hardware selection / BIOS parameters."));
		categories.add(category("input", "Input", "Wii Remote options."));
		probedStamp = "builtin";
		probedLanguage = language();
	}

	/**
	 * The render resolution of the engines is not among their options: it is Emuvo's one
	 * setting (Picture → Resolution, chosen for the phone; CoreOptionsProbe.engineValues).
	 * PS2 on ARMSX2: the options of ARMSX2's libretro core (pcsx2-libretro/Main.cpp,
	 * kOptionDefinitions), in English like every core (CoreOptionTexts translates them). The core
	 * runs in Emuvo's own frontend, which receives the values with the game (Armsx2Engine);
	 * the renderer is not offered (the frontend presents only Vulkan), nor the BIOS (Settings → BIOS).
	 */
	public void fillArmsx2() {
		List<Def> list = new ArrayList<>();
		String[] onOff = {"disabled", "enabled"};
		String[] offOn = {"enabled", "disabled"};
		list.add(cat(def("armsx2_aspect_ratio", "Aspect Ratio",
				"Display aspect ratio. 16:9 is intended for games with widescreen patches or native widescreen modes.",
				new String[]{"Auto 4:3/3:2", "4:3", "16:9", "Stretch"},
				new String[]{"Auto (4:3 / 3:2 progressive)", "4:3", "16:9", "Stretch"}, false), "video", "Auto 4:3/3:2"));
		list.add(cat(def("armsx2_deinterlacing", "Deinterlacing",
				"How interlaced (480i/576i) output is turned into a full frame. Automatic picks per game; Bob is fast, Adaptive is highest quality; Off shows the raw field.",
				new String[]{"Automatic", "Off", "Weave TFF", "Weave BFF", "Bob TFF", "Bob BFF", "Blend TFF", "Blend BFF",
						"Adaptive TFF", "Adaptive BFF"}, null, false), "video", "Automatic"));
		list.add(cat(def("armsx2_no_interlacing_patches", "No-Interlacing Patches (restart)",
				"Patches supported games to render progressive instead of interlaced — sharper than any deinterlacer.",
				onOff, null, true), "video", "disabled"));
		list.add(cat(def("armsx2_widescreen_patches", "Widescreen Patches (restart)",
				"Patches supported games to render 16:9. Set Aspect Ratio to 16:9 alongside this.", onOff, null, true),
				"video", "disabled"));
		list.add(cat(def("armsx2_blending_accuracy", "Blending Accuracy",
				"How accurately PS2 framebuffer blending is emulated on the GPU. Lower levels are faster; raise it only for games with visible blending artifacts.",
				new String[]{"Minimum", "Basic", "Medium", "High", "Full", "Maximum"}, null, false), "video", "Basic"));
		list.add(cat(def("armsx2_dithering", "Dithering",
				"Unscaled replicates PS2 dithering; Off can reduce banding artifacts at higher internal resolutions.",
				new String[]{"Unscaled", "Off", "Scaled"}, null, false), "video", "Unscaled"));
		list.add(cat(def("armsx2_trilinear_filtering", "Trilinear Filtering", null,
				new String[]{"Automatic", "Off", "Trilinear (PS2)", "Trilinear (Forced)"}, null, false), "video", "Automatic"));
		list.add(cat(def("armsx2_mipmapping", "Hardware Mipmapping", null, offOn, null, false), "video", "enabled"));
		list.add(cat(def("armsx2_fxaa", "FXAA", "Cheap post-process anti-aliasing.", onOff, null, false), "video", "disabled"));
		list.add(cat(def("armsx2_texture_filtering", "Texture Filtering",
				"Bilinear (PS2) filters as the game requests. Forced filters everything, which smooths textures but can blur 2D elements; the sprite-excluding variant protects UI sprites.",
				new String[]{"Nearest", "Bilinear (Forced)", "Bilinear (PS2)", "Bilinear (Forced excluding sprites)"}, null, false),
				"video", "Bilinear (PS2)"));
		list.add(cat(def("armsx2_anisotropic_filtering", "Anisotropic Filtering",
				"Sharpens textures viewed at an angle. Cheap on the GPU, but can cause artifacts in games that rely on point sampling.",
				new String[]{"0", "2", "4", "8", "16"}, new String[]{"disabled", "2x", "4x", "8x", "16x"}, false), "video", "0"));
		list.add(cat(def("armsx2_ee_cycle_rate", "EE Cycle Rate",
				"Underclocks or overclocks the emulated Emotion Engine. Below 100% speeds up emulation but can cause stutter or breakage; above 100% can smooth out games with internal slowdown.",
				new String[]{"50%", "60%", "75%", "100%", "130%", "180%", "300%"},
				new String[]{"50%", "60%", "75%", "100% (default)", "130%", "180%", "300%"}, false), "performance", "100%"));
		list.add(cat(def("armsx2_ee_cycle_skip", "EE Cycle Skip",
				"Makes the emulated EE skip cycles. Helps games with obvious VU-driven slowdown; can cause false FPS readings and breakage.",
				new String[]{"disabled", "mild", "moderate", "maximum"}, null, false), "performance", "disabled"));
		list.add(cat(def("armsx2_hw_download_mode", "Hardware Download Mode",
				"How GS-to-EE readbacks are handled. Accurate is correct but expensive on mobile GPUs; Disable Readbacks skips the data copy, Unsynchronized doesn't wait for the GPU, Disabled ignores the transfer entirely. Anything but Accurate can break effects that read the framebuffer.",
				new String[]{"Accurate", "Disable Readbacks", "Unsynchronized", "Disabled"}, null, false), "performance", "Accurate"));
		list.add(cat(def("armsx2_mtvu", "MTVU (Multi-Threaded VU1)",
				"Runs VU1 on its own thread. Large speedup on multi-core CPUs; a small number of games hang with it.",
				offOn, null, true), "performance", "enabled"));
		list.add(cat(def("armsx2_instant_vu1", "Instant VU1",
				"Runs VU1 programs to completion instantly instead of interleaving with the EE. Fast and safe for most games.",
				offOn, null, false), "performance", "enabled"));
		list.add(cat(def("armsx2_fast_boot", "Fast Boot", "Skips the BIOS boot animation.", offOn, null, false),
				"system", "enabled"));
		list.add(cat(def("armsx2_cheats", "Enable Cheats",
				"Loads .pnach cheat files from <system>/pcsx2/cheats for the running game.", onOff, null, false),
				"system", "disabled"));
		defs = list;
		categories = new ArrayList<>();
		categories.add(category("video", "Video", "Rendering, scaling and display options."));
		categories.add(category("performance", "Performance", "Speed hacks trading accuracy for framerate."));
		categories.add(category("system", "System", "Boot behaviour."));
		probedStamp = "builtin";
		probedLanguage = language();
	}

	private static Def cat(Def d, String category, String def) {
		d.category = category;
		d.def = def;
		return d;
	}

	private static Category category(String key, String title, String info) {
		Category c = new Category();
		c.key = key;
		c.title = title;
		c.info = info;
		return c;
	}

	private static Def def(String key, String title, String info, String[] values, String[] labels, boolean restart) {
		Def d = new Def();
		d.key = key;
		d.title = title;
		d.info = info;
		d.values = values;
		d.labels = labels;
		return d;
	}

	public static int countInfo(CoreOptions o) {
		int n = 0;
		for (Def d : o.defs) if (d.info != null && !d.info.isEmpty()) n++;
		return n;
	}
}
