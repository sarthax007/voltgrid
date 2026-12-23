import { useEffect, useMemo, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  ArrowRight,
  BatteryCharging,
  Bike,
  Car,
  Check,
  Filter,
  Leaf,
  Plug,
  Search,
  Trash2,
  X,
  Zap,
} from 'lucide-react';
import type { VehicleCategory, VehiclePreset } from '../../api/types';
import { useToast } from '../../context/toastContext';
import { useVehicle } from '../../context/vehicleContext';
import { EV_GARAGE_VEHICLES, formatConnectorLabel } from '../../data/evVehicles';
import { VehicleShowroom3D } from '../three/VehicleShowroom3D';

function computeFastChargeWindow(vehicle: VehiclePreset): {
  minutes: number;
  barPercent: number;
  modeLabel: 'DC' | 'AC';
} {
  const isDc = vehicle.maxChargeKw >= 20;
  const energyFor70Pct = vehicle.batteryKwh * 0.7;
  const effectiveAvgKw = Math.max(0.5, vehicle.maxChargeKw * (isDc ? 0.76 : 0.9));
  const minutes = Math.max(8, Math.round((energyFor70Pct / effectiveAvgKw) * 60));
  const barPercent = Math.min(
    94,
    Math.max(28, Math.round((vehicle.maxChargeKw / (vehicle.maxChargeKw + 35)) * 100)),
  );
  return { minutes, barPercent, modeLabel: isDc ? 'DC' : 'AC' };
}

function splitHighlightedModel(make: string, model: string): { main: string; accent: string } {
  const evDotIdx = model.toLowerCase().indexOf('.ev');
  if (evDotIdx > 0) {
    return {
      main: `${make} ${model.slice(0, evDotIdx)}`,
      accent: model.slice(evDotIdx),
    };
  }
  const parts = model.trim().split(/\s+/);
  if (parts.length > 1) {
    const last = parts.pop() ?? '';
    return {
      main: `${make} ${parts.join(' ')} `,
      accent: last,
    };
  }
  return { main: `${make} `, accent: model };
}

