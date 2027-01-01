# Airbnb Clone — Nền tảng đặt phòng lưu trú Microservices & Gợi ý giá thông minh

Hệ thống đặt phòng lưu trú trực tuyến xây dựng theo kiến trúc **Microservices**, kết hợp **10 dịch vụ Spring Boot (Java 21)**, **1 dịch vụ học máy FastAPI (Python + XGBoost)**, giao diện **Next.js 16 (React 19, TypeScript)**, xác thực **Keycloak (OAuth2/JWT)**, hàng đợi sự kiện **Apache Kafka** và thanh toán trực tuyến **VNPay Sandbox**.

---

## 1. Tổng quan hệ thống

### 1.1. Kiến trúc tổng thể

```mermaid
flowchart TB
    FE["airbnb-client (Next.js :3000)"] --> GW["api-gateway (:8888)<br/>JWT Auth & Routing"]
    GW --> LS["listing-service (:8081)"]
    GW --> US["user-service (:8082)"]
    GW --> WS["wishlist-service (:8083)"]
    GW --> NS["notification-service (:8084)"]
    GW --> RS["rating-service (:8085)"]
    GW --> BS["booking-service (:8086)"]
    GW --> PS["payment-service (:8087)"]
    GW --> AS["activity-service (:8089)"]

    LS --> ML["prediction-service (:8088)<br/>FastAPI + XGBoost v2"]
    LS -.-> US
    LS -.-> RS
    BS -.-> PS
    PS -.-> VN["VNPay Sandbox"]

    subgraph Infra["Hạ tầng dùng chung"]
        EU["discovery-service (Eureka :8761)"]
        KC["Keycloak (:8080)"]
        KF["Apache Kafka (:9092)"]
        DB["PostgreSQL (Neon) & MongoDB (Atlas)"]
    end
```

### 1.2. Danh sách các dịch vụ

| Service | Công nghệ | Cổng | CSDL | Vai trò chính |
|---|---|---:|---|---|
| `discovery-service` | Spring Cloud Eureka | `8761` | — | Service Registry (Basic Auth) |
| `api-gateway` | Spring Cloud Gateway | `8888` | — | Định tuyến `/api/v1/**`, xác thực JWT, rate-limit `/users/auth/**` |
| `listing-service` | Spring Boot (Java 21) | `8081` | `listing_db` (Postgres) | Quản lý chỗ ở, ảnh, tiện nghi, lịch trống, giá & điều phối gợi ý giá |
| `user-service` | Spring Boot (Java 21) | `8082` | `user_db` (Postgres) | Hồ sơ người dùng, đăng ký/đăng nhập Keycloak, tài khoản nhận tiền Host |
| `wishlist-service` | Spring Boot (Java 21) | `8083` | `wishlist_db` (Postgres) | Bộ sưu tập chỗ ở yêu thích |
| `notification-service` | Spring Boot (Java 21) | `8084` | MongoDB Atlas | Thông báo realtime (SSE), email, lắng nghe Kafka `notification.events` |
| `rating-service` | Spring Boot (Java 21) | `8085` | `rating_db` (Postgres) | Đánh giá & nhận xét của khách sau chuyến đi |
| `booking-service` | Spring Boot (Java 21) | `8086` | `booking_db` (Postgres) | Đặt phòng, giữ lịch, hủy phòng, khiếu nại, xử phạt chủ nhà |
| `payment-service` | Spring Boot (Java 21) | `8087` | `payment_db` (Postgres) | Thanh toán VNPay, hoàn tiền (refund), chi trả cho Host (payout) |
| `prediction-service` | Python FastAPI + XGBoost | `8088` | — | Suy luận mô hình học máy dự đoán & gợi ý giá thuê phòng (VND/đêm) |
| `activity-service` | Spring Boot (Java 21) | `8089` | `activity_db` (Postgres) | Ghi nhận hành vi xem/tìm kiếm, gợi ý chỗ ở cá nhân hóa |
| `airbnb-client` | Next.js 16 + TypeScript | `3000` | — | Giao diện web cho 3 vai trò: Khách hàng, Chủ nhà, Quản trị viên |

### 1.3. Chức năng chính theo 3 vai trò

