/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;


import java.util.HashMap;
import java.util.Map;

/**
 * FEATURE-03 Console Skins: the look of a game screen's on-screen controller, drawn by
 * {@link GamepadView} over the layout the user already has (positions, sizes, opacity, schemes and
 * the touch areas are never changed by a skin). One table per console: colours of the body plates
 * under the controls, the d-pad (cross or disc), the buttons and their marks; the variants are made
 * from that table by rules, so a new console needs only a new table (no code of its own).
 * <ul>
 * <li>{@link #DEFAULT}: Emuvo's look, unchanged (no skin object at all);</li>
 * <li>{@link #CLASSIC}: the console's own colours and controller shape (Emuvo's own drawing: no
 * logo, no trademark, no picture of a real device);</li>
 * <li>{@link #RETRO}, {@link #MODERN}, {@link #TRANSPARENT}: Development builds only
 * (BuildConfig.SKINS_EXTRA) until finished.</li>
 * </ul>
 */
public final class ConsoleSkin {
	public static final String DEFAULT = "default", CLASSIC = "classic", RETRO = "retro", MODERN = "modern",
			TRANSPARENT = "transparent";

	/** the variants this build offers, in menu order */
	public static String[] variants() {
		// FP06 §4 (owner): Console Skins only in Development; Production draws Emuvo's standard controls (the
		// skins chosen earlier stay in the file, untouched, and come back in Development)
		if (!BuildConfig.SKINS) return new String[]{DEFAULT};
		return BuildConfig.SKINS_EXTRA ? new String[]{DEFAULT, CLASSIC, RETRO, MODERN, TRANSPARENT}
				: new String[]{DEFAULT, CLASSIC};
	}

	public static boolean offered(String v) {
		if (v == null) return false;
		for (String s : variants()) if (s.equals(v)) return true;
		return false;
	}

	public final String variant;
	public final Platform platform;
	/** body plates under the d-pad, the buttons and START/SELECT (0: none) */
	public int plate, plateEdge;
	/** plate corner, as a part of the plate's shorter side (0.5 = pill / circle) */
	public float plateRound = 0.5f;
	/** how far a plate reaches past its controls, in button radii */
	public float platePad = 0.35f;
	/** the d-pad: a cross (true) or a round disc with arrows */
	public boolean dpadCross = true;
	public int dpad, dpadMark, dpadPressed;
	/** buttons: base colour, label colour, a colour per label (face buttons), pressed tint */
	public int button, buttonText, pressed, pressedText;
	public final Map<String, Integer> buttonColor = new HashMap<>();
	public final Map<String, Integer> labelColor = new HashMap<>();
	/** shoulders and START / SELECT */
	public int shoulder, center, centerText;
	/** sticks */
	public int stickBase, stickKnob;
	/** outline of every element (0: none) and its width in dp */
	public int outline;
	public float outlineDp = 1.2f;
	/** labels drawn as shapes (△ ○ ✕ □) instead of letters */
	public boolean shapes;
	/** a soft light on the top of each button (a moulded look) */
	public boolean gloss = true;
	/** opacity of everything (1 = as the pad's own opacity) */
	public float alpha = 1f;
	/** the label of the biggest face button (GameCube A, Wii A): drawn 30 % larger */
	public String bigButton;

	private ConsoleSkin(String variant, Platform platform) {
		this.variant = variant;
		this.platform = platform;
	}

