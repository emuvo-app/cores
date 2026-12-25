/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * «Игроки» of a PSP game (owner, 2026-12-13 21:32 «Енгіз», the mockup «Emuvo — «Игроки» в PSP: как в Java, без
 * переключателя»): as in Java, nothing to press. Left, «Кто играет»: this phone, then every phone on the same Wi-Fi
 * with this game open ({@link LanPresence}: they show at once), else a dashed «Другие телефоны». Right, «Как играть
 * вместе»: three steps that tick themselves — one Wi-Fi («Выбрать Wi-Fi» / «Точка доступа» while there is none), the
 * other phone opens this game, multiplayer in the game's own menu. Which phone runs the game's ad-hoc server Emuvo
 * decides itself (MbPspActivity). «?»: «Как играть вдвоём». Built again each second when something changed.
 */
public final class PspPlayersWindow {
	private PspPlayersWindow() {
	}

	public static void show(Activity a, String gameTitle, Runnable back) {
		Dialog dlg = new Dialog(a);
		// UX/UI decision 7 (2026-12-19): the windows' one gamepad rule, as the other Emuvo windows: A chooses, B closes
		GamepadKeys.wrap(dlg);
		FrameLayout holder = new FrameLayout(a);
		String[] shown = {null};
		Runnable build = () -> {
			String state = state(a);
			if (state.equals(shown[0])) return;
			shown[0] = state;
			holder.removeAllViews();
			holder.addView(content(a), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		};
		build.run();
		PauseMenu.dressFamily(dlg, a.getString(R.string.mb_players_menu), gameTitle + " · PSP", holder, false, null);
		TogetherUi.addHelp(dlg, () -> TogetherUi.showHelp(a, a.getString(R.string.mb_tg_sub_psp), a.getString(R.string.mb_psp_hint)));
		PauseMenu.onTurn(holder, () -> {
			shown[0] = null;
			build.run();
		});
		Handler h = new Handler(Looper.getMainLooper());
		Runnable tick = new Runnable() {
			@Override
			public void run() {
				if (!dlg.isShowing()) return;
				LanPresence.refresh();
				build.run();
				h.postDelayed(this, 1000);
			}
		};
		dlg.setOnDismissListener(x -> {
			h.removeCallbacksAndMessages(null);
			if (back != null) back.run();
		});
		dlg.show();
		h.postDelayed(tick, 1000);
	}

	private static String state(Activity a) {
		StringBuilder sb = new StringBuilder().append(TogetherUi.onWifi(a));
		for (LanPresence.Peer p : LanPresence.peers()) sb.append('|').append(p.name);
		return sb.toString();
	}

	private static ScrollView content(Activity a) {
		boolean wifi = TogetherUi.onWifi(a);
		List<LanPresence.Peer> peers = wifi ? LanPresence.peers() : java.util.Collections.emptyList();
		// left: who plays
		LinearLayout left = new LinearLayout(a);
		left.setOrientation(LinearLayout.VERTICAL);
		left.addView(PlayersUi.columnHeading(a, a.getString(R.string.mb_psp_who)));
		left.addView(PlayersUi.playerRow(a, 1, "1", a.getString(R.string.mb_pw_you),
				a.getString(R.string.mb_psp_this_phone, android.os.Build.MODEL), false, false), rowLp(a, false));
		for (LanPresence.Peer p : peers) {
			left.addView(PlayersUi.playerRow(a, 2, "📶", p.name, a.getString(R.string.mb_tg_here), true, false), rowLp(a, true));
		}
		// (owner, 2026-12-13 23:47) as in Java: «Свободное место» with the dots while it looks, and still there under
		// the phones that came (a third one may come too)
		LinearLayout free = PlayersUi.playerRow(a, 2, "+", a.getString(R.string.mb_pw_free),
				a.getString(wifi ? R.string.mb_tg_appear : R.string.mb_psp_need_wifi), false, true);
		if (wifi) free.addView(PlayersUi.dots(a));
		left.addView(free, rowLp(a, true));
		TextView hint = PlayersUi.label(a, a.getString(R.string.mb_psp_hint), 12, false);
		hint.setPadding(PlayersUi.dp(a, 4), PlayersUi.dp(a, 10), PlayersUi.dp(a, 4), 0);
		left.addView(hint);
		// right: how to play together
		LinearLayout right = new LinearLayout(a);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(a, a.getString(R.string.mb_pw_ways)));
		LinearLayout steps = PlayersUi.checks(a);
		PlayersUi.checkStep(steps, 1, wifi ? PlayersUi.DONE : PlayersUi.NOW, a.getString(R.string.mb_pw_net_s1),
				a.getString(wifi ? R.string.mb_pad_pair_done : R.string.mb_pw_net_s1n), wifi ? null : TogetherUi.wifiButtons(a));
		boolean other = !peers.isEmpty();
		PlayersUi.checkStep(steps, 2, other ? PlayersUi.DONE : wifi ? PlayersUi.NOW : PlayersUi.TODO, a.getString(R.string.mb_tg_s2),
				other ? a.getString(R.string.mb_tg_s2_done, peers.get(0).name) : a.getString(R.string.mb_tg_s2n), null);
		PlayersUi.checkStep(steps, 3, other ? PlayersUi.NOW : PlayersUi.TODO, a.getString(R.string.mb_tg_s3),
				a.getString(R.string.mb_psp_s4n), null);
		LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		right.addView(steps, slp);
		return PauseMenu.familyScroll(a, PlayersUi.columns(a, left, right, 0.5f));
	}

	private static LinearLayout.LayoutParams rowLp(Activity a, boolean gap) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(a, PlayersUi.rowDp(a)));
		if (gap) lp.topMargin = PlayersUi.dp(a, PlayersUi.gapDp(a));
		return lp;
	}
}
