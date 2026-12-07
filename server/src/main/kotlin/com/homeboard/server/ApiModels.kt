package com.homeboard.server

import kotlinx.serialization.Serializable

@Serializable
data class HealthResponse(
    val status: String,
    val service: String,
    val version: String,
    val uptimeSeconds: Long,
    val timestampEpochMs: Long,
)

@Serializable
data class ServerInfoResponse(
    val name: String,
    val version: String,
    val deviceName: String,
    val port: Int,
    val uptimeSeconds: Long,
    val initialized: Boolean,
)

@Serializable
data class ApiErrorBody(
    val code: String,
    val message: String,
)

@Serializable
data class ApiErrorResponse(
    val error: ApiErrorBody,
)

@Serializable
data class SetupInitializeRequest(
    val familyName: String,
    val displayName: String,
    val email: String,
    val password: String,
    val timezone: String = "UTC",
    val deviceName: String = "Owner Browser",
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
    val deviceName: String = "Web Browser",
)

@Serializable
data class PairingClaimRequest(
    val code: String,
    val email: String,
    val password: String,
    val deviceName: String = "Paired Browser",
)

@Serializable
data class PairingCodeCreateRequest(
    val displayOnly: Boolean = false,
)

@Serializable
data class PairingCodeResponse(
    val code: String,
    val expiresAtEpochMs: Long,
    val expiresInSeconds: Long,
    val displayOnly: Boolean = false,
)

@Serializable
data class RenameDeviceRequest(
    val name: String,
)

@Serializable
data class FamilyDto(
    val id: String,
    val name: String,
    val timezone: String,
)

@Serializable
data class MemberDto(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val isActive: Boolean = true,
)

@Serializable
data class DeviceDto(
    val id: String,
    val name: String,
    val memberId: String,
    val userAgent: String,
    val createdAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val isCurrent: Boolean = false,
    val displayOnly: Boolean = false,
)

@Serializable
data class AuthSessionResponse(
    val family: FamilyDto,
    val member: MemberDto,
    val device: DeviceDto,
    val csrfToken: String,
    val displayOnly: Boolean = false,
)

@Serializable
data class DevicesListResponse(
    val devices: List<DeviceDto>,
)

@Serializable
data class RevokeAllResponse(
    val revokedSessions: Int,
)

@Serializable
data class OkResponse(
    val ok: Boolean = true,
)

@Serializable
data class UpdateFamilyRequest(
    val name: String? = null,
    val timezone: String? = null,
)

@Serializable
data class MembersListResponse(
    val members: List<MemberDto>,
)

@Serializable
data class UpdateMemberRequest(
    val displayName: String? = null,
    val role: String? = null,
    val isActive: Boolean? = null,
)

@Serializable
data class CreateInvitationRequest(
    val email: String,
    val displayName: String,
    val role: String = "MEMBER",
    val expiresInHours: Int = 72,
)

@Serializable
data class InvitationDto(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val claimedAtEpochMs: Long? = null,
)

@Serializable
data class CreateInvitationResponse(
    val invitation: InvitationDto,
    val inviteCode: String,
)

@Serializable
data class InvitationsListResponse(
    val invitations: List<InvitationDto>,
)

@Serializable
data class ClaimInvitationRequest(
    val inviteCode: String,
    val password: String,
    val displayName: String? = null,
    val deviceName: String = "Member Browser",
)

@Serializable
data class CreateCalendarRequest(
    val name: String,
    val description: String = "",
    val color: String = "#3b82f6",
    val timezone: String? = null,
)

@Serializable
data class UpdateCalendarRequest(
    val name: String? = null,
    val description: String? = null,
    val color: String? = null,
    val timezone: String? = null,
    val isArchived: Boolean? = null,
)

