// SPDX-License-Identifier: GPL-2.0-or-later
// Dolphin's EmulationActivity (Source/Android/app/.../activities/EmulationActivity.kt, release 2609).
// Modified by Emuvo, 2026-11-22: only what Emuvo's game screen (MbDolphinActivity) needs -
// the emulation fragment, the window, the settings and the controller input. Dolphin's own in-game
// menu, save/load submenu, overlay controls, controller/IR/scale dialogs, Skylanders / Infinity
// managers, disc change picker and launch checks with their settings links are left out
// (tools/cores/dolphin/trim-ui.py; Emuvo's pause menu and settings take their place).

package org.dolphinemu.dolphinemu.activities

import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.databinding.ActivityEmulationBinding
import org.dolphinemu.dolphinemu.features.input.model.ControllerInterface
import org.dolphinemu.dolphinemu.features.input.model.DolphinSensorEventListener
import org.dolphinemu.dolphinemu.features.settings.model.BooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.Settings
import org.dolphinemu.dolphinemu.fragments.EmulationFragment
import org.dolphinemu.dolphinemu.utils.DirectoryInitialization

open class EmulationActivity : AppCompatActivity() {
    private var emulationFragment: EmulationFragment? = null

    private lateinit var settings: Settings

    var isActivityRecreated = false
    private var paths: Array<String>? = null
    private var riivolution = false
    private var launchSystemMenu = false

    private lateinit var binding: ActivityEmulationBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(androidx.appcompat.R.style.Theme_AppCompat_NoActionBar)
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            paths = intent.getStringArrayExtra(EXTRA_SELECTED_GAMES)
            riivolution = intent.getBooleanExtra(EXTRA_RIIVOLUTION, false)
            launchSystemMenu = intent.getBooleanExtra(EXTRA_SYSTEM_MENU, false)
            hasUserPausedEmulation = intent.getBooleanExtra(EXTRA_USER_PAUSED_EMULATION, false)
            isActivityRecreated = false
        } else {
            isActivityRecreated = true
            paths = savedInstanceState.getStringArray(EXTRA_SELECTED_GAMES)
            hasUserPausedEmulation = savedInstanceState.getBoolean(EXTRA_USER_PAUSED_EMULATION)
        }

        settings = Settings()
        settings.loadSettings()

        // Set these options now so that the SurfaceView the game renders into is the right size.
        enableFullscreenImmersive()

        binding = ActivityEmulationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _: View, windowInsets: WindowInsetsCompat ->
            val cutInsets = windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout())
            NativeLibrary.SetObscuredPixelsTop(cutInsets.top)
            NativeLibrary.SetObscuredPixelsLeft(cutInsets.left)
            windowInsets
        }

        emulationFragment = supportFragmentManager
            .findFragmentById(R.id.frame_emulation_fragment) as EmulationFragment?
        if (emulationFragment == null) {
            emulationFragment = EmulationFragment.newInstance(paths, riivolution, launchSystemMenu)
            supportFragmentManager.beginTransaction()
                .add(R.id.frame_emulation_fragment, emulationFragment!!)
                .commit()
        }

        if (NativeLibrary.IsGameMetadataValid())
            title = NativeLibrary.GetCurrentTitleDescription()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!isChangingConfigurations) {
            emulationFragment!!.saveTemporaryState()
        }
        outState.putStringArray(EXTRA_SELECTED_GAMES, paths)
        outState.putBoolean(EXTRA_USER_PAUSED_EMULATION, hasUserPausedEmulation)
        super.onSaveInstanceState(outState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) {
            enableFullscreenImmersive()
        }
    }

    override fun onResume() {
        super.onResume()
        // the process may have been recreated before Dolphin's folders were set up
        if (DirectoryInitialization.areDolphinDirectoriesReady()) {
            updateDisplaySettings()
        } else {
            DirectoryInitialization.start(this)
        }
        DolphinSensorEventListener.setDeviceRotation(windowManager.defaultDisplay.rotation)
    }

    override fun onStop() {
        super.onStop()
        // (before Dolphin's folders exist its native settings do not either; job 1122-1135u)
        if (DirectoryInitialization.areDolphinDirectoriesReady()) settings.saveSettings()
    }

    open fun onTitleChanged() {
        try {
            title = NativeLibrary.GetCurrentTitleDescription()
            updateDisplaySettings()
        } catch (_: IllegalStateException) {
            // the core delivered an onTitleChanged while emulation was shutting down
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        settings.close()
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            emulationFragment!!.stopEmulation()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    private fun enableFullscreenImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun updateDisplaySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val attributes = window.attributes
            attributes.layoutInDisplayCutoutMode =
                if (BooleanSetting.MAIN_EXPAND_TO_CUTOUT_AREA.boolean) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                }
            window.attributes = attributes
        }
        requestedOrientation = IntSetting.MAIN_EMULATION_ORIENTATION.int
    }

    // Gets button presses
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ControllerInterface.dispatchKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (ControllerInterface.dispatchGenericMotionEvent(event)) {
            return true
        }
        return super.dispatchGenericMotionEvent(event)
    }

    /** Called by the core (NativeLibrary.updateTouchPointer): Dolphin's touch overlay is left out. */
    fun initInputPointer() {
    }

    companion object {
        var hasUserPausedEmulation = false

        const val EXTRA_SELECTED_GAMES = "SelectedGames"
        const val EXTRA_RIIVOLUTION = "Riivolution"
        const val EXTRA_SYSTEM_MENU = "SystemMenu"
        const val EXTRA_USER_PAUSED_EMULATION = "sUserPausedEmulation"

        @JvmStatic
        fun stopIgnoringLaunchRequests() {
        }
    }
}
