"use client";

import { BadgeMinus, CheckCircle2, ShieldAlert } from "lucide-react";
import { useEffect, useMemo, useState } from "react";
import {
  type HostPenaltyRecord,
  listAdminHostPenalties,
  waiveAdminHostPenalty,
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
import { Button } from "@/components/ui/button";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import { Textarea } from "@/components/ui/textarea";
import { enumLabel } from "@/lib/labels";

export function HostPenaltiesManagementModule() {
  const { token } = useAdminToken();
  const [items, setItems] = useState<HostPenaltyRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [penaltyId, setPenaltyId] = useState("");
  const [reason, setReason] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [actionMessage, setActionMessage] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    setLoading(true);
    setError(null);

    listAdminHostPenalties(token)
      .then((response) => {
        if (!active) return;
        setItems(response.data ?? []);
      })
      .catch((err) => {
        if (!active) return;
        setItems([]);
        setError(
          getAdminErrorMessage(
            err,
            "Chưa tải được danh sách lượt phạt (GET /bookings/admin/host-penalties). Bạn vẫn có thể miễn phạt thủ công nếu biết mã phạt.",
          ),
        );
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [token]);

  const metrics = useMemo(
    () => ({
      total: items.length,
      active: items.filter((item) => item.status === "ACTIVE").length,
      waived: items.filter((item) => item.status === "WAIVED").length,
    }),
    [items],
  );

  const selectedPenalty = useMemo(
    () => items.find((item) => item.penaltyId === penaltyId) ?? null,
    [items, penaltyId],
  );

  const canSubmit = !!selectedPenalty && reason.trim();

  function shortCode(value?: string | null) {
    return value ? value.slice(0, 8).toUpperCase() : "N/A";
  }

  async function submitWaive() {
    if (!canSubmit || !selectedPenalty) return;

    setSubmitting(true);
    setActionMessage(null);
    try {
      await waiveAdminHostPenalty(
        token,
        selectedPenalty.penaltyId,
        reason.trim(),
      );
      setActionMessage("Đã miễn phạt cho chủ nhà.");
      setItems((current) =>
        current.map((item) =>
          item.penaltyId === selectedPenalty.penaltyId
            ? {
                ...item,
                status: "WAIVED",
                waiverReason: reason.trim(),
                waivedAt: new Date().toISOString(),
              }
            : item,
        ),
      );
      setPenaltyId("");
      setReason("");
    } catch (err) {
      setActionMessage(getAdminErrorMessage(err, "Miễn phạt thất bại."));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <>
      <AdminPageHeader
        eyebrow="Lượt phạt chủ nhà"
        title="Quản lý lượt phạt chủ nhà"
        description="Xem các lượt phạt còn hiệu lực do chủ nhà hủy phòng và chỉ miễn khi có lý do. Lượt phạt đã miễn không còn tính vào ngưỡng."
      />
      <div className="mx-auto max-w-[1280px] space-y-6 p-5 sm:p-8">
        <div className="grid gap-4 md:grid-cols-3">
          <AdminMetricCard
            label="Đã tải"
            value={metrics.total}
            note="Số lượt phạt đã tải."
            accent="brand"
            icon={BadgeMinus}
          />
          <AdminMetricCard
            label="Còn hiệu lực"
            value={metrics.active}
            note="Được tính vào ngưỡng."
            accent="danger"
            icon={ShieldAlert}
          />
          <AdminMetricCard
            label="Đã miễn"
            value={metrics.waived}
            note="Không tính vào ngưỡng."
            accent="success"
            icon={CheckCircle2}
          />
        </div>

        <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_400px]">
          <AdminCard className="p-0">
            <AdminSectionHeader
              title="Sổ lượt phạt"
              description="Lượt phạt còn hiệu lực được tính vào ngưỡng của chỗ ở và chủ nhà cho đến khi được miễn."
            />
            <div className="p-5">
              {loading ? <AdminLoadingRows /> : null}
              {!loading && error ? (
                <AdminErrorState description={error} />
              ) : null}
              {!loading && !error && items.length === 0 ? (
                <AdminEmptyState
                  title="Không có lượt phạt"
                  description="Các lượt phạt sẽ hiển thị tại đây sau khi chủ nhà xác nhận hủy phòng."
                />
              ) : null}
              {!loading && !error && items.length > 0 ? (
                <Table className="min-w-[820px]">
                  <TableHeader>
                    <TableRow className="hover:bg-transparent">
                      <TableHead>Lượt phạt</TableHead>
                      <TableHead>Trạng thái</TableHead>
                      <TableHead>Điểm</TableHead>
                      <TableHead>Ngưỡng</TableHead>
                      <TableHead>Lý do</TableHead>
                      <TableHead>Ngày tạo</TableHead>
                      <TableHead className="text-right">Thao tác</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {items.map((item) => (
                      <TableRow
                        key={item.penaltyId}
                        className="border-[#eeeeee]"
                      >
                        <TableCell>
                          <p className="font-semibold">
                            Lượt phạt {shortCode(item.penaltyId)}
                          </p>
                          <p className="text-xs text-[#6a6a6a]">
                            Chủ nhà {shortCode(item.hostId)}
                          </p>
                        </TableCell>
                        <TableCell>
                          <TextStatusPill
                            tone={
                              item.status === "ACTIVE" ? "danger" : "neutral"
                            }
                          >
                            {item.status === "ACTIVE"
                              ? "Còn hiệu lực"
                              : enumLabel(item.status)}
                          </TextStatusPill>
                        </TableCell>
                        <TableCell>{item.points}</TableCell>
                        <TableCell>
                          <div className="flex flex-wrap gap-1.5">
                            {item.hostAdminReviewTriggered ? (
                              <TextStatusPill tone="danger">
                                Cần quản trị viên xem xét
                              </TextStatusPill>
                            ) : null}
                            {item.listingSuspensionTriggered ? (
                              <TextStatusPill tone="warning">
                                Bị đình chỉ
                                {item.listingSuspendedUntil
                                  ? ` đến ${formatAdminDate(item.listingSuspendedUntil)}`
                                  : ""}
                              </TextStatusPill>
                            ) : null}
                            {!item.hostAdminReviewTriggered &&
                            !item.listingSuspensionTriggered ? (
                              <span className="text-xs text-[#6a6a6a]">
                                Dưới ngưỡng
                              </span>
                            ) : null}
                          </div>
                        </TableCell>
                        <TableCell>
                          {enumLabel(item.reasonCode) ?? "Chưa có"}
                        </TableCell>
                        <TableCell>{formatAdminDate(item.createdAt)}</TableCell>
                        <TableCell className="text-right">
                          <Button
                            variant="outline"
                            className="rounded-full"
                            disabled={item.status !== "ACTIVE"}
                            onClick={() => setPenaltyId(item.penaltyId)}
                          >
                            Chọn
                          </Button>
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              ) : null}
            </div>
          </AdminCard>

          <AdminCard className="h-fit">
            <div className="rounded-[14px] border border-[#ebebeb] bg-[#f7f7f7] p-5">
              <h2 className="text-base font-semibold text-[#222222]">
                Miễn phạt
              </h2>
              <p className="mt-2 text-sm leading-6 text-[#6a6a6a]">
                Việc miễn phạt cần có lý do và lượt phạt sẽ không còn tính vào
                ngưỡng.
              </p>
            </div>
            <div className="mt-5 space-y-4">
              {selectedPenalty ? (
                <div className="rounded-[14px] border border-[#ebebeb] bg-white p-4">
                  <div className="flex items-start justify-between gap-3">
                    <div>
                      <p className="font-semibold text-[#222222]">
                        Lượt phạt {shortCode(selectedPenalty.penaltyId)}
                      </p>
                      <p className="mt-1 text-sm text-[#6a6a6a]">
                        Chủ nhà {shortCode(selectedPenalty.hostId)} / Đặt phòng{" "}
                        {shortCode(selectedPenalty.bookingId)}
                      </p>
                    </div>
                    <TextStatusPill
                      tone={
                        selectedPenalty.status === "ACTIVE"
                          ? "danger"
                          : "neutral"
                      }
                    >
                      {selectedPenalty.status === "ACTIVE"
                        ? "Còn hiệu lực"
                        : enumLabel(selectedPenalty.status)}
                    </TextStatusPill>
                  </div>
                  <p className="mt-3 text-sm text-[#6a6a6a]">
                    {selectedPenalty.points} điểm, lý do:{" "}
                    {enumLabel(selectedPenalty.reasonCode) ?? "chưa có"}.
                  </p>
                </div>
              ) : (
                <AdminEmptyState
                  title="Chưa chọn lượt phạt"
                  description="Chọn một lượt phạt còn hiệu lực trong sổ trước khi miễn phạt."
                />
              )}
              <FieldLabel label="Lý do miễn phạt">
                <Textarea
                  value={reason}
                  onChange={(event) => setReason(event.target.value)}
                  placeholder="Lý do (bắt buộc)"
                  className="min-h-28 rounded-[8px]"
                />
              </FieldLabel>
              <Button
                onClick={submitWaive}
                disabled={!canSubmit || submitting}
                className="h-12 w-full rounded-[8px] bg-[#ff385c] text-white hover:bg-[#e00b41]"
              >
                {submitting ? "Đang gửi..." : "Miễn phạt"}
              </Button>
              {actionMessage ? (
                <p className="text-sm leading-6 text-[#6a6a6a]">
                  {actionMessage}
                </p>
              ) : null}
            </div>
          </AdminCard>
        </div>
      </div>
    </>
  );
}
