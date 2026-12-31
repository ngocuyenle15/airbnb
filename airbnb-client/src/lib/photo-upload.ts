// Mirrors user-service CloudinaryService (MAX_IMAGE_SIZE_BYTES, ALLOWED_IMAGE_TYPES): checking
// before upload avoids sending a 12MB phone photo only to have it rejected at the end.
export const MAX_PHOTO_BYTES = 5 * 1024 * 1024;
export const ALLOWED_PHOTO_TYPES = ["image/jpeg", "image/png", "image/webp"];
export const PHOTO_ACCEPT = ALLOWED_PHOTO_TYPES.join(",");

export type PhotoRejection = { file: File; reason: string };

export function splitValidPhotos(files: File[]): {
  valid: File[];
  rejected: PhotoRejection[];
} {
  const valid: File[] = [];
  const rejected: PhotoRejection[] = [];
  for (const file of files) {
    if (!ALLOWED_PHOTO_TYPES.includes(file.type)) {
      rejected.push({ file, reason: "chỉ chấp nhận ảnh JPEG, PNG hoặc WebP" });
    } else if (file.size > MAX_PHOTO_BYTES) {
      rejected.push({
        file,
        reason: `lớn hơn 5 MB (${(file.size / 1024 / 1024).toFixed(1)} MB)`,
      });
    } else {
      valid.push(file);
    }
  }
  return { valid, rejected };
}

/** "a.heic: only JPEG, PNG or WebP images; b.jpg: larger than 5 MB (7.2 MB)" */
export function describePhotoFailures(failures: PhotoRejection[]) {
  return failures
    .map(({ file, reason }) => `${file.name}: ${reason}`)
    .join("; ");
}
