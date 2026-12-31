"use client";

import { isAxiosError } from "axios";
import {
  Check,
  Image as ImageIcon,
  Loader2,
  Star,
  Upload,
  X,
} from "lucide-react";
import Image from "next/image";
import { useEffect, useState } from "react";

import { ratingAPI } from "@/api/endpoints/rating";
import { uploadAPI } from "@/api/endpoints/upload";
import { authStorage } from "@/lib/auth-storage";
import { backendMessage } from "@/lib/backend-messages";

const MAX_REVIEW_PHOTOS = 5;
const MAX_REVIEW_PHOTO_SIZE = 5 * 1024 * 1024;
const REVIEW_PHOTO_FOLDER = "airbnb/reviews/photos";
const ALLOWED_REVIEW_PHOTO_TYPES = new Set([
  "image/jpeg",
  "image/png",
  "image/webp",
]);

interface ReviewCardProps {
  hostName: string;
  bookingId?: string;
  onSubmitted?: () => void;
}

type ReviewPhotoDraft = {
  imageUrl: string;
  publicId?: string | null;
  sortOrder: number;
};

function getRequestErrorMessage(error: unknown, fallback: string) {
  if (isAxiosError<{ message?: string }>(error)) {
    return (
      backendMessage(error.response?.data?.message ?? error.message) ?? fallback
    );
  }
  if (error instanceof Error) {
    return backendMessage(error.message) ?? fallback;
  }
  return fallback;
}

function isAlreadyReviewedError(error: unknown) {
  if (!isAxiosError<{ message?: string }>(error)) {
    return false;
  }

  const responseText = JSON.stringify(error.response?.data ?? {}).toLowerCase();

  return (
    error.response?.status === 409 &&
    responseText.includes("already been reviewed")
  );
}

const SUB_RATING_FIELDS = [
  { key: "cleanliness", label: "Mức độ sạch sẽ" },
  { key: "accuracy", label: "Độ chính xác" },
  { key: "checkIn", label: "Nhận phòng" },
  { key: "communication", label: "Giao tiếp" },
  { key: "location", label: "Vị trí" },
  { key: "value", label: "Giá trị" },
] as const;

type SubRatingKey = (typeof SUB_RATING_FIELDS)[number]["key"];

