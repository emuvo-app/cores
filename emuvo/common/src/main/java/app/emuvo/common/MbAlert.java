/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;

/**
 * (owner 2026-12-17 16:49 «барлық жерде A таңдасын») AlertDialog builders whose dialogs take the gamepad as the rest of
 * Emuvo: A chooses, B closes, X / Y / C / Z do nothing ({@link GamepadKeys#wrap}). Drop-in for AndroidX's Builder; {@link MbAlertP} is the platform one (no AndroidX: the engine processes)
 */
public final class MbAlert {
	private MbAlert() {
	}

	public static class Builder extends androidx.appcompat.app.AlertDialog.Builder {
		public Builder(Context c) {
			super(c);
		}

		public Builder(Context c, int theme) {
			super(c, theme);
		}

		@Override
		public androidx.appcompat.app.AlertDialog create() {
			androidx.appcompat.app.AlertDialog d = super.create();
			GamepadKeys.wrap(d);
			return d;
		}

		/** The screen may be gone when a background check ends (Play Console, 0.2.0: BadTokenException): not shown then. */
		@Override
		public androidx.appcompat.app.AlertDialog show() {
			if (!ScreenAlive.of(getContext())) return create();
			return super.show();
		}
	}
}
