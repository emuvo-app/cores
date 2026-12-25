/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;

/**
 * REPAIR-07 (localisation): numbers the code puts on screen are written the way the UI language writes
 * them — the same digits as the «%d» of its strings (Arabic «اللاعب ٢» and the player's badge «٢», not
 * «2»), its decimal separator and its percent sign. Plain Java (JVM tests); {@link LocaleText} gives the
 * Locale of a Context.
 */
public final class LocaleNumbers {
	private LocaleNumbers() {}

	private static Locale or(Locale l) {
		return l != null ? l : Locale.ROOT;
	}

	/** The language's zero digit ('0', '٠', '۰', '०' …). */
	public static char zero(Locale l) {
		return DecimalFormatSymbols.getInstance(or(l)).getZeroDigit();
	}

	/** Every ASCII digit of s in the language's digits; any other character stays («+», «?», «✓», «📶»). */
	public static String digits(String s, Locale l) {
		if (s == null || s.isEmpty()) return s;
		char z = zero(l);
		if (z == '0') return s;
		StringBuilder b = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char ch = s.charAt(i);
			b.append(ch >= '0' && ch <= '9' ? (char) (z + (ch - '0')) : ch);
		}
		return b.toString();
	}

	/** A whole number, no grouping («12», «١٢»). */
	public static String integer(long n, Locale l) {
		NumberFormat f = NumberFormat.getIntegerInstance(or(l));
		f.setGroupingUsed(false);
		return f.format(n);
	}

	/**
	 * A percent value as before («59%»: number, then the sign, no space), in the language's digits and
	 * percent sign («٥٩٪» in Arabic, «۵۹٪» in Persian). The full NumberFormat pattern would also move the
	 * sign or add a space («%59» Turkish, «59 %» Russian / German / French): a visible change of every
	 * percent in those languages, left to the owner (REPAIR-07 report).
	 */
	public static String percent(long value, Locale l) {
		return integer(value, l) + DecimalFormatSymbols.getInstance(or(l)).getPercent();
	}

	/**
	 * s with its first «1» — ASCII or the language's own digit one (a translator may have written «١») —
	 * replaced by n in the language's digits. s unchanged if it has neither.
	 */
	public static String replaceFirstOne(String s, int n, Locale l) {
		if (s == null) return null;
		int a = s.indexOf('1');
		int b = s.indexOf((char) (zero(l) + 1));
		int i = a < 0 ? b : b < 0 ? a : Math.min(a, b);
		if (i < 0) return s;
		return s.substring(0, i) + integer(n, l) + s.substring(i + 1);
	}
}
