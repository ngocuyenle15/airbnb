# CHƯƠNG 4: TÍNH NĂNG THÔNG MINH
Trong hệ thống đặt phòng lưu trú trực tuyến, việc xác định mức giá cho thuê hợp lý đóng vai trò then chốt đối với cả chủ nhà (Host) lẫn khách thuê (Guest). Nếu định giá quá cao, phòng sẽ khó cạnh tranh và giảm tỷ lệ lấp đầy; ngược lại, định giá quá thấp sẽ làm thất thoát doanh thu của chủ nhà. Chương này trình bày chi tiết quá trình xây dựng tính năng thông minh hỗ trợ hai nghiệp vụ cốt lõi: (1) Dự đoán và đề xuất mức giá thuê phòng hợp lý theo đêm tại khu vực TP. Hồ Chí Minh, và (2) Gợi ý mức tăng giá dự kiến khi chủ nhà nâng cấp quy mô hoặc bổ sung tiện ích cho phòng.
## 4.1 Thu thập và xây dựng cơ sở dữ liệu

- **Nguồn dữ liệu:** Thu thập trực tiếp từ nền tảng đặt phòng trực tuyến **Airbnb** (`airbnb.com.vn`) trong phạm vi **TP. Hồ Chí Minh** (Quận 1 và các quận lân cận như Quận 2, Quận 3, Bình Thạnh, Phú Nhuận…).
- **Phương pháp thu thập (Crawl):** Sử dụng kịch bản thu thập dữ liệu tự động bằng Python quét trang kết quả tìm kiếm theo từng khu vực (`search_area`) để lấy danh sách phòng, sau đó truy cập trang chi tiết từng listing để bóc tách thông tin giá, tọa độ, quy mô, tiện ích, đánh giá và lưu trữ dưới dạng tệp CSV (`dataset.csv`).
- **Quy mô dữ liệu thu được:** **961 bản ghi (listing)** không trùng lặp với **34 thuộc tính** (giá từ `216.000` – `4.950.000` VND/đêm, trung bình `1.535.368` VND/đêm, sức chứa trung bình `3,40` khách/phòng), chia thành 5 nhóm đặc trưng:

| Nhóm đặc trưng | Số cột | Các thuộc tính trong `dataset.csv` |
|---|---:|---|
| Định danh & mô tả | 7 | `listing_id`, `url`, `search_area`, `title`, `subtitle`, `property_type_and_location`, `description_snippet` |
| Giá thuê | 3 | `price` *(biến mục tiêu, VND/đêm)*, `price_total`, `nights` |
| Vị trí địa lý | 3 | `latitude`, `longitude`, `dist_center_km` |
| Quy mô & loại phòng | 5 | `room_type`, `accommodates`, `bedrooms`, `beds`, `bathrooms` |
| Tiện ích, đánh giá & chủ nhà | 16 | `amenities`, 12 cờ `has_*` (`has_wifi`, `has_ac`, `has_kitchen`, `has_pool`, `has_parking`, `has_washer`, `has_tv`, `has_workspace`, `has_elevator`, `has_gym`, `has_balcony`, `has_bbq`), `review_scores_rating`, `number_of_reviews`, `host_is_superhost` |


---

## 4.2 Sơ đồ hoạt động của hệ thống thông minh

Kiến trúc hoạt động của hệ thống thông minh được tách thành hai luồng rõ ràng: **Luồng Offline** phụ trách tiền xử lý dữ liệu, huấn luyện, tối ưu và đóng gói mô hình học máy; **Luồng Online** phụ trách tiếp nhận thông số phòng từ chủ nhà để dự đoán giá tức thời và mô phỏng kịch bản nâng cấp tiện ích (Hình 4.2).

![Hình 4.2: Sơ đồ hoạt động của hệ thống định giá và gợi ý nâng cấp thông minh](reports/hinh_4_2_so_do_hoat_dong.png)

*Hình 4.2: Sơ đồ hoạt động của hệ thống định giá và gợi ý nâng cấp thông minh*

