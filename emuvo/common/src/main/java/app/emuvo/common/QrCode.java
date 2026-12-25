/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.graphics.Bitmap;

import java.nio.charset.StandardCharsets;

/**
 * A QR code of a short text (a link), drawn here: the game processes (:n64 among them) load no com.google library
 * (tools/ci/licence-rules.sh (e2)), so the phone gamepad's QR code does not use ZXing. Byte mode, error correction
 * level M (15 %), versions 1–16 (up to 250 bytes), the mask with the least penalty (ISO/IEC 18004).
 */
public final class QrCode {
	/** error correction codewords per block (level M), by version */
	private static final int[] ECC_M = {0, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28};
	/** blocks (level M), by version */
	private static final int[] BLOCKS_M = {0, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10};
	private static final int MAX_VERSION = 16;

	private final int size;
	private final boolean[][] dark;
	private final boolean[][] fixed;

	private QrCode(int version) {
		size = version * 4 + 17;
		dark = new boolean[size][size];
		fixed = new boolean[size][size];
	}

	/** the modules (true: dark), [y][x]; null when the text is too long */
	public static boolean[][] encode(String text) {
		byte[] data = text.getBytes(StandardCharsets.UTF_8);
		for (int v = 1; v <= MAX_VERSION; v++) {
			int capacity = dataCodewords(v) * 8;
			int need = 4 + (v < 10 ? 8 : 16) + data.length * 8;
			if (need <= capacity) return build(v, data).dark;
		}
		return null;
	}

