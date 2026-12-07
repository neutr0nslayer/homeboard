package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.FamilyCalendarService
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
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Milestone3FamilyCalendarsTest {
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
                  "familyName": "Test Family",
                  "displayName": "Owner User",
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

    private suspend fun ApplicationTestBuilder.inviteAndClaim(
        inviter: SessionAuth,
        email: String,
        displayName: String,
        role: String,
        password: String = "member-password-123",
    ): SessionAuth {
        val inviteRes = client.post("/api/v1/invitations") {
            header(HttpHeaders.Cookie, inviter.cookie)
            header("X-CSRF-Token", inviter.csrfToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "email": "$email",
                  "displayName": "$displayName",
                  "role": "$role"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, inviteRes.status)
        val created = json.decodeFromString<CreateInvitationResponse>(inviteRes.bodyAsText())

        val claimRes = client.post("/api/v1/invitations/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "inviteCode": "${created.inviteCode}",
                  "password": "$password",
                  "deviceName": "$displayName Browser"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, claimRes.status)
        val claimed = json.decodeFromString<AuthSessionResponse>(claimRes.bodyAsText())
        val cookie = claimRes.headers.getAll(HttpHeaders.SetCookie)
            ?.firstOrNull { it.startsWith("homeboard_session=") }
            ?.substringBefore(';')
        assertNotNull(cookie)
        return SessionAuth(cookie = cookie, csrfToken = claimed.csrfToken, memberId = claimed.member.id)
    }

    @Test
    fun `member cannot access unshared calendar by guessing its id and gains access only when shared`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
            )
        }

        val owner = setupOwner()
        val member = inviteAndClaim(owner, "member@homeboard.local", "Alex Member", "MEMBER")

        // Owner creates a private calendar
        val createCalRes = client.post("/api/v1/calendars") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Owner Personal","description":"Private","color":"#ef4444"}""")
        }
        assertEquals(HttpStatusCode.Created, createCalRes.status)
        val calendar = json.decodeFromString<CalendarDto>(createCalRes.bodyAsText())

        // Member lists calendars -> must NOT see Owner Personal
        val memberListBefore = client.get("/api/v1/calendars") {
            header(HttpHeaders.Cookie, member.cookie)
        }
        assertEquals(HttpStatusCode.OK, memberListBefore.status)
        val listBefore = json.decodeFromString<CalendarsListResponse>(memberListBefore.bodyAsText())
        assertTrue(listBefore.calendars.isEmpty())

        // Member guesses the exact calendarId -> MUST be 403 FORBIDDEN
        val guessedRes = client.get("/api/v1/calendars/${calendar.id}") {
            header(HttpHeaders.Cookie, member.cookie)
        }
        assertEquals(HttpStatusCode.Forbidden, guessedRes.status)
        val err = json.decodeFromString<ApiErrorResponse>(guessedRes.bodyAsText())
        assertEquals("FORBIDDEN", err.error.code)

        // Owner shares calendar with member (READ + CREATE + EDIT_OWN)
        val shareRes = client.put("/api/v1/calendars/${calendar.id}/shares/${member.memberId}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"permissions":["READ","CREATE","EDIT_OWN"]}""")
        }
        assertEquals(HttpStatusCode.OK, shareRes.status)

        // Now member can read the calendar and sees the exact permissions
        val getAfterShare = client.get("/api/v1/calendars/${calendar.id}") {
            header(HttpHeaders.Cookie, member.cookie)
        }
        assertEquals(HttpStatusCode.OK, getAfterShare.status)
        val sharedCal = json.decodeFromString<CalendarDto>(getAfterShare.bodyAsText())
        assertEquals(calendar.id, sharedCal.id)
        assertTrue("READ" in sharedCal.permissions)
        assertTrue("CREATE" in sharedCal.permissions)
        assertFalse("MANAGE_SHARING" in sharedCal.permissions)

        // Member still cannot update or delete the calendar without MANAGE_SHARING / ownership
        val patchRes = client.patch("/api/v1/calendars/${calendar.id}") {
            header(HttpHeaders.Cookie, member.cookie)
            header("X-CSRF-Token", member.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Hijacked"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, patchRes.status)

        // Owner revokes the share -> member loses access again
        val unshareRes = client.delete("/api/v1/calendars/${calendar.id}/shares/${member.memberId}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, unshareRes.status)

        val getAfterUnshare = client.get("/api/v1/calendars/${calendar.id}") {
            header(HttpHeaders.Cookie, member.cookie)
        }
        assertEquals(HttpStatusCode.Forbidden, getAfterUnshare.status)
    }

    @Test
    fun `rbac enforces owner admin member and viewer boundaries`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        val familyCalendarService = FamilyCalendarService(repo, authService)
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
            )
        }

        val owner = setupOwner()
        val admin = inviteAndClaim(owner, "admin@homeboard.local", "Sam Admin", "ADMIN")
        val viewer = inviteAndClaim(admin, "viewer@homeboard.local", "Pat Viewer", "VIEWER")

        // Only OWNER can update family settings
        val adminUpdateFamily = client.patch("/api/v1/family") {
            header(HttpHeaders.Cookie, admin.cookie)
            header("X-CSRF-Token", admin.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Admin Renamed"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, adminUpdateFamily.status)

        val ownerUpdateFamily = client.patch("/api/v1/family") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Updated Family","timezone":"America/New_York"}""")
        }
        assertEquals(HttpStatusCode.OK, ownerUpdateFamily.status)

        // ADMIN cannot invite another ADMIN or delete OWNER
        val adminInviteAdmin = client.post("/api/v1/invitations") {
            header(HttpHeaders.Cookie, admin.cookie)
            header("X-CSRF-Token", admin.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"email":"admin2@homeboard.local","displayName":"Admin 2","role":"ADMIN"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, adminInviteAdmin.status)

        val adminDeleteOwner = client.delete("/api/v1/members/${owner.memberId}") {
            header(HttpHeaders.Cookie, admin.cookie)
            header("X-CSRF-Token", admin.csrfToken)
        }
        assertEquals(HttpStatusCode.Forbidden, adminDeleteOwner.status)

        // VIEWER cannot create calendars
        val viewerCreateCal = client.post("/api/v1/calendars") {
            header(HttpHeaders.Cookie, viewer.cookie)
            header("X-CSRF-Token", viewer.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Viewer Cal","color":"#10b981"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, viewerCreateCal.status)

        // Owner creates a calendar; cannot grant write permissions to a VIEWER
        val calRes = client.post("/api/v1/calendars") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Family Schedule","color":"#3b82f6"}""")
        }
        assertEquals(HttpStatusCode.Created, calRes.status)
        val cal = json.decodeFromString<CalendarDto>(calRes.bodyAsText())

        val badShare = client.put("/api/v1/calendars/${cal.id}/shares/${viewer.memberId}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"permissions":["READ","CREATE"]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, badShare.status)

        val goodShare = client.put("/api/v1/calendars/${cal.id}/shares/${viewer.memberId}") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"permissions":["READ"]}""")
        }
        assertEquals(HttpStatusCode.OK, goodShare.status)
    }

    @Test
    fun `invitations are single use and expire`() = testApplication {
        var now = 1_700_000_000_000L
        val clock = { now }
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo, clock = clock)
        val familyCalendarService = FamilyCalendarService(repo, authService, clock = clock)
        application {
            homeBoardModule(
                config = ServerConfig(),
                repository = repo,
                authService = authService,
                familyCalendarService = familyCalendarService,
            )
        }

        val owner = setupOwner()

        // Create invitation expiring in 1 hour
        val inviteRes = client.post("/api/v1/invitations") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"email":"kid@homeboard.local","displayName":"Kid","role":"MEMBER","expiresInHours":1}""")
        }
        assertEquals(HttpStatusCode.Created, inviteRes.status)
        val created = json.decodeFromString<CreateInvitationResponse>(inviteRes.bodyAsText())

        // Claim succeeds once
        val claim1 = client.post("/api/v1/invitations/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"inviteCode":"${created.inviteCode}","password":"kid-password-123","deviceName":"Tablet"}""")
        }
        assertEquals(HttpStatusCode.Created, claim1.status)

        // Second claim of same invite code fails
        val claim2 = client.post("/api/v1/invitations/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"inviteCode":"${created.inviteCode}","password":"kid-password-123","deviceName":"Tablet 2"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, claim2.status)

        // Create another invitation and advance clock past expiry
        val invite2Res = client.post("/api/v1/invitations") {
            header(HttpHeaders.Cookie, owner.cookie)
            header("X-CSRF-Token", owner.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"email":"late@homeboard.local","displayName":"Late","role":"VIEWER","expiresInHours":1}""")
        }
        assertEquals(HttpStatusCode.Created, invite2Res.status)
        val created2 = json.decodeFromString<CreateInvitationResponse>(invite2Res.bodyAsText())

        now += 2 * 60 * 60 * 1000L // +2 hours
        val expiredClaim = client.post("/api/v1/invitations/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"inviteCode":"${created2.inviteCode}","password":"late-password-123","deviceName":"Browser"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, expiredClaim.status)
    }
}
