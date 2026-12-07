package com.homeboard.server.service

import com.homeboard.server.AppSettingsDto
import com.homeboard.server.BackupCalendarDto
import com.homeboard.server.BackupEventDto
import com.homeboard.server.BackupExternalCalendarMetaDto
import com.homeboard.server.BackupFamilyDto
import com.homeboard.server.BackupNoteDto
import com.homeboard.server.BackupPayloadDto
import com.homeboard.server.BackupRestoreResultDto
import com.homeboard.server.BackupTaskDto
import com.homeboard.server.data.AppSettingsRecord
import com.homeboard.server.data.CalendarRecord
import com.homeboard.server.data.EventRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.NoteRecord
import com.homeboard.server.data.TaskRecord
import java.time.ZoneId

/**
 * Owner-only backup export and restore service.
 *
 * Security invariant: backups NEVER include password hashes, session tokens,
 * pairing codes, invitation tokens, or encrypted/plaintext private iCal URLs.
 */
class BackupService(
    private val repository: HomeBoardRepository,
) {
    fun exportBackup(context: AuthContext): ServiceResult<BackupPayloadDto> {
        if (context.member.role != MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only the family owner can export backups.")
        }

        val now = System.currentTimeMillis()
        val family = repository.getFamily()
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Family not found.")

        val calendars = repository.listCalendars(family.id)
        val events = repository.listEventsForCalendars(calendars.map { it.id }.toSet())
            .filter { !it.isDeleted }
        val tasks = repository.listTasks(family.id)
        val notes = repository.listNotes(family.id)
        val settings = repository.getAppSettings(family.id)
        val externalFeeds = repository.listExternalCalendars(family.id)

        val payload = BackupPayloadDto(
            schemaVersion = SUPPORTED_SCHEMA_VERSION,
            exportedAtEpochMs = now,
            family = BackupFamilyDto(
                name = family.name,
                timezone = family.timezone,
            ),
            calendars = calendars.map { cal ->
                BackupCalendarDto(
                    id = cal.id,
                    name = cal.name,
                    description = cal.description,
                    color = cal.color,
                    timezone = cal.timezone,
                )
            },
            events = events.map { ev ->
                BackupEventDto(
                    id = ev.id,
                    calendarId = ev.calendarId,
                    title = ev.title,
                    description = ev.description,
                    location = ev.location,
                    startAtEpochMs = ev.startAtEpochMs,
                    endAtEpochMs = ev.endAtEpochMs,
                    allDay = ev.allDay,
                    timezone = ev.timezone,
                    recurrenceRule = ev.recurrenceRule,
                )
            },
            tasks = tasks.map { t ->
                BackupTaskDto(
                    id = t.id,
                    title = t.title,
                    completed = t.completed,
                    dueDate = t.dueDate,
                    assignedMemberId = t.assignedMemberId,
                )
            },
            notes = notes.map { n ->
                BackupNoteDto(
                    id = n.id,
                    title = n.title,
                    content = n.content,
                    pinned = n.pinned,
                    color = n.color,
                )
            },
            settings = settings?.let { s ->
                AppSettingsDto(
                    theme = s.theme,
                    clockFormat = s.clockFormat,
                    weatherEnabled = s.weatherEnabled,
                    weatherLocationName = s.weatherLocationName,
                    weatherLatitude = s.weatherLatitude,
                    weatherLongitude = s.weatherLongitude,
                    weatherUnit = s.weatherUnit,
                )
            },
            externalCalendarsMeta = externalFeeds.map { f ->
                BackupExternalCalendarMetaDto(
                    name = f.name,
                    color = f.color,
                    syncIntervalMinutes = f.syncIntervalMinutes,
                    allowInsecureHttp = f.allowInsecureHttp,
                    urlRedacted = true,
                )
            },
        )
        return ServiceResult.Ok(payload)
    }

    fun restoreBackup(
        context: AuthContext,
        payload: BackupPayloadDto,
    ): ServiceResult<BackupRestoreResultDto> {
        if (context.member.role != MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only the family owner can restore backups.")
        }
        if (payload.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            return ServiceResult.Error(
                400,
                "UNSUPPORTED_BACKUP_VERSION",
                "Unsupported backup schema version: ${payload.schemaVersion}. Expected $SUPPORTED_SCHEMA_VERSION.",
            )
        }

        val now = System.currentTimeMillis()
        val familyId = context.family.id

        val trimmedName = payload.family.name.trim()
        val trimmedTz = payload.family.timezone.trim()
        if (trimmedName.isNotEmpty() && isValidTimezone(trimmedTz)) {
            repository.updateFamily(familyId, trimmedName, trimmedTz, now)
        }

        val existingCalIds = repository.listCalendars(familyId).map { it.id }.toMutableSet()
        var calendarsRestored = 0
        for (cal in payload.calendars) {
            if (cal.id.isBlank() || cal.name.isBlank() || cal.id in existingCalIds) continue
            repository.createCalendar(
                CalendarRecord(
                    id = cal.id,
                    familyId = familyId,
                    name = cal.name.trim(),
                    description = cal.description,
                    color = cal.color.ifBlank { "#38BDF8" },
                    timezone = if (isValidTimezone(cal.timezone)) cal.timezone else "UTC",
                    ownerMemberId = context.member.id,
                    isArchived = false,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                ),
            )
            existingCalIds.add(cal.id)
            calendarsRestored++
        }

        var eventsRestored = 0
        for (ev in payload.events) {
            if (ev.id.isBlank() || ev.title.isBlank() || ev.calendarId !in existingCalIds) continue
            if (repository.findEventById(ev.id) != null) continue
            if (ev.endAtEpochMs < ev.startAtEpochMs) continue
            repository.createEvent(
                EventRecord(
                    id = ev.id,
                    calendarId = ev.calendarId,
                    title = ev.title.trim(),
                    description = ev.description,
                    location = ev.location,
                    startAtEpochMs = ev.startAtEpochMs,
                    endAtEpochMs = ev.endAtEpochMs,
                    allDay = ev.allDay,
                    timezone = ev.timezone.ifBlank { "UTC" },
                    recurrenceRule = ev.recurrenceRule,
                    creatorMemberId = context.member.id,
                    lastEditorMemberId = context.member.id,
                    version = 1,
                    isDeleted = false,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                ),
            )
            eventsRestored++
        }

        var tasksRestored = 0
        for (t in payload.tasks) {
            if (t.id.isBlank() || t.title.isBlank()) continue
            if (repository.findTaskById(t.id) != null) continue
            repository.createTask(
                TaskRecord(
                    id = t.id,
                    familyId = familyId,
                    title = t.title.trim(),
                    completed = t.completed,
                    dueDate = t.dueDate,
                    assignedMemberId = t.assignedMemberId,
                    createdByMemberId = context.member.id,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                ),
            )
            tasksRestored++
        }

        var notesRestored = 0
        for (n in payload.notes) {
            if (n.id.isBlank() || n.title.isBlank()) continue
            if (repository.findNoteById(n.id) != null) continue
            repository.createNote(
                NoteRecord(
                    id = n.id,
                    familyId = familyId,
                    title = n.title.trim(),
                    content = n.content,
                    pinned = n.pinned,
                    color = n.color.ifBlank { "#1e293b" },
                    createdByMemberId = context.member.id,
                    updatedByMemberId = context.member.id,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                ),
            )
            notesRestored++
        }

        var settingsRestored = false
        val s = payload.settings
        if (s != null) {
            repository.upsertAppSettings(
                AppSettingsRecord(
                    familyId = familyId,
                    theme = if (s.theme == "HIGH_CONTRAST") "HIGH_CONTRAST" else "DARK",
                    clockFormat = if (s.clockFormat == "24H") "24H" else "12H",
                    weatherEnabled = s.weatherEnabled,
                    weatherLocationName = s.weatherLocationName,
                    weatherLatitude = s.weatherLatitude,
                    weatherLongitude = s.weatherLongitude,
                    weatherUnit = if (s.weatherUnit == "F") "F" else "C",
                    updatedAtEpochMs = now,
                ),
            )
            settingsRestored = true
        }

        return ServiceResult.Ok(
            BackupRestoreResultDto(
                calendarsRestored = calendarsRestored,
                eventsRestored = eventsRestored,
                tasksRestored = tasksRestored,
                notesRestored = notesRestored,
                settingsRestored = settingsRestored,
            ),
        )
    }

    private fun isValidTimezone(tz: String): Boolean =
        runCatching { ZoneId.of(tz) }.isSuccess

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1
    }
}