Các bước hoạt động chính bao gồm:
- **Bước 1 – Huấn luyện và đóng gói mô hình (Offline):** Dữ liệu từ `dataset.csv` (`961` dòng) được chia phân tầng `70/15/15`, đưa qua Pipeline tiền xử lý tạo `35` đặc trưng đầu vào, huấn luyện và tối ưu siêu tham số bằng XGBoost, đánh giá cuối trên tập Test và lưu trọn gói thành tệp `xgb_airbnb_price.joblib`.
- **Bước 2 – Tiếp nhận và tiền xử lý trực tuyến (Online):** Khi chủ nhà tạo mới hoặc chỉnh sửa phòng, hệ thống thu thập thông số quy mô, tọa độ địa lý (tự động tính khoảng cách tới trung tâm Quận 1 bằng công thức Haversine) và danh sách tiện ích.
- **Bước 3 – Suy luận và trả kết quả gợi ý:** Pipeline đã lưu được nạp vào bộ nhớ để dự đoán giá thuê đề xuất (**Case 1**) kèm khoảng dao động tham khảo (`±19,4%`), đồng thời mô phỏng thay đổi tiện ích/quy mô để tính mức tăng giá dự kiến (**Case 2**).

---

## 4.3 Phát triển hệ thống thông minh

### 4.3.1 Mô hình chính sử dụng

Bài toán dự đoán giá phòng thuộc lớp bài toán học có giám sát – Hồi quy (*Supervised Learning – Regression*) với biến mục tiêu liên tục là `price` (VND/đêm). Mô hình chính được sử dụng trong hệ thống là **XGBoost Regressor (Extreme Gradient Boosting)**.

### 4.3.2 Quy trình tổng quát của hệ thống dự đoán và gợi ý giá

Quy trình vận hành tổng quát được chia thành hai giai đoạn chính:
- **Giai đoạn 1 – Huấn luyện và tối ưu mô hình:** Tập dữ liệu (`961` mẫu) được chia phân tầng theo 5 phân vị giá thành 3 tập: **Training Set** (`70%` – `672` mẫu), **Validation Set** (`15%` – `144` mẫu) và **Test Set** (`15%` – `145` mẫu). Toàn bộ bước tạo đặc trưng, điền khuyết và mã hóa One-Hot được đóng gói trong `Pipeline` (chỉ `fit` trên Training Set để chống rò rỉ dữ liệu). Biến mục tiêu được biến đổi sang `log1p(price)` khi huấn luyện và chuyển ngược bằng `expm1()` khi suy luận. Sau khi huấn luyện mốc Baseline và tối ưu siêu tham số bằng `RandomizedSearchCV` (5-Fold CV), mô hình tối ưu được huấn luyện lại trên toàn bộ Train + Validation (`816` mẫu) và lưu thành tệp `xgb_airbnb_price.joblib`.
- **Giai đoạn 2 – Dự đoán giá và mô phỏng nâng cấp:** Cùng một mô hình đầu vào/đầu ra phục vụ đồng thời hai nghiệp vụ:
  1. **Dự đoán giá phòng:** Nhận vector thông số phòng hiện tại $X$ và trả về mức giá dự đoán $\hat{y}$ kèm khoảng dao động tham khảo.
  2. **Gợi ý giá khi nâng cấp (What-if Simulation):** Giữ nguyên $X$, thay đổi thuộc tính dự kiến nâng cấp (như bổ sung hồ bơi, ban công, TV, tăng sức chứa hoặc số phòng ngủ) thành $X'$, gọi lại mô hình ra $\hat{y}'$ và tính mức tăng giá dự kiến $\Delta = \hat{y}' - \hat{y}$ (chỉ đề xuất các nâng cấp có $\Delta > 0$ rõ rệt).

### 4.3.3 Cơ sở dữ liệu

Cơ sở dữ liệu lưu trữ các thông tin cần thiết để phục vụ hệ thống dự đoán giá và gợi ý nâng cấp phòng:
- **Bảng `Listing`:** Lưu trữ thông tin chi tiết về phòng (loại phòng, tọa độ `latitude`/`longitude`, sức chứa, số phòng ngủ, số giường, số phòng tắm…).
- **Bảng `Amenity` & `ListingAmenity`:** Lưu trữ danh sách tiện ích của từng phòng (hồ bơi, gym, bếp, TV, ban công, máy giặt…).
- **Bảng `ListingPricing` & `CustomPricing`:** Lưu trữ giá niêm yết hiện tại và mức giá điều chỉnh của phòng.
- **Bảng `Rating`:** Lưu trữ điểm đánh giá và số lượt đánh giá của khách hàng cho từng phòng.
- **Tệp `dataset.csv` & `metadata.json`:** Lưu trữ dữ liệu huấn luyện (`961 × 34`) cùng siêu tham số, danh sách đặc trưng và kết quả đánh giá của mô hình.

### 4.3.4 Đánh giá độ hiệu quả của thuật toán

