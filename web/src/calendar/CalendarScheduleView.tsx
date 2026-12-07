import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { api, ApiError, CalendarDto, EventDto } from '../api/client';

type ViewMode = 'month' | 'week' | 'agenda';

interface Props {
  calendars: CalendarDto[];
  currentMemberId: string;
  defaultTimezone: string;
  onError: (msg: string | null) => void;
  onNotice: (msg: string | null) => void;
}

function startOfDay(d: Date): Date {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), 0, 0, 0, 0);
}

function endOfDay(d: Date): Date {
  return new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59, 999);
}

function toLocalDateTimeInput(epochMs: number): string {
  const d = new Date(epochMs);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

export function CalendarScheduleView({
  calendars,
  currentMemberId,
  defaultTimezone,
  onError,
  onNotice,
}: Props) {
  const [viewMode, setViewMode] = useState<ViewMode>('month');
  const [anchorDate, setAnchorDate] = useState<Date>(() => startOfDay(new Date()));
  const [visibleCalendarIds, setVisibleCalendarIds] = useState<Set<string>>(
    () => new Set(calendars.map((c) => c.id)),
  );
  const [events, setEvents] = useState<EventDto[]>([]);
  const [wsConnected, setWsConnected] = useState(false);
  const [busy, setBusy] = useState(false);

  // Event editor state
  const [editingEvent, setEditingEvent] = useState<EventDto | null>(null);
  const [showCreate, setShowCreate] = useState(false);
  const [formCalendarId, setFormCalendarId] = useState('');
  const [formTitle, setFormTitle] = useState('');
  const [formLocation, setFormLocation] = useState('');
  const [formDescription, setFormDescription] = useState('');
  const [formStart, setFormStart] = useState('');
  const [formEnd, setFormEnd] = useState('');
  const [formAllDay, setFormAllDay] = useState(false);
  const [formRRule, setFormRRule] = useState('');
  const [formScope, setFormScope] = useState<'SERIES' | 'OCCURRENCE'>('SERIES');

  useEffect(() => {
    setVisibleCalendarIds(new Set(calendars.map((c) => c.id)));
    const writable = calendars.find((c) => c.permissions.includes('CREATE'));
    if (writable && !formCalendarId) {
      setFormCalendarId(writable.id);
    }
  }, [calendars, formCalendarId]);

  const { rangeStart, rangeEnd, gridDays } = useMemo(() => {
    if (viewMode === 'month') {
      const firstOfMonth = new Date(anchorDate.getFullYear(), anchorDate.getMonth(), 1);
      const startOffset = firstOfMonth.getDay();
      const gridStart = new Date(firstOfMonth);
      gridStart.setDate(firstOfMonth.getDate() - startOffset);
      const days: Date[] = [];
      for (let i = 0; i < 42; i++) {
        const d = new Date(gridStart);
        d.setDate(gridStart.getDate() + i);
        days.push(d);
      }
      return {
        rangeStart: startOfDay(days[0]).getTime(),
        rangeEnd: endOfDay(days[days.length - 1]).getTime(),
        gridDays: days,
      };
    }
    if (viewMode === 'week') {
      const weekStart = new Date(anchorDate);
      weekStart.setDate(anchorDate.getDate() - anchorDate.getDay());
      const days: Date[] = [];
      for (let i = 0; i < 7; i++) {
        const d = new Date(weekStart);
        d.setDate(weekStart.getDate() + i);
        days.push(d);
      }
      return {
        rangeStart: startOfDay(days[0]).getTime(),
        rangeEnd: endOfDay(days[6]).getTime(),
        gridDays: days,
      };
    }
    // Agenda: 30 days from anchorDate
    const end = new Date(anchorDate);
    end.setDate(anchorDate.getDate() + 30);
    return {
      rangeStart: startOfDay(anchorDate).getTime(),
      rangeEnd: endOfDay(end).getTime(),
      gridDays: [] as Date[],
    };
  }, [anchorDate, viewMode]);

  const loadEvents = useCallback(async () => {
    try {
      const res = await api.listEvents(rangeStart, rangeEnd);
      setEvents(res.events);
    } catch (err) {
      onError(err instanceof ApiError ? err.message : 'Failed to load events.');
    }
  }, [rangeStart, rangeEnd, onError]);

  useEffect(() => {
    void loadEvents();
  }, [loadEvents]);

  // Live WebSocket updates
  useEffect(() => {
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const ws = new WebSocket(`${protocol}//${window.location.host}/ws`);
    ws.onopen = () => setWsConnected(true);
    ws.onclose = () => setWsConnected(false);
    ws.onmessage = () => {
      void loadEvents();
    };
    return () => {
      ws.close();
    };
  }, [loadEvents]);

  const calendarById = useMemo(() => {
    const map = new Map<string, CalendarDto>();
    calendars.forEach((c) => map.set(c.id, c));
    return map;
  }, [calendars]);

  const filteredEvents = useMemo(
    () =>
      events.filter(
        (ev) => ev.calendarId.startsWith('external:') || visibleCalendarIds.has(ev.calendarId),
      ),
    [events, visibleCalendarIds],
  );

  const writableCalendars = useMemo(
    () => calendars.filter((c) => c.permissions.includes('CREATE')),
    [calendars],
  );

  function navigate(delta: number) {
    const next = new Date(anchorDate);
    if (viewMode === 'month') {
      next.setMonth(next.getMonth() + delta);
    } else if (viewMode === 'week') {
      next.setDate(next.getDate() + delta * 7);
    } else {
      next.setDate(next.getDate() + delta * 30);
    }
    setAnchorDate(startOfDay(next));
  }

  function openCreateForm() {
    const now = new Date();
    now.setMinutes(0, 0, 0);
    const later = new Date(now.getTime() + 60 * 60 * 1000);
    setEditingEvent(null);
    setFormCalendarId(writableCalendars[0]?.id ?? '');
    setFormTitle('');
    setFormLocation('');
    setFormDescription('');
    setFormStart(toLocalDateTimeInput(now.getTime()));
    setFormEnd(toLocalDateTimeInput(later.getTime()));
    setFormAllDay(false);
    setFormRRule('');
    setFormScope('SERIES');
    setShowCreate(true);
  }

  function openEditForm(ev: EventDto) {
    setShowCreate(false);
    setEditingEvent(ev);
    setFormCalendarId(ev.calendarId);
    setFormTitle(ev.title);
    setFormLocation(ev.location);
    setFormDescription(ev.description);
    setFormStart(toLocalDateTimeInput(ev.occurrenceStartEpochMs));
    setFormEnd(toLocalDateTimeInput(ev.occurrenceEndEpochMs));
    setFormAllDay(ev.allDay);
    setFormRRule(ev.recurrenceRule ?? '');
    setFormScope('SERIES');
  }

  async function handleSaveEvent(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    onError(null);
    try {
      const startMs = new Date(formStart).getTime();
      const endMs = new Date(formEnd).getTime();
      if (editingEvent) {
        await api.updateEvent(editingEvent.id, {
          expectedVersion: editingEvent.version,
          title: formTitle,
          location: formLocation,
          description: formDescription,
          startAtEpochMs: startMs,
          endAtEpochMs: endMs,
          allDay: formAllDay,
          timezone: defaultTimezone,
          recurrenceRule: formRRule || undefined,
          scope: editingEvent.isRecurringInstance ? formScope : 'SERIES',
          occurrenceStartEpochMs: editingEvent.occurrenceStartEpochMs,
        });
        setEditingEvent(null);
        onNotice('Event updated.');
      } else {
        await api.createEvent(formCalendarId, {
          title: formTitle,
          location: formLocation,
          description: formDescription,
          startAtEpochMs: startMs,
          endAtEpochMs: endMs,
          allDay: formAllDay,
          timezone: defaultTimezone,
          recurrenceRule: formRRule || undefined,
        });
        setShowCreate(false);
        onNotice('Event created.');
      }
      await loadEvents();
    } catch (err) {
      onError(err instanceof ApiError ? err.message : 'Failed to save event.');
    } finally {
      setBusy(false);
    }
  }

  async function handleDeleteEvent(ev: EventDto, scope: 'SERIES' | 'OCCURRENCE') {
    setBusy(true);
    onError(null);
    try {
      await api.deleteEvent(ev.id, scope, ev.occurrenceStartEpochMs);
      setEditingEvent(null);
      onNotice(scope === 'OCCURRENCE' ? 'Occurrence deleted.' : 'Event deleted.');
      await loadEvents();
    } catch (err) {
      onError(err instanceof ApiError ? err.message : 'Failed to delete event.');
    } finally {
      setBusy(false);
    }
  }

  function canEditEvent(ev: EventDto): boolean {
    if (ev.sourceType !== 'NATIVE') return false;
    const cal = calendarById.get(ev.calendarId);
    if (!cal) return false;
    return (
      cal.permissions.includes('EDIT_ALL') ||
      (cal.permissions.includes('EDIT_OWN') && ev.creatorMemberId === currentMemberId)
    );
  }

  function canDeleteEvent(ev: EventDto): boolean {
    if (ev.sourceType !== 'NATIVE') return false;
    const cal = calendarById.get(ev.calendarId);
    if (!cal) return false;
    return (
      cal.permissions.includes('DELETE_ALL') ||
      (cal.permissions.includes('DELETE_OWN') && ev.creatorMemberId === currentMemberId)
    );
  }

  function eventsForDay(day: Date): EventDto[] {
    const dayStart = startOfDay(day).getTime();
    const dayEnd = endOfDay(day).getTime();
    return filteredEvents.filter(
      (ev) => ev.occurrenceEndEpochMs >= dayStart && ev.occurrenceStartEpochMs <= dayEnd,
    );
  }

  const headerLabel =
    viewMode === 'month'
      ? anchorDate.toLocaleDateString(undefined, { month: 'long', year: 'numeric' })
      : viewMode === 'week'
        ? `Week of ${gridDays[0]?.toLocaleDateString() ?? ''}`
        : `Agenda (Next 30 Days)`;

  return (
    <div>
      <section className="card">
        <div className="header" style={{ marginBottom: '1rem' }}>
          <div className="row">
            <button className="btn btn-secondary" onClick={() => navigate(-1)}>
              Prev
            </button>
            <button
              className="btn btn-secondary"
              onClick={() => setAnchorDate(startOfDay(new Date()))}
            >
              Today
            </button>
            <button className="btn btn-secondary" onClick={() => navigate(1)}>
              Next
            </button>
            <strong style={{ marginLeft: '0.5rem' }}>{headerLabel}</strong>
          </div>
          <div className="row">
            <span className="badge">{wsConnected ? 'Live' : 'Offline'}</span>
            <button
              className={`tab ${viewMode === 'month' ? 'active' : ''}`}
              onClick={() => setViewMode('month')}
            >
              Month
            </button>
            <button
              className={`tab ${viewMode === 'week' ? 'active' : ''}`}
              onClick={() => setViewMode('week')}
            >
              Week
            </button>
            <button
              className={`tab ${viewMode === 'agenda' ? 'active' : ''}`}
              onClick={() => setViewMode('agenda')}
            >
              Agenda
            </button>
            {writableCalendars.length > 0 && (
              <button className="btn" onClick={openCreateForm}>
                + New Event
              </button>
            )}
          </div>
        </div>

        {calendars.length > 0 && (
          <div className="row" style={{ marginBottom: '1rem' }}>
            {calendars.map((cal) => (
              <label
                key={cal.id}
                style={{ display: 'flex', alignItems: 'center', gap: '0.35rem', cursor: 'pointer' }}
              >
                <input
                  type="checkbox"
                  checked={visibleCalendarIds.has(cal.id)}
                  onChange={() => {
                    setVisibleCalendarIds((prev) => {
                      const next = new Set(prev);
                      if (next.has(cal.id)) next.delete(cal.id);
                      else next.add(cal.id);
                      return next;
                    });
                  }}
                />
                <span
                  style={{
                    width: '10px',
                    height: '10px',
                    borderRadius: '999px',
                    backgroundColor: cal.color,
                    display: 'inline-block',
                  }}
                />
                <span>{cal.name}</span>
              </label>
            ))}
          </div>
        )}

        {(showCreate || editingEvent) && (
          <div
            style={{
              border: '1px solid #334155',
              borderRadius: '10px',
              padding: '1rem',
              marginBottom: '1rem',
              background: '#0f172a',
            }}
          >
            <div className="header" style={{ marginBottom: '0.75rem' }}>
              <h3>
                {editingEvent
                  ? editingEvent.sourceType === 'ICAL'
                    ? 'Imported Event (Read-Only)'
                    : `Edit Event (v${editingEvent.version})`
                  : 'Create Event'}
              </h3>
              <button
                className="btn btn-secondary"
                onClick={() => {
                  setShowCreate(false);
                  setEditingEvent(null);
                }}
              >
                Close
              </button>
            </div>
            <form className="form" onSubmit={handleSaveEvent}>
              {!editingEvent && (
                <div className="field">
                  <label htmlFor="evCal">Calendar</label>
                  <select
                    id="evCal"
                    className="input"
                    value={formCalendarId}
                    onChange={(e) => setFormCalendarId(e.target.value)}
                    required
                  >
                    {writableCalendars.map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.name}
                      </option>
                    ))}
                  </select>
                </div>
              )}
              <div className="field">
                <label htmlFor="evTitle">Title</label>
                <input
                  id="evTitle"
                  className="input"
                  value={formTitle}
                  onChange={(e) => setFormTitle(e.target.value)}
                  required
                />
              </div>
              <div className="row">
                <div className="field" style={{ flex: 1 }}>
                  <label htmlFor="evStart">Start</label>
                  <input
                    id="evStart"
                    type="datetime-local"
                    className="input"
                    value={formStart}
                    onChange={(e) => setFormStart(e.target.value)}
                    required
                  />
                </div>
                <div className="field" style={{ flex: 1 }}>
                  <label htmlFor="evEnd">End</label>
                  <input
                    id="evEnd"
                    type="datetime-local"
                    className="input"
                    value={formEnd}
                    onChange={(e) => setFormEnd(e.target.value)}
                    required
                  />
                </div>
              </div>
              <div className="row">
                <label style={{ display: 'flex', gap: '0.4rem', alignItems: 'center' }}>
                  <input
                    type="checkbox"
                    checked={formAllDay}
                    onChange={(e) => setFormAllDay(e.target.checked)}
                  />
                  <span>All-day event</span>
                </label>
                <div className="field" style={{ flex: 1 }}>
                  <label htmlFor="evRRule">Recurrence</label>
                  <select
                    id="evRRule"
                    className="input"
                    value={formRRule}
                    onChange={(e) => setFormRRule(e.target.value)}
                  >
                    <option value="">Does not repeat</option>
                    <option value="FREQ=DAILY">Daily</option>
                    <option value="FREQ=WEEKLY">Weekly</option>
                    <option value="FREQ=MONTHLY">Monthly</option>
                    <option value="FREQ=YEARLY">Yearly</option>
                  </select>
                </div>
              </div>
              <div className="field">
                <label htmlFor="evLocation">Location</label>
                <input
                  id="evLocation"
                  className="input"
                  value={formLocation}
                  onChange={(e) => setFormLocation(e.target.value)}
                />
              </div>
              <div className="field">
                <label htmlFor="evDesc">Description</label>
                <input
                  id="evDesc"
                  className="input"
                  value={formDescription}
                  onChange={(e) => setFormDescription(e.target.value)}
                />
              </div>
              {editingEvent?.isRecurringInstance && (
                <div className="field">
                  <label htmlFor="evScope">Apply edit to</label>
                  <select
                    id="evScope"
                    className="input"
                    value={formScope}
                    onChange={(e) => setFormScope(e.target.value as 'SERIES' | 'OCCURRENCE')}
                  >
                    <option value="SERIES">Entire series</option>
                    <option value="OCCURRENCE">This occurrence only</option>
                  </select>
                </div>
              )}
              <div className="row">
                {(!editingEvent || canEditEvent(editingEvent)) && (
                  <button className="btn" type="submit" disabled={busy}>
                    {editingEvent ? 'Save Changes' : 'Create Event'}
                  </button>
                )}
                {editingEvent && canDeleteEvent(editingEvent) && (
                  <>
                    <button
                      type="button"
                      className="btn btn-danger"
                      disabled={busy}
                      onClick={() => handleDeleteEvent(editingEvent, 'SERIES')}
                    >
                      Delete Series
                    </button>
                    {editingEvent.isRecurringInstance && (
                      <button
                        type="button"
                        className="btn btn-secondary"
                        disabled={busy}
                        onClick={() => handleDeleteEvent(editingEvent, 'OCCURRENCE')}
                      >
                        Delete This Occurrence
                      </button>
                    )}
                  </>
                )}
              </div>
            </form>
          </div>
        )}

        {(viewMode === 'month' || viewMode === 'week') && (
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(7, minmax(0, 1fr))',
              gap: '4px',
            }}
          >
            {['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'].map((d) => (
              <div key={d} className="muted" style={{ textAlign: 'center', padding: '0.25rem' }}>
                {d}
              </div>
            ))}
            {gridDays.map((day) => {
              const dayEvents = eventsForDay(day);
              const isCurrentMonth = day.getMonth() === anchorDate.getMonth();
              return (
                <div
                  key={day.toISOString()}
                  style={{
                    minHeight: viewMode === 'week' ? '140px' : '90px',
                    border: '1px solid #334155',
                    borderRadius: '6px',
                    padding: '0.35rem',
                    opacity: viewMode === 'month' && !isCurrentMonth ? 0.45 : 1,
                    background: '#0f172a',
                  }}
                >
                  <div style={{ fontSize: '0.8rem', marginBottom: '0.25rem' }}>{day.getDate()}</div>
                  {dayEvents.map((ev) => {
                    const color = ev.colorOverride ?? calendarById.get(ev.calendarId)?.color ?? '#3b82f6';
                    return (
                      <button
                        key={`${ev.id}-${ev.occurrenceStartEpochMs}`}
                        type="button"
                        onClick={() => openEditForm(ev)}
                        style={{
                          display: 'block',
                          width: '100%',
                          textAlign: 'left',
                          background: color,
                          color: '#fff',
                          border: 'none',
                          borderRadius: '4px',
                          padding: '2px 5px',
                          marginBottom: '2px',
                          fontSize: '0.75rem',
                          cursor: 'pointer',
                          overflow: 'hidden',
                          textOverflow: 'ellipsis',
                          whiteSpace: 'nowrap',
                        }}
                      >
                        {ev.title}
                      </button>
                    );
                  })}
                </div>
              );
            })}
          </div>
        )}

        {viewMode === 'agenda' && (
          <div>
            {filteredEvents.length === 0 ? (
              <p className="muted">No upcoming events in this 30-day window.</p>
            ) : (
              filteredEvents.map((ev) => {
                const cal = calendarById.get(ev.calendarId);
                const color = ev.colorOverride ?? cal?.color ?? '#3b82f6';
                return (
                  <div key={`${ev.id}-${ev.occurrenceStartEpochMs}`} className="device-item">
                    <div>
                      <div className="row">
                        <span
                          style={{
                            width: '10px',
                            height: '10px',
                            borderRadius: '999px',
                            backgroundColor: color,
                            display: 'inline-block',
                          }}
                        />
                        <strong>{ev.title}</strong>
                        {ev.sourceType === 'ICAL' && <span className="badge">Read-only iCal</span>}
                        {ev.isRecurringInstance && <span className="badge">Recurring</span>}
                        {cal && <span className="muted">· {cal.name}</span>}
                      </div>
                      <div className="muted">
                        {new Date(ev.occurrenceStartEpochMs).toLocaleString()} –{' '}
                        {new Date(ev.occurrenceEndEpochMs).toLocaleString()}
                        {ev.location ? ` · ${ev.location}` : ''}
                      </div>
                    </div>
                    <button className="btn btn-secondary" onClick={() => openEditForm(ev)}>
                      Details
                    </button>
                  </div>
                );
              })
            )}
          </div>
        )}
      </section>
    </div>
  );
}
