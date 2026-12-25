/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.n64;

import app.emuvo.common.StreamHost;

/** The screen to a second phone (StreamHost) in the N64 game's process (":n64"). */
public final class MbN64Stream extends StreamHost {
	@Override
	public int onStartCommand(android.content.Intent intent, int flags, int startId) {
		// the game's sound from the engine itself (no screen-sound capture, no permission)
		if (audioSource == null) audioSource = N64Retro.audioSource();
		return super.onStartCommand(intent, flags, startId);
	}
}
