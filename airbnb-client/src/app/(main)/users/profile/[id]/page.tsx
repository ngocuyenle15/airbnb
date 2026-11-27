import {
  BadgeCheck,
  CalendarDays,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  Globe,
  Home,
  MessageSquare,
  ShieldCheck,
  Star,
  type Users,
} from "lucide-react";
import Image from "next/image";
import Link from "next/link";
import { notFound } from "next/navigation";

import { type PublicProfilePageData, userAPI } from "@/api/endpoints/user";
import { toSafeImageUrl } from "@/lib/safe-image-url";

interface PageProps {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ reviewPage?: string; listingPage?: string }>;
}

function parsePageParam(raw?: string): number {
  if (!raw) return 0;
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isFinite(parsed) || parsed < 0) return 0;
  return parsed;
}

function buildProfilePageHref(
  id: string,
  reviewPage: number,
  listingPage: number,
): string {
  const params = new URLSearchParams();
  if (reviewPage > 0) params.set("reviewPage", String(reviewPage));
  if (listingPage > 0) params.set("listingPage", String(listingPage));
  const query = params.toString();
  return `/users/profile/${encodeURIComponent(id)}${query ? `?${query}` : ""}`;
}

function resolveProfilePayload(payload: unknown): PublicProfilePageData | null {
  if (!payload || typeof payload !== "object") {
    return null;
  }

  const source = payload as Record<string, unknown>;
  const nested = source.data;

  if (nested && typeof nested === "object") {
    return nested as PublicProfilePageData;
  }

  return source as PublicProfilePageData;
}

function initials(name?: string) {
  if (!name || !name.trim()) {
    return "GU";
  }

  return name
    .trim()
    .split(/\s+/)
    .slice(0, 2)
    .map((part) => part[0]?.toUpperCase() ?? "")
    .join("");
}

function formatJoinDate(joinedAt?: string) {
  if (!joinedAt) {
    return "Joined recently";
  }

  const date = new Date(joinedAt);
  if (Number.isNaN(date.getTime())) {
    return "Joined recently";
  }

  return `Joined ${date.toLocaleDateString("en-US", {
    month: "long",
    year: "numeric",
  })}`;
}

function formatNumber(value?: number) {
  if (typeof value !== "number" || Number.isNaN(value)) {
    return "0";
  }

  return new Intl.NumberFormat("en-US").format(value);
}

function formatCompactNumber(value?: number) {
  if (typeof value !== "number" || Number.isNaN(value)) {
    return "0";
  }

  return new Intl.NumberFormat("en-US", {
    notation: value >= 1000 ? "compact" : "standard",
    maximumFractionDigits: 1,
  }).format(value);
}

function listingHref(listingId?: string) {
  return listingId ? `/rooms/${listingId}` : "/search";
}

function profileName(profile: PublicProfilePageData, routeId: string) {
  if (profile.host?.fullName?.trim()) {
    return profile.host.fullName.trim();
  }

  if (routeId.length > 10) {
    return `${routeId.slice(0, 6)}...${routeId.slice(-4)}`;
  }

  return routeId;
}

function formatDateLabel(value?: string) {
  if (!value) {
    return "Recently";
  }

  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return "Recently";
  }

  return date.toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
    year: "numeric",
  });
}

function ratingLabel(value?: number) {
  if (typeof value !== "number") {
    return "0.0";
  }

  return value.toFixed(1);
}

function parseRating(value: unknown) {
  if (typeof value === "number" && Number.isFinite(value)) {
    return value;
  }

  if (typeof value === "string") {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }

  return 0;
}

function getAboutText(profile: PublicProfilePageData, displayName: string) {
  if (profile.host?.isSuperhost) {
    return `${displayName} is an experienced host with a strong track record on Airbnb. Guests can expect consistent stays, clear communication, and a profile backed by verified activity.`;
  }

  return `${displayName} is an active Airbnb member. This public profile shows their host details, reviews, and listings that are available from the backend.`;
}

function getBadgeLabel(profile: PublicProfilePageData) {
  return profile.host?.isSuperhost ? "Superhost" : "Airbnb member";
}

function getHostAverageRating(profile: PublicProfilePageData) {
  const fromStats = parseRating(profile.stats?.overallRating);
  if (fromStats > 0) return fromStats;

  const fromHost = parseRating(
    (profile.host as Record<string, unknown> | undefined)?.overallRating ??
      (profile.host as Record<string, unknown> | undefined)?.avgRating ??
      (profile.host as Record<string, unknown> | undefined)?.rating,
  );
  if (fromHost > 0) return fromHost;

  const reviewRatings = (profile.reviews?.items ?? [])
    .map((review) => parseRating(review.rating))
    .filter((value) => value > 0);
  if (reviewRatings.length > 0) {
    return (
      reviewRatings.reduce((sum, value) => sum + value, 0) /
      reviewRatings.length
    );
  }

  return 0;
}

