package com.homeboard.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.homeboard.server.data.AppSettingsRecord
import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.data.CalendarPermission
import com.homeboard.server.data.CalendarRecord
import com.homeboard.server.data.CalendarShareRecord
import com.homeboard.server.data.EventRecord
import com.homeboard.server.data.ExternalCalendarEventRecord
import com.homeboard.server.data.ExternalCalendarRecord
import com.homeboard.server.data.FamilyRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InvitationRecord
import com.homeboard.server.data.MemberRecord
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.NoteRecord
import com.homeboard.server.data.PairingCodeRecord
import com.homeboard.server.data.PasswordCredentialRecord
import com.homeboard.server.data.SessionRecord
import com.homeboard.server.data.SyncRunRecord
import com.homeboard.server.data.TaskRecord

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
        createV3Tables(db)
        createV4Tables(db)
        createV5Tables(db)
    }

    private fun createV5Tables(db: SQLiteDatabase) {
        runCatching { db.execSQL("ALTER TABLE browser_devices ADD COLUMN display_only INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE sessions ADD COLUMN display_only INTEGER NOT NULL DEFAULT 0") }
        runCatching { db.execSQL("ALTER TABLE pairing_codes ADD COLUMN display_only INTEGER NOT NULL DEFAULT 0") }
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tasks (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                title TEXT NOT NULL,
                completed INTEGER NOT NULL DEFAULT 0,
                due_date TEXT,
                assigned_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tasks_family ON tasks(family_id, completed)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS notes (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                title TEXT NOT NULL,
                content TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0,
                color TEXT NOT NULL DEFAULT '#1e293b',
                created_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                updated_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_notes_family ON notes(family_id, pinned)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_settings (
                family_id TEXT PRIMARY KEY NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                theme TEXT NOT NULL DEFAULT 'DARK',
                clock_format TEXT NOT NULL DEFAULT '12H',
                weather_enabled INTEGER NOT NULL DEFAULT 0,
                weather_location_name TEXT NOT NULL DEFAULT '',
                weather_latitude REAL,
                weather_longitude REAL,
                weather_unit TEXT NOT NULL DEFAULT 'C',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun createV4Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS external_calendars (
                id TEXT PRIMARY KEY NOT NULL,
                family_id TEXT NOT NULL REFERENCES families(id) ON DELETE CASCADE,
                name TEXT NOT NULL,
                encrypted_url TEXT NOT NULL,
                color TEXT NOT NULL,
                target_calendar_id TEXT REFERENCES calendars(id) ON DELETE SET NULL,
                sync_interval_minutes INTEGER NOT NULL DEFAULT 30,
                allow_insecure_http INTEGER NOT NULL DEFAULT 0,
                etag TEXT,
                last_modified TEXT,
                last_sync_at INTEGER,
                last_sync_status TEXT NOT NULL DEFAULT 'NEVER',
                last_error TEXT,
                created_by_member_id TEXT REFERENCES members(id) ON DELETE SET NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_external_calendars_family ON external_calendars(family_id)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS external_calendar_events (
                id TEXT PRIMARY KEY NOT NULL,
                feed_id TEXT NOT NULL REFERENCES external_calendars(id) ON DELETE CASCADE,
                uid TEXT NOT NULL,
                recurrence_id TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                location TEXT NOT NULL DEFAULT '',
                start_at INTEGER NOT NULL,
                end_at INTEGER NOT NULL,
                all_day INTEGER NOT NULL DEFAULT 0,
                timezone TEXT NOT NULL DEFAULT 'UTC',
                recurrence_rule TEXT,
                excluded_occurrences TEXT NOT NULL DEFAULT '',
                status TEXT NOT NULL DEFAULT 'CONFIRMED',
                is_tombstoned INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                UNIQUE(feed_id, uid, recurrence_id)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ext_events_feed_start ON external_calendar_events(feed_id, start_at)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sync_runs (
                id TEXT PRIMARY KEY NOT NULL,
                feed_id TEXT NOT NULL REFERENCES external_calendars(id) ON DELETE CASCADE,
                started_at INTEGER NOT NULL,
                finished_at INTEGER NOT NULL,
                status TEXT NOT NULL,
                events_upserted INTEGER NOT NULL DEFAULT 0,
                events_removed INTEGER NOT NULL DEFAULT 0,
                error_message TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_runs_feed ON sync_runs(feed_id, started_at)")
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS events (
                id TEXT PRIMARY KEY NOT NULL,
                calendar_id TEXT NOT NULL REFERENCES calendars(id) ON DELETE CASCADE,
                title TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                location TEXT NOT NULL DEFAULT '',
                start_at INTEGER NOT NULL,
                end_at INTEGER NOT NULL,
                all_day INTEGER NOT NULL DEFAULT 0,
                timezone TEXT NOT NULL DEFAULT 'UTC',
                color_override TEXT,
                recurrence_rule TEXT,
                excluded_occurrences TEXT NOT NULL DEFAULT '',
                attendee_member_ids TEXT NOT NULL DEFAULT '',
                source_type TEXT NOT NULL DEFAULT 'NATIVE',
                creator_member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                last_editor_member_id TEXT NOT NULL REFERENCES members(id) ON DELETE CASCADE,
                version INTEGER NOT NULL DEFAULT 1,
                is_deleted INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_events_calendar_start ON events(calendar_id, start_at)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS event_reminders (
                event_id TEXT NOT NULL REFERENCES events(id) ON DELETE CASCADE,
                minutes_before INTEGER NOT NULL,
                PRIMARY KEY (event_id, minutes_before)
            )
            """.trimIndent(),
        )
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
        if (oldVersion < 3) {
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            createV4Tables(db)
        }
        if (oldVersion < 5) {
            createV5Tables(db)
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
                put("display_only", if (code.displayOnly) 1 else 0)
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
                "SELECT id, family_id, code_hash, created_by_member_id, created_at, expires_at, display_only FROM pairing_codes WHERE code_hash = ? AND consumed_at IS NULL AND expires_at > ? LIMIT 1",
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
                        displayOnly = c.getInt(6) != 0,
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
                put("display_only", if (device.displayOnly) 1 else 0)
            },
        )
    }

    override fun findDeviceById(deviceId: String): BrowserDeviceRecord? {
        readableDatabase.rawQuery(
            "SELECT id, family_id, member_id, name, user_agent, created_at, last_seen_at, revoked_at, display_only FROM browser_devices WHERE id = ? LIMIT 1",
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
                displayOnly = c.getInt(8) != 0,
            )
        }
    }

    override fun listDevices(familyId: String): List<BrowserDeviceRecord> {
        val result = mutableListOf<BrowserDeviceRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, member_id, name, user_agent, created_at, last_seen_at, revoked_at, display_only FROM browser_devices WHERE family_id = ? AND revoked_at IS NULL ORDER BY last_seen_at DESC",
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
                        displayOnly = c.getInt(8) != 0,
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
                put("display_only", if (session.displayOnly) 1 else 0)
            },
        )
    }

    override fun findActiveSessionByTokenHash(tokenHash: String, nowEpochMs: Long): SessionRecord? {
        readableDatabase.rawQuery(
            "SELECT id, token_hash, csrf_token, member_id, device_id, created_at, expires_at, revoked_at, display_only FROM sessions WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ? LIMIT 1",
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
                displayOnly = c.getInt(8) != 0,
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

    override fun createEvent(event: EventRecord) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow(
                "events",
                null,
                ContentValues().apply {
                    put("id", event.id)
                    put("calendar_id", event.calendarId)
                    put("title", event.title)
                    put("description", event.description)
                    put("location", event.location)
                    put("start_at", event.startAtEpochMs)
                    put("end_at", event.endAtEpochMs)
                    put("all_day", if (event.allDay) 1 else 0)
                    put("timezone", event.timezone)
                    put("color_override", event.colorOverride)
                    put("recurrence_rule", event.recurrenceRule)
                    put("excluded_occurrences", event.excludedOccurrenceStarts.joinToString(","))
                    put("attendee_member_ids", event.attendeeMemberIds.joinToString(","))
                    put("source_type", event.sourceType)
                    put("creator_member_id", event.creatorMemberId)
                    put("last_editor_member_id", event.lastEditorMemberId)
                    put("version", event.version)
                    put("is_deleted", if (event.isDeleted) 1 else 0)
                    put("created_at", event.createdAtEpochMs)
                    put("updated_at", event.updatedAtEpochMs)
                },
            )
            replaceReminders(db, event.id, event.reminderMinutes)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun findEventById(eventId: String): EventRecord? {
        readableDatabase.rawQuery(
            """
            SELECT id, calendar_id, title, description, location, start_at, end_at, all_day,
                   timezone, color_override, recurrence_rule, excluded_occurrences, attendee_member_ids,
                   source_type, creator_member_id, last_editor_member_id, version, is_deleted, created_at, updated_at
            FROM events WHERE id = ? AND is_deleted = 0 LIMIT 1
            """.trimIndent(),
            arrayOf(eventId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return readEventFromCursor(c, loadReminders(c.getString(0)))
        }
    }

    override fun listEventsForCalendars(calendarIds: Set<String>): List<EventRecord> {
        if (calendarIds.isEmpty()) return emptyList()
        val placeholders = calendarIds.joinToString(",") { "?" }
        val result = mutableListOf<EventRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, calendar_id, title, description, location, start_at, end_at, all_day,
                   timezone, color_override, recurrence_rule, excluded_occurrences, attendee_member_ids,
                   source_type, creator_member_id, last_editor_member_id, version, is_deleted, created_at, updated_at
            FROM events WHERE is_deleted = 0 AND calendar_id IN ($placeholders) ORDER BY start_at ASC
            """.trimIndent(),
            calendarIds.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                result.add(readEventFromCursor(c, loadReminders(id)))
            }
        }
        return result
    }

    override fun updateEventWithVersion(event: EventRecord, expectedVersion: Int): EventRecord? {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val nextVersion = expectedVersion + 1
            val rows = db.update(
                "events",
                ContentValues().apply {
                    put("title", event.title)
                    put("description", event.description)
                    put("location", event.location)
                    put("start_at", event.startAtEpochMs)
                    put("end_at", event.endAtEpochMs)
                    put("all_day", if (event.allDay) 1 else 0)
                    put("timezone", event.timezone)
                    put("color_override", event.colorOverride)
                    put("recurrence_rule", event.recurrenceRule)
                    put("excluded_occurrences", event.excludedOccurrenceStarts.joinToString(","))
                    put("attendee_member_ids", event.attendeeMemberIds.joinToString(","))
                    put("last_editor_member_id", event.lastEditorMemberId)
                    put("version", nextVersion)
                    put("updated_at", event.updatedAtEpochMs)
                },
                "id = ? AND version = ? AND is_deleted = 0",
                arrayOf(event.id, expectedVersion.toString()),
            )
            if (rows != 1) return null
            replaceReminders(db, event.id, event.reminderMinutes)
            db.setTransactionSuccessful()
            event.copy(version = nextVersion)
        } finally {
            db.endTransaction()
        }
    }

    override fun softDeleteEvent(eventId: String, editorMemberId: String, nowEpochMs: Long): Boolean {
        val rows = writableDatabase.update(
            "events",
            ContentValues().apply {
                put("is_deleted", 1)
                put("last_editor_member_id", editorMemberId)
                put("updated_at", nowEpochMs)
            },
            "id = ? AND is_deleted = 0",
            arrayOf(eventId),
        )
        return rows > 0
    }

    override fun listAuditLogs(familyId: String, limit: Int): List<AuditLogRecord> {
        val result = mutableListOf<AuditLogRecord>()
        readableDatabase.rawQuery(
            "SELECT id, family_id, actor_member_id, action, details, created_at FROM audit_log WHERE family_id = ? ORDER BY created_at DESC LIMIT ?",
            arrayOf(familyId, limit.coerceIn(1, 200).toString()),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    AuditLogRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        actorMemberId = if (c.isNull(2)) null else c.getString(2),
                        action = c.getString(3),
                        details = c.getString(4),
                        createdAtEpochMs = c.getLong(5),
                    ),
                )
            }
        }
        return result
    }

    override fun createExternalCalendar(feed: ExternalCalendarRecord) {
        writableDatabase.insertOrThrow("external_calendars", null, feedToContentValues(feed))
    }

    override fun findExternalCalendarById(feedId: String): ExternalCalendarRecord? {
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, name, encrypted_url, color, target_calendar_id, sync_interval_minutes,
                   allow_insecure_http, etag, last_modified, last_sync_at, last_sync_status, last_error,
                   created_by_member_id, created_at, updated_at
            FROM external_calendars WHERE id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(feedId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return readFeedFromCursor(c)
        }
    }

    override fun listExternalCalendars(familyId: String): List<ExternalCalendarRecord> {
        val result = mutableListOf<ExternalCalendarRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, name, encrypted_url, color, target_calendar_id, sync_interval_minutes,
                   allow_insecure_http, etag, last_modified, last_sync_at, last_sync_status, last_error,
                   created_by_member_id, created_at, updated_at
            FROM external_calendars WHERE family_id = ? ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readFeedFromCursor(c))
            }
        }
        return result
    }

    override fun updateExternalCalendar(feed: ExternalCalendarRecord): ExternalCalendarRecord? {
        val rows = writableDatabase.update(
            "external_calendars",
            feedToContentValues(feed),
            "id = ?",
            arrayOf(feed.id),
        )
        return if (rows > 0) feed else null
    }

    override fun deleteExternalCalendar(feedId: String): Boolean {
        return writableDatabase.delete("external_calendars", "id = ?", arrayOf(feedId)) > 0
    }

    override fun listExternalCalendarEvents(feedIds: Set<String>): List<ExternalCalendarEventRecord> {
        if (feedIds.isEmpty()) return emptyList()
        val placeholders = feedIds.joinToString(",") { "?" }
        val result = mutableListOf<ExternalCalendarEventRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, feed_id, uid, recurrence_id, title, description, location, start_at, end_at,
                   all_day, timezone, recurrence_rule, excluded_occurrences, status, is_tombstoned, updated_at
            FROM external_calendar_events
            WHERE feed_id IN ($placeholders) AND is_tombstoned = 0 AND status != 'CANCELLED'
            ORDER BY start_at ASC
            """.trimIndent(),
            feedIds.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readExternalEventFromCursor(c))
            }
        }
        return result
    }

    override fun listAllExternalCalendarEventsForFeed(feedId: String): List<ExternalCalendarEventRecord> {
        val result = mutableListOf<ExternalCalendarEventRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, feed_id, uid, recurrence_id, title, description, location, start_at, end_at,
                   all_day, timezone, recurrence_rule, excluded_occurrences, status, is_tombstoned, updated_at
            FROM external_calendar_events WHERE feed_id = ?
            """.trimIndent(),
            arrayOf(feedId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(readExternalEventFromCursor(c))
            }
        }
        return result
    }

    override fun upsertExternalCalendarEvent(event: ExternalCalendarEventRecord) {
        val db = writableDatabase
        val existingId = db.rawQuery(
            "SELECT id FROM external_calendar_events WHERE feed_id = ? AND uid = ? AND recurrence_id = ? LIMIT 1",
            arrayOf(event.feedId, event.uid, event.recurrenceId),
        ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

        val values = ContentValues().apply {
            put("id", existingId ?: event.id)
            put("feed_id", event.feedId)
            put("uid", event.uid)
            put("recurrence_id", event.recurrenceId)
            put("title", event.title)
            put("description", event.description)
            put("location", event.location)
            put("start_at", event.startAtEpochMs)
            put("end_at", event.endAtEpochMs)
            put("all_day", if (event.allDay) 1 else 0)
            put("timezone", event.timezone)
            put("recurrence_rule", event.recurrenceRule)
            put("excluded_occurrences", event.excludedOccurrenceStarts.joinToString(","))
            put("status", event.status)
            put("is_tombstoned", if (event.isTombstoned) 1 else 0)
            put("updated_at", event.updatedAtEpochMs)
        }
        db.insertWithOnConflict("external_calendar_events", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun tombstoneMissingExternalEvents(
        feedId: String,
        activeKeys: Set<Pair<String, String>>,
        nowEpochMs: Long,
    ): Int {
        val existing = listAllExternalCalendarEventsForFeed(feedId)
        var count = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (ev in existing) {
                if (!ev.isTombstoned && (ev.uid to ev.recurrenceId) !in activeKeys) {
                    db.update(
                        "external_calendar_events",
                        ContentValues().apply {
                            put("is_tombstoned", 1)
                            put("updated_at", nowEpochMs)
                        },
                        "id = ?",
                        arrayOf(ev.id),
                    )
                    count++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return count
    }

    override fun recordSyncRun(run: SyncRunRecord) {
        writableDatabase.insertOrThrow(
            "sync_runs",
            null,
            ContentValues().apply {
                put("id", run.id)
                put("feed_id", run.feedId)
                put("started_at", run.startedAtEpochMs)
                put("finished_at", run.finishedAtEpochMs)
                put("status", run.status)
                put("events_upserted", run.eventsUpserted)
                put("events_removed", run.eventsRemoved)
                put("error_message", run.errorMessage)
            },
        )
    }

    override fun listSyncRuns(feedId: String, limit: Int): List<SyncRunRecord> {
        val result = mutableListOf<SyncRunRecord>()
        readableDatabase.rawQuery(
            "SELECT id, feed_id, started_at, finished_at, status, events_upserted, events_removed, error_message FROM sync_runs WHERE feed_id = ? ORDER BY started_at DESC LIMIT ?",
            arrayOf(feedId, limit.coerceIn(1, 50).toString()),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    SyncRunRecord(
                        id = c.getString(0),
                        feedId = c.getString(1),
                        startedAtEpochMs = c.getLong(2),
                        finishedAtEpochMs = c.getLong(3),
                        status = c.getString(4),
                        eventsUpserted = c.getInt(5),
                        eventsRemoved = c.getInt(6),
                        errorMessage = if (c.isNull(7)) null else c.getString(7),
                    ),
                )
            }
        }
        return result
    }

    private fun feedToContentValues(feed: ExternalCalendarRecord): ContentValues = ContentValues().apply {
        put("id", feed.id)
        put("family_id", feed.familyId)
        put("name", feed.name)
        put("encrypted_url", feed.encryptedUrl)
        put("color", feed.color)
        put("target_calendar_id", feed.targetCalendarId)
        put("sync_interval_minutes", feed.syncIntervalMinutes)
        put("allow_insecure_http", if (feed.allowInsecureHttp) 1 else 0)
        put("etag", feed.etag)
        put("last_modified", feed.lastModified)
        if (feed.lastSyncAtEpochMs != null) put("last_sync_at", feed.lastSyncAtEpochMs) else putNull("last_sync_at")
        put("last_sync_status", feed.lastSyncStatus)
        put("last_error", feed.lastError)
        put("created_by_member_id", feed.createdByMemberId)
        put("created_at", feed.createdAtEpochMs)
        put("updated_at", feed.updatedAtEpochMs)
    }

    private fun readFeedFromCursor(c: android.database.Cursor): ExternalCalendarRecord = ExternalCalendarRecord(
        id = c.getString(0),
        familyId = c.getString(1),
        name = c.getString(2),
        encryptedUrl = c.getString(3),
        color = c.getString(4),
        targetCalendarId = if (c.isNull(5)) null else c.getString(5),
        syncIntervalMinutes = c.getInt(6),
        allowInsecureHttp = c.getInt(7) != 0,
        etag = if (c.isNull(8)) null else c.getString(8),
        lastModified = if (c.isNull(9)) null else c.getString(9),
        lastSyncAtEpochMs = if (c.isNull(10)) null else c.getLong(10),
        lastSyncStatus = c.getString(11),
        lastError = if (c.isNull(12)) null else c.getString(12),
        createdByMemberId = if (c.isNull(13)) null else c.getString(13),
        createdAtEpochMs = c.getLong(14),
        updatedAtEpochMs = c.getLong(15),
    )

    private fun readExternalEventFromCursor(c: android.database.Cursor): ExternalCalendarEventRecord {
        val excluded = c.getString(12).orEmpty().split(",").mapNotNull { it.trim().toLongOrNull() }
        return ExternalCalendarEventRecord(
            id = c.getString(0),
            feedId = c.getString(1),
            uid = c.getString(2),
            recurrenceId = c.getString(3),
            title = c.getString(4),
            description = c.getString(5),
            location = c.getString(6),
            startAtEpochMs = c.getLong(7),
            endAtEpochMs = c.getLong(8),
            allDay = c.getInt(9) != 0,
            timezone = c.getString(10),
            recurrenceRule = if (c.isNull(11)) null else c.getString(11),
            excludedOccurrenceStarts = excluded,
            status = c.getString(13),
            isTombstoned = c.getInt(14) != 0,
            updatedAtEpochMs = c.getLong(15),
        )
    }

    private fun replaceReminders(db: SQLiteDatabase, eventId: String, minutes: List<Int>) {
        db.delete("event_reminders", "event_id = ?", arrayOf(eventId))
        for (m in minutes.distinct().sorted()) {
            db.insertWithOnConflict(
                "event_reminders",
                null,
                ContentValues().apply {
                    put("event_id", eventId)
                    put("minutes_before", m)
                },
                SQLiteDatabase.CONFLICT_IGNORE,
            )
        }
    }

    private fun loadReminders(eventId: String): List<Int> {
        val list = mutableListOf<Int>()
        readableDatabase.rawQuery(
            "SELECT minutes_before FROM event_reminders WHERE event_id = ? ORDER BY minutes_before ASC",
            arrayOf(eventId),
        ).use { c ->
            while (c.moveToNext()) {
                list.add(c.getInt(0))
            }
        }
        return list
    }

    private fun readEventFromCursor(c: android.database.Cursor, reminders: List<Int>): EventRecord {
        val excludedRaw = c.getString(11).orEmpty()
        val excluded = excludedRaw.split(",")
            .mapNotNull { it.trim().toLongOrNull() }
        val attendeesRaw = c.getString(12).orEmpty()
        val attendees = attendeesRaw.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return EventRecord(
            id = c.getString(0),
            calendarId = c.getString(1),
            title = c.getString(2),
            description = c.getString(3),
            location = c.getString(4),
            startAtEpochMs = c.getLong(5),
            endAtEpochMs = c.getLong(6),
            allDay = c.getInt(7) != 0,
            timezone = c.getString(8),
            colorOverride = if (c.isNull(9)) null else c.getString(9),
            recurrenceRule = if (c.isNull(10)) null else c.getString(10),
            excludedOccurrenceStarts = excluded,
            attendeeMemberIds = attendees,
            reminderMinutes = reminders,
            sourceType = c.getString(13),
            creatorMemberId = c.getString(14),
            lastEditorMemberId = c.getString(15),
            version = c.getInt(16),
            isDeleted = c.getInt(17) != 0,
            createdAtEpochMs = c.getLong(18),
            updatedAtEpochMs = c.getLong(19),
        )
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

    override fun listTasks(familyId: String): List<TaskRecord> {
        val result = mutableListOf<TaskRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, title, completed, due_date, assigned_member_id,
                   created_by_member_id, created_at, updated_at
            FROM tasks WHERE family_id = ?
            ORDER BY completed ASC, COALESCE(due_date, '9999-12-31') ASC, created_at DESC
            """.trimIndent(),
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    TaskRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        title = c.getString(2),
                        completed = c.getInt(3) != 0,
                        dueDate = if (c.isNull(4)) null else c.getString(4),
                        assignedMemberId = if (c.isNull(5)) null else c.getString(5),
                        createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                        createdAtEpochMs = c.getLong(7),
                        updatedAtEpochMs = c.getLong(8),
                    ),
                )
            }
        }
        return result
    }

    override fun findTaskById(taskId: String): TaskRecord? {
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, title, completed, due_date, assigned_member_id,
                   created_by_member_id, created_at, updated_at
            FROM tasks WHERE id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(taskId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return TaskRecord(
                id = c.getString(0),
                familyId = c.getString(1),
                title = c.getString(2),
                completed = c.getInt(3) != 0,
                dueDate = if (c.isNull(4)) null else c.getString(4),
                assignedMemberId = if (c.isNull(5)) null else c.getString(5),
                createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                createdAtEpochMs = c.getLong(7),
                updatedAtEpochMs = c.getLong(8),
            )
        }
    }

    override fun createTask(task: TaskRecord) {
        writableDatabase.insertOrThrow(
            "tasks",
            null,
            ContentValues().apply {
                put("id", task.id)
                put("family_id", task.familyId)
                put("title", task.title)
                put("completed", if (task.completed) 1 else 0)
                put("due_date", task.dueDate)
                put("assigned_member_id", task.assignedMemberId)
                put("created_by_member_id", task.createdByMemberId)
                put("created_at", task.createdAtEpochMs)
                put("updated_at", task.updatedAtEpochMs)
            },
        )
    }

    override fun updateTask(task: TaskRecord): TaskRecord? {
        val rows = writableDatabase.update(
            "tasks",
            ContentValues().apply {
                put("title", task.title)
                put("completed", if (task.completed) 1 else 0)
                put("due_date", task.dueDate)
                put("assigned_member_id", task.assignedMemberId)
                put("updated_at", task.updatedAtEpochMs)
            },
            "id = ?",
            arrayOf(task.id),
        )
        return if (rows > 0) task else null
    }

    override fun deleteTask(taskId: String): Boolean {
        return writableDatabase.delete("tasks", "id = ?", arrayOf(taskId)) > 0
    }

    override fun listNotes(familyId: String): List<NoteRecord> {
        val result = mutableListOf<NoteRecord>()
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, title, content, pinned, color,
                   created_by_member_id, updated_by_member_id, created_at, updated_at
            FROM notes WHERE family_id = ?
            ORDER BY pinned DESC, updated_at DESC
            """.trimIndent(),
            arrayOf(familyId),
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    NoteRecord(
                        id = c.getString(0),
                        familyId = c.getString(1),
                        title = c.getString(2),
                        content = c.getString(3),
                        pinned = c.getInt(4) != 0,
                        color = c.getString(5),
                        createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                        updatedByMemberId = if (c.isNull(7)) null else c.getString(7),
                        createdAtEpochMs = c.getLong(8),
                        updatedAtEpochMs = c.getLong(9),
                    ),
                )
            }
        }
        return result
    }

    override fun findNoteById(noteId: String): NoteRecord? {
        readableDatabase.rawQuery(
            """
            SELECT id, family_id, title, content, pinned, color,
                   created_by_member_id, updated_by_member_id, created_at, updated_at
            FROM notes WHERE id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(noteId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return NoteRecord(
                id = c.getString(0),
                familyId = c.getString(1),
                title = c.getString(2),
                content = c.getString(3),
                pinned = c.getInt(4) != 0,
                color = c.getString(5),
                createdByMemberId = if (c.isNull(6)) null else c.getString(6),
                updatedByMemberId = if (c.isNull(7)) null else c.getString(7),
                createdAtEpochMs = c.getLong(8),
                updatedAtEpochMs = c.getLong(9),
            )
        }
    }

    override fun createNote(note: NoteRecord) {
        writableDatabase.insertOrThrow(
            "notes",
            null,
            ContentValues().apply {
                put("id", note.id)
                put("family_id", note.familyId)
                put("title", note.title)
                put("content", note.content)
                put("pinned", if (note.pinned) 1 else 0)
                put("color", note.color)
                put("created_by_member_id", note.createdByMemberId)
                put("updated_by_member_id", note.updatedByMemberId)
                put("created_at", note.createdAtEpochMs)
                put("updated_at", note.updatedAtEpochMs)
            },
        )
    }

    override fun updateNote(note: NoteRecord): NoteRecord? {
        val rows = writableDatabase.update(
            "notes",
            ContentValues().apply {
                put("title", note.title)
                put("content", note.content)
                put("pinned", if (note.pinned) 1 else 0)
                put("color", note.color)
                put("updated_by_member_id", note.updatedByMemberId)
                put("updated_at", note.updatedAtEpochMs)
            },
            "id = ?",
            arrayOf(note.id),
        )
        return if (rows > 0) note else null
    }

    override fun deleteNote(noteId: String): Boolean {
        return writableDatabase.delete("notes", "id = ?", arrayOf(noteId)) > 0
    }

    override fun getAppSettings(familyId: String): AppSettingsRecord? {
        readableDatabase.rawQuery(
            """
            SELECT family_id, theme, clock_format, weather_enabled, weather_location_name,
                   weather_latitude, weather_longitude, weather_unit, updated_at
            FROM app_settings WHERE family_id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(familyId),
        ).use { c ->
            if (!c.moveToFirst()) return null
            return AppSettingsRecord(
                familyId = c.getString(0),
                theme = c.getString(1),
                clockFormat = c.getString(2),
                weatherEnabled = c.getInt(3) != 0,
                weatherLocationName = c.getString(4),
                weatherLatitude = if (c.isNull(5)) null else c.getDouble(5),
                weatherLongitude = if (c.isNull(6)) null else c.getDouble(6),
                weatherUnit = c.getString(7),
                updatedAtEpochMs = c.getLong(8),
            )
        }
    }

    override fun upsertAppSettings(settings: AppSettingsRecord): AppSettingsRecord {
        writableDatabase.insertWithOnConflict(
            "app_settings",
            null,
            ContentValues().apply {
                put("family_id", settings.familyId)
                put("theme", settings.theme)
                put("clock_format", settings.clockFormat)
                put("weather_enabled", if (settings.weatherEnabled) 1 else 0)
                put("weather_location_name", settings.weatherLocationName)
                if (settings.weatherLatitude != null) put("weather_latitude", settings.weatherLatitude) else putNull("weather_latitude")
                if (settings.weatherLongitude != null) put("weather_longitude", settings.weatherLongitude) else putNull("weather_longitude")
                put("weather_unit", settings.weatherUnit)
                put("updated_at", settings.updatedAtEpochMs)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        return settings
    }

    companion object {
        private const val DATABASE_NAME = "homeboard.db"
        private const val DATABASE_VERSION = 5
    }
}
