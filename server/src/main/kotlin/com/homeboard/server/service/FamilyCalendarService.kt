package com.homeboard.server.service

import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.CalendarPermission
import com.homeboard.server.data.CalendarRecord
import com.homeboard.server.data.CalendarShareRecord
import com.homeboard.server.data.FamilyRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InvitationRecord
import com.homeboard.server.data.MemberRecord
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.PasswordCredentialRecord
import com.homeboard.server.security.CryptoUtils
import com.homeboard.server.security.RateLimiter
import java.util.UUID

data class CreatedInvitation(
    val invitation: InvitationRecord,
    val inviteCode: String,
)

data class CalendarWithPermissions(
    val calendar: CalendarRecord,
    val effectivePermissions: Set<CalendarPermission>,
)

data class CalendarShareDetail(
    val share: CalendarShareRecord,
    val member: MemberRecord,
)

class FamilyCalendarService(
    private val repository: HomeBoardRepository,
    private val authService: AuthService,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val invitationRateLimiter: RateLimiter = RateLimiter(clock = clock),
) {
    fun getFamily(context: AuthContext): ServiceResult<FamilyRecord> {
        val family = repository.getFamily()
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Family not found.")
        return ServiceResult.Ok(family)
    }

    fun updateFamily(context: AuthContext, name: String?, timezone: String?): ServiceResult<FamilyRecord> {
        if (context.member.role != MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only the family owner can update family settings.")
        }
        val current = repository.getFamily()
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Family not found.")
        val cleanName = (name ?: current.name).trim()
        val cleanTz = (timezone ?: current.timezone).trim()
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Family name must be between 1 and 80 characters.")
        }
        if (cleanTz.isEmpty() || cleanTz.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Timezone must be between 1 and 80 characters.")
        }
        val now = clock()
        val updated = repository.updateFamily(current.id, cleanName, cleanTz, now)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Family not found.")
        audit(current.id, context.member.id, "family.updated", "Updated family settings", now)
        return ServiceResult.Ok(updated)
    }

    fun listMembers(context: AuthContext): List<MemberRecord> =
        repository.listMembers(context.family.id)

    fun updateMember(
        context: AuthContext,
        targetMemberId: String,
        displayName: String?,
        roleName: String?,
        isActive: Boolean?,
    ): ServiceResult<MemberRecord> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can manage family members.")
        }
        val target = repository.findMemberById(targetMemberId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        if (target.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        }

        if (target.role == MemberRole.OWNER && context.member.id != target.id) {
            return ServiceResult.Error(403, "FORBIDDEN", "Cannot modify the family owner.")
        }
        if (context.member.role == MemberRole.ADMIN && target.role == MemberRole.ADMIN && context.member.id != target.id) {
            return ServiceResult.Error(403, "FORBIDDEN", "Admins cannot modify other admins.")
        }

        val nextName = (displayName ?: target.displayName).trim()
        if (nextName.isEmpty() || nextName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Display name must be between 1 and 80 characters.")
        }

        val nextRole = if (roleName != null) {
            val parsed = runCatching { MemberRole.valueOf(roleName.trim().uppercase()) }.getOrNull()
                ?: return ServiceResult.Error(400, "VALIDATION_ERROR", "Invalid role '$roleName'.")
            if (target.role == MemberRole.OWNER && parsed != MemberRole.OWNER) {
                return ServiceResult.Error(400, "VALIDATION_ERROR", "Owner role cannot be removed.")
            }
            if (target.role != MemberRole.OWNER && parsed == MemberRole.OWNER) {
                return ServiceResult.Error(403, "FORBIDDEN", "Cannot assign OWNER role via member update.")
            }
            if (context.member.role == MemberRole.ADMIN && parsed == MemberRole.ADMIN && target.role != MemberRole.ADMIN) {
                return ServiceResult.Error(403, "FORBIDDEN", "Only the owner can promote a member to ADMIN.")
            }
            parsed
        } else {
            target.role
        }

        val nextActive = isActive ?: target.isActive
        if (target.role == MemberRole.OWNER && !nextActive) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Cannot deactivate the family owner.")
        }

        val now = clock()
        val updated = repository.updateMember(target.id, nextName, nextRole, nextActive, now)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        audit(
            context.family.id,
            context.member.id,
            "member.updated",
            "Updated member ${target.id} (role=${updated.role}, active=${updated.isActive})",
            now,
        )
        return ServiceResult.Ok(updated)
    }

    fun deleteMember(context: AuthContext, targetMemberId: String): ServiceResult<Unit> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can remove family members.")
        }
        val target = repository.findMemberById(targetMemberId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        if (target.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        }
        if (target.role == MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "The family owner cannot be deleted.")
        }
        if (context.member.role == MemberRole.ADMIN && target.role == MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Admins cannot delete other admins.")
        }
        val now = clock()
        val deleted = repository.deleteMember(target.id, now)
        if (!deleted) {
            return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        }
        audit(context.family.id, context.member.id, "member.deleted", "Removed member ${target.email}", now)
        return ServiceResult.Ok(Unit)
    }

    fun createInvitation(
        context: AuthContext,
        email: String,
        displayName: String,
        roleName: String,
        expiresInHours: Int = DEFAULT_INVITE_EXPIRY_HOURS,
    ): ServiceResult<CreatedInvitation> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can create invitations.")
        }
        val cleanEmail = email.trim().lowercase()
        val cleanName = displayName.trim()
        if (!cleanEmail.contains('@') || cleanEmail.length < 5 || cleanEmail.length > 120) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Enter a valid email address.")
        }
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Display name must be between 1 and 80 characters.")
        }
        val role = runCatching { MemberRole.valueOf(roleName.trim().uppercase()) }.getOrNull()
            ?: return ServiceResult.Error(400, "VALIDATION_ERROR", "Invalid role '$roleName'.")
        if (role == MemberRole.OWNER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Cannot invite a member as OWNER.")
        }
        if (context.member.role == MemberRole.ADMIN && role == MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only the owner can invite an ADMIN.")
        }
        if (repository.findMemberByEmail(cleanEmail) != null) {
            return ServiceResult.Error(409, "EMAIL_EXISTS", "A family member with this email already exists.")
        }

        val clampedHours = expiresInHours.coerceIn(1, MAX_INVITE_EXPIRY_HOURS)
        val now = clock()
        val rawCode = CryptoUtils.generateCsrfToken()
        val record = InvitationRecord(
            id = UUID.randomUUID().toString(),
            familyId = context.family.id,
            email = cleanEmail,
            displayName = cleanName,
            role = role,
            tokenHash = CryptoUtils.sha256Hex(rawCode),
            createdByMemberId = context.member.id,
            createdAtEpochMs = now,
            expiresAtEpochMs = now + clampedHours * 60L * 60L * 1000L,
        )
        repository.createInvitation(record)
        audit(
            context.family.id,
            context.member.id,
            "invitation.created",
            "Created invitation for $cleanEmail as ${role.name}",
            now,
        )
        return ServiceResult.Ok(CreatedInvitation(invitation = record, inviteCode = rawCode))
    }

    fun listInvitations(context: AuthContext): ServiceResult<List<InvitationRecord>> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can view invitations.")
        }
        return ServiceResult.Ok(repository.listInvitations(context.family.id))
    }

    fun claimInvitation(
        clientKey: String,
        inviteCode: String,
        password: String,
        displayName: String?,
        deviceName: String,
        userAgent: String,
    ): ServiceResult<IssuedSession> {
        if (invitationRateLimiter.isBlocked(clientKey)) {
            val retry = invitationRateLimiter.retryAfterSeconds(clientKey)
            return ServiceResult.Error(
                429,
                "RATE_LIMITED",
                "Too many failed invitation attempts. Try again in $retry seconds.",
            )
        }

        val family = repository.getFamily()
            ?: return ServiceResult.Error(409, "NOT_INITIALIZED", "HomeBoard is not initialized yet.")

        val cleanCode = inviteCode.trim()
        if (cleanCode.isEmpty()) {
            invitationRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(400, "INVALID_INVITATION", "Invitation code is required.")
        }
        if (password.length < 8) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Password must be at least 8 characters long.")
        }

        val now = clock()
        val invitation = repository.findActiveInvitationByTokenHash(CryptoUtils.sha256Hex(cleanCode), now)
        if (invitation == null || invitation.familyId != family.id) {
            invitationRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(400, "INVALID_OR_EXPIRED_INVITATION", "Invitation is invalid, expired, or already claimed.")
        }

        val finalName = (displayName?.takeIf { it.isNotBlank() } ?: invitation.displayName).trim()
        if (finalName.isEmpty() || finalName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Display name must be between 1 and 80 characters.")
        }

        val member = MemberRecord(
            id = UUID.randomUUID().toString(),
            familyId = family.id,
            email = invitation.email,
            displayName = finalName,
            role = invitation.role,
            isActive = true,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        val credential = PasswordCredentialRecord(
            memberId = member.id,
            passwordHash = CryptoUtils.hashPassword(password),
            updatedAtEpochMs = now,
        )

        val created = repository.createMemberWithCredential(member, credential)
        if (!created) {
            invitationRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(409, "EMAIL_EXISTS", "A family member with this email already exists.")
        }

        val claimed = repository.markInvitationClaimed(invitation.id, now, member.id)
        if (!claimed) {
            repository.deleteMember(member.id, now)
            invitationRateLimiter.recordFailure(clientKey)
            return ServiceResult.Error(400, "INVALID_OR_EXPIRED_INVITATION", "Invitation has already been claimed.")
        }

        invitationRateLimiter.recordSuccess(clientKey)
        val issued = authService.issueSessionForMember(
            family = family,
            member = member,
            deviceName = deviceName.trim().ifBlank { "Member Browser" }.take(80),
            userAgent = userAgent,
            now = now,
        )
        audit(family.id, member.id, "invitation.claimed", "Member ${member.email} joined as ${member.role}", now)
        return ServiceResult.Ok(issued)
    }

    fun effectiveCalendarPermissions(member: MemberRecord, calendar: CalendarRecord): Set<CalendarPermission> {
        if (calendar.familyId != member.familyId) return emptySet()
        if (member.role == MemberRole.OWNER || member.role == MemberRole.ADMIN || calendar.ownerMemberId == member.id) {
            return CalendarPermission.entries.toSet()
        }
        val share = repository.findCalendarShare(calendar.id, member.id) ?: return emptySet()
        return if (member.role == MemberRole.VIEWER) {
            share.permissions.intersect(setOf(CalendarPermission.READ))
        } else {
            share.permissions
        }
    }

    fun listCalendars(context: AuthContext): List<CalendarWithPermissions> {
        return repository.listCalendars(context.family.id).mapNotNull { calendar ->
            val perms = effectiveCalendarPermissions(context.member, calendar)
            if (CalendarPermission.READ in perms) {
                CalendarWithPermissions(calendar = calendar, effectivePermissions = perms)
            } else {
                null
            }
        }
    }

    fun getCalendar(context: AuthContext, calendarId: String): ServiceResult<CalendarWithPermissions> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.READ !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to access this calendar.")
        }
        return ServiceResult.Ok(CalendarWithPermissions(calendar = calendar, effectivePermissions = perms))
    }

    fun createCalendar(
        context: AuthContext,
        name: String,
        description: String,
        color: String,
        timezone: String?,
    ): ServiceResult<CalendarWithPermissions> {
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot create calendars.")
        }
        val cleanName = name.trim()
        val cleanDesc = description.trim()
        val cleanColor = color.trim().ifBlank { DEFAULT_CALENDAR_COLOR }
        val cleanTz = (timezone?.takeIf { it.isNotBlank() } ?: context.family.timezone).trim()
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Calendar name must be between 1 and 80 characters.")
        }
        if (cleanDesc.length > 500) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Calendar description must be at most 500 characters.")
        }
        if (!HEX_COLOR_REGEX.matches(cleanColor)) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Color must be a valid hex color (e.g. #3b82f6).")
        }
        val now = clock()
        val calendar = CalendarRecord(
            id = UUID.randomUUID().toString(),
            familyId = context.family.id,
            name = cleanName,
            description = cleanDesc,
            color = cleanColor,
            timezone = cleanTz,
            ownerMemberId = context.member.id,
            isArchived = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        repository.createCalendar(calendar)
        audit(context.family.id, context.member.id, "calendar.created", "Created calendar ${calendar.name}", now)
        return ServiceResult.Ok(
            CalendarWithPermissions(
                calendar = calendar,
                effectivePermissions = effectiveCalendarPermissions(context.member, calendar),
            ),
        )
    }

    fun updateCalendar(
        context: AuthContext,
        calendarId: String,
        name: String?,
        description: String?,
        color: String?,
        timezone: String?,
        isArchived: Boolean?,
    ): ServiceResult<CalendarWithPermissions> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.MANAGE_SHARING !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to update this calendar.")
        }
        val cleanName = (name ?: calendar.name).trim()
        val cleanDesc = (description ?: calendar.description).trim()
        val cleanColor = (color ?: calendar.color).trim()
        val cleanTz = (timezone ?: calendar.timezone).trim()
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Calendar name must be between 1 and 80 characters.")
        }
        if (cleanDesc.length > 500) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Calendar description must be at most 500 characters.")
        }
        if (!HEX_COLOR_REGEX.matches(cleanColor)) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Color must be a valid hex color (e.g. #3b82f6).")
        }
        if (cleanTz.isEmpty() || cleanTz.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Timezone must be between 1 and 80 characters.")
        }
        val now = clock()
        val updated = repository.updateCalendar(
            calendarId = calendar.id,
            name = cleanName,
            description = cleanDesc,
            color = cleanColor,
            timezone = cleanTz,
            isArchived = isArchived ?: calendar.isArchived,
            nowEpochMs = now,
        ) ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        audit(context.family.id, context.member.id, "calendar.updated", "Updated calendar ${updated.name}", now)
        return ServiceResult.Ok(
            CalendarWithPermissions(
                calendar = updated,
                effectivePermissions = effectiveCalendarPermissions(context.member, updated),
            ),
        )
    }

    fun deleteCalendar(context: AuthContext, calendarId: String): ServiceResult<Unit> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val canDelete = context.member.role == MemberRole.OWNER ||
            context.member.role == MemberRole.ADMIN ||
            calendar.ownerMemberId == context.member.id
        if (!canDelete) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to delete this calendar.")
        }
        val deleted = repository.deleteCalendar(calendar.id)
        if (!deleted) {
            return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        }
        audit(context.family.id, context.member.id, "calendar.deleted", "Deleted calendar ${calendar.name}", clock())
        return ServiceResult.Ok(Unit)
    }

    fun listCalendarShares(context: AuthContext, calendarId: String): ServiceResult<List<CalendarShareDetail>> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.MANAGE_SHARING !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to manage sharing for this calendar.")
        }
        val shares = repository.listCalendarShares(calendar.id).mapNotNull { share ->
            val member = repository.findMemberById(share.memberId) ?: return@mapNotNull null
            CalendarShareDetail(share = share, member = member)
        }
        return ServiceResult.Ok(shares)
    }

    fun upsertCalendarShare(
        context: AuthContext,
        calendarId: String,
        targetMemberId: String,
        permissionNames: List<String>,
    ): ServiceResult<CalendarShareDetail> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.MANAGE_SHARING !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to manage sharing for this calendar.")
        }
        val targetMember = repository.findMemberById(targetMemberId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        if (targetMember.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "Member not found.")
        }
        if (permissionNames.isEmpty()) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "At least one permission is required.")
        }
        val parsedPermissions = mutableSetOf<CalendarPermission>()
        for (raw in permissionNames) {
            val parsed = runCatching { CalendarPermission.valueOf(raw.trim().uppercase()) }.getOrNull()
                ?: return ServiceResult.Error(400, "VALIDATION_ERROR", "Invalid permission '$raw'.")
            parsedPermissions.add(parsed)
        }
        if (targetMember.role == MemberRole.VIEWER && parsedPermissions.any { it != CalendarPermission.READ }) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "VIEWER members can only be granted READ permission.")
        }
        // Any non-empty share grants READ so the member can view the calendar they have permissions on.
        parsedPermissions.add(CalendarPermission.READ)

        val now = clock()
        val stored = repository.upsertCalendarShare(
            CalendarShareRecord(
                calendarId = calendar.id,
                memberId = targetMember.id,
                permissions = parsedPermissions,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            ),
        )
        audit(
            context.family.id,
            context.member.id,
            "calendar.share_updated",
            "Shared calendar ${calendar.id} with ${targetMember.id} (${parsedPermissions.joinToString(",")})",
            now,
        )
        return ServiceResult.Ok(CalendarShareDetail(share = stored, member = targetMember))
    }

    fun deleteCalendarShare(
        context: AuthContext,
        calendarId: String,
        targetMemberId: String,
    ): ServiceResult<Unit> {
        val calendar = repository.findCalendarById(calendarId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "Calendar not found.")
        val perms = effectiveCalendarPermissions(context.member, calendar)
        if (CalendarPermission.MANAGE_SHARING !in perms) {
            return ServiceResult.Error(403, "FORBIDDEN", "You do not have permission to manage sharing for this calendar.")
        }
        val deleted = repository.deleteCalendarShare(calendar.id, targetMemberId)
        if (!deleted) {
            return ServiceResult.Error(404, "NOT_FOUND", "Calendar share not found.")
        }
        audit(
            context.family.id,
            context.member.id,
            "calendar.share_removed",
            "Removed share on calendar ${calendar.id} for member $targetMemberId",
            clock(),
        )
        return ServiceResult.Ok(Unit)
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
        const val DEFAULT_INVITE_EXPIRY_HOURS = 72
        const val MAX_INVITE_EXPIRY_HOURS = 720
        const val DEFAULT_CALENDAR_COLOR = "#3b82f6"
        private val HEX_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}$")
    }
}
