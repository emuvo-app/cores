/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;
import android.view.WindowManager;

import java.io.BufferedInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingDeque;

/**
 * «Второй телефон с экраном» (owner, 2026-11-28, mode 3): the game's screen goes to another phone
 * on the same Wi-Fi or hotspot, which shows it and plays as the next player (libretro: its buttons
 * come in through PhonePadServer, like a phone used as a gamepad; the other engines: on the stream's
 * own socket, handed to {@link #input}). The screen is captured with Android's
 * screen capture (MediaProjection, the person agrees in Android's own window), encoded to H.264 and
 * sent over TCP: to every phone watching (owner, 2026-12-13: as many as the game has players — each plays the next
 * free player), a PIN shown on this phone lets them in. Found on the network
 * by its NSD name ({@link StreamProtocol#SERVICE_TYPE}).
 *
 * Runs in the game's process, as a foreground service while the screen is captured (Android 6–9 only; the
 * game's own picture on 8+ needs neither): each engine declares its own subclass in its process
 * (the static state below is that process's).
 */
public abstract class StreamHost extends Service {
	private static final String TAG = "MBTEST";
	public static final String EXTRA_CODE = "code", EXTRA_DATA = "data";
	/**
	 * (owner 2026-12-19 23:27 «миракаст сияқты, тв приложениенің ішінде, вай фай арқылы») the stream of a screen of the
	 * app's own: a 1280×720 display made here (a «presentation» display, as a Miracast TV is), shown on the TV's
	 * Emuvo. The phone's TV library (MainActivityCast) and every game's picture (SecondScreen) go onto it.
	 */
	public static final String EXTRA_OWN_DISPLAY = "own_display";
	/** that display's id while it runs, else -1 */
	public static volatile int ownDisplayId = -1;
	/** the name of that display (a game screen on it sends its sound to the TV: {@link AudioRelay}) */
	public static final String OWN_DISPLAY_NAME = "Emuvo TV";
	private boolean ownDisplay;
	/** (in a game's process) only its sound, to the app's own TV stream ({@link AudioRelay}) */
	public static final String EXTRA_AUDIO_RELAY = "audio_relay";
	private volatile boolean relaying;
	private volatile Socket relaySocket;
	private static final String CHANNEL = "mb_stream";

	/** the running service (one per game screen), or null */
	public static volatile StreamHost instance;
	/** what the game screen tells the viewer: platform id, the gamepad server's port and key (port 0:
	 * the viewer's buttons come on the stream, to {@link #input}), title */
	public static volatile String platformId = "", padKey = "", title = "";
	public static volatile int padPort;
	/** the game phone's Wii controller (RetroSettings.WII_*), told to the viewer; null: not Wii */
	public static volatile String wiiMode;
	/** the game's picture on the screen, as fractions {left, top, right, bottom} */
	static volatile float[] crop = {0, 0, 1, 1};
	/**
	 * The game's own picture as the stream's source (owner, 2026-12-11 23:00): the engine's drawing surface, copied
	 * frame by frame (PixelCopy, Android 8+) — only the game, never this phone's on-screen buttons, menus or
	 * notifications, and no screen-capture question. Null: the whole screen is captured (MediaProjection) as before.
	 * Set by the game screen before the service starts; {@link #sourceRect} is the picture inside it (view pixels).
	 */
	public static volatile android.view.SurfaceView source;
	/** the game's sound for the stream (the engine's samples), or null: the stream is picture only */
	public static volatile AudioSource audioSource;

	/** The game's sound as the engine makes it (stereo 16-bit): copied only while {@link #tap} is on. */
	public interface AudioSource {
		void tap(boolean on);

		/** samples per second (0: not known yet) */
		int rate();

		/** the samples since the last read, interleaved left/right: the number of frames */
		int read(short[] stereo);
	}
	public static volatile android.graphics.Rect sourceRect;
	/** told on the main thread: a viewer came (true) or left (false) */
	public static volatile Listener listener;
	/** the viewer's buttons when {@link #padPort} is 0, called on the stream's thread */
	public static volatile Input input;

	public interface Listener {
		void onViewer(boolean connected, String name);
	}

	/**
	 * A viewer's buttons (the engine gives them to that viewer's player). {@code who}: the viewer ("stream:N"), its
	 * player from PlayerPorts; an engine that has one player 2 only keeps the methods without it.
	 */
	public interface Input {
		/** a RetroPad key code of GamepadView's layout of the platform */
		void onKey(int keyCode, boolean pressed);

		/** x, y in -1..1, y positive = down */
		void onStick(boolean right, float x, float y);

		/** the viewer left: let go of everything */
		void onGone();

		default void onKey(String who, int keyCode, boolean pressed) {
			onKey(keyCode, pressed);
		}

		default void onStick(String who, boolean right, float x, float y) {
			onStick(right, x, y);
		}

		default void onGone(String who) {
			onGone();
		}
	}

	/** the most phones watching at once (one for each player of the game besides this phone, at most) */
	public static final int MAX_VIEWERS = 7;

	private final String pin = String.format(java.util.Locale.ROOT, "%04d", new java.security.SecureRandom().nextInt(10000));
	/** C-008: wrong PINs lock the hello for a while (a 4-digit PIN cannot be tried through) */
	private final PinGuard pinGuard = new PinGuard();
	private MediaProjection projection;
	private VirtualDisplay display;
	private MediaCodec encoder;
	private ServerSocket server;
	/** the phones watching, in the order they came */
	private final java.util.concurrent.CopyOnWriteArrayList<Viewer> viewers = new java.util.concurrent.CopyOnWriteArrayList<>();
	private final java.util.concurrent.atomic.AtomicInteger viewerSeq = new java.util.concurrent.atomic.AtomicInteger();
	private volatile byte[] config;
	private volatile boolean running;
	private NsdManager.RegistrationListener nsd;
	private int width, height;
	/** (owner, 2026-12-12) the viewer's choice: 0 fast (960 px, 5 Mbit/s), 1 balanced (1280, 8), 2 high (1920, 15) */
	private volatile int quality;
	/** each start of the picture's encoding: a copy loop or an encoder thread of an earlier one stops */
	private volatile int videoGen;
	private android.view.SurfaceView copySource;

	/** (owner 2026-12-17, EMUVO_STREAM_QUALITY_POPUP.html) 0 540p, 1 720p, 2 1080p, 3 1440p (a viewer of an older Emuvo
	 *  sends 0–2, the same sizes as before) */
	public static final int QUALITIES = 4;