export function ReviewCard({
  hostName,
  bookingId,
  onSubmitted,
}: ReviewCardProps) {
  const [rating, setRating] = useState(0);
  const [subRatings, setSubRatings] = useState<Record<SubRatingKey, number>>({
    cleanliness: 0,
    accuracy: 0,
    checkIn: 0,
    communication: 0,
    location: 0,
    value: 0,
  });
  const [hover, setHover] = useState(0);
  const [submitted, setSubmitted] = useState(false);
  const [review, setReview] = useState("");
  const [photos, setPhotos] = useState<ReviewPhotoDraft[]>([]);
  const [submitting, setSubmitting] = useState(false);
  const [uploadingPhotos, setUploadingPhotos] = useState(false);
  const [checkingExistingReview, setCheckingExistingReview] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const canSubmit =
    rating > 0 &&
    review.trim().length >= 10 &&
    !submitting &&
    !uploadingPhotos &&
    !checkingExistingReview;

  useEffect(() => {
    if (!bookingId) {
      setSubmitted(false);
      setCheckingExistingReview(false);
      return;
    }

    let cancelled = false;
    setSubmitted(false);
    setError(null);
    setCheckingExistingReview(true);

    ratingAPI
      .getRatingByBooking(bookingId)
      .then(() => {
        if (!cancelled) {
          setSubmitted(true);
        }
      })
      .catch((lookupError: unknown) => {
        if (isAxiosError(lookupError) && lookupError.response?.status === 404) {
          return;
        }
        if (!cancelled) {
          setError(
            getRequestErrorMessage(
              lookupError,
              "Không thể kiểm tra trạng thái đánh giá.",
            ),
          );
        }
      })
      .finally(() => {
        if (!cancelled) {
          setCheckingExistingReview(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [bookingId]);

  const handlePhotoUpload = async (files?: FileList | null) => {
    setError(null);

    if (!files?.length) {
      return;
    }

    const nextFiles = Array.from(files);
    if (photos.length + nextFiles.length > MAX_REVIEW_PHOTOS) {
      setError(`Bạn có thể đính kèm tối đa ${MAX_REVIEW_PHOTOS} ảnh.`);
      return;
    }

    const invalidFile = nextFiles.find(
      (file) =>
        !ALLOWED_REVIEW_PHOTO_TYPES.has(file.type) ||
        file.size > MAX_REVIEW_PHOTO_SIZE,
    );
    if (invalidFile) {
      setError(
        "Ảnh phải có định dạng JPG, PNG hoặc WebP và không quá 5MB mỗi ảnh.",
      );
      return;
    }

    try {
      setUploadingPhotos(true);
      const token = authStorage.getAccessToken();
      const uploadedPhotos: ReviewPhotoDraft[] = [];

      for (const file of nextFiles) {
        const response = await uploadAPI.uploadImage(
          token,
          file,
          REVIEW_PHOTO_FOLDER,
        );
        uploadedPhotos.push({
          imageUrl: response.data.data.url,
          publicId: response.data.data.publicId,
          sortOrder: photos.length + uploadedPhotos.length,
        });
      }

      setPhotos((current) => [
        ...current,
        ...uploadedPhotos.map((photo, index) => ({
          ...photo,
          sortOrder: current.length + index,
        })),
      ]);
    } catch (uploadError: unknown) {
      setError(
        getRequestErrorMessage(uploadError, "Không thể tải ảnh đánh giá lên."),
      );
    } finally {
      setUploadingPhotos(false);
    }
  };

  const removePhoto = (imageUrl: string) => {
    setPhotos((current) =>
      current
        .filter((photo) => photo.imageUrl !== imageUrl)
        .map((photo, index) => ({ ...photo, sortOrder: index })),
    );
  };

  const submitReview = async () => {
    setError(null);

    if (!authStorage.getAccessToken()) {
      setError("Vui lòng đăng nhập trước khi gửi đánh giá.");
      return;
    }

    if (!bookingId) {
      setError("Thiếu thông tin đặt phòng cho đánh giá này.");
      return;
    }

    if (!canSubmit) {
      setError("Hãy chọn số sao và viết ít nhất 10 ký tự.");
      return;
    }

    try {
      setSubmitting(true);
      await ratingAPI.createRating({
        bookingId,
        overallRating: rating,
        cleanliness: subRatings.cleanliness || rating,
        accuracy: subRatings.accuracy || rating,
        checkIn: subRatings.checkIn || rating,
        communication: subRatings.communication || rating,
        location: subRatings.location || rating,
        value: subRatings.value || rating,
        review: review.trim(),
        photos: photos.map((photo, index) => ({
          imageUrl: photo.imageUrl,
          publicId: photo.publicId ?? undefined,
          sortOrder: index,
        })),
      });

      setSubmitted(true);
      onSubmitted?.();
    } catch (submitError: unknown) {
      if (isAlreadyReviewedError(submitError)) {
        setSubmitted(true);
        onSubmitted?.();
        return;
      }

      setError(getRequestErrorMessage(submitError, "Gửi đánh giá thất bại."));
    } finally {
      setSubmitting(false);
    }
  };

  if (submitted) {
    return (
      <div className="rounded-2xl border border-emerald-100 bg-emerald-50 p-6">
        <div className="flex items-center gap-3">
          <div className="flex h-10 w-10 items-center justify-center rounded-full bg-emerald-100">
            <Check className="h-5 w-5 text-emerald-600" />
          </div>
          <div>
            <p className="font-medium text-emerald-800">Đã gửi đánh giá</p>
            <p className="text-sm text-emerald-600">
              Cảm ơn bạn đã chia sẻ trải nghiệm.
            </p>
          </div>
        </div>
      </div>
    );
  }

  if (checkingExistingReview) {
    return (
      <div className="rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
        <div className="flex items-center gap-3 text-sm text-slate-500">
          <Loader2 className="h-4 w-4 animate-spin" />
          <span>Đang kiểm tra trạng thái đánh giá...</span>
        </div>
      </div>
    );
  }

  return (
    <div className="rounded-2xl border border-slate-100 bg-white p-6 shadow-sm">
      <h3 className="font-display mb-2 font-semibold text-slate-900">
        Kỳ nghỉ của bạn thế nào?
      </h3>
      <p className="mb-5 text-sm text-slate-500">
        Viết đánh giá cho <strong>{hostName}</strong> và những khách sau này.
      </p>

      <div className="mb-4 flex gap-1">
        {[1, 2, 3, 4, 5].map((star) => (
          <button
            key={star}
            type="button"
            onClick={() => {
              setRating(star);
              setSubRatings((current) => ({
                cleanliness: current.cleanliness || star,
                accuracy: current.accuracy || star,
                checkIn: current.checkIn || star,
                communication: current.communication || star,
                location: current.location || star,
                value: current.value || star,
              }));
            }}
            onMouseEnter={() => setHover(star)}
            onMouseLeave={() => setHover(0)}
            className="transition-transform hover:scale-110"
            aria-label={`Chấm ${star} sao`}
          >
            <Star
              className={`h-8 w-8 transition-colors ${
                star <= (hover || rating)
                  ? "fill-amber-400 text-amber-400"
                  : "fill-slate-200 text-slate-200"
              }`}
            />
          </button>
        ))}
      </div>

      {rating > 0 ? (
        <>
          <div className="mb-4 grid grid-cols-1 gap-2.5 rounded-xl bg-slate-50 p-3.5 sm:grid-cols-2">
            {SUB_RATING_FIELDS.map(({ key, label }) => {
              const currentScore = subRatings[key] || rating;
              return (
                <div
                  key={key}
                  className="flex items-center justify-between gap-2 text-xs text-slate-700"
                >
                  <span className="font-medium">{label}</span>
                  <div className="flex items-center gap-0.5">
                    {[1, 2, 3, 4, 5].map((star) => (
                      <button
                        key={star}
                        type="button"
                        onClick={() =>
                          setSubRatings((prev) => ({ ...prev, [key]: star }))
                        }
                        aria-label={`${label} ${star} sao`}
                        className="p-0.5"
                      >
                        <Star
                          className={`h-4 w-4 ${
                            star <= currentScore
                              ? "fill-amber-400 text-amber-400"
                              : "fill-slate-200 text-slate-200"
                          }`}
                        />
                      </button>
                    ))}
                  </div>
                </div>
              );
            })}
          </div>
          <textarea
            value={review}
            onChange={(event) => setReview(event.target.value)}
            placeholder="Chia sẻ trải nghiệm của bạn với những khách sau này..."
            className="mb-4 h-24 w-full resize-none rounded-xl border border-slate-200 p-3 text-sm text-slate-700 transition-all focus:border-rose-300 focus:outline-none focus:ring-2 focus:ring-rose-200"
          />

          <div className="mb-4">
            <div className="flex items-center justify-between gap-3">
              <div className="flex items-center gap-2 text-sm font-medium text-slate-700">
                <ImageIcon className="h-4 w-4" />
                Ảnh
              </div>
              <label
                htmlFor="trip-review-photos"
                className={`inline-flex cursor-pointer items-center gap-2 rounded-full border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-700 transition hover:border-slate-400 ${
                  uploadingPhotos || photos.length >= MAX_REVIEW_PHOTOS
                    ? "pointer-events-none opacity-50"
                    : ""
                }`}
              >
                {uploadingPhotos ? (
                  <Loader2 className="h-3.5 w-3.5 animate-spin" />
                ) : (
                  <Upload className="h-3.5 w-3.5" />
                )}
                {uploadingPhotos ? "Đang tải lên" : "Thêm"}
              </label>
              <input
                id="trip-review-photos"
                type="file"
                accept="image/jpeg,image/png,image/webp"
                multiple
                className="sr-only"
                disabled={uploadingPhotos || photos.length >= MAX_REVIEW_PHOTOS}
                onChange={(event) => {
                  void handlePhotoUpload(event.target.files);
                  event.target.value = "";
                }}
              />
            </div>

            {photos.length > 0 ? (
              <div className="mt-3 grid grid-cols-5 gap-2">
                {photos.map((photo, index) => (
                  <div
                    key={photo.imageUrl}
                    className="relative aspect-square overflow-hidden rounded-lg bg-slate-100"
                  >
                    <Image
                      src={photo.imageUrl}
                      alt={`Ảnh lưu trú ${index + 1}`}
                      fill
                      sizes="80px"
                      className="h-full w-full object-cover"
                    />
                    <button
                      type="button"
                      onClick={() => removePhoto(photo.imageUrl)}
                      className="absolute right-1 top-1 flex h-6 w-6 items-center justify-center rounded-full bg-white/90 text-slate-800 shadow-sm hover:bg-white"
                      aria-label="Xóa ảnh"
                    >
                      <X className="h-3.5 w-3.5" />
                    </button>
                  </div>
                ))}
              </div>
            ) : null}
          </div>
        </>
      ) : null}

      {error ? <p className="mb-4 text-sm text-rose-600">{error}</p> : null}

      <button
        type="button"
        disabled={!canSubmit || checkingExistingReview}
        onClick={() => void submitReview()}
        className="w-full rounded-xl bg-rose-500 py-3 text-sm font-medium text-white transition-all hover:bg-rose-600 disabled:cursor-not-allowed disabled:opacity-40"
      >
        {checkingExistingReview
          ? "Đang kiểm tra đánh giá..."
          : submitting
            ? "Đang gửi..."
            : uploadingPhotos
              ? "Đang tải ảnh lên..."
              : "Gửi đánh giá"}
      </button>
    </div>
  );
}
