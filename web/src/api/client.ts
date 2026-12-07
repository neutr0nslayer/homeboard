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
  isActive: boolean;
}

export interface InvitationDto {
  id: string;
  email: string;
  displayName: string;
  role: string;
  createdAtEpochMs: number;
  expiresAtEpochMs: number;
  claimedAtEpochMs?: number | null;
}

export interface CreateInvitationResponse {
  invitation: InvitationDto;
  inviteCode: string;
}

export interface CalendarDto {
  id: string;
  name: string;
  description: string;
  color: string;
  timezone: string;
  ownerMemberId: string;
  isArchived: boolean;
  permissions: string[];
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
}

export interface CalendarShareDto {
  calendarId: string;
  memberId: string;
  memberDisplayName: string;
  memberEmail: string;
  memberRole: string;
  permissions: string[];
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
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

  // Milestone 3: Family, Members, Invitations
  getFamily: () => request<FamilyDto>('/api/v1/family'),

  updateFamily: (payload: { name?: string; timezone?: string }) =>
    request<FamilyDto>('/api/v1/family', {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  listMembers: () => request<{ members: MemberDto[] }>('/api/v1/members'),

  updateMember: (
    memberId: string,
    payload: { displayName?: string; role?: string; isActive?: boolean },
  ) =>
    request<MemberDto>(`/api/v1/members/${encodeURIComponent(memberId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  deleteMember: (memberId: string) =>
    request<{ ok: boolean }>(`/api/v1/members/${encodeURIComponent(memberId)}`, {
      method: 'DELETE',
    }),

  listInvitations: () => request<{ invitations: InvitationDto[] }>('/api/v1/invitations'),

  createInvitation: (payload: {
    email: string;
    displayName: string;
    role: string;
    expiresInHours?: number;
  }) =>
    request<CreateInvitationResponse>('/api/v1/invitations', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  claimInvitation: (payload: {
    inviteCode: string;
    password: string;
    displayName?: string;
    deviceName: string;
  }) =>
    request<AuthSession>('/api/v1/invitations/claim', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  // Milestone 3: Calendars & Sharing
  listCalendars: () => request<{ calendars: CalendarDto[] }>('/api/v1/calendars'),

  createCalendar: (payload: {
    name: string;
    description: string;
    color: string;
    timezone?: string;
  }) =>
    request<CalendarDto>('/api/v1/calendars', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  updateCalendar: (
    calendarId: string,
    payload: {
      name?: string;
      description?: string;
      color?: string;
      timezone?: string;
      isArchived?: boolean;
    },
  ) =>
    request<CalendarDto>(`/api/v1/calendars/${encodeURIComponent(calendarId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  deleteCalendar: (calendarId: string) =>
    request<{ ok: boolean }>(`/api/v1/calendars/${encodeURIComponent(calendarId)}`, {
      method: 'DELETE',
    }),

  listCalendarShares: (calendarId: string) =>
    request<{ shares: CalendarShareDto[] }>(
      `/api/v1/calendars/${encodeURIComponent(calendarId)}/shares`,
    ),

  upsertCalendarShare: (calendarId: string, memberId: string, permissions: string[]) =>
    request<CalendarShareDto>(
      `/api/v1/calendars/${encodeURIComponent(calendarId)}/shares/${encodeURIComponent(memberId)}`,
      {
        method: 'PUT',
        body: JSON.stringify({ permissions }),
      },
    ),

  deleteCalendarShare: (calendarId: string, memberId: string) =>
    request<{ ok: boolean }>(
      `/api/v1/calendars/${encodeURIComponent(calendarId)}/shares/${encodeURIComponent(memberId)}`,
      {
        method: 'DELETE',
      },
    ),
};
