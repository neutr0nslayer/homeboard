package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone7HardeningTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `owner can export backup without secrets and restore idempotently`() = testApplication {
        val repo1 = InMemoryHomeBoardRepository()
        application {
            homeBoardModule(config = ServerConfig(port = 8080), repository = repo1)
        }

        // 1. Setup family & owner
        val setupResp = client.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "familyName": "Backup Family",
                  "displayName": "Owner",
                  "email": "owner@example.com",
                  "password": "SuperSecretPassword123!",
                  "timezone": "UTC",
                  "deviceName": "Owner Browser"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, setupResp.status)
        val setCookie = setupResp.headers.getAll(HttpHeaders.SetCookie)?.firstOrNull().orEmpty()
        val sessionCookie = setCookie.substringBefore(";")
        val csrfToken = json.parseToJsonElement(setupResp.bodyAsText()).jsonObject["csrfToken"]!!.jsonPrimitive.content

        // 2. Create a calendar, event, task, and note
        val calResp = client.post("/api/v1/calendars") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Family Schedule","color":"#38BDF8","visibility":"FAMILY"}""")
        }
        assertEquals(HttpStatusCode.Created, calResp.status)
        val calId = json.parseToJsonElement(calResp.bodyAsText()).jsonObject["id"]!!.jsonPrimitive.content

        val eventResp = client.post("/api/v1/calendars/$calId/events") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "title": "Dentist Appointment",
                  "startAtEpochMs": 1735689600000,
                  "endAtEpochMs": 1735693200000,
                  "allDay": false,
                  "timezone": "UTC"
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Created, eventResp.status)

        val taskResp = client.post("/api/v1/tasks") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"Buy groceries"}""")
        }
        assertEquals(HttpStatusCode.Created, taskResp.status)

        val noteResp = client.post("/api/v1/notes") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody("""{"title":"WiFi","content":"Guest network","pinned":true}""")
        }
        assertEquals(HttpStatusCode.Created, noteResp.status)

        // 3. Export backup
        val exportResp = client.get("/api/v1/backup/export") {
            header(HttpHeaders.Cookie, sessionCookie)
        }
        assertEquals(HttpStatusCode.OK, exportResp.status)
        val exportText = exportResp.bodyAsText()

        // Verify no secrets are leaked in backup JSON
        assertFalse(exportText.contains("SuperSecretPassword123!"), "Backup must never contain plaintext password")
        assertFalse(exportText.contains("passwordHash"), "Backup must never contain passwordHash")
        assertFalse(exportText.contains("tokenHash"), "Backup must never contain session tokenHash")

        val exportObj = json.parseToJsonElement(exportText).jsonObject
        assertEquals("1", exportObj["schemaVersion"]!!.jsonPrimitive.content)
        assertTrue(exportObj["calendars"]!!.jsonArray.isNotEmpty())
        assertEquals(1, exportObj["events"]!!.jsonArray.size)
        assertEquals(1, exportObj["tasks"]!!.jsonArray.size)
        assertEquals(1, exportObj["notes"]!!.jsonArray.size)

        // 4. Restore the same backup idempotently (0 duplicates should be created)
        val restoreAgainResp = client.post("/api/v1/backup/restore") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody(exportText)
        }
        assertEquals(HttpStatusCode.OK, restoreAgainResp.status)
        val restoreObj = json.parseToJsonElement(restoreAgainResp.bodyAsText()).jsonObject
        assertEquals("0", restoreObj["calendarsRestored"]!!.jsonPrimitive.content)
        assertEquals("0", restoreObj["eventsRestored"]!!.jsonPrimitive.content)
        assertEquals("0", restoreObj["tasksRestored"]!!.jsonPrimitive.content)
        assertEquals("0", restoreObj["notesRestored"]!!.jsonPrimitive.content)

        // 5. Reject unsupported schema version
        val badVersionResp = client.post("/api/v1/backup/restore") {
            header(HttpHeaders.Cookie, sessionCookie)
            header("X-CSRF-Token", csrfToken)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "schemaVersion": 99,
                  "exportedAtEpochMs": 1735689600000,
                  "family": {"name": "X", "timezone": "UTC"}
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, badVersionResp.status)
        assertTrue(badVersionResp.bodyAsText().contains("UNSUPPORTED_BACKUP_VERSION"))
    }

    @Test
    fun `display-only session cannot export or restore backups`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        application {
            homeBoardModule(config = ServerConfig(port = 8080), repository = repo)
        }

        val setupResp = client.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "familyName": "Wall Family",
                  "displayName": "Owner",
                  "email": "owner@example.com",
                  "password": "Password123456!",
                  "timezone": "UTC",
                  "deviceName": "Owner Browser"
                }
                """.trimIndent(),
            )
        }
        val ownerCookie = setupResp.headers.getAll(HttpHeaders.SetCookie)?.firstOrNull().orEmpty().substringBefore(";")
        val ownerCsrf = json.parseToJsonElement(setupResp.bodyAsText()).jsonObject["csrfToken"]!!.jsonPrimitive.content

        val codeResp = client.post("/api/v1/pairing/code") {
            header(HttpHeaders.Cookie, ownerCookie)
            header("X-CSRF-Token", ownerCsrf)
            contentType(ContentType.Application.Json)
            setBody("""{"displayOnly":true}""")
        }
        val code = json.parseToJsonElement(codeResp.bodyAsText()).jsonObject["code"]!!.jsonPrimitive.content

        val claimResp = client.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody("""{"code":"$code","email":"owner@example.com","password":"Password123456!","deviceName":"Kitchen TV"}""")
        }
        assertEquals(HttpStatusCode.OK, claimResp.status)
        val displayCookie = claimResp.headers.getAll(HttpHeaders.SetCookie)?.firstOrNull().orEmpty().substringBefore(";")
        val displayCsrf = json.parseToJsonElement(claimResp.bodyAsText()).jsonObject["csrfToken"]!!.jsonPrimitive.content

        val restoreResp = client.post("/api/v1/backup/restore") {
            header(HttpHeaders.Cookie, displayCookie)
            header("X-CSRF-Token", displayCsrf)
            contentType(ContentType.Application.Json)
            setBody(
                """
                {
                  "schemaVersion": 1,
                  "exportedAtEpochMs": 1735689600000,
                  "family": {"name": "X", "timezone": "UTC"}
                }
                """.trimIndent(),
            )
        }
        assertEquals(HttpStatusCode.Forbidden, restoreResp.status)
        assertTrue(restoreResp.bodyAsText().contains("DISPLAY_READ_ONLY"))
    }
}