	/** the QR code as a bitmap of {@code size} pixels (a quiet zone of one module round it), null when too long */
	public static Bitmap bitmap(String text, int size) {
		boolean[][] m = encode(text);
		if (m == null) return null;
		int n = m.length + 2;
		int scale = Math.max(1, size / n);
		int w = n * scale;
		int[] px = new int[w * w];
		for (int y = 0; y < w; y++) {
			int my = y / scale - 1;
			for (int x = 0; x < w; x++) {
				int mx = x / scale - 1;
				boolean d = my >= 0 && mx >= 0 && my < m.length && mx < m.length && m[my][mx];
				px[y * w + x] = d ? 0xFF000000 : 0xFFFFFFFF;
			}
		}
		return Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888);
	}

	// ---- sizes

	private static int rawModules(int v) {
		int r = (16 * v + 128) * v + 64;
		if (v >= 2) {
			int align = v / 7 + 2;
			r -= (25 * align - 10) * align - 55;
			if (v >= 7) r -= 36;
		}
		return r;
	}

	private static int dataCodewords(int v) {
		return rawModules(v) / 8 - ECC_M[v] * BLOCKS_M[v];
	}

	// ---- building

	private static QrCode build(int v, byte[] text) {
		QrCode q = new QrCode(v);
		q.drawFunctions(v);
		byte[] codewords = q.withEcc(v, q.dataBytes(v, text));
		q.drawCodewords(codewords);
		int best = 0;
		long bestPenalty = Long.MAX_VALUE;
		for (int mask = 0; mask < 8; mask++) {
			q.applyMask(mask);
			q.drawFormat(mask);
			long p = q.penalty();
			if (p < bestPenalty) {
				bestPenalty = p;
				best = mask;
			}
			q.applyMask(mask); // undo (XOR)
		}
		q.applyMask(best);
		q.drawFormat(best);
		return q;
	}

	private byte[] dataBytes(int v, byte[] text) {
		int capacity = dataCodewords(v);
		Bits b = new Bits(capacity * 8);
		b.add(0x4, 4); // byte mode
		b.add(text.length, v < 10 ? 8 : 16);
		for (byte t : text) b.add(t & 0xFF, 8);
		b.add(0, Math.min(4, capacity * 8 - b.n));
		b.add(0, (8 - b.n % 8) % 8);
		for (int pad = 0xEC; b.n < capacity * 8; pad ^= 0xEC ^ 0x11) b.add(pad, 8);
		return b.bytes();
	}

	private byte[] withEcc(int v, byte[] data) {
		int blocks = BLOCKS_M[v], eccLen = ECC_M[v];
		int raw = rawModules(v) / 8;
		int shortBlocks = blocks - raw % blocks;
		int shortLen = raw / blocks;
		byte[] divisor = rsDivisor(eccLen);
		byte[][] all = new byte[blocks][];
		for (int i = 0, k = 0; i < blocks; i++) {
			int len = shortLen - eccLen + (i < shortBlocks ? 0 : 1);
			byte[] dat = new byte[len];
			System.arraycopy(data, k, dat, 0, len);
			k += len;
			byte[] block = new byte[shortLen + 1];
			System.arraycopy(dat, 0, block, 0, len);
			byte[] ecc = rsRemainder(dat, divisor);
			System.arraycopy(ecc, 0, block, block.length - eccLen, eccLen);
			all[i] = block;
		}
		byte[] out = new byte[raw];
		int o = 0;
		for (int i = 0; i < shortLen + 1; i++) {
			for (int j = 0; j < blocks; j++) {
				// a short block has no byte at the end of the data part
				if (i != shortLen - eccLen || j >= shortBlocks) out[o++] = all[j][i];
			}
		}
		return out;
	}

	private static byte[] rsDivisor(int degree) {
		byte[] r = new byte[degree];
		r[degree - 1] = 1;
		int root = 1;
		for (int i = 0; i < degree; i++) {
			for (int j = 0; j < degree; j++) {
				r[j] = (byte) mul(r[j] & 0xFF, root);
				if (j + 1 < degree) r[j] ^= r[j + 1];
			}
			root = mul(root, 0x02);
		}
		return r;
	}

	private static byte[] rsRemainder(byte[] data, byte[] divisor) {
		byte[] r = new byte[divisor.length];
		for (byte b : data) {
			int factor = (b ^ r[0]) & 0xFF;
			System.arraycopy(r, 1, r, 0, r.length - 1);
			r[r.length - 1] = 0;
			for (int i = 0; i < r.length; i++) r[i] ^= (byte) mul(divisor[i] & 0xFF, factor);
		}
		return r;
	}

	/** multiplication in GF(2^8) with the QR code's polynomial 0x11D */
	private static int mul(int x, int y) {
		int z = 0;
		for (int i = 7; i >= 0; i--) {
			z = (z << 1) ^ ((z >>> 7) * 0x11D);
			z ^= ((y >>> i) & 1) * x;
		}
		return z & 0xFF;
	}

	// ---- drawing

	private void set(int x, int y, boolean d) {
		dark[y][x] = d;
		fixed[y][x] = true;
	}

	private void drawFunctions(int v) {
		for (int i = 0; i < size; i++) {
			set(6, i, i % 2 == 0);
			set(i, 6, i % 2 == 0);
		}
		finder(3, 3);
		finder(size - 4, 3);
		finder(3, size - 4);
		int[] pos = alignment(v);
		int n = pos.length;
		for (int i = 0; i < n; i++) {
			for (int j = 0; j < n; j++) {
				if (i == 0 && j == 0 || i == 0 && j == n - 1 || i == n - 1 && j == 0) continue;
				for (int dy = -2; dy <= 2; dy++)
					for (int dx = -2; dx <= 2; dx++)
						set(pos[i] + dx, pos[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
			}
		}
		drawFormat(0); // the places taken (the real bits come with the mask)
		if (v >= 7) {
			int rem = v;
			for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
			int bits = v << 12 | rem;
			for (int i = 0; i < 18; i++) {
				boolean bit = ((bits >>> i) & 1) != 0;
				int a = size - 11 + i % 3, b = i / 3;
				set(a, b, bit);
				set(b, a, bit);
			}
		}
	}

	private void finder(int x, int y) {
		for (int dy = -4; dy <= 4; dy++) {
			for (int dx = -4; dx <= 4; dx++) {
				int d = Math.max(Math.abs(dx), Math.abs(dy));
				int xx = x + dx, yy = y + dy;
				if (xx >= 0 && xx < size && yy >= 0 && yy < size) set(xx, yy, d != 2 && d != 4);
			}
		}
	}

	private static int[] alignment(int v) {
		if (v == 1) return new int[0];
		int n = v / 7 + 2;
		int step = (v * 4 + n * 2 + 1) / (n * 2 - 2) * 2;
		int[] r = new int[n];
		r[0] = 6;
		for (int i = n - 1, p = v * 4 + 10; i >= 1; i--, p -= step) r[i] = p;
		return r;
	}

	/** the format bits (level M, the mask) in both places, and the dark module */
	private void drawFormat(int mask) {
		int data = mask; // level M is 00
		int rem = data;
		for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
		int bits = (data << 10 | rem) ^ 0x5412;
		for (int i = 0; i <= 5; i++) set(8, i, bit(bits, i));
		set(8, 7, bit(bits, 6));
		set(8, 8, bit(bits, 7));
		set(7, 8, bit(bits, 8));
		for (int i = 9; i < 15; i++) set(14 - i, 8, bit(bits, i));
		for (int i = 0; i < 8; i++) set(size - 1 - i, 8, bit(bits, i));
		for (int i = 8; i < 15; i++) set(8, size - 15 + i, bit(bits, i));
		set(8, size - 8, true);
	}

	private static boolean bit(int x, int i) {
		return ((x >>> i) & 1) != 0;
	}

	private void drawCodewords(byte[] data) {
		int i = 0;
		for (int right = size - 1; right >= 1; right -= 2) {
			if (right == 6) right = 5;
			for (int vert = 0; vert < size; vert++) {
				for (int j = 0; j < 2; j++) {
					int x = right - j;
					boolean upward = ((right + 1) & 2) == 0;
					int y = upward ? size - 1 - vert : vert;
					if (!fixed[y][x] && i < data.length * 8) {
						dark[y][x] = bit(data[i >>> 3] & 0xFF, 7 - (i & 7));
						i++;
					}
				}
			}
		}
	}

	private void applyMask(int mask) {
		for (int y = 0; y < size; y++) {
			for (int x = 0; x < size; x++) {
				if (fixed[y][x]) continue;
				boolean inv;
				switch (mask) {
					case 0: inv = (x + y) % 2 == 0; break;
					case 1: inv = y % 2 == 0; break;
					case 2: inv = x % 3 == 0; break;
					case 3: inv = (x + y) % 3 == 0; break;
					case 4: inv = (x / 3 + y / 2) % 2 == 0; break;
					case 5: inv = x * y % 2 + x * y % 3 == 0; break;
					case 6: inv = (x * y % 2 + x * y % 3) % 2 == 0; break;
					default: inv = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
				}
				if (inv) dark[y][x] = !dark[y][x];
			}
		}
	}

	/** runs of five or more, 2×2 blocks, finder-like 1:1:3:1:1 runs and the dark share (the standard's four rules) */
	private long penalty() {
		long p = 0;
		for (int pass = 0; pass < 2; pass++) {
			for (int a = 0; a < size; a++) {
				int run = 0;
				boolean prev = false;
				for (int b = 0; b < size; b++) {
					boolean d = pass == 0 ? dark[a][b] : dark[b][a];
					if (b > 0 && d == prev) {
						run++;
					} else {
						if (run >= 5) p += run - 2;
						run = 1;
					}
					prev = d;
					// 1:1:3:1:1 with light on a side
					if (b >= 10) {
						boolean f = true;
						int[] pat = {1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0};
						for (int k = 0; k < 11 && f; k++) f = (pass == 0 ? dark[a][b - 10 + k] : dark[b - 10 + k][a]) == (pat[k] == 1);
						boolean g = true;
						int[] pat2 = {0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1};
						for (int k = 0; k < 11 && g; k++) g = (pass == 0 ? dark[a][b - 10 + k] : dark[b - 10 + k][a]) == (pat2[k] == 1);
						if (f) p += 40;
						if (g) p += 40;
					}
				}
				if (run >= 5) p += run - 2;
			}
		}
		for (int y = 0; y + 1 < size; y++)
			for (int x = 0; x + 1 < size; x++) {
				boolean d = dark[y][x];
				if (d == dark[y][x + 1] && d == dark[y + 1][x] && d == dark[y + 1][x + 1]) p += 3;
			}
		int darkN = 0;
		for (boolean[] row : dark) for (boolean d : row) if (d) darkN++;
		int total = size * size;
		int k = (Math.abs(darkN * 20 - total * 10) + total - 1) / total - 1;
		p += Math.max(0, k) * 10L;
		return p;
	}

	/** a bit buffer */
	private static final class Bits {
		final byte[] buf;
		int n;

		Bits(int capacityBits) {
			buf = new byte[(capacityBits + 7) / 8];
		}

		void add(int value, int len) {
			for (int i = len - 1; i >= 0; i--) {
				if (((value >>> i) & 1) != 0) buf[n >>> 3] |= (byte) (0x80 >>> (n & 7));
				n++;
			}
		}

		byte[] bytes() {
			return buf;
		}
	}
}
