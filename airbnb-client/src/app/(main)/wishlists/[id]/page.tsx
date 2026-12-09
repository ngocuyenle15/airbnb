"use client";

import { useEffect, useMemo, useState } from "react";
import { useParams } from "next/navigation";
import { useSelector } from "react-redux";
import Link from "next/link";
import { ChevronLeft, Trash2 } from "lucide-react";
import { toast } from "sonner";
import {
  listingAPI,
  type HomeListingCardResponse,
  unwrapApiData,
} from "@/api/endpoints/listing";
import ListingCard from "@/components/cards/ListingCard";
import { useWishlistStore } from "@/hooks/useWishlistStore";
import type { RootState } from "@/store";

interface RoomResult {
  listingId?: string;
  title?: string;
  city?: string;
  country?: string;
  coverImageUrl?: string;
  basePrice?: number;
  currency?: string;
  rating?: number;
  maxGuests?: number;
  pricing?: {
    basePrice?: number;
    currency?: string;
  };
  photos?: Array<
    { url?: string; photoUrl?: string; isCover?: boolean } | string
  >;
}

type WishlistCardEntry =
  | { kind: "available"; listing: HomeListingCardResponse }
  | { kind: "unavailable"; listingId: string; itemId: string };

const mapRoomToCard = (room: RoomResult): HomeListingCardResponse | null => {
  if (!room?.listingId) return null;

  let cover = room.coverImageUrl || "";
  if (!cover && Array.isArray(room.photos) && room.photos.length > 0) {
    const preferred =
      room.photos.find(
        (photo) => typeof photo !== "string" && Boolean(photo?.isCover),
      ) ?? room.photos[0];
    cover =
      typeof preferred === "string"
        ? preferred
        : preferred?.photoUrl || preferred?.url || "";
  }

  return {
    listingId: room.listingId,
    title: room.title || "Listing",
    city: room.city || "Unknown",
    country: room.country || "Unknown",
    coverImageUrl:
      cover ||
      "https://images.unsplash.com/photo-1505693416388-ac5ce068fe85?q=80&w=1200&auto=format&fit=crop",
    basePrice: room.basePrice || room.pricing?.basePrice || 0,
    currency: room.currency || room.pricing?.currency || "VND",
    rating: room.rating || 0,
    maxGuests:
      typeof room.maxGuests === "number" && room.maxGuests > 0
        ? room.maxGuests
        : 2,
  };
};

