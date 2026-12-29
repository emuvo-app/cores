/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.armsx2;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import app.emuvo.common.EngineDirs;

/**
 * What the ARMSX2 libretro core needs before a game starts: its resources in
 * &lt;system&gt;/pcsx2/resources, Emuvo's settings file &lt;system&gt;/pcsx2/inis/emuvo.ini (read by
 * the core on top of its own settings, tools/cores/armsx2/armsx2-libretro-mb.patch) and the core
 * options. Background thread.
 */
final class MbArmsx2Setup {
	/** the core's resources in the module's assets (tools/cores/build-cores.sh, place-cores.sh) */
	private static final String ASSETS = "armsx2/resources";
	/** the Turnip driver in the module's assets (tools/ps2front/build-ps2front.sh, the CI pipeline) */
	private static final String TURNIP = "armsx2/turnip";
	private static final String MARKER = ".mb-install";
	/** A PS2 BIOS ROM is 4 MB; smaller files in the folder are the engine's .nvm / .mec. */
	private static final long BIOS_MIN_BYTES = 1024 * 1024;

	private MbArmsx2Setup() {
	}

	// ------------------------------------------------------------------ resources

	/**
	 * Shaders, fonts, the game database and patches.zip go to &lt;system&gt;/pcsx2/resources, where the
	 * core reads them (EmuFolders::Resources = AppRoot/resources), again only after an update of the
	 * module (the marker names the ARMSX2 commit and the install).
	 */
	static void prepareResources(Context c, File appRoot) throws IOException {
		AssetManager am = c.getAssets();
		String commit = readAsset(am, ASSETS + "/.armsx2-commit");
		long installed = 0;
		try {
			installed = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
		} catch (PackageManager.NameNotFoundException ignored) {
		}
		String want = commit.trim() + " " + installed;
		File dest = new File(appRoot, "resources");
		File marker = new File(dest, MARKER);
		if (want.equals(readFile(marker))) return;
		long start = android.os.SystemClock.uptimeMillis();
		int n = copyAssets(am, ASSETS, dest);
		writeFile(marker, want);
		MbArmsx2Activity.log("ps2 core resources " + n + " files in "
				+ (android.os.SystemClock.uptimeMillis() - start) + " ms");
	}

	/**
	 * The open Turnip driver for Adreno phones (tools/ps2front/turnip) and its two hook libraries, copied
	 * into the app's private storage: a driver is opened by path, and Emuvo's libraries stay inside the
	 * APK. Whether it is used is the frontend's decision (mbps2.cpp). Null: not in this build, no 64-bit
	 * Android 10, or no space.
	 */
	private static File prepareTurnip(Context c) {
		if (android.os.Build.VERSION.SDK_INT < 29) return null;
		try {
			String want = readAsset(c.getAssets(), TURNIP + "/version").trim();
			if (want.isEmpty()) return null;
			File dir = new File(c.getNoBackupFilesDir(), "ps2-turnip");
			File marker = new File(dir, "version");
			if (want.equals(readFile(marker))) return dir;
			//noinspection ResultOfMethodCallIgnored
			new File(dir, "tries").delete(); // another driver: judged anew
			//noinspection ResultOfMethodCallIgnored
			marker.delete();
			for (String f : new String[]{"libhook_impl.so", "libmain_hook.so", "libvulkan_freedreno.so"}) {
				copyAssets(c.getAssets(), TURNIP + "/" + f, new File(dir, f));
			}
			writeFile(marker, want);
			return dir;
		} catch (IOException e) {
			MbArmsx2Activity.log("ps2 turnip: " + e.getMessage());
			return null;
		}
	}

	private static int copyAssets(AssetManager am, String path, File dest) throws IOException {
		String[] list = am.list(path);
		if (list == null || list.length == 0) {
			// a file (asset folders always list something)
			//noinspection ResultOfMethodCallIgnored
			dest.getParentFile().mkdirs();
			File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
			try (InputStream in = am.open(path); OutputStream out = new FileOutputStream(tmp)) {
				byte[] buf = new byte[65536];
				int r;
				while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
			}
			if (!tmp.renameTo(dest)) {
				//noinspection ResultOfMethodCallIgnored
				dest.delete();
				if (!tmp.renameTo(dest)) throw new IOException("cannot write " + dest);
			}
			return 1;
		}
		//noinspection ResultOfMethodCallIgnored
		dest.mkdirs();
		int n = 0;
		for (String name : list) n += copyAssets(am, path + "/" + name, new File(dest, name));
		return n;
	}

	// ------------------------------------------------------------------ settings

