"use client";

import { Heart } from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useState } from "react";
import { useSelector } from "react-redux";
import { activityAPI } from "@/api/endpoints/activity";
import type { ListingResponse } from "@/api/endpoints/listing";
import { formatPrice } from "@/contants";
import useLoginModal from "@/hooks/userLoginModal";
import { useWishlistStore } from "@/hooks/useWishlistStore";
import { authStorage } from "@/lib/auth-storage";
import {
  isFlakyImageHost,
  resolveListingImageUrl,
} from "@/lib/safe-image-url";
import type { RootState } from "@/store";
import { enumLabel, placeText } from "@/lib/labels";

const fallbackImage = "/header/home.png";

function resolveCoverImage(listing: ListingResponse) {
  const raw =
    listing.photos?.find((photo) => photo.isCover)?.photoUrl ??
    listing.photos?.[0]?.photoUrl;
  return resolveListingImageUrl(raw, fallbackImage);
}

function formatStayDetails(listing: ListingResponse) {
  return [
    enumLabel(listing.roomType),
    `${listing.maxGuests} khách`,
    `${listing.numBedrooms} phòng ngủ`,
    `${listing.numBeds} giường`,
  ]
    .filter(Boolean)
    .join(" · ");
}

interface SearchListingCardProps {
  listing: ListingResponse;
}

export default function SearchListingCard({ listing }: SearchListingCardProps) {
  const [failedSrc, setFailedSrc] = useState<string | null>(null);
  const token = useSelector((state: RootState) => state.auth.token);
  const loginModal = useLoginModal();
  const { listingMap, pendingByListingId, toggleListing } = useWishlistStore();
  const wished = Boolean(listingMap[listing.listingId]);
  const wishlistLoading = Boolean(pendingByListingId[listing.listingId]);

  const coverImageUrl = resolveCoverImage(listing);
  const imageSource =
    coverImageUrl && failedSrc !== coverImageUrl
      ? coverImageUrl
      : fallbackImage;
  const basePrice = listing.pricing?.basePrice ?? 0;
  const currency = listing.pricing?.currency || "VND";
  const recordClick = () => {
    const activeToken =
      token ??
      (typeof window !== "undefined" ? authStorage.getAccessToken() : null);

    if (!activeToken) return;

    void activityAPI
      .recordActivity(listing.listingId, {
        eventType: "CLICK",
      })
      .catch(() => {});
  };

  const handleToggleWishlist = async () => {
    const activeToken =
      token ??
      (typeof window !== "undefined" ? authStorage.getAccessToken() : null);

    if (!activeToken) {
      loginModal.onOpen();
      return;
    }

    await toggleListing(activeToken, listing.listingId);
  };

  return (
    <article className="group relative">
      <Link
        href={`/rooms/${listing.listingId}`}
        className="block"
        onClick={recordClick}
      >
        <div className="relative aspect-[20/13] overflow-hidden rounded-2xl bg-neutral-100">
          <Image
            src={imageSource}
            alt={listing.title}
            fill
            className="object-cover transition duration-500 group-hover:scale-[1.03]"
            sizes="(max-width: 767px) 92vw, (max-width: 1535px) 44vw, 28vw"
            unoptimized={
              imageSource !== fallbackImage && isFlakyImageHost(imageSource)
            }
            onError={() => setFailedSrc(coverImageUrl)}
          />

          {listing.instantBook ? (
            <span className="absolute left-3 top-3 rounded-full bg-white px-2.5 py-1 text-xs font-semibold text-neutral-950 shadow-sm">
              Đặt ngay
            </span>
          ) : null}
        </div>

        <div className="mt-3 space-y-0.5">
          <div className="flex items-start justify-between gap-2">
            <h2 className="line-clamp-1 text-sm font-semibold text-neutral-950">
              {placeText(listing.city, listing.country)}
            </h2>
          </div>

          <p className="line-clamp-1 text-sm text-neutral-500">
            {listing.title}
          </p>
          <p className="line-clamp-1 text-sm text-neutral-500">
            {formatStayDetails(listing)}
          </p>
          <p className="pt-1 text-sm text-neutral-950">
            <span className="font-semibold underline">
              {formatPrice(basePrice, currency)}
            </span>
            <span className="text-neutral-500"> / đêm</span>
          </p>
        </div>
      </Link>

      <button
        type="button"
        disabled={wishlistLoading}
        aria-label={wished ? "Xóa khỏi danh sách yêu thích" : "Lưu vào danh sách yêu thích"}
        aria-pressed={wished}
        className={`absolute right-3 top-3 z-20 flex size-8 items-center justify-center rounded-full transition hover:scale-110 ${
          wishlistLoading ? "cursor-not-allowed opacity-60" : ""
        }`}
        onClick={() => void handleToggleWishlist()}
      >
        <Heart
          aria-hidden="true"
          className={`size-[22px] drop-shadow-[0_1px_2px_rgba(0,0,0,0.5)] ${
            wished ? "fill-rose-500 stroke-rose-500" : "fill-transparent stroke-white"
          }`}
          strokeWidth={2}
        />
      </button>
    </article>
  );
}
