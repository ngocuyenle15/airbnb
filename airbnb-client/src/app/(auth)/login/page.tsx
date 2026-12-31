"use client";

import { AuthCard, AuthPageShell, LoginForm } from "@/components/auth";

export default function LoginPage() {
  return (
    <AuthPageShell>
      <AuthCard
        title="Đăng nhập"
        className="max-w-[420px]"
        contentClassName="sm:p-8"
      >
        {/* Redirect after login is done by AuthInitializer (provider.tsx): it honours ?next=
            from the proxy and waits until the server-side session cookie is set. */}
        <LoginForm mode="page" />
      </AuthCard>
    </AuthPageShell>
  );
}
