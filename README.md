# Airbnb clone — microservices

Nền tảng đặt phòng lưu trú: 10 service Spring Boot (Java 21) + client Next.js, Keycloak, Kafka, VNPay sandbox.

| Service | Cổng | CSDL | Vai trò |
|---|---|---|---|
| discovery-service | 8761 | — | Eureka (yêu cầu Basic auth) |
| api-gateway | 8888 | — | Định tuyến `/api/v1/**`, rate limit `/users/auth/**` |
| listing-service | 8081 | listing_db | Phòng, ảnh, giá, tìm kiếm |
| user-service | 8082 | user_db | Hồ sơ, đăng ký/đăng nhập qua Keycloak, tài khoản nhận tiền |
| wishlist-service | 8083 | wishlist_db | Danh sách yêu thích |
| notification-service | 8084 | MongoDB | Thông báo (Kafka `notification.events`), email, SSE |
| rating-service | 8085 | rating_db | Đánh giá |
| booking-service | 8086 | booking_db | Đặt phòng, huỷ, khiếu nại, outbox hoàn tiền |
| payment-service | 8087 | payment_db | VNPay, hoàn tiền, payout |
| activity-service | 8089 | activity_db | Hành vi người dùng, gợi ý |

Kế hoạch sửa lỗi theo bản review: [KE_HOACH_SUA_LOI.md](KE_HOACH_SUA_LOI.md).

## Chạy toàn hệ thống bằng Docker

```bash
cp .env.example .env          # điền giá trị; KHÔNG commit .env
docker compose up -d --build
```

Compose tạo Postgres cục bộ, **mỗi service một database và một user riêng** (`infrastructure/postgres/init-databases.sh`), Mongo, Kafka, Keycloak (import realm `airbnb`). Mọi cổng chỉ bind `127.0.0.1`.

## Chạy từng service trên máy (không Docker cho service)

```bash
cp .env.example .env                                   # bắt buộc: application.yaml không còn giá trị mặc định cho secret
(cd infrastructure/keycloak && docker compose --env-file ../../.env up -d)
(cd infrastructure/kafka && docker compose up -d)
sh build-all-jar.sh                                    # chạy test; SKIP_TESTS=1 chỉ dùng khi khẩn cấp
sh run-local.sh                                        # chờ từng service trả lời HTTP (timeout STARTUP_TIMEOUT_SECONDS)
cd airbnb-client && cp .env.example .env.local && npm ci && npm run dev
```

## Biến môi trường

Backend đọc `.env` ở thư mục gốc (mẫu: `.env.example`, mọi secret đều bắt buộc). Frontend đọc `airbnb-client/.env.local` (mẫu: `airbnb-client/.env.example`). Các biến dưới đây thêm ở đợt sửa 23/11/2026; danh sách đầy đủ nằm trong hai file mẫu.

**Backend (`.env` gốc)**

| Biến | Mặc định | Ý nghĩa |
|---|---|---|
| `GUEST_SERVICE_FEE_PERCENTAGE` | `5` | Phí dịch vụ của khách (% tiền phòng), listing-service. Host không đặt được. **Mỗi lần khởi động, mọi listing được đồng bộ về giá trị này**, kể cả listing đang lưu 0%. |

**Frontend (`airbnb-client/.env.local`)**

| Biến | Bắt buộc | Ý nghĩa |
|---|---|---|
| `NEXT_PUBLIC_API_BASE_URL` | Có, **lúc build** | Gateway, ví dụ `http://localhost:8888`. Ngoài gọi API, proxy dùng origin này cho `connect-src` của CSP; thiếu thì trình duyệt chặn mọi lời gọi API. |
| `SESSION_COOKIE_SECRET` | Nên có | ≥ 32 ký tự ngẫu nhiên (`openssl rand -base64 48`). Ký cookie phiên dùng để chặn `/admin`, `/host` phía server. **Thiếu thì việc chặn này tắt**: chỉ còn guard phía client và phân quyền ở backend. |
| `KEYCLOAK_ISSUER_URI` | Có khi bật chặn route | Phải khớp claim `iss` của access token (URL realm mà trình duyệt thấy), mặc định `http://localhost:8080/realms/airbnb`. |
| `KEYCLOAK_JWKS_URI` | Không | JWKS theo địa chỉ mà **server Next.js** gọi được, ví dụ khi frontend chạy trong Docker. Mặc định `${KEYCLOAK_ISSUER_URI}/protocol/openid-connect/certs`. |
| `NEXT_PUBLIC_BACKEND_TIME_ZONE` | Không, mặc định `UTC` | Múi giờ của JVM backend. Backend trả và nhận `LocalDateTime` không kèm múi giờ (hạn giữ chỗ, hạn báo giá huỷ, hạn suspend). Docker chạy UTC; nếu chạy `run-local.sh` trên máy giờ Việt Nam thì đặt `Asia/Ho_Chi_Minh`, nếu không đồng hồ đếm ngược thanh toán lệch 7 giờ. |

