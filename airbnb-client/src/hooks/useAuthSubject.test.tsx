import { act, type ComponentType } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import * as bookingAPI from "@/api/endpoints/booking";
import { listingAPI } from "@/api/endpoints/listing";
import { TRIP_NOTES_KEY_PREFIX } from "@/lib/auth-storage";

const state = vi.hoisted(() => ({ token: "" }));

vi.mock("next/navigation", () => ({
  useParams: () => ({ bookingId: "b1" }),
  useRouter: () => router,
  useSearchParams: () => new URLSearchParams("paymentId=p1"),
}));
vi.mock("next/image", () => ({ default: () => null }));
vi.mock("react-redux", () => ({
  useSelector: (selector: (root: unknown) => unknown) =>
    selector({
      auth: { token: state.token, isAuthenticated: true, status: "ready" },
    }),
}));

import Home from "@/app/(home)/page";
import ManageReservationPage from "@/app/(main)/trips/[bookingId]/manage/page";
import BookingDetailPage from "@/app/(main)/trips/[bookingId]/page";
import TripsPage from "@/app/(main)/trips/page";
import PaymentResultPage from "@/app/payment/result/page";
import { useWishlistStore } from "@/hooks/useWishlistStore";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const router = { push: vi.fn(), replace: vi.fn() };
const jwt = (sub: string, iat: number) =>
  `x.${btoa(JSON.stringify({ sub, iat, exp: 9999999999 }))}.y`;

const booking = {
  bookingId: "b1",
  reservationCode: "R1",
  status: "CONFIRMED",
  checkInDate: "2027-01-10",
  checkOutDate: "2027-01-12",
  currency: "VND",
  listing: null,
  host: null,
  payment: { totalAmount: 1000, currency: "VND", paymentStatus: "PAID" },
};

let container: HTMLElement;
let unmount: () => void;
let rerender: () => Promise<void>;

async function render(Page: ComponentType) {
  container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  rerender = () =>
    act(async () => {
      // A new element forces the page to read the store again.
      root.render(<Page />);
    });
  unmount = () => {
    act(() => root.unmount());
    container.remove();
  };
  await rerender();
}

// WEB-01: every silent token refresh reloaded these pages from the skeleton.
describe("pages survive a silent token refresh", () => {
  beforeEach(() => {
    state.token = jwt("u1", 1);
    localStorage.clear();
    vi.spyOn(bookingAPI, "getBookingDetail").mockResolvedValue({
      data: booking,
    } as never);
    vi.spyOn(bookingAPI, "getMyComplaints").mockResolvedValue({
      data: [],
    } as never);
    vi.spyOn(bookingAPI, "getMyBookings").mockResolvedValue({
      data: [],
    } as never);
    vi.spyOn(listingAPI, "getPublicHomeSections").mockResolvedValue({
      data: { code: 1000, data: [] },
    } as never);
    useWishlistStore.setState({ hydrateWishlist: vi.fn(async () => {}) });
  });
  afterEach(() => {
    unmount();
    vi.restoreAllMocks();
  });

  it.each([
    ["trip detail", BookingDetailPage, () => bookingAPI.getBookingDetail],
    ["trips", TripsPage, () => bookingAPI.getMyBookings],
    ["home", Home, () => listingAPI.getPublicHomeSections],
  ] as const)("%s loads once per user", async (_name, Page, getMock) => {
    await render(Page);
    expect(getMock()).toHaveBeenCalledTimes(1);

    state.token = jwt("u1", 2);
    await rerender();
    expect(getMock()).toHaveBeenCalledTimes(1);

    state.token = jwt("u2", 3);
    await rerender();
    expect(getMock()).toHaveBeenCalledTimes(2);
  });

  it("manage page keeps unsaved notes", async () => {
    localStorage.setItem(`${TRIP_NOTES_KEY_PREFIX}u1:b1`, "saved");
    await render(ManageReservationPage);
    const notes = Array.from(container.querySelectorAll("textarea")).find(
      (element) => element.value === "saved",
    ) as HTMLTextAreaElement;
    expect(notes).toBeDefined();
    await act(async () => {
      Object.getOwnPropertyDescriptor(
        HTMLTextAreaElement.prototype,
        "value",
      )?.set?.call(notes, "typing");
      notes.dispatchEvent(new Event("input", { bubbles: true }));
    });

    state.token = jwt("u1", 2);
    await rerender();
    expect(bookingAPI.getBookingDetail).toHaveBeenCalledTimes(1);
    expect(notes.isConnected).toBe(true);
    expect(notes.value).toBe("typing");
  });

  // WEB-09
  it("payment result says the guest was charged when the refund failed", async () => {
    vi.spyOn(bookingAPI, "getPaymentStatus").mockResolvedValue({
      bookingId: "b1",
      merchantTransactionRef: "TX1",
      status: "REFUND_FAILED",
    } as never);
    await render(PaymentResultPage);
    expect(container.textContent).toContain("Đã nhận thanh toán");
    expect(container.textContent).not.toContain("Không có khoản thanh toán");
    expect(container.textContent).toContain("TX1");
    await act(async () => container.querySelector("button")?.click());
    expect(router.push).toHaveBeenCalledWith("/trips/b1");
  });
});
