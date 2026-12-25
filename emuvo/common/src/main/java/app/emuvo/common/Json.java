/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * JSON files with Android's own org.json (part of the platform), so the game processes read and
 * write the settings without a JSON library (Gson ran there before; see docs/licences.md).
 */
public final class Json {
	private Json() {
	}

	/** The file's object; null when it is empty or holds JSON null. */
	public static JSONObject read(File f) throws IOException, JSONException {
		String text = readText(f).trim();
		if (text.isEmpty() || text.equals("null")) return null;
		return new JSONObject(text);
	}

	/** The file's object, or null (missing, empty, broken). */
	public static JSONObject readOrNull(File f) {
		try {
			return f != null && f.isFile() ? read(f) : null;
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * (C-006, settings) The whole text is made first, then written beside the file, synced and
	 * renamed over it (SharedFile.writeAtomic): a crash, a full disk or a failed toString() leaves the
	 * old settings whole instead of an empty / cut-off file that reads as "no settings".
	 */
	public static void write(File f, JSONObject o) throws IOException {
		String text = o.toString();
		if (text == null) throw new IOException("json " + f.getName());
		SharedFile.writeAtomic(f, text.getBytes(StandardCharsets.UTF_8));
	}

	static String readText(File f) throws IOException {
		try (InputStream in = new FileInputStream(f)) {
			ByteArrayOutputStream b = new ByteArrayOutputStream();
			byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
			return b.toString("UTF-8");
		}
	}

	/** A float as Gson wrote it (1.1, not 1.100000023841858). */
	public static double num(float x) {
		return Double.parseDouble(Float.toString(x));
	}

	public static Integer optInteger(JSONObject o, String k) {
		if (!o.has(k) || o.isNull(k)) return null;
		Object v = o.opt(k);
		return v instanceof Number ? ((Number) v).intValue() : null;
	}

	/** A number array; null when missing, JSON null or not an array. */
	public static float[] optFloats(JSONObject o, String k) {
		JSONArray a = o.optJSONArray(k);
		if (a == null) return null;
		float[] r = new float[a.length()];
		for (int i = 0; i < r.length; i++) r[i] = (float) a.optDouble(i, 0);
		return r;
	}

	public static JSONArray floats(float[] v) throws JSONException {
		JSONArray a = new JSONArray();
		for (float x : v) a.put(num(x));
		return a;
	}
}
