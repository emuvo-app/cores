/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;


/**
 * The pause menu of every game, consoles and Java alike: the same place and look for continue,
 * save, load, controls and back to the library, then the settings of this game and system.
 * Works with touch and with a gamepad (d-pad moves, A chooses, B closes).
 */
public final class PauseMenu {
	// UI-68: the settings' graphite (UI-56…UI-67): the window's gradient, cards white 4–9 %, light grey
	// text and line icons, one thin white frame for the gamepad's focus — no blue, no emoji
	private static final int BG_TOP = 0xFF2B313D, BG_MID = 0xFF20242E, BG_BOTTOM = 0xFF161920, LINE = 0x17FFFFFF,
			CARD = 0x0AFFFFFF, CARD_ON = 0x17FFFFFF, PRESSED = 0x1FFFFFFF;
	// MASTER-06 (night 3): text, secondary text, icons and the focus frame come from the shared graphite
	// colours mb_g_text / mb_g_text2 / mb_g_icon / mb_g_focus (the same values as the constants they replace)

	/** The window: the graphite gradient, a thin light line, rounded. */
	public static GradientDrawable panel(android.content.Context c) {
		float d = c.getResources().getDisplayMetrics().density;
		// (MANUAL-07) in the tone of «Цвет фона» (graphite: BG_TOP / BG_MID / BG_BOTTOM as before)
		GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, AppBackground.panel(c));
		bg.setCornerRadius(18 * d);
		bg.setStroke(Math.max(1, Math.round(d)), LINE);
		return bg;
	}

	/** The line icon for an emoji the games pass (▶ 💾 📂 🎮 ⌂ 👥 📶 🌐 📱 🔗), or 0. */
	static int iconFor(String emoji) {
		if (emoji == null) return 0;
		switch (emoji.trim()) {
			case "▶": return R.drawable.mb_p_ic_play;
			case "💾": return R.drawable.mb_p_ic_save;
			case "📂": return R.drawable.mb_p_ic_folder;
			case "🎮": return R.drawable.mb_g_ic_pad;
			case "⌂": return R.drawable.mb_p_ic_home;
			case "👥": return R.drawable.mb_p_ic_players;
			case "📶": return R.drawable.mb_p_ic_wifi;
			case "🌐": return R.drawable.mb_p_ic_globe;
			case "📱": return R.drawable.mb_p_ic_phone;
			case "🔗": return R.drawable.mb_p_ic_link;
			case "💿": return R.drawable.mb_p_ic_disc; // FP09 №3: «Сменить диск» (was drawn as the emoji)
			default: return 0;
		}
	}

	/** A row's icon by its name: «Перезапустить игру», «Экран», «Формат экрана», «Настройки игры», «Сообщить о проблеме». */
	private int rowIcon(String title) {
		if (title == null) return 0;
		if (title.equals(activity.getString(R.string.mb_start_over))) return R.drawable.mb_p_ic_restart;
		if (title.equals(activity.getString(R.string.mb_sq_title))) return R.drawable.mb_p_ic_screen;
		if (title.equals(activity.getString(R.string.mb_sf_title))) return R.drawable.mb_p_ic_screen;
		if (title.equals(activity.getString(R.string.mb_pause_settings))) return R.drawable.mb_p_ic_sliders;
		if (title.equals(activity.getString(R.string.mb_report_title))) return R.drawable.mb_p_ic_report;
		return 0;
	}

	private final Activity activity;
	private final String title, subtitle;
	private final List<Entry> primary = new ArrayList<>();
	private final List<Entry> rows = new ArrayList<>();
	private final List<Entry> corner = new ArrayList<>();
	/** The «Игроки» list: second phone, play over the network, link… («Подключить геймпад» is always last). */
	private final List<Entry> players = new ArrayList<>();
	/** The «Игроки» corner opened its list: the game stays paused (the list's own dismiss resumes it). */
	private boolean toPlayers;
	private android.app.Dialog dialog;
	private Runnable onClose;

	// ---- MASTER-02-F01: back to the menu from the windows and screens opened from it ----

	/** Whether the game screen can show its menu now (null: always); see {@link #reopenWith}. */
	public interface Ready {
		boolean ready();
	}

	/** The game screen's own «show the menu» (null: the menu closes for good on every choice, as before). */
	private Runnable reopen;
	private Ready ready;
	/**
	 * A window or screen opened from this menu (a slot list, «Экран», «Игроки», the game's settings,
	 * Controls, Report…) is open or has just closed: the game stays paused and this menu is shown
	 * again once nothing covers the game any more.
	 */
	private boolean held;
	/** this menu's choice was taken: its dismiss does not resume the game */
	private boolean keepPaused;
	/** something covered the game (a window over it, or another screen paused it) since the choice */
	private boolean covered;
	private long heldAt;
	private long lastTry;
	/** the game screen is paused (another screen over it): the menu waits for it to come back */
	private boolean screenPaused;
	/** the «Игроки» list's menu: the main menu it came from (its Back goes there) */
	private PauseMenu parent;
	/** the tag of the line chosen: the gamepad's focus goes back to it when the menu comes back */
	private String chosenTag;
	private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
	/** the main pause menu shown last per game screen (a newer one ends an older one's waiting) */
	private static final java.util.WeakHashMap<Activity, java.lang.ref.WeakReference<PauseMenu>> MAINS =
			new java.util.WeakHashMap<>(); // (a weak value: the menu holds its screen)
	/** the line to focus in the next menu of a screen (the one the player came back from) */
	private static final java.util.WeakHashMap<Activity, String> FOCUS_AGAIN = new java.util.WeakHashMap<>();
	/** nothing opened by the choice (no window, no screen) this long after it: the menu comes back */
	private static final long NOTHING_OPENED_MS = 800;
	private static final long POLL_MS = 100, RETRY_MS = 300;

	private static final class Entry {
		String icon, title, value, disabledNote, tag;
		Runnable action;
		/** a line icon (UI-68); a line of a choice (✓): no › */
		int iconRes;
		boolean choice;
		/** UI-72: a quick save / load slot: filled or empty; on loading an empty one is not chosen */
		boolean slot, filled, locked;
		/** UI-73: a line of «Игроки»: its icon in a small rounded box, the name a little larger */
		boolean boxed;
		/** MASTER-02-F01: the choice leaves the game (Library, Start over): the menu does not come back */
		boolean leaves;
		/** (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html) a slot of the «Сохранение» window: «Сохранить» and «Загрузить» */
		boolean dual;
		Runnable saveAction, loadAction;
	}

	/**
	 * The game's save slots for the one «Сохранение» button (owner, 2026-12-15 «Енгіз»: «Быстрое сохранение» and
	 * «Быстрая загрузка» in one; every slot with its time, «Сохранить» and «Загрузить»). Slots are counted from 1.
	 */
	public interface Slots {
		int count();

		/** the slot's file (its time; locked / named by SaveGuard), or null */
		@androidx.annotation.Nullable
		java.io.File file(int slot);

		/** the slot has a save (default: its file exists) */
		default boolean filled(int slot) {
			java.io.File f = file(slot);
			return f != null && f.exists();
		}

		/** the engine's own save into the slot (its guards and questions: SaveGuard, StateConfirm) */
		void save(int slot);

		void load(int slot);

		/** the window opens / closes (engines that pause their game for it) */
		default void opened() {
		}

		default void closed() {
		}
	}

	/** The one «Сохранение» big button (instead of the two quick ones); it opens the slots window. */
	public PauseMenu saves(String disabledNote, Slots slots) {
		Entry e = new Entry();
		e.icon = "\uD83D\uDCBE";
		e.title = activity.getString(R.string.mb_pause_saves);
		e.disabledNote = disabledNote;
		e.action = () -> openSlots(activity, slots);
		e.tag = "mb_pause_saves";
		primary.add(e);
		return this;
	}

	/** «Сохранение»: the slots, each with when it was saved (or «Пусто»), «Сохранить» and «Загрузить». */
	public static PauseMenu openSlots(Activity a, Slots slots) {
		PauseMenu w = new PauseMenu(a, a.getString(R.string.mb_pause_saves), null);
		String empty = capital(a.getString(R.string.mb_slot_empty));
		for (int i = 1; i <= slots.count(); i++) {
			int slot = i;
			java.io.File f = slots.file(i);
			boolean filled = slots.filled(i);
			Entry e = new Entry();
			e.title = SaveGuard.slotLine(a, a.getString(R.string.mb_slot, i), f);
			e.value = filled ? slotWhen(a, f != null && f.exists() ? f.lastModified() : 0) : empty;
			if (e.value == null || e.value.isEmpty()) e.value = a.getString(R.string.mb_state_saved);
			e.slot = true;
			e.dual = true;
			e.filled = filled;
			e.tag = "mb_slot_" + i;
			// (owner, 2026-12-23) a save / load from this window ends in a break for the ad (MbNotice → AdBreak)
			e.saveAction = () -> {
				AdBreak.saveLoadChosen();
				slots.save(slot);
			};
			e.loadAction = filled ? () -> {
				AdBreak.saveLoadChosen();
				slots.load(slot);
			} : null;
			w.rows.add(e);
		}
		slots.opened();
		w.onDismiss(slots::closed);
		w.show();
		return w;
	}

	/** When a slot was saved: «Сегодня, 18:52», «Вчера, 22:10», «15 ноября, 19:04», «12.11.2025, 14:05» (the phone's language). */
	static String slotWhen(android.content.Context c, long ms) {
		if (ms <= 0) return null;
		java.util.Calendar now = java.util.Calendar.getInstance(), then = java.util.Calendar.getInstance();
		then.setTimeInMillis(ms);
		// REPAIR-07: the time isolated (Urdu «آج، PM 8:31» → «آج، 8:31 PM»; no change in left-to-right languages)
		String time = LocaleText.wrap(c, android.text.format.DateFormat.getTimeFormat(c).format(new java.util.Date(ms)));
		boolean sameYear = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR);
		int days = now.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR);
		if (sameYear && days == 0) return c.getString(R.string.mb_slot_today, time);
		java.util.Calendar y = (java.util.Calendar) now.clone();
		y.add(java.util.Calendar.DAY_OF_YEAR, -1);
		if (y.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR)
				&& y.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)) {
			return c.getString(R.string.mb_slot_yesterday, time);
		}
		java.util.Locale loc = c.getResources().getConfiguration().locale;
		String day = sameYear
				? new java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(loc, "dMMMM"), loc).format(new java.util.Date(ms))
				: android.text.format.DateFormat.getDateFormat(c).format(new java.util.Date(ms));
		return day + ", " + time;
	}

	public PauseMenu(Activity activity, String title, String subtitle) {
		this.activity = activity;
		this.title = title;
		this.subtitle = subtitle;
	}

	/** A big button of the top row. disabledNote != null: shown greyed, the note explains why. */
	public PauseMenu primary(String icon, int titleRes, String disabledNote, Runnable action) {
		Entry e = new Entry();
		e.icon = icon;
		e.title = activity.getString(titleRes);
		e.disabledNote = disabledNote;
		e.action = action;
		e.tag = "mb_pause_" + activity.getResources().getResourceEntryName(titleRes);
		e.leaves = e.tag.equals("mb_pause_mb_pause_library");
		primary.add(e);
		return this;
	}

	/**
	 * A small button in the top right corner, beside the game's name (Игроки, Контроллер Wii:
	 * owner, 2026-11-28 — out of the list, in the free space of the header).
	 */
	public PauseMenu corner(String icon, String title, Runnable action) {
		Entry e = new Entry();
		e.icon = icon;
		e.title = title;
		e.action = action;
		e.tag = "mb_pause_corner_" + corner.size();
		corner.add(e);
		return this;
	}

	/**
	 * A line of the «Игроки» list (the corner button 👥 over the last big button; owner, 2026-11-29):
	 * the ways to play together this game has. {@code note}: one short line under it, or null.
	 */
	public PauseMenu player(String icon, String title, String note, Runnable action) {
		Entry e = new Entry();
		e.icon = icon;
		// UI-68: the emoji becomes the line icon before the name (an unknown one stays in the name)
		e.iconRes = iconFor(icon);
		e.title = icon == null || e.iconRes != 0 ? title : icon + "  " + title;
		e.value = note;
		e.action = action;
		e.tag = "mb_players_" + players.size();
		players.add(e);
		return this;
	}

	/**
	 * A window's «✕» (the dialogs' card look: the thin white line when the gamepad's focus is on it). owner's brief «Реорганизация меню «Игроки»», 2026-12-11.
	 */
	/** FP09: «‹» — back to the menu (the window closes as with Back / B), the menu's card look. */
	public static View backButton(android.content.Context c, Runnable onClick) {
		float density = c.getResources().getDisplayMetrics().density;
		android.widget.FrameLayout b = new android.widget.FrameLayout(c);
		b.setBackground(premCard(c, (int) (14 * density), false));
		b.setFocusable(true);
		b.setClickable(true);
		b.setTag("mb_window_back");
		b.setContentDescription(c.getString(R.string.mb_nav_back));
		android.widget.ImageView i = new android.widget.ImageView(c);
		i.setImageResource(R.drawable.mb_p_ic_back);
		i.setColorFilter(c.getColor(R.color.mb_g_text));
		i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		int s = (int) (22 * density + 0.5f);
		b.addView(i, new android.widget.FrameLayout.LayoutParams(s, s, Gravity.CENTER));
		b.setOnClickListener(v -> onClick.run());
		return b;
	}

	public static View closeButton(android.content.Context c, Runnable onClick) {
		TextView x = new TextView(c);
		x.setText("\u2715");
		x.setTextColor(c.getColor(R.color.mb_g_text));
		x.setTextSize(16);
		x.setGravity(Gravity.CENTER);
		x.setFocusable(true);
		x.setClickable(true);
		x.setContentDescription(c.getString(R.string.mb_pl_close));
		x.setTag("mb_window_close");
		float density = c.getResources().getDisplayMetrics().density;
		x.setBackground(PlatformUi.cardStates(c, 12 * density, 0x14FFFFFF, 0x33FFFFFF, 0x1FFFFFFF));
		x.setOnClickListener(v -> onClick.run());
		return x;
	}

	/** A game's own «Игроки» window, opened by the menu's «Игроки» in place of the list. */
	public interface PlayersWindow {
		/** @param back to call when the window closes: the menu comes back (focus on «Игроки») */
		void open(Runnable back);
	}

	private PlayersWindow playersWindow;

	/** (owner's brief «Реорганизация меню «Игроки»», 2026-12-11) «Игроки» opens this game's own window (count, players, the ways to connect). */
	public PauseMenu playersWindow(PlayersWindow w) {
		playersWindow = w;
		return this;
	}

	/** «✕» in this menu's header (the «Игроки» list) */
	private boolean closeX;

	/** whether «Игроки» ends with «Подключить геймпад» (where a gamepad is a player) */
	private boolean padPairInPlayers = true;

	/**
	 * (owner, 2026-12-11 19:07) «Игроки» without «Подключить геймпад»: a game played together only by its own
	 * way (Java: Bluetooth between two phones; its gamepad is one player's controls, in Управление → Геймпад).
	 */
	public PauseMenu playersWithoutPadPair() {
		padPairInPlayers = false;
		return this;
	}

	/** The «Игроки» list: this game's ways to play together, then «Подключить геймпад». */
	private void showPlayers() {
		if (playersWindow != null) {
			// the game's own window (owner's brief «Реорганизация меню «Игроки»», 2026-12-11)
			playersWindow.open(reopen != null ? this::backFromPlayers : () -> {
				if (onClose != null) onClose.run();
			});
			return;
		}
		// (owner, 2026-12-13: «неге кейбір эмуляторда әлі былай тұр?») every engine's «Игроки» as the libretro games':
		// the two columns of players-full.html — who plays with what on the left, the ways to connect as tiles on the right
		if (showPlayersWindow()) return;
		PauseMenu m = new PauseMenu(activity, activity.getString(R.string.mb_players_menu), title);
		m.closeX = true;
		// («Подключить геймпад» first, as in the ways' order: gamepad, network game, streaming — owner's brief «Реорганизация меню «Игроки»», 2026-12-11)
		if (padPairInPlayers) {
			int pads = GamepadBindings.connected().size();
			m.item(activity.getString(R.string.mb_pad_pair), activity.getString(R.string.mb_pad_pair_note)
					+ " \u00B7 " + (pads > 0 ? activity.getString(R.string.mb_pl_pads_on, pads)
					: activity.getString(R.string.mb_pl_not_connected)), () -> GamepadPair.show(activity));
			m.rows.get(m.rows.size() - 1).tag = "mb_players_pad_pair";
			m.rows.get(m.rows.size() - 1).iconRes = R.drawable.mb_g_ic_pad;
		}
		for (Entry e : players) {
			m.rows.add(e);
		}
		// UI-73: the ways to play together as the quick save's slots look (icon box, name, note, ›)
		for (Entry e : m.rows) e.boxed = true;
		if (reopen != null) {
			// MASTER-02-F01: a level of the menu — a window opened from it comes back to this list,
			// its Back / B to the main menu; the game stays paused all the while
			m.parent = this;
			m.reopen = this::showPlayers;
			m.ready = ready;
			m.onDismiss(this::backFromPlayers);
		} else {
			m.onDismiss(onClose);
		}
		m.show();
	}

	/**
	 * «Игроки» of an engine with its own ways (Dolphin, N64, Flycast, ARMSX2, Play!, Arcade, PSP): the window of the
	 * libretro games (PlayersUi, players-full.html) built from this menu's own lines. Left: player 1 — this phone's
	 * touch buttons or its gamepad — and player 2 — the second phone watching (streaming), the network game, or not
	 * connected. Right: «Подключить геймпад» (where a gamepad is a player) and each way of this game as a tile, its
	 * state from the line's own words ("… · вкл."). A way opens over the window; back, the states are read again.
	 */
	private boolean showPlayersWindow() {
		final android.content.Context c = activity;
		final android.widget.FrameLayout holder = new android.widget.FrameLayout(c);
		final android.os.Handler tick = new android.os.Handler(android.os.Looper.getMainLooper());
		final android.app.Dialog d = new android.app.Dialog(activity) {
			@Override
			public void onWindowFocusChanged(boolean hasFocus) {
				super.onWindowFocusChanged(hasFocus);
				// back from a way's own window: the states again
				if (hasFocus) fillPlayers(holder);
			}
		};
		app.emuvo.common.GamepadKeys.wrap(d); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		try {
			dressFamily(d, activity.getString(R.string.mb_players_menu), title, holder, false, null);
		} catch (RuntimeException e) {
			Log.w("PauseMenu", "players window", e);
			return false;
		}
		onTurn(holder, () -> fillPlayers(holder));
		selSlot = -1;
		// (owner, 2026-12-13 18:01) a place waits for a gamepad: the press of any gamepad here gives it that place
		d.setOnKeyListener((dlg, code, ev) -> {
			String res = PlayerPorts.reservation();
			android.view.InputDevice dev = ev.getDevice();
			if (res == null || !res.endsWith(" " + PlayerPorts.KIND_PAD) || dev == null || dev.isVirtual()
					|| (dev.getSources() & android.view.InputDevice.SOURCE_GAMEPAD) != android.view.InputDevice.SOURCE_GAMEPAD) return false;
			if (ev.getAction() == android.view.KeyEvent.ACTION_DOWN) {
				PlayerPorts.padPort(dev);
				fillPlayers(holder);
			}
			return true;
		});
		fillPlayers(holder);
		// a player who comes or goes while the window is open: shown at once (checked every second)
		final String[] seen = {playersState()};
		Runnable every = new Runnable() {
			@Override
			public void run() {
				if (!d.isShowing()) return;
				String now = playersState();
				if (!now.equals(seen[0])) {
					seen[0] = now;
					fillPlayers(holder);
				}
				tick.postDelayed(this, 1000);
			}
		};
		d.setOnDismissListener(x -> {
			tick.removeCallbacksAndMessages(null);
			String res = PlayerPorts.reservation();
			if (res != null && res.endsWith(" " + PlayerPorts.KIND_PAD)) PlayerPorts.cancelReserve();
			if (reopen != null) backFromPlayers();
			else if (onClose != null) onClose.run();
		});
		d.show();
		tick.postDelayed(every, 1000);
		return true;
	}

	/** what «Игроки» shows, in one line: a change redraws it */
	private static String playersState() {
		return java.util.Arrays.toString(PlayerPorts.owners()) + PlayerPorts.waiting() + PlayerPorts.reservation() + PlayerPorts.oneKey() + PlayerPorts.players() + PlayerPorts.firstPadName()
				+ StreamHost.viewerNames() + PhonePads.phones() + PlayerPorts.netPhones() + GamepadBindings.connected().size();
	}

	/**
	 * «Игроки» of an engine with its own ways (owner, 2026-12-13: the approved mockup emuvo-console-players). Left: «Кто
	 * играет · N» — this phone, then each player with where they play from (a gamepad, a phone watching, a phone
	 * gamepad, a phone of the netplay game or one through it), a dashed «Свободное место» while the game has places,
	 * the ones watching without a place. Right: the ways in one column, each with one line (green while it works) and
	 * «›». Every row one height, each text one line; in landscape only a column scrolls when it does not fit.
	 */
	private void fillPlayers(android.widget.FrameLayout holder) {
		android.content.Context c = activity;
		holder.removeAllViews();
		boolean land = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		java.util.List<android.view.InputDevice> pads = GamepadBindings.connected();
		String[] owners = PlayerPorts.owners(), names = PlayerPorts.names();
		// a game played by one per phone (PSP, Java): this phone only on the left
		boolean single = !padPairInPlayers;
		int cap = single ? 1 : PlayerPorts.players();
		java.util.LinkedHashMap<String, String> waiting = single ? new java.util.LinkedHashMap<>() : PlayerPorts.waiting();
		boolean canSwap = !waiting.isEmpty() && PlayerPorts.swappable();
		// (owner, 2026-12-13 17:56) every place a row: tap one, then choose on the right how it is played
		boolean slots = countKey != null && !single && PlayerPorts.swappable();
		if (!slots || selSlot >= cap) selSlot = -1;
		// left: who plays
		LinearLayout list = new LinearLayout(c);
		list.setOrientation(LinearLayout.VERTICAL);
		String first = PlayerPorts.firstPadName(), onePhone = PlayerPorts.onePhoneName();
		int playing = 1;
		String oneValue = onePhone != null ? activity.getString(R.string.mb_pw_src_phone, onePhone)
				: first != null ? activity.getString(R.string.mb_pw_src_pad, first) : activity.getString(R.string.mb_pw_touch);
		// (owner, 2026-12-13 22:10) another phone of a network game shows the game phone's list: player 1 is the game
		// phone's, this phone's own player at its number («Игрок N · вы»)
		int me = PlayerPorts.netLocalPort();
		View oneRow;
		if (me > 0) {
			String hn = PlayerPorts.netName(0);
			if (hn == null || hn.isEmpty()) hn = activity.getString(R.string.mb_pw_phone_n, 1);
			oneRow = PlayersUi.playerRow(c, 1, "1", activity.getString(R.string.mb_players_player, 1),
					activity.getString(R.string.mb_pw_src_net, hn), true, false);
		} else {
			oneRow = PlayersUi.playerRow(c, 1, "1", activity.getString(R.string.mb_pw_you), oneValue, first != null || onePhone != null, false);
			if (slots) slotRow(holder, oneRow, 0);
		}
		addRow(list, oneRow);
		int free = 0, streamPorts = 0, phonePorts = 0;
		for (int p = 1; p < Math.max(cap, me + 1); p++) {
			if (p == me) {
				View mine = PlayersUi.playerRow(c, p + 1, String.valueOf(p + 1), activity.getString(R.string.mb_players_player, p + 1)
						+ " · " + activity.getString(R.string.mb_tg_you), oneValue, first != null || onePhone != null, false);
				if (slots) slotRow(holder, mine, 0);
				addRow(list, mine);
				playing++;
				continue;
			}
			String key = owners[p], value = null;
			if (key != null) {
				String n = names[p] != null && !names[p].isEmpty() ? names[p] : activity.getString(R.string.mb_pw_phone_n, p + 1);
				if (key.startsWith(PlayerPorts.STREAM)) {
					value = activity.getString(R.string.mb_pw_src_stream, n);
					streamPorts++;
				} else if (key.startsWith(PhonePads.KEY)) {
					value = activity.getString(R.string.mb_pw_src_phone, n);
					phonePorts++;
				} else {
					value = activity.getString(R.string.mb_pw_src_pad, n);
				}
			} else {
				int[] net = PlayerPorts.netOwner(p);
				if (net != null) {
					String n = PlayerPorts.netName(net[0]);
					if (n == null || n.isEmpty()) n = activity.getString(R.string.mb_pw_phone_n, net[0] + 1);
					value = net[1] == 1 ? activity.getString(R.string.mb_pw_src_net, n) : activity.getString(R.string.mb_pw_src_via, n);
				}
			}
			if (value == null) {
				free++;
				if (slots) {
					// a free place of its own: tap it to choose who plays it
					View row = PlayersUi.playerRow(c, 0, String.valueOf(p + 1), activity.getString(R.string.mb_players_player, p + 1),
							activity.getString(R.string.mb_pw_free_slot), false, true);
					slotRow(holder, row, p);
					addRow(list, row);
				}
				continue;
			}
			playing++;
			View row = PlayersUi.playerRow(c, p + 1, String.valueOf(p + 1),
					activity.getString(R.string.mb_players_player, p + 1), value, true, false);
			if (slots && PlayerPorts.netOwner(p) == null) {
				slotRow(holder, row, p);
			} else if (key != null && canSwap) {
				// (owner, 2026-12-13 17:36) a player of this phone gives its place to one waiting: tap the row
				final int port = p;
				final String who = names[p] != null && !names[p].isEmpty() ? names[p] : value;
				PlayersUi.tappable(row, () -> giveFrom(port, who));
			}
			addRow(list, row);
		}
		if (free > 0 && !slots) {
			addRow(list, PlayersUi.playerRow(c, 0, "+", activity.getString(R.string.mb_pw_free),
					activity.getString(R.string.mb_pw_free_n, free, cap), false, true));
		}
		int viewers = StreamHost.viewerNames().size(), phones = PhonePads.phones();
		// (owner, 2026-12-13 17:36) the ones who came when every place was taken: «Ждут места», each can take a place
		int waitStream = 0, waitPhone = 0;
		if (!waiting.isEmpty()) {
			TextView wh = PlayersUi.heading(c, activity.getString(R.string.mb_pw_waiting, waiting.size()));
			LinearLayout.LayoutParams whp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			whp.topMargin = PlayersUi.dp(c, 12);
			list.addView(wh, whp);
			for (java.util.Map.Entry<String, String> w : waiting.entrySet()) {
				String k = w.getKey();
				if (k.startsWith(PlayerPorts.STREAM)) waitStream++;
				else if (k.startsWith(PhonePads.KEY)) waitPhone++;
				String n = w.getValue() != null && !w.getValue().isEmpty() ? w.getValue() : "?";
				View row = PlayersUi.playerRow(c, 0, "⏳", n, activity.getString(R.string.mb_pw_waits, cap), false, true);
				if (!slots && PlayerPorts.swappable() && cap > 1) PlayersUi.tappable(row, () -> takeFor(k, n));
				LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(c, PlayersUi.rowDp(c)));
				if (list.getChildAt(list.getChildCount() - 1) != wh) lp.topMargin = PlayersUi.dp(c, PlayersUi.gapDp(c));
				list.addView(row, lp);
			}
		}
		int over = single ? 0 : Math.max(0, viewers - streamPorts - waitStream) + Math.max(0, phones - phonePorts - waitPhone);
		if (over > 0) {
			addRow(list, PlayersUi.playerRow(c, 0, "👁", activity.getString(R.string.mb_pw_over, over),
					activity.getString(R.string.mb_pw_over_n, cap), false, true));
		}
		LinearLayout left = new LinearLayout(c);
		left.setOrientation(LinearLayout.VERTICAL);
		TextView who = PlayersUi.heading(c, single ? activity.getString(R.string.mb_pw_who, playing)
				: activity.getString(R.string.mb_pw_who_of, playing, cap));
		if (countKey != null && !single) {
			// the number of places beside «Кто играет»: − / + / Авто (fewer: the last ones wait)
			LinearLayout hr = new LinearLayout(c);
			hr.setOrientation(LinearLayout.HORIZONTAL);
			hr.setGravity(Gravity.CENTER_VERTICAL);
			who.setPadding(PlayersUi.dp(c, 2), 0, PlayersUi.dp(c, 2), 0);
			hr.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			int chosen = GamePlayers.chosen(c, countKey);
			hr.addView(PlayersUi.smallButton(c, "−", cap > 1, false, () -> setCount(holder, cap - 1)));
			TextView num = PlayersUi.label(c, LocaleText.integer(c, cap), 15, true);
			num.setGravity(Gravity.CENTER);
			LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(PlayersUi.dp(c, 22), ViewGroup.LayoutParams.WRAP_CONTENT);
			nlp.setMarginStart(PlayersUi.dp(c, 6));
			nlp.setMarginEnd(PlayersUi.dp(c, 6));
			hr.addView(num, nlp);
			hr.addView(PlayersUi.smallButton(c, "+", cap < countConsole, false, () -> setCount(holder, cap + 1)));
			View auto = PlayersUi.smallButton(c, activity.getString(R.string.mb_pw_auto), true, chosen <= 0, () -> setCount(holder, 0));
			LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			alp.setMarginStart(PlayersUi.dp(c, 6));
			hr.addView(auto, alp);
			// one height with the right column's heading: the rows of both start on one line
			left.addView(hr, PlayersUi.headingParams(c));
		} else {
			who.setGravity(Gravity.CENTER_VERTICAL);
			who.setPadding(PlayersUi.dp(c, 2), 0, PlayersUi.dp(c, 2), 0);
			left.addView(who, PlayersUi.headingParams(c));
		}
		// where the number of places comes from (the games list, the player's own, or the console's most)
		int source = single || countKey == null ? 0 : PlayerPorts.limitSource();
		TextView src = null;
		if (source != 0) {
			int listed = GamePlayers.listed(c, countKey);
			String t = source == 3 ? activity.getString(R.string.mb_pw_src_chosen, cap, listed > 0 ? Math.min(listed, countConsole) : countConsole)
					: activity.getString(source == 1 ? R.string.mb_pw_src_list : R.string.mb_pw_src_most, cap);
			src = PlayersUi.label(c, t, 12, false);
			src.setMaxLines(1);
			src.setEllipsize(android.text.TextUtils.TruncateAt.END);
			src.setPadding(PlayersUi.dp(c, 4), PlayersUi.dp(c, 10), PlayersUi.dp(c, 4), 0);
		}
		// right: the ways (or, a place chosen: how that place is played)
		LinearLayout ways = new LinearLayout(c);
		ways.setOrientation(LinearLayout.VERTICAL);
		String netOnT = activity.getString(R.string.mb_net_corner_on), streamOnT = activity.getString(R.string.mb_stream_menu_on);
		String onShort = " · " + activity.getString(R.string.mb_on_short), offShort = " · " + activity.getString(R.string.mb_off_short);
		Entry phoneEntry = null, netEntry = null, streamEntry = null;
		for (Entry e : players) {
			if (activity.getString(R.string.mb_phone_connect).equals(e.title)) phoneEntry = e;
			if (streamOnT.equals(e.title) || activity.getString(R.string.mb_stream_corner).equals(e.title)) streamEntry = e;
			if (netOnT.equals(e.title) || activity.getString(R.string.mb_net_corner).equals(e.title)) netEntry = e;
		}
		String rightTitle = activity.getString(R.string.mb_pw_ways);
		if (selSlot >= 0) {
			rightTitle = selSlot == 0 && me == 0 ? activity.getString(R.string.mb_pw_slot_one) : activity.getString(R.string.mb_pw_slot_how, selSlot == 0 ? me + 1 : selSlot + 1);
			fillSlot(holder, ways, selSlot, owners, names, waiting, phoneEntry, netEntry, streamEntry);
		} else {
			if (padPairInPlayers) {
				addRow(ways, PlayersUi.wayRow(c, "🎮", activity.getString(R.string.mb_pad_pair),
						pads.isEmpty() ? activity.getString(R.string.mb_pl2_pad_note) : activity.getString(R.string.mb_pw_pads_n, pads.size()),
						!pads.isEmpty(), () -> GamepadPair.show(activity)));
				ways.getChildAt(ways.getChildCount() - 1).setTag("mb_players_pad_pair");
			}
			// (owner, 2026-12-13 19:32: «барлығында ретімен тұр ма») one order on every engine: gamepad, phone as a
			// gamepad, the stream, «Сетевая игра», then the rest (the engines add them in their own order)
			java.util.List<Entry> ordered = new java.util.ArrayList<>(players);
			java.util.Collections.sort(ordered, (x, y) -> Integer.compare(wayRank(x), wayRank(y)));
			for (Entry e : ordered) {
				String name = e.title, note = e.value != null ? e.value : "";
				String glyph = e.icon != null ? e.icon : "•";
				boolean on = false;
				int rank = wayRank(e);
				if (rank == 1) {
					name = activity.getString(R.string.mb_pl_phone);
					glyph = "📱";
				} else if (rank == 2) {
					glyph = "📺";
				}
				if (netOnT.equals(name)) {
					name = activity.getString(R.string.mb_net_corner);
					on = true;
					int n = PlayerPorts.netPhones();
					note = n > 0 ? activity.getString(R.string.mb_pw_net_on, n) : activity.getString(R.string.mb_bt_connected);
				} else if (streamOnT.equals(name)) {
					name = activity.getString(R.string.mb_stream_corner);
					on = true;
					if (viewers > 0) {
						int sOver = Math.max(0, viewers - streamPorts);
						note = sOver > 0 && !single ? activity.getString(R.string.mb_pw_watching_some, viewers, viewers - sOver)
								: activity.getString(R.string.mb_pw_watching, viewers);
					} else {
						String pin = StreamHost.pin();
						note = pin != null ? "PIN " + pin : activity.getString(R.string.mb_bt_connected);
					}
				} else if (name.endsWith(onShort) || name.endsWith(offShort)) {
					// a switch (Java: «Bluetooth через Wi-Fi · вкл.»): its name, the state as the line
					on = name.endsWith(onShort);
					note = activity.getString(on ? R.string.mb_on_short : R.string.mb_off_short);
					name = name.substring(0, name.length() - (on ? onShort : offShort).length());
				} else if (rank == 1 && phones > 0) {
					on = true;
					note = activity.getString(R.string.mb_pw_pads_n, phones);
				}
				View w = PlayersUi.wayRow(c, glyph, name, note, on, () -> {
					if (e.action != null) e.action.run();
				});
				w.setTag(e.tag);
				addRow(ways, w);
			}
			if (slots) {
				// (FP09 №8) the hint only in portrait: in landscape the four ways fit without it
				if (!land) {
					TextView hint = PlayersUi.label(c, activity.getString(R.string.mb_pw_pick_hint), 12, false);
					hint.setPadding(PlayersUi.dp(c, 4), PlayersUi.dp(c, 10), PlayersUi.dp(c, 4), 0);
					ways.addView(hint);
				}
			}
		}
		LinearLayout right = new LinearLayout(c);
		right.setOrientation(LinearLayout.VERTICAL);
		right.addView(PlayersUi.columnHeading(c, rightTitle));
		if (land) {
			// side by side; only a column scrolls when its rows do not fit
			left.addView(scroller(c, list), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
			if (src != null) left.addView(src);
			right.addView(scroller(c, ways), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
			LinearLayout cols = new LinearLayout(c);
			cols.setOrientation(LinearLayout.HORIZONTAL);
			cols.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
			LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
			rlp.setMarginStart(PlayersUi.dp(c, 16));
			cols.addView(right, rlp);
			holder.addView(cols, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		} else {
			left.addView(list);
			if (src != null) left.addView(src);
			right.addView(ways);
			LinearLayout all = new LinearLayout(c);
			all.setOrientation(LinearLayout.VERTICAL);
			all.addView(left);
			LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			rlp.topMargin = PlayersUi.dp(c, 18);
			all.addView(right, rlp);
			holder.addView(familyScroll(c, all), new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		}
	}

	/** a way's place in the one order: 1 phone as a gamepad, 2 the stream, 3 «Сетевая игра», 4 the rest */
	private int wayRank(Entry e) {
		String t = e.title;
		if (t == null) return 4;
		if (t.equals(activity.getString(R.string.mb_phone_connect))) return 1;
		if (t.equals(activity.getString(R.string.mb_stream_corner)) || t.equals(activity.getString(R.string.mb_stream_menu_on))) return 2;
		if (t.equals(activity.getString(R.string.mb_net_corner)) || t.equals(activity.getString(R.string.mb_net_corner_on))) return 3;
		return 4;
	}

	/** (owner, 2026-12-13 18:01) the game's places in «Игроки»: its key and the console's most (null: not shown) */
	private String countKey;
	private int countConsole;
	/** the place chosen on the left (0-based), -1: none */
	private int selSlot = -1;

	/** «Кто играет» shows the number of places with − / + / Авто (the engines with their own «Игроки» window). */
	public PauseMenu playersCount(String gameKey, int console) {
		countKey = gameKey;
		countConsole = console;
		return this;
	}

	/** − / + / Авто: the player's own number of places (0: the games list's), at once */
	private void setCount(android.widget.FrameLayout holder, int n) {
		if (countKey == null) return;
		int listed = GamePlayers.listed(activity, countKey);
		int auto = listed > 0 ? Math.min(listed, countConsole) : countConsole;
		GamePlayers.choose(activity, countKey, n == auto ? 0 : Math.max(0, Math.min(countConsole, n)));
		GamePlayers.apply(activity, countKey, countConsole);
		fillPlayers(holder);
	}

	/** a place's row: tap it to choose (again: let go); the chosen one framed */
	private void slotRow(android.widget.FrameLayout holder, View row, int port) {
		PlayersUi.tappable(row, () -> {
			selSlot = selSlot == port ? -1 : port;
			if (selSlot != port) PlayerPorts.cancelReserve();
			fillPlayers(holder);
		}, false);
		if (selSlot == port) PlayersUi.markChosen(row);
	}

	/**
	 * The right column for the chosen place: how it is played — on-screen buttons (player 1), a gamepad (the next
	 * pressed takes it), a phone gamepad (QR; the next phone takes it), the netplay game; a taken place also gives
	 * itself to one waiting or is set free.
	 */
	private void fillSlot(android.widget.FrameLayout holder, LinearLayout ways, int port, String[] owners, String[] names,
						  java.util.LinkedHashMap<String, String> waiting, Entry phoneEntry, Entry netEntry, Entry streamEntry) {
		android.content.Context c = activity;
		String res = PlayerPorts.reservation();
		if (res != null && res.equals(port + " " + PlayerPorts.KIND_PAD)) {
			// waiting for a press on the gamepad that is to play this place
			LinearLayout box = PlayersUi.card(c, null);
			box.setOrientation(LinearLayout.VERTICAL);
			box.setGravity(Gravity.CENTER_HORIZONTAL);
			box.setPadding(PlayersUi.dp(c, 12), PlayersUi.dp(c, 14), PlayersUi.dp(c, 12), PlayersUi.dp(c, 12));
			box.addView(PlayersUi.lineIconView(c, R.drawable.mb_g_ic_pad, c.getColor(R.color.mb_g_text)),
					new LinearLayout.LayoutParams(PlayersUi.dp(c, 28), PlayersUi.dp(c, 28)));
			TextView t = PlayersUi.label(c, activity.getString(R.string.mb_pw_press_any), 14.5f, true);
			t.setGravity(Gravity.CENTER);
			box.addView(t);
			TextView t2 = PlayersUi.label(c, activity.getString(R.string.mb_pw_will_be, port + 1), 12, false);
			t2.setGravity(Gravity.CENTER);
			t2.setPadding(0, PlayersUi.dp(c, 4), 0, PlayersUi.dp(c, 10));
			box.addView(t2);
			box.addView(PlayersUi.button(c, activity.getString(R.string.mb_pw_cancel), false, () -> {
				PlayerPorts.cancelReserve();
				fillPlayers(holder);
			}), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			ways.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			addRow(ways, PlayersUi.wayRow(c, "＋", activity.getString(R.string.mb_pw_new_pad), activity.getString(R.string.mb_pw_new_pad_note),
					false, () -> GamepadPair.show(activity)));
			return;
		}
		if (port == 0) {
			boolean touch = PlayerPorts.oneKey() == null;
			addRow(ways, PlayersUi.wayRow(c, "✋", activity.getString(R.string.mb_pw_touch_way), activity.getString(R.string.mb_pw_touch_note),
					touch, () -> {
						PlayerPorts.cancelReserve();
						PlayerPorts.touchOnly();
						fillPlayers(holder);
					}));
		}
		addRow(ways, PlayersUi.wayRow(c, "🎮", activity.getString(R.string.mb_pw_pad_way), activity.getString(R.string.mb_pw_pad_note),
				false, () -> {
					PlayerPorts.reserve(port, PlayerPorts.KIND_PAD);
					fillPlayers(holder);
				}));
		if (phoneEntry != null) {
			final Entry pe = phoneEntry;
			addRow(ways, PlayersUi.wayRow(c, "📱", activity.getString(R.string.mb_pl_phone), activity.getString(R.string.mb_pw_phone_note),
					false, () -> {
						PlayerPorts.reserve(port, PhonePads.KEY);
						if (pe.action != null) pe.action.run();
					}));
		}
		// (owner, 2026-12-13 19:04: «антағы эмуляторларда трансляция деген барғой») the stream: a phone watches the game
		// and plays this place
		if (port > 0 && streamEntry != null) {
			final Entry se = streamEntry;
			addRow(ways, PlayersUi.wayRow(c, "📺", activity.getString(R.string.mb_stream_corner), activity.getString(R.string.mb_pw_stream_note),
					false, () -> {
						PlayerPorts.reserve(port, PlayerPorts.STREAM);
						if (se.action != null) se.action.run();
					}));
		}
		if (port > 0 && netEntry != null) {
			final Entry ne = netEntry;
			addRow(ways, PlayersUi.wayRow(c, "🌐", activity.getString(R.string.mb_net_corner), activity.getString(R.string.mb_pw_net_note),
					false, () -> {
						if (ne.action != null) ne.action.run();
					}));
		}
		if (port > 0 && owners[port] != null) {
			String now = names[port] != null && !names[port].isEmpty() ? names[port] : "?";
			if (!waiting.isEmpty()) {
				TextView gh = PlayersUi.heading(c, activity.getString(R.string.mb_pw_give_head));
				gh.setPadding(gh.getPaddingLeft(), PlayersUi.dp(c, 12), gh.getPaddingRight(), gh.getPaddingBottom());
				ways.addView(gh);
				for (java.util.Map.Entry<String, String> w : waiting.entrySet()) {
					String k = w.getKey(), n = w.getValue() != null && !w.getValue().isEmpty() ? w.getValue() : "?";
					View r = PlayersUi.wayRow(c, "⏳", n, activity.getString(R.string.mb_pw_give_row, port + 1, now), false, () -> {
						PlayerPorts.swap(port, k);
						fillPlayers(holder);
					});
					LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(c, PlayersUi.rowDp(c)));
					if (ways.getChildAt(ways.getChildCount() - 1) != gh) lp.topMargin = PlayersUi.dp(c, PlayersUi.gapDp(c));
					ways.addView(r, lp);
				}
			}
			addRow(ways, PlayersUi.wayRow(c, "✕", activity.getString(R.string.mb_pw_free_place), activity.getString(R.string.mb_pw_free_note),
					false, () -> {
						PlayerPorts.toWaiting(port);
						fillPlayers(holder);
					}));
		}
	}

	/** «Игрок N · name — отдать место»: the ones waiting; the chosen one plays N, this one waits (first in turn) */
	private void giveFrom(int port, String who) {
		java.util.List<String> keys = new java.util.ArrayList<>(PlayerPorts.waiting().keySet());
		java.util.List<String> shown = new java.util.ArrayList<>(PlayerPorts.waiting().values());
		if (keys.isEmpty()) return;
		CharSequence[] items = new CharSequence[keys.size()];
		for (int i = 0; i < items.length; i++) {
			String n = shown.get(i) == null || shown.get(i).isEmpty() ? "?" : shown.get(i);
			items[i] = n + "  •  " + activity.getString(R.string.mb_pw_becomes, port + 1);
		}
		choice(activity, activity.getString(R.string.mb_pw_give, port + 1, who), null, items, -1,
				which -> PlayerPorts.swap(port, keys.get(which)), null);
	}

	/** «name — занять место»: the players of this phone's gamepads and phones; the chosen one waits */
	private void takeFor(String waitingKey, String who) {
		String[] owners = PlayerPorts.owners(), names = PlayerPorts.names();
		java.util.List<Integer> ports = new java.util.ArrayList<>();
		java.util.List<CharSequence> items = new java.util.ArrayList<>();
		for (int p = 1; p < PlayerPorts.players(); p++) {
			if (owners[p] == null) continue;
			ports.add(p);
			String n = names[p] == null || names[p].isEmpty() ? "?" : names[p];
			items.add(activity.getString(R.string.mb_pw_instead, p + 1) + "  •  " + activity.getString(R.string.mb_pw_will_wait, n));
		}
		if (ports.isEmpty()) return;
		choice(activity, activity.getString(R.string.mb_pw_take, who), null, items.toArray(new CharSequence[0]), -1,
				which -> PlayerPorts.swap(ports.get(which), waitingKey), null);
	}

	private static ScrollView scroller(android.content.Context c, View content) {
		ScrollView sv = new ScrollView(c);
		sv.setVerticalScrollBarEnabled(false);
		sv.setVerticalFadingEdgeEnabled(true);
		sv.setFadingEdgeLength(PlayersUi.dp(c, 18));
		sv.addView(content);
		return sv;
	}

	/** a row of «Игроки» at its one height, 8 dp under the one before */
	private static void addRow(LinearLayout list, View row) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, PlayersUi.dp(list.getContext(), PlayersUi.rowDp(list.getContext())));
		if (list.getChildCount() > 0) lp.topMargin = PlayersUi.dp(list.getContext(), PlayersUi.gapDp(list.getContext()));
		list.addView(row, lp);
	}

	/** The «Игроки» list closed by Back / B / a tap outside: the main menu again, focus on «Игроки». */
	private void backFromPlayers() {
		chosenTag = "mb_pause_players";
		held = true;
		covered = true; // the list itself covered the game
		watch();
	}

	private static String capital(String s) {
		return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	/** A choice's callback: the chosen line's index. */
	public interface Pick {
		void pick(int which);
	}

	/**
	 * A choice in the pause menu's own look (slots, orientation, the ways to play together…; owner,
	 * 2026-11-29: not Android's grey dialog). A line "A  •  B" shows A with B under it.
	 * {@code checked}: the current line (✓) or -1; {@code cancel}: Back / B / a tap outside, or null.
	 */
	public static PauseMenu choice(Activity a, CharSequence title, CharSequence subtitle, CharSequence[] items,
								   int checked, Pick pick, Runnable cancel) {
		return choice(a, title, subtitle, items, checked, pick, cancel, null);
	}

	/** {@code always}: after the choice or the cancel, whichever (as a dialog's dismiss listener). */
	public static PauseMenu choice(Activity a, CharSequence title, CharSequence subtitle, CharSequence[] items,
								   int checked, Pick pick, Runnable cancel, Runnable always) {
		PauseMenu m = new PauseMenu(a, String.valueOf(title), subtitle == null ? null : subtitle.toString());
		final boolean[] chosen = {false};
		// UI-72: «Быстрое сохранение» / «Быстрая загрузка»: the engines' «Слот N  •  …» lines drawn as
		// slots (filled: «Сохранено» and ✓; empty: «Пусто» and ›; loading: an empty one dimmed, not chosen)
		String t = String.valueOf(title);
		boolean saving = t.equals(a.getString(R.string.mb_save_state));
		boolean slots = saving || t.equals(a.getString(R.string.mb_load_state));
		String empty = a.getString(R.string.mb_slot_empty);
		for (int i = 0; i < items.length; i++) {
			String line = String.valueOf(items[i]);
			String value = null;
			int k = line.indexOf("  \u2022  ");
			if (k > 0) {
				value = line.substring(k + 5);
				line = line.substring(0, k);
			}
			final int which = i;
			m.item((i == checked ? "\u2713  " : "") + line, value, () -> {
				chosen[0] = true;
				pick.pick(which);
			});
			Entry en = m.rows.get(m.rows.size() - 1);
			en.tag = "mb_choice_" + i;
			en.choice = true;
			if (slots) {
				m.loadingSlots = !saving;
				en.slot = true;
				en.filled = value != null && !value.trim().equalsIgnoreCase(empty);
				en.locked = !saving && !en.filled;
				en.value = en.filled ? a.getString(R.string.mb_state_saved) : capital(empty);
			}
		}
		m.onDismiss(() -> {
			if (!chosen[0] && cancel != null) cancel.run();
			if (always != null) always.run();
		});
		m.show();
		return m;
	}

	/**
	 * Another dialog in the pause menu's look (the players' places…): our panel with the title on
	 * top around its content. Call instead of setTitle + setContentView, before show().
	 */
	public static void dress(android.app.Dialog d, String title, String subtitle, View content) {
		dress(d, title, subtitle, content, false);
	}

	/**
	 * @param closeX a «✕» at the title's right that closes the window (a main window: «Игроки»; owner's brief «Реорганизация меню «Игроки»», 2026-12-11)
	 */
	public static void dress(android.app.Dialog d, String title, String subtitle, View content, boolean closeX) {
		dress(d, title, subtitle, content, closeX, 560);
	}

	/** @param maxWidthDp the window's widest (560 for the menus; «Игроки» and its windows in two columns are wider) */
	public static void dress(android.app.Dialog d, String title, String subtitle, View content, boolean closeX, int maxWidthDp) {
		dress(d, title, subtitle, content, closeX, maxWidthDp, false);
	}

	/**
	 * FP09 №6 (owner, 2026-12-14): a window of the menu in its «Премиум» look — «‹» at the title (back to the menu, as
	 * Back / B), a larger title, as large as the menu when it fits.
	 */
	public static void dressBack(android.app.Dialog d, String title, String subtitle, View content) {
		dress(d, title, subtitle, content, false, 560, true);
	}

	/**
	 * FP09 №8–14 (owner, 2026-12-14 17:05 «Енгіз»): «Игроки» and the windows opened from it, one size per orientation —
	 * min(820 dp, 94 %) wide and 90 % of the usable height high, whatever they hold — so a window opened from another
	 * covers it exactly (nothing stacked, nothing jumps). The premium header: «‹» (when {@code back}), the title on one
	 * line, the game under it, «✕». {@code content} fills what is left (it scrolls itself where it must); {@code foot}
	 * (the buttons), when not null, stays at the bottom under a thin line.
	 */
	public static void dressFamily(android.app.Dialog d, String title, String subtitle, View content, boolean back, View foot) {
		MbNotice.track(d);
		android.content.Context c = d.getContext();
		float den = c.getResources().getDisplayMetrics().density;
		try {
			d.requestWindowFeature(Window.FEATURE_NO_TITLE);
		} catch (RuntimeException ignored) {
			// (already has its content)
		}
		LinearLayout box = new LinearLayout(c);
		box.setOrientation(LinearLayout.VERTICAL);
		box.setBackground(panel(c));
		LinearLayout head = new LinearLayout(c);
		head.setOrientation(LinearLayout.HORIZONTAL);
		head.setGravity(Gravity.CENTER_VERTICAL);
		int s = (int) (40 * den + 0.5f);
		if (back) {
			LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(s, s);
			blp.setMarginEnd((int) (14 * den));
			head.addView(backButton(c, d::dismiss), blp);
		}
		LinearLayout titles = new LinearLayout(c);
		titles.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(c);
		t.setText(title);
		t.setTextColor(c.getColor(R.color.mb_g_text));
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setMaxLines(1);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		titles.addView(t);
		final boolean autoTitle = android.os.Build.VERSION.SDK_INT >= 26;
		TextView st = null;
		if (subtitle != null && !subtitle.isEmpty()) {
			st = new TextView(c);
			st.setText(subtitle);
			st.setTextColor(c.getColor(R.color.mb_g_text2));
			st.setTextSize(13.5f);
			st.setMaxLines(1);
			st.setEllipsize(android.text.TextUtils.TruncateAt.END);
			st.setPadding(0, (int) (2 * den), 0, 0);
			titles.addView(st);
		}
		head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		View x = premClose(c, d::dismiss);
		LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(s, s);
		xlp.setMarginStart((int) (14 * den));
		head.addView(x, xlp);
		box.addView(head);
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
		box.addView(content, clp);
		View line = null;
		if (foot != null) {
			line = new View(c);
			line.setBackgroundColor(0x12FFFFFF);
			box.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) den)));
			box.addView(foot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		}
		final View fLine = line;
		final TextView fSt = st;
		Runnable look = () -> {
			boolean land = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
			int px = (int) ((land ? 18 : 20) * den);
			box.setPadding(px, (int) ((land ? 14 : 22) * den), px, (int) ((land ? 14 : 18) * den));
			// (w6 shots: «Searching for a netw…») a long title smaller (down to 16 sp), never cut
			if (autoTitle) t.setAutoSizeTextTypeUniformWithConfiguration(16, land ? 20 : 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
			else t.setTextSize(land ? 20 : 22);
			((LinearLayout.LayoutParams) content.getLayoutParams()).topMargin = (int) ((land ? 10 : 16) * den);
			if (fLine != null) {
				LinearLayout.LayoutParams ll = (LinearLayout.LayoutParams) fLine.getLayoutParams();
				ll.topMargin = (int) ((land ? 8 : 10) * den);
				ll.bottomMargin = (int) ((land ? 8 : 12) * den);
			}
		};
		look.run();
		d.setContentView(box);
		Window w = d.getWindow();
		if (w != null) {
			w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
			w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
			w.setDimAmount(0.45f);
			Runnable size = () -> {
				look.run();
				android.graphics.Rect area = NetDialogs.usable(c);
				w.setLayout(Math.min((int) (820 * den), (int) (area.width() * 0.94f)), (int) (area.height() * 0.9f));
				box.requestLayout();
			};
			size.run();
			onTurn(box, size);
			box.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
				if (has) box.post(size);
			});
		}
		if (w != null && Motion.on(c)) w.setWindowAnimations(R.style.MbUiDialogMotion);
		d.setOnShowListener(xx -> {
			SystemBars.hide(d.getWindow(), false);
			centreOnDisplay(d.getWindow());
		});
	}

	/** «✕» of the premium windows: the premium card with the line cross */
	public static View premClose(android.content.Context c, Runnable onClick) {
		float density = c.getResources().getDisplayMetrics().density;
		android.widget.FrameLayout b = new android.widget.FrameLayout(c);
		b.setBackground(premCard(c, (int) (14 * density), false));
		b.setFocusable(true);
		b.setClickable(true);
		b.setTag("mb_window_close");
		b.setContentDescription(c.getString(R.string.mb_pl_close));
		android.widget.ImageView i = new android.widget.ImageView(c);
		i.setImageResource(R.drawable.mb_p_ic_close);
		i.setColorFilter(c.getColor(R.color.mb_g_text));
		i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		int sz = (int) (18 * density + 0.5f);
		b.addView(i, new android.widget.FrameLayout.LayoutParams(sz, sz, Gravity.CENTER));
		b.setOnClickListener(v -> onClick.run());
		return b;
	}

	/** a scroller of the family windows: no bar, the edge fades where more is hidden */
	public static ScrollView familyScroll(android.content.Context c, View content) {
		ScrollView sv = new ScrollView(c);
		sv.setVerticalScrollBarEnabled(false);
		sv.setVerticalFadingEdgeEnabled(true);
		sv.setFadingEdgeLength(PlayersUi.dp(c, 18));
		sv.setClipToPadding(false);
		sv.addView(content);
		return sv;
	}

	/** the buttons of a family window's foot, at the end (landscape) or sharing the width (portrait) */
	public static View familyFoot(android.content.Context c, View... buttons) {
		return PlayersUi.buttons(c, buttons);
	}

	/** The premium menu's last height (px) in the screen's present orientation, 0 when not known yet. */
	public static int menuHeight(android.content.Context c) {
		return MENU_H[c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 1 : 0];
	}

	/** The game's name as the menu shows it, or null. */
	public static String gameTitle(Activity a) {
		PauseMenu mm = main(a);
		return mm == null ? null : mm.title;
	}

	/** The game and its console as the menu shows them (for a window opened from it), or {@code fallback}. */
	public static String gameLine(Activity a, String fallback) {
		PauseMenu mm = main(a);
		if (mm == null || mm.title == null) return fallback;
		return mm.title + (mm.subtitle != null ? " \u00B7 " + mm.subtitle : "");
	}

	/**
	 * (owner, 2026-12-15 «Енгіз», EMUVO_JOIN_GAME.html) a premium window with «‹» at its title, as tall as its content (not
	 * the pause menu's height: the «Присоединиться к игре» windows, one over the keyboard)
	 */
	public static void dressBackOwn(android.app.Dialog d, String title, String subtitle, View content, int maxWidthDp) {
		dress(d, title, subtitle, content, false, maxWidthDp, true, true);
	}

	private static void dress(android.app.Dialog d, String title, String subtitle, View content, boolean closeX, int maxWidthDp,
							  boolean back) {
		dress(d, title, subtitle, content, closeX, maxWidthDp, back, false);
	}

	private static void dress(android.app.Dialog d, String title, String subtitle, View content, boolean closeX, int maxWidthDp,
							  boolean back, boolean ownSize) {
		MbNotice.track(d); // (MANUAL-05) notices over Emuvo's dialogs
		android.content.Context c = d.getContext();
		float density = c.getResources().getDisplayMetrics().density;
		int p = (int) (16 * density + 0.5f);
		try {
			d.requestWindowFeature(Window.FEATURE_NO_TITLE);
		} catch (RuntimeException ignored) {
			// (already has its content: the title area stays)
		}
		LinearLayout box = new LinearLayout(c);
		box.setOrientation(LinearLayout.VERTICAL);
		box.setPadding(p + p / 4, p + p / 4, p + p / 4, p);
		boolean landD = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		if (back) box.setPadding((int) ((landD ? 18 : 20) * density), (int) ((landD ? 14 : 24) * density),
				(int) ((landD ? 18 : 20) * density), (int) ((landD ? 14 : 20) * density));
		box.setBackground(panel(c));
		TextView t = new TextView(c);
		t.setText(title);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(PlatformUi.SP_TITLE); // UI-87.10: a window title, 20 sp as the other dialogs' (was 19)
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		// UI-87.3: a long title (translations) on a second line, not cut at once
		t.setMaxLines(2);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		LinearLayout titles = box;
		if (back) {
			t.setTextSize(landD ? 20 : 22);
			t.setMaxLines(1);
			LinearLayout head = new LinearLayout(c);
			head.setOrientation(LinearLayout.HORIZONTAL);
			head.setGravity(Gravity.CENTER_VERTICAL);
			int s = (int) ((landD ? 40 : 44) * density);
			LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(s, s);
			blp.setMarginEnd((int) (14 * density));
			head.addView(backButton(c, d::dismiss), blp);
			titles = new LinearLayout(c);
			titles.setOrientation(LinearLayout.VERTICAL);
			head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			box.addView(head);
		} else if (closeX) {
			// the title and the game's name on the left, «✕» on the right
			LinearLayout head = new LinearLayout(c);
			head.setOrientation(LinearLayout.HORIZONTAL);
			head.setGravity(Gravity.CENTER_VERTICAL);
			titles = new LinearLayout(c);
			titles.setOrientation(LinearLayout.VERTICAL);
			head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			int s = (int) (40 * density);
			LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(s, s);
			xlp.setMarginStart((int) (8 * density));
			head.addView(closeButton(c, d::dismiss), xlp);
			box.addView(head);
		}
		titles.addView(t);
		if (subtitle != null) {
			TextView st = new TextView(c);
			st.setText(subtitle);
			st.setTextColor(st.getContext().getColor(R.color.mb_g_text2));
			st.setTextSize(PlatformUi.SP_SECONDARY);
			st.setPadding(0, (int) (2 * density), 0, 0);
			if (back) {
				st.setTextSize(13.5f);
				st.setMaxLines(1);
				st.setEllipsize(android.text.TextUtils.TruncateAt.END);
			}
			titles.addView(st);
		}
		LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		clp.topMargin = (int) ((back ? (landD ? 12 : 18) : 8) * density);
		box.addView(content, clp);
		d.setContentView(box);
		Window w = d.getWindow();
		if (w != null) {
			w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
			// the game behind: moderately dimmed (UI-68)
			w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
			w.setDimAmount(0.45f);
			// UI-87.6: of the usable area (a side cutout, bars), not the whole display. MASTER-02-QA-004:
			// measured again when the screen turns — the game screens take the turn themselves
			// (configChanges), so an open window is not made again and kept the old width (cut off in
			// portrait after a turn from landscape)
			Runnable size = () -> {
				android.graphics.Rect area = NetDialogs.usable(c);
				int width = Math.min((int) (maxWidthDp * density), (int) (area.width() * 0.94f));
				int height = (int) (area.height() * 0.9f);
				content.setLayoutParams(clp);
				w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
				int o = c.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 1 : 0;
				if (back && !ownSize && MENU_H[o] > 0 && MENU_H[o] <= height) {
					// as large as the menu it came from (nothing jumps between them); the content fills it
					LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
					fill.topMargin = clp.topMargin;
					content.setLayoutParams(fill);
					w.setLayout(width, MENU_H[o]);
					return;
				}
				// (owner, 2026-12-13 21:03/21:15, Samsung with large text: the bottom of «Игроки» cut off, nothing
				// scrolled) checked after each layout, not once before the window is shown (its height was 0 then)
				Object was = box.getTag(R.id.mb_dress_fit);
				if (was instanceof View.OnLayoutChangeListener) box.removeOnLayoutChangeListener((View.OnLayoutChangeListener) was);
				View.OnLayoutChangeListener fit = new View.OnLayoutChangeListener() {
					@Override
					public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
						if (v.getHeight() <= height) return;
						// too tall: the content scrolls in what is left under the title
						v.removeOnLayoutChangeListener(this);
						LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
						fill.topMargin = clp.topMargin;
						v.post(() -> {
							content.setLayoutParams(fill);
							w.setLayout(width, height);
						});
					}
				};
				box.setTag(R.id.mb_dress_fit, fit);
				box.addOnLayoutChangeListener(fit);
			};
			size.run();
			onTurn(box, size);
			// back over the game from another screen (a panel, the settings): measured again
			box.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
				if (has) box.post(size);
			});
		}
		if (w != null && Motion.on(c)) w.setWindowAnimations(R.style.MbUiDialogMotion);
		d.setOnShowListener(x -> {
			SystemBars.hide(d.getWindow(), false);
			centreOnDisplay(d.getWindow());
			if (content instanceof android.view.ViewGroup) Motion.stagger((android.view.ViewGroup) content, 0, 10);
		});
	}

	/**
	 * MASTER-02-QA-004: {@code r} runs (on the main thread, after the new layout) each time the
	 * screen turns while {@code v} is shown. The game screens handle a turn themselves
	 * (configChanges), so their windows are not made again by Android.
	 */
	public static void onTurn(View v, Runnable r) {
		android.content.Context app = v.getContext().getApplicationContext();
		final int[] last = {v.getResources().getConfiguration().orientation};
		android.content.ComponentCallbacks cb = new android.content.ComponentCallbacks() {
			@Override
			public void onConfigurationChanged(@androidx.annotation.NonNull android.content.res.Configuration nc) {
				if (nc.orientation == last[0]) return;
				last[0] = nc.orientation;
				v.post(r);
				// (owner, 2026-12-13 23:00: back from Android's Wi-Fi panel, which turned the screen, the window stayed
				// as narrow as in portrait) measured again once the game's window is laid out in the new turn
				v.postDelayed(r, 400);
				v.postDelayed(r, 1000);
			}

			@Override
			public void onLowMemory() {
			}
		};
		v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
			@Override
			public void onViewAttachedToWindow(View x) {
				app.registerComponentCallbacks(cb);
			}

			@Override
			public void onViewDetachedFromWindow(View x) {
				app.unregisterComponentCallbacks(cb);
			}
		});
	}

	/** A line of the list below the top row. */
	public PauseMenu item(String title, String value, Runnable action) {
		return item(title, value, null, action);
	}

	/**
	 * A line of the list; {@code disabledNote} != null: shown greyed, the note explains why (the
	 * four lines are on every engine, owner 2026-12-01: «Перезапустить игру» before the game runs).
	 */
	public PauseMenu item(String title, String value, String disabledNote, Runnable action) {
		Entry e = new Entry();
		e.title = title;
		e.value = value;
		e.disabledNote = disabledNote;
		e.action = action;
		e.leaves = title != null && title.equals(activity.getString(R.string.mb_start_over));
		rows.add(e);
		return this;
	}

	/** Called whenever the menu goes away (any choice, back, B, a tap outside): resume here. */
	public PauseMenu onDismiss(Runnable r) {
		onClose = r;
		return this;
	}

	public boolean isShowing() {
		return dialog != null && dialog.isShowing();
	}

	/**
	 * MASTER-02-F01: the menu comes back after a window or screen opened from it (slots, «Экран»,
	 * «Игроки», «Контроллер», the game's settings, Controls, Report) closes, and the game stays
	 * paused meanwhile; only «Продолжить» and Back / B on this menu resume it (its onDismiss).
	 * {@code show}: the game screen's own method that builds and shows its menu; {@code ready}:
	 * false while the screen cannot show it yet (the button editor open…), or null.
	 */
	public PauseMenu reopenWith(Runnable show, Ready ready) {
		this.reopen = show;
		this.ready = ready;
		return this;
	}

	/**
	 * The menu is open, or a window / screen opened from it is (or the menu is about to come back):
	 * the game must stay paused. The game screens check this where they used to check isShowing().
	 */
	public boolean isHeld() {
		return isShowing() || held;
	}

	public void dismiss() {
		if (BuildConfig.DEBUG && dialog != null && dialog.isShowing())
			android.util.Log.d("MBTEST", "pause menu dismiss() by", new Throwable()); // the call's path
		if (dialog != null) dialog.dismiss();
	}

	/**
	 * (MANUAL QA 02 §5) the menu does not come back: the screen opened from it led somewhere else
	 * (Управление → «Изменить»: the button editor opens on the game instead).
	 */
	public void release() {
		stopWaiting();
	}

	public void show() {
		dialog = new android.app.Dialog(activity) {
			// debug builds: what reaches the menu's window (pfc3h: «cancelled» ~2 s after it opened, in portrait,
			// with no tap from the test) — keys with their device, touches with their place
			@Override
			public boolean dispatchKeyEvent(KeyEvent ev) {
		ev = app.emuvo.common.PadFix.fix(ev); // a Sony pad with the wrong key layout (PadFix)
				if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pause menu key " + KeyEvent.keyCodeToString(ev.getKeyCode())
						+ " action " + ev.getAction() + " device " + ev.getDeviceId() + " source 0x" + Integer.toHexString(ev.getSource())
						+ " repeat " + ev.getRepeatCount());
				return super.dispatchKeyEvent(ev);
			}

			@Override
			public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
				if (BuildConfig.DEBUG && ev.getActionMasked() != android.view.MotionEvent.ACTION_MOVE)
					android.util.Log.d("MBTEST", "pause menu touch " + ev.getActionMasked() + " at " + (int) ev.getRawX() + "," + (int) ev.getRawY()
							+ " device " + ev.getDeviceId() + " source 0x" + Integer.toHexString(ev.getSource()));
				return super.dispatchTouchEvent(ev);
			}
		};
		app.emuvo.common.GamepadKeys.wrap(dialog); // (owner 2026-12-17) A chooses, B closes, X / Y nothing
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		// UI-88.6: the menu's own root builds the layout of the current orientation, and again when
		// the phone turns while it is open (the game screens handle the turn themselves: no restart)
		android.widget.FrameLayout root = new android.widget.FrameLayout(activity) {
			private int orientation = activity.getResources().getConfiguration().orientation;

			@Override
			protected void onConfigurationChanged(android.content.res.Configuration c) {
				super.onConfigurationChanged(c);
				if (c.orientation == orientation) return;
				orientation = c.orientation;
				tight = false;
				twoCols = false;
				View f = findFocus();
				Object focusTag = f != null ? f.getTag() : null;
				removeAllViews();
				View first = build(this, false);
				View again = focusTag != null ? findViewWithTag(focusTag) : null;
				if (again != null) again.requestFocus();
				else if (first != null) first.requestFocus();
			}
		};
		dialog.setContentView(root);
		View first = build(root, true);
		Window w = dialog.getWindow();
		if (w != null) {
			w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
			// the game's own picture behind, moderately dimmed (UI-68)
			w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
			w.setDimAmount(0.45f);
		}
		// gamepad: A chooses the focused entry, B closes (d-pad moves the focus by itself)
		dialog.setOnKeyListener((d, keyCode, ev) -> {
			if (ev.getAction() != KeyEvent.ACTION_UP) {
				return keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_BUTTON_B;
			}
			if (keyCode == KeyEvent.KEYCODE_BUTTON_A) {
				View f = root.findFocus();
				if (f != null) f.performClick();
				return true;
			}
			if (keyCode == KeyEvent.KEYCODE_BUTTON_B) {
				dialog.dismiss();
				return true;
			}
			return false;
		});
		PlayClock.menu(dialog, true); // FEATURE-22: no play time while the menu is open
		PadRumble.stopAll(dialog.getContext()); // FEATURE-44: no vibration left running under the menu
		if (BuildConfig.DEBUG) {
			// (FP06 FINAL DEVICE pfc3e: the menu of a game brought back from the background, in its own portrait,
			// closed by itself ~2 s after Back) who closes it: Back / a touch outside (cancel) or a call (dismiss)
			dialog.setOnCancelListener(d -> android.util.Log.d("MBTEST", "pause menu cancelled (back or outside)"));
		}
		dialog.setOnDismissListener(d -> {
			if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pause menu dismissed toPlayers=" + toPlayers + " keepPaused=" + keepPaused);
			PlayClock.menu(d, false);
			if (toPlayers) {
				toPlayers = false;
				return;
			}
			if (keepPaused) {
				// a window / screen of the menu opened: the game stays paused, the menu comes back
				keepPaused = false;
				return;
			}
			UiSound.play(activity, UiSound.MENU_CLOSE);
			if (onClose != null) onClose.run();
		});
		// grows in, its cells and rows one after another (owner, 2026-11-29: animations everywhere)
		if (w != null && Motion.on(activity)) w.setWindowAnimations(R.style.MbUiDialogMotion);
		MbNotice.track(dialog); // (MANUAL-05) notices over the menu, not under it
		dialog.show();
		UiSound.play(activity, UiSound.MENU_OPEN);
		hideSystemBars(dialog.getWindow());
		if (reopen != null && parent == null) {
			// (owner, 2026-12-23 16:00) the game's main menu is open, the game stands: a break for the ad when one is due
			// (AdBreak: the main process shows it over the game; never while the game runs)
			final android.app.Dialog shown = dialog;
			new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
				if (dialog == shown && shown.isShowing()) AdBreak.atGameBreak(activity, "pause");
			}, 600);
			// the main menu of this screen now: an older one stops waiting to come back
			PauseMenu before = main(activity);
			MAINS.put(activity, new java.lang.ref.WeakReference<>(this));
			if (before != null && before != this) before.stopWaiting();
		}
		// back from a window of the menu: the gamepad's focus on the line it was opened from
		String again = reopen != null ? FOCUS_AGAIN.remove(activity) : null;
		View back = again != null ? root.findViewWithTag(again) : null;
		if (back != null && back.isFocusable()) first = back;
		if (first != null) first.requestFocus();
		if (BuildConfig.DEBUG) android.util.Log.d("MBTEST", "pause menu " + title);
	}

	/**
	 * The menu's panel for the current orientation into {@code root} (UI-88.6), and the window's
	 * size for it. Landscape: the name with «Контроллер» / «Игроки» beside it, the big buttons in one
	 * row, the lines under them, all a little lower than before so the four lines fit without
	 * scrolling. Portrait: the name over the whole width, «Контроллер» / «Игроки» as equal halves
	 * under it, the big buttons as 3 + 2, the lines under them. Too low a screen (or a large system
	 * font): the body scrolls. Returns the view to focus first.
	 */
	/**
	 * MANUAL-03 (owner, 2026-12-05): the whole menu on one screen at the standard font on a usual phone.
	 * When the menu with its normal spacing is taller than the window may be, it is built once more
	 * «tight»: smaller gaps, lower big buttons and lines (text sizes unchanged, nothing hidden). Only if
	 * even that does not fit (very small screen, very large font) does the body scroll.
	 */
	private boolean tight;
	/**
	 * (owner, 2026-12-15 18:29, Xenoblade on the Poco: «Сообщить о проблеме» hidden under the menu's edge, «Барлығы бір
	 * бетке сию керек») a landscape menu that is still too low after the tighter build: its lines go in two columns, so
	 * the whole menu fits without scrolling.
	 */
	private boolean twoCols;
	/** FP09 №3: the main menu's «Премиум» look (not in the tighter build, not in the other windows) */
	private boolean prem;
	/** FP09 №4/№5: a quick save / load window (its slots as cards, as large as the menu) */
	private boolean slotWin;
	/** the slot window is «Быстрая загрузка» (its right-hand signs differ from saving's) */
	private boolean loadingSlots;
	/** the premium menu's last height per orientation (0 portrait, 1 landscape): the slot windows take it */
	private static final int[] MENU_H = new int[2];

	private View build(android.widget.FrameLayout root, boolean animate) {
		moveRestartUp();
		LinearLayout box = new LinearLayout(activity);
		box.setOrientation(LinearLayout.VERTICAL);
		boolean land = activity.getResources().getConfiguration().orientation
				== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		// FP09 №3 (owner, 2026-12-14, «Премиум»): the main menu with more air and one rhythm — the gap between the
		// cards g (10 dp; landscape 8), every block's outer edge on one line, a larger title, taller cards and
		// lines; the tighter build (a low screen) keeps its old values
		// (w6 logcat, 1080×2400: the premium menu 1780 px > 90 % of 1854 → the tighter build lost the premium look and
		// the menu's height for its windows) the main menu is premium in the tighter build too, only tighter
		prem = !primary.isEmpty();
		// FP09 №4/№5 (owner, 2026-12-14): the quick save / load windows in the same look, as large as the menu,
		// a «Назад» button at the title, each slot a card of its own sharing the height
		slotWin = primary.isEmpty() && !rows.isEmpty() && rows.get(0).slot;
		// (owner, 2026-12-15 19:07: the Wii «Контроллер» window in the old look, no «‹») a choice opened from the pause
		// menu (Контроллер, …) in the windows' standard look: «‹» at the title, the game under it, each choice a card
		if (!slotWin && primary.isEmpty() && !rows.isEmpty() && main(activity) != null && main(activity) != this) {
			boolean allChoice = true;
			for (Entry e : rows) if (!e.choice) allChoice = false;
			if (allChoice) slotWin = true;
		}
		boolean premWin = prem || slotWin;
		int half = dp(land ? 4 : 5), g = half * 2;
		int p = dp(PlatformUi.GAP_L);
		if (premWin) box.setPadding(dp(land ? 18 : 20) - half, dp(land ? 14 : tight ? 16 : 24), dp(land ? 18 : 20) - half, dp(land ? 14 : tight ? 14 : 20));
		else box.setPadding(p, dp(tight ? PlatformUi.GAP_S : land ? PlatformUi.GAP_M : PlatformUi.GAP_L), p,
				dp(tight ? PlatformUi.GAP_XS : land ? PlatformUi.GAP_S : PlatformUi.GAP_L));
		if (prem) {
			// the menu's height for its windows (slots, «Экран», the report), taken after every layout: measured
			// once right after show() it was 0 (not laid out yet) and the windows kept their own heights
			box.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
				if (b - t <= 0) return;
				MENU_H[activity.getResources().getConfiguration().orientation
						== android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 1 : 0] = b - t;
			});
		}
		box.setBackground(panel(activity));

		// the name (and console)
		LinearLayout names = new LinearLayout(activity);
		names.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(activity);
		t.setText(title);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(PlatformUi.SP_TITLE); // UI-87.10: a window title, 20 sp as the other dialogs' (was 19)
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		// (MANUAL QA 02 §6) a long name: two lines at most, «…» after; when the menu does not fit even so
		// (the tighter build), one line — the name is not what pushes the buttons off the screen
		t.setMaxLines(tight ? 1 : 2);
		if (premWin) {
			// landscape: one line always, so a long name does not push the menu into the tighter build
			t.setTextSize(land ? 20 : 22);
			t.setMaxLines(land ? 1 : 2);
			t.setLetterSpacing(0.005f);
		}
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		names.addView(t);
		String sub = subtitle;
		if (slotWin && sub == null) {
			// the slot window under its title: the game and its console, as the menu shows them
			PauseMenu mm = main(activity);
			if (mm != null && mm.title != null) sub = mm.title + (mm.subtitle != null ? " \u00B7 " + mm.subtitle : "");
		}
		if (sub != null) {
			TextView st = new TextView(activity);
			st.setText(sub);
			if (slotWin) {
				st.setMaxLines(1);
				st.setEllipsize(android.text.TextUtils.TruncateAt.END);
			}
			st.setTextColor(st.getContext().getColor(R.color.mb_g_text2));
			st.setTextSize(PlatformUi.SP_SECONDARY);
			st.setPadding(0, dp(PlatformUi.GAP_HAIR), 0, 0);
			if (premWin) {
				st.setTextSize(13.5f);
				st.setLetterSpacing(0.015f);
				st.setPadding(0, dp(land ? 2 : 4), 0, 0);
			}
			names.addView(st);
		}
		// the corner buttons: «Контроллер …» where the game has it, «Игроки» with the big buttons — only where this
		// game has a way to play together (owner, 2026-12-11 18:59: not on every game; «Подключить геймпад» stays
		// in Управление → Геймпад and Settings → Геймпады)
		List<Entry> cells = new ArrayList<>(corner);
		if (!primary.isEmpty() && (!players.isEmpty() || playersWindow != null)) {
			Entry pl = new Entry();
			pl.icon = "\uD83D\uDC65";
			pl.iconRes = R.drawable.mb_p_ic_players;
			pl.title = activity.getString(R.string.mb_players_menu);
			pl.tag = "mb_pause_players";
			pl.action = () -> {
			};
			cells.add(pl);
		}
		if (land || cells.isEmpty()) {
			// header: the name on the left, the corner buttons on the right as cells of the big
			// buttons' row: «Контроллер Wii» over the 4th, «Игроки» over the last (owner, 2026-11-29)
			LinearLayout head = new LinearLayout(activity);
			head.setOrientation(LinearLayout.HORIZONTAL);
			head.setGravity(Gravity.CENTER_VERTICAL);
			int columns = Math.max(primary.size(), cells.size() + 1);
			int nameCells = columns - cells.size();
			LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, nameCells);
			// the margins of the cells the name takes, so the corner cells line up with the big buttons
			if (premWin) nlp.setMargins(half, 0, half + g * (nameCells - 1), 0);
			if (slotWin) {
				// «‹ Назад»: back to the menu (as Back / B: the window closes without a choice)
				android.widget.FrameLayout back = new android.widget.FrameLayout(activity);
				back.setBackground(premCard(dp(14), false));
				back.setFocusable(true);
				back.setClickable(true);
				back.setTag("mb_window_back");
				back.setContentDescription(activity.getString(R.string.mb_nav_back));
				android.widget.ImageView bi = icon(R.drawable.mb_p_ic_back, 22);
				bi.setColorFilter(activity.getColor(R.color.mb_g_text));
				back.addView(bi, new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
				back.setOnClickListener(v -> {
					if (dialog != null) dialog.dismiss();
				});
				LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(land ? 40 : 44), dp(land ? 40 : 44));
				blp.setMargins(half, 0, dp(14) - half, 0);
				head.addView(back, blp);
				nlp.setMargins(half, 0, half, 0);
			}
			else nlp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS) + dp(PlatformUi.GAP_S) * (nameCells - 1), 0);
			head.addView(names, nlp);
			for (Entry e : cells) {
				LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(land ? 40 : 42), 1f);
				if (prem) clp.setMargins(half, 0, half, 0);
				else clp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS), 0);
				head.addView(cornerButton(e, land), clp);
			}
			if (closeX) {
				// the «Игроки» list: «✕» closes it (back to the menu, as Back does)
				LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(dp(40), dp(40));
				xlp.setMarginStart(dp(PlatformUi.GAP_S));
				head.addView(closeButton(activity, () -> {
					if (dialog != null) dialog.dismiss();
				}), xlp);
			}
			box.addView(head);
		} else {
			// portrait (UI-88.6): the name over the whole width, the corner buttons as equal halves
			// under it, their names whole
			LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			if (prem) nlp.setMargins(half, 0, half, 0);
			else nlp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS), 0);
			box.addView(names, nlp);
			LinearLayout cr = new LinearLayout(activity);
			cr.setOrientation(LinearLayout.HORIZONTAL);
			for (Entry e : cells) {
				LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(prem ? 52 : 44), 1f);
				if (prem) clp.setMargins(half, 0, half, 0);
				else clp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS), 0);
				cr.addView(cornerButton(e, land), clp);
			}
			LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			crp.topMargin = dp(prem ? 18 : PlatformUi.GAP_M);
			box.addView(cr, crp);
		}

		// the big buttons: one row in landscape; in portrait 3 + 2 (UI-88.6; fewer than four: one row)
		LinearLayout top = new LinearLayout(activity);
		top.setOrientation(LinearLayout.VERTICAL);
		LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		tlp.topMargin = dp(prem ? (land ? 12 : tight ? 10 : 16) : tight ? PlatformUi.GAP_XS : land ? PlatformUi.GAP_S : PlatformUi.GAP_M);
		tlp.bottomMargin = dp(prem ? (land ? 12 : tight ? 10 : 16) : tight ? PlatformUi.GAP_XS : land ? PlatformUi.GAP_S : PlatformUi.GAP_M);
		int n = primary.size();
		int firstRow = land || n <= 3 ? n : (n + 1) / 2;
		View first = null;
		LinearLayout line = null;
		for (int i = 0; i < n; i++) {
			if (i == 0 || i == firstRow) {
				line = new LinearLayout(activity);
				line.setOrientation(LinearLayout.HORIZONTAL);
				LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.WRAP_CONTENT);
				if (i > 0) llp.topMargin = prem ? g : dp(PlatformUi.GAP_S);
				top.addView(line, llp);
			}
			Entry e = primary.get(i);
			View b = bigButton(e, i == 0, land, !land && n > 3);
			if (first == null) first = b;
			// one height for all in a row (the tallest label's), the labels whole on more lines (UI-68)
			LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
			if (prem) lp.setMargins(half, 0, half, 0);
			else lp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS), 0);
			line.addView(b, lp);
		}
		// the menu scrolls as a whole when the screen is too low (the big buttons too)
		ScrollView scroll = new ScrollView(activity);
		LinearLayout body = new LinearLayout(activity);
		body.setOrientation(LinearLayout.VERTICAL);
		if (!primary.isEmpty()) body.addView(top, tlp);
		// the other lines: one rounded panel, thin lines between them
		LinearLayout list = new LinearLayout(activity);
		list.setOrientation(LinearLayout.VERTICAL);
		GradientDrawable lb = new GradientDrawable();
		lb.setColor(0x08FFFFFF);
		lb.setStroke(Math.max(1, dp(1)), 0x14FFFFFF);
		lb.setCornerRadius(dp(14));
		if (prem) {
			// the cards' look: a little lighter at the top, the same thin line
			lb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x0DFFFFFF, 0x08FFFFFF});
			lb.setStroke(Math.max(1, dp(1)), LINE);
			lb.setCornerRadius(dp(land ? 16 : 18));
		}
		list.setBackground(lb);
		if (prem) list.setPadding(dp(6), dp(land ? 2 : 6), dp(6), dp(land ? 2 : 6));
		else list.setPadding(dp(PlatformUi.GAP_XS), dp(land ? PlatformUi.GAP_HAIR : PlatformUi.GAP_XS), dp(PlatformUi.GAP_XS), dp(land ? PlatformUi.GAP_HAIR : PlatformUi.GAP_XS));
		GradientDrawable divider = new GradientDrawable();
		divider.setColor(0x12FFFFFF);
		divider.setSize(1, Math.max(1, dp(1)));
		// premium: the lines start at the text (14 + 22 + 18 dp), not at the icon
		list.setDividerDrawable(prem ? new android.graphics.drawable.InsetDrawable(divider, dp(54), 0, dp(14), 0)
				: new android.graphics.drawable.InsetDrawable(divider, dp(12), 0, dp(12), 0));
		list.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
		// landscape: the plain lines a little lower (UI-88.6), so all four fit under the big buttons
		if (slotWin) {
			list.setBackground(null);
			list.setPadding(0, 0, 0, 0);
			list.setShowDividers(LinearLayout.SHOW_DIVIDER_NONE);
			boolean dualWin = rows.get(0).dual;
			for (int i = 0; i < rows.size(); i++) {
				View r = rows.get(i).slot ? row(rows.get(i), false) : premChoiceRow(rows.get(i));
				// «Сохранение» (5 slots): each slot its own height, the list scrolls in the window as large as the menu
				LinearLayout.LayoutParams rlp = dualWin
						? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(land ? 60 : 68))
						: new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
				if (i > 0) rlp.topMargin = g;
				list.addView(r, rlp);
			}
		} else if (twoCols) {
			// two lines side by side, a thin line between the pairs and between the two of a pair
			GradientDrawable vline = new GradientDrawable();
			vline.setColor(0x12FFFFFF);
			vline.setSize(Math.max(1, dp(1)), 1);
			list.setDividerDrawable(new android.graphics.drawable.InsetDrawable(divider, dp(12), 0, dp(12), 0));
			for (int i = 0; i < rows.size(); i += 2) {
				LinearLayout pair = new LinearLayout(activity);
				pair.setOrientation(LinearLayout.HORIZONTAL);
				pair.setDividerDrawable(new android.graphics.drawable.InsetDrawable(vline, 0, dp(8), 0, dp(8)));
				pair.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
				for (int k = i; k < i + 2; k++) {
					View r = k < rows.size() ? row(rows.get(k), true) : new View(activity);
					pair.addView(r, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
				}
				list.addView(pair, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			}
		} else
		for (Entry e : rows) list.addView(row(e, tight || land && !primary.isEmpty()));
		// (FP09) the panel's edges on the same lines as the name, «Игроки» and the big buttons (they all keep GAP_XS
		// on both sides): it stood out by GAP_XS left and right
		LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		if (prem) listLp.setMargins(half, 0, half, 0);
		else listLp.setMargins(dp(PlatformUi.GAP_XS), 0, dp(PlatformUi.GAP_XS), 0);
		if (slotWin && !rows.isEmpty() && rows.get(0).dual) {
			// «Сохранение»: the slots at their own height, scrolled inside the window (as large as the menu)
			listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			listLp.setMargins(half, dp(land ? 10 : 16), half, 0);
		} else if (slotWin) {
			listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
			listLp.setMargins(half, dp(land ? 12 : 18), half, 0);
			// the cards fill the window (as large as the menu): the scroll's child takes its whole height
			scroll.setFillViewport(true);
		}
		if (!rows.isEmpty()) body.addView(list, listLp);
		scroll.addView(body);
		box.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		root.addView(box, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));

		Window w = dialog.getWindow();
		if (w != null) {
			// UI-87.6: of the usable area (a side cutout, bars), not the whole display; centred in it.
			// (MANUAL-02: measured again whenever the game window's size changes while the menu is up — a
			//  menu opened just after a turn had kept the previous orientation's narrower width)
			Runnable size = () -> {
				android.graphics.Rect area = NetDialogs.usable(activity);
				int width = Math.min(dp(560), (int) (area.width() * 0.94f));
				int height = (int) (area.height() * 0.9f);
				scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.WRAP_CONTENT));
				box.setLayoutParams(new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.WRAP_CONTENT));
				w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
				// too low a screen: the window keeps to it and the body scrolls under the name
				box.post(() -> {
					boolean landNow = activity.getResources().getConfiguration().orientation
							== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
					// (owner, 2026-12-15 «Енгіз»: the list one under another again — «Перезапустить» went up, so it fits)
					boolean again2 = false && landNow;
					if ((box.getHeight() > height && !tight) || again2) {
						// MANUAL-03: first the same menu with tighter spacing; then (landscape) its lines in two columns
						if (tight) twoCols = true;
						tight = true;
						View f = root.findFocus();
						Object focusTag = f != null ? f.getTag() : null;
						root.removeAllViews();
						View first2 = build(root, false);
						View again = focusTag != null ? root.findViewWithTag(focusTag) : null;
						if (again != null) again.requestFocus();
						else if (first2 != null) first2.requestFocus();
						return;
					}
					if (box.getHeight() > height) {
						scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
						box.setLayoutParams(new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
								ViewGroup.LayoutParams.MATCH_PARENT));
						w.setLayout(width, height);
					}
					int o = activity.getResources().getConfiguration().orientation
							== android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 1 : 0;
					if (prem) MENU_H[o] = box.getHeight();
					// (v3 shots: still smaller) not «only when lower than the menu»: measured again (the bars hidden after
					// show) the box still had the menu's height from before and the window went back to its own size
					if (slotWin && MENU_H[o] > 0 && MENU_H[o] <= height) {
						scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
						box.setLayoutParams(new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
								ViewGroup.LayoutParams.MATCH_PARENT));
						w.setLayout(width, MENU_H[o]);
					}
					if (BuildConfig.DEBUG) Log.d("MBTEST", "pause menu size " + width + "x" + box.getHeight() + " of " + area.width() + "x" + area.height()
							+ (box.getHeight() > height ? " scroll" : "") + " prem=" + prem + " slotWin=" + slotWin + " menuH=" + MENU_H[o]);
				});
			};
			size.run();
			View decor = activity.getWindow().getDecorView();
			final int[] last = {decor.getWidth(), decor.getHeight()};
			View.OnLayoutChangeListener follow = (zv, z1, z2, z3, z4, z5, z6, z7, z8) -> {
				if (z3 - z1 == last[0] && z4 - z2 == last[1]) return;
				last[0] = z3 - z1;
				last[1] = z4 - z2;
				box.post(size);
			};
			decor.addOnLayoutChangeListener(follow);
			box.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
				@Override
				public void onViewAttachedToWindow(View v) {
				}

				@Override
				public void onViewDetachedFromWindow(View v) {
					decor.removeOnLayoutChangeListener(follow);
				}
			});
		}
		if (animate) {
			for (int i = 0; i < top.getChildCount(); i++) Motion.stagger((ViewGroup) top.getChildAt(i), 0, 8);
			Motion.stagger(list, 0, 10);
		}
		// the first line that can be chosen (UI-72: an empty slot on loading cannot)
		for (int i = 0; first == null && i < list.getChildCount(); i++) {
			if (list.getChildAt(i).isFocusable()) first = list.getChildAt(i);
		}
		return first;
	}

	/**
	 * The game stays full screen under the menu: a dialog's window takes the focus, and without this
	 * the system bars come back and the game and its buttons move aside while the menu is open.
	 */
	private static void hideSystemBars(Window w) {
		SystemBars.hide(w, false);
		centreOnDisplay(w);
	}

	/**
	 * (owner, 2026-12-23 18:07, «Сохранение» over Iron Harbor on the Poco: the window stood ~45 px right of the game's
	 * picture) a menu window is laid out over the whole display, the camera's cutout edge too, as the game under it:
	 * Android centred it in the part beside the cutout, so it sat half the cutout off the game's centre. Its size still
	 * comes from the usable area (NetDialogs.usable), so nothing of it goes under the camera.
	 */
	static void centreOnDisplay(Window w) {
		if (w == null || android.os.Build.VERSION.SDK_INT < 28) return;
		android.view.WindowManager.LayoutParams lp = w.getAttributes();
		int want = android.os.Build.VERSION.SDK_INT >= 30 ? android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
				: android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
		if (lp.layoutInDisplayCutoutMode != want) {
			lp.layoutInDisplayCutoutMode = want;
			w.setAttributes(lp);
		}
	}

	/** A line icon in the menu's light grey. */
	private android.widget.ImageView icon(int res, int sizeDp) {
		android.widget.ImageView iv = new android.widget.ImageView(activity);
		iv.setImageResource(res);
		iv.setColorFilter(iv.getContext().getColor(R.color.mb_g_icon));
		iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
		return iv;
	}

	/**
	 * A big card: its line icon over its whole name (on two or three lines when narrow, broken only
	 * between words, never cut short); «Продолжить» on a slightly lighter card. {@code land}: a
	 * little lower (UI-88.6); {@code twoLines}: the portrait 3 + 2 rows, every label two lines high
	 * so both rows are as tall.
	 */
	// (lint WrongConstant, night 6: android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY (API 23) — lint asks for
	//  LineBreaker's constant of the same value, which exists only from API 29)
	@android.annotation.SuppressLint("WrongConstant")
	private View bigButton(Entry e, boolean lighter, boolean land, boolean twoLines) {
		LinearLayout b = new LinearLayout(activity);
		b.setOrientation(LinearLayout.VERTICAL);
		b.setGravity(Gravity.CENTER);
		b.setPadding(dp(PlatformUi.GAP_XS), dp(tight ? PlatformUi.GAP_XS : PlatformUi.GAP_S), dp(PlatformUi.GAP_XS),
				dp(tight ? PlatformUi.GAP_XS : PlatformUi.GAP_S));
		b.setMinimumHeight(dp(tight ? (land ? 56 : 68) : land ? 72 : 84));
		b.setFocusable(true);
		b.setClickable(true);
		b.setBackground(selector(dp(14), lighter ? CARD_ON : CARD, true));
		if (prem) {
			// FP09 №3: the icon at one height in every card (top), under it a label area of two lines in both
			// orientations (one- and two-line labels alike), the label centred in it
			b.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
			b.setPadding(dp(6), dp(land || tight ? 12 : 18), dp(6), dp(land || tight ? 8 : 12));
			b.setMinimumHeight(0);
			b.setBackground(premCard(dp(land ? 16 : 18), lighter));
		}
		b.setTag(e.tag);
		b.setContentDescription(e.title);
		int res = e.iconRes != 0 ? e.iconRes : iconFor(e.icon);
		if (res != 0) {
			b.addView(icon(res, prem ? (land ? 26 : 28) : land ? 24 : 26));
		} else {
			TextView ic = new TextView(activity);
			ic.setText(e.icon);
			ic.setTextColor(ic.getContext().getColor(R.color.mb_g_text));
			ic.setTextSize(22);
			ic.setGravity(Gravity.CENTER);
			b.addView(ic);
		}
		TextView label = new WordsText(activity, prem && !land ? 13f : 12.5f, 10f);
		label.setText(e.title);
		label.setTextColor(label.getContext().getColor(R.color.mb_g_text));
		label.setGravity(Gravity.CENTER);
		label.setMaxLines(3);
		if (twoLines || prem) label.setMinLines(2);
		label.setLineSpacing(0, 1.05f);
		if (prem) {
			label.setIncludeFontPadding(false);
			label.setLetterSpacing(0.008f);
		}
		// UI-88.6: lines break only between whole words (no «Продол-жить»); a word too long for the
		// card makes the label smaller instead (WordsText)
		if (android.os.Build.VERSION.SDK_INT >= 23) {
			label.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
			label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
		}
		LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		llp.topMargin = dp(prem ? (land ? 6 : 10) : land ? PlatformUi.GAP_XS : PlatformUi.GAP_S);
		b.addView(label, llp);
		if (e.disabledNote != null) b.setAlpha(0.45f);
		b.setOnClickListener(v -> run(e));
		return b;
	}

	/**
	 * A label whose longest word always fits its width on one line (UI-88.6): from {@code sizeSp}
	 * down to {@code minSp} as needed, so a long word (translations) is neither cut nor broken.
	 */
	// CDC-9 (Release 1.0): the platform's TextView. The pause menu also runs in ":n64" (GLideN64,
	// GPL-2.0-only), where AppCompat (Apache-2.0) must not load; AppCompatTextView (night 6, lint)
	// brought 217 AndroidX classes into that process. This text has no AppCompat feature to lose.
	@android.annotation.SuppressLint("AppCompatCustomView")
	private static final class WordsText extends android.widget.TextView {
		private final float base, min;

		WordsText(android.content.Context c, float sizeSp, float minSp) {
			super(c);
			float sd = c.getResources().getDisplayMetrics().scaledDensity;
			base = sizeSp * sd;
			// MASTER-11: the smallest size does not grow with a large system font (2.0 broke
			// «Continu|e» on a 320 dp phone); the same at normal sizes
			min = minSp * Math.min(sd, c.getResources().getDisplayMetrics().density);
			setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, base);
		}

		@Override
		protected void onMeasure(int widthSpec, int heightSpec) {
			int avail = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
			if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && avail > 0 && getText() != null) {
				android.text.TextPaint tp = new android.text.TextPaint(getPaint());
				float size = base;
				tp.setTextSize(size);
				float widest = 0;
				for (String word : getText().toString().split("\\s+")) widest = Math.max(widest, tp.measureText(word));
				// (w406 ru «Перезапустит|ь»: measureText vs the layout's rounding, and 10 sp still too wide on a 320 dp
				// phone) a 3 % margin; a single word that does not fit even at the smallest size goes a little smaller
				// (8.5 sp) rather than break inside it
				float room = avail * 0.97f;
				if (widest > room) {
					size = Math.max(min, base * room / widest);
					float hard = min * 0.85f;
					if (widest * size / base > room) size = Math.max(hard, base * room / widest);
				}
				if (Math.abs(getTextSize() - size) > 0.5f) setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size);
			}
			super.onMeasure(widthSpec, heightSpec);
		}
	}

	private View cornerButton(Entry e, boolean land) {
		LinearLayout b = new LinearLayout(activity);
		b.setOrientation(LinearLayout.HORIZONTAL);
		b.setGravity(Gravity.CENTER);
		b.setPadding(dp(PlatformUi.GAP_S), 0, dp(PlatformUi.GAP_S), 0);
		b.setFocusable(true);
		b.setClickable(true);
		b.setBackground(selector(dp(12), CARD, true));
		// FP09 №3: landscape — centred over its column, as the big button under it; portrait — a whole line,
		// the icon and the name on the list lines' icon and text lines
		if (prem) {
			b.setBackground(premCard(dp(land ? 14 : 16), false));
			if (land) b.setPadding(dp(6), 0, dp(6), 0);
			else {
				b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
				b.setPadding(dp(18), 0, dp(18), 0);
			}
		}
		b.setTag(e.tag);
		b.setContentDescription(e.title);
		int res = e.iconRes != 0 ? e.iconRes : iconFor(e.icon);
		if (res != 0) {
			b.addView(icon(res, prem && !land ? 22 : 20));
		} else {
			TextView ic = new TextView(activity);
			ic.setText(e.icon);
			ic.setTextColor(ic.getContext().getColor(R.color.mb_g_icon));
			ic.setTextSize(15);
			b.addView(ic);
		}
		TextView label = new TextView(activity);
		label.setText(e.title);
		label.setTextColor(label.getContext().getColor(R.color.mb_g_text));
		label.setTextSize(13);
		label.setMaxLines(1);
		label.setGravity(Gravity.CENTER_VERTICAL);
		label.setPaddingRelative(dp(PlatformUi.GAP_S), 0, 0, 0);
		if (prem && !land) {
			label.setTextSize(15);
			label.setPaddingRelative(dp(14), 0, 0, 0);
			label.setEllipsize(android.text.TextUtils.TruncateAt.END);
			b.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			setCornerClick(b, e);
			return b;
		}
		if (prem) {
			// one column wide: the name on ONE line, smaller when it must be (13 → 8 sp), never broken inside the word
			// (owner, 2026-12-15 18:29: «Контрол/лер», «Игрок/и» on two lines; autosize needs a width of its own: the
			// rest of the button after the icon, not wrap_content)
			label.setMaxLines(1);
			label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
			label.setPaddingRelative(dp(6), 0, 0, 0);
			label.setIncludeFontPadding(false);
			if (android.os.Build.VERSION.SDK_INT >= 26) {
				label.setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
				b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
				b.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
			} else {
				label.setEllipsize(android.text.TextUtils.TruncateAt.END);
				b.addView(label);
			}
			setCornerClick(b, e);
			return b;
		}
		// one cell wide: «Контроллер Wii» shrinks rather than breaking
		if (android.os.Build.VERSION.SDK_INT >= 26) {
			label.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
			b.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
		} else {
			label.setEllipsize(android.text.TextUtils.TruncateAt.END);
			b.addView(label);
		}
		setCornerClick(b, e);
		return b;
	}

	/** A corner button's choice: «Игроки» opens its list (the menu waits for it), the others run. */
	private void setCornerClick(View b, Entry e) {
		if ("mb_pause_players".equals(e.tag)) {
			b.setOnClickListener(v -> {
				toPlayers = true;
				// MASTER-02-F01: this menu waits for the list (its Back comes back here)
				if (reopen != null) held = true;
				dialog.dismiss();
				RecentActions.add(activity, "pause menu: mb_pause_players");
				showPlayers();
			});
			return;
		}
		b.setOnClickListener(v -> run(e));
	}

	/** A line of the panel: line icon, name (its note under it), › — or ✓ lines of a choice. */
	private View row(Entry e) {
		return row(e, false);
	}

	/** {@code compact}: the landscape pause menu's lines, a little lower (UI-88.6: 50 → 42 dp). */
	private View row(Entry e, boolean compact) {
		if (e.slot) return slotRow(e);
		LinearLayout r = new LinearLayout(activity);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPaddingRelative(dp(PlatformUi.GAP_L), dp(tight ? PlatformUi.GAP_XS : compact ? PlatformUi.GAP_S : PlatformUi.GAP_M), dp(PlatformUi.GAP_M),
				dp(tight ? PlatformUi.GAP_XS : compact ? PlatformUi.GAP_S : PlatformUi.GAP_M));
		r.setMinimumHeight(dp(tight ? 40 : compact ? 42 : 50));
		r.setFocusable(true);
		r.setClickable(true);
		r.setBackground(selector(dp(10), 0, false));
		r.setTag(lineTag(e));
		int res = e.iconRes != 0 ? e.iconRes : rowIcon(e.title);
		boolean premRow = prem && !e.boxed && !e.choice;
		if (premRow) {
			// FP09 №3: taller lines, 14 dp both sides; a line without its own icon keeps the icon's place
			boolean land = activity.getResources().getConfiguration().orientation
					== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
			r.setPadding(dp(14), dp(4), dp(14), dp(4));
			r.setMinimumHeight(dp(land ? 40 : tight ? 48 : 56));
			r.setBackground(selector(dp(12), 0, false));
			View iv = res != 0 ? icon(res, 22) : new View(activity);
			LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
			ilp.setMarginEnd(dp(18));
			r.addView(iv, ilp);
		} else if (res != 0 && e.boxed) {
			// UI-73: the icon in a small rounded box (as the slots, UI-72)
			r.setPadding(dp(PlatformUi.GAP_M), dp(PlatformUi.GAP_M), dp(PlatformUi.GAP_M), dp(PlatformUi.GAP_M));
			r.setMinimumHeight(dp(68));
			android.widget.FrameLayout ib = new android.widget.FrameLayout(activity);
			GradientDrawable ibg = new GradientDrawable();
			ibg.setColor(0x0AFFFFFF);
			ibg.setStroke(Math.max(1, dp(1)), LINE);
			ibg.setCornerRadius(dp(10));
			ib.setBackground(ibg);
			ib.addView(icon(res, 22), new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
			LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(dp(44), dp(44));
			iblp.setMarginEnd(dp(PlatformUi.GAP_L));
			r.addView(ib, iblp);
		} else if (res != 0) {
			android.widget.ImageView iv = icon(res, 22);
			LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) iv.getLayoutParams();
			ilp.setMarginEnd(dp(PlatformUi.GAP_L));
			r.addView(iv, ilp);
		}
		LinearLayout texts = new LinearLayout(activity);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(activity);
		t.setText(e.title);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(e.boxed ? 16 : 15);
		if (e.boxed) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		if (premRow) {
			t.setTextSize(activity.getResources().getConfiguration().orientation
					== android.content.res.Configuration.ORIENTATION_LANDSCAPE ? 15 : 16);
			t.setIncludeFontPadding(false);
		}
		texts.addView(t);
		if (e.value != null) {
			TextView v = new TextView(activity);
			v.setText(e.value);
			v.setTextColor(v.getContext().getColor(R.color.mb_g_text2));
			v.setTextSize(PlatformUi.SP_SECONDARY);
			if (e.boxed) v.setPadding(0, dp(PlatformUi.GAP_HAIR), 0, 0);
			texts.addView(v);
		}
		r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		if (!e.choice) {
			android.widget.ImageView chevron = icon(R.drawable.mb_g_chevron, 16);
			chevron.setColorFilter(chevron.getContext().getColor(R.color.mb_g_text2));
			LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) chevron.getLayoutParams();
			clp.setMarginStart(dp(PlatformUi.GAP_S));
			r.addView(chevron, clp);
		}
		r.setOnClickListener(v -> run(e));
		if (e.disabledNote != null) r.setAlpha(0.45f);
		r.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		return r;
	}

	/**
	 * UI-72: a slot — its icon in a small rounded box (a floppy when saved, a dashed square when
	 * empty), «Слот N» with «Сохранено» / «Пусто» under it, ✓ (saved) or › (empty) on the right. One
	 * height for the three; on loading an empty one dimmed and passed over by the focus.
	 */
	private View slotRow(Entry e) {
		if (slotWin) return premSlotRow(e);
		LinearLayout r = new LinearLayout(activity);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPaddingRelative(dp(PlatformUi.GAP_M), dp(PlatformUi.GAP_S), dp(PlatformUi.GAP_L), dp(PlatformUi.GAP_S));
		r.setMinimumHeight(dp(68));
		r.setBackground(selector(dp(10), 0, false));
		r.setTag(lineTag(e));
		android.widget.FrameLayout ib = new android.widget.FrameLayout(activity);
		GradientDrawable ibg = new GradientDrawable();
		ibg.setColor(0x0AFFFFFF);
		ibg.setStroke(Math.max(1, dp(1)), LINE);
		ibg.setCornerRadius(dp(10));
		ib.setBackground(ibg);
		android.widget.ImageView iv = icon(e.filled ? R.drawable.mb_p_ic_save : R.drawable.mb_p_ic_slot_empty, 22);
		ib.addView(iv, new android.widget.FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
		LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(dp(44), dp(44));
		iblp.setMarginEnd(dp(PlatformUi.GAP_L));
		r.addView(ib, iblp);
		LinearLayout texts = new LinearLayout(activity);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(activity);
		t.setText(e.title);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(16);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		texts.addView(t);
		TextView v = new TextView(activity);
		v.setText(e.value);
		v.setTextColor(v.getContext().getColor(R.color.mb_g_text2));
		v.setTextSize(PlatformUi.SP_SECONDARY);
		texts.addView(v);
		r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		android.widget.ImageView end;
		if (e.filled) {
			TextView check = new TextView(activity);
			check.setText("\u2713");
			check.setTextColor(check.getContext().getColor(R.color.mb_g_text));
			check.setTextSize(18);
			Glyphs.check(check); // UX/UI decision 6: the drawn tick
			LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			clp.setMarginStart(dp(PlatformUi.GAP_S));
			r.addView(check, clp);
		} else {
			end = icon(R.drawable.mb_g_chevron, 16);
			end.setColorFilter(end.getContext().getColor(R.color.mb_g_text2));
			LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) end.getLayoutParams();
			clp.setMarginStart(dp(PlatformUi.GAP_S));
			r.addView(end, clp);
		}
		if (e.locked) {
			// nothing to load there: dimmed, not focused, not chosen
			r.setAlpha(0.45f);
			r.setFocusable(false);
			r.setClickable(false);
		} else {
			r.setFocusable(true);
			r.setClickable(true);
			r.setOnClickListener(x -> run(e));
		}
		r.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		return r;
	}

	/**
	 * FP09 №4/№5 (owner, 2026-12-14): a slot as a card of its own (the menu's cards' look): its icon in a larger
	 * box (dashed when empty), «Слот N» with «Сохранено» / «Пусто» under it, one column on the right — saving:
	 * ✓ on a used slot (it is written over), › on an empty one; loading: › on a used slot, nothing on an empty one
	 * (dimmed, not focused, not chosen: nothing to load there).
	 */
	private View premSlotRow(Entry e) {
		boolean land = activity.getResources().getConfiguration().orientation
				== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		LinearLayout r = new LinearLayout(activity);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPadding(dp(land ? 16 : 18), dp(6), dp(land ? 16 : 18), dp(6));
		r.setMinimumHeight(dp(land ? 60 : 68));
		r.setBackground(premCard(dp(land ? 16 : 18), false));
		r.setTag(lineTag(e));
		android.widget.FrameLayout ib = new android.widget.FrameLayout(activity);
		GradientDrawable ibg = new GradientDrawable();
		ibg.setColor(e.filled ? 0x12FFFFFF : 0x08FFFFFF);
		if (e.filled) ibg.setStroke(Math.max(1, dp(1)), 0x1FFFFFFF);
		else ibg.setStroke(Math.max(1, dp(1)), 0x29FFFFFF, dp(4), dp(3));
		ibg.setCornerRadius(dp(14));
		ib.setBackground(ibg);
		int is = land ? 22 : 26;
		ib.addView(icon(e.filled ? R.drawable.mb_p_ic_save : R.drawable.mb_p_ic_slot_empty, is),
				new android.widget.FrameLayout.LayoutParams(dp(is), dp(is), Gravity.CENTER));
		LinearLayout.LayoutParams iblp = new LinearLayout.LayoutParams(dp(land ? 46 : 56), dp(land ? 46 : 56));
		iblp.setMarginEnd(dp(land ? 14 : 16));
		r.addView(ib, iblp);
		LinearLayout texts = new LinearLayout(activity);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(activity);
		t.setText(e.title);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(land ? 16 : 17);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setIncludeFontPadding(false);
		texts.addView(t);
		TextView v = new TextView(activity);
		v.setText(e.value);
		v.setTextColor(v.getContext().getColor(R.color.mb_g_text2));
		v.setTextSize(13.5f);
		v.setIncludeFontPadding(false);
		v.setPadding(0, dp(4), 0, 0);
		texts.addView(v);
		texts.setMinimumWidth(0);
		t.setMaxLines(1);
		t.setEllipsize(android.text.TextUtils.TruncateAt.END);
		v.setMaxLines(1);
		r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		if (e.dual) {
			// «Сохранение» (owner, 2026-12-15 «Енгіз»): «Сохранить» and «Загрузить» on the slot; the slot itself is not
			// a button (the gamepad moves between the two)
			View sb = slotButton(e, true), lb = slotButton(e, false);
			r.addView(sb, slotButtonLp(land));
			r.addView(lb, slotButtonLp(land));
			r.setFocusable(false);
			r.setClickable(false);
			wrapSlotButtons(r, ib, texts, sb, lb, land);
			return r;
		}
		android.widget.FrameLayout end = new android.widget.FrameLayout(activity);
		int endRes = loadingSlots ? (e.filled ? R.drawable.mb_g_chevron : 0) : (e.filled ? R.drawable.mb_p_ic_check : R.drawable.mb_g_chevron);
		if (endRes != 0) {
			android.widget.ImageView ei = icon(endRes, endRes == R.drawable.mb_p_ic_check ? 22 : 18);
			ei.setColorFilter(activity.getColor(endRes == R.drawable.mb_p_ic_check ? R.color.mb_g_text : R.color.mb_g_text2));
			end.addView(ei, new android.widget.FrameLayout.LayoutParams(ei.getLayoutParams().width, ei.getLayoutParams().height, Gravity.CENTER));
		}
		LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(24), dp(24));
		elp.setMarginStart(dp(8));
		r.addView(end, elp);
		if (e.locked) {
			r.setAlpha(0.45f);
			r.setFocusable(false);
			r.setClickable(false);
		} else {
			r.setFocusable(true);
			r.setClickable(true);
			r.setOnClickListener(x -> run(e));
		}
		return r;
	}

	/**
	 * (owner 2026-12-19 16:02 «Да»; w404: «Загрузить / Load» cut on a 320 px phone) when «Сохранить» and «Загрузить» do
	 * not fit beside the slot whole, they go to a line of their own under it and share its width; the same views and
	 * focus order (save, then load). Measured after layout, like the settings rows and the controls bar.
	 */
	private void wrapSlotButtons(LinearLayout r, View ib, View texts, View sb, View lb, boolean land) {
		r.post(() -> {
			int inner = r.getWidth() - r.getPaddingLeft() - r.getPaddingRight();
			if (inner <= 0 || r.getOrientation() == LinearLayout.VERTICAL) return;
			int spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
			sb.measure(spec, spec);
			lb.measure(spec, spec);
			int need = ib.getWidth() + ((ViewGroup.MarginLayoutParams) ib.getLayoutParams()).getMarginEnd()
					+ sb.getMeasuredWidth() + lb.getMeasuredWidth() + 2 * dp(8);
			boolean cut = need > inner || sb.getWidth() < sb.getMeasuredWidth() || lb.getWidth() < lb.getMeasuredWidth()
					|| lb.getRight() > r.getWidth() - r.getPaddingRight();
			if (!cut) return;
			r.removeView(ib);
			r.removeView(texts);
			r.removeView(sb);
			r.removeView(lb);
			r.setOrientation(LinearLayout.VERTICAL);
			LinearLayout top = new LinearLayout(activity);
			top.setOrientation(LinearLayout.HORIZONTAL);
			top.setGravity(Gravity.CENTER_VERTICAL);
			top.addView(ib, ib.getLayoutParams());
			top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
			r.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			LinearLayout line = new LinearLayout(activity);
			line.setOrientation(LinearLayout.HORIZONTAL);
			LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(land ? 38 : 42), 1f);
			LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, dp(land ? 38 : 42), 1f);
			llp.setMarginStart(dp(8));
			line.addView(sb, slp);
			line.addView(lb, llp);
			LinearLayout.LayoutParams lnp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
			lnp.topMargin = dp(10);
			r.addView(line, lnp);
			// the card grows to the two lines (w406: its fixed height cut the buttons off)
			r.setPaddingRelative(r.getPaddingStart(), dp(10), r.getPaddingEnd(), dp(12));
			ViewGroup.LayoutParams rlp = r.getLayoutParams();
			if (rlp != null && rlp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
				rlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
				r.setLayoutParams(rlp);
			}
			r.requestLayout();
			if (BuildConfig.DEBUG) Log.d("MBTEST", "pause saves: slot buttons on their own line (did not fit)");
			// a long word (ru «Сохранить» / «Загрузить», w408: «Сохранит») still wider than half the line: the button's
			// sides narrower, then without its icon — the word stays whole, never cut
			for (View b : new View[]{sb, lb}) {
				b.setPadding(dp(8), 0, dp(8), 0);
				b.post(() -> fitSlotButton((LinearLayout) b));
			}
		});
	}

	private void fitSlotButton(LinearLayout b) {
		if (b.getChildCount() < 2 || !(b.getChildAt(1) instanceof TextView)) return;
		View ic = b.getChildAt(0);
		TextView t = (TextView) b.getChildAt(1);
		float word = t.getPaint().measureText(String.valueOf(t.getText()));
		int room = b.getWidth() - b.getPaddingLeft() - b.getPaddingRight();
		if (room <= 0 || word + t.getPaddingLeft() + ic.getWidth() <= room) return;
		ic.setVisibility(View.GONE);
		t.setPadding(0, 0, 0, 0);
		if (BuildConfig.DEBUG) Log.d("MBTEST", "pause saves: «" + t.getText() + "» without its icon (fits whole: " + (word <= room) + ")");
	}

	private LinearLayout.LayoutParams slotButtonLp(boolean land) {
		LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(land ? 38 : 42));
		lp.setMarginStart(dp(8));
		return lp;
	}

	/** A slot's «Сохранить» / «Загрузить» (an empty slot's «Загрузить» greyed, not chosen). */
	private View slotButton(Entry e, boolean save) {
		LinearLayout b = new LinearLayout(activity);
		b.setOrientation(LinearLayout.HORIZONTAL);
		b.setGravity(Gravity.CENTER);
		b.setPaddingRelative(dp(12), 0, dp(14), 0);
		b.setBackground(premCard(dp(12), false));
		b.setTag((save ? "mb_slot_save_" : "mb_slot_load_") + e.tag.substring(e.tag.lastIndexOf('_') + 1));
		String label = activity.getString(save ? R.string.mb_slot_save : R.string.mb_slot_load);
		b.setContentDescription(label + ", " + e.title);
		android.widget.ImageView ic = icon(save ? R.drawable.mb_p_ic_save : R.drawable.mb_p_ic_folder, 16);
		b.addView(ic, new LinearLayout.LayoutParams(dp(16), dp(16)));
		TextView t = new TextView(activity);
		t.setText(label);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(13);
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setMaxLines(1);
		t.setPaddingRelative(dp(7), 0, 0, 0); // REPAIR-07: start (RTL: the gap stays between the icon and the word)
		b.addView(t);
		Runnable act = save ? e.saveAction : e.loadAction;
		if (act == null) {
			b.setAlpha(0.35f);
			b.setFocusable(false);
			b.setClickable(false);
		} else {
			b.setFocusable(true);
			b.setClickable(true);
			b.setOnClickListener(x -> {
				e.action = act;
				run(e);
			});
		}
		return b;
	}

	/**
	 * (owner, 2026-12-15 «Енгіз», EMUVO_PAUSE_MENU.html) «Перезапустить игру» out of the list into the big buttons, beside
	 * «Продолжить»; the list under them keeps «Экран», «Настройки игры», «Сообщить о проблеме». Once per menu.
	 */
	private void moveRestartUp() {
		if (primary.isEmpty()) return;
		for (Entry p : primary) if ("mb_pause_restart".equals(p.tag)) return;
		String name = activity.getString(R.string.mb_start_over);
		for (int i = 0; i < rows.size(); i++) {
			Entry r = rows.get(i);
			if (!name.equals(r.title)) continue;
			Entry b = new Entry();
			b.iconRes = R.drawable.mb_p_ic_restart;
			b.title = activity.getString(R.string.mb_pause_restart);
			b.disabledNote = r.disabledNote;
			b.action = r.action;
			b.leaves = true;
			b.tag = "mb_pause_restart";
			rows.remove(i);
			primary.add(Math.min(1, primary.size()), b);
			return;
		}
	}

	/** A choice of a window in the standard look (as the slots): a card with the name, ✓ at the end of the chosen one. */
	private View premChoiceRow(Entry e) {
		boolean land = activity.getResources().getConfiguration().orientation
				== android.content.res.Configuration.ORIENTATION_LANDSCAPE;
		String name = e.title != null ? e.title : "";
		boolean chosen = name.startsWith("\u2713  ");
		if (chosen) name = name.substring(3);
		LinearLayout r = new LinearLayout(activity);
		r.setOrientation(LinearLayout.HORIZONTAL);
		r.setGravity(Gravity.CENTER_VERTICAL);
		r.setPaddingRelative(dp(land ? 18 : 20), dp(6), dp(land ? 16 : 18), dp(6));
		r.setMinimumHeight(dp(land ? 52 : 60));
		r.setBackground(premCard(dp(land ? 16 : 18), chosen));
		r.setTag(lineTag(e));
		LinearLayout texts = new LinearLayout(activity);
		texts.setOrientation(LinearLayout.VERTICAL);
		TextView t = new TextView(activity);
		t.setText(name);
		t.setTextColor(t.getContext().getColor(R.color.mb_g_text));
		t.setTextSize(land ? 16 : 17);
		Glyphs.iconize(t); // UX/UI decision 6: a locked slot's «🔒» as the line icon
		t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
		t.setIncludeFontPadding(false);
		texts.addView(t);
		if (e.value != null) {
			TextView v = new TextView(activity);
			v.setText(e.value);
			v.setTextColor(v.getContext().getColor(R.color.mb_g_text2));
			v.setTextSize(13.5f);
			v.setIncludeFontPadding(false);
			v.setPadding(0, dp(4), 0, 0);
			texts.addView(v);
		}
		r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		if (chosen) {
			android.widget.ImageView ei = icon(R.drawable.mb_p_ic_check, 22);
			ei.setColorFilter(activity.getColor(R.color.mb_g_text));
			LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(dp(24), dp(24));
			elp.setMarginStart(dp(8));
			r.addView(ei, elp);
		}
		r.setFocusable(true);
		r.setClickable(true);
		r.setOnClickListener(x -> run(e));
		return r;
	}

	private void run(Entry e) {
		if (e.disabledNote != null) {
			MbNotice.toast(activity, e.disabledNote, true);
			return;
		}
		// (SAVE-003) one choice per menu: a second tap that was already on its way when the first one closed the
		// menu (two fingers on «Сохранить» and «Загрузить», a double tap while the screen was busy) is dropped —
		// it ran the second action too (a save and a load at once, the slot's Undo copy taken twice)
		if (dialog == null || !dialog.isShowing()) return;
		// MASTER-02-F01: a window or screen of the menu (not «Продолжить», Library, Start over):
		// the game stays paused and the menu comes back when it closes
		boolean back = reopen != null && e.action != null && !e.leaves;
		if (back) {
			keepPaused = true;
			held = true;
			chosenTag = lineTag(e);
		}
		dialog.dismiss();
		RecentActions.add(activity, "pause menu: " + (e.tag != null ? e.tag : e.title));
		if (e.action != null) e.action.run();
		if (back) watch();
	}

	private static PauseMenu main(Activity a) {
		java.lang.ref.WeakReference<PauseMenu> r = MAINS.get(a);
		return r != null ? r.get() : null;
	}

	/** A line's view tag: its own, or one made of its name (the gamepad's focus comes back to it). */
	private static String lineTag(Entry e) {
		return e.tag != null ? e.tag : "mb_pause_line:" + e.title;
	}

	// ---- MASTER-02-F01: waiting for the window / screen to close ----

	private android.view.ViewTreeObserver.OnWindowFocusChangeListener focusListener;
	private android.app.Application.ActivityLifecycleCallbacks lifecycle;

	/**
	 * Waits until nothing covers the game screen any more — the window opened from the menu closed,
	 * or the player came back from another screen — and shows the menu again. A choice that opened
	 * nothing brings the menu back after {@link #NOTHING_OPENED_MS}.
	 */
	private void watch() {
		heldAt = android.os.SystemClock.uptimeMillis();
		lastTry = 0;
		if (focusListener == null) {
			focusListener = hasFocus -> {
				if (!held) return;
				if (!hasFocus) covered = true;
				else poll(); // something closed: look again
			};
			android.view.ViewTreeObserver o = activity.getWindow().getDecorView().getViewTreeObserver();
			if (o.isAlive()) o.addOnWindowFocusChangeListener(focusListener);
		}
		if (lifecycle == null) {
			lifecycle = new android.app.Application.ActivityLifecycleCallbacks() {
				@Override
				public void onActivityPaused(Activity a) {
					// another screen opened over the game (the game's settings, Controls, Report…)
					if (a == activity && held) {
						covered = true;
						screenPaused = true;
					}
				}

				@Override
				public void onActivityResumed(Activity a) {
					if (a != activity) return;
					screenPaused = false;
					if (held) poll();
				}

				@Override
				public void onActivityDestroyed(Activity a) {
					if (a == activity) stopWaiting();
				}

				@Override
				public void onActivityCreated(Activity a, android.os.Bundle b) {
				}

				@Override
				public void onActivityStarted(Activity a) {
				}

				@Override
				public void onActivityStopped(Activity a) {
				}

				@Override
				public void onActivitySaveInstanceState(Activity a, android.os.Bundle b) {
				}
			};
			activity.getApplication().registerActivityLifecycleCallbacks(lifecycle);
		}
		poll();
	}

	private void poll() {
		handler.removeCallbacks(pollTask);
		handler.postDelayed(pollTask, POLL_MS);
	}

	private final Runnable pollTask = new Runnable() {
		@Override
		public void run() {
			if (!held) return;
			if (activity.isFinishing() || activity.isDestroyed()) {
				stopWaiting();
				return;
			}
			PauseMenu main = main(activity);
			if (main != null && main != PauseMenu.this && main != parent && main.isShowing()) {
				// the player opened the menu again himself (Back): nothing to bring back
				stopWaiting();
				return;
			}
			if (screenPaused || !activity.hasWindowFocus()) {
				// a window over the game (or the screen is in the background): its closing calls
				// the focus listener, the screen coming back onActivityResumed
				covered = true;
				return;
			}
			long now = android.os.SystemClock.uptimeMillis();
			if (!covered && now - heldAt < NOTHING_OPENED_MS) {
				// the window or screen the choice opens is not there yet
				handler.postDelayed(this, POLL_MS);
				return;
			}
			if ((ready != null && !ready.ready()) || now - lastTry < RETRY_MS) {
				// not now (the button editor is open, a save is being written…): later
				handler.postDelayed(this, POLL_MS);
				return;
			}
			lastTry = now;
			showAgain();
			// the screen may refuse for a moment (busy): looked at again until a menu is shown
			if (held) handler.postDelayed(this, POLL_MS);
		}
	};

	/** The menu (or the «Игроки» list) shown again; {@link #held} ends once it is there. */
	private void showAgain() {
		if (chosenTag != null) FOCUS_AGAIN.put(activity, chosenTag);
		if (parent != null) {
			// the «Игроки» list: its own list again (the main menu still waits behind it)
			stopWaiting();
			reopen.run();
			return;
		}
		reopen.run();
		PauseMenu main = main(activity);
		if (main != null && main != this && main.isShowing()) stopWaiting();
		else if (isShowing()) stopWaiting();
	}

	/** Ends the waiting (the menu is back, the screen left, or a newer menu took over). */
	private void stopWaiting() {
		held = false;
		handler.removeCallbacks(pollTask);
		if (focusListener != null) {
			android.view.ViewTreeObserver o = activity.getWindow().getDecorView().getViewTreeObserver();
			if (o.isAlive()) o.removeOnWindowFocusChangeListener(focusListener);
			focusListener = null;
		}
		if (lifecycle != null) {
			activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
			lifecycle = null;
		}
	}

	/**
	 * A card's / line's look: its fill and line; pressed a little lighter; the gamepad's focus one
	 * thin white frame on the same fill (no blue, no glow, no bigger card).
	 */
	private android.graphics.drawable.StateListDrawable premCard(int radius, boolean on) {
		return premCard(activity, radius, on);
	}

	public static android.graphics.drawable.StateListDrawable premCard(android.content.Context c, int radius, boolean on) {
		// FP09 №3: the card a little lighter at its top (the same fill on average), the same thin line;
		// focused: the one thin white frame; pressed: lighter
		int top = on ? 0x21FFFFFF : 0x0FFFFFFF, bottom = on ? 0x14FFFFFF : 0x08FFFFFF;
		GradientDrawable normal = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
		float den = c.getResources().getDisplayMetrics().density;
		normal.setStroke(Math.max(1, (int) (den + 0.5f)), on ? 0x24FFFFFF : LINE);
		normal.setCornerRadius(radius);
		GradientDrawable focused = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
		focused.setStroke(Math.max(1, (int) (1.5f * den + 0.5f)), c.getColor(R.color.mb_g_focus));
		focused.setCornerRadius(radius);
		GradientDrawable pressed = new GradientDrawable();
		pressed.setColor(PRESSED);
		pressed.setStroke(Math.max(1, (int) (den + 0.5f)), LINE);
		pressed.setCornerRadius(radius);
		android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
		s.addState(new int[]{android.R.attr.state_focused}, focused);
		s.addState(new int[]{android.R.attr.state_pressed}, pressed);
		s.addState(new int[]{}, normal);
		return s;
	}

	private android.graphics.drawable.StateListDrawable selector(int radius, int fill, boolean line) {
		return PlatformUi.cardStates(activity, radius, fill, PRESSED, line ? LINE : 0); // CDC-9: no SettingsRows (AppCompat) in :n64
	}

	private int dp(float v) {
		return (int) (v * activity.getResources().getDisplayMetrics().density + 0.5f);
	}
}
