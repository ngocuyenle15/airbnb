"use client";

import { Eye, EyeClosed } from "lucide-react";
import Link from "next/link";
import { useEffect, useState } from "react";
import { useForm } from "react-hook-form";
import { useDispatch, useSelector } from "react-redux";

import {
  selectAuthError,
  selectAuthLoading,
} from "@/features/auth/authSelectors";
import { clearAuthMessages, registerThunk } from "@/features/auth/authSlice";
import { safeNextPath } from "@/lib/route-access";
import type { AppDispatch } from "@/store";

export type RegisterFormData = {
  firstName: string;
  lastName: string;
  dateOfBirth: string;
  username: string;
  email: string;
  password: string;
};

type RegisterFormProps = {
  mode?: "modal" | "page";
  onSuccess?: (data: RegisterFormData) => void;
  onSwitchToLogin?: () => void;
};

export function RegisterForm({
  mode = "modal",
  onSuccess,
  onSwitchToLogin,
}: RegisterFormProps) {
  const dispatch = useDispatch<AppDispatch>();
  const loading = useSelector(selectAuthLoading);
  const error = useSelector(selectAuthError);

  const [showPassword, setShowPassword] = useState(false);
  const [hasSubmitted, setHasSubmitted] = useState(false);
  const [nextPath, setNextPath] = useState<string | null>(null);

  useEffect(() => {
    if (mode !== "page") return;
    setNextPath(
      safeNextPath(new URLSearchParams(window.location.search).get("next")),
    );
  }, [mode]);

  const loginHref = nextPath
    ? `/login?next=${encodeURIComponent(nextPath)}`
    : "/login";

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
    reset,
  } = useForm<RegisterFormData>();

  useEffect(() => {
    dispatch(clearAuthMessages());
  }, [dispatch]);

  const onSubmit = async (data: RegisterFormData) => {
    setHasSubmitted(true);

    try {
      const result = await dispatch(registerThunk(data));

      if (registerThunk.fulfilled.match(result)) {
        reset();
        onSuccess?.(data);
      }
    } catch (err) {
      console.error("Registration error:", err);
    }
  };

  const isBusy = isSubmitting || loading;
  const submitError = hasSubmitted ? error : null;

  return (
    <div className="mx-auto w-full">
      <div className="mb-5 text-center">
        <h2 className="text-2xl font-semibold tracking-normal text-[#222222] sm:text-3xl">
          Chào mừng bạn đến với AIRSTAY
        </h2>
        <p className="mt-1.5 text-sm leading-5 text-[#6a6a6a]">
          Tạo tài khoản để đặt những chỗ ở và trải nghiệm độc đáo.
        </p>
      </div>

      <form onSubmit={handleSubmit(onSubmit)} className="space-y-3">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <div>
            <input
              type="text"
              placeholder="Tên"
              {...register("firstName", {
                required: "Vui lòng nhập tên",
              })}
              className="h-12 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
            />
            {errors.firstName && (
              <p className="mt-1 text-sm text-red-500">
                {errors.firstName.message}
              </p>
            )}
          </div>

          <div>
            <input
              type="text"
              placeholder="Họ"
              {...register("lastName", {
                required: "Vui lòng nhập họ",
              })}
              className="h-12 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
            />
            {errors.lastName && (
              <p className="mt-1 text-sm text-red-500">
                {errors.lastName.message}
              </p>
            )}
          </div>
        </div>

        <div>
          <label htmlFor="dateOfBirth" className="ml-1 text-xs text-[#717171]">
            Ngày sinh
          </label>
          <input
            id="dateOfBirth"
            type="date"
            {...register("dateOfBirth", {
              required: "Vui lòng nhập ngày sinh",
              validate: (value) => {
                if (!value) return "Vui lòng nhập ngày sinh";
                const dob = new Date(value);
                if (Number.isNaN(dob.getTime()))
                  return "Ngày sinh không hợp lệ";
                const today = new Date();
                let age = today.getFullYear() - dob.getFullYear();
                const m = today.getMonth() - dob.getMonth();
                if (m < 0 || (m === 0 && today.getDate() < dob.getDate())) {
                  age--;
                }
                if (age < 18) return "Bạn phải từ 18 tuổi trở lên";
                if (age > 120) return "Vui lòng nhập ngày sinh hợp lệ";
                return true;
              },
            })}
            className="mt-1 h-12 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
          />
          {errors.dateOfBirth && (
            <p className="mt-1 text-sm text-red-500">
              {errors.dateOfBirth.message}
            </p>
          )}
        </div>

        <div>
          <input
            type="text"
            placeholder="Tên đăng nhập"
            {...register("username", {
              required: "Vui lòng nhập tên đăng nhập",
              minLength: {
                value: 4,
                message: "Tên đăng nhập phải có ít nhất 4 ký tự",
              },
              maxLength: {
                value: 50,
                message: "Tên đăng nhập không được quá 50 ký tự",
              },
            })}
            className="h-12 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
          />
          {errors.username && (
            <p className="mt-1 text-sm text-red-500">
              {errors.username.message}
            </p>
          )}
        </div>

        <div>
          <input
            type="email"
            placeholder="Email"
            {...register("email", {
              required: "Vui lòng nhập email",
              pattern: {
                value: /\S+@\S+\.\S+/,
                message: "Email không đúng định dạng",
              },
            })}
            className="h-12 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
          />
          {errors.email && (
            <p className="mt-1 text-sm text-red-500">{errors.email.message}</p>
          )}
        </div>

        <div>
          <div className="relative">
            <input
              type={showPassword ? "text" : "password"}
              placeholder="Mật khẩu"
              {...register("password", {
                required: "Vui lòng nhập mật khẩu",
                minLength: {
                  value: 8,
                  message: "Tối thiểu 8 ký tự",
                },
                maxLength: {
                  value: 128,
                  message: "Tối đa 128 ký tự",
                },
              })}
              className="h-12 w-full rounded-xl border border-[#b0b0b0] px-4 pr-12 text-[15px] text-[#222222] transition placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
            />
            <button
              type="button"
              onClick={() => setShowPassword((current) => !current)}
              className="absolute right-3 top-3.5 cursor-pointer text-[#717171] transition-colors hover:text-[#222222]"
              aria-label={showPassword ? "Ẩn mật khẩu" : "Hiện mật khẩu"}
            >
              {showPassword ? <Eye size={20} /> : <EyeClosed size={20} />}
            </button>
          </div>

          {errors.password && (
            <p className="mt-1 text-sm text-red-500">
              {errors.password.message}
            </p>
          )}
        </div>

        {submitError && (
          <p className="text-sm font-medium text-red-500">{submitError}</p>
        )}

        <button
          type="submit"
          disabled={isBusy}
          className="h-12 w-full cursor-pointer rounded-xl bg-[#ff385c] font-semibold text-white transition hover:bg-[#e31c5f] disabled:cursor-not-allowed disabled:bg-[#dddddd] disabled:text-[#717171]"
        >
          {isBusy ? "Đang tạo tài khoản..." : "Tiếp tục"}
        </button>
      </form>

      <div className="my-5 flex items-center">
        <div className="flex-1 border-t border-[#dddddd]" />
        <span className="px-4 text-sm text-[#717171]">hoặc</span>
        <div className="flex-1 border-t border-[#dddddd]" />
      </div>

      <p className="text-center text-sm text-[#717171]">
        Đã có tài khoản?{" "}
        {mode === "modal" ? (
          <button
            type="button"
            className="cursor-pointer font-semibold text-[#222222] hover:underline"
            onClick={onSwitchToLogin}
          >
            Đăng nhập
          </button>
        ) : (
          <Link
            href={loginHref}
            className="font-semibold text-[#222222] hover:underline"
          >
            Đăng nhập
          </Link>
        )}
      </p>
    </div>
  );
}
