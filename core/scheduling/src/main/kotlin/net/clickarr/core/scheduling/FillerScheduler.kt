package net.clickarr.core.scheduling

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.MediaRef

/** One deterministically scheduled bumper, trailer, or interstitial clip inside a program gap. */
data class FillerSlot(
    val entry: LineupEntry,
    val start: Instant,
    val end: Instant,
)

/**
 * Pure deterministic scheduler for interstitials (trailers, station bumpers, short clips) that fill
 * the `[Airing.contentEnd, Airing.end)` gap after a padded program finishes (#33).
 *
 * Every device holding the same channel, airing, and filler pool computes the identical sequence of
 * clips, so TVs in the same household even stay in sync during commercial/trailer breaks.
 */
object FillerScheduler {
    private val DEFAULT_MIN_GAP: Duration = 5.seconds
    private const val DEFAULT_MAX_CLIPS: Int = 6

    fun fillGap(
        channel: Channel,
        airing: Airing,
        pool: List<LineupEntry>,
        minGap: Duration = DEFAULT_MIN_GAP,
        maxClips: Int = DEFAULT_MAX_CLIPS,
    ): List<FillerSlot> {
        if (pool.isEmpty() || airing.end - airing.contentEnd < minGap || maxClips <= 0) return emptyList()
        val seed = channel.seed xor
            SplitMix64(airing.start.toEpochMilliseconds()).next() xor
            SplitMix64(airing.cycle * 31L + airing.indexInCycle).next()
        val rng = DeterministicRandom(seed)
        val out = ArrayList<FillerSlot>()
        val used = HashSet<MediaRef>()
        var cursor = airing.contentEnd
        repeat(maxClips) {
            val remaining = airing.end - cursor
            if (remaining < minGap) return out
            val candidates = pool.filter { it.duration.isPositive() && it.duration <= remaining && it.ref !in used }
            if (candidates.isEmpty()) return out
            val pick = candidates[rng.nextInt(candidates.size)]
            val slotEnd = cursor + pick.duration
            out += FillerSlot(entry = pick, start = cursor, end = slotEnd)
            used += pick.ref
            cursor = slotEnd
        }
        return out
    }

    /** Returns the active [FillerSlot] at [at], or null if [at] falls after the last clip (promo card tail). */
    fun activeAt(slots: List<FillerSlot>, at: Instant): FillerSlot? =
        slots.firstOrNull { at >= it.start && at < it.end }
}
