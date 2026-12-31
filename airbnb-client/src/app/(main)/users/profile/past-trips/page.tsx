"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useSelector } from "react-redux";
import { getMyBookings } from "@/api/endpoints/booking";
import { TripsCard } from "@/components/trips/TripsCard";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";
import type { BookingTripsResponse } from "@/types/booking.type";

export default function PastTripsPage() {
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const [trips, setTrips] = useState<BookingTripsResponse[]>([]);
  const [loading, setLoading] = useState(true);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  useEffect(() => {
    if (authStatus !== "ready") return;
    let cancelled = false;

    async function loadCompletedTrips() {
      if (!token) {
        if (!cancelled) {
          setTrips([]);
          setLoading(false);
        }
        return;
      }

      try {
        setLoading(true);
        setErrorMessage(null);
        const response = await getMyBookings(token, "COMPLETED");
        if (!cancelled) {
          setTrips(response.data ?? []);
        }
      } catch (err) {
        if (!cancelled) {
          setErrorMessage(
            extractApiErrorMessage(
              err,
              "Không thể tải các chuyến đi trước đây. Vui lòng thử lại.",
            ),
          );
        }
      } finally {
        if (!cancelled) setLoading(false);
      }
    }

    void loadCompletedTrips();

    return () => {
      cancelled = true;
    };
  }, [authStatus, token]);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-3xl font-semibold">Chuyến đi trước đây</h1>
        <Link
          href="/trips"
          className="text-sm font-medium text-neutral-900 underline underline-offset-4 hover:text-neutral-600"
        >
          Xem tất cả chuyến đi
        </Link>
      </div>

      {authStatus !== "ready" || loading ? (
        <div className="rounded-2xl border bg-white p-6 text-sm text-neutral-500">
          Đang tải các chuyến đi trước đây...
        </div>
      ) : errorMessage ? (
        <div className="rounded-2xl border border-red-200 bg-red-50 p-6 text-sm text-red-700">
          {errorMessage}
        </div>
      ) : trips.length === 0 ? (
        <div className="rounded-2xl border bg-white p-6">
          <p className="text-sm text-neutral-500">
            Chưa có chuyến đi nào hoàn tất.
          </p>
          <Link
            href="/trips"
            className="mt-4 inline-block rounded-full bg-neutral-900 px-5 py-2.5 text-sm font-medium text-white hover:bg-neutral-800"
          >
            Đến trang chuyến đi
          </Link>
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-6 md:grid-cols-2">
          {trips.map((trip) => (
            <TripsCard key={trip.bookingId} trip={trip} />
          ))}
        </div>
      )}
    </div>
  );
}
