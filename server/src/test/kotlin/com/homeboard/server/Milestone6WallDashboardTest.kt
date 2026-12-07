package com.homeboard.server

import com.homeboard.server.data.InMemoryHomeBoardRepository
import com.homeboard.server.service.AuthService
import com.homeboard.server.service.DashboardService
import com.homeboard.server.service.WeatherFetchResult
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Milestone6WallDashboardTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `tasks notes settings and weather with offline fallback work`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        var failWeather = false
        val dashboardService = DashboardService(
            repository = repo,
            weatherFetcher = { _, _, _ ->
                if (failWeather) null else WeatherFetchResult(temperature = 21.5, weatherCode = 0)
            },
        )
        application {
            homeBoardModule(
                config = ServerConfig(port = 8080, host = "0.0.0.0"),
                repository = repo,
                dashboardService = dashboardService,
            )
        }

        val ownerClient = createClient { install(HttpCookies) }
        val setupResp = ownerClient.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """{"familyName":"Wall Family","timezone":"UTC","displayName":"Owner","email":"owner@example.com","password":"Password123!","deviceName":"Owner Laptop"}""",
            )
        }
        assertEquals(HttpStatusCode.Created, setupResp.status)
        val ownerCsrf = json.decodeFromString<AuthSessionResponse>(setupResp.bodyAsText()).csrfToken

        // Create, list, update, delete task
        val createTask = ownerClient.post("/api/v1/tasks") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"title":"Buy milk","dueDate":"2026-12-08"}""")
        }
        assertEquals(HttpStatusCode.Created, createTask.status)
        val task = json.decodeFromString<TaskDto>(createTask.bodyAsText())
        assertEquals("Buy milk", task.title)
        assertFalse(task.completed)

        val updateTask = ownerClient.patch("/api/v1/tasks/${task.id}") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"completed":true}""")
        }
        assertEquals(HttpStatusCode.OK, updateTask.status)
        assertTrue(json.decodeFromString<TaskDto>(updateTask.bodyAsText()).completed)

        val listTasks = ownerClient.get("/api/v1/tasks")
        assertEquals(HttpStatusCode.OK, listTasks.status)
        assertEquals(1, json.decodeFromString<TasksListResponse>(listTasks.bodyAsText()).tasks.size)

        // Create, pin, and list note
        val createNote = ownerClient.post("/api/v1/notes") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"title":"Wi-Fi Guest","content":"HomeBoard-Guest","pinned":true}""")
        }
        assertEquals(HttpStatusCode.Created, createNote.status)
        val note = json.decodeFromString<NoteDto>(createNote.bodyAsText())
        assertTrue(note.pinned)

        // Weather disabled by default
        val weatherDisabled = json.decodeFromString<WeatherDto>(ownerClient.get("/api/v1/weather").bodyAsText())
        assertEquals("DISABLED", weatherDisabled.status)

        // Enable weather + high contrast theme
        val patchSettings = ownerClient.patch("/api/v1/settings") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"theme":"HIGH_CONTRAST","clockFormat":"24H","weatherEnabled":true,"weatherLocationName":"Seattle","weatherLatitude":47.6,"weatherLongitude":-122.3,"weatherUnit":"C"}""")
        }
        assertEquals(HttpStatusCode.OK, patchSettings.status)
        val settings = json.decodeFromString<AppSettingsDto>(patchSettings.bodyAsText())
        assertEquals("HIGH_CONTRAST", settings.theme)
        assertEquals("24H", settings.clockFormat)

        val weatherOk = json.decodeFromString<WeatherDto>(ownerClient.get("/api/v1/weather").bodyAsText())
        assertEquals("OK", weatherOk.status)
        assertEquals(21.5, weatherOk.temperature)
        assertEquals("Clear sky", weatherOk.condition)

        // Force cache clear + offline fallback
        failWeather = true
        ownerClient.patch("/api/v1/settings") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"weatherUnit":"F"}""")
        }
        val weatherOffline = json.decodeFromString<WeatherDto>(ownerClient.get("/api/v1/weather").bodyAsText())
        assertEquals("OFFLINE", weatherOffline.status)

        // Cleanup task & note
        assertEquals(
            HttpStatusCode.OK,
            ownerClient.delete("/api/v1/tasks/${task.id}") { header("X-CSRF-Token", ownerCsrf) }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            ownerClient.delete("/api/v1/notes/${note.id}") { header("X-CSRF-Token", ownerCsrf) }.status,
        )
    }

    @Test
    fun `display-only paired device can read dashboard but is blocked from mutations`() = testApplication {
        val repo = InMemoryHomeBoardRepository()
        val authService = AuthService(repo)
        application {
            homeBoardModule(
                config = ServerConfig(port = 8080, host = "0.0.0.0"),
                repository = repo,
                authService = authService,
            )
        }

        val ownerClient = createClient { install(HttpCookies) }
        val setupResp = ownerClient.post("/api/v1/setup/initialize") {
            contentType(ContentType.Application.Json)
            setBody(
                """{"familyName":"Display Family","timezone":"UTC","displayName":"Owner","email":"owner@example.com","password":"Password123!","deviceName":"Owner Laptop"}""",
            )
        }
        val ownerCsrf = json.decodeFromString<AuthSessionResponse>(setupResp.bodyAsText()).csrfToken

        // Generate a display-only pairing code
        val codeResp = ownerClient.post("/api/v1/pairing/code") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", ownerCsrf)
            setBody("""{"displayOnly":true}""")
        }
        assertEquals(HttpStatusCode.Created, codeResp.status)
        val codeObj = json.decodeFromString<PairingCodeResponse>(codeResp.bodyAsText())
        assertTrue(codeObj.displayOnly)

        // Claim pairing code on wall display browser
        val displayClient = createClient { install(HttpCookies) }
        val claimResp = displayClient.post("/api/v1/pairing/claim") {
            contentType(ContentType.Application.Json)
            setBody(
                """{"code":"${codeObj.code}","email":"owner@example.com","password":"Password123!","deviceName":"Kitchen TV"}""",
            )
        }
        assertEquals(HttpStatusCode.OK, claimResp.status)
        val displaySession = json.decodeFromString<AuthSessionResponse>(claimResp.bodyAsText())
        assertTrue(displaySession.displayOnly)
        assertTrue(displaySession.device.displayOnly)

        // Display device can read dashboard data
        assertEquals(HttpStatusCode.OK, displayClient.get("/api/v1/tasks").status)
        assertEquals(HttpStatusCode.OK, displayClient.get("/api/v1/notes").status)
        assertEquals(HttpStatusCode.OK, displayClient.get("/api/v1/settings").status)
        assertEquals(HttpStatusCode.OK, displayClient.get("/api/v1/weather").status)

        // Display device is rejected on mutations with 403 DISPLAY_READ_ONLY
        val blockedTask = displayClient.post("/api/v1/tasks") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", displaySession.csrfToken)
            setBody("""{"title":"Should fail"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedTask.status)
        assertTrue(blockedTask.bodyAsText().contains("DISPLAY_READ_ONLY"))

        val blockedCalendar = displayClient.post("/api/v1/calendars") {
            contentType(ContentType.Application.Json)
            header("X-CSRF-Token", displaySession.csrfToken)
            setBody("""{"name":"Blocked"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedCalendar.status)
        assertTrue(blockedCalendar.bodyAsText().contains("DISPLAY_READ_ONLY"))

        // Display device can still sign out
        val logoutResp = displayClient.post("/api/v1/auth/logout") {
            header("X-CSRF-Token", displaySession.csrfToken)
        }
        assertEquals(HttpStatusCode.OK, logoutResp.status)
    }
}
