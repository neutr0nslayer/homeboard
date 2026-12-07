package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.realtime.RealtimeHub
import com.homeboard.server.realtime.RealtimeMessage
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.EventService
import com.homeboard.server.service.FamilyCalendarService
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Milestone4EventsRealtimeTest {
    private val json = Json { ignoreUnknownKeys = true }

    private data class SessionAuth(
        val cookie: String,
        val csrfToken: String,
        val memberId: String,
    )

    private suspend fun ApplicationTestBuilder.setupOwner(): SessionAuth {
        val res = client.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "familyName": "Events Family",
                  "displayName": "Owner",
                  "email": "owner@homeboard.local",
                  "password": "owner-password-123",
                  "timezone": "UTC",
                  "deviceName": "Owner Browser"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, res.status)
        val body = json.decodeFromString<AuthSessionResponse>(res.bodyAsText())
        val cookie = res.headers.getAll(HttpHeaders.SetCookie)
            ?.firstOrNull { it.startsWith("homeboard_session=") }
            ?.substringBefore(';')
        assertNotNull(cookie)
        return SessionAuth(cookie = cookie, csrfToken = body.csrfToken, memberId = body.member.id)
    }

    private suspend fun ApplicationTestBuilder.createCalendar(owner: SessionAuth, name: String): CalendarDto {
        val res = client.post("/api/v1/calendars") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","color":"#3b82f6","timezone":"UTC"}""")
        }
        assertEquals(HttpStatusCode.Created, res.status)
        return json.decodeFromString(res.bodyAsText())
    }

    @Test
    fun `event crud optimistic concurrency and audit trail`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        val eventService = EventService(repo, familyCalendarService)
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
                eventService = eventService,
            )
        }

        val owner = setupOwner()
        val cal = createCalendar(owner, "Family")
        val start = 1_735_689_600_000L // 2025-01-01T00:00:00Z
        val end = start + 3_600_000L

        // Create event
        val createRes = client.post("/api/v1/calendars/${cal.id}/events") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "title": "Family Dinner",
                  "location": "Kitchen",
                  "startAtEpochMs": $start,
                  "endAtEpochMs": $end,
                  "timezone": "UTC",
                  "reminderMinutes": [15, 60]
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, createRes.status)
        val created = json.decodeFromString<EventDto>(createRes.bodyAsText())
        assertEquals(1, created.version)
        assertEquals(listOf(15, 60), created.reminderMinutes)

        // Update with correct version (1 -> 2)
        val update1 = client.patch("/api/v1/events/${created.id}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"expectedVersion":1,"title":"Family Dinner Updated"}""")
        }
        assertEquals(HttpStatusCode.OK, update1.status)
        val updated = json.decodeFromString<EventDto>(update1.bodyAsText())
        assertEquals(2, updated.version)
        assertEquals("Family Dinner Updated", updated.title)

        // Stale version update (expectedVersion=1) -> 409 VERSION_CONFLICT
        val staleUpdate = client.patch("/api/v1/events/${created.id}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"expectedVersion":1,"title":"Stale Overwrite"}""")
        }
        assertEquals(HttpStatusCode.Conflict, staleUpdate.status)
        val err = json.decodeFromString<ApiErrorResponse>(staleUpdate.bodyAsText())
        assertEquals("VERSION_CONFLICT", err.error.code)

        // Delete event
        val deleteRes = client.delete("/api/v1/events/${created.id}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, deleteRes.status)

        // Audit log contains created, updated, deleted
        val auditRes = client.get("/api/v1/audit-log") {
            header(HttpHeaders.Cookie, owner.cookie)
        }
        assertEquals(HttpStatusCode.OK, auditRes.status)
        val logs = json.decodeFromString<AuditLogsListResponse>(auditRes.bodyAsText()).logs
        assertTrue(logs.any { it.action == "event.created" })
        assertTrue(logs.any { it.action == "event.updated" })
        assertTrue(logs.any { it.action == "event.deleted" })
    }

    @Test
    fun `recurring events expand and support single occurrence deletion`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        val eventService = EventService(repo, familyCalendarService)
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
                eventService = eventService,
            )
        }

        val owner = setupOwner()
        val cal = createCalendar(owner, "School")
        val dayMs = 24L * 60 * 60 * 1000L
        val start = 1_735_689_600_000L
        val end = start + 3_600_000L

        val createRes = client.post("/api/v1/calendars/${cal.id}/events") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "title": "Weekly Practice",
                  "startAtEpochMs": $start,
                  "endAtEpochMs": $end,
                  "timezone": "UTC",
                  "recurrenceRule": "FREQ=WEEKLY;COUNT=3"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, createRes.status)
        val created = json.decodeFromString<EventDto>(createRes.bodyAsText())

        // Query 30-day window -> should expand to 3 occurrences
        val listRes = client.get("/api/v1/events?from=$start&to=${start + 30 * dayMs}") {
            header(HttpHeaders.Cookie, owner.cookie)
        }
        assertEquals(HttpStatusCode.OK, listRes.status)
        val occurrences = json.decodeFromString<EventsListResponse>(listRes.bodyAsText()).events
        assertEquals(3, occurrences.size)

        // Delete only the 2nd occurrence
        val secondOccStart = occurrences[1].occurrenceStartEpochMs
        val delOccRes = client.delete("/api/v1/events/${created.id}?scope=OCCURRENCE&occurrenceStart=$secondOccStart") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, delOccRes.status)

        // Query again -> should now return 2 occurrences
        val listAfterRes = client.get("/api/v1/events?from=$start&to=${start + 30 * dayMs}") {
            header(HttpHeaders.Cookie, owner.cookie)
        }
        val remaining = json.decodeFromString<EventsListResponse>(listAfterRes.bodyAsText()).events
        assertEquals(2, remaining.size)
        assertTrue(remaining.none { it.occurrenceStartEpochMs == secondOccStart })
    }

    @Test
    fun `websocket broadcasts event created to authorized connected client`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        val eventService = EventService(repo, familyCalendarService)
        val realtimeHub = RealtimeHub()
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
                eventService = eventService,
                realtimeHub = realtimeHub,
            )
        }

        val owner = setupOwner()
        val cal = createCalendar(owner, "Shared")
        val wsClient = createClient { install(ClientWebSockets) }

        var received: RealtimeMessage? = null
        wsClient.webSocket("/ws", request = {
            header(HttpHeaders.Cookie, owner.cookie)
        }) {
            // Trigger event creation while WebSocket is connected
            val start = 1_735_689_600_000L
            val createRes = client.post("/api/v1/calendars/${cal.id}/events") {
                header(HttpHeaders.Cookie, owner.cookie)
                header("X-CSRF-Token", owner.csrfToken)
                contentType(ContentType.Application.Json)
                setBody(
                    """
                    {
                      "title": "Live Sync Event",
                      "startAtEpochMs": $start,
                      "endAtEpochMs": ${start + 3_600_000L}
                    }
                    """.trimIndent(),
                )
            }
            assertEquals(HttpStatusCode.Created, createRes.status)

            val frame = withTimeout(5_000) { incoming.receive() }
            assertTrue(frame is Frame.Text)
            received = json.decodeFromString<RealtimeMessage>(frame.readText())
        }

        assertNotNull(received)
        assertEquals("event.created", received!!.type)
        assertEquals(cal.id, received!!.calendarId)
    }
}
