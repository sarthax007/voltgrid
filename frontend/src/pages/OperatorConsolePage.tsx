import { useQuery } from '@tanstack/react-query';
import {
  Activity,
  AlertTriangle,
  Building2,
  IndianRupee,
  Landmark,
  ShieldCheck,
  Zap,
} from 'lucide-react';
import { operatorApi } from '../api/bffClient';

export function OperatorConsolePage() {
  const operatorQuery = useQuery({
    queryKey: ['operator-dashboard'],
    queryFn: () => operatorApi.dashboard(),
  });

  if (operatorQuery.isLoading) {
    return (
      <div className="mx-auto max-w-7xl space-y-6 px-4 py-8 sm:px-6">
        <div className="grid gap-4 sm:grid-cols-4">
          {[1, 2, 3, 4].map((i) => (
            <div key={i} className="vg-card h-28 animate-pulse rounded-2xl p-4" />
          ))}
        </div>
        <div className="grid gap-6 lg:grid-cols-12">
          <div className="vg-card h-48 animate-pulse rounded-2xl p-5 lg:col-span-7" />
          <div className="vg-card h-48 animate-pulse rounded-2xl p-5 lg:col-span-5" />
        </div>
      </div>
    );
  }

  if (operatorQuery.isError || !operatorQuery.data) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-10 sm:px-6">
        <div className="vg-card rounded-2xl border-rose-200 p-6 text-center">
          <AlertTriangle className="mx-auto h-8 w-8 text-rose-600" />
          <h2 className="mt-2 text-lg font-bold text-slate-900">Operator console unavailable</h2>
          <p className="mt-1 text-xs text-slate-500">
            {(operatorQuery.error as Error)?.message ?? 'Unable to load operator telemetry.'}
          </p>
        </div>
      </div>
    );
  }

  const op = operatorQuery.data;
  const totalGross = op.settlementSummary.totalPaidAmount + op.settlementSummary.pendingAmount;
  const totalChargers = op.chargerCircuitHealth.reduce((acc, h) => acc + h.chargerCount, 0);
  const closedHealthy = op.chargerCircuitHealth
    .filter((h) => h.circuitBreakerState.toUpperCase() === 'CLOSED')
    .reduce((acc, h) => acc + h.chargerCount, 0);
  const uptimePct = totalChargers > 0 ? (closedHealthy / totalChargers) * 100 : 100;

  return (
    <div className="mx-auto max-w-[1600px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
      <div className="vg-fade-up flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="inline-flex items-center gap-1.5 rounded-full bg-emerald-50 px-3 py-0.5 text-[11px] font-bold text-emerald-700">
            <ShieldCheck className="h-3.5 w-3.5" />
            Operator Portal • {op.operatorCode ?? `OP-${op.operatorId}`}
          </div>
          <h1 className="mt-1 font-display text-2xl font-extrabold text-slate-900">
            {op.operatorName}
          </h1>
        </div>
      </div>

      {/* KPI Tiles */}
      <div className="vg-fade-up vg-stagger-1 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <div className="vg-card vg-tilt-card rounded-2xl p-5">
          <div className="flex items-center justify-between text-xs font-semibold text-slate-500">
            <span>Settled + Pending Gross</span>
            <IndianRupee className="h-4 w-4 text-emerald-600" />
          </div>
          <div className="font-mono-num mt-2 text-2xl font-extrabold text-slate-900">
            ₹{totalGross.toFixed(2)}
          </div>
        </div>

        <div className="vg-card vg-tilt-card rounded-2xl p-5">
          <div className="flex items-center justify-between text-xs font-semibold text-slate-500">
            <span>Net Paid Out</span>
            <Landmark className="h-4 w-4 text-sky-600" />
          </div>
          <div className="font-mono-num mt-2 text-2xl font-extrabold text-emerald-700">
            ₹{op.settlementSummary.totalPaidAmount.toFixed(2)}
          </div>
        </div>

        <div className="vg-card vg-tilt-card rounded-2xl p-5">
          <div className="flex items-center justify-between text-xs font-semibold text-slate-500">
            <span>Recent Sessions</span>
            <Zap className="h-4 w-4 text-amber-600" />
          </div>
          <div className="font-mono-num mt-2 text-2xl font-extrabold text-slate-900">
            {op.recentSessions.length}
          </div>
        </div>

        <div className="vg-card vg-tilt-card rounded-2xl p-5">
          <div className="flex items-center justify-between text-xs font-semibold text-slate-500">
            <span>OCPP Circuit Uptime</span>
            <Activity className="h-4 w-4 text-emerald-600" />
          </div>
          <div className="font-mono-num mt-2 text-2xl font-extrabold text-slate-900">
            {uptimePct.toFixed(1)}%
          </div>
        </div>
      </div>

      {/* Stations & Circuit Breaker Health */}
      <div className="grid gap-6 lg:grid-cols-12">
        <div className="vg-card rounded-2xl p-5 lg:col-span-7">
          <h2 className="flex items-center gap-2 font-display text-base font-bold text-slate-900">
            <Building2 className="h-4 w-4 text-emerald-600" />
            Owned Stations ({op.stations.length})
          </h2>
          <div className="mt-4 space-y-3">
            {op.stations.map((st) => (
              <div
                key={st.id}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-100 bg-slate-50 p-3.5 text-xs"
              >
                <div>
                  <div className="font-bold text-slate-900">{st.name}</div>
                  <div className="text-slate-500">{st.address}</div>
                </div>
                <div className="text-right">
                  <span className="rounded-full bg-emerald-50 px-2.5 py-0.5 font-bold text-emerald-700">
                    {st.status}
                  </span>
                  <div className="font-mono-num mt-1 font-semibold text-slate-700">
                    ₹{st.pricePerKwh.toFixed(2)}/kWh
                  </div>
                </div>
              </div>
            ))}
            {op.stations.length === 0 && (
              <p className="rounded-xl border border-dashed border-slate-200 p-6 text-center text-xs text-slate-400">
                No stations assigned yet.
              </p>
            )}
          </div>
        </div>

        <div className="vg-card rounded-2xl p-5 lg:col-span-5">
          <h2 className="font-display text-base font-bold text-slate-900">
            OCPP Circuit Breaker Health
          </h2>
          <div className="mt-4 space-y-3">
            {op.chargerCircuitHealth.map((h) => {
              const isOpen = h.circuitBreakerState.toUpperCase() === 'OPEN';
              return (
                <div
                  key={h.operatorCode}
                  className="flex items-center justify-between rounded-xl border border-slate-100 bg-slate-50 p-3 text-xs"
                >
                  <div>
                    <div className="font-bold text-slate-900">{h.operatorCode}</div>
                    <div className="text-[11px] text-slate-500">
                      {h.protocol} •{' '}
                      <span className="font-mono-num">{h.chargerCount} chargers</span>
                    </div>
                  </div>
                  <span
                    className={`rounded-full px-2.5 py-0.5 font-bold ${
                      isOpen ? 'bg-rose-50 text-rose-700' : 'bg-emerald-50 text-emerald-700'
                    }`}
                  >
                    {h.circuitBreakerState}
                  </span>
                </div>
              );
            })}
          </div>
        </div>
      </div>

      {/* Settlement Payout Batches */}
      <section className="vg-card overflow-hidden rounded-2xl">
        <div className="border-b border-slate-100 px-5 py-4">
          <h2 className="font-display text-base font-bold text-slate-900">
            Settlement Payout Batches ({op.settlementSummary.payoutCount})
          </h2>
        </div>
        {op.settlementSummary.recentPayouts.length === 0 ? (
          <div className="flex flex-col items-center p-10 text-center">
            <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-100 text-slate-400">
              <Landmark className="h-6 w-6" />
            </div>
            <p className="mt-3 text-xs font-semibold text-slate-600">
              No payout batches generated yet.
            </p>
          </div>
        ) : (
          <div className="divide-y divide-slate-100">
            {op.settlementSummary.recentPayouts.map((p) => (
              <div
                key={p.payoutId}
                className="flex flex-wrap items-center justify-between gap-4 px-5 py-4 text-xs"
              >
                <div>
                  <div className="flex items-center gap-2">
                    <span className="font-mono-num font-bold text-slate-900">
                      Payout #{p.payoutId}
                    </span>
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                        p.status === 'PAID'
                          ? 'bg-emerald-50 text-emerald-700'
                          : 'bg-amber-50 text-amber-700'
                      }`}
                    >
                      {p.status}
                    </span>
                  </div>
                  <p className="mt-0.5 text-slate-500">
                    <span className="font-mono-num">{p.sessionCount}</span> settled sessions •
                    Ledger Txn: {p.ledgerTxnId ?? 'Pending'}
                  </p>
                </div>
                <span className="font-mono-num text-base font-extrabold text-slate-900">
                  ₹{p.amount.toFixed(2)}
                </span>
              </div>
            ))}
          </div>
        )}
      </section>
    </div>
  );
}
