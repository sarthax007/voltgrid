import { Navigate, useLocation } from 'react-router-dom';
import type { ReactNode } from 'react';
import type { UserRole } from '../../api/types';
import { useAuth } from '../../context/authContext';

export function ProtectedRoute({
  allowedRoles,
  children,
}: {
  allowedRoles?: UserRole[];
  children: ReactNode;
}) {
  const { user, loading } = useAuth();
  const location = useLocation();

  if (loading) {
    return (
      <div className="mx-auto flex max-w-5xl items-center justify-center p-12">
        <div className="vg-card rounded-2xl px-6 py-4 text-sm font-medium text-slate-600">
          Verifying VoltGrid session…
        </div>
      </div>
    );
  }

  if (!user) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  }

  if (allowedRoles && !allowedRoles.includes(user.role)) {
    return (
      <div className="mx-auto max-w-xl p-8">
        <div className="vg-card rounded-2xl border-rose-200 p-6 text-center">
          <h2 className="text-lg font-bold text-slate-900">Restricted Access</h2>
          <p className="mt-2 text-sm text-slate-600">
            This console requires an <strong>{allowedRoles.join(' or ')}</strong> account. You are
            signed in as <strong>{user.role}</strong>.
          </p>
        </div>
      </div>
    );
  }

  return <>{children}</>;
}
