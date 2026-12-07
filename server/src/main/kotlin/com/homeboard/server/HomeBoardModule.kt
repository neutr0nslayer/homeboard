package com.homeboard.server

import com.homeboard.server.data.AuditLogRecord
import com.homeboard.server.data.BrowserDeviceRecord
import com.homeboard.server.data.EventRecord
import com.homeboard.server.data.ExternalCalendarRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.data.InvitationRecord
import com.homeboard.server.data.MemberRecord
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.SyncRunRecord
import com.homeboard.server.realtime.RealtimeHub
import com.homeboard.server.service.AuthContext
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.CalendarShareDetail
import com.homeboard.server.service.CalendarWithPermissions
import com.homeboard.server.service.BackupService
import com.homeboard.server.service.DashboardService
import com.homeboard.server.service.EventService
import com.homeboard.server.service.ExpandedEventOccurrence
import com.homeboard.server.service.ExternalCalendarService
import com.homeboard.server.service.FamilyCalendarService
import com.homeboard.server.service.IssuedSession
import com.homeboard.server.service.ServiceResult
import com.homeboard.server.web.ContentTypeResolver
import com.homeboard.server.web.EmptyWebAssetProvider
import com.homeboard.server.web.WebAssetProvider
import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.request.userAgent
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import kotlinx.serialization.json.Json
import java.net.URI
import kotlin.time.Duration.Companion.seconds

private const val SESSION_COOKIE_NAME = "homeboard_session"
private const val CSRF_HEADER_NAME = "X-CSRF-Token"

