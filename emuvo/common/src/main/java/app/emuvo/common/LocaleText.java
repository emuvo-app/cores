/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.text.BidiFormatter;

import java.util.Locale;

/**
 * REPAIR-07 (localisation): the UI language of a Context (the app's own language choice, not only the
 * phone's), and bidi isolation of a value put into a sentence: a time «8:31 PM», a game's or a device's
 * name inside an Urdu / Arabic / Hebrew / Persian string keeps its own order and does not drag the words
 * around it («آج، PM 8:31»). android.text.BidiFormatter: API 18, below minSdk 23.
 */
public final class LocaleText {
	private LocaleText() {}

	@SuppressWarnings("deprecation")
	public static Locale locale(Context c) {
		if (c == null) return Locale.getDefault();
		Locale l = c.getResources().getConfiguration().locale;
		return l != null ? l : Locale.getDefault();
	}

	/** s isolated for the context's language (unchanged text in left-to-right languages when s is too). */
	public static String wrap(Context c, String s) {
		if (s == null || s.isEmpty()) return s;
		return BidiFormatter.getInstance(locale(c)).unicodeWrap(s);
	}

	public static String digits(Context c, String s) {
		return LocaleNumbers.digits(s, locale(c));
	}

	public static String percent(Context c, long value) {
		return LocaleNumbers.percent(value, locale(c));
	}

	public static String integer(Context c, long n) {
		return LocaleNumbers.integer(n, locale(c));
	}
}
