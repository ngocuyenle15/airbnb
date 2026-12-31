import type { AxiosRequestConfig, AxiosResponse } from "axios";
import type { CancellationPolicyCode } from "@/lib/cancellation-policy";
import apiClient from "../client";
import { authStorage } from "@/lib/auth-storage";

const prefix = process.env.NEXT_PUBLIC_PREFIX as string;
type PublicRequestConfig = AxiosRequestConfig & {
  _skipAuth?: boolean;
  _skipAuthRefresh?: boolean;
};
const publicRequest: PublicRequestConfig = {
  _skipAuth: true,
  _skipAuthRefresh: true,
};

export type PropertyType =
  | "APARTMENT"
  | "HOUSE"
  | "VILLA"
  | "CONDO"
  | "TOWNHOUSE"
  | "COTTAGE"
  | "BUNGALOW";

export type RoomType = "ENTIRE_PLACE" | "PRIVATE_ROOM";

export type ListingStatus =
  | "DRAFT"
  | "ACTIVE"
  | "INACTIVE"
  | "PENDING_APPROVAL"
  | "SUSPENDED";

export interface HomeListingCardResponse {
  listingId: string;
  title: string;
  city: string;
  state?: string;
  country: string;
  coverImageUrl: string;
  basePrice: number;
  rating: number;
  currency: string;
  maxGuests: number;
  instantBook?: boolean;
  instantBooks?: boolean;
}

export interface HomeSectionResponse {
  sectionKey: string;
  title: string;
  city: string;
  state?: string;
  country?: string;
  viewAllHref?: string;
  hasMore?: boolean;
  listings: HomeListingCardResponse[];
}

export interface ApiResponse<T> {
  code?: number;
  message?: string;
  data?: T;
  result?: T;
}

export interface ListingPhotoResponse {
  photoId: string;
  listingId: string;
  photoUrl: string;
  caption?: string;
  displayOrder?: number;
  isCover?: boolean;
  uploadedAt?: string;
}

export interface ListingPricingResponse {
  pricingId?: string;
  listingId?: string;
  basePrice: number;
  currency: string;
  cleaningFee: number;
  serviceFeePercentage: number;
  weekendPrice?: number;
  weeklyDiscount?: number;
  monthlyDiscount?: number;
}

export interface ListingPriceQuoteResponse {
  basePrice: number;
  discount?: number | null;
  discountType?: string | null;
  cleaningFee: number;
  serviceFee: number;
  totalPrice: number;
  nightlyPrices?: Array<{ date: string; price: number }>;
}

export interface HouseRulesResponse {
  ruleId?: string;
  listingId?: string;
  checkInFrom?: string;
  checkInTo?: string;
  checkOutTime?: string;
  smokingAllowed?: boolean;
  petsAllowed?: boolean;
  partiesAllowed?: boolean;
  childrenAllowed?: boolean;
  additionalRules?: string;
}

export interface ListingAccessInfoResponse {
  accessInfoId?: string;
  listingId?: string;
  wifiPassword?: string | null;
  entryCode?: string | null;
  smartLockInstructions?: string | null;
  keyPickupInstructions?: string | null;
  checkInGuide?: ListingGuideStep[];
}

export interface ListingGuideStep {
  guideStepId?: string;
  stepNumber?: number;
  title: string;
  description: string;
  imageUrl?: string | null;
}

export interface AmenityResponse {
  amenityId: string;
  name: string;
  category: string;
}

export interface AvailabilityResponse {
  availabilityId: string;
  listingId: string;
  date: string;
  isAvailable: boolean;
  minNights?: number | null;
  /** null or missing = no limit. */
  maxNights?: number | null;
}

