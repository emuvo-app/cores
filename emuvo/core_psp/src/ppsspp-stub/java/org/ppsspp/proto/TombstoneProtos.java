/*
 * Emuvo: stand-in for PPSSPP's protobuf-generated tombstone classes.
 * PPSSPP only uses them to show details of an earlier native crash; the protobuf Gradle plugin
 * cannot be applied to a dynamic-feature module, so parsing is reported as unavailable instead.
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.ppsspp.proto;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public final class TombstoneProtos {
	private TombstoneProtos() {
	}

	public static final class Tombstone {
		public static Tombstone parseFrom(InputStream in) throws IOException {
			throw new IOException("crash details are not available in Emuvo");
		}

		public String getAbortMessage() {
			return "";
		}

		public List<Cause> getCausesList() {
			return Collections.emptyList();
		}

		public int getTid() {
			return 0;
		}

		public Map<Integer, Thread> getThreadsMap() {
			return Collections.emptyMap();
		}
	}

	public static final class Cause {
		public String getHumanReadable() {
			return "";
		}
	}

	public static final class Thread {
		public int getCurrentBacktraceCount() {
			return 0;
		}

		public BacktraceFrame getCurrentBacktrace(int i) {
			return new BacktraceFrame();
		}
	}

	public static final class BacktraceFrame {
		public String getFunctionName() {
			return "";
		}

		public long getRelPc() {
			return 0;
		}

		public String getFileName() {
			return "";
		}

		public long getFunctionOffset() {
			return 0;
		}
	}
}
