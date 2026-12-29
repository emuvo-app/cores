/*
 * Copyright 2026 Emuvo authors
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package org.dolphinemu.dolphinemu;

import app.emuvo.common.MbNotice;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

import org.dolphinemu.dolphinemu.activities.EmulationActivity;
import org.dolphinemu.dolphinemu.features.input.model.InputOverrider;
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.ControlGroup;
import org.dolphinemu.dolphinemu.features.input.model.controlleremu.EmulatedController;
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting;
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig;

import app.emuvo.common.EngineMenu;
import app.emuvo.common.GamepadView;
import app.emuvo.common.PauseMenu;
import app.emuvo.common.Platform;
import app.emuvo.common.RetroSettings;
import app.emuvo.common.GameRef;
import app.emuvo.common.GameExtras;
import app.emuvo.common.EngineSession;
import app.emuvo.common.AppScreens;
import app.emuvo.common.DataChanged;
import app.emuvo.common.GamepadBindings;
import app.emuvo.common.PadRumble;
import app.emuvo.common.PerfOverlay;
import app.emuvo.common.PlayingMarker;
import app.emuvo.common.StartHold;

/**
 * Emuvo's GameCube/Wii game screen: Dolphin's own EmulationActivity (release 2609: its
 * surface, emulation thread, audio, on-screen controls and controller input) started straight
 * into the game of the intent, with Emuvo's pause menu on Back / Menu / the ⋮ button and the
 * return to Emuvo's library when the game ends. Dolphin's own menus stay reachable from the
 * pause menu (on-screen controls, Dolphin menu, Dolphin settings). Process ":dolphin".
 *
 * Intent extras (app.emuvo.common.GameExtras): mb_game_path (file) or
 * mb_game_uri (content:// document of a game kept only in the Emuvo folder, opened by
 * Dolphin's ContentHandler), mb_game_id (library id), mb_user_dir (Dolphin's user directory:
 * memory cards, Wii NAND, states, config), mb_cache_dir, mb_title, mb_platform ("gc" / "wii").
 */
public class MbDolphinActivity extends EmulationActivity {
	@androidx.annotation.Nullable private app.emuvo.common.SecondScreen.Host tvHost;
	private static final String TAG = "MbDolphinActivity";

	public static final String EXTRA_GAME_PATH = "mb_game_path";
	public static final String EXTRA_GAME_URI = "mb_game_uri";
	public static final String EXTRA_GAME_ID = "mb_game_id";
	public static final String EXTRA_USER_DIR = "mb_user_dir";
	public static final String EXTRA_CACHE_DIR = "mb_cache_dir";
	public static final String EXTRA_TITLE = "mb_title";
	public static final String EXTRA_PLATFORM = "mb_platform";
	/** boolean: this screen's boot does not load the resume point (Start over reopens the screen) */
	public static final String EXTRA_SKIP_RESUME = "mb_skip_resume";

	/** Save places offered in the menu: Dolphin's slots 1-3 (0-based 0..2), as in its own menu. */
	private static final int SLOTS = 5; // (owner, 2026-12-15: 5 slots, was 3)
	/** How long Library waits for Dolphin to stop the game before closing anyway */
	private static final long STOP_TIMEOUT_MS = 10000;
	/**
	 * Dolphin's slot (0-based as NativeLibrary.SaveState, file StateSaves/&lt;game id&gt;.s09, per
	 * game) of Emuvo's automatic resume point: the menu's slots are 0..2, Dolphin has 0..9.
	 */
	private static final int AUTO_SLOT = 9;
	private app.emuvo.common.CoarseRewind rewind;
	/** Library waits this long for the resume point before Dolphin stops the game anyway */
	private static final long AUTO_SAVE_WAIT_MS = 10000;
	/** How long the resume point waits for Dolphin's core to run the game (boot) */
	private static final long RESUME_CHECK_MS = 120000;
	/** saved state: the resume point is still to be looked for (a screen recreated during the boot) */
	private static final String STATE_RESUME_PENDING = "mb_resume_pending";
	/** saved state: the pause menu was open (this screen is recreated when the phone turns) */
	private static final String STATE_MENU_OPEN = "mb_pause_menu_open";
	/** recreated with the pause menu open: it opens again once the new screen has the focus */
	private boolean reopenMenu;

