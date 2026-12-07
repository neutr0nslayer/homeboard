package com.homeboard.server.realtime

import com.homeboard.server.data.CalendarPermission
import com.homeboard.server.data.HomeBoardRepository
import com.homeboard.server.service.FamilyCalendarService
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class RealtimeMessage(
    val type: String,
    val calendarId: String? = null,
    val eventId: String? = null,
    val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class ConnectedClient(
    val id: String,
    val familyId: String,
    val memberId: String,
    val session: WebSocketSession,
)

class RealtimeHub {
    private val clients = ConcurrentHashMap<String, ConnectedClient>()
    private val json = Json { encodeDefaults = true }

    fun register(familyId: String, memberId: String, session: WebSocketSession): String {
        val id = UUID.randomUUID().toString()
        clients[id] = ConnectedClient(id = id, familyId = familyId, memberId = memberId, session = session)
        return id
    }

    fun unregister(clientId: String) {
        clients.remove(clientId)
    }

    suspend fun broadcastCalendarEvent(
        familyId: String,
        calendarId: String,
        type: String,
        eventId: String?,
        repository: HomeBoardRepository,
        familyCalendarService: FamilyCalendarService,
    ) {
        val calendar = repository.findCalendarById(calendarId) ?: return
        val payload = json.encodeToString(
            RealtimeMessage(
                type = type,
                calendarId = calendarId,
                eventId = eventId,
            ),
        )
        for (client in clients.values.toList()) {
            if (client.familyId != familyId) continue
            val member = repository.findMemberById(client.memberId) ?: continue
            if (!member.isActive) continue
            val perms = familyCalendarService.effectiveCalendarPermissions(member, calendar)
            if (CalendarPermission.READ !in perms) continue
            runCatching {
                client.session.send(Frame.Text(payload))
            }.onFailure {
                clients.remove(client.id)
            }
        }
    }

    suspend fun broadcastFamilyEvent(familyId: String, type: String) {
        val payload = json.encodeToString(RealtimeMessage(type = type))
        for (client in clients.values.toList()) {
            if (client.familyId != familyId) continue
            runCatching {
                client.session.send(Frame.Text(payload))
            }.onFailure {
                clients.remove(client.id)
            }
        }
    }
}