Chặn route phía server hoạt động thế nào: sau khi đăng nhập, client gửi access token tới `/api/session`; server Next.js verify chữ ký qua JWKS của Keycloak rồi đặt cookie HttpOnly chỉ chứa `sub`, roles và hạn dùng. `airbnb-client/src/proxy.ts` đọc cookie này để chặn `/admin`, `/host`, đồng thời gắn CSP có nonce cho mọi trang (vì vậy mọi trang đều render động).

## Migration CSDL (chạy tay)

Hibernate (`ddl-auto=update`) tạo bảng và thêm cột, nhưng **không** chạy các file trong `<service>/src/main/resources/db/migration`: không xoá cột cũ, không tạo ràng buộc chống trùng lịch `bookings_no_date_overlap`, không tạo partial unique index. Các file này chạy bằng script dưới đây (cần `bash` và `psql`; trên Windows dùng Git Bash):

```bash
bash infrastructure/db/migrate.sh booking --env-file .env                                  # chỉ liệt kê file chưa chạy, không sửa gì
bash infrastructure/db/migrate.sh booking --env-file .env --mark-applied <file.sql> ...    # ghi nhận file đã chạy tay (không chạy lại)
bash infrastructure/db/migrate.sh booking --env-file .env --apply                          # chạy các file còn lại, dừng ở lỗi đầu tiên
```

- Service: `user`, `listing`, `wishlist`, `rating`, `booking`, `payment`. Script dùng `<SERVICE>_DB_URL/USERNAME/PASSWORD`; bỏ `--env-file` thì lấy từ biến môi trường.
- Lịch sử nằm trong bảng `schema_migrations_<service>` (tách theo service vì listing và rating có thể dùng chung database). Mỗi file chạy trong một transaction cùng với dòng lịch sử của nó: lỗi thì file đó rollback toàn bộ, sửa xong chạy lại `--apply`.
- `--apply` không hỏi lại. Đọc dòng `Service ..., database ...` của lệnh liệt kê để chắc chắn đúng database.

**Lần đầu trên database đang có dữ liệu:**

1. Sao lưu (Neon: tạo branch) và dừng service tương ứng.
2. Chạy lệnh liệt kê. Lúc này mọi file đều hiện "pending", kể cả file đã từng chạy tay, vì chưa có lịch sử.
3. File nào đã chạy tay thì `--mark-applied`, nhất là các file ở bảng dưới. Kiểm tra nhanh bằng `psql`:
   ```sql
   SELECT conname FROM pg_constraint WHERE conname = 'bookings_no_date_overlap';                                      -- có dòng: booking V20261204_10 đã chạy
   SELECT 1 FROM information_schema.columns WHERE table_name = 'wishlist_categories' AND column_name = 'is_default';  -- có dòng: wishlist V20261204_01 CHƯA chạy
   SELECT 1 FROM information_schema.columns WHERE table_name = 'payments' AND column_name = 'client_secret';          -- không có dòng: đánh dấu hai file payment ở bảng dưới
   ```
4. `--apply`, rồi khởi động lại service.

**Database mới:** khởi động service một lần để Hibernate tạo bảng, dừng lại, `--mark-applied` hai file payment ở bảng dưới, rồi `--apply`.

**File không an toàn khi chạy lại hoặc chạy sai chỗ.** Các file không có trong bảng chạy lại được mà không đổi kết quả.

| File | Vấn đề |
|---|---|
| payment `V20260524_01_payment_marketplace` | Cần cột `payments.stripe_payment_intent_id`. Báo lỗi trên database mới hoặc sau `V20261204_05`; chạy tay ngoài transaction còn thêm lại các cột Stripe đã xoá. |
| payment `V20260601_04_vnpay_schema_cleanup` | Cần cột `client_secret`, `stripe_payment_intent_id`. Báo lỗi trong cùng các trường hợp trên. |
| booking `V20260531_02_booking_pricing_snapshot` | Chạy lại sau `V20261204_08` sẽ thêm lại cột `host_payout_eligible` đã xoá. |
| listing `V20261204_05_rating_text_pricing_precision_and_cover_index` | Mỗi lần chạy đặt phí dịch vụ của **mọi** listing về 15%. listing-service chỉ đồng bộ lại về `GUEST_SERVICE_FEE_PERCENTAGE` khi khởi động, nên phải dừng service trước và khởi động lại ngay sau đó. |
| listing `V20261204_03`, `V20261204_05` | Sửa bảng `ratings`, nên báo lỗi nếu rating-service dùng database riêng và `listing_db` không có bảng này. |

**File có thể dừng vì dữ liệu cũ** (sửa dữ liệu rồi chạy lại): booking `V20260531_06` (một booking có nhiều khiếu nại chưa đóng), booking `V20261204_09` (dòng con trỏ tới booking không tồn tại), booking `V20261204_10` (lịch đã trùng), listing `V20261204_04` (trùng ngày trong lịch), listing `V20261204_05` (nhiều ảnh bìa), rating `V20260703_02` (nhiều đánh giá cho một booking), user `V20261204_03` (nhiều tài khoản nhận tiền mặc định), payment `V20261204_07` (nhiều refund cũ cùng mang UUID toàn số 0 do `V20260531_03` điền).

