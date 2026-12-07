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

export interface EventDto {
  id: string;
  calendarId: string;
  title: string;
  description: string;
  location: string;
  startAtEpochMs: number;
  endAtEpochMs: number;
  occurrenceStartEpochMs: number;
  occurrenceEndEpochMs: number;
  isRecurringInstance: boolean;
  allDay: boolean;
  timezone: string;
  colorOverride?: string | null;
  recurrenceRule?: string | null;
  attendeeMemberIds: string[];
  reminderMinutes: number[];
  sourceType: string;
  creatorMemberId: string;
  lastEditorMemberId: string;
  version: number;
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
}

export interface AuditLogDto {
  id: string;
  actorMemberId?: string | null;
  action: string;
  details: string;
  createdAtEpochMs: number;
}

export interface ExternalCalendarDto {
  id: string;
  name: string;
  configured: boolean;
  color: string;
  targetCalendarId?: string | null;
  syncIntervalMinutes: number;
  allowInsecureHttp: boolean;
  lastSyncAtEpochMs?: number | null;
  lastSyncStatus: string;
  lastError?: string | null;
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
}

export interface SyncRunDto {
  id: string;
  feedId: string;
  startedAtEpochMs: number;
  finishedAtEpochMs: number;
  status: string;
  eventsUpserted: number;
  eventsRemoved: number;
  errorMessage?: string | null;
}

export interface DeviceDto {
  id: string;
  name: string;
  memberId: string;
  userAgent: string;
  createdAtEpochMs: number;
  lastSeenAtEpochMs: number;
  isCurrent: boolean;
  displayOnly?: boolean;
}

export interface AuthSession {
  family: FamilyDto;
  member: MemberDto;
  device: DeviceDto;
  csrfToken: string;
  displayOnly?: boolean;
}

export interface PairingCodeResponse {
  code: string;
  expiresAtEpochMs: number;
  expiresInSeconds: number;
  displayOnly?: boolean;
}

export interface TaskDto {
  id: string;
  title: string;
  completed: boolean;
  dueDate?: string | null;
  assignedMemberId?: string | null;
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
}

export interface NoteDto {
  id: string;
  title: string;
  content: string;
  pinned: boolean;
  color: string;
  createdAtEpochMs: number;
  updatedAtEpochMs: number;
}

export interface AppSettingsDto {
  theme: 'DARK' | 'HIGH_CONTRAST';
  clockFormat: '12H' | '24H';
  weatherEnabled: boolean;
  weatherLocationName: string;
  weatherLatitude?: number | null;
  weatherLongitude?: number | null;
  weatherUnit: 'C' | 'F';
  updatedAtEpochMs: number;
}

export interface WeatherDto {
  status: 'OK' | 'OFFLINE' | 'DISABLED';
  locationName: string;
  temperature?: number | null;
  unit: string;
  weatherCode?: number | null;
  condition?: string | null;
  fetchedAtEpochMs?: number | null;
  message?: string | null;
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

  generatePairingCode: (displayOnly = false) =>
    request<PairingCodeResponse>('/api/v1/pairing/code', {
      method: 'POST',
      body: JSON.stringify({ displayOnly }),
    }),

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

  // Milestone 4: Events & Audit Log
  listEvents: (fromEpochMs: number, toEpochMs: number, calendarId?: string) => {
    const params = new URLSearchParams({
      from: String(fromEpochMs),
      to: String(toEpochMs),
    });
    if (calendarId) params.set('calendarId', calendarId);
    return request<{ events: EventDto[] }>(`/api/v1/events?${params.toString()}`);
  },

