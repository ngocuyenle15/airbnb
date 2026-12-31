import { describe, expect, it } from "vitest";
import { backendMessage } from "./backend-messages";

describe("backendMessage", () => {
  it("translates fixed messages with or without the final full stop", () => {
    expect(backendMessage("Listing not found")).toBe("Không tìm thấy chỗ ở.");
    expect(backendMessage("Listing not found.")).toBe("Không tìm thấy chỗ ở.");
  });

  it("keeps ids, amounts, names and typed text", () => {
    expect(
      backendMessage(
        "Your payout of 500000 VND for booking a1b2 has been settled.",
      ),
    ).toBe("Bạn đã được chi trả 500000 VND cho lượt đặt phòng a1b2.");
    expect(
      backendMessage("Your payout for booking a1b2 has been settled."),
    ).toBe("Bạn đã được chi trả cho lượt đặt phòng a1b2.");
    expect(
      backendMessage(
        'Admin suspended "Villa until dawn" until 05/01/2027 10:00. Reason: Ảnh sai.\nGửi lại',
      ),
    ).toBe(
      'Quản trị viên đã đình chỉ "Villa until dawn" đến 05/01/2027 10:00. Lý do: Ảnh sai.\nGửi lại',
    );
    expect(backendMessage('Admin restored "Villa".')).toBe(
      'Quản trị viên đã khôi phục "Villa".',
    );
    expect(backendMessage("Check in from 14:00 to 22:00.")).toBe(
      "Nhận phòng từ 14:00 đến 22:00.",
    );
  });

  it("translates system reasons inside other messages", () => {
    expect(
      backendMessage(
        'Admin suspended "Villa". Reason: Host cancellation threshold reached for listing penalties',
      ),
    ).toBe(
      'Quản trị viên đã đình chỉ "Villa". Lý do: Chủ nhà đã hủy quá số lần cho phép.',
    );
    expect(
      backendMessage("Host cancellation: SOME_NEW_CODE - Ống nước hỏng"),
    ).toBe("Chủ nhà hủy: SOME NEW CODE - Ống nước hỏng");
  });

  it("translates the generated arrival times but not steps a host typed", () => {
    expect(
      backendMessage("Check in from the host's check-in time to 22:00."),
    ).toBe("Nhận phòng từ giờ chủ nhà quy định đến 22:00.");
    const typed = "Check in from the back gate to the lobby.";
    expect(backendMessage(typed)).toBe(typed);
  });

  it("translates validation errors and drops the known field names", () => {
    expect(
      backendMessage("title: Title is required; city: City is required"),
    ).toBe("Vui lòng nhập tiêu đề. Vui lòng nhập thành phố.");
  });

  it("returns unknown or typed text unchanged", () => {
    for (const text of ["HTTP 422", "note: gia đình có việc", "constructor"]) {
      expect(backendMessage(text)).toBe(text);
    }
  });

  it("gives undefined when there is nothing to show", () => {
    expect(backendMessage(null)).toBeUndefined();
    expect(backendMessage(undefined)).toBeUndefined();
    expect(backendMessage(" ")).toBeUndefined();
  });
});
