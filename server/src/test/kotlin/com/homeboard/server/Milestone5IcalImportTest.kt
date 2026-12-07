package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.ical.FetchResult
import com.homeboard.server.ical.IcalFeedFetcher
import com.homeboard.server.ical.IcalUrlValidator
import com.homeboard.server.ical.IcsParseResult
import com.homeboard.server.ical.IcsParser
import com.homeboard.server.security.AesGcmSecretEncryptor
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.EventService
import com.homeboard.server.service.ExternalCalendarService
import com.homeboard.server.service.FamilyCalendarService
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Milestone5IcalImportTest {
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
                  "familyName": "iCal Family",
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

    @Test
    fun `ssrf validator blocks localhost private networks metadata and insecure http`() {
        val publicIp = listOf(InetAddress.getByName("93.184.216.34"))
        val privateIp = listOf(InetAddress.getByName("192.168.1.10"))
        val loopbackIp = listOf(InetAddress.getByName("127.0.0.1"))
        val metadataIp = listOf(InetAddress.getByName("169.254.169.254"))

        // Allowed HTTPS public URL
        assertEquals(null, IcalUrlValidator.validate("https://calendar.google.com/ical/secret.ics", false) { publicIp })

        // Blocked: HTTP when allowInsecureHttp=false
        assertNotNull(IcalUrlValidator.validate("http://calendar.google.com/ical/secret.ics", false) { publicIp })

        // Blocked: localhost, loopback, private LAN, cloud metadata
        assertNotNull(IcalUrlValidator.validate("https://localhost/cal.ics", false) { loopbackIp })
        assertNotNull(IcalUrlValidator.validate("https://127.0.0.1/cal.ics", false) { loopbackIp })
        assertNotNull(IcalUrlValidator.validate("https://192.168.1.10/cal.ics", false) { privateIp })
        assertNotNull(IcalUrlValidator.validate("https://169.254.169.254/latest/meta-data", false) { metadataIp })
        assertNotNull(IcalUrlValidator.validate("https://metadata.google.internal/computeMetadata/v1/", false) { metadataIp })
    }

    @Test
    fun `ics parser rejects malformed data and parses vevents`() {
        assertTrue(IcsParser.parse("not a calendar") is IcsParseResult.Error)
        assertTrue(IcsParser.parse("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:Unclosed\nEND:VCALENDAR") is IcsParseResult.Error)

        val valid = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:evt-1@google.com
            DTSTART:20250115T100000Z
            DTEND:20250115T110000Z
            SUMMARY:Dentist Appointment
            LOCATION:Main St Clinic
            DESCRIPTION:Bring insurance card
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val parsed = IcsParser.parse(valid)
        assertTrue(parsed is IcsParseResult.Ok)
        assertEquals(1, parsed.events.size)
        assertEquals("Dentist Appointment", parsed.events[0].title)
        assertEquals("Main St Clinic", parsed.events[0].location)
    }

    @Test
    fun `feed url is encrypted never exposed in api and events deduplicate on resync`() = testApplication {
        val secretUrl = "https://calendar.google.com/calendar/ical/private-secret-token-999/basic.ics"
        var currentIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:gcal-1
            DTSTART:20250115T100000Z
            DTEND:20250115T110000Z
            SUMMARY:Google Event 1
            END:VEVENT
            BEGIN:VEVENT
            UID:gcal-2
            DTSTART:20250116T140000Z
            DTEND:20250116T150000Z
            SUMMARY:Google Event 2
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val fakeFetcher = object : IcalFeedFetcher {
            override fun fetch(
                url: String,
                allowInsecureHttp: Boolean,
                etag: String?,
                lastModified: String?,
            ): FetchResult = FetchResult.Success(body = currentIcs, etag = "\"v1\"", lastModified = null)
        }

        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        val eventService = EventService(repo, familyCalendarService)
        val externalCalendarService = ExternalCalendarService(
            repository = repo,
            secretEncryptor = AesGcmSecretEncryptor(),
            fetcher = fakeFetcher,
            urlValidator = { _, _ -> null }, // Bypass DNS in unit test
        )

        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
                eventService = eventService,
                externalCalendarService = externalCalendarService,
            )
        }

        val owner = setupOwner()

        // Create external feed
        val createRes = client.post("/api/v1/external-calendars") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Google Family","feedUrl":"$secretUrl","color":"#10b981"}""")
        }
        assertEquals(HttpStatusCode.Created, createRes.status)
        val createBody = createRes.bodyAsText()
        assertFalse(createBody.contains("private-secret-token-999"), "Secret URL must never be returned in API response")
        val feed = json.decodeFromString<ExternalCalendarDto>(createBody)
        assertTrue(feed.configured)

        // Verify stored URL is encrypted (not plaintext)
        val stored = repo.findExternalCalendarById(feed.id)
        assertNotNull(stored)
        assertFalse(stored.encryptedUrl.contains("private-secret-token-999"))

        // GET list must never contain secret URL
        val listFeedsBody = client.get("/api/v1/external-calendars") {
            header(HttpHeaders.Cookie, owner.cookie)
        }.bodyAsText()
        assertFalse(listFeedsBody.contains("private-secret-token-999"))

        // Trigger first sync -> 2 events imported
        val sync1Res = client.post("/api/v1/external-calendars/${feed.id}/sync") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, sync1Res.status)
        val run1 = json.decodeFromString<SyncRunDto>(sync1Res.bodyAsText())
        assertEquals("OK", run1.status)
        assertEquals(2, run1.eventsUpserted)

        // Trigger second sync with same feed -> deduplicated, still 2 events in /api/v1/events
        val sync2Res = client.post("/api/v1/external-calendars/${feed.id}/sync") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, sync2Res.status)

        val eventsRes = client.get("/api/v1/events?from=1735689600000&to=1738368000000") {
            header(HttpHeaders.Cookie, owner.cookie)
        }
        assertEquals(HttpStatusCode.OK, eventsRes.status)
        val events = json.decodeFromString<EventsListResponse>(eventsRes.bodyAsText()).events
        assertEquals(2, events.size)
        assertTrue(events.all { it.sourceType == "ICAL" })

        // Remove gcal-2 from feed and re-sync -> tombstoned, only 1 event remains
        currentIcs = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:gcal-1
            DTSTART:20250115T100000Z
            DTEND:20250115T110000Z
            SUMMARY:Google Event 1 Updated
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val sync3Res = client.post("/api/v1/external-calendars/${feed.id}/sync") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        val run3 = json.decodeFromString<SyncRunDto>(sync3Res.bodyAsText())
        assertEquals(1, run3.eventsRemoved)

        val eventsAfter = json.decodeFromString<EventsListResponse>(
            client.get("/api/v1/events?from=1735689600000&to=1738368000000") {
                header(HttpHeaders.Cookie, owner.cookie)
            }.bodyAsText(),
        ).events
        assertEquals(1, eventsAfter.size)
        assertEquals("Google Event 1 Updated", eventsAfter[0].title)
    }
}
