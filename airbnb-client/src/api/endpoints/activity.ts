import type { AxiosResponse } from "axios";
import apiClient from "../client";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;

export type ActivityEventType = "VIEW" | "CLICK" | "WISHLIST" | "BOOKING";

export interface ActivityRequest {
  eventType: ActivityEventType;
}

export interface ActivityResponse {
  id?: string;
  message?: string;
}

export const activityAPI = {
  recordActivity: (
    listingId: string,
    payload: ActivityRequest,
  ): Promise<AxiosResponse<ActivityResponse>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/activity`,
      payload,
    );
  },
};

export default activityAPI;
