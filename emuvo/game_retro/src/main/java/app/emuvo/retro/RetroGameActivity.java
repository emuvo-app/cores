/*
 * SPDX-License-Identifier: GPL-3.0-or-later WITH Emuvo-Google-Play-exception
 * Copyright (C) 2026 Emuvo
 * See LICENSE-EXCEPTION.md for the additional permission under GPL-3.0 section 7.
 */
package app.emuvo.retro;

import app.emuvo.common.PhonePadServer;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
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
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.lifecycle.FlowLiveDataConversions;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.swordfish.libretrodroid.GLRetroView;
import com.swordfish.libretrodroid.GLRetroViewData;
import com.swordfish.libretrodroid.Variable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import app.emuvo.common.AppScreens;
import app.emuvo.common.BuildConfig;
import app.emuvo.common.DataChanged;
import app.emuvo.common.EngineMenu;
import app.emuvo.common.GameExtras;
import app.emuvo.common.GamePaths;
import app.emuvo.common.GameRef;
import app.emuvo.common.PlayingMarker;
import app.emuvo.common.R;
import app.emuvo.common.GamepadBindings;
import app.emuvo.common.GamepadView;
import app.emuvo.common.LayoutScope;
import app.emuvo.common.PadRumble;
import app.emuvo.common.PauseMenu;
import app.emuvo.common.PerfOverlay;
import app.emuvo.common.Platform;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.StartHold;
import app.emuvo.common.SystemFiles;
import app.emuvo.common.CoreOptions;
import app.emuvo.common.GraphicsSettings;
import app.emuvo.common.SettingsRows;

/** Runs a console game with the platform's libretro core and an on-screen controller. */
public class RetroGameActivity extends AppCompatActivity implements GamepadView.Listener {
	private static final String TAG = "RetroGameActivity";
	/** extras of the host (RetroLauncher in Emuvo, the open host): GameExtras + these */
	public static final String EXTRA_CORE_PATH = "mb_core_path", EXTRA_STATE_NOTE = "mb_state_note";
	private static final int STATE_SLOTS = 5; // (owner, 2026-12-15: 5 slots, was 3)

	private GameRef game;
	/** the game file the host chose (the app's copy or the cache copy of a folder game) */
	private String gamePath;
	/** the core library (the host checked it) */
	private String corePath;
	private Platform platform;
	private RetroSettings settings;
	private volatile GLRetroView retroView;
	private GamepadView gamepad;
	private boolean firstFrame = true;
	private long frames;
	/** Settings → Show FPS, battery and temperature */
	@androidx.annotation.Nullable private PerfOverlay perf;
	private volatile boolean failed;
	/** this screen set the game's "playing" marker (PlayingMarker) */
	private boolean playingSet;
	/** «Играть» on a game with «Продолжить»: this start does not load the resume point */
	private boolean freshStart;
	private BroadcastReceiver testReceiver;
	/**
	 * LibretroDroid holds one core per process: the game screen that owns it. A new game screen
	 * is created before the old one's onDestroy, which would destroy the new screen's core
	 * (LibretroDroid.destroy in GLRetroView.onDestroy); the old one releases its core on pause.
	 */
	private static java.lang.ref.WeakReference<RetroGameActivity> live = new java.lang.ref.WeakReference<>(null);
	/** the core of this screen was unloaded early ({@link #releaseCore}) */
	private boolean coreReleased;
	/** LibretroDroid reported a core error (load library / game, GL): no destroy() for this core */
	private boolean coreAborted;
	/** frame events of the view; release builds stop following them after the first frame */
	private androidx.lifecycle.LiveData<GLRetroView.GLRetroEvents> frameEvents;

	/** Debug builds only: broadcasts used by the automated emulator test (adb shell am broadcast). */
	public static final String TEST_SAVE = "app.emuvo.test.SAVE_STATE";
	/** FEATURE PACK 01 test (tools/ci/save-protect-test.sh): --es op save|load|undosave|undoload|probe|pause|resume --ei slot N */
	public static final String TEST_SLOT = "app.emuvo.test.SLOT";
	public static final String TEST_LOAD = "app.emuvo.test.LOAD_STATE";
	public static final String TEST_EXIT = "app.emuvo.test.EXIT";
	/** №19 test (tools/ci/opt19-perf.sh): --es key mb_perf_overlay|mb_perf_battery|mb_perf_temp --ez on true|false */
	public static final String TEST_PERF = "app.emuvo.test.PERF";
	public static final String TEST_KEY = "app.emuvo.test.KEY";
	/** package C+D tests: type a text on the on-screen keyboard (touches) / move and click the virtual mouse */
	public static final String TEST_TYPE = "app.emuvo.test.TYPE";
	public static final String TEST_MOUSE = "app.emuvo.test.MOUSE";
	/** package C+D completion: the disk control without taps (--ei disk n: insert disk n (0-based); --ez reset true) */
	public static final String TEST_DISK = "app.emuvo.test.DISK";
	/** tests: the time the finger of a drag went down (a later "liftNow" lifts it) */
	private long testDragDown;
	public static final String TEST_PHONEPAD = "app.emuvo.test.PHONEPAD";
	public static final String TEST_NET = "app.emuvo.test.NET";
	/** debug: consoles linked (tools/ci/link-emu.sh): host, or join an address */
	public static final String TEST_LINK = "app.emuvo.test.LINK";
	/**
	 * Debug: this game's screen format / aspect ratio / picture size / orientation, applied at once
	 * (extras format, ratio, scale, orientation; -1 or absent: unchanged, "clear": as the console's);
	 * the result is logged (MBTEST "play picture …"). tools/ci/format-phone.sh.
	 */
	public static final String TEST_FORMAT = "app.emuvo.test.FORMAT";
	/** Release 1.0 (debug): the speed buttons' speed, --ei percent 25..400 (tools/ci/ff-test.sh) */
	public static final String TEST_SPEED = "app.emuvo.test.SPEED";


