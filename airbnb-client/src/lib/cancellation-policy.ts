export type CancellationPolicyCode = "FLEXIBLE" | "MODERATE" | "STRICT";

export interface CancellationPolicyDetail {
  code: CancellationPolicyCode;
  label: string;
  summary: string;
  rules: string[];
}

export const CANCELLATION_POLICY_DETAILS: Record<
  CancellationPolicyCode,
  CancellationPolicyDetail
> = {
  FLEXIBLE: {
    code: "FLEXIBLE",
    label: "Flexible",
    summary: "Best for guests who may need to change plans.",
    rules: [
      "At least 24 hours before check-in: 100% accommodation, cleaning fee, and service fee are refunded.",
      "Less than 24 hours before check-in: unused nights excluding the first night and cleaning fee are refunded; service fee is not refunded.",
    ],
  },
  MODERATE: {
    code: "MODERATE",
    label: "Moderate",
    summary: "Balanced protection for guests and hosts.",
    rules: [
      "At least 5 days before check-in: 100% accommodation, cleaning fee, and service fee are refunded.",
      "At least 24 hours and less than 5 days before check-in: 50% accommodation and 100% cleaning fee are refunded; service fee is not refunded.",
      "Less than 24 hours before check-in: cleaning fee only is refunded.",
    ],
  },
  STRICT: {
    code: "STRICT",
    label: "Strict",
    summary: "More protection for hosts when guests cancel late.",
    rules: [
      "At least 7 days before check-in: 50% accommodation and 100% cleaning fee are refunded; service fee is not refunded.",
      "Less than 7 days before check-in: cleaning fee only is refunded.",
    ],
  },
};

export const UNCONFIRMED_CANCELLATION_POLICY_TEXT =
  "Cancellation policy will be confirmed before you pay";

/** Returns null for missing/unknown codes — never guess a (generous) default. */
export function findCancellationPolicyDetail(
  code?: string | null,
): CancellationPolicyDetail | null {
  const normalized = code?.trim().toUpperCase();
  return normalized && Object.hasOwn(CANCELLATION_POLICY_DETAILS, normalized)
    ? CANCELLATION_POLICY_DETAILS[normalized as CancellationPolicyCode]
    : null;
}

export interface CancellationPolicyDisplay {
  code: CancellationPolicyCode | null;
  label: string;
  summary: string;
  rules: string[];
}

const UNCONFIRMED_CANCELLATION_POLICY: CancellationPolicyDisplay = {
  code: null,
  label: "Unconfirmed",
  summary: UNCONFIRMED_CANCELLATION_POLICY_TEXT,
  rules: [],
};

/**
 * Display-safe variant kept for existing callers: unknown/missing codes map to
 * a neutral "to be confirmed" entry instead of FLEXIBLE.
 */
export function getCancellationPolicyDetail(
  code?: string | null,
): CancellationPolicyDisplay {
  return findCancellationPolicyDetail(code) ?? UNCONFIRMED_CANCELLATION_POLICY;
}
