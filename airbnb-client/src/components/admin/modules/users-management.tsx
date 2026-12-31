"use client";

import {
  Ban,
  ChevronLeft,
  ChevronRight,
  LockOpen,
  RefreshCw,
  ShieldCheck,
  UsersRound,
} from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import {
  type AdminUserRecord,
  blockAdminUser,
  listAdminUsers,
  type PageResponse,
  syncAdminUsersFromKeycloak,
  unblockAdminUser,
} from "@/api/endpoints/admin";
import { useAdminToken } from "@/components/admin/admin-shell";
import {
  AdminCard,
  AdminEmptyState,
  AdminErrorState,
  AdminLoadingRows,
  AdminMetricCard,
  AdminPageHeader,
  AdminSectionHeader,
  formatAdminDate,
  getAdminErrorMessage,
  TextStatusPill,
} from "@/components/admin/admin-ui";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import { parseJwt } from "@/lib/jwt";
import { hasRole } from "@/lib/route-access";
import { enumLabel } from "@/lib/labels";

function getInitials(name?: string | null) {
  const source = name?.trim() || "Người dùng";
  const parts = source.split(/\s+/).filter(Boolean);

  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase();
  }

  return source.slice(0, 2).toUpperCase();
}

function roleTone(user: AdminUserRecord) {
  const roles = user.roles ?? [];
  if (hasRole(roles, "ADMIN")) return "danger";
  if (hasRole(roles, "HOST")) return "brand";
  return "neutral";
}

function roleLabel(user: AdminUserRecord) {
  const roles = user.roles ?? [];
  if (hasRole(roles, "ADMIN")) return "ADMIN";
  if (hasRole(roles, "HOST")) return "HOST";

  return "USER";
}

type RoleFilter = "ALL" | "HOST" | "ADMIN" | "USER";

const roleFilters: Array<{ label: string; value: RoleFilter }> = [
  { label: "Tất cả", value: "ALL" },
  { label: "Chủ nhà", value: "HOST" },
  { label: "Quản trị viên", value: "ADMIN" },
  { label: "Người dùng", value: "USER" },
];