export function VehicleSelectorModal() {
  const {
    selectedVehicle,
    selectVehicle,
    autoFilterCompatible,
    setAutoFilterCompatible,
    isModalOpen,
    closeVehicleModal,
  } = useVehicle();
  const { pushToast } = useToast();

  const [draftId, setDraftId] = useState<string>(selectedVehicle?.id ?? EV_GARAGE_VEHICLES[0].id);
  const [searchQuery, setSearchQuery] = useState('');
  const [categoryFilter, setCategoryFilter] = useState<'ALL' | VehicleCategory>('ALL');

  useEffect(() => {
    if (isModalOpen) {
      setDraftId(selectedVehicle?.id ?? EV_GARAGE_VEHICLES[0].id);
      setSearchQuery('');
      setCategoryFilter('ALL');
    }
  }, [isModalOpen, selectedVehicle?.id]);

  useEffect(() => {
    if (!isModalOpen) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        closeVehicleModal();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [isModalOpen, closeVehicleModal]);

  const filteredVehicles = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return EV_GARAGE_VEHICLES.filter((v) => {
      if (categoryFilter !== 'ALL' && v.category !== categoryFilter) {
        return false;
      }
      if (!q) return true;
      const combined = `${v.make} ${v.model} ${v.trim} ${v.category}`.toLowerCase();
      return (
        combined.includes(q) ||
        v.plugs.some((p) => formatConnectorLabel(p).toLowerCase().includes(q))
      );
    });
  }, [searchQuery, categoryFilter]);

  const activePreset = useMemo(
    () =>
      EV_GARAGE_VEHICLES.find((v) => v.id === draftId) ?? selectedVehicle ?? EV_GARAGE_VEHICLES[0],
    [draftId, selectedVehicle],
  );

  if (!isModalOpen) return null;

  const chargeStats = computeFastChargeWindow(activePreset);
  const titleParts = splitHighlightedModel(activePreset.make, activePreset.model);
  const ringCircumference = 2 * Math.PI * 19;
  const ringDashOffset = ringCircumference * (1 - chargeStats.barPercent / 100);

  const handleSave = () => {
    selectVehicle(activePreset);
    closeVehicleModal();
    pushToast({
      kind: 'success',
      title: `${activePreset.make} ${activePreset.model} saved`,
      description: `Compatible plugs: ${activePreset.plugs.map(formatConnectorLabel).join(', ')}.`,
    });
  };

  const handleClear = () => {
    selectVehicle(null);
    setAutoFilterCompatible(false);
    closeVehicleModal();
    pushToast({
      kind: 'info',
      title: 'Vehicle profile cleared',
      description: 'Showing all chargers regardless of connector type.',
    });
  };

  return createPortal(
    <div
      className="fixed inset-0 z-[9999] flex items-center justify-center bg-slate-950/45 p-3 backdrop-blur-md sm:p-5"
      role="dialog"
      aria-modal="true"
      aria-label="My EV Vehicle Selector"
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          closeVehicleModal();
        }
      }}
    >
      <div className="grid max-h-[92vh] w-full max-w-[1080px] grid-cols-1 overflow-y-auto rounded-3xl bg-white shadow-[0_32px_90px_rgba(15,23,42,0.28)] ring-1 ring-slate-200/80 lg:grid-cols-[430px_minmax(0,1fr)] lg:overflow-hidden">
        {/* LEFT COLUMN — Mint-Tinted Interactive 3D VoltGrid Showroom */}
        <div className="relative flex flex-col justify-between bg-gradient-to-b from-[#e4f5ed] via-[#eef9f4] to-[#e1f3eb] p-5 sm:p-6">
          {/* Top Brand Header */}
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-emerald-600 text-white shadow-[0_6px_16px_rgba(5,150,105,0.32)]">
                <Zap className="h-4.5 w-4.5 fill-white" />
              </div>
              <span className="text-lg font-extrabold tracking-tight text-slate-900">
                Volt<span className="text-emerald-600">Grid</span>
              </span>
              <span className="h-4 w-px bg-emerald-300/80" />
              <span className="rounded-full border border-emerald-200/90 bg-white/85 px-3 py-0.5 text-xs font-semibold text-emerald-700 shadow-2xs">
                EV Garage
              </span>
            </div>
            <span className="rounded-full bg-white/80 px-2.5 py-0.5 text-[11px] font-semibold text-slate-600 ring-1 ring-emerald-200/70">
              {activePreset.category}
            </span>
          </div>

          {/* Dynamic Model Title + Tagline */}
          <div className="mt-4">
            <h2 className="text-2xl font-extrabold tracking-tight text-slate-900 sm:text-[26px]">
              {titleParts.main}
              <span className="text-emerald-600">{titleParts.accent}</span>
            </h2>
            <p className="mt-0.5 text-xs font-medium text-slate-600 sm:text-sm">
              {activePreset.tagline}
            </p>

            {/* 3 Dynamic Spec Pills */}
            <div className="mt-3.5 grid grid-cols-3 gap-2">
              <div className="flex items-center gap-2 rounded-2xl border border-white/95 bg-white/85 px-2.5 py-2 shadow-2xs backdrop-blur-xs">
                <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600">
                  <BatteryCharging className="h-4 w-4" />
                </div>
                <div className="min-w-0">
                  <div className="truncate text-xs font-extrabold tabular-nums text-slate-900">
                    {activePreset.batteryKwh} kWh
                  </div>
                  <div className="text-[10px] font-medium text-slate-500">Battery</div>
                </div>
              </div>

              <div className="flex items-center gap-2 rounded-2xl border border-white/95 bg-white/85 px-2.5 py-2 shadow-2xs backdrop-blur-xs">
                <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600">
                  <Zap className="h-4 w-4" />
                </div>
                <div className="min-w-0">
                  <div className="truncate text-xs font-extrabold tabular-nums text-slate-900">
                    {activePreset.maxChargeKw} kW
                  </div>
                  <div className="text-[10px] font-medium text-slate-500">Fast Charge</div>
                </div>
              </div>

              <div className="flex items-center gap-2 rounded-2xl border border-white/95 bg-white/85 px-2.5 py-2 shadow-2xs backdrop-blur-xs">
                <div className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600">
                  <Plug className="h-4 w-4" />
                </div>
                <div className="min-w-0">
                  <div className="truncate text-xs font-extrabold text-slate-900">
                    {formatConnectorLabel(activePreset.plugs[0] ?? 'CCS2')}
                  </div>
                  <div className="text-[10px] font-medium text-slate-500">Connector</div>
                </div>
              </div>
            </div>
          </div>

          {/* Interactive 3D Showroom Stage */}
          <div className="my-2">
            <VehicleShowroom3D vehicle={activePreset} />
          </div>

          {/* Bottom Estimated Charging Time Card */}
          <div className="flex items-center justify-between gap-3 rounded-2xl border border-white/95 bg-white/90 px-3.5 py-3 shadow-[0_10px_28px_-10px_rgba(6,95,70,0.16)] backdrop-blur-xs">
            <div className="flex min-w-0 flex-1 items-center gap-3">
              {/* Circular SVG Progress Ring */}
              <div className="relative flex h-12 w-12 shrink-0 items-center justify-center">
                <svg className="h-12 w-12 -rotate-90" viewBox="0 0 48 48">
                  <circle cx="24" cy="24" r="19" stroke="#dcfce7" strokeWidth="4.5" fill="none" />
                  <circle
                    cx="24"
                    cy="24"
                    r="19"
                    stroke="#059669"
                    strokeWidth="4.5"
                    strokeLinecap="round"
                    fill="none"
                    strokeDasharray={ringCircumference}
                    strokeDashoffset={ringDashOffset}
                    className="transition-all duration-500 ease-out"
                  />
                </svg>
                <Zap className="absolute h-4 w-4 fill-emerald-600 text-emerald-600" />
              </div>

              <div className="min-w-0 flex-1">
                <div className="flex items-center justify-between gap-1 text-[11px] font-semibold text-slate-500">
                  <span>Estimated Charging Time</span>
                </div>
                <div className="mt-0.5 flex flex-wrap items-baseline gap-x-1.5 text-slate-900">
                  <span className="text-base font-extrabold tabular-nums">
                    ~ {chargeStats.minutes} min
                  </span>
                  <span className="text-[11px] font-semibold text-slate-500 tabular-nums">
                    10% → 80% Fast Charge on {activePreset.maxChargeKw} kW {chargeStats.modeLabel}
                  </span>
                </div>
                <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full bg-slate-100">
                  <div
                    className="h-full rounded-full bg-gradient-to-r from-emerald-600 to-teal-400 transition-all duration-500"
                    style={{ width: `${chargeStats.barPercent}%` }}
                  />
                </div>
              </div>
            </div>

            <div className="hidden shrink-0 flex-col items-center border-l border-emerald-100 pl-3 text-center sm:flex">
              <Leaf className="h-4 w-4 text-emerald-600" />
              <span className="mt-0.5 text-[10px] font-semibold leading-tight text-slate-600">
                Lower
                <br />
                Carbon Footprint
              </span>
            </div>
          </div>
        </div>

        {/* RIGHT COLUMN — White Searchable 2-Column EV Picker */}
        <div className="flex min-h-0 flex-col bg-white p-5 sm:p-6">
          {/* Header */}
          <div className="flex items-center justify-between gap-3 border-b border-slate-100 pb-4">
            <div className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-emerald-50 text-emerald-600">
                <Car className="h-5 w-5" />
              </div>
              <h3 className="text-lg font-extrabold tracking-tight text-slate-900 sm:text-xl">
                EV Garage (<span className="text-emerald-600">{EV_GARAGE_VEHICLES.length}</span>{' '}
                Vehicles)
              </h3>
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setCategoryFilter('ALL')}
                className="hidden items-center gap-2 rounded-full border border-slate-200 bg-slate-50 px-3 py-1 text-xs font-semibold text-slate-600 transition hover:border-emerald-300 hover:text-emerald-700 sm:inline-flex"
              >
                <span className="h-2 w-2 rounded-full bg-emerald-500" />
                <span>2W &amp; 4W Fleet</span>
              </button>
              <button
                type="button"
                onClick={closeVehicleModal}
                aria-label="Close vehicle modal"
                className="flex h-9 w-9 items-center justify-center rounded-full border border-slate-200 text-slate-500 transition hover:bg-slate-100 hover:text-slate-800"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
          </div>

          {/* Search & Category Tabs */}
          <div className="mt-4 flex flex-col gap-2.5 sm:flex-row sm:items-center">
            <div className="relative flex-1">
              <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
              <input
                type="search"
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Search for your favourite EV..."
                aria-label="Search EV garage"
                className="h-10 w-full rounded-xl border border-slate-200 bg-slate-50/60 pl-10 pr-3 text-sm text-slate-900 placeholder:text-slate-400 focus:border-emerald-500 focus:bg-white focus:outline-hidden focus:ring-2 focus:ring-emerald-500/20"
              />
            </div>

            <div className="inline-flex shrink-0 items-center gap-1 rounded-xl border border-slate-200 bg-slate-50/80 p-1">
              <button
                type="button"
                onClick={() => setCategoryFilter('ALL')}
                className={`rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  categoryFilter === 'ALL'
                    ? 'bg-emerald-600 text-white shadow-xs'
                    : 'text-slate-600 hover:bg-white hover:text-slate-900'
                }`}
              >
                All
              </button>
              <button
                type="button"
                onClick={() => setCategoryFilter('2-Wheeler')}
                className={`inline-flex items-center gap-1 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  categoryFilter === '2-Wheeler'
                    ? 'bg-emerald-600 text-white shadow-xs'
                    : 'text-slate-600 hover:bg-white hover:text-slate-900'
                }`}
              >
                <Bike className="h-3.5 w-3.5" />
                <span>2-Wheelers</span>
              </button>
              <button
                type="button"
                onClick={() => setCategoryFilter('4-Wheeler')}
                className={`inline-flex items-center gap-1 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                  categoryFilter === '4-Wheeler'
                    ? 'bg-emerald-600 text-white shadow-xs'
                    : 'text-slate-600 hover:bg-white hover:text-slate-900'
                }`}
              >
                <Car className="h-3.5 w-3.5" />
                <span>4-Wheelers</span>
              </button>
            </div>
          </div>

          {/* 2-Column Scrollable Vehicle Grid */}
          <div className="mt-4 grid max-h-[340px] flex-1 grid-cols-1 gap-3 overflow-y-auto pr-1 sm:grid-cols-2 lg:max-h-[395px]">
            {filteredVehicles.map((vehicle) => {
              const isSelected = vehicle.id === activePreset.id;
              const nameParts = splitHighlightedModel(vehicle.make, vehicle.model);
              const primaryConnector = vehicle.plugs[0]
                ? formatConnectorLabel(vehicle.plugs[0])
                : 'CCS2';
              return (
                <button
                  key={vehicle.id}
                  type="button"
                  onClick={() => setDraftId(vehicle.id)}
                  className={`group flex flex-col justify-between rounded-2xl p-3 text-left transition-all duration-200 ${
                    isSelected
                      ? 'border-2 border-emerald-500 bg-emerald-50/35 shadow-[0_8px_24px_-8px_rgba(5,150,105,0.28)]'
                      : 'border border-slate-200/90 bg-white hover:-translate-y-0.5 hover:border-emerald-300 hover:bg-emerald-50/15 hover:shadow-xs'
                  }`}
                >
                  <div className="flex items-start justify-between gap-2.5">
                    <div className="flex min-w-0 items-center gap-2.5">
                      <div className="flex h-14 w-24 shrink-0 items-center justify-center bg-transparent">
                        <img
                          src={vehicle.imageUrl}
                          alt={`${vehicle.make} ${vehicle.model}`}
                          className="h-full w-full object-contain drop-shadow-sm transition-transform duration-300 group-hover:scale-105"
                          loading="lazy"
                        />
                      </div>
                      <div className="min-w-0">
                        <div className="truncate text-sm font-bold text-slate-900">
                          {nameParts.main}
                          {nameParts.accent.startsWith('.ev') ? (
                            <span className="text-emerald-600">{nameParts.accent}</span>
                          ) : (
                            nameParts.accent
                          )}
                        </div>
                        <div className="truncate text-[11px] font-medium text-slate-500">
                          {vehicle.trim}
                        </div>
                      </div>
                    </div>

                    <span
                      className={`flex h-5 w-5 shrink-0 items-center justify-center rounded-full border transition ${
                        isSelected
                          ? 'border-emerald-600 bg-emerald-600 text-white'
                          : 'border-slate-300 bg-white group-hover:border-emerald-400'
                      }`}
                    >
                      {isSelected && <Check className="h-3 w-3 stroke-[3]" />}
                    </span>
                  </div>

                  <div className="mt-2.5 flex items-center justify-between gap-2 border-t border-slate-100/90 pt-2 text-[11px] font-semibold text-slate-700 tabular-nums">
                    <span className="inline-flex items-center gap-1">
                      <BatteryCharging className="h-3.5 w-3.5 text-slate-400" />
                      {vehicle.batteryKwh} kWh
                    </span>
                    <span className="inline-flex items-center gap-1 text-emerald-700">
                      <Zap className="h-3.5 w-3.5 fill-emerald-600 text-emerald-600" />
                      {vehicle.maxChargeKw} kW
                    </span>
                    <span className="inline-flex items-center gap-1 truncate text-slate-600">
                      <Plug className="h-3.5 w-3.5 text-slate-400" />
                      {primaryConnector}
                    </span>
                  </div>
                </button>
              );
            })}
            {filteredVehicles.length === 0 && (
              <div className="col-span-full flex flex-col items-center justify-center rounded-2xl border border-dashed border-slate-200 py-10 text-center">
                <Search className="h-6 w-6 text-slate-300" />
                <p className="mt-2 text-sm font-semibold text-slate-700">
                  No matching EV models found
                </p>
                <button
                  type="button"
                  onClick={() => {
                    setSearchQuery('');
                    setCategoryFilter('ALL');
                  }}
                  className="mt-2 text-xs font-semibold text-emerald-600 hover:text-emerald-700"
                >
                  Reset search &amp; filters
                </button>
              </div>
            )}
          </div>

          {/* Auto-filter Toggle Row */}
          <label className="mt-4 flex cursor-pointer items-center justify-between gap-3 rounded-2xl border border-emerald-200/80 bg-emerald-50/45 px-4 py-3 transition hover:border-emerald-300">
            <div className="flex items-center gap-3">
              <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-white text-emerald-600 shadow-2xs ring-1 ring-emerald-200/60">
                <Filter className="h-4 w-4" />
              </div>
              <div>
                <div className="text-xs font-bold text-slate-900">
                  Auto-filter map to compatible chargers
                </div>
                <div className="text-[11px] font-medium text-slate-600">
                  Only show stations supporting{' '}
                  {activePreset.plugs.map(formatConnectorLabel).join(' or ')}
                </div>
              </div>
            </div>

            <div className="relative inline-flex shrink-0 items-center">
              <input
                type="checkbox"
                checked={autoFilterCompatible}
                onChange={(e) => setAutoFilterCompatible(e.target.checked)}
                className="peer sr-only"
              />
              <span className="h-6 w-11 rounded-full bg-slate-300 transition-colors peer-checked:bg-emerald-600" />
              <span className="absolute left-0.5 h-5 w-5 rounded-full bg-white shadow-xs transition-transform peer-checked:translate-x-5" />
            </div>
          </label>

          {/* Footer Action Buttons */}
          <div className="mt-4 flex items-center justify-between gap-3">
            <button
              type="button"
              onClick={handleClear}
              className="inline-flex items-center gap-1.5 rounded-xl border border-rose-200 bg-rose-50/60 px-4 py-2.5 text-xs font-semibold text-rose-600 transition hover:bg-rose-100/70"
            >
              <Trash2 className="h-3.5 w-3.5" />
              <span>Clear Vehicle</span>
            </button>

            <button
              type="button"
              onClick={handleSave}
              className="inline-flex items-center gap-2 rounded-xl bg-emerald-600 px-6 py-2.5 text-xs font-bold text-white shadow-[0_6px_18px_rgba(5,150,105,0.28)] transition hover:bg-emerald-700"
            >
              <Check className="h-4 w-4 stroke-[2.5]" />
              <span>Save Vehicle</span>
              <ArrowRight className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      </div>
    </div>,
    document.body,
  );
}
