/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.retro;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import app.emuvo.common.Platform;

/**
 * Package C+D (2026-12-07): Emuvo's on-screen keyboard for home computers (Commodore 64, Amiga,
 * ZX Spectrum). Each key sends the libretro key code the core's own keymap reads (RETROK_*) through
 * libmbgl ({@link GlShim#key}), which LibretroDroid 0.14 cannot pass on. The layouts follow each
 * computer's keyboard (its key names; the PC key the core's positional keymap puts there).
 * <ul>
 * <li>a key is pressed while the finger is on it (several at once: multi-touch);</li>
 * <li>a modifier (SHIFT, CTRL, C=, CAPS / SYMBOL SHIFT, ALT, AMIGA) tapped is held for the next key;
 * tapped twice it stays locked until tapped again;</li>
 * <li>a long press on any other key keeps it held (a game that wants a key held down) until it is
 * tapped again.</li>
 * </ul>
 * Drawn in the game screen's graphite colours over the lower part of the game, in portrait and landscape.
 */
public class KeyboardView extends View {

	// libretro key codes (libretro.h, enum retro_key)
	static final int K_BACKSPACE = 8, K_TAB = 9, K_RETURN = 13, K_ESCAPE = 27, K_SPACE = 32, K_QUOTE = 39,
			K_COMMA = 44, K_MINUS = 45, K_PERIOD = 46, K_SLASH = 47, K_SEMICOLON = 59, K_EQUALS = 61,
			K_LEFTBRACKET = 91, K_BACKSLASH = 92, K_RIGHTBRACKET = 93, K_BACKQUOTE = 96, K_DELETE = 127,
			K_UP = 273, K_DOWN = 274, K_RIGHT = 275, K_LEFT = 276, K_INSERT = 277, K_HOME = 278, K_END = 279,
			K_PAGEUP = 280, K_PAGEDOWN = 281, K_F1 = 282, K_CAPSLOCK = 301, K_RSHIFT = 303, K_LSHIFT = 304,
			K_RCTRL = 305, K_LCTRL = 306, K_RALT = 307, K_LALT = 308, K_LSUPER = 311, K_RSUPER = 312;
	// libretro modifier bits (RETROKMOD_*)
	static final int MOD_SHIFT = 1, MOD_CTRL = 2, MOD_ALT = 4, MOD_META = 8;
	/** a key held like a modifier that is not one of libretro's (the C64's CTRL) */
	static final int MOD_STICKY = 16;

	/** One key: its label, libretro code, width in key units, the modifier bit it is (0: none). */
	static final class Key {
		final String label;
		final int code;
		final float width;
		final int mod;
		final RectF box = new RectF();
		/** 0 up, 1 pressed (finger), 2 held (long press / modifier for the next key), 3 locked */
		int state;
		int pointer = -1;

		Key(String label, int code, float width, int mod) {
			this.label = label;
			this.code = code;
			this.width = width;
			this.mod = mod;
		}
	}

	/** A key event the view sends (for a test: the same calls as GlShim.key). */
	public interface Sink {
		void key(int code, boolean down, int character, int mods);
	}