Vì bài toán dự đoán giá phòng là bài toán hồi quy liên tục (đơn vị: VND/đêm), độ hiệu quả của mô hình được đánh giá trên tập kiểm thử độc lập (**Test Set**) bằng 4 chỉ số chuẩn:

- **RMSE (Root Mean Squared Error):** Sai số bình phương trung bình (VND), phạt nặng các dự đoán lệch lớn.
  $$\text{RMSE} = \sqrt{\frac{1}{n}\sum_{i=1}^{n}(y_i - \hat{y}_i)^2}$$
- **MAE (Mean Absolute Error):** Sai số tuyệt đối trung bình (VND), phản ánh trực tiếp mức chênh lệch tiền trung bình mỗi đêm.
  $$\text{MAE} = \frac{1}{n}\sum_{i=1}^{n}|y_i - \hat{y}_i|$$
- **MAPE (Mean Absolute Percentage Error):** Sai số phần trăm trung bình (%), phản ánh độ lệch tương đối trên mọi phân khúc giá (độ chính xác tương đối $= 100\% - \text{MAPE}$).
  $$\text{MAPE} = \frac{100\%}{n}\sum_{i=1}^{n}\left|\frac{y_i - \hat{y}_i}{y_i}\right|$$
- **$R^2$ (Hệ số xác định):** Tỷ lệ phương sai của giá phòng mà mô hình giải thích được.
  $$R^2 = 1 - \frac{\sum_{i=1}^{n}(y_i - \hat{y}_i)^2}{\sum_{i=1}^{n}(y_i - \bar{y})^2}$$

### 4.3.3 Cơ sở dữ liệu

Cơ sở dữ liệu lưu trữ các thông tin cần thiết để phục vụ hệ thống dự đoán giá và gợi ý nâng cấp phòng:
- **Bảng `Listing`:** Lưu trữ thông tin chi tiết về phòng (loại phòng, tọa độ `latitude`/`longitude`, sức chứa, số phòng ngủ, số giường, số phòng tắm…).
- **Bảng `Amenity` & `ListingAmenity`:** Lưu trữ danh sách tiện ích của từng phòng (hồ bơi, gym, bếp, TV, ban công, máy giặt…).
- **Bảng `ListingPricing` & `CustomPricing`:** Lưu trữ giá niêm yết hiện tại và mức giá điều chỉnh của phòng.
- **Bảng `Rating`:** Lưu trữ điểm đánh giá và số lượt đánh giá của khách hàng cho từng phòng.
- **Tệp `dataset.csv` & `metadata.json`:** Lưu trữ dữ liệu huấn luyện (`961 × 34`) cùng siêu tham số, danh sách đặc trưng và kết quả đánh giá của mô hình.

### 4.3.4 Đánh giá độ hiệu quả của thuật toán

Vì bài toán dự đoán giá phòng là bài toán hồi quy liên tục (đơn vị: VND/đêm), độ hiệu quả của mô hình được đánh giá trên tập kiểm thử độc lập (**Test Set**) bằng 4 chỉ số chuẩn:

- **RMSE (Root Mean Squared Error):** Sai số bình phương trung bình (VND), phạt nặng các dự đoán lệch lớn.
  $$\text{RMSE} = \sqrt{\frac{1}{n}\sum_{i=1}^{n}(y_i - \hat{y}_i)^2}$$
- **MAE (Mean Absolute Error):** Sai số tuyệt đối trung bình (VND), phản ánh trực tiếp mức chênh lệch tiền trung bình mỗi đêm.
  $$\text{MAE} = \frac{1}{n}\sum_{i=1}^{n}|y_i - \hat{y}_i|$$
- **MAPE (Mean Absolute Percentage Error):** Sai số phần trăm trung bình (%), phản ánh độ lệch tương đối trên mọi phân khúc giá (độ chính xác tương đối $= 100\% - \text{MAPE}$).
  $$\text{MAPE} = \frac{100\%}{n}\sum_{i=1}^{n}\left|\frac{y_i - \hat{y}_i}{y_i}\right|$$
- **$R^2$ (Hệ số xác định):** Tỷ lệ phương sai của giá phòng mà mô hình giải thích được.
  $$R^2 = 1 - \frac{\sum_{i=1}^{n}(y_i - \hat{y}_i)^2}{\sum_{i=1}^{n}(y_i - \bar{y})^2}$$

### 4.3.5 Áp dụng thuật toán vào hệ thống

