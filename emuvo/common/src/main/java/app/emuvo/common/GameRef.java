/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;


import java.io.File;

/**
 * A library game as a game screen knows it: the id and title from its Intent (GameExtras), its
 * files from the id (GamePaths). Nothing else of the host's library crosses into a game process.
 */
public final class GameRef {
	public final String id;
	public final String title;

	public GameRef(String id, String title) {
		this.id = id;
		this.title = title;
	}

	public File settingsFile(Context c) {
		return GamePaths.settingsFile(c, id);
	}

	public File savesDir(Context c) {
		return GamePaths.savesDir(c, id);
	}

	public File statesDir(Context c) {
		return GamePaths.statesDir(c, id);
	}

	/** The key of the game's own gamepad bindings and library flags. */
	public String key() {
		return GamePaths.key(id);
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof GameRef && ((GameRef) o).id.equals(id);
	}

	@Override
	public int hashCode() {
		return id.hashCode();
	}
}
