"use client";

import { Check, Loader2, Sparkles } from "lucide-react";
import { useState } from "react";
import type { PriceSuggestionResponse } from "@/api/endpoints/listing";
import { formatPrice } from "@/contants";
import { extractApiErrorMessage } from "@/types/api.type";

interface SmartPriceSuggestionCardProps {
  currentPrice: number;
  onRequestSuggestion: () => Promise<PriceSuggestionResponse>;
  onApplyPrice: (price: number) => void;
  disabled?: boolean;
}

export default function SmartPriceSuggestionCard({
  currentPrice,
  onRequestSuggestion,
  onApplyPrice,
  disabled = false,
}: SmartPriceSuggestionCardProps) {
  const [loading, setLoading] = useState(false);
  const [suggestion, setSuggestion] = useState<PriceSuggestionResponse | null>(
    null,
  );
  const [error, setError] = useState("");

  const handleSuggest = async () => {
    if (loading || disabled) return;
    setLoading(true);
    setError("");
    try {
      const result = await onRequestSuggestion();
      setSuggestion(result);
    } catch (err: unknown) {
      setError(
        extractApiErrorMessage(
          err,
          "Hiện chưa thể gợi ý giá. Bạn vẫn có thể tự nhập giá bình thường.",
        ),
      );
    } finally {
      setLoading(false);
    }
  };

  const isApplied =
    suggestion !== null &&
    Math.round(currentPrice) === Math.round(suggestion.suggestedPrice);

  return (
    <div className="rounded-2xl border border-neutral-200 bg-neutral-50/80 p-5">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex items-start gap-3">
          <span className="mt-0.5 flex size-9 shrink-0 items-center justify-center rounded-full bg-neutral-950 text-white">
            <Sparkles className="size-4" />
          </span>
          <div>
            <p className="text-sm font-semibold text-neutral-950">
              Gợi ý giá thông minh
            </p>
            <p className="mt-0.5 text-sm text-neutral-600">
              Ước tính mức giá mỗi đêm dựa trên quy mô phòng, vị trí và tiện
              nghi của chỗ ở.
            </p>
          </div>
        </div>

        <button
          type="button"
          onClick={handleSuggest}
          disabled={loading || disabled}
          className="inline-flex h-10 shrink-0 items-center justify-center gap-2 rounded-full border border-neutral-950 bg-white px-4 text-sm font-semibold text-neutral-950 transition hover:bg-neutral-950 hover:text-white disabled:cursor-not-allowed disabled:opacity-50"
        >
          {loading ? (
            <>
              <Loader2 className="size-4 animate-spin" />
              Đang tính...
            </>
          ) : (
            <>
              <Sparkles className="size-4" />
              {suggestion ? "Gợi ý lại" : "Gợi ý giá"}
            </>
          )}
        </button>
      </div>

      {error ? (
        <p className="mt-4 rounded-xl border border-red-200 bg-red-50 px-3.5 py-2.5 text-sm text-red-700">
          {error}
        </p>
      ) : null}

      {suggestion ? (
        <div className="mt-4 flex flex-col gap-4 rounded-xl border border-neutral-200 bg-white p-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <p className="text-xs font-medium uppercase tracking-wide text-neutral-500">
              Giá đề xuất mỗi đêm
            </p>
            <p className="mt-1 text-2xl font-semibold text-neutral-950">
              {formatPrice(suggestion.suggestedPrice, suggestion.currency || "VND")}
            </p>
            <p className="mt-1 text-xs text-neutral-500">
              Khoảng tham khảo:{" "}
              <span className="font-medium text-neutral-700">
                {formatPrice(suggestion.minPrice, suggestion.currency || "VND")} –{" "}
                {formatPrice(suggestion.maxPrice, suggestion.currency || "VND")}
              </span>
              {typeof suggestion.mapePercent === "number"
                ? ` (±${suggestion.mapePercent.toFixed(0)}%)`
                : ""}
            </p>
            {suggestion.warnings && suggestion.warnings.length > 0 ? (
              <ul className="mt-2 space-y-1 text-xs text-amber-700">
                {suggestion.warnings.map((warning) => (
                  <li key={warning}>• {warning}</li>
                ))}
              </ul>
            ) : null}
          </div>

          <button
            type="button"
            onClick={() => onApplyPrice(suggestion.suggestedPrice)}
            disabled={isApplied}
            className={`inline-flex h-10 shrink-0 items-center justify-center gap-1.5 rounded-full px-4 text-sm font-semibold transition ${
              isApplied
                ? "bg-emerald-50 text-emerald-700 ring-1 ring-emerald-200"
                : "bg-neutral-950 text-white hover:bg-neutral-800"
            }`}
          >
            {isApplied ? (
              <>
                <Check className="size-4" />
                Đã áp dụng
              </>
            ) : (
              "Áp dụng giá này"
            )}
          </button>
        </div>
      ) : null}
    </div>
  );
}
