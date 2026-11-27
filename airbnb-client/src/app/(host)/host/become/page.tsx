"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useMemo, useState } from "react";
import { useDispatch, useSelector } from "react-redux";
import { createHostPayoutAccount } from "@/api/endpoints/host";
import { logoutThunk } from "@/features/auth/authSlice";
import { hasRealmRole } from "@/lib/jwt";
import type { AppDispatch, RootState } from "@/store";
import { extractApiErrorMessage } from "@/types/api.type";

const BANK_CODE_PATTERN = /^[A-Za-z0-9_-]{2,20}$/;
const ACCOUNT_NUMBER_PATTERN = /^\d{4,25}$/;

export default function BecomeHostPage() {
  const router = useRouter();
  const dispatch = useDispatch<AppDispatch>();
  const token = useSelector((state: RootState) => state.auth.token);
  const isHost = useMemo(() => !!token && hasRealmRole(token, "HOST"), [token]);
  const [loading, setLoading] = useState(false);
  const [signingOut, setSigningOut] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState(false);
  const [form, setForm] = useState({
    bankCode: "",
    bankName: "",
    accountNumber: "",
    accountHolderName: "",
  });

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    const bankCode = form.bankCode.trim().toUpperCase();
    const bankName = form.bankName.trim();
    const accountNumber = form.accountNumber.replace(/\s+/g, "");
    const accountHolderName = form.accountHolderName.trim();

    if (!bankCode || !bankName || !accountNumber || !accountHolderName) {
      setError("Vui lòng điền đầy đủ thông tin tài khoản nhận tiền.");
      return;
    }
    if (!BANK_CODE_PATTERN.test(bankCode)) {
      setError("Mã ngân hàng không hợp lệ (chỉ gồm chữ cái và số, 2-20 ký tự).");
      return;
    }
    if (!ACCOUNT_NUMBER_PATTERN.test(accountNumber)) {
      setError("Số tài khoản chỉ được chứa chữ số (4-25 chữ số).");
      return;
    }

    setLoading(true);
    setError(null);
    try {
      await createHostPayoutAccount(token, {
        bankCode,
        bankName,
        accountNumber,
        accountHolderName,
        isDefault: true,
      });
      setSuccess(true);
    } catch (err: unknown) {
      setError(
        extractApiErrorMessage(err, "Không thể lưu tài khoản nhận tiền."),
      );
    } finally {
      setLoading(false);
    }
  };

  const handleSignOutAndRelogin = async () => {
    setSigningOut(true);
    try {
      await dispatch(logoutThunk());
      router.push("/login");
    } finally {
      setSigningOut(false);
    }
  };

  if (isHost && !success) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Bạn đã là Host</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản của bạn đã có quyền HOST. Bạn có thể quản lý danh sách chỗ
          ở và đặt phòng ngay bây giờ.
        </p>
        <div className="mt-8 flex justify-center gap-3">
          <Link
            href="/host/listings"
            className="inline-flex rounded-full bg-rose-500 px-8 py-3 font-semibold text-white hover:bg-rose-600"
          >
            Quản lý chỗ ở
          </Link>
          <Link
            href="/host/reservations"
            className="inline-flex rounded-full border border-gray-300 px-8 py-3 font-semibold text-gray-800 hover:bg-gray-50"
          >
            Xem đặt phòng
          </Link>
        </div>
      </div>
    );
  }

  if (success) {
    return (
      <div className="mx-auto max-w-xl px-4 py-20 text-center">
        <h1 className="text-3xl font-bold">Đăng ký host thành công</h1>
        <p className="mt-4 text-gray-600">
          Tài khoản nhận tiền đã được lưu. Vui lòng đăng xuất và đăng nhập lại
          để token nhận role HOST mới.
        </p>
        <button
          type="button"
          onClick={() => void handleSignOutAndRelogin()}
          disabled={signingOut}
          className="mt-8 inline-flex rounded-full bg-rose-500 px-8 py-3 font-semibold text-white hover:bg-rose-600 disabled:opacity-60"
        >
          {signingOut ? "Đang đăng xuất..." : "Đăng xuất & đăng nhập lại"}
        </button>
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
      <form onSubmit={handleSubmit} className="mt-8 space-y-4">
        {[
          {
            key: "bankCode",
            placeholder: "Mã ngân hàng, ví dụ VCB",
            inputMode: "text" as const,
          },
          {
            key: "bankName",
            placeholder: "Tên ngân hàng",
            inputMode: "text" as const,
          },
          {
            key: "accountNumber",
            placeholder: "Số tài khoản",
            inputMode: "numeric" as const,
          },
          {
            key: "accountHolderName",
            placeholder: "Tên chủ tài khoản",
            inputMode: "text" as const,
          },
        ].map(({ key, placeholder, inputMode }) => (
          <input
            key={key}
            inputMode={inputMode}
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
          type="submit"
          disabled={
            loading || Object.values(form).some((value) => !value.trim())
          }
          className="w-full rounded-full bg-rose-500 px-8 py-3 font-semibold text-white disabled:opacity-60"
        >
          {loading ? "Đang lưu..." : "Lưu tài khoản và trở thành host"}
        </button>
      </form>
    </div>
  );
}
