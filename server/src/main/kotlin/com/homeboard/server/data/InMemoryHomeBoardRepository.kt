package com.homeboard.server.data

class InMemoryHomeBoardRepository : HomeBoardRepository {
    private val lock = Any()
    private var family: FamilyRecord? = null
    private val members = LinkedHashMap<String, MemberRecord>()
    private val credentials = LinkedHashMap<String, PasswordCredentialRecord>()
    private val devices = LinkedHashMap<String, BrowserDeviceRecord>()
    private val sessions = LinkedHashMap<String, SessionRecord>()
    private val pairingCodes = LinkedHashMap<String, PairingCodeRecord>()
    private val auditLogs = mutableListOf<AuditLogRecord>()

    override fun getFamily(): FamilyRecord? = synchronized(lock) { family }

    override fun createInitialFamilyAndOwner(
        family: FamilyRecord,
        owner: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean = synchronized(lock) {
        if (this.family != null) return false
        this.family = family
        members[owner.id] = owner
        credentials[owner.id] = credential
        true
    }

    override fun findMemberById(memberId: String): MemberRecord? = synchronized(lock) {
        members[memberId]
    }

    override fun findMemberByEmail(email: String): MemberRecord? = synchronized(lock) {
        val normalized = email.trim().lowercase()
        members.values.firstOrNull { it.email.lowercase() == normalized }
    }

    override fun getPasswordCredential(memberId: String): PasswordCredentialRecord? = synchronized(lock) {
        credentials[memberId]
    }

    override fun createPairingCode(code: PairingCodeRecord) = synchronized(lock) {
        pairingCodes[code.id] = code
    }

    override fun consumePairingCode(
        codeHash: String,
        nowEpochMs: Long,
        deviceId: String,
    ): PairingCodeRecord? = synchronized(lock) {
        val match = pairingCodes.values.firstOrNull {
            it.codeHash == codeHash &&
                it.consumedAtEpochMs == null &&
                it.expiresAtEpochMs > nowEpochMs
        } ?: return null
        val consumed = match.copy(
            consumedAtEpochMs = nowEpochMs,
            consumedByDeviceId = deviceId,
        )
        pairingCodes[consumed.id] = consumed
        consumed
    }

    override fun createDevice(device: BrowserDeviceRecord) = synchronized(lock) {
        devices[device.id] = device
    }

    override fun findDeviceById(deviceId: String): BrowserDeviceRecord? = synchronized(lock) {
        devices[deviceId]
    }

    override fun listDevices(familyId: String): List<BrowserDeviceRecord> = synchronized(lock) {
        devices.values
            .filter { it.familyId == familyId && it.revokedAtEpochMs == null }
            .sortedByDescending { it.lastSeenAtEpochMs }
    }

    override fun renameDevice(
        deviceId: String,
        newName: String,
        nowEpochMs: Long,
    ): BrowserDeviceRecord? = synchronized(lock) {
        val existing = devices[deviceId] ?: return null
        if (existing.revokedAtEpochMs != null) return null
        val updated = existing.copy(name = newName, lastSeenAtEpochMs = nowEpochMs)
        devices[deviceId] = updated
        updated
    }

    override fun touchDevice(deviceId: String, nowEpochMs: Long) = synchronized(lock) {
        val existing = devices[deviceId] ?: return
        devices[deviceId] = existing.copy(lastSeenAtEpochMs = nowEpochMs)
    }

    override fun revokeDevice(deviceId: String, nowEpochMs: Long): Boolean = synchronized(lock) {
        val existing = devices[deviceId] ?: return false
        if (existing.revokedAtEpochMs != null) return false
        devices[deviceId] = existing.copy(revokedAtEpochMs = nowEpochMs)
        sessions.entries.forEach { (id, session) ->
            if (session.deviceId == deviceId && session.revokedAtEpochMs == null) {
                sessions[id] = session.copy(revokedAtEpochMs = nowEpochMs)
            }
        }
        true
    }

    override fun createSession(session: SessionRecord) = synchronized(lock) {
        sessions[session.id] = session
    }

    override fun findActiveSessionByTokenHash(
        tokenHash: String,
        nowEpochMs: Long,
    ): SessionRecord? = synchronized(lock) {
        sessions.values.firstOrNull {
            it.tokenHash == tokenHash &&
                it.revokedAtEpochMs == null &&
                it.expiresAtEpochMs > nowEpochMs
        }
    }

    override fun revokeSessionById(sessionId: String, nowEpochMs: Long) = synchronized(lock) {
        val existing = sessions[sessionId] ?: return
        if (existing.revokedAtEpochMs == null) {
            sessions[sessionId] = existing.copy(revokedAtEpochMs = nowEpochMs)
        }
    }

    override fun revokeAllSessions(familyId: String, nowEpochMs: Long): Int = synchronized(lock) {
        val familyMemberIds = members.values
            .filter { it.familyId == familyId }
            .map { it.id }
            .toSet()
        var count = 0
        sessions.entries.forEach { (id, session) ->
            if (session.memberId in familyMemberIds && session.revokedAtEpochMs == null) {
                sessions[id] = session.copy(revokedAtEpochMs = nowEpochMs)
                count++
            }
        }
        devices.entries.forEach { (id, device) ->
            if (device.familyId == familyId && device.revokedAtEpochMs == null) {
                devices[id] = device.copy(revokedAtEpochMs = nowEpochMs)
            }
        }
        count
    }

    override fun appendAuditLog(entry: AuditLogRecord) {
        synchronized(lock) {
            auditLogs.add(entry)
        }
    }
}
