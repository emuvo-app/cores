/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.dolphinemu.dolphinemu;

import app.emuvo.common.StreamHost;

/** The screen to a second phone (StreamHost) in the Dolphin game's process (":dolphin"). */
public final class MbDolphinStream extends StreamHost {
	@Override
	public int onStartCommand(android.content.Intent intent, int flags, int startId) {
		// the game's sound from Dolphin's own mix (Mixer.cpp keeps a copy while a viewer listens)
		if (audioSource == null) {
			audioSource = new AudioSource() {
				@Override
				public void tap(boolean on) {
					NativeLibrary.MbAudioTap(on);
				}

				@Override
				public int rate() {
					return NativeLibrary.MbAudioRate();
				}

				@Override
				public int read(short[] stereo) {
					return NativeLibrary.MbAudioRead(stereo);
				}
			};
		}
		return super.onStartCommand(intent, flags, startId);
	}
}
