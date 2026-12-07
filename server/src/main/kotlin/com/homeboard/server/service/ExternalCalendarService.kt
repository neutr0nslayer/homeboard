package com.homeboard.server.service

import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.ExternalCalendarEventRecord
import com.homeboard.server.data.ExternalCalendarRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.SyncRunRecord
import com.homeboard.server.ical.FetchResult
import com.homeboard.server.ical.HttpIcalFeedFetcher
import com.homeboard.server.ical.IcalFeedFetcher
import com.homeboard.server.ical.IcalUrlValidator
import com.homeboard.server.ical.IcsParseResult
import com.homeboard.server.ical.IcsParser
import com.homeboard.server.security.AesGcmSecretEncryptor
import com.homeboard.server.security.SecretEncryptor
import java.util.UUID

data class FeedStatusDetail(
    val feed: ExternalCalendarRecord,
    val recentRuns: List<SyncRunRecord>,
)

class ExternalCalendarService(
    private val repository: HomeBoardRepository,
    private val secretEncryptor: SecretEncryptor = AesGcmSecretEncryptor(),
    private val fetcher: IcalFeedFetcher = HttpIcalFeedFetcher(),
    private val urlValidator: (String, Boolean) -> String? = { url, allowHttp ->
        IcalUrlValidator.validate(url, allowHttp)
    },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    fun listFeeds(context: AuthContext): List<ExternalCalendarRecord> =
        repository.listExternalCalendars(context.family.id)

    fun createFeed(
        context: AuthContext,
        name: String,
        feedUrl: String,
        color: String,
        targetCalendarId: String?,
        syncIntervalMinutes: Int,
        allowInsecureHttp: Boolean,
    ): ServiceResult<ExternalCalendarRecord> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can manage external calendar feeds.")
        }
        val cleanName = name.trim()
        val cleanColor = color.trim().ifBlank { "#10b981" }
        if (cleanName.isEmpty() || cleanName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Feed name must be between 1 and 80 characters.")
        }
        if (!HEX_COLOR_REGEX.matches(cleanColor)) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Color must be a valid hex color (e.g. #10b981).")
        }
        val urlErr = urlValidator(feedUrl.trim(), allowInsecureHttp)
        if (urlErr != null) {
            return ServiceResult.Error(400, "INVALID_FEED_URL", urlErr)
        }
        if (!targetCalendarId.isNullOrBlank()) {
            val cal = repository.findCalendarById(targetCalendarId)
            if (cal == null || cal.familyId != context.family.id) {
                return ServiceResult.Error(404, "NOT_FOUND", "Target calendar not found.")
            }
        }

        val now = clock()
        val feed = ExternalCalendarRecord(
            id = UUID.randomUUID().toString(),
            familyId = context.family.id,
            name = cleanName,
            encryptedUrl = secretEncryptor.encrypt(feedUrl.trim()),
            color = cleanColor,
            targetCalendarId = targetCalendarId?.takeIf { it.isNotBlank() },
            syncIntervalMinutes = syncIntervalMinutes.coerceIn(5, 1440),
            allowInsecureHttp = allowInsecureHttp,
            createdByMemberId = context.member.id,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        repository.createExternalCalendar(feed)
        audit(context.family.id, context.member.id, "external_feed.created", "Added external calendar feed '${feed.name}'", now)
        return ServiceResult.Ok(feed)
    }

    fun updateFeed(
        context: AuthContext,
        feedId: String,
        name: String?,
        feedUrl: String?,
        color: String?,
        targetCalendarId: String?,
        syncIntervalMinutes: Int?,
        allowInsecureHttp: Boolean?,
    ): ServiceResult<ExternalCalendarRecord> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can manage external calendar feeds.")
        }
        val existing = repository.findExternalCalendarById(feedId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        if (existing.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        }

        val nextName = (name ?: existing.name).trim()
        val nextColor = (color ?: existing.color).trim()
        val nextAllowHttp = allowInsecureHttp ?: existing.allowInsecureHttp
        if (nextName.isEmpty() || nextName.length > 80) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Feed name must be between 1 and 80 characters.")
        }
        if (!HEX_COLOR_REGEX.matches(nextColor)) {
            return ServiceResult.Error(400, "VALIDATION_ERROR", "Color must be a valid hex color.")
        }

        val nextEncryptedUrl = if (!feedUrl.isNullOrBlank()) {
            val urlErr = urlValidator(feedUrl.trim(), nextAllowHttp)
            if (urlErr != null) {
                return ServiceResult.Error(400, "INVALID_FEED_URL", urlErr)
            }
            secretEncryptor.encrypt(feedUrl.trim())
        } else {
            existing.encryptedUrl
        }

        val now = clock()
        val updated = existing.copy(
            name = nextName,
            encryptedUrl = nextEncryptedUrl,
            color = nextColor,
            targetCalendarId = targetCalendarId ?: existing.targetCalendarId,
            syncIntervalMinutes = (syncIntervalMinutes ?: existing.syncIntervalMinutes).coerceIn(5, 1440),
            allowInsecureHttp = nextAllowHttp,
            updatedAtEpochMs = now,
        )
        repository.updateExternalCalendar(updated)
        audit(context.family.id, context.member.id, "external_feed.updated", "Updated external calendar feed '${updated.name}'", now)
        return ServiceResult.Ok(updated)
    }

    fun deleteFeed(context: AuthContext, feedId: String): ServiceResult<Unit> {
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can delete external calendar feeds.")
        }
        val existing = repository.findExternalCalendarById(feedId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        if (existing.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        }
        repository.deleteExternalCalendar(existing.id)
        audit(context.family.id, context.member.id, "external_feed.deleted", "Removed external calendar feed '${existing.name}'", clock())
        return ServiceResult.Ok(Unit)
    }

    fun getFeedStatus(context: AuthContext, feedId: String): ServiceResult<FeedStatusDetail> {
        val existing = repository.findExternalCalendarById(feedId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        if (existing.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        }
        return ServiceResult.Ok(
            FeedStatusDetail(
                feed = existing,
                recentRuns = repository.listSyncRuns(existing.id, 20),
            ),
        )
    }

    fun syncFeed(context: AuthContext?, feedId: String): ServiceResult<SyncRunRecord> {
        if (context != null && context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owners or admins can trigger feed sync.")
        }
        val feed = repository.findExternalCalendarById(feedId)
            ?: return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        if (context != null && feed.familyId != context.family.id) {
            return ServiceResult.Error(404, "NOT_FOUND", "External calendar feed not found.")
        }

        val startedAt = clock()
        val rawUrl = runCatching { secretEncryptor.decrypt(feed.encryptedUrl) }.getOrNull()
        if (rawUrl == null) {
            val run = recordFailure(feed, startedAt, "Unable to decrypt stored feed URL.")
            return ServiceResult.Ok(run)
        }

        return when (val fetched = fetcher.fetch(rawUrl, feed.allowInsecureHttp, feed.etag, feed.lastModified)) {
            is FetchResult.NotModified -> {
                val finishedAt = clock()
                val updated = feed.copy(
                    lastSyncAtEpochMs = finishedAt,
                    lastSyncStatus = "OK",
                    lastError = null,
                    updatedAtEpochMs = finishedAt,
                )
                repository.updateExternalCalendar(updated)
                val run = SyncRunRecord(
                    id = UUID.randomUUID().toString(),
                    feedId = feed.id,
                    startedAtEpochMs = startedAt,
                    finishedAtEpochMs = finishedAt,
                    status = "NOT_MODIFIED",
                )
                repository.recordSyncRun(run)
                ServiceResult.Ok(run)
            }

            is FetchResult.Failure -> {
                val run = recordFailure(feed, startedAt, fetched.safeMessage)
                ServiceResult.Ok(run)
            }

            is FetchResult.Success -> {
                when (val parsed = IcsParser.parse(fetched.body)) {
                    is IcsParseResult.Error -> {
                        val run = recordFailure(feed, startedAt, parsed.message)
                        ServiceResult.Ok(run)
                    }

                    is IcsParseResult.Ok -> {
                        val finishedAt = clock()
                        val activeKeys = mutableSetOf<Pair<String, String>>()
                        var upserted = 0
                        for (ev in parsed.events) {
                            activeKeys.add(ev.uid to ev.recurrenceId)
                            repository.upsertExternalCalendarEvent(
                                ExternalCalendarEventRecord(
                                    id = UUID.randomUUID().toString(),
                                    feedId = feed.id,
                                    uid = ev.uid,
                                    recurrenceId = ev.recurrenceId,
                                    title = ev.title,
                                    description = ev.description,
                                    location = ev.location,
                                    startAtEpochMs = ev.startAtEpochMs,
                                    endAtEpochMs = ev.endAtEpochMs,
                                    allDay = ev.allDay,
                                    timezone = ev.timezone,
                                    recurrenceRule = ev.recurrenceRule,
                                    excludedOccurrenceStarts = ev.excludedOccurrenceStarts,
                                    status = ev.status,
                                    isTombstoned = ev.status == "CANCELLED",
                                    updatedAtEpochMs = finishedAt,
                                ),
                            )
                            upserted++
                        }
                        val removed = repository.tombstoneMissingExternalEvents(feed.id, activeKeys, finishedAt)
                        repository.updateExternalCalendar(
                            feed.copy(
                                etag = fetched.etag ?: feed.etag,
                                lastModified = fetched.lastModified ?: feed.lastModified,
                                lastSyncAtEpochMs = finishedAt,
                                lastSyncStatus = "OK",
                                lastError = null,
                                updatedAtEpochMs = finishedAt,
                            ),
                        )
                        val run = SyncRunRecord(
                            id = UUID.randomUUID().toString(),
                            feedId = feed.id,
                            startedAtEpochMs = startedAt,
                            finishedAtEpochMs = finishedAt,
                            status = "OK",
                            eventsUpserted = upserted,
                            eventsRemoved = removed,
                        )
                        repository.recordSyncRun(run)
                        audit(
                            feed.familyId,
                            context?.member?.id,
                            "external_feed.synced",
                            "Synced feed '${feed.name}' ($upserted upserted, $removed removed)",
                            finishedAt,
                        )
                        ServiceResult.Ok(run)
                    }
                }
            }
        }
    }

    private fun recordFailure(feed: ExternalCalendarRecord, startedAt: Long, safeMessage: String): SyncRunRecord {
        val finishedAt = clock()
        repository.updateExternalCalendar(
            feed.copy(
                lastSyncAtEpochMs = finishedAt,
                lastSyncStatus = "ERROR",
                lastError = safeMessage,
                updatedAtEpochMs = finishedAt,
            ),
        )
        val run = SyncRunRecord(
            id = UUID.randomUUID().toString(),
            feedId = feed.id,
            startedAtEpochMs = startedAt,
            finishedAtEpochMs = finishedAt,
            status = "ERROR",
            errorMessage = safeMessage,
        )
        repository.recordSyncRun(run)
        return run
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
        private val HEX_COLOR_REGEX = Regex("^#[0-9a-fA-F]{6}$")
    }
}
