import { create } from "zustand";
import type {
  CreateWishlistCategoryRequest,
  WishlistCategoryResponse,
  WishlistItemResponse,
} from "@/api/endpoints/wishlist";
import wishlistAPI from "@/api/endpoints/wishlist";
import { activityAPI } from "@/api/endpoints/activity";
import { backendMessage } from "@/lib/backend-messages";

interface ListingWishlistEntry {
  itemId: string;
  categoryId: string;
}

type WishlistItemsByCategory = Record<string, WishlistItemResponse[]>;
type WishlistMapByListingId = Record<string, ListingWishlistEntry>;
type WishlistEntriesByListingId = Record<string, ListingWishlistEntry[]>;
export type RemoveFromCategoryResult = "removed" | "failed" | "busy";

const DEFAULT_COLLECTION_PAYLOAD: CreateWishlistCategoryRequest = {
  name: "Yêu thích",
  description: "Những nơi tôi đã lưu",
};

const toErrorMessage = (error: unknown) => {
  const message =
    (error as { response?: { data?: { message?: string } } })?.response?.data
      ?.message ?? (error as { message?: string })?.message;
  return backendMessage(message) ?? "Yêu cầu danh sách yêu thích thất bại";
};

const buildListingMap = (
  items: WishlistItemsByCategory,
): WishlistMapByListingId => {
  const listingMap: WishlistMapByListingId = {};

  Object.entries(items).forEach(([categoryId, categoryItems]) => {
    categoryItems.forEach((item) => {
      listingMap[item.listingId] = {
        itemId: item.itemId,
        categoryId,
      };
    });
  });

  return listingMap;
};

const buildListingEntriesMap = (
  items: WishlistItemsByCategory,
): WishlistEntriesByListingId => {
  const entriesMap: WishlistEntriesByListingId = {};
  Object.entries(items).forEach(([categoryId, categoryItems]) => {
    categoryItems.forEach((item) => {
      const list = entriesMap[item.listingId] ?? [];
      list.push({ itemId: item.itemId, categoryId });
      entriesMap[item.listingId] = list;
    });
  });
  return entriesMap;
};

const findTargetCollection = (collections: WishlistCategoryResponse[]) => {
  return collections[0] ?? null;
};

interface WishlistState {
  collections: WishlistCategoryResponse[];
  items: WishlistItemsByCategory;
  listingMap: WishlistMapByListingId;
  listingEntriesMap: WishlistEntriesByListingId;
  pendingByListingId: Record<string, boolean>;

  loading: boolean;
  error: string | null;

  fetchCollections: (token: string) => Promise<void>;
  createCollection: (
    token: string,
    payload: CreateWishlistCategoryRequest,
  ) => Promise<WishlistCategoryResponse | null>;
  deleteCollection: (token: string, categoryId: string) => Promise<void>;

  fetchItems: (token: string, categoryId: string) => Promise<void>;
  addItem: (
    token: string,
    categoryId: string,
    payload: { listingId: string; note?: string },
  ) => Promise<void>;
  deleteItem: (token: string, itemId: string) => Promise<void>;

  hydrateWishlist: (token: string) => Promise<void>;
  toggleListing: (token: string, listingId: string) => Promise<boolean>;
  /**
   * Removes the listing from one specific collection (by that collection's itemId), unlike
   * toggleListing which acts on listingMap and may hit another collection holding the listing.
   */
  removeItemFromCategory: (
    token: string,
    categoryId: string,
    listingId: string,
  ) => Promise<RemoveFromCategoryResult>;
  reset: () => void;
}

const initialWishlistState = {
  collections: [],
  items: {},
  listingMap: {},
  listingEntriesMap: {},
  pendingByListingId: {},
  loading: false,
  error: null,
};

// S2: bumped by reset() (logout / session expiry). Every async action captures the generation
// when it starts and drops its writes if a reset happened meanwhile, so a response for the
// previous user can never repopulate the store for the next one.
let storeGeneration = 0;
let defaultCollectionPromise: Promise<WishlistCategoryResponse | null> | null =
  null;

