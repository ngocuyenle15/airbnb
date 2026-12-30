import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { listingAPI } from "@/api/endpoints/listing";

const state = vi.hoisted(() => ({ token: null as string | null }));

vi.mock("next/navigation", () => ({
  usePathname: () => "/checkout/room-1",
  useRouter: () => ({ replace: vi.fn(), back: vi.fn(), push: vi.fn() }),
  useSearchParams: () =>
    new URLSearchParams("checkin=2027-01-10&checkout=2027-01-12"),
}));
vi.mock("next/image", () => ({ default: () => null }));
vi.mock("react-redux", () => ({
  useSelector: (selector: (root: unknown) => unknown) =>
    selector({ auth: { token: state.token, status: "ready" } }),
}));
vi.mock("@/api/endpoints/booking", () => ({
  checkout: vi.fn(),
  getListingUnavailableDates: vi.fn(async () => ({ data: {} })),
}));

import CheckoutContent, { type RoomDetail } from "./CheckoutContent";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const room = {
  listingId: "room-1",
  title: "Room",
  photos: [],
  pricing: {
    basePrice: 100,
    currency: "VND",
    cleaningFee: 0,
    serviceFeePercentage: 0,
  },
  maxGuests: 2,
  city: "Hue",
  country: "Vietnam",
} as unknown as RoomDetail;

const quote = {
  basePrice: 777_000,
  cleaningFee: 0,
  serviceFee: 0,
  totalPrice: 777_000,
};
type QuoteResponse = Awaited<ReturnType<typeof listingAPI.getPriceQuote>>;
const quoteResponse = { data: { data: quote } } as unknown as QuoteResponse;

let container: HTMLElement;
let unmount: () => void;

async function render(initialQuote: typeof quote | null) {
  container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  await act(async () =>
    root.render(
      <CheckoutContent
        room={room}
        bookingIntent={{
          checkin: "2027-01-10",
          checkout: "2027-01-12",
          numberOfAdults: 1,
          numberOfChildren: 0,
          numberOfInfants: 0,
          numberOfPets: 0,
          guestCurrency: "VND",
        }}
        initialToday="2027-01-01"
        initialQuote={initialQuote as never}
      />,
    ),
  );
  unmount = () => {
    act(() => root.unmount());
    container.remove();
  };
}

const button = (label: string) =>
  Array.from(container.querySelectorAll("button")).find((element) =>
    element.textContent?.includes(label),
  );

describe("CheckoutContent", () => {
  beforeEach(() => {
    state.token = "token";
    vi.spyOn(listingAPI, "getAvailability").mockResolvedValue({
      data: { data: [] },
    } as unknown as Awaited<ReturnType<typeof listingAPI.getAvailability>>);
  });
  afterEach(() => {
    unmount();
    vi.restoreAllMocks();
  });

  // WEB-06: the guest could pay while an estimate was on screen.
  it("blocks payment until the price for these dates is loaded", async () => {
    let answer!: (value: QuoteResponse) => void;
    const getQuote = vi.spyOn(listingAPI, "getPriceQuote").mockReturnValue(
      new Promise<QuoteResponse>((resolve) => {
        answer = resolve;
      }),
    );
    await render(null);
    expect(button("Thanh toán với VNPAY")?.disabled).toBe(true);
    expect(container.textContent).toContain("Đang tính giá");

    await act(async () => answer(quoteResponse));
    expect(button("Thanh toán với VNPAY")?.disabled).toBe(false);
    expect(container.textContent).toContain("777");
    expect(getQuote).toHaveBeenCalledTimes(1);
  });

  it("offers a retry when the quote fails and keeps payment blocked", async () => {
    const getQuote = vi
      .spyOn(listingAPI, "getPriceQuote")
      .mockRejectedValueOnce(new Error("down"))
      .mockResolvedValue(quoteResponse);
    await render(null);
    expect(getQuote).toHaveBeenCalledTimes(1);
    expect(button("Thanh toán với VNPAY")?.disabled).toBe(true);

    await act(async () => button("Thử lại")?.click());
    expect(getQuote).toHaveBeenCalledTimes(2);
    expect(button("Thanh toán với VNPAY")?.disabled).toBe(false);
  });

  it("uses the server quote without asking again", async () => {
    const getQuote = vi.spyOn(listingAPI, "getPriceQuote");
    await render(quote);
    expect(getQuote).not.toHaveBeenCalled();
    expect(button("Thanh toán với VNPAY")?.disabled).toBe(false);
  });

  // WEB-07: signing in used to drop the dates and land on the home page.
  it("returns to this checkout after signing in", async () => {
    state.token = null;
    await render(quote);
    const link = container.querySelector('a[href^="/login"]');
    expect(
      new URL(link?.getAttribute("href") ?? "", "http://x").searchParams.get(
        "next",
      ),
    ).toBe("/checkout/room-1?checkin=2027-01-10&checkout=2027-01-12");
  });
});
