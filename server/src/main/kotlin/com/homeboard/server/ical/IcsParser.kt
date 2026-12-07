package com.homeboard.server.ical

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class ParsedIcsEvent(
    val uid: String,
    val recurrenceId: String = "",
    val title: String,
    val description: String = "",
    val location: String = "",
    val startAtEpochMs: Long,
    val endAtEpochMs: Long,
    val allDay: Boolean = false,
    val timezone: String = "UTC",
    val recurrenceRule: String? = null,
    val excludedOccurrenceStarts: List<Long> = emptyList(),
    val status: String = "CONFIRMED",
)

sealed class IcsParseResult {
    data class Ok(val events: List<ParsedIcsEvent>) : IcsParseResult()
    data class Error(val message: String) : IcsParseResult()
}

object IcsParser {
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val DATETIME_UTC_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val DATETIME_LOCAL_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    fun parse(rawIcs: String): IcsParseResult {
        val unfolded = unfoldLines(rawIcs)
        if (unfolded.none { it.equals("BEGIN:VCALENDAR", ignoreCase = true) } ||
            unfolded.none { it.equals("END:VCALENDAR", ignoreCase = true) }
        ) {
            return IcsParseResult.Error("Malformed iCalendar data: missing VCALENDAR boundaries.")
        }

        val events = mutableListOf<ParsedIcsEvent>()
        var inEvent = false
        val props = mutableListOf<Pair<String, String>>()

        for (line in unfolded) {
            val trimmed = line.trim()
            if (trimmed.equals("BEGIN:VEVENT", ignoreCase = true)) {
                inEvent = true
                props.clear()
                continue
            }
            if (trimmed.equals("END:VEVENT", ignoreCase = true)) {
                if (inEvent) {
                    parseEventProps(props)?.let { events.add(it) }
                }
                inEvent = false
                props.clear()
                continue
            }
            if (inEvent) {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val left = line.substring(0, colon)
                    val value = line.substring(colon + 1)
                    props.add(left to value)
                }
            }
        }

        if (inEvent) {
            return IcsParseResult.Error("Malformed iCalendar data: unterminated VEVENT.")
        }

        return IcsParseResult.Ok(events)
    }

    private fun unfoldLines(raw: String): List<String> {
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val result = mutableListOf<String>()
        for (line in normalized.split("\n")) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && result.isNotEmpty()) {
                result[result.lastIndex] = result.last() + line.substring(1)
            } else if (line.isNotEmpty()) {
                result.add(line)
            }
        }
        return result
    }

    private fun parseEventProps(props: List<Pair<String, String>>): ParsedIcsEvent? {
        var uid: String? = null
        var recurrenceId = ""
        var summary = "(No title)"
        var description = ""
        var location = ""
        var startMs: Long? = null
        var endMs: Long? = null
        var allDay = false
        var timezone = "UTC"
        var rrule: String? = null
        val exdates = mutableListOf<Long>()
        var status = "CONFIRMED"

        for ((rawKey, rawVal) in props) {
            val keyParts = rawKey.split(";")
            val name = keyParts[0].trim().uppercase()
            val params = keyParts.drop(1).associate { p ->
                val eq = p.indexOf('=')
                if (eq > 0) p.substring(0, eq).trim().uppercase() to p.substring(eq + 1).trim()
                else p.trim().uppercase() to ""
            }

            when (name) {
                "UID" -> uid = rawVal.trim()
                "RECURRENCE-ID" -> recurrenceId = rawVal.trim()
                "SUMMARY" -> summary = unescapeText(rawVal).ifBlank { "(No title)" }
                "DESCRIPTION" -> description = unescapeText(rawVal)
                "LOCATION" -> location = unescapeText(rawVal)
                "RRULE" -> rrule = rawVal.trim()
                "STATUS" -> status = rawVal.trim().uppercase()
                "DTSTART" -> {
                    val parsed = parseDateTime(rawVal.trim(), params)
                    if (parsed != null) {
                        startMs = parsed.epochMs
                        allDay = parsed.allDay
                        timezone = parsed.timezone
                    }
                }
                "DTEND" -> {
                    val parsed = parseDateTime(rawVal.trim(), params)
                    if (parsed != null) {
                        endMs = parsed.epochMs
                    }
                }
                "EXDATE" -> {
                    for (token in rawVal.split(",")) {
                        parseDateTime(token.trim(), params)?.let { exdates.add(it.epochMs) }
                    }
                }
            }
        }

        val finalUid = uid?.takeIf { it.isNotBlank() } ?: return null
        val finalStart = startMs ?: return null
        val finalEnd = endMs?.takeIf { it >= finalStart } ?: (finalStart + if (allDay) 86_400_000L else 3_600_000L)

        return ParsedIcsEvent(
            uid = finalUid,
            recurrenceId = recurrenceId,
            title = summary.take(200),
            description = description.take(4000),
            location = location.take(300),
            startAtEpochMs = finalStart,
            endAtEpochMs = finalEnd,
            allDay = allDay,
            timezone = timezone,
            recurrenceRule = rrule,
            excludedOccurrenceStarts = exdates.distinct(),
            status = status,
        )
    }

    private data class ParsedDateTime(val epochMs: Long, val allDay: Boolean, val timezone: String)

    private fun parseDateTime(raw: String, params: Map<String, String>): ParsedDateTime? {
        val tzid = params["TZID"]?.removeSurrounding("\"")
        val zone = tzid?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        val isDateOnly = params["VALUE"].equals("DATE", ignoreCase = true) || raw.length == 8
        return runCatching {
            when {
                isDateOnly -> {
                    val date = LocalDate.parse(raw.take(8), DATE_FORMAT)
                    ParsedDateTime(
                        epochMs = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                        allDay = true,
                        timezone = zone.id,
                    )
                }
                raw.endsWith("Z") -> {
                    val dt = LocalDateTime.parse(raw, DATETIME_UTC_FORMAT)
                    ParsedDateTime(
                        epochMs = dt.toInstant(ZoneOffset.UTC).toEpochMilli(),
                        allDay = false,
                        timezone = "UTC",
                    )
                }
                else -> {
                    val dt = LocalDateTime.parse(raw, DATETIME_LOCAL_FORMAT)
                    ParsedDateTime(
                        epochMs = dt.atZone(zone).toInstant().toEpochMilli(),
                        allDay = false,
                        timezone = zone.id,
                    )
                }
            }
        }.getOrNull()
    }

    private fun unescapeText(raw: String): String =
        raw.replace("\\n", "\n")
            .replace("\\N", "\n")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")
}
