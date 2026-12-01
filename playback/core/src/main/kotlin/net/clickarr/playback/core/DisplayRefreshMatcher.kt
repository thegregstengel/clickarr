package net.clickarr.playback.core

import kotlin.math.abs

/** A display mode reported by the TV (pure Kotlin mirror of `Display.Mode` for JVM testing). */
data class DisplayRefreshMode(
    val id: Int,
    val width: Int,
    val height: Int,
    val refreshRateHz: Float,
)

/**
 * Picks the best display mode at the current resolution for a given video frame rate (for example
 * 23.976 Hz or 48 Hz for 23.976 fps film, 50 Hz for 25 fps PAL, or 59.94 Hz for 29.97 fps TV).
 * Pure math so unit tests cover NTSC/PAL/film rates without Android.
 */
object DisplayRefreshMatcher {
    private const val MAX_MULTIPLE = 4
    private const val TOLERANCE_HZ = 0.15f

    /**
     * Returns the mode ID whose refresh rate best matches an integer multiple of [contentFps] at
     * [active]'s resolution, or null when no compatible mode matches within tolerance.
     */
    fun bestModeId(
        modes: List<DisplayRefreshMode>,
        active: DisplayRefreshMode,
        contentFps: Float,
    ): Int? {
        if (!contentFps.isFinite() || contentFps <= 0f) return null
        val sameRes = modes.filter { it.width == active.width && it.height == active.height }
        if (sameRes.isEmpty()) return null

        var bestId: Int? = null
        var bestError = Float.MAX_VALUE
        var bestMultiple = Int.MAX_VALUE

        for (mode in sameRes) {
            for (multiple in 1..MAX_MULTIPLE) {
                val target = contentFps * multiple
                val error = abs(mode.refreshRateHz - target)
                if (error <= TOLERANCE_HZ && isBetter(error, multiple, bestError, bestMultiple)) {
                    bestId = mode.id
                    bestError = error
                    bestMultiple = multiple
                }
            }
        }
        return bestId
    }

    /** Prefer exact cadence first (smaller Hz error), breaking ties by lower refresh multiple (1x over 2x). */
    private fun isBetter(error: Float, multiple: Int, bestError: Float, bestMultiple: Int): Boolean {
        val errorDiff = error - bestError
        return when {
            errorDiff < -TIE_EPSILON_HZ -> true
            errorDiff > TIE_EPSILON_HZ -> false
            else -> multiple < bestMultiple
        }
    }

    private const val TIE_EPSILON_HZ = 0.02f
}
