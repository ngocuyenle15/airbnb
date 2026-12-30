import type { AxiosProgressEvent, AxiosResponse } from "axios";
import apiClient from "../client";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;

// The API client's 20 s default is meant for JSON calls. A 5 MB photo on a slow uplink takes longer,
// and a client-side timeout would leave the file orphaned in storage.
export const UPLOAD_TIMEOUT_MS = 120_000;
// How many photos of one batch are sent at the same time.
export const UPLOAD_CONCURRENCY = 3;

export interface ImageUploadResponse {
  url: string;
  publicId?: string | null;
}

export interface ApiResponse<T> {
  success?: boolean;
  message?: string;
  data: T;
}

export const uploadAPI = {
  uploadImage: (
    token: string | null,
    file: File,
    folder = "airbnb/listings/photos",
    onUploadProgress?: (progressEvent: AxiosProgressEvent) => void,
  ): Promise<AxiosResponse<ApiResponse<ImageUploadResponse>>> => {
    const formData = new FormData();
    formData.append("file", file);
    formData.append("folder", folder);

    return apiClient.post(`${prefix}/users/uploads/images`, formData, {
      headers: {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        "Content-Type": "multipart/form-data",
      },
      timeout: UPLOAD_TIMEOUT_MS,
      onUploadProgress,
    });
  },
};

export default uploadAPI;
