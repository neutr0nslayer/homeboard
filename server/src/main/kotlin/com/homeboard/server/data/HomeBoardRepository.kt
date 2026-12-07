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

    fun createExternalCalendar(feed: ExternalCalendarRecord)
    fun findExternalCalendarById(feedId: String): ExternalCalendarRecord?
    fun listExternalCalendars(familyId: String): List<ExternalCalendarRecord>
    fun updateExternalCalendar(feed: ExternalCalendarRecord): ExternalCalendarRecord?
    fun deleteExternalCalendar(feedId: String): Boolean

    fun listExternalCalendarEvents(feedIds: Set<String>): List<ExternalCalendarEventRecord>
    fun listAllExternalCalendarEventsForFeed(feedId: String): List<ExternalCalendarEventRecord>
    fun upsertExternalCalendarEvent(event: ExternalCalendarEventRecord)
    fun tombstoneMissingExternalEvents(feedId: String, activeKeys: Set<Pair<String, String>>, nowEpochMs: Long): Int

    fun recordSyncRun(run: SyncRunRecord)
    fun listSyncRuns(feedId: String, limit: Int = 20): List<SyncRunRecord>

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

    fun listTasks(familyId: String): List<TaskRecord>
    fun findTaskById(taskId: String): TaskRecord?
    fun createTask(task: TaskRecord)
    fun updateTask(task: TaskRecord): TaskRecord?
    fun deleteTask(taskId: String): Boolean

    fun listNotes(familyId: String): List<NoteRecord>
    fun findNoteById(noteId: String): NoteRecord?
    fun createNote(note: NoteRecord)
    fun updateNote(note: NoteRecord): NoteRecord?
    fun deleteNote(noteId: String): Boolean

    fun getAppSettings(familyId: String): AppSettingsRecord?
    fun upsertAppSettings(settings: AppSettingsRecord): AppSettingsRecord
}
