/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.nio.charset.StandardCharsets;

/**
 * The mark of genuine "this phone plays here" words ({@link LanPresence}). Every announcement
 * carries a short HMAC over its words, keyed by the game (kind + game name): a message made up by
 * something else on the Wi-Fi, or changed on the way, is not taken. UDP words also carry the time,
 * so an old recorded message is not taken again after a while.
 */
final class LanMark {
	private LanMark() {
	}

	/** how far apart two phones' clocks (and a UDP message's age) may be */
	static final long SIGN_WINDOW_S = 300;

	static String mark(String kind, String game, String body) {
		try {
			java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
			byte[] key = md.digest(("emuvo-lan-1\n" + kind + "\n" + game).getBytes(StandardCharsets.UTF_8));
			javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
			mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
			byte[] h = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(24);
			for (int i = 0; i < 12; i++) sb.append(String.format(java.util.Locale.ROOT, "%02x", h[i] & 0xff));
			return sb.toString();
		} catch (Exception e) {
			return "";
		}
	}

	static boolean marked(String kind, String game, String body, String tag) {
		if (tag == null || tag.isEmpty()) return false;
		String want = mark(kind, game, body);
		return !want.isEmpty() && java.security.MessageDigest.isEqual(
				want.getBytes(StandardCharsets.US_ASCII), tag.getBytes(StandardCharsets.US_ASCII));
	}

	static boolean fresh(String seconds) {
		return fresh(seconds, System.currentTimeMillis() / 1000);
	}

	static boolean fresh(String seconds, long nowSeconds) {
		try {
			return Math.abs(nowSeconds - Long.parseLong(seconds)) <= SIGN_WINDOW_S;
		} catch (NumberFormatException e) {
			return false;
		}
	}
}
