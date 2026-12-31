"use client";

import {
  AlertTriangle,
  ChevronDown,
  ClipboardList,
  Home,
  Landmark,
  LayoutDashboard,
  LogOut,
  Menu,
  ReceiptText,
  RotateCcw,
  ShieldCheck,
  User,
} from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import type { ReactNode } from "react";
import { useMemo, useState } from "react";
import { useDispatch, useSelector } from "react-redux";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
  Sheet,
  SheetContent,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from "@/components/ui/sheet";
import { logoutThunk } from "@/features/auth/authSlice";
import { selectAuthStatus } from "@/features/auth/authSelectors";
import { useAccessTokenRefresh } from "@/hooks/useAccessTokenRefresh";
import { hasRealmRole, parseJwt } from "@/lib/jwt";
import { hasRole } from "@/lib/route-access";
import { cn } from "@/lib/utils";
import type { AppDispatch, RootState } from "@/store";
import { enumLabel } from "@/lib/labels";

const navItems = [
  {
    href: "/admin",
    label: "Tổng quan",
    description: "Bảng điều khiển kinh doanh",
    icon: LayoutDashboard,
  },
  {
    href: "/admin/transactions",
    label: "Giao dịch",
    description: "Thanh toán và chi trả",
    icon: ReceiptText,
  },
  {
    href: "/admin/refunds",
    label: "Hoàn tiền",
    description: "Xử lý hoàn tiền thất bại",
    icon: RotateCcw,
  },
  {
    href: "/admin/users",
    label: "Người dùng",
    description: "Tài khoản và chủ nhà",
    icon: User,
  },
  {
    href: "/admin/payout-accounts",
    label: "Tài khoản nhận tiền",
    description: "Xác minh ngân hàng của chủ nhà",
    icon: Landmark,
  },
  {
    href: "/admin/listings",
    label: "Chỗ ở",
    description: "Quản lý danh mục chỗ ở",
    icon: Home,
  },
  {
    href: "/admin/reservations",
    label: "Đặt phòng",
    description: "Vòng đời đặt phòng",
    icon: ClipboardList,
  },
  {
    href: "/admin/complaints",
    label: "Khiếu nại",
    description: "Tranh chấp giữa khách và chủ nhà",
    icon: AlertTriangle,
  },
  {
    href: "/admin/host-penalties",
    label: "Lượt phạt chủ nhà",
    description: "Thực thi chính sách với chủ nhà",
    icon: ShieldCheck,
  },
];

function useEffectiveToken() {
  // Redux mirrors the in-memory access token. The previous `reduxToken ?? storageToken` kept a
  // stale token alive after logout (Redux cleared, local state not), so the admin UI stayed open.
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector(selectAuthStatus);

  return {
    token,
    // S6: not "hydrated" while the page-load session restore is still running, so the guard
    // shows a skeleton instead of "Admin access requires sign in".
    hydrated: Boolean(token) || authStatus === "ready",
  };
}

export function useAdminToken() {
  const { token, hydrated } = useEffectiveToken();
  const { expired, refreshing } = useAccessTokenRefresh(token);
  const validToken = token && !expired ? token : null;
  const isAdmin = useMemo(
    () => !!validToken && hasRealmRole(validToken, "ADMIN"),
    [validToken],
  );

  // Unlike the token string, the user id survives a token renewal. Effects that must not re-run
  // (and drop a form the admin is typing in) every 15 minutes depend on this instead.
  const userId = useMemo(
    () => (token ? (parseJwt(token)?.sub ?? null) : null),
    [token],
  );

  return {
    token: validToken,
    userId,
    hydrated: hydrated && !refreshing,
    isAdmin,
  };
}

function getInitials(name?: string | null, email?: string | null) {
  const source = name?.trim() || email?.trim() || "Quản trị viên";
  const parts = source.split(/\s+/).filter(Boolean);

  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  }

  return source.slice(0, 2).toUpperCase();
}

