package com.homeboard.server.service

import com.homeboard.server.AppSettingsDto
import com.homeboard.server.CreateNoteRequest
import com.homeboard.server.CreateTaskRequest
import com.homeboard.server.NoteDto
import com.homeboard.server.TaskDto
import com.homeboard.server.UpdateAppSettingsRequest
import com.homeboard.server.UpdateNoteRequest
import com.homeboard.server.UpdateTaskRequest
import com.homeboard.server.WeatherDto
import com.homeboard.server.data.AppSettingsRecord
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.data.MemberRole
import com.homeboard.server.data.NoteRecord
import com.homeboard.server.data.TaskRecord
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DashboardService(
    private val repository: HomeBoardRepository,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val weatherFetcher: ((Double, Double, String) -> WeatherFetchResult?)? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var cachedWeatherKey: String? = null
    private var cachedWeatherAtMs: Long = 0L
    private var cachedWeather: WeatherDto? = null

    fun listTasks(context: AuthContext): ServiceResult<List<TaskDto>> {
        val tasks = repository.listTasks(context.member.familyId)
        return ServiceResult.Ok(tasks.map { it.toDto() })
    }

    fun createTask(context: AuthContext, request: CreateTaskRequest): ServiceResult<TaskDto> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot create tasks.")
        }
        val title = request.title.trim()
        if (title.isEmpty() || title.length > 200) {
            return ServiceResult.Error(400, "INVALID_TITLE", "Task title must be 1–200 characters.")
        }
        val dueDate = request.dueDate?.trim()?.takeIf { it.isNotEmpty() }
        val now = clock()
        val task = TaskRecord(
            id = UUID.randomUUID().toString(),
            familyId = context.member.familyId,
            title = title,
            completed = false,
            dueDate = dueDate,
            assignedMemberId = request.assignedMemberId?.trim()?.takeIf { it.isNotEmpty() },
            createdByMemberId = context.member.id,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        repository.createTask(task)
        return ServiceResult.Ok(task.toDto())
    }

    fun updateTask(context: AuthContext, taskId: String, request: UpdateTaskRequest): ServiceResult<TaskDto> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot update tasks.")
        }
        val existing = repository.findTaskById(taskId)
            ?: return ServiceResult.Error(404, "TASK_NOT_FOUND", "Task not found.")
        if (existing.familyId != context.member.familyId) {
            return ServiceResult.Error(404, "TASK_NOT_FOUND", "Task not found.")
        }
        val title = request.title?.trim() ?: existing.title
        if (title.isEmpty() || title.length > 200) {
            return ServiceResult.Error(400, "INVALID_TITLE", "Task title must be 1–200 characters.")
        }
        val updated = existing.copy(
            title = title,
            completed = request.completed ?: existing.completed,
            dueDate = if (request.dueDate != null) request.dueDate.trim().takeIf { it.isNotEmpty() } else existing.dueDate,
            assignedMemberId = if (request.assignedMemberId != null) {
                request.assignedMemberId.trim().takeIf { it.isNotEmpty() }
            } else {
                existing.assignedMemberId
            },
            updatedAtEpochMs = clock(),
        )
        val saved = repository.updateTask(updated)
            ?: return ServiceResult.Error(404, "TASK_NOT_FOUND", "Task not found.")
        return ServiceResult.Ok(saved.toDto())
    }

    fun deleteTask(context: AuthContext, taskId: String): ServiceResult<Unit> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot delete tasks.")
        }
        val existing = repository.findTaskById(taskId)
            ?: return ServiceResult.Error(404, "TASK_NOT_FOUND", "Task not found.")
        if (existing.familyId != context.member.familyId) {
            return ServiceResult.Error(404, "TASK_NOT_FOUND", "Task not found.")
        }
        repository.deleteTask(taskId)
        return ServiceResult.Ok(Unit)
    }

    fun listNotes(context: AuthContext): ServiceResult<List<NoteDto>> {
        val notes = repository.listNotes(context.member.familyId)
        return ServiceResult.Ok(notes.map { it.toDto() })
    }

    fun createNote(context: AuthContext, request: CreateNoteRequest): ServiceResult<NoteDto> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot create notes.")
        }
        val title = request.title.trim()
        if (title.isEmpty() || title.length > 120) {
            return ServiceResult.Error(400, "INVALID_TITLE", "Note title must be 1–120 characters.")
        }
        val content = request.content.trim()
        if (content.length > 4000) {
            return ServiceResult.Error(400, "INVALID_CONTENT", "Note content must be under 4000 characters.")
        }
        val now = clock()
        val note = NoteRecord(
            id = UUID.randomUUID().toString(),
            familyId = context.member.familyId,
            title = title,
            content = content,
            pinned = request.pinned ?: false,
            color = request.color?.trim()?.takeIf { it.matches(HEX_COLOR) } ?: "#1e293b",
            createdByMemberId = context.member.id,
            updatedByMemberId = context.member.id,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        repository.createNote(note)
        return ServiceResult.Ok(note.toDto())
    }

    fun updateNote(context: AuthContext, noteId: String, request: UpdateNoteRequest): ServiceResult<NoteDto> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot update notes.")
        }
        val existing = repository.findNoteById(noteId)
            ?: return ServiceResult.Error(404, "NOTE_NOT_FOUND", "Note not found.")
        if (existing.familyId != context.member.familyId) {
            return ServiceResult.Error(404, "NOTE_NOT_FOUND", "Note not found.")
        }
        val title = request.title?.trim() ?: existing.title
        if (title.isEmpty() || title.length > 120) {
            return ServiceResult.Error(400, "INVALID_TITLE", "Note title must be 1–120 characters.")
        }
        val content = request.content?.trim() ?: existing.content
        if (content.length > 4000) {
            return ServiceResult.Error(400, "INVALID_CONTENT", "Note content must be under 4000 characters.")
        }
        val updated = existing.copy(
            title = title,
            content = content,
            pinned = request.pinned ?: existing.pinned,
            color = request.color?.trim()?.takeIf { it.matches(HEX_COLOR) } ?: existing.color,
            updatedByMemberId = context.member.id,
            updatedAtEpochMs = clock(),
        )
        val saved = repository.updateNote(updated)
            ?: return ServiceResult.Error(404, "NOTE_NOT_FOUND", "Note not found.")
        return ServiceResult.Ok(saved.toDto())
    }

    fun deleteNote(context: AuthContext, noteId: String): ServiceResult<Unit> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role == MemberRole.VIEWER) {
            return ServiceResult.Error(403, "FORBIDDEN", "Viewers cannot delete notes.")
        }
        val existing = repository.findNoteById(noteId)
            ?: return ServiceResult.Error(404, "NOTE_NOT_FOUND", "Note not found.")
        if (existing.familyId != context.member.familyId) {
            return ServiceResult.Error(404, "NOTE_NOT_FOUND", "Note not found.")
        }
        repository.deleteNote(noteId)
        return ServiceResult.Ok(Unit)
    }

    fun getSettings(context: AuthContext): ServiceResult<AppSettingsDto> {
        val current = repository.getAppSettings(context.member.familyId)
            ?: AppSettingsRecord(familyId = context.member.familyId, updatedAtEpochMs = clock())
        return ServiceResult.Ok(current.toDto())
    }

    fun updateSettings(context: AuthContext, request: UpdateAppSettingsRequest): ServiceResult<AppSettingsDto> {
        if (context.session.displayOnly) return displayReadOnlyError()
        if (context.member.role != MemberRole.OWNER && context.member.role != MemberRole.ADMIN) {
            return ServiceResult.Error(403, "FORBIDDEN", "Only owner or admin can update dashboard settings.")
        }
        val existing = repository.getAppSettings(context.member.familyId)
            ?: AppSettingsRecord(familyId = context.member.familyId, updatedAtEpochMs = clock())
        val theme = (request.theme?.trim()?.uppercase() ?: existing.theme).also {
            if (it !in setOf("DARK", "HIGH_CONTRAST")) {
                return ServiceResult.Error(400, "INVALID_THEME", "Theme must be DARK or HIGH_CONTRAST.")
            }
        }
        val clockFormat = (request.clockFormat?.trim()?.uppercase() ?: existing.clockFormat).also {
            if (it !in setOf("12H", "24H")) {
                return ServiceResult.Error(400, "INVALID_CLOCK_FORMAT", "Clock format must be 12H or 24H.")
            }
        }
        val weatherUnit = (request.weatherUnit?.trim()?.uppercase() ?: existing.weatherUnit).also {
            if (it !in setOf("C", "F")) {
                return ServiceResult.Error(400, "INVALID_WEATHER_UNIT", "Weather unit must be C or F.")
            }
        }
        val lat = request.weatherLatitude ?: existing.weatherLatitude
        val lon = request.weatherLongitude ?: existing.weatherLongitude
        if (lat != null && (lat < -90.0 || lat > 90.0)) {
            return ServiceResult.Error(400, "INVALID_COORDINATES", "Latitude must be between -90 and 90.")
        }
        if (lon != null && (lon < -180.0 || lon > 180.0)) {
            return ServiceResult.Error(400, "INVALID_COORDINATES", "Longitude must be between -180 and 180.")
        }
        val updated = existing.copy(
            theme = theme,
            clockFormat = clockFormat,
            weatherEnabled = request.weatherEnabled ?: existing.weatherEnabled,
            weatherLocationName = request.weatherLocationName?.trim()?.take(100) ?: existing.weatherLocationName,
            weatherLatitude = lat,
            weatherLongitude = lon,
            weatherUnit = weatherUnit,
            updatedAtEpochMs = clock(),
        )
        val saved = repository.upsertAppSettings(updated)
        cachedWeather = null
        return ServiceResult.Ok(saved.toDto())
    }

    fun getWeather(context: AuthContext): ServiceResult<WeatherDto> {
        val settings = repository.getAppSettings(context.member.familyId)
            ?: AppSettingsRecord(familyId = context.member.familyId, updatedAtEpochMs = clock())
        if (!settings.weatherEnabled || settings.weatherLatitude == null || settings.weatherLongitude == null) {
            return ServiceResult.Ok(
                WeatherDto(
                    status = "DISABLED",
                    locationName = settings.weatherLocationName,
                    unit = settings.weatherUnit,
                ),
            )
        }
        val key = "${settings.weatherLatitude},${settings.weatherLongitude},${settings.weatherUnit}"
        val now = clock()
        val cached = cachedWeather
        if (cached != null && cachedWeatherKey == key && (now - cachedWeatherAtMs) < WEATHER_CACHE_MS) {
            return ServiceResult.Ok(cached)
        }
        val fetched = runCatching {
            val fetcher = weatherFetcher ?: ::fetchOpenMeteo
            fetcher(settings.weatherLatitude, settings.weatherLongitude, settings.weatherUnit)
        }.getOrNull()

        if (fetched == null) {
            return ServiceResult.Ok(
                WeatherDto(
                    status = "OFFLINE",
                    locationName = settings.weatherLocationName,
                    unit = settings.weatherUnit,
                    message = "Weather service unavailable (offline fallback).",
                ),
            )
        }
        val dto = WeatherDto(
            status = "OK",
            locationName = settings.weatherLocationName.ifBlank { "Configured location" },
            temperature = fetched.temperature,
            unit = settings.weatherUnit,
            weatherCode = fetched.weatherCode,
            condition = weatherCodeDescription(fetched.weatherCode),
            fetchedAtEpochMs = now,
        )
        cachedWeather = dto
        cachedWeatherKey = key
        cachedWeatherAtMs = now
        return ServiceResult.Ok(dto)
    }

    private fun fetchOpenMeteo(lat: Double, lon: Double, unit: String): WeatherFetchResult? {
        val tempUnit = if (unit == "F") "fahrenheit" else "celsius"
        val url = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true&temperature_unit=$tempUnit")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("User-Agent", "HomeBoard/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val root = json.parseToJsonElement(body).jsonObject
            val current = root["current_weather"]?.jsonObject ?: return null
            val temp = current["temperature"]?.jsonPrimitive?.doubleOrNull ?: return null
            val code = current["weathercode"]?.jsonPrimitive?.intOrNull ?: 0
            WeatherFetchResult(temperature = temp, weatherCode = code)
        } finally {
            conn.disconnect()
        }
    }

    private fun displayReadOnlyError(): ServiceResult.Error =
        ServiceResult.Error(
            403,
            "DISPLAY_READ_ONLY",
            "This display device has read-only access.",
        )

    private fun TaskRecord.toDto() = TaskDto(
        id = id,
        title = title,
        completed = completed,
        dueDate = dueDate,
        assignedMemberId = assignedMemberId,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun NoteRecord.toDto() = NoteDto(
        id = id,
        title = title,
        content = content,
        pinned = pinned,
        color = color,
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    private fun AppSettingsRecord.toDto() = AppSettingsDto(
        theme = theme,
        clockFormat = clockFormat,
        weatherEnabled = weatherEnabled,
        weatherLocationName = weatherLocationName,
        weatherLatitude = weatherLatitude,
        weatherLongitude = weatherLongitude,
        weatherUnit = weatherUnit,
        updatedAtEpochMs = updatedAtEpochMs,
    )

    companion object {
        private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")
        private const val WEATHER_CACHE_MS = 10 * 60 * 1000L

        fun weatherCodeDescription(code: Int): String = when (code) {
            0 -> "Clear sky"
            1, 2, 3 -> "Partly cloudy"
            45, 48 -> "Fog"
            51, 53, 55 -> "Drizzle"
            61, 63, 65 -> "Rain"
            71, 73, 75 -> "Snow"
            80, 81, 82 -> "Rain showers"
            95, 96, 99 -> "Thunderstorm"
            else -> "Cloudy"
        }
    }
}

data class WeatherFetchResult(
    val temperature: Double,
    val weatherCode: Int,
)