	/**
	 * Emuvo's values for the core, written before each start: the settings ARMSX2's own app
	 * starts with (assets/armsx2-defaults.ini), where the memory cards and the core's own save
	 * states go (the Emuvo data folder, FolderSync area "ps2", as before), the user's BIOS, no
	 * RetroAchievements, no text over the game.
	 */
	static void writeSettings(Context c, File appRoot, File dataDir, File biosDir) throws IOException {
		File inis = new File(appRoot, "inis");
		//noinspection ResultOfMethodCallIgnored
		inis.mkdirs();
		// ARMSX2's own app defaults first (speed and accuracy settings, module asset), then Emuvo's
		StringBuilder b = new StringBuilder(readAsset(c.getAssets(), "armsx2-defaults.ini"));
		b.append("\n[Folders]\n");
		b.append("Bios = ").append(biosDir.getAbsolutePath()).append('\n');
		b.append("MemoryCards = ").append(new File(dataDir, "memcards").getAbsolutePath()).append('\n');
		b.append("Savestates = ").append(new File(dataDir, "sstates").getAbsolutePath()).append('\n');
		b.append("\n[Achievements]\nEnabled = false\n");
		File bios = pickBios(biosDir);
		if (bios != null) {
			b.append("\n[Filenames]\nBIOS = ").append(bios.getName()).append('\n');
			MbArmsx2Activity.log("ps2 core bios " + bios.getName());
		}
		writeFile(new File(inis, "emuvo.ini"), b.toString());
	}

	/**
	 * Core options (key, value pairs): Emuvo's defaults (Vulkan, native resolution: the speed of
	 * the phone first), then the user's settings (key, value pairs from the library: Settings →
	 * PlayStation 2 and the game's own). The renderer stays Vulkan: Emuvo's frontend presents
	 * only Vulkan.
	 */
	static String[] options(Context c, String[] user) {
		java.util.LinkedHashMap<String, String> o = new java.util.LinkedHashMap<>();
		o.put("armsx2_renderer", "Vulkan");
		o.put("armsx2_upscale", "1x");
		o.put("armsx2_fast_boot", "enabled");
		o.put("armsx2_show_fps", "disabled");
		if (user != null) {
			for (int i = 0; i + 1 < user.length; i += 2) {
				if (user[i] == null || user[i + 1] == null || user[i].equals("armsx2_renderer") || user[i].equals("armsx2_show_fps")) continue;
				if (user[i].equals("armsx2_mtvu")) {
					// ARMSX2 3.1: a choice of three; on is what the core decides by itself, off stays off
					o.put("armsx2_vu1_thread", user[i + 1].equals("disabled") ? "off" : "auto");
					continue;
				}
				o.put(user[i], user[i + 1]);
			}
		}
		File turnip = prepareTurnip(c);
		if (turnip != null) o.put("mb_turnip_dir", turnip.getAbsolutePath()); // for Emuvo's frontend, not the core
		String[] out = new String[o.size() * 2];
		int n = 0;
		for (java.util.Map.Entry<String, String> e : o.entrySet()) {
			out[n++] = e.getKey();
			out[n++] = e.getValue();
		}
		return out;
	}

	static File pickBios(File dir) {
		// archives (a BIOS kept as .zip) are not ROMs: Armsx2Engine.biosPresent unpacks them
		File[] files = dir.listFiles(f -> f.isFile() && !f.getName().startsWith(".")
				&& !EngineDirs.isArchive(f) && f.length() >= BIOS_MIN_BYTES);
		if (files == null || files.length == 0) return null;
		File best = files[0];
		for (File f : files) {
			// a 4 MB ROM first, then the alphabetically first name (stable between launches)
			boolean fFour = f.length() == 4L * 1024 * 1024, bFour = best.length() == 4L * 1024 * 1024;
			if (fFour != bFour ? fFour : f.getName().compareTo(best.getName()) < 0) best = f;
		}
		return best;
	}

	// ------------------------------------------------------------------ small files

	private static String readAsset(AssetManager am, String path) {
		try (InputStream in = am.open(path)) {
			return new String(readAll(in), StandardCharsets.UTF_8);
		} catch (IOException e) {
			return "";
		}
	}

	private static String readFile(File f) {
		if (!f.isFile()) return null;
		try (InputStream in = new FileInputStream(f)) {
			return new String(readAll(in), StandardCharsets.UTF_8);
		} catch (IOException e) {
			return null;
		}
	}

	private static byte[] readAll(InputStream in) throws IOException {
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		byte[] buf = new byte[4096];
		int n;
		while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
		return out.toByteArray();
	}

	private static void writeFile(File f, String s) throws IOException {
		try (OutputStream out = new FileOutputStream(f)) {
			out.write(s.getBytes(StandardCharsets.UTF_8));
		}
	}
}
