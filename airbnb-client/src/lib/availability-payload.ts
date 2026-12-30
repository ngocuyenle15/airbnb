import type { AvailabilityPayload } from "@/api/endpoints/listing";

/**
 * Builds the body for saving one calendar day.
 *
 * An empty maximum means "no limit". The server ignores a missing maxNights (it keeps the stored
 * value), so removing a limit needs `clearMaxNights`. `maxNightsKnown` is false while the day has
 * not been loaded and the host has not touched the field: then the form cannot tell "no limit"
 * from "not loaded", so neither field is sent and the stored limit survives.
 */
export function buildAvailabilityPayload(
  form: AvailabilityPayload,
  maxNightsKnown: boolean,
): AvailabilityPayload {
  const payload: AvailabilityPayload = {
    date: form.date,
    isAvailable: form.isAvailable,
    minNights: form.minNights,
  };
  if (form.maxNights != null) payload.maxNights = form.maxNights;
  else if (maxNightsKnown) payload.clearMaxNights = true;
  return payload;
}