function getHostReviewCount(profile: PublicProfilePageData) {
  const fromStats = profile.stats?.reviewsCount;
  if (
    typeof fromStats === "number" &&
    Number.isFinite(fromStats) &&
    fromStats > 0
  ) {
    return fromStats;
  }

  const fromPage = profile.reviews?.totalElements;
  if (
    typeof fromPage === "number" &&
    Number.isFinite(fromPage) &&
    fromPage > 0
  ) {
    return fromPage;
  }

  return (profile.reviews?.items ?? []).length;
}

function getHostListingsCount(profile: PublicProfilePageData) {
  const fromStats = profile.stats?.activeListingsCount;
  if (
    typeof fromStats === "number" &&
    Number.isFinite(fromStats) &&
    fromStats > 0
  ) {
    return fromStats;
  }

  const fromPage = profile.listings?.totalElements;
  if (
    typeof fromPage === "number" &&
    Number.isFinite(fromPage) &&
    fromPage > 0
  ) {
    return fromPage;
  }

  return (profile.listings?.items ?? []).length;
}

function renderStars(rating?: number) {
  const value = typeof rating === "number" ? rating : 0;

  return [1, 2, 3, 4, 5].map((star) => (
    <Star
      key={star}
      className={
        star <= Math.round(value) ? "h-3.5 w-3.5 fill-current" : "h-3.5 w-3.5"
      }
    />
  ));
}

function ProfileStat({
  icon: Icon,
  label,
  value,
}: {
  icon: typeof Users;
  label: string;
  value: string;
}) {
  return (
    <div className="rounded-[16px] border border-[#ebebeb] bg-white p-4">
      <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-[0.14em] text-zinc-400">
        <Icon className="h-4 w-4 text-[#ff385c]" />
        <span>{label}</span>
      </div>
      <p className="mt-3 text-2xl font-semibold tracking-tight text-[#222222]">
        {value}
      </p>
    </div>
  );
}

function SectionHeading({
  eyebrow,
  title,
  subtitle,
}: {
  eyebrow: string;
  title: string;
  subtitle?: string;
}) {
  return (
    <div className="space-y-2">
      <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
        {eyebrow}
      </p>
      <h2 className="text-[22px] font-semibold tracking-tight text-[#222222] sm:text-[26px]">
        {title}
      </h2>
      {subtitle ? (
        <p className="max-w-3xl text-sm leading-6 text-zinc-500">{subtitle}</p>
      ) : null}
    </div>
  );
}

