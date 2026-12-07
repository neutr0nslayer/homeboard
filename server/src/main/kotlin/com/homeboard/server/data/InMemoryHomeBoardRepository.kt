package com.homeboard.server.data

class InMemoryHomeBoardRepository : HomeBoardRepository {
    private val lock = Any()
    private var family: FamilyRecord? = null
    private val members = LinkedHashMap<String, MemberRecord>()
    private val credentials = LinkedHashMap<String, PasswordCredentialRecord>()
    private val devices = LinkedHashMap<String, BrowserDeviceRecord>()
    private val sessions = LinkedHashMap<String, SessionRecord>()
    private val pairingCodes = LinkedHashMap<String, PairingCodeRecord>()
    private val invitations = LinkedHashMap<String, InvitationRecord>()
    private val calendars = LinkedHashMap<String, CalendarRecord>()
    private val calendarShares = LinkedHashMap<Pair<String, String>, CalendarShareRecord>()
    private val events = LinkedHashMap<String, EventRecord>()
    private val externalCalendars = LinkedHashMap<String, ExternalCalendarRecord>()
    private val externalEvents = LinkedHashMap<Triple<String, String, String>, ExternalCalendarEventRecord>()
    private val syncRuns = mutableListOf<SyncRunRecord>()
    private val auditLogs = mutableListOf<AuditLogRecord>()
    private val tasks = LinkedHashMap<String, TaskRecord>()
    private val notes = LinkedHashMap<String, NoteRecord>()
    private val appSettings = LinkedHashMap<String, AppSettingsRecord>()

    override fun getFamily(): FamilyRecord? = synchronized(lock) { family }

    override fun updateFamily(
        familyId: String,
        name: String,
        timezone: String,
        nowEpochMs: Long,
    ): FamilyRecord? = synchronized(lock) {
        val current = family ?: return null
        if (current.id != familyId) return null
        val updated = current.copy(name = name, timezone = timezone, updatedAtEpochMs = nowEpochMs)
        family = updated
        updated
    }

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

    override fun listMembers(familyId: String): List<MemberRecord> = synchronized(lock) {
        members.values
            .filter { it.familyId == familyId }
            .sortedBy { it.createdAtEpochMs }
    }