	static int maxSide(int q) {
		return q >= 3 ? 2560 : q == 2 ? 1920 : q == 1 ? 1280 : StreamProtocol.MAX_SIDE;
	}

	static int bitrate(int q) {
		int b = q >= 3 ? 25_000_000 : q == 2 ? 15_000_000 : q == 1 ? 8_000_000 : StreamProtocol.BITRATE;
		return fps30 ? b * 6 / 10 : b;
	}

	/** This phone's H.264 encoder takes a 16:9 picture with this long side at 60 pictures a second. */
	static boolean encoderTakes(int side) {
		if (side <= 1920) return true;
		int h = side * 9 / 16;
		try {
			for (MediaCodecInfo i : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
				if (!i.isEncoder()) continue;
				for (String t : i.getSupportedTypes()) {
					if (!MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(t)) continue;
					MediaCodecInfo.VideoCapabilities v = i.getCapabilitiesForType(t).getVideoCapabilities();
					if (v != null && v.areSizeAndRateSupported(side, h, 60)) return true;
				}
			}
		} catch (RuntimeException ignored) {
		}
		return false;
	}

	/** (owner 2026-12-17 «иә») the viewer's network or decoder cannot keep up even at the lowest size: 30 pictures a second
	 *  (Emuvo decides it by itself, the viewer asks for it: "fps 30" / "fps 60") */
	private static volatile boolean fps30;
	private android.net.wifi.WifiManager.WifiLock wifi;
	private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

	/** The first phone watching now (its name), or null (owner, 2026-12-13: «Игроки» of every engine shows it). */
	public static String viewerName() {
		StreamHost s = instance;
		if (s != null) for (Viewer v : s.viewers) return v.name;
		return null;
	}

	/** A viewer's name by its key ("stream:N"), or null. */
	public static String viewerName(String who) {
		StreamHost s = instance;
		if (s != null) for (Viewer v : s.viewers) if (v.key.equals(who)) return v.name;
		return null;
	}

	/** The keys ("stream:N") of the phones watching now, in the order they came (the stream window: who plays which player). */
	public static java.util.List<String> viewerKeys() {
		java.util.List<String> l = new java.util.ArrayList<>();
		StreamHost s = instance;
		if (s != null) for (Viewer v : s.viewers) l.add(v.key);
		return l;
	}

	/** The names of the phones watching now, in the order they came (empty: none). */
	public static java.util.List<String> viewerNames() {
		java.util.List<String> l = new java.util.ArrayList<>();
		StreamHost s = instance;
		if (s != null) for (Viewer v : s.viewers) l.add(v.name);
		return l;
	}

	/** a frame, a codec setup or a line to every phone watching */
	private void sendAll(int flags, long pts, byte[] data) {
		for (Viewer v : viewers) v.send(flags, pts, data);
	}

	public static String pin() {
		StreamHost s = instance;
		return s != null ? s.pin : null;
	}

	public static boolean hasViewer() {
		StreamHost s = instance;
		return s != null && !s.viewers.isEmpty();
	}

	/** stops this process's screen stream, if one runs */
	public static void stop(Context c) {
		StreamHost s = instance;
		if (s != null) c.stopService(new Intent(c, s.getClass()));
	}

	/** the game's picture moved (rotation, layout): the viewer crops anew */
	public static void setCrop(float l, float t, float r, float b) {
		crop = new float[]{l, t, r, b};
		StreamHost s = instance;
		if (s != null) s.sendAll(StreamProtocol.FLAG_INFO, 0, cropLine().getBytes(StandardCharsets.UTF_8));
	}

	/** an INFO line to the viewer now (e.g. "wii MODE") */
	public static void sendInfo(String line) {
		StreamHost s = instance;
		if (s != null) s.sendAll(StreamProtocol.FLAG_INFO, 0, line.getBytes(StandardCharsets.UTF_8));
	}

	private static String cropLine() {
		StreamHost h = instance;
		float[] c = h != null && h.copying ? (h.content != null ? h.content : new float[]{0, 0, 1, 1}) : crop;
		return String.format(java.util.Locale.ROOT, "crop %.4f %.4f %.4f %.4f", c[0], c[1], c[2], c[3]);
	}

	@Override
	public IBinder onBind(Intent intent) {
		return null;
	}

	@Override
	public int onStartCommand(Intent intent, int flags, int startId) {
		if (intent == null || running) return START_NOT_STICKY;
		// the last quality a viewer chose (the next viewer asks for its own; the same one needs no restart)
		quality = Math.max(0, Math.min(QUALITIES - 1, getSharedPreferences("mb_stream", MODE_PRIVATE).getInt("quality", 0)));
		while (quality > 0 && !encoderTakes(maxSide(quality))) quality--;
		fps30 = false;
		if (intent.getBooleanExtra(EXTRA_AUDIO_RELAY, false)) {
			startRelay();
			return START_NOT_STICKY;
		}
		if (intent.getBooleanExtra(EXTRA_OWN_DISPLAY, false) && Build.VERSION.SDK_INT >= 26) {
			running = true;
			instance = this;
			ownDisplay = true;
			wifi = StreamProtocol.wifiLock(this);
			try {
				startOwnDisplay();
				startServer();
				AudioRelay.listen(this);
				audioSource = AudioRelay.SOURCE;
				Log.d(TAG, "stream: own display " + ownDisplayId + " " + width + "x" + height + " port " + StreamProtocol.VIDEO_PORT);
			} catch (Exception e) {
				Log.w(TAG, "stream: own display failed", e);
				stopSelf();
			}
			return START_NOT_STICKY;
		}
		android.view.SurfaceView src = source;
		if (src != null && Build.VERSION.SDK_INT >= 26 && !intent.hasExtra(EXTRA_DATA)) {
			// the game's own picture: no screen capture, so no capture service type either (the game screen is in
			// front the whole time; the stream ends with it)
			running = true;
			instance = this;
			wifi = StreamProtocol.wifiLock(this);
			try {
				startCopy(src);
				startServer();
				register();
				Log.d(TAG, "stream: on (game picture) " + width + "x" + height + " port " + StreamProtocol.VIDEO_PORT + (BuildConfig.DEBUG ? " pin " + pin : ""));
			} catch (Exception e) {
				Log.w(TAG, "stream: start failed", e);
				stopSelf();
			}
			return START_NOT_STICKY;
		}
		foreground();
		int code = intent.getIntExtra(EXTRA_CODE, 0);
		Intent data = intent.getParcelableExtra(EXTRA_DATA);
		MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
		try {
			projection = mpm.getMediaProjection(code, data);
		} catch (RuntimeException e) {
			Log.w(TAG, "stream: no projection", e);
		}
		if (projection == null) {
			stopSelf();
			return START_NOT_STICKY;
		}
		projection.registerCallback(new MediaProjection.Callback() {
			@Override
			public void onStop() {
				Log.d(TAG, "stream: projection stopped");
				stopSelf();
			}
		}, main);
		running = true;
		instance = this;
		wifi = StreamProtocol.wifiLock(this);
		try {
			startEncoder();
			startServer();
			register();
			// §16.3: the PIN only in debug logs (a problem report carries the log)
			Log.d(TAG, "stream: on " + width + "x" + height + " port " + StreamProtocol.VIDEO_PORT + (BuildConfig.DEBUG ? " pin " + pin : ""));
		} catch (Exception e) {
			Log.w(TAG, "stream: start failed", e);
			stopSelf();
		}
		return START_NOT_STICKY;
	}

