import { Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import { Navbar } from './components/layout/Navbar';
import { ProtectedRoute } from './components/layout/ProtectedRoute';
import { VehicleSelectorModal } from './components/layout/VehicleSelectorModal';
import { AuthPage } from './pages/AuthPage';
import { DriverCockpitPage } from './pages/DriverCockpitPage';
import { ExplorePage } from './pages/ExplorePage';
import { HistoryPage } from './pages/HistoryPage';
import { NotificationsPage } from './pages/NotificationsPage';
import { OperatorConsolePage } from './pages/OperatorConsolePage';
import { StationDetailPage } from './pages/StationDetailPage';

function PersistentAuthLayout() {
  const location = useLocation();
  const mode = location.pathname === '/register' ? 'register' : 'login';
  return (
    <>
      <AuthPage mode={mode} />
      <Outlet />
    </>
  );
}

export function App() {
  return (
    <div className="min-h-screen bg-[var(--vg-canvas)] text-[var(--vg-ink)]">
      <Navbar />
      <VehicleSelectorModal />
      <main>
        <Routes>
          <Route path="/" element={<Navigate to="/explore" replace />} />
          <Route element={<PersistentAuthLayout />}>
            <Route path="/login" element={null} />
            <Route path="/register" element={null} />
          </Route>
          <Route path="/explore" element={<ExplorePage />} />
          <Route path="/stations/:stationId" element={<StationDetailPage />} />
          <Route
            path="/dashboard"
            element={
              <ProtectedRoute>
                <DriverCockpitPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/history"
            element={
              <ProtectedRoute>
                <HistoryPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/notifications"
            element={
              <ProtectedRoute>
                <NotificationsPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/operator"
            element={
              <ProtectedRoute allowedRoles={['OPERATOR', 'ADMIN']}>
                <OperatorConsolePage />
              </ProtectedRoute>
            }
          />
          <Route path="*" element={<Navigate to="/explore" replace />} />
        </Routes>
      </main>
    </div>
  );
}

export default App;
