import Link from "next/link";
import {
  type ListingResponse,
  type ListingSearchFilterPayload,
  type RoomType,
  listingAPI,
  unwrapApiData,
} from "@/api/endpoints/listing";
import SearchListingCard from "@/components/search/SearchListingCard";
import SearchMap from "@/components/search/SearchMap";
import { formatPrice } from "@/contants";
import { todayInBookingTimeZone } from "@/lib/checkout-intent";
import { isCityDestination, isListingInPlace } from "@/lib/search-destination";
import { placeLabel } from "@/lib/labels";

interface SearchPageProps {
  searchParams: Promise<{
    q?: string;
    city?: string;
    state?: string;
    country?: string;
    guests?: string;
    minPrice?: string;
    maxPrice?: string;
    roomType?: string;
    bedrooms?: string;
    beds?: string;
    bathrooms?: string;
    amenities?: string;
    pets?: string;
    petsAllowed?: string;
    freeCancellation?: string;
    latitude?: string;
    longitude?: string;
    locationKeyword?: string;
    radius?: string;
    checkIn?: string;
    checkOut?: string;
    instantBook?: string;
    page?: string;
  }>;
}

type SearchQuery = Awaited<SearchPageProps["searchParams"]>;

const PAGE_SIZE = 12;
// POST /listings/search/filter returns a plain list capped at limit<=100, with no page/offset and
// no total count, so paging stays client-side over this window.
const SEARCH_FETCH_LIMIT = 100;
const ISO_DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/;
const ALLOWED_ROOM_TYPES = new Set<RoomType>([
  "ENTIRE_PLACE",
  "PRIVATE_ROOM",
  "SHARED_ROOM",
]);

const destinationAliases: Record<string, string> = {
  "da lat": "Dalat",
  dalat: "Dalat",
  "ha noi": "Hanoi",
  hanoi: "Hanoi",
};

function normalizeDestination(value: string) {
  const trimmed = value.trim();
  return destinationAliases[trimmed.toLowerCase()] ?? trimmed;
}

function getAmenities(query: SearchQuery) {
  return query.amenities
    ? query.amenities
        .split(",")
        .map((value) => value.trim())
        .filter(Boolean)
    : [];
}

function buildSearchHref(
  query: SearchQuery,
  updates: Record<string, string | number | boolean | undefined | null>,
) {
  const params = new URLSearchParams();

  Object.entries(query).forEach(([key, value]) => {
    if (value) params.set(key, value);
  });

  Object.entries(updates).forEach(([key, value]) => {
    if (value === undefined || value === null || value === "") {
      params.delete(key);
    } else {
      params.set(key, String(value));
    }
  });

  const queryString = params.toString();
  return `/search${queryString ? `?${queryString}` : ""}`;
}

function getPaginationItems(currentPage: number, pageCount: number) {
  const pages = new Set([
    1,
    pageCount,
    currentPage - 1,
    currentPage,
    currentPage + 1,
  ]);

  return Array.from(pages)
    .filter((page) => page >= 1 && page <= pageCount)
    .sort((a, b) => a - b);
}

function parseFiniteNumber(value?: string): number | undefined {
  if (!value) return undefined;
  const trimmed = value.trim();
  if (!trimmed) return undefined;
  const parsed = Number(trimmed);
  return Number.isFinite(parsed) ? parsed : undefined;
}