	/** The skin of a variant for a console; null for {@link #DEFAULT} (Emuvo's own drawing). */
	public static ConsoleSkin of(String variant, Platform p) {
		if (variant == null || DEFAULT.equals(variant) || p == null || !offered(variant)) return null;
		ConsoleSkin s = classic(p);
		switch (variant) {
			case RETRO:
				// a classic cream / brown case for every console
				s = new ConsoleSkin(RETRO, p).copyFrom(s);
				s.plate = 0xFFD9CFB4;
				s.plateEdge = 0xFF8C7B5A;
				s.dpad = 0xFF3B3328;
				s.dpadMark = 0xFF8C7B5A;
				s.button = 0xFF7A2E2A;
				s.buttonText = 0xFFF3E9D2;
				s.buttonColor.clear();
				s.labelColor.clear();
				s.shapes = false;
				s.shoulder = 0xFF5E5240;
				s.center = 0xFF5E5240;
				s.centerText = 0xFFF3E9D2;
				s.stickBase = 0xFF5E5240;
				s.stickKnob = 0xFF3B3328;
				s.outline = 0xFF3B3328;
				return s;
			case MODERN:
				// minimal: no body, flat dark controls, thin light outline
				s = new ConsoleSkin(MODERN, p).copyFrom(s);
				s.plate = 0;
				s.dpad = 0xFF1F2328;
				s.dpadMark = 0xFFE6E9EF;
				s.button = 0xFF1F2328;
				s.buttonText = 0xFFE6E9EF;
				s.buttonColor.clear();
				s.shoulder = 0xFF1F2328;
				s.center = 0xFF1F2328;
				s.centerText = 0xFFE6E9EF;
				s.outline = 0xB3FFFFFF;
				s.outlineDp = 1f;
				s.gloss = false;
				return s;
			case TRANSPARENT:
				// outlines and marks only: the game shows through
				s = new ConsoleSkin(TRANSPARENT, p).copyFrom(s);
				s.plate = 0;
				s.alpha = 0.45f;
				s.outline = 0xFFFFFFFF;
				s.gloss = false;
				return s;
			default:
				return s;
		}
	}

	private ConsoleSkin copyFrom(ConsoleSkin o) {
		plate = o.plate;
		plateEdge = o.plateEdge;
		plateRound = o.plateRound;
		platePad = o.platePad;
		dpadCross = o.dpadCross;
		dpad = o.dpad;
		dpadMark = o.dpadMark;
		dpadPressed = o.dpadPressed;
		button = o.button;
		buttonText = o.buttonText;
		pressed = o.pressed;
		pressedText = o.pressedText;
		buttonColor.putAll(o.buttonColor);
		labelColor.putAll(o.labelColor);
		shoulder = o.shoulder;
		center = o.center;
		centerText = o.centerText;
		stickBase = o.stickBase;
		stickKnob = o.stickKnob;
		outline = o.outline;
		outlineDp = o.outlineDp;
		shapes = o.shapes;
		gloss = o.gloss;
		alpha = o.alpha;
		bigButton = o.bigButton;
		return this;
	}

	/** PlayStation marks: green △, red ○, blue ✕, pink □ on dark buttons. */
	private void playStationMarks() {
		shapes = true;
		labelColor.put("△", 0xFF3BC9A6);
		labelColor.put("○", 0xFFF2546B);
		labelColor.put("✕", 0xFF7FA6F5);
		labelColor.put("□", 0xFFF07AC8);
	}

