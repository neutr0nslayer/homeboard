# HomeBoard HTTP & WebSocket API Reference

All REST endpoints are versioned under `/api/v1`. Cookie-authenticated mutating requests (`POST`, `PATCH`, `PUT`, `DELETE`) require the `X-CSRF-Token` header returned on login/setup/pairing.

Error responses use a consistent JSON envelope:

```json
{
  "error": {
    "code": "FORBIDDEN",
    "message": "You do not have permission to access this calendar."
  }
}
```

## Health & Setup
- `GET /api/v1/health` — Public health check (`status`, `version`, `uptimeSeconds`).
- `GET /api/v1/server/info` — Initialization status, server version, and bind port.
- `POST /api/v1/setup/initialize` — First-run only: creates the Family and `OWNER` account, signs in the browser, and returns `csrfToken`.

## Pairing, Authentication & Devices
- `POST /api/v1/pairing/code` — Generates a single-use 6-digit pairing code (supports `{"displayOnly": true}` for read-only wall displays).
- `POST /api/v1/pairing/claim` — Claims a 6-digit pairing code and issues a browser session cookie.
- `POST /api/v1/auth/login` — Email + password login.
- `POST /api/v1/auth/logout` — Revokes the current session and clears the cookie.
- `GET /api/v1/auth/me` — Returns current member, family, `csrfToken`, and `displayOnly` flag.
- `GET /api/v1/devices` — Lists paired browser devices.
- `PATCH /api/v1/devices/{deviceId}` — Renames a paired device.
- `DELETE /api/v1/devices/{deviceId}` — Revokes a paired device and its sessions.
- `POST /api/v1/auth/sessions/revoke-all` — Revokes all active sessions in the family (`OWNER`/`ADMIN`).

## Family, Members & Invitations
- `GET /api/v1/family` / `PATCH /api/v1/family` — Read or update family name and timezone.
- `GET /api/v1/members` — Lists family members and roles.
- `POST /api/v1/invitations` — Creates a single-use member invitation (`OWNER`/`ADMIN`).
- `POST /api/v1/invitations/claim` — Claims an invitation token to create a member account.
- `PATCH /api/v1/members/{memberId}` / `DELETE /api/v1/members/{memberId}` — Update role or remove member.

## Calendars & Sharing
- `GET /api/v1/calendars` — Lists calendars visible to the current member.
- `POST /api/v1/calendars` — Creates a new calendar (`FAMILY` or `PRIVATE`).
- `GET /api/v1/calendars/{calendarId}` / `PATCH` / `DELETE` — Manage a calendar.
- `GET /api/v1/calendars/{calendarId}/shares` — Lists explicit member shares.
- `PUT /api/v1/calendars/{calendarId}/shares/{memberId}` — Grants `READ` or `WRITE` access.
- `DELETE /api/v1/calendars/{calendarId}/shares/{memberId}` — Revokes a share.

## Events (Native & Imported)
- `GET /api/v1/events?from=<epochMs>&to=<epochMs>` — Returns expanded occurrences (including RFC 5545 `RRULE` recurrences) across all accessible native calendars and synced read-only external iCal feeds.
- `POST /api/v1/calendars/{calendarId}/events` — Creates a native event.
- `GET /api/v1/events/{eventId}` / `PATCH` / `DELETE` — Read, update (with optimistic `version` check), or delete a native event.

## External Private iCal Feeds (Read-Only)
- `GET /api/v1/external-calendars` — Lists configured feeds (`urlConfigured: true`; never returns the URL).
- `POST /api/v1/external-calendars` — Adds and encrypts a private `.ics` feed URL.
- `PATCH /api/v1/external-calendars/{feedId}` / `DELETE` — Updates or removes a feed.
- `POST /api/v1/external-calendars/{feedId}/sync` — Triggers an immediate manual sync.
- `GET /api/v1/external-calendars/{feedId}/status` — Returns feed metadata and recent sync run history.

## Wall Dashboard: Tasks, Notes, Settings & Weather
- `GET / POST /api/v1/tasks`, `PATCH / DELETE /api/v1/tasks/{taskId}` — Family task list.
- `GET / POST /api/v1/notes`, `PATCH / DELETE /api/v1/notes/{noteId}` — Family notes (supports `pinned`).
- `GET / PATCH /api/v1/settings` — Dashboard theme (`DARK` / `HIGH_CONTRAST`), 12h/24h clock, and optional weather configuration.
- `GET /api/v1/weather` — Optional Open-Meteo proxy with 10-minute cache and graceful `DISABLED`/`OFFLINE` fallback.

## Backup & Restore (Owner-Only)
- `GET /api/v1/backup/export` — Exports family calendars, native events, tasks, notes, and settings as JSON (excludes all secrets).
- `POST /api/v1/backup/restore` — Idempotently restores a v1 backup JSON payload into the family.

## Real-Time Updates
- `GET /ws` — Authenticated WebSocket endpoint. Broadcasts JSON events (`event.created`, `event.updated`, `event.deleted`, `calendar.updated`, `member.updated`, `sync.completed`, `task.updated`, `note.updated`, `settings.updated`) to connected family clients.
