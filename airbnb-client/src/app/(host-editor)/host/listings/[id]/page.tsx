"use client";

import {
  ArrowLeft,
  Bath,
  BedDouble,
  CalendarDays,
  Camera,
  Check,
  CircleDollarSign,
  Clock,
  Home,
  ImagePlus,
  KeyRound,
  ListChecks,
  Loader2,
  MapPin,
  Minus,
  Pencil,
  Plus,
  Power,
  PowerOff,
  ShieldCheck,
  Sparkles,
  Trash2,
  Users,
  Wifi,
  X,
} from "lucide-react";
import { isAxiosError } from "axios";
import { format } from "date-fns";
import Image from "next/image";
import { useParams, useRouter, useSearchParams } from "next/navigation";
import {
  type ElementType,
  type FormEvent,
  Suspense,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { useSelector } from "react-redux";
import {
  type AmenityResponse,
  type AvailabilityPayload,
  type HouseRulesPayload,
  type HouseRulesResponse,
  type ListingAccessInfoPayload,
  type ListingAccessInfoResponse,
  type ListingMutationPayload,
  type ListingPhotoResponse,
  type ListingPricingPayload,
  type ListingResponse,
  listingAPI,
  type PropertyType,
  type RoomType,
  unwrapApiData,
} from "@/api/endpoints/listing";
import { UPLOAD_CONCURRENCY, uploadAPI } from "@/api/endpoints/upload";
import AmenityPicker from "@/components/listing/AmenityPicker";
import LocationPickerMap from "@/components/listing/LocationPickerMap";
import SmartPriceSuggestionCard from "@/components/listing/SmartPriceSuggestionCard";
import { formatPrice } from "@/contants";
import { buildAvailabilityPayload } from "@/lib/availability-payload";
import { CANCELLATION_POLICY_DETAILS } from "@/lib/cancellation-policy";
import { hasRealmRole, parseJwt } from "@/lib/jwt";
import {
  describePhotoFailures,
  PHOTO_ACCEPT,
  type PhotoRejection,
  splitValidPhotos,
} from "@/lib/photo-upload";
import { buildPricingPayload } from "@/lib/listing-pricing";
import { settleWithConcurrency } from "@/lib/settle-with-concurrency";
import type { RootState } from "@/store";
import { enumLabel, placeText } from "@/lib/labels";
import { extractApiErrorMessage } from "@/types/api.type";
import { roomOptions } from "@/lib/room-options";

type PanelKey =
  | "title"
  | "property"
  | "location"
  | "photos"
  | "amenities"
  | "pricing"
  | "rules"
  | "access"
  | "availability";

const propertyTypes: PropertyType[] = [
  "APARTMENT",
  "HOUSE",
  "VILLA",
  "CONDO",
  "TOWNHOUSE",
  "COTTAGE",
  "BUNGALOW",
];

const cancellationPolicyOptions = Object.values(CANCELLATION_POLICY_DETAILS);

const houseRuleOptions = [
  { field: "partiesAllowed", label: "Cho phép tổ chức sự kiện" },
  {
    field: "smokingAllowed",
    label: "Cho phép hút thuốc, thuốc lá điện tử",
  },
  { field: "petsAllowed", label: "Cho phép thú cưng" },
  { field: "childrenAllowed", label: "Cho phép trẻ em" },
] as const;

const SETUP_STEP_HINTS: Record<
  string,
  { label: string; hint: string; panel: PanelKey | null }
> = {
  amenities: {
    label: "Tiện nghi",
    hint: "Chọn tiện nghi và lưu lại, sau đó kích hoạt chỗ ở.",
    panel: "amenities",
  },
  pricing: {
    label: "Giá",
    hint: "Đặt giá mỗi đêm và lưu lại, sau đó kích hoạt chỗ ở.",
    panel: "pricing",
  },
  photos: {
    label: "Ảnh",
    hint: "Thêm ít nhất một ảnh, sau đó kích hoạt chỗ ở.",
    panel: "photos",
  },
  rules: {
    label: "Nội quy nhà",
    hint: "Lưu giờ nhận phòng và nội quy nhà, sau đó kích hoạt chỗ ở.",
    panel: "rules",
  },
  activate: {
    label: "Kích hoạt",
    hint: "Mọi thông tin đã được lưu; hãy nhấn Kích hoạt để đăng chỗ ở.",
    panel: null,
  },
  unknown: {
    label: "chưa xác định",
    hint: "Xem lại từng mục, sau đó kích hoạt chỗ ở.",
    panel: null,
  },
};

// Tabs for screens below lg, where the aside navigation is hidden. Mirrors the aside entries;
// the legacy "details" panel is not listed because it renders inside a hidden block.
const panels: Array<{ key: PanelKey; label: string; icon: ElementType }> = [
  { key: "photos", label: "Ảnh chỗ ở", icon: Camera },
  { key: "title", label: "Tiêu đề", icon: Pencil },
  { key: "property", label: "Loại chỗ ở", icon: Home },
  { key: "pricing", label: "Giá", icon: CircleDollarSign },
  { key: "availability", label: "Lịch trống", icon: CalendarDays },
  { key: "amenities", label: "Tiện nghi", icon: Sparkles },
  { key: "location", label: "Vị trí", icon: MapPin },
  { key: "rules", label: "Nội quy nhà", icon: ShieldCheck },
  { key: "access", label: "Thông tin vào nhà", icon: KeyRound },
];

const fallbackPreview =
  "https://images.unsplash.com/photo-1505693416388-ac5ce068fe85?q=80&w=1400&auto=format&fit=crop";

const softShadow =
  "shadow-[0_0_0_1px_rgba(0,0,0,0.02),0_2px_6px_rgba(0,0,0,0.04),0_4px_8px_rgba(0,0,0,0.1)]";

const inputClass =
  "mt-2 h-14 w-full rounded-lg border border-[#dddddd] px-4 text-base text-[#222222] outline-none transition focus:border-2 focus:border-[#222222]";

const textareaClass =
  "mt-2 w-full rounded-lg border border-[#dddddd] px-4 py-3 text-base text-[#222222] outline-none transition focus:border-2 focus:border-[#222222]";

const optionClass = (active: boolean) =>
  `border px-5 text-left transition ${
    active
      ? "border-[#222222] bg-[#f7f7f7]"
      : "border-[#dddddd] bg-white hover:border-[#222222]"
  }`;

function hasValidCheckInWindow(form: ListingMutationPayload) {
  return (
    !form.checkInEndTime ||
    (!!form.checkInStartTime && form.checkInStartTime < form.checkInEndTime)
  );
}

const defaultPricing: ListingPricingPayload = {
  // VNPAY settles VND only: a listing priced in USD could never be checked out.
  basePrice: 500_000,
  currency: "VND",
  cleaningFee: 0,
  // Empty = no weekend price (sent as 0, which the backend treats as unset).
  weekendPrice: undefined,
  weeklyDiscount: 0,
  monthlyDiscount: 0,
};

const defaultRules: HouseRulesPayload = {
  checkInFrom: "14:00",
  checkInTo: "22:00",
  checkOutTime: "11:00",
  smokingAllowed: false,
  petsAllowed: false,
  partiesAllowed: false,
  childrenAllowed: true,
  additionalRules: "",
};

type GuideStepFormItem = NonNullable<
  ListingAccessInfoPayload["checkInGuide"]
>[number] & { _clientKey: string };

type AccessInfoFormState = Omit<ListingAccessInfoPayload, "checkInGuide"> & {
  checkInGuide: GuideStepFormItem[];
};

const defaultAccessInfo: AccessInfoFormState = {
  wifiPassword: "",
  entryCode: "",
  smartLockInstructions: "",
  keyPickupInstructions: "",
  checkInGuide: [],
};

function toAccessInfoForm(
  info: ListingAccessInfoResponse | null | undefined,
): AccessInfoFormState {
  return {
    wifiPassword: info?.wifiPassword ?? "",
    entryCode: info?.entryCode ?? "",
    smartLockInstructions: info?.smartLockInstructions ?? "",
    keyPickupInstructions: info?.keyPickupInstructions ?? "",
    checkInGuide: [...(info?.checkInGuide ?? [])]
      .sort((left, right) => (left.stepNumber ?? 0) - (right.stepNumber ?? 0))
      .map((step, index) => ({
        ...step,
        _clientKey: step.guideStepId ?? `loaded-step-${index}`,
      })),
  };
}

function toHouseRulesForm(
  houseRules?: HouseRulesResponse | null,
): HouseRulesPayload {
  return {
    ...defaultRules,
    ...houseRules,
    checkInFrom:
      houseRules?.checkInFrom?.slice(0, 5) || defaultRules.checkInFrom,
    checkInTo: houseRules?.checkInTo?.slice(0, 5) || defaultRules.checkInTo,
    checkOutTime:
      houseRules?.checkOutTime?.slice(0, 5) || defaultRules.checkOutTime,
  };
}

function toListingForm(listing: ListingResponse): ListingMutationPayload {
  return {
    title: listing.title ?? "",
    description: listing.description ?? "",
    propertyType: listing.propertyType ?? "APARTMENT",
    roomType: listing.roomType ?? "ENTIRE_PLACE",
    numBedrooms: listing.numBedrooms ?? 1,
    numBeds: listing.numBeds ?? 1,
    numBathrooms: listing.numBathrooms ?? 1,
    maxGuests: listing.maxGuests ?? 2,
    address: listing.address ?? "",
    city: listing.city ?? "",
    state: listing.state ?? "",
    country: listing.country ?? "Vietnam",
    postalCode: listing.postalCode ?? "",
    latitude: listing.latitude ?? 10.762622,
    longitude: listing.longitude ?? 106.660172,
    instantBook: true,
    cancellationPolicyCode: listing.cancellationPolicyCode ?? "FLEXIBLE",
    checkInStartTime: listing.checkInStartTime?.slice(0, 5) ?? "",
    checkInEndTime: listing.checkInEndTime?.slice(0, 5) ?? "",
    checkOutTime: listing.checkOutTime?.slice(0, 5) ?? "",
  };
}

function Field({
  label,
  children,
  wide = false,
}: {
  label: string;
  children: React.ReactNode;
  wide?: boolean;
}) {
  return (
    <div className={wide ? "md:col-span-2" : undefined}>
      <span className="text-sm font-medium text-[#222222]">{label}</span>
      {children}
    </div>
  );
}

function Stepper({
  label,
  value,
  min = 0,
  step = 1,
  icon: Icon,
  onChange,
}: {
  label: string;
  value: number;
  min?: number;
  step?: number;
  icon: ElementType;
  onChange: (value: number) => void;
}) {
  return (
    <div className="flex items-center justify-between border-b border-neutral-200 py-5 last:border-b-0">
      <div className="flex items-center gap-4">
        <span className="flex size-11 items-center justify-center rounded-full bg-[#f2f2f2]">
          <Icon className="size-5 text-[#222222]" />
        </span>
        <span className="text-base font-medium text-[#222222]">{label}</span>
      </div>
      <div className="flex items-center gap-4">
        <button
          type="button"
          onClick={() =>
            onChange(Math.max(min, Number((value - step).toFixed(1))))
          }
          disabled={value <= min}
          className="flex size-9 items-center justify-center rounded-full border border-[#dddddd] text-[#6a6a6a] transition hover:border-[#222222] disabled:opacity-30"
        >
          <Minus className="size-4" />
        </button>
        <span className="w-8 text-center text-base font-medium text-[#222222]">
          {value}
        </span>
        <button
          type="button"
          onClick={() => onChange(Number((value + step).toFixed(1)))}
          className="flex size-9 items-center justify-center rounded-full border border-[#dddddd] text-[#222222] transition hover:border-[#222222]"
        >
          +
        </button>
      </div>
    </div>
  );
}

function SaveButton({
  loading,
  disabled = false,
  children,
}: {
  loading: boolean;
  disabled?: boolean;
  children: React.ReactNode;
}) {
  return (
    <button
      type="submit"
      disabled={loading || disabled}
      aria-busy={loading}
      className="inline-flex h-12 items-center justify-center gap-2 rounded-lg bg-[#ff385c] px-6 text-sm font-medium text-white transition hover:bg-[#e00b41] disabled:bg-[#ffd1da]"
    >
      {loading ? <Loader2 className="size-4 animate-spin" /> : null}
      {children}
    </button>
  );
}

function EditListingPageContent() {
  const params = useParams<{ id: string }>();
  const listingId = params.id;
  const token = useSelector((state: RootState) => state.auth.token);
  const authStatus = useSelector((state: RootState) => state.auth.status);
  const router = useRouter();
  const isHost = useMemo(() => !!token && hasRealmRole(token, "HOST"), [token]);

  const [activePanel, setActivePanel] = useState<PanelKey>("photos");
  // Set by the create-listing flow when the listing exists but a later setup step failed.
  const searchParams = useSearchParams();
  const [setupIssueDismissed, setSetupIssueDismissed] = useState(false);
  const setupIssue =
    !setupIssueDismissed && searchParams.get("setup") === "incomplete"
      ? (SETUP_STEP_HINTS[searchParams.get("failed") ?? ""] ??
        SETUP_STEP_HINTS.unknown)
      : null;
  const [listing, setListing] = useState<ListingResponse | null>(null);
  const [form, setForm] = useState<ListingMutationPayload | null>(null);
  const [pricing, setPricing] = useState<ListingPricingPayload>(defaultPricing);
  const [rules, setRules] = useState<HouseRulesPayload>(defaultRules);
  const [accessInfo, setAccessInfo] =
    useState<AccessInfoFormState>(defaultAccessInfo);
  const nextGuideStepKeyRef = useRef(0);
  const [amenities, setAmenities] = useState<AmenityResponse[]>([]);
  const [selectedAmenityNames, setSelectedAmenityNames] = useState<string[]>(
    [],
  );
  const [photos, setPhotos] = useState<ListingPhotoResponse[]>([]);
  const [availability, setAvailability] = useState<AvailabilityPayload>({
    // Local calendar date: the UTC date is "yesterday" in Vietnam before 07:00.
    date: format(new Date(), "yyyy-MM-dd"),
    isAvailable: true,
    minNights: 1,
  });
  // The date whose maximum-nights field is meaningful (loaded or edited), see
  // buildAvailabilityPayload.
  const [maxNightsKnownFor, setMaxNightsKnownFor] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState("");
  // One mutation at a time. The ref is checked synchronously, so a double click (or a second
  // save started before React re-renders the disabled button) is ignored instead of sent twice.
  const savingRef = useRef("");
  const tryBeginSave = (key: string) => {
    if (savingRef.current) return false;
    savingRef.current = key;
    setSaving(key);
    return true;
  };
  const endSave = () => {
    savingRef.current = "";
    setSaving("");
  };
  // B2: access info is host-only and NOT part of the public listing payload, so it is loaded
  // separately. Saving is blocked until it has loaded, otherwise the empty form would overwrite
  // the stored wifi password, entry code and check-in guide.
  const [accessInfoStatus, setAccessInfoStatus] = useState<
    "loading" | "ready" | "error"
  >("loading");
  const [uploadingPhoto, setUploadingPhoto] = useState(false);
  const uploadLockRef = useRef(false);
  const [uploadProgress, setUploadProgress] = useState(0);
  const [uploadLabel, setUploadLabel] = useState("");
  const [error, setError] = useState("");
  const [success, setSuccess] = useState("");

  const coverPhoto = useMemo(
    () =>
      photos.find((photo) => photo.isCover)?.photoUrl ??
      photos[0]?.photoUrl ??
      fallbackPreview,
    [photos],
  );

  // Keyed on the user (JWT sub), not the token string: a silent token refresh must not reload
  // the form and wipe what the host is typing. The latest token is read from a ref.
  const tokenRef = useRef(token);
  tokenRef.current = token;
  const userSub = token ? (parseJwt(token)?.sub ?? null) : null;

  // Each listing fetch takes a new sequence number; a response is applied only if it is still the
  // latest, so an older (slower) response can never overwrite a newer one.
  const loadSeqRef = useRef(0);

  const loadListing = useCallback(async () => {
    const currentToken = tokenRef.current;
    if (!userSub || !currentToken) return;
    const seq = ++loadSeqRef.current;
    setLoading(true);
    setError("");
    try {
      const response = await listingAPI.getHostListingById(
        currentToken,
        listingId,
      );
      if (seq !== loadSeqRef.current) return;
      const nextListing = unwrapApiData(response.data);
      setListing(nextListing);
      setForm(toListingForm(nextListing));
      setPricing({
        ...defaultPricing,
        ...nextListing.pricing,
        currency: nextListing.pricing?.currency || defaultPricing.currency,
      });
      setRules(toHouseRulesForm(nextListing.houseRules));
      // accessInfo is intentionally NOT set here: the public payload never contains it and this
      // function re-runs after every save, which used to reset the access form to empty (B2).
      setSelectedAmenityNames(
        nextListing.amenities?.map((amenity) => amenity.name) ?? [],
      );
      setPhotos(nextListing.photos ?? []);
    } catch (fetchError: unknown) {
      if (seq !== loadSeqRef.current) return;
      setError(extractApiErrorMessage(fetchError, "Không thể tải chỗ ở."));
    } finally {
      if (seq === loadSeqRef.current) setLoading(false);
    }
  }, [listingId, userSub]);

  useEffect(() => {
    if (!userSub) return;
    void loadListing();
    return () => {
      loadSeqRef.current += 1;
    };
  }, [loadListing, userSub]);

  // Background refetch after a save whose API returns no data. It never toggles the full-page
  // `loading` state and never touches `form`, so unsaved edits in other panels survive; `apply`
  // updates only the state owned by the panel that was saved.
  const refreshListingSilently = useCallback(
    async (apply?: (nextListing: ListingResponse) => void) => {
      const currentToken = tokenRef.current;
      if (!currentToken) return;
      const seq = ++loadSeqRef.current;
      try {
        const response = await listingAPI.getHostListingById(
          currentToken,
          listingId,
        );
        if (seq !== loadSeqRef.current) return;
        const nextListing = unwrapApiData(response.data);
        setListing(nextListing);
        apply?.(nextListing);
      } catch {
        // The save itself succeeded; a failed background refresh only leaves slightly stale data.
      }
    },
    [listingId],
  );

  const loadAccessInfo = useCallback(
    async (signal?: AbortSignal) => {
      const currentToken = tokenRef.current;
      if (!userSub || !currentToken) return;
      setAccessInfoStatus("loading");
      try {
        const response = await listingAPI.getAccessInfo(
          currentToken,
          listingId,
        );
        if (signal?.aborted) return;
        setAccessInfo(toAccessInfoForm(unwrapApiData(response.data)));
        setAccessInfoStatus("ready");
      } catch (error: unknown) {
        if (signal?.aborted) return;
        if (isAxiosError(error) && error.response?.status === 404) {
          // No access info stored yet: an empty form is the real state.
          setAccessInfo(defaultAccessInfo);
          setAccessInfoStatus("ready");
          return;
        }
        setAccessInfoStatus("error");
      }
    },
    [listingId, userSub],
  );

  useEffect(() => {
    const controller = new AbortController();
    void loadAccessInfo(controller.signal);
    return () => controller.abort();
  }, [loadAccessInfo]);

  useEffect(() => {
    listingAPI
      .getAmenities()
      .then((response) => setAmenities(unwrapApiData(response.data)))
      .catch(() => setAmenities([]));
  }, []);

  useEffect(() => {
    if (!listingId || !availability.date) return;
    let active = true;
    const targetDate = availability.date;
    listingAPI
      .getAvailability(
        listingId,
        {
          startDate: targetDate,
          endDate: targetDate,
        },
        tokenRef.current,
      )
      .then((response) => {
        if (!active) return;
        const rows = unwrapApiData(response.data);
        const matched = Array.isArray(rows)
          ? (rows.find((row) => row.date === targetDate) ?? rows[0])
          : undefined;
        setMaxNightsKnownFor(targetDate);
        if (matched) {
          setAvailability((current) =>
            current.date === targetDate
              ? {
                  ...current,
                  isAvailable: matched.isAvailable,
                  minNights: matched.minNights ?? 1,
                  maxNights: matched.maxNights ?? undefined,
                }
              : current,
          );
        }
      })
      .catch(() => {
        // Keep current defaults when no persisted row exists or fetch fails.
      });

    return () => {
      active = false;
    };
  }, [listingId, availability.date]);

  // One timer at a time: an older timer must not clear a newer message, and none may fire after
  // unmount.
  const successTimerRef = useRef<number | null>(null);
  useEffect(
    () => () => {
      if (successTimerRef.current !== null) {
        window.clearTimeout(successTimerRef.current);
      }
    },
    [],
  );
  const flashSuccess = (message: string) => {
    setSuccess(message);
    if (successTimerRef.current !== null) {
      window.clearTimeout(successTimerRef.current);
    }
    successTimerRef.current = window.setTimeout(() => {
      successTimerRef.current = null;
      setSuccess("");
    }, 2500);
  };

  const updateForm = <K extends keyof ListingMutationPayload>(
    field: K,
    value: ListingMutationPayload[K],
  ) => {
    setForm((current) => (current ? { ...current, [field]: value } : current));
  };

  const handleSaveListing = async (event: FormEvent) => {
    event.preventDefault();
    if (!token || !form) return;

    if (!hasValidCheckInWindow(form)) {
      setError("Giờ bắt đầu nhận phòng phải trước giờ kết thúc nhận phòng.");
      return;
    }

    if (!tryBeginSave("listing")) return;
    setError("");
    try {
      const response = await listingAPI.updateListing(token, listingId, form);
      const nextListing = unwrapApiData(response.data);
      setListing(nextListing);
      setForm(toListingForm(nextListing));
      flashSuccess("Đã lưu thông tin chỗ ở.");
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể cập nhật chỗ ở."));
    } finally {
      endSave();
    }
  };

  const handleSavePricing = async (event: FormEvent) => {
    event.preventDefault();
    if (!token) return;

    // Sends only host-editable fields (`pricing` is seeded from the server response, which also
    // carries the platform-owned serviceFeePercentage, B3) and validates them like the backend.
    const built = buildPricingPayload(pricing);
    if (!built.ok) {
      setError(built.error);
      return;
    }

    if (!tryBeginSave("pricing")) return;
    setError("");
    try {
      const response = await listingAPI.savePricing(
        token,
        listingId,
        built.payload,
      );
      const savedPricing = unwrapApiData(response.data);
      setPricing({
        ...defaultPricing,
        ...savedPricing,
        currency: savedPricing.currency || defaultPricing.currency,
      });
      setListing((current) =>
        current ? { ...current, pricing: savedPricing } : current,
      );
      flashSuccess("Đã lưu giá.");
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể lưu giá."));
    } finally {
      endSave();
    }
  };

  const handleSaveRules = async (event: FormEvent) => {
    event.preventDefault();
    if (!token) return;

    if (!rules.checkInFrom || !rules.checkInTo || !rules.checkOutTime) {
      setError(
        "Cần nhập đủ giờ bắt đầu nhận phòng, giờ kết thúc nhận phòng và giờ trả phòng.",
      );
      return;
    }

    if (rules.checkInFrom >= rules.checkInTo) {
      setError("Giờ bắt đầu nhận phòng phải trước giờ kết thúc nhận phòng.");
      return;
    }

    if (!tryBeginSave("rules")) return;
    setError("");
    try {
      const response = await listingAPI.saveHouseRules(token, listingId, rules);
      const savedRules = unwrapApiData(response.data);
      const normalizedRules = toHouseRulesForm(savedRules);
      setRules(normalizedRules);

      const syncedForm = form
        ? {
            ...form,
            checkInStartTime: normalizedRules.checkInFrom,
            checkInEndTime: normalizedRules.checkInTo ?? "",
            checkOutTime: normalizedRules.checkOutTime,
          }
        : null;
      if (syncedForm) {
        setForm(syncedForm);
      }

      if (syncedForm && listing && syncedForm.maxGuests !== listing.maxGuests) {
        const listingResponse = await listingAPI.updateListing(
          token,
          listingId,
          syncedForm,
        );
        const nextListing = unwrapApiData(listingResponse.data);
        setListing({ ...nextListing, houseRules: savedRules });
        setForm(toListingForm(nextListing));
      } else {
        setListing((current) =>
          current
            ? {
                ...current,
                checkInStartTime: normalizedRules.checkInFrom,
                checkInEndTime: normalizedRules.checkInTo,
                checkOutTime: normalizedRules.checkOutTime,
                houseRules: savedRules,
              }
            : current,
        );
      }
      flashSuccess("Đã lưu nội quy nhà.");
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể lưu nội quy."));
    } finally {
      endSave();
    }
  };

  const handleSaveAccessInfo = async (event: FormEvent) => {
    event.preventDefault();
    if (!token) return;
    if (accessInfoStatus !== "ready") {
      setError(
        "Thông tin vào nhà chưa tải xong. Hãy tải lại trước khi lưu để không làm mất dữ liệu hiện có.",
      );
      return;
    }

    if (!tryBeginSave("access")) return;
    setError("");
    try {
      const response = await listingAPI.saveAccessInfo(token, listingId, {
        ...accessInfo,
        checkInGuide: (accessInfo.checkInGuide ?? []).map((step, index) => ({
          stepNumber: index + 1,
          title: step.title,
          description: step.description,
          imageUrl: step.imageUrl ?? "",
        })),
      });
      setAccessInfo(toAccessInfoForm(unwrapApiData(response.data)));
      flashSuccess("Đã lưu thông tin vào nhà.");
    } catch (error: unknown) {
      setError(extractApiErrorMessage(error, "Không thể lưu thông tin vào nhà."));
    } finally {
      endSave();
    }
  };

  const updateGuideStep = (
    index: number,
    field: "title" | "description" | "imageUrl",
    value: string,
  ) => {
    setAccessInfo((current) => ({
      ...current,
      checkInGuide: (current.checkInGuide ?? []).map((step, stepIndex) =>
        stepIndex === index ? { ...step, [field]: value } : step,
      ),
    }));
  };

  const addGuideStep = () => {
    const clientKey = `new-step-${++nextGuideStepKeyRef.current}`;
    setAccessInfo((current) => ({
      ...current,
      checkInGuide: [
        ...(current.checkInGuide ?? []),
        {
          _clientKey: clientKey,
          stepNumber: (current.checkInGuide?.length ?? 0) + 1,
          title: "",
          description: "",
          imageUrl: "",
        },
      ],
    }));
  };

  const removeGuideStep = (index: number) => {
    setAccessInfo((current) => ({
      ...current,
      checkInGuide: (current.checkInGuide ?? [])
        .filter((_, stepIndex) => stepIndex !== index)
        .map((step, stepIndex) => ({ ...step, stepNumber: stepIndex + 1 })),
    }));
  };

  const handleSaveAmenities = async (event: FormEvent) => {
    event.preventDefault();
    if (!token) return;

    if (!tryBeginSave("amenities")) return;
    setError("");
    try {
      await listingAPI.updateListingAmenityNames(
        token,
        listingId,
        selectedAmenityNames,
      );
      flashSuccess("Đã lưu tiện nghi.");
      void refreshListingSilently((nextListing) =>
        setSelectedAmenityNames(
          nextListing.amenities?.map((amenity) => amenity.name) ?? [],
        ),
      );
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể lưu tiện nghi."));
    } finally {
      endSave();
    }
  };

  const handleUploadPhotos = async (files?: FileList | null) => {
    if (!files?.length || !token) return;
    if (uploadLockRef.current) return;

    // Reject wrong types / oversized files before uploading anything.
    const { valid: selectedFiles, rejected } = splitValidPhotos(
      Array.from(files),
    );
    const failures: PhotoRejection[] = [...rejected];
    if (selectedFiles.length === 0) {
      setError(`Chưa tải được ảnh nào lên. ${describePhotoFailures(failures)}`);
      return;
    }

    uploadLockRef.current = true;
    const uploadedBytes = new Array(selectedFiles.length).fill(0);
    const totalBytes =
      selectedFiles.reduce((sum, file) => sum + file.size, 0) || 1;
    setUploadingPhoto(true);
    setUploadProgress(1);
    setUploadLabel(
      selectedFiles.length === 1
        ? `Đang tải lên ${selectedFiles[0].name}`
        : `Đang tải lên ${selectedFiles.length} ảnh`,
    );
    setError("");
    try {
      // Storage uploads run a few at a time; attaching to the listing runs sequentially in the
      // order the host selected, so photo order is deterministic.
      const uploadResults = await settleWithConcurrency(
        selectedFiles,
        UPLOAD_CONCURRENCY,
        async (file, index) => {
          const uploadResponse = await uploadAPI.uploadImage(
            token,
            file,
            undefined,
            (event) => {
              uploadedBytes[index] = Math.min(event.loaded, file.size);
              const totalUploaded = uploadedBytes.reduce(
                (sum, loaded) => sum + loaded,
                0,
              );
              setUploadProgress(
                Math.min(99, Math.round((totalUploaded / totalBytes) * 100)),
              );
            },
          );
          return uploadResponse.data.data.url;
        },
      );

      const uploadedPhotos: ListingPhotoResponse[] = [];
      for (const [index, result] of uploadResults.entries()) {
        const file = selectedFiles[index];
        if (result.status === "rejected") {
          failures.push({
            file,
            reason: extractApiErrorMessage(result.reason, "tải lên thất bại"),
          });
          continue;
        }
        try {
          const addResponse = await listingAPI.addPhoto(token, listingId, {
            photoUrl: result.value,
            caption: form?.title,
          });
          uploadedPhotos.push(unwrapApiData(addResponse.data));
        } catch (addError: unknown) {
          failures.push({
            file,
            reason: extractApiErrorMessage(addError, "không thể thêm"),
          });
        }
      }
      setUploadProgress(100);

      if (uploadedPhotos.length > 0) {
        setPhotos((current) => [...current, ...uploadedPhotos]);
        flashSuccess(
          uploadedPhotos.length === 1
            ? "Đã tải ảnh lên."
            : `Đã tải lên ${uploadedPhotos.length} ảnh.`,
        );
      }
      if (failures.length > 0) {
        setError(
          `${failures.length} ảnh chưa tải lên được${uploadedPhotos.length > 0 ? " (ảnh tải lên thành công vẫn được giữ lại)" : ""}. ${describePhotoFailures(failures)}`,
        );
      }
    } finally {
      uploadLockRef.current = false;
      setUploadingPhoto(false);
      setUploadProgress(0);
      setUploadLabel("");
    }
  };

  const handleDeletePhoto = async (photoId: string) => {
    if (!token) return;
    if (savingRef.current) return;
    if (!window.confirm("Xóa ảnh này?")) return;

    if (!tryBeginSave(`delete-photo-${photoId}`)) return;
    setError("");
    try {
      await listingAPI.deletePhoto(token, listingId, photoId);
      setPhotos((current) =>
        current.filter((photo) => photo.photoId !== photoId),
      );
      // The server may promote another photo to cover when the cover is deleted.
      await refreshListingSilently((nextListing) =>
        setPhotos(nextListing.photos ?? []),
      );
      flashSuccess("Đã xóa ảnh.");
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể xóa ảnh."));
    } finally {
      endSave();
    }
  };

  const handleSetCover = async (photoId: string) => {
    if (!token) return;

    if (!tryBeginSave(`cover-photo-${photoId}`)) return;
    setError("");
    try {
      await listingAPI.setCoverPhoto(token, listingId, photoId);
      setPhotos((current) =>
        current.map((photo) => ({
          ...photo,
          isCover: photo.photoId === photoId,
        })),
      );
      void refreshListingSilently((nextListing) =>
        setPhotos(nextListing.photos ?? []),
      );
      flashSuccess("Đã cập nhật ảnh bìa.");
    } catch (error) {
      setError(
        extractApiErrorMessage(error, "Không thể cập nhật ảnh bìa.")
      );
    } finally {
      endSave();
    }
  };

  const handleSaveAvailability = async (event: FormEvent) => {
    event.preventDefault();
    if (!token) return;

    if (!availability.date?.trim()) {
      setError("Vui lòng chọn ngày.");
      return;
    }
    const minNights = availability.minNights ?? 1;
    const maxNights = availability.maxNights;
    if (!Number.isFinite(minNights) || minNights < 1) {
      setError("Số đêm tối thiểu phải từ 1 trở lên.");
      return;
    }
    if (
      maxNights != null &&
      (!Number.isFinite(maxNights) || maxNights < minNights)
    ) {
      setError(
        "Số đêm tối đa phải lớn hơn hoặc bằng số đêm tối thiểu.",
      );
      return;
    }

    if (!tryBeginSave("availability")) return;
    setError("");
    try {
      await listingAPI.saveAvailability(
        token,
        listingId,
        buildAvailabilityPayload(
          availability,
          maxNightsKnownFor === availability.date,
        ),
      );
      flashSuccess("Đã lưu lịch trống.");
    } catch (error) {
      setError(
        extractApiErrorMessage(error, "Không thể lưu lịch trống.")
      );
    } finally {
      endSave();
    }
  };

  const handleStatus = async (next: "activate" | "deactivate") => {
    if (!token) return;
    if (
      listing?.status === "SUSPENDED" ||
      listing?.status === "PENDING_APPROVAL"
    ) {
      return;
    }
    if (savingRef.current) return;
    if (
      next === "deactivate" &&
      !window.confirm(
        "Tạm ngừng chỗ ở này? Khách sẽ không thể tìm thấy hoặc đặt chỗ ở này nữa.",
      )
    ) {
      return;
    }

    if (!tryBeginSave("status")) return;
    setError("");
    try {
      if (next === "activate") {
        await listingAPI.activateListing(token, listingId);
      } else {
        await listingAPI.deactivateListing(token, listingId);
      }
      flashSuccess(
        next === "activate" ? "Đã kích hoạt chỗ ở." : "Đã tạm ngừng chỗ ở.",
      );
      // Only the status changed; refresh `listing` without touching any panel's form state.
      void refreshListingSilently();
    } catch (error) {
      setError(extractApiErrorMessage(error, "Không thể cập nhật trạng thái."));
    } finally {
      endSave();
    }
  };

  if (authStatus !== "ready") {
    return (
      <main className="mx-auto max-w-6xl px-6 pb-12">
        <div className="flex min-h-[360px] items-center justify-center text-neutral-500">
          <Loader2 className="mr-3 size-5 animate-spin" />
          Đang tải chỗ ở
        </div>
      </main>
    );
  }

  if (!token) {
    return (
      <main className="mx-auto max-w-4xl px-6 pb-12">
        <div className="rounded-[14px] border border-[#dddddd] bg-white p-8">
          Vui lòng đăng nhập để quản lý chỗ ở này.
        </div>
      </main>
    );
  }

  if (!isHost) {
    return (
      <main className="mx-auto max-w-4xl px-6 pb-12">
        <div className="rounded-[14px] border border-[#dddddd] bg-white p-8">
          <p className="text-[22px] font-medium text-[#222222]">
            Chỉ chủ nhà mới có thể chỉnh sửa chỗ ở
          </p>
          <p className="mt-2 text-[#6a6a6a]">
            Hoàn tất đăng ký chủ nhà trước khi quản lý chỗ ở.
          </p>
          <button
            type="button"
            onClick={() => router.push("/host/become")}
            className="mt-6 inline-flex h-12 items-center justify-center rounded-lg bg-[#ff385c] px-6 text-sm font-medium text-white transition hover:bg-[#e00b41]"
          >
            Trở thành chủ nhà
          </button>
        </div>
      </main>
    );
  }

  if (loading) {
    return (
      <main className="mx-auto max-w-6xl px-6 pb-12">
        <div className="flex min-h-[360px] items-center justify-center text-neutral-500">
          <Loader2 className="mr-3 size-5 animate-spin" />
          Đang tải chỗ ở
        </div>
      </main>
    );
  }

  if (!form) {
    return (
      <main className="mx-auto max-w-4xl px-6 pb-12">
        <div className="rounded-[14px] border border-[#dddddd] bg-white p-8">
          <p className="text-[22px] font-medium text-[#222222]">
            Không thể tải chỗ ở
          </p>
          <p className="mt-2 text-[#6a6a6a]">
            {error || "Hiện không thể tải chỗ ở này."}
          </p>
          <div className="mt-6 flex flex-wrap gap-3">
            <button
              type="button"
              onClick={() => void loadListing()}
              className="inline-flex h-11 items-center justify-center rounded-lg bg-[#ff385c] px-5 text-sm font-medium text-white transition hover:bg-[#e00b41]"
            >
              Thử lại
            </button>
            <button
              type="button"
              onClick={() => router.push("/host/listings")}
              className="inline-flex h-11 items-center justify-center rounded-lg border border-[#dddddd] px-5 text-sm font-medium text-[#222222] transition hover:bg-neutral-50"
            >
              Quay lại danh sách chỗ ở
            </button>
          </div>
        </div>
      </main>
    );
  }

  // listing.hostId is the owner's Keycloak subject. The backend (@CanManageListing) still rejects
  // saves for other hosts; this only avoids showing an editor whose saves would all fail.
  const signedInSubject = token ? parseJwt(token)?.sub : null;
  if (
    listing?.hostId &&
    signedInSubject &&
    // Admins may manage any listing (@CanManageListing allows ROLE_ADMIN).
    !(token && hasRealmRole(token, "ADMIN")) &&
    listing.hostId !== signedInSubject
  ) {
    return (
      <main className="mx-auto max-w-xl px-6 py-20 text-center">
        <h1 className="text-2xl font-semibold">
          Bạn không thể chỉnh sửa chỗ ở này
        </h1>
        <p className="mt-3 text-neutral-600">
          Chỗ ở này thuộc về tài khoản chủ nhà khác.
        </p>
      </main>
    );
  }

  const isListingSuspended = listing?.status === "SUSPENDED";
  const isListingPendingApproval = listing?.status === "PENDING_APPROVAL";
  const isListingStatusLocked = isListingSuspended || isListingPendingApproval;
  const isListingActive = listing?.status === "ACTIVE";
  const statusAction = isListingActive ? "deactivate" : "activate";
  const StatusIcon = isListingActive ? PowerOff : Power;
  // Rendered in the mobile top bar and in the desktop aside.
  const statusControls = (
    <>
      <span className="hidden rounded-full bg-[#f7f7f7] px-3 py-1 text-xs font-semibold text-[#222222] sm:inline-flex">
        {listing?.status ?? "DRAFT"}
      </span>
      <button
        type="button"
        onClick={() => handleStatus(statusAction)}
        disabled={saving === "status" || isListingStatusLocked}
        className={`inline-flex h-10 items-center gap-2 rounded-full px-4 text-sm font-medium transition disabled:cursor-not-allowed disabled:opacity-60 ${
          isListingStatusLocked
            ? "border border-[#dddddd] bg-[#f7f7f7] text-[#6a6a6a]"
            : isListingActive
              ? "border border-[#dddddd] text-[#222222] hover:border-[#222222]"
              : "bg-[#ff385c] text-white hover:bg-[#e00b41]"
        }`}
      >
        {saving === "status" ? (
          <Loader2 className="size-4 animate-spin" />
        ) : (
          <StatusIcon className="size-4" />
        )}
        {isListingSuspended
          ? "Bị đình chỉ"
          : isListingPendingApproval
            ? "Chờ duyệt"
            : isListingActive
              ? "Tạm ngừng"
              : "Kích hoạt"}
      </button>
    </>
  );

  return (
    <main className="min-h-[calc(100vh-96px)] bg-white text-[#222222]">
      <section className="w-full">
        <div className="flex items-center justify-between px-6 py-5 lg:hidden">
          <button
            type="button"
            onClick={() => router.push("/host/listings")}
            className="inline-flex items-center gap-2 text-sm font-medium text-[#6a6a6a] hover:text-[#222222]"
          >
            <ArrowLeft className="size-4" />
            Chỗ ở
          </button>

          <div className="flex items-center gap-3">{statusControls}</div>
        </div>

        <div className="grid min-h-[calc(100vh-96px)] lg:grid-cols-[34rem_minmax(0,1fr)]">
          <div className="order-2 min-w-0 border-l border-[#dddddd] px-6 py-10 lg:px-16 xl:px-24">
            <div
              className={`hidden overflow-hidden rounded-[20px] bg-[#f7f7f7] ${softShadow}`}
            >
              <Image
                src={coverPhoto}
                alt={form.title || "Ảnh bìa chỗ ở"}
                width={1400}
                height={780}
                className="aspect-[16/7] w-full object-cover"
                unoptimized
              />
              <div className="absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/70 via-black/20 to-transparent p-6 text-white">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="rounded-full bg-white px-3 py-1 text-xs font-semibold text-[#222222]">
                    {listing?.status ?? "DRAFT"}
                  </span>
                  <span className="rounded-full bg-black/35 px-3 py-1 text-xs font-medium backdrop-blur">
                    {photos.length} ảnh
                  </span>
                </div>
                <h1 className="mt-4 max-w-3xl text-[28px] font-semibold leading-[1.3] tracking-normal md:text-[28px]">
                  {form.title || "Chỗ ở chưa đặt tên"}
                </h1>
                <p className="mt-3 flex items-center gap-2 text-sm font-medium text-white/90">
                  <MapPin className="size-4" />
                  {form.address ? `${form.address}, ` : ""}
                  {placeText(form.city, form.country)}
                </p>
              </div>
            </div>

            {setupIssue ? (
              <div
                role="alert"
                className="mt-5 flex items-start justify-between gap-3 rounded-[14px] border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900"
              >
                <div>
                  <p className="font-semibold">
                    Chỗ ở của bạn đã được tạo nhưng chưa được đăng.
                  </p>
                  <p className="mt-1">
                    Quá trình thiết lập dừng ở bước <strong>{setupIssue.label}</strong>.{" "}
                    {setupIssue.hint}
                  </p>
                  {setupIssue.panel ? (
                    <button
                      type="button"
                      onClick={() =>
                        setupIssue.panel && setActivePanel(setupIssue.panel)
                      }
                      className="mt-2 font-semibold underline underline-offset-2"
                    >
                      Mở mục {setupIssue.label}
                    </button>
                  ) : null}
                </div>
                <button
                  type="button"
                  onClick={() => setSetupIssueDismissed(true)}
                  aria-label="Đóng"
                  className="shrink-0 rounded-full p-1 hover:bg-amber-100"
                >
                  <X className="size-4" />
                </button>
              </div>
            ) : null}
            {error ? (
              <div className="mt-5 flex items-center gap-3 rounded-[14px] border border-red-100 bg-red-50 p-4 text-sm font-medium text-[#c13515]">
                <X className="size-4" />
                {error}
              </div>
            ) : null}
            {success ? (
              <div className="mt-5 flex items-center gap-3 rounded-[14px] border border-emerald-100 bg-emerald-50 p-4 text-sm font-medium text-emerald-700">
                <Check className="size-4" />
                {success}
              </div>
            ) : null}

            <div className="lg:hidden">
              <div className="flex gap-1 overflow-x-auto py-3">
                {panels.map((panel) => {
                  const Icon = panel.icon;
                  const active = activePanel === panel.key;

                  return (
                    <button
                      key={panel.key}
                      type="button"
                      onClick={() => setActivePanel(panel.key)}
                      className={`inline-flex h-11 shrink-0 items-center gap-2 rounded-full px-4 text-sm font-medium transition ${
                        active
                          ? "bg-[#222222] text-white"
                          : "text-[#6a6a6a] hover:bg-[#f7f7f7] hover:text-[#222222]"
                      }`}
                    >
                      <Icon className="size-4" />
                      {panel.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="mx-auto w-full max-w-4xl pb-24">
              {activePanel === "photos" ? (
                <section>
                  <div className="flex items-start justify-between gap-6">
                    <div>
                      <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                        Ảnh chỗ ở
                      </h2>
                      <p className="mt-5 max-w-xl text-base leading-6 text-[#6a6a6a]">
                        Quản lý tất cả ảnh mà khách có thể xem của chỗ ở này.
                      </p>
                    </div>
                    <div className="flex items-center gap-3">
                      <label
                        className={`flex size-12 items-center justify-center rounded-full bg-[#f7f7f7] text-2xl leading-none text-[#222222] transition ${
                          uploadingPhoto
                            ? "cursor-wait opacity-60"
                            : "cursor-pointer hover:bg-[#f2f2f2]"
                        }`}
                      >
                        {uploadingPhoto ? (
                          <Loader2 className="size-5 animate-spin" />
                        ) : (
                          "+"
                        )}
                        <input
                          type="file"
                          accept={PHOTO_ACCEPT}
                          multiple
                          disabled={uploadingPhoto}
                          onChange={(event) => {
                            const files = event.target.files;
                            void handleUploadPhotos(files);
                            event.target.value = "";
                          }}
                          className="hidden"
                        />
                      </label>
                    </div>
                  </div>

                  {uploadingPhoto ? (
                    <div className="mt-8 rounded-[14px] border border-[#dddddd] bg-[#f7f7f7] p-4">
                      <div className="flex items-center justify-between gap-4 text-sm font-medium text-[#222222]">
                        <span>{uploadLabel || "Đang tải ảnh lên"}</span>
                        <span>{uploadProgress}%</span>
                      </div>
                      <div className="mt-3 h-2 overflow-hidden rounded-full bg-[#dddddd]">
                        <div
                          className="h-full rounded-full bg-[#ff385c] transition-[width] duration-200"
                          style={{ width: `${uploadProgress}%` }}
                        />
                      </div>
                    </div>
                  ) : null}

                  {photos.length ? (
                    <div className="mt-16 grid gap-8 sm:grid-cols-2 xl:grid-cols-3">
                      {photos.map((photo, index) => (
                        <div key={photo.photoId} className="text-left">
                          <div className="relative aspect-[4/5] overflow-hidden rounded-[14px] bg-[#f7f7f7]">
                            <Image
                              src={photo.photoUrl}
                              alt={
                                photo.caption || `Ảnh chỗ ở ${index + 1}`
                              }
                              fill
                              className="object-cover"
                              unoptimized
                              sizes="(min-width: 1280px) 240px, (min-width: 640px) 50vw, 100vw"
                            />
                            <div className="absolute inset-x-3 top-3 flex items-start justify-between gap-3">
                              {photo.isCover ? (
                                <span className="inline-flex h-9 items-center gap-2 rounded-full bg-white px-3 text-xs font-semibold text-[#222222] shadow-sm">
                                  <Check className="size-4" />
                                  Ảnh bìa
                                </span>
                              ) : (
                                <button
                                  type="button"
                                  onClick={() =>
                                    void handleSetCover(photo.photoId)
                                  }
                                  disabled={
                                    saving === `cover-photo-${photo.photoId}`
                                  }
                                  className="inline-flex h-9 items-center gap-2 rounded-full bg-white px-3 text-xs font-semibold text-[#222222] shadow-sm transition hover:bg-[#f7f7f7] disabled:opacity-60"
                                >
                                  {saving === `cover-photo-${photo.photoId}` ? (
                                    <Loader2 className="size-4 animate-spin" />
                                  ) : (
                                    <Camera className="size-4" />
                                  )}
                                  Đặt làm ảnh bìa
                                </button>
                              )}

                              <button
                                type="button"
                                onClick={() =>
                                  void handleDeletePhoto(photo.photoId)
                                }
                                disabled={
                                  saving === `delete-photo-${photo.photoId}`
                                }
                                className="flex size-9 items-center justify-center rounded-full bg-white text-[#222222] shadow-sm transition hover:bg-[#f7f7f7] disabled:opacity-60"
                                aria-label={`Xóa ảnh ${index + 1}`}
                              >
                                {saving === `delete-photo-${photo.photoId}` ? (
                                  <Loader2 className="size-4 animate-spin" />
                                ) : (
                                  <Trash2 className="size-4" />
                                )}
                              </button>
                            </div>
                          </div>
                          <p className="mt-4 text-base font-semibold text-[#222222]">
                            Ảnh {index + 1}
                          </p>
                          <p className="mt-1 text-sm text-[#6a6a6a]">
                            {photo.caption || "Ảnh chỗ ở"}
                          </p>
                        </div>
                      ))}
                    </div>
                  ) : (
                    <label
                      className={`mt-16 flex min-h-72 flex-col items-center justify-center rounded-[14px] border border-dashed border-[#dddddd] bg-[#f7f7f7] text-center transition ${
                        uploadingPhoto
                          ? "cursor-wait opacity-70"
                          : "cursor-pointer hover:border-[#222222]"
                      }`}
                    >
                      {uploadingPhoto ? (
                        <Loader2 className="size-8 animate-spin text-[#222222]" />
                      ) : (
                        <ImagePlus className="size-8 text-[#222222]" />
                      )}
                      <span className="mt-4 text-base font-semibold text-[#222222]">
                        {uploadingPhoto
                          ? "Đang tải ảnh lên"
                          : "Thêm ảnh chỗ ở"}
                      </span>
                      <span className="mt-1 text-sm text-[#6a6a6a]">
                        {uploadingPhoto
                          ? `Hoàn tất ${uploadProgress}%`
                          : "Tải ảnh lên để hiển thị tại đây."}
                      </span>
                      <input
                        type="file"
                        accept={PHOTO_ACCEPT}
                        multiple
                        disabled={uploadingPhoto}
                        onChange={(event) => {
                          const files = event.target.files;
                          void handleUploadPhotos(files);
                          event.target.value = "";
                        }}
                        className="hidden"
                      />
                    </label>
                  )}
                </section>
              ) : null}

              {activePanel === "title" ? (
                <form onSubmit={handleSaveListing}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Tiêu đề và mô tả
                  </h2>
                  <div className="mt-10 space-y-8">
                    <div>
                      <div className="flex items-center justify-between">
                        <span className="text-sm font-medium text-[#222222]">
                          Tên chỗ ở
                        </span>
                        <span className="text-sm text-[#6a6a6a]">
                          {form.title.length}/255
                        </span>
                      </div>
                      <textarea
                        value={form.title}
                        onChange={(event) =>
                          updateForm("title", event.target.value)
                        }
                        maxLength={255}
                        rows={2}
                        placeholder="Đặt cho chỗ ở một tiêu đề rõ ràng, dễ nhớ"
                        className="mt-3 w-full resize-none rounded-xl border border-[#dddddd] px-4 py-3 text-2xl font-semibold leading-tight text-[#222222] outline-none transition focus:border-2 focus:border-[#222222]"
                      />
                    </div>
                    <Field label="Mô tả" wide>
                      <textarea
                        value={form.description}
                        onChange={(event) =>
                          updateForm("description", event.target.value)
                        }
                        rows={6}
                        placeholder="Hãy cho khách biết điều gì khiến chỗ ở của bạn thoải mái và đáng nhớ."
                        className={textareaClass}
                      />
                    </Field>
                  </div>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "listing"}>Lưu</SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "property" ? (
                <form onSubmit={handleSaveListing}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Loại chỗ ở
                  </h2>
                  <div className="mt-12 space-y-8">
                    <Field label="Loại nào giống chỗ ở của bạn nhất?" wide>
                      <select
                        value={form.propertyType}
                        onChange={(event) =>
                          updateForm(
                            "propertyType",
                            event.target.value as PropertyType,
                          )
                        }
                        className={inputClass}
                      >
                        {propertyTypes.map((type) => (
<option key={type} value={type}>
{enumLabel(type)}
                          </option>
                        ))}
                      </select>
                    </Field>
                    <Field label="Hình thức cho thuê" wide>
                      <select
                        value={form.roomType}
                        onChange={(event) =>
                          updateForm("roomType", event.target.value as RoomType)
                        }
                        className={inputClass}
                      >
                        {roomOptions.map((option) => (
                          <option key={option.value} value={option.value}>
                            {option.label}
                          </option>
                        ))}
                      </select>
                    </Field>
                    <div className="md:col-span-2">
                      <h3 className="text-lg font-semibold text-[#222222]">
                        Chính sách hủy
                      </h3>
                      <p className="mt-1 text-sm text-[#6a6a6a]">
                        Chọn quy định hoàn tiền mà khách sẽ thấy trước khi đặt
                        phòng.
                      </p>
                      <div className="mt-4 grid gap-3">
                        {cancellationPolicyOptions.map((option) => {
                          const active =
                            form.cancellationPolicyCode === option.code;

                          return (
                            <button
                              key={option.code}
                              type="button"
                              onClick={() =>
                                updateForm(
                                  "cancellationPolicyCode",
                                  option.code,
                                )
                              }
                              className={`flex items-center justify-between rounded-[14px] py-4 ${optionClass(active)}`}
                            >
                              <span className="min-w-0">
                                <span className="block font-semibold text-[#222222]">
                                  {option.label}
                                </span>
                                <ul className="mt-2 space-y-1 text-sm leading-5 text-[#6a6a6a]">
                                  {option.rules.map((rule) => (
                                    <li key={rule} className="flex gap-2">
                                      <span className="mt-2 size-1 shrink-0 rounded-full bg-[#929292]" />
                                      <span>{rule}</span>
                                    </li>
                                  ))}
                                </ul>
                              </span>
                              {active ? <Check className="size-5" /> : null}
                            </button>
                          );
                        })}
                      </div>
                    </div>
                    <div className="rounded-[14px] border border-[#dddddd] px-5">
                      <Stepper
                        label="Khách"
                        value={form.maxGuests}
                        min={1}
                        icon={Users}
                        onChange={(value) => updateForm("maxGuests", value)}
                      />
                      <Stepper
                        label="Phòng ngủ"
                        value={form.numBedrooms}
                        min={0}
                        icon={Home}
                        onChange={(value) => updateForm("numBedrooms", value)}
                      />
                      <Stepper
                        label="Giường"
                        value={form.numBeds}
                        min={1}
                        icon={BedDouble}
                        onChange={(value) => updateForm("numBeds", value)}
                      />
                      <Stepper
                        label="Phòng tắm"
                        value={form.numBathrooms}
                        min={0.5}
                        step={0.5}
                        icon={Bath}
                        onChange={(value) => updateForm("numBathrooms", value)}
                      />
                    </div>
                    <div className="flex w-full items-center justify-between rounded-[14px] border border-[#222222] bg-[#f7f7f7] px-4 py-4">
                      <span>
                        <span className="block font-semibold text-[#222222]">
                          Đặt ngay (luôn bật)
                        </span>
                        <span className="mt-1 block text-sm text-[#6a6a6a]">
                          Mọi chỗ ở đều dùng tính năng Đặt ngay, khách được xác
                          nhận ngay khi thanh toán.
                        </span>
                      </span>
                      <Check className="size-5 text-[#222222]" />
                    </div>
                  </div>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "listing"}>Lưu</SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "pricing" ? (
                <form onSubmit={handleSavePricing}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Giá
                  </h2>
                  <p className="mt-6 max-w-xl text-base leading-6 text-[#6a6a6a]">
                    Các cài đặt này áp dụng cho mọi đêm, trừ khi bạn tùy chỉnh
                    theo ngày.
                  </p>
                  <div className="mt-14">
                    <h3 className="text-lg font-semibold text-[#222222]">
                      Giá mỗi đêm
                    </h3>
                  </div>
                  <input
                    type="number"
                    min="1"
                    value={pricing.basePrice}
                    onChange={(event) =>
                      setPricing((current) => ({
                        ...current,
                        basePrice: Number(event.target.value),
                      }))
                    }
                    className="mt-8 h-24 w-full rounded-[14px] border border-[#dddddd] px-8 text-3xl font-semibold text-[#222222] outline-none focus:border-[#222222]"
                  />
                  <div className="mt-5">
                    <SmartPriceSuggestionCard
                      currentPrice={pricing.basePrice}
                      disabled={!token || !listingId}
                      onRequestSuggestion={async () => {
                        const overrides = form
                          ? {
                              roomType: form.roomType,
                              numBedrooms: form.numBedrooms,
                              numBeds: form.numBeds,
                              numBathrooms: form.numBathrooms,
                              maxGuests: form.maxGuests,
                              latitude: form.latitude,
                              longitude: form.longitude,
                              address: form.address,
                              city: form.city,
                              state: form.state,
                              amenityNames: selectedAmenityNames,
                            }
                          : undefined;
                        const response =
                          await listingAPI.suggestPriceForListing(
                            token,
                            listingId,
                            overrides,
                          );
                        return unwrapApiData(response.data);
                      }}
                      onApplyPrice={(suggested) =>
                        setPricing((current) => ({
                          ...current,
                          basePrice: suggested,
                        }))
                      }
                    />
                  </div>
                  <div className="mt-5 rounded-[14px] border border-[#dddddd] p-6">
                    <p className="font-semibold text-[#222222]">
                      Giá cuối tuần
                    </p>
                    <input
                      type="number"
                      min="0"
                      placeholder="Giống giá mỗi đêm"
                      value={pricing.weekendPrice || ""}
                      onChange={(event) =>
                        setPricing((current) => ({
                          ...current,
                          // Empty means "no weekend price"; Number("") would be 0, which the
                          // backend rejects.
                          weekendPrice:
                            event.target.value === ""
                              ? undefined
                              : Number(event.target.value),
                        }))
                      }
                      className="mt-5 w-full border-0 text-3xl font-semibold outline-none"
                    />
                  </div>
                  <div className="mt-6">
                    <Field label="Phí dọn dẹp">
                      <input
                        type="number"
                        min="0"
                        value={pricing.cleaningFee ?? 0}
                        onChange={(event) =>
                          setPricing((current) => ({
                            ...current,
                            cleaningFee: Number(event.target.value),
                          }))
                        }
                        className={inputClass}
                      />
                    </Field>
                  </div>
                  <h3 className="mt-12 text-xl font-semibold text-[#222222]">
                    Giảm giá
                  </h3>
                  <div className="mt-6 grid gap-5">
                    <Field label="Theo tuần · Từ 7 đêm trở lên">
                      <input
                        type="number"
                        min="0"
                        max="100"
                        value={pricing.weeklyDiscount ?? 0}
                        onChange={(event) =>
                          setPricing((current) => ({
                            ...current,
                            weeklyDiscount: Number(event.target.value),
                          }))
                        }
                        className={inputClass}
                      />
                    </Field>
                    <Field label="Theo tháng · Từ 28 đêm trở lên">
                      <input
                        type="number"
                        min="0"
                        max="100"
                        value={pricing.monthlyDiscount ?? 0}
                        onChange={(event) =>
                          setPricing((current) => ({
                            ...current,
                            monthlyDiscount: Number(event.target.value),
                          }))
                        }
                        className={inputClass}
                      />
                    </Field>
                  </div>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "pricing"}>Lưu</SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "availability" ? (
                <form onSubmit={handleSaveAvailability}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Lịch trống
                  </h2>
                  <p className="mt-6 max-w-xl text-base text-[#6a6a6a]">
                    Mở hoặc chặn từng ngày và đặt thời gian lưu trú.
                  </p>
                  <div className="mt-12 grid gap-6 md:grid-cols-2">
                    <Field label="Ngày">
                      <input
                        type="date"
                        value={availability.date}
                        onChange={(event) => {
                          // Do not carry one day's limit over to another day.
                          setMaxNightsKnownFor("");
                          setAvailability((current) => ({
                            ...current,
                            date: event.target.value,
                            maxNights: undefined,
                          }));
                        }}
                        className={inputClass}
                      />
                    </Field>
                    <button
                      type="button"
                      onClick={() =>
                        setAvailability((current) => ({
                          ...current,
                          isAvailable: !current.isAvailable,
                        }))
                      }
                      className={`mt-7 flex h-14 items-center justify-between rounded-lg px-4 ${optionClass(availability.isAvailable)}`}
                    >
                      <span className="font-medium text-[#222222]">
                        {availability.isAvailable ? "Còn trống" : "Đã chặn"}
                      </span>
                      {availability.isAvailable ? (
                        <Check className="size-5" />
                      ) : (
                        <X className="size-5" />
                      )}
                    </button>
                    <Field label="Số đêm tối thiểu">
                      <input
                        type="number"
                        min="1"
                        value={availability.minNights ?? 1}
                        onChange={(event) =>
                          setAvailability((current) => ({
                            ...current,
                            minNights: Number(event.target.value),
                          }))
                        }
                        className={inputClass}
                      />
                    </Field>
                    <Field label="Số đêm tối đa">
                      <input
                        type="number"
                        min="1"
                        value={availability.maxNights ?? ""}
                        placeholder="Không giới hạn"
                        onChange={(event) => {
                          const value = event.target.value;
                          setMaxNightsKnownFor(availability.date);
                          setAvailability((current) => ({
                            ...current,
                            maxNights: value === "" ? undefined : Number(value),
                          }));
                        }}
                        className={inputClass}
                      />
                    </Field>
                  </div>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "availability"}>
                      Lưu
                    </SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "location" ? (
                <form onSubmit={handleSaveListing}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Vị trí
                  </h2>
                  <div className="mt-10">
                    <LocationPickerMap
                      address={[form.address, form.city, form.country]
                        .filter(Boolean)
                        .join(", ")}
                      latitude={form.latitude}
                      longitude={form.longitude}
                      onChange={(position) =>
                        setForm((current) =>
                          current
                            ? {
                                ...current,
                                latitude: position.latitude,
                                longitude: position.longitude,
                              }
                            : current,
                        )
                      }
                    />
                  </div>
                  <div className="mt-8 grid gap-5 md:grid-cols-2">
                    <Field label="Địa chỉ" wide>
                      <input
                        value={form.address}
                        onChange={(event) =>
                          updateForm("address", event.target.value)
                        }
                        className={inputClass}
                      />
                    </Field>
                    <Field label="Thành phố">
                      <input
                        value={form.city}
                        onChange={(event) =>
                          updateForm("city", event.target.value)
                        }
                        className={inputClass}
                      />
                    </Field>
                    <Field label="Quốc gia">
                      <input
                        value={form.country}
                        onChange={(event) =>
                          updateForm("country", event.target.value)
                        }
                        className={inputClass}
                      />
                    </Field>
                  </div>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "listing"}>Lưu</SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "amenities" ? (
                <form onSubmit={handleSaveAmenities}>
                  <div className="mb-8 flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
                    <div>
                      <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                        Tiện nghi
                      </h2>
                      <p className="mt-5 text-[#6a6a6a]">
                        Chọn mọi thứ khách có thể sử dụng trong thời gian lưu
                        trú.
                      </p>
                    </div>
                    <p className="text-sm font-medium text-[#6a6a6a]">
                      Đã chọn {selectedAmenityNames.length}
                    </p>
                  </div>
                  <AmenityPicker
                    amenities={amenities}
                    selectedNames={selectedAmenityNames}
                    onChange={setSelectedAmenityNames}
                  />
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "amenities"}>
                      Lưu
                    </SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "rules" ? (
                <form onSubmit={handleSaveRules}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Nội quy nhà
                  </h2>
                  <p className="mt-5 max-w-xl text-base text-[#6a6a6a]">
                    Đặt ra quy định rõ ràng trước khi khách đặt phòng.
                  </p>

                  <section className="mt-10 max-w-3xl">
                    {houseRuleOptions.map(({ field, label }) => {
                      const allowed = Boolean(rules[field]);

                      return (
                        <div
                          key={field}
                          className="flex min-h-20 items-center justify-between gap-6 border-b border-[#dddddd] py-5"
                        >
                          <span className="text-base font-medium text-[#222222]">
                            {label}
                          </span>
                          <div className="flex shrink-0 items-center gap-3">
                            <button
                              type="button"
                              onClick={() =>
                                setRules((current) => ({
                                  ...current,
                                  [field]: false,
                                }))
                              }
                              aria-label={`Tắt: ${label}`}
                              aria-pressed={!allowed}
                              className={`flex size-10 items-center justify-center rounded-full transition ${
                                !allowed
                                  ? "bg-[#222222] text-white"
                                  : "bg-[#f2f2f2] text-[#222222] hover:bg-[#e8e8e8]"
                              }`}
                            >
                              <X className="size-4" />
                            </button>
                            <button
                              type="button"
                              onClick={() =>
                                setRules((current) => ({
                                  ...current,
                                  [field]: true,
                                }))
                              }
                              aria-label={`Bật: ${label}`}
                              aria-pressed={allowed}
                              className={`flex size-10 items-center justify-center rounded-full transition ${
                                allowed
                                  ? "bg-[#222222] text-white"
                                  : "bg-[#f2f2f2] text-[#222222] hover:bg-[#e8e8e8]"
                              }`}
                            >
                              <Check className="size-4" />
                            </button>
                          </div>
                        </div>
                      );
                    })}

                    <div className="flex min-h-20 items-center justify-between gap-6 border-b border-[#dddddd] py-5">
                      <span className="text-base font-medium text-[#222222]">
                        Số lượng khách
                      </span>
                      <div className="flex shrink-0 items-center gap-4">
                        <button
                          type="button"
                          onClick={() =>
                            updateForm(
                              "maxGuests",
                              Math.max(1, form.maxGuests - 1),
                            )
                          }
                          disabled={form.maxGuests <= 1}
                          className="flex size-10 items-center justify-center rounded-full bg-[#f2f2f2] text-[#222222] transition hover:bg-[#e8e8e8] disabled:cursor-not-allowed disabled:text-[#c4c4c4]"
                          aria-label="Giảm số khách tối đa"
                        >
                          <Minus className="size-4" />
                        </button>
                        <span className="w-6 text-center text-base font-medium text-[#222222]">
                          {form.maxGuests}
                        </span>
                        <button
                          type="button"
                          onClick={() =>
                            updateForm("maxGuests", form.maxGuests + 1)
                          }
                          className="flex size-10 items-center justify-center rounded-full bg-[#f2f2f2] text-[#222222] transition hover:bg-[#e8e8e8]"
                          aria-label="Tăng số khách tối đa"
                        >
                          <Plus className="size-4" />
                        </button>
                      </div>
                    </div>
                  </section>

                  <section className="mt-10 max-w-3xl">
                    <h3 className="text-base font-semibold text-[#222222]">
                      Nhận phòng và trả phòng
                    </h3>
                    <div className="mt-5 grid gap-4 md:grid-cols-3">
                      <Field label="Nhận phòng từ">
                        <input
                          type="time"
                          value={rules.checkInFrom}
                          onChange={(event) =>
                            setRules((current) => ({
                              ...current,
                              checkInFrom: event.target.value,
                            }))
                          }
                          className={inputClass}
                        />
                      </Field>
                      <Field label="Nhận phòng đến">
                        <input
                          type="time"
                          value={rules.checkInTo}
                          onChange={(event) =>
                            setRules((current) => ({
                              ...current,
                              checkInTo: event.target.value,
                            }))
                          }
                          className={inputClass}
                        />
                      </Field>
                      <Field label="Trả phòng">
                        <input
                          type="time"
                          value={rules.checkOutTime}
                          onChange={(event) =>
                            setRules((current) => ({
                              ...current,
                              checkOutTime: event.target.value,
                            }))
                          }
                          className={inputClass}
                        />
                      </Field>
                    </div>
                  </section>

                  <section className="mt-10 max-w-3xl">
                    <Field label="Nội quy bổ sung" wide>
                      <textarea
                        value={rules.additionalRules ?? ""}
                        onChange={(event) =>
                          setRules((current) => ({
                            ...current,
                            additionalRules: event.target.value,
                          }))
                        }
                        rows={5}
                        className={textareaClass}
                        placeholder="Thêm những điều khác khách nên biết."
                      />
                    </Field>
                  </section>
                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton loading={saving === "rules"}>Lưu</SaveButton>
                  </div>
                </form>
              ) : null}

              {activePanel === "access" ? (
                <form onSubmit={handleSaveAccessInfo}>
                  <h2 className="text-[28px] font-semibold leading-tight text-[#222222]">
                    Thông tin vào nhà
                  </h2>
                  <p className="mt-5 max-w-xl text-base text-[#6a6a6a]">
                    Lưu thông tin nhận phòng riêng tư dành cho khách đã được xác
                    nhận đặt phòng.
                  </p>

                  {accessInfoStatus === "loading" ? (
                    <p className="mt-6 flex max-w-3xl items-center gap-2 text-sm text-[#6a6a6a]">
                      <Loader2 className="size-4 animate-spin" />
                      Đang tải thông tin vào nhà đã lưu...
                    </p>
                  ) : null}
                  {accessInfoStatus === "error" ? (
                    <div
                      role="alert"
                      className="mt-6 flex max-w-3xl flex-wrap items-center justify-between gap-3 rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-700"
                    >
                      <span>
                        Không thể tải thông tin vào nhà đã lưu. Tính năng lưu đã
                        bị tắt để không làm mất wifi, mã vào cửa và các bước
                        nhận phòng hiện có.
                      </span>
                      <button
                        type="button"
                        onClick={() => void loadAccessInfo()}
                        className="rounded-full border border-red-300 px-4 py-1.5 font-medium hover:bg-red-100"
                      >
                        Thử lại
                      </button>
                    </div>
                  ) : null}

                  <section className="mt-10 max-w-3xl">
                    <div className="grid gap-4 md:grid-cols-2">
                      <Field label="Mật khẩu wifi">
                        <input
                          value={accessInfo.wifiPassword ?? ""}
                          onChange={(event) =>
                            setAccessInfo((current) => ({
                              ...current,
                              wifiPassword: event.target.value,
                            }))
                          }
                          maxLength={255}
                          className={inputClass}
                          placeholder="Chia sẻ sau khi đặt phòng"
                        />
                      </Field>
                      <Field label="Mã vào cửa">
                        <input
                          value={accessInfo.entryCode ?? ""}
                          onChange={(event) =>
                            setAccessInfo((current) => ({
                              ...current,
                              entryCode: event.target.value,
                            }))
                          }
                          maxLength={100}
                          className={inputClass}
                          placeholder="Mã cửa, cổng hoặc hộp khóa"
                        />
                      </Field>
                    </div>
                  </section>

                  <section className="mt-10 max-w-3xl">
                    <div className="grid gap-4 md:grid-cols-2">
                      <Field label="Hướng dẫn khóa thông minh">
                        <textarea
                          value={accessInfo.smartLockInstructions ?? ""}
                          onChange={(event) =>
                            setAccessInfo((current) => ({
                              ...current,
                              smartLockInstructions: event.target.value,
                            }))
                          }
                          rows={5}
                          className={textareaClass}
                          placeholder="Giải thích cách bật bàn phím hoặc mở khóa cửa."
                        />
                      </Field>
                      <Field label="Hướng dẫn nhận chìa khóa">
                        <textarea
                          value={accessInfo.keyPickupInstructions ?? ""}
                          onChange={(event) =>
                            setAccessInfo((current) => ({
                              ...current,
                              keyPickupInstructions: event.target.value,
                            }))
                          }
                          rows={5}
                          className={textareaClass}
                          placeholder="Cho khách biết nơi nhận chìa khóa nếu cần."
                        />
                      </Field>
                    </div>
                  </section>

                  <section className="mt-10 max-w-3xl">
                    <div className="mb-5 flex items-center justify-between gap-4">
                      <div>
                        <h3 className="text-base font-semibold text-[#222222]">
                          Hướng dẫn khi đến
                        </h3>
                        <p className="mt-1 text-sm text-[#6a6a6a]">
                          Thêm các bước theo thứ tự để khách làm theo khi đến.
                        </p>
                      </div>
                      <button
                        type="button"
                        onClick={addGuideStep}
                        className="inline-flex h-11 items-center gap-2 rounded-lg border border-[#222222] px-4 text-sm font-medium text-[#222222]"
                      >
                        <Plus className="size-4" />
                        Thêm bước
                      </button>
                    </div>

                    <div className="space-y-4">
                      {(accessInfo.checkInGuide ?? []).map((step, index) => (
                        <div
                          key={step._clientKey}
                          className="rounded-[14px] border border-[#dddddd] p-4"
                        >
                          <div className="mb-4 flex items-center justify-between gap-4">
                            <span className="flex size-9 items-center justify-center rounded-full bg-[#222222] text-sm font-semibold text-white">
                              {index + 1}
                            </span>
                            <button
                              type="button"
                              onClick={() => removeGuideStep(index)}
                              className="inline-flex size-9 items-center justify-center rounded-full text-[#c13515] hover:bg-red-50"
                              aria-label="Xóa bước hướng dẫn"
                            >
                              <Trash2 className="size-4" />
                            </button>
                          </div>
                          <div className="grid gap-4">
                            <Field label="Tiêu đề">
                              <input
                                value={step.title}
                                onChange={(event) =>
                                  updateGuideStep(
                                    index,
                                    "title",
                                    event.target.value,
                                  )
                                }
                                maxLength={150}
                                className={inputClass}
                                placeholder="Tìm lối vào"
                              />
                            </Field>
                            <Field label="Mô tả" wide>
                              <textarea
                                value={step.description}
                                onChange={(event) =>
                                  updateGuideStep(
                                    index,
                                    "description",
                                    event.target.value,
                                  )
                                }
                                rows={3}
                                className={textareaClass}
                                placeholder="Mô tả rõ bước này."
                              />
                            </Field>
                            <Field label="URL hình ảnh" wide>
                              <input
                                value={step.imageUrl ?? ""}
                                onChange={(event) =>
                                  updateGuideStep(
                                    index,
                                    "imageUrl",
                                    event.target.value,
                                  )
                                }
                                className={inputClass}
                                placeholder="Không bắt buộc"
                              />
                            </Field>
                          </div>
                        </div>
                      ))}
                    </div>
                  </section>

                  <div className="sticky bottom-0 -mx-6 mt-12 flex justify-end border-t border-[#dddddd] bg-white px-6 py-5">
                    <SaveButton
                      loading={saving === "access"}
                      disabled={accessInfoStatus !== "ready"}
                    >
                      Lưu
                    </SaveButton>
                  </div>
                </form>
              ) : null}
            </div>

          </div>

          <aside className="order-1 hidden h-[calc(100vh-96px)] overflow-y-auto px-10 py-10 xl:px-14 lg:block">
            <div className="flex items-center gap-5">
              <button
                type="button"
                onClick={() => router.push("/host/listings")}
                className="flex size-12 items-center justify-center rounded-full bg-[#f7f7f7] text-[#222222] transition hover:bg-[#f2f2f2]"
                aria-label="Quay lại danh sách chỗ ở"
              >
                <ArrowLeft className="size-5" />
              </button>
              <h1 className="text-[26px] font-semibold leading-tight text-[#222222]">
                Chỉnh sửa chỗ ở
              </h1>
            </div>
            <div className="mt-6 flex items-center gap-3">{statusControls}</div>

            <div className="mt-7 space-y-4 pb-28">
              <button
                type="button"
                onClick={() => setActivePanel("photos")}
                className={`block w-full overflow-hidden rounded-[14px] bg-white text-left transition ${activePanel === "photos" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <div className="relative aspect-[16/7] bg-[#f7f7f7]">
                  <Image
                    src={coverPhoto}
                    alt={form.title || "Ảnh bìa chỗ ở"}
                    fill
                    className="object-cover"
                    unoptimized
                    sizes="420px"
                  />
                </div>
                <div className="p-5">
                  <p className="text-base font-semibold text-[#222222]">
                    Ảnh chỗ ở
                  </p>
                  <p className="mt-1 text-sm text-[#6a6a6a]">
                    {photos.length} ảnh
                  </p>
                </div>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("title")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "title" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">Tiêu đề</p>
                <p className="mt-3 line-clamp-2 text-xl text-[#6a6a6a]">
                  {form.title || "Thêm tiêu đề"}
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("property")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "property" ? "ring-2 ring-[#222222]" : "hover:bg-[#f7f7f7]"}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Loại chỗ ở
                </p>
                <p className="mt-3 text-base text-[#6a6a6a]">
                  {enumLabel(form.roomType) ?? "Toàn bộ chỗ ở"}{" "}
                  ·{" "}
                  {enumLabel(form.propertyType) ?? "Căn hộ"}
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("pricing")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "pricing" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Giá
                </p>
                <p className="mt-3 text-base text-[#6a6a6a]">
                  {formatPrice(
                    pricing.basePrice ?? 0,
                    pricing.currency ?? "VND",
                  )}{" "}
                  mỗi đêm
                </p>
                <p className="mt-1 text-base text-[#6a6a6a]">
                  Giảm {pricing.weeklyDiscount ?? 0}% khi ở theo tuần
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("availability")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "availability" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Lịch trống
                </p>
                <p className="mt-3 text-base text-[#6a6a6a]">
                  {availability.maxNights
                    ? `${availability.minNights ?? 1} - ${availability.maxNights} đêm`
                    : `Từ ${availability.minNights ?? 1} đêm, không giới hạn tối đa`}
                </p>
                <p className="mt-1 text-base text-[#6a6a6a]">
                  {availability.isAvailable ? "Ngày đang mở" : "Ngày bị chặn"}
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("property")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "property" ? "ring-2 ring-[#222222]" : "hover:bg-[#f7f7f7]"}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Số lượng khách
                </p>
                <p className="mt-3 text-base text-[#6a6a6a]">
                  {form.maxGuests} khách
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("amenities")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "amenities" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Tiện nghi
                </p>
                <p className="mt-3 text-base text-[#6a6a6a]">
                  {selectedAmenityNames.length
                    ? `Đã chọn ${selectedAmenityNames.length}`
                    : "Thêm chi tiết"}
                </p>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("location")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "location" ? "ring-2 ring-[#222222]" : "hover:bg-[#f7f7f7]"}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Vị trí
                </p>
                <div className="mt-4 flex items-center gap-3 rounded-lg border border-[#ebebeb] bg-[#f7f7f7] p-4">
                  <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-white text-[#222222] shadow-sm">
                    <MapPin className="size-5" />
                  </span>
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-[#222222]">
                      {[form.address, placeText(form.city, form.country)]
                        .filter(Boolean)
                        .join(", ") || "Thêm địa chỉ chỗ ở"}
                    </p>
                    <p className="mt-0.5 text-xs text-[#6a6a6a]">
                      {Number.isFinite(form.latitude) &&
                      Number.isFinite(form.longitude)
                        ? `${form.latitude.toFixed(5)}, ${form.longitude.toFixed(5)}`
                        : "Chưa có tọa độ"}
                    </p>
                  </div>
                </div>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("rules")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "rules" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Nội quy nhà
                </p>
                <div className="mt-4 space-y-3 text-base text-[#222222]">
                  <p className="flex items-center gap-3">
                    <Clock className="size-5" />
                    Nhận phòng sau {rules.checkInFrom || "15:00"}
                  </p>
                  <p className="flex items-center gap-3">
                    <Users className="size-5" />
                    Tối đa {form.maxGuests} khách
                  </p>
                </div>
              </button>

              <button
                type="button"
                onClick={() => setActivePanel("access")}
                className={`block w-full rounded-[14px] bg-white p-5 text-left transition ${activePanel === "access" ? "ring-2 ring-[#222222]" : softShadow}`}
              >
                <p className="text-base font-semibold text-[#222222]">
                  Thông tin vào nhà
                </p>
                <div className="mt-4 space-y-3 text-base text-[#222222]">
                  <p className="flex items-center gap-3">
                    <Wifi className="size-5" />
                    {accessInfo.wifiPassword ? "Đã thêm wifi" : "Thêm wifi"}
                  </p>
                  <p className="flex items-center gap-3">
                    <ListChecks className="size-5" />
                    {(accessInfo.checkInGuide ?? []).length} bước hướng dẫn khi đến
                  </p>
                </div>
              </button>
            </div>

            <div className="pointer-events-none fixed bottom-8 left-[12rem]">
              <button
                type="button"
                onClick={() => router.push(`/rooms/${listingId}`)}
                disabled={listing?.status !== "ACTIVE"}
                title={
                  listing?.status !== "ACTIVE"
                    ? "Kích hoạt chỗ ở để xem trang công khai"
                    : undefined
                }
                className="pointer-events-auto inline-flex h-14 items-center gap-3 rounded-full bg-[#222222] px-8 text-base font-semibold text-white shadow-lg disabled:cursor-not-allowed disabled:opacity-50"
              >
                <Camera className="size-5" />
                Xem
              </button>
            </div>
          </aside>
        </div>
      </section>
    </main>
  );
}

export default function EditListingPage() {
  return (
    <Suspense
      fallback={
        <main className="mx-auto max-w-6xl px-6 pb-12">
          <div className="flex min-h-[360px] items-center justify-center text-neutral-500">
            <Loader2 className="mr-3 size-5 animate-spin" />
            Đang tải chỗ ở
          </div>
        </main>
      }
    >
      <EditListingPageContent />
    </Suspense>
  );
}
