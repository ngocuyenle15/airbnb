import { describe, expect, it } from "vitest";
import {
  describePhotoFailures,
  MAX_PHOTO_BYTES,
  splitValidPhotos,
} from "./photo-upload";

const fileOf = (name: string, type: string, size: number) => {
  const file = new File(["x"], name, { type });
  Object.defineProperty(file, "size", { value: size });
  return file;
};

describe("splitValidPhotos", () => {
  it("keeps allowed images within the size limit, in order", () => {
    const a = fileOf("a.jpg", "image/jpeg", 1000);
    const b = fileOf("b.webp", "image/webp", MAX_PHOTO_BYTES);
    expect(splitValidPhotos([a, b]).valid).toEqual([a, b]);
  });

  it("rejects other types and oversized files with a reason", () => {
    const heic = fileOf("p.heic", "image/heic", 1000);
    const big = fileOf("big.png", "image/png", MAX_PHOTO_BYTES + 1);
    const { valid, rejected } = splitValidPhotos([heic, big]);
    expect(valid).toEqual([]);
    expect(describePhotoFailures(rejected)).toBe(
      "p.heic: chỉ chấp nhận ảnh JPEG, PNG hoặc WebP; big.png: lớn hơn 5 MB (5.0 MB)",
    );
  });
});
