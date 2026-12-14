import { useEffect, useState } from 'react';
import { api } from './api/client';
import type {
  AlertItem,
  ChannelItem,
  ClaimDetail,
  ClaimSummary,
  DensityFeatureCollection,
  EntityDetail,
  EntitySummary,
  EventDetail,
  EventSummary,
  GeoJsonFeatureCollection,
  SignalDetail,
  SignalSummary,
  UnresolvedMentionItem,
  WatchlistItem,
} from './api/types';
import { EventsMap } from './components/EventsMap';

type Tab = 'events' | 'signals' | 'entities' | 'claims' | 'alerts' | 'triage' | 'channels';
type DrawerState =
  | { kind: 'event'; data: EventDetail }
  | { kind: 'signal'; data: SignalDetail }
  | { kind: 'entity'; data: EntityDetail }
  | { kind: 'claim'; data: ClaimDetail }
  | null;

function formatUtc(iso: string | null): string {
  if (!iso) return '—';
  return new Date(iso).toISOString().replace('T', ' ').slice(0, 16) + ' UTC';
}

export function App() {
  const [tab, setTab] = useState<Tab>('events');
  const [error, setError] = useState<string | null>(null);
  const [drawer, setDrawer] = useState<DrawerState>(null);

  const [events, setEvents] = useState<EventSummary[]>([]);
  const [geojson, setGeojson] = useState<GeoJsonFeatureCollection | null>(null);
  const [density, setDensity] = useState<DensityFeatureCollection | null>(null);
  const [showHeatmap, setShowHeatmap] = useState(false);
  const [eventTypeFilter, setEventTypeFilter] = useState('');

  const [signals, setSignals] = useState<SignalSummary[]>([]);
  const [signalCategory, setSignalCategory] = useState('');
  const [signalQuery, setSignalQuery] = useState('');
  const [minThreat, setMinThreat] = useState('');

  const [entities, setEntities] = useState<EntitySummary[]>([]);
  const [entityQuery, setEntityQuery] = useState('');

  const [claims, setClaims] = useState<ClaimSummary[]>([]);
  const [claimStatus, setClaimStatus] = useState('');
  const [claimQuery, setClaimQuery] = useState('');

  const [watchlists, setWatchlists] = useState<WatchlistItem[]>([]);
  const [alerts, setAlerts] = useState<AlertItem[]>([]);
  const [newWlName, setNewWlName] = useState('');
  const [newWlKeywords, setNewWlKeywords] = useState('');
  const [newWlMinThreat, setNewWlMinThreat] = useState('');

  const refreshAlertsAndWatchlists = () =>
    Promise.all([api.listWatchlists(), api.listAlerts({ status: 'OPEN', limit: 100 })])
      .then(([wls, alPage]) => {
        setWatchlists(wls);
        setAlerts(alPage.items);
      })
      .catch((err: Error) => setError(err.message));

  const [mentions, setMentions] = useState<UnresolvedMentionItem[]>([]);
  const [channels, setChannels] = useState<ChannelItem[]>([]);
  const [newChannelId, setNewChannelId] = useState('');
  const [newChannelUsername, setNewChannelUsername] = useState('');
  const [newChannelTitle, setNewChannelTitle] = useState('');
  const [newChannelGrade, setNewChannelGrade] = useState('F');

  const refreshMentions = () =>
    api
      .listUnresolvedMentions({ status: 'PENDING', limit: 100 })
      .then((page) => setMentions(page.items))
      .catch((err: Error) => setError(err.message));

  const refreshChannels = () =>
    api
      .listChannels()
      .then(setChannels)
      .catch((err: Error) => setError(err.message));

  useEffect(() => {
    setError(null);
    if (tab === 'events') {
      Promise.all([
        api.listEvents({ eventType: eventTypeFilter || undefined, limit: 100 }),
        api.getEventsGeoJson({ eventType: eventTypeFilter || undefined }),
        api.getDensityGeoJson(0.5),
      ])
        .then(([page, fc, dens]) => {
          setEvents(page.items);
          setGeojson(fc);
          setDensity(dens);
        })
        .catch((err: Error) => setError(err.message));
    } else if (tab === 'signals') {
      api
        .listSignals({
          category: signalCategory || undefined,
          q: signalQuery || undefined,
          minThreat: minThreat ? Number(minThreat) : undefined,
          limit: 100,
        })
        .then((page) => setSignals(page.items))
        .catch((err: Error) => setError(err.message));
    } else if (tab === 'entities') {
      api
        .listEntities({ q: entityQuery || undefined, limit: 100 })
        .then((page) => setEntities(page.items))
        .catch((err: Error) => setError(err.message));
    } else if (tab === 'claims') {
      api
        .listClaims({
          status: claimStatus || undefined,
          q: claimQuery || undefined,
          limit: 100,
        })
        .then((page) => setClaims(page.items))
        .catch((err: Error) => setError(err.message));
    } else if (tab === 'alerts') {
      refreshAlertsAndWatchlists();
    } else if (tab === 'triage') {
      refreshMentions();
    } else if (tab === 'channels') {
      refreshChannels();
    }
  }, [tab, eventTypeFilter, signalCategory, signalQuery, minThreat, entityQuery, claimStatus, claimQuery]);

  const openEvent = (id: number) => {
    api
      .getEvent(id)
      .then((data) => setDrawer({ kind: 'event', data }))
      .catch((err: Error) => setError(err.message));
  };

  const openSignal = (id: number) => {
    api
      .getSignal(id)
      .then((data) => setDrawer({ kind: 'signal', data }))
      .catch((err: Error) => setError(err.message));
  };

  const openEntity = (id: number) => {
    api
      .getEntity(id)
      .then((data) => setDrawer({ kind: 'entity', data }))
      .catch((err: Error) => setError(err.message));
  };

  const openClaim = (id: number) => {
    api
      .getClaim(id)
      .then((data) => setDrawer({ kind: 'claim', data }))
      .catch((err: Error) => setError(err.message));
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <span className="brand-dot" />
          <h1>Telegram Intelligence</h1>
        </div>
        <nav className="tabs">
          <button className={tab === 'events' ? 'active' : ''} onClick={() => setTab('events')}>
            Map &amp; Events ({events.length})
          </button>
          <button className={tab === 'signals' ? 'active' : ''} onClick={() => setTab('signals')}>
            Signals Timeline
          </button>
          <button className={tab === 'entities' ? 'active' : ''} onClick={() => setTab('entities')}>
            Entities
          </button>
          <button className={tab === 'claims' ? 'active' : ''} onClick={() => setTab('claims')}>
            Claims
          </button>
          <button className={tab === 'alerts' ? 'active' : ''} onClick={() => setTab('alerts')}>
            Alerts ({alerts.length})
          </button>
          <button className={tab === 'triage' ? 'active' : ''} onClick={() => setTab('triage')}>
            Triage ({mentions.length})
          </button>
          <button className={tab === 'channels' ? 'active' : ''} onClick={() => setTab('channels')}>
            Channels
          </button>
        </nav>
      </header>

      {error && <div className="error-banner">{error}</div>}

      <main className="workspace">
        {tab === 'events' && (
          <div className="events-layout">
            <section className="list-pane">
              <div className="filters">
                <select value={eventTypeFilter} onChange={(e) => setEventTypeFilter(e.target.value)}>
                  <option value="">All event types</option>
                  <option value="AIRSTRIKE">AIRSTRIKE</option>
                  <option value="SHELLING">SHELLING</option>
                  <option value="ARMED_CLASH">ARMED_CLASH</option>
                  <option value="TROOP_MOVEMENT">TROOP_MOVEMENT</option>
                  <option value="SANCTIONS">SANCTIONS</option>
                  <option value="DIPLOMATIC_MEETING">DIPLOMATIC_MEETING</option>
                  <option value="CYBER_ATTACK">CYBER_ATTACK</option>
                  <option value="OTHER">OTHER</option>
                </select>
                <button
                  className="drawer-close"
                  style={{ float: 'none' }}
                  onClick={() => setShowHeatmap((v) => !v)}
                >
                  {showHeatmap ? 'Hide Heatmap' : 'Density Heatmap'}
                </button>
              </div>
              <div className="card-list">
                {events.map((ev) => (
                  <article
                    key={ev.id}
                    className={`card ${drawer?.kind === 'event' && drawer.data.id === ev.id ? 'selected' : ''}`}
                    onClick={() => openEvent(ev.id)}
                  >
                    <div className="card-meta">
                      <span className="badge">{ev.eventType}</span>
                      <span>{ev.signalCount} signals</span>
                      <span>{formatUtc(ev.startAt)}</span>
                    </div>
                    <h3>{ev.title}</h3>
                    {ev.primaryPlace && (
                      <p className="muted">
                        {ev.primaryPlace.name}
                        {ev.primaryPlace.countryCode ? `, ${ev.primaryPlace.countryCode}` : ''}
                      </p>
                    )}
                  </article>
                ))}
                {events.length === 0 && <p className="empty">No events found.</p>}
              </div>
            </section>
            <section className="map-pane">
              <EventsMap
                geojson={geojson}
                density={density}
                showHeatmap={showHeatmap}
                selectedEventId={drawer?.kind === 'event' ? drawer.data.id : null}
                onSelectEvent={openEvent}
              />
            </section>
          </div>
        )}

        {tab === 'signals' && (
          <section className="full-pane">
            <div className="filters">
              <input
                type="search"
                placeholder="Search headline, summary, or text..."
                value={signalQuery}
                onChange={(e) => setSignalQuery(e.target.value)}
              />
              <select value={signalCategory} onChange={(e) => setSignalCategory(e.target.value)}>
                <option value="">All categories</option>
                <option value="MILITARY">MILITARY</option>
                <option value="TERRORISM">TERRORISM</option>
                <option value="DIPLOMACY">DIPLOMACY</option>
                <option value="SECURITY_POLICY">SECURITY_POLICY</option>
                <option value="CYBER">CYBER</option>
                <option value="SANCTIONS_ECONOMIC">SANCTIONS_ECONOMIC</option>
                <option value="DISINFORMATION">DISINFORMATION</option>
                <option value="HUMANITARIAN">HUMANITARIAN</option>
              </select>
              <input
                type="number"
                min={0}
                max={100}
                placeholder="Min threat (0-100)"
                value={minThreat}
                onChange={(e) => setMinThreat(e.target.value)}
              />
            </div>
            <div className="card-list">
              {signals.map((sig) => (
                <article key={sig.id} className="card" onClick={() => openSignal(sig.id)}>
                  <div className="card-meta">
                    <span className="badge">{sig.category ?? 'UNANALYZED'}</span>
                    <span>Threat: {sig.threatLevelScore ?? '—'}</span>
                    <span>Urgency: {sig.urgencyScore ?? '—'}</span>
                    <span>{sig.channelTitle ?? sig.channelUsername ?? `Channel #${sig.sourceChannelId}`}</span>
                    <span>{formatUtc(sig.messageDate)}</span>
                  </div>
                  <h3>{sig.headline ?? `Signal #${sig.id}`}</h3>
                  {sig.summary && <p className="muted">{sig.summary}</p>}
                </article>
              ))}
              {signals.length === 0 && <p className="empty">No analyzed signals found.</p>}
            </div>
          </section>
        )}

        {tab === 'entities' && (
          <section className="full-pane">
            <div className="filters">
              <input
                type="search"
                placeholder="Search canonical name or alias..."
                value={entityQuery}
                onChange={(e) => setEntityQuery(e.target.value)}
              />
            </div>
            <div className="card-list">
              {entities.map((ent) => (
                <article key={ent.id} className="card" onClick={() => openEntity(ent.id)}>
                  <div className="card-meta">
                    <span className="badge">{ent.type}</span>
                    <span>{ent.mentionCount} mentions</span>
                    {ent.countryCode && <span>{ent.countryCode}</span>}
                  </div>
                  <h3>{ent.canonicalName}</h3>
                  {ent.aliases.length > 0 && (
                    <p className="muted">Aliases: {ent.aliases.slice(0, 6).join(', ')}</p>
                  )}
                </article>
              ))}
              {entities.length === 0 && <p className="empty">No entities found.</p>}
            </div>
          </section>
        )}

        {tab === 'claims' && (
          <section className="full-pane">
            <div className="filters">
              <input
                type="search"
                placeholder="Search claims..."
                value={claimQuery}
                onChange={(e) => setClaimQuery(e.target.value)}
              />
              <select value={claimStatus} onChange={(e) => setClaimStatus(e.target.value)}>
                <option value="">All statuses</option>
                <option value="UNVERIFIED">UNVERIFIED</option>
                <option value="CORROBORATED">CORROBORATED</option>
                <option value="CONTESTED">CONTESTED</option>
                <option value="REFUTED">REFUTED</option>
              </select>
            </div>
            <div className="card-list">
              {claims.map((c) => (
                <article key={c.id} className="card" onClick={() => openClaim(c.id)}>
                  <div className="card-meta">
                    <span className="badge">{c.status}</span>
                    <span>Credibility: {c.credibilityGrade}/6</span>
                    <span>Support: {c.supportCount}</span>
                    <span>Contest: {c.contestCount}</span>
                    <span>{c.distinctChannels} channels</span>
                    <span>{formatUtc(c.lastSeenAt)}</span>
                  </div>
                  <h3>{c.canonicalText}</h3>
                </article>
              ))}
              {claims.length === 0 && <p className="empty">No extracted claims found.</p>}
            </div>
          </section>
        )}

        {tab === 'alerts' && (
          <section className="full-pane">
            <form
              className="filters"
              onSubmit={(e) => {
                e.preventDefault();
                if (!newWlName.trim()) return;
                const keywords = newWlKeywords
                  .split(',')
                  .map((k) => k.trim())
                  .filter(Boolean);
                api
                  .createWatchlist({
                    name: newWlName.trim(),
                    keywords,
                    minThreatLevel: newWlMinThreat ? Number(newWlMinThreat) : undefined,
                  })
                  .then(() => {
                    setNewWlName('');
                    setNewWlKeywords('');
                    setNewWlMinThreat('');
                    return refreshAlertsAndWatchlists();
                  })
                  .catch((err: Error) => setError(err.message));
              }}
            >
              <input
                type="text"
                placeholder="Watchlist name"
                value={newWlName}
                onChange={(e) => setNewWlName(e.target.value)}
                required
              />
              <input
                type="text"
                placeholder="Keywords (comma-separated)"
                value={newWlKeywords}
                onChange={(e) => setNewWlKeywords(e.target.value)}
              />
              <input
                type="number"
                min={0}
                max={100}
                placeholder="Min threat (0-100)"
                value={newWlMinThreat}
                onChange={(e) => setNewWlMinThreat(e.target.value)}
              />
              <button type="submit" className="drawer-close" style={{ float: 'none' }}>
                Add Watchlist
              </button>
            </form>

            <h4>Open Alerts ({alerts.length})</h4>
            <div className="card-list">
              {alerts.map((al) => (
                <article key={al.id} className="card">
                  <div className="card-meta">
                    <span className="badge">{al.watchlistName}</span>
                    <span>{al.matchedRules.join(', ')}</span>
                    <span>{formatUtc(al.createdAt)}</span>
                  </div>
                  <h3>{al.signalHeadline ?? `Signal #${al.signalId}`}</h3>
                  <div className="filters">
                    <button
                      className="drawer-close"
                      style={{ float: 'none' }}
                      onClick={() => openSignal(al.signalId)}
                    >
                      Inspect Signal
                    </button>
                    <button
                      className="drawer-close"
                      style={{ float: 'none' }}
                      onClick={() =>
                        api
                          .updateAlert(al.id, 'ACKNOWLEDGED')
                          .then(refreshAlertsAndWatchlists)
                          .catch((err: Error) => setError(err.message))
                      }
                    >
                      Acknowledge
                    </button>
                    <button
                      className="drawer-close"
                      style={{ float: 'none' }}
                      onClick={() =>
                        api
                          .updateAlert(al.id, 'DISMISSED')
                          .then(refreshAlertsAndWatchlists)
                          .catch((err: Error) => setError(err.message))
                      }
                    >
                      Dismiss
                    </button>
                  </div>
                </article>
              ))}
              {alerts.length === 0 && <p className="empty">No open alerts.</p>}
            </div>

            <h4>Watchlists ({watchlists.length})</h4>
            <div className="card-list">
              {watchlists.map((wl) => (
                <article key={wl.id} className="card">
                  <div className="card-meta">
                    <span className="badge">{wl.active ? 'ACTIVE' : 'PAUSED'}</span>
                    {wl.minThreatLevel !== null && <span>Threat ≥ {wl.minThreatLevel}</span>}
                    {wl.radiusKm !== null && <span>Radius {wl.radiusKm} km</span>}
                  </div>
                  <h3>{wl.name}</h3>
                  {wl.keywords.length > 0 && <p className="muted">Keywords: {wl.keywords.join(', ')}</p>}
                  <button
                    className="drawer-close"
                    style={{ float: 'none' }}
                    onClick={() =>
                      api
                        .updateWatchlist(wl.id, { active: !wl.active })
                        .then(refreshAlertsAndWatchlists)
                        .catch((err: Error) => setError(err.message))
                    }
                  >
                    {wl.active ? 'Pause' : 'Activate'}
                  </button>
                </article>
              ))}
            </div>
          </section>
        )}

        {tab === 'triage' && (
          <section className="full-pane">
            <div className="card-list">
              {mentions.map((m) => (
                <article key={m.id} className="card">
                  <div className="card-meta">
                    <span className="badge">{m.mentionKind}</span>
                    <span>Signal #{m.signalId}</span>
                    {m.role && <span>Role: {m.role}</span>}
                    <span>{formatUtc(m.createdAt)}</span>
                  </div>
                  <h3>&ldquo;{m.surfaceForm}&rdquo;</h3>
                  <div className="filters">
                    {m.candidates.map((c) => (
                      <button
                        key={c.id}
                        className="drawer-close"
                        style={{ float: 'none' }}
                        onClick={() =>
                          api
                            .resolveMention(
                              m.id,
                              m.mentionKind === 'ENTITY'
                                ? { entityId: c.id, addAlias: true }
                                : { placeId: c.id }
                            )
                            .then(refreshMentions)
                            .catch((err: Error) => setError(err.message))
                        }
                      >
                        Link → {c.name} ({c.score})
                      </button>
                    ))}
                    <button
                      className="drawer-close"
                      style={{ float: 'none' }}
                      onClick={() =>
                        api
                          .rejectMention(m.id)
                          .then(refreshMentions)
                          .catch((err: Error) => setError(err.message))
                      }
                    >
                      Reject
                    </button>
                  </div>
                </article>
              ))}
              {mentions.length === 0 && <p className="empty">No pending unresolved mentions.</p>}
            </div>
          </section>
        )}

        {tab === 'channels' && (
          <section className="full-pane">
            <form
              className="filters"
              onSubmit={(e) => {
                e.preventDefault();
                if (!newChannelId.trim()) return;
                api
                  .createChannel({
                    telegramChannelId: Number(newChannelId),
                    username: newChannelUsername || undefined,
                    title: newChannelTitle || undefined,
                    reliabilityGrade: newChannelGrade,
                  })
                  .then(() => {
                    setNewChannelId('');
                    setNewChannelUsername('');
                    setNewChannelTitle('');
                    return refreshChannels();
                  })
                  .catch((err: Error) => setError(err.message));
              }}
            >
              <input
                type="number"
                placeholder="Telegram Channel ID (e.g. -100...)"
                value={newChannelId}
                onChange={(e) => setNewChannelId(e.target.value)}
                required
              />
              <input
                type="text"
                placeholder="Username (without @)"
                value={newChannelUsername}
                onChange={(e) => setNewChannelUsername(e.target.value)}
              />
              <input
                type="text"
                placeholder="Title"
                value={newChannelTitle}
                onChange={(e) => setNewChannelTitle(e.target.value)}
              />
              <select value={newChannelGrade} onChange={(e) => setNewChannelGrade(e.target.value)}>
                {['A', 'B', 'C', 'D', 'E', 'F'].map((g) => (
                  <option key={g} value={g}>
                    Grade {g}
                  </option>
                ))}
              </select>
              <button type="submit" className="drawer-close" style={{ float: 'none' }}>
                Add Channel
              </button>
            </form>

            <div className="card-list">
              {channels.map((ch) => (
                <article key={ch.id} className="card">
                  <div className="card-meta">
                    <span className="badge">Grade {ch.reliabilityGrade}</span>
                    <span>{ch.affiliation}</span>
                    <span>{ch.active ? 'ACTIVE' : 'PAUSED'}</span>
                    <span>Cursor: {ch.lastScrapedMessageId ?? '—'}</span>
                  </div>
                  <h3>
                    {ch.title ?? ch.username ?? `Channel ${ch.telegramChannelId}`}{' '}
                    {ch.username && <span className="muted">@{ch.username}</span>}
                  </h3>
                  <div className="filters">
                    <select
                      value={ch.reliabilityGrade}
                      onChange={(e) =>
                        api
                          .updateChannel(ch.id, { reliabilityGrade: e.target.value })
                          .then(refreshChannels)
                          .catch((err: Error) => setError(err.message))
                      }
                    >
                      {['A', 'B', 'C', 'D', 'E', 'F'].map((g) => (
                        <option key={g} value={g}>
                          Admiralty {g}
                        </option>
                      ))}
                    </select>
                    <button
                      className="drawer-close"
                      style={{ float: 'none' }}
                      onClick={() =>
                        api
                          .updateChannel(ch.id, { active: !ch.active })
                          .then(refreshChannels)
                          .catch((err: Error) => setError(err.message))
                      }
                    >
                      {ch.active ? 'Pause' : 'Activate'}
                    </button>
                  </div>
                </article>
              ))}
            </div>
          </section>
        )}

        {drawer && (
          <aside className="drawer">
            <button className="drawer-close" onClick={() => setDrawer(null)}>
              Close
            </button>

            {drawer.kind === 'event' && (
              <div>
                <span className="badge">{drawer.data.eventType}</span>
                <h2>{drawer.data.title}</h2>
                {drawer.data.summary && <p>{drawer.data.summary}</p>}
                <p className="muted">
                  Window: {formatUtc(drawer.data.startAt)} → {formatUtc(drawer.data.endAt)}
                </p>
                {drawer.data.primaryPlace && (
                  <p className="muted">
                    Primary place: {drawer.data.primaryPlace.name} ({drawer.data.primaryPlace.placeType})
                  </p>
                )}

                <h4>Entities ({drawer.data.entities.length})</h4>
                <ul className="link-list">
                  {drawer.data.entities.map((ent) => (
                    <li key={ent.entityId}>
                      <button onClick={() => openEntity(ent.entityId)}>
                        {ent.canonicalName} ({ent.type}) — {ent.mentionCount}
                      </button>
                    </li>
                  ))}
                </ul>

                <h4>Member Signals ({drawer.data.signals.length})</h4>
                <ul className="link-list">
                  {drawer.data.signals.map((sig) => (
                    <li key={sig.signalId}>
                      <button onClick={() => openSignal(sig.signalId)}>
                        {sig.headline ?? `Signal #${sig.signalId}`} (sim {sig.similarityScore.toFixed(3)})
                      </button>
                    </li>
                  ))}
                </ul>
              </div>
            )}

            {drawer.kind === 'signal' && (
              <div>
                <span className="badge">{drawer.data.signal.category ?? drawer.data.signal.status}</span>
                <h2>{drawer.data.signal.headline ?? `Signal #${drawer.data.signal.id}`}</h2>
                <p className="muted">
                  {drawer.data.signal.channelTitle ?? drawer.data.signal.channelUsername} ·{' '}
                  {formatUtc(drawer.data.signal.messageDate)} · Reliability{' '}
                  {drawer.data.signal.reliabilityGrade ?? 'F'}
                </p>
                {drawer.data.signal.summary && <p>{drawer.data.signal.summary}</p>}
                <h4>Raw Post</h4>
                <pre className="raw-text">{drawer.data.rawText || '(media-only post)'}</pre>

                <h4>Resolved Entities ({drawer.data.entities.length})</h4>
                <ul className="link-list">
                  {drawer.data.entities.map((ent, idx) => (
                    <li key={`${ent.entityId}-${idx}`}>
                      <button onClick={() => openEntity(ent.entityId)}>
                        {ent.canonicalName} [{ent.role}] — &ldquo;{ent.surfaceForm}&rdquo;
                      </button>
                    </li>
                  ))}
                </ul>

                <h4>Resolved Locations ({drawer.data.locations.length})</h4>
                <ul className="plain-list">
                  {drawer.data.locations.map((loc, idx) => (
                    <li key={`${loc.placeId}-${idx}`}>
                      {loc.placeName} ({loc.precision} / {loc.geolocationMethod})
                    </li>
                  ))}
                </ul>

                {drawer.data.eventIds.length > 0 && (
                  <>
                    <h4>Linked Events</h4>
                    <ul className="link-list">
                      {drawer.data.eventIds.map((eventId) => (
                        <li key={eventId}>
                          <button onClick={() => openEvent(eventId)}>Event #{eventId}</button>
                        </li>
                      ))}
                    </ul>
                  </>
                )}
              </div>
            )}

            {drawer.kind === 'entity' && (
              <div>
                <span className="badge">{drawer.data.type}</span>
                <h2>{drawer.data.canonicalName}</h2>
                {drawer.data.description && <p>{drawer.data.description}</p>}
                {drawer.data.mergedEntityIds.length > 0 && (
                  <p className="muted">Merged IDs: {drawer.data.mergedEntityIds.join(', ')}</p>
                )}

                <h4>Aliases ({drawer.data.aliases.length})</h4>
                <p className="muted">{drawer.data.aliases.join(', ') || 'None'}</p>

                <h4>Events ({drawer.data.events.length})</h4>
                <ul className="link-list">
                  {drawer.data.events.map((ev) => (
                    <li key={ev.id}>
                      <button onClick={() => openEvent(ev.id)}>
                        {ev.title} ({ev.signalCount} signals)
                      </button>
                    </li>
                  ))}
                </ul>

                <h4>Recent Signals ({drawer.data.signals.length})</h4>
                <ul className="link-list">
                  {drawer.data.signals.map((sig) => (
                    <li key={sig.id}>
                      <button onClick={() => openSignal(sig.id)}>
                        {sig.headline ?? `Signal #${sig.id}`} · {formatUtc(sig.messageDate)}
                      </button>
                    </li>
                  ))}
                </ul>
              </div>
            )}

            {drawer.kind === 'claim' && (
              <div>
                <span className="badge">{drawer.data.claim.status}</span>
                <h2>{drawer.data.claim.canonicalText}</h2>
                <p className="muted">
                  First seen {formatUtc(drawer.data.claim.firstSeenAt)} · Last seen{' '}
                  {formatUtc(drawer.data.claim.lastSeenAt)}
                </p>

                <div className="filters">
                  <select
                    value={drawer.data.claim.credibilityGrade}
                    onChange={(e) =>
                      api
                        .updateClaim(drawer.data.claim.id, { credibilityGrade: e.target.value })
                        .then((updated) => setDrawer({ kind: 'claim', data: updated }))
                        .catch((err: Error) => setError(err.message))
                    }
                  >
                    {['1', '2', '3', '4', '5', '6'].map((g) => (
                      <option key={g} value={g}>
                        Credibility {g}
                      </option>
                    ))}
                  </select>
                  <select
                    value={drawer.data.claim.status}
                    onChange={(e) =>
                      api
                        .updateClaim(drawer.data.claim.id, { status: e.target.value })
                        .then((updated) => setDrawer({ kind: 'claim', data: updated }))
                        .catch((err: Error) => setError(err.message))
                    }
                  >
                    {['UNVERIFIED', 'CORROBORATED', 'CONTESTED', 'REFUTED'].map((s) => (
                      <option key={s} value={s}>
                        {s}
                      </option>
                    ))}
                  </select>
                </div>

                <h4>Source Evidence ({drawer.data.evidence.length})</h4>
                <ul className="link-list">
                  {drawer.data.evidence.map((ev) => (
                    <li key={ev.id}>
                      <button onClick={() => openSignal(ev.signalId)}>
                        [{ev.sourceStance}] {ev.channelTitle ?? ev.channelUsername ?? 'Channel'} (Reliability{' '}
                        {ev.channelReliabilityGrade ?? 'F'})
                        {ev.attributedTo ? ` · attr: ${ev.attributedTo}` : ''}
                      </button>
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </aside>
        )}
      </main>
    </div>
  );
}
