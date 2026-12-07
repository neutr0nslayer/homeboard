export interface ServerInfo {
  name: string;
  version: string;
  deviceName: string;
  port: number;
  uptimeSeconds: number;
  initialized: boolean;
}

export interface FamilyDto {
  id: string;
  name: string;
  timezone: string;
}

export interface MemberDto {
  id: string;
  email: string;
  displayName: string;
  role: string;
}

export interface DeviceDto {
  id: string;
  name: string;
  memberId: string;
  userAgent: string;
  createdAtEpochMs: number;
  lastSeenAtEpochMs: number;
  isCurrent: boolean;
}

export interface AuthSession {
  family: FamilyDto;
  member: MemberDto;
  device: DeviceDto;
  csrfToken: string;
}

export interface PairingCodeResponse {
  code: string;
  expiresAtEpochMs: number;
  expiresInSeconds: number;
}

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

let csrfToken: string | null = null;

export function setCsrfToken(token: string | null) {
  csrfToken = token;
}

async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers);
  if (init.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  const method = (init.method ?? 'GET').toUpperCase();
  if (csrfToken && method !== 'GET' && method !== 'HEAD') {
    headers.set('X-CSRF-Token', csrfToken);
  }

  const response = await fetch(path, {
    ...init,
    headers,
    credentials: 'same-origin',
  });

  const text = await response.text();
  const data = text ? JSON.parse(text) : null;

  if (!response.ok) {
    const code = data?.error?.code ?? 'HTTP_ERROR';
    const message = data?.error?.message ?? `Request failed with status ${response.status}`;
    throw new ApiError(response.status, code, message);
  }

  return data as T;
}

export const api = {
  getServerInfo: () => request<ServerInfo>('/api/v1/server/info'),

  initializeSetup: (payload: {
    familyName: string;
    displayName: string;
    email: string;
    password: string;
    timezone: string;
    deviceName: string;
  }) =>
    request<AuthSession>('/api/v1/setup/initialize', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  login: (payload: { email: string; password: string; deviceName: string }) =>
    request<AuthSession>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  claimPairing: (payload: {
    code: string;
    email: string;
    password: string;
    deviceName: string;
  }) =>
    request<AuthSession>('/api/v1/pairing/claim', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  generatePairingCode: () =>
    request<PairingCodeResponse>('/api/v1/pairing/code', { method: 'POST' }),

  me: () => request<AuthSession>('/api/v1/auth/me'),

  logout: () => request<{ ok: boolean }>('/api/v1/auth/logout', { method: 'POST' }),

  listDevices: () => request<{ devices: DeviceDto[] }>('/api/v1/devices'),

  renameDevice: (deviceId: string, name: string) =>
    request<DeviceDto>(`/api/v1/devices/${encodeURIComponent(deviceId)}`, {
      method: 'PATCH',
      body: JSON.stringify({ name }),
    }),

  revokeDevice: (deviceId: string) =>
    request<{ ok: boolean }>(`/api/v1/devices/${encodeURIComponent(deviceId)}`, {
      method: 'DELETE',
    }),

  revokeAllSessions: () =>
    request<{ revokedSessions: number }>('/api/v1/auth/sessions/revoke-all', {
      method: 'POST',
    }),
};
