package com.homeboard.server.service

import com.homeboard.server.data.EventRecord
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class ExpandedEventOccurrence(
    val event: EventRecord,
    val occurrenceStartEpochMs: Long,
    val occurrenceEndEpochMs: Long,
    val isRecurringInstance: Boolean,
)

data class ParsedRRule(
    val freq: String,
    val interval: Int = 1,
    val count: Int? = null,
    val untilEpochMs: Long? = null,
    val byDay: Set<DayOfWeek> = emptySet(),
)

object RecurrenceExpander {
    private const val MAX_OCCURRENCES = 500
    private val ALLOWED_FREQS = setOf("DAILY", "WEEKLY", "MONTHLY", "YEARLY")
    private val UNTIL_UTC_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val UNTIL_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd")

    fun parseAndValidate(rrule: String): ParsedRRule? {
        val cleaned = rrule.trim().removePrefix("RRULE:").trim()
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split(";").filter { it.isNotBlank() }
        val map = mutableMapOf<String, String>()
        for (part in parts) {
            val eq = part.indexOf('=')
            if (eq <= 0 || eq == part.lastIndex) return null
            val k = part.substring(0, eq).trim().uppercase()
            val v = part.substring(eq + 1).trim().uppercase()
            map[k] = v
        }
        val freq = map["FREQ"] ?: return null
        if (freq !in ALLOWED_FREQS) return null
        val interval = map["INTERVAL"]?.toIntOrNull()?.takeIf { it in 1..1000 } ?: if ("INTERVAL" in map) return null else 1
        val count = if ("COUNT" in map) {
            map["COUNT"]?.toIntOrNull()?.takeIf { it in 1..10000 } ?: return null
        } else {
            null
        }
        val untilEpochMs = if ("UNTIL" in map) {
            parseUntil(map["UNTIL"]!!) ?: return null
        } else {
            null
        }
        val byDay = if ("BYDAY" in map) {
            val days = map["BYDAY"]!!.split(",").mapNotNull { parseDayOfWeek(it.trim()) }.toSet()
            if (days.isEmpty()) return null
            days
        } else {
            emptySet()
        }
        return ParsedRRule(
            freq = freq,
            interval = interval,
            count = count,
            untilEpochMs = untilEpochMs,
            byDay = byDay,
        )
    }

    fun expand(event: EventRecord, fromEpochMs: Long, toEpochMs: Long): List<ExpandedEventOccurrence> {
        val durationMs = (event.endAtEpochMs - event.startAtEpochMs).coerceAtLeast(0L)
        val rruleStr = event.recurrenceRule?.takeIf { it.isNotBlank() }
        if (rruleStr == null) {
            return if (event.endAtEpochMs >= fromEpochMs && event.startAtEpochMs <= toEpochMs) {
                listOf(
                    ExpandedEventOccurrence(
                        event = event,
                        occurrenceStartEpochMs = event.startAtEpochMs,
                        occurrenceEndEpochMs = event.endAtEpochMs,
                        isRecurringInstance = false,
                    ),
                )
            } else {
                emptyList()
            }
        }

        val rule = parseAndValidate(rruleStr) ?: return emptyList()
        val zone = runCatching { ZoneId.of(event.timezone) }.getOrDefault(ZoneOffset.UTC)
        val excluded = event.excludedOccurrenceStarts.toSet()
        val results = mutableListOf<ExpandedEventOccurrence>()

        var cursor = Instant.ofEpochMilli(event.startAtEpochMs).atZone(zone)
        var generatedCount = 0
        var iterations = 0
        val maxIterations = 20_000

        while (iterations < maxIterations && results.size < MAX_OCCURRENCES) {
            iterations++
            val occStartMs = cursor.toInstant().toEpochMilli()
            if (rule.untilEpochMs != null && occStartMs > rule.untilEpochMs) break
            if (occStartMs > toEpochMs) break

            val matchesByDay = rule.byDay.isEmpty() || cursor.dayOfWeek in rule.byDay
            if (matchesByDay) {
                generatedCount++
                if (rule.count != null && generatedCount > rule.count) break
                val occEndMs = occStartMs + durationMs
                if (occEndMs >= fromEpochMs && occStartMs <= toEpochMs && occStartMs !in excluded) {
                    results.add(
                        ExpandedEventOccurrence(
                            event = event,
                            occurrenceStartEpochMs = occStartMs,
                            occurrenceEndEpochMs = occEndMs,
                            isRecurringInstance = true,
                        ),
                    )
                }
            }

            cursor = advance(cursor, rule)
        }

        return results
    }

    private fun advance(current: ZonedDateTime, rule: ParsedRRule): ZonedDateTime {
        return when (rule.freq) {
            "DAILY" -> current.plusDays(rule.interval.toLong())
            "WEEKLY" -> {
                if (rule.byDay.isEmpty()) {
                    current.plusWeeks(rule.interval.toLong())
                } else {
                    // Step day-by-day within week; when wrapping past Sunday, jump (interval - 1) weeks
                    val nextDay = current.plusDays(1)
                    if (nextDay.dayOfWeek == DayOfWeek.MONDAY && rule.interval > 1) {
                        nextDay.plusWeeks((rule.interval - 1).toLong())
                    } else {
                        nextDay
                    }
                }
            }
            "MONTHLY" -> current.plusMonths(rule.interval.toLong())
            "YEARLY" -> current.plusYears(rule.interval.toLong())
            else -> current.plusDays(1)
        }
    }

    private fun parseUntil(raw: String): Long? {
        return runCatching {
            if (raw.endsWith("Z")) {
                LocalDateTime.parse(raw, UNTIL_UTC_FORMAT).toInstant(ZoneOffset.UTC).toEpochMilli()
            } else {
                LocalDate.parse(raw, UNTIL_DATE_FORMAT).atTime(23, 59, 59).toInstant(ZoneOffset.UTC).toEpochMilli()
            }
        }.getOrNull()
    }

    private fun parseDayOfWeek(code: String): DayOfWeek? = when (code) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }
}
