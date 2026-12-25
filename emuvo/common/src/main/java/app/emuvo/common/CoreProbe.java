/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

import java.io.File;

/**
 * Reading a core's option list in the ":probe" process: the host starts the game module's service
 * by class name with the core's path and the language (Intent extras) and gets the list back as
 * JSON text (a ResultReceiver, and the file {@link #resultFile}).
 */
public final class CoreProbe {
	public static final String SERVICE = "app.emuvo.retro.CoreProbeService";
	public static final String EXTRA_CORE_PATH = "core_path";
	public static final String EXTRA_LANGUAGE = "language";
	public static final String EXTRA_RECEIVER = "receiver";
	public static final String RESULT_JSON = "json";

	private CoreProbe() {
	}

	/** Where the probe also writes the list as soon as the core hands it over. */
	public static File resultFile(Context c) {
		return new File(new File(c.getCacheDir(), "probe"), "probe.json");
	}
}
