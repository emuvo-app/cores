/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
package app.emuvo.common;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;

/**
 * Gamepad keys on the settings screens and the game screens' menus: A clicks the focused row (as Enter /
 * D-pad centre), B goes back. The D-pad and the hat move the focus (Android does that by itself) and the
 * screen scrolls to the focused row. Only presses that started on this screen count, so the release of a
 * button just assigned in "Press a button" does nothing here. Was SettingsRows.KeyNav (CDC-9: android.*
 * only now; SettingsRows.KeyNav is the same class for its callers).
 */
@SuppressWarnings("deprecation") // Activity.onBackPressed: the one call that works on Android 6 to 15 alike
public class GamepadKeys {
	private boolean aDown, bDown;

	public boolean dispatch(Activity a, KeyEvent e) {
		int k = e.getKeyCode();
		if (k == KeyEvent.KEYCODE_BUTTON_A) {
			View f = a.getCurrentFocus();
			if (f == null) return false;
			if (e.getAction() == KeyEvent.ACTION_DOWN) {
				if (e.getRepeatCount() == 0) aDown = true;
				return true;
			}
			if (e.getAction() == KeyEvent.ACTION_UP) {
				boolean was = aDown;
				aDown = false;
				if (was && f.isEnabled()) f.performClick();
				return true;
			}
			return true;
		}
		if (k == KeyEvent.KEYCODE_BUTTON_B) {
			if (e.getAction() == KeyEvent.ACTION_DOWN) {
				if (e.getRepeatCount() == 0) bDown = true;
				return true;
			}
			if (e.getAction() == KeyEvent.ACTION_UP) {
				boolean was = bDown;
				bDown = false;
				if (was) {
					// as before: an AndroidX ComponentActivity's back (its onBackPressed is its
					// OnBackPressedDispatcher's), a platform Activity finishes. (CDC-9) Told apart by the
					// class name, so no AndroidX class is named here (GamepadNav also runs in :n64)
					if (isComponentActivity(a)) a.onBackPressed();
					else a.finish();
				}
				return true;
			}
			return true;
		}
		// (owner's TV 2026-12-17 03:08 «Emuvo ашылғанда A таңдайтын болсын барлық жерде») in Emuvo's menus only A
		// chooses and only B goes back: X / Y (and C / Z) do nothing here — left to Android they would act as «OK» or
		// «back» (its fallback keys), so a menu answered to other buttons than the rest of the app
		if (k == KeyEvent.KEYCODE_BUTTON_X || k == KeyEvent.KEYCODE_BUTTON_Y
				|| k == KeyEvent.KEYCODE_BUTTON_C || k == KeyEvent.KEYCODE_BUTTON_Z) return true;
		return false;
	}

	/**
	 * The same rule for a dialog (its own window does not pass the activity): A clicks the focused row, B closes it,
	 * X / Y / C / Z do nothing. Use as the dialog's key listener, or call first in an existing one.
	 */
	public static boolean dialogKey(android.app.Dialog d, int k, KeyEvent e) {
		if (k == KeyEvent.KEYCODE_BUTTON_X || k == KeyEvent.KEYCODE_BUTTON_Y
				|| k == KeyEvent.KEYCODE_BUTTON_C || k == KeyEvent.KEYCODE_BUTTON_Z) return true;
		return false;
	}

	/**
	 * (owner 2026-12-17 16:49 «барлық жерде A таңдасын») a dialog takes the gamepad as Emuvo's screens: its own keys
	 * first (its key listener, its views); what it leaves: A presses the focused button / row (as the D-pad's centre),
	 * B closes it (as Back), X / Y / C / Z do nothing — left to Android its fallback keys made Y the «OK» on Xiaomi.
	 * Once per dialog; a dialog that reads the buttons itself («Нажмите кнопку») keeps them, it uses them first.
	 */
	public static void wrap(@androidx.annotation.Nullable android.app.Dialog d) {
		android.view.Window w = d != null ? d.getWindow() : null;
		if (w == null) return;
		android.view.Window.Callback cb = w.getCallback();
		if (cb == null || cb instanceof PadCallback) return;
		w.setCallback(new PadCallback(cb));
	}