    override fun createMemberWithCredential(
        member: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean = synchronized(lock) {
        val normalized = member.email.trim().lowercase()
        if (members.values.any { it.email.lowercase() == normalized }) return false
        members[member.id] = member.copy(email = normalized)
        credentials[member.id] = credential
        true
    }

    override fun updateMember(
        memberId: String,
        displayName: String,
        role: MemberRole,
        isActive: Boolean,
        nowEpochMs: Long,
    ): MemberRecord? = synchronized(lock) {
        val existing = members[memberId] ?: return null
        val updated = existing.copy(
            displayName = displayName,
            role = role,
            isActive = isActive,
            updatedAtEpochMs = nowEpochMs,
        )
        members[memberId] = updated
        if (!isActive) {
            sessions.entries.forEach { (id, session) ->
                if (session.memberId == memberId && session.revokedAtEpochMs == null) {
                    sessions[id] = session.copy(revokedAtEpochMs = nowEpochMs)
                }
            }
        }
        updated
    }

    override fun deleteMember(memberId: String, nowEpochMs: Long): Boolean = synchronized(lock) {
        val removed = members.remove(memberId) ?: return false
        credentials.remove(removed.id)
        sessions.entries.removeIf { it.value.memberId == memberId }
        devices.entries.removeIf { it.value.memberId == memberId }
        calendarShares.entries.removeIf { it.key.second == memberId }
        true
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

    override fun createInvitation(invitation: InvitationRecord) = synchronized(lock) {
        invitations[invitation.id] = invitation
    }

    override fun listInvitations(familyId: String): List<InvitationRecord> = synchronized(lock) {
        invitations.values
            .filter { it.familyId == familyId }
            .sortedByDescending { it.createdAtEpochMs }
    }

    override fun findActiveInvitationByTokenHash(tokenHash: String, nowEpochMs: Long): InvitationRecord? =
        synchronized(lock) {
            invitations.values.firstOrNull {
                it.tokenHash == tokenHash &&
                    it.claimedAtEpochMs == null &&
                    it.expiresAtEpochMs > nowEpochMs
            }
        }

    override fun markInvitationClaimed(
        invitationId: String,
        nowEpochMs: Long,
        claimedByMemberId: String,
    ): Boolean = synchronized(lock) {
        val existing = invitations[invitationId] ?: return false
        if (existing.claimedAtEpochMs != null) return false
        invitations[invitationId] = existing.copy(
            claimedAtEpochMs = nowEpochMs,
            claimedByMemberId = claimedByMemberId,
        )
        true
    }

    override fun createCalendar(calendar: CalendarRecord) = synchronized(lock) {
        calendars[calendar.id] = calendar
    }

    override fun findCalendarById(calendarId: String): CalendarRecord? = synchronized(lock) {
        calendars[calendarId]
    }

    override fun listCalendars(familyId: String): List<CalendarRecord> = synchronized(lock) {
        calendars.values
            .filter { it.familyId == familyId }
            .sortedBy { it.createdAtEpochMs }
    }

    override fun updateCalendar(
        calendarId: String,
        name: String,
        description: String,
        color: String,
        timezone: String,
        isArchived: Boolean,
        nowEpochMs: Long,
    ): CalendarRecord? = synchronized(lock) {
        val existing = calendars[calendarId] ?: return null
        val updated = existing.copy(
            name = name,
            description = description,
            color = color,
            timezone = timezone,
            isArchived = isArchived,
            updatedAtEpochMs = nowEpochMs,
        )
        calendars[calendarId] = updated
        updated
    }

    override fun deleteCalendar(calendarId: String): Boolean = synchronized(lock) {
        val removed = calendars.remove(calendarId) ?: return false
        calendarShares.entries.removeIf { it.key.first == removed.id }
        events.entries.removeIf { it.value.calendarId == removed.id }
        true
    }

    override fun listCalendarShares(calendarId: String): List<CalendarShareRecord> = synchronized(lock) {
        calendarShares.values
            .filter { it.calendarId == calendarId }
            .sortedBy { it.createdAtEpochMs }
    }

    override fun listSharesForMember(memberId: String): List<CalendarShareRecord> = synchronized(lock) {
        calendarShares.values
            .filter { it.memberId == memberId }
            .sortedBy { it.createdAtEpochMs }
    }

    override fun findCalendarShare(calendarId: String, memberId: String): CalendarShareRecord? = synchronized(lock) {
        calendarShares[calendarId to memberId]
    }

    override fun upsertCalendarShare(share: CalendarShareRecord): CalendarShareRecord = synchronized(lock) {
        val existing = calendarShares[share.calendarId to share.memberId]
        val toStore = if (existing != null) {
            share.copy(createdAtEpochMs = existing.createdAtEpochMs)
        } else {
            share
        }
        calendarShares[share.calendarId to share.memberId] = toStore
        toStore
    }

    override fun deleteCalendarShare(calendarId: String, memberId: String): Boolean = synchronized(lock) {
        calendarShares.remove(calendarId to memberId) != null
    }

    override fun createEvent(event: EventRecord) = synchronized(lock) {
        events[event.id] = event
    }

    override fun findEventById(eventId: String): EventRecord? = synchronized(lock) {
        events[eventId]?.takeUnless { it.isDeleted }
    }

    override fun listEventsForCalendars(calendarIds: Set<String>): List<EventRecord> = synchronized(lock) {
        if (calendarIds.isEmpty()) return emptyList()
        events.values
            .filter { !it.isDeleted && it.calendarId in calendarIds }
            .sortedBy { it.startAtEpochMs }
    }

    override fun updateEventWithVersion(event: EventRecord, expectedVersion: Int): EventRecord? = synchronized(lock) {
        val existing = events[event.id] ?: return null
        if (existing.isDeleted || existing.version != expectedVersion) return null
        val updated = event.copy(version = expectedVersion + 1)
        events[event.id] = updated
        updated
    }

    override fun softDeleteEvent(eventId: String, editorMemberId: String, nowEpochMs: Long): Boolean = synchronized(lock) {
        val existing = events[eventId] ?: return false
        if (existing.isDeleted) return false
        events[eventId] = existing.copy(
            isDeleted = true,
            lastEditorMemberId = editorMemberId,
            version = existing.version + 1,
            updatedAtEpochMs = nowEpochMs,
        )
        true
    }

    override fun createExternalCalendar(feed: ExternalCalendarRecord) = synchronized(lock) {
        externalCalendars[feed.id] = feed
    }

    override fun findExternalCalendarById(feedId: String): ExternalCalendarRecord? = synchronized(lock) {
        externalCalendars[feedId]
    }

    override fun listExternalCalendars(familyId: String): List<ExternalCalendarRecord> = synchronized(lock) {
        externalCalendars.values
            .filter { it.familyId == familyId }
            .sortedBy { it.createdAtEpochMs }
    }

    override fun updateExternalCalendar(feed: ExternalCalendarRecord): ExternalCalendarRecord? = synchronized(lock) {
        if (feed.id !in externalCalendars) return null
        externalCalendars[feed.id] = feed
        feed
    }

    override fun deleteExternalCalendar(feedId: String): Boolean = synchronized(lock) {
        val removed = externalCalendars.remove(feedId) ?: return false
        externalEvents.entries.removeIf { it.key.first == removed.id }
        syncRuns.removeIf { it.feedId == removed.id }
        true
    }

    override fun listExternalCalendarEvents(feedIds: Set<String>): List<ExternalCalendarEventRecord> = synchronized(lock) {
        if (feedIds.isEmpty()) return emptyList()
        externalEvents.values
            .filter { it.feedId in feedIds && !it.isTombstoned && it.status != "CANCELLED" }
            .sortedBy { it.startAtEpochMs }
    }

    override fun listAllExternalCalendarEventsForFeed(feedId: String): List<ExternalCalendarEventRecord> = synchronized(lock) {
        externalEvents.values.filter { it.feedId == feedId }
    }

    override fun upsertExternalCalendarEvent(event: ExternalCalendarEventRecord) = synchronized(lock) {
        val key = Triple(event.feedId, event.uid, event.recurrenceId)
        val existing = externalEvents[key]
        // Preserve existing ID for deduplication; if already tombstoned locally and still cancelled, keep tombstoned
        val toStore = if (existing != null) event.copy(id = existing.id) else event
        externalEvents[key] = toStore
    }

    override fun tombstoneMissingExternalEvents(
        feedId: String,
        activeKeys: Set<Pair<String, String>>,
        nowEpochMs: Long,
    ): Int = synchronized(lock) {
        var count = 0
        externalEvents.entries.forEach { (key, ev) ->
            if (key.first == feedId && !ev.isTombstoned && (ev.uid to ev.recurrenceId) !in activeKeys) {
                externalEvents[key] = ev.copy(isTombstoned = true, updatedAtEpochMs = nowEpochMs)
                count++
            }
        }
        count
    }

    override fun recordSyncRun(run: SyncRunRecord) {
        synchronized(lock) {
            syncRuns.add(run)
        }
    }

    override fun listSyncRuns(feedId: String, limit: Int): List<SyncRunRecord> = synchronized(lock) {
        syncRuns
            .filter { it.feedId == feedId }
            .sortedByDescending { it.startedAtEpochMs }
            .take(limit.coerceIn(1, 50))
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

    override fun listAuditLogs(familyId: String, limit: Int): List<AuditLogRecord> = synchronized(lock) {
        auditLogs
            .filter { it.familyId == familyId }
            .sortedByDescending { it.createdAtEpochMs }
            .take(limit.coerceIn(1, 200))
    }

    override fun listTasks(familyId: String): List<TaskRecord> = synchronized(lock) {
        tasks.values
            .filter { it.familyId == familyId }
            .sortedWith(compareBy<TaskRecord> { it.completed }.thenBy { it.dueDate ?: "9999-12-31" }.thenByDescending { it.createdAtEpochMs })
    }

    override fun findTaskById(taskId: String): TaskRecord? = synchronized(lock) {
        tasks[taskId]
    }

    override fun createTask(task: TaskRecord) = synchronized(lock) {
        tasks[task.id] = task
    }

    override fun updateTask(task: TaskRecord): TaskRecord? = synchronized(lock) {
        if (!tasks.containsKey(task.id)) return null
        tasks[task.id] = task
        task
    }

    override fun deleteTask(taskId: String): Boolean = synchronized(lock) {
        tasks.remove(taskId) != null
    }

    override fun listNotes(familyId: String): List<NoteRecord> = synchronized(lock) {
        notes.values
            .filter { it.familyId == familyId }
            .sortedWith(compareByDescending<NoteRecord> { it.pinned }.thenByDescending { it.updatedAtEpochMs })
    }

    override fun findNoteById(noteId: String): NoteRecord? = synchronized(lock) {
        notes[noteId]
    }

    override fun createNote(note: NoteRecord) = synchronized(lock) {
        notes[note.id] = note
    }

    override fun updateNote(note: NoteRecord): NoteRecord? = synchronized(lock) {
        if (!notes.containsKey(note.id)) return null
        notes[note.id] = note
        note
    }

    override fun deleteNote(noteId: String): Boolean = synchronized(lock) {
        notes.remove(noteId) != null
    }

    override fun getAppSettings(familyId: String): AppSettingsRecord? = synchronized(lock) {
        appSettings[familyId]
    }

    override fun upsertAppSettings(settings: AppSettingsRecord): AppSettingsRecord = synchronized(lock) {
        appSettings[settings.familyId] = settings
        settings
    }
}
