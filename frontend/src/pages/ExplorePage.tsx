import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import L from 'leaflet';
import {
  AlertTriangle,
  ArrowUpDown,
  BatteryCharging,
  Box,
  CalendarClock,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  Clock,
  CornerUpRight,
  Crosshair,
  ExternalLink,
  Filter,
  Loader2,
  MapPin,
  Menu,
  Minus,
  Navigation,
  PlugZap,
  Plus,
  Route,
  Search,
  Star,
  X,
  Zap,
} from 'lucide-react';
import {
  MapContainer,
  Marker,
  Polyline,
  TileLayer,
  Tooltip,
  useMap,
  useMapEvents,
} from 'react-leaflet';
import { Link, useNavigate } from 'react-router-dom';
import { stationsApi } from '../api/bffClient';
import type { ExploreStationItem, VehiclePreset } from '../api/types';
import { useVehicle } from '../context/vehicleContext';
import { formatConnectorLabel, getPlugScore, getRecentCheckIns } from '../data/evVehicles';
import {
  DEFAULT_FALLBACK_BANNER,
  formatEstChargeTime,
  getPowerClassLabel,
  resolveNetworkBranding,
  selectStationBanner,
} from '../utils/stationBanners';

const CONNECTORS = ['ALL', 'CCS2', 'TYPE_2', 'CHADEMO', 'NACS'] as const;
const DEFAULT_CENTER = { lat: 18.5204, lng: 73.8567 };
const FAILED_KEY_COOLDOWN_MS = 10_000;

function buildExploreRegionKey(lat: number, lng: number, radiusKm: number): string {
  return `${lat.toFixed(3)}:${lng.toFixed(3)}:${Math.round(radiusKm)}`;
}

function isRegionInCooldown(
  cooldowns: Map<string, number>,
  center: GeoPoint,
  radiusKm: number,
  now = Date.now(),
): boolean {
  const exactKey = buildExploreRegionKey(center.lat, center.lng, radiusKm);
  const exactUntil = cooldowns.get(exactKey);
  if (exactUntil !== undefined) {
    if (now < exactUntil) {
      return true;
    }
    cooldowns.delete(exactKey);
  }
  for (const [key, expiresAt] of cooldowns.entries()) {
    if (now >= expiresAt) {
      cooldowns.delete(key);
      continue;
    }
    const [latStr, lngStr, radiusStr] = key.split(':');
    const failedLat = Number(latStr);
    const failedLng = Number(lngStr);
    const failedRadius = Number(radiusStr);
    if (
      Number.isFinite(failedLat) &&
      Number.isFinite(failedLng) &&
      Number.isFinite(failedRadius) &&
      haversineKm(center, { lat: failedLat, lng: failedLng }) <= 8 &&
      radiusKm <= failedRadius
    ) {
      return true;
    }
  }
  return false;
}

interface GeoPoint {
  lat: number;
  lng: number;
}

interface FlyTarget extends GeoPoint {
  zoom: number;
  seq: number;
}

interface PhotonSuggestion {
  id: string;
  label: string;
  subtitle: string;
  lat: number;
  lng: number;
}

interface RouteEndpoint {
  lat: number;
  lng: number;
  label: string;
  address?: string;
  stationId?: number;
}

interface OsrmStep {
  instruction: string;
  distanceMeters: number;
  durationSeconds: number;
  roadName: string;
}

interface ActiveRoute {
  coordinates: [number, number][];
  distanceKm: number;
  durationMin: number;
  steps: OsrmStep[];
  provider?: string;
  isEstimated?: boolean;
}

interface OsrmRawResponse {
  code?: string;
  routes?: Array<{
    distance?: number;
    duration?: number;
    geometry?: { coordinates?: Array<[number, number]> };
    legs?: Array<{
      steps?: Array<{
        distance?: number;
        duration?: number;
        name?: string;
        maneuver?: {
          type?: string;
          modifier?: string;
          exit?: number;
        };
      }>;
    }>;
  }>;
}

interface PhotonFeatureRaw {
  geometry?: { coordinates?: [number, number] };
  properties?: {
    osm_id?: number;
    name?: string;
    street?: string;
    district?: string;
    city?: string;
    state?: string;
    country?: string;
  };
}

async function searchPhotonPlaces(
  query: string,
  biasCenter: GeoPoint,
  signal?: AbortSignal,
  limit = 6,
): Promise<PhotonSuggestion[]> {
  const url =
    `https://photon.komoot.io/api/?q=${encodeURIComponent(query)}` +
    `&lat=${biasCenter.lat.toFixed(5)}&lon=${biasCenter.lng.toFixed(5)}` +
    `&location_bias_scale=0.5&limit=${limit}`;
  const res = await fetch(url, signal ? { signal } : undefined);
  if (!res.ok) {
    return [];
  }
  const json = (await res.json()) as { features?: PhotonFeatureRaw[] };
  return (json.features ?? [])
    .map((f, index) => {
      const coords = f.geometry?.coordinates;
      const props = f.properties ?? {};
      if (!coords || coords.length < 2) {
        return null;
      }
      const [lng, lat] = coords;
      const primary = props.name ?? props.city ?? props.street ?? query;
      const subParts = [props.district, props.city, props.state, props.country]
        .filter((v): v is string => Boolean(v && v !== primary))
        .slice(0, 3);
      return {
        id: `${props.osm_id ?? index}-${lat}-${lng}`,
        label: primary,
        subtitle: subParts.join(', ') || `${lat.toFixed(3)}, ${lng.toFixed(3)}`,
        lat,
        lng,
      };
    })
    .filter((item): item is PhotonSuggestion => item !== null);
}

function isNearMeQuery(raw: string): boolean {
  const q = raw.trim().toLowerCase();
  return q.length >= 2 && /\b(near me|nearby|closest)\b/.test(q);
}

function computeRadiusFromBounds(map: L.Map): number {
  if (typeof map.getBounds !== 'function') {
    return 25;
  }
  const center = map.getCenter();
  const bounds = map.getBounds();
  const ne = bounds?.getNorthEast?.();
  if (!center || !ne) {
    return 25;
  }
  const radius = haversineKm({ lat: center.lat, lng: center.lng }, { lat: ne.lat, lng: ne.lng });
  if (!Number.isFinite(radius) || radius <= 0) {
    return 25;
  }
  return Math.max(25, Math.min(50, Math.round(radius * 1.1)));
}

function pointToRouteDistanceKm(lat: number, lng: number, routeCoords: [number, number][]): number {
  if (routeCoords.length < 2) {
    return Infinity;
  }
  const cosLat = Math.cos((lat * Math.PI) / 180);
  const kmPerDegLat = 111.32;
  const kmPerDegLng = 111.32 * Math.max(0.2, cosLat);
  const px = lng * kmPerDegLng;
  const py = lat * kmPerDegLat;
  let minSq = Infinity;

  // Step lightly on very dense OSRM polylines while remaining exact within ~50m
  const stride = routeCoords.length > 400 ? 2 : 1;
  for (let i = 0; i < routeCoords.length - 1; i += stride) {
    const [aLat, aLng] = routeCoords[i];
    const [bLat, bLng] = routeCoords[Math.min(routeCoords.length - 1, i + stride)];
    const ax = aLng * kmPerDegLng;
    const ay = aLat * kmPerDegLat;
    const bx = bLng * kmPerDegLng;
    const by = bLat * kmPerDegLat;
    const abx = bx - ax;
    const aby = by - ay;
    const lenSq = abx * abx + aby * aby;
    let projX = ax;
    let projY = ay;
    if (lenSq > 0) {
      const t = Math.max(0, Math.min(1, ((px - ax) * abx + (py - ay) * aby) / lenSq));
      projX = ax + t * abx;
      projY = ay + t * aby;
    }
    const dx = px - projX;
    const dy = py - projY;
    const dSq = dx * dx + dy * dy;
    if (dSq < minSq) {
      minSq = dSq;
    }
  }
  return Math.sqrt(minSq);
}

function buildGoogleMapsEvUrl(name: string, address?: string, origin?: GeoPoint | null): string {
  const destinationText = address
    ? `${name} EV Charging Station, ${address}`
    : `${name} EV Charging Station`;
  const originPart = origin ? `&origin=${origin.lat},${origin.lng}` : '';
  return `https://www.google.com/maps/dir/?api=1${originPart}&destination=${encodeURIComponent(destinationText)}&travelmode=driving`;
}

function formatStepDistance(meters: number): string {
  if (!Number.isFinite(meters) || meters <= 0) {
    return '0 m';
  }
  if (meters < 1000) {
    return `${Math.round(meters)} m`;
  }
  return `${(meters / 1000).toFixed(1)} km`;
}

function formatOsrmInstruction(
  maneuverType: string | undefined,
  modifier: string | undefined,
  road: string,
  destLabel: string,
  exitNumber?: number,
): string {
  const type = (maneuverType ?? 'continue').toLowerCase();
  const mod = modifier ? ` ${modifier}` : '';
  const onto = road ? ` onto ${road}` : '';
  if (type === 'depart') {
    return road ? `Head toward ${road}` : 'Depart from start';
  }
  if (type === 'arrive') {
    return `Arrive at ${destLabel}`;
  }
  if (type === 'roundabout' || type === 'rotary') {
    const exitPart = exitNumber ? ` (take exit ${exitNumber})` : '';
    return `Enter roundabout${exitPart}${onto}`;
  }
  if (type === 'turn' || type === 'end of road' || type === 'fork' || type === 'merge') {
    const verb = type === 'fork' ? 'Keep' : type === 'merge' ? 'Merge' : 'Turn';
    return `${verb}${mod}${onto}`;
  }
  return `Continue${onto || mod}`;
}

function buildEstimatedFallbackRoute(source: RouteEndpoint, dest: RouteEndpoint): ActiveRoute {
  const straightKm = Math.max(0.2, haversineKm(source, dest));
  const roadKm = Math.round(straightKm * 1.25 * 100) / 100;
  const durationMin = Math.max(2, Math.round((roadKm / 26) * 60));

  const dLat = dest.lat - source.lat;
  const dLng = dest.lng - source.lng;
  const span = Math.hypot(dLat, dLng);
  // Slight deterministic curve perpendicular to chord so offline fallback reads clearly on the map
  const offsetScale = span > 0 ? 0.08 : 0;
  const midLat = (source.lat + dest.lat) / 2 - dLng * offsetScale;
  const midLng = (source.lng + dest.lng) / 2 + dLat * offsetScale;

  const segments = 14;
  const coordinates: [number, number][] = [];
  for (let i = 0; i <= segments; i += 1) {
    const t = i / segments;
    const oneMinusT = 1 - t;
    const lat = oneMinusT * oneMinusT * source.lat + 2 * oneMinusT * t * midLat + t * t * dest.lat;
    const lng = oneMinusT * oneMinusT * source.lng + 2 * oneMinusT * t * midLng + t * t * dest.lng;
    coordinates.push([lat, lng]);
  }

  const totalMeters = Math.round(roadKm * 1000);
  const totalSeconds = Math.round(durationMin * 60);
  return {
    coordinates,
    distanceKm: roadKm,
    durationMin,
    provider: 'Estimated direct path',
    isEstimated: true,
    steps: [
      {
        instruction: `Head from ${source.label} toward ${dest.label}`,
        distanceMeters: Math.round(totalMeters * 0.5),
        durationSeconds: Math.round(totalSeconds * 0.5),
        roadName: '',
      },
      {
        instruction: `Arrive at ${dest.label}`,
        distanceMeters: Math.round(totalMeters * 0.5),
        durationSeconds: Math.round(totalSeconds * 0.5),
        roadName: '',
      },
    ],
  };
}

function buildRouteCacheKey(source: GeoPoint, dest: GeoPoint): string {
  return `${source.lat.toFixed(4)},${source.lng.toFixed(4)}->${dest.lat.toFixed(4)},${dest.lng.toFixed(4)}`;
}

async function fetchRoadSnappedRoute(
  source: RouteEndpoint,
  dest: RouteEndpoint,
  outerSignal: AbortSignal,
): Promise<ActiveRoute> {
  const raceController = new AbortController();
  const abortRace = () => raceController.abort();
  outerSignal.addEventListener('abort', abortRace, { once: true });
  const timeoutId = window.setTimeout(() => raceController.abort(), 1500);

  const parseOsrmJson = (json: OsrmRawResponse, provider: string): ActiveRoute => {
    const primary = json.routes?.[0];
    const rawCoords = primary?.geometry?.coordinates;
    if (!primary || !rawCoords || rawCoords.length < 2) {
      throw new Error('Empty OSRM geometry');
    }
    const coordinates: [number, number][] = rawCoords.map(([lng, lat]) => [lat, lng]);
    const steps: OsrmStep[] = [];
    for (const leg of primary.legs ?? []) {
      for (const st of leg.steps ?? []) {
        const roadName = (st.name ?? '').trim();
        steps.push({
          instruction: formatOsrmInstruction(
            st.maneuver?.type,
            st.maneuver?.modifier,
            roadName,
            dest.label,
            st.maneuver?.exit,
          ),
          distanceMeters: st.distance ?? 0,
          durationSeconds: st.duration ?? 0,
          roadName,
        });
      }
    }
    return {
      coordinates,
      distanceKm: (primary.distance ?? 0) / 1000,
      durationMin: (primary.duration ?? 0) / 60,
      steps,
      provider,
      isEstimated: false,
    };
  };

  try {
    const bffAttempt = stationsApi
      .directions({
        originLat: source.lat,
        originLng: source.lng,
        destLat: dest.lat,
        destLng: dest.lng,
        signal: raceController.signal,
      })
      .then((res) => {
        if (!res.coordinates || res.coordinates.length < 2) {
          throw new Error('Empty BFF route');
        }
        return {
          coordinates: res.coordinates,
          distanceKm: res.distanceKm,
          durationMin: res.durationMin,
          steps: res.steps,
          provider: res.provider,
          isEstimated: res.estimated,
        } satisfies ActiveRoute;
      });

    const osmDeUrl =
      `https://routing.openstreetmap.de/routed-car/route/v1/driving/` +
      `${source.lng},${source.lat};${dest.lng},${dest.lat}` +
      `?overview=full&geometries=geojson&steps=true`;
    const osmAttempt = fetch(osmDeUrl, { signal: raceController.signal }).then(async (res) => {
      if (!res.ok) {
        throw new Error(`OSM_DE HTTP ${res.status}`);
      }
      const json = (await res.json()) as OsrmRawResponse;
      return parseOsrmJson(json, 'OSM_DE');
    });

    return await Promise.any([bffAttempt, osmAttempt]);
  } finally {
    window.clearTimeout(timeoutId);
    outerSignal.removeEventListener('abort', abortRace);
  }
}

