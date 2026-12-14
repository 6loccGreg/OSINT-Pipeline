export interface PageResponse<T> {
  items: T[];
  total: number;
  limit: number;
  offset: number;
}

export interface PlaceRef {
  id: number;
  name: string;
  countryCode: string | null;
  placeType: string;
  lon: number | null;
  lat: number | null;
}

export interface EventSummary {
  id: number;
  title: string;
  summary: string | null;
  eventType: string;
  status: string;
  startAt: string;
  endAt: string | null;
  signalCount: number;
  primaryPlace: PlaceRef | null;
}

export interface EventSignalItem {
  signalId: number;
  similarityScore: number;
  messageDate: string;
  headline: string | null;
  category: string | null;
  urgencyScore: number | null;
  threatLevelScore: number | null;
  confidenceScore: number | null;
  sentimentScore: number | null;
  channelTitle: string | null;
  channelUsername: string | null;
}

export interface EventEntityItem {
  entityId: number;
  canonicalName: string;
  type: string;
  mentionCount: number;
}

export interface EventDetail extends EventSummary {
  signals: EventSignalItem[];
  entities: EventEntityItem[];
}

export interface GeoJsonEventProperties {
  id: number;
  title: string;
  summary: string | null;
  eventType: string;
  status: string;
  startAt: string;
  endAt: string | null;
  signalCount: number;
  placeId: number;
  placeName: string;
  countryCode: string | null;
  placeType: string;
}

export interface GeoJsonFeature {
  type: 'Feature';
  id: number;
  geometry: {
    type: 'Point';
    coordinates: [number, number];
  };
  properties: GeoJsonEventProperties;
}

export interface GeoJsonFeatureCollection {
  type: 'FeatureCollection';
  features: GeoJsonFeature[];
}

export interface SignalSummary {
  id: number;
  sourceChannelId: number;
  channelTitle: string | null;
  channelUsername: string | null;
  reliabilityGrade: string | null;
  messageDate: string;
  language: string | null;
  status: string;
  headline: string | null;
  summary: string | null;
  keywords: string[];
  category: string | null;
  urgencyScore: number | null;
  threatLevelScore: number | null;
  confidenceScore: number | null;
  sentimentScore: number | null;
  analyzedAt: string | null;
}

export interface SignalEntityRef {
  entityId: number;
  canonicalName: string;
  type: string;
  surfaceForm: string;
  role: string;
  resolutionConfidence: number | null;
  resolutionMethod: string;
}

export interface SignalLocationRef {
  placeId: number;
  placeName: string;
  countryCode: string | null;
  surfaceForm: string;
  role: string;
  precision: string;
  geolocationMethod: string;
  lon: number | null;
  lat: number | null;
}

export interface SignalDetail {
  signal: SignalSummary;
  rawText: string;
  editedAt: string | null;
  hasMedia: boolean;
  urls: string[];
  entities: SignalEntityRef[];
  locations: SignalLocationRef[];
  eventIds: number[];
}

export interface EntitySummary {
  id: number;
  type: string;
  canonicalName: string;
  description: string | null;
  countryCode: string | null;
  wikidataQid: string | null;
  mentionCount: number;
  aliases: string[];
}

export interface EntityDetail {
  id: number;
  type: string;
  canonicalName: string;
  description: string | null;
  countryCode: string | null;
  wikidataQid: string | null;
  mergedEntityIds: number[];
  aliases: string[];
  signals: SignalSummary[];
  events: EventSummary[];
}

export interface MentionCandidate {
  id: number;
  name: string;
  score: number;
}

export interface UnresolvedMentionItem {
  id: number;
  signalId: number;
  analysisRunId: number;
  mentionKind: 'ENTITY' | 'LOCATION';
  surfaceForm: string;
  role: string | null;
  typeHint: string | null;
  candidates: MentionCandidate[];
  status: string;
  resolvedEntityId: number | null;
  resolvedPlaceId: number | null;
  createdAt: string;
}

export interface ChannelItem {
  id: number;
  telegramChannelId: number;
  username: string | null;
  title: string | null;
  language: string | null;
  countryCode: string | null;
  affiliation: string;
  reliabilityGrade: string;
  active: boolean;
  lastScrapedMessageId: number | null;
  notes: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface ClaimSummary {
  id: number;
  canonicalText: string;
  credibilityGrade: string;
  status: string;
  firstSeenAt: string;
  lastSeenAt: string;
  evidenceCount: number;
  supportCount: number;
  contestCount: number;
  distinctChannels: number;
}

export interface ClaimEvidenceItem {
  id: number;
  signalId: number;
  headline: string | null;
  messageDate: string;
  channelTitle: string | null;
  channelUsername: string | null;
  channelReliabilityGrade: string | null;
  sourceStance: string;
  attributedTo: string | null;
  extractedText: string;
}

export interface ClaimDetail {
  claim: ClaimSummary;
  evidence: ClaimEvidenceItem[];
}

export interface WatchlistItem {
  id: number;
  name: string;
  description: string | null;
  active: boolean;
  keywords: string[];
  categories: string[];
  entityIds: number[];
  minThreatLevel: number | null;
  centerLon: number | null;
  centerLat: number | null;
  radiusKm: number | null;
  createdAt: string;
  updatedAt: string;
}

export interface AlertItem {
  id: number;
  watchlistId: number;
  watchlistName: string;
  signalId: number;
  signalHeadline: string | null;
  signalMessageDate: string;
  matchedRules: string[];
  status: string;
  createdAt: string;
  acknowledgedAt: string | null;
}

export interface DensityFeatureCollection {
  type: 'FeatureCollection';
  features: Array<{
    type: 'Feature';
    geometry: { type: 'Point'; coordinates: [number, number] };
    properties: { eventCount: number; signalCount: number; cellDegrees: number };
  }>;
}
