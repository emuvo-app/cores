/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.graphics.RectF;
import android.view.View;

/**
 * What the button editor (PadEditor) edits: the consoles' on-screen pad (GamepadView), or another
 * game screen's own buttons (the owner, 2026-11-28: one editor everywhere, the Java games' keys
 * too). The defaults are "not there": a screen without schemes, sticks or a camera leaves them.
 */
public abstract class PadEditTarget {
	public static final int KIND_NONE = 0, KIND_LEFT = 1, KIND_MINI = 2, KIND_RIGHT = 3, KIND_GROUP = 4,
			KIND_DETACHED = 5, KIND_SINGLE = 6;

	/** the view the buttons are drawn in (its parent gets the editor's panel) */
	public abstract View view();

	public abstract Platform platform();

	public abstract int selectionKind();

	/** the chosen thing's name */
	public abstract String selectionTitle();

	/** {opacity 0..1, size} of the chosen thing */
	public abstract float[] selectionStyle();

	public abstract void setSelectionSize(float size);

	/** the opacity of all buttons 0..1 */
	public abstract float padOpacity();

	public abstract void setPadOpacity(float opacity);

	/** a change made: saved by the screen */
	public abstract void changed();

	/** back to the default layout */
	public abstract void resetScheme();

	/** Save: editing ends, the screen keeps the layout */
	public abstract void finishEditing();

	/** the layout schemes (◀ name ▶); null: one layout, {@link #title()} in the panel */
	public RetroSettings settings() {
		return null;
	}

	/**
	 * Layouts of a screen without RetroSettings (Java: owner, 2026-11-29 «several layouts, as on
	 * the consoles»): true shows ◀ name ▶ in the panel with {@link #schemeLabel()},
	 * {@link #stepScheme(int)} and a rename by a tap.
	 */
	public boolean ownSchemes() {
		return false;
	}

	public String schemeLabel() {
		return title();
	}

	public void stepScheme(int step) {
	}

	/** the name to edit, or null when the shown layout cannot be renamed */
	public String schemeNameToEdit() {
		return null;
	}

	public void renameScheme(String name) {
	}

	/** the panel's name when there are no schemes */
	public String title() {
		return "";
	}

	/** the chosen thing has an opacity of its own (else only the opacity of all buttons) */
	public boolean ownOpacity() {
		return true;
	}

	public void setSelectionOpacity(float opacity) {
	}

	public void switchScheme(int to) {
	}

	public String leftMode() {
		return "dpad";
	}

	public String rightMode() {
		return "btn";
	}

	public boolean miniIsStick() {
		return false;
	}

	public void setLeftMode(String mode) {
	}

	public void setRightMode(String mode) {
	}

	public void setMiniMode(String mode) {
	}

	public float camSens() {
		return 1f;
	}

	public void setCamSens(float s) {
	}

	public boolean selectionIsCamera() {
		return false;
	}

	/** «Разделить» / «Вернуть в группу» offered for a group / a button taken out of it */
	public boolean canDetach() {
		return true;
	}

	public void detachSelection() {
	}

	public void regroupSelection() {
	}

	public RectF freeArea() {
		return new RectF();
	}

	public RectF camArea() {
		return new RectF();
	}

	/** the ⋮ button's area in the view's coordinates (the panel goes under it), or null */
	public RectF menuBounds() {
		return null;
	}

	/** icons of {@link #extraChoices()} */
	public static final int ICON_SHOW = ChoiceIcon.SHOW, ICON_HIDE = ChoiceIcon.HIDE, ICON_TOGETHER = ChoiceIcon.TOGETHER,
			ICON_DETACH = ChoiceIcon.DETACH;

	/** extra choices for the chosen thing, e.g. «Скрыть»: {Integer icon, String name, Boolean active, Runnable pick} */
	public java.util.List<Object[]> extraChoices() {
		return java.util.Collections.emptyList();
	}

	/** (2026-12-21) the hidden buttons, off the screen while editing: {String name, Runnable showAgain}; none → no row */
	public java.util.List<Object[]> hiddenKeys() {
		return java.util.Collections.emptyList();
	}

	// ---- the speed-up / slow-down button chosen (UI-45): its speed and press mode

	/** GamepadView.SPEED_FAST / SPEED_SLOW when a speed button is chosen, else 0. */
	public int speedKind() {
		return 0;
	}

	public int[] speedValues(int kind) {
		return SpeedSupport.NONE;
	}

	public int speedValue(int kind) {
		return 100;
	}

	public int speedMode(int kind) {
		return 0;
	}

	public void setSpeedValue(int kind, int percent) {
	}

	public void setSpeedMode(int kind, int mode) {
	}
}