#### Các thư viện sử dụng
- **Pandas:** Xử lý, lọc và biến đổi dữ liệu bảng (`DataFrame`, `Series`) từ tệp CSV.
- **NumPy:** Tính toán số học vector hóa và biến đổi logarit (`log1p`, `expm1`) cho biến mục tiêu.
- **Scikit-learn:** Chia tập phân tầng (`train_test_split`), đóng gói tiền xử lý chống rò rỉ dữ liệu (`Pipeline`, `ColumnTransformer`, `SimpleImputer`, `OneHotEncoder`), tìm kiếm siêu tham số (`RandomizedSearchCV`, `KFold`) và tính các độ đo hồi quy.
- **XGBoost:** Thư viện cài đặt thuật toán Gradient Boosting hiệu năng cao (`XGBRegressor`).
- **Joblib:** Lưu trữ và nạp lại trọn gói `Pipeline` tiền xử lý cùng mô hình đã huấn luyện (`.joblib`).
- **Matplotlib:** Trực quan hóa biểu đồ Actual vs. Predicted, phân phối sai số và Feature Importance.

#### Dữ liệu và tiền xử lý dữ liệu
Từ `34` cột của `dataset.csv`, mô hình loại bỏ `11` cột không dùng trực tiếp (`listing_id`, `url`, `price_total` gây rò rỉ trực tiếp, `5` cột văn bản thô, và `3` cột gần như hằng số: `nights`, `has_wifi`, `has_ac`). `22` cột gốc được giữ lại kết hợp cùng `6` đặc trưng tạo mới trong class `AirbnbFeatureEngineer` (`has_reviews`, `amenity_count`, `log_number_of_reviews`, `guests_per_bedroom`, `beds_per_bedroom`, `bathrooms_per_bedroom`). Sau khi điền khuyết trung vị cho `review_scores_rating` (fit trên Train) và One-Hot Encoding cho `room_type` (`3` lớp) và `search_area` (`6` lớp), ma trận đầu vào gồm đúng **35 đặc trưng** (`0` giá trị `NaN` trên cả 3 tập: Train `672×35`, Validation `144×35`, Test `145×35`).

```python
class AirbnbFeatureEngineer(BaseEstimator, TransformerMixin):
    def fit(self, X, y=None):
        return self

    def transform(self, X):
        df_out = X.copy()
        df_out["has_reviews"] = (df_out["number_of_reviews"] > 0).astype(int)
        df_out["amenity_count"] = df_out["amenities"].apply(_count_amenities)
        df_out["log_number_of_reviews"] = np.log1p(df_out["number_of_reviews"])
        denom = df_out["bedrooms"].clip(lower=1)
        df_out["guests_per_bedroom"] = df_out["accommodates"] / denom
        df_out["beds_per_bedroom"] = df_out["beds"] / denom
        df_out["bathrooms_per_bedroom"] = df_out["bathrooms"] / denom
        return df_out[NUMERIC_FEATURES + CATEGORICAL_FEATURES]

preprocessor = Pipeline([
    ("fe", AirbnbFeatureEngineer()),
    ("ct", ColumnTransformer([
        ("num", Pipeline([("imputer", SimpleImputer(strategy="median"))]), NUMERIC_FEATURES),
        ("cat", Pipeline([
            ("imputer", SimpleImputer(strategy="most_frequent")),
            ("ohe", OneHotEncoder(handle_unknown="ignore", sparse_output=False)),
        ]), CATEGORICAL_FEATURES),
    ], remainder="drop")),
])
```
*Hình 4.3.5.1: Đoạn mã xây dựng đặc trưng và Pipeline tiền xử lý dữ liệu*

#### Tìm siêu tham số tối ưu
Mô hình XGBoost mặc định (Baseline) đạt $R^2 = 0.9993$ trên Training Set nhưng chỉ đạt $R^2 = 0.7009$ trên Validation Set (dấu hiệu overfitting rõ rệt). Nhóm áp dụng `RandomizedSearchCV` (`60` tổ hợp ngẫu nhiên, 5-Fold Cross-Validation trên Training Set, toàn bộ `Pipeline` nằm trong CV) để tối ưu các tham số chống quá khớp:

