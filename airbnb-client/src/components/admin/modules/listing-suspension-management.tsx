"use client";

import { Ban, ChevronLeft, ChevronRight, Home, ListChecks } from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import {
  listAdminListingItems,
  type AdminListingItemRecord,
  type PageResponse,
  suspendAdminListing,
  unsuspendAdminListing,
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
  FieldLabel,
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
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { useSingleFlight } from "@/hooks/useSingleFlight";
import {
  datetimeLocalToBackend,
  isFutureDatetimeLocal,
  toDatetimeLocalValue,
} from "@/lib/backend-local-datetime";
import { enumLabel, placeLabel } from "@/lib/labels";

function listingStatusTone(status?: string | null) {
  const normalized = status?.toUpperCase();
  if (normalized === "SUSPENDED") return "danger";
  if (normalized === "ACTIVE") return "success";
  if (normalized === "DRAFT") return "warning";
  return "neutral";
}

export function ListingSuspensionManagementModule() {
  const { token, userId } = useAdminToken();
  // Read through a ref: a renewed token must not re-run the load below, which clears the selected
  // listing and the form being typed.
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const [items, setItems] = useState<AdminListingItemRecord[]>([]);
  const [pageData, setPageData] =
    useState<PageResponse<AdminListingItemRecord> | null>(null);
  const [page, setPage] = useState(0);
  const pageSize = 12;
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [listingId, setListingId] = useState("");
  const [reason, setReason] = useState("");
  const [suspendedUntil, setSuspendedUntil] = useState("");
  const [submitting, setSubmitting] = useState<"suspend" | "unsuspend" | null>(
    null,
  );
  const { run: runAction, pending: actionPending } = useSingleFlight();
  const [confirmAction, setConfirmAction] = useState<
    "suspend" | "unsuspend" | null
  >(null);
  const [actionMessage, setActionMessage] = useState<string | null>(null);

  useEffect(() => {
    if (!userId) return;
    let active = true;
    setLoading(true);
    setError(null);
    setListingId("");
    setReason("");
    setSuspendedUntil("");

    listAdminListingItems(tokenRef.current, { page, size: pageSize })
      .then((response) => {
        if (!active) return;
        const data = response.data;
        setPageData(data ?? null);
        setItems(data?.content ?? []);
      })
      .catch((err) => {
        if (!active) return;
        setItems([]);
        setPageData(null);
        setError(getAdminErrorMessage(err, "Không thể tải danh sách chỗ ở."));
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [userId, page]);

  const metrics = useMemo(
    () => ({
      total: items.length,
      active: items.filter((item) => item.status === "ACTIVE").length,
      suspended: items.filter((item) => item.status === "SUSPENDED").length,
    }),
    [items],
  );

  const totalPages = Math.max(pageData?.totalPages ?? 1, 1);
  const displayPage = Math.min(page + 1, totalPages);
  const firstItem =
    pageData && pageData.totalElements > 0 ? page * pageSize + 1 : 0;
  const lastItem = pageData
    ? Math.min((page + 1) * pageSize, pageData.totalElements)
    : items.length;

  const selectedListing = useMemo(
    () => items.find((item) => item.id === listingId) ?? null,
    [items, listingId],
  );

  const canSubmit = !!selectedListing && Boolean(reason.trim());
  const suspendedUntilInvalid =
    suspendedUntil !== "" && !isFutureDatetimeLocal(suspendedUntil);
  const canSuspend =
    canSubmit &&
    selectedListing?.status !== "SUSPENDED" &&
    !suspendedUntilInvalid;
  const canUnsuspend = canSubmit && selectedListing?.status === "SUSPENDED";

  function formatListingPrice(item: AdminListingItemRecord) {
    const amount = item.basePrice;
    if (amount == null) return "Chưa có giá";

    return new Intl.NumberFormat("vi-VN", {
      style: "currency",
      currency: item.currency || "VND",
      maximumFractionDigits: 0,
    }).format(amount);
  }

  function formatListingType(item: AdminListingItemRecord) {
    return item.propertyType ? enumLabel(item.propertyType) : "Không rõ";
  }

  async function submitSuspend() {
    if (!canSuspend || !selectedListing) return;
    // Re-check at submit time: the dialog may have stayed open past the chosen time.
    if (suspendedUntil && !isFutureDatetimeLocal(suspendedUntil)) {
      setActionMessage("Thời điểm hết đình chỉ phải ở tương lai.");
      return;
    }
    setSubmitting("suspend");
    setActionMessage(null);
    try {
      await suspendAdminListing(token, selectedListing.id, {
        reason: reason.trim(),
        suspendedUntil: datetimeLocalToBackend(suspendedUntil) ?? undefined,
      });
      setActionMessage("Đã đình chỉ chỗ ở.");
      setReason("");
      setSuspendedUntil("");
      setItems((current) =>
        current.map((item) =>
          item.id === selectedListing.id
            ? { ...item, status: "SUSPENDED" }
            : item,
        ),
      );
    } catch (err) {
      setActionMessage(getAdminErrorMessage(err, "Đình chỉ chỗ ở thất bại."));
    } finally {
      setSubmitting(null);
    }
  }

  async function submitUnsuspend() {
    if (!canUnsuspend || !selectedListing) return;
    setSubmitting("unsuspend");
    setActionMessage(null);
    try {
      await unsuspendAdminListing(token, selectedListing.id, reason.trim());
      setActionMessage("Đã gỡ đình chỉ chỗ ở.");
      setReason("");
      setSuspendedUntil("");
      try {
        const refreshed = await listAdminListingItems(token, {
          page,
          size: pageSize,
        });
        const data = refreshed.data;
        if (data) {
          setPageData(data);
          setItems(data.content ?? []);
        }
      } catch {
        // Keep current list if refresh fails; status will sync on next load.
      }
    } catch (err) {
      setActionMessage(
        getAdminErrorMessage(err, "Gỡ đình chỉ chỗ ở thất bại."),
      );
    } finally {
      setSubmitting(null);
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Vận hành chỗ ở"
        title="Quản lý chỗ ở"
        description="Xem danh mục chỗ ở, trạng thái, vị trí và quyền nhận đặt phòng."
      />
      <div className="mx-auto max-w-7xl space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            label="Chỗ ở"
            value={pageData?.totalElements ?? metrics.total}
            note="Tổng số chỗ ở."
            accent="brand"
            icon={Home}
          />
          <AdminMetricCard
            label="Đang hoạt động (trang này)"
            value={metrics.active}
            note="Chỗ ở có thể đặt trên trang hiện tại."
            accent="success"
            icon={ListChecks}
          />
          <AdminMetricCard
            label="Bị đình chỉ (trang này)"
            value={metrics.suspended}
            note="Không thể đặt trên trang hiện tại."
            accent="danger"
            icon={Ban}
          />
        </div>

        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_420px]">
          <AdminCard className="p-0">
            <AdminSectionHeader
              title="Danh mục chỗ ở"
              description="Chọn một chỗ ở để quản lý việc nhận đặt phòng. Các lượt đặt phòng hiện có vẫn diễn ra bình thường."
            />
            <div className="p-5">
              {loading ? <AdminLoadingRows /> : null}
              {!loading && error ? (
                <AdminErrorState description={error} />
              ) : null}
              {!loading && !error && items.length === 0 ? (
                <AdminEmptyState
                  title="Không có chỗ ở"
                  description="Không có dữ liệu chỗ ở nào."
                />
              ) : null}
              {!loading && !error && items.length > 0 ? (
                <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
                  {items.map((item) => (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => setListingId(item.id)}
                      className="rounded-[14px] border border-[#ebebeb] bg-white p-4 text-left transition hover:border-[#dddddd] hover:shadow-[0_0_0_1px_rgba(0,0,0,0.02),0_2px_6px_rgba(0,0,0,0.04),0_4px_8px_rgba(0,0,0,0.10)]"
                    >
                      <div className="flex items-start justify-between gap-3">
                        <div className="min-w-0">
                          <p className="line-clamp-1 font-semibold text-[#222222]">
                            {item.title}
                          </p>
                          <p className="mt-1 text-sm text-[#6a6a6a]">
                            {item.city}, {placeLabel(item.country)}
                          </p>
                        </div>
                        <TextStatusPill tone={listingStatusTone(item.status)}>
                          {enumLabel(item.status)}
                        </TextStatusPill>
                      </div>
                      <div className="mt-4 flex items-center justify-between gap-3 text-xs text-[#6a6a6a]">
                        <span className="truncate">
                          {formatListingType(item)}
                        </span>
                        <span className="shrink-0 font-semibold text-[#222222]">
                          {formatListingPrice(item)}
                        </span>
                      </div>
                    </button>
                  ))}
                </div>
              ) : null}
              {!loading && !error && pageData && pageData.totalElements > 0 ? (
                <div className="mt-4 flex flex-col gap-3 border-t border-[#eeeeee] pt-4 sm:flex-row sm:items-center sm:justify-between">
                  <p className="text-sm text-[#6a6a6a]">
                    Hiển thị {firstItem}-{lastItem} trên{" "}
                    {pageData.totalElements}
                  </p>
                  <div className="flex items-center gap-2">
                    <Button
                      type="button"
                      variant="outline"
                      size="icon"
                      disabled={page <= 0 || loading}
                      aria-label="Trang chỗ ở trước"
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
                      aria-label="Trang chỗ ở sau"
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

          <AdminCard className="h-fit">
            <div className="rounded-[14px] border border-[#ebebeb] bg-[#f7f7f7] p-5">
              <h2 className="text-base font-semibold text-[#222222]">
                Chỗ ở đã chọn
              </h2>
              <p className="mt-2 text-sm leading-6 text-[#6a6a6a]">
                Chọn một chỗ ở trong danh mục rồi cập nhật trạng thái nhận đặt
                phòng.
              </p>
            </div>
            <div className="mt-5 space-y-4">
              {selectedListing ? (
                <div className="rounded-[14px] border border-[#ebebeb] bg-white p-4">
                  <div className="flex items-start justify-between gap-3">
                    <div className="min-w-0">
                      <p className="line-clamp-2 text-base font-semibold text-[#222222]">
                        {selectedListing.title}
                      </p>
                      <p className="mt-1 text-sm text-[#6a6a6a]">
                        {selectedListing.city},{" "}
                        {placeLabel(selectedListing.country)}
                      </p>
                    </div>
                    <TextStatusPill
                      tone={listingStatusTone(selectedListing.status)}
                    >
                      {enumLabel(selectedListing.status)}
                    </TextStatusPill>
                  </div>
                  <div className="mt-4 grid gap-3 text-sm text-[#6a6a6a]">
                    <div className="flex items-center justify-between gap-3">
                      <span>Loại</span>
                      <span className="text-right text-[#222222]">
                        {formatListingType(selectedListing)}
                      </span>
                    </div>
                    <div className="flex items-center justify-between gap-3">
                      <span>Giá</span>
                      <span className="text-right font-semibold text-[#222222]">
                        {formatListingPrice(selectedListing)}
                      </span>
                    </div>
                    <div className="flex items-center justify-between gap-3">
                      <span>Ngày tạo</span>
                      <span className="text-right text-[#222222]">
                        {formatAdminDate(selectedListing.createdAt)}
                      </span>
                    </div>
                  </div>
                </div>
              ) : (
                <AdminEmptyState
                  title="Chưa chọn chỗ ở"
                  description="Chọn một chỗ ở trong danh mục để đình chỉ hoặc khôi phục."
                />
              )}
              <FieldLabel label="Đình chỉ đến">
                <Input
                  value={suspendedUntil}
                  onChange={(event) => setSuspendedUntil(event.target.value)}
                  type="datetime-local"
                  min={toDatetimeLocalValue(new Date())}
                  aria-invalid={suspendedUntilInvalid || undefined}
                  className="h-14 rounded-[8px]"
                />
              </FieldLabel>
              {suspendedUntilInvalid ? (
                <p className="text-sm text-[#c13515]">
                  Thời điểm hết đình chỉ phải ở tương lai.
                </p>
              ) : null}
              <FieldLabel label="Lý do">
                <Textarea
                  value={reason}
                  onChange={(event) => setReason(event.target.value)}
                  placeholder="Lý do của quản trị viên (bắt buộc)"
                  className="min-h-28 rounded-[8px]"
                />
              </FieldLabel>
              <div className="grid gap-3 sm:grid-cols-2">
                <Button
                  onClick={() => setConfirmAction("suspend")}
                  disabled={!canSuspend || !!submitting || actionPending}
                  className="h-12 rounded-[8px] bg-[#ff385c] text-white hover:bg-[#e00b41]"
                >
                  {submitting === "suspend" ? "Đang đình chỉ..." : "Đình chỉ"}
                </Button>
                <Button
                  onClick={() => setConfirmAction("unsuspend")}
                  disabled={!canUnsuspend || !!submitting || actionPending}
                  variant="outline"
                  className="h-12 rounded-[8px]"
                >
                  {submitting === "unsuspend"
                    ? "Đang khôi phục..."
                    : "Gỡ đình chỉ"}
                </Button>
              </div>
              {actionMessage ? (
                <p className="text-sm leading-6 text-[#6a6a6a]">
                  {actionMessage}
                </p>
              ) : null}
            </div>
          </AdminCard>
        </div>
      </div>
      <AlertDialog
        open={confirmAction !== null}
        onOpenChange={(open) => {
          if (!open && !actionPending) setConfirmAction(null);
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>
              {confirmAction === "suspend" ? "Đình chỉ" : "Gỡ đình chỉ"}{" "}
              {selectedListing?.title || "chỗ ở này"}?
            </AlertDialogTitle>
            <AlertDialogDescription>
              {confirmAction === "suspend"
                ? `Chỗ ở sẽ ngừng nhận lượt đặt phòng mới ${suspendedUntil ? `đến ${new Date(suspendedUntil).toLocaleString("vi-VN")} (giờ địa phương của bạn)` : "cho đến khi quản trị viên gỡ đình chỉ"}. Các lượt đặt phòng hiện có vẫn diễn ra bình thường.`
                : "Chỗ ở sẽ có thể được đặt trở lại."}{" "}
              Lý do: {reason.trim()}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel disabled={actionPending}>Hủy</AlertDialogCancel>
            <AlertDialogAction
              variant={confirmAction === "suspend" ? "destructive" : "default"}
              disabled={actionPending}
              onClick={(event) => {
                event.preventDefault();
                const action = confirmAction;
                void runAction(async () => {
                  if (action === "suspend") {
                    await submitSuspend();
                  } else {
                    await submitUnsuspend();
                  }
                  setConfirmAction(null);
                });
              }}
            >
              {confirmAction === "suspend"
                ? "Đình chỉ chỗ ở"
                : "Gỡ đình chỉ chỗ ở"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
