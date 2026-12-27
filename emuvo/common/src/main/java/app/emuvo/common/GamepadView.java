/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.util.Log;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * On-screen controller drawn over the game. Each platform gets its own button set.
 * Groups (d-pad, face buttons, shoulders, start/select) can be dragged in edit mode;
 * their offsets, the size and the opacity are stored per game in {@link RetroSettings}.
 */
public class GamepadView extends View {
	public interface Listener {
		void onKey(int keyCode, boolean pressed);

		/** Analog stick position in [-1, 1]; right = second stick (e.g. N64 C-buttons). */
		void onStick(boolean right, float x, float y);

		void onLayoutEdited();

		/** The button editor opened (true) or closed (false): the game stays paused while it is open. */
		default void onEditMode(boolean editing) {
		}

		/** The buttons were hidden after a while without a touch (true) or shown again (false). */
		default void onIdleHidden(boolean hidden) {
		}

		/** A finger came down on a stick (right: the right stick or the camera area), before any move. */
		default void onStickTouched(boolean right) {
		}

		/**
		 * The game's speed in percent (UI-45: the speed-up / slow-down buttons, on screen or on a
		 * gamepad): 100 the console's own speed, more faster, less slower; {@link SpeedSupport#MAX}
		 * never comes here (an engine with only its own fast-forward gets 200). A screen that runs
		 * only one fast speed keeps its 2× key.
		 */
		default void onSpeed(int percent) {
			onKey(KEY_FAST_FORWARD, percent > 100 || percent == SpeedSupport.MAX);
		}

		/**
		 * FEATURE-40: a hotkey action (PadPlus.HK_*) from an on-screen button, a gamepad button or a combo;
		 * {@code down} false when it is let go (Rewind runs while held). True if the screen did it.
		 */
		default boolean onHotkey(int action, boolean down) {
			return false;
		}

		/**
		 * (CTRL-002) An input device went away while the game is on (a gamepad switched off, out of reach or
		 * unplugged; {@code deviceId} is its InputDevice id — the device itself is gone already). Android sends
		 * nothing more of its sticks, so a stick held at that moment would stay held: a game screen that reads a
		 * gamepad's sticks itself lets go of what that gamepad held.
		 */
		default void onInputDeviceGone(int deviceId) {
		}
	}

	/** GROUP_C: the N64 C buttons (their own group since the button editor; placed like the face buttons). */
	static final int GROUP_DPAD = 0, GROUP_FACE = 1, GROUP_SHOULDER = 2, GROUP_CENTER = 3, GROUP_C = 4, GROUPS = 5;

	private static class Button {
		final String label;
		final int keyCode;
		final int group;
		final float dx, dy; // position relative to the group anchor, in units of the button radius
		final int color;
		final float sizeFactor;
		final boolean pill;
		RectF bounds = new RectF();
		boolean pressed;
		/** a combo button: this key goes down and up with keyCode (0 = none) */
		int key2;
		/** a button of the small d-pad: dx / dy are from the small d-pad's centre */
		boolean mini;
		/**
		 * Package B: a button that holds a stick in one direction while pressed (1 left stick,
		 * 2 right stick; 0 none): keypad keys that a core reads from a stick (Intellivision's 1-9,
		 * ColecoVision's 9 and 0). keyCode is {@link #KEY_STICK}.
		 */
		int stick;
		float sx, sy;

		/** Key of this button in RetroSettings.detached. */
		String id() {
			return group + ":" + keyCode + ":" + label;
		}

		Button(String label, int keyCode, int group, float dx, float dy, int color, float sizeFactor, boolean pill) {
			this.label = label;
			this.keyCode = keyCode;
			this.group = group;
			this.dx = dx;
			this.dy = dy;
			this.color = color;
			this.sizeFactor = sizeFactor;
			this.pill = pill;
		}
	}

	private final List<Button> buttons = new ArrayList<>();

	// ---------------------------------------------------------------- FEATURE PACK 02: turbo, macros, hotkeys

	/** Turbo, macros and hotkey combos (PadPlus): one place for every engine. */
	public final PadPlus plus = new PadPlus();

	{
		// owner 2026-12-15: turbo / macros / combos in Development only (a screen that never calls setPlusEnabled too)
		if (!BuildConfig.INPUT_PLUS) plus.setEnabled(false);
	}
	/** this screen's turbo / macro / combo settings (the game's own file, else the console's) */
	private PadPlus.Config plusCfg = new PadPlus.Config();

	public PadPlus.Config plusConfig() {
		return plusCfg;
	}
	/** The hotkey actions this screen's engine really does (setHotkeys; HotkeyCaps), besides menu / pad / screenshot. */
	private int[] hotkeys = new int[0];

	/** The engine's hotkey actions (before setup): only these are offered and done. */
	public void setHotkeys(int... actions) {
		hotkeys = actions != null ? actions : new int[0];
	}

	/** Turbo, macros and combos on this screen (HotkeyCaps.plusOn for its engine). */
	public void setPlusEnabled(boolean on) {
		on &= BuildConfig.INPUT_PLUS;
		plusAllowed = on;
		plus.setEnabled(on);
	}

	private boolean plusAllowed = BuildConfig.INPUT_PLUS;

	public int[] hotkeys() {
		return hotkeys;
	}

	/** A network game (netplay, ad hoc, LAN): no turbo and no macros while it lasts. */
	public void setNetSession(boolean on) {
		plus.setNet(on);
		// (owner, 2026-12-12 01:27: «2х, 0.5х достарыммен ойнайтын кезде болмасын») a speed change would take the two
		// games out of step: the speed buttons are not shown, and do nothing, while it lasts
		if (netOn != on) {
			netOn = on;
			if (on) speedActive = SPEED_NONE;
			// the row of SELECT, START and the speed buttons is laid out again: without the speed buttons it is centred
			if (setupPlatform != null && setupSettings != null) setup(setupPlatform, setupSettings);
			invalidate();
		}
	}

	/** a network game is on: the speed buttons are left out of the layout and off */
	private boolean netOn;
	private Platform setupPlatform;
	private RetroSettings setupSettings;

	private boolean speedHidden(Button b) {
		return netOn && (b.keyCode == KEY_FAST_FORWARD || b.keyCode == KEY_SLOW_MOTION);
	}

	/** On-screen key presses through turbo / macros: the listener as it always was. */
	private final PadPlus.Sink screenSink = this::screenKey;

	private void screenKey(int k, boolean d) {
		if (listener != null) listener.onKey(k, d);
	}

	/** A hotkey action: the menu, the speeds and a few here; the rest the engine's (Listener.onHotkey). */
	private void doAction(int a, boolean down) {
		if (a == KEY_MENU) {
			if (down) {
				View m = menuHiddenHere && menuRef != null ? menuRef : menuView();
				if (m != null) m.performClick();
			}
			return;
		}
		if (a == KEY_FAST_FORWARD || a == KEY_SLOW_MOTION) {
			int kind = a == KEY_FAST_FORWARD ? SPEED_FAST : SPEED_SLOW;
			if (padSpeedDown[kind] == down) return;
			padSpeedDown[kind] = down;
			speedButton(kind, down, true);
			return;
		}
		// (owner 2026-12-19 15:30) the hotkey actions (screenshot, show / hide the buttons, quick save / load, Rewind,
		// swap screens) belong to the Development pack (editions.json input_plus): checked when one is done, not only
		// when the settings are shown — a binding restored from a Development backup or profile does nothing here
		if (PadPlus.isHotkey(a) && !plusAllowed) {
			if (BuildConfig.DEBUG && down) Log.d("MBTEST", "padplus hotkey blocked " + Integer.toHexString(a) + " (not in this edition)");
			return;
		}
		if (!PadPlus.supports(hotkeys, a)) return;
		if (BuildConfig.DEBUG) Log.d("MBTEST", "padplus hotkey " + Integer.toHexString(a) + (down ? " down" : " up"));
		if (listener != null && listener.onHotkey(a, down)) return;
		if (!down) return;
		if (a == PadPlus.HK_TOGGLE_PAD) {
			setVisibility(getVisibility() == VISIBLE ? INVISIBLE : VISIBLE);
		} else if (a == PadPlus.HK_SCREENSHOT && getContext() instanceof android.app.Activity) {
			android.app.Activity act = (android.app.Activity) getContext();
			Screenshots.take(act, String.valueOf(act.getTitle()));
		}
	}

	/** The on-screen buttons of macros and actions the scheme asks for (a row above SELECT · START). */
	private void extras() {
		List<Integer> ex = plusAllowed ? PadPlus.extras(plusCfg, hotkeys) : new ArrayList<>();
		float x = -(ex.size() - 1) * 1.2f;
		for (int t : ex) {
			String label = PadPlus.isMacro(t) ? "M" + (t - PadPlus.MACRO_1 + 1) : HotkeyCaps.shortLabel(getContext(), t);
			buttons.add(new Button(label, t, GROUP_CENTER, x, -1.7f, 0xFF3A3F47, 0.5f, true));
			x += 2.4f;
		}
	}
	private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
	private final PointF dpadCenter = new PointF();
	private float dpadRadius;
	private final boolean[] dpadState = new boolean[4]; // up, down, left, right
	private final SparseArray<Object> pointerTargets = new SparseArray<>();
	/** one finger between two face buttons presses both (docs/review-fixes.md 3.2) */
	private static final class Pair {
		final Button a, b;

		Pair(Button a, Button b) {
			this.a = a;
			this.b = b;
		}

		boolean has(Button x) {
			return x == a || x == b;
		}
	}

	/** a finger that slid off every button: held, nothing pressed; it presses what it slides onto */
	private static final Object NONE = new Object();
	private final PointF[] anchors = new PointF[GROUPS];
	private Listener listener;
	private RetroSettings settings;
	private boolean editMode;
	private float unit;
	private boolean analog;
	/** Second analog stick (PS2 right stick, GameCube C-stick): its centre, radius, knob, colour. */
	private boolean rightStick;
	/** the layout's system (debug log of the layout, tools/ci/pad-map-test.sh) */
	private Platform platform;
	private final PointF rsCenter = new PointF();
	private float rsRadius;
	private final PointF rsKnob = new PointF(Float.NaN, Float.NaN);
	private int rsColor = 0xFFB0B8C4;
	private float rsX, rsY;
	private boolean rsHeld;
	private final PointF knob = new PointF(Float.NaN, Float.NaN);
	/** Right-stick buttons (N64 C-buttons): bit 0 up, 1 down, 2 left, 3 right */
	private int cState;
	static final int C_UP = -1, C_DOWN = -2, C_LEFT = -3, C_RIGHT = -4;
	/** keyCode of a stick button (Button.stick): it sends no key */
	static final int KEY_STICK = -100;
	/** reused by onDraw / touch handling (no allocation per frame or per finger move) */
	private final android.graphics.Path arrow = new android.graphics.Path();
	private final RectF hitRect = new RectF();
	private final boolean[] nextDpad = new boolean[4];
	/** last analog position sent to the listener (a resting finger still sends ACTION_MOVE) */
	private float stickX, stickY;
	private boolean stickHeld;
	/** Debug builds: onDraw calls, read by the game screens' "overlay draws" log line. */
	private int draws;

	/** Draws since the last call (debug measurement of overlay redraws). */
	public int takeDrawCount() {
		int n = draws;
		draws = 0;
		return n;
	}

	public GamepadView(Context context) {
		super(context);
		stroke.setStyle(Paint.Style.STROKE);
		stroke.setStrokeWidth(3);
		text.setTextAlign(Paint.Align.CENTER);
		text.setFakeBoldText(true);
		for (int i = 0; i < GROUPS; i++) anchors[i] = new PointF();
		setHapticFeedbackEnabled(true);
		if (TvMode.noTouch(context)) super.setVisibility(GONE); // a television: no on-screen buttons (setVisibility)
	}

	public void setListener(Listener listener) {
		this.listener = listener;
	}

	/** the game screen's own pad in this process (one game screen per process) */
	private static GamepadView active;

	/**
	 * The game's «invert camera» settings on a right-stick value (x, y): used for the on-screen
	 * stick and camera area here, and by the game screens for a gamepad's right stick.
	 */
	public static float[] invertCam(float[] v) {
		GamepadView g = active;
		RetroSettings s = g != null ? g.settings : null;
		if (s != null) {
			if (s.camInvertX) v[0] = -v[0];
			if (s.camInvertY) v[1] = -v[1];
		}
		return v;
	}

	/**
	 * (owner 2026-12-17) A scheme's buttons where they stand on the game screen, drawn small for the
	 * Controls page's cards: the pad laid out over the whole display of that orientation, scaled into
	 * outW x outH (letterboxed). Null if it could not be drawn (the card keeps its plain picture).
	 */
	@androidx.annotation.Nullable
	public static android.graphics.Bitmap preview(Context c, Platform platform, RetroSettings s, boolean portrait, int outW, int outH) {
		if (outW <= 0 || outH <= 0) return null;
		GamepadView keep = active;
		try {
			android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
			int lo = Math.min(dm.widthPixels, dm.heightPixels), hi = Math.max(dm.widthPixels, dm.heightPixels);
			int w = portrait ? lo : hi, h = portrait ? hi : lo;
			GamepadView g = new GamepadView(c);
			g.keepShown();
			g.lockOrientation(portrait);
			g.setup(platform, s);
			g.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
			g.layout(0, 0, w, h);
			android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(outW, outH, android.graphics.Bitmap.Config.ARGB_8888);
			Canvas cv = new Canvas(b);
			float k = Math.min(outW / (float) w, outH / (float) h);
			cv.translate((outW - w * k) / 2f, (outH - h * k) / 2f);
			cv.scale(k, k);
			g.draw(cv);
			return b;
		} catch (Throwable t) {
			Log.w("GamepadView", "preview", t);
			return null;
		} finally {
			active = keep;
		}
	}

