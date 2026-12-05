"use client";

import { ChevronLeft, ChevronRight, MessageSquare, Star } from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { useState } from "react";
import {
  Dialog,
  DialogContent,
  DialogTitle,
} from "@/components/ui/dialog";
import { toSafeImageUrl } from "@/lib/safe-image-url";

import { ratingCategoryConfig } from "./ratingCategories";

interface RatingRecord {
  id?: string | null;
  userId?: string | null;
  reviewerFullName?: string | null;
  reviewerAvatarUrl?: string | null;
  overallRating?: number | null;
  cleanliness?: number | null;
  accuracy?: number | null;
  checkIn?: number | null;
  communication?: number | null;
  location?: number | null;
  value?: number | null;
  review?: string | null;
  photos?: RatingPhotoRecord[] | null;
  createdAt?: string | null;
}

interface RatingPhotoRecord {
  id?: string | null;
  imageUrl?: string | null;
  sortOrder?: number | null;
}

const formatRating = (value: number) => value.toFixed(1);

const getAverage = (ratings: RatingRecord[], key: keyof RatingRecord) => {
  const values = ratings
    .map((rating) => rating[key])
    .filter(
      (value): value is number =>
        typeof value === "number" && !Number.isNaN(value),
    );

  if (values.length === 0) {
    return 0;
  }

  return values.reduce((sum, value) => sum + value, 0) / values.length;
};

const toGuestLabel = (rating: RatingRecord) => {
  if (rating.reviewerFullName?.trim()) {
    return rating.reviewerFullName.trim();
  }

  if (!rating.userId) {
    return "Guest";
  }

  if (rating.userId.length <= 12) {
    return rating.userId;
  }

  return `${rating.userId.slice(0, 8)}...${rating.userId.slice(-4)}`;
};

const toAvatarText = (rating: RatingRecord) => {
  if (rating.reviewerFullName?.trim()) {
    return rating.reviewerFullName
      .trim()
      .split(/\s+/)
      .slice(0, 2)
      .map((part) => part[0]?.toUpperCase() ?? "")
      .join("");
  }

  if (!rating.userId) {
    return "GU";
  }

  return rating.userId.slice(0, 2).toUpperCase();
};

const toDisplayDate = (createdAt?: string | null) => {
  if (!createdAt) {
    return "";
  }

  const date = new Date(createdAt);
  if (Number.isNaN(date.getTime())) {
    return "";
  }

  return date.toLocaleDateString("en-US", {
    month: "short",
    year: "numeric",
  });
};

function InlineRatingStars({ value }: { value: number }) {
  const roundedValue = Math.round(value);

  return (
    <div className="flex items-center gap-0.5 text-zinc-900">
      {Array.from({ length: 5 }, (_, index) => (
        <Star
          key={`rating-star-${index + 1}`}
          className={`h-3.5 w-3.5 ${index < roundedValue ? "fill-current" : "text-zinc-300"}`}
        />
      ))}
    </div>
  );
}

