import React, { useEffect, useState } from 'react';
import {
  api,
  ApiError,
  AuthSession,
  CalendarDto,
  CalendarShareDto,
  CreateInvitationResponse,
  DeviceDto,
  ExternalCalendarDto,
  InvitationDto,
  MemberDto,
  PairingCodeResponse,
  ServerInfo,
  setCsrfToken,
} from '../api/client';
import { CalendarScheduleView } from '../calendar/CalendarScheduleView';
import { WallDashboardPage } from '../pages/WallDashboardPage';

type AuthTab = 'pair' | 'login' | 'invite';
type DashboardTab = 'wall' | 'schedule' | 'calendars' | 'family' | 'devices';

const ALL_PERMISSIONS = [
  'READ',
  'CREATE',
  'EDIT_OWN',
  'EDIT_ALL',
  'DELETE_OWN',
  'DELETE_ALL',
  'MANAGE_SHARING',
] as const;

export function App() {
  const [serverInfo, setServerInfo] = useState<ServerInfo | null>(null);
  const [session, setSession] = useState<AuthSession | null>(null);
  const [devices, setDevices] = useState<DeviceDto[]>([]);
  const [members, setMembers] = useState<MemberDto[]>([]);
  const [invitations, setInvitations] = useState<InvitationDto[]>([]);
  const [calendars, setCalendars] = useState<CalendarDto[]>([]);
  const [externalFeeds, setExternalFeeds] = useState<ExternalCalendarDto[]>([]);
  const [feedName, setFeedName] = useState('');
  const [feedUrl, setFeedUrl] = useState('');
  const [feedColor, setFeedColor] = useState('#10b981');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const [authTab, setAuthTab] = useState<AuthTab>(() =>
    window.location.pathname.startsWith('/pair') ? 'pair' : 'login',
  );
  const [dashboardTab, setDashboardTab] = useState<DashboardTab>('schedule');

  // Setup & auth forms
  const [familyName, setFamilyName] = useState('Our Family');
  const [displayName, setDisplayName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [deviceName, setDeviceName] = useState('My Browser');
  const [pairingCode, setPairingCode] = useState('');
  const [inviteCodeInput, setInviteCodeInput] = useState('');

  // Pairing & devices state
  const [generatedCode, setGeneratedCode] = useState<PairingCodeResponse | null>(null);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameValue, setRenameValue] = useState('');

  // Family settings state
  const [editFamilyName, setEditFamilyName] = useState('');
  const [editFamilyTz, setEditFamilyTz] = useState('');

  // Invitation form state
  const [inviteEmail, setInviteEmail] = useState('');
  const [inviteName, setInviteName] = useState('');
  const [inviteRole, setInviteRole] = useState<'ADMIN' | 'MEMBER' | 'VIEWER'>('MEMBER');
  const [createdInvite, setCreatedInvite] = useState<CreateInvitationResponse | null>(null);

  // Calendar form state
  const [calName, setCalName] = useState('');
  const [calDesc, setCalDesc] = useState('');
  const [calColor, setCalColor] = useState('#3b82f6');

  // Calendar sharing modal/panel state
  const [sharingCalendar, setSharingCalendar] = useState<CalendarDto | null>(null);
  const [calendarShares, setCalendarShares] = useState<CalendarShareDto[]>([]);
  const [shareMemberId, setShareMemberId] = useState('');
  const [sharePermissions, setSharePermissions] = useState<string[]>(['READ']);

  const [busy, setBusy] = useState(false);

  async function loadAuthenticatedData(me: AuthSession) {
    setEditFamilyName(me.family.name);
    setEditFamilyTz(me.family.timezone);
    const [devRes, memRes, calRes, feedRes] = await Promise.all([
      api.listDevices(),
      api.listMembers(),
      api.listCalendars(),
      api.listExternalCalendars(),
    ]);
    setDevices(devRes.devices);
    setMembers(memRes.members);
    setCalendars(calRes.calendars);
    setExternalFeeds(feedRes.feeds);
    if (me.member.role === 'OWNER' || me.member.role === 'ADMIN') {
      const invRes = await api.listInvitations();
      setInvitations(invRes.invitations);
    } else {
      setInvitations([]);
    }
  }

  async function refreshState() {
    setLoading(true);
    setError(null);
    try {
      const info = await api.getServerInfo();
      setServerInfo(info);
      if (info.initialized) {
        try {
          const me = await api.me();
          setCsrfToken(me.csrfToken);
          setSession(me);
          await loadAuthenticatedData(me);
        } catch {
          setCsrfToken(null);
          setSession(null);
          setDevices([]);
          setMembers([]);
          setCalendars([]);
          setInvitations([]);
        }
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Unable to reach HomeBoard server.');
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    void refreshState();
  }, []);

  async function handleSetup(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const tz = Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC';
      const result = await api.initializeSetup({
        familyName,
        displayName,
        email,
        password,
        timezone: tz,
        deviceName,
      });
      setCsrfToken(result.csrfToken);
      setSession(result);
      setServerInfo((prev) => (prev ? { ...prev, initialized: true } : prev));
      await loadAuthenticatedData(result);
      setNotice('HomeBoard family initialized. You are signed in as Owner.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Setup failed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleLogin(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const result = await api.login({ email, password, deviceName });
      setCsrfToken(result.csrfToken);
      setSession(result);
      await loadAuthenticatedData(result);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Sign-in failed.');
    } finally {
      setBusy(false);
    }
  }

  async function handlePair(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const result = await api.claimPairing({
        code: pairingCode,
        email,
        password,
        deviceName,
      });
      setCsrfToken(result.csrfToken);
      setSession(result);
      setPairingCode('');
      await loadAuthenticatedData(result);
      setNotice('Device paired successfully.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Pairing failed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleClaimInvitation(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const result = await api.claimInvitation({
        inviteCode: inviteCodeInput,
        password,
        displayName: displayName.trim() || undefined,
        deviceName,
      });
      setCsrfToken(result.csrfToken);
      setSession(result);
      setInviteCodeInput('');
      setPassword('');
      await loadAuthenticatedData(result);
      setNotice(`Welcome to ${result.family.name}! Your account is ready.`);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to claim invitation.');
    } finally {
      setBusy(false);
    }
  }

  async function handleUpdateFamily(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const updated = await api.updateFamily({
        name: editFamilyName,
        timezone: editFamilyTz,
      });
      setSession((prev) => (prev ? { ...prev, family: updated } : prev));
      setNotice('Family settings saved.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update family.');
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateInvitation(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const res = await api.createInvitation({
        email: inviteEmail,
        displayName: inviteName,
        role: inviteRole,
      });
      setCreatedInvite(res);
      setInviteEmail('');
      setInviteName('');
      const invRes = await api.listInvitations();
      setInvitations(invRes.invitations);
      setNotice('Invitation created. Share the one-time invite code with the family member.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to create invitation.');
    } finally {
      setBusy(false);
    }
  }

  async function handleUpdateMemberRole(memberId: string, role: string) {
    setBusy(true);
    setError(null);
    try {
      await api.updateMember(memberId, { role });
      const memRes = await api.listMembers();
      setMembers(memRes.members);
      setNotice('Member role updated.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update member.');
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteMember(memberId: string) {
    setBusy(true);
    setError(null);
    try {
      await api.deleteMember(memberId);
      const memRes = await api.listMembers();
      setMembers(memRes.members);
      setNotice('Member removed.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to remove member.');
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateCalendar(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api.createCalendar({
        name: calName,
        description: calDesc,
        color: calColor,
      });
      setCalName('');
      setCalDesc('');
      const calRes = await api.listCalendars();
      setCalendars(calRes.calendars);
      setNotice('Calendar created.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to create calendar.');
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteCalendar(calendarId: string) {
    setBusy(true);
    setError(null);
    try {
      await api.deleteCalendar(calendarId);
      if (sharingCalendar?.id === calendarId) {
        setSharingCalendar(null);
        setCalendarShares([]);
      }
      const calRes = await api.listCalendars();
      setCalendars(calRes.calendars);
      setNotice('Calendar deleted.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to delete calendar.');
    } finally {
      setBusy(false);
    }
  }

  async function openSharing(cal: CalendarDto) {
    setBusy(true);
    setError(null);
    try {
      const res = await api.listCalendarShares(cal.id);
      setSharingCalendar(cal);
      setCalendarShares(res.shares);
      const firstShareable = members.find((m) => m.id !== cal.ownerMemberId);
      setShareMemberId(firstShareable?.id ?? '');
      setSharePermissions(['READ']);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load calendar shares.');
    } finally {
      setBusy(false);
    }
  }

  function toggleSharePermission(perm: string) {
    setSharePermissions((prev) =>
      prev.includes(perm) ? prev.filter((p) => p !== perm) : [...prev, perm],
    );
  }

  async function handleSaveShare(e: React.FormEvent) {
    e.preventDefault();
    if (!sharingCalendar || !shareMemberId) return;
    setBusy(true);
    setError(null);
    try {
      await api.upsertCalendarShare(sharingCalendar.id, shareMemberId, sharePermissions);
      const res = await api.listCalendarShares(sharingCalendar.id);
      setCalendarShares(res.shares);
      setNotice('Calendar share saved.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to save share.');
    } finally {
      setBusy(false);
    }
  }

  async function handleRemoveShare(calendarId: string, memberId: string) {
    setBusy(true);
    setError(null);
    try {
      await api.deleteCalendarShare(calendarId, memberId);
      const res = await api.listCalendarShares(calendarId);
      setCalendarShares(res.shares);
      setNotice('Calendar share removed.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to remove share.');
    } finally {
      setBusy(false);
    }
  }

  async function handleCreateFeed(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await api.createExternalCalendar({
        name: feedName,
        feedUrl,
        color: feedColor,
      });
      setFeedName('');
      setFeedUrl('');
      const res = await api.listExternalCalendars();
      setExternalFeeds(res.feeds);
      setNotice('Private iCal feed saved. The URL is encrypted on the host and will not be shown again.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to add external feed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleSyncFeed(feedId: string) {
    setBusy(true);
    setError(null);
    try {
      const run = await api.syncExternalCalendar(feedId);
      const res = await api.listExternalCalendars();
      setExternalFeeds(res.feeds);
      if (run.status === 'ERROR') {
        setError(run.errorMessage ?? 'Feed sync failed.');
      } else {
        setNotice(`Feed synced (${run.status}: ${run.eventsUpserted} upserted, ${run.eventsRemoved} removed).`);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to sync feed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteFeed(feedId: string) {
    setBusy(true);
    setError(null);
    try {
      await api.deleteExternalCalendar(feedId);
      const res = await api.listExternalCalendars();
      setExternalFeeds(res.feeds);
      setNotice('External feed removed.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to remove feed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleGenerateCode(displayOnly = false) {
    setBusy(true);
    setError(null);
    try {
      const res = await api.generatePairingCode(displayOnly);
      setGeneratedCode(res);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to generate pairing code.');
    } finally {
      setBusy(false);
    }
  }

  async function handleRenameDevice(deviceId: string) {
    setBusy(true);
    setError(null);
    try {
      await api.renameDevice(deviceId, renameValue);
      setRenamingId(null);
      setRenameValue('');
      const list = await api.listDevices();
      setDevices(list.devices);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to rename device.');
    } finally {
      setBusy(false);
    }
  }

  async function handleRevokeDevice(deviceId: string, isCurrent: boolean) {
    setBusy(true);
    setError(null);
    try {
      await api.revokeDevice(deviceId);
      if (isCurrent) {
        setCsrfToken(null);
        setSession(null);
        setDevices([]);
      } else {
        const list = await api.listDevices();
        setDevices(list.devices);
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to revoke device.');
    } finally {
      setBusy(false);
    }
  }

  async function handleRevokeAll() {
    setBusy(true);
    setError(null);
    try {
      await api.revokeAllSessions();
      setCsrfToken(null);
      setSession(null);
      setDevices([]);
      setNotice('All sessions have been revoked.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to revoke sessions.');
    } finally {
      setBusy(false);
    }
  }

  async function handleLogout() {
    setBusy(true);
    setError(null);
    try {
      await api.logout();
      setCsrfToken(null);
      setSession(null);
      setDevices([]);
      setMembers([]);
      setCalendars([]);
      setInvitations([]);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Logout failed.');
    } finally {
      setBusy(false);
    }
  }

  if (loading) {
    return (
      <main className="page">
        <div className="card">Loading HomeBoard...</div>
      </main>
    );
  }

  const isOwner = session?.member.role === 'OWNER';
  const isOwnerOrAdmin = session?.member.role === 'OWNER' || session?.member.role === 'ADMIN';

  return (
    <main className="page">
      <header className="header">
        <div>
          <h1 className="title">HomeBoard</h1>
          <p className="subtitle">
            {serverInfo
              ? `${serverInfo.deviceName} · v${serverInfo.version}`
              : 'Self-hosted family calendar & dashboard'}
          </p>
        </div>
        {session && (
          <div className="row">
            <span className="muted">
              {session.member.displayName} ({session.member.role})
            </span>
            <button className="btn btn-secondary" onClick={handleLogout} disabled={busy}>
              Sign Out
            </button>
          </div>
        )}
      </header>

      {error && <div className="error">{error}</div>}
      {notice && <div className="notice">{notice}</div>}

      {serverInfo && !serverInfo.initialized && (
        <section className="card">
          <h2>First-Run Owner Setup</h2>
          <p className="muted">
            Create your HomeBoard family and initial Owner account on this host device.
          </p>
          <form className="form" onSubmit={handleSetup}>
            <div className="field">
              <label htmlFor="familyName">Family Name</label>
              <input
                id="familyName"
                className="input"
                value={familyName}
                onChange={(e) => setFamilyName(e.target.value)}
                required
              />
            </div>
            <div className="field">
              <label htmlFor="displayName">Owner Display Name</label>
              <input
                id="displayName"
                className="input"
                value={displayName}
                onChange={(e) => setDisplayName(e.target.value)}
                placeholder="e.g. Alex"
                required
              />
            </div>
            <div className="field">
              <label htmlFor="email">Owner Email</label>
              <input
                id="email"
                type="email"
                className="input"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="alex@example.local"
                required
              />
            </div>
            <div className="field">
              <label htmlFor="password">Password (min 8 characters)</label>
              <input
                id="password"
                type="password"
                className="input"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                minLength={8}
                required
              />
            </div>
            <div className="field">
              <label htmlFor="deviceName">This Browser Name</label>
              <input
                id="deviceName"
                className="input"
                value={deviceName}
                onChange={(e) => setDeviceName(e.target.value)}
                placeholder="e.g. Living Room Laptop"
                required
              />
            </div>
            <div>
              <button className="btn" type="submit" disabled={busy}>
                {busy ? 'Creating...' : 'Initialize HomeBoard'}
              </button>
            </div>
          </form>
        </section>
      )}

      {serverInfo?.initialized && !session && (
        <section className="card">
          <div className="tabs">
            <button
              type="button"
              className={`tab ${authTab === 'pair' ? 'active' : ''}`}
              onClick={() => setAuthTab('pair')}
            >
              Join / Pair Device
            </button>
            <button
              type="button"
              className={`tab ${authTab === 'login' ? 'active' : ''}`}
              onClick={() => setAuthTab('login')}
            >
              Sign In
            </button>
            <button
              type="button"
              className={`tab ${authTab === 'invite' ? 'active' : ''}`}
              onClick={() => setAuthTab('invite')}
            >
              Claim Invitation
            </button>
          </div>

          {authTab === 'pair' && (
            <form className="form" onSubmit={handlePair}>
              <div className="field">
                <label htmlFor="pairCode">6-Digit Pairing Code (from Host App)</label>
                <input
                  id="pairCode"
                  className="input"
                  value={pairingCode}
                  onChange={(e) => setPairingCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                  placeholder="123456"
                  inputMode="numeric"
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="pairEmail">Family Account Email</label>
                <input
                  id="pairEmail"
                  type="email"
                  className="input"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="pairPassword">Password</label>
                <input
                  id="pairPassword"
                  type="password"
                  className="input"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="pairDevice">Device Name</label>
                <input
                  id="pairDevice"
                  className="input"
                  value={deviceName}
                  onChange={(e) => setDeviceName(e.target.value)}
                  placeholder="e.g. Kitchen Tablet"
                  required
                />
              </div>
              <div>
                <button className="btn" type="submit" disabled={busy}>
                  {busy ? 'Pairing...' : 'Pair This Browser'}
                </button>
              </div>
            </form>
          )}

          {authTab === 'login' && (
            <form className="form" onSubmit={handleLogin}>
              <div className="field">
                <label htmlFor="loginEmail">Email</label>
                <input
                  id="loginEmail"
                  type="email"
                  className="input"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="loginPassword">Password</label>
                <input
                  id="loginPassword"
                  type="password"
                  className="input"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="loginDevice">Browser Name</label>
                <input
                  id="loginDevice"
                  className="input"
                  value={deviceName}
                  onChange={(e) => setDeviceName(e.target.value)}
                  required
                />
              </div>
              <div>
                <button className="btn" type="submit" disabled={busy}>
                  {busy ? 'Signing In...' : 'Sign In'}
                </button>
              </div>
            </form>
          )}

          {authTab === 'invite' && (
            <form className="form" onSubmit={handleClaimInvitation}>
              <div className="field">
                <label htmlFor="inviteCodeInput">Invitation Code</label>
                <input
                  id="inviteCodeInput"
                  className="input"
                  value={inviteCodeInput}
                  onChange={(e) => setInviteCodeInput(e.target.value)}
                  placeholder="Paste invitation code from family owner/admin"
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="inviteDisplayName">Display Name (optional override)</label>
                <input
                  id="inviteDisplayName"
                  className="input"
                  value={displayName}
                  onChange={(e) => setDisplayName(e.target.value)}
                  placeholder="Leave blank to use invited name"
                />
              </div>
              <div className="field">
                <label htmlFor="invitePassword">Choose Password (min 8 characters)</label>
                <input
                  id="invitePassword"
                  type="password"
                  className="input"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  minLength={8}
                  required
                />
              </div>
              <div className="field">
                <label htmlFor="inviteDevice">Browser Name</label>
                <input
                  id="inviteDevice"
                  className="input"
                  value={deviceName}
                  onChange={(e) => setDeviceName(e.target.value)}
                  required
                />
              </div>
              <div>
                <button className="btn" type="submit" disabled={busy}>
                  {busy ? 'Joining...' : 'Join Family'}
                </button>
              </div>
            </form>
          )}
        </section>
      )}

      {session && (
        <>
          <div className="tabs">
            <button
              type="button"
              className={`tab ${dashboardTab === 'schedule' ? 'active' : ''}`}
              onClick={() => setDashboardTab('schedule')}
            >
              Schedule
            </button>
            <button
              type="button"
              className={`tab ${dashboardTab === 'calendars' ? 'active' : ''}`}
              onClick={() => setDashboardTab('calendars')}
            >
              Calendars ({calendars.length})
            </button>
            <button
              type="button"
              className={`tab ${dashboardTab === 'family' ? 'active' : ''}`}
              onClick={() => setDashboardTab('family')}
            >
              Family &amp; Members ({members.length})
            </button>
            <button
              type="button"
              className={`tab ${dashboardTab === 'devices' ? 'active' : ''}`}
              onClick={() => setDashboardTab('devices')}
            >
              Devices &amp; Pairing ({devices.length})
            </button>
            <button
              className={`tab ${dashboardTab === 'wall' ? 'active' : ''}`}
              onClick={() => setDashboardTab('wall')}
            >
              Wall Display
            </button>
          </div>

          {dashboardTab === 'wall' && (
            <WallDashboardPage session={session} calendars={calendars} />
          )}

          {dashboardTab === 'schedule' && (
            <CalendarScheduleView
              calendars={calendars}
              currentMemberId={session.member.id}
              defaultTimezone={session.family.timezone}
              onError={setError}
              onNotice={setNotice}
            />
          )}

          {dashboardTab === 'calendars' && (
            <>
              {session.member.role !== 'VIEWER' && (
                <section className="card">
                  <h2>Create Calendar</h2>
                  <form className="form" onSubmit={handleCreateCalendar}>
                    <div className="row">
                      <div className="field" style={{ flex: 1 }}>
                        <label htmlFor="calName">Name</label>
                        <input
                          id="calName"
                          className="input"
                          value={calName}
                          onChange={(e) => setCalName(e.target.value)}
                          placeholder="e.g. Family, Work, School"
                          required
                        />
                      </div>
                      <div className="field">
                        <label htmlFor="calColor">Color</label>
                        <input
                          id="calColor"
                          type="color"
                          className="input"
                          style={{ width: '64px', padding: '0.2rem' }}
                          value={calColor}
                          onChange={(e) => setCalColor(e.target.value)}
                        />
                      </div>
                    </div>
                    <div className="field">
                      <label htmlFor="calDesc">Description</label>
                      <input
                        id="calDesc"
                        className="input"
                        value={calDesc}
                        onChange={(e) => setCalDesc(e.target.value)}
                        placeholder="Optional description"
                      />
                    </div>
                    <div>
                      <button className="btn" type="submit" disabled={busy}>
                        Create Calendar
                      </button>
                    </div>
                  </form>
                </section>
              )}

              <section className="card">
                <h2>Accessible Calendars ({calendars.length})</h2>
                {calendars.length === 0 ? (
                  <p className="muted">No calendars available yet.</p>
                ) : (
                  calendars.map((cal) => {
                    const canShare = cal.permissions.includes('MANAGE_SHARING');
                    const canDelete = isOwnerOrAdmin || cal.ownerMemberId === session.member.id;
                    return (
                      <div key={cal.id} className="device-item">
                        <div>
                          <div className="row">
                            <span
                              style={{
                                display: 'inline-block',
                                width: '12px',
                                height: '12px',
                                borderRadius: '999px',
                                backgroundColor: cal.color,
                              }}
                            />
                            <strong>{cal.name}</strong>
                            {cal.isArchived && <span className="badge">Archived</span>}
                          </div>
                          {cal.description && <div className="muted">{cal.description}</div>}
                          <div className="muted">
                            Timezone: {cal.timezone} · Permissions: {cal.permissions.join(', ')}
                          </div>
                        </div>
                        <div className="row">
                          {canShare && (
                            <button
                              className="btn btn-secondary"
                              onClick={() => openSharing(cal)}
                              disabled={busy}
                            >
                              Sharing
                            </button>
                          )}
                          {canDelete && (
                            <button
                              className="btn btn-danger"
                              onClick={() => handleDeleteCalendar(cal.id)}
                              disabled={busy}
                            >
                              Delete
                            </button>
                          )}
                        </div>
                      </div>
                    );
                  })
                )}
              </section>

              {sharingCalendar && (
                <section className="card">
                  <div className="header" style={{ marginBottom: '1rem' }}>
                    <h2>Sharing: {sharingCalendar.name}</h2>
                    <button
                      className="btn btn-secondary"
                      onClick={() => setSharingCalendar(null)}
                    >
                      Close
                    </button>
                  </div>
                  <form className="form" onSubmit={handleSaveShare} style={{ marginBottom: '1rem' }}>
                    <div className="field">
                      <label htmlFor="shareMember">Family Member</label>
                      <select
                        id="shareMember"
                        className="input"
                        value={shareMemberId}
                        onChange={(e) => setShareMemberId(e.target.value)}
                        required
                      >
                        <option value="">Select member...</option>
                        {members
                          .filter((m) => m.id !== sharingCalendar.ownerMemberId)
                          .map((m) => (
                            <option key={m.id} value={m.id}>
                              {m.displayName} ({m.role}) — {m.email}
                            </option>
                          ))}
                      </select>
                    </div>
                    <div className="field">
                      <label>Permissions</label>
                      <div className="row">
                        {ALL_PERMISSIONS.map((perm) => (
                          <label key={perm} style={{ display: 'flex', gap: '0.35rem', alignItems: 'center' }}>
                            <input
                              type="checkbox"
                              checked={sharePermissions.includes(perm)}
                              onChange={() => toggleSharePermission(perm)}
                            />
                            <span>{perm}</span>
                          </label>
                        ))}
                      </div>
                    </div>
                    <div>
                      <button className="btn" type="submit" disabled={busy || !shareMemberId}>
                        Save Share
                      </button>
                    </div>
                  </form>

                  {calendarShares.length === 0 ? (
                    <p className="muted">Not explicitly shared with any members yet.</p>
                  ) : (
                    calendarShares.map((s) => (
                      <div key={s.memberId} className="device-item">
                        <div>
                          <strong>{s.memberDisplayName}</strong> ({s.memberRole})
                          <div className="muted">{s.permissions.join(', ')}</div>
                        </div>
                        <button
                          className="btn btn-danger"
                          onClick={() => handleRemoveShare(s.calendarId, s.memberId)}
                          disabled={busy}
                        >
                          Remove
                        </button>
                      </div>
                    ))
                  )}
                </section>
              )}

              <section className="card">
                <h2>External Private iCal Feeds (Read-Only)</h2>
                <p className="muted">
                  Import Google Calendar or other private ICS feeds without OAuth. Feed URLs are encrypted on the host and never shown again after saving. Note that external provider refresh timing (such as Google Calendar) is controlled partly by the provider and may not be immediate.
                </p>
                {isOwnerOrAdmin && (
                  <form className="form" onSubmit={handleCreateFeed} style={{ marginBottom: '1rem' }}>
                    <div className="row">
                      <div className="field" style={{ flex: 1 }}>
                        <label htmlFor="feedName">Feed Name</label>
                        <input
                          id="feedName"
                          className="input"
                          value={feedName}
                          onChange={(e) => setFeedName(e.target.value)}
                          placeholder="e.g. Google Personal (Read-Only)"
                          required
                        />
                      </div>
                      <div className="field">
                        <label htmlFor="feedColor">Color</label>
                        <input
                          id="feedColor"
                          type="color"
                          className="input"
                          style={{ width: '64px', padding: '0.2rem' }}
                          value={feedColor}
                          onChange={(e) => setFeedColor(e.target.value)}
                        />
                      </div>
                    </div>
                    <div className="field">
                      <label htmlFor="feedUrl">Private iCal / ICS URL (HTTPS)</label>
                      <input
                        id="feedUrl"
                        type="url"
                        className="input"
                        value={feedUrl}
                        onChange={(e) => setFeedUrl(e.target.value)}
                        placeholder="https://calendar.google.com/calendar/ical/..."
                        required
                      />
                    </div>
                    <div>
                      <button className="btn" type="submit" disabled={busy}>
                        Add Private iCal Feed
                      </button>
                    </div>
                  </form>
                )}

                {externalFeeds.length === 0 ? (
                  <p className="muted">No external iCal feeds configured.</p>
                ) : (
                  externalFeeds.map((feed) => (
                    <div key={feed.id} className="device-item">
                      <div>
                        <div className="row">
                          <span
                            style={{
                              width: '12px',
                              height: '12px',
                              borderRadius: '999px',
                              backgroundColor: feed.color,
                              display: 'inline-block',
                            }}
                          />
                          <strong>{feed.name}</strong>
                          <span className="badge">{feed.lastSyncStatus}</span>
                        </div>
                        <div className="muted">
                          URL configured (redacted) · Sync every {feed.syncIntervalMinutes} min
                          {feed.lastSyncAtEpochMs
                            ? ` · Last sync: ${new Date(feed.lastSyncAtEpochMs).toLocaleString()}`
                            : ''}
                        </div>
                        {feed.lastError && <div className="error">{feed.lastError}</div>}
                      </div>
                      {isOwnerOrAdmin && (
                        <div className="row">
                          <button
                            className="btn btn-secondary"
                            onClick={() => handleSyncFeed(feed.id)}
                            disabled={busy}
                          >
                            Sync Now
                          </button>
                          <button
                            className="btn btn-danger"
                            onClick={() => handleDeleteFeed(feed.id)}
                            disabled={busy}
                          >
                            Remove
                          </button>
                        </div>
                      )}
                    </div>
                  ))
                )}
              </section>
            </>
          )}

          {dashboardTab === 'family' && (
            <>
              <section className="card">
                <h2>Family Settings</h2>
                {isOwner ? (
                  <form className="form" onSubmit={handleUpdateFamily}>
                    <div className="field">
                      <label htmlFor="editFamilyName">Family Name</label>
                      <input
                        id="editFamilyName"
                        className="input"
                        value={editFamilyName}
                        onChange={(e) => setEditFamilyName(e.target.value)}
                        required
                      />
                    </div>
                    <div className="field">
                      <label htmlFor="editFamilyTz">Timezone</label>
                      <input
                        id="editFamilyTz"
                        className="input"
                        value={editFamilyTz}
                        onChange={(e) => setEditFamilyTz(e.target.value)}
                        required
                      />
                    </div>
                    <div>
                      <button className="btn" type="submit" disabled={busy}>
                        Save Family Settings
                      </button>
                    </div>
                  </form>
                ) : (
                  <p className="muted">
                    <strong>{session.family.name}</strong> · Timezone: {session.family.timezone}
                  </p>
                )}
              </section>

              <section className="card">
                <h2>Family Members ({members.length})</h2>
                {members.map((m) => (
                  <div key={m.id} className="device-item">
                    <div>
                      <strong>{m.displayName}</strong>{' '}
                      <span className="badge">{m.role}</span>
                      {!m.isActive && <span className="badge">Inactive</span>}
                      <div className="muted">{m.email}</div>
                    </div>
                    {isOwnerOrAdmin && m.role !== 'OWNER' && (
                      <div className="row">
                        <select
                          className="input"
                          style={{ width: '130px' }}
                          value={m.role}
                          onChange={(e) => handleUpdateMemberRole(m.id, e.target.value)}
                          disabled={busy || (!isOwner && m.role === 'ADMIN')}
                        >
                          {isOwner && <option value="ADMIN">ADMIN</option>}
                          <option value="MEMBER">MEMBER</option>
                          <option value="VIEWER">VIEWER</option>
                        </select>
                        <button
                          className="btn btn-danger"
                          onClick={() => handleDeleteMember(m.id)}
                          disabled={busy || (!isOwner && m.role === 'ADMIN')}
                        >
                          Remove
                        </button>
                      </div>
                    )}
                  </div>
                ))}
              </section>

              {isOwnerOrAdmin && (
                <section className="card">
                  <h2>Invite Family Member</h2>
                  <form className="form" onSubmit={handleCreateInvitation}>
                    <div className="field">
                      <label htmlFor="invName">Display Name</label>
                      <input
                        id="invName"
                        className="input"
                        value={inviteName}
                        onChange={(e) => setInviteName(e.target.value)}
                        placeholder="e.g. Jordan"
                        required
                      />
                    </div>
                    <div className="field">
                      <label htmlFor="invEmail">Email</label>
                      <input
                        id="invEmail"
                        type="email"
                        className="input"
                        value={inviteEmail}
                        onChange={(e) => setInviteEmail(e.target.value)}
                        placeholder="jordan@example.local"
                        required
                      />
                    </div>
                    <div className="field">
                      <label htmlFor="invRole">Role</label>
                      <select
                        id="invRole"
                        className="input"
                        value={inviteRole}
                        onChange={(e) =>
                          setInviteRole(e.target.value as 'ADMIN' | 'MEMBER' | 'VIEWER')
                        }
                      >
                        {isOwner && <option value="ADMIN">ADMIN</option>}
                        <option value="MEMBER">MEMBER</option>
                        <option value="VIEWER">VIEWER</option>
                      </select>
                    </div>
                    <div>
                      <button className="btn" type="submit" disabled={busy}>
                        Create Invitation
                      </button>
                    </div>
                  </form>

                  {createdInvite && (
                    <div style={{ marginTop: '1rem' }}>
                      <p className="muted">
                        One-time invitation code for <strong>{createdInvite.invitation.email}</strong>:
                      </p>
                      <div className="code-box" style={{ fontSize: '1.1rem', letterSpacing: '0.05rem', wordBreak: 'break-all' }}>
                        {createdInvite.inviteCode}
                      </div>
                    </div>
                  )}

                  {invitations.length > 0 && (
                    <div style={{ marginTop: '1.5rem' }}>
                      <h3>Recent Invitations</h3>
                      {invitations.map((inv) => (
                        <div key={inv.id} className="device-item">
                          <div>
                            <strong>{inv.displayName}</strong> ({inv.role})
                            <div className="muted">{inv.email}</div>
                          </div>
                          <span className="badge">
                            {inv.claimedAtEpochMs
                              ? 'Claimed'
                              : inv.expiresAtEpochMs < Date.now()
                                ? 'Expired'
                                : 'Pending'}
                          </span>
                        </div>
                      ))}
                    </div>
                  )}
                </section>
              )}
            </>
          )}

          {dashboardTab === 'devices' && (
            <>
              <section className="card">
                <h2>{session.family.name}</h2>
                <p className="muted">
                  Signed in on <strong>{session.device.name}</strong> · Timezone: {session.family.timezone}
                </p>
                {isOwnerOrAdmin && !session.displayOnly && (
                  <div className="row" style={{ marginTop: '1rem' }}>
                    <button className="btn" onClick={() => handleGenerateCode(false)} disabled={busy}>
                      Generate 3-Minute Pairing Code
                    </button>
                    <button className="btn" onClick={() => handleGenerateCode(true)} disabled={busy}>
                      Generate Display-Only Code (Read-Only)
                    </button>
                    {isOwner && (
                      <button className="btn btn-danger" onClick={handleRevokeAll} disabled={busy}>
                        Revoke All Sessions
                      </button>
                    )}
                  </div>
                )}
                {generatedCode && (
                  <div style={{ marginTop: '1rem' }}>
                    <div className="code-box">{generatedCode.code}</div>
                    <p className="muted">
                      Single-use code. Expires at {new Date(generatedCode.expiresAtEpochMs).toLocaleTimeString()}.
                    </p>
                  </div>
                )}
              </section>

              <section className="card">
                <h2>Paired Browser Devices ({devices.length})</h2>
                {devices.length === 0 ? (
                  <p className="muted">No active paired devices.</p>
                ) : (
                  devices.map((device) => (
                    <div key={device.id} className="device-item">
                      <div>
                        <strong>{device.name}</strong>
                        {device.isCurrent && <span className="badge">This browser</span>}
                        <div className="muted">
                          Last seen: {new Date(device.lastSeenAtEpochMs).toLocaleString()}
                        </div>
                      </div>
                      <div className="row">
                        {renamingId === device.id ? (
                          <>
                            <input
                              className="input"
                              style={{ width: '200px' }}
                              value={renameValue}
                              onChange={(e) => setRenameValue(e.target.value)}
                              placeholder="New device name"
                            />
                            <button
                              className="btn"
                              onClick={() => handleRenameDevice(device.id)}
                              disabled={busy || !renameValue.trim()}
                            >
                              Save
                            </button>
                            <button
                              className="btn btn-secondary"
                              onClick={() => setRenamingId(null)}
                            >
                              Cancel
                            </button>
                          </>
                        ) : (
                          <>
                            <button
                              className="btn btn-secondary"
                              onClick={() => {
                                setRenamingId(device.id);
                                setRenameValue(device.name);
                              }}
                            >
                              Rename
                            </button>
                            <button
                              className="btn btn-danger"
                              onClick={() => handleRevokeDevice(device.id, device.isCurrent)}
                              disabled={busy}
                            >
                              Revoke
                            </button>
                          </>
                        )}
                      </div>
                    </div>
                  ))
                )}
              </section>
            </>
          )}
        </>
      )}
    </main>
  );
}
