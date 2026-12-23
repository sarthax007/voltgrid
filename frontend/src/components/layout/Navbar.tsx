import { useQuery } from '@tanstack/react-query';
import {
  ArrowRight,
  Bell,
  Car,
  Compass,
  Gauge,
  LogOut,
  MapPin,
  ReceiptText,
  ShieldCheck,
  Zap,
} from 'lucide-react';
import { Link, NavLink, useLocation, useNavigate } from 'react-router-dom';
import { driverApi } from '../../api/bffClient';
import { useAuth } from '../../context/authContext';
import { useGlobalSseStatus } from '../../context/sseStatusStore';
import { useVehicle } from '../../context/vehicleContext';

export function Navbar() {
  const { user, logout } = useAuth();
  const { selectedVehicle, openVehicleModal } = useVehicle();
  const sseStatus = useGlobalSseStatus();
  const navigate = useNavigate();
  const location = useLocation();
  const isAuthRoute = location.pathname === '/login' || location.pathname === '/register';
  const isRegisterRoute = location.pathname === '/register';

  const notificationsQuery = useQuery({
    queryKey: ['notifications-badge', user?.id],
    queryFn: () => driverApi.listNotifications(),
    enabled: Boolean(user),
    staleTime: 20_000,
  });

  const unreadCount = notificationsQuery.data?.filter((n) => !n.readAt).length ?? 0;

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

  const navLinkClass = ({ isActive }: { isActive: boolean }) =>
    `vg-press inline-flex items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold ${
      isActive
        ? 'bg-emerald-50 text-emerald-700 shadow-2xs'
        : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
    }`;

  return (
    <header
      className={`sticky top-0 z-40 border-b backdrop-blur ${
        isAuthRoute ? 'border-emerald-100/70 bg-[#eef9f3]/90' : 'border-emerald-100/80 bg-white/95'
      }`}
    >
      <div className="mx-auto flex min-h-16 max-w-[1600px] flex-wrap items-center justify-between gap-3 px-4 py-2 sm:px-6 lg:px-8">
        <div className="flex items-center gap-4">
          <Link to="/explore" className="flex items-center gap-2.5">
            <span className="flex h-9 w-9 items-center justify-center rounded-full bg-emerald-600 text-white shadow-xs">
              <Zap className="h-4.5 w-4.5" />
            </span>
            <div className="flex items-center gap-2.5">
              <span className="font-display text-lg font-extrabold tracking-tight text-slate-900">
                Volt<span className="text-emerald-600">Grid</span>
              </span>
              <span className="hidden h-4 w-px bg-slate-300 sm:inline-block" />
              <span className="hidden text-xs font-medium tracking-wide text-slate-500 sm:inline-block">
                Find • Charge • Go
              </span>
            </div>
          </Link>

          {!isAuthRoute && (
            <span
              className={`hidden items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[11px] font-semibold sm:inline-flex ${
                sseStatus === 'connected'
                  ? 'bg-emerald-50 text-emerald-700'
                  : sseStatus === 'reconnecting'
                    ? 'bg-amber-50 text-amber-700'
                    : 'bg-slate-100 text-slate-500'
              }`}
            >
              <span
                className={`h-1.5 w-1.5 rounded-full ${
                  sseStatus === 'connected'
                    ? 'animate-pulse bg-emerald-500'
                    : sseStatus === 'reconnecting'
                      ? 'bg-amber-500'
                      : 'bg-slate-400'
                }`}
              />
              {sseStatus === 'connected'
                ? 'Live SSE Connected'
                : sseStatus === 'reconnecting'
                  ? 'SSE Reconnecting'
                  : 'Live Telemetry Ready'}
            </span>
          )}
        </div>

        {!isAuthRoute && (
          <nav className="flex flex-wrap items-center gap-1">
            <NavLink to="/explore" className={navLinkClass}>
              <Compass className="h-3.5 w-3.5" />
              Explore Map
            </NavLink>

            {user && (
              <>
                <NavLink to="/dashboard" className={navLinkClass}>
                  <Gauge className="h-3.5 w-3.5" />
                  Driver Cockpit
                </NavLink>
                <NavLink to="/history" className={navLinkClass}>
                  <ReceiptText className="h-3.5 w-3.5" />
                  History & Bills
                </NavLink>
                <NavLink to="/notifications" className={navLinkClass}>
                  <Bell className="h-3.5 w-3.5" />
                  Alerts
                  {unreadCount > 0 && (
                    <span className="ml-0.5 rounded-full bg-emerald-600 px-1.5 py-0.2 font-mono-num text-[10px] font-bold text-white">
                      {unreadCount}
                    </span>
                  )}
                </NavLink>
              </>
            )}

            {user && (user.role === 'OPERATOR' || user.role === 'ADMIN') && (
              <NavLink to="/operator" className={navLinkClass}>
                <ShieldCheck className="h-3.5 w-3.5" />
                Operator Console
              </NavLink>
            )}
          </nav>
        )}

        <div className="flex items-center gap-2">
          {!isAuthRoute && (
            <button
              type="button"
              onClick={openVehicleModal}
              className="vg-press inline-flex items-center gap-1.5 rounded-xl border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs font-semibold text-slate-700 hover:border-emerald-300 hover:bg-emerald-50 hover:text-emerald-700"
            >
              <Car className="h-3.5 w-3.5 text-emerald-600" />
              <span>
                {selectedVehicle
                  ? `${selectedVehicle.make} ${selectedVehicle.model}`
                  : 'My EV Vehicle'}
              </span>
            </button>
          )}

          {user ? (
            <div className="flex items-center gap-2 border-l border-slate-200 pl-2">
              <div className="hidden text-right md:block">
                <div className="text-xs font-bold text-slate-900">{user.username}</div>
                <div className="text-[10px] font-semibold text-emerald-700">{user.role}</div>
              </div>
              <button
                type="button"
                onClick={handleLogout}
                aria-label="Sign out"
                className="inline-flex items-center gap-1 rounded-lg border border-slate-200 px-2.5 py-1.5 text-xs font-semibold text-slate-700 transition hover:border-rose-200 hover:bg-rose-50 hover:text-rose-700"
              >
                <LogOut className="h-3.5 w-3.5" />
                <span className="hidden sm:inline">Logout</span>
              </button>
            </div>
          ) : isAuthRoute ? (
            <div className="flex items-center gap-3">
              <NavLink
                to="/explore"
                className="vg-press inline-flex items-center gap-1.5 rounded-xl px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-emerald-100/60 hover:text-emerald-900"
              >
                <MapPin className="h-3.5 w-3.5 text-emerald-600" />
                <span>Explore Map</span>
              </NavLink>
              <Link
                to={isRegisterRoute ? '/login' : '/register'}
                replace
                className="vg-press inline-flex items-center gap-1.5 rounded-full bg-emerald-600 px-4 py-1.5 text-xs font-bold text-white shadow-xs transition hover:bg-emerald-700"
              >
                <span>{isRegisterRoute ? 'Login' : 'Register'}</span>
                <ArrowRight className="h-3.5 w-3.5" />
              </Link>
            </div>
          ) : (
            <div className="flex items-center gap-2">
              <div className="flex items-center gap-1.5 pl-1">
                <Link
                  to="/login"
                  className="rounded-xl px-3.5 py-1.5 text-xs font-semibold text-slate-700 transition hover:bg-slate-100"
                >
                  Login
                </Link>
                <Link
                  to="/register"
                  className="vg-press inline-flex items-center gap-1 rounded-full bg-emerald-600 px-4 py-1.5 text-xs font-bold text-white shadow-xs transition hover:bg-emerald-700"
                >
                  <span>Register</span>
                  <ArrowRight className="h-3.5 w-3.5" />
                </Link>
              </div>
            </div>
          )}
        </div>
      </div>
    </header>
  );
}
