# KẾ HOẠCH CHI TIẾT & BÁO CÁO KIỂM THỬ TOÀN BỘ API VÀ NGHIỆP VỤ HỆ THỐNG AIRBNB

**Ngày cập nhật:** 22/11/2026  
**Phạm vi quét:** Toàn bộ 10 Microservices Backend (`Spring Boot 4.0.6`, `Spring Cloud 2025.1.1`, `Java 21`) + Frontend (`airbnb-client` - `Next.js 16.2.7`, `React 19.2.3`) + Hạ tầng (`Keycloak`, `Kafka`, `Eureka`, `PostgreSQL/H2`, `MongoDB`, `VNPay Sandbox`).  
**Tài liệu đối chiếu:**
- [DANH_SACH_DA_SUA.md](file:///c:/Users/Uyen/Downloads/airbnb/DANH_SACH_DA_SUA.md) (Toàn bộ các lỗi bảo mật, phân quyền, dòng tiền, dữ liệu đã khắc phục)
- [KE_HOACH_SUA_LOI.md](file:///c:/Users/Uyen/Downloads/airbnb/KE_HOACH_SUA_LOI.md) (Chi tiết mã lỗi `S1–S6`, `B1–B10`, `N1–N13`, `G1–G5`, `E1`, `U1–U5`, `L-3–L-7`, `A1`, `K1–K3`, `AC1–AC2`, `NO3`, `F1–F7`, `T1–T4`)
- [BAO_CAO_TEST_LUONG_DAT_PHONG.md](file:///c:/Users/Uyen/Downloads/airbnb/BAO_CAO_TEST_LUONG_DAT_PHONG.md) (Kết quả kiểm thử E2E thật qua API Gateway, Keycloak, Neon DB, VNPay Sandbox và 3 lỗi mới phát hiện khi chạy luồng E2E)
- [docs/state-machines.md](file:///c:/Users/Uyen/Downloads/airbnb/docs/state-machines.md) (Máy trạng thái chuẩn của `Booking`, `Listing` và `RefundOutbox`)
- [README.md](file:///c:/Users/Uyen/Downloads/airbnb/README.md) & [payment-service/README.md](file:///c:/Users/Uyen/Downloads/airbnb/payment-service/README.md)

---

## PHẦN 1: TỔNG QUAN KIẾN TRÚC & KẾT QUẢ CHẠY KIỂM THỬ THỰC TẾ TOÀN HỆ THỐNG

### 1.1. Sơ đồ kiến trúc & luồng gọi API giữa các Microservices

```mermaid
flowchart TD
    Client["airbnb-client (Next.js :3000)"] --> GW["api-gateway (:8888)\nPrefix: /api/v1/**\nRate Limit + Method-specific JWT Chain"]
    DISC["discovery-service (:8761)\nEureka Server (Basic Auth)"] -.-> GW
    KC["Keycloak (:8080)\nRealm: airbnb\nRoles: USER, HOST, ADMIN,\nSERVICE_PAYMENT, SERVICE_BOOKING"] -.-> GW

    GW -->|/api/v1/users/**\n/api/v1/profile/**| US["user-service (:8082)\nuser_db (Postgres)"]
    GW -->|/api/v1/listings/**| LS["listing-service (:8081)\nlisting_db (Postgres)"]
    GW -->|/api/v1/bookings/**| BS["booking-service (:8086)\nbooking_db (Postgres)"]
    GW -->|/api/v1/payments/**| PS["payment-service (:8087)\npayment_db (Postgres)"]
    GW -->|/api/v1/ratings/**| RS["rating-service (:8085)\nrating_db (Postgres)"]
    GW -->|/api/v1/wishlist/**| WS["wishlist-service (:8083)\nwishlist_db (Postgres)"]
    GW -->|/api/v1/notifications/**| NS["notification-service (:8084)\nMongoDB + SSE"]

    LS -->|Feign: Activity/Recommend| AS["activity-service (:8089)\nactivity_db (Postgres)"]
    LS -->|Feign: Check Availability| BS
    LS -->|Feign: Host Profile| US
    LS -->|Feign: Rating Summary| RS

    PS -->|Feign: Create/Confirm/Expire Booking\nToken: SERVICE_PAYMENT| BS
    PS -->|Feign: Get Decrypted Bank Account\nToken: SERVICE_PAYMENT| US
    PS -->|HTTP/IPN/QueryDR/Refund| VNP["VNPay Sandbox"]

    BS -->|Feign: Get Listing & /price-quote| LS
    BS -->|Feign: Auto-suspend Listing\nToken: SERVICE_BOOKING| LS
    BS -->|Feign: RefundOutbox -> POST /refunds/booking/{id}\nToken: SERVICE_BOOKING| PS

    RS -->|Feign: Review Context| BS
    RS -->|Feign: Reviewer Profile| US
    WS -->|Feign: Check Listing Active| LS

    US & BS & PS -->|Async Kafka\nnotification.events| NS
```

### 1.2. Bảng tổng hợp kết quả thực thi Test Suite toàn hệ thống (Đã chạy xác nhận ngày 22/11/2026)

Toàn bộ **10 service backend** và **frontend** đã được kích hoạt kiểm thử tự động trực tiếp trong quá trình lập báo cáo này:

| STT | Thành phần / Service | Cổng | Số class test | Số lượng Test | Kết quả Pass / Fail | Thời gian chạy | Trạng thái |
|---|---|---|---|---|---|---|---|
| 1 | `discovery-service` | `8761` | 2 | **5** | 5 Pass / 0 Fail | ~26.7s | ✅ **PASS (100%)** |
| 2 | `api-gateway` | `8888` | 4 | **29** | 29 Pass / 0 Fail | ~13.9s | ✅ **PASS (100%)** |
| 3 | `user-service` | `8082` | 15 | **42** | 42 Pass / 0 Fail | ~17.8s | ✅ **PASS (100%)** |
| 4 | `listing-service` | `8081` | 22 | **99** | 99 Pass / 0 Fail | ~16.8s | ✅ **PASS (100%)** |
| 5 | `booking-service` | `8086` | 9 | **44** | 44 Pass / 0 Fail | ~11.6s | ✅ **PASS (100%)** |
| 6 | `payment-service` | `8087` | 9 | **51** | 51 Pass / 0 Fail | ~64.0s | ✅ **PASS (100%)** |
| 7 | `rating-service` | `8085` | 7 | **14** | 14 Pass / 0 Fail | ~19.5s | ✅ **PASS (100%)** |
| 8 | `wishlist-service` | `8083` | 4 | **15** | 15 Pass / 0 Fail | ~17.0s | ✅ **PASS (100%)** |
| 9 | `activity-service` | `8089` | 9 | **25** | 25 Pass / 0 Fail | ~13.5s | ✅ **PASS (100%)** |
| 10 | `notification-service` | `8084` | 5 | **11** | 11 Pass / 0 Fail | ~21.3s | ✅ **PASS (100%)** |
| 11 | `airbnb-client` (Frontend) | `3000` | 2 (`Vitest`) + `tsc` + `biome` | **8** | 8 Pass / 0 Fail (`tsc` 0 lỗi, `biome format` 215 files pass) | ~8.2s | ✅ **PASS (100%)** |
| — | **TỔNG CỘNG** | — | **88 bộ test** | **343 Tests** | **343 Pass / 0 Fail** | — | ✅ **100% XANH** |

> [!NOTE]
> Phát hiện nhỏ về vận hành trong quá trình chạy test: Thư mục `payment-service` hiện thiếu file `mvnw.cmd` ở gốc thư mục (chỉ có `.mvn/wrapper/maven-wrapper.properties`, trong khi 9 service còn lại đều có đủ `mvnw` và `mvnw.cmd`). Khi chạy test trên Windows cần gọi `mvn` toàn cục hoặc dùng `..\user-service\mvnw.cmd`.

---

## PHẦN 2: KẾ HOẠCH CHI TIẾT KIỂM THỬ TOÀN HỆ THỐNG (7 GIAI ĐOẠN)

Để đảm bảo không bỏ sót bất kỳ API, luồng nghiệp vụ hay nhánh lỗi (edge case / negative case) nào, kế hoạch kiểm thử toàn hệ thống được chia thành **7 giai đoạn** từ lớp hạ tầng đến luồng tích hợp liên service:

### Giai đoạn 1: Kiểm thử Hạ tầng, Bảo mật Cấu hình & Định tuyến Gateway (`discovery-service`, `api-gateway`)
1. **Bảo mật Eureka (`E1`):**
   - Thử gọi `GET /eureka/apps` và `POST /eureka/apps/USER-SERVICE` không có Basic Auth hoặc sai mật khẩu → Phải trả về `401 Unauthorized`.
   - Gọi với tài khoản hợp lệ (`httpBasic`) không kèm CSRF token → Vượt qua tầng bảo mật (`!= 401/403`).
   - Endpoint `/actuator/health` vẫn mở (`200 OK`) cho container healthcheck.
2. **Phân tách chuỗi Filter JWT theo HTTP Method tại Gateway (`G1`, `G6`):**
   - Kiểm tra các endpoint ẩn danh (`GET /api/v1/listings/**`, `GET /api/v1/ratings/**`, `GET /api/v1/profile/**`, `GET /api/v1/bookings/availability/**`, `GET /api/v1/payments/vnpay/ipn`, `POST /api/v1/listings/search/filter`, `POST /api/v1/listings/batch`, `POST /api/v1/ratings/listings/summary`, `POST /api/v1/users/auth/**`) không cần JWT.
   - Kiểm tra mọi thao tác ghi (`POST`, `PUT`, `PATCH`, `DELETE`) lên `/api/v1/listings/**`, `/api/v1/ratings/**`, `/api/v1/profile/**` và mọi path `/api/v1/listings/admin/**` bắt buộc có JWT hợp lệ; thử kỹ thuật path traversal (`/api/v1/listings/batch/../../payments/refunds/booking/1`) phải bị chặn bởi secure chain (`401`).
3. **Chống giả mạo Header định danh (`ForwardUserIdGatewayFilter`):**
   - Request nặc danh cố tình truyền `X-Keycloak-User-Id`, `X-User-Id`, `X-Gateway-Auth` → Gateway phải xoá sạch trước khi chuyển tiếp.
   - Request có JWT hợp lệ nhưng cố tình truyền `X-User-Id: forged-user` → Gateway phải ghi đè bằng `jwt.getSubject()`.
4. **Rate Limit chống spam đăng ký/đăng nhập (`G4`):**
   - Gửi quá ngưỡng cấu hình (`GATEWAY_AUTH_RATE_LIMIT_PER_MINUTE`, mặc định 20 req/phút, test với ngưỡng 3) từ cùng 1 IP TCP tới `/api/v1/users/auth/register` hoặc `/login` → Trả về `429 Too Many Requests`.
   - Thử giả mạo header `X-Forwarded-For: 1.1.1.x` liên tục đổi IP → Vẫn bị chặn `429` theo IP kết nối TCP thật.

### Giai đoạn 2: Kiểm thử Xác thực, Hồ sơ Người dùng & Quy trình Duyệt Tài khoản Ngân hàng Host (`user-service`)
1. **Đăng ký, Đăng nhập, Refresh Token & Logout (`N12`, `F1`, `U5`):**
   - Validate dữ liệu đăng ký: từ chối username rỗng, password ngắn, email sai định dạng, khách dưới 18 tuổi (`dateOfBirth > today - 18 years`).
   - Cơ chế bù trừ (Compensation): Khi tạo user trên Keycloak thành công nhưng lưu DB cục bộ lỗi → Tự động gọi `deleteUser` xoá tài khoản vừa tạo trên Keycloak.
   - Bảo mật trao đổi token (`N12`): `client_secret` và `password` phải gửi trong `application/x-www-form-urlencoded` body, không nằm trên `@QueryMap` URL; `toString()` không in lộ mật khẩu; response JSON trả về client không bao giờ chứa `refresh_token` (chỉ đặt trong cookie `HttpOnly; Path=/api/v1/users/auth`).
   - Lưu trữ ngày sinh (`U5`): Cột `date_of_birth` trong DB có kiểu `DATE` (`LocalDate`), không bị lệch ngày do múi giờ.
2. **Quy trình đăng ký và duyệt tài khoản nhận tiền để lên Host (`U1`, `N6`, `N7`):**
   - Khóa mã hóa AES (`N6`): Thiếu `HOST_PAYOUT_ENCRYPTION_KEY` thì service từ chối khởi tạo (`IllegalStateException`); số tài khoản lưu DB ở dạng ciphertext, trả về API thông thường chỉ hiển thị dạng che (`******1432`).
   - Tạo tài khoản nhận tiền (`U1`): User gọi `POST /host-payout-accounts` → Trạng thái luôn là `PENDING_VERIFICATION`, chưa được gán role `HOST`; nếu đã có tài khoản `VERIFIED` làm mặc định thì tài khoản mới chưa duyệt không làm mất cờ mặc định của tài khoản cũ.
   - Phân quyền duyệt (`U1`): Chỉ `ADMIN` được gọi `GET /host-payout-accounts/admin`, `PUT /admin/{id}/verify`, `PUT /admin/{id}/reject`. Khi `verify` thành công → Chuyển `VERIFIED`, đặt làm default và gọi Keycloak gán role `HOST` (nếu gán role Keycloak lỗi thì rollback transaction). Tài khoản đã `REJECTED` không thể `verify` hoặc `reject` lại (`409 Conflict`).
   - Phân quyền đọc số tài khoản đầy đủ đã giải mã (`N7`): Endpoint `GET /host-payout-accounts/{hostId}/default` và `/account/{accountId}` chỉ chấp nhận token có realm role `SERVICE_PAYMENT` hoặc `ADMIN`. Token chỉ có claim `azp = "payment_service"` (mô hình cũ) hoặc token `HOST`/`USER` đều bị chặn (`403 Forbidden`).

### Giai đoạn 3: Kiểm thử Quản lý Phòng, Giá Động, Tìm kiếm Tiếng Việt & Đình chỉ Phòng (`listing-service`)
1. **Tạo phòng, Hiển thị & Xoá mềm (`L-4`, `L-5`, `L-6`):**
   - Phòng ở trạng thái `DRAFT`/`INACTIVE` chỉ chủ phòng hoặc Admin xem được; khách ẩn danh hoặc người khác gọi `GET /listings/{id}` nhận lỗi.
   - Ẩn địa chỉ chính xác: Khách xem phòng `ACTIVE` chỉ thấy `city, state, country`, `postalCode = null`, tọa độ `latitude`/`longitude` làm tròn 2 chữ số thập phân.
   - Phân trang danh sách công khai (`L-6`) và Admin (`L-5`): `GET /listings` giới hạn tối đa `100` bản ghi/trang, trả metadata qua header `X-Total-Count`, `X-Page`, `X-Page-Size`, `X-Has-More`; bỏ collection khỏi `@EntityGraph` để Hibernate không phân trang trong bộ nhớ (`fail_on_pagination_over_collection_fetch=true`).
   - Xoá mềm (`L-4`): Không cho xoá phòng đang có booking hiệu lực; khi xoá phòng hợp lệ thì gán `deletedAt` và chuyển `INACTIVE`, tự động ẩn khỏi mọi câu truy vấn JPQL lẫn Native SQL trang chủ.
2. **Bảo mật IDOR Ảnh phòng (`S5`, `N8`, `L-7`):**
   - Chủ phòng A gọi `GET`, `PUT`, `DELETE`, `PATCH /set-cover`, `PUT /reorder` trên `/listings/{listingA}/photos/{photoOfListingB}` → Bị chặn với mã lỗi `PHOTO_NOT_BELONGS_TO_LISTING` trước khi chạm vào dữ liệu (đặc biệt `setCoverPhoto` không được xoá cờ cover hiện tại của phòng A khi `photoId` là của phòng B).
3. **Máy trạng thái Kích hoạt / Đình chỉ phòng (`L-SUSP`, `N9`, `L-3`, `N13`):**
   - Kích hoạt (`PATCH /activate`): Phòng thiếu giá (`basePrice <= 0`), thiếu ảnh hoặc thiếu nội quy (`houseRules`) bị từ chối kích hoạt.
   - Chặn Host tự mở khóa phòng bị đình chỉ (`L-SUSP`, `N9`): Khi phòng đang `SUSPENDED` hoặc `PENDING_APPROVAL`, Host gọi `PATCH /activate` hoặc lách qua 2 bước `PATCH /deactivate` rồi `PATCH /activate` đều bị chặn bởi mã lỗi `LISTING_STATUS_LOCKED` (`2010`, HTTP `409`).
   - Đình chỉ & Gỡ đình chỉ (`L-3`, `N13`): `PATCH /{id}/suspend` cho phép `ROLE_ADMIN` hoặc `ROLE_SERVICE_BOOKING` (khi host vượt ngưỡng phạt). Khi Admin gọi `PATCH /{id}/unsuspend` hoặc khi job `ListingSuspensionExpiryJob` tự gỡ đình chỉ hết hạn (`suspendedUntil <= now`): nếu phòng đủ điều kiện thì về `ACTIVE`, nếu thiếu ảnh/giá/nội quy thì về `INACTIVE` (không bao giờ lọt phòng rỗng ra `ACTIVE`).
4. **Tính giá động (`/price-quote`) & Tìm kiếm SQL (`B5`, `B6`, `B7`):**
   - Thuật toán tính giá (`B5` - `StayPriceCalculator`): Ưu tiên `CustomPricing` theo ngày > `weekendPrice` (chỉ áp dụng đêm Thứ Sáu & Thứ Bảy) > `basePrice`; giảm giá tuần (`>= 7 đêm`) và giảm giá tháng (`>= 28 đêm`, nếu không cấu hình giảm giá tháng thì fallback về giảm giá tuần); `serviceFeePercentage` tính trên tổng tiền đêm sau giảm giá + `cleaningFee` cố định. Endpoint `GET /listings/{id}/price-quote` trả đúng số tiền trang chi tiết hiển thị mà không cần gọi remote sang service khác.
   - Bỏ dấu tiếng Việt (`B6` - `VietnameseTextFolding`): Bảng `ACCENTED` và `PLAIN` đồng bộ 100% giữa Java và SQL `translate()`, bao gồm cả chữ hoa (`ĐÀ NẴNG`, `Đắk Lắk`, `Thừa Thiên Huế`, `Bà Rịa – Vũng Tàu`...).
   - Lọc bán kính và tiện nghi trong SQL trước khi cắt `limit` (`B7`): Tìm kiếm theo tọa độ + bán kính (`radiusKm`) và danh sách tiện nghi (`amenityIds` / `amenityNames` theo ngữ nghĩa `containsAll`) được thực thi ngay trong SQL; kết hợp lọc lịch trống theo từng cửa sổ ứng viên (`AVAILABILITY_WINDOW_FACTOR`).

### Giai đoạn 4: Kiểm thử Luồng Đặt phòng, Giữ lịch, Vòng đời Lưu trú, Huỷ phòng & Khiếu nại (`booking-service`)
1. **Ràng buộc Tạo Booking & Giữ phòng (`B5`, `B9`, `B10`):**
   - Chặn ngày quá khứ (`B9`): `checkInDate` phải `>= LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))`.
   - Giới hạn giữ phòng chờ thanh toán (`B10`): Mỗi khách chỉ được giữ tối đa `3` booking `PENDING_PAYMENT` chưa hết hạn (`Too many unpaid bookings`).
   - Chống trùng lịch & Khóa đồng thời: Dùng advisory lock theo `listingId` (`tryAcquireListingBookingLock`) + kiểm tra chồng lấn ngày; nếu khóa đang bận thì trả lỗi ngay (`Another booking is being processed`).
   - Đồng bộ giá (`B5`): Gọi `listingClient.getPriceQuote(...)` (đã gắn `@DateTimeFormat(iso = ISO.DATE)`) để lấy báo giá chuẩn và lưu snapshot vào booking.
2. **Xác thực Service-to-Service & Vòng đời Lưu trú (`S3`, `B8`, `K1`, `K3`):**
   - Xác nhận thanh toán (`S3`): `POST /bookings/{id}/status` chỉ cho phép caller có realm role `SERVICE_PAYMENT` (từ chối user thường và từ chối token chỉ có `azp = "payment_service"`).
   - Tự động chuyển trạng thái lưu trú (`B8`): Không cho phép gọi API để ép trạng thái sang `CHECKED_IN`/`CHECKED_OUT`/`COMPLETED`. Scheduler `advanceStayLifecycle` tự động chuyển `CONFIRMED -> CHECKED_IN -> CHECKED_OUT -> COMPLETED` (sau 24h cửa sổ khiếu nại) và đóng dấu thời gian `checkedInAt`, `checkedOutAt`, `completedAt`. Khi đã `CHECKED_OUT` hoặc `COMPLETED` thì ngay cả Admin cũng không thể `CANCELLED_BY_ADMIN`.
   - Thống nhất kiểm quyền Admin (`K1` - `ServiceRoles.isAdmin`) và giới hạn tìm kiếm văn bản của Admin ở `1000` bản ghi mới nhất (`K3`).
3. **Huỷ phòng, Làm tròn Tiền hoàn, Outbox Hoàn tiền & Khiếu nại (`B1`, `A1`, `S2-b`, `N13`):**
   - Làm tròn tiền hoàn (`B1` - `CurrencyAmounts`): Làm tròn theo đơn vị nhỏ nhất của tiền tệ (`VND` = 0 chữ số thập phân, `USD` = 2 chữ số thập phân). Ví dụ: `1.500.001 VND` hoàn 50% theo chính sách `MODERATE` ra đúng `750.001 VND` (`scale = 0`, `longValueExact()` không ném lỗi). Admin quyết định hoàn tiền một phần (`PARTIAL_REFUND`) cho đơn `VND` nếu nhập số lẻ thập phân (`1000.5`) sẽ bị từ chối ngay trước khi lưu quyết định.
   - Outbox hoàn tiền (`A1`, `S2-b`): Khi khách huỷ, chủ nhà huỷ hoặc Admin xử lý khiếu nại có hoàn tiền, lệnh hoàn tiền được ghi vào bảng `refund_outbox` (`Propagation.MANDATORY` chung transaction với việc đổi trạng thái booking). Sau khi commit, worker `RefundOutboxService` mới gửi sang `payment-service` bằng token client-credentials `booking_service` (`ROLE_SERVICE_BOOKING`), hỗ trợ retry exponential backoff (`30s * 2^n`), nếu `payment-service` trả `409 Refund already exists` thì đánh dấu `SENT` (idempotent), lỗi 4xx khác đánh dấu `FAILED`.

### Giai đoạn 5: Kiểm thử Thanh toán VNPay, Hoàn tiền Đồng thời,的对账 (Reconciliation) & Payout (`payment-service`)
1. **Phân quyền & Chống giả mạo Giao dịch (`S2`, `S4`, `IDOR-1`, `N1`, `N2`, `N3`):**
   - Xoá bỏ hoàn toàn endpoint `POST /transactions` và hàm `processPayment` (`S4`).
   - Không nhận `userId` từ `@RequestParam` ở mọi controller (`IDOR-1`); `PaymentMethodController` luôn lấy chủ sở hữu từ `jwt.getSubject()`, kiểm tra quyền sở hữu trước khi xoá hoặc trước khi xoá cờ default cũ (`N3`).
   - Đọc giao dịch (`N1`): `GET /transactions/{id}` và `/booking/{bookingId}` chỉ trả dữ liệu cho `payer`, `payee` hoặc `ADMIN`. Danh sách theo user chỉ cho chính user đó hoặc `ADMIN`.
   - Đọc & Tạo hoàn tiền (`N2`, `S2`): `GET /refunds/**` chỉ cho `ADMIN`; `POST /refunds/booking/{bookingId}` chỉ cho phép realm role `SERVICE_BOOKING` (từ chối cả `ADMIN`, `USER`, `SERVICE_PAYMENT` và token chỉ có `azp`).
2. **Checkout, Giải phóng Giữ phòng khi lỗi & Múi giờ VNPay (`B2`, `B10`, `P-TZ`):**
   - Mọi mốc thời gian gửi sang VNPay (`vnp_CreateDate`, `vnp_ExpireDate`, `vnp_TransactionDate` của `refund` và `querydr`) đều quy đổi chuẩn sang `Asia/Ho_Chi_Minh` (`GMT+7`) bất kể máy chủ chạy ở múi giờ `UTC` (`P-TZ`).
   - Thời hạn link thanh toán VNPay luôn ngắn hơn thời hạn giữ phòng 3 phút (`hold.minusMinutes(3)`) và không bao giờ nằm trong quá khứ (`B2`).
   - Giải phóng lịch phòng khi Checkout lỗi (`B10`): Nếu sau khi tạo booking `PENDING_PAYMENT` mà Host chưa có tài khoản ngân hàng `VERIFIED` (trả về `409 Conflict`) hoặc lỗi ký URL VNPay, `payment-service` tự động gọi `booking-service` chuyển trạng thái booking sang `EXPIRED` để nhả lịch ngay lập tức.
3. **Thanh toán muộn (Late IPN / Reconciliation) & Chống Hoàn tiền Vượt mức Đồng thời (`B2`, `B3`, `P-SCH`):**
   - Thanh toán đến muộn (`B2`): Khi IPN hoặc job đối soát (`querydr`) báo thanh toán thành công nhưng booking đã `EXPIRED` (hoặc `booking-service` trả `409/422` không thể confirm), hệ thống vẫn ghi nhận `Payment = PAID` + tạo `Transaction (COMPLETED)` rồi **tự động kích hoạt hoàn tiền 100%** (`refundUnconfirmableBookingPayment`, idempotent). Nếu `booking-service` đang sập tạm thời (`502/503`), ném lỗi để VNPay IPN retry chứ không hoàn tiền nhầm.
   - Hoàn tiền đồng thời (`B3`): Khóa bi quan `SELECT ... FOR UPDATE` (`LockModeType.PESSIMISTIC_WRITE`) trên dòng `Payment`, cộng tổng cả các khoản hoàn đang `PENDING`/`PROCESSING` lẫn `COMPLETED` trước khi gọi VNPay. Kiểm thử 2 luồng chạy song song trên H2 (`ConcurrentRefundTest`): 2 yêu cầu hoàn `600.000đ` cùng lúc trên đơn `1.000.000đ` → chỉ đúng 1 luồng được gọi sang VNPay.
   - Đối soát & Payout theo lô (`P-SCH`): `PaymentReconciliationService` phân trang keyset ngoài transaction DB; `PayoutRepository.findDueForProcessing` dùng `PESSIMISTIC_WRITE` kèm `SKIP LOCKED` (`timeout = -2`).

### Giai đoạn 6: Kiểm thử Đánh giá, Yêu thích, Gợi ý Hành vi & Thông báo (`rating`, `wishlist`, `activity`, `notification`)
1. **Đánh giá (`rating-service`):**
   - Khi tạo đánh giá (`POST /ratings`), hệ thống lấy thông tin người đánh giá thật từ `user-service` và kiểm tra ngữ cảnh booking `COMPLETED` từ `booking-service` (bỏ qua tên/avatar giả mạo do client gửi lên).
   - Chỉ chấp nhận ảnh đánh giá từ URL `https://res.cloudinary.com/...`; ẩn `bookingId` và `hostId` nội bộ khi serialize JSON trả ra public; giới hạn batch summary tối đa 100 `listingIds`.
2. **Danh sách yêu thích (`wishlist-service`):**
   - Không cho phép đổi tên hoặc xoá bộ sưu tập mặc định (`isDefault = true`); cắt khoảng trắng khi kiểm tra trùng tên; bắt lỗi constraint trùng tên đồng thời (`uq_wishlist_category_user_name`); giới hạn tối đa 50 bộ sưu tập/user và 200 phòng/bộ sưu tập.
   - Khi thêm phòng vào wishlist, gọi `listing-service` kiểm tra phòng phải tồn tại và đang `ACTIVE` (`W1` + `L-4`).
3. **Gợi ý & Hành vi người dùng (`activity-service` - `AC1`, `AC2`):**
   - Luôn ghi nhận `keycloakUserId` từ `jwt.getSubject()`, không tin `userId` trong body; sự kiện `BOOKING` chỉ cho phép `booking-service` gửi (`403` nếu user thường tự gửi).
   - Chống thao túng gợi ý (`AC1`): Dedupe theo `(user, listing, eventType, ngày UTC)` — gửi batch 100 sự kiện `WISHLIST` trùng nhau trong cùng 1 ngày chỉ lưu đúng 1 bản ghi.
   - Tối ưu chi phí gợi ý (`AC2`): Sự kiện `VIEW` và `CLICK` không xoá cache gợi ý; chỉ sự kiện `WISHLIST` và `BOOKING` mới xoá cache của đúng user đó. Mọi truy vấn tổng hợp giới hạn trong cửa sổ `90 ngày` trên 5 index DB.
4. **Thông báo (`notification-service` - `P-TOPIC`, `NO3`):**
   - Lắng nghe đúng topic `notification.events` (đã đồng bộ với `payment-service`); khởi tạo 2 compound index MongoDB (`user_created_idx`, `user_read_created_idx`); lọc bỏ metadata nhạy cảm/đường dẫn phishing (`href` lạ) trước khi lưu thông báo; chỉ cho phép đánh dấu đã đọc trên thông báo của chính mình (`404` nếu của người khác).

### Giai đoạn 7: Kiểm thử Bảo mật & Chất lượng Frontend (`airbnb-client`)
- **Lưu trữ Token (`F1`):** Access token chỉ nằm trong biến bộ nhớ RAM (`authStorage`), tự động dọn sạch `access_token` và `refresh_token` cũ trong `localStorage` khi tải trang; không bao giờ cho phép JS đọc/ghi `refresh_token`.
- **Chống Open Image Proxy & Bảo mật Header (`F3` + `CSP`):** `next.config.ts` chỉ cho phép các host HTTPS cố định (`res.cloudinary.com`, `images.unsplash.com`, `lh3.googleusercontent.com` và biến môi trường `IMAGE_REMOTE_HOSTS`), cấm wildcard `*`; gắn header `Content-Security-Policy: frame-ancestors 'none'; object-src 'none'` và `X-Content-Type-Options: nosniff` cho toàn bộ route.

---

## PHẦN 3: BÁO CÁO CHI TIẾT CÁC API ĐÃ TEST & ĐỐI CHIẾU CÁC TRƯỜNG HỢP LỖI

Dưới đây là bảng kiểm kê **toàn bộ 97 API endpoints** trên toàn hệ thống, trạng thái kiểm thử (Unit/Integration Test + E2E Test thực tế) và các trường hợp lỗi (Negative / Edge Cases) đã được kiểm chứng:

### 3.1. `discovery-service` (:8761) & `api-gateway` (:8888)

| Endpoint / Cơ chế | Method | Quyền truy cập | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| `/eureka/apps/**` | `GET`, `POST` | Basic Auth | `EurekaSecurityTest` + E2E | • Không có Basic Auth → `401`<br>• Sai mật khẩu → `401`<br>• Đúng Basic Auth, không CSRF → Cho qua | ✅ Đã phủ hết |
| `/actuator/health` | `GET` | Public | `EurekaSecurityTest` | • Gọi không cần auth → `200 OK` | ✅ Đã phủ hết |
| Định tuyến `/api/v1/**` & Chuỗi Filter JWT | `ALL` | Tuỳ route & method | `PublicEndpointsMatcherTest` (22 cases) + E2E | • `POST/PUT/PATCH/DELETE` lên `/listings/**`, `/ratings/**`, `/profile/**` không JWT → Chặn `401`<br>• Path traversal `/listings/batch/../../payments/refunds/booking/1` → Chặn `401` | ✅ Đã phủ hết |
| Header Identity Stripping | `ALL` | Gateway Filter | `ForwardUserIdGatewayFilterTest` | • Request nặc danh chèn `X-User-Id`, `X-Keycloak-User-Id`, `X-Gateway-Auth` → Bị xoá sạch<br>• Request có JWT chèn `X-User-Id` giả → Bị ghi đè bằng `jwt.sub` | ✅ Đã phủ hết |
| Rate Limit `/api/v1/users/auth/**` | `POST` | Public (Giới hạn IP) | `AuthRateLimitFilterTest` | • Vượt ngưỡng request/phút trên 1 IP → `429 Too Many Requests`<br>• Giả mạo `X-Forwarded-For` đổi IP liên tục → Vẫn bị chặn `429` theo IP TCP | ✅ Đã phủ hết |

### 3.2. `user-service` (:8082 — Route Gateway: `/api/v1/users/**` & `/api/v1/profile/**`)

| API Endpoint | Method | Quyền | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| `/auth/register` | `POST` | Public | `UserRegistrationCompensationTest`, `RequestValidationTest`, E2E | • Username/ tên rỗng, email sai, mật khẩu ngắn, tuổi < 18 → `400`<br>• Trùng username trên Keycloak → `409` (không lộ body nội bộ Keycloak)<br>• Lưu DB lỗi sau khi tạo user Keycloak → Tự động xoá user trên Keycloak + `500` an toàn | ✅ Đã phủ hết |
| `/auth/login` | `POST` | Public | `HostPayoutAccountAuthorizationTest`, `TokenExchangeResponseTest`, E2E | • Gửi credential trong form body (không nằm trên URL query)<br>• Response JSON không lộ `refresh_token` (chỉ đặt cookie `HttpOnly`) | ✅ Đã phủ hết |
| `/auth/refresh` | `POST` | Cookie `refresh_token` | `GlobalExceptionHandlerTest` | • Thiếu cookie `refresh_token` → `400 Bad Request` | ✅ Đã phủ hết |
| `/auth/logout` | `POST` | Public / Cookie | `UserControllerTest` | • Thu hồi refresh token trên Keycloak và trả `Set-Cookie` với `Max-Age=0; HttpOnly` | ✅ Đã phủ hết |
| `/auth/me` | `GET` | User JWT | `UserControllerTest`, `UserProfileIdentitySyncTest`, E2E | • Lấy theo `jwt.sub`<br>• User không tồn tại → `404` (không in lại ID nhạy cảm trong message) | ✅ Đã phủ hết |
| `/auth/me` | `PUT` | User JWT | `DateOfBirthTypeTest`, `UserProfileIdentitySyncTest` | • Đồng bộ họ tên sang Keycloak<br>• Lưu & trả `dateOfBirth` đúng kiểu `LocalDate` (`DATE`), không lệch múi giờ | ✅ Đã phủ hết |
| `/auth/me/avatar` | `POST` | User JWT | `CloudinaryServiceTest`, `GlobalExceptionHandlerTest` | • File rỗng → `400`<br>• Giả mạo MIME header (`image/png` nhưng nội dung là `<script>`) → Bị chặn bởi kiểm tra magic bytes | ✅ Đã phủ hết |
| `/uploads/images` | `POST` | User JWT | `CloudinaryServiceTest` | • Truyền `folder` ngoài danh sách cho phép (`other-user/private`) → `400 Unsupported` | ✅ Đã phủ hết |
| `/profile/{id}` | `GET` | Public | `PublicProfileServiceTest` | • Khi `listing-service` hoặc `rating-service` sập → Vẫn trả hồ sơ kèm `unavailableSections: ["reviews", "listings", "ratingSummary"]` thay vì nổ `500` | ✅ Đã phủ hết |
| `/public/{keycloakUserId}`<br>`/public/by-user-id/{userId}`<br>`/public/batch` | `GET`<br>`GET`<br>`POST` | Public | `PublicProfileServiceTest`, `RequestValidationTest` | • Trả đúng cờ `identityVerified` từ `HostProfile`<br>• Batch vượt quá 100 ID → `400 Bad Request` | ✅ Đã phủ hết |
| `/host-payout-accounts` | `POST` | User JWT | `HostPayoutAccountServiceTest`, E2E | • Tạo mới luôn ở `PENDING_VERIFICATION`, không tự lên `HOST`<br>• Tạo thêm TK mới khi đã có TK `VERIFIED` không làm mất cờ default của TK đã duyệt | ✅ Đã phủ hết |
| `/host-payout-accounts/me` | `GET` | User JWT | `HostPayoutAccountServiceTest` | • Chỉ trả số tài khoản đã che (`******1432`) của chính user đang đăng nhập | ✅ Đã phủ hết |
| `/host-payout-accounts/{hostId}/default`<br>`/host-payout-accounts/account/{accountId}` | `GET` | `SERVICE_PAYMENT` hoặc `ADMIN` | `HostPayoutAccountAuthorizationTest`, `HostPayoutAccountServiceTest`, E2E | • Token `USER`, `HOST`, hoặc chỉ có `azp="payment_service"` hoặc `service_payment` chữ thường → `403 Forbidden`<br>• Host chưa có TK `VERIFIED` → `404 Not Found` | ✅ Đã phủ hết |
| `/host-payout-accounts/admin`<br>`/host-payout-accounts/admin/{id}/verify`<br>`/host-payout-accounts/admin/{id}/reject` | `GET`<br>`PUT`<br>`PUT` | `ADMIN` | `HostPayoutAccountAdminAuthorizationTest`, `HostPayoutAccountServiceTest`, E2E | • User/Host/Service gọi → `403 Forbidden`<br>• Verify TK đã `REJECTED` hoặc Reject lại → `409 Conflict`<br>• Lỗi gán role `HOST` trên Keycloak khi verify → Rollback transaction | ✅ Đã phủ hết |
| `/admin/users`<br>`/admin/users/{id}/block`<br>`/admin/users/{id}/unblock`<br>`/admin/users/sync-keycloak` | `GET`<br>`PUT`<br>`PUT`<br>`PUT` | `ADMIN` | Code Review & Phân quyền Controller | • Kiểm tra `hasRealmRole(jwt, "ADMIN")` → Không phải Admin trả `403`<br>•*(Ghi chú: Chưa có class unit test riêng cho `AdminUserController`, đã đưa vào danh sách bổ sung nếu cần mở rộng)* | ⚠️ Đã kiểm tra guard code |

### 3.3. `listing-service` (:8081 — Route Gateway: `/api/v1/listings/**`)

| API Endpoint | Method | Quyền | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| `/listings` | `POST` | `ROLE_HOST` | E2E (`BAO_CAO_TEST_LUONG_DAT_PHONG.md`) | • Tạo phòng mới ở trạng thái `DRAFT` | ✅ Đã phủ hết |
| `/listings/{id}` | `PUT` | `@CanManageListing` | `ListingAuthorizationServiceTest` | • Host khác không sở hữu phòng gọi sửa → `403 Forbidden` | ✅ Đã phủ hết |
| `/listings/{id}` | `DELETE` | `@CanManageListing` | `ListingServiceVisibilityTest`, `ListingRepositoryQueryTest` | • Phòng đang có booking hiệu lực → Từ chối xoá<br>• Phòng không tồn tại hoặc đã xoá mềm → `404 LISTING_NOT_FOUND`<br>• Xoá mềm gán `deletedAt` + `INACTIVE`, ẩn khỏi mọi query JPQL & Native | ✅ Đã phủ hết |
| `/listings/{id}` | `GET` | Public / Owner / Admin | `ListingServiceVisibilityTest`, E2E | • Khách ẩn danh xem phòng `DRAFT`/`INACTIVE` → Từ chối<br>• Chủ phòng xem phòng `DRAFT` của mình → Cho phép<br>• Khách xem phòng `ACTIVE` → Ẩn địa chỉ chi tiết, ẩn `postalCode`, làm tròn toạ độ | ✅ Đã phủ hết |
| `/listings` | `GET` | Public | `ListingServiceVisibilityTest`, `ListingRepositoryQueryTest`, E2E | • Truyền `size=10000` → Bị giới hạn ở `MAX_PUBLIC_PAGE_SIZE (100)`<br>• Truyền `page=-3, size=0` → Tự chuẩn hoá về `page=0, size=50` | ✅ Đã phủ hết |
| `/listings/batch` | `POST` | Public / Internal | `ListingBatchRequestTest`, `ListingRepositoryQueryTest` | • Truyền > 100 IDs → `400 Bad Request`<br>• Không trả về phòng đã xoá mềm | ✅ Đã phủ hết |
| `/listings/admin`<br>`/listings/admin/items` | `GET` | `ROLE_ADMIN` | `ListingRepositoryQueryTest`, `PublicEndpointsMatcherTest` | • Không có JWT ở Gateway → `401`<br>• Phân trang kèm `@BatchSize` không gây lỗi `HHH90003004` (in-memory pagination) | ✅ Đã phủ hết |
| `/listings/host/{hostId}`<br>`/listings/host/{hostId}/paginated` | `GET` | Public / Owner hoặc Admin | `ListingRepositoryQueryTest` | • Tự động loại bỏ phòng đã xoá mềm; chuẩn hoá `sort`, `direction`, `size` | ✅ Đã phủ hết |
| `/listings/search`<br>`/listings/search/filter` | `GET`<br>`POST` | Public | `ListingServiceSearchV2Test`, `ListingRepositoryQueryTest`, `VietnameseTextFoldingTest`, `ListingFilterRequestValidationTest` | • `minPrice > maxPrice`, `checkIn > checkOut`, có `latitude` nhưng thiếu `longitude` → `400`<br>• Tìm `"Đà Nẵng"`, `"ĐÀ NẴNG"`, `"Khanh Hoa"` không dấu/có dấu đều khớp<br>• Lọc bán kính (`radiusKm`) và tiện nghi (`containsAll`) chạy trong SQL trước khi cắt `limit`<br>• Khi có ngày `checkIn/checkOut`, duyệt tối đa `MAX_AVAILABILITY_WINDOWS` cửa sổ để lọc phòng trống | ✅ Đã phủ hết |
| `/listings/sections`<br>`/listings/{id}/activity` | `GET`<br>`POST` | Public / Auth | `ListingServiceRecommendationTest`, `RecommendationClientTest`, `RecentlyViewedClientTest` | • User đã đăng nhập: hiển thị mục `recommendations-for-you` và `recently-viewed` lên đầu<br>• User ẩn danh: ẩn mục cá nhân hoá, fallback về danh sách phổ biến | ✅ Đã phủ hết |
| `/listings/{id}/activate`<br>`/listings/{id}/deactivate` | `PATCH` | `@CanManageListing` | `ListingServiceStatusTransitionTest`, `ListingServiceVisibilityTest`, E2E | • Kích hoạt phòng thiếu giá/ảnh/nội quy → Từ chối<br>• Phòng đang `SUSPENDED` hoặc `PENDING_APPROVAL`: gọi `activate` hoặc lách qua `deactivate` rồi `activate` đều bị chặn `409 LISTING_STATUS_LOCKED (2010)`<br>• Huỷ kích hoạt phòng đang có booking → Từ chối | ✅ Đã phủ hết |
| `/listings/{id}/suspend`<br>`/listings/{id}/unsuspend` | `PATCH` | `ROLE_ADMIN` (+ `ROLE_SERVICE_BOOKING` cho `suspend`) | `ListingServiceSuspensionTest`, `ListingRepositoryQueryTest` | • Gỡ đình chỉ (`unsuspend`) trên phòng không ở trạng thái `SUSPENDED` → Từ chối `LISTING_NOT_SUSPENDED`<br>• Gỡ đình chỉ (hoặc hết hạn `suspendedUntil`) trên phòng thiếu ảnh/giá/nội quy → Chuyển về `INACTIVE` thay vì `ACTIVE` | ✅ Đã phủ hết |
| `/listings/{id}/price-quote`<br>`/listings/{id}/detail` | `GET` | Public | `StayPriceCalculatorTest`, `ListingDetailServiceTest`, E2E | • Phòng không `ACTIVE` hoặc `checkIn == checkOut` → Từ chối<br>• Vượt quá `maxGuests` hoặc mang thú cưng khi `petsAllowed = false` → Từ chối<br>• Tính chuẩn giá ngày lễ (`CustomPricing`) > cuối tuần (T6, T7) > ngày thường + giảm giá tuần/tháng + phí dịch vụ & dọn dẹp | ✅ Đã phủ hết |
| `/listings/{id}/photos/**` (`POST`, `PUT /{photoId}`, `DELETE /{photoId}`, `GET /{photoId}`, `GET`, `PATCH /{photoId}/set-cover`, `PUT /reorder`) | `ALL` | `@CanManageListing` / Public `GET` | `ListingPhotoServiceOwnershipTest`, E2E | • **IDOR (`S5`, `N8`, `L-7`):** Dùng `listingA` của mình nhưng truyền `photoId` của `listingB` cho mọi hàm `get`, `update`, `delete`, `setCover`, `reorder` → Bị chặn `PHOTO_NOT_BELONGS_TO_LISTING`, không làm mất ảnh cover hiện tại của `listingA` | ✅ Đã phủ hết |
| `/listings/{id}/pricing` (`POST`, `GET`, `DELETE`)<br>`/listings/{id}/custom-pricing` (`POST`, `GET`, `DELETE`, `DELETE /all`) | `ALL` | `@CanManageListing` / Public `GET` | `StayPriceCalculatorTest`, `ListingDetailServiceTest`, E2E | • Tạo cấu hình giá và áp dụng trong `/price-quote` & `/detail` | ✅ Đã phủ hết |
| `/listings/{id}/house-rules` (`POST`, `GET`, `DELETE`) | `ALL` | `@CanManageListing` / Public `GET` | `HouseRulesServiceTest`, E2E | • Cập nhật nội quy đồng thời cập nhật giờ `checkInStartTime`, `checkInEndTime`, `checkOutTime` trên `Listing` trong cùng transaction | ✅ Đã phủ hết |
| `/listings/{id}/amenities` (`POST /{amenityId}`, `DELETE /{amenityId}`, `GET`, `PUT`, `PUT /names`)<br>`/amenities` (`POST`, `PUT`, `DELETE`, `GET`, `GET /category/{cat}`) | `ALL` | `@CanManageListing` / `ROLE_ADMIN` / Public `GET` | `ListingAmenityServiceTest`, `AmenityServiceTest` | • Danh mục tiện nghi không hợp lệ (`not-a-category`) → `INVALID_AMENITY_CATEGORY`<br>• Cập nhật danh sách tiện nghi không tạo bản ghi trùng lặp | ✅ Đã phủ hết |
| `/listings/{id}/availability` (`POST`, `GET`, `GET /check`, `GET /bookable`, `POST /block`, `POST /unblock`) | `ALL` | `@CanManageListing` / Public `GET` | `AvailabilityCalendarServiceTest`, `AvailabilityClientTest` | • Ngày không có bản ghi cấu hình được trả về `isAvailable = false`<br>• Khi `booking-service` sập, `AvailabilityClient` fail-closed (`isAvailable = false`) để tránh đặt trùng phòng | ✅ Đã phủ hết |
| `/listings/{id}/access-info` (`POST`, `GET`, `DELETE`) | `ALL` | `@CanManageListing` | `ListingAuthorizationServiceTest` | • Cả 3 thao tác `POST`, `GET`, `DELETE` thông tin khoá cửa/mật khẩu wifi đều gắn `@CanManageListing` (khách ngoài không đọc trộm được) | ✅ Đã phủ hết |

### 3.4. `booking-service` (:8086 — Route Gateway: `/api/v1/bookings/**`)

| API Endpoint | Method | Quyền | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| `/availability`<br>`/availability/calendar`<br>`/availability/batch`<br>`/availability/active-bookings` | `GET`<br>`GET`<br>`POST`<br>`GET` | Public | `BookingFlowV2RulesTest`, `BatchAvailabilityRequestTest`, E2E | • `checkIn > checkOut` hoặc batch > 100 `listingIds` → `400`<br>• Trả chính xác danh sách từng đêm bị chiếm lịch | ✅ Đã phủ hết |
| `/` (Create Booking) | `POST` | User JWT (hoặc qua Checkout) | `BookingFlowV2RulesTest`, `BookingMoneyAndGuardRulesTest`, E2E | • Ngày `checkIn < hôm nay (GMT+7)` → Từ chối (`B9`)<br>• Khách đang có `>= 3` booking `PENDING_PAYMENT` → Từ chối (`B10`)<br>• Advisory lock của phòng đang bận → Từ chối ngay<br>• Lấy giá từ `/price-quote` của `listing-service` (`B5`) | ✅ Đã phủ hết |
| `/`<br>`/me`<br>`/{id}`<br>`/{id}/detail`<br>`/{id}/review-context` | `GET` | User JWT | `BookingFlowV2RulesTest`, E2E | • Khách đọc booking của người khác → Bị chặn (`Booking not found`) | ✅ Đã phủ hết |
| `/{id}/status` | `POST` | `SERVICE_PAYMENT` | `BookingFlowV2RulesTest`, `BookingMoneyAndGuardRulesTest`, E2E | • **S3:** User thường, hoặc token có `azp="payment_service"` nhưng không có realm role `SERVICE_PAYMENT`, hoặc role chữ thường `service_payment` → Bị chặn<br>• Chỉ xác nhận được khi đang `PENDING_PAYMENT` | ✅ Đã phủ hết |
| `/{id}/cancel`<br>`/{id}/cancellation-quotes`<br>`/{id}/cancel/confirm` | `POST` | Guest JWT | `BookingMoneyAndGuardRulesTest`, `RefundOutboxServiceTest`, `BookingFlowV2RulesTest` | • Huỷ khi đã `CHECKED_IN` → Bị chặn<br>• Tiền hoàn số lẻ (`1.500.001 VND` theo `MODERATE`) → Làm tròn thành `750.001 VND` nguyên đồng (`B1`)<br>• Ghi yêu cầu hoàn vào `refund_outbox` cùng transaction, gửi sau khi commit bằng token `SERVICE_BOOKING` (`A1`, `S2-b`) | ✅ Đã phủ hết |
| `/host/listings/{listingId}/reservations`<br>`/host/reservations`<br>`/host/reservations/{id}`<br>`/host/reservations/{id}/cancellation-quotes`<br>`/host/reservations/{id}/cancel/confirm` | `GET`<br>`GET`<br>`GET`<br>`POST`<br>`POST` | Host JWT | `BookingFlowV2RulesTest`, `RefundOutboxServiceTest` | • Host huỷ đơn → Hoàn 100% qua `refund_outbox`, cộng điểm phạt cho Host; vượt ngưỡng phạt thì gọi `listing-service` bằng token `SERVICE_BOOKING` để tự đình chỉ phòng (`N13`) | ✅ Đã phủ hết |
| `/{id}/complaints`<br>`/me/complaints`<br>`/complaints/{id}/accept`<br>`/complaints/{id}/escalate`<br>`/host/complaints`<br>`/host/complaints/{id}/respond` | `POST`<br>`GET`<br>`POST`<br>`POST`<br>`GET`<br>`POST` | Guest / Host JWT | `ComplaintAdminFlowV2RulesTest`, `CreateComplaintRequestTest`, `ComplaintSchedulerBatchingTest` | • Chỉ tạo được khiếu nại khi đơn đang `CHECKED_IN` (hoặc `CONFIRMED` đã qua giờ `scheduledCheckInAt` trong vòng 24h)<br>• URL bằng chứng không dùng HTTPS hoặc > 10 ảnh → `400`<br>• Scheduler tự động escalate khi quá hạn phản hồi theo batch 100 | ✅ Đã phủ hết |
| `/admin/complaints`<br>`/admin/complaints/{id}/decision`<br>`/admin/reservations`<br>`/admin/reservations/{id}`<br>`/admin/bookings/{id}/force-cancel`<br>`/admin/host-penalties`<br>`/admin/host-penalties/{id}/waive`<br>`/admin/listings/{id}/suspend`<br>`/admin/listings/{id}/unsuspend` | `GET`<br>`POST`<br>`GET`<br>`GET`<br>`POST`<br>`GET`<br>`POST`<br>`POST`<br>`POST` | `ADMIN` | `ComplaintAdminFlowV2RulesTest`, `BookingMoneyAndGuardRulesTest`, `ServiceTokenProviderTest` | • Kiểm quyền Admin thống nhất qua `ServiceRoles.isAdmin` (`K1`)<br>• Tìm kiếm chữ trong `/admin/reservations` giới hạn ở 1000 bản ghi mới nhất (`K3`)<br>• Quyết định `PARTIAL_REFUND` có số lẻ dưới 1 đồng (`1000.5 VND`) → Bị từ chối ngay (`B1`)<br>• Không thể `CANCELLED_BY_ADMIN` khi đơn đã `CHECKED_OUT` hoặc `COMPLETED` (`B8`) | ✅ Đã phủ hết |

### 3.5. `payment-service` (:8087 — Route Gateway: `/api/v1/payments/**`)

| API Endpoint | Method | Quyền | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| `/checkout` | `POST` | Guest JWT | `LatePaymentTest`, `PaymentFlowV2RulesTest`, `VnpayTimeZoneTest`, `VnpayServiceTest`, E2E | • Host chưa có tài khoản ngân hàng `VERIFIED` → Trả `409 Conflict` và tự động gọi `booking-service` chuyển booking về `EXPIRED` để nhả lịch phòng (`B10`)<br>• Lỗi tạo URL VNPay → Tự động nhả lịch phòng (`B10`)<br>• Hạn link VNPay luôn sớm hơn hạn giữ phòng 3 phút và gửi theo giờ `Asia/Ho_Chi_Minh` (`B2`, `P-TZ`) | ✅ Đã phủ hết |
| `/vnpay/ipn`<br>`/vnpay/return`<br>`/{paymentId}/status` | `GET` | Public (IPN/Return) / User JWT | `LatePaymentTest`, `VnpayServiceTest`, E2E | • Khóa dòng `Payment` (`FOR UPDATE`) khi xử lý IPN<br>• **B2:** Nếu khách trả tiền thành công nhưng booking đã `EXPIRED` (hoặc `booking-service` trả `409/422`), vẫn lưu `Transaction` rồi tự động hoàn tiền 100%<br>• Nếu `booking-service` sập `502/503` khi xử lý IPN → Ném lỗi để VNPay retry, không hoàn tiền nhầm | ✅ Đã phủ hết |
| `/payment-methods` (`POST`, `GET`, `GET /{id}`, `DELETE /{id}`, `PUT /{id}/set-default`) | `ALL` | User JWT | `PaymentAuthorizationTest` | • **IDOR-1 & N3:** Không nhận `userId` từ `@RequestParam`; User B đọc/xoá/đặt mặc định trên thẻ của User A → `403 Forbidden` (kiểm tra quyền sở hữu trước khi xoá cờ default cũ) | ✅ Đã phủ hết |
| `/transactions/{id}`<br>`/transactions/booking/{bookingId}`<br>`/transactions/user/payments/{userId}`<br>`/transactions/user/payouts/{userId}`<br>`/transactions/host/{hostId}/income` | `GET` | User JWT (Payer / Payee / Host) hoặc `ADMIN` | `PaymentAuthorizationTest` | • **S4:** Đã xoá hoàn toàn `POST /transactions`<br>• **N1:** Người ngoài (không phải payer, payee hay admin) đọc giao dịch → `403`; danh sách theo booking tự động lọc chỉ trả dòng của người gọi; JWT thiếu hoặc `sub` không phải UUID → Từ chối | ✅ Đã phủ hết |
| `/refunds/booking/{bookingId}`<br>`/refunds/{id}`<br>`/refunds/transaction/{transactionId}` | `POST`<br>`GET`<br>`GET` | `SERVICE_BOOKING` (`POST`)<br>`ADMIN` (`GET`) | `PaymentAuthorizationTest`, `RefundConcurrencyTest`, `ConcurrentRefundTest` | • **S2:** `USER`, `ADMIN`, `SERVICE_PAYMENT` hoặc token chỉ có `azp="booking_service"` gọi `POST /refunds/booking/{id}` → `403 Forbidden`<br>• **N2:** User thường gọi `GET /refunds/**` → `403 Forbidden`<br>• **B3:** 2 luồng hoàn tiền `600k` chạy song song trên đơn `1M` → Khóa `FOR UPDATE` + tính tổng cả refund `PENDING/PROCESSING`, chỉ 1 luồng được phép qua | ✅ Đã phủ hết |
| `/admin/overview`<br>`/admin/refunds`<br>`/admin/transactions`<br>`/admin/host-payables`<br>`/admin/host-payables/{id}/mark-settled` | `GET`<br>`GET`<br>`GET`<br>`GET`<br>`POST` | `ADMIN` | `PaymentFlowV2RulesTest`, `ReconciliationSchedulingTest`, `SchedulerRepositoryQueriesTest` | • Khi `user-service` lỗi không lấy được thông tin ngân hàng của Host, `/admin/host-payables` vẫn trả danh sách khoản phải trả với trường ngân hàng `null` thay vì nổ `500` | ✅ Đã phủ hết |

### 3.6. `rating-service` (:8085), `wishlist-service` (:8083), `activity-service` (:8089), `notification-service` (:8084)

| Service & Endpoint | Method | Quyền | Đã test qua đâu | Các trường hợp lỗi (Error / Edge Cases) đã thử | Kết quả |
|---|---|---|---|---|---|
| **rating-service:**<br>`/ratings` (`POST`, `GET /{id}`, `PUT /{id}`, `DELETE /{id}`, `GET /bookings/{id}`, `GET /listing/{id}`, `GET /listing/{id}/average`, `GET /listing/{id}/summary`, `POST /listings/summary`, `GET /host/{id}`, `GET /summary/host/{id}`) | `ALL` | Public `GET` & `POST /listings/summary` / User JWT cho ghi | `RatingServiceImplTest`, `RatingControllerTest`, `RatingPhotoValidationTest`, `RatingDTOExposureTest`, `BatchListingRatingSummaryRequestTest`, `GlobalExceptionHandlerTest` | • Ghi đè thông tin reviewer giả mạo bằng hồ sơ thật từ `user-service`<br>• Từ chối URL ảnh không phải HTTPS Cloudinary<br>• Không lộ `bookingId`, `hostId` trong JSON response<br>• Batch > 100 `listingIds` → `400`<br>• Chuẩn hoá `page < 0`, `size > 100`, `sort` lạ về mặc định an toàn | ✅ Đã phủ hết |
| **wishlist-service:**<br>`/wishlist/collections` (`POST`, `GET`, `GET /{id}`, `PUT /{id}`, `DELETE /{id}`)<br>`/wishlist/collections/{id}/items` (`POST`, `GET`)<br>`/wishlist/items/{id}` (`GET`, `PUT`, `PATCH /move`, `DELETE`) | `ALL` | User JWT | `WishlistCategoryServiceImplTest`, `WishlistItemServiceImplTest`, `GlobalExceptionHandlerTest` | • Đổi tên hoặc xoá bộ sưu tập mặc định (`Saved`) → Từ chối<br>• Trùng tên bộ sưu tập (kể cả có khoảng trắng hoặc trùng đồng thời ở DB constraint) → Báo lỗi nghiệp vụ<br>• Vượt quá 50 bộ sưu tập/user hoặc 200 items/bộ sưu tập → Từ chối<br>• Thêm phòng không `ACTIVE` hoặc đã xoá mềm (404 từ Feign) → `LISTING_NOT_AVAILABLE` | ✅ Đã phủ hết |
| **activity-service:**<br>`/activities` (`POST`, `POST /batch`, `GET /users/{id}/recently-viewed`)<br>`/recommendations/users/{id}` (`GET`) | `ALL` | User JWT / Service JWT | `ActivityControllerSecurityTest`, `ActivityIngestionDedupeTest`, `RecommendationCostTest`, `CollaborativeFilteringServiceTest`, `RecentlyViewedServiceTest`, `UserActivityRepositoryWindowTest`, `ActivityBatchRequestValidationTest` | • Gửi `forged-user` trong body → Bị ghi đè bằng `jwt.sub`<br>• User thường gửi sự kiện `BOOKING` → `403 Forbidden`<br>• User A đọc lịch sử xem hoặc gợi ý của User B → `403 Forbidden`<br>• Batch > 100 sự kiện → `400`; 100 sự kiện trùng trong cùng 1 ngày UTC → Dedupe chỉ lưu 1 (`AC1`)<br>• Chỉ tính toán trong cửa sổ 90 ngày, không xoá cache khi chỉ `VIEW`/`CLICK` (`AC2`) | ✅ Đã phủ hết |
| **notification-service:**<br>`/notifications/me/stream`, `/me`, `/me/unread-count`, `/me/read-all`, `/{id}/read` | `GET`, `PATCH` | User JWT | `NotificationIndexInitializerTest`, `NotificationKafkaListenerTest`, `NotificationServiceTest`, `EmailKafkaListenerExposureTest` | • Đánh dấu đã đọc thông báo không tồn tại hoặc của user khác → `404`<br>• Lọc bỏ trường nhạy cảm (`email`, `totalAmount`) và link giả mạo (`https://evil.example/phishing`) khỏi metadata thông báo<br>• `EmailKafkaListener` chỉ là internal `@Component`, không mở thành `@RestController` | ✅ Đã phủ hết |

---

## PHẦN 4: BẢNG ĐỐI CHIẾU & GHI CHÚ SAU KHI TEST CÁC MỤC TRONG `DANH_SACH_DA_SUA.md`

Theo đúng yêu cầu của bạn, dưới đây là bảng ghi chú chi tiết sau khi kiểm thử cho **từng mục lỗi đã sửa** được liệt kê trong [DANH_SACH_DA_SUA.md](file:///c:/Users/Uyen/Downloads/airbnb/DANH_SACH_DA_SUA.md):

| Mục trong `DANH_SACH_DA_SUA.md` | Mã lỗi | Nội dung đã sửa | Kết quả Test & Ghi chú sau khi kiểm thử (22/11/2026) |
|---|---|---|---|
| **1. Secret và cấu hình** | `S1`, `S6`, `S1b` | Bỏ giá trị mặc định của 37 biến nhạy cảm trong `application.yaml` và `docker-compose.yml`; chuyển vào `.env`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Mọi service đều dùng profile `test` (`application-test.yaml`) khi chạy `mvn test` nên không chạm DB thật. Khi chạy thật bắt buộc nạp từ `.env`. *Ghi chú:* Cần thực hiện bước làm tay rotate các secret cũ trên Neon/Mongo/Gmail/Keycloak và chạy `git filter-repo` trước khi public repo. |
| **1. Secret và cấu hình** | `N5` (mới) | Xoá `JWT_SIGNER_KEY` bị lộ và không class nào dùng khỏi `listing` & `wishlist`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Cả `listing-service` (99 tests) và `wishlist-service` (15 tests) khởi động Spring Context trong `ApplicationTests` thành công mà không cần biến này. |
| **1. Secret và cấu hình** | `N6` (mới) | Khoá AES số tài khoản ngân hàng (`PayoutAccountCrypto`) bắt buộc phải cấu hình; log ERROR khi dùng khoá cũ. | ✅ **ĐÃ TEST & XÁC NHẬN:** Test `HostPayoutAccountAuthorizationTest.payoutEncryptionKeyIsMandatory` và `PayoutAccountCryptoTest` pass 100% (truyền rỗng hoặc `null` ném `IllegalStateException` ngay khi khởi tạo). |
| **1. Secret và cấu hình** | `P-TOPIC` | Đổi Kafka topic của `payment-service` thành `notification.events`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Đồng bộ với `@KafkaListener(topics = "notification.events")` của `notification-service`. *Ghi chú thêm từ E2E:* Đã bọc thêm `CompletableFuture.runAsync` khi gửi Kafka để nếu môi trường local tắt Kafka thì API thanh toán/đặt phòng vẫn phản hồi ngay lập tức, không bị treo 60s (`max.block.ms`). |
| **2. Xác thực giữa các service** | `S2` | `POST /payments/refunds/booking/{id}` chỉ chấp nhận realm role `SERVICE_BOOKING`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Test `PaymentAuthorizationTest.refundCreationRequiresBookingServiceRole` đã thử đủ 6 trường hợp lỗi (`USER`, `ADMIN`, chỉ có `azp="booking_service"`, role chữ thường `service_booking`, role `SERVICE_PAYMENT`, `jwt=null`) → Tất cả đều bị chặn `403`, chỉ token có đúng `SERVICE_BOOKING` mới gọi được. |
| **2. Xác thực giữa các service** | `S3` | `booking-service` tin `payment-service` bằng role `SERVICE_PAYMENT`, không còn so chuỗi `azp`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Test `BookingFlowV2RulesTest.statusEndpointRejectsRegularUsersAndAllowsPaymentServiceToken` và luồng E2E thật xác nhận chỉ token service account có `SERVICE_PAYMENT` mới chuyển được booking sang `CONFIRMED`. |
| **2. Xác thực giữa các service** | `N7` (mới) | Endpoint trả số tài khoản ngân hàng đầy đủ đã giải mã chỉ cho `SERVICE_PAYMENT` hoặc `ADMIN`. | ✅ **ĐÃ TEST & XÁC NHẬN:** Test `HostPayoutAccountAuthorizationTest.onlyPaymentServiceRoleOrAdminMayReadFullAccountNumbers` và E2E Checkout xác nhận token chỉ có `azp="payment_service"` hoặc token `HOST` đều bị ném `AccessDeniedException (403)`. |
| **2. Xác thực giữa các service** | `N12` (mới) | `client_secret` và mật khẩu người dùng gửi trong form body tới Keycloak, không nằm trên `@QueryMap` URL; `toString()` ẩn mật khẩu. | ✅ **ĐÃ TEST & XÁC NHẬN:** Test phản chiếu (Reflection) trong cả `user-service` và `payment-service` khẳng định không có bất kỳ tham số `@QueryMap` nào trong `IdentityClient`, và `toString()` không chứa chuỗi bí mật. |
| **2. Xác thực giữa các service** | `N13` (mới) | Hình phạt tự đình chỉ phòng gọi `listing-service` bằng token `booking_service` (`ROLE_SERVICE_BOOKING`). | ✅ **ĐÃ TEST & XÁC NHẬN:** `ListingDetailController.suspendListing` đã mở `@PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('ROLE_SERVICE_BOOKING')")` và `ServiceTokenProviderTest` xác nhận cơ chế lấy/cache token `booking_service`. |
| **3. payment-service** | `S4` | Xoá `POST /transactions`, `TransactionService.processPayment` và `ProcessPaymentRequest`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `PaymentAuthorizationTest` quét reflection xác nhận `TransactionController` không có `@PostMapping` nào và `TransactionService` không còn hàm `processPayment`. |
| **3. payment-service** | `IDOR-1`, `N3` | `PaymentMethodController` lấy `userId` từ JWT; kiểm tra chủ sở hữu trước khi xoá hoặc đổi default. | ✅ **ĐÃ TEST & XÁC NHẬN:** `PaymentAuthorizationTest` xác nhận không controller nào nhận `@RequestParam userId`, và khi Bob gọi `setAsDefault` trên thẻ của Alice thì bị chặn `403` trước khi chạm vào cờ default hiện tại của Alice. |
| **3. payment-service** | `N1`, `N2` | `GET /transactions/**` chỉ cho payer, payee hoặc admin; `GET /refunds/*` chỉ cho admin. | ✅ **ĐÃ TEST & XÁC NHẬN:** `PaymentAuthorizationTest` đã kiểm chứng cả trường hợp đọc đơn lẻ (ném `403`) và đọc danh sách theo booking (tự động lọc ẩn giao dịch của người khác đối với non-admin). |
| **3. payment-service** | `B2` | Link VNPay hết hạn sớm hơn hạn giữ phòng 3 phút; thanh toán muộn cho booking đã hết hạn luôn ghi nhận transaction và tự động hoàn tiền. | ✅ **ĐÃ TEST & XÁC NHẬN:** `LatePaymentTest` (12 kịch bản) đã kiểm thử đầy đủ cả đường IPN lẫn đường đối soát `querydr` khi booking `EXPIRED` hoặc trả `409/422` → Luôn lưu `Transaction(COMPLETED)` rồi gọi `refundUnconfirmableBookingPayment` đúng 1 lần. |
| **3. payment-service** | `B3` | Khoá dòng `Payment` (`FOR UPDATE`); tính cả refund đang `PENDING/PROCESSING` trước khi gọi VNPay. | ✅ **ĐÃ TEST & XÁC NHẬN:** Kiểm chứng bằng cả Unit Test (`RefundConcurrencyTest`) lẫn Integration Test 2 luồng chạy song song thật trên H2 (`ConcurrentRefundTest` - thời gian chạy ~28.9s với độ trễ giả lập VNPay 1.5s) → Chỉ 1 luồng thành công, luồng thứ 2 bị chặn không vượt số tiền đã trả. |
| **3. payment-service** | `P-TZ` | Mọi mốc giờ gửi VNPay (`CreateDate`, `ExpireDate`, `TransactionDate` của refund/querydr) quy về `Asia/Ho_Chi_Minh`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `VnpayTimeZoneTest` giả lập server chạy ở `ZoneOffset.UTC` tại thời điểm `2025-12-31T23:30:00Z` → Mốc giờ gửi VNPay tự động chuyển đúng sang ngày hôm sau `20260101063000` (GMT+7). |
| **3. payment-service** | `B10` (payment) | Mọi lỗi checkout sau khi đã tạo booking đều nhả lịch phòng (`EXPIRED`); thiếu tài khoản nhận tiền trả `409`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `LatePaymentTest.hostWithoutVerifiedPayoutAccountReleasesHoldAndReturns409` và `vnpayFailureAfterBookingCreationReleasesHold` đều xác nhận `bookingClient.updateBookingStatus(..., EXPIRED)` được gọi ngay khi checkout thất bại. |
| **3. payment-service** | `P-SCH` | Reconciliation chạy theo trang keyset, gọi VNPay ngoài transaction; payout dùng `SKIP LOCKED`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `ReconciliationSchedulingTest` và `SchedulerRepositoryQueriesTest` xác nhận các hàm đối soát không gắn `@Transactional` giữ kết nối DB qua HTTP call, và truy vấn SQL chạy chuẩn trên H2. |
| **4. booking-service** | `B1` | Tiền hoàn làm tròn theo đơn vị nhỏ nhất của tiền tệ (`CurrencyAmounts`); từ chối hoàn một phần có số lẻ dưới 1 đồng. | ✅ **ĐÃ TEST & XÁC NHẬN:** `BookingMoneyAndGuardRulesTest.moderateHalfRefundOfOddVndAmountIsAWholeDong` xác nhận `1.500.001 VND` hoàn 50% ra `750.001 VND`; `ComplaintAdminFlowV2RulesTest.partialRefundWithSubDongDecimalsIsRejectedForVnd` xác nhận hoàn `1000.5 VND` bị chặn ngay. |
| **4. booking-service** | `B5` (booking) | Booking lấy giá từ `listing-service` `/price-quote`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `BookingFlowV2RulesTest` và luồng E2E xác nhận số tiền thanh toán khớp 100% với báo giá. *Ghi chú quan trọng:* Trong quá trình chạy E2E thật (`BAO_CAO_TEST_LUONG_DAT_PHONG.md`), phát hiện `ListingClient.getPriceQuote` của `booking-service` thiếu `@DateTimeFormat(iso = ISO.DATE)` gây lỗi `400` khi gọi Feign và **đã sửa dứt điểm**. |
| **4. booking-service** | `B8` | Scheduler `advanceStayLifecycle` tự chuyển `CONFIRMED -> CHECKED_IN -> CHECKED_OUT -> COMPLETED` theo giờ thật. | ✅ **ĐÃ TEST & XÁC NHẬN:** `BookingMoneyAndGuardRulesTest.stayLifecycleAdvancesByTimeAndStampsTimestamps` và `finishedStayCanNoLongerBeCancelledByAdmin` đều pass. |
| **4. booking-service** | `B9`, `B10` | Check-in `>= hôm nay (Asia/Ho_Chi_Minh)`; tối đa 3 booking `PENDING_PAYMENT` mỗi khách. | ✅ **ĐÃ TEST & XÁC NHẬN:** `BookingMoneyAndGuardRulesTest` xác nhận chặn ngay từ đầu trước khi gọi sang `listing-service`. |
| **4. booking-service** | `A1` | Outbox hoàn tiền (`RefundOutbox`, `RefundOutboxService`) ghi cùng transaction huỷ, gửi sau commit, retry backoff, idempotent. | ✅ **ĐÃ TEST & XÁC NHẬN:** `RefundOutboxServiceTest` (7 tests) kiểm chứng đầy đủ: `Propagation.MANDATORY`, gửi bằng service token, nhận `409 already exists` thì coi là `SENT`, lỗi mạng thì retry `30s`, quá `MAX_ATTEMPTS` hoặc lỗi `409 exceeds paid amount` thì chuyển `FAILED`. |
| **4. booking-service** | `K1`, `K3` | Gom quy tắc `ServiceRoles.isAdmin`; giới hạn tìm kiếm chữ của admin ở 1000 bản ghi mới nhất. | ✅ **ĐÃ TEST & XÁC NHẬN:** `ServiceTokenProviderTest.adminRuleIsOneExactRuleForTheWholeService` và `BookingMoneyAndGuardRulesTest.adminTextSearchUsesBoundedQueryNotWholeTable` pass 100%. |
| **5. listing-service** | `S5`, `N8`, `L-7` | Mọi thao tác theo `photoId` kiểm tra ảnh thuộc `listingId`; `setCoverPhoto` kiểm trước khi đổi cover. | ✅ **ĐÃ TEST & XÁC NHẬN:** `ListingPhotoServiceOwnershipTest` (7 tests) phủ toàn bộ `get`, `update`, `delete`, `setCover`, `reorder` và `listingId = null`. |
| **5. listing-service** | `L-SUSP`, `N9` | Chặn Host tự mở lại phòng bị đình chỉ qua cả `activate` lẫn đường lách 2 bước `deactivate -> activate` (`2010`). | ✅ **ĐÃ TEST & XÁC NHẬN:** `ListingServiceStatusTransitionTest` (8 parameterized tests) kiểm chứng cho cả `SUSPENDED` và `PENDING_APPROVAL`. |
| **5. listing-service** | `B6` | Gom hai bảng bỏ dấu tiếng Việt về `VietnameseTextFolding`, có cả chữ hoa. | ✅ **ĐÃ TEST & XÁC NHẬN:** `VietnameseTextFoldingTest` (16 tests) kiểm tra từng ký tự và 12 địa danh Việt Nam (có dấu, không dấu, viết hoa toàn bộ) cũng như JPQL query trong `ListingRepository`. |
| **5. listing-service** | `B5`, `B7`, `L-3`, `L-4`, `L-5`, `L-6` | `StayPriceCalculator` + `/price-quote`; lọc bán kính & tiện nghi bằng SQL; gỡ đình chỉ có kiểm tra đủ điều kiện; xoá mềm; bỏ phân trang bộ nhớ; phân trang `GET /listings`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `StayPriceCalculatorTest` (10 tests), `ListingRepositoryQueryTest` (9 SQL tests thật trên H2 với `fail_on_pagination_over_collection_fetch=true`), `ListingServiceSuspensionTest` (9 tests), `ListingServiceVisibilityTest` (10 tests) đều pass 100%. |
| **6. user-service** | `U1`, `U3`, `U4`, `U5` | Tài khoản nhận tiền phải chờ Admin `verify` mới lên `HOST`; `GlobalExceptionHandler` không lộ lỗi nội bộ; bỏ `@Data` chống đệ quy `toString/hashCode`; ngày sinh `LocalDate`. | ✅ **ĐÃ TEST & XÁC NHẬN:** `HostPayoutAccountServiceTest` (7 tests), `GlobalExceptionHandlerTest` (10 tests), `EntityToStringRecursionTest` (2 tests), `DateOfBirthTypeTest` (2 tests) đều pass. |
| **7. activity & notification** | `AC1`, `AC2`, `NO3` | Dedupe sự kiện 1 lần/ngày UTC; chỉ xoá cache gợi ý khi có `WISHLIST`/`BOOKING`, giới hạn 90 ngày + 5 index; khởi tạo 2 index MongoDB cho notification. | ✅ **ĐÃ TEST & XÁC NHẬN:** `ActivityIngestionDedupeTest`, `RecommendationCostTest`, `UserActivityRepositoryWindowTest`, `NotificationIndexInitializerTest` đều pass. |
| **8. api-gateway & discovery** | `G1`, `G3`, `G4`, `E1` | Giới hạn public chain theo HTTP method; nối timeout downstream; rate limit `/users/auth/**` theo IP TCP; Basic Auth cho Eureka. | ✅ **ĐÃ TEST & XÁC NHẬN:** `PublicEndpointsMatcherTest`, `AuthRateLimitFilterTest`, `EurekaSecurityTest` đều pass. |
| **9. Frontend (`airbnb-client`)** | `F1`, `F3`, `CSP`, `WCAG`, `F4`, `F6`, `F7` | Token giữ trong RAM; `remotePatterns` chỉ cho phép host cố định; thêm CSP & `nosniff`; thêm Vitest, typecheck, format LF. | ✅ **ĐÃ TEST & XÁC NHẬN:** Chạy thực tế `vitest run` (8/8 tests pass), `tsc --noEmit` (0 lỗi), `biome format .` (215 files pass). |

---

## PHẦN 5: CÁC ĐIỂM CÒN TỒN ĐỌNG / KHOẢNG TRỐNG CẦN LƯU Ý KHI VẬN HÀNH HOẶC MỞ RỘNG TEST

Qua quá trình quét toàn bộ mã nguồn và chạy test thực tế, hệ thống hiện đã **xanh 100% trên toàn bộ 343 bài test tự động** và đã chạy thông suốt luồng E2E đặt phòng – thanh toán VNPay. Tuy nhiên, có **4 điểm ghi chú kỹ thuật** để nhóm dự án nắm rõ:

1. **Thiếu file `mvnw.cmd` trong thư mục `payment-service`:**
   - 9 service khác đều có `mvnw` và `mvnw.cmd`, riêng `payment-service` chỉ có thư mục `.mvn/wrapper`. Nên copy `mvnw` và `mvnw.cmd` từ `user-service` sang `payment-service` để lệnh chạy trên Windows đồng nhất ở mọi thư mục.
2. **Xác thực sự kiện `BOOKING` tại `activity-service` (`ActivityController.java:60-63`):**
   - Hiện tại `ActivityController.isBookingService(Jwt jwt)` đang kiểm tra `"booking-service".equals(jwt.getClaimAsString("azp")) || "booking-service".equals(jwt.getClaimAsString("client_id"))`. Trong khi đó trên Keycloak client ID được đặt tên là `booking_service` (dấu gạch dưới `_`) và có realm role `SERVICE_BOOKING`. Nếu sau này `booking-service` gọi trực tiếp `POST /activities` với `eventType = BOOKING`, nên cập nhật hàm `isBookingService` trong `ActivityController` để chấp nhận cả role `SERVICE_BOOKING` hoặc `booking_service`.
3. **Các hạng mục Frontend và Hạ tầng làm tay đã ghi nhận trong `DANH_SACH_DA_SUA.md` (Mục "Chưa xong, phải làm tay"):**
   - Cần trang UI Admin duyệt tài khoản ngân hàng (`/host-payout-accounts/admin/{id}/verify`), cập nhật UI `BookingCard`/`CheckoutContent` hiển thị giá từ `/price-quote`, gắn sự kiện click cho nút tim ở `SearchListingCard`, và viết bộ E2E Playwright trên trình duyệt nếu cần kiểm thử tự động giao diện.
4. **Cảnh báo nhỏ từ Biome Lint trên Frontend (`npm run lint`):**
   - Hiện `tsc --noEmit`, `biome format .` và `vitest` đều pass tuyệt đối, nhưng `biome lint .` có một số cảnh báo style/typing cũ (như nối chuỗi bằng `+` thay vì template literal trong `src/api/endpoints/wishlist.ts` hoặc dùng `any` trong `catch (error: any)`). Các cảnh báo này không ảnh hưởng tới build hay logic chạy.