**File xoá dữ liệu, không hoàn tác được:** booking `V20261204_07`, `_08`; listing `V20261204_03`; payment `V20261204_05`, `_06`; user `V20261204_01`, `_02`; wishlist `V20261204_01`.

## Kiểm tra trước khi tạo PR

```bash
# mỗi service backend (test dùng profile "test": H2 / giá trị giả, không chạm CSDL thật)
cd <service> && mvn -B verify
# frontend
cd airbnb-client && npm run format:check && npm run lint && npm run typecheck && npm test && npm run build
```

CI chạy đúng các lệnh trên: `.github/workflows/ci.yml` (kèm quét secret bằng gitleaks).

## Lưu ý trên Windows

- `core.autocrlf=true` làm mọi file thành CRLF; frontend có `airbnb-client/.gitattributes` (`eol=lf`) vì Biome yêu cầu LF.
- nvm-windows dùng symlink: nếu `npm install` báo `'node' is not recognized` trong script postinstall, thêm thư mục chứa `node.exe` (lấy bằng `node -p "require('path').dirname(process.execPath)"`) vào đầu `PATH` rồi chạy lại.
- Gọi Maven từ Node/cmd: dùng đường dẫn đầy đủ tới `mvn.cmd` nếu cmd không thấy `mvn`.
- JDK: dự án nhắm Java 21. Lombok đã nâng lên 1.18.42 để build được trên JDK 23–25.

## Xác thực giữa các service

| Gọi | Token | Bên nhận kiểm tra |
|---|---|---|
| booking → payment (tạo hoàn tiền) | client-credentials `booking_service` | realm role `SERVICE_BOOKING` |
| booking → listing (tự đình chỉ phòng khi host bị phạt) | `booking_service` | `ROLE_SERVICE_BOOKING` hoặc `ROLE_ADMIN` |
| payment → booking (xác nhận thanh toán) | `payment_service` | realm role `SERVICE_PAYMENT` |
| payment → user (tài khoản nhận tiền, số tài khoản đầy đủ) | `payment_service` | realm role `SERVICE_PAYMENT` hoặc `ADMIN` |

Role `SERVICE_*` chỉ gán cho service account, người dùng không thể có. Không còn tin vào chuỗi `azp`.

## Việc phải làm tay (không tự động được)

1. **Rotate toàn bộ secret đã từng nằm trong git** (commit `75ae54b`): mật khẩu Neon (mọi DB + Keycloak), URI MongoDB Atlas, app password Gmail, client secret `user_service`/`payment_service`, Cloudinary, VNPay hash-secret, mật khẩu admin Keycloak, `JWT_SIGNER_KEY`, `HOST_PAYOUT_ENCRYPTION_KEY`. Sau khi rotate, ghi giá trị mới vào `.env`.
2. **Mã hoá lại số tài khoản ngân hàng** đang được mã hoá bằng khoá công khai cũ (`local-sandbox-change-me`) — service ghi log ERROR khi còn dùng khoá này.
3. **Realm Keycloak đang chạy không tự cập nhật** (realm JSON chỉ được import khi realm chưa tồn tại). Trên Admin Console: tạo realm role `SERVICE_PAYMENT`, `SERVICE_BOOKING`; tạo client `booking_service` (confidential, service account bật, secret = `BOOKING_SERVICE_IDP_CLIENT_SECRET`); gán `SERVICE_PAYMENT` cho service account của `payment_service`, `SERVICE_BOOKING` cho `booking_service`.
4. **Xoá secret và `ngrok.exe` khỏi lịch sử git** (đổi toàn bộ SHA — báo cả nhóm, mọi người phải clone lại):
   ```bash
   git filter-repo --path infrastructure/ngrok/ngrok.exe --invert-paths
   git filter-repo --replace-text secrets-to-remove.txt   # mỗi dòng một secret cũ
   git push --force-with-lease
   ```
5. **rating-service** trước đây dùng `listing_db`; nếu dùng Neon, tạo `rating_db` riêng, chuyển bảng `ratings` sang rồi đổi `RATING_DB_URL`.
6. **Listing đang định giá bằng USD không đặt được** (VNPay chỉ nhận VND). Chọn tỷ giá, sao lưu DB, chạy dry-run rồi mới áp dụng:
   ```bash
   cd listing-service
   psql "$LISTING_DB_URL" -v rate=25500 -f scripts/sql/migrate-usd-to-vnd.sql                # xem trước
   psql "$LISTING_DB_URL" -v rate=25500 -v apply=true -f scripts/sql/migrate-usd-to-vnd.sql   # áp dụng
   ```
   Hoàn tác: `scripts/sql/rollback-usd-to-vnd.sql`. Chi tiết ở đầu file script.
7. **Chạy các file migration còn thiếu** bằng `infrastructure/db/migrate.sh`, xem mục [Migration CSDL](#migration-csdl-chạy-tay). Quan trọng nhất: wishlist `V20261204_01` (cột `is_default` cũ còn lại làm tạo bộ sưu tập lỗi 500) và booking `V20261204_10` (ràng buộc chống trùng lịch).