export default async function PublicProfilePage({
  params,
  searchParams,
}: PageProps) {
  const { id } = await params;
  const query = await searchParams;
  const reviewPage = parsePageParam(query.reviewPage);
  const listingPage = parsePageParam(query.listingPage);

  try {
    const response = await userAPI.getPublicProfilePageData(id, {
      reviewPage,
      listingPage,
    });
    const profile = resolveProfilePayload(response.data);

    if (!profile?.host) {
      return notFound();
    }

    const displayName = profileName(profile, id);
    const joinedText = formatJoinDate(profile.host.hostSince);
    const aboutText = getAboutText(profile, displayName);
    const reviews = profile.reviews?.items ?? [];
    const listings = profile.listings?.items ?? [];
    const reviewSize = profile.reviews?.size ?? reviews.length;
    const reviewTotal = profile.reviews?.totalElements ?? reviews.length;
    const reviewTotalPages =
      reviewSize > 0 ? Math.ceil(reviewTotal / reviewSize) : 1;
    const showReviewPagination = reviewTotal > reviewSize && reviewSize > 0;
    const listingSize = profile.listings?.size ?? listings.length;
    const listingTotal = profile.listings?.totalElements ?? listings.length;
    const listingTotalPages =
      listingSize > 0 ? Math.ceil(listingTotal / listingSize) : 1;
    const showListingPagination = listingTotal > listingSize && listingSize > 0;
    const rating = getHostAverageRating(profile);
    const reviewsCount = getHostReviewCount(profile);
    const listingsCount = getHostListingsCount(profile);
    const unavailableSections = profile.unavailableSections ?? [];
    const safeHostAvatarUrl = toSafeImageUrl(profile.host.avatarUrl);
    return (
      <div className="min-h-screen bg-white">
        <div className="mx-auto w-full max-w-7xl px-4 py-8 md:px-8 lg:px-10">
          <section className="border-b border-[#ebebeb] pb-8">
            <div className="flex flex-col gap-6 lg:flex-row lg:items-end lg:justify-between">
              <div className="flex items-start gap-5">
                <div className="flex h-24 w-24 shrink-0 items-center justify-center overflow-hidden rounded-[24px] border border-[#ebebeb] bg-[#f7f7f7]">
                  {safeHostAvatarUrl ? (
                    <Image
                      src={safeHostAvatarUrl}
                      alt={displayName}
                      width={96}
                      height={96}
                      unoptimized
                      className="h-full w-full object-cover"
                    />
                  ) : (
                    <span className="text-3xl font-semibold text-[#222222]">
                      {initials(displayName)}
                    </span>
                  )}
                </div>

                <div className="min-w-0">
                  <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
                    Public profile
                  </p>
                  <h1 className="mt-2 text-[30px] font-semibold tracking-tight text-[#222222] sm:text-[36px]">
                    {displayName}
                  </h1>
                  <div className="mt-3 flex flex-wrap items-center gap-x-4 gap-y-2 text-sm text-zinc-500">
                    <span className="inline-flex items-center gap-2">
                      <CalendarDays className="h-4 w-4 text-[#ff385c]" />
                      {joinedText}
                    </span>
                    <span className="inline-flex items-center gap-2">
                      <ShieldCheck className="h-4 w-4 text-[#ff385c]" />
                      {getBadgeLabel(profile)}
                    </span>
                    {profile.host.identityVerified === true ? (
                      <span className="inline-flex items-center gap-2">
                        <BadgeCheck className="h-4 w-4 text-emerald-600" />
                        Identity verified
                      </span>
                    ) : null}
                  </div>
                </div>
              </div>
            </div>
          </section>

          <div className="mt-8 space-y-8">
            {unavailableSections.length > 0 ? (
              <output className="block rounded-[16px] border border-amber-200 bg-amber-50 px-5 py-4 text-sm text-amber-900">
                Some profile activity is temporarily unavailable. Review and
                listing totals may be incomplete.
              </output>
            ) : null}
            <section className="border-b border-[#ebebeb] pb-8">
              <div className="grid gap-4 sm:grid-cols-3">
                <ProfileStat
                  icon={Star}
                  label="Rating"
                  value={ratingLabel(rating)}
                />
                <ProfileStat
                  icon={MessageSquare}
                  label="Reviews"
                  value={formatCompactNumber(reviewsCount)}
                />
                <ProfileStat
                  icon={Home}
                  label="Listings"
                  value={formatCompactNumber(listingsCount)}
                />
              </div>
            </section>

            <section className="border-b border-[#ebebeb] pb-8">
              <SectionHeading
                eyebrow="About"
                title="Profile overview"
                subtitle="A concise public profile that shows host identity, activity, reviews, and listings without extra decoration."
              />

              <div className="mt-5 grid gap-4 md:grid-cols-2">
                <div className="rounded-[16px] border border-[#ebebeb] bg-[#f7f7f7] p-5">
                  <div className="flex items-center gap-2 text-sm font-medium text-[#222222]">
                    <CheckCircle2 className="h-4 w-4 text-emerald-600" />
                    Identity
                  </div>
                  <p className="mt-3 text-sm leading-6 text-zinc-600">
                    {profile.host.identityVerified === true
                      ? "Identity verification is marked as complete."
                      : "Identity verification is not marked as complete yet."}
                  </p>
                </div>

                <div className="rounded-[16px] border border-[#ebebeb] bg-[#f7f7f7] p-5">
                  <div className="flex items-center gap-2 text-sm font-medium text-[#222222]">
                    <Globe className="h-4 w-4 text-[#ff385c]" />
                    Community
                  </div>
                  <p className="mt-3 text-sm leading-6 text-zinc-600">
                    {aboutText}
                  </p>
                </div>
              </div>
            </section>

            <section className="border-b border-[#ebebeb] pb-8">
              <SectionHeading
                eyebrow="Reviews"
                title="Guest feedback"
                subtitle="Written reviews and ratings from past stays."
              />

              {reviews.length > 0 ? (
                <div className="mt-5 grid grid-cols-1 gap-4 xl:grid-cols-2">
                  {reviews.map((review, index) => {
                    const safeReviewerAvatarUrl = toSafeImageUrl(
                      review.reviewerAvatarUrl,
                    );
                    return (
                      <article
                        key={
                          review.id ??
                          review.listingId ??
                          review.createdAt ??
                          review.comment ??
                          `review-${index}`
                        }
                        className="rounded-[16px] border border-[#ebebeb] bg-white p-5"
                      >
                        <div className="flex items-start gap-4">
                          {safeReviewerAvatarUrl ? (
                            <Image
                              src={safeReviewerAvatarUrl}
                              alt={review.reviewerName ?? "Reviewer"}
                              width={48}
                              height={48}
                              unoptimized
                              className="h-12 w-12 rounded-full object-cover"
                            />
                          ) : (
                            <div className="flex h-12 w-12 items-center justify-center rounded-full bg-[#222222] text-sm font-semibold text-white">
                              {initials(review.reviewerName)}
                            </div>
                          )}

                        <div className="min-w-0 flex-1">
                          <div className="flex flex-wrap items-center gap-2 text-sm">
                            <span className="font-medium text-[#222222]">
                              {review.reviewerName || "Guest"}
                            </span>
                            <span className="text-zinc-400">·</span>
                            <span className="text-zinc-500">
                              {formatDateLabel(review.createdAt)}
                            </span>
                          </div>

                          <div className="mt-2 flex items-center gap-1 rounded-full bg-[#f7f7f7] px-3 py-1 text-sm font-medium text-[#222222]">
                            {renderStars(review.rating)}
                            <span className="ml-1 text-zinc-500">
                              {ratingLabel(review.rating)}
                            </span>
                          </div>

                          <p className="mt-3 text-sm leading-6 text-zinc-700">
                            {review.comment ||
                              "This guest left a rating without written comments."}
                          </p>

                          {review.listingId ? (
                            <Link
                              href={listingHref(review.listingId)}
                              className="mt-3 inline-flex items-center gap-1 text-sm font-medium text-[#222222] underline underline-offset-4 transition hover:text-[#ff385c]"
                            >
                              {review.listingTitle || "View listing"}
                              <ChevronRight className="h-4 w-4" />
                            </Link>
                          ) : null}
                        </div>
                      </div>
                    </article>
                    );
                  })}
                </div>
              ) : (
                <div className="mt-5 rounded-[16px] border border-dashed border-[#dddddd] bg-[#f7f7f7] px-6 py-10 text-center">
                  <p className="text-base font-medium text-[#222222]">
                    No reviews yet
                  </p>
                  <p className="mt-2 text-sm leading-6 text-zinc-500">
                    Once ratings are available for this profile, they will
                    appear here.
                  </p>
                </div>
              )}

              {showReviewPagination ? (
                <nav
                  aria-label="Reviews pagination"
                  className="mt-6 flex items-center justify-between gap-4"
                >
                  {reviewPage > 0 ? (
                    <Link
                      href={buildProfilePageHref(id, reviewPage - 1, listingPage)}
                      className="inline-flex items-center gap-1 rounded-full border border-[#ebebeb] bg-white px-4 py-2 text-sm font-medium text-[#222222] transition hover:border-zinc-400"
                    >
                      <ChevronLeft className="h-4 w-4" />
                      Previous
                    </Link>
                  ) : (
                    <span className="inline-flex cursor-not-allowed items-center gap-1 rounded-full border border-[#ebebeb] bg-[#f7f7f7] px-4 py-2 text-sm font-medium text-zinc-400">
                      <ChevronLeft className="h-4 w-4" />
                      Previous
                    </span>
                  )}
                  <span className="text-sm text-zinc-500">
                    Page {reviewPage + 1} of {Math.max(1, reviewTotalPages)}
                  </span>
                  {reviewPage + 1 < reviewTotalPages ? (
                    <Link
                      href={buildProfilePageHref(id, reviewPage + 1, listingPage)}
                      className="inline-flex items-center gap-1 rounded-full border border-[#ebebeb] bg-white px-4 py-2 text-sm font-medium text-[#222222] transition hover:border-zinc-400"
                    >
                      Next
                      <ChevronRight className="h-4 w-4" />
                    </Link>
                  ) : (
                    <span className="inline-flex cursor-not-allowed items-center gap-1 rounded-full border border-[#ebebeb] bg-[#f7f7f7] px-4 py-2 text-sm font-medium text-zinc-400">
                      Next
                      <ChevronRight className="h-4 w-4" />
                    </span>
                  )}
                </nav>
              ) : null}
            </section>

            <section className="pb-2">
              <SectionHeading
                eyebrow="Listings"
                title="Places hosted by this user"
                subtitle="Active listings from the backend."
              />

              {listings.length > 0 ? (
                <div className="mt-5 grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
                  {listings.map((listing, index) => {
                    const safeThumbnailUrl = toSafeImageUrl(
                      listing.thumbnailUrl,
                    );
                    return (
                      <article
                        key={
                          listing.id ??
                          listing.title ??
                          listing.city ??
                          `listing-${index}`
                        }
                        className="overflow-hidden rounded-[16px] border border-[#ebebeb] bg-white"
                      >
                        <div className="aspect-[4/3] bg-[#f7f7f7]">
                          {safeThumbnailUrl ? (
                            <Image
                              src={safeThumbnailUrl}
                              alt={listing.title ?? "Listing"}
                              width={800}
                              height={600}
                              unoptimized
                              className="h-full w-full object-cover"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-[#ff385c]">
                              <Home className="h-8 w-8" />
                            </div>
                          )}
                        </div>

                      <div className="p-5">
                        <div className="flex items-start justify-between gap-4">
                          <div className="min-w-0">
                            <h3 className="truncate text-base font-semibold text-[#222222]">
                              {listing.title || "Untitled listing"}
                            </h3>
                            <p className="mt-1 text-sm text-zinc-500">
                              {listing.city || "Location not set"}
                            </p>
                          </div>

                          <div className="inline-flex items-center gap-1 rounded-full border border-[#ebebeb] px-3 py-1 text-xs font-medium text-[#222222]">
                            <Star className="h-3.5 w-3.5 fill-current text-[#ff385c]" />
                            {ratingLabel(parseRating(listing.avgRating))}
                          </div>
                        </div>

                        <p className="mt-4 line-clamp-2 text-sm leading-6 text-zinc-600">
                          {listing.shortFeatures ||
                            "Listing details will appear once the backend provides features and amenities."}
                        </p>

                        <div className="mt-4 flex items-center justify-between text-sm text-zinc-500">
                          <span>
                            {formatNumber(parseRating(listing.reviewCount))}{" "}
                            reviews
                          </span>
                          <Link
                            href={`/rooms/${listing.id}`}
                            className="inline-flex items-center gap-1 font-medium text-[#222222] underline-offset-4 transition hover:text-[#ff385c] hover:underline"
                          >
                            View listing
                            <ChevronRight className="h-4 w-4" />
                          </Link>
                        </div>
                      </div>
                    </article>
                    );
                  })}
                </div>
              ) : (
                <div className="mt-5 rounded-[16px] border border-dashed border-[#dddddd] bg-[#f7f7f7] px-6 py-10 text-center">
                  <p className="text-base font-medium text-[#222222]">
                    No listings yet
                  </p>
                  <p className="mt-2 text-sm leading-6 text-zinc-500">
                    This profile has no active listings published at the moment.
                  </p>
                </div>
              )}

              {showListingPagination ? (
                <nav
                  aria-label="Listings pagination"
                  className="mt-6 flex items-center justify-between gap-4"
                >
                  {listingPage > 0 ? (
                    <Link
                      href={buildProfilePageHref(id, reviewPage, listingPage - 1)}
                      className="inline-flex items-center gap-1 rounded-full border border-[#ebebeb] bg-white px-4 py-2 text-sm font-medium text-[#222222] transition hover:border-zinc-400"
                    >
                      <ChevronLeft className="h-4 w-4" />
                      Previous
                    </Link>
                  ) : (
                    <span className="inline-flex cursor-not-allowed items-center gap-1 rounded-full border border-[#ebebeb] bg-[#f7f7f7] px-4 py-2 text-sm font-medium text-zinc-400">
                      <ChevronLeft className="h-4 w-4" />
                      Previous
                    </span>
                  )}
                  <span className="text-sm text-zinc-500">
                    Page {listingPage + 1} of {Math.max(1, listingTotalPages)}
                  </span>
                  {listingPage + 1 < listingTotalPages ? (
                    <Link
                      href={buildProfilePageHref(id, reviewPage, listingPage + 1)}
                      className="inline-flex items-center gap-1 rounded-full border border-[#ebebeb] bg-white px-4 py-2 text-sm font-medium text-[#222222] transition hover:border-zinc-400"
                    >
                      Next
                      <ChevronRight className="h-4 w-4" />
                    </Link>
                  ) : (
                    <span className="inline-flex cursor-not-allowed items-center gap-1 rounded-full border border-[#ebebeb] bg-[#f7f7f7] px-4 py-2 text-sm font-medium text-zinc-400">
                      Next
                      <ChevronRight className="h-4 w-4" />
                    </span>
                  )}
                </nav>
              ) : null}
            </section>
          </div>
        </div>
      </div>
    );
  } catch {
    return notFound();
  }
}
