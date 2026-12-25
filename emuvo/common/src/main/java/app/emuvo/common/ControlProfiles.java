/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * FEATURE-29: profiles of the control settings, made from the settings that already exist (nothing
 * is moved or converted: a profile is a copy of them, and applying one writes them back).
 * <ul>
 * <li>Console profile: the on-screen layouts with their schemes (portrait and landscape), Turbo /
 * Macro / Hotkeys, the console's vibration and camera options, the gamepads' buttons for it, its
 * Console Skin, the gamepads' stick settings, the vibration settings, the console's graphics.</li>
 * <li>Game profile: the game's own settings file (layout, players, graphics, emulator options), its
 * Turbo / Macro / Hotkeys, its gamepad buttons and skin.</li>
 * <li>Gamepad profile: one gamepad's buttons on every console and its stick settings.</li>
 * </ul>
 * Applying keeps a copy of the settings being replaced as a profile of its own ("Before …") first.
 * Emulator-specific values (a game's emulator options) are applied only to the same engine.
 * Export / import: one JSON file ("emuvo-controls" v1); import checks the format, every part and
 * its size, and never replaces a profile without the user's yes. A profile holds no passwords,
 * tokens, personal data or saves: only the parts named here are ever read.
 */
public final class ControlProfiles {
	private static final String TAG = "ControlProfiles";
	public static final String FORMAT = "emuvo-controls";
	public static final int VERSION = 1;
	public static final int MAX_BYTES = 1 << 20;
	public static final String PLATFORM = "platform", GAME = "game", GAMEPAD = "gamepad";
	private static final String[] PARTS = {"layout", "plus", "options", "bindings", "skin", "tuning", "haptics", "graphics", "game"};

	/** Where the settings of one apply / capture are (null fields: not this scope). */
	public static final class Target {
		public Platform platform;
		/** a game's settings file (files/retro/settings/&lt;id&gt;.json) and its ids */
		public File gameFile;
		public String gameId, gameTitle, bindingScope;
		/** a gamepad: its button-profile key and its stick-settings key */
		public String padProfileKey, padDeviceKey, padName;
	}

	public static final class Info {
		public String id, name, scope, platform, gameId, gameTitle, padName, engine;
		public long created;
		public File file;
	}

	private ControlProfiles() {
	}

	public static File dir(Context c) {
		return new File(c.getFilesDir(), "retro/profiles");
	}

	private static File settingsDir(Context c) {
		return new File(c.getFilesDir(), "retro/settings");
	}

	private static File inputDir(Context c) {
		return new File(c.getFilesDir(), "retro/input");
	}

	// ------------------------------------------------------------------ list, rename, copy, delete

	public static List<Info> list(Context c) {
		List<Info> out = new ArrayList<>();
		File[] fs = dir(c).listFiles((d, n) -> n.endsWith(".json") && !n.startsWith("."));
		if (fs == null) return out;
		for (File f : fs) {
			JSONObject o = Json.readOrNull(f);
			if (o == null || validate(o) != null) continue;
			Info i = info(o);
			i.file = f;
			out.add(i);
		}
		java.util.Collections.sort(out, (a, b) -> Long.compare(b.created, a.created));
		return out;
	}

	private static Info info(JSONObject o) {
		Info i = new Info();
		i.id = o.optString("id");
		i.name = o.optString("name");
		i.scope = o.optString("scope");
		i.platform = o.optString("platform", null);
		i.gameId = o.optString("gameId", null);
		i.gameTitle = o.optString("gameTitle", null);
		i.padName = o.optString("padName", null);
		i.engine = o.optString("engine", null);
		i.created = o.optLong("created");
		return i;
	}

	public static Info find(Context c, String id) {
		for (Info i : list(c)) if (i.id.equals(id)) return i;
		return null;
	}

	public static Info findByName(Context c, String name) {
		for (Info i : list(c)) if (i.name.equalsIgnoreCase(name.trim())) return i;
		return null;
	}

	public static boolean rename(Context c, String id, String name) {
		Info i = find(c, id);
		if (i == null || cleanName(name).isEmpty()) return false;
		try {
			JSONObject o = Json.read(i.file);
			o.put("name", cleanName(name));
			SharedFile.writeAtomic(i.file, o.toString().getBytes(StandardCharsets.UTF_8));
			log("profile renamed " + id + " " + cleanName(name));
			return true;
		} catch (Exception e) {
			Log.w(TAG, "rename", e);
			return false;
		}
	}

	public static Info copy(Context c, String id, String name) {
		Info i = find(c, id);
		if (i == null) return null;
		try {
			JSONObject o = Json.read(i.file);
			o.put("id", UUID.randomUUID().toString());
			o.put("name", cleanName(name));
			o.put("created", System.currentTimeMillis());
			Info n = store(c, o);
			log("profile copied " + id + " -> " + n.id);
			return n;
		} catch (Exception e) {
			Log.w(TAG, "copy", e);
			return null;
		}
	}

	public static boolean delete(Context c, String id) {
		Info i = find(c, id);
		boolean ok = i != null && i.file.delete();
		log("profile deleted " + id + " " + ok);
		return ok;
	}

	static String cleanName(String n) {
		if (n == null) return "";
		n = n.replaceAll("[\\p{Cntrl}]", " ").trim();
		return n.length() > 40 ? n.substring(0, 40) : n;
	}

	private static Info store(Context c, JSONObject o) throws IOException {
		File d = dir(c);
		if (!d.isDirectory() && !d.mkdirs()) throw new IOException("no folder");
		File f = new File(d, o.optString("id") + ".json");
		SharedFile.writeAtomic(f, o.toString().getBytes(StandardCharsets.UTF_8));
		Info i = info(o);
		i.file = f;
		return i;
	}

	// ------------------------------------------------------------------ capture

	/** A new profile from the settings now. */
	public static Info capture(Context c, String name, String scope, Target t) throws Exception {
		JSONObject parts = new JSONObject();
		Platform p = t.platform;
		switch (scope) {
			case PLATFORM: {
				putFile(parts, "layout", RetroSettings.platformLayoutFile(settingsDir(c), p));
				putFile(parts, "plus", PadPlus.Config.generalFile(settingsDir(c), p));
				putFile(parts, "options", new File(inputDir(c), "options_" + p.id + ".json"));
				parts.put("bindings", bindings(c, GamepadBindings.generalScope(p) + "__", null));
				if (BuildConfig.SKINS) parts.put("skin", keysWithPrefix(Json.readOrNull(SkinStore.file(c)), "p:" + p.id + ":")); // FP07 §9
				parts.put("tuning", PadTuning.all(c));
				parts.put("haptics", prefs(c.getSharedPreferences("mb_haptics", Context.MODE_PRIVATE), null));
				parts.put("graphics", prefs(c.getSharedPreferences("mb_graphics", Context.MODE_PRIVATE), "." + p.id));
				break;
			}
			case GAME: {
				if (t.gameFile == null || t.gameId == null) throw new IllegalArgumentException("no game");
				putFile(parts, "game", t.gameFile);
				putFile(parts, "plus", PadPlus.Config.gameFile(t.gameFile));
				if (t.bindingScope != null) parts.put("bindings", bindings(c, t.bindingScope + "__", null));
				if (BuildConfig.SKINS) parts.put("skin", keysWithPrefix(Json.readOrNull(SkinStore.file(c)), "g:" + t.gameId + ":"));
				break;
			}
			case GAMEPAD: {
				if (t.padProfileKey == null) throw new IllegalArgumentException("no gamepad");
				parts.put("bindings", bindings(c, null, "__" + t.padProfileKey + ".json"));
				JSONObject tu = new JSONObject();
				JSONObject all = PadTuning.all(c);
				if (t.padDeviceKey != null && all.has(t.padDeviceKey)) tu.put(t.padDeviceKey, all.get(t.padDeviceKey));
				parts.put("tuning", tu);
				break;
			}
			default:
				throw new IllegalArgumentException(scope);
		}
		JSONObject o = new JSONObject();
		o.put("format", FORMAT);
		o.put("version", VERSION);
		o.put("id", UUID.randomUUID().toString());
		o.put("name", cleanName(name));
		o.put("created", System.currentTimeMillis());
		o.put("scope", scope);
		if (p != null) {
			o.put("platform", p.id);
			o.put("engine", HotkeyCaps.engineOf(p));
		}
		if (GAME.equals(scope)) {
			o.put("gameId", t.gameId);
			if (t.gameTitle != null) o.put("gameTitle", cleanName(t.gameTitle));
		}
		if (GAMEPAD.equals(scope) && t.padName != null) o.put("padName", cleanName(t.padName));
		o.put("parts", parts);
		Info i = store(c, o);
		log("profile created " + i.id + " " + scope + " " + (p != null ? p.id : "") + " parts=" + parts.length() + " \"" + i.name + "\"");
		return i;
	}

	private static void putFile(JSONObject parts, String key, File f) throws org.json.JSONException {
		JSONObject o = f != null && f.isFile() ? Json.readOrNull(f) : null;
		parts.put(key, o != null ? o : JSONObject.NULL);
	}

	/** binding files whose name starts with [prefix] (or ends with [suffix]): name → content */
	private static JSONObject bindings(Context c, String prefix, String suffix) throws org.json.JSONException {
		JSONObject out = new JSONObject();
		File[] fs = inputDir(c).listFiles((d, n) -> n.endsWith(".json") && !n.startsWith("_") && !n.startsWith(".")
				&& !n.startsWith("options_") && (prefix == null || n.startsWith(prefix)) && (suffix == null || n.endsWith(suffix)));
		if (fs == null) return out;
		for (File f : fs) {
			JSONObject o = Json.readOrNull(f);
			if (o != null) out.put(f.getName(), o);
		}
		return out;
	}

	private static JSONObject keysWithPrefix(JSONObject o, String prefix) throws org.json.JSONException {
		JSONObject out = new JSONObject();
		if (o == null) return out;
		for (Iterator<String> it = o.keys(); it.hasNext(); ) {
			String k = it.next();
			if (k.startsWith(prefix)) out.put(k, o.get(k));
		}
		return out;
	}

	/** preferences as {"key": {"t": "b|i|l|f|s", "v": value}} (the type kept: a long stays a long) */
	private static JSONObject prefs(SharedPreferences sp, String suffix) throws org.json.JSONException {
		JSONObject out = new JSONObject();
		for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
			if (suffix != null && !e.getKey().endsWith(suffix)) continue;
			Object v = e.getValue();
			String t = v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l" : v instanceof Float ? "f" : v instanceof String ? "s" : null;
			if (t == null) continue;
			out.put(e.getKey(), new JSONObject().put("t", t).put("v", v instanceof Float ? Json.num((Float) v) : v));
		}
		return out;
	}

	// ------------------------------------------------------------------ check

	/** null when the profile can be used here, else the reason ("format", "version", "platform", "part …"). */
	public static String validate(JSONObject o) {
		if (o == null || !FORMAT.equals(o.optString("format"))) return "format";
		if (o.optInt("version", -1) != VERSION) return "version";
		if (o.optString("id").isEmpty() || !o.optString("id").matches("[A-Za-z0-9-]{8,64}")) return "id";
		if (cleanName(o.optString("name")).isEmpty()) return "name";
		String scope = o.optString("scope");
		if (!PLATFORM.equals(scope) && !GAME.equals(scope) && !GAMEPAD.equals(scope)) return "scope";
		if (!GAMEPAD.equals(scope)) {
			Platform p = Platform.byId(o.optString("platform"));
			if (p == null || !p.isEnabledInThisBuild()) return "platform";
		}
		JSONObject parts = o.optJSONObject("parts");
		if (parts == null) return "parts";
		for (Iterator<String> it = parts.keys(); it.hasNext(); ) {
			String k = it.next();
			boolean known = false;
			for (String x : PARTS) if (x.equals(k)) known = true;
			if (!known) return "part " + k;
			Object v = parts.opt(k);
			if (v != JSONObject.NULL && !(v instanceof JSONObject)) return "part " + k;
			if ("bindings".equals(k) && v instanceof JSONObject) {
				for (Iterator<String> b = ((JSONObject) v).keys(); b.hasNext(); ) {
					String n = b.next();
					// only binding files of this app's own names: never a path
					if (!n.matches("[pg]_[A-Za-z0-9._-]+__[A-Za-z0-9:._-]+\\.json") || n.contains("..")) return "part bindings";
					if (!(((JSONObject) v).opt(n) instanceof JSONObject)) return "part bindings";
				}
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ export / import

	public static void export(Context c, String id, OutputStream out) throws IOException {
		Info i = find(c, id);
		if (i == null) throw new IOException("no profile");
		out.write(SharedFile.read(i.file));
		out.flush();
		log("profile exported " + id);
	}

	public static final class Imported {
		/** null = stored; else the reason it was refused */
		public String error;
		/** a profile of the same id or name is here: the import waits for the user's choice */
		public Info existing;
		public JSONObject profile;
		public Info stored;
	}

	/** Reads and checks a file; stores it only when nothing of the same id or name is here. */
	public static Imported read(Context c, InputStream in) {
		Imported r = read0(c, in);
		log("profile import " + (r.error != null ? "refused " + r.error : r.existing != null ? "same as " + r.existing.id : "stored " + r.stored.id));
		return r;
	}

	private static Imported read0(Context c, InputStream in) {
		Imported r = new Imported();
		try {
			ByteArrayOutputStream b = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) > 0) {
				b.write(buf, 0, n);
				if (b.size() > MAX_BYTES) {
					r.error = "size";
					return r;
				}
			}
			JSONObject o;
			try {
				o = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8));
			} catch (Exception e) {
				r.error = "format";
				return r;
			}
			String bad = validate(o);
			if (bad != null) {
				r.error = bad;
				return r;
			}
			r.profile = o;
			Info same = find(c, o.optString("id"));
			if (same == null) same = findByName(c, o.optString("name"));
			if (same != null) {
				r.existing = same;
				return r;
			}
			r.stored = store(c, o);
		} catch (IOException e) {
			r.error = "read";
		}
		return r;
	}

	/** After the user's choice on a profile already here: replace it, or keep both (the new one renamed). */
	public static Info resolve(Context c, Imported r, boolean replace) throws Exception {
		JSONObject o = r.profile;
		if (replace) {
			o.put("id", r.existing.id);
			o.put("name", r.existing.name);
		} else {
			o.put("id", UUID.randomUUID().toString());
			String base = o.optString("name");
			String name = base;
			for (int k = 2; findByName(c, name) != null; k++) name = base + " (" + k + ")";
			o.put("name", cleanName(name));
		}
		Info i = store(c, o);
		log("profile import " + (replace ? "replaced " : "kept both ") + i.id);
		return i;
	}

	// ------------------------------------------------------------------ apply

	/** Applies a profile to the target; returns the parts left out (another engine…), after keeping a copy of what it replaces. */
	public static List<String> apply(Context c, String id, Target t) throws Exception {
		Info i = find(c, id);
		if (i == null) throw new IOException("no profile");
		JSONObject o = Json.read(i.file);
		JSONObject parts = o.getJSONObject("parts");
		List<String> skipped = new ArrayList<>();
		String scope = o.getString("scope");
		Platform pp = Platform.byId(o.optString("platform"));
		if (!GAMEPAD.equals(scope) && (t.platform == null || pp != t.platform)) throw new IllegalArgumentException("platform");
		// what is there now, as a profile of its own (the user can go back)
		capture(c, "← " + i.name, scope, t);
		Platform p = t.platform;
		switch (scope) {
			case PLATFORM:
				writeFile(parts, "layout", RetroSettings.platformLayoutFile(settingsDir(c), p));
				writeFile(parts, "plus", PadPlus.Config.generalFile(settingsDir(c), p));
				writeFile(parts, "options", new File(inputDir(c), "options_" + p.id + ".json"));
				writeBindings(c, parts.optJSONObject("bindings"), GamepadBindings.generalScope(p) + "__", null);
				if (BuildConfig.SKINS) writeKeys(SkinStore.file(c), parts.optJSONObject("skin"), "p:" + p.id + ":");
				writeKeys(PadTuning.file(c), parts.optJSONObject("tuning"), null);
				{
					// FP06 §2: the global «Вибрация» switch is the owner's, above every profile: a profile never turns it back on
					SharedPreferences hp = c.getSharedPreferences("mb_haptics", Context.MODE_PRIVATE);
					// (SET-005) never chosen = off, as Haptics reads it: with «true» here a profile turned vibration on by itself
					boolean master = hp.getBoolean("master", false);
					writePrefs(hp, parts.optJSONObject("haptics"), null);
					hp.edit().putBoolean("master", master).commit();
				}
				writePrefs(c.getSharedPreferences("mb_graphics", Context.MODE_PRIVATE), parts.optJSONObject("graphics"), "." + p.id);
				Haptics.refresh(c);
				break;
			case GAME: {
				if (t.gameFile == null) throw new IllegalArgumentException("no game");
				JSONObject g = parts.optJSONObject("game");
				if (g != null) {
					// a game's emulator options belong to its engine: kept only for the same one
					if (!HotkeyCaps.engineOf(p).equals(o.optString("engine")) && g.has("coreOptions")) {
						g.remove("coreOptions");
						skipped.add("coreOptions");
					}
					SharedFile.writeAtomic(t.gameFile, g.toString().getBytes(StandardCharsets.UTF_8));
				}
				writeFile(parts, "plus", PadPlus.Config.gameFile(t.gameFile));
				if (t.bindingScope != null) {
					// the profile's game buttons onto this game's scope (the profile may come from another game)
					JSONObject b = parts.optJSONObject("bindings"), moved = new JSONObject();
					if (b != null) for (Iterator<String> it = b.keys(); it.hasNext(); ) {
						String n = it.next();
						int at = n.indexOf("__");
						if (at > 0) moved.put(t.bindingScope + n.substring(at), b.get(n));
					}
					writeBindings(c, moved, t.bindingScope + "__", null);
				}
				JSONObject sk = parts.optJSONObject("skin"), ms = new JSONObject();
				if (sk != null && t.gameId != null) for (Iterator<String> it = sk.keys(); it.hasNext(); ) {
					String k = it.next();
					ms.put("g:" + t.gameId + k.substring(k.lastIndexOf(':')), sk.get(k));
				}
				if (BuildConfig.SKINS && t.gameId != null) writeKeys(SkinStore.file(c), ms, "g:" + t.gameId + ":");
				break;
			}
			case GAMEPAD: {
				JSONObject b = parts.optJSONObject("bindings"), moved = new JSONObject();
				if (t.padProfileKey != null && b != null) for (Iterator<String> it = b.keys(); it.hasNext(); ) {
					String n = it.next();
					int at = n.indexOf("__");
					if (at > 0) moved.put(n.substring(0, at) + "__" + t.padProfileKey + ".json", b.get(n));
				}
				if (t.padProfileKey != null) writeBindings(c, moved, null, "__" + t.padProfileKey + ".json");
				JSONObject tu = parts.optJSONObject("tuning");
				if (tu != null && t.padDeviceKey != null && tu.length() > 0) {
					JSONObject one = new JSONObject();
					one.put(t.padDeviceKey, tu.get(tu.keys().next()));
					writeKeys(PadTuning.file(c), one, t.padDeviceKey);
				}
				break;
			}
			default:
				throw new IllegalArgumentException(scope);
		}
		log("profile applied " + id + " " + scope + " " + (p != null ? p.id : "") + " skipped=" + skipped);
		return skipped;
	}

	private static void writeFile(JSONObject parts, String key, File f) throws IOException {
		if (!parts.has(key)) return;
		Object v = parts.opt(key);
		if (v instanceof JSONObject) {
			File d = f.getParentFile();
			if (d != null && !d.isDirectory()) //noinspection ResultOfMethodCallIgnored
				d.mkdirs();
			SharedFile.writeAtomic(f, v.toString().getBytes(StandardCharsets.UTF_8));
		} else if (f.isFile()) {
			// the profile had none: the setting goes back to the default
			//noinspection ResultOfMethodCallIgnored
			f.delete();
		}
	}

	/** The binding files of the scope are replaced by the profile's. */
	private static void writeBindings(Context c, JSONObject b, String prefix, String suffix) throws Exception {
		if (b == null) return;
		File d = inputDir(c);
		if (!d.isDirectory()) //noinspection ResultOfMethodCallIgnored
			d.mkdirs();
		File[] old = d.listFiles((x, n) -> n.endsWith(".json") && !n.startsWith("_") && !n.startsWith(".") && !n.startsWith("options_")
				&& (prefix == null || n.startsWith(prefix)) && (suffix == null || n.endsWith(suffix)));
		if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
			f.delete();
		for (Iterator<String> it = b.keys(); it.hasNext(); ) {
			String n = it.next();
			if (!n.matches("[pg]_[A-Za-z0-9._-]+__[A-Za-z0-9:._-]+\\.json") || n.contains("..")) continue;
			SharedFile.writeAtomic(new File(d, n), b.getJSONObject(n).toString().getBytes(StandardCharsets.UTF_8));
		}
	}

	/** Keys of a shared JSON file: those starting with [prefix] (all when null) replaced by the profile's. */
	private static void writeKeys(File f, JSONObject values, String prefix) throws IOException {
		if (values == null) return;
		SharedFile.updateJson(f, o -> {
			List<String> drop = new ArrayList<>();
			for (Iterator<String> it = o.keys(); it.hasNext(); ) {
				String k = it.next();
				if (prefix == null || k.startsWith(prefix)) drop.add(k);
			}
			for (String k : drop) o.remove(k);
			for (Iterator<String> it = values.keys(); it.hasNext(); ) {
				String k = it.next();
				o.put(k, values.get(k));
			}
			return true;
		});
	}

	private static void writePrefs(SharedPreferences sp, JSONObject values, String suffix) {
		if (values == null) return;
		SharedPreferences.Editor e = sp.edit();
		for (String k : sp.getAll().keySet()) if (suffix == null || k.endsWith(suffix)) e.remove(k);
		for (Iterator<String> it = values.keys(); it.hasNext(); ) {
			String k = it.next();
			if (suffix != null && !k.endsWith(suffix)) continue;
			JSONObject tv = values.optJSONObject(k);
			if (tv == null) continue;
			switch (tv.optString("t")) {
				case "b": e.putBoolean(k, tv.optBoolean("v")); break;
				case "i": e.putInt(k, tv.optInt("v")); break;
				case "l": e.putLong(k, tv.optLong("v")); break;
				case "f": e.putFloat(k, (float) tv.optDouble("v")); break;
				case "s": e.putString(k, tv.optString("v")); break;
				default: break;
			}
		}
		e.apply();
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", s);
	}

}
