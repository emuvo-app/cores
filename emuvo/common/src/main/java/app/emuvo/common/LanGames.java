/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Two phones on one Wi-Fi (or one's hotspot): the game phone is announced on the network under an
 * NSD service type, the other one lists what it finds (or takes a typed address). Used by the
 * engines' «Вдвоём по сети» (Dolphin, Flycast, N64): each engine has its own service type.
 */
public final class LanGames {
	private static final String TAG = "MBTEST";

	public interface Found {
		/** {@code port}: the announced port, or the engine's default when the address was typed */
		void onChosen(String host, int port);
	}

	private LanGames() {
	}

	/** Announces this phone; the returned handle goes to {@link #unregister}. */
	public static NsdManager.RegistrationListener register(Context c, String type, String name, int port) {
		try {
			NsdServiceInfo si = new NsdServiceInfo();
			String t = name == null || name.isEmpty() ? "Emuvo" : name;
			si.setServiceName(t.length() > 40 ? t.substring(0, 40) : t);
			si.setServiceType(type);
			si.setPort(port);
			NsdManager.RegistrationListener l = new NsdManager.RegistrationListener() {
				@Override public void onRegistrationFailed(NsdServiceInfo x, int e) { Log.d(TAG, "lan: nsd failed " + e); }
				@Override public void onUnregistrationFailed(NsdServiceInfo x, int e) { }
				@Override public void onServiceRegistered(NsdServiceInfo x) { Log.d(TAG, "lan: hosting " + x.getServiceName() + " " + type); }
				@Override public void onServiceUnregistered(NsdServiceInfo x) { }
			};
			((NsdManager) c.getSystemService(Context.NSD_SERVICE)).registerService(si, NsdManager.PROTOCOL_DNS_SD, l);
			return l;
		} catch (RuntimeException e) {
			Log.w(TAG, "lan: nsd", e);
			return null;
		}
	}

	public static void unregister(Context c, NsdManager.RegistrationListener l) {
		if (l == null) return;
		try {
			((NsdManager) c.getSystemService(Context.NSD_SERVICE)).unregisterService(l);
		} catch (RuntimeException ignored) {
		}
	}

	/**
	 * The list of phones found (it grows while it is open), and «Enter the address» last.
	 * {@code title}: the list's title once something is found.
	 */
	public static void find(Activity a, String type, int defaultPort, int title, Found found) {
		NsdManager nm = (NsdManager) a.getSystemService(Context.NSD_SERVICE);
		Handler main = new Handler(Looper.getMainLooper());
		List<NsdServiceInfo> seen = new ArrayList<>();
		NsdManager.DiscoveryListener[] disc = new NsdManager.DiscoveryListener[1];
		Runnable stop = () -> {
			if (disc[0] == null) return;
			try {
				nm.stopServiceDiscovery(disc[0]);
			} catch (RuntimeException ignored) {
			}
			disc[0] = null;
		};
		// (FP09 №14) one window of the family's size, changed in place as phones are found
		NetWindow.Search win = NetWindow.search(a, title, w -> {
			stop.run();
			if (w < seen.size()) found.onChosen(seen.get(w).getHost().getHostAddress(), seen.get(w).getPort());
			else typeAddress(a, defaultPort, found);
		}, stop);
		Runnable show = () -> {
			if (a.isFinishing() || !win.showing()) return;
			List<String> names = new ArrayList<>(), addresses = new ArrayList<>();
			for (NsdServiceInfo si : seen) {
				names.add(si.getServiceName());
				addresses.add(si.getHost().getHostAddress());
			}
			win.set(names, addresses);
		};
		disc[0] = new NsdManager.DiscoveryListener() {
			@Override public void onStartDiscoveryFailed(String t, int e) { }
			@Override public void onStopDiscoveryFailed(String t, int e) { }
			@Override public void onDiscoveryStarted(String t) { }
			@Override public void onDiscoveryStopped(String t) { }
			@Override public void onServiceLost(NsdServiceInfo si) { }

			@Override
			public void onServiceFound(NsdServiceInfo si) {
				nm.resolveService(si, new NsdManager.ResolveListener() {
					@Override public void onResolveFailed(NsdServiceInfo x, int e) { }

					@Override
					public void onServiceResolved(NsdServiceInfo x) {
						main.post(() -> {
							for (NsdServiceInfo o : seen) if (o.getServiceName().equals(x.getServiceName())) return;
							seen.add(x);
							Log.d(TAG, "lan: found " + x.getServiceName() + " " + x.getHost() + ":" + x.getPort());
							show.run();
						});
					}
				});
			}
		};
		try {
			nm.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, disc[0]);
		} catch (RuntimeException e) {
			disc[0] = null;
		}
	}

	/** «Enter the address»: the other phone's IP (as its own dialog shows), optionally ":port". */
	public static void typeAddress(Activity a, int defaultPort, Found found) {
		EditText e = new EditText(a);
		e.setHint("192.168.43.1");
		e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
		e.setImeOptions(e.getImeOptions() | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_DONE);
		FrameLayout f = new FrameLayout(a);
		int p = (int) (20 * a.getResources().getDisplayMetrics().density);
		f.setPadding(p, p / 2, p, 0);
		NetDialogs.field(e); // UI-78: white text, grey hint, a thin line (white while typing)
		f.addView(e);
		NetDialogs.show(NetDialogs.builder(a)
				.setTitle(R.string.mb_stream_manual)
				.setView(f)
				.setPositiveButton(android.R.string.ok, (d, w) -> {
					String s = e.getText().toString().trim();
					if (s.isEmpty()) return;
					int port = defaultPort;
					int colon = s.lastIndexOf(':');
					if (colon > 0) {
						try {
							port = Integer.parseInt(s.substring(colon + 1));
							s = s.substring(0, colon);
						} catch (NumberFormatException ignored) {
						}
					}
					found.onChosen(s, port);
				})
				.setNegativeButton(android.R.string.cancel, null));
		okOnDone(e);
	}

	/** the keyboard's ✓ presses the dialog's OK (the keyboard may cover it) */
	public static void okOnDone(EditText e) {
		e.setSingleLine(true);
		e.setOnEditorActionListener((v, id, ev) -> {
			boolean done = id == EditorInfo.IME_ACTION_DONE
					|| ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER && ev.getAction() == KeyEvent.ACTION_DOWN;
			if (!done) return false;
			View ok = v.getRootView().findViewById(android.R.id.button1);
			if (ok != null) ok.performClick();
			return true;
		});
	}

	/** This phone's Wi-Fi / hotspot address, for the other phone's «Enter the address». */
	public static String localAddress() {
		return PspAdhoc.localAddress();
	}
}
