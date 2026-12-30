/** Big cities guests search by name; they are matched on the listing's place, not on its text. */
const CITY_DESTINATIONS = [
  "Da Nang",
  "Ho Chi Minh",
  "Hanoi",
  "Hue",
  "Hai Phong",
  "Can Tho",
  "Dalat",
];

/** "Hà Nội" and "Ha Noi" -> "hanoi": same folding as the listing search. */
export function foldPlaceName(value: string | null | undefined) {
  return (value ?? "")
    .toLowerCase()
    .normalize("NFD")
    .replace(/\p{M}+/gu, "")
    .replace(/đ/g, "d")
    .replace(/\s+/g, "");
}

const CITY_KEYS = new Set(CITY_DESTINATIONS.map(foldPlaceName));

/**
 * A free-text keyword also matches titles and descriptions ("cho thuê" contains "hue"), so a
 * known city must be sent as `city` instead.
 */
export function isCityDestination(value: string) {
  return CITY_KEYS.has(foldPlaceName(value));
}

/** True when the listing is located in the place, e.g. "TP. Hồ Chí Minh" for "Ho Chi Minh". */
export function isListingInPlace(
  listing: { city?: string | null; state?: string | null },
  place: string,
) {
  const key = foldPlaceName(place);
  if (!key) return false;
  return [listing.city, listing.state].some((value) =>
    foldPlaceName(value).includes(key),
  );
}

export type NearbyCoordinates = {
  latitude: string;
  longitude: string;
  radius: string;
};

export type SearchBarState = {
  where: string;
  locationKeyword: string;
  /** Set while the destination is "Nearby"; the word itself is never a search term. */
  nearby: NearbyCoordinates | null;
  checkIn: string;
  checkOut: string;
  guests: { adults: number; children: number; infants: number; pets: number };
};

export function buildSearchBarQuery(state: SearchBarState): URLSearchParams {
  const { nearby, guests } = state;
  const query = new URLSearchParams();
  const destination = state.where.trim();

  if (nearby) {
    query.set("latitude", nearby.latitude);
    query.set("longitude", nearby.longitude);
    query.set("radius", nearby.radius);
  } else if (destination) {
    query.set("q", destination);
  }
  if (state.locationKeyword) {
    query.set("locationKeyword", state.locationKeyword);
  }

  const stayGuests = guests.adults + guests.children;
  if (stayGuests > 1) query.set("guests", String(stayGuests));
  if (guests.adults > 1) query.set("adults", String(guests.adults));
  if (guests.children > 0) query.set("children", String(guests.children));
  if (guests.infants > 0) query.set("infants", String(guests.infants));
  if (guests.pets > 0) query.set("pets", String(guests.pets));

  if (state.checkIn && state.checkOut) {
    query.set("checkIn", state.checkIn);
    query.set("checkOut", state.checkOut);
  }
  return query;
}
