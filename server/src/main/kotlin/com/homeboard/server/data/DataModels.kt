package com.homeboard.server.data

enum class MemberRole {
    OWNER,
    ADMIN,
    MEMBER,
    VIEWER,
}

enum class CalendarPermission {
    READ,
    CREATE,
    EDIT_OWN,
    EDIT_ALL,
    DELETE_OWN,
    DELETE_ALL,
    MANAGE_SHARING,
}

data class FamilyRecord(
    val id: String,
    val name: String,
    val timezone: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class MemberRecord(
    val id: String,
    val familyId: String,
    val email: String,
    val displayName: String,
    val role: MemberRole,
    val isActive: Boolean,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class PasswordCredentialRecord(
    val memberId: String,
    val passwordHash: String,
    val updatedAtEpochMs: Long,
)

data class BrowserDeviceRecord(
    val id: String,
    val familyId: String,
    val memberId: String,
    val name: String,
    val userAgent: String,
    val createdAtEpochMs: Long,
    val lastSeenAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null,
    val displayOnly: Boolean = false,
)

data class SessionRecord(
    val id: String,
    val tokenHash: String,
    val csrfToken: String,
    val memberId: String,
    val deviceId: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val revokedAtEpochMs: Long? = null,
    val displayOnly: Boolean = false,
)

data class PairingCodeRecord(
    val id: String,
    val familyId: String,
    val codeHash: String,
    val createdByMemberId: String?,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val consumedAtEpochMs: Long? = null,
    val consumedByDeviceId: String? = null,
    val displayOnly: Boolean = false,
)

data class AuditLogRecord(
    val id: String,
    val familyId: String,
    val actorMemberId: String?,
    val action: String,
    val details: String,
    val createdAtEpochMs: Long,
)

data class InvitationRecord(
    val id: String,
    val familyId: String,
    val email: String,
    val displayName: String,
    val role: MemberRole,
    val tokenHash: String,
    val createdByMemberId: String?,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
    val claimedAtEpochMs: Long? = null,
    val claimedByMemberId: String? = null,
)

data class CalendarRecord(
    val id: String,
    val familyId: String,
    val name: String,
    val description: String,
    val color: String,
    val timezone: String,
    val ownerMemberId: String,
    val isArchived: Boolean = false,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class CalendarShareRecord(
    val calendarId: String,
    val memberId: String,
    val permissions: Set<CalendarPermission>,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class EventRecord(
    val id: String,
    val calendarId: String,
    val title: String,
    val description: String = "",
    val location: String = "",
    val startAtEpochMs: Long,
    val endAtEpochMs: Long,
    val allDay: Boolean = false,
    val timezone: String = "UTC",
    val colorOverride: String? = null,
    val recurrenceRule: String? = null,
    val excludedOccurrenceStarts: List<Long> = emptyList(),
    val attendeeMemberIds: List<String> = emptyList(),
    val reminderMinutes: List<Int> = emptyList(),
    val sourceType: String = "NATIVE",
    val creatorMemberId: String,
    val lastEditorMemberId: String,
    val version: Int = 1,
    val isDeleted: Boolean = false,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class ExternalCalendarRecord(
    val id: String,
    val familyId: String,
    val name: String,
    val encryptedUrl: String,
    val color: String,
    val targetCalendarId: String? = null,
    val syncIntervalMinutes: Int = 30,
    val allowInsecureHttp: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
    val lastSyncAtEpochMs: Long? = null,
    val lastSyncStatus: String = "NEVER",
    val lastError: String? = null,
    val createdByMemberId: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class ExternalCalendarEventRecord(
    val id: String,
    val feedId: String,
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
    val isTombstoned: Boolean = false,
    val updatedAtEpochMs: Long,
)

data class SyncRunRecord(
    val id: String,
    val feedId: String,
    val startedAtEpochMs: Long,
    val finishedAtEpochMs: Long,
    val status: String,
    val eventsUpserted: Int = 0,
    val eventsRemoved: Int = 0,
    val errorMessage: String? = null,
)

data class TaskRecord(
    val id: String,
    val familyId: String,
    val title: String,
    val completed: Boolean = false,
    val dueDate: String? = null,
    val assignedMemberId: String? = null,
    val createdByMemberId: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class NoteRecord(
    val id: String,
    val familyId: String,
    val title: String,
    val content: String = "",
    val pinned: Boolean = false,
    val color: String = "#1e293b",
    val createdByMemberId: String?,
    val updatedByMemberId: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

data class AppSettingsRecord(
    val familyId: String,
    val theme: String = "DARK",
    val clockFormat: String = "12H",
    val weatherEnabled: Boolean = false,
    val weatherLocationName: String = "",
    val weatherLatitude: Double? = null,
    val weatherLongitude: Double? = null,
    val weatherUnit: String = "C",
    val updatedAtEpochMs: Long,
)
