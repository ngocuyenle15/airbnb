# Quy Trình Machine Learning – Dự Đoán Giá Phòng Airbnb TP. Hồ Chí Minh

Tài liệu mô tả chi tiết từng bước trong quy trình xây dựng mô hình dự đoán giá phòng Airbnb tại TP. Hồ Chí Minh (bài toán hồi quy với biến mục tiêu `price` — đơn vị: VND/đêm) cùng kết quả đạt được ở từng giai đoạn.

> **Dữ liệu sau làm sạch:** `machine-learning/data/dataset.csv` (`961` dòng × `34` cột)  
> **Dữ liệu gốc ban đầu:** `dataset/airbnb_hcmc_1000.csv` (`1.002` dòng × `37` cột)

---

## Tổng quan tiến độ 8 bước

| Bước | Giai đoạn | Trạng thái |
|---|---|---|
| 1 | Data Collection – Thu thập dữ liệu | Hoàn thành |
| 2 | Data Understanding – Tìm hiểu dữ liệu (EDA) | Hoàn thành |
| 3 | Data Cleaning – Làm sạch dữ liệu | Hoàn thành |
| 4 | Data Splitting – Chia tập dữ liệu | Hoàn thành |
| 5 | Feature Engineering & Preprocessing – Xây dựng & tiền xử lý đặc trưng | Hoàn thành |
| 6 | Model Training – Huấn luyện XGBoost (Baseline) | Hoàn thành |
| 7 | Model Optimization – Tối ưu siêu tham số XGBoost trên CV | Hoàn thành |
| 8 | Final Evaluation & Model Saving – Đánh giá cuối & lưu mô hình | Hoàn thành |

---

## Bước 1: Data Collection – Thu thập dữ liệu

### Quá trình thực hiện
Thu thập dữ liệu các listing đang niêm yết trên nền tảng Airbnb tại khu vực TP. Hồ Chí Minh (ưu tiên khu vực trung tâm và các quận lân cận). Dữ liệu gồm 5 nhóm thông tin chính:
- **Định danh & mô tả:** `listing_id`, `url`, `search_area`, `title`, `subtitle`, `property_type_and_location`, `description_snippet`.
- **Thông tin giá:** `price`, `price_total`, `nights`, `currency`, `price_display`.
- **Vị trí địa lý:** `latitude`, `longitude`, `dist_center_km` (khoảng cách tới trung tâm TP.HCM).
- **Quy mô & loại chỗ ở:** `room_type`, `accommodates`, `bedrooms`, `beds`, `bathrooms`.
- **Tiện ích, đánh giá & thông tin chủ nhà:** `amenities`, 12 cờ nhị phân tiện ích (`has_wifi`, `has_ac`, `has_kitchen`, `has_pool`, `has_parking`, `has_washer`, `has_tv`, `has_workspace`, `has_elevator`, `has_gym`, `has_balcony`, `has_bbq`), `review_scores_rating`, `number_of_reviews`, `host_is_superhost`, `host_name`.

### Kết quả đạt được
- Thu thập được bộ dữ liệu thô gồm **1.002 listing** và **37 thuộc tính** (`dataset/airbnb_hcmc_1000.csv`).
- **0 dòng trùng lặp** hoàn toàn, **0 trùng `listing_id`** và `url`.

---

## Bước 2: Data Understanding – Tìm hiểu dữ liệu (EDA)

### Quá trình thực hiện
Kiểm tra cấu trúc dữ liệu, kiểu dữ liệu, tỷ lệ thiếu (missing values), phân phối biến mục tiêu `price`, phân bố theo loại phòng/khu vực, kiểm tra giá trị ngoại lai (outliers), tính nhất quán giữa các trường và hệ số tương quan với `log(price)`.

### Kết quả đạt được (phát hiện trên tập thô 1.002 dòng)
1. **Phân bố giá ban đầu (`price`):**
   - Dao động từ `261.060` đến `21.563.577` VND/đêm; trung vị `1.456.717`, trung bình `1.893.884`.
   - Phân phối **lệch phải mạnh** (`skewness = 4.12`) do có 36 biệt thự/penthouse cao cấp (giá từ 5 triệu đến > 21 triệu/đêm).
