# Danh sách những gì đã sửa

Đối chiếu với `BaoCao_Review_DoAn_Airbnb.docx` (commit gốc `75ae54b`). Cập nhật 21/11/2026; bổ sung đợt 3 (review adversarial `airbnb-client`) ngày 23/11/2026, xem [mục 12](#12-đợt-3-review-adversarial-airbnb-client-23112026); trong [KE_HOACH_SUA_LOI.md](KE_HOACH_SUA_LOI.md) là mục 18, mã lỗi có tiền tố `FE-`. **Chưa commit.**
Trạng thái chi tiết từng mã lỗi và phần còn tồn đọng: [KE_HOACH_SUA_LOI.md](KE_HOACH_SUA_LOI.md), mục 17.

## Kết quả kiểm tra cuối

| Phần | Lệnh | Kết quả |
|---|---|---|
| 10 service backend | `mvn -B verify` trong từng service | **351 test pass, 0 lỗi** (trước khi sửa: khoảng 130, và các test `contextLoads` nối vào DB thật) |
| Frontend | `npm run format:check`, `lint`, `typecheck`, `test`, `build` | Tất cả pass; lint 0 lỗi (còn 107 cảnh báo có từ trước); Vitest 87/87 (trước khi sửa: 0 test) |
| Mutation test | Cố ý làm hỏng từng guard rồi chạy lại test | Đợt 1–2: khoảng 110 lần đều có test fail, 1 ngoại lệ (thứ tự sắp xếp khi hai phòng tạo cùng thời điểm). Đợt 3: 15 lần, 14 có test fail; ngoại lệ là kiểm tra revision ở S1, vốn đã được kiểm tra `sub` che phủ |
| Smoke test frontend | `next start` + curl | CSP có nonce trên mọi `<script>`; `/admin`, `/host` chưa đăng nhập bị chuyển về `/login?next=`; cookie giả mạo bị từ chối |

| Service | Test trước → sau |
|---|---|
| listing-service | 31 → 108 |
| payment-service | 7 → 58 |
| booking-service | ~20 → 44 |
| user-service | 14 → 42 |
| api-gateway | 3 → 29 |
| activity-service | 16 → 25 |
| notification-service | 8 → 11 |
| discovery-service | 1 → 5 |
| rating / wishlist | 14 / 15 (không đổi, nay chạy an toàn trên H2) |

---

## 1. Secret và cấu hình

| Lỗi | Đã sửa | File |
|---|---|---|
| S1, S6 – secret thật làm giá trị mặc định | Bỏ giá trị mặc định của 37 biến (mật khẩu và user DB Neon, URI MongoDB, Gmail, client secret Keycloak, Cloudinary, VNPay). Thiếu biến thì ứng dụng dừng khi khởi động. | `*/src/main/resources/application.yaml` |
| S1 – mật khẩu DB và admin Keycloak trong compose | Chuyển sang biến môi trường | `infrastructure/keycloak/docker-compose.yml` |
| (mới) `JWT_SIGNER_KEY` bị lộ, không class nào dùng | Xoá khỏi yaml | listing, wishlist `application.yaml` |
| (mới) Khoá AES số tài khoản ngân hàng có mặc định công khai | Bắt buộc phải cấu hình; log ERROR khi còn dùng khoá cũ | `user-service/.../PayoutAccountCrypto.java` |
| — | Secret chuyển vào `.env` (đã gitignore); thêm `.env.example` | `.env.example`, `airbnb-client/.env.example` |
| Kafka – thông báo hoàn tiền bị mất | Topic của payment đổi thành `notification.events` | `payment-service/.../application.yaml` |

## 2. Xác thực giữa các service (S2, S3 và lỗi mới N7)

- Thêm realm role `SERVICE_PAYMENT`, `SERVICE_BOOKING` (chỉ gán cho service account) và client `booking_service` vào `infrastructure/keycloak/realms/airbnb-realm.json`.
- booking-service có token client-credentials riêng: `security/ServiceTokenProvider.java`, `IdentityClient.java`, `ServiceRoles.java`.
- **S2:** `POST /payments/refunds/booking/{id}` chỉ chấp nhận role `SERVICE_BOOKING`. Trước đây mọi người dùng đã đăng nhập đều tự hoàn tiền được. File: `payment-service/.../RefundController.java`.
- **S3:** booking-service tin payment bằng role `SERVICE_PAYMENT`, không còn so chuỗi `azp`. File: `BookingService.isTrustedPaymentClient`.
- **N7 (mới):** endpoint trả **số tài khoản ngân hàng đầy đủ** chỉ cho `SERVICE_PAYMENT` hoặc ADMIN. File: `user-service/.../HostPayoutAccountController.java`.
- **N12 (mới):** `client_secret` và **mật khẩu người dùng** từng được gửi trên URL query tới Keycloak (`@QueryMap`). Nay gửi trong body form, và `toString()` không còn in mật khẩu. File: `IdentityClient`, `*TokenExchangeParam` của user-service và payment-service.
- **N13 (mới):** hình phạt tự đình chỉ phòng chưa từng chạy (bị 403 và lỗi bị nuốt). Nay booking gọi listing bằng token service, và listing cho phép `ROLE_SERVICE_BOOKING`.

Test: `PaymentAuthorizationTest`, `ServiceTokenProviderTest`, `HostPayoutAccountAuthorizationTest`, `BookingFlowV2RulesTest` (test cũ từng khẳng định hành vi lỗi S3 nay đã đổi lại cho đúng).

## 3. payment-service

| Lỗi | Đã sửa |
|---|---|
| S4 – tạo được giao dịch COMPLETED giả | Xoá `POST /transactions`, `TransactionService.processPayment` và `ProcessPaymentRequest` |
| IDOR (review) | `PaymentMethodController` lấy `userId` từ JWT; get/delete/set-default kiểm chủ sở hữu (kiểm **trước** khi đổi cờ default) |
| N1–N2 (mới) – IDOR ở các GET | `GET /transactions/{id}`, `/booking/{id}`, `/user/*/{userId}` chỉ cho payer, payee hoặc admin; `GET /refunds/*` chỉ admin (`security/CallerIdentity.java`) |
| B2 – trả tiền cho booking đã hết hạn | Link VNPay hết hạn trước thời hạn giữ phòng 3 phút; IPN và reconciliation dùng chung một đường ghi nhận (luôn tạo transaction); booking không xác nhận được thì tự hoàn tiền |
| B3 – hoàn tiền đồng thời vượt số đã trả | Khoá dòng payment (`FOR UPDATE`); tính cả refund đang PENDING/PROCESSING trước khi gọi VNPay |
| P-TZ – lệch múi giờ VNPay | Mọi mốc giờ gửi VNPay theo Asia/Ho_Chi_Minh (`Clock` inject). Phát hiện thêm: `vnp_TransactionDate` của refund/querydr cũng lệch 7 giờ |
| B10 – giữ phòng mà không trả được tiền | Mọi lỗi checkout xảy ra sau khi đã tạo booking (thiếu tài khoản nhận tiền, sai tiền tệ, lỗi VNPay…) đều nhả lịch phòng; 404 tài khoản nhận tiền trả 409 |
| Scheduler chạy nhiều instance | Reconciliation chạy theo trang, gọi VNPay ngoài transaction; payout dùng `SKIP LOCKED` |
| Code chết | Xoá 10 interface `service/iservice/I*.java` không class nào implement |

Test: `PaymentAuthorizationTest`, `LatePaymentTest`, `RefundConcurrencyTest`, `ConcurrentRefundTest` (2 luồng thật trên H2), `VnpayTimeZoneTest`, `ReconciliationSchedulingTest`, `SchedulerRepositoryQueriesTest`.

## 4. booking-service

| Lỗi | Đã sửa |
|---|---|
| B1 – tiền hoàn có số lẻ làm khách không huỷ được | Làm tròn theo đơn vị nhỏ nhất của tiền tệ (`constant/CurrencyAmounts.java`): 1.500.001 đ theo MODERATE thì hoàn 750.001 đ. Hoàn một phần có phần lẻ dưới 1 đồng bị từ chối |
| B5 – tính tiền bỏ qua cấu hình giá | Booking lấy giá từ listing `/price-quote`, nên số tiền trừ bằng đúng số tiền báo giá (`ListingPriceQuoteResponse`, `buildPricingSnapshot`) |
| B8 – không bao giờ đạt CHECKED_IN/OUT/COMPLETED | Scheduler `advanceStayLifecycle` chuyển trạng thái theo giờ thật (khoá dòng). Các hàm `checkIn/checkOut/complete` vốn luôn lỗi đã được thay |
| B9 – đặt được ngày quá khứ | Check-in phải ≥ hôm nay theo giờ Asia/Ho_Chi_Minh |
| B10 – giữ phòng vô hạn | Tối đa 3 booking chờ thanh toán trên mỗi khách |
| A1 – gọi hoàn tiền trong transaction đang khoá dòng | Outbox hoàn tiền (`RefundOutbox`, `RefundOutboxService`): ghi cùng transaction huỷ, gửi sau khi commit, thử lại có backoff, idempotent |
| K1 – 3 bản `isAdmin` xử lý hoa/thường khác nhau | Gom về một quy tắc (`ServiceRoles.isAdmin`) |
| K3 – tìm kiếm admin tải cả bảng | Giới hạn 1000 bản ghi mới nhất |
| Code chết | Xoá `OutboxEvent`, `SagaState`, `SagaStatus` |

Test: `BookingMoneyAndGuardRulesTest`, `RefundOutboxServiceTest`, `ServiceTokenProviderTest`, `ComplaintAdminFlowV2RulesTest`, `BookingFlowV2RulesTest`.

## 5. listing-service

| Lỗi | Đã sửa |
|---|---|
| S5 – IDOR ảnh phòng | Mọi thao tác theo `photoId` kiểm ảnh có thuộc `listingId` không; `setCoverPhoto` kiểm **trước** khi đổi cover |
| Host tự mở lại phòng bị đình chỉ | Chặn cả `activate` **và** đường lách `deactivate` rồi `activate` (mã lỗi `LISTING_STATUS_LOCKED` 2010) |
| B6 – tìm "Đà Nẵng" không ra | Gom **hai** bảng bỏ dấu bị lệch (67/68 và 65/68) về một nguồn sinh tự động, có thêm chữ hoa (`search/VietnameseTextFolding.java`) |
| B5 – báo giá chỉ tính `base × số đêm` | `service/pricing/StayPriceCalculator.java`: giá theo ngày > giá cuối tuần > giá gốc, giảm giá tuần/tháng, phí. Endpoint mới `GET /listings/{id}/price-quote` |
| B7 – cắt limit trước khi lọc | Lọc bán kính và tiện nghi bằng SQL; phân trang sau khi lọc |
| L-3 – suspension | `unsuspend` kiểm tra listing đủ điều kiện; job tự gỡ đình chỉ khi hết hạn |
| L-4 – xoá cứng | Xoá mềm (`deletedAt` + `@SQLRestriction`) |
| L-5 – Hibernate phân trang trong bộ nhớ | Bỏ collection khỏi `@EntityGraph`, dùng `@BatchSize` |
| L-6 – `GET /listings` trả mọi phòng | Phân trang (tối đa 100), thông tin trang nằm trong header |

Test: `ListingPhotoServiceOwnershipTest`, `ListingServiceStatusTransitionTest`, `VietnameseTextFoldingTest`, `StayPriceCalculatorTest`, `ListingRepositoryQueryTest` (SQL thật trên H2), `ListingServiceSuspensionTest`, `ListingDetailServiceTest`.

## 6. user-service

| Lỗi | Đã sửa |
|---|---|
| Lưu tài khoản nhận tiền là thành HOST, VERIFIED ngay | Tài khoản vào trạng thái `PENDING_VERIFICATION`; admin verify mới thành HOST (endpoint `/host-payout-accounts/admin/...`) |
| Không có `@RestControllerAdvice` | `GlobalExceptionHandler` trả 400/401/403/404/409/502/500 đúng loại, không lộ thông tin nội bộ |
| `@Data` gây đệ quy vô hạn | `User`, `UserAddress`, `HostProfile`, `UserPreference`, `EmergencyContact` dùng `@Getter @Setter` cùng `@ToString.Exclude` |
| Ngày sinh lưu `LocalDateTime` | Đổi sang `LocalDate` |

Test: `HostPayoutAccountServiceTest`, `HostPayoutAccountAdminAuthorizationTest`, `GlobalExceptionHandlerTest`, `EntityToStringRecursionTest`, `DateOfBirthTypeTest`.

## 7. activity-service và notification-service

- Hệ gợi ý bị thao túng (AC1): mỗi bộ (user, listing, loại sự kiện) chỉ được tính 1 lần mỗi ngày.
- AC2: chỉ xoá cache khi có WISHLIST/BOOKING; truy vấn giới hạn 90 ngày; thêm 4 index.
- NO3: index MongoDB cho các truy vấn thông báo.

Test: `ActivityIngestionDedupeTest`, `RecommendationCostTest`, `UserActivityRepositoryWindowTest`, `NotificationIndexInitializerTest`.

## 8. api-gateway và discovery-service

- **G1:** chain không cần JWT giới hạn theo method. Trước đây POST/PUT/DELETE trên `/listings/**` và `/ratings/**` đều được bỏ qua kiểm tra. File: `SecurityConfig.publicEndpoints`.
- **G3:** timeout downstream được nối vào cấu hình; xoá `WebClientConfiguration.java` rỗng.
- **G4:** rate limit `/users/auth/**` theo IP TCP, không tin header `X-Forwarded-For`. File: `AuthRateLimitFilter.java`.
- **E1:** Eureka yêu cầu Basic auth; 9 client lấy thông tin đăng nhập qua `EUREKA_DEFAULT_ZONE`.

Test: `PublicEndpointsMatcherTest`, `AuthRateLimitFilterTest`, `EurekaSecurityTest`.

## 9. Frontend (`airbnb-client`)

| Lỗi | Đã sửa |
|---|---|
| F1 – token trong localStorage | Access token chỉ giữ trong bộ nhớ, tự xoá token cũ; refresh token không bao giờ đọc được từ JS |
| F3 – proxy ảnh mở | `remotePatterns` chỉ gồm Cloudinary, Unsplash, Google; thêm host qua `IMAGE_REMOTE_HOSTS` |
| Không có CSP | Header `frame-ancestors 'none'`, `object-src 'none'`, `nosniff`, `Referrer-Policy` |
| WCAG | Label cho form đăng nhập; `aria-label` / `aria-pressed` cho nút tim và nút +/- số khách |
| Code chết, ngôn ngữ | Xoá `lib/mock-data.ts`; `<html lang="vi">` |
| 0 test | Thêm Vitest (`auth-storage.test.ts`, `tests/next-config.test.ts`) cùng script `test`, `typecheck`, `format:check` |
| Format fail trên Windows | `.gitattributes eol=lf` (Biome yêu cầu LF), rồi chạy `biome format`. **Nhiều file frontend chỉ đổi khoảng trắng hoặc xuống dòng**, không đổi logic |
| Không có lock file | Thêm `package-lock.json` |

## 10. Build, test, vận hành

| Lỗi | Đã sửa |
|---|---|
| Test `contextLoads` nối vào DB thật | Mọi service có `src/test/resources/application-test.yaml` (H2 hoặc giá trị giả) và `@ActiveProfiles("test")` |
| `build-jar.sh` luôn bỏ test | Mặc định chạy test; bỏ qua phải đặt `SKIP_TESTS=1` |
| `run-local.sh` chờ cứng `sleep 5` | Chờ service trả lời HTTP (có timeout); bắt buộc có `.env` |
| 5 phiên bản Spring Boot | Thống nhất Spring Boot 4.0.6 và Spring Cloud 2025.1.1 |
| Không build được trên JDK 23+ | Lombok 1.18.42 |
| Không Docker, không CI | `Dockerfile` chung, `docker-compose.yml` cho toàn hệ thống (mỗi service một DB và một user, `infrastructure/postgres/init-databases.sh`), `.github/workflows/ci.yml` (10 service, frontend, gitleaks) |
| Kafka compose | Thêm volume; bỏ `host.docker.internal` (không chạy trên Linux); bind `127.0.0.1` |
| Keycloak compose | Bind `127.0.0.1`, mật khẩu admin từ biến môi trường |
| `ngrok.exe` 33 MB trong git | Gỡ khỏi index và thêm vào gitignore |
| `.gitignore` loại `docs/` và lock file | Bỏ hai quy tắc này |
| Script `.sh` bị CRLF trên Windows | `.gitattributes` gốc: `*.sh eol=lf` |

## 11. Tài liệu

- `README.md`: cách chạy, bảng service, lưu ý trên Windows, xác thực giữa các service, việc phải làm tay.
- `docs/state-machines.md`: bảng chuyển trạng thái Booking, Listing và outbox hoàn tiền.
- `KE_HOACH_SUA_LOI.md`: kế hoạch theo module và trạng thái từng mã lỗi.

## 12. Đợt 3: review adversarial `airbnb-client` (23/11/2026)

Review toàn bộ frontend (và các API backend frontend gọi tới), sau đó sửa theo mức độ: chặn merge (B), bảo mật/dữ liệu (S), Medium, Low, middleware/CSP. Mã lỗi khớp với báo cáo review trong phiên làm việc. Cuối đợt có một lần review lại toàn bộ diff; 7 lỗi phát hiện thêm đã sửa (mục 12.7).

**Quy ước chung mới:**
- `src/hooks/useSingleFlight.ts`: khoá đồng bộ bằng ref, mọi nút gây thay đổi dữ liệu đều chặn double click. Khoá được mở lại khi trang khôi phục từ bfcache.
- Response về muộn bị bỏ qua (request id, cờ `cancelled` hoặc AbortController).
- Logic thuần được tách ra `src/lib/*` và có test.

### 12.1 Chặn merge (B1–B6)

| Mã | Lỗi | Đã sửa | File chính |
|---|---|---|---|
| B1 | "Pay now" của booking đang giữ chỗ tạo booking mới (khoá lịch hai lần) | Endpoint mới `POST /payments/bookings/{bookingId}/resume`: trả lại link VNPay còn hạn của đúng booking, chỉ chủ booking gọi được (người khác 404). Cả 3 nút "Pay now" dùng endpoint này. Idempotency key giữ theo intent trong sessionStorage. Chỉ chuyển hướng tới `https://*.vnpayment.vn` / `*.vnpay.vn` | `PaymentService.resumeCheckout`, `useResumePayment.ts`, `payment-redirect.ts`, `payment-form.tsx` |
| B2 | Lưu Access info xoá wifi, mã cửa, hướng dẫn check-in | Tải từ `GET /listings/{id}/access-info` (endpoint public không trả trường này). Khoá Save đến khi tải xong; lỗi thì có nút Retry. Form không bị reset khi lưu panel khác hoặc refresh token | `host/listings/[id]/page.tsx` |
| B3 | Host tự đặt `serviceFeePercentage` (0 = nền tảng mất phí, 100 = khách trả gấp đôi) | Bỏ trường khỏi request. Phí là cấu hình nền tảng `GUEST_SERVICE_FEE_PERCENTAGE` (mặc định 5). Khi khởi động, đồng bộ các listing đã lưu giá trị khác | `GuestServiceFeePolicy`, `GuestServiceFeeAlignment`, `ListingPricingRequest` |
| B4 | Admin gửi `refundAmount` kèm cả quyết định không hoàn tiền | Chỉ gửi khi `PARTIAL_REFUND`, phải là số nguyên dương; đổi quyết định thì xoá số; có hộp xác nhận. Backend vốn đã bỏ qua giá trị này, nên đây là lỗi giao diện | `complaints-management.tsx` |
| B5 | `currency: "VND"` viết cứng, listing tiền tệ khác bị 400 khi checkout | Gửi đúng tiền tệ của listing; listing không định giá bằng VND bị khoá nút kèm thông báo | `payment-form.tsx` |
| B6 | Nhấn Enter ở bước Photos là đăng luôn listing | Enter chỉ chuyển bước; chỉ nút "Publish" mới đăng, và kiểm tra lại đủ mọi bước | `host/listings/new/page.tsx` |

### 12.2 Bảo mật và dữ liệu (S1–S8)

| Mã | Đã sửa |
|---|---|
| S1 | `/me` trả về sau khi logout hoặc đổi người dùng không còn ghi lại hồ sơ vào Redux/localStorage |
| S2 | Wishlist có bộ đếm thế hệ, response của người dùng trước bị bỏ qua; bấm tim hai lần không tạo item trùng |
| S3 | Logout/hết phiên xoá cache thông báo và `temp_username`; bấm Đăng xuất xoá thêm ghi chú chuyến đi; chuông thông báo chỉ dùng sessionStorage |
| S4 | Admin mặc định chỉ thấy số tài khoản đã che (`******6789`), có nút Show/Hide từng dòng |
| S5 | Khôi phục phiên và interceptor dùng chung một lần gọi `/refresh` (`refreshAccessTokenOnce`) |
| S6 | Trạng thái `auth.status: "restoring" \| "ready"`: sau F5 trang host/admin hiện skeleton thay vì "Sign-in required". Guard chỉ đọc token từ Redux (guard admin cũ vẫn mở sau logout) |
| S7 | Drawer chi tiết reservation của admin bỏ qua response của booking mở trước |
| S8 | Không còn hứa hoàn 100% sai: số tiền hoàn chỉ hiện từ báo giá của server; listing thiếu mã chính sách không còn bị coi là FLEXIBLE |

### 12.3 Medium

| Khu vực | Đã sửa |
|---|---|
| Editor của host | Lưu một panel không tải lại cả trang hay xoá thay đổi ở panel khác; bản đồ không tự dời ghim khi mở; nút Activate/Deactivate và thanh chuyển panel hiện trên mobile, Deactivate có xác nhận |
| Giá cuối tuần | Để trống gửi 0 = "không có giá cuối tuần". Backend `ListingPricingRequest.weekendPrice` đổi sang `@DecimalMin("0.0")` (cho phép 0) để xoá được giá đã lưu |
| Trang listings / giao dịch của host | Chặn response cũ; xoá listing lỗi có báo lỗi; tải reservation theo trang 100 dòng; tổng tiền tách theo tiền tệ; refresh token không đưa về trang 1 |
| Checkout | Kiểm tra tham số URL (ngày hợp lệ, không ở quá khứ, ≥ 1 đêm, số khách nguyên và không vượt sức chứa, thú cưng phải được phép); sai thì hiện trang lỗi (`checkout-intent.ts`) |
| Trips, hồ sơ, wishlist | Trips không bị response cũ đè; form hồ sơ không reset khi refresh token; bỏ tim trong collection chỉ xoá item của đúng collection, lỗi thì không xoá card |
| Admin | Block/unblock user, suspend/unsuspend listing có hộp xác nhận; hạn suspend đổi sang múi giờ backend (`NEXT_PUBLIC_BACKEND_TIME_ZONE`), không chọn được ngày quá khứ |
| Tìm kiếm | Dialog lọc đọc lại filter từ URL và không xoá filter khác; chỉ gửi `minPrice`/`maxPrice` khi khác mặc định; card hiện đúng tiền tệ (mặc định VND) |

### 12.4 Low

| Lỗi | Đã sửa |
|---|---|
| `GET /payments/{id}/status` ai có id cũng đọc được | Chỉ khách, host hoặc admin; người khác 404 (payment-service) |
| Đồng hồ đếm ngược thanh toán dùng giờ máy khách | Route `/api/time` cùng domain, đo lệch giờ một lần (`server-clock.ts`). **Phát hiện thêm:** `expiresAt` là `LocalDateTime` không múi giờ, trình duyệt đọc theo giờ Việt Nam, nên khi backend chạy UTC đồng hồ lệch 7 giờ. Nay đọc theo `NEXT_PUBLIC_BACKEND_TIME_ZONE` ở mọi chỗ |
| Lệch ngày | Ngày `yyyy-MM-dd` đọc theo ngày địa phương; ngày mặc định của lịch trống không còn lùi theo UTC; giờ check-in dự phòng của host tính theo `Asia/Ho_Chi_Minh` (`zoned-time.ts`) |
| Đặt 0 đêm, huỷ chỗ giữ, báo giá hết hạn | Khoá Reserve khi < 1 đêm; huỷ chỗ giữ có xác nhận và chặn double click; modal huỷ tự khoá nút khi báo giá hết hạn |
| Upload ảnh | Kiểm tra trước JPEG/PNG/WebP và ≤ 5 MB (giới hạn của user-service), báo lý do từng file, giữ thứ tự ảnh |
| Editor | Banner khi tạo listing dở dang (`?setup=incomplete&failed=<bước>`); chặn sửa listing của host khác (admin vẫn sửa được); timer thông báo được clear |
| Chuông thông báo | "Load more" hiện đúng; hết bị cộng đôi số chưa đọc ở StrictMode; stream không mở lại mỗi lần refresh token |
| Bản đồ | Callback geocode đến muộn không kéo bản đồ về tâm cũ; Maps tải lỗi thì lần sau thử lại |
| Admin | Reservation có debounce 300 ms và phân trang; trang giao dịch tải đủ reservation được tham chiếu để hiện tên |
| Khác | Ghi lượt xem sau khi khôi phục phiên; URL ảnh review chỉ nhận host trong `remotePatterns`; `ListingRatingForm` bắt buộc `bookingId` và lấy người dùng từ Redux |

### 12.5 Chặn route phía server và CSP nonce

| Phần | Đã làm |
|---|---|
| Cookie phiên trên domain frontend | `POST /api/session`: verify access token RS256 qua JWKS của Keycloak (Web Crypto, không thêm dependency), đặt cookie `airstay_session` HttpOnly, SameSite=Strict, ký HMAC, chỉ chứa `sub`, roles, hạn dùng (tối đa 12 giờ). `DELETE` khi đăng xuất. Request đặt cookie đang chạy bị huỷ khi đăng xuất |
| `src/proxy.ts` | `/admin` cần role ADMIN, `/host` cần HOST (`/host/become` chỉ cần đăng nhập); chưa đăng nhập → `/login?next=…`. Nonce mới mỗi request, CSP `script-src 'nonce-…' 'strict-dynamic'` (Google Maps vẫn chạy) |
| Sau đăng nhập | Quay lại `?next=` (chỉ đường dẫn nội bộ) sau khi cookie đã đặt; đặt cookie thất bại thì về `/`, tránh chuyển hướng vô hạn |
| Đánh đổi | Mọi trang render động (cần cho nonce); `style-src` vẫn `'unsafe-inline'` |

### 12.6 Lỗi phát hiện thêm khi sửa

- **Listing tạo mới luôn lưu USD** trong khi thanh toán chỉ nhận VND: mọi listing mới không đặt được. Trang tạo listing và editor nay mặc định VND, 500.000 ₫.
- **Script migrate dữ liệu cũ:** `listing-service/scripts/sql/migrate-usd-to-vnd.sql` và `rollback-usd-to-vnd.sql`. Mặc định dry-run; dừng nếu tràn `numeric(10,2)`; lưu giá cũ vào bảng backup; đổi cả `custom_pricing`. Test trên H2: `UsdToVndMigrationScriptTest`.
- Filter thú cưng và miễn phí huỷ ở trang tìm kiếm không có tác dụng (backend không nhận): **chưa sửa**.

### 12.7 Review lại toàn bộ diff (đã sửa)

Form Access info bị reset khi refresh token; vòng lặp `/login` ↔ `/admin` khi không đặt được cookie phiên; editor mặc định USD; cookie phiên bị đặt lại sau khi đã đăng xuất; admin bị chặn sửa listing; nút "Pay now" kẹt sau khi bấm Back từ VNPay; `resumeCheckout` trả 500 với token có `sub` không phải UUID.

### 12.8 Biến môi trường mới

| Biến | Nơi | Ý nghĩa |
|---|---|---|
| `GUEST_SERVICE_FEE_PERCENTAGE` | listing-service | Phí dịch vụ của khách, mặc định 5 |
| `SESSION_COOKIE_SECRET` | frontend (server) | ≥ 32 ký tự; thiếu thì tắt chặn route phía server |
| `KEYCLOAK_ISSUER_URI` | frontend (server) | Phải khớp claim `iss` |
| `KEYCLOAK_JWKS_URI` | frontend (server) | Tuỳ chọn, khi server không gọi được Keycloak qua địa chỉ trình duyệt (Docker) |
| `NEXT_PUBLIC_BACKEND_TIME_ZONE` | frontend | Múi giờ của JVM backend, mặc định `UTC`; chạy `run-local.sh` trên máy giờ VN thì đặt `Asia/Ho_Chi_Minh` |
| `NEXT_PUBLIC_API_BASE_URL` | frontend | Phải có lúc build: proxy dùng để đặt `connect-src` |

---

## Chưa xong, phải làm tay

1. **Rotate mọi secret** đã từng nằm trong git, sau đó cập nhật `.env`.
2. **Trên Keycloak đang chạy:** tạo role `SERVICE_PAYMENT`, `SERVICE_BOOKING` và client `booking_service` (thiếu bước này thì hoàn tiền và xác nhận thanh toán bị 403).
3. **Xoá secret và `ngrok.exe` khỏi lịch sử git** bằng `git filter-repo`. Việc này đổi toàn bộ SHA, phải báo cả nhóm.
4. **Chạy SQL** đổi kiểu cột ngày sinh; mã hoá lại số tài khoản đang dùng khoá cũ; tạo `rating_db` riêng trên Neon.
5. **Frontend còn thiếu:**
   - Trang admin duyệt tài khoản nhận tiền.
   - Hiển thị giá theo `/price-quote`.
   - Nút tim ở trang tìm kiếm chưa hoạt động.
   - `checkout` hết hạn sớm hơn 3 phút so với trước.
6. **Chưa làm:**
   - Hồ sơ PTTK, ADR, OpenAPI, RTM (bài của nhóm).
   - Flyway (cần schema thật).
   - Tách `BookingService` và các trang React lớn.
   - Chuẩn lỗi RFC 9457.
   - E2E Playwright.
   - SSE chạy nhiều instance.
   - Backend nhận thời gian kèm múi giờ (`Instant`/`OffsetDateTime`) thay vì `LocalDateTime`, để bỏ `NEXT_PUBLIC_BACKEND_TIME_ZONE`.
   - Phân trang phía server cho tìm kiếm (backend trả tối đa 100 kết quả, không có tổng số).
   - Filter thú cưng / miễn phí huỷ ở trang tìm kiếm (backend chưa nhận).
   - Nút tim ở trang chủ và trang phòng khi một listing nằm trong nhiều collection.
7. **Chưa kiểm chứng:**
   - Build image Docker và `docker compose up` (daemon Docker không chạy).
   - CI trên GitHub.
   - Chạy end-to-end với Keycloak, VNPay và Postgres thật.
   - Đợt 3 chưa thử trên trình duyệt: đăng nhập rồi F5 vào `/admin`, `/host`; đăng xuất rồi vào lại `/admin`; "Pay now" rồi bấm Back từ VNPay; bản đồ ở trang tìm kiếm và trang tạo listing; Console không có lỗi CSP.
   - Lệnh meta của psql trong script migrate (máy không có `psql`); chạy dry-run trên bản sao DB trước.
8. **Đợt 3, trước khi deploy:**
   - Đặt các biến ở mục 12.8 (quan trọng nhất: `SESSION_COOKIE_SECRET`, `NEXT_PUBLIC_API_BASE_URL` lúc build).
   - Chọn tỷ giá và chạy `migrate-usd-to-vnd.sql` cho các listing USD đã có; báo cho host.
   - Lần khởi động đầu, mọi listing có phí dịch vụ khác `GUEST_SERVICE_FEE_PERCENTAGE` bị đổi về giá trị này (kể cả listing đang 0%).
