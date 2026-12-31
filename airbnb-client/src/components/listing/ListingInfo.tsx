import {
  Calendar,
  MapPin,
  ShieldCheck,
  Sparkles,
  Zap,
} from "lucide-react";
import {
  findCancellationPolicyDetail,
  UNCONFIRMED_CANCELLATION_POLICY_TEXT,
} from "@/lib/cancellation-policy";
import { enumLabel } from "@/lib/labels";

interface ListingData {
  propertyType?: string | null;
  roomType?: string | null;
  instantBook?: boolean;
  numBedrooms: number;
  numBeds: number;
  numBathrooms: number;
  maxGuests: number;
  description: string;
  cancellationPolicyCode?: string;
}

const formatRoomTypePrefix = (roomType?: string | null) => {
  switch (roomType) {
    case "PRIVATE_ROOM":
      return "Phòng riêng tại";
    case "SHARED_ROOM":
      return "Phòng chung tại";
    case "ENTIRE_PLACE":
    default:
      return "Toàn bộ";
  }
};

export function ListingInfo({
  data,
  hostName,
}: {
  data: ListingData;
  hostName?: string | null;
}) {
  const rawPropertyType = (data.propertyType ?? "").trim();
  const displayPropertyType = rawPropertyType
    ? enumLabel(rawPropertyType).toLowerCase()
    : "chỗ ở";
  const roomTypePrefix = formatRoomTypePrefix(data.roomType);
  const cancellationPolicy = findCancellationPolicyDetail(
    data.cancellationPolicyCode,
  );
  const hasHostName = Boolean(hostName?.trim());

  return (
    <div className="space-y-8">
      <div className="space-y-3">
        <p className="text-xs font-semibold uppercase tracking-[0.18em] text-[#ff385c]">
          Giới thiệu về chỗ ở này
        </p>
        <h2 className="text-[22px] font-semibold tracking-tight text-[#222222] sm:text-[26px]">
          {hasHostName
            ? `${roomTypePrefix} ${displayPropertyType}. Chủ nhà: ${hostName?.trim()}`
            : `${roomTypePrefix} ${displayPropertyType}`}
        </h2>
        <div className="flex flex-wrap gap-x-4 gap-y-2 text-sm text-zinc-600">
          <span>{data.maxGuests} khách</span>
          <span>{data.numBedrooms} phòng ngủ</span>
          <span>{data.numBeds} giường</span>
          <span>{data.numBathrooms} phòng tắm</span>
        </div>
      </div>
      <hr className="border-[#ebebeb]" />

      <div
        className={`grid gap-5 ${
          data.instantBook ? "sm:grid-cols-3" : "sm:grid-cols-2"
        }`}
      >
        {data.instantBook ? (
          <div className="rounded-[16px] bg-[#f7f7f7] p-4">
            <Zap className="h-6 w-6 text-[#222222]" />
            <div>
              <h4 className="mt-3 text-sm font-semibold text-[#222222]">
                Đặt ngay
              </h4>
              <p className="mt-1 text-sm leading-6 text-zinc-500">
                Đặt phòng ngay mà không cần chờ chủ nhà phê duyệt.
              </p>
            </div>
          </div>
        ) : null}

        <div className="rounded-[16px] bg-[#f7f7f7] p-4">
          <ShieldCheck className="h-6 w-6 text-[#ff385c]" />
          <div>
            <h4 className="mt-3 text-sm font-semibold text-[#222222]">
              AirCover
            </h4>
            <p className="mt-1 text-sm leading-6 text-zinc-500">
              Mọi lượt đặt phòng đều được bảo vệ miễn phí trong trường hợp chủ
              nhà hủy, thông tin chỗ ở không chính xác và những vấn đề khác như
              trục trặc khi nhận phòng.
            </p>
          </div>
        </div>

        <div className="rounded-[16px] bg-[#f7f7f7] p-4">
          <Calendar className="h-6 w-6 text-[#222222]" />
          <div>
            <h4 className="mt-3 text-sm font-semibold text-[#222222]">
              {cancellationPolicy
                ? `Chính sách hủy: ${cancellationPolicy.label}`
                : "Chính sách hủy"}
            </h4>
            <p className="mt-1 text-sm leading-6 text-zinc-500">
              {/* S8: never guess a (generous) policy when the listing has none. */}
              {cancellationPolicy?.summary ??
                UNCONFIRMED_CANCELLATION_POLICY_TEXT}
            </p>
            <ul className="mt-2 space-y-1 text-sm leading-5 text-zinc-500">
              {(cancellationPolicy?.rules ?? []).map((rule) => (
                <li key={rule} className="flex gap-2">
                  <span className="mt-2 size-1 shrink-0 rounded-full bg-zinc-400" />
                  <span>{rule}</span>
                </li>
              ))}
            </ul>
          </div>
        </div>
      </div>

      <hr className="border-[#ebebeb]" />

      <div className="space-y-3">
        <div className="flex items-center gap-2">
          <Sparkles className="h-4 w-4 text-[#ff385c]" />
          <h3 className="text-sm font-semibold uppercase tracking-[0.16em] text-zinc-500">
            Mô tả
          </h3>
        </div>
        <p className="whitespace-pre-line text-[15px] leading-7 text-zinc-700">
          {data.description ||
            "Chào mừng bạn đến với chỗ ở xinh đẹp của chúng tôi. Hãy tận hưởng kỳ nghỉ tuyệt vời với đầy đủ tiện nghi hiện đại."}
        </p>
      </div>

      <div className="flex items-center gap-2 text-sm text-zinc-500">
        <MapPin className="h-4 w-4 text-[#ff385c]" />
        <span>
          Khách yêu thích vị trí này vì vừa thuận tiện đi lại vừa riêng tư.
        </span>
      </div>
    </div>
  );
}
