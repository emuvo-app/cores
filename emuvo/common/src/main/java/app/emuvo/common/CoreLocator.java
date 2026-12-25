/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Finds the libretro core library for a platform: extracted in nativeLibraryDir, or stored
 * uncompressed inside the base APK or an installed feature-module split (loaded with the
 * "apk!/lib/abi/name.so" syntax supported by the Android dynamic linker).
 */
public final class CoreLocator {
	/** the process's own ABI: a 32-bit device (owner's TV 2026-12-16) looks in lib/armeabi-v7a */
	private static final String ABI = Platform.ABI64 ? "arm64-v8a" : "armeabi-v7a";

	private CoreLocator() {
	}

	public static String find(Context context, Platform platform) {
		return find(context, platform.coreLibrary());
	}

	/** @param name file name, e.g. "libppsspp_libretro_android.so" */
	public static String find(Context context, String name) {
		// 1. The class loader knows every native library directory, including the ones that
		//    SplitCompat adds for modules installed on demand (and bundletool --local-testing).
		ClassLoader cl = context.getClassLoader();
		if (cl instanceof dalvik.system.BaseDexClassLoader) {
			String libName = name.substring(3, name.length() - 3); // strip "lib" and ".so"
			String path = ((dalvik.system.BaseDexClassLoader) cl).findLibrary(libName);
			if (path != null) return path;
		}
		ApplicationInfo ai;
		try {
			// fresh info: splits installed while the app is running are listed here
			ai = context.getPackageManager().getApplicationInfo(context.getPackageName(), 0);
		} catch (PackageManager.NameNotFoundException e) {
			ai = context.getApplicationInfo();
		}
		File extracted = new File(ai.nativeLibraryDir, name);
		if (extracted.isFile()) return extracted.getAbsolutePath();
		List<String> apks = new ArrayList<>();
		apks.add(ai.sourceDir);
		if (ai.splitSourceDirs != null) {
			for (String s : ai.splitSourceDirs) apks.add(s);
		}
		String entryName = "lib/" + ABI + "/" + name;
		for (String apk : apks) {
			try (ZipFile zip = new ZipFile(apk)) {
				ZipEntry e = zip.getEntry(entryName);
				if (e != null && e.getMethod() == ZipEntry.STORED) {
					return apk + "!/" + entryName;
				}
			} catch (Exception ignored) {
			}
		}
		return null;
	}

	public static boolean isAvailable(Context context, Platform platform) {
		return find(context, platform) != null;
	}
}
