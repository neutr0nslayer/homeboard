import React, { useEffect, useState } from 'react';
import {
  api,
  ApiError,
  AuthSession,
  DeviceDto,
  PairingCodeResponse,
  ServerInfo,
  setCsrfToken,
} from '../api/client';

type AuthTab = 'pair' | 'login';

export function App() {
  const [serverInfo, setServerInfo] = useState<ServerInfo | null>(null);
  const [session, setSession] = useState<AuthSession | null>(null);
  const [devices, setDevices] = useState<DeviceDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [authTab, setAuthTab] = useState<AuthTab>(() =>
    window.location.pathname.startsWith('/pair') ? 'pair' : 'login',
  );

  // Setup form
  const [familyName, setFamilyName] = useState('Our Family');
  const [displayName, setDisplayName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [deviceName, setDeviceName] = useState('My Browser');

  // Pairing form
  const [pairingCode, setPairingCode] = useState('');
  const [generatedCode, setGeneratedCode] = useState<PairingCodeResponse | null>(null);
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameValue, setRenameValue] = useState('');
  const [busy, setBusy] = useState(false);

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
          const list = await api.listDevices();
          setDevices(list.devices);
        } catch {
          setCsrfToken(null);
          setSession(null);
          setDevices([]);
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
      const list = await api.listDevices();
      setDevices(list.devices);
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
      const list = await api.listDevices();
      setDevices(list.devices);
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
      const list = await api.listDevices();
      setDevices(list.devices);
      setNotice('Device paired successfully.');
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Pairing failed.');
    } finally {
      setBusy(false);
    }
  }

  async function handleGenerateCode() {
    setBusy(true);
    setError(null);
    try {
      const res = await api.generatePairingCode();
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
          </div>

          {authTab === 'pair' ? (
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
          ) : (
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
        </section>
      )}

      {session && (
        <>
          <section className="card">
            <h2>{session.family.name}</h2>
            <p className="muted">
              Signed in on <strong>{session.device.name}</strong> · Timezone: {session.family.timezone}
            </p>
            {(session.member.role === 'OWNER' || session.member.role === 'ADMIN') && (
              <div className="row" style={{ marginTop: '1rem' }}>
                <button className="btn" onClick={handleGenerateCode} disabled={busy}>
                  Generate 3-Minute Pairing Code
                </button>
                {session.member.role === 'OWNER' && (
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
    </main>
  );
}
