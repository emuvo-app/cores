/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;

/**
 * The game screens' side of the save protection (FEATURE PACK 01), the same for every engine (the
 * engine screens call it around their own save / load): before a save into a slot the slot's
 * version is copied (Undo Save) or the save is refused (Save Lock); after a load the session from
 * just before can come back (Undo Load); the pause menu gets the two Undo lines while they can be
 * used. The work on files runs off the main thread.
 */
public final class SaveGuard {
	private static final String TAG = "SaveGuard";
	private static final Handler MAIN = new Handler(Looper.getMainLooper());

	private SaveGuard() {
	}

	/** An engine's way back to the session it had before a load. */
	public interface LoadUndo {
		/** Loads the restore point; {@code done} gets true if the session is back. Any thread. */
		void restore(Done done);
	}

	/** (no java.util.function: minSdk 23) */
	public interface Done {
		void done(boolean ok);
	}

	/** The engine's state file of a slot (1-based as shown), or null when not known (yet). */
	public interface Slots {
		File file(int slot);
	}

	private static AlertDialog.Builder dialog(Activity a) {
		return new app.emuvo.common.MbAlertP(a, R.style.MbGraphiteDialogFw);
	}

	private static void dress(Activity a, AlertDialog d) {
		if (d.getWindow() != null) {
			float dp = a.getResources().getDisplayMetrics().density;
			d.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(PauseMenu.panel(a), (int) (16 * dp)));
			d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
			d.getWindow().setDimAmount(0.45f);
		}
	}

	/** The slot's line in the save / load list: a lock and the user's name for it, when it has them. */
	public static String slotLine(Context c, String base, File target) {
		if (target == null) return base;
		JSONObject e = SaveVault.info(c, target);
		String label = e.optString("label", "");
		return (e.optBoolean("locked") ? "🔒 " : "") + base + (label.isEmpty() ? "" : " — " + label); // (not "  •  ": PauseMenu.choice reads the slot state after it)
	}

	/**
	 * Before a save into {@code slot}: a locked slot asks (choose another slot / unlock and save /
	 * cancel); a used slot is first copied for Undo Save; a copy that cannot be made asks before the
	 * slot is overwritten. Then {@code go} runs on the main thread.
	 */
	public static void beforeSave(Activity a, String gameId, int slot, File target, Runnable go, Runnable another) {
		Context app = a.getApplicationContext();
		if (gameId == null || target == null) {
			go.run();
			return;
		}
		new Thread(() -> {
			SaveVault.enforceLock(app, gameId, slot, target);
			SaveVault.Result r = SaveVault.beforeOverwrite(app, gameId, slot, target);
			MAIN.post(() -> {
				if (a.isFinishing()) return;
				switch (r) {
					case OK:
					case NOTHING:
						go.run();
						break;
					case LOCKED:
						log("save refused: slot " + slot + " locked");
						AlertDialog.Builder b = dialog(a)
								.setTitle(a.getString(R.string.mb_fp_locked_title, slot))
								.setMessage(R.string.mb_fp_locked_note)
								.setNegativeButton(android.R.string.cancel, null)
								.setNeutralButton(R.string.mb_fp_unlock_save, (d, w) -> new Thread(() -> {
									SaveVault.unlock(app, gameId, slot, target);
									MAIN.post(() -> beforeSave(a, gameId, slot, target, go, another));
								}).start());
						if (another != null) b.setPositiveButton(R.string.mb_fp_other_slot, (d, w) -> another.run());
						AlertDialog dl = b.create();
						dress(a, dl);
						dl.show();
						ConfirmDialogs.auto(dl); // (2026-12-15) buttons in the premium look too
						break;
					default:
						log("save: no undo copy of slot " + slot + " (" + r + ")");
						AlertDialog d2 = dialog(a)
								.setTitle(R.string.mb_fp_no_copy_title)
								.setMessage(r == SaveVault.Result.NO_SPACE ? R.string.mb_fp_no_copy_space : R.string.mb_fp_no_copy_error)
								.setPositiveButton(R.string.mb_fp_save_anyway, (d, w) -> go.run())
								.setNegativeButton(android.R.string.cancel, null)
								.create();
						dress(a, d2);
						d2.show();
						ConfirmDialogs.auto(d2);
				}
			});
		}, "mb-save-guard").start();
	}

	/** After an engine's save: notes what was written (engine, size, SHA-256). Any thread. */
	public static void saved(Context c, String gameId, int slot, File target, String engine, boolean ok) {
		if (!ok || gameId == null || target == null) return;
		Context app = c.getApplicationContext();
		new Thread(() -> SaveVault.afterSave(app, gameId, slot, target, engine), "mb-save-note").start();
	}

	/**
	 * The engine that wrote a slot is not the one running now: the load is refused with a word
	 * (two engines of one system do not read each other's states). Null = it may load.
	 */
	public static String otherEngine(Context c, File target, String engine) {
		if (target == null || engine == null) return null;
		String was = SaveVault.info(c, target).optString("engine", "");
		return was.isEmpty() || was.equals(engine) ? null : was;
	}

	/**
	 * The pause menu's Undo lines, shown only when they can be used: "Undo save (slot N)" after a save
	 * into a used slot, "Undo load" after a load made on this screen ({@code since}). {@code loadUndo}
	 * null = the engine has no restore point (the line is not shown).
	 */
	public static void addUndo(PauseMenu m, Activity a, String gameId, Slots slots, long since, LoadUndo loadUndo, Runnable after) {
		if (gameId == null) return;
		Context app = a.getApplicationContext();
		// the save manager lists these slots too (engines whose file names only they know)
		if (slots != null) {
			File[] known = {slots.file(1), slots.file(2), slots.file(3)};
			new Thread(() -> {
				for (int i = 0; i < known.length; i++) SaveVault.remember(app, gameId, i + 1, known[i], null);
			}, "mb-save-remember").start();
		}
		// FP09 (owner, 2026-12-14): the two Undo lines are Development only, not in the release; the copies the
		// vault keeps and the save manager's list stay as they are
		if (!BuildConfig.UNDO_LINES) return;
		int slot = SaveVault.undoSaveSlot(app, gameId);
		File target = slot > 0 && slots != null ? slots.file(slot) : null;
		// the line only where the copy is of this engine's own file (the other engine of the system shares slot numbers)
		if (target != null && SaveVault.hasUndo(app, gameId, slot, target)) {
			m.item(a.getString(R.string.mb_fp_undo_save, slot), null, () -> new Thread(() -> {
				SaveVault.Result r = SaveVault.undoSave(app, gameId, slot, target);
				MAIN.post(() -> {
					MbNotice.show(a, r == SaveVault.Result.OK ? a.getString(R.string.mb_fp_undo_save_done, slot)
							: a.getString(R.string.mb_fp_undo_failed));
					if (after != null) after.run();
				});
			}, "mb-undo-save").start());
		}
		if (loadUndo != null && SaveVault.beforeLoad(app, gameId, since) != null) {
			m.item(a.getString(R.string.mb_fp_undo_load), null, () -> loadUndo.restore(ok -> {
				// success only when the engine loaded the restore point AND the vault recorded it
				final boolean all = ok && SaveVault.restoreBeforeLoad(app, gameId);
				MAIN.post(() -> {
					MbNotice.show(a, all ? R.string.mb_fp_undo_load_done : R.string.mb_fp_undo_failed);
					if (after != null) after.run();
				});
			}));
		}
	}

	private static void log(String s) {
		if (BuildConfig.DEBUG) Log.d("MBTEST", s);
		else Log.i(TAG, s);
	}
}
