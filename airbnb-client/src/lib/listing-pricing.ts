import type { ListingPricingPayload } from "@/api/endpoints/listing";

export type PricingPayloadResult =
  | { ok: true; payload: ListingPricingPayload }
  | { ok: false; error: string };

const isBlank = (value: number | null | undefined) =>
  value === undefined || value === null || Number.isNaN(value);

/**
 * Builds the host-editable pricing payload and validates it against the constraints of the
 * backend ListingPricingRequest, so the host gets a clear message instead of a 400.
 *
 * weekendPrice: empty or 0 is sent as 0, which the server reads as "no weekend price".
 */
export function buildPricingPayload(
  pricing: ListingPricingPayload,
): PricingPayloadResult {
  const basePrice = Number(pricing.basePrice);
  if (!Number.isFinite(basePrice) || basePrice <= 0) {
    return { ok: false, error: "Giá mỗi đêm phải lớn hơn 0." };
  }

  const currency = (pricing.currency ?? "").trim().toUpperCase();
  if (currency.length !== 3) {
    return { ok: false, error: "Loại tiền tệ phải là mã gồm 3 chữ cái." };
  }

  const cleaningFee = isBlank(pricing.cleaningFee)
    ? undefined
    : Number(pricing.cleaningFee);
  if (
    cleaningFee !== undefined &&
    (!Number.isFinite(cleaningFee) || cleaningFee < 0)
  ) {
    return { ok: false, error: "Phí dọn dẹp không được âm." };
  }

  // Empty means "no weekend price" and is sent as 0: the server treats <= 0 as unset, and an
  // omitted field would be ignored by its partial update, so a stored weekend price could never
  // be cleared.
  const weekendPrice = isBlank(pricing.weekendPrice)
    ? 0
    : Number(pricing.weekendPrice);
  if (!Number.isFinite(weekendPrice) || weekendPrice < 0) {
    return {
      ok: false,
      error: "Giá cuối tuần không được âm. Để trống nếu không áp dụng.",
    };
  }

  const discounts = [
    ["weeklyDiscount", "Giảm giá theo tuần"],
    ["monthlyDiscount", "Giảm giá theo tháng"],
  ] as const;
  const discountValues: Partial<Record<(typeof discounts)[number][0], number>> =
    {};
  for (const [field, label] of discounts) {
    const value = pricing[field];
    if (isBlank(value)) continue;
    if (Number(value) < 0 || Number(value) > 100) {
      return { ok: false, error: `${label} phải từ 0 đến 100%.` };
    }
    discountValues[field] = Number(value);
  }

  return {
    ok: true,
    payload: {
      basePrice,
      currency,
      cleaningFee,
      weekendPrice,
      ...discountValues,
    },
  };
}
