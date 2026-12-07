package com.homeboard.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeBoardServerTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `health endpoint returns ok status and security headers`() = testApplication {
        application {
            homeBoardModule(ServerConfig(port = 8080, appVersion = "0.1.0-test"))
        }

        val response = client.get("/api/v1/health")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("nosniff", response.headers["X-Content-Type-Options"])
        assertEquals("DENY", response.headers["X-Frame-Options"])

        val body = json.decodeFromString<HealthResponse>(response.bodyAsText())
        assertEquals("ok", body.status)
        assertEquals("homeboard", body.service)
        assertEquals("0.1.0-test", body.version)
        assertTrue(body.uptimeSeconds >= 0L)
    }

    @Test
    fun `server info endpoint returns configured port and metadata`() = testApplication {
        application {
            homeBoardModule(ServerConfig(port = 9090, appVersion = "0.1.0", deviceName = "Galaxy Tab"))
        }

        val response = client.get("/api/v1/server/info")
        assertEquals(HttpStatusCode.OK, response.status)

        val body = json.decodeFromString<ServerInfoResponse>(response.bodyAsText())
        assertEquals("HomeBoard", body.name)
        assertEquals(9090, body.port)
        assertEquals("Galaxy Tab", body.deviceName)
        assertFalse(body.initialized)
    }

    @Test
    fun `unknown route returns consistent json error envelope`() = testApplication {
        application {
            homeBoardModule(ServerConfig())
        }

        val response = client.get("/api/v1/does-not-exist")
        assertEquals(HttpStatusCode.NotFound, response.status)

        val body = json.decodeFromString<ApiErrorResponse>(response.bodyAsText())
        assertEquals("NOT_FOUND", body.error.code)
        assertTrue(body.error.message.isNotBlank())
    }

    @Test
    fun `server config rejects privileged or out of range ports`() {
        assertThrows<IllegalArgumentException> { ServerConfig(port = 80) }
        assertThrows<IllegalArgumentException> { ServerConfig(port = 70000) }
        val valid = ServerConfig(port = 8080)
        assertEquals(8080, valid.port)
    }
}