export const useWishlistStore = create<WishlistState>((rawSet, get) => {
  const guard = () => {
    const generation = storeGeneration;
    return {
      isCurrent: () => generation === storeGeneration,
      set: (partial: Partial<WishlistState>) => {
        if (generation === storeGeneration) rawSet(partial);
      },
    };
  };

  return {
    ...initialWishlistState,

    fetchCollections: async (token) => {
      const { set } = guard();
      set({ loading: true, error: null });
      try {
        const res = await wishlistAPI.getCollections(token);
        set({ collections: res.data.result });
      } catch (error) {
        set({ error: toErrorMessage(error) });
      } finally {
        set({ loading: false });
      }
    },

    createCollection: async (token, payload) => {
      const { set, isCurrent } = guard();
      try {
        const res = await wishlistAPI.createCollection(token, payload);
        const created = res.data.result;
        set({
          collections: [created, ...get().collections],
        });
        return isCurrent() ? created : null;
      } catch (error) {
        set({ error: toErrorMessage(error) });
        return null;
      }
    },

    deleteCollection: async (token, categoryId) => {
      const { set } = guard();
      try {
        await wishlistAPI.deleteCollection(token, categoryId);
        const nextItems = { ...get().items };
        delete nextItems[categoryId];

        set({
          collections: get().collections.filter(
            (c) => c.categoryId !== categoryId,
          ),
          items: nextItems,
          listingMap: buildListingMap(nextItems),
          listingEntriesMap: buildListingEntriesMap(nextItems),
          error: null,
        });
      } catch (error) {
        set({ error: toErrorMessage(error) });
      }
    },

    fetchItems: async (token, categoryId) => {
      const { set } = guard();
      set({ loading: true });
      try {
        const res = await wishlistAPI.getItems(token, categoryId);
        const nextItems = {
          ...get().items,
          [categoryId]: res.data.result,
        };

        set({
          items: nextItems,
          listingMap: buildListingMap(nextItems),
          listingEntriesMap: buildListingEntriesMap(nextItems),
        });
      } catch (error) {
        set({ error: toErrorMessage(error) });
      } finally {
        set({ loading: false });
      }
    },

    addItem: async (token, categoryId, payload) => {
      const { set, isCurrent } = guard();
      try {
        const res = await wishlistAPI.addItem(token, categoryId, payload);

        const currentItems = get().items[categoryId] || [];
        const nextCategoryItems = [...currentItems, res.data.result];
        const nextItems = {
          ...get().items,
          [categoryId]: nextCategoryItems,
        };

        set({
          collections: get().collections.map((collection) =>
            collection.categoryId === categoryId
              ? { ...collection, itemCount: nextCategoryItems.length }
              : collection,
          ),
          items: nextItems,
          listingMap: buildListingMap(nextItems),
          listingEntriesMap: buildListingEntriesMap(nextItems),
          error: null,
        });

        if (isCurrent()) {
          void activityAPI
            .recordActivity(payload.listingId, { eventType: "WISHLIST" })
            .catch(() => {
              // tracking is best effort; never surface it as an unhandled rejection
            });
        }
      } catch (error) {
        set({ error: toErrorMessage(error) });
        throw error;
      }
    },

    deleteItem: async (token, itemId) => {
      const { set } = guard();
      try {
        await wishlistAPI.deleteItem(token, itemId);

        const nextItems: WishlistItemsByCategory = Object.fromEntries(
          Object.entries(get().items).map(([categoryId, categoryItems]) => [
            categoryId,
            categoryItems.filter((item) => item.itemId !== itemId),
          ]),
        );

        set({
          collections: get().collections.map((collection) =>
            collection.categoryId in nextItems
              ? {
                  ...collection,
                  itemCount: nextItems[collection.categoryId].length,
                }
              : collection,
          ),
          items: nextItems,
          listingMap: buildListingMap(nextItems),
          listingEntriesMap: buildListingEntriesMap(nextItems),
        });
      } catch (error) {
        set({ error: toErrorMessage(error) });
        throw error;
      }
    },

    hydrateWishlist: async (token) => {
      const { set } = guard();
      set({ loading: true, error: null });

      try {
        const collectionsRes = await wishlistAPI.getCollections(token);
        const collections = collectionsRes.data.result;

        const itemResults = await Promise.allSettled(
          collections.map(async (collection) => {
            const itemsRes = await wishlistAPI.getItems(
              token,
              collection.categoryId,
            );
            return [collection.categoryId, itemsRes.data.result] as const;
          }),
        );

        const successfulItems = itemResults.flatMap((result) =>
          result.status === "fulfilled" ? [result.value] : [],
        );
        const failedCount = itemResults.length - successfulItems.length;
        const nextItems: WishlistItemsByCategory = Object.fromEntries(
          collections.map((collection) => [
            collection.categoryId,
            successfulItems.find(
              ([categoryId]) => categoryId === collection.categoryId,
            )?.[1] ??
              get().items[collection.categoryId] ??
              [],
          ]),
        );

        set({
          collections,
          items: nextItems,
          listingMap: buildListingMap(nextItems),
          listingEntriesMap: buildListingEntriesMap(nextItems),
          error:
            failedCount > 0
              ? `Không thể làm mới ${failedCount} bộ sưu tập yêu thích.`
              : null,
        });
      } catch (error) {
        set({ error: toErrorMessage(error) });
      } finally {
        set({ loading: false });
      }
    },

    toggleListing: async (token, listingId) => {
      // S2: a second click (or a second heart for the same listing elsewhere on the page) while a
      // toggle is in flight would read the not-yet-updated listingMap and add a duplicate item.
      if (get().pendingByListingId[listingId]) {
        return !!get().listingMap[listingId];
      }
      const { set, isCurrent } = guard();
      set({
        pendingByListingId: {
          ...get().pendingByListingId,
          [listingId]: true,
        },
        error: null,
      });

      try {
        const existing = get().listingMap[listingId];
        if (existing) {
          await get().deleteItem(token, existing.itemId);
          return Boolean(get().listingMap[listingId]);
        }

        let targetCollection = findTargetCollection(get().collections);
        if (!targetCollection) {
          if (!defaultCollectionPromise) {
            const pending = get()
              .createCollection(token, DEFAULT_COLLECTION_PAYLOAD)
              .finally(() => {
                if (defaultCollectionPromise === pending) {
                  defaultCollectionPromise = null;
                }
              });
            defaultCollectionPromise = pending;
          }
          const created = await defaultCollectionPromise;
          if (!created || !isCurrent()) {
            throw new Error("Không thể tạo bộ sưu tập yêu thích");
          }
          targetCollection = created;
        }

        await get().addItem(token, targetCollection.categoryId, { listingId });
        return Boolean(get().listingMap[listingId]);
      } catch (error) {
        set({ error: toErrorMessage(error) });
        return !!get().listingMap[listingId];
      } finally {
        set({
          pendingByListingId: {
            ...get().pendingByListingId,
            [listingId]: false,
          },
        });
      }
    },

    removeItemFromCategory: async (token, categoryId, listingId) => {
      // Shares the per-listing lock with toggleListing so a double click (or a heart elsewhere)
      // cannot race this delete.
      if (get().pendingByListingId[listingId]) return "busy";
      const { set } = guard();
      set({
        pendingByListingId: {
          ...get().pendingByListingId,
          [listingId]: true,
        },
        error: null,
      });

      try {
        const item = (get().items[categoryId] ?? []).find(
          (candidate) => candidate.listingId === listingId,
        );
        // Not in this collection anymore: nothing to delete.
        if (!item) return "removed";
        await get().deleteItem(token, item.itemId);
        return "removed";
      } catch (error) {
        set({ error: toErrorMessage(error) });
        return "failed";
      } finally {
        set({
          pendingByListingId: {
            ...get().pendingByListingId,
            [listingId]: false,
          },
        });
      }
    },

    reset: () => {
      // Auth hết hạn phải clear cả cache theo user, không chỉ token. Nếu thiếu
      // reset này, user tiếp theo trên cùng browser session có thể tạm thấy
      // wishlist data của user trước đó.
      storeGeneration += 1;
      defaultCollectionPromise = null;
      rawSet(initialWishlistState);
    },
  };
});
