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
data class PairingCodeResponse(
    val code: String,
    val expiresAtEpochMs: Long,
    val expiresInSeconds: Long,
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
)

@Serializable
data class AuthSessionResponse(
    val family: FamilyDto,
    val member: MemberDto,
    val device: DeviceDto,
    val csrfToken: String,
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
