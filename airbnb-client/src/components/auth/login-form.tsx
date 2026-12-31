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
import { clearAuthMessages, loginThunk } from "@/features/auth/authSlice";
import { safeNextPath } from "@/lib/route-access";
import type { AppDispatch } from "@/store";

export type LoginFormData = {
  username: string;
  password: string;
};

type LoginFormProps = {
  mode?: "modal" | "page";
  onSuccess?: () => void;
  onSwitchToRegister?: () => void;
};

export function LoginForm({
  mode = "modal",
  onSuccess,
  onSwitchToRegister,
}: LoginFormProps) {
  const dispatch = useDispatch<AppDispatch>();
  const loading = useSelector(selectAuthLoading);
  const error = useSelector(selectAuthError);

  const [showPassword, setShowPassword] = useState(false);
  const [hasSubmitted, setHasSubmitted] = useState(false);
  const [showForgotNote, setShowForgotNote] = useState(false);
  const [nextPath, setNextPath] = useState<string | null>(null);

  useEffect(() => {
    if (mode !== "page") return;
    setNextPath(
      safeNextPath(new URLSearchParams(window.location.search).get("next")),
    );
  }, [mode]);

  const registerHref = nextPath
    ? `/register?next=${encodeURIComponent(nextPath)}`
    : "/register";

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<LoginFormData>();

  useEffect(() => {
    dispatch(clearAuthMessages());
  }, [dispatch]);

  const onSubmit = async (data: LoginFormData) => {
    setHasSubmitted(true);

    try {
      const result = await dispatch(loginThunk(data));

      if (loginThunk.fulfilled.match(result)) {
        onSuccess?.();
      }
    } catch (error) {
      console.error(error);
    }
  };

  const isBusy = isSubmitting || loading;
  const submitError = hasSubmitted ? error : null;

  return (
    <div className="mx-auto w-full">
      <div className="mb-8 text-center">
        <h2 className="text-3xl font-semibold tracking-normal text-[#222222]">
          Chào mừng bạn đến với AIRSTAY
        </h2>
        <p className="mt-2 text-sm leading-6 text-[#6a6a6a]">
          Đăng nhập để tiếp tục lên kế hoạch cho kỳ nghỉ tiếp theo.
        </p>
      </div>

      <form onSubmit={handleSubmit(onSubmit)} className="space-y-4">
        <div>
          <label htmlFor="login-username" className="sr-only">
            Tên đăng nhập
          </label>
          <input
            id="login-username"
            type="text"
            autoComplete="username"
            aria-invalid={errors.username ? true : undefined}
            placeholder="Tên đăng nhập"
            {...register("username", {
              required: "Vui lòng nhập tên đăng nhập",
            })}
            className="h-14 w-full rounded-xl border border-[#b0b0b0] px-4 text-[15px] text-[#222222] transition placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
          />
          {errors.username && (
            <p className="mt-1 text-sm text-red-500">
              {errors.username.message}
            </p>
          )}
        </div>

        <div>
          <div className="relative">
            <label htmlFor="login-password" className="sr-only">
              Mật khẩu
            </label>
            <input
              id="login-password"
              type={showPassword ? "text" : "password"}
              autoComplete="current-password"
              aria-invalid={errors.password ? true : undefined}
              placeholder="Mật khẩu"
              {...register("password", {
                required: "Vui lòng nhập mật khẩu",
                minLength: {
                  value: 6,
                  message: "Tối thiểu 6 ký tự",
                },
              })}
              className="h-14 w-full rounded-xl border border-[#b0b0b0] px-4 pr-12 text-[15px] text-[#222222] transition placeholder:text-[#717171] focus:border-[#222222] focus:outline-none focus:ring-1 focus:ring-[#222222]"
            />
            <button
              type="button"
              onClick={() => setShowPassword((current) => !current)}
              className="absolute right-3 top-4 cursor-pointer text-[#717171] transition-colors hover:text-[#222222]"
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

          <div className="mt-2 flex flex-col items-end gap-1">
            <button
              type="button"
              onClick={() => setShowForgotNote((prev) => !prev)}
              className="text-sm font-semibold text-[#222222] underline underline-offset-2 hover:text-black"
            >
              Quên mật khẩu?
            </button>
            {showForgotNote ? (
              <p className="text-xs text-[#717171]">
                Tính năng tự đặt lại mật khẩu chưa khả dụng. Vui lòng liên hệ bộ
                phận hỗ trợ.
              </p>
            ) : null}
          </div>
        </div>

        {submitError && (
          <p className="text-sm font-medium text-red-500">{submitError}</p>
        )}

        <button
          type="submit"
          disabled={isBusy}
          className="h-14 w-full cursor-pointer rounded-xl bg-[#ff385c] font-semibold text-white transition hover:bg-[#e31c5f] disabled:cursor-not-allowed disabled:bg-[#dddddd] disabled:text-[#717171]"
        >
          {isBusy ? "Đang đăng nhập..." : "Đăng nhập"}
        </button>
      </form>

      <div className="my-7 flex items-center">
        <div className="flex-1 border-t border-[#dddddd]" />
        <span className="px-4 text-sm text-[#717171]">hoặc</span>
        <div className="flex-1 border-t border-[#dddddd]" />
      </div>

      <p className="text-center text-sm text-[#717171]">
        Chưa có tài khoản?{" "}
        {mode === "modal" ? (
          <button
            type="button"
            className="cursor-pointer font-semibold text-[#222222] hover:underline"
            onClick={onSwitchToRegister}
          >
            Đăng ký
          </button>
        ) : (
          <Link
            href={registerHref}
            className="font-semibold text-[#222222] hover:underline"
          >
            Đăng ký
          </Link>
        )}
      </p>
    </div>
  );
}
