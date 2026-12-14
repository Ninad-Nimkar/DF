package com.focusguard.app.data

import java.time.LocalDate

/** One day's count for the seven-day chart. */
data class DailyBlockCount(
    val date: LocalDate,
    val count: Int,
)

/**
 * Counts shown on the Focus screen.
 *
 * "This week" means the rolling seven-day window ending today, including today.
 */
data class BlockStatsSummary(
    val blockedToday: Int,
    val blockedThisWeek: Int,
    val secondsSavedToday: Long,
    val secondsSavedThisWeek: Long,
    val lastSevenDays: List<DailyBlockCount>,
)

/**
 * Pure helpers for the per-day Shorts-block history. No Android dependencies, so the
 * storage format and date math can be reasoned about (and tested) in isolation.
 */
object BlockStats {
    const val RETENTION_DAYS = 30

    /**
     * Decodes "YYYY-MM-DD=count;YYYY-MM-DD=count". Malformed entries are ignored rather
     * than risking a crash or a wrong chart.
     */
    fun decode(encoded: String?): Map<LocalDate, Int> {
        if (encoded.isNullOrBlank()) return emptyMap()
        return buildMap {
            for (entry in encoded.split(';')) {
                val separator = entry.indexOf('=')
                if (separator <= 0) continue
                val date = runCatching {
                    LocalDate.parse(entry.substring(0, separator).trim())
                }.getOrNull() ?: continue
                val count = entry.substring(separator + 1).trim().toIntOrNull() ?: continue
                if (count > 0) put(date, count)
            }
        }
    }

    /** Encodes a history map in a stable date order. Zero-count days are omitted. */
    fun encode(counts: Map<LocalDate, Int>): String =
        counts.filterValues { it > 0 }
            .toSortedMap()
            .entries
            .joinToString(";") { (date, count) -> "$date=$count" }

    /**
     * Keeps today and the previous [retentionDays] - 1 days. Future dates and zero counts
     * are dropped.
     */
    fun prune(
        counts: Map<LocalDate, Int>,
        today: LocalDate = LocalDate.now(),
        retentionDays: Int = RETENTION_DAYS,
    ): Map<LocalDate, Int> {
        val days = retentionDays.coerceAtLeast(1)
        val earliest = today.minusDays((days - 1).toLong())
        return counts.filter { (date, count) ->
            count > 0 && !date.isBefore(earliest) && !date.isAfter(today)
        }
    }

    /** Builds the today/week totals, saved-time estimates, and seven-day chart series. */
    fun summarize(
        counts: Map<LocalDate, Int>,
        today: LocalDate = LocalDate.now(),
        estimatedSecondsPerShort: Int,
    ): BlockStatsSummary {
        val days = (6 downTo 0).map { daysAgo ->
            val date = today.minusDays(daysAgo.toLong())
            DailyBlockCount(date = date, count = counts[date] ?: 0)
        }
        val blockedToday = days.last().count
        val blockedThisWeek = days.sumOf { it.count }
        val secondsPerShort = estimatedSecondsPerShort.coerceAtLeast(0).toLong()
        return BlockStatsSummary(
            blockedToday = blockedToday,
            blockedThisWeek = blockedThisWeek,
            secondsSavedToday = blockedToday * secondsPerShort,
            secondsSavedThisWeek = blockedThisWeek * secondsPerShort,
            lastSevenDays = days,
        )
    }
}
