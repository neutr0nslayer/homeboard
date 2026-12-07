import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  api,
  type AppSettingsDto,
  type AuthSession,
  type CalendarDto,
  type EventDto,
  type NoteDto,
  type TaskDto,
  type WeatherDto,
} from '../api/client';

interface WallDashboardPageProps {
  session: AuthSession;
  calendars: CalendarDto[];
}

export function WallDashboardPage({ session, calendars }: WallDashboardPageProps) {
  const isReadOnly = Boolean(session.displayOnly) || session.member.role === 'VIEWER';
  const isAdminOrOwner =
    !session.displayOnly && (session.member.role === 'OWNER' || session.member.role === 'ADMIN');

  const [now, setNow] = useState(() => new Date());
  const [settings, setSettings] = useState<AppSettingsDto>({
    theme: 'DARK',
    clockFormat: '12H',
    weatherEnabled: false,
    weatherLocationName: '',
    weatherLatitude: null,
    weatherLongitude: null,
    weatherUnit: 'C',
    updatedAtEpochMs: 0,
  });
  const [localTheme, setLocalTheme] = useState<'DARK' | 'HIGH_CONTRAST' | null>(null);
  const [weather, setWeather] = useState<WeatherDto | null>(null);
  const [events, setEvents] = useState<EventDto[]>([]);
  const [tasks, setTasks] = useState<TaskDto[]>([]);
  const [notes, setNotes] = useState<NoteDto[]>([]);
  const [hiddenCalendars, setHiddenCalendars] = useState<Record<string, boolean>>({});
  const [isFullscreen, setIsFullscreen] = useState(false);
  const [showSettingsPanel, setShowSettingsPanel] = useState(false);

  // Quick-add forms (only when !isReadOnly)
  const [newTaskTitle, setNewTaskTitle] = useState('');
  const [newNoteTitle, setNewNoteTitle] = useState('');
  const [newNoteContent, setNewNoteContent] = useState('');
  const [showTasks, setShowTasks] = useState<boolean>(() => localStorage.getItem('homeboard_show_tasks') !== 'false');
  const [showNotes, setShowNotes] = useState<boolean>(() => localStorage.getItem('homeboard_show_notes') !== 'false');

  const toggleShowTasks = () => {
    setShowTasks((prev) => {
      const next = !prev;
      localStorage.setItem('homeboard_show_tasks', String(next));
      return next;
    });
  };

  const toggleShowNotes = () => {
    setShowNotes((prev) => {
      const next = !prev;
      localStorage.setItem('homeboard_show_notes', String(next));
      return next;
    });
  };

  // Settings form state
  const [weatherEnabledInput, setWeatherEnabledInput] = useState(false);
  const [weatherLocInput, setWeatherLocInput] = useState('');
  const [weatherLatInput, setWeatherLatInput] = useState('');
  const [weatherLonInput, setWeatherLonInput] = useState('');
  const [weatherUnitInput, setWeatherUnitInput] = useState<'C' | 'F'>('C');
  const [clockFormatInput, setClockFormatInput] = useState<'12H' | '24H'>('12H');
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  const containerRef = useRef<HTMLDivElement | null>(null);
  const activeTheme = localTheme ?? settings.theme;
  const highContrast = activeTheme === 'HIGH_CONTRAST';

  // Live clock tick every second
  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(id);
  }, []);

  // Track fullscreen state
  useEffect(() => {
    const onFsChange = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener('fullscreenchange', onFsChange);
    return () => document.removeEventListener('fullscreenchange', onFsChange);
  }, []);

  const loadAll = useCallback(async () => {
    const startOfMonth = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
    const endRange = new Date(now.getFullYear(), now.getMonth() + 1, 14).getTime();
    try {
      const [evRes, taskRes, noteRes, setRes, weatherRes] = await Promise.all([
        api.listEvents(startOfMonth, endRange),
        api.listTasks(),
        api.listNotes(),
        api.getSettings(),
        api.getWeather(),
      ]);
      setEvents(evRes.events);
      setTasks(taskRes.tasks);
      setNotes(noteRes.notes);
      setSettings(setRes);
      setWeatherEnabledInput(setRes.weatherEnabled);
      setWeatherLocInput(setRes.weatherLocationName);
      setWeatherLatInput(setRes.weatherLatitude != null ? String(setRes.weatherLatitude) : '');
      setWeatherLonInput(setRes.weatherLongitude != null ? String(setRes.weatherLongitude) : '');
      setWeatherUnitInput(setRes.weatherUnit);
      setClockFormatInput(setRes.clockFormat);
      setWeather(weatherRes);
    } catch {
      // Keep last known data on transient offline error
    }
  }, [now.getFullYear(), now.getMonth()]);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  // WebSocket live refresh
  useEffect(() => {
    const proto = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const ws = new WebSocket(`${proto}//${window.location.host}/ws`);
    ws.onmessage = () => {
      loadAll();
    };
    return () => ws.close();
  }, [loadAll]);

  // Android TV / D-pad arrow key navigation between focusable dashboard controls
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT')) {
        return;
      }
      if (e.key === 'f' || e.key === 'F') {
        toggleFullscreen();
        return;
      }
      if (!['ArrowRight', 'ArrowLeft', 'ArrowDown', 'ArrowUp'].includes(e.key)) return;
      const root = containerRef.current;
      if (!root) return;
      const focusables = Array.from(
        root.querySelectorAll<HTMLElement>('button:not(:disabled), [tabindex="0"]'),
      );
      if (focusables.length === 0) return;
      const idx = focusables.indexOf(document.activeElement as HTMLElement);
      if (idx === -1) {
        focusables[0].focus();
        e.preventDefault();
        return;
      }
      const delta = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : -1;
      const next = focusables[(idx + delta + focusables.length) % focusables.length];
      next.focus();
      e.preventDefault();
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  const toggleFullscreen = async () => {
    try {
      if (!document.fullscreenElement) {
        await document.documentElement.requestFullscreen();
      } else {
        await document.exitFullscreen();
      }
    } catch {
      // Fullscreen may be blocked by browser policy
    }
  };

  const toggleTheme = async () => {
    const next: 'DARK' | 'HIGH_CONTRAST' = highContrast ? 'DARK' : 'HIGH_CONTRAST';
    setLocalTheme(next);
    if (isAdminOrOwner) {
      try {
        const saved = await api.updateSettings({ theme: next });
        setSettings(saved);
      } catch {
        // local override still applies
      }
    }
  };

  const handleSaveSettings = async (e: React.FormEvent) => {
    e.preventDefault();
    setStatusMsg(null);
    try {
      const lat = weatherLatInput.trim() ? Number(weatherLatInput.trim()) : null;
      const lon = weatherLonInput.trim() ? Number(weatherLonInput.trim()) : null;
      const saved = await api.updateSettings({
        clockFormat: clockFormatInput,
        weatherEnabled: weatherEnabledInput,
        weatherLocationName: weatherLocInput.trim(),
        weatherLatitude: Number.isFinite(lat) ? lat : null,
        weatherLongitude: Number.isFinite(lon) ? lon : null,
        weatherUnit: weatherUnitInput,
      });
      setSettings(saved);
      const w = await api.getWeather();
      setWeather(w);
      setShowSettingsPanel(false);
      setStatusMsg('Dashboard settings saved.');
    } catch (err: unknown) {
      setStatusMsg(err instanceof Error ? err.message : 'Failed to save settings');
    }
  };

  const handleAddTask = async (e: React.FormEvent) => {
    e.preventDefault();
    const title = newTaskTitle.trim();
    if (!title || isReadOnly) return;
    try {
      await api.createTask({ title });
      setNewTaskTitle('');
      const res = await api.listTasks();
      setTasks(res.tasks);
    } catch {
      // ignore
    }
  };

  const handleToggleTask = async (task: TaskDto) => {
    if (isReadOnly) return;
    try {
      await api.updateTask(task.id, { completed: !task.completed });
      const res = await api.listTasks();
      setTasks(res.tasks);
    } catch {
      // ignore
    }
  };

  const handleDeleteTask = async (taskId: string) => {
    if (isReadOnly) return;
    try {
      await api.deleteTask(taskId);
      setTasks((prev) => prev.filter((t) => t.id !== taskId));
    } catch {
      // ignore
    }
  };

  const handleAddNote = async (e: React.FormEvent) => {
    e.preventDefault();
    const title = newNoteTitle.trim();
    if (!title || isReadOnly) return;
    try {
      await api.createNote({ title, content: newNoteContent.trim() });
      setNewNoteTitle('');
      setNewNoteContent('');
      const res = await api.listNotes();
      setNotes(res.notes);
    } catch {
      // ignore
    }
  };

  const handleTogglePinNote = async (note: NoteDto) => {
    if (isReadOnly) return;
    try {
      await api.updateNote(note.id, { pinned: !note.pinned });
      const res = await api.listNotes();
      setNotes(res.notes);
    } catch {
      // ignore
    }
  };

  const handleDeleteNote = async (noteId: string) => {
    if (isReadOnly) return;
    try {
      await api.deleteNote(noteId);
      setNotes((prev) => prev.filter((n) => n.id !== noteId));
    } catch {
      // ignore
    }
  };

  // Clock & date formatting
  const timeString = now.toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    hour12: settings.clockFormat === '12H',
  });
  const dateString = now.toLocaleDateString([], {
    weekday: 'long',
    month: 'long',
    day: 'numeric',
    year: 'numeric',
  });

  // Month grid
  const monthDays = useMemo(() => {
    const year = now.getFullYear();
    const month = now.getMonth();
    const firstDay = new Date(year, month, 1).getDay();
    const daysInMonth = new Date(year, month + 1, 0).getDate();
    const cells: Array<{ day: number | null; key: string }> = [];
    for (let i = 0; i < firstDay; i++) cells.push({ day: null, key: `pad-${i}` });
    for (let d = 1; d <= daysInMonth; d++) cells.push({ day: d, key: `day-${d}` });
    return cells;
  }, [now.getFullYear(), now.getMonth()]);

  const visibleEvents = useMemo(() => {
    return events.filter((ev) => !hiddenCalendars[ev.calendarId]);
  }, [events, hiddenCalendars]);

  const upcomingAgenda = useMemo(() => {
    const cutoff = now.getTime() - 60 * 60 * 1000;
    return visibleEvents
      .filter((ev) => ev.occurrenceEndEpochMs >= cutoff)
      .sort((a, b) => a.occurrenceStartEpochMs - b.occurrenceStartEpochMs)
      .slice(0, 10);
  }, [visibleEvents, now]);

  const eventDaysInMonth = useMemo(() => {
    const set = new Set<number>();
    const y = now.getFullYear();
    const m = now.getMonth();
    for (const ev of visibleEvents) {
      const d = new Date(ev.occurrenceStartEpochMs);
      if (d.getFullYear() === y && d.getMonth() === m) set.add(d.getDate());
    }
    return set;
  }, [visibleEvents, now]);

  // Theme tokens
  const surfaceBg = highContrast ? '#000000' : '#0f172a';
  const cardBg = highContrast ? '#09090b' : '#1e293b';
  const borderColor = highContrast ? '#ffffff' : '#334155';
  const textColor = '#ffffff';
  const mutedColor = highContrast ? '#e2e8f0' : '#94a3b8';

  return (
    <div
      ref={containerRef}
      style={{
        background: surfaceBg,
        color: textColor,
        padding: '1.25rem',
        borderRadius: 16,
        border: `2px solid ${borderColor}`,
        minHeight: '78vh',
      }}
    >
      {/* Top Bar: Clock, Date, Weather, Controls */}
      <div
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          justifyContent: 'space-between',
          alignItems: 'center',
          gap: '1rem',
          paddingBottom: '1rem',
          borderBottom: `1px solid ${borderColor}`,
          marginBottom: '1.25rem',
        }}
      >
        <div>
          <div style={{ fontSize: '3.25rem', fontWeight: 800, lineHeight: 1.05, letterSpacing: '-0.02em' }}>
            {timeString}
          </div>
          <div style={{ fontSize: '1.2rem', color: mutedColor, marginTop: '0.25rem' }}>
            {dateString} · {session.family.name}
            {session.displayOnly && (
              <span
                style={{
                  marginLeft: '0.75rem',
                  fontSize: '0.8rem',
                  padding: '0.2rem 0.55rem',
                  borderRadius: 999,
                  border: `1px solid ${borderColor}`,
                  color: '#facc15',
                }}
              >
                Read-Only Display
              </span>
            )}
          </div>
        </div>

        {/* Weather Widget */}
        <div
          style={{
            background: cardBg,
            border: `1px solid ${borderColor}`,
            borderRadius: 12,
            padding: '0.75rem 1.1rem',
            minWidth: 210,
          }}
        >
          {weather?.status === 'OK' && weather.temperature != null ? (
            <>
              <div style={{ fontSize: '1.75rem', fontWeight: 700 }}>
                {Math.round(weather.temperature)}°{weather.unit}
              </div>
              <div style={{ fontSize: '0.9rem', color: mutedColor }}>
                {weather.condition} · {weather.locationName}
              </div>
            </>
          ) : weather?.status === 'OFFLINE' ? (
            <>
              <div style={{ fontSize: '1rem', fontWeight: 700, color: '#fbbf24' }}>Weather Offline</div>
              <div style={{ fontSize: '0.85rem', color: mutedColor }}>
                {weather.locationName || 'Open-Meteo unreachable'}
              </div>
            </>
          ) : (
            <>
              <div style={{ fontSize: '0.95rem', fontWeight: 600 }}>Weather Off</div>
              <div style={{ fontSize: '0.82rem', color: mutedColor }}>
                Enable in Dashboard Settings (Open-Meteo)
              </div>
            </>
          )}
        </div>

        {/* Display Controls (TV/Touch friendly) */}
        <div style={{ display: 'flex', gap: '0.6rem', flexWrap: 'wrap' }}>
          <button
            type="button"
            onClick={toggleShowTasks}
            style={{
              padding: '0.75rem 1.1rem',
              fontSize: '0.95rem',
              fontWeight: 700,
              borderRadius: 10,
              border: `2px solid ${borderColor}`,
              background: cardBg,
              color: textColor,
              cursor: 'pointer',
            }}
          >
            {showTasks ? 'Hide Tasks' : 'Show Tasks'}
          </button>
          <button
            type="button"
            onClick={toggleShowNotes}
            style={{
              padding: '0.75rem 1.1rem',
              fontSize: '0.95rem',
              fontWeight: 700,
              borderRadius: 10,
              border: `2px solid ${borderColor}`,
              background: cardBg,
              color: textColor,
              cursor: 'pointer',
            }}
          >
            {showNotes ? 'Hide Notes' : 'Show Notes'}
          </button>
          <button
            type="button"
            onClick={toggleTheme}
            style={{
              padding: '0.75rem 1.1rem',
              fontSize: '0.95rem',
              fontWeight: 700,
              borderRadius: 10,
              border: `2px solid ${borderColor}`,
              background: cardBg,
              color: textColor,
              cursor: 'pointer',
            }}
          >
            {highContrast ? 'Dark Theme' : 'High Contrast'}
          </button>
          <button
            type="button"
            onClick={toggleFullscreen}
            style={{
              padding: '0.75rem 1.1rem',
              fontSize: '0.95rem',
              fontWeight: 700,
              borderRadius: 10,
              border: `2px solid ${borderColor}`,
              background: cardBg,
              color: textColor,
              cursor: 'pointer',
            }}
          >
            {isFullscreen ? 'Exit Fullscreen' : 'Fullscreen'}
          </button>
          {isAdminOrOwner && (
            <button
              type="button"
              onClick={() => setShowSettingsPanel((s) => !s)}
              style={{
                padding: '0.75rem 1.1rem',
                fontSize: '0.95rem',
                fontWeight: 700,
                borderRadius: 10,
                border: `2px solid ${borderColor}`,
                background: cardBg,
                color: textColor,
                cursor: 'pointer',
              }}
            >
              Dashboard Settings
            </button>
          )}
        </div>
      </div>

      {statusMsg && (
        <div style={{ marginBottom: '0.75rem', color: '#38bdf8', fontSize: '0.95rem' }}>{statusMsg}</div>
      )}

      {/* Owner/Admin Settings Drawer */}
      {showSettingsPanel && isAdminOrOwner && (
        <form
          onSubmit={handleSaveSettings}
          style={{
            background: cardBg,
            border: `2px solid ${borderColor}`,
            borderRadius: 12,
            padding: '1rem',
            marginBottom: '1.25rem',
            display: 'grid',
            gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
            gap: '0.75rem',
          }}
        >
          <label style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Clock Format</span>
            <select
              value={clockFormatInput}
              onChange={(e) => setClockFormatInput(e.target.value as '12H' | '24H')}
              style={{ padding: '0.5rem', borderRadius: 8 }}
            >
              <option value="12H">12-hour</option>
              <option value="24H">24-hour</option>
            </select>
          </label>
          <label style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <input
              type="checkbox"
              checked={weatherEnabledInput}
              onChange={(e) => setWeatherEnabledInput(e.target.checked)}
            />
            <span>Enable Open-Meteo Weather</span>
          </label>
          <label style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Location Name</span>
            <input
              value={weatherLocInput}
              onChange={(e) => setWeatherLocInput(e.target.value)}
              placeholder="e.g. Seattle"
              style={{ padding: '0.5rem', borderRadius: 8 }}
            />
          </label>
          <label style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Latitude</span>
            <input
              value={weatherLatInput}
              onChange={(e) => setWeatherLatInput(e.target.value)}
              placeholder="47.6062"
              style={{ padding: '0.5rem', borderRadius: 8 }}
            />
          </label>
          <label style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Longitude</span>
            <input
              value={weatherLonInput}
              onChange={(e) => setWeatherLonInput(e.target.value)}
              placeholder="-122.3321"
              style={{ padding: '0.5rem', borderRadius: 8 }}
            />
          </label>
          <label style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <span>Unit</span>
            <select
              value={weatherUnitInput}
              onChange={(e) => setWeatherUnitInput(e.target.value as 'C' | 'F')}
              style={{ padding: '0.5rem', borderRadius: 8 }}
            >
              <option value="C">Celsius (°C)</option>
              <option value="F">Fahrenheit (°F)</option>
            </select>
          </label>
          <div style={{ display: 'flex', alignItems: 'flex-end' }}>
            <button
              type="submit"
              style={{
                padding: '0.6rem 1.2rem',
                borderRadius: 8,
                fontWeight: 700,
                background: '#0284c7',
                color: '#fff',
                border: 'none',
                cursor: 'pointer',
              }}
            >
              Save Settings
            </button>
          </div>
        </form>
      )}

      {/* Landscape-first 3-Column Wall Grid */}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))',
          gap: '1.25rem',
        }}
      >
        {/* Column 1: Month Calendar + Calendar Visibility Toggles */}
        <section
          style={{
            background: cardBg,
            border: `1px solid ${borderColor}`,
            borderRadius: 12,
            padding: '1rem',
          }}
        >
          <h2 style={{ margin: '0 0 0.75rem', fontSize: '1.25rem' }}>
            {now.toLocaleDateString([], { month: 'long', year: 'numeric' })}
          </h2>
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(7, 1fr)',
              gap: 6,
              textAlign: 'center',
              fontSize: '0.95rem',
            }}
          >
            {['Su', 'Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa'].map((d) => (
              <div key={d} style={{ fontWeight: 700, color: mutedColor }}>
                {d}
              </div>
            ))}
            {monthDays.map((cell) => {
              const isToday = cell.day === now.getDate();
              const hasEv = cell.day != null && eventDaysInMonth.has(cell.day);
              return (
                <div
                  key={cell.key}
                  style={{
                    padding: '0.55rem 0.25rem',
                    borderRadius: 8,
                    fontWeight: isToday ? 800 : 500,
                    background: isToday ? '#0284c7' : 'transparent',
                    border: hasEv && !isToday ? `1px solid ${borderColor}` : '1px solid transparent',
                  }}
                >
                  {cell.day ?? ''}
                  {hasEv && (
                    <div
                      style={{
                        width: 6,
                        height: 6,
                        borderRadius: '50%',
                        background: isToday ? '#fff' : '#38bdf8',
                        margin: '3px auto 0',
                      }}
                    />
                  )}
                </div>
              );
            })}
          </div>

          {calendars.length > 0 && (
            <div style={{ marginTop: '1rem', display: 'flex', flexWrap: 'wrap', gap: '0.45rem' }}>
              {calendars.map((cal) => {
                const hidden = Boolean(hiddenCalendars[cal.id]);
                return (
                  <button
                    key={cal.id}
                    type="button"
                    onClick={() =>
                      setHiddenCalendars((prev) => ({ ...prev, [cal.id]: !prev[cal.id] }))
                    }
                    style={{
                      padding: '0.35rem 0.7rem',
                      borderRadius: 999,
                      fontSize: '0.85rem',
                      fontWeight: 600,
                      border: `2px solid ${cal.color}`,
                      background: hidden ? 'transparent' : cal.color,
                      color: hidden ? mutedColor : '#fff',
                      cursor: 'pointer',
                    }}
                  >
                    {cal.name}
                  </button>
                );
              })}
            </div>
          )}
        </section>

        {/* Column 2: Upcoming Agenda */}
        <section
          style={{
            background: cardBg,
            border: `1px solid ${borderColor}`,
            borderRadius: 12,
            padding: '1rem',
          }}
        >
          <h2 style={{ margin: '0 0 0.75rem', fontSize: '1.25rem' }}>Upcoming Agenda</h2>
          {upcomingAgenda.length === 0 ? (
            <p style={{ color: mutedColor }}>No upcoming events scheduled.</p>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: '0.65rem' }}>
              {upcomingAgenda.map((ev) => {
                const start = new Date(ev.occurrenceStartEpochMs);
                return (
                  <div
                    key={`${ev.id}-${ev.occurrenceStartEpochMs}`}
                    tabIndex={0}
                    style={{
                      padding: '0.7rem 0.85rem',
                      borderRadius: 10,
                      borderLeft: `4px solid ${ev.colorOverride || '#38bdf8'}`,
                      background: highContrast ? '#111111' : '#0f172a',
                    }}
                  >
                    <div style={{ fontWeight: 700, fontSize: '1.05rem' }}>
                      {ev.title}
                      {ev.sourceType === 'ICAL' && (
                        <span style={{ marginLeft: 8, fontSize: '0.75rem', color: '#fbbf24' }}>
                          iCal (Read-Only)
                        </span>
                      )}
                    </div>
                    <div style={{ fontSize: '0.9rem', color: mutedColor, marginTop: 2 }}>
                      {start.toLocaleDateString([], { weekday: 'short', month: 'short', day: 'numeric' })}
                      {!ev.allDay &&
                        ` · ${start.toLocaleTimeString([], {
                          hour: '2-digit',
                          minute: '2-digit',
                          hour12: settings.clockFormat === '12H',
                        })}`}
                      {ev.location ? ` · ${ev.location}` : ''}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </section>
      </div>

      {/* Side-by-side Family Tasks & Family Notes (collapsible) */}
      {(showTasks || showNotes) && (
        <div
          style={{
            display: 'grid',
            gridTemplateColumns: showTasks && showNotes ? 'repeat(auto-fit, minmax(320px, 1fr))' : '1fr',
            gap: '1.25rem',
            marginTop: '1.25rem',
          }}
        >
          {/* Tasks */}
          {showTasks && (
            <section
              style={{
                background: cardBg,
                border: `1px solid ${borderColor}`,
                borderRadius: 12,
                padding: '1rem',
              }}
            >
              <h2 style={{ margin: '0 0 0.75rem', fontSize: '1.25rem' }}>Family Tasks</h2>
            {!isReadOnly && (
              <form onSubmit={handleAddTask} style={{ display: 'flex', gap: '0.5rem', marginBottom: '0.75rem' }}>
                <input
                  value={newTaskTitle}
                  onChange={(e) => setNewTaskTitle(e.target.value)}
                  placeholder="Add a task..."
                  style={{ flex: 1, padding: '0.55rem 0.75rem', borderRadius: 8 }}
                />
                <button
                  type="submit"
                  style={{
                    padding: '0.55rem 0.95rem',
                    borderRadius: 8,
                    fontWeight: 700,
                    background: '#0284c7',
                    color: '#fff',
                    border: 'none',
                    cursor: 'pointer',
                  }}
                >
                  Add
                </button>
              </form>
            )}
            {tasks.length === 0 ? (
              <p style={{ color: mutedColor, margin: 0 }}>No tasks yet.</p>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '0.5rem' }}>
                {tasks.map((task) => (
                  <div
                    key={task.id}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      gap: '0.5rem',
                      padding: '0.5rem 0.65rem',
                      borderRadius: 8,
                      background: highContrast ? '#111111' : '#0f172a',
                    }}
                  >
                    <button
                      type="button"
                      disabled={isReadOnly}
                      onClick={() => handleToggleTask(task)}
                      style={{
                        background: 'transparent',
                        border: 'none',
                        color: task.completed ? mutedColor : textColor,
                        textDecoration: task.completed ? 'line-through' : 'none',
                        textAlign: 'left',
                        fontSize: '1rem',
                        cursor: isReadOnly ? 'default' : 'pointer',
                        flex: 1,
                      }}
                    >
                      {task.completed ? '☑ ' : '☐ '}
                      {task.title}
                    </button>
                    {!isReadOnly && (
                      <button
                        type="button"
                        onClick={() => handleDeleteTask(task.id)}
                        style={{
                          background: 'transparent',
                          border: `1px solid ${borderColor}`,
                          color: '#f87171',
                          borderRadius: 6,
                          padding: '0.25rem 0.5rem',
                          cursor: 'pointer',
                        }}
                      >
                        ✕
                      </button>
                    )}
                  </div>
                ))}
              </div>
            )}
            </section>
          )}

          {/* Notes */}
          {showNotes && (
            <section
              style={{
                background: cardBg,
                border: `1px solid ${borderColor}`,
                borderRadius: 12,
                padding: '1rem',
              }}
            >
              <h2 style={{ margin: '0 0 0.75rem', fontSize: '1.25rem' }}>Family Notes</h2>
            {!isReadOnly && (
              <form
                onSubmit={handleAddNote}
                style={{ display: 'flex', flexDirection: 'column', gap: '0.45rem', marginBottom: '0.75rem' }}
              >
                <input
                  value={newNoteTitle}
                  onChange={(e) => setNewNoteTitle(e.target.value)}
                  placeholder="Note title..."
                  style={{ padding: '0.5rem 0.75rem', borderRadius: 8 }}
                />
                <div style={{ display: 'flex', gap: '0.5rem' }}>
                  <input
                    value={newNoteContent}
                    onChange={(e) => setNewNoteContent(e.target.value)}
                    placeholder="Details (optional)"
                    style={{ flex: 1, padding: '0.5rem 0.75rem', borderRadius: 8 }}
                  />
                  <button
                    type="submit"
                    style={{
                      padding: '0.5rem 0.95rem',
                      borderRadius: 8,
                      fontWeight: 700,
                      background: '#0284c7',
                      color: '#fff',
                      border: 'none',
                      cursor: 'pointer',
                    }}
                  >
                    Post
                  </button>
                </div>
              </form>
            )}
            {notes.length === 0 ? (
              <p style={{ color: mutedColor, margin: 0 }}>No family notes yet.</p>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '0.55rem' }}>
                {notes.map((note) => (
                  <div
                    key={note.id}
                    tabIndex={0}
                    style={{
                      padding: '0.65rem 0.8rem',
                      borderRadius: 10,
                      border: `1px solid ${note.pinned ? '#facc15' : borderColor}`,
                      background: highContrast ? '#111111' : '#0f172a',
                    }}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                      <strong>
                        {note.pinned ? '📌 ' : ''}
                        {note.title}
                      </strong>
                      {!isReadOnly && (
                        <div style={{ display: 'flex', gap: 6 }}>
                          <button
                            type="button"
                            onClick={() => handleTogglePinNote(note)}
                            style={{
                              background: 'transparent',
                              border: `1px solid ${borderColor}`,
                              color: textColor,
                              borderRadius: 6,
                              padding: '0.2rem 0.45rem',
                              cursor: 'pointer',
                              fontSize: '0.8rem',
                            }}
                          >
                            {note.pinned ? 'Unpin' : 'Pin'}
                          </button>
                          <button
                            type="button"
                            onClick={() => handleDeleteNote(note.id)}
                            style={{
                              background: 'transparent',
                              border: `1px solid ${borderColor}`,
                              color: '#f87171',
                              borderRadius: 6,
                              padding: '0.2rem 0.45rem',
                              cursor: 'pointer',
                              fontSize: '0.8rem',
                            }}
                          >
                            ✕
                          </button>
                        </div>
                      )}
                    </div>
                    {note.content && (
                      <div style={{ marginTop: 4, fontSize: '0.92rem', color: mutedColor }}>
                        {note.content}
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}
            </section>
          )}
        </div>
      )}
    </div>
  );
}