export interface ListingResponse {
  listingId: string;
  hostId: string;
  title: string;
  description: string;
  propertyType: PropertyType;
  roomType: RoomType;
  numBedrooms: number;
  numBeds: number;
  numBathrooms: number;
  maxGuests: number;
  address: string;
  city: string;
  state?: string;
  country: string;
  postalCode?: string;
  latitude: number;
  longitude: number;
  status: ListingStatus;
  instantBook?: boolean;
  cancellationPolicyCode?: CancellationPolicyCode;
  checkInStartTime?: string;
  checkInEndTime?: string;
  checkOutTime?: string;
  photos?: ListingPhotoResponse[];
  amenities?: AmenityResponse[];
  pricing?: ListingPricingResponse;
  houseRules?: HouseRulesResponse;
  createdAt?: string;
  updatedAt?: string;
  host?: ListingHostResponse;
}

export interface ListingHostResponse {
  userId?: string;
  keycloakUserId?: string;
  fullName?: string;
  avatarUrl?: string;
  superHost?: boolean;
  joinedAt?: string;
}

export interface ListingItemResponse {
  id: string;
  title: string;
  thumbnailUrl?: string;
  city?: string;
  country?: string;
  propertyType?: PropertyType;
  status?: ListingStatus;
  createdAt?: string;
  basePrice?: number;
  currency?: string;
  shortFeatures?: string;
  avgRating?: number;
  reviewCount?: number;
}

export interface PageResponse<T> {
  content?: T[];
  items?: T[];
  page?: number;
  size?: number;
  totalElements?: number;
  totalPages?: number;
}

export interface ListingMutationPayload {
  title: string;
  description: string;
  propertyType: PropertyType;
  roomType: RoomType;
  numBedrooms: number;
  numBeds: number;
  numBathrooms: number;
  maxGuests: number;
  address: string;
  city: string;
  state?: string;
  country: string;
  postalCode?: string;
  latitude: number;
  longitude: number;
  instantBook?: boolean;
  cancellationPolicyCode?: CancellationPolicyCode;
  checkInStartTime: string;
  checkInEndTime?: string;
  checkOutTime: string;
}

export interface ListingSearchFilterPayload {
  keyword?: string;
  city?: string;
  state?: string;
  country?: string;
  guests?: number;
  minBedrooms?: number;
  minBeds?: number;
  minBathrooms?: number;
  minPrice?: number;
  maxPrice?: number;
  propertyTypes?: PropertyType[];
  roomTypes?: RoomType[];
  instantBook?: boolean;
  amenityIds?: string[];
  amenityNames?: string[];
  latitude?: number;
  longitude?: number;
  radiusKm?: number;
  checkIn?: string;
  checkOut?: string;
  sortBy?: string;
  limit?: number;
}

export interface ListingPricingPayload {
  basePrice: number;
  currency: string;
  cleaningFee?: number;
  // No serviceFeePercentage: the guest service fee is a platform setting the host cannot change
  // (B3). The server ignores it if sent.
  weekendPrice?: number;
  weeklyDiscount?: number;
  monthlyDiscount?: number;
}

export interface PriceSuggestionDraftPayload {
  roomType: RoomType;
  numBedrooms: number;
  numBeds: number;
  numBathrooms: number;
  maxGuests: number;
  latitude: number;
  longitude: number;
  address?: string;
  city?: string;
  state?: string;
  amenityNames?: string[];
  amenityIds?: string[];
}

export type ListingPriceSuggestionPayload = Partial<PriceSuggestionDraftPayload>;

export interface PriceSuggestionResponse {
  predictedPrice: number;
  suggestedPrice: number;
  minPrice: number;
  maxPrice: number;
  currency: string;
  mapePercent?: number;
  modelVersion?: string;
  distCenterKm?: number;
  resolvedSearchArea?: string;
  warnings?: string[];
}

export interface ListingPhotoPayload {
  photoUrl: string;
  caption?: string;
}

export interface HouseRulesPayload {
  checkInFrom: string;
  checkInTo: string;
  checkOutTime: string;
  smokingAllowed?: boolean;
  petsAllowed?: boolean;
  partiesAllowed?: boolean;
  childrenAllowed?: boolean;
  additionalRules?: string;
}

