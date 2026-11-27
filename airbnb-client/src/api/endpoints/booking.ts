import type { ApiResponse } from "@/types/api.type";
import type {
  BookingAvailabilityCalendarResponse,
  BookingDetailResponse,
  BookingFilterType,
  BookingStatus,
  BookingTripsResponse,
  CheckoutRequest,
  CheckoutResponse,
  ComplaintResponse,
  ComplaintType,
  GuestCancellationQuoteResponse,
  HostCancellationQuoteResponse,
  HostCancellationReasonCode,
  HostReservationDetailResponse,
  HostReservationResponse,
  HostReservationsPageResponse,
  HostReservationsQuery,
  PaymentLifecycleStatus,
  UpdateReservationStatusRequest,
} from "@/types/booking.type";
import apiClient from "../client";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;
const publicRequest = {
  _skipAuth: true,
  _skipAuthRefresh: true,
};

const authConfig = (token: string | null) => ({
  headers: token ? { Authorization: `Bearer ${token}` } : undefined,
});

/**
 * 1 call -> tạo Booking + PaymentIntent.
 * Backend tạo booking PENDING_PAYMENT và trả URL VNPAY để client tiếp tục thanh toán.
 */
export async function checkout(
  token: string | null,
  data: CheckoutRequest,
  idempotencyKey?: string,
): Promise<CheckoutResponse> {
  const headers: Record<string, string> = {
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
    ...(idempotencyKey ? { "Idempotency-Key": idempotencyKey } : {}),
  };
  const res = await apiClient.post<CheckoutResponse>(
    `${prefix}/payments/checkout`,
    data,
    Object.keys(headers).length > 0 ? { headers } : undefined,
  );
  return res.data;
}

/**
 * Resume payment of an existing PENDING_PAYMENT booking: returns that booking's own VNPAY link.
 * Never use `checkout()` for "Pay now" on a held booking, it would create a second booking.
 */
export async function resumeBookingPayment(
  token: string | null,
  bookingId: string,
): Promise<CheckoutResponse> {
  const res = await apiClient.post<CheckoutResponse>(
    `${prefix}/payments/bookings/${encodeURIComponent(bookingId)}/resume`,
    {},
    authConfig(token),
  );
  return res.data;
}

export interface VnpayPaymentStatusResponse {
  paymentId: string;
  bookingId: string;
  provider: string;
  merchantTransactionRef: string;
  providerTransactionId?: string | null;
  status: PaymentLifecycleStatus;
  amount: number;
  currency: string;
  paidAt?: string | null;
}

export async function getPaymentStatus(
  token: string | null,
  paymentId: string,
): Promise<VnpayPaymentStatusResponse> {
  const res = await apiClient.get<VnpayPaymentStatusResponse>(
    `${prefix}/payments/${encodeURIComponent(paymentId)}/status`,
    authConfig(token),
  );
  return res.data;
}

export async function getMyBookings(
  token: string | null,
  type: BookingFilterType = "ALL",
): Promise<ApiResponse<BookingTripsResponse[]>> {
  const res = await apiClient.get<ApiResponse<BookingTripsResponse[]>>(
    `${prefix}/bookings/me`,
    {
      params: { type },
      ...authConfig(token),
    },
  );

  return res.data;
}

export async function getListingUnavailableDates(
  token: string | null,
  listingId: string,
  params: {
    checkIn: string;
    checkOut: string;
  },
): Promise<ApiResponse<BookingAvailabilityCalendarResponse>> {
  const res = await apiClient.get<
    ApiResponse<BookingAvailabilityCalendarResponse>
  >(`${prefix}/bookings/availability/calendar`, {
    params: { listingId, ...params },
    ...(token ? authConfig(token) : publicRequest),
  });

  return res.data;
}

export async function getBookingDetail(
  token: string | null,
  bookingId: string,
): Promise<ApiResponse<BookingDetailResponse>> {
  const res = await apiClient.get<ApiResponse<BookingDetailResponse>>(
    `${prefix}/bookings/${encodeURIComponent(bookingId)}/detail`,
    authConfig(token),
  );

  return res.data;
}

