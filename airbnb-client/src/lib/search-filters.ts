/**
 * URL <-> state mapping for the search "Filters" dialog.
 *
 * The dialog only owns a subset of the /search query params. Everything else (destination, dates,
 * guests, instantBook, amenities picked via quick chips that the dialog has no toggle for, ...) must
 * survive an Apply untouched.
 */

export const FILTER_PRICE_MIN = 0;
export const FILTER_PRICE_MAX = 50_000_000;
export const FILTER_PRICE_STEP = 100_000;
export const FILTER_COUNT_MAX = 8;

export type PlaceType = "room" | "entire";

export type SearchFilterState = {
  recommended: string[];
  placeTypes: PlaceType[];
  priceMin: number;
  priceMax: number;
  bedrooms: number | null;
  beds: number | null;
  bathrooms: number | null;
  amenities: string[];
};

/** Dialog amenity toggle id -> amenity name sent in the `amenities` param. */
export const DIALOG_AMENITY_LABELS: Record<string, string> = {
  ac: "Air conditioning",
  wifi: "Wifi",
  tv: "TV",
  pool: "Pool",
  kitchen: "Kitchen",
  beachfront: "Beachfront",
};

/** "Recommended" tiles that are really amenities. */
export const RECOMMENDED_AMENITY_LABELS: Record<string, string> = {
  washer: "Washing machine",
  parking: "Free parking",
};

/** "Recommended" tiles backed by a boolean query param. */
const RECOMMENDED_FLAG_PARAMS: Record<string, string> = {
  pets: "petsAllowed",
  free_cancel: "freeCancellation",
};

const PLACE_TYPE_TO_ROOM_TYPE: Record<PlaceType, string> = {
  room: "PRIVATE_ROOM",
  entire: "ENTIRE_PLACE",
};

export const EMPTY_SEARCH_FILTERS: SearchFilterState = {
  recommended: [],
  placeTypes: [],
  priceMin: FILTER_PRICE_MIN,
  priceMax: FILTER_PRICE_MAX,
  bedrooms: null,
  beds: null,
  bathrooms: null,
  amenities: [],
};

function splitList(value: string | null) {
  return value
    ? value
        .split(",")
        .map((item) => item.trim())
        .filter(Boolean)
    : [];
}

function findKeyByLabel(map: Record<string, string>, label: string) {
  const lower = label.toLowerCase();
  return Object.keys(map).find((key) => map[key].toLowerCase() === lower);
}

function parseCount(value: string | null): number | null {
  if (!value) return null;
  const n = Math.floor(Number(value));
  if (!Number.isFinite(n) || n < 1) return null;
  return Math.min(n, FILTER_COUNT_MAX);
}

function parsePrice(value: string | null): number | null {
  if (!value) return null;
  const n = Number(value);
  return Number.isFinite(n) ? n : null;
}

function clamp(value: number, min: number, max: number) {
  return Math.min(Math.max(value, min), max);
}

/** Builds the dialog state from the current URL so reopening shows the active filters. */
export function parseSearchFilters(params: URLSearchParams): SearchFilterState {
  const roomTypes = splitList(params.get("roomType"));
  const placeTypes = (
    Object.keys(PLACE_TYPE_TO_ROOM_TYPE) as PlaceType[]
  ).filter((type) => roomTypes.includes(PLACE_TYPE_TO_ROOM_TYPE[type]));

  const recommended: string[] = [];
  const amenities: string[] = [];
  for (const name of splitList(params.get("amenities"))) {
    const dialogId = findKeyByLabel(DIALOG_AMENITY_LABELS, name);
    if (dialogId && !amenities.includes(dialogId)) amenities.push(dialogId);
    const recommendedId = findKeyByLabel(RECOMMENDED_AMENITY_LABELS, name);
    if (recommendedId && !recommended.includes(recommendedId)) {
      recommended.push(recommendedId);
    }
  }
  for (const [id, param] of Object.entries(RECOMMENDED_FLAG_PARAMS)) {
    if (params.get(param) === "true") recommended.push(id);
  }

  const rawMin = parsePrice(params.get("minPrice"));
  const rawMax = parsePrice(params.get("maxPrice"));
  let priceMin = clamp(
    rawMin ?? FILTER_PRICE_MIN,
    FILTER_PRICE_MIN,
    FILTER_PRICE_MAX,
  );
  let priceMax = clamp(
    rawMax ?? FILTER_PRICE_MAX,
    FILTER_PRICE_MIN,
    FILTER_PRICE_MAX,
  );
  if (priceMax - priceMin < FILTER_PRICE_STEP) {
    priceMin = FILTER_PRICE_MIN;
    priceMax = FILTER_PRICE_MAX;
  }

  return {
    recommended,
    placeTypes,
    priceMin,
    priceMax,
    bedrooms: parseCount(params.get("bedrooms")),
    beds: parseCount(params.get("beds")),
    bathrooms: parseCount(params.get("bathrooms")),
    amenities,
  };
}

