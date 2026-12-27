/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package com.flycast.emulator;

import app.emuvo.common.MbNotice;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.flycast.emulator.emu.JNIdc;
import com.flycast.emulator.emu.NativeGLView;
import com.flycast.emulator.emu.VGamepad;
import com.flycast.emulator.periph.InputDeviceManager;

import app.emuvo.common.R;
import app.emuvo.common.EngineMenu;
import app.emuvo.common.GamepadBindings;
import app.emuvo.common.GamepadView;
import app.emuvo.common.PauseMenu;
import app.emuvo.common.Platform;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.GameRef;
import app.emuvo.common.GameExtras;
import app.emuvo.common.EngineSession;
import app.emuvo.common.EngineDirs;
import app.emuvo.common.AppScreens;

/**
 * Emuvo's Dreamcast game screen around Flycast's own Android engine (libflycast.so with
 * Flycast's Java side: BaseGLActivity, NativeGLView, AudioBackend, InputDeviceManager). Flycast
 * draws, paces (Swappy) and plays the sound itself and reads physical gamepads itself; Emuvo
 * adds the launch straight into the game, its on-screen Dreamcast pad (GamepadView, fed into
 * Flycast's virtual gamepad) in place of Flycast's own, the ⋮ button and its pause menu, the
 * automatic resume point and the return to the library. Flycast's own menus (settings, its
 * controller mapping) stay reachable from the pause menu. Process ":flycast".
 * <p>
 * Flycast stops the emulation whenever this window loses focus (BaseGLActivity: a dialog such as
 * the pause menu, another screen) and starts it again when the focus is back.
 * <p>
 * Intent extras (app.emuvo.common.GameExtras): mb_game_path (file) or
 * mb_game_uri (content:// document of a game kept only in the Emuvo folder, opened by
 * Flycast's AndroidStorage), mb_game_id (library id), mb_home_dir (Flycast's home: emu.cfg, data/
 * with BIOS, VMU files and save states), mb_title. See docs/flycast-engine.md.
 */
public class MbFlycastActivity extends BaseGLActivity {
	@androidx.annotation.Nullable private app.emuvo.common.SecondScreen.Host tvHost;
	private static final String TAG = "MbFlycastActivity";

	/** Save places offered in the menu: Flycast's slots 1-3. */
	private static final int SLOTS = 5; // (owner, 2026-12-15: 5 slots, was 3)
	/** Flycast's slot of Emuvo's automatic resume point (the highest Flycast names). */
	private static final int AUTO_SLOT = 99;
	private app.emuvo.common.CoarseRewind rewind;

	/** the Flycast slot (80-89) of a rewind ring file r<i>.state */
	private static int rewindSlot(String path) {
		String n = new File(path).getName().replaceAll("[^0-9]", "");
		return 80 + (n.isEmpty() ? 0 : Integer.parseInt(n) % 10);
	}
	/** How long a pause / resume / stop waits for a save or load still running */
	private static final long STATE_WAIT_MS = 8000;

	/** the game screen of this process that owns the engine (a newer one takes it over) */
	private static MbFlycastActivity active;

	/** save / load / delete of states, one at a time, never during Flycast's pause / resume / stop */
	private final ExecutorService stateExec = Executors.newSingleThreadExecutor(r -> new Thread(r, "flycast-state"));

	private String gamePath, gameUri, gameId, title, homeDir;
	/** {"host"|"join", the other phone's address} when this start is a GGPO netplay game, or null */
	private String[] netplay;
	private app.emuvo.common.LanPair pairing;
	private android.net.nsd.NsdManager.RegistrationListener netNsd;
	private app.emuvo.common.LoadingScreen loading;
	private GameRef libraryGame;
	private RetroSettings settings;
	private MbFlycastView glView;
	private GamepadView pad;
	private ImageButton menuButton;
	private PauseMenu pauseMenu;

	/** the game has started running (Flycast's first resume event of this boot) */
	private boolean gameStarted;
	/** When the game started running (uptime ms): the loading screen goes after a while even without a frame. */
	private long gameStartedAt;
	/** the next boot does not load the resume point (Start over) */
	private boolean skipAutoLoad;
	/** Library chosen (or the game ended): the screen is about to close, no more saves */
	private boolean leaving;
	private boolean closing;
	/** who plays whom changed: the gamepads move to their new ports (one object, so onDestroy can take it back) */
	private final app.emuvo.common.PlayerPorts.Listener portsListener = (port, who, came) -> runOnUiThread(this::repad);
	/** a newer game screen of this process took the engine over */
	private boolean handedOver;
	private boolean openedControls;
	/** Flycast's own menus are open: Emuvo's pad is hidden (touches go to Flycast's menu) */
	private boolean padSuppressed;
	/** a physical gamepad is in use: Emuvo's pad is hidden until the screen is touched */
	private boolean padAutoHidden;
	private boolean firstFrameLogged;
	private long frameBase = -1;

	private static void log(String msg) {
		if (app.emuvo.common.BuildConfig.DEBUG) Log.d("MBTEST", msg);
	}

	// ------------------------------------------------------------------ start

	/**
	 * Writes key, value pairs into the [config] section of Flycast's emu.cfg (other sections and
	 * keys stay as they are).
	 */
	static void applySettings(File cfg, String[] kv) {
		applySection(cfg, "config", kv);
	}

