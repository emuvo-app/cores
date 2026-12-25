/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common.licence;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.util.Base64;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Who signed this copy of the app and who installed it. A release build gives paid rights only to
 * a copy signed with the Play app-signing certificate that the licence names (or, when an older
 * licence names none, a copy installed by Google Play): a re-signed copy keeps no paid rights.
 */
public final class AppIntegrity {
	private static final String PLAY = "com.android.vending";

	private AppIntegrity() {
	}

	/** Reads the signing certificates and the installer once per process; call before reading licences. */
	public static void init(Context c) {
		Licence.setIntegrity(signingCerts(c), PLAY.equals(installer(c)));
	}

	/** SHA-256 of each signing certificate, base64url without padding (as Play Integrity reports it). */
	@SuppressLint("PackageManagerGetSignatures")
	@SuppressWarnings("deprecation")
	static List<String> signingCerts(Context c) {
		List<String> out = new ArrayList<>();
		try {
			PackageManager pm = c.getPackageManager();
			Signature[] sigs;
			if (Build.VERSION.SDK_INT >= 28) {
				PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
				SigningInfo si = pi.signingInfo;
				if (si == null) return out;
				sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
			} else {
				sigs = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
			}
			if (sigs == null) return out;
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			for (Signature s : sigs) {
				out.add(Base64.encodeToString(md.digest(s.toByteArray()),
						Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP));
			}
		} catch (Exception ignored) {
			// unknown signer: the release check then refuses every licence
		}
		return Collections.unmodifiableList(out);
	}

	/** Package that installed this app, or null (adb, a file manager, unknown). */
	@SuppressWarnings("deprecation")
	static String installer(Context c) {
		try {
			PackageManager pm = c.getPackageManager();
			if (Build.VERSION.SDK_INT >= 30) {
				return pm.getInstallSourceInfo(c.getPackageName()).getInstallingPackageName();
			}
			return pm.getInstallerPackageName(c.getPackageName());
		} catch (Exception e) {
			return null;
		}
	}
}
