import { describe, expect, it } from "vitest";
import { amenityLabel, enumLabel, placeLabel } from "./labels";

describe("Vietnamese labels", () => {
  it("translates backend enum values and keeps unknown ones readable", () => {
    expect(enumLabel("CANCELLED_BY_GUEST")).toBe("Khách đã hủy");
    expect(enumLabel("SOME_NEW_STATUS")).toBe("SOME NEW STATUS");
    expect(enumLabel(null)).toBeUndefined();
  });

  it("matches amenity names whatever their spelling", () => {
    expect(amenityLabel("Air conditioning")).toBe("Điều hòa nhiệt độ");
    expect(amenityLabel("WiFi")).toBe("Wi-Fi");
    expect(amenityLabel("Rooftop")).toBe("Rooftop");
  });

  it("shows known places with their Vietnamese accents", () => {
    expect(placeLabel("Hanoi")).toBe("Hà Nội");
    expect(placeLabel("Vietnam")).toBe("Việt Nam");
    expect(placeLabel("Paris")).toBe("Paris");
  });
});
