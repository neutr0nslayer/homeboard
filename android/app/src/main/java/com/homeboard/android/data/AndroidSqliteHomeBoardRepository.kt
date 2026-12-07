package com.homeboard.android.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.data.FamilyRecord
import com.homeboard.server.data.HomeBoardRepository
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Versioned migrations will be added here starting from v2.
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

    companion object {
        private const val DATABASE_NAME = "homeboard.db"
        private const val DATABASE_VERSION = 1
    }
}
