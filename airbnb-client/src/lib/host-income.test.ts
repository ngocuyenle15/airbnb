import { describe, expect, it, vi } from "vitest";
import { fetchPagesUntilCovered, sumByCurrency } from "./host-income";

describe("sumByCurrency", () => {
  it("groups totals per currency instead of mixing them", () => {
    expect(
      sumByCurrency([
        { amount: 10, currency: "USD" },
        { amount: 200000, currency: "VND" },
        { amount: 5.5, currency: "usd" },
        { amount: null, currency: "VND" },
      ]),
    ).toEqual([
      { currency: "USD", amount: 15.5 },
      { currency: "VND", amount: 200000 },
    ]);
  });

  it("uses the fallback currency when missing and returns [] for no items", () => {
    expect(sumByCurrency([{ amount: 3, currency: "" }], "EUR")).toEqual([
      { currency: "EUR", amount: 3 },
    ]);
    expect(sumByCurrency([])).toEqual([]);
  });
});

describe("fetchPagesUntilCovered", () => {
  const pages = [[{ id: "a" }, { id: "b" }], [{ id: "c" }], [{ id: "d" }]];
  const makeFetch = () =>
    vi.fn(async (page: number) => ({
      content: pages[page] ?? [],
      totalPages: pages.length,
    }));

  it("stops as soon as all needed ids are covered", async () => {
    const fetchPage = makeFetch();
    const items = await fetchPagesUntilCovered(fetchPage, (i) => i.id, ["c"]);
    expect(fetchPage).toHaveBeenCalledTimes(2);
    expect(items.map((i) => i.id)).toEqual(["a", "b", "c"]);
  });

  it("stops when pages are exhausted or the page cap is reached", async () => {
    const all = makeFetch();
    await fetchPagesUntilCovered(all, (i) => i.id, ["zzz"]);
    expect(all).toHaveBeenCalledTimes(3);

    const capped = makeFetch();
    await fetchPagesUntilCovered(capped, (i) => i.id, ["zzz"], 1);
    expect(capped).toHaveBeenCalledTimes(1);
  });

  it("does not fetch when nothing is needed", async () => {
    const fetchPage = makeFetch();
    expect(await fetchPagesUntilCovered(fetchPage, (i) => i.id, [])).toEqual(
      [],
    );
    expect(fetchPage).not.toHaveBeenCalled();
  });
});
