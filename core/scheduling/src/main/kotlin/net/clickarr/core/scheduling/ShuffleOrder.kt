package net.clickarr.core.scheduling

import net.clickarr.core.model.EpisodeRuns
import net.clickarr.core.model.LineupEntry
import net.clickarr.core.model.OrderingMode

/**
 * Deterministic shuffle ordering (scheduler v3) with two guarantees over naive Fisher-Yates:
 *
 *  1. **Sparse-show spacing**: when a shuffled lineup mixes multiple groups (shows, or shows plus
 *     movies), each group's items or runs are spread across the cycle on a jittered grid in pure
 *     fixed-point integer math so sparse shows do not clump together.
 *  2. **Cycle-boundary repeat prevention**: cycle `c` never opens with the exact item that closed
 *     cycle `c - 1` (and avoids opening with the same show when another group is available). Swaps
 *     only touch indices `0 .. units.size - 2`, keeping each cycle's tail invariant so cycle `c`
 *     looks back at most one step (`O(1)` lookback, never recursive to cycle 0).
 */
internal object ShuffleOrder {
    private const val POSITION_SCALE = 1L shl 48
    private const val UNGROUPED_KEY = "\u0000ungrouped"

    fun permutation(
        entries: List<LineupEntry>,
        order: OrderingMode,
        runs: EpisodeRuns?,
        seed: Long,
        cycle: Long,
    ): IntArray {
        if (order == OrderingMode.SEQUENTIAL && runs == null) return IntArray(entries.size) { it }
        val units = baseUnits(entries, order, runs, seed, cycle).toMutableList()
        if (order == OrderingMode.SHUFFLE && cycle > 0L && units.size >= 3) {
            val prevTail = baseUnits(entries, order, runs, seed, cycle - 1L).last().last()
            val random = DeterministicRandom.forCycle(seed, cycle)
            avoidBoundaryRepeat(units, entries, prevTail, random)
        }
        return units.flatten().toIntArray()
    }

    /**
     * Spreads each group's units across `[0, POSITION_SCALE)` on a jittered grid so sparse shows
     * stay evenly distributed through the cycle while keeping every cycle freshly randomized.
     * Single-group lineups (all movies or one show) use Fisher-Yates directly.
     */
    fun spacedShuffle(
        units: List<List<Int>>,
        entries: List<LineupEntry>,
        random: DeterministicRandom,
    ): List<List<Int>> {
        if (units.size <= 1) return units
        val byGroup = LinkedHashMap<String, MutableList<List<Int>>>()
        for (unit in units) {
            val key = entries[unit.first()].group ?: UNGROUPED_KEY
            byGroup.getOrPut(key) { ArrayList() }.add(unit)
        }
        if (byGroup.size <= 1) {
            val p = random.permutation(units.size)
            return List(units.size) { units[p[it]] }
        }
        val placed = ArrayList<PlacedUnit>(units.size)
        for (groupUnits in byGroup.values) {
            placeGroup(groupUnits, random, placed)
        }
        placed.sortWith(compareBy<PlacedUnit>({ it.position }, { it.tie }))
        val ordered = placed.mapTo(ArrayList(placed.size)) { it.unit }
        declumpAdjacentGroups(ordered, entries)
        return ordered
    }

    private fun placeGroup(
        groupUnits: List<List<Int>>,
        random: DeterministicRandom,
        out: MutableList<PlacedUnit>,
    ) {
        val k = groupUnits.size
        val perm = random.permutation(k)
        if (k == 1) {
            out += PlacedUnit(random.nextLong(POSITION_SCALE), random.nextLong(), groupUnits[0])
            return
        }
        val step = POSITION_SCALE / k
        val jitterSpan = (step / 5).coerceAtLeast(1L)
        val jitterBase = (step - jitterSpan) / 2
        for (j in 0 until k) {
            val unit = groupUnits[perm[j]]
            val pos = j * step + jitterBase + random.nextLong(jitterSpan)
            out += PlacedUnit(pos, random.nextLong(), unit)
        }
    }

    /** Breaks accidental same-group adjacency after jittered grid sort via bounded local swaps. */
    private fun declumpAdjacentGroups(units: MutableList<List<Int>>, entries: List<LineupEntry>) {
        if (units.size < 3) return
        for (i in 1 until units.size) {
            val g = entries[units[i].first()].group
            if (g != null && entries[units[i - 1].first()].group == g) {
                val swapIdx = findDeclumpPartner(units, entries, i, g)
                if (swapIdx >= 0) {
                    val tmp = units[i]
                    units[i] = units[swapIdx]
                    units[swapIdx] = tmp
                }
            }
        }
    }

