/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.armsx2;

import app.emuvo.common.StreamHost;

/** The screen to a second phone (StreamHost) in the ARMSX2 game's process (":armsx2"). */
public final class MbArmsx2Stream extends StreamHost {
	@Override
	public int onStartCommand(android.content.Intent intent, int flags, int startId) {
		// the game's sound from the engine itself (no screen-sound capture, no permission)
		if (audioSource == null) audioSource = Ps2Retro.audioSource();
		return super.onStartCommand(intent, flags, startId);
	}
}