	public void setup(Platform platform, RetroSettings settings) {
		active = this;
		setupPlatform = platform;
		setupSettings = settings;
		// set up again while shown (Wii Remote mode): let go of the old buttons / d-pad first, the
		// fingers on them would otherwise hold keys of buttons that no longer exist
		releaseAll();
		this.settings = settings;
		this.platform = platform;
		// the scheme set of the game screen's orientation (UI-51)
		syncOrientation();
		scheduleIdleHide();
		hideIfPad();
		// the left control (RetroSettings.leftControl): the system's own (stick or d-pad), "dpad",
		// "stick" (on a system without a stick: a stick that presses the d-pad) or "free" (a stick
		// wherever the finger lands on the left part of the screen)
		String lc = settings.leftControl;
		boolean sysStick = platform.analogStick();
		this.leftFree = "free".equals(lc);
		this.analog = leftFree || (sysStick ? !"dpad".equals(lc) : "stick".equals(lc));
		this.analogOut = sysStick;
		this.miniStick = "stick".equals(settings.miniMode);
		this.hasMini = false;
		this.rightCam = false;
		this.rightStick = false;
		this.dpadBelowStick = analog && (platform == Platform.GAMECUBE || platform == Platform.DREAMCAST);
		this.rsColor = 0xFFB0B8C4;
		buttons.clear();
		int grey = 0xFF5F6670;
		switch (platform) {
			case GBA:
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.55f, 0xFF7C4DFF);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.55f, 0xFF3D5AFE);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case NES:
				// FCEUmm: RetroPad B / A are the pad's B / A (left / right), Select, Start
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFB23A3A);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, 0.3f, 0xFFB23A3A);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case GB:
			case GBC:
				// mGBA as Game Boy / Game Boy Color: B, A, Select, Start (no L / R on these consoles)
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.55f, 0xFF7C4DFF);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.55f, 0xFF3D5AFE);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case SMS:
				// Gearsystem: RetroPad B = button 1, A = button 2, Start = the console's PAUSE, Select = RESET
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, grey);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, 0.3f, grey);
				center("RESET", KeyEvent.KEYCODE_BUTTON_SELECT, "PAUSE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case GG:
				// Game Gear: buttons 1, 2 and START (no reset button on the handheld)
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, grey);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, 0.3f, grey);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case SG1000:
				// SG-1000: two buttons on the pad, PAUSE on the console (Gearsystem: Start)
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, grey);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, 0.3f, grey);
				center(null, 0, "PAUSE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case SNES:
				face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF3D5AFE);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFE53935);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFFFDD835);
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF43A047);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case MEGADRIVE:
			case SEGA32X: case PICO: // (home consoles stage: BlastEm, the same Mega Drive pad)
			case SEGACD: // (package C: Sega CD on the same ClownMDEmu and the same pad)
				// Mapping used by the ClownMDEmu core: A=Y, B=B, C=A, X=L, Y=X, Z=R, Mode=Select
				face("A", KeyEvent.KEYCODE_BUTTON_Y, -1.2f, 0.75f, grey);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0f, 0.45f, grey);
				face("C", KeyEvent.KEYCODE_BUTTON_A, 1.2f, 0.15f, grey);
				smallFace("X", KeyEvent.KEYCODE_BUTTON_L1, -1.2f, -0.85f);
				smallFace("Y", KeyEvent.KEYCODE_BUTTON_X, 0f, -1.15f);
				smallFace("Z", KeyEvent.KEYCODE_BUTTON_R1, 1.2f, -1.45f);
				center("MODE", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case PSX:
				face("△", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF26A69A);
				face("○", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFEF5350);
				face("✕", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5C6BC0);
				face("□", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFFEC407A);
				shoulders("L1", KeyEvent.KEYCODE_BUTTON_L1, "R1", KeyEvent.KEYCODE_BUTTON_R1,
						"L2", KeyEvent.KEYCODE_BUTTON_L2, "R2", KeyEvent.KEYCODE_BUTTON_R2);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case PSP:
				face("\u25B3", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF26A69A);
				face("\u25CB", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFEF5350);
				face("\u2715", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5C6BC0);
				face("\u25A1", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFFEC407A);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case PS3: // (Dev 2026-12-20) DualShock 3: the PS2 pad's layout
			case NAMCO246: // (Dev 2026-12-22) Play! reads a PS2 pad for the arcade boards
			case PS2:
				// DualShock 2: left stick (with the d-pad above it), right stick, L3/R3
				face("\u25B3", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF26A69A);
				face("\u25CB", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFEF5350);
				face("\u2715", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5C6BC0);
				face("\u25A1", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFFEC407A);
				shoulders("L1", KeyEvent.KEYCODE_BUTTON_L1, "R1", KeyEvent.KEYCODE_BUTTON_R1,
						"L2", KeyEvent.KEYCODE_BUTTON_L2, "R2", KeyEvent.KEYCODE_BUTTON_R2);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true);
				buttons.add(new Button("L3", KeyEvent.KEYCODE_BUTTON_THUMBL, GROUP_CENTER, -1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				buttons.add(new Button("R3", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case WINDOWS: // the second phone's pad of a Windows game (player 2's keys, PcGameActivity.p2Key)
			case DOS:
				// DOSBox Pure: the d-pad and buttons become keys (its per-game key mapping, or
				// arrows / Enter / Space…); the right stick moves the mouse; L3 opens its on-screen
				// keyboard
				face("Y", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF43A047);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFE53935);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFFFDD835);
				face("X", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF3D5AFE);
				shoulders("L1", KeyEvent.KEYCODE_BUTTON_L1, "R1", KeyEvent.KEYCODE_BUTTON_R1,
						"L2", KeyEvent.KEYCODE_BUTTON_L2, "R2", KeyEvent.KEYCODE_BUTTON_R2);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				rightSide(true);
				buttons.add(new Button("\u2328", KeyEvent.KEYCODE_BUTTON_THUMBL, GROUP_CENTER, -1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				buttons.add(new Button("R3", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case N64:
				// mupen64plus-next: A=B, B=Y, Z=L2, L=L, R=R, C-buttons = right analog stick
				face("A", KeyEvent.KEYCODE_BUTTON_B, -0.6f, 1.0f, 0xFF1E88E5);
				face("B", KeyEvent.KEYCODE_BUTTON_Y, -1.75f, 0.1f, 0xFF43A047);
				// C buttons are yellow on the N64 controller; the editor can make them a stick or a
				// camera area (RetroSettings.rightMode), both sent as the right stick
				if ("stick".equals(settings.rightMode)) {
					rightStick = true;
					rsColor = 0xFFF9A825;
				} else if ("cam".equals(settings.rightMode)) {
					rightCam = true;
				} else {
					cButton("C\u25B2", C_UP, 0.9f, -1.6f);
					cButton("C\u25BC", C_DOWN, 0.9f, 0.2f);
					cButton("C\u25C0", C_LEFT, 0f, -0.7f);
					cButton("C\u25B6", C_RIGHT, 1.8f, -0.7f);
				}
				miniDpad();
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, "Z", KeyEvent.KEYCODE_BUTTON_L2, null, 0);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case NDS:
				face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5F6670);
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF5F6670);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				// melonDS DS: L2 = microphone (held: the core's blow sound), for games that ask to blow
				buttons.add(new Button("MIC", KeyEvent.KEYCODE_BUTTON_L2, GROUP_CENTER, 0f, -2.6f, 0xFF3A3F47, 0.6f, true));
				break;
			case DREAMCAST:
				// Flycast: A=B, B=A, X=Y, Y=X, analog triggers L2/R2
				// colours of the Dreamcast controller: A red, B blue, X yellow, Y green
				face("Y", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF43A047);
				face("B", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF1E88E5);
				face("A", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFFE53935);
				face("X", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFFFDD835);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L2, "R", KeyEvent.KEYCODE_BUTTON_R2, null, 0, null, 0);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				break;
			case WIIU:
				// (Dev 2026-12-20) Cemu: the Wii U GamePad: A/B/X/Y as on Nintendo pads, L/R, ZL/ZR, +/−, both sticks, L3/R3
				face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5F6670);
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF5F6670);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1,
						"ZL", KeyEvent.KEYCODE_BUTTON_L2, "ZR", KeyEvent.KEYCODE_BUTTON_R2);
				center("\u2212", KeyEvent.KEYCODE_BUTTON_SELECT, "+", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true);
				buttons.add(new Button("L3", KeyEvent.KEYCODE_BUTTON_THUMBL, GROUP_CENTER, -1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				buttons.add(new Button("R3", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case VITA:
				// (Dev 2026-12-20) Vita3K: the PlayStation face buttons (RetroPad as on the PS2 pad), L/R, both sticks
				face("\u25B3", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF26A69A);
				face("\u25CB", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFFEF5350);
				face("\u2715", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5C6BC0);
				face("\u25A1", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFFEC407A);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true);
				break;
			case N3DS:
				// (Dev 2026-12-20) Azahar: A/B/X/Y as on the 3DS, L/R, ZL/ZR (New 3DS) on L2/R2, the Circle Pad (left stick)
				// with the d-pad above it, the C-Stick (right stick); the touch screen is the game picture itself
				face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5F6670);
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF5F6670);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1,
						"ZL", KeyEvent.KEYCODE_BUTTON_L2, "ZR", KeyEvent.KEYCODE_BUTTON_R2);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true);
				break;
			case XBOX360:
				// (Dev 2026-12-20) Xbox 360 controller on Xeo: each key is the button of the same name
				// (MbXeoActivity turns them into XInput bits); LT/RT the analog triggers, BACK, L3/R3
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, 0, -1.25f, 0xFFFDD835);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 1.25f, 0, 0xFFE53935);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 0, 1.25f, 0xFF43A047);
				face("X", KeyEvent.KEYCODE_BUTTON_X, -1.25f, 0, 0xFF1E88E5);
				shoulders("LB", KeyEvent.KEYCODE_BUTTON_L1, "RB", KeyEvent.KEYCODE_BUTTON_R1,
						"LT", KeyEvent.KEYCODE_BUTTON_L2, "RT", KeyEvent.KEYCODE_BUTTON_R2);
				center("BACK", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true);
				buttons.add(new Button("L3", KeyEvent.KEYCODE_BUTTON_THUMBL, GROUP_CENTER, -1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				buttons.add(new Button("R3", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case GAMECUBE:
				// Dolphin (libretro): A=A, B=B, X=X, Y=Y, L=L2, R=R2, Z=R
				buttons.add(new Button("A", KeyEvent.KEYCODE_BUTTON_A, GROUP_FACE, 0, 0, 0xFF26A69A, 1.25f, false));
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.35f, 0.9f, 0xFFE53935);
				smallFace("X", KeyEvent.KEYCODE_BUTTON_X, 1.5f, -0.3f);
				smallFace("Y", KeyEvent.KEYCODE_BUTTON_Y, -0.3f, -1.5f);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L2, "R", KeyEvent.KEYCODE_BUTTON_R2, null, 0, "Z", KeyEvent.KEYCODE_BUTTON_R1);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				miniDpad();
				rightSide(true); // C-stick (right analog stick in Dolphin)
				rsColor = 0xFFFDD835;
				break;
			case WII:
				// Dolphin libretro: the meaning of each RetroPad button depends on the device type
				// set for the port (see Source/Core/DolphinLibretro/Input.cpp)
				if (RetroSettings.WII_NUNCHUK.equals(settings.wiiController)) {
					analog = true; // Nunchuk stick
					// (owner, 2026-12-12, Xenoblade: «персонаж жүрмейді») the stick's position goes to the controller's
					// analog stick; before, Wii counted as a console without a stick and the stick pressed the d-pad
					analogOut = true;
					face("A", KeyEvent.KEYCODE_BUTTON_A, 1.2f, 0f, 0xFF26A69A);
					face("B", KeyEvent.KEYCODE_BUTTON_B, 0f, 1.2f, 0xFF5F6670);
					smallFace("C", KeyEvent.KEYCODE_BUTTON_X, -1.2f, -0.6f);
					smallFace("Z", KeyEvent.KEYCODE_BUTTON_Y, -1.2f, 0.6f);
					smallFace("1", KeyEvent.KEYCODE_BUTTON_START, 0.3f, -1.3f);
					smallFace("2", KeyEvent.KEYCODE_BUTTON_SELECT, 1.4f, -1.3f);
					shoulders("SHAKE", KeyEvent.KEYCODE_BUTTON_R2, "HOME", KeyEvent.KEYCODE_BUTTON_THUMBR,
							"SHAKE N", KeyEvent.KEYCODE_BUTTON_L2, null, 0);
					center("\u2212", KeyEvent.KEYCODE_BUTTON_L1, "+", KeyEvent.KEYCODE_BUTTON_R1);
				} else if (RetroSettings.WII_CLASSIC.equals(settings.wiiController)) {
					analog = true; // left stick of the Classic Controller
					// (owner, 2026-12-12, Xenoblade: «персонаж жүрмейді») the stick's position goes to the controller's
					// analog stick; before, Wii counted as a console without a stick and the stick pressed the d-pad
					analogOut = true;
					face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF5F6670);
					face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF5F6670);
					face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5F6670);
					face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF5F6670);
					shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1,
							"ZL", KeyEvent.KEYCODE_BUTTON_L2, "ZR", KeyEvent.KEYCODE_BUTTON_R2);
					center("\u2212", KeyEvent.KEYCODE_BUTTON_SELECT, "+", KeyEvent.KEYCODE_BUTTON_START);
					buttons.add(new Button("HOME", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 0, -1.1f, 0xFF3A3F47, 0.6f, true));
					// the Classic Controller has a d-pad and a right stick too
					miniDpad();
					rightSide(true);
				} else {
					// Wii Remote held sideways: 1=B, 2=A, A=X, B=Y, Shake=R2, +=Start, -=Select, Home=R3
					face("1", KeyEvent.KEYCODE_BUTTON_B, -0.65f, 0.6f, 0xFF5F6670);
					face("2", KeyEvent.KEYCODE_BUTTON_A, 0.85f, -0.4f, 0xFF5F6670);
					smallFace("A", KeyEvent.KEYCODE_BUTTON_X, -0.9f, -1.3f);
					smallFace("B", KeyEvent.KEYCODE_BUTTON_Y, 1.8f, 0.9f);
					shoulders("SHAKE", KeyEvent.KEYCODE_BUTTON_R2, "HOME", KeyEvent.KEYCODE_BUTTON_THUMBR, null, 0, null, 0);
					center("\u2212", KeyEvent.KEYCODE_BUTTON_SELECT, "+", KeyEvent.KEYCODE_BUTTON_START);
				}
				break;
			// ---- package B (2026-12-06): each controller after the core's RetroPad map
			case WSWAN:
			case WSWANC:
				// Beetle Cygne: X buttons = d-pad, Y buttons = L (Y4 left), R2 (Y1 up), L2 (Y3 down),
				// R (Y2 right); SELECT turns the screen and the active buttons for vertical games
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				secondPad("Y1", KeyEvent.KEYCODE_BUTTON_R2, "Y3", KeyEvent.KEYCODE_BUTTON_L2,
						"Y4", KeyEvent.KEYCODE_BUTTON_L1, "Y2", KeyEvent.KEYCODE_BUTTON_R1);
				center("ROTATE", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case NGP:
			case NGPC:
				// Beetle NeoPop: the pad's A = RetroPad B, B = RetroPad A, OPTION = Start
				face("A", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				center(null, 0, "OPTION", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case PCE:
			case PCECD:
			case SGX:
				// Geargrafx: I = RetroPad A, II = B, RUN = Start, SELECT (III-VI of the 6-button pad
				// are a gamepad's Y, X, L, R; not on the touch pad, see the deferred list)
				face("II", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("I", KeyEvent.KEYCODE_BUTTON_A, 1.15f, 0.3f, 0xFF5F6670);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "RUN", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case VB:
				// Beetle VB: left d-pad = d-pad, right d-pad = L2 (up), L3 (down), R2 (left), R3 (right)
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				secondPad("\u25B2", KeyEvent.KEYCODE_BUTTON_L2, "\u25BC", KeyEvent.KEYCODE_BUTTON_THUMBL,
						"\u25C0", KeyEvent.KEYCODE_BUTTON_R2, "\u25B6", KeyEvent.KEYCODE_BUTTON_THUMBR);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case POKEMINI:
				// PokeMini: A, B, C = R, shake = L, power = Select
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				smallFace("C", KeyEvent.KEYCODE_BUTTON_R1, 1.0f, -2.2f);
				shoulder("SHAKE", KeyEvent.KEYCODE_BUTTON_L1, false);
				center(null, 0, "POWER", KeyEvent.KEYCODE_BUTTON_SELECT);
				break;
			case A2600:
				// Stella: fire = B, console switches: SELECT, RESET = Start, difficulty A = L / R,
				// difficulty B = L2 / R2, colour / black-white = L3 / R3
				face("FIRE", KeyEvent.KEYCODE_BUTTON_B, 0.6f, 0.3f, 0xFFC62828);
				shoulders("L·A", KeyEvent.KEYCODE_BUTTON_L1, "R·A", KeyEvent.KEYCODE_BUTTON_R1,
						"L·B", KeyEvent.KEYCODE_BUTTON_L2, "R·B", KeyEvent.KEYCODE_BUTTON_R2);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "RESET", KeyEvent.KEYCODE_BUTTON_START);
				buttons.add(new Button("COLOR", KeyEvent.KEYCODE_BUTTON_THUMBL, GROUP_CENTER, -1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				buttons.add(new Button("B/W", KeyEvent.KEYCODE_BUTTON_THUMBR, GROUP_CENTER, 1.3f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case A7800:
				// ProSystem: 1 = B, 2 = A, RESET = X, SELECT, PAUSE = Start, difficulty = L / R
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				shoulders("DIFF L", KeyEvent.KEYCODE_BUTTON_L1, "DIFF R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "PAUSE", KeyEvent.KEYCODE_BUTTON_START);
				buttons.add(new Button("RESET", KeyEvent.KEYCODE_BUTTON_X, GROUP_CENTER, 0f, -1.15f, 0xFF3A3F47, 0.6f, true));
				break;
			case A5200:
				// Atari800, "ATARI 5200 Joystick": analog stick, fire 1 = B, fire 2 = A, START,
				// PAUSE = Select; keypad 0 1 2 3 7 # * on L R L2 R2 L3 Y X; 4 5 6 8 9 on the core's
				// own keypad screen (R3, «⌨»)
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFC62828);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFFC62828);
				keypad(new String[]{"1", "2", "3", null, null, null, "7", null, "\u2328", "*", "0", "#"},
						new Object[]{KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2, 0, 0, 0,
								KeyEvent.KEYCODE_BUTTON_THUMBL, 0, KeyEvent.KEYCODE_BUTTON_THUMBR,
								KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_Y});
				center("PAUSE", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case A800:
				// Atari800 (computer): joystick, fire = B; the console keys START / SELECT / OPTION
				// (L); RETURN = X, SPACE = Y, ESC = L2; «⌨» (R3) = the core's on-screen keyboard
				face("FIRE", KeyEvent.KEYCODE_BUTTON_B, -0.6f, 0.6f, 0xFFC62828);
				smallFace("SPACE", KeyEvent.KEYCODE_BUTTON_Y, 1.3f, -0.6f);
				smallFace("RET", KeyEvent.KEYCODE_BUTTON_X, 0.6f, -2.0f);
				shoulders("OPTION", KeyEvent.KEYCODE_BUTTON_L1, "\u2328", KeyEvent.KEYCODE_BUTTON_THUMBR,
						"ESC", KeyEvent.KEYCODE_BUTTON_L2, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case LYNX:
				// Handy: A, B, OPTION 1 = L, OPTION 2 = R, PAUSE = Start, Select turns the screen
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				shoulders("OPT 1", KeyEvent.KEYCODE_BUTTON_L1, "OPT 2", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("ROTATE", KeyEvent.KEYCODE_BUTTON_SELECT, "PAUSE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case COLECO:
				// Gearcoleco: side buttons L = B, R = A; keypad 1-8 * # on Y X L R L2 R2 L3 R3 Start
				// Select, 9 = left stick up/down, 0 = left stick left/right
				face("L", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFC62828);
				face("R", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFFC62828);
				keypad(new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"},
						new Object[]{KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_L1,
								KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2,
								KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR, new float[]{1, 0, -1},
								KeyEvent.KEYCODE_BUTTON_START, new float[]{1, 1, 0}, KeyEvent.KEYCODE_BUTTON_SELECT});
				center(null, 0, null, 0);
				break;
			case CHANNELF:
				// FreeChaF: push = B, pull = X, twist right = A, twist left = Y; Start switches the pad between
				// the controller and the console's four buttons (Time, Hold, Mode, Start)
				face("PUSH", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, 0xFF5F6670);
				face("PULL", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, 0xFF5F6670);
				face("\u21BB", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, 0xFF5F6670);
				face("\u21BA", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, 0xFF5F6670);
				center(null, 0, "CONSOLE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case PCFX:
				// Beetle PC-FX: I = RetroPad A, II = B, III = X, IV = Y, V = L, VI = R, SELECT, RUN = Start
				face("I", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0.3f, 0xFF5F6670);
				face("II", KeyEvent.KEYCODE_BUTTON_B, 0f, 0.75f, 0xFF5F6670);
				face("III", KeyEvent.KEYCODE_BUTTON_X, 0f, -0.75f, 0xFF5F6670);
				face("IV", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0.3f, 0xFF5F6670);
				shoulders("V", KeyEvent.KEYCODE_BUTTON_L1, "VI", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "RUN", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case UZEBOX:
				// Uzem: SNES-style pad (A, B, X, Y, L, R, Start, Select)
				face("X", KeyEvent.KEYCODE_BUTTON_X, 0, -1.25f, grey);
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0, grey);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0, 1.25f, grey);
				face("Y", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0, grey);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center("SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case ODYSSEY2:
				// O2EM: joystick + one action button (B); X = numeric key 0, Y = move the on-screen keyboard,
				// SELECT = show / hide the on-screen keyboard (the console's membrane keys)
				face("ACT", KeyEvent.KEYCODE_BUTTON_B, 1.2f, 0.4f, 0xFF5F6670);
				smallFace("0", KeyEvent.KEYCODE_BUTTON_X, -1.2f, -0.9f);
				smallFace("MOVE", KeyEvent.KEYCODE_BUTTON_Y, 0f, -1.45f);
				center("KEYS", KeyEvent.KEYCODE_BUTTON_SELECT, null, 0);
				break;
			case INTV:
				// FreeIntv: disc = d-pad, action buttons top = Y, left = A, right = B; keypad: 1-9
				// (not 5) = right stick in the key's direction, 5 = R3, 0 = L3, CLEAR = L2, ENTER = R2
				face("L", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, 0xFF5F6670);
				face("R", KeyEvent.KEYCODE_BUTTON_B, 1.15f, 0.3f, 0xFF5F6670);
				smallFace("TOP", KeyEvent.KEYCODE_BUTTON_Y, 0f, -1.45f);
				keypad(new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "E"},
						new Object[]{new float[]{2, -1, -1}, new float[]{2, 0, -1}, new float[]{2, 1, -1},
								new float[]{2, -1, 0}, KeyEvent.KEYCODE_BUTTON_THUMBR, new float[]{2, 1, 0},
								new float[]{2, -1, 1}, new float[]{2, 0, 1}, new float[]{2, 1, 1},
								KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_R2});
				center(null, 0, null, 0);
				break;
			// ---- package C+D (2026-12-07)
			case SATURN:
				// Yabause: A = RetroPad B, B = A, C = R, X = Y, Y = X, Z = L, L = L2, R = R2
				face("A", KeyEvent.KEYCODE_BUTTON_B, -1.2f, 0.75f, grey);
				face("B", KeyEvent.KEYCODE_BUTTON_A, 0f, 0.45f, grey);
				face("C", KeyEvent.KEYCODE_BUTTON_R1, 1.2f, 0.15f, grey);
				smallFace("X", KeyEvent.KEYCODE_BUTTON_Y, -1.2f, -0.85f);
				smallFace("Y", KeyEvent.KEYCODE_BUTTON_X, 0f, -1.15f);
				smallFace("Z", KeyEvent.KEYCODE_BUTTON_L1, 1.2f, -1.45f);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L2, "R", KeyEvent.KEYCODE_BUTTON_R2, null, 0, null, 0);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case NEOGEO:
			case NEOCD:
				// Geolith / NeoCD: A = RetroPad B, B = A, C = Y, D = X; SELECT = coin (MVS) / select
				face("A", KeyEvent.KEYCODE_BUTTON_B, -1.3f, 0.6f, 0xFFC62828);
				face("B", KeyEvent.KEYCODE_BUTTON_A, -0.1f, 0.15f, 0xFFF9A825);
				face("C", KeyEvent.KEYCODE_BUTTON_Y, 1.1f, -0.3f, 0xFF2E7D32);
				face("D", KeyEvent.KEYCODE_BUTTON_X, 2.3f, -0.75f, 0xFF1565C0);
				center(platform == Platform.NEOGEO ? "COIN" : "SELECT", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case JAGUAR:
			case JAGUARCD:
				// Virtual Jaguar (its default map): A, B, C = RetroPad A, B, Y; PAUSE = Select, OPTION =
				// Start; keypad 0-6 = X, L, R, L2, R2, L3, R3; 7 8 * # = right stick up / down / left /
				// right and 9 = left stick up (RetroGameActivity sets those five, the core leaves them unset)
				face("A", KeyEvent.KEYCODE_BUTTON_A, -1.2f, 0.75f, 0xFFC62828);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 0f, 0.45f, 0xFFC62828);
				face("C", KeyEvent.KEYCODE_BUTTON_Y, 1.2f, 0.15f, 0xFFC62828);
				keypad(new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"},
						new Object[]{KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L2,
								KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR,
								new float[]{2, 0, -1}, new float[]{2, 0, 1}, new float[]{1, 0, -1},
								new float[]{2, -1, 0}, KeyEvent.KEYCODE_BUTTON_X, new float[]{2, 1, 0}});
				center("PAUSE", KeyEvent.KEYCODE_BUTTON_SELECT, "OPTION", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case C128: case VIC20: case PLUS4: // (Dev 2026-12-20) VICE's other machines: the C64's
			case C64:
				// VICE: joystick fire = RetroPad B; «⌨» opens Emuvo's keyboard (KEY_KEYBOARD)
				face("FIRE", KeyEvent.KEYCODE_BUTTON_B, 0.6f, 0.3f, 0xFFC62828);
				shoulder("\u2328", KEY_KEYBOARD, false);
				center(null, 0, null, 0);
				break;
			case ZX:
				// Fuse: joystick fire = RetroPad A (B is «up»); «⌨» Emuvo's keyboard
				face("FIRE", KeyEvent.KEYCODE_BUTTON_A, 0.6f, 0.3f, 0xFFC62828);
				shoulder("\u2328", KEY_KEYBOARD, false);
				center(null, 0, null, 0);
				break;
			case CD32:
				// PUAE CD32 pad: red = RetroPad B, blue = A, green = Y, yellow = X, rewind = L, forward = R, play = Start
				face("RED", KeyEvent.KEYCODE_BUTTON_B, 0f, 0.75f, 0xFFC62828);
				face("BLUE", KeyEvent.KEYCODE_BUTTON_A, 1.25f, 0.3f, 0xFF1E5AC8);
				face("GRN", KeyEvent.KEYCODE_BUTTON_Y, -1.25f, 0.3f, 0xFF2E8B3A);
				face("YEL", KeyEvent.KEYCODE_BUTTON_X, 0f, -0.75f, 0xFFC8A21E);
				shoulders("L", KeyEvent.KEYCODE_BUTTON_L1, "R", KeyEvent.KEYCODE_BUTTON_R1, null, 0, null, 0);
				center(null, 0, "PLAY", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case CDTV:
				// PUAE CDTV: joystick, fire 1 = RetroPad B, fire 2 = A
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFC62828);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFFC62828);
				center(null, 0, null, 0);
				break;
			case PC98:
				// (Dev 2026-12-20) NP2kai: the pad's A / B are the PC-98 joystick's two buttons; «⌨» keyboard, «🖱» mouse
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFFC62828);
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFC62828);
				shoulders("\u2328", KEY_KEYBOARD, "MOUSE", KEY_MOUSE, null, 0, null, 0);
				center(null, 0, null, 0);
				break;
			case MAC:
				// (Dev 2026-12-20) Mini vMac: a mouse computer; A = the mouse button, «⌨» keyboard, «🖱» the virtual mouse
				face("CLICK", KeyEvent.KEYCODE_BUTTON_A, 0.6f, 0.3f, 0xFF5A6A7A);
				shoulders("\u2328", KEY_KEYBOARD, "MOUSE", KEY_MOUSE, null, 0, null, 0);
				center(null, 0, null, 0);
				break;
			case ATARIST:
				// (Dev 2026-12-20) Hatari: joystick fire = RetroPad B; «⌨» keyboard, «🖱» the virtual mouse
				face("FIRE", KeyEvent.KEYCODE_BUTTON_B, 0.6f, 0.3f, 0xFFC62828);
				shoulders("\u2328", KEY_KEYBOARD, "MOUSE", KEY_MOUSE, null, 0, null, 0);
				center(null, 0, null, 0);
				break;
			case AMIGA:
				// PUAE: fire 1 = RetroPad B, fire 2 = A; «⌨» keyboard, «🖱» the virtual mouse
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFC62828);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFFC62828);
				shoulders("\u2328", KEY_KEYBOARD, "MOUSE", KEY_MOUSE, null, 0, null, 0);
				center(null, 0, null, 0);
				break;
			case ARCADE:
				// MAME (libretro): buttons 1-6 = RetroPad B, A, Y, X, L, R; COIN = Select, START = Start
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.2f, 0.75f, grey);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 0f, 0.45f, grey);
				face("3", KeyEvent.KEYCODE_BUTTON_Y, 1.2f, 0.15f, grey);
				smallFace("4", KeyEvent.KEYCODE_BUTTON_X, -1.2f, -0.85f);
				smallFace("5", KeyEvent.KEYCODE_BUTTON_L1, 0f, -1.15f);
				smallFace("6", KeyEvent.KEYCODE_BUTTON_R1, 1.2f, -1.45f);
				center("COIN", KeyEvent.KEYCODE_BUTTON_SELECT, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case NAOMI: case NAOMI2: case ATOMISWAVE: case SYSTEMSP:
				// (Dev, 2026-12-20) the arcade boards on Flycast: buttons 1-6 (Flycast's arcade mapping: 1 = A, 2 = B, 3 = C,
				// 4 = X, 5 = Y, 6 = Z); no COIN: Flycast's own EEPROM defaults are free play
				face("1", KeyEvent.KEYCODE_BUTTON_B, -1.2f, 0.75f, grey);
				face("2", KeyEvent.KEYCODE_BUTTON_A, 0f, 0.45f, grey);
				face("3", KeyEvent.KEYCODE_BUTTON_Y, 1.2f, 0.15f, grey);
				smallFace("4", KeyEvent.KEYCODE_BUTTON_X, -1.2f, -0.85f);
				smallFace("5", KeyEvent.KEYCODE_BUTTON_L1, 0f, -1.15f);
				smallFace("6", KeyEvent.KEYCODE_BUTTON_R1, 1.2f, -1.45f);
				center(null, 0, "START", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case SCUMMVM:
				// ScummVM (libretro): the left stick / d-pad moves the pointer, A = left click, B = right
				// click, X = Esc (skip), Y = the game menu (F5); «⌨» keyboard, «MOUSE» the touchpad
				face("L", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, grey);
				face("R", KeyEvent.KEYCODE_BUTTON_B, 1.15f, -0.3f, grey);
				smallFace("ESC", KeyEvent.KEYCODE_BUTTON_X, 0f, -1.3f);
				shoulders("\u2328", KEY_KEYBOARD, "MOUSE", KEY_MOUSE, null, 0, null, 0);
				center("MENU", KeyEvent.KEYCODE_BUTTON_Y, null, 0);
				break;
			case CPC:
				// CrocoDS: joystick fire 1 = RetroPad A, fire 2 = B; «⌨» Emuvo's keyboard
				face("1", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, 0xFFC62828);
				face("2", KeyEvent.KEYCODE_BUTTON_B, 1.15f, -0.3f, 0xFFC62828);
				shoulder("\u2328", KEY_KEYBOARD, false);
				center(null, 0, null, 0);
				break;
			case MSX:
				// openMSX: MSX joystick triggers A and B = RetroPad A, B; X = Space, Y = Return (openMSX's
				// RetroPad keys); SELECT = F5, START = F1; «⌨» Emuvo's keyboard
				face("A", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, 0xFF3E6FB0);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 1.15f, -0.3f, 0xFF3E6FB0);
				smallFace("SPACE", KeyEvent.KEYCODE_BUTTON_X, -0.2f, -1.35f);
				smallFace("RET", KeyEvent.KEYCODE_BUTTON_Y, 1.2f, -1.45f);
				shoulder("\u2328", KEY_KEYBOARD, false);
				center("F5", KeyEvent.KEYCODE_BUTTON_SELECT, "F1", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case APPLE2:
				// AppleWin: the joystick's two buttons (button 0 = RetroPad A, button 1 = B) and its
				// analog stick (paddles 0 and 1); «⌨» Emuvo's keyboard
				face("0", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, 0xFF6C6C6C);
				face("1", KeyEvent.KEYCODE_BUTTON_B, 1.15f, -0.3f, 0xFF6C6C6C);
				shoulder("\u2328", KEY_KEYBOARD, false);
				center(null, 0, null, 0);
				break;
			case VECTREX:
				// vecx: buttons 1 2 3 4 = RetroPad A, B, X, Y (the controller's four in a row), analog stick
				smallFace("1", KeyEvent.KEYCODE_BUTTON_A, -1.8f, 0.3f, 0xFF5F6670);
				smallFace("2", KeyEvent.KEYCODE_BUTTON_B, -0.6f, 0.3f, 0xFF5F6670);
				smallFace("3", KeyEvent.KEYCODE_BUTTON_X, 0.6f, 0.3f, 0xFF5F6670);
				smallFace("4", KeyEvent.KEYCODE_BUTTON_Y, 1.8f, 0.3f, 0xFF5F6670);
				center(null, 0, null, 0);
				break;
			case VMU:
				// (Dev 2026-12-20) VeMUlator: the VMU's A, B and MODE (RetroPad A, B, Start) and its d-pad
				face("A", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFF5F6670);
				center(null, 0, "MODE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case WIE:
				// (Dev 2026-12-22) WIE (tools/cores/wie PAD): OK (A), Clear (B), the soft keys (Y left, X right), 5 (Start),
				// * (Select), # (L), 0 (R)
				face("OK", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				face("C", KeyEvent.KEYCODE_BUTTON_B, 0f, 1.4f, 0xFF5F6670);
				face("L", KeyEvent.KEYCODE_BUTTON_Y, -1.15f, 0.3f, 0xFF5F6670);
				face("R", KeyEvent.KEYCODE_BUTTON_X, 0f, -1.4f, 0xFF5F6670);
				center("*", KeyEvent.KEYCODE_BUTTON_SELECT, "5", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case MRE:
				// (Dev 2026-12-22) VxpEmu: OK (RetroPad A), the soft keys (Y left, X right), 5 (Start), * (Select), d-pad
				face("OK", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF5F6670);
				face("L", KeyEvent.KEYCODE_BUTTON_Y, -1.15f, 0.3f, 0xFF5F6670);
				face("R", KeyEvent.KEYCODE_BUTTON_X, 0f, -1.4f, 0xFF5F6670);
				center("*", KeyEvent.KEYCODE_BUTTON_SELECT, "5", KeyEvent.KEYCODE_BUTTON_START);
				break;
			case ARDUBOY:
				// (Dev 2026-12-20) Arduous: the Arduboy's A and B (RetroPad A, B) and its d-pad; no Start / Select
				face("A", KeyEvent.KEYCODE_BUTTON_A, -1.15f, 0.3f, 0xFF5F6670);
				face("B", KeyEvent.KEYCODE_BUTTON_B, 1.15f, -0.3f, 0xFF5F6670);
				center(null, 0, null, 0);
				break;
			case PICO8:
				// FAKE-08: O = RetroPad B, X = A, PAUSE = Start
				face("O", KeyEvent.KEYCODE_BUTTON_B, -1.15f, 0.3f, 0xFFE0457B);
				face("X", KeyEvent.KEYCODE_BUTTON_A, 1.15f, -0.3f, 0xFF29ADFF);
				center(null, 0, "PAUSE", KeyEvent.KEYCODE_BUTTON_START);
				break;
			default:
				break;
		}
		if (settings.comboButtons) {
			switch (platform) {
				case DREAMCAST: combos("A+B", KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_A,
						"X+Y", KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X); break;
				case MEGADRIVE: case SEGACD: case SEGA32X: case PICO: combos("A+B", KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_B,
						"B+C", KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_A); break;
				case SNES: combos("Y+B", KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_B,
						"X+A", KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_A); break;
				case PSX:
				case PS2:
				case PS3:
				case PSP: combos("\u25A1+\u2715", KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_B,
						"\u25B3+\u25CB", KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_A); break;
				default: break;
			}
		}
		plusCfg = PadPlus.Config.forGame(settings.file, platform);
		extras(); // FEATURE PACK 02: macro / action buttons the player added (none by default)
		// the view keeps its size, so onSizeChanged does not come again: without this the new
		// buttons kept empty bounds (not drawn, not touchable) after a change of Wii Remote mode
		computeLayout();
		requestLayout();
		invalidate();
	}

	/** The current layout for the phone gamepad page: buttons with group, position, colour and size. */
	public String phoneLayoutJson() {
		StringBuilder sb = new StringBuilder("{\"analog\":").append(analog).append(",\"buttons\":[");
		boolean first = true;
		for (Button b : buttons) {
			if (b.label == null || b.group == GROUP_DPAD) continue;
			if (!first) sb.append(',');
			first = false;
			sb.append("{\"l\":").append(org.json.JSONObject.quote(b.label))
					.append(",\"k\":").append(b.keyCode).append(",\"g\":").append(b.group)
					.append(",\"x\":").append(b.dx).append(",\"y\":").append(b.dy)
					.append(",\"c\":\"#").append(String.format(java.util.Locale.ROOT, "%06X", b.color & 0xFFFFFF)).append('"')
					.append(",\"s\":").append(b.sizeFactor).append(",\"p\":").append(b.pill).append('}');
		}
		return sb.append("]}").toString();
	}

	/** The buttons of the current layout (label, RetroPad key), without the d-pad and C-buttons. */
	public java.util.List<android.util.Pair<String, Integer>> actionButtons() {
		java.util.List<android.util.Pair<String, Integer>> list = new ArrayList<>();
		java.util.Set<Integer> seen = new java.util.HashSet<>();
		for (Button b : buttons) {
			if (b.keyCode <= 0 || b.label == null || b.group == GROUP_DPAD || !seen.add(b.keyCode)) continue;
			list.add(new android.util.Pair<>(b.label, b.keyCode));
		}
		return list;
	}

	private void face(String label, int key, float dx, float dy, int color) {
		buttons.add(new Button(label, key, GROUP_FACE, dx, dy, color, 1f, false));
	}

	/**
	 * Combo buttons (RetroSettings.comboButtons): two small buttons above the face buttons, each
	 * pressing two of them at once, e.g. A+B and X+Y for the Dreamcast's fighting games.
	 */
	private void combos(String l1, int k1a, int k1b, String l2, int k2a, int k2b) {
		Button c1 = new Button(l1, k1a, GROUP_FACE, -1.0f, -2.35f, 0xFF7E57C2, 0.62f, true);
		c1.key2 = k1b;
		Button c2 = new Button(l2, k2a, GROUP_FACE, 1.0f, -2.35f, 0xFF7E57C2, 0.62f, true);
		c2.key2 = k2b;
		buttons.add(c1);
		buttons.add(c2);
	}

	private void smallFace(String label, int key, float dx, float dy) {
		smallFace(label, key, dx, dy, 0xFF3A3F47);
	}

	private void smallFace(String label, int key, float dx, float dy, int color) {
		buttons.add(new Button(label, key, GROUP_FACE, dx, dy, color, 0.75f, false));
	}

	/**
	 * Small d-pad above the analog stick, for controllers that have both (N64, Dreamcast,
	 * GameCube, PS2). Moves with the stick in "Move buttons".
	 */
	/** GameCube / Dreamcast with the stick: stick above, d-pad below (see miniDpad). */
	private boolean dpadBelowStick;
	/** The left stick sends the system's stick (else, a stick on a d-pad system: the d-pad's keys). */
	private boolean analogOut;
	/** "free": the left stick appears wherever a finger lands on the left part of the screen. */
	private boolean leftFree;
	private final PointF homeDpad = new PointF();
	private boolean freeHeld;
	/** A small d-pad next to the stick (hasMini), drawn as a small stick (miniStick). */
	private boolean hasMini, miniStick;
	private final PointF miniCenter = new PointF();
	private float miniRadius;
	private final PointF miniKnob = new PointF(Float.NaN, Float.NaN);
	private final boolean[] miniState = new boolean[4];
	private final boolean[] leftKeys = new boolean[4];
	/** Camera area: a finger sliding on the free right part of the screen moves the right stick. */
	private boolean rightCam;
	private float camLastX, camLastY;
	private final Runnable camStop = () -> {
		if (listener != null) listener.onStick(true, 0, 0);
	};
	/** pointer targets besides the d-pad / right stick / buttons */
	private static final Object MINI = new Object(), CAM = new Object();

	/**
	 * Arrows (◀ ▶ ▲ ▼) as text: some fonts draw ◀ and ▶ as coloured emoji, so each gets the
	 * text-style selector. Only for drawing: the label stays the button's saved id.
	 */
	private static String textOnly(String label) {
		if (label == null || label.indexOf('\uFE0E') >= 0) return label;
		StringBuilder sb = new StringBuilder(label.length() + 2);
		for (int i = 0; i < label.length(); i++) {
			char ch = label.charAt(i);
			sb.append(ch);
			if (ch == '\u25C0' || ch == '\u25B6' || ch == '\u25B2' || ch == '\u25BC') sb.append('\uFE0E');
		}
		return sb.toString();
	}

	private void miniDpad() {
		hasMini = true;
		if (miniStick) return; // a small stick in its place (drawn and touched on its own)
		int c = 0xFF3A3F47;
		Button[] m = {
				new Button("\u25B2", KeyEvent.KEYCODE_DPAD_UP, GROUP_DPAD, 0, -0.8f, c, 0.55f, false),
				new Button("\u25BC", KeyEvent.KEYCODE_DPAD_DOWN, GROUP_DPAD, 0, 0.8f, c, 0.55f, false),
				new Button("\u25C0", KeyEvent.KEYCODE_DPAD_LEFT, GROUP_DPAD, -0.8f, 0, c, 0.55f, false),
				new Button("\u25B6", KeyEvent.KEYCODE_DPAD_RIGHT, GROUP_DPAD, 0.8f, 0, c, 0.55f, false)};
		for (Button b : m) {
			b.mini = true;
			buttons.add(b);
		}
	}

	/**
	 * Package B: a second d-pad (WonderSwan's Y buttons, Virtual Boy's right d-pad) as four buttons
	 * in GROUP_C, above the face buttons; the button editor moves and sizes them like the N64's C buttons.
	 */
	private void secondPad(String up, int upKey, String down, int downKey, String left, int leftKey, String right, int rightKey) {
		int c = 0xFF3A3F47;
		buttons.add(new Button(up, upKey, GROUP_C, 0f, -4.5f, c, 0.62f, false));
		buttons.add(new Button(down, downKey, GROUP_C, 0f, -2.4f, c, 0.62f, false));
		buttons.add(new Button(left, leftKey, GROUP_C, -1.05f, -3.45f, c, 0.62f, false));
		buttons.add(new Button(right, rightKey, GROUP_C, 1.05f, -3.45f, c, 0.62f, false));
	}

	/**
	 * Package B: a keypad of 12 keys (3 × 4, as on the controller) in GROUP_C above the face
	 * buttons. Each key is a button key (Integer) or a stick held in one direction
	 * (float[]{stick 1 left / 2 right, x, y}) for keys a core reads from a stick.
	 */
	private void keypad(String[] labels, Object[] keys) {
		int c = 0xFF3A3F47;
		for (int i = 0; i < labels.length && i < 12; i++) {
			if (labels[i] == null) continue;
			float dx = (i % 3 - 1) * 1.25f, dy = -6.65f + (i / 3) * 1.25f;
			Button b;
			if (keys[i] instanceof float[]) {
				float[] v = (float[]) keys[i];
				b = new Button(labels[i], KEY_STICK, GROUP_C, dx, dy, c, 0.55f, false);
				b.stick = (int) v[0];
				b.sx = v[1];
				b.sy = v[2];
			} else {
				b = new Button(labels[i], (Integer) keys[i], GROUP_C, dx, dy, c, 0.55f, false);
			}
			buttons.add(b);
		}
	}

	/** Package B: one shoulder button (left or right edge, first row). */
	private void shoulder(String label, int key, boolean right) {
		buttons.add(new Button(label, key, GROUP_SHOULDER, right ? 1 : -1, 0, 0xFF3A3F47, 1f, true));
	}

	/** An N64 C button: its own group (GROUP_C), placed from the face buttons' anchor. */
	private void cButton(String label, int key, float dx, float dy) {
		buttons.add(new Button(label, key, GROUP_C, dx, dy, 0xFFF9A825, 0.75f, false));
	}

	/** A system with a right stick: the stick, or the camera area the editor can put there. */
	private void rightSide(boolean stick) {
		if ("cam".equals(settings.rightMode)) {
			rightCam = true;
			rightStick = false;
		} else {
			rightStick = stick;
		}
	}

	private void shoulders(String l, int lk, String r, int rk, String l2, int l2k, String r2, int r2k) {
		// dx is measured from the left edge (negative group) or right edge (positive) in layout()
		buttons.add(new Button(l, lk, GROUP_SHOULDER, -1, 0, 0xFF3A3F47, 1f, true));
		buttons.add(new Button(r, rk, GROUP_SHOULDER, 1, 0, 0xFF3A3F47, 1f, true));
		if (l2 != null) buttons.add(new Button(l2, l2k, GROUP_SHOULDER, -1, 1, 0xFF3A3F47, 1f, true));
		if (r2 != null) buttons.add(new Button(r2, r2k, GROUP_SHOULDER, 1, 1, 0xFF3A3F47, 1f, true));
	}

	/**
	 * SELECT · START · 2× (START · 2× without SELECT), one group: the 2× button (fast-forward while
	 * it is held) where the game screen can fast-forward (setFastForwardSupported).
	 */
	private void center(String sel, int selKey, String start, int startKey) {
		// the whole row (SELECT, START, speed-up, slow-down — those there are) centred under the
		// screen's middle, 2.6 apart (owner, 2026-12-01: with the speed buttons it leaned right)
		// (owner, 2026-12-12 01:31) a network game: no speed buttons in the row, so SELECT and START are centred
		boolean fast = ffSupported && !netOn;
		boolean slow = slowValues.length > 0 && !netOn;
		int n = (sel != null ? 1 : 0) + (start != null ? 1 : 0) + (fast ? 1 : 0) + (slow ? 1 : 0);
		float x = -(n - 1) * 1.3f;
		if (sel != null) {
			buttons.add(new Button(sel, selKey, GROUP_CENTER, x, 0, 0xFF3A3F47, 0.6f, true));
			x += 2.6f;
		}
		// (package B: ColecoVision / Intellivision have no START: their keypad has the keys)
		if (start != null) {
			buttons.add(new Button(start, startKey, GROUP_CENTER, x, 0, 0xFF3A3F47, 0.6f, true));
			x += 2.6f;
		}
		// (owner 2026-12-26 00:09, on every emulator, as Java since 2026-12-24) slower on the left, faster on the right
		if (slow) {
			buttons.add(new Button(SLOW_LABEL, KEY_SLOW_MOTION, GROUP_CENTER, x, 0, 0xFF3A3F47, 0.6f, true));
			x += 2.6f;
		}
		if (fast) buttons.add(new Button(FAST_LABEL, KEY_FAST_FORWARD, GROUP_CENTER, x, 0, 0xFF3A3F47, 0.6f, true));
	}

	/** The game screen can fast-forward (setFastForwardSupported), so the » button may be shown. */
	private boolean ffSupported;

	/** A screen with only its one fast-forward (2×, no slow-down). */
	public void setFastForwardSupported(boolean on) {
		setSpeedSupport(on ? new int[]{200} : SpeedSupport.NONE, SpeedSupport.NONE);
	}

	/**
	 * The speeds the game screen's emulator runs at (SpeedSupport): the speed-up button where it
	 * has any, the slow-down button where it can run slower (UI-45).
	 */
	public void setSpeedSupport(int[] fast, int[] slow) {
		fastValues = fast != null ? fast : SpeedSupport.NONE;
		slowValues = slow != null ? slow : SpeedSupport.NONE;
		ffSupported = fastValues.length > 0;
	}

	// ---------------------------------------------------------------- speed-up and slow-down (UI-45)

	/** The buttons' saved names (their place and look are kept under them): not what they show (never change
	 * them: saved schemes find their buttons by these; what is shown is {@link #shownLabel}). */
	static final String FAST_LABEL = "2\u00D7", SLOW_LABEL = "0,5\u00D7";
	/** The slow-down button (on screen, or a gamepad button set up for it). */
	public static final int KEY_SLOW_MOTION = KeyEvent.KEYCODE_MEDIA_REWIND;
	public static final int SPEED_NONE = 0, SPEED_FAST = 1, SPEED_SLOW = 2;
	public static final int MODE_HOLD = 0, MODE_TOGGLE = 1;
	private int[] fastValues = SpeedSupport.NONE, slowValues = SpeedSupport.NONE;
	/** the speed change in force: SPEED_FAST, SPEED_SLOW or none; one at a time (no multiplying) */
	private int speedActive = SPEED_NONE;
	/** a gamepad's speed button held (key repeats are no new press: no double toggling) */
	private final boolean[] padSpeedDown = new boolean[3];
	/** the change came from a gamepad: it ends when that gamepad goes */
	private boolean speedFromPad;

	private static String speedKey(int kind) {
		return kind == SPEED_FAST ? "speed.fast" : "speed.slow";
	}

	private int[] speedValues(int kind) {
		if (netOn) return SpeedSupport.NONE;
		return kind == SPEED_FAST ? fastValues : kind == SPEED_SLOW ? slowValues : SpeedSupport.NONE;
	}

	/** The button's speed in percent: its own (scheme), else 2× / 0,5×; always one the emulator runs. */
	int speedValue(int kind) {
		int[] vs = speedValues(kind);
		if (vs.length == 0) return 100;
		float[] v = settings != null && settings.style != null ? settings.style.get(speedKey(kind)) : null;
		int want = v != null && v.length >= 1 ? Math.round(v[0]) : kind == SPEED_FAST ? oldFastSpeed() : SpeedSupport.SLOW_DEFAULT;
		if (SpeedSupport.has(vs, want)) return want;
		int def = kind == SPEED_FAST ? SpeedSupport.FAST_DEFAULT : SpeedSupport.SLOW_DEFAULT;
		return SpeedSupport.has(vs, def) ? def : vs[0];
	}

	/** The console's old «Скорость игры» above 100 % becomes its speed-up's value (UI-45). */
	private int oldFastSpeed() {
		int sp = platform != null ? GraphicsSettings.speedFor(getContext(), platform) : 100;
		return sp > 100 ? sp : SpeedSupport.FAST_DEFAULT;
	}

	int speedMode(int kind) {
		float[] v = settings != null && settings.style != null ? settings.style.get(speedKey(kind)) : null;
		return v != null && v.length >= 2 && Math.round(v[1]) == MODE_TOGGLE ? MODE_TOGGLE : MODE_HOLD;
	}

	void setSpeedValue(int kind, int percent) {
		if (settings == null) return;
		settings.style.put(speedKey(kind), new float[]{percent, speedMode(kind)});
		invalidate();
		changed();
	}

	void setSpeedMode(int kind, int mode) {
		if (settings == null) return;
		settings.style.put(speedKey(kind), new float[]{speedValue(kind), mode});
		changed();
	}

	/** Which speed button is chosen in the editor (SPEED_NONE: another thing). */
	int selectionSpeedKind() {
		String sel = selection;
		if (sel == null) return SPEED_NONE;
		for (Button b : buttons) {
			if (!b.id().equals(sel)) continue;
			if (b.keyCode == KEY_FAST_FORWARD) return SPEED_FAST;
			if (b.keyCode == KEY_SLOW_MOTION) return SPEED_SLOW;
		}
		return SPEED_NONE;
	}

	/** What the button shows: its speed («3×», «0,5×»). */
	private String shownLabel(Button b) {
		if (b.keyCode == KEY_FAST_FORWARD && fastValues.length > 0) return SpeedSupport.label(speedValue(SPEED_FAST), LocaleText.locale(getContext()));
		if (b.keyCode == KEY_SLOW_MOTION && slowValues.length > 0) return SpeedSupport.label(speedValue(SPEED_SLOW), LocaleText.locale(getContext()));
		// REPAIR-07: SLOW_LABEL «0,5×» is the button's saved name (kept as it is); shown, the number is the
		// language's («0.5×» in English)
		if (b.keyCode == KEY_SLOW_MOTION && SLOW_LABEL.equals(b.label)) return SpeedSupport.label(SpeedSupport.SLOW_DEFAULT, LocaleText.locale(getContext()));
		return b.label;
	}

	/** A speed button that is on (toggled, or held): drawn pressed. */
	private boolean speedLit(Button b) {
		return b.keyCode == KEY_FAST_FORWARD && speedActive == SPEED_FAST || b.keyCode == KEY_SLOW_MOTION && speedActive == SPEED_SLOW;
	}

	/**
	 * A speed button went down or up (screen or gamepad). Hold: on while held, 1× when let go;
	 * toggle: each press on / off. Turning one on turns the other off; letting go of one never
	 * ends the other.
	 */
	private void speedButton(int kind, boolean down, boolean fromPad) {
		if (speedValues(kind).length == 0 || editMode) return;
		if (speedMode(kind) == MODE_TOGGLE) {
			if (!down) return;
			if (speedActive == kind) setSpeed(SPEED_NONE, fromPad);
			else setSpeed(kind, fromPad);
		} else if (down) {
			setSpeed(kind, fromPad);
		} else if (speedActive == kind) {
			setSpeed(SPEED_NONE, fromPad);
		}
	}

	private void setSpeed(int kind, boolean fromPad) {
		if (speedActive == kind) return;
		speedActive = kind;
		speedFromPad = fromPad && kind != SPEED_NONE;
		int pct = kind == SPEED_NONE ? 100 : speedValue(kind);
		// (MAX goes to the engine as it is: only engines that run unpaced list it, FEATURE-08)
		if (BuildConfig.DEBUG) Log.d("MBPAD", "speed " + pct + "%");
		if (listener != null) listener.onSpeed(pct);
		invalidate();
	}

	/** The speed buttons as plain keys (Controls: a gamepad button is being given to one of them). */
	private boolean speedAsKeys;

	public void setSpeedAsKeys(boolean on) {
		speedAsKeys = on;
	}

	/** Back to the console's speed (pause menu, leaving the game, the window losing the focus …). */
	public void resetSpeed() {
		padSpeedDown[SPEED_FAST] = padSpeedDown[SPEED_SLOW] = false;
		setSpeed(SPEED_NONE, false);
	}

	/** Debug tests (tools/ci/ff-test.sh): the screen's speed as a speed button would set it. */
	public void speedForTest(int percent) {
		if (BuildConfig.DEBUG && listener != null) listener.onSpeed(percent);
	}

	/** Pause menu: the speed-up or slow-down on (or off: SPEED_NONE), with the button's speed. */
	public void setSpeedFromMenu(int kind) {
		setSpeed(kind, false);
	}

	private final android.hardware.input.InputManager.InputDeviceListener padGone =
			new android.hardware.input.InputManager.InputDeviceListener() {
				@Override
				public void onInputDeviceAdded(int id) {
					hideIfPad();
				}

				@Override
				public void onInputDeviceRemoved(int id) {
					// a gamepad went away: the speed it changed goes back to 1×, its turbo / macros stop
					if (speedFromPad) resetSpeed();
					plus.stopAll();
					if (listener != null) listener.onInputDeviceGone(id); // (CTRL-002) its held stick and buttons
				}

				@Override
				public void onInputDeviceChanged(int id) {
				}
			};

	/** The » button: fast-forward on / off (the game screen handles this key itself). */
	public static final int KEY_FAST_FORWARD = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
	/** A gamepad button assigned to the ⋮ menu (Controls → set up the gamepad). */
	public static final int KEY_MENU = KeyEvent.KEYCODE_MENU;
	/** Package C+D: buttons that open Emuvo's on-screen keyboard / virtual mouse (never sent to a core). */
	public static final int KEY_KEYBOARD = KeyEvent.KEYCODE_LANGUAGE_SWITCH;
	public static final int KEY_MOUSE = KeyEvent.KEYCODE_PICTSYMBOLS;

	/**
	 * A gamepad button whose assignment is 2× or the ⋮ menu: does what the on-screen button does
	 * (2× through the game screen's own onKey, the menu by clicking the ⋮ button). True if handled.
	 */
	public boolean gamepadSpecial(int target, boolean down) {
		return gamepadSpecial(target, down, null);
	}

	/**
	 * FEATURE PACK 02: the same, and with {@code sink} (how the engine presses a key for a gamepad) a
	 * gamepad button with turbo, a macro, a hotkey action or a hotkey combo is done here too.
	 */
	public boolean gamepadSpecial(int target, boolean down, @androidx.annotation.Nullable PadPlus.Sink sink) {
		int combo = plus.combo(plusCfg, target, down, hotkeys);
		if (combo != 0) {
			doAction(combo, down);
			return true;
		}
		if (PadPlus.isHotkey(target)) {
			doAction(target, down);
			return true;
		}
		if (PadPlus.isMacro(target)) {
			if (sink != null) plus.macroKey(plusCfg, target, down, sink);
			return true;
		}
		if (sink != null && target != KEY_MENU && target != KEY_FAST_FORWARD && target != KEY_SLOW_MOTION
				&& plus.turboKey(plusCfg, 1_000_000 + target, target, down, sink)) return true;
		if (target == KEY_FAST_FORWARD || target == KEY_SLOW_MOTION) {
			// the same speed and press mode as the on-screen button; a held key's repeats are not presses
			int kind = target == KEY_FAST_FORWARD ? SPEED_FAST : SPEED_SLOW;
			if (padSpeedDown[kind] == down) return true;
			padSpeedDown[kind] = down;
			speedButton(kind, down, true);
			return true;
		}
		if (target == KEY_MENU) {
			if (down) {
				View m = menuHiddenHere && menuRef != null ? menuRef : menuView();
				if (m != null) m.performClick();
			}
			return true;
		}
		return false;
	}

	public void setEditMode(boolean edit) {
		boolean was = editMode;
		editMode = edit;
		releaseAll();
		selection = null;
		snapX = snapY = false;
		// the ⋮ button is chosen and moved like the pad's buttons while editing (no menu then)
		View menu = menuView();
		if (menu != null) menu.setClickable(!edit);
		if (edit && !was) {
			// the editor opened from the game's ⋮: the set of the orientation it stands in, held
			// while editing (a fixed one, the layout screen's, stays as it is)
			if (restoreRequested == Integer.MIN_VALUE && lockedPortrait == null) {
				editInOrientation(getResources().getConfiguration().orientation
						== android.content.res.Configuration.ORIENTATION_PORTRAIT);
			}
			editor = PadEditor.show(this);
		} else if (!edit && editor != null) {
			editor.dismiss();
			editor = null;
		}
		boolean toControls = !edit && was && backToControls >= 0;
		boolean controlsPortrait = backToControls == 1;
		if (!edit && was) backToControls = -1;
		if (!edit && was) endEditOrientation(); // (UI-51) the orientation it was turned from
		placeMenu(); // the ⋮ button's opacity floor while editing
		if (toControls && reopenControls(controlsPortrait)) {
			// (MANUAL-13, owner 2026-12-05) PauseMenu → Управление → Изменить → Сохранить/Отмена →
			// Управление again (its set, its tab), not the pause menu; the game stays paused under it
			if (listener != null) listener.onEditMode(true);
			return;
		}
		if (edit != was && listener != null) listener.onEditMode(edit);
		if (edit) {
			removeCallbacks(idleHide);
			if (idleHidden) {
				idleHidden = false;
				syncMenu();
				if (listener != null) listener.onIdleHidden(false);
			}
		} else {
			wake();
		}
		invalidate();
	}

	public boolean isEditMode() {
		return editMode;
	}

	@Override
	protected void onSizeChanged(int w, int h, int oldw, int oldh) {
		super.onSizeChanged(w, h, oldw, oldh);
		if (settings != null && platform != null && settings.portrait != screenPortrait()) {
			// the game screen turned between portrait and landscape (UI-51): the other scheme set,
			// no restart; fingers let go first (no key held by a button that moves away)
			releaseAll();
			rebuild();
			if (listener != null) listener.onLayoutEdited();
			return;
		}
		computeLayout();
	}

	// ---- UI-51: a scheme set per orientation of the game screen

	/** the orientation the button editor holds the screen in (a scheme of the other one edited) */
	private Boolean lockedPortrait;
	private int restoreRequested = Integer.MIN_VALUE;

	/** The game screen is portrait now (its window, not the phone's position): the set to use. */
	private boolean screenPortrait() {
		if (lockedPortrait != null) return lockedPortrait;
		return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
	}

	private void syncOrientation() {
		if (settings != null && settings.portrait != screenPortrait()) settings.useOrientation(screenPortrait());
		refreshSkin();
	}

	// ---------------------------------------------------------------- FEATURE-03 console skins

	/** the skin drawn (null: Emuvo's own look, unchanged) */
	private ConsoleSkin skin;
	/** the orientation the skin was chosen for (logged when it changes) */
	private Boolean skinPortrait;
	/** a skin shown for a preview (the theme window), until applied or cancelled */
	private String previewSkin;

	/**
	 * FEATURE-03 option «Hide the controller with a gamepad»: while a physical gamepad is connected
	 * the on-screen controller (and its body plates) hides at once, as after 10 s untouched; a
	 * touch still shows it.
	 */
	private void hideIfPad() {
		// FP07 §9: Console Skins are not in Production at all (BuildConfig.SKINS false: R8 drops SkinStore / ConsoleSkin)
		if (!BuildConfig.SKINS || editMode || keepShown || !SkinStore.hideWithPad(getContext()) || !padConnected()) return;
		removeCallbacks(idleHide);
		post(idleHide);
		if (BuildConfig.DEBUG) Log.d("MBPAD", "pad hidden: gamepad connected");
	}

	private static boolean padConnected() {
		for (int id : android.view.InputDevice.getDeviceIds()) {
			android.view.InputDevice dev = android.view.InputDevice.getDevice(id);
			if (dev == null || dev.isVirtual()) continue;
			int src = dev.getSources();
			if ((src & android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
					|| (src & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK) return true;
		}
		return false;
	}

	/** The skin of this game / console in the screen's orientation (SkinStore). */
	public void refreshSkin() {
		if (!BuildConfig.SKINS || platform == null) return; // FP07 §9: Production keeps Emuvo's own look, no skin code
		String v = previewSkin != null ? previewSkin
				: SkinStore.variant(getContext(), platform, SkinStore.gameIdOf(settings != null ? settings.file : null), screenPortrait());
		ConsoleSkin next = ConsoleSkin.of(v, platform);
		String was = (skin != null ? skin.variant : ConsoleSkin.DEFAULT) + skinPortrait;
		skin = next;
		skinPortrait = screenPortrait();
		if (!was.equals((next != null ? next.variant : ConsoleSkin.DEFAULT) + skinPortrait)) {
			if (BuildConfig.DEBUG) Log.d("MBPAD", "skin " + platform.id + " " + v + (skinPortrait ? " portrait" : " landscape"));
			invalidate();
		}
	}

	/** A skin drawn for a preview (null: back to the chosen one). */
	public void previewSkin(String variant) {
		previewSkin = variant;
		refreshSkin();
		wake();
	}

	/** The variant drawn now. */
	public String skinVariant() {
		return skin != null ? skin.variant : ConsoleSkin.DEFAULT;
	}

	/** the game id of this screen's settings (null: the console's own layout) */
	public String gameId() {
		return gameIdOf(settings != null ? settings.file : null);
	}

	/** The game id of a game's settings file (files/retro/settings/&lt;id&gt;.json), or null (as SkinStore.gameIdOf,
	 *  here so Production, without the skin code, has it too). */
	private static String gameIdOf(java.io.File settingsFile) {
		if (settingsFile == null) return null;
		String n = settingsFile.getName();
		if (!n.endsWith(".json") || n.startsWith("_")) return null;
		return n.substring(0, n.length() - 5);
	}

	private final RectF plateBox = new RectF();
	private final android.graphics.Path shapePath = new android.graphics.Path();

	private static int withAlpha(int color, int alpha) {
		return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
	}

	private static int mix(int a, int b, float t) {
		int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
		int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
		return 0xFF000000 | ((int) (ar + (br - ar) * t) << 16) | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
	}

	private int skinAlpha(int a) {
		return Math.round(a * skin.alpha);
	}

	/** A body plate around a box (the controls under it keep their places). */
	private void plate(Canvas c, RectF box, float pad, int alpha) {
		if (skin.plate == 0 || box.isEmpty() || alpha <= 0) return;
		plateBox.set(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad);
		float r = Math.min(plateBox.width(), plateBox.height()) * skin.plateRound;
		fill.setColor(withAlpha(skin.plate, alpha));
		c.drawRoundRect(plateBox, r, r, fill);
		if (skin.plateEdge != 0) {
			stroke.setColor(withAlpha(skin.plateEdge, alpha));
			c.drawRoundRect(plateBox, r, r, stroke);
		}
	}

	/** Everything onDraw draws, in the skin's look. */
	private void drawSkinned(Canvas canvas, float d) {
		float oldStroke = stroke.getStrokeWidth();
		stroke.setStrokeWidth(Math.max(1f, skin.outlineDp * d));
		if (editMode && leftFree) drawArea(canvas, freeArea(), 0xFFC5CCD9, "left".equals(selection));
		if (editMode && rightCam) drawArea(canvas, camArea(), 0xFFC5CCD9, isRightSelection());
		boolean drawLeft = !(leftFree && keepShown);
		int la = drawLeft ? skinAlpha(styleAlpha("left")) : 0;
		if (leftFree && !editMode && !freeHeld) la = la / 3;
		float pad = unit * skin.platePad;
		// body plates: under the left control, the face buttons, START / SELECT
		if (!leftFree) {
			plateBox.set(dpadCenter.x - dpadRadius, dpadCenter.y - dpadRadius, dpadCenter.x + dpadRadius, dpadCenter.y + dpadRadius);
			plate(canvas, new RectF(plateBox), pad, la);
		}
		RectF face = new RectF(), mid = new RectF();
		int fa = 0, ma = 0;
		for (Button b : buttons) {
			if (b.mini) continue;
			if (b.group == GROUP_FACE || b.group == GROUP_C) {
				if (face.isEmpty()) face.set(b.bounds);
				else face.union(b.bounds);
				fa = Math.max(fa, skinAlpha(styleAlpha(b.id())));
			} else if (b.group == GROUP_CENTER) {
				if (mid.isEmpty()) mid.set(b.bounds);
				else mid.union(b.bounds);
				ma = Math.max(ma, skinAlpha(styleAlpha(b.id())));
			}
		}
		plate(canvas, face, pad, fa);
		// (no plate under START / SELECT: on a DS or in portrait they stand over the game picture)
		// the left control
		if (analog) {
			fill.setColor(withAlpha(skin.stickBase, la));
			canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, fill);
			if (skin.outline != 0) {
				stroke.setColor(withAlpha(skin.outline, outlineAlpha(la)));
				canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, stroke);
			}
			float kx = Float.isNaN(knob.x) ? dpadCenter.x : knob.x;
			float ky = Float.isNaN(knob.y) ? dpadCenter.y : knob.y;
			fill.setColor(withAlpha(skin.stickKnob, la));
			canvas.drawCircle(kx, ky, dpadRadius * 0.46f, fill);
			if (skin.gloss) {
				fill.setColor(withAlpha(0xFFFFFFFF, la / 6));
				canvas.drawCircle(kx, ky - dpadRadius * 0.12f, dpadRadius * 0.3f, fill);
			}
		} else if (skin.dpadCross) {
			drawCross(canvas, la);
		} else {
			fill.setColor(withAlpha(skin.dpad, la));
			canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, fill);
			if (skin.outline != 0) {
				stroke.setColor(withAlpha(skin.outline, outlineAlpha(la)));
				canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, stroke);
			}
			skinArrow(canvas, 0, -1, dpadState[0], la, 0.62f);
			skinArrow(canvas, 0, 1, dpadState[1], la, 0.62f);
			skinArrow(canvas, -1, 0, dpadState[2], la, 0.62f);
			skinArrow(canvas, 1, 0, dpadState[3], la, 0.62f);
		}
		if (hasMini && miniStick) {
			int a = skinAlpha(styleAlpha("mini"));
			fill.setColor(withAlpha(skin.stickBase, a));
			canvas.drawCircle(miniCenter.x, miniCenter.y, miniRadius, fill);
			fill.setColor(withAlpha(skin.stickKnob, a));
			canvas.drawCircle(Float.isNaN(miniKnob.x) ? miniCenter.x : miniKnob.x,
					Float.isNaN(miniKnob.y) ? miniCenter.y : miniKnob.y, miniRadius * 0.46f, fill);
		}
		if (rightStick) {
			int a = skinAlpha(styleAlpha("rs"));
			fill.setColor(withAlpha(skin.stickBase, a));
			canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius, fill);
			if (skin.outline != 0) {
				stroke.setColor(withAlpha(skin.outline, outlineAlpha(a)));
				canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius, stroke);
			}
			// the console's own colour of its second stick (GameCube C stick: yellow) when it has one
			int knobColor = platform == Platform.GAMECUBE && ConsoleSkin.CLASSIC.equals(skin.variant) ? 0xFFE8C21E : skin.stickKnob;
			fill.setColor(withAlpha(knobColor, a));
			canvas.drawCircle(Float.isNaN(rsKnob.x) ? rsCenter.x : rsKnob.x, Float.isNaN(rsKnob.y) ? rsCenter.y : rsKnob.y,
					rsRadius * 0.46f, fill);
		}
		for (Button b : buttons) {
			if (speedHidden(b)) continue;
			int ba = skinAlpha(styleAlpha(b.mini ? "mini" : b.id()));
			boolean lit = b.pressed || speedLit(b);
			String label = textOnly(shownLabel(b));
			boolean round = !(b.pill || b.group == GROUP_SHOULDER);
			int base = b.group == GROUP_SHOULDER ? skin.shoulder : b.group == GROUP_CENTER || b.pill ? skin.center
					: b.mini ? skin.dpad : skin.buttonColor(b.label);
			RectF r = b.bounds;
			// the console's biggest button (GameCube / Wii A) drawn a little larger around its centre
			RectF shape = r;
			if (round && b.label.equals(skin.bigButton)) {
				float g = r.width() * 0.15f;
				shape = new RectF(r.left - g, r.top - g, r.right + g, r.bottom + g);
			}
			// pressed: the button sinks (a little smaller) and lights in the skin's pressed colour
			if (lit) {
				float in = shape.width() * 0.05f;
				shape = new RectF(shape.left + in, shape.top + in, shape.right - in, shape.bottom - in);
			}
			int col = lit ? mix(base, skin.pressed, 0.65f) : base;
			fill.setColor(withAlpha(col, ba));
			float rad = shape.height() / 2f;
			if (round) canvas.drawOval(shape, fill);
			else canvas.drawRoundRect(shape, rad, rad, fill);
			if (skin.gloss && !lit) {
				fill.setColor(withAlpha(0xFFFFFFFF, ba / 7));
				RectF top = new RectF(shape.left + shape.width() * 0.18f, shape.top + shape.height() * 0.08f,
						shape.right - shape.width() * 0.18f, shape.top + shape.height() * 0.48f);
				if (round) canvas.drawOval(top, fill);
				else canvas.drawRoundRect(top, top.height() / 2f, top.height() / 2f, fill);
			}
			if (skin.outline != 0) {
				stroke.setColor(withAlpha(skin.outline, outlineAlpha(ba)));
				if (round) canvas.drawOval(shape, stroke);
				else canvas.drawRoundRect(shape, rad, rad, stroke);
			}
			int lc = lit ? skin.pressedText : b.group == GROUP_CENTER || b.pill ? skin.centerText : skin.labelColor(b.label);
			if (skin.shapes && drawMark(canvas, label, shape, withAlpha(lc, Math.min(255, ba + 60)))) continue;
			text.setColor(withAlpha(lc, Math.min(255, ba + 60)));
			text.setTextSize(shape.height() * (round ? 0.5f : 0.42f));
			canvas.drawText(label, shape.centerX(), shape.centerY() - (text.descent() + text.ascent()) / 2f, text);
		}
		stroke.setStrokeWidth(oldStroke);
		stroke.setColor(Color.WHITE);
		if (editMode) drawEditMarks(canvas, d);
		if (marked != 0) drawMarked(canvas, d);
	}

	/** A cross d-pad: two arms, the pressed arm lit, a mark on each arm. */
	private void drawCross(Canvas c, int alpha) {
		float R = dpadRadius * 0.92f, w = dpadRadius * 0.36f;
		float cx = dpadCenter.x, cy = dpadCenter.y;
		fill.setColor(withAlpha(skin.dpad, alpha));
		RectF h = new RectF(cx - R, cy - w, cx + R, cy + w), v = new RectF(cx - w, cy - R, cx + w, cy + R);
		float rr = w * 0.35f;
		c.drawRoundRect(h, rr, rr, fill);
		c.drawRoundRect(v, rr, rr, fill);
		int lit = withAlpha(mix(skin.dpad, skin.dpadPressed, 0.6f), alpha);
		fill.setColor(lit);
		if (dpadState[0]) c.drawRoundRect(new RectF(cx - w, cy - R, cx + w, cy - w), rr, rr, fill);
		if (dpadState[1]) c.drawRoundRect(new RectF(cx - w, cy + w, cx + w, cy + R), rr, rr, fill);
		if (dpadState[2]) c.drawRoundRect(new RectF(cx - R, cy - w, cx - w, cy + w), rr, rr, fill);
		if (dpadState[3]) c.drawRoundRect(new RectF(cx + w, cy - w, cx + R, cy + w), rr, rr, fill);
		if (skin.outline != 0) {
			stroke.setColor(withAlpha(skin.outline, outlineAlpha(alpha)));
			c.drawRoundRect(h, rr, rr, stroke);
			c.drawRoundRect(v, rr, rr, stroke);
		}
		skinArrow(c, 0, -1, false, alpha, 0.66f);
		skinArrow(c, 0, 1, false, alpha, 0.66f);
		skinArrow(c, -1, 0, false, alpha, 0.66f);
		skinArrow(c, 1, 0, false, alpha, 0.66f);
	}

	private void skinArrow(Canvas c, int dx, int dy, boolean pressed, int alpha, float at) {
		float cx = dpadCenter.x + dx * dpadRadius * at;
		float cy = dpadCenter.y + dy * dpadRadius * at;
		float s = dpadRadius * 0.15f;
		fill.setColor(withAlpha(pressed ? skin.dpadPressed : skin.dpadMark, alpha));
		android.graphics.Path p = arrow;
		p.rewind();
		p.moveTo(cx + dx * s, cy + dy * s);
		p.lineTo(cx - dx * s + dy * s, cy - dy * s + dx * s);
		p.lineTo(cx - dx * s - dy * s, cy - dy * s - dx * s);
		p.close();
		c.drawPath(p, fill);
	}

	/** △ ○ ✕ □ drawn as lines (no font glyph); false for any other label. */
	private boolean drawMark(Canvas c, String label, RectF r, int color) {
		float cx = r.centerX(), cy = r.centerY(), s = r.width() * 0.22f;
		Paint p = new Paint(stroke);
		p.setColor(color);
		p.setStrokeWidth(Math.max(2f, r.width() * 0.075f));
		p.setStrokeJoin(Paint.Join.ROUND);
		p.setStrokeCap(Paint.Cap.ROUND);
		switch (label) {
			case "\u25B3":
				shapePath.rewind();
				shapePath.moveTo(cx, cy - s * 1.05f);
				shapePath.lineTo(cx + s * 1.05f, cy + s * 0.75f);
				shapePath.lineTo(cx - s * 1.05f, cy + s * 0.75f);
				shapePath.close();
				c.drawPath(shapePath, p);
				return true;
			case "\u25CB":
				c.drawCircle(cx, cy, s, p);
				return true;
			case "\u2715":
				c.drawLine(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f, p);
				c.drawLine(cx + s * 0.85f, cy - s * 0.85f, cx - s * 0.85f, cy + s * 0.85f, p);
				return true;
			case "\u25A1":
				c.drawRect(cx - s * 0.85f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f, p);
				return true;
			default:
				return false;
		}
	}

	/** The editor of a console's buttons (no game): the set of the orientation it edits, fixed. */
	public void lockOrientation(boolean portrait) {
		lockedPortrait = portrait;
		syncOrientation();
	}

	/**
	 * «Изменить» on a scheme of the other orientation: the game screen turns to it while the editor
	 * is open, and back to its own orientation setting after.
	 */
	private void editInOrientation(boolean portrait) {
		android.app.Activity a = getContext() instanceof android.app.Activity ? (android.app.Activity) getContext() : null;
		lockedPortrait = portrait;
		// held there while editing, also when the screen already stood so (owner, 2026-12-01: with
		// «Автоповорот» laying the phone down turned the portrait set's editor to landscape)
		if (a != null) {
			if (restoreRequested == Integer.MIN_VALUE) restoreRequested = a.getRequestedOrientation();
			// (MANUAL-12) held: Автоповорот's sensor listener and the game's orientation wait meanwhile
			Orientation.hold(a, portrait ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
					: android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
		}
		syncOrientation();
	}

	/** The editor closed: the game screen's own orientation again. */
	// (lint WrongConstant, night 6: restoreRequested is the activity's own earlier getRequestedOrientation())
	@android.annotation.SuppressLint("WrongConstant")
	private void endEditOrientation() {
		android.app.Activity a = getContext() instanceof android.app.Activity ? (android.app.Activity) getContext() : null;
		boolean wasLocked = lockedPortrait != null && restoreRequested != Integer.MIN_VALUE;
		if (a != null) Orientation.release(a);
		if (a != null && restoreRequested != Integer.MIN_VALUE) a.setRequestedOrientation(restoreRequested);
		restoreRequested = Integer.MIN_VALUE;
		if (wasLocked) lockedPortrait = null;
	}

	// ---------------------------------------------------------------- debug: touches from the CI

	/** (MANUAL-13) -1: the editor was not opened from Управление; 0 / 1: from its landscape / portrait set. */
	private int backToControls = -1;

	/** Управление of this game again, on the set the editor edited. False when it cannot be opened. */
	private boolean reopenControls(boolean portrait) {
		if (!(getContext() instanceof android.app.Activity) || settings == null || settings.file == null) return false;
		String name = settings.file.getName();
		if (!name.endsWith(".json")) return false;
		android.os.Bundle b = new android.os.Bundle();
		b.putString(AppScreens.EXTRA_GAME_ID, name.substring(0, name.length() - 5));
		b.putInt("tab", 0); // the screen buttons' tab
		b.putBoolean("schemes_portrait", portrait);
		boolean ok = AppScreens.open((android.app.Activity) getContext(), AppScreens.CONTROLS, b, 0);
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "editor closed: back to Управление " + (portrait ? "portrait" : "landscape") + " " + ok);
		return ok;
	}

	/** Debug builds: "adb shell am broadcast -a app.emuvo.PAD_TOUCH -p &lt;pkg&gt; --ef x X --ef y Y [--el ms 160]" */
	public static final String TEST_TOUCH = "app.emuvo.PAD_TOUCH";
	private android.content.BroadcastReceiver testTouch;

	@Override
	protected void onAttachedToWindow() {
		super.onAttachedToWindow();
		wake();
		// (MEM-001) shown again after it was taken off the screen: the game's pad once more
		if (active == null && settings != null) active = this;
		android.hardware.input.InputManager im = (android.hardware.input.InputManager) getContext().getSystemService(Context.INPUT_SERVICE);
		if (im != null) im.registerInputDeviceListener(padGone, null);
		if (!BuildConfig.DEBUG || testTouch != null) return;
		// a finger on the screen as a test sends it (the owner's phone does not let adb inject
		// touches): the same hit test and key codes as a real touch, at screen coordinates
		testTouch = new android.content.BroadcastReceiver() {
			@Override
			public void onReceive(Context c, android.content.Intent i) {
				// (MANUAL-12 test) --ez edit true|false [--es set portrait|landscape]: the button
				// editor opened / closed as from Управление's «Изменить» on that set
				// (speed test, owner 2026-12-20) --ei speed PERCENT: as the speed buttons give it (0: the engine's maximum)
				if (i.hasExtra("speed")) {
					int p = i.getIntExtra("speed", 100);
					Log.d("MBPAD", "test speed " + p);
					if (listener != null) listener.onSpeed(p);
					return;
				}
				if (i.hasExtra("edit")) {
					boolean on = i.getBooleanExtra("edit", false);
					String set = i.getStringExtra("set");
					if (on && set != null) editInOrientation("portrait".equals(set));
					setEditMode(on);
					Log.d("MBPAD", "test edit " + on + " " + set);
					return;
				}
				if (getVisibility() != VISIBLE) return;
				int[] at = new int[2];
				getLocationOnScreen(at);
				float x = i.getFloatExtra("x", 0) - at[0], y = i.getFloatExtra("y", 0) - at[1];
				long ms = i.getLongExtra("ms", 160);
				long t = android.os.SystemClock.uptimeMillis();
				MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
				dispatchTouchEvent(down);
				down.recycle();
				Log.d("MBPAD", "test touch " + Math.round(x + at[0]) + " " + Math.round(y + at[1]));
				postDelayed(() -> {
					MotionEvent up = MotionEvent.obtain(t, android.os.SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0);
					dispatchTouchEvent(up);
					up.recycle();
				}, ms);
			}
		};
		android.content.IntentFilter filter = new android.content.IntentFilter(TEST_TOUCH);
		// (exported test hook, debug builds only; android.* only - the pad also runs in :n64, CDC-9)
		PlatformUi.registerExported(getContext(), testTouch, filter);
	}

	@Override
	protected void onDetachedFromWindow() {
		removeCallbacks(idleHide);
		// (MEM-001) the screen is gone: the static reference would keep it (this view holds its Activity) in
		// memory until the next game of this process, and for ever in the library's process (button editor)
		if (active == this) active = null;
		resetSpeed(); // leaving the game: 1× (UI-45)
		android.hardware.input.InputManager im = (android.hardware.input.InputManager) getContext().getSystemService(Context.INPUT_SERVICE);
		if (im != null) im.unregisterInputDeviceListener(padGone);
		if (testTouch != null) {
			try {
				getContext().unregisterReceiver(testTouch);
			} catch (RuntimeException ignored) {
			}
			testTouch = null;
		}
		super.onDetachedFromWindow();
	}

	private void computeLayout() {
		computeLayoutOnly();
		logLayout();
		post(this::placeMenu);
	}

	/**
	 * Debug builds: every button's label, RetroPad key code and centre on the screen
	 * ("MBPAD btn &lt;system&gt; &lt;key code&gt; &lt;x&gt; &lt;y&gt; &lt;radius&gt; &lt;label&gt;"), read by
	 * tools/ci/pad-map-test.sh, which taps each one and checks what reaches the game.
	 */
	private void logLayout() {
		if (!BuildConfig.DEBUG || platform == null) return;
		post(() -> {
			if (unit == 0) return;
			int[] at = new int[2];
			getLocationOnScreen(at);
			String sys = platform.id;
			for (Button b : buttons) {
				if (b.label == null || b.bounds.isEmpty()) continue;
				Log.d("MBPAD", "btn " + sys + " " + b.keyCode + " " + Math.round(at[0] + b.bounds.centerX()) + " "
						+ Math.round(at[1] + b.bounds.centerY()) + " " + Math.round(b.bounds.width() / 2) + " " + b.label);
			}
			Log.d("MBPAD", "dpad " + sys + " " + Math.round(at[0] + dpadCenter.x) + " " + Math.round(at[1] + dpadCenter.y)
					+ " " + Math.round(dpadRadius) + " analog=" + analog);
			if (rightStick) {
				Log.d("MBPAD", "rstick " + sys + " " + Math.round(at[0] + rsCenter.x) + " " + Math.round(at[1] + rsCenter.y)
						+ " " + Math.round(rsRadius));
			}
		});
	}

	private void computeLayoutOnly() {
		int w = getWidth(), h = getHeight();
		if (w == 0 || h == 0 || settings == null) return;
		float scale = settings.padScale;
		unit = Math.min(w, h) * 0.075f * scale;
		boolean landscape = w > h;
		float margin = unit * 0.6f;
		dpadRadius = unit * 2.4f;
		anchors[GROUP_DPAD].set(margin + dpadRadius, h - margin - dpadRadius - (landscape ? unit * 0.6f : unit * 1.4f));
		anchors[GROUP_FACE].set(w - margin - unit * 2.5f, anchors[GROUP_DPAD].y);
		anchors[GROUP_SHOULDER].set(w / 2f, landscape ? margin + unit * 0.7f : h * 0.5f);
		anchors[GROUP_CENTER].set(w / 2f, h - margin - unit * 0.5f);
		anchors[GROUP_C].set(anchors[GROUP_FACE]);
		for (int g = 0; g < GROUPS; g++) {
			anchors[g].x += settings.offsetX[g] * w;
			anchors[g].y += settings.offsetY[g] * h;
		}
		dpadCenter.set(anchors[GROUP_DPAD]);
		if (dpadBelowStick) dpadCenter.y -= unit * 3.15f; // the stick above the d-pad
		dpadRadius *= styleScale("left");
		homeDpad.set(dpadCenter);
		// the small d-pad: above the stick (PS2, N64, Wii Classic) or below it (GameCube, Dreamcast)
		if (hasMini) {
			PointF a = anchors[GROUP_DPAD];
			if (dpadBelowStick) {
				miniCenter.set(a.x + (platform == Platform.GAMECUBE ? 0.9f : 0f) * unit * 1.05f, a.y + 1.0f * unit * 1.05f);
			} else {
				miniCenter.set(a.x, a.y - 4.2f * unit * 1.05f);
			}
			float[] md = settings.detached.get("mini");
			if (md != null && md.length >= 2) miniCenter.set(md[0] * w, md[1] * h);
			miniRadius = unit * 1.35f * styleScale("mini");
		}
		for (Button b : buttons) {
			float r = unit * b.sizeFactor;
			if (b.mini) {
				float ms = styleScale("mini");
				r *= ms;
				float mx = miniCenter.x + b.dx * unit * 1.05f * ms, my = miniCenter.y + b.dy * unit * 1.05f * ms;
				b.bounds.set(mx - r, my - r, mx + r, my + r);
				continue;
			}
			PointF a = anchors[b.group];
			float cx, cy;
			if (b.group == GROUP_SHOULDER) {
				float sw = unit * 2.6f, sh = unit * 0.95f;
				float edge = b.dx < 0 ? margin + sw / 2f + settings.offsetX[GROUP_SHOULDER] * w
						: w - margin - sw / 2f + settings.offsetX[GROUP_SHOULDER] * w;
				cx = edge;
				cy = a.y + b.dy * (sh + unit * 0.3f);
				b.bounds.set(cx - sw / 2f, cy - sh / 2f, cx + sw / 2f, cy + sh / 2f);
				continue;
			}
			cx = a.x + b.dx * unit * 1.05f;
			cy = a.y + b.dy * unit * 1.05f;
			if (b.pill) {
				float pw = unit * 1.9f, ph = unit * 0.75f;
				b.bounds.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
			} else {
				b.bounds.set(cx - r, cy - r, cx + r, cy + r);
			}
		}
		separateFaceButtons(w, h, margin);
		// detached buttons: their own place and size
		for (Button b : buttons) {
			float[] d = settings.detached.get(b.id());
			if (d == null || d.length < 3) continue;
			float cx = d[0] * w, cy = d[1] * h;
			float bw = b.bounds.width() * d[2], bh = b.bounds.height() * d[2];
			b.bounds.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f);
		}
		// each button's own size (button editor)
		for (Button b : buttons) {
			if (b.mini) continue;
			float sc = styleScale(b.id());
			if (sc == 1f) continue;
			float cx = b.bounds.centerX(), cy = b.bounds.centerY();
			float bw = b.bounds.width() * sc, bh = b.bounds.height() * sc;
			b.bounds.set(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f);
		}
		if (rightStick) {
			// left of the face buttons in landscape; above them in portrait or when it would touch
			// START / SELECT (narrow screens, tablets). Moves with the face buttons.
			rsRadius = unit * 1.6f;
			PointF f = anchors[GROUP_FACE];
			float faceLeft = Float.MAX_VALUE, centerRight = -Float.MAX_VALUE;
			for (Button b : buttons) {
				if (b.group == GROUP_FACE && !settings.detached.containsKey(b.id())) faceLeft = Math.min(faceLeft, b.bounds.left);
				if (b.group == GROUP_CENTER) centerRight = Math.max(centerRight, b.bounds.right);
			}
			if (platform == Platform.N64) {
				// the C buttons as a stick: where they were
				PointF c = anchors[GROUP_C];
				rsCenter.set(c.x + 0.9f * unit * 1.05f, c.y - 0.7f * unit * 1.05f);
			} else {
				rsCenter.set(faceLeft - unit * 0.5f - rsRadius, f.y + unit * 1.1f);
				if (!landscape || rsCenter.x - rsRadius < centerRight + unit * 0.4f) {
					rsCenter.set(f.x - unit * 0.6f, f.y - unit * 4.6f);
				}
			}
			float[] rd = settings.detached.get("rs");
			if (rd != null && rd.length >= 2) rsCenter.set(rd[0] * w, rd[1] * h);
			rsRadius *= styleScale("rs");
		}
	}

	/**
	 * The face buttons of every layout are placed by hand and touched or overlapped each other
	 * (SNES/PlayStation diamond, Mega Drive A/B/C and X/Y/Z, N64, GameCube, Wii). Push touching
	 * buttons apart until a small gap is left between them, then move the whole group back onto
	 * the screen if it went over an edge. The layout's shape stays the same.
	 */
	private void separateFaceButtons(int w, int h, float margin) {
		List<Button> face = new ArrayList<>();
		for (Button b : buttons) {
			if ((b.group == GROUP_FACE || b.group == GROUP_C) && !b.pill && !settings.detached.containsKey(b.id())) face.add(b);
		}
		int n = face.size();
		if (n < 2) return;
		float[] x = new float[n], y = new float[n], r = new float[n];
		for (int i = 0; i < n; i++) {
			RectF bb = face.get(i).bounds;
			x[i] = bb.centerX();
			y[i] = bb.centerY();
			r[i] = bb.width() / 2f;
		}
		float gap = unit * 0.18f;
		for (int it = 0; it < 60; it++) {
			boolean moved = false;
			for (int i = 0; i < n; i++) {
				for (int j = i + 1; j < n; j++) {
					float dx = x[j] - x[i], dy = y[j] - y[i];
					float d = (float) Math.hypot(dx, dy);
					float need = r[i] + r[j] + gap;
					if (d >= need) continue;
					if (d < 0.001f) {
						dx = 1;
						dy = 0;
						d = 1;
					}
					float push = (need - d) / 2f, ux = dx / d, uy = dy / d;
					x[i] -= ux * push;
					y[i] -= uy * push;
					x[j] += ux * push;
					y[j] += uy * push;
					moved = true;
				}
			}
			if (!moved) break;
		}
		float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
		for (int i = 0; i < n; i++) {
			minX = Math.min(minX, x[i] - r[i]);
			maxX = Math.max(maxX, x[i] + r[i]);
			minY = Math.min(minY, y[i] - r[i]);
			maxY = Math.max(maxY, y[i] + r[i]);
		}
		float sx = 0, sy = 0;
		if (maxX > w - margin) sx = w - margin - maxX;
		if (minX + sx < margin) sx = margin - minX;
		if (maxY > h - margin) sy = h - margin - maxY;
		if (minY + sy < margin) sy = margin - minY;
		for (int i = 0; i < n; i++) {
			face.get(i).bounds.set(x[i] - r[i] + sx, y[i] - r[i] + sy, x[i] + r[i] + sx, y[i] + r[i] + sy);
		}
	}

	@Override
	protected void onDraw(Canvas canvas) {
		if (settings == null) return;
		if (idleHidden && !editMode) return; // not touched for a while (scheduleIdleHide)
		draws++;
		if (unit == 0) computeLayout();
		float d = getResources().getDisplayMetrics().density;
		// FEATURE-03: a console skin draws the same elements at the same places (touch unchanged)
		if (skin != null) {
			long t0 = BuildConfig.DEBUG ? System.nanoTime() : 0;
			drawSkinned(canvas, d);
			drawCaptions(canvas, d);
			if (BuildConfig.DEBUG) drawTimed(t0);
			return;
		}
		long t0 = BuildConfig.DEBUG ? System.nanoTime() : 0;
		drawDefault(canvas, d);
		drawCaptions(canvas, d);
		if (BuildConfig.DEBUG) drawTimed(t0);
	}

	/** debug (FP04 test): the average time of 30 draws, per skin */
	private long drawNs;
	private int drawN;

	private void drawTimed(long t0) {
		drawNs += System.nanoTime() - t0;
		if (++drawN >= 30) {
			Log.d("MBPAD", "draw avg " + (drawNs / drawN / 1000) + " us skin=" + skinVariant() + " " + (platform != null ? platform.id : ""));
			drawNs = 0;
			drawN = 0;
		}
	}

	/** Emuvo's own look (no skin): as before FEATURE-03. */
	private void drawDefault(Canvas canvas, float d) {
		// the free / camera areas: outlined while editing, nothing while playing
		// UI-76: the editor's marks white-grey (were amber / blue)
		if (editMode && leftFree) drawArea(canvas, freeArea(), 0xFFC5CCD9, "left".equals(selection));
		if (editMode && rightCam) drawArea(canvas, camArea(), 0xFFC5CCD9, isRightSelection());
		// left control (d-pad or stick); the gamepad setup has no free area: nothing drawn there
		boolean drawLeft = !(leftFree && keepShown);
		int alpha = drawLeft ? styleAlpha("left") : 0;
		if (leftFree && !editMode && !freeHeld) alpha = alpha / 3; // a faint stick where it rests
		fill.setColor(0xFF2B2F36);
		fill.setAlpha(alpha);
		canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, fill);
		stroke.setColor(Color.WHITE);
		stroke.setAlpha(outlineAlpha(alpha));
		canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius, stroke);
		if (analog) {
			float kx = Float.isNaN(knob.x) ? dpadCenter.x : knob.x;
			float ky = Float.isNaN(knob.y) ? dpadCenter.y : knob.y;
			fill.setColor(0xFFB0B8C4);
			fill.setAlpha(alpha);
			canvas.drawCircle(kx, ky, dpadRadius * 0.42f, fill);
		} else {
			drawArrow(canvas, 0, -1, dpadState[0], alpha);
			drawArrow(canvas, 0, 1, dpadState[1], alpha);
			drawArrow(canvas, -1, 0, dpadState[2], alpha);
			drawArrow(canvas, 1, 0, dpadState[3], alpha);
		}
		if (hasMini && miniStick) {
			int ma = styleAlpha("mini");
			fill.setColor(0xFF2B2F36);
			fill.setAlpha(ma);
			canvas.drawCircle(miniCenter.x, miniCenter.y, miniRadius, fill);
			stroke.setColor(Color.WHITE);
			stroke.setAlpha(outlineAlpha(ma));
			canvas.drawCircle(miniCenter.x, miniCenter.y, miniRadius, stroke);
			fill.setColor(0xFFB0B8C4);
			fill.setAlpha(ma);
			canvas.drawCircle(Float.isNaN(miniKnob.x) ? miniCenter.x : miniKnob.x,
					Float.isNaN(miniKnob.y) ? miniCenter.y : miniKnob.y, miniRadius * 0.45f, fill);
		}
		if (rightStick) {
			int ra = styleAlpha("rs");
			fill.setColor(0xFF2B2F36);
			fill.setAlpha(ra);
			canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius, fill);
			stroke.setColor(Color.WHITE);
			stroke.setAlpha(outlineAlpha(ra));
			canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius, stroke);
			float kx = Float.isNaN(rsKnob.x) ? rsCenter.x : rsKnob.x;
			float ky = Float.isNaN(rsKnob.y) ? rsCenter.y : rsKnob.y;
			fill.setColor(rsColor);
			fill.setAlpha(ra);
			canvas.drawCircle(kx, ky, rsRadius * 0.45f, fill);
		}
		for (Button b : buttons) {
			if (speedHidden(b)) continue;
			int ba = styleAlpha(b.mini ? "mini" : b.id());
			stroke.setColor(Color.WHITE);
			stroke.setAlpha(outlineAlpha(ba));
			boolean lit = b.pressed || speedLit(b);
			fill.setColor(lit ? 0xFFFFFFFF : b.color);
			fill.setAlpha(ba);
			if (b.pill || b.group == GROUP_SHOULDER) {
				float rad = b.bounds.height() / 2f;
				canvas.drawRoundRect(b.bounds, rad, rad, fill);
				canvas.drawRoundRect(b.bounds, rad, rad, stroke);
			} else {
				canvas.drawOval(b.bounds, fill);
				canvas.drawOval(b.bounds, stroke);
			}
			text.setColor(lit ? Color.BLACK : Color.WHITE);
			text.setAlpha(Math.min(255, ba + 60));
			text.setTextSize(b.bounds.height() * (b.pill || b.group == GROUP_SHOULDER ? 0.42f : 0.5f));
			canvas.drawText(textOnly(shownLabel(b)), b.bounds.centerX(),
					b.bounds.centerY() - (text.descent() + text.ascent()) / 2f, text);
		}
		if (editMode) drawEditMarks(canvas, d);
		if (marked != 0) drawMarked(canvas, d);
	}

	/** The selected element(s) in yellow, the snap lines while dragging. */
	private void drawEditMarks(Canvas canvas, float d) {
		float old = stroke.getStrokeWidth();
		// (owner, 2026-12-01: no dashed outline round every element any more — only the chosen
		// one's thin white frame)
		// UI-76: the chosen element one thin white frame of its shape (was a thick amber one)
		stroke.setColor(Color.WHITE);
		stroke.setAlpha(255);
		stroke.setStrokeWidth(2 * d);
		// the free / camera areas show their selection themselves (drawArea): no oval inside them
		boolean areaSelected = "left".equals(selection) && leftFree
				|| rightCam && ("rs".equals(selection) || ("g:" + GROUP_C).equals(selection));
		if (selection != null && !areaSelected) {
			RectF r = new RectF();
			if (selectionBounds(r)) {
				r.inset(-5 * d, -5 * d);
				if (selection.startsWith("g:")) {
					// a group: a frame 10 dp around its buttons, faintly amber inside (the mockup)
					r.inset(-5 * d, -5 * d);
					fill.setColor(Color.WHITE);
					fill.setAlpha(14);
					canvas.drawRoundRect(r, 16 * d, 16 * d, fill);
					canvas.drawRoundRect(r, 16 * d, 16 * d, stroke);
				} else if ("left".equals(selection) || "mini".equals(selection) && miniStick || "rs".equals(selection)) {
					canvas.drawOval(r, stroke);
				} else {
					float rad = Math.min(r.width(), r.height()) / 2f;
					canvas.drawRoundRect(r, rad, rad, stroke);
				}
			}
		}
		stroke.setStrokeWidth(Math.max(1, d));
		stroke.setAlpha(200);
		if (snapX) canvas.drawLine(getWidth() / 2f, 0, getWidth() / 2f, getHeight(), stroke);
		if (snapY) canvas.drawLine(0, getHeight() / 2f, getWidth(), getHeight() / 2f, stroke);
		stroke.setStrokeWidth(old);
		stroke.setColor(Color.WHITE);
	}

	/** (Not drawn any more, owner 2026-12-01.) Every element a white dashed outline. */
	@SuppressWarnings("unused")
	private void drawDashedOutlines(Canvas canvas, float d) {
		stroke.setColor(Color.WHITE);
		stroke.setAlpha(128);
		stroke.setStrokeWidth(2 * d);
		stroke.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * d, 4 * d}, 0));
		float pad = 3 * d;
		if (!leftFree) canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius + pad, stroke);
		if (hasMini && miniStick) canvas.drawCircle(miniCenter.x, miniCenter.y, miniRadius + pad, stroke);
		if (rightStick) canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius + pad, stroke);
		RectF r = new RectF();
		for (Button b : buttons) {
			r.set(b.bounds);
			r.inset(-pad, -pad);
			if (b.pill || b.group == GROUP_SHOULDER) {
				float rad = r.height() / 2f;
				canvas.drawRoundRect(r, rad, rad, stroke);
			} else {
				canvas.drawOval(r, stroke);
			}
		}
		stroke.setPathEffect(null);
	}

	private void drawArea(Canvas canvas, RectF r, int color, boolean selected) {
		float d = getResources().getDisplayMetrics().density;
		fill.setColor(color);
		fill.setAlpha(22);
		canvas.drawRoundRect(r, 14 * d, 14 * d, fill);
		// selected: the editor's amber ring like every other element (the mockup)
		stroke.setColor(selected ? Color.WHITE : color);
		stroke.setAlpha(selected ? 255 : 190);
		float old = stroke.getStrokeWidth();
		stroke.setStrokeWidth(2 * d);
		// a plain line (no dashes, owner 2026-12-01)
		canvas.drawRoundRect(r, 14 * d, 14 * d, stroke);
		stroke.setPathEffect(null);
		stroke.setStrokeWidth(old);
		stroke.setColor(Color.WHITE);
	}

	/** The free left area ("free" left control): the left part, below the shoulder buttons. */
	RectF freeArea() {
		float top = getHeight() * 0.18f;
		return new RectF(unit * 0.2f, top, getWidth() * 0.42f, getHeight() - unit * 0.2f);
	}

	/** The camera area: the right part, below the shoulder buttons. */
	RectF camArea() {
		float top = getHeight() * 0.18f;
		return new RectF(getWidth() * 0.5f, top, getWidth() - unit * 0.2f, getHeight() - unit * 0.2f);
	}

	private void drawArrow(Canvas c, int dx, int dy, boolean pressed, int alpha) {
		float cx = dpadCenter.x + dx * dpadRadius * 0.62f;
		float cy = dpadCenter.y + dy * dpadRadius * 0.62f;
		float s = dpadRadius * 0.22f;
		fill.setColor(pressed ? 0xFFFFFFFF : 0xFFB0B8C4);
		fill.setAlpha(alpha);
		android.graphics.Path p = arrow;
		p.rewind();
		p.moveTo(cx + dx * s, cy + dy * s);
		p.lineTo(cx - dx * s + dy * s, cy - dy * s + dx * s);
		p.lineTo(cx - dx * s - dy * s, cy - dy * s - dx * s);
		p.close();
		c.drawPath(p, fill);
	}

	// ---------------------------------------------------------------- gamepad setup (Controls)

	/** marked: the right stick (gamepad setup) */
	public static final int MARK_RIGHT_STICK = -2;
	/** marked: the left stick (gamepad setup) */
	public static final int MARK_LEFT_STICK = -3;
	private int marked;
	private boolean keepShown;

	/** The buttons never hide themselves (the gamepad setup window). */
	public void keepShown() {
		keepShown = true;
		removeCallbacks(idleHide);
		idleHidden = false;
	}

	/** An amber ring around the button(s) of this key (0 = none, MARK_RIGHT_STICK = the right stick). */
	/** (2026-12-21, the setup page) a small caption under buttons: the gamepad button that plays each (by key code) */
	@androidx.annotation.Nullable private java.util.Map<Integer, String> captions;
	private final Paint capPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

	public void setCaptions(@androidx.annotation.Nullable java.util.Map<Integer, String> byKey) {
		captions = byKey;
		invalidate();
	}

	private void drawCaptions(Canvas c, float d) {
		if (captions == null || captions.isEmpty()) return;
		capPaint.setTextSize(10 * d * getResources().getConfiguration().fontScale);
		capPaint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
		capPaint.setTextAlign(Paint.Align.CENTER);
		Paint.FontMetrics fm = capPaint.getFontMetrics();
		for (Button b : buttons) {
			String s = captions.get(b.keyCode);
			if (s == null || b.bounds.isEmpty()) continue;
			float w = capPaint.measureText(s) + 12 * d, h = fm.descent - fm.ascent + 4 * d;
			float cx = b.bounds.centerX(), top = b.bounds.bottom + 3 * d;
			capPaint.setColor(0xFF34D399);
			c.drawRoundRect(cx - w / 2, top, cx + w / 2, top + h, h / 2, h / 2, capPaint);
			capPaint.setColor(0xFF05301F);
			c.drawText(s, cx, top + 2 * d - fm.ascent, capPaint);
		}
	}

	public void setMarked(int key) {
		marked = key;
		invalidate();
	}

	/**
	 * The gamepad's held buttons drawn pressed, as the game would see them (the setup window shows
	 * every press at once). Only drawn: no key goes to the listener.
	 */
	public void showLive(java.util.Set<Integer> keys) {
		for (Button b : buttons) b.pressed = keys.contains(b.keyCode) || (b.key2 != 0 && keys.contains(b.key2));
		if (!analog) {
			dpadState[0] = keys.contains(KeyEvent.KEYCODE_DPAD_UP);
			dpadState[1] = keys.contains(KeyEvent.KEYCODE_DPAD_DOWN);
			dpadState[2] = keys.contains(KeyEvent.KEYCODE_DPAD_LEFT);
			dpadState[3] = keys.contains(KeyEvent.KEYCODE_DPAD_RIGHT);
		}
		invalidate();
	}

	/** A gamepad stick's position drawn on the on-screen stick (left: the movement stick). */
	public void showLiveStick(boolean right, float x, float y) {
		boolean rest = Math.abs(x) < 0.05f && Math.abs(y) < 0.05f;
		if (!right && analog) {
			knob.set(rest ? Float.NaN : dpadCenter.x + x * dpadRadius * 0.6f, rest ? Float.NaN : dpadCenter.y + y * dpadRadius * 0.6f);
		} else if (right && rightStick) {
			rsKnob.set(rest ? Float.NaN : rsCenter.x + x * rsRadius * 0.6f, rest ? Float.NaN : rsCenter.y + y * rsRadius * 0.6f);
		}
		invalidate();
	}

	/** Whether the system has an on-screen right stick (its camera sensitivity in the setup window). */
	public boolean hasRightStick() {
		return rightStick || rightCam;
	}

	private void drawMarked(Canvas canvas, float d) {
		stroke.setColor(0xFFF5B301);
		stroke.setAlpha(255);
		float old = stroke.getStrokeWidth();
		stroke.setStrokeWidth(3 * d);
		float pad = 5 * d;
		if (marked == MARK_RIGHT_STICK) {
			if (rightStick) canvas.drawCircle(rsCenter.x, rsCenter.y, rsRadius + pad, stroke);
		} else if (marked == MARK_LEFT_STICK) {
			if (analog && !(leftFree && keepShown)) canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius + pad, stroke);
		} else {
			boolean any = false;
			for (Button b : buttons) {
				if (b.keyCode != marked) continue;
				any = true;
				RectF r = new RectF(b.bounds);
				r.inset(-pad, -pad);
				float rad = Math.min(r.width(), r.height()) / 2f;
				canvas.drawRoundRect(r, rad, rad, stroke);
			}
			// a direction of the big d-pad: the whole d-pad
			if (!any && !analog && (marked == KeyEvent.KEYCODE_DPAD_UP || marked == KeyEvent.KEYCODE_DPAD_DOWN
					|| marked == KeyEvent.KEYCODE_DPAD_LEFT || marked == KeyEvent.KEYCODE_DPAD_RIGHT)) {
				canvas.drawCircle(dpadCenter.x, dpadCenter.y, dpadRadius + pad, stroke);
			}
		}
		stroke.setStrokeWidth(old);
		stroke.setColor(Color.WHITE);
	}

	// ---------------------------------------------------------------- hiding when not touched

	/** The buttons go after 10 s without a touch, with or without a gamepad (the owner); a touch brings them back. */
	static final long IDLE_HIDE_MS = 10000;
	private boolean idleHidden;
	private final Runnable idleHide = () -> {
		if (editMode) return;
		if (pointerTargets.size() > 0) {
			scheduleIdleHide(); // a finger still holds something
			return;
		}
		idleHidden = true;
		syncMenu();
		invalidate();
		if (listener != null) listener.onIdleHidden(true);
		if (BuildConfig.DEBUG) Log.d("MBPAD", "pad hidden: not touched");
	};

	private void scheduleIdleHide() {
		removeCallbacks(idleHide);
		if (editMode || settings == null || keepShown) return;
		postDelayed(idleHide, IDLE_HIDE_MS);
	}

	/** The buttons are drawn again (a touch, the editor) and the wait starts again. */
	public void wake() {
		if (idleHidden) {
			idleHidden = false;
			syncMenu();
			invalidate();
			if (listener != null) listener.onIdleHidden(false);
		}
		scheduleIdleHide();
	}

	/**
	 * Every touch on the screen comes here first (also one beside the buttons, which goes on to the
	 * game): it shows hidden buttons. A hidden button still works under the finger.
	 */
	@Override
	public boolean dispatchTouchEvent(MotionEvent e) {
		int a = e.getActionMasked();
		boolean handled = super.dispatchTouchEvent(e);
		if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN || a == MotionEvent.ACTION_UP
				|| a == MotionEvent.ACTION_CANCEL) {
			wake();
		}
		return handled;
	}

	@Override
	public boolean onTouchEvent(MotionEvent e) {
		if (editMode) {
			return onEditTouch(e);
		}
		int action = e.getActionMasked();
		int index = e.getActionIndex();
		switch (action) {
			case MotionEvent.ACTION_DOWN:
			case MotionEvent.ACTION_POINTER_DOWN: {
				int id = e.getPointerId(index);
				Object target = hit(e.getX(index), e.getY(index));
				if (target == null && leftFree && !keepShown && !freeHeld && freeArea().contains(e.getX(index), e.getY(index))) {
					// the stick appears under the finger
					freeHeld = true;
					dpadCenter.set(e.getX(index), e.getY(index));
					target = dpadCenter;
				} else if (target == null && rightCam && camArea().contains(e.getX(index), e.getY(index))) {
					camLastX = e.getX(index);
					camLastY = e.getY(index);
					target = CAM;
				}
				if (target == null) {
					// not on a button now: the finger may slide onto one (3.2)
					if (action == MotionEvent.ACTION_DOWN) return false;
					pointerTargets.put(id, NONE);
					return true;
				}
				pointerTargets.put(id, target);
				press(target, e.getX(index), e.getY(index));
				Haptics.button(this); // FEATURE-44: switch and strength
				// the gamepad setup chooses a stick by a tap (it waited for a move: a tap chose nothing)
				if (listener != null && (target == rsCenter || target == CAM)) listener.onStickTouched(true);
				else if (listener != null && target == dpadCenter && analog) listener.onStickTouched(false);
				return true;
			}
			case MotionEvent.ACTION_MOVE:
				for (int i = 0; i < e.getPointerCount(); i++) {
					int id = e.getPointerId(i);
					Object t = pointerTargets.get(id);
					if (t == null) continue;
					float x = e.getX(i), y = e.getY(i);
					if (t == dpadCenter) {
						updateDpad(x, y);
					} else if (t == rsCenter) {
						updateRight(x, y);
					} else if (t == MINI) {
						updateMini(x, y);
					} else if (t == CAM) {
						updateCam(x, y);
					} else {
						// buttons: slide onto another one (also across two at once), slide off = let go
						Object now = hitButtons(x, y);
						if (now == null) {
							// a little way off the button still holds it (a finger rolls while pressing)
							if (t instanceof Button && near((Button) t, x, y)) continue;
							if (t instanceof Pair && (near(((Pair) t).a, x, y) || near(((Pair) t).b, x, y))) continue;
							now = NONE;
						}
						if (!sameTarget(t, now)) {
							pointerTargets.put(id, now); // first: release() asks what every finger holds now
							release(t, now);
							press(now, x, y);
						}
					}
				}
				return true;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_POINTER_UP:
			case MotionEvent.ACTION_CANCEL: {
				if (action == MotionEvent.ACTION_CANCEL) {
					releaseAll();
					return true;
				}
				int id = e.getPointerId(index);
				Object t = pointerTargets.get(id);
				pointerTargets.remove(id);
				// (CTRL-004) another finger is still on the same button / stick (thumbs changing over): it stays held
				if (t != null && pointerTargets.indexOfValue(t) >= 0) return true;
				if (t == dpadCenter) {
					updateDpad(Float.NaN, Float.NaN);
					endFree();
				} else if (t == rsCenter) {
					updateRight(Float.NaN, Float.NaN);
				} else if (t == MINI) {
					updateMini(Float.NaN, Float.NaN);
				} else if (t == CAM) {
					removeCallbacks(camStop);
					camStop.run();
				} else if (t != null) {
					release(t, null);
				}
				return true;
			}
		}
		return false;
	}

	private static boolean sameTarget(Object a, Object b) {
		if (a == b) return true;
		if (a instanceof Pair && b instanceof Pair) {
			Pair p = (Pair) a, q = (Pair) b;
			return p.has(q.a) && p.has(q.b);
		}
		return false;
	}

	/**
	 * Lets go of the buttons of {@code t} that {@code keep} does not hold (and no other finger). The finger that
	 * leaves {@code t} is already written in pointerTargets with what it holds now (or taken out of it).
	 */
	private void release(Object t, Object keep) {
		for (Button b : buttonsOf(t)) {
			boolean kept = false;
			for (Button k : buttonsOf(keep)) if (k == b) kept = true;
			if (!kept && !heldByAFinger(b)) setButton(b, false);
		}
	}

	private Button[] buttonsOf(Object t) {
		if (t instanceof Button) return new Button[]{(Button) t};
		if (t instanceof Pair) return new Button[]{((Pair) t).a, ((Pair) t).b};
		return new Button[0];
	}

	private boolean heldByAFinger(Button b) {
		for (int i = 0; i < pointerTargets.size(); i++) {
			Object o = pointerTargets.valueAt(i);
			for (Button x : buttonsOf(o)) if (x == b) return true;
		}
		return false;
	}

	/** Within the button's circle plus half its radius (a finger rolling while it presses). */
	private boolean near(Button b, float x, float y) {
		float r = Math.max(b.bounds.width(), b.bounds.height()) * 0.75f;
		float dx = x - b.bounds.centerX(), dy = y - b.bounds.centerY();
		return dx * dx + dy * dy <= r * r;
	}

	/** Releases everything when the window loses the focus (dialog, menu, another app, pause). */
	@Override
	public void onWindowFocusChanged(boolean hasWindowFocus) {
		super.onWindowFocusChanged(hasWindowFocus);
		if (!hasWindowFocus) releaseAll();
		else checkOutsideChanges();
	}

	/** File the Controls screen writes for "Edit" on a scheme: "&lt;settings file&gt;\n&lt;scheme&gt;". */
	public static final String EDIT_REQUEST = "pad_edit_request";

	/**
	 * Back from the Controls screen (another process): a changed scheme choice or layout is read
	 * again; "Edit" on a scheme opens the button editor on it here.
	 */
	private void checkOutsideChanges() {
		if (settings == null || settings.file == null || platform == null || settings.file.getParentFile() == null) return;
		java.io.File all = RetroSettings.platformLayoutFile(settings.file.getParentFile(), platform);
		long now = Math.max(settings.file.lastModified(), all.lastModified());
		boolean changed = false;
		if (now > settings.stamp) {
			settings.takeLayoutFrom(RetroSettings.load(settings.file, platform));
			changed = true;
		}
		java.io.File req = new java.io.File(getContext().getFilesDir(), EDIT_REQUEST);
		int scheme = -1;
		if (req.isFile()) {
			try {
				String[] parts = Json.readText(req).trim().split("\n");
				if (parts.length >= 2 && parts[0].equals(settings.file.getAbsolutePath())) {
					scheme = Integer.parseInt(parts[1].trim());
					// a scheme of the portrait or the landscape set (UI-51): edited in that orientation
					if (parts.length >= 3) editInOrientation("portrait".equals(parts[2].trim()));
					// (MANUAL-13) opened from Управление: the editor goes back there after Save / Cancel
					backToControls = parts.length >= 3 ? ("portrait".equals(parts[2].trim()) ? 1 : 0) : (screenPortrait() ? 1 : 0);
				}
			} catch (Exception ignored) {
			}
			if (scheme >= 0) req.delete();
		}
		if (scheme >= 0) {
			settings.switchScheme(scheme);
			settings.padVisible = true;
			settings.save(settings.file);
			changed = true;
		}
		if (changed) {
			setVisibility(settings.padVisible ? VISIBLE : GONE);
			rebuild();
			if (listener != null) listener.onLayoutEdited();
		}
		if (scheme >= 0 && !editMode) setEditMode(true);
	}

	@Override
	protected void onWindowVisibilityChanged(int visibility) {
		super.onWindowVisibilityChanged(visibility);
		if (visibility != VISIBLE) releaseAll();
	}

	@Override
	protected void onVisibilityChanged(View changedView, int visibility) {
		super.onVisibilityChanged(changedView, visibility);
		if (visibility != VISIBLE) releaseAll();
	}

	private Object hit(float x, float y) {
		float ddx = x - dpadCenter.x, ddy = y - dpadCenter.y;
		if (!leftFree && ddx * ddx + ddy * ddy <= dpadRadius * dpadRadius * 1.3f) {
			return dpadCenter;
		}
		if (hasMini && miniStick) {
			float mx = x - miniCenter.x, my = y - miniCenter.y;
			if (mx * mx + my * my <= miniRadius * miniRadius * 1.3f) return MINI;
		}
		if (rightStick) {
			float rx = x - rsCenter.x, ry = y - rsCenter.y;
			if (rx * rx + ry * ry <= rsRadius * rsRadius * 1.2f) return rsCenter;
		}
		return hitButtons(x, y);
	}

	/**
	 * The button under the finger; between two face buttons of the same group, about as near to
	 * both (the farther at most 35 % farther), a {@link Pair}: both are pressed (run + jump).
	 */
	private Object hitButtons(float x, float y) {
		Button best = null, second = null;
		float bestDist = Float.MAX_VALUE, secondDist = Float.MAX_VALUE;
		for (Button b : buttons) {
			RectF r = hitRect;
			r.set(b.bounds);
			r.inset(-unit * 0.2f, -unit * 0.2f);
			if (r.contains(x, y)) {
				float d = (x - b.bounds.centerX()) * (x - b.bounds.centerX())
						+ (y - b.bounds.centerY()) * (y - b.bounds.centerY());
				if (d < bestDist) {
					second = best;
					secondDist = bestDist;
					bestDist = d;
					best = b;
				} else if (d < secondDist) {
					second = b;
					secondDist = d;
				}
			}
		}
		if (best != null && second != null && best.group == second.group && best.group == GROUP_FACE
				&& Math.sqrt(secondDist) <= Math.sqrt(bestDist) * 1.35f) {
			return new Pair(best, second);
		}
		if (second == null) {
			// in the gap between two face buttons set further apart (GBA's B and A): both
			Pair gap = gapPair(x, y);
			if (gap != null) return gap;
		}
		return best;
	}

	/** Two face buttons whose middle third of the line between them the finger is on. */
	private Pair gapPair(float x, float y) {
		Pair found = null;
		float foundOff = Float.MAX_VALUE;
		for (int i = 0; i < buttons.size(); i++) {
			Button a = buttons.get(i);
			if (a.group != GROUP_FACE || a.key2 != 0 || a.bounds.isEmpty()) continue;
			for (int j = i + 1; j < buttons.size(); j++) {
				Button b = buttons.get(j);
				if (b.group != GROUP_FACE || b.key2 != 0 || b.bounds.isEmpty()) continue;
				float ax = a.bounds.centerX(), ay = a.bounds.centerY();
				float vx = b.bounds.centerX() - ax, vy = b.bounds.centerY() - ay;
				float len2 = vx * vx + vy * vy;
				float ra = a.bounds.width() / 2, rb = b.bounds.width() / 2;
				// only neighbours: the gap between their edges at most one button radius
				if (len2 <= 0 || Math.sqrt(len2) > ra + rb + Math.min(ra, rb) * 1.2f) continue;
				float t = ((x - ax) * vx + (y - ay) * vy) / len2;
				if (t < 0.3f || t > 0.7f) continue;
				float px = ax + t * vx - x, py = ay + t * vy - y;
				float off = (float) Math.sqrt(px * px + py * py);
				if (off <= Math.min(ra, rb) * 0.6f && off < foundOff) {
					found = new Pair(a, b);
					foundOff = off;
				}
			}
		}
		return found;
	}

	private void press(Object target, float x, float y) {
		if (target == dpadCenter) {
			updateDpad(x, y);
		} else if (target == rsCenter) {
			updateRight(x, y);
		} else if (target == MINI) {
			updateMini(x, y);
		} else if (target == CAM) {
			// the camera moves with the finger's movement, not where it lands
		} else {
			for (Button b : buttonsOf(target)) setButton(b, true);
		}
	}

	private void setButton(Button b, boolean pressed) {
		if (b.pressed == pressed) return;
		b.pressed = pressed;
		if (BuildConfig.DEBUG) Log.d("MBPAD", (pressed ? "down " : "up ") + b.keyCode + " " + b.label);
		if (b.stick != 0) {
			if (listener != null) listener.onStick(b.stick == 2, pressed ? b.sx : 0, pressed ? b.sy : 0);
		} else if (b.keyCode < 0) {
			int bit = 1 << (-b.keyCode - 1);
			cState = pressed ? cState | bit : cState & ~bit;
			float x = ((cState & 8) != 0 ? 1 : 0) - ((cState & 4) != 0 ? 1 : 0);
			float y = ((cState & 2) != 0 ? 1 : 0) - ((cState & 1) != 0 ? 1 : 0);
			if (listener != null) {
				float[] v = invertCam(new float[]{x, y});
				listener.onStick(true, v[0], v[1]);
			}
		} else if ((b.keyCode == KEY_FAST_FORWARD || b.keyCode == KEY_SLOW_MOTION) && !speedAsKeys) {
			speedButton(b.keyCode == KEY_FAST_FORWARD ? SPEED_FAST : SPEED_SLOW, pressed, false);
		} else if (PadPlus.isMacro(b.keyCode)) {
			if (!editMode) plus.macroKey(plusCfg, b.keyCode, pressed, screenSink);
		} else if (PadPlus.isHotkey(b.keyCode)) {
			if (!editMode) doAction(b.keyCode, pressed);
		} else if (listener != null) {
			// turbo (FEATURE-09) has the key: it presses and lets go by itself; else the key as always
			if (editMode || !plus.turboKey(plusCfg, b.keyCode, b.keyCode, pressed, screenSink)) listener.onKey(b.keyCode, pressed);
			if (b.key2 != 0 && (editMode || !plus.turboKey(plusCfg, b.key2 + 500_000, b.key2, pressed, screenSink))) listener.onKey(b.key2, pressed);
		}
		invalidate();
	}

	private static final int[] DPAD_KEYS = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
			KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT};

	/** 8-way d-pad: directions from the angle, with a small dead zone in the middle. */
	private void updateDpad(float x, float y) {
		if (analog) {
			float ax = 0, ay = 0;
			if (!Float.isNaN(x)) {
				ax = (x - dpadCenter.x) / (dpadRadius * 0.8f);
				ay = (y - dpadCenter.y) / (dpadRadius * 0.8f);
				float len = (float) Math.hypot(ax, ay);
				if (len > 1) {
					ax /= len;
					ay /= len;
				}
				knob.set(dpadCenter.x + ax * dpadRadius * 0.6f, dpadCenter.y + ay * dpadRadius * 0.6f);
			} else {
				knob.set(Float.NaN, Float.NaN);
			}
			// a finger resting on the stick (or another finger moving) repeats the same position:
			// only a change goes to the core and redraws the overlay
			if (ax == stickX && ay == stickY && !(Float.isNaN(x) && stickHeld)) return;
			stickHeld = !Float.isNaN(x);
			stickX = ax;
			stickY = ay;
			if (analogOut) {
				if (listener != null) listener.onStick(false, ax, ay);
			} else {
				digital(ax, ay, leftKeys); // a stick on a d-pad system presses the d-pad
			}
			invalidate();
			return;
		}
		boolean[] next = nextDpad;
		java.util.Arrays.fill(next, false);
		if (!Float.isNaN(x)) {
			float dx = x - dpadCenter.x, dy = y - dpadCenter.y;
			float dist = (float) Math.hypot(dx, dy);
			boolean held = dpadState[0] || dpadState[1] || dpadState[2] || dpadState[3];
			// a held direction stays while the finger drifts towards the middle (smaller dead zone)
			// and a little past a sector's edge (no flicker between two directions); 3.3
			if (dist > dpadRadius * (held ? 0.1f : 0.2f)) {
				double angle = Math.toDegrees(Math.atan2(-dy, dx)); // 0 = right, 90 = up
				if (angle < 0) angle += 360;
				final double h = 8;
				double rx = dpadState[3] ? h : 0, ux = dpadState[0] ? h : 0, lx = dpadState[2] ? h : 0, dx2 = dpadState[1] ? h : 0;
				next[3] = angle < 67.5 + rx || angle > 292.5 - rx;        // right
				next[0] = angle > 22.5 - ux && angle < 157.5 + ux;        // up
				next[2] = angle > 112.5 - lx && angle < 247.5 + lx;       // left
				next[1] = angle > 202.5 - dx2 && angle < 337.5 + dx2;     // down
			} else if (held) {
				System.arraycopy(dpadState, 0, next, 0, 4);
			}
		}
		boolean changed = false;
		for (int i = 0; i < 4; i++) {
			if (next[i] != dpadState[i]) {
				changed = true;
				dpadState[i] = next[i];
				if (listener != null) listener.onKey(DPAD_KEYS[i], next[i]);
				if (next[i] && Haptics.master(getContext()) && Haptics.buttons(getContext())) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
			}
		}
		// redraw only when a direction changed: every finger move used to cost a frame of UI work
		if (changed) invalidate();
	}

	/** 8-way d-pad keys from a stick position (a stick on a system that has a d-pad). */
	private void digital(float ax, float ay, boolean[] state) {
		boolean[] next = new boolean[4];
		if (Math.hypot(ax, ay) > 0.35f) {
			double angle = Math.toDegrees(Math.atan2(-ay, ax));
			if (angle < 0) angle += 360;
			next[3] = angle < 67.5 || angle > 292.5;
			next[0] = angle > 22.5 && angle < 157.5;
			next[2] = angle > 112.5 && angle < 247.5;
			next[1] = angle > 202.5 && angle < 337.5;
		}
		for (int i = 0; i < 4; i++) {
			if (next[i] == state[i]) continue;
			state[i] = next[i];
			if (listener != null) listener.onKey(DPAD_KEYS[i], next[i]);
			if (next[i] && Haptics.master(getContext()) && Haptics.buttons(getContext())) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
		}
	}

	/** The small stick in place of the small d-pad: it presses the d-pad's keys. */
	private void updateMini(float x, float y) {
		float ax = 0, ay = 0;
		if (!Float.isNaN(x)) {
			ax = (x - miniCenter.x) / (miniRadius * 0.8f);
			ay = (y - miniCenter.y) / (miniRadius * 0.8f);
			float len = (float) Math.hypot(ax, ay);
			if (len > 1) {
				ax /= len;
				ay /= len;
			}
			miniKnob.set(miniCenter.x + ax * miniRadius * 0.55f, miniCenter.y + ay * miniRadius * 0.55f);
		} else {
			miniKnob.set(Float.NaN, Float.NaN);
		}
		digital(ax, ay, miniState);
		invalidate();
	}

	/**
	 * Camera area: the finger's movement since the last event moves the right stick (further for
	 * a quicker slide); a finger that stops lets the stick go back to the middle.
	 */
	private void updateCam(float x, float y) {
		float k = unit * 0.45f;
		// the camera sensitivity (button editor) makes the same slide turn more or less
		float cs = settings != null ? settings.camSens : 1f;
		float sx = Math.max(-1f, Math.min(1f, (x - camLastX) * cs / k));
		float sy = Math.max(-1f, Math.min(1f, (y - camLastY) * cs / k));
		camLastX = x;
		camLastY = y;
		if (listener != null) {
			float[] v = invertCam(new float[]{sx, sy});
			listener.onStick(true, v[0], v[1]);
		}
		removeCallbacks(camStop);
		postDelayed(camStop, 70);
	}

	/** The free stick goes back to where it rests. */
	private void endFree() {
		if (!leftFree) return;
		freeHeld = false;
		dpadCenter.set(homeDpad);
		invalidate();
	}

	/** Second stick (right analog): like the left one, sent as the right stick. */
	private void updateRight(float x, float y) {
		float ax = 0, ay = 0;
		if (!Float.isNaN(x)) {
			ax = (x - rsCenter.x) / (rsRadius * 0.8f);
			ay = (y - rsCenter.y) / (rsRadius * 0.8f);
			float len = (float) Math.hypot(ax, ay);
			if (len > 1) {
				ax /= len;
				ay /= len;
			}
			rsKnob.set(rsCenter.x + ax * rsRadius * 0.6f, rsCenter.y + ay * rsRadius * 0.6f);
		} else {
			rsKnob.set(Float.NaN, Float.NaN);
		}
		if (ax == rsX && ay == rsY && !(Float.isNaN(x) && rsHeld)) return;
		rsHeld = !Float.isNaN(x);
		rsX = ax;
		rsY = ay;
		if (listener != null) {
			// the camera sensitivity: a full turn with a shorter pull (more) or a finer one (less)
			float[] v = invertCam(scaleStick(ax, ay, settings != null ? settings.camSens : 1f));
			listener.onStick(true, v[0], v[1]);
		}
		invalidate();
	}

	/** A stick position times a sensitivity, kept inside the unit circle. */
	public static float[] scaleStick(float x, float y, float sens) {
		x *= sens;
		y *= sens;
		float len = (float) Math.hypot(x, y);
		if (len > 1) {
			x /= len;
			y /= len;
		}
		return new float[]{x, y};
	}

	public void releaseAll() {
		boolean cam = false;
		for (int i = 0; i < pointerTargets.size(); i++) if (pointerTargets.valueAt(i) == CAM) cam = true;
		pointerTargets.clear();
		if (rightStick) updateRight(Float.NaN, Float.NaN);
		updateDpad(Float.NaN, Float.NaN);
		if (hasMini && miniStick) updateMini(Float.NaN, Float.NaN);
		if (cam) {
			removeCallbacks(camStop);
			camStop.run();
		}
		endFree();
		for (Button b : buttons) setButton(b, false);
		plus.stopAll(); // turbo / macros: every key they hold is let go (FEATURE-09/10)
		resetSpeed(); // (a toggled speed too: dialog, menu, another app, pause — UI-45)
	}

	// ---------------------------------------------------------------- button editor (PadEditor)

	/**
	 * MANUAL QA 02 §8 (owner, 2026-12-06: the analog stick and the d-pad are separate elements). An
	 * analog stick drawn by its own view over this pad (PSP: MbStickView) is an element of the editor
	 * like the ⋮ button: key "xs" — chosen, moved, sized and faded on its own, its place in
	 * RetroSettings.detached, its size / opacity in RetroSettings.style. An old layout without "xs":
	 * the stick where it always was (by the d-pad); it is pinned there the first time the d-pad or the
	 * stick moves, so moving one never moves the other.
	 */
	private View extStick;
	private Runnable extStickPlace;

	public void setExternalStick(@androidx.annotation.Nullable View stick, @androidx.annotation.Nullable Runnable place) {
		extStick = stick;
		extStickPlace = place;
	}

	/** The external stick's area in this view's coordinates, or null. */
	@androidx.annotation.Nullable
	private RectF extStickRect() {
		if (extStick == null || extStick.getVisibility() != VISIBLE || extStick.getWidth() == 0) return null;
		int[] a = new int[2], b = new int[2];
		extStick.getLocationOnScreen(a);
		getLocationOnScreen(b);
		return new RectF(a[0] - b[0], a[1] - b[1], a[0] - b[0] + extStick.getWidth(), a[1] - b[1] + extStick.getHeight());
	}

	private void pinExtStick() {
		RectF r = extStickRect();
		if (r != null && !settings.detached.containsKey("xs") && getWidth() > 0 && getHeight() > 0) {
			settings.detached.put("xs", new float[]{r.centerX() / getWidth(), r.centerY() / getHeight(), 1f});
		}
	}

	/** What the editor has chosen: null, "g:&lt;group&gt;", a detached button's id, "left", "mini", "rs" or "xs". */
	private String selection;
	/** The thing being dragged lines up with the screen's middle (a yellow line is drawn). */
	private boolean snapX, snapY;
	private float editStartX, editStartY;
	private boolean editMoved, editDrag;
	private float dragX0, dragY0;
	private final RectF dragBox = new RectF();
	private PadEditor editor;

	static final int KIND_NONE = 0, KIND_LEFT = 1, KIND_MINI = 2, KIND_RIGHT = 3, KIND_GROUP = 4, KIND_DETACHED = 5,
			KIND_SINGLE = 6;

	private boolean onEditTouch(MotionEvent e) {
		float x = e.getX(), y = e.getY();
		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN: {
				String sel = editHit(x, y);
				setSelection(sel);
				editMoved = false;
				editDrag = sel != null && startDrag(sel);
				editStartX = x;
				editStartY = y;
				if (editDrag && !selectionBounds(dragBox)) editDrag = false;
				// a button taken in the editor: the pick sound (owner, 2026-11-29)
				if (sel != null) UiSound.play(getContext(), UiSound.PICK);
				return true;
			}
			case MotionEvent.ACTION_MOVE: {
				if (!editDrag) return true;
				float mx = x - editStartX, my = y - editStartY;
				if (!editMoved && Math.hypot(mx, my) > unit * 0.3f) editMoved = true;
				if (!editMoved) return true;
				// line up with the screen's middle when close to it
				float snap = 10 * getResources().getDisplayMetrics().density;
				float cx = dragBox.centerX() + mx, cy = dragBox.centerY() + my;
				snapX = Math.abs(cx - getWidth() / 2f) < snap;
				snapY = Math.abs(cy - getHeight() / 2f) < snap;
				if (snapX) mx = getWidth() / 2f - dragBox.centerX();
				if (snapY) my = getHeight() / 2f - dragBox.centerY();
				applyDrag(mx, my);
				computeLayoutOnly();
				invalidate();
				return true;
			}
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_CANCEL:
				if (editDrag && editMoved && listener != null) listener.onLayoutEdited();
				// and put down where it was moved: the drop sound
				if (editDrag && editMoved) UiSound.play(getContext(), UiSound.DROP);
				if (editMoved) computeLayout();
				editDrag = false;
				snapX = snapY = false;
				invalidate();
				return true;
		}
		return false;
	}

	/** The element under the finger while editing (see {@link #selection}). */
	private String editHit(float x, float y) {
		View menu = menuView();
		if (menu != null && menu.getVisibility() == VISIBLE) {
			RectF m = menuRect(menu);
			m.inset(-unit * 0.2f, -unit * 0.2f);
			if (m.contains(x, y)) return "menu";
		}
		RectF xs = extStickRect();
		if (xs != null && xs.contains(x, y)) return "xs";
		Object t = hit(x, y);
		if (t instanceof Pair) t = ((Pair) t).a;
		if (t instanceof Button) {
			Button b = (Button) t;
			if (b.mini) return "mini";
			// shoulder buttons and L3 / R3: each one on its own (no group, as in the mockup)
			if (settings.detached.containsKey(b.id()) || solo(b)) return b.id();
			return "g:" + b.group;
		}
		if (t == dpadCenter) return "left";
		if (t == MINI) return "mini";
		if (t == rsCenter) return "rs";
		if (leftFree && freeArea().contains(x, y)) return "left";
		if (rightCam && camArea().contains(x, y)) return platform == Platform.N64 ? "g:" + GROUP_C : "rs";
		return null;
	}

	/**
	 * Placed alone in the editor, not with their layout group: the shoulder buttons and L3 / R3
	 * (they sit with SELECT / START in the layout but are no part of that group in the mockup).
	 */
	private static boolean solo(Button b) {
		// (the speed buttons: chosen on their own, their speed and press mode with them, UI-45)
		return b.group == GROUP_SHOULDER || b.keyCode == KeyEvent.KEYCODE_BUTTON_THUMBL
				|| b.keyCode == KeyEvent.KEYCODE_BUTTON_THUMBR || b.keyCode == KEY_FAST_FORWARD || b.keyCode == KEY_SLOW_MOTION;
	}

	/** Pins an element where it is now, so moving the group it is laid out from does not move it. */
	private void pin(String id, float x, float y) {
		if (!settings.detached.containsKey(id)) {
			settings.detached.put(id, new float[]{x / getWidth(), y / getHeight(), 1f});
		}
	}

	/** Remembers where the chosen thing starts; false if it cannot be moved (an area). */
	private boolean startDrag(String sel) {
		int w = getWidth(), h = getHeight();
		if (sel.startsWith("g:")) {
			int g = Integer.parseInt(sel.substring(2));
			if (g == GROUP_C && rightCam) return false;
			// the owner: moving the face buttons moved the right stick with them. Everything laid
			// out from this group but not part of it stays where it is: the right stick (placed
			// from the face and centre buttons, not on N64 where it is the C buttons) and L3 / R3.
			if (rightStick && platform != Platform.N64 && (g == GROUP_FACE || g == GROUP_CENTER)) {
				pin("rs", rsCenter.x, rsCenter.y);
			}
			for (Button b : buttons) {
				if (b.group == g && solo(b) && b.group != GROUP_SHOULDER) pin(b.id(), b.bounds.centerX(), b.bounds.centerY());
			}
			dragX0 = settings.offsetX[g];
			dragY0 = settings.offsetY[g];
			return true;
		}
		if ("left".equals(sel)) {
			if (leftFree) return false;
			pinExtStick(); // (§8) the stick stays where it is when the d-pad moves
			// the small d-pad stays where it is when the stick moves
			if (hasMini && !settings.detached.containsKey("mini")) {
				settings.detached.put("mini", new float[]{miniCenter.x / w, miniCenter.y / h, 1f});
			}
			dragX0 = settings.offsetX[GROUP_DPAD];
			dragY0 = settings.offsetY[GROUP_DPAD];
			return true;
		}
		if ("menu".equals(sel)) {
			View menu = menuView();
			if (menu == null) return false;
			if (!settings.detached.containsKey("menu")) {
				RectF m = menuRect(menu);
				settings.detached.put("menu", new float[]{m.centerX() / w, m.centerY() / h, 1f});
			}
		} else if ("mini".equals(sel)) {
			if (!settings.detached.containsKey("mini")) settings.detached.put("mini", new float[]{miniCenter.x / w, miniCenter.y / h, 1f});
		} else if ("xs".equals(sel)) {
			pinExtStick();
		} else if ("rs".equals(sel)) {
			if (!rightStick) return false;
			if (!settings.detached.containsKey("rs")) settings.detached.put("rs", new float[]{rsCenter.x / w, rsCenter.y / h, 1f});
		}
		if (!settings.detached.containsKey(sel)) {
			for (Button b : buttons) {
				if (b.id().equals(sel)) settings.detached.put(sel, new float[]{b.bounds.centerX() / w, b.bounds.centerY() / h, 1f});
			}
		}
		float[] d = settings.detached.get(sel);
		if (d == null) return false;
		dragX0 = d[0];
		dragY0 = d[1];
		return true;
	}

	private void applyDrag(float mx, float my) {
		int w = getWidth(), h = getHeight();
		String sel = selection;
		if (sel == null) return;
		if (sel.startsWith("g:") || "left".equals(sel)) {
			int g = "left".equals(sel) ? GROUP_DPAD : Integer.parseInt(sel.substring(2));
			settings.offsetX[g] = dragX0 + mx / w;
			settings.offsetY[g] = dragY0 + my / h;
			return;
		}
		float[] d = settings.detached.get(sel);
		if (d == null) return;
		d[0] = Math.max(0f, Math.min(1f, dragX0 + mx / w));
		d[1] = Math.max(0f, Math.min(1f, dragY0 + my / h));
		if ("menu".equals(sel)) placeMenu();
		if ("xs".equals(sel) && extStickPlace != null) extStickPlace.run();
	}

	/** The screen area of the chosen thing. */
	boolean selectionBounds(RectF out) {
		String sel = selection;
		if (sel == null) return false;
		if ("menu".equals(sel)) {
			View menu = menuView();
			if (menu == null) return false;
			out.set(menuRect(menu));
			return true;
		}
		if ("xs".equals(sel)) {
			RectF r = extStickRect();
			if (r == null) return false;
			out.set(r);
			return true;
		}
		if ("left".equals(sel)) {
			if (leftFree) out.set(freeArea());
			else out.set(dpadCenter.x - dpadRadius, dpadCenter.y - dpadRadius, dpadCenter.x + dpadRadius, dpadCenter.y + dpadRadius);
			return true;
		}
		if ("mini".equals(sel)) {
			if (miniStick) {
				out.set(miniCenter.x - miniRadius, miniCenter.y - miniRadius, miniCenter.x + miniRadius, miniCenter.y + miniRadius);
				return true;
			}
			return union(out, b -> b.mini);
		}
		if ("rs".equals(sel)) {
			if (rightStick) out.set(rsCenter.x - rsRadius, rsCenter.y - rsRadius, rsCenter.x + rsRadius, rsCenter.y + rsRadius);
			else out.set(camArea());
			return true;
		}
		if (sel.startsWith("g:")) {
			int g = Integer.parseInt(sel.substring(2));
			if (g == GROUP_C && rightCam) {
				out.set(camArea());
				return true;
			}
			return union(out, b -> b.group == g && !b.mini && !solo(b) && !settings.detached.containsKey(b.id()));
		}
		return union(out, b -> b.id().equals(sel));
	}

	private interface ButtonTest {
		boolean test(Button b);
	}

	private boolean union(RectF out, ButtonTest t) {
		boolean any = false;
		for (Button b : buttons) {
			if (!t.test(b) || b.bounds.isEmpty()) continue;
			if (!any) out.set(b.bounds);
			else out.union(b.bounds);
			any = true;
		}
		return any;
	}

	private boolean isRightSelection() {
		return "rs".equals(selection) || ("g:" + GROUP_C).equals(selection);
	}

	void setSelection(String sel) {
		selection = sel;
		if (BuildConfig.DEBUG) Log.d("MBTEST", "pad editor selected " + sel);
		invalidate();
		if (editor != null) editor.onSelection();
	}

	String selection() {
		return selection;
	}

	int selectionKind() {
		String sel = selection;
		if (sel == null) return KIND_NONE;
		if ("left".equals(sel)) return KIND_LEFT;
		if ("mini".equals(sel)) return KIND_MINI;
		if ("rs".equals(sel) || ("g:" + GROUP_C).equals(sel) && platform == Platform.N64) return KIND_RIGHT;
		if (sel.startsWith("g:")) return KIND_GROUP;
		if ("menu".equals(sel) || "xs".equals(sel)) return KIND_SINGLE;
		for (Button b : buttons) if (b.id().equals(sel) && solo(b)) return KIND_SINGLE;
		return KIND_DETACHED;
	}

	public Platform platform() {
		return platform;
	}

	/** The left control now: "dpad", "stick" or "free". */
	String leftMode() {
		return leftFree ? "free" : analog ? "stick" : "dpad";
	}

	boolean miniIsStick() {
		return miniStick;
	}

	/** The right side now: "btn" (N64 C buttons), "stick" or "cam". */
	String rightMode() {
		return rightCam ? "cam" : rightStick ? "stick" : "btn";
	}

	/** A name for the chosen thing, in the app's language. */
	String selectionTitle() {
		Context c = getContext();
		String sel = selection;
		if (sel == null) return "";
		switch (selectionKind()) {
			case KIND_LEFT:
				return c.getString(analog || leftFree ? R.string.mb_pe_stick : R.string.mb_pe_dpad);
			case KIND_MINI:
				return c.getString(R.string.mb_pe_dpad);
			case KIND_RIGHT:
				return c.getString(platform == Platform.N64 ? R.string.mb_pe_c_buttons : R.string.mb_pe_right_stick);
			case KIND_GROUP: {
				int g = Integer.parseInt(sel.substring(2));
				return c.getString(g == GROUP_SHOULDER ? R.string.mb_pe_group_shoulder
						: g == GROUP_CENTER ? R.string.mb_pe_group_center : R.string.mb_pe_group_face);
			}
			case KIND_SINGLE:
				if ("menu".equals(sel)) return c.getString(R.string.mb_menu);
				if ("xs".equals(sel)) return c.getString(R.string.mb_pe_stick);
				for (Button b : buttons) if (b.id().equals(sel)) return shownLabel(b); // REPAIR-07: «0.5×» as shown
				return sel;
			default:
				for (Button b : buttons) if (b.id().equals(sel)) return shownLabel(b) + " \u00B7 " + c.getString(R.string.mb_pe_separate);
				return sel;
		}
	}

	/** The style ids the sliders change: the chosen thing, or every button of a chosen group. */
	private List<String> selectionIds() {
		List<String> ids = new ArrayList<>();
		String sel = selection;
		if (sel == null) return ids;
		if (sel.startsWith("g:")) {
			int g = Integer.parseInt(sel.substring(2));
			if (g == GROUP_C && rightStick) ids.add("rs");
			for (Button b : buttons) if (b.group == g && !b.mini && !solo(b) && !settings.detached.containsKey(b.id())) ids.add(b.id());
		} else {
			ids.add(sel);
		}
		return ids;
	}

	/** Opacity 0..1 and size of the chosen thing (the first of a group); no own opacity = the pad's. */
	float[] selectionStyle() {
		List<String> ids = selectionIds();
		float[] v = ids.isEmpty() ? null : settings.style.get(ids.get(0));
		float a = v != null && v.length >= 1 && v[0] >= 0 ? v[0] : settings.padAlpha / 255f;
		float sc = v != null && v.length >= 2 && v[1] > 0 ? v[1] : 1f;
		return new float[]{a, sc};
	}

	/**
	 * The chosen thing's own opacity. Only the opacity: a size set before stays (and moving the
	 * size slider alone leaves the opacity "not set", following the opacity of all buttons).
	 */
	void setSelectionOpacity(float opacity) {
		for (String id : selectionIds()) ownStyle(id)[0] = opacity;
		placeMenu();
		invalidate();
	}

	/** The chosen thing's own size; its opacity stays as it is (its own or the pad's). */
	void setSelectionSize(float size) {
		for (String id : selectionIds()) ownStyle(id)[1] = size;
		computeLayout();
		invalidate();
	}

	/** The opacity of all buttons (nothing chosen); the buttons with their own opacity keep it. */
	void setPadOpacity(float opacity) {
		settings.padAlpha = Math.max(1, Math.min(255, Math.round(opacity * 255)));
		placeMenu();
		invalidate();
	}

	/** Camera sensitivity of the right stick / camera area (button editor), 0.25..3. */
	float camSens() {
		return settings.camSens;
	}

	void setCamSens(float s) {
		settings.camSens = Math.max(0.25f, Math.min(3f, s));
	}

	/** Whether the chosen thing turns the camera (the right stick or the camera area). */
	boolean selectionIsCamera() {
		return selectionKind() == KIND_RIGHT && !"btn".equals(rightMode());
	}

	/** The element's style entry, made when missing: {opacity (-1 = the pad's), size (1 = as laid out)}. */
	private float[] ownStyle(String id) {
		float[] v = settings.style.get(id);
		if (v == null || v.length < 2) {
			float[] n = {-1f, 1f};
			if (v != null && v.length == 1) n[0] = v[0];
			v = n;
			settings.style.put(id, v);
		}
		return v;
	}

	/** Every button of the chosen group gets its own place: each moves and is sized on its own. */
	void detachSelection() {
		String sel = selection;
		if (sel == null || !sel.startsWith("g:")) return;
		int g = Integer.parseInt(sel.substring(2));
		String first = null;
		for (Button b : buttons) {
			if (b.group != g || b.mini) continue;
			settings.detached.put(b.id(), new float[]{b.bounds.centerX() / getWidth(), b.bounds.centerY() / getHeight(), 1f});
			if (first == null) first = b.id();
		}
		computeLayout();
		changed();
		setSelection(first);
	}

	/** The chosen (detached) button's group goes back together, where the group is. */
	void regroupSelection() {
		String sel = selection;
		if (sel == null) return;
		int g = -1;
		for (Button b : buttons) if (b.id().equals(sel)) g = b.group;
		if (g < 0) return;
		for (Button b : buttons) if (b.group == g && !solo(b)) settings.detached.remove(b.id()); // L3 / R3 keep their own place
		computeLayout();
		changed();
		setSelection("g:" + g);
	}

	void setLeftMode(String mode) {
		// on a system with a stick, "stick" is its own choice (no setting)
		settings.leftControl = "stick".equals(mode) && platform.analogStick() ? null
				: "dpad".equals(mode) && !platform.analogStick() ? null : mode;
		rebuild();
		changed();
		setSelection("left");
	}

	void setMiniMode(String mode) {
		settings.miniMode = "stick".equals(mode) ? "stick" : null;
		rebuild();
		changed();
		setSelection("mini");
	}

	void setRightMode(String mode) {
		boolean n64 = platform == Platform.N64;
		settings.rightMode = n64 ? ("btn".equals(mode) ? null : mode) : ("cam".equals(mode) ? "cam" : null);
		rebuild();
		changed();
		setSelection(n64 && !"stick".equals(mode) ? "g:" + GROUP_C : "rs");
	}

	/** Back to the default layout of this scheme. */
	void resetScheme() {
		settings.resetLayout();
		rebuild();
		changed();
		setSelection(null);
	}

	void switchScheme(int to) {
		settings.switchScheme(to);
		rebuild();
		changed();
		setSelection(null);
	}

	RetroSettings settings() {
		return settings;
	}

	private PadEditTarget editTarget;

	/** this pad as the button editor sees it (PadEditor works on any screen's buttons) */
	PadEditTarget editTarget() {
		if (editTarget == null) {
			GamepadView p = this;
			editTarget = new PadEditTarget() {
				@Override public View view() { return p; }
				@Override public Platform platform() { return platform; }
				@Override public int selectionKind() { return p.selectionKind(); }
				@Override public String selectionTitle() { return p.selectionTitle(); }
				@Override public float[] selectionStyle() { return p.selectionStyle(); }
				@Override public void setSelectionSize(float size) { p.setSelectionSize(size); }
				@Override public void setSelectionOpacity(float o) { p.setSelectionOpacity(o); }
				@Override public float padOpacity() { return settings.padAlpha / 255f; }
				@Override public void setPadOpacity(float o) { p.setPadOpacity(o); }
				@Override public void changed() { p.changed(); }
				@Override public void resetScheme() { p.resetScheme(); }
				@Override public void finishEditing() { PadEditor.finishByBack(p); }
				@Override public RetroSettings settings() { return settings; }
				@Override public void switchScheme(int to) { p.switchScheme(to); }
				@Override public String leftMode() { return p.leftMode(); }
				@Override public String rightMode() { return p.rightMode(); }
				@Override public boolean miniIsStick() { return p.miniIsStick(); }
				@Override public void setLeftMode(String m) { p.setLeftMode(m); }
				@Override public void setRightMode(String m) { p.setRightMode(m); }
				@Override public void setMiniMode(String m) { p.setMiniMode(m); }
				@Override public float camSens() { return p.camSens(); }
				@Override public void setCamSens(float v) { p.setCamSens(v); }
				@Override public boolean selectionIsCamera() { return p.selectionIsCamera(); }
				@Override public void detachSelection() { p.detachSelection(); }
				@Override public void regroupSelection() { p.regroupSelection(); }
				@Override public RectF freeArea() { return p.freeArea(); }
				@Override public RectF camArea() { return p.camArea(); }
				@Override public RectF menuBounds() { return p.menuBounds(); }
				@Override public int speedKind() { return p.selectionSpeedKind(); }
				@Override public int[] speedValues(int kind) { return p.speedValues(kind); }
				@Override public int speedValue(int kind) { return p.speedValue(kind); }
				@Override public int speedMode(int kind) { return p.speedMode(kind); }
				@Override public void setSpeedValue(int kind, int v) { p.setSpeedValue(kind, v); }
				@Override public void setSpeedMode(int kind, int m) { p.setSpeedMode(kind, m); }
			};
		}
		return editTarget;
	}

	/** A change made in the editor: saved by the game screen. */
	void changed() {
		if (listener != null) listener.onLayoutEdited();
	}

	public void refreshLayout() {
		computeLayout();
		invalidate();
	}

	// ---------------------------------------------------------------- the game screen's ⋮ button

	/** the ⋮ button was hidden here (with the buttons): only then is it shown again here */
	private boolean menuHiddenHere;

	/**
	 * The ⋮ button goes and comes back with the buttons (the owner): not touched for 10 s, or the
	 * buttons hidden because a gamepad button was pressed. Invisible, a touch there reaches the
	 * screen and brings both back.
	 */
	private View menuRef;

	private void syncMenu() {
		// remembered: an invisible view is not found by its description any more
		View menu = menuHiddenHere && menuRef != null ? menuRef : menuView();
		menuRef = menu;
		if (menu == null) return;
		boolean hide = !editMode && (idleHidden || getVisibility() != VISIBLE);
		if (hide && menu.getVisibility() == VISIBLE) {
			menu.setVisibility(INVISIBLE);
			menuHiddenHere = true;
		} else if (!hide && menuHiddenHere) {
			menu.setVisibility(VISIBLE);
			menuHiddenHere = false;
		}
	}

	@Override
	public void setVisibility(int visibility) {
		// (owner's TV 2026-12-17 02:11 «псп дан экран бетіндегі кнопкаларды алмапсың») on a television the on-screen
		// buttons are never shown, in every engine's game screen (PSP, N64, DC, PS2, GC/Wii, Arcade, as the retro one)
		if (visibility == VISIBLE && TvMode.noTouch(getContext())) visibility = GONE;
		super.setVisibility(visibility);
		// shown again by the game screen (a touch after a gamepad button hid it): drawn at once,
		// even if the 10 s wait ran out while it was hidden
		if (visibility == VISIBLE && idleHidden && settings != null) wake();
		syncMenu();
	}

	/** The game screen's ⋮ menu button (content description "Menu"), or null. */
	private View menuView() {
		View root = getRootView();
		if (root == null) return null;
		java.util.ArrayList<View> found = new java.util.ArrayList<>();
		root.findViewsWithText(found, getContext().getString(R.string.mb_menu), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
		for (View v : found) if (v != this) return v;
		return null;
	}

	/** The ⋮ button's area in this view's coordinates. */
	private RectF menuRect(View menu) {
		// getLocationOnScreen gives the drawn (scaled, moved) top-left corner
		int[] a = new int[2], b = new int[2];
		menu.getLocationOnScreen(a);
		getLocationOnScreen(b);
		float w = menu.getWidth() * menu.getScaleX(), h = menu.getHeight() * menu.getScaleY();
		float l = a[0] - b[0], t = a[1] - b[1];
		return new RectF(l, t, l + w, t + h);
	}

	/** The ⋮ button where the editor put it, with its own size and opacity. */
	private void placeMenu() {
		View menu = menuView();
		if (menu == null || settings == null || getWidth() == 0) return;
		float sc = styleScale("menu");
		menu.setScaleX(sc);
		menu.setScaleY(sc);
		float[] v = settings.style.get("menu");
		// its own opacity, else the ⋮ button's usual 0.8; while editing at least 0.35 (to be found)
		float ma = v != null && v.length >= 1 && v[0] >= 0 ? Math.max(0.10f, v[0]) : 0.8f;
		menu.setAlpha(Math.max(MIN_ALPHA / 255f, ma)); // the real opacity also while editing
		float[] d = settings.detached.get("menu");
		if (d == null || d.length < 2) {
			menu.setTranslationX(0);
			menu.setTranslationY(0);
			// (night UIX-001) not moved by the player: out from under the camera's cut-out (portrait, camera in the middle)
			float[] clear = MenuCutout.shiftFor(menu);
			menu.setTranslationX(clear[0]);
			menu.setTranslationY(clear[1]);
			return;
		}
		// the position the layout gave it (without translation), then moved to the stored centre
		menu.setTranslationX(0);
		menu.setTranslationY(0);
		int[] a = new int[2], b = new int[2];
		menu.getLocationOnScreen(a);
		getLocationOnScreen(b);
		// the drawn corner of a scaled view: its centre is half the scaled size further
		float cx = a[0] - b[0] + menu.getWidth() * sc / 2f, cy = a[1] - b[1] + menu.getHeight() * sc / 2f;
		menu.setTranslationX(d[0] * getWidth() - cx);
		menu.setTranslationY(d[1] * getHeight() - cy);
	}

	/** The element's own size factor (button editor); 1 = as the layout makes it. */
	private float styleScale(String id) {
		float[] v = settings != null && settings.style != null ? settings.style.get(id) : null;
		return v != null && v.length >= 2 && v[1] > 0 ? v[1] : 1f;
	}

	/** The element's own opacity (0..255): its own one, else the pad's. */
	private int styleAlpha(String id) {
		float[] v = settings != null && settings.style != null ? settings.style.get(id) : null;
		// the real opacity also while editing (it is what the editor's slider sets); the outline
		// of an almost invisible button stays findable there (outlineAlpha)
		int a = v != null && v.length >= 1 && v[0] >= 0 ? Math.round(v[0] * 255) : settings.padAlpha;
		return Math.max(MIN_ALPHA, a); // 10 % at least: a button you cannot see is lost (the owner)
	}

	/** The lowest opacity of a button or the ⋮ button: 10 %. */
	static final int MIN_ALPHA = 26;

	/** The ⋮ button's area in this view's coordinates, or null (the editor's panel goes under it). */
	RectF menuBounds() {
		View menu = menuView();
		return menu == null ? null : menuRect(menu);
	}

	/** The outline of an element of the given opacity: half of it, the same while editing (what the game shows). */
	private int outlineAlpha(int alpha) {
		return alpha / 2;
	}

	/** Set up again with the same system and settings (a mode changed in the button editor). */
	public void rebuild() {
		if (platform == null || settings == null) return;
		boolean edit = editMode;
		setup(platform, settings);
		editMode = edit;
		invalidate();
	}
}