	private static KeyEvent as(KeyEvent e, int code) {
		return new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), code, e.getRepeatCount(), e.getMetaState(),
				e.getDeviceId(), e.getScanCode(), e.getFlags(), e.getSource());
	}

	private static final class PadCallback implements android.view.Window.Callback {
		private final android.view.Window.Callback w;

		PadCallback(android.view.Window.Callback w) {
			this.w = w;
		}

		@Override
		public boolean dispatchKeyEvent(KeyEvent e) {
			e = PadFix.fix(e);
			if (w.dispatchKeyEvent(e)) return true;
			int k = e.getKeyCode();
			if (k == KeyEvent.KEYCODE_BUTTON_A) {
				w.dispatchKeyEvent(as(e, KeyEvent.KEYCODE_DPAD_CENTER));
				return true;
			}
			if (k == KeyEvent.KEYCODE_BUTTON_B) {
				w.dispatchKeyEvent(as(e, KeyEvent.KEYCODE_BACK));
				return true;
			}
			return k == KeyEvent.KEYCODE_BUTTON_X || k == KeyEvent.KEYCODE_BUTTON_Y
					|| k == KeyEvent.KEYCODE_BUTTON_C || k == KeyEvent.KEYCODE_BUTTON_Z;
		}

		@Override public boolean dispatchKeyShortcutEvent(KeyEvent e) { return w.dispatchKeyShortcutEvent(e); }
		@Override public boolean dispatchTouchEvent(android.view.MotionEvent e) { return w.dispatchTouchEvent(e); }
		@Override public boolean dispatchTrackballEvent(android.view.MotionEvent e) { return w.dispatchTrackballEvent(e); }
		@Override public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) { return w.dispatchGenericMotionEvent(e); }
		@Override public boolean dispatchPopulateAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { return w.dispatchPopulateAccessibilityEvent(e); }
		@Override public View onCreatePanelView(int f) { return w.onCreatePanelView(f); }
		@Override public boolean onCreatePanelMenu(int f, android.view.Menu m) { return w.onCreatePanelMenu(f, m); }
		@Override public boolean onPreparePanel(int f, View v, android.view.Menu m) { return w.onPreparePanel(f, v, m); }
		@Override public boolean onMenuOpened(int f, android.view.Menu m) { return w.onMenuOpened(f, m); }
		@Override public boolean onMenuItemSelected(int f, android.view.MenuItem i) { return w.onMenuItemSelected(f, i); }
		@Override public void onWindowAttributesChanged(android.view.WindowManager.LayoutParams a) { w.onWindowAttributesChanged(a); }
		@Override public void onContentChanged() { w.onContentChanged(); }
		@Override public void onWindowFocusChanged(boolean f) { w.onWindowFocusChanged(f); }
		@Override public void onAttachedToWindow() { w.onAttachedToWindow(); }
		@Override public void onDetachedFromWindow() { w.onDetachedFromWindow(); }
		@Override public void onPanelClosed(int f, android.view.Menu m) { w.onPanelClosed(f, m); }
		@Override public boolean onSearchRequested() { return w.onSearchRequested(); }
		@Override public boolean onSearchRequested(android.view.SearchEvent e) { return w.onSearchRequested(e); }
		@Override public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback c) { return w.onWindowStartingActionMode(c); }
		@Override public android.view.ActionMode onWindowStartingActionMode(android.view.ActionMode.Callback c, int t) { return w.onWindowStartingActionMode(c, t); }
		@Override public void onActionModeStarted(android.view.ActionMode m) { w.onActionModeStarted(m); }
		@Override public void onActionModeFinished(android.view.ActionMode m) { w.onActionModeFinished(m); }

		@Override
		public void onProvideKeyboardShortcuts(java.util.List<android.view.KeyboardShortcutGroup> data, android.view.Menu menu, int id) {
			if (android.os.Build.VERSION.SDK_INT >= 24) w.onProvideKeyboardShortcuts(data, menu, id);
		}

		@Override
		public void onPointerCaptureChanged(boolean has) {
			if (android.os.Build.VERSION.SDK_INT >= 26) w.onPointerCaptureChanged(has);
		}
	}

	private static boolean isComponentActivity(Activity a) {
		for (Class<?> c = a.getClass(); c != null; c = c.getSuperclass()) {
			if ("androidx.activity.ComponentActivity".equals(c.getName())) return true;
		}
		return false;
	}
}