fun Application.homeBoardModule(
    config: ServerConfig,
    startedAtEpochMs: Long = System.currentTimeMillis(),
    repository: HomeBoardRepository = InMemoryHomeBoardRepository(),
    authService: AuthService = AuthService(repository),
    familyCalendarService: FamilyCalendarService = FamilyCalendarService(repository, authService),
    eventService: EventService = EventService(repository, familyCalendarService),
    externalCalendarService: ExternalCalendarService = ExternalCalendarService(repository),
    dashboardService: DashboardService = DashboardService(repository),
    backupService: BackupService = BackupService(repository),
    realtimeHub: RealtimeHub = RealtimeHub(),
    webAssetProvider: WebAssetProvider = EmptyWebAssetProvider,
) {
    install(WebSockets) {
        pingPeriod = 20.seconds
        timeout = 30.seconds
        maxFrameSize = 64 * 1024L
        masking = false
    }
    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("X-Frame-Options", "DENY")
        header("Referrer-Policy", "no-referrer")
        header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'",
        )
    }

    install(ContentNegotiation) {
        json(
            Json {
                encodeDefaults = true
                ignoreUnknownKeys = true
            },
        )
    }

    install(StatusPages) {
        exception<BadRequestException> { call, _ ->
            call.respondApiError(HttpStatusCode.BadRequest, "BAD_REQUEST", "Invalid request body.")
        }
        status(HttpStatusCode.NotFound) { call, status ->
            if (call.request.path().startsWith("/api/")) {
                call.respondApiError(status, "NOT_FOUND", "The requested resource was not found.")
            }
        }
        exception<Throwable> { call, _ ->
            call.respondApiError(
                HttpStatusCode.InternalServerError,
                "INTERNAL_ERROR",
                "An unexpected server error occurred.",
            )
        }
    }

    routing {
        route("/api/v1") {
            get("/health") {
                val now = System.currentTimeMillis()
                val uptimeSeconds = ((now - startedAtEpochMs) / 1000L).coerceAtLeast(0L)
                call.respond(
                    HealthResponse(
                        status = "ok",
                        service = "homeboard",
                        version = config.appVersion,
                        uptimeSeconds = uptimeSeconds,
                        timestampEpochMs = now,
                    ),
                )
            }

            get("/server/info") {
                val now = System.currentTimeMillis()
                val uptimeSeconds = ((now - startedAtEpochMs) / 1000L).coerceAtLeast(0L)
                call.respond(
                    ServerInfoResponse(
                        name = "HomeBoard",
                        version = config.appVersion,
                        deviceName = config.deviceName,
                        port = config.port,
                        uptimeSeconds = uptimeSeconds,
                        initialized = authService.isInitialized(),
                    ),
                )
            }

            post("/setup/initialize") {
                if (!call.validateSameOrigin()) return@post
                val req = call.receive<SetupInitializeRequest>()
                when (
                    val result = authService.initializeSetup(
                        familyName = req.familyName,
                        ownerDisplayName = req.displayName,
                        ownerEmail = req.email,
                        password = req.password,
                        timezone = req.timezone,
                        deviceName = req.deviceName,
                        userAgent = call.request.userAgent().orEmpty(),
                    )
                ) {
                    is ServiceResult.Ok -> {
                        call.setSessionCookie(result.value.rawToken)
                        call.respond(HttpStatusCode.Created, result.value.toResponse())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/auth/login") {
                if (!call.validateSameOrigin()) return@post
                val req = call.receive<LoginRequest>()
                val clientKey = call.request.origin.remoteHost
                when (
                    val result = authService.login(
                        clientKey = clientKey,
                        email = req.email,
                        password = req.password,
                        deviceName = req.deviceName,
                        userAgent = call.request.userAgent().orEmpty(),
                    )
                ) {
                    is ServiceResult.Ok -> {
                        call.setSessionCookie(result.value.rawToken)
                        call.respond(HttpStatusCode.OK, result.value.toResponse())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/pairing/claim") {
                if (!call.validateSameOrigin()) return@post
                val req = call.receive<PairingClaimRequest>()
                val clientKey = call.request.origin.remoteHost
                when (
                    val result = authService.claimPairingCode(
                        clientKey = clientKey,
                        code = req.code,
                        email = req.email,
                        password = req.password,
                        deviceName = req.deviceName,
                        userAgent = call.request.userAgent().orEmpty(),
                    )
                ) {
                    is ServiceResult.Ok -> {
                        call.setSessionCookie(result.value.rawToken, result.value.context.session.displayOnly)
                        call.respond(HttpStatusCode.OK, result.value.toResponse())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/pairing/code") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                if (auth.member.role != MemberRole.OWNER && auth.member.role != MemberRole.ADMIN) {
                    call.respondApiError(
                        HttpStatusCode.Forbidden,
                        "FORBIDDEN",
                        "Only owners or admins can generate pairing codes.",
                    )
                    return@post
                }
                val req = runCatching { call.receive<PairingCodeCreateRequest>() }.getOrElse { PairingCodeCreateRequest() }
                when (val result = authService.generatePairingCode(auth.member.id, displayOnly = req.displayOnly)) {
                    is ServiceResult.Ok -> {
                        call.respond(
                            HttpStatusCode.Created,
                            PairingCodeResponse(
                                code = result.value.code,
                                expiresAtEpochMs = result.value.expiresAtEpochMs,
                                expiresInSeconds = result.value.expiresInSeconds,
                                displayOnly = result.value.displayOnly,
                            ),
                        )
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/auth/me") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                call.respond(auth.toResponse())
            }

            post("/auth/logout") {
                val auth = call.requireAuthenticatedMutation(authService, allowDisplayOnly = true) ?: return@post
                authService.logout(auth)
                call.clearSessionCookie()
                call.respond(OkResponse(ok = true))
            }

            post("/auth/sessions/revoke-all") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                when (val result = authService.revokeAllSessions(auth)) {
                    is ServiceResult.Ok -> {
                        call.clearSessionCookie()
                        call.respond(RevokeAllResponse(revokedSessions = result.value))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/devices") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val devices = authService.listDevices().map { it.toDto(currentDeviceId = auth.device.id) }
                call.respond(DevicesListResponse(devices = devices))
            }

            patch("/devices/{deviceId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val deviceId = call.parameters["deviceId"].orEmpty()
                val req = call.receive<RenameDeviceRequest>()
                when (val result = authService.renameDevice(auth, deviceId, req.name)) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto(currentDeviceId = auth.device.id))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/devices/{deviceId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val deviceId = call.parameters["deviceId"].orEmpty()
                when (val result = authService.revokeDevice(auth, deviceId)) {
                    is ServiceResult.Ok -> {
                        if (deviceId == auth.device.id) {
                            call.clearSessionCookie()
                        }
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            // Family and membership (Milestone 3)
            get("/family") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = familyCalendarService.getFamily(auth)) {
                    is ServiceResult.Ok -> call.respond(
                        FamilyDto(
                            id = result.value.id,
                            name = result.value.name,
                            timezone = result.value.timezone,
                        ),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/family") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val req = call.receive<UpdateFamilyRequest>()
                when (val result = familyCalendarService.updateFamily(auth, req.name, req.timezone)) {
                    is ServiceResult.Ok -> call.respond(
                        FamilyDto(
                            id = result.value.id,
                            name = result.value.name,
                            timezone = result.value.timezone,
                        ),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/members") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val members = familyCalendarService.listMembers(auth).map { it.toDto() }
                call.respond(MembersListResponse(members = members))
            }

            patch("/members/{memberId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val memberId = call.parameters["memberId"].orEmpty()
                val req = call.receive<UpdateMemberRequest>()
                when (
                    val result = familyCalendarService.updateMember(
                        context = auth,
                        targetMemberId = memberId,
                        displayName = req.displayName,
                        roleName = req.role,
                        isActive = req.isActive,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/members/{memberId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val memberId = call.parameters["memberId"].orEmpty()
                when (val result = familyCalendarService.deleteMember(auth, memberId)) {
                    is ServiceResult.Ok -> call.respond(OkResponse(ok = true))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/invitations") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = familyCalendarService.listInvitations(auth)) {
                    is ServiceResult.Ok -> call.respond(
                        InvitationsListResponse(invitations = result.value.map { it.toDto() }),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/invitations") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val req = call.receive<CreateInvitationRequest>()
                when (
                    val result = familyCalendarService.createInvitation(
                        context = auth,
                        email = req.email,
                        displayName = req.displayName,
                        roleName = req.role,
                        expiresInHours = req.expiresInHours,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(
                        HttpStatusCode.Created,
                        CreateInvitationResponse(
                            invitation = result.value.invitation.toDto(),
                            inviteCode = result.value.inviteCode,
                        ),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/invitations/claim") {
                if (!call.validateSameOrigin()) return@post
                val req = call.receive<ClaimInvitationRequest>()
                val clientKey = call.request.origin.remoteHost
                when (
                    val result = familyCalendarService.claimInvitation(
                        clientKey = clientKey,
                        inviteCode = req.inviteCode,
                        password = req.password,
                        displayName = req.displayName,
                        deviceName = req.deviceName,
                        userAgent = call.request.userAgent().orEmpty(),
                    )
                ) {
                    is ServiceResult.Ok -> {
                        call.setSessionCookie(result.value.rawToken)
                        call.respond(HttpStatusCode.Created, result.value.toResponse())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            // Calendars and sharing (Milestone 3)
            get("/calendars") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val calendars = familyCalendarService.listCalendars(auth).map { it.toDto() }
                call.respond(CalendarsListResponse(calendars = calendars))
            }

            post("/calendars") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val req = call.receive<CreateCalendarRequest>()
                when (
                    val result = familyCalendarService.createCalendar(
                        context = auth,
                        name = req.name,
                        description = req.description,
                        color = req.color,
                        timezone = req.timezone,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(HttpStatusCode.Created, result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/calendars/{calendarId}") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val calendarId = call.parameters["calendarId"].orEmpty()
                when (val result = familyCalendarService.getCalendar(auth, calendarId)) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/calendars/{calendarId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val calendarId = call.parameters["calendarId"].orEmpty()
                val req = call.receive<UpdateCalendarRequest>()
                when (
                    val result = familyCalendarService.updateCalendar(
                        context = auth,
                        calendarId = calendarId,
                        name = req.name,
                        description = req.description,
                        color = req.color,
                        timezone = req.timezone,
                        isArchived = req.isArchived,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/calendars/{calendarId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val calendarId = call.parameters["calendarId"].orEmpty()
                when (val result = familyCalendarService.deleteCalendar(auth, calendarId)) {
                    is ServiceResult.Ok -> call.respond(OkResponse(ok = true))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/calendars/{calendarId}/shares") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val calendarId = call.parameters["calendarId"].orEmpty()
                when (val result = familyCalendarService.listCalendarShares(auth, calendarId)) {
                    is ServiceResult.Ok -> call.respond(
                        CalendarSharesListResponse(shares = result.value.map { it.toDto() }),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            put("/calendars/{calendarId}/shares/{memberId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@put
                val calendarId = call.parameters["calendarId"].orEmpty()
                val memberId = call.parameters["memberId"].orEmpty()
                val req = call.receive<UpsertCalendarShareRequest>()
                when (
                    val result = familyCalendarService.upsertCalendarShare(
                        context = auth,
                        calendarId = calendarId,
                        targetMemberId = memberId,
                        permissionNames = req.permissions,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/calendars/{calendarId}/shares/{memberId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val calendarId = call.parameters["calendarId"].orEmpty()
                val memberId = call.parameters["memberId"].orEmpty()
                when (val result = familyCalendarService.deleteCalendarShare(auth, calendarId, memberId)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "calendar.updated")
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            // Events (Milestone 4)
            get("/events") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val from = call.request.queryParameters["from"]?.toLongOrNull()
                val to = call.request.queryParameters["to"]?.toLongOrNull()
                if (from == null || to == null) {
                    call.respondApiError(
                        HttpStatusCode.BadRequest,
                        "VALIDATION_ERROR",
                        "Query parameters 'from' and 'to' (epoch milliseconds) are required.",
                    )
                    return@get
                }
                val calendarId = call.request.queryParameters["calendarId"]
                when (val result = eventService.listEvents(auth, from, to, calendarId)) {
                    is ServiceResult.Ok -> call.respond(EventsListResponse(events = result.value.map { it.toDto() }))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/calendars/{calendarId}/events") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val calendarId = call.parameters["calendarId"].orEmpty()
                val req = call.receive<CreateEventRequest>()
                when (
                    val result = eventService.createEvent(
                        context = auth,
                        calendarId = calendarId,
                        title = req.title,
                        description = req.description,
                        location = req.location,
                        startAtEpochMs = req.startAtEpochMs,
                        endAtEpochMs = req.endAtEpochMs,
                        allDay = req.allDay,
                        timezone = req.timezone,
                        colorOverride = req.colorOverride,
                        recurrenceRule = req.recurrenceRule,
                        attendeeMemberIds = req.attendeeMemberIds,
                        reminderMinutes = req.reminderMinutes,
                    )
                ) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastCalendarEvent(
                            familyId = auth.family.id,
                            calendarId = result.value.calendarId,
                            type = "event.created",
                            eventId = result.value.id,
                            repository = repository,
                            familyCalendarService = familyCalendarService,
                        )
                        call.respond(HttpStatusCode.Created, result.value.toDto())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/events/{eventId}") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val eventId = call.parameters["eventId"].orEmpty()
                when (val result = eventService.getEvent(auth, eventId)) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/events/{eventId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val eventId = call.parameters["eventId"].orEmpty()
                val req = call.receive<UpdateEventRequest>()
                when (
                    val result = eventService.updateEvent(
                        context = auth,
                        eventId = eventId,
                        expectedVersion = req.expectedVersion,
                        title = req.title,
                        description = req.description,
                        location = req.location,
                        startAtEpochMs = req.startAtEpochMs,
                        endAtEpochMs = req.endAtEpochMs,
                        allDay = req.allDay,
                        timezone = req.timezone,
                        colorOverride = req.colorOverride,
                        recurrenceRule = req.recurrenceRule,
                        attendeeMemberIds = req.attendeeMemberIds,
                        reminderMinutes = req.reminderMinutes,
                        scope = req.scope,
                        occurrenceStartEpochMs = req.occurrenceStartEpochMs,
                    )
                ) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastCalendarEvent(
                            familyId = auth.family.id,
                            calendarId = result.value.calendarId,
                            type = "event.updated",
                            eventId = result.value.id,
                            repository = repository,
                            familyCalendarService = familyCalendarService,
                        )
                        call.respond(result.value.toDto())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/events/{eventId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val eventId = call.parameters["eventId"].orEmpty()
                val scope = call.request.queryParameters["scope"] ?: "SERIES"
                val occurrenceStart = call.request.queryParameters["occurrenceStart"]?.toLongOrNull()
                when (val result = eventService.deleteEvent(auth, eventId, scope, occurrenceStart)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastCalendarEvent(
                            familyId = auth.family.id,
                            calendarId = result.value,
                            type = "event.deleted",
                            eventId = eventId,
                            repository = repository,
                            familyCalendarService = familyCalendarService,
                        )
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/audit-log") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
                val logs = eventService.listAuditLogs(auth, limit).map { it.toDto() }
                call.respond(AuditLogsListResponse(logs = logs))
            }

            // External iCal feeds (Milestone 5)
            get("/external-calendars") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val feeds = externalCalendarService.listFeeds(auth).map { it.toDto() }
                call.respond(ExternalCalendarsListResponse(feeds = feeds))
            }

            post("/external-calendars") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val req = call.receive<CreateExternalCalendarRequest>()
                when (
                    val result = externalCalendarService.createFeed(
                        context = auth,
                        name = req.name,
                        feedUrl = req.feedUrl,
                        color = req.color,
                        targetCalendarId = req.targetCalendarId,
                        syncIntervalMinutes = req.syncIntervalMinutes,
                        allowInsecureHttp = req.allowInsecureHttp,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(HttpStatusCode.Created, result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/external-calendars/{feedId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val feedId = call.parameters["feedId"].orEmpty()
                val req = call.receive<UpdateExternalCalendarRequest>()
                when (
                    val result = externalCalendarService.updateFeed(
                        context = auth,
                        feedId = feedId,
                        name = req.name,
                        feedUrl = req.feedUrl,
                        color = req.color,
                        targetCalendarId = req.targetCalendarId,
                        syncIntervalMinutes = req.syncIntervalMinutes,
                        allowInsecureHttp = req.allowInsecureHttp,
                    )
                ) {
                    is ServiceResult.Ok -> call.respond(result.value.toDto())
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/external-calendars/{feedId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val feedId = call.parameters["feedId"].orEmpty()
                when (val result = externalCalendarService.deleteFeed(auth, feedId)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "sync.completed")
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/external-calendars/{feedId}/sync") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val feedId = call.parameters["feedId"].orEmpty()
                when (val result = externalCalendarService.syncFeed(auth, feedId)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "sync.completed")
                        call.respond(result.value.toDto())
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/external-calendars/{feedId}/status") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                val feedId = call.parameters["feedId"].orEmpty()
                when (val result = externalCalendarService.getFeedStatus(auth, feedId)) {
                    is ServiceResult.Ok -> call.respond(
                        ExternalCalendarStatusResponse(
                            feed = result.value.feed.toDto(),
                            recentRuns = result.value.recentRuns.map { it.toDto() },
                        ),
                    )
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            // Tasks, Notes, Settings, and Weather (Milestone 6)
            get("/tasks") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = dashboardService.listTasks(auth)) {
                    is ServiceResult.Ok -> call.respond(TasksListResponse(tasks = result.value))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/tasks") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val req = call.receive<CreateTaskRequest>()
                when (val result = dashboardService.createTask(auth, req)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "task.updated")
                        call.respond(HttpStatusCode.Created, result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/tasks/{taskId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val taskId = call.parameters["taskId"].orEmpty()
                val req = call.receive<UpdateTaskRequest>()
                when (val result = dashboardService.updateTask(auth, taskId, req)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "task.updated")
                        call.respond(result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/tasks/{taskId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val taskId = call.parameters["taskId"].orEmpty()
                when (val result = dashboardService.deleteTask(auth, taskId)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "task.updated")
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/notes") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = dashboardService.listNotes(auth)) {
                    is ServiceResult.Ok -> call.respond(NotesListResponse(notes = result.value))
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/notes") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val req = call.receive<CreateNoteRequest>()
                when (val result = dashboardService.createNote(auth, req)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "note.updated")
                        call.respond(HttpStatusCode.Created, result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/notes/{noteId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val noteId = call.parameters["noteId"].orEmpty()
                val req = call.receive<UpdateNoteRequest>()
                when (val result = dashboardService.updateNote(auth, noteId, req)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "note.updated")
                        call.respond(result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            delete("/notes/{noteId}") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@delete
                val noteId = call.parameters["noteId"].orEmpty()
                when (val result = dashboardService.deleteNote(auth, noteId)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "note.updated")
                        call.respond(OkResponse(ok = true))
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/settings") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = dashboardService.getSettings(auth)) {
                    is ServiceResult.Ok -> call.respond(result.value)
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            patch("/settings") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@patch
                val req = call.receive<UpdateAppSettingsRequest>()
                when (val result = dashboardService.updateSettings(auth, req)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "settings.updated")
                        call.respond(result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            get("/weather") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = dashboardService.getWeather(auth)) {
                    is ServiceResult.Ok -> call.respond(result.value)
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            // Milestone 7: Owner-only Backup & Restore (secrets excluded)
            get("/backup/export") {
                val auth = call.requireAuthenticated(authService) ?: return@get
                when (val result = backupService.exportBackup(auth)) {
                    is ServiceResult.Ok -> call.respond(result.value)
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }

            post("/backup/restore") {
                val auth = call.requireAuthenticatedMutation(authService) ?: return@post
                val payload = call.receive<BackupPayloadDto>()
                when (val result = backupService.restoreBackup(auth, payload)) {
                    is ServiceResult.Ok -> {
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "calendar.updated")
                        realtimeHub.broadcastFamilyEvent(auth.family.id, "settings.updated")
                        call.respond(result.value)
                    }
                    is ServiceResult.Error -> call.respondServiceError(result)
                }
            }
        }

        // Authenticated WebSocket live updates (Milestone 4)
        webSocket("/ws") {
            val origin = call.request.header(HttpHeaders.Origin)
            if (origin != null) {
                val expectedHost = call.request.header(HttpHeaders.Host)
                    ?: call.request.origin.let { o ->
                        if (o.serverPort == 80 || o.serverPort == 443) o.serverHost else "${o.serverHost}:${o.serverPort}"
                    }
                val originHostPort = runCatching {
                    val uri = URI(origin)
                    if (uri.port != -1) "${uri.host}:${uri.port}" else uri.host
                }.getOrNull()
                if (originHostPort == null || !originHostPort.equals(expectedHost, ignoreCase = true)) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Cross-origin WebSocket rejected"))
                    return@webSocket
                }
            }

            val token = call.request.cookies[SESSION_COOKIE_NAME]
            val auth = authService.authenticateSession(token)
            if (auth == null) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
                return@webSocket
            }

            val clientId = realtimeHub.register(auth.family.id, auth.member.id, this)
            try {
                for (frame in incoming) {
                    // Keep connection open; client messages are ignored (server-push channel)
                }
            } finally {
                realtimeHub.unregister(clientId)
            }
        }

        // Static React SPA serving from compiled web assets
        get("/") {
            call.respondWebAssetOrFallback(webAssetProvider, "index.html", config)
        }
        get("/{path...}") {
            val rawPath = call.parameters.getAll("path")?.joinToString("/").orEmpty()
            if (rawPath.startsWith("api/")) {
                call.respondApiError(HttpStatusCode.NotFound, "NOT_FOUND", "The requested API endpoint was not found.")
                return@get
            }
            val safePath = ContentTypeResolver.sanitizeRelativePath(rawPath)
            if (safePath == null) {
                call.respondApiError(HttpStatusCode.BadRequest, "INVALID_PATH", "Invalid asset path.")
                return@get
            }
            val asset = webAssetProvider.open(safePath)
            if (asset != null) {
                call.respondBytes(asset.bytes, ContentType.parse(asset.contentType))
            } else if (!safePath.contains('.')) {
                // SPA client-side route fallback (e.g., /pair, /setup, /devices)
                call.respondWebAssetOrFallback(webAssetProvider, "index.html", config)
            } else {
                call.respond(HttpStatusCode.NotFound)
            }
        }
    }
}

private suspend fun ApplicationCall.respondWebAssetOrFallback(
    provider: WebAssetProvider,
    path: String,
    config: ServerConfig,
) {
    val asset = provider.open(path)
    if (asset != null) {
        respondBytes(asset.bytes, ContentType.parse(asset.contentType))
    } else {
        respondText(
            text = """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1" />
                  <title>HomeBoard</title>
                  <style>
                    body { font-family: system-ui, sans-serif; background: #0f172a; color: #f8fafc; display: grid; place-items: center; min-height: 100vh; margin: 0; }
                    .card { background: #1e293b; padding: 2rem; border-radius: 12px; max-width: 480px; box-shadow: 0 10px 30px rgba(0,0,0,.35); }
                    h1 { margin-top: 0; }
                    code { background: #0f172a; padding: 0.2rem 0.4rem; border-radius: 4px; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <h1>HomeBoard Server Running</h1>
                    <p>Embedded Ktor server is online on port <code>${config.port}</code>.</p>
                    <p>Web UI assets are not bundled yet. Build <code>web/</code> and copy to Android assets.</p>
                    <p>Health check: <code>/api/v1/health</code></p>
                  </div>
                </body>
                </html>
            """.trimIndent(),
            contentType = ContentType.Text.Html,
        )
    }
}

private suspend fun ApplicationCall.validateSameOrigin(): Boolean {
    val origin = request.header(HttpHeaders.Origin) ?: return true
    val expectedHost = request.header(HttpHeaders.Host)
        ?: request.origin.let { o ->
            if (o.serverPort == 80 || o.serverPort == 443) o.serverHost else "${o.serverHost}:${o.serverPort}"
        }
    val originHostPort = runCatching {
        val uri = URI(origin)
        if (uri.port != -1) "${uri.host}:${uri.port}" else uri.host
    }.getOrNull()
    if (originHostPort == null || !originHostPort.equals(expectedHost, ignoreCase = true)) {
        respondApiError(HttpStatusCode.Forbidden, "INVALID_ORIGIN", "Cross-origin requests are not allowed.")
        return false
    }
    return true
}

private suspend fun ApplicationCall.requireAuthenticated(authService: AuthService): AuthContext? {
    val token = request.cookies[SESSION_COOKIE_NAME]
    val auth = authService.authenticateSession(token)
    if (auth == null) {
        respondApiError(HttpStatusCode.Unauthorized, "UNAUTHORIZED", "Authentication is required.")
        return null
    }
    return auth
}

private suspend fun ApplicationCall.requireAuthenticatedMutation(
    authService: AuthService,
    allowDisplayOnly: Boolean = false,
): AuthContext? {
    if (!validateSameOrigin()) return null
    val auth = requireAuthenticated(authService) ?: return null
    val csrfHeader = request.header(CSRF_HEADER_NAME)
    if (csrfHeader == null || csrfHeader != auth.session.csrfToken) {
        respondApiError(HttpStatusCode.Forbidden, "INVALID_CSRF_TOKEN", "Missing or invalid CSRF token.")
        return null
    }
    if (!allowDisplayOnly && auth.session.displayOnly) {
        respondApiError(
            HttpStatusCode.Forbidden,
            "DISPLAY_READ_ONLY",
            "This display device has read-only access.",
        )
        return null
    }
    return auth
}

private fun ApplicationCall.setSessionCookie(rawToken: String, displayOnly: Boolean = false) {
    val ttlMs = if (displayOnly) AuthService.DISPLAY_SESSION_TTL_MS else AuthService.SESSION_TTL_MS
    response.cookies.append(
        Cookie(
            name = SESSION_COOKIE_NAME,
            value = rawToken,
            httpOnly = true,
            path = "/",
            maxAge = (ttlMs / 1000L).toInt(),
            extensions = mapOf("SameSite" to "Lax"),
        ),
    )
}

private fun ApplicationCall.clearSessionCookie() {
    response.cookies.append(
        Cookie(
            name = SESSION_COOKIE_NAME,
            value = "",
            httpOnly = true,
            path = "/",
            maxAge = 0,
            extensions = mapOf("SameSite" to "Lax"),
        ),
    )
}

private suspend fun ApplicationCall.respondApiError(status: HttpStatusCode, code: String, message: String) {
    respond(status, ApiErrorResponse(error = ApiErrorBody(code = code, message = message)))
}

private suspend fun ApplicationCall.respondServiceError(error: ServiceResult.Error) {
    respondApiError(HttpStatusCode.fromValue(error.httpStatus), error.code, error.message)
}

private fun IssuedSession.toResponse(): AuthSessionResponse = context.toResponse()

private fun AuthContext.toResponse(): AuthSessionResponse = AuthSessionResponse(
    family = FamilyDto(id = family.id, name = family.name, timezone = family.timezone),
    member = member.toDto(),
    device = device.toDto(currentDeviceId = device.id),
    csrfToken = session.csrfToken,
    displayOnly = session.displayOnly,
)

private fun MemberRecord.toDto(): MemberDto = MemberDto(
    id = id,
    email = email,
    displayName = displayName,
    role = role.name,
    isActive = isActive,
)

private fun InvitationRecord.toDto(): InvitationDto = InvitationDto(
    id = id,
    email = email,
    displayName = displayName,
    role = role.name,
    createdAtEpochMs = createdAtEpochMs,
    expiresAtEpochMs = expiresAtEpochMs,
    claimedAtEpochMs = claimedAtEpochMs,
)

private fun CalendarWithPermissions.toDto(): CalendarDto = CalendarDto(
    id = calendar.id,
    name = calendar.name,
    description = calendar.description,
    color = calendar.color,
    timezone = calendar.timezone,
    ownerMemberId = calendar.ownerMemberId,
    isArchived = calendar.isArchived,
    permissions = effectivePermissions.map { it.name }.sorted(),
    createdAtEpochMs = calendar.createdAtEpochMs,
    updatedAtEpochMs = calendar.updatedAtEpochMs,
)

private fun CalendarShareDetail.toDto(): CalendarShareDto = CalendarShareDto(
    calendarId = share.calendarId,
    memberId = share.memberId,
    memberDisplayName = member.displayName,
    memberEmail = member.email,
    memberRole = member.role.name,
    permissions = share.permissions.map { it.name }.sorted(),
    createdAtEpochMs = share.createdAtEpochMs,
    updatedAtEpochMs = share.updatedAtEpochMs,
)

private fun EventRecord.toDto(): EventDto = EventDto(
    id = id,
    calendarId = calendarId,
    title = title,
    description = description,
    location = location,
    startAtEpochMs = startAtEpochMs,
    endAtEpochMs = endAtEpochMs,
    occurrenceStartEpochMs = startAtEpochMs,
    occurrenceEndEpochMs = endAtEpochMs,
    isRecurringInstance = !recurrenceRule.isNullOrBlank(),
    allDay = allDay,
    timezone = timezone,
    colorOverride = colorOverride,
    recurrenceRule = recurrenceRule,
    attendeeMemberIds = attendeeMemberIds,
    reminderMinutes = reminderMinutes,
    sourceType = sourceType,
    creatorMemberId = creatorMemberId,
    lastEditorMemberId = lastEditorMemberId,
    version = version,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

private fun ExpandedEventOccurrence.toDto(): EventDto = event.toDto().copy(
    occurrenceStartEpochMs = occurrenceStartEpochMs,
    occurrenceEndEpochMs = occurrenceEndEpochMs,
    isRecurringInstance = isRecurringInstance,
)

private fun AuditLogRecord.toDto(): AuditLogDto = AuditLogDto(
    id = id,
    actorMemberId = actorMemberId,
    action = action,
    details = details,
    createdAtEpochMs = createdAtEpochMs,
)

private fun ExternalCalendarRecord.toDto(): ExternalCalendarDto = ExternalCalendarDto(
    id = id,
    name = name,
    configured = true,
    color = color,
    targetCalendarId = targetCalendarId,
    syncIntervalMinutes = syncIntervalMinutes,
    allowInsecureHttp = allowInsecureHttp,
    lastSyncAtEpochMs = lastSyncAtEpochMs,
    lastSyncStatus = lastSyncStatus,
    lastError = lastError,
    createdAtEpochMs = createdAtEpochMs,
    updatedAtEpochMs = updatedAtEpochMs,
)

private fun SyncRunRecord.toDto(): SyncRunDto = SyncRunDto(
    id = id,
    feedId = feedId,
    startedAtEpochMs = startedAtEpochMs,
    finishedAtEpochMs = finishedAtEpochMs,
    status = status,
    eventsUpserted = eventsUpserted,
    eventsRemoved = eventsRemoved,
    errorMessage = errorMessage,
)

private fun BrowserDeviceRecord.toDto(currentDeviceId: String): DeviceDto = DeviceDto(
    id = id,
    name = name,
    memberId = memberId,
    userAgent = userAgent,
    createdAtEpochMs = createdAtEpochMs,
    lastSeenAtEpochMs = lastSeenAtEpochMs,
    isCurrent = id == currentDeviceId,
    displayOnly = displayOnly,
)
