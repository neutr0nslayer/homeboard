package com.homeboard.server.data

enum class MemberRole {
    OWNER,
    ADMIN,
    MEMBER,
    VIEWER,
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
)

data class AuditLogRecord(
    val id: String,
    val familyId: String,
    val actorMemberId: String?,
    val action: String,
    val details: String,
    val createdAtEpochMs: Long,
)
