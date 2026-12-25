/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The button editor shown over the on-screen pad while its buttons are moved ("Move buttons"):
 * a panel with the layout scheme (◀ name ▶, the name renamed by a tap), Reset and Save, the
 * chosen element and its opacity and size; under it the chosen element's choices (d-pad / stick /
 * free area, together / detached, stick / camera area). Panel and choices are moved by dragging
 * them. Touches elsewhere go to the pad (GamepadView's edit mode: choose, drag).
 */
public final class PadEditor {
	// UI-76: graphite (UI-59…UI-75): no amber / blue in the editor itself (the game's buttons unchanged)
	private static final int CHIP = 0xFF2A303B, CHIP_LINE = 0x1FFFFFFF,
			CHOSEN = 0xFF3C4351, SAVE = 0xFF4A5262, LINE = 0x24FFFFFF;
	// MASTER-06 (NIGHT 05, DS-5): text and muted text are the graphite tokens mb_g_text / mb_g_text2 (same
	// values as the constants they replace); the focus frame: PlatformUi.focusFrame (mb_g_focus)
	private final int TEXT, TEXT_DIM;

	private final PadEditTarget pad;
	private final Context c;
	private final float d;
	private final FrameLayout root;
	private final LinearLayout panel, pop, popRows, sliders;
	private final TextView name, selText, popTitle, opacityLabel, sizeLabel, sensLabel, opacityVal, sizeVal, sensVal, freeHint, camHint;
	private final SeekBar opacity, size, sens;
	private boolean placed, settingSliders;
	private float popDx, popDy;

	static PadEditor show(GamepadView pad) {
		return show(pad.editTarget());
	}

	/** The editor over any screen's buttons (the Java games' keys too: owner, 2026-11-28). */
	public static PadEditor show(PadEditTarget pad) {
		try {
			return new PadEditor(pad);
		} catch (RuntimeException e) {
			android.util.Log.w("PadEditor", "show", e);
			return null;
		}
	}

	private PadEditor(PadEditTarget pad) {
		this.pad = pad;
		this.c = pad.view().getContext();
		TEXT = c.getColor(R.color.mb_g_text);
		TEXT_DIM = c.getColor(R.color.mb_g_text2);
		this.d = c.getResources().getDisplayMetrics().density;
		ViewGroup parent = (ViewGroup) pad.view().getParent();
		root = new FrameLayout(c);
		root.setTag("mb_pad_editor");

		// ------------------------------------------------ panel
		panel = box();
		panel.setTag("mb_pe_panel");
		LinearLayout row = new LinearLayout(c);
		row.setGravity(Gravity.CENTER_VERTICAL);
		TextView prev = chip("◀︎", v -> scheme(-1));
		row.addView(prev, chipLp(26));
		name = new TextView(c);
		name.setTag("mb_pe_scheme");
		name.setTextColor(TEXT);
		name.setTypeface(Typeface.DEFAULT_BOLD);
		name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
		name.setGravity(Gravity.CENTER);
		name.setSingleLine(true);
		// UI-87.3: a long name ends with «…» (it was cut mid-letter); the whole one is in Rename
		name.setEllipsize(android.text.TextUtils.TruncateAt.END);
		name.setBackground(round(0x33000000, 7, 0));
		name.setOnClickListener(v -> rename());
		LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(26), 1f);
		nlp.leftMargin = nlp.rightMargin = dp(PlatformUi.GAP_XS);
		row.addView(name, nlp);
		TextView next = chip("▶︎", v -> scheme(1));
		row.addView(next, chipLp(26));
		// one layout (no schemes): its name only, no ◀ ▶
		if (pad.settings() == null && !pad.ownSchemes()) {
			prev.setVisibility(View.GONE);
			next.setVisibility(View.GONE);
		}
		TextView reset = chip("↺", v -> pad.resetScheme());
		reset.setContentDescription(c.getString(R.string.mb_reset_layout));
		LinearLayout.LayoutParams rlp = chipLp(30);
		rlp.leftMargin = dp(PlatformUi.GAP_XS);
		row.addView(reset, rlp);
		TextView save = chip(c.getString(R.string.mb_pe_save), v -> finish());
		save.setTag("mb_pe_save");
		save.setBackground(focusable(round(SAVE, 7, 0x33FFFFFF), 7));
		save.setTextColor(TEXT);
		save.setPadding(dp(PlatformUi.GAP_S), 0, dp(PlatformUi.GAP_S), 0);
		LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
		slp.leftMargin = dp(PlatformUi.GAP_XS);
		row.addView(save, slp);
		panel.addView(row);
		View line = new View(c);
		line.setBackgroundColor(LINE);
		LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
		llp.topMargin = llp.bottomMargin = dp(PlatformUi.GAP_S);
		panel.addView(line, llp);
		selText = label(11, TEXT_DIM);
		selText.setTag("mb_pe_selected");
		panel.addView(selText);
		sliders = new LinearLayout(c);
		sliders.setOrientation(LinearLayout.VERTICAL);
		opacityLabel = label(11, TEXT);
		sizeLabel = label(11, TEXT);
		opacity = slider(90); // 10..100 % (the owner: below 10 % a button is lost)
		size = slider(150);   // 50..200 %
		sensLabel = label(11, TEXT);
		sens = slider(275);   // 25..300 %: the camera only (right stick / camera area)
		// as in the mockup: the name on the left, the value on the right, the slider under them
		opacityVal = label(11, TEXT_DIM);
		sizeVal = label(11, TEXT_DIM);
		sensVal = label(11, TEXT_DIM);
		sliders.addView(valueRow(opacityLabel, opacityVal), topLp(4));
		sliders.addView(opacity, topLp(2));
		sliders.addView(valueRow(sizeLabel, sizeVal), topLp(4));
		sliders.addView(size, topLp(2));
		sliders.addView(valueRow(sensLabel, sensVal), topLp(4));
		sliders.addView(sens, topLp(2));
		// the camera (right stick / camera area): up / down and left / right the other way round
		// (the same values as «Инвертировать камеру» in the game's settings)
		invertY = invertRow(R.string.mb_pe_invert_y, true);
		invertX = invertRow(R.string.mb_pe_invert_x, false);
		sliders.addView(invertY, topLp(6));
		sliders.addView(invertX, topLp(2));
		// the speed-up / slow-down button chosen: its speed and press mode (UI-45)
		speedLabel = label(11, TEXT);
		speedChips = new LinearLayout(c);
		modeLabel = label(11, TEXT);
		modeLabel.setText(R.string.mb_speed_mode);
		modeChips = new LinearLayout(c);
		sliders.addView(speedLabel, topLp(6));
		// FEATURE-08: up to six speeds (×1,5 … ×5, «»»): the row scrolls sideways where the panel is narrow
		android.widget.HorizontalScrollView speedScroll = new android.widget.HorizontalScrollView(c);
		speedScroll.setHorizontalScrollBarEnabled(false);
		speedScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
		speedScroll.addView(speedChips);
		sliders.addView(speedScroll, topLp(3));
		sliders.addView(modeLabel, topLp(6));
		sliders.addView(modeChips, topLp(3));
		panel.addView(sliders);
		// (owner 2026-12-21, java-hidden-keys.html variant 1) «Скрытые кнопки»: the hidden ones as small dashed chips
		// with an eye; a tap puts the button back where it was. Off the game's screen, nothing in the way.
		hiddenBox = new LinearLayout(c);
		hiddenBox.setOrientation(LinearLayout.VERTICAL);
		hiddenBox.setTag("mb_pe_hidden");
		View hl = new View(c);
		hl.setBackgroundColor(LINE);
		LinearLayout.LayoutParams hll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
		hll.topMargin = hll.bottomMargin = dp(PlatformUi.GAP_S);
		hiddenBox.addView(hl, hll);
		TextView ht = label(11, TEXT_DIM);
		ht.setText(R.string.mb_pe_hidden_keys);
		hiddenBox.addView(ht);
		android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
		hs.setHorizontalScrollBarEnabled(false);
		hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
		hiddenChips = new LinearLayout(c);
		hs.addView(hiddenChips);
		hiddenBox.addView(hs, topLp(4));
		panel.addView(hiddenBox);
		SeekBar.OnSeekBarChangeListener live = new SeekBar.OnSeekBarChangeListener() {
			@Override
			public void onProgressChanged(SeekBar b, int v, boolean fromUser) {
				if (settingSliders) return;
				float a = (10 + opacity.getProgress()) / 100f, s = (50 + size.getProgress()) / 100f;
				// each slider sets only its own value: a button's own opacity stays its own, the
				// opacity of all buttons (nothing chosen) leaves the buttons that have their own
				if (b == sens) {
					float cs = (25 + sens.getProgress()) / 100f;
					pad.setCamSens(cs);
					sensLabel.setText(R.string.mb_pe_sensitivity);
					sensVal.setText(LocaleText.percent(c, Math.round(cs * 100)));
					return;
				}
				if (b == size) pad.setSelectionSize(s);
				else if (pad.selectionKind() == GamepadView.KIND_NONE) pad.setPadOpacity(a);
				else pad.setSelectionOpacity(a);
				showSliderValues(a, s);
			}

			@Override
			public void onStartTrackingTouch(SeekBar b) {
			}

			@Override
			public void onStopTrackingTouch(SeekBar b) {
				pad.changed();
			}
		};
		opacity.setOnSeekBarChangeListener(live);
		size.setOnSeekBarChangeListener(live);
		sens.setOnSeekBarChangeListener(live);
		draggable(panel, false);
		// (owner 2026-12-23, Arabic / Persian / Hebrew / Urdu: the editor opened with no panel) placed from the LEFT edge by
		// place()'s translations: with the default gravity (top-start) a right-to-left screen put it at the right edge, so the
		// translation pushed it off the screen
		root.addView(panel, new FrameLayout.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));

		// ------------------------------------------------ choices
		pop = box();
		pop.setTag("mb_pe_choices");
		popTitle = label(11, TEXT_DIM);
		pop.addView(popTitle);
		popRows = new LinearLayout(c);
		popRows.setOrientation(LinearLayout.VERTICAL);
		pop.addView(popRows, topLp(6));
		draggable(pop, true);
		root.addView(pop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));

		// ------------------------------------------------ area hints (above everything, not touchable)
		freeHint = hint(R.string.mb_pe_free_hint, 0x66FFFFFF);
		camHint = hint(R.string.mb_pe_cam_hint, 0x66FFFFFF);
		root.addView(freeHint, hintLp(Gravity.TOP | Gravity.LEFT));
		root.addView(camHint, hintLp(Gravity.TOP | Gravity.LEFT));

		// on top of the screen's other views (the ⋮ menu button sits at the top in the middle too)
		parent.addView(root,
				new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> place());
		update();
		// the panel grows in (owner, 2026-11-29: animations everywhere)
		Motion.pop(panel, 0.9f, Motion.NORMAL, 0);
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pad editor open " + pad.platform().id);
	}

	public void dismiss() {
		ViewGroup p = (ViewGroup) root.getParent();
		if (p != null) p.removeView(root);
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pad editor closed");
	}

	/** The pad's chosen element changed. */
	public void onSelection() {
		popDx = popDy = 0;
		String before = shownSelection;
		update();
		// another thing chosen: its choices pop up again, its name fades in
		shownSelection = pad.selectionKind() + "/" + pad.selectionTitle();
		if (!shownSelection.equals(before)) {
			if (pop.getVisibility() == View.VISIBLE) Motion.pop(pop, 0.88f, Motion.NORMAL, 0);
			Motion.swap(selText);
		}
	}

	private String shownSelection;
	private LinearLayout hiddenBox, hiddenChips;

	private void buildHidden() {
		if (hiddenBox == null) return;
		java.util.List<Object[]> l = pad.hiddenKeys();
		hiddenChips.removeAllViews();
		hiddenBox.setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
		for (Object[] h : l) {
			TextView t = new TextView(c);
			t.setText((String) h[0]);
			t.setTextColor(TEXT);
			t.setTypeface(Typeface.DEFAULT_BOLD);
			t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
			t.setGravity(Gravity.CENTER_VERTICAL);
			t.setSingleLine(true);
			t.setPadding(dp(8), 0, dp(10), 0);
			GradientDrawable bg = round(0x14FFFFFF, 999, 0);
			bg.setStroke(Math.max(1, dp(1)), 0x8CFFFFFF, dp(3), dp(2));
			t.setBackground(focusable(bg, 14));
			android.graphics.drawable.Drawable eye = c.getDrawable(R.drawable.mb_gl_eye);
			if (eye != null) {
				eye = eye.mutate();
				eye.setTint(TEXT);
				eye.setBounds(0, 0, dp(14), dp(14));
				t.setCompoundDrawablesRelative(eye, null, null, null);
				t.setCompoundDrawablePadding(dp(5));
			}
			t.setContentDescription(c.getString(R.string.mb_pe_hidden_keys) + ": " + h[0]);
			t.setFocusable(true);
			Runnable show = (Runnable) h[1];
			t.setOnClickListener(v -> {
				show.run();
				pad.changed();
				onSelection();
			});
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
			lp.rightMargin = dp(6);
			hiddenChips.addView(t, lp);
		}
	}

	// ------------------------------------------------------------------ state → views

	private void update() {
		RetroSettings s = pad.settings();
		if (s != null) {
			int i = s.scheme;
			String n = s.schemeName(i);
			name.setText(n != null ? n : c.getString(R.string.mb_pe_scheme, i + 1));
		} else {
			name.setText(pad.ownSchemes() ? pad.schemeLabel() : pad.title());
		}
		int kind = pad.selectionKind();
		selText.setText(kind == GamepadView.KIND_NONE ? c.getString(R.string.mb_pe_hint)
				: c.getString(R.string.mb_pe_selected, pad.selectionTitle()));
		// nothing chosen: the opacity of all buttons (those with their own keep it), no size
		boolean all = kind == GamepadView.KIND_NONE;
		// the camera area is not drawn while playing: only its sensitivity; the right stick has all three
		boolean camArea = kind == GamepadView.KIND_RIGHT && "cam".equals(pad.rightMode());
		boolean camera = pad.selectionIsCamera();
		// a screen whose buttons have no opacity of their own: the opacity of all buttons only
		boolean noOpacity = camArea || !all && !pad.ownOpacity();
		row(opacityLabel).setVisibility(noOpacity ? View.GONE : View.VISIBLE);
		opacity.setVisibility(noOpacity ? View.GONE : View.VISIBLE);
		row(sizeLabel).setVisibility(all || camArea ? View.GONE : View.VISIBLE);
		size.setVisibility(all || camArea ? View.GONE : View.VISIBLE);
		row(sensLabel).setVisibility(camera ? View.VISIBLE : View.GONE);
		sens.setVisibility(camera ? View.VISIBLE : View.GONE);
		RetroSettings rs = pad.settings();
		boolean inv = camera && rs != null;
		invertY.setVisibility(inv ? View.VISIBLE : View.GONE);
		invertX.setVisibility(inv ? View.VISIBLE : View.GONE);
		if (inv) {
			((Toggle) invertY.getChildAt(1)).setChecked(rs.camInvertY);
			((Toggle) invertX.getChildAt(1)).setChecked(rs.camInvertX);
		}
		float[] st = all ? new float[]{pad.padOpacity(), 1f} : pad.selectionStyle();
		settingSliders = true;
		opacity.setProgress(Math.max(0, Math.round(st[0] * 100) - 10));
		size.setProgress(Math.round(st[1] * 100) - 50);
		float cs = pad.camSens();
		sens.setProgress(Math.round(cs * 100) - 25);
		sensLabel.setText(R.string.mb_pe_sensitivity);
					sensVal.setText(LocaleText.percent(c, Math.round(cs * 100)));
		settingSliders = false;
		showSliderValues(st[0], st[1]);
		buildSpeed();
		buildChoices(kind);
		buildHidden();
		freeHint.setVisibility("free".equals(pad.leftMode()) ? View.VISIBLE : View.GONE);
		camHint.setVisibility("cam".equals(pad.rightMode()) ? View.VISIBLE : View.GONE);
		root.post(this::place);
	}

	private TextView speedLabel, modeLabel;
	private LinearLayout speedChips, modeChips;

	/** The chosen speed button's speeds (those its emulator cannot run: greyed) and press modes. */
	private void buildSpeed() {
		int kind = pad.speedKind();
		boolean on = kind != 0;
		speedLabel.setVisibility(on ? View.VISIBLE : View.GONE);
		speedChips.setVisibility(on ? View.VISIBLE : View.GONE);
		modeLabel.setVisibility(on ? View.VISIBLE : View.GONE);
		modeChips.setVisibility(on ? View.VISIBLE : View.GONE);
		speedChips.removeAllViews();
		modeChips.removeAllViews();
		if (!on) return;
		boolean fast = kind == GamepadView.SPEED_FAST;
		speedLabel.setText(fast ? R.string.mb_speed_fast_value : R.string.mb_speed_slow_value);
		int[] can = pad.speedValues(kind);
		int[] all = fast ? (SpeedSupport.has(can, SpeedSupport.MAX) ? SpeedSupport.FAST_ALL_MAX : SpeedSupport.FAST_ALL) : SpeedSupport.SLOW_ALL;
		int now = pad.speedValue(kind);
		for (int i = 0; i < all.length; i++) {
			int v = all[i];
			boolean ok = SpeedSupport.has(can, v);
			TextView t = chip(SpeedSupport.label(v, LocaleText.locale(c)), x -> {
				pad.setSpeedValue(kind, v);
				update();
			});
			t.setTag("mb_pe_speed_" + v);
			chipState(t, v == now, ok);
			LinearLayout.LayoutParams lp = chipLp(52);
			if (i > 0) lp.leftMargin = dp(PlatformUi.GAP_XS);
			speedChips.addView(t, lp);
		}
		int mode = pad.speedMode(kind);
		int[] modes = {GamepadView.MODE_HOLD, GamepadView.MODE_TOGGLE};
		int[] names = {R.string.mb_speed_hold, R.string.mb_speed_toggle};
		for (int i = 0; i < modes.length; i++) {
			int m = modes[i];
			TextView t = chip(c.getString(names[i]), x -> {
				pad.setSpeedMode(kind, m);
				update();
			});
			t.setTag("mb_pe_speed_mode_" + m);
			chipState(t, m == mode, true);
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(28), 1f);
			if (i > 0) lp.leftMargin = dp(PlatformUi.GAP_XS);
			modeChips.addView(t, lp);
		}
	}

	/** A chip chosen (UI-76: light graphite, a thin white line), or one that cannot be chosen (dim). */
	private void chipState(TextView t, boolean chosen, boolean enabled) {
		if (chosen) {
			GradientDrawable bg = round(CHOSEN, 7, 0);
			bg.setStroke(Math.max(1, dp(1)), 0xE6FFFFFF);
			t.setBackground(focusable(bg, 7));
			t.setTextColor(TEXT);
		}
		t.setEnabled(enabled);
		t.setClickable(enabled);
		if (!enabled) t.setAlpha(0.35f);
	}

	private void showSliderValues(float a, float s) {
		boolean all = pad.selectionKind() == GamepadView.KIND_NONE;
		opacityLabel.setText(all ? R.string.mb_pe_opacity_all : R.string.mb_pe_opacity);
		opacityVal.setText(LocaleText.percent(c, Math.max(10, Math.round(a * 100))));
		sizeLabel.setText(R.string.mb_pe_size);
		sizeVal.setText(LocaleText.percent(c, Math.round(s * 100)));
	}

	private static final class Choice {
		final int icon;
		final String name;
		final boolean active;
		final Runnable pick;

		Choice(int icon, String name, boolean active, Runnable pick) {
			this.icon = icon;
			this.name = name;
			this.active = active;
			this.pick = pick;
		}
	}

	private void buildChoices(int kind) {
		List<Choice> list = new ArrayList<>();
		String title = "";
		Platform p = pad.platform();
		switch (kind) {
			case GamepadView.KIND_LEFT: {
				title = c.getString(R.string.mb_pe_control);
				String m = pad.leftMode();
				if (!p.analogStick()) list.add(new Choice(ChoiceIcon.DPAD, c.getString(R.string.mb_pe_dpad), "dpad".equals(m), () -> pad.setLeftMode("dpad")));
				list.add(new Choice(ChoiceIcon.STICK, c.getString(R.string.mb_pe_stick), "stick".equals(m), () -> pad.setLeftMode("stick")));
				list.add(new Choice(ChoiceIcon.FREE, c.getString(R.string.mb_pe_free), "free".equals(m), () -> pad.setLeftMode("free")));
				break;
			}
			case GamepadView.KIND_MINI: {
				title = c.getString(R.string.mb_pe_dpad);
				boolean st = pad.miniIsStick();
				list.add(new Choice(ChoiceIcon.DPAD, c.getString(R.string.mb_pe_dpad), !st, () -> pad.setMiniMode("dpad")));
				list.add(new Choice(ChoiceIcon.STICK, c.getString(R.string.mb_pe_stick), st, () -> pad.setMiniMode("stick")));
				break;
			}
			case GamepadView.KIND_RIGHT: {
				String m = pad.rightMode();
				if (p == Platform.N64) {
					title = c.getString(R.string.mb_pe_c_buttons);
					list.add(new Choice(ChoiceIcon.TOGETHER, c.getString(R.string.mb_pe_together), "btn".equals(m), () -> pad.setRightMode("btn")));
					list.add(new Choice(ChoiceIcon.DETACH, c.getString(R.string.mb_pe_detach), false, () -> {
						if (!"btn".equals(pad.rightMode())) pad.setRightMode("btn");
						pad.detachSelection();
					}));
				} else {
					title = c.getString(R.string.mb_pe_right_stick);
				}
				list.add(new Choice(ChoiceIcon.STICK, c.getString(R.string.mb_pe_stick), "stick".equals(m), () -> pad.setRightMode("stick")));
				list.add(new Choice(ChoiceIcon.CAMERA, c.getString(R.string.mb_pe_camera), "cam".equals(m), () -> pad.setRightMode("cam")));
				break;
			}
			case GamepadView.KIND_GROUP:
				if (!pad.canDetach()) break;
				title = c.getString(R.string.mb_pe_group);
				list.add(new Choice(ChoiceIcon.TOGETHER, c.getString(R.string.mb_pe_together), true, () -> {
				}));
				list.add(new Choice(ChoiceIcon.DETACH, c.getString(R.string.mb_pe_detach), false, pad::detachSelection));
				break;
			case GamepadView.KIND_DETACHED:
				if (!pad.canDetach()) break;
				title = c.getString(R.string.mb_pe_group);
				list.add(new Choice(ChoiceIcon.DETACH, c.getString(R.string.mb_pe_separate_choice), true, () -> {
				}));
				list.add(new Choice(ChoiceIcon.TOGETHER, c.getString(R.string.mb_pe_regroup), false, pad::regroupSelection));
				break;
			default:
				break;
		}
		// the screen's own choices for the chosen thing (Java: «Скрыть» / «Показать»)
		if (kind != GamepadView.KIND_NONE) {
			for (Object[] ex : pad.extraChoices()) {
				if (title.isEmpty()) title = pad.selectionTitle();
				list.add(new Choice((Integer) ex[0], (String) ex[1], (Boolean) ex[2], (Runnable) ex[3]));
			}
		}
		popRows.removeAllViews();
		pop.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
		if (list.isEmpty()) return;
		popTitle.setText(title);
		int cols = list.size() > 3 ? 2 : list.size();
		LinearLayout r = null;
		for (int i = 0; i < list.size(); i++) {
			if (i % cols == 0) {
				r = new LinearLayout(c);
				popRows.addView(r, topLp(i == 0 ? 0 : 6));
			}
			Choice ch = list.get(i);
			// icon and name centred together in the tile (a TextView's top drawable sits at the
			// tile's top and only the text was centred: the content looked shifted up)
			LinearLayout t = new LinearLayout(c);
			t.setOrientation(LinearLayout.VERTICAL);
			t.setGravity(Gravity.CENTER);
			t.setTag("mb_pe_choice_" + i);
			t.setContentDescription(ch.name);
			android.widget.ImageView icon = new android.widget.ImageView(c);
			icon.setImageDrawable(new ChoiceIcon(ch.icon, TEXT, dp(20)));
			t.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
			TextView tx = new TextView(c);
			tx.setGravity(Gravity.CENTER);
			tx.setText(ch.name);
			tx.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
			tx.setTypeface(Typeface.DEFAULT_BOLD);
			tx.setMaxLines(2);
			tx.setIncludeFontPadding(false);
			tx.setTextColor(ch.active ? TEXT : 0xFFD5DAE3);
			LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			tlp.topMargin = dp(PlatformUi.GAP_XS);
			t.addView(tx, tlp);
			// UI-76: the active one light graphite with a thin white line, the others graphite
			GradientDrawable bg = ch.active ? round(CHOSEN, 10, 0) : round(CHIP, 10, CHIP_LINE);
			if (ch.active) bg.setStroke(Math.max(1, dp(1)), 0xE6FFFFFF);
			t.setBackground(focusable(bg, 10));
			t.setOnClickListener(v -> {
				if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pad editor choice " + ch.name);
				ch.pick.run();
			});
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(84), dp(58));
			if (i % cols != 0) lp.leftMargin = dp(PlatformUi.GAP_S);
			r.addView(t, lp);
		}
	}

	/** The panel at the top in the middle at first; the choices just under it (above it when low). */
	private void place() {
		int w = root.getWidth(), h = root.getHeight();
		if (w == 0 || panel.getWidth() == 0) return;
		placeHints();
		if (!placed) {
			placed = true;
			panel.setTranslationX((w - panel.getWidth()) / 2f);
			// under the ⋮ button, not over it (the owner)
			android.graphics.RectF m = pad.menuBounds();
			float top = m != null ? pad.view().getTop() + m.bottom + dp(8) : dp(6);
			panel.setTranslationY(Math.max(dp(6), Math.min(h - panel.getHeight(), top)));
		}
		if (pop.getVisibility() != View.VISIBLE || pop.getWidth() == 0) return;
		float px = panel.getTranslationX(), py = panel.getTranslationY();
		float x = px + (panel.getWidth() - pop.getWidth()) / 2f;
		float y = py + panel.getHeight() + dp(6);
		if (y + pop.getHeight() > h) y = py - pop.getHeight() - dp(6);
		if (y < 0) {
			// neither below nor above the panel (a low landscape screen, a tall choice list): beside it,
			// so the choices never cover the panel's Save / scheme row (ui-audit 2026-11-24: a tap on
			// Save chose "Free area")
			float right = px + panel.getWidth() + dp(6), left = px - pop.getWidth() - dp(6);
			if (right + pop.getWidth() <= w) x = right;
			else if (left >= 0) x = left;
			else x = Math.max(0, w - pop.getWidth()); // no room beside it either: keep its top row free
			y = (right + pop.getWidth() <= w || left >= 0) ? py : py + panel.getHeight() + dp(6);
		}
		x += popDx;
		y += popDy;
		pop.setTranslationX(Math.max(0, Math.min(w - pop.getWidth(), x)));
		pop.setTranslationY(Math.max(0, Math.min(h - pop.getHeight(), y)));
	}

	/** The area hints inside the top of their areas (the free area: left, the camera area: right). */
	private void placeHints() {
		if (freeHint.getVisibility() == View.VISIBLE && freeHint.getWidth() > 0) {
			android.graphics.RectF a = pad.freeArea();
			freeHint.setTranslationX(pad.view().getLeft() + a.left + dp(8));
			freeHint.setTranslationY(pad.view().getTop() + a.top + dp(2));
		}
		if (camHint.getVisibility() == View.VISIBLE && camHint.getWidth() > 0) {
			android.graphics.RectF a = pad.camArea();
			camHint.setTranslationX(pad.view().getLeft() + a.right - camHint.getWidth() - dp(4));
			camHint.setTranslationY(pad.view().getTop() + a.top + dp(2));
		}
	}

	// ------------------------------------------------------------------ actions

	private void scheme(int step) {
		// only the schemes made (Controls → "Create"; scheme 1 always): the empty ones are skipped
		int n = RetroSettings.SCHEMES;
		RetroSettings s = pad.settings();
		if (s == null) {
			if (pad.ownSchemes()) pad.stepScheme(step);
			update();
			Motion.swap(name);
			return;
		}
		int to = s.scheme;
		for (int k = 0; k < n; k++) {
			to = (to + step + n) % n;
			if (to == s.scheme || s.schemeUsed(to) || to == 0 || to == s.allScheme) break;
		}
		if (to != s.scheme) pad.switchScheme(to);
		update();
		Motion.swap(name);
	}

	private void rename() {
		RetroSettings s = pad.settings();
		if (s == null) {
			renameOwn();
			return;
		}
		int i = s.scheme;
		EditText e = new EditText(c);
		// typing in landscape keeps the screen behind (no full-screen keyboard box)
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
		e.setSingleLine(true);
		e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
		String cur = s.schemeName(i);
		e.setText(cur != null ? cur : c.getString(R.string.mb_pe_scheme, i + 1));
		e.selectAll();
		FrameLayout wrap = new FrameLayout(c);
		wrap.setPadding(dp(PlatformUi.GAP_XL), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_XL), 0);
		wrap.addView(e);
		app.emuvo.common.ConfirmDialogs.auto(new app.emuvo.common.MbAlertP(c, R.style.MbGraphiteDialogFw)
				.setTitle(R.string.mb_pe_rename)
				.setView(wrap)
				.setPositiveButton(android.R.string.ok, (dlg, w) -> {
					String v = e.getText().toString().trim();
					s.setSchemeName(i, v.equals(c.getString(R.string.mb_pe_scheme, i + 1)) ? null : v);
					pad.changed();
					update();
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show());
	}

	/** Rename a layout of a screen with its own schemes (Java). */
	private void renameOwn() {
		String cur = pad.ownSchemes() ? pad.schemeNameToEdit() : null;
		if (cur == null) return;
		EditText e = new EditText(c);
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
		e.setSingleLine(true);
		e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
		e.setText(cur);
		e.selectAll();
		FrameLayout wrap = new FrameLayout(c);
		wrap.setPadding(dp(PlatformUi.GAP_XL), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_XL), 0);
		wrap.addView(e);
		app.emuvo.common.ConfirmDialogs.auto(new app.emuvo.common.MbAlertP(c, R.style.MbGraphiteDialogFw)
				.setTitle(R.string.mb_pe_rename)
				.setView(wrap)
				.setPositiveButton(android.R.string.ok, (dlg, w) -> {
					pad.renameScheme(e.getText().toString().trim());
					update();
				})
				.setNegativeButton(android.R.string.cancel, null)
				.show());
	}

	/**
	 * Save: the game screen ends the editing as with its Back key (each screen saves the layout
	 * there; the libretro screen also asks "this game / all games").
	 */
	private void finish() {
		pad.changed();
		pad.finishEditing();
	}

	/** GamepadView's Save: the game screen ends the editing as with its Back key */
	static void finishByBack(GamepadView pad) {
		Activity a = activity(pad.getContext());
		if (a != null) {
			long t = android.os.SystemClock.uptimeMillis();
			a.dispatchKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK, 0));
			a.dispatchKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK, 0));
		}
		if (pad.isEditMode()) pad.setEditMode(false);
	}

	private static Activity activity(Context c) {
		while (c instanceof ContextWrapper) {
			if (c instanceof Activity) return (Activity) c;
			c = ((ContextWrapper) c).getBaseContext();
		}
		return null;
	}

	// ------------------------------------------------------------------ views

	/** Moved by a finger dragged on its free parts (its buttons and sliders work as usual). */
	private void draggable(View v, boolean isPop) {
		int slop = ViewConfiguration.get(c).getScaledTouchSlop();
		v.setOnTouchListener(new View.OnTouchListener() {
			float sx, sy, tx, ty;
			boolean moving;

			@Override
			public boolean onTouch(View view, MotionEvent e) {
				switch (e.getActionMasked()) {
					case MotionEvent.ACTION_DOWN:
						sx = e.getRawX();
						sy = e.getRawY();
						tx = view.getTranslationX();
						ty = view.getTranslationY();
						moving = false;
						return true;
					case MotionEvent.ACTION_MOVE: {
						float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
						if (!moving && Math.hypot(dx, dy) < slop) return true;
						moving = true;
						int w = root.getWidth(), h = root.getHeight();
						float nx = Math.max(0, Math.min(w - view.getWidth(), tx + dx));
						float ny = Math.max(0, Math.min(h - view.getHeight(), ty + dy));
						view.setTranslationX(nx);
						view.setTranslationY(ny);
						if (isPop) {
							float px = panel.getTranslationX() + (panel.getWidth() - view.getWidth()) / 2f;
							float py = panel.getTranslationY() + panel.getHeight() + dp(6);
							if (py + view.getHeight() > h) py = panel.getTranslationY() - view.getHeight() - dp(6);
							popDx = nx - px;
							popDy = ny - py;
						} else {
							place();
						}
						return true;
					}
					default:
						return true;
				}
			}
		});
	}

	private LinearLayout box() {
		LinearLayout l = new LinearLayout(c);
		l.setOrientation(LinearLayout.VERTICAL);
		l.setPadding(dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S));
		// UI-76: the graphite gradient #303745 → #20242E → #11141C, a thin light line
		GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
				AppBackground.panel(c, 0xF5)); // (MANUAL-07) the tone of «Цвет фона»
		g.setCornerRadius(dp(14));
		g.setStroke(Math.max(1, dp(1)), LINE);
		l.setBackground(g);
		l.setElevation(dp(6));
		return l;
	}

	private TextView chip(String text, View.OnClickListener click) {
		TextView t = new TextView(c);
		t.setText(text);
		t.setGravity(Gravity.CENTER);
		t.setTextColor(TEXT);
		t.setTypeface(Typeface.DEFAULT_BOLD);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
		t.setBackground(focusable(round(CHIP, 7, CHIP_LINE), 7));
		t.setOnClickListener(click);
		return t;
	}

	private LinearLayout.LayoutParams chipLp(int wDp) {
		return new LinearLayout.LayoutParams(dp(wDp), dp(28));
	}

	private TextView label(int sp, int color) {
		TextView t = new TextView(c);
		t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
		t.setTextColor(color);
		return t;
	}

	private LinearLayout valueRow(TextView name, TextView value) {
		LinearLayout r = new LinearLayout(c);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		r.addView(value, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		return r;
	}

	private LinearLayout invertY, invertX;

	/** A switch line: the name on the left, the switch on the right; the whole line toggles. */
	private LinearLayout invertRow(int text, boolean vertical) {
		LinearLayout r = new LinearLayout(c);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setMinimumHeight(dp(36));
		TextView t = label(11, TEXT);
		t.setText(text);
		r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		// drawn here (owner, 2026-12-01: the framework Switch showed nothing under the game screens'
		// themes, so the lines looked like plain text)
		Toggle sw = new Toggle(c);
		r.addView(sw, new LinearLayout.LayoutParams(dp(38), dp(22)));
		r.setFocusable(true);
		r.setClickable(true);
		r.setBackground(focusable(round(0x00000000, 7, 0), 7));
		r.setOnClickListener(v -> {
			RetroSettings s = pad.settings();
			if (s == null) return;
			boolean now = !sw.isChecked();
			sw.setChecked(now);
			if (vertical) s.camInvertY = now;
			else s.camInvertX = now;
			pad.changed();
		});
		return r;
	}

	/** The settings' graphite switch, drawn: a rounded track and a round thumb; on: light, at the right. */
	private static final class Toggle extends View {
		private boolean checked;
		private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
		private final android.graphics.RectF track = new android.graphics.RectF();

		Toggle(android.content.Context c) {
			super(c);
			setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		}

		boolean isChecked() {
			return checked;
		}

		void setChecked(boolean on) {
			if (checked == on) return;
			checked = on;
			invalidate();
		}

		@Override
		protected void onDraw(android.graphics.Canvas cv) {
			float w = getWidth(), h = getHeight(), th = h * 0.64f;
			track.set(0, (h - th) / 2f, w, (h + th) / 2f);
			paint.setColor(checked ? 0xFF7D8696 : 0xFF3A404C);
			cv.drawRoundRect(track, th / 2f, th / 2f, paint);
			float r = h / 2f - 1;
			paint.setColor(checked ? 0xFFF0F1F5 : 0xFFA0A9B9);
			cv.drawCircle(checked ? w - r - 1 : r + 1, h / 2f, r, paint);
		}
	}

	private static View row(TextView name) {
		return (View) name.getParent();
	}

	private TextView hint(int res, int border) {
		TextView t = label(11, TEXT);
		t.setMaxWidth(dp(250));
		t.setText(res);
		t.setPadding(dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_S));
		t.setBackground(round(AppBackground.panel(c, 0xE6)[1], 8, border)); // (MANUAL-07)
		t.setMaxWidth(dp(250));
		return t;
	}

	private FrameLayout.LayoutParams hintLp(int gravity) {
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
		return lp;
	}

	/**
	 * A slider as in the mockup: an oval (pill) white handle on a thin track, amber up to the
	 * handle. The side padding is half the handle: at 0 or at the end the handle was cut in half
	 * (its round handle drew into a padding smaller than itself).
	 */
	private SeekBar slider(int max) {
		PillSlider b = new PillSlider(c, d);
		b.setMax(max);
		return b;
	}

	/**
	 * Drawn by hand (track, amber part up to the handle, white pill handle): the drawable-based
	 * slider showed no amber part on the owner's phone. The side padding is half the handle, so the
	 * handle is never cut at the ends.
	 */
	// CDC-9 (Release 1.0): the platform's SeekBar, drawn by hand anyway; the controls editor also
	// opens in ":n64" (GLideN64, GPL-2.0-only), where AppCompat must not load
	@android.annotation.SuppressLint("AppCompatCustomView")
	private static final class PillSlider extends android.widget.SeekBar {
		private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
		private final float d;
		private final android.graphics.RectF r = new android.graphics.RectF();

		PillSlider(Context c, float d) {
			super(c);
			this.d = d;
			GradientDrawable none = new GradientDrawable();
			none.setColor(Color.TRANSPARENT);
			none.setSize(Math.round(26 * d), Math.round(16 * d));
			setThumb(none);
			setThumbOffset(Math.round(13 * d));
			setProgressDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
			setBackground(null);
			setSplitTrack(false);
			int side = Math.round(15 * d);
			setPadding(side, Math.round(4 * d), side, Math.round(4 * d));
			setMinimumHeight(Math.round(24 * d));
		}

		@Override
		protected synchronized void onDraw(android.graphics.Canvas canvas) {
			float left = getPaddingLeft(), right = getWidth() - getPaddingRight();
			float cy = getHeight() / 2f, th = 4 * d;
			float f = getMax() > 0 ? getProgress() / (float) getMax() : 0f;
			// REPAIR-07: right-to-left languages: drawn from the right, as the platform's SeekBar already takes
			// touches and arrow keys there (mirrorForRtl); left-to-right: unchanged
			boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
			float x = rtl ? right - f * (right - left) : left + f * (right - left);
			// UI-76: white-grey (was amber): a dark track, light grey up to a white round handle
			p.setColor(0x26FFFFFF);
			r.set(left, cy - th / 2, right, cy + th / 2);
			canvas.drawRoundRect(r, th / 2, th / 2, p);
			p.setColor(0xFFC5CCD9);
			if (rtl) r.set(x, cy - th / 2, right, cy + th / 2);
			else r.set(left, cy - th / 2, x, cy + th / 2);
			canvas.drawRoundRect(r, th / 2, th / 2, p);
			float hw = 9 * d, hh = 9 * d;
			p.setColor(0x55000000);
			r.set(x - hw, cy - hh + d, x + hw, cy + hh + d);
			canvas.drawRoundRect(r, hh, hh, p);
			p.setColor(Color.WHITE);
			r.set(x - hw, cy - hh, x + hw, cy + hh);
			canvas.drawRoundRect(r, hh, hh, p);
		}
	}

	private LinearLayout.LayoutParams topLp(int topDp) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		lp.topMargin = dp(topDp);
		return lp;
	}

	private GradientDrawable round(int color, int radiusDp, int stroke) {
		GradientDrawable g = new GradientDrawable();
		g.setColor(color);
		g.setCornerRadius(dp(radiusDp));
		if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
		return g;
	}

	/**
	 * UI-76: a control's background with the gamepad's focus as the app's: one thin white rounded
	 * frame (no glow, no second frame); touch leaves no frame (a view is focused only by keys).
	 */
	private android.graphics.drawable.Drawable focusable(GradientDrawable bg, int radiusDp) {
		GradientDrawable f = PlatformUi.focusFrame(c, radiusDp);
		android.graphics.drawable.LayerDrawable focused = new android.graphics.drawable.LayerDrawable(
				new android.graphics.drawable.Drawable[]{bg, f});
		android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
		s.addState(new int[]{android.R.attr.state_focused}, focused);
		s.addState(new int[]{}, bg);
		return s;
	}

	private int dp(float v) {
		return Math.round(v * d);
	}
}
