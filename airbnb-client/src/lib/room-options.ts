import type { RoomType } from "@/api/endpoints/listing";
import { enumLabel } from "@/lib/labels";

/** Room types a host can pick when creating or editing a listing. */
export const roomOptions: Array<{
  value: RoomType;
  label: string;
  description: string;
}> = [
  {
    value: "ENTIRE_PLACE",
    label: enumLabel("ENTIRE_PLACE"),
    description: "Khách được sử dụng riêng toàn bộ chỗ ở.",
  },
  {
    value: "PRIVATE_ROOM",
    label: enumLabel("PRIVATE_ROOM"),
    description: "Khách có phòng riêng và có thể dùng chung một số không gian.",
  },
  {
    value: "SHARED_ROOM",
    label: enumLabel("SHARED_ROOM"),
    description: "Khách ngủ trong không gian chung.",
  },
];