	private final List<List<Key>> rows = new ArrayList<>();
	private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG), textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final float dp;
	private Sink sink = GlShim::key;
	private Runnable onClose;
	private final Platform platform;
	private final Runnable longPress = this::onLongPress;
	private Key pendingLong;

	public KeyboardView(Context c, Platform p) {
		super(c);
		platform = p;
		dp = c.getResources().getDisplayMetrics().density;
		textPaint.setColor(0xFFE6E9EE);
		textPaint.setTextAlign(Paint.Align.CENTER);
		build(p);
		setContentDescription("keyboard");
	}

	public void setSink(Sink s) {
		sink = s;
	}

	/** The «close» key (✕): hides the keyboard (keys held are let go). */
	public void setOnClose(Runnable r) {
		onClose = r;
	}

	public Platform platform() {
		return platform;
	}

	// ------------------------------------------------------------------ layouts

	private List<Key> row() {
		List<Key> r = new ArrayList<>();
		rows.add(r);
		return r;
	}

	private static Key k(String label, int code) {
		return new Key(label, code, 1f, 0);
	}

	private static Key k(String label, int code, float w) {
		return new Key(label, code, w, 0);
	}

	private static Key mod(String label, int code, float w, int bit) {
		return new Key(label, code, w, bit);
	}

	private void letters(List<Key> r, String s) {
		for (char ch : s.toCharArray()) {
			if (ch >= 'A' && ch <= 'Z') r.add(k(String.valueOf(ch), ch - 'A' + 'a'));
			else if (ch >= '0' && ch <= '9') r.add(k(String.valueOf(ch), ch));
		}
	}

	private void build(Platform p) {
		rows.clear();
		switch (p) {
			case ZX: {
				// ZX Spectrum (Fuse): 40 keys; CAPS SHIFT = Shift, SYMBOL SHIFT = Ctrl (Fuse's keymap)
				List<Key> r1 = row();
				letters(r1, "1234567890");
				List<Key> r2 = row();
				letters(r2, "QWERTYUIOP");
				List<Key> r3 = row();
				letters(r3, "ASDFGHJKL");
				r3.add(k("ENTER", K_RETURN, 1.6f));
				List<Key> r4 = row();
				r4.add(mod("CAPS", K_LSHIFT, 1.5f, MOD_SHIFT));
				letters(r4, "ZXCVBNM");
				r4.add(mod("SYM", K_LCTRL, 1.5f, MOD_CTRL));
				List<Key> r5 = row();
				r5.add(k("DEL", K_BACKSPACE, 1.4f));
				r5.add(k("←", K_LEFT));
				r5.add(k("↓", K_DOWN));
				r5.add(k("↑", K_UP));
				r5.add(k("→", K_RIGHT));
				r5.add(k("SPACE", K_SPACE, 3.4f));
				r5.add(k("✕", -1, 1.2f));
				break;
			}
			case CPC: {
				// Amstrad CPC (CrocoDS keymap): COPY = Alt, CLR is not mapped by the core
				List<Key> r1 = row();
				r1.add(k("ESC", K_ESCAPE, 1.2f));
				letters(r1, "1234567890");
				r1.add(k("-", K_MINUS));
				r1.add(k("^", K_EQUALS));
				r1.add(k("DEL", K_BACKSPACE, 1.3f));
				List<Key> r2 = row();
				r2.add(k("TAB", K_TAB, 1.4f));
				letters(r2, "QWERTYUIOP");
				r2.add(k("@", K_LEFTBRACKET));
				r2.add(k("[", K_RIGHTBRACKET));
				r2.add(k("RETURN", K_RETURN, 1.6f));
				List<Key> r3 = row();
				r3.add(k("CAPS", K_CAPSLOCK, 1.5f));
				letters(r3, "ASDFGHJKL");
				r3.add(k(":", K_SEMICOLON));
				r3.add(k("\u2191", K_UP));
				List<Key> r4 = row();
				r4.add(mod("SHIFT", K_LSHIFT, 1.6f, MOD_SHIFT));
				letters(r4, "ZXCVBNM");
				r4.add(k(",", K_COMMA));
				r4.add(k(".", K_PERIOD));
				r4.add(k("\u2190", K_LEFT));
				r4.add(k("\u2193", K_DOWN));
				r4.add(k("\u2192", K_RIGHT));
				List<Key> r5 = row();
				r5.add(mod("CTRL", K_LCTRL, 1.4f, MOD_CTRL));
				r5.add(k("COPY", K_LALT, 1.4f));
				r5.add(k("SPACE", K_SPACE, 5f));
				r5.add(k("ENTER", K_RETURN, 1.6f));
				r5.add(k("\u2715", -1, 1.2f));
				break;
			}
			case MSX: {
				// MSX (openMSX's PC keymap): STOP = F8, SELECT = F7, GRAPH = left Alt, CODE = right Alt,
				// F6-F10 are SHIFT + F1-F5 on the MSX itself
				List<Key> r1 = row();
				for (int i = 0; i < 5; i++) r1.add(k("F" + (i + 1), K_F1 + i, 1.2f));
				r1.add(k("STOP", K_F1 + 7, 1.2f));
				r1.add(k("SEL", K_F1 + 6, 1.2f));
				r1.add(k("HOME", K_HOME, 1.2f));
				r1.add(k("INS", K_INSERT, 1.1f));
				r1.add(k("DEL", K_DELETE, 1.1f));
				List<Key> r2 = row();
				r2.add(k("ESC", K_ESCAPE, 1.2f));
				letters(r2, "1234567890");
				r2.add(k("-", K_MINUS));
				r2.add(k("^", K_EQUALS));
				r2.add(k("BS", K_BACKSPACE, 1.3f));
				List<Key> r3 = row();
				r3.add(k("TAB", K_TAB, 1.4f));
				letters(r3, "QWERTYUIOP");
				r3.add(k("@", K_LEFTBRACKET));
				r3.add(k("[", K_RIGHTBRACKET));
				r3.add(k("RETURN", K_RETURN, 1.6f));
				List<Key> r4 = row();
				r4.add(mod("CTRL", K_LCTRL, 1.5f, MOD_CTRL));
				letters(r4, "ASDFGHJKL");
				r4.add(k(";", K_SEMICOLON));
				r4.add(k(":", K_QUOTE));
				r4.add(k("]", K_BACKSLASH));
				r4.add(k("\u2191", K_UP));
				List<Key> r5 = row();
				r5.add(mod("SHIFT", K_LSHIFT, 1.6f, MOD_SHIFT));
				letters(r5, "ZXCVBNM");
				r5.add(k(",", K_COMMA));
				r5.add(k(".", K_PERIOD));
				r5.add(k("/", K_SLASH));
				r5.add(k("\u2190", K_LEFT));
				r5.add(k("\u2193", K_DOWN));
				r5.add(k("\u2192", K_RIGHT));
				List<Key> r6 = row();
				r6.add(k("CAPS", K_CAPSLOCK, 1.3f));
				r6.add(mod("GRAPH", K_LALT, 1.4f, MOD_ALT));
				r6.add(k("SPACE", K_SPACE, 5f));
				r6.add(k("CODE", K_RALT, 1.4f));
				r6.add(k("\u2715", -1, 1.2f));
				break;
			}
			case APPLE2: {
				// Apple II / IIe (AppleWin: ASCII keys; Open Apple = left Alt, Solid Apple = right Alt)
				List<Key> r1 = row();
				r1.add(k("ESC", K_ESCAPE, 1.2f));
				letters(r1, "1234567890");
				r1.add(k("-", K_MINUS));
				r1.add(k("=", K_EQUALS));
				r1.add(k("DELETE", K_BACKSPACE, 1.6f));
				List<Key> r2 = row();
				r2.add(k("TAB", K_TAB, 1.4f));
				letters(r2, "QWERTYUIOP");
				r2.add(k("[", K_LEFTBRACKET));
				r2.add(k("]", K_RIGHTBRACKET));
				r2.add(k("RETURN", K_RETURN, 1.8f));
				List<Key> r3 = row();
				r3.add(mod("CTRL", K_LCTRL, 1.5f, MOD_CTRL));
				letters(r3, "ASDFGHJKL");
				r3.add(k(";", K_SEMICOLON));
				r3.add(k("'", K_QUOTE));
				r3.add(k("\u2191", K_UP));
				List<Key> r4 = row();
				r4.add(mod("SHIFT", K_LSHIFT, 1.8f, MOD_SHIFT));
				letters(r4, "ZXCVBNM");
				r4.add(k(",", K_COMMA));
				r4.add(k(".", K_PERIOD));
				r4.add(k("/", K_SLASH));
				r4.add(k("\u2190", K_LEFT));
				r4.add(k("\u2193", K_DOWN));
				r4.add(k("\u2192", K_RIGHT));
				List<Key> r5 = row();
				r5.add(k("CAPS", K_CAPSLOCK, 1.3f));
				r5.add(k("OPEN", K_LALT, 1.3f));
				r5.add(k("SPACE", K_SPACE, 6f));
				r5.add(k("SOLID", K_RALT, 1.3f));
				r5.add(k("\u2715", -1, 1.2f));
				break;
			}
			case C128: case VIC20: case PLUS4: // (Dev 2026-12-20) VICE's other machines: the C64's
			case C64: {
				// Commodore 64 (VICE x64sc positional keymap): RUN/STOP = Esc, CTRL = Tab, C= = left
				// Ctrl, RESTORE = Page Up, CLR/HOME = Home, INST/DEL = Backspace, £ = Insert, ← = `
				List<Key> r1 = row();
				r1.add(k("←", K_BACKQUOTE));
				letters(r1, "1234567890");
				r1.add(k("+", K_MINUS));
				r1.add(k("−", K_EQUALS));
				r1.add(k("£", K_INSERT));
				r1.add(k("DEL", K_BACKSPACE, 1.3f));
				List<Key> r2 = row();
				r2.add(mod("CTRL", K_TAB, 1.4f, MOD_STICKY));
				letters(r2, "QWERTYUIOP");
				r2.add(k("@", K_LEFTBRACKET));
				r2.add(k("*", K_RIGHTBRACKET));
				r2.add(k("HOME", K_HOME, 1.3f));
				List<Key> r3 = row();
				r3.add(k("STOP", K_ESCAPE, 1.4f));
				letters(r3, "ASDFGHJKL");
				r3.add(k(":", K_SEMICOLON));
				r3.add(k(";", K_QUOTE));
				r3.add(k("=", K_BACKSLASH));
				r3.add(k("RETURN", K_RETURN, 1.7f));
				List<Key> r4 = row();
				r4.add(mod("C=", K_LCTRL, 1.2f, MOD_CTRL));
				r4.add(mod("SHIFT", K_LSHIFT, 1.5f, MOD_SHIFT));
				letters(r4, "ZXCVBNM");
				r4.add(k(",", K_COMMA));
				r4.add(k(".", K_PERIOD));
				r4.add(k("/", K_SLASH));
				r4.add(k("↑↓", K_DOWN));
				r4.add(k("←→", K_RIGHT));
				List<Key> r5 = row();
				r5.add(k("F1", K_F1));
				r5.add(k("F3", K_F1 + 2));
				r5.add(k("F5", K_F1 + 4));
				r5.add(k("F7", K_F1 + 6));
				r5.add(k("SPACE", K_SPACE, 4.5f));
				r5.add(k("RESTORE", K_PAGEUP, 1.8f));
				r5.add(k("✕", -1, 1.2f));
				break;
			}
			default: {
				// Amiga (PUAE): the Amiga 500 keyboard on PC codes (AMIGA keys = Super, HELP = End)
				List<Key> r1 = row();
				r1.add(k("ESC", K_ESCAPE, 1.2f));
				for (int i = 0; i < 10; i++) r1.add(k("F" + (i + 1), K_F1 + i));
				r1.add(k("DEL", K_DELETE));
				r1.add(k("HELP", K_END, 1.2f));
				List<Key> r2 = row();
				r2.add(k("`", K_BACKQUOTE));
				letters(r2, "1234567890");
				r2.add(k("-", K_MINUS));
				r2.add(k("=", K_EQUALS));
				r2.add(k("←", K_BACKSPACE, 1.4f));
				List<Key> r3 = row();
				r3.add(k("TAB", K_TAB, 1.4f));
				letters(r3, "QWERTYUIOP");
				r3.add(k("[", K_LEFTBRACKET));
				r3.add(k("]", K_RIGHTBRACKET));
				r3.add(k("RETURN", K_RETURN, 1.6f));
				List<Key> r4 = row();
				r4.add(mod("CTRL", K_LCTRL, 1.2f, MOD_CTRL));
				letters(r4, "ASDFGHJKL");
				r4.add(k(";", K_SEMICOLON));
				r4.add(k("'", K_QUOTE));
				r4.add(k("\\", K_BACKSLASH));
				r4.add(k("↑", K_UP));
				List<Key> r5 = row();
				r5.add(mod("SHIFT", K_LSHIFT, 1.6f, MOD_SHIFT));
				letters(r5, "ZXCVBNM");
				r5.add(k(",", K_COMMA));
				r5.add(k(".", K_PERIOD));
				r5.add(k("/", K_SLASH));
				r5.add(k("←", K_LEFT));
				r5.add(k("↓", K_DOWN));
				r5.add(k("→", K_RIGHT));
				List<Key> r6 = row();
				r6.add(mod("ALT", K_LALT, 1.2f, MOD_ALT));
				r6.add(mod("A", K_LSUPER, 1.2f, MOD_META));
				r6.add(k("SPACE", K_SPACE, 6f));
				r6.add(mod("A", K_RSUPER, 1.2f, MOD_META));
				r6.add(mod("ALT", K_RALT, 1.2f, MOD_ALT));
				r6.add(k("✕", -1, 1.2f));
				break;
			}
		}
	}

	/** The keys (for tests and the settings map). */
	public List<List<Key>> rows() {
		return rows;
	}

	// ------------------------------------------------------------------ size and drawing

	/** Height wanted for a width: rows of keys about as high as wide, at most ~45 % of the screen. */
	public int heightFor(int width, int screenHeight) {
		float units = 0;
		for (List<Key> r : rows) {
			float u = 0;
			for (Key k : r) u += k.width;
			units = Math.max(units, u);
		}
		float key = width / units;
		int h = (int) (rows.size() * Math.min(key * 0.9f, 46 * dp));
		return Math.min(h, (int) (screenHeight * 0.45f));
	}

	@Override
	protected void onSizeChanged(int w, int h, int ow, int oh) {
		float gap = 3 * dp;
		float rowH = (float) h / rows.size();
		for (int i = 0; i < rows.size(); i++) {
			List<Key> r = rows.get(i);
			float units = 0;
			for (Key k : r) units += k.width;
			float unit = (w - gap) / units;
			float x = gap / 2;
			for (Key k : r) {
				k.box.set(x + gap / 2, i * rowH + gap / 2, x + k.width * unit - gap / 2, (i + 1) * rowH - gap / 2);
				x += k.width * unit;
			}
		}
		textPaint.setTextSize(Math.min(rowH * 0.36f, 15 * dp));
	}

	@Override
	protected void onDraw(Canvas c) {
		c.drawColor(0xCC15181D);
		float r = 6 * dp;
		for (List<Key> row : rows) {
			for (Key k : row) {
				keyPaint.setColor(k.state == 1 ? 0xFF6B7380 : k.state == 2 ? 0xFF4F6E8F : k.state == 3 ? 0xFF2F7E8C
						: k.mod != 0 || k.code < 0 ? 0xF0353A42 : 0xF02A2E35);
				c.drawRoundRect(k.box, r, r, keyPaint);
				c.drawText(k.label, k.box.centerX(), k.box.centerY() - (textPaint.descent() + textPaint.ascent()) / 2, textPaint);
			}
		}
	}

	// ------------------------------------------------------------------ touch

	private Key at(float x, float y) {
		for (List<Key> row : rows) for (Key k : row) if (k.box.contains(x, y)) return k;
		return null;
	}

	/** The modifier bits of every modifier key held or locked now. */
	int mods() {
		int m = 0;
		for (List<Key> row : rows) for (Key k : row) if (k.mod != 0 && k.state != 0) m |= k.mod;
		return m & 0xF;
	}

	private int character(Key k) {
		boolean shift = (mods() & MOD_SHIFT) != 0;
		if (k.code >= 'a' && k.code <= 'z') return shift ? k.code - 32 : k.code;
		if (k.code >= 32 && k.code < 127) return k.code;
		if (k.code == K_RETURN) return '\r';
		return 0;
	}

	private void send(Key k, boolean down) {
		if (k.code < 0) return;
		sink.key(k.code, down, down ? character(k) : 0, mods());
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		int a = e.getActionMasked();
		int i = e.getActionIndex();
		switch (a) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN: {
				Key k = at(e.getX(i), e.getY(i));
				if (k == null) return true;
				if (app.emuvo.common.Haptics.master(getContext()) && app.emuvo.common.Haptics.buttons(getContext()))
					performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); // FP06 §2
				if (k.code < 0) {
					releaseAll();
					if (onClose != null) onClose.run();
					return true;
				}
				if (k.mod != 0) {
					// a modifier: up -> held for the next key -> locked -> up
					if (k.state == 0) { k.state = 2; send(k, true); }
					else if (k.state == 2) k.state = 3;
					else { k.state = 0; send(k, false); }
					invalidate();
					return true;
				}
				if (k.state >= 2) {
					// a key held by a long press: this tap lets it go
					k.state = 0;
					send(k, false);
					invalidate();
					return true;
				}
				k.state = 1;
				k.pointer = e.getPointerId(i);
				send(k, true);
				pendingLong = k;
				removeCallbacks(longPress);
				postDelayed(longPress, 550);
				invalidate();
				return true;
			}
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
			case MotionEvent.ACTION_CANCEL: {
				int id = e.getPointerId(i);
				for (List<Key> row : rows) {
					for (Key k : row) {
						if (k.pointer != (a == MotionEvent.ACTION_CANCEL ? k.pointer : id) || k.state != 1) continue;
						k.pointer = -1;
						k.state = 0;
						send(k, false);
						if (pendingLong == k) { removeCallbacks(longPress); pendingLong = null; }
						// a modifier held for one key goes up after it
						for (List<Key> r2 : rows) for (Key m : r2) if (m.mod != 0 && m.state == 2) { m.state = 0; send(m, false); }
					}
				}
				invalidate();
				return true;
			}
			default:
				return true;
		}
	}

	private void onLongPress() {
		Key k = pendingLong;
		pendingLong = null;
		if (k == null || k.state != 1) return;
		// held: lifting the finger does not let it go, a second tap does
		k.state = 2;
		k.pointer = -1;
		if (app.emuvo.common.Haptics.master(getContext()) && app.emuvo.common.Haptics.buttons(getContext()))
			performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); // FP06 §2
		invalidate();
	}

	/** Every key and modifier let go (closing, pausing, leaving). */
	public void releaseAll() {
		removeCallbacks(longPress);
		pendingLong = null;
		for (List<Key> row : rows) {
			for (Key k : row) {
				if (k.state != 0) {
					k.state = 0;
					send(k, false);
				}
				k.pointer = -1;
			}
		}
		invalidate();
	}

	/** The key with this label (tests), or null. */
	Key keyLabelled(String label) {
		for (List<Key> row : rows) for (Key k : row) if (k.label.equals(label)) return k;
		return null;
	}

	/**
	 * Tests (debug builds, app.emuvo.test.TYPE): types a text by touching the keys on the screen — real
	 * touch events at the keys' centres, so the view, libmbgl and the core's keyboard are all on the way.
	 * Letters and digits by their key; ' ' SPACE, '\n' RETURN / ENTER; "{SHIFT}" style names touch that key.
	 */
	public void typeByTouch(String text, Runnable done) {
		typeByTouch(text, 110, done);
	}

	/** As above; each key held {@code holdMs} (over 550 ms: a long press, the key stays held). */
	public void typeByTouch(String text, int holdMs, Runnable done) {
		this.holdMs = holdMs;
		List<String> labels = new ArrayList<>();
		for (int i = 0; i < text.length(); i++) {
			char ch = text.charAt(i);
			if (ch == '{') {
				int e = text.indexOf('}', i);
				if (e > i) { labels.add(text.substring(i + 1, e)); i = e; continue; }
			}
			if (ch == ' ') labels.add("SPACE");
			else if (ch == '\n') labels.add(keyLabelled("RETURN") != null ? "RETURN" : "ENTER");
			else labels.add(String.valueOf(Character.toUpperCase(ch)));
		}
		touchNext(labels, 0, done);
	}

	private int holdMs = 110;

	private void touchNext(List<String> labels, int i, Runnable done) {
		if (i >= labels.size()) {
			if (done != null) done.run();
			return;
		}
		Key k = keyLabelled(labels.get(i));
		if (k == null) {
			android.util.Log.d("MBTEST", "keyboard: no key " + labels.get(i));
			touchNext(labels, i + 1, done);
			return;
		}
		long t = android.os.SystemClock.uptimeMillis();
		MotionEvent d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, k.box.centerX(), k.box.centerY(), 0);
		dispatchTouchEvent(d);
		d.recycle();
		postDelayed(() -> {
			long u = android.os.SystemClock.uptimeMillis();
			MotionEvent up = MotionEvent.obtain(t, u, MotionEvent.ACTION_UP, k.box.centerX(), k.box.centerY(), 0);
			dispatchTouchEvent(up);
			up.recycle();
			postDelayed(() -> touchNext(labels, i + 1, done), 90);
		}, holdMs);
	}
}
