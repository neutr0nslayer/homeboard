package com.homeboard.server.data

interface HomeBoardRepository {
    fun getFamily(): FamilyRecord?
    fun createInitialFamilyAndOwner(
        family: FamilyRecord,
        owner: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean

    fun findMemberById(memberId: String): MemberRecord?
    fun findMemberByEmail(email: String): MemberRecord?
    fun getPasswordCredential(memberId: String): PasswordCredentialRecord?

    fun createPairingCode(code: PairingCodeRecord)
    fun consumePairingCode(codeHash: String, nowEpochMs: Long, deviceId: String): PairingCodeRecord?

    fun createDevice(device: BrowserDeviceRecord)
    fun findDeviceById(deviceId: String): BrowserDeviceRecord?
    fun listDevices(familyId: String): List<BrowserDeviceRecord>
    fun renameDevice(deviceId: String, newName: String, nowEpochMs: Long): BrowserDeviceRecord?
    fun touchDevice(deviceId: String, nowEpochMs: Long)
    fun revokeDevice(deviceId: String, nowEpochMs: Long): Boolean

    fun createSession(session: SessionRecord)
    fun findActiveSessionByTokenHash(tokenHash: String, nowEpochMs: Long): SessionRecord?
    fun revokeSessionById(sessionId: String, nowEpochMs: Long)
    fun revokeAllSessions(familyId: String, nowEpochMs: Long): Int

    fun appendAuditLog(entry: AuditLogRecord)
}
