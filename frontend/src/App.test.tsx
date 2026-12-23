import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import type { UserProfile } from './api/types';
import { AuthProvider } from './context/AuthProvider';
import { ToastProvider } from './context/ToastProvider';
import { VehicleProvider } from './context/VehicleProvider';
import { MockEventSource } from './test/setup';

interface MockFetchState {
  currentUser: UserProfile | null;
  exploreDegraded: string[];
  failNextExploreCount: number;
  forceDirectionsOffline: boolean;
  notificationsRead: boolean;
  capturedCalls: Array<{ url: string; method: string; headers: Headers; body?: string }>;
}

function createJsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', 'X-Trace-Id': 'trace-test-1' },
  });
}

function setupMockFetch(initialUser: UserProfile | null = null): MockFetchState {
  const state: MockFetchState = {
    currentUser: initialUser,
    exploreDegraded: [],
    failNextExploreCount: 0,
    forceDirectionsOffline: false,
    notificationsRead: false,
    capturedCalls: [],
  };

  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      const method = (init?.method ?? 'GET').toUpperCase();
      const headers = new Headers(init?.headers);
      const bodyStr = typeof init?.body === 'string' ? init.body : undefined;
      state.capturedCalls.push({ url, method, headers, body: bodyStr });

      if (url.endsWith('/api/v1/bff/auth/me')) {
        return state.currentUser
          ? createJsonResponse(state.currentUser)
          : createJsonResponse(
              { code: 'UNAUTHORIZED', message: 'Not signed in', traceId: 't1' },
              401,
            );
      }

      if (url.endsWith('/api/v1/bff/auth/login') && method === 'POST') {
        const parsed = bodyStr ? (JSON.parse(bodyStr) as { identifier?: string }) : {};
        const identifier = parsed.identifier ?? 'driver@voltgrid.io';
        const role = identifier.includes('operator') ? 'OPERATOR' : 'DRIVER';
        state.currentUser = {
          id: role === 'OPERATOR' ? 7 : 42,
          email: identifier.includes('@') ? identifier : `${identifier}@voltgrid.io`,
          username: role === 'OPERATOR' ? 'op_tata' : 'driver42',
          role,
        };
        return createJsonResponse({
          authenticated: true,
          cookieSession: true,
          expiresInSeconds: 900,
          user: state.currentUser,
        });
      }

      if (url.endsWith('/api/v1/bff/auth/logout') && method === 'POST') {
        state.currentUser = null;
        return new Response(null, { status: 204 });
      }

      if (url.startsWith('/api/v1/bff/stations/explore') || url.startsWith('/api/v1/bff/explore')) {
        if (state.failNextExploreCount > 0) {
          state.failNextExploreCount -= 1;
          return createJsonResponse(
            {
              code: 'UPSTREAM_UNAVAILABLE',
              message: '502 Bad Gateway while backend restarts',
              traceId: 'tr-502',
            },
            502,
          );
        }
        const parsed = new URL(url, 'http://localhost');
        const queryLat = Number(parsed.searchParams.get('lat') ?? '12.9716');
        if (Math.abs(queryLat - 19.076) < 0.6) {
          return createJsonResponse({
            items: [
              {
                id: 20,
                externalId: 'ST-BOM-20',
                name: 'Bandra Linking Rd Hub',
                address: 'Linking Rd, Bandra West, Mumbai',
                geohash: 'te7ud',
                latitude: 19.06,
                longitude: 72.835,
                distanceKm: 4.8,
                operatorId: 'ATHER',
                operatorName: 'Ather Grid',
                stationStatus: 'AVAILABLE',
                liveAvailabilityStatus: 'AVAILABLE',
                freeSlots: 2,
                staleAvailability: false,
                quotedPricePerKwh: 16.0,
                basePricePerKwh: 16.0,
                estimatedTotalAmount: 320.0,
                currency: 'INR',
                connectors: [{ connectorType: 'CCS2', maxPowerKw: 60, chargerCount: 2 }],
              },
              {
                id: 21,
                externalId: 'ST-BOM-21',
                name: 'BKC Jio World Drive Superhub',
                address: 'Bandra Kurla Complex, Mumbai',
                geohash: 'te7uf',
                latitude: 19.068,
                longitude: 72.868,
                distanceKm: 1.4,
                operatorId: 'TATA-PWR',
                operatorName: 'Tata Power EZ Charge',
                stationStatus: 'AVAILABLE',
                liveAvailabilityStatus: 'AVAILABLE',
                freeSlots: 4,
                staleAvailability: false,
                quotedPricePerKwh: 21.0,
                basePricePerKwh: 19.0,
                estimatedTotalAmount: 420.0,
                currency: 'INR',
                connectors: [{ connectorType: 'CCS2', maxPowerKw: 120, chargerCount: 4 }],
              },
            ],
            page: 0,
            size: 30,
            totalElements: 2,
            totalPages: 1,
            hasNext: false,
            geohashPrefixes: ['te7u'],
            degradedServices: state.exploreDegraded,
            durationMs: 11,
            traceId: 'tr-bom',
          });
        }
        return createJsonResponse({
          items: [
            {
              id: 10,
              externalId: 'ST-BLR-10',
              name: 'Indiranagar SuperHub',
              address: '100 Ft Rd, Bengaluru',
              geohash: 'tdr1y',
              latitude: 12.97,
              longitude: 77.59,
              distanceKm: 0.8,
              operatorId: 'TATA-PWR',
              operatorName: 'Tata Power EZ',
              stationStatus: 'AVAILABLE',
              liveAvailabilityStatus: 'AVAILABLE',
              freeSlots: 3,
              staleAvailability: false,
              quotedPricePerKwh: 19.5,
              basePricePerKwh: 16.0,
              estimatedTotalAmount: 420.0,
              currency: 'INR',
              connectors: [{ connectorType: 'CCS2', maxPowerKw: 120, chargerCount: 2 }],
            },
            {
              id: 11,
              externalId: 'ST-BLR-11',
              name: 'Koramangala Legacy Bay',
              address: '80 Ft Rd, Bengaluru',
              geohash: 'tdr1z',
              latitude: 12.93,
              longitude: 77.62,
              distanceKm: 3.1,
              operatorId: 'AETHER',
              operatorName: 'Aether Grid',
              stationStatus: 'AVAILABLE',
              liveAvailabilityStatus: 'OCCUPIED',
              freeSlots: 0,
              staleAvailability: false,
              quotedPricePerKwh: 15.0,
              basePricePerKwh: 15.0,
              estimatedTotalAmount: 330.0,
              currency: 'INR',
              connectors: [{ connectorType: 'CHADEMO', maxPowerKw: 50, chargerCount: 1 }],
            },
          ],
          page: 0,
          size: 30,
          totalElements: 2,
          totalPages: 1,
          hasNext: false,
          geohashPrefixes: ['tdr1'],
          degradedServices: state.exploreDegraded,
          durationMs: 14,
          traceId: 'tr-exp',
        });
      }

      if (url === '/api/v1/bff/stations/10/details') {
        return createJsonResponse({
          id: 10,
          externalId: 'ST-BLR-10',
          name: 'Indiranagar SuperHub',
          address: '100 Ft Rd, Bengaluru',
          geohash: 'tdr1y',
          latitude: 12.97,
          longitude: 77.59,
          operatorId: 'TATA-PWR',
          operatorPk: 7,
          operatorName: 'Tata Power EZ',
          active: true,
          stationStatus: 'AVAILABLE',
          chargers: [
            {
              id: 101,
              externalRef: 'BAY-101',
              connectorType: 'CCS2',
              powerKw: 120,
              configuredStatus: 'AVAILABLE',
              liveAvailabilityStatus: 'AVAILABLE',
              freeSlots: 1,
              staleAvailability: false,
            },
          ],
          connectors: [{ connectorType: 'CCS2', maxPowerKw: 120, chargerCount: 1 }],
          tariffBreakdown: {
            basePricePerKwh: 16.0,
            quotedPricePerKwh: 19.5,
            sessionFee: 25.0,
            idleFeePerMin: 5.0,
            freeIdleMinutes: 10,
            gstRate: 0.18,
            estimatedTotalAmount: 489.7,
            currency: 'INR',
            strategyUsed: 'PEAK_TOU',
          },
          degradedServices: [],
          durationMs: 12,
          traceId: 'tr-det',
        });
      }

      if (url === '/api/v1/bff/bookings' && method === 'POST') {
        return createJsonResponse(
          {
            reservationId: 302,
            chargerId: 101,
            userId: '42',
            startTime: '2026-12-22T12:00:00',
            endTime: '2026-12-22T13:00:00',
            status: 'CONFIRMED',
            depositAmount: 300.0,
          },
          201,
        );
      }

      if (url === '/api/v1/bff/driver/dashboard') {
        return createJsonResponse({
          userId: '42',
          activeOrUpcomingReservations: [
            {
              reservationId: 301,
              chargerId: 101,
              userId: '42',
              startTime: '2026-12-22T14:00:00',
              endTime: '2026-12-22T15:00:00',
              status: 'CONFIRMED',
              depositAmount: 300.0,
            },
          ],
          recentReservations: [],
          activeSession: {
            sessionId: 900,
            chargerId: 101,
            userId: '42',
            status: 'ACTIVE',
            startedAt: new Date(Date.now() - 60_000).toISOString(),
            energyKwh: 12.5,
            currentPowerKw: 88.4,
            socPercent: 68,
            costSoFar: 243.75,
          },
          activeSessionTelemetry: {
            sessionId: 900,
            chargerId: 101,
            status: 'ACTIVE',
            energyKwh: 12.5,
            currentPowerKw: 88.4,
            socPercent: 68,
            costSoFar: 243.75,
          },
          recentInvoices: [],
          unreadNotificationCount: 1,
          unreadNotifications: [],
          degradedServices: [],
          durationMs: 18,
          traceId: 'tr-dash',
        });
      }

      if (url === '/api/v1/bff/sessions/900/stop' && method === 'POST') {
        return createJsonResponse({
          sessionId: 900,
          chargerId: 101,
          userId: '42',
          status: 'COMPLETED',
          energyKwh: 21.5,
          currentPowerKw: 0,
        });
      }

      if (url === '/api/v1/bff/driver/history') {
        return createJsonResponse({
          userId: '42',
          sessions: [
            {
              sessionId: 899,
              chargerId: 101,
              userId: '42',
              status: 'COMPLETED',
              energyKwh: 22.0,
              currentPowerKw: 0,
              peakPowerKw: 118.2,
            },
          ],
          invoices: [
            {
              invoiceId: 801,
              invoiceNumber: 'INV-801',
              sessionId: 899,
              userId: '42',
              energyKwh: 22.0,
              totalAmount: 475.5,
              currency: 'INR',
              settlementStatus: 'SETTLED',
            },
          ],
          reservations: [],
          degradedServices: [],
          durationMs: 10,
          traceId: 'tr-hist',
        });
      }

      if (url === '/api/v1/bff/invoices/899/pdf') {
        return new Response(new Blob(['%PDF-1.4 VoltGrid'], { type: 'application/pdf' }), {
          status: 200,
          headers: { 'Content-Type': 'application/pdf' },
        });
      }

      if (url === '/api/v1/bff/notifications') {
        return createJsonResponse([
          {
            id: 1,
            userId: '42',
            channel: 'IN_APP',
            templateCode: 'RESERVATION_CONFIRMED',
            subject: 'Reservation #301 Confirmed',
            body: 'Your bay at Indiranagar SuperHub is reserved.',
            status: 'SENT',
            readAt: state.notificationsRead ? '2026-12-22T05:00:00Z' : null,
          },
        ]);
      }

      if (url === '/api/v1/bff/notifications/1/read' && method === 'POST') {
        state.notificationsRead = true;
        return createJsonResponse({
          id: 1,
          userId: '42',
          channel: 'IN_APP',
          templateCode: 'RESERVATION_CONFIRMED',
          subject: 'Reservation #301 Confirmed',
          body: 'Your bay at Indiranagar SuperHub is reserved.',
          status: 'SENT',
          readAt: '2026-12-22T05:05:00Z',
        });
      }

      if (url.startsWith('/api/v1/bff/operator/dashboard')) {
        return createJsonResponse({
          operatorId: 7,
          operatorCode: 'TATA-PWR',
          operatorName: 'Tata Power EZ',
          stations: [
            {
              id: 10,
              externalId: 'ST-BLR-10',
              name: 'Indiranagar SuperHub',
              address: '100 Ft Rd',
              status: 'AVAILABLE',
              pricePerKwh: 19.5,
              connectors: [],
            },
          ],
          chargerCircuitHealth: [
            {
              operatorCode: 'TATA-PWR',
              protocol: 'OCPP_JSON',
              behaviorMode: 'HEALTHY',
              circuitBreakerState: 'CLOSED',
              failureRatePct: 0,
              bufferedCalls: 12,
              availableBulkheadCalls: 20,
              chargerCount: 10,
            },
          ],
          recentSessions: [],
          settlementSummary: {
            totalPaidAmount: 9200.0,
            pendingAmount: 5000.0,
            payoutCount: 1,
            currency: 'INR',
            recentPayouts: [
              {
                payoutId: 55,
                operatorId: 7,
                periodStart: '2026-12-01T00:00:00Z',
                periodEnd: '2026-12-20T00:00:00Z',
                amount: 9200.0,
                currency: 'INR',
                status: 'PAID',
                ledgerTxnId: 'PAYOUT-55',
                sessionCount: 18,
              },
            ],
          },
          degradedServices: [],
          durationMs: 16,
          traceId: 'tr-op',
        });
      }

      if (url.startsWith('https://photon.komoot.io/api/')) {
        if (url.includes('Mumbai')) {
          return createJsonResponse({
            features: [
              {
                geometry: { coordinates: [72.8777, 19.076] },
                properties: {
                  osm_id: 771,
                  name: 'Mumbai',
                  state: 'Maharashtra',
                  country: 'India',
                },
              },
            ],
          });
        }
        return createJsonResponse({
          features: [
            {
              geometry: { coordinates: [-122.4194, 37.7749] },
              properties: {
                osm_id: 551,
                name: 'San Francisco',
                state: 'California',
                country: 'United States',
              },
            },
          ],
        });
      }

      if (url.startsWith('/api/v1/bff/directions')) {
        if (state.forceDirectionsOffline) {
          throw new TypeError('Failed to fetch');
        }
        return createJsonResponse({
          coordinates: [
            [12.9716, 77.5946],
            [12.971, 77.592],
            [12.97, 77.59],
          ],
          distanceKm: 4.52,
          durationMin: 10.0,
          provider: 'OSRM',
          estimated: false,
          steps: [
            {
              instruction: 'Turn left onto 100 Ft Rd',
              distanceMeters: 450,
              durationSeconds: 45,
              roadName: '100 Ft Rd',
            },
            {
              instruction: 'Arrive at Indiranagar SuperHub',
              distanceMeters: 4070,
              durationSeconds: 555,
              roadName: 'Indiranagar Main Rd',
            },
          ],
        });
      }

      if (
        url.startsWith('https://router.project-osrm.org/route/v1/driving/') ||
        url.startsWith('https://routing.openstreetmap.de/routed-car/route/v1/driving/')
      ) {
        if (state.forceDirectionsOffline) {
          throw new TypeError('Failed to fetch');
        }
        return createJsonResponse({
          code: 'Ok',
          routes: [
            {
              distance: 4520.0,
              duration: 600.0,
              geometry: {
                type: 'LineString',
                coordinates: [
                  [77.5946, 12.9716],
                  [77.592, 12.971],
                  [77.59, 12.97],
                ],
              },
              legs: [
                {
                  steps: [
                    {
                      distance: 450,
                      duration: 45,
                      name: '100 Ft Rd',
                      maneuver: { type: 'turn', modifier: 'left' },
                    },
                    {
                      distance: 4070,
                      duration: 555,
                      name: 'Indiranagar Main Rd',
                      maneuver: { type: 'arrive' },
                    },
                  ],
                },
              ],
            },
          ],
        });
      }

      return createJsonResponse(
        { code: 'NOT_FOUND', message: 'Unhandled route', traceId: 't0' },
        404,
      );
    }),
  );

  return state;
}