	private void foreground() {
		NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
		if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
			nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.mb_stream_title),
					NotificationManager.IMPORTANCE_LOW));
		}
		Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
		b.setSmallIcon(android.R.drawable.ic_menu_share)
				.setContentTitle(getString(R.string.mb_stream_title))
				.setContentText(getString(R.string.mb_stream_running))
				.setOngoing(true);
		Notification n = b.build();
		// (owner 2026-12-14 21:58, brought here 2026-12-25) no type mediaProjection in the manifest: Google Play asks for a
		// declaration and a video for it. The screen capture is only for Android 6–9 ({@link ScreenShare}), where no type is needed
		try {
			startForeground(0x6D73, n);
		} catch (RuntimeException e) {
			Log.w(TAG, "stream: not a foreground service", e);
		}
	}

	// ------------------------------------------------------------------ capture and encoding

	private void startEncoder() throws IOException {
		DisplayMetrics m = new DisplayMetrics();
		((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
		int w = m.widthPixels, h = m.heightPixels;
		// at most 1280 on the long side: enough for a phone, and quick to encode and send
		float k = Math.min(1f, maxSide(quality) / (float) Math.max(w, h));
		width = Math.round(w * k) & ~15;
		height = Math.round(h * k) & ~15;
		Surface input = makeEncoder();
		display = projection.createVirtualDisplay("emuvo-stream", width, height, m.densityDpi,
				DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, input, null, null);
		Thread t = new Thread(this::drain, "EmuvoStreamEncoder");
		t.setDaemon(true);
		t.start();
	}

	/** the app's own TV display: drawn straight into the encoder (no copy), 1280×720 at the density of a TV */
	private void startOwnDisplay() throws IOException {
		platformId = "tv";
		padPort = 0;
		padKey = "-";
		title = "Emuvo";
		width = 1280;
		height = 720;
		quality = 1;
		Surface input = makeEncoder();
		DisplayManager dm = (DisplayManager) getSystemService(DISPLAY_SERVICE);
		display = dm.createVirtualDisplay(OWN_DISPLAY_NAME, width, height, 213, input,
				DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
		ownDisplayId = display.getDisplay().getDisplayId();
		Thread t = new Thread(this::drain, "EmuvoStreamEncoder");
		t.setDaemon(true);
		t.start();
	}

	/** the H.264 encoder at {@link #width} × {@link #height}; its input surface */
	private Surface makeEncoder() throws IOException {
		// (owner, 2026-12-13: «барынша кідірісті қысқарт») the lowest-delay settings the phone's encoder takes: first with
		// gradual intra refresh (no big key frame every second that stalls the Wi-Fi for a moment), then the low-delay
		// ones without it, then the plain ones (as before)
		encoder = null;
		for (int tier = Build.VERSION.SDK_INT >= 24 ? 2 : 1; tier >= 0 && encoder == null; tier--) { // (intra refresh: Android 7+)
			MediaCodec e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
			try {
				e.configure(format(tier), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
				encoder = e;
				Log.d(TAG, "stream: encoder settings " + (tier == 2 ? "low delay + intra refresh" : tier == 1 ? "low delay" : "plain"));
			} catch (RuntimeException ex) {
				Log.d(TAG, "stream: encoder settings " + tier + " refused: " + ex);
				e.release();
				if (tier == 0) throw ex;
			}
		}
		Surface input = encoder.createInputSurface();
		encoder.start();
		return input;
	}

	/** @param tier 2: low delay with intra refresh, 1: low delay, 0: plain */
	private MediaFormat format(int tier) {
		boolean lowDelay = tier >= 1;
		MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
		f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
		f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate(quality));
		f.setInteger(MediaFormat.KEY_FRAME_RATE, 60);
		f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, tier == 2 ? 10 : 1);
		if (tier == 2) {
			// the picture renewed a stripe at a time over half a second, not a whole key frame at once; a new viewer
			// still gets a key frame at once (requestKeyFrame)
			f.setInteger(MediaFormat.KEY_INTRA_REFRESH_PERIOD, 30);
			// bit rate held steady frame to frame (no bursts that queue up on the Wi-Fi)
			f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
			// the chip makers' own low-delay switches (Qualcomm, MediaTek); an encoder that does not know them skips them
			f.setInteger("vendor.qti-ext-enc-low-latency.enable", 1);
			f.setInteger("vendor.rtc-ext-enc-low-latency.enable", 1);
		}
		if (lowDelay) {
			// (owner, 2026-12-11 23:04) as little delay as possible: no B-frames (each would wait for a later frame),
			// the plainest profile, the encoder run at full speed
			f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
			if (Build.VERSION.SDK_INT >= 29) f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
			f.setInteger(MediaFormat.KEY_OPERATING_RATE, 120);
		}
		// a still screen (a menu) still sends a frame now and then: the viewer never waits long
		f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000);
		f.setInteger(MediaFormat.KEY_PRIORITY, 0); // real time
		// 30 pictures a second when the viewer asked for them (the encoder lets every other one go)
		if (fps30 && Build.VERSION.SDK_INT >= 29) f.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, 30f);
		if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LATENCY, 1);
		return f;
	}

	// ------------------------------------------------------------------ the game's own picture (PixelCopy)

	private volatile boolean copying;
	private android.os.HandlerThread copyThread;
	private Surface copyTarget;
	private android.graphics.Bitmap frame;

	/**
	 * The picture of the engine's surface (only the game's area, {@link #sourceRect}) copied about 60 times a second
	 * into the encoder's input surface. The stream's size is the picture's (at most 1280 on the long side).
	 */
	@android.annotation.TargetApi(26)
	private void startCopy(android.view.SurfaceView src) throws IOException {
		android.graphics.Rect r = pictureRect(src);
		float k = Math.min(1f, maxSide(quality) / (float) Math.max(r.width(), r.height()));
		width = Math.max(16, Math.round(r.width() * k) & ~15);
		height = Math.max(16, Math.round(r.height() * k) & ~15);
		copyTarget = makeEncoder();
		frame = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888);
		copying = true;
		copySource = src;
		final int gen = ++videoGen;
		copyThread = new android.os.HandlerThread("EmuvoStreamCopy");
		copyThread.start();
		android.os.Handler h = new android.os.Handler(copyThread.getLooper());
		h.post(() -> copyNext(src, h, gen));
		Thread t = new Thread(this::drain, "EmuvoStreamEncoder");
		t.setDaemon(true);
		t.start();
	}

	private static android.graphics.Rect pictureRect(android.view.SurfaceView src) {
		android.graphics.Rect r = sourceRect;
		int w = src.getWidth(), h = src.getHeight();
		if (r == null || r.isEmpty()) return new android.graphics.Rect(0, 0, Math.max(1, w), Math.max(1, h));
		android.graphics.Rect c = new android.graphics.Rect(r);
		if (!c.intersect(0, 0, w, h)) return new android.graphics.Rect(0, 0, Math.max(1, w), Math.max(1, h));
		return c;
	}

	@android.annotation.TargetApi(26)
	private void copyNext(android.view.SurfaceView first, android.os.Handler h, int gen) {
		if (!copying || gen != videoGen) return;
		// the game screen's current surface (a new one after a turn of the screen: ScreenShare.reattach)
		android.view.SurfaceView cur = source;
		final android.view.SurfaceView src = cur != null ? cur : first;
		long start = android.os.SystemClock.uptimeMillis();
		android.view.Surface s = src.getHolder().getSurface();
		if (s == null || !s.isValid() || src.getWidth() == 0) {
			h.postDelayed(() -> copyNext(src, h, gen), 100);
			return;
		}
		try {
			android.view.PixelCopy.request(src, pictureRect(src), frame, result -> {
				if (result == android.view.PixelCopy.SUCCESS && copying && gen == videoGen) draw();
				long wait = Math.max(0, 16 - (android.os.SystemClock.uptimeMillis() - start));
				h.postDelayed(() -> copyNext(src, h, gen), wait);
			}, h);
		} catch (RuntimeException e) {
			// the surface went away for a moment (a turn of the screen): again a little later
			h.postDelayed(() -> copyNext(src, h, gen), 200);
		}
	}

	/**
	 * The copied picture into the encoder with OpenGL ES on this thread (its own EGL context). Not a Canvas: the
	 * hardware canvas on an encoder's surface crashed the media service and then the game on the owner's phone
	 * (Poco X3, Android 12, 2026-12-11 23:44: Surface::enableFrameTimestamps → DEAD_OBJECT); an encoder's input
	 * surface is meant for OpenGL ES.
	 */
	private void draw() {
		try {
			if (blit == null) blit = new Blit(copyTarget, width, height);
			blit.draw(frame);
		} catch (RuntimeException e) {
			Log.d(TAG, "stream: draw " + e);
		}
		if (++drawn % 30 == 0) findContent();
	}

	private int drawn;
	/** the game's picture inside the copied surface, without the black bars around it (fractions), or null */
	private volatile float[] content;
	private float[] contentSeen;
	private int[] scan;

	/**
	 * (owner, 2026-12-12: «Часть экрана» must split at the game's own edges) An engine draws its 4:3 picture in the
	 * middle of its surface with black bars beside it; the viewer's halves and quarters are of the game's picture
	 * only. About twice a second the copied frame is looked at: the first and last rows and columns with anything
	 * brighter than near-black. A new edge is sent once it is the same in two looks running; it only grows (a dark
	 * scene never narrows it), and a black frame changes nothing.
	 */
	private void findContent() {
		android.graphics.Bitmap f = frame;
		if (f == null) return;
		int w = f.getWidth(), h = f.getHeight();
		if (scan == null || scan.length != w * h) scan = new int[w * h];
		f.getPixels(scan, 0, w, 0, 0, w, h);
		int left = w, right = -1, top = h, bottom = -1;
		for (int y = 0; y < h; y += 2) {
			int row = y * w;
			for (int x = 0; x < w; x += 2) {
				int c = scan[row + x];
				if (((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255) > 60) {
					if (x < left) left = x;
					if (x > right) right = x;
					if (y < top) top = y;
					if (y > bottom) bottom = y;
				}
			}
		}
		if (right - left < w / 10 || bottom - top < h / 10) return; // (almost) black: keep what was found
		float[] c = {left / (float) w, top / (float) h, Math.min(1f, (right + 2) / (float) w), Math.min(1f, (bottom + 2) / (float) h)};
		float[] seen = contentSeen;
		contentSeen = c;
		if (seen == null || !near(seen, c)) return;
		float[] now = content;
		// only ever wider: a dark scene of the game never narrows it (the bars beside the game do not move)
		if (now != null) c = new float[]{Math.min(now[0], c[0]), Math.min(now[1], c[1]), Math.max(now[2], c[2]), Math.max(now[3], c[3])};
		if (now != null && near(now, c)) return;
		content = c;
		Log.d(TAG, String.format(java.util.Locale.ROOT, "stream: game picture %.3f %.3f %.3f %.3f of the surface", c[0], c[1], c[2], c[3]));
		sendAll(StreamProtocol.FLAG_INFO, 0, cropLine().getBytes(StandardCharsets.UTF_8));
	}

	private static boolean near(float[] a, float[] b) {
		for (int i = 0; i < 4; i++) if (Math.abs(a[i] - b[i]) > 0.01f) return false;
		return true;
	}

	private Blit blit;

	/** A minimal OpenGL ES 2 drawer of a bitmap onto a surface (the encoder's), with the frame's time. */
	private static final class Blit {
		private final android.opengl.EGLDisplay display;
		private final android.opengl.EGLContext context;
		private final android.opengl.EGLSurface surface;
		private final int w, h, program, texture, aPos, aUv;
		private final java.nio.FloatBuffer quad;

		Blit(Surface target, int w, int h) {
			this.w = w;
			this.h = h;
			display = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
			int[] v = new int[2];
			if (!android.opengl.EGL14.eglInitialize(display, v, 0, v, 1)) throw new RuntimeException("egl init");
			int[] attrs = {android.opengl.EGL14.EGL_RED_SIZE, 8, android.opengl.EGL14.EGL_GREEN_SIZE, 8,
					android.opengl.EGL14.EGL_BLUE_SIZE, 8, android.opengl.EGL14.EGL_ALPHA_SIZE, 8,
					android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
					0x3142 /* EGL_RECORDABLE_ANDROID */, 1, android.opengl.EGL14.EGL_NONE};
			android.opengl.EGLConfig[] cfg = new android.opengl.EGLConfig[1];
			int[] n = new int[1];
			if (!android.opengl.EGL14.eglChooseConfig(display, attrs, 0, cfg, 0, 1, n, 0) || n[0] < 1) throw new RuntimeException("egl config");
			context = android.opengl.EGL14.eglCreateContext(display, cfg[0], android.opengl.EGL14.EGL_NO_CONTEXT,
					new int[]{android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE}, 0);
			surface = android.opengl.EGL14.eglCreateWindowSurface(display, cfg[0], target, new int[]{android.opengl.EGL14.EGL_NONE}, 0);
			if (surface == null || surface == android.opengl.EGL14.EGL_NO_SURFACE) throw new RuntimeException("egl surface");
			android.opengl.EGL14.eglMakeCurrent(display, surface, surface, context);
			program = link("attribute vec2 p; attribute vec2 t; varying vec2 u; void main(){u=t;gl_Position=vec4(p,0.0,1.0);}",
					"precision mediump float; varying vec2 u; uniform sampler2D s; void main(){gl_FragColor=texture2D(s,u);}");
			aPos = android.opengl.GLES20.glGetAttribLocation(program, "p");
			aUv = android.opengl.GLES20.glGetAttribLocation(program, "t");
			int[] t = new int[1];
			android.opengl.GLES20.glGenTextures(1, t, 0);
			texture = t[0];
			android.opengl.GLES20.glBindTexture(android.opengl.GLES20.GL_TEXTURE_2D, texture);
			android.opengl.GLES20.glTexParameteri(android.opengl.GLES20.GL_TEXTURE_2D, android.opengl.GLES20.GL_TEXTURE_MIN_FILTER, android.opengl.GLES20.GL_LINEAR);
			android.opengl.GLES20.glTexParameteri(android.opengl.GLES20.GL_TEXTURE_2D, android.opengl.GLES20.GL_TEXTURE_MAG_FILTER, android.opengl.GLES20.GL_LINEAR);
			android.opengl.GLES20.glTexParameteri(android.opengl.GLES20.GL_TEXTURE_2D, android.opengl.GLES20.GL_TEXTURE_WRAP_S, android.opengl.GLES20.GL_CLAMP_TO_EDGE);
			android.opengl.GLES20.glTexParameteri(android.opengl.GLES20.GL_TEXTURE_2D, android.opengl.GLES20.GL_TEXTURE_WRAP_T, android.opengl.GLES20.GL_CLAMP_TO_EDGE);
			// x, y, u, v: the bitmap's first row at the top
			float[] q = {-1, -1, 0, 1, 1, -1, 1, 1, -1, 1, 0, 0, 1, 1, 1, 0};
			quad = java.nio.ByteBuffer.allocateDirect(q.length * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
			quad.put(q).position(0);
		}

		private static int shader(int type, String src) {
			int s = android.opengl.GLES20.glCreateShader(type);
			android.opengl.GLES20.glShaderSource(s, src);
			android.opengl.GLES20.glCompileShader(s);
			return s;
		}

		private static int link(String vs, String fs) {
			int p = android.opengl.GLES20.glCreateProgram();
			android.opengl.GLES20.glAttachShader(p, shader(android.opengl.GLES20.GL_VERTEX_SHADER, vs));
			android.opengl.GLES20.glAttachShader(p, shader(android.opengl.GLES20.GL_FRAGMENT_SHADER, fs));
			android.opengl.GLES20.glLinkProgram(p);
			return p;
		}

		void draw(android.graphics.Bitmap b) {
			android.opengl.GLES20.glViewport(0, 0, w, h);
			android.opengl.GLES20.glUseProgram(program);
			android.opengl.GLES20.glActiveTexture(android.opengl.GLES20.GL_TEXTURE0);
			android.opengl.GLES20.glBindTexture(android.opengl.GLES20.GL_TEXTURE_2D, texture);
			android.opengl.GLUtils.texImage2D(android.opengl.GLES20.GL_TEXTURE_2D, 0, b, 0);
			quad.position(0);
			android.opengl.GLES20.glVertexAttribPointer(aPos, 2, android.opengl.GLES20.GL_FLOAT, false, 16, quad);
			android.opengl.GLES20.glEnableVertexAttribArray(aPos);
			quad.position(2);
			android.opengl.GLES20.glVertexAttribPointer(aUv, 2, android.opengl.GLES20.GL_FLOAT, false, 16, quad);
			android.opengl.GLES20.glEnableVertexAttribArray(aUv);
			android.opengl.GLES20.glDrawArrays(android.opengl.GLES20.GL_TRIANGLE_STRIP, 0, 4);
			android.opengl.EGLExt.eglPresentationTimeANDROID(display, surface, System.nanoTime());
			android.opengl.EGL14.eglSwapBuffers(display, surface);
		}

		void release() {
			android.opengl.EGL14.eglMakeCurrent(display, android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_SURFACE,
					android.opengl.EGL14.EGL_NO_CONTEXT);
			android.opengl.EGL14.eglDestroySurface(display, surface);
			android.opengl.EGL14.eglDestroyContext(display, context);
		}
	}


	private void drain() {
		final MediaCodec enc = encoder;
		MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
		while (running && encoder == enc) {
			int i;
			try {
				i = enc.dequeueOutputBuffer(info, 50_000);
			} catch (IllegalStateException e) {
				break;
			}
			if (i < 0) continue;
			ByteBuffer b;
			try {
				b = enc.getOutputBuffer(i);
			} catch (IllegalStateException e) {
				break; // the encoder was stopped (the stream ends)
			}
			if (b != null && info.size > 0) {
				byte[] data = new byte[info.size];
				b.position(info.offset);
				b.limit(info.offset + info.size);
				b.get(data);
				boolean cfg = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
				boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
				if (cfg) config = data;
				sendAll(cfg ? StreamProtocol.FLAG_CONFIG : key ? StreamProtocol.FLAG_KEY : 0, info.presentationTimeUs, data);
			}
			try {
				enc.releaseOutputBuffer(i, false);
			} catch (IllegalStateException e) {
				break;
			}
		}
	}

	/**
	 * (owner, 2026-12-12: «Качество трансляции») the viewer's quality: the picture's encoding starts again at that size
	 * and bit rate; the viewer is told the new size ("size W H") and takes the new codec setup and key frame.
	 */
	private synchronized void setQuality(int q) {
		setQuality(q, fps30);
	}

	private synchronized void setQuality(int q, boolean thirty) {
		q = Math.max(0, Math.min(QUALITIES - 1, q));
		while (q > 0 && !encoderTakes(maxSide(q))) q--; // 1440p only where the phone's encoder takes it
		if ((q == quality && thirty == fps30) || !running) return;
		if (ownDisplay) return; // the TV display keeps its size (the screens on it are laid out for it)
		fps30 = thirty;
		quality = q;
		Log.d(TAG, "stream: quality " + q);
		getSharedPreferences("mb_stream", MODE_PRIVATE).edit().putInt("quality", q).apply();
		try {
			if (copyThread != null && copySource != null) {
				// the game's own picture: the copy loop and its OpenGL drawer go, the encoder after them
				copying = false;
				android.os.HandlerThread ct = copyThread;
				final Blit old = blit;
				blit = null;
				new android.os.Handler(ct.getLooper()).post(() -> {
					if (old != null) {
						try {
							old.release();
						} catch (RuntimeException ignored) {
						}
					}
				});
				ct.quitSafely();
				try {
					ct.join(500);
				} catch (InterruptedException ignored) {
				}
				stopEncoder();
				startCopy(copySource);
			} else if (projection != null) {
				if (display != null) display.release();
				display = null;
				stopEncoder();
				startEncoder();
			}
		} catch (IOException | RuntimeException e) {
			Log.w(TAG, "stream: quality restart", e);
			return;
		}
		sendAll(StreamProtocol.FLAG_INFO, 0, ("size " + width + " " + height).getBytes(StandardCharsets.UTF_8));
		requestKeyFrame();
	}

	private void stopEncoder() {
		MediaCodec e = encoder;
		encoder = null;
		config = null;
		if (e == null) return;
		try {
			e.stop();
		} catch (RuntimeException ignored) {
		}
		try {
			e.release();
		} catch (RuntimeException ignored) {
		}
	}

	private void requestKeyFrame() {
		try {
			Bundle p = new Bundle();
			p.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
			encoder.setParameters(p);
		} catch (RuntimeException ignored) {
		}
	}

	// ------------------------------------------------------------------ the viewer

	private void startServer() throws IOException {
		server = new ServerSocket(StreamProtocol.VIDEO_PORT);
		Thread t = new Thread(() -> {
			while (running) {
				try {
					Socket s = server.accept();
					Thread h = new Thread(() -> hello(s), "EmuvoStreamHello");
					h.setDaemon(true);
					h.start();
				} catch (IOException e) {
					break;
				}
			}
		}, "EmuvoStreamServer");
		t.setDaemon(true);
		t.start();
	}

	/** "EMUVO1 PIN NAME" → "OK platform padPort padKey width height title", then the frames */
	private void hello(Socket s) {
		try {
			s.setTcpNoDelay(true);
			// a small send buffer: frames never wait seconds in it (a slow network drops them here instead)
			s.setSendBufferSize(64 * 1024);
			s.setSoTimeout(5000);
			InputStream in = new BufferedInputStream(s.getInputStream());
			String line = StreamProtocol.readLine(in);
			String[] p = line != null ? line.split(" ", 3) : new String[0];
			OutputStream out = s.getOutputStream();
			// C-008: every try counts before the PIN is compared (also parallel connections); while locked
			// even the right PIN is refused, so the PIN cannot be found by trying
			long now = android.os.SystemClock.elapsedRealtime();
			boolean wellFormed = p.length >= 2 && StreamProtocol.MAGIC.equals(p[0]);
			boolean allowed = wellFormed && pinGuard.tryAttempt(now);
			if (!allowed || !PinGuard.same(pin, p[1])) {
				// QA m6: while locked the answer is "BUSY <seconds>" whatever the PIN (it is not compared,
				// so the answer tells nothing about it); a viewer of an older version reads it as "NO"
				long wait = wellFormed && !allowed ? pinGuard.lockedFor(now) : 0;
				String answer = wait > 0 ? "BUSY " + ((wait + 999) / 1000) + "\n" : "NO\n";
				out.write(answer.getBytes(StandardCharsets.UTF_8));
				out.flush();
				s.close();
				Log.d(TAG, "stream: viewer refused (" + (!wellFormed ? "malformed" : allowed ? "pin" : "locked") + ")");
				return;
			}
			pinGuard.success();
			String name = p.length > 2 ? p[2].replaceAll("[\\p{Cntrl}]", "").trim() : "";
			out.write(("OK " + platformId + " " + padPort + " " + padKey + " " + width + " " + height + " "
					+ title.replace('\n', ' ') + "\n").getBytes(StandardCharsets.UTF_8));
			out.flush();
			s.setSoTimeout(0);
			// (owner, 2026-12-13) every phone watches; the oldest goes only past the most at once
			if (viewers.size() >= MAX_VIEWERS) viewers.get(0).close(true);
			Viewer v = new Viewer(s, name, "stream:" + viewerSeq.incrementAndGet());
			viewers.add(v);
			if (!running) { // NET-006: the stream ended while this phone said hello
				v.close(false);
				return;
			}
			v.send(StreamProtocol.FLAG_INFO, 0, cropLine().getBytes(StandardCharsets.UTF_8));
			String wii = wiiMode;
			if (wii != null) v.send(StreamProtocol.FLAG_INFO, 0, ("wii " + wii).getBytes(StandardCharsets.UTF_8));
			byte[] c = config;
			if (c != null) v.send(StreamProtocol.FLAG_CONFIG, 0, c);
			requestKeyFrame();
			Log.d(TAG, "stream: viewer " + name + " " + s.getInetAddress());
			Listener l = listener;
			if (l != null) main.post(() -> l.onViewer(true, name));
			// libretro: the viewer sends nothing more; the other engines: its buttons. Its going away
			// ends the read.
			String l2;
			while ((l2 = StreamProtocol.readLine(in)) != null) {
				if (v.closed) break;
				if ("audio".equals(l2)) {
					startAudio(v);
					continue;
				}
				if (l2.startsWith("fps ")) {
					setQuality(quality, l2.substring(4).trim().equals("30"));
					continue;
				}
				if (l2.startsWith("quality ")) {
					try {
						setQuality(Integer.parseInt(l2.substring(8).trim()));
					} catch (NumberFormatException ignored) {
					}
					continue;
				}
				Input i = input;
				if (i != null && padPort == 0) handleInput(i, v.key, l2);
			}
			v.close(true);
		} catch (IOException | RuntimeException e) {
			// (NET-006: also a RuntimeException: one phone's connection never ends the game's process)
			for (Viewer v : viewers) if (v.socket == s) v.close(true);
			try {
				s.close();
			} catch (IOException ignored) {
			}
		}
	}

	/** "k CODE 1|0", "s X Y", "r X Y" */
	private static void handleInput(Input i, String who, String line) {
		String[] p = line.split(" ");
		try {
			if (p.length == 3 && "k".equals(p[0])) {
				if (BuildConfig.DEBUG) Log.d(TAG, "stream: pad2 key " + p[1] + " " + p[2] + " " + platformId);
				i.onKey(who, Integer.parseInt(p[1]), "1".equals(p[2]));
			} else if (p.length == 3 && ("s".equals(p[0]) || "r".equals(p[0]))) {
				float x = Math.max(-1f, Math.min(1f, Float.parseFloat(p[1])));
				float y = Math.max(-1f, Math.min(1f, Float.parseFloat(p[2])));
				i.onStick(who, "r".equals(p[0]), x, y);
			}
		} catch (RuntimeException e) {
			Log.d(TAG, "stream: input " + e);
		}
	}

	/** NET-006: a viewer to whom nothing could be written for so long is gone */
	private static final int STALL_MS = 20_000;

	/** One viewer: frames queued and written on their own thread; a slow network drops frames up to the next key frame. */
	private final class Viewer {
		final Socket socket;
		final String name, key;
		final LinkedBlockingDeque<Object[]> queue = new LinkedBlockingDeque<>();
		volatile boolean closed, waitKey, audio;
		/** NET-006: when the last frame went out (or nothing waited) */
		volatile long movedAt = android.os.SystemClock.elapsedRealtime();

		Viewer(Socket socket, String name, String key) {
			this.socket = socket;
			this.name = name.isEmpty() ? "Emuvo" : name;
			this.key = key;
			Thread t = new Thread(this::write, "EmuvoStreamWriter");
			t.setDaemon(true);
			t.start();
		}

		void send(int flags, long pts, byte[] data) {
			if (closed) return;
			if (!queue.isEmpty() && android.os.SystemClock.elapsedRealtime() - movedAt > STALL_MS) {
				// NET-006: nothing went out for so long: that phone is gone without a word (its Wi-Fi lost). Android
				// finds out only after many minutes: its buttons stayed held in the game, its place taken
				Log.d(TAG, "stream: viewer stalled " + name);
				close(true);
				return;
			}
			if ((flags & StreamProtocol.FLAG_AUDIO) != 0) {
				// sound: never waits for a key frame; a slow network drops it before it lags behind
				if (queue.size() <= StreamProtocol.MAX_QUEUE * 4) queue.add(new Object[]{flags, pts, data});
				return;
			}
			if (queue.size() > StreamProtocol.MAX_QUEUE && (flags & StreamProtocol.FLAG_KEY) == 0
					&& (flags & StreamProtocol.FLAG_CONFIG) == 0 && (flags & StreamProtocol.FLAG_INFO) == 0) {
				// behind: drop frames until the next key frame (which needs nothing before it)
				waitKey = true;
				requestKeyFrame();
				return;
			}
			if (waitKey && flags == 0) return;
			if ((flags & StreamProtocol.FLAG_KEY) != 0) {
				waitKey = false;
				// NET-006: a key frame needs nothing before it: the pictures still waiting go (each key frame asked for while
				// a phone was behind was added to them: memory grew, and the picture came later and later)
				if (queue.size() > StreamProtocol.MAX_QUEUE) dropPictures();
			}
			queue.add(new Object[]{flags, pts, data});
		}

		/** the pictures not sent yet go; sound, sizes and the decoder's settings stay */
		private void dropPictures() {
			for (java.util.Iterator<Object[]> it = queue.iterator(); it.hasNext(); ) {
				int f = (Integer) it.next()[0];
				if (f == 0 || f == StreamProtocol.FLAG_KEY) it.remove();
			}
		}

		private void write() {
			try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(socket.getOutputStream(), 65536))) {
				while (!closed) {
					Object[] f = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
					movedAt = android.os.SystemClock.elapsedRealtime();
					if (f == null) continue;
					byte[] d = (byte[]) f[2];
					out.writeInt(d.length);
					out.writeLong((Long) f[1]);
					out.writeByte((Integer) f[0]);
					out.write(d);
					if (queue.isEmpty()) out.flush();
				}
			} catch (IOException | InterruptedException ignored) {
			}
			close(true);
		}

		void close(boolean tell) {
			if (closed) return;
			closed = true;
			try {
				socket.close();
			} catch (IOException ignored) {
			}
			viewers.remove(this);
			Log.d(TAG, "stream: viewer left " + name);
			// its player lets go of everything (the engine frees it)
			Input i = input;
			if (i != null && padPort == 0) {
				try {
					i.onGone(key);
				} catch (RuntimeException e) {
					Log.w(TAG, "stream: input gone", e);
				}
			}
			Listener l = listener;
			if (tell && l != null) main.post(() -> l.onViewer(false, name));
		}
	}

	// ------------------------------------------------------------------ the game's sound

	private volatile Thread audioThread;

	/** a viewer asked for the sound: the engine's samples to every viewer that asked, every 10 ms, while any watches */
	private void startAudio(Viewer asked) {
		asked.audio = true;
		AudioSource src = audioSource;
		if (src == null) return;
		if (audioThread != null) {
			// (the sound runs already: its rate to the newcomer, the samples from the next read on)
			int r0 = src.rate();
			if (r0 > 0) asked.send(StreamProtocol.FLAG_INFO, 0, ("audio " + r0).getBytes(StandardCharsets.UTF_8));
			return;
		}
		Thread t = new Thread(() -> {
			try {
				src.tap(true);
				int rate = 0;
				short[] buf = new short[4096 * 2];
				while (running && !viewers.isEmpty()) {
					int r = src.rate();
					if (r != rate && r > 0) {
						rate = r;
						for (Viewer v : viewers) if (v.audio) v.send(StreamProtocol.FLAG_INFO, 0, ("audio " + rate).getBytes(StandardCharsets.UTF_8));
					}
					int n = src.read(buf);
					if (n > 0 && rate > 0) {
						byte[] b = new byte[n * 4];
						for (int k = 0; k < n * 2; k++) {
							b[k * 2] = (byte) buf[k];
							b[k * 2 + 1] = (byte) (buf[k] >> 8);
						}
						for (Viewer v : viewers) if (v.audio) v.send(StreamProtocol.FLAG_AUDIO, 0, b);
					}
					try {
						Thread.sleep(n > 0 ? 5 : 10);
					} catch (InterruptedException e) {
						break;
					}
				}
			} catch (Throwable e) {
				Log.w(TAG, "stream: sound", e);
			} finally {
				try {
					src.tap(false);
				} catch (Throwable ignored) {
				}
				audioThread = null;
			}
		}, "EmuvoStreamSound");
		t.setDaemon(true);
		audioThread = t;
		t.start();
		Log.d(TAG, "stream: sound to the viewer");
	}

	// ------------------------------------------------------------------ found on the network

	private void register() {
		try {
			NsdServiceInfo si = new NsdServiceInfo();
			String t = title.isEmpty() ? "Emuvo" : title;
			si.setServiceName((t.length() > 40 ? t.substring(0, 40) : t));
			si.setServiceType(StreamProtocol.SERVICE_TYPE);
			si.setPort(StreamProtocol.VIDEO_PORT);
			si.setAttribute("p", platformId);
			NsdManager m = (NsdManager) getSystemService(NSD_SERVICE);
			nsd = new NsdManager.RegistrationListener() {
				@Override public void onRegistrationFailed(NsdServiceInfo s, int e) { Log.d(TAG, "stream: nsd failed " + e); }
				@Override public void onUnregistrationFailed(NsdServiceInfo s, int e) { }
				@Override public void onServiceRegistered(NsdServiceInfo s) { Log.d(TAG, "stream: nsd " + s.getServiceName()); }
				@Override public void onServiceUnregistered(NsdServiceInfo s) { }
			};
			m.registerService(si, NsdManager.PROTOCOL_DNS_SD, nsd);
		} catch (RuntimeException e) {
			Log.w(TAG, "stream: nsd", e);
		}
	}

	/**
	 * (owner 2026-12-19 23:37 «келесі қадам»: the sound only from the TV) this game's samples (its {@link #audioSource})
	 * to the library's process, which sends them to the TV with the picture; the phone's own sound is muted meanwhile
	 */
	private void startRelay() {
		AudioSource src = audioSource;
		if (src == null || relaying) {
			Log.d(TAG, "stream: sound relay " + (src == null ? "— this engine gives no samples, the phone keeps its sound" : "runs already"));
			if (src == null) stopSelf();
			return;
		}
		relaying = true;
		Thread t = new Thread(() -> {
			android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
			boolean muted = false;
			try (Socket s = new Socket()) {
				s.setTcpNoDelay(true);
				s.connect(new java.net.InetSocketAddress("127.0.0.1", AudioRelay.PORT), 2000);
				relaySocket = s;
				DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(s.getOutputStream(), 32768));
				src.tap(true);
				if (am != null) {
					// (owner 2026-12-22 «дауыс шықпайды») the mute is Android's, for every app, and outlives this process:
					// marked first, so a process killed before the unmute below is undone later (AudioRelay.undoLeftMute)
					AudioRelay.markMuted(this, true);
					am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_MUTE, 0);
					muted = true;
				}
				Log.d(TAG, "stream: sound relay on (the phone muted)");
				short[] buf = new short[4096 * 2];
				while (relaying) {
					int rate = src.rate();
					int n = src.read(buf);
					if (n > 0 && rate > 0) {
						out.writeInt(rate);
						out.writeInt(n);
						for (int k = 0; k < n * 2; k++) out.writeShort(Short.reverseBytes(buf[k]));
						out.flush();
					} else {
						Thread.sleep(4);
					}
				}
			} catch (IOException | InterruptedException | RuntimeException e) {
				Log.d(TAG, "stream: sound relay ended " + e);
			} finally {
				try {
					src.tap(false);
				} catch (RuntimeException ignored) {
				}
				if (muted) {
					am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_UNMUTE, 0);
					AudioRelay.markMuted(this, false);
				}
				relaying = false;
				main.post(this::stopSelf);
			}
		}, "EmuvoSoundRelay");
		t.setDaemon(true);
		t.start();
	}

	@Override
	public void onDestroy() {
		if (relaying || relaySocket != null) {
			relaying = false;
			Socket rs = relaySocket;
			relaySocket = null;
			if (rs != null) try {
				rs.close();
			} catch (IOException ignored) {
			}
		}
		AudioRelay.close();
		running = false;
		copying = false;
		if (copyThread != null) {
			android.os.HandlerThread ct = copyThread;
			new android.os.Handler(ct.getLooper()).post(() -> {
				if (blit != null) {
					try {
						blit.release();
					} catch (RuntimeException ignored) {
					}
					blit = null;
				}
			});
			ct.quitSafely();
		}
		source = null;
		sourceRect = null;
		audioSource = null;
		if (wifi != null) {
			try {
				wifi.release();
			} catch (RuntimeException ignored) {
			}
		}
		instance = null;
		for (Viewer v : viewers) v.close(true);
		try {
			if (server != null) server.close();
		} catch (IOException ignored) {
		}
		if (nsd != null) {
			try {
				((NsdManager) getSystemService(NSD_SERVICE)).unregisterService(nsd);
			} catch (RuntimeException ignored) {
			}
		}
		ownDisplayId = -1;
		if (display != null) display.release();
		if (encoder != null) {
			try {
				encoder.stop();
			} catch (RuntimeException ignored) {
			}
			encoder.release();
		}
		if (projection != null) projection.stop();
		Log.d(TAG, "stream: off");
		super.onDestroy();
	}
}
