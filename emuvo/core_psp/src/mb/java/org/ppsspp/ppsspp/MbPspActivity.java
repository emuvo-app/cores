/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package org.ppsspp.ppsspp;

import app.emuvo.common.MbNotice;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.File;

import app.emuvo.common.GamepadBindings;
import app.emuvo.common.GamepadView;
import app.emuvo.common.PauseMenu;
import app.emuvo.common.Platform;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.GameRef;
import app.emuvo.common.GameExtras;
import app.emuvo.common.EngineSession;
import app.emuvo.common.PspFiles;
import app.emuvo.common.AppScreens;
import app.emuvo.common.DataChanged;
import app.emuvo.common.EngineMenu;
import app.emuvo.common.LayoutScope;
import app.emuvo.common.MemProbe;
import app.emuvo.common.PerfOverlay;
import app.emuvo.common.PlayingMarker;
import app.emuvo.common.StartHold;
import app.emuvo.common.SystemFiles;

/**
 * Emuvo's PSP game screen around the official PPSSPP engine: PPSSPP's own activity (surface,
 * emulation thread, audio, life cycle) boots straight into the game of the intent, and on top of
 * it Emuvo shows its own PSP pad, the ⋮ button and the common pause menu. PPSSPP's menus are
 * never reached from here: Back, Menu, Esc and the gamepad's Home open Emuvo's menu.
 *
 * Intent: data = the game file (PPSSPP's shortcut boot), extras mb_game_path, mb_game_id
 * (Emuvo library id), mb_memstick (memory stick root), mb_title. A game kept only in the
 * Emuvo folder comes as mb_game_uri (content:// document URI, also the data) instead of
 * mb_game_path; PPSSPP opens content URIs itself (Path CONTENT_URI, Android_OpenContentUriFd).
 */
public class MbPspActivity extends PpssppActivity implements MbBridge.Listener {
	@androidx.annotation.Nullable private app.emuvo.common.SecondScreen.Host tvHost;
	private static final String TAG = "MbPspActivity";

	public static final String EXTRA_GAME_PATH = "mb_game_path";
	/** content:// URI of a game kept only in the Emuvo folder (instead of mb_game_path) */
	public static final String EXTRA_GAME_URI = "mb_game_uri";
	public static final String EXTRA_GAME_ID = "mb_game_id";
	public static final String EXTRA_MEMSTICK = "mb_memstick";
	public static final String EXTRA_TITLE = "mb_title";
	/** boolean: frame timing lines ("psp perf ...", MBTEST) also in release builds */
	public static final String EXTRA_PERF = "mb_perf";

	/** in the main process (app module) */

	/** Quick save / quick load slot */
	private static final int SLOT = 0;
	/** Save places offered in the menu (slot 0 is the one used before, kept as "Slot 1"). */
	private static final int SLOTS = 5; // (owner, 2026-12-15: 5 slots, was 3)
	/** How long to wait for MbBridge's onGameStopped before closing anyway */
	private static final long STOP_TIMEOUT_MS = 4000;
	/**
	 * PPSSPP's slot (0-based, as SaveState::SaveSlot) of Emuvo's automatic resume point: the
	 * menu's slots are 0..2, PPSSPP's own slot list (never shown here) 0..4; file
	 * PSP/PPSSPP_STATE/&lt;disc id&gt;_&lt;version&gt;_9.ppst, per game.
	 */
	private static final int AUTO_SLOT = 9;
	private volatile app.emuvo.common.CoarseRewind rewind;

	/** PPSSPP's slot (20-29) of a rewind ring file r<i>.state */
	private static int pspRewindSlot(String path) {
		String n = new File(path).getName().replaceAll("[^0-9]", "");
		return 20 + (n.isEmpty() ? 0 : Integer.parseInt(n) % 10);
	}
	/** onPause waits this long (UI thread) for the resume point, before PPSSPP stops its render loop */
	private static final long AUTO_SAVE_WAIT_MS = 3000;
	/** Library waits this long for the resume point before the game is stopped anyway */
	private static final long LEAVE_SAVE_WAIT_MS = 8000;
	/** saved state: the next boot (Start over's engine restart) does not load the resume point */
	private static final String STATE_SKIP_RESUME = "mb_skip_resume";
	/** the screen is recreated by an in-place restart (the ad-hoc choice): the loading screen again */
	private static final String STATE_RESTART_HERE = "mb_restart_here";
	/** (REPAIR-01C/03) the resume point was already looked for in this game's session (kept over a recreate) */
	private static final String STATE_RESUME_CHECKED = "mb_resume_checked";
	/** (R03, QA m1) the pause menu (or a window opened from it, e.g. an ad at the break) was open when the screen was saved */
	private static final String STATE_MENU_OPEN = "mb_menu_open";
	private boolean restartingHere;

	private static final int AFTER_STOP_NONE = 0, AFTER_STOP_LIBRARY = 1, AFTER_STOP_RESTART = 2;

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Runnable stopTimeout = this::afterStop;
	private final Runnable leaveSaveTimeout = () -> {
		log("psp engine autosave leave timeout");
		leaveSaved();
	};

	private String gameId, title, gamePath, gameUri, memstick;
	private GameRef game;
	private RetroSettings settings;
	private MbPspKeys keys;
	private FrameLayout overlay;
	private GamepadView pad;
	private final StartHold startHold = new StartHold();
	private MbStickView stick;
	private PauseMenu pauseMenu;
	/** the pad is hidden because a physical gamepad is in use; a touch shows it again */
	private boolean padAutoHidden;
	private boolean openedControls;
	private int afterStop = AFTER_STOP_NONE;
	private boolean closing;
	private app.emuvo.common.LoadingScreen loading;

	/** a game runs (onGameStarted .. onGameStopped) */
	private boolean gameRunning;
	/** (CORE-PS-002) the game of this screen booted at least once (onGameStarted came, or it was already running) */
	private boolean everStarted;
	/** the resume point was looked for at this game's first start (autosaves only after that) */
	private boolean resumeChecked;
	/** the resume point is being loaded: the loading screen stays until the game has drawn its own frames again */
	private volatile boolean resumePending;
	/** the next game start does not load the resume point (Start over) */
	private boolean skipResume;
	/** Library chosen: the resume point is being written, then the game stops */
	private boolean leaveSaving;
	/** what follows the resume point written by leaveSaving: the library, or the game again in this screen */
	private int leaveThen = AFTER_STOP_LIBRARY;

	private static void log(String msg) {
		if (app.emuvo.common.BuildConfig.DEBUG) Log.d("MBTEST", msg);
	}

	// ------------------------------------------------------------------ start

