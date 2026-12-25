/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * «Сетевая игра» of the engines with their own «Игроки» (owner, 2026-12-13 18:17 «Иә»: the mockup «Игроки»: Wii /
 * GameCube, N64, PS2, Dreamcast, Аркада — the windows of the ways too). Left, what to do: «Создать игру» / «Присоединиться»,
 * or — playing — how it is going and «Выйти». Right, how it works: three steps (one Wi-Fi, the same game file, one
 * creates and the other joins). The headings of both columns have one height, so their cards start on one line. What
 * the buttons do stays with the engine (host, join: the list of phones found, leave). android.* only.
 */
public final class NetWindow {
	private NetWindow() {
	}

	/**
	 * {@code status}: null — not playing (create / join); else how it is going, with «Выйти». {@code restarts}: the
	 * game starts again on both phones (the libretro engines), else it goes on.
	 */
	public static void show(Activity a, String gameTitle, String status, boolean restarts, Runnable host, Runnable join, Runnable leave) {
		show(a, a.getString(R.string.mb_net_corner), gameTitle, status, restarts, host, join, leave);
	}

	/** {@code title}: the way's own name (GBA «Кабель Link», DS «Беспроводная связь DS»; owner, 2026-12-13 19:21) */
	public static void show(Activity a, String title, String gameTitle, String status, boolean restarts, Runnable host, Runnable join, Runnable leave) {
		Context c = a;
		Dialog dlg = new Dialog(a);
		app.emuvo.common.GamepadKeys.wrap(dlg); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		LinearLayout left = new LinearLayout(c);
		left.setOrientation(LinearLayout.VERTICAL);
		if (status == null) {
			left.addView(PlayersUi.columnHeading(c, a.getString(R.string.mb_pw_net_what)));
			int bigH = PlayersUi.dp(c, PlayersUi.land(c) ? 64 : 72);
			left.addView(choice(c, "＋", a.getString(R.string.mb_adhoc_host), a.getString(R.string.mb_pw_net_create_note), () -> {
				dlg.dismiss();
				host.run();
			}), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bigH));
			View j = choice(c, "→", a.getString(R.string.mb_adhoc_join), a.getString(R.string.mb_pw_net_join_note), () -> {
				dlg.dismiss();
				join.run();
			});
			LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bigH);
			jlp.topMargin = PlayersUi.dp(c, 10);
			left.addView(j, jlp);
		} else {
			left.addView(PlayersUi.columnHeading(c, a.getString(R.string.mb_pw_net_now)));
			LinearLayout box = new LinearLayout(c);
			box.setBackground(PlayersUi.plainCard(c, 16));
			box.setOrientation(LinearLayout.VERTICAL);
			box.setGravity(Gravity.CENTER_HORIZONTAL);
			int p = PlayersUi.dp(c, 14);
			box.setPadding(p, p, p, p);
			TextView t = PlayersUi.label(c, status, 14, true);
			t.setGravity(Gravity.CENTER);
			t.setTextColor(PlayersUi.GREEN);
			box.addView(t);
			View out = PlayersUi.button(c, a.getString(R.string.mb_net_leave), false, () -> {
				dlg.dismiss();
				leave.run();
			});
			LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			olp.topMargin = PlayersUi.dp(c, 12);
			box.addView(out, olp);
			left.addView(box);
		}
		LinearLayout right = new LinearLayout(c);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(c, a.getString(R.string.mb_pw_net_how)));
		boolean wifi = PhonePadServer.localAddress() != null; // Wi-Fi, or this phone's hotspot
		LinearLayout steps = PlayersUi.checks(c);
		PlayersUi.checkStep(steps, 1, wifi ? PlayersUi.DONE : PlayersUi.NOW, a.getString(R.string.mb_pw_net_s1), a.getString(R.string.mb_pw_net_s1n),
				wifi ? null : PlayersUi.pill(c, a.getString(R.string.mb_pl2_wifi), () -> {
					try {
						a.startActivity(new android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
					} catch (RuntimeException ignored) {
						// (no Wi-Fi settings screen)
					}
				}));
		PlayersUi.checkStep(steps, 2, wifi ? PlayersUi.DONE : PlayersUi.TODO, a.getString(R.string.mb_pw_net_s2), a.getString(R.string.mb_pw_net_s2n), null);
		PlayersUi.checkStep(steps, 3, status != null ? PlayersUi.DONE : wifi ? PlayersUi.NOW : PlayersUi.TODO, a.getString(R.string.mb_pw_net_s3),
				a.getString(restarts ? R.string.mb_pw_net_s3n_restart : R.string.mb_pw_net_s3n), null);
		right.addView(steps);
		TextView foot = PlayersUi.label(c, a.getString(R.string.mb_pw_net_foot), 12, false);
		foot.setPadding(PlayersUi.dp(c, 4), PlayersUi.dp(c, 10), PlayersUi.dp(c, 4), 0);
		right.addView(foot);
		// (FP09 №12) the family's size: the window over «Игроки» covers it exactly; «‹» back to it
		PauseMenu.dressFamily(dlg, title, gameTitle, PauseMenu.familyScroll(c, PlayersUi.columns(c, left, right, 0.5f)), true, null);
		dlg.show();
	}

	/** «Создать игру» / «Присоединиться»: icon, name, one line, «›» */
	private static View choice(Context c, String glyph, String name, String note, Runnable onClick) {
		LinearLayout v = PlayersUi.wayRow(c, glyph, name, note, false, onClick);
		v.setBackground(PauseMenu.premCard(c, PlayersUi.dp(c, 16), false));
		v.setPadding(PlayersUi.dp(c, 10), 0, PlayersUi.dp(c, 14), 0);
		View ic = v.getChildAt(0);
		ic.setLayoutParams(new LinearLayout.LayoutParams(PlayersUi.dp(c, 44), PlayersUi.dp(c, 44)));
		View t = v.findViewWithTag("mb_ui_value");
		if (t != null && t.getParent() instanceof LinearLayout) {
			View name0 = ((LinearLayout) t.getParent()).getChildAt(0);
			if (name0 instanceof TextView) ((TextView) name0).setTextSize(16);
		}
		return v;
	}

	/** the search's choice: a phone found (its index) or, the last, «Ввести адрес» */
	public interface Pick {
		void pick(int which);
	}

	/**
	 * FP09 №14 (owner, 2026-12-14 «Енгіз»): «Поиск сетевой игры…» — the phones with this game on the network, in the
	 * family's window (it covers «Игроки» exactly, nothing stacked) and changed in place while phones are found (it was
	 * an Android dialog made again for each one). Left: the phones found, then «Ввести адрес»; right: what to do when
	 * nobody is there. {@code foundTitle}: the list's heading once something is found. Closing it ({@code cancel}) stops
	 * the search.
	 */
	public static final class Search {
		private final Activity a;
		private final Dialog dlg;
		private final LinearLayout rows;
		private final TextView heading;
		private final int foundTitle;
		private final Pick pick;
		private boolean picked;

		private Search(Activity a, int foundTitle, Pick pick, Runnable cancel) {
			this.a = a;
			this.foundTitle = foundTitle;
			this.pick = pick;
			Context c = a;
			dlg = new Dialog(a);
			app.emuvo.common.GamepadKeys.wrap(dlg); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
			LinearLayout left = new LinearLayout(c);
			left.setOrientation(LinearLayout.VERTICAL);
			LinearLayout hr = PlayersUi.headingRow(c, a.getString(R.string.mb_net_searching), PlayersUi.spinner(c));
			heading = (TextView) hr.getChildAt(0);
			left.addView(hr);
			rows = new LinearLayout(c);
			rows.setOrientation(LinearLayout.VERTICAL);
			left.addView(rows);
			LinearLayout right = new LinearLayout(c);
			right.setOrientation(LinearLayout.VERTICAL);
			right.addView(PlayersUi.columnHeading(c, a.getString(R.string.mb_net_none_h)));
			LinearLayout steps = PlayersUi.checks(c);
			PlayersUi.checkStep(steps, 1, PlayersUi.NOW, a.getString(R.string.mb_net_none_s1, a.getString(R.string.mb_adhoc_host)), null, null);
			PlayersUi.checkStep(steps, 2, PlayersUi.TODO, a.getString(R.string.mb_pw_net_s1), a.getString(R.string.mb_net_none_s2n), null);
			right.addView(steps);
			String game = PauseMenu.gameTitle(a);
			PauseMenu.dressFamily(dlg, a.getString(R.string.mb_net_search_title),
					a.getString(R.string.mb_adhoc_join) + (game != null ? " \u00B7 " + game : ""),
					PauseMenu.familyScroll(c, PlayersUi.columns(c, left, right, 0.5f)), true, null);
			dlg.setOnDismissListener(x -> {
				if (!picked && cancel != null) cancel.run();
			});
			set(java.util.Collections.emptyList(), java.util.Collections.emptyList());
			dlg.show();
		}

		/** the phones found now (names and addresses), «Ввести адрес» last; the focus stays where it was */
		public void set(java.util.List<String> names, java.util.List<String> addresses) {
			if (!dlg.isShowing() && rows.getChildCount() > 0) return;
			Context c = a;
			heading.setText(names.isEmpty() ? a.getString(R.string.mb_net_searching) : a.getString(foundTitle));
			View f = dlg.getCurrentFocus();
			int keep = f != null && f.getParent() == rows ? rows.indexOfChild(f) : -1;
			rows.removeAllViews();
			for (int i = 0; i <= names.size(); i++) {
				final int w = i;
				boolean manual = i == names.size();
				View r = PlayersUi.wayRow(c, manual ? "🌐" : "📱", manual ? a.getString(R.string.mb_stream_manual) : names.get(i),
						manual ? a.getString(R.string.mb_net_manual_note) : addresses.get(i), false, () -> {
							picked = true;
							dlg.dismiss();
							pick.pick(w);
						});
				r.setTag(manual ? "mb_net_manual" : "mb_net_found_row");
				LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(c, PlayersUi.rowDp(c)));
				if (i > 0) lp.topMargin = PlayersUi.dp(c, PlayersUi.gapDp(c));
				rows.addView(r, lp);
			}
			View to = rows.getChildAt(keep >= 0 ? Math.min(keep, rows.getChildCount() - 1) : 0);
			if (to != null) to.post(to::requestFocus);
		}

		public boolean showing() {
			return dlg.isShowing();
		}

		public void close() {
			picked = true;
			if (dlg.isShowing()) dlg.dismiss();
		}
	}

	public static Search search(Activity a, int foundTitle, Pick pick, Runnable cancel) {
		return new Search(a, foundTitle, pick, cancel);
	}
}
