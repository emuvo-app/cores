/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common.licence;

import android.util.Base64;


import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.emuvo.common.BuildConfig;

/**
 * Licence signed by the licence server (ECDSA P-256, see docs/billing/PROTOCOL.md). Only a licence
 * whose signature, package, installation id (and nonce, for a fresh answer) match is accepted.
 * The reading part: any process (also a game process) can check the stored licence.
 */
public final class Licence {
	private static final String PREFIX = "MBL1.";

	public final String raw;
	public final String iid;
	public final String nonce;
	/** Server time (ms) when the licence was signed. */
	public final long iat;
	public final boolean test;
	public final boolean noAdsForever;
	public final String subProductId;
	public final String subState;
	public final long subExpiry;
	public final boolean subAutoRenew;
	/** Base plan of the subscription's latest period (weekly / monthly / yearly), null when the server did not say. */
	public final String subBasePlan;
	/** Server time until which offline play is allowed, 0 = no offline right. */
	public final long offlineUntil;
	public final List<Item> purchases;
	/** Play app-signing certificates the server named (SHA-256, base64url); empty for an older licence. */
	public final List<String> certs;

	public static final class Item {
		public final String productId;
		public final String state;

		Item(String productId, String state) {
			this.productId = productId;
			this.state = state;
		}
	}

	private Licence(String raw, JSONObject o) throws JSONException {
		this.raw = raw;
		iid = o.getString("iid");
		nonce = o.optString("nonce", "");
		iat = o.getLong("iat");
		test = o.optBoolean("test", false);
		noAdsForever = o.optBoolean("noAdsForever", false);
		JSONObject sub = o.optJSONObject("sub");
		if (sub != null) {
			subProductId = sub.optString("productId", null);
			subState = sub.optString("state", "none");
			subExpiry = sub.optLong("expiry", 0);
			subAutoRenew = sub.optBoolean("autoRenew", false);
			String bp = sub.optString("basePlan", "");
			subBasePlan = bp.isEmpty() ? null : bp;
		} else {
			subProductId = null;
			subState = "none";
			subExpiry = 0;
			subAutoRenew = false;
			subBasePlan = null;
		}
		offlineUntil = o.optLong("offlineUntil", 0);
		List<Item> items = new ArrayList<>();
		JSONArray arr = o.optJSONArray("purchases");
		if (arr != null) {
			for (int i = 0; i < arr.length(); i++) {
				JSONObject p = arr.optJSONObject(i);
				if (p != null) items.add(new Item(p.optString("productId"), p.optString("state")));
			}
		}
		purchases = Collections.unmodifiableList(items);
		List<String> cs = new ArrayList<>();
		JSONArray ca = o.optJSONArray("certs");
		if (ca != null) {
			for (int i = 0; i < ca.length(); i++) {
				String d = ca.optString(i, "").replaceAll("=+$", "");
				if (!d.isEmpty()) cs.add(d);
			}
		}
		certs = Collections.unmodifiableList(cs);
	}

	/** Subscription states in which the subscriber keeps the paid rights (until {@link #offlineUntil}). */
	public boolean subEntitled() {
		return offlineUntil > 0 && ("active".equals(subState) || "canceled_active".equals(subState)
				|| "grace".equals(subState));
	}

	/** True when the server reported a subscription that existed but no longer gives rights. */
	public boolean subEnded() {
		return "expired".equals(subState) || "revoked".equals(subState) || "on_hold".equals(subState)
				|| "paused".equals(subState);
	}

	public String stateOf(String productId) {
		for (Item i : purchases) {
			if (productId.equals(i.productId)) return i.state;
		}
		return null;
	}

	private static volatile String publicKey = "", testPublicKey = "";

