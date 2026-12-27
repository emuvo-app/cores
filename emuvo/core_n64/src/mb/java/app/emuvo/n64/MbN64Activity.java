/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.n64;

import app.emuvo.common.MbNotice;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;


import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.emuvo.common.GamepadBindings;
import app.emuvo.common.GamepadView;
import app.emuvo.common.PauseMenu;
import app.emuvo.common.Platform;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.GameRef;
import app.emuvo.common.GameExtras;
import app.emuvo.common.GamePaths;
import app.emuvo.common.EngineSession;
import app.emuvo.common.AppScreens;
import app.emuvo.common.DataChanged;
import app.emuvo.common.EngineMenu;
import app.emuvo.common.LayoutScope;
import app.emuvo.common.PadRumble;
import app.emuvo.common.PerfOverlay;
import app.emuvo.common.PlayingMarker;
import app.emuvo.common.StartHold;

/**
 * Emuvo's N64 game screen around the Mupen64Plus-Next libretro core: the picture comes from
 * GLideN64 (OpenGL ES), run by Emuvo's own frontend libmbn64.so
 * (N64Retro: the picture into this screen's surface, AAudio, input, the cartridge save, save
 * states). Around it everything is Emuvo's, as on the PS2 screen it is made from: the
 * on-screen N64 pad (GamepadView) and the gamepad assignments, the ⋮ button and the common pause
 * menu. Saves and save states are the same files the libretro game screen uses for N64
 * (saves/&lt;id&gt;/game.srm, states/&lt;id&gt;/slotN.state and auto.state), so the Emuvo folder
 * keeps them as before.
 * <p>
 * One game per process (:n64); when this screen leaves, the process ends after the game has
 * stopped. Intent extras: GameExtras.
 */
public class MbN64Activity extends android.app.Activity implements SurfaceHolder.Callback, N64Retro.Listener {
	private app.emuvo.common.SecondScreen.Host tvHost; // null: the game on the phone
	private static final String TAG = "MbN64";

	/** Save places offered in the menu (slots 1..3). */
	private static final int SLOTS = 5; // (owner, 2026-12-15: 5 slots, was 3)
	/** How long the process waits for the VM to stop before it ends anyway. */
	private static final long VM_STOP_WAIT_MS = 6000;
	/** The slot of Emuvo's automatic resume point (a file of its own, see {@link #statePath}). */
	private static final int AUTO_SLOT = -1;
	/** Library waits up to this much longer for the resume point before the screen closes */
	private static final long AUTO_SAVE_WAIT_MS = 10000;
	/** How long after the start the game may take to show its first frames before the resume point is given up */
	private static final long RESUME_CHECK_MS = 120000;
	/** Frames shown before the resume point is loaded (the core's machine runs by then) */
	private static final int RESUME_AFTER_FRAMES = 30;

	private final Handler handler = new Handler(Looper.getMainLooper());
	/** save / load / stop, in order, off the main thread (the frontend waits for the core) */
	private final ExecutorService vmControl = Executors.newSingleThreadExecutor(r -> new Thread(r, "n64-control"));

	private String gameId, title, gamePath;
	/** {"host"|"join", the host's address or ""} when this start is a netplay game, or null */
	private String[] netplay;
	private static final int NET_PORT = 19724;
	private static final String NET_SERVICE = "_emuvo-n64._tcp.";
	private android.net.nsd.NsdManager.RegistrationListener netNsd;
	private boolean netEndedShown;
	private GameRef game;
	private RetroSettings settings;
	private GamepadView pad;
	private FrameLayout overlay;
	private PauseMenu pauseMenu;
	private GamepadBindings.Resolver padResolver;
	private final MbN64Keys touchKeys = new MbN64Keys();
	private final MbN64Keys padKeys = new MbN64Keys();
	/** the second phone with the screen: player 2 (port 1) */
	/** (owner, 2026-12-13: as many players as the console takes) players 2…: each gamepad of its own and the second
	 * phone with the screen, the next free player as it comes (PlayerPorts) */
	private static final MbN64Keys[] portKeys = new MbN64Keys[app.emuvo.common.PlayerPorts.MAX];
	private static final int PLAYERS = 4;

	private static synchronized MbN64Keys keysOf(int port) {
		if (portKeys[port] == null) portKeys[port] = new MbN64Keys(port);
		return portKeys[port];
	}

	/** the core's port of a new player gets a controller (an engine library from before: nothing to do) */
	private static void openPort(int port) {
		try {
			N64Retro.nativeOpenPort(port);
		} catch (Throwable ignored) {
		}
	}

	/** a watching phone's player: the next free one at its first button, kept until it leaves (0: none free) */
	private static int guestPort(String who) {
		int p = app.emuvo.common.PlayerPorts.portOf(who);
		if (p < 0) p = app.emuvo.common.PlayerPorts.take(who, app.emuvo.common.StreamHost.viewerName(who));
		return p;
	}