- **Khách hàng (Guest):** Đăng ký/đăng nhập qua Keycloak, tìm kiếm & lọc chỗ ở nâng cao (khu vực, khoảng giá, loại phòng, tiện nghi, ngày nhận/trả phòng), lưu danh sách yêu thích, đặt phòng & thanh toán qua **VNPay Sandbox**, theo dõi chuyến đi, xem hướng dẫn nhận phòng, hủy phòng, gửi khiếu nại và đánh giá chỗ ở.
- **Chủ nhà (Host):** Đăng ký làm Host & khai báo tài khoản ngân hàng nhận tiền, đăng chỗ ở mới theo từng bước (tích hợp **Gợi ý giá thông minh**), chỉnh sửa thông tin/ảnh/tiện nghi/lịch trống/giá phòng, quản lý đơn đặt phòng và theo dõi doanh thu chi trả.
- **Quản trị viên (Admin):** Dashboard tổng quan, quản lý & khóa/mở khóa tài khoản, kiểm duyệt & tạm đình chỉ chỗ ở, giám sát đơn đặt phòng & giao dịch, xử lý khiếu nại/hoàn tiền, duyệt tài khoản chi trả Host, xử phạt chủ nhà và theo dõi Audit Log.

---

## 2. Chức năng thông minh — Gợi ý giá thuê phòng (Smart Price Suggestion)

### 2.1. Bài toán và mô hình sử dụng

Tính năng hỗ trợ chủ nhà định giá phòng hợp lý theo đêm (`VND / đêm`) tại khu vực TP. Hồ Chí Minh bằng mô hình hồi quy **XGBoost Regressor** (phiên bản **`2.0.0`**):

- **Dữ liệu huấn luyện:** Thu thập và làm sạch từ Airbnb TP.HCM (`952` mẫu hợp lệ sau chuẩn hóa, chia phân tầng `70/15/15` thành `809` mẫu Train+Val và `143` mẫu Test cố định).
- **Biến mục tiêu:** `log1p(price)` lúc huấn luyện và `expm1()` lúc suy luận (đơn vị `VND/đêm`).
- **Đầu vào chuẩn hóa khớp 1-1 với hệ thống (`34` đặc trưng sau One-Hot Encoding):**
  - Quy mô & loại phòng: `bedrooms`, `accommodates`, `beds`, `bathrooms`, `room_type` (`ENTIRE_PLACE` ↔ `"Entire home/apt"`, `PRIVATE_ROOM` ↔ `"Private room"`).
  - Vị trí địa lý: `latitude`, `longitude`, khoảng cách Haversine tới trung tâm Quận 1 (`dist_center_km`), khu vực `search_area` (Quận 1, Quận 2, Quận 3, Bình Thạnh, Phú Nhuận, TP.HCM).
  - Tiện ích chuẩn hóa: 10 cờ nhị phân (`has_kitchen`, `has_pool`, `has_parking`, `has_washer`, `has_tv`, `has_workspace`, `has_elevator`, `has_gym`, `has_balcony`, `has_bbq`) và `core_amenity_count` (`0–10`) ánh xạ qua cột `amenities.code`.
  - Uy tín & đánh giá: `host_is_superhost`, `number_of_reviews`, `review_scores_rating` (thang `1.0–5.0`; phòng mới chưa có đánh giá truyền `null` để điền trung vị `4.92` kèm cờ `has_reviews = 0`).
- **Đóng gói không phụ thuộc `pickle`:** Mô hình được xuất ra định dạng native **`xgb_model.json`** + **`preprocessing_config.json`** (kiểm chứng độ lệch với sklearn Pipeline = `0 VND`), giúp `prediction-service` chạy nhẹ, nhanh và độc lập phiên bản Python.

### 2.2. Kết quả đánh giá mô hình (Tập Test cố định `143` mẫu)

| Chỉ số | Train + Val (`809` mẫu) | Test Set (`143` mẫu) |
|---|---:|---:|
| **RMSE (VND)** | `267.640` | **`477.334`** |
| **MAE (VND)** | `172.694` | **`303.741`** |
| **MAPE (%)** | `12,08%` | **`20,02%`** |
| **$R^2$** | `0.9073` | **`0.7257`** |

