package com.homeboard.server.data

interface HomeBoardRepository {
    fun getFamily(): FamilyRecord?
    fun updateFamily(familyId: String, name: String, timezone: String, nowEpochMs: Long): FamilyRecord?
    fun createInitialFamilyAndOwner(
        family: FamilyRecord,
        owner: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean

    fun findMemberById(memberId: String): MemberRecord?
    fun findMemberByEmail(email: String): MemberRecord?
    fun listMembers(familyId: String): List<MemberRecord>
    fun createMemberWithCredential(member: MemberRecord, credential: PasswordCredentialRecord): Boolean
    fun updateMember(
        memberId: String,
        displayName: String,
        role: MemberRole,
        isActive: Boolean,
        nowEpochMs: Long,
    ): MemberRecord?
    fun deleteMember(memberId: String, nowEpochMs: Long): Boolean
    fun getPasswordCredential(memberId: String): PasswordCredentialRecord?

    fun createPairingCode(code: PairingCodeRecord)
    fun consumePairingCode(codeHash: String, nowEpochMs: Long, deviceId: String): PairingCodeRecord?

    fun createInvitation(invitation: InvitationRecord)
    fun listInvitations(familyId: String): List<InvitationRecord>
    fun findActiveInvitationByTokenHash(tokenHash: String, nowEpochMs: Long): InvitationRecord?
    fun markInvitationClaimed(invitationId: String, nowEpochMs: Long, claimedByMemberId: String): Boolean

    fun createCalendar(calendar: CalendarRecord)
    fun findCalendarById(calendarId: String): CalendarRecord?
    fun listCalendars(familyId: String): List<CalendarRecord>
    fun updateCalendar(
        calendarId: String,
        name: String,
        description: String,
        color: String,
        timezone: String,
        isArchived: Boolean,
        nowEpochMs: Long,
    ): CalendarRecord?
    fun deleteCalendar(calendarId: String): Boolean

    fun listCalendarShares(calendarId: String): List<CalendarShareRecord>
    fun listSharesForMember(memberId: String): List<CalendarShareRecord>
    fun findCalendarShare(calendarId: String, memberId: String): CalendarShareRecord?
    fun upsertCalendarShare(share: CalendarShareRecord): CalendarShareRecord
    fun deleteCalendarShare(calendarId: String, memberId: String): Boolean

    fun createEvent(event: EventRecord)
    fun findEventById(eventId: String): EventRecord?
    fun listEventsForCalendars(calendarIds: Set<String>): List<EventRecord>
    fun updateEventWithVersion(event: EventRecord, expectedVersion: Int): EventRecord?
    fun softDeleteEvent(eventId: String, editorMemberId: String, nowEpochMs: Long): Boolean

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
    fun listAuditLogs(familyId: String, limit: Int = 50): List<AuditLogRecord>
}
