import { beforeEach, describe, expect, it, vi } from "vitest";

const api = vi.hoisted(() => ({
  getCollections: vi.fn(),
  getItems: vi.fn(),
  addItem: vi.fn(),
  deleteItem: vi.fn(),
  createCollection: vi.fn(),
  deleteCollection: vi.fn(),
}));

vi.mock("@/api/endpoints/wishlist", () => ({ default: api, wishlistAPI: api }));
vi.mock("@/api/endpoints/activity", () => ({
  activityAPI: { recordActivity: vi.fn(() => Promise.reject(new Error("x"))) },
}));

import { useWishlistStore } from "./useWishlistStore";

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((res) => {
    resolve = res;
  });
  return { promise, resolve };
}

const ok = <T>(result: T) => ({ data: { result } });

describe("useWishlistStore", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useWishlistStore.getState().reset();
  });

  // S2: logout while hydrating must not let the previous user's wishlist reappear.
  it("drops a hydrate response that arrives after reset()", async () => {
    const collections = deferred<unknown>();
    api.getCollections.mockReturnValue(collections.promise);
    api.getItems.mockResolvedValue(ok([{ itemId: "i1", listingId: "L1" }]));

    const hydrating = useWishlistStore.getState().hydrateWishlist("token-A");
    useWishlistStore.getState().reset(); // logout
    collections.resolve(ok([{ categoryId: "c1", isDefault: true }]));
    await hydrating;

    const state = useWishlistStore.getState();
    expect(state.collections).toEqual([]);
    expect(state.listingMap).toEqual({});
    expect(state.loading).toBe(false);
  });

  // S2: a double click must not add the same listing twice.
  it("ignores a second toggle for a listing while the first is in flight", async () => {
    useWishlistStore.setState({
      collections: [{ categoryId: "c1", isDefault: true } as never],
    });
    const added = deferred<unknown>();
    api.addItem.mockReturnValue(added.promise);

    const first = useWishlistStore.getState().toggleListing("t", "L1");
    const second = await useWishlistStore.getState().toggleListing("t", "L1");
    expect(second).toBe(false);
    expect(api.addItem).toHaveBeenCalledTimes(1);

    added.resolve(ok({ itemId: "i1", listingId: "L1" }));
    await expect(first).resolves.toBe(true);
    expect(useWishlistStore.getState().listingMap.L1?.itemId).toBe("i1");
    expect(useWishlistStore.getState().pendingByListingId.L1).toBe(false);
  });

  // M4: a listing saved in two collections must be removed from the requested one only.
  it("removeItemFromCategory deletes the item of the given collection", async () => {
    useWishlistStore.setState({
      items: {
        c1: [{ itemId: "i1", listingId: "L1" } as never],
        c2: [{ itemId: "i2", listingId: "L1" } as never],
      },
      listingMap: { L1: { itemId: "i2", categoryId: "c2" } },
    });
    api.deleteItem.mockResolvedValue(ok(null));

    const result = await useWishlistStore
      .getState()
      .removeItemFromCategory("t", "c1", "L1");

    expect(result).toBe("removed");
    expect(api.deleteItem).toHaveBeenCalledWith("t", "i1");
    const state = useWishlistStore.getState();
    expect(state.items.c1).toEqual([]);
    expect(state.items.c2).toHaveLength(1);
    expect(state.listingMap.L1).toEqual({ itemId: "i2", categoryId: "c2" });
  });

  it("removeItemFromCategory reports failure and keeps the item", async () => {
    useWishlistStore.setState({
      items: { c1: [{ itemId: "i1", listingId: "L1" } as never] },
    });
    api.deleteItem.mockRejectedValue(new Error("boom"));

    const result = await useWishlistStore
      .getState()
      .removeItemFromCategory("t", "c1", "L1");

    expect(result).toBe("failed");
    expect(useWishlistStore.getState().items.c1).toHaveLength(1);
    expect(useWishlistStore.getState().error).toBe("boom");
    expect(useWishlistStore.getState().pendingByListingId.L1).toBe(false);
  });

  it("removeItemFromCategory ignores a second call while one is in flight", async () => {
    useWishlistStore.setState({
      items: { c1: [{ itemId: "i1", listingId: "L1" } as never] },
    });
    const deleted = deferred<unknown>();
    api.deleteItem.mockReturnValue(deleted.promise);

    const first = useWishlistStore
      .getState()
      .removeItemFromCategory("t", "c1", "L1");
    await expect(
      useWishlistStore.getState().removeItemFromCategory("t", "c1", "L1"),
    ).resolves.toBe("busy");
    deleted.resolve(ok(null));
    await expect(first).resolves.toBe("removed");
    expect(api.deleteItem).toHaveBeenCalledTimes(1);
  });

  it("deduplicates concurrent default collection creation in toggleListing", async () => {
    const created = deferred<unknown>();
    api.createCollection.mockReturnValue(created.promise);
    api.addItem.mockImplementation((_t: string, _c: string, p: { listingId: string }) =>
      Promise.resolve(ok({ itemId: `i-${p.listingId}`, listingId: p.listingId })),
    );

    const first = useWishlistStore.getState().toggleListing("t", "L1");
    const second = useWishlistStore.getState().toggleListing("t", "L2");
    expect(api.createCollection).toHaveBeenCalledTimes(1);

    created.resolve(ok({ categoryId: "c1", isDefault: true, itemCount: 0 }));
    await expect(Promise.all([first, second])).resolves.toEqual([true, true]);
    expect(useWishlistStore.getState().collections[0]?.itemCount).toBe(2);
  });

  it("toggleListing returns true after deleteItem if listing still exists in another collection", async () => {
    useWishlistStore.setState({
      collections: [
        { categoryId: "c1", isDefault: true, itemCount: 1 } as never,
        { categoryId: "c2", isDefault: false, itemCount: 1 } as never,
      ],
      items: {
        c1: [{ itemId: "i1", listingId: "L1" } as never],
        c2: [{ itemId: "i2", listingId: "L1" } as never],
      },
      listingMap: { L1: { itemId: "i2", categoryId: "c2" } },
    });
    api.deleteItem.mockResolvedValue(ok(null));

    const result = await useWishlistStore.getState().toggleListing("t", "L1");
    expect(result).toBe(true);
    expect(useWishlistStore.getState().collections[1]?.itemCount).toBe(0);
    expect(useWishlistStore.getState().collections[0]?.itemCount).toBe(1);
  });
});
