package com.homeboard.server.service

import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.CalendarPermission
import com.homeboard.server.data.EventRecord
import com.homeboard.server.data.HomeBoardRepository
import java.time.ZoneId
import java.util.UUID

class EventService(
    private val repository: HomeBoardRepository,
    private val familyCalendarService: FamilyCalendarService,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun listEvents(
        context: AuthContext,
        fromEpochMs: Long,
        toEpochMs: Long,
        calendarIdFilter: String? = null,
    ): ServiceResult<List<ExpandedEventOccurrence>> {
        if (toEpochMs < fromEpochMs) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "'to' must be greater than or equal to 'from'.")
        }
        val accessibleCalendars = familyCalendarService.listCalendars(context).map { it.calendar.id }.toSet()
        val targetCalendarIds = if (!calendarIdFilter.isNullOrBlank()) {
            if (calendarIdFilter !in accessibleCalendars) {
                return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to access this calendar.")
            }
            setOf(calendarIdFilter)
        } else {
            accessibleCalendars
        }
        val rawEvents = if (targetCalendarIds.isEmpty()) {
            emptyList()
        } else {
            repository.listEventsForCalendars(targetCalendarIds)
        }
        val nativeExpanded = rawEvents.flatMap { RecurrenceExpander.expand(it, fromEpochMs, toEpochMs) }

        // Include read-only imported external calendar events
        val feeds = repository.listExternalCalendars(context.family.id).filter { feed ->
            val targetCal = feed.targetCalendarId
            if (!calendarIdFilter.isNullOrBlank()) {
                targetCal == calendarIdFilter
            } else {
                targetCal == null || targetCal in accessibleCalendars
            }
        }
        val feedById = feeds.associateBy { it.id }
        val extExpanded = if (feeds.isNotEmpty()) {
            repository.listExternalCalendarEvents(feedById.keys).flatMap { ext ->
                val feed = feedById[ext.feedId] ?: return@flatMap emptyList()
                val synthetic = EventRecord(
                    id = ext.id,
                    calendarId = feed.targetCalendarId ?: "external:${feed.id}",
                    title = ext.title,
                    description = ext.description,
                    location = ext.location,
                    startAtEpochMs = ext.startAtEpochMs,
                    endAtEpochMs = ext.endAtEpochMs,
                    allDay = ext.allDay,
                    timezone = ext.timezone,
                    colorOverride = feed.color,
                    recurrenceRule = ext.recurrenceRule,
                    excludedOccurrenceStarts = ext.excludedOccurrenceStarts,
                    sourceType = "ICAL",
                    creatorMemberId = feed.createdByMemberId ?: "",
                    lastEditorMemberId = feed.createdByMemberId ?: "",
                    version = 1,
                    isDeleted = false,
                    createdAtEpochMs = ext.updatedAtEpochMs,
                    updatedAtEpochMs = ext.updatedAtEpochMs,
                )
                RecurrenceExpander.expand(synthetic, fromEpochMs, toEpochMs)
            }
        } else {
            emptyList()
        }

        val expanded = (nativeExpanded + extExpanded).sortedBy { it.occurrenceStartEpochMs }
        return ServiceResult.Ok(expanded)
    }

    fun getEvent(context: AuthContext, eventId: String): ServiceResult<EventRecord> {
        val event = repository.findEventById(eventId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Event not found.")
        val calendar = repository.findCalendarById(event.calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = familyCalendarService.effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.READ !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to access this event.")
        }
        return ServiceResult.Ok(event)
    }

    fun createEvent(
        context: AuthContext,
        calendarId: String,
        title: String,
        description: String,
        location: String,
        startAtEpochMs: Long,
        endAtEpochMs: Long,
        allDay: Boolean,
        timezone: String?,
        colorOverride: String?,
        recurrenceRule: String?,
        attendeeMemberIds: List<String>,
        reminderMinutes: List<Int>,
    ): ServiceResult<EventRecord> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = familyCalendarService.effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.CREATE !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to create events on this calendar.")
        }

        val validationError = validateEventFields(
            title = title,
            description = description,
            location = location,
            startAtEpochMs = startAtEpochMs,
            endAtEpochMs = endAtEpochMs,
            allDay = allDay,
            timezone = timezone ?: calendar.timezone,
            colorOverride = colorOverride,
            recurrenceRule = recurrenceRule,
            reminderMinutes = reminderMinutes,
        )
        if (validationError != null) return validationError

        val now = clock()
        val event = EventRecord(
            id = UUID.randomUUID().toString(),
            calendarId = calendar.id,
            title = title.trim(),
            description = description.trim(),
            location = location.trim(),
            startAtEpochMs = startAtEpochMs,
            endAtEpochMs = endAtEpochMs,
            allDay = allDay,
            timezone = (timezone?.takeIf { it.isNotBlank() } ?: calendar.timezone).trim(),
            colorOverride = colorOverride?.trim()?.takeIf { it.isNotEmpty() },
            recurrenceRule = recurrenceRule?.trim()?.takeIf { it.isNotEmpty() },
            excludedOccurrenceStarts = emptyList(),
            attendeeMemberIds = attendeeMemberIds.distinct(),
            reminderMinutes = reminderMinutes.distinct().sorted(),
            sourceType = "NATIVE",
            creatorMemberId = context.member.id,
            lastEditorMemberId = context.member.id,
            version = 1,
            isDeleted = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        repository.createEvent(event)
        audit(context.family.id, context.member.id, "event.created", "Created event '${event.title}' (${event.id})", now)
        return ServiceResult.Ok(event)
    }

    fun updateEvent(
        context: AuthContext,
        eventId: String,
        expectedVersion: Int,
        title: String?,
        description: String?,
        location: String?,
        startAtEpochMs: Long?,
        endAtEpochMs: Long?,
        allDay: Boolean?,
        timezone: String?,
        colorOverride: String?,
        recurrenceRule: String?,
        attendeeMemberIds: List<String>?,
        reminderMinutes: List<Int>?,
        scope: String = "SERIES",
        occurrenceStartEpochMs: Long? = null,
    ): ServiceResult<EventRecord> {
        val existing = repository.findEventById(eventId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Event not found.")
        if (existing.sourceType != "NATIVE") {
            return ServiceResult.Error(403, "READ_ONLY_EVENT", "Imported external events are read-only.")
        }
        val calendar = repository.findCalendarById(existing.calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = familyCalendarService.effectiveCalendarPermissions(context.member, calendar)
        val canEdit = CalendarPermission.EDIT_ALL in perms ||
            (CalendarPermission.EDIT_OWN in perms && existing.creatorMemberId == context.member.id)
        if (!canEdit) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to edit this event.")
        }

        val nextTitle = title ?: existing.title
        val nextDesc = description ?: existing.description
        val nextLoc = location ?: existing.location
        val nextStart = startAtEpochMs ?: existing.startAtEpochMs
        val nextEnd = endAtEpochMs ?: existing.endAtEpochMs
        val nextAllDay = allDay ?: existing.allDay
        val nextTz = timezone ?: existing.timezone
        val nextColor = colorOverride ?: existing.colorOverride
        val nextRRule = if (scope.equals("OCCURRENCE", ignoreCase = true)) null else (recurrenceRule ?: existing.recurrenceRule)
        val nextAttendees = attendeeMemberIds ?: existing.attendeeMemberIds
        val nextReminders = reminderMinutes ?: existing.reminderMinutes

        val validationError = validateEventFields(
            title = nextTitle,
            description = nextDesc,
            location = nextLoc,
            startAtEpochMs = nextStart,
            endAtEpochMs = nextEnd,
            allDay = nextAllDay,
            timezone = nextTz,
            colorOverride = nextColor,
            recurrenceRule = nextRRule,
            reminderMinutes = nextReminders,
        )
        if (validationError != null) return validationError

        val now = clock()
        if (scope.equals("OCCURRENCE", ignoreCase = true) && !existing.recurrenceRule.isNullOrBlank()) {
            val occStart = occurrenceStartEpochMs
                ?: return ServiceResult.Error(400, "VALIDATION_ERROR", "occurrenceStartEpochMs is required when editing a single occurrence.")
            // Exclude this occurrence from the parent series (with optimistic concurrency check)
            val parentUpdated = repository.updateEventWithVersion(
                existing.copy(
                    excludedOccurrenceStarts = (existing.excludedOccurrenceStarts + occStart).distinct(),
                    lastEditorMemberId = context.member.id,
                    updatedAtEpochMs = now,
                ),
                expectedVersion = expectedVersion,
            ) ?: return ServiceResult.Error(
                409,
                "VERSION_CONFLICT",
                "Event was modified by another user. Refresh and try again.",
            )

            // Create a standalone override event for this occurrence
            val overrideEvent = EventRecord(
                id = UUID.randomUUID().toString(),
                calendarId = existing.calendarId,
                title = nextTitle.trim(),
                description = nextDesc.trim(),
                location = nextLoc.trim(),
                startAtEpochMs = nextStart,
                endAtEpochMs = nextEnd,
                allDay = nextAllDay,
                timezone = nextTz.trim(),
                colorOverride = nextColor?.trim()?.takeIf { it.isNotEmpty() },
                recurrenceRule = null,
                excludedOccurrenceStarts = emptyList(),
                attendeeMemberIds = nextAttendees.distinct(),
                reminderMinutes = nextReminders.distinct().sorted(),
                sourceType = "NATIVE",
                creatorMemberId = context.member.id,
                lastEditorMemberId = context.member.id,
                version = 1,
                isDeleted = false,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            )
            repository.createEvent(overrideEvent)
            audit(
                context.family.id,
                context.member.id,
                "event.updated",
                "Split occurrence $occStart from series ${parentUpdated.id} into ${overrideEvent.id}",
                now,
            )
            return ServiceResult.Ok(overrideEvent)
        }

        val updated = repository.updateEventWithVersion(
            existing.copy(
                title = nextTitle.trim(),
                description = nextDesc.trim(),
                location = nextLoc.trim(),
                startAtEpochMs = nextStart,
                endAtEpochMs = nextEnd,
                allDay = nextAllDay,
                timezone = nextTz.trim(),
                colorOverride = nextColor?.trim()?.takeIf { it.isNotEmpty() },
                recurrenceRule = nextRRule?.trim()?.takeIf { it.isNotEmpty() },
                attendeeMemberIds = nextAttendees.distinct(),
                reminderMinutes = nextReminders.distinct().sorted(),
                lastEditorMemberId = context.member.id,
                updatedAtEpochMs = now,
            ),
            expectedVersion = expectedVersion,
        ) ?: return ServiceResult.Error(
            409,
            "VERSION_CONFLICT",
            "Event was modified by another user. Refresh and try again.",
        )

        audit(context.family.id, context.member.id, "event.updated", "Updated event '${updated.title}' (v${updated.version})", now)
        return ServiceResult.Ok(updated)
    }

    fun deleteEvent(
        context: AuthContext,
        eventId: String,
        scope: String = "SERIES",
        occurrenceStartEpochMs: Long? = null,
    ): ServiceResult<String> {
        val existing = repository.findEventById(eventId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Event not found.")
        if (existing.sourceType != "NATIVE") {
            return ServiceResult.Error(403, "READ_ONLY_EVENT", "Imported external events are read-only.")
        }
        val calendar = repository.findCalendarById(existing.calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = familyCalendarService.effectiveCalendarPermissions(context.member, calendar)
        val canDelete = CalendarPermission.DELETE_ALL in perms ||
            (CalendarPermission.DELETE_OWN in perms && existing.creatorMemberId == context.member.id)
        if (!canDelete) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to delete this event.")
        }

        val now = clock()
        if (scope.equals("OCCURRENCE", ignoreCase = true) && !existing.recurrenceRule.isNullOrBlank()) {
            val occStart = occurrenceStartEpochMs
                ?: return ServiceResult.Error(400, "VALIDATION_ERROR", "occurrenceStart is required when deleting a single occurrence.")
            repository.updateEventWithVersion(
                existing.copy(
                    excludedOccurrenceStarts = (existing.excludedOccurrenceStarts + occStart).distinct(),
                    lastEditorMemberId = context.member.id,
                    updatedAtEpochMs = now,
                ),
                expectedVersion = existing.version,
            ) ?: return ServiceResult.Error(409, "VERSION_CONFLICT", "Event was modified concurrently. Try again.")
            audit(context.family.id, context.member.id, "event.deleted", "Excluded occurrence $occStart from event ${existing.id}", now)
            return ServiceResult.Ok(existing.calendarId)
        }

        val deleted = repository.softDeleteEvent(existing.id, context.member.id, now)
        if (!deleted) {
            return ServiceResult.Error(404, "NOT_FOUND", "Event not found.")
        }
        audit(context.family.id, context.member.id, "event.deleted", "Deleted event '${existing.title}' (${existing.id})", now)
        return ServiceResult.Ok(existing.calendarId)
    }

    fun listAuditLogs(context: AuthContext, limit: Int = 50): List<AuditLogRecord> =
        repository.listAuditLogs(context.family.id, limit)

    private fun validateEventFields(
        title: String,
        description: String,
        location: String,
        startAtEpochMs: Long,
        endAtEpochMs: Long,
        allDay: Boolean,
        timezone: String,
        colorOverride: String?,
        recurrenceRule: String?,
        reminderMinutes: List<Int>,
    ): ServiceResult.Error? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty() || cleanTitle.length > 200) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Event title must be between 1 and 200 characters.")
        }
        if (description.length > 4000) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Description must be at most 4000 characters.")
        }
        if (location.length > 300) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Location must be at most 300 characters.")
        }
        if (allDay) {
            if (endAtEpochMs < startAtEpochMs) {
                return ServiceResult.Error(400, "VALIDATION_ERROR", "End time must not be before start time.")
            }
        } else {
            if (endAtEpochMs <= startAtEpochMs) {
                return ServiceResult.Error(400, "VALIDATION_ERROR", "End time must be after start time.")
            }
        }
        if (runCatching { ZoneId.of(timezone.trim()) }.isFailure) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Invalid timezone '$timezone'.")
        }
        if (!colorOverride.isNullOrBlank() && !HEX_COLOR_REGEX.matches(colorOverride.trim())) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Color override must be a valid hex color (e.g. #3b82f6).")
        }
        if (!recurrenceRule.isNullOrBlank() && RecurrenceExpander.parseAndValidate(recurrenceRule) == null) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Invalid recurrence rule (RRULE).")
        }
        if (reminderMinutes.any { it < 0 || it > 40_320 }) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Reminder minutes must be between 0 and 40320 (4 weeks).")
        }
        return null
    }

    private fun audit(familyId: String, actorMemberId: String?, action: String, details: String, now: Long) {
        repository.appendAuditLog(
            AuditLogRecord(
                id = UUID.randomUUID().toString(),
                familyId = familyId,
                actorMemberId = actorMemberId,
                action = action,
                details = details,
                createdAtEpochMs = now,
            ),
        )
    }

    companion object {
        private val HEX_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}$")
    }
}