export function ListingRatingPanel({
  averageRating,
  ratings,
  totalReviewCount,
}: {
  averageRating: number;
  ratings: RatingRecord[];
  totalReviewCount?: number;
}) {
  const [showAllReviews, setShowAllReviews] = useState(false);
  const [lightbox, setLightbox] = useState<{
    photos: Array<{ key: string; imageUrl: string }>;
    index: number;
    reviewerLabel: string;
  } | null>(null);

  const computedAverage =
    averageRating > 0 ? averageRating : getAverage(ratings, "overallRating");
  const hasRating = computedAverage > 0;
  const totalReviews =
    typeof totalReviewCount === "number" && totalReviewCount >= ratings.length
      ? totalReviewCount
      : ratings.length;
  const writtenReviews = ratings.filter(
    (rating) =>
      typeof rating.review === "string" && rating.review.trim().length > 0,
  );
  const visibleReviews = showAllReviews
    ? writtenReviews
    : writtenReviews.slice(0, 8);
  const displayCategories = ratingCategoryConfig.map((category) => ({
    ...category,
    score: getAverage(ratings, category.key as keyof RatingRecord),
  }));

  return (
    <section className="space-y-8">
      <div className="flex flex-col gap-5 border-b border-[#ebebeb] pb-6 lg:flex-row lg:items-end lg:justify-between">
        <div>
          <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
            Reviews
          </p>
          <div className="mt-2 flex items-center gap-3">
            <Star className="h-6 w-6 fill-current text-[#222222]" />
            <h2 className="text-[44px] font-semibold leading-none tracking-tight text-[#222222]">
              {hasRating ? formatRating(computedAverage) : "--"}
            </h2>
          </div>
          {totalReviews > 0 && computedAverage >= 4.8 ? (
            <p className="mt-2 text-sm text-zinc-500">Guest favorite</p>
          ) : null}
          <p className="text-sm text-zinc-400">
            Based on {totalReviews} review{totalReviews === 1 ? "" : "s"}
          </p>
        </div>

        <div className="grid grid-cols-2 gap-x-4 gap-y-4 text-sm sm:grid-cols-3 lg:grid-cols-6">
          {displayCategories.map((category) => {
            const score = category.score;
            const Icon = category.icon;
            return (
              <div
                key={category.key}
                className="min-w-0 rounded-[14px] border border-[#ebebeb] bg-white px-3 py-3"
              >
                <div className="flex items-center gap-2">
                  <div className="flex h-8 w-8 items-center justify-center rounded-full bg-[#f7f7f7] text-[#222222]">
                    <Icon className="h-4 w-4" />
                  </div>
                  <p className="text-xs font-medium uppercase tracking-[0.12em] text-zinc-400">
                    {category.label}
                  </p>
                </div>
                <div className="mt-2 flex items-center gap-2">
                  <div className="h-1.5 w-16 rounded-full bg-[#f2f2f2]">
                    <div
                      className="h-1.5 rounded-full bg-[#222222]"
                      style={{
                        width: `${Math.min(100, Math.round((score / 5) * 100))}%`,
                      }}
                    />
                  </div>
                  <span className="text-sm font-medium text-[#222222]">
                    {score > 0 ? formatRating(score) : "--"}
                  </span>
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {visibleReviews.length > 0 ? (
        <div className="space-y-6">
          <div className="grid grid-cols-1 gap-6 md:grid-cols-2">
            {visibleReviews.map((rating, index) => {
              const displayDate = toDisplayDate(rating.createdAt);
              const reviewerLabel = toGuestLabel(rating);
              // Only photos on allowed image hosts reach <Image> and the lightbox.
              const urlCounts = new Map<string, number>();
              const reviewPhotos = (rating.photos ?? []).flatMap((photo) => {
                const imageUrl = toSafeImageUrl(photo.imageUrl);
                if (!imageUrl) return [];
                const count = (urlCounts.get(imageUrl) ?? 0) + 1;
                urlCounts.set(imageUrl, count);
                return [
                  {
                    ...photo,
                    imageUrl,
                    key: photo.id ?? `${imageUrl}#${count}`,
                  },
                ];
              });
              const avatarUrl = toSafeImageUrl(rating.reviewerAvatarUrl);
              const visiblePhotos = reviewPhotos.slice(0, 4);
              const hiddenPhotoCount = Math.max(
                0,
                reviewPhotos.length - visiblePhotos.length,
              );

              return (
                <article
                  key={rating.id ?? `${rating.userId}-${index}`}
                  className="rounded-[16px] border border-[#ebebeb] bg-white p-4"
                >
                  <div className="flex items-center gap-3">
                    {avatarUrl ? (
                      <Image
                        src={avatarUrl}
                        alt={reviewerLabel}
                        width={40}
                        height={40}
                        className="h-10 w-10 rounded-full object-cover"
                      />
                    ) : (
                      <div className="flex h-10 w-10 items-center justify-center rounded-full bg-[#222222] text-xs font-semibold text-white">
                        {toAvatarText(rating)}
                      </div>
                    )}

                    <div>
                      {rating.userId ? (
                        <Link
                          href={`/users/profile/${rating.userId}`}
                          className="font-medium text-[#222222] hover:underline transition"
                        >
                          {reviewerLabel}
                        </Link>
                      ) : (
                        <p className="font-medium text-[#222222]">
                          {reviewerLabel}
                        </p>
                      )}
                      <p className="text-xs text-zinc-400">
                        {displayDate || "Guest review"}
                      </p>
                    </div>
                  </div>

                  <div className="flex items-center gap-2">
                    <InlineRatingStars value={rating.overallRating ?? 0} />
                    <span className="text-xs text-zinc-500">
                      {(rating.overallRating ?? 0) > 0
                        ? formatRating(rating.overallRating ?? 0)
                        : "--"}
                    </span>
                  </div>

                  <p className="mt-3 text-sm leading-6 text-zinc-700">
                    {rating.review}
                  </p>

                  {visiblePhotos.length > 0 ? (
                    <div className="mt-4 grid grid-cols-4 gap-2">
                      {visiblePhotos.map((photo, photoIndex) => (
                        <button
                          key={photo.key}
                          type="button"
                          onClick={() =>
                            setLightbox({
                              photos: reviewPhotos.map((item) => ({
                                key: item.key,
                                imageUrl: item.imageUrl,
                              })),
                              index: photoIndex,
                              reviewerLabel,
                            })
                          }
                          className="relative aspect-square overflow-hidden rounded-xl bg-zinc-100 text-left"
                          aria-label={
                            photoIndex === visiblePhotos.length - 1 &&
                            hiddenPhotoCount > 0
                              ? `View all ${reviewPhotos.length} review photos`
                              : `Open review photo ${photoIndex + 1}`
                          }
                        >
                          <Image
                            src={photo.imageUrl}
                            alt={`Stay upload ${photoIndex + 1}`}
                            fill
                            sizes="(min-width: 768px) 120px, 25vw"
                            className="h-full w-full object-cover transition duration-200 hover:scale-105"
                          />
                          {photoIndex === visiblePhotos.length - 1 &&
                          hiddenPhotoCount > 0 ? (
                            <span className="absolute inset-0 flex items-center justify-center bg-black/45 text-sm font-semibold text-white">
                              +{hiddenPhotoCount}
                            </span>
                          ) : null}
                        </button>
                      ))}
                    </div>
                  ) : null}
                </article>
              );
            })}
          </div>

          {writtenReviews.length > 8 ? (
            <div>
              <button
                type="button"
                onClick={() => setShowAllReviews((prev) => !prev)}
                className="inline-flex items-center justify-center rounded-full border border-[#222222] bg-white px-5 py-2.5 text-sm font-semibold text-[#222222] transition hover:bg-[#f7f7f7]"
              >
                {showAllReviews
                  ? "Show fewer reviews"
                  : `Show all ${writtenReviews.length} reviews`}
              </button>
            </div>
          ) : null}
        </div>
      ) : (
        <div className="rounded-[16px] border border-dashed border-[#dddddd] bg-[#f7f7f7] p-8 text-center text-zinc-500">
          {totalReviews > 0 ? (
            <div className="mx-auto max-w-md space-y-2">
              <div className="flex justify-center">
                <MessageSquare className="h-5 w-5 text-[#ff385c]" />
              </div>
              <p className="text-sm font-medium text-[#222222]">
                Ratings exist, but there are no written reviews yet.
              </p>
              <p className="text-sm text-zinc-500">
                The score summary above is still based on guest ratings.
              </p>
            </div>
          ) : (
            <p>No reviews yet. Be the first guest to leave feedback.</p>
          )}
        </div>
      )}

      <Dialog
        open={Boolean(lightbox)}
        onOpenChange={(open) => {
          if (!open) setLightbox(null);
        }}
      >
        <DialogContent className="max-w-3xl overflow-hidden rounded-[20px] border-0 bg-zinc-950 p-0 text-white">
          {lightbox ? (
            <>
              <div className="flex items-center justify-between border-b border-white/10 px-6 py-4">
                <div>
                  <DialogTitle className="text-base font-semibold">
                    Photos by {lightbox.reviewerLabel}
                  </DialogTitle>
                  <p className="text-xs text-white/60">
                    {lightbox.index + 1} / {lightbox.photos.length}
                  </p>
                </div>
              </div>

              <div className="relative flex aspect-[4/3] w-full items-center justify-center bg-black">
                <Image
                  src={lightbox.photos[lightbox.index].imageUrl}
                  alt={`Review photo ${lightbox.index + 1}`}
                  fill
                  sizes="(max-width: 768px) 100vw, 768px"
                  className="object-contain"
                />

                {lightbox.photos.length > 1 ? (
                  <>
                    <button
                      type="button"
                      aria-label="Previous photo"
                      onClick={() =>
                        setLightbox((current) =>
                          current
                            ? {
                                ...current,
                                index:
                                  (current.index - 1 + current.photos.length) %
                                  current.photos.length,
                              }
                            : null,
                        )
                      }
                      className="absolute left-3 top-1/2 flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-black/60 text-white transition hover:bg-black/80"
                    >
                      <ChevronLeft className="h-5 w-5" />
                    </button>
                    <button
                      type="button"
                      aria-label="Next photo"
                      onClick={() =>
                        setLightbox((current) =>
                          current
                            ? {
                                ...current,
                                index:
                                  (current.index + 1) % current.photos.length,
                              }
                            : null,
                        )
                      }
                      className="absolute right-3 top-1/2 flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-black/60 text-white transition hover:bg-black/80"
                    >
                      <ChevronRight className="h-5 w-5" />
                    </button>
                  </>
                ) : null}
              </div>

              {lightbox.photos.length > 1 ? (
                <div className="flex gap-2 overflow-x-auto border-t border-white/10 p-4">
                  {lightbox.photos.map((photo, idx) => (
                    <button
                      key={photo.key}
                      type="button"
                      onClick={() =>
                        setLightbox((current) =>
                          current ? { ...current, index: idx } : null,
                        )
                      }
                      className={`relative h-14 w-14 shrink-0 overflow-hidden rounded-lg border-2 transition ${
                        idx === lightbox.index
                          ? "border-white"
                          : "border-transparent opacity-60 hover:opacity-100"
                      }`}
                    >
                      <Image
                        src={photo.imageUrl}
                        alt={`Thumbnail ${idx + 1}`}
                        fill
                        sizes="56px"
                        className="object-cover"
                      />
                    </button>
                  ))}
                </div>
              ) : null}
            </>
          ) : null}
        </DialogContent>
      </Dialog>
    </section>
  );
}
