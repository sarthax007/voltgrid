import type {
  AuthSessionResponse,
  DirectionsResponse,
  DriverDashboardResponse,
  DriverHistoryResponse,
  ErrorBody,
  ExploreStationsResponse,
  LoginPayload,
  NotificationItem,
  OperatorDashboardResponse,
  RegisterPayload,
  ReservationItem,
  SessionItem,
  StationDetailsResponse,
  UserProfile,
} from './types';

export class BffApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly traceId: string;

  constructor(status: number, code: string, message: string, traceId: string) {
    super(message);
    this.name = 'BffApiError';
    this.status = status;
    this.code = code;
    this.traceId = traceId;
  }
}

export function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `vg-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`;
}

const MUTATION_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);
const AUTH_NO_REFRESH_PATHS = new Set([
  '/api/v1/bff/auth/login',
  '/api/v1/bff/auth/register',
  '/api/v1/bff/auth/refresh',
  '/api/v1/bff/auth/logout',
]);

let inFlightRefresh: Promise<boolean> | null = null;
let onSessionExpiredCallback: (() => void) | null = null;

export function registerSessionExpiredHandler(handler: (() => void) | null): void {
  onSessionExpiredCallback = handler;
}

async function silentRefreshSession(): Promise<boolean> {
  if (!inFlightRefresh) {
    inFlightRefresh = (async () => {
      try {
        const res = await fetch('/api/v1/bff/auth/refresh', {
          method: 'POST',
          credentials: 'include',
          headers: {
            'Content-Type': 'application/json',
            'X-Trace-Id': generateUuid(),
          },
          body: JSON.stringify({}),
        });
        return res.ok;
      } catch {
        return false;
      } finally {
        inFlightRefresh = null;
      }
    })();
  }
  return inFlightRefresh;
}

async function parseErrorResponse(res: Response, fallbackTraceId: string): Promise<BffApiError> {
  const responseTrace = res.headers.get('X-Trace-Id') ?? fallbackTraceId;
  try {
    const body = (await res.json()) as Partial<ErrorBody>;
    return new BffApiError(
      res.status,
      body.code ?? `HTTP_${res.status}`,
      body.message ?? (res.statusText || `Request failed with status ${res.status}`),
      body.traceId ?? responseTrace,
    );
  } catch {
    return new BffApiError(
      res.status,
      `HTTP_${res.status}`,
      res.statusText || `Request failed with status ${res.status}`,
      responseTrace,
    );
  }
}

const RETRYABLE_COLD_START_STATUSES = new Set([502, 503, 504]);

function isColdStartRetryable(method: string, path: string): boolean {
  const cleanPath = path.split('?')[0];
  return (
    method === 'GET' ||
    cleanPath === '/api/v1/bff/auth/login' ||
    cleanPath === '/api/v1/bff/auth/register'
  );
}