	/** The same for another section of emu.cfg ("input": the controller ports). */
	static void applySection(File cfg, String section, String[] kv) {
		if (kv == null || kv.length < 2) return;
		java.util.LinkedHashMap<String, String> want = new java.util.LinkedHashMap<>();
		for (int i = 0; i + 1 < kv.length; i += 2) {
			if (kv[i] != null && kv[i + 1] != null && kv[i].matches("[A-Za-z0-9_.]+")) want.put(kv[i], kv[i + 1]);
		}
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (cfg.isFile()) {
			try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
					new java.io.FileInputStream(cfg), java.nio.charset.StandardCharsets.UTF_8))) {
				String l;
				while ((l = r.readLine()) != null) lines.add(l);
			} catch (java.io.IOException | RuntimeException e) {
				Log.w(TAG, "emu.cfg", e);
			}
		}
		java.util.List<String> out = new java.util.ArrayList<>();
		java.util.Set<String> done = new java.util.HashSet<>();
		boolean inConfig = false, sawConfig = false;
		for (String l : lines) {
			String t = l.trim();
			if (t.startsWith("[") && t.endsWith("]")) {
				if (inConfig) addMissing(out, want, done);
				inConfig = t.equalsIgnoreCase("[" + section + "]");
				sawConfig |= inConfig;
				out.add(l);
				continue;
			}
			int eq = t.indexOf('=');
			if (inConfig && eq > 0) {
				String k = t.substring(0, eq).trim();
				if (want.containsKey(k)) {
					out.add(k + " = " + want.get(k));
					done.add(k);
					continue;
				}
			}
			out.add(l);
		}
		if (inConfig) addMissing(out, want, done);
		if (!sawConfig) {
			out.add("[" + section + "]");
			addMissing(out, want, done);
		}
		try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(cfg),
				java.nio.charset.StandardCharsets.UTF_8)) {
			for (String l : out) w.write(l + "\n");
			log("dc engine settings " + want.size());
		} catch (java.io.IOException | RuntimeException e) {
			Log.w(TAG, "emu.cfg", e);
		}
	}

	private static void addMissing(java.util.List<String> out, java.util.Map<String, String> want,
								   java.util.Set<String> done) {
		for (java.util.Map.Entry<String, String> e : want.entrySet()) {
			if (done.add(e.getKey())) out.add(e.getKey() + " = " + e.getValue());
		}
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		Intent in = getIntent();
		gamePath = in.getStringExtra(GameExtras.GAME_PATH);
		gameUri = in.getStringExtra(GameExtras.GAME_URI);
		gameId = in.getStringExtra(GameExtras.GAME_ID);
		// (owner, 2026-12-13) a game without any picture gets one from its own screen (CoverSnap)
		app.emuvo.common.CoverSnap.schedule(this, gameId);
		title = in.getStringExtra(GameExtras.TITLE);
		// (Dev, 2026-12-20) NAOMI / NAOMI 2 / Atomiswave / System SP run here too: their own buttons and settings
		Platform given = Platform.byId(in.getStringExtra(GameExtras.PLATFORM));
		if (given != null && given.isFlycastArcade()) board = given;
		homeDir = in.getStringExtra(GameExtras.HOME_DIR);
		if (homeDir == null) homeDir = EngineDirs.flycastHome(this).getAbsolutePath();
		if (title == null && gamePath != null) title = new File(gamePath).getName();
		if (title == null) title = Platform.DREAMCAST.title;
		String game = gamePath != null ? gamePath : gameUri;
		boolean missing = game == null || (gamePath != null && !new File(gamePath).isFile());

		// what Flycast's Application does in its own app (home directory, preferences)
		MbBridge.attach(this, homeDir);
		// the Dreamcast settings chosen in Emuvo (Settings → Dreamcast, and the game's own),
		// into Flycast's emu.cfg before Flycast reads it in super.onCreate
		applySettings(new File(homeDir, "emu.cfg"), in.getStringArrayExtra(GameExtras.CORE_OPTIONS));
		// controller ports B-D always plugged in (standard controllers): players 2-4 — each gamepad of its own, the
		// second phone with the screen — can join during the game (Flycast makes its ports at the start; owner,
		// 2026-12-13: as many players as the console takes)
		applySection(new File(homeDir, "emu.cfg"), "input", new String[]{"device2", "0", "device3", "0", "device4", "0"});
		// (a screen Android made again keeps who plays whom; the second phone's gamepad stays where it is)
		// (owner, 2026-12-13 19:48: places can be given and swapped on Dreamcast too) every change of who plays whom
		// moves the gamepads to their new ports in Flycast
		app.emuvo.common.PlayerPorts.setMax(this, 4, savedInstanceState == null, portsListener);
		if (savedInstanceState == null) ownPads.clear();
		// (owner, 2026-12-13) as many places as this game itself has players (no games list for Dreamcast: the choice)
		app.emuvo.common.GamePlayers.apply(this, gameId, 4);
		// «Вдвоём по сети» (mode 5): Flycast's GGPO netplay for this start only (files/dc-netplay.txt,
		// written by chooseNet before the start over); every other start: off
		netplay = takeNetplay();
		// (owner, 2026-12-13) every phone talks to every other (MbPlayers / MbLocalPlayer / MbPeers, read by Emuvo's GGPO
		// patch), and each plays its share of the four ports (netplay and streaming together)
		boolean mesh = netplay != null && netplay.length >= 5;
		applySection(new File(homeDir, "emu.cfg"), "network", netplay == null
				? new String[]{"GGPO", "no", "ActAsServer", "no", "MbPlayers", "0"}
				: new String[]{"Enable", "no", "GGPO", "yes", "ActAsServer", netplay[0].equals("host") ? "yes" : "no",
				"server", netplay[1], "EnableUPnP", "no", "Stats", "no", "GGPOChat", "no",
				"MbPlayers", mesh ? netplay[2] : "0", "MbLocalPlayer", mesh ? netplay[3] : "-1", "MbPeers", mesh ? netplay[4] : ""});
		if (netplay != null) log("dc netplay: " + netplay[0] + " with " + netplay[1] + (mesh ? " (" + netplay[2] + " players, this phone player "
				+ (Integer.parseInt(netplay[3]) + 1) + ": " + netplay[4] + ")" : ""));
		if (mesh) {
			// this phone's extra ports (its gamepads and the phones watching it) as its local controllers 2, 3 — the GGPO
			// patch sends them after its own
			int mine = app.emuvo.common.PlayerPorts.netShare(Integer.parseInt(netplay[2]), 4, Integer.parseInt(netplay[3])).length;
			int[] extra = new int[Math.max(0, mine - 1)];
			for (int i = 0; i < extra.length; i++) extra[i] = i + 1;
			app.emuvo.common.PlayerPorts.setAllowed(extra);
			app.emuvo.common.PlayerPorts.setNet(Integer.parseInt(netplay[2]), 4, Integer.parseInt(netplay[3]), null);
		}
		// over the network every phone keeps the controllers the GGPO start gave it: no giving a place there
		if (netplay != null) app.emuvo.common.PlayerPorts.setSwappable(false);
		try {
			MbBridge.setStateName(gameId != null ? "mb-" + gameId.replaceAll("[^A-Za-z0-9_-]", "_") : "");
		} catch (Throwable t) {
			Log.w(TAG, "state name", t);
		}
		if (!missing) {
			// BaseGLActivity hands the data of an ACTION_VIEW intent to Flycast (JNIdc.setGameUri):
			// the game starts straight away, without Flycast's game list. Also after the process
			// was recreated (Flycast's state is gone then; the resume point brings the game back).
			setIntent(new Intent(in).setAction(Intent.ACTION_VIEW).setData(Uri.parse(game)));
		}
		requestWindowFeature(Window.FEATURE_NO_TITLE);
		super.onCreate(savedInstanceState);
		// Emuvo's loading screen until the first frame (no black screen while Flycast starts)
		if (savedInstanceState == null && !missing) {
			loading = app.emuvo.common.LoadingScreen.show(this, board, title, gameId);
		}
		registerFpTestReceiver();
		app.emuvo.common.ProcessRules.check(this);
		app.emuvo.common.DataChanged.watch(getApplication());
		log("dc engine activity create" + (gameUri != null ? " (folder)" : ""));

		// a game screen of this process is still there (left with Home, then another game was
		// started): Flycast has just switched to this game; the old screen only closes
		MbFlycastActivity prev = active;
		active = this;
		if (prev != null && prev != this && !prev.isFinishing()) {
			prev.handedOver = true;
			prev.leaving = true;
			log("dc engine handover");
			prev.finish();
		}

		loadSettings();
		buildViews();
		EngineMenu.applyOrientation(this, settings);
		hideFlycastPad();
		if (missing) {
			Log.w(TAG, "game file missing: " + game);
			MbNotice.toast(this, R.string.mb_flycast_game_missing, true);
			leaving = true;
			finish();
			return;
		}
		// «Играть» on a game with «Продолжить»: from the start, the resume point is not loaded
		if (savedInstanceState == null && app.emuvo.common.FreshStart.take(this, gameId)) skipAutoLoad = true;
		if (gameId != null) app.emuvo.common.PlayingMarker.set(this, gameId, true);
		// one Dreamcast game screen at a time: a launch waits until a closing one is gone
		EngineSession.FLYCAST.opened(this);
		statsWanted = true;
		handler.postDelayed(stats, 500);
	}

	private void buildViews() {
		FrameLayout root = new FrameLayout(this);
		root.setBackgroundColor(0xFF000000);
		glView = new MbFlycastView(this);
		root.addView(glView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

		pad = new GamepadView(this);
		// FEATURE-08: the chosen speeds and «»» (flycast-mb.patch), slow-down too
		pad.setHotkeys(app.emuvo.common.HotkeyCaps.of(app.emuvo.common.SpeedSupport.FLYCAST, app.emuvo.common.Platform.DREAMCAST)); // FEATURE-40
		pad.setPlusEnabled(app.emuvo.common.HotkeyCaps.plusOn(app.emuvo.common.SpeedSupport.FLYCAST)); // turbo / macros: this edition
		pad.setSpeedSupport(app.emuvo.common.SpeedSupport.fast(app.emuvo.common.SpeedSupport.FLYCAST), app.emuvo.common.SpeedSupport.slow(app.emuvo.common.SpeedSupport.FLYCAST));
		pad.setup(board, settings);
		pad.setListener(new GamepadView.Listener() {
			@Override
			public void onKey(int keyCode, boolean pressed) {
				if (keyCode == GamepadView.KEY_FAST_FORWARD) {
					onSpeed(pressed ? 200 : 100);
					return;
				}
				padKey(keyCode, pressed);
			}

			@Override
			public boolean onHotkey(int action, boolean down) {
				return hotkey(action, down);
			}

			@Override
			public void onSpeed(int percent) {
				// FEATURE-08: the chosen speed (flycast-mb.patch: emulated time paced at each VBlank, sound
				// off), SpeedSupport.MAX = as fast as it goes, 100 = Flycast's own sound-paced 1×
				try {
					MbBridge.setSpeed(percent);
				} catch (UnsatisfiedLinkError e) {
					try {
						MbBridge.setFastForward(percent != 100); // an engine library from before FEATURE-08
					} catch (Throwable t) {
						Log.w(TAG, "speed", t);
					}
				}
				log("dc engine speed " + percent);
			}

			@Override
			public void onStick(boolean right, float x, float y) {
				if (!right) InputDeviceManager.getInstance().virtualJoystick(x, y);
			}

			@Override
			public void onLayoutEdited() {
				saveSettings();
			}

			@Override
			public void onEditMode(boolean editing) {
				// the game stays paused while the button editor is open (doResume waits for its end)
				if (editing) doPause();
				else if (hasWindowFocus()) doResume();
			}
		});
		root.addView(pad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));

		// the ⋮ button at the top: Emuvo's menu without the Back key; only the button takes touches
		menuButton = new ImageButton(this);
		menuButton.setImageResource(R.drawable.ic_more);
		menuButton.setBackgroundResource(R.drawable.bg_mb_menu_button);
		menuButton.setContentDescription(getString(R.string.mb_menu));
		menuButton.setTag("mb_dc_menu");
		menuButton.setAlpha(0.8f);
		menuButton.setFocusable(false);
		menuButton.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d),
				Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		lp.topMargin = (int) (6 * d);
		root.addView(menuButton, lp);
		setContentView(root);
		// (owner 2026-12-19 21:32 «Бәріне қос») the game's picture on the TV (HDMI, Miracast) with «Игра на весь экран телевизора»
		app.emuvo.common.SecondScreen.Host.attachSoon(this, () -> glView, "dc", h -> tvHost = h);
		applyPadVisibility();
		perf = app.emuvo.common.PerfOverlay.attach(this, () -> {
			try {
				long[] s = MbBridge.stats();
				return s != null && s.length > 0 ? s[0] : -1;
			} catch (Throwable t) {
				return -1;
			}
		});
	}

	@androidx.annotation.Nullable private app.emuvo.common.PerfOverlay perf;

	/** Flycast's own on-screen gamepad (drawn by the engine) stays hidden: Emuvo's pad is used. */
	private static void hideFlycastPad() {
		try {
			VGamepad.hide();
		} catch (Throwable t) {
			Log.w(TAG, "vgamepad", t);
		}
	}

	// ------------------------------------------------------------------ Flycast's surface and life cycle

	@Override
	protected void doPause() {
		awaitStateOps();
		if (glView != null) glView.pause();
	}

	@Override
	protected void doResume() {
		// leaving: the game stays stopped until onDestroy stops it for good
		if (leaving || closing) return;
		// the button editor is open: the game starts again when it closes
		if (pad != null && pad.isEditMode()) return;
		awaitStateOps();
		if (glView != null) glView.resume();
	}

	@Override
	public boolean isSurfaceReady() {
		return glView != null && glView.isSurfaceReady();
	}

	/** Called by Flycast's native code (any thread): the emulation started (true) or stopped. */
	@Override
	public void onGameStateChange(boolean started) {
		super.onGameStateChange(started);
		if (started) handler.post(this::onEmulationStarted);
	}

	private void onEmulationStarted() {
		hideFlycastPad();
		if (gameStarted || closing) return;
		gameStarted = true;
		gameStartedAt = SystemClock.uptimeMillis();
		try {
			frameBase = MbBridge.stats()[0];
		} catch (Throwable t) {
			frameBase = 0;
		}
		log("dc engine game " + safeGameId());
		boolean skip = skipAutoLoad;
		skipAutoLoad = false;
		if (!skip) autoLoad();
	}

	/** Called by Flycast's native code: its own on-screen gamepad editor (Flycast's settings). */
	public void setVGamepadEditMode(boolean editing) {
		handler.post(() -> {
			if (glView != null) glView.setVGamepadEditMode(editing);
		});
	}

	/** Called by Flycast's native code: a text field of Flycast's menus wants the keyboard. */
	public void showScreenKeyboard(boolean show) {
		// Flycast's menus are used without text input inside Emuvo
		Log.i(TAG, "screen keyboard " + show + " (not offered)");
	}

	/**
	 * Called by Flycast's native code when it wants to quit (dc_exit). Flycast would close the
	 * whole task, Emuvo's library with it: only this screen closes.
	 */
	@Override
	public void finishAffinity() {
		handler.post(() -> {
			leaving = true;
			finish();
		});
	}

	// ------------------------------------------------------------------ states

	/** Waits (main thread, bounded) until no save / load runs: Flycast's pause and resume come after. */
	private void awaitStateOps() {
		if (stateExec.isShutdown()) return;
		try {
			stateExec.submit(() -> {
			}).get(STATE_WAIT_MS, TimeUnit.MILLISECONDS);
		} catch (Exception e) {
			Log.w(TAG, "state thread busy", e);
		}
	}

	private void runState(Runnable r) {
		if (stateExec.isShutdown()) return;
		try {
			stateExec.execute(() -> {
				try {
					r.run();
				} catch (Throwable t) {
					Log.e(TAG, "state", t);
				}
			});
		} catch (RuntimeException e) {
			Log.w(TAG, "state", e);
		}
	}

	/** The resume point of the last session (written on leaving and on onPause) is loaded at start. */
	private void autoLoad() {
		runState(() -> {
			if (MbBridge.stateDate(AUTO_SLOT) <= 0) return;
			app.emuvo.common.LoadingScreen l = loading;
			if (l != null) l.saveStep(); // «Сохранение»: the resume point is really being read
			boolean ok = MbBridge.loadState(AUTO_SLOT);
			log("dc engine resume " + ok);
			handler.post(() -> {
				if (!isFinishing()) app.emuvo.common.MbNotice.show(MbFlycastActivity.this, ok ? R.string.mb_resumed : R.string.mb_state_failed);
			});
		});
	}

	private void autoSave(String why) {
		if (!gameStarted || handedOver) return;
		runState(() -> {
			long t = SystemClock.uptimeMillis();
			boolean ok = MbBridge.saveState(AUTO_SLOT);
			log("dc engine autosave " + why + " " + ok + " " + (SystemClock.uptimeMillis() - t) + " ms");
		});
	}

	/** Save or load: Flycast's slots 1-3, each shown with its date or as empty. */
	private void chooseSlot(boolean save) {
		// (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html) one «Сохранение» window: every slot with its time,
		// «Сохранить» and «Загрузить» (was a window to save and another to load)
		if (isFinishing() || leaving) return;
		app.emuvo.common.PauseMenu.openSlots(this, slots());
	}

	/** This game's save slots for the pause menu's «Сохранение» (slots counted from 1; the slot files of Flycast). */
	private app.emuvo.common.PauseMenu.Slots slots() {
		return new app.emuvo.common.PauseMenu.Slots() {
			@Override
			public int count() {
				return SLOTS;
			}

			@Override
			public java.io.File file(int slot) {
				return slotFile(slot);
			}

			@Override
			public void save(int slot) {
				slotChosen(true, slot - 1);
			}

			@Override
			public void load(int slot) {
				slotChosen(false, slot - 1);
			}
		};
	}

	/** A slot's «Сохранить» / «Загрузить» ({@code which} from 0): the engine's guards and questions as before. */
	private void slotChosen(boolean save, int which) {
		java.io.File sf = slotFile(which + 1);
		boolean had = sf != null && sf.exists();
		if (save) {
			// FEATURE-73 / FEATURE-71: a locked slot is refused, a used one copied for Undo first
			app.emuvo.common.SaveGuard.beforeSave(this, gameId, which + 1, sf,
					() -> slotNow(true, which, had), () -> chooseSlot(true));
		} else {
			slotNow(false, which, had);
		}
	}

	/** Debug test (tools/ci/save-protect-test.sh): the menu's paths without the questions. */
	private android.content.BroadcastReceiver fpTestReceiver;

	private void registerFpTestReceiver() {
		if (!app.emuvo.common.BuildConfig.DEBUG) return;
		fpTestReceiver = new android.content.BroadcastReceiver() {
			@Override
			public void onReceive(android.content.Context c, android.content.Intent i) {
				String cmd = i.getStringExtra("cmd");
				int slot = i.getIntExtra("slot", 1);
				if (cmd == null) return;
				log("fp test " + cmd + " " + slot);
				switch (cmd) {
					case "save":
						new Thread(() -> {
							java.io.File f = slotFile(slot);
							java.io.File g = f != null ? f : new java.io.File("/nonexistent");
							app.emuvo.common.SaveVault.enforceLock(MbFlycastActivity.this, gameId, slot, g);
							app.emuvo.common.SaveVault.Result r = app.emuvo.common.SaveVault.beforeOverwrite(MbFlycastActivity.this, gameId, slot, g);
							log("test slot save " + slot + " guard " + r);
							if (r == app.emuvo.common.SaveVault.Result.OK || r == app.emuvo.common.SaveVault.Result.NOTHING) runOnUiThread(() -> slotNowTest(true, slot - 1));
						}).start();
						break;
					case "load": runOnUiThread(() -> slotNowTest(false, slot - 1)); break;
					case "undosave":
						new Thread(() -> log("test slot undosave " + slot + " "
								+ app.emuvo.common.SaveVault.undoSave(MbFlycastActivity.this, gameId, slot, slotFile(slot)))).start();
						break;
					case "undoload":
						undoLoad(ok -> {
							boolean all = ok && app.emuvo.common.SaveVault.restoreBeforeLoad(MbFlycastActivity.this, gameId);
							log("test slot undoload " + all);
						});
						break;
					case "speed": { int pc = i.getIntExtra("percent", 100); runOnUiThread(() -> { if (pad != null) pad.speedForTest(pc); }); break; }
					case "rate": { long ms = -1; try { ms = MbBridge.emulatedMillis(); } catch (Throwable ignored) { } log("dc rate emulated ms " + ms); break; }
					case "menu": runOnUiThread(() -> showMenu()); break;
					default:
				}
			}
		};
		app.emuvo.common.PlatformUi.registerExported(this, fpTestReceiver, new android.content.IntentFilter("app.emuvo.test.FLYCAST"));
	}

	private void unregisterFpTestReceiver() {
		if (fpTestReceiver == null) return;
		try {
			unregisterReceiver(fpTestReceiver);
		} catch (RuntimeException ignored) {
		}
		fpTestReceiver = null;
	}

	/** Flycast's slot of the Undo Load restore point (FEATURE-71), not one of the menu's three */
	private static final int UNDO_SLOT = 98;
	private static final String ENGINE_ID = "flycast";
	/** this screen's start: an Undo Load line is offered for loads made on it (FEATURE-71) */
	private final long screenStart = System.currentTimeMillis();

	/** A slot's state file: &lt;home&gt;/data/mb-&lt;library id&gt;_&lt;slot&gt;.state (setStateName). */
	private File slotFile(int slot) {
		if (gameId == null || homeDir == null) return null;
		return new File(homeDir, "data/mb-" + gameId.replaceAll("[^A-Za-z0-9_-]", "_") + "_" + slot + ".state");
	}

	/** Undo Load (FEATURE-71): Flycast loads the restore point slot. */
	private void undoLoad(app.emuvo.common.SaveGuard.Done done) {
		runState(() -> {
			boolean ok = MbBridge.stateDate(UNDO_SLOT) > 0 && MbBridge.loadState(UNDO_SLOT);
			log("dc engine undo load " + ok);
			done.done(ok);
		});
	}

	/** Debug test: as the menu, the question answered. */
	private void slotNowTest(boolean save, int which) {
		java.io.File f = slotFile(which + 1);
		boolean was = app.emuvo.common.Prefs.of(this).getBoolean(app.emuvo.common.StateConfirm.PREF, false);
		app.emuvo.common.Prefs.of(this).edit().putBoolean(app.emuvo.common.StateConfirm.PREF, true).commit();
		slotNow(save, which, f != null && f.isFile());
		app.emuvo.common.Prefs.of(this).edit().putBoolean(app.emuvo.common.StateConfirm.PREF, was).commit();
	}

	/** Saves into / loads from a menu slot (0-based) after the questions. */
	private void slotNow(boolean save, int which, boolean used) {
					app.emuvo.common.StateConfirm.run(this, save, used, which + 1, () -> {
						int slot = which + 1;
						if (save) {
							runState(() -> {
								boolean ok = !app.emuvo.common.SaveVault.isLocked(this, slotFile(slot)) && MbBridge.saveState(slot);
								app.emuvo.common.SaveGuard.saved(this, gameId, slot, slotFile(slot), ENGINE_ID, ok);
								log("dc engine state save slot " + slot + " " + ok);
								handler.post(() -> app.emuvo.common.MbNotice.show(MbFlycastActivity.this, ok ? R.string.mb_state_saved
										: R.string.mb_flycast_state_save_failed));
								if (ok) savesChanged();
							});
						} else if (!used) {
							app.emuvo.common.MbNotice.show(MbFlycastActivity.this, R.string.mb_flycast_no_state);
						} else {
							runState(() -> {
								// FEATURE-71: the session as it is now into the restore point slot first
								boolean point = gameId != null && MbBridge.saveState(UNDO_SLOT)
										&& app.emuvo.common.SaveVault.noteBeforeLoad(this, gameId, slot, "engine-slot-" + UNDO_SLOT);
								log("dc engine restore point " + point);
								boolean ok = MbBridge.loadState(slot);
								log("dc engine state load slot " + slot + " " + ok);
								if (!ok) handler.post(() -> app.emuvo.common.MbNotice.show(MbFlycastActivity.this, R.string.mb_state_failed));
							});
						}
					});
	}

	// ------------------------------------------------------------------ Emuvo's pad

	private void loadSettings() {
		settings = null;
		try {
			if (gameId != null) libraryGame = new GameRef(gameId, title);
			if (libraryGame != null) {
				settings = RetroSettings.load(libraryGame.settingsFile(this), board);
			}
		} catch (Exception e) {
			Log.w(TAG, "settings", e);
		}
		if (settings == null) {
			settings = new RetroSettings();
			settings.orientation = RetroSettings.ORIENTATION_LANDSCAPE;
		}
		app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
	}

	private void saveSettings() {
		if (libraryGame == null || settings == null) return;
		try {
			settings.save(libraryGame.settingsFile(this));
		} catch (Exception e) {
			Log.w(TAG, "settings", e);
		}
	}

	private void applyPadVisibility() {
		if (pad == null) return;
		boolean show = settings.padVisible && !padSuppressed && !padAutoHidden;
		if (!show && pad.getVisibility() == View.VISIBLE) releasePad();
		pad.setVisibility(show ? View.VISIBLE : View.GONE);
	}

	/**
	 * Flycast's virtual gamepad control for a key of GamepadView's Dreamcast layout (which sends
	 * RetroPad key codes: Y=BUTTON_X, B=BUTTON_A, A=BUTTON_B, X=BUTTON_Y, L=L2, R=R2), or -1.
	 * Values: vgamepad::ControlId of Flycast's core/ui/vgamepad.h (Left 0, Up 1, Right 2, Down 3,
	 * X 4, Y 5, B 6, A 7, Start 8, LeftTrigger 9, RightTrigger 10).
	 */
	/** the board this screen runs: the Dreamcast, or (Dev) one of the arcade boards on Flycast */
	private Platform board = Platform.DREAMCAST;

	static int controlFor(int keyCode) {
		switch (keyCode) {
			// (Dev, 2026-12-20) the arcade boards' buttons 5 and 6 (Flycast's virtual pad: Btn4 → DC Y, Btn5 → DC Z)
			case KeyEvent.KEYCODE_BUTTON_L1: return 14;
			case KeyEvent.KEYCODE_BUTTON_R1: return 15;
			case KeyEvent.KEYCODE_DPAD_LEFT: return 0;
			case KeyEvent.KEYCODE_DPAD_UP: return 1;
			case KeyEvent.KEYCODE_DPAD_RIGHT: return 2;
			case KeyEvent.KEYCODE_DPAD_DOWN: return 3;
			case KeyEvent.KEYCODE_BUTTON_Y: return 4; // X
			case KeyEvent.KEYCODE_BUTTON_X: return 5; // Y
			case KeyEvent.KEYCODE_BUTTON_A: return 6; // B
			case KeyEvent.KEYCODE_BUTTON_B: return 7; // A
			case KeyEvent.KEYCODE_BUTTON_START: return 8;
			case KeyEvent.KEYCODE_BUTTON_L2: return 9;
			case KeyEvent.KEYCODE_BUTTON_R2: return 10;
			default: return -1;
		}
	}

	private void padKey(int keyCode, boolean pressed) {
		int control = controlFor(keyCode);
		if (control < 0) return;
		try {
			InputDeviceManager.getInstance().virtualButtonInput(control, pressed);
		} catch (Throwable t) {
			Log.w(TAG, "input", t);
		}
	}

	private void releasePad() {
		if (pad != null) pad.releaseAll();
		try {
			InputDeviceManager.getInstance().virtualReleaseAll();
		} catch (Throwable t) {
			Log.w(TAG, "input", t);
		}
	}

	// ------------------------------------------------------------------ keys and touches

	/** Keys that open Emuvo's menu (Flycast would open its own menu). */
	private static boolean isMenuKey(KeyEvent e) {
		switch (e.getKeyCode()) {
			case KeyEvent.KEYCODE_BACK:
			case KeyEvent.KEYCODE_MENU:
			case KeyEvent.KEYCODE_ESCAPE:
			case KeyEvent.KEYCODE_BUTTON_MODE:
				return true;
			default:
				return false;
		}
	}

	private GamepadBindings.Resolver specialKeys;

	/** An engine key event past Emuvo's own handling (turbo / macro presses, FEATURE PACK 02). */
	private boolean superKey(KeyEvent e) {
		return super.dispatchKeyEvent(e);
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		e = app.emuvo.common.PadFix.fix(e); // a Sony pad with the wrong key layout (PadFix)
		boolean mouse = (e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
		if (!mouse && isMenuKey(e)) {
			if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) onMenuKey();
			return true;
		}
		if (GamepadBindings.isGamepadEvent(e)) portForPad(e.getDevice());
		if (e.getAction() == KeyEvent.ACTION_DOWN && GamepadBindings.isGamepadEvent(e) && !padAutoHidden) {
			padAutoHidden = true;
			applyPadVisibility();
			log("dc pad hidden: gamepad in use");
		}
		// a gamepad button assigned to 2× or the ⋮ menu (Controls → set up the gamepad); the engine's
		// own mapping gets everything else
		if (pad != null && GamepadBindings.isGamepadEvent(e) && e.getRepeatCount() == 0
				&& (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP)) {
			if (specialKeys == null) specialKeys = new GamepadBindings.Resolver(this, app.emuvo.common.Platform.DREAMCAST, null);
			Integer t = specialKeys.assigned(e.getDevice(), e.getKeyCode());
			// FEATURE PACK 02: turbo, macros and hotkeys of the button too — the engine gets their presses as this
			// gamepad's key events (its own mapping, as a real press)
			final KeyEvent src = e;
			if (pad.gamepadSpecial(t != null ? t : e.getKeyCode(), e.getAction() == KeyEvent.ACTION_DOWN, (k, d) -> superKey(new KeyEvent(src.getDownTime(),
					android.os.SystemClock.uptimeMillis(), d ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, GamepadBindings.enginePress(t, k), 0, src.getMetaState(), src.getDeviceId(), 0, 0, src.getSource())))) return true;
		}
		// (CTRL2-002) a button the player gave another action to: the engine gets the button that does it there
		if (specialKeys != null && GamepadBindings.isGamepadEvent(e)) {
			e = GamepadBindings.engineKey(specialKeys, e);
			if (e == null) return true; // set to do nothing
		}
		// everything else: Flycast's controller and keyboard input (BaseGLActivity.onKeyDown/Up)
		return super.dispatchKeyEvent(e);
	}

	@Override
	public boolean dispatchTouchEvent(MotionEvent ev) {
		if (padAutoHidden && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
			padAutoHidden = false;
			applyPadVisibility();
		}
		return super.dispatchTouchEvent(ev);
	}

	/** Back with Android 13's back callback (BaseGLActivity registers it) or the key. */
	@Override
	protected void onBackKey() {
		onMenuKey();
	}

	@Override
	@SuppressWarnings("deprecation")
	public void onBackPressed() {
		onMenuKey();
	}

	private void onMenuKey() {
		if (pad != null && pad.isEditMode()) {
			pad.setEditMode(false);
			saveSettings();
			return;
		}
		if (flycastBrowser()) {
			// Flycast's game list: the game did not start (Flycast shows why) or was closed there
			leaving = true;
			finish();
			return;
		}
		showMenu();
	}

	private static boolean flycastMenuOpen() {
		try {
			return JNIdc.guiIsOpen();
		} catch (Throwable t) {
			return false;
		}
	}

	private static boolean flycastBrowser() {
		try {
			return JNIdc.guiIsContentBrowser();
		} catch (Throwable t) {
			return false;
		}
	}

	// ------------------------------------------------------------------ pause menu

	private void showMenu() {
		if (closing || leaving || isFinishing()) return;
		if (pauseMenu != null && pauseMenu.isShowing()) return;
		boolean running = gameStarted && !flycastBrowser();
		String notYet = running ? null : getString(app.emuvo.common.R.string.mb_playeng_not_started);
		if (netplay != null) notYet = getString(app.emuvo.common.R.string.mb_net_no_states);
		PauseMenu m = new PauseMenu(this, title, board.title);
		m.primary("▶", R.string.mb_pause_continue, null, null);
		// one «Сохранение» for saving and loading (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html)
		m.saves(notYet, slots());
		m.primary("🎮", R.string.mb_pause_controls, null, this::openControls);
		m.primary("⌂", R.string.mb_pause_library, null, this::exitToLibrary);
		// both phones with the game (mode 5): Flycast's GGPO netplay
		m.player("\uD83C\uDF10", getString(netplay != null ? app.emuvo.common.R.string.mb_net_corner_on
				: app.emuvo.common.R.string.mb_net_corner), getString(app.emuvo.common.R.string.mb_net_corner_note), this::chooseNet);
		// the second phone with the screen plays as player 2 (mode 3)
		app.emuvo.common.ScreenShare.addCorner(m, this, MbFlycastStream.class, Platform.DREAMCAST, title, null, guestInput);
		// «Телефон как геймпад» (owner, 2026-12-13): another phone plays from a page in its browser (QR code), the next
		// free player
		m.player("\uD83D\uDCF1", getString(app.emuvo.common.R.string.mb_phone_connect),
				getString(app.emuvo.common.R.string.mb_phone_connect_note), () -> app.emuvo.common.PhonePads.show(this, title, pad, guestInput));
		// (owner, 2026-12-13 18:01) the number of places: «−» / «+» / «Авто» beside «Кто играет» in «Игроки»
		m.playersCount(gameId, 4);
		// FEATURE-71: Undo save / Undo load, only while they can be used
		if (notYet == null) app.emuvo.common.SaveGuard.addUndo(m, this, gameId, this::slotFile, screenStart, this::undoLoad, null);
		// (Flycast's own menu is not offered: Emuvo's menu only, the owner's choice)
		EngineMenu.addCommonItems(m, this, pad, settings, this::saveSettings,
				running ? this::startOver : null,
				"Game: " + title + " · Dreamcast · Flycast engine · " + safeGameId()
						+ (running ? " · running" : " · not started yet"),
				() -> {
					padAutoHidden = false;
					applyPadVisibility();
				},
				// Settings: this game's settings, read again when back (as after Controls)
				() -> {
					if (EngineMenu.openGameSettings(this, gameId)) openedControls = true;
				}, Platform.DREAMCAST, "flycast");
		// no pause / resume calls here: Flycast stops the game itself while the menu has the
		// window's focus, and starts it again when the focus is back (Flycast settings then open
		// from onWindowFocusChanged)
		// MASTER-02-F01: after a window or screen opened from the menu, the menu again (still paused)
		m.reopenWith(this::showMenu, () -> pad == null || !pad.isEditMode());
		pauseMenu = m;
		releasePad();
		m.show(); // logs "pause menu <title>" (MBTEST, debug builds)
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		if (hasFocus && pauseMenu != null && pauseMenu.isHeld() && !pauseMenu.isShowing() && !leaving && !isFinishing()) {
			// MASTER-02-F01: a window opened from the pause menu closed (or the player came back
			// from its screen): the menu comes back by itself, so Flycast is not told the focus is
			// back — it would start the game for the moment until the menu covers it again
			return;
		}
		// Flycast pauses / resumes the emulation here (BaseGLActivity)
		super.onWindowFocusChanged(hasFocus);
		if (!hasFocus) releasePad();
	}


	// ------------------------------------------------------------------ Flycast's messages
	// (tools/cores/flycast/flycast-mb-ui.patch: inside Emuvo Flycast draws none of its own
	// screens and hands its errors and notices to these methods, called from its native threads)

	private volatile boolean errorShown;

	/** Flycast asks whether Emuvo hosts it (then it draws no screen of its own). */
	@androidx.annotation.Keep
	public boolean mbFlycastEmbedded(String unused) {
		return true;
	}

	/**
	 * An error of Flycast (it would have shown "Flycast has stopped" with the file's path): Emuvo's
	 * dialog in its own words, then back to the library. Flycast's text only goes to the log.
	 */
	@androidx.annotation.Keep
	public boolean mbFlycastError(String what) {
		if (loading != null) loading.hide();
		log("dc engine flycast error " + (what != null ? what.replace('\n', ' ') : ""));
		int text = errorText(what);
		runOnUiThread(() -> {
			if (isFinishing() || isDestroyed() || errorShown) return;
			errorShown = true;
			app.emuvo.common.MbNotice.alert(this, getString(R.string.mb_flycast_error_title),
					getString(text), false, ok -> {
						leaving = true;
						finish();
					});
		});
		return true;
	}

	/** Flycast's on-screen notices: not drawn over the game; the log keeps them (debug builds). */
	@androidx.annotation.Keep
	public boolean mbFlycastNotice(String message) {
		log("dc engine flycast notice " + message);
		return true;
	}

	/** Flycast's own alert (start of its renderer failed): Emuvo's dialog too. */
	@Override
	public void showAlertDialog(String message) {
		mbFlycastError(message);
	}

	private static int errorText(String what) {
		String t = what == null ? "" : what.toLowerCase(Locale.ROOT);
		if (t.contains("bios") || t.contains("flash rom") || t.contains("dc_boot")) return R.string.mb_flycast_error_bios;
		if (t.contains("invalid") || t.contains("unknown disc") || t.contains("unsupported") || t.contains("can't open")
				|| t.contains("cannot open") || t.contains("not found") || t.contains("corrupt") || t.contains(".cdi")
				|| t.contains(".gdi") || t.contains(".chd") || t.contains("disc") || t.contains("track")) {
			return R.string.mb_flycast_error_disc;
		}
		return R.string.mb_flycast_error_other;
	}

	private void openControls() {
		EngineMenu.openControls(this, gameId);
		openedControls = true;
	}

	/**
	 * Start over = switching the console off and on: Flycast loads the game again in this screen
	 * (as when it is given a game while one runs). VMU saves are kept; the resume point is dropped.
	 */
	private void startOver() {
		if (leaving || closing) return;
		if (app.emuvo.common.GameSwitcher.startOver(this, gameId, this::exitToLibrary)) return;
		releasePad();
		String game = gamePath != null ? gamePath : gameUri;
		if (game == null) return;
		runState(() -> {
			MbBridge.deleteState(AUTO_SLOT);
			handler.post(() -> {
				if (leaving || closing) return;
				gameStarted = false;
				firstFrameLogged = false;
				skipAutoLoad = true;
				log("dc engine start over");
				JNIdc.setGameUri(game);
			});
		});
	}

	// ------------------------------------------------------------------ leaving

	/** Library: the resume point is written, then the screen closes (Flycast stops the game in onDestroy). */
	private void exitToLibrary() {
		if (leaving || closing) return;
		leaving = true;
		releasePad();
		log("dc engine stop");
		autoSave("leave");
		runState(() -> handler.post(this::finish));
	}

	@Override
	public void finish() {
		if (!closing) {
			closing = true;
			leaving = true;
			log("dc engine finish");
			if (active == this) EngineSession.FLYCAST.closing(this);
			// started on its own (shortcut, test, a killed library): open the library under it
			if (isTaskRoot() && !handedOver) {
				try {
					AppScreens.openLibrary(this);
				} catch (Exception e) {
					Log.w(TAG, "library", e);
				}
			}
		}
		super.finish();
	}

	/** «Пульт ТВ»: the paired phone's gamepad is set up once per screen */
	private boolean remoteAttached;

	@Override
	protected void onResume() {
		super.onResume();
		// Settings → the console → Graphics → «Формат экрана: С заполнением» (EngineFill)
		app.emuvo.common.EngineFill.attach(this, app.emuvo.common.Platform.DREAMCAST);
		// portrait: the picture right below the see-through strip under the camera (owner 2026-12-16)
		app.emuvo.common.PortraitStrip.attach(this, app.emuvo.common.Platform.DREAMCAST);
		// «Пульт ТВ» (owner 2026-12-16): on a TV with a paired phone, its gamepad of this console opens by itself
		if (!remoteAttached && pad != null) {
			remoteAttached = true;
			app.emuvo.common.RemoteLink.attach(this, app.emuvo.common.Platform.DREAMCAST, title, ids -> app.emuvo.common.PhonePads.startQuiet(this, title, pad, guestInput, ids));
		}
		EngineMenu.applyOrientation(this, settings);
		if (openedControls && pad != null) {
			// the button layout, size and opacity may have changed in the controls screen
			openedControls = false;
			specialKeys = null; // (CTRL2-001) the gamepad's assignments may have changed there
			// a setting read at the game's start changed there: «Restart now?» (owner, 2026-11-28)
			app.emuvo.common.RestartRequest.askIfNeeded(this, gameId, this::exitToLibrary);
			loadSettings();
			pad.setup(board, settings);
			pad.refreshLayout();
			applyPadVisibility();
		}
	}

	@Override
	protected void onPause() {
		releasePad();
		// the resume point, in case the app is not come back to (written before Flycast pauses)
		if (!leaving && !closing) autoSave("pause");
		super.onPause();
		if (!isFinishing()) savesChanged();
	}

	/** The Emuvo folder takes Flycast's VMU files and save states again. */
	private void savesChanged() {
		try {
			app.emuvo.common.DataChanged.notify(getApplicationContext(), "dc");
		} catch (RuntimeException e) {
			Log.w(TAG, "storage", e);
		}
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		super.onActivityResult(requestCode, resultCode, data);
		app.emuvo.common.ScreenShare.onResult(this, requestCode, resultCode, data,
				app.emuvo.common.ScreenShare.pictureIn(getWindow().getDecorView()));
	}

	// ------------------------------------------------------------------ the second phone with the screen

	// ------------------------------------------------------------------ both phones with the game (GGPO)

	private static final int PAIR_PORT = 19720;
	private static final String NET_SERVICE = "_emuvo-dc._tcp.";

	private File netplayFile() {
		return new File(getFilesDir(), "dc-netplay.txt");
	}

	/** the netplay choice for this start (and gone after it) */
	private String[] takeNetplay() {
		File f = netplayFile();
		if (!f.isFile()) return null;
		try {
			String t = app.emuvo.common.LanPair.readText(f);
			if (t == null) return null;
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			String[] p = t.split(" ", -1);
			String id = gameId == null ? "" : gameId;
			// "ROLE ADDRESS GAME" (two phones) or "ROLE ADDRESS PLAYERS ME ADDRESSES GAME" (more)
			if (p.length == 3 && p[2].equals(id)) return new String[]{p[0], p[1]};
			if (p.length == 6 && p[5].equals(id)) return new String[]{p[0], p[1], p[2], p[3], p[4]};
		} catch (Exception e) {
			Log.w(TAG, "netplay file", e);
		}
		return null;
	}

	private static String nick() {
		String m = android.os.Build.MODEL;
		return m == null ? "Emuvo" : m;
	}

	private void chooseNet() {
		if (netplay != null) {
			// (owner, 2026-12-13 18:17) the window of the mockup: how it goes and «Выйти» on the left, how it works on the right
			app.emuvo.common.NetWindow.show(this, title, getString(netplay[0].equals("host") ? app.emuvo.common.R.string.mb_net_on_host : app.emuvo.common.R.string.mb_net_on_guest), false, null, null, this::exitToLibrary);
			return;
		}
		app.emuvo.common.NetWindow.show(this, title, null, false, this::hostNet, () -> app.emuvo.common.LanGames.find(this, NET_SERVICE, PAIR_PORT, app.emuvo.common.R.string.mb_net_found, this::joinNet), null);
	}


	/** the gathering of the phones runs (Cancel / leaving stops it) */
	private volatile boolean lobbyOn;

	private final app.emuvo.common.NetLobby.Events lobbyEvents = new app.emuvo.common.NetLobby.Events() {
		@Override
		public void onJoined(String peer, int players) {
			log("dc netplay: " + peer + " came (" + players + " players)");
			runOnUiThread(() -> MbNotice.show(MbFlycastActivity.this, getString(app.emuvo.common.R.string.mb_net_connected, peer)));
		}

		@Override
		public void onOtherFile() {
			runOnUiThread(() -> MbNotice.show(MbFlycastActivity.this, getString(app.emuvo.common.R.string.mb_net_other_file)));
		}

		@Override
		public boolean leaving() {
			return !lobbyOn || isFinishing();
		}
	};

	/**
	 * (owner, 2026-12-13: as many phones as the game has players) the host waits for up to three more phones with the
	 * same game file — all four, or a while after the last one came — then every phone starts the game with GGPO
	 */
	private void hostNet() {
		stopPairing();
		String key = app.emuvo.common.LanPair.fileKey(this, gamePath != null ? gamePath : gameUri);
		android.app.AlertDialog wait = app.emuvo.common.NetDialogs.show(app.emuvo.common.NetDialogs.builder(this)
				.setTitle(app.emuvo.common.R.string.mb_net_corner)
				.setMessage(getString(app.emuvo.common.R.string.mb_net_how_engine, app.emuvo.common.LanGames.localAddress()))
				.setNegativeButton(android.R.string.cancel, (d, w) -> stopPairing()));
		netNsd = app.emuvo.common.LanGames.register(this, NET_SERVICE, title, PAIR_PORT);
		lobbyOn = true;
		log("dc netplay: hosting " + title);
		new Thread(() -> {
			app.emuvo.common.NetLobby.Result r = null;
			try {
				r = app.emuvo.common.NetLobby.host(PAIR_PORT, "EMUVO-DC", key, 4, lobbyEvents);
			} catch (java.io.IOException e) {
				log("dc netplay: " + e);
			}
			final app.emuvo.common.NetLobby.Result res = r;
			closeLobby(res);
			runOnUiThread(() -> {
				wait.dismiss();
				boolean cancelled = !lobbyOn;
				stopPairing();
				if (res == null) {
					if (!cancelled) MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_failed));
					return;
				}
				startNetGame("host", res, android.text.TextUtils.join(", ", res.peers));
			});
		}, "dc-lobby").start();
	}

	private void joinNet(String host, int port) {
		stopPairing();
		MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connecting));
		String key = app.emuvo.common.LanPair.fileKey(this, gamePath != null ? gamePath : gameUri);
		lobbyOn = true;
		new Thread(() -> {
			app.emuvo.common.NetLobby.Result r = null;
			boolean failed = false;
			try {
				r = app.emuvo.common.NetLobby.join(host, port, "EMUVO-DC", key, lobbyEvents);
			} catch (java.io.IOException | InterruptedException | NumberFormatException e) {
				log("dc netplay: " + e);
				failed = true;
			}
			final app.emuvo.common.NetLobby.Result res = r;
			final boolean bad = failed;
			closeLobby(res);
			runOnUiThread(() -> {
				boolean cancelled = !lobbyOn;
				stopPairing();
				if (res == null) {
					if (bad && !cancelled) MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_failed));
					return;
				}
				startNetGame("join", res, host);
			});
		}, "dc-lobby").start();
	}

	/** the gathering's sockets: GGPO talks over its own (UDP) once the game starts */
	private static void closeLobby(app.emuvo.common.NetLobby.Result r) {
		if (r == null) return;
		for (java.net.Socket s : r.sockets) {
			try {
				s.close();
			} catch (java.io.IOException ignored) {
			}
		}
	}

	private void stopPairing() {
		lobbyOn = false;
		if (pairing != null) pairing.close();
		pairing = null;
		app.emuvo.common.LanGames.unregister(this, netNsd);
		netNsd = null;
	}

	/** every phone starts the game from the beginning with GGPO (the same start on all) */
	private void startNetGame(String role, app.emuvo.common.NetLobby.Result r, String name) {
		// the other phone's address for Flycast's own settings (the guest's for the host, the host's for a guest)
		String address = "host".equals(role) ? r.addresses[1] : r.addresses[0];
		// (each phone's player and every address, two phones too: each plays its share of the four ports)
		String line = role + " " + address + " " + r.players + " " + r.localPort + " " + android.text.TextUtils.join(",", r.addresses);
		log("dc netplay: " + role + " of " + r.players + " players, this phone player " + (r.localPort + 1) + " (" + name + ")");
		MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connected, name));
		try (java.io.FileOutputStream out = new java.io.FileOutputStream(netplayFile())) {
			out.write((line + " " + (gameId == null ? "" : gameId)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		} catch (java.io.IOException e) {
			Log.w(TAG, "netplay file", e);
			return;
		}
		if (!app.emuvo.common.GameSwitcher.startOver(this, gameId, this::exitToLibrary)) {
			//noinspection ResultOfMethodCallIgnored
			netplayFile().delete();
		}
	}

	/** Flycast's Android gamepad ids of the phones watching: this + the port (Flycast's own virtual pad is 0x12345678) */
	private static final int GUEST_PAD_ID = 0x12345679;
	private static java.lang.reflect.Method padButton, padAxis, padAdded, padRemoved;
	/** the ports whose watching phone's gamepad Flycast has (bit = port) */
	private static int guestPads;

	/**
	 * Every phone watching plays a player of its own (PlayerPorts: the next free one), as an Android gamepad of
	 * Flycast's on that player's port (InputDeviceManager's own natives for gamepads, its default mapping: A, B, X, Y,
	 * Start, the d-pad, left stick, both triggers).
	 */
	private static final app.emuvo.common.StreamHost.Input guestInput = new app.emuvo.common.StreamHost.Input() {
		@Override
		public void onKey(int keyCode, boolean pressed) {
			onKey(app.emuvo.common.PlayerPorts.STREAM, keyCode, pressed);
		}

		@Override
		public void onStick(boolean right, float x, float y) {
			onStick(app.emuvo.common.PlayerPorts.STREAM, right, x, y);
		}

		@Override
		public void onGone() {
			for (int p : app.emuvo.common.PlayerPorts.portsOf(app.emuvo.common.PlayerPorts.STREAM).values()) guestRelease(p);
			app.emuvo.common.PlayerPorts.releaseAll(app.emuvo.common.PlayerPorts.STREAM);
		}

		@Override
		public void onKey(String who, int keyCode, boolean pressed) {
			int port = guestPad(who);
			if (port <= 0) return;
			// GamepadView's Dreamcast layout sends RetroPad codes (Y=BUTTON_X, B=BUTTON_A, A=BUTTON_B, X=BUTTON_Y)
			int key;
			switch (keyCode) {
				case KeyEvent.KEYCODE_BUTTON_B: key = KeyEvent.KEYCODE_BUTTON_A; break;
				case KeyEvent.KEYCODE_BUTTON_A: key = KeyEvent.KEYCODE_BUTTON_B; break;
				case KeyEvent.KEYCODE_BUTTON_Y: key = KeyEvent.KEYCODE_BUTTON_X; break;
				case KeyEvent.KEYCODE_BUTTON_X: key = KeyEvent.KEYCODE_BUTTON_Y; break;
				case KeyEvent.KEYCODE_BUTTON_L2:
					axis(port, android.view.MotionEvent.AXIS_LTRIGGER, pressed ? 32767 : 0);
					return;
				case KeyEvent.KEYCODE_BUTTON_R2:
					axis(port, android.view.MotionEvent.AXIS_RTRIGGER, pressed ? 32767 : 0);
					return;
				case KeyEvent.KEYCODE_BUTTON_START:
				case KeyEvent.KEYCODE_DPAD_UP:
				case KeyEvent.KEYCODE_DPAD_DOWN:
				case KeyEvent.KEYCODE_DPAD_LEFT:
				case KeyEvent.KEYCODE_DPAD_RIGHT:
					key = keyCode;
					break;
				default:
					return;
			}
			try {
				padButton.invoke(InputDeviceManager.getInstance(), GUEST_PAD_ID + port, key, pressed);
			} catch (ReflectiveOperationException | RuntimeException e) {
				Log.w(TAG, "pad " + (port + 1), e);
			}
		}

		@Override
		public void onStick(String who, boolean right, float x, float y) {
			if (right) return;
			int port = guestPad(who);
			if (port <= 0) return;
			axis(port, android.view.MotionEvent.AXIS_X, Math.round(x * 32767));
			axis(port, android.view.MotionEvent.AXIS_Y, Math.round(y * 32767));
		}

		@Override
		public void onGone(String who) {
			int port = app.emuvo.common.PlayerPorts.portOf(who);
			if (port > 0) guestRelease(port);
			app.emuvo.common.PlayerPorts.release(who);
		}
	};

	/** a watching phone's gamepad lets go of everything */
	private static void guestRelease(int port) {
		if ((guestPads & (1 << port)) == 0) return;
		for (int k : new int[]{KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
				KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_DPAD_UP,
				KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT}) {
			try {
				padButton.invoke(InputDeviceManager.getInstance(), GUEST_PAD_ID + port, k, false);
			} catch (ReflectiveOperationException | RuntimeException ignored) {
			}
		}
		axis(port, android.view.MotionEvent.AXIS_LTRIGGER, 0);
		axis(port, android.view.MotionEvent.AXIS_RTRIGGER, 0);
		axis(port, android.view.MotionEvent.AXIS_X, 0);
		axis(port, android.view.MotionEvent.AXIS_Y, 0);
	}

	private static void axis(int port, int axis, int value) {
		try {
			padAxis.invoke(InputDeviceManager.getInstance(), GUEST_PAD_ID + port, axis, value);
		} catch (ReflectiveOperationException | RuntimeException e) {
			Log.w(TAG, "pad " + (port + 1), e);
		}
	}

	/** InputDeviceManager's natives for gamepads (private in Flycast's class), found once */
	private static synchronized boolean padNatives() {
		if (padAdded != null) return true;
		try {
			Class<?> c = InputDeviceManager.class;
			java.lang.reflect.Method added = c.getDeclaredMethod("joystickAdded", int.class, String.class, int.class,
					String.class, int[].class, int[].class, boolean.class);
			java.lang.reflect.Method removed = c.getDeclaredMethod("joystickRemoved", int.class);
			padButton = c.getDeclaredMethod("joystickButtonEvent", int.class, int.class, boolean.class);
			padAxis = c.getDeclaredMethod("joystickAxisEvent", int.class, int.class, int.class);
			added.setAccessible(true);
			removed.setAccessible(true);
			padButton.setAccessible(true);
			padAxis.setAccessible(true);
			padRemoved = removed;
			padAdded = added;
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			Log.w(TAG, "pad natives", e);
			return false;
		}
	}

	/**
	 * A watching phone's gamepad, on the port of its player (the next free one when it first pressed): its port, or
	 * 0 when every player is taken. Flycast keeps a gamepad until the process ends: one per port, made once.
	 */
	private static synchronized int guestPad(String who) {
		int port = app.emuvo.common.PlayerPorts.portOf(who);
		if (port < 0) port = app.emuvo.common.PlayerPorts.take(who, app.emuvo.common.StreamHost.viewerName(who));
		if (port <= 0 || port > 3) return 0;
		if ((guestPads & (1 << port)) != 0) return port;
		if (!padNatives()) return 0;
		try {
			padAdded.invoke(InputDeviceManager.getInstance(), GUEST_PAD_ID + port, "Emuvo phone " + (port + 1), port,
					"emuvo-phone-" + port,
					new int[]{android.view.MotionEvent.AXIS_X, android.view.MotionEvent.AXIS_Y},
					new int[]{android.view.MotionEvent.AXIS_LTRIGGER, android.view.MotionEvent.AXIS_RTRIGGER}, false);
			guestPads |= 1 << port;
			log("dc player " + (port + 1) + " gamepad (phone watching) on port " + (char) ('A' + port));
			return port;
		} catch (ReflectiveOperationException | RuntimeException e) {
			Log.w(TAG, "pad " + (port + 1), e);
			return 0;
		}
	}

	/** the gamepads Emuvo has seen (Flycast's own counter would give the stream's port again) */
	private static final java.util.Set<Integer> ownPads = new java.util.HashSet<>();
	/** the port each gamepad is on in Flycast now (-1: on none, it waits for a place) */
	private static final java.util.Map<Integer, Integer> padOn = new java.util.HashMap<>();

	/**
	 * A gamepad's first event: Emuvo puts it on the port of the player PlayerPorts gives it (the first gamepad player 1,
	 * the next ones the next free player, the chosen one when a place was chosen in «Игроки»); a gamepad that waits for
	 * a place is known to Flycast but on no port, so it plays nobody.
	 */
	private void portForPad(InputDevice d) {
		if (d == null || d.isVirtual()) return;
		if ((d.getSources() & InputDevice.SOURCE_CLASS_JOYSTICK) != InputDevice.SOURCE_CLASS_JOYSTICK) return;
		if (ownPads.contains(d.getId())) {
			// player 1 changes hands without a word to the listener: a known gamepad checks its port at each press
			Integer on = padOn.get(d.getId());
			int now = app.emuvo.common.PlayerPorts.portOfDevice(d.getId());
			if (on != null && now != -2 && now != on && padNatives()) putPad(d, now);
			return;
		}
		int port = app.emuvo.common.PlayerPorts.padPort(d);
		ownPads.add(d.getId());
		if (!padNatives()) return;
		putPad(d, port);
	}

	/** (REPAIR-06) Settings → Vibration and this system's "Gamepad vibration" let the game's rumble reach a gamepad */
	private static boolean gamesMayRumble() {
		MbFlycastActivity a = active;
		if (a == null) return false;
		try {
			return app.emuvo.common.Haptics.games(a) && app.emuvo.common.PadRumble.gamepadVibration(a, a.board);
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** puts gamepad {@code d} on {@code port} in Flycast (off its old one first); -1: on none */
	@SuppressWarnings("unchecked")
	private static void putPad(InputDevice d, int port) {
		try {
			java.lang.reflect.Field known = InputDeviceManager.class.getDeclaredField("knownDevices");
			known.setAccessible(true);
			java.util.Set<Integer> set = (java.util.Set<Integer>) known.get(InputDeviceManager.getInstance());
			if (set == null) return;
			Integer was = padOn.get(d.getId());
			if (set.contains(d.getId()) && (was == null || was >= 0)) padRemoved.invoke(InputDeviceManager.getInstance(), d.getId());
			set.add(d.getId()); // Flycast's own list: it never makes this one on a port of its own counting
			padOn.put(d.getId(), port);
			if (port < 0 || port > 3) {
				log("dc gamepad " + d.getName() + " waits for a place");
				return;
			}
			java.util.List<Integer> full = new java.util.ArrayList<>(), half = new java.util.ArrayList<>();
			for (InputDevice.MotionRange r : d.getMotionRanges()) {
				if ((r.getSource() & InputDevice.SOURCE_CLASS_MASK) != InputDevice.SOURCE_CLASS_JOYSTICK) continue;
				(r.getMin() == 0 ? half : full).add(r.getAxis());
			}
			int[] fa = new int[full.size()], ha = new int[half.size()];
			for (int i = 0; i < fa.length; i++) fa[i] = full.get(i);
			for (int i = 0; i < ha.length; i++) ha[i] = half.get(i);
			// (REPAIR-06, as C-003) Flycast vibrates the gamepad itself (Puru Puru pack): only offered when Settings →
			// Vibration lets games vibrate (main switch, games' strength above 0 %) and this system's "Gamepad
			// vibration" is on; else the pad is reported without a motor
			boolean rumble = d.getVibrator() != null && d.getVibrator().hasVibrator()
					&& gamesMayRumble();
			padAdded.invoke(InputDeviceManager.getInstance(), d.getId(), d.getName(), port, d.getDescriptor(), fa, ha, rumble);
			log("dc player " + (port + 1) + " gamepad " + d.getName() + " on port " + (char) ('A' + port));
		} catch (ReflectiveOperationException | RuntimeException e) {
			Log.w(TAG, "pad port", e);
		}
	}

	/** after a place was given, taken or swapped: every gamepad onto its player's port now */
	private void repad() {
		if (padOn.isEmpty() || !padNatives()) return;
		for (java.util.Map.Entry<Integer, Integer> e : new java.util.ArrayList<>(padOn.entrySet())) {
			InputDevice d = InputDevice.getDevice(e.getKey());
			if (d == null) continue;
			int now = app.emuvo.common.PlayerPorts.portOfDevice(d.getId());
			if (now == -2 || now == e.getValue()) continue;
			putPad(d, now);
		}
		// a phone that watches got another player: what it still held on its old one lets go
		for (int p = 1; p <= 3; p++) {
			String who = app.emuvo.common.PlayerPorts.ownerKey(p);
			if ((guestPads & (1 << p)) != 0 && (who == null || !who.startsWith(app.emuvo.common.PlayerPorts.STREAM))) guestRelease(p);
		}
	}

	@Override
	public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
		if (ev.isFromSource(InputDevice.SOURCE_JOYSTICK)) portForPad(ev.getDevice());
		return super.dispatchGenericMotionEvent(ev);
	}

	/** FEATURE-40: quick save into / load from the slot saved last (1 if none), with the slot protection of FP01. */
	private boolean hotkey(int a, boolean down) {
		if (a == app.emuvo.common.PadPlus.HK_REWIND) {
			if (rewind != null) rewind.hold(down);
			return true;
		}
		if (a != app.emuvo.common.PadPlus.HK_QUICK_SAVE && a != app.emuvo.common.PadPlus.HK_QUICK_LOAD) return false;
		if (!down) return true;
		int slot = app.emuvo.common.SaveVault.quickSlot(this, gameId);
		log("hotkey " + (a == app.emuvo.common.PadPlus.HK_QUICK_SAVE ? "quick save" : "quick load") + " slot " + slot);
		boolean used;
		try {
			used = MbBridge.stateDate(slot - 1) > 0;
		} catch (Throwable t) {
			used = false;
		}
		boolean u = used;
		if (a == app.emuvo.common.PadPlus.HK_QUICK_SAVE) app.emuvo.common.SaveGuard.beforeSave(this, gameId, slot, slotFile(slot), () -> slotNow(true, slot - 1, u), () -> chooseSlot(true));
		else if (u) slotNow(false, slot - 1, true);
		else app.emuvo.common.MbNotice.show(this, app.emuvo.common.R.string.mb_state_none);
		return true;
	}

	@Override
	protected void onDestroy() {
		if (rewind != null) {
			rewind.stop();
			stateExec.execute(() -> {
				for (int i = 0; i < 10; i++) try { MbBridge.deleteState(80 + i); } catch (Throwable ignored) { }
			});
		}
		if (tvHost != null) {
			tvHost.release();
			tvHost = null;
		}
		unregisterFpTestReceiver();
		if (perf != null) perf.stop();
		handler.removeCallbacks(stats);
		if (pauseMenu != null && pauseMenu.isShowing()) {
			closing = true;
			pauseMenu.dismiss();
		}
		awaitStateOps();
		if (!handedOver && !gameStarted && flycastMenuOpen() && !flycastBrowser()) {
			// still loading (Flycast's loading screen): cancel the load first (waits for its thread),
			// as Flycast's own Back does, so the stop below does not race the loader
			try {
				JNIdc.guiOpenSettings();
			} catch (Throwable t) {
				Log.w(TAG, "cancel load", t);
			}
		}
		if (isFinishing() && !handedOver) app.emuvo.common.ScreenShare.stop(this);
		stopPairing();
		app.emuvo.common.PlayerPorts.forget(portsListener); // (MEM-004) the process stays: no hold on this screen
		// Flycast stops the game here (VMU files written), unless a newer screen took the engine over
		super.onDestroy();
		stateExec.shutdown();
		// (a newer screen with the same game keeps it marked as playing)
		boolean sameGameGoesOn = handedOver && active != null && gameId != null && gameId.equals(active.gameId);
		if (gameId != null && !sameGameGoesOn) app.emuvo.common.PlayingMarker.set(this, gameId, false);
		if (active == this) {
			active = null;
			EngineSession.FLYCAST.closed(this);
		}
		savesChanged();
		log("dc engine destroyed");
	}

	// ------------------------------------------------------------------ watch and logs

	private String safeGameId() {
		try {
			return MbBridge.gameId();
		} catch (Throwable t) {
			return "";
		}
	}

	private boolean statsWanted;

	@Override
	protected void onStart() {
		super.onStart();
		if (statsWanted) {
			handler.removeCallbacks(stats);
			handler.postDelayed(stats, 500);
		}
	}

	@Override
	protected void onStop() {
		handler.removeCallbacks(stats); // out of sight: nothing to look at
		super.onStop();
	}

	/** Every 0.5 s: Flycast's menus open or closed, the game ended in Flycast; logs (debug builds). */
	private final Runnable stats = new Runnable() {
		private long lastTime;
		private long[] last;

		@Override
		public void run() {
			if (isDestroyed()) return;
			if (gameStarted && !leaving && !closing && !errorShown && flycastBrowser()) {
				// the game was closed in Flycast's own menu, or stopped with an error
				log("dc engine game ended in flycast");
				app.emuvo.common.MbNotice.show(MbFlycastActivity.this, R.string.mb_flycast_stopped);
				leaving = true;
				finish();
				return;
			}
			boolean menuOpen = flycastMenuOpen();
			if (menuOpen != padSuppressed) {
				padSuppressed = menuOpen;
				applyPadVisibility();
			}
			// release builds read the frame counter only until the loading screen is gone
			if (app.emuvo.common.BuildConfig.DEBUG || (loading != null && loading.isShowing())) debugStats();
			handler.postDelayed(this, 500);
		}

		private void debugStats() {
			long[] s;
			try {
				s = MbBridge.stats();
			} catch (Throwable t) {
				return;
			}
			if (s == null || s.length < 4) return;
			long now = SystemClock.uptimeMillis();
			if (!firstFrameLogged && gameStarted && frameBase >= 0 && s[0] > frameBase) {
				firstFrameLogged = true;
				if (loading != null) loading.hide();
				float hz = getWindowManager().getDefaultDisplay().getRefreshRate();
				log("dc engine first frame " + safeGameId() + " display " + Math.round(hz) + " Hz");
				// (owner 2026-12-20 «артқа қайтару барлық эмуляторда») a state every 3 s in Flycast's slots 80-89 (the file in
				// the rewind ring only marks it), the last ten kept: Rewind goes back through them
				if (rewind == null && app.emuvo.common.CoarseRewind.enabled()) {
					rewind = new app.emuvo.common.CoarseRewind(MbFlycastActivity.this, gameId, 10, 3000, stateExec,
							new app.emuvo.common.CoarseRewind.States() {
								@Override public boolean save(String path) {
									boolean ok = MbBridge.saveState(rewindSlot(path));
									if (ok) try { new File(path).createNewFile(); } catch (java.io.IOException ignored) { }
									return ok;
								}
								@Override public boolean load(String path) { return MbBridge.loadState(rewindSlot(path)); }
							}, () -> !leaving && hasWindowFocus());
					rewind.start();
				}
			}
			// a game that runs but draws nothing yet (a black start, a test disc): the loading screen
			// does not wait for the 45 s safety limit, the game is running
			if (!firstFrameLogged && gameStarted && loading != null && loading.isShowing()
					&& now - gameStartedAt > 6000) {
				loading.hide();
				log("dc engine running without a frame: loading screen hidden");
			}
			if (last == null) {
				last = s;
				lastTime = now;
				return;
			}
			if (now - lastTime < 5000) return;
			double dt = (now - lastTime) / 1000.0;
			if (s[0] != last[0] || s[2] != last[2]) {
				double fps = (s[0] - last[0]) / dt;
				double shown = (s[1] - last[1]) / dt;
				double speed = s[3] > 0 ? (s[2] - last[2]) * 100.0 / s[3] / dt : 0;
				log(String.format(Locale.ROOT, "dc engine fps %.1f shown %.1f speed %.0f%%", fps, shown, speed));
			}
			last = s;
			lastTime = now;
		}
	};

	/**
	 * Flycast's surface. Touches go to Flycast only while its own menus are open (its touch
	 * mouse); otherwise Emuvo's pad has them and Flycast's hidden on-screen gamepad gets none.
	 */
	static final class MbFlycastView extends NativeGLView {
		private boolean toFlycast;

		MbFlycastView(Context context) {
			super(context);
		}

		@Override
		public boolean onTouchEvent(MotionEvent event) {
			if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
				toFlycast = event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE || flycastMenuOpen();
			}
			// (CTRL-001) a finger beside Emuvo's buttons is taken here and does nothing: left to nobody, Android
			// gives the rest of that gesture to nobody either — a second finger on a button did nothing until the
			// first was lifted. Flycast's hidden on-screen gamepad still gets none.
			if (!toFlycast) return true;
			super.onTouchEvent(event);
			return true;
		}
	}
}
