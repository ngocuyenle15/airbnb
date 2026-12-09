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
