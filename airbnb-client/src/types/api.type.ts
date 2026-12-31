import { isAxiosError } from "axios";
import { backendMessage } from "@/lib/backend-messages";

export interface ApiResponse<T> {
  success: boolean;
  message: string;
  data: T;
}

export interface ErrorResponse {
  message: string;
  errorCode: string;
  status: number;
  path: string;
  timestamp: string;
}

export function extractApiErrorMessage(
  error: unknown,
  fallback = "Đã xảy ra lỗi. Vui lòng thử lại.",
) {
  if (isAxiosError<ErrorResponse>(error)) {
    return backendMessage(error.response?.data?.message) || fallback;
  }

  return fallback;
}
