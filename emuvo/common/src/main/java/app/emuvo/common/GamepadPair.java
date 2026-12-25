/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * «Подключить геймпад» (the pause menu's «Игроки» list): Bluetooth search and pairing inside Emuvo,
 * showing only gamepads — not headphones, speakers, watches or phones (owner, 2026-11-29). A
 * device is a gamepad by its Bluetooth class (peripheral: joystick or gamepad) or by its name
 * (many gamepads, and Bluetooth LE ones, report no class). «Показать все устройства» shows the rest.
 * A dialog over the game screen (no activity of its own: the game's process and task stay as they are).
 */
@SuppressLint("MissingPermission")
public final class GamepadPair {
	private static final String TAG = "MBTEST";
	// UI-59: the graphite colours of the settings (mb_g_*): dialog, card 2 %, text, second text, green
	private static final int LINE = 0x12FFFFFF, OK = 0xFF5FC98A;
	// MASTER-06 (NIGHT 05, DS-5): the window, card, text, muted text and focus colours are the graphite
	// tokens mb_g_dialog / mb_g_card / mb_g_text / mb_g_text2 (same values as the constants they replace; the
	// focus frame: PlatformUi.cardStates, mb_g_focus); LINE and OK have no token of that purpose
	private final int BG, CARD, TEXT, DIM;
	private static final int PERMISSION_REQUEST = 0x6750;
	/** Names of gamepads that report no Bluetooth class (or a wrong one). */
	private static final Pattern PAD_NAME = Pattern.compile("(?i).*(controller|gamepad|game ?pad|joystick|joy-?con|xbox|"
			+ "dualshock|dualsense|wireless controller|8bitdo|gamesir|ipega|pro controller|stadia|moga|shield|flydigi|"
			+ "nintendo|razer kishi|backbone|saitake|terios|pxn|easysmx|redragon|mocute|gulikit).*");

	private final Activity a;
	private final Handler h = new Handler(Looper.getMainLooper());
	private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
	private final Map<String, String> names = new LinkedHashMap<>();
	private Dialog dialog;
	private LinearLayout list;
	private TextView state;
	private TextView allRow;
	private boolean showAll;
	private boolean receiving;
	private BluetoothAdapter adapter;
	/** The device being paired (its address) and whether it failed. */
	private String pairing;
	private String failed;
	private long permissionAsked;

	private GamepadPair(Activity a) {
		this.a = a;
		BG = a.getColor(R.color.mb_g_dialog);
		CARD = a.getColor(R.color.mb_g_card);
		TEXT = a.getColor(R.color.mb_g_text);
		DIM = a.getColor(R.color.mb_g_text2);
	}

	public static void show(Activity a) {
		new GamepadPair(a).open();
	}

	/** Every Bluetooth device near, not only gamepads (Settings → Геймпады, owner 2026-11-29). */
	public static void showAll(Activity a) {
		GamepadPair p = new GamepadPair(a);
		p.showAll = true;
		p.open();
	}

	/** «Подключено» for a paired device connected now (Android's hidden isConnected, read safely). */
	public static boolean connectedNow(BluetoothDevice d) {
		try {
			Object r = BluetoothDevice.class.getMethod("isConnected").invoke(d);
			return r instanceof Boolean && (Boolean) r;
		} catch (Throwable e) {
			return false;
		}
	}

	/** Bluetooth class: a peripheral that is a joystick or a gamepad. */
	static boolean padClass(BluetoothClass c) {
		if (c == null || c.getMajorDeviceClass() != BluetoothClass.Device.Major.PERIPHERAL) return false;
		int minor = c.getDeviceClass() & 0x3C;
		return minor == 0x04 || minor == 0x08;
	}

	static boolean padName(String name) {
		return name != null && PAD_NAME.matcher(name).matches();
	}

	private boolean isPad(BluetoothDevice d) {
		try {
			return padClass(d.getBluetoothClass()) || padName(nameOf(d));
		} catch (RuntimeException e) {
			return false;
		}
	}

	private String nameOf(BluetoothDevice d) {
		String n = names.get(d.getAddress());
		if (n != null) return n;
		try {
			n = d.getName();
		} catch (RuntimeException e) {
			n = null;
		}
		return n;
	}

	// ------------------------------------------------------------ the dialog

	/** the steps on the right, built again with the states (Bluetooth on, a gamepad seen, one connected) */
	private LinearLayout stepsBox;

	private void open() {
		dialog = new Dialog(a);
		// UX/UI decision 7 (2026-12-19): the windows' one gamepad rule, as the other Emuvo windows: A chooses, B closes
		GamepadKeys.wrap(dialog);
		// (owner, 2026-12-13 18:17: the mockup «Игроки»: Wii / GameCube, N64, PS2, Dreamcast, Аркада) the gamepads near on
		// the left, how to connect as live steps on the right; both headings one height, so the cards start on one line
		LinearLayout left = new LinearLayout(a);
		left.setOrientation(LinearLayout.VERTICAL);
		// (FP09 №9, owner 2026-12-14 «Енгіз») «Доступные геймпады» with the search's spinner and Bluetooth's state as a
		// chip in the heading: both columns start with a heading of one height
		spin = PlayersUi.spinner(a);
		btChip = text(a.getString(R.string.mb_pw_bt), 12, DIM);
		btChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		btChip.setGravity(Gravity.CENTER_VERTICAL);
		btChip.setIncludeFontPadding(false);
		btChip.setMinHeight(dp(26));
		btChip.setPadding(dp(6), 0, dp(10), 0);
		btChip.setCompoundDrawablePadding(dp(6));
		btChip.setBackground(PauseMenu.premCard(a, dp(10), false));
		btChip.setTag("mb_pad_pair_bt");
		left.addView(PlayersUi.headingRow(a, a.getString(R.string.mb_pw_near), spin, btChip));
		state = text("", 12, DIM);
		state.setPadding(dp(2), 0, dp(2), dp(6));
		state.setVisibility(View.GONE);
		left.addView(state);
		list = new LinearLayout(a);
		list.setOrientation(LinearLayout.VERTICAL);
		left.addView(list);
		allRow = text(a.getString(showAll ? R.string.mb_pad_pair_only_pads : R.string.mb_pad_pair_show_all), 12, DIM);
		allRow.setPaintFlags(allRow.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
		allRow.setPadding(dp(2), dp(8), dp(2), dp(4));
		allRow.setFocusable(true);
		allRow.setClickable(true);
		allRow.setBackground(PlatformUi.cardStates(a, dp(8), 0, 0x14FFFFFF, 0));
		allRow.setOnClickListener(v -> {
			showAll = !showAll;
			allRow.setText(a.getString(showAll ? R.string.mb_pad_pair_only_pads : R.string.mb_pad_pair_show_all));
			render();
		});
		allRow.setTag("mb_pad_pair_all");
		left.addView(allRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		LinearLayout right = new LinearLayout(a);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(a, a.getString(R.string.mb_pl2_pad_how)));
		stepsBox = PlayersUi.checks(a);
		right.addView(stepsBox);
		// (FP09 №9) «USB-геймпад подключается автоматически» with the line «i»
		TextView usb = text(a.getString(R.string.mb_pl2_pad_usb), 13, DIM);
		android.graphics.drawable.Drawable info = a.getDrawable(R.drawable.mb_p_ic_info);
		if (info != null) {
			info = info.mutate();
			info.setTint(DIM);
			info.setBounds(0, 0, dp(16), dp(16));
			usb.setCompoundDrawablesRelative(info, null, null, null);
			usb.setCompoundDrawablePadding(dp(10));
		}
		usb.setGravity(Gravity.CENTER_VERTICAL);
		usb.setPadding(dp(2), dp(PlayersUi.land(a) ? 8 : 12), dp(2), 0);
		right.addView(usb);
		// (FP09 №9: «Готово» was cut off at the bottom) the button stays in the window's foot, never scrolled away
		TextView done = PlayersUi.button(a, a.getString(R.string.mb_pad_pair_done), true, () -> dialog.dismiss());
		done.setTag("mb_pad_pair_done");
		ScrollView sv = PauseMenu.familyScroll(a, PlayersUi.columns(a, left, right, 0.5f));
		PauseMenu.dressFamily(dialog, a.getString(R.string.mb_pad_pair), PauseMenu.gameLine(a, null), sv, true, PauseMenu.familyFoot(a, done));
		dialog.setOnDismissListener(d -> stop());
		renderSteps(false, 0, false);
		dialog.show();
		Log.d(TAG, "pad pair: open");
		start();
	}

	private View spin;
	private TextView btChip;

	/**
	 * Bluetooth's state in the heading's chip (green when on; off: «Включить Bluetooth», a tap turns it on), then the two
	 * live steps: the gamepad in pairing mode (seen); tapped in the list (connected)
	 */
	private void renderSteps(boolean btOn, int seen, boolean connected) {
		if (btChip != null) {
			btChip.setText(btOn ? a.getString(R.string.mb_pw_bt) : a.getString(R.string.mb_pad_pair_bt_on));
			btChip.setTextColor(btOn ? PlayersUi.GREEN : TEXT);
			android.graphics.drawable.Drawable bt = a.getDrawable(R.drawable.mb_p_ic_bt);
			if (bt != null) {
				bt = bt.mutate();
				bt.setTint(btOn ? PlayersUi.GREEN : TEXT);
				bt.setBounds(0, 0, dp(16), dp(16));
				btChip.setCompoundDrawablesRelative(bt, null, null, null);
			}
			btChip.setFocusable(!btOn);
			btChip.setClickable(!btOn);
			btChip.setOnClickListener(btOn ? null : v -> turnOn());
			if (spin != null) spin.setVisibility(btOn && Motion.on(a) ? View.VISIBLE : View.GONE);
		}
		if (stepsBox == null) return;
		stepsBox.removeAllViews();
		PlayersUi.checkStep(stepsBox, 1, !btOn ? PlayersUi.TODO : seen > 0 || connected ? PlayersUi.DONE : PlayersUi.NOW,
				a.getString(R.string.mb_pl2_pad_s1), a.getString(R.string.mb_pl2_pad_s1n), null);
		PlayersUi.checkStep(stepsBox, 2, connected ? PlayersUi.DONE : seen > 0 ? PlayersUi.NOW : PlayersUi.TODO,
				a.getString(R.string.mb_pl2_pad_s2), a.getString(connected ? R.string.mb_pad_pair_connected : R.string.mb_pw_next_free), null);
	}

	private void turnOn() {
		try {
			a.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
		} catch (RuntimeException e) {
			try {
				a.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
			} catch (RuntimeException ignored) {
			}
		}
	}

	private TextView text(String s, float sp, int color) {
		TextView t = new TextView(a);
		t.setText(s);
		t.setTextSize(sp);
		t.setTextColor(color);
		return t;
	}

	private TextView button(String s, View.OnClickListener l) {
		TextView b = text(s, 14, TEXT);
		b.setGravity(Gravity.CENTER);
		b.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
		b.setFocusable(true);
		b.setClickable(true);
		b.setBackground(card(dp(12)));
		b.setOnClickListener(l);
		return b;
	}

	private android.graphics.drawable.StateListDrawable card(int radius) {
		// graphite (UI-59): the focus one thin white frame, no blue fill or glow
		return PlatformUi.cardStates(a, radius, CARD, 0x0FFFFFFF, LINE);
	}

	private int dp(float v) {
		return (int) (v * a.getResources().getDisplayMetrics().density + 0.5f);
	}

	// ------------------------------------------------------------ Bluetooth

	private String[] permissions() {
		if (Build.VERSION.SDK_INT >= 31)
			return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
		if (Build.VERSION.SDK_INT >= 29) return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
		if (Build.VERSION.SDK_INT >= 23) return new String[]{Manifest.permission.ACCESS_COARSE_LOCATION};
		return new String[0];
	}

	private boolean permitted() {
		if (Build.VERSION.SDK_INT < 23) return true;
		for (String p : permissions())
			if (a.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
		return true;
	}

	/** Bluetooth on and allowed → the search; otherwise ask and look again shortly. */
	private void start() {
		if (dialog == null || !dialog.isShowing()) return;
		adapter = BluetoothAdapter.getDefaultAdapter();
		if (adapter == null) {
			problem(R.string.mb_pad_pair_no_bt);
			return;
		}
		if (!permitted()) {
			problem(R.string.mb_pad_pair_permission);
			if (permissionAsked == 0 && Build.VERSION.SDK_INT >= 23) {
				permissionAsked = System.currentTimeMillis();
				a.requestPermissions(permissions(), PERMISSION_REQUEST);
			}
			h.postDelayed(this::start, 700);
			return;
		}
		boolean on;
		try {
			on = adapter.isEnabled();
		} catch (RuntimeException e) {
			on = false;
		}
		if (!on) {
			problem(R.string.mb_pad_pair_bt_off);
			showTurnOn();
			h.postDelayed(this::start, 1000);
			return;
		}
		if (!receiving) listen();
		try {
			for (BluetoothDevice d : adapter.getBondedDevices()) found.put(d.getAddress(), d);
		} catch (RuntimeException e) {
			Log.d(TAG, "pad pair: bonded " + e);
		}
		search();
		render();
	}

	/** a line under the heading only when something stands in the way (no Bluetooth, no permission, Bluetooth off) */
	private void problem(int res) {
		state.setText(res);
		state.setVisibility(View.VISIBLE);
	}

	private boolean turnOnShown;

	private void showTurnOn() {
		if (turnOnShown) return;
		turnOnShown = true;
		list.removeAllViews();
		TextView b = button(a.getString(R.string.mb_pad_pair_bt_on), v -> turnOn());
		b.setTag("mb_pad_pair_bt_on");
		list.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
		renderSteps(false, 0, false);
	}

	private void search() {
		try {
			if (!adapter.isDiscovering() && pairing == null) {
				boolean ok = adapter.startDiscovery();
				Log.d(TAG, "pad pair: search " + ok);
			}
			// searching: the heading's spinner says it
			state.setVisibility(View.GONE);
		} catch (RuntimeException e) {
			Log.d(TAG, "pad pair: search " + e);
		}
	}

	private final BroadcastReceiver receiver = new BroadcastReceiver() {
		@Override
		public void onReceive(Context c, Intent i) {
			String act = i.getAction();
			BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
			if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(act)) {
				// keep looking while the window is open (a gamepad put in pairing mode later)
				h.postDelayed(() -> {
					if (dialog != null && dialog.isShowing()) search();
				}, 1500);
				return;
			}
			if (d == null) return;
			String name = i.getStringExtra(BluetoothDevice.EXTRA_NAME);
			if (name != null) names.put(d.getAddress(), name);
			if (BluetoothDevice.ACTION_FOUND.equals(act)) {
				boolean added = found.put(d.getAddress(), d) == null;
				if (added) Log.d(TAG, "pad pair: found " + nameOf(d) + " pad=" + isPad(d));
			} else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(act)) {
				int bond = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
				int before = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE);
				Log.d(TAG, "pad pair: bond " + nameOf(d) + " " + before + " -> " + bond);
				if (d.getAddress().equals(pairing) && bond != BluetoothDevice.BOND_BONDING) {
					pairing = null;
					if (bond == BluetoothDevice.BOND_BONDED) {
						MbNotice.toast(a, a.getString(R.string.mb_pad_pair_paired_note, String.valueOf(nameOf(d))), false);
					} else {
						failed = d.getAddress();
						MbNotice.toast(a, R.string.mb_pad_pair_failed, true);
					}
					search();
				}
				found.put(d.getAddress(), d);
			}
			render();
		}
	};

	private void listen() {
		IntentFilter f = new IntentFilter();
		f.addAction(BluetoothDevice.ACTION_FOUND);
		f.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
		f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
		f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
		f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
		f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
		a.registerReceiver(receiver, f);
		receiving = true;
	}

	private void stop() {
		h.removeCallbacksAndMessages(null);
		if (receiving) {
			try {
				a.unregisterReceiver(receiver);
			} catch (RuntimeException ignored) {
			}
			receiving = false;
		}
		try {
			if (adapter != null && permitted() && adapter.isDiscovering()) adapter.cancelDiscovery();
		} catch (RuntimeException ignored) {
		}
		Log.d(TAG, "pad pair: closed");
	}

	/** Is a gamepad of this name connected now (Android sees it as an input device)? */
	private static boolean connectedInput(String name) {
		if (name == null) return false;
		for (int id : InputDevice.getDeviceIds()) {
			InputDevice d = InputDevice.getDevice(id);
			if (d == null || d.isVirtual()) continue;
			int s = d.getSources();
			boolean pad = (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
					|| (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
			if (pad && name.equalsIgnoreCase(d.getName())) return true;
		}
		return false;
	}

	private void render() {
		if (list == null) return;
		turnOnShown = false;
		// the focus stays on the device it was on when the list is built again (UI-59)
		View f = dialog != null ? dialog.getCurrentFocus() : null;
		Object keep = f != null && f.getParent() == list ? f.getTag(R.id.mb_ui_device) : null;
		list.removeAllViews();
		int shown = 0;
		// (FP09 №9: «GameSir-X2s» twice) a dual-mode gamepad shows itself under two addresses (Bluetooth Classic and LE):
		// two different devices for Android, never merged by the name alone — the same name gets the address's end
		java.util.Map<String, Integer> sameName = new java.util.HashMap<>();
		for (BluetoothDevice d : found.values()) {
			if (!showAll && !isPad(d)) continue;
			String n = nameOf(d);
			if (n == null) continue;
			Integer k = sameName.get(n);
			sameName.put(n, k == null ? 1 : k + 1);
		}
		for (BluetoothDevice d : found.values()) {
			if (!showAll && !isPad(d)) continue;
			String name = nameOf(d);
			if (name == null && !showAll) continue;
			Integer twice = name != null ? sameName.get(name) : null;
			if (twice != null && twice > 1) {
				String ad = d.getAddress();
				name = name + " \u00B7 " + (ad != null && ad.length() >= 5 ? ad.substring(ad.length() - 5) : ad);
			}
			View r = row(d, name);
			list.addView(r);
			if (keep != null && keep.equals(d.getAddress())) r.requestFocus();
			shown++;
		}
		if (shown == 0) {
			// nobody yet: a dashed row, as a free place in «Игроки»
			list.addView(PlayersUi.playerRow(a, 0, "?", a.getString(R.string.mb_pw_none_yet), a.getString(R.string.mb_pad_pair_none), false, true),
					new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PlayersUi.rowDp(a))));
		}
		boolean btOn;
		try {
			btOn = adapter != null && adapter.isEnabled();
		} catch (RuntimeException e) {
			btOn = false;
		}
		boolean anyOn = false;
		for (BluetoothDevice d : found.values()) {
			try {
				if (isPad(d) && d.getBondState() == BluetoothDevice.BOND_BONDED && connectedInput(nameOf(d))) anyOn = true;
			} catch (RuntimeException ignored) {
				// (a device gone meanwhile)
			}
		}
		renderSteps(btOn, shown, anyOn);
	}

	private View row(BluetoothDevice d, String name) {
		int bond;
		try {
			bond = d.getBondState();
		} catch (RuntimeException e) {
			bond = BluetoothDevice.BOND_NONE;
		}
		String status;
		boolean on = false, canPair = false;
		if (d.getAddress().equals(pairing) || bond == BluetoothDevice.BOND_BONDING) {
			status = a.getString(R.string.mb_pad_pair_connecting);
		} else if (bond == BluetoothDevice.BOND_BONDED) {
			on = connectedInput(nameOf(d));
			status = a.getString(on ? R.string.mb_pad_pair_connected : R.string.mb_pad_pair_paired);
		} else if (d.getAddress().equals(failed)) {
			status = a.getString(R.string.mb_pad_pair_failed_short);
			canPair = true;
		} else {
			status = a.getString(R.string.mb_pw_tap_to_connect);
			canPair = true;
		}
		// (the mockup) a row as the ways of «Игроки»: icon, the name, one line (green when connected), «Подключить»
		LinearLayout r = PlayersUi.wayRow(a, isPad(d) ? "🎮" : "ᛒ", name != null ? name : d.getAddress(), status, on, () -> {
			if (pairing == null && !(d.getBondState() == BluetoothDevice.BOND_BONDED)) pair(d);
		});
		// «›» gives way to the button (or, connected, the green ✓)
		if (r.getChildCount() > 0) r.removeViewAt(r.getChildCount() - 1);
		if (on) {
			android.widget.ImageView ck = PlayersUi.lineIconView(a, R.drawable.mb_p_ic_check, PlayersUi.GREEN);
			r.addView(ck, new LinearLayout.LayoutParams(dp(18), dp(18)));
			View note = r.findViewWithTag("mb_ui_value");
			if (note instanceof TextView) ((TextView) note).setText(status.replaceFirst("^\\u2713\\s*", ""));
		}
		if (canPair) {
			TextView b = PlayersUi.pill(a, a.getString(failed != null && d.getAddress().equals(failed) ? R.string.mb_pad_pair_retry
					: R.string.mb_pad_pair_connect), () -> {
				if (pairing == null) pair(d);
			});
			b.setFocusable(false);
			r.addView(b);
		}
		r.setTag("mb_pad_pair_row");
		r.setTag(R.id.mb_ui_device, d.getAddress());
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PlayersUi.rowDp(a)));
		lp.topMargin = list.getChildCount() > 0 ? dp(8) : 0;
		r.setLayoutParams(lp);
		return r;
	}

	private void pair(BluetoothDevice d) {
		try {
			adapter.cancelDiscovery();
		} catch (RuntimeException ignored) {
		}
		pairing = d.getAddress();
		failed = null;
		boolean ok;
		try {
			ok = d.createBond();
		} catch (RuntimeException e) {
			ok = false;
		}
		Log.d(TAG, "pad pair: pair " + nameOf(d) + " " + ok);
		if (!ok) {
			pairing = null;
			failed = d.getAddress();
			MbNotice.toast(a, R.string.mb_pad_pair_failed, true);
		}
		render();
	}
}
