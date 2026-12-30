import { beforeEach, describe, expect, it, vi } from "vitest";
import { listingAPI } from "@/api/endpoints/listing";
import SearchPage from "@/app/(search)/search/page";
import { buildSearchBarQuery, isListingInPlace } from "./search-destination";

const search = vi.spyOn(listingAPI, "searchListingsWithFilters");

function answer(listings: Array<Record<string, unknown>>) {
  return { data: { code: 1000, data: listings } } as unknown as Awaited<
    ReturnType<typeof listingAPI.searchListingsWithFilters>
  >;
}

const openSearch = (params: Record<string, string>) =>
  SearchPage({ searchParams: Promise.resolve(params) });

describe("buildSearchBarQuery", () => {
  const guests = { adults: 1, children: 0, infants: 0, pets: 0 };

  // WEB-03: changing dates after a Nearby search used to search for the word "Nearby".
  it("keeps the coordinates of a Nearby search", () => {
    const query = buildSearchBarQuery({
      where: "Nearby",
      locationKeyword: "",
      nearby: { latitude: "16.05", longitude: "108.2", radius: "25" },
      checkIn: "2027-01-10",
      checkOut: "2027-01-12",
      guests,
    });
    expect(query.has("q")).toBe(false);
    expect(query.get("latitude")).toBe("16.05");
    expect(query.get("longitude")).toBe("108.2");
    expect(query.get("radius")).toBe("25");
    expect(query.get("checkIn")).toBe("2027-01-10");
  });

  it("sends typed destinations as q", () => {
    const query = buildSearchBarQuery({
      where: " Hue ",
      locationKeyword: "",
      nearby: null,
      checkIn: "",
      checkOut: "",
      guests: { ...guests, pets: 1 },
    });
    expect(query.toString()).toBe("q=Hue&pets=1");
  });
});

describe("SearchPage filters", () => {
  beforeEach(() => {
    search.mockReset();
    search.mockResolvedValue(answer([]));
  });

  // WEB-04: "Hue" as a keyword matched every "cho thuê" description.
  it.each(["Hue", "Huế"])("searches %s as a city", async (q) => {
    await openSearch({ q });
    expect(search.mock.calls[0][0]).toMatchObject({
      city: q,
      keyword: undefined,
    });
  });

  it("adds only listings located in the city from the keyword lookup", async () => {
    search.mockImplementation(async (filters) =>
      filters.city
        ? answer([])
        : answer([
            { listingId: "hcm", title: "Center", city: "TP. Hồ Chí Minh" },
            { listingId: "dn", title: "Near Ho Chi Minh", city: "Da Nang" },
          ]),
    );
    const html = JSON.stringify(await openSearch({ q: "Ho Chi Minh" }));
    expect(html).toContain('"hcm"');
    expect(html).not.toContain('"dn"');
  });

  it("passes state through and keeps other places as keywords", async () => {
    await openSearch({ state: "Khanh Hoa" });
    expect(search).toHaveBeenLastCalledWith(
      expect.objectContaining({ state: "Khanh Hoa", keyword: undefined }),
    );
    await openSearch({ q: "Khanh Hoa" });
    expect(search).toHaveBeenLastCalledWith(
      expect.objectContaining({ keyword: "Khanh Hoa", city: undefined }),
    );
  });

  // WEB-05: the pet count was dropped.
  it("asks the server for pet-friendly listings", async () => {
    await openSearch({ pets: "1" });
    expect(search.mock.calls[0][0]).toMatchObject({ petsAllowed: true });
    await openSearch({ pets: "0" });
    expect(search.mock.calls[1][0]).toMatchObject({ petsAllowed: undefined });
  });
});

describe("isListingInPlace", () => {
  it("compares city and state without accents or spaces", () => {
    expect(isListingInPlace({ city: "Hà Nội" }, "Hanoi")).toBe(true);
    expect(isListingInPlace({ state: "Thừa Thiên Huế" }, "Hue")).toBe(true);
    expect(isListingInPlace({ city: "Da Nang" }, "Hue")).toBe(false);
  });
});
