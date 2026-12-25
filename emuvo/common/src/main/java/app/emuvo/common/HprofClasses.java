/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The names of the classes loaded in a process, from an Android heap dump (HPROF "JAVA PROFILE
 * 1.0.3": STRING records give the names, LOAD CLASS records the classes). Debug checks only
 * (ProcessRules.checkClasses).
 */
final class HprofClasses {
	private static final int TAG_STRING = 0x01, TAG_LOAD_CLASS = 0x02;

	private HprofClasses() {
	}

	static Set<String> read(File f) throws IOException {
		Map<Long, String> strings = new HashMap<>();
		java.util.List<Long> classNames = new java.util.ArrayList<>();
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 1 << 16))) {
			while (in.readByte() != 0) {
				// the format's name, up to its 0 byte
			}
			int idSize = in.readInt();
			in.readLong(); // time
			while (true) {
				int tag;
				try {
					tag = in.readUnsignedByte();
				} catch (EOFException end) {
					break;
				}
				in.readInt(); // time
				long len = in.readInt() & 0xFFFFFFFFL;
				if (tag == TAG_STRING) {
					long id = readId(in, idSize);
					byte[] b = new byte[(int) (len - idSize)];
					in.readFully(b);
					strings.put(id, new String(b, StandardCharsets.UTF_8));
				} else if (tag == TAG_LOAD_CLASS) {
					in.readInt(); // serial
					readId(in, idSize); // class object
					in.readInt(); // stack serial
					classNames.add(readId(in, idSize));
					long rest = len - 8 - 2L * idSize;
					if (rest > 0) skip(in, rest);
				} else {
					skip(in, len);
				}
			}
		}
		Set<String> names = new TreeSet<>();
		for (Long id : classNames) {
			String n = strings.get(id);
			if (n != null) names.add(n.replace('/', '.'));
		}
		return names;
	}

	private static long readId(DataInputStream in, int size) throws IOException {
		return size == 8 ? in.readLong() : in.readInt() & 0xFFFFFFFFL;
	}

	private static void skip(DataInputStream in, long n) throws IOException {
		while (n > 0) {
			long s = in.skip(n);
			if (s <= 0) {
				in.readByte();
				s = 1;
			}
			n -= s;
		}
	}
}