export default function WishlistCollectionDetailPage() {
  const params = useParams();
  const routeId = params?.id;
  const categoryId = Array.isArray(routeId)
    ? (routeId[0] ?? "")
    : (routeId ?? "");

  const authStatus = useSelector((state: RootState) => state.auth.status);
  const token = useSelector((state: RootState) => state.auth.token);

  const {
    collections,
    items,
    fetchCollections,
    fetchItems,
    removeItemFromCategory,
    pendingByListingId,
  } = useWishlistStore();

  const [loading, setLoading] = useState(true);
  const [entries, setEntries] = useState<WishlistCardEntry[]>([]);

  useEffect(() => {
    if (authStatus !== "ready") return;
    let cancelled = false;

    const run = async () => {
      if (!token || !categoryId) {
        if (!cancelled) setLoading(false);
        return;
      }

      if (!cancelled) setLoading(true);
      await Promise.all([
        fetchCollections(token),
        fetchItems(token, categoryId),
      ]);
      if (cancelled) return;

      const categoryItems = (
        useWishlistStore.getState().items[categoryId] || []
      ).slice();

      const listingIds = Array.from(
        new Set(categoryItems.map((item) => item.listingId)),
      );
      const listingsById = new Map<string, RoomResult>();
      if (listingIds.length > 0) {
        try {
          const res = await listingAPI.getListingsByIds(listingIds);
          const batchListings = unwrapApiData(res.data) ?? [];
          for (const listing of batchListings) {
            if (listing?.listingId) {
              listingsById.set(listing.listingId, listing as RoomResult);
            }
          }
        } catch {
          // Listings not returned in batch will appear as unavailable cards.
        }
      }

      const resolvedEntries: WishlistCardEntry[] = categoryItems.map(
        (item): WishlistCardEntry => {
          const room = listingsById.get(item.listingId);
          const card = room ? mapRoomToCard(room) : null;
          if (card) {
            return { kind: "available", listing: card };
          }
          return {
            kind: "unavailable",
            listingId: item.listingId,
            itemId: item.itemId,
          };
        },
      );

      if (!cancelled) {
        setEntries(resolvedEntries);
        setLoading(false);
      }
    };

    void run();

    return () => {
      cancelled = true;
    };
  }, [authStatus, token, categoryId, fetchCollections, fetchItems]);

  const collection = useMemo(
    () => collections.find((c) => c.categoryId === categoryId),
    [collections, categoryId],
  );

  // M4: un-hearting here removes the item from THIS collection only, and the card is dropped
  // only after the server confirmed the delete.
  const handleRemoveFromCollection = async (listingId: string) => {
    if (!token) return;
    const result = await removeItemFromCategory(token, categoryId, listingId);
    if (result === "removed") {
      setEntries((prev) =>
        prev.filter((entry) =>
          entry.kind === "available"
            ? entry.listing.listingId !== listingId
            : entry.listingId !== listingId,
        ),
      );
    } else if (result === "failed") {
      toast.error(
        useWishlistStore.getState().error ??
          "Could not remove this listing. Please try again.",
      );
    }
  };

  if (authStatus !== "ready") {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
        <p className="text-neutral-600">Loading collection...</p>
      </div>
    );
  }

  if (!token) {
    return (
      <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
        <p className="text-neutral-600">
          Please log in to view your collection.
        </p>
      </div>
    );
  }

  return (
    <div className="mx-auto w-full max-w-7xl px-4 pb-10 sm:px-8">
      <Link
        href="/wishlists"
        className="inline-flex items-center gap-2 text-sm text-neutral-600 hover:text-neutral-900"
      >
        <ChevronLeft className="size-4" />
        Back to wishlists
      </Link>

      <h1 className="mt-4 text-4xl font-semibold tracking-tight text-neutral-900">
        {collection?.name || "Collection"}
      </h1>
      <p className="mt-2 text-neutral-500">
        {(items[categoryId] || []).length} saved
      </p>

      {loading ? (
        <p className="mt-8 text-neutral-600">Loading item...</p>
      ) : entries.length === 0 ? (
        <div className="mt-8 rounded-2xl border border-neutral-200 bg-white p-8">
          <p className="text-neutral-700">
            Collection doesn&apos;t have any items.
          </p>
        </div>
      ) : (
        <section className="mt-8 grid grid-cols-1 gap-6 sm:grid-cols-2 lg:grid-cols-3">
          {entries.map((entry) =>
            entry.kind === "available" ? (
              <ListingCard
                key={entry.listing.listingId}
                listing={entry.listing}
                wished
                wishlistLoading={!!pendingByListingId[entry.listing.listingId]}
                onToggleWishlist={() =>
                  handleRemoveFromCollection(entry.listing.listingId)
                }
              />
            ) : (
              <div
                key={entry.itemId}
                className="flex flex-col justify-between rounded-2xl border border-dashed border-neutral-300 bg-neutral-50 p-6"
              >
                <div>
                  <p className="text-base font-semibold text-neutral-900">
                    Listing unavailable
                  </p>
                  <p className="mt-2 text-sm text-neutral-600">
                    This listing is no longer available or has been removed by
                    the host.
                  </p>
                </div>
                <button
                  type="button"
                  disabled={!!pendingByListingId[entry.listingId]}
                  onClick={() =>
                    void handleRemoveFromCollection(entry.listingId)
                  }
                  className="mt-6 inline-flex items-center justify-center gap-2 rounded-xl border border-neutral-300 bg-white px-4 py-2.5 text-sm font-medium text-neutral-800 transition hover:bg-neutral-100 disabled:cursor-not-allowed disabled:opacity-60"
                >
                  <Trash2 className="size-4" />
                  {pendingByListingId[entry.listingId]
                    ? "Removing..."
                    : "Remove from wishlist"}
                </button>
              </div>
            ),
          )}
        </section>
      )}
    </div>
  );
}
