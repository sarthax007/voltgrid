import type { VehiclePreset } from '../api/types';

export const DEFAULT_FALLBACK_BANNER = '/banners/statiq-solar-canopy.jpg';

export const STATION_BANNER_POOL = [
  '/banners/tata-power-dc-hub.jpg',
  '/banners/ather-grid-plaza.jpg',
  '/banners/statiq-solar-canopy.jpg',
  '/banners/chargezone-highway-hub.jpg',
  '/banners/jiobp-pulse-forecourt.jpg',
  '/banners/bijlify-municipal-hub.jpg',
  '/banners/bolt-earth-street-point.jpg',
  '/banners/mall-underground-ev-bay.jpg',
  '/banners/corporate-techpark-ev.jpg',
  '/banners/samkuev-campus-hub.jpg',
  '/banners/night-express-supercharger.jpg',
  '/banners/coastal-metro-ev-hub.jpg',
  '/banners/cafe-destination-charger.jpg',
  '/banners/rooftop-solar-microgrid.jpg',
] as const;

export interface NetworkBranding {
  label: string;
  monogram: string;
  badgeClass: string;
}

export function resolveNetworkBranding(
  operatorName: string,
  stationName: string,
  maxKw: number,
): NetworkBranding {
  const combined = `${operatorName} ${stationName}`.toLowerCase();
  if (combined.includes('tata')) {
    return {
      label: 'Tata Power EZ',
      monogram: 'EZ',
      badgeClass: 'border-sky-300/40 bg-sky-500/35 text-white',
    };
  }
  if (combined.includes('ather')) {
    return {
      label: 'Ather Grid',
      monogram: 'AG',
      badgeClass: 'border-emerald-300/40 bg-emerald-500/35 text-white',
    };
  }
  if (combined.includes('statiq')) {
    return {
      label: 'Statiq',
      monogram: 'SQ',
      badgeClass: 'border-cyan-300/40 bg-cyan-500/35 text-white',
    };
  }
  if (combined.includes('chargezone')) {
    return {
      label: 'ChargeZone',
      monogram: 'CZ',
      badgeClass: 'border-violet-300/40 bg-violet-500/35 text-white',
    };
  }
  if (combined.includes('jio-bp') || combined.includes('jiobp') || combined.includes('jio bp')) {
    return {
      label: 'Jio-bp pulse',
      monogram: 'JP',
      badgeClass: 'border-lime-300/40 bg-lime-600/40 text-white',
    };
  }
  if (combined.includes('bijlify') || combined.includes('pmc')) {
    return {
      label: 'Bijlify / PMC',
      monogram: 'BJ',
      badgeClass: 'border-teal-300/40 bg-teal-500/35 text-white',
    };
  }
  if (combined.includes('bolt')) {
    return {
      label: 'Bolt.Earth',
      monogram: 'BE',
      badgeClass: 'border-amber-300/40 bg-amber-500/40 text-white',
    };
  }
  if (combined.includes('samkuev')) {
    return {
      label: 'Samkuev',
      monogram: 'SK',
      badgeClass: 'border-emerald-300/40 bg-slate-800/60 text-white',
    };
  }
  if (maxKw >= 100) {
    return {
      label: operatorName || 'Ultra-Fast Hub',
      monogram: 'DC',
      badgeClass: 'border-orange-300/40 bg-orange-500/40 text-white',
    };
  }
  return {
    label: operatorName || 'Public EV Hub',
    monogram: 'EV',
    badgeClass: 'border-white/30 bg-slate-900/55 text-white',
  };
}

export function getPowerClassLabel(maxKw: number): 'ULTRA-FAST DC' | 'FAST DC' | 'AC HUB' {
  if (maxKw >= 100) {
    return 'ULTRA-FAST DC';
  }
  if (maxKw >= 30) {
    return 'FAST DC';
  }
  return 'AC HUB';
}

function stableStationHash(stationId: number, stationName: string): number {
  let h = Math.abs(Math.imul(stationId ^ 0x9e3779b9, 2654435761)) >>> 0;
  for (let i = 0; i < stationName.length; i += 1) {
    h = Math.imul(h ^ stationName.charCodeAt(i), 16777619) >>> 0;
  }
  return h;
}