Thực nghiệm đường học (**Learning Curve** với `25%`, `50%`, `75%`, `100%` dữ liệu huấn luyện) cho thấy khi tăng từ `202` lên `809` mẫu, `RMSE` giảm **`8,28%`**, `MAE` giảm **`13,18%`** và $R^2$ tăng từ `0.6739` lên **`0.7257`**, chưa chạm ngưỡng bão hòa.

### 2.3. Luồng tích hợp và API

Chủ nhà có thể tùy chọn bấm **"Gợi ý giá"** ở **Bước 6 – Đặt giá** khi tạo chỗ ở (`/host/listings/new`) hoặc trong **Tab Giá** khi chỉnh sửa chỗ ở (`/host/listings/[id]`). Hệ thống hiển thị giá đề xuất, khoảng tham khảo (`±20%`) và nút **"Áp dụng giá này"** — chủ nhà luôn là người quyết định cuối cùng.

| Endpoint | Quyền | Mục đích |
|---|---|---|
| `POST /api/v1/listings/pricing/suggest` | `ROLE_HOST` | Gợi ý giá cho phòng nháp chưa lưu DB (Bước 6 tạo phòng). |
| `POST /api/v1/listings/{listingId}/pricing/suggest` | `@CanManageListing` | Gợi ý giá cho phòng đã tồn tại (kết hợp DB + rating + superhost + override tạm). |
| `GET http://prediction-service:8088/health` | Nội bộ | Kiểm tra trạng thái dịch vụ và phiên bản mô hình. |
| `POST http://prediction-service:8088/internal/v1/predict` | Nội bộ | API suy luận trực tiếp trên `prediction-service` (chỉ `listing-service` gọi). |

Nếu `prediction-service` tạm gián đoạn, `listing-service` trả lỗi mềm `HTTP 503` (`PRICE_PREDICTION_UNAVAILABLE`) để không cản trở việc chủ nhà nhập và lưu giá thủ công.

---

## 3. Cấu trúc thư mục

```text
airbnb/
├── api-gateway/               # Spring Cloud Gateway (:8888)
├── discovery-service/         # Eureka Server (:8761)
├── listing-service/           # Quản lý chỗ ở, tiện nghi, giá & orchestrator AI (:8081)
├── user-service/              # Quản lý người dùng & Host payout (:8082)
├── wishlist-service/          # Danh sách yêu thích (:8083)
├── notification-service/      # Thông báo Kafka / SSE / Email (:8084)
├── rating-service/            # Đánh giá chỗ ở (:8085)
├── booking-service/           # Đặt phòng, hủy, khiếu nại (:8086)
├── payment-service/           # Thanh toán VNPay, hoàn tiền, chi trả (:8087)
├── activity-service/          # Theo dõi hành vi & gợi ý (:8089)
├── prediction-service/        # FastAPI suy luận giá (:8088)
│   ├── app/                   # main.py, predictor.py, schemas.py
│   ├── models/                # xgb_model.json, preprocessing_config.json, metadata.json
│   ├── tests/                 # pytest
│   └── build-model/           # Notebook, dataset.csv, train_model.py, learning_curve.py, báo cáo
├── airbnb-client/             # Frontend Next.js 16 (:3000)
├── infrastructure/            # Cấu hình Keycloak realm, script migrate DB
├── run-local/                 # Script build & chạy local (build.sh, run.sh, set-env.sh)
├── docker-compose.yml         # Triển khai toàn bộ backend + Kafka + Keycloak
└── .env.example               # Mẫu biến môi trường backend
```

---

## 4. Hướng dẫn cài đặt và chạy hệ thống

### 4.1. Yêu cầu môi trường

- **Java 21** (JDK 21) và Maven Wrapper (`./mvnw`).
- **Node.js 22+** và `npm`.
- **Python 3.12+** (cho `prediction-service` khi chạy local).
- **Docker & Docker Compose** (nếu chạy bằng Docker).
- Cơ sở dữ liệu Cloud **PostgreSQL (Neon)** và **MongoDB Atlas** (cấu hình qua biến môi trường).