2. **Các vấn đề chất lượng dữ liệu phát hiện được:**
   - **Lỗi parse `bathrooms` (1 outlier cực nặng):** Listing `1699081809456575112` ghi `bathrooms = 118.0` do scraper bắt nhầm số `118` trong tiêu đề (*"Căn hộ thanh lịch 118/2 phòng ngủ/3 giường/2 nhà vệ sinh..."*). Riêng 1 điểm này kéo tương quan `bathrooms` với `log(price)` từ `0.682` xuống `0.215`.
   - **Lỗi lấy giá gốc khi có khuyến mãi (176 dòng — 17,6%):** Ở các listing có giảm giá (`price_display` chứa `"giá gốc"`), cột `price` đang lấy giá gốc gạch ngang thay vì giá bán thực tế (chênh trung bình **+17,3%**, tối đa **58,6%**).
   - **Cột `host_name` bị hỏng hoàn toàn:** Chỉ chứa text giao diện bị scrape nhầm (`"siêu cấp"`: 412, `"Gặp gỡ host của bạn"`: 223, `"hữu ích và thân thiện"`: 1, thiếu: 366).
   - **Thiếu dữ liệu:** `bedrooms` thiếu 183 dòng (18,3%, toàn bộ thuộc `Entire home/apt`), `beds` thiếu 6 (0,6%), `bathrooms` thiếu 3 (0,3%), `review_scores_rating` thiếu 212 (21,2% — khớp 100% với các phòng mới có `number_of_reviews = 0`), `property_type_and_location` thiếu 213 (21,3%), `description_snippet` thiếu 290 (28,9%).
   - **Lẫn địa điểm ngoài TP.HCM (5 dòng):** Có listing nằm ở Long Thành (Đồng Nai), Thủ Dầu Một và Thuận An (Bình Dương) với `dist_center_km` lên đến `17–33 km`.
   - **Cột hằng số / gần như hằng số:** `currency` chỉ có 1 giá trị (`VND`); `has_wifi` (99,4%) và `has_ac` (99,2%) gần như không có độ biến thiên.

---

## Bước 3: Data Cleaning – Làm sạch dữ liệu

### Quá trình thực hiện
Thực hiện làm sạch có kiểm chứng theo từng bước và lưu kết quả sang `machine-learning/data/dataset.csv`:
1. **Sửa outlier `bathrooms`:** Cập nhật listing `1699081809456575112` từ `118.0` → `2.0`.
2. **Khôi phục & điền khuyết `bedrooms` (183 dòng thiếu → 0):**
   - Trích xuất trực tiếp từ `subtitle` (hỗ trợ cả tiếng Việt/Anh, viết tắt `PN`/`BR`/`BD`, chữ số viết bằng chữ và chuỗi lỗi dấu tách Unicode): khôi phục chính xác **138 dòng** (0 dòng bất thường khi kiểm tra chéo với `accommodates` và `beds`).
   - Với **45 dòng còn lại** (44/45 dòng có `beds == bathrooms`, nhóm này trên tập đã biết khớp `bedrooms == beds` tới **96,02%**): điền theo `beds`.
3. **Chuẩn hóa `price` và `price_total` về giá thực tế sau giảm giá:**
   - Trích xuất giá thực tế từ `price_display` cho toàn bộ **176 dòng có khuyến mãi** và cập nhật trực tiếp `price_total`, `price = round(price_total / nights)`.
4. **Lọc phân khúc giá phổ thông (`price < 5.000.000` VND):**
   - Loại bỏ **36 dòng** phân khúc biệt thự/penthouse cao cấp (`≥ 5.000.000` VND/đêm, chiếm 3,59%) để tránh đuôi lệch phải quá lớn làm nhiễu mô hình.
5. **Xóa cột rác/thừa:** Loại bỏ 3 cột `host_name`, `currency`, `price_display`.
6. **Lọc bỏ 5 listing ngoài TP.HCM:** Loại các ID `1505483240474001169` (Long Thành), `1403654287140763426` & `1605028105194604613` (Thủ Dầu Một), `896603369900040430` (Thuận An), và `1683752739715357627` (tọa độ Thủ Dầu Một, 22 km).
7. **Điền nốt `beds` (6 dòng) & `bathrooms` (3 dòng)** theo `max(1, bedrooms)`, đồng thời ép `bedrooms` và `beds` sang kiểu số nguyên (`int64`).

### Kết quả đạt được

| Chỉ số | Trước làm sạch (`airbnb_hcmc_1000.csv`) | Sau làm sạch (`dataset.csv`) |
|---|---|---|
| Số dòng × Số cột | `1.002 × 37` | **`961 × 34`** |
| Thiếu ở các cột số cốt lõi (`price`, `accommodates`, `bedrooms`, `beds`, `bathrooms`, `dist_center_km`) | 192 ô thiếu | **`0` (đầy đủ 100%)** |
| Giá trung bình (mean) | `1.893.884` VND | **`1.535.368` VND** |
| Giá trung vị (median) | `1.456.717` VND | **`1.363.079` VND** |
| Khoảng giá (min – max) | `261.060` – `21.563.577` VND | **`216.000` – `4.950.000` VND** |
| Độ lệch phân phối giá (`skewness`) | `4.12` | **`0.97`** |
| Khoảng cách tối đa (`dist_center_km`) | `33.20` km | **`18.17` km** |

