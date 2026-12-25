/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package com.flycast.emulator;

import app.emuvo.common.StreamHost;

/** The screen to a second phone (StreamHost) in the Flycast game's process (":flycast"). */
public final class MbFlycastStream extends StreamHost {
	@Override
	public int onStartCommand(android.content.Intent intent, int flags, int startId) {
		// the game's sound from Flycast itself (audiostream.cpp keeps a copy while a viewer listens)
		if (audioSource == null) {
			audioSource = new AudioSource() {
				@Override
				public void tap(boolean on) {
					MbBridge.audioTap(on);
				}

				@Override
				public int rate() {
					return MbBridge.audioRate();
				}

				@Override
				public int read(short[] stereo) {
					return MbBridge.audioRead(stereo);
				}
			};
		}
		return super.onStartCommand(intent, flags, startId);
	}
}