	private final Handler handler = new Handler(Looper.getMainLooper());
	private final Runnable stopTimeout = this::stopTimedOut;
	private final Runnable leaveSaveTimeout = () -> {
		log("dolphin engine autosave leave timeout");
		stopEmulation();
	};
	/** waits for Dolphin's save of the resume point to reach the disk (State's save lock) */
	private final java.util.concurrent.ExecutorService stateWait =
			java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "mb-dolphin-autostate"));
	/** the resume point is still to be looked for (first start of the game in this screen) */
	private boolean resumePending;
	/** the resume point was looked for (or the game was already running): autosaves are allowed */
	private boolean resumeChecked;
	private long resumeDeadline;
	/** Dolphin was asked to stop the game (after the resume point of Library) */
	private boolean stopRequested;

	private String gameId, title, platformTitle;
	private ImageButton menuButton;
	private PauseMenu pauseMenu;
	/** the emulation was paused by Emuvo's menu (resumed when it closes) */
	private volatile boolean menuPaused;
	/** Library chosen: waiting for Dolphin to stop the game */
	private boolean stopping;
	private boolean closing;
	/** Dolphin did not stop in time: the process is ended after the screen closed */
	private boolean wedged;
	private boolean reportedStart;
	@androidx.annotation.Nullable private PerfOverlay perf;
	/** Start over: after Dolphin has stopped the game and this screen is gone, it opens again */
	private boolean restart;
	/** the game file (path or content URI), for «Вдвоём по сети» */
	private String gameFile;
	/** restarting to boot the game under netplay: the session stays open */
	private boolean netRestart;
	private static android.net.nsd.NsdManager.RegistrationListener netNsd;
	/** Emuvo's on-screen pad (same as the other systems) in place of Dolphin's own overlay */
	private GamepadView pad;
	private RetroSettings settings;
	private app.emuvo.common.LoadingScreen loading;
	/** The game of this screen has started (its title is known); kept when the screen is made again. */
	private static boolean titleSeen;
	/**
	 * The loading screen of the newest screen: Dolphin may tell an older screen (made again on
	 * rotation, its callbacks still registered) that the game started, so that one hides this.
	 */
	private static app.emuvo.common.LoadingScreen currentLoading;
	private GameRef libraryGame;
	private boolean wii;
	/** Dolphin controls held down by the pad (to let go of them all) */
	private final java.util.Set<Integer> held = new java.util.HashSet<>();

	private static void log(String msg) {
		if (app.emuvo.common.BuildConfig.DEBUG) Log.d("MBTEST", msg);
	}

	// ------------------------------------------------------------------ start

	/** Triforce (Dolphin 2609, auto by game id): the player's segaboot.gcm from the system folder
	 * goes where Dolphin looks for it, <user>/Triforce/segaboot.gcm; an existing copy is kept. */
	private void triforceBoot(String userDir) {
		if (!app.emuvo.common.BuildConfig.TRIFORCE) return; // Dev only (Production unchanged; editions.json features.triforce)
		try {
			File src = new File(app.emuvo.common.GamePaths.systemDir(this), "segaboot.gcm");
			if (!src.isFile()) return;
			File dst = new File(new File(userDir, "Triforce"), "segaboot.gcm");
			if (dst.isFile() && dst.length() == src.length()) return;
			dst.getParentFile().mkdirs();
			File tmp = new File(dst.getPath() + ".tmp");
			try (java.io.InputStream i = new java.io.FileInputStream(src);
				 java.io.OutputStream o = new java.io.FileOutputStream(tmp)) {
				byte[] b = new byte[1 << 16];
				for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
			}
			if (!tmp.renameTo(dst)) tmp.delete();
		} catch (Exception e) {
			Log.w("MbDolphin", "segaboot copy: " + e);
		}
	}

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		Intent in = getIntent();
		String path = in.getStringExtra(EXTRA_GAME_PATH);
		String uri = in.getStringExtra(EXTRA_GAME_URI);
		String game = path != null ? path : uri;
		gameFile = game;
		// Dolphin's EmulationActivity reads the game from this extra on its first start
		if (savedInstanceState == null && game != null && in.getStringArrayExtra(EXTRA_SELECTED_GAMES) == null) {
			in.putExtra(EXTRA_SELECTED_GAMES, new String[]{game});
		}
		String userDir = in.getStringExtra(EXTRA_USER_DIR);
		if (userDir == null) {
			File ext = getExternalFilesDir(null);
			userDir = new File(ext != null ? ext : getFilesDir(), "dolphin-user").getAbsolutePath();
		}
		String cacheDir = in.getStringExtra(EXTRA_CACHE_DIR);
		if (cacheDir == null) cacheDir = new File(getNoBackupFilesDir(), "dolphin-cache").getAbsolutePath();
		if (app.emuvo.common.BuildConfig.DEBUG) debugLogger(userDir);
		triforceBoot(userDir);
		// what Dolphin's Application does in its own app (directories, native library, init)
		MbBridge.attach(this, userDir, cacheDir);
		MbBridge.pendingSettings = getIntent().getStringArrayExtra(GameExtras.CORE_OPTIONS);
		super.onCreate(savedInstanceState);
		// (owner 2026-12-19 21:32 «Бәріне қос») the game's picture on the TV (HDMI, Miracast) with «Игра на весь экран телевизора»
		app.emuvo.common.SecondScreen.Host.attachSoon(this, () -> findSurface(getWindow().getDecorView()), "dolphin", h -> tvHost = h);
		boolean freshGame = streamScreen == null;
		streamScreen = this;
		app.emuvo.common.PlayerPorts.setMax(this, PLAYERS, freshGame, (port, who, came) -> {
			MbDolphinActivity a = streamScreen;
			if (a != null && !came) a.runOnUiThread(() -> a.playerRelease(port));
		});
		if (app.emuvo.common.BuildConfig.DEBUG) watchMainThread();
		MbNetplay.setListener(netListener);
		if (MbNetplay.getLaunching()) {
			netplayGame = true;
			log("dolphin netplay: booting the game for netplay");
			// (owner, 2026-12-13: netplay and streaming together) this phone's share of the four controllers (MbNetplay
			// shares them out): its own first, then its extra ones for its gamepads and the phones watching it — as
			// Dolphin's local controllers 2, 3 (Dolphin maps a phone's local controllers to its ports in order)
			int phones = Math.max(2, MbNetplay.getPlayers());
			int mine = app.emuvo.common.PlayerPorts.netShare(phones, PLAYERS, MbNetplay.getHosting() ? 0 : 1).length;
			int[] extra = new int[Math.max(0, mine - 1)];
			for (int i = 0; i < extra.length; i++) extra[i] = i + 1;
			app.emuvo.common.PlayerPorts.setAllowed(extra);
			app.emuvo.common.PlayerPorts.setNet(phones, PLAYERS, MbNetplay.getHosting() ? 0 : 1, null);
		}
		if (app.emuvo.common.ScreenShare.on()) {
			handler.post(() -> app.emuvo.common.ScreenShare.reattach(this,
					app.emuvo.common.ScreenShare.pictureIn(getWindow().getDecorView())));
		}
		MbBridge.setScreen(this); // Dolphin's messages in Emuvo's look while this screen is open
		// Emuvo's loading screen while Dolphin starts (no black screen); gone once the game runs
		// also when the screen is made again (rotation) before the game is known: the new screen
		// has no loading screen of its own, and the game's start (onTitleChanged) hides it
		if (savedInstanceState == null) titleSeen = false;
		if (!titleSeen) {
			boolean wiiGame = "wii".equals(getIntent().getStringExtra(GameExtras.PLATFORM));
			loading = app.emuvo.common.LoadingScreen.show(this, wiiGame ? Platform.WII : Platform.GAMECUBE,
					getIntent().getStringExtra(GameExtras.TITLE), getIntent().getStringExtra(GameExtras.GAME_ID));
			currentLoading = loading;
		}
		app.emuvo.common.ProcessRules.check(this);
		app.emuvo.common.DataChanged.watch(getApplication());
		log("dolphin engine activity create");

		gameId = in.getStringExtra(EXTRA_GAME_ID);
		// (owner, 2026-12-13) as many places as this game itself has players (GameTDB by the game's id: onTitleChanged)
		app.emuvo.common.GamePlayers.apply(this, gameId, PLAYERS);
		// (owner, 2026-12-13) a game without any picture gets one from its own screen (CoverSnap)
		app.emuvo.common.CoverSnap.schedule(this, gameId);
		title = in.getStringExtra(EXTRA_TITLE);
		wii = "wii".equals(in.getStringExtra(EXTRA_PLATFORM));
		platformTitle = wii ? Platform.WII.title : Platform.GAMECUBE.title;
		if (title == null && path != null) title = new File(path).getName();
		if (title == null) title = platformTitle;

		if (savedInstanceState == null) {
			if (game == null || (path != null && !new File(path).isFile())) {
				Log.w(TAG, "game file missing: " + game);
				MbNotice.toast(this, R.string.mb_dolphin_game_missing, true);
				closing = true;
				super.finish();
				return;
			}
			if (uri != null) log("dolphin game file from folder " + uri);
		}
		// once, at the first start of the game in this screen (not after Start over); a screen
		// recreated during the boot (rotation) still looks for it, one recreated later does not
		resumePending = savedInstanceState == null ? !in.getBooleanExtra(EXTRA_SKIP_RESUME, false)
				&& !app.emuvo.common.FreshStart.take(this, gameId)
				: savedInstanceState.getBoolean(STATE_RESUME_PENDING, false);
		resumeChecked = !resumePending;
		firstScreen = savedInstanceState == null;
		// the phone turned with the pause menu open: Android made this screen anew (Dolphin's
		// screen is not kept over a turn) and the old one closed the menu; it comes back here
		reopenMenu = savedInstanceState != null && savedInstanceState.getBoolean(STATE_MENU_OPEN, false);
		if (resumePending) {
			resumeDeadline = android.os.SystemClock.uptimeMillis() + RESUME_CHECK_MS;
			handler.postDelayed(resumeCheck, 500);
		}
		loadSettings();
		addPad();
		addMenuButton();
		EngineMenu.applyOrientation(this, settings);
		// Settings → Show FPS…: one line of Emuvo's, the FPS from Dolphin's own count (MbGetFps,
		// dolphin-mb.patch); Dolphin's on-screen FPS stays off, so nothing overlaps (owner, 2026-11-28)
		perf = PerfOverlay.attachFps(this, () -> NativeLibrary.MbGetFps());
		if (gameId != null) PlayingMarker.set(this, gameId, true);
		// one GameCube/Wii game screen at a time: a launch waits until this one has closed
		EngineSession.DOLPHIN.opened(this);
		registerFpTestReceiver();
	}

	/** The ⋮ button at the top: Emuvo's menu without the Back key. */
	private void addMenuButton() {
		menuButton = new ImageButton(this);
		menuButton.setImageResource(app.emuvo.common.R.drawable.ic_more);
		menuButton.setBackgroundResource(app.emuvo.common.R.drawable.bg_mb_menu_button);
		menuButton.setContentDescription(getString(app.emuvo.common.R.string.mb_menu));
		menuButton.setTag("mb_dolphin_menu");
		menuButton.setAlpha(0.8f);
		menuButton.setFocusable(false);
		menuButton.setOnClickListener(v -> showMenu());
		float d = getResources().getDisplayMetrics().density;
		FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams((int) (44 * d), (int) (44 * d),
				Gravity.TOP | Gravity.CENTER_HORIZONTAL);
		lp.topMargin = (int) (6 * d);
		FrameLayout box = new FrameLayout(this);
		box.addView(menuButton, lp);
		// above Dolphin's surface and on-screen controls; only the button takes touches
		addContentView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
	}

	@Override
	public void onTitleChanged() {
		super.onTitleChanged();
		if (reportedStart) return;
		String id = MbBridge.gameId();
		if (id.isEmpty()) return;
		if (gameId != null && app.emuvo.common.GamePlayers.listed(this, gameId) == 0) app.emuvo.common.GamePlayers.lookupId(this, gameId, app.emuvo.common.GamePlayers.WII, id, n -> app.emuvo.common.GamePlayers.apply(this, gameId, PLAYERS));
		reportedStart = true;
		titleSeen = true;
		// (EMUVO_DOLPHIN_GFX_ERROR.html) started again with «Dual Core» off: said once
		if (gameId != null && gameId.equals(MbBridge.prefs(this).getString(DUAL_CORE_NOTE, null))) {
			MbBridge.prefs(this).edit().remove(DUAL_CORE_NOTE).apply();
			String name = title != null ? title : "";
			handler.postDelayed(() -> app.emuvo.common.MbNotice.toast(this, getString(R.string.mb_dolphin_gfx_done, name), true), 2500);
		}
		log("dolphin engine game " + id + (MbBridge.isWii() ? " wii" : " gc"));
		if (framesFrom < 0 && firstScreen) framesFrom = frames();
		pinGameThreadsSoon();
		// Dolphin reports no frame to Emuvo: the game has booted when its title is known; its
		// first picture follows a moment later
		app.emuvo.common.LoadingScreen l = currentLoading != null ? currentLoading : loading;
		if (l != null) {
			l.step(2);
			hideLoadingWhenDrawing(l, android.os.SystemClock.uptimeMillis());
		}
		wii = MbBridge.isWii();
		if (pad != null && !Boolean.valueOf(wii).equals(pad.getTag())) {
			pad.setup(wii ? Platform.WII : Platform.GAMECUBE, settings);
			pad.setTag(wii);
		}
		setUpInput();
	}

	// ------------------------------------------------------------------ resume point

	/**
	 * Once, at the first start of the game in this screen, as soon as Dolphin's core runs the game
	 * (booted): the resume point of the last session. Dolphin loads it on its CPU thread
	 * (NativeLibrary.LoadState); without a word back, so the toast tells that the load was asked for.
	 */
	/**
	 * Debug builds: when the main thread does not answer for 3 s (back-during-load.sh saw
	 * «не отвечает» while a game boots), its stack goes to the log once per hang.
	 */
	private void watchMainThread() {
		Thread main = Looper.getMainLooper().getThread();
		Thread w = new Thread(() -> {
			while (!isDestroyed()) {
				final java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
				handler.post(() -> answered.set(true));
				try {
					Thread.sleep(3000);
				} catch (InterruptedException e) {
					return;
				}
				if (!answered.get()) {
					StringBuilder b = new StringBuilder("dolphin main thread hangs:");
					for (StackTraceElement e : main.getStackTrace()) b.append("\n    at ").append(e);
					Log.d("MBTEST", b.toString());
					// once per hang: wait until it answers again
					while (!answered.get() && !isDestroyed()) {
						try {
							Thread.sleep(500);
						} catch (InterruptedException e) {
							return;
						}
					}
				}
			}
		}, "MbMainWatch");
		w.setDaemon(true);
		w.start();
	}

	/**
	 * The loading screen goes once Dolphin draws frames, not when the title is known: its going
	 * gives the window back its own cut-out mode, the game's surface changes size, and Dolphin's
	 * SurfaceChanged waits on the main thread until the boot is done (24 s for Rogue Squadron III:
	 * «не отвечает», back-during-load.sh 1129-0721 with the main thread's stack).
	 */
	private int waitLogs;

	private void hideLoadingWhenDrawing(app.emuvo.common.LoadingScreen l, long since) {
		float fps;
		try {
			fps = NativeLibrary.MbGetFps();
		} catch (Throwable t) {
			fps = 1; // an engine library from before MbGetFps: as before
		}
		long waited = android.os.SystemClock.uptimeMillis() - since;
		if (fps > 0 || waited > 90_000 || isFinishing()) {
			log("dolphin engine drawing (fps " + fps + ") after " + waited + " ms: loading screen goes");
			// (owner 2026-12-20 «артқа қайтару барлық эмуляторда») a state every 5 s into the rewind ring (Dolphin's
			// SaveStateAs), the last eight kept: Rewind goes back through them (LoadStateAs)
			if (fps > 0 && rewind == null && app.emuvo.common.CoarseRewind.enabled()) {
				rewind = new app.emuvo.common.CoarseRewind(this, gameId, 8, 5000, this::runOnUiThread,
						new app.emuvo.common.CoarseRewind.States() {
							@Override public boolean save(String path) { NativeLibrary.SaveStateAs(path); return true; }
							@Override public boolean load(String path) { NativeLibrary.LoadStateAs(path); return true; }
						}, () -> !closing && hasWindowFocus());
				rewind.start();
			}
			handler.postDelayed(l::hide, 300);
			if (fps > 0) stereoNotice();
			return;
		}
		// FP06 FINAL FIX §7: the tests tell "Dolphin draws nothing yet" (a CI test program: 0 fps) from "drawn, screen kept"
		if (app.emuvo.common.BuildConfig.DEBUG && (waitLogs++ % 16) == 0) Log.d("MBTEST", "dolphin engine waiting for frames (fps " + fps + ") " + waited + " ms");
		handler.postDelayed(() -> hideLoadingWhenDrawing(l, since), 250);
	}

	/**
	 * Graphics chips on which Dolphin's stereoscopy is proven not to work with OpenGL ES (TC09 §3: the
	 * Adreno 618 GLES shader compiler fails on the stereo geometry shaders, ~2 fps; on Vulkan stereo works).
	 * Exact GL_RENDERER strings. Only chips with such a proof go here.
	 */
	private static final String[] STEREO_GLES_LIMITED = {"Adreno (TM) 618"};
	private static boolean stereoNoticeShown; // once per app process

	/**
	 * SB10 R-1: stereoscopy on + OpenGL + a chip of {@link #STEREO_GLES_LIMITED} → Emuvo's notice that
	 * Vulkan is recommended. Nothing is switched or turned off: the player's settings stay as they are.
	 */
	private void stereoNotice() {
		if (stereoNoticeShown) return;
		int stereo;
		String backend;
		try {
			stereo = NativeConfig.getInt(NativeConfig.LAYER_ACTIVE, "GFX", "Stereoscopy", "StereoMode", 0);
			backend = NativeConfig.getString(NativeConfig.LAYER_ACTIVE, "Dolphin", "Core", "GFXBackend", "");
		} catch (Throwable t) {
			return;
		}
		if (stereo == 0 || !"OGL".equalsIgnoreCase(backend)) return;
		new Thread(() -> {
			String renderer = glRenderer();
			boolean limited = false;
			if (renderer != null) for (String r : STEREO_GLES_LIMITED) if (r.equals(renderer.trim())) limited = true;
			log("dolphin stereo " + stereo + " on OpenGL, GPU \"" + renderer + "\": " + (limited ? "Vulkan recommended (notice)" : "no notice"));
			if (!limited) return;
			handler.post(() -> {
				if (isFinishing() || stereoNoticeShown) return;
				stereoNoticeShown = true;
				MbNotice.show(this, getString(R.string.mb_dolphin_stereo_vulkan));
			});
		}, "mb-stereo-gpu").start();
	}

	/**
	 * GL_RENDERER read in a 1×1 off-screen GLES 2 context of this thread's own (Dolphin's context is not
	 * touched; the display is not terminated because Dolphin uses the same one). Null if it cannot be read.
	 */
	@androidx.annotation.Nullable
	private static String glRenderer() {
		android.opengl.EGLDisplay d = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
		if (d == android.opengl.EGL14.EGL_NO_DISPLAY) return null;
		int[] ver = new int[2];
		if (!android.opengl.EGL14.eglInitialize(d, ver, 0, ver, 1)) return null;
		android.opengl.EGLConfig[] cfg = new android.opengl.EGLConfig[1];
		int[] n = new int[1];
		int[] attrs = {android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
				android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT, android.opengl.EGL14.EGL_NONE};
		if (!android.opengl.EGL14.eglChooseConfig(d, attrs, 0, cfg, 0, 1, n, 0) || n[0] < 1) return null;
		android.opengl.EGLContext c = android.opengl.EGL14.eglCreateContext(d, cfg[0], android.opengl.EGL14.EGL_NO_CONTEXT,
				new int[]{android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE}, 0);
		if (c == android.opengl.EGL14.EGL_NO_CONTEXT) return null;
		android.opengl.EGLSurface sf = android.opengl.EGL14.eglCreatePbufferSurface(d, cfg[0],
				new int[]{android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1, android.opengl.EGL14.EGL_NONE}, 0);
		String r = null;
		try {
			if (sf != android.opengl.EGL14.EGL_NO_SURFACE && android.opengl.EGL14.eglMakeCurrent(d, sf, sf, c))
				r = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER);
		} finally {
			android.opengl.EGL14.eglMakeCurrent(d, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_SURFACE,
					android.opengl.EGL14.EGL_NO_CONTEXT);
			if (sf != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(d, sf);
			android.opengl.EGL14.eglDestroyContext(d, c);
			android.opengl.EGL14.eglReleaseThread();
		}
		return r;
	}

	/** the resume point is being loaded (off the main thread); Back waits for it */
	private volatile boolean resumeLoading;

	// (owner 2026-12-29, Resident Evil GameCube) a resume point kept while the game stood still stands still
	// again at every start: such a point is not written, and one already on the phone is put aside.
	/** frames drawn when the game was started or its resume point loaded (Dolphin's count, MbGetFrames) */
	private int framesFrom = -1;
	/** not a screen Android made anew over a running game (that one has drawn already) */
	private boolean firstScreen;
	private static final long STUCK_MS = 30_000;

	private static int frames() {
		try {
			return NativeLibrary.MbGetFrames();
		} catch (Throwable t) {
			return -1; // an engine library from before MbGetFrames: never judged
		}
	}

	/** false: nothing was drawn since the start or the resume (3: the load itself shows a picture) */
	private boolean drewSince() {
		int n = frames();
		return n < 0 || framesFrom < 0 || n - framesFrom >= 3;
	}

	/** The loaded resume point draws nothing for {@link #STUCK_MS} of play: the game starts from its beginning. */
	private void watchResumed(long played) {
		if (stopping || closing || isFinishing() || drewSince()) return;
		if (played >= STUCK_MS) {
			log("dolphin engine resume point stands still: put aside, start from the beginning");
			File f = autoStateFile();
			// kept beside the others, not deleted; a point stuck the same way before gives its place
			if (f == null || !f.renameTo(new File(f.getPath() + ".stuck"))) return;
			savesChanged();
			restart = true;
			exitToLibrary();
			return;
		}
		boolean counts = hasWindowFocus() && !menuHeld();
		handler.postDelayed(() -> watchResumed(counts ? played + 500 : played), 500);
	}
	private boolean menuAfterResume;

	private final Runnable resumeCheck = new Runnable() {
		@Override
		public void run() {
			if (!resumePending || stopping || closing || isFinishing()) return;
			if (!hasWindowFocus() || menuHeld()) { // paused or out of sight: this time does not count
				resumeDeadline += 500;
				handler.postDelayed(this, 500);
				return;
			}
			// not while the screen is about to turn (started in portrait, the game screen wants
			// landscape): the screen is recreated then and Dolphin's video thread, presenting the
			// loaded state, met the old, released surface (SIGSEGV in ANativeWindow_setBuffersGeometry,
			// owner's phone 2026-11-24, Wii). The load waits until the screen has its final orientation.
			if (!orientationSettled()) {
				if (android.os.SystemClock.uptimeMillis() < resumeDeadline) handler.postDelayed(this, 250);
				else log("dolphin engine resume not checked (screen still turning)");
				return;
			}
			if (!gameRunning()) {
				if (android.os.SystemClock.uptimeMillis() < resumeDeadline) handler.postDelayed(this, 250);
				else log("dolphin engine resume not checked (core not running)");
				return;
			}
			resumePending = false;
			resumeChecked = true;
			if (!MbBridge.hasState(AUTO_SLOT)) return;
			// off the main thread: Dolphin waits for its CPU thread to load the state, seconds for a
			// big game, and the screen stopped answering meanwhile (back-during-load.sh, 1129-0620:
			// «не отвечает» with Rogue Squadron III)
			resumeLoading = true;
			Thread t = new Thread(() -> {
				boolean ok;
				try {
					NativeLibrary.LoadState(AUTO_SLOT);
					ok = true;
				} catch (Throwable e) {
					Log.w(TAG, "resume point", e);
					ok = false;
				}
				boolean loaded = ok;
				log("dolphin engine resume " + (ok ? "ok" : "fail"));
				handler.post(() -> {
					resumeLoading = false;
					if (isFinishing()) return;
					if (loaded) {
						framesFrom = frames();
						watchResumed(0);
					}
					app.emuvo.common.MbNotice.show(MbDolphinActivity.this, loaded ? app.emuvo.common.R.string.mb_resumed
							: app.emuvo.common.R.string.mb_state_failed);
					if (menuAfterResume) {
						menuAfterResume = false;
						showMenu();
					}
				});
			}, "MbDolphinResume");
			t.start();
		}
	};

	/** The screen shows in the orientation it asked for and has the focus (no recreation coming). */
	private boolean orientationSettled() {
		if (!hasWindowFocus()) return false;
		int req = getRequestedOrientation();
		int cur = getResources().getConfiguration().orientation;
		boolean land = req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE;
		boolean port = req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
				|| req == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
		if (land) return cur == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		if (port) return cur == android.content.res.Configuration.ORIENTATION_PORTRAIT;
		return true;
	}

	/**
	 * Writes the resume point: Dolphin takes the state on its CPU thread and writes it on its own
	 * worker; a waiting thread here learns when the file is on disk (GetUnixTimeOfStateSlot waits for
	 * Dolphin's save tasks), then {@code then} runs on the main thread (may be null).
	 */
	private void autoSave(String why, Runnable then) {
		if (!drewSince()) {
			log("dolphin engine autosave " + why + " skipped (nothing drawn)");
			if (then != null) handler.post(then);
			return;
		}
		final long wall = System.currentTimeMillis();
		final long t = android.os.SystemClock.uptimeMillis();
		try {
			NativeLibrary.SaveState(AUTO_SLOT);
		} catch (Throwable e) {
			Log.w(TAG, "resume point save", e);
			log("dolphin engine autosave " + why + " fail");
			if (then != null) then.run();
			return;
		}
		try {
			stateWait.execute(() -> {
				long time = 0;
				try {
					time = NativeLibrary.GetUnixTimeOfStateSlot(AUTO_SLOT);
				} catch (Throwable e) {
					Log.w(TAG, "resume point", e);
				}
				boolean ok = time >= wall - 5000;
				log("dolphin engine autosave " + why + " " + (ok ? "ok" : "fail") + " "
						+ (android.os.SystemClock.uptimeMillis() - t) + " ms");
				if (ok) savesChanged();
				if (then != null) handler.post(then);
			});
		} catch (RuntimeException e) { // screen gone
			if (then != null) then.run();
		}
	}

	private File autoStateFile() {
		String dir = MbBridge.userDirectory;
		String id = MbBridge.gameId();
		if (dir == null || id.isEmpty()) return null;
		return new File(dir, "StateSaves/" + id + String.format(java.util.Locale.ROOT, ".s%02d", AUTO_SLOT));
	}

	/** Start over: the running game's resume point is deleted (StateSaves/&lt;game id&gt;.s09). */
	private void deleteAutoState() {
		File f = autoStateFile();
		if (f != null && f.delete()) {
			log("dolphin engine resume point deleted");
			savesChanged();
		}
	}

	// ------------------------------------------------------------------ on-screen pad

	/** The pause menu's Settings opened this game's settings screen. */
	private boolean openedGameSettings;

	private void loadSettings() {
		try {
			if (gameId != null) libraryGame = new GameRef(gameId, title);
			if (libraryGame != null) {
				settings = RetroSettings.load(libraryGame.settingsFile(this),
						wii ? Platform.WII : Platform.GAMECUBE);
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

	private void addPad() {
		pad = new GamepadView(this);
		// Dolphin's emulation speed at the chosen value (UI-45): 150-400 % faster, 75-25 % slower
		pad.setHotkeys(app.emuvo.common.HotkeyCaps.of(app.emuvo.common.SpeedSupport.DOLPHIN, (wii ? app.emuvo.common.Platform.WII : app.emuvo.common.Platform.GAMECUBE))); // FEATURE-40
		pad.setPlusEnabled(app.emuvo.common.HotkeyCaps.plusOn(app.emuvo.common.SpeedSupport.DOLPHIN)); // turbo / macros: this edition
		pad.setSpeedSupport(app.emuvo.common.SpeedSupport.fast(app.emuvo.common.SpeedSupport.DOLPHIN),
				app.emuvo.common.SpeedSupport.slow(app.emuvo.common.SpeedSupport.DOLPHIN));
		pad.setup(wii ? Platform.WII : Platform.GAMECUBE, settings);
		pad.setTag(wii);
		pad.setListener(new GamepadView.Listener() {
			@Override
			public void onKey(int keyCode, boolean pressed) {
				if (keyCode == GamepadView.KEY_FAST_FORWARD) {
					// the 2× button: 200 % speed with the sound muted while held (this run only;
					// tools/cores/dolphin/dolphin-mb.patch); an engine from before it: the speed only
					try {
						NativeLibrary.MbSetFastForward(pressed);
					} catch (UnsatisfiedLinkError e) {
						try {
							org.dolphinemu.dolphinemu.features.settings.model.FloatSetting.MAIN_EMULATION_SPEED
									.setFloat(NativeConfig.LAYER_CURRENT, pressed ? 2f : 1f);
						} catch (RuntimeException e2) {
							Log.w(TAG, "speed", e2);
						}
					}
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
				// the speed buttons: sound off and 200 % (MbSetFastForward), then the chosen speed
				// in this run's layer; 100: both back as they were
				boolean on = percent != 100;
				try {
					NativeLibrary.MbSetFastForward(on);
				} catch (UnsatisfiedLinkError e) {
					Log.w(TAG, "speed", e);
				}
				if (!on || percent == 200) return;
				try {
					org.dolphinemu.dolphinemu.features.settings.model.FloatSetting.MAIN_EMULATION_SPEED
							.setFloat(NativeConfig.LAYER_CURRENT, percent / 100f);
				} catch (RuntimeException e2) {
					Log.w(TAG, "speed", e2);
				}
			}

			@Override
			public void onStick(boolean right, float x, float y) {
				padStick(right, x, y);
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
				if (editing) setPaused(true);
				else if (!closing && !stopping && !isFinishing() && !menuHeld()) setPaused(false);
			}
		});
		pad.setVisibility(settings.padVisible ? View.VISIBLE : View.GONE);
		addContentView(pad, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
	}

	/**
	 * Dolphin's own on-screen controls are not in Emuvo's build (tools/cores/dolphin/trim-ui.py
	 * leaves its InputOverlay out); its setting stays off so that nothing of Dolphin's waits for
	 * touches of an overlay (base layer, saved, and this run).
	 */
	private void hideDolphinOverlay() {
		// Dolphin's settings live in its native config, which exists only after its folders were
		// set up: read before that (a broken game file ends the start early) it crashed natively
		if (!org.dolphinemu.dolphinemu.utils.DirectoryInitialization.areDolphinDirectoriesReady()) {
			log("dolphin overlay: settings not ready yet");
			return;
		}
		try {
			if (BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.getBoolean()) {
				BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_BASE, false);
				NativeConfig.save(NativeConfig.LAYER_BASE);
				log("dolphin overlay setting off (base)");
			}
			BooleanSetting.MAIN_SHOW_INPUT_OVERLAY.setBoolean(NativeConfig.LAYER_CURRENT, false);
		} catch (RuntimeException e) {
			Log.w(TAG, "overlay setting", e);
		}
	}

	/**
	 * Dolphin's own on-screen controls are hidden (this run only, Dolphin's setting file is not
	 * changed) and Emuvo's pad drives the first GameCube pad / Wii Remote through Dolphin's
	 * InputOverrider, the way Dolphin's overlay does. For Wii games the Wii Remote gets the
	 * attachment of the chosen mode (sideways, Nunchuk, Classic Controller).
	 */
	private void setUpInput() {
		if (!org.dolphinemu.dolphinemu.utils.DirectoryInitialization.areDolphinDirectoriesReady()) return;
		hideDolphinOverlay();
		try {
			// no engine text over the game ("Video Info: …" at start, warnings); this run only
			BooleanSetting.MAIN_OSD_MESSAGES.setBoolean(NativeConfig.LAYER_CURRENT, false);
		} catch (RuntimeException e) {
			Log.w(TAG, "osd setting", e);
		}
		try {
			// Dolphin's own FPS text never: Emuvo's line shows the FPS (it overlapped Emuvo's line)
			BooleanSetting.GFX_SHOW_FPS.setBoolean(NativeConfig.LAYER_CURRENT, false);
		} catch (RuntimeException e) {
			Log.w(TAG, "fps setting", e);
		}
		if (wii) applyWiiMode();
		hideDolphinOverlay();
		register();
		bindRumble();
	}

	/**
	 * Game vibration: Dolphin's rumble output of pad 1 / Wii Remote 1 goes to the motors of the
	 * connected gamepad that has them and / or the phone ("Device Sensors"), as this system's two
	 * vibration settings say (PadRumble; no gamepad: the phone). This run only: Dolphin
	 * read its controller file at boot, before this.
	 */
	private void bindRumble() {
		try {
			// a gamepad with motors: its motors if "Gamepad vibration" is on, the phone's too if
			// "Phone vibration" is on; no gamepad (or none with motors): the phone (PadRumble)
			Platform rp = wii ? Platform.WII : Platform.GAMECUBE;
			String phone = "`Android/0/Device Sensors:Motor 0`";
			String best = null;
			int bestMotors = 0;
			for (String dev : org.dolphinemu.dolphinemu.features.input.model.ControllerInterface.INSTANCE.getAllDeviceStrings()) {
				if (dev.endsWith("/Device Sensors") || dev.contains("Touchscreen")) continue;
				org.dolphinemu.dolphinemu.features.input.model.CoreDevice d =
						org.dolphinemu.dolphinemu.features.input.model.ControllerInterface.INSTANCE.getDevice(dev);
				if (d == null) continue;
				int motors = 0;
				for (org.dolphinemu.dolphinemu.features.input.model.CoreDevice.Control o : d.getOutputs()) {
					if (o.getName().startsWith("Motor")) motors++;
				}
				if (motors > bestMotors) {
					best = dev;
					bestMotors = motors;
				}
			}
			boolean gamepad = !app.emuvo.common.GamepadBindings.connected().isEmpty();
			StringBuilder b = new StringBuilder();
			if (best != null && PadRumble.gamepadVibration(this, rp)) {
				for (int i = 0; i < bestMotors; i++) {
					if (b.length() > 0) b.append(" | ");
					b.append('`').append(best).append(":Motor ").append(i).append('`');
				}
			}
			if (!gamepad || PadRumble.phoneWithGamepad(this, rp)) {
				if (b.length() > 0) b.append(" | ");
				b.append(phone);
			}
			// FP06 §2: «Вибрация» off (Settings → General) — no rumble output bound at all. (C-003) The games'
			// strength 0 % turns the games' rumble off too (Haptics.games: main switch AND strength > 0). A strength
			// between 1 and 99 % is not passed on: Dolphin's motor outputs here are on / off (its output "Range" is
			// read from its controller file at boot, not settable through this expression).
			String expr = app.emuvo.common.Haptics.games(this) ? b.toString() : "";
			EmulatedController c = wii ? EmulatedController.getWiimote(0) : EmulatedController.getGcPad(0);
			int bound = 0;
			for (int i = 0; i < c.getGroupCount(); i++) {
				ControlGroup g = c.getGroup(i);
				for (int j = 0; j < g.getControlCount(); j++) {
					org.dolphinemu.dolphinemu.features.input.model.controlleremu.ControlReference r =
							g.getControl(j).getControlReference();
					if (r.isInput()) continue;
					r.setExpression(expr);
					c.updateSingleControlReference(r);
					bound++;
				}
			}
			log("dolphin rumble -> " + (expr.isEmpty() ? "off" : expr) + " (" + bound + ")");
		} catch (Throwable t) {
			Log.w(TAG, "rumble", t);
		}
	}

	private void register() {
		try {
			if (wii) InputOverrider.INSTANCE.registerWii(0);
			else InputOverrider.INSTANCE.registerGameCube(0);
		} catch (Throwable t) {
			Log.w(TAG, "input", t);
		}
		// players 2–4 already in: taken again too (a resume is where Dolphin's own overlay lets go of them)
		for (int p = 1; p < PLAYERS; p++) if ((playersOn & (1 << p)) != 0) registerPlayer(p);
	}

	/**
	 * FEATURE PACK 02 §1: the screen's orientation is Emuvo's (the game's setting or Автоповорот,
	 * app.emuvo.common.Orientation). A request from Dolphin's own code (its emulation orientation setting,
	 * landscape) is not followed: it fought Автоповорот on an upright phone and the screen, which is
	 * re-created at every turn, was made again and again (Wii, sideways Wii Remote).
	 */
	@Override
	public void setRequestedOrientation(int requestedOrientation) {
		StackTraceElement[] st = new Throwable().getStackTrace();
		String caller = st.length > 1 ? st[1].getClassName() : "";
		if (caller.startsWith("org.dolphinemu.") && !caller.startsWith("org.dolphinemu.dolphinemu.Mb")) {
			log("dolphin orientation request " + requestedOrientation + " from " + caller + " not followed");
			return;
		}
		super.setRequestedOrientation(requestedOrientation);
	}

	/** Wii Remote 1: attachment (0 none, 1 Nunchuk, 2 Classic) and sideways, as the pad shows. */
	private void applyWiiMode() {
		String mode = settings.wiiController;
		int attachment = RetroSettings.WII_NUNCHUK.equals(mode) ? 1 : RetroSettings.WII_CLASSIC.equals(mode) ? 2 : 0;
		try {
			EmulatedController w = EmulatedController.getWiimote(0);
			for (int i = 0; i < w.getGroupCount(); i++) {
				ControlGroup g = w.getGroup(i);
				if (g.getGroupType() == ControlGroup.TYPE_ATTACHMENTS) g.getAttachmentSetting().setIntValue(attachment);
			}
			EmulatedController.getSidewaysWiimoteSetting(0).setBooleanValue(attachment == 0);
			log("dolphin wii mode " + mode + " attachment " + attachment);
		} catch (Throwable t) {
			Log.w(TAG, "wii mode", t);
		}
	}

	private void chooseWiiMode() {
		String[] modes = {RetroSettings.WII_SIDEWAYS, RetroSettings.WII_NUNCHUK, RetroSettings.WII_CLASSIC};
		String[] labels = {getString(app.emuvo.common.R.string.mb_wii_sideways),
				getString(app.emuvo.common.R.string.mb_wii_nunchuk),
				getString(app.emuvo.common.R.string.mb_wii_classic)};
		int current = java.util.Arrays.asList(modes).indexOf(settings.wiiController);
		app.emuvo.common.PauseMenu.choice(this, getString(app.emuvo.common.R.string.mb_wii_mode), null, labels, Math.max(0, current), which -> {
					releasePad();
					settings.wiiController = modes[which];
					saveSettings();
					pad.setup(Platform.WII, settings);
					applyWiiMode();
					// the second phone's Wii Remote 2 follows (its buttons are the same controller's)
					if (app.emuvo.common.ScreenShare.on()) app.emuvo.common.ScreenShare.setWiiMode(settings.wiiController);
					// players 2–4 follow (their buttons are the same controller's)
					for (int p = 1; p < PLAYERS; p++) {
						if ((playersOn & (1 << p)) == 0) continue;
						playerRelease(p);
						registerPlayer(p);
					}
					register();
				}, null);
	}

	private void set(int control, double value) {
		try {
			InputOverrider.INSTANCE.setControlState(0, control, value);
		} catch (Throwable t) {
			Log.w(TAG, "input", t);
		}
	}

	// ------------------------------------------------------------------ both phones with the game (netplay)

	private final MbNetplay.Listener netListener = new MbNetplay.Listener() {
		@Override
		public void onPlayers(int count, String names) {
			if (isFinishing()) return;
			if (count >= 2) MbNotice.show(MbDolphinActivity.this, getString(app.emuvo.common.R.string.mb_net_connected, names));
		}

		@Override
		public void onLaunch(String path) {
			if (isFinishing() || stopping) return;
			// both are in: this screen boots the game again under netplay (Dolphin's boot data)
			log("dolphin netplay: restart for the netplay boot");
			netRestart = true;
			restart = true;
			exitToLibrary();
		}

		@Override
		public void onEnded(String reason) {
			if (isFinishing()) return;
			log("dolphin netplay: ended " + reason);
			app.emuvo.common.LanGames.unregister(MbDolphinActivity.this, netNsd);
			netNsd = null;
			MbNotice.show(MbDolphinActivity.this, getString("lost".equals(reason)
					? app.emuvo.common.R.string.mb_net_left : app.emuvo.common.R.string.mb_net_failed));
		}
	};

	private static String nick() {
		String m = android.os.Build.MODEL;
		return m == null ? "Emuvo" : m.replaceAll("[\\p{Cntrl}]", "");
	}

	/** «Вдвоём по сети»: Create / Join, or (on) the state and Leave. */
	private void chooseNet() {
		if (MbNetplay.getActive()) {
			String state = MbNetplay.getPlayers() >= 2
					? getString(MbNetplay.getHosting() ? app.emuvo.common.R.string.mb_net_on_host : app.emuvo.common.R.string.mb_net_on_guest)
					: getString(app.emuvo.common.R.string.mb_net_waiting_ip, app.emuvo.common.LanGames.localAddress());
			// (owner, 2026-12-13 18:17) the window of the mockup: how it goes and «Выйти» on the left, how it works on the right
			app.emuvo.common.NetWindow.show(this, title, state, false, null, null, this::leaveNet);
			return;
		}
		app.emuvo.common.NetWindow.show(this, title, null, false, this::hostNet, () -> app.emuvo.common.LanGames.find(this, MbNetplay.SERVICE_TYPE, MbNetplay.PORT,
				app.emuvo.common.R.string.mb_net_found, this::joinNet), null);
	}


	private void hostNet() {
		if (gameFile == null) return;
		MbNetplay.host(gameFile, nick());
		app.emuvo.common.LanGames.unregister(this, netNsd);
		netNsd = app.emuvo.common.LanGames.register(this, MbNetplay.SERVICE_TYPE, title, MbNetplay.PORT);
		log("dolphin netplay: hosting " + title);
		app.emuvo.common.NetDialogs.show(app.emuvo.common.NetDialogs.builder(this)
				.setTitle(app.emuvo.common.R.string.mb_net_corner)
				.setMessage(getString(app.emuvo.common.R.string.mb_net_how_engine, app.emuvo.common.LanGames.localAddress()))
				.setPositiveButton(android.R.string.ok, null));
	}

	private void joinNet(String host, int port) {
		if (gameFile == null) return;
		log("dolphin netplay: join " + host + ":" + port);
		MbNotice.show(this, getString(app.emuvo.common.R.string.mb_net_connecting));
		MbNetplay.join(gameFile, nick(), host, port);
	}

	/** Leave: the session ends; a game booted under netplay goes back to the library. */
	private void leaveNet() {
		boolean inGame = netplayGame;
		MbNetplay.close();
		app.emuvo.common.LanGames.unregister(this, netNsd);
		netNsd = null;
		if (inGame) exitToLibrary();
	}

	/** this screen's game was booted under netplay (save states are off then) */
	private boolean netplayGame;

	// ------------------------------------------------------------------ the second phone with the screen

	/** the game screen now running (a rotation makes a new one), for the second phone's buttons */
	private static volatile MbDolphinActivity streamScreen;
	/** (owner, 2026-12-13: as many players as the console takes) controls each player 2–4 holds (index = port) */
	@SuppressWarnings("unchecked")
	private final java.util.Set<Integer>[] heldOf = new java.util.Set[4];
	/** the ports plugged in for this run and taken by Emuvo's input (bit = port), once each */
	private static volatile int playersOn;
	private static final int PLAYERS = 4;

	/** Players 2–4: each phone watching and each gamepad of its own, the next free player (PlayerPorts). */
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
			MbDolphinActivity a = streamScreen;
			for (int p : app.emuvo.common.PlayerPorts.portsOf(app.emuvo.common.PlayerPorts.STREAM).values()) if (a != null) a.playerRelease(p);
			app.emuvo.common.PlayerPorts.releaseAll(app.emuvo.common.PlayerPorts.STREAM);
		}

		@Override
		public void onKey(String who, int keyCode, boolean pressed) {
			MbDolphinActivity a = streamScreen;
			int p = guestPort(who);
			if (a != null && p > 0) a.playerKey(p, keyCode, pressed);
			else if (a != null && p == 0) a.padKey(keyCode, pressed); // a phone gamepad chosen as player 1
		}

		@Override
		public void onStick(String who, boolean right, float x, float y) {
			MbDolphinActivity a = streamScreen;
			int p = guestPort(who);
			if (a != null && p > 0) a.playerStick(p, right, x, y);
			else if (a != null && p == 0) a.padStick(right, x, y);
		}

		@Override
		public void onGone(String who) {
			MbDolphinActivity a = streamScreen;
			int p = app.emuvo.common.PlayerPorts.portOf(who);
			if (a != null && p > 0) a.playerRelease(p);
			else if (a != null && p == 0) a.releasePad();
			app.emuvo.common.PlayerPorts.release(who);
		}
	};

	private static int guestPort(String who) {
		int p = app.emuvo.common.PlayerPorts.portOf(who);
		if (p < 0) p = app.emuvo.common.PlayerPorts.take(who, app.emuvo.common.StreamHost.viewerName(who));
		return p;
	}

	private java.util.Set<Integer> held(int port) {
		synchronized (heldOf) {
			if (heldOf[port] == null) heldOf[port] = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
			return heldOf[port];
		}
	}

	/** GameCube port N / Wii Remote N plugged in for this run and taken by Emuvo's input, once. */
	private void openPlayer(int port) {
		if ((playersOn & (1 << port)) != 0) return;
		playersOn |= 1 << port;
		try {
			NativeLibrary.MbSetPlayer(port, wii);
		} catch (Throwable t) {
			// an engine library from before players 3–4: its player 2 only
			try {
				if (port == 1) NativeLibrary.MbSetPlayer2(wii);
			} catch (Throwable t2) {
				Log.w(TAG, "player " + (port + 1), t2);
			}
		}
		registerPlayer(port);
		log("dolphin player " + (port + 1) + " on (" + (wii ? "Wii Remote " : "GameCube port ") + (port + 1) + ")");
	}

	/** the same attachment / sideways as Wii Remote 1, and Emuvo's input on that controller */
	private void registerPlayer(int port) {
		try {
			if (wii) {
				String mode = settings.wiiController;
				int attachment = RetroSettings.WII_NUNCHUK.equals(mode) ? 1 : RetroSettings.WII_CLASSIC.equals(mode) ? 2 : 0;
				EmulatedController w = EmulatedController.getWiimote(port);
				for (int i = 0; i < w.getGroupCount(); i++) {
					ControlGroup g = w.getGroup(i);
					if (g.getGroupType() == ControlGroup.TYPE_ATTACHMENTS) g.getAttachmentSetting().setIntValue(attachment);
				}
				EmulatedController.getSidewaysWiimoteSetting(port).setBooleanValue(attachment == 0);
				InputOverrider.INSTANCE.registerWii(port);
			} else {
				InputOverrider.INSTANCE.registerGameCube(port);
			}
		} catch (Throwable t) {
			Log.w(TAG, "player " + (port + 1), t);
		}
	}

	private void setOf(int port, int control, double value) {
		try {
			InputOverrider.INSTANCE.setControlState(port, control, value);
		} catch (Throwable t) {
			Log.w(TAG, "input " + (port + 1), t);
		}
	}

	private void playerKey(int port, int keyCode, boolean pressed) {
		openPlayer(port);
		int[] controls = controlsFor(keyCode);
		if (controls == null) return;
		java.util.Set<Integer> h = held(port);
		for (int c : controls) {
			setOf(port, c, pressed ? 1.0 : 0.0);
			if (pressed) h.add(c);
			else h.remove(c);
		}
	}

	private void playerStick(int port, boolean right, float x, float y) {
		openPlayer(port);
		int[] xy = stickControls(right);
		if (xy == null) return;
		setOf(port, xy[0], x);
		setOf(port, xy[1], -y);
	}

	private void playerRelease(int port) {
		if ((playersOn & (1 << port)) == 0) return;
		java.util.Set<Integer> held = held(port);
		Integer[] h;
		synchronized (held) {
			h = held.toArray(new Integer[0]);
			held.clear();
		}
		for (Integer c : h) setOf(port, c, 0.0);
		playerStick(port, false, 0, 0);
		playerStick(port, true, 0, 0);
	}

	private void padKey(int keyCode, boolean pressed) {
		int[] controls = controlsFor(keyCode);
		if (controls == null) return;
		// (owner, 2026-12-13, Samsung, Mario Party 7: the game closed at a press of A — "bad_function_call" on Dolphin's
		// CPU thread) no register() per press any more: it replaced the controller's input function while the CPU
		// thread was calling it (GCPad::GetInput → Buttons::GetState). Registered at the start and again at every
		// resume (setUpInput), which is where Dolphin's own overlay lets go of it (a turn of the screen).
		for (int c : controls) {
			set(c, pressed ? 1.0 : 0.0);
			if (pressed) held.add(c);
			else held.remove(c);
		}
	}

	/** Dolphin controls for a RetroPad key of GamepadView's GameCube / Wii layouts, or null. */
	private int[] controlsFor(int k) {
		if (!wii) {
			switch (k) {
				case KeyEvent.KEYCODE_BUTTON_A: return new int[]{InputOverrider.ControlId.GCPAD_A_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_B: return new int[]{InputOverrider.ControlId.GCPAD_B_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_X: return new int[]{InputOverrider.ControlId.GCPAD_X_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_Y: return new int[]{InputOverrider.ControlId.GCPAD_Y_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_R1: return new int[]{InputOverrider.ControlId.GCPAD_Z_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_START: return new int[]{InputOverrider.ControlId.GCPAD_START_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_L2: return new int[]{InputOverrider.ControlId.GCPAD_L_DIGITAL, InputOverrider.ControlId.GCPAD_L_ANALOG};
				case KeyEvent.KEYCODE_BUTTON_R2: return new int[]{InputOverrider.ControlId.GCPAD_R_DIGITAL, InputOverrider.ControlId.GCPAD_R_ANALOG};
				case KeyEvent.KEYCODE_DPAD_UP: return new int[]{InputOverrider.ControlId.GCPAD_DPAD_UP};
				case KeyEvent.KEYCODE_DPAD_DOWN: return new int[]{InputOverrider.ControlId.GCPAD_DPAD_DOWN};
				case KeyEvent.KEYCODE_DPAD_LEFT: return new int[]{InputOverrider.ControlId.GCPAD_DPAD_LEFT};
				case KeyEvent.KEYCODE_DPAD_RIGHT: return new int[]{InputOverrider.ControlId.GCPAD_DPAD_RIGHT};
				default: return null;
			}
		}
		String mode = settings.wiiController;
		if (RetroSettings.WII_CLASSIC.equals(mode)) {
			switch (k) {
				case KeyEvent.KEYCODE_BUTTON_A: return new int[]{InputOverrider.ControlId.CLASSIC_A_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_B: return new int[]{InputOverrider.ControlId.CLASSIC_B_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_X: return new int[]{InputOverrider.ControlId.CLASSIC_X_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_Y: return new int[]{InputOverrider.ControlId.CLASSIC_Y_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_L1: return new int[]{InputOverrider.ControlId.CLASSIC_L_DIGITAL, InputOverrider.ControlId.CLASSIC_L_ANALOG};
				case KeyEvent.KEYCODE_BUTTON_R1: return new int[]{InputOverrider.ControlId.CLASSIC_R_DIGITAL, InputOverrider.ControlId.CLASSIC_R_ANALOG};
				case KeyEvent.KEYCODE_BUTTON_L2: return new int[]{InputOverrider.ControlId.CLASSIC_ZL_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_R2: return new int[]{InputOverrider.ControlId.CLASSIC_ZR_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_SELECT: return new int[]{InputOverrider.ControlId.CLASSIC_MINUS_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_START: return new int[]{InputOverrider.ControlId.CLASSIC_PLUS_BUTTON};
				case KeyEvent.KEYCODE_BUTTON_THUMBR: return new int[]{InputOverrider.ControlId.CLASSIC_HOME_BUTTON};
				case KeyEvent.KEYCODE_DPAD_UP: return new int[]{InputOverrider.ControlId.CLASSIC_DPAD_UP};
				case KeyEvent.KEYCODE_DPAD_DOWN: return new int[]{InputOverrider.ControlId.CLASSIC_DPAD_DOWN};
				case KeyEvent.KEYCODE_DPAD_LEFT: return new int[]{InputOverrider.ControlId.CLASSIC_DPAD_LEFT};
				case KeyEvent.KEYCODE_DPAD_RIGHT: return new int[]{InputOverrider.ControlId.CLASSIC_DPAD_RIGHT};
				default: return null;
			}
		}
		// Wii Remote (sideways or with Nunchuk); Shake has no on-screen control in Dolphin either
		boolean nunchuk = RetroSettings.WII_NUNCHUK.equals(mode);
		switch (k) {
			case KeyEvent.KEYCODE_BUTTON_A: return new int[]{nunchuk ? InputOverrider.ControlId.WIIMOTE_A_BUTTON : InputOverrider.ControlId.WIIMOTE_TWO_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_B: return new int[]{nunchuk ? InputOverrider.ControlId.WIIMOTE_B_BUTTON : InputOverrider.ControlId.WIIMOTE_ONE_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_X: return new int[]{nunchuk ? InputOverrider.ControlId.NUNCHUK_C_BUTTON : InputOverrider.ControlId.WIIMOTE_A_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_Y: return new int[]{nunchuk ? InputOverrider.ControlId.NUNCHUK_Z_BUTTON : InputOverrider.ControlId.WIIMOTE_B_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_START: return new int[]{nunchuk ? InputOverrider.ControlId.WIIMOTE_ONE_BUTTON : InputOverrider.ControlId.WIIMOTE_PLUS_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_SELECT: return new int[]{nunchuk ? InputOverrider.ControlId.WIIMOTE_TWO_BUTTON : InputOverrider.ControlId.WIIMOTE_MINUS_BUTTON};
			case KeyEvent.KEYCODE_BUTTON_L1: return nunchuk ? new int[]{InputOverrider.ControlId.WIIMOTE_MINUS_BUTTON} : null;
			case KeyEvent.KEYCODE_BUTTON_R1: return nunchuk ? new int[]{InputOverrider.ControlId.WIIMOTE_PLUS_BUTTON} : null;
			case KeyEvent.KEYCODE_BUTTON_THUMBR: return new int[]{InputOverrider.ControlId.WIIMOTE_HOME_BUTTON};
			case KeyEvent.KEYCODE_DPAD_UP: return new int[]{InputOverrider.ControlId.WIIMOTE_DPAD_UP};
			case KeyEvent.KEYCODE_DPAD_DOWN: return new int[]{InputOverrider.ControlId.WIIMOTE_DPAD_DOWN};
			case KeyEvent.KEYCODE_DPAD_LEFT: return new int[]{InputOverrider.ControlId.WIIMOTE_DPAD_LEFT};
			case KeyEvent.KEYCODE_DPAD_RIGHT: return new int[]{InputOverrider.ControlId.WIIMOTE_DPAD_RIGHT};
			default: return null;
		}
	}

	/** A stick at (x, y) in [-1, 1], y positive = down (Dolphin: up positive). */
	private void padStick(boolean right, float x, float y) {
		int[] xy = stickControls(right);
		if (xy == null) return;
		set(xy[0], x);
		set(xy[1], -y);
	}

	/** Dolphin's x / y controls of a stick of the current controller, or null (none there). */
	private int[] stickControls(boolean right) {
		if (!wii) {
			return right ? new int[]{InputOverrider.ControlId.GCPAD_C_STICK_X, InputOverrider.ControlId.GCPAD_C_STICK_Y}
					: new int[]{InputOverrider.ControlId.GCPAD_MAIN_STICK_X, InputOverrider.ControlId.GCPAD_MAIN_STICK_Y};
		} else if (RetroSettings.WII_CLASSIC.equals(settings.wiiController)) {
			return right ? new int[]{InputOverrider.ControlId.CLASSIC_RIGHT_STICK_X, InputOverrider.ControlId.CLASSIC_RIGHT_STICK_Y}
					: new int[]{InputOverrider.ControlId.CLASSIC_LEFT_STICK_X, InputOverrider.ControlId.CLASSIC_LEFT_STICK_Y};
		} else if (RetroSettings.WII_NUNCHUK.equals(settings.wiiController) && !right) {
			return new int[]{InputOverrider.ControlId.NUNCHUK_STICK_X, InputOverrider.ControlId.NUNCHUK_STICK_Y};
		}
		return null;
	}

	private void releasePad() {
		if (pad != null) pad.releaseAll();
		for (Integer c : held) set(c, 0.0);
		held.clear();
		padStick(false, 0, 0);
		padStick(true, 0, 0);
	}

	/** «Пульт ТВ»: the paired phone's gamepad is set up once per screen */
	private boolean remoteAttached;

	@Override
	protected void onResume() {
		diag("resume (before Dolphin's fragment runs)");
		super.onResume();
		// Settings → the console → Graphics → «Формат экрана: С заполнением» (EngineFill)
		app.emuvo.common.EngineFill.attach(this, "wii".equals(getIntent().getStringExtra(GameExtras.PLATFORM)) ? app.emuvo.common.Platform.WII : app.emuvo.common.Platform.GAMECUBE);
		// portrait: the picture right below the see-through strip under the camera (owner 2026-12-16)
		app.emuvo.common.PortraitStrip.attach(this, "wii".equals(getIntent().getStringExtra(GameExtras.PLATFORM)) ? app.emuvo.common.Platform.WII : app.emuvo.common.Platform.GAMECUBE);
		// «Пульт ТВ» (owner 2026-12-16): on a TV with a paired phone, its gamepad of this console opens by itself
		if (!remoteAttached && pad != null) {
			remoteAttached = true;
			app.emuvo.common.RemoteLink.attach(this, "wii".equals(getIntent().getStringExtra(GameExtras.PLATFORM)) ? app.emuvo.common.Platform.WII : app.emuvo.common.Platform.GAMECUBE, title, ids -> app.emuvo.common.PhonePads.startQuiet(this, title, pad, guestInput, ids));
		}
		if (openedGameSettings && pad != null) {
			// back from the game's settings: its buttons, camera and orientation as saved there
			openedGameSettings = false;
			// a setting read at the game's start changed there: «Restart now?» (owner, 2026-11-28)
			app.emuvo.common.RestartRequest.askIfNeeded(this, gameId, this::exitToLibrary);
			loadSettings();
			padResolver = null;
			pad.setup(wii ? Platform.WII : Platform.GAMECUBE, settings);
			pad.refreshLayout();
			EngineMenu.applyOrientation(this, settings);
		}
		// MASTER-02-F01: back from a screen opened from the pause menu: the game stays paused until
		// the menu (coming back by itself) is closed — Dolphin goes on by itself on resume
		if (menuHeld()) handler.post(() -> {
			if (menuHeld()) setPaused(true);
		});
		// Dolphin's overlay refreshes on resume and may let go of the controller: take it again
		hideDolphinOverlay();
		if (reportedStart) handler.postDelayed(this::setUpInput, 300);
		if (reportedStart) pinGameThreadsSoon();
	}

	/**
	 * (owner, 2026-12-12, Poco X3: Xenoblade slower here than in Dolphin's own app — there the system kept the CPU
	 * and video threads on the two big cores, here they ran on the small ones) Dolphin's CPU and video threads on
	 * the phone's fastest cores (NativeLibrary.MbPinGameThreads); again a few seconds later for a thread made
	 * after the first look. Off the main thread (it reads /proc).
	 */
	private void pinGameThreadsSoon() {
		for (long delay : new long[]{1500, 6000}) {
			handler.postDelayed(() -> new Thread(() -> {
				try {
					int n = NativeLibrary.MbPinGameThreads();
					log("dolphin game threads on the fast cores: " + n);
				} catch (Throwable t) {
					Log.w(TAG, "pin threads", t);
				}
			}, "mb-pin").start(), delay);
		}
	}

	@Override
	protected void onSaveInstanceState(Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putBoolean(STATE_RESUME_PENDING, resumePending);
		// (MASTER-02-F01: also with a window of the menu open — the menu comes back after the turn)
		outState.putBoolean(STATE_MENU_OPEN, menuHeld());
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);
		// MASTER-12 (night 3): the notification shade, a dialog or another window takes the key events
		// without onPause: the release of a gamepad button held now would never come (stuck button),
		// as the libretro, PSP, Dreamcast and ARMSX2 screens already handle
		if (!hasFocus) releasePad();
		if (hasFocus && reopenMenu && pad != null) {
			reopenMenu = false;
			// the old screen left the game paused for its menu: this menu resumes it when closed
			menuPaused = true;
			handler.postDelayed(() -> {
				log("dolphin engine menu again after the turn");
				showMenu();
			}, 250);
		}
	}

	@Override
	protected void onPause() {
		diag("pause");
		releasePad();
		// the resume point, in case the app is not come back to (Dolphin pauses the game after this)
		// (not while the resume point is still loading: the old one would be overwritten by the start)
		if (!stopping && !closing && !isFinishing() && !isChangingConfigurations() && resumeChecked
				&& !resumeLoading && gameRunning()) {
			autoSave("pause", null);
		}
		super.onPause();
	}

	// ------------------------------------------------------------------ keys

	/** Keys that open Emuvo's menu (Dolphin would open its own menu or nothing). */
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

	/** Dolphin's own menu, a submenu of it, or a Dolphin dialog fragment is open. */
	private boolean dolphinMenuOpen() {
		return getSupportFragmentManager().getBackStackEntryCount() > 0;
	}

	@Override
	public boolean dispatchKeyEvent(KeyEvent e) {
		e = app.emuvo.common.PadFix.fix(e); // a Sony pad with the wrong key layout (PadFix)
		boolean mouse = (e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
		if (!mouse && isMenuKey(e) && !dolphinMenuOpen()) {
			if (pad != null && pad.isEditMode()) {
				if (e.getAction() == KeyEvent.ACTION_UP) {
					pad.setEditMode(false);
					saveSettings();
				}
				return true;
			}
			if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) showMenu();
			return true;
		}
		// gamepads: Emuvo's assignments (Controls screen, same as the other systems) drive the
		// first GameCube pad / Wii Remote, as the on-screen pad does; Dolphin's own mapping is not used
		if (!dolphinMenuOpen() && GamepadBindings.isGamepadEvent(e)
				&& (e.getAction() == KeyEvent.ACTION_DOWN || e.getAction() == KeyEvent.ACTION_UP)) {
			int code = e.getKeyCode();
			if (GamepadBindings.handles(resolver(), e.getDevice(), code)) {
				int target = resolver().resolve(e.getDevice(), code);
				if (target != GamepadBindings.UNBOUND && e.getRepeatCount() == 0) {
					boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
					int player = app.emuvo.common.PlayerPorts.padPort(e.getDevice());
					if (player == app.emuvo.common.PlayerPorts.NONE) return true; // it waits for a place: plays nobody
					if (player > 0) {
						playerKey(player, target, down); // another player's gamepad: its buttons only
						return true;
					}
					padOne.put(e.getDeviceId(), true); // (CTRL-002) player 1's gamepad: let go of when it goes away
					if (pad != null && pad.gamepadSpecial(target, down, this::padKey)) return true; // 2× / ⋮ menu, turbo, macros, hotkeys
					// Wii: Start (+) held = Select (−), for gamepads whose Select key the phone takes
					if (!wii || !startHold.onTarget(this, target, down, this::padKey)) padKey(target, down);
				}
				return true;
			}
		}
		// everything else: Dolphin's menus
		return super.dispatchKeyEvent(e);
	}

	private GamepadBindings.Resolver padResolver;
	private final StartHold startHold = new StartHold();
	private final android.util.SparseArray<boolean[]> axisKeys = new android.util.SparseArray<>();

	private GamepadBindings.Resolver resolver() {
		if (padResolver == null) {
			padResolver = new GamepadBindings.Resolver(this,
					wii ? Platform.WII : Platform.GAMECUBE,
					libraryGame != null ? libraryGame.key() : null);
		}
		return padResolver;
	}

	@Override
	public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
		if (!dolphinMenuOpen() && ev.isFromSource(InputDevice.SOURCE_JOYSTICK)
				&& ev.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
			// this gamepad's own dead zone, sensitivity and inverted axes (FEATURE-28; none set = as before)
			app.emuvo.common.PadTuning tu = app.emuvo.common.PadTuning.of(this, ev.getDevice());
			float[] l0 = tu.stick(false, ev.getAxisValue(android.view.MotionEvent.AXIS_X), ev.getAxisValue(android.view.MotionEvent.AXIS_Y));
			float[] r0 = tu.stick(true, ev.getAxisValue(android.view.MotionEvent.AXIS_Z), ev.getAxisValue(android.view.MotionEvent.AXIS_RZ));
			int player = app.emuvo.common.PlayerPorts.padPort(ev.getDevice());
			if (player == app.emuvo.common.PlayerPorts.NONE) return true; // it waits for a place
			if (player == 0) padOne.put(ev.getDeviceId(), true); // (CTRL-002)
			if (player > 0) playerStick(player, false, dead(l0[0]), dead(l0[1]));
			else padStick(false, dead(l0[0]), dead(l0[1]));
			// the right stick (C-stick) turns the camera: its sensitivity (Controls → Gamepad)
			float[] rs = app.emuvo.common.GamepadView.scaleStick(dead(r0[0]), dead(r0[1]),
					app.emuvo.common.PadOptions.cameraSens(this, wii ? Platform.WII : Platform.GAMECUBE));
			app.emuvo.common.GamepadView.invertCam(rs); // the game's «invert camera»
			if (player > 0) playerStick(player, true, rs[0], rs[1]);
			else padStick(true, rs[0], rs[1]);
			float hx = ev.getAxisValue(android.view.MotionEvent.AXIS_HAT_X), hy = ev.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y);
			float lt = Math.max(ev.getAxisValue(android.view.MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(android.view.MotionEvent.AXIS_BRAKE));
			float rt = Math.max(ev.getAxisValue(android.view.MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(android.view.MotionEvent.AXIS_GAS));
			boolean[] st = axisKeys.get(ev.getDeviceId());
			if (st == null) axisKeys.put(ev.getDeviceId(), st = new boolean[6]);
			InputDevice d = ev.getDevice();
			axisKey(d, st, 0, hy < -0.5f, KeyEvent.KEYCODE_DPAD_UP);
			axisKey(d, st, 1, hy > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN);
			axisKey(d, st, 2, hx < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT);
			axisKey(d, st, 3, hx > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT);
			axisKey(d, st, 4, tu.triggerDown(lt), GamepadBindings.TRIGGER_L);
			axisKey(d, st, 5, tu.triggerDown(rt), GamepadBindings.TRIGGER_R);
			return true;
		}
		return super.dispatchGenericMotionEvent(ev);
	}

	/** (CTRL-002) the gamepads that played player 1 on this screen (with the on-screen buttons): device id → true */
	private final android.util.SparseBooleanArray padOne = new android.util.SparseBooleanArray();

	/**
	 * (CTRL-002) A gamepad went away (switched off, out of reach, unplugged). Android sends nothing more of its
	 * sticks, so player 1's stick held at that moment stayed held (the character kept running); a remapped button's
	 * release could miss its control too (the device is gone: its assignments are not found). Player 1's controls
	 * are let go of, as when the menu opens; players 2… are let go of by PlayerPorts' listener as before.
	 */
	private void padGone(int deviceId) {
		axisKeys.remove(deviceId);
		if (!padOne.get(deviceId)) return;
		padOne.delete(deviceId);
		startHold.reset(this::padKey);
		releasePad();
		log("dolphin gamepad gone: player 1's buttons and sticks let go");
	}

	private static float dead(float v) {
		return Math.abs(v) < 0.12f ? 0f : v;
	}

	private void axisKey(InputDevice d, boolean[] st, int i, boolean down, int physical) {
		if (st[i] == down) return;
		st[i] = down;
		int target = resolver().resolve(d, physical);
		if (target == GamepadBindings.UNBOUND) return;
		int player = app.emuvo.common.PlayerPorts.padPort(d);
		if (player == app.emuvo.common.PlayerPorts.NONE) return; // it waits for a place
		if (player > 0) playerKey(player, target, down);
		else if (!(pad != null && pad.gamepadSpecial(target, down))) padKey(target, down);
	}

	@Override
	@SuppressWarnings("deprecation")
	public void onBackPressed() {
		if (dolphinMenuOpen()) {
			super.onBackPressed(); // closes Dolphin's (sub)menu
		} else {
			showMenu();
		}
	}

	// ------------------------------------------------------------------ pause menu

	/**
	 * Pause / go on for Emuvo's menu, on a thread of its own in order: Dolphin waits for its CPU
	 * thread, which is busy for seconds while a game boots or a state loads, and the screen stopped
	 * answering meanwhile (back-during-load.sh: «не отвечает», Rogue Squadron III).
	 */
	private final java.util.concurrent.ExecutorService pauseExec = java.util.concurrent.Executors.newSingleThreadExecutor();

	private void setPaused(boolean paused) {
		try {
			pauseExec.execute(() -> setPausedNow(paused));
		} catch (java.util.concurrent.RejectedExecutionException e) {
			// the screen is closing
		}
	}

	private void setPausedNow(boolean paused) {
		try {
			if (paused) {
				if (NativeLibrary.IsRunningAndUnpaused()) {
					NativeLibrary.PauseEmulation(false);
					menuPaused = true;
					log("dolphin engine paused");
				}
			} else if (menuPaused) {
				menuPaused = false;
				// the user's own pause (Dolphin's menu) stays
				if (NativeLibrary.IsRunning() && !EmulationActivity.Companion.getHasUserPausedEmulation()) {
					NativeLibrary.UnPauseEmulation();
					log("dolphin engine resumed");
				}
			}
		} catch (Throwable t) {
			Log.w(TAG, "pause", t);
		}
	}

	private boolean gameRunning() {
		try {
			return NativeLibrary.IsRunning() && NativeLibrary.IsGameMetadataValid();
		} catch (Throwable t) {
			return false;
		}
	}

	private void showMenu() {
		if (closing || stopping || isFinishing()) return;
		if (pauseMenu != null && pauseMenu.isShowing()) return;
		if (resumeLoading) {
			// Dolphin's CPU thread is loading the resume point: pausing now would wait for it on
			// the main thread (back-during-load.sh: «не отвечает»); the menu comes when it is in
			menuAfterResume = true;
			log("dolphin engine menu after the resume point");
			return;
		}
		boolean running = gameRunning();
		String notYet = running ? null : getString(app.emuvo.common.R.string.mb_playeng_not_started);
		// a game under netplay: no save states (both phones must stay the same)
		if (netplayGame) notYet = getString(app.emuvo.common.R.string.mb_net_no_states);
		PauseMenu m = new PauseMenu(this, title, platformTitle);
		m.primary("▶", app.emuvo.common.R.string.mb_pause_continue, null, null);
		// one «Сохранение» for saving and loading (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html)
		m.saves(notYet, slots());
		m.primary("🎮", app.emuvo.common.R.string.mb_pause_controls, null, () -> {
			padResolver = null; // assignments may change there
			EngineMenu.openControls(this, gameId);
		});
		m.primary("⌂", app.emuvo.common.R.string.mb_pause_library, null, this::exitToLibrary);
		if (wii) m.corner("🎮", getString(app.emuvo.common.R.string.mb_wii_mode), this::chooseWiiMode);
		// both phones with the game (mode 5): Dolphin's netplay
		m.player("\uD83C\uDF10", getString(MbNetplay.getActive() ? app.emuvo.common.R.string.mb_net_corner_on
				: app.emuvo.common.R.string.mb_net_corner), getString(app.emuvo.common.R.string.mb_net_corner_note), this::chooseNet);
		// the second phone with the screen plays as player 2 (mode 3)
		app.emuvo.common.ScreenShare.addCorner(m, this, MbDolphinStream.class, wii ? Platform.WII : Platform.GAMECUBE,
				title, wii ? settings.wiiController : null, guestInput);
		// «Телефон как геймпад» (owner, 2026-12-13): another phone plays from a page in its browser (QR code), the next
		// free player
		m.player("\uD83D\uDCF1", getString(app.emuvo.common.R.string.mb_phone_connect),
				getString(app.emuvo.common.R.string.mb_phone_connect_note), () -> app.emuvo.common.PhonePads.show(this, title, pad, guestInput));
		// (owner, 2026-12-13 18:01) the number of places: «−» / «+» / «Авто» beside «Кто играет» in «Игроки»
		m.playersCount(gameId, PLAYERS);
		// FEATURE-71: Undo save / Undo load, only while they can be used
		if (notYet == null) app.emuvo.common.SaveGuard.addUndo(m, this, gameId, this::slotFile, screenStart, this::undoLoad, null);
		// (Dolphin's own menu and settings screens are not offered: Emuvo's menu only, the owner's choice)
		EngineMenu.addCommonItems(m, this, pad, settings, this::saveSettings,
				running ? this::startOver : null,
				"Game: " + title + " · " + platformTitle + " · Dolphin engine" + (running ? " · running" : " · not started yet"),
				null,
				// Settings: this game's settings, read again when back
				() -> {
					if (EngineMenu.openGameSettings(this, gameId)) openedGameSettings = true;
				}, wii ? Platform.WII : Platform.GAMECUBE, "dolphin");
		// the emulation stops while the menu is open; the choice runs before this (PauseMenu
		// dismisses first, the dismiss callback comes after the action)
		m.onDismiss(() -> {
			if (!closing && !stopping && !isFinishing()) setPaused(false);
		});
		// MASTER-02-F01: after a window or screen opened from the menu, the menu again (still paused)
		m.reopenWith(this::showMenu, () -> pad == null || !pad.isEditMode());
		pauseMenu = m;
		releasePad();
		setPaused(true);
		m.show(); // logs "pause menu <title>" (MBTEST, debug builds)
	}

	/** The pause menu is open or one of its windows / screens is (MASTER-02-F01): the game stays paused. */
	private boolean menuHeld() {
		return pauseMenu != null && pauseMenu.isHeld();
	}

	/**
	 * Start over. Dolphin 2609 offers the app no reset (only Stop), so the game is stopped like for
	 * Library and the same game screen opens again once this one is gone (onDestroy): a new screen
	 * meeting the old emulation in this process would resume it instead of booting.
	 */
	private void startOver() {
		if (stopping || closing) return;
		if (app.emuvo.common.GameSwitcher.startOver(this, gameId, this::exitToLibrary)) return;
		restart = true;
		log("dolphin engine start over");
		deleteAutoState();
		exitToLibrary();
	}

	/** Dolphin's key of «Dual Core» (Settings → GameCube / Wii → Performance; the game's own in «Настройки игры») */
	private static final String DUAL_CORE = "Dolphin|Core|CPUThread";
	/** a restart turning «Dual Core» off: the next start says so (the game's id) */
	private static final String DUAL_CORE_NOTE = "mb_dual_core_off_note";
	private boolean singleCoreRestart;
	private android.app.Dialog gfxWindow;

	/** «Dual Core» as this game was started with (true when it was not sent) */
	private boolean dualCoreOn() {
		String[] kv = getIntent().getStringArrayExtra(GameExtras.CORE_OPTIONS);
		if (kv != null) for (int i = 0; i + 1 < kv.length; i += 2) if (DUAL_CORE.equals(kv[i])) return !"false".equals(kv[i + 1]);
		return true;
	}

	/**
	 * (owner's photo, 2026-12-15 19:33; «Енгіз» EMUVO_DOLPHIN_GFX_ERROR.html) Dolphin's «GFX FIFO: Unknown Opcode … Turn off
	 * "Dual Core"» as Emuvo's window: what happened, «Продолжить так» (as Dolphin's OK) and «Выключить Dual Core и
	 * перезапустить» (this game's «Dual Core» off, the game started again). When «Dual Core» is off already: «Сообщить о
	 * проблеме». Dolphin's thread waits until {@code release} runs (its alert's answer). Main thread.
	 */
	void gfxError(String detail, Runnable release) {
		log("dolphin gfx error: " + detail + " dualCore=" + dualCoreOn());
		if (gfxWindow != null && gfxWindow.isShowing()) {
			release.run(); // one window: Dolphin's next ones are answered at once
			return;
		}
		final boolean on = dualCoreOn();
		final String game = title != null ? title : "";
		android.app.Dialog d = new android.app.Dialog(this);
		app.emuvo.common.GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		gfxWindow = d;
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		TextView t = app.emuvo.common.PlayersUi.label(this, getString(on ? R.string.mb_dolphin_gfx_text : R.string.mb_dolphin_gfx_again), 13.5f, false);
		t.setTextColor(0xFFC9CEDB);
		t.setLineSpacing(0, 1.15f);
		t.setTag("mb_gfx_text");
		box.addView(t);
		TextView tech = app.emuvo.common.PlayersUi.label(this, detail, 11.5f, false);
		tech.setTypeface(android.graphics.Typeface.MONOSPACE);
		tech.setTextColor(0xFF8E97AA);
		int p = app.emuvo.common.PlayersUi.dp(this, 10);
		tech.setPadding(p, p * 4 / 5, p, p * 4 / 5);
		android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
		g.setColor(0x38000000);
		g.setCornerRadius(p);
		tech.setBackground(g);
		tech.setTextIsSelectable(false);
		LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		tl.topMargin = p;
		box.addView(tech, tl);
		final boolean[] answered = {false};
		Runnable answer = () -> {
			if (answered[0]) return;
			answered[0] = true;
			release.run();
		};
		TextView keep = app.emuvo.common.PlayersUi.button(this, getString(R.string.mb_dolphin_gfx_continue), false, () -> {
			log("dolphin gfx error: continue");
			answer.run();
			d.dismiss();
		});
		keep.setTag("mb_gfx_continue");
		TextView fix = app.emuvo.common.PlayersUi.lightButton(this, getString(on ? R.string.mb_dolphin_gfx_fix : app.emuvo.common.R.string.mb_report_title), () -> {
			answer.run();
			if (on) {
				log("dolphin gfx error: dual core off, start over");
				turnDualCoreOff();
				showRestarting(d, box, game);
				handler.postDelayed(() -> {
					d.dismiss();
					singleCoreRestart = true;
					startOver();
				}, 900);
			} else {
				log("dolphin gfx error: report");
				d.dismiss();
				EngineMenu.report(this, "Game: " + title + " · " + platformTitle + " · Dolphin engine · " + detail + " · Dual Core off");
			}
		});
		fix.setTag("mb_gfx_fix");
		LinearLayout acts = new LinearLayout(this);
		acts.setOrientation(LinearLayout.HORIZONTAL);
		LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
		LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f);
		a2.setMarginStart(app.emuvo.common.PlayersUi.dp(this, 8));
		acts.addView(keep, a1);
		acts.addView(fix, a2);
		LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		al.topMargin = app.emuvo.common.PlayersUi.dp(this, 14);
		box.addView(acts, al);
		app.emuvo.common.PauseMenu.dress(d, getString(R.string.mb_dolphin_gfx_title), game + (platformTitle != null ? " \u00B7 " + platformTitle : ""), box, false, 560);
		d.setCancelable(false);
		d.setOnDismissListener(x -> {
			answer.run();
			if (gfxWindow == d) gfxWindow = null;
		});
		d.show();
	}

	/** this game's «Dual Core» off in its own settings (the next start, from here or the library, without it) */
	private void turnDualCoreOff() {
		if (settings != null) {
			if (settings.coreOptions == null) settings.coreOptions = new java.util.LinkedHashMap<>();
			settings.coreOptions.put(DUAL_CORE, "false");
			saveSettings();
		}
		if (gameId != null) MbBridge.prefs(this).edit().putString(DUAL_CORE_NOTE, gameId).commit();
	}

	/** the window while the game starts again: «Dual Core» off for this game, the saves stay */
	private void showRestarting(android.app.Dialog d, LinearLayout box, String game) {
		box.removeAllViews();
		box.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
		android.widget.ProgressBar pb = new android.widget.ProgressBar(this);
		pb.setIndeterminate(true);
		pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFF2F4F8));
		int s = app.emuvo.common.PlayersUi.dp(this, 34);
		box.addView(pb, new LinearLayout.LayoutParams(s, s));
		TextView n = app.emuvo.common.PlayersUi.label(this, getString(R.string.mb_dolphin_gfx_off), 16, true);
		n.setGravity(android.view.Gravity.CENTER);
		LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		nl.topMargin = app.emuvo.common.PlayersUi.dp(this, 12);
		box.addView(n, nl);
		TextView w = app.emuvo.common.PlayersUi.label(this, getString(R.string.mb_dolphin_gfx_off_note), 13, false);
		w.setGravity(android.view.Gravity.CENTER);
		LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		wl.topMargin = app.emuvo.common.PlayersUi.dp(this, 4);
		box.addView(w, wl);
	}

	/** Save or load: Dolphin's slots 1-3, each shown as used or empty. */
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
					() -> slotNow(true, which), () -> chooseSlot(true));
		} else {
			slotNow(false, which);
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
							app.emuvo.common.SaveVault.enforceLock(MbDolphinActivity.this, gameId, slot, g);
							app.emuvo.common.SaveVault.Result r = app.emuvo.common.SaveVault.beforeOverwrite(MbDolphinActivity.this, gameId, slot, g);
							log("test slot save " + slot + " guard " + r);
							if (r == app.emuvo.common.SaveVault.Result.OK || r == app.emuvo.common.SaveVault.Result.NOTHING) runOnUiThread(() -> slotNowTest(true, slot - 1));
						}).start();
						break;
					case "load": runOnUiThread(() -> slotNowTest(false, slot - 1)); break;
					// (EMUVO_DOLPHIN_GFX_ERROR.html test) Dolphin's «GFX FIFO» alert as it arrives: Emuvo's window
					case "gfx": runOnUiThread(() -> gfxError("GFX FIFO: Unknown Opcode (0x18 @ 0x0, preprocess=false) [test]",
							() -> log("dolphin gfx error released"))); break;
					case "undosave":
						new Thread(() -> log("test slot undosave " + slot + " "
								+ app.emuvo.common.SaveVault.undoSave(MbDolphinActivity.this, gameId, slot, slotFile(slot)))).start();
						break;
					case "undoload":
						undoLoad(ok -> {
							boolean all = ok && app.emuvo.common.SaveVault.restoreBeforeLoad(MbDolphinActivity.this, gameId);
							log("test slot undoload " + all);
						});
						break;
					case "speed": { int pc = i.getIntExtra("percent", 100); runOnUiThread(() -> { if (pad != null) pad.speedForTest(pc); }); break; }
					case "rate": { float f = 0; try { f = NativeLibrary.MbGetFps(); } catch (Throwable ignored) { } log("dolphin rate fps " + f); break; }
					case "menu": runOnUiThread(() -> showMenu()); break;
					// (tools/ci/play-crashes.sh) the game draws on while Android has taken the window away
					case "blindrun": new Thread(() -> { NativeLibrary.UnPauseEmulation(); log("dolphin blind run, surface " + NativeLibrary.HasSurface()); }).start(); break;
					case "blindstop": new Thread(() -> { NativeLibrary.PauseEmulation(false); log("dolphin blind stop"); }).start(); break;
					default:
				}
			}
		};
		app.emuvo.common.PlatformUi.registerExported(this, fpTestReceiver, new android.content.IntentFilter("app.emuvo.test.DOLPHIN"));
	}

	private void unregisterFpTestReceiver() {
		if (fpTestReceiver == null) return;
		try {
			unregisterReceiver(fpTestReceiver);
		} catch (RuntimeException ignored) {
		}
		fpTestReceiver = null;
	}

	/** Dolphin's slot of the Undo Load restore point (FEATURE-71), not one of the menu's three */
	private static final int UNDO_SLOT = 8;
	private static final String ENGINE_ID = "dolphin";
	/** this screen's start: an Undo Load line is offered for loads made on it (FEATURE-71) */
	private final long screenStart = System.currentTimeMillis();

	/** A menu slot's (1-based) state file: StateSaves/&lt;game id&gt;.s&lt;slot-1&gt; (as deleteAutoState). */
	private File slotFile(int slot) {
		String dir = MbBridge.userDirectory;
		String id = MbBridge.gameId();
		if (dir == null || id == null || id.isEmpty()) return null;
		return new File(dir, "StateSaves/" + id + String.format(java.util.Locale.ROOT, ".s%02d", slot - 1));
	}

	/** Undo Load (FEATURE-71): Dolphin loads the restore point slot (it gives no word back). */
	private void undoLoad(app.emuvo.common.SaveGuard.Done done) {
		if (!gameRunning() || !MbBridge.hasState(UNDO_SLOT)) {
			done.done(false);
			return;
		}
		new Thread(() -> {
			NativeLibrary.LoadState(UNDO_SLOT);
			log("dolphin engine undo load");
			done.done(true);
		}, "mb-dolphin-undo-load").start();
	}

	/** Debug test: as the menu, the question answered. */
	private void slotNowTest(boolean save, int which) {
		boolean was = app.emuvo.common.Prefs.of(this).getBoolean(app.emuvo.common.StateConfirm.PREF, false);
		app.emuvo.common.Prefs.of(this).edit().putBoolean(app.emuvo.common.StateConfirm.PREF, true).commit();
		slotNow(save, which);
		app.emuvo.common.Prefs.of(this).edit().putBoolean(app.emuvo.common.StateConfirm.PREF, was).commit();
	}

	/** Saves into / loads from a menu slot (0-based) after the questions. */
	private void slotNow(boolean save, int which) {
					app.emuvo.common.StateConfirm.run(this, save, MbBridge.hasState(which), which + 1, () -> {
						if (!gameRunning()) return;
						if (save) {
							// Dolphin saves on its own thread; its on-screen message is off, Emuvo tells
							long before = slotTime(which);
							NativeLibrary.SaveState(which);
							log("dolphin engine state save slot " + which);
							final int slot = which;
							new Thread(() -> {
								// waits for Dolphin's save tasks, then the slot's time says if it was written
								boolean ok = slotTime(slot) > before;
								app.emuvo.common.SaveGuard.saved(this, gameId, slot + 1, slotFile(slot + 1), ENGINE_ID, ok);
								app.emuvo.common.MbNotice.show(this, getString(ok
										? app.emuvo.common.R.string.mb_notice_saved_slot
										: app.emuvo.common.R.string.mb_notice_save_failed, slot + 1));
								handler.post(this::savesChanged);
							}, "mb-dolphin-save").start();
						} else if (!MbBridge.hasState(which)) {
							app.emuvo.common.MbNotice.show(MbDolphinActivity.this, R.string.mb_dolphin_no_state);
						} else {
							// off the main thread (a big state took seconds: «не отвечает»)
							final int slot = which;
							new Thread(() -> {
								// FEATURE-71: the session as it is now into the restore point slot first
								long was = slotTime(UNDO_SLOT);
								NativeLibrary.SaveState(UNDO_SLOT);
								boolean point = slotTime(UNDO_SLOT) > was && gameId != null
										&& app.emuvo.common.SaveVault.noteBeforeLoad(this, gameId, slot + 1, "engine-slot-" + UNDO_SLOT);
								log("dolphin engine restore point " + point);
								NativeLibrary.LoadState(slot);
								log("dolphin engine state load slot " + slot);
								handler.post(() -> app.emuvo.common.MbNotice.show(this,
										getString(app.emuvo.common.R.string.mb_notice_loaded_slot, slot + 1)));
							}, "mb-dolphin-load").start();
						}
					});
	}

	/** Time of a slot's state (0 = none); waits for Dolphin's save tasks. */
	private static long slotTime(int slot) {
		try {
			return NativeLibrary.GetUnixTimeOfStateSlot(slot);
		} catch (Throwable t) {
			return 0;
		}
	}

	// ------------------------------------------------------------------ leaving

	/**
	 * Library: the resume point is written (not for Start over), then Dolphin stops the game
	 * (memory cards and NAND written), then the screen closes.
	 */
	private void exitToLibrary() {
		if (stopping || closing) return;
		stopping = true;
		boolean uninitialized;
		try {
			uninitialized = NativeLibrary.IsUninitialized();
		} catch (Throwable t) {
			uninitialized = true;
		}
		if (uninitialized) {
			finish();
			return;
		}
		if (!restart && resumeChecked && !resumeLoading && gameRunning()) {
			// the game stays paused (the menu's dismiss does not resume it while stopping)
			releasePad();
			handler.postDelayed(leaveSaveTimeout, AUTO_SAVE_WAIT_MS);
			autoSave("leave", this::stopEmulation);
			return;
		}
		stopEmulation();
	}

	private void stopEmulation() {
		handler.removeCallbacks(leaveSaveTimeout);
		if (stopRequested || closing) return;
		stopRequested = true;
		log("dolphin engine stop");
		diag("stop requested");
		// when the game has stopped Dolphin calls NativeLibrary.finishEmulationActivity -> finish()
		NativeLibrary.StopEmulation();
		handler.postDelayed(stopTimeout, STOP_TIMEOUT_MS);
	}

	// ------------------------------------------------------------------ QA-001 diagnostics (debug builds)
	// A Wii exit to the library crashed in a GPU thread created AFTER finish (null window). Dolphin's
	// EmulationFragment boots a new emulation (NativeLibrary.Run on a "NativeEmulation" thread)
	// whenever the core is uninitialized and onResume / surfaceChanged comes — which it is again after
	// StopEmulation. These lines show which event, if any, does that in a closing screen. Logging
	// only: nothing here changes what happens (and nothing here waits on the main thread: TC09 §4).

	private static final long DIAG_SESSION = android.os.SystemClock.uptimeMillis();
	private boolean diagSurfaceHooked;

	private void diag(String what) {
		if (!app.emuvo.common.BuildConfig.DEBUG) return;
		String st;
		try {
			// TC09 §4: HasSurface takes Dolphin's surface lock, which its video thread holds while it changes the
			// surface or compiles shaders: read from the main thread (this screen's surface callbacks) it held the
			// main thread for seconds — the ANRs of PHONE 08 (main thread stacks: NativeLibrary.HasSurface ←
			// diag ← surfaceChanged). On the main thread only the lock-free states are read.
			boolean main = Looper.myLooper() == Looper.getMainLooper();
			st = "uninit=" + NativeLibrary.IsUninitialized() + " running=" + NativeLibrary.IsRunning()
					+ " surface=" + (main ? "(not read on the main thread)" : String.valueOf(NativeLibrary.HasSurface()));
		} catch (Throwable e) {
			st = "core state ? (" + e.getClass().getSimpleName() + ")";
		}
		Log.d("MBTEST", "dolphin diag " + what + " | screen " + Integer.toHexString(System.identityHashCode(this))
				+ " session " + DIAG_SESSION + " finishing=" + isFinishing() + " closing=" + closing
				+ " stopRequested=" + stopRequested + " " + st + " thread=" + Thread.currentThread().getName());
		if (closing || stopRequested) {
			// an event in a screen that is going away: who called it
			StringBuilder b = new StringBuilder("dolphin diag stack (" + what + "):");
			StackTraceElement[] tr = new Throwable().getStackTrace();
			for (int i = 1; i < Math.min(tr.length, 14); i++) b.append("\n    at ").append(tr[i]);
			Log.d("MBTEST", b.toString());
		}
		if (!diagSurfaceHooked) hookSurfaceDiag();
	}

	/** Logs the game surface's events next to Dolphin's own callback (added, not replaced). */
	private void hookSurfaceDiag() {
		android.view.SurfaceView sv = findSurface(getWindow().getDecorView());
		if (sv == null) return;
		diagSurfaceHooked = true;
		sv.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
			@Override
			public void surfaceCreated(android.view.SurfaceHolder h) {
				diag("surface created");
			}

			@Override
			public void surfaceChanged(android.view.SurfaceHolder h, int format, int w, int hh) {
				diag("surface changed " + w + "x" + hh);
			}

			@Override
			public void surfaceDestroyed(android.view.SurfaceHolder h) {
				diag("surface destroyed");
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

	/**
	 * For 8 s after finish: a "NativeEmulation" thread (Dolphin's boot thread) not seen at finish
	 * is a new emulation in the closing process — logged with its stack and the core's state.
	 */
	private void diagWatchAfterFinish() {
		if (!app.emuvo.common.BuildConfig.DEBUG) return;
		final java.util.Set<Long> before = new java.util.HashSet<>();
		for (Thread t : Thread.getAllStackTraces().keySet()) before.add(t.getId());
		diag("finish");
		Thread w = new Thread(() -> {
			long end = android.os.SystemClock.uptimeMillis() + 8000;
			boolean wasUninit = true;
			while (android.os.SystemClock.uptimeMillis() < end) {
				for (java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
					Thread t = e.getKey();
					if (before.contains(t.getId()) || !"NativeEmulation".equals(t.getName())) continue;
					before.add(t.getId());
					StringBuilder b = new StringBuilder("dolphin diag NEW emulation thread after finish: " + t.getId());
					for (StackTraceElement el : e.getValue()) b.append("\n    at ").append(el);
					Log.d("MBTEST", b.toString());
				}
				boolean un;
				try {
					un = NativeLibrary.IsUninitialized();
				} catch (Throwable ex) {
					return;
				}
				if (un != wasUninit) Log.d("MBTEST", "dolphin diag core " + (un ? "uninitialized" : "BOOTING/RUNNING")
						+ " after finish (" + (8000 - (end - android.os.SystemClock.uptimeMillis())) + " ms)");
				wasUninit = un;
				try {
					Thread.sleep(50);
				} catch (InterruptedException ex) {
					return;
				}
			}
			Log.d("MBTEST", "dolphin diag watch after finish done");
		}, "mb-dolphin-diag");
		w.setDaemon(true);
		w.start();
	}

	private void stopTimedOut() {
		Log.w(TAG, "Dolphin did not stop in " + STOP_TIMEOUT_MS + " ms");
		wedged = true;
		finish();
	}

	@Override
	public void finish() {
		handler.removeCallbacks(stopTimeout);
		if (!closing) {
			closing = true;
			log("dolphin engine finish");
			diagWatchAfterFinish();
			// started on its own (shortcut, test, a killed library): open the library under it
			if (isTaskRoot() && !restart) {
				try {
					AppScreens.openLibrary(this);
				} catch (Exception e) {
					Log.w(TAG, "library", e);
				}
			}
		}
		super.finish();
	}

	/** The Emuvo folder takes Dolphin's saves (memory cards, NAND, states) again. */
	private void savesChanged() {
		try {
			DataChanged.notify(getApplicationContext(), "dolphin");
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
		java.io.File f = slotFile(slot);
		if (a == app.emuvo.common.PadPlus.HK_QUICK_SAVE) app.emuvo.common.SaveGuard.beforeSave(this, gameId, slot, f, () -> slotNow(true, slot - 1), () -> chooseSlot(true));
		else if (f != null && f.isFile()) slotNow(false, slot - 1);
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
		unregisterFpTestReceiver();
		diag("destroy");
		// made again on rotation: the next screen shows its own until the title is known; once the
		// game has started, this one is simply done
		if (loading != null) {
			if (titleSeen) loading.hide();
			else if (loading != currentLoading) loading.dispose();
		}
		MbBridge.setScreen(null);
		if (perf != null) perf.stop();
		handler.removeCallbacks(stopTimeout);
		handler.removeCallbacks(leaveSaveTimeout);
		handler.removeCallbacks(resumeCheck);
		stateWait.shutdown(); // a save still being waited for is logged, nothing more
		if (pauseMenu != null && pauseMenu.isShowing()) {
			closing = true; // no unpause from the dismiss callback
			pauseMenu.dismiss();
		}
		pauseExec.shutdown();
		boolean leaving = isFinishing(); // false when Android recreates the screen (rotation)
		if (leaving && !netRestart && MbNetplay.getActive() && streamScreen == this) {
			MbNetplay.close();
			app.emuvo.common.LanGames.unregister(this, netNsd);
			netNsd = null;
		}
		if (leaving && streamScreen == this) {
			app.emuvo.common.ScreenShare.stop(this);
			streamScreen = null;
			playersOn = 0;
		}
		super.onDestroy();
		if (!leaving) return;
		savesChanged();
		if (gameId != null) PlayingMarker.set(this, gameId, false);
		EngineSession.DOLPHIN.closed(this);
		if (restart && !wedged) {
			Intent again = new Intent(getIntent());
			again.removeExtra(EXTRA_SELECTED_GAMES); // filled again from mb_game_path / mb_game_uri
			again.putExtra(EXTRA_SKIP_RESUME, true); // the game starts from the beginning
			if (singleCoreRestart) {
				// (EMUVO_DOLPHIN_GFX_ERROR.html) the options this screen was started with, «Dual Core» off
				String[] kv = again.getStringArrayExtra(GameExtras.CORE_OPTIONS);
				if (kv != null) {
					kv = kv.clone();
					boolean set = false;
					for (int i = 0; i + 1 < kv.length; i += 2) if (DUAL_CORE.equals(kv[i])) {
						kv[i + 1] = "false";
						set = true;
					}
					if (!set) {
						kv = java.util.Arrays.copyOf(kv, kv.length + 2);
						kv[kv.length - 2] = DUAL_CORE;
						kv[kv.length - 1] = "false";
					}
					again.putExtra(GameExtras.CORE_OPTIONS, kv);
				}
			}
			again.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
			android.content.Context app = getApplicationContext();
			new Handler(Looper.getMainLooper()).postDelayed(() -> {
				try {
					app.startActivity(again);
				} catch (Exception e) {
					Log.w(TAG, "start over", e);
				}
			}, 300);
		}
		if (wedged) {
			// the old game still runs in this process: the next game needs a fresh one
			handler.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 500);
		}
	}

	/**
	 * Debug builds: Dolphin's own log (boot, video, disc, IOS) goes to logcat (tag Dolphin…), so a
	 * phone log shows why a game stays black. Written once; a Logger.ini of the user's is kept.
	 */
	private static void debugLogger(String userDir) {
		File ini = new File(userDir, "Config/Logger.ini");
		if (ini.exists()) return;
		//noinspection ResultOfMethodCallIgnored
		ini.getParentFile().mkdirs();
		String[] logs = {"BOOT", "CORE", "COMMON", "VIDEO", "HOST_GPU", "DVDINTERFACE", "DISCIO", "IOS",
				"IOS_ES", "IOS_FS", "OSREPORT", "OSREPORT_EE", "OSREPORT_HLE", "SERIALINTERFACE", "AUDIO",
				"DSPHLE", "VIDEOINTERFACE", "PROCESSORINTERFACE", "EXPANSIONINTERFACE", "MASTER_LOG"};
		StringBuilder b = new StringBuilder("[Options]\nVerbosity = 4\nWriteToConsole = True\nWriteToFile = True\n[Logs]\n");
		for (String l : logs) b.append(l).append(" = True\n");
		try (java.io.FileOutputStream out = new java.io.FileOutputStream(ini)) {
			out.write(b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
		} catch (Exception e) {
			Log.w("MbDolphin", "Logger.ini", e);
		}
	}
}