**Phân bố theo loại phòng sau làm sạch (`961` dòng):**

| `room_type` | Số lượng | Giá trung bình (VND) | Giá trung vị (VND) | Min – Max (VND) |
|---|---:|---:|---:|---:|
| `Entire home/apt` | 668 | 1.849.421 | 1.796.900 | 373.044 – 4.950.000 |
| `Private room` | 284 | 825.812 | 753.584 | 216.000 – 1.949.837 |
| `Hotel room` | 9 | 775.150 | 593.100 | 315.000 – 1.400.000 |

**Top thuộc tính tương quan mạnh nhất với `log(price)` trên tập sạch:**
- `bedrooms` (`0.644`), `accommodates` (`0.629`), `bathrooms` (`0.598`), `beds` (`0.597`), `has_pool` (`0.368`), `has_gym` (`0.328`), `has_tv` (`0.287`), `has_balcony` (`0.250`), `has_washer` (`0.244`), `dist_center_km` (`-0.159`).

---

## Bước 4: Data Splitting – Chia tập dữ liệu

### Quá trình thực hiện
- Chia tập dữ liệu sạch (`961` dòng) theo tỷ lệ **70% Training Set (~672 dòng) / 15% Validation Set (~144 dòng) / 15% Test Set (~145 dòng)** với `random_state = 42` để đảm bảo tái lập (sẵn sàng mở rộng khi bổ sung thêm dữ liệu trong tương lai).
- Áp dụng **Stratified Split** theo 5 phân vị giá (`pd.qcut(df["price"], q=5)`) ở cả 2 lần tách (`70/30` rồi `50/50`) để phân phối giá giữa Train, Validation và Test đồng đều.
- **Validation Set** dùng để so sánh mô hình và tối ưu siêu tham số; **Test Set** giữ hoàn toàn tách biệt cho đến bước đánh giá cuối cùng (Bước 8) nhằm chống rò rỉ dữ liệu (data leakage).

### Kết quả đạt được
- Đã chia thành công 3 tập không chồng lấn từ `961` dòng:
  - **Training Set (70%):** `672` mẫu (`69,93%`)
  - **Validation Set (15%):** `144` mẫu (`14,98%`)
  - **Test Set (15%):** `145` mẫu (`15,09%`)

---

## Bước 5: Feature Engineering & Preprocessing – Xây dựng & tiền xử lý đặc trưng

### Quá trình thực hiện (kế hoạch)
Đóng gói toàn bộ bước tiền xử lý trong `Pipeline` / `ColumnTransformer` (**fit trên Training Set, transform sang Validation/Test Set**):
- **Biến mục tiêu:** Chuyển đổi `y = log1p(price)` khi huấn luyện để giảm độ lệch và ổn định sai số phần trăm, sau đó biến đổi ngược `expm1(y_pred)` khi tính metric trên đơn vị VND.
- **Loại bỏ cột không dùng trực tiếp làm feature bảng:** `listing_id`, `url`, `price_total` (tránh leakage trực tiếp từ target), `title`, `subtitle`, `description_snippet`, `property_type_and_location`, `amenities` (raw text), và các cột gần như hằng số (`has_wifi`, `has_ac`, `nights`).
- **Tạo đặc trưng mới (Feature Creation):**
  - `has_reviews`: cờ nhị phân (`1` nếu `number_of_reviews > 0`, ngược lại `0`).
  - `amenity_count`: tổng số tiện ích đếm được từ danh sách `amenities`.
  - `guests_per_bedroom`, `beds_per_bedroom`, `bathrooms_per_bedroom` (xử lý an toàn khi `bedrooms = 0` với phòng studio).
  - `log_number_of_reviews = log1p(number_of_reviews)`.
  - Đặc trưng không gian từ `latitude`, `longitude`, `dist_center_km` (và phân cụm vị trí / khoảng cách tới các điểm trung tâm Quận 1, Landmark 81, Sân bay Tân Sơn Nhất nếu cần).
