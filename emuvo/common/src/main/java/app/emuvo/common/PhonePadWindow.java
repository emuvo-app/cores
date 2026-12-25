/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * «Телефон как геймпад», one window on every console (owner, 2026-12-14 00:19: as in the mockup «Emuvo — «Игроки»: Wii /
 * GameCube, N64, PS2, Dreamcast, Аркада» → «Телефон как геймпад»). Title «Телефон как геймпад» with «‹» back and «✕»,
 * the game under it. Left «QR-код»: the code in a card, the address in a chip, «Наведите камеру другого телефона» (and the
 * place it will play, when one was chosen); no Wi-Fi: «Нет Wi-Fi» and «Открыть Wi-Fi» in its place. Right «Как
 * подключить»: three steps that tick themselves (the same Wi-Fi; scan the code; hold the phone sideways), then
 * «Подключено · N» with each phone and its player. Built again each second when something changed.
 */
public final class PhonePadWindow {
	/** what the window shows, asked each second */
	public interface Source {
		/** the page's address, null: no Wi-Fi */
		String url();

		/** the place (0-based) the next phone will play, chosen in «Игроки»; -1 none */
		int willBe();

		/** the phones in: {name, place (0-based)} */
		List<String[]> connected();
	}

	private PhonePadWindow() {
	}