### 4.2. Cách 1: Chạy toàn bộ Backend bằng Docker Compose

1. Tạo file `.env` từ mẫu và điền đầy đủ thông tin DB, Keycloak, Cloudinary, Mail, VNPay:
   ```bash
   cp .env.example .env
   ```
2. Build và khởi động toàn bộ dịch vụ (gồm Kafka, Keycloak, Eureka, 10 Java services và `prediction-service`):
   ```bash
   docker compose up -d --build
   ```
3. Kiểm tra các cổng chính:
   - API Gateway: `http://localhost:8888`
   - Keycloak: `http://localhost:8080`
   - Eureka Dashboard: `http://localhost:8761`
   - Price Prediction Health: `http://localhost:8088/health`

### 4.3. Cách 2: Chạy Backend Local bằng `run-local/` (không dùng Docker cho service)

1. Cấu hình biến môi trường trong `run-local/set-env.sh` (hoặc `.env` ở thư mục gốc).
2. Cài môi trường Python cho `prediction-service` (lần đầu):
   ```bash
   cd prediction-service
   python -m venv .venv
   # Windows PowerShell:
   .\.venv\Scripts\pip.exe install -r requirements.txt
   # Linux / Git Bash:
   .venv/bin/pip install -r requirements.txt
   cd ..
   ```
3. Build toàn bộ JAR cho các Java services:
   ```bash
   sh run-local/build.sh
   ```
4. Khởi động hệ thống qua bảng điều khiển tương tác (hỗ trợ khởi động `all` hoặc chọn từng service theo số/tên):
   ```bash
   sh run-local/run.sh
   ```
   *(Khởi động lại riêng 1 service sau khi sửa `set-env.sh`: gõ `k <tên-service>` → `q` thoát menu → chạy lại `sh run-local/run.sh <tên-service>`).*

### 4.4. Chạy Frontend (`airbnb-client`)

```bash
cd airbnb-client
cp .env.example .env.local   # điền NEXT_PUBLIC_API_BASE_URL=http://localhost:8888, SESSION_COOKIE_SECRET, KEYCLOAK_ISSUER_URI...
npm ci
npm run dev
```

Truy cập ứng dụng tại: **`http://localhost:3000`**

### 4.5. Migration cơ sở dữ liệu

Hibernate (`ddl-auto=update`) tự tạo bảng/cột cơ bản nhưng không chạy các script ràng buộc và index trong `<service>/src/main/resources/db/migration/`. Chạy migration bằng:

```bash
bash infrastructure/db/migrate.sh <service> --env-file .env          # xem các file chưa chạy
bash infrastructure/db/migrate.sh <service> --env-file .env --apply  # áp dụng migration
```

Trong đó `<service>` gồm: `user`, `listing`, `wishlist`, `rating`, `booking`, `payment`.
*(Lưu ý cho tính năng gợi ý giá: chạy migration `listing-service/src/main/resources/db/migration/V20261231_01_amenity_codes_and_room_type_cleanup.sql` để bổ sung cột `amenities.code`, thêm `Balcony`/`Elevator`/`Gym` và chuẩn hóa `room_type`).*

---

## 5. Huấn luyện lại mô hình & Kiểm thử

### 5.1. Huấn luyện lại mô hình và vẽ Đường học (Learning Curve)

```bash
# Huấn luyện lại XGBoost v2 và xuất xgb_model.json + preprocessing_config.json
python prediction-service/build-model/train_model.py

# Chạy thực nghiệm Learning Curve (25%, 50%, 75%, 100%) và xuất reports/learning_curve.png
python prediction-service/build-model/learning_curve.py

# Kiểm thử nhanh trên 3 phòng thật trong Tập Test
python prediction-service/build-model/test_model/predict_cli.py --demo
```

### 5.2. Chạy kiểm thử tự động

```bash
# 1. Dịch vụ học máy (prediction-service)
cd prediction-service && .venv/Scripts/python.exe -m pytest -v

# 2. Từng dịch vụ Spring Boot (dùng profile test với H2 in-memory)
cd listing-service && ./mvnw test

# 3. Frontend (TypeScript + Vitest)
cd airbnb-client && npm run typecheck && npm test
```