export function selectStationBanner(station: {
  id: number;
  name: string;
  address: string;
  operatorName: string;
  connectors?: Array<{ maxPowerKw: number }>;
}): string {
  const brand = `${station.operatorName} ${station.name}`.toLowerCase();
  const context = `${station.name} ${station.address}`.toLowerCase();
  const maxKw = Math.max(0, ...(station.connectors?.map((c) => c.maxPowerKw) ?? []));

  const candidates: string[] = [];

  // 1. Operator brand primaries
  if (brand.includes('tata')) {
    candidates.push('/banners/tata-power-dc-hub.jpg', '/banners/night-express-supercharger.jpg');
  } else if (brand.includes('ather')) {
    candidates.push('/banners/ather-grid-plaza.jpg', '/banners/cafe-destination-charger.jpg');
  } else if (brand.includes('statiq')) {
    candidates.push('/banners/statiq-solar-canopy.jpg', '/banners/rooftop-solar-microgrid.jpg');
  } else if (brand.includes('chargezone')) {
    candidates.push(
      '/banners/chargezone-highway-hub.jpg',
      '/banners/night-express-supercharger.jpg',
    );
  } else if (brand.includes('jio-bp') || brand.includes('jiobp') || brand.includes('jio bp')) {
    candidates.push('/banners/jiobp-pulse-forecourt.jpg', '/banners/coastal-metro-ev-hub.jpg');
  } else if (brand.includes('bijlify') || brand.includes('pmc')) {
    candidates.push('/banners/bijlify-municipal-hub.jpg', '/banners/corporate-techpark-ev.jpg');
  } else if (brand.includes('bolt')) {
    candidates.push(
      '/banners/bolt-earth-street-point.jpg',
      '/banners/cafe-destination-charger.jpg',
    );
  } else if (brand.includes('samkuev')) {
    candidates.push('/banners/samkuev-campus-hub.jpg', '/banners/rooftop-solar-microgrid.jpg');
  }

  // 2. Location context matches enrich the pool so adjacent same-brand hubs vary naturally
  if (/(mall|palladium|inorbit|viviana|phoenix|grand central|shopping)/i.test(context)) {
    candidates.push('/banners/mall-underground-ev-bay.jpg');
  }
  if (/(highway|expressway|hwy|bypass|food mall|toll|corridor)/i.test(context)) {
    candidates.push(
      '/banners/chargezone-highway-hub.jpg',
      '/banners/night-express-supercharger.jpg',
    );
  }
  if (
    /(it park|tech\s*park|campus|midc|corporate|cyber hub|hitec|itpl|hinjewadi|college)/i.test(
      context,
    )
  ) {
    candidates.push('/banners/corporate-techpark-ev.jpg', '/banners/samkuev-campus-hub.jpg');
  }
  if (/(mumbai|bkc|bandra|worli|colaba|nariman|marine|omr)/i.test(context)) {
    candidates.push('/banners/coastal-metro-ev-hub.jpg');
  }
  if (/(cafe|bistro|courtyard|hotel|resort|club)/i.test(context)) {
    candidates.push('/banners/cafe-destination-charger.jpg');
  }
  if (maxKw >= 100) {
    candidates.push(
      '/banners/night-express-supercharger.jpg',
      '/banners/rooftop-solar-microgrid.jpg',
    );
  }

  const deduped = Array.from(
    new Set(candidates.length > 0 ? candidates : [...STATION_BANNER_POOL]),
  );
  // Ensure at least 2 distinct photos in pool so same-operator adjacent hubs differ visually
  if (deduped.length < 2) {
    deduped.push('/banners/rooftop-solar-microgrid.jpg');
  }

  const hash = stableStationHash(station.id, station.name);
  return deduped[hash % deduped.length] ?? DEFAULT_FALLBACK_BANNER;
}

export function formatEstChargeTime(
  stationPeakKw: number,
  selectedVehicle: VehiclePreset | null,
): string {
  const effectiveStationKw = stationPeakKw > 0 ? stationPeakKw : 7.4;
  const batteryKwh = selectedVehicle?.batteryKwh ?? 45.0;
  const vehicleMaxKw = selectedVehicle?.maxChargeKw ?? 50.0;
  const realWorldKw = Math.max(1.2, Math.min(effectiveStationKw, vehicleMaxKw) * 0.88);
  // Quick top-up benchmark (half pack: ~30% -> 80% SoC)
  const topUpKwh = batteryKwh * 0.5;
  const rawMinutes = Math.max(10, Math.round((topUpKwh / realWorldKw) * 60));
  if (rawMinutes >= 120) {
    const hours = Math.floor(rawMinutes / 60);
    const remMins = rawMinutes % 60;
    return remMins > 0 ? `~${hours}h ${remMins}m` : `~${hours} hr`;
  }
  return `~${rawMinutes} min`;
}
