/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * «Трансляция игры» of every engine (owner, 2026-12-13 19:39: «осы стильде болу керек» — the stream window of the mockup
 * «Игроки»: GBA и DS). Left: the PIN large, then who watches (each with the player it plays, or «не играет» where one
 * console has one player), or «Ждём телефоны…». Right: «Как подключить», three live steps, a note, «Остановить» and
 * «Готово». It follows the phones coming and going while open. android.* only.
 */
public final class StreamWindow {
	/** who watches now: {name, line, playing ("1") or not} each */
	public interface Viewers {
		List<String[]> now();
	}

	private StreamWindow() {
	}

	public static void show(Activity a, String gameTitle, String pin, String note, Viewers viewers, Runnable stop) {
		Dialog dlg = new Dialog(a);
		app.emuvo.common.GamepadKeys.wrap(dlg); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		FrameLayout holder = new FrameLayout(a);
		Handler h = new Handler(Looper.getMainLooper());
		Runnable[] fill = new Runnable[1];
		String[] seen = {""};
		fill[0] = () -> {
			List<String[]> v = viewers.now();
			StringBuilder key = new StringBuilder();
			for (String[] x : v) key.append(x[0]).append('|').append(x[1]).append(';');
			seen[0] = key.toString();
			holder.removeAllViews();
			holder.addView(build(a, pin, note, v), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		};
		fill[0].run();
		// (FP09 №11, owner 2026-12-14 «Енгіз») «Остановить» / «Готово» in the window's foot, never scrolled away
		android.view.View stopB = PlayersUi.button(a, a.getString(R.string.mb_stream_stop), false, () -> {
			dlg.dismiss();
			stop.run();
		});
		android.view.View done = PlayersUi.button(a, a.getString(R.string.mb_pad_pair_done), true, dlg::dismiss);
		PauseMenu.dressFamily(dlg, a.getString(R.string.mb_stream_corner), gameTitle, holder, true, PauseMenu.familyFoot(a, stopB, done));
		PauseMenu.onTurn(holder, () -> fill[0].run());
		done.post(done::requestFocus);
		Runnable tick = new Runnable() {
			@Override
			public void run() {
				if (!dlg.isShowing()) return;
				StringBuilder key = new StringBuilder();
				for (String[] x : viewers.now()) key.append(x[0]).append('|').append(x[1]).append(';');
				if (!key.toString().equals(seen[0])) fill[0].run();
				h.postDelayed(this, 1000);
			}
		};
		dlg.setOnDismissListener(x -> h.removeCallbacksAndMessages(null));
		dlg.show();
		h.postDelayed(tick, 1000);
	}

	private static ScrollView build(Activity a, String pin, String note, List<String[]> v) {
		Context c = a;
		// (FP09 №11) the PIN once: what it is for is the column's heading; under it «Ожидание подключения…» / «Смотрят · N»
		LinearLayout left = PlayersUi.pinBox(c, a.getString(R.string.mb_sw_pin_label), pin,
				PlayersUi.waitLine(c, v.isEmpty() ? a.getString(R.string.mb_sw_waiting) : a.getString(R.string.mb_sw_watching, v.size()), !v.isEmpty()));
		if (!v.isEmpty()) {
			// (who watches: under the card; «Смотрят · N» is already its state line)
			left.addView(new android.view.View(c), new LinearLayout.LayoutParams(1, PlayersUi.dp(c, 12)));
			for (String[] x : v) {
				LinearLayout r = PlayersUi.wayRow(c, "📱", x[0], x[1], "1".equals(x[2]), null);
				r.setClickable(false);
				r.setFocusable(false);
				r.removeViewAt(r.getChildCount() - 1); // no «›»
				LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(c, PlayersUi.rowDp(c)));
				lp.bottomMargin = PlayersUi.dp(c, PlayersUi.gapDp(c));
				left.addView(r, lp);
			}
		}
		LinearLayout right = new LinearLayout(c);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(c, a.getString(R.string.mb_pl2_pad_how)));
		LinearLayout steps = PlayersUi.checks(c);
		boolean any = !v.isEmpty();
		PlayersUi.checkStep(steps, 1, PlayersUi.DONE, a.getString(R.string.mb_pw_net_s1), a.getString(R.string.mb_pl2_qr_s1n), null);
		PlayersUi.checkStep(steps, 2, any ? PlayersUi.DONE : PlayersUi.NOW, a.getString(R.string.mb_pl2_stream_o1), null, null);
		PlayersUi.checkStep(steps, 3, any ? PlayersUi.DONE : PlayersUi.TODO, a.getString(R.string.mb_pl2_stream_o2), a.getString(R.string.mb_sw_s3n), null);
		right.addView(steps);
		if (note != null) {
			TextView n = PlayersUi.label(c, note, 12, false);
			n.setPadding(PlayersUi.dp(c, 4), PlayersUi.dp(c, 10), PlayersUi.dp(c, 4), 0);
			right.addView(n);
		}
		// (owner, 2026-12-14 16:59) the PIN's column narrower: the steps fit in landscape
		return PauseMenu.familyScroll(c, PlayersUi.columns(c, left, right, 0.41f));
	}
}