  createEvent: (
    calendarId: string,
    payload: {
      title: string;
      description?: string;
      location?: string;
      startAtEpochMs: number;
      endAtEpochMs: number;
      allDay?: boolean;
      timezone?: string;
      colorOverride?: string;
      recurrenceRule?: string;
      attendeeMemberIds?: string[];
      reminderMinutes?: number[];
    },
  ) =>
    request<EventDto>(`/api/v1/calendars/${encodeURIComponent(calendarId)}/events`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  updateEvent: (
    eventId: string,
    payload: {
      expectedVersion: number;
      title?: string;
      description?: string;
      location?: string;
      startAtEpochMs?: number;
      endAtEpochMs?: number;
      allDay?: boolean;
      timezone?: string;
      colorOverride?: string;
      recurrenceRule?: string;
      scope?: 'SERIES' | 'OCCURRENCE';
      occurrenceStartEpochMs?: number;
    },
  ) =>
    request<EventDto>(`/api/v1/events/${encodeURIComponent(eventId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  deleteEvent: (
    eventId: string,
    scope: 'SERIES' | 'OCCURRENCE' = 'SERIES',
    occurrenceStartEpochMs?: number,
  ) => {
    const params = new URLSearchParams({ scope });
    if (occurrenceStartEpochMs !== undefined) {
      params.set('occurrenceStart', String(occurrenceStartEpochMs));
    }
    return request<{ ok: boolean }>(
      `/api/v1/events/${encodeURIComponent(eventId)}?${params.toString()}`,
      { method: 'DELETE' },
    );
  },

  listAuditLogs: (limit = 50) =>
    request<{ logs: AuditLogDto[] }>(`/api/v1/audit-log?limit=${limit}`),

  // Milestone 5: External iCal Feeds
  listExternalCalendars: () =>
    request<{ feeds: ExternalCalendarDto[] }>('/api/v1/external-calendars'),

  createExternalCalendar: (payload: {
    name: string;
    feedUrl: string;
    color?: string;
    targetCalendarId?: string | null;
    syncIntervalMinutes?: number;
    allowInsecureHttp?: boolean;
  }) =>
    request<ExternalCalendarDto>('/api/v1/external-calendars', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  deleteExternalCalendar: (feedId: string) =>
    request<{ ok: boolean }>(`/api/v1/external-calendars/${encodeURIComponent(feedId)}`, {
      method: 'DELETE',
    }),

  syncExternalCalendar: (feedId: string) =>
    request<SyncRunDto>(`/api/v1/external-calendars/${encodeURIComponent(feedId)}/sync`, {
      method: 'POST',
    }),

  // Milestone 6: Wall Dashboard (Tasks, Notes, Settings, Weather)
  listTasks: () => request<{ tasks: TaskDto[] }>('/api/v1/tasks'),

  createTask: (payload: { title: string; dueDate?: string | null; assignedMemberId?: string | null }) =>
    request<TaskDto>('/api/v1/tasks', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  updateTask: (
    taskId: string,
    payload: { title?: string; completed?: boolean; dueDate?: string | null; assignedMemberId?: string | null },
  ) =>
    request<TaskDto>(`/api/v1/tasks/${encodeURIComponent(taskId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  deleteTask: (taskId: string) =>
    request<{ ok: boolean }>(`/api/v1/tasks/${encodeURIComponent(taskId)}`, {
      method: 'DELETE',
    }),

  listNotes: () => request<{ notes: NoteDto[] }>('/api/v1/notes'),

  createNote: (payload: { title: string; content?: string; pinned?: boolean; color?: string }) =>
    request<NoteDto>('/api/v1/notes', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  updateNote: (
    noteId: string,
    payload: { title?: string; content?: string; pinned?: boolean; color?: string },
  ) =>
    request<NoteDto>(`/api/v1/notes/${encodeURIComponent(noteId)}`, {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  deleteNote: (noteId: string) =>
    request<{ ok: boolean }>(`/api/v1/notes/${encodeURIComponent(noteId)}`, {
      method: 'DELETE',
    }),

  getSettings: () => request<AppSettingsDto>('/api/v1/settings'),

  updateSettings: (payload: Partial<Omit<AppSettingsDto, 'updatedAtEpochMs'>>) =>
    request<AppSettingsDto>('/api/v1/settings', {
      method: 'PATCH',
      body: JSON.stringify(payload),
    }),

  getWeather: () => request<WeatherDto>('/api/v1/weather'),
};