	@Override
	public void onCreate(Bundle savedInstanceState) {
		turnOrientation = getResources().getConfiguration().orientation; // (MANUAL-01) the orientation it starts in
		// Start over restarts the engine by recreating this screen: that boot starts from the beginning
		skipResume = savedInstanceState != null && savedInstanceState.getBoolean(STATE_SKIP_RESUME, false);
		// before PPSSPP's onCreate: NativeApp.init reads memstick_dir.txt and the boot file
		prepareIntent(getIntent());
		// embedded mode (no PPSSPP menus, game end -> onGameStopped) must be on before the engine starts
		MbBridge.setListener(this);
		if (PpssppActivity.libraryLoaded) {
			// frame timing recorder: always in debug builds, else on request (extra, or the
			// system property debug.emuvo.pspperf=1 read by the engine itself)
			MbBridge.setPerfEnabled(app.emuvo.common.BuildConfig.DEBUG
					|| (getIntent() != null && getIntent().getBooleanExtra(EXTRA_PERF, false)));
		}
		super.onCreate(savedInstanceState);
		app.emuvo.common.ProcessRules.check(this);
		app.emuvo.common.DataChanged.watch(getApplication());
		log("psp engine activity create");
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		keys = new MbPspKeys();
		readGame(getIntent());
		buildOverlay();
		// added after PPSSPP's own callback, so it runs first: Back never reaches PPSSPP's menus
		getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
			@Override
			public void handleOnBackPressed() {
				if (pad != null && pad.isEditMode()) {
					pad.setEditMode(false);
					placeStick();
					saveLayout();
				} else {
					showMenu();
				}
			}
		});
		hideSystemBars();
		// the only orientation request (PPSSPP's own ScreenRotation is not applied when embedded)
		applyOrientation();
		if (gamePath != null && !new File(gamePath).isFile()) {
			Log.w(TAG, "game file missing: " + gamePath);
			MbNotice.toast(this, R.string.mb_psp_game_missing, true);
			closeEngine();
		} else if (gamePath == null && gameUri != null) {
			// a game kept only in the Emuvo folder: PPSSPP opens the document itself. The check
			// is a provider call: off the main thread (the launcher checked the document already)
			final String uri = gameUri;
			new Thread(() -> {
				boolean ok = folderGameReadable(uri);
				runOnUiThread(() -> {
					if (ok) {
						log("psp game file from folder " + uri);
					} else if (!isFinishing() && !isDestroyed()) {
						Log.w(TAG, "folder game cannot be opened: " + uri);
						MbNotice.toast(this, R.string.mb_psp_game_missing, true);
						closeEngine();
					}
				});
			}, "mb-psp-check").start();
		}
		// Emuvo's loading screen until the game draws (no black screen while PPSSPP starts)
		boolean again = savedInstanceState != null && savedInstanceState.getBoolean(STATE_RESTART_HERE, false);
		if ((savedInstanceState == null || again) && !isFinishing()) {
			loading = app.emuvo.common.LoadingScreen.show(this, Platform.PSP, title, gameId);
		}
		// «Играть» on a game with «Продолжить»: from the start, the resume point is not loaded
		if (savedInstanceState == null && app.emuvo.common.FreshStart.take(this, gameId)) skipResume = true;
		if (gameId != null) PlayingMarker.set(this, gameId, true);
		// (REPAIR-01C/03) the system recreated this screen while the engine kept the game (same :ppsspp
		// process, e.g. back from the launcher, w871/w873): onGameStarted does not come again
		if (savedInstanceState != null && !again && !skipResume) reattachRunningGame(savedInstanceState);
		// one PSP game screen at a time: a launch waits until this one has shut its engine down
		EngineSession.PSP.opened(this);
		registerTestReceiver();
	}

	/**
	 * (REPAIR-01C/03) A recreated screen takes the running game from the engine itself: without this
	 * gameRunning stays false — «Сохранение» greyed («Игра ещё запускается»), no resume point on
	 * onPause, Library leaves without writing it, ad-hoc presence stopped.
	 */
	private void reattachRunningGame(Bundle state) {
		if (!PpssppActivity.libraryLoaded) return;
		String id;
		try {
			id = MbBridge.gameId();
		} catch (UnsatisfiedLinkError e) {
			return;
		}
		if (id == null || id.isEmpty()) return;
		gameRunning = true;
		everStarted = true;
		resumeChecked = state.getBoolean(STATE_RESUME_CHECKED, true);
		log("psp engine game " + id + " still running (screen recreated)");
		// a menu open in the old screen was dismissed without resuming (onDestroy). (R03, QA m1) It comes back
		// here and the game stays paused (e.g. an ad shown at the menu's break while the system recreated this
		// screen: the player returns to the menu, not to a running game); no menu then: the game goes on
		if (state.getBoolean(STATE_MENU_OPEN, false)) {
			setPaused(true);
			log("psp engine menu again (screen recreated)");
			handler.post(() -> {
				if (!isDestroyed()) showMenu();
			});
		} else {
			setPaused(false);
		}
		registerAdhocHost();
		adhocSince = android.os.SystemClock.elapsedRealtime();
		handler.removeCallbacks(adhocAuto);
		handler.postDelayed(adhocAuto, ADHOC_AUTO_MS);
	}

	/** The folder document can be opened for reading (folder still there, permission held). */
	private boolean folderGameReadable(String uri) {
		try (android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(Uri.parse(uri), "r")) {
			return pfd != null;
		} catch (Exception e) {
			Log.w(TAG, "folder game", e);
			return false;
		}
	}

	/**
	 * The game file becomes the intent's data (PPSSPP's own shortcut boot, parsed in its
	 * onCreate), and the memory stick is given to PPSSPP the way its own app remembers a chosen
	 * folder: the file memstick_dir.txt in the app's files dir (UI/NativeApp.cpp NativeInit reads
	 * g_Config.internalDataDirectory / "memstick_dir.txt", internalDataDirectory = the dataDir
	 * passed to NativeApp.init = getFilesDir()). It is read only when the engine starts
	 * (PpssppActivity.Initialize), which happens on every launch because the screen always closes
	 * with a full engine shutdown (see closeEngine).
	 */
	private void prepareIntent(Intent in) {
		if (in == null) return;
		String path = in.getStringExtra(EXTRA_GAME_PATH);
		String uri = in.getStringExtra(EXTRA_GAME_URI);
		if (in.getData() == null && path != null) in.setData(Uri.fromFile(new File(path)));
		else if (in.getData() == null && uri != null) in.setData(Uri.parse(uri));
		String memstick = in.getStringExtra(EXTRA_MEMSTICK);
		// always written when given: a stale file (e.g. the old standalone integration's, pointing at
		// the external files root) must never win
		if (memstick != null && !memstick.isEmpty()) {
			//noinspection ResultOfMethodCallIgnored
			new File(memstick, "PSP/SYSTEM").mkdirs();
			if (MbBridge.prepare(this, memstick)) log("psp memstick " + memstick);
			// the ad-hoc choice (also written by the launcher): an in-place restart needs it here
			if (app.emuvo.common.PspAdhoc.applyToIni(this, new File(memstick, "PSP/SYSTEM/ppsspp.ini"))) {
				log("psp adhoc ini " + app.emuvo.common.PspAdhoc.mode(this));
			}
		}
	}

	private void readGame(Intent in) {
		gameId = in.getStringExtra(EXTRA_GAME_ID);
		// (owner, 2026-12-13) a game without any picture gets one from its own screen (CoverSnap)
		app.emuvo.common.CoverSnap.schedule(this, gameId);
		memstick = in.getStringExtra(EXTRA_MEMSTICK);
		gamePath = in.getStringExtra(EXTRA_GAME_PATH);
		gameUri = in.getStringExtra(EXTRA_GAME_URI);
		Uri data = in.getData();
		if (gamePath == null && data != null && "file".equals(data.getScheme())) gamePath = data.getPath();
		if (gamePath == null && gameUri == null && data != null && "content".equals(data.getScheme())) gameUri = data.toString();
		game = null;
		try {
			if (gameId != null) game = new GameRef(gameId, title);
		} catch (Exception e) {
			Log.w(TAG, "library", e);
		}
		title = in.getStringExtra(EXTRA_TITLE);
		if (title == null && game != null) title = game.title;
		if (title == null && gamePath != null) title = new File(gamePath).getName();
		if (title == null) title = Platform.PSP.title;
		settings = loadSettings();
		if (settings != null) app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
	}

	private RetroSettings loadSettings() {
		if (game != null) {
			try {
				return RetroSettings.load(game.settingsFile(this), Platform.PSP);
			} catch (Exception e) {
				Log.w(TAG, "settings", e);
			}
		}
		RetroSettings s = new RetroSettings();
		s.orientation = RetroSettings.ORIENTATION_LANDSCAPE;
		return s;
	}

	/** Moved / resized buttons: only this game or all PSP games. */
	private void saveLayout() {
		if (game == null) return;
		LayoutScope.ask(this, Platform.PSP, settings,
				game.settingsFile(this), null);
	}

	/** PPSSPP's slot of the Undo Load restore point (FEATURE-71): not one of the menu's three */
	private static final int UNDO_SLOT = 8;
	private static final String ENGINE_ID = "ppsspp";
	/** this screen's start: an Undo Load line is offered for loads made on it (FEATURE-71) */
	private final long screenStart = System.currentTimeMillis();

	/**
	 * The running game's state file of a menu slot (1-based): &lt;memory stick&gt;/PSP/PPSSPP_STATE/
	 * &lt;disc id&gt;_&lt;version&gt;_&lt;slot-1&gt;.ppst (SaveState::GenerateSaveSlotPath); null if there is none yet.
	 */
	private File slotFile(int slot) {
		String disc = MbBridge.gameId();
		if (memstick == null || memstick.isEmpty() || disc == null || disc.isEmpty()) return null;
		File[] files = new File(memstick, "PSP/PPSSPP_STATE").listFiles();
		if (files == null) return null;
		String tail = "_" + (slot - 1) + ".ppst";
		for (File f : files) {
			String n = f.getName();
			if (n.startsWith(disc + "_") && n.endsWith(tail) && !n.contains(".undo.")) return f;
		}
		return null;
	}

	/** Save or load: three places, each shown as used or empty. */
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
				return MbBridge.hasState(slot - 1);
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
		if (save) {
			// FEATURE-73 / FEATURE-71: a locked slot is refused, a used one copied for Undo first
			app.emuvo.common.SaveGuard.beforeSave(this, gameId, which + 1, slotFile(which + 1),
					() -> app.emuvo.common.StateConfirm.run(this, true, MbBridge.hasState(which), which + 1, () -> MbBridge.saveState(which)),
					() -> chooseSlot(true));
		} else {
			app.emuvo.common.StateConfirm.run(this, false, MbBridge.hasState(which), which + 1, () -> loadWithRestorePoint(which));
		}
	}

	/**
	 * FEATURE-71: the session as it is now goes into PPSSPP's restore point slot first (waited for,
	 * off the main thread), then the slot is loaded; without a restore point the load goes on and
	 * says Undo is not possible.
	 */
	private void loadWithRestorePoint(int which) {
		final android.content.Context appCtx = getApplicationContext();
		new Thread(() -> {
			boolean point = false;
			if (gameId != null && MbBridge.hasState(which)) {
				long since = MbBridge.stateResultCount();
				MbBridge.saveState(UNDO_SLOT);
				Boolean r = MbBridge.awaitStateResult("save", UNDO_SLOT, since, 15000);
				point = r != null && r && app.emuvo.common.SaveVault.noteBeforeLoad(appCtx, gameId, which + 1, "engine-slot-" + UNDO_SLOT);
			}
			log("psp engine restore point " + point);
			final boolean withUndo = point;
			handler.post(() -> {
				if (!withUndo) app.emuvo.common.MbNotice.show(MbPspActivity.this, app.emuvo.common.R.string.mb_fp_no_restore_point);
				MbBridge.loadState(which);
			});
		}, "mb-psp-restore-point").start();
	}

	/** Undo Load (FEATURE-71): PPSSPP loads the restore point slot. */
	private void undoLoad(app.emuvo.common.SaveGuard.Done done) {
		new Thread(() -> {
			long since = MbBridge.stateResultCount();
			MbBridge.loadState(UNDO_SLOT);
			Boolean r = MbBridge.awaitStateResult("load", UNDO_SLOT, since, 15000);
			log("psp engine undo load " + r);
			done.done(r != null && r);
		}, "mb-psp-undo-load").start();
	}

	/** Debug test (tools/ci/save-protect-test.sh): the menu's paths without the questions. */
	private android.content.BroadcastReceiver testReceiver;

	private void registerTestReceiver() {
		if (!app.emuvo.common.BuildConfig.DEBUG) return;
		testReceiver = new android.content.BroadcastReceiver() {
			@Override
			public void onReceive(android.content.Context c, Intent i) {
				String cmd = i.getStringExtra("cmd");
				int slot = i.getIntExtra("slot", 1);
				if (cmd == null) return;
				log("psp test " + cmd + " " + slot);
				switch (cmd) {
					case "save":
						new Thread(() -> {
							File f = slotFile(slot);
							app.emuvo.common.SaveVault.enforceLock(MbPspActivity.this, gameId, slot, f != null ? f : new File("/nonexistent"));
							app.emuvo.common.SaveVault.Result r = f == null ? app.emuvo.common.SaveVault.Result.NOTHING
									: app.emuvo.common.SaveVault.beforeOverwrite(MbPspActivity.this, gameId, slot, f);
							log("test slot save " + slot + " guard " + r);
							if (r == app.emuvo.common.SaveVault.Result.OK || r == app.emuvo.common.SaveVault.Result.NOTHING) MbBridge.saveState(slot - 1);
						}).start();
						break;
					case "load": loadWithRestorePoint(slot - 1); break;
					case "undosave":
						new Thread(() -> log("test slot undosave " + slot + " "
								+ app.emuvo.common.SaveVault.undoSave(MbPspActivity.this, gameId, slot, slotFile(slot)))).start();
						break;
					case "undoload":
						undoLoad(ok -> {
							boolean all = ok && app.emuvo.common.SaveVault.restoreBeforeLoad(MbPspActivity.this, gameId);
							log("test slot undoload " + all);
						});
						break;
					case "pause": setPaused(true); break;
					case "resume": setPaused(false); break;
					case "vblanks": log("psp vblanks " + MbBridge.vblanks()); break;
					case "speed": if (pad != null) pad.speedForTest(i.getIntExtra("percent", 100)); break;
					case "menu": showMenu(); break;
					default:
				}
			}
		};
		app.emuvo.common.PlatformUi.registerExported(this, testReceiver, new android.content.IntentFilter("app.emuvo.test.PSP"));
	}

	private void saveSettings() {
		if (game == null) return;
		try {
			settings.save(game.settingsFile(this));
		} catch (Exception e) {
			Log.w(TAG, "settings", e);
		}
	}

	@Override
	public void onNewIntent(Intent intent) {
		// another game while this screen is open: PPSSPP boots it from the data (shortcut param)
		prepareIntent(intent);
		super.onNewIntent(intent);
		if (intent != null && !intent.hasExtra("request_id")
				&& (intent.hasExtra(EXTRA_GAME_PATH) || intent.hasExtra(EXTRA_GAME_URI))) {
			if (gameId != null) PlayingMarker.set(this, gameId, false);
			readGame(intent);
			resumeChecked = false; // the new game's own resume point is loaded when it has booted
			if (gameId != null) PlayingMarker.set(this, gameId, true);
			if (pad != null) {
				pad.setup(Platform.PSP, settings);
				pad.refreshLayout();
				placeStick();
				applyPadVisibility();
			}
		}
	}

	// ------------------------------------------------------------------ on-screen pad and ⋮

	private void buildOverlay() {
		overlay = new FrameLayout(this);

		pad = new GamepadView(this);
		// speed-up 1,5×–4× and slow-down 0,75×–0,25× (UI-45: PPSSPP's alternative speed)
		pad.setHotkeys(app.emuvo.common.HotkeyCaps.of(app.emuvo.common.SpeedSupport.PPSSPP, app.emuvo.common.Platform.PSP)); // FEATURE-40
		pad.setPlusEnabled(app.emuvo.common.HotkeyCaps.plusOn(app.emuvo.common.SpeedSupport.PPSSPP)); // turbo / macros: this edition
		pad.setSpeedSupport(app.emuvo.common.SpeedSupport.fast(app.emuvo.common.SpeedSupport.PPSSPP), app.emuvo.common.SpeedSupport.slow(app.emuvo.common.SpeedSupport.PPSSPP));
		pad.setup(Platform.PSP, settings);
		pad.setListener(new GamepadView.Listener() {
			@Override
			public boolean onHotkey(int action, boolean down) {
				return hotkey(action, down);
			}

			@Override
			public void onSpeed(int percent) {
				// PPSSPP at that speed (its alternative speed), no sound; 100 percent: as before.
				// (An engine library from before UI-45 takes any value above 1 as 2×.)
				try {
					MbBridge.setSpeed(percent == 100 ? 1 : percent);
				} catch (Throwable t) {
					Log.w(TAG, "speed", t);
				}
			}

			@Override
			public void onKey(int keyCode, boolean pressed) {
				if (keyCode == GamepadView.KEY_FAST_FORWARD) {
					// the 2× button: PPSSPP at 200 %, no sound, while held
					try {
						MbBridge.setSpeed(pressed ? 2 : 1);
					} catch (Throwable t) {
						Log.w(TAG, "speed", t); // an engine library from before the 2× button
					}
					return;
				}
				keys.button(MbPspKeys.fromGamepadView(keyCode), pressed);
			}

			@Override
			public void onStick(boolean right, float x, float y) {
				if (!right) keys.stick(x, y);
			}

			@Override
			public void onLayoutEdited() {
				saveSettings();
			}

			@Override
			public void onIdleHidden(boolean hidden) {
				// the stick is its own view: it goes and comes with the pad's buttons
				if (stick != null) stick.setAlpha(hidden ? 0f : 1f);
			}

			@Override
			public void onEditMode(boolean editing) {
				// MANUAL-14: the stick is edited with the pad's editor while it is open. (MANUAL QA 03 §1) by
				// the pad's own state: the editor closed towards Управление reports editing=true (the game
				// stays paused under it), which left the stick an editor's handle for good — dead in the game
				boolean padEditing = pad != null && pad.isEditMode();
				if (stick != null) stick.setEditPad(padEditing ? pad : null);
				if (!padEditing) placeStick();
				log("stick " + (padEditing ? "editor" : "game") + " (pad edit " + editing + ")");
				// the game stays paused while the button editor is open
				if (editing) setPaused(true);
				else if (!closing && afterStop == AFTER_STOP_NONE && !leaveSaving && !isFinishing()
						&& (pauseMenu == null || !pauseMenu.isHeld())) setPaused(false);
			}
		});
		// (owner, 2026-12-23 17:05) «Emuvo 2» (debug *.s2) only: the presentation picture of this game over the
		// engine's screen, under the PSP buttons (files/pres_frames/<game id>.jpg), as in RetroGameActivity
		if (app.emuvo.common.BuildConfig.DEBUG && getPackageName().endsWith(".s2") && gameId != null) {
			java.io.File pf = new java.io.File(getFilesDir(), "pres_frames/" + gameId + ".jpg");
			android.graphics.Bitmap pb = pf.isFile() ? android.graphics.BitmapFactory.decodeFile(pf.getPath()) : null;
			if (pb != null) {
				android.widget.ImageView pv = new android.widget.ImageView(this);
				pv.setImageBitmap(pb);
				pv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
				pv.setBackgroundColor(0xFF000000);
				overlay.addView(pv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.MATCH_PARENT));
				log("presentation frame " + pf.getName());
			}
		}
		overlay.addView(pad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));

		// above the pad and only as big as the stick: fingers elsewhere reach the pad's buttons
		stick = new MbStickView(this);
		stick.setListener((x, y) -> keys.stick(x, y));
		stick.setPlacer(this::placeStick);
		pad.setExternalStick(stick, this::placeStick); // (MANUAL QA 02 §8) its own element in the editor
		overlay.addView(stick, new FrameLayout.LayoutParams(1, 1));
		overlay.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			if (r - l != or - ol || b - t != ob - ot) placeStick();
		});

		ImageButton menu = new ImageButton(this);
		menu.setImageResource(app.emuvo.common.R.drawable.ic_more);
		menu.setBackgroundResource(app.emuvo.common.R.drawable.bg_mb_menu_button);
		menu.setContentDescription(getString(app.emuvo.common.R.string.mb_menu));
		menu.setTag("mb_psp_menu");
		menu.setAlpha(0.8f);
		menu.setFocusable(false);
		menu.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d),
				Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		mlp.topMargin = (int) (6 * d);
		overlay.addView(menu, mlp);

		// over PPSSPP's surface view (its content view)
		addContentView(overlay, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		watchSurfaceSize();
		app.emuvo.common.PortraitStrip.attachBeforeLayout(this, app.emuvo.common.Platform.PSP);
		applyPadVisibility();
		// (owner 2026-12-19 21:32 «Бәріне қос») the game's picture on the TV (HDMI, Miracast) with «Игра на весь экран телевизора»
		app.emuvo.common.SecondScreen.Host.attachSoon(this, () -> findSurface(getWindow().getDecorView()), "psp", h -> tvHost = h);
		// Settings → Show FPS…: the PSP's frames are its vblanks (60 per second at full speed)
		perf = PerfOverlay.attach(this, () -> {
			try {
				return MbBridge.vblanks();
			} catch (Throwable t) {
				return -1;
			}
		});
	}

	@androidx.annotation.Nullable private PerfOverlay perf;

	private void placeStick() {
		if (overlay != null && stick != null) stick.place(overlay.getWidth(), overlay.getHeight(), settings);
	}

	private void applyPadVisibility() {
		if (pad == null) return;
		boolean show = settings.padVisible && !padAutoHidden;
		int vis = show ? View.VISIBLE : View.GONE;
		if (!show) releasePad();
		pad.setVisibility(vis);
		stick.setVisibility(vis);
	}

	/** Lets go of every on-screen button and centres the stick. */
	private void releasePad() {
		if (pad != null) pad.releaseAll();
		if (stick != null) stick.release();
		if (keys != null) keys.releaseAll();
	}

	private void hideSystemBars() {
		WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
		c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
		c.hide(WindowInsetsCompat.Type.systemBars());
	}

	// ------------------------------------------------------------------ input

	/** Keys that open Emuvo's menu instead of reaching PPSSPP (whose pause screen they open). */
	private static boolean isMenuKey(KeyEvent e) {
		switch (e.getKeyCode()) {
			case KeyEvent.KEYCODE_BACK:
				return !e.isAltPressed(); // Alt+Back: the Xperia Play's O button (PPSSPP's own path)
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
			if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) {
				if (pad != null && pad.isEditMode()) {
					pad.setEditMode(false);
					placeStick();
					saveLayout();
				} else {
					showMenu();
				}
			}
			return true;
		}
		if (GamepadBindings.isGamepadEvent(e) && e.getAction() == KeyEvent.ACTION_DOWN) hidePadForGamepad();
		// a gamepad button assigned to 2× or the ⋮ menu (Controls → set up the gamepad); the engine's
		// own mapping gets everything else
		if (pad != null && GamepadBindings.isGamepadEvent(e) && e.getRepeatCount() == 0
				&& (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP)) {
			if (specialKeys == null) specialKeys = new GamepadBindings.Resolver(this, app.emuvo.common.Platform.PSP, null);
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
		// Start held = Select (gamepads whose Select key the phone takes): PPSSPP gets Start or Select
		if (startHold.onRawKey(this, e, super::dispatchKeyEvent)) return true;
		if (!mouse && !e.isSystem() && e.getRepeatCount() == 0) {
			long k = ((long) e.getDeviceId() << 32) | (e.getKeyCode() & 0xFFFFFFFFL);
			if (e.getAction() == KeyEvent.ACTION_DOWN) heldKeys.put(k, e);
			else if (e.getAction() == KeyEvent.ACTION_UP) heldKeys.remove(k);
		}
		// physical gamepads and keyboards: PPSSPP's own path (InputDeviceState, its key map)
		return super.dispatchKeyEvent(e);
	}

	/** gamepad / keyboard keys down in the engine (device id << 32 | key code -> their down event) */
	private final java.util.LinkedHashMap<Long, KeyEvent> heldKeys = new java.util.LinkedHashMap<>();

	/**
	 * Sends the engine the release of every physical key it saw going down. When Emuvo's pause
	 * menu (or any other window) takes the focus, the key's real release goes to that window and the
	 * engine kept the button pressed after Continue (e.g. the character kept running).
	 */
	private void releaseHeldKeys(String why) {
		if (heldKeys.isEmpty()) return;
		java.util.List<KeyEvent> downs = new java.util.ArrayList<>(heldKeys.values());
		heldKeys.clear();
		for (KeyEvent d : downs) {
			try {
				super.dispatchKeyEvent(KeyEvent.changeAction(d, KeyEvent.ACTION_UP));
			} catch (Exception ex) {
				Log.w(TAG, "key release", ex);
			}
		}
		log("psp released " + downs.size() + " held keys (" + why + ")");
	}

	@Override
	public boolean onGenericMotionEvent(MotionEvent ev) {
		if ((ev.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
				&& ev.getActionMasked() == MotionEvent.ACTION_MOVE && padMoved(ev)) {
			hidePadForGamepad();
		}
		return super.onGenericMotionEvent(ev);
	}

	private static boolean padMoved(MotionEvent ev) {
		return Math.abs(ev.getAxisValue(MotionEvent.AXIS_X)) > 0.5f || Math.abs(ev.getAxisValue(MotionEvent.AXIS_Y)) > 0.5f
				|| Math.abs(ev.getAxisValue(MotionEvent.AXIS_HAT_X)) > 0.5f || Math.abs(ev.getAxisValue(MotionEvent.AXIS_HAT_Y)) > 0.5f;
	}

	private void hidePadForGamepad() {
		if (padAutoHidden || pad == null) return;
		padAutoHidden = true;
		applyPadVisibility();
		log("psp pad hidden: gamepad in use");
	}

	@Override
	public boolean dispatchTouchEvent(MotionEvent ev) {
		// a touch on the stick (its own view, above the pad) also brings the hidden buttons back
		if (pad != null && ev.getActionMasked() == MotionEvent.ACTION_DOWN) pad.wake();
		if (padAutoHidden && ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
			padAutoHidden = false;
			applyPadVisibility();
		}
		return super.dispatchTouchEvent(ev);
	}

	// ------------------------------------------------------------------ a turn while playing (MANUAL-01)

	private int turnOrientation = -1;

	/**
	 * MANUAL-01 (owner, 2026-12-05: after a turn the PSP picture moved right, was cut at the right and
	 * left an empty band on the left). The screen handles a turn itself (configChanges), but PPSSPP's
	 * frontend gives its surface a FIXED buffer size (SizeManager.surfaceCreated → setFixedSize of the
	 * backbuffer computed for the orientation it was created in) and on a configuration change only
	 * updates the dpi — the engine kept the previous orientation's display size and buffer. Here, once the
	 * surface view has its new size: the display parameters, the backbuffer size for the new shape, and
	 * the surface's fixed size again, so the engine lays its picture out for the screen it now has.
	 */
	@Override
	public void onConfigurationChanged(@androidx.annotation.NonNull android.content.res.Configuration c) {
		int before = turnOrientation;
		super.onConfigurationChanged(c);
		turnOrientation = c.orientation;
		log("psp config change orientation " + before + " -> " + c.orientation);
		if (before == -1 || before == c.orientation) return;
		android.view.SurfaceView sv = findSurface(getWindow().getDecorView());
		if (sv == null) return;
		sv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
			@Override
			public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
				if (r - l <= 0 || b - t <= 0 || (r - l > b - t) != (turnOrientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)) return;
				v.removeOnLayoutChangeListener(this);
				resizeSurfaceFor(sv);
			}
		});
		sv.requestLayout();
	}

	private void resizeSurfaceFor(android.view.SurfaceView sv) {
		int w = sv.getWidth(), h = sv.getHeight();
		android.view.Display d = getWindowManager().getDefaultDisplay();
		NativeApp.setDisplayParameters(w, h, getResources().getConfiguration().densityDpi, d.getRefreshRate());
		NativeApp.computeDesiredBackbufferDimensions();
		int bw = NativeApp.getDesiredBackbufferWidth(), bh = NativeApp.getDesiredBackbufferHeight();
		if (bw > 0 && bh > 0) sv.getHolder().setFixedSize(bw, bh);
		else sv.getHolder().setSizeFromLayout();
		log("psp surface turn view " + w + "x" + h + " buffer " + bw + "x" + bh);
		// Vulkan (mq04, emulator: after the turn the landscape screen stayed black; owner: the picture kept
		// the previous orientation's place): the size change reaches the engine, but its swapchain keeps
		// the old window shape. The render loop is restarted for the new window — what PPSSPP itself does
		// on pause / resume (onPause joins the loop, onResume starts it on the current surface): the game
		// is not stopped or reloaded, only the drawing context is made again for the new size.
		boolean vulkan;
		try {
			vulkan = !"true".equalsIgnoreCase(NativeApp.queryConfig("androidJavaGL"));
		} catch (Throwable e) {
			vulkan = false;
		}
		if (vulkan) {
			sv.post(() -> {
				if (isFinishing() || closing) return;
				try {
					requestExitVulkanRenderLoop();
					startRenderLoopThread();
					log("psp render loop restarted for the turn " + sv.getWidth() + "x" + sv.getHeight());
				} catch (Throwable e) {
					Log.w(TAG, "render loop restart", e);
				}
			});
		}
	}

	/**
	 * MANUAL QA 03 §2 (owner's photo: the phone upright, the PSP picture laid out for the other orientation —
	 * pushed to one edge, cut there, a black band at the other; reproduced on his phone, q3t3: the game started
	 * in portrait, the editor's landscape set turned it). PPSSPP's own surfaceChanged (SizeManager) calls
	 * NativeApp.backbufferResize with the new size BEFORE it gives the engine the new display size
	 * (setDisplayParameters): the engine's dp size — which decides its portrait / landscape display layout
	 * (DisplayProperties.GetDeviceOrientation) — is computed from the previous orientation's display, so after a
	 * turn the picture took the layout of the orientation it came from, until the next turn. Here, after
	 * PPSSPP's callback (registered after it), the display size of the surface is given first and the size
	 * again: the dp size is computed right and the engine lays its picture out for the screen it has.
	 */
	private void watchSurfaceSize() {
		android.view.SurfaceView sv = findSurface(getWindow().getDecorView());
		log("psp surface size watch " + (sv != null ? "on" : "no surface view"));
		if (sv == null) return;
		sv.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
			@Override
			public void surfaceCreated(@androidx.annotation.NonNull android.view.SurfaceHolder h) {
			}

			@Override
			public void surfaceChanged(@androidx.annotation.NonNull android.view.SurfaceHolder h, int format, int w, int ht) {
				if (w <= 0 || ht <= 0) return;
				try {
					android.view.Display d = getWindowManager().getDefaultDisplay();
					NativeApp.setDisplayParameters(w, ht, getResources().getConfiguration().densityDpi, d.getRefreshRate());
					NativeApp.backbufferResize(w, ht, format);
					log("psp surface size again " + w + "x" + ht + " (display layout of this orientation)");
				} catch (Throwable e) {
					Log.w(TAG, "surface size", e);
				}
			}

			@Override
			public void surfaceDestroyed(@androidx.annotation.NonNull android.view.SurfaceHolder h) {
			}
		});
	}

	private static android.view.SurfaceView findSurface(View v) {
		if (v instanceof android.view.SurfaceView) return (android.view.SurfaceView) v;
		if (v instanceof ViewGroup) {
			ViewGroup g = (ViewGroup) v;
			for (int i = 0; i < g.getChildCount(); i++) {
				android.view.SurfaceView s = findSurface(g.getChildAt(i));
				if (s != null) return s;
			}
		}
		return null;
	}

	// ------------------------------------------------------------------ pause menu

	private void setPaused(boolean paused) {
		MbBridge.setPaused(paused);
		log(paused ? "psp engine paused" : "psp engine resumed");
	}

	private void showMenu() {
		if (closing || afterStop != AFTER_STOP_NONE || leaveSaving || isFinishing()) return;
		if (pauseMenu != null && pauseMenu.isShowing()) return;
		releasePad();
		PauseMenu m = new PauseMenu(this, title, Platform.PSP.title);
		// two phones over Wi-Fi (PSP ad-hoc): a line of the «Игроки» list
		m.playersWithoutPadPair(); // PSP: one player per phone, together by ad-hoc only (owner, 2026-12-11 19:08)
		m.player("📶", getString(app.emuvo.common.R.string.mb_adhoc_title), getString(app.emuvo.common.R.string.mb_adhoc_corner_note), this::chooseAdhoc);
		// (owner, 2026-12-13 18:44 «Енгіз») «Игроки» opens the PSP window of the mockup: this phone and the ad-hoc state on the
		// left, «Сетевая игра (Ad Hoc)» and its live steps on the right
		m.playersWindow(back -> app.emuvo.common.PspPlayersWindow.show(this, title, back));
		m.primary("▶", app.emuvo.common.R.string.mb_pause_continue, null, null);
		// greyed until the game runs, the same on every engine (owner, 2026-11-28)
		String notYet = gameRunning ? null : getString(app.emuvo.common.R.string.mb_playeng_not_started);
		// one «Сохранение» for saving and loading (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html)
		m.saves(notYet, slots());
		m.primary("🎮", app.emuvo.common.R.string.mb_pause_controls, null, this::openControls);
		m.primary("⌂", app.emuvo.common.R.string.mb_pause_library, null, this::exitToLibrary);
		// (the emulator settings: in Настройки, this game's settings → Эмулятор; owner, 2026-11-28)
		// FEATURE-71: Undo save / Undo load, only while they can be used
		if (notYet == null) app.emuvo.common.SaveGuard.addUndo(m, this, gameId, this::slotFile, screenStart, this::undoLoad, null);
		m.item(getString(app.emuvo.common.R.string.mb_start_over), null, this::startOver);
		// «Экран» (UI-49, the orientation's place): orientation, screen format, wide view of this game
		app.emuvo.common.EngineMenu.addSkinItem(m, this, pad);
		m.item(getString(app.emuvo.common.R.string.mb_sq_title), null, this::chooseScreen);
		m.item(getString(app.emuvo.common.R.string.mb_pause_settings), null, this::openAppSettings);
		m.item(getString(app.emuvo.common.R.string.mb_report_title), null, () ->
				EngineMenu.report(this, "Game: " + title + " · PSP · PPSSPP engine"));
		// the emulation stops while the menu is open (the picture stays); the choice runs before
		// this (PauseMenu dismisses first, the dismiss callback comes after the action)
		m.onDismiss(() -> {
			if (!closing && afterStop == AFTER_STOP_NONE && !leaveSaving && !isFinishing()) setPaused(false);
		});
		// MASTER-02-F01: after a window or screen opened from the menu, the menu again (still paused)
		m.reopenWith(this::showMenu, () -> (pad == null || !pad.isEditMode())
				&& afterStop == AFTER_STOP_NONE && !leaveSaving && !closing && !isFinishing());
		pauseMenu = m;
		setPaused(true);
		m.show(); // logs "pause menu <title>" (MBTEST, debug builds)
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

	private void openSettings() {
		Intent i = AppScreens.intent(this, AppScreens.PSP_SETTINGS);
		if (i != null && gameId != null) i.putExtra(EXTRA_GAME_ID, gameId);
		if (i == null || getPackageManager().resolveActivity(i, 0) == null) {
			i = AppScreens.intent(this, AppScreens.SETTINGS);
		}
		if (i == null) return;
		try {
			startActivity(i);
		} catch (Exception e) {
			Log.e(TAG, "settings", e);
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

	/**
	 * Portrait / landscape are Emuvo's lock; Auto is landscape (either side), as PPSSPP's own
	 * default. PPSSPP's ScreenRotation is not applied when embedded (ppsspp-mb.patch): before,
	 * both requests ran on every start and resume and the screen could rotate twice.
	 */
	private void applyOrientation() {
		// the game's own orientation, else the general one (UI-36, app.emuvo.common.Orientation)
		if (settings != null) app.emuvo.common.Orientation.applyGame(this, settings);
	}

	/**
	 * The pause menu's «Экран» (UI-49): this game's orientation (at once), screen format and wide
	 * view (the engine takes them at its next start: the window says so).
	 */
	private void chooseScreen() {
		if (settings == null) return;
		app.emuvo.common.CoreOptions o = null;
		app.emuvo.common.ScreenQuick.show(this, app.emuvo.common.ScreenQuick.forGame(this, app.emuvo.common.Platform.PSP,
				app.emuvo.common.ScreenFormats.Kind.PSP, settings, o, this::saveSettings, null), null, null);
	}

	/**
	 * Library: the resume point is written first (the game stays paused; PPSSPP reports the result
	 * through onStateResult), then the game ends cleanly and the screen closes.
	 */
	private void exitToLibrary() {
		if (afterStop != AFTER_STOP_NONE || closing || leaveSaving) return;
		if (gameRunning && resumeChecked) {
			leaveSaving = true;
			leaveThen = AFTER_STOP_LIBRARY;
			releasePad();
			log("psp engine autosave leave");
			MbBridge.saveState(AUTO_SLOT);
			handler.postDelayed(leaveSaveTimeout, LEAVE_SAVE_WAIT_MS);
			return;
		}
		stopGame(AFTER_STOP_LIBRARY);
	}

	/** The resume point of Library was written (or did not come in time): the game stops now. */
	private void leaveSaved() {
		if (!leaveSaving) return;
		leaveSaving = false;
		handler.removeCallbacks(leaveSaveTimeout);
		stopGame(leaveThen);
	}

	// ------------------------------------------------------------------ two phones (PSP ad-hoc)

	private android.net.nsd.NsdManager.RegistrationListener adhocNsd;
	private android.net.nsd.NsdManager.DiscoveryListener adhocFind;
	private final java.util.List<android.net.nsd.NsdServiceInfo> adhocFound = new java.util.ArrayList<>();

	/**
	 * «Вдвоём по Wi-Fi»: this phone hosts (PPSSPP's own ad-hoc server runs here), joins another
	 * phone (found on the network, or its address), or plays alone. The choice counts from the
	 * game's next start: the game restarts from where it is.
	 */
	/** «Создать»: this phone hosts the ad-hoc game (the game starts again from where it is) */
	private void adhocHost() {
		if (app.emuvo.common.PspAdhoc.mode(this) == app.emuvo.common.PspAdhoc.HOST) return;
		app.emuvo.common.PspAdhoc.setHost(this);
		log("psp adhoc: host");
		restartForAdhoc();
	}

	/** «Выключить»: the game alone again */
	private void adhocOff() {
		if (app.emuvo.common.PspAdhoc.mode(this) == app.emuvo.common.PspAdhoc.OFF) return;
		app.emuvo.common.PspAdhoc.setOff(this);
		log("psp adhoc: off");
		restartForAdhoc();
	}

	private void chooseAdhoc() {
		int mode = app.emuvo.common.PspAdhoc.mode(this);
		String ip = app.emuvo.common.PspAdhoc.localAddress();
		String state = mode == app.emuvo.common.PspAdhoc.HOST
				? getString(app.emuvo.common.R.string.mb_adhoc_state_host, ip == null ? "?" : ip)
				: mode == app.emuvo.common.PspAdhoc.JOIN
				? getString(app.emuvo.common.R.string.mb_adhoc_state_join, app.emuvo.common.PspAdhoc.server(this))
				: getString(app.emuvo.common.R.string.mb_adhoc_state_off);
		String[] items = {getString(app.emuvo.common.R.string.mb_adhoc_host), getString(app.emuvo.common.R.string.mb_adhoc_join),
				getString(app.emuvo.common.R.string.mb_adhoc_off)};
		app.emuvo.common.NetDialogs.show(app.emuvo.common.NetDialogs.builder(this)
				.setTitle(getString(app.emuvo.common.R.string.mb_adhoc_title))
				.setMessage(state + "\n\n" + getString(app.emuvo.common.R.string.mb_adhoc_note))
				.setPositiveButton(items[0], (d, w) -> {
					if (mode == app.emuvo.common.PspAdhoc.HOST) {
						// already hosting: nothing changes, the game goes on (owner, 2026-12-12)
						log("psp adhoc: host already");
						return;
					}
					app.emuvo.common.PspAdhoc.setHost(this);
					log("psp adhoc: host");
					restartForAdhoc();
				})
				.setNeutralButton(items[1], (d, w) -> findAdhocHost())
				.setNegativeButton(items[2], (d, w) -> {
					if (mode == app.emuvo.common.PspAdhoc.OFF) return;
					app.emuvo.common.PspAdhoc.setOff(this);
					log("psp adhoc: off");
					restartForAdhoc();
				}));
	}

	/**
	 * The game starts again from where it is, with the new ad-hoc choice, in this screen (no trip
	 * through the library; owner, 2026-12-12): the resume point is written, the engine shuts down
	 * and boots the game again (AFTER_STOP_RESTART); prepareIntent puts the choice into ppsspp.ini
	 * after PPSSPP saved its own config and before it reads it again.
	 */
	private void restartForAdhoc() {
		if (afterStop != AFTER_STOP_NONE || closing || leaveSaving) return;
		log("psp adhoc: restart here");
		if (gameRunning && resumeChecked) {
			leaveSaving = true;
			leaveThen = AFTER_STOP_RESTART;
			releasePad();
			log("psp engine autosave leave");
			MbBridge.saveState(AUTO_SLOT);
			handler.postDelayed(leaveSaveTimeout, LEAVE_SAVE_WAIT_MS);
			return;
		}
		stopGame(AFTER_STOP_RESTART);
	}

	/** the phones hosting a PSP game on this network, and an address typed by hand */
	private void findAdhocHost() {
		android.net.nsd.NsdManager nm = (android.net.nsd.NsdManager) getSystemService(NSD_SERVICE);
		adhocFound.clear();
		android.app.AlertDialog[] list = new android.app.AlertDialog[1];
		Runnable show = () -> {
			if (isFinishing()) return;
			if (list[0] != null) list[0].dismiss();
			// UI-78: the found phones and «Ввести адрес» in one graphite card (name, address, ›)
			java.util.List<String> names = new java.util.ArrayList<>(), addresses = new java.util.ArrayList<>();
			for (android.net.nsd.NsdServiceInfo si : adhocFound) {
				names.add(si.getServiceName());
				addresses.add(si.getHost().getHostAddress());
			}
			android.app.AlertDialog[] self = new android.app.AlertDialog[1];
			android.view.View rows = app.emuvo.common.NetDialogs.deviceList(this, names, addresses,
					getString(app.emuvo.common.R.string.mb_stream_manual), w -> {
						if (self[0] != null) self[0].dismiss();
						stopAdhocFind();
						if (w < adhocFound.size()) joinAdhoc(adhocFound.get(w).getHost().getHostAddress());
						else typeAdhocAddress();
					});
			list[0] = self[0] = app.emuvo.common.NetDialogs.show(app.emuvo.common.NetDialogs.builder(this)
					.setTitle(adhocFound.isEmpty() ? app.emuvo.common.R.string.mb_adhoc_searching : app.emuvo.common.R.string.mb_adhoc_found)
					.setView(rows)
					.setNegativeButton(android.R.string.cancel, (d, w) -> stopAdhocFind()));
		};
		adhocFind = new android.net.nsd.NsdManager.DiscoveryListener() {
			@Override public void onStartDiscoveryFailed(String t, int e) { }
			@Override public void onStopDiscoveryFailed(String t, int e) { }
			@Override public void onDiscoveryStarted(String t) { }
			@Override public void onDiscoveryStopped(String t) { }
			@Override public void onServiceLost(android.net.nsd.NsdServiceInfo si) { }

			@Override
			public void onServiceFound(android.net.nsd.NsdServiceInfo si) {
				nm.resolveService(si, new android.net.nsd.NsdManager.ResolveListener() {
					@Override public void onResolveFailed(android.net.nsd.NsdServiceInfo x, int e) { }

					@Override
					public void onServiceResolved(android.net.nsd.NsdServiceInfo x) {
						handler.post(() -> {
							for (android.net.nsd.NsdServiceInfo o : adhocFound) if (o.getServiceName().equals(x.getServiceName())) return;
							adhocFound.add(x);
							log("psp adhoc: found " + x.getServiceName() + " " + x.getHost());
							show.run();
						});
					}
				});
			}
		};
		try {
			nm.discoverServices(app.emuvo.common.PspAdhoc.SERVICE_TYPE, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, adhocFind);
		} catch (RuntimeException e) {
			adhocFind = null;
		}
		show.run();
	}

	private void stopAdhocFind() {
		if (adhocFind == null) return;
		try {
			((android.net.nsd.NsdManager) getSystemService(NSD_SERVICE)).stopServiceDiscovery(adhocFind);
		} catch (RuntimeException ignored) {
		}
		adhocFind = null;
	}

	private void typeAdhocAddress() {
		android.widget.EditText e = new android.widget.EditText(this);
		e.setHint("192.168.43.1");
		e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
		android.widget.FrameLayout f = new android.widget.FrameLayout(this);
		int p = (int) (20 * getResources().getDisplayMetrics().density);
		f.setPadding(p, p / 2, p, 0);
		app.emuvo.common.NetDialogs.field(e); // UI-78
		f.addView(e);
		app.emuvo.common.NetDialogs.show(app.emuvo.common.NetDialogs.builder(this)
				.setTitle(app.emuvo.common.R.string.mb_stream_manual)
				.setView(f)
				.setPositiveButton(android.R.string.ok, (d, w) -> {
					String a = e.getText().toString().trim();
					if (!a.isEmpty()) joinAdhoc(a);
				})
				.setNegativeButton(android.R.string.cancel, null));
		okOnDone(e);
	}

	/** the keyboard's ✓ presses the dialog's OK (the keyboard may cover it) */
	private static void okOnDone(android.widget.EditText e) {
		e.setSingleLine(true);
		e.setOnEditorActionListener((v, id, ev) -> {
			boolean done = id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
					|| ev != null && ev.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER && ev.getAction() == android.view.KeyEvent.ACTION_DOWN;
			if (!done) return false;
			android.view.View ok = v.getRootView().findViewById(android.R.id.button1);
			if (ok != null) ok.performClick();
			return true;
		});
	}

	private void joinAdhoc(String address) {
		if (app.emuvo.common.PspAdhoc.mode(this) == app.emuvo.common.PspAdhoc.JOIN
				&& address.trim().equals(app.emuvo.common.PspAdhoc.server(this))) {
			// already joined to this phone: nothing changes, the game goes on
			log("psp adhoc: join already " + address);
			return;
		}
		app.emuvo.common.PspAdhoc.setJoin(this, address);
		log("psp adhoc: join " + address);
		restartForAdhoc();
	}

	private static final long ADHOC_AUTO_MS = 3000;
	/** after a start, the network is looked at this long before anything is changed */
	private static final long ADHOC_SETTLE_MS = 8000;
	private long adhocSince;
	/** the ad-hoc server the engine uses now (null: the one it started with) */
	private String adhocServerNow;
	/** the automatic restarts of this game in this process (kept over the screen's restart) */
	private static long adhocLastAuto;
	private static int adhocAutos;
	private static String adhocAutoGame;
	/** the change seen at the last look (it must be seen twice in a row before the game restarts for it) */
	private String adhocPending;

	/** the game's disc id from the engine (ULUS10336…): the same on every phone, whatever the file or its title */
	private String discId;

	/** what the phones with the same game share: the disc id, else the title */
	private String presenceKey(String id) {
		if (id != null && !id.trim().isEmpty()) discId = id.trim();
		String k = discId != null ? discId : title;
		if (k != null && !k.equals(adhocAutoGame)) {
			adhocAutoGame = k; // another game: its own count of restarts
			adhocAutos = 0;
			adhocLastAuto = 0;
		}
		return discId != null ? discId : title;
	}

	private String adhocRole() {
		int m = app.emuvo.common.PspAdhoc.mode(this);
		return m == app.emuvo.common.PspAdhoc.HOST ? "host" : m == app.emuvo.common.PspAdhoc.JOIN ? "join " + app.emuvo.common.PspAdhoc.server(this) : "off";
	}

	/**
	 * Two phones on one Wi-Fi with the same PSP game play together with nothing pressed (owner, 2026-12-13 21:26:
	 * «as in Java»): every phone starts as its own ad-hoc server (PspAdhoc.freshStart); when phones with the same game
	 * see each other, the one with the smallest address stays the server and the others join it — the game starts
	 * again from where it is (its resume point), once. A change is made only when seen twice in a row, never in the
	 * first seconds after a start, and never while the game is being stopped.
	 */
	private boolean visible;
	private final Runnable adhocAuto = new Runnable() {
		@Override
		public void run() {
			if (!visible) return; // onStart starts it again (it went on in the background and was found by other phones)
			handler.postDelayed(this, ADHOC_AUTO_MS);
			app.emuvo.common.LanPresence.refresh();
			if (!gameRunning || closing) return;
			String me = app.emuvo.common.PspAdhoc.localAddress();
			if (me == null || app.emuvo.common.PspAdhoc.mode(MbPspActivity.this) == app.emuvo.common.PspAdhoc.OFF) return;
			// (owner, 2026-12-13 23:32: no restarts) every phone runs the game's ad-hoc server from its start; the one
			// with the smallest address among the phones with this game is used by all — told to the engine while
			// the game runs, the game connects to it when its own multiplayer opens
			String lead = me;
			for (app.emuvo.common.LanPresence.Peer p : app.emuvo.common.LanPresence.peers()) {
				if (!p.address.isEmpty() && app.emuvo.common.LanPresence.compareAddress(p.address, lead) < 0) lead = p.address;
			}
			if (lead.equals(adhocServerNow)) {
				adhocPending = null;
				return;
			}
			if (!lead.equals(adhocPending)) {
				adhocPending = lead; // seen twice in a row before it counts
				return;
			}
			adhocPending = null;
			try {
				MbBridge.setAdhocServer(lead);
				adhocServerNow = lead;
				log("psp adhoc auto: server " + lead + (lead.equals(me) ? " (this phone)" : ""));
				app.emuvo.common.LanPresence.start(MbPspActivity.this, "psp", presenceKey(null), lead.equals(me) ? "host" : "join " + lead);
			} catch (UnsatisfiedLinkError e) {
				log("psp adhoc auto: an engine without setAdhocServer");
			}
		}
	};

	/** hosting: this phone is found by the other one's «Присоединиться» while the game runs */
	private void registerAdhocHost() {
		if (app.emuvo.common.PspAdhoc.mode(this) != app.emuvo.common.PspAdhoc.HOST || adhocNsd != null) return;
		try {
			android.net.nsd.NsdServiceInfo si = new android.net.nsd.NsdServiceInfo();
			String t = title == null ? "PSP" : title;
			si.setServiceName(t.length() > 40 ? t.substring(0, 40) : t);
			si.setServiceType(app.emuvo.common.PspAdhoc.SERVICE_TYPE);
			si.setPort(app.emuvo.common.PspAdhoc.SERVER_PORT);
			adhocNsd = new android.net.nsd.NsdManager.RegistrationListener() {
				@Override public void onRegistrationFailed(android.net.nsd.NsdServiceInfo x, int e) { log("psp adhoc: nsd failed " + e); }
				@Override public void onUnregistrationFailed(android.net.nsd.NsdServiceInfo x, int e) { }
				@Override public void onServiceRegistered(android.net.nsd.NsdServiceInfo x) { log("psp adhoc: hosting " + x.getServiceName()); }
				@Override public void onServiceUnregistered(android.net.nsd.NsdServiceInfo x) { }
			};
			((android.net.nsd.NsdManager) getSystemService(NSD_SERVICE)).registerService(si, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, adhocNsd);
		} catch (RuntimeException e) {
			adhocNsd = null;
		}
	}

	private void unregisterAdhocHost() {
		if (adhocNsd == null) return;
		try {
			((android.net.nsd.NsdManager) getSystemService(NSD_SERVICE)).unregisterService(adhocNsd);
		} catch (RuntimeException ignored) {
		}
		adhocNsd = null;
	}

	/**
	 * Start over: the game ends cleanly, then the engine starts again with the same game. The
	 * resume point is dropped and the restarted boot does not look for it.
	 */
	private void startOver() {
		if (afterStop != AFTER_STOP_NONE || closing || leaveSaving) return;
		if (app.emuvo.common.GameSwitcher.startOver(this, gameId, this::exitToLibrary)) return;
		skipResume = true;
		deleteAutoState();
		stopGame(AFTER_STOP_RESTART);
	}

	/**
	 * Deletes the running game's resume point (state, screenshot and PPSSPP's undo copies) from the
	 * memory stick's PSP/PPSSPP_STATE: files &lt;disc id&gt;_&lt;version&gt;_9.*.
	 */
	private void deleteAutoState() {
		String disc = MbBridge.gameId();
		if (memstick == null || memstick.isEmpty() || disc == null || disc.isEmpty()) return;
		File[] files = new File(memstick, "PSP/PPSSPP_STATE").listFiles();
		if (files == null) return;
		String tail = "_" + AUTO_SLOT + ".";
		int n = 0;
		for (File f : files) {
			String name = f.getName();
			if (!name.startsWith(disc + "_")) continue;
			if (name.endsWith(tail + "ppst") || name.endsWith(tail + "jpg")
					|| name.endsWith(tail + "undo.ppst") || name.endsWith(tail + "undo.jpg")) {
				if (f.delete()) n++;
			}
		}
		log("psp engine resume point deleted (" + n + " files)");
		if (n > 0) savesChanged();
	}

	/**
	 * Writes the resume point now and waits (bounded) for it: called from onPause while PPSSPP's
	 * render loop still runs (PPSSPP saves between frames, on that thread).
	 */
	private void autoSaveNow(String why) {
		if (!gameRunning || !resumeChecked || closing || leaveSaving || afterStop != AFTER_STOP_NONE || isFinishing()) return;
		long since = MbBridge.stateResultCount();
		long t = android.os.SystemClock.uptimeMillis();
		MbBridge.saveState(AUTO_SLOT);
		Boolean ok = MbBridge.awaitStateResult("save", AUTO_SLOT, since, AUTO_SAVE_WAIT_MS);
		log("psp engine autosave " + why + " " + (ok == null ? "timeout" : ok ? "ok" : "fail") + " "
				+ (android.os.SystemClock.uptimeMillis() - t) + " ms");
	}

	/** The Emuvo folder takes the memory stick's states (FolderSync area "psp") again. */
	private void savesChanged() {
		try {
			DataChanged.notify(getApplicationContext(), "psp");
		} catch (RuntimeException e) {
			Log.w(TAG, "storage", e);
		}
	}

	private void stopGame(int then) {
		if (afterStop != AFTER_STOP_NONE || closing) return;
		afterStop = then;
		releasePad();
		MbBridge.stopGame();
		handler.postDelayed(stopTimeout, STOP_TIMEOUT_MS);
	}

	private void afterStop() {
		handler.removeCallbacks(stopTimeout);
		int what = afterStop;
		afterStop = AFTER_STOP_NONE;
		if (what == AFTER_STOP_RESTART && !isFinishing()) {
			log("psp engine restart");
			restartingHere = true;
			// PPSSPP's own engine restart (as when its graphics backend changes): the activity is
			// recreated with a full engine shutdown, then boots the intent's game again
			processCommand("graphics_restart", "");
		} else {
			// started on its own (shortcut, test, a killed library): open the library under it
			if (isTaskRoot()) {
				try {
					AppScreens.openLibrary(this);
				} catch (Exception e) {
					Log.w(TAG, "library", e);
				}
			}
			closeEngine();
		}
	}

	/**
	 * Closes the screen the way PPSSPP's own Exit does (shuttingDown → NativeApp.shutdown in
	 * onDestroy), so the next game starts a fresh engine that reads its config and memstick again.
	 */
	/** FP06 §2: PPSSPP's own vibration request ("vibrate": its touch controls, haptic feedback) obeys Emuvo's «Вибрация». */
	@Override
	public boolean processCommand(String command, String params) {
		if ("vibrate".equals(command) && !(app.emuvo.common.Haptics.master(this) && app.emuvo.common.Haptics.buttons(this))) return true;
		return super.processCommand(command, params);
	}

	private void closeEngine() {
		if (closing) return;
		closing = true;
		processCommand("finish", "");
	}

	// ------------------------------------------------------------------ MbBridge.Listener

	@Override
	public void onStateResult(String op, int slot, boolean ok) {
		boolean save = "save".equals(op);
		if (slot == UNDO_SLOT) return; // the Undo Load restore point: its waiter tells
		// (owner 2026-12-21, TV photo: «Сохранено» every few seconds) Rewind's own states (slots 20-29, one every 3 s)
		// are silent: they are not the player's saves
		if (slot >= 20 && slot <= 29) return;
		if (save && slot >= 0 && slot < SLOTS) {
			// FEATURE PACK 01: what the slot now holds (engine, size, SHA-256)
			File f = slotFile(slot + 1);
			app.emuvo.common.SaveGuard.saved(this, gameId, slot + 1, f, ENGINE_ID, ok);
			log("psp engine state save slot " + (slot + 1) + " " + ok);
		}
		if (slot == AUTO_SLOT) {
			// Emuvo's resume point, not one of the menu's slots
			if (save) {
				if (ok) savesChanged();
				if (leaveSaving) {
					log("psp engine autosave leave " + (ok ? "ok" : "fail"));
					leaveSaved();
				}
			} else {
				log("psp engine resume " + (ok ? "ok" : "fail"));
				hideLoadingAfterFrames(ok);
				if (!isFinishing()) app.emuvo.common.MbNotice.show(MbPspActivity.this, ok ? app.emuvo.common.R.string.mb_resumed
						: app.emuvo.common.R.string.mb_state_failed);
			}
			return;
		}
		int msg = save ? (ok ? app.emuvo.common.R.string.mb_state_saved : R.string.mb_psp_state_save_failed)
				: (ok ? R.string.mb_psp_state_loaded : !MbBridge.hasState(slot) ? R.string.mb_psp_no_state
				: app.emuvo.common.R.string.mb_state_failed);
		app.emuvo.common.MbNotice.show(MbPspActivity.this, msg);
	}

	/**
	 * (owner, 2026-12-12: at 8× the game came up blurred, then sharp) A save state holds the screen at the PSP's own
	 * 480×272: just after the resume point is loaded the picture is that image stretched, until the game draws its
	 * next frames at the chosen resolution. The loading screen stays for those first frames (about 3/4 s of the
	 * game's own vblanks; at most 2 s), so the player never sees the blurred picture.
	 */
	private void hideLoadingAfterFrames(boolean loaded) {
		resumePending = false;
		final app.emuvo.common.LoadingScreen l = loading;
		if (l == null) return;
		if (!loaded) {
			l.hide();
			return;
		}
		final long v0 = MbBridge.vblanks(), t0 = android.os.SystemClock.uptimeMillis();
		handler.post(new Runnable() {
			@Override
			public void run() {
				if (isFinishing()) return;
				if (MbBridge.vblanks() - v0 >= 45 || android.os.SystemClock.uptimeMillis() - t0 > 2000) {
					log("psp engine resume drawn (" + (MbBridge.vblanks() - v0) + " vblanks)");
					l.hide();
				} else {
					handler.postDelayed(this, 50);
				}
			}
		});
	}

	@Override
	public void onEngineInfo(String info) {
		// sent once the game has drawn its first frames (render size known): the game is on screen
		if (loading != null && info != null && info.contains("render=") && !resumePending) loading.hide();
		// (owner 2026-12-20 «артқа қайтару барлық эмуляторда») the game is on screen: a state every 3 s in PPSSPP's slots
		// 20-29 (the ring file only marks it), the last ten kept: Rewind goes back through them
		if (rewind == null && app.emuvo.common.CoarseRewind.enabled() && info != null && info.contains("render=")) {
			rewind = new app.emuvo.common.CoarseRewind(this, gameId, 10, 3000, r -> handler.post(r),
					new app.emuvo.common.CoarseRewind.States() {
						@Override public boolean save(String path) {
							MbBridge.saveState(pspRewindSlot(path));
							try { new File(path).createNewFile(); } catch (java.io.IOException ignored) { }
							return true;
						}
						@Override public boolean load(String path) {
							int slot = pspRewindSlot(path);
							if (!MbBridge.hasState(slot)) return false;
							MbBridge.loadState(slot);
							return true;
						}
					}, () -> !closing && hasWindowFocus());
			handler.post(rewind::start);
		}
		// what the engine really runs with, for the PSP settings' Diagnostics block (main process)
		final android.content.Context app = getApplicationContext();
		new Thread(() -> PspFiles.saveEngineReport(app, info),
				"mb-psp-diag").start();
	}

	@Override
	public void onPauseRequested() {
		// a gamepad's pause key (L2 / left trigger by default) or Back seen by the engine
		showMenu();
	}

	@Override
	public void onGameStarted(String id) {
		log("psp engine game " + id);
		gameRunning = true;
		everStarted = true;
		// a pause left from the last game in this process (its menu closed by a restart, the stop
		// report not seen): the game runs unless the menu is open now (owner, 2026-12-12: frozen)
		if (pauseMenu == null || !pauseMenu.isShowing()) setPaused(false);
		registerAdhocHost(); // hosting two phones over Wi-Fi: found by the other phone
		// (owner, 2026-12-13 21:32) the other phones with this game on the Wi-Fi see this one at once, and Emuvo itself
		// decides which phone runs the game's ad-hoc server
		if (visible) app.emuvo.common.LanPresence.start(this, "psp", presenceKey(id), adhocRole());
		adhocSince = android.os.SystemClock.elapsedRealtime();
		handler.removeCallbacks(adhocAuto);
		handler.postDelayed(adhocAuto, ADHOC_AUTO_MS);
		if (loading != null) {
			loading.step(2);
			// a game that never draws (a broken one) still shows its screen after a while
			app.emuvo.common.LoadingScreen l = loading;
			new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(l::hide, 10_000);
		}
		// the resume point of the last session, once, at the first start of the game in this screen
		boolean first = !resumeChecked;
		resumeChecked = true;
		boolean skip = skipResume;
		skipResume = false;
		if (first && !skip && !closing && afterStop == AFTER_STOP_NONE && MbBridge.hasState(AUTO_SLOT)) {
			log("psp engine resume load");
			if (loading != null) loading.saveStep(); // «Сохранение»: the resume point is really being read
			resumePending = true;
			MbBridge.loadState(AUTO_SLOT); // the result comes in onStateResult
		}
		if (gameId != null && id != null && !id.isEmpty()) {
			final android.content.Context app = getApplicationContext();
			final String lib = gameId;
			new Thread(() -> PspFiles.rememberGameId(app, lib, id), "mb-psp-id").start();
		}
		File saves = gameSavesDir();
		if (saves != null && id != null && !id.isEmpty()) {
			new Thread(() -> SystemFiles.rememberPspGameId(saves, id), "mb-psp-ids").start();
		}
	}

	/** Emuvo's saves folder of this game (libretro engine side), or null without a library id */
	private File gameSavesDir() {
		return gameId != null && !gameId.isEmpty() ? new File(getFilesDir(), "retro/saves/" + gameId) : null;
	}

	/** The game's saves made in the native engine go to Emuvo's per-game folder too. */
	private void syncSavesBack() {
		File saves = gameSavesDir();
		if (saves == null || memstick == null || memstick.isEmpty()) return;
		File ms = new File(memstick);
		android.content.Context app = getApplicationContext();
		new Thread(() -> SystemFiles.syncPspSaves(app, saves, ms, false), "mb-psp-saves").start();
	}

	@Override
	public void onGameStopped() {
		gameRunning = false;
		if (leaveSaving) {
			leaveSaving = false;
			handler.removeCallbacks(leaveSaveTimeout);
		}
		if (closing) return;
		// (CORE-PS-002) the engine could not boot the file (damaged, not a PSP game: PPSSPP's own error window is
		// not shown here) and nobody asked to leave: the screen closed without a word. Said as on the other engines
		if (afterStop == AFTER_STOP_NONE && !everStarted && !isFinishing()) {
			log("psp engine boot failed: told");
			MbNotice.toast(getApplicationContext(), getString(app.emuvo.common.R.string.mb_err_load_game,
					gamePath != null ? new File(gamePath).getName() : title, Platform.PSP.title), true);
		}
		if (afterStop == AFTER_STOP_NONE) afterStop = AFTER_STOP_LIBRARY; // the game ended by itself
		afterStop();
	}

	// ------------------------------------------------------------------ life cycle

	// (owner, 2026-12-13 23:32) on screen only: a phone that left the game (the library, another app) is not seen
	@Override
	protected void onStart() {
		super.onStart();
		visible = true;
		if (gameRunning) {
			handler.removeCallbacks(adhocAuto);
			handler.postDelayed(adhocAuto, ADHOC_AUTO_MS);
		}
		if (gameRunning) app.emuvo.common.LanPresence.start(this, "psp", presenceKey(null),
				adhocServerNow == null || adhocServerNow.equals(app.emuvo.common.PspAdhoc.localAddress()) ? adhocRole() : "join " + adhocServerNow);
	}

	@Override
	protected void onStop() {
		visible = false;
		handler.removeCallbacks(adhocAuto);
		if (!isChangingConfigurations()) app.emuvo.common.LanPresence.stop();
		super.onStop();
	}

	/** «Пульт ТВ»: the paired phone's gamepad is set up once per screen */
	private boolean remoteAttached;
	/** «Пульт ТВ»: the paired phone's buttons, as the screen's own */
	private final app.emuvo.common.StreamHost.Input remoteInput = new app.emuvo.common.StreamHost.Input() {
		@Override
		public void onKey(int keyCode, boolean pressed) {
			MbPspKeys k = keys;
			if (k != null && keyCode != GamepadView.KEY_FAST_FORWARD) k.button(MbPspKeys.fromGamepadView(keyCode), pressed);
		}

		@Override
		public void onStick(boolean right, float x, float y) {
			MbPspKeys k = keys;
			if (k != null && !right) k.stick(x, y);
		}

		@Override
		public void onGone() {
			MbPspKeys k = keys;
			if (k != null) k.stick(0, 0);
		}
	};

	@Override
	protected void onResume() {
		super.onResume();
		// portrait: the picture right below the see-through strip under the camera (owner 2026-12-16)
		app.emuvo.common.PortraitStrip.attach(this, app.emuvo.common.Platform.PSP);
		// «Пульт ТВ» (owner 2026-12-16): on a TV with a paired phone, its PSP gamepad opens by itself (the phone plays
		// as the PSP's one player: its buttons as the screen's own)
		if (!remoteAttached && pad != null) {
			remoteAttached = true;
			app.emuvo.common.RemoteLink.attach(this, app.emuvo.common.Platform.PSP, title, ids -> app.emuvo.common.PhonePads.startQuiet(this, title, pad, remoteInput, ids));
		}
		// (system bars: PpssppActivity.onResume -> updateSystemUiVisibility hides them; embedded,
		// its useImmersive() is always on - a second hide here was a duplicate request)
		applyOrientation();
		if (app.emuvo.common.BuildConfig.DEBUG) {
			handler.removeCallbacks(drawStats);
			handler.postDelayed(drawStats, 5000);
		}
		if (openedControls && pad != null) {
			// on-screen layout, size, opacity may have changed in the controls screen
			openedControls = false;
			specialKeys = null; // (CTRL2-001) the gamepad's assignments may have changed there
			// a setting read at the game's start changed there: «Restart now?» (owner, 2026-11-28)
			app.emuvo.common.RestartRequest.askIfNeeded(this, gameId, this::exitToLibrary);
			settings = loadSettings();
			if (settings != null) app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
			pad.setup(Platform.PSP, settings);
			pad.refreshLayout();
			placeStick();
			applyPadVisibility();
		}
	}

	@Override
	protected void onPause() {
		releasePad();
		releaseHeldKeys("pause");
		handler.removeCallbacks(drawStats);
		// the resume point, in case the app is not come back to (before PPSSPP stops its render loop)
		autoSaveNow("pause");
		super.onPause();
	}

	@Override
	protected void onSaveInstanceState(Bundle outState) {
		super.onSaveInstanceState(outState);
		if (skipResume) outState.putBoolean(STATE_SKIP_RESUME, true);
		if (restartingHere) outState.putBoolean(STATE_RESTART_HERE, true);
		outState.putBoolean(STATE_RESUME_CHECKED, resumeChecked);
		if (pauseMenu != null && pauseMenu.isHeld()) outState.putBoolean(STATE_MENU_OPEN, true);
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		// (system bars: PpssppActivity.onWindowFocusChanged -> updateSystemUiVisibility)
		super.onWindowFocusChanged(hasFocus);
		if (!hasFocus) {
			releasePad();
			releaseHeldKeys("focus lost");
		}
	}

	/** Debug builds: overlay redraws every 5 s ("MBTEST overlay draws ...", tools/ci/frames-check.sh). */
	private final Runnable drawStats = new Runnable() {
		@Override
		public void run() {
			if (pad != null && stick != null) {
				int p = pad.takeDrawCount(), st = stick.takeDrawCount();
				log("overlay draws " + (p + st) + "/5s gamepad=" + p + " stick=" + st
						+ " pad=" + (pad.getVisibility() == View.VISIBLE ? "shown" : "hidden"));
				// (MANUAL-14 test, debug only) a file "test_pad_edit" in the files dir opens the button editor
				File t = new File(getFilesDir(), "test_pad_edit");
				if (t.isFile() && t.delete() && !pad.isEditMode()) pad.setEditMode(true);
				log("psp stick at " + Math.round(stick.getX() + stick.getWidth() / 2f) + " "
						+ Math.round(stick.getY() + stick.getHeight() / 2f) + " size " + stick.getWidth()
						+ " edit " + pad.isEditMode());
			}
			handler.postDelayed(this, 5000);
		}
	};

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
		if (a == app.emuvo.common.PadPlus.HK_QUICK_SAVE) app.emuvo.common.SaveGuard.beforeSave(this, gameId, slot, slotFile(slot), () -> MbBridge.saveState(slot - 1), () -> chooseSlot(true));
		else if (MbBridge.hasState(slot - 1)) loadWithRestorePoint(slot - 1);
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
		if (testReceiver != null) {
			try {
				unregisterReceiver(testReceiver);
			} catch (RuntimeException ignored) {
			}
			testReceiver = null;
		}
		if (perf != null) perf.stop();
		handler.removeCallbacks(stopTimeout);
		handler.removeCallbacks(leaveSaveTimeout);
		handler.removeCallbacks(drawStats);
		if (pauseMenu != null && pauseMenu.isShowing()) {
			afterStop = AFTER_STOP_LIBRARY; // no setPaused(false) from the dismiss callback
			pauseMenu.dismiss();
		}
		MbBridge.setListener(null);
		unregisterAdhocHost();
		stopAdhocFind();
		handler.removeCallbacks(adhocAuto);
		if (isFinishing()) app.emuvo.common.LanPresence.stop();
		boolean leaving = isFinishing(); // false for the engine restart (recreate)
		super.onDestroy(); // with closeEngine: the engine shuts down here, its saves are written
		if (leaving) syncSavesBack();
		if (leaving && gameId != null) PlayingMarker.set(this, gameId, false);
		// debug builds: memory of the engine process after the engine shut down (tools/ci/mem-cycle.sh)
		MemProbe.later("game-exit psp");
		if (leaving) EngineSession.PSP.closed(this);
	}
}