	/** The table of each console (Classic). */
	private static ConsoleSkin classic(Platform p) {
		ConsoleSkin s = new ConsoleSkin(CLASSIC, p);
		// common defaults: a dark controller
		s.plate = 0xFF2A2D33;
		s.plateEdge = 0xFF14161A;
		s.dpad = 0xFF1B1D21;
		s.dpadMark = 0xFF6B717C;
		s.dpadPressed = 0xFFFFFFFF;
		s.button = 0xFF3A3E46;
		s.buttonText = 0xFFFFFFFF;
		s.pressed = 0xFFFFFFFF;
		s.pressedText = 0xFF000000;
		s.shoulder = 0xFF3A3E46;
		s.center = 0xFF3A3E46;
		s.centerText = 0xFFDDE1E8;
		s.stickBase = 0xFF1B1D21;
		s.stickKnob = 0xFF4A4F58;
		s.outline = 0x66000000;
		switch (p) {
			case GBA:
				// indigo handheld, wide rounded wings, dark buttons
				s.plate = 0xFF4B3F96;
				s.plateEdge = 0xFF2E2563;
				s.plateRound = 0.42f;
				s.dpad = 0xFF26222E;
				s.dpadMark = 0xFF8A82B8;
				s.button = 0xFF2E2840;
				s.buttonText = 0xFFD8D2F2;
				s.shoulder = 0xFF8F87BF;
				s.center = 0xFF2E2840;
				s.centerText = 0xFFD8D2F2;
				break;
			case PSX:
				// light grey controller, grey buttons with coloured marks
				s.plate = 0xFFC4C6CC;
				s.plateEdge = 0xFF8E9199;
				s.dpad = 0xFF9DA1A9;
				s.dpadMark = 0xFF5B5F68;
				s.button = 0xFF8E929B;
				s.shoulder = 0xFF9DA1A9;
				s.center = 0xFF5B5F68;
				s.centerText = 0xFFE9EBEF;
				s.stickBase = 0xFF4A4D54;
				s.stickKnob = 0xFF2E3035;
				s.playStationMarks();
				s.labelColor.put("△", 0xFF138A6E);
				s.labelColor.put("○", 0xFFD12E46);
				s.labelColor.put("✕", 0xFF3D5FC4);
				s.labelColor.put("□", 0xFFC2479C);
				s.button = 0xFFE2E4E8;
				break;
			case MEGADRIVE:
				// black three-button pad: a round d-pad, black buttons in a slanted row
				s.plate = 0xFF141414;
				s.plateEdge = 0xFF3A3A3A;
				s.dpadCross = false;
				s.dpad = 0xFF262626;
				s.dpadMark = 0xFF7A7A7A;
				s.button = 0xFF262626;
				s.buttonText = 0xFFE0E0E0;
				s.center = 0xFF2E2E2E;
				s.shoulder = 0xFF2E2E2E;
				break;
			case SNES:
				// light grey pad, the four coloured buttons, purple-grey START/SELECT
				s.plate = 0xFFCFCFD8;
				s.plateEdge = 0xFF9898A6;
				s.dpad = 0xFF2E2E33;
				s.dpadMark = 0xFF8B8B95;
				s.buttonColor.put("A", 0xFFD22E2E);
				s.buttonColor.put("B", 0xFFE8C21E);
				s.buttonColor.put("X", 0xFF2E5FD2);
				s.buttonColor.put("Y", 0xFF2E9E4A);
				s.shoulder = 0xFFA9A9B5;
				s.center = 0xFF6E6A86;
				break;
			case PSP:
				// glossy black handheld, symbols in colour
				s.plate = 0xFF121315;
				s.plateEdge = 0xFF3C3F45;
				s.dpad = 0xFF1E2024;
				s.dpadMark = 0xFF8A9099;
				s.button = 0xFF1E2024;
				s.shoulder = 0xFF2A2D32;
				s.center = 0xFF2A2D32;
				s.playStationMarks();
				break;
			case N64:
				// grey three-handled pad: blue A, green B, yellow C buttons, red START
				s.plate = 0xFF8D9096;
				s.plateEdge = 0xFF5C5F65;
				s.dpad = 0xFF3D4046;
				s.dpadMark = 0xFF9EA2A9;
				s.button = 0xFFE8C21E;
				s.buttonText = 0xFF3D3300;
				s.buttonColor.put("A", 0xFF2E63D2);
				s.buttonColor.put("B", 0xFF2E9E4A);
				s.labelColor.put("A", 0xFFFFFFFF);
				s.labelColor.put("B", 0xFFFFFFFF);
				s.shoulder = 0xFF6E7177;
				s.center = 0xFFC62828;
				s.centerText = 0xFFFFFFFF;
				s.stickBase = 0xFF5C5F65;
				s.stickKnob = 0xFF3D4046;
				break;
			case NDS:
				// silver handheld, dark grey buttons
				s.plate = 0xFFC8CCD3;
				s.plateEdge = 0xFF8C9099;
				s.dpad = 0xFF3C4048;
				s.dpadMark = 0xFFA4A9B2;
				s.button = 0xFF505560;
				s.shoulder = 0xFFA4A9B2;
				s.center = 0xFF505560;
				break;
			case DREAMCAST:
				// white pad: red A, blue B, yellow X, green Y, black cross
				s.plate = 0xFFEDEDED;
				s.plateEdge = 0xFFB5B5B5;
				s.dpad = 0xFF222222;
				s.dpadMark = 0xFF8A8A8A;
				s.buttonColor.put("A", 0xFFD22E2E);
				s.buttonColor.put("B", 0xFF2E63D2);
				s.buttonColor.put("X", 0xFFE8C21E);
				s.buttonColor.put("Y", 0xFF2E9E4A);
				s.shoulder = 0xFFC9C9C9;
				s.center = 0xFF4A4A4A;
				s.stickBase = 0xFFC9C9C9;
				s.stickKnob = 0xFF8A8A8A;
				break;
			case PS2:
				// black dual-stick pad, symbols in colour
				s.plate = 0xFF1C1D20;
				s.plateEdge = 0xFF45484E;
				s.dpad = 0xFF2A2C30;
				s.dpadMark = 0xFF8A9099;
				s.button = 0xFF2A2C30;
				s.shoulder = 0xFF2A2C30;
				s.center = 0xFF2A2C30;
				s.stickBase = 0xFF2A2C30;
				s.stickKnob = 0xFF111214;
				s.playStationMarks();
				break;
			case GAMECUBE:
				// indigo pad: big green A, red B, grey X / Y, yellow C stick, purple Z
				s.plate = 0xFF4A3F91;
				s.plateEdge = 0xFF2C2560;
				s.dpad = 0xFF2C2560;
				s.dpadMark = 0xFF9C93D6;
				s.button = 0xFFB9B9C9;
				s.buttonText = 0xFF2C2560;
				s.buttonColor.put("A", 0xFF2EA65A);
				s.buttonColor.put("B", 0xFFD22E2E);
				s.labelColor.put("A", 0xFFFFFFFF);
				s.labelColor.put("B", 0xFFFFFFFF);
				s.buttonColor.put("Z", 0xFF7A5CC9);
				s.labelColor.put("Z", 0xFFFFFFFF);
				s.shoulder = 0xFF8F87BF;
				s.center = 0xFF2C2560;
				s.stickBase = 0xFF2C2560;
				s.stickKnob = 0xFFB9B9C9;
				s.bigButton = "A";
				break;
			case WII:
				// white remote: white buttons with grey marks, a big A
				s.plate = 0xFFF1F2F4;
				s.plateEdge = 0xFFBFC3CA;
				s.dpad = 0xFFD6D9DE;
				s.dpadMark = 0xFF6A707A;
				s.dpadPressed = 0xFF3AA0E8;
				s.button = 0xFFFFFFFF;
				s.buttonText = 0xFF4A505A;
				s.pressed = 0xFF3AA0E8;
				s.pressedText = 0xFFFFFFFF;
				s.shoulder = 0xFFE3E5E9;
				s.center = 0xFFE3E5E9;
				s.centerText = 0xFF4A505A;
				s.stickBase = 0xFFE3E5E9;
				s.stickKnob = 0xFFB0B5BD;
				s.outline = 0x66404650;
				s.bigButton = "A";
				break;
			case JAVA:
				// a classic keypad phone (the Java keys read this table: MbKeys)
				s.plate = 0xFF2B2E33;
				s.plateEdge = 0xFF55595F;
				s.button = 0xFFC9CDD3;
				s.buttonText = 0xFF1E2126;
				s.pressed = 0xFF7CC4FF;
				s.center = 0xFF4CAF50; // left soft key: the green "call" colour
				s.shoulder = 0xFFE53935; // right soft key: the red one
				s.dpad = 0xFF8D939C;
				s.dpadMark = 0xFF2B2E33;
				break;
			default:
				break;
		}
		return s;
	}

	/** The colour of a face button. */
	public int buttonColor(String label) {
		Integer c = buttonColor.get(label);
		return c != null ? c : button;
	}

	/** The colour of a button's mark. */
	public int labelColor(String label) {
		Integer c = labelColor.get(label);
		return c != null ? c : buttonText;
	}
}
