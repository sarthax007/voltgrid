import { useCallback, useMemo, useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  AlertTriangle,
  ArrowLeft,
  BatteryCharging,
  CalendarClock,
  CheckCircle2,
  Clock,
  MapPin,
  Navigation,
  PlugZap,
  Radio,
  ShieldCheck,
  X,
} from 'lucide-react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { BffApiError, driverApi, generateUuid, stationsApi } from '../api/bffClient';
import type { ChargerDetailItem, ReservationItem } from '../api/types';
import { useSseStream } from '../api/useSseStream';
import { StationBay3D } from '../components/three/StationBay3D';
import { useAuth } from '../context/authContext';
import { useToast } from '../context/toastContext';
import { formatConnectorLabel, getPlugScore, getRecentCheckIns } from '../data/evPresets';

function toLocalIsoMinute(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:00`;
}

function statusPillClasses(status: string): string {
  switch (status.toUpperCase()) {
    case 'AVAILABLE':
      return 'bg-emerald-50 text-emerald-700 border-emerald-200';
    case 'CHARGING':
      return 'bg-sky-50 text-sky-700 border-sky-200';
    case 'OCCUPIED':
      return 'bg-amber-50 text-amber-700 border-amber-200';
    case 'FAULTED':
      return 'bg-rose-50 text-rose-700 border-rose-200';
    default:
      return 'bg-slate-100 text-slate-600 border-slate-200';
  }
}

export function StationDetailPage() {
  const { stationId } = useParams<{ stationId: string }>();
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { user } = useAuth();
  const { pushToast } = useToast();

  const initialAction = searchParams.get('action');
  const [selectedChargerId, setSelectedChargerId] = useState<number | null>(null);
  const [drawerOpen, setDrawerOpen] = useState<boolean>(
    initialAction === 'book' || initialAction === 'start',
  );
  const [drawerTab, setDrawerTab] = useState<'book' | 'start'>(
    initialAction === 'start' ? 'start' : 'book',
  );
  const [durationMinutes, setDurationMinutes] = useState<number>(60);
  const [idTag, setIdTag] = useState<string>('VG-DRIVER-TAG');
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => generateUuid());
  const [confirmedReservation, setConfirmedReservation] = useState<ReservationItem | null>(null);
  const [actionError, setActionError] = useState<{ code: string; message: string } | null>(null);
  const [liveOverrides, setLiveOverrides] = useState<
    Record<string, { status: string; freeSlots: number }>
  >({});

  const detailsQuery = useQuery({
    queryKey: ['station-details', stationId],
    queryFn: () => stationsApi.details(stationId ?? '1'),
    enabled: Boolean(stationId),
  });

  const handleStationSse = useCallback((msg: { event: string; data: unknown }) => {
    if (msg.event === 'charger.status.updated' && msg.data && typeof msg.data === 'object') {
      const d = msg.data as { chargerId?: string | number; status?: string; freeSlots?: number };
      if (d.chargerId !== undefined && d.status) {
        setLiveOverrides((prev) => ({
          ...prev,
          [String(d.chargerId)]: {
            status: d.status as string,
            freeSlots: typeof d.freeSlots === 'number' ? d.freeSlots : 0,
          },
        }));
      }
    }
  }, []);

  const sseState = useSseStream({
    url: stationId ? `/api/v1/bff/stream/stations/${stationId}` : null,
    enabled: Boolean(stationId),
    events: ['charger.status.updated'],
    onMessage: handleStationSse,
  });

  const mergedChargers: ChargerDetailItem[] = useMemo(() => {
    const raw = detailsQuery.data?.chargers ?? [];
    return raw.map((ch) => {
      const live = liveOverrides[String(ch.id)];
      if (!live) {
        return ch;
      }
      return {
        ...ch,
        liveAvailabilityStatus: live.status,
        freeSlots: live.freeSlots,
        staleAvailability: false,
      };
    });
  }, [detailsQuery.data, liveOverrides]);

  const activeCharger = useMemo(
    () => mergedChargers.find((c) => c.id === selectedChargerId) ?? mergedChargers[0] ?? null,
    [mergedChargers, selectedChargerId],
  );

  const alternativeChargers = useMemo(
    () =>
      mergedChargers.filter(
        (c) => c.id !== activeCharger?.id && c.liveAvailabilityStatus.toUpperCase() === 'AVAILABLE',
      ),
    [mergedChargers, activeCharger],
  );

  const bookingMutation = useMutation({
    mutationFn: () => {
      const start = new Date(Date.now() + 15 * 60_000);
      const end = new Date(start.getTime() + durationMinutes * 60_000);
      return driverApi.createBooking(
        {
          chargerId: activeCharger?.id ?? 1,
          stationId: detailsQuery.data?.id,
          startTime: toLocalIsoMinute(start),
          endTime: toLocalIsoMinute(end),
          depositAmount: 300.0,
          quotedPricePerKwh: detailsQuery.data?.tariffBreakdown.quotedPricePerKwh ?? 18.0,
          currency: detailsQuery.data?.tariffBreakdown.currency ?? 'INR',
          paymentMethodToken: 'tok_visa_test',
        },
        idempotencyKey,
      );
    },
    onSuccess: (reservation) => {
      setActionError(null);
      setConfirmedReservation(reservation);
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
      pushToast({
        kind: 'success',
        title: `Reservation #${reservation.reservationId} ${reservation.status}`,
        description: `Pre-authorized hold ₹${reservation.depositAmount.toFixed(2)} confirmed.`,
      });
    },
    onError: (err) => {
      if (err instanceof BffApiError) {
        setActionError({ code: err.code, message: err.message });
        pushToast({ kind: 'error', title: 'Booking failed', description: err.message });
      } else {
        setActionError({ code: 'BOOKING_ERROR', message: 'Booking failed. Please retry.' });
        pushToast({ kind: 'error', title: 'Booking failed', description: 'Please retry.' });
      }
    },
  });

  const startSessionMutation = useMutation({
    mutationFn: () =>
      driverApi.startSession(
        {
          chargerId: activeCharger?.id ?? 1,
          idTag: idTag.trim() || 'VG-DRIVER-TAG',
          quotedPricePerKwh: detailsQuery.data?.tariffBreakdown.quotedPricePerKwh ?? 18.0,
        },
        idempotencyKey,
      ),
    onSuccess: (session) => {
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
      pushToast({
        kind: 'success',
        title: `Charging session #${session.sessionId} started`,
        description: `Live telemetry stream opening in Driver Cockpit.`,
      });
      navigate('/dashboard');
    },
    onError: (err) => {
      if (err instanceof BffApiError) {
        setActionError({ code: err.code, message: err.message });
        pushToast({ kind: 'error', title: 'Start session failed', description: err.message });
      } else {
        setActionError({ code: 'SESSION_ERROR', message: 'Unable to start session.' });
        pushToast({
          kind: 'error',
          title: 'Start session failed',
          description: 'Unable to start session.',
        });
      }
    },
  });

  const openDrawer = (tab: 'book' | 'start', chargerId?: number) => {
    if (chargerId) {
      setSelectedChargerId(chargerId);
    }
    setDrawerTab(tab);
    setActionError(null);
    setConfirmedReservation(null);
    setIdempotencyKey(generateUuid());
    setDrawerOpen(true);
  };

  const handleBookingSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!user) {
      navigate('/login', { state: { from: `/stations/${stationId}` } });
      return;
    }
    bookingMutation.mutate();
  };

  const handleStartSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (!user) {
      navigate('/login', { state: { from: `/stations/${stationId}` } });
      return;
    }
    startSessionMutation.mutate();
  };

  if (detailsQuery.isLoading) {
    return (
      <div className="mx-auto max-w-6xl space-y-4 px-4 py-8 sm:px-6">
        <div className="vg-card h-64 animate-pulse rounded-2xl p-6" />
        <div className="grid gap-4 md:grid-cols-2">
          <div className="vg-card h-44 animate-pulse rounded-2xl p-6" />
          <div className="vg-card h-44 animate-pulse rounded-2xl p-6" />
        </div>
      </div>
    );
  }

  if (detailsQuery.isError || !detailsQuery.data) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-12 sm:px-6">
        <div className="vg-card rounded-2xl border-rose-200 p-6 text-center">
          <AlertTriangle className="mx-auto h-8 w-8 text-rose-600" />
          <h2 className="mt-2 text-lg font-bold text-slate-900">Station details unavailable</h2>
          <p className="mt-1 text-xs text-slate-500">
            {(detailsQuery.error as Error)?.message ?? 'Unable to load station metadata.'}
          </p>
          <Link
            to="/explore"
            className="mt-4 inline-flex items-center gap-1 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-bold text-white"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            Back to Map
          </Link>
        </div>
      </div>
    );
  }

  const station = detailsQuery.data;
  const tariff = station.tariffBreakdown;
  const freeBayCount = mergedChargers.filter(
    (c) => c.liveAvailabilityStatus.toUpperCase() === 'AVAILABLE',
  ).length;

  return (
    <div className="mx-auto max-w-[1600px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
      <div className="vg-fade-up flex flex-wrap items-center justify-between gap-3">
        <div>
          <Link
            to="/explore"
            className="inline-flex items-center gap-1 text-xs font-semibold text-slate-500 hover:text-emerald-700"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            Back to Explore Map
          </Link>
          <div className="mt-1 flex flex-wrap items-center gap-2.5">
            <span className="rounded-lg bg-emerald-600 px-2 py-0.5 font-mono-num text-sm font-extrabold text-white">
              {getPlugScore(station.id, freeBayCount)}
            </span>
            <h1 className="font-display text-2xl font-extrabold text-slate-900">{station.name}</h1>
            <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-semibold text-slate-700">
              {station.operatorName}
            </span>
          </div>
          <p className="mt-1 flex items-center gap-1.5 text-xs text-slate-500">
            <MapPin className="h-3.5 w-3.5 text-emerald-600" />
            {station.address} • Open 24/7
          </p>
        </div>

        <div className="flex items-center gap-2">
          <span
            className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-bold ${
              sseState === 'connected'
                ? 'bg-emerald-50 text-emerald-700'
                : 'bg-slate-100 text-slate-600'
            }`}
          >
            <Radio className="h-3.5 w-3.5" />
            {sseState === 'connected' ? 'Live Bay SSE Active' : 'Bay Stream Standby'}
          </span>
          <button
            type="button"
            onClick={() => openDrawer('book')}
            className="vg-press inline-flex items-center gap-1.5 rounded-xl bg-emerald-600 px-4 py-2 text-xs font-bold text-white shadow-xs hover:bg-emerald-700"
          >
            <CalendarClock className="h-4 w-4" />
            Book Slot
          </button>
          <button
            type="button"
            onClick={() => openDrawer('start')}
            className="vg-press inline-flex items-center gap-1.5 rounded-xl bg-sky-600 px-4 py-2 text-xs font-bold text-white shadow-xs hover:bg-sky-700"
          >
            <BatteryCharging className="h-4 w-4" />
            Start Charge
          </button>
          <a
            href={`https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(`${station.name} EV Charging Station, ${station.address}`)}&travelmode=driving`}
            target="_blank"
            rel="noreferrer"
            aria-label="Open Google Maps directions"
            className="vg-press inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-bold text-slate-700 shadow-xs hover:bg-slate-50"
          >
            <Navigation className="h-3.5 w-3.5 text-emerald-600" />
            Directions
          </a>
        </div>
      </div>

      {/* Wide Desktop Asymmetric Grid: 3D Bay + Charger Bays (8 cols) | Sticky Tariff & Check-Ins (4 cols) */}
      <div className="grid items-start gap-6 lg:grid-cols-12">
        <div className="space-y-6 lg:col-span-8">
          {/* Interactive 3D Digital-Twin Charging Bay */}
          <section aria-label="3D Charging Bay" className="vg-fade-up vg-stagger-1">
            <StationBay3D
              chargers={mergedChargers}
              selectedChargerId={activeCharger?.id ?? null}
              onSelectCharger={(id) => setSelectedChargerId(id)}
            />
          </section>

          {/* Charger Bays List */}
          <div className="vg-fade-up vg-stagger-2 space-y-3">
            <h2 className="font-display text-lg font-bold text-slate-900">
              Charger Bays ({mergedChargers.length})
            </h2>
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
              {mergedChargers.map((ch) => (
                <div
                  key={ch.id}
                  className={`vg-card vg-tilt-card rounded-2xl p-4 ${
                    activeCharger?.id === ch.id ? 'ring-2 ring-emerald-500/40' : ''
                  }`}
                >
                  <div className="flex items-start justify-between">
                    <div className="flex items-center gap-2">
                      <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-emerald-50 text-emerald-700">
                        <PlugZap className="h-5 w-5" />
                      </span>
                      <div>
                        <h3 className="text-sm font-bold text-slate-900">{ch.externalRef}</h3>
                        <p className="text-xs text-slate-500">
                          {formatConnectorLabel(ch.connectorType)} •{' '}
                          <span className="font-mono-num font-semibold">{ch.powerKw} kW</span>
                        </p>
                      </div>
                    </div>
                    <span
                      className={`rounded-full border px-2.5 py-0.5 text-[11px] font-bold ${statusPillClasses(
                        ch.liveAvailabilityStatus,
                      )}`}
                    >
                      {ch.liveAvailabilityStatus}
                    </span>
                  </div>

                  <div className="mt-3 flex items-center justify-between text-[11px] text-slate-500">
                    <span>
                      {ch.liveAvailabilityStatus === 'AVAILABLE'
                        ? 'Next free slot: Now'
                        : 'Next free slot: ~15 min'}
                    </span>
                    <span className="font-mono-num font-semibold">
                      {ch.freeSlots} slot{ch.freeSlots === 1 ? '' : 's'}
                    </span>
                  </div>

                  <div className="mt-3 flex gap-2 border-t border-slate-100 pt-3">
                    <button
                      type="button"
                      onClick={() => openDrawer('book', ch.id)}
                      className="vg-press flex-1 rounded-xl bg-emerald-600 py-1.5 text-xs font-bold text-white hover:bg-emerald-700"
                    >
                      Book Slot
                    </button>
                    <button
                      type="button"
                      onClick={() => openDrawer('start', ch.id)}
                      className="vg-press flex-1 rounded-xl border border-sky-200 bg-sky-50 py-1.5 text-xs font-bold text-sky-700 hover:bg-sky-100"
                    >
                      Start Now
                    </button>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>

        {/* Sticky Tariff Breakdown & Check-Ins Sidebar */}
        <div className="vg-fade-up vg-stagger-3 space-y-4 lg:sticky lg:top-20 lg:col-span-4">
          <div className="vg-card rounded-2xl p-5">
            <div className="flex items-center justify-between border-b border-slate-100 pb-3">
              <h2 className="font-display text-base font-bold text-slate-900">
                Live Tariff Breakdown
              </h2>
              <span className="rounded-lg bg-sky-50 px-2 py-0.5 text-[11px] font-bold text-sky-700">
                {tariff.strategyUsed}
              </span>
            </div>

            <dl className="mt-3 space-y-2 text-xs">
              <div className="flex justify-between">
                <dt className="text-slate-500">Base Energy Rate</dt>
                <dd className="font-mono-num font-semibold text-slate-800">
                  ₹{tariff.basePricePerKwh.toFixed(2)}/kWh
                </dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Quoted Rate</dt>
                <dd className="font-mono-num font-bold text-emerald-700">
                  ₹{tariff.quotedPricePerKwh.toFixed(2)}/kWh
                </dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">Session Connection Fee</dt>
                <dd className="font-mono-num font-semibold text-slate-800">
                  ₹{tariff.sessionFee.toFixed(2)}
                </dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">
                  Idle Fee (after {tariff.freeIdleMinutes} min grace)
                </dt>
                <dd className="font-mono-num font-semibold text-slate-800">
                  ₹{tariff.idleFeePerMin.toFixed(2)}/min
                </dd>
              </div>
              <div className="flex justify-between">
                <dt className="text-slate-500">GST Tax Rate</dt>
                <dd className="font-mono-num font-semibold text-slate-800">
                  {(tariff.gstRate * 100).toFixed(0)}%
                </dd>
              </div>
              <div className="flex justify-between border-t border-slate-100 pt-2 text-sm">
                <dt className="font-bold text-slate-900">Est. 20 kWh Total</dt>
                <dd className="font-mono-num font-extrabold text-slate-900">
                  ₹{tariff.estimatedTotalAmount.toFixed(2)}
                </dd>
              </div>
            </dl>
          </div>

          <div className="vg-card rounded-2xl p-5">
            <h3 className="text-xs font-bold tracking-wider text-slate-500 uppercase">
              Recent Driver Check-Ins
            </h3>
            <div className="mt-3 space-y-2.5">
              {getRecentCheckIns(station.name).map((chk) => (
                <div
                  key={chk.id}
                  className="rounded-xl border border-slate-100 bg-slate-50 p-3 text-xs"
                >
                  <div className="flex justify-between font-bold text-slate-800">
                    <span>{chk.driverName}</span>
                    <span className="font-normal text-slate-400">{chk.dateLabel}</span>
                  </div>
                  <div className="text-[11px] font-semibold text-emerald-700">
                    {chk.vehicleName}
                  </div>
                  <p className="mt-1 text-slate-600">{chk.comment}</p>
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>

      {/* Slide-Over Booking / Start Charging Drawer */}
      {drawerOpen && activeCharger && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Reservation and Charging Drawer"
          className="fixed inset-0 z-50 flex justify-end bg-slate-950/40 backdrop-blur-xs"
        >
          <div className="flex h-full w-full max-w-md flex-col justify-between overflow-y-auto bg-white p-6 shadow-2xl">
            <div>
              <div className="flex items-center justify-between border-b border-slate-100 pb-4">
                <div>
                  <h2 className="font-display text-lg font-bold text-slate-900">
                    {activeCharger.externalRef}
                  </h2>
                  <p className="text-xs text-slate-500">
                    {formatConnectorLabel(activeCharger.connectorType)} • {activeCharger.powerKw} kW
                  </p>
                </div>
                <button
                  type="button"
                  onClick={() => setDrawerOpen(false)}
                  aria-label="Close booking drawer"
                  className="rounded-full p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <div className="mt-4 grid grid-cols-2 gap-2 rounded-xl bg-slate-100 p-1">
                <button
                  type="button"
                  onClick={() => {
                    setDrawerTab('book');
                    setActionError(null);
                  }}
                  className={`rounded-lg py-1.5 text-xs font-bold transition ${
                    drawerTab === 'book' ? 'bg-white text-emerald-700 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  Book Time Slot
                </button>
                <button
                  type="button"
                  onClick={() => {
                    setDrawerTab('start');
                    setActionError(null);
                  }}
                  className={`rounded-lg py-1.5 text-xs font-bold transition ${
                    drawerTab === 'start' ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  Start Walk-Up Charge
                </button>
              </div>

              {actionError && (
                <div
                  role="alert"
                  className="mt-4 space-y-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800"
                >
                  <div className="flex items-start gap-2 font-semibold">
                    <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" />
                    <span>{actionError.message}</span>
                  </div>
                  {alternativeChargers.length > 0 && (
                    <div className="border-t border-rose-200 pt-2">
                      <span className="font-bold text-slate-800">Available alternatives:</span>
                      <div className="mt-1 flex flex-wrap gap-1.5">
                        {alternativeChargers.map((alt) => (
                          <button
                            key={alt.id}
                            type="button"
                            onClick={() => {
                              setSelectedChargerId(alt.id);
                              setActionError(null);
                              setIdempotencyKey(generateUuid());
                            }}
                            className="rounded-lg border border-emerald-300 bg-white px-2.5 py-1 text-[11px] font-bold text-emerald-700 hover:bg-emerald-50"
                          >
                            Switch to {alt.externalRef}
                          </button>
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              )}

              {confirmedReservation ? (
                <div className="mt-6 space-y-4 rounded-2xl border border-emerald-200 bg-emerald-50 p-5 text-center">
                  <CheckCircle2 className="mx-auto h-10 w-10 text-emerald-600" />
                  <div>
                    <h3 className="text-base font-bold text-slate-900">
                      Reservation #{confirmedReservation.reservationId}{' '}
                      {confirmedReservation.status}
                    </h3>
                    <p className="mt-1 text-xs text-slate-600">
                      Pre-authorized hold: ₹{confirmedReservation.depositAmount.toFixed(2)}
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => navigate('/dashboard')}
                    className="w-full rounded-xl bg-emerald-600 px-4 py-2.5 text-xs font-bold text-white hover:bg-emerald-700"
                  >
                    Open Driver Cockpit →
                  </button>
                </div>
              ) : drawerTab === 'book' ? (
                <form onSubmit={handleBookingSubmit} className="mt-5 space-y-4">
                  <div>
                    <label className="block text-xs font-semibold text-slate-700">
                      Charging Window Duration
                    </label>
                    <div className="mt-1.5 grid grid-cols-3 gap-2">
                      {[30, 60, 90].map((mins) => (
                        <button
                          key={mins}
                          type="button"
                          onClick={() => setDurationMinutes(mins)}
                          className={`rounded-xl border py-2 text-xs font-bold ${
                            durationMinutes === mins
                              ? 'border-emerald-600 bg-emerald-50 text-emerald-700'
                              : 'border-slate-200 text-slate-600'
                          }`}
                        >
                          <Clock className="mx-auto mb-0.5 h-3.5 w-3.5" />
                          {mins} min
                        </button>
                      ))}
                    </div>
                  </div>

                  <div className="rounded-xl border border-slate-200 bg-slate-50 p-3.5 text-xs">
                    <div className="flex justify-between">
                      <span className="text-slate-500">Pre-Authorized Hold</span>
                      <span className="font-mono-num font-bold text-slate-900">₹300.00</span>
                    </div>
                    <div className="mt-1 flex items-center gap-1 text-[11px] text-emerald-700">
                      <ShieldCheck className="h-3.5 w-3.5" />
                      Idempotency key protected (double-click safe)
                    </div>
                  </div>

                  <button
                    type="submit"
                    disabled={bookingMutation.isPending}
                    className="w-full rounded-xl bg-emerald-600 px-4 py-2.5 text-sm font-bold text-white shadow-sm hover:bg-emerald-700 disabled:opacity-60"
                  >
                    {bookingMutation.isPending
                      ? 'Confirming Hold & Slot…'
                      : 'Confirm Booking (₹300 Hold)'}
                  </button>
                </form>
              ) : (
                <form onSubmit={handleStartSubmit} className="mt-5 space-y-4">
                  <div>
                    <label
                      htmlFor="idTagInput"
                      className="block text-xs font-semibold text-slate-700"
                    >
                      RFID / App Tag Identifier
                    </label>
                    <input
                      id="idTagInput"
                      type="text"
                      required
                      value={idTag}
                      onChange={(e) => setIdTag(e.target.value)}
                      className="mt-1 w-full rounded-xl border border-slate-200 px-3 py-2 text-sm text-slate-900 focus:border-sky-500 focus:outline-none"
                    />
                  </div>
                  <button
                    type="submit"
                    disabled={startSessionMutation.isPending}
                    className="w-full rounded-xl bg-sky-600 px-4 py-2.5 text-sm font-bold text-white shadow-sm hover:bg-sky-700 disabled:opacity-60"
                  >
                    {startSessionMutation.isPending
                      ? 'Starting Charger…'
                      : 'Start Charging Session'}
                  </button>
                </form>
              )}
            </div>

            <div className="border-t border-slate-100 pt-3 font-mono-num text-[10px] text-slate-400">
              Idempotency-Key: {idempotencyKey}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