	@Override
	protected void onCreate(@Nullable Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		app.emuvo.common.ProcessRules.check(this);
		app.emuvo.common.DataChanged.watch(getApplication());
		// never two cores at once: a game screen still open (another task, a restart that did not
		// pause it) gives its core up before this one creates its own
		RetroGameActivity prev = live.get();
		if (prev != null && prev != this && !prev.isDestroyed()) {
			prev.failed = true; // its saves were written when it paused
			prev.releaseCore();
			if (!prev.isFinishing()) prev.finish();
			log("previous game screen closed");
		}
		live = new java.lang.ref.WeakReference<>(this);
		// everything the host decided comes in the Intent (GameExtras): the host checked the
		// offline rule, the core and the game file before it started this screen
		Intent in = getIntent();
		String id = in.getStringExtra(GameExtras.GAME_ID);
		// (owner, 2026-12-13) a game without any picture gets one from its own screen (CoverSnap)
		app.emuvo.common.CoverSnap.schedule(this, id);
		platform = Platform.byId(in.getStringExtra(GameExtras.PLATFORM));
		gamePath = in.getStringExtra(GameExtras.GAME_PATH);
		corePath = in.getStringExtra(EXTRA_CORE_PATH);
		game = id != null ? new GameRef(id, in.getStringExtra(GameExtras.TITLE)) : null;
		log("check " + (game != null ? game.title : null) + " core=" + corePath);
		app.emuvo.common.SaveVault.useCore(corePath); // resume points: the layout follows the core
		if (game == null || platform == null || gamePath == null || corePath == null || !new File(gamePath).isFile()) {
			fail(getString(R.string.mb_cannot_start));
			return;
		}
		// Release 1.0: a system this edition does not include (DOS in production) does not start here
		// either, whatever sent the intent (the library's LaunchCheck refuses it first)
		if (!platform.isEnabledInThisBuild()) {
			log("platform not in this edition: " + platform.id);
			fail(getString(R.string.mb_cannot_start));
			return;
		}
		settings = RetroSettings.load(game.settingsFile(this), platform);
		app.emuvo.common.GameScope.use(this, settings); // this game's own corner line and vibration (UI-48)
		if ((!systemTried.contains(platform) || systemPreparing(platform))
				&& SystemFiles.needsPrepare(this, platform, settings, GamePaths.systemDir(this))) {
			// first start of a system with bundled engine files (GameCube/Wii, ARMSX2: tens of MB):
			// copied off the main thread, then this screen starts again
			systemTried.add(platform);
			prepareSystemThenRestart();
			return;
		}
		if (savedInstanceState == null && app.emuvo.common.FreshStart.take(this, game.id)) freshStart = true;
		// GBA link cable (Pokémon, Advance Wars…): this start runs gpSP, which links consoles
		if (platform == Platform.GBA) {
			String[] lk = takeGbaLink();
			String gp = lk != null ? app.emuvo.common.CoreLocator.find(this, "libgpsp_libretro_android.so") : null;
			if (gp != null) {
				corePath = gp;
				linkCore = "gpsp";
				app.emuvo.common.SaveVault.useCore(corePath);
				pendingLink = lk;
				freshStart = true; // mGBA's resume point is not gpSP's
				log("link: GBA with gpSP as " + lk[0]);
			}
		}
		PlayingMarker.set(this, game.id, true);
		playingSet = true;
		slots = new PlayerSlots(this, effectivePlayers());
		// this game's own choice (UI-48), else the console's
		stickDpad = settings != null && settings.stickDpad != null ? settings.stickDpad : platform.stickAsDpad(this);
		connectPads();
		inputManager = (android.hardware.input.InputManager) getSystemService(INPUT_SERVICE);
		inputManager.registerInputDeviceListener(padListener, new android.os.Handler(android.os.Looper.getMainLooper()));
		SystemFiles.prepare(this, platform, settings, GamePaths.systemDir(this));
		applyOrientation();
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
		hideSystemBars();

		// (Dev 2026-12-22) Namco System 246 / 256 runs on the same Play! core: the same set-up (w724: it crashed at start
		// without the JavaVM)
		if (platform == Platform.PS2 || platform == Platform.NAMCO246) {
			// Play! keeps its data in $EXTERNAL_STORAGE/"Play Data Files" (/sdcard on phones), which
			// apps cannot write any more: point it at the app's own folder or the core aborts
			File playDir = new File(GamePaths.root(this), "play");
			//noinspection ResultOfMethodCallIgnored
			playDir.mkdirs();
			try {
				android.system.Os.setenv("EXTERNAL_STORAGE", playDir.getAbsolutePath(), true);
			} catch (Exception e) {
				Log.w(TAG, "setenv", e);
			}
			// Play!'s PS2 thread attaches itself to Java: loading the core here first runs its
			// JNI_OnLoad (the JavaVM; tools/cores/build-cores.sh), LibretroDroid then gets the same
			// library. Without it the game closed at start.
			if (corePath != null) {
				try {
					System.load(corePath);
				} catch (Throwable t) {
					Log.w(TAG, "play core JNI", t);
				}
			}
		}
		if (platform == Platform.PSP) SystemFiles.importPpssppSaves(this, game.savesDir(this));
		GLRetroViewData data = new GLRetroViewData(this);
		// OpenGL systems: through libmbgl, which keeps the core's GL state off LibretroDroid's picture
		data.setCoreFilePath(GlShim.wrap(this, platform, corePath));
		// the console's screen format, volume and speed (Settings → Emulators → the console)
		startPlay();
		data.setGameFilePath(gamePath);
		data.setSystemDirectory(GamePaths.systemDir(this).getAbsolutePath());
		data.setSavesDirectory(game.savesDir(this).getAbsolutePath());
		data.setShader(RetroShaders.shader(GraphicsSettings.filter(this, settings)));
		data.setRumbleEventsEnabled(true); // game vibration: to the gamepad, or the phone (PadRumble)
		if (app.emuvo.common.Orientation.portrait(this, app.emuvo.common.Orientation.game(this, settings))) {
			// keep the picture at the top so the controller below does not cover it (e.g. DS screens)
			data.setViewportAlignment(com.swordfish.libretrodroid.ViewportAlignment.TOP);
		}
		Variable[] startVars = coreVariables();
		for (Variable x : startVars) runningVariables.put(x.getKey(), x.getValue());
		data.setVariables(startVars);
		app.emuvo.common.DurableWrites.drain(5000); // (QA m3) a save of the screen before, still being written
		byte[] sram = readFile(sramFile());
		if (sram != null) data.setSaveRAMState(sram);

		if (platform == Platform.PSP) requestSixtyHz();
		retroView = new GLRetroView(this, data);
		// rotation (the screen keeps running: configChanges) or the window's size: the picture again
		retroView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			if (r - l != or - ol || b - t != ob - ot) v.post(this::applyPlayPicture);
		});
		// Settings → Emulators → the console → Sound (each console its own)
		setGameAudio(soundPref());
		getLifecycle().addObserver(retroView);
		if (platform == Platform.PSP && android.os.Build.VERSION.SDK_INT >= 30) {
			retroView.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
				@Override
				public void surfaceCreated(@androidx.annotation.NonNull android.view.SurfaceHolder h) {
					try {
						h.getSurface().setFrameRate(60f, android.view.Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
					} catch (Exception e) {
						Log.w(TAG, "setFrameRate", e);
					}
				}

				@Override
				public void surfaceChanged(@androidx.annotation.NonNull android.view.SurfaceHolder h, int f, int w, int hh) {
				}

				@Override
				public void surfaceDestroyed(@androidx.annotation.NonNull android.view.SurfaceHolder h) {
				}
			});
		}
		retroView.setFocusable(true);
		retroView.setFocusableInTouchMode(true);
		FlowLiveDataConversions.asLiveData(retroView.getGLRetroErrors()).observe(this, this::onCoreError);
		PadRumble.refresh(this, platform);
		FlowLiveDataConversions.asLiveData(retroView.getRumbleEvents()).observe(this, ev ->
				PadRumble.rumble(this, ev.getPort(), ev.getStrengthWeak(), ev.getStrengthStrong()));
		frameEvents = FlowLiveDataConversions.asLiveData(retroView.getGLRetroEvents());
		frameEvents.observe(this, frameObserver);

		gamepad = new GamepadView(this);
		// speed-up 1,5×–4× and slow-down 0,75×–0,25× (UI-45: LibretroDroid's runs per frame, libmbgl's pacing)
		gamepad.setSpeedSupport(app.emuvo.common.SpeedSupport.fast(app.emuvo.common.SpeedSupport.LIBRETRO),
				app.emuvo.common.SpeedSupport.slow(app.emuvo.common.SpeedSupport.LIBRETRO));
		gamepad.setHotkeys(hotkeysNow()); // FEATURE-40: quick save / load, Rewind while it is on
		gamepad.setup(platform, settings);
		gamepad.setListener(this);
		gamepad.setVisibility(settings.padVisible && !app.emuvo.common.TvMode.noTouch(this) ? View.VISIBLE : View.GONE);

		ImageButton menu = new ImageButton(this);
		menu.setImageResource(R.drawable.ic_more);
		menu.setBackgroundResource(R.drawable.bg_mb_menu_button);
		menu.setContentDescription(getString(R.string.mb_menu));
		menu.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d),
				Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		mlp.topMargin = (int) (6 * d);

		FrameLayout root = new FrameLayout(this);
		root.setBackgroundColor(0xFF000000);
		root.addView(retroView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		presentationFrame(root);
		root.addView(gamepad, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		root.addView(menu, mlp);
		gameRoot = root;
		setContentView(root);
		// (owner 2026-12-17 «Енгіз», EMUVO_SECOND_SCREEN.html) a TV on HDMI / Miracast: the game full screen there
		secondScreenAtStart();
		// (owner, 2026-12-11 23:29: gamepads with as little delay as possible) Android 11+: a gamepad's sticks and
		// triggers delivered as they come, not gathered up to the screen's next refresh (up to 16 ms later)
		if (android.os.Build.VERSION.SDK_INT >= 30) {
			for (View v : new View[]{root, retroView}) {
				v.requestUnbufferedDispatch(InputDevice.SOURCE_JOYSTICK);
				v.requestUnbufferedDispatch(InputDevice.SOURCE_GAMEPAD);
			}
		}
		perf = PerfOverlay.attach(this, () -> frames);
		// «Пульт ТВ» (owner 2026-12-16): on a TV with a paired phone, its gamepad opens by itself (the phone pad server
		// starts now, the paired phone let in without the invitation)
		app.emuvo.common.RemoteLink.attach(this, platform, game.title, ids -> {
			if (!startPhones()) return null;
			phones.trust(ids);
			// (owner's MiTV 2026-12-16: the TV's own remote and voice search held players 1 and 2: «no free place»)
			// the paired phone plays player 1; who held it moves on
			phoneTarget = 0;
			return phones.port() + " " + phones.key();
		});
		retroView.requestFocus();
		if (BuildConfig.DEBUG) registerTestReceiver();
		if (BuildConfig.DEBUG) watchMainThread();
	}

	private static void log(String msg) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", msg);
	}

	/** systems whose bundled files were copied (or tried) by this process: copied once only */
	private static final java.util.Set<Platform> systemTried = java.util.EnumSet.noneOf(Platform.class);
	/**
	 * systems whose copy thread still runs: a game screen closed during "Preparing…" and opened
	 * again waits for it on its own thread (it used to copy the same files on the main thread)
	 */
	private static final java.util.Map<Platform, Integer> systemCopies = new java.util.EnumMap<>(Platform.class);
	/** held while a copy thread copies: one copy at a time (never taken on the main thread) */
	private static final Object systemCopyLock = new Object();

	private static boolean systemPreparing(Platform p) {
		synchronized (systemCopies) {
			return systemCopies.containsKey(p);
		}
	}

	private static void systemCopyCount(Platform p, int delta) {
		synchronized (systemCopies) {
			Integer n = systemCopies.get(p);
			int next = (n != null ? n : 0) + delta;
			if (next > 0) systemCopies.put(p, next);
			else systemCopies.remove(p);
		}
	}

	/** Copies the engine's bundled files on a background thread, then recreates this screen. */
	private void prepareSystemThenRestart() {
		failed = true; // nothing to save from this pass
		// Emuvo's loading screen (step "emulator") while the system files are copied once
		android.widget.FrameLayout box = new android.widget.FrameLayout(this);
		box.setBackgroundColor(0xFF000000);
		setContentView(box);
		app.emuvo.common.LoadingScreen ls = app.emuvo.common.LoadingScreen.show(this, platform,
				game != null ? game.title : null, game != null ? game.id : null);
		if (ls != null) {
			ls.noTimeout();
			ls.step(1);
			ls.status(getString(R.string.mb_game_preparing));
		}
		Platform p = platform;
		RetroSettings s = settings;
		File systemDir = GamePaths.systemDir(this);
		systemCopyCount(p, 1);
		new Thread(() -> {
			long t0 = android.os.SystemClock.uptimeMillis();
			try {
				// one copy at a time: a second thread waits here, then finds the marker
				synchronized (systemCopyLock) {
					SystemFiles.prepare(this, p, s, systemDir);
				}
			} finally {
				systemCopyCount(p, -1);
			}
			log("system files " + p.name() + " prepared in " + (android.os.SystemClock.uptimeMillis() - t0)
					+ " ms off the main thread");
			runOnUiThread(() -> {
				if (!isFinishing() && !isDestroyed()) recreate();
			});
		}, "mb-system-files").start();
	}

	/** Shows why the game cannot run and closes the screen. */
	private void fail(String message) {
		failed = true;
		log("fail: " + message);
		app.emuvo.common.ConfirmDialogs.notice(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(R.string.mb_cannot_start)
				.setMessage(message)
				.setCancelable(false)
				.setPositiveButton(android.R.string.ok, (d, w) -> finish())
				.show());
	}

	/**
	 * PSP: like PPSSPP's own app (its AndroidFramerateMode, surface.setFrameRate), the screen runs
	 * at 60 Hz while a PSP game is shown, so each PSP frame stays on screen equally long on
	 * 90/120 Hz phones.
	 */
	private void requestSixtyHz() {
		if (android.os.Build.VERSION.SDK_INT < 23) return;
		try {
			android.view.Display d = getWindowManager().getDefaultDisplay();
			android.view.Display.Mode cur = d.getMode();
			for (android.view.Display.Mode m : d.getSupportedModes()) {
				if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
						&& Math.abs(m.getRefreshRate() - 60f) < 1f) {
					WindowManager.LayoutParams lp = getWindow().getAttributes();
					lp.preferredDisplayModeId = m.getModeId();
					getWindow().setAttributes(lp);
					break;
				}
			}
			log("psp display " + cur.getRefreshRate() + " Hz -> 60 Hz requested");
		} catch (Exception e) {
			Log.w(TAG, "display mode", e);
		}
	}

	private int resolution() {
		return GraphicsSettings.resolution(this, platform, settings);
	}

	/** Resolution and aspect the core was started with (they only change on a restart). */
	private int startedResolution = -1, startedAspect = -1;

	/** Name of the running core (also the key of its settings file). */
	private String coreId() {
		if (linkCore != null) return linkCore;
		// a console with a second engine (PS1: SwanStation beside PCSX ReARMed): the core the
		// library chose, from its file name (lib<core>_libretro_android.so)
		if (corePath != null) {
			String n = corePath.substring(Math.max(corePath.lastIndexOf('/'), corePath.lastIndexOf('!')) + 1);
			if (n.startsWith("lib") && n.endsWith("_libretro_android.so")) {
				String lib = n.substring(3, n.length() - "_libretro_android.so".length());
				// the console's own library: its own settings (Game Boy on the GBA's mGBA: "mgba@gb")
				return lib.equals(platform.core) ? platform.optionsCore() : lib;
			}
		}
		return platform.optionsCore();
	}

	/** gpSP for a GBA link-cable start (the platform's own core otherwise) */
	private String linkCore;
	/** {"host"|"join", address} to start the link with once the game runs */
	private String[] pendingLink;

	private Variable[] coreVariables() {
		java.util.List<Variable> v = new java.util.ArrayList<>();
		CoreOptions opts = CoreOptions.load(this, coreId());
		int r = Math.max(1, Math.min(GraphicsSettings.maxResolution(platform), resolution()));
		if (startedResolution < 0) {
			startedResolution = resolution();
			startedAspect = GraphicsSettings.aspect(this, settings);
		}
		{
			switch (platform) {
				case PSP:
					v.add(new Variable("ppsspp_internal_resolution", new String[]{"480x272", "960x544",
							"1440x816", "1920x1088", "2400x1360", "2880x1632", "3360x1904", "3840x2176"}[r - 1], null));
					// Emuvo defaults (the compared PPSSPP setup) unless the user chose otherwise
					for (java.util.Map.Entry<String, String> e : CoreOptions.mbDefaults(coreId()).entrySet()) {
						if (isResolutionKey(e.getKey())) continue; // from Graphics (added above)
						v.add(new Variable(e.getKey(), e.getValue(), null));
					}
					break;
				case DREAMCAST:
					v.add(new Variable("flycast_internal_resolution",
							new String[]{"640x480", "1280x960", "1920x1440"}[Math.min(r, 3) - 1], null));
					break;
				case PS2:
				case NAMCO246:
					// 1x only: Play! draws a higher resolution beyond the picture LibretroDroid shows
					// (it does not tell the new size), only a corner of the game was on the screen
					v.add(new Variable("play_res_multi", "1x", null));
					break;
				case N64:
					v.add(new Variable("mupen64plus-43screensize",
							new String[]{"640x480", "960x720", "1280x960"}[r - 1], null));
					// game vibration: a Rumble Pak in player 1's controller (the emulator's own
					// settings can put the Controller Pak back, for games that save on it)
					if (PadRumble.enabled(this)) v.add(new Variable("mupen64plus-pak1", "rumble", null));
					break;
				case NDS:
					// game vibration: a Rumble Pak in the GBA slot (the DS accessory; games that
					// know it vibrate, others ignore it)
					if (PadRumble.enabled(this)) v.add(new Variable("melonds_slot2_device", "rumble-pak", null));
					// the DS microphone (3.8): the pad's MIC button (RetroPad L2, held) blows into it;
					// LibretroDroid has no microphone interface, so the core's built-in blow sound
					v.add(new Variable("melonds_mic_input", "blow", null));
					break;
				case N3DS:
					// (Dev 2026-12-20) Azahar: its OpenGL ES renderer (LibretroDroid gives a GLES 3 context; this core
					// is built without Vulkan), the resolution as chosen
					v.add(new Variable("citra_graphics_api", "OpenGL", null));
					v.add(new Variable("citra_resolution_factor", String.valueOf(r), null));
					break;
				case GAMECUBE:
				case WII:
					v.add(new Variable("dolphin_efb_scale", String.valueOf(r), null));
					break;
				case JAGUAR:
				case JAGUARCD:
					// package C: Virtual Jaguar leaves keypad 7, 8, 9, * and # off the pad; the touch keypad
					// puts them on the sticks (GamepadView), the core is told which (player can change them)
					v.add(new Variable("virtualjaguar_p1_retropad_analog_ru", "num_7", null));
					v.add(new Variable("virtualjaguar_p1_retropad_analog_rd", "num_8", null));
					v.add(new Variable("virtualjaguar_p1_retropad_analog_lu", "num_9", null));
					v.add(new Variable("virtualjaguar_p1_retropad_analog_rl", "star", null));
					v.add(new Variable("virtualjaguar_p1_retropad_analog_rr", "hash", null));
					break;
				case ZX:
					// package D: Emuvo's Spectrum carries no Amstrad ROM, only the free SE BASIC ROM
					// (tools/cores/fuse/free-roms.py). With the player's own 48K ROM (system/fuse/48.rom,
					// LaunchCheck asks for it) the 48K Spectrum, else the Spectrum SE (unless chosen otherwise)
					v.add(new Variable("fuse_machine", new java.io.File(GamePaths.systemDir(this), "fuse/48.rom").isFile()
							? "Spectrum 48K" : "Spectrum SE", null));
					break;
				default:
					break;
			}
		}
		// the emulator's own settings (Menu → Emulator settings) override the defaults above,
		// except the resolution when it was chosen in the graphics settings (general or this game's)
		boolean ownResolution = settings.resolution > 0 || GraphicsSettings.chosenResolution(this, platform) > 0;
		java.util.Map<String, Variable> byKey = new java.util.LinkedHashMap<>();
		for (Variable x : v) byKey.put(x.getKey(), x);
		for (java.util.Map.Entry<String, String> e : opts.values.entrySet()) {
			if (ownResolution && byKey.containsKey(e.getKey()) && isResolutionKey(e.getKey())) continue;
			byKey.put(e.getKey(), new Variable(e.getKey(), e.getValue(), null));
		}
		// also over an earlier choice in the emulator's own settings
		if (platform == Platform.PS2 || platform == Platform.NAMCO246) {
			byKey.put("play_res_multi", new Variable("play_res_multi", "1x", null));
		}
		// 3–4 players on a PlayStation: the core's Multitap on port 1 (ports 0–3 = players 1–4)
		if (platform == Platform.PSX && effectivePlayers() > 2) {
			CoreOptions.Def mt = null;
			for (CoreOptions.Def d : opts.defs) if (d.key.toLowerCase(java.util.Locale.ROOT).contains("multitap")) mt = d;
			if (mt != null) {
				String on = null;
				boolean both = effectivePlayers() > 5; // 6–8 players: a Multitap in each port
				for (String val : mt.values) {
					String l = val.toLowerCase(java.util.Locale.ROOT);
					if (both ? l.contains("1") && l.contains("2") : l.contains("1") && !l.contains("2")) on = val;
				}
				if (on == null) for (String val : mt.values) if (val.equalsIgnoreCase("enabled")) on = val;
				if (on != null) {
					byKey.put(mt.key, new Variable(mt.key, on, null));
					log("multitap " + mt.key + "=" + on);
				}
			}
		}
		// (owner, 2026-12-13) 3–4 players on a Mega Drive / Mega-CD: Sega's Team Player (clownmdemu's "sega" protocol; an
		// EA 4 Way Play game: «ea» in the game's emulator options, which come after this)
		if ((platform == Platform.MEGADRIVE || platform == Platform.SEGACD) && effectivePlayers() > 2) {
			byKey.put("clownmdemu_input_protocol", new Variable("clownmdemu_input_protocol", "sega", null));
			log("md protocol sega (team player)");
		}
		// this game's own emulator options
		for (java.util.Map.Entry<String, String> e : settings.coreOptions.entrySet()) {
			byKey.put(e.getKey(), new Variable(e.getKey(), e.getValue(), null));
			log("game option " + e.getKey() + "=" + e.getValue());
		}
		// (owner 2026-12-16 23:59 «SNES ойынының дауысы қатып жатыр») a 32-bit ARM box (the owner's Xiaomi TV): bsnes ran
		// Yoshi's Island at about half speed (300 frames in 9.3 s, sound ~20 % of its rate) — its own fast paths on
		// (fast PPU, fast DSP, delayed co-processor sync) and the 4× Mode 7 supersampling off, which a weak CPU cannot carry
		if (platform == Platform.SNES && android.os.Build.SUPPORTED_64_BIT_ABIS.length == 0) {
			java.util.Set<String> has = new java.util.HashSet<>();
			for (CoreOptions.Def d : opts.defs) has.add(d.key);
			String[][] fast = {{"bsnes_ppu_fast", "ON"}, {"bsnes_dsp_fast", "ON"}, {"bsnes_coprocessor_delayed_sync", "ON"},
					{"bsnes_mode7_supersample", "OFF"}, {"bsnes_mode7_scale", "1x"}, {"bsnes_run_ahead_frames", "OFF"},
					{"bsnes_cpu_fastmath", "ON"},
					// (owner 00:40: 35 FPS, slow and crackling) every other picture drawn: the game and its sound at full
					// speed (bsnes' own frame skip, tools/cores/build-cores.sh)
					{"bsnes_frameskip", "1"},
					// (owner 02:08, experiment) Yoshi's Island still ~33 fps with frame skip: the SuperFX chip is the load;
					// its clock at 60 % (only SuperFX games; the chip's effects may lag a little)
					{"bsnes_sfx_overclock", "60"}};
			for (String[] kv : fast) {
				if (!has.isEmpty() && !has.contains(kv[0]) && !kv[0].equals("bsnes_frameskip") && !kv[0].equals("bsnes_sfx_overclock")) continue;
				byKey.put(kv[0], new Variable(kv[0], kv[1], null));
			}
			log("snes 32-bit: bsnes fast options");
		}
		// values Emuvo always passes (PSP: duplicate frames keep the game at real speed)
		for (java.util.Map.Entry<String, String> e : CoreOptions.forced(coreId()).entrySet()) {
			byKey.put(e.getKey(), new Variable(e.getKey(), e.getValue(), null));
		}
		if (BuildConfig.DEBUG) {
			// (NIGHT 05 §6.1: every system, so a test sees which value each option reaches the core with;
			//  debug builds only — the release build logs nothing of it)
			boolean psp = platform == Platform.PSP;
			StringBuilder sb = new StringBuilder(psp ? "psp variables" : "core variables");
			// (other systems: " | " between the options — values may hold spaces)
			for (Variable x : byKey.values()) sb.append(psp ? " " : " | ").append(x.getKey()).append('=').append(x.getValue());
			log(sb.toString());
		}
		// aspect ratio from the graphics settings, for cores that have such an option
		if (GraphicsSettings.aspect(this, settings) == GraphicsSettings.ASPECT_WIDE) {
			CoreOptions.Def a = GraphicsSettings.aspectDef(this, coreId());
			String wide = a != null ? GraphicsSettings.wideValue(a) : null;
			if (wide != null) byKey.put(a.key, new Variable(a.key, wide, null));
		}
		// «Оригинал»: no wide view, whatever the core's option says (UI-44: only with 16:9 / Весь экран)
		if (GraphicsSettings.format(this, settings) == GraphicsSettings.FORMAT_ORIGINAL) {
			String[] w = app.emuvo.common.WideView.option(platform, byKey.keySet());
			if (w != null) byKey.put(w[0], new Variable(w[0], w[2], null));
		}
		log("variables " + byKey.size() + " res=" + r);
		return byKey.values().toArray(new Variable[0]);
	}

	private static boolean isResolutionKey(String k) {
		return k.equals("ppsspp_internal_resolution") || k.equals("flycast_internal_resolution")
				|| k.equals("play_res_multi") || k.equals("mupen64plus-43screensize") || k.equals("dolphin_efb_scale");
	}

	private boolean openedCoreOptions;
	/** variables the core is running with (to send only what changed) */
	private java.util.Map<String, String> runningVariables = new java.util.HashMap<>();


	/** Back from the emulator settings: changed options go to the core at once. */
	private void applyCoreOptionChanges() {
		RetroSettings fresh = RetroSettings.load(game.settingsFile(this), platform);
		settings.coreOptions = fresh.coreOptions;
		CoreOptions defs = CoreOptions.load(this, coreId());
		java.util.List<Variable> changed = new java.util.ArrayList<>();
		boolean restart = false;
		for (Variable v : coreVariables()) {
			String old = runningVariables.get(v.getKey());
			if (v.getValue() != null && !v.getValue().equals(old)) {
				changed.add(new Variable(v.getKey(), v.getValue(), null));
				CoreOptions.Def d = defs.find(v.getKey());
				if (d != null && d.needsRestart()) restart = true;
			}
		}
		if (changed.isEmpty() || retroView == null) return;
		retroView.updateVariables(changed.toArray(new Variable[0]));
		for (Variable v : changed) {
			runningVariables.put(v.getKey(), v.getValue());
			log("option " + v.getKey() + "=" + v.getValue());
		}
		if (restart) askRestart();
	}

	private void askRestart() {
		app.emuvo.common.ConfirmDialogs.style(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setMessage(R.string.mb_coreopts_restart_now)
				.setPositiveButton(R.string.mb_gfx_restart, (d, w) -> {
					saveSram(true);
					saveAutoState(true);
					AppScreens.launchGame(this, game.id);
				})
				.setNegativeButton(R.string.mb_gfx_later, null)
				.show(), false);
	}

	private void onCoreError(Integer code) {
		// GLRetroView stops calling the core after such an error (its isAborted), and its own
		// onDestroy skips LibretroDroid.destroy(); releaseCore must skip it too
		if (code != null && code != GLRetroView.ERROR_GENERIC) coreAborted = true;
		if (failed || code == null) return;
		log("core error " + code);
		String core = new File(corePath).getName();
		String msg;
		switch (code) {
			case GLRetroView.ERROR_LOAD_LIBRARY:
				msg = getString(R.string.mb_err_load_library, core);
				break;
			case GLRetroView.ERROR_LOAD_GAME:
				msg = getString(R.string.mb_err_load_game, new File(gamePath).getName(), platform.title);
				if (platform.needsBios()) msg += "\n\n" + getString(R.string.mb_err_maybe_bios);
				break;
			case GLRetroView.ERROR_GL_NOT_COMPATIBLE:
				msg = getString(R.string.mb_err_gl);
				break;
			case GLRetroView.ERROR_SERIALIZATION:
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_state_failed);
				return;
			default:
				msg = getString(R.string.mb_err_generic, code);
		}
		fail(msg);
	}

	private boolean framesWatched = true;
	private final androidx.lifecycle.Observer<GLRetroView.GLRetroEvents> frameObserver = ev -> {
		if (ev instanceof GLRetroView.GLRetroEvents.FrameRendered) onFrame();
	};

	/** each frame is told to the main thread (touches are handled there) only while something needs it */
	private void watchFrames() {
		netLook();
		if (frameEvents == null || firstFrame) return;
		boolean fps = settings.perfFps != null ? settings.perfFps : PerfOverlay.fps(this);
		boolean want = BuildConfig.DEBUG || fps || rewindAllowed();
		if (want == framesWatched) return;
		framesWatched = want;
		if (want) frameEvents.observe(this, frameObserver);
		else frameEvents.removeObserver(frameObserver);
	}

	/** a game over the network or the link cable began or ended: no speed buttons, no rewinding meanwhile */
	private boolean netLook() {
		boolean netNow = net != null || linkCore != null;
		if (netNow != rewindNet) {
			rewindNet = netNow;
			if (gamepad != null) gamepad.setNetSession(netNow);
			if (netNow && rewindBuf != null) rewindBuf.clear();
		}
		return netNow;
	}

	private void onFrame() {
		frames++;
		rewindFrame();
		if (firstFrame) {
			firstFrame = false;
			log("first frame " + game.title + " (" + platform.name() + ")");
			// (2026-12-20, w466) the core gave its first frame: the start worked (a game whose first pictures are
			// black, ScummVM's, kept the loading screen and so its «starting» mark: Safe Mode was offered next time)
			app.emuvo.common.SafeMode.ok(this, game.id);
			if (pendingLink != null) {
				String[] lk = pendingLink;
				pendingLink = null;
				statsHandler.postDelayed(() -> {
					if ("host".equals(lk[0])) hostLink();
					else joinLink(lk[1], LINK_PORT);
				}, 500);
			}
			try {
				CoreOptions opts = CoreOptions.load(this, coreId());
				String[] keys, descs;
				// (Android 6 / 7: LibretroDroid's getVariables() aborts the process with a core of ~120 options,
				// JNI local reference table overflow; the names come from libmbgl there)
				String[][] defs = android.os.Build.VERSION.SDK_INT < 26 ? GlShim.optionDefs() : null;
				if (defs != null) {
					keys = defs[0];
					descs = defs[1];
				} else if (android.os.Build.VERSION.SDK_INT < 26) {
					keys = new String[0];
					descs = new String[0];
				} else {
					Variable[] vars = retroView.getVariables();
					keys = new String[vars.length];
					descs = new String[vars.length];
					for (int i = 0; i < vars.length; i++) {
						keys[i] = vars[i].getKey();
						descs[i] = vars[i].getDescription();
					}
				}
				opts.updateDefs(keys, descs);
				opts.save(this, coreId());
				log("core options " + opts.defs.size());
			} catch (Throwable t) {
				Log.w(TAG, "core options", t);
			}
			applyControllerType();
			applyPicture();
			applySpeed();
			log("picture filter=" + GraphicsSettings.filter(this, settings) + " scale=" + GraphicsSettings.scale(this, settings)
					+ " res=" + resolution() + " aspect=" + GraphicsSettings.aspect(this, settings));
			File auto = autoStateFile();
			boolean fresh = freshStart;
			freshStart = false;
			if (fresh) log("resume skipped (fresh start)");
			// a resume point made on a device of the other ABI (a phone's state on a 32-bit TV): the game starts anew
			boolean otherAbi = !fresh && auto.exists() && app.emuvo.common.SaveVault.otherAbi(auto);
			if (otherAbi) log("resume skipped (state of the other ABI)"); else if (!fresh && auto.exists()) log("resume layout ok");
			if (!fresh && !otherAbi && auto.exists()) {
				app.emuvo.common.DurableWrites.drain(5000);
				byte[] st = readFile(auto);
				boolean ok = st != null && retroView.unserializeState(st, true);
				log("resume " + ok);
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, ok ? R.string.mb_resumed : R.string.mb_state_failed);
			}
			// release builds only needed the first frame: no main-thread call per frame any more
			// (still needed for the FPS of the performance overlay)
			watchFrames();
			// the pause menu was opened while the game loaded (pauseEmulation waited for this)
			if ((pauseMenu != null && pauseMenu.isHeld()) || (gamepad != null && gamepad.isEditMode())) pauseEmulation();
		} else if (BuildConfig.DEBUG && frames % 300 == 0) {
			log("frames " + frames);
		}
	}

	/**
	 * Unloads the core now instead of in onDestroy (idempotent, main thread). The emulation thread
	 * is paused first; the view's own ON_DESTROY is unhooked so the core is destroyed only once.
	 */
	private void releaseCore() {
		if (retroView == null || coreReleased) return;
		coreReleased = true;
		try {
			retroView.onPause(); // waits until the GL thread stopped stepping the core
		} catch (Throwable t) {
			Log.w(TAG, "pause view", t);
		}
		getLifecycle().removeObserver(retroView);
		if (coreAborted) {
			// create() or the game load failed: destroy() would call into a null core (a core
			// library that did not load: SIGSEGV after the error message) or unload a game that
			// never loaded
			log("core not released (it failed) " + (game != null ? game.title : ""));
			return;
		}
		try {
			com.swordfish.libretrodroid.LibretroDroid.destroy();
		} catch (Throwable t) {
			Log.w(TAG, "release core", t);
		}
		log("core released " + (game != null ? game.title : ""));
	}

	/** Dolphin libretro device types for the Wii Remote modes (RETRO_DEVICE_SUBCLASS(JOYPAD, n)). */
	static int wiiDevice(String mode) {
		if (RetroSettings.WII_NUNCHUK.equals(mode)) return (3 << 8) | 1;
		if (RetroSettings.WII_CLASSIC.equals(mode)) return (4 << 8) | 1;
		return (2 << 8) | 1;
	}

	private void applyControllerType() {
		// package B: Atari800 runs a 5200 cartridge with its "ATARI 5200 Joystick" (analog stick,
		// keypad keys on the pad's buttons): RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_JOYPAD, 2)
		if (platform == Platform.A5200) {
			try {
				for (int port = 0; port < 2; port++) retroView.setControllerType(port, (3 << 8) | 1);
				log("controller type atari 5200 x2");
			} catch (Throwable t) {
				Log.w(TAG, "controller type", t);
			}
			return;
		}
		// package C+D: VICE (C64), Saturn, Neo Geo CD and the computers read the joystick only once a joypad
		// is plugged into the port (lr3 prototype: no fire without it); LibretroDroid never says (C+D
		// completion: AppleWin reads its joystick only then too; openMSX's MSX joystick is its joypad).
		// The Amiga keeps PUAE's defaults: the mouse in Amiga port 0, the joystick in port 1. (Its "mouse
		// button does not reach the game" in package C+D was the test program's: it striped red / green
		// while a button was held, tools/ci/pkgcd/src/amiga_boot.s)
		if (platform == Platform.C64 || platform == Platform.C128 || platform == Platform.VIC20 || platform == Platform.PLUS4
				|| platform == Platform.SATURN
				|| platform == Platform.NEOCD || platform == Platform.CPC || platform == Platform.ZX
				|| platform == Platform.APPLE2 || platform == Platform.MSX) {
			try {
				for (int port = 0; port < 2; port++) retroView.setControllerType(port, 1 /* RETRO_DEVICE_JOYPAD */);
				log("controller type joypad x2");
			} catch (Throwable t) {
				Log.w(TAG, "controller type", t);
			}
			return;
		}
		if (platform == Platform.DREAMCAST || platform == Platform.GAMECUBE || platform == Platform.PS2 || platform == Platform.NAMCO246) {
			// LibretroDroid never tells the core what is plugged in: Flycast and Dolphin then read
			// no controller at all (the on-screen buttons did nothing). A joypad in every port.
			try {
				for (int port = 0; port < 4; port++) retroView.setControllerType(port, 1 /* RETRO_DEVICE_JOYPAD */);
				log("controller type joypad x4");
			} catch (Throwable t) {
				Log.w(TAG, "controller type", t);
			}
			return;
		}
		if (platform == Platform.PSX && PadRumble.enabled(this)) {
			// a DualShock (it starts in digital mode, like the plain pad, until a game switches it):
			// the plain pad has no vibration motors
			try {
				for (int port = 0; port < 4; port++) retroView.setControllerType(port, (2 << 8) | 5 /* RETRO_DEVICE_PSE_DUALSHOCK */);
				log("controller type dualshock x4");
			} catch (Throwable t) {
				Log.w(TAG, "controller type", t);
			}
			return;
		}
		if (platform == Platform.SNES && effectivePlayers() > 2) {
			// 3–4 players (Development): bsnes's Super Multitap in the second port (RETRO_DEVICE_SUBCLASS(JOYPAD, 0));
			// players 2–4 then are the core's ports 1–3
			try {
				retroView.setControllerType(1, (1 << 8) | 1);
				log("controller type snes multitap in port 2");
			} catch (Throwable t) {
				Log.w(TAG, "controller type", t);
			}
			return;
		}
		if (platform != Platform.WII) return;
		try {
			retroView.setControllerType(0, wiiDevice(settings.wiiController));
			log("wii controller " + settings.wiiController + " = " + wiiDevice(settings.wiiController));
		} catch (Throwable t) {
			Log.w(TAG, "controller type", t);
		}
	}

	/**
	 * Debug: the main thread's stack in the log when it has not answered for 5 s (a hang while
	 * testing: tools/ci/format-phone.sh 1130-0045 stopped on a broadcast to this screen).
	 */
	private void watchMainThread() {
		android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
		Thread w = new Thread(() -> {
			final long[] answered = {System.currentTimeMillis()};
			boolean reported = false;
			while (!isDestroyed()) {
				main.post(() -> answered[0] = System.currentTimeMillis());
				try {
					Thread.sleep(2000);
				} catch (InterruptedException e) {
					return;
				}
				long late = System.currentTimeMillis() - answered[0];
				if (late > 5000 && !reported) {
					reported = true;
					StringBuilder b = new StringBuilder("main thread hung " + late + " ms:");
					for (StackTraceElement e : android.os.Looper.getMainLooper().getThread().getStackTrace()) b.append("\n  at ").append(e);
					log(b.toString());
				} else if (late < 3000) {
					reported = false;
				}
			}
		}, "mb-main-watch");
		w.setDaemon(true);
		w.start();
	}

	private void registerTestReceiver() {
		testReceiver = new BroadcastReceiver() {
			@Override
			public void onReceive(Context c, Intent i) {
				String a = i.getAction();
				if (coreReleased) return;
				try {
					if (TEST_SLOT.equals(a)) {
						testSlot(i.getStringExtra("op"), i.getIntExtra("slot", 1));
					} else if (TEST_SAVE.equals(a)) {
						byte[] st = retroView.serializeState(true);
						writeFile(stateFile(1), st);
						log("test save " + st.length);
					} else if (TEST_LOAD.equals(a)) {
						byte[] st = readFile(stateFile(1));
						log("test load " + (st != null && retroView.unserializeState(st, true)));
					} else if (TEST_EXIT.equals(a)) {
						exitGame();
					} else if (TEST_PERF.equals(a)) {
						// №19 test: a corner-line switch as the pause menu's «Информация в игре» sets it
						app.emuvo.common.PerfOverlay.set(RetroGameActivity.this, i.getStringExtra("key"), i.getBooleanExtra("on", false));
						log("test perf " + i.getStringExtra("key") + "=" + i.getBooleanExtra("on", false));
					} else if (TEST_KEY.equals(a)) {
						int key = i.getIntExtra("key", 0);
						boolean down = i.getBooleanExtra("down", true);
						onKey(key, down);
						log("test key " + KeyEvent.keyCodeToString(key) + " " + down);
					} else if (TEST_TYPE.equals(a)) {
						String text = i.getStringExtra("text");
						if (keyboard == null || keyboard.getVisibility() != View.VISIBLE) toggleKeyboard();
						if (keyboard != null && text != null) {
							keyboard.post(() -> keyboard.typeByTouch(text, i.getIntExtra("holdMs", 110), () -> {
								log("test typed " + text.length());
								if (i.getBooleanExtra("close", false)) toggleKeyboard();
							}));
						}
					} else if (TEST_MOUSE.equals(a)) {
						if (mouseLayer == null || mouseLayer.getVisibility() != View.VISIBLE) toggleMouse();
						if (mouseLayer != null) {
							if (i.hasExtra("button")) {
								// an on-screen L / R button held or let go
								mouseLayer.pressPad(i.getIntExtra("button", 1), i.getBooleanExtra("down", true));
								log("test mouse button " + i.getIntExtra("button", 1) + " " + i.getBooleanExtra("down", true));
								return;
							}
							// a finger drag on the pad (dx, dy in screen pixels) and / or a tap (click)
							int dx = i.getIntExtra("dx", 0), dy = i.getIntExtra("dy", 0);
							boolean tap = i.getBooleanExtra("tap", false);
							// (C+D completion) holdMs: the finger rests that long before it moves (a drag with
							// the left button, MouseLayer.DRAG_HOLD_MS); lift false: it stays down until
							// "--ez liftNow true"
							int holdMs = i.getIntExtra("holdMs", 0);
							boolean lift = i.getBooleanExtra("lift", true);
							float x0 = mouseLayer.getWidth() / 2f, y0 = mouseLayer.getHeight() / 3f;
							long t = android.os.SystemClock.uptimeMillis();
							if (i.getBooleanExtra("liftNow", false)) {
								MotionEvent u = MotionEvent.obtain(testDragDown, t, MotionEvent.ACTION_UP, x0, y0, 0);
								mouseLayer.dispatchTouchEvent(u);
								u.recycle();
								log("test mouse lifted");
								return;
							}
							testDragDown = t;
							MotionEvent d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x0, y0, 0);
							mouseLayer.dispatchTouchEvent(d);
							d.recycle();
							if (!tap) {
								for (int s = 1; s <= 10; s++) {
									MotionEvent m = MotionEvent.obtain(t, t + holdMs + s * 16, MotionEvent.ACTION_MOVE, x0 + dx * s / 10f, y0 + dy * s / 10f, 0);
									mouseLayer.dispatchTouchEvent(m);
									m.recycle();
								}
							}
							if (lift) {
								MotionEvent u = MotionEvent.obtain(t, t + holdMs + (tap ? 80 : 200), MotionEvent.ACTION_UP, x0 + dx, y0 + dy, 0);
								mouseLayer.dispatchTouchEvent(u);
								u.recycle();
							}
							log("test mouse " + dx + "," + dy + (tap ? " tap" : "") + (holdMs > 0 ? " held " + holdMs : "") + (lift ? "" : " down"));
						}
					} else if (TEST_DISK.equals(a)) {
						try {
							if (i.hasExtra("disk")) retroView.changeDisk(i.getIntExtra("disk", 0), false);
							if (i.getBooleanExtra("reset", false)) retroView.reset(false);
							log("test disk " + (retroView.getCurrentDisk(false) + 1) + " of " + retroView.getAvailableDisks(false)
									+ (i.getBooleanExtra("reset", false) ? " reset" : ""));
						} catch (Throwable t) {
							log("test disk failed: " + t);
						}
					} else if (TEST_SPEED.equals(a)) {
						onSpeed(i.getIntExtra("percent", 100));
					} else if (TEST_FORMAT.equals(a)) {
						if (i.getBooleanExtra("clear", false)) {
							settings.gfxFormat = null;
							settings.gfxRatio = null;
							settings.gfxScale = null;
						}
						if (i.hasExtra("format")) settings.gfxFormat = i.getIntExtra("format", 0);
						if (i.hasExtra("ratio")) settings.gfxRatio = i.getIntExtra("ratio", 0);
						if (i.hasExtra("scale")) settings.gfxScale = i.getIntExtra("scale", 100);
						if (i.hasExtra("orientation")) {
							int o = i.getIntExtra("orientation", -1);
							settings.orientationOwn = o < 0 ? null : o; // -1: the general one
							applyOrientation();
						}
						// the on-screen pad out of the way of the screenshots (not saved)
						if (i.hasExtra("pad") && gamepad != null) {
							gamepad.setVisibility(i.getBooleanExtra("pad", true) ? View.VISIBLE : View.GONE);
						}
						settings.save(game.settingsFile(RetroGameActivity.this));
						applyPicture();
						log("test format " + settings.gfxFormat + " ratio " + settings.gfxRatio + " scale " + settings.gfxScale
								+ " orientation " + settings.orientationOwn);
					} else if (TEST_PHONEPAD.equals(a)) {
						// FEATURE-68 tests: "room" = expire | close | remove (id) | ask (on/off) | answer (yes/no)
						String room = i.getStringExtra("room");
						if (room == null) startPhones();
						else if (phones != null || "swap".equals(room)) {
							switch (room) {
								case "expire": phones.expireInvite(); break;
								case "renew": phones.renewInvite(); break;
								case "qr": showPhoneQr(); break;
								case "close": closeRoom(); break;
								case "swap": {
									// FEATURE-28 tests: the controllers of two places change places (as in the Players window)
									int from = i.getIntExtra("from", 0), to = i.getIntExtra("to", 1);
									String k = slots.occupant(from);
									if (k != null) {
										releasePort(from);
										releasePort(to);
										slots.assign(k, to);
										tellPhones();
										log("players swap " + (from + 1) + " -> " + (to + 1) + " now " + slots.occupant(from) + " / " + slots.occupant(to));
									}
									break;
								}
								case "remove": removePhone(i.getStringExtra("id")); break;
								case "ask": phones.setAsk(i.getBooleanExtra("on", true)); log("room ask " + phones.asks()); break;
								case "answer":
									if (askDialog != null) askDialog.dismiss();
									answerAsk(pendingAsk, i.getBooleanExtra("yes", false));
									break;
								default: break;
							}
						}
					} else if (TEST_NET.equals(a)) {
						// tools/ci/netplay-emu.sh: host, or join an address with a PIN
						String join = i.getStringExtra("join");
						if (join == null) hostNet();
						else joinNet(join, i.getIntExtra("port", NetplaySession.PORT), i.getStringExtra("pin"));
					} else if (TEST_LINK.equals(a)) {
						String join = i.getStringExtra("join");
						log("link: test " + (join == null ? "host" : "join " + join) + ", core link state " + GlShim.linkState());
						if (platform == Platform.GBA && linkCore == null) restartForGbaLink(join == null ? "host" : "join", join == null ? "" : join);
						else if (join == null) hostLink();
						else joinLink(join, i.getIntExtra("port", LINK_PORT));
					}
				} catch (Throwable t) {
					log("test " + a + " failed: " + t);
				}
			}
		};
		IntentFilter f = new IntentFilter();
		f.addAction(TEST_SAVE);
		f.addAction(TEST_SLOT);
		f.addAction(TEST_LOAD);
		f.addAction(TEST_EXIT);
		f.addAction(TEST_PERF);
		f.addAction(TEST_KEY);
		f.addAction(TEST_DISK);
		f.addAction(TEST_TYPE);
		f.addAction(TEST_MOUSE);
		f.addAction(TEST_PHONEPAD);
		f.addAction(TEST_FORMAT);
		f.addAction(TEST_SPEED);
		f.addAction(TEST_NET);
		f.addAction(TEST_LINK);
		ContextCompat.registerReceiver(this, testReceiver, f, ContextCompat.RECEIVER_EXPORTED);
	}


	// ------------------------------------------------------------------ second screen (HDMI, Miracast)

	private app.emuvo.common.SecondScreen.Screen tvScreen;
	private View tvLabel, tvOffer;
	private android.hardware.display.DisplayManager.DisplayListener tvListener;

	/**
	 * (owner, 2026-12-23 16:53) Presentation pictures, only in the debug comparison app «Emuvo 2» (package *.s2): a game
	 * with a picture in files/pres_frames/<game id>.jpg shows it over the core's screen, under the on-screen buttons,
	 * as if it were being played (screenshots for the store). Never in the owner's app or a release build.
	 */
	private void presentationFrame(FrameLayout root) {
		if (!BuildConfig.DEBUG || !getPackageName().endsWith(".s2") || game == null || game.id == null) return;
		java.io.File f = new java.io.File(getFilesDir(), "pres_frames/" + game.id + ".jpg");
		if (!f.isFile()) return;
		android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getPath());
		if (b == null) return;
		android.widget.ImageView v = new android.widget.ImageView(this);
		v.setImageBitmap(b);
		v.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
		v.setBackgroundColor(0xFF000000);
		root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		log("presentation frame " + f.getName());
	}

	private void secondScreenAtStart() {
		android.view.Display d = app.emuvo.common.SecondScreen.find(this);
		String mode = app.emuvo.common.SecondScreen.mode(this);
		if (d != null && app.emuvo.common.SecondScreen.FULL.equals(mode)) startOnTv(d);
		else if (d != null && app.emuvo.common.SecondScreen.ASK.equals(mode)) offerTv();
		android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
		if (dm == null || app.emuvo.common.TvMode.is(this)) return;
		tvListener = new android.hardware.display.DisplayManager.DisplayListener() {
			@Override
			public void onDisplayAdded(int id) {
				if (tvScreen == null && !app.emuvo.common.SecondScreen.MIRROR.equals(app.emuvo.common.SecondScreen.mode(RetroGameActivity.this))
						&& app.emuvo.common.SecondScreen.find(RetroGameActivity.this) != null) offerTv();
			}

			@Override
			public void onDisplayRemoved(int id) {
				if (tvScreen != null && tvScreen.getDisplay() != null && tvScreen.getDisplay().getDisplayId() == id) {
					// the TV went (cable out, Miracast ended): the picture's surface is gone with it. The game is kept
					// (state and save written) and this screen starts again on the phone
					log("second screen removed: the game comes back to the phone");
					// (written by recreate()'s onPause, the game's thread at rest: read here, the core was read while it ran)
					tvScreen = null;
					app.emuvo.common.AudioRelay.stop(RetroGameActivity.this);
					recreate();
				}
			}

			@Override
			public void onDisplayChanged(int id) {
			}
		};
		dm.registerDisplayListener(tvListener, null);
	}

	/** The game's picture moves to the TV before it is first drawn; the phone keeps the pad and a short label. */
	private void startOnTv(android.view.Display d) {
		if (retroView == null || gameRoot == null) return;
		tvScreen = new app.emuvo.common.SecondScreen.Screen(this, d);
		gameRoot.removeView(retroView);
		tvScreen.put(retroView);
		try {
			tvScreen.show();
		} catch (RuntimeException e) { // the display went meanwhile, or the window is refused: the phone shows it
			log("second screen: " + e);
			tvScreen = null;
			if (retroView.getParent() instanceof ViewGroup) ((ViewGroup) retroView.getParent()).removeView(retroView);
			gameRoot.addView(retroView, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
			return;
		}
		android.widget.TextView t = new android.widget.TextView(this);
		t.setText(getString(R.string.mb_ss_on_tv) + "\n" + app.emuvo.common.SecondScreen.describe(d));
		t.setTextColor(0xFFCFD8FF);
		t.setGravity(Gravity.CENTER);
		t.setTextSize(14);
		app.emuvo.common.Glyphs.iconize(t); // UX/UI decision 6: 📺 as the line icon
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		lp.topMargin = (int) (60 * getResources().getDisplayMetrics().density);
		gameRoot.addView(t, 1, lp);
		tvLabel = t;
		log("second screen: the game on " + app.emuvo.common.SecondScreen.describe(d));
		// (owner 2026-12-19 23:37) on the phone's own TV stream (Wi-Fi): the game's sound to the TV, the phone muted
		if (app.emuvo.common.StreamHost.OWN_DISPLAY_NAME.equals(d.getName())) {
			StreamService.audioSource = GlShim.audioSource();
			app.emuvo.common.AudioRelay.start(this, d);
		}
	}

	/** «Телевизор подключён · Играть на весь экран · Нет» (prototype): the choice is for this time only. */
	private void offerTv() {
		if (gameRoot == null || tvOffer != null) return;
		float d = getResources().getDisplayMetrics().density;
		android.widget.LinearLayout bar = new android.widget.LinearLayout(this);
		bar.setGravity(Gravity.CENTER_VERTICAL);
		int p = (int) (10 * d);
		bar.setPadding(2 * p, p, p, p);
		android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
		bg.setColor(0xE60B1238);
		bg.setCornerRadius(12 * d);
		bg.setStroke(Math.max(1, (int) d), 0x33FFFFFF);
		bar.setBackground(bg);
		android.widget.TextView msg = new android.widget.TextView(this);
		msg.setText(R.string.mb_ss_connected);
		msg.setTextColor(0xFFFFFFFF);
		bar.addView(msg);
		for (int i = 0; i < 2; i++) {
			final boolean yes = i == 0;
			android.widget.TextView b = new android.widget.TextView(this);
			b.setText(yes ? R.string.mb_ss_play_full : R.string.mb_ss_no);
			b.setTextColor(yes ? 0xFF7AA2FF : 0xFFCFD8FF);
			b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
			b.setPadding(2 * p, p / 2, p, p / 2);
			b.setFocusable(true);
			b.setOnClickListener(v -> {
				gameRoot.removeView(bar);
				tvOffer = null;
				if (!yes) return;
				// the picture cannot move while it is drawn: the game is kept and this screen starts again — the
				// new one finds the TV and goes there at once
				// (state and save: written by recreate()'s onPause, with the game's thread at rest)
				app.emuvo.common.SecondScreen.setMode(this, app.emuvo.common.SecondScreen.FULL);
				recreate();
			});
			bar.addView(b);
		}
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		lp.topMargin = (int) (56 * d);
		gameRoot.addView(bar, lp);
		tvOffer = bar;
		bar.postDelayed(() -> {
			if (tvOffer == bar) {
				gameRoot.removeView(bar);
				tvOffer = null;
			}
		}, 10_000);
	}

	@Override
	protected void onDestroy() {
		statsHandler.removeCallbacks(redrawEnd);
		if (tvListener != null) {
			android.hardware.display.DisplayManager dm = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
			if (dm != null) dm.unregisterDisplayListener(tvListener);
			tvListener = null;
		}
		if (tvScreen != null) {
			app.emuvo.common.AudioRelay.stop(this);
			try {
				tvScreen.dismiss();
			} catch (RuntimeException ignored) {
			}
			tvScreen = null;
		}
		if (perf != null) perf.stop();
		if (rewindBuf != null) rewindBuf.clear(); // FEATURE-02: the states were only in memory
		android.view.Choreographer.getInstance().removeFrameCallback(halfStep);
		// a restart of the same game (other settings or core) creates the new screen before this
		// one is destroyed: its "playing" marker is the same file and must stay
		RetroGameActivity next = live.get();
		boolean sameGameGoesOn = next != null && next != this && !next.isDestroyed() && next.playingSet
				&& next.game != null && game != null && game.id.equals(next.game.id);
		if (playingSet && !sameGameGoesOn) PlayingMarker.set(this, game.id, false);
		statsHandler.removeCallbacks(drawStats);
		statsHandler.removeCallbacks(playWatch);
		abandonAudioFocus();
		if (inputManager != null) inputManager.unregisterInputDeviceListener(padListener);
		if (testReceiver != null) unregisterReceiver(testReceiver);
		// NET-002: the question about a phone ends with the screen: phones.stop() tells of the phones that are gone after
		// the screen is destroyed, when its window can neither be closed nor replaced by the next question
		pendingAsk = null;
		askQueue.clear();
		if (askDialog != null) {
			askDialog.dismiss(); // (dismiss is no cancel: no answer goes out)
			askDialog = null;
		}
		if (phones != null) phones.stop();
		if (StreamService.instance != null) StreamService.stop(this);
		if (net != null) net.close();
		stopLinkWait();
		GlShim.linkStop();
		ExtraPads.releaseAll(); // (players 5–8: nothing held into the next game)
		StreamService.listener = null;
		super.onDestroy();
		// debug builds: memory after the core is gone (tools/ci/mem-cycle.sh)
		app.emuvo.common.MemProbe.later("game-exit retro");
	}

	/** The game's own orientation, else the general one (UI-36, Orientation). */
	private void applyOrientation() {
		app.emuvo.common.Orientation.applyGame(this, settings);
	}

	private void hideSystemBars() {
		WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
		WindowInsetsControllerCompat c = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
		c.hide(WindowInsetsCompat.Type.systemBars());
		c.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);
		if (hasFocus) {
			hideSystemBars();
		} else {
			// a dialog, the notification shade or another window now gets the key / motion events:
			// the release of a button held now would never reach this screen (stuck button)
			if (gamepad != null) gamepad.releaseAll();
			releaseHeldPads("focus lost");
		}
	}

	/**
	 * (QA m3) The saves queued in onPause are on the disk before this screen is stopped: after onStop the
	 * process may be cached and killed by the system. Bounded: a very slow disk does not hold this thread
	 * longer (the write goes on; the old file stays whole if the process dies first).
	 */
	@Override
	protected void onStop() {
		long t0 = android.os.SystemClock.uptimeMillis();
		boolean all = app.emuvo.common.DurableWrites.drain(4000);
		long ms = android.os.SystemClock.uptimeMillis() - t0;
		if (!all || ms > 50) log("saves on stop: " + (all ? "written" : "still writing") + " in " + ms + " ms");
		super.onStop();
	}

	@Override
	protected void onPause() {
		super.onPause();
		shownNow = false;
		PadRumble.stopAll(this);
		// The emulation thread is already paused by the view's lifecycle observer here,
		// so the battery save is read directly on this thread. (QA m3) Read now, written and synced on
		// the save queue's thread: the system holds the next screen until onPause returns; onStop waits.
		saveSram(false, true);
		saveAutoState(false, true);
		if (gamepad != null) gamepad.releaseAll();
		releaseKeyboardMouse();
		releaseHeldPads("pause");
		abandonAudioFocus();
		statsHandler.removeCallbacks(drawStats);
		statsHandler.removeCallbacks(playWatch);
		// leaving (exit, restart with other settings or core): the next game screen is created
		// before this one is destroyed, so the core (one per process) is unloaded now
		if (isFinishing()) releaseCore();
	}

	/** Debug builds: on-screen pad redraws every 5 s ("MBTEST overlay draws N/5s", tools/ci/frames-check.sh). */
	private final android.os.Handler statsHandler = new android.os.Handler(android.os.Looper.getMainLooper());
	private final Runnable drawStats = new Runnable() {
		@Override
		public void run() {
			if (gamepad != null) {
				log("overlay draws " + gamepad.takeDrawCount() + "/5s pad=" + (gamepad.getVisibility() == View.VISIBLE ? "shown" : "hidden"));
			}
			statsHandler.postDelayed(this, 5000);
		}
	};

	/**
	 * Lets go of every physical gamepad / phone button and d-pad hat this screen holds pressed.
	 * The core's input is reset by LibretroDroid's own pause, but the hat / trigger state kept here
	 * (axisKeys) was not: a hat held when the game was left and let go elsewhere stayed "down", so
	 * the next press of that direction after returning sent nothing (lost input).
	 */
	private void releaseHeldPads(String why) {
		int n = 0;
		if (retroView != null) {
			for (java.util.Map.Entry<Integer, java.util.Set<Integer>> e : held.entrySet()) {
				for (int k : e.getValue()) {
					sendKey(KeyEvent.ACTION_UP, k, e.getKey());
					n++;
				}
			}
		}
		held.clear();
		axisKeys.clear();
		if (n > 0) log("released " + n + " held gamepad buttons (" + why + ")");
	}

	// ------------------------------------------------------------------ audio focus

	/**
	 * Like the PSP engine (PPSSPP's own gainAudioFocus / loseAudioFocus on resume / pause), the
	 * game screen holds the audio focus while it is shown and the game sound is on: before, only
	 * PSP games took it, so a music app kept playing under every other system's game sound and a
	 * call or another player did not silence it.
	 */
	private android.media.AudioManager audioManager;
	private boolean hasAudioFocus;
	private final android.media.AudioManager.OnAudioFocusChangeListener focusListener = change -> {
		if (retroView == null) return;
		boolean on = change == android.media.AudioManager.AUDIOFOCUS_GAIN;
		if (on) {
			setGameAudio(soundPref());
		} else if (change == android.media.AudioManager.AUDIOFOCUS_LOSS
				|| change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
			setGameAudio(false);
		}
		log("audio focus " + change);
	};

	/**
	 * The console's screen format «На весь экран» (the screen's aspect, landscape only: a picture
	 * above the gamepad keeps its own), its game volume and its game speed, through libmbgl.
	 */
	private void startPlay() {
		int format = GraphicsSettings.format(this, settings);
		android.util.DisplayMetrics m = new android.util.DisplayMetrics();
		getWindowManager().getDefaultDisplay().getRealMetrics(m);
		int orient = app.emuvo.common.Orientation.game(this, settings);
		boolean land = orient == app.emuvo.common.Orientation.PORTRAIT ? false
				: orient != app.emuvo.common.Orientation.AUTO || m.widthPixels >= m.heightPixels;
		float aspect = playAspect(format, land, Math.max(m.widthPixels, m.heightPixels), Math.min(m.widthPixels, m.heightPixels));
		// the game always starts at the console's speed (UI-45: «Скорость игры» is gone; faster and
		// slower are the speed buttons)
		int volume = gameVolume(), speed = 100;
		baseSpeed = 1f;
		boolean ok = GlShim.setPlay(aspect, volume, speed);
		log("play: format " + format + " aspect " + aspect + " volume " + volume + " speed " + speed + (ok ? "" : " (libmbgl cannot)"));
	}

	/**
	 * The picture's aspect for libmbgl (owner's brief 2026-11-29: format, aspect ratio and size
	 * apart): «Растянуть» in landscape — the screen's; else the chosen aspect ratio (> 0), the
	 * core's (0) or square pixels (-1). A picture above the gamepad (portrait) is never stretched.
	 */
	private float playAspect(int format, boolean land, int w, int h) {
		// UI-44: «Оригинал» the core's own shape, «16:9», «Весь экран» the screen's (landscape; a
		// picture above the gamepad keeps its shape). With the wide view the core draws a 16:9
		// world: «Весь экран» stays 16:9 then, not stretched further
		if (format == GraphicsSettings.FORMAT_FULL && land && w > 0 && h > 0) return wideActive() ? 16f / 9f : (float) w / h;
		if (format == GraphicsSettings.FORMAT_16_9) return 16f / 9f;
		return 0;
	}

	/** The core's wide view (WideView) in effect for this game: the game's value, else the console's. */
	private boolean wideActive() {
		CoreOptions o = CoreOptions.load(this, coreId());
		java.util.List<String> keys = new java.util.ArrayList<>();
		for (CoreOptions.Def d : o.defs) keys.add(d.key);
		String[] w = app.emuvo.common.WideView.option(platform, keys);
		if (w == null) return false;
		String v = settings.coreOptions.get(w[0]);
		if (v == null) for (CoreOptions.Def d : o.defs) if (d.key.equals(w[0])) v = o.current(d);
		return w[1].equals(v);
	}

	private int playW, playH, playBaseW, playBaseH;
	private float playShownAspect;

	/**
	 * The picture again for the game view's size now (start, rotation, a format chosen in the pause
	 * menu, a core changing its frame size): the aspect through libmbgl, the place on the screen
	 * through LibretroDroid's viewport. In portrait the picture sits at the top, in landscape in the
	 * middle. No restart.
	 */
	private void applyPlayPicture() {
		if (retroView == null) return;
		int vw = retroView.getWidth(), vh = retroView.getHeight();
		if (vw <= 0 || vh <= 0) return;
		boolean land = vw >= vh;
		int format = GraphicsSettings.format(this, settings);
		GlShim.setAspect(playAspect(format, land, vw, vh));
		int scale = GraphicsSettings.scale(this, settings);
		android.graphics.RectF vp = null;
		float[] g = GlShim.geometry();
		// portrait: below the see-through strip under the camera (the perf line's place, kept when it is off)
		float strip = land ? 0f : Math.min(0.25f, PerfOverlay.portraitGameTop(this, retroView) / (float) vh);
		if (format == GraphicsSettings.FORMAT_INTEGER && g != null && g[2] > 0) {
			// the largest whole multiple of the core's own frame (its native size, not an
			// upscaled one) that fits, in the aspect it is shown with; bars around
			float frameH = g[1], frameW = g[1] * g[2];
			int k = (int) Math.floor(Math.min(vw / frameW, vh * (1f - strip) / frameH));
			if (k >= 1) {
				float pw = k * frameW / vw, ph = k * frameH / vh;
				float left = (1f - pw) / 2f, top = land ? (1f - ph) / 2f : strip;
				vp = new android.graphics.RectF(left, top, left + pw, top + ph);
			}
			playBaseW = (int) g[0];
			playBaseH = (int) g[1];
			playShownAspect = g[2];
		}
		if (vp == null) {
			vp = GraphicsSettings.viewport(scale, !land, format);
			if (!land) vp = new android.graphics.RectF(vp.left, strip + vp.top * (1f - strip), vp.right, strip + vp.bottom * (1f - strip));
		}
		try {
			retroView.setViewportAlignment(land ? com.swordfish.libretrodroid.ViewportAlignment.CENTER
					: com.swordfish.libretrodroid.ViewportAlignment.TOP);
			retroView.setViewport(vp);
		} catch (Throwable t) {
			Log.w(TAG, "viewport", t);
		}
		playW = vw;
		playH = vh;
		redrawWhilePaused();
		log("play picture: format " + format + " " + (land ? "landscape" : "portrait") + " " + vw + "x" + vh
				+ (g != null ? " frame " + (int) g[0] + "x" + (int) g[1] + " aspect " + g[2] : "") + " viewport " + vp + (land ? "" : " strip " + strip));
	}

	/**
	 * MANUAL QA 02 §3 (owner's phone, 2026-12-06: in portrait the picture stood to the right, cut off,
	 * black on the left). While the pause menu or the button editor is open the GL thread is paused
	 * (GLSurfaceView.onPause), so after a turn its surface keeps the previous orientation's last frame:
	 * the landscape picture shown in the portrait window (shifted right, its right part cut off). The
	 * picture is drawn again for the new size: the GL thread runs a moment with no game frame
	 * (frame speed 0: retro_run is not called, the last frame is drawn with the new size and viewport),
	 * then is paused again. The game does not advance. Cores that draw with OpenGL themselves have no
	 * last frame to draw again: they show their next frame when the game goes on.
	 */
	private void redrawWhilePaused() {
		if (retroView == null || !emulationPaused || firstFrame || GlShim.usesOpenGl(platform)) return;
		statsHandler.removeCallbacks(redrawEnd);
		retroView.setFrameSpeed(0);
		retroView.onResume();
		statsHandler.postDelayed(redrawEnd, 150);
	}

	/** (2026-12-26) the speed in force again, never a speed read here: a second redraw within the 150 ms read the first one's
	 * 0, and the game stood still after «Продолжить» */
	private final Runnable redrawEnd = this::endRedraw;

	private void endRedraw() {
		if (retroView == null) return;
		if (emulationPaused) retroView.onPause();
		applySpeed();
		log("picture drawn again while paused (" + retroView.getWidth() + "x" + retroView.getHeight() + ")");
	}

	/**
	 * Watches the game view's size and the core's frame (integer scaling follows a core that
	 * changes its frame size; the first frame gives the size at all).
	 */
	private final Runnable playWatch = new Runnable() {
		@Override
		public void run() {
			if (retroView == null || isFinishing()) return;
			float[] g = GlShim.geometry();
			boolean integer = GraphicsSettings.format(RetroGameActivity.this, settings) == GraphicsSettings.FORMAT_INTEGER;
			boolean changed = retroView.getWidth() != playW || retroView.getHeight() != playH
					|| g != null && integer
					&& ((int) g[0] != playBaseW || (int) g[1] != playBaseH || Math.abs(g[2] - playShownAspect) > 0.001f);
			if (changed) applyPlayPicture();
			// №19 (owner 2026-12-16, background work while playing): only the integer format follows the core's frame
			// size; every other format changes with the view's size alone, which the layout listener already follows,
			// so no wake-up per second for it (applyPicture starts this again when the format becomes integer)
			if (integer) statsHandler.postDelayed(this, 1000);
		}
	};

	private Boolean lastGameAudio;

	/**
	 * The game's samples to the speaker or not (LibretroDroid keeps its stream open and writes silence while off).
	 * Debug builds log each change: what master03-effects reads (the mixer's counter moves either way).
	 */
	private void setGameAudio(boolean on) {
		if (retroView == null) return;
		retroView.setAudioEnabled(on);
		if (BuildConfig.DEBUG && (lastGameAudio == null || lastGameAudio != on)) log("game audio " + (on ? "on" : "off"));
		lastGameAudio = on;
	}

	private boolean soundPref() {
		// this game's own (UI-48), else the console's
		if (settings != null && settings.gameSound != null) return settings.gameSound;
		return Platform.gameSound(this, platform);
	}

	/**
	 * This game's own volume (UI-48), else the console's — times the general game volume (Settings → «Звук и
	 * вибрация», owner's brief «Реорганизация настроек», 2026-12-11).
	 */
	private int gameVolume() {
		int own = settings != null && settings.volume != null ? Math.max(0, Math.min(100, settings.volume))
				: GraphicsSettings.volumeFor(this, platform);
		return GraphicsSettings.withGameVolumeAll(this, own);
	}

	@SuppressWarnings("deprecation") // the AudioFocusRequest builder needs API 26; Emuvo runs from 21
	private void requestAudioFocus() {
		if (hasAudioFocus || retroView == null || failed) return;
		if (!soundPref()) {
			// Settings → Game sound off. onCreate's setAudioEnabled(false) does not hold:
			// LibretroDroid.create() (the view's ON_CREATE, after onCreate) turns the sound on again,
			// and the setting may have been changed in the settings opened from the pause menu
			setGameAudio(false);
			return;
		}
		if (audioManager == null) audioManager = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
		if (audioManager == null) return;
		int r = audioManager.requestAudioFocus(focusListener, android.media.AudioManager.STREAM_MUSIC,
				android.media.AudioManager.AUDIOFOCUS_GAIN);
		hasAudioFocus = r == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
		// refused (e.g. during a phone call): the game stays silent until the next resume
		setGameAudio(hasAudioFocus);
		log("audio focus request " + (hasAudioFocus ? "granted" : "refused " + r));
	}

	@SuppressWarnings("deprecation")
	private void abandonAudioFocus() {
		if (!hasAudioFocus || audioManager == null) return;
		audioManager.abandonAudioFocus(focusListener);
		hasAudioFocus = false;
		log("audio focus abandoned");
	}

	private File autoStateFile() {
		return new File(game.statesDir(this), "auto.state");
	}

	/** Saved when the game is left, loaded on the next start ("continue where you left off"). */
	private void saveAutoState(boolean onEmulationThread) {
		saveAutoState(onEmulationThread, false);
	}

	/**
	 * (QA m3) {@code later}: onPause only — the state (several MB for PS1 / N64 / NDS) is read now and
	 * written and synced on the queue's thread (DurableWrites), so the next screen is not held by the
	 * sync; onStop waits for it. Every other caller writes at once (after anything queued).
	 */
	private void saveAutoState(boolean onEmulationThread, boolean later) {
		if (retroView == null || failed || firstFrame || coreReleased) return;
		if (linkCore != null) {
			// the link cable's core (gpSP) writes another kind of state: the usual core could not read it at the next start.
			// The old point is put aside: it holds the battery save from before the link (a trade would be undone)
			File old = autoStateFile();
			//noinspection ResultOfMethodCallIgnored
			if (old.isFile()) old.renameTo(new File(old.getPath() + ".before-link"));
			return;
		}
		try {
			byte[] st = retroView.serializeState(onEmulationThread);
			if (st != null && st.length > 0) {
				final File auto = autoStateFile();
				if (later) {
					app.emuvo.common.DurableWrites.later(auto, st, () -> {
						app.emuvo.common.SaveVault.tagAbi(auto);
						log("autosave " + st.length + " (after pause)");
					}, (f, e) -> saveFailed("autosave", e));
				} else {
					writeFile(auto, st);
					app.emuvo.common.SaveVault.tagAbi(auto);
					log("autosave " + st.length);
				}
			}
		} catch (IOException e) {
			saveFailed("autosave", e);
		} catch (Throwable t) {
			Log.w(TAG, "autosave", t);
		}
	}

	/** this screen is resumed (shown, in front): a notice can go on it; else a toast over what is shown now */
	private volatile boolean shownNow;
	private volatile boolean noSpaceTold, saveFailTold;

	/**
	 * (QA m2) The resume point or the battery save was not written (the old file is untouched): the player
	 * is told, once per kind on this screen, instead of a line in the log only. Any thread.
	 */
	private void saveFailed(String what, IOException e) {
		Log.w(TAG, what, e);
		final boolean space = e instanceof app.emuvo.common.SaveVault.NoSpaceException;
		if (space ? noSpaceTold : saveFailTold) return;
		if (space) noSpaceTold = true; else saveFailTold = true;
		log(what + " not written: " + (space ? "no space" : e.getMessage()));
		runOnUiThread(() -> {
			CharSequence text = getString(space ? app.emuvo.common.R.string.mb_save_no_space_progress
					: app.emuvo.common.R.string.mb_state_save_failed);
			if (shownNow && !isFinishing() && !isDestroyed()) app.emuvo.common.MbNotice.show(this, text);
			else android.widget.Toast.makeText(getApplicationContext(), text, android.widget.Toast.LENGTH_LONG).show();
		});
	}

	private File sramFile() {
		return new File(game.savesDir(this), "game.srm");
	}

	private File stateFile(int slot) {
		return new File(game.statesDir(this), "slot" + slot + ".state");
	}

	private void saveSram(boolean onEmulationThread) {
		saveSram(onEmulationThread, false);
	}

	/** {@code later}: as saveAutoState's (QA m3), the same queue, so the two keep their order. */
	private void saveSram(boolean onEmulationThread, boolean later) {
		// before the first frame the core has not run (its battery save is the one read from
		// game.srm), or is still loading on the GL thread, or failed to load: the save RAM read now
		// can be the core's empty buffer (PCSX ReARMed's memory card exists from retro_init), and
		// the onPause save (main thread) would write it over the player's save
		if (retroView == null || coreReleased || firstFrame) return;
		try {
			byte[] data = retroView.serializeSRAM(onEmulationThread);
			if (data != null && data.length > 0) {
				if (later) app.emuvo.common.DurableWrites.later(sramFile(), data, null, (f, e) -> saveFailed("saveSram", e));
				else writeFile(sramFile(), data);
			}
		} catch (IOException e) {
			saveFailed("saveSram", e);
		} catch (Throwable t) {
			Log.w(TAG, "saveSram", t);
		}
	}

	// ------------------------------------------------------------------ physical gamepads

	private GamepadBindings.Resolver padResolver;
	/** per gamepad (device id): d-pad hat as buttons up, down, left, right, then triggers L2, R2 */
	private final android.util.SparseArray<boolean[]> axisKeys = new android.util.SparseArray<>();
	/** gamepads (device id) that report L2/R2 as buttons: their trigger axes are not turned into presses */
	private final android.util.SparseBooleanArray keyTriggers = new android.util.SparseBooleanArray();
	/** Player 1–4 places; Player N plays on port N-1 */
	private PlayerSlots slots;
	/** device id -> place key of the gamepads seen on this screen */
	private final android.util.SparseArray<String> deviceKeys = new android.util.SparseArray<>();
	/** buttons held on each port, released when their gamepad goes away */
	private final java.util.Map<Integer, java.util.Set<Integer>> held = new java.util.HashMap<>();
	private android.hardware.input.InputManager inputManager;

	/**
	 * (owner, 2026-12-13: as many players as the original console) a player's key: ports 0–3 are LibretroDroid's, 4–7
	 * (players 5–8) libmbgl's — LibretroDroid 0.14 has only four
	 */
	private void sendKey(int action, int keyCode, int port) {
		if (port < ExtraPads.FIRST) {
			if (retroView != null) retroView.sendKeyEvent(action, keyCode, port);
			if (psxMirror(port)) ExtraPads.key(4, keyCode, action == KeyEvent.ACTION_DOWN);
			return;
		}
		ExtraPads.key(port, keyCode, action == KeyEvent.ACTION_DOWN);
	}

	/** a player's stick: ports 0–3 LibretroDroid's, 4–7 libmbgl's */
	private void sendMotion(int source, float x, float y, int port) {
		if (port < ExtraPads.FIRST) {
			if (retroView != null) retroView.sendMotionEvent(source, x, y, port);
			if (psxMirror(port)) ExtraPads.motion(4, source == GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, x, y);
			return;
		}
		ExtraPads.motion(port, source == GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, x, y);
	}

	static String slotKey(InputDevice d) {
		return "pad:" + GamepadBindings.deviceKey(d);
	}

	/** 0: no Multitap, 1: the Multitap (PS1) / Super Multitap (SNES) */
	static int tapMode(int players) {
		return players <= 2 ? 0 : 1;
	}

	/** this game's own players from its games list (Mega Drive, SNES), -1: not looked up yet */
	private int listedPlayers = -1;

	int effectivePlayers() {
		int max = PlayerSlots.platformMax(platform);
		// (automated tests may open more places than the system has, to check the routing to 4 ports)
		if (BuildConfig.DEBUG && settings.players > max) return Math.min(settings.players, PlayerSlots.MAX);
		if (settings.players > 0) return Math.min(settings.players, max);
		// (owner, 2026-12-13: as many players as the original console) the adapters go in only for a game that has the
		// players for them: a two-player game reads its second pad on port 2, which a Team Player / Super Multitap there
		// would take. Mega Drive / SNES: the game's number from libretro's list (a game not listed: two); the game's
		// settings can set more.
		if (platform == Platform.MEGADRIVE || platform == Platform.SNES) {
			if (listedPlayers < 0) {
				listedPlayers = app.emuvo.common.GamePlayers.listedNow(this, game != null ? game.key() : null,
						platform == Platform.SNES ? app.emuvo.common.GamePlayers.SNES : app.emuvo.common.GamePlayers.MD, gamePath);
			}
			return listedPlayers > 2 ? Math.min(listedPlayers, max) : 2;
		}
		if (platform == Platform.SEGACD) return 2; // (no list for Mega-CD: its game settings can set 3–4)
		// PS1: the Multitap in port 1 (up to 5, as before); both Multitaps (6–8) when the game's settings ask for them —
		// with a Multitap in port 2 a game without its support finds no second pad
		if (platform == Platform.PSX) return Math.min(5, max);
		return max;
	}

	/**
	 * PS1 with the Multitap in port 1: a game without its support reads player 2 on port 2 — the core's pad 5 (port 4),
	 * not the Multitap's second (port 1). Player 2's buttons go to both, while no fifth player is in.
	 */
	private boolean psxMirror(int port) {
		if (platform != Platform.PSX || port != 1) return false;
		int n = effectivePlayers();
		return n > 2 && n <= 5 && (slots == null || slots.occupant(4) == null);
	}

	/** Gives every connected gamepad its place (its last one when free), without moving anyone. */
	private void connectPads() {
		java.util.List<InputDevice> pads = GamepadBindings.connected();
		java.util.Collections.sort(pads, (a, b) -> Integer.compare(
				a.getControllerNumber() > 0 ? a.getControllerNumber() : 99, b.getControllerNumber() > 0 ? b.getControllerNumber() : 99));
		for (InputDevice d : pads) {
			String key = slotKey(d);
			deviceKeys.put(d.getId(), key);
			int s = slots.connect(key);
			log("player " + (s + 1) + " = " + d.getName() + (s < 0 ? " (no free place)" : ""));
		}
		if (phones != null) {
			for (String id : phones.ids()) slots.connect(PHONE + id);
			tellPhones();
		}
	}

	private final android.hardware.input.InputManager.InputDeviceListener padListener =
			new android.hardware.input.InputManager.InputDeviceListener() {
				@Override
				public void onInputDeviceAdded(int id) {
					InputDevice d = InputDevice.getDevice(id);
					if (slots == null || !GamepadBindings.isGamepad(d) || GamepadBindings.isTvRemote(d)) return;
					String key = slotKey(d);
					deviceKeys.put(id, key);
					int s = slots.connect(key);
					log("player connected " + d.getName() + " -> " + (s < 0 ? "no free place" : "player " + (s + 1)));
					if (s >= 0) app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(R.string.mb_players_joined, s + 1, d.getName()));
					if (playersDialog != null) playersDialog.refresh();
				}

				@Override
				public void onInputDeviceRemoved(int id) {
					String key = deviceKeys.get(id);
					if (slots == null || key == null) return;
					int s = slots.disconnect(key);
					axisKeys.remove(id);
					if (s >= 0) {
						releasePort(s);
						log("player disconnected player " + (s + 1));
						app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(R.string.mb_players_left, s + 1));
					}
					if (playersDialog != null) playersDialog.refresh();
				}

				@Override
				public void onInputDeviceChanged(int id) {
				}
			};

	/** Lets go of every button held on a port and centres its sticks (a gamepad went away). */
	/** R04-N01: the seconds of a "NO locked <s>" answer (at least 1) */
	static long lockSeconds(String s) {
		try {
			return Math.max(1, Math.min(24 * 3600, Long.parseLong(s.trim())));
		} catch (NumberFormatException e) {
			return 1;
		}
	}

	private void releasePort(int port) {
		if (retroView == null) return;
		java.util.Set<Integer> h = held.remove(port);
		if (h != null) {
			for (int k : h) sendKey(KeyEvent.ACTION_UP, k, port);
			log("released " + h.size() + " buttons on port " + port);
		}
		sendMotion(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, 0, 0, port);
		sendMotion(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, 0, 0, port);
	}

	private GamepadBindings.Resolver pad() {
		if (padResolver == null) padResolver = new GamepadBindings.Resolver(this, platform, game.key());
		return padResolver;
	}

	/** Port of the gamepad's place, or -1 when it has none (all places taken, or one-player game). */
	private int port(InputDevice d) {
		int p = slotPort(d);
		if (d != null) PadRumble.notePort(p, d.getId());
		return p;
	}

	private int slotPort(InputDevice d) {
		if (d == null || slots == null) return 0;
		// a TV's remote: player 1's keys, no place of its own (GamepadBindings.isTvRemote)
		if (GamepadBindings.isTvRemote(d)) return 0;
		String key = deviceKeys.get(d.getId());
		if (key == null) {
			// a gamepad we were not told about: it joins like a newly connected one
			key = slotKey(d);
			deviceKeys.put(d.getId(), key);
			return slots.connect(key);
		}
		// one that is waiting without a place does not grab a place freed by a disconnected
		// player: that place is kept for its owner's return (or given in the Players screen)
		return slots.slotOf(key);
	}

	private final android.util.SparseArray<StartHold> startHolds = new android.util.SparseArray<>();

	private StartHold startHold(int port) {
		StartHold s = startHolds.get(port);
		if (s == null) startHolds.put(port, s = new StartHold());
		return s;
	}

	private void sendPad(boolean down, int target, int port) {
		sendPad(down, target, port, "gamepad");
	}

	private void sendPad(boolean down, int target, int port, String source) {
		if (port < 0 || port >= PlayerSlots.MAX) return; // never past the frontend's ports
		// (CI, debug builds only) a gamepad press that reaches the game: the check that the controls still work
		if (BuildConfig.DEBUG && "gamepad".equals(source)) log("pad to core " + target + (down ? " down" : " up") + " port " + port);
		// the other phone of «Вдвоём по сети»: its first gamepad plays player 2; this phone's own
		// presses go to the game phone too
		if (net != null && !"net".equals(source)) {
			if (!net.isServer()) {
				// (another phone: its players are its ports, in order)
				int p = net.portOf(port);
				if (p < 0) return;
				port = p;
			}
			net.sendKey(port, target, down);
		}
		if (BuildConfig.DEBUG) {
			Log.d("MBKEY", source + " -> " + KeyEvent.keyCodeToString(target) + (down ? " down" : " up") + " port " + port);
		}
		java.util.Set<Integer> h = held.get(port);
		if (h == null) held.put(port, h = new java.util.HashSet<>());
		if (down) h.add(target);
		else h.remove(target);
		sendKey(down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, target, port);
	}

	/** Gamepad buttons go through the game's / general assignments before reaching the core. */
	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		e = app.emuvo.common.PadFix.fix(e); // a Sony pad with the wrong key layout (PadFix)
		if (retroView != null && !failed && GamepadBindings.isGamepadEvent(e)
				&& (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP)) {
			int code = e.getKeyCode();
			if (code == KeyEvent.KEYCODE_BUTTON_L2 || code == KeyEvent.KEYCODE_BUTTON_R2) keyTriggers.put(e.getDeviceId(), true);
			if (GamepadBindings.handles(pad(), e.getDevice(), code)) {
				int target = pad().resolve(e.getDevice(), code);
				int port = port(e.getDevice());
				if (target != GamepadBindings.UNBOUND && e.getRepeatCount() == 0 && port >= 0) {
					boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
					// a gamepad button assigned to 2× or the ⋮ menu
					// (FEATURE PACK 02: and turbo, macros, hotkeys — pressed through sendPad on this port)
					if (gamepad != null && gamepad.gamepadSpecial(target, down, (t, d) -> sendPad(d, t, port))) return true;
					// Start held = Select (gamepads whose Select key the phone takes)
					if (!StartHold.hasSelect(platform) || !startHold(port).onTarget(this, target, down, (t, d) -> sendPad(d, t, port))) {
						sendPad(down, target, port);
					}
				}
				return true;
			}
		}
		return super.dispatchKeyEvent(e);
	}

	/** The left stick also presses the d-pad (read when the game screen opens). */
	private boolean stickDpad;

	@Override
	public boolean dispatchGenericMotionEvent(MotionEvent ev) {
		if (retroView != null && !failed && ev.isFromSource(InputDevice.SOURCE_JOYSTICK)
				&& ev.getActionMasked() == MotionEvent.ACTION_MOVE) {
			InputDevice d = ev.getDevice();
			int port = port(d);
			if (port < 0) return true; // no place for this gamepad
			boolean[] st = axisKeys.get(ev.getDeviceId());
			if (st == null) axisKeys.put(ev.getDeviceId(), st = new boolean[6]);
			// this gamepad's own dead zone, sensitivity and inverted axes (FEATURE-28; none set = as before)
			app.emuvo.common.PadTuning tu = app.emuvo.common.PadTuning.of(this, d);
			float[] ls = tu.stick(false, ev.getAxisValue(MotionEvent.AXIS_X), ev.getAxisValue(MotionEvent.AXIS_Y));
			// (another phone of «Сетевая игра»: its players are its ports; the buttons map in sendPad)
			NetplaySession nn = net;
			int sp = nn != null && !nn.isServer() ? nn.portOf(port) : port;
			if (sp >= 0) sendMotion(GLRetroView.MOTION_SOURCE_ANALOG_LEFT, ls[0], ls[1], sp);
			if (BuildConfig.DEBUG && !tu.isDefault()) {
				float ax = ev.getAxisValue(MotionEvent.AXIS_X), ay = ev.getAxisValue(MotionEvent.AXIS_Y);
				log(String.format(java.util.Locale.ROOT, "pad stick port %d in %.2f,%.2f -> %.2f,%.2f", port, ax, ay, ls[0], ls[1]));
			}
			// the right stick turns the camera: its sensitivity (Controls → Gamepad)
			float[] rt0 = tu.stick(true, ev.getAxisValue(MotionEvent.AXIS_Z), ev.getAxisValue(MotionEvent.AXIS_RZ));
			float[] rs = app.emuvo.common.GamepadView.scaleStick(rt0[0], rt0[1], app.emuvo.common.PadOptions.cameraSens(this, platform));
			app.emuvo.common.GamepadView.invertCam(rs); // the game's «invert camera»
			if (sp >= 0) sendMotion(GLRetroView.MOTION_SOURCE_ANALOG_RIGHT, rs[0], rs[1], sp);
			float hx = ev.getAxisValue(MotionEvent.AXIS_HAT_X), hy = ev.getAxisValue(MotionEvent.AXIS_HAT_Y);
			if (stickDpad) {
				// left stick as the d-pad (Settings → Controls): a direction past half-way presses
				// it; diagonals press two directions, as on the d-pad
				float sx = ls[0], sy = ls[1];
				if (Math.abs(sx) >= 0.5f && Math.abs(hx) <= 0.5f) hx = sx;
				if (Math.abs(sy) >= 0.5f && Math.abs(hy) <= 0.5f) hy = sy;
			}
			virtualKey(d, port, st, 0, hy < -0.5f, KeyEvent.KEYCODE_DPAD_UP);
			virtualKey(d, port, st, 1, hy > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN);
			virtualKey(d, port, st, 2, hx < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT);
			virtualKey(d, port, st, 3, hx > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT);
			if (!keyTriggers.get(ev.getDeviceId())) {
				float lt = Math.max(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE));
				float rt = Math.max(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS));
				virtualKey(d, port, st, 4, tu.triggerDown(lt), GamepadBindings.TRIGGER_L);
				virtualKey(d, port, st, 5, tu.triggerDown(rt), GamepadBindings.TRIGGER_R);
			}
			return true;
		}
		return super.dispatchGenericMotionEvent(ev);
	}

	private void virtualKey(InputDevice d, int port, boolean[] state, int i, boolean down, int physical) {
		if (state[i] == down) return;
		state[i] = down;
		int target = pad().resolve(d, physical);
		if (target != GamepadBindings.UNBOUND && !(gamepad != null && gamepad.gamepadSpecial(target, down))) sendPad(down, target, port);
	}

	// ------------------------------------------------------------------ phones as gamepads

	static final String PHONE = "phone:";
	private PhonePadServer phones;
	/** buttons a phone page may press: the ones of this console's layout and the d-pad */
	private volatile java.util.Set<Integer> phoneKeys;

	/** Starts the local web server phones connect to (once per game screen). */
	boolean startPhones() {
		if (phones == null) {
			phones = new PhonePadServer(this, phoneListener);
			phoneKeys = new java.util.HashSet<>(java.util.Arrays.asList(KeyEvent.KEYCODE_DPAD_UP,
					KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT));
			for (android.util.Pair<String, Integer> b : gamepad.actionButtons()) phoneKeys.add(b.second);
			phones.setLayout(game.title, gamepad.phoneLayoutJson());
		}
		boolean ok = phones.start();
		log("phone pad " + (ok ? "on port " + phones.port() + " url " + phones.url() + " key " + phones.key() : "failed"));
		return ok;
	}

	private PhonePadServer.Answer pendingAsk;
	private AlertDialog askDialog;
	/**
	 * NET-002: the phones that asked while another phone's question is on the screen ({name, answer}): asked one
	 * after another. (Before, the phone that asked first was refused for the whole room when a second one asked.)
	 */
	private final java.util.ArrayDeque<Object[]> askQueue = new java.util.ArrayDeque<>();

	private void showAsk(String name, PhonePadServer.Answer answer) {
		pendingAsk = answer;
		askDialog = new app.emuvo.common.MbAlert.Builder(RetroGameActivity.this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(getString(app.emuvo.common.R.string.mb_room_ask, name))
				.setMessage(getString(app.emuvo.common.R.string.mb_room_ask_note, freePlaces(), slots.players()))
				.setPositiveButton(app.emuvo.common.R.string.mb_room_allow, (d, w) -> answerAsk(answer, true))
				.setNegativeButton(app.emuvo.common.R.string.mb_room_deny, (d, w) -> answerAsk(answer, false))
				.setOnCancelListener(d -> answerAsk(answer, false))
				.create();
		app.emuvo.common.NetDialogs.showDialog(askDialog);
	}

	/** the host's answer to the phone this question was about: never to the next one, when that phone has just left */
	private void answerAsk(PhonePadServer.Answer a, boolean yes) {
		if (a == null || pendingAsk != a) return;
		pendingAsk = null;
		a.answer(yes);
		log("room answer " + yes);
		nextAsk();
	}

	/** the next phone that waits for the host's yes, if any */
	private void nextAsk() {
		if (pendingAsk != null || isFinishing() || isDestroyed()) return;
		Object[] n = askQueue.poll();
		if (n != null) showAsk((String) n[0], (PhonePadServer.Answer) n[1]);
	}

	/** places nobody holds now */
	private int freePlaces() {
		int n = 0;
		for (int i = 0; i < slots.players(); i++) if (slots.occupant(i) == null) n++;
		return n;
	}

	/** FEATURE-68: the host removes a phone (its place is freed, it cannot come back into this room). */
	void removePhone(String id) {
		if (phones == null || id == null) return;
		phones.remove(id);
		log("room phone removed " + id);
	}

	/** FEATURE-68: closes the room: every phone dropped, the invitation never valid again. */
	void closeRoom() {
		if (phones == null) return;
		phones.stop();
		log("room closed by host");
		if (playersDialog != null) playersDialog.refresh();
	}

	/** Every phone learns its place (or that there is none) after places change. */
	private void tellPhones() {
		sendRoster();
		if (phones == null) return;
		for (String id : phones.ids()) {
			int s = slots.slotOf(PHONE + id);
			phones.tell(id, s >= 0 ? "slot " + (s + 1) : "full");
		}
	}

	/**
	 * (owner, 2026-12-13 21:57) the game phone of a network game: who plays which place, to the other phones — they
	 * show the same list. 0 this phone (its screen buttons, gamepads, phones), 1–7 another phone, 255 nobody.
	 */
	private void sendRoster() {
		NetplaySession n = net;
		if (n == null || !n.isServer() || !n.connected() || slots == null) return;
		byte[] o = new byte[Math.max(1, slots.players())];
		for (int p = 0; p < o.length; p++) {
			String k = slots.occupant(p);
			o[p] = (byte) (k != null && k.startsWith(NET_SLOT) ? n.ownerOf(p) : k != null || p == 0 ? 0 : 255);
		}
		n.sendRoster(o);
	}

	private final PhonePadServer.Listener phoneListener = new PhonePadServer.Listener() {
		@Override
		public int onJoin(String id, String name) {
			String key = PHONE + id;
			int s = slots.slotOf(key);
			// a second phone with the screen plays beside the game phone: never player 1
			// (owner, 2026-12-13 18:56) the place chosen in «Игроки» for the next phone gamepad, player 1 too
			if (s < 0 && phoneTarget >= 0 && !id.startsWith("screen") && phoneTarget < slots.players()) {
				int to = phoneTarget;
				phoneTarget = -1;
				if (slots.occupant(to) != null) releasePort(to);
				slots.assign(key, to);
				s = to;
			}
			if (s < 0) s = id.startsWith("screen") ? slots.connectAfterFirst(key) : slots.connect(key);
			log("phone connected " + name + " -> " + (s < 0 ? "no free place" : "player " + (s + 1)));
			if (s >= 0) app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(R.string.mb_players_joined, s + 1, getString(R.string.mb_phone_name, name)));
			if (playersDialog != null) playersDialog.refresh();
			return s;
		}

		@Override
		public void onKey(String id, int code, boolean down) {
			// (the phone's connection thread) the button to the game at once; the bookkeeping on the main thread
			int s = slots.slotOf(PHONE + id);
			GLRetroView v = retroView;
			java.util.Set<Integer> keys = phoneKeys;
			if (s < 0 || v == null || failed || keys == null || !keys.contains(code)) return;
			NetplaySession n = net;
			// (another phone of «Сетевая игра»: its player 1 is its number's player)
			int port = n != null && !n.isServer() ? n.portOf(s) : s;
			if (port < 0) return;
			sendKey(down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, code, port);
			if (n != null) n.sendKey(port, code, down);
			// (FP08) the tests' line, as sendPad writes it for gamepads (debug builds only)
			if (BuildConfig.DEBUG) Log.d("MBKEY", "phone -> " + KeyEvent.keyCodeToString(code) + (down ? " down" : " up") + " port " + port);
			runOnUiThread(() -> {
				java.util.Set<Integer> h = held.get(s);
				if (h == null) held.put(s, h = new java.util.HashSet<>());
				if (down) h.add(code);
				else h.remove(code);
			});
		}

		@Override
		public void onStick(String id, boolean right, float x, float y) {
			int s = slots.slotOf(PHONE + id);
			GLRetroView v = retroView;
			if (s < 0 || v == null || failed) return;
			NetplaySession n = net;
			int port = n != null && !n.isServer() ? n.portOf(s) : s;
			if (port < 0) return;
			sendMotion(right ? GLRetroView.MOTION_SOURCE_ANALOG_RIGHT : GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, port);
		}

		@Override
		public void onAsk(String id, String name, PhonePadServer.Answer answer) {
			// FEATURE-68: a new phone waits for the host's yes
			log("room ask from " + name);
			if (isDestroyed()) return; // (the room is closed with the screen)
			if (pendingAsk != null) {
				// NET-002: one question at a time; this phone's comes after it (the first is not refused)
				askQueue.add(new Object[]{name, answer});
				return;
			}
			showAsk(name, answer);
		}

		@Override
		public void onAskGone(PhonePadServer.Answer answer) {
			// NET-002: the phone left before the answer: its question goes (it stayed over the game and took the
			// gamepads' buttons), the next one is asked
			for (java.util.Iterator<Object[]> it = askQueue.iterator(); it.hasNext(); ) if (it.next()[1] == answer) it.remove();
			if (pendingAsk != answer) return;
			pendingAsk = null;
			if (askDialog != null) askDialog.dismiss();
			log("room ask gone");
			nextAsk();
		}

		@Override
		public void onLeave(String id) {
			int s = slots.disconnect(PHONE + id);
			if (s >= 0) {
				releasePort(s);
				log("phone disconnected player " + (s + 1));
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(R.string.mb_players_left, s + 1));
			}
			if (playersDialog != null) playersDialog.refresh();
		}
	};

	// ------------------------------------------------------------------ two phones, each with the game

	private volatile NetplaySession net;
	private String netHash;

	private String netState() {
		if (net == null) return getString(R.string.mb_stream_off);
		if (net.connected()) {
			// (owner, 2026-12-13) more phones may come: their count and the PIN for the next
			if (net.isServer() && net.maxPeers() > 1) return getString(R.string.mb_net_on_many, net.peers() + 1, net.pin);
			if (!net.isServer() && net.myPort() > 1) return getString(R.string.mb_net_on_player, net.myPort() + 1);
			return getString(net.isServer() ? R.string.mb_net_on_host : R.string.mb_net_on_guest);
		}
		return net.isServer() ? getString(R.string.mb_net_waiting, net.pin) : getString(R.string.mb_net_connecting);
	}

	/**
	 * «Сетевая игра» (owner, 2026-12-11 21:48, players-full.html): two big buttons «Создать игру» / «Присоединиться»
	 * and what is needed in three short lines; while this phone waits, the PIN big on the left and what to do on the
	 * other phone on the right. The same actions as before (hostNet, findNet, stopNet).
	 */
	private void chooseNet() {
		netWindow();
	}

	private android.app.Dialog netWindow() {
		android.content.Context c = this;
		androidx.appcompat.app.AppCompatDialog dlg = new androidx.appcompat.app.AppCompatDialog(this);
		app.emuvo.common.GamepadKeys.wrap(dlg); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		boolean waiting = net != null && net.isServer() && !net.connected();
		View left, right, foot = null;
		String sub = game != null ? game.title : null;
		if (waiting) {
			// (FP09 №13, owner 2026-12-14 «Енгіз») the PIN once — its heading says what it is for — and under it
			// «Ожидание подключения…»; the buttons say what they do: «Отменить игру» / «Вернуться в игру»
			left = app.emuvo.common.PlayersUi.pinBox(c, getString(app.emuvo.common.R.string.mb_pl2_pin_for_other), net.pin,
					app.emuvo.common.PlayersUi.waitLine(c, getString(app.emuvo.common.R.string.mb_sw_waiting), false));
			android.widget.LinearLayout r = new android.widget.LinearLayout(c);
			r.setOrientation(android.widget.LinearLayout.VERTICAL);
			r.addView(app.emuvo.common.PlayersUi.columnHeading(c, getString(app.emuvo.common.R.string.mb_pl2_h_other)));
			android.widget.LinearLayout steps = app.emuvo.common.PlayersUi.checks(c);
			app.emuvo.common.PlayersUi.checkStep(steps, 1, app.emuvo.common.PlayersUi.NOW, getString(app.emuvo.common.R.string.mb_pl2_net_o1), null, null);
			app.emuvo.common.PlayersUi.checkStep(steps, 2, app.emuvo.common.PlayersUi.TODO, getString(app.emuvo.common.R.string.mb_pl2_net_o2), null, null);
			app.emuvo.common.PlayersUi.checkStep(steps, 3, app.emuvo.common.PlayersUi.TODO, getString(app.emuvo.common.R.string.mb_pl2_net_o3), null, null);
			r.addView(steps);
			right = r;
			View cancel = app.emuvo.common.PlayersUi.button(c, getString(app.emuvo.common.R.string.mb_net_cancel_game), false, () -> {
				stopNet();
				dlg.dismiss();
			});
			cancel.setTag("mb_net_cancel_game");
			View back = app.emuvo.common.PlayersUi.button(c, getString(app.emuvo.common.R.string.mb_net_back_to_game), true, () -> {
				// the game goes on while this phone waits: this window and «Игроки» close
				dlg.dismiss();
				if (playersDialog != null && playersDialog.isShowing()) playersDialog.dismiss();
			});
			back.setTag("mb_net_back_to_game");
			foot = app.emuvo.common.PauseMenu.familyFoot(c, cancel, back);
			back.post(back::requestFocus);
			sub = getString(R.string.mb_adhoc_host) + (game != null ? " \u00B7 " + game.title : "");
		} else {
			android.widget.LinearLayout l = new android.widget.LinearLayout(c);
			l.setOrientation(android.widget.LinearLayout.VERTICAL);
			l.addView(app.emuvo.common.PlayersUi.columnHeading(c, getString(app.emuvo.common.R.string.mb_pw_net_what)));
			int bigH = SettingsRows.dp(c, app.emuvo.common.PlayersUi.land(c) ? 64 : 72);
			View host = bigChoice(c, "\uFF0B", getString(R.string.mb_adhoc_host), getString(app.emuvo.common.R.string.mb_pl2_net_host_n), () -> {
				dlg.dismiss();
				hostNet();
			});
			host.setTag("mb_net_host");
			View join = bigChoice(c, "\u2192", getString(R.string.mb_adhoc_join), getString(app.emuvo.common.R.string.mb_pl2_net_join_n), () -> {
				dlg.dismiss();
				findNet();
			});
			join.setTag("mb_net_join");
			// one under the other: a long word («Присоединиться») is never broken in two
			l.addView(host, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bigH));
			android.widget.LinearLayout.LayoutParams jl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bigH);
			jl.topMargin = SettingsRows.dp(c, 10);
			l.addView(join, jl);
			if (net != null) {
				// playing together now: the state and «Выключить»
				android.widget.LinearLayout.LayoutParams sl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
				sl.topMargin = SettingsRows.dp(c, 10);
				l.addView(app.emuvo.common.PlayersUi.status(c, netState(), net.connected()), sl);
				l.addView(app.emuvo.common.PlayersUi.buttons(c, app.emuvo.common.PlayersUi.button(c, getString(R.string.mb_adhoc_off), false, () -> {
					stopNet();
					dlg.dismiss();
				})), sl);
			}
			left = l;
			android.widget.LinearLayout r = new android.widget.LinearLayout(c);
			r.setOrientation(android.widget.LinearLayout.VERTICAL);
			r.addView(app.emuvo.common.PlayersUi.columnHeading(c, getString(app.emuvo.common.R.string.mb_pw_net_how)));
			android.widget.LinearLayout steps = app.emuvo.common.PlayersUi.checks(c);
			app.emuvo.common.PlayersUi.checkStep(steps, 1, app.emuvo.common.PlayersUi.NOW, getString(app.emuvo.common.R.string.mb_pw_net_s1),
					getString(app.emuvo.common.R.string.mb_pw_net_s1n), null);
			app.emuvo.common.PlayersUi.checkStep(steps, 2, app.emuvo.common.PlayersUi.TODO, getString(app.emuvo.common.R.string.mb_pl2_need_file),
					getString(app.emuvo.common.R.string.mb_pw_net_s2n), null);
			app.emuvo.common.PlayersUi.checkStep(steps, 3, app.emuvo.common.PlayersUi.TODO, getString(app.emuvo.common.R.string.mb_pl2_need_roles),
					getString(app.emuvo.common.R.string.mb_pl2_need_roles_n), null);
			r.addView(steps);
			right = r;
			host.post(host::requestFocus);
		}
		// (FP09 №12: the window lay over «Игроки», smaller) the family's size: it covers «Игроки» exactly; «‹» back to it
		android.widget.ScrollView sv = app.emuvo.common.PauseMenu.familyScroll(c,
				app.emuvo.common.PlayersUi.columns(c, left, right, waiting ? 0.41f : 0.5f));
		app.emuvo.common.PauseMenu.dressFamily(dlg, getString(app.emuvo.common.R.string.mb_net_corner), sub, sv, true, foot);
		dlg.setOnDismissListener(d -> {
			if (playersDialog != null) playersDialog.refresh();
		});
		dlg.show();
		return dlg;
	}

	/** a big choice: its glyph, name and one line under it */
	private static View bigChoice(android.content.Context c, String glyph, String name, String note, Runnable onClick) {
		android.widget.LinearLayout b = app.emuvo.common.PlayersUi.card(c, onClick);
		b.setBackground(app.emuvo.common.PauseMenu.premCard(c, SettingsRows.dp(c, 16), false));
		b.setOrientation(android.widget.LinearLayout.HORIZONTAL);
		b.setGravity(Gravity.CENTER_VERTICAL);
		b.setPadding(SettingsRows.dp(c, 10), 0, SettingsRows.dp(c, 14), 0);
		b.addView(app.emuvo.common.PlayersUi.icon(c, glyph),
				new android.widget.LinearLayout.LayoutParams(SettingsRows.dp(c, 44), SettingsRows.dp(c, 44)));
		android.widget.LinearLayout col = new android.widget.LinearLayout(c);
		col.setOrientation(android.widget.LinearLayout.VERTICAL);
		col.setPaddingRelative(SettingsRows.dp(c, 14), 0, 0, 0);
		android.widget.TextView t = app.emuvo.common.PlayersUi.label(c, name, 16, true);
		t.setMaxLines(1);
		col.addView(t);
		android.widget.TextView n = app.emuvo.common.PlayersUi.label(c, note, 12.5f, false);
		n.setMaxLines(1);
		n.setEllipsize(android.text.TextUtils.TruncateAt.END);
		col.addView(n);
		b.addView(col, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		b.addView(app.emuvo.common.PlayersUi.chevron(c));
		return b;
	}

	/** this game file's fingerprint: the two phones must have the same file (its size and CRC-32) */
	private String gameHash() {
		if (netHash != null) return netHash;
		java.util.zip.CRC32 crc = new java.util.zip.CRC32();
		File f = new File(gamePath);
		try (java.io.InputStream in = new java.io.BufferedInputStream(new java.io.FileInputStream(f), 1 << 16)) {
			byte[] b = new byte[1 << 16];
			int n;
			long total = 0;
			while ((n = in.read(b)) > 0 && total < (256L << 20)) {
				crc.update(b, 0, n);
				total += n;
			}
		} catch (java.io.IOException e) {
			return "0";
		}
		netHash = Long.toHexString(f.length()) + "-" + Long.toHexString(crc.getValue());
		return netHash;
	}

	/**
	 * A2 (owner-approved, night 6; NIGHT 05 §13): the PIN window of the game phone closes by itself once the other
	 * phone has joined — only after the PIN and the game were accepted (NetplaySession.start); a wrong PIN, another
	 * game, a busy session or a network error never reach it, so the window stays (it stayed over the game before:
	 * the first Back only closed it).
	 */
	@Nullable
	private android.app.Dialog netPinDialog;

	private void closeNetPin() {
		android.app.Dialog d = netPinDialog;
		netPinDialog = null;
		if (d != null && d.isShowing() && !isFinishing()) {
			try {
				d.dismiss();
				log("net: pin window closed (other phone joined)");
			} catch (IllegalArgumentException ignored) {
				// the window was already gone with its activity
			}
		}
	}

	private void hostNet() {
		stopNet();
		if (slots.players() < 2 && PlayerSlots.platformMax(platform) >= 2) {
			settings.players = 2;
			settings.save(game.settingsFile(this));
			slots.setPlayers(2);
		}
		new Thread(() -> {
			String h = gameHash();
			runOnUiThread(() -> {
				try {
					// (owner, 2026-12-13) as many phones and players as the game has (several players on a phone too)
					net = NetplaySession.serve(this, netHost, h, game.title, Math.max(2, effectivePlayers()));
					netLook();
					log("net: hosting pin " + net.pin + " hash " + h);
					netPinDialog = netWindow();
				} catch (java.io.IOException e) {
					log("net: host failed " + e);
					app.emuvo.common.MbNotice.show(this, R.string.mb_phone_failed);
				}
				if (playersDialog != null) playersDialog.refresh();
			});
		}, "EmuvoNetHash").start();
	}

	private android.net.nsd.NsdManager.DiscoveryListener netFind;

	/** the phones that created this game on the network (the same game file), or an address */
	private void findNet() {
		stopNet();
		String h = gameHash();
		java.util.List<android.net.nsd.NsdServiceInfo> found = new java.util.ArrayList<>();
		android.net.nsd.NsdManager nm = (android.net.nsd.NsdManager) getSystemService(NSD_SERVICE);
		// (FP09 №14, owner 2026-12-14 «Енгіз») one window of the family's size, changed in place as phones are found
		app.emuvo.common.NetWindow.Search win = app.emuvo.common.NetWindow.search(this, R.string.mb_net_found, w -> {
			stopNetFind();
			if (w < found.size()) askNetPin(found.get(w).getHost().getHostAddress(), found.get(w).getPort());
			else typeNetAddress();
		}, this::stopNetFind);
		Runnable show = () -> {
			if (isFinishing() || !win.showing()) return;
			java.util.List<String> names = new java.util.ArrayList<>(), addresses = new java.util.ArrayList<>();
			for (android.net.nsd.NsdServiceInfo si : found) {
				names.add(si.getServiceName());
				addresses.add(si.getHost().getHostAddress());
			}
			win.set(names, addresses);
		};
		netFind = new android.net.nsd.NsdManager.DiscoveryListener() {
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
						byte[] hv = x.getAttributes().get("h");
						if (hv != null && !h.equals(new String(hv, java.nio.charset.StandardCharsets.UTF_8))) return; // another game
						runOnUiThread(() -> {
							for (android.net.nsd.NsdServiceInfo o : found) if (o.getServiceName().equals(x.getServiceName())) return;
							found.add(x);
							show.run();
						});
					}
				});
			}
		};
		try {
			nm.discoverServices(NetplaySession.SERVICE_TYPE, android.net.nsd.NsdManager.PROTOCOL_DNS_SD, netFind);
		} catch (RuntimeException e) {
			netFind = null;
		}
	}

	private void stopNetFind() {
		if (netFind == null) return;
		try {
			((android.net.nsd.NsdManager) getSystemService(NSD_SERVICE)).stopServiceDiscovery(netFind);
		} catch (RuntimeException ignored) {
		}
		netFind = null;
	}

	private void typeNetAddress() {
		android.widget.EditText e = new android.widget.EditText(this);
		e.setHint("192.168.43.1");
		e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
		app.emuvo.common.NetDialogs.field(e); // UI-78
		app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(R.string.mb_stream_manual)
				.setView(padded(e))
				.setPositiveButton(android.R.string.ok, (d, w) -> {
					String t = e.getText().toString().trim();
					int port = NetplaySession.PORT;
					int c = t.lastIndexOf(':');
					if (c > 0) {
						try {
							port = Integer.parseInt(t.substring(c + 1));
						} catch (NumberFormatException ignored) {
						}
						t = t.substring(0, c);
					}
					if (!t.isEmpty()) askNetPin(t, port);
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create());
		okOnDone(e);
	}

	private void askNetPin(String address, int port) {
		android.widget.EditText e = new android.widget.EditText(this);
		e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
		e.setImeOptions(e.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
		app.emuvo.common.NetDialogs.field(e); // UI-78
		app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(R.string.mb_stream_pin)
				.setMessage(R.string.mb_stream_pin_note)
				.setView(padded(e))
				.setPositiveButton(android.R.string.ok, (d, w) -> joinNet(address, port, e.getText().toString().trim()))
				.setNegativeButton(android.R.string.cancel, null)
				.create());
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

	void joinNet(String address, int port, String pin) {
		stopNet();
		net = NetplaySession.join(netHost, gameHash(), address, port, pin, android.os.Build.MODEL);
		netLook();
		log("net: joining " + address + ":" + port);
		if (playersDialog != null) playersDialog.refresh();
	}

	private View padded(View v) {
		FrameLayout f = new FrameLayout(this);
		int p = SettingsRows.dp(this, 20);
		f.setPadding(p, p / 2, p, 0);
		f.addView(v);
		return f;
	}

	private void stopNet() {
		stopNetFind();
		GlShim.netLockStop();
		netRemoteHold = false;
		if (net != null) {
			net.close();
			net = null;
			netLook();
			if (nativePaused || emulationPaused) {
				// the game phone's menu had paused this phone's game
			}
		}
		if (playersDialog != null) playersDialog.refresh();
	}

	/** the place kept for a phone of «Сетевая игра» (the port) */
	private static final String NET_SLOT = "net:";

	/**
	 * (owner, 2026-12-13) the game phone in lockstep: each port another phone has is kept for it (a gamepad of this
	 * phone there moves to a free place); a port given back is free again.
	 */
	private void keepNetPorts(byte[] owners) {
		if (slots == null || owners == null) return;
		for (int p = 1; p < slots.players() && p < owners.length; p++) {
			String key = NET_SLOT + p;
			String now = slots.occupant(p);
			if (owners[p] != 0) {
				if (key.equals(now)) continue;
				slots.assign(key, p);
				if (now != null && !now.startsWith(NET_SLOT)) slots.connect(now);
			} else if (key.equals(now)) {
				releasePort(p);
				slots.disconnect(key);
			}
		}
		tellPhones();
		if (playersDialog != null) playersDialog.refresh();
	}

	private final NetplaySession.Host netHost = new NetplaySession.Host() {
		@Override
		public void netKey(int port, int keyCode, boolean down) {
			if (retroView == null || failed || net == null) return;
			// the other phone's player: 2 on the game phone, 1 on the other phone
			int p = net.isServer() ? Math.max(1, port) : 0;
			sendPad(down, keyCode, p, "net");
		}

		@Override
		public void netStick(int port, boolean right, float x, float y) {
			if (retroView == null || failed || net == null) return;
			int p = net.isServer() ? Math.max(1, port) : 0;
			sendMotion(right ? GLRetroView.MOTION_SOURCE_ANALOG_RIGHT : GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, p);
		}

		@Override
		public byte[] netState() {
			if (retroView == null || failed || firstFrame || coreReleased || emulationPaused) return null;
			return retroView.serializeState(true);
		}

		@Override
		public void netLoadState(byte[] state) {
			if (retroView == null || failed || firstFrame || coreReleased || emulationPaused) return;
			retroView.unserializeState(state, true);
		}

		@Override
		public void netHalt(boolean halted) {
			if (net == null) return;
			if (net.isServer()) {
				// lockstep: the other phone's menu — this phone's frames wait without waiting (no 8 s timeout)
				netRemoteHold = halted;
				GlShim.netLockHold(netRemoteHold || netLocalHold);
				return;
			}
			app.emuvo.common.MbNotice.show(RetroGameActivity.this, halted ? R.string.mb_net_paused : R.string.mb_net_going);
			netRemoteHold = halted;
			if (halted) pauseEmulation();
			else resumeEmulation();
		}

		@Override
		public boolean netLockReady() {
			return retroView != null && !failed && GlShim.netLockAvailable();
		}

		@Override
		public void netLock(int[] fds, int me, byte[] owners, int delay, int epoch, byte[] state) {
			GlShim.netLockStartMany(fds, me, owners, delay, epoch, state);
			// the game phone: the places of the other phones' players kept for them
			if (me == 0) runOnUiThread(() -> keepNetPorts(owners));
			GlShim.netLockHold(netRemoteHold || netLocalHold);
			// this phone still in its menu (it joined from there): the other phones wait for it, not time out
			NetplaySession n = net;
			if (netLocalHold && n != null) n.sendHalt(true);
			log("net: lockstep " + (fds != null ? "on" : "restart") + " phone " + (me + 1) + " owners "
					+ java.util.Arrays.toString(owners) + " delay " + delay + " epoch " + epoch);
		}

		@Override
		public int netLockState() {
			return GlShim.netLockState();
		}

		@Override
		public int netLocalPlayers() {
			// (another phone) its own player and its gamepads / phone gamepads on the other places
			PlayerSlots sl = slots;
			if (sl == null) return 1;
			int n = 1;
			for (int i = 1; i < sl.players(); i++) if (sl.occupant(i) != null) n++;
			return n;
		}

		@Override
		public void netRoster() {
			if (playersDialog != null && playersDialog.isShowing()) playersDialog.refresh();
		}

		@Override
		public void netLink(int phone, java.net.Socket s) {
			GlShim.netLockLink(phone, s);
		}

		@Override
		public void netPeer(boolean connected, String name, int number) {
			log("net: peer " + (connected ? "on " : "off ") + name + " #" + number);
			boolean server = net != null && net.isServer();
			// (owner, 2026-12-13: up to 8 phones) the game phone: each phone plays its number's player — the place is
			// kept for it (a gamepad of this phone there moves to a free place)
			if (server && number > 0) {
				// (its place: its number, or the one the game phone moved it to)
				int at = net.portOfPhone(number);
				String key = NET_SLOT + at;
				if (connected) {
					String other = slots.occupant(at);
					slots.assign(key, at);
					if (other != null && !other.equals(key)) slots.connect(other);
				} else {
					releasePort(at);
					slots.disconnect(key);
				}
				tellPhones();
			}
			if (!connected && (!server || net == null || net.peers() == 0)) {
				GlShim.netLockStop();
				netRemoteHold = false;
			}
			if (connected) {
				closeNetPin();
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(R.string.mb_net_connected, name));
			} else if (net != null && !net.isServer()) {
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, name.startsWith("refused game")
						? getString(R.string.mb_net_other_file)
						// R04-N01: the game phone refuses every PIN for a while after many wrong ones
						: name.startsWith("refused locked ") ? getString(R.string.mb_stream_pin_locked,
						android.text.format.DateUtils.formatElapsedTime(lockSeconds(name.substring(15))))
						: getString(R.string.mb_stream_lost));
				net.close();
				net = null;
				netLook();
				if (emulationPaused && (pauseMenu == null || !pauseMenu.isHeld())) resumeEmulation();
			} else {
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_net_left);
			}
			if (playersDialog != null) playersDialog.refresh();
		}
	};

	// ------------------------------------------------------------------ the screen to a second phone

	private static final int REQUEST_STREAM = 0x6D73;

	/** off: Android asks whether the screen may be shown; on: the PIN, and Stop */
	private void streamRow() {
		if (StreamService.instance != null) {
			showStreamPin();
			return;
		}
		if (!startPhones()) {
			app.emuvo.common.MbNotice.show(this, R.string.mb_phone_failed);
			return;
		}
		// the second phone plays as the next player: at least two players
		if (slots.players() < 2 && PlayerSlots.platformMax(platform) >= 2) {
			settings.players = 2;
			settings.save(game.settingsFile(this));
			slots.setPlayers(2);
		}
		StreamService.platformId = platform.id;
		StreamService.padPort = phones.port();
		StreamService.padKey = phones.key();
		StreamService.title = game.title;
		// (owner, 2026-12-11 23:00) Android 8+: the game's own picture (the core's surface), not the screen: this
		// phone's buttons, menus and notifications never reach the other phone, and no capture question
		if (android.os.Build.VERSION.SDK_INT >= 26 && retroView != null) {
			StreamService.source = retroView;
			updateCrop();
			startStream(new android.content.Intent(this, StreamService.class), false);
			return;
		}
		if (android.os.Build.VERSION.SDK_INT >= 29) { // a capture would need the service type mediaProjection (StreamHost.foreground)
			app.emuvo.common.MbNotice.show(this, R.string.mb_phone_failed);
			return;
		}
		android.media.projection.MediaProjectionManager m =
				(android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
		try {
			startActivityForResult(m.createScreenCaptureIntent(), REQUEST_STREAM);
		} catch (RuntimeException e) {
			log("stream: no capture screen " + e);
		}
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
		super.onActivityResult(requestCode, resultCode, data);
		if (requestCode != REQUEST_STREAM) return;
		if (resultCode != RESULT_OK || data == null) {
			log("stream: capture refused");
			return;
		}
		StreamService.source = null; // (the whole screen: Android 7 or no game view)
		startStream(new android.content.Intent(this, StreamService.class)
				.putExtra(StreamService.EXTRA_CODE, resultCode).putExtra(StreamService.EXTRA_DATA, data), true);
	}

	/** the stream service started (a capture: as a foreground service), then the PIN */
	private void startStream(android.content.Intent i, boolean capture) {
		// the game's sound goes with the picture (libmbgl's copy of the core's samples)
		StreamService.audioSource = GlShim.audioSource();
		StreamService.listener = (connected, name) -> {
			app.emuvo.common.MbNotice.show(this, getString(connected ? R.string.mb_stream_viewer_on : R.string.mb_stream_viewer_off,
					name == null || name.isEmpty() ? "" : name));
			if (playersDialog != null) playersDialog.refresh();
		};
		watchCrop();
		if (capture && android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
		else startService(i);
		log("stream: started" + (capture ? " (screen)" : " (game picture)"));
		// the PIN once the service is up (it makes the PIN)
		new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
			if (StreamService.instance != null) showStreamPin();
			if (playersDialog != null) playersDialog.refresh();
		}, 700);
	}

	// ------------------------------------------------------------------ consoles linked together

	private static final int LINK_PORT = 19730;
	private static final String LINK_SERVICE = "_emuvo-link._tcp.";
	private android.net.nsd.NsdManager.RegistrationListener linkNsd;
	private volatile java.net.ServerSocket linkWait;

	private File gbaLinkFile() {
		return new File(getFilesDir(), "gba-link.txt");
	}

	private String[] takeGbaLink() {
		File f = gbaLinkFile();
		if (!f.isFile()) return null;
		try {
			String t = app.emuvo.common.LanPair.readText(f);
			if (t == null) return null;
			//noinspection ResultOfMethodCallIgnored
			f.delete();
			String[] p = t.split(" ", -1);
			if (p.length == 3 && p[2].equals(game.id)) return new String[]{p[0], p[1]};
		} catch (Exception e) {
			Log.w(TAG, "gba link file", e);
		}
		return null;
	}

	/** GBA with mGBA: the game starts again with gpSP (it has the link cable), hosting or joining. */
	private void chooseGbaLink() {
		String[] items = {getString(app.emuvo.common.R.string.mb_adhoc_host), getString(app.emuvo.common.R.string.mb_adhoc_join)};
		app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(app.emuvo.common.R.string.mb_net_corner)
				.setMessage(app.emuvo.common.R.string.mb_link_gba_note)
				.setItems(items, (d, w) -> {
					if (w == 0) restartForGbaLink("host", "");
					else app.emuvo.common.LanGames.find(this, LINK_SERVICE, LINK_PORT, app.emuvo.common.R.string.mb_net_found,
							(h, port) -> restartForGbaLink("join", h));
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create());
	}

	private void restartForGbaLink(String role, String host) {
		try (java.io.FileOutputStream out = new java.io.FileOutputStream(gbaLinkFile())) {
			out.write((role + " " + host + " " + game.id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		} catch (java.io.IOException e) {
			Log.w(TAG, "gba link file", e);
			return;
		}
		log("link: GBA restart with gpSP as " + role);
		if (!app.emuvo.common.GameSwitcher.startOver(this, game.id, this::exitGame)) {
			//noinspection ResultOfMethodCallIgnored
			gbaLinkFile().delete();
		}
	}

	/** DS wireless / GBA link cable: both phones with the game, the core links them (no restart). */
	/** (owner, 2026-12-13 19:21: the mockup) «Кабель Link» / «Беспроводная связь DS» as the other ways' windows */
	private void linkWindow() {
		String name = getString(platform == Platform.GBA ? R.string.mb_rp_link_gba : R.string.mb_rp_link_nds);
		int state = GlShim.linkState();
		if (state == 1) {
			app.emuvo.common.NetWindow.show(this, name, game.title, getString(R.string.mb_link_on), false, null, null, GlShim::linkStop);
			return;
		}
		boolean gbaRestart = state < 0 && platform == Platform.GBA;
		app.emuvo.common.NetWindow.show(this, name, game.title, null, gbaRestart,
				gbaRestart ? () -> restartForGbaLink("host", "") : this::hostLink,
				() -> app.emuvo.common.LanGames.find(this, LINK_SERVICE, LINK_PORT, app.emuvo.common.R.string.mb_net_found,
						(h, port) -> {
							if (gbaRestart) restartForGbaLink("join", h);
							else joinLink(h, port);
						}), null);
	}

	private void chooseLink() {
		if (GlShim.linkState() == 1) {
			app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
					.setTitle(app.emuvo.common.R.string.mb_net_corner)
					.setMessage(app.emuvo.common.R.string.mb_link_on)
					.setPositiveButton(android.R.string.ok, null)
					.setNegativeButton(app.emuvo.common.R.string.mb_net_leave, (d, w) -> GlShim.linkStop())
					.create());
			return;
		}
		String[] items = {getString(app.emuvo.common.R.string.mb_adhoc_host), getString(app.emuvo.common.R.string.mb_adhoc_join)};
		app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(app.emuvo.common.R.string.mb_net_corner)
				.setMessage(app.emuvo.common.R.string.mb_link_note)
				.setItems(items, (d, w) -> {
					if (w == 0) hostLink();
					else app.emuvo.common.LanGames.find(this, LINK_SERVICE, LINK_PORT, app.emuvo.common.R.string.mb_net_found,
							(h, port) -> joinLink(h, port));
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create());
	}

	private String linkHello() {
		return "EMUVO-LINK " + platform.id + " " + app.emuvo.common.LanPair.fileKey(this, gamePathForLink());
	}

	private String gamePathForLink() {
		return gamePath != null ? gamePath : "";
	}

	/** the gathering of the consoles runs (Cancel / leaving the game stops it) */
	private volatile boolean linkLobbyOn;

	/** (owner, 2026-12-13: as many consoles as the original links) GBA's link cable 4, the DS's wireless up to 16 */
	private int linkConsoles() {
		return platform == Platform.NDS ? 16 : 4;
	}

	private final app.emuvo.common.NetLobby.Events linkEvents = new app.emuvo.common.NetLobby.Events() {
		@Override
		public void onJoined(String peer, int players) {
			log("link: " + peer + " came (" + players + " consoles)");
			runOnUiThread(() -> app.emuvo.common.MbNotice.show(RetroGameActivity.this, getString(app.emuvo.common.R.string.mb_net_connected, peer)));
		}

		@Override
		public void onOtherFile() {
			runOnUiThread(() -> app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_net_other_file));
		}

		@Override
		public boolean leaving() {
			return !linkLobbyOn || isFinishing();
		}
	};

	/**
	 * The host waits for the other consoles with the same game file (owner, 2026-12-13: up to the original's number —
	 * all of them in, or a while after the last one came), then each console links (its number from the host).
	 */
	private void hostLink() {
		stopLinkWait();
		linkNsd = app.emuvo.common.LanGames.register(this, LINK_SERVICE, game.title, LINK_PORT);
		AlertDialog wait = app.emuvo.common.NetDialogs.showDialog(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
				.setTitle(app.emuvo.common.R.string.mb_net_corner)
				.setMessage(getString(app.emuvo.common.R.string.mb_link_waiting, app.emuvo.common.LanGames.localAddress()))
				.setNegativeButton(android.R.string.cancel, (d, w) -> stopLinkWait())
				.create());
		String key = linkHello().substring("EMUVO-LINK ".length());
		linkLobbyOn = true;
		new Thread(() -> {
			app.emuvo.common.NetLobby.Result r = null;
			try {
				log("link: hosting " + key + " (up to " + linkConsoles() + " consoles)");
				r = app.emuvo.common.NetLobby.host(LINK_PORT, "EMUVO-LINK", key, linkConsoles(), linkEvents);
			} catch (java.io.IOException e) {
				log("link: host " + e);
			}
			final app.emuvo.common.NetLobby.Result res = r;
			runOnUiThread(() -> {
				wait.dismiss();
				app.emuvo.common.LanGames.unregister(this, linkNsd);
				linkNsd = null;
				if (res != null) startLink(res);
			});
		}, "EmuvoLinkHost").start();
	}

	private void joinLink(String host, int port) {
		app.emuvo.common.MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connecting));
		String key = linkHello().substring("EMUVO-LINK ".length());
		linkLobbyOn = true;
		new Thread(() -> {
			app.emuvo.common.NetLobby.Result r = null;
			boolean failed = false;
			try {
				// the host may still be starting its game (a GBA link start) or waiting for more consoles
				r = app.emuvo.common.NetLobby.join(host, port, "EMUVO-LINK", key, linkEvents);
			} catch (java.io.IOException | InterruptedException | NumberFormatException e) {
				log("link: join " + e);
				failed = true;
			}
			final app.emuvo.common.NetLobby.Result res = r;
			final boolean bad = failed;
			runOnUiThread(() -> {
				if (res != null) startLink(res);
				else if (bad && linkLobbyOn) app.emuvo.common.MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_failed));
			});
		}, "EmuvoLinkJoin").start();
	}

	/** every console linked: the sockets to libmbgl (the host's one per guest, a guest's the host's) */
	private void startLink(app.emuvo.common.NetLobby.Result r) {
		linkLobbyOn = false;
		boolean ok;
		if (r.players <= 2) {
			ok = GlShim.linkStart(r.sockets[0], r.localPort == 0 ? 0 : 1);
		} else {
			int[] fds = new int[r.sockets.length];
			try {
				for (int i = 0; i < fds.length; i++) fds[i] = android.os.ParcelFileDescriptor.fromSocket(r.sockets[i]).detachFd();
			} catch (RuntimeException e) {
				log("link: " + e);
				ok = false;
				fds = null;
			}
			ok = fds != null && GlShim.linkStartMany(fds, r.localPort);
		}
		String peers = android.text.TextUtils.join(", ", r.peers);
		if (!ok) {
			for (java.net.Socket s : r.sockets) {
				try {
					s.close();
				} catch (java.io.IOException ignored) {
				}
			}
			app.emuvo.common.MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_failed));
			return;
		}
		log("link: on with " + peers + " as console " + (r.localPort + 1) + " of " + r.players);
		linkPeers = new java.util.ArrayList<>(r.peers);
		linkLocal = r.localPort;
		linkPlayers = r.players;
		app.emuvo.common.MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connected, peers));
		statsHandler.postDelayed(linkWatch, 3000);
	}

	private boolean linkEndShown;
	/** (owner, 2026-12-13 19:21) who is linked, for «Игроки»: the other phones' names, this phone's console, how many */
	private java.util.List<String> linkPeers = new java.util.ArrayList<>();
	private int linkLocal, linkPlayers = 1;

	private final Runnable linkWatch = new Runnable() {
		@Override
		public void run() {
			if (isFinishing()) return;
			if (GlShim.linkState() == 2) {
				if (!linkEndShown) app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_net_left);
				linkEndShown = true;
				return;
			}
			statsHandler.postDelayed(this, 3000);
		}
	};

	private void stopLinkWait() {
		linkLobbyOn = false;
		java.net.ServerSocket ss = linkWait;
		if (ss != null) {
			try {
				ss.close();
			} catch (java.io.IOException ignored) {
			}
		}
		app.emuvo.common.LanGames.unregister(this, linkNsd);
		linkNsd = null;
	}

	private boolean cropWatched;

	/** the game's picture on the screen, sent to the viewer (it shows only that) */
	private void watchCrop() {
		updateCrop();
		if (cropWatched || retroView == null) return;
		cropWatched = true;
		retroView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> updateCrop());
	}

	private void updateCrop() {
		if (retroView == null || retroView.getWidth() == 0) return;
		android.util.DisplayMetrics m = new android.util.DisplayMetrics();
		getWindowManager().getDefaultDisplay().getRealMetrics(m);
		int[] at = new int[2];
		retroView.getLocationOnScreen(at);
		// the picture the core draws: the view's own content area (the view fills the screen; the
		// core's picture keeps its aspect inside it)
		android.graphics.RectF pic = pictureRect();
		float l = (at[0] + pic.left) / m.widthPixels, t = (at[1] + pic.top) / m.heightPixels;
		float rr = (at[0] + pic.right) / m.widthPixels, b = (at[1] + pic.bottom) / m.heightPixels;
		// the game's own picture as the source (Android 8+): its rectangle in the view
		StreamService.sourceRect = new android.graphics.Rect(Math.round(pic.left), Math.round(pic.top), Math.round(pic.right), Math.round(pic.bottom));
		StreamService.setCrop(Math.max(0, l), Math.max(0, t), Math.min(1, rr), Math.min(1, b));
		log(String.format(java.util.Locale.ROOT, "stream: crop %.3f %.3f %.3f %.3f", l, t, rr, b));
	}

	/** the core's picture inside the game view: its aspect, as large as fits, in the middle */
	private android.graphics.RectF pictureRect() {
		float vw = retroView.getWidth(), vh = retroView.getHeight();
		float aspect = gameAspect();
		if (aspect <= 0) return new android.graphics.RectF(0, 0, vw, vh);
		float w = vw, h = vw / aspect;
		if (h > vh) {
			h = vh;
			w = vh * aspect;
		}
		return new android.graphics.RectF((vw - w) / 2f, (vh - h) / 2f, (vw + w) / 2f, (vh + h) / 2f);
	}

	/**
	 * The picture's aspect is LibretroDroid's (inside the view, black bars around it): not known
	 * here, so the whole game view is sent and the viewer keeps the bars (0 = the whole view).
	 */
	private float gameAspect() {
		return 0;
	}

	private void showStreamPin() {
		String pin = StreamService.pin();
		if (pin == null) return;
		// (owner, 2026-12-13 19:39) the one stream window of every engine: the PIN and who watches (the player each plays,
		// or «не играет» on GBA / DS) on the left, how to join on the right
		boolean oneEach = platform == Platform.GBA || platform == Platform.NDS;
		app.emuvo.common.StreamWindow.show(this, game != null ? game.title : "", pin,
				getString(oneEach ? app.emuvo.common.R.string.mb_sw_note_watch : app.emuvo.common.R.string.mb_sw_note_play), () -> {
					java.util.List<String[]> l = new java.util.ArrayList<>();
					if (phones != null) for (String id : phones.ids()) {
						if (!id.startsWith("screen")) continue;
						String n = phones.nameOf(id);
						int s = oneEach ? -1 : slots.slotOf(PHONE + id);
						l.add(new String[]{n == null ? "?" : n, oneEach ? getString(app.emuvo.common.R.string.mb_sw_watch_only)
								: s >= 0 ? getString(app.emuvo.common.R.string.mb_sw_plays, s + 1) : getString(app.emuvo.common.R.string.mb_sw_watch),
								s >= 0 ? "1" : "0"});
					}
					return l;
				}, () -> {
					StreamService.stop(this);
					if (playersDialog != null) playersDialog.refresh();
				});
		log("stream: pin " + pin);
	}

	/**
	 * QR code and address for phones on the same Wi-Fi or hotspot (owner, 2026-12-11 21:41/21:48, players-full.html):
	 * the code moderate on the left with the address under it, three short steps on the right, the room's state, the
	 * question toggle and «Закрыть комнату» / «Готово» — nothing cut off. No Wi-Fi: a plain warning instead.
	 */
	private void showPhoneQr() {
		if (!startPhones()) {
			app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_phone_failed);
			return;
		}
		if (phones.url() != null) {
			// FEATURE-68: the room — its name, how long the invitation lets new phones in
			phones.renewInvite();
			phones.setRoomName(game.title);
		}
		// (owner, 2026-12-14 00:19) the one «Телефон как геймпад» window of every console
		app.emuvo.common.PhonePadWindow.show(this, game.title, new app.emuvo.common.PhonePadWindow.Source() {
			@Override
			public String url() {
				return phones != null ? phones.url() : null;
			}

			@Override
			public int willBe() {
				return phoneTarget >= 0 && slots != null && phoneTarget < slots.players() ? phoneTarget : -1;
			}

			@Override
			public java.util.List<String[]> connected() {
				java.util.List<String[]> l = new java.util.ArrayList<>();
				if (phones == null || slots == null) return l;
				for (String id : phones.ids()) {
					if (id.startsWith("screen")) continue;
					int at = slots.slotOf(PHONE + id);
					if (at >= 0) l.add(new String[]{phones.nameOf(id), String.valueOf(at)});
				}
				return l;
			}
		}, () -> {
			if (playersDialog != null) playersDialog.refresh();
		});
		log("phone qr " + phones.url());
	}


	// ------------------------------------------------------------------ Player 1–4 screen

	private PlayersDialog playersDialog;

	/** @param back the pause menu again when the window closes (null: nothing) */
	/** the place chosen in «Игроки» for the next phone gamepad (-1: the next free one) */
	private volatile int phoneTarget = -1;

	private void showPlayers(Runnable back) {
		playersDialog = new PlayersDialog();
		playersDialog.setOnDismissListener(d -> {
			playersDialog = null;
			if (back != null) back.run();
		});
		playersDialog.show();
	}

	private String nameOfKey(String key) {
		if (key.startsWith(PHONE)) {
			String n = phones != null ? phones.nameOf(key.substring(PHONE.length())) : null;
			return n != null ? getString(R.string.mb_phone_name, n) : null;
		}
		for (InputDevice d : GamepadBindings.connected()) if (slotKey(d).equals(key)) return d.getName();
		return null;
	}

	/**
	 * Player 1–4: who plays where, connection state, change or swap places, number of players for
	 * this game, and a button test (pressing a button lights up its player's line).
	 */
	private final class PlayersDialog extends androidx.appcompat.app.AppCompatDialog {
		private final android.widget.LinearLayout rows;
		private final android.widget.TextView[] lines = new android.widget.TextView[PlayerSlots.MAX];
		private final String[] tested = new String[PlayerSlots.MAX];
		/** the player chosen on the left; the right side shows what it can play with (owner, 2026-12-12 00:47) */
		private int sel = -1;
		/** a place waiting for the press of a gamepad (owner, 2026-12-13 18:56: «Нажмите любую кнопку на геймпаде»), -1: none */
		private int padTarget = -1;

		PlayersDialog() {
			super(RetroGameActivity.this);
			rows = new android.widget.LinearLayout(getContext());
			rows.setOrientation(android.widget.LinearLayout.VERTICAL);
			android.widget.ScrollView sv = app.emuvo.common.PauseMenu.familyScroll(getContext(), rows);
			// the pause menu's look (owner, 2026-11-29); «✕» closes it (owner's brief «Реорганизация меню «Игроки»», 2026-12-11)
			// (owner, 2026-12-11 21:48, players-full.html: two columns, wider than the menus)
			// (FP09 №8, owner 2026-12-14 «Енгіз») the family's one size per orientation, the premium header
			app.emuvo.common.PauseMenu.dressFamily(this, getString(R.string.mb_players_title), game != null ? game.title : null, sv, false, null);
			// the columns side by side in landscape, one under the other in portrait: built again on a turn
			app.emuvo.common.PauseMenu.onTurn(rows, this::refresh);
			refresh();
		}

		/** back from a window opened here (a choice, the gamepads' search, the QR code…): the states again */
		@Override
		public void onWindowFocusChanged(boolean hasFocus) {
			super.onWindowFocusChanged(hasFocus);
			if (hasFocus) refresh();
		}


		/**
		 * (owner, 2026-12-13: the approved prototype emuvo-retro-players) two columns: on the left «Кто играет · N» —
		 * a row for each who plays (where from: on-screen buttons, a gamepad, a phone gamepad, the stream, a phone of
		 * «Сетевая игра»), a dashed «Свободное место» while there is room, «Смотрят без места» past it; on the right the
		 * ways in one column (icon, name, one line green while it works, «›») and «Игроков в этой игре». GBA / DS (one
		 * player per console): the consoles' link, the stream, a gamepad. In portrait one under the other.
		 */
		void refresh() {
			View focused = getCurrentFocus();
			Object focusTag = focused != null ? focused.getTag() : null;
			rows.removeAllViews();
			android.content.Context c = getContext();
			boolean link = platform == Platform.GBA || platform == Platform.NDS;
			// (owner, 2026-12-13 18:56 «Енгіз»: the mockup «Игроки»: PS1, SNES, Mega Drive, NES и др.) every place a row: tap
			// one, then choose on the right how it is played; who has no place waits
			boolean placesMode = !link;
			if (link) {
				refreshLink(c, focusTag);
				return;
			}
			int places = Math.max(1, slots.players());
			if (sel >= places) {
				sel = -1;
				padTarget = -1;
			}
			java.util.List<InputDevice> pads = GamepadBindings.connected();
			android.widget.LinearLayout left = app.emuvo.common.PlayersUi.column(c);
			android.widget.LinearLayout list = app.emuvo.common.PlayersUi.column(c);
			int playing = 0, padsIn = 0, phonesIn = 0, watching = 0, firstFree = -1;
			// (owner, 2026-12-13 21:48) another phone of a network game shows the same list as the game phone: its own
			// player at its number («вы»), the game phone's and the others' players as «… · сетевая игра»
			NetplaySession clientNet = clientNet();
			int clientPlaces = clientNet != null && clientNet.rosterPlaces() > 0 ? clientNet.rosterPlaces() : places;
			for (int i = 0; clientNet != null && i < clientPlaces; i++) {
				boolean own = i == clientNet.myPort();
				String k0 = own ? slots.occupant(0) : null;
				String v;
				if (!own) v = netLineOf(i);
				else if (k0 == null) v = getString(app.emuvo.common.R.string.mb_pw_touch);
				else {
					String nm = nameOfKey(k0);
					v = nm != null ? getString(app.emuvo.common.R.string.mb_pw_src_pad, nm) : getString(R.string.mb_players_disconnected);
				}
				if (v == null) {
					View fr = app.emuvo.common.PlayersUi.playerRow(c, 0, String.valueOf(i + 1), getString(R.string.mb_players_player, i + 1),
							getString(app.emuvo.common.R.string.mb_pw_free_slot), false, true);
					list.addView(fr);
					continue;
				}
				String title = getString(R.string.mb_players_player, i + 1) + (own ? " · " + getString(app.emuvo.common.R.string.mb_tg_you) : "");
				View r = app.emuvo.common.PlayersUi.playerRow(c, i + 1, String.valueOf(i + 1), title, v, !own || k0 != null, false);
				r.setTag("mb_player_" + (i + 1));
				placeRow(r, i);
				list.addView(r);
				playing++;
			}
			for (int i = 0; clientNet == null && i < places; i++) {
				String key = slots.occupant(i);
				if (key == null && i > 0) {
					if (firstFree < 0) firstFree = i;
					if (placesMode) {
						View fr = app.emuvo.common.PlayersUi.playerRow(c, 0, String.valueOf(i + 1), getString(R.string.mb_players_player, i + 1),
								getString(app.emuvo.common.R.string.mb_pw_free_slot), false, true);
						placeRow(fr, i);
						fr.setTag("mb_player_" + (i + 1));
						list.addView(fr);
					}
					continue;
				}
				String value;
				boolean green = key != null;
				if (key == null) {
					value = getString(app.emuvo.common.R.string.mb_pw_touch);
				} else if (key.startsWith(NET_SLOT)) {
					value = netPlayerLine(key);
				} else if (key.startsWith(PHONE)) {
					String id = key.substring(PHONE.length());
					String n = phones != null ? phones.nameOf(id) : null;
					if (n == null) n = getString(R.string.mb_players_disconnected);
					boolean screen = id.startsWith("screen");
					if (screen) watching++;
					else phonesIn++;
					value = getString(screen ? app.emuvo.common.R.string.mb_pw_src_stream : app.emuvo.common.R.string.mb_pw_src_phone, n);
				} else {
					String n = nameOfKey(key);
					if (n != null) padsIn++;
					value = n != null ? getString(app.emuvo.common.R.string.mb_pw_src_pad, n) : getString(R.string.mb_players_disconnected);
					green = n != null;
				}
				if (tested[i] != null) value = getString(R.string.mb_players_pressed, tested[i]);
				final String line = value;
				String title = i == 0 ? getString(app.emuvo.common.R.string.mb_pw_you) : getString(R.string.mb_players_player, i + 1);
				View r = app.emuvo.common.PlayersUi.playerRow(c, i + 1, String.valueOf(i + 1), title, line, green, false);
				r.setTag("mb_player_" + (i + 1));
				int slot = i;
				if (placesMode) {
					// (owner, 2026-12-13 21:48) a phone playing by the network too: tap it, the right says how it plays
					placeRow(r, i);
				} else if (i > 0 && key != null && !key.startsWith(NET_SLOT)) {
					// a tap on another player's row: its place freed (the device plays nowhere until it is given one)
					r.setClickable(true);
					r.setFocusable(true);
					r.setOnClickListener(v -> app.emuvo.common.PauseMenu.choice(RetroGameActivity.this, title, line,
							new CharSequence[]{getString(R.string.mb_players_free)}, -1, w -> {
								releasePort(slot);
								slots.clear(slot);
								tellPhones();
								refresh();
							}, null));
				}
				list.addView(r);
				playing++;
			}
			// the phones watching (the stream) or phone gamepads with no place: past the game's players
			int connectedPhones = phones != null ? phones.phones() : 0;
			java.util.LinkedHashMap<String, String> waiting = new java.util.LinkedHashMap<>();
			if (placesMode) {
				for (InputDevice d : pads) if (slots.slotOf(slotKey(d)) < 0) waiting.put(slotKey(d), d.getName());
				if (phones != null) for (String id : phones.ids()) {
					if (slots.slotOf(PHONE + id) < 0) waiting.put(PHONE + id, getString(R.string.mb_phone_name, String.valueOf(phones.nameOf(id))));
				}
			}
			int over = placesMode ? 0 : Math.max(0, connectedPhones - watching - phonesIn);
			int free = places - playing;
			if (free > 0 && !placesMode) {
				View fr = app.emuvo.common.PlayersUi.playerRow(c, 0, "+", getString(app.emuvo.common.R.string.mb_pw_free),
						getString(app.emuvo.common.R.string.mb_pw_free_n, free, places), false, true);
				fr.setTag("mb_players_free_place");
				list.addView(fr);
			}
			if (!waiting.isEmpty()) {
				android.widget.TextView wh = app.emuvo.common.PlayersUi.heading(c, getString(app.emuvo.common.R.string.mb_pw_waiting, waiting.size()));
				wh.setPadding(wh.getPaddingLeft(), SettingsRows.dp(c, 10), wh.getPaddingRight(), wh.getPaddingBottom());
				list.addView(wh);
				for (java.util.Map.Entry<String, String> w : waiting.entrySet()) {
					list.addView(app.emuvo.common.PlayersUi.playerRow(c, 0, "⏳", w.getValue() != null ? w.getValue() : "?",
							getString(app.emuvo.common.R.string.mb_pw_waits, places), false, true));
				}
			}
			if (over > 0) {
				list.addView(app.emuvo.common.PlayersUi.playerRow(c, 0, "👁", getString(app.emuvo.common.R.string.mb_pw_over, over),
						link ? getString(R.string.mb_rp_one_each, platform.shortTitle()) : getString(app.emuvo.common.R.string.mb_pw_over_n, places), false, true));
			}
			if (placesMode) {
				// «Кто играет · N из M» with − / + / Авто beside it (one height with the right column's heading)
				android.widget.LinearLayout hr = new android.widget.LinearLayout(c);
				hr.setOrientation(android.widget.LinearLayout.HORIZONTAL);
				hr.setGravity(Gravity.CENTER_VERTICAL);
				android.widget.TextView who = app.emuvo.common.PlayersUi.heading(c, getString(app.emuvo.common.R.string.mb_pw_who_of, playing, places));
				who.setPadding(SettingsRows.dp(c, 2), 0, SettingsRows.dp(c, 2), 0);
				hr.addView(who, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
				int max = PlayerSlots.platformMax(platform);
				hr.addView(app.emuvo.common.PlayersUi.smallButton(c, "−", places > 1, false, () -> setCount(places - 1)));
				android.widget.TextView num = app.emuvo.common.PlayersUi.label(c, app.emuvo.common.LocaleText.integer(c, places), 15, true);
				num.setGravity(Gravity.CENTER);
				android.widget.LinearLayout.LayoutParams nlp = new android.widget.LinearLayout.LayoutParams(SettingsRows.dp(c, 22), ViewGroup.LayoutParams.WRAP_CONTENT);
				nlp.setMarginStart(SettingsRows.dp(c, 6));
				nlp.setMarginEnd(SettingsRows.dp(c, 6));
				hr.addView(num, nlp);
				hr.addView(app.emuvo.common.PlayersUi.smallButton(c, "+", places < max, false, () -> setCount(places + 1)));
				android.widget.LinearLayout.LayoutParams alp = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
				alp.setMarginStart(SettingsRows.dp(c, 6));
				hr.addView(app.emuvo.common.PlayersUi.smallButton(c, getString(app.emuvo.common.R.string.mb_pw_auto), true, settings.players <= 0,
						this::setAuto), alp);
				app.emuvo.common.PlayersUi.markHeading(hr);
				left.addView(hr, app.emuvo.common.PlayersUi.headingParams(c));
			} else {
				left.addView(app.emuvo.common.PlayersUi.columnHeading(c, getString(app.emuvo.common.R.string.mb_pw_who, playing)));
			}
			left.addView(list);
			if (placesMode) {
				// where the number of places comes from, and the console's adapter (Multitap…) on or not needed
				boolean listed = (platform == Platform.MEGADRIVE || platform == Platform.SNES) && listedPlayers > 2;
				String src = settings.players > 0 ? getString(app.emuvo.common.R.string.mb_pw_src_chosen, places, autoPlaces())
						: getString(listed ? app.emuvo.common.R.string.mb_pw_src_list : R.string.mb_rp_src_auto, places);
				android.widget.TextView st = app.emuvo.common.PlayersUi.label(c, src + " · " + adapterLine(places), 12, false);
				st.setPadding(SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), 0);
				left.addView(st);
			}

			android.widget.LinearLayout right = app.emuvo.common.PlayersUi.column(c);
			String rightTitle = sel < 0 || !placesMode ? getString(app.emuvo.common.R.string.mb_pw_ways)
					: sel == 0 ? getString(app.emuvo.common.R.string.mb_pw_slot_one) : getString(app.emuvo.common.R.string.mb_pw_slot_how, sel + 1);
			right.addView(app.emuvo.common.PlayersUi.columnHeading(c, rightTitle));
			int target = firstFree >= 0 ? firstFree : link ? 0 : Math.min(1, places - 1);
			if (link) {
				fillLinkWays(c, right, padsIn, connectedPhones);
			} else if (sel >= 0) {
				fillPlace(c, right, sel, waiting);
			} else {
				int t = target;
				View pr = app.emuvo.common.PlayersUi.wayRow(c, "🎮", getString(app.emuvo.common.R.string.mb_pad_pair),
						padsIn > 0 ? getString(app.emuvo.common.R.string.mb_pw_pads_n, padsIn) : getString(app.emuvo.common.R.string.mb_pl2_pad_note),
						padsIn > 0, () -> app.emuvo.common.GamepadPair.show(RetroGameActivity.this));
				pr.setTag("mb_players_pad_pair");
				right.addView(pr);
				View ph = app.emuvo.common.PlayersUi.wayRow(c, "📱", getString(app.emuvo.common.R.string.mb_pl_phone),
						phonesIn > 0 ? getString(app.emuvo.common.R.string.mb_pw_pads_n, phonesIn) : getString(R.string.mb_rp_phone_note),
						phonesIn > 0, () -> phoneFor(Math.max(1, t)));
				ph.setTag("mb_phone_connect");
				right.addView(ph);
				String pin = StreamService.pin();
				View sr = app.emuvo.common.PlayersUi.wayRow(c, "📺", getString(app.emuvo.common.R.string.mb_stream_corner),
						watching > 0 ? getString(R.string.mb_rp_watching, watching) : getString(R.string.mb_rp_stream_note),
						pin != null, RetroGameActivity.this::streamRow);
				sr.setTag("mb_stream");
				right.addView(sr);
				boolean netOn = net != null && net.connected();
				View nr = app.emuvo.common.PlayersUi.wayRow(c, "🌐", getString(app.emuvo.common.R.string.mb_net_corner),
						netOn ? getString(R.string.mb_rp_net_on, net.peers() + 1)
								: net != null ? netState() : getString(R.string.mb_rp_net_off, Math.min(NetplaySession.MAX_PHONES, places)),
						netOn, () -> {
							grow(Math.max(1, t));
							chooseNet();
						});
				nr.setTag("mb_net");
				right.addView(nr);
				// (FP09 №8) the hint only in portrait: in landscape the ways fit without it
				if (!app.emuvo.common.PlayersUi.land(c)) {
					android.widget.TextView hint = app.emuvo.common.PlayersUi.label(c, getString(app.emuvo.common.R.string.mb_pw_pick_hint), 12, false);
					hint.setPadding(SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), 0);
					right.addView(hint);
				}
			}
			rows.addView(app.emuvo.common.PlayersUi.columns(c, left, right, 0.5f));
			// the focus where it was (a gamepad's place in the window)
			if (focusTag != null) {
				View again = rows.findViewWithTag(focusTag);
				if (again != null) again.requestFocus();
			}
		}

		/**
		 * GBA / DS (owner, 2026-12-13 19:21 «Енгіз»: the mockup «Игроки»: GBA и DS) as the others: every console of the link
		 * a row on the left (this phone; the linked phones; a free one), tap one and the right says how it is played. One
		 * player per console: this phone's place is the on-screen buttons or a gamepad; another place only another phone
		 * by the link; the stream only watches.
		 */
		private void refreshLink(android.content.Context c, Object focusTag) {
			int max = linkConsoles();
			boolean on = GlShim.linkState() == 1;
			int players = on ? Math.max(2, linkPlayers) : 1, local = on ? linkLocal : 0;
			int shown = platform == Platform.GBA ? max : Math.min(max, players + 1);
			if (sel >= shown) {
				sel = -1;
				padTarget = -1;
			}
			android.widget.LinearLayout left = app.emuvo.common.PlayersUi.column(c);
			android.widget.LinearLayout list = app.emuvo.common.PlayersUi.column(c);
			String mine = slots.occupant(0);
			String mineName = mine != null ? nameOfKey(mine) : null;
			int peer = 0;
			for (int i = 0; i < shown; i++) {
				View r;
				if (i == local) {
					r = app.emuvo.common.PlayersUi.playerRow(c, i + 1, String.valueOf(i + 1), getString(app.emuvo.common.R.string.mb_pw_you),
							mineName != null ? getString(app.emuvo.common.R.string.mb_pw_src_pad, mineName) : getString(app.emuvo.common.R.string.mb_pw_touch),
							mineName != null, false);
				} else if (on && i < players) {
					String n = peer < linkPeers.size() ? linkPeers.get(peer) : getString(app.emuvo.common.R.string.mb_pw_phone_n, i + 1);
					peer++;
					r = app.emuvo.common.PlayersUi.playerRow(c, i + 1, String.valueOf(i + 1), getString(R.string.mb_players_player, i + 1),
							getString(R.string.mb_rp_link_by, n), true, false);
				} else {
					r = app.emuvo.common.PlayersUi.playerRow(c, 0, String.valueOf(i + 1), getString(R.string.mb_players_player, i + 1),
							getString(app.emuvo.common.R.string.mb_pw_free_slot), false, true);
				}
				r.setTag("mb_player_" + (i + 1));
				placeRow(r, i);
				list.addView(r);
			}
			left.addView(app.emuvo.common.PlayersUi.columnHeading(c, getString(app.emuvo.common.R.string.mb_pw_who_of, players, max)));
			left.addView(list);
			android.widget.TextView st = app.emuvo.common.PlayersUi.label(c, getString(R.string.mb_rp_link_places, max), 12, false);
			st.setPadding(SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), SettingsRows.dp(c, 4), 0);
			left.addView(st);
			android.widget.LinearLayout right = app.emuvo.common.PlayersUi.column(c);
			String title = sel < 0 ? getString(app.emuvo.common.R.string.mb_pw_ways)
					: sel == local ? app.emuvo.common.LocaleNumbers.replaceFirstOne(getString(app.emuvo.common.R.string.mb_pw_slot_one), local + 1,
							app.emuvo.common.LocaleText.locale(c)) // REPAIR-07: the «1» may be a translation's own «١»
					: getString(app.emuvo.common.R.string.mb_pw_slot_how, sel + 1);
			right.addView(app.emuvo.common.PlayersUi.columnHeading(c, title));
			String linkName = getString(platform == Platform.GBA ? R.string.mb_rp_link_gba : R.string.mb_rp_link_nds);
			String linkIcon = platform == Platform.GBA ? "\uD83D\uDD17" : "\uD83D\uDCF6";
			if (sel < 0) {
				fillLinkWays(c, right, mineName != null ? 1 : 0, phones != null ? phones.phones() : 0);
			} else if (sel == local) {
				if (padTarget == 0) {
					fillPlace(c, right, 0, new java.util.LinkedHashMap<>());
				} else {
					right.addView(app.emuvo.common.PlayersUi.wayRow(c, "✋", getString(app.emuvo.common.R.string.mb_pw_touch_way),
							getString(app.emuvo.common.R.string.mb_pw_touch_note), mine == null, () -> {
								if (mine != null) {
									releasePort(0);
									slots.clear(0);
								}
								refresh();
							}));
					right.addView(app.emuvo.common.PlayersUi.wayRow(c, "\uD83C\uDFAE", getString(app.emuvo.common.R.string.mb_pw_pad_way),
							getString(app.emuvo.common.R.string.mb_pw_pad_note), mine != null, () -> {
								padTarget = 0;
								refresh();
							}));
				}
			} else if (on && sel < players) {
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, linkIcon, linkName, getString(R.string.mb_rp_link_peer_note), true, RetroGameActivity.this::linkWindow));
				android.widget.TextView n = app.emuvo.common.PlayersUi.label(c, getString(R.string.mb_rp_link_one), 11.5f, false);
				n.setAlpha(0.75f);
				n.setPadding(SettingsRows.dp(c, 2), SettingsRows.dp(c, 8), SettingsRows.dp(c, 2), 0);
				right.addView(n);
			} else {
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, linkIcon, linkName, getString(R.string.mb_rp_link_next), false,
						RetroGameActivity.this::linkWindow));
				android.widget.TextView n = app.emuvo.common.PlayersUi.label(c, getString(R.string.mb_rp_link_one), 11.5f, false);
				n.setAlpha(0.75f);
				n.setPadding(SettingsRows.dp(c, 2), SettingsRows.dp(c, 8), SettingsRows.dp(c, 2), 0);
				right.addView(n);
			}
			rows.addView(app.emuvo.common.PlayersUi.columns(c, left, right, 0.5f));
			if (focusTag != null) {
				View again = rows.findViewWithTag(focusTag);
				if (again != null) again.requestFocus();
			}
		}

		/** GBA / DS with no place chosen: a gamepad for this phone's player, the link */
		private void fillLinkWays(android.content.Context c, android.widget.LinearLayout right, int padsIn, int connectedPhones) {
			int state = GlShim.linkState();
			boolean on = state == 1;
			boolean gbaRestart = state < 0 && platform == Platform.GBA
					&& app.emuvo.common.CoreLocator.find(RetroGameActivity.this, "libgpsp_libretro_android.so") != null;
			View pr = app.emuvo.common.PlayersUi.wayRow(c, "\uD83C\uDFAE", getString(app.emuvo.common.R.string.mb_pad_pair),
					padsIn > 0 ? getString(app.emuvo.common.R.string.mb_pw_pads_n, padsIn) : getString(app.emuvo.common.R.string.mb_pl2_pad_note),
					padsIn > 0, () -> app.emuvo.common.GamepadPair.show(RetroGameActivity.this));
			pr.setTag("mb_players_pad_pair");
			right.addView(pr);
			// (owner, 2026-12-13 19:57) no stream on GBA / DS: each plays on his own phone, linked
			if (state >= 0 || gbaRestart) {
				View lr = app.emuvo.common.PlayersUi.wayRow(c, platform == Platform.GBA ? "\uD83D\uDD17" : "\uD83D\uDCF6",
						getString(platform == Platform.GBA ? R.string.mb_rp_link_gba : R.string.mb_rp_link_nds),
						on ? getString(R.string.mb_rp_link_on) : getString(R.string.mb_rp_link_off, linkConsoles()), on, RetroGameActivity.this::linkWindow);
				lr.setTag("mb_link");
				right.addView(lr);
			}
			android.widget.TextView hint = app.emuvo.common.PlayersUi.label(c, getString(app.emuvo.common.R.string.mb_pw_pick_hint), 11.5f, false);
			hint.setAlpha(0.75f);
			hint.setPadding(SettingsRows.dp(c, 2), SettingsRows.dp(c, 4), SettingsRows.dp(c, 2), 0);
			right.addView(hint);
		}

		/** a place's row: tap it to choose it (again: let go); the chosen one framed */
		private void placeRow(View row, int slot) {
			app.emuvo.common.PlayersUi.tappable(row, () -> {
				sel = sel == slot ? -1 : slot;
				padTarget = -1;
				phoneTarget = -1;
				refresh();
			}, false);
			if (sel == slot) app.emuvo.common.PlayersUi.markChosen(row);
		}

		/** «Авто»: the number of places from the games list (or the console's own), as before the player chose one */
		private void setAuto() {
			int before = slots.players();
			settings.players = 0;
			settings.save(game.settingsFile(RetroGameActivity.this));
			int now = effectivePlayers();
			slots.setPlayers(now);
			connectPads();
			refresh();
			if ((platform == Platform.PSX || platform == Platform.SNES) && tapMode(before) != tapMode(now)) askRestart();
		}

		/** the number «Авто» gives (the games list's, or the console's without a choice) */
		private int autoPlaces() {
			int keep = settings.players;
			settings.players = 0;
			int n = effectivePlayers();
			settings.players = keep;
			return n;
		}

		/**
		 * The right column for the chosen place: on-screen buttons (player 1), a gamepad (the next pressed takes it), a phone
		 * gamepad (a phone with no place, else the QR code; the next phone takes it), the stream, «Сетевая игра»; a taken
		 * place gives itself to one waiting or is set free.
		 */
		/**
		 * The right side for place {@code slot}: a player on another phone (the network game) — it plays there, its
		 * line and «Сетевая игра»; this phone's own player — how it is played here (on another phone of a network game
		 * its own player is its first place here, whatever its number in the game).
		 */
		private void fillPlace(android.content.Context c, android.widget.LinearLayout right, int slot, java.util.Map<String, String> waiting) {
			String key = slots.occupant(slot);
			NetplaySession cn = clientNet();
			if ((cn == null && key != null && key.startsWith(NET_SLOT)) || (cn != null && slot != cn.myPort())) {
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "🌐", getString(app.emuvo.common.R.string.mb_net_corner),
						netLineOf(slot), true, RetroGameActivity.this::chooseNet));
				android.widget.TextView n = app.emuvo.common.PlayersUi.label(c, getString(R.string.mb_rp_link_peer_note), 11.5f, false);
				n.setAlpha(0.75f);
				n.setPadding(SettingsRows.dp(c, 2), SettingsRows.dp(c, 8), SettingsRows.dp(c, 2), 0);
				right.addView(n);
				// (owner, 2026-12-13 21:57) the game phone moves another phone's player to another place (who is
				// there gets this one); player 1 stays this game phone's
				if (cn == null) {
					NetplaySession sn = net;
					int phone = sn != null ? sn.ownerOf(slot) : 0;
					if (phone > 0 && slots.players() > 2) {
						android.widget.TextView mh = app.emuvo.common.PlayersUi.heading(c, getString(app.emuvo.common.R.string.mb_rp_move_head));
						mh.setPadding(mh.getPaddingLeft(), SettingsRows.dp(c, 10), mh.getPaddingRight(), mh.getPaddingBottom());
						right.addView(mh);
						for (int to = 1; to < slots.players(); to++) {
							if (to == slot) continue;
							int dest = to;
							String who = slots.occupant(to);
							String line = who == null ? getString(app.emuvo.common.R.string.mb_pw_free_slot)
									: who.startsWith(NET_SLOT) ? netLineOf(to) : nameOfKey(who) != null ? nameOfKey(who) : getString(app.emuvo.common.R.string.mb_pw_touch);
							right.addView(app.emuvo.common.PlayersUi.wayRow(c, "⇄", getString(R.string.mb_players_player, to + 1),
									line == null ? "" : line, false, () -> moveNet(slot, dest)));
						}
					}
				}
				return;
			}
			fillLocal(c, right, cn != null ? 0 : slot, waiting);
		}

		private void fillLocal(android.content.Context c, android.widget.LinearLayout right, int slot, java.util.Map<String, String> waiting) {
			if (padTarget == slot) {
				android.widget.LinearLayout box = app.emuvo.common.PlayersUi.card(c, null);
				box.setOrientation(android.widget.LinearLayout.VERTICAL);
				box.setGravity(Gravity.CENTER_HORIZONTAL);
				int p = SettingsRows.dp(c, 14);
				box.setPadding(p, p, p, SettingsRows.dp(c, 12));
				android.widget.TextView ic = app.emuvo.common.PlayersUi.label(c, "🎮", 24, false);
				ic.setGravity(Gravity.CENTER);
				box.addView(ic);
				android.widget.TextView t = app.emuvo.common.PlayersUi.label(c, getString(app.emuvo.common.R.string.mb_pw_press_any), 14.5f, true);
				t.setGravity(Gravity.CENTER);
				box.addView(t);
				android.widget.TextView t2 = app.emuvo.common.PlayersUi.label(c, getString(app.emuvo.common.R.string.mb_pw_will_be, slot + 1), 12, false);
				t2.setGravity(Gravity.CENTER);
				t2.setPadding(0, SettingsRows.dp(c, 4), 0, SettingsRows.dp(c, 10));
				box.addView(t2);
				box.addView(app.emuvo.common.PlayersUi.button(c, getString(app.emuvo.common.R.string.mb_pw_cancel), false, () -> {
					padTarget = -1;
					refresh();
				}));
				right.addView(box);
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "＋", getString(app.emuvo.common.R.string.mb_pw_new_pad),
						getString(app.emuvo.common.R.string.mb_pw_new_pad_note), false, () -> app.emuvo.common.GamepadPair.show(RetroGameActivity.this)));
				return;
			}
			String mine = slots.occupant(slot);
			if (slot == 0) {
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "✋", getString(app.emuvo.common.R.string.mb_pw_touch_way),
						getString(app.emuvo.common.R.string.mb_pw_touch_note), mine == null, () -> {
							// player 1 the on-screen buttons only: who played it takes the next free place (else waits)
							if (mine != null) {
								int to = -1;
								for (int i = 1; i < slots.players(); i++) if (slots.occupant(i) == null) {
									to = i;
									break;
								}
								releasePort(0);
								if (to >= 0) slots.assign(mine, to);
								else slots.clear(0);
								tellPhones();
							}
							refresh();
						}));
			}
			right.addView(app.emuvo.common.PlayersUi.wayRow(c, "🎮", getString(app.emuvo.common.R.string.mb_pw_pad_way),
					getString(app.emuvo.common.R.string.mb_pw_pad_note), false, () -> {
						padTarget = slot;
						refresh();
					}));
			right.addView(app.emuvo.common.PlayersUi.wayRow(c, "📱", getString(app.emuvo.common.R.string.mb_pl_phone),
					getString(app.emuvo.common.R.string.mb_pw_phone_note), false, () -> {
						phoneTarget = slot;
						phoneFor(slot);
					}));
			if (slot > 0) {
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "📺", getString(app.emuvo.common.R.string.mb_stream_corner),
						getString(R.string.mb_rp_stream_note), false, RetroGameActivity.this::streamRow));
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "🌐", getString(app.emuvo.common.R.string.mb_net_corner),
						getString(app.emuvo.common.R.string.mb_pw_net_note), false, () -> {
							grow(slot);
							chooseNet();
						}));
			}
			if (slot > 0 && mine != null && !mine.startsWith(NET_SLOT)) {
				String now = nameOfKey(mine);
				if (!waiting.isEmpty()) {
					android.widget.TextView gh = app.emuvo.common.PlayersUi.heading(c, getString(app.emuvo.common.R.string.mb_pw_give_head));
					gh.setPadding(gh.getPaddingLeft(), SettingsRows.dp(c, 10), gh.getPaddingRight(), gh.getPaddingBottom());
					right.addView(gh);
					for (java.util.Map.Entry<String, String> w : waiting.entrySet()) {
						String k = w.getKey();
						right.addView(app.emuvo.common.PlayersUi.wayRow(c, "⏳", w.getValue() != null ? w.getValue() : "?",
								getString(app.emuvo.common.R.string.mb_pw_give_row, slot + 1, now != null ? now : "?"), false,
								() -> give(slot, k, w.getValue())));
					}
				}
				right.addView(app.emuvo.common.PlayersUi.wayRow(c, "✕", getString(app.emuvo.common.R.string.mb_pw_free_place),
						getString(app.emuvo.common.R.string.mb_pw_free_note), false, () -> {
							releasePort(slot);
							slots.clear(slot);
							tellPhones();
							refresh();
						}));
			}
		}

		/** the game phone: another phone's player from place {@code from} to place {@code to} (who is there swaps) */
		private void moveNet(int from, int to) {
			NetplaySession n = net;
			if (n == null || !n.isServer()) return;
			int phone = n.ownerOf(from);
			if (phone <= 0) return;
			String there = slots.occupant(to);
			releasePort(from);
			releasePort(to);
			if (there == null || !there.startsWith(NET_SLOT)) {
				// a player of this phone (or nobody) there: it takes the place the other phone leaves
				slots.disconnect(NET_SLOT + from);
				if (there != null) slots.assign(there, from);
				slots.assign(NET_SLOT + to, to);
			}
			// (two phones' players: the places stay theirs by number, only who is where changes)
			n.movePhone(phone, to);
			sel = to;
			tellPhones();
			refresh();
		}

		/** the network game when this phone is another phone (not the game phone), else null */
		private NetplaySession clientNet() {
			NetplaySession n = net;
			return n != null && n.connected() && !n.isServer() ? n : null;
		}

		/**
		 * Place {@code port} played on another phone: «name · сетевая игра» (the game phone by its name, the others as
		 * «Телефон N»); null when nobody plays it (another phone does not know of the phones it does not talk to).
		 */
		private String netLineOf(int port) {
			NetplaySession n = net;
			if (n == null) return null;
			if (n.isServer()) {
				String key = slots.occupant(port);
				return key != null && key.startsWith(NET_SLOT) ? netPlayerLine(key) : null;
			}
			int owner = n.rosterOwner(port);
			if (owner >= 0) {
				// the game phone's list: who plays this place
				if (owner == 255) return null;
				String rn = n.rosterName(owner);
				if (rn == null || rn.isEmpty()) rn = getString(app.emuvo.common.R.string.mb_pw_phone_n, owner + 1);
				return getString(app.emuvo.common.R.string.mb_pw_src_net, rn);
			}
			owner = n.ownerOf(port);
			if (owner != 0 && owner != port) return null;
			String name = owner == 0 ? n.phoneName(0) : null;
			if (name == null || name.isEmpty()) {
				if (owner != 0) return null;
				name = getString(app.emuvo.common.R.string.mb_pw_phone_n, 1);
			}
			return getString(app.emuvo.common.R.string.mb_pw_src_net, name);
		}

		/** a player of «Сетевая игра» on this game phone: the phone it plays on (its first player, or another one there) */
		private String netPlayerLine(String key) {
			int port;
			try {
				port = Integer.parseInt(key.substring(NET_SLOT.length()));
			} catch (NumberFormatException e) {
				port = -1;
			}
			NetplaySession n = net;
			int owner = n != null ? n.ownerOf(port) : port;
			String name = n != null ? n.phoneName(owner) : null;
			if (name == null || name.isEmpty()) name = getString(app.emuvo.common.R.string.mb_pw_phone_n, owner + 1);
			return owner == port ? getString(app.emuvo.common.R.string.mb_pw_src_net, name) : getString(R.string.mb_rp_more, name);
		}

		/** «Игроков в этой игре»: the console's adapter, on for this number or not needed */
		private String adapterLine(int players) {
			String tap;
			switch (platform) {
				case PSX:
					tap = players > 5 ? getString(R.string.mb_rp_tap_two, "Multitap") : "Multitap";
					break;
				case SNES:
					tap = "Super Multitap";
					break;
				case MEGADRIVE:
				case SEGACD:
					tap = players > 4 ? getString(R.string.mb_rp_tap_two, "Team Player") : "Team Player";
					break;
				default:
					return getString(R.string.mb_rp_auto);
			}
			return players > 2 ? getString(R.string.mb_rp_tap_on, tap) : getString(R.string.mb_rp_tap_off, tap);
		}

		/** the number of players as buttons 1 … max (the chosen one lighter) */
		private View countButtons(int max) {
			android.content.Context c = getContext();
			android.widget.LinearLayout line = new android.widget.LinearLayout(c);
			line.setOrientation(android.widget.LinearLayout.HORIZONTAL);
			float density = getResources().getDisplayMetrics().density;
			for (int i = 1; i <= max; i++) {
				int n = i;
				android.widget.TextView b = new android.widget.TextView(c);
				b.setText(app.emuvo.common.LocaleText.integer(c, i));
				b.setTextSize(15);
				b.setGravity(Gravity.CENTER);
				b.setTextColor(c.getColor(app.emuvo.common.R.color.mb_g_text));
				b.setFocusable(true);
				b.setClickable(true);
				boolean on = i == slots.players();
				b.setSelected(on);
				if (on) b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
				// (owner, 2026-12-12 00:42: «1 бассаң ештеңе болмайды»): the chosen number filled blue, plainly seen
				b.setBackground(app.emuvo.common.PlatformUi.cardStates(c, 10 * density, on ? 0xFF4F7BFF : 0x14FFFFFF,
						on ? 0xFF6A90FF : 0x33FFFFFF, on ? 0xFF8FAEFF : 0x1FFFFFFF));
				if (on) b.setTextColor(0xFFFFFFFF);
				b.setTag("mb_players_count_" + i);
				b.setOnClickListener(v -> setCount(n));
				android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(0,
						SettingsRows.dp(c, 34), 1f);
				if (i > 1) lp.setMarginStart(SettingsRows.dp(c, 4));
				line.addView(b, lp);
			}
			return line;
		}
		private void chooseCount() {
			int max = PlayerSlots.platformMax(platform);
			String[] labels = new String[max];
			for (int i = 0; i < max; i++) labels[i] = app.emuvo.common.LocaleText.integer(RetroGameActivity.this, i + 1);
			app.emuvo.common.PauseMenu.choice(RetroGameActivity.this, getString(R.string.mb_players_count), null, labels, slots.players() - 1, w -> {
						int before = slots.players();
						settings.players = w + 1;
						settings.save(game.settingsFile(RetroGameActivity.this));
						slots.setPlayers(w + 1);
						connectPads();
						refresh();
						// PlayStation: the Multitap(s), SNES: the Super Multitap — set up when the game starts
						if ((platform == Platform.PSX || platform == Platform.SNES) && tapMode(before) != tapMode(w + 1)) askRestart();
					}, null);
		}
		/**
		 * The gamepad tile: none connected — the gamepads' search; one that is not this player's — it plays here at
		 * once; otherwise the connected gamepads to choose from and «Подключить геймпад».
		 */
		private void padFor(int slot, java.util.List<InputDevice> pads) {
			if (pads.isEmpty()) {
				grow(slot);
				app.emuvo.common.GamepadPair.show(RetroGameActivity.this);
				return;
			}
			String mine = slots.occupant(slot);
			if (pads.size() == 1 && !slotKey(pads.get(0)).equals(mine)) {
				give(slot, slotKey(pads.get(0)), pads.get(0).getName());
				return;
			}
			String[] items = new String[pads.size() + 1];
			for (int i = 0; i < pads.size(); i++) {
				int s = slots.slotOf(slotKey(pads.get(i)));
				items[i] = pads.get(i).getName() + (s >= 0 ? "  (" + getString(R.string.mb_players_player, s + 1) + ")" : "");
			}
			items[pads.size()] = getString(app.emuvo.common.R.string.mb_pad_pair);
			app.emuvo.common.PauseMenu.choice(RetroGameActivity.this, getString(R.string.mb_players_player, slot + 1), null, items, -1, w -> {
				if (w == pads.size()) {
					grow(slot);
					app.emuvo.common.GamepadPair.show(RetroGameActivity.this);
				} else give(slot, slotKey(pads.get(w)), pads.get(w).getName());
			}, null);
		}

		private void setCount(int count) {
			int before = slots.players();
			if (count == before) return;
			settings.players = count;
			settings.save(game.settingsFile(RetroGameActivity.this));
			slots.setPlayers(count);
			connectPads();
			refresh();
			// PlayStation: the Multitap(s), SNES: the Super Multitap — set up when the game starts
			if ((platform == Platform.PSX || platform == Platform.SNES) && tapMode(before) != tapMode(count)) askRestart();
		}


		/** the chosen player's card: a blue frame (the focus frame when a gamepad moves through the window) */
		private android.graphics.drawable.Drawable chosen(android.content.Context c) {
			int r = SettingsRows.dp(c, 14);
			android.graphics.drawable.GradientDrawable on = new android.graphics.drawable.GradientDrawable();
			on.setCornerRadius(r);
			on.setColor(0x384F7BFF);
			on.setStroke(SettingsRows.dp(c, 2), 0xFF8FAEFF);
			android.graphics.drawable.GradientDrawable focus = new android.graphics.drawable.GradientDrawable();
			focus.setCornerRadius(r);
			focus.setColor(0x384F7BFF);
			focus.setStroke(SettingsRows.dp(c, 2), c.getColor(app.emuvo.common.R.color.mb_g_focus));
			android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
			st.addState(new int[]{android.R.attr.state_focused}, focus);
			st.addState(new int[]{}, on);
			return st;
		}

		/** a place above the number of players (player 2 while one plays): the number grows to it */
		private void grow(int slot) {
			if (slot >= slots.players()) setCount(slot + 1);
		}

		/** a gamepad or a phone to this place (one that played elsewhere leaves its old place) */
		private void give(int slot, String key, String label) {
			grow(slot);
			if (slots.occupant(slot) != null) releasePort(slot);
			int from = slots.slotOf(key);
			if (from >= 0) releasePort(from);
			slots.assign(key, slot);
			log("player " + (slot + 1) + " assigned " + label);
			tellPhones();
			refresh();
		}


		/** The phone tile: a phone in the room that has no place plays here; otherwise the QR code to join one. */
		private void phoneFor(int slot) {
			if (phones != null) for (String id : phones.ids()) {
				String key = PHONE + id;
				if (slots.slotOf(key) < 0) {
					phoneTarget = -1;
					give(slot, key, nameOfKey(key));
					return;
				}
			}
			grow(slot);
			showPhoneQr();
		}

		/** Button test: a gamepad's button lights up the line of its player. */
		@Override
		public boolean dispatchKeyEvent(@androidx.annotation.NonNull KeyEvent e) {
			// (owner 2026-12-19 15:08) Player 1's gamepad leads the menus like a remote: its B closes the window;
			// B of players 2–4 still shows their number (the button test). Not while a place waits for a pad.
			if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B && GamepadBindings.isGamepadEvent(e) && padTarget < 0
					&& port(e.getDevice()) == 0) {
				if (e.getAction() == KeyEvent.ACTION_UP) {
					log("players closed by player 1 B");
					dismiss();
				}
				return true;
			}
			if (GamepadBindings.isGamepadEvent(e) && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
					&& e.getKeyCode() != KeyEvent.KEYCODE_BACK
					&& (e.getKeyCode() < KeyEvent.KEYCODE_DPAD_UP || e.getKeyCode() > KeyEvent.KEYCODE_DPAD_CENTER)) {
				// (d-pad keys still move through the list)
				if (padTarget >= 0 && e.getDevice() != null) {
					int to = padTarget;
					padTarget = -1;
					give(to, slotKey(e.getDevice()), e.getDevice().getName());
					return true;
				}
				int s = port(e.getDevice());
				if (s >= 0) {
					tested[s] = GamepadBindings.keyName(getContext(), e.getKeyCode());
					log("players test player " + (s + 1) + " " + tested[s]);
					refresh();
					return true;
				}
			}
			// (owner 2026-12-19) only Player 1's B closes the window: B of another gamepad (with or without a place) does not
			if (e.getKeyCode() == KeyEvent.KEYCODE_BUTTON_B && GamepadBindings.isGamepadEvent(e)) return true;
			return super.dispatchKeyEvent(e);
		}
	}

	// ------------------------------------------------------------------ package C+D: keyboard and mouse

	/** the game screen's views (the keyboard and the mouse are put over the game there) */
	private FrameLayout gameRoot;
	private KeyboardView keyboard;
	private MouseLayer mouseLayer;

	/** The pad's «⌨»: Emuvo's on-screen keyboard of this computer, opened or closed. */
	void toggleKeyboard() {
		if (gameRoot == null || !platform.hasKeyboard()) return;
		if (keyboard != null && keyboard.getVisibility() == View.VISIBLE) {
			keyboard.releaseAll();
			keyboard.setVisibility(View.GONE);
			log("keyboard closed");
			return;
		}
		if (keyboard == null) {
			keyboard = new KeyboardView(this, platform);
			keyboard.setOnClose(() -> keyboard.setVisibility(View.GONE));
			if (BuildConfig.DEBUG) keyboard.setSink((code, down, ch, mods) -> {
				Log.d("MBTEST", "keyboard key " + code + (down ? " down" : " up") + " mods " + mods);
				GlShim.key(code, down, ch, mods);
			});
			gameRoot.addView(keyboard);
		}
		android.util.DisplayMetrics m = getResources().getDisplayMetrics();
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				keyboard.heightFor(m.widthPixels, m.heightPixels), Gravity.BOTTOM);
		keyboard.setLayoutParams(lp);
		keyboard.setVisibility(View.VISIBLE);
		keyboard.bringToFront();
		log("keyboard open");
	}

	/** The pad's «MOUSE»: the game picture as a touchpad (MouseLayer), on or off. */
	void toggleMouse() {
		if (gameRoot == null || !platform.hasMouse()) return;
		if (mouseLayer != null && mouseLayer.getVisibility() == View.VISIBLE) {
			mouseLayer.releaseAll();
			mouseLayer.setVisibility(View.GONE);
			log("mouse off");
			return;
		}
		if (mouseLayer == null) {
			mouseLayer = new MouseLayer(this, app.emuvo.common.Prefs.of(this));
			if (BuildConfig.DEBUG) mouseLayer.setSink((dx, dy, b) -> {
				Log.d("MBTEST", "mouse " + dx + "," + dy + " buttons " + b);
				GlShim.mouse(dx, dy, b);
			});
			// under the pad (its buttons stay usable), over the picture
			gameRoot.addView(mouseLayer, gameRoot.indexOfChild(gamepad), new FrameLayout.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		}
		mouseLayer.setVisibility(View.VISIBLE);
		log("mouse on");
	}

	/** Every key and mouse button let go (pause, menu, leaving). */
	private void releaseKeyboardMouse() {
		if (keyboard != null) keyboard.releaseAll();
		if (mouseLayer != null) mouseLayer.releaseAll();
		GlShim.keysUp();
	}

	@Override
	public void onKey(int keyCode, boolean pressed) {
		if (BuildConfig.DEBUG) Log.d("MBKEY", "pad " + KeyEvent.keyCodeToString(keyCode) + (pressed ? " down" : " up"));
		if (keyCode == GamepadView.KEY_KEYBOARD || keyCode == GamepadView.KEY_MOUSE) {
			if (pressed) {
				if (keyCode == GamepadView.KEY_KEYBOARD) toggleKeyboard();
				else toggleMouse();
			}
			return;
		}
		if (keyCode == GamepadView.KEY_FAST_FORWARD) {
			// (an older caller: 2× while held; the buttons come through onSpeed)
			onSpeed(pressed ? 200 : 100);
			return;
		}
		if (retroView != null) {
			int port = netPort();
			sendKey(pressed ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, keyCode, port);
			if (net != null) net.sendKey(port, keyCode, pressed);
		}
	}

	// ------------------------------------------------------------------ fast-forward (4.1)

	/**
	 * The speed-up / slow-down buttons (UI-45, GamepadView: one at a time, back to 100 % on pause,
	 * leaving and the like). Not while two phones play together (both keep the console's speed).
	 */
	@Override
	public void onSpeed(int percent) {
		if (retroView == null || net != null && percent != 100) return;
		speedNow = percent / 100f;
		fastForward = percent != 100;
		applySpeed();
		// no sound while faster or slower (stretched or squeezed sound would only stutter); the
		// sound as it was again at 1×
		setGameAudio(!fastForward && hasAudioFocus && soundPref());
		log("speed " + percent + "%");
	}

	/** the speed the buttons asked for (1 = the console's) */
	private float speedNow = 1f;

	private boolean fastForward;
	/** «Скорость игры» above 100 % (1.5 or 2); below 100 % libmbgl slows the core itself */
	private float baseSpeed = 1f;

	/** The speed the core runs at now: the fast-forward's while it is on, else the game speed. */
	private float runSpeed() {
		return fastForward ? speedNow : baseSpeed;
	}

	/** Frames per screen frame for {@link #runSpeed()}; ×1.5 alternates 1 and 2. */
	private void applySpeed() {
		if (retroView == null) return;
		android.view.Choreographer.getInstance().removeFrameCallback(halfStep);
		float s = runSpeed();
		// below 1×: libmbgl leaves runs out (one core frame every 2nd / 4th screen frame …)
		GlShim.setRunSpeed(s);
		if (s == 1.5f) android.view.Choreographer.getInstance().postFrameCallback(halfStep);
		else retroView.setFrameSpeed(Math.max(1, Math.round(s)));
	}

	/** ×1.5: the core runs 1 and 2 frames per screen frame in turn */
	private final android.view.Choreographer.FrameCallback halfStep = new android.view.Choreographer.FrameCallback() {
		private boolean two;

		@Override
		public void doFrame(long t) {
			if (retroView == null || runSpeed() != 1.5f) return;
			two = !two;
			retroView.setFrameSpeed(two ? 2 : 1);
			android.view.Choreographer.getInstance().postFrameCallback(this);
		}
	};

	private static String speedLabel(float s) {
		return s == 1.5f ? "\u00D71,5" : "\u00D7" + (int) s;
	}

	private void setFastForward(boolean on) {
		setFastForward(on, true);
	}

	private void setFastForward(boolean on, boolean notice) {
		if (retroView == null || fastForward == on && !notice) return;
		fastForward = on;
		speedNow = on ? settings.ffSpeed : 1f;
		applySpeed();
		// the held 2× button: no sound meanwhile (twice the sound for the same output stutters on
		// slower phones); the sound as it was again when let go
		if (!notice) setGameAudio(!on && hasAudioFocus && soundPref());
		log("fast forward " + (on ? speedLabel(settings.ffSpeed) : "off"));
		if (!notice) return;
		app.emuvo.common.MbNotice.show(this, on ? getString(R.string.mb_ff_on, speedLabel(settings.ffSpeed))
				: getString(R.string.mb_ff_off));
	}
	@Override
	public void onStick(boolean right, float x, float y) {
		if (retroView != null) {
			int port = netPort();
			sendMotion(right ? GLRetroView.MOTION_SOURCE_ANALOG_RIGHT
					: GLRetroView.MOTION_SOURCE_ANALOG_LEFT, x, y, port);
			if (net != null) net.sendStick(port, right, x, y);
		}
	}

	/** this phone's own player: 2 on the other phone of «Вдвоём по сети», else 1 */
	private int netPort() {
		return net != null && !net.isServer() ? Math.max(1, net.portOf(0)) : 0;
	}

	@Override
	public void onLayoutEdited() {
		settings.save(game.settingsFile(this));
	}

	@Override
	public void onEditMode(boolean editing) {
		if (editing) {
			if (!nativePaused) pauseEmulation();
		} else if (pauseMenu == null || !pauseMenu.isHeld()) {
			// (MASTER-02-F01: the editor opened from the pause menu's Controls: back to the menu, still paused)
			if (retroView != null && !isFinishing()
					&& getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
				resumeEmulation();
			}
		}
	}

	// (lint MissingSuperCall, night 6: on purpose — Back opens the pause menu or ends the buttons' editing; the
	//  screen closes only by finish() / the menu's «В библиотеку», never by super)
	@android.annotation.SuppressLint("MissingSuperCall")
	@Override
	public void onBackPressed() {
		if (retroView == null && failed) {
			finish(); // still preparing the system files: leave
			return;
		}
		if (gamepad != null && gamepad.isEditMode()) {
			gamepad.setEditMode(false);
			LayoutScope.ask(this, platform, settings, game.settingsFile(this), null);
			return;
		}
		showMenu();
	}

	private PauseMenu pauseMenu;

	/**
	 * The pause menu (same for every system, see {@link PauseMenu}): emulation stops while it is
	 * open and goes on when it closes.
	 */
	private void showMenu() {
		if (failed || retroView == null) return;
		if (pauseMenu != null && pauseMenu.isShowing()) return;
		releaseKeyboardMouse();
		PauseMenu m = new PauseMenu(this, game.title, platform.title);
		m.primary("\u25B6", R.string.mb_pause_continue, null, null);
		// greyed until the game shows its first picture, the same on every engine (owner, 2026-11-28)
		String notYet = firstFrame ? getString(app.emuvo.common.R.string.mb_playeng_not_started) : null;
		// one «Сохранение» for saving and loading (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html)
		m.saves(notYet, slots());
		m.primary("\uD83C\uDFAE", R.string.mb_pause_controls, null, () -> {
			openedControls = true;
			EngineMenu.openControls(this, game.id);
		});
		m.primary("\u2302", R.string.mb_pause_library, null, this::exitToLibrary);
		// the Wii controller: a cell beside the name; the ways to play together: the «Игроки» list (owner, 2026-11-29)
		// one player on this console (GBA, DS, GB …: played together by the link only): «Игроки» without «Подключить
		// геймпад» (owner, 2026-12-11 19:08)
		if (PlayerSlots.platformMax(platform) <= 1) m.playersWithoutPadPair();
		// (owner's brief «Реорганизация меню «Игроки»», 2026-12-11) a console of several players: «Игроки» opens one window — the
		// number of players, who plays with what, the four ways to connect (no list, no «Назначение устройств
		// игрокам» between)
		// (owner, 2026-12-13, emuvo-retro-players) GBA / DS: «Игроки» too — the consoles' link, the stream, a gamepad
		boolean linkWindow = (platform == Platform.GBA || platform == Platform.NDS) && (GlShim.linkState() >= 0
				|| platform == Platform.GBA && app.emuvo.common.CoreLocator.find(this, "libgpsp_libretro_android.so") != null);
		if (PlayerSlots.platformMax(platform) > 1 || linkWindow) m.playersWindow(this::showPlayers);
		if (platform == Platform.WII) m.corner("\uD83C\uDFAE", getString(R.string.mb_wii_mode), this::chooseWiiMode);
		// package C+D: a game of several disks / discs (.m3u: C64, Amiga, Spectrum, CPC, Saturn, Sega CD …):
		// the core's own disk control (the emulation is paused while the menu is open: read directly)
		int disks = 0;
		try {
			if (firstFrame) disks = retroView.getAvailableDisks(false);
		} catch (Throwable ignored) {
		}
		if (disks > 1) {
			int n = disks;
			m.primary("\uD83D\uDCBF", R.string.mb_pkgcd_disk, null, () -> chooseDisk(n));
		}
		// consoles linked together (DS wireless, GBA link cable): the core's own link, over Wi-Fi
		if (linkWindow) {
			// (in «Игроки»)
		} else if (GlShim.linkState() >= 0) {
			m.player("\uD83D\uDD17", getString(GlShim.linkState() == 1 ? app.emuvo.common.R.string.mb_net_corner_on
					: app.emuvo.common.R.string.mb_net_corner), getString(app.emuvo.common.R.string.mb_link_corner_note), this::chooseLink);
		} else if (platform == Platform.GBA && app.emuvo.common.CoreLocator.find(this, "libgpsp_libretro_android.so") != null) {
			// mGBA has no link cable: the game starts again with gpSP for it
			m.player("\uD83D\uDD17", getString(app.emuvo.common.R.string.mb_net_corner), getString(app.emuvo.common.R.string.mb_link_corner_note), this::chooseGbaLink);
		}
		// (the emulator settings: in Настройки, this game's settings → Эмулятор; owner, 2026-11-28)
		// the list, the same four in the same order on every engine: Начать заново, Ориентация
		// экрана, Настройки, Сообщить о проблеме (owner, 2026-11-28)
		// FEATURE-71: Undo save / Undo load, only while they can be used
		app.emuvo.common.SaveGuard.addUndo(m, this, game.id, this::stateFile, screenStart, firstFrame ? null : this::undoLoad, null);
		m.item(getString(R.string.mb_start_over), null, this::startOver);
		// «Экран» (UI-49, the orientation's place): orientation, screen format, wide view of this game
		app.emuvo.common.EngineMenu.addSkinItem(m, this, gamepad);
		m.item(getString(app.emuvo.common.R.string.mb_sq_title), null, this::chooseScreen);
		// (no separate «Формат экрана» line: it is in «Экран»; owner, 2026-12-01)
		// this game's settings (the library's ⋯ → Game settings); back: picture, controls and the
		// core's options are read again, as after each of their own screens
		m.item(getString(R.string.mb_pause_settings), null, () -> {
			if (EngineMenu.openGameSettings(this, game.id)) {
				openedControls = true;
				openedGraphics = true;
				openedCoreOptions = true;
			}
		});
		m.item(getString(R.string.mb_report_title), null, () -> EngineMenu.report(this,
				"Game: " + game.title + " · " + platform.title + " · core " + platform.core
						+ (firstFrame ? " · running" : " · not started yet")));
		// the emulation stops while the menu is open (the picture stays)
		gamepad.releaseAll();
		releaseHeldPads("pause menu");
		pauseEmulation();
		m.onDismiss(() -> {
			// the dismiss callback is posted: closed and opened again at once (back, back), the old
			// menu's callback comes after the new menu paused the game and must not resume it
			if (pauseMenu != m) return;
			if (retroView != null && !isFinishing()
					&& getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
				resumeEmulation();
			}
		});
		// MASTER-02-F01: after a window or screen opened from the menu, the menu again (still paused)
		m.reopenWith(this::showMenu, () -> gamepad == null || !gamepad.isEditMode());
		pauseMenu = m;
		m.show();
	}

	/**
	 * Stops the emulation the way LibretroDroid's own lifecycle pause does: the GL (emulation)
	 * thread and also the audio stream and the core's input state. Before, the pause menu only
	 * paused the GL thread: the Oboe audio stream kept running on an empty buffer (a callback every
	 * few ms, playing silence, the latency controller winding up for the restart) and the core kept
	 * the buttons that were down when the menu opened (their releases went to the menu).
	 */
	private void pauseEmulation() {
		if (retroView == null) return;
		if (firstFrame) {
			// still loading: GLSurfaceView.onPause() waits for the GL thread, which is inside the
			// core's game load (seconds for a disc image: the back press froze the screen, ANR), and
			// after the load LibretroDroid's lifecycle observer resumed it under the menu anyway.
			// Nothing runs before the first frame; onFrame pauses it then if the menu is open.
			log("emulation pause (menu) deferred to the first frame");
			return;
		}
		retroView.onPause(); // returns when the GL thread has paused (queued input already ran)
		// the native audio / timing exist only once the game is loaded (first frame shown):
		// before that LibretroDroid's pause would touch a null audio stream
		nativePaused = !firstFrame;
		if (nativePaused) {
			try {
				com.swordfish.libretrodroid.LibretroDroid.pause();
			} catch (Throwable t) {
				Log.w(TAG, "pause", t);
			}
		}
		log("emulation paused (menu) native=" + nativePaused);
		emulationPaused = true;
		netLocalHold = true;
		if (net != null && net.lockstep()) GlShim.netLockHold(true);
		// the other phone waits too (lockstep: both ways)
		if (net != null && (net.isServer() || net.lockstep())) net.sendHalt(true);
	}

	private void resumeEmulation() {
		if (retroView == null) return;
		if (nativePaused) {
			nativePaused = false;
			try {
				com.swordfish.libretrodroid.LibretroDroid.resume();
			} catch (Throwable t) {
				Log.w(TAG, "resume", t);
			}
		}
		retroView.onResume();
		log("emulation resumed (menu)");
		emulationPaused = false;
		netLocalHold = false;
		if (net != null && net.lockstep()) GlShim.netLockHold(netRemoteHold);
		if (net != null && net.isServer()) {
			net.sendHalt(false);
			net.syncNow(); // a state loaded or the game changed in the menu: the other phone follows
		} else if (net != null && net.lockstep()) {
			net.sendHalt(false);
		}
	}

	/** the emulation is paused (the menu): the state is not read or loaded for the other phone then */
	private volatile boolean emulationPaused;
	/** lockstep: this phone's game paused / the other phone's (each holds both games' frames) */
	private volatile boolean netLocalHold, netRemoteHold;

	/** LibretroDroid.pause() was called for the pause menu (resume() is owed) */
	private boolean nativePaused;

	/** Package C+D: which disk is in the drive (disk 1 … n of the game's .m3u). */
	private void chooseDisk(int n) {
		String[] labels = new String[n];
		for (int i = 0; i < n; i++) labels[i] = getString(R.string.mb_pkgcd_disk_n, i + 1, n);
		int current = 0;
		try {
			current = retroView.getCurrentDisk(false);
		} catch (Throwable ignored) {
		}
		app.emuvo.common.PauseMenu.choice(this, getString(R.string.mb_pkgcd_disk), null, labels, Math.max(0, Math.min(n - 1, current)), which -> {
			try {
				retroView.changeDisk(which, false);
				log("disk " + (which + 1) + " of " + n);
			} catch (Throwable t) {
				log("disk change failed: " + t);
			}
		}, null);
	}

	private void chooseWiiMode() {
		String[] modes = {RetroSettings.WII_SIDEWAYS, RetroSettings.WII_NUNCHUK, RetroSettings.WII_CLASSIC};
		String[] labels = {getString(R.string.mb_wii_sideways), getString(R.string.mb_wii_nunchuk),
				getString(R.string.mb_wii_classic)};
		int current = java.util.Arrays.asList(modes).indexOf(settings.wiiController);
		app.emuvo.common.PauseMenu.choice(this, getString(R.string.mb_wii_mode), null, labels, Math.max(0, current), which -> {
					settings.wiiController = modes[which];
					settings.save(game.settingsFile(this));
					gamepad.setup(platform, settings);
					applyControllerType();
				}, null);
	}


	/** This screen gives way to a restart of the game (another core or settings). */
	void finishForRestart() {
		failed = true; // the old core must not write an autosave for the new one
		finish();
	}

	/**
	 * Start over = switching the console off and on: the screen is created again and the core
	 * loads the game fresh. The core's own reset (retro_reset) is only the console's reset button
	 * on some cores (clownmdemu: soft reset), which some games do not survive (68000 exception).
	 * In-game saves are kept; the automatic resume point is dropped.
	 */
	private void startOver() {
		if (game != null && app.emuvo.common.GameSwitcher.startOver(this, game.id, this::exitGame)) return;
		saveSram(true);
		failed = true; // no autosave from this screen any more
		// (QA m3) a resume point still queued from a pause must not come back after the delete
		app.emuvo.common.DurableWrites.drain(10_000);
		//noinspection ResultOfMethodCallIgnored
		autoStateFile().delete();
		log("start over");
		recreate();
	}

	/**
	 * «В библиотеку». NIGHT 07 (the PS1 return test, night6-heavy-smoke n7h1): a game screen started on its own —
	 * a shortcut, the recent apps after the library's process was gone, a test — is the root of its task; it used
	 * to close onto the phone's home screen. The library is opened under it first, as the other engines' screens
	 * (Dolphin, Play!, ARMSX2, N64, PSP, Flycast) do.
	 */
	private void exitToLibrary() {
		if (isTaskRoot()) {
			try {
				AppScreens.openLibrary(this);
			} catch (Exception e) {
				Log.w(TAG, "library", e);
			}
		}
		exitGame();
	}

	private void exitGame() {
		saveSram(true);
		saveAutoState(true);
		failed = true; // already saved; skip the onPause save
		finish();
	}

	/** this screen's start: an Undo Load line is offered for loads made on it (FEATURE-71) */
	private final long screenStart = System.currentTimeMillis();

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
				return STATE_SLOTS;
			}

			@Override
			public java.io.File file(int slot) {
				return stateFile(slot);
			}

			@Override
			public boolean filled(int slot) {
				return stateFile(slot).exists();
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
		int slot = which + 1;
		File f = stateFile(slot);
		if (save) {
			// FEATURE-73 / FEATURE-71: a locked slot is refused, a used one copied for Undo first
			app.emuvo.common.SaveGuard.beforeSave(this, game.id, slot, f,
					() -> app.emuvo.common.StateConfirm.run(this, true, f.exists(), slot, () -> slotNow(true, slot)),
					() -> chooseSlot(true));
		} else {
			app.emuvo.common.StateConfirm.run(this, false, f.exists(), slot, () -> slotNow(false, slot));
		}
	}

	// ------------------------------------------------------------------ FEATURE PACK 02: hotkeys, Rewind

	private int[] hotkeysNow() {
		boolean rw = rewindAllowed() && settings.rewind;
		return rw ? new int[]{app.emuvo.common.PadPlus.HK_QUICK_SAVE, app.emuvo.common.PadPlus.HK_QUICK_LOAD, app.emuvo.common.PadPlus.HK_REWIND}
				: new int[]{app.emuvo.common.PadPlus.HK_QUICK_SAVE, app.emuvo.common.PadPlus.HK_QUICK_LOAD};
	}

	/** FEATURE-40: quick save into / load from the slot saved last (1 if none), with the slot protection of FP01. */
	@Override
	public boolean onHotkey(int action, boolean down) {
		if (action == app.emuvo.common.PadPlus.HK_REWIND) {
			rewindHold(down);
			return true;
		}
		if (!down) return action == app.emuvo.common.PadPlus.HK_QUICK_SAVE || action == app.emuvo.common.PadPlus.HK_QUICK_LOAD;
		int slot = app.emuvo.common.SaveVault.quickSlot(this, game.id);
		if (action == app.emuvo.common.PadPlus.HK_QUICK_SAVE) {
			log("hotkey quick save slot " + slot);
			app.emuvo.common.SaveGuard.beforeSave(this, game.id, slot, stateFile(slot), () -> slotNow(true, slot), () -> chooseSlot(true));
			return true;
		}
		if (action == app.emuvo.common.PadPlus.HK_QUICK_LOAD) {
			log("hotkey quick load slot " + slot);
			if (stateFile(slot).isFile()) slotNow(false, slot);
			else app.emuvo.common.MbNotice.show(this, R.string.mb_state_none);
			return true;
		}
		return false;
	}

	/** Rewind: offered in this edition (editions.json) for Emuvo's libretro games, not in a network game. */
	private boolean rewindAllowed() {
		return app.emuvo.common.BuildConfig.REWIND;
	}

	private app.emuvo.common.RewindBuffer rewindBuf;
	private int rewindEvery, rewindCount;
	private boolean rewinding, rewindTooBig, rewindNet;
	private long rewindCaptureNs;
	private int rewindCaptures, rewindSteps;

	/** The game's settings changed (Rewind on / off, its length or memory): the buffer starts again. */
	private void rewindSettingsChanged() {
		if (game == null || settings == null) return;
		try {
			RetroSettings fresh = RetroSettings.load(game.settingsFile(this), platform);
			if (fresh.rewind == settings.rewind && fresh.rewindSeconds == settings.rewindSeconds && fresh.rewindMb == settings.rewindMb) return;
			settings.rewind = fresh.rewind;
			settings.rewindSeconds = fresh.rewindSeconds;
			settings.rewindMb = fresh.rewindMb;
		} catch (Throwable t) {
			return;
		}
		if (rewindBuf != null) rewindBuf.clear();
		rewindBuf = null;
		rewindTooBig = false;
		if (gamepad != null) {
			gamepad.setHotkeys(hotkeysNow());
			gamepad.setup(platform, settings);
		}
		log("rewind settings " + settings.rewind + " " + settings.rewindSeconds + " s " + settings.rewindMb + " MB");
	}

	/** Every frame: a state into the buffer every few frames; while rewinding, the next older state back. */
	private void rewindFrame() {
		boolean netNow = netLook();
		if (!rewindAllowed() || !settings.rewind || netNow || firstFrame || coreReleased || retroView == null || failed) return;
		if (rewinding) {
			byte[] st = rewindBuf != null ? rewindBuf.pop() : null;
			if (st == null) {
				log("rewind: the oldest state reached");
				rewindHold(false);
				return;
			}
			boolean ok = retroView.unserializeState(st, true);
			rewindSteps++;
			if (BuildConfig.DEBUG && rewindSteps % 5 == 1) {
				// tests: the machine read back now (a frame may have run since) against the state put back and the
				// state rewinding started from: nearer the one put back = the game went back
				byte[] now = ok ? retroView.serializeState(true) : null;
				int toBack = bytesDiff(now, st), toStart = bytesDiff(now, rewindStart);
				log("rewind step " + rewindSteps + " back " + (rewindSteps * rewindEvery) + " frames: differs " + toBack
						+ " bytes from the state put back, " + toStart + " from where it started, left " + rewindBuf.size());
			}
			if (!ok) rewindHold(false);
			return;
		}
		if (rewindTooBig) return;
		if (rewindBuf == null) {
			byte[] first = retroView.serializeState(true);
			if (first == null || first.length == 0) return;
			long budget = Math.max(8, settings.rewindMb) * 1024L * 1024L;
			int seconds = Math.max(5, settings.rewindSeconds);
			rewindEvery = app.emuvo.common.RewindBuffer.framesBetween(first.length, seconds, budget, 4);
			if (rewindEvery == 0) {
				rewindTooBig = true;
				log("rewind: state " + first.length + " B too big for " + settings.rewindMb + " MB");
				app.emuvo.common.MbNotice.show(this, R.string.mb_fp2_rewind_too_big);
				return;
			}
			int max = (int) Math.ceil(seconds * 60.0 / rewindEvery) + 1;
			rewindBuf = new app.emuvo.common.RewindBuffer(budget, max);
			rewindBuf.push(first);
			log("rewind ready: state " + first.length + " B, every " + rewindEvery + " frames, " + max + " states, " + settings.rewindMb + " MB");
			return;
		}
		if (++rewindCount < rewindEvery) return;
		rewindCount = 0;
		long t0 = System.nanoTime();
		byte[] st = retroView.serializeState(true);
		rewindCaptureNs += System.nanoTime() - t0;
		if (++rewindCaptures % 100 == 0) {
			log("rewind captures " + rewindCaptures + " avg " + (rewindCaptureNs / rewindCaptures / 1000) + " us, kept " + rewindBuf.size() + " (" + (rewindBuf.bytes() >> 10) + " KB)");
		}
		rewindBuf.push(st);
	}

	/** Rewind held (button, gamepad, combo): the game steps back while held, from where it is let go it plays on. */
	private void rewindHold(boolean down) {
		if (down && (!rewindAllowed() || !settings.rewind || rewindNet || rewindBuf == null || rewindBuf.size() == 0)) {
			if (down && rewindNet) app.emuvo.common.MbNotice.show(this, R.string.mb_fp2_rewind_net);
			return;
		}
		if (down == rewinding) return;
		rewinding = down;
		if (BuildConfig.DEBUG) rewindStart = down && retroView != null ? retroView.serializeState(true) : null;
		if (retroView != null) setGameAudio(!down && !fastForward && hasAudioFocus && soundPref());
		log("rewind " + (down ? "start, states " + rewindBuf.size() : "end"));
	}

	private byte[] rewindStart;

	/** Debug tests: bytes that differ between two states (-1 when sizes differ or one is missing). */
	private static int bytesDiff(byte[] a, byte[] b) {
		if (a == null || b == null || a.length != b.length) return -1;
		int n = 0;
		for (int i = 0; i < a.length; i++) if (a[i] != b[i]) n++;
		return n;
	}

	/** Debug tests: the rewind buffer's size. */
	int rewindStates() {
		return rewindBuf != null ? rewindBuf.size() : 0;
	}

	/** Saves into / loads from a slot (the questions are answered). */
	private void slotNow(boolean save, int slot) {
		if (firstFrame || coreReleased) {
			// still loading: the call would wait on the main thread for the load, and
			// the resume point loaded at the first frame would replace a loaded slot
			app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_state_failed);
			return;
		}
		File f = stateFile(slot);
		try {
			if (save) {
				app.emuvo.common.SaveVault.Result r = app.emuvo.common.SaveVault.writeState(this, game.id, slot, f, retroView.serializeState(true));
				boolean ok = r == app.emuvo.common.SaveVault.Result.OK;
				log("state save slot " + slot + " " + r);
				app.emuvo.common.MbNotice.show(RetroGameActivity.this, ok ? R.string.mb_state_saved
						: r == app.emuvo.common.SaveVault.Result.LOCKED ? app.emuvo.common.R.string.mb_fp_locked_short
						// (SAVE-005) no room: said as it is (the slot's old save is untouched), not «could not save»
						: r == app.emuvo.common.SaveVault.Result.NO_SPACE ? app.emuvo.common.R.string.mb_fp_no_space
						: app.emuvo.common.R.string.mb_state_save_failed);
				app.emuvo.common.SaveGuard.saved(this, game.id, slot, f, coreId(), ok);
				if (ok) DataChanged.notify(this, "states");
			} else {
				String other = app.emuvo.common.SaveGuard.otherEngine(this, f, coreId());
				if (other != null) {
					// two engines of one system do not read each other's states (mGBA / gpSP, PCSX / SwanStation)
					log("state load slot " + slot + " refused: saved by " + other);
					app.emuvo.common.MbNotice.show(this, getString(app.emuvo.common.R.string.mb_fp_other_engine, other));
					return;
				}
				byte[] data = app.emuvo.common.SaveVault.otherAbi(f) ? null : readFile(f); // (a state of the other ABI: not loaded)
				if (data == null) {
					app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_state_failed);
					return;
				}
				// FEATURE-71: the session as it is now, and the battery save, kept for Undo Load
				boolean point = false;
				try {
					byte[] now = retroView.serializeState(true);
					point = now != null && now.length > 0 && app.emuvo.common.SaveVault.writeState(this, game.id, 0,
							app.emuvo.common.SaveVault.beforeLoadState(this, game.id), now) == app.emuvo.common.SaveVault.Result.OK
							&& app.emuvo.common.SaveVault.noteBeforeLoad(this, game.id, slot, "file", sramFile());
				} catch (Throwable t) {
					Log.w(TAG, "restore point", t);
				}
				if (!retroView.unserializeState(data, true)) {
					// a state made by another core version is kept; the note says so
					String note = getIntent().getStringExtra(EXTRA_STATE_NOTE);
					app.emuvo.common.MbNotice.show(RetroGameActivity.this, note != null ? note : getString(R.string.mb_state_failed));
				} else {
					log("state load slot " + slot + " ok, restore point " + point);
					app.emuvo.common.MbNotice.show(RetroGameActivity.this, point ? getString(app.emuvo.common.R.string.mb_state_loaded)
							: getString(app.emuvo.common.R.string.mb_fp_loaded_no_undo));
				}
			}
		} catch (Throwable t) {
			Log.w(TAG, "state", t);
			app.emuvo.common.MbNotice.show(RetroGameActivity.this, R.string.mb_state_failed);
		}
	}

	/**
	 * Debug test: the menu's paths without the questions (the save guard as SaveGuard.beforeSave,
	 * minus its dialogs), and "probe": the SHA-256 of the machine's state right now (the emulation
	 * paused first), the game state the test compares (not a file or a message).
	 */
	private void testSlot(String op, int slot) {
		if (op == null) return;
		switch (op) {
			case "save": {
				File f = stateFile(slot);
				app.emuvo.common.SaveVault.enforceLock(this, game.id, slot, f);
				app.emuvo.common.SaveVault.Result r = app.emuvo.common.SaveVault.beforeOverwrite(this, game.id, slot, f);
				log("test slot save " + slot + " guard " + r);
				if (r == app.emuvo.common.SaveVault.Result.OK || r == app.emuvo.common.SaveVault.Result.NOTHING) slotNow(true, slot);
				break;
			}
			case "load":
				slotNow(false, slot);
				break;
			case "undosave":
				log("test slot undosave " + slot + " " + app.emuvo.common.SaveVault.undoSave(this, game.id, slot, stateFile(slot)));
				break;
			case "undoload":
				undoLoad(ok -> {
					boolean all = ok && app.emuvo.common.SaveVault.restoreBeforeLoad(this, game.id);
					log("test slot undoload " + all);
				});
				break;
			case "nospace":
				app.emuvo.common.SaveVault.testNoSpace = slot != 0;
				log("test slot nospace " + app.emuvo.common.SaveVault.testNoSpace);
				break;
			case "pause":
				pauseEmulation();
				log("test slot paused");
				break;
			case "resume":
				resumeEmulation();
				log("test slot resumed");
				break;
			// FEATURE PACK 02 tests (tools/ci/fp02-test.sh): a gamepad button (slot = its target) through the
			// common input path, Rewind held / let go, the running turbo / macro count, the rewind buffer
			case "paddown":
			case "padup": {
				boolean d = "paddown".equals(op);
				boolean took = gamepad != null && gamepad.gamepadSpecial(slot, d, (t, dn) -> sendPad(dn, t, 0));
				if (!took) sendPad(d, slot, 0);
				log("test pad " + Integer.toHexString(slot) + " " + d + " special " + took);
				break;
			}
			case "rwdown":
				rewindHold(true);
				break;
			case "rwup":
				rewindHold(false);
				break;
			case "padstate":
				log("test padstate running " + (gamepad != null ? gamepad.plus.running() : -1) + " rewind " + rewindStates() + " rewinding " + rewinding);
				break;
			case "releaseall":
				if (gamepad != null) gamepad.releaseAll();
				log("test releaseall");
				break;
			case "probe": {
				byte[] st = retroView.serializeState(true);
				String sha = null;
				try {
					java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
					StringBuilder b = new StringBuilder();
					for (byte x : md.digest(st)) b.append(String.format(java.util.Locale.ROOT, "%02x", x));
					sha = b.toString();
				} catch (Exception ignored) {
				}
				// the bytes too (files/fp-probe-<slot>.state): the test compares them with a slot's file
				try {
					writeFile(new File(getFilesDir(), "fp-probe-" + slot + ".state"), st);
				} catch (Exception ignored) {
				}
				log("test slot probe " + (st != null ? st.length : 0) + " " + sha);
				break;
			}
			default:
		}
	}

	/** Undo Load (FEATURE-71): the session saved just before the last load comes back. */
	private void undoLoad(app.emuvo.common.SaveGuard.Done done) {
		boolean ok = false;
		try {
			byte[] data = readFile(app.emuvo.common.SaveVault.beforeLoadState(this, game.id));
			ok = data != null && !firstFrame && !coreReleased && retroView.unserializeState(data, true);
		} catch (Throwable t) {
			Log.w(TAG, "undo load", t);
		}
		log("undo load " + ok);
		done.done(ok);
	}

	private boolean openedGraphics, openedControls;

	/** Filter and scale take effect at once; the rest needs the core to start again. */
	private void applyPicture() {
		if (retroView == null) return;
		retroView.setShader(RetroShaders.shader(GraphicsSettings.filter(this, settings)));
		applyPlayPicture();
		// the integer format follows the core's frame size (playWatch); started again if it was stopped
		if (!isFinishing() && GraphicsSettings.format(this, settings) == GraphicsSettings.FORMAT_INTEGER) {
			statsHandler.removeCallbacks(playWatch);
			statsHandler.postDelayed(playWatch, 500);
		}
	}

	/**
	 * (owner 2026-12-23 01:17 «Sega-да дыбысты қосып шығып, қайта кірсем өшірулі тұр») the game's own values the
	 * settings opened from the pause menu write (GameSettingsActivity.saveGame): read again on each return. Before,
	 * only some of them were re-read, and this screen's later save (its exit, the place, a pad change) wrote the
	 * values it had read at the start back over the file: «Звук игры» turned on there was off again next time.
	 */
	private void refreshOwnSettings() {
		if (game == null || settings == null) return;
		try {
			RetroSettings now = RetroSettings.load(game.settingsFile(this), platform);
			settings.gameSound = now.gameSound;
			settings.volume = now.volume;
			settings.stickDpad = now.stickDpad;
			settings.vibPhone = now.vibPhone;
			settings.vibPad = now.vibPad;
			settings.orientation = now.orientation;
		} catch (Throwable t) {
			return;
		}
		// turned off there while this screen held the audio focus: silent now (requestAudioFocus returns early then)
		if (retroView != null && !soundPref()) setGameAudio(false);
	}

	@Override
	protected void onResume() {
		super.onResume();
		shownNow = true;
		refreshOwnSettings();
		requestAudioFocus();
		rewindSettingsChanged();
		GlShim.setVolume(gameVolume());
		// the picture's format, aspect and place: watched while the game is shown (rotation, frame size)
		statsHandler.removeCallbacks(playWatch);
		statsHandler.postDelayed(playWatch, 500);
		if (BuildConfig.DEBUG) {
			statsHandler.removeCallbacks(drawStats);
			statsHandler.postDelayed(drawStats, 5000);
		}
		if (pauseMenu != null && pauseMenu.isHeld() && retroView != null) {
			// (MASTER-02-F01: also back from a screen opened from the menu — the menu comes back)
			// LibretroDroid's own lifecycle observer resumes the emulation right after this method
			// (ON_RESUME is dispatched after onResume): back from the lock screen / another app with
			// the pause menu still open, the game ran (and sounded) under the menu. Stop it again.
			retroView.post(() -> {
				if (pauseMenu != null && pauseMenu.isHeld() && retroView != null && !isFinishing()) {
					pauseEmulation();
					log("pause menu: emulation kept paused after resume");
				}
			});
		}
		padResolver = null; // assignments may have changed in the controls screen
		if (openedCoreOptions && game != null && !failed && !firstFrame) {
			openedCoreOptions = false;
			applyCoreOptionChanges();
		}
		// the orientation as it is now (UI-36): the game's own may have been reset in its settings,
		// the general one changed in Settings → General
		if (game != null && settings != null) {
			RetroSettings now = RetroSettings.load(game.settingsFile(this), platform);
			settings.orientationOwn = now.orientationOwn;
			applyOrientation();
			// №19: the game's own corner-line switches as set in its settings now (the line is idle while all are off)
			settings.perfFps = now.perfFps;
			settings.perfBattery = now.perfBattery;
			settings.perfTemp = now.perfTemp;
			watchFrames();
			app.emuvo.common.GameScope.use(this, settings);
		}
		// the game's settings ask about a restart themselves on this screen (picture, core options)
		if (openedControls && game != null) app.emuvo.common.RestartRequest.take(this, game.id);
		if (openedControls && game != null && !failed && gamepad != null) {
			openedControls = false;
			RetroSettings fresh = RetroSettings.load(game.settingsFile(this), platform);
			settings.padVisible = fresh.padVisible;
			settings.padScale = fresh.padScale;
			settings.padAlpha = fresh.padAlpha;
			settings.offsetX = fresh.offsetX;
			settings.offsetY = fresh.offsetY;
			settings.detached = fresh.detached;
			settings.ownLayout = fresh.ownLayout;
			gamepad.setVisibility(settings.padVisible && !app.emuvo.common.TvMode.noTouch(this) ? View.VISIBLE : View.GONE);
			gamepad.refreshLayout();
		}
		if (!openedGraphics || game == null || failed) return;
		openedGraphics = false;
		// back from the graphics screen: re-read this game's settings
		RetroSettings fresh = RetroSettings.load(game.settingsFile(this), platform);
		settings.gfxFilter = fresh.gfxFilter;
		settings.gfxScale = fresh.gfxScale;
		settings.gfxAspect = fresh.gfxAspect;
		settings.gfxFormat = fresh.gfxFormat; // (SET2-002) «Формат экрана» was left out: not shown, and lost at the next save
		settings.gfxRatio = fresh.gfxRatio;
		settings.resolution = fresh.resolution;
		if (!firstFrame) applyPicture();
		if (resolution() != startedResolution || GraphicsSettings.aspect(this, settings) != startedAspect) {
			app.emuvo.common.ConfirmDialogs.style(new app.emuvo.common.MbAlert.Builder(this, app.emuvo.common.R.style.MbGraphiteDialog)
					.setMessage(R.string.mb_gfx_restart_now)
					.setPositiveButton(R.string.mb_gfx_restart, (d, w) -> {
						// cores read these when they start: save the place and restart the game
						saveSram(true);
						saveAutoState(true);
						AppScreens.launchGame(this, game.id);
					})
					.setNegativeButton(R.string.mb_gfx_later, null)
					.show(), false);
		}
	}

	/** The pause menu's «Ориентация экрана»: saved as this game's own (UI-36, Orientation). */
	/**
	 * The pause menu's «Экран» (UI-49): this game's orientation, screen format and wide view. Emuvo
	 * draws the game: the format at once (applyPlayPicture); the wide view is the core's option, sent
	 * to the running core at once (a core that needs a restart for it asks, as its settings do).
	 */
	private void chooseScreen() {
		CoreOptions o = CoreOptions.load(this, coreId());
		app.emuvo.common.ScreenQuick.show(this, app.emuvo.common.ScreenQuick.forGame(this, platform,
				app.emuvo.common.ScreenFormats.Kind.EMUVO, settings, o, () -> settings.save(game.settingsFile(this)), () -> {
					applyPlayPicture();
					applyCoreOptionChanges();
					return true;
				}), null, null);
	}

	static byte[] readFile(File f) {
		if (!f.exists()) return null;
		try (InputStream in = new FileInputStream(f)) {
			byte[] buf = new byte[(int) f.length()];
			int off = 0;
			while (off < buf.length) {
				int n = in.read(buf, off, buf.length - off);
				if (n <= 0) break;
				off += n;
			}
			return buf;
		} catch (IOException e) {
			return null;
		}
	}

	/**
	 * (C-006) The resume point (auto.state) and the battery save (game.srm): as a slot
	 * (SaveVault.writeDurable): room checked, temporary file synced and its size checked, then
	 * renamed over the old one, which stays whole until then. (QA m3) In the save queue's order: an older
	 * write queued in onPause never lands after this one.
	 */
	static void writeFile(File f, byte[] data) throws IOException {
		app.emuvo.common.DurableWrites.now(f, data);
	}

	private void showCoreOptions() {
		openedCoreOptions = true;
		openedGraphics = true; // the picture settings are opened from there too
		Bundle b = new Bundle();
		b.putString(AppScreens.EXTRA_CORE, coreId());
		b.putString(AppScreens.EXTRA_GAME_ID, game.id);
		AppScreens.open(this, AppScreens.CORE_OPTIONS, b, 0);
	}



}