- **Xử lý khuyết & mã hóa (fit trên Train):**
  - `review_scores_rating` (thiếu 208 dòng): điền bằng trung vị của tập Train (kết hợp cờ `has_reviews`).
  - `room_type`, `search_area`: One-Hot Encoding (`handle_unknown='ignore'`).

### Kết quả đạt được
- Ma trận đầu vào sau tiền xử lý (**0 giá trị `NaN`** trên cả 3 tập):
  - `X_train_proc`: **`(672, 35)`**
  - `X_val_proc`: **`(144, 35)`**
  - `X_test_proc`: **`(145, 35)`**
- **Tổng số đặc trưng đầu vào sau One-Hot Encoding:** **35 đặc trưng** (`26` cột số + `3` cột `room_type` + `6` cột `search_area`).

---

## Bước 6: Model Training – Huấn luyện XGBoost (Baseline)

### Quá trình thực hiện
- Ghép `preprocessor` (từ Bước 5) với `XGBRegressor(random_state=42)` (bộ tham số mặc định) thành 1 `Pipeline`.
- Huấn luyện trên Training Set (`X_train`, `y_train_log = log1p(y_train)`).
- Dự đoán và biến đổi ngược `expm1(...)` về đơn vị VND, đánh giá trên cả **Training Set** và **Validation Set** với 4 chỉ số `RMSE`, `MAE`, `MAPE (%)`, $R^2$ để kiểm tra mức độ overfitting và làm mốc Baseline cho Bước 7.

### Kết quả đạt được

| Tập dữ liệu | RMSE (VND) | MAE (VND) | MAPE (%) | $R^2$ |
|---|---:|---:|---:|---:|
| Train (XGBoost Baseline) | `22.846` | `13.732` | `0.91%` | `0.9993` |
| Validation (XGBoost Baseline) | `466.969` | `298.969` | `22.07%` | `0.7009` |

- **Nhận xét:** Mô hình đạt mốc Baseline khá ổn trên Validation ($R^2 = 0.7009$, `MAE ≈ 299k VND`), nhưng bị **overfitting rất nặng** (`Train R² = 0.9993` vs `Val R² = 0.7009`, `RMSE` chênh hơn 20 lần) do tham số mặc định (`max_depth = 6`, `learning_rate = 0.3`) quá phức tạp so với 672 mẫu huấn luyện. Đây là cơ sở trực tiếp để tối ưu chống overfitting ở Bước 7.

---

## Bước 7: Model Optimization – Tối ưu siêu tham số XGBoost trên CV

### Quá trình thực hiện (kế hoạch)
- Sử dụng **RandomizedSearchCV** hoặc **Optuna** trên **5-Fold Cross-Validation** của Training Set (tuyệt đối không chạm vào Test Set).
- Các siêu tham số trọng tâm cần tinh chỉnh cho tập dữ liệu ~769 dòng (ưu tiên chống overfitting):
  - `n_estimators`, `learning_rate` (kết hợp early stopping nếu dùng validation fold).
  - `max_depth` (thường thấp: `3–6`), `min_child_weight`.
  - `subsample`, `colsample_bytree`.
  - `reg_alpha` (L1), `reg_lambda` (L2).
- Kiểm tra chênh lệch giữa điểm Train và Validation CV để đảm bảo mô hình không bị quá khớp (overfitting).

### Kết quả đạt được
- **Best 5-Fold CV RMSE (log-space):** `0.2862`
- **Bộ siêu tham số tối ưu (`RandomizedSearchCV`, `n_iter=60`, `cv=5`):**
  - `n_estimators = 350`, `learning_rate = 0.03`, `max_depth = 4`, `min_child_weight = 5`
  - `subsample = 0.9`, `colsample_bytree = 0.8`, `gamma = 0.02`, `reg_alpha = 0.0`, `reg_lambda = 1.0`

| Mô hình / Tập | RMSE (VND) | MAE (VND) | MAPE (%) | $R^2$ |
|---|---:|---:|---:|---:|
| Train (Baseline) | `22.846` | `13.732` | `0.91%` | `0.9993` |
| Validation (Baseline) | `466.969` | `298.969` | `22.07%` | `0.7009` |
| Train (Tuned) | `253.917` | `171.681` | `12.29%` | `0.9157` |
| **Validation (Tuned)** | **`426.032`** | **`289.598`** | **`21.70%`** | **`0.7510`** |

- **Nhận xét:** Sau khi tối ưu, **Validation RMSE giảm 8,8%** (`466.969` → `426.032` VND), **Validation $R^2$ tăng +0.0501** (`0.7009` → `0.7510`), và tình trạng overfitting cải thiện rất rõ (tỷ lệ `Val RMSE / Train RMSE` giảm từ **20,4 lần** xuống còn **1,68 lần**).

