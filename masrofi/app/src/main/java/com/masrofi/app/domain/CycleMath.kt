package com.masrofi.app.domain

import com.masrofi.app.data.Cycle
import java.time.LocalDate

/** A cycle together with the days that belong to it. [endDay] is inclusive. */
data class CycleRange(
    val cycle: Cycle,
    val startDay: Long,
    /** Last day that belongs to the cycle (inclusive). Long.MAX_VALUE for the open, current cycle. */
    val endDay: Long,
    val isCurrent: Boolean,
) {
    fun contains(day: Long) = day in startDay..endDay
    /** End used for display: planned end for the current cycle, real end for past ones. */
    val displayEnd: Long get() = if (isCurrent) cycle.plannedEndDay else endDay
}

object CycleMath {
    fun today(): Long = LocalDate.now().toEpochDay()

    /** Payday date in the given month, clamped to the month length (e.g. 31 -> 28 Feb). */
    fun paydayIn(year: Int, month: Int, payday: Int): LocalDate {
        val first = LocalDate.of(year, month, 1)
        return first.withDayOfMonth(payday.coerceIn(1, first.lengthOfMonth()))
    }

    /** Most recent payday on or before [date]. */
    fun lastPaydayOnOrBefore(date: LocalDate, payday: Int): LocalDate {
        val thisMonth = paydayIn(date.year, date.monthValue, payday)
        if (!thisMonth.isAfter(date)) return thisMonth
        val prev = date.minusMonths(1)
        return paydayIn(prev.year, prev.monthValue, payday)
    }

    /** First payday strictly after [date]. */
    fun nextPaydayAfter(date: LocalDate, payday: Int): LocalDate {
        val thisMonth = paydayIn(date.year, date.monthValue, payday)
        if (thisMonth.isAfter(date)) return thisMonth
        val next = date.plusMonths(1)
        return paydayIn(next.year, next.monthValue, payday)
    }

    /**
     * Planned last day for a cycle starting on [start]: the day before the next payday.
     * If salary came early (next payday less than a week away), the cycle runs to the payday after that.
     */
    fun plannedEnd(start: LocalDate, payday: Int): LocalDate {
        var next = nextPaydayAfter(start, payday)
        if (next.toEpochDay() - start.toEpochDay() < 7) next = nextPaydayAfter(next, payday)
        return next.minusDays(1)
    }

    fun ranges(cycles: List<Cycle>): List<CycleRange> {
        val sorted = cycles.sortedBy { it.startDay }
        return sorted.mapIndexed { i, c ->
            val last = i == sorted.lastIndex
            CycleRange(
                cycle = c,
                startDay = if (i == 0) Long.MIN_VALUE else c.startDay,
                endDay = if (last) Long.MAX_VALUE else sorted[i + 1].startDay - 1,
                isCurrent = last,
            )
        }
    }

    /** First date with day-of-month [dom] (clamped to month length) on or after [startDay]. */
    fun dayInCycle(dom: Int, startDay: Long): LocalDate {
        val start = LocalDate.ofEpochDay(startDay)
        val inStartMonth = paydayIn(start.year, start.monthValue, dom)
        if (!inStartMonth.isBefore(start)) return inStartMonth
        val n = start.plusMonths(1)
        return paydayIn(n.year, n.monthValue, dom)
    }
}