function escapeHtml(raw: string): string {
  return raw
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function haversineKm(a: GeoPoint, b: GeoPoint): number {
  const toRad = (deg: number) => (deg * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const s =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLng / 2) ** 2;
  return 6371 * 2 * Math.asin(Math.min(1, Math.sqrt(s)));
}

type PinCategory = 'public' | 'highPower' | 'restricted' | 'inUse' | 'underRepair' | 'residential';

type LegendToggleKey = PinCategory | 'place' | 'highScore';

function classifyStationPin(station: ExploreStationItem): PinCategory {
  const status = (
    station.liveAvailabilityStatus ||
    station.stationStatus ||
    'AVAILABLE'
  ).toUpperCase();
  if (
    status === 'FAULTED' ||
    status === 'OFFLINE' ||
    status === 'OUT_OF_SERVICE' ||
    status === 'MAINTENANCE' ||
    status === 'UNDER_REPAIR'
  ) {
    return 'underRepair';
  }
  if (
    status === 'OCCUPIED' ||
    status === 'CHARGING' ||
    status === 'IN_USE' ||
    (station.freeSlots === 0 && status !== 'AVAILABLE')
  ) {
    return 'inUse';
  }
  const access = (station.accessType || 'public').toLowerCase();
  if (access === 'residential') {
    return 'residential';
  }
  if (
    access === 'customers' ||
    access === 'private' ||
    access === 'restricted' ||
    access === 'no' ||
    access === 'permissive'
  ) {
    return 'restricted';
  }
  const maxKw = Math.max(0, ...station.connectors.map((c) => c.maxPowerKw));
  if (maxKw >= 50) {
    return 'highPower';
  }
  return 'public';
}

function getPinPalette(station: ExploreStationItem): {
  hex: string;
  bg: string;
  label: string;
} {
  const category = classifyStationPin(station);
  switch (category) {
    case 'underRepair':
      return { hex: '#374151', bg: 'bg-slate-700', label: 'Under Repair' };
    case 'inUse':
      return { hex: '#9CA3AF', bg: 'bg-slate-400', label: 'In Use' };
    case 'residential':
      return { hex: '#1E4E5F', bg: 'bg-cyan-900', label: 'Residential' };
    case 'restricted':
      return { hex: '#92400E', bg: 'bg-amber-800', label: 'Restricted' };
    case 'highPower':
      return { hex: '#EA580C', bg: 'bg-orange-600', label: 'High Power' };
    case 'public':
    default:
      return { hex: '#16A34A', bg: 'bg-green-600', label: 'Public' };
  }
}

const CHARGER_INNER_ICON =
  '<rect x="12" y="10" width="9" height="12" rx="1.5" fill="#ffffff"/>' +
  '<rect x="13.5" y="12" width="6" height="3.5" rx="0.6" fill="currentColor"/>' +
  '<path d="M22.5 13v6.5a1.5 1.5 0 0 1-1.5 1.5h-0.5" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" fill="none"/>' +
  '<path d="M11 22h11" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round"/>';

const WRENCH_INNER_ICON =
  '<path d="M21.5 13.2a4.2 4.2 0 0 1-5.6 5.6l-4.2 4.2a1.4 1.4 0 0 1-2-2l4.2-4.2a4.2 4.2 0 0 1 5.6-5.6l-2.3 2.3 2 2 2.3-2.3z" fill="#ffffff"/>';

const HOME_INNER_ICON =
  '<path d="M10.5 17.5 17 12l6.5 5.5v5.5a1 1 0 0 1-1 1h-3.5v-4h-4v4h-3.5a1 1 0 0 1-1-1v-5.5z" fill="#ffffff"/>';

const FOLDED_MAP_INNER_ICON =
  '<path d="M10.5 13.2 14.8 11.5l4.4 1.7 4.3-1.7v10.3l-4.3 1.7-4.4-1.7-4.3 1.7V13.2z" fill="none" stroke="#ffffff" stroke-width="1.8" stroke-linejoin="round"/>' +
  '<path d="M14.8 11.5v10.3M19.2 13.2v10.3" stroke="#ffffff" stroke-width="1.4"/>';

function renderTeardropSvg(hex: string, size = 32): string {
  const height = Math.round((size * 42) / 34);
  return `
    <svg width="${size}" height="${height}" viewBox="0 0 34 42" style="color:${hex};display:block;overflow:visible;">
      <path d="M17 2C8.7 2 2 8.7 2 17c0 10.6 15 23 15 23s15-12.4 15-23c0-8.3-6.7-15-15-15z" fill="${hex}" stroke="#ffffff" stroke-width="2"/>
      ${CHARGER_INNER_ICON}
    </svg>
  `;
}

function renderCircleSvg(hex: string, innerSvg: string, size = 28): string {
  return `
    <svg width="${size}" height="${size}" viewBox="0 0 34 34" style="display:block;overflow:visible;">
      <circle cx="17" cy="17" r="14.5" fill="${hex}" stroke="#ffffff" stroke-width="2"/>
      ${innerSvg}
    </svg>
  `;
}

function createStationDivIcon(
  station: ExploreStationItem,
  selected: boolean,
  onRoute = false,
): L.DivIcon {
  const category = classifyStationPin(station);
  const palette = getPinPalette(station);
  const safeName = escapeHtml(station.name);
  const isCircle = category === 'underRepair' || category === 'residential';
  const svgHtml = isCircle
    ? renderCircleSvg(
        palette.hex,
        category === 'underRepair' ? WRENCH_INNER_ICON : HOME_INNER_ICON,
        30,
      )
    : renderTeardropSvg(palette.hex, 32);

  const dropFilter = selected
    ? 'filter: drop-shadow(0 0 6px rgba(2,132,199,0.85)) drop-shadow(0 6px 10px rgba(15,23,42,0.35)); transform: scale(1.16);'
    : onRoute
      ? 'filter: drop-shadow(0 0 6px rgba(5,150,105,0.85)) drop-shadow(0 4px 8px rgba(15,23,42,0.28)); transform: scale(1.08);'
      : 'filter: drop-shadow(0 3px 6px rgba(15,23,42,0.28));';

  return L.divIcon({
    className: 'vg-leaflet-pin-wrapper',
    iconSize: isCircle ? [30, 30] : [32, 40],
    iconAnchor: isCircle ? [15, 15] : [16, 38],
    tooltipAnchor: isCircle ? [0, -16] : [0, -34],
    html: `
      <div
        aria-label="Select station ${safeName}"
        data-pin-category="${category}"
        data-on-route="${onRoute ? 'true' : 'false'}"
        style="display:inline-flex;align-items:center;justify-content:center;cursor:pointer;transition:transform 140ms ease;${dropFilter}"
      >
        ${svgHtml}
      </div>
    `,
  });
}

function createPlacePinIcon(label: string): L.DivIcon {
  const safeLabel = escapeHtml(label);
  return L.divIcon({
    className: 'vg-leaflet-pin-wrapper',
    iconSize: [32, 32],
    iconAnchor: [16, 16],
    tooltipAnchor: [0, -18],
    html: `
      <div
        aria-label="Searched location ${safeLabel}"
        style="display:inline-flex;align-items:center;justify-content:center;filter:drop-shadow(0 4px 10px rgba(88,61,114,0.42));"
      >
        ${renderCircleSvg('#583D72', FOLDED_MAP_INNER_ICON, 32)}
      </div>
    `,
  });
}

function LegendTeardropIcon({ hex }: { hex: string }) {
  return (
    <svg width="18" height="22" viewBox="0 0 34 42" style={{ color: hex }} className="shrink-0">
      <path
        d="M17 2C8.7 2 2 8.7 2 17c0 10.6 15 23 15 23s15-12.4 15-23c0-8.3-6.7-15-15-15z"
        fill={hex}
        stroke="#ffffff"
        strokeWidth="2"
      />
      <rect x="12" y="10" width="9" height="12" rx="1.5" fill="#ffffff" />
      <rect x="13.5" y="12" width="6" height="3.5" rx="0.6" fill={hex} />
      <path
        d="M22.5 13v6.5a1.5 1.5 0 0 1-1.5 1.5h-0.5"
        stroke="#ffffff"
        strokeWidth="1.8"
        strokeLinecap="round"
        fill="none"
      />
      <path d="M11 22h11" stroke="#ffffff" strokeWidth="1.8" strokeLinecap="round" />
    </svg>
  );
}

function LegendCircleIcon({ hex, kind }: { hex: string; kind: 'wrench' | 'home' | 'map' }) {
  return (
    <svg width="18" height="18" viewBox="0 0 34 34" className="shrink-0">
      <circle cx="17" cy="17" r="14.5" fill={hex} stroke="#ffffff" strokeWidth="2" />
      {kind === 'wrench' && (
        <path
          d="M21.5 13.2a4.2 4.2 0 0 1-5.6 5.6l-4.2 4.2a1.4 1.4 0 0 1-2-2l4.2-4.2a4.2 4.2 0 0 1 5.6-5.6l-2.3 2.3 2 2 2.3-2.3z"
          fill="#ffffff"
        />
      )}
      {kind === 'home' && (
        <path
          d="M10.5 17.5 17 12l6.5 5.5v5.5a1 1 0 0 1-1 1h-3.5v-4h-4v4h-3.5a1 1 0 0 1-1-1v-5.5z"
          fill="#ffffff"
        />
      )}
      {kind === 'map' && (
        <>
          <path
            d="M10.5 13.2 14.8 11.5l4.4 1.7 4.3-1.7v10.3l-4.3 1.7-4.4-1.7-4.3 1.7V13.2z"
            fill="none"
            stroke="#ffffff"
            strokeWidth="1.8"
            strokeLinejoin="round"
          />
          <path d="M14.8 11.5v10.3M19.2 13.2v10.3" stroke="#ffffff" strokeWidth="1.4" />
        </>
      )}
    </svg>
  );
}

function createPrimaryOriginIcon(label: string): L.DivIcon {
  const safeLabel = escapeHtml(label);
  return L.divIcon({
    className: 'vg-leaflet-pin-wrapper',
    iconSize: [56, 56],
    iconAnchor: [28, 28],
    tooltipAnchor: [0, -22],
    html: `
      <div style="position:relative;width:56px;height:56px;display:flex;align-items:center;justify-content:center;" aria-label="Origin location ${safeLabel}">
        <div style="position:absolute;inset:0;border-radius:9999px;background:rgba(2,132,199,0.16);border:1.5px solid rgba(2,132,199,0.5);"></div>
        <div class="vg-gps-pulse"></div>
      </div>
    `,
  });
}

function connectorMatchesVehicle(stationPlug: string, vehiclePlug: string): boolean {
  const sp = stationPlug.toUpperCase();
  const vp = vehiclePlug.toUpperCase();
  if (sp === vp) {
    return true;
  }
  if ((sp === 'NACS' || sp === 'TESLA') && (vp === 'NACS' || vp === 'TESLA')) {
    return true;
  }
  if (vp === 'ATHER_LECCS' && sp === 'TYPE_2') {
    return true;
  }
  return false;
}

interface ViewportBounds {
  north: number;
  south: number;
  east: number;
  west: number;
}

type StationWithDistance = ExploreStationItem & { distanceKm: number };

type ClusteredMapItem =
  | { kind: 'station'; station: StationWithDistance }
  | {
      kind: 'cluster';
      key: string;
      lat: number;
      lng: number;
      count: number;
      hasHighPower: boolean;
      hasAvailable: boolean;
    };

function isPointInViewport(lat: number, lng: number, bounds: ViewportBounds | null): boolean {
  if (!bounds) {
    return false;
  }
  return lat <= bounds.north && lat >= bounds.south && lng <= bounds.east && lng >= bounds.west;
}

function createClusterDivIcon(
  count: number,
  hasHighPower: boolean,
  hasAvailable: boolean,
): L.DivIcon {
  const fillHex = hasAvailable ? '#059669' : '#D97706';
  const haloRgba = hasAvailable ? 'rgba(5, 150, 105, 0.22)' : 'rgba(217, 119, 6, 0.24)';
  const ringHex = hasHighPower && !hasAvailable ? '#EA580C' : '#ffffff';
  const size = count >= 25 ? 46 : count >= 10 ? 42 : 38;
  return L.divIcon({
    className: 'vg-leaflet-pin-wrapper',
    iconSize: [size, size],
    iconAnchor: [size / 2, size / 2],
    html: `
      <div
        data-cluster-count="${count}"
        style="width:${size}px;height:${size}px;border-radius:9999px;background:${haloRgba};display:flex;align-items:center;justify-content:center;cursor:pointer;"
      >
        <div style="width:${size - 8}px;height:${size - 8}px;border-radius:9999px;background:${fillHex};border:2.5px solid ${ringHex};box-shadow:0 3px 10px rgba(15,23,42,0.28);display:flex;align-items:center;justify-content:center;color:#ffffff;font-weight:800;font-size:13px;font-variant-numeric:tabular-nums;">
          ${count}
        </div>
      </div>
    `,
  });
}

function clusterStationsForZoom(stations: StationWithDistance[], zoom: number): ClusteredMapItem[] {
  if (zoom >= 12 || stations.length <= 1) {
    return stations.map((station) => ({ kind: 'station', station }));
  }
  const cellDeg = zoom <= 7 ? 0.35 : zoom <= 9 ? 0.14 : 0.055;
  const buckets = new Map<string, StationWithDistance[]>();
  for (const st of stations) {
    const latBucket = Math.floor(st.latitude / cellDeg);
    const lngBucket = Math.floor(st.longitude / cellDeg);
    const key = `${latBucket}:${lngBucket}`;
    const bucket = buckets.get(key);
    if (bucket) {
      bucket.push(st);
    } else {
      buckets.set(key, [st]);
    }
  }
  const items: ClusteredMapItem[] = [];
  for (const [key, group] of buckets.entries()) {
    if (group.length === 1) {
      items.push({ kind: 'station', station: group[0] });
      continue;
    }
    let latSum = 0;
    let lngSum = 0;
    let hasHighPower = false;
    let hasAvailable = false;
    for (const st of group) {
      latSum += st.latitude;
      lngSum += st.longitude;
      if (Math.max(0, ...st.connectors.map((c) => c.maxPowerKw)) >= 50) {
        hasHighPower = true;
      }
      if (st.freeSlots > 0 || st.liveAvailabilityStatus.toUpperCase() === 'AVAILABLE') {
        hasAvailable = true;
      }
    }
    items.push({
      kind: 'cluster',
      key,
      lat: latSum / group.length,
      lng: lngSum / group.length,
      count: group.length,
      hasHighPower,
      hasAvailable,
    });
  }
  return items;
}

function StationNetworkBanner({
  station,
  onRoute,
  selectedVehicle,
}: {
  station: StationWithDistance;
  onRoute: boolean;
  selectedVehicle: VehiclePreset | null;
}) {
  const maxKw = Math.max(0, ...station.connectors.map((c) => c.maxPowerKw));
  const powerClass = getPowerClassLabel(maxKw);
  const branding = resolveNetworkBranding(station.operatorName, station.name, maxKw);
  const bannerSrc = selectStationBanner(station);
  const totalBays = Math.max(
    station.freeSlots,
    station.connectors.reduce((sum, c) => sum + c.chargerCount, 0) || 1,
  );
  const freeBays = Math.min(totalBays, Math.max(0, station.freeSlots));
  const isAvailable = freeBays > 0 || station.liveAvailabilityStatus.toUpperCase() === 'AVAILABLE';
  const bayPillLabel = isAvailable ? `${freeBays}/${totalBays} Bays Free` : 'BUSY';
  const estChargeTime = formatEstChargeTime(maxKw, selectedVehicle);
  const distanceLabel =
    station.distanceKm < 1
      ? `${Math.max(10, Math.round(station.distanceKm * 1000))} m`
      : `${station.distanceKm.toFixed(1)} km`;

  const powerClassBadge =
    powerClass === 'ULTRA-FAST DC'
      ? 'border-orange-300/40 bg-orange-500/40 text-orange-50'
      : powerClass === 'FAST DC'
        ? 'border-sky-300/40 bg-sky-500/35 text-sky-50'
        : 'border-white/25 bg-slate-800/60 text-slate-100';

  return (
    <div className="relative h-40 overflow-hidden bg-slate-900 text-white">
      <img
        src={bannerSrc}
        alt={`${station.name} EV charging hub`}
        loading="lazy"
        onError={(e) => {
          const target = e.currentTarget;
          if (!target.src.endsWith(DEFAULT_FALLBACK_BANNER)) {
            target.src = DEFAULT_FALLBACK_BANNER;
          }
        }}
        className="h-full w-full object-cover object-center transition-transform duration-300 group-hover:scale-105"
      />
      <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-slate-950/85 via-slate-950/30 to-slate-950/35" />

      <div className="relative z-10 flex h-full flex-col justify-between p-3">
        {/* Top-Left & Top-Right Telemetry Overlays */}
        <div className="flex items-start justify-between gap-1.5">
          <div className="flex flex-wrap items-center gap-1">
            <span
              className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[10px] font-bold backdrop-blur-md ${branding.badgeClass}`}
            >
              <span className="font-mono-num font-black">{branding.monogram}</span>
              {branding.label}
            </span>
            <span
              className={`inline-flex items-center rounded-full border px-2 py-0.5 text-[9px] font-extrabold tracking-wide backdrop-blur-md ${powerClassBadge}`}
            >
              {powerClass}
            </span>
          </div>

          <div className="flex shrink-0 flex-wrap items-center justify-end gap-1">
            {onRoute && (
              <span className="rounded-full bg-emerald-500 px-2 py-0.5 text-[10px] font-extrabold text-white shadow-xs">
                On Route
              </span>
            )}
            <span
              className={`rounded-full px-2 py-0.5 font-mono-num text-[10px] font-extrabold text-white shadow-xs backdrop-blur-md ${
                isAvailable ? 'bg-emerald-600/90' : 'bg-amber-600/90'
              }`}
            >
              {bayPillLabel}
            </span>
            <span className="rounded-full border border-white/25 bg-black/45 px-1.5 py-0.5 font-mono-num text-[10px] font-bold text-slate-100 backdrop-blur-md">
              24/7
            </span>
          </div>
        </div>

        {/* Bottom-Left & Bottom-Right Telemetry Overlays */}
        <div className="flex items-end justify-between gap-1.5">
          <div className="flex items-center gap-1.5">
            <span className="inline-flex items-center gap-1 rounded-md bg-emerald-600/95 px-1.5 py-0.5 font-mono-num text-xs font-bold text-white shadow-xs backdrop-blur-md">
              <Star className="h-3 w-3" />
              {getPlugScore(station.id, station.freeSlots)}
            </span>
            <span className="inline-flex items-center gap-1 rounded-md border border-white/20 bg-black/50 px-2 py-0.5 font-mono-num text-[11px] font-semibold text-slate-100 backdrop-blur-md">
              <MapPin className="h-3 w-3 text-emerald-300" />
              {distanceLabel}
            </span>
          </div>

          <div className="flex items-center gap-1.5">
            <span className="rounded-md border border-white/25 bg-black/55 px-2 py-0.5 font-mono-num text-[11px] font-extrabold text-white backdrop-blur-md">
              {maxKw > 0 ? `${maxKw} kW` : 'AC/DC'}
            </span>
            <span
              title={
                selectedVehicle
                  ? `Estimated top-up duration for ${selectedVehicle.make} ${selectedVehicle.model}`
                  : 'Estimated top-up duration'
              }
              className="inline-flex items-center gap-1 rounded-md border border-sky-300/35 bg-sky-600/60 px-2 py-0.5 font-mono-num text-[11px] font-bold text-white backdrop-blur-md"
            >
              <Clock className="h-3 w-3 text-sky-100" />
              {estChargeTime}
            </span>
          </div>
        </div>
      </div>
    </div>
  );
}

function extractViewportBounds(map: L.Map): ViewportBounds | null {
  if (typeof map.getBounds !== 'function') {
    return null;
  }
  const b = map.getBounds();
  if (!b) {
    return null;
  }
  const north = b.getNorth();
  const south = b.getSouth();
  const east = b.getEast();
  const west = b.getWest();
  if (Math.abs(north - south) < 0.0001 || Math.abs(east - west) < 0.0001) {
    return null;
  }
  return { north, south, east, west };
}

function MapViewportController({
  flyTarget,
  routeBounds,
  routeFitSeq,
  onViewportSettled,
  onZoomAndBoundsChange,
  mapRef,
}: {
  flyTarget: FlyTarget | null;
  routeBounds: [[number, number], [number, number]] | null;
  routeFitSeq: number;
  onViewportSettled: (
    center: GeoPoint,
    boundsRadiusKm: number,
    bounds: ViewportBounds | null,
    zoom: number,
  ) => void;
  onZoomAndBoundsChange: (zoom: number, bounds: ViewportBounds | null) => void;
  mapRef: React.MutableRefObject<L.Map | null>;
}) {
  const map = useMap();
  const settleTimerRef = useRef<number | null>(null);

  useEffect(() => {
    mapRef.current = map;
  }, [map, mapRef]);

  useEffect(() => {
    if (!flyTarget) {
      return;
    }
    if (typeof map.flyTo === 'function') {
      map.flyTo([flyTarget.lat, flyTarget.lng], flyTarget.zoom, { duration: 1.0 });
    }
  }, [flyTarget, map]);

  useEffect(() => {
    if (!routeBounds || routeFitSeq === 0) {
      return;
    }
    if (typeof map.fitBounds === 'function') {
      const desktopViewport = typeof window === 'undefined' || window.innerWidth >= 768;
      map.fitBounds(routeBounds, {
        paddingTopLeft: desktopViewport ? [420, 80] : [24, 80],
        paddingBottomRight: [60, 60],
        maxZoom: 15,
      });
    }
  }, [routeBounds, routeFitSeq, map]);

  useEffect(() => {
    return () => {
      if (settleTimerRef.current !== null) {
        window.clearTimeout(settleTimerRef.current);
      }
    };
  }, []);

  useMapEvents({
    zoomend: () => {
      if (typeof map.getZoom === 'function') {
        onZoomAndBoundsChange(map.getZoom(), extractViewportBounds(map));
      }
    },
    moveend: () => {
      const currentZoom = typeof map.getZoom === 'function' ? map.getZoom() : 13;
      const currentBounds = extractViewportBounds(map);
      onZoomAndBoundsChange(currentZoom, currentBounds);
      if (settleTimerRef.current !== null) {
        window.clearTimeout(settleTimerRef.current);
      }
      settleTimerRef.current = window.setTimeout(() => {
        const c = map.getCenter();
        const nextRadius = computeRadiusFromBounds(map);
        onViewportSettled({ lat: c.lat, lng: c.lng }, nextRadius, currentBounds, currentZoom);
      }, 500);
    },
  });

  return null;
}

export function ExplorePage() {
  const navigate = useNavigate();
  const { selectedVehicle, autoFilterCompatible, setAutoFilterCompatible, openVehicleModal } =
    useVehicle();

  const mapRef = useRef<L.Map | null>(null);
  const [searchCenter, setSearchCenter] = useState<GeoPoint>(DEFAULT_CENTER);
  const [originLocation, setOriginLocation] = useState<RouteEndpoint>({
    lat: DEFAULT_CENTER.lat,
    lng: DEFAULT_CENTER.lng,
    label: 'Search Origin',
  });
  const [flyTarget, setFlyTarget] = useState<FlyTarget | null>(null);
  const [visitorLocation, setVisitorLocation] = useState<{
    lat: number;
    lng: number;
    accuracy: number;
  } | null>(null);
  const [gpsLoading, setGpsLoading] = useState<boolean>(false);

  const [cityQuery, setCityQuery] = useState('');
  const [photonResults, setPhotonResults] = useState<PhotonSuggestion[]>([]);
  const [photonLoading, setPhotonLoading] = useState(false);
  const [dropdownOpen, setDropdownOpen] = useState(false);

  // Two-field Google Maps-style Route Planner state
  const [routeMode, setRouteMode] = useState<boolean>(false);
  const [routeSource, setRouteSource] = useState<RouteEndpoint | null>(null);
  const [routeSourceQuery, setRouteSourceQuery] = useState<string>('Your Location');
  const [routeDest, setRouteDest] = useState<RouteEndpoint | null>(null);
  const [routeDestQuery, setRouteDestQuery] = useState<string>('');
  const [activeRouteInput, setActiveRouteInput] = useState<'source' | 'dest' | null>(null);
  const [routePhotonResults, setRoutePhotonResults] = useState<PhotonSuggestion[]>([]);
  const [routePhotonLoading, setRoutePhotonLoading] = useState<boolean>(false);
  const [activeRoute, setActiveRoute] = useState<ActiveRoute | null>(null);
  const [stepsExpanded, setStepsExpanded] = useState<boolean>(false);
  const [routeFitSeq, setRouteFitSeq] = useState<number>(0);
  const routeCacheRef = useRef<Map<string, ActiveRoute>>(new Map());

  const [localFilterText, setLocalFilterText] = useState('');
  const [connector, setConnector] = useState<string>('ALL');
  const [radiusKm, setRadiusKm] = useState<number>(25);
  const [minPowerKw, setMinPowerKw] = useState<number>(0);
  const [availableOnly, setAvailableOnly] = useState<boolean>(false);
  const [legendOpen, setLegendOpen] = useState<boolean>(true);
  const [menuOpen, setMenuOpen] = useState<boolean>(false);
  const [nearbyOriginOpen, setNearbyOriginOpen] = useState<boolean>(false);
  const [legendFilters, setLegendFilters] = useState<Record<LegendToggleKey, boolean>>({
    public: true,
    highPower: true,
    restricted: true,
    inUse: true,
    underRepair: true,
    residential: true,
    place: true,
    highScore: false,
  });
  const [viewMode, setViewMode] = useState<'map' | 'list'>('map');
  const [mapLayer, setMapLayer] = useState<'street' | 'satellite'>('street');
  const [mapZoom, setMapZoom] = useState<number>(13);
  const [viewportBounds, setViewportBounds] = useState<ViewportBounds | null>(null);
  const [selectedStationId, setSelectedStationId] = useState<number | null>(null);
  const [drawerCollapsed, setDrawerCollapsed] = useState<boolean>(false);

  // Permanent regional pin cache + fetched region tracking (zero pin flicker during pans/zooms)
  const stationCacheRef = useRef<Map<number, ExploreStationItem>>(new Map());
  const fetchedRegionsRef = useRef<
    Array<{ lat: number; lng: number; radiusKm: number; filterKey: string }>
  >([]);
  const inFlightKeysRef = useRef<Set<string>>(new Set());
  const failedKeyCooldownsRef = useRef<Map<string, number>>(new Map());
  const [cachedStations, setCachedStations] = useState<ExploreStationItem[]>([]);

  const originIcon = useMemo(
    () => createPrimaryOriginIcon(originLocation.label),
    [originLocation.label],
  );

  const triggerLocateMe = (silentFallback: boolean) => {
    if (typeof navigator === 'undefined' || !('geolocation' in navigator)) {
      return;
    }
    setGpsLoading(true);
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const nextLat = pos.coords.latitude;
        const nextLng = pos.coords.longitude;
        setVisitorLocation({
          lat: nextLat,
          lng: nextLng,
          accuracy: pos.coords.accuracy || 120,
        });
        setOriginLocation({ lat: nextLat, lng: nextLng, label: 'Your Location' });
        setSearchCenter({ lat: nextLat, lng: nextLng });
        setViewportBounds(null);
        setMapZoom(14);
        setFlyTarget((prev) => ({
          lat: nextLat,
          lng: nextLng,
          zoom: 14,
          seq: (prev?.seq ?? 0) + 1,
        }));
        setGpsLoading(false);
      },
      () => {
        setGpsLoading(false);
        if (!silentFallback && visitorLocation) {
          setOriginLocation({
            lat: visitorLocation.lat,
            lng: visitorLocation.lng,
            label: 'Your Location',
          });
          setSearchCenter({ lat: visitorLocation.lat, lng: visitorLocation.lng });
          setViewportBounds(null);
          setMapZoom(14);
          setFlyTarget((prev) => ({
            lat: visitorLocation.lat,
            lng: visitorLocation.lng,
            zoom: 14,
            seq: (prev?.seq ?? 0) + 1,
          }));
        }
      },
      { enableHighAccuracy: true, timeout: 8000 },
    );
  };

  // Automatic live visitor GPS detection on mount
  useEffect(() => {
    triggerLocateMe(true);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Debounced Location-Biased Photon OpenStreetMap Geocoding search (main bar)
  useEffect(() => {
    const trimmed = cityQuery.trim();
    if (trimmed.length < 2) {
      setPhotonResults([]);
      setPhotonLoading(false);
      return;
    }
    if (isNearMeQuery(trimmed)) {
      setPhotonResults([]);
      setPhotonLoading(false);
      setDropdownOpen(true);
      return;
    }

    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      setPhotonLoading(true);
      try {
        const items = await searchPhotonPlaces(trimmed, originLocation, controller.signal, 6);
        setPhotonResults(items);
        setDropdownOpen(items.length > 0);
      } catch {
        // Ignore aborted or offline autocomplete lookups
      } finally {
        setPhotonLoading(false);
      }
    }, 320);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [cityQuery, originLocation]);

  // Debounced Location-Biased Photon autocomplete for active route planner input (From / To)
  useEffect(() => {
    if (!routeMode || !activeRouteInput) {
      setRoutePhotonResults([]);
      setRoutePhotonLoading(false);
      return;
    }
    const rawQuery = activeRouteInput === 'source' ? routeSourceQuery : routeDestQuery;
    const trimmed = rawQuery.trim();
    if (trimmed.length < 2 || trimmed.toLowerCase() === 'your location') {
      setRoutePhotonResults([]);
      setRoutePhotonLoading(false);
      return;
    }
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      setRoutePhotonLoading(true);
      try {
        const items = await searchPhotonPlaces(trimmed, originLocation, controller.signal, 5);
        setRoutePhotonResults(items);
      } catch {
        // Ignore aborted lookups
      } finally {
        setRoutePhotonLoading(false);
      }
    }, 300);

    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [routeMode, activeRouteInput, routeSourceQuery, routeDestQuery, originLocation]);

  // Instant 0ms Route Rendering + silent 1.5s background road-snap upgrade (Promise.any)
  useEffect(() => {
    if (!routeMode || !routeSource || !routeDest) {
      setActiveRoute(null);
      return;
    }

    const cacheKey = buildRouteCacheKey(routeSource, routeDest);
    const cachedRoute = routeCacheRef.current.get(cacheKey);
    const immediateRoute = cachedRoute ?? buildEstimatedFallbackRoute(routeSource, routeDest);

    setActiveRoute(immediateRoute);
    setRouteFitSeq((s) => s + 1);

    if (cachedRoute && !cachedRoute.isEstimated) {
      return;
    }

    const controller = new AbortController();
    void fetchRoadSnappedRoute(routeSource, routeDest, controller.signal)
      .then((snapped) => {
        if (!controller.signal.aborted && snapped.coordinates.length >= 2) {
          routeCacheRef.current.set(cacheKey, snapped);
          setActiveRoute(snapped);
        }
      })
      .catch(() => {
        // Keep immediate blue route intact on timeout/offline without flashing any error box
      });

    return () => controller.abort();
  }, [routeMode, routeSource, routeDest]);

  const effectiveRadiusKm = Math.max(25, Math.min(50, radiusKm));
  const activeFilterKey = `${connector}:${minPowerKw}`;

  const fetchStations = useCallback(
    async (params: {
      lat: number;
      lng: number;
      radiusKm: number;
      connector: string;
      minPowerKw: number;
    }) => {
      const regionKey = buildExploreRegionKey(params.lat, params.lng, params.radiusKm);
      const now = Date.now();
      const cooldownUntil = failedKeyCooldownsRef.current.get(regionKey);
      if (cooldownUntil !== undefined && now < cooldownUntil) {
        const remainingSec = Math.max(1, Math.ceil((cooldownUntil - now) / 1000));
        throw new Error(`Station discovery cooling down (${remainingSec}s remaining)`);
      }
      if (cooldownUntil !== undefined) {
        failedKeyCooldownsRef.current.delete(regionKey);
      }
      if (inFlightKeysRef.current.has(regionKey)) {
        throw new Error('Station discovery request already in flight');
      }

      inFlightKeysRef.current.add(regionKey);
      const controller = new AbortController();
      const timeoutId = window.setTimeout(() => controller.abort(), 10_000);
      try {
        const result = await stationsApi.explore({
          lat: params.lat,
          lng: params.lng,
          radiusKm: params.radiusKm,
          connector: params.connector === 'ALL' ? undefined : params.connector,
          minPowerKw: params.minPowerKw > 0 ? params.minPowerKw : undefined,
          size: 50,
          signal: controller.signal,
        });
        failedKeyCooldownsRef.current.delete(regionKey);
        return result;
      } catch (err) {
        failedKeyCooldownsRef.current.set(regionKey, Date.now() + FAILED_KEY_COOLDOWN_MS);
        throw err;
      } finally {
        window.clearTimeout(timeoutId);
        inFlightKeysRef.current.delete(regionKey);
      }
    },
    [],
  );

  const exploreQuery = useQuery({
    queryKey: [
      'stations-explore',
      Number(searchCenter.lat.toFixed(3)),
      Number(searchCenter.lng.toFixed(3)),
      effectiveRadiusKm,
      connector,
      minPowerKw,
    ],
    retry: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    staleTime: 30_000,
    queryFn: () =>
      fetchStations({
        lat: searchCenter.lat,
        lng: searchCenter.lng,
        radiusKm: effectiveRadiusKm,
        connector,
        minPowerKw,
      }),
  });

  // Merge newly discovered stations into permanent region-wide Map cache (zero pin clearing/flicker)
  useEffect(() => {
    const incoming = exploreQuery.data?.items;
    if (!incoming) {
      return;
    }
    const cache = stationCacheRef.current;
    let changed = false;
    for (const item of incoming) {
      if (cache.has(item.id)) {
        cache.set(item.id, item);
        changed = true;
        continue;
      }
      let duplicate = false;
      for (const existing of cache.values()) {
        if (
          haversineKm(
            { lat: item.latitude, lng: item.longitude },
            { lat: existing.latitude, lng: existing.longitude },
          ) < 0.05
        ) {
          duplicate = true;
          break;
        }
      }
      if (!duplicate) {
        cache.set(item.id, item);
        changed = true;
      }
    }
    const regionExists = fetchedRegionsRef.current.some(
      (r) =>
        r.filterKey === activeFilterKey &&
        haversineKm(searchCenter, r) < 1.0 &&
        r.radiusKm >= effectiveRadiusKm,
    );
    if (!regionExists) {
      fetchedRegionsRef.current.push({
        lat: searchCenter.lat,
        lng: searchCenter.lng,
        radiusKm: effectiveRadiusKm,
        filterKey: activeFilterKey,
      });
    }
    if (changed || cachedStations.length !== cache.size) {
      setCachedStations(Array.from(cache.values()));
    }
  }, [exploreQuery.data, searchCenter, effectiveRadiusKm, activeFilterKey, cachedStations.length]);

  const allStations = useMemo(() => {
    return cachedStations
      .map((st) => ({
        ...st,
        distanceKm:
          Math.round(haversineKm(originLocation, { lat: st.latitude, lng: st.longitude }) * 1000) /
          1000,
      }))
      .sort((a, b) => a.distanceKm - b.distanceKm);
  }, [cachedStations, originLocation]);

  const areaMatchingStations = useMemo(() => {
    return allStations.filter(
      (st) => st.distanceKm <= 35 || isPointInViewport(st.latitude, st.longitude, viewportBounds),
    );
  }, [allStations, viewportBounds]);

  const filteredStations = useMemo(() => {
    return areaMatchingStations.filter((st) => {
      if (connector !== 'ALL') {
        const matchesConn = st.connectors.some(
          (c) =>
            c.connectorType.toUpperCase() === connector ||
            (connector === 'TYPE_2' && c.connectorType.toUpperCase() === 'BHARAT_AC001'),
        );
        if (!matchesConn) {
          return false;
        }
      }
      if (minPowerKw > 0) {
        const matchesPower = st.connectors.some((c) => c.maxPowerKw >= minPowerKw);
        if (!matchesPower) {
          return false;
        }
      }
      if (localFilterText.trim()) {
        const q = localFilterText.trim().toLowerCase();
        const hay = `${st.name} ${st.address} ${st.operatorName}`.toLowerCase();
        if (!hay.includes(q)) {
          return false;
        }
      }
      if (availableOnly && st.liveAvailabilityStatus.toUpperCase() !== 'AVAILABLE') {
        return false;
      }
      if (autoFilterCompatible && selectedVehicle) {
        const supports = st.connectors.some((c) =>
          selectedVehicle.plugs.some((vp) => connectorMatchesVehicle(c.connectorType, vp)),
        );
        if (!supports) {
          return false;
        }
      }
      const pinCategory = classifyStationPin(st);
      if (!legendFilters[pinCategory]) {
        return false;
      }
      if (legendFilters.highScore && Number(getPlugScore(st.id, st.freeSlots)) < 9.0) {
        return false;
      }
      return true;
    });
  }, [
    areaMatchingStations,
    connector,
    minPowerKw,
    localFilterText,
    availableOnly,
    autoFilterCompatible,
    selectedVehicle,
    legendFilters,
  ]);

  const hiddenCount = Math.max(0, areaMatchingStations.length - filteredStations.length);

  const clusteredMapItems = useMemo(
    () => clusterStationsForZoom(filteredStations, mapZoom),
    [filteredStations, mapZoom],
  );

  const selectedStation = useMemo(
    () => filteredStations.find((s) => s.id === selectedStationId) ?? null,
    [filteredStations, selectedStationId],
  );

  // Pre-warm exact road-snapped route in memory when inspecting a station so Directions is 0ms
  useEffect(() => {
    if (!selectedStation || routeMode) {
      return;
    }
    const source: RouteEndpoint =
      visitorLocation && originLocation.label === 'Your Location'
        ? { lat: visitorLocation.lat, lng: visitorLocation.lng, label: 'Your Location' }
        : { ...originLocation };
    const dest: RouteEndpoint = {
      lat: selectedStation.latitude,
      lng: selectedStation.longitude,
      label: selectedStation.name,
      address: selectedStation.address,
      stationId: selectedStation.id,
    };
    const key = buildRouteCacheKey(source, dest);
    if (routeCacheRef.current.has(key)) {
      return;
    }
    const controller = new AbortController();
    void fetchRoadSnappedRoute(source, dest, controller.signal)
      .then((snapped) => {
        if (!controller.signal.aborted && snapped.coordinates.length >= 2) {
          routeCacheRef.current.set(key, snapped);
        }
      })
      .catch(() => {
        // Silent background pre-warm ignore
      });
    return () => controller.abort();
  }, [selectedStation, routeMode, visitorLocation, originLocation]);

  const onRouteStationDistances = useMemo(() => {
    const map = new Map<number, number>();
    if (!activeRoute || activeRoute.coordinates.length < 2) {
      return map;
    }
    for (const st of filteredStations) {
      const dist = pointToRouteDistanceKm(st.latitude, st.longitude, activeRoute.coordinates);
      if (dist <= 1.5) {
        map.set(st.id, dist);
      }
    }
    return map;
  }, [activeRoute, filteredStations]);

  const nearbyActiveOriginStations = useMemo(() => {
    const anchor = routeSource ?? originLocation;
    return [...filteredStations]
      .map((st) => ({
        station: st,
        distKm: haversineKm(anchor, { lat: st.latitude, lng: st.longitude }),
        onRoute: onRouteStationDistances.has(st.id),
      }))
      .sort((a, b) => {
        if (a.onRoute !== b.onRoute) {
          return a.onRoute ? -1 : 1;
        }
        return a.distKm - b.distKm;
      })
      .slice(0, 8);
  }, [filteredStations, routeSource, originLocation, onRouteStationDistances]);

  const routeBounds = useMemo<[[number, number], [number, number]] | null>(() => {
    if (activeRoute && activeRoute.coordinates.length >= 2) {
      let minLat = Infinity;
      let maxLat = -Infinity;
      let minLng = Infinity;
      let maxLng = -Infinity;
      for (const [lat, lng] of activeRoute.coordinates) {
        if (lat < minLat) {
          minLat = lat;
        }
        if (lat > maxLat) {
          maxLat = lat;
        }
        if (lng < minLng) {
          minLng = lng;
        }
        if (lng > maxLng) {
          maxLng = lng;
        }
      }
      return [
        [minLat, minLng],
        [maxLat, maxLng],
      ];
    }
    if (routeSource && routeDest) {
      return [
        [Math.min(routeSource.lat, routeDest.lat), Math.min(routeSource.lng, routeDest.lng)],
        [Math.max(routeSource.lat, routeDest.lat), Math.max(routeSource.lng, routeDest.lng)],
      ];
    }
    return null;
  }, [activeRoute, routeSource, routeDest]);

  const resolveDefaultSource = (): RouteEndpoint => {
    if (visitorLocation && originLocation.label === 'Your Location') {
      return { lat: visitorLocation.lat, lng: visitorLocation.lng, label: 'Your Location' };
    }
    return { ...originLocation };
  };

  const matchingSearchStations = useMemo(() => {
    const trimmed = cityQuery.trim().toLowerCase();
    if (trimmed.length < 2) {
      return [];
    }
    if (isNearMeQuery(trimmed)) {
      return [...allStations].sort((a, b) => a.distanceKm - b.distanceKm).slice(0, 5);
    }
    return allStations
      .filter((st) => `${st.name} ${st.address} ${st.operatorName}`.toLowerCase().includes(trimmed))
      .sort((a, b) => a.distanceKm - b.distanceKm)
      .slice(0, 5);
  }, [allStations, cityQuery]);

  const handleOpenRoutePlanner = () => {
    const defaultSource = routeSource ?? resolveDefaultSource();
    setRouteSource(defaultSource);
    setRouteSourceQuery(defaultSource.label);
    if (!routeDest && selectedStation) {
      setRouteDest({
        lat: selectedStation.latitude,
        lng: selectedStation.longitude,
        label: selectedStation.name,
        address: selectedStation.address,
        stationId: selectedStation.id,
      });
      setRouteDestQuery(selectedStation.name);
    }
    setMenuOpen(false);
    setDropdownOpen(false);
    setRouteMode(true);
  };

  const handleStartRouteToStation = (station: ExploreStationItem) => {
    const source = resolveDefaultSource();
    const dest: RouteEndpoint = {
      lat: station.latitude,
      lng: station.longitude,
      label: station.name,
      address: station.address,
      stationId: station.id,
    };
    const immediate =
      routeCacheRef.current.get(buildRouteCacheKey(source, dest)) ??
      buildEstimatedFallbackRoute(source, dest);
    setRouteSource(source);
    setRouteSourceQuery(source.label);
    setRouteDest(dest);
    setRouteDestQuery(station.name);
    setActiveRoute(immediate);
    setRouteFitSeq((s) => s + 1);
    setActiveRouteInput(null);
    setStepsExpanded(false);
    setDrawerCollapsed(true);
    setViewMode('map');
    setRouteMode(true);
  };

  const handleSwapRouteEndpoints = () => {
    const prevSource = routeSource;
    const prevSourceQuery = routeSourceQuery;
    setRouteSource(routeDest);
    setRouteSourceQuery(routeDestQuery);
    setRouteDest(prevSource);
    setRouteDestQuery(prevSourceQuery);
    setActiveRouteInput(null);
  };

  const handleUseCurrentGpsForSource = () => {
    if (visitorLocation) {
      const gpsOrigin = {
        lat: visitorLocation.lat,
        lng: visitorLocation.lng,
        label: 'Your Location',
      };
      setOriginLocation(gpsOrigin);
      setRouteSource(gpsOrigin);
      setRouteSourceQuery('Your Location');
      setSearchCenter({ lat: visitorLocation.lat, lng: visitorLocation.lng });
      setFlyTarget((prev) => ({
        lat: visitorLocation.lat,
        lng: visitorLocation.lng,
        zoom: 14,
        seq: (prev?.seq ?? 0) + 1,
      }));
      setActiveRouteInput(null);
      return;
    }
    triggerLocateMe(false);
    setRouteSource({
      lat: originLocation.lat,
      lng: originLocation.lng,
      label: originLocation.label,
    });
    setRouteSourceQuery(originLocation.label);
    setActiveRouteInput(null);
  };

  const handleClearRoute = () => {
    setActiveRoute(null);
    setRouteDest(null);
    setRouteDestQuery('');
    setStepsExpanded(false);
    setNearbyOriginOpen(false);
    setRouteMode(false);
  };

  const handleSearchStationsAlongRoute = () => {
    const activeOrigin = routeSource ?? originLocation;
    if (routeSource && routeDest) {
      const midLat = (routeSource.lat + routeDest.lat) / 2;
      const midLng = (routeSource.lng + routeDest.lng) / 2;
      const corridorKm = Math.max(
        25,
        Math.min(50, Math.ceil(haversineKm(routeSource, routeDest) * 0.75)),
      );
      setRadiusKm(corridorKm);
      setSearchCenter({ lat: midLat, lng: midLng });
      setNearbyOriginOpen(true);
      return;
    }
    setOriginLocation(activeOrigin);
    setSearchCenter({ lat: activeOrigin.lat, lng: activeOrigin.lng });
    setFlyTarget((prev) => ({
      lat: activeOrigin.lat,
      lng: activeOrigin.lng,
      zoom: 14,
      seq: (prev?.seq ?? 0) + 1,
    }));
    setNearbyOriginOpen(true);
  };

  const handleSelectStationSuggestion = (st: ExploreStationItem) => {
    setCityQuery(st.name);
    setDropdownOpen(false);
    setSelectedStationId(st.id);
    setDrawerCollapsed(false);
    setFlyTarget((prev) => ({
      lat: st.latitude,
      lng: st.longitude,
      zoom: 15,
      seq: (prev?.seq ?? 0) + 1,
    }));
  };

  const handleSnapToLiveGpsAndSelectNearest = () => {
    setDropdownOpen(false);
    if (visitorLocation) {
      setOriginLocation({
        lat: visitorLocation.lat,
        lng: visitorLocation.lng,
        label: 'Your Location',
      });
      setSearchCenter({ lat: visitorLocation.lat, lng: visitorLocation.lng });
      setViewportBounds(null);
      setMapZoom(14);
      setFlyTarget((prev) => ({
        lat: visitorLocation.lat,
        lng: visitorLocation.lng,
        zoom: 14,
        seq: (prev?.seq ?? 0) + 1,
      }));
    } else {
      triggerLocateMe(false);
    }
    const nearest = [...allStations].sort((a, b) => a.distanceKm - b.distanceKm)[0];
    if (nearest) {
      setSelectedStationId(nearest.id);
      setDrawerCollapsed(false);
    }
  };

  const handleSelectPhotonPlace = (place: PhotonSuggestion) => {
    setCityQuery(place.label);
    setDropdownOpen(false);
    setOriginLocation({ lat: place.lat, lng: place.lng, label: place.label });
    setSearchCenter({ lat: place.lat, lng: place.lng });
    setViewportBounds(null);
    setMapZoom(14);
    setFlyTarget((prev) => ({
      lat: place.lat,
      lng: place.lng,
      zoom: 14,
      seq: (prev?.seq ?? 0) + 1,
    }));
  };

  const handleSubmitLocationSearch = async (e?: React.FormEvent) => {
    if (e) {
      e.preventDefault();
    }
    const trimmed = cityQuery.trim();
    if (isNearMeQuery(trimmed)) {
      handleSnapToLiveGpsAndSelectNearest();
      return;
    }
    if (matchingSearchStations.length > 0 && photonResults.length === 0) {
      handleSelectStationSuggestion(matchingSearchStations[0]);
      return;
    }
    if (photonResults.length > 0) {
      handleSelectPhotonPlace(photonResults[0]);
      return;
    }
    if (trimmed.length < 2) {
      return;
    }
    setPhotonLoading(true);
    try {
      const found = await searchPhotonPlaces(trimmed, originLocation, undefined, 1);
      if (found.length > 0) {
        handleSelectPhotonPlace(found[0]);
      }
    } catch {
      // Offline/aborted geocode stays safely on current map viewport
    } finally {
      setPhotonLoading(false);
    }
  };

  const toggleLegendKey = (key: LegendToggleKey) => {
    setLegendFilters((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const handleClearFilters = () => {
    setLocalFilterText('');
    setConnector('ALL');
    setMinPowerKw(0);
    setAvailableOnly(false);
    setAutoFilterCompatible(false);
    setLegendFilters({
      public: true,
      highPower: true,
      restricted: true,
      inUse: true,
      underRepair: true,
      residential: true,
      place: true,
      highScore: false,
    });
  };

  const handleToggleCompatibleChip = () => {
    if (!selectedVehicle) {
      openVehicleModal();
      return;
    }
    setAutoFilterCompatible(!autoFilterCompatible);
  };

  return (
    <div className="flex h-[calc(100vh-4rem)] flex-col overflow-hidden bg-[var(--vg-canvas)]">
      {/* Top Edge-to-Edge Filter Bar */}
      <div className="shrink-0 border-b border-slate-200 bg-white/95 backdrop-blur">
        <div className="mx-auto w-full max-w-[1600px] px-4 py-2.5 sm:px-6 lg:px-8">
          <div className="flex flex-wrap items-center justify-between gap-2.5">
            <div className="relative min-w-[200px] flex-1">
              <Search className="pointer-events-none absolute top-2.5 left-3 h-4 w-4 text-slate-400" />
              <input
                type="search"
                aria-label="Filter loaded stations"
                value={localFilterText}
                onChange={(e) => setLocalFilterText(e.target.value)}
                placeholder="Filter visible hubs by name or network…"
                className="w-full rounded-xl border border-slate-200 bg-slate-50 py-2 pr-3 pl-9 text-sm text-slate-900 focus:border-emerald-500 focus:bg-white focus:outline-none"
              />
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              {CONNECTORS.map((c) => (
                <button
                  key={c}
                  type="button"
                  onClick={() => setConnector(c)}
                  className={`rounded-xl border px-3 py-1.5 text-xs font-bold transition ${
                    connector === c
                      ? 'border-emerald-600 bg-emerald-600 text-white'
                      : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
                  }`}
                >
                  {c === 'ALL' ? 'All Plugs' : formatConnectorLabel(c)}
                </button>
              ))}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <select
                aria-label="Minimum power"
                value={minPowerKw}
                onChange={(e) => setMinPowerKw(Number(e.target.value))}
                className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs font-semibold text-slate-700 focus:border-emerald-500 focus:outline-none"
              >
                <option value={0}>Any kW</option>
                <option value={22}>22 kW+ Fast</option>
                <option value={50}>50 kW+ Rapid</option>
                <option value={120}>120 kW+ Ultra</option>
              </select>

              <button
                type="button"
                onClick={() => setAvailableOnly((prev) => !prev)}
                className={`inline-flex items-center gap-1.5 rounded-xl border px-3 py-1.5 text-xs font-bold transition ${
                  availableOnly
                    ? 'border-emerald-600 bg-emerald-50 text-emerald-700'
                    : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
                }`}
              >
                <Zap className="h-3.5 w-3.5" />
                Available Now
              </button>

              <button
                type="button"
                onClick={handleToggleCompatibleChip}
                className={`inline-flex items-center gap-1.5 rounded-xl border px-3 py-1.5 text-xs font-bold transition ${
                  autoFilterCompatible && selectedVehicle
                    ? 'border-sky-600 bg-sky-50 text-sky-700'
                    : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
                }`}
              >
                <Filter className="h-3.5 w-3.5" />
                Compatible Connectors Only
              </button>

              <div className="flex rounded-xl border border-slate-200 bg-slate-100 p-0.5">
                <button
                  type="button"
                  onClick={() => setViewMode('map')}
                  className={`rounded-lg px-2.5 py-1 text-xs font-bold transition ${
                    viewMode === 'map' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  Map
                </button>
                <button
                  type="button"
                  onClick={() => setViewMode('list')}
                  className={`rounded-lg px-2.5 py-1 text-xs font-bold transition ${
                    viewMode === 'list' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  List
                </button>
              </div>
            </div>
          </div>

          {/* Partial degradation banner when availability or pricing falls back */}
          {exploreQuery.data && exploreQuery.data.degradedServices.length > 0 && (
            <div
              role="status"
              className="mt-2.5 flex items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-1.5 text-xs font-medium text-amber-800"
            >
              <div className="flex items-center gap-2">
                <AlertTriangle className="h-4 w-4 shrink-0 text-amber-600" />
                <span>
                  Live telemetry degraded ({exploreQuery.data.degradedServices.join(', ')}). Showing
                  stations with catalog tariffs.
                </span>
              </div>
              <span className="font-mono-num text-[11px] text-amber-700">
                {exploreQuery.data.durationMs} ms
              </span>
            </div>
          )}
        </div>
      </div>

      {/* Loading / Error States */}
      {exploreQuery.isError && (
        <div className="mx-auto w-full max-w-[1600px] px-4 pt-3 sm:px-6 lg:px-8">
          <div
            role="alert"
            className="vg-card flex flex-col items-center justify-between gap-4 rounded-2xl border-rose-200 p-4 sm:flex-row"
          >
            <div className="flex items-start gap-3">
              <AlertTriangle className="mt-0.5 h-5 w-5 text-rose-600" />
              <div>
                <h2 className="text-sm font-bold text-slate-900">Unable to load nearby stations</h2>
                <p className="mt-0.5 text-xs text-slate-600">
                  {(exploreQuery.error as Error)?.message ||
                    'Station discovery temporarily unavailable.'}
                </p>
              </div>
            </div>
            <button
              type="button"
              onClick={() => {
                const regionKey = buildExploreRegionKey(
                  searchCenter.lat,
                  searchCenter.lng,
                  effectiveRadiusKm,
                );
                failedKeyCooldownsRef.current.delete(regionKey);
                void exploreQuery.refetch();
              }}
              className="vg-press rounded-xl bg-emerald-600 px-4 py-2 text-xs font-bold text-white hover:bg-emerald-700"
            >
              Retry Search
            </button>
          </div>
        </div>
      )}

      {/* Map View or List View */}
      {viewMode === 'map' ? (
        <div className="relative min-h-0 w-full flex-1 overflow-hidden bg-slate-50">
          <MapContainer
            center={[searchCenter.lat, searchCenter.lng]}
            zoom={13}
            zoomControl={false}
            className="h-full w-full"
          >
            {mapLayer === 'street' ? (
              <TileLayer
                key="street"
                url="https://tile.openstreetmap.org/{z}/{x}/{y}.png"
                maxZoom={19}
                attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
              />
            ) : (
              <TileLayer
                key="satellite"
                url="https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
                maxZoom={19}
                attribution="&copy; Esri"
              />
            )}

            <MapViewportController
              flyTarget={flyTarget}
              routeBounds={routeBounds}
              routeFitSeq={routeFitSeq}
              mapRef={mapRef}
              onZoomAndBoundsChange={(zoom, bounds) => {
                setMapZoom(zoom);
                if (bounds) {
                  setViewportBounds(bounds);
                }
              }}
              onViewportSettled={(center, nextRadiusKm, bounds, zoom) => {
                setMapZoom(zoom);
                if (bounds) {
                  setViewportBounds(bounds);
                }
                const targetRadiusKm = Math.max(25, Math.min(50, nextRadiusKm));
                const regionKey = buildExploreRegionKey(center.lat, center.lng, targetRadiusKm);
                if (
                  inFlightKeysRef.current.has(regionKey) ||
                  isRegionInCooldown(failedKeyCooldownsRef.current, center, targetRadiusKm)
                ) {
                  return;
                }
                const alreadyCovered = fetchedRegionsRef.current.some(
                  (r) =>
                    r.filterKey === activeFilterKey &&
                    haversineKm(center, r) + 8 <= r.radiusKm &&
                    nextRadiusKm <= r.radiusKm,
                );
                if (!alreadyCovered) {
                  setSearchCenter(center);
                  setRadiusKm(targetRadiusKm);
                }
              }}
            />

            {/* Single Primary Blue Origin Pin (Moves to Searched Place or Live GPS) */}
            <Marker position={[originLocation.lat, originLocation.lng]} icon={originIcon}>
              <Tooltip direction="top" offset={[0, -22]} opacity={1} className="vg-pin-hover-card">
                <div className="space-y-0.5">
                  <div className="text-xs font-bold text-slate-900">{originLocation.label}</div>
                  <div className="text-[11px] text-slate-500">
                    Active origin &amp; search anchor
                  </div>
                </div>
              </Tooltip>
            </Marker>

            {/* Google Maps-Style Dual-Layered Blue Navigation Polyline */}
            {L.Browser.svg && activeRoute && activeRoute.coordinates.length >= 2 && (
              <>
                <Polyline
                  positions={activeRoute.coordinates}
                  pathOptions={{
                    color: '#1d4ed8',
                    weight: 8,
                    opacity: 0.85,
                    lineCap: 'round',
                    lineJoin: 'round',
                  }}
                />
                <Polyline
                  positions={activeRoute.coordinates}
                  pathOptions={{
                    color: '#3b82f6',
                    weight: 5,
                    opacity: 0.95,
                    lineCap: 'round',
                    lineJoin: 'round',
                  }}
                />
              </>
            )}

            {/* Custom Destination Place Pin (Purple Circle + Folded Map Icon) */}
            {legendFilters.place && routeDest && !routeDest.stationId && (
              <Marker
                position={[routeDest.lat, routeDest.lng]}
                icon={createPlacePinIcon(routeDest.label)}
              >
                <Tooltip
                  direction="top"
                  offset={[0, -18]}
                  opacity={1}
                  className="vg-pin-hover-card"
                >
                  <div className="space-y-0.5">
                    <div className="text-xs font-bold text-slate-900">{routeDest.label}</div>
                    <div className="text-[11px] text-slate-500">Route destination</div>
                  </div>
                </Tooltip>
              </Marker>
            )}

            {/* PlugShare-Style Marker Clusters (zoom <= 11) & Individual Teardrop Pins (zoom >= 12) */}
            {clusteredMapItems.map((clusterItem) => {
              if (clusterItem.kind === 'cluster') {
                return (
                  <Marker
                    key={`cluster-${clusterItem.key}`}
                    position={[clusterItem.lat, clusterItem.lng]}
                    icon={createClusterDivIcon(
                      clusterItem.count,
                      clusterItem.hasHighPower,
                      clusterItem.hasAvailable,
                    )}
                    alt={`${clusterItem.count} EV stations cluster`}
                    title={`${clusterItem.count} EV stations in this area`}
                    eventHandlers={{
                      click: () => {
                        const targetZoom = Math.min(13, Math.max(12, mapZoom + 2));
                        setMapZoom(targetZoom);
                        setFlyTarget((prev) => ({
                          lat: clusterItem.lat,
                          lng: clusterItem.lng,
                          zoom: targetZoom,
                          seq: (prev?.seq ?? 0) + 1,
                        }));
                      },
                    }}
                  />
                );
              }
              const station = clusterItem.station;
              const isSelected = selectedStation?.id === station.id;
              const onRouteDist = onRouteStationDistances.get(station.id);
              const isOnRoute = onRouteDist !== undefined;
              const plugScore = getPlugScore(station.id, station.freeSlots);
              const totalChargers = Math.max(
                station.freeSlots,
                station.connectors.reduce((sum, c) => sum + c.chargerCount, 0) || 1,
              );
              return (
                <Marker
                  key={station.id}
                  position={[station.latitude, station.longitude]}
                  icon={createStationDivIcon(station, isSelected, isOnRoute)}
                  alt={`Select station ${station.name}`}
                  title={`Select station ${station.name}`}
                  eventHandlers={{
                    click: () => {
                      setSelectedStationId(station.id);
                      setDrawerCollapsed(false);
                    },
                  }}
                >
                  <Tooltip
                    direction="top"
                    offset={[0, -34]}
                    opacity={1}
                    className="vg-pin-hover-card"
                  >
                    <div aria-label={`Station preview ${station.name}`} className="space-y-1.5">
                      <div className="flex items-start gap-2">
                        <span className="mt-0.5 inline-flex shrink-0 items-center justify-center rounded bg-[#16A34A] px-1.5 py-0.5 font-mono-num text-[11px] font-extrabold text-white">
                          {Number(plugScore) >= 9.5 ? 10 : Math.round(Number(plugScore))}
                        </span>
                        <div className="flex-1 text-[13px] leading-snug font-bold text-slate-900">
                          {station.name}
                        </div>
                        {isOnRoute && (
                          <span className="shrink-0 rounded-full bg-emerald-100 px-1.5 py-0.5 text-[10px] font-extrabold text-emerald-800">
                            On Route
                          </span>
                        )}
                      </div>
                      <p className="text-[11px] leading-snug text-slate-500">
                        {station.address ||
                          `${station.latitude.toFixed(4)}, ${station.longitude.toFixed(4)}`}
                      </p>
                      <div className="border-t border-slate-100 pt-1 text-[11px] leading-relaxed text-slate-700">
                        <div className="font-bold text-slate-900">
                          {totalChargers} charger{totalChargers === 1 ? '' : 's'}
                        </div>
                        <div>
                          Plug Types:{' '}
                          <span className="font-medium text-slate-800">
                            {station.connectors
                              .map((c) => formatConnectorLabel(c.connectorType))
                              .join(', ')}
                          </span>
                        </div>
                      </div>
                    </div>
                  </Tooltip>
                </Marker>
              );
            })}
          </MapContainer>

          {/* PlugShare-Style Top-Left Floating Search Bar / Two-Field Route Planner + Legend */}
          <div
            className={`absolute top-4 z-[1000] w-[368px] max-w-[calc(100vw-2rem)] transition-all ${
              selectedStation && !drawerCollapsed ? 'left-[372px] hidden md:block' : 'left-4'
            }`}
          >
            {!routeMode ? (
              <form
                onSubmit={handleSubmitLocationSearch}
                className="flex items-center rounded-md border border-slate-200 bg-white shadow-md"
              >
                <button
                  type="button"
                  aria-label="Open map menu"
                  onClick={() => setMenuOpen((o) => !o)}
                  className="flex h-11 w-11 shrink-0 items-center justify-center border-r border-slate-200 text-slate-600 transition hover:bg-slate-50 hover:text-slate-900"
                >
                  <Menu className="h-4 w-4" />
                </button>
                <input
                  type="text"
                  aria-label="Search for a Charging Location"
                  value={cityQuery}
                  onFocus={() => {
                    if (photonResults.length > 0) {
                      setDropdownOpen(true);
                    }
                  }}
                  onChange={(e) => setCityQuery(e.target.value)}
                  placeholder="Search for a Charging Location"
                  className="h-11 min-w-0 flex-1 bg-transparent px-3 text-xs font-medium text-slate-900 placeholder:text-slate-400 focus:outline-none sm:text-sm"
                />
                {cityQuery && (
                  <button
                    type="button"
                    aria-label="Clear location search"
                    onClick={() => {
                      setCityQuery('');
                      setPhotonResults([]);
                      setDropdownOpen(false);
                    }}
                    className="flex h-8 w-8 shrink-0 items-center justify-center rounded text-slate-400 hover:text-slate-700"
                  >
                    <X className="h-4 w-4" />
                  </button>
                )}
                <button
                  type="submit"
                  aria-label="Search location"
                  className="flex h-11 w-10 shrink-0 items-center justify-center text-slate-500 transition hover:text-emerald-600"
                >
                  {photonLoading ? (
                    <Loader2 className="h-4 w-4 animate-spin text-emerald-600" />
                  ) : (
                    <Search className="h-4 w-4" />
                  )}
                </button>
                <button
                  type="button"
                  aria-label="Open route planner"
                  title="Directions & Route Planner"
                  onClick={handleOpenRoutePlanner}
                  className="flex h-11 w-11 shrink-0 items-center justify-center border-l border-slate-200 text-sky-600 transition hover:bg-sky-50 hover:text-sky-700"
                >
                  <CornerUpRight className="h-4 w-4" />
                </button>
              </form>
            ) : (
              <section
                aria-label="In-app route planner"
                className="rounded-xl border border-slate-200 bg-white p-3 shadow-xl"
              >
                <div className="flex items-center justify-between gap-2 pb-2">
                  <div className="flex items-center gap-1.5 text-xs font-bold text-slate-900">
                    <Route className="h-4 w-4 text-sky-600" />
                    <span>Directions</span>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={handleSearchStationsAlongRoute}
                      className="rounded-lg border border-emerald-200 bg-emerald-50 px-2 py-1 text-[11px] font-bold text-emerald-700 hover:bg-emerald-100"
                    >
                      {activeRoute ? 'Find EV Stations Along Route' : 'Nearby EV Stations'}
                    </button>
                    <button
                      type="button"
                      aria-label="Close directions"
                      onClick={handleClearRoute}
                      className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
                    >
                      <X className="h-4 w-4" />
                    </button>
                  </div>
                </div>

                <div className="flex items-center gap-2">
                  <div className="flex flex-1 flex-col gap-2">
                    {/* From (Source) */}
                    <div className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 focus-within:border-sky-500 focus-within:bg-white">
                      <span className="h-2.5 w-2.5 shrink-0 rounded-full border-2 border-white bg-sky-600 shadow-xs" />
                      <input
                        type="text"
                        aria-label="Route starting point"
                        value={routeSourceQuery}
                        onFocus={() => setActiveRouteInput('source')}
                        onChange={(e) => {
                          setRouteSourceQuery(e.target.value);
                          setActiveRouteInput('source');
                        }}
                        placeholder="Choose starting point…"
                        className="min-w-0 flex-1 bg-transparent text-xs font-medium text-slate-900 placeholder:text-slate-400 focus:outline-none"
                      />
                      <button
                        type="button"
                        aria-label="Use current GPS as source"
                        title="Use Current GPS"
                        onClick={handleUseCurrentGpsForSource}
                        className="shrink-0 rounded bg-sky-100 px-1.5 py-0.5 text-[10px] font-bold text-sky-700 hover:bg-sky-200"
                      >
                        Use Current GPS
                      </button>
                    </div>

                    {/* To (Destination) */}
                    <div className="flex items-center gap-1.5 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 focus-within:border-emerald-500 focus-within:bg-white">
                      <MapPin className="h-3.5 w-3.5 shrink-0 text-rose-600" />
                      <input
                        type="text"
                        aria-label="Route destination"
                        value={routeDestQuery}
                        onFocus={() => setActiveRouteInput('dest')}
                        onChange={(e) => {
                          setRouteDestQuery(e.target.value);
                          setActiveRouteInput('dest');
                        }}
                        placeholder="Choose EV station or destination…"
                        className="min-w-0 flex-1 bg-transparent text-xs font-medium text-slate-900 placeholder:text-slate-400 focus:outline-none"
                      />
                      {routeDestQuery && (
                        <button
                          type="button"
                          aria-label="Clear destination"
                          onClick={() => {
                            setRouteDest(null);
                            setRouteDestQuery('');
                            setActiveRoute(null);
                          }}
                          className="shrink-0 text-slate-400 hover:text-slate-700"
                        >
                          <X className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                  </div>

                  <button
                    type="button"
                    aria-label="Swap source and destination"
                    title="Swap From & To"
                    onClick={handleSwapRouteEndpoints}
                    className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-slate-200 bg-white text-slate-600 transition hover:bg-slate-50 hover:text-slate-900"
                  >
                    <ArrowUpDown className="h-4 w-4" />
                  </button>
                </div>

                {/* Inline Route Autocomplete Suggestions */}
                {activeRouteInput &&
                  (routePhotonLoading ||
                    routePhotonResults.length > 0 ||
                    (activeRouteInput === 'dest' && routeDestQuery.trim().length >= 2)) && (
                    <ul
                      role="listbox"
                      aria-label="Route endpoint suggestions"
                      className="mt-2 max-h-48 overflow-y-auto rounded-lg border border-slate-200 bg-white p-1 shadow-md"
                    >
                      {activeRouteInput === 'dest' &&
                        allStations
                          .filter((st) =>
                            `${st.name} ${st.address}`
                              .toLowerCase()
                              .includes(routeDestQuery.trim().toLowerCase()),
                          )
                          .slice(0, 3)
                          .map((st) => (
                            <li key={`st-${st.id}`}>
                              <button
                                type="button"
                                onClick={() => {
                                  setRouteDest({
                                    lat: st.latitude,
                                    lng: st.longitude,
                                    label: st.name,
                                    stationId: st.id,
                                  });
                                  setRouteDestQuery(st.name);
                                  setActiveRouteInput(null);
                                }}
                                className="flex w-full items-start gap-2 rounded px-2.5 py-1.5 text-left text-xs hover:bg-emerald-50"
                              >
                                <Zap className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600" />
                                <div className="min-w-0">
                                  <div className="truncate font-bold text-slate-900">{st.name}</div>
                                  <div className="truncate text-[10px] text-slate-500">
                                    {st.address}
                                  </div>
                                </div>
                              </button>
                            </li>
                          ))}
                      {routePhotonResults.map((place) => (
                        <li key={`rt-${place.id}`}>
                          <button
                            type="button"
                            onClick={() => {
                              const endpoint: RouteEndpoint = {
                                lat: place.lat,
                                lng: place.lng,
                                label: place.label,
                              };
                              if (activeRouteInput === 'source') {
                                setRouteSource(endpoint);
                                setRouteSourceQuery(place.label);
                                setOriginLocation(endpoint);
                                setSearchCenter({ lat: place.lat, lng: place.lng });
                                setFlyTarget((prev) => ({
                                  lat: place.lat,
                                  lng: place.lng,
                                  zoom: 14,
                                  seq: (prev?.seq ?? 0) + 1,
                                }));
                              } else {
                                setRouteDest(endpoint);
                                setRouteDestQuery(place.label);
                              }
                              setActiveRouteInput(null);
                            }}
                            className="flex w-full items-start gap-2 rounded px-2.5 py-1.5 text-left text-xs hover:bg-sky-50"
                          >
                            <MapPin className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[#583D72]" />
                            <div className="min-w-0">
                              <div className="truncate font-bold text-slate-900">{place.label}</div>
                              <div className="truncate text-[10px] text-slate-500">
                                {place.subtitle}
                              </div>
                            </div>
                          </button>
                        </li>
                      ))}
                    </ul>
                  )}

                {/* Instant Route Summary + Turn-by-Turn Steps */}
                {activeRoute && routeSource && routeDest && (
                  <div
                    aria-label="Route summary"
                    className="mt-2.5 space-y-2 rounded-xl border border-sky-200 bg-sky-50/70 p-2.5"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <div>
                        <div className="font-mono-num text-sm font-extrabold text-slate-900">
                          {Math.max(1, Math.round(activeRoute.durationMin))} min{' '}
                          <span className="text-xs font-semibold text-slate-600">
                            ({activeRoute.distanceKm.toFixed(1)} km)
                          </span>
                        </div>
                        <div className="truncate text-[11px] font-medium text-slate-600">
                          {activeRoute.isEstimated
                            ? 'Estimated direct path (offline fallback)'
                            : `Fastest driving route${activeRoute.provider ? ` via ${activeRoute.provider}` : ''}`}
                        </div>
                      </div>
                      <button
                        type="button"
                        aria-label="Clear route"
                        onClick={handleClearRoute}
                        className="rounded-lg border border-slate-200 bg-white px-2.5 py-1 text-[11px] font-bold text-slate-700 hover:bg-slate-100"
                      >
                        Clear Route
                      </button>
                    </div>

                    <div className="flex items-center justify-between gap-2 border-t border-sky-100 pt-2">
                      <button
                        type="button"
                        onClick={() => setStepsExpanded((s) => !s)}
                        className="inline-flex items-center gap-1 text-[11px] font-bold text-sky-700 hover:underline"
                      >
                        {stepsExpanded ? (
                          <ChevronUp className="h-3.5 w-3.5" />
                        ) : (
                          <ChevronDown className="h-3.5 w-3.5" />
                        )}
                        Turn-by-Turn ({activeRoute.steps.length} steps)
                      </button>
                      <a
                        href={buildGoogleMapsEvUrl(routeDest.label, routeDest.address, routeSource)}
                        target="_blank"
                        rel="noreferrer"
                        className="inline-flex items-center gap-1 text-[11px] font-bold text-emerald-700 hover:underline"
                      >
                        <ExternalLink className="h-3 w-3" />
                        Open in Google Maps App
                      </a>
                    </div>

                    {stepsExpanded && activeRoute.steps.length > 0 && (
                      <ol
                        aria-label="Turn-by-turn directions"
                        className="max-h-44 space-y-1 overflow-y-auto rounded-lg border border-sky-100 bg-white p-2 text-[11px]"
                      >
                        {activeRoute.steps.map((step, idx) => (
                          <li
                            key={`${idx}-${step.instruction}`}
                            className="flex items-start justify-between gap-2 border-b border-slate-50 pb-1 last:border-none last:pb-0"
                          >
                            <span className="font-medium text-slate-800">{step.instruction}</span>
                            <span className="shrink-0 font-mono-num text-[10px] font-bold text-slate-500">
                              {formatStepDistance(step.distanceMeters)}
                            </span>
                          </li>
                        ))}
                      </ol>
                    )}
                  </div>
                )}

                {/* Sorted Closest & Along-Route EV Stations Panel */}
                {nearbyOriginOpen && nearbyActiveOriginStations.length > 0 && (
                  <div
                    aria-label="Closest EV stations list"
                    className="mt-2.5 rounded-xl border border-emerald-200 bg-emerald-50/50 p-2"
                  >
                    <div className="flex items-center justify-between pb-1.5 text-[11px] font-bold text-emerald-900">
                      <span>Closest EV Stations near {(routeSource ?? originLocation).label}</span>
                      <button
                        type="button"
                        aria-label="Close nearby stations list"
                        onClick={() => setNearbyOriginOpen(false)}
                        className="rounded p-0.5 text-emerald-700 hover:bg-emerald-100"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    </div>
                    <ul className="max-h-44 space-y-1 overflow-y-auto">
                      {nearbyActiveOriginStations.map(({ station, distKm, onRoute }) => (
                        <li key={`near-${station.id}`}>
                          <button
                            type="button"
                            onClick={() => {
                              setRouteDest({
                                lat: station.latitude,
                                lng: station.longitude,
                                label: station.name,
                                address: station.address,
                                stationId: station.id,
                              });
                              setRouteDestQuery(station.name);
                              setSelectedStationId(station.id);
                            }}
                            className="flex w-full items-center justify-between gap-2 rounded-lg bg-white px-2.5 py-1.5 text-left text-xs shadow-2xs transition hover:bg-emerald-50"
                          >
                            <div className="min-w-0">
                              <div className="flex items-center gap-1.5">
                                <span className="truncate font-bold text-slate-900">
                                  {station.name}
                                </span>
                                {onRoute && (
                                  <span className="shrink-0 rounded-full bg-emerald-600 px-1.5 py-0.5 text-[9px] font-extrabold text-white">
                                    On Route
                                  </span>
                                )}
                              </div>
                              <div className="truncate text-[10px] text-slate-500">
                                {station.address}
                              </div>
                            </div>
                            <span className="shrink-0 font-mono-num text-[11px] font-bold text-emerald-700">
                              {distKm.toFixed(1)} km
                            </span>
                          </button>
                        </li>
                      ))}
                    </ul>
                  </div>
                )}
              </section>
            )}

            {menuOpen && (
              <div
                aria-label="Map navigation menu"
                className="mt-1.5 rounded-md border border-slate-200 bg-white p-2 shadow-xl"
              >
                <div className="flex items-center justify-between border-b border-slate-100 px-2 pb-1.5 text-[11px] font-bold tracking-wide text-slate-500 uppercase">
                  <span>Quick Controls</span>
                  <button
                    type="button"
                    aria-label="Close map menu"
                    onClick={() => setMenuOpen(false)}
                    className="rounded p-0.5 text-slate-400 hover:text-slate-700"
                  >
                    <X className="h-3.5 w-3.5" />
                  </button>
                </div>
                <div className="mt-1.5 grid gap-1 text-xs font-medium text-slate-700">
                  <button
                    type="button"
                    onClick={() => {
                      setMenuOpen(false);
                      openVehicleModal();
                    }}
                    className="flex items-center justify-between rounded px-2.5 py-1.5 text-left hover:bg-slate-50"
                  >
                    <span>Select My EV Vehicle</span>
                    <span className="text-[11px] font-semibold text-emerald-700">
                      {selectedVehicle ? selectedVehicle.model : 'Choose'}
                    </span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setLegendOpen((o) => !o);
                      setMenuOpen(false);
                    }}
                    className="flex items-center justify-between rounded px-2.5 py-1.5 text-left hover:bg-slate-50"
                  >
                    <span>{legendOpen ? 'Hide Map Legend' : 'Show Map Legend'}</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      handleClearFilters();
                      setMenuOpen(false);
                    }}
                    className="flex items-center justify-between rounded px-2.5 py-1.5 text-left text-emerald-700 hover:bg-emerald-50"
                  >
                    <span>Reset All Map Filters</span>
                  </button>
                  <div className="my-1 h-px bg-slate-100" />
                  <Link
                    to="/dashboard"
                    onClick={() => setMenuOpen(false)}
                    className="rounded px-2.5 py-1.5 hover:bg-slate-50"
                  >
                    Driver Cockpit
                  </Link>
                  <Link
                    to="/history"
                    onClick={() => setMenuOpen(false)}
                    className="rounded px-2.5 py-1.5 hover:bg-slate-50"
                  >
                    Charging History &amp; Bills
                  </Link>
                </div>
              </div>
            )}

            {dropdownOpen &&
              (isNearMeQuery(cityQuery) ||
                matchingSearchStations.length > 0 ||
                photonResults.length > 0) && (
                <ul
                  role="listbox"
                  aria-label="Global location suggestions"
                  className="mt-1.5 max-h-72 overflow-y-auto rounded-md border border-slate-200 bg-white p-1.5 shadow-xl"
                >
                  {isNearMeQuery(cityQuery) && (
                    <li>
                      <button
                        type="button"
                        role="option"
                        aria-selected={false}
                        onClick={handleSnapToLiveGpsAndSelectNearest}
                        className="mb-1 flex w-full items-start gap-2.5 rounded bg-sky-50 px-3 py-2 text-left transition hover:bg-sky-100"
                      >
                        <Crosshair className="mt-0.5 h-4 w-4 shrink-0 text-sky-600" />
                        <div className="min-w-0">
                          <div className="truncate text-xs font-bold text-sky-900">
                            Your Live GPS Location — Nearest EV Chargers
                          </div>
                          <div className="truncate text-[11px] text-sky-700">
                            Snap blue origin pin to GPS and highlight closest hubs
                          </div>
                        </div>
                      </button>
                    </li>
                  )}

                  {matchingSearchStations.map((st) => {
                    const maxKw = Math.max(0, ...st.connectors.map((c) => c.maxPowerKw));
                    return (
                      <li key={`match-st-${st.id}`}>
                        <button
                          type="button"
                          role="option"
                          aria-selected={false}
                          onClick={() => handleSelectStationSuggestion(st)}
                          className="flex w-full items-start gap-2.5 rounded px-3 py-2 text-left transition hover:bg-emerald-50"
                        >
                          <Zap className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600" />
                          <div className="min-w-0 flex-1">
                            <div className="flex items-center justify-between gap-2">
                              <span className="truncate text-xs font-bold text-slate-900">
                                {st.name}
                              </span>
                              <span className="shrink-0 font-mono-num text-[10px] font-bold text-emerald-700">
                                {maxKw} kW • {st.distanceKm.toFixed(1)} km
                              </span>
                            </div>
                            <div className="truncate text-[11px] text-slate-500">{st.address}</div>
                          </div>
                        </button>
                      </li>
                    );
                  })}

                  {photonResults.map((place) => (
                    <li key={place.id}>
                      <button
                        type="button"
                        role="option"
                        aria-selected={false}
                        onClick={() => handleSelectPhotonPlace(place)}
                        className="flex w-full items-start gap-2.5 rounded px-3 py-2 text-left transition hover:bg-slate-50"
                      >
                        <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-[#583D72]" />
                        <div className="min-w-0">
                          <div className="truncate text-xs font-bold text-slate-900">
                            {place.label}
                          </div>
                          <div className="truncate text-[11px] text-slate-500">
                            {place.subtitle}
                          </div>
                        </div>
                      </button>
                    </li>
                  ))}
                </ul>
              )}

            {/* Collapsible White 2-Column Interactive Legend Card */}
            <div className="mt-2 rounded-md border border-slate-200 bg-white shadow-md">
              <button
                type="button"
                aria-expanded={legendOpen}
                onClick={() => setLegendOpen((o) => !o)}
                className="flex w-full items-center justify-between px-3.5 py-2.5 text-xs font-bold text-slate-800"
              >
                <span className="inline-flex items-center gap-2">
                  <MapPin className="h-4 w-4 text-slate-700" />
                  <span>Legend</span>
                </span>
                {legendOpen ? (
                  <ChevronUp className="h-4 w-4 text-slate-400" />
                ) : (
                  <ChevronDown className="h-4 w-4 text-slate-400" />
                )}
              </button>
              {legendOpen && (
                <div className="grid grid-cols-2 gap-x-3 border-t border-slate-100 px-3 py-2.5 text-xs font-medium text-slate-700">
                  <div className="flex flex-col gap-2">
                    <button
                      type="button"
                      aria-pressed={legendFilters.public}
                      onClick={() => toggleLegendKey('public')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.public ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendTeardropIcon hex="#16A34A" />
                      <span>Public</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.highPower}
                      onClick={() => toggleLegendKey('highPower')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.highPower ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendTeardropIcon hex="#EA580C" />
                      <span>High Power</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.restricted}
                      onClick={() => toggleLegendKey('restricted')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.restricted ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendTeardropIcon hex="#92400E" />
                      <span>Restricted</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.inUse}
                      onClick={() => toggleLegendKey('inUse')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.inUse ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendTeardropIcon hex="#9CA3AF" />
                      <span>In Use</span>
                    </button>
                  </div>

                  <div className="flex flex-col gap-2">
                    <button
                      type="button"
                      aria-pressed={legendFilters.underRepair}
                      onClick={() => toggleLegendKey('underRepair')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.underRepair ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendCircleIcon hex="#374151" kind="wrench" />
                      <span>Under Repair</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.residential}
                      onClick={() => toggleLegendKey('residential')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.residential ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendCircleIcon hex="#1E4E5F" kind="home" />
                      <span>Residential</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.place}
                      onClick={() => toggleLegendKey('place')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.place ? '' : 'line-through opacity-40'
                      }`}
                    >
                      <LegendCircleIcon hex="#583D72" kind="map" />
                      <span>Place</span>
                    </button>
                    <button
                      type="button"
                      aria-pressed={legendFilters.highScore}
                      onClick={() => toggleLegendKey('highScore')}
                      className={`flex items-center gap-2 rounded px-1 py-0.5 text-left transition hover:bg-slate-50 ${
                        legendFilters.highScore ? 'bg-emerald-50 font-bold text-emerald-800' : ''
                      }`}
                    >
                      <span className="inline-flex h-[18px] w-[18px] shrink-0 items-center justify-center rounded bg-[#16A34A] font-mono-num text-[10px] font-extrabold text-white">
                        10
                      </span>
                      <span>PlugScore 10</span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>

          {/* Top-Right Street / Satellite Layer Switcher + Viewport Controls */}
          <div className="absolute top-4 right-4 z-[420] flex flex-col items-end gap-2">
            <div
              role="group"
              aria-label="Map tile layer"
              className="flex rounded-xl border border-slate-200 bg-white/95 p-1 shadow-md backdrop-blur"
            >
              <button
                type="button"
                onClick={() => setMapLayer('street')}
                className={`rounded-lg px-2.5 py-1 text-xs font-bold transition ${
                  mapLayer === 'street'
                    ? 'bg-emerald-600 text-white shadow-xs'
                    : 'text-slate-600 hover:bg-slate-100'
                }`}
              >
                Street
              </button>
              <button
                type="button"
                onClick={() => setMapLayer('satellite')}
                className={`rounded-lg px-2.5 py-1 text-xs font-bold transition ${
                  mapLayer === 'satellite'
                    ? 'bg-sky-600 text-white shadow-xs'
                    : 'text-slate-600 hover:bg-slate-100'
                }`}
              >
                Satellite
              </button>
            </div>

            <div className="flex flex-col gap-1.5 rounded-xl border border-slate-200 bg-white/95 p-1.5 shadow-md backdrop-blur">
              <button
                type="button"
                aria-label="Locate Me"
                title="Locate Me"
                onClick={() => triggerLocateMe(false)}
                className={`flex h-8 w-8 items-center justify-center rounded-lg transition ${
                  gpsLoading
                    ? 'bg-sky-50 text-sky-600'
                    : 'text-sky-700 hover:bg-sky-50 hover:text-sky-800'
                }`}
              >
                {gpsLoading ? (
                  <Loader2 className="h-4 w-4 animate-spin" />
                ) : (
                  <Crosshair className="h-4 w-4" />
                )}
              </button>
              <div className="my-0.5 h-px bg-slate-100" />
              <button
                type="button"
                aria-label="Zoom in map"
                onClick={() => {
                  setMapZoom((z) => Math.min(19, z + 1));
                  mapRef.current?.zoomIn?.();
                }}
                className="flex h-8 w-8 items-center justify-center rounded-lg text-slate-700 hover:bg-slate-100"
              >
                <Plus className="h-4 w-4" />
              </button>
              <button
                type="button"
                aria-label="Zoom out map"
                onClick={() => {
                  setMapZoom((z) => Math.max(3, z - 1));
                  mapRef.current?.zoomOut?.();
                }}
                className="flex h-8 w-8 items-center justify-center rounded-lg text-slate-700 hover:bg-slate-100"
              >
                <Minus className="h-4 w-4" />
              </button>
            </div>
          </div>

          {!exploreQuery.isLoading &&
            !exploreQuery.isError &&
            areaMatchingStations.length > 0 &&
            filteredStations.length === 0 && (
              <div className="absolute bottom-14 left-4 z-[420] flex items-center gap-3 rounded-2xl border border-slate-200 bg-white/95 px-4 py-2.5 text-xs shadow-lg backdrop-blur">
                <span className="font-semibold text-slate-700">
                  No charging hubs match filters in this area.
                </span>
                <button
                  type="button"
                  onClick={handleClearFilters}
                  className="rounded-lg bg-emerald-600 px-2.5 py-1 font-bold text-white hover:bg-emerald-700"
                >
                  Reset Filters
                </button>
              </div>
            )}

          {/* Left-Docked Collapsible Slide-Over Station Drawer */}
          {selectedStation &&
            (drawerCollapsed ? (
              <aside
                aria-label="Selected station drawer"
                className="absolute bottom-4 left-4 z-[430] flex items-center gap-3 rounded-2xl border border-slate-200 bg-white/95 px-3.5 py-2.5 shadow-xl backdrop-blur"
              >
                <span className="rounded-md bg-emerald-600 px-1.5 py-0.5 font-mono-num text-xs font-extrabold text-white">
                  {getPlugScore(selectedStation.id, selectedStation.freeSlots)}
                </span>
                <div className="max-w-[170px]">
                  <div className="truncate text-xs font-bold text-slate-900">
                    {selectedStation.name}
                  </div>
                  <div className="font-mono-num text-[11px] text-slate-500">
                    {selectedStation.freeSlots} free • ₹
                    {selectedStation.quotedPricePerKwh.toFixed(0)}/kWh
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => navigate(`/stations/${selectedStation.id}?action=book`)}
                  className="rounded-lg bg-emerald-600 px-2.5 py-1 text-[11px] font-bold text-white hover:bg-emerald-700"
                >
                  Book Slot
                </button>
                <button
                  type="button"
                  aria-label="Expand station drawer"
                  onClick={() => setDrawerCollapsed(false)}
                  className="rounded-lg border border-slate-200 bg-slate-50 p-1 text-slate-600 hover:bg-slate-100"
                >
                  <ChevronRight className="h-4 w-4" />
                </button>
                <button
                  type="button"
                  aria-label="Close station drawer"
                  onClick={() => setSelectedStationId(null)}
                  className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
                >
                  <X className="h-4 w-4" />
                </button>
              </aside>
            ) : (
              <aside
                aria-label="Selected station drawer"
                className="absolute inset-y-0 left-0 z-[430] flex w-full max-w-[356px] flex-col overflow-y-auto border-r border-slate-200 bg-white shadow-2xl"
              >
                <div className="relative flex h-40 shrink-0 flex-col justify-between overflow-hidden bg-slate-100 p-4 text-white">
                  <img
                    src="/assets/station-hub-banner.png"
                    alt={`${selectedStation.name} charging plaza`}
                    className="absolute inset-0 h-full w-full object-cover object-center"
                  />
                  <div className="pointer-events-none absolute inset-0 bg-gradient-to-t from-slate-950/80 via-slate-900/25 to-slate-950/35" />

                  <div className="relative z-10 flex items-center justify-between">
                    <span className="inline-flex items-center gap-1 rounded-full border border-white/25 bg-white/20 px-2.5 py-0.5 text-[11px] font-semibold backdrop-blur-md">
                      <Clock className="h-3 w-3 text-emerald-300" />
                      Open 24/7
                    </span>
                    <div className="flex items-center gap-1.5">
                      <button
                        type="button"
                        onClick={() => setDrawerCollapsed(true)}
                        aria-label="Collapse station drawer"
                        className="rounded-full bg-black/40 p-1 text-white backdrop-blur hover:bg-black/60"
                      >
                        <ChevronLeft className="h-4 w-4" />
                      </button>
                      <button
                        type="button"
                        onClick={() => setSelectedStationId(null)}
                        aria-label="Close station drawer"
                        className="rounded-full bg-black/40 p-1 text-white backdrop-blur hover:bg-black/60"
                      >
                        <X className="h-4 w-4" />
                      </button>
                    </div>
                  </div>
                  <div className="relative z-10 flex items-end justify-between gap-2">
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="rounded-md bg-emerald-500 px-2 py-0.5 font-mono-num text-xs font-extrabold text-white shadow-xs">
                          {getPlugScore(selectedStation.id, selectedStation.freeSlots)}
                        </span>
                        <span className="text-[11px] font-semibold text-emerald-100">
                          {selectedStation.operatorName}
                        </span>
                      </div>
                      <h3 className="mt-1 font-display text-lg leading-tight font-bold">
                        {selectedStation.name}
                      </h3>
                      {onRouteStationDistances.has(selectedStation.id) && (
                        <span className="mt-1 inline-flex items-center rounded-full bg-emerald-500 px-2 py-0.5 text-[10px] font-extrabold text-white">
                          On Route • Within 1.5 km
                        </span>
                      )}
                    </div>
                  </div>
                </div>

                {/* Quick Action Bar */}
                <div className="grid grid-cols-4 gap-1.5 border-b border-slate-100 bg-slate-50 p-3">
                  <button
                    type="button"
                    onClick={() => navigate(`/stations/${selectedStation.id}?action=book`)}
                    className="flex flex-col items-center gap-1 rounded-xl bg-emerald-600 px-1.5 py-2 text-[11px] font-bold text-white shadow-xs transition hover:bg-emerald-700"
                  >
                    <CalendarClock className="h-4 w-4" />
                    Book Slot
                  </button>
                  <button
                    type="button"
                    onClick={() => navigate(`/stations/${selectedStation.id}?action=start`)}
                    className="flex flex-col items-center gap-1 rounded-xl bg-sky-600 px-1.5 py-2 text-[11px] font-bold text-white shadow-xs transition hover:bg-sky-700"
                  >
                    <BatteryCharging className="h-4 w-4" />
                    Start
                  </button>
                  <button
                    type="button"
                    aria-label="Start route to station"
                    onClick={() => handleStartRouteToStation(selectedStation)}
                    className="flex flex-col items-center gap-1 rounded-xl border border-sky-200 bg-white px-1.5 py-2 text-[11px] font-bold text-sky-700 transition hover:bg-sky-50"
                  >
                    <Navigation className="h-4 w-4 text-sky-600" />
                    Directions
                  </button>
                  <Link
                    to={`/stations/${selectedStation.id}`}
                    className="flex flex-col items-center gap-1 rounded-xl border border-slate-200 bg-white px-1.5 py-2 text-[11px] font-bold text-slate-700 transition hover:bg-slate-100"
                  >
                    <Box className="h-4 w-4 text-emerald-600" />
                    3D Bay
                  </Link>
                </div>

                {/* Address, Availability Bar, Tariff & Plug Breakdown */}
                <div className="space-y-4 p-4">
                  <div className="flex items-start justify-between gap-2 text-xs text-slate-600">
                    <div className="flex items-start gap-2">
                      <MapPin className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600" />
                      <div>
                        <p className="font-medium text-slate-800">{selectedStation.address}</p>
                        <p className="mt-0.5 font-mono-num text-[11px] text-slate-500">
                          {selectedStation.distanceKm.toFixed(1)} km away •{' '}
                          {selectedStation.liveAvailabilityStatus} ({selectedStation.freeSlots}{' '}
                          free)
                        </p>
                      </div>
                    </div>
                    <a
                      href={buildGoogleMapsEvUrl(selectedStation.name, selectedStation.address)}
                      target="_blank"
                      rel="noreferrer"
                      aria-label="Open Google Maps directions"
                      className="rounded-lg border border-slate-200 p-1.5 text-slate-600 hover:bg-slate-50"
                    >
                      <Navigation className="h-3.5 w-3.5" />
                    </a>
                  </div>

                  {/* Bay Availability Bar */}
                  {(() => {
                    const totalBays = Math.max(
                      selectedStation.freeSlots,
                      selectedStation.connectors.reduce((s, c) => s + c.chargerCount, 0) || 1,
                    );
                    const pct = Math.round((selectedStation.freeSlots / totalBays) * 100);
                    return (
                      <div className="h-1.5 w-full overflow-hidden rounded-full bg-slate-100">
                        <div
                          className="h-full rounded-full bg-emerald-500 transition-all duration-300"
                          style={{ width: `${pct}%` }}
                        />
                      </div>
                    );
                  })()}

                  <div className="rounded-xl border border-slate-200 bg-slate-50 p-3">
                    <div className="flex items-center justify-between">
                      <span className="text-xs font-semibold text-slate-500">
                        Quoted Energy Rate
                      </span>
                      <span className="font-mono-num text-base font-extrabold text-slate-900">
                        ₹{selectedStation.quotedPricePerKwh.toFixed(2)}/kWh
                      </span>
                    </div>
                    <div className="mt-1 flex items-center justify-between text-[11px] text-slate-500">
                      <span>Est. 20 kWh session (incl. GST)</span>
                      <span className="font-mono-num font-semibold text-slate-700">
                        ₹{selectedStation.estimatedTotalAmount.toFixed(2)}
                      </span>
                    </div>
                  </div>

                  <div>
                    <h4 className="text-xs font-bold tracking-wider text-slate-500 uppercase">
                      Plugs ({selectedStation.connectors.length})
                    </h4>
                    <div className="mt-2 space-y-2">
                      {selectedStation.connectors.map((c) => (
                        <div
                          key={`${c.connectorType}-${c.maxPowerKw}`}
                          className="flex items-center justify-between rounded-xl border border-slate-200 bg-white px-3 py-2.5 text-xs"
                        >
                          <div className="flex items-center gap-2">
                            <PlugZap className="h-4 w-4 text-emerald-600" />
                            <div>
                              <div className="font-bold text-slate-900">
                                {formatConnectorLabel(c.connectorType)}
                              </div>
                              <div className="text-[11px] text-slate-500">
                                {selectedStation.operatorName}
                              </div>
                            </div>
                          </div>
                          <div className="text-right">
                            <div className="font-mono-num font-bold text-sky-700">
                              {c.maxPowerKw} kW
                            </div>
                            <div className="text-[11px] text-slate-500">
                              {c.chargerCount} bay{c.chargerCount > 1 ? 's' : ''}
                            </div>
                          </div>
                        </div>
                      ))}
                    </div>
                  </div>

                  {/* Recent Driver Check-Ins */}
                  <div>
                    <div className="flex items-center justify-between">
                      <h4 className="text-xs font-bold tracking-wider text-slate-500 uppercase">
                        Recent Check-Ins
                      </h4>
                      <button
                        type="button"
                        onClick={openVehicleModal}
                        className="text-[11px] font-semibold text-emerald-700 hover:underline"
                      >
                        Switch EV
                      </button>
                    </div>
                    <div className="mt-2 space-y-2">
                      {getRecentCheckIns(selectedStation.name).map((chk) => (
                        <div
                          key={chk.id}
                          className="rounded-xl border border-slate-100 bg-slate-50 p-2.5 text-xs"
                        >
                          <div className="flex items-center justify-between">
                            <span className="font-bold text-slate-800">{chk.driverName}</span>
                            <span className="text-[10px] text-slate-400">{chk.dateLabel}</span>
                          </div>
                          <div className="mt-0.5 text-[11px] font-medium text-emerald-700">
                            {chk.vehicleName} • Verified Charge
                          </div>
                          <p className="mt-1 text-[11px] text-slate-600">{chk.comment}</p>
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              </aside>
            ))}

          {/* Bottom-Right Filter Status Pill */}
          <div className="absolute right-4 bottom-4 z-[420] rounded-xl border border-slate-200 bg-white/95 px-3 py-1.5 font-mono-num text-xs font-semibold text-slate-700 shadow-md backdrop-blur">
            {filteredStations.length} EV stations shown near {originLocation.label}
            {hiddenCount > 0 ? ` • ${hiddenCount} hidden by filters` : ''}
          </div>
        </div>
      ) : (
        /* Responsive Card Grid List View */
        <div className="flex-1 overflow-y-auto">
          <div className="mx-auto max-w-[1600px] space-y-4 px-4 py-5 sm:px-6 lg:px-8">
            <div className="flex items-center justify-between text-xs text-slate-500">
              <span className="font-mono-num font-semibold">
                {filteredStations.length} EV stations shown near {originLocation.label}
                {hiddenCount > 0 ? ` • ${hiddenCount} hidden by filters` : ''}
              </span>
            </div>
            {filteredStations.length === 0 ? (
              <div className="vg-card flex flex-col items-center justify-center rounded-2xl p-10 text-center">
                <MapPin className="h-10 w-10 text-slate-300" />
                <h3 className="mt-3 text-base font-bold text-slate-900">
                  No charging hubs match filters
                </h3>
                <button
                  type="button"
                  onClick={handleClearFilters}
                  className="vg-press mt-4 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-bold text-white hover:bg-emerald-700"
                >
                  Reset Filters
                </button>
              </div>
            ) : (
              <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
                {filteredStations.map((st) => {
                  return (
                    <div
                      key={st.id}
                      className="vg-card vg-tilt-card group flex flex-col justify-between overflow-hidden rounded-2xl"
                    >
                      <StationNetworkBanner
                        station={st}
                        onRoute={onRouteStationDistances.has(st.id)}
                        selectedVehicle={selectedVehicle}
                      />

                      <div className="flex flex-1 flex-col justify-between p-4">
                        <div>
                          <span className="text-xs font-semibold text-slate-500">
                            {st.operatorName}
                          </span>
                          <h3 className="mt-0.5 font-display text-base font-bold text-slate-900">
                            {st.name}
                          </h3>
                          <p className="text-xs text-slate-500">{st.address}</p>

                          <div className="mt-3 flex flex-wrap gap-1.5">
                            {st.connectors.map((c) => (
                              <span
                                key={c.connectorType}
                                className="rounded-lg bg-slate-100 px-2 py-0.5 text-[11px] font-semibold text-slate-700"
                              >
                                {formatConnectorLabel(c.connectorType)} • {c.maxPowerKw} kW
                              </span>
                            ))}
                          </div>
                        </div>

                        <div className="mt-4 flex items-center justify-between gap-2 border-t border-slate-100 pt-3">
                          <div>
                            <span className="font-mono-num text-sm font-extrabold text-slate-900">
                              ₹{st.quotedPricePerKwh.toFixed(2)}
                            </span>
                            <span className="text-xs text-slate-500">/kWh</span>
                          </div>
                          <div className="flex items-center gap-1.5">
                            <button
                              type="button"
                              aria-label={`Directions to ${st.name}`}
                              onClick={() => handleStartRouteToStation(st)}
                              className="vg-press inline-flex items-center gap-1 rounded-xl border border-sky-200 bg-sky-50 px-2.5 py-1.5 text-xs font-bold text-sky-700 hover:bg-sky-100"
                            >
                              <Navigation className="h-3.5 w-3.5" />
                              Directions
                            </button>
                            <Link
                              to={`/stations/${st.id}`}
                              className="vg-press rounded-xl bg-emerald-600 px-3 py-1.5 text-xs font-bold text-white hover:bg-emerald-700"
                            >
                              Inspect &amp; Book
                            </Link>
                          </div>
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
