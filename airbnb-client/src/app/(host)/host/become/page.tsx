"use client";

import { useState } from "react";
import { useSelector } from "react-redux";
import { createHostPayoutAccount } from "@/api/endpoints/host";
import type { RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";

export default function BecomeHostPage() {
  const token = useSelector((state: RootState) => state.auth.token);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState(false);
  const [form, setForm] = useState({
    bankCode: "",
    bankName: "",
    accountNumber: "",
    accountHolderName: "",
  });

  const submit = async () => {
    setLoading(true);
    setError(null);
    try {
      await createHostPayoutAccount(token, { ...form, isDefault: true });
      setSuccess(true);
    } catch (err: unknown) {
      setError(
        extractApiErrorMessage(err, "Không thể lưu tài khoản nhận tiền."),
      );
    } finally {
      setLoading(false);
    }
  };

  if (success) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Đăng ký host thành công</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản nhận tiền đã được lưu. Vui lòng đăng nhập lại để token nhận
          role HOST mới.
        </p>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-xl px-4 py-16">
      <h1 className="text-3xl font-bold">Become a Host</h1>
      <p className="mt-3 text-gray-600">
        Nhập tài khoản ngân hàng để admin biết nơi chuyển tiền cho các booking
        đủ điều kiện.
      </p>
      <div className="mt-8 space-y-4">
        {[
          ["bankCode", "Mã ngân hàng, ví dụ VCB"],
          ["bankName", "Tên ngân hàng"],
          ["accountNumber", "Số tài khoản"],
          ["accountHolderName", "Tên chủ tài khoản"],
        ].map(([key, placeholder]) => (
          <input
            key={key}
            value={form[key as keyof typeof form]}
            onChange={(event) =>
              setForm((current) => ({ ...current, [key]: event.target.value }))
            }
            placeholder={placeholder}
            className="w-full rounded-xl border border-gray-300 px-4 py-3"
          />
        ))}
        {error && (
          <div className="rounded-lg bg-red-50 p-3 text-red-600">{error}</div>
        )}
        <button
          type="button"
          onClick={submit}
          disabled={
            loading || Object.values(form).some((value) => !value.trim())
          }
          className="w-full rounded-full bg-rose-500 px-8 py-3 font-semibold text-white disabled:opacity-60"
        >
          {loading ? "Đang lưu..." : "Lưu tài khoản và trở thành host"}
        </button>
      </div>
    </div>
  );
}
