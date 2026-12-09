export interface CurrencyTotal {
  currency: string;
  amount: number;
}

/**
 * Sums amounts per currency. Payouts can be in different currencies, so a single grand total
 * (formatted with whichever currency came first) would be wrong.
 */
export function sumByCurrency(
  items: Array<{ amount?: number | null; currency?: string | null }>,
  fallbackCurrency = "USD",
): CurrencyTotal[] {
  const totals = new Map<string, number>();
  for (const item of items) {
    const currency = item.currency?.trim().toUpperCase() || fallbackCurrency;
    const amount = Number(item.amount ?? 0);
    totals.set(
      currency,
      (totals.get(currency) ?? 0) + (Number.isFinite(amount) ? amount : 0),
    );
  }
  return Array.from(totals, ([currency, amount]) => ({
    currency,
    amount,
  })).sort((left, right) => left.currency.localeCompare(right.currency));
}

/**
 * Fetches pages (0-based) until every id in `neededIds` has been seen, the server runs out of
 * pages, or `maxPages` pages have been requested.
 */
export async function fetchPagesUntilCovered<T>(
  fetchPage: (page: number) => Promise<{ content: T[]; totalPages: number }>,
  getId: (item: T) => string,
  neededIds: Iterable<string>,
  maxPages = 10,
  signal?: AbortSignal,
): Promise<T[]> {
  const missing = new Set(neededIds);
  const collected: T[] = [];
  let page = 0;
  let totalPages = 1;

  while (
    !signal?.aborted &&
    missing.size > 0 &&
    page < totalPages &&
    page < maxPages
  ) {
    const result = await fetchPage(page);
    if (signal?.aborted) break;
    collected.push(...result.content);
    for (const item of result.content) missing.delete(getId(item));
    totalPages = result.totalPages;
    if (result.content.length === 0) break;
    page += 1;
  }

  return collected;
}
