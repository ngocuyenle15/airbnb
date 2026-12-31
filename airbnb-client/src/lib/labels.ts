import { foldPlaceName } from "@/lib/search-destination";

/**
 * Vietnamese labels for values the backend stores in English. Only what is shown is translated:
 * the raw value must still be used in requests, URLs and comparisons.
 */
const ENUM_LABELS: Record<string, string> = {
  // Listing
  DRAFT: "Bản nháp",
  ACTIVE: "Đang hoạt động",
  INACTIVE: "Ngừng hoạt động",
  PENDING_APPROVAL: "Chờ duyệt",
  SUSPENDED: "Bị đình chỉ",
  APARTMENT: "Căn hộ",
  HOUSE: "Nhà",
  VILLA: "Biệt thự",
  CONDO: "Chung cư",
  TOWNHOUSE: "Nhà phố",
  COTTAGE: "Nhà đồng quê",
  BUNGALOW: "Bungalow",
  ENTIRE_PLACE: "Toàn bộ chỗ ở",
  PRIVATE_ROOM: "Phòng riêng",
  SHARED_ROOM: "Phòng chung",
  WEEKLY: "Theo tuần",
  MONTHLY: "Theo tháng",
  // Booking
  PENDING_PAYMENT: "Chờ thanh toán",
  EXPIRED: "Đã hết hạn",
  CONFIRMED: "Đã xác nhận",
  CHECKED_IN: "Đã nhận phòng",
  CHECKED_OUT: "Đã trả phòng",
  COMPLETED: "Hoàn tất",
  CANCELLED: "Đã hủy",
  CANCELLED_BY_GUEST: "Khách đã hủy",
  CANCELLED_BY_HOST: "Chủ nhà đã hủy",
  CANCELLED_BY_ADMIN: "Quản trị viên đã hủy",
  // Payment and refund
  PAYMENT_PENDING: "Chờ thanh toán",
  PAID: "Đã thanh toán",
  SUCCESS: "Thành công",
  PAYMENT_FAILED: "Thanh toán thất bại",
  PAYMENT_CANCELLED: "Thanh toán đã hủy",
  REFUND_PENDING: "Đang chờ hoàn tiền",
  PARTIALLY_REFUNDED: "Đã hoàn tiền một phần",
  REFUNDED: "Đã hoàn tiền",
  REFUND_FAILED: "Hoàn tiền thất bại",
  NOT_REFUNDED: "Không hoàn tiền",
  NONE: "Không có",
  PENDING: "Đang chờ",
  PROCESSING: "Đang xử lý",
  SENT: "Đã gửi",
  FAILED: "Thất bại",
  CANCELLATION_QUOTE: "Hủy phòng",
  COMPLAINT_DECISION: "Quyết định khiếu nại",
  ADMIN_FORCE_CANCELLATION: "Quản trị viên buộc hủy",
  PAYMENT: "Thanh toán",
  REFUND: "Hoàn tiền",
  // Payout
  PAYOUT: "Chi trả",
  PENDING_CHECKIN: "Chờ nhận phòng",
  SCHEDULED: "Đã lên lịch",
  RETRY: "Đang thử lại",
  REVERSED: "Đã đảo giao dịch",
  READY_FOR_SETTLEMENT: "Sẵn sàng quyết toán",
  SETTLED_EXTERNALLY: "Đã quyết toán",
  ON_HOLD: "Đang tạm giữ",
  ADJUSTMENT_REQUIRED: "Cần điều chỉnh",
  BANK: "Ngân hàng",
  BANK_TRANSFER: "Chuyển khoản ngân hàng",
  PENDING_VERIFICATION: "Chờ xác minh",
  VERIFIED: "Đã xác minh",
  REJECTED: "Đã từ chối",
  // Complaint
  WAITING_HOST_RESPONSE: "Chờ chủ nhà phản hồi",
  OPEN: "Đang mở",
  ESCALATED_TO_ADMIN: "Đã chuyển lên quản trị viên",
  RESOLVED: "Đã giải quyết",
  CLOSED: "Đã đóng",
  CANNOT_CHECK_IN: "Không thể nhận phòng",
  NOT_AS_DESCRIBED: "Không đúng mô tả",
  UNCLEAN: "Không sạch sẽ",
  MISSING_AMENITY: "Thiếu tiện nghi",
  SAFETY_ISSUE: "Vấn đề an toàn",
  REJECT: "Từ chối",
  RESOLVE_NO_REFUND: "Giải quyết không hoàn tiền",
  PARTIAL_REFUND: "Hoàn tiền một phần",
  FULL_REFUND: "Hoàn tiền toàn bộ",
  SUSPEND_LISTING: "Đình chỉ chỗ ở",
  // Host penalty
  WAIVED: "Đã miễn",
  PROPERTY_DAMAGE: "Chỗ ở bị hư hại",
  PERSONAL_EMERGENCY: "Việc khẩn cấp cá nhân",
  DOUBLE_BOOKING: "Trùng lịch đặt phòng",
  UNAVAILABLE: "Không còn trống",
  OTHER: "Khác",
  // User
  ADMIN: "Quản trị viên",
  HOST: "Chủ nhà",
  USER: "Người dùng",
  BLOCKED: "Đã chặn",
  MALE: "Nam",
  FEMALE: "Nữ",
  PREFER_NOT_TO_SAY: "Không muốn tiết lộ",
};