```python
param_distributions = {
    "model__n_estimators": [150, 250, 350, 500, 650],
    "model__learning_rate": [0.02, 0.03, 0.05, 0.08, 0.1],
    "model__max_depth": [2, 3, 4, 5],
    "model__min_child_weight": [3, 5, 8, 12, 16],
    "model__subsample": [0.6, 0.7, 0.8, 0.9],
    "model__colsample_bytree": [0.6, 0.7, 0.8, 0.9],
    "model__reg_alpha": [0.0, 0.05, 0.1, 0.5, 1.0, 2.0],
    "model__reg_lambda": [1.0, 2.0, 5.0, 10.0, 20.0],
    "model__gamma": [0.0, 0.02, 0.05, 0.1, 0.2],
}
search = RandomizedSearchCV(
    estimator=xgb_tune_pipeline, param_distributions=param_distributions,
    n_iter=60, scoring="neg_root_mean_squared_error",
    cv=KFold(n_splits=5, shuffle=True, random_state=42), random_state=42, n_jobs=-1
)
search.fit(X_train, y_train_log)
```
*Hình 4.3.5.2: Đoạn mã tối ưu siêu tham số XGBoost bằng RandomizedSearchCV*

#### Huấn luyện mô hình XGBoost và lưu Pipeline
Sau khi tìm được bộ siêu tham số tối ưu (`n_estimators=350`, `learning_rate=0.03`, `max_depth=4`, `min_child_weight=5`, `subsample=0.9`, `colsample_bytree=0.8`, `gamma=0.02`, `reg_alpha=0.0`, `reg_lambda=1.0`), mô hình cuối cùng được huấn luyện lại trên toàn bộ `816` mẫu (Train + Validation) và lưu xuống đĩa bằng `joblib`:

```python
X_train_full = pd.concat([X_train, X_val], ignore_index=True)
y_train_full_log = np.log1p(pd.concat([y_train, y_val], ignore_index=True))

final_pipeline = Pipeline([
    ("prep", clone(preprocessor)),
    ("model", XGBRegressor(random_state=42, n_jobs=-1, **best_params)),
])
final_pipeline.fit(X_train_full, y_train_full_log)
joblib.dump(final_pipeline, "models/xgb_airbnb_price.joblib")
```
*Hình 4.3.5.3: Đoạn mã huấn luyện mô hình cuối cùng và lưu tệp Pipeline (`.joblib`)*

#### Dự đoán giá và gợi ý nâng cấp cho người dùng
Tệp mô hình `xgb_airbnb_price.joblib` được nạp trong chương trình kiểm thử CLI (`test_model/predict_cli.py`) và sẵn sàng tích hợp vào `pricing-service`. Khi nhận thông số phòng, hệ thống tính khoảng cách Haversine tới trung tâm Quận 1, gọi `Pipeline` suy luận và quy đổi ngược bằng `expm1()` ra VND/đêm:

```python
pipeline = joblib.load("models/xgb_airbnb_price.joblib")

def predict_price(pipeline, sample: dict) -> int:
    df_in = pd.DataFrame([sample])
    pred_log = pipeline.predict(df_in)[0]
    return int(round(float(np.expm1(pred_log))))
```
*Hình 4.3.5.4: Đoạn mã nạp mô hình và dự đoán giá phòng (VND/đêm)*

### 4.3.6 Kết quả thực hiện thử nghiệm

#### 1. So sánh hiệu năng trước và sau tối ưu siêu tham số (Validation Set)
Sau bước tối ưu siêu tham số (`RandomizedSearchCV`), **Validation RMSE giảm 8,8%** (`466.969` → `426.032` VND), **$R^2$ tăng +0.0501** (`0.7009` → `0.7510`), và tỷ lệ quá khớp `Val RMSE / Train RMSE` giảm mạnh từ **20,4 lần** xuống còn **1,68 lần**.

| Mô hình / Tập dữ liệu | RMSE (VND) | MAE (VND) | MAPE (%) | $R^2$ |
|---|---:|---:|---:|---:|
| Train (XGBoost Baseline) | 22.846 | 13.732 | 0.91% | 0.9993 |
| Validation (XGBoost Baseline) | 466.969 | 298.969 | 22.07% | 0.7009 |
| Train (XGBoost Tuned) | 253.917 | 171.681 | 12.29% | 0.9157 |
| **Validation (XGBoost Tuned)** | **426.032** | **289.598** | **21.70%** | **0.7510** |

#### 2. Kết quả đánh giá cuối cùng trên Test Set (`145` mẫu chưa từng huấn luyện)

| Tập dữ liệu | RMSE (VND) | MAE (VND) | MAPE (%) | $R^2$ |
|---|---:|---:|---:|---:|
| Train + Validation (816 mẫu) | 271.058 | 179.778 | 12.77% | 0.9031 |
| **Test Set (145 mẫu)** | **525.389** | **315.324** | **19.44%** | **0.6950** |

