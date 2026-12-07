package com.homeboard.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.data.CalendarPermission
import com.homeboard.server.data.CalendarRecord
import com.homeboard.server.data.CalendarShareRecord
import com.homeboard.server.data.FamilyRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InvitationRecord
import com.homeboard.server.data.MemberRecord
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.PairingCodeRecord
import com.homeboard.server.data.PasswordCredentialRecord
import com.homeboard.server.data.SessionRecord

class AndroidSqliteHomeBoardRepository(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION),
    HomeBoardRepository {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE families (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                timezone TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE members (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                email TEXT NOT NULL UNIQUE,
                display_name TEXT NOT NULL,
                role TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE password_credentials (
                member_id TEXT PRIMARY KEY NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                password_hash TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE browser_devices (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                name TEXT NOT NULL,
                user_agent TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL,
                revoked_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_browser_devices_family ON browser_devices(family_id)")
        db.execSQL(
            """
            CREATE TABLE sessions (
                id TEXT PRIMARY KEY NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                csrf_token TEXT NOT NULL,
                member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                device_id TEXT NOT NULL REFERENCES browser_devices(id) ON DELETE CASCADE,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                revoked_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_sessions_token_hash ON sessions(token_hash)")
        db.execSQL(
            """
            CREATE TABLE pairing_codes (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                code_hash TEXT NOT NULL UNIQUE,
                created_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                consumed_at INTEGER,
                consumed_by_device_id TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_pairing_codes_hash ON pairing_codes(code_hash)")
        db.execSQL(
            """
            CREATE TABLE audit_log (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                actor_member_id TEXT,
                action TEXT NOT NULL,
                details TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        createV2Tables(db)
    }

    private fun createV2Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS invitations (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                email TEXT NOT NULL,
                display_name TEXT NOT NULL,
                role TEXT NOT NULL,
                token_hash TEXT NOT NULL UNIQUE,
                created_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                claimed_at INTEGER,
                claimed_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_invitations_token_hash ON invitations(token_hash)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_invitations_family ON invitations(family_id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS calendars (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                name TEXT NOT NULL,
                description TEXT NOT NULL,
                color TEXT NOT NULL,
                timezone TEXT NOT NULL,
                owner_member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                is_archived INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_calendars_family ON calendars(family_id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS calendar_shares (
                calendar_id TEXT NOT NULL REFERENCES calendars(id) ON DELETE CASCADE,
                member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                permissions TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (calendar_id, member_id)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_calendar_shares_member ON calendar_shares(member_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createV2Tables(db)
        }
    }

    override fun getFamily(): FamilyRecord? {
        readableDatabase.rawQuery(
            "SELECT id, name, timezone, created_at, updated_at FROM families LIMIT 1",
            null,
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return FamilyRecord(
                id = cursor.getString(0),
                name = cursor.getString(1),
                timezone = cursor.getString(2),
                createdAtEpochMs = cursor.getLong(3),
                updatedAtEpochMs = cursor.getLong(4),
            )
        }
    }

    override fun updateFamily(
        familyId: String,
        name: String,
        timezone: String,
        nowEpochMs: Long,
    ): FamilyRecord? {
        val rows = writableDatabase.update(
            "families",
            ContentValues().apply {
                put("name", name)
                put("timezone", timezone)
                put("updated_at", nowEpochMs)
            },
            "id = ?",
            arrayOf(familyId),
        )
        return if (rows > 0) getFamily() else null
    }

    override fun createInitialFamilyAndOwner(
        family: FamilyRecord,
        owner: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            db.rawQuery("SELECT COUNT(*) FROM families", null).use { c ->
                if (c.moveToFirst() && c.getInt(0) > 0) return false
            }
            db.insertOrThrow(
                "families",
                null,
                ContentValues().apply {
                    put("id", family.id)
                    put("name", family.name)
                    put("timezone", family.timezone)
                    put("created_at", family.createdAtEpochMs)
                    put("updated_at", family.updatedAtEpochMs)
                },
            )
            db.insertOrThrow(
                "members",
                null,
                ContentValues().apply {
                    put("id", owner.id)
                    put("family_id", owner.familyId)
                    put("email", owner.email.lowercase())
                    put("display_name", owner.displayName)
                    put("role", owner.role.name)
                    put("is_active", if (owner.isActive) 1 else 0)
                    put("created_at", owner.createdAtEpochMs)
                    put("updated_at", owner.updatedAtEpochMs)
                },
            )
            db.insertOrThrow(
                "password_credentials",
                null,
                ContentValues().apply {
                    put("member_id", credential.memberId)
                    put("password_hash", credential.passwordHash)
                    put("updated_at", credential.updatedAtEpochMs)
                },
            )
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    override fun findMemberById(memberId: String): MemberRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, email, display_name, role, is_active, created_at, updated_at FROM members WHERE id = ? LIMIT 1",
            arrayOf(memberId),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return MemberRecord(
                id = cursor.getString(0),
                familyId = cursor.getString(1),
                email = cursor.getString(2),
                displayName = cursor.getString(3),
                role = MemberRole.valueOf(cursor.getString(4)),
                isActive = cursor.getInt(5) != 0,
                createdAtEpochMs = cursor.getLong(6),
                updatedAtEpochMs = cursor.getLong(7),
            )
        }
    }

    override fun findMemberByEmail(email: String): MemberRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, email, display_name, role, is_active, created_at, updated_at FROM members WHERE LOWER(email) = LOWER(?) LIMIT 1",
            arrayOf(email.trim()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return MemberRecord(
                id = cursor.getString(0),
                familyId = cursor.getString(1),
                email = cursor.getString(2),
                displayName = cursor.getString(3),
                role = MemberRole.valueOf(cursor.getString(4)),
                isActive = cursor.getInt(5) != 0,
                createdAtEpochMs = cursor.getLong(6),
                updatedAtEpochMs = cursor.getLong(7),
            )
        }
    }

    override fun listMembers(familyId: String): List<MemberRecord> {
        val result = mutableListOf<MemberRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, email, display_name, role, is_active, created_at, updated_at FROM members WHERE family_id = ? ORDER BY created_at ASC",
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    MemberRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        email = c.getString(2),
                        displayName = c.getString(3),
                        role = MemberRole.valueOf(c.getString(4)),
                        isActive = c.getInt(5) != 0,
                        createdAtEpochMs = c.getLong(6),
                        updatedAtEpochMs = c.getLong(7),
                    ),
                )
            }
        }
        return result
    }

    override fun createMemberWithCredential(
        member: MemberRecord,
        credential: PasswordCredentialRecord,
    ): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            db.rawQuery(
                "SELECT COUNT(*) FROM members WHERE LOWER(email) = LOWER(?)",
                arrayOf(member.email.trim()),
            ).use { c ->
                if (c.moveToFirst() && c.getInt(0) > 0) return false
            }
            db.insertOrThrow(
                "members",
                null,
                ContentValues().apply {
                    put("id", member.id)
                    put("family_id", member.familyId)
                    put("email", member.email.trim().lowercase())
                    put("display_name", member.displayName)
                    put("role", member.role.name)
                    put("is_active", if (member.isActive) 1 else 0)
                    put("created_at", member.createdAtEpochMs)
                    put("updated_at", member.updatedAtEpochMs)
                },
            )
            db.insertOrThrow(
                "password_credentials",
                null,
                ContentValues().apply {
                    put("member_id", credential.memberId)
                    put("password_hash", credential.passwordHash)
                    put("updated_at", credential.updatedAtEpochMs)
                },
            )
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    override fun updateMember(
        memberId: String,
        displayName: String,
        role: MemberRole,
        isActive: Boolean,
        nowEpochMs: Long,
    ): MemberRecord? {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val rows = db.update(
                "members",
                ContentValues().apply {
                    put("display_name", displayName)
                    put("role", role.name)
                    put("is_active", if (isActive) 1 else 0)
                    put("updated_at", nowEpochMs)
                },
                "id = ?",
                arrayOf(memberId),
            )
            if (rows == 0) return null
            if (!isActive) {
                db.update(
                    "sessions",
                    ContentValues().apply { put("revoked_at", nowEpochMs) },
                    "member_id = ? AND revoked_at IS NULL",
                    arrayOf(memberId),
                )
            }
            db.setTransactionSuccessful()
            findMemberById(memberId)
        } finally {
            db.endTransaction()
        }
    }

    override fun deleteMember(memberId: String, nowEpochMs: Long): Boolean {
        val rows = writableDatabase.delete("members", "id = ?", arrayOf(memberId))
        return rows > 0
    }

    override fun getPasswordCredential(memberId: String): PasswordCredentialRecord? {
        readableDatabase.rawQuery(
            "SELECT member_id, password_hash, updated_at FROM password_credentials WHERE member_id = ? LIMIT 1",
            arrayOf(memberId),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return PasswordCredentialRecord(
                memberId = cursor.getString(0),
                passwordHash = cursor.getString(1),
                updatedAtEpochMs = cursor.getLong(2),
            )
        }
    }

    override fun createPairingCode(code: PairingCodeRecord) {
        writableDatabase.insertOrThrow(
            "pairing_codes",
            null,
            ContentValues().apply {
                put("id", code.id)
                put("family_id", code.familyId)
                put("code_hash", code.codeHash)
                put("created_by_member_id", code.createdByMemberId)
                put("created_at", code.createdAtEpochMs)
                put("expires_at", code.expiresAtEpochMs)
                putNull("consumed_at")
                putNull("consumed_by_device_id")
            },
        )
    }

    override fun consumePairingCode(
        codeHash: String,
        nowEpochMs: Long,
        deviceId: String,
    ): PairingCodeRecord? {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val found = db.rawQuery(
                "SELECT id, family_id, code_hash, created_by_member_id, created_at, expires_at FROM pairing_codes WHERE code_hash = ? AND consumed_at IS NULL AND expires_at > ? LIMIT 1",
                arrayOf(codeHash, nowEpochMs.toString()),
            ).use { c ->
                if (!c.moveToFirst()) {
                    null
                } else {
                    PairingCodeRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        codeHash = c.getString(2),
                        createdByMemberId = if (c.isNull(3)) null else c.getString(3),
                        createdAtEpochMs = c.getLong(4),
                        expiresAtEpochMs = c.getLong(5),
                        consumedAtEpochMs = nowEpochMs,
                        consumedByDeviceId = deviceId,
                    )
                }
            } ?: return null

            val updated = db.update(
                "pairing_codes",
                ContentValues().apply {
                    put("consumed_at", nowEpochMs)
                    put("consumed_by_device_id", deviceId)
                },
                "id = ? AND consumed_at IS NULL",
                arrayOf(found.id),
            )
            if (updated != 1) return null
            db.setTransactionSuccessful()
            found
        } finally {
            db.endTransaction()
        }
    }

    override fun createDevice(device: BrowserDeviceRecord) {
        writableDatabase.insertOrThrow(
            "browser_devices",
            null,
            ContentValues().apply {
                put("id", device.id)
                put("family_id", device.familyId)
                put("member_id", device.memberId)
                put("name", device.name)
                put("user_agent", device.userAgent)
                put("created_at", device.createdAtEpochMs)
                put("last_seen_at", device.lastSeenAtEpochMs)
                if (device.revokedAtEpochMs != null) put("revoked_at", device.revokedAtEpochMs) else putNull("revoked_at")
            },
        )
    }

    override fun findDeviceById(deviceId: String): BrowserDeviceRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, member_id, name, user_agent, created_at, last_seen_at, revoked_at FROM browser_devices WHERE id = ? LIMIT 1",
            arrayOf(deviceId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return BrowserDeviceRecord(
                id = c.getString(0),
                familyId = c.getString(1),
                memberId = c.getString(2),
                name = c.getString(3),
                userAgent = c.getString(4),
                createdAtEpochMs = c.getLong(5),
                lastSeenAtEpochMs = c.getLong(6),
                revokedAtEpochMs = if (c.isNull(7)) null else c.getLong(7),
            )
        }
    }

    override fun listDevices(familyId: String): List<BrowserDeviceRecord> {
        val result = mutableListOf<BrowserDeviceRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, member_id, name, user_agent, created_at, last_seen_at, revoked_at FROM browser_devices WHERE family_id = ? AND revoked_at IS NULL ORDER BY last_seen_at DESC",
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    BrowserDeviceRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        memberId = c.getString(2),
                        name = c.getString(3),
                        userAgent = c.getString(4),
                        createdAtEpochMs = c.getLong(5),
                        lastSeenAtEpochMs = c.getLong(6),
                        revokedAtEpochMs = if (c.isNull(7)) null else c.getLong(7),
                    ),
                )
            }
        }
        return result
    }

    override fun renameDevice(deviceId: String, newName: String, nowEpochMs: Long): BrowserDeviceRecord? {
        val rows = writableDatabase.update(
            "browser_devices",
            ContentValues().apply {
                put("name", newName)
                put("last_seen_at", nowEpochMs)
            },
            "id = ? AND revoked_at IS NULL",
            arrayOf(deviceId),
        )
        return if (rows > 0) findDeviceById(deviceId) else null
    }

    override fun touchDevice(deviceId: String, nowEpochMs: Long) {
        writableDatabase.update(
            "browser_devices",
            ContentValues().apply { put("last_seen_at", nowEpochMs) },
            "id = ?",
            arrayOf(deviceId),
        )
    }

    override fun revokeDevice(deviceId: String, nowEpochMs: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val rows = db.update(
                "browser_devices",
                ContentValues().apply { put("revoked_at", nowEpochMs) },
                "id = ? AND revoked_at IS NULL",
                arrayOf(deviceId),
            )
            if (rows == 0) return false
            db.update(
                "sessions",
                ContentValues().apply { put("revoked_at", nowEpochMs) },
                "device_id = ? AND revoked_at IS NULL",
                arrayOf(deviceId),
            )
            db.setTransactionSuccessful()
            true
        } finally {
            db.endTransaction()
        }
    }

    override fun createSession(session: SessionRecord) {
        writableDatabase.insertOrThrow(
            "sessions",
            null,
            ContentValues().apply {
                put("id", session.id)
                put("token_hash", session.tokenHash)
                put("csrf_token", session.csrfToken)
                put("member_id", session.memberId)
                put("device_id", session.deviceId)
                put("created_at", session.createdAtEpochMs)
                put("expires_at", session.expiresAtEpochMs)
                if (session.revokedAtEpochMs != null) put("revoked_at", session.revokedAtEpochMs) else putNull("revoked_at")
            },
        )
    }

    override fun findActiveSessionByTokenHash(tokenHash: String, nowEpochMs: Long): SessionRecord? {
        readableDatabase.rawQuery(
            "SELECT id, token_hash, csrf_token, member_id, device_id, created_at, expires_at, revoked_at FROM sessions WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ? LIMIT 1",
            arrayOf(tokenHash, nowEpochMs.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return SessionRecord(
                id = c.getString(0),
                tokenHash = c.getString(1),
                csrfToken = c.getString(2),
                memberId = c.getString(3),
                deviceId = c.getString(4),
                createdAtEpochMs = c.getLong(5),
                expiresAtEpochMs = c.getLong(6),
                revokedAtEpochMs = if (c.isNull(7)) null else c.getLong(7),
            )
        }
    }

    override fun revokeSessionById(sessionId: String, nowEpochMs: Long) {
        writableDatabase.update(
            "sessions",
            ContentValues().apply { put("revoked_at", nowEpochMs) },
            "id = ? AND revoked_at IS NULL",
            arrayOf(sessionId),
        )
    }

    override fun revokeAllSessions(familyId: String, nowEpochMs: Long): Int {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val sessionCount = db.update(
                "sessions",
                ContentValues().apply { put("revoked_at", nowEpochMs) },
                "revoked_at IS NULL AND member_id IN (SELECT id FROM members WHERE family_id = ?)",
                arrayOf(familyId),
            )
            db.update(
                "browser_devices",
                ContentValues().apply { put("revoked_at", nowEpochMs) },
                "family_id = ? AND revoked_at IS NULL",
                arrayOf(familyId),
            )
            db.setTransactionSuccessful()
            sessionCount
        } finally {
            db.endTransaction()
        }
    }

    override fun appendAuditLog(entry: AuditLogRecord) {
        writableDatabase.insert(
            "audit_log",
            null,
            ContentValues().apply {
                put("id", entry.id)
                put("family_id", entry.familyId)
                put("actor_member_id", entry.actorMemberId)
                put("action", entry.action)
                put("details", entry.details)
                put("created_at", entry.createdAtEpochMs)
            },
        )
    }

    override fun createInvitation(invitation: InvitationRecord) {
        writableDatabase.insertOrThrow(
            "invitations",
            null,
            ContentValues().apply {
                put("id", invitation.id)
                put("family_id", invitation.familyId)
                put("email", invitation.email.trim().lowercase())
                put("display_name", invitation.displayName)
                put("role", invitation.role.name)
                put("token_hash", invitation.tokenHash)
                put("created_by_member_id", invitation.createdByMemberId)
                put("created_at", invitation.createdAtEpochMs)
                put("expires_at", invitation.expiresAtEpochMs)
                if (invitation.claimedAtEpochMs != null) put("claimed_at", invitation.claimedAtEpochMs) else putNull("claimed_at")
                put("claimed_by_member_id", invitation.claimedByMemberId)
            },
        )
    }

    override fun listInvitations(familyId: String): List<InvitationRecord> {
        val result = mutableListOf<InvitationRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, email, display_name, role, token_hash, created_by_member_id, created_at, expires_at, claimed_at, claimed_by_member_id FROM invitations WHERE family_id = ? ORDER BY created_at DESC",
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    InvitationRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        email = c.getString(2),
                        displayName = c.getString(3),
                        role = MemberRole.valueOf(c.getString(4)),
                        tokenHash = c.getString(5),
                        createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                        createdAtEpochMs = c.getLong(7),
                        expiresAtEpochMs = c.getLong(8),
                        claimedAtEpochMs = if (c.isNull(9)) null else c.getLong(9),
                        claimedByMemberId = if (c.isNull(10)) null else c.getString(10),
                    ),
                )
            }
        }
        return result
    }

    override fun findActiveInvitationByTokenHash(tokenHash: String, nowEpochMs: Long): InvitationRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, email, display_name, role, token_hash, created_by_member_id, created_at, expires_at, claimed_at, claimed_by_member_id FROM invitations WHERE token_hash = ? AND claimed_at IS NULL AND expires_at > ? LIMIT 1",
            arrayOf(tokenHash, nowEpochMs.toString()),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return InvitationRecord(
                id = c.getString(0),
                familyId = c.getString(1),
                email = c.getString(2),
                displayName = c.getString(3),
                role = MemberRole.valueOf(c.getString(4)),
                tokenHash = c.getString(5),
                createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                createdAtEpochMs = c.getLong(7),
                expiresAtEpochMs = c.getLong(8),
                claimedAtEpochMs = if (c.isNull(9)) null else c.getLong(9),
                claimedByMemberId = if (c.isNull(10)) null else c.getString(10),
            )
        }
    }

    override fun markInvitationClaimed(
        invitationId: String,
        nowEpochMs: Long,
        claimedByMemberId: String,
    ): Boolean {
        val rows = writableDatabase.update(
            "invitations",
            ContentValues().apply {
                put("claimed_at", nowEpochMs)
                put("claimed_by_member_id", claimedByMemberId)
            },
            "id = ? AND claimed_at IS NULL",
            arrayOf(invitationId),
        )
        return rows == 1
    }

    override fun createCalendar(calendar: CalendarRecord) {
        writableDatabase.insertOrThrow(
            "calendars",
            null,
            ContentValues().apply {
                put("id", calendar.id)
                put("family_id", calendar.familyId)
                put("name", calendar.name)
                put("description", calendar.description)
                put("color", calendar.color)
                put("timezone", calendar.timezone)
                put("owner_member_id", calendar.ownerMemberId)
                put("is_archived", if (calendar.isArchived) 1 else 0)
                put("created_at", calendar.createdAtEpochMs)
                put("updated_at", calendar.updatedAtEpochMs)
            },
        )
    }

    override fun findCalendarById(calendarId: String): CalendarRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, name, description, color, timezone, owner_member_id, is_archived, created_at, updated_at FROM calendars WHERE id = ? LIMIT 1",
            arrayOf(calendarId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return CalendarRecord(
                id = c.getString(0),
                familyId = c.getString(1),
                name = c.getString(2),
                description = c.getString(3),
                color = c.getString(4),
                timezone = c.getString(5),
                ownerMemberId = c.getString(6),
                isArchived = c.getInt(7) != 0,
                createdAtEpochMs = c.getLong(8),
                updatedAtEpochMs = c.getLong(9),
            )
        }
    }

    override fun listCalendars(familyId: String): List<CalendarRecord> {
        val result = mutableListOf<CalendarRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, name, description, color, timezone, owner_member_id, is_archived, created_at, updated_at FROM calendars WHERE family_id = ? ORDER BY created_at ASC",
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    CalendarRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        name = c.getString(2),
                        description = c.getString(3),
                        color = c.getString(4),
                        timezone = c.getString(5),
                        ownerMemberId = c.getString(6),
                        isArchived = c.getInt(7) != 0,
                        createdAtEpochMs = c.getLong(8),
                        updatedAtEpochMs = c.getLong(9),
                    ),
                )
            }
        }
        return result
    }

    override fun updateCalendar(
        calendarId: String,
        name: String,
        description: String,
        color: String,
        timezone: String,
        isArchived: Boolean,
        nowEpochMs: Long,
    ): CalendarRecord? {
        val rows = writableDatabase.update(
            "calendars",
            ContentValues().apply {
                put("name", name)
                put("description", description)
                put("color", color)
                put("timezone", timezone)
                put("is_archived", if (isArchived) 1 else 0)
                put("updated_at", nowEpochMs)
            },
            "id = ?",
            arrayOf(calendarId),
        )
        return if (rows > 0) findCalendarById(calendarId) else null
    }

    override fun deleteCalendar(calendarId: String): Boolean {
        val rows = writableDatabase.delete("calendars", "id = ?", arrayOf(calendarId))
        return rows > 0
    }

    override fun listCalendarShares(calendarId: String): List<CalendarShareRecord> {
        val result = mutableListOf<CalendarShareRecord>()
        readableDatabase.rawQuery(
            "SELECT calendar_id, member_id, permissions, created_at, updated_at FROM calendar_shares WHERE calendar_id = ? ORDER BY created_at ASC",
            arrayOf(calendarId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    CalendarShareRecord(
                        calendarId = c.getString(0),
                        memberId = c.getString(1),
                        permissions = parsePermissions(c.getString(2)),
                        createdAtEpochMs = c.getLong(3),
                        updatedAtEpochMs = c.getLong(4),
                    ),
                )
            }
        }
        return result
    }

    override fun listSharesForMember(memberId: String): List<CalendarShareRecord> {
        val result = mutableListOf<CalendarShareRecord>()
        readableDatabase.rawQuery(
            "SELECT calendar_id, member_id, permissions, created_at, updated_at FROM calendar_shares WHERE member_id = ? ORDER BY created_at ASC",
            arrayOf(memberId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    CalendarShareRecord(
                        calendarId = c.getString(0),
                        memberId = c.getString(1),
                        permissions = parsePermissions(c.getString(2)),
                        createdAtEpochMs = c.getLong(3),
                        updatedAtEpochMs = c.getLong(4),
                    ),
                )
            }
        }
        return result
    }

    override fun findCalendarShare(calendarId: String, memberId: String): CalendarShareRecord? {
        readableDatabase.rawQuery(
            "SELECT calendar_id, member_id, permissions, created_at, updated_at FROM calendar_shares WHERE calendar_id = ? AND member_id = ? LIMIT 1",
            arrayOf(calendarId, memberId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return CalendarShareRecord(
                calendarId = c.getString(0),
                memberId = c.getString(1),
                permissions = parsePermissions(c.getString(2)),
                createdAtEpochMs = c.getLong(3),
                updatedAtEpochMs = c.getLong(4),
            )
        }
    }

    override fun upsertCalendarShare(share: CalendarShareRecord): CalendarShareRecord {
        val existing = findCalendarShare(share.calendarId, share.memberId)
        val createdAt = existing?.createdAtEpochMs ?: share.createdAtEpochMs
        writableDatabase.insertWithOnConflict(
            "calendar_shares",
            null,
            ContentValues().apply {
                put("calendar_id", share.calendarId)
                put("member_id", share.memberId)
                put("permissions", serializePermissions(share.permissions))
                put("created_at", createdAt)
                put("updated_at", share.updatedAtEpochMs)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        return share.copy(createdAtEpochMs = createdAt)
    }

    override fun deleteCalendarShare(calendarId: String, memberId: String): Boolean {
        val rows = writableDatabase.delete(
            "calendar_shares",
            "calendar_id = ? AND member_id = ?",
            arrayOf(calendarId, memberId),
        )
        return rows > 0
    }

    private fun serializePermissions(permissions: Set<CalendarPermission>): String =
        permissions.map { it.name }.sorted().joinToString(",")

    private fun parsePermissions(raw: String): Set<CalendarPermission> =
        raw.split(",")
            .mapNotNull { token ->
                val trimmed = token.trim()
                if (trimmed.isEmpty()) null else runCatching { CalendarPermission.valueOf(trimmed) }.getOrNull()
            }
            .toSet()

    companion object {
        private const val DATABASE_NAME = "homeboard.db"
        private const val DATABASE_VERSION = 2
    }
}