export async function cancelBooking(
  token: string | null,
  bookingId: string,
  reason: string,
): Promise<ApiResponse<{ status: BookingStatus }>> {
  const res = await apiClient.post<ApiResponse<{ status: BookingStatus }>>(
    `${prefix}/bookings/${encodeURIComponent(bookingId)}/cancel`,
    { reason },
    authConfig(token),
  );

  return res.data;
}

export async function requestCancellationQuote(
  token: string | null,
  bookingId: string,
): Promise<ApiResponse<GuestCancellationQuoteResponse>> {
  const res = await apiClient.post<ApiResponse<GuestCancellationQuoteResponse>>(
    `${prefix}/bookings/${encodeURIComponent(bookingId)}/cancellation-quotes`,
    {},
    authConfig(token),
  );

  return res.data;
}

export async function confirmCancellationQuote(
  token: string | null,
  bookingId: string,
  quoteId: string,
  reason: string,
): Promise<ApiResponse<{ status: BookingStatus }>> {
  const res = await apiClient.post<ApiResponse<{ status: BookingStatus }>>(
    `${prefix}/bookings/${encodeURIComponent(bookingId)}/cancel/confirm`,
    { quoteId, reason },
    authConfig(token),
  );

  return res.data;
}

export async function createComplaint(
  token: string | null,
  bookingId: string,
  data: {
    type: ComplaintType;
    description: string;
    evidenceUrls?: string[];
  },
): Promise<ApiResponse<ComplaintResponse>> {
  const res = await apiClient.post<ApiResponse<ComplaintResponse>>(
    `${prefix}/bookings/${encodeURIComponent(bookingId)}/complaints`,
    data,
    authConfig(token),
  );

  return res.data;
}

export async function getMyComplaints(
  token: string | null,
): Promise<ApiResponse<ComplaintResponse[]>> {
  const res = await apiClient.get<ApiResponse<ComplaintResponse[]>>(
    `${prefix}/bookings/me/complaints`,
    authConfig(token),
  );

  return res.data;
}

export async function acceptComplaintHostResponse(
  token: string | null,
  complaintId: string,
): Promise<ApiResponse<ComplaintResponse>> {
  const res = await apiClient.post<ApiResponse<ComplaintResponse>>(
    `${prefix}/bookings/complaints/${encodeURIComponent(complaintId)}/accept`,
    {},
    authConfig(token),
  );

  return res.data;
}

export async function escalateComplaint(
  token: string | null,
  complaintId: string,
): Promise<ApiResponse<ComplaintResponse>> {
  const res = await apiClient.post<ApiResponse<ComplaintResponse>>(
    `${prefix}/bookings/complaints/${encodeURIComponent(complaintId)}/escalate`,
    {},
    authConfig(token),
  );

  return res.data;
}

/**
 * API cũ theo một listing cụ thể, vẫn giữ để các màn/flow khác không bị breaking change.
 * Dashboard mới không dùng endpoint này cho scope "All listings" vì Promise.all ở frontend
 * không thể backend pagination đúng trên toàn bộ portfolio.
 */
export async function getHostReservationsByListing(
  token: string | null,
  listingId: string,
  statuses?: BookingStatus[],
): Promise<ApiResponse<HostReservationResponse[]>> {
  const params = new URLSearchParams();

  statuses?.forEach((status) => {
    params.append("statuses", status);
  });

  const query = params.toString();
  const res = await apiClient.get<ApiResponse<HostReservationResponse[]>>(
    `${prefix}/bookings/host/listings/${encodeURIComponent(listingId)}/reservations${query ? `?${query}` : ""}`,
    authConfig(token),
  );

  return res.data;
}

/**
 * API production cho host reservations dashboard.
 * Backend aggregate listing scope, filter/search/paginate và trả metadata cho metric/tab/calendar.
 * `signal` dùng để hủy request cũ khi user đổi query nhanh, tránh stale response và lãng phí network.
 */