function setOrDelete(
  params: URLSearchParams,
  key: string,
  value: string | null,
) {
  if (value) params.set(key, value);
  else params.delete(key);
}

/**
 * Returns a new URLSearchParams with the dialog-owned params replaced by `filters` and every other
 * param preserved. `page` is dropped when the filters actually change the query.
 */
export function applySearchFilters(
  current: URLSearchParams,
  filters: SearchFilterState,
): URLSearchParams {
  const next = new URLSearchParams(current);

  // roomType: keep values the dialog cannot represent (e.g. SHARED_ROOM).
  const managedRoomTypes = Object.values(PLACE_TYPE_TO_ROOM_TYPE);
  const roomTypes = [
    ...splitList(current.get("roomType")).filter(
      (value) => !managedRoomTypes.includes(value),
    ),
    ...filters.placeTypes.map((type) => PLACE_TYPE_TO_ROOM_TYPE[type]),
  ];
  setOrDelete(
    next,
    "roomType",
    roomTypes.length ? Array.from(new Set(roomTypes)).join(",") : null,
  );

  setOrDelete(
    next,
    "bedrooms",
    filters.bedrooms !== null ? String(filters.bedrooms) : null,
  );
  setOrDelete(
    next,
    "beds",
    filters.beds !== null ? String(filters.beds) : null,
  );
  setOrDelete(
    next,
    "bathrooms",
    filters.bathrooms !== null ? String(filters.bathrooms) : null,
  );

  // The slider ends are open bounds: at the ends they mean "no limit", not 0 / 50,000,000.
  setOrDelete(
    next,
    "minPrice",
    filters.priceMin > FILTER_PRICE_MIN ? String(filters.priceMin) : null,
  );
  setOrDelete(
    next,
    "maxPrice",
    filters.priceMax < FILTER_PRICE_MAX ? String(filters.priceMax) : null,
  );

  for (const [id, param] of Object.entries(RECOMMENDED_FLAG_PARAMS)) {
    setOrDelete(next, param, filters.recommended.includes(id) ? "true" : null);
  }

  // amenities: the dialog only owns the names it has toggles for; others (Gym, Iron, ...) stay.
  const managedNames = new Set(
    [
      ...Object.values(DIALOG_AMENITY_LABELS),
      ...Object.values(RECOMMENDED_AMENITY_LABELS),
    ].map((name) => name.toLowerCase()),
  );
  const selectedNames = [
    ...filters.amenities.map((id) => DIALOG_AMENITY_LABELS[id]),
    ...filters.recommended.map((id) => RECOMMENDED_AMENITY_LABELS[id]),
  ].filter((name): name is string => Boolean(name));
  const amenityNames: string[] = [];
  for (const name of [
    ...splitList(current.get("amenities")).filter(
      (name) => !managedNames.has(name.toLowerCase()),
    ),
    ...selectedNames,
  ]) {
    if (
      !amenityNames.some(
        (existing) => existing.toLowerCase() === name.toLowerCase(),
      )
    ) {
      amenityNames.push(name);
    }
  }
  setOrDelete(
    next,
    "amenities",
    amenityNames.length ? amenityNames.join(",") : null,
  );

  if (!sameQueryIgnoringPage(current, next)) next.delete("page");
  return next;
}

function sameQueryIgnoringPage(a: URLSearchParams, b: URLSearchParams) {
  const normalize = (params: URLSearchParams) => {
    const copy = new URLSearchParams(params);
    copy.delete("page");
    copy.sort();
    return copy.toString();
  };
  return normalize(a) === normalize(b);
}
