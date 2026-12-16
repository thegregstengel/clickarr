package net.clickarr.core.scheduling

import kotlinx.datetime.Instant
import net.clickarr.core.model.Airing
import net.clickarr.core.model.Channel
import net.clickarr.core.model.LineupSnapshot
import net.clickarr.core.model.LineupSnapshotId

/**
 * A channel is a pure function from time to program. Strategies implement that function for one
 * style of programming: [CyclicLineupStrategy] cycles a single lineup forever, while
 * [BroadcastScheduleStrategy] layers local-time daypart blocks and fixed-time appointment overrides
 * on top (ADR 0009).
 */
interface ScheduleStrategy {
    fun airingAt(channel: Channel, lineup: LineupSnapshot, at: Instant): Airing?

    fun airingsBetween(channel: Channel, lineup: LineupSnapshot, from: Instant, to: Instant): List<Airing>

    fun next(channel: Channel, lineup: LineupSnapshot, after: Airing): Airing?

    /**
     * Multi-lineup overload used when [channel] has [net.clickarr.core.model.ChannelSchedule.blocks]
     * referencing separate [LineupSnapshot]s. Default implementation delegates to the single-lineup form.
     */
    fun airingAt(
        channel: Channel,
        lineup: LineupSnapshot,
        at: Instant,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Airing? = airingAt(channel, lineup, at)

    fun airingsBetween(
        channel: Channel,
        lineup: LineupSnapshot,
        from: Instant,
        to: Instant,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): List<Airing> = airingsBetween(channel, lineup, from, to)

    fun next(
        channel: Channel,
        lineup: LineupSnapshot,
        after: Airing,
        extraLineups: Map<LineupSnapshotId, LineupSnapshot>,
    ): Airing? = next(channel, lineup, after)
}

/**
 * Bumped only when a change would make an older build compute a different schedule from the same
 * inputs. Household members refuse state stamped with a newer version (proposal 9.1).
 *
 * v1: CyclicLineupStrategy (sequential + Fisher-Yates shuffle).
 * v2: EpisodeRuns (multi-episode runs per show).
 * v3: Cycle-boundary anti-repeat and stratified sparse-show spacing in shuffle.
 * v4: BroadcastScheduleStrategy (local-time daypart blocks, appointment overrides, deterministic filler).
 */
const val SCHEDULER_VERSION: Int = 4