---

## Bước 8: Final Evaluation & Model Saving – Đánh giá cuối & lưu mô hình

### Quá trình thực hiện (kế hoạch)
1. Huấn luyện lại mô hình **XGBoost** với bộ siêu tham số tối ưu trên toàn bộ **Training Set**.
2. **Đánh giá cuối cùng (1 lần duy nhất) trên Test Set** bằng 4 chỉ số bổ trợ nhau:
   - **RMSE (VND):** Đo sai số tổng thể, phạt nặng các dự đoán lệch lớn.
   - **MAE (VND):** Sai số tuyệt đối trung bình (dễ diễn giải trực tiếp ra tiền VND).
   - **MAPE (%):** Sai số phần trăm trung bình (phản ánh độ chính xác tương đối giữa phòng giá rẻ và phòng giá cao).
   - **$R^2$:** Tỷ lệ phương sai giá được mô hình giải thích.
3. **Phân tích lỗi & giải thích mô hình (Interpretability):**
   - Kiểm tra biểu đồ **Actual vs. Predicted**, phân phối phần dư (Residuals) theo `room_type` và khoảng giá.
   - Phân tích **Feature Importance / SHAP** để xác nhận các yếu tố ảnh hưởng mạnh nhất đến giá (quy mô phòng, vị trí, tiện ích hồ bơi/gym, loại phòng…).
4. **Lưu mô hình & artifact:**
   - Lưu trọn gói **Pipeline tiền xử lý + mô hình XGBoost** (`.joblib` / `.json`) cùng metadata (danh sách feature, phiên bản thư viện, kết quả benchmark) để sẵn sàng tích hợp vào `pricing-service`.

### Kết quả đạt được

**Đánh giá cuối cùng trên Test Set (145 mẫu chưa từng tham gia huấn luyện):**

| Tập dữ liệu | RMSE (VND) | MAE (VND) | MAPE (%) | $R^2$ |
|---|---:|---:|---:|---:|
| Train + Val (816 mẫu) | `271.058` | `179.778` | `12.77%` | `0.9031` |
| **Test Set (145 mẫu)** | **`525.389`** | **`315.324`** | **`19.44%`** | **`0.6950`** |

**Top 10 đặc trưng quan trọng nhất (XGBoost Feature Importance):**

| Hạng | Đặc trưng | Importance |
|---:|---|---:|
| 1 | `bedrooms` | `0.2971` |
| 2 | `accommodates` | `0.1640` |
| 3 | `room_type_Entire home/apt` | `0.0992` |
| 4 | `bathrooms` | `0.0833` |
| 5 | `room_type_Private room` | `0.0458` |
| 6 | `has_tv` | `0.0281` |
| 7 | `host_is_superhost` | `0.0276` |
| 8 | `has_balcony` | `0.0202` |
| 9 | `dist_center_km` | `0.0193` |
| 10 | `longitude` | `0.0189` |

**Các artifact đã lưu:**
- Mô hình trọn gói (`Pipeline` tiền xử lý + XGBoost tối ưu): `machine-learning/models/xgb_airbnb_price.joblib`
- Metadata (siêu tham số, metric, top features): `machine-learning/models/metadata.json`
- Biểu đồ đánh giá (Actual vs. Predicted, Residuals, Top 15 Feature Importance): `machine-learning/reports/final_evaluation.png`

**Nhận xét tổng kết:**
- Mô hình đạt **MAPE = 19,44%** (< 20%) và **$R^2 = 0.6950$** trên Test Set (`MAE ≈ 315k VND` so với giá trung bình 1,54 triệu VND/đêm) — mức độ chính xác tốt và thực tế đối với bài toán dự đoán giá Airbnb quy mô ~1.000 mẫu.
- Nhóm yếu tố **quy mô và loại phòng** (`bedrooms`, `accommodates`, `room_type`, `bathrooms`) chiếm gần **69%** tầm quan trọng, tiếp theo là tiện ích (`has_tv`, `has_balcony`), uy tín chủ nhà (`host_is_superhost`) và vị trí (`dist_center_km`, `longitude`) — hoàn toàn phù hợp với thực tế thị trường lưu trú.
- Khi bổ sung thêm dữ liệu trong tương lai (tăng số lượng mẫu ở các quận ngoài Quận 1 và thêm đặc trưng khu vực/tòa nhà), khoảng cách Train–Test sẽ tiếp tục thu hẹp và $R^2$ trên Test Set dự kiến sẽ còn cải thiện thêm.
