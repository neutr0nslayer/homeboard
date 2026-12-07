# HomeBoard Security Model

HomeBoard is designed for **self-hosted, trusted local network (LAN)** use with zero cloud accounts, zero telemetry, and no external OAuth dependencies.

## Implemented Security Controls

1. **Password Hashing**: Passwords are hashed using salted PBKDF2-HMAC-SHA256 (`PasswordHasher`). Plaintext passwords are never stored or logged.
2. **Session Management**:
   - Sessions use cryptographically random tokens stored as SHA-256 hashes in SQLite.
   - Browser sessions use `HttpOnly`, `SameSite=Lax` cookies (`homeboard_session`).
   - Sessions can be revoked individually per device (`DELETE /api/v1/devices/{deviceId}`) or globally (`POST /api/v1/auth/sessions/revoke-all` and from the Android host UI).
3. **Pairing Codes**:
   - 6-digit random codes, single-use, short expiry (5 minutes).
   - Display-only pairing codes issue long-lived (365-day) read-only sessions that are rejected with `403 DISPLAY_READ_ONLY` on all mutating endpoints (except logout).
4. **CSRF & Origin Protection**:
   - All cookie-authenticated state-changing requests require a matching `X-CSRF-Token` header.
   - Same-origin checks apply to both HTTP API requests and WebSocket upgrades (`/ws`).
5. **Rate Limiting**:
   - In-memory sliding-window rate limiting on login, pairing claim, and invitation claim endpoints.
6. **Role-Based Access Control (RBAC) & Calendar Sharing**:
   - Roles: `OWNER`, `ADMIN`, `MEMBER`, `VIEWER`.
   - Every calendar and event endpoint verifies membership and calendar-share permissions; guessing an unshared calendar ID returns `403`/`404`.
7. **Security Headers**:
   - `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`.
8. **Private iCal (ICS) Feed Protections**:
   - Private iCal URLs are encrypted at rest using Android Keystore AES-256-GCM (`AndroidKeystoreSecretEncryptor`).
   - Private URLs are **never** returned by any `GET` endpoint (only `urlConfigured: true`) and are stripped from error messages and logs.
   - SSRF protection blocks loopback, link-local, RFC 1918 private IPs, and non-HTTPS URLs by default (unless explicitly opted in for a local feed).
   - Fetch limits enforce a 10-second timeout, 2 MB response size cap, and at most 3 redirects (each re-validated against SSRF rules).
9. **Backups Without Secrets**:
   - `GET /api/v1/backup/export` (owner-only) exports family calendars, native events, tasks, notes, and settings.
   - Password hashes, active session tokens, pairing codes, invitations, and private iCal URLs are **intentionally excluded**.
   - **Key & Restore Implication**: Because Android Keystore keys are hardware/device-bound and secrets are excluded from backups, restoring a backup onto a new device requires creating a new Owner account and re-entering any private iCal feed URLs.

## Network Transport: LAN HTTP vs. Remote Access

- **On your trusted home LAN**: HomeBoard serves plain HTTP (`http://<lan-ip>:<port>`). This is appropriate only on a private, trusted Wi-Fi/Ethernet network.
- **Do not expose HomeBoard directly to the public internet** (do not forward its port on your router).
- **For remote access away from home**: Route traffic through your own self-managed VPN (such as a home router VPN or WireGuard tunnel) or place an HTTPS reverse proxy on your local network in front of HomeBoard. HomeBoard does not bundle, recommend, or require any commercial VPN service.