#### 3. Kiểm thử đối chiếu thực tế trên 3 phòng thuộc tập Test (`predict_cli.py --demo`)

| Phân khúc / Listing ID | Tên phòng | Giá thực tế (VND) | Giá dự đoán (VND) | Chênh lệch |
|---|---|---:|---:|---:|
| Phòng riêng (`27891482`) | Staycious 4B · Loft · Gần Chợ Bến Thành | 466.305 | 536.319 | +70.014 (15,01%) |
| Căn hộ 2PN (`1214081694169481025`) | Homestay 2 phòng ngủ cho 6 khách \| R2 | 1.535.662 | 1.790.277 | +254.615 (16,58%) |
| Căn hộ 3PN (`1629605724406423612`) | Nhà hát Lớn 3Br 126m2 Luxury 5* by ChiHome | 4.500.000 | 3.836.248 | -663.752 (14,75%) |

#### 4. Phân tích đặc trưng quan trọng và biểu đồ đánh giá
Nhóm yếu tố quy mô và loại hình phòng (`bedrooms`, `accommodates`, `room_type`, `bathrooms`) chiếm gần **69%** tổng mức độ ảnh hưởng đến giá thuê, tiếp theo là tiện ích nổi bật (`has_tv`, `has_balcony`), uy tín chủ nhà (`host_is_superhost`) và vị trí (`dist_center_km`, `longitude`).

| Hạng | Đặc trưng | Importance | Hạng | Đặc trưng | Importance |
|---:|---|---:|---:|---|---:|
| 1 | `bedrooms` | 0.2971 | 6 | `has_tv` | 0.0281 |
| 2 | `accommodates` | 0.1640 | 7 | `host_is_superhost` | 0.0276 |
| 3 | `room_type_Entire home/apt` | 0.0992 | 8 | `has_balcony` | 0.0202 |
| 4 | `bathrooms` | 0.0833 | 9 | `dist_center_km` | 0.0193 |
| 5 | `room_type_Private room` | 0.0458 | 10 | `longitude` | 0.0189 |

![Hình 4.3.6: Biểu đồ Actual vs. Predicted, phân phối sai số và Top 15 đặc trưng quan trọng nhất trên Test Set](reports/final_evaluation.png)

*Hình 4.3.6: Biểu đồ Actual vs. Predicted, phân phối sai số (Residuals) và Top 15 đặc trưng quan trọng nhất trên Test Set*

- **Đánh giá chung:** Trên tập Test độc lập, mô hình đạt sai số phần trăm trung bình **`MAPE = 19,44%`** (độ chính xác tương đối khoảng **`80,56%`**), **`MAE = 315.324` VND/đêm** và **$R^2 = 0.6950$**. Sai số còn tồn tại chủ yếu do các yếu tố định tính chưa có trong dữ liệu dạng bảng (diện tích `m²`, thương hiệu tòa nhà, thẩm mỹ nội thất qua ảnh) và quy mô tập huấn luyện còn khiêm tốn (`816` mẫu). Dù vậy, kết quả đã đáp ứng tốt vai trò công cụ tham khảo giá và mô phỏng nâng cấp cho chủ nhà.

### 4.3.7 Hướng phát triển hệ thống thông minh

- **Thu thập thêm dữ liệu để huấn luyện:** Mở rộng quy mô tập dữ liệu phủ đều các quận/huyện tại TP.HCM và đa dạng phân khúc giá để cải thiện khả năng tổng quát hóa và giảm sai số dự đoán của mô hình.
- **Tối ưu các siêu tham số:** Tiếp tục nghiên cứu và tinh chỉnh sâu hơn bộ siêu tham số của XGBoost khi bổ sung thêm dữ liệu mới nhằm nâng cao độ chính xác và kiểm soát overfitting hiệu quả hơn.
- **Tích hợp thực tế:** Hiện tại hệ thống mới dừng ở giai đoạn ban đầu là thu thập dữ liệu và huấn luyện mô hình; bước tiếp theo sẽ đóng gói mô hình thành một **backend service riêng** (cung cấp API dự đoán), tích hợp trực tiếp vào các luồng nghiệp vụ của hệ thống (đoán giá phòng và gợi ý giá khi nâng cấp tiện ích/phòng), đồng thời thiết kế **pipeline hoàn chỉnh** khép kín từ thu thập dữ liệu, tiền xử lý, huấn luyện lại đến triển khai.