    private fun findDeclumpPartner(
        units: List<List<Int>>,
        entries: List<LineupEntry>,
        i: Int,
        g: String,
    ): Int {
        for (d in 1..DECLUMP_WINDOW) {
            val right = i + d
            if (canSwapDeclump(units, entries, i, right, g)) return right
            val left = i - 1 - d
            if (canSwapDeclump(units, entries, i, left, g)) return left
        }
        return -1
    }

    private fun canSwapDeclump(
        units: List<List<Int>>,
        entries: List<LineupEntry>,
        i: Int,
        cand: Int,
        g: String,
    ): Boolean {
        if (cand !in units.indices || cand == i || cand == i - 1) return false
        val cg = entries[units[cand].first()].group
        if (cg == g) return false
        val groupAt = { idx: Int -> units.getOrNull(idx)?.let { entries[it.first()].group } }
        val okAtI = groupAt(i - 1) != cg && (cand == i + 1 || groupAt(i + 1) != cg)
        val okAtCand = (cand - 1 == i || groupAt(cand - 1) != g) && (cand + 1 == i || groupAt(cand + 1) != g)
        return okAtI && okAtCand
    }

    private const val DECLUMP_WINDOW = 16

    private fun baseUnits(
        entries: List<LineupEntry>,
        order: OrderingMode,
        runs: EpisodeRuns?,
        seed: Long,
        cycle: Long,
    ): List<List<Int>> {
        if (entries.isEmpty()) return emptyList()
        if (runs != null) {
            val random = DeterministicRandom.forCycle(seed, cycle)
            val streams = EpisodeRunOrder.chopStreams(entries, runs, random)
            return when (order) {
                OrderingMode.SEQUENTIAL -> EpisodeRunOrder.roundRobin(streams)
                OrderingMode.SHUFFLE -> {
                    val all = streams.flatten()
                    // A 2-run cycle has only one repeat-free sequence across boundaries: canonical order.
                    if (all.size == 2) all.sortedBy { it.first() } else spacedShuffle(all, entries, random)
                }
            }
        }
        if (order == OrderingMode.SEQUENTIAL) return entries.indices.map { listOf(it) }
        // A 2-item shuffle has only one repeat-free sequence across boundaries: reuse cycle 0's order.
        val effectiveCycle = if (entries.size == 2) 0L else cycle
        val random = DeterministicRandom.forCycle(seed, effectiveCycle)
        return spacedShuffle(entries.indices.map { listOf(it) }, entries, random)
    }

    /**
     * If `units[0]` repeats `prevTail`'s item or group, swap `units[0]` with the best candidate in
     * `1 .. units.size - 2`. Leaving `units.last()` untouched preserves the O(1) tail invariant.
     */
    private fun avoidBoundaryRepeat(
        units: MutableList<List<Int>>,
        entries: List<LineupEntry>,
        prevTail: Int,
        random: DeterministicRandom,
    ) {
        val prev = entries[prevTail]
        val head = entries[units[0].first()]
        val sameItem = head.ref == prev.ref
        val sameGroup = prev.group != null && head.group == prev.group
        if (!sameItem && !sameGroup) return

        var bestScore = Int.MIN_VALUE
        val bestIndices = ArrayList<Int>()
        for (k in 1 until units.size - 1) {
            val score = swapScore(units, entries, prev, k)
            if (score > bestScore) {
                bestScore = score
                bestIndices.clear()
                bestIndices += k
            } else if (score == bestScore) {
                bestIndices += k
            }
        }
        if (bestIndices.isEmpty()) return
        val chosen = bestIndices[random.nextInt(bestIndices.size)]
        val tmp = units[0]
        units[0] = units[chosen]
        units[chosen] = tmp
    }

    private fun swapScore(
        units: List<List<Int>>,
        entries: List<LineupEntry>,
        prev: LineupEntry,
        k: Int,
    ): Int {
        val cand = entries[units[k].first()]
        val head = entries[units[0].first()]
        var score = 0
        if (cand.ref != prev.ref) score += 100
        if (prev.group == null || cand.group != prev.group) score += 20
        // Avoid placing the candidate next to a same-group neighbor at index 1.
        val atOne = entries[units[1].first()]
        if (k != 1 && cand.group != null && cand.group == atOne.group) score -= 5
        // Avoid placing the original head next to a same-group neighbor at k - 1 or k + 1.
        if (head.group != null) {
            val leftNeighbor = if (k == 1) cand else entries[units[k - 1].last()]
            val rightNeighbor = entries[units[k + 1].first()]
            if (head.group == leftNeighbor.group) score -= 3
            if (head.group == rightNeighbor.group) score -= 3
        }
        return score
    }

    private class PlacedUnit(val position: Long, val tie: Long, val unit: List<Int>)
}
