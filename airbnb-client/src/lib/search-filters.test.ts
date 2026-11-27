import { describe, expect, it } from "vitest";
import {
  applySearchFilters,
  EMPTY_SEARCH_FILTERS,
  FILTER_PRICE_MAX,
  parseSearchFilters,
} from "./search-filters";

const qs = (value: string) => new URLSearchParams(value);

describe("parseSearchFilters", () => {
  it("returns defaults for an empty query", () => {
    expect(parseSearchFilters(qs(""))).toEqual(EMPTY_SEARCH_FILTERS);
  });

  it("reads the active filters from the URL", () => {
    const state = parseSearchFilters(
      qs(
        "roomType=ENTIRE_PLACE&bedrooms=2&beds=12&bathrooms=1&minPrice=500000&amenities=wi-fi,Washer,Exercise%20equipment",
      ),
    );
    expect(state.placeTypes).toEqual(["entire"]);
    expect(state.bedrooms).toBe(2);
    expect(state.beds).toBe(8);
    expect(state.bathrooms).toBe(1);
    expect(state.priceMin).toBe(500000);
    expect(state.priceMax).toBe(FILTER_PRICE_MAX);
    expect(state.amenities).toEqual(["wifi"]);
    expect(state.recommended).toEqual(["washer"]);
  });
});

describe("applySearchFilters", () => {
  it("keeps quick-chip filters and unrelated params when nothing changed", () => {
    const current = qs(
      "city=Dalat&instantBook=true&amenities=Exercise%20equipment,Wi-Fi&page=3",
    );
    const next = applySearchFilters(current, parseSearchFilters(current));
    expect(next.get("city")).toBe("Dalat");
    expect(next.get("instantBook")).toBe("true");
    expect(next.get("amenities")?.split(",").sort()).toEqual([
      "Exercise equipment",
      "Wi-Fi",
    ]);
    expect(next.get("page")).toBe("3");
  });

  it("merges dialog amenities with chip-only amenities and resets page", () => {
    const current = qs("amenities=Exercise%20equipment,Wi-Fi&page=2");
    const next = applySearchFilters(current, {
      ...parseSearchFilters(current),
      amenities: ["pool"],
    });
    expect(next.get("amenities")).toBe("Exercise equipment,Pool");
    expect(next.has("page")).toBe(false);
  });

  it("only sends price bounds that move away from the slider ends", () => {
    const minOnly = applySearchFilters(qs(""), {
      ...EMPTY_SEARCH_FILTERS,
      priceMin: 1_000_000,
    });
    expect(minOnly.get("minPrice")).toBe("1000000");
    expect(minOnly.has("maxPrice")).toBe(false);

    const maxOnly = applySearchFilters(qs("minPrice=1&maxPrice=2"), {
      ...EMPTY_SEARCH_FILTERS,
      priceMax: 2_000_000,
    });
    expect(maxOnly.has("minPrice")).toBe(false);
    expect(maxOnly.get("maxPrice")).toBe("2000000");
  });

  it("keeps room types the dialog cannot represent", () => {
    const next = applySearchFilters(qs("roomType=SHARED_ROOM,PRIVATE_ROOM"), {
      ...EMPTY_SEARCH_FILTERS,
      placeTypes: ["entire"],
    });
    expect(next.get("roomType")).toBe("SHARED_ROOM,ENTIRE_PLACE");
  });

  it("clears dialog-owned filters when deselected", () => {
    const next = applySearchFilters(
      qs("amenities=Washer,Free%20parking%20on%20premises&bedrooms=2"),
      EMPTY_SEARCH_FILTERS,
    );
    expect(next.has("amenities")).toBe(false);
    expect(next.has("bedrooms")).toBe(false);
  });
});