export interface ListingAccessInfoPayload {
  wifiPassword?: string | null;
  entryCode?: string | null;
  smartLockInstructions?: string | null;
  keyPickupInstructions?: string | null;
  checkInGuide?: Array<{
    guideStepId?: string;
    stepNumber?: number;
    title: string;
    description: string;
    imageUrl?: string | null;
  }>;
}

export interface AvailabilityPayload {
  date: string;
  isAvailable: boolean;
  minNights?: number;
  maxNights?: number;
  /** Removes the stored maximum: a missing maxNights only means "keep what is stored". */
  clearMaxNights?: boolean;
}

const getCurrentToken = (token: string | null) => {
  if (typeof window === "undefined") return token;

  return authStorage.getAccessToken() ?? token;
};

const withAuth = (token: string | null) => {
  const currentToken = getCurrentToken(token);

  return {
    headers: currentToken
      ? { Authorization: `Bearer ${currentToken}` }
      : undefined,
  };
};

export const unwrapApiData = <T>(payload: ApiResponse<T> | T): T => {
  if (payload && typeof payload === "object") {
    const response = payload as ApiResponse<T>;
    return (response.data ?? response.result ?? payload) as T;
  }

  return payload as T;
};

export const listingAPI = {
  getHomeSections: (
    limit?: number,
    token?: string | null,
  ): Promise<AxiosResponse<ApiResponse<HomeSectionResponse[]>>> => {
    return apiClient.get(`${prefix}/listings/sections`, {
      params: { limit },
      ...withAuth(token ?? null),
    });
  },

  getPublicHomeSections: (
    limit?: number,
  ): Promise<AxiosResponse<ApiResponse<HomeSectionResponse[]>>> => {
    return apiClient.get(`${prefix}/listings/sections`, {
      params: { limit },
      ...publicRequest,
    });
  },

  getRoomById: (
    id: string,
  ): Promise<AxiosResponse<ApiResponse<ListingResponse>>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(id)}`,
      publicRequest,
    );
  },

  /** Authenticated variant for the host/admin editor so DRAFT/INACTIVE/SUSPENDED listings load. */
  getHostListingById: (
    token: string,
    id: string,
  ): Promise<AxiosResponse<ApiResponse<ListingResponse>>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(id)}`,
      withAuth(token),
    );
  },

  getListingsByIds: async (
    listingIds: string[],
  ): Promise<AxiosResponse<ApiResponse<ListingResponse[]>>> => {
    const uniqueIds = Array.from(
      new Set(listingIds.map((id) => id?.trim()).filter(Boolean) as string[]),
    );
    if (uniqueIds.length <= 100) {
      return apiClient.post(
        `${prefix}/listings/batch`,
        { listingIds: uniqueIds },
        publicRequest,
      );
    }
    const chunks: string[][] = [];
    for (let i = 0; i < uniqueIds.length; i += 100) {
      chunks.push(uniqueIds.slice(i, i + 100));
    }
    const settled = await Promise.allSettled(
      chunks.map((chunk) =>
        apiClient.post<ApiResponse<ListingResponse[]>>(
          `${prefix}/listings/batch`,
          { listingIds: chunk },
          publicRequest,
        ),
      ),
    );
    const merged: ListingResponse[] = [];
    let firstSuccess: AxiosResponse<ApiResponse<ListingResponse[]>> | null =
      null;
    for (const result of settled) {
      if (result.status === "fulfilled") {
        if (!firstSuccess) firstSuccess = result.value;
        const rows = unwrapApiData(result.value.data);
        if (Array.isArray(rows)) merged.push(...rows);
      }
    }
    if (!firstSuccess) {
      const firstRejection = settled.find((r) => r.status === "rejected");
      throw firstRejection?.status === "rejected"
        ? firstRejection.reason
        : new Error("Không thể tải danh sách chỗ ở");
    }
    return {
      ...firstSuccess,
      data: {
        ...firstSuccess.data,
        data: merged,
      },
    };
  },

  getAllListings: (): Promise<
    AxiosResponse<ApiResponse<ListingResponse[]>>
  > => {
    return apiClient.get(`${prefix}/listings`, publicRequest);
  },

  getAmenities: (): Promise<AxiosResponse<ApiResponse<AmenityResponse[]>>> => {
    return apiClient.get(`${prefix}/amenities`, publicRequest);
  },

  searchListings: (params: {
    state?: string;
    country?: string;
    maxGuests?: number;
    minPrice?: number;
    maxPrice?: number;
    latitude?: number;
    longitude?: number;
    radius?: number;
    checkIn?: string;
    checkOut?: string;
  }): Promise<AxiosResponse<ApiResponse<ListingResponse[]>>> => {
    return apiClient.get(`${prefix}/listings/search`, {
      params,
      ...publicRequest,
    });
  },

  searchListingsWithFilters: (
    payload: ListingSearchFilterPayload,
  ): Promise<AxiosResponse<ApiResponse<ListingResponse[]>>> => {
    return apiClient.post(`${prefix}/listings/search/filter`, payload, {
      ...publicRequest,
    });
  },

  getPriceQuote: (
    listingId: string,
    checkIn: string,
    checkOut: string,
  ): Promise<AxiosResponse<ListingPriceQuoteResponse>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(listingId)}/price-quote`,
      {
        params: { checkIn, checkOut },
        ...publicRequest,
      },
    );
  },

  getListingDetail: (
    id: string,
    params: {
      checkIn: string;
      checkOut: string;
      adults?: number;
      children?: number;
      infants?: number;
      pets?: number;
    },
  ): Promise<AxiosResponse<any>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(id)}/detail`,
      {
        params,
        ...publicRequest,
      },
    );
  },

  getListingsByHost: (
    hostId: string,
    params?: {
      status?: ListingStatus;
      keyword?: string;
      page?: number;
      size?: number;
    },
  ): Promise<
    AxiosResponse<
      PageResponse<ListingItemResponse> | ApiResponse<ListingResponse[]>
    >
  > => {
    return apiClient.get(
      `${prefix}/listings/host/${encodeURIComponent(hostId)}/paginated`,
      {
        params,
      },
    );
  },

  createListing: (
    token: string | null,
    payload: ListingMutationPayload,
  ): Promise<AxiosResponse<ApiResponse<ListingResponse>>> => {
    return apiClient.post(`${prefix}/listings`, payload, withAuth(token));
  },

  updateListing: (
    token: string | null,
    listingId: string,
    payload: Partial<ListingMutationPayload>,
  ): Promise<AxiosResponse<ApiResponse<ListingResponse>>> => {
    return apiClient.put(
      `${prefix}/listings/${encodeURIComponent(listingId)}`,
      payload,
      withAuth(token),
    );
  },

  deleteListing: (
    token: string | null,
    listingId: string,
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.delete(
      `${prefix}/listings/${encodeURIComponent(listingId)}`,
      withAuth(token),
    );
  },

  activateListing: (
    token: string | null,
    listingId: string,
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.patch(
      `${prefix}/listings/${encodeURIComponent(listingId)}/activate`,
      {},
      withAuth(token),
    );
  },

  deactivateListing: (
    token: string | null,
    listingId: string,
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.patch(
      `${prefix}/listings/${encodeURIComponent(listingId)}/deactivate`,
      {},
      withAuth(token),
    );
  },

  savePricing: (
    token: string | null,
    listingId: string,
    payload: ListingPricingPayload,
  ): Promise<AxiosResponse<ApiResponse<ListingPricingResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/pricing`,
      payload,
      withAuth(token),
    );
  },

  suggestPriceForDraft: (
    token: string | null,
    payload: PriceSuggestionDraftPayload,
  ): Promise<AxiosResponse<ApiResponse<PriceSuggestionResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/pricing/suggest`,
      payload,
      withAuth(token),
    );
  },

  suggestPriceForListing: (
    token: string | null,
    listingId: string,
    payload?: ListingPriceSuggestionPayload,
  ): Promise<AxiosResponse<ApiResponse<PriceSuggestionResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/pricing/suggest`,
      payload ?? {},
      withAuth(token),
    );
  },

  addPhoto: (
    token: string | null,
    listingId: string,
    payload: ListingPhotoPayload,
  ): Promise<AxiosResponse<ApiResponse<ListingPhotoResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/photos`,
      payload,
      withAuth(token),
    );
  },

  deletePhoto: (
    token: string | null,
    listingId: string,
    photoId: string,
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.delete(
      `${prefix}/listings/${encodeURIComponent(listingId)}/photos/${encodeURIComponent(photoId)}`,
      withAuth(token),
    );
  },

  setCoverPhoto: (
    token: string | null,
    listingId: string,
    photoId: string,
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.patch(
      `${prefix}/listings/${encodeURIComponent(listingId)}/photos/${encodeURIComponent(photoId)}/set-cover`,
      {},
      withAuth(token),
    );
  },

  saveHouseRules: (
    token: string | null,
    listingId: string,
    payload: HouseRulesPayload,
  ): Promise<AxiosResponse<ApiResponse<HouseRulesResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/house-rules`,
      payload,
      withAuth(token),
    );
  },

  /**
   * Host-only access info (wifi, entry code, check-in guide). The public listing endpoint never
   * returns it, so the editor must load it from here before allowing a save (B2). Answers 404 when
   * the listing has no access info yet.
   */
  getAccessInfo: (
    token: string | null,
    listingId: string,
  ): Promise<AxiosResponse<ApiResponse<ListingAccessInfoResponse>>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(listingId)}/access-info`,
      withAuth(token),
    );
  },

  saveAccessInfo: (
    token: string | null,
    listingId: string,
    payload: ListingAccessInfoPayload,
  ): Promise<AxiosResponse<ApiResponse<ListingAccessInfoResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/access-info`,
      payload,
      withAuth(token),
    );
  },

  updateListingAmenities: (
    token: string | null,
    listingId: string,
    amenityIds: string[],
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.put(
      `${prefix}/listings/${encodeURIComponent(listingId)}/amenities`,
      amenityIds,
      withAuth(token),
    );
  },

  updateListingAmenityNames: (
    token: string | null,
    listingId: string,
    amenityNames: string[],
  ): Promise<AxiosResponse<ApiResponse<null>>> => {
    return apiClient.put(
      `${prefix}/listings/${encodeURIComponent(listingId)}/amenities/names`,
      amenityNames,
      withAuth(token),
    );
  },

  saveAvailability: (
    token: string | null,
    listingId: string,
    payload: AvailabilityPayload,
  ): Promise<AxiosResponse<ApiResponse<AvailabilityResponse>>> => {
    return apiClient.post(
      `${prefix}/listings/${encodeURIComponent(listingId)}/availability`,
      payload,
      withAuth(token),
    );
  },

  checkAvailability: (
    listingId: string,
    params: {
      startDate: string;
      endDate: string;
    },
  ): Promise<AxiosResponse<ApiResponse<boolean>>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(listingId)}/availability/check`,
      {
        params,
        ...publicRequest,
      },
    );
  },

  getAvailability: (
    listingId: string,
    params: {
      startDate: string;
      endDate: string;
    },
    token?: string | null,
  ): Promise<AxiosResponse<ApiResponse<AvailabilityResponse[]>>> => {
    return apiClient.get(
      `${prefix}/listings/${encodeURIComponent(listingId)}/availability`,
      token
        ? {
            params,
            ...withAuth(token),
          }
        : {
            params,
            ...publicRequest,
          },
    );
  },
};

export default listingAPI;
