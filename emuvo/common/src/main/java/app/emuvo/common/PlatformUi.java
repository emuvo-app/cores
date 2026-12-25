package app.emuvo.common;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;

/**
 * CDC-9 (Release 1.0): helpers for the game screens that run in ":n64" (GLideN64, GPL-2.0-only),
 * written with android.* only. AndroidX (Apache-2.0) must not be loaded in that process; the
 * versions of these helpers in SettingsRows / ContextCompat pulled AppCompat in (217 classes in
 * the n64-test class check, job cd6r). tools/ci/n64-class-refs.py checks every path.
 */
public final class PlatformUi {
	private PlatformUi() {
	}

	/** MASTER-06 spacing (dp) and text (sp) tokens; SettingsRows takes the same values from here. */
	public static final int GAP_HAIR = 2, GAP_XS = 4, GAP_S = 8, GAP_M = 12, GAP_L = 16, GAP_XL = 20, GAP_XXL = 24,
			GAP_3XL = 32;
	public static final float SP_TITLE = 20f, SP_SECONDARY = 13f, SP_ROW = 15f, SP_VALUE = 13.5f, SP_ROW_NOTE = 11.5f,
			SP_BUTTON = 14.5f, SP_CHOICE_ROW = 15.5f, SP_CHOICE_CHECK = 17f;

	/** A test hook's receiver, exported (the CI sends it with adb); the flag Android 13+ asks for. */
	public static void registerExported(Context c, BroadcastReceiver r, IntentFilter f) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			c.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
		} else {
			c.registerReceiver(r, f);
		}
	}

	/**
	 * SEC-003: a receiver of Emuvo's own broadcasts (its other processes) only. Android 13+ has a flag for it; before
	 * it every app could send them (setPackage of the sender guards nothing here), so the sender must hold the
	 * signature permission androidx.core declares for this app (what ContextCompat does; android.* only here, CDC-9).
	 */
	public static void registerOwn(Context c, BroadcastReceiver r, IntentFilter f) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			c.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
			return;
		}
		String own = c.getPackageName() + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION";
		boolean held = c.checkSelfPermission(own) == android.content.pm.PackageManager.PERMISSION_GRANTED;
		if (held) c.registerReceiver(r, f, own, null);
		else c.registerReceiver(r, f);
	}

	/** The gamepad's focus frame (UI-76): transparent, corner radiusDp, a 1.5 dp line in mb_g_focus. */
	public static GradientDrawable focusFrame(Context c, float radiusDp) {
		GradientDrawable f = new GradientDrawable();
		f.setColor(0x00000000);
		f.setCornerRadius(dp(c, radiusDp));
		f.setStroke(Math.round(1.5f * c.getResources().getDisplayMetrics().density), c.getColor(R.color.mb_g_focus));
		return f;
	}

	/** The card background of the dialogs (focused: the thin white line; pressed; normal). */
	public static StateListDrawable cardStates(Context c, float radiusPx, int fill, int pressed, int line) {
		GradientDrawable focused = new GradientDrawable();
		focused.setColor(fill);
		focused.setStroke(Math.max(1, dp(c, 1.5f)), c.getColor(R.color.mb_g_focus));
		focused.setCornerRadius(radiusPx);
		GradientDrawable p = new GradientDrawable();
		p.setColor(pressed);
		if (line != 0) p.setStroke(Math.max(1, dp(c, 1)), line);
		p.setCornerRadius(radiusPx);
		GradientDrawable normal = new GradientDrawable();
		normal.setColor(fill);
		if (line != 0) normal.setStroke(Math.max(1, dp(c, 1)), line);
		normal.setCornerRadius(radiusPx);
		StateListDrawable s = new StateListDrawable();
		s.addState(new int[]{android.R.attr.state_focused}, focused);
		s.addState(new int[]{android.R.attr.state_pressed}, p);
		s.addState(new int[]{}, normal);
		return s;
	}

	public static int dp(Context c, float v) {
		return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
	}
}
