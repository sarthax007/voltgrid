import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AlertTriangle, Download, FileText, ReceiptText, X, Zap } from 'lucide-react';
import { Link } from 'react-router-dom';
import { driverApi } from '../api/bffClient';
import type { InvoiceItem } from '../api/types';
import { useToast } from '../context/toastContext';

export function HistoryPage() {
  const { pushToast } = useToast();
  const [selectedInvoice, setSelectedInvoice] = useState<InvoiceItem | null>(null);
  const [downloadingSessionId, setDownloadingSessionId] = useState<number | null>(null);
  const [downloadError, setDownloadError] = useState<string | null>(null);

  const historyQuery = useQuery({
    queryKey: ['driver-history'],
    queryFn: () => driverApi.history(),
  });

  const handleDownloadPdf = async (sessionId: number, invoiceNumber: string) => {
    setDownloadError(null);
    setDownloadingSessionId(sessionId);
    try {
      const blob = await driverApi.downloadInvoicePdf(sessionId);
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${invoiceNumber || `voltgrid-invoice-${sessionId}`}.pdf`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      pushToast({
        kind: 'success',
        title: 'Tax invoice PDF ready',
        description: `${invoiceNumber || `Invoice #${sessionId}`} downloaded.`,
      });
    } catch (err) {
      const msg = (err as Error)?.message ?? 'Unable to download PDF invoice.';
      setDownloadError(msg);
      pushToast({ kind: 'error', title: 'PDF download failed', description: msg });
    } finally {
      setDownloadingSessionId(null);
    }
  };

  if (historyQuery.isLoading) {
    return (
      <div className="mx-auto max-w-6xl space-y-4 px-4 py-8 sm:px-6">
        <div className="vg-card h-20 animate-pulse rounded-2xl p-5" />
        <div className="vg-card h-56 animate-pulse rounded-2xl p-6" />
        <div className="vg-card h-44 animate-pulse rounded-2xl p-6" />
      </div>
    );
  }

  if (historyQuery.isError || !historyQuery.data) {
    return (
      <div className="mx-auto max-w-3xl px-4 py-10 sm:px-6">
        <div className="vg-card rounded-2xl border-rose-200 p-6 text-center">
          <AlertTriangle className="mx-auto h-8 w-8 text-rose-600" />
          <h2 className="mt-2 text-lg font-bold text-slate-900">History unavailable</h2>
          <p className="mt-1 text-xs text-slate-500">
            {(historyQuery.error as Error)?.message ?? 'Unable to fetch billing records.'}
          </p>
        </div>
      </div>
    );
  }

  const { sessions, invoices } = historyQuery.data;

  return (
    <div className="mx-auto max-w-[1600px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
      <div className="vg-fade-up flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-slate-900">
            Charging History &amp; Tax Invoices
          </h1>
          <p className="text-xs text-slate-500">
            Completed sessions, itemized GST billing receipts, and downloadable PDF invoices
          </p>
        </div>
        <Link
          to="/explore"
          className="rounded-xl border border-slate-200 bg-white px-3.5 py-2 text-xs font-bold text-slate-700 hover:bg-slate-50"
        >
          Find Station
        </Link>
      </div>

      {downloadError && (
        <div
          role="alert"
          className="rounded-xl border border-rose-200 bg-rose-50 px-4 py-2.5 text-xs font-semibold text-rose-700"
        >
          {downloadError}
        </div>
      )}

      {/* Wide 12-Column Grid: Invoices (7 cols) + Session Records (5 cols) */}
      <div className="grid items-start gap-6 lg:grid-cols-12">
        {/* Invoices List */}
        <section className="vg-card vg-fade-up vg-stagger-1 overflow-hidden rounded-2xl lg:col-span-7">
          <div className="flex items-center justify-between border-b border-slate-100 px-5 py-4">
            <h2 className="flex items-center gap-2 font-display text-base font-bold text-slate-900">
              <ReceiptText className="h-4 w-4 text-emerald-600" />
              Billing Invoices ({invoices.length})
            </h2>
          </div>

          {invoices.length === 0 ? (
            <div className="flex flex-col items-center p-10 text-center">
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-slate-100 text-slate-400">
                <ReceiptText className="h-6 w-6" />
              </div>
              <h3 className="mt-3 text-sm font-bold text-slate-900">No invoices yet</h3>
              <p className="mt-1 max-w-sm text-xs text-slate-500">
                Completed charging sessions automatically generate GST-compliant receipts here.
              </p>
            </div>
          ) : (
            <div className="divide-y divide-slate-100">
              {invoices.map((inv) => (
                <div
                  key={inv.invoiceId}
                  className="flex flex-wrap items-center justify-between gap-4 px-5 py-4 hover:bg-slate-50/70"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-mono-num text-sm font-bold text-slate-900">
                        {inv.invoiceNumber}
                      </span>
                      <span className="rounded-full bg-emerald-50 px-2.5 py-0.5 text-[11px] font-bold text-emerald-700">
                        {inv.settlementStatus ?? 'SETTLED'}
                      </span>
                    </div>
                    <p className="mt-0.5 text-xs text-slate-500">
                      Session #{inv.sessionId} • Energy:{' '}
                      <span className="font-mono-num font-semibold">
                        {inv.energyKwh.toFixed(2)} kWh
                      </span>
                    </p>
                  </div>

                  <div className="flex items-center gap-3">
                    <span className="font-mono-num text-base font-extrabold text-slate-900">
                      ₹{inv.totalAmount.toFixed(2)}
                    </span>
                    <button
                      type="button"
                      onClick={() => setSelectedInvoice(inv)}
                      className="inline-flex items-center gap-1 rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs font-bold text-slate-700 hover:bg-slate-100"
                    >
                      <FileText className="h-3.5 w-3.5" />
                      Receipt
                    </button>
                    <button
                      type="button"
                      disabled={downloadingSessionId === inv.sessionId}
                      onClick={() => handleDownloadPdf(inv.sessionId, inv.invoiceNumber)}
                      className="inline-flex items-center gap-1 rounded-xl bg-sky-600 px-3 py-1.5 text-xs font-bold text-white hover:bg-sky-700 disabled:opacity-60"
                    >
                      <Download className="h-3.5 w-3.5" />
                      {downloadingSessionId === inv.sessionId ? 'Downloading…' : 'Download PDF'}
                    </button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </section>

        {/* Sessions Log */}
        <section className="vg-card vg-fade-up vg-stagger-2 overflow-hidden rounded-2xl lg:col-span-5">
          <div className="border-b border-slate-100 px-5 py-4">
            <h2 className="font-display text-base font-bold text-slate-900">
              Session Records ({sessions.length})
            </h2>
          </div>
          {sessions.length === 0 ? (
            <div className="flex flex-col items-center p-10 text-center">
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-500">
                <Zap className="h-6 w-6" />
              </div>
              <p className="mt-3 text-xs font-semibold text-slate-600">
                No session history recorded yet.
              </p>
            </div>
          ) : (
            <div className="divide-y divide-slate-100">
              {sessions.map((s) => (
                <div
                  key={s.sessionId}
                  className="flex flex-wrap items-center justify-between gap-3 px-5 py-3.5 text-xs"
                >
                  <div>
                    <span className="font-mono-num font-bold text-slate-900">
                      Session #{s.sessionId}
                    </span>{' '}
                    <span className="text-slate-500">
                      • Charger #{s.chargerId} ({s.status})
                    </span>
                  </div>
                  <div className="flex items-center gap-4 font-mono-num font-semibold text-slate-700">
                    <span>{s.energyKwh.toFixed(2)} kWh</span>
                    <span>Peak {(s.peakPowerKw ?? s.currentPowerKw).toFixed(1)} kW</span>
                  </div>
                </div>
              ))}
            </div>
          )}
        </section>
      </div>

      {/* Itemized Receipt Drawer */}
      {selectedInvoice && (
        <div
          role="dialog"
          aria-modal="true"
          aria-label="Invoice Receipt Breakdown"
          className="fixed inset-0 z-50 flex justify-end bg-slate-950/40 backdrop-blur-xs"
        >
          <div className="flex h-full w-full max-w-md flex-col justify-between bg-white p-6 shadow-2xl">
            <div>
              <div className="flex items-center justify-between border-b border-slate-100 pb-4">
                <div>
                  <h3 className="font-display text-lg font-bold text-slate-900">
                    {selectedInvoice.invoiceNumber}
                  </h3>
                  <p className="text-xs text-slate-500">Session #{selectedInvoice.sessionId}</p>
                </div>
                <button
                  type="button"
                  onClick={() => setSelectedInvoice(null)}
                  aria-label="Close receipt drawer"
                  className="rounded-full p-1.5 text-slate-400 hover:bg-slate-100"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>

              <dl className="mt-5 space-y-3 text-sm">
                <div className="flex justify-between">
                  <dt className="text-slate-500">Energy Delivered</dt>
                  <dd className="font-mono-num font-bold text-slate-900">
                    {selectedInvoice.energyKwh.toFixed(3)} kWh
                  </dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-slate-500">Currency</dt>
                  <dd className="font-bold text-slate-800">{selectedInvoice.currency}</dd>
                </div>
                <div className="flex justify-between">
                  <dt className="text-slate-500">Settlement Status</dt>
                  <dd className="font-bold text-emerald-700">
                    {selectedInvoice.settlementStatus ?? 'SETTLED'}
                  </dd>
                </div>
                <div className="flex justify-between border-t border-slate-100 pt-3 text-base">
                  <dt className="font-bold text-slate-900">Total Billed (incl. GST)</dt>
                  <dd className="font-mono-num font-extrabold text-slate-900">
                    ₹{selectedInvoice.totalAmount.toFixed(2)}
                  </dd>
                </div>
              </dl>
            </div>

            <button
              type="button"
              onClick={() =>
                handleDownloadPdf(selectedInvoice.sessionId, selectedInvoice.invoiceNumber)
              }
              className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-sky-600 px-4 py-2.5 text-sm font-bold text-white hover:bg-sky-700"
            >
              <Download className="h-4 w-4" />
              Download Tax Invoice PDF
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
