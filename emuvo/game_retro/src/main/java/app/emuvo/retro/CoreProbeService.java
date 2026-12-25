/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.util.Log;

import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;

import app.emuvo.common.CoreProbe;

/**
 * Reads a core's complete option list (see coreprobe.c) in its own process (":probe"), so a core
 * that crashes or leaks while loaded cannot affect the app. The process exits after each probe.
 * Started by the host by class name (app.emuvo.common.CoreProbe).
 */
public class CoreProbeService extends Service {
	private static final String TAG = "CoreProbe";

	private static native byte[] probe(String corePath, int language, String dir);

	@Override
	public int onStartCommand(Intent intent, int flags, int startId) {
		if (intent == null) {
			stopSelf();
			return START_NOT_STICKY;
		}
		String path = intent.getStringExtra(CoreProbe.EXTRA_CORE_PATH);
		int language = intent.getIntExtra(CoreProbe.EXTRA_LANGUAGE, 0);
		ResultReceiver receiver = intent.getParcelableExtra(CoreProbe.EXTRA_RECEIVER);
		new Thread(() -> {
			String json = null;
			try {
				System.loadLibrary("mbcoreprobe");
				java.io.File dir = new java.io.File(getCacheDir(), "probe");
				//noinspection ResultOfMethodCallIgnored
				dir.mkdirs();
				byte[] b = probe(path, language, dir.getAbsolutePath());
				if (b != null) json = new String(b, StandardCharsets.UTF_8);
			} catch (Throwable t) {
				Log.w(TAG, "probe " + path, t);
			}
			Bundle out = new Bundle();
			out.putString(CoreProbe.RESULT_JSON, json);
			if (receiver != null) receiver.send(0, out);
			// the core stays loaded in this process: end it, the next probe gets a fresh process
			stopSelf();
			System.exit(0);
		}, "core-probe").start();
		return START_NOT_STICKY;
	}

	@Nullable
	@Override
	public IBinder onBind(Intent intent) {
		return null;
	}
}
