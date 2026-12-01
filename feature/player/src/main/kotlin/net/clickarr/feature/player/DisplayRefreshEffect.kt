package net.clickarr.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import net.clickarr.core.common.Log
import net.clickarr.data.DevicePrefs
import net.clickarr.playback.core.DisplayRefreshMatcher
import net.clickarr.playback.core.DisplayRefreshMode

/**
 * Applies [WindowManager.LayoutParams.preferredDisplayModeId] when Settings, Playback, Match frame rate
 * is set to Always, and restores the default display mode (`0`) when turning off or leaving playback.
 */
@Composable
internal fun MatchDisplayRefreshRate(mode: String, videoFrameRate: Float?) {
    val context = LocalContext.current
    val activity = context.findActivity() ?: return

    LaunchedEffect(activity, mode, videoFrameRate) {
        if (mode != DevicePrefs.FRAME_RATE_ALWAYS) {
            setPreferredDisplayMode(activity, 0)
            return@LaunchedEffect
        }
        val fps = videoFrameRate ?: return@LaunchedEffect
        val display = currentDisplay(activity) ?: return@LaunchedEffect
        val active = display.mode ?: return@LaunchedEffect
        val modes = display.supportedModes.map {
            DisplayRefreshMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
        }
        val activeMode = DisplayRefreshMode(active.modeId, active.physicalWidth, active.physicalHeight, active.refreshRate)
        val bestId = DisplayRefreshMatcher.bestModeId(modes, activeMode, fps) ?: 0
        if (bestId != 0 && bestId != active.modeId) {
            Log.i(TAG) { "matching ${"%.3f".format(fps)} fps -> display mode $bestId" }
        }
        setPreferredDisplayMode(activity, bestId)
    }

    DisposableEffect(activity) {
        onDispose { setPreferredDisplayMode(activity, 0) }
    }
}

private fun setPreferredDisplayMode(activity: Activity, modeId: Int) {
    val window = activity.window ?: return
    val params = window.attributes
    if (params.preferredDisplayModeId != modeId) {
        params.preferredDisplayModeId = modeId
        window.attributes = params
    }
}

@Suppress("DEPRECATION")
private fun currentDisplay(activity: Activity): Display? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display else activity.windowManager.defaultDisplay

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val TAG = "FrameRate"
