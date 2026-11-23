import { describe, expect, it } from "vitest";
import {
  countNights,
  isIsoDate,
  parseCheckoutIntent,
  todayInBookingTimeZone,
  validateCheckoutIntent,
} from "./checkout-intent";

const room = { maxGuests: 4, petsAllowed: false, currency: "VND" };
const today = "2026-11-23";
const valid = {
  checkin: "2026-11-25",
  checkout: "2026-11-27",
  numberOfAdults: "2",
  numberOfChildren: "1",
};

const errorsFor = (query: Record<string, string>, limits = room) =>
  validateCheckoutIntent(parseCheckoutIntent(query, limits), limits, today);

describe("checkout intent", () => {
  it("accepts a valid intent and applies defaults", () => {
    const intent = parseCheckoutIntent(
      { checkin: "2026-11-23", checkout: "2026-11-24" },
      room,
    );
    expect(intent).toMatchObject({
      numberOfAdults: 1,
      numberOfChildren: 0,
      numberOfPets: 0,
      guestCurrency: "VND",
    });
    expect(validateCheckoutIntent(intent, room, today)).toEqual([]);
    expect(errorsFor(valid)).toEqual([]);
  });

  it("rejects malformed or impossible dates", () => {
    expect(isIsoDate("2026-02-30")).toBe(false);
    expect(isIsoDate("2026-2-3")).toBe(false);
    expect(errorsFor({ ...valid, checkin: "abc" })).toHaveLength(1);
  });

  it("rejects past check-in and non-positive nights", () => {
    expect(errorsFor({ ...valid, checkin: "2026-11-22" })).toHaveLength(1);
    expect(errorsFor({ ...valid, checkout: valid.checkin })).toHaveLength(1);
    expect(errorsFor({ ...valid, checkout: "2026-11-24" })).toHaveLength(1);
    expect(countNights("2026-11-25", "2026-11-24")).toBe(-1);
    expect(countNights("x", "2026-11-24")).toBeNaN();
  });

  it.each(["0", "abc", "1.5", "-1", ""])(
    "rejects numberOfAdults=%j unless it defaults",
    (value) => {
      const errors = errorsFor({ ...valid, numberOfAdults: value });
      expect(errors.length).toBe(value === "" ? 0 : 1);
    },
  );

  it("enforces maxGuests on adults + children (infants excluded)", () => {
    expect(
      errorsFor({ ...valid, numberOfAdults: "3", numberOfChildren: "2" }),
    ).toHaveLength(1);
    expect(
      errorsFor({
        ...valid,
        numberOfAdults: "4",
        numberOfChildren: "0",
        numberOfInfants: "2",
      }),
    ).toEqual([]);
  });

  it("drops pets when the listing forbids them", () => {
    const intent = parseCheckoutIntent({ ...valid, numberOfPets: "2" }, room);
    expect(intent.numberOfPets).toBe(0);
    expect(
      validateCheckoutIntent({ ...intent, numberOfPets: 1 }, room, today),
    ).toHaveLength(1);
    const petRoom = { ...room, petsAllowed: true };
    expect(
      parseCheckoutIntent({ ...valid, numberOfPets: "2" }, petRoom)
        .numberOfPets,
    ).toBe(2);
  });

  it("computes today in Asia/Ho_Chi_Minh, not UTC", () => {
    // 2026-11-23T18:00Z is already 2026-11-24 01:00 in Vietnam (UTC+7).
    expect(todayInBookingTimeZone(new Date("2026-11-23T18:00:00Z"))).toBe(
      "2026-11-24",
    );
  });
});
