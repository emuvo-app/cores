/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;

/**
 * The app's Application (manifest android:name). In the game processes (":retro", ":probe",
 * ":ppsspp", ":flycast", ":dolphin", ":play", ":armsx2", ":n64") it does only what a game screen
 * needs - N64 switch, licence keys (from the manifest's meta-data), the dark look, StrictMode in
 * debug builds - and nothing else runs: no main-module class, no crash reporter, no Google library.
 * In ":n64" not even AndroidX runs (GLideN64 is GPL-2.0 only). The main process and ":midlet" hand
 * over to the main module's {@link Host}, the class the manifest's meta-data
 * "app.emuvo.application_host" names (loaded by name, so this class does not depend on it;
 * docs/licences.md).
 */
public class MbApplication extends Application {
	/** The main module's part of the Application (main process and ":midlet"). */
	public interface Host {
		void attachBaseContext(Application app, Context base);

		void onCreate(Application app);

		void onTrimMemory(Application app, int level);
	}

	private static final String HOST_META = "app.emuvo.application_host";
	private static Application instance;
	private Host host;

	public static Application getInstance() {
		return instance;
	}

	/** The process's name ("app.emuvo", "app.emuvo:retro", ...). */
	public static String processName() {
		return MemProbe.processName();
	}

	/** Not the main process and not ":midlet": one of the engines' processes. */
	public static boolean isGameProcess(Context c) {
		String p = processName();
		return !c.getPackageName().equals(p) && !p.equals(c.getPackageName() + ":midlet");
	}

	@Override
	protected void attachBaseContext(Context base) {
		super.attachBaseContext(base);
		instance = this;
		if (isGameProcess(base)) return;
		String name = metaString(meta(base), HOST_META);
		// the open host (open-host module) has no main module: game screens only
		if (name == null) return;
		try {
			host = (Host) Class.forName(name).getDeclaredConstructor().newInstance();
		} catch (ReflectiveOperationException e) {
			Log.e("Emuvo", "main module's Application part missing: " + name, e);
			return;
		}
		host.attachBaseContext(this, base);
	}

	@Override
	public void onCreate() {
		super.onCreate();
		// FP06 FINAL FIX §7: the tests read which features this build has (a feature off in Production is SKIP there)
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "edition " + BuildConfig.EDITION + " rewind=" + BuildConfig.REWIND
				+ " safe_mode=" + BuildConfig.SAFE_MODE + " skins=" + BuildConfig.SKINS + " collections=" + BuildConfig.COLLECTIONS
				+ " players_extended=" + BuildConfig.PLAYERS_EXTENDED + " input_plus_all=" + BuildConfig.INPUT_PLUS_ALL
				+ " platforms=" + BuildConfig.PLATFORMS + " process=" + processName());
		if (getPackageName().equals(processName())) Orientation.keepForOld(this);
		SystemBars.hideOnEveryScreen(this);
		// FEATURE-37: a game screen created after the library armed a safe start takes it
		SafeMode.watch(this);
		// (2026-12-21) the loading screen carried on in the engines' screens that have none of their own
		if (isGameProcess(this)) LoadingBridge.install(this);
		if (host != null) {
			// gamepad connected / disconnected sounds: main process only (UiSound)
			if (getPackageName().equals(processName())) UiSound.watchGamepads(this);
			host.onCreate(this);
			return;
		}
		startGameProcess();
	}

	@Override
	public void onTrimMemory(int level) {
		super.onTrimMemory(level);
		if (host != null) host.onTrimMemory(this, level);
	}

	/** A game process: the few settings its screens read, then nothing more. */
	private void startGameProcess() {
		Bundle meta = meta(this);
		if (meta != null) {
			Platform.n64Enabled = meta.getBoolean("app.emuvo.n64_enabled", Platform.n64Enabled);
			String key = metaString(meta, "app.emuvo.licence_key");
			String testKey = BuildConfig.DEBUG ? metaString(meta, "app.emuvo.licence_test_key") : null;
			app.emuvo.common.licence.Licence.setKeys(key, testKey);
		}
		app.emuvo.common.licence.AppIntegrity.init(this);
		if (BuildConfig.DEBUG) GameStrictMode.enable();
		// the dark Emuvo look of the AppCompat game screens (the main module sets the same);
		// ":n64" has no AppCompat screen and must not load AndroidX
		if (!processName().endsWith(":n64")) GameNightMode.apply();
	}

	private static Bundle meta(Context c) {
		try {
			ApplicationInfo ai = c.getPackageManager().getApplicationInfo(c.getPackageName(), PackageManager.GET_META_DATA);
			return ai.metaData;
		} catch (PackageManager.NameNotFoundException e) {
			return null;
		}
	}

	private static String metaString(Bundle b, String k) {
		if (b == null) return null;
		Object v = b.get(k);
		if (v == null) return null;
		String s = String.valueOf(v);
		return s.isEmpty() ? null : s;
	}
}