/** Label of a backend enum value; an unknown value is shown as is, without underscores. */
export function enumLabel(value: string): string;
export function enumLabel(value?: string | null): string | undefined;
export function enumLabel(value?: string | null) {
  if (!value) return undefined;
  const key = value.trim().toUpperCase();
  return Object.hasOwn(ENUM_LABELS, key)
    ? ENUM_LABELS[key]
    : value.replaceAll("_", " ");
}

const amenityKey = (name: string) => name.toLowerCase().replace(/[-_\s]+/g, "");

const AMENITY_LABELS = new Map(
  Object.entries({
    "Wi-Fi": "Wi-Fi",
    TV: "TV",
    Kitchen: "Bếp",
    Washer: "Máy giặt",
    Dryer: "Máy sấy",
    "Free parking": "Chỗ đỗ xe miễn phí",
    "Free parking on premises": "Chỗ đỗ xe miễn phí tại nơi ở",
    "Paid parking on premises": "Chỗ đỗ xe có thu phí tại nơi ở",
    "Air conditioning": "Điều hòa nhiệt độ",
    Heating: "Hệ thống sưởi",
    "Dedicated workspace": "Không gian riêng để làm việc",
    Pool: "Bể bơi",
    "Hot tub": "Bồn tắm nước nóng",
    Patio: "Sân hiên",
    "BBQ grill": "Lò nướng BBQ",
    "Outdoor dining area": "Khu vực ăn uống ngoài trời",
    "Fire pit": "Bếp đốt lửa trại",
    "Exercise equipment": "Thiết bị tập thể dục",
    Gym: "Phòng gym",
    Iron: "Bàn là",
    "Outdoor shower": "Vòi sen tắm ngoài trời",
    "Pool table": "Bàn bi-da",
    "Indoor fireplace": "Lò sưởi trong nhà",
    Piano: "Đàn piano",
    "Lake access": "Lối ra hồ",
    "Beach access": "Lối ra bãi biển",
    "Ski-in/ski-out": "Lối thẳng ra khu trượt tuyết",
    "Smoke alarm": "Máy báo khói",
    "First aid kit": "Bộ sơ cứu",
    "Fire extinguisher": "Bình chữa cháy",
    "Carbon monoxide alarm": "Máy phát hiện khí CO",
    "Ocean view": "Hướng biển",
    Breakfast: "Bữa sáng",
    Surfboard: "Ván lướt sóng",
    Bike: "Xe đạp",
    Balcony: "Ban công",
    "City view": "Hướng thành phố",
    "Mountain view": "Hướng núi",
    "Coffee maker": "Máy pha cà phê",
    Concierge: "Dịch vụ hỗ trợ khách",
    Fireplace: "Lò sưởi",
    Sauna: "Phòng xông hơi",
  }).map(([name, label]) => [amenityKey(name), label]),
);

export function amenityLabel(name: string): string;
export function amenityLabel(name?: string | null): string | undefined;
export function amenityLabel(name?: string | null) {
  if (!name) return undefined;
  return AMENITY_LABELS.get(amenityKey(name)) ?? name;
}

const PLACE_LABELS = new Map(
  [
    "Việt Nam",
    "Đà Nẵng",
    "Hồ Chí Minh",
    "Hà Nội",
    "Đà Lạt",
    "Huế",
    "Hải Phòng",
    "Cần Thơ",
    "Khánh Hòa",
    "Lâm Đồng",
    "An Giang",
    "Lai Châu",
    "Điện Biên",
    "Sơn La",
    "Lạng Sơn",
    "Quảng Ninh",
    "Thanh Hóa",
    "Nghệ An",
    "Hà Tĩnh",
    "Cao Bằng",
    "Tuyên Quang",
    "Lào Cai",
    "Thái Nguyên",
    "Phú Thọ",
    "Bắc Ninh",
    "Hưng Yên",
    "Ninh Bình",
    "Quảng Trị",
    "Quảng Ngãi",
    "Gia Lai",
    "Đắk Lắk",
    "Đồng Nai",
    "Tây Ninh",
    "Vĩnh Long",
    "Đồng Tháp",
    "Cà Mau",
  ].map((label) => [foldPlaceName(label), label]),
);

/** "Da Nang" -> "Đà Nẵng", "Vietnam" -> "Việt Nam"; any other place name is kept. */
export function placeLabel(name: string): string;
export function placeLabel(name?: string | null): string | null | undefined;
export function placeLabel(name?: string | null) {
  return name ? (PLACE_LABELS.get(foldPlaceName(name)) ?? name) : name;
}

/** "Đà Nẵng, Việt Nam"; missing parts are left out. */
export function placeText(...parts: Array<string | null | undefined>) {
  return parts
    .map((part) => placeLabel(part))
    .filter(Boolean)
    .join(", ");
}
