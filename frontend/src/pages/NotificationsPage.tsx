import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Bell, Check, CheckCircle2, Mail, MessageSquare, Smartphone } from 'lucide-react';
import { driverApi } from '../api/bffClient';
import { useToast } from '../context/toastContext';

function channelIcon(channel: string) {
  switch (channel.toUpperCase()) {
    case 'EMAIL':
      return <Mail className="h-4 w-4 text-sky-600" />;
    case 'SMS':
      return <MessageSquare className="h-4 w-4 text-amber-600" />;
    case 'PUSH':
      return <Smartphone className="h-4 w-4 text-emerald-600" />;
    default:
      return <Bell className="h-4 w-4 text-slate-600" />;
  }
}

export function NotificationsPage() {
  const queryClient = useQueryClient();
  const { pushToast } = useToast();
  const [filter, setFilter] = useState<'ALL' | 'UNREAD'>('ALL');

  const notificationsQuery = useQuery({
    queryKey: ['notifications-list'],
    queryFn: () => driverApi.listNotifications(),
  });

  const markReadMutation = useMutation({
    mutationFn: (id: number) => driverApi.markNotificationRead(id),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['notifications-list'] });
      queryClient.invalidateQueries({ queryKey: ['notifications-badge'] });
      queryClient.invalidateQueries({ queryKey: ['driver-dashboard'] });
      pushToast({ kind: 'success', title: 'Notification marked as read' });
    },
    onError: () => {
      pushToast({
        kind: 'error',
        title: 'Action failed',
        description: 'Could not update notification status.',
      });
    },
  });

  const items = useMemo(() => {
    const raw = notificationsQuery.data ?? [];
    return filter === 'UNREAD' ? raw.filter((n) => !n.readAt) : raw;
  }, [notificationsQuery.data, filter]);

  return (
    <div className="mx-auto max-w-[1440px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
      <div className="vg-fade-up flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-slate-900">
            Notification Center
          </h1>
          <p className="text-xs text-slate-500">
            Reservation confirmations, live charging completion alerts, and billing receipts
          </p>
        </div>

        <div className="flex rounded-xl border border-slate-200 bg-white p-1 text-xs font-bold">
          <button
            type="button"
            onClick={() => setFilter('ALL')}
            className={`rounded-lg px-3 py-1 ${
              filter === 'ALL' ? 'bg-emerald-600 text-white' : 'text-slate-600'
            }`}
          >
            All
          </button>
          <button
            type="button"
            onClick={() => setFilter('UNREAD')}
            className={`rounded-lg px-3 py-1 ${
              filter === 'UNREAD' ? 'bg-emerald-600 text-white' : 'text-slate-600'
            }`}
          >
            Unread Only
          </button>
        </div>
      </div>

      {notificationsQuery.isLoading ? (
        <div className="space-y-3">
          {[1, 2, 3].map((i) => (
            <div key={i} className="vg-card h-24 animate-pulse rounded-2xl p-4" />
          ))}
        </div>
      ) : items.length === 0 ? (
        <div className="vg-card flex flex-col items-center rounded-2xl p-10 text-center">
          <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-emerald-50 text-emerald-600">
            <Bell className="h-6 w-6" />
          </div>
          <h3 className="mt-3 text-sm font-bold text-slate-900">All caught up</h3>
          <p className="mt-1 max-w-sm text-xs text-slate-500">
            No {filter === 'UNREAD' ? 'unread ' : ''}notifications to display right now.
          </p>
        </div>
      ) : (
        <div className="vg-fade-up vg-stagger-1 grid gap-4 lg:grid-cols-2">
          {items.map((n) => {
            const isUnread = !n.readAt;
            return (
              <div
                key={n.id}
                className={`vg-card vg-tilt-card flex flex-wrap items-start justify-between gap-4 rounded-2xl p-4 transition-colors ${
                  isUnread ? 'border-emerald-200 bg-emerald-50/30' : ''
                }`}
              >
                <div className="flex items-start gap-3">
                  <span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-white shadow-xs">
                    {channelIcon(n.channel)}
                  </span>
                  <div>
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-sm font-bold text-slate-900">{n.subject}</span>
                      <span className="rounded-md bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-600">
                        {n.channel}
                      </span>
                      {isUnread && (
                        <span className="rounded-full bg-emerald-600 px-2 py-0.5 text-[10px] font-bold text-white">
                          Unread
                        </span>
                      )}
                    </div>
                    <p className="mt-1 text-xs text-slate-600">{n.body}</p>
                  </div>
                </div>

                {isUnread ? (
                  <button
                    type="button"
                    disabled={markReadMutation.isPending}
                    onClick={() => markReadMutation.mutate(n.id)}
                    className="inline-flex items-center gap-1 rounded-xl border border-emerald-200 bg-white px-3 py-1.5 text-xs font-bold text-emerald-700 hover:bg-emerald-50"
                  >
                    <Check className="h-3.5 w-3.5" />
                    Mark as Read
                  </button>
                ) : (
                  <span className="inline-flex items-center gap-1 text-xs font-semibold text-slate-400">
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    Read
                  </span>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