	/**
	 * The licence server's public key (base64 SPKI, ECDSA P-256) and, debug builds only, the CI
	 * test key. Set by the host when its process starts; without a key no licence is valid.
	 * E-014: key may name several keys separated by commas ("current,standby"): a licence signed by
	 * any of them is valid, so the server can move to its standby key (lost VM disk) without an app
	 * update. Base64 has no comma; one key alone works as before.
	 */
	public static void setKeys(String key, String testKey) {
		publicKey = key != null ? key : "";
		testPublicKey = testKey != null ? testKey : "";
	}

	private static volatile List<String> ownCerts;
	private static volatile boolean fromPlay;

	/** Set by {@link AppIntegrity#init}: this copy's signing certificates and whether Play installed it. */
	static void setIntegrity(List<String> certs, boolean playInstalled) {
		ownCerts = certs;
		fromPlay = playInstalled;
	}

	/**
	 * Release builds: this copy must be the one Google Play signed. The licence names the Play
	 * certificates; an older licence that names none needs a copy installed by Google Play.
	 */
	static boolean genuineCopy(List<String> licenceCerts, List<String> own, boolean playInstalled) {
		if (own == null) return false; // not checked yet in this process
		if (licenceCerts.isEmpty()) return playInstalled;
		for (String d : own) {
			if (licenceCerts.contains(d)) return true;
		}
		return false;
	}

	/** E-014: the keys of a "key1,key2" value (blanks and empty parts dropped). */
	static List<String> keyList(String keys) {
		List<String> out = new ArrayList<>();
		if (keys == null) return out;
		for (String k : keys.split(",")) {
			String t = k.replaceAll("\\s", "");
			if (!t.isEmpty()) out.add(t);
		}
		return out;
	}

	static boolean signedByAny(String keys, byte[] signed, byte[] sig) {
		for (String k : keyList(keys)) {
			if (signedBy(k, signed, sig)) return true;
		}
		return false;
	}

	private static boolean signedBy(String publicKey, byte[] signed, byte[] sig) {
		if (publicKey == null || publicKey.isEmpty()) return false;
		try {
			PublicKey key = KeyFactory.getInstance("EC")
					.generatePublic(new X509EncodedKeySpec(Base64.decode(publicKey, Base64.DEFAULT)));
			Signature s = Signature.getInstance("SHA256withECDSA");
			s.initVerify(key);
			s.update(signed);
			return s.verify(sig);
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * Checks a licence string. Returns null when the signature or any field does not match.
	 *
	 * @param nonce the nonce of the request this answer belongs to, or null for a stored licence
	 */
	public static Licence verify(String raw, String packageName, String installId, String nonce) {
		if (raw == null || !raw.startsWith(PREFIX)) return null;
		try {
			int dot = raw.indexOf('.', PREFIX.length());
			if (dot < 0 || raw.indexOf('.', dot + 1) >= 0) return null;
			String payloadB64 = raw.substring(PREFIX.length(), dot);
			byte[] sig = Base64.decode(raw.substring(dot + 1), Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
			byte[] signed = raw.substring(0, dot).getBytes(StandardCharsets.US_ASCII);
			boolean valid = signedByAny(publicKey, signed, sig);
			// debug builds only: the throwaway key of the CI emulator test
			if (!valid && BuildConfig.DEBUG) valid = signedBy(testPublicKey, signed, sig);
			if (!valid) return null;
			byte[] payload = Base64.decode(payloadB64, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
			JSONObject o = new JSONObject(new String(payload, StandardCharsets.UTF_8));
			if (o.optInt("v") != 1) return null;
			if (!packageName.equals(o.optString("pkg"))) return null;
			Licence l = new Licence(raw, o);
			if (!installId.equals(l.iid)) return null;
			if (nonce != null && !nonce.equals(l.nonce)) return null;
			// licences given through the server's test mode never count in a release build
			if (l.test && !BuildConfig.DEBUG) return null;
			// a re-signed or side-loaded copy keeps no paid rights (debug builds are not checked)
			if (!BuildConfig.DEBUG && !genuineCopy(l.certs, ownCerts, fromPlay)) return null;
			return l;
		} catch (Exception e) {
			return null;
		}
	}
}
