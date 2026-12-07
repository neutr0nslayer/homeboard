package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.service.AuthService
import com.homeboard.server.web.WebAsset
import com.homeboard.server.web.WebAssetProvider
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicLong

class Milestone2AuthPairingTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun extractSessionCookie(setCookieHeader: String?): String {
        assertNotNull(setCookieHeader, "Expected Set-Cookie header")
        val cookiePart = setCookieHeader!!.substringBefore(';')
        assertTrue(cookiePart.startsWith("homeboard_session="), "Expected homeboard_session cookie")
        assertTrue(setCookieHeader.contains("HttpOnly", ignoreCase = true), "Session cookie must be HttpOnly")
        return cookiePart
    }

    @Test
    fun `serves compiled web assets and SPA fallback`() = testApplication {
        val assets = object : WebAssetProvider {
            override fun open(relativePath: String): WebAsset? = when (relativePath) {
                "index.html" -> WebAsset("<html><body>HomeBoard SPA</body></html>".toByteArray(), "text/html; charset=utf-8")
                "assets/app.js" -> WebAsset("console.log('ok');".toByteArray(), "application/javascript; charset=utf-8")
                else -> null
            }
        }
        application {
            homeBoardModule(config = ServerConfig(), webAssetProvider = assets)
        }

        val rootRes = client.get("/")
        assertEquals(HttpStatusCode.OK, rootRes.status)
        assertTrue(rootRes.bodyAsText().contains("HomeBoard SPA"))

        val spaRouteRes = client.get("/pair")
        assertEquals(HttpStatusCode.OK, spaRouteRes.status)
        assertTrue(spaRouteRes.bodyAsText().contains("HomeBoard SPA"))

        val jsRes = client.get("/assets/app.js")
        assertEquals(HttpStatusCode.OK, jsRes.status)
        assertTrue(jsRes.bodyAsText().contains("console.log"))
    }

    @Test
    fun `first-run setup, pairing claim, one-use enforcement, and device management`() = testApplication {
        val now = AtomicLong(1_700_000_000_000L)
        val repo = InMemoryHomeBoardRepository()
        val auth = AuthService(repository = repo, clock = { now.get() })

        application {
            homeBoardModule(config = ServerConfig(), repository = repo, authService = auth)
        }

        // Before setup: initialized = false
        val infoBefore = json.decodeFromString<ServerInfoResponse>(client.get("/api/v1/server/info").bodyAsText())
        assertFalse(infoBefore.initialized)

        // First-run setup
        val setupRes = client.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "familyName": "Smith Family",
                  "displayName": "Alex",
                  "email": "alex@smith.local",
                  "password": "correct-horse-battery",
                  "timezone": "America/New_York",
                  "deviceName": "Alex Laptop"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, setupRes.status)
        val ownerCookie = extractSessionCookie(setupRes.headers[HttpHeaders.SetCookie])
        val ownerSession = json.decodeFromString<AuthSessionResponse>(setupRes.bodyAsText())
        assertEquals("OWNER", ownerSession.member.role)

        // Second setup must be rejected
        val secondSetup = client.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "familyName": "Other",
                  "displayName": "Bob",
                  "email": "bob@smith.local",
                  "password": "another-password"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Conflict, secondSetup.status)

        // CSRF protection: mutation without X-CSRF-Token must fail
        val noCsrfRes = client.post("/api/v1/pairing/code") {
            header(HttpHeaders.Cookie, ownerCookie)
        }
        assertEquals(HttpStatusCode.Forbidden, noCsrfRes.status)

        // Cross-origin mutation must fail
        val badOriginRes = client.post("/api/v1/pairing/code") {
            header(HttpHeaders.Cookie, ownerCookie)
            header("X-CSRF-Token", ownerSession.csrfToken)
            header(HttpHeaders.Origin, "http://evil.example")
        }
        assertEquals(HttpStatusCode.Forbidden, badOriginRes.status)

        // Generate valid pairing code
        val codeRes = client.post("/api/v1/pairing/code") {
            header(HttpHeaders.Cookie, ownerCookie)
            header("X-CSRF-Token", ownerSession.csrfToken)
        }
        assertEquals(HttpStatusCode.Created, codeRes.status)
        val generated = json.decodeFromString<PairingCodeResponse>(codeRes.bodyAsText())
        assertEquals(6, generated.code.length)
        assertEquals(180L, generated.expiresInSeconds)

        // Claim pairing code from second browser
        val claimRes = client.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "code": "${generated.code}",
                  "email": "alex@smith.local",
                  "password": "correct-horse-battery",
                  "deviceName": "Kitchen Tablet"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.OK, claimRes.status)
        val tabletCookie = extractSessionCookie(claimRes.headers[HttpHeaders.SetCookie])
        val tabletSession = json.decodeFromString<AuthSessionResponse>(claimRes.bodyAsText())
        assertEquals("Kitchen Tablet", tabletSession.device.name)

        // Reusing the same pairing code must fail (single-use)
        val reuseRes = client.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "code": "${generated.code}",
                  "email": "alex@smith.local",
                  "password": "correct-horse-battery",
                  "deviceName": "Attacker Browser"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, reuseRes.status)

        // List devices shows both devices
        val devicesRes = client.get("/api/v1/devices") {
            header(HttpHeaders.Cookie, ownerCookie)
        }
        assertEquals(HttpStatusCode.OK, devicesRes.status)
        val devicesList = json.decodeFromString<DevicesListResponse>(devicesRes.bodyAsText())
        assertEquals(2, devicesList.devices.size)

        // Rename tablet device
        val renameRes = client.patch("/api/v1/devices/${tabletSession.device.id}") {
            header(HttpHeaders.Cookie, ownerCookie)
            header("X-CSRF-Token", ownerSession.csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name": "Wall Display"}""")
        }
        assertEquals(HttpStatusCode.OK, renameRes.status)
        val renamed = json.decodeFromString<DeviceDto>(renameRes.bodyAsText())
        assertEquals("Wall Display", renamed.name)

        // Revoke tablet device -> tablet session immediately becomes unauthorized
        val revokeRes = client.delete("/api/v1/devices/${tabletSession.device.id}") {
            header(HttpHeaders.Cookie, ownerCookie)
            header("X-CSRF-Token", ownerSession.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, revokeRes.status)

        val tabletMeAfterRevoke = client.get("/api/v1/auth/me") {
            header(HttpHeaders.Cookie, tabletCookie)
        }
        assertEquals(HttpStatusCode.Unauthorized, tabletMeAfterRevoke.status)
    }

    @Test
    fun `expired pairing code and rate limiting lockout`() = testApplication {
        val now = AtomicLong(1_700_000_000_000L)
        val repo = InMemoryHomeBoardRepository()
        val auth = AuthService(repository = repo, clock = { now.get() })

        application {
            homeBoardModule(config = ServerConfig(), repository = repo, authService = auth)
        }

        // Initialize owner
        val setup = auth.initializeSetup(
            familyName = "Test Family",
            ownerDisplayName = "Owner",
            ownerEmail = "owner@test.local",
            password = "super-secret-password",
        )
        assertTrue(setup is com.homeboard.server.service.ServiceResult.Ok)

        // Generate code and advance clock past 3 minutes
        val generated = (auth.generatePairingCode() as com.homeboard.server.service.ServiceResult.Ok).value
        now.addAndGet(AuthService.PAIRING_CODE_TTL_MS + 1_000L)

        val expiredRes = client.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "code": "${generated.code}",
                  "email": "owner@test.local",
                  "password": "super-secret-password",
                  "deviceName": "Late Browser"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, expiredRes.status)

        // Repeated invalid pairing codes trigger 429 rate-limit lockout
        repeat(4) {
            client.post("/api/v1/pairing/claim") {
                contentType(ContentType.Application.Json)
                setBody(
                    """
                    {
                      "code": "000000",
                      "email": "owner@test.local",
                      "password": "super-secret-password",
                      "deviceName": "Brute Force"
                    }
                    """.trimIndent(),
                )
            }
        }
        val lockedRes = client.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "code": "000000",
                  "email": "owner@test.local",
                  "password": "super-secret-password",
                  "deviceName": "Brute Force"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.TooManyRequests, lockedRes.status)
        val errorCode = json.parseToJsonElement(lockedRes.bodyAsText())
            .jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.content
        assertEquals("RATE_LIMITED", errorCode)
    }
}