export async function requestBff<T>(
  path: string,
  options: RequestInit & { idempotencyKey?: string; skipRefresh?: boolean } = {},
  responseType: 'json' | 'blob' | 'void' = 'json',
): Promise<T> {
  const method = (options.method ?? 'GET').toUpperCase();
  const traceId = generateUuid();
  const headers = new Headers(options.headers);
  headers.set('X-Trace-Id', traceId);

  if (options.body && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (MUTATION_METHODS.has(method)) {
    headers.set('Idempotency-Key', options.idempotencyKey ?? generateUuid());
  }

  const doFetch = (): Promise<Response> =>
    fetch(path, {
      ...options,
      method,
      headers,
      credentials: 'include',
    });

  let res: Response;
  try {
    res = await doFetch();
  } catch (networkErr) {
    if (isColdStartRetryable(method, path)) {
      await new Promise((resolve) => setTimeout(resolve, 350));
      res = await doFetch();
    } else {
      throw networkErr;
    }
  }

  if (RETRYABLE_COLD_START_STATUSES.has(res.status) && isColdStartRetryable(method, path)) {
    await new Promise((resolve) => setTimeout(resolve, 350));
    res = await doFetch();
  }

  if (
    res.status === 401 &&
    !options.skipRefresh &&
    !AUTH_NO_REFRESH_PATHS.has(path.split('?')[0])
  ) {
    const refreshed = await silentRefreshSession();
    if (refreshed) {
      res = await doFetch();
    } else if (onSessionExpiredCallback) {
      onSessionExpiredCallback();
    }
  }

  if (!res.ok) {
    throw await parseErrorResponse(res, traceId);
  }

  if (responseType === 'void' || res.status === 204) {
    return undefined as T;
  }
  if (responseType === 'blob') {
    return (await res.blob()) as T;
  }
  return (await res.json()) as T;
}

export const authApi = {
  login: (payload: LoginPayload) =>
    requestBff<AuthSessionResponse>('/api/v1/bff/auth/login', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  register: (payload: RegisterPayload) =>
    requestBff<AuthSessionResponse>('/api/v1/bff/auth/register', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  googleLogin: (idToken: string, role?: 'DRIVER' | 'OPERATOR') =>
    requestBff<AuthSessionResponse>('/api/v1/bff/auth/google', {
      method: 'POST',
      body: JSON.stringify({ idToken, role }),
    }),
  logout: () =>
    requestBff<void>('/api/v1/bff/auth/logout', { method: 'POST', skipRefresh: true }, 'void'),
  me: () => requestBff<UserProfile>('/api/v1/bff/auth/me', { skipRefresh: true }),
};

export interface ExploreParams {
  lat: number;
  lng: number;
  radiusKm?: number;
  connector?: string;
  minPowerKw?: number;
  page?: number;
  size?: number;
  signal?: AbortSignal;
}

export const stationsApi = {
  explore: (params: ExploreParams) => {
    const qs = new URLSearchParams({
      lat: String(params.lat),
      lng: String(params.lng),
      radiusKm: String(params.radiusKm ?? 25),
      page: String(params.page ?? 0),
      size: String(params.size ?? 30),
    });
    if (params.connector && params.connector !== 'ALL') {
      qs.set('connector', params.connector);
    }
    if (params.minPowerKw && params.minPowerKw > 0) {
      qs.set('minPowerKw', String(params.minPowerKw));
    }
    return requestBff<ExploreStationsResponse>(`/api/v1/bff/explore?${qs.toString()}`, {
      signal: params.signal,
    });
  },
  details: (stationId: number | string) =>
    requestBff<StationDetailsResponse>(`/api/v1/bff/stations/${stationId}/details`),
  directions: (params: {
    originLat: number;
    originLng: number;
    destLat: number;
    destLng: number;
    signal?: AbortSignal;
  }) => {
    const qs = new URLSearchParams({
      originLat: String(params.originLat),
      originLng: String(params.originLng),
      destLat: String(params.destLat),
      destLng: String(params.destLng),
    });
    return requestBff<DirectionsResponse>(`/api/v1/bff/directions?${qs.toString()}`, {
      signal: params.signal,
    });
  },
};

export const driverApi = {
  dashboard: () => requestBff<DriverDashboardResponse>('/api/v1/bff/driver/dashboard'),
  history: () => requestBff<DriverHistoryResponse>('/api/v1/bff/driver/history'),
  createBooking: (
    payload: {
      chargerId: number;
      stationId?: number;
      startTime: string;
      endTime: string;
      depositAmount: number;
      quotedPricePerKwh: number;
      currency?: string;
      paymentMethodToken?: string;
    },
    idempotencyKey?: string,
  ) =>
    requestBff<ReservationItem>('/api/v1/bff/bookings', {
      method: 'POST',
      body: JSON.stringify(payload),
      idempotencyKey,
    }),
  cancelBooking: (reservationId: number, reason: string, idempotencyKey?: string) =>
    requestBff<ReservationItem>(`/api/v1/bff/bookings/${reservationId}/cancel`, {
      method: 'POST',
      body: JSON.stringify({ reason }),
      idempotencyKey,
    }),
  startSession: (
    payload: {
      reservationId?: number;
      chargerId: number;
      idTag: string;
      quotedPricePerKwh?: number;
    },
    idempotencyKey?: string,
  ) =>
    requestBff<SessionItem>('/api/v1/bff/sessions/start', {
      method: 'POST',
      body: JSON.stringify(payload),
      idempotencyKey,
    }),
  stopSession: (sessionId: number, reason = 'Driver finished', idempotencyKey?: string) =>
    requestBff<SessionItem>(`/api/v1/bff/sessions/${sessionId}/stop`, {
      method: 'POST',
      body: JSON.stringify({ reason }),
      idempotencyKey,
    }),
  downloadInvoicePdf: (sessionId: number) =>
    requestBff<Blob>(`/api/v1/bff/invoices/${sessionId}/pdf`, {}, 'blob'),
  listNotifications: () => requestBff<NotificationItem[]>('/api/v1/bff/notifications'),
  markNotificationRead: (id: number, idempotencyKey?: string) =>
    requestBff<NotificationItem>(`/api/v1/bff/notifications/${id}/read`, {
      method: 'POST',
      idempotencyKey,
    }),
};

export const operatorApi = {
  dashboard: (operatorId?: number) => {
    const qs = operatorId ? `?operatorId=${operatorId}` : '';
    return requestBff<OperatorDashboardResponse>(`/api/v1/bff/operator/dashboard${qs}`);
  },
};
