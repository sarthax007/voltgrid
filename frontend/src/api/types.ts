export type UserRole = 'DRIVER' | 'OPERATOR' | 'ADMIN';

export interface LoginPayload {
  identifier: string;
  password: string;
}

export interface RegisterPayload {
  email: string;
  username: string;
  password: string;
  phone?: string;
  role: UserRole;
}

export interface ErrorBody {
  code: string;
  message: string;
  traceId: string;
  timestamp?: number;
}

export interface UserProfile {
  id: number;
  email: string;
  username: string;
  fullName?: string;
  phone?: string;
  role: UserRole;
}

export interface AuthSessionResponse {
  authenticated: boolean;
  cookieSession: boolean;
  expiresInSeconds: number;
  user: UserProfile;
}

export interface ConnectorSummary {
  connectorType: string;
  maxPowerKw: number;
  chargerCount: number;
}

export interface TariffSummary {
  id: number;
  currency: string;
  pricePerKwh: number;
  idleFeePerMin?: number;
}

export interface ExploreStationItem {
  id: number;
  externalId: string;
  name: string;
  address: string;
  geohash: string;
  latitude: number;
  longitude: number;
  distanceKm: number;
  operatorId: string;
  operatorName: string;
  stationStatus: string;
  liveAvailabilityStatus: string;
  freeSlots: number;
  staleAvailability: boolean;
  quotedPricePerKwh: number;
  basePricePerKwh: number;
  estimatedTotalAmount: number;
  currency: string;
  connectors: ConnectorSummary[];
  activeTariff?: TariffSummary | null;
  accessType?: string;
}

export interface ExploreStationsResponse {
  items: ExploreStationItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  geohashPrefixes: string[];
  degradedServices: string[];
  durationMs: number;
  traceId: string;
}

export interface ChargerDetailItem {
  id: number;
  externalRef: string;
  connectorType: string;
  powerKw: number;
  configuredStatus: string;
  liveAvailabilityStatus: string;
  freeSlots: number;
  staleAvailability: boolean;
}

export interface TariffBreakdown {
  basePricePerKwh: number;
  quotedPricePerKwh: number;
  sessionFee: number;
  idleFeePerMin: number;
  freeIdleMinutes: number;
  gstRate: number;
  estimatedTotalAmount: number;
  currency: string;
  strategyUsed: string;
}

export interface StationDetailsResponse {
  id: number;
  externalId: string;
  name: string;
  address: string;
  geohash: string;
  latitude: number;
  longitude: number;
  operatorId: string;
  operatorPk?: number;
  operatorName: string;
  active: boolean;
  stationStatus: string;
  chargers: ChargerDetailItem[];
  connectors: ConnectorSummary[];
  tariffBreakdown: TariffBreakdown;
  degradedServices: string[];
  durationMs: number;
  traceId: string;
  createdAt?: string;
}

export interface ReservationItem {
  reservationId: number;
  idempotencyKey?: string;
  stationId?: number;
  chargerId: number;
  userId: string;
  startTime: string;
  endTime: string;
  status: string;
  depositAmount: number;
  quotedPricePerKwh?: number;
  paymentId?: number;
  paymentStatus?: string;
  refundedAmount?: number;
  expiresAt?: string;
  createdAt?: string;
}

export interface SessionItem {
  sessionId: number;
  reservationId?: number;
  chargerId: number;
  userId: string;
  operatorCode?: string;
  externalSessionRef?: string;
  status: string;
  startedAt?: string;
  endedAt?: string;
  quotedPricePerKwh?: number;
  energyKwh: number;
  currentPowerKw: number;
  peakPowerKw?: number;
  socPercent?: number;
  costSoFar?: number;
  lastMeterAt?: string;
}

export interface LiveTelemetry {
  sessionId: number;
  chargerId: number;
  status: string;
  energyKwh: number;
  currentPowerKw: number;
  socPercent?: number;
  costSoFar?: number;
  lastMeterAt?: string;
}

export interface InvoiceItem {
  invoiceId: number;
  invoiceNumber: string;
  sessionId: number;
  reservationId?: number;
  userId: string;
  operatorId?: number;
  energyKwh: number;
  totalAmount: number;
  operatorNetAmount?: number;
  currency: string;
  settlementStatus?: string;
  createdAt?: string;
}

export interface NotificationItem {
  id: number;
  userId?: string;
  operatorId?: number;
  channel: 'EMAIL' | 'SMS' | 'PUSH' | 'IN_APP' | string;
  templateCode: string;
  subject: string;
  body: string;
  status: 'PENDING' | 'SENT' | 'FAILED' | string;
  readAt?: string | null;
  createdAt?: string;
}

export interface DriverDashboardResponse {
  userId: string;
  activeOrUpcomingReservations: ReservationItem[];
  recentReservations: ReservationItem[];
  activeSession: SessionItem | null;
  activeSessionTelemetry: LiveTelemetry | null;
  recentInvoices: InvoiceItem[];
  unreadNotificationCount: number;
  unreadNotifications: NotificationItem[];
  degradedServices: string[];
  durationMs: number;
  traceId: string;
}

export interface DriverHistoryResponse {
  userId: string;
  sessions: SessionItem[];
  invoices: InvoiceItem[];
  reservations: ReservationItem[];
  degradedServices: string[];
  durationMs: number;
  traceId: string;
}

export interface StationSummaryItem {
  id: number;
  externalId: string;
  name: string;
  address: string;
  status: string;
  pricePerKwh: number;
  connectors: ConnectorSummary[];
}

export interface OperatorHealthItem {
  operatorCode: string;
  protocol: string;
  behaviorMode: string;
  circuitBreakerState: string;
  failureRatePct: number;
  bufferedCalls: number;
  availableBulkheadCalls: number;
  chargerCount: number;
}

export interface PayoutItem {
  payoutId: number;
  operatorId: number;
  periodStart: string;
  periodEnd: string;
  amount: number;
  currency: string;
  status: string;
  ledgerTxnId?: string;
  sessionCount: number;
  sessionIds?: number[];
  createdAt?: string;
}

export interface SettlementSummary {
  totalPaidAmount: number;
  pendingAmount: number;
  payoutCount: number;
  currency: string;
  recentPayouts: PayoutItem[];
}

export interface OperatorDashboardResponse {
  operatorId: number;
  operatorCode?: string;
  operatorName: string;
  stations: StationSummaryItem[];
  chargerCircuitHealth: OperatorHealthItem[];
  recentSessions: SessionItem[];
  settlementSummary: SettlementSummary;
  degradedServices: string[];
  durationMs: number;
  traceId: string;
}

export type VehicleCategory = '2-Wheeler' | '4-Wheeler';

export interface VehiclePreset {
  id: string;
  category: VehicleCategory;
  make: string;
  model: string;
  trim: string;
  tagline: string;
  imageUrl: string;
  batteryKwh: number;
  maxChargeKw: number;
  plugs: string[];
}

export interface DriverCheckIn {
  id: string;
  driverName: string;
  vehicleName: string;
  success: boolean;
  comment: string;
  dateLabel: string;
}

export interface DirectionsStep {
  instruction: string;
  distanceMeters: number;
  durationSeconds: number;
  roadName: string;
}

export interface DirectionsResponse {
  coordinates: Array<[number, number]>;
  distanceKm: number;
  durationMin: number;
  steps: DirectionsStep[];
  provider: string;
  estimated: boolean;
}
