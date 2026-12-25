/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * What the «Игроки» windows of the games played by Wi-Fi share (owner, 2026-12-13 21:32 «Енгіз», the mockups «Emuvo —
 * «Игроки» в Java: «?» и Wi-Fi поверх игры» and «… в PSP: как в Java»): is the phone on a Wi-Fi (or giving its own
 * hotspot); «Выбрать Wi-Fi» — Android's Wi-Fi panel over the game (Android 10+, else the Wi-Fi settings) — and «Точка
 * доступа» — the phone's hotspot settings, «Назад» back into the game (an app cannot switch either on itself); «?» in
 * the window's title and the one explanation «Как играть вдвоём» with three pictures.
 */
public final class TogetherUi {
	private TogetherUi() {
	}

	/** on a Wi-Fi (any, with internet or not) or giving its own hotspot */
	public static boolean onWifi(Context c) {
		try {
			ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
			for (android.net.Network n : cm.getAllNetworks()) {
				NetworkCapabilities nc = cm.getNetworkCapabilities(n);
				if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
			}
		} catch (RuntimeException ignored) {
		}
		return hotspot();
	}

	/** this phone gives a hotspot (its own Wi-Fi) */
	public static boolean hotspot() {
		try {
			for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
				if (!ni.isUp() || ni.isLoopback()) continue;
				String n = ni.getName().toLowerCase(java.util.Locale.ROOT);
				if (!(n.startsWith("ap") || n.startsWith("swlan") || n.contains("softap"))) continue;
				for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses())) {
					if (a instanceof java.net.Inet4Address) return true;
				}
			}
		} catch (Exception ignored) {
		}
		return false;
	}

	/** «Выбрать Wi-Fi» over «Точка доступа», for the first step while there is no Wi-Fi */
	public static View wifiButtons(Activity a) {
		LinearLayout l = new LinearLayout(a);
		l.setOrientation(LinearLayout.VERTICAL);
		l.addView(PlayersUi.pill(a, a.getString(R.string.mb_tg_pick_wifi), () -> openWifi(a)),
				new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		TextView h = PlayersUi.pill(a, a.getString(R.string.mb_tg_hotspot), () -> openHotspot(a));
		h.setTextColor(0xFFE9EEFF);
		h.setBackground(PlatformUi.cardStates(a, PlayersUi.dp(a, 16), 0x24FFFFFF, 0x3DFFFFFF, 0));
		LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		hl.topMargin = PlayersUi.dp(a, 5);
		l.addView(h, hl);
		for (int i = 0; i < l.getChildCount(); i++) ((TextView) l.getChildAt(i)).setGravity(Gravity.CENTER);
		return l;
	}

	/** Android's Wi-Fi panel over the game (Android 10+): the game stays; older phones — the Wi-Fi settings */
	public static void openWifi(Activity a) {
		try {
			if (android.os.Build.VERSION.SDK_INT >= 29) {
				a.startActivity(new Intent(android.provider.Settings.Panel.ACTION_WIFI));
				return;
			}
		} catch (RuntimeException ignored) {
			// (no panel on this phone)
		}
		try {
			a.startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
		} catch (RuntimeException ignored) {
		}
	}

	/**
	 * The phone's hotspot settings («Точка доступа» / Samsung «Мобильная точка доступа»): no public screen of Android
	 * for it, so the known ones are tried in turn, then «Сеть и интернет»; a short note says to switch it on and come
	 * back with «Назад».
	 */
	public static void openHotspot(Activity a) {
		// (owner, 2026-12-13 22:47: on Samsung the plain Android page opened, not «Мобильная точка доступа и модем»)
		// the phone's own answer to TETHER_SETTINGS first — Samsung: SecTetherSettingsActivity —, then Android's pages
		Intent[] tries = {
				new Intent("android.settings.TETHER_SETTINGS"),
				new Intent().setClassName("com.android.settings", "com.android.settings.Settings$TetherSettingsActivity"),
				new Intent().setClassName("com.android.settings", "com.android.settings.TetherSettings"),
				new Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS),
		};
		for (Intent i : tries) {
			try {
				a.startActivity(i);
				android.widget.Toast.makeText(a.getApplicationContext(), R.string.mb_tg_hotspot_hint, android.widget.Toast.LENGTH_LONG).show();
				return;
			} catch (RuntimeException ignored) {
				// (not on this phone: the next one)
			}
		}
	}

	/** «?» in the title of a window made by {@link PauseMenu#dress}, before its «✕» */
	public static void addHelp(Dialog d, Runnable help) {
		View x = d.getWindow() == null ? null : d.getWindow().getDecorView().findViewWithTag("mb_window_close");
		if (x == null || !(x.getParent() instanceof ViewGroup)) return;
		ViewGroup head = (ViewGroup) x.getParent();
		Context c = d.getContext();
		TextView q = new TextView(c);
		q.setText("?");
		q.setTextColor(0xFFFFFFFF);
		q.setTextSize(16);
		q.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
		q.setGravity(Gravity.CENTER);
		q.setFocusable(true);
		q.setClickable(true);
		q.setTag("mb_window_help");
		q.setContentDescription(c.getString(R.string.mb_tg_help_title));
		q.setBackground(PlatformUi.cardStates(c, PlayersUi.dp(c, 12), 0xFF2F5BFF, 0xFF4B72FF, 0xFF2F5BFF));
		q.setOnClickListener(v -> {
			UiSound.play(c, UiSound.CONFIRM);
			help.run();
		});
		ViewGroup.LayoutParams xl = x.getLayoutParams();
		LinearLayout.LayoutParams ql = new LinearLayout.LayoutParams(xl.width, xl.height);
		ql.setMarginStart(PlayersUi.dp(c, 8));
		head.addView(q, head.indexOfChild(x), ql);
	}

	/**
	 * «Как играть вдвоём»: three pictures with a line each (one Wi-Fi; both open the game; one «Создать», the other
	 * «Найти» in the game's own menu), {@code foot} under them, «Понятно» back.
	 */
	public static void showHelp(Activity a, String subtitle, String foot) {
		Dialog d = new Dialog(a);
		app.emuvo.common.GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		LinearLayout cards = new LinearLayout(a);
		boolean land = a.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		cards.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
		String[][] pics = {
				{"📶", "📶", null},
				{a.getString(R.string.mb_tg_pic_multi), a.getString(R.string.mb_tg_pic_multi), null},
				{a.getString(R.string.mb_tg_pic_create), a.getString(R.string.mb_tg_pic_find), "✓"},
		};
		int[][] texts = {
				{R.string.mb_tg_h1, R.string.mb_tg_h1n},
				{R.string.mb_tg_h2, R.string.mb_tg_h2n},
				{R.string.mb_tg_h3, R.string.mb_tg_h3n},
		};
		for (int i = 0; i < 3; i++) {
			LinearLayout card = PlayersUi.card(a, null);
			card.setOrientation(LinearLayout.VERTICAL);
			card.setPadding(PlayersUi.dp(a, 10), PlayersUi.dp(a, 10), PlayersUi.dp(a, 10), PlayersUi.dp(a, 10));
			card.addView(picture(a, pics[i][0], pics[i][1], pics[i][2] != null), new LinearLayout.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(a, 72)));
			TextView t = PlayersUi.label(a, a.getString(texts[i][0]), 13.5f, true);
			t.setPadding(0, PlayersUi.dp(a, 8), 0, PlayersUi.dp(a, 3));
			card.addView(t);
			TextView s = PlayersUi.label(a, a.getString(texts[i][1]), 12, false);
			s.setAlpha(0.8f);
			card.addView(s);
			LinearLayout.LayoutParams lp = land
					? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
					: new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			if (i > 0) {
				if (land) lp.setMarginStart(PlayersUi.dp(a, 10));
				else lp.topMargin = PlayersUi.dp(a, 10);
			}
			cards.addView(card, lp);
		}
		LinearLayout all = new LinearLayout(a);
		all.setOrientation(LinearLayout.VERTICAL);
		all.addView(cards);
		LinearLayout bottom = new LinearLayout(a);
		bottom.setOrientation(LinearLayout.HORIZONTAL);
		bottom.setGravity(Gravity.CENTER_VERTICAL);
		TextView f = PlayersUi.label(a, foot, 12, false);
		f.setAlpha(0.75f);
		bottom.addView(f, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		TextView ok = PlayersUi.button(a, a.getString(R.string.mb_tg_ok), true, d::dismiss);
		LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		olp.setMarginStart(PlayersUi.dp(a, 10));
		bottom.addView(ok, olp);
		LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		blp.topMargin = PlayersUi.dp(a, 10);
		all.addView(bottom, blp);
		ScrollView sv = new ScrollView(a);
		sv.setVerticalScrollBarEnabled(false);
		sv.addView(all);
		PauseMenu.dress(d, a.getString(R.string.mb_tg_help_title), subtitle, sv, true, 820);
		d.show();
		ok.requestFocus();
	}

	/** a small picture: two phones side by side, each with its word on a blue chip (and «✓» under the second) */
	private static View picture(Context c, String left, String right, boolean found) {
		LinearLayout p = new LinearLayout(c);
		p.setOrientation(LinearLayout.HORIZONTAL);
		p.setGravity(Gravity.CENTER);
		GradientDrawable bg = new GradientDrawable();
		bg.setColor(0x2E000000);
		bg.setCornerRadius(PlayersUi.dp(c, 10));
		p.setBackground(bg);
		String[] words = {left, right};
		String[] who = {c.getString(R.string.mb_tg_you), c.getString(R.string.mb_tg_friend)};
		for (int i = 0; i < 2; i++) {
			LinearLayout ph = new LinearLayout(c);
			ph.setOrientation(LinearLayout.VERTICAL);
			ph.setGravity(Gravity.CENTER);
			GradientDrawable frame = new GradientDrawable();
			frame.setColor(0xFF1B2140);
			frame.setStroke(Math.max(1, PlayersUi.dp(c, 1)), 0xFF8FA6FF);
			frame.setCornerRadius(PlayersUi.dp(c, 8));
			ph.setBackground(frame);
			boolean emoji = words[i].length() <= 2;
			TextView w = PlayersUi.label(c, words[i], emoji ? 18 : 9.5f, true);
			w.setGravity(Gravity.CENTER);
			w.setIncludeFontPadding(false);
			if (!emoji) {
				w.setTextColor(0xFFFFFFFF);
				w.setPadding(PlayersUi.dp(c, 5), PlayersUi.dp(c, 3), PlayersUi.dp(c, 5), PlayersUi.dp(c, 3));
				GradientDrawable chip = new GradientDrawable();
				chip.setColor(0xFF2F5BFF);
				chip.setCornerRadius(PlayersUi.dp(c, 3));
				w.setBackground(chip);
			}
			ph.addView(w);
			if (found && i == 1) {
				TextView ok = PlayersUi.label(c, "✓", 10, true);
				ok.setTextColor(PlayersUi.GREEN);
				Glyphs.check(ok);
				ph.addView(ok);
			}
			LinearLayout col = new LinearLayout(c);
			col.setOrientation(LinearLayout.VERTICAL);
			col.setGravity(Gravity.CENTER_HORIZONTAL);
			col.addView(ph, new LinearLayout.LayoutParams(PlayersUi.dp(c, 62), PlayersUi.dp(c, 50)));
			TextView n = PlayersUi.label(c, who[i], 9, false);
			n.setAlpha(0.7f);
			col.addView(n);
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			if (i > 0) lp.setMarginStart(PlayersUi.dp(c, 12));
			p.addView(col, lp);
		}
		return p;
	}
}