@Serializable
data class CalendarDto(
    val id: String,
    val name: String,
    val description: String,
    val color: String,
    val timezone: String,
    val ownerMemberId: String,
    val isArchived: Boolean,
    val permissions: List<String>,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class CalendarsListResponse(
    val calendars: List<CalendarDto>,
)

@Serializable
data class UpsertCalendarShareRequest(
    val permissions: List<String>,
)

@Serializable
data class CalendarShareDto(
    val calendarId: String,
    val memberId: String,
    val memberDisplayName: String,
    val memberEmail: String,
    val memberRole: String,
    val permissions: List<String>,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class CalendarSharesListResponse(
    val shares: List<CalendarShareDto>,
)

@Serializable
data class CreateEventRequest(
    val title: String,
    val description: String = "",
    val location: String = "",
    val startAtEpochMs: Long,
    val endAtEpochMs: Long,
    val allDay: Boolean = false,
    val timezone: String? = null,
    val colorOverride: String? = null,
    val recurrenceRule: String? = null,
    val attendeeMemberIds: List<String> = emptyList(),
    val reminderMinutes: List<Int> = emptyList(),
)

@Serializable
data class UpdateEventRequest(
    val expectedVersion: Int,
    val title: String? = null,
    val description: String? = null,
    val location: String? = null,
    val startAtEpochMs: Long? = null,
    val endAtEpochMs: Long? = null,
    val allDay: Boolean? = null,
    val timezone: String? = null,
    val colorOverride: String? = null,
    val recurrenceRule: String? = null,
    val attendeeMemberIds: List<String>? = null,
    val reminderMinutes: List<Int>? = null,
    val scope: String = "SERIES",
    val occurrenceStartEpochMs: Long? = null,
)

@Serializable
data class EventDto(
    val id: String,
    val calendarId: String,
    val title: String,
    val description: String,
    val location: String,
    val startAtEpochMs: Long,
    val endAtEpochMs: Long,
    val occurrenceStartEpochMs: Long,
    val occurrenceEndEpochMs: Long,
    val isRecurringInstance: Boolean = false,
    val allDay: Boolean,
    val timezone: String,
    val colorOverride: String? = null,
    val recurrenceRule: String? = null,
    val attendeeMemberIds: List<String> = emptyList(),
    val reminderMinutes: List<Int> = emptyList(),
    val sourceType: String = "NATIVE",
    val creatorMemberId: String,
    val lastEditorMemberId: String,
    val version: Int,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class EventsListResponse(
    val events: List<EventDto>,
)

@Serializable
data class AuditLogDto(
    val id: String,
    val actorMemberId: String?,
    val action: String,
    val details: String,
    val createdAtEpochMs: Long,
)

@Serializable
data class AuditLogsListResponse(
    val logs: List<AuditLogDto>,
)

@Serializable
data class CreateExternalCalendarRequest(
    val name: String,
    val feedUrl: String,
    val color: String = "#10b981",
    val targetCalendarId: String? = null,
    val syncIntervalMinutes: Int = 30,
    val allowInsecureHttp: Boolean = false,
)

@Serializable
data class UpdateExternalCalendarRequest(
    val name: String? = null,
    val feedUrl: String? = null,
    val color: String? = null,
    val targetCalendarId: String? = null,
    val syncIntervalMinutes: Int? = null,
    val allowInsecureHttp: Boolean? = null,
)

@Serializable
data class ExternalCalendarDto(
    val id: String,
    val name: String,
    val configured: Boolean = true,
    val color: String,
    val targetCalendarId: String? = null,
    val syncIntervalMinutes: Int,
    val allowInsecureHttp: Boolean,
    val lastSyncAtEpochMs: Long? = null,
    val lastSyncStatus: String,
    val lastError: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class ExternalCalendarsListResponse(
    val feeds: List<ExternalCalendarDto>,
)

@Serializable
data class SyncRunDto(
    val id: String,
    val feedId: String,
    val startedAtEpochMs: Long,
    val finishedAtEpochMs: Long,
    val status: String,
    val eventsUpserted: Int,
    val eventsRemoved: Int,
    val errorMessage: String? = null,
)

@Serializable
data class ExternalCalendarStatusResponse(
    val feed: ExternalCalendarDto,
    val recentRuns: List<SyncRunDto>,
)

// --- Milestone 7: Backup & Restore (no secrets exported) ---

@Serializable
data class BackupFamilyDto(
    val name: String,
    val timezone: String,
)

@Serializable
data class BackupCalendarDto(
    val id: String,
    val name: String,
    val description: String = "",
    val color: String,
    val timezone: String = "UTC",
)

@Serializable
data class BackupEventDto(
    val id: String,
    val calendarId: String,
    val title: String,
    val description: String = "",
    val location: String = "",
    val startAtEpochMs: Long,
    val endAtEpochMs: Long,
    val allDay: Boolean = false,
    val timezone: String = "UTC",
    val recurrenceRule: String? = null,
)

@Serializable
data class BackupTaskDto(
    val id: String,
    val title: String,
    val completed: Boolean = false,
    val dueDate: String? = null,
    val assignedMemberId: String? = null,
)

@Serializable
data class BackupNoteDto(
    val id: String,
    val title: String,
    val content: String,
    val pinned: Boolean = false,
    val color: String = "#1e293b",
)

@Serializable
data class BackupExternalCalendarMetaDto(
    val name: String,
    val color: String,
    val syncIntervalMinutes: Int,
    val allowInsecureHttp: Boolean,
    val urlRedacted: Boolean = true,
)

@Serializable
data class BackupPayloadDto(
    val schemaVersion: Int = 1,
    val exportedAtEpochMs: Long,
    val family: BackupFamilyDto,
    val calendars: List<BackupCalendarDto> = emptyList(),
    val events: List<BackupEventDto> = emptyList(),
    val tasks: List<BackupTaskDto> = emptyList(),
    val notes: List<BackupNoteDto> = emptyList(),
    val settings: AppSettingsDto? = null,
    val externalCalendarsMeta: List<BackupExternalCalendarMetaDto> = emptyList(),
    val secretsExcludedNote: String = "Password hashes, active sessions, pairing codes, invitations, and private iCal URLs are intentionally excluded from backups.",
)

@Serializable
data class BackupRestoreResultDto(
    val calendarsRestored: Int,
    val eventsRestored: Int,
    val tasksRestored: Int,
    val notesRestored: Int,
    val settingsRestored: Boolean,
    val secretsNotRestoredNote: String = "Credentials, sessions, and private iCal feed URLs are not included in backups and must be reconfigured if restoring onto a fresh device.",
)

@Serializable
data class TaskDto(
    val id: String,
    val title: String,
    val completed: Boolean = false,
    val dueDate: String? = null,
    val assignedMemberId: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class TasksListResponse(
    val tasks: List<TaskDto>,
)

@Serializable
data class CreateTaskRequest(
    val title: String,
    val dueDate: String? = null,
    val assignedMemberId: String? = null,
)

@Serializable
data class UpdateTaskRequest(
    val title: String? = null,
    val completed: Boolean? = null,
    val dueDate: String? = null,
    val assignedMemberId: String? = null,
)

@Serializable
data class NoteDto(
    val id: String,
    val title: String,
    val content: String = "",
    val pinned: Boolean = false,
    val color: String = "#1e293b",
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Serializable
data class NotesListResponse(
    val notes: List<NoteDto>,
)

@Serializable
data class CreateNoteRequest(
    val title: String,
    val content: String = "",
    val pinned: Boolean? = null,
    val color: String? = null,
)

@Serializable
data class UpdateNoteRequest(
    val title: String? = null,
    val content: String? = null,
    val pinned: Boolean? = null,
    val color: String? = null,
)

@Serializable
data class AppSettingsDto(
    val theme: String = "DARK",
    val clockFormat: String = "12H",
    val weatherEnabled: Boolean = false,
    val weatherLocationName: String = "",
    val weatherLatitude: Double? = null,
    val weatherLongitude: Double? = null,
    val weatherUnit: String = "C",
    val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class UpdateAppSettingsRequest(
    val theme: String? = null,
    val clockFormat: String? = null,
    val weatherEnabled: Boolean? = null,
    val weatherLocationName: String? = null,
    val weatherLatitude: Double? = null,
    val weatherLongitude: Double? = null,
    val weatherUnit: String? = null,
)

@Serializable
data class WeatherDto(
    val status: String,
    val locationName: String = "",
    val temperature: Double? = null,
    val unit: String = "C",
    val weatherCode: Int? = null,
    val condition: String? = null,
    val fetchedAtEpochMs: Long? = null,
    val message: String? = null,
)