	public static Dialog show(Activity a, String gameTitle, Source src, Runnable onDismiss) {
		Dialog dlg = new Dialog(a);
		// UX/UI decision 7 (2026-12-19): the windows' one gamepad rule, as the other Emuvo windows: A chooses, B closes
		GamepadKeys.wrap(dlg);
		FrameLayout holder = new FrameLayout(a);
		String[] shown = {null};
		Runnable build = () -> {
			String url = src.url();
			List<String[]> in = src.connected();
			StringBuilder st = new StringBuilder().append(url).append('|').append(src.willBe());
			for (String[] p : in) st.append('|').append(p[0]).append(p[1]);
			if (st.toString().equals(shown[0])) return;
			shown[0] = st.toString();
			holder.removeAllViews();
			holder.addView(content(a, url, src.willBe(), in), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.MATCH_PARENT));
		};
		build.run();
		// (FP09 №10) the approved window as it was; only its frame is the family's (one size, «‹» and «✕» of the premium header)
		PauseMenu.dressFamily(dlg, a.getString(R.string.mb_pl_phone), gameTitle, holder, true, null);
		PauseMenu.onTurn(holder, () -> {
			shown[0] = null;
			build.run();
		});
		Handler h = new Handler(Looper.getMainLooper());
		Runnable tick = new Runnable() {
			@Override
			public void run() {
				if (!dlg.isShowing()) return;
				build.run();
				h.postDelayed(this, 1000);
			}
		};
		dlg.setOnDismissListener(x -> {
			h.removeCallbacksAndMessages(null);
			if (onDismiss != null) onDismiss.run();
		});
		dlg.show();
		h.postDelayed(tick, 1000);
		return dlg;
	}

	private static View content(Activity a, String url, int willBe, List<String[]> in) {
		boolean wifi = url != null;
		int n = in.size();
		// left: the code
		LinearLayout left = new LinearLayout(a);
		left.setOrientation(LinearLayout.VERTICAL);
		left.addView(PlayersUi.columnHeading(a, a.getString(R.string.mb_pw_qr)));
		LinearLayout card = PlayersUi.card(a, null);
		card.setOrientation(LinearLayout.VERTICAL);
		card.setGravity(Gravity.CENTER_HORIZONTAL);
		boolean land = PlayersUi.land(a);
		int p = PlayersUi.dp(a, land ? 12 : 16);
		card.setPadding(p, p, p, p);
		card.setBackground(PlayersUi.plainCard(a, 16));
		if (wifi) {
			ImageView qr = new ImageView(a);
			// (FP09 №10, owner 2026-12-14 16:59 «бір экранға сыйғызу») the code 128 dp in landscape, 170 in portrait
			int size = PlayersUi.dp(a, land ? 108 : 150);
			qr.setImageBitmap(qrBitmap(url, size));
			qr.setContentDescription(url);
			GradientDrawable white = new GradientDrawable();
			white.setColor(0xFFFFFFFF);
			white.setCornerRadius(PlayersUi.dp(a, 12));
			qr.setBackground(white);
			int qp = PlayersUi.dp(a, 10);
			qr.setPadding(qp, qp, qp, qp);
			card.addView(qr, new LinearLayout.LayoutParams(size + 2 * qp, size + 2 * qp));
			TextView addr = PlayersUi.label(a, url.replaceFirst("/$", ""), 12.5f, true);
			addr.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
			addr.setTextIsSelectable(true);
			addr.setPadding(PlayersUi.dp(a, 10), PlayersUi.dp(a, 4), PlayersUi.dp(a, 10), PlayersUi.dp(a, 4));
			GradientDrawable chip = new GradientDrawable();
			chip.setColor(0x33000000);
			chip.setCornerRadius(PlayersUi.dp(a, 8));
			addr.setBackground(chip);
			LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			al.topMargin = PlayersUi.dp(a, land ? 8 : 10);
			card.addView(addr, al);
			TextView aim = PlayersUi.label(a, a.getString(R.string.mb_ph_aim), 12.5f, false);
			aim.setGravity(Gravity.CENTER);
			aim.setPadding(0, PlayersUi.dp(a, land ? 6 : 8), 0, 0);
			card.addView(aim);
			if (willBe >= 0) {
				TextView will = PlayersUi.label(a, a.getString(R.string.mb_pw_will_be, willBe + 1), 12.5f, true);
				will.setTextColor(PlayersUi.GREEN);
				will.setGravity(Gravity.CENTER);
				will.setPadding(0, PlayersUi.dp(a, 6), 0, 0);
				card.addView(will);
			}
		} else {
			card.setMinimumHeight(PlayersUi.dp(a, 200));
			card.setGravity(Gravity.CENTER);
			TextView t = PlayersUi.label(a, a.getString(R.string.mb_ph_nowifi), 15, true);
			t.setGravity(Gravity.CENTER);
			card.addView(t);
			TextView t2 = PlayersUi.label(a, a.getString(R.string.mb_ph_nowifi_n), 12, false);
			t2.setAlpha(0.75f);
			t2.setGravity(Gravity.CENTER);
			t2.setPadding(0, PlayersUi.dp(a, 6), 0, PlayersUi.dp(a, 10));
			card.addView(t2);
			card.addView(PlayersUi.pill(a, a.getString(R.string.mb_ph_open_wifi), () -> TogetherUi.openWifi(a)));
		}
		left.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		// right: how, then who is in
		LinearLayout right = new LinearLayout(a);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(a, a.getString(R.string.mb_pl2_pad_how)));
		LinearLayout steps = PlayersUi.checks(a);
		PlayersUi.checkStep(steps, 1, wifi ? PlayersUi.DONE : PlayersUi.NOW, a.getString(R.string.mb_ph_wifi),
				a.getString(wifi ? R.string.mb_ph_wifi_n : R.string.mb_ph_wifi_no), null);
		PlayersUi.checkStep(steps, 2, n > 0 ? PlayersUi.DONE : wifi ? PlayersUi.NOW : PlayersUi.TODO, a.getString(R.string.mb_ph_scan),
				a.getString(R.string.mb_ph_scan_n), null);
		PlayersUi.checkStep(steps, 3, n > 0 ? PlayersUi.DONE : PlayersUi.TODO, a.getString(R.string.mb_ph_hold),
				a.getString(R.string.mb_ph_hold_n), null);
		right.addView(steps);
		if (n > 0) {
			TextView h = PlayersUi.heading(a, a.getString(R.string.mb_pw_connected_n, n));
			h.setPadding(h.getPaddingLeft(), PlayersUi.dp(a, 16), h.getPaddingRight(), h.getPaddingBottom());
			right.addView(h);
			for (String[] ph : in) {
				int place;
				try {
					place = Integer.parseInt(ph[1]);
				} catch (NumberFormatException e) {
					place = -1;
				}
				LinearLayout row = PlayersUi.card(a, null);
				row.setOrientation(LinearLayout.HORIZONTAL);
				row.setGravity(Gravity.CENTER_VERTICAL);
				row.setPadding(PlayersUi.dp(a, 12), 0, PlayersUi.dp(a, 12), 0);
				GradientDrawable g = PlayersUi.plainCard(a, 14);
				g.setStroke(Math.max(1, PlayersUi.dp(a, 1)), 0x597FDC9A);
				g.setCornerRadius(PlayersUi.dp(a, 14));
				row.setBackground(g);
				row.addView(PlayersUi.icon(a, "📱"), new LinearLayout.LayoutParams(PlayersUi.dp(a, 38), PlayersUi.dp(a, 38)));
				LinearLayout col = new LinearLayout(a);
				col.setOrientation(LinearLayout.VERTICAL);
				TextView nm = PlayersUi.label(a, ph[0] == null || ph[0].isEmpty() ? "?" : ph[0], 14, true);
				col.addView(nm);
				if (place >= 0) {
					TextView pl = PlayersUi.label(a, a.getString(R.string.mb_players_player, place + 1), 12, false);
					pl.setTextColor(PlayersUi.GREEN);
					col.addView(pl);
				}
				LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
				cl.setMarginStart(PlayersUi.dp(a, 12));
				row.addView(col, cl);
				LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(a, PlayersUi.rowDp(a)));
				rl.bottomMargin = PlayersUi.dp(a, PlayersUi.gapDp(a));
				right.addView(row, rl);
			}
		}
		return PauseMenu.familyScroll(a, PlayersUi.columns(a, left, right, 0.5f));
	}

	/** (drawn here, not with ZXing: some engine processes load no com.google library) */
	private static Bitmap qrBitmap(String text, int size) {
		try {
			return QrCode.bitmap(text, size);
		} catch (RuntimeException e) {
			return null;
		}
	}
}
