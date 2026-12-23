import { useCallback, useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  AlertTriangle,
  BatteryCharging,
  Bell,
  CalendarClock,
  CheckCircle2,
  Power,
  ReceiptText,
  Square,
  Timer,
  Zap,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { BffApiError, driverApi } from '../api/bffClient';
import { useSseStream } from '../api/useSseStream';
import { BatteryCore3D } from '../components/three/BatteryCore3D';
import { useToast } from '../context/toastContext';

interface LiveSessionOverride {
  sessionId: number;
  powerKw: number;
  energyKwh: number;
  socPercent: number;
  costSoFar: number;
  status: string;
}

function formatElapsed(startedAt?: string, nowMs?: number): string {
  if (!startedAt) {
    return '00:00';
  }
  const start = Date.parse(startedAt);
  if (Number.isNaN(start)) {
    return '00:00';
  }
  const totalSec = Math.max(0, Math.floor(((nowMs ?? Date.now()) - start) / 1000));
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

function RadialSocGauge({ socPercent, powerKw }: { socPercent: number; powerKw: number }) {
  const clamped = Math.max(0, Math.min(100, socPercent));
  const radius = 34;
  const circumference = 2 * Math.PI * radius;
  const offset = circumference - (clamped / 100) * circumference;

  return (
    <div
      aria-label="Battery SoC radial gauge"
      className="flex items-center gap-3 rounded-2xl border border-slate-200 bg-white p-3.5 shadow-2xs"
    >
      <div className="relative flex h-20 w-20 shrink-0 items-center justify-center">
        <svg viewBox="0 0 84 84" className="h-20 w-20 -rotate-90">
          <circle cx="42" cy="42" r={radius} fill="none" stroke="#e2e8f0" strokeWidth="7" />
          <circle
            cx="42"
            cy="42"
            r={radius}
            fill="none"
            stroke={clamped >= 80 ? '#059669' : '#0284c7'}
            strokeWidth="7"
            strokeLinecap="round"
            strokeDasharray={circumference}
            strokeDashoffset={offset}
            className="transition-all duration-500 ease-out"
          />
        </svg>
        <span className="font-mono-num absolute text-sm font-extrabold text-slate-900">
          {clamped}%
        </span>
      </div>
      <div>
        <div className="text-[11px] font-bold tracking-wide text-slate-500 uppercase">
          State of Charge
        </div>
        <div className="font-mono-num mt-0.5 text-lg font-extrabold text-sky-700">
          {powerKw.toFixed(1)} kW
        </div>
        <div className="text-[11px] font-medium text-emerald-700">
          {clamped >= 80 ? 'Trickle Taper Phase' : 'Peak DC Fast Curve'}
        </div>
      </div>
    </div>
  );
}

function PowerSparkline({ samples }: { samples: number[] }) {
  const series = samples.length >= 2 ? samples : [samples[0] ?? 0, samples[0] ?? 0];
  const maxVal = Math.max(10, ...series);
  const minVal = 0;
  const span = Math.max(1, maxVal - minVal);
  const width = 220;
  const height = 56;
  const points = series
    .map((v, i) => {
      const x = (i / (series.length - 1)) * width;
      const y = height - ((v - minVal) / span) * (height - 10) - 5;
      return `${x.toFixed(1)},${y.toFixed(1)}`;
    })
    .join(' ');
  const areaPoints = `0,${height} ${points} ${width},${height}`;

  return (
    <div
      aria-label="Real-time kW charging curve"
      className="rounded-2xl border border-slate-200 bg-white p-3.5 shadow-2xs"
    >
      <div className="flex items-center justify-between text-[11px]">
        <span className="inline-flex items-center gap-1 font-bold tracking-wide text-slate-500 uppercase">
          <Activity className="h-3.5 w-3.5 text-sky-600" />
          Live kW Curve
        </span>
        <span className="font-mono-num font-bold text-slate-700">Peak {maxVal.toFixed(1)} kW</span>
      </div>
      <svg viewBox={`0 0 ${width} ${height}`} className="mt-1.5 h-14 w-full overflow-visible">
        <defs>
          <linearGradient id="kw-curve-fill" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="#0284c7" stopOpacity="0.28" />
            <stop offset="100%" stopColor="#0284c7" stopOpacity="0.02" />
          </linearGradient>
        </defs>
        <polygon points={areaPoints} fill="url(#kw-curve-fill)" />
        <polyline
          fill="none"
          stroke="#0284c7"
          strokeWidth="2.4"
          strokeLinecap="round"
          strokeLinejoin="round"
          points={points}
        />
      </svg>
    </div>
  );
}

export function DriverCockpitPage() {
  const queryClient = useQueryClient();
  const { pushToast } = useToast();
  const [liveOverride, setLiveOverride] = useState<LiveSessionOverride | null>(null);
  const [powerSamples, setPowerSamples] = useState<number[]>([]);
  const [actionBanner, setActionBanner] = useState<string | null>(null);
  const [nowMs, setNowMs] = useState<number>(() => Date.now());

  const dashboardQuery = useQuery({
    queryKey: ['driver-dashboard'],
    queryFn: () => driverApi.dashboard(),
  });

  const activeSession = dashboardQuery.data?.activeSession ?? null;
  const activeTelemetry = dashboardQuery.data?.activeSessionTelemetry ?? null;

  useEffect(() => {
    if (!activeSession) {
      return;
    }
    const id = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [activeSession]);

  const handleSessionSse = useCallback(
    (msg: { event: string; data: unknown }) => {
      if (!msg.data || typeof msg.data !== 'object') {
        return;
      }
      const d = msg.data as {
        sessionId?: number;
        powerKw?: number;
        energyKwh?: number;
        socPercent?: number;
        costSoFar?: number;
        status?: string;
      };
      if (msg.event === 'session.meter_updated' && activeSession) {
        const energy = typeof d.energyKwh === 'number' ? d.energyKwh : activeSession.energyKwh;
        const unitRate = activeSession.quotedPricePerKwh ?? 18;
        const nextPower = typeof d.powerKw === 'number' ? d.powerKw : activeSession.currentPowerKw;
        const cost =
          typeof d.costSoFar === 'number' ? d.costSoFar : Number((energy * unitRate).toFixed(2));
        setLiveOverride({
          sessionId: d.sessionId ?? activeSession.sessionId,
          powerKw: nextPower,
          energyKwh: energy,
          socPercent:
            typeof d.socPercent === 'number'
              ? d.socPercent
              : (activeTelemetry?.socPercent ?? activeSession.socPercent ?? 50),
          costSoFar: cost,
          status: 'ACTIVE',
        });
        setPowerSamples((prev) => {
          const seed = prev.length > 0 ? prev : [activeSession.currentPowerKw];
          return [...seed.slice(-19), nextPower];
        });
      }
      if (msg.event === 'session.completed') {
        const msgText = `Session #${d.sessionId ?? activeSession?.sessionId ?? ''} completed and settled cleanly.`;
        setActionBanner(msgText);
        pushToast({ kind: 'success', title: 'Charging completed', description: msgText });
        setLiveOverride(null);
        setPowerSamples([]);
        queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
        queryClient.invalidateQueries({ queryKey: ['driver-history'] });
      }
    },
    [activeSession, activeTelemetry, pushToast, queryClient],
  );

  const sseState = useSseStream({
    url: activeSession ? `/api/v1/bff/stream/sessions/${activeSession.sessionId}` : null,
    enabled: Boolean(activeSession),
    events: ['session.started', 'session.meter_updated', 'session.completed'],
    onMessage: handleSessionSse,
  });

  const stopMutation = useMutation({
    mutationFn: (sessionId: number) =>
      driverApi.stopSession(sessionId, 'Driver stopped via Cockpit'),
    onSuccess: (stopped) => {
      const msg = `Charging stopped cleanly (${stopped.energyKwh.toFixed(2)} kWh).`;
      setActionBanner(msg);
      pushToast({ kind: 'success', title: 'Session stopped & settled', description: msg });
      setLiveOverride(null);
      setPowerSamples([]);
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
      queryClient.invalidateQueries({ queryKey: ['driver-history'] });
    },
    onError: (err) => {
      const msg = err instanceof BffApiError ? err.message : 'Unable to stop session.';
      setActionBanner(msg);
      pushToast({ kind: 'error', title: 'Stop session failed', description: msg });
    },
  });

  const startFromReservationMutation = useMutation({
    mutationFn: (res: { reservationId: number; chargerId: number; quotedPricePerKwh?: number }) =>
      driverApi.startSession({
        reservationId: res.reservationId,
        chargerId: res.chargerId,
        idTag: 'VG-BOOKED-TAG',
        quotedPricePerKwh: res.quotedPricePerKwh,
      }),
    onSuccess: () => {
      const msg = 'Charging session initialized from reservation.';
      setActionBanner(msg);
      pushToast({ kind: 'success', title: 'Session started', description: msg });
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
    },
    onError: (err) => {
      const msg = err instanceof BffApiError ? err.message : 'Unable to start reservation session.';
      pushToast({ kind: 'error', title: 'Start session failed', description: msg });
    },
  });

  const cancelReservationMutation = useMutation({
    mutationFn: (reservationId: number) =>
      driverApi.cancelBooking(reservationId, 'Cancelled by driver'),
    onSuccess: (cancelled) => {
      const msg = `Reservation #${cancelled.reservationId} cancelled.`;
      setActionBanner(msg);
      pushToast({ kind: 'info', title: 'Reservation cancelled', description: msg });
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
    },
    onError: (err) => {
      const msg = err instanceof BffApiError ? err.message : 'Unable to cancel reservation.';
      pushToast({ kind: 'error', title: 'Cancellation failed', description: msg });
    },
  });

  const currentPowerKw =
    liveOverride?.sessionId === activeSession?.sessionId && liveOverride
      ? liveOverride.powerKw
      : (activeTelemetry?.currentPowerKw ?? activeSession?.currentPowerKw ?? 0);
  const currentEnergyKwh =
    liveOverride?.sessionId === activeSession?.sessionId && liveOverride
      ? liveOverride.energyKwh
      : (activeTelemetry?.energyKwh ?? activeSession?.energyKwh ?? 0);
  const currentSoc =
    liveOverride?.sessionId === activeSession?.sessionId && liveOverride
      ? liveOverride.socPercent
      : (activeTelemetry?.socPercent ?? activeSession?.socPercent ?? 0);
  const currentCost =
    liveOverride?.sessionId === activeSession?.sessionId && liveOverride
      ? liveOverride.costSoFar
      : (activeTelemetry?.costSoFar ?? activeSession?.costSoFar ?? 0);

  const displayedCurve = useMemo(() => {
    if (powerSamples.length >= 2) {
      return powerSamples;
    }
    if (currentPowerKw > 0) {
      return [Number((currentPowerKw * 0.72).toFixed(1)), currentPowerKw];
    }
    return [0, 0];
  }, [powerSamples, currentPowerKw]);

  if (dashboardQuery.isLoading) {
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

  if (dashboardQuery.isError || !dashboardQuery.data) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-10 sm:px-6">
        <div className="vg-card rounded-2xl border-rose-200 p-6 text-center">
          <AlertTriangle className="mx-auto h-8 w-8 text-rose-600" />
          <h2 className="mt-2 text-lg font-bold text-slate-900">Dashboard unavailable</h2>
          <p className="mt-1 text-xs text-slate-500">
            {(dashboardQuery.error as Error)?.message ?? 'Unable to load driver cockpit.'}
          </p>
        </div>
      </div>
    );
  }

  const dash = dashboardQuery.data;
  const estSubtotal = currentCost / 1.18;
  const estGst = Math.max(0, currentCost - estSubtotal);

  return (
    <div className="mx-auto max-w-[1600px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
      <div className="vg-fade-up flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-slate-900">
            Driver Charging Cockpit
          </h1>
          <p className="text-xs text-slate-500">
            Live session telemetry, upcoming slot holds, and billing alerts
          </p>
        </div>
        <Link
          to="/explore"
          className="vg-press rounded-xl bg-emerald-600 px-4 py-2 text-xs font-bold text-white hover:bg-emerald-700"
        >
          Find Nearby Station
        </Link>
      </div>

      {actionBanner && (
        <div
          role="status"
          className="flex items-center gap-2 rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-2.5 text-xs font-semibold text-emerald-800"
        >
          <CheckCircle2 className="h-4 w-4 shrink-0" />
          <span>{actionBanner}</span>
        </div>
      )}

      {dash.degradedServices.length > 0 && (
        <div
          role="status"
          className="flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs font-medium text-amber-800"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>
            Partial telemetry degraded ({dash.degradedServices.join(', ')}). Showing available
            driver sections.
          </span>
        </div>
      )}

      {/* Scene 3: Active Charging Session Telemetry Cockpit */}
      {activeSession ? (
        <section
          aria-label="Active charging session cockpit"
          className="vg-card vg-fade-up vg-stagger-1 grid gap-6 rounded-2xl border-sky-200 p-6 lg:grid-cols-12"
        >
          <div className="space-y-3 lg:col-span-5">
            <BatteryCore3D powerKw={currentPowerKw} socPercent={currentSoc} />
            <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-1 xl:grid-cols-2">
              <RadialSocGauge socPercent={currentSoc} powerKw={currentPowerKw} />
              <PowerSparkline samples={displayedCurve} />
            </div>
          </div>

          <div className="flex flex-col justify-between space-y-5 lg:col-span-7">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-sky-50 text-sky-600">
                  <BatteryCharging className="h-5 w-5" />
                </span>
                <div>
                  <h2 className="font-display text-lg font-bold text-slate-900">
                    Session #{activeSession.sessionId} • Charger #{activeSession.chargerId}
                  </h2>
                  <p className="text-xs text-slate-500">
                    {sseState === 'connected'
                      ? 'Live SSE Stream Active'
                      : 'Synchronizing Telemetry'}
                  </p>
                </div>
              </div>
              <span className="rounded-full bg-sky-50 px-3 py-1 text-xs font-bold text-sky-700">
                {activeSession.status}
              </span>
            </div>

            <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
              <div className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                <div className="text-[11px] font-semibold text-slate-500">Power</div>
                <div className="font-mono-num mt-1 text-lg font-extrabold text-sky-700">
                  {currentPowerKw.toFixed(1)} kW
                </div>
              </div>
              <div className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                <div className="text-[11px] font-semibold text-slate-500">Energy</div>
                <div className="font-mono-num mt-1 text-lg font-extrabold text-emerald-700">
                  {currentEnergyKwh.toFixed(2)} kWh
                </div>
              </div>
              <div className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                <div className="text-[11px] font-semibold text-slate-500">Battery SoC</div>
                <div className="font-mono-num mt-1 text-lg font-extrabold text-slate-900">
                  {currentSoc}%
                </div>
              </div>
              <div className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                <div className="flex items-center gap-1 text-[11px] font-semibold text-slate-500">
                  <Timer className="h-3 w-3" /> Elapsed
                </div>
                <div className="font-mono-num mt-1 text-lg font-extrabold text-slate-900">
                  {formatElapsed(activeSession.startedAt, nowMs)}
                </div>
              </div>
              <div className="rounded-xl border border-slate-100 bg-slate-50 p-3">
                <div className="text-[11px] font-semibold text-slate-500">Running Cost</div>
                <div className="font-mono-num mt-1 text-lg font-extrabold text-slate-900">
                  ₹{currentCost.toFixed(2)}
                </div>
              </div>
            </div>

            {/* Itemized Live Cost Ticker */}
            <div className="rounded-2xl border border-slate-200 bg-slate-50/80 p-4 text-xs">
              <div className="flex items-center justify-between font-bold text-slate-800">
                <span>Live Meter Cost Breakdown</span>
                <span className="font-mono-num text-emerald-700">
                  Unit Rate ₹{(activeSession.quotedPricePerKwh ?? 18).toFixed(2)}/kWh
                </span>
              </div>
              <div className="mt-2.5 grid grid-cols-3 gap-2 border-t border-slate-200/80 pt-2.5">
                <div>
                  <div className="text-slate-500">Energy Subtotal</div>
                  <div className="font-mono-num font-bold text-slate-800">
                    ₹{estSubtotal.toFixed(2)}
                  </div>
                </div>
                <div>
                  <div className="text-slate-500">GST (18%)</div>
                  <div className="font-mono-num font-bold text-slate-800">₹{estGst.toFixed(2)}</div>
                </div>
                <div className="text-right">
                  <div className="text-slate-500">Ticker Total</div>
                  <div className="font-mono-num font-extrabold text-slate-900">
                    ₹{currentCost.toFixed(2)}
                  </div>
                </div>
              </div>
            </div>

            <div className="flex justify-end">
              <button
                type="button"
                disabled={stopMutation.isPending}
                onClick={() => stopMutation.mutate(activeSession.sessionId)}
                className="inline-flex items-center gap-2 rounded-xl bg-rose-600 px-5 py-2.5 text-sm font-bold text-white shadow-sm hover:bg-rose-700 disabled:opacity-60"
              >
                <Square className="h-4 w-4 fill-current" />
                {stopMutation.isPending ? 'Stopping & Settling…' : 'Stop Charging & Settle'}
              </button>
            </div>
          </div>
        </section>
      ) : (
        <section className="vg-card flex flex-col items-center justify-between gap-4 rounded-2xl p-6 sm:flex-row">
          <div className="flex items-center gap-3">
            <span className="flex h-11 w-11 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-600">
              <Zap className="h-6 w-6" />
            </span>
            <div>
              <h2 className="font-display text-base font-bold text-slate-900">
                No Active Charging Session
              </h2>
              <p className="text-xs text-slate-500">
                Start an upcoming confirmed reservation below or explore nearby stations.
              </p>
            </div>
          </div>
          <Link
            to="/explore"
            className="rounded-xl border border-emerald-200 bg-emerald-50 px-4 py-2 text-xs font-bold text-emerald-700 hover:bg-emerald-100"
          >
            Browse Stations →
          </Link>
        </section>
      )}

      {/* Reservations & Quick Summaries */}
      <div className="grid gap-6 lg:grid-cols-12">
        <div className="space-y-3 lg:col-span-7">
          <h2 className="flex items-center gap-2 font-display text-lg font-bold text-slate-900">
            <CalendarClock className="h-5 w-5 text-emerald-600" />
            Active &amp; Upcoming Reservations ({dash.activeOrUpcomingReservations.length})
          </h2>

          {dash.activeOrUpcomingReservations.length === 0 ? (
            <div className="vg-card rounded-2xl p-6 text-center text-xs text-slate-500">
              You have no active or upcoming reservations.
            </div>
          ) : (
            <div className="space-y-3">
              {dash.activeOrUpcomingReservations.map((res) => (
                <div
                  key={res.reservationId}
                  className="vg-card flex flex-wrap items-center justify-between gap-4 rounded-2xl p-4"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-mono-num text-sm font-bold text-slate-900">
                        Reservation #{res.reservationId}
                      </span>
                      <span className="rounded-full bg-emerald-50 px-2.5 py-0.5 text-[11px] font-bold text-emerald-700">
                        {res.status}
                      </span>
                    </div>
                    <p className="mt-1 text-xs text-slate-500">
                      Charger #{res.chargerId} • Deposit Hold: ₹
                      {(res.depositAmount ?? 0).toFixed(2)}
                    </p>
                    <p className="font-mono-num mt-0.5 text-[11px] text-slate-400">
                      {res.startTime} → {res.endTime}
                    </p>
                  </div>

                  <div className="flex items-center gap-2">
                    {res.status === 'CONFIRMED' && !activeSession && (
                      <button
                        type="button"
                        disabled={startFromReservationMutation.isPending}
                        onClick={() => startFromReservationMutation.mutate(res)}
                        className="inline-flex items-center gap-1 rounded-xl bg-sky-600 px-3 py-1.5 text-xs font-bold text-white hover:bg-sky-700"
                      >
                        <Power className="h-3.5 w-3.5" />
                        Start Session
                      </button>
                    )}
                    {(res.status === 'CONFIRMED' || res.status === 'PENDING_PAYMENT') && (
                      <button
                        type="button"
                        disabled={cancelReservationMutation.isPending}
                        onClick={() => cancelReservationMutation.mutate(res.reservationId)}
                        className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-bold text-rose-700 hover:bg-rose-100"
                      >
                        Cancel Booking
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        <div className="space-y-4 lg:col-span-5">
          <div className="vg-card rounded-2xl p-5">
            <div className="flex items-center justify-between">
              <h3 className="flex items-center gap-1.5 text-sm font-bold text-slate-900">
                <ReceiptText className="h-4 w-4 text-sky-600" />
                Recent Invoices ({dash.recentInvoices.length})
              </h3>
              <Link to="/history" className="text-xs font-bold text-sky-600 hover:underline">
                View All →
              </Link>
            </div>
            <div className="mt-3 space-y-2">
              {dash.recentInvoices.slice(0, 3).map((inv) => (
                <div
                  key={inv.invoiceId}
                  className="flex items-center justify-between rounded-xl bg-slate-50 px-3 py-2 text-xs"
                >
                  <div>
                    <div className="font-bold text-slate-800">{inv.invoiceNumber}</div>
                    <div className="text-[11px] text-slate-500">
                      Session #{inv.sessionId} • {inv.energyKwh.toFixed(2)} kWh
                    </div>
                  </div>
                  <span className="font-mono-num font-bold text-slate-900">
                    ₹{inv.totalAmount.toFixed(2)}
                  </span>
                </div>
              ))}
              {dash.recentInvoices.length === 0 && (
                <p className="text-xs text-slate-400">No invoices issued yet.</p>
              )}
            </div>
          </div>

          <div className="vg-card rounded-2xl p-5">
            <div className="flex items-center justify-between">
              <h3 className="flex items-center gap-1.5 text-sm font-bold text-slate-900">
                <Bell className="h-4 w-4 text-emerald-600" />
                Unread Alerts ({dash.unreadNotificationCount})
              </h3>
              <Link
                to="/notifications"
                className="text-xs font-bold text-emerald-700 hover:underline"
              >
                Open Center →
              </Link>
            </div>
            <div className="mt-3 space-y-2">
              {dash.unreadNotifications.slice(0, 3).map((n) => (
                <div key={n.id} className="rounded-xl bg-emerald-50/70 px-3 py-2 text-xs">
                  <div className="font-bold text-slate-800">{n.subject}</div>
                  <p className="line-clamp-1 text-[11px] text-slate-600">{n.body}</p>
                </div>
              ))}
              {dash.unreadNotifications.length === 0 && (
                <p className="text-xs text-slate-400">All notifications read.</p>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
