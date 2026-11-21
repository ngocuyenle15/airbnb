# Danh sách những gì đã sửa

Đối chiếu với `BaoCao_Review_DoAn_Airbnb.docx` (commit gốc `75ae54b`). Cập nhật 21/11/2026. **Chưa commit.**
Trạng thái chi tiết từng mã lỗi và phần còn tồn đọng: [KE_HOACH_SUA_LOI.md](KE_HOACH_SUA_LOI.md), mục 17.

## Kết quả kiểm tra cuối

| Phần | Lệnh | Kết quả |
|---|---|---|
| 10 service backend | `mvn -B verify` trong từng service | **335 test pass, 0 lỗi** (trước khi sửa: khoảng 130, và các test `contextLoads` nối vào DB thật) |
| Frontend | `npm run format:check`, `lint`, `typecheck`, `test`, `build` | Tất cả pass; Vitest 8/8 (trước khi sửa: 0 test) |
| Mutation test | Cố ý làm hỏng từng guard rồi chạy lại test | Khoảng 110 lần đều có test fail; 1 ngoại lệ (thứ tự sắp xếp khi hai phòng tạo cùng thời điểm) |

| Service | Test trước → sau |
|---|---|
| listing-service | 31 → 99 |
| payment-service | 7 → 51 |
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
   - Siết `script-src` trong CSP.
   - E2E Playwright.
   - SSE chạy nhiều instance.
7. **Chưa kiểm chứng:**
   - Build image Docker và `docker compose up` (daemon Docker không chạy).
   - CI trên GitHub.
   - Chạy end-to-end với Keycloak, VNPay và Postgres thật.
