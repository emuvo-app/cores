package app.emuvo.common;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.widget.TextView;

/**
 * (owner 2026-12-18 21:30 «галочка дишмански көрінеді … әдемісіне ауыстырш») the tick and the cross as drawn icons
 * in place of the «✓» / «✕» letters, in the text's own colour and size: a badge's tick, or a tick before a line.
 */
public final class Glyphs {
	private Glyphs() {
	}

	private static CharSequence icon(Context c, int res, int color, int size) {
		Drawable d = c.getDrawable(res); // no AndroidX here: the :n64 process uses it too (licence rule)
		if (d == null) return "";
		d = d.mutate();
		d.setTint(color);
		d.setBounds(0, 0, size, size);
		SpannableStringBuilder sb = new SpannableStringBuilder("\uFFFC");
		sb.setSpan(new IconSpan(d), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		return sb;
	}

	private static int size(TextView t) {
		return Math.round(t.getTextSize() * 1.15f);
	}

	/** the whole text: the tick (a badge); call it after the text's colour and size are set */
	public static void check(TextView t) {
		t.setText(icon(t.getContext(), R.drawable.mb_ic_check, t.getCurrentTextColor(), size(t)));
	}

	/** the whole text: the cross */
	public static void cross(TextView t) {
		t.setText(icon(t.getContext(), R.drawable.mb_ic_cross, t.getCurrentTextColor(), size(t)));
	}

	/** the tick, then the line («✓ Готово к игре») */
	public static void checkBefore(TextView t, CharSequence rest) {
		SpannableStringBuilder sb = new SpannableStringBuilder(icon(t.getContext(), R.drawable.mb_ic_check, t.getCurrentTextColor(), size(t)));
		sb.append("  ").append(rest);
		t.setText(sb);
	}

	// ------------------------------------------------------------------ UX/UI decision 6 (2026-12-19)

	/**
	 * Emoji and text signs that the interface used as icons, and their line icons (one icon for one meaning).
	 * Not here on purpose: «✕ ○ △ □» (PlayStation buttons — a cross is drawn only where a caller asks for it,
	 * see {@link #cross}), game text and the user's own data.
	 */
	private static final String[][] MAP = {
			{"\u26A0\uFE0F", "warning"}, {"\u26A0", "warning"},
			{"\u2605", "star_full"}, {"\u2606", "star"},
			{"\u270E", "edit"},
			{"\uD83D\uDCF6", "wifi"},
			{"\u2601\uFE0E", "cloud"}, {"\u2601\uFE0F", "cloud"}, {"\u2601", "cloud"},
			{"\u2699\uFE0F", "gear"}, {"\u2699", "gear"},
			{"\uD83D\uDC41\uFE0F", "eye"}, {"\uD83D\uDC41", "eye"},
			{"\u2713", "check"},
			{"\uD83D\uDCBE", "save"}, {"\uD83D\uDCE6", "box"},
			{"\u275A\u275A", "pause"}, {"\u25B6\uFE0F", "play"}, {"\u25B6", "play"},
			{"\uD83D\uDCFA", "tv"}, {"\u271A", "plus"}, {"\u2795", "plus"},
			{"\uD83D\uDD0D", "search"}, {"\uD83D\uDD0B", "battery"}, {"\uD83D\uDD12", "lock"},
			{"\uD83D\uDCC2", "folder"}, {"\uD83C\uDFAE", "pad"}, {"\uD83D\uDC65", "players"},
			{"\uD83C\uDF10", "globe"}, {"\uD83D\uDCF1", "phone"}, {"\uD83D\uDD17", "link"},
			{"\uD83D\uDCBF", "disc"}, {"\u270B", "hand"}, {"\u23F3", "hourglass"},
			{"\u25A6", "grid"}, {"\u25CE", "pointer"},
	};

	private static int res(String key) {
		switch (key) {
			case "warning": return R.drawable.mb_gl_warning;
			case "star_full": return R.drawable.mb_gl_star_full;
			case "star": return R.drawable.mb_gl_star;
			case "edit": return R.drawable.mb_gl_edit;
			case "wifi": return R.drawable.mb_p_ic_wifi;
			case "cloud": return R.drawable.mb_gl_cloud;
			case "gear": return R.drawable.mb_gl_gear;
			case "eye": return R.drawable.mb_gl_eye;
			case "check": return R.drawable.mb_ic_check;
			case "save": return R.drawable.mb_p_ic_save;
			case "box": return R.drawable.mb_gl_box;
			case "pause": return R.drawable.mb_gl_pause;
			case "play": return R.drawable.mb_gl_play;
			case "tv": return R.drawable.mb_gl_tv;
			case "plus": return R.drawable.mb_p_ic_plus;
			case "search": return R.drawable.mb_gl_search;
			case "battery": return R.drawable.mb_gl_battery;
			case "lock": return R.drawable.mb_gl_lock;
			case "folder": return R.drawable.mb_p_ic_folder;
			case "pad": return R.drawable.mb_g_ic_pad;
			case "players": return R.drawable.mb_p_ic_players;
			case "globe": return R.drawable.mb_p_ic_globe;
			case "phone": return R.drawable.mb_p_ic_phone;
			case "link": return R.drawable.mb_p_ic_link;
			case "disc": return R.drawable.mb_p_ic_disc;
			case "hand": return R.drawable.mb_p_ic_hand;
			case "hourglass": return R.drawable.mb_gl_hourglass;
			case "grid": return R.drawable.mb_gl_grid;
			case "pointer": return R.drawable.mb_gl_pointer;
			default: return 0;
		}
	}

	/** true when the text holds a sign of {@link #MAP} */
	public static boolean hasSign(CharSequence text) {
		if (text == null) return false;
		String s = text.toString();
		for (String[] m : MAP) if (s.contains(m[0])) return true;
		return false;
	}

	/** the text with each sign of {@link #MAP} drawn as its line icon (the colour and size given) */
	public static CharSequence iconize(Context c, CharSequence text, int color, int sizePx) {
		if (!hasSign(text)) return text;
		SpannableStringBuilder sb = new SpannableStringBuilder(text);
		for (String[] m : MAP) {
			int at;
			while ((at = sb.toString().indexOf(m[0])) >= 0) {
				Drawable d = c.getDrawable(res(m[1])); // no AndroidX (the :n64 process, licence rule)
				if (d == null) break;
				d = d.mutate();
				d.setTint(color);
				d.setBounds(0, 0, sizePx, sizePx);
				sb.replace(at, at + m[0].length(), "\uFFFC");
				sb.setSpan(new IconSpan(d), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
		}
		return sb;
	}

	/** the TextView's own text with its signs drawn as line icons, in its colour and size (call after both are set) */
	public static void iconize(TextView t) {
		CharSequence s = t.getText();
		if (!hasSign(s)) return;
		CharSequence cd = t.getContentDescription();
		t.setText(iconize(t.getContext(), s, t.getCurrentTextColor(), size(t)));
		// TalkBack reads the words, not «object replacement character»
		if (cd == null) t.setContentDescription(plain(s));
	}

	/** the text without the signs (for TalkBack and logs) */
	public static String plain(CharSequence text) {
		String s = String.valueOf(text);
		for (String[] m : MAP) s = s.replace(m[0], "");
		return s.trim().replaceAll("\\s{2,}", " ");
	}

	/** a drawn icon (no text) for a sign, in the TextView's colour and size: «✕» of a close button etc. */
	public static void iconOnly(TextView t, int drawableRes, CharSequence description) {
		t.setText(icon(t.getContext(), drawableRes, t.getCurrentTextColor(), size(t)));
		t.setContentDescription(description);
	}
}