export async function getHostReservations(
  token: string | null,
  query: HostReservationsQuery,
  signal?: AbortSignal,
): Promise<ApiResponse<HostReservationsPageResponse>> {
  const params = new URLSearchParams();

  if (query.listingId) params.set("listingId", query.listingId);
  query.statuses?.forEach((status) => {
    params.append("statuses", status);
  });
  if (query.search?.trim()) params.set("search", query.search.trim());
  if (query.dateFrom) params.set("dateFrom", query.dateFrom);
  if (query.dateTo) params.set("dateTo", query.dateTo);
  params.set("page", String(query.page));
  params.set("size", String(query.size));

  const res = await apiClient.get<ApiResponse<HostReservationsPageResponse>>(
    `${prefix}/bookings/host/reservations?${params.toString()}`,
    {
      signal,
      ...authConfig(token),
    },
  );

  return res.data;
}

export async function getHostReservationDetail(
  token: string | null,
  reservationId: string,
): Promise<ApiResponse<HostReservationDetailResponse>> {
  const res = await apiClient.get<ApiResponse<HostReservationDetailResponse>>(
    `${prefix}/bookings/host/reservations/${encodeURIComponent(reservationId)}`,
    authConfig(token),
  );

  return res.data;
}

export interface BookingResponse {
  bookingId: string;
  reservationCode?: string;
  listingId: string;
  guestId: string;
  hostId?: string | null;
  checkInDate: string;
  checkOutDate: string;
  totalNights: number;
  totalAmount: number;
  currency: string;
  status: BookingStatus;
  statusDisplayName?: string;
  createdAt?: string;
  updatedAt?: string;
}

export async function updateHostReservationStatus(
  token: string | null,
  reservationId: string,
  data: UpdateReservationStatusRequest,
): Promise<BookingResponse> {
  const res = await apiClient.post<
    ApiResponse<BookingResponse> | BookingResponse
  >(
    `${prefix}/bookings/${encodeURIComponent(reservationId)}/status`,
    data,
    authConfig(token),
  );

  const body = res.data;
  if (body && typeof body === "object" && "data" in body && body.data) {
    return body.data;
  }
  return body as BookingResponse;
}

export async function requestHostCancellationQuote(
  token: string | null,
  reservationId: string,
  reasonCode: HostCancellationReasonCode,
): Promise<ApiResponse<HostCancellationQuoteResponse>> {
  const res = await apiClient.post<ApiResponse<HostCancellationQuoteResponse>>(
    `${prefix}/bookings/host/reservations/${encodeURIComponent(reservationId)}/cancellation-quotes`,
    { reasonCode },
    authConfig(token),
  );

  return res.data;
}

export async function confirmHostCancellationQuote(
  token: string | null,
  reservationId: string,
  quoteId: string,
  reason: string,
): Promise<ApiResponse<HostReservationDetailResponse>> {
  const res = await apiClient.post<ApiResponse<HostReservationDetailResponse>>(
    `${prefix}/bookings/host/reservations/${encodeURIComponent(reservationId)}/cancel/confirm`,
    { quoteId, reason },
    authConfig(token),
  );

  return res.data;
}

export async function getHostComplaints(
  token: string | null,
): Promise<ApiResponse<ComplaintResponse[]>> {
  const res = await apiClient.get<ApiResponse<ComplaintResponse[]>>(
    `${prefix}/bookings/host/complaints`,
    authConfig(token),
  );

  return res.data;
}

export async function respondToComplaint(
  token: string | null,
  complaintId: string,
  response: string,
): Promise<ApiResponse<ComplaintResponse>> {
  const res = await apiClient.post<ApiResponse<ComplaintResponse>>(
    `${prefix}/bookings/host/complaints/${encodeURIComponent(complaintId)}/respond`,
    { response },
    authConfig(token),
  );

  return res.data;
}
