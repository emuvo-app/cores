/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import app.emuvo.common.StreamProtocol;
import android.app.Activity;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.app.AlertDialog;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.emuvo.common.GamepadView;
import app.emuvo.common.MbNotice;
import app.emuvo.common.NetDialogs;
import app.emuvo.common.Platform;
import app.emuvo.common.R;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.SystemBars;

/**
 * The second phone of «Второй телефон с экраном»: finds the game phone on the same Wi-Fi or
 * hotspot (NSD), asks the PIN shown there, shows the game's screen it receives (H.264, decoded
 * here) with the console's own on-screen buttons over it, and sends the buttons to the game phone
 * as the next player (PhonePadServer's WebSocket, as a phone used as a gamepad). Nothing of the
 * game runs here: no game file is needed on this phone.
 *
 * Test extras (debug): host, port, pin: connect at once.
 */
public final class StreamGuestActivity extends Activity implements GamepadView.Listener {
	private static final String TAG = "MBTEST";
	public static final String EXTRA_HOST = "host", EXTRA_PORT = "port", EXTRA_PIN = "pin";
	/** (owner 2026-12-19 23:27) on the TV: the phone's screen, full and bare (no menu, no buttons); it closes with the stream */
	public static final String EXTRA_TV = "tv_screen";
	private boolean tvScreen;

	private final Handler main = new Handler(Looper.getMainLooper());
	private TextureView video;
	private GamepadView pad;
	private TextView status;
	private Surface surface;
	private int videoW, videoH;
	private float[] crop = {0, 0, 1, 1};
	/** (owner, 2026-12-12) the part of the picture shown here: 0 all, 1 top, 2 bottom, 3 left, 4 right, 5-8 quarters */
	private int part;
	private String partKey = "part";
	/** control lines to the game phone (quality); the buttons' writer for the engines that take them here */
	private volatile LineWriter control;
	private volatile Socket stream;
	private volatile PadSocket padSocket;
	private Platform platform;
	/** the game phone's Wii controller ("wii MODE" from the stream), or null */
	private String wiiMode;
	private volatile MediaCodec decoder;
	/** the game's sound from the game phone */
	private final Sound sound = new Sound();
	/** Wi-Fi kept quick while watching (released when the screen closes) */
	private volatile android.net.wifi.WifiManager.WifiLock guestWifi;
	private volatile boolean leaving;
	private NsdManager.DiscoveryListener discovery;
	private final List<NsdServiceInfo> found = new ArrayList<>();
	private RetroSettings settings;
	private File settingsFile;
	private String lastHost, lastPin;
	private int lastPort;

	@Override
	protected void onCreate(Bundle b) {
		super.onCreate(b);
		SystemBars.hide(getWindow(), true);
		FrameLayout root = new FrameLayout(this);
		root.setBackgroundColor(0xFF000000);
		video = new TextureView(this);
		video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
			@Override
			public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
				surface = new Surface(st);
				applyCrop();
			}