	/** every phone watching plays a player of its own (StreamHost tells which phone a press is from) */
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
			// the stream stopped: every watching phone's player lets go and is free again
			for (int p : app.emuvo.common.PlayerPorts.portsOf(app.emuvo.common.PlayerPorts.STREAM).values()) keysOf(p).releaseAll();
			app.emuvo.common.PlayerPorts.releaseAll(app.emuvo.common.PlayerPorts.STREAM);
		}

		@Override
		public void onKey(String who, int keyCode, boolean pressed) {
			int p = guestPort(who);
			if (p > 0) keysOf(p).button(keyCode, pressed);
			else if (p == 0 && active != null) active.padKeys.button(keyCode, pressed); // a phone gamepad chosen as player 1
		}

		@Override
		public void onStick(String who, boolean right, float x, float y) {
			int p = guestPort(who);
			if (p > 0) keysOf(p).stick(right, x, y);
			else if (p == 0 && active != null) active.padKeys.stick(right, x, y);
		}

		@Override
		public void onGone(String who) {
			int p = app.emuvo.common.PlayerPorts.portOf(who);
			if (p > 0) keysOf(p).releaseAll();
			else if (p == 0 && active != null) active.padKeys.releaseAll();
			app.emuvo.common.PlayerPorts.release(who);
		}
	};

	/** a gamepad's player: 0 (this phone's, with the on-screen buttons) or its own */
	private MbN64Keys keysOfPad(InputDevice d) {
		int p = app.emuvo.common.PlayerPorts.padPort(d);
		if (p == app.emuvo.common.PlayerPorts.NONE) return null; // it waits for a place
		return p > 0 ? keysOf(p) : padKeys;
	}
	private SurfaceView surfaceView;
	private final StartHold startHold = new StartHold();
	/** the d-pad / trigger directions a gamepad's axes press now (per device: up, down, left, right, L2, R2) */
	private final android.util.SparseArray<boolean[]> axisKeys = new android.util.SparseArray<>();

	/** the game screen of this process whose VM runs or is about to (one VM per process) */
	private static MbN64Activity active;
	private Thread vmThread;
	/** a game screen of this process was still running its game (it must end before this one starts) */
	private boolean previousRunning;
	/** another launch took over: stop, close, but leave the process to the new screen */
	private boolean handedOver;
	private volatile boolean leaving;
	/** the menu (or a dialog from it) holds the game paused */
	private boolean menuPaused;
	private app.emuvo.common.CoarseRewind rewind;
	/** the screen is out of sight (onStop) */
	private boolean backgrounded;
	private boolean padAutoHidden, openedControls, firstFrameLogged;
	/** this screen asked the frontend to start its game (an earlier screen's end is not ours) */
	private volatile boolean startRequested;
	private String bootError;
	/** the resume point was looked for in this boot (autosaves only after that) */
	private boolean resumeChecked;
	/** the next boot does not load the resume point (Start over) */
	private boolean skipResume;
	/** a resume point load is queued on the engine's control thread */
	private boolean resumeQueued;
	private long resumeDeadline;

	static void log(String msg) {
		if (app.emuvo.common.BuildConfig.DEBUG) Log.d("MBTEST", msg);
	}

	// ------------------------------------------------------------------ start

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		app.emuvo.common.ProcessRules.check(this);
		app.emuvo.common.DataChanged.watch(getApplication());
		PadRumble.refresh(this, Platform.N64);
		readIntent(getIntent());
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) getWindow().setSustainedPerformanceMode(true);
		hideSystemBars();
		applyOrientation();
		buildViews();
		app.emuvo.common.ScreenShare.reattach(this, surfaceView);
		// Back opens the pause menu: onBackPressed (the app's manifest turns predictive back off)
		log("n64 engine activity create");
		if (!N64Retro.loaded) {
			MbNotice.toast(this, app.emuvo.common.R.string.mb_n64_no_engine, true);
			finish();
			return;
		}
		if (gamePath == null || !new File(gamePath).isFile()) {
			Log.w(TAG, "game file missing: " + gamePath);
			MbNotice.toast(this, app.emuvo.common.R.string.mb_n64_game_missing, true);
			finish();
			return;
		}
		EngineSession.N64.opened(this);
		// «Играть» on a game with «Продолжить»: from the start, the resume point is not loaded
		if (savedInstanceState == null && app.emuvo.common.FreshStart.take(this, gameId)) skipResume = true;
		if (gameId != null) PlayingMarker.set(this, gameId, true);
		// a game screen of this process is still there (left with Home, then another game was
		// started from the library): it stops its VM and closes, this one starts after it
		MbN64Activity prev = active;
		active = this;
		if (prev != null && prev != this) {
			previousRunning = true;
			prev.handOver();
		}
		MbN64Keys.use(touchKeys, padKeys);
		app.emuvo.common.PlayerPorts.setMax(this, PLAYERS, !previousRunning, (port, who, came) -> {
			if (came) openPort(port);
			else keysOf(port).releaseAll();
		});
		// (owner, 2026-12-13) as many places as this game itself has players: the player's choice, else its games list's
		app.emuvo.common.GamePlayers.apply(this, gameId, PLAYERS);
		if (gameId != null && app.emuvo.common.GamePlayers.listed(this, gameId) == 0) app.emuvo.common.GamePlayers.lookupN64(this, gameId, gamePath, n -> app.emuvo.common.GamePlayers.apply(this, gameId, PLAYERS));
		N64Retro.setListener(this, this);
		if (app.emuvo.common.BuildConfig.DEBUG) registerTestReceiver();
		vmThread = new Thread(this::vmMain, "n64-start");
		vmThread.start();
		handler.postDelayed(stats, 1000);
	}

	private void readIntent(Intent in) {
		gameId = in.getStringExtra(GameExtras.GAME_ID);
		// (owner, 2026-12-13) a game without any picture gets one from its own screen (CoverSnap)
		app.emuvo.common.CoverSnap.schedule(this, gameId);
		gamePath = in.getStringExtra(GameExtras.GAME_PATH);
		netplay = takeNetplay();
		title = in.getStringExtra(GameExtras.TITLE);
		coreOptions = in.getStringArrayExtra(GameExtras.CORE_OPTIONS);
		game = null;
		try {
			if (gameId != null) game = new GameRef(gameId, title);
		} catch (Exception e) {
			Log.w(TAG, "library", e);
		}
		if (title == null && game != null) title = game.title;
		if (title == null && gamePath != null) title = new File(gamePath).getName();
		if (title == null) title = Platform.N64.title;
		settings = loadSettings();
		if (settings != null) app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
	}

	private RetroSettings loadSettings() {
		if (game != null) {
			try {
				return RetroSettings.load(game.settingsFile(this), Platform.N64);
			} catch (Exception e) {
				Log.w(TAG, "settings", e);
			}
		}
		RetroSettings s = new RetroSettings();
		s.orientation = RetroSettings.ORIENTATION_LANDSCAPE;
		return s;
	}

	private void saveSettings() {
		if (game == null) return;
		try {
			settings.save(game.settingsFile(this));
		} catch (Exception e) {
			Log.w(TAG, "settings", e);
		}
	}

	// ------------------------------------------------------------------ the core's thread

	/** Starts the game on the frontend's thread (core options, the cartridge save file). */
	private void vmMain() {
		String error = null;
		try {
			if (previousRunning) {
				// the screen this one took over from stops its game first (one game per process)
				N64Retro.nativeJoin((int) VM_STOP_WAIT_MS);
				previousRunning = false;
			}
			if (leaving) return;
			if (netplay != null) connectNet();
			if (leaving) return;
			File srm = saveRamFile();
			N64Retro.nativeSetSaveRamFile(srm != null ? srm.getAbsolutePath() : null);
			File system = GamePaths.systemDir(this);
			log("n64 core start");
			// «Звук игры» and «Громкость» (owner, 2026-12-12; GraphicsSettings.engineVolume, at launch)
			// (owner, 2026-12-13) the first start's check of the picture runs silent behind the loading screen
			pictureOkBefore = gameId != null && app.emuvo.common.N64Picture.pictureOk(getApplicationContext(), gameId);
			mutedForWatch = watchingPicture();
			N64Retro.nativeSetVolume(mutedForWatch || !focusOk ? 0 : gameVolume());
			startRequested = true;
			log("n64 core options " + java.util.Arrays.toString(coreOptions()));
			if (!N64Retro.nativeStart(system.getAbsolutePath(), gamePath, coreOptions())) {
				error = getString(app.emuvo.common.R.string.mb_n64_boot_failed, "busy");
			}
			// the rest comes from the frontend: onStarted, onEnded
		} catch (Throwable t) {
			Log.e(TAG, "start", t);
			error = String.valueOf(t.getMessage());
		} finally {
			if (error != null) {
				String e = error;
				handler.post(() -> onVmEnded(e));
			}
		}
	}

	/** saves/&lt;id&gt;/game.srm, the file the libretro game screen keeps an N64 game's save in. */
	private File saveRamFile() {
		if (game == null) return null;
		return new File(game.savesDir(this), "game.srm");
	}

	@Override
	public void onStarted() {
		log("n64 core running");
		handler.post(() -> {
			if (leaving || isFinishing()) {
				vmControl.execute(N64Retro::nativeStop);
				return;
			}
			// the screen may have paused (menu, out of sight) while the game was starting
			if (menuPaused || backgrounded) N64Retro.nativeSetPaused(true);
			startResumeCheck();
		});
	}

	@Override
	public void onEnded(String error) {
		if (!startRequested) return;
		log("n64 core stopped" + (error != null ? ": " + error : ""));
		handler.post(() -> onVmEnded(error != null ? getString(app.emuvo.common.R.string.mb_n64_boot_failed, error) : null));
	}

	private void onVmEnded(String error) {
		bootError = error;
		if (error != null && !isFinishing()) MbNotice.toast(this, error, true);
		if (handedOver) finish();
		else if (!isFinishing()) toLibrary();
	}

	/** A new game screen of this process takes over: this one stops its game and closes. */
	private void handOver() {
		handedOver = true;
		if (pauseMenu != null && pauseMenu.isShowing()) {
			leaving = true;
			pauseMenu.dismiss();
		}
		leaving = true;
		touchKeys.releaseAll();
		padKeys.releaseAll();
		log("n64 core handover");
		N64Retro.clearListener(this);
		vmControl.execute(N64Retro::nativeStop);
		finish();
	}

	/**
	 * Library: the resume point is written, the game stops (memory cards are written by the core),
	 * then the screen closes. Start over: the core resets the machine and the resume point is dropped.
	 */
	private void stopGame(boolean restart) {
		if (leaving) return;
		touchKeys.releaseAll();
		padKeys.releaseAll();
		if (restart) {
			log("n64 core reset");
			deleteAutoState();
			vmControl.execute(N64Retro::nativeReset);
			return;
		}
		leaving = true;
		log("n64 core stop");
		boolean saving = resumeChecked;
		if (saving) queueAutoSave("leave");
		vmControl.execute(N64Retro::nativeStop);
		// close in any case after a while (onEnded closes it as soon as the game has stopped)
		handler.postDelayed(() -> {
			if (!isFinishing()) toLibrary();
		}, VM_STOP_WAIT_MS + (saving ? AUTO_SAVE_WAIT_MS : 0));
	}

	// ------------------------------------------------------------------ tests (debug builds)

	/** tools/ci/n64-test.sh: "adb shell am broadcast -a app.emuvo.N64_TEST -p &lt;pkg&gt; --es cmd save1" */
	private android.content.BroadcastReceiver testReceiver;

	// (lint UnspecifiedRegisterReceiverFlag, night 6: the flag is given where it exists — Android 13+, the branch
	//  below; older Android has no such flag. Debug builds only; this module has no androidx for ContextCompat)
	@android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
	/** Debug test: save (lock and Undo copy as the menu), load, undosave, undoload. */
	private void testSlot(String op, int slot) {
		if (op == null) return;
		switch (op) {
			case "save":
				new Thread(() -> {
					File f = slotFile(slot);
					app.emuvo.common.SaveVault.enforceLock(this, gameId, slot, f);
					app.emuvo.common.SaveVault.Result r = app.emuvo.common.SaveVault.beforeOverwrite(this, gameId, slot, f);
					log("test slot save " + slot + " guard " + r);
					if (r == app.emuvo.common.SaveVault.Result.OK || r == app.emuvo.common.SaveVault.Result.NOTHING) saveState(slot);
				}).start();
				break;
			case "load": loadState(slot); break;
			case "undosave":
				new Thread(() -> log("test slot undosave " + slot + " " + app.emuvo.common.SaveVault.undoSave(this, gameId, slot, slotFile(slot)))).start();
				break;
			case "undoload":
				undoLoad(ok -> {
					boolean all = ok && app.emuvo.common.SaveVault.restoreBeforeLoad(this, gameId);
					log("test slot undoload " + all);
				});
				break;
			default:
		}
	}

	// Lint UnspecifiedRegisterReceiverFlag (FP06 FINAL AUTONOMOUS Dev Lint): debug builds only (the call is under
	// BuildConfig.DEBUG); Android 13+ gets RECEIVER_EXPORTED below (the CI's adb broadcasts come from the shell), older
	// versions have no flag. AndroidX ContextCompat is not used: no AndroidX class in this engine's own process.
	@android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
	private void registerTestReceiver() {
		testReceiver = new android.content.BroadcastReceiver() {
			@Override
			public void onReceive(android.content.Context c, Intent i) {
				String cmd = i.getStringExtra("cmd");
				log("n64 test " + cmd);
				if (cmd == null) return;
				switch (cmd) {
					case "save1": saveState(1); break;
					// FEATURE PACK 01 test (tools/ci/save-protect-test.sh): the menu's paths without the questions
					case "slot": testSlot(i.getStringExtra("op"), i.getIntExtra("slot", 1)); break;
					case "load1": loadState(1); break;
					case "pause": setMenuPaused(true); break;
					case "resume": setMenuPaused(false); break;
					case "speed": if (pad != null) pad.speedForTest(i.getIntExtra("percent", 100)); break;
					case "menu": showMenu(); break;
					case "classes": app.emuvo.common.ProcessRules.checkClasses(MbN64Activity.this); break;
					case "reset": stopGame(true); break;
					case "library": if (pauseMenu != null) pauseMenu.dismiss(); stopGame(false); break;
					// «Вдвоём по сети» without taps (tools/ci/netplay-n64-emu.sh)
					case "nethost": startNetGame("host", ""); break;
					case "netjoin": startNetGame("join", i.getStringExtra("host")); break;
					case "key": padKeys.button(i.getIntExtra("code", 0), i.getBooleanExtra("down", false)); break;
					case "netstate": log("n64 netplay state " + (N64Retro.loaded ? N64Retro.nativeNetState() : -1)); break;
					default: break;
				}
			}
		};
		android.content.IntentFilter testFilter = new android.content.IntentFilter("app.emuvo.N64_TEST");
		if (Build.VERSION.SDK_INT >= 33) {
			registerReceiver(testReceiver, testFilter, android.content.Context.RECEIVER_EXPORTED);
		} else {
			registerReceiver(testReceiver, testFilter);
		}
	}

	// ------------------------------------------------------------------ resume point

	private void startResumeCheck() {
		if (leaving || isFinishing()) return;
		resumeDeadline = android.os.SystemClock.uptimeMillis() + RESUME_CHECK_MS;
		handler.removeCallbacks(resumeCheck);
		handler.postDelayed(resumeCheck, 500);
	}

	/**
	 * Once, as soon as the game shows its first frames: the resume point of the last session is
	 * loaded (not after Start over, which drops it).
	 */
	private final Runnable resumeCheck = new Runnable() {
		@Override
		public void run() {
			if (leaving || isFinishing() || resumeChecked || resumeQueued) return;
			boolean ready = N64Retro.nativeRunning() && N64Retro.nativeFrames() >= RESUME_AFTER_FRAMES;
			if (!ready) {
				// paused or out of sight: this time does not count (the point was never loaded nor written again)
				boolean held = menuPaused || backgrounded;
				long step = held ? 2000 : 500;
				if (held) resumeDeadline += step;
				if (android.os.SystemClock.uptimeMillis() < resumeDeadline) {
					handler.postDelayed(this, step);
				} else {
					log("n64 core resume not checked (no frames)");
				}
				return;
			}
			if (skipResume) {
				skipResume = false;
				resumeChecked = true;
				log("n64 core resume skipped (start over)");
				return;
			}
			resumeQueued = true;
			try {
				vmControl.execute(() -> {
					String path = statePath(AUTO_SLOT);
					boolean exists = path != null && new File(path).isFile();
					boolean ok = exists && N64Retro.nativeLoadState(path);
					if (exists) log("n64 core resume " + (ok ? "ok" : "fail"));
					if (ok) resumedFromPoint = true;
					handler.post(() -> {
						resumeQueued = false;
						resumeChecked = true;
						if (exists && !isFinishing()) {
							app.emuvo.common.MbNotice.show(MbN64Activity.this, ok ? app.emuvo.common.R.string.mb_resumed
									: app.emuvo.common.R.string.mb_state_failed);
						}
					});
				});
			} catch (RuntimeException e) { // control thread shut down (leaving)
				resumeQueued = false;
			}
		}
	};

	/**
	 * The state file of a slot of this game, the libretro game screen's files for N64:
	 * states/&lt;id&gt;/auto.state for the resume point, slot&lt;n&gt;.state for the menu's slots.
	 */
	private String statePath(int slot) {
		if (game == null) return null;
		File dir = game.statesDir(this);
		return new File(dir, slot < 0 ? "auto.state" : "slot" + slot + ".state").getAbsolutePath();
	}

	/** Writes the resume point on the control thread (after anything queued before it). */
	private void queueAutoSave(String why) {
		final android.content.Context app = getApplicationContext();
		try {
			vmControl.execute(() -> {
				if (!N64Retro.nativeRunning()) return;
				long t = android.os.SystemClock.uptimeMillis();
				String path = statePath(AUTO_SLOT);
				boolean ok = path != null && N64Retro.nativeSaveState(path);
				log("n64 core autosave " + why + " " + (ok ? "ok" : "fail") + " "
						+ (android.os.SystemClock.uptimeMillis() - t) + " ms");
				if (ok) savesChanged(app);
			});
		} catch (RuntimeException e) { // control thread shut down (leaving)
			Log.w(TAG, "autosave", e);
		}
	}

	/** Start over: the game's resume point is deleted. */
	private void deleteAutoState() {
		String path = statePath(AUTO_SLOT);
		if (path == null) return;
		boolean gone = new File(path).delete();
		log("n64 core resume point deleted " + gone);
		if (gone) savesChanged(getApplicationContext());
	}

	/** The Emuvo folder takes the game's states again (FolderSync area "states"). */
	private static void savesChanged(android.content.Context app) {
		try {
			DataChanged.notify(app, "states");
		} catch (RuntimeException e) {
			Log.w(TAG, "storage", e);
		}
	}

	private void toLibrary() {
		if (isTaskRoot()) {
			// started on its own (test, a killed library): open the library under it
			try {
				AppScreens.openLibrary(this);
			} catch (Exception e) {
				Log.w(TAG, "library", e);
			}
		}
		finish();
	}

	// ------------------------------------------------------------------ surface

	@Override
	public void surfaceCreated(SurfaceHolder holder) {
	}

	@Override
	public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
		if (!N64Retro.loaded) return;
		N64Retro.nativeSetSurface(holder.getSurface());
		log("n64 core surface " + width + "x" + height);
	}

	@Override
	public void surfaceDestroyed(SurfaceHolder holder) {
		// the frontend lets go of its swapchain before the surface goes
		if (N64Retro.loaded) N64Retro.nativeSurfaceDestroyed();
	}

	// ------------------------------------------------------------------ views

	private void buildViews() {
		FrameLayout root = new FrameLayout(this);
		root.setBackgroundColor(0xFF000000);
		SurfaceView surface = new SurfaceView(this);
		surfaceView = surface;
		surface.getHolder().addCallback(this);
		surface.setFocusable(true);
		surface.setFocusableInTouchMode(true);
		// (CTRL-001) a finger that comes down beside the buttons is taken by the picture (and does nothing): left to
		// nobody, Android gives the rest of that gesture to nobody either, so a second finger on a button did
		// nothing until the first was lifted. As on the libretro screen, whose picture takes such a finger.
		surface.setOnTouchListener((v, e) -> true);
		root.addView(surface, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

		overlay = new FrameLayout(this);
		pad = new GamepadView(this);
		// speed-up 1,5×–4× and slow-down 0,75×–0,25× (UI-45: the frontend's frame clock)
		pad.setHotkeys(app.emuvo.common.HotkeyCaps.of(app.emuvo.common.SpeedSupport.MUPEN, app.emuvo.common.Platform.N64)); // FEATURE-40
		pad.setPlusEnabled(app.emuvo.common.HotkeyCaps.plusOn(app.emuvo.common.SpeedSupport.MUPEN)); // turbo / macros: this edition
		pad.setSpeedSupport(app.emuvo.common.SpeedSupport.fast(app.emuvo.common.SpeedSupport.MUPEN), app.emuvo.common.SpeedSupport.slow(app.emuvo.common.SpeedSupport.MUPEN));
		pad.setup(Platform.N64, settings);
		pad.setListener(new GamepadView.Listener() {
			@Override
			public boolean onHotkey(int action, boolean down) {
				return hotkey(action, down);
			}

			@Override
			public void onSpeed(int percent) {
				// the frame clock at that speed, no sound; 100 percent: the console's (an engine
				// library from before UI-45 takes any value above 1 as 2×)
				try {
					N64Retro.nativeSetSpeed(percent == 100 ? 1 : percent);
				} catch (Throwable t) {
					Log.w(TAG, "speed", t);
				}
			}

			@Override
			public void onKey(int keyCode, boolean pressed) {
				if (keyCode == GamepadView.KEY_FAST_FORWARD) {
					// the 2× button: twice as fast (the frontend's frame clock), no sound, while held
					try {
						N64Retro.nativeSetSpeed(pressed ? 2 : 1);
					} catch (Throwable t) {
						Log.w(TAG, "speed", t); // an engine library from before the 2× button
					}
					return;
				}
				touchKeys.button(keyCode, pressed);
			}

			@Override
			public void onStick(boolean right, float x, float y) {
				touchKeys.stick(right, x, y);
			}

			@Override
			public void onLayoutEdited() {
				saveSettings();
			}

			@Override
			public void onInputDeviceGone(int deviceId) {
				padGone(deviceId);
			}

			@Override
			public void onEditMode(boolean editing) {
				// the game stays paused while the button editor is open
				if (editing) setMenuPaused(true);
				else if (!leaving && !isFinishing() && !menuHeld()) setMenuPaused(false);
			}
		});
		overlay.addView(pad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));

		ImageButton menu = new ImageButton(this);
		menu.setImageResource(app.emuvo.common.R.drawable.ic_more);
		menu.setBackgroundResource(app.emuvo.common.R.drawable.bg_mb_menu_button);
		menu.setContentDescription(getString(app.emuvo.common.R.string.mb_menu));
		menu.setTag("mb_n64_menu");
		menu.setAlpha(0.8f);
		menu.setFocusable(false);
		menu.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d),
				Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		mlp.topMargin = (int) (6 * d);
		overlay.addView(menu, mlp);
		root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		setContentView(root);
		// Emuvo's loading screen until the first frame (no black screen while the core starts)
		// (owner 2026-12-19 21:32 «Бәріне қос») the game's picture on the TV (HDMI, Miracast) with «Игра на весь экран телевизора»
		app.emuvo.common.SecondScreen.Host.attachSoon(this, () -> surfaceView, "n64", h -> tvHost = h);
		if (loading == null) loading = app.emuvo.common.LoadingScreen.show(this, Platform.N64, title, gameId);
		applyPadVisibility();
		// Settings → Show FPS…: the frames the frontend has shown
		perf = PerfOverlay.attach(this, () -> (long) N64Retro.nativeFrames());
	}

	private PerfOverlay perf;

	private void applyPadVisibility() {
		if (pad == null) return;
		boolean show = settings.padVisible && !padAutoHidden;
		if (!show) {
			pad.releaseAll();
			touchKeys.releaseAll();
		}
		pad.setVisibility(show ? View.VISIBLE : View.GONE);
	}

	@Override
	@SuppressWarnings("deprecation")
	public void onBackPressed() {
		// android.* only (no AndroidX's OnBackPressedDispatcher here, docs/licences.md)
		onMenuKey();
	}

	private void hideSystemBars() {
		// through common's SystemBars: a direct Android 11 call becomes an R8 outline merged with AndroidX's
		app.emuvo.common.SystemBars.hide(getWindow(), true);
	}

	/** Portrait / landscape are Emuvo's per-game lock; Auto is landscape either way round. */
	private void applyOrientation() {
		// the game's own orientation, else the general one (UI-36, app.emuvo.common.Orientation)
		if (settings != null) app.emuvo.common.Orientation.applyGame(this, settings);
	}

	// ------------------------------------------------------------------ input

	private GamepadBindings.Resolver resolver() {
		if (padResolver == null) {
			padResolver = new GamepadBindings.Resolver(this, Platform.N64, game != null ? game.key() : null);
		}
		return padResolver;
	}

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

	private void onMenuKey() {
		if (pad != null && pad.isEditMode()) {
			pad.setEditMode(false);
			saveLayout();
		} else {
			showMenu();
		}
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		e = app.emuvo.common.PadFix.fix(e); // a Sony pad with the wrong key layout (PadFix)
		boolean mouse = (e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
		if (!mouse && isMenuKey(e)) {
			if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) onMenuKey();
			return true;
		}
		if (GamepadBindings.isGamepadEvent(e)
				&& (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP)) {
			if (e.getAction() == KeyEvent.ACTION_DOWN) hidePadForGamepad();
			int code = e.getKeyCode();
			if (GamepadBindings.handles(resolver(), e.getDevice(), code)) {
				int target = resolver().resolve(e.getDevice(), code);
				if (target != GamepadBindings.UNBOUND && e.getRepeatCount() == 0) {
					boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
					int player = app.emuvo.common.PlayerPorts.padPort(e.getDevice());
					if (player == app.emuvo.common.PlayerPorts.NONE) return true; // it waits for a place: plays nobody
					if (player > 0) {
						keysOf(player).button(target, down); // another player's gamepad: its buttons only
						return true;
					}
					padOne.put(e.getDeviceId(), true); // (CTRL-002) player 1's gamepad: let go of when it goes away
					if (pad != null && pad.gamepadSpecial(target, down, (t, d) -> padKeys.button(t, d))) return true; // 2× / ⋮ menu, turbo, macros, hotkeys
					// Start held = Select (gamepads whose Select key the phone takes)
					if (!startHold.onTarget(this, target, down, (t, d) -> padKeys.button(t, d))) padKeys.button(target, down);
				}
				return true;
			}
		}
		return super.dispatchKeyEvent(e);
	}

	@Override
	public boolean dispatchGenericMotionEvent(MotionEvent ev) {
		if (ev.isFromSource(InputDevice.SOURCE_JOYSTICK) && ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
			// this gamepad's own dead zone, sensitivity and inverted axes (FEATURE-28; none set = as before)
			app.emuvo.common.PadTuning tu = app.emuvo.common.PadTuning.of(this, ev.getDevice());
			float[] l0 = tu.stick(false, ev.getAxisValue(MotionEvent.AXIS_X), ev.getAxisValue(MotionEvent.AXIS_Y));
			float[] r0 = tu.stick(true, ev.getAxisValue(MotionEvent.AXIS_Z), ev.getAxisValue(MotionEvent.AXIS_RZ));
			float x = l0[0], y = l0[1], rx = r0[0], ry = r0[1];
			MbN64Keys sticks = keysOfPad(ev.getDevice());
			if (sticks == null) return true; // it waits for a place
			if (sticks == padKeys) padOne.put(ev.getDeviceId(), true); // (CTRL-002)
			sticks.stick(false, deadZone(x), deadZone(y));
			// the right stick turns the camera: its sensitivity (Controls → Gamepad)
			float[] rs = app.emuvo.common.GamepadView.scaleStick(deadZone(rx), deadZone(ry),
					app.emuvo.common.PadOptions.cameraSens(this, Platform.N64));
			app.emuvo.common.GamepadView.invertCam(rs); // the game's «invert camera»
			sticks.stick(true, rs[0], rs[1]);
			float hx = ev.getAxisValue(MotionEvent.AXIS_HAT_X), hy = ev.getAxisValue(MotionEvent.AXIS_HAT_Y);
			float lt = Math.max(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE));
			float rt = Math.max(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS));
			boolean[] st = axisKeys.get(ev.getDeviceId());
			if (st == null) axisKeys.put(ev.getDeviceId(), st = new boolean[6]);
			InputDevice d = ev.getDevice();
			axisKey(d, st, 0, hy < -0.5f, KeyEvent.KEYCODE_DPAD_UP);
			axisKey(d, st, 1, hy > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN);
			axisKey(d, st, 2, hx < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT);
			axisKey(d, st, 3, hx > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT);
			axisKey(d, st, 4, tu.triggerDown(lt), GamepadBindings.TRIGGER_L);
			axisKey(d, st, 5, tu.triggerDown(rt), GamepadBindings.TRIGGER_R);
			if (Math.abs(x) > 0.5f || Math.abs(y) > 0.5f || Math.abs(hx) > 0.5f || Math.abs(hy) > 0.5f) hidePadForGamepad();
			return true;
		}
		return super.dispatchGenericMotionEvent(ev);
	}

	private static float deadZone(float v) {
		return Math.abs(v) < 0.12f ? 0f : v;
	}

	/** An axis direction as the button it stands for, through the gamepad assignments. */
	private void axisKey(InputDevice d, boolean[] st, int i, boolean down, int physical) {
		if (st[i] == down) return;
		st[i] = down;
		int target = resolver().resolve(d, physical);
		if (target == GamepadBindings.UNBOUND) return;
		int player = app.emuvo.common.PlayerPorts.padPort(d);
		if (player == app.emuvo.common.PlayerPorts.NONE) return; // it waits for a place
		if (player > 0) keysOf(player).button(target, down);
		else if (!(pad != null && pad.gamepadSpecial(target, down))) padKeys.button(target, down);
	}

	/** (CTRL-002) the gamepads that played player 1 on this screen (with the on-screen buttons): device id → true */
	private final android.util.SparseBooleanArray padOne = new android.util.SparseBooleanArray();

	/**
	 * (CTRL-002) A gamepad went away (switched off, out of reach, unplugged). Android sends nothing more of its
	 * sticks, so player 1's stick held at that moment stayed held (the character kept running) until another stick
	 * moved; a remapped button's release could miss its key too (the device is gone: its assignments are not found).
	 * Player 1's gamepad lets go of everything; players 2… are let go of by PlayerPorts' listener as before.
	 */
	private void padGone(int deviceId) {
		axisKeys.remove(deviceId);
		if (!padOne.get(deviceId)) return;
		padOne.delete(deviceId);
		startHold.reset((t, d) -> padKeys.button(t, d));
		padKeys.releaseAll();
		log("n64 gamepad gone: player 1's buttons and sticks let go");
	}

	private void hidePadForGamepad() {
		if (padAutoHidden || pad == null) return;
		padAutoHidden = true;
		applyPadVisibility();
		log("n64 pad hidden: gamepad in use");
	}

	@Override
	public boolean dispatchTouchEvent(MotionEvent ev) {
		if (padAutoHidden && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
			padAutoHidden = false;
			applyPadVisibility();
		}
		return super.dispatchTouchEvent(ev);
	}

	private void releaseAll() {
		if (pad != null) pad.releaseAll();
		touchKeys.releaseAll();
		padKeys.releaseAll();
		for (int p = 1; p < portKeys.length; p++) if (portKeys[p] != null) portKeys[p].releaseAll();
		for (int i = 0; i < axisKeys.size(); i++) java.util.Arrays.fill(axisKeys.valueAt(i), false);
	}

	// ------------------------------------------------------------------ pause and states

	/** The frontend stops calling the core (its audio stream pauses); commands still run. */
	private void pauseVm() {
		N64Retro.nativeSetPaused(true);
		log("n64 core paused");
	}

	private void resumeVm() {
		N64Retro.nativeSetPaused(false);
		log("n64 core resumed");
	}

	private void showMenu() {
		if (leaving || isFinishing()) return;
		if (pauseMenu != null && pauseMenu.isShowing()) return;
		releaseAll();
		PauseMenu m = new PauseMenu(this, title, Platform.N64.title);
		m.primary("▶", app.emuvo.common.R.string.mb_pause_continue, null, null);
		// greyed until the game shows its first picture, the same on every engine (owner, 2026-11-28)
		String notYet = firstFrameLogged ? null : getString(app.emuvo.common.R.string.mb_playeng_not_started);
		if (netplay != null) notYet = getString(app.emuvo.common.R.string.mb_net_no_states);
		// one «Сохранение» for saving and loading (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html)
		m.saves(notYet, slots());
		m.primary("🎮", app.emuvo.common.R.string.mb_pause_controls, null, this::openControls);
		m.primary("⌂", app.emuvo.common.R.string.mb_pause_library, null, () -> stopGame(false));
		// both phones with the game (mode 5): lockstep netplay of Emuvo's frontend
		m.player("\uD83C\uDF10", getString(netplay != null ? app.emuvo.common.R.string.mb_net_corner_on
				: app.emuvo.common.R.string.mb_net_corner), getString(app.emuvo.common.R.string.mb_net_corner_note), this::chooseNet);
		// the second phone with the screen plays as player 2 (mode 3)
		app.emuvo.common.ScreenShare.addCorner(m, this, MbN64Stream.class, Platform.N64, title, null, guestInput);
		// «Телефон как геймпад» (owner, 2026-12-13): another phone plays from a page in its browser (QR code), the next
		// free player
		m.player("\uD83D\uDCF1", getString(app.emuvo.common.R.string.mb_phone_connect),
				getString(app.emuvo.common.R.string.mb_phone_connect_note), () -> app.emuvo.common.PhonePads.show(this, title, pad, guestInput));
		// (owner, 2026-12-13 18:01) the number of places: «−» / «+» / «Авто» beside «Кто играет» in «Игроки»
		m.playersCount(gameId, PLAYERS);
		// FEATURE-71: Undo save / Undo load, only while they can be used
		if (notYet == null) app.emuvo.common.SaveGuard.addUndo(m, this, gameId, this::slotFile, screenStart, this::undoLoad, null);
		m.item(getString(app.emuvo.common.R.string.mb_start_over), null, () -> {
			// the same way for every engine (GameSwitcher.startOver); the core reset only without a library id
			if (!app.emuvo.common.GameSwitcher.startOver(this, gameId, () -> stopGame(false))) stopGame(true);
		});
		// «Экран» (UI-49, the orientation's place): orientation, screen format, wide view of this game
		app.emuvo.common.EngineMenu.addSkinItem(m, this, pad);
		m.item(getString(app.emuvo.common.R.string.mb_sq_title), null, this::chooseScreen);
		m.item(getString(app.emuvo.common.R.string.mb_pause_settings), null, this::openAppSettings);
		m.item(getString(app.emuvo.common.R.string.mb_report_title), null, () ->
				EngineMenu.report(this, "Game: " + title + " · N64 · Mupen64Plus-Next + GLideN64"));
		// the choice runs before the dismiss callback (PauseMenu dismisses first); a slot dialog
		// keeps the game paused itself
		m.onDismiss(() -> {
			if (!leaving && !isFinishing() && !slotDialogOpen) setMenuPaused(false);
		});
		// MASTER-02-F01: after a window or screen opened from the menu, the menu again (still paused)
		m.reopenWith(this::showMenu, () -> pad == null || !pad.isEditMode());
		pauseMenu = m;
		setMenuPaused(true);
		m.show(); // logs "pause menu <title>" (MBTEST, debug builds)
	}

	/** The pause menu is open or one of its windows / screens is (MASTER-02-F01): the game stays paused. */
	private boolean menuHeld() {
		return pauseMenu != null && pauseMenu.isHeld();
	}

	private void setMenuPaused(boolean paused) {
		if (menuPaused == paused) return;
		menuPaused = paused;
		if (paused) pauseVm();
		else if (!backgrounded) resumeVm();
	}

	private boolean slotDialogOpen;

	/** Save or load: three places, each shown as used or empty; the game stays paused meanwhile. */
	private void chooseSlot(boolean save) {
		// (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html) one «Сохранение» window: every slot with its time,
		// «Сохранить» and «Загрузить» (was a window to save and another to load)
		app.emuvo.common.PauseMenu.openSlots(this, slots());
	}

	/** This game's save slots for the pause menu's «Сохранение» (slots counted from 1). */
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
			public boolean filled(int slot) {
				return hasState(slot);
			}

			@Override
			public void save(int slot) {
				slotChosen(true, slot - 1);
			}

			@Override
			public void load(int slot) {
				slotChosen(false, slot - 1);
			}

			@Override
			public void opened() {
				slotDialogOpen = true;
				setMenuPaused(true);
			}

			@Override
			public void closed() {
				slotDialogOpen = false;
				// MASTER-02-F01: opened from the pause menu, the menu comes back (still paused)
				if (!leaving && !isFinishing() && !menuHeld()) setMenuPaused(false);
			}
		};
	}

	/** A slot's «Сохранить» / «Загрузить» ({@code which} from 0): the engine's guards and questions as before. */
	private void slotChosen(boolean save, int which) {
		if (save) {
			// FEATURE-73 / FEATURE-71: a locked slot is refused, a used one copied for Undo first
			app.emuvo.common.SaveGuard.beforeSave(this, gameId, which + 1, slotFile(which + 1),
					() -> app.emuvo.common.StateConfirm.run(this, true, hasState(which + 1), which + 1, () -> saveState(which + 1)),
					() -> chooseSlot(true));
		} else {
			app.emuvo.common.StateConfirm.run(this, false, hasState(which + 1), which + 1, () -> loadState(which + 1));
		}
	}

	/** engine id kept with each slot's state (states of another engine are not loaded) */
	private static final String ENGINE_ID = "mupen64plus_next";
	/** this screen's start: an Undo Load line is offered for loads made on it (FEATURE-71) */
	private final long screenStart = System.currentTimeMillis();

	/** The slot's state file (FEATURE PACK 01), null without a game. */
	private File slotFile(int slot) {
		String p = statePath(slot);
		return p == null ? null : new File(p);
	}

	/** This game's battery saves, kept with an Undo Load restore point. */
	private File[] persistentSaves() {
		File dir = game != null ? game.savesDir(this) : null;
		File[] all = dir != null ? dir.listFiles(File::isFile) : null;
		return all != null ? all : new File[0];
	}

	/** Undo Load (FEATURE-71): the session saved just before the last load comes back. */
	private void undoLoad(app.emuvo.common.SaveGuard.Done done) {
		vmControl.execute(() -> {
			File before = gameId != null ? app.emuvo.common.SaveVault.beforeLoadState(getApplicationContext(), gameId) : null;
			boolean ok = before != null && before.isFile() && N64Retro.nativeRunning() && N64Retro.nativeLoadState(before.getAbsolutePath());
			log("n64 core undo load " + ok);
			done.done(ok);
		});
	}

	/** The slot's state file of this game exists. */
	private boolean hasState(int slot) {
		String path = statePath(slot);
		return path != null && new File(path).isFile();
	}

	/** On the control thread; the frontend takes the state between two frames. */
	private void saveState(int slot) {
		final android.content.Context appCtx = getApplicationContext();
		vmControl.execute(() -> {
			String path = statePath(slot);
			boolean ok = path != null && !app.emuvo.common.SaveVault.isLocked(appCtx, new File(path))
					&& N64Retro.nativeRunning() && N64Retro.nativeSaveState(path);
			if (path != null) app.emuvo.common.SaveGuard.saved(appCtx, gameId, slot, new File(path), ENGINE_ID, ok);
			log("n64 core state save " + slot + " " + (ok ? "ok" : "fail"));
			if (ok) savesChanged(appCtx);
			handler.post(() -> app.emuvo.common.MbNotice.show(MbN64Activity.this, ok ? app.emuvo.common.R.string.mb_state_saved
					: app.emuvo.common.R.string.mb_state_save_failed));
		});
	}

	private void loadState(int slot) {
		vmControl.execute(() -> {
			boolean exists = hasState(slot);
			// FEATURE-71: the session as it is now (and its battery save) for Undo Load
			boolean point = false;
			if (exists && gameId != null && N64Retro.nativeRunning()) {
				File before = app.emuvo.common.SaveVault.beforeLoadState(getApplicationContext(), gameId);
				point = N64Retro.nativeSaveState(before.getAbsolutePath())
						&& app.emuvo.common.SaveVault.noteBeforeLoad(getApplicationContext(), gameId, slot, "file", persistentSaves());
			}
			boolean ok = exists && N64Retro.nativeLoadState(statePath(slot));
			log("n64 core restore point " + point);
			log("n64 core state load " + slot + " " + (ok ? "ok" : "fail"));
			handler.post(() -> {
				if (ok) app.emuvo.common.MbNotice.show(MbN64Activity.this, app.emuvo.common.R.string.mb_state_loaded);
				else if (!exists) app.emuvo.common.MbNotice.show(MbN64Activity.this, app.emuvo.common.R.string.mb_state_none);
				else app.emuvo.common.MbNotice.show(MbN64Activity.this, app.emuvo.common.R.string.mb_state_failed);
			});
		});
	}

	private void saveLayout() {
		if (game == null) return;
		LayoutScope.ask(this, Platform.N64, settings,
				game.settingsFile(this), null);
	}

	private void openControls() {
		Intent i = AppScreens.intent(this, AppScreens.CONTROLS);
		if (i == null) return;
		if (game != null) i.putExtra(AppScreens.EXTRA_GAME_ID, game.id);
		try {
			startActivity(i);
			openedControls = true;
		} catch (Exception e) {
			Log.e(TAG, "controls", e);
		}
	}

	/** The pause menu's Settings: this game's settings (read again when back, as after Controls). */
	private void openAppSettings() {
		try {
			if (app.emuvo.common.EngineMenu.openGameSettings(this, gameId)) openedControls = true;
		} catch (Exception e) {
			Log.e(TAG, "settings", e);
		}
	}

	/** The core's options from the Intent (the library chose them, N64Engine.options). */
	private String[] coreOptions() {
		return coreOptions != null ? coreOptions : new String[0];
	}

	private String[] coreOptions;

	/**
	 * The pause menu's «Экран» (UI-49): this game's orientation (at once), screen format and wide
	 * view (the engine takes them at its next start: the window says so).
	 */
	private void chooseScreen() {
		if (settings == null) return;
		app.emuvo.common.CoreOptions o = app.emuvo.common.ScreenQuick.engineOptions(this, "mupen64plus_next_gles3");
		app.emuvo.common.ScreenQuick.show(this, app.emuvo.common.ScreenQuick.forGame(this, app.emuvo.common.Platform.N64,
				app.emuvo.common.ScreenFormats.kind(app.emuvo.common.Platform.N64, o, false), settings, o, this::saveSettings, null), null, null);
	}


	// ------------------------------------------------------------------ life cycle

	@Override
	protected void onStart() {
		super.onStart();
		if (backgrounded) {
			backgrounded = false;
			if (!menuPaused && !leaving) resumeVm();
			if (statsAsleep) {
				statsAsleep = false;
				handler.post(stats);
			}
		}
	}

	/** «Пульт ТВ»: the paired phone's gamepad is set up once per screen */
	private boolean remoteAttached;

	@Override
	protected void onResume() {
		super.onResume();
		if (N64Retro.loaded && gameVolume() > 0) {
			if (focus == null) focus = new app.emuvo.common.GameAudioFocus(this, on -> {
				focusOk = on;
				N64Retro.nativeSetVolume(on && !mutedForWatch ? gameVolume() : 0);
			});
			focus.take();
		}
		// Settings → the console → Graphics → «Формат экрана: С заполнением» (EngineFill)
		app.emuvo.common.EngineFill.attach(this, app.emuvo.common.Platform.N64);
		// portrait: the picture right below the see-through strip under the camera (owner 2026-12-16)
		app.emuvo.common.PortraitStrip.attach(this, app.emuvo.common.Platform.N64);
		// «Пульт ТВ» (owner 2026-12-16): on a TV with a paired phone, its gamepad of this console opens by itself
		if (!remoteAttached && pad != null) {
			remoteAttached = true;
			app.emuvo.common.RemoteLink.attach(this, app.emuvo.common.Platform.N64, title, ids -> app.emuvo.common.PhonePads.startQuiet(this, title, pad, guestInput, ids));
		}
		hideSystemBars();
		applyOrientation();
		if (openedControls && pad != null) {
			// layout, size, opacity and the gamepad assignments may have changed in the controls screen
			openedControls = false;
			// a setting read at the game's start changed there: «Restart now?» (owner, 2026-11-28)
			app.emuvo.common.RestartRequest.askIfNeeded(this, gameId, () -> stopGame(false));
			settings = loadSettings();
			if (settings != null) app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
			padResolver = null;
			pad.setup(Platform.N64, settings);
			pad.refreshLayout();
			applyPadVisibility();
		}
	}

	@Override
	protected void onPause() {
		if (focus != null) focus.leave();
		releaseAll();
		PadRumble.stopAll(this);
		super.onPause();
	}

	@Override
	protected void onStop() {
		// out of sight the game is paused (and its audio stream)
		if (!leaving && !isFinishing()) {
			backgrounded = true;
			if (!menuPaused) pauseVm();
			// the resume point, in case the app is not come back to
			if (resumeChecked) queueAutoSave("background");
		}
		super.onStop();
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);
		if (hasFocus) hideSystemBars();
		else releaseAll();
	}

	private app.emuvo.common.LoadingScreen loading;

	/** Debug builds: first frame and frames per 5 s for the tests (tools/ci). */
	private boolean noPictureShown;

	/** (PERF-005) out of sight the game is paused: no tick every 5 s in the background; onStart starts it again */
	private boolean statsAsleep;

	private final Runnable stats = new Runnable() {
		private int lastFrames, waitTicks, statTicks;

		@Override
		public void run() {
			if (isFinishing()) return;
			if (backgrounded && firstFrameLogged) {
				statsAsleep = true;
				return;
			}
			int frames = N64Retro.nativeFrames();
			if (frames > 0 && !firstFrameLogged) {
				firstFrameLogged = true;
				firstFrameAt = android.os.SystemClock.uptimeMillis();
				// while the picture is watched (frame buffer emulation on, no picture seen yet) the loading screen
				// stays: a game whose frames come black shows it, not a black screen, until it is decided
				if (loading != null && !watchingPicture()) loading.hide();
				log("n64 core first frame");
				// (owner 2026-12-20 «артқа қайтару барлық эмуляторда») a state every 2 s, the last ten kept: Rewind goes back through them
				if (rewind == null && app.emuvo.common.CoarseRewind.enabled()) {
					rewind = new app.emuvo.common.CoarseRewind(MbN64Activity.this, gameId, 10, 2000, vmControl,
							new app.emuvo.common.CoarseRewind.States() {
								@Override public boolean save(String path) { return N64Retro.nativeRunning() && N64Retro.nativeSaveState(path); }
								@Override public boolean load(String path) { return N64Retro.nativeRunning() && N64Retro.nativeLoadState(path); }
							}, () -> !menuPaused && !backgrounded && !leaving);
					rewind.start();
				}
			}
			if (firstFrameLogged && frames != lastFrames) {
				String st = N64Retro.nativeStats();
				log("n64 core frames " + frames + " (+" + (frames - lastFrames) + ") target " + N64Retro.nativeTargetFps()
						+ " fps " + st
						// (PERF-001) the PSS only where the line is written (debug): Debug.getPss walks every mapping
						// of the process on this screen's main thread, where touches are handled
						+ (app.emuvo.common.BuildConfig.DEBUG && ++statTicks % 6 == 0 ? " pssMb=" + android.os.Debug.getPss() / 1024 : ""));
				checkBlackPicture(st);
				if (loading != null && !watchingPicture()) loading.hide();
				endSilentWatch();
			}
			lastFrames = frames;
			// (owner, 2026-12-12: Kraken64, no frame at all) no frame in the first 6 s on the fast HLE RSP: a game
			// with its own RSP programs. Marked once; it starts again at once on the low-level RSP (cxd4).
			if (!firstFrameLogged && !lleFallbackDone && netplay == null && gameId != null && rspIsHle()
					&& waitTicks + 1 >= 6 && !leaving && !menuPaused && !backgrounded) {
				lleFallbackDone = true;
				app.emuvo.common.N64Picture.markLle(getApplicationContext(), gameId);
				log("n64 no frame in 6 s on the HLE RSP: low-level RSP (cxd4) for this game, restarting");
				if (!app.emuvo.common.GameSwitcher.restart(MbN64Activity.this, gameId, () -> stopGame(false))) stopGame(false);
			}
			// the core starts the machine on its own thread: a disc or BIOS it cannot read shows no
			// error to this screen, only no picture. Say so once instead of a silent black screen.
			if (!firstFrameLogged && !noPictureShown && ++waitTicks == 45 && !leaving && !menuPaused && !backgrounded) {
				noPictureShown = true;
				log("n64 core no picture after 45 s");
				MbNotice.toast(MbN64Activity.this, app.emuvo.common.R.string.mb_n64_no_picture, true);
			}
			// every second while the picture is watched (its decision, the loading screen), then every 5 s
			handler.postDelayed(this, !firstFrameLogged || watchingPicture() ? 1000 : 5000);
		}
	};

	// ------------------------------------------------------------------ a picture GLideN64 leaves black

	/** a coloured pixel was seen since the start: the frame buffer emulation draws this game */
	private boolean pictureSeen;
	/** seconds with the game's sound and frames but only black pixels, since the start */
	private int blackWithSound;
	private boolean fbFallbackDone, lleFallbackDone;
	private long firstFrameAt;

	/** the game's picture was checked at an earlier start (N64Picture.pictureOk): not watched again */
	private boolean pictureOkBefore;
	/** this start went on from the last session's resume point: never started over by the watch */
	private volatile boolean resumedFromPoint;
	/** the game sound is held back while the picture is watched (the loading screen shows) */
	private volatile boolean mutedForWatch;
	/** another app's music stops for the game, a call silences it (as in the other systems) */
	private volatile boolean focusOk = true;
	private app.emuvo.common.GameAudioFocus focus;

	private int gameVolume() {
		return getIntent().getIntExtra(app.emuvo.common.GameExtras.VOLUME, 100);
	}

	/**
	 * (owner, 2026-12-13: «алғаш ашылғанда ойын қалағанынша загрузка экраны тұрады звуксыз, сосын басынан ашылады
	 * звугымен») The watch is over: a picture seen at once (in 3 s) — the game goes on, its sound on; a picture seen
	 * later (a long black intro) — the game starts over from its beginning, now with its sound; either way it is not
	 * watched at later starts. (A black picture with sound: checkBlackPicture starts it over without the emulation.)
	 */
	private void endSilentWatch() {
		if (!mutedForWatch || watchingPicture() || fbFallbackDone) return;
		mutedForWatch = false;
		if (pictureSeen) {
			app.emuvo.common.N64Picture.markPictureOk(getApplicationContext(), gameId);
			long after = firstFrameAt == 0 ? 0 : android.os.SystemClock.uptimeMillis() - firstFrameAt;
			if (after > 3000 && !leaving && !resumedFromPoint) {
				log("n64 picture checked after " + after + " ms: the game starts over with its sound");
				vmControl.execute(N64Retro::nativeReset);
			} else {
				log("n64 picture checked after " + after + " ms: sound on");
			}
		} else {
			log("n64 picture watch over without a coloured frame: sound on");
		}
		N64Retro.nativeSetVolume(focusOk ? gameVolume() : 0);
	}

	/** the picture is still being decided: frame buffer emulation on, no coloured pixel yet, at most 30 s */
	private boolean watchingPicture() {
		return !pictureSeen && !pictureOkBefore && !fbFallbackDone && gameId != null && netplay == null && fbEmulationOn()
				&& (firstFrameAt == 0 || android.os.SystemClock.uptimeMillis() - firstFrameAt < 30_000);
	}

	/** this start runs the fast HLE RSP (Emuvo's default; homebrew runs cxd4) */
	private boolean rspIsHle() {
		String[] o = coreOptions();
		for (int i = 0; i + 1 < o.length; i += 2) {
			if ("mupen64plus-rsp-plugin".equals(o[i])) return "hle".equals(o[i + 1]);
		}
		return true;
	}

	/**
	 * (owner, 2026-12-12) Some games (SM64 Multiplayer 1.4) run with sound at full speed while GLideN64's frame buffer
	 * emulation draws every frame black. When the game has played sound for about 15 s (checked every second) and not one coloured pixel was
	 * in its frames since the start (an 8 x 8 grid of points over each sampled frame, libmbn64's "lit="), the game is marked
	 * (N64Picture) and started again from where it is, now with the emulation off. A picture seen once ends the
	 * watch, so dark scenes later never count; commercial games' black intros end long before (Perfect Dark: 10 s).
	 */
	private void checkBlackPicture(String stats) {
		if (!watchingPicture() || stats == null) return;
		java.util.regex.Matcher px = java.util.regex.Pattern.compile(" px=([0-9a-f,]+)").matcher(stats);
		java.util.regex.Matcher rms = java.util.regex.Pattern.compile(" rms=(\\d+)").matcher(stats);
		java.util.regex.Matcher hw = java.util.regex.Pattern.compile(" vr=hw(\\d+)").matcher(stats);
		if (!px.find() || !rms.find() || !hw.find()) return; // an older frontend: no watch
		// any colour in the 8 x 8 grid over the frame ("lit=N/64"; an older frontend: its five points)
		java.util.regex.Matcher lit = java.util.regex.Pattern.compile(" lit=(\\d+)/").matcher(stats);
		if (lit.find()) {
			if (Integer.parseInt(lit.group(1)) > 0) {
				pictureSeen = true;
				return;
			}
		} else {
			for (String p : px.group(1).split(",")) {
				if (!p.isEmpty() && !p.matches("0+")) {
					pictureSeen = true;
					return;
				}
			}
		}
		if (menuPaused || backgrounded || leaving) return;
		if (Integer.parseInt(hw.group(1)) <= 0 || Integer.parseInt(rms.group(1)) < 100) return;
		if (++blackWithSound < 15) return;
		fbFallbackDone = true;
		app.emuvo.common.N64Picture.markFbOff(getApplicationContext(), gameId);
		log("n64 picture black with sound for 15 s: frame buffer emulation off for this game, starting over");
		// (owner, 2026-12-13) from its beginning, with its sound (the watch ran silent)
		if (!app.emuvo.common.GameSwitcher.startOver(this, gameId, () -> stopGame(false))) stopGame(false);
	}

	/** this start runs with GLideN64's frame buffer emulation (the core's default: on) */
	private boolean fbEmulationOn() {
		String[] o = coreOptions();
		for (int i = 0; i + 1 < o.length; i += 2) {
			if (app.emuvo.common.N64Picture.FB_EMULATION.equals(o[i])) return !"False".equalsIgnoreCase(o[i + 1]);
		}
		return true;
	}

	// ------------------------------------------------------------------ both phones with the game (netplay)

	private File netplayFile() {
		return new File(getFilesDir(), "n64-netplay.txt");
	}

	private String[] takeNetplay() {
		File f = netplayFile();
		if (!f.isFile()) return null;
		try {
			String t = app.emuvo.common.LanPair.readText(f);
			if (t == null) return null;
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			String[] p = t.split(" ", -1);
			if (p.length == 3 && p[2].equals(gameId == null ? "" : gameId)) return new String[]{p[0], p[1]};
		} catch (Exception e) {
			Log.w(TAG, "netplay file", e);
		}
		return null;
	}

	private void chooseNet() {
		if (netplay != null) {
			int state = N64Retro.loaded ? N64Retro.nativeNetState() : 0;
			String msg = state == 1 ? getString("host".equals(netplay[0]) ? app.emuvo.common.R.string.mb_net_on_host
					: app.emuvo.common.R.string.mb_net_on_guest) : getString(app.emuvo.common.R.string.mb_net_left);
			// (owner, 2026-12-13 18:17) the window of the mockup: how it goes and «Выйти» on the left, how it works on the right
			app.emuvo.common.NetWindow.show(this, title, msg, true, null, null, () -> stopGame(false));
			return;
		}
		app.emuvo.common.NetWindow.show(this, title, null, true, () -> startNetGame("host", ""), () -> app.emuvo.common.LanGames.find(this, NET_SERVICE, NET_PORT, app.emuvo.common.R.string.mb_net_found,
				(h, port) -> startNetGame("join", h)), null);
	}


	/** the game starts again from the beginning on this phone, waiting for / joining the other one */
	private void startNetGame(String role, String host) {
		log("n64 netplay: " + role + " " + host);
		try (java.io.FileOutputStream out = new java.io.FileOutputStream(netplayFile())) {
			out.write((role + " " + host + " " + (gameId == null ? "" : gameId)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		} catch (java.io.IOException e) {
			Log.w(TAG, "netplay file", e);
			return;
		}
		if (!app.emuvo.common.GameSwitcher.startOver(this, gameId, () -> stopGame(false))) {
			//noinspection ResultOfMethodCallIgnored
			netplayFile().delete();
		}
	}

	/**
	 * On the start thread, before the game: the host waits (announced on the network) for the
	 * guest, the guest connects; both check the game file (its size). Then the socket goes to the
	 * frontend. Nothing within the time: the game runs alone.
	 */
	private void connectNet() {
		boolean host = "host".equals(netplay[0]);
		String key = app.emuvo.common.LanPair.fileKey(this, gamePath);
		NetLobbyEvents ev = new NetLobbyEvents();
		app.emuvo.common.NetLobby.Result r = null;
		try {
			if (host) {
				runOnUiThread(() -> {
					netNsd = app.emuvo.common.LanGames.register(this, NET_SERVICE, title, NET_PORT);
					MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_waiting_ip, app.emuvo.common.LanGames.localAddress()));
				});
				// (owner, 2026-12-13) as many phones as the game has players: the host starts once all are in, or a while
				// after the last one came
				r = app.emuvo.common.NetLobby.host(NET_PORT, "EMUVO-N64", key, PLAYERS, ev);
				if (r == null) throw new java.io.IOException("nobody came");
			} else {
				r = app.emuvo.common.NetLobby.join(netplay[1], NET_PORT, "EMUVO-N64", key, ev);
				if (r == null) {
					netplay = null; // another game file (told)
					return;
				}
			}
			int[] fds = new int[r.sockets.length];
			for (int i = 0; i < fds.length; i++) fds[i] = android.os.ParcelFileDescriptor.fromSocket(r.sockets[i]).detachFd();
			// (owner, 2026-12-13: netplay and streaming together) the game's ports: this phone plays its own and
			// its share of the rest — its gamepads and the phones watching it take those
			int netPorts = Math.max(r.players, PLAYERS);
			try {
				N64Retro.nativeNetStartMany(fds, r.localPort, r.players, netPorts);
				int[] share = app.emuvo.common.PlayerPorts.netShare(r.players, netPorts, r.localPort);
				java.util.List<Integer> extra = new java.util.ArrayList<>();
				for (int p : share) if (p != r.localPort) extra.add(p);
				int[] ex = new int[extra.size()];
				for (int i = 0; i < ex.length; i++) ex[i] = extra.get(i);
				app.emuvo.common.PlayerPorts.setAllowed(ex);
				app.emuvo.common.PlayerPorts.setNet(r.players, netPorts, r.localPort, null); // («Игроки» shows who plays where)
			} catch (UnsatisfiedLinkError e) {
				// an engine library from before more phones: two only
				N64Retro.nativeNetStart(fds[0], r.localPort == 0 ? 0 : 1);
				app.emuvo.common.PlayerPorts.setAllowed(new int[0]);
			}
			String peers = android.text.TextUtils.join(", ", r.peers);
			log("n64 netplay: connected " + peers + " as port " + r.localPort + " of " + r.players);
			runOnUiThread(() -> MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connected, peers)));
			handler.postDelayed(netWatch, 2000);
		} catch (Exception e) {
			log("n64 netplay: " + e);
			netplay = null;
			if (r != null) {
				for (java.net.Socket s : r.sockets) {
					try {
						s.close();
					} catch (java.io.IOException ignored) {
					}
				}
			}
			runOnUiThread(() -> MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_failed)));
		} finally {
			runOnUiThread(() -> {
				app.emuvo.common.LanGames.unregister(this, netNsd);
				netNsd = null;
			});
		}
	}

	/** the gathering's notices: each phone that came (host), another game file */
	private final class NetLobbyEvents implements app.emuvo.common.NetLobby.Events {
		@Override
		public void onJoined(String peer, int players) {
			log("n64 netplay: " + peer + " came (" + players + " players)");
			runOnUiThread(() -> MbNotice.show(MbN64Activity.this, getString(app.emuvo.common.R.string.mb_net_connected, peer)));
		}

		@Override
		public void onOtherFile() {
			log("n64 netplay: other file");
			runOnUiThread(() -> MbNotice.show(MbN64Activity.this, getString(app.emuvo.common.R.string.mb_net_other_file)));
		}

		@Override
		public boolean leaving() {
			return leaving;
		}
	}

	/** the other phone left: told once */
	private final Runnable netWatch = new Runnable() {
		@Override
		public void run() {
			if (leaving || netplay == null || !N64Retro.loaded) return;
			if (N64Retro.nativeNetState() == 2) {
				if (!netEndedShown) MbNotice.show(MbN64Activity.this, getString(app.emuvo.common.R.string.mb_net_left));
				netEndedShown = true;
				return;
			}
			handler.postDelayed(this, 2000);
		}
	};

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		super.onActivityResult(requestCode, resultCode, data);
		app.emuvo.common.ScreenShare.onResult(this, requestCode, resultCode, data, surfaceView);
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
		if (a == app.emuvo.common.PadPlus.HK_QUICK_SAVE) app.emuvo.common.SaveGuard.beforeSave(this, gameId, slot, slotFile(slot), () -> saveState(slot), () -> chooseSlot(true));
		else if (hasState(slot)) loadState(slot);
		else app.emuvo.common.MbNotice.show(this, app.emuvo.common.R.string.mb_state_none);
		return true;
	}

	@Override
	protected void onDestroy() {
		if (rewind != null) rewind.stop();
		if (tvHost != null) {
			tvHost.release();
			tvHost = null;
		}
		if (perf != null) perf.stop();
		handler.removeCallbacksAndMessages(null);
		if (pauseMenu != null && pauseMenu.isShowing()) {
			leaving = true;
			pauseMenu.dismiss();
		}
		N64Retro.clearListener(this);
		if (testReceiver != null) {
			try {
				unregisterReceiver(testReceiver);
			} catch (RuntimeException ignored) {
			}
			testReceiver = null;
		}
		boolean finishing = isFinishing();
		if (finishing && active == this) app.emuvo.common.ScreenShare.stop(this);
		super.onDestroy();
		if (!finishing) return; // a recreate keeps the engine and its VM
		leaving = true;
		// (CORE-NIN-001) a newer screen of this process owns the frontend now (handOver() already asked the old game
		// to stop): a second stop from here came after the new game's nativeStart and ended that game at once.
		// A screen that never became the active one (no engine, file missing) has no game to stop either.
		boolean owner = active == this;
		// (as on Dreamcast) the newer screen runs the same game: its playing marker stays
		boolean sameGameGoesOn = !owner && active != null && gameId != null && gameId.equals(active.gameId);
		if (gameId != null && !sameGameGoesOn) PlayingMarker.set(this, gameId, false);
		if (N64Retro.loaded && owner) vmControl.execute(N64Retro::nativeStop);
		vmControl.shutdown();
		if (active != this) return; // handed over: the process belongs to the new screen
		active = null;
		EngineSession.N64.closing(this);
		// the process ends once the game has stopped (or did not in time): the next game gets a
		// fresh core, and nothing of this one (JIT caches, fast-memory reservations) stays in memory
		new Thread(() -> {
			try {
				vmControl.awaitTermination(AUTO_SAVE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
			} catch (InterruptedException ignored) {
			}
			if (N64Retro.loaded && !N64Retro.nativeJoin((int) VM_STOP_WAIT_MS)) Log.w(TAG, "the game did not stop in " + VM_STOP_WAIT_MS + " ms");
			// the session file keeps this pid: a launch waits until the process is gone
			// (N64Engine.waitForPreviousSession)
			log("n64 engine process end");
			android.os.Process.killProcess(android.os.Process.myPid());
		}, "n64-exit").start();
	}
}
