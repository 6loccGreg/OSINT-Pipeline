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
  PageResponse,
  SignalDetail,
  SignalSummary,
  UnresolvedMentionItem,
  WatchlistItem,
} from './types';

function toQuery(params: Record<string, string | number | undefined | null>): string {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined && v !== null && String(v).trim() !== '') {
      sp.set(k, String(v));
    }
  }
  const qs = sp.toString();
  return qs ? `?${qs}` : '';
}

async function getJson<T>(url: string): Promise<T> {
  const res = await fetch(url);
  if (!res.ok) {
    throw new Error(`HTTP ${res.status} loading ${url}`);
  }
  return res.json() as Promise<T>;
}

async function sendJson<T>(url: string, method: 'POST' | 'PATCH', body?: unknown): Promise<T> {
  const res = await fetch(url, {
    method,
    headers: { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!res.ok) {
    throw new Error(`HTTP ${res.status} on ${method} ${url}`);
  }
  return res.json() as Promise<T>;
}

export const api = {
  listEvents: (params: {
    status?: string;
    eventType?: string;
    entityId?: number;
    bbox?: string;
    limit?: number;
    offset?: number;
  } = {}) => getJson<PageResponse<EventSummary>>(`/api/events${toQuery(params)}`),

  getEvent: (id: number) => getJson<EventDetail>(`/api/events/${id}`),

  getEventsGeoJson: (params: {
    status?: string;
    eventType?: string;
    entityId?: number;
    bbox?: string;
  } = {}) => getJson<GeoJsonFeatureCollection>(`/api/map/events.geojson${toQuery(params)}`),

  listSignals: (params: {
    category?: string;
    minThreat?: number;
    q?: string;
    limit?: number;
    offset?: number;
  } = {}) => getJson<PageResponse<SignalSummary>>(`/api/signals${toQuery(params)}`),

  getSignal: (id: number) => getJson<SignalDetail>(`/api/signals/${id}`),

  listEntities: (params: {
    type?: string;
    q?: string;
    limit?: number;
    offset?: number;
  } = {}) => getJson<PageResponse<EntitySummary>>(`/api/entities${toQuery(params)}`),

  getEntity: (id: number) => getJson<EntityDetail>(`/api/entities/${id}`),

  mergeEntity: (sourceId: number, targetEntityId: number) =>
    sendJson<{ sourceEntityId: number; canonicalEntityId: number }>(
      `/api/entities/${sourceId}/merge`,
      'POST',
      { targetEntityId }
    ),

  listUnresolvedMentions: (params: { status?: string; mentionKind?: string; limit?: number } = {}) =>
    getJson<PageResponse<UnresolvedMentionItem>>(`/api/unresolved-mentions${toQuery(params)}`),

  resolveMention: (id: number, body: { entityId?: number; placeId?: number; addAlias?: boolean; precision?: string }) =>
    sendJson<UnresolvedMentionItem>(`/api/unresolved-mentions/${id}/resolve`, 'POST', body),

  rejectMention: (id: number) =>
    sendJson<UnresolvedMentionItem>(`/api/unresolved-mentions/${id}/reject`, 'POST'),

  listChannels: () => getJson<ChannelItem[]>('/api/channels'),

  createChannel: (body: {
    telegramChannelId: number;
    username?: string;
    title?: string;
    language?: string;
    countryCode?: string;
    affiliation?: string;
    reliabilityGrade?: string;
    notes?: string;
  }) => sendJson<ChannelItem>('/api/channels', 'POST', body),

  updateChannel: (
    id: number,
    body: { active?: boolean; reliabilityGrade?: string; affiliation?: string; title?: string; notes?: string }
  ) => sendJson<ChannelItem>(`/api/channels/${id}`, 'PATCH', body),

  listClaims: (params: { status?: string; credibilityGrade?: string; q?: string; limit?: number } = {}) =>
    getJson<PageResponse<ClaimSummary>>(`/api/claims${toQuery(params)}`),

  getClaim: (id: number) => getJson<ClaimDetail>(`/api/claims/${id}`),

  updateClaim: (id: number, body: { credibilityGrade?: string; status?: string }) =>
    sendJson<ClaimDetail>(`/api/claims/${id}`, 'PATCH', body),

  listWatchlists: () => getJson<WatchlistItem[]>('/api/watchlists'),

  createWatchlist: (body: {
    name: string;
    description?: string;
    keywords?: string[];
    categories?: string[];
    minThreatLevel?: number;
    centerLon?: number;
    centerLat?: number;
    radiusKm?: number;
  }) => sendJson<WatchlistItem>('/api/watchlists', 'POST', body),

  updateWatchlist: (id: number, body: { active?: boolean }) =>
    sendJson<WatchlistItem>(`/api/watchlists/${id}`, 'PATCH', body),

  listAlerts: (params: { status?: string; watchlistId?: number; limit?: number } = {}) =>
    getJson<PageResponse<AlertItem>>(`/api/alerts${toQuery(params)}`),

  updateAlert: (id: number, status: 'OPEN' | 'ACKNOWLEDGED' | 'DISMISSED') =>
    sendJson<AlertItem>(`/api/alerts/${id}`, 'PATCH', { status }),

  getDensityGeoJson: (cellDegrees = 0.5) =>
    getJson<DensityFeatureCollection>(`/api/map/density.geojson${toQuery({ cellDegrees })}`),
};