			@Override
			public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
				applyCrop();
			}

			@Override
			public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
				return true;
			}

			@Override
			public void onSurfaceTextureUpdated(SurfaceTexture st) {
			}
		});
		root.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		pad = new GamepadView(this);
		pad.setListener(this);
		pad.setVisibility(View.GONE);
		root.addView(pad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		status = new TextView(this);
		status.setTextColor(0xFFFFFFFF);
		status.setTextSize(16);
		status.setGravity(Gravity.CENTER);
		int p = (int) (24 * getResources().getDisplayMetrics().density);
		status.setPadding(p, p, p, p);
		status.setText(R.string.mb_stream_searching);
		root.addView(status, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
		ImageButton menu = new ImageButton(this);
		menu.setImageResource(R.drawable.ic_more);
		menu.setBackgroundResource(R.drawable.bg_mb_menu_button);
		menu.setContentDescription(getString(R.string.mb_menu));
		menu.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		mlp.topMargin = (int) (6 * d);
		root.addView(menu, mlp);
		tvScreen = getIntent().getBooleanExtra(EXTRA_TV, false);
		if (tvScreen) menu.setVisibility(View.GONE);
		setContentView(root);
		root.addOnLayoutChangeListener((v, l, t, r, bo, ol, ot, or, ob) -> applyCrop());

		String host = getIntent().getStringExtra(EXTRA_HOST);
		if (host != null) {
			connect(host, getIntent().getIntExtra(EXTRA_PORT, StreamProtocol.VIDEO_PORT), getIntent().getStringExtra(EXTRA_PIN));
		} else {
			discover();
			showChooser();
		}
	}

	@Override
	public void onWindowFocusChanged(boolean has) {
		super.onWindowFocusChanged(has);
		if (has) SystemBars.hide(getWindow(), true);
	}

	// ------------------------------------------------------------------ finding the game phone

	private void discover() {
		NsdManager m = (NsdManager) getSystemService(Context.NSD_SERVICE);
		discovery = new NsdManager.DiscoveryListener() {
			@Override public void onStartDiscoveryFailed(String t, int e) { Log.d(TAG, "guest: nsd failed " + e); }
			@Override public void onStopDiscoveryFailed(String t, int e) { }
			@Override public void onDiscoveryStarted(String t) { }
			@Override public void onDiscoveryStopped(String t) { }

			@Override
			public void onServiceFound(NsdServiceInfo si) {
				m.resolveService(si, new NsdManager.ResolveListener() {
					@Override public void onResolveFailed(NsdServiceInfo s, int e) { }

					@Override
					public void onServiceResolved(NsdServiceInfo s) {
						main.post(() -> {
							for (NsdServiceInfo o : found) if (o.getServiceName().equals(s.getServiceName())) return;
							found.add(s);
							Log.d(TAG, "guest: found " + s.getServiceName() + " " + s.getHost());
							if (current != null && current.chooser) showChooser();
						});
					}
				});
			}

			@Override
			public void onServiceLost(NsdServiceInfo si) {
				main.post(() -> {
					for (int i = found.size() - 1; i >= 0; i--) if (found.get(i).getServiceName().equals(si.getServiceName())) found.remove(i);
				});
			}
		};
		try {
			m.discoverServices(StreamProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
		} catch (RuntimeException e) {
			Log.w(TAG, "guest: nsd", e);
		}
	}

	private void stopDiscovery() {
		if (discovery == null) return;
		try {
			((NsdManager) getSystemService(Context.NSD_SERVICE)).stopServiceDiscovery(discovery);
		} catch (RuntimeException ignored) {
		}
		discovery = null;
	}

	// ------------------------------------------------------------------ the windows (owner, 2026-12-15 «Енгіз», EMUVO_JOIN_GAME.html)
	// The premium look of the pause menu's windows: «‹» at the title (instead of «Отмена» at the bottom), a line under it,
	// the choices as cards, the main button light. One window at a time; «‹» / Back goes one step back.

	/** a window of this screen; closed by the next one without its «back» */
	private final class Win {
		android.app.Dialog d;
		boolean quiet, chooser;

		void close() {
			quiet = true;
			if (d.isShowing()) d.dismiss();
		}
	}

	private Win current;

	private Win open(String title, String subtitle, View content, Runnable back, boolean field) {
		if (current != null) current.close();
		Win w = new Win();
		android.app.Dialog d = new android.app.Dialog(this);
		app.emuvo.common.GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		w.d = d;
		app.emuvo.common.PauseMenu.dressBackOwn(d, title, subtitle, content, 520);
		d.setCanceledOnTouchOutside(false);
		d.setOnDismissListener(x -> {
			if (current == w) current = null;
			if (!w.quiet && back != null && !isFinishing()) main.post(back);
		});
		if (field && d.getWindow() != null) {
			// the keyboard: the window over it, whole (UI-80: no full-screen keyboard field)
			d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
					| android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
		}
		current = w;
		d.show();
		return w;
	}

	private int dp(float v) {
		return Math.round(v * getResources().getDisplayMetrics().density);
	}

	private LinearLayout column() {
		LinearLayout l = new LinearLayout(this);
		l.setOrientation(LinearLayout.VERTICAL);
		return l;
	}

	/** a card: the icon in its square, the name, the line under it, «›» */
	private View card(int icon, boolean dashed, String name, String note, String tag, Runnable onClick) {
		LinearLayout row = app.emuvo.common.PlayersUi.card(this, onClick);
		row.setOrientation(LinearLayout.HORIZONTAL);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setPadding(dp(12), dp(9), dp(12), dp(9));
		row.setMinimumHeight(dp(58));
		row.setTag(tag);
		row.setContentDescription(name);
		FrameLayout ib = new FrameLayout(this);
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setCornerRadius(dp(12));
		if (dashed) g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF, dp(4), dp(3));
		else {
			g.setColor(0x14FFFFFF);
			g.setStroke(Math.max(1, dp(1)), 0x24FFFFFF);
		}
		ib.setBackground(g);
		ib.addView(app.emuvo.common.PlayersUi.lineIconView(this, icon, getColor(R.color.mb_g_text)),
				new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
		row.addView(ib, new LinearLayout.LayoutParams(dp(40), dp(40)));
		LinearLayout tx = column();
		TextView n = app.emuvo.common.PlayersUi.label(this, name, 14.5f, true);
		n.setMaxLines(1);
		n.setEllipsize(android.text.TextUtils.TruncateAt.END);
		tx.addView(n);
		if (note != null) {
			TextView w = app.emuvo.common.PlayersUi.label(this, note, 12, false);
			w.setMaxLines(1);
			w.setEllipsize(android.text.TextUtils.TruncateAt.END);
			w.setPadding(0, dp(2), 0, 0);
			tx.addView(w);
		}
		LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		tl.setMarginStart(dp(12));
		tl.setMarginEnd(dp(8));
		row.addView(tx, tl);
		row.addView(app.emuvo.common.PlayersUi.chevron(this));
		return row;
	}

	private static LinearLayout.LayoutParams below(int topPx) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		lp.topMargin = topPx;
		return lp;
	}

	/** the light main button (an icon and the text), the whole width */
	private TextView mainButton(String text, Runnable onClick) {
		TextView b = app.emuvo.common.PlayersUi.label(this, text, 14, true);
		b.setTextColor(0xFF14174A);
		b.setGravity(Gravity.CENTER);
		b.setMinHeight(dp(46));
		b.setPadding(dp(16), 0, dp(16), 0);
		b.setFocusable(true);
		b.setClickable(true);
		b.setTag("mb_join_main");
		android.graphics.drawable.GradientDrawable n = new android.graphics.drawable.GradientDrawable();
		n.setColor(0xFFF0F1F5);
		n.setCornerRadius(dp(14));
		android.graphics.drawable.GradientDrawable fo = new android.graphics.drawable.GradientDrawable();
		fo.setColor(0xFFF0F1F5);
		fo.setCornerRadius(dp(14));
		fo.setStroke(dp(2), 0xFF8FA2FF);
		android.graphics.drawable.GradientDrawable pr = new android.graphics.drawable.GradientDrawable();
		pr.setColor(0xFFD6D9E3);
		pr.setCornerRadius(dp(14));
		android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
		st.addState(new int[]{android.R.attr.state_pressed}, pr);
		st.addState(new int[]{android.R.attr.state_focused}, fo);
		st.addState(new int[]{}, n);
		b.setBackground(st);
		b.setOnClickListener(v -> {
			if (v.isEnabled()) onClick.run();
		});
		return b;
	}

	/** the grey hint line with ⓘ */
	private View hint(String text) {
		LinearLayout r = new LinearLayout(this);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setPadding(dp(4), 0, dp(4), 0);
		r.addView(app.emuvo.common.PlayersUi.lineIconView(this, R.drawable.mb_p_ic_info, getColor(R.color.mb_g_text2)),
				new LinearLayout.LayoutParams(dp(16), dp(16)));
		TextView t = app.emuvo.common.PlayersUi.label(this, text, 12.5f, false);
		LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		tl.setMarginStart(dp(10));
		r.addView(t, tl);
		return r;
	}

	/** the games found on the network, and the address typed by hand */
	private void showChooser() {
		status.setVisibility(View.GONE);
		if (discovery == null) discover();
		LinearLayout list = column();
		if (found.isEmpty()) {
			// still looking: the spinner in a dashed line
			LinearLayout look = new LinearLayout(this);
			look.setOrientation(LinearLayout.HORIZONTAL);
			look.setGravity(Gravity.CENTER_VERTICAL);
			look.setPadding(dp(12), dp(14), dp(12), dp(14));
			android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
			g.setCornerRadius(dp(15));
			g.setStroke(Math.max(1, dp(1)), 0x2EFFFFFF, dp(4), dp(3));
			look.setBackground(g);
			View sp = app.emuvo.common.PlayersUi.spinner(this);
			sp.setLayoutParams(new LinearLayout.LayoutParams(dp(22), dp(22)));
			look.addView(sp);
			TextView t = app.emuvo.common.PlayersUi.label(this, getString(R.string.mb_stream_looking), 13.5f, false);
			LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
			tl.setMarginStart(dp(12));
			look.addView(t, tl);
			list.addView(look);
		}
		for (int i = 0; i < found.size(); i++) {
			NsdServiceInfo s = found.get(i);
			String address = s.getHost() != null ? s.getHost().getHostAddress() : null;
			list.addView(card(R.drawable.mb_p_ic_phone, false, s.getServiceName(), address, "mb_join_game_" + i, () -> {
				if (s.getHost() != null) askPin(s.getHost().getHostAddress(), s.getPort(), s.getServiceName(), null);
			}), below(i == 0 && list.getChildCount() == 0 ? 0 : dp(8)));
		}
		list.addView(card(R.drawable.mb_p_ic_keyboard, true, getString(R.string.mb_stream_manual),
				getString(R.string.mb_stream_manual_note), "mb_join_manual", this::askAddress), below(list.getChildCount() == 0 ? 0 : dp(8)));
		LinearLayout box = column();
		box.addView(app.emuvo.common.PauseMenu.familyScroll(this, list),
				new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
		box.addView(hint(getString(R.string.mb_stream_same_wifi)), below(dp(10)));
		boolean none = found.isEmpty();
		Win w = open(getString(none ? R.string.mb_stream_join : R.string.mb_stream_choose),
				getString(none ? R.string.mb_stream_searching : R.string.mb_stream_pick_note), box, this::finish, false);
		w.chooser = true;
		Log.d(TAG, "guest: window chooser " + found.size());
	}

	private void askAddress() {
		EditText e = new EditText(this);
		e.setHint("192.168.43.1");
		e.setSingleLine(true);
		e.setTextSize(17);
		e.setTextColor(getColor(R.color.mb_g_text));
		e.setHintTextColor(0xFF7D86A0);
		e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
		e.setBackground(fieldBox(false));
		e.setPadding(dp(16), 0, dp(16), 0);
		e.setMinHeight(dp(52));
		e.setTag("mb_join_address");
		if (lastHost != null) {
			e.setText(lastHost);
			e.setSelection(e.length());
		}
		LinearLayout box = column();
		box.addView(e);
		Runnable go = () -> {
			String t = e.getText().toString().trim();
			int port = StreamProtocol.VIDEO_PORT;
			int c = t.lastIndexOf(':');
			if (c > 0) {
				try {
					port = Integer.parseInt(t.substring(c + 1));
				} catch (NumberFormatException ignored) {
				}
				t = t.substring(0, c);
			}
			if (t.isEmpty()) return;
			askPin(t, port, null, null);
		};
		box.addView(mainButton(getString(R.string.mb_stream_next), go), below(dp(14)));
		open(getString(R.string.mb_stream_manual), getString(R.string.mb_stream_addr_note, "192.168.43.1"), box, this::showChooser, true);
		e.setOnEditorActionListener((v, id, ev) -> {
			boolean done = id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
					|| ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN;
			if (done) go.run();
			return done;
		});
		e.requestFocus();
	}

	/** the field's box: dark, the white line (red: the PIN was wrong) */
	private android.graphics.drawable.GradientDrawable fieldBox(boolean bad) {
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setColor(0x38000000);
		g.setCornerRadius(dp(14));
		g.setStroke(Math.max(1, Math.round(1.5f * getResources().getDisplayMetrics().density)), bad ? 0xFFFF8A8A : 0x8CFFFFFF);
		return g;
	}

	/** the PIN in four boxes; {@code wrong}: the PIN that was refused (shown red, with the line why) */
	private void askPin(String host, int port, String game, String wrong) {
		askPin(host, port, game, wrong, 0);
	}

	/** QA m6: the seconds of a "BUSY <s>" answer (0: another answer) */
	static int busySeconds(String line) {
		if (line == null || !line.startsWith("BUSY ")) return 0;
		try {
			return Math.max(1, Math.min(24 * 3600, Integer.parseInt(line.substring(5).trim())));
		} catch (NumberFormatException e) {
			return 1;
		}
	}

	/**
	 * busy &gt; 0 (QA m6): the game phone is locked for busy seconds after many wrong PINs; the PIN
	 * is not shown as wrong (it was not checked), the line says when to try again.
	 */
	private void askPin(String host, int port, String game, String wrong, int busy) {
		lastHost = host;
		lastPort = port;
		if (game != null) lastGame = game;
		else if (!host.equals(lastGameHost)) lastGame = null;
		lastGameHost = host;
		EditText e = new EditText(this);
		e.setInputType(InputType.TYPE_CLASS_NUMBER);
		e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
		e.setCursorVisible(false);
		e.setBackground(null);
		e.setTextColor(0);
		e.setTag("mb_join_pin");
		e.setContentDescription(getString(R.string.mb_stream_pin));
		LinearLayout boxes = new LinearLayout(this);
		boxes.setOrientation(LinearLayout.HORIZONTAL);
		boxes.setGravity(Gravity.CENTER);
		TextView[] cell = new TextView[4];
		for (int i = 0; i < 4; i++) {
			TextView t = app.emuvo.common.PlayersUi.label(this, "", 28, true);
			t.setGravity(Gravity.CENTER);
			t.setIncludeFontPadding(false);
			t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(58), dp(60));
			if (i > 0) lp.setMarginStart(dp(12));
			boxes.addView(t, lp);
			cell[i] = t;
		}
		// the field itself lies under the boxes: a tap on them opens the keyboard
		FrameLayout pinArea = new FrameLayout(this);
		pinArea.addView(e, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));
		pinArea.addView(boxes, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)));
		boxes.setOnClickListener(v -> {
			e.requestFocus();
			android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
			if (im != null) im.showSoftInput(e, 0);
		});
		LinearLayout box = column();
		box.addView(pinArea);
		TextView err = null;
		if (wrong != null) {
			err = app.emuvo.common.PlayersUi.label(this, busy > 0
					? getString(R.string.mb_stream_pin_locked, android.text.format.DateUtils.formatElapsedTime(busy))
					: getString(R.string.mb_stream_wrong_pin), 13, false);
			err.setTextColor(0xFFFFB3B3);
			err.setGravity(Gravity.CENTER);
			err.setTag(busy > 0 ? "mb_join_busy" : "mb_join_wrong");
			android.graphics.drawable.Drawable ic = getDrawable(R.drawable.mb_p_ic_info);
			if (ic != null) {
				ic = ic.mutate();
				ic.setTint(0xFFFFB3B3);
				ic.setBounds(0, 0, dp(16), dp(16));
				err.setCompoundDrawablesRelative(ic, null, null, null);
				err.setCompoundDrawablePadding(dp(8));
			}
			LinearLayout.LayoutParams el = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			el.topMargin = dp(10);
			el.gravity = Gravity.CENTER_HORIZONTAL;
			box.addView(err, el);
		}
		Runnable go = () -> {
			String pin = e.getText().toString().trim();
			if (pin.length() == 4) connect(host, port, pin);
		};
		TextView ok = mainButton(getString(R.string.mb_stream_connect), go);
		box.addView(ok, below(dp(14)));
		// (w89 shot: landscape, keyboard up: the red line and «Подключиться» under the keyboard) while the keyboard
		// leaves the window little room, the button goes (the keyboard's ✓ connects) so the boxes and the line show
		box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			View root = v.getRootView();
			android.graphics.Rect vis = new android.graphics.Rect();
			root.getWindowVisibleDisplayFrame(vis);
			boolean tight = vis.height() < dp(300) && root.getHeight() > vis.height() + dp(80);
			int want = tight ? View.GONE : View.VISIBLE;
			if (ok.getVisibility() != want) v.post(() -> ok.setVisibility(want));
		});
		final TextView fErr = err;
		final boolean[] red = {wrong != null && busy <= 0};
		Runnable paint = () -> {
			String v = e.getText().toString();
			for (int i = 0; i < 4; i++) {
				cell[i].setText(i < v.length() ? String.valueOf(v.charAt(i)) : "");
				boolean cur = !red[0] && i == Math.min(v.length(), 3) && e.hasFocus();
				android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
				g.setColor(0x38000000);
				g.setCornerRadius(dp(15));
				g.setStroke(Math.max(1, Math.round(1.5f * getResources().getDisplayMetrics().density)),
						red[0] ? 0xFFFF8A8A : cur ? 0xFFFFFFFF : 0x2EFFFFFF);
				cell[i].setBackground(g);
				cell[i].setTextColor(red[0] ? 0xFFFFB3B3 : getColor(R.color.mb_g_text));
			}
			ok.setEnabled(v.length() == 4);
			ok.setAlpha(v.length() == 4 ? 1f : 0.35f);
		};
		e.addTextChangedListener(new android.text.TextWatcher() {
			@Override public void beforeTextChanged(CharSequence x, int a, int b, int c) { }
			@Override public void onTextChanged(CharSequence x, int a, int b, int c) { }

			@Override
			public void afterTextChanged(android.text.Editable x) {
				// typing again: the red goes
				if (red[0] && !x.toString().equals(wrong)) {
					red[0] = false;
					if (fErr != null) fErr.setVisibility(View.GONE);
				}
				paint.run();
			}
		});
		e.setOnFocusChangeListener((v, has) -> paint.run());
		if (wrong != null) e.setText(wrong);
		paint.run();
		String sub = getString(R.string.mb_stream_pin_note);
		open(getString(R.string.mb_stream_pin), sub, box, this::showChooser, true);
		e.setOnEditorActionListener((v, id, ev) -> {
			boolean done = id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
					|| ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN;
			if (done) go.run();
			return done;
		});
		e.requestFocus();
		e.setSelection(e.length());
		Log.d(TAG, "guest: window pin" + (busy > 0 ? " busy " + busy : wrong != null ? " wrong" : ""));
	}

	/** the game's name of the last chosen game (for the connecting window), and its phone */
	private String lastGame, lastGameHost;

	/** «Подключение к …»: the spinner; «‹» stops it and goes back to the list */
	private void showConnecting(String host) {
		LinearLayout c = column();
		c.setGravity(Gravity.CENTER_HORIZONTAL);
		c.setPadding(dp(8), dp(4), dp(8), dp(4));
		FrameLayout big = bigIcon();
		android.widget.ProgressBar p = new android.widget.ProgressBar(this);
		p.setIndeterminate(true);
		p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.mb_g_text)));
		big.addView(p, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
		c.addView(big, new LinearLayout.LayoutParams(dp(64), dp(64)));
		TextView n = app.emuvo.common.PlayersUi.label(this, getString(R.string.mb_stream_connecting, host), 16, true);
		n.setGravity(Gravity.CENTER);
		n.setTag("mb_join_connecting");
		c.addView(n, below(dp(12)));
		if (lastGame != null) {
			TextView w = app.emuvo.common.PlayersUi.label(this, lastGame, 13, false);
			w.setGravity(Gravity.CENTER);
			c.addView(w, below(dp(4)));
		}
		final int me = ++attempt;
		open(getString(R.string.mb_stream_join), null, c, () -> {
			if (attempt != me) return;
			attempt++; // this try's answer is not waited for any more
			Socket s = pending;
			if (s != null) try {
				s.close();
			} catch (IOException ignored) {
			}
			showChooser();
		}, false);
	}

	/** the number of the connection being tried (a newer one, or «‹», drops the older one's answer) */
	private volatile int attempt;
	private volatile Socket pending;

	private FrameLayout bigIcon() {
		FrameLayout f = new FrameLayout(this);
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setColor(0x14FFFFFF);
		g.setStroke(Math.max(1, dp(1)), 0x24FFFFFF);
		g.setCornerRadius(dp(20));
		f.setBackground(g);
		return f;
	}

	// ------------------------------------------------------------------ the stream

	private void connect(String host, int port, String pin) {
		lastHost = host;
		lastPort = port;
		lastPin = pin;
		status.setVisibility(View.GONE);
		showConnecting(host);
		final int me = attempt;
		new Thread(() -> run(host, port, pin == null ? "" : pin, me), "EmuvoGuest").start();
	}

	private void run(String host, int port, String pin, int me) {
		Socket s = new Socket();
		pending = s;
		try {
			s.connect(new InetSocketAddress(host, port), 6000);
			if (attempt != me) throw new IOException("dropped («‹»)");
			s.setTcpNoDelay(true);
			guestWifi = StreamProtocol.wifiLock(this);
			stream = s;
			OutputStream out = s.getOutputStream();
			String name = android.os.Build.MODEL.replaceAll("[\\p{Cntrl}]", "");
			out.write((StreamProtocol.MAGIC + " " + pin + " " + name + "\n").getBytes(StandardCharsets.UTF_8));
			out.flush();
			InputStream raw = new BufferedInputStream(s.getInputStream(), 65536);
			String line = StreamProtocol.readLine(raw);
			if (line == null || !line.startsWith("OK ")) {
				Log.d(TAG, "guest: refused " + line);
				s.close();
				// QA m6: "BUSY <s>": the game phone refuses every PIN for a while after many wrong ones
				int busy = busySeconds(line);
				// (owner, 2026-12-15) the wrong PIN shown in the PIN window itself (a notice under it was not seen)
				main.post(() -> {
					if (attempt == me) askPin(host, port, null, pin, busy);
				});
				return;
			}
			if (attempt != me) throw new IOException("dropped («‹»)");
			String[] p = line.split(" ", 7);
			Platform platform = Platform.byId(p[1]);
			int padPort = Integer.parseInt(p[2]);
			String padKey = p[3];
			videoW = Integer.parseInt(p[4]);
			videoH = Integer.parseInt(p[5]);
			String title = p.length > 6 ? p[6] : "";
			Log.d(TAG, "guest: connected " + title + " " + (platform != null ? platform.id : p[1]) + " " + videoW + "x" + videoH);
			main.post(() -> onConnected(platform, title));
			// (owner, 2026-12-11 23:12) the game's sound too (a game phone without it sends none)
			out.write("audio\n".getBytes(StandardCharsets.UTF_8));
			// (owner, 2026-12-12) the quality chosen on this phone («Качество трансляции»)
			out.write(("quality " + quality() + "\n").getBytes(StandardCharsets.UTF_8));
			out.flush();
			if (padPort > 0) {
				padSocket = new PadSocket(host, padPort, padKey, name);
				padSocket.start();
			} else {
				// the other engines: the buttons go back on this socket, one line each
				streamInput = new LineWriter(out);
			}
			control = streamInput != null ? streamInput : new LineWriter(out);
			receive(new DataInputStream(raw));
		} catch (IOException | RuntimeException e) {
			Log.d(TAG, "guest: stream ended " + e);
		}
		closeStream();
		if (!leaving && attempt == me) main.post(this::onLost);
	}

	private void onConnected(Platform platform, String title) {
		stopDiscovery();
		sentQ = quality();
		sent30 = false;
		goodSince = android.os.SystemClock.uptimeMillis();
		main.removeCallbacks(adapt);
		main.postDelayed(adapt, 4000);
		// the part shown is this game's (a split-screen game keeps this player's view)
		partKey = "part-" + (platform != null ? platform.id : "") + "-" + (title == null ? "" : title);
		part = Math.max(0, Math.min(8, prefs().getInt(partKey, 0)));
		fill = prefs().getBoolean("fill-" + partKey, true);
		applyCrop();
		status.setVisibility(View.GONE);
		if (current != null) current.close();
		this.platform = platform;
		if (platform != null) {
			settingsFile = new File(getFilesDir(), "stream-guest-" + platform.id + ".json");
			settings = RetroSettings.load(settingsFile, platform);
			if (wiiMode != null && platform == Platform.WII) settings.wiiController = wiiMode;
			pad.setup(platform, settings);
			pad.setVisibility(View.VISIBLE);
		}
		if (!tvScreen) MbNotice.show(this, getString(R.string.mb_stream_connected, title));
		else Log.d(TAG, "guest: phone screen on the TV");
		applyCrop();
	}

	private void onLost() {
		if (isFinishing() || leaving) return;
		if (tvScreen) {
			Log.d(TAG, "guest: phone screen ended, back to the library");
			finish();
			return;
		}
		pad.setVisibility(View.GONE);
		status.setText(R.string.mb_stream_lost);
		status.setVisibility(View.VISIBLE);
		status.setVisibility(View.GONE);
		// (owner, 2026-12-15 «Енгіз», EMUVO_JOIN_GAME.html) the premium window: the big icon, «Выйти» / «Подключиться снова»
		LinearLayout c = column();
		c.setGravity(Gravity.CENTER_HORIZONTAL);
		FrameLayout big = bigIcon();
		big.addView(app.emuvo.common.PlayersUi.lineIconView(this, R.drawable.mb_p_ic_wifi, getColor(R.color.mb_g_text)),
				new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
		c.addView(big, new LinearLayout.LayoutParams(dp(64), dp(64)));
		TextView t = app.emuvo.common.PlayersUi.label(this, getString(R.string.mb_stream_lost), 14, false);
		t.setTextColor(0xFFC9CEDB);
		t.setGravity(Gravity.CENTER);
		t.setTag("mb_join_lost");
		c.addView(t, below(dp(12)));
		LinearLayout acts = new LinearLayout(this);
		acts.setOrientation(LinearLayout.HORIZONTAL);
		TextView leave = app.emuvo.common.PlayersUi.button(this, getString(R.string.mb_stream_leave), false, this::finish);
		leave.setTag("mb_join_leave");
		TextView again = mainButton(getString(R.string.mb_stream_again), () -> connect(lastHost, lastPort, lastPin));
		LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
		LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
		l2.setMarginStart(dp(8));
		acts.addView(leave, l1);
		acts.addView(again, l2);
		c.addView(acts, below(dp(14)));
		Win w = open(getString(R.string.mb_stream_title), null, c, this::finish, false);
		w.d.setCancelable(true);
		Log.d(TAG, "guest: window lost");
	}

	private void receive(DataInputStream in) throws IOException {
		long frames = 0;
		while (!leaving) {
			int len = in.readInt();
			long pts = in.readLong();
			int flags = in.readUnsignedByte();
			if (len < 0 || len > 8 << 20) throw new IOException("bad frame " + len);
			byte[] data = new byte[len];
			in.readFully(data);
			if ((flags & StreamProtocol.FLAG_INFO) != 0) {
				info(new String(data, StandardCharsets.UTF_8));
				continue;
			}
			if ((flags & StreamProtocol.FLAG_AUDIO) != 0) {
				sound.play(data);
				continue;
			}
			boolean cfg = (flags & StreamProtocol.FLAG_CONFIG) != 0, key = (flags & StreamProtocol.FLAG_KEY) != 0;
			if (cfg) config = data;
			MediaCodec c = decoder;
			if (c == null) {
				// the decoder starts with the codec's setup and a key frame, once the picture's surface
				// is there (it may come after the first frames: the setup is kept for then)
				if (!key || config == null || surface == null) continue;
				c = startDecoder();
				if (c == null) continue;
				if (!queue(c, config, 0, true)) continue;
			}
			if (cfg) continue; // given to the decoder when it starts
			aRecv.incrementAndGet();
			if (!queue(c, data, pts, false)) aSkip.incrementAndGet();
			if (++frames == 30 || frames % 600 == 0) Log.d(TAG, "guest: frames " + frames);
		}
	}

	private byte[] config;

	private boolean queue(MediaCodec c, byte[] data, long pts, boolean cfg) {
		try {
			int i = c.dequeueInputBuffer(20_000);
			if (i < 0) return false; // the decoder is behind: this frame is skipped
			ByteBuffer b = c.getInputBuffer(i);
			if (b == null) return false;
			b.clear();
			b.put(data);
			c.queueInputBuffer(i, 0, data.length, pts, cfg ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG : 0);
			return true;
		} catch (IllegalStateException e) {
			Log.d(TAG, "guest: decoder " + e);
			return false;
		}
	}



	private void info(String line) {
		String[] p = line.split(" ");
		if (p.length == 2 && "audio".equals(p[0])) {
			try {
				sound.start(Integer.parseInt(p[1]));
			} catch (NumberFormatException ignored) {
			}
			return;
		}
		if (p.length == 2 && "wii".equals(p[0])) {
			// the game phone's Wii controller: the same here (its buttons are the same controller's)
			String mode = p[1];
			main.post(() -> {
				wiiMode = mode;
				if (settings != null && platform == Platform.WII && !mode.equals(settings.wiiController)) {
					settings.wiiController = mode;
					pad.setup(platform, settings);
				}
			});
			return;
		}
		if (p.length == 3 && "size".equals(p[0])) {
			// the game phone encodes at a new size (another quality): a new decoder for the next setup and key frame
			try {
				int w = Integer.parseInt(p[1]), h = Integer.parseInt(p[2]);
				MediaCodec old = decoder;
				decoder = null;
				config = null;
				videoW = w;
				videoH = h;
				if (old != null) {
					try {
						old.stop();
					} catch (RuntimeException ignored) {
					}
					old.release();
				}
				main.post(this::applyCrop);
				Log.d(TAG, "guest: size " + w + "x" + h);
			} catch (NumberFormatException ignored) {
			}
			return;
		}
		if (p.length == 5 && "crop".equals(p[0])) {
			try {
				float[] c = {Float.parseFloat(p[1]), Float.parseFloat(p[2]), Float.parseFloat(p[3]), Float.parseFloat(p[4])};
				main.post(() -> {
					crop = c;
					applyCrop();
				});
			} catch (NumberFormatException ignored) {
			}
		}
	}

	/**
	 * (owner, 2026-12-13: as little delay as possible) each picture out as soon as it is decoded: Android's low-latency
	 * mode (11+) and the chip makers' own (Qualcomm, MediaTek, Samsung Exynos), decoding at full speed
	 */
	private MediaFormat decoderFormat(boolean extra) {
		MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, videoW, videoH);
		if (android.os.Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
		if (extra) {
			f.setInteger(MediaFormat.KEY_PRIORITY, 0);
			f.setInteger(MediaFormat.KEY_OPERATING_RATE, 120);
			f.setInteger("vendor.qti-ext-dec-low-latency.enable", 1);
			f.setInteger("vendor.qti-ext-dec-picture-order.enable", 1);
			f.setInteger("vendor.rtc-ext-dec-low-latency.enable", 1);
			f.setInteger("vendor.sec-ext-dec-low-latency.enable", 1);
		}
		return f;
	}

	private MediaCodec startDecoder() {
		Surface out = surface;
		if (out == null) return null;
		try {
			MediaCodec c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
			try {
				c.configure(decoderFormat(true), out, null, 0);
			} catch (RuntimeException e) {
				// a decoder that refuses the extra low-delay switches: the standard one only
				Log.d(TAG, "guest: low-delay decoder settings refused: " + e);
				c.release();
				c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
				c.configure(decoderFormat(false), out, null, 0);
			}
			c.start();
			decoder = c;
			final MediaCodec started = c;
			Thread t = new Thread(() -> drain(started), "EmuvoGuestDecoder");
			t.setDaemon(true);
			t.start();
			return c;
		} catch (IOException | RuntimeException e) {
			Log.w(TAG, "guest: no decoder", e);
			return null;
		}
	}

	private void drain(MediaCodec c) {
		MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
		while (decoder == c && !leaving) {
			try {
				int i = c.dequeueOutputBuffer(info, 50_000);
				if (i < 0) continue;
				// (owner, 2026-12-11 23:04) behind: only the newest picture is shown, the older ones are let go
				int next;
				while ((next = c.dequeueOutputBuffer(info, 0)) >= 0) {
					aDrop.incrementAndGet();
					c.releaseOutputBuffer(i, false);
					i = next;
				}
				c.releaseOutputBuffer(i, true);
			} catch (IllegalStateException e) {
				break;
			}
		}
	}

	/**
	 * Only the game's picture of the other phone's screen (not its buttons around it), as large as
	 * fits here, in the middle.
	 */
	private void applyCrop() {
		if (video == null || videoW == 0 || videoH == 0) return;
		float vw = video.getWidth(), vh = video.getHeight();
		if (vw == 0 || vh == 0) return;
		float cl = crop[0] * videoW, ct = crop[1] * videoH, cw = (crop[2] - crop[0]) * videoW, ch = (crop[3] - crop[1]) * videoH;
		if (cw <= 0 || ch <= 0) {
			cl = 0;
			ct = 0;
			cw = videoW;
			ch = videoH;
		}
		// the chosen part of the game's picture (a split-screen game: this player's own view)
		if (part >= 1 && part <= 8) {
			float[] r = partRect(part);
			// 1 % in from the dividing edges: the line most split-screen games draw between the views, and the
			// neighbour's last pixels softened by the video's compression, stay out
			final float in = 0.01f;
			if (r[0] > 0) r[0] += in;
			if (r[2] < 1) r[2] -= in;
			if (r[1] > 0) r[1] += in;
			if (r[3] < 1) r[3] -= in;
			cl += r[0] * cw;
			ct += r[1] * ch;
			cw *= r[2] - r[0];
			ch *= r[3] - r[1];
		}
		// «Заполнить»: the part fills the screen (its edges cut); «Вписать»: it is whole, with black bars
		float s = part >= 1 && part <= 8 && fill ? Math.max(vw / cw, vh / ch) : Math.min(vw / cw, vh / ch);
		float ox = (vw - cw * s) / 2f, oy = (vh - ch * s) / 2f;
		Matrix m = new Matrix();
		m.setScale(videoW * s / vw, videoH * s / vh);
		m.postTranslate(ox - cl * s, oy - ct * s);
		video.setTransform(m);
		// (owner 2026-12-17 05:37: in a 4-part game the neighbours' views showed beside this player's part) only the chosen
		// part is drawn; the rest of the screen stays black
		video.setClipBounds(part >= 1 && part <= 8 ? new android.graphics.Rect(Math.max(0, Math.round(ox)), Math.max(0, Math.round(oy)),
				Math.min(Math.round(vw), Math.round(ox + cw * s)), Math.min(Math.round(vh), Math.round(oy + ch * s))) : null);
		video.invalidate();
	}

	/** {left, top, right, bottom} of a part, as fractions of the game's picture */
	private static float[] partRect(int p) {
		switch (p) {
			case 1: return new float[]{0, 0, 1, .5f};
			case 2: return new float[]{0, .5f, 1, 1};
			case 3: return new float[]{0, 0, .5f, 1};
			case 4: return new float[]{.5f, 0, 1, 1};
			case 5: return new float[]{0, 0, .5f, .5f};
			case 6: return new float[]{.5f, 0, 1, .5f};
			case 7: return new float[]{0, .5f, .5f, 1};
			case 8: return new float[]{.5f, .5f, 1, 1};
			default: return new float[]{0, 0, 1, 1};
		}
	}

	private android.content.SharedPreferences prefs() {
		return getSharedPreferences("mb_stream_guest", MODE_PRIVATE);
	}

	private int quality() {
		return Math.max(0, Math.min(3, prefs().getInt("quality", 1)));
	}

	// ------------------------------------------------------------------ quality (owner 2026-12-17, EMUVO_STREAM_QUALITY_POPUP.html)

	private static final String[] RES = {"540p", "720p", "1080p", "1440p"};
	private static final String[] RES_SIZE = {"960×540", "1280×720", "1920×1080", "2560×1440"};
	private static final int[] RES_MBIT = {5, 8, 15, 25};
	private static final int[] RES_LAT = {35, 40, 48, 55};
	/** the size and pace sent now: the chosen one, or lower while the network cannot keep up (adapt) */
	private volatile int sentQ = -1;
	private volatile boolean sent30;

	/** «Качество трансляции»: three modes in a row, the size with ‹ › under them, the result line and «Готово». */
	private void chooseQuality() {
		float d = getResources().getDisplayMetrics().density;
		int[] q = {quality()};
		android.widget.LinearLayout box = new android.widget.LinearLayout(this);
		box.setOrientation(android.widget.LinearLayout.VERTICAL);
		int pad = (int) (16 * d);
		box.setPadding(pad, (int) (4 * d), pad, (int) (4 * d));
		android.widget.LinearLayout modes = new android.widget.LinearLayout(this);
		int[] preset = {0, 1, 2};
		int[] names = {R.string.mb_stream_q_fast, R.string.mb_stream_q_normal, R.string.mb_stream_q_high};
		String[] notes = {getString(R.string.mb_stream_q_fast_note), "720p", getString(R.string.mb_stream_q_high_note)};
		android.widget.TextView[] mv = new android.widget.TextView[3];
		android.widget.TextView value = new android.widget.TextView(this), sum = new android.widget.TextView(this);
		Runnable[] draw = new Runnable[1];
		for (int i = 0; i < 3; i++) {
			android.widget.TextView t = new android.widget.TextView(this);
			t.setText(android.text.Html.fromHtml("<b>" + getString(names[i]) + "</b><br><small>" + notes[i] + "</small>"));
			t.setTextColor(0xFFF0F1F5);
			t.setGravity(android.view.Gravity.CENTER_VERTICAL);
			t.setPadding((int) (12 * d), (int) (9 * d), (int) (10 * d), (int) (9 * d));
			t.setFocusable(true);
			final int at = i;
			t.setOnClickListener(v -> {
				q[0] = preset[at];
				draw[0].run();
			});
			android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
			if (i > 0) lp.leftMargin = (int) (8 * d);
			modes.addView(t, lp);
			mv[i] = t;
		}
		box.addView(modes);
		android.widget.LinearLayout res = new android.widget.LinearLayout(this);
		res.setGravity(android.view.Gravity.CENTER_VERTICAL);
		res.setPadding((int) (12 * d), (int) (8 * d), (int) (12 * d), (int) (8 * d));
		res.setBackground(card(false));
		android.widget.TextView k = new android.widget.TextView(this);
		k.setText(R.string.mb_stream_q_res);
		k.setTextColor(0xFFA0A9B9);
		res.addView(k, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		for (int i = 0; i < 2; i++) {
			android.widget.TextView arrow = new android.widget.TextView(this);
			arrow.setText(i == 0 ? "‹" : "›");
			arrow.setTextSize(22);
			arrow.setTextColor(0xFFF0F1F5);
			arrow.setGravity(android.view.Gravity.CENTER);
			arrow.setBackground(card(false));
			arrow.setFocusable(true);
			final int step = i == 0 ? -1 : 1;
			arrow.setOnClickListener(v -> {
				q[0] = Math.max(0, Math.min(3, q[0] + step));
				draw[0].run();
			});
			int sz = (int) (40 * d);
			if (i == 1) {
				value.setTextSize(22);
				value.setTextColor(0xFFF0F1F5);
				value.setGravity(android.view.Gravity.CENTER);
				res.addView(value, new android.widget.LinearLayout.LayoutParams((int) (110 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
			}
			res.addView(arrow, new android.widget.LinearLayout.LayoutParams(sz, sz));
		}
		android.widget.LinearLayout.LayoutParams rl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		rl.topMargin = (int) (8 * d);
		box.addView(res, rl);
		sum.setTextColor(0xFFA0A9B9);
		sum.setTextSize(12.5f);
		android.widget.LinearLayout.LayoutParams sl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		sl.topMargin = (int) (10 * d);
		box.addView(sum, sl);
		draw[0] = () -> {
			for (int i = 0; i < 3; i++) mv[i].setBackground(card(preset[i] == q[0]));
			value.setText(RES[q[0]]);
			String line = getString(R.string.mb_stream_q_sum, RES_SIZE[q[0]], RES_MBIT[q[0]], RES_LAT[q[0]]);
			int sq = sentQ;
			if (sq >= 0 && (sq < q[0] || sent30)) line += "\n" + weakText(sq, sent30);
			sum.setText(line);
		};
		draw[0].run();
		NetDialogs.centred(NetDialogs.show(NetDialogs.builder(this)
				.setTitle(R.string.mb_stream_quality)
				.setView(box)
				.setPositiveButton(R.string.mb_stream_q_done, (dd, w) -> {
					prefs().edit().putInt("quality", q[0]).apply();
					// a new choice: the full pace again, the adaptation starts from it
					sentQ = q[0];
					sent30 = false;
					goodSince = android.os.SystemClock.uptimeMillis();
					sendControl("quality " + q[0]);
					sendControl("fps 60");
					Log.d(TAG, "guest: quality " + q[0]);
				})), 560);
	}

	private android.graphics.drawable.GradientDrawable card(boolean on) {
		float d = getResources().getDisplayMetrics().density;
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
				android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
				on ? new int[]{0x29FFFFFF, 0x1AFFFFFF} : new int[]{0x0FFFFFFF, 0x08FFFFFF});
		g.setCornerRadius(12 * d);
		g.setStroke(Math.max(1, (int) d), on ? 0x38FFFFFF : 0x17FFFFFF);
		return g;
	}

	/** a line to the game phone's stream control (quality, pace) */
	private void sendControl(String line) {
		LineWriter c = control;
		if (c != null) c.send(line);
	}

	private String weakText(int q, boolean thirty) {
		return getString(thirty ? R.string.mb_stream_weak30 : R.string.mb_stream_weak, RES[Math.max(0, q)]);
	}

	// ------------------------------------------------------------------ adapting to the network (owner 2026-12-17 «иә»)

	/** pictures received / not taken by a busy decoder / let go as late, in the current 2 s */
	private final java.util.concurrent.atomic.AtomicInteger aRecv = new java.util.concurrent.atomic.AtomicInteger(),
			aSkip = new java.util.concurrent.atomic.AtomicInteger(), aDrop = new java.util.concurrent.atomic.AtomicInteger();
	private int badRuns;
	private long goodSince;
	private final Runnable adapt = new Runnable() {
		@Override
		public void run() {
			if (leaving) return;
			main.postDelayed(this, 2000);
			int n = aRecv.getAndSet(0), lost = aSkip.getAndSet(0) + aDrop.getAndSet(0);
			if (control == null || n < 20) return;
			int want = quality();
			if (sentQ < 0) sentQ = want;
			long now = android.os.SystemClock.uptimeMillis();
			if (lost * 100 > n * 15) {
				// the network or this device cannot keep up: a size lower first, then 30 pictures a second
				goodSince = now;
				if (++badRuns < 2) return;
				badRuns = 0;
				if (sentQ > 0) {
					sentQ--;
					sendControl("quality " + sentQ);
				} else if (!sent30) {
					sent30 = true;
					sendControl("fps 30");
				} else return;
				Log.d(TAG, "guest: weak network: " + RES[sentQ] + (sent30 ? " 30 fps" : ""));
				android.widget.Toast.makeText(StreamGuestActivity.this, weakText(sentQ, sent30), android.widget.Toast.LENGTH_SHORT).show();
			} else {
				badRuns = 0;
				if (lost == 0 && now - goodSince > 20_000 && (sent30 || sentQ < want)) {
					// clean for 20 s: one step back up (60 pictures first, then the size)
					goodSince = now;
					if (sent30) {
						sent30 = false;
						sendControl("fps 60");
					} else {
						sentQ++;
						sendControl("quality " + sentQ);
					}
					Log.d(TAG, "guest: network better: " + RES[sentQ] + (sent30 ? " 30 fps" : ""));
				}
			}
		}
	};

	// ------------------------------------------------------------------ my part of the screen (owner 2026-12-17 «иә, енгіз»,
	// EMUVO_STREAM_PART.html): chosen on the game's own picture, «Заполнить» / «Вписать», the split found by itself

	/** layout → its parts (indices of partRect): whole, top / bottom, left / right, four */
	private static final int[][] LAYOUT_PARTS = {{0}, {1, 2}, {3, 4}, {5, 6, 7, 8}};
	/** «Заполнить» (the part fills the screen, its edges cut) or «Вписать» (whole, black bars) */
	private boolean fill = true;

	private static int layoutOf(int part) {
		return part <= 0 ? 0 : part <= 2 ? 1 : part <= 4 ? 2 : 3;
	}

	private void choosePart() {
		float d = getResources().getDisplayMetrics().density;
		android.graphics.Bitmap shot = null;
		try {
			if (video != null && video.isAvailable()) shot = video.getBitmap(Math.max(1, videoW / 2), Math.max(1, videoH / 2));
		} catch (RuntimeException ignored) {
		}
		int[] lay = {layoutOf(part)};
		int[] pick = {part};
		boolean[] fl = {fill};
		int found = shot != null ? findSplit(shot) : -1;
		boolean chosenBefore = prefs().contains(partKey);
		if (!chosenBefore && found > 0) {
			lay[0] = found;
			pick[0] = LAYOUT_PARTS[found][0];
		}
		android.widget.LinearLayout box = new android.widget.LinearLayout(this);
		box.setOrientation(android.widget.LinearLayout.HORIZONTAL);
		int pad = (int) (14 * d);
		box.setPadding(pad, (int) (4 * d), pad, (int) (4 * d));
		final android.graphics.Bitmap pic = shot;
		PartPicker picker = new PartPicker(this, pic);
		box.addView(picker, new android.widget.LinearLayout.LayoutParams(0, (int) (190 * d), 1.2f));
		android.widget.LinearLayout side = new android.widget.LinearLayout(this);
		side.setOrientation(android.widget.LinearLayout.VERTICAL);
		android.widget.LinearLayout.LayoutParams sp = new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		sp.leftMargin = (int) (14 * d);
		box.addView(side, sp);
		android.widget.TextView k1 = label(R.string.mb_stream_split);
		side.addView(k1);
		android.widget.LinearLayout lays = new android.widget.LinearLayout(this);
		android.widget.TextView[] lv = new android.widget.TextView[4];
		String[] signs = {"▢", "⊟", "◫", "⊞"};
		Runnable[] draw = new Runnable[1];
		for (int i = 0; i < 4; i++) {
			android.widget.TextView t = new android.widget.TextView(this);
			t.setText(signs[i]);
			t.setTextSize(20);
			t.setTextColor(0xFFC5CCD9);
			t.setGravity(android.view.Gravity.CENTER);
			t.setFocusable(true);
			final int at = i;
			t.setOnClickListener(v -> {
				lay[0] = at;
				pick[0] = LAYOUT_PARTS[at][0];
				draw[0].run();
			});
			android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0, (int) (40 * d), 1f);
			if (i > 0) lp.leftMargin = (int) (6 * d);
			lays.addView(t, lp);
			lv[i] = t;
		}
		side.addView(lays);
		side.addView(label(R.string.mb_stream_show));
		android.widget.LinearLayout fills = new android.widget.LinearLayout(this);
		android.widget.TextView[] fv = new android.widget.TextView[2];
		int[] fn = {R.string.mb_stream_fill, R.string.mb_stream_fit};
		for (int i = 0; i < 2; i++) {
			android.widget.TextView t = new android.widget.TextView(this);
			t.setText(fn[i]);
			t.setTextColor(0xFFF0F1F5);
			t.setGravity(android.view.Gravity.CENTER);
			t.setFocusable(true);
			final boolean f = i == 0;
			t.setOnClickListener(v -> {
				fl[0] = f;
				draw[0].run();
			});
			android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0, (int) (36 * d), 1f);
			if (i > 0) lp.leftMargin = (int) (6 * d);
			fills.addView(t, lp);
			fv[i] = t;
		}
		side.addView(fills);
		android.widget.TextView note = new android.widget.TextView(this);
		note.setTextColor(0xFFA0A9B9);
		note.setTextSize(12);
		android.widget.LinearLayout.LayoutParams nl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		nl.topMargin = (int) (8 * d);
		side.addView(note, nl);
		picker.onPick = i -> {
			pick[0] = LAYOUT_PARTS[lay[0]][i];
			draw[0].run();
		};
		draw[0] = () -> {
			for (int i = 0; i < 4; i++) lv[i].setBackground(card(i == lay[0]));
			for (int i = 0; i < 2; i++) fv[i].setBackground(card((i == 0) == fl[0]));
			int[] parts = LAYOUT_PARTS[lay[0]];
			int sel = 0;
			for (int i = 0; i < parts.length; i++) if (parts[i] == pick[0]) sel = i;
			picker.set(lay[0], sel);
			String t = lay[0] == 0 ? getString(R.string.mb_stream_part_all) : getString(R.string.mb_stream_part_n, sel + 1);
			if (found > 0 && !chosenBefore && lay[0] == found) t = getString(R.string.mb_stream_split_found) + "\n" + t;
			note.setText(t);
		};
		draw[0].run();
		NetDialogs.centred(NetDialogs.show(NetDialogs.builder(this)
				.setTitle(R.string.mb_stream_part)
				.setView(box)
				.setPositiveButton(R.string.mb_stream_q_done, (dd, w) -> {
					part = pick[0];
					fill = fl[0];
					prefs().edit().putInt(partKey, part).putBoolean("fill-" + partKey, fill).apply();
					applyCrop();
					Log.d(TAG, "guest: part " + part + (fill ? " fill" : " fit"));
				})), 620);
	}

	private android.widget.TextView label(int res) {
		android.widget.TextView k = new android.widget.TextView(this);
		k.setText(res);
		k.setTextColor(0xFFA0A9B9);
		k.setTextSize(12);
		k.setPadding(0, (int) (8 * getResources().getDisplayMetrics().density), 0, (int) (4 * getResources().getDisplayMetrics().density));
		return k;
	}

	/**
	 * How the game splits its screen, from its picture: a straight line of one colour across the middle (games draw one
	 * between the views). 3 four, 1 top / bottom, 2 left / right, 0 none found. A suggestion only: the player confirms.
	 */
	static int findSplit(android.graphics.Bitmap b) {
		int w = b.getWidth(), h = b.getHeight();
		if (w < 16 || h < 16) return 0;
		boolean hl = false, vl = false;
		for (int y = h / 2 - 3; y <= h / 2 + 3 && !hl; y++) hl = straight(b, true, y, w);
		for (int x = w / 2 - 3; x <= w / 2 + 3 && !vl; x++) vl = straight(b, false, x, h);
		return hl && vl ? 3 : hl ? 1 : vl ? 2 : 0;
	}

	/** one row / column of (almost) one colour that differs from the picture two pixels away */
	private static boolean straight(android.graphics.Bitmap b, boolean row, int at, int len) {
		int c0 = row ? b.getPixel(len / 2, at) : b.getPixel(at, len / 2), same = 0, differ = 0, n = 0;
		for (int i = len / 20; i < len - len / 20; i += 2) {
			int c = row ? b.getPixel(i, at) : b.getPixel(at, i);
			int o = row ? b.getPixel(i, Math.max(0, at - 3)) : b.getPixel(Math.max(0, at - 3), i);
			n++;
			if (dist(c, c0) < 40) same++;
			if (dist(c, o) > 30) differ++;
		}
		return n > 0 && same * 100 >= n * 92 && differ * 100 >= n * 40;
	}

	private static int dist(int a, int b) {
		return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) + Math.abs((a & 255) - (b & 255));
	}

	/** The game's picture with its parts; a tap chooses one («Я» on it). */
	private static final class PartPicker extends View {
		private final android.graphics.Bitmap pic;
		private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
		private int layout, sel;
		interface Pick {
			void pick(int i);
		}

		Pick onPick; // (an own interface: java.util.function is Android 7+, the app runs from 6)

		PartPicker(Context c, android.graphics.Bitmap pic) {
			super(c);
			this.pic = pic;
			setFocusable(true);
		}

		void set(int layout, int sel) {
			this.layout = layout;
			this.sel = sel;
			invalidate();
		}

		private android.graphics.RectF frame() {
			float w = getWidth(), h = getHeight(), ar = pic != null ? pic.getWidth() / (float) pic.getHeight() : 4f / 3f;
			float fw = Math.min(w, h * ar), fh = fw / ar;
			return new android.graphics.RectF((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2);
		}

		@Override
		protected void onDraw(android.graphics.Canvas c) {
			android.graphics.RectF f = frame();
			float d = getResources().getDisplayMetrics().density;
			if (pic != null) c.drawBitmap(pic, null, f, p);
			else {
				p.setStyle(android.graphics.Paint.Style.FILL);
				p.setColor(0xFF1D2140);
				c.drawRoundRect(f, 10 * d, 10 * d, p);
			}
			int[] parts = LAYOUT_PARTS[layout];
			for (int i = 0; i < parts.length; i++) {
				float[] r = partRect(parts[i]);
				android.graphics.RectF z = new android.graphics.RectF(f.left + r[0] * f.width(), f.top + r[1] * f.height(),
						f.left + r[2] * f.width(), f.top + r[3] * f.height());
				z.inset(2 * d, 2 * d);
				if (i != sel) {
					p.setStyle(android.graphics.Paint.Style.FILL);
					p.setColor(0x66000000);
					c.drawRect(z, p);
				}
				p.setStyle(android.graphics.Paint.Style.STROKE);
				p.setStrokeWidth((i == sel ? 2.5f : 1f) * d);
				p.setColor(i == sel ? 0xFFFFFFFF : 0x66FFFFFF);
				c.drawRoundRect(z, 6 * d, 6 * d, p);
				if (i == sel && parts.length > 1) {
					p.setStyle(android.graphics.Paint.Style.FILL);
					p.setColor(0xFFFFFFFF);
					float cx = z.right - 14 * d, cy = z.bottom - 14 * d;
					c.drawCircle(cx, cy, 10 * d, p);
					p.setColor(0xFF11132B);
					p.setTextSize(11 * d);
					p.setTextAlign(android.graphics.Paint.Align.CENTER);
					p.setFakeBoldText(true);
					c.drawText("Я", cx, cy + 4 * d, p);
				}
			}
		}

		@Override
		public boolean onTouchEvent(android.view.MotionEvent e) {
			if (e.getAction() != android.view.MotionEvent.ACTION_UP) return true;
			android.graphics.RectF f = frame();
			float x = (e.getX() - f.left) / f.width(), y = (e.getY() - f.top) / f.height();
			int[] parts = LAYOUT_PARTS[layout];
			for (int i = 0; i < parts.length; i++) {
				float[] r = partRect(parts[i]);
				if (x >= r[0] && x <= r[2] && y >= r[1] && y <= r[3] && onPick != null) onPick.pick(i);
			}
			return true;
		}

		@Override
		public boolean onKeyDown(int code, android.view.KeyEvent e) {
			// the remote / a gamepad: left / right go through the parts
			int n = LAYOUT_PARTS[layout].length;
			if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && sel < n - 1 && onPick != null) {
				onPick.pick(sel + 1);
				return true;
			}
			if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && sel > 0 && onPick != null) {
				onPick.pick(sel - 1);
				return true;
			}
			return super.onKeyDown(code, e);
		}
	}

	private void closeStream() {
		sound.stop();
		Socket s = stream;
		stream = null;
		if (s != null) {
			try {
				s.close();
			} catch (IOException ignored) {
			}
		}
		PadSocket ps = padSocket;
		padSocket = null;
		if (ps != null) ps.close();
		LineWriter w = streamInput;
		streamInput = null;
		if (w != null) w.close();
		MediaCodec c = decoder;
		decoder = null;
		if (c != null) {
			try {
				c.stop();
			} catch (RuntimeException ignored) {
			}
			c.release();
		}
	}

	// ------------------------------------------------------------------ the buttons

	@Override
	public void onKey(int keyCode, boolean pressed) {
		if (keyCode == GamepadView.KEY_FAST_FORWARD || keyCode == GamepadView.KEY_KEYBOARD || keyCode == GamepadView.KEY_MOUSE) return;
		send("k " + keyCode + " " + (pressed ? 1 : 0));
	}

	@Override
	public void onStick(boolean right, float x, float y) {
		send(String.format(java.util.Locale.ROOT, "%s %.3f %.3f", right ? "r" : "s", x, y));
	}

	private void send(String msg) {
		PadSocket ps = padSocket;
		if (ps != null) ps.send(msg);
		LineWriter w = streamInput;
		if (w != null) w.send(msg);
	}

	private volatile LineWriter streamInput;

	/** The buttons on the stream's own socket (game phones of the engines other than libretro). */
	private static final class LineWriter {
		private final java.util.concurrent.LinkedBlockingQueue<String> queue = new java.util.concurrent.LinkedBlockingQueue<>();
		private volatile boolean closed;

		LineWriter(OutputStream out) {
			Thread t = new Thread(() -> {
				try {
					while (!closed) {
						String m = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
						if (m == null || m.isEmpty()) continue;
						StringBuilder b = new StringBuilder(m).append('\n');
						// what came meanwhile, in one write
						String more;
						while ((more = queue.poll()) != null) if (!more.isEmpty()) b.append(more).append('\n');
						out.write(b.toString().getBytes(StandardCharsets.UTF_8));
						out.flush();
					}
				} catch (IOException | InterruptedException e) {
					Log.d(TAG, "guest: buttons " + e);
				}
			}, "EmuvoGuestKeys");
			t.setDaemon(true);
			t.start();
		}

		void send(String msg) {
			if (!closed) queue.add(msg);
		}

		void close() {
			closed = true;
			queue.add("");
		}
	}

	@Override
	public void onLayoutEdited() {
		if (settings != null && settingsFile != null) settings.save(settingsFile);
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		e = app.emuvo.common.PadFix.fix(e); // a Sony pad with the wrong key layout (PadFix)
		if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP && pad.isEditMode()) {
			pad.setEditMode(false);
			return true;
		}
		if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) {
			showMenu();
			return true;
		}
		if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return true;
		return super.dispatchKeyEvent(e);
	}

	private void showMenu() {
		// UI-86.7: the same two actions, as rows with a line icon and › in one graphite card
		List<String> items = new ArrayList<>();
		items.add(getString(R.string.mb_stream_move_buttons));
		items.add(getString(R.string.mb_stream_part));
		items.add(getString(R.string.mb_stream_quality));
		items.add(getString(R.string.mb_stream_leave));
		AlertDialog[] shown = {null};
		View list = NetDialogs.actionList(this,
				new int[]{app.emuvo.common.R.drawable.mb_p_ic_move, app.emuvo.common.R.drawable.mb_p_ic_screen,
						app.emuvo.common.R.drawable.mb_p_ic_sliders, app.emuvo.common.R.drawable.mb_p_ic_exit},
				items, w -> {
					if (shown[0] != null) shown[0].dismiss();
					if (w == 0) {
						if (pad.getVisibility() == View.VISIBLE) pad.setEditMode(true);
					} else if (w == 1) {
						choosePart();
					} else if (w == 2) {
						chooseQuality();
					} else {
						finish();
					}
				});
		shown[0] = NetDialogs.show(NetDialogs.builder(this)
				.setTitle(R.string.mb_stream_title)
				.setView(list));
		NetDialogs.centred(shown[0], 440);
	}

	@Override
	protected void onDestroy() {
		leaving = true;
		stopDiscovery();
		android.net.wifi.WifiManager.WifiLock w = guestWifi;
		guestWifi = null;
		if (w != null) {
			try {
				w.release();
			} catch (RuntimeException ignored) {
			}
		}
		new Thread(this::closeStream, "EmuvoGuestClose").start();
		super.onDestroy();
	}

	/** The buttons to the game phone: PhonePadServer's WebSocket, as the phone-gamepad page does. */
	private static final class PadSocket {
		private final String host, key, name;
		private final int port;
		private final java.util.concurrent.LinkedBlockingQueue<String> queue = new java.util.concurrent.LinkedBlockingQueue<>();
		private volatile Socket socket;
		private volatile boolean closed;
		private final String id;

		PadSocket(String host, int port, String key, String name) {
			this.host = host;
			this.port = port;
			this.key = key;
			this.name = name;
			this.id = "screen" + Integer.toHexString(name.hashCode() & 0xFFFFFF);
		}

		void start() {
			Thread t = new Thread(this::loop, "EmuvoGuestPad");
			t.setDaemon(true);
			t.start();
		}

		void send(String msg) {
			if (!closed) queue.add(msg);
		}

		void close() {
			closed = true;
			queue.add("");
			Socket s = socket;
			if (s != null) {
				try {
					s.close();
				} catch (IOException ignored) {
				}
			}
		}

		private void loop() {
			while (!closed) {
				try (Socket s = new Socket()) {
					socket = s;
					s.connect(new InetSocketAddress(host, port), 5000);
					s.setTcpNoDelay(true);
					OutputStream out = s.getOutputStream();
					String wsKey = android.util.Base64.encodeToString(java.util.UUID.randomUUID().toString().substring(0, 16)
							.getBytes(StandardCharsets.US_ASCII), android.util.Base64.NO_WRAP);
					out.write(("GET /ws?k=" + key + " HTTP/1.1\r\nHost: " + host + ":" + port + "\r\nUpgrade: websocket\r\n"
							+ "Connection: Upgrade\r\nSec-WebSocket-Key: " + wsKey + "\r\nSec-WebSocket-Version: 13\r\n\r\n")
							.getBytes(StandardCharsets.US_ASCII));
					out.flush();
					InputStream in = s.getInputStream();
					String head = readHead(in);
					if (head == null || !head.startsWith("HTTP/1.1 101")) throw new IOException("no websocket: " + head);
					// the server's replies (slot N, full) are read and dropped
					Thread r = new Thread(() -> {
						try {
							while (in.read() >= 0) {
								// ignored
							}
						} catch (IOException ignored) {
						}
					}, "EmuvoGuestPadIn");
					r.setDaemon(true);
					r.start();
					frame(out, "hello " + id + " " + name);
					Log.d(TAG, "guest: pad connected");
					long last = System.currentTimeMillis();
					while (!closed) {
						String m = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
						if (m != null && !m.isEmpty()) frame(out, m);
						if (System.currentTimeMillis() - last > 900) {
							frame(out, "p");
							last = System.currentTimeMillis();
						}
					}
				} catch (IOException | InterruptedException e) {
					Log.d(TAG, "guest: pad " + e);
					if (closed) return;
					try {
						Thread.sleep(1000);
					} catch (InterruptedException ignored) {
						return;
					}
				}
			}
		}

		private static String readHead(InputStream in) throws IOException {
			StringBuilder b = new StringBuilder();
			int c;
			while ((c = in.read()) >= 0) {
				b.append((char) c);
				if (b.length() > 4096) return null;
				if (b.length() >= 4 && b.substring(b.length() - 4).equals("\r\n\r\n")) return b.toString();
			}
			return null;
		}

		/** a masked text frame (a client's frames are masked) */
		private static void frame(OutputStream out, String text) throws IOException {
			byte[] d = text.getBytes(StandardCharsets.UTF_8);
			byte[] mask = new byte[4];
			new java.util.Random().nextBytes(mask);
			java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(d.length + 8);
			b.write(0x81);
			if (d.length < 126) b.write(0x80 | d.length);
			else {
				b.write(0x80 | 126);
				b.write(d.length >> 8);
				b.write(d.length & 0xFF);
			}
			b.write(mask);
			for (int i = 0; i < d.length; i++) b.write(d[i] ^ mask[i & 3]);
			out.write(b.toByteArray());
			out.flush();
		}
	}

	/**
	 * The game's sound (owner, 2026-12-11 23:12): played as it comes, with as little delay as the phone allows. When
	 * more than about 0.1 s is waiting (the two phones' clocks differ a little; a network hiccup), the newest
	 * samples are dropped until it has caught up, so the sound stays with the picture.
	 */
	private static final class Sound {
		private android.media.AudioTrack track;
		private int rate;
		private long written;

		synchronized void start(int r) {
			if (r <= 0 || (track != null && r == rate)) return;
			stop();
			rate = r;
			int min = android.media.AudioTrack.getMinBufferSize(r, android.media.AudioFormat.CHANNEL_OUT_STEREO,
					android.media.AudioFormat.ENCODING_PCM_16BIT);
			if (min <= 0) return;
			try {
				android.media.AudioTrack.Builder b = new android.media.AudioTrack.Builder()
						.setAudioAttributes(new android.media.AudioAttributes.Builder()
								.setUsage(android.media.AudioAttributes.USAGE_GAME)
								.setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
						.setAudioFormat(new android.media.AudioFormat.Builder().setSampleRate(r)
								.setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
								.setChannelMask(android.media.AudioFormat.CHANNEL_OUT_STEREO).build())
						.setBufferSizeInBytes(Math.max(min, r * 4 / 5))
						.setTransferMode(android.media.AudioTrack.MODE_STREAM);
				if (android.os.Build.VERSION.SDK_INT >= 26) b.setPerformanceMode(android.media.AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
				track = b.build();
				track.play();
				written = 0;
				Log.d(TAG, "guest: sound " + r + " Hz");
			} catch (RuntimeException e) {
				Log.d(TAG, "guest: sound " + e);
				track = null;
			}
		}

		synchronized void play(byte[] pcm) {
			android.media.AudioTrack t = track;
			if (t == null || pcm.length < 4) return;
			int frames = pcm.length / 4;
			long played = t.getPlaybackHeadPosition() & 0xFFFFFFFFL;
			long waiting = written - played;
			// behind more than 60 ms: this piece left out (owner, 2026-12-13: the sound as close to the picture as it can be)
			if (waiting > rate * 6 / 100) return;
			int n = t.write(pcm, 0, frames * 4, android.media.AudioTrack.WRITE_NON_BLOCKING);
			if (n > 0) written += n / 4;
		}

		synchronized void stop() {
			if (track != null) {
				try {
					track.stop();
				} catch (RuntimeException ignored) {
				}
				track.release();
				track = null;
			}
		}
	}
}
