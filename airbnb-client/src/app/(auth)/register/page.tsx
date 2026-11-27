"use client";

import { useRouter } from "next/navigation";

import { AuthCard, AuthPageShell, RegisterForm } from "@/components/auth";
import { safeNextPath } from "@/lib/route-access";

export default function RegisterPage() {
  const router = useRouter();

  const handleSuccess = () => {
    const next = safeNextPath(
      new URLSearchParams(window.location.search).get("next"),
    );
    router.push(next ? `/login?next=${encodeURIComponent(next)}` : "/login");
  };

  return (
    <AuthPageShell>
      <AuthCard
        title="Sign up"
        className="max-w-[540px]"
        contentClassName="sm:p-8"
      >
        <RegisterForm mode="page" onSuccess={handleSuccess} />
      </AuthCard>
    </AuthPageShell>
  );
}
