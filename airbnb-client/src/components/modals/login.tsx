"use client";

import { X } from "lucide-react";
import { useEffect } from "react";
import { AuthCard, LoginForm } from "@/components/auth";
import useLoginModal from "@/hooks/userLoginModal";
import useRegisterModal from "@/hooks/userRegisterModal";

function LoginModal() {
  const loginModal = useLoginModal();
  const registerModal = useRegisterModal();

  useEffect(() => {
    if (!loginModal.isOpen) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        loginModal.onClose();
      }
    };
    document.addEventListener("keydown", handleKeyDown);
    return () => document.removeEventListener("keydown", handleKeyDown);
  }, [loginModal]);

  const handleSwitchToRegister = () => {
    loginModal.onClose();
    registerModal.onOpen();
  };

  if (!loginModal.isOpen) return null;

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Đăng nhập"
      onClick={(event) => {
        if (event.target === event.currentTarget) {
          loginModal.onClose();
        }
      }}
      onKeyDown={(event) => {
        if (event.key === "Escape") {
          loginModal.onClose();
        }
      }}
      className="fixed inset-0 z-[100] flex items-center justify-center bg-black/50 px-4"
    >
      <AuthCard
        title="Đăng nhập"
        className="relative z-[101] max-h-[calc(100dvh-2rem)] max-w-[400px]"
        headerAction={
          <button
            type="button"
            onClick={loginModal.onClose}
            className="cursor-pointer rounded-full p-2 transition hover:bg-gray-100"
            aria-label="Đóng cửa sổ đăng nhập"
          >
            <X size={16} />
          </button>
        }
      >
        <LoginForm
          onSuccess={loginModal.onClose}
          onSwitchToRegister={handleSwitchToRegister}
        />
      </AuthCard>
    </div>
  );
}

export default LoginModal;