export default async function SearchPage({ searchParams }: SearchPageProps) {
  const query = await searchParams;
  const rawDestination = query.city ?? query.state ?? query.q ?? "";
  const destination = normalizeDestination(rawDestination);
  const state = query.state?.trim() || undefined;
  const city =
    query.city || (!state && isCityDestination(destination))
      ? destination || undefined
      : undefined;
  const petsAllowed =
    query.petsAllowed === "true" || (parseFiniteNumber(query.pets) ?? 0) > 0
      ? true
      : undefined;
  const country = query.country;
  const rawGuests = parseFiniteNumber(query.guests);
  const maxGuests =
    rawGuests !== undefined && rawGuests >= 1
      ? Math.floor(rawGuests)
      : undefined;
  const rawMinPrice = parseFiniteNumber(query.minPrice);
  const minPrice =
    rawMinPrice !== undefined && rawMinPrice >= 0 ? rawMinPrice : undefined;
  const rawMaxPrice = parseFiniteNumber(query.maxPrice);
  const maxPrice =
    rawMaxPrice !== undefined &&
    rawMaxPrice >= 0 &&
    (minPrice === undefined || rawMaxPrice >= minPrice)
      ? rawMaxPrice
      : undefined;
  const roomTypes = query.roomType
    ? query.roomType
        .split(",")
        .map((value) => value.trim())
        .filter((value): value is RoomType =>
          ALLOWED_ROOM_TYPES.has(value as RoomType),
        )
    : [];
  const rawBedrooms = parseFiniteNumber(query.bedrooms);
  const bedrooms =
    rawBedrooms !== undefined && rawBedrooms >= 0
      ? Math.floor(rawBedrooms)
      : undefined;
  const rawBeds = parseFiniteNumber(query.beds);
  const beds =
    rawBeds !== undefined && rawBeds >= 1 ? Math.floor(rawBeds) : undefined;
  const rawBathrooms = parseFiniteNumber(query.bathrooms);
  const bathrooms =
    rawBathrooms !== undefined && rawBathrooms >= 0.5
      ? rawBathrooms
      : undefined;
  const amenities = query.amenities ? getAmenities(query) : [];
  const instantBook = query.instantBook === "true" ? true : undefined;
  const requestedPage = Math.max(
    1,
    Math.floor(parseFiniteNumber(query.page) ?? 1),
  );
  const latitude = parseFiniteNumber(query.latitude);
  const longitude = parseFiniteNumber(query.longitude);
  const radius = parseFiniteNumber(query.radius) ?? 25;
  const hasNearbySearch =
    Number.isFinite(latitude) && Number.isFinite(longitude);
  const today = todayInBookingTimeZone();
  const rawCheckIn = query.checkIn?.trim();
  const rawCheckOut = query.checkOut?.trim();
  const hasDateRange = Boolean(
    rawCheckIn &&
      rawCheckOut &&
      ISO_DATE_PATTERN.test(rawCheckIn) &&
      ISO_DATE_PATTERN.test(rawCheckOut) &&
      rawCheckIn >= today &&
      rawCheckOut > rawCheckIn,
  );
  const checkIn = hasDateRange ? rawCheckIn : undefined;
  const checkOut = hasDateRange ? rawCheckOut : undefined;

  let listings: ListingResponse[] = [];
  let errorMessage = "";

  try {
    const filters: ListingSearchFilterPayload & { petsAllowed?: boolean } = {
      city,
      state,
      keyword: city || state ? undefined : destination || undefined,
      country,
      guests: maxGuests,
      minPrice,
      maxPrice,
      minBedrooms: bedrooms,
      minBeds: beds,
      minBathrooms: bathrooms,
      roomTypes: roomTypes.length ? roomTypes : undefined,
      instantBook,
      amenityNames: amenities.length ? amenities : undefined,
      latitude: hasNearbySearch ? latitude : undefined,
      longitude: hasNearbySearch ? longitude : undefined,
      radiusKm: hasNearbySearch ? Math.max(0.1, radius) : undefined,
      checkIn,
      checkOut,
      petsAllowed,
      limit: SEARCH_FETCH_LIMIT,
    };
    // `city` is an exact match on a value hosts type freely ("TP. Hồ Chí Minh", "Ho Chi Minh
    // City"), so also look the name up as a keyword and keep only the listings located there.
    const [response, variants] = await Promise.all([
      listingAPI.searchListingsWithFilters(filters),
      city
        ? listingAPI
            .searchListingsWithFilters({
              ...filters,
              city: undefined,
              keyword: city,
            })
            .catch(() => null)
        : null,
    ]);
    const raw = unwrapApiData(response.data);
    let loaded = Array.isArray(raw) ? raw : [];
    if (city && variants) {
      const rawVariants = unwrapApiData(variants.data);
      const knownIds = new Set(loaded.map((item) => item.listingId));
      loaded = loaded.concat(
        (Array.isArray(rawVariants) ? rawVariants : []).filter(
          (item) =>
            !knownIds.has(item.listingId) && isListingInPlace(item, city),
        ),
      );
    }
    if (query.freeCancellation === "true") {
      loaded = loaded.filter((item) => {
        const code = (item.cancellationPolicyCode ?? "").toUpperCase();
        return code === "FLEXIBLE" || code === "MODERATE";
      });
    }
    listings = loaded;
  } catch {
    errorMessage = "Không thể tải kết quả tìm kiếm.";
  }

  const pageCount = Math.max(1, Math.ceil(listings.length / PAGE_SIZE));
  const currentPage = Math.min(
    Math.max(Number.isFinite(requestedPage) ? requestedPage : 1, 1),
    pageCount,
  );
  const pageStart = (currentPage - 1) * PAGE_SIZE;
  const paginatedListings = listings.slice(pageStart, pageStart + PAGE_SIZE);
  const paginationItems = getPaginationItems(currentPage, pageCount);
  const resultLabel = destination
    ? `Chỗ ở tại ${placeLabel(destination)}`
    : hasNearbySearch
      ? "Chỗ ở gần bạn"
      : "Chỗ ở";
  // Filter prices are entered in VND (see search-header price slider).
  const hasMinPrice = Number.isFinite(minPrice);
  const hasMaxPrice = Number.isFinite(maxPrice);
  const priceLabel =
    hasMinPrice && hasMaxPrice
      ? `${formatPrice(minPrice as number, "VND")} - ${formatPrice(maxPrice as number, "VND")}`
      : hasMinPrice
        ? `Từ ${formatPrice(minPrice as number, "VND")}`
        : hasMaxPrice
          ? `Tối đa ${formatPrice(maxPrice as number, "VND")}`
          : "Mọi mức giá";
  const resultsTruncated = listings.length >= SEARCH_FETCH_LIMIT;
  const mapDestination = hasNearbySearch
    ? "Nearby"
    : (query.locationKeyword ?? destination);

  return (
    <div className="min-h-screen bg-white pt-41">
      <div className="mx-auto grid w-full max-w-440 gap-10 px-4 py-6 sm:px-8 lg:grid-cols-[minmax(0,1fr)_minmax(360px,46vw)] xl:px-10">
        {/* Left: Listings */}
        <section>
          {/* Result meta */}
          <div className="mb-5">
            <p className="text-sm text-neutral-500">
              {resultsTruncated ? `${SEARCH_FETCH_LIMIT}+` : listings.length}{" "}
              chỗ ở
              {pageCount > 1 ? ` · Trang ${currentPage} trên ${pageCount}` : ""}{" "}
              ·{" "}
              <span className="font-medium text-neutral-700">{priceLabel}</span>
              {maxGuests ? ` · ${maxGuests} khách` : ""}
              {hasDateRange ? ` · ${checkIn} - ${checkOut}` : ""}
            </p>
            <h1 className="mt-1 text-2xl font-semibold tracking-tight text-neutral-950 md:text-[1.65rem]">
              {resultLabel}
            </h1>
          </div>

          {errorMessage ? (
            <div className="rounded-2xl border border-red-100 bg-red-50 p-6 text-sm text-red-600">
              {errorMessage}
            </div>
          ) : listings.length === 0 ? (
            <div className="rounded-2xl border border-neutral-200 bg-neutral-50 p-10 text-center text-neutral-500">
              <p className="text-base font-medium">
                Không có chỗ ở nào khớp với tìm kiếm của bạn.
              </p>
              <p className="mt-1 text-sm">
                Hãy thử thay đổi bộ lọc hoặc điểm đến.
              </p>
            </div>
          ) : (
            <>
              <div className="grid grid-cols-1 gap-x-5 gap-y-8 sm:grid-cols-2 3xl:grid-cols-3">
                {paginatedListings.map((listing) => (
                  <SearchListingCard
                    key={listing.listingId}
                    listing={listing}
                  />
                ))}
              </div>

              {pageCount > 1 ? (
                <nav
                  aria-label="Phân trang kết quả tìm kiếm"
                  className="mt-10 flex items-center justify-center gap-2"
                >
                  {currentPage === 1 ? (
                    <span
                      aria-disabled="true"
                      className="inline-flex h-10 cursor-not-allowed items-center rounded-full border border-neutral-200 px-4 text-sm font-semibold text-neutral-300"
                    >
                      Trước
                    </span>
                  ) : (
                    <Link
                      href={buildSearchHref(query, {
                        page: currentPage > 2 ? currentPage - 1 : null,
                      })}
                      className="inline-flex h-10 items-center rounded-full border border-neutral-300 px-4 text-sm font-semibold text-neutral-800 transition hover:border-neutral-950"
                    >
                      Trước
                    </Link>
                  )}

                  {paginationItems.map((pageNumber, index) => {
                    const previousPage = paginationItems[index - 1];
                    const showGap =
                      previousPage !== undefined &&
                      pageNumber - previousPage > 1;

                    return (
                      <span
                        key={pageNumber}
                        className="inline-flex items-center gap-2"
                      >
                        {showGap ? (
                          <span className="px-1 text-sm text-neutral-400">
                            ...
                          </span>
                        ) : null}
                        <Link
                          href={buildSearchHref(query, {
                            page: pageNumber === 1 ? null : pageNumber,
                          })}
                          aria-current={
                            pageNumber === currentPage ? "page" : undefined
                          }
                          className={`inline-flex size-10 items-center justify-center rounded-full border text-sm font-semibold transition ${
                            pageNumber === currentPage
                              ? "border-neutral-950 bg-neutral-950 text-white"
                              : "border-neutral-300 text-neutral-800 hover:border-neutral-950"
                          }`}
                        >
                          {pageNumber}
                        </Link>
                      </span>
                    );
                  })}

                  {currentPage === pageCount ? (
                    <span
                      aria-disabled="true"
                      className="inline-flex h-10 cursor-not-allowed items-center rounded-full border border-neutral-200 px-4 text-sm font-semibold text-neutral-300"
                    >
                      Tiếp
                    </span>
                  ) : (
                    <Link
                      href={buildSearchHref(query, {
                        page: currentPage + 1,
                      })}
                      className="inline-flex h-10 items-center rounded-full border border-neutral-300 px-4 text-sm font-semibold text-neutral-800 transition hover:border-neutral-950"
                    >
                      Tiếp
                    </Link>
                  )}
                </nav>
              ) : null}
            </>
          )}
        </section>

        {/* Right: Map */}
        <aside className="hidden lg:block">
          <div className="sticky top-45 h-[calc(100vh-204px)] overflow-hidden rounded-2xl border border-neutral-200 shadow-sm">
            <SearchMap
              destination={mapDestination}
              listings={paginatedListings}
            />
          </div>
        </aside>
      </div>
    </div>
  );
}