export function AdminAccountMenu({
  operationLabel = "Vận hành quản trị",
}: {
  operationLabel?: string;
}) {
  const router = useRouter();
  const dispatch = useDispatch<AppDispatch>();
  const { token } = useAdminToken();
  const authUser = useSelector((state: RootState) => state.auth.user);
  const jwtUser = token ? parseJwt(token) : null;
  const roles = jwtUser?.realm_access?.roles ?? [];
  const roleLabel = hasRole(roles, "ADMIN") ? "ADMIN" : (roles[0] ?? "USER");
  const displayName =
    authUser?.fullName ||
    authUser?.name ||
    jwtUser?.preferred_username ||
    authUser?.email ||
    "Quản trị viên";
  const email = authUser?.email || jwtUser?.email;

  const handleLogout = async () => {
    await dispatch(logoutThunk());
    router.push("/");
  };

  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button
          variant="outline"
          className="h-10 rounded-full border-[#dedee6] bg-white px-2 pr-3 text-[#0b0b0f] shadow-none hover:bg-[#f3f3f6]"
        >
          <Avatar className="size-8">
            <AvatarImage src={authUser?.avatarUrl || undefined} alt="avatar" />
            <AvatarFallback className="bg-[#222222] text-xs font-semibold text-white">
              {getInitials(displayName, email)}
            </AvatarFallback>
          </Avatar>
          <ChevronDown className="size-4 text-[#696b78]" />
          <span className="sr-only">Mở menu tài khoản quản trị</span>
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent
        align="end"
        className="admin-dark w-72 rounded-[14px] border-[#dedee6] bg-white text-[#0b0b0f]"
      >
        <DropdownMenuLabel className="p-3">
          <div className="flex items-start gap-3">
            <Avatar className="size-10">
              <AvatarImage
                src={authUser?.avatarUrl || undefined}
                alt="avatar"
              />
              <AvatarFallback className="bg-[#222222] text-xs font-semibold text-white">
                {getInitials(displayName, email)}
              </AvatarFallback>
            </Avatar>
            <div className="min-w-0">
              <span className="block truncate text-sm font-semibold text-[#0b0b0f]">
                {displayName}
              </span>
              <span className="mt-0.5 block truncate text-xs text-[#696b78]">
                {email ?? "Chưa có email"}
              </span>
              <span className="mt-1 block truncate text-[11px] font-semibold uppercase tracking-[0.08em] text-[#ff385c]">
                Vai trò: {enumLabel(roleLabel)}
              </span>
              <span className="mt-1 inline-flex rounded-full border border-[#dedee6] bg-[#f3f3f6] px-2 py-0.5 text-[11px] font-medium text-[#696b78]">
                {operationLabel}
              </span>
            </div>
          </div>
        </DropdownMenuLabel>
        <DropdownMenuSeparator />
        <DropdownMenuItem asChild className="cursor-pointer rounded-[10px]">
          <Link href="/users/profile/about">
            <User className="size-4" />
            Hồ sơ
          </Link>
        </DropdownMenuItem>
        <DropdownMenuItem asChild className="cursor-pointer rounded-[10px]">
          <Link href="/">
            <Home className="size-4" />
            Trang công khai
          </Link>
        </DropdownMenuItem>
        <DropdownMenuSeparator />
        <DropdownMenuItem
          className="cursor-pointer rounded-[10px] text-[#c13515]"
          onClick={() => void handleLogout()}
        >
          <LogOut className="size-4" />
          Đăng xuất
        </DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

function AdminBrandBlock({ compact = false }: { compact?: boolean }) {
  return (
    <Link href="/admin" className="flex min-w-0 items-center gap-3">
      <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-[#ff385c] text-white">
        <ShieldCheck className="size-5" />
      </span>
      <span className={cn("min-w-0", compact && "hidden min-[380px]:block")}>
        <span className="block truncate text-base font-semibold tracking-tight text-[#222222]">
          Quản trị Airbnb
        </span>
        <span className="block truncate text-xs font-medium text-[#6a6a6a]">
          Vận hành
        </span>
      </span>
    </Link>
  );
}

function AdminNavLinks({ onNavigate }: { onNavigate?: () => void }) {
  const pathname = usePathname();

  return (
    <nav className="space-y-1">
      {navItems.map((item) => {
        const Icon = item.icon;
        const isActive =
          item.href === "/admin"
            ? pathname === item.href
            : pathname.startsWith(item.href);

        return (
          <Link
            key={item.href}
            href={item.href}
            onClick={onNavigate}
            className={cn(
              "group relative flex items-center gap-3 rounded-[14px] px-3 py-3 text-sm transition",
              isActive
                ? "bg-[#f7f7f7] text-[#222222]"
                : "text-[#6a6a6a] hover:bg-[#f7f7f7] hover:text-[#222222]",
            )}
          >
            {isActive ? (
              <span className="absolute left-0 top-1/2 h-6 w-0.5 -translate-y-1/2 rounded-full bg-[#ff385c]" />
            ) : null}
            <span
              className={cn(
                "flex size-9 shrink-0 items-center justify-center rounded-full",
                isActive
                  ? "bg-white text-[#222222] ring-1 ring-[#dddddd]"
                  : "bg-[#f2f2f2] text-[#222222]",
              )}
            >
              <Icon className="size-4" />
            </span>
            <span className="min-w-0">
              <span className="block font-semibold">{item.label}</span>
              <span
                className={cn(
                  "block truncate text-xs",
                  isActive ? "text-[#6a6a6a]" : "text-[#929292]",
                )}
              >
                {item.description}
              </span>
            </span>
          </Link>
        );
      })}
    </nav>
  );
}

function AdminSidebar() {
  return (
    <aside className="sticky top-0 hidden h-screen w-[288px] shrink-0 border-r border-[#dedee6] bg-[#f4f4f6] px-5 py-6 lg:flex lg:flex-col">
      <AdminBrandBlock />

      <div className="mt-6 flex-1 overflow-y-auto pr-1">
        <AdminNavLinks />
      </div>
    </aside>
  );
}

function MobileAdminNav() {
  const [open, setOpen] = useState(false);

  return (
    <div className="sticky top-0 z-30 border-b border-[#ebebeb] bg-white/95 px-4 py-3 backdrop-blur lg:hidden">
      <div className="flex items-center justify-between gap-3">
        <AdminBrandBlock compact />
        <Sheet open={open} onOpenChange={setOpen}>
          <SheetTrigger asChild>
            <Button
              variant="outline"
              size="icon"
              className="rounded-full bg-white"
            >
              <Menu className="size-4" />
              <span className="sr-only">Mở menu quản trị</span>
            </Button>
          </SheetTrigger>
          <SheetContent
            side="left"
            className="admin-dark w-[340px] border-[#dedee6] bg-[#f4f4f6] text-[#0b0b0f]"
          >
            <SheetHeader className="border-b border-[#dedee6]">
              <SheetTitle>
                <AdminBrandBlock />
              </SheetTitle>
            </SheetHeader>
            <div className="p-4">
              <AdminNavLinks onNavigate={() => setOpen(false)} />
            </div>
          </SheetContent>
        </Sheet>
      </div>
    </div>
  );
}

function AccessGate({
  title,
  description,
  children,
}: {
  title: string;
  description: string;
  children?: ReactNode;
}) {
  return (
    <main className="admin-dark flex min-h-screen items-center justify-center bg-[#f7f7f8] px-4 text-[#0b0b0f]">
      <section className="max-w-lg rounded-[20px] border border-[#dedee6] bg-white p-8 text-center shadow-none">
        <div className="mx-auto flex size-14 items-center justify-center rounded-full bg-rose-50 text-[#ff385c]">
          <AlertTriangle className="size-6" />
        </div>
        <h1 className="mt-5 text-2xl font-semibold tracking-tight text-[#0b0b0f]">
          {title}
        </h1>
        <p className="mt-3 text-sm leading-6 text-[#696b78]">{description}</p>
        <div className="mt-6 flex justify-center gap-3">{children}</div>
      </section>
    </main>
  );
}

export function AdminGuard({ children }: { children: ReactNode }) {
  const { token, hydrated, isAdmin } = useAdminToken();

  if (!hydrated) {
    return (
      <main className="admin-dark min-h-screen bg-[#f7f7f8] p-6 text-[#0b0b0f]">
        <div className="mx-auto h-[520px] max-w-5xl animate-pulse rounded-[20px] bg-[#f7f7f7]" />
      </main>
    );
  }

  if (!token) {
    return (
      <AccessGate
        title="Cần đăng nhập để truy cập trang quản trị"
        description="Đăng nhập bằng tài khoản có vai trò ADMIN để xem các bảng điều khiển vận hành."
      >
        <Button
          asChild
          className="h-12 rounded-[8px] bg-[#ff385c] px-6 text-white"
        >
          <Link href="/login">Đăng nhập</Link>
        </Button>
        <Button asChild variant="outline" className="h-12 rounded-[8px] px-6">
          <Link href="/">Về trang chủ</Link>
        </Button>
      </AccessGate>
    );
  }

  if (!isAdmin) {
    const subject = parseJwt(token)?.preferred_username ?? parseJwt(token)?.sub;

    return (
      <AccessGate
        title="Cần quyền quản trị viên"
        description={`Phiên hiện tại ${subject ? `(${subject}) ` : ""}không có quyền ADMIN. Trang này được tách riêng khỏi hoạt động của khách và chủ nhà.`}
      >
        <Button asChild variant="outline" className="h-12 rounded-[8px] px-6">
          <Link href="/">Về trang chủ</Link>
        </Button>
      </AccessGate>
    );
  }

  return (
    <div className="admin-dark min-h-screen bg-[#f7f7f8] text-[#0b0b0f]">
      <div className="flex min-h-screen">
        <AdminSidebar />
        <div className="min-w-0 flex-1">
          <MobileAdminNav />
          <div className="min-h-screen">{children}</div>
        </div>
      </div>
    </div>
  );
}

export function AdminHomeLink() {
  return (
    <Button asChild variant="outline" className="h-10 rounded-[8px] px-4">
      <Link href="/">
        <Home className="mr-2 size-4" />
        Trang công khai
      </Link>
    </Button>
  );
}
