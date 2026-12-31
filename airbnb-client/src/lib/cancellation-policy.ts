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
    label: "Linh hoạt",
    summary: "Phù hợp với khách có thể cần thay đổi kế hoạch.",
    rules: [
      "Trước giờ nhận phòng ít nhất 24 giờ: hoàn 100% tiền phòng, phí dọn dẹp và phí dịch vụ.",
      "Trước giờ nhận phòng dưới 24 giờ: hoàn tiền các đêm chưa sử dụng (trừ đêm đầu tiên) và phí dọn dẹp; không hoàn phí dịch vụ.",
    ],
  },
  MODERATE: {
    code: "MODERATE",
    label: "Trung bình",
    summary: "Cân bằng quyền lợi giữa khách và chủ nhà.",
    rules: [
      "Trước giờ nhận phòng ít nhất 5 ngày: hoàn 100% tiền phòng, phí dọn dẹp và phí dịch vụ.",
      "Trước giờ nhận phòng từ 24 giờ đến dưới 5 ngày: hoàn 50% tiền phòng và 100% phí dọn dẹp; không hoàn phí dịch vụ.",
      "Trước giờ nhận phòng dưới 24 giờ: chỉ hoàn phí dọn dẹp.",
    ],
  },
  STRICT: {
    code: "STRICT",
    label: "Nghiêm ngặt",
    summary: "Bảo vệ chủ nhà nhiều hơn khi khách hủy muộn.",
    rules: [
      "Trước giờ nhận phòng ít nhất 7 ngày: hoàn 50% tiền phòng và 100% phí dọn dẹp; không hoàn phí dịch vụ.",
      "Trước giờ nhận phòng dưới 7 ngày: chỉ hoàn phí dọn dẹp.",
    ],
  },
};

export const UNCONFIRMED_CANCELLATION_POLICY_TEXT =
  "Chính sách hủy sẽ được xác nhận trước khi bạn thanh toán";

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
  label: "Chưa xác nhận",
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
