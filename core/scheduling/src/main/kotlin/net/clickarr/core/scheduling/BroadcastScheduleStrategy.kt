package net.clickarr.core.scheduling

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import net.clickarr.core.model.Airing
import net.clickarr.core.model.AppointmentOverride
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId

/**
 * Broadcast schedule engine layering local-time [DaypartBlock]s and fixed-time [AppointmentOverride]s
 * on top of [CyclicLineupStrategy].
 *
 * When a channel has no [Channel.schedule] (or both blocks and overrides are empty), calls delegate
 * directly to [cyclic] with zero overhead. Otherwise, time around the query instant is partitioned
 * into disjoint, gap-free regimes in [ChannelSchedule.timeZoneId] so DST transitions, midnight
 * rollovers, and mid-show overrides never produce gaps or overlaps.
 */
class BroadcastScheduleStrategy(
    private val cyclic: CyclicLineupStrategy = CyclicLineupStrategy(),
) : ScheduleStrategy {

    override fun airingAt(channel: Channel, lineup: LineupSnapshot, at: Instant): Airing? =
        airingAt(channel, lineup, at, emptyMap())

    override fun airingsBetween(channel: Channel, lineup: LineupSnapshot, from: Instant, to: Instant): List<Airing> =
        airingsBetween(channel, lineup, from, to, emptyMap())

    override fun next(channel: Channel, lineup: LineupSnapshot, after: Airing): Airing? =
        next(channel, lineup, after, emptyMap())

    override fun airingAt(
        channel: Channel,
        lineup: LineupSnapshot,
        at: Instant,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Airing? {
        if (!channel.enabled || lineup.entries.isEmpty() || at < channel.anchor) return null
        val schedule = channel.schedule?.takeIf { it.blocks.isNotEmpty() || it.overrides.isNotEmpty() }
            ?: return cyclic.airingAt(channel, lineup, at)
        val regime = regimeAt(schedule, at) ?: return cyclic.airingAt(channel, lineup, at)
        return airingInRegime(channel, lineup, regime, at, extraLineups)
    }

    override fun airingsBetween(
        channel: Channel,
        lineup: LineupSnapshot,
        from: Instant,
        to: Instant,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): List<Airing> {
        if (!channel.enabled || lineup.entries.isEmpty() || to <= from) return emptyList()
        val schedule = channel.schedule?.takeIf { it.blocks.isNotEmpty() || it.overrides.isNotEmpty() }
            ?: return cyclic.airingsBetween(channel, lineup, from, to)
        val start = maxOf(from, channel.anchor)
        if (start >= to) return emptyList()
        var current: Airing? = airingAt(channel, lineup, start, extraLineups)
        val out = ArrayList<Airing>()
        while (current != null && current.start < to) {
            out += current
            val upcoming = next(channel, lineup, current, extraLineups)
            current = upcoming?.takeIf { it.start > current!!.start }
        }
        return out
    }

    override fun next(
        channel: Channel,
        lineup: LineupSnapshot,
        after: Airing,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Airing? {
        if (!channel.enabled || lineup.entries.isEmpty()) return null
        val hasSchedule = channel.schedule?.let { it.blocks.isNotEmpty() || it.overrides.isNotEmpty() } == true
        return if (hasSchedule) {
            airingAt(channel, lineup, after.end, extraLineups)
        } else {
            cyclic.next(channel, lineup, after)
        }
    }

    private fun airingInRegime(
        channel: Channel,
        baseLineup: LineupSnapshot,
        regime: Regime,
        at: Instant,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Airing? = when (val kind = regime.kind) {
        is RegimeKind.Override -> {
            val contentEnd = minOf(kind.override.start + kind.override.entry.duration, regime.end)
                .coerceAtLeast(regime.start)
            Airing(
                channelId = channel.id,
                entry = kind.override.entry,
                start = regime.start,
                end = regime.end,
                contentEnd = contentEnd,
                cycle = 0L,
                indexInCycle = 0,
            )
        }
        is RegimeKind.Block -> {
            val (blockChannel, blockLineup) = resolveBlock(channel, baseLineup, kind.block, extraLineups)
            cyclic.airingAt(blockChannel, blockLineup, at)?.clampTo(regime.start, regime.end)
        }
        RegimeKind.Base -> cyclic.airingAt(channel, baseLineup, at)?.clampTo(regime.start, regime.end)
    }

    private fun resolveBlock(
        channel: Channel,
        baseLineup: LineupSnapshot,
        block: DaypartBlock,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Pair<Channel, LineupSnapshot> {
        val snapshot = block.lineup?.let { extraLineups[it] }?.takeIf { it.entries.isNotEmpty() }
            ?: filteredLineup(baseLineup, block)
        val blockSeed = channel.seed xor SplitMix64(fnv1a64(block.id)).next()
        val derived = channel.copy(
            order = block.order,
            slotRounding = block.slotRounding ?: channel.slotRounding,
            seed = blockSeed,
        )
        return derived to snapshot
    }

    private fun filteredLineup(baseLineup: LineupSnapshot, block: DaypartBlock): LineupSnapshot {
        if (block.groupFilter.isEmpty()) return baseLineup
        val filtered = baseLineup.entries.filter { it.group in block.groupFilter }
        return if (filtered.isEmpty()) {
            baseLineup
        } else {
            baseLineup.copy(id = LineupSnapshotId("${baseLineup.id.value}:block:${block.id}"), entries = filtered)
        }
    }

    private fun regimeAt(schedule: ChannelSchedule, at: Instant): Regime? {
        val tz = runCatching { TimeZone.of(schedule.timeZoneId) }.getOrElse { TimeZone.UTC }
        val localDate = at.toLocalDateTime(tz).date
        val windowStart = localDate.minus(1, DateTimeUnit.DAY).atStartOfDayIn(tz)
        val windowEnd = localDate.plus(2, DateTimeUnit.DAY).atStartOfDayIn(tz)
        val regimes = buildRegimes(schedule, tz, localDate, windowStart, windowEnd)
        return regimes.firstOrNull { at >= it.start && at < it.end }
    }

    private fun buildRegimes(
        schedule: ChannelSchedule,
        tz: TimeZone,
        centerDate: LocalDate,
        windowStart: Instant,
        windowEnd: Instant,
    ): List<Regime> {
        var timeline = listOf(Regime(windowStart, windowEnd, RegimeKind.Base))
        val dates = listOf(
            centerDate.minus(1, DateTimeUnit.DAY),
            centerDate,
            centerDate.plus(1, DateTimeUnit.DAY),
        )
        for (block in schedule.blocks.asReversed()) {
            timeline = applyBlockOnDates(timeline, block, dates, tz)
        }
        val sortedOverrides = schedule.overrides
            .filter { it.end > windowStart && it.start < windowEnd }
            .sortedWith(compareBy<AppointmentOverride> { it.start }.thenBy { it.id })
        for (override in sortedOverrides.asReversed()) {
            timeline = overlay(timeline, override.start, override.end, RegimeKind.Override(override))
        }
        return timeline
    }

    private fun applyBlockOnDates(
        initial: List<Regime>,
        block: DaypartBlock,
        dates: List<LocalDate>,
        tz: TimeZone,
    ): List<Regime> {
        var timeline = initial
        for (date in dates) {
            val matchesDay = block.days.isEmpty() || date.dayOfWeek in block.days
            if (matchesDay) {
                val blockStart = minuteToInstant(date, block.startMinute, tz)
                val blockEnd = minuteToInstant(date, block.endMinute, tz)
                if (blockEnd > blockStart) {
                    timeline = overlay(timeline, blockStart, blockEnd, RegimeKind.Block(block))
                }
            }
        }
        return timeline
    }

    private sealed interface RegimeKind {
        data object Base : RegimeKind
        data class Block(val block: DaypartBlock) : RegimeKind
        data class Override(val override: AppointmentOverride) : RegimeKind
    }

    private data class Regime(val start: Instant, val end: Instant, val kind: RegimeKind)

    companion object {
        private const val MINUTES_PER_HOUR = 60
        private const val FNV_OFFSET = -3750763034362895579L // 0xcbf29ce484222325
        private const val FNV_PRIME = 1099511628211L // 0x100000001b3

        private fun minuteToInstant(date: LocalDate, minute: Int, tz: TimeZone): Instant =
            if (minute >= DaypartBlock.MINUTES_PER_DAY) {
                date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(tz)
            } else {
                LocalDateTime(date, LocalTime(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR)).toInstant(tz)
            }

        private fun overlay(
            timeline: List<Regime>,
            start: Instant,
            end: Instant,
            kind: RegimeKind,
        ): List<Regime> {
            val clampedStart = maxOf(start, timeline.first().start)
            val clampedEnd = minOf(end, timeline.last().end)
            if (clampedEnd <= clampedStart) return timeline
            val out = ArrayList<Regime>(timeline.size + 2)
            var inserted = false
            for (seg in timeline) {
                if (seg.end <= clampedStart || seg.start >= clampedEnd) {
                    out += seg
                } else {
                    if (seg.start < clampedStart) out += seg.copy(end = clampedStart)
                    if (!inserted) {
                        out += Regime(clampedStart, clampedEnd, kind)
                        inserted = true
                    }
                    if (seg.end > clampedEnd) out += seg.copy(start = clampedEnd)
                }
            }
            return out
        }

        private fun Airing.clampTo(regimeStart: Instant, regimeEnd: Instant): Airing {
            val clampedStart = maxOf(start, regimeStart)
            val clampedEnd = minOf(end, regimeEnd)
            val clampedContentEnd = contentEnd.coerceIn(clampedStart, clampedEnd)
            return if (clampedStart == start && clampedEnd == end && clampedContentEnd == contentEnd) {
                this
            } else {
                copy(start = clampedStart, end = clampedEnd, contentEnd = clampedContentEnd)
            }
        }

        private fun fnv1a64(value: String): Long {
            var hash = FNV_OFFSET
            for (ch in value) {
                hash = (hash xor ch.code.toLong()) * FNV_PRIME
            }
            return hash
        }
    }
}