function renderApp(initialPath: string) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={[initialPath]}>
        <ToastProvider>
          <AuthProvider>
            <VehicleProvider>
              <App />
            </VehicleProvider>
          </AuthProvider>
        </ToastProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('VoltGrid Frontend Flows', () => {
  beforeEach(() => {
    MockEventSource.reset();
    window.localStorage.clear();
    Object.defineProperty(navigator, 'geolocation', {
      configurable: true,
      value: { getCurrentPosition: vi.fn() },
    });
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('redirects unauthenticated driver to login, validates fields, sends identifier payload, and enforces operator RBAC', async () => {
    const fetchState = setupMockFetch(null);
    renderApp('/dashboard');

    await screen.findByRole('heading', { name: /Welcome Back!/i });
    const heroImg = screen.getByAltText(
      /Sleek white electric sedan charging at a glowing emerald DC fast charger pedestal/i,
    );
    expect(heroImg).toHaveAttribute('src', '/auth/login-ev-hero.png');
    expect(screen.getByText(/Charge Smarter/i)).toBeInTheDocument();
    expect(screen.getByText(/Travel Further/i)).toBeInTheDocument();
    expect(screen.getByTestId('auth-hero-column').className).toContain('lg:translate-x-0');
    expect(screen.getByTestId('auth-card-column').className).toContain('lg:translate-x-0');

    // Light theme locked (no theme toggle, no GitHub/Apple social auth)
    expect(screen.queryByRole('button', { name: /Toggle color theme/i })).toBeNull();
    expect(screen.queryByText(/Continue with GitHub/i)).toBeNull();
    expect(screen.queryByText(/Continue with Apple/i)).toBeNull();
    expect(screen.getByRole('button', { name: /Continue with Google/i })).toBeInTheDocument();

    // Password show/hide toggle
    const pwdInput = screen.getByLabelText(/^Password$/i);
    expect(pwdInput).toHaveAttribute('type', 'password');
    fireEvent.click(screen.getByRole('button', { name: /Show password/i }));
    expect(pwdInput).toHaveAttribute('type', 'text');

    // Empty submit triggers friendly field-level validation
    fireEvent.click(screen.getByRole('button', { name: /^Login$/i }));
    await screen.findByText(/Enter your registered email address or username\./i);

    fireEvent.change(screen.getByLabelText(/Email Address/i), {
      target: { value: 'driver@voltgrid.io' },
    });
    fireEvent.change(pwdInput, {
      target: { value: 'VoltGrid123!' },
    });
    fireEvent.click(screen.getByRole('button', { name: /^Login$/i }));

    await screen.findByText(/Driver Charging Cockpit/i);
    const loginCall = fetchState.capturedCalls.find((c) => c.url === '/api/v1/bff/auth/login');
    expect(loginCall?.body).toBe(
      JSON.stringify({ identifier: 'driver@voltgrid.io', password: 'VoltGrid123!' }),
    );

    // Non-operator visiting /operator sees Restricted Access
    renderApp('/operator');
    await screen.findByText(/Restricted Access/i);
  });

  it('slides columns horizontally on Login <-> Register switch without unmounting stage', async () => {
    setupMockFetch(null);
    renderApp('/login');

    await screen.findByRole('heading', { name: /Welcome Back!/i });
    const heroCol = screen.getByTestId('auth-hero-column');
    const cardCol = screen.getByTestId('auth-card-column');
    expect(heroCol.className).toContain('lg:translate-x-0');
    expect(cardCol.className).toContain('lg:translate-x-0');

    // Switch via segmented Register tab — keeps parent stage mounted while translating columns
    fireEvent.click(screen.getByRole('tab', { name: /^Register$/i }));
    await screen.findByRole('heading', { name: /Create Account/i });
    const regImg = screen.getByAltText(
      /Sleek white electric SUV parked at a modern solar-canopy fast-charging hub/i,
    );
    expect(regImg).toHaveAttribute('src', '/auth/register-ev-hero.png');
    expect(screen.getByText(/Join India's/i)).toBeInTheDocument();
    expect(screen.getByText(/Fastest EV Grid/i)).toBeInTheDocument();
    expect(screen.getByTestId('auth-hero-column')).toBe(heroCol);
    expect(screen.getByTestId('auth-card-column')).toBe(cardCol);
    expect(heroCol.className).toContain('lg:translate-x-[71.4286%]');
    expect(cardCol.className).toContain('lg:-translate-x-[140%]');
    expect(screen.getByRole('button', { name: /Continue with Google/i })).toBeInTheDocument();

    // Slide back via segmented Login tab
    fireEvent.click(screen.getByRole('tab', { name: /^Login$/i }));
    await screen.findByRole('heading', { name: /Welcome Back!/i });
    expect(heroCol.className).toContain('lg:translate-x-0');
    expect(cardCol.className).toContain('lg:translate-x-0');
    expect(screen.getByRole('button', { name: /Continue with Google/i })).toBeInTheDocument();
  });

  it('filters stations by EV garage compatibility, supports Photon city search, GPS, clustering, banners, and collapsible drawer', async () => {
    const getCurrentPosition = vi.fn((success: PositionCallback) => {
      success({
        coords: {
          latitude: 12.9716,
          longitude: 77.5946,
          accuracy: 80,
          altitude: null,
          altitudeAccuracy: null,
          heading: null,
          speed: null,
          toJSON: () => ({}),
        },
        timestamp: Date.now(),
        toJSON: () => ({}),
      });
    });
    Object.defineProperty(navigator, 'geolocation', {
      configurable: true,
      value: { getCurrentPosition },
    });

    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    renderApp('/explore');

    await screen.findByText('2 EV stations shown near Your Location');
    expect(getCurrentPosition).toHaveBeenCalled();
    expect(document.querySelector('img[src*="tile.openstreetmap.org"]')).not.toBeNull();
    expect(screen.queryByText(/Scanning nearby grid/i)).toBeNull();

    // Radius selector pills & Search This Area button are removed (continuous auto-discovery)
    expect(screen.queryByRole('group', { name: /Search radius/i })).toBeNull();
    expect(screen.queryByRole('button', { name: /Search This Area/i })).toBeNull();

    // Switch between Satellite (Esri) and Street (OSM) layers
    fireEvent.click(screen.getByRole('button', { name: 'Satellite' }));
    expect(document.querySelector('img[src*="arcgisonline.com"]')).not.toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Street' }));

    // Open EV Garage portal modal (z-[9999] in document.body), inspect 3D Showroom & 10%->80% bar
    fireEvent.click(screen.getByRole('button', { name: /Ather 450 Apex/i }));
    const evDialog = await screen.findByRole('dialog', { name: /My EV Vehicle Selector/i });
    expect(evDialog.parentElement).toBe(document.body);
    expect(evDialog.className).toContain('z-[9999]');
    expect(evDialog.className).toContain('backdrop-blur-md');
    expect(screen.getByTestId('vehicle-showroom-3d')).toBeInTheDocument();
    expect(screen.getByText(/10% → 80% Fast Charge/i)).toBeInTheDocument();
    const evImg = await screen.findByAltText(/Ather 450 Apex studio view/i);
    expect(evImg).toHaveAttribute('src', '/vehicles/ather-450-apex.png');

    // All 38 EV Garage vehicle cards load dynamically with distinct model-specific images
    const vehicleThumbImgs = Array.from(evDialog.querySelectorAll('button img')).map((el) =>
      el.getAttribute('src'),
    );
    expect(vehicleThumbImgs.length).toBe(38);
    expect(new Set(vehicleThumbImgs).size).toBe(38);

    // Selecting another vehicle dynamically updates the 3D showroom studio image & specs
    fireEvent.click(screen.getByRole('button', { name: /Tata Curvv\.ev/i }));
    const curvvImg = await screen.findByAltText(/Tata Curvv\.ev studio view/i);
    expect(curvvImg).toHaveAttribute('src', '/vehicles/tata-curvv-ev.png');
    expect(screen.getByText(/on 70 kW DC/i)).toBeInTheDocument();

    // Escape key closes modal cleanly
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(screen.queryByRole('dialog', { name: /My EV Vehicle Selector/i })).toBeNull();

    // Re-open, filter 4-Wheelers, select Tata Nexon.ev LR, verify 10%->80% bar & localStorage persistence
    fireEvent.click(screen.getByRole('button', { name: /Ather 450 Apex/i }));
    fireEvent.click(screen.getByRole('button', { name: '4-Wheelers' }));
    fireEvent.change(screen.getByLabelText(/Search EV garage/i), {
      target: { value: 'Tata Nexon' },
    });
    fireEvent.click(screen.getByRole('button', { name: /Tata Nexon\.ev LR/i }));
    expect(await screen.findByAltText(/Tata Nexon\.ev LR studio view/i)).toHaveAttribute(
      'src',
      '/vehicles/tata-nexon-ev-lr.png',
    );
    expect(screen.getByText(/on 60 kW DC/i)).toBeInTheDocument();

    const checkbox = screen.getByRole('checkbox');
    fireEvent.click(checkbox);
    fireEvent.click(screen.getByRole('button', { name: /Save Vehicle/i }));

    expect(window.localStorage.getItem('voltgrid.selected_vehicle_id')).toBe('tata-nexon-ev-lr');

    await waitFor(() => {
      expect(
        screen.getByText('1 EV stations shown near Your Location • 1 hidden by filters'),
      ).toBeInTheDocument();
    });

    // Clear compatible filter to test city switch & clustering across multiple stations
    fireEvent.click(screen.getByRole('button', { name: /Compatible Connectors Only/i }));
    await screen.findByText('2 EV stations shown near Your Location');

    // "ev station near me" intercepts literal geocoding and offers GPS snap + closest EV hubs
    fireEvent.change(screen.getByLabelText(/Search for a Charging Location/i), {
      target: { value: 'ev station near me' },
    });
    const nearMeSnap = await screen.findByRole('option', {
      name: /Your Live GPS Location — Nearest EV Chargers/i,
    });
    expect(nearMeSnap).toBeInTheDocument();
    expect(fetchState.capturedCalls.some((c) => c.url.includes('ev%20station%20near%20me'))).toBe(
      false,
    );
    fireEvent.click(nearMeSnap);

    // Searching Mumbai switches active viewport/origin to Mumbai-only stations sorted closest-first
    fireEvent.change(screen.getByLabelText(/Search for a Charging Location/i), {
      target: { value: 'Mumbai' },
    });
    const mumbaiOption = await screen.findByRole('option', { name: /Mumbai/i });
    fireEvent.click(mumbaiOption);
    await screen.findByText('2 EV stations shown near Mumbai');
    expect(
      fetchState.capturedCalls.some(
        (c) => c.url.includes('lat=19.076') && c.url.includes('lng=72.8777'),
      ),
    ).toBe(true);
    expect(
      fetchState.capturedCalls.some(
        (c) => c.url.includes('photon.komoot.io/api/') && c.url.includes('location_bias_scale=0.5'),
      ),
    ).toBe(true);
    expect(document.querySelector('[aria-label="Origin location Mumbai"]')).not.toBeNull();
    expect(document.querySelector('[aria-label="Live GPS dot"]')).toBeNull();

    // Zooming out to <= 11 clusters nearby Mumbai hubs; zooming back in restores individual pins
    fireEvent.click(screen.getByRole('button', { name: /Zoom out map/i }));
    fireEvent.click(screen.getByRole('button', { name: /Zoom out map/i }));
    fireEvent.click(screen.getByRole('button', { name: /Zoom out map/i }));
    await waitFor(() => {
      expect(document.querySelector('[data-cluster-count="2"]')).not.toBeNull();
    });
    fireEvent.click(screen.getByRole('button', { name: /Zoom in map/i }));
    fireEvent.click(screen.getByRole('button', { name: /Zoom in map/i }));

    // List View sorts Mumbai stations closest-first with photo banners & 4-corner EV telemetry
    fireEvent.click(screen.getByRole('button', { name: /^List$/i }));
    const stationHeadings = screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent);
    expect(stationHeadings).toEqual(['BKC Jio World Drive Superhub', 'Bandra Linking Rd Hub']);
    const bkcImg = screen.getByAltText('BKC Jio World Drive Superhub EV charging hub');
    const bandraImg = screen.getByAltText('Bandra Linking Rd Hub EV charging hub');
    expect(bkcImg.getAttribute('src')).toMatch(/^\/banners\/.+\.jpg$/);
    expect(bandraImg.getAttribute('src')).toMatch(/^\/banners\/.+\.jpg$/);
    expect(screen.getByText('Tata Power EZ')).toBeInTheDocument();
    expect(screen.getAllByText('Ather Grid').length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText('ULTRA-FAST DC')).toBeInTheDocument();
    expect(screen.getByText('FAST DC')).toBeInTheDocument();
    expect(screen.getByText('4/4 Bays Free')).toBeInTheDocument();
    expect(screen.getByText('2/2 Bays Free')).toBeInTheDocument();
    expect(screen.getAllByText('24/7').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText('120 kW')).toBeInTheDocument();
    expect(screen.getAllByText(/~\d+ min/).length).toBeGreaterThanOrEqual(1);
    fireEvent.error(bkcImg);
    expect(bkcImg.getAttribute('src')).toContain('/banners/statiq-solar-canopy.jpg');
    expect(screen.queryByAltText(/preview/i)).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: /^Map$/i }));

    // Locate Me snaps blue origin pin back to live GPS "Your Location"
    fireEvent.click(screen.getByRole('button', { name: /Locate Me/i }));
    await waitFor(() => {
      expect(document.querySelector('[aria-label="Origin location Your Location"]')).not.toBeNull();
    });
    await screen.findByText('2 EV stations shown near Your Location');

    // 2-column Legend renders all 8 items & toggles pin visibility
    const highPowerToggle = screen.getByRole('button', { name: /High Power/i });
    expect(highPowerToggle).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /Under Repair/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /PlugScore 10/i })).toBeInTheDocument();
    fireEvent.click(highPowerToggle);
    expect(highPowerToggle).toHaveAttribute('aria-pressed', 'false');
    await waitFor(() => {
      expect(
        screen.queryByRole('button', { name: /Select station Indiranagar SuperHub/i }),
      ).toBeNull();
    });
    fireEvent.click(highPowerToggle);

    // Hamburger menu quick controls
    fireEvent.click(screen.getByRole('button', { name: /Open map menu/i }));
    expect(screen.getByLabelText('Map navigation menu')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Close map menu/i }));

    // Click Leaflet marker (SVG teardrop) -> opens left-docked collapsible drawer
    const markerBtn = await screen.findByRole('button', {
      name: /Select station Indiranagar SuperHub/i,
    });
    expect(markerBtn.querySelector('[data-pin-category]')?.getAttribute('data-pin-category')).toBe(
      'highPower',
    );
    fireEvent.click(markerBtn);
    expect(screen.getByLabelText('Selected station drawer')).toBeInTheDocument();
    expect(screen.getByAltText(/Indiranagar SuperHub charging plaza/i)).toHaveAttribute(
      'src',
      '/assets/station-hub-banner.png',
    );
    expect(screen.getByText(/Recent Check-Ins/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Open Google Maps directions/i })).toHaveAttribute(
      'href',
      'https://www.google.com/maps/dir/?api=1&destination=Indiranagar%20SuperHub%20EV%20Charging%20Station%2C%20100%20Ft%20Rd%2C%20Bengaluru&travelmode=driving',
    );

    // Collapse & re-expand left-docked station drawer
    fireEvent.click(screen.getByRole('button', { name: /Collapse station drawer/i }));
    expect(screen.getByRole('button', { name: /Expand station drawer/i })).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /Expand station drawer/i }));
    expect(screen.getByRole('button', { name: /Collapse station drawer/i })).toBeInTheDocument();

    // Trigger instant 0ms Route Planner -> summary & blue route render synchronously with zero spinner
    fireEvent.click(screen.getByRole('button', { name: /Start route to station/i }));
    expect(screen.getByLabelText('In-app route planner')).toBeInTheDocument();
    expect(screen.getByLabelText('Route starting point')).toHaveValue('Your Location');
    expect(screen.getByLabelText('Route destination')).toHaveValue('Indiranagar SuperHub');
    expect(screen.queryByText(/Calculating driving route/i)).toBeNull();
    expect(screen.getByLabelText('Route summary')).toBeInTheDocument();

    // Background road-snapped route upgrades summary cleanly
    await screen.findByText(/10 min/i);
    expect(screen.getByText(/4\.5 km/i)).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Open in Google Maps App/i })).toHaveAttribute(
      'href',
      'https://www.google.com/maps/dir/?api=1&origin=12.9716,77.5946&destination=Indiranagar%20SuperHub%20EV%20Charging%20Station%2C%20100%20Ft%20Rd%2C%20Bengaluru&travelmode=driving',
    );

    // Expand turn-by-turn steps and inspect along-route closest EV stations list ("On Route")
    fireEvent.click(screen.getByRole('button', { name: /Turn-by-Turn/i }));
    expect(screen.getByText(/Turn left onto 100 Ft Rd/i)).toBeInTheDocument();
    expect(screen.getByText('450 m')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: /Find EV Stations Along Route/i }));
    expect(screen.getByLabelText('Closest EV stations list')).toBeInTheDocument();
    expect(screen.getAllByText('On Route').length).toBeGreaterThanOrEqual(2);

    // Swap From <-> To and Clear Route
    fireEvent.click(screen.getByRole('button', { name: /Swap source and destination/i }));
    expect(screen.getByLabelText('Route starting point')).toHaveValue('Indiranagar SuperHub');
    expect(screen.getByLabelText('Route destination')).toHaveValue('Your Location');

    fireEvent.click(screen.getByRole('button', { name: /Clear route/i }));
    expect(screen.queryByLabelText('In-app route planner')).toBeNull();
  }, 15000);

  it('updates station detail via live SSE, renders 3D bay camera presets, and submits idempotent slot booking', async () => {
    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    renderApp('/stations/10');

    await screen.findByRole('heading', { name: 'Indiranagar SuperHub' });
    expect(screen.getByRole('link', { name: /Open Google Maps directions/i })).toHaveAttribute(
      'href',
      'https://www.google.com/maps/dir/?api=1&destination=Indiranagar%20SuperHub%20EV%20Charging%20Station%2C%20100%20Ft%20Rd%2C%20Bengaluru&travelmode=driving',
    );
    expect(screen.getByRole('button', { name: 'Overview' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Bay 1' })).toBeInTheDocument();
    expect(screen.getAllByText('BAY-101').length).toBeGreaterThan(0);

    // Push live charger.status.updated SSE event
    const stationStream = MockEventSource.instances.find((es) =>
      es.url.includes('/api/v1/bff/stream/stations/10'),
    );
    expect(stationStream).toBeDefined();
    act(() => {
      stationStream!.emit('connected', {});
      stationStream!.emit('charger.status.updated', {
        chargerId: '101',
        stationId: 10,
        status: 'OCCUPIED',
        freeSlots: 0,
      });
    });

    await waitFor(() => {
      expect(screen.getAllByText('OCCUPIED').length).toBeGreaterThan(0);
    });

    // Open booking drawer and confirm booking
    fireEvent.click(screen.getAllByRole('button', { name: /Book Slot/i })[0]);
    fireEvent.click(screen.getByRole('button', { name: /Confirm Booking/i }));

    await screen.findByRole('heading', { name: /Reservation #302 CONFIRMED/i });
    const bookCall = fetchState.capturedCalls.find((c) => c.url === '/api/v1/bff/bookings');
    expect(bookCall).toBeDefined();
    expect(bookCall!.headers.get('Idempotency-Key')).toBeTruthy();
    expect(bookCall!.headers.get('X-Trace-Id')).toBeTruthy();
  });

  it('streams live session meter values with radial SoC gauge + sparkline on driver cockpit and stops cleanly', async () => {
    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    renderApp('/dashboard');

    await screen.findByText(/Session #900/i);
    expect(screen.getByLabelText('Battery SoC radial gauge')).toBeInTheDocument();
    expect(screen.getByLabelText('Real-time kW charging curve')).toBeInTheDocument();
    expect(screen.getByText(/Live Meter Cost Breakdown/i)).toBeInTheDocument();

    const sessionStream = MockEventSource.instances.find((es) =>
      es.url.includes('/api/v1/bff/stream/sessions/900'),
    );
    expect(sessionStream).toBeDefined();

    act(() => {
      sessionStream!.emit('connected', {});
      sessionStream!.emit('session.meter_updated', {
        sessionId: 900,
        powerKw: 112.4,
        energyKwh: 21.5,
        socPercent: 82,
        costSoFar: 410.25,
      });
    });

    await waitFor(() => {
      expect(screen.getAllByText('112.4 kW').length).toBeGreaterThan(0);
      expect(screen.getAllByText('21.50 kWh').length).toBeGreaterThan(0);
      expect(screen.getAllByText('82%').length).toBeGreaterThan(0);
      expect(screen.getAllByText('₹410.25').length).toBeGreaterThan(0);
    });

    fireEvent.click(screen.getByRole('button', { name: /Stop Charging & Settle/i }));
    await waitFor(() => {
      expect(screen.getAllByText(/Charging stopped cleanly/i).length).toBeGreaterThan(0);
    });
    const stopCall = fetchState.capturedCalls.find(
      (c) => c.url === '/api/v1/bff/sessions/900/stop',
    );
    expect(stopCall?.headers.get('Idempotency-Key')).toBeTruthy();
  });

  it('downloads tax invoice PDF from history and marks notifications as read', async () => {
    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    renderApp('/history');

    await screen.findByText('INV-801');
    fireEvent.click(screen.getByRole('button', { name: /Download PDF/i }));

    await waitFor(() => {
      expect(URL.createObjectURL).toHaveBeenCalled();
    });

    renderApp('/notifications');
    await screen.findByText('Reservation #301 Confirmed');
    fireEvent.click(screen.getByRole('button', { name: /Mark as Read/i }));

    await waitFor(() => {
      const readCall = fetchState.capturedCalls.find(
        (c) => c.url === '/api/v1/bff/notifications/1/read',
      );
      expect(readCall).toBeDefined();
      expect(readCall!.headers.get('Idempotency-Key')).toBeTruthy();
    });
  });

  it('renders operator console KPIs, OCPP circuit health, and settlement payouts for operators', async () => {
    setupMockFetch({
      id: 7,
      email: 'operator@voltgrid.io',
      username: 'op_tata',
      role: 'OPERATOR',
    });
    renderApp('/operator');

    await screen.findByRole('heading', { name: 'Tata Power EZ' });
    expect(screen.getAllByText('₹14200.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('₹9200.00').length).toBeGreaterThan(0);
    expect(screen.getByText('CLOSED')).toBeInTheDocument();
    expect(screen.getByText('Payout #55')).toBeInTheDocument();
  });

  it('prevents rapid retry loops on explore 502 failure and allows manual Retry Search', async () => {
    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    // Both initial call and requestBff single 350ms cold-start retry fail with 502
    fetchState.failNextExploreCount = 2;
    renderApp('/explore');

    await screen.findByText(/Unable to load nearby stations/i);
    const exploreCallsAfterFail = fetchState.capturedCalls.filter((c) =>
      c.url.includes('/api/v1/bff/explore'),
    );
    expect(exploreCallsAfterFail).toHaveLength(2);

    fireEvent.click(screen.getByRole('button', { name: /Retry Search/i }));
    await waitFor(() => {
      expect(screen.queryByText(/Unable to load nearby stations/i)).toBeNull();
    });
    const exploreCallsAfterManualRetry = fetchState.capturedCalls.filter((c) =>
      c.url.includes('/api/v1/bff/explore'),
    );
    expect(exploreCallsAfterManualRetry).toHaveLength(3);
  });

  it('never displays Failed to fetch when OSRM providers are offline and renders estimated route summary', async () => {
    Object.defineProperty(navigator, 'geolocation', {
      configurable: true,
      value: {
        getCurrentPosition: vi.fn((success: PositionCallback) => {
          success({
            coords: {
              latitude: 12.9716,
              longitude: 77.5946,
              accuracy: 60,
              altitude: null,
              altitudeAccuracy: null,
              heading: null,
              speed: null,
              toJSON: () => ({}),
            },
            timestamp: Date.now(),
            toJSON: () => ({}),
          });
        }),
      },
    });

    const fetchState = setupMockFetch({
      id: 42,
      email: 'driver@voltgrid.io',
      username: 'driver42',
      role: 'DRIVER',
    });
    fetchState.forceDirectionsOffline = true;
    renderApp('/explore');

    const markerBtn = await screen.findByRole('button', {
      name: /Select station Indiranagar SuperHub/i,
    });
    fireEvent.click(markerBtn);
    fireEvent.click(screen.getByRole('button', { name: /Start route to station/i }));

    await screen.findByLabelText('Route summary');
    expect(screen.getByText(/Estimated direct path/i)).toBeInTheDocument();
    expect(screen.queryByText(/Failed to fetch/i)).toBeNull();
    expect(screen.getByRole('link', { name: /Open in Google Maps App/i })).toBeInTheDocument();
  });
});
