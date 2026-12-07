package com.homeboard.server.service

import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.data.FamilyRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.MemberRecord
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.PairingCodeRecord
import com.homeboard.server.data.PasswordCredentialRecord
import com.homeboard.server.data.SessionRecord
import com.homeboard.server.security.CryptoUtils
import com.homeboard.server.security.RateLimiter
import java.util.UUID

sealed class ServiceResult<out T> {
    data class Ok<T>(val value: T) : ServiceResult<T>()
    data class Error(val httpStatus: Int, val code: String, val message: String) : ServiceResult<Nothing>()
}

data class AuthContext(
    val session: SessionRecord,
    val member: MemberRecord,
    val family: FamilyRecord,
    val device: BrowserDeviceRecord,
)

data class IssuedSession(
    val rawToken: String,
    val context: AuthContext,
)

data class GeneratedPairingCode(
    val code: String,
    val expiresAtEpochMs: Long,
    val expiresInSeconds: Long,
    val displayOnly: Boolean = false,
)

class AuthService(
    private val repository: HomeBoardRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val loginRateLimiter: RateLimiter = RateLimiter(clock = clock),
    private val pairingRateLimiter: RateLimiter = RateLimiter(clock = clock),
) {
    fun isInitialized(): Boolean = repository.getFamily() != null

    fun initializeSetup(
        familyName: String,
        ownerDisplayName: String,
        ownerEmail: String,
        password: String,
        timezone: String = "UTC",
        deviceName: String = "Initial Browser",
        userAgent: String = "",
    ): ServiceResult<IssuedSession> {
        val cleanFamily = familyName.trim()
        val cleanName = ownerDisplayName.trim()
        val cleanEmail = ownerEmail.trim().lowercase()
        if (cleanFamily.isEmpty() || cleanFamily.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Family name must be between 1 and 80 characters.")
        }
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Display name must be between 1 and 80 characters.")
        }
        if (!cleanEmail.contains('@') || cleanEmail.length < 5 || cleanEmail.length > 120) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Enter a valid email address.")
        }
        if (password.length < 8) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Password must be at least 8 characters long.")
        }

        val now = clock()
        val family = FamilyRecord(
            id = UUID.randomUUID().toString(),
            name = cleanFamily,
            timezone = timezone.ifBlank { "UTC" },
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        val owner = MemberRecord(
            id = UUID.randomUUID().toString(),
            familyId = family.id,
            email = cleanEmail,
            displayName = cleanName,
            role = MemberRole.OWNER,
            isActive = true,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        val credential = PasswordCredentialRecord(
            memberId = owner.id,
            passwordHash = CryptoUtils.hashPassword(password),
            updatedAtEpochMs = now,
        )

        val created = repository.createInitialFamilyAndOwner(family, owner, credential)
        if (!created) {
            return ServiceResult.Error(409, "ALREADY_INITIALIZED", "HomeBoard has already been initialized.")
        }

        val issued = issueSessionForMember(
            family = family,
            member = owner,
            deviceName = deviceName.ifBlank { "Owner Browser" },
            userAgent = userAgent,
            now = now,
        )
        audit(family.id, owner.id, "setup.initialized", "Initial family and owner created", now)
        return ServiceResult.Ok(issued)
    }

    fun generatePairingCode(
        createdByMemberId: String? = null,
        displayOnly: Boolean = false,
    ): ServiceResult<GeneratedPairingCode> {
        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "Complete first-run setup before generating pairing codes.")

        val now = clock()
        val rawCode = CryptoUtils.generatePairingCode()
        val expiresAt = now + PAIRING_CODE_TTL_MS
        val record = PairingCodeRecord(
            id = UUID.randomUUID().toString(),
            familyId = family.id,
            codeHash = CryptoUtils.sha256Hex(rawCode),
            createdByMemberId = createdByMemberId,
            createdAtEpochMs = now,
            expiresAtEpochMs = expiresAt,
            displayOnly = displayOnly,
        )
        repository.createPairingCode(record)
        audit(
            family.id,
            createdByMemberId,
            "pairing.code_generated",
            if (displayOnly) "Single-use read-only display pairing code generated" else "Single-use pairing code generated",
            now,
        )
        return ServiceResult.Ok(
            GeneratedPairingCode(
                code = rawCode,
                expiresAtEpochMs = expiresAt,
                expiresInSeconds = PAIRING_CODE_TTL_MS / 1000L,
                displayOnly = displayOnly,
            ),
        )
    }

    fun claimPairingCode(
        clientKey: String,
        code: String,
        email: String,
        password: String,
        deviceName: String,
        userAgent: String = "",
    ): ServiceResult<IssuedSession> {
        if (pairingRateLimiter.isBlocked(clientKey)) {
            val retry = pairingRateLimiter.retryAfterSeconds(clientKey)
            return ServiceResult.Error(
                429,
                "RATE_LIMITED",
                "Too many failed pairing attempts. Try again in $retry seconds.",
            )
        }

        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "HomeBoard is not initialized yet.")

        val cleanCode = code.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            pairingRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(400, "INVALID_PAIRING_CODE", "Pairing code must be a 6-digit number.")
        }

        val member = repository.findMemberByEmail(email)
        val credential = member?.let { repository.getPasswordCredential(it.id) }
        if (member == null || !member.isActive || credential == null || !CryptoUtils.verifyPassword(password, credential.passwordHash)) {
            pairingRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(401, "INVALID_CREDENTIALS", "Invalid email or password.")
        }

        val now = clock()
        val deviceId = UUID.randomUUID().toString()
        val consumed = repository.consumePairingCode(
            codeHash = CryptoUtils.sha256Hex(cleanCode),
            nowEpochMs = now,
            deviceId = deviceId,
        )
        if (consumed == null) {
            pairingRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(400, "INVALID_OR_EXPIRED_CODE", "Pairing code is invalid, expired, or already used.")
        }

        pairingRateLimiter.recordSuccess(clientKey)
        val issued = issueSessionForMember(
            family = family,
            member = member,
            deviceName = deviceName.trim().ifBlank { if (consumed.displayOnly) "Wall Display" else "Paired Browser" }.take(80),
            userAgent = userAgent,
            now = now,
            presetDeviceId = deviceId,
            displayOnly = consumed.displayOnly,
        )
        audit(family.id, member.id, "pairing.claimed", "Paired browser device ${issued.context.device.name}", now)
        return ServiceResult.Ok(issued)
    }

    fun login(
        clientKey: String,
        email: String,
        password: String,
        deviceName: String,
        userAgent: String = "",
    ): ServiceResult<IssuedSession> {
        if (loginRateLimiter.isBlocked(clientKey)) {
            val retry = loginRateLimiter.retryAfterSeconds(clientKey)
            return ServiceResult.Error(
                429,
                "RATE_LIMITED",
                "Too many failed sign-in attempts. Try again in $retry seconds.",
            )
        }

        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "HomeBoard is not initialized yet.")

        val member = repository.findMemberByEmail(email)
        val credential = member?.let { repository.getPasswordCredential(it.id) }
        if (member == null || !member.isActive || credential == null || !CryptoUtils.verifyPassword(password, credential.passwordHash)) {
            loginRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(401, "INVALID_CREDENTIALS", "Invalid email or password.")
        }

        loginRateLimiter.recordSuccess(clientKey)
        val now = clock()
        val issued = issueSessionForMember(
            family = family,
            member = member,
            deviceName = deviceName.trim().ifBlank { "Web Browser" }.take(80),
            userAgent = userAgent,
            now = now,
        )
        audit(family.id, member.id, "auth.login", "Signed in from ${issued.context.device.name}", now)
        return ServiceResult.Ok(issued)
    }

    fun authenticateSession(rawToken: String?): AuthContext? {
        if (rawToken.isNullOrBlank()) return null
        val now = clock()
        val session = repository.findActiveSessionByTokenHash(CryptoUtils.sha256Hex(rawToken), now) ?: return null
        val member = repository.findMemberById(session.memberId) ?: return null
        if (!member.isActive) return null
        val family = repository.getFamily() ?: return null
        val device = repository.findDeviceById(session.deviceId) ?: return null
        if (device.revokedAtEpochMs != null) return null
        repository.touchDevice(device.id, now)
        return AuthContext(session = session, member = member, family = family, device = device)
    }

    fun logout(context: AuthContext) {
        val now = clock()
        repository.revokeSessionById(context.session.id, now)
        audit(context.family.id, context.member.id, "auth.logout", "Signed out device ${context.device.name}", now)
    }

    fun listDevices(): List<BrowserDeviceRecord> {
        val family = repository.getFamily() ?: return emptyList()
        return repository.listDevices(family.id)
    }

    fun renameDevice(context: AuthContext, deviceId: String, newName: String): ServiceResult<BrowserDeviceRecord> {
        val cleanName = newName.trim()
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Device name must be between 1 and 80 characters.")
        }
        val target = repository.findDeviceById(deviceId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Device not found.")
        val canManage = context.member.role == MemberRole.OWNER ||
            context.member.role == MemberRole.ADMIN ||
            target.memberId == context.member.id
        if (!canManage) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to rename this device.")
        }
        val updated = repository.renameDevice(deviceId, cleanName, clock())
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Device not found or already revoked.")
        audit(context.family.id, context.member.id, "device.renamed", "Renamed device $deviceId to $cleanName", clock())
        return ServiceResult.Ok(updated)
    }

    fun revokeDevice(context: AuthContext?, deviceId: String): ServiceResult<Unit> {
        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "HomeBoard is not initialized.")
        val target = repository.findDeviceById(deviceId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Device not found.")
        if (context != null) {
            val canManage = context.member.role == MemberRole.OWNER ||
                context.member.role == MemberRole.ADMIN ||
                target.memberId == context.member.id
            if (!canManage) {
                return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to revoke this device.")
            }
        }
        val now = clock()
        val revoked = repository.revokeDevice(deviceId, now)
        if (!revoked) {
            return ServiceResult.Error(404, "NOT_FOUND", "Device not found or already revoked.")
        }
        audit(family.id, context?.member?.id, "device.revoked", "Revoked device ${target.name}", now)
        return ServiceResult.Ok(Unit)
    }

    fun revokeAllSessions(context: AuthContext?): ServiceResult<Int> {
        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "HomeBoard is not initialized.")
        if (context != null && context.member.role != MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only the family owner can revoke all sessions.")
        }
        val now = clock()
        val count = repository.revokeAllSessions(family.id, now)
        audit(family.id, context?.member?.id, "sessions.revoked_all", "Revoked $count active sessions", now)
        return ServiceResult.Ok(count)
    }

    internal fun issueSessionForMember(
        family: FamilyRecord,
        member: MemberRecord,
        deviceName: String,
        userAgent: String,
        now: Long,
        presetDeviceId: String? = null,
        displayOnly: Boolean = false,
    ): IssuedSession {
        val device = BrowserDeviceRecord(
            id = presetDeviceId ?: UUID.randomUUID().toString(),
            familyId = family.id,
            memberId = member.id,
            name = deviceName,
            userAgent = userAgent.take(200),
            createdAtEpochMs = now,
            lastSeenAtEpochMs = now,
            displayOnly = displayOnly,
        )
        repository.createDevice(device)

        val rawToken = CryptoUtils.generateSessionToken()
        val ttl = if (displayOnly) DISPLAY_SESSION_TTL_MS else SESSION_TTL_MS
        val session = SessionRecord(
            id = UUID.randomUUID().toString(),
            tokenHash = CryptoUtils.sha256Hex(rawToken),
            csrfToken = CryptoUtils.generateCsrfToken(),
            memberId = member.id,
            deviceId = device.id,
            createdAtEpochMs = now,
            expiresAtEpochMs = now + ttl,
            displayOnly = displayOnly,
        )
        repository.createSession(session)

        return IssuedSession(
            rawToken = rawToken,
            context = AuthContext(
                session = session,
                member = member,
                family = family,
                device = device,
            ),
        )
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
        const val PAIRING_CODE_TTL_MS = 3 * 60 * 1000L // 3 minutes
        const val SESSION_TTL_MS = 30L * 24 * 60 * 60 * 1000L // 30 days
        const val DISPLAY_SESSION_TTL_MS = 365L * 24 * 60 * 60 * 1000L // 1 year for wall displays
    }
}
