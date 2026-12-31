import type { LucideIcon } from "lucide-react";
import {
  BadgeDollarSign,
  Clock3,
  MapPin,
  MessagesSquare,
  ShieldCheck,
  Sparkles,
} from "lucide-react";

export type RatingCategoryKey =
  | "cleanliness"
  | "accuracy"
  | "checkIn"
  | "communication"
  | "location"
  | "value";

export interface RatingCategoryConfig {
  key: RatingCategoryKey;
  label: string;
  icon: LucideIcon;
}

export const ratingCategoryConfig: RatingCategoryConfig[] = [
  { key: "cleanliness", label: "Mức độ sạch sẽ", icon: Sparkles },
  { key: "accuracy", label: "Độ chính xác", icon: ShieldCheck },
  { key: "checkIn", label: "Nhận phòng", icon: Clock3 },
  { key: "communication", label: "Giao tiếp", icon: MessagesSquare },
  { key: "location", label: "Vị trí", icon: MapPin },
  { key: "value", label: "Giá trị", icon: BadgeDollarSign },
];
