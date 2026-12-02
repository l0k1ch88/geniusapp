package app.versecards.beat

enum class SnapGrid { BEAT, BAR }

object BeatSnap {
    /** Returns new times in the original order. [locked] indices keep their time. */
    fun apply(times: List<Long>, grid: List<Long>, windowMs: Long, minGapMs: Long, locked: Set<Int>): List<Long> {
        if (grid.isEmpty() || times.isEmpty()) return times
        require(windowMs >= 0 && minGapMs >= 0)
        val points = grid.toLongArray().apply { sort() }
        val output = times.toMutableList()
        val beforeWindow = windowMs.toULong()
        val afterWindow = beforeWindow / 2u
        val minGap = minGapMs.toULong()
        for (index in output.indices) {
            if (index in locked) continue
            val time = output[index]
            val found = points.binarySearch(time)
            if (found >= 0) continue
            val nextPoint = -found - 1
            val before = points.getOrNull(nextPoint - 1)
            val after = points.getOrNull(nextPoint)
            val candidate = when {
                before != null && distance(time, before) <= beforeWindow -> before
                after != null && distance(after, time) <= afterWindow -> after
                else -> continue
            }

            val previous = output.getOrNull(index - 1)
            if (previous != null && (candidate < previous || distance(candidate, previous) < minGap)) continue
            // The next element still holds its input time. Equality at the upper bound is rejected.
            val next = output.getOrNull(index + 1)
            if (next != null && (candidate >= next || distance(next, candidate) <= minGap)) continue
            output[index] = candidate
        }
        return output
    }

    // The arguments are ordered. Unsigned subtraction preserves distances spanning the Long range.
    private fun distance(later: Long, earlier: Long): ULong = (later - earlier).toULong()
}