export function UsersManagementModule() {
  const { token } = useAdminToken();
  const currentAdminUserId = useMemo(
    () => (token ? (parseJwt(token)?.sub ?? null) : null),
    [token],
  );
  const [items, setItems] = useState<AdminUserRecord[]>([]);
  const [pageData, setPageData] =
    useState<PageResponse<AdminUserRecord> | null>(null);
  const [page, setPage] = useState(0);
  const [roleFilter, setRoleFilter] = useState<RoleFilter>("ALL");
  const pageSize = 10;
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [actionMessage, setActionMessage] = useState<string | null>(null);
  const [updatingUserId, setUpdatingUserId] = useState<string | null>(null);
  const [syncing, setSyncing] = useState(false);
  const { run: runBlockAction, pending: blockActionPending } =
    useSingleFlight();
  const [pendingBlock, setPendingBlock] = useState<{
    item: AdminUserRecord;
    blocked: boolean;
  } | null>(null);

  const loadUsers = useCallback(
    (active: () => boolean = () => true): Promise<boolean> => {
      setLoading(true);
      setError(null);

      return listAdminUsers(token, { page, size: pageSize, role: roleFilter })
        .then((response) => {
          if (!active()) return false;
          const data = response.data;
          setPageData(data ?? null);
          setItems(data?.content ?? []);
          setActionMessage(null);
          return true;
        })
        .catch((err) => {
          if (!active()) return false;
          setItems([]);
          setPageData(null);
          setError(
            getAdminErrorMessage(err, "Không thể tải danh sách người dùng."),
          );
          return false;
        })
        .finally(() => {
          if (active()) setLoading(false);
        });
    },
    [page, roleFilter, token],
  );

  useEffect(() => {
    let active = true;
    void loadUsers(() => active);

    return () => {
      active = false;
    };
  }, [loadUsers]);

  const metrics = useMemo(
    () => ({
      total: pageData?.totalElements ?? items.length,
    }),
    [items, pageData?.totalElements],
  );

  const totalPages = Math.max(pageData?.totalPages ?? 1, 1);
  const displayPage = Math.min(page + 1, totalPages);
  const firstItem =
    pageData && pageData.totalElements > 0 ? page * pageSize + 1 : 0;
  const lastItem = pageData
    ? Math.min((page + 1) * pageSize, pageData.totalElements)
    : items.length;

  async function updateUserBlocked(item: AdminUserRecord, blocked: boolean) {
    if (blocked && item.keycloakUserId === currentAdminUserId) {
      setActionMessage("Bạn không thể chặn tài khoản quản trị của chính mình.");
      return;
    }

    await runBlockAction(async () => {
      setUpdatingUserId(item.keycloakUserId);
      setActionMessage(null);
      try {
        if (blocked) {
          await blockAdminUser(token, item.keycloakUserId);
        } else {
          await unblockAdminUser(token, item.keycloakUserId);
        }
        setItems((current) =>
          current.map((user) =>
            user.keycloakUserId === item.keycloakUserId
              ? { ...user, enabled: !blocked }
              : user,
          ),
        );
        setActionMessage(
          blocked
            ? `Đã chặn ${item.fullName || "người dùng"}.`
            : `Đã bỏ chặn ${item.fullName || "người dùng"}.`,
        );
      } catch (err) {
        setActionMessage(
          getAdminErrorMessage(
            err,
            blocked
              ? "Chặn người dùng thất bại."
              : "Bỏ chặn người dùng thất bại.",
          ),
        );
      } finally {
        setUpdatingUserId(null);
      }
    });
  }

  async function syncKeycloakUsers() {
    setSyncing(true);
    setActionMessage(null);
    try {
      const response = await syncAdminUsersFromKeycloak(token);
      const refreshed = await loadUsers();
      if (refreshed) {
        setActionMessage(
          `Đã đồng bộ ${response.data ?? 0} tài khoản người dùng từ Keycloak.`,
        );
      } else {
        setActionMessage(
          "Đã đồng bộ từ Keycloak nhưng không thể làm mới danh sách người dùng.",
        );
      }
    } catch (err) {
      setActionMessage(
        getAdminErrorMessage(err, "Đồng bộ người dùng từ Keycloak thất bại."),
      );
    } finally {
      setSyncing(false);
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Vận hành người dùng"
        title="Quản lý người dùng"
        description="Xem người dùng đã đăng ký, tài khoản chủ nhà và quyền truy cập."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4">
          <AdminMetricCard
            label="Người dùng"
            value={metrics.total}
            note="Số tài khoản đã đăng ký."
            accent="brand"
            icon={UsersRound}
          />
        </div>

        <AdminCard className="p-0">
          <AdminSectionHeader
            title="Danh bạ người dùng"
            description="Xem tài khoản, vai trò và quyền truy cập Keycloak."
          />
          <div className="overflow-x-auto p-5">
            <div className="mb-4 flex flex-wrap gap-2">
              <div className="flex flex-1 flex-wrap gap-2">
                {roleFilters.map((filter) => (
                  <Button
                    key={filter.value}
                    type="button"
                    variant={
                      roleFilter === filter.value ? "default" : "outline"
                    }
                    size="sm"
                    onClick={() => {
                      setRoleFilter(filter.value);
                      setPage(0);
                    }}
                  >
                    {filter.label}
                  </Button>
                ))}
              </div>
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={syncing || loading}
                onClick={() => void syncKeycloakUsers()}
                className="gap-2"
              >
                <RefreshCw
                  className={`size-4 ${syncing ? "animate-spin" : ""}`}
                />
                Đồng bộ Keycloak
              </Button>
            </div>
            {actionMessage ? (
              <p className="mb-4 text-sm leading-6 text-[#6a6a6a]">
                {actionMessage}
              </p>
            ) : null}
            {loading ? <AdminLoadingRows rows={6} /> : null}
            {!loading && error ? <AdminErrorState description={error} /> : null}
            {!loading && !error && items.length === 0 ? (
              <AdminEmptyState
                title="Không có người dùng"
                description="Không có dữ liệu người dùng nào."
              />
            ) : null}
            {!loading && !error && items.length > 0 ? (
              <Table className="min-w-[980px]">
                <TableHeader>
                  <TableRow className="hover:bg-transparent">
                    <TableHead>Người dùng</TableHead>
                    <TableHead>Vai trò</TableHead>
                    <TableHead>Tài khoản</TableHead>
                    <TableHead>Tham gia</TableHead>
                    <TableHead className="text-right">Thao tác</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {items.map((item) => {
                    const isCurrentAdmin =
                      item.keycloakUserId === currentAdminUserId;

                    return (
                      <TableRow key={item.userId} className="border-[#eeeeee]">
                        <TableCell>
                          <div className="flex items-center gap-3">
                            <Avatar className="size-10 rounded-[12px]">
                              <AvatarImage
                                src={item.avatarUrl || undefined}
                                alt={item.fullName}
                              />
                              <AvatarFallback className="rounded-[12px] bg-[#f0f0f3] text-[#222222]">
                                {getInitials(item.fullName)}
                              </AvatarFallback>
                            </Avatar>
                            <div className="min-w-0">
                              <p className="truncate font-semibold text-[#222222]">
                                {item.fullName || "Người dùng chưa đặt tên"}
                              </p>
                              <p className="truncate text-xs text-[#6a6a6a]">
                                {enumLabel(item.gender) ||
                                  "Chưa chọn giới tính"}
                              </p>
                            </div>
                          </div>
                        </TableCell>
                        <TableCell>
                          <TextStatusPill tone={roleTone(item)}>
                            <span className="inline-flex items-center gap-1">
                              <ShieldCheck className="size-3.5" />
                              {enumLabel(roleLabel(item))}
                            </span>
                          </TextStatusPill>
                        </TableCell>
                        <TableCell>
                          <TextStatusPill
                            tone={item.enabled === false ? "danger" : "success"}
                          >
                            {item.enabled === false
                              ? "Đã chặn"
                              : "Đang hoạt động"}
                          </TextStatusPill>
                        </TableCell>
                        <TableCell>{formatAdminDate(item.createdAt)}</TableCell>
                        <TableCell className="text-right">
                          {isCurrentAdmin ? (
                            <TextStatusPill tone="neutral">
                              Quản trị viên hiện tại
                            </TextStatusPill>
                          ) : (
                            <Button
                              type="button"
                              variant={
                                item.enabled === false
                                  ? "outline"
                                  : "destructive"
                              }
                              size="sm"
                              disabled={
                                blockActionPending ||
                                updatingUserId === item.keycloakUserId
                              }
                              onClick={() =>
                                setPendingBlock({
                                  item,
                                  blocked: item.enabled !== false,
                                })
                              }
                              className="gap-2"
                            >
                              {item.enabled === false ? (
                                <LockOpen className="size-4" />
                              ) : (
                                <Ban className="size-4" />
                              )}
                              {item.enabled === false ? "Bỏ chặn" : "Chặn"}
                            </Button>
                          )}
                        </TableCell>
                      </TableRow>
                    );
                  })}
                </TableBody>
              </Table>
            ) : null}
            {!loading && !error && pageData && pageData.totalElements > 0 ? (
              <div className="mt-4 flex flex-col gap-3 border-t border-[#eeeeee] pt-4 sm:flex-row sm:items-center sm:justify-between">
                <p className="text-sm text-[#6a6a6a]">
                  Hiển thị {firstItem}-{lastItem} trên {pageData.totalElements}
                </p>
                <div className="flex items-center gap-2">
                  <Button
                    type="button"
                    variant="outline"
                    size="icon"
                    disabled={page <= 0 || loading}
                    aria-label="Trang người dùng trước"
                    onClick={() =>
                      setPage((current) => Math.max(0, current - 1))
                    }
                  >
                    <ChevronLeft className="size-4" />
                  </Button>
                  <span className="min-w-20 text-center text-sm font-medium text-[#222222]">
                    {displayPage} / {totalPages}
                  </span>
                  <Button
                    type="button"
                    variant="outline"
                    size="icon"
                    disabled={page >= totalPages - 1 || loading}
                    aria-label="Trang người dùng sau"
                    onClick={() =>
                      setPage((current) =>
                        Math.min(totalPages - 1, current + 1),
                      )
                    }
                  >
                    <ChevronRight className="size-4" />
                  </Button>
                </div>
              </div>
            ) : null}
          </div>
        </AdminCard>
      </div>
      <AlertDialog
        open={pendingBlock !== null}
        onOpenChange={(open) => {
          if (!open && !blockActionPending) setPendingBlock(null);
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>
              {pendingBlock?.blocked ? "Chặn" : "Bỏ chặn"}{" "}
              {pendingBlock?.item.fullName || "người dùng này"}?
            </AlertDialogTitle>
            <AlertDialogDescription>
              Tài khoản Keycloak {pendingBlock?.item.keycloakUserId}.{" "}
              {pendingBlock?.blocked
                ? "Tài khoản sẽ bị vô hiệu hóa trong Keycloak và người dùng không thể đăng nhập cho đến khi được quản trị viên bỏ chặn."
                : "Tài khoản sẽ được kích hoạt lại trong Keycloak và người dùng có thể đăng nhập trở lại."}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={blockActionPending}>
              Hủy
            </AlertDialogCancel>
            <AlertDialogAction
              variant={pendingBlock?.blocked ? "destructive" : "default"}
              disabled={blockActionPending}
              onClick={(event) => {
                event.preventDefault();
                if (!pendingBlock) return;
                const target = pendingBlock;
                void updateUserBlocked(target.item, target.blocked).finally(
                  () => {
                    setPendingBlock(null);
                  },
                );
              }}
            >
              {pendingBlock?.blocked ? "Chặn người dùng" : "Bỏ chặn người dùng"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
