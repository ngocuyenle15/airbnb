"""CLI dự đoán giá phòng Airbnb TP. Hồ Chí Minh từ mô hình XGBoost v2 (native JSON).

Cách chạy (từ thư mục machine-learning/test_model hoặc machine-learning):
  - Chế độ nhập tương tác: python predict_cli.py
  - Chế độ test nhanh mẫu:  python predict_cli.py --demo
  - Truyền tham số trực tiếp:
      python predict_cli.py --room-type "Entire home/apt" --bedrooms 2 --beds 2 --bathrooms 2 --accommodates 4 --pool --gym
"""

from __future__ import annotations

import argparse
import json
import math
from pathlib import Path

import numpy as np
import pandas as pd
import xgboost as xgb
from sklearn.model_selection import train_test_split

ROOM_TYPES = ["Entire home/apt", "Private room"]
SEARCH_AREAS = [
    ("District-1--Ho-Chi-Minh-City--Vietnam", 10.7769, 106.7009),
    ("District-3--Ho-Chi-Minh-City--Vietnam", 10.7844, 106.6844),
    ("Binh-Thanh-District--Ho-Chi-Minh-City--Vietnam", 10.8038, 106.7091),
    ("Phu-Nhuan-District--Ho-Chi-Minh-City--Vietnam", 10.7992, 106.6803),
    ("District-2--Ho-Chi-Minh-City--Vietnam", 10.7872, 106.7498),
    ("Ho-Chi-Minh-City--Vietnam", 10.7769, 106.7009),
]
CENTER_LAT, CENTER_LON = 10.7769, 106.7009


def haversine_km(lat1: float, lon1: float, lat2: float = CENTER_LAT, lon2: float = CENTER_LON) -> float:
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return round(2 * r * math.asin(math.sqrt(a)), 4)


def load_model_and_config():
    base_dir = Path(__file__).resolve().parent.parent  # machine-learning/
    model_path = base_dir / "models" / "xgb_model.json"
    config_path = base_dir / "models" / "preprocessing_config.json"
    meta_path = base_dir / "models" / "metadata.json"

    if not model_path.exists() or not config_path.exists():
        raise FileNotFoundError(
            f"Không tìm thấy artifact v2 tại {base_dir / 'models'}. Hãy chạy `python train_model.py` trước."
        )

    booster = xgb.Booster()
    booster.load_model(model_path)
    config = json.loads(config_path.read_text(encoding="utf-8"))
    meta = json.loads(meta_path.read_text(encoding="utf-8")) if meta_path.exists() else {}
    return booster, config, meta


def predict_price(booster: xgb.Booster, config: dict, sample: dict) -> int:
    medians = config["numeric_medians"]
    num_features = config["numeric_features"]
    cat_categories = config["categorical_categories"]

    number_of_reviews = float(sample["number_of_reviews"])
    bedrooms = float(sample["bedrooms"])
    denom = max(1.0, bedrooms)
    core_amenity_count = sum(int(sample[flag]) for flag in config["core_amenity_flags"])

    derived = {
        **sample,
        "has_reviews": 1.0 if number_of_reviews > 0 else 0.0,
        "core_amenity_count": float(core_amenity_count),
        "log_number_of_reviews": math.log1p(max(0.0, number_of_reviews)),
        "guests_per_bedroom": float(sample["accommodates"]) / denom,
        "beds_per_bedroom": float(sample["beds"]) / denom,
        "bathrooms_per_bedroom": float(sample["bathrooms"]) / denom,
    }

    values = []
    for col in num_features:
        raw_val = derived.get(col)
        if raw_val is None or (isinstance(raw_val, float) and math.isnan(raw_val)):
            values.append(float(medians[col]))
        else:
            values.append(float(raw_val))

    for cat_col, categories in cat_categories.items():
        val = sample.get(cat_col)
        for cat in categories:
            values.append(1.0 if val == cat else 0.0)

    vec = np.asarray([values], dtype=np.float32)
    pred_log = float(booster.predict(xgb.DMatrix(vec))[0])
    return int(round(math.expm1(pred_log)))


def print_prediction(pred_vnd: int, meta: dict):
    mape = meta.get("test_metrics", {}).get("MAPE (%)", 20.0)
    low = int(round(pred_vnd * (1 - mape / 100)))
    high = int(round(pred_vnd * (1 + mape / 100)))

    print("\n" + "=" * 56)
    print(f"  GIÁ DỰ ĐOÁN : {pred_vnd:>12,} VND / đêm")
    print(f"  Khoảng ±{mape:.1f}%: {low:>12,} – {high:,} VND / đêm")
    print("=" * 56 + "\n")


def run_demo(booster: xgb.Booster, config: dict, meta: dict):
    base_dir = Path(__file__).resolve().parent.parent
    df = pd.read_csv(base_dir / "data" / "dataset.csv")
    df = df[df["room_type"].isin(ROOM_TYPES)].reset_index(drop=True)

    price_bins = pd.qcut(df["price"], q=5, labels=False)
    _, temp_df = train_test_split(df, test_size=0.30, random_state=42, stratify=price_bins)
    temp_bins = pd.qcut(temp_df["price"], q=5, labels=False)
    _, test_df = train_test_split(temp_df, test_size=0.50, random_state=42, stratify=temp_bins)
    test_df = test_df.reset_index(drop=True)

    selected = [
        ("Phòng riêng (Private room)", test_df[test_df["room_type"] == "Private room"].iloc[0]),
        (
            "Căn hộ 2 phòng ngủ (Entire home/apt)",
            test_df[(test_df["room_type"] == "Entire home/apt") & (test_df["bedrooms"] == 2)].iloc[0],
        ),
        (
            "Căn hộ >= 3 phòng ngủ (Entire home/apt)",
            test_df[(test_df["room_type"] == "Entire home/apt") & (test_df["bedrooms"] >= 3)].iloc[0],
        ),
    ]

    print(f"\n--- TEST 3 PHÒNG THẬT TỪ TẬP TEST ({len(test_df)} mẫu chưa từng train) ---")
    for label, row in selected:
        actual = int(row["price"])
        sample = row.drop(labels=["price"]).to_dict()
        pred_vnd = predict_price(booster, config, sample)
        diff = pred_vnd - actual
        err_pct = abs(diff) / actual * 100

        print(f"\n[{label}] ID: {row['listing_id']}")
        print(f"  Tên phòng  : {row['subtitle']}")
        print("=" * 56)
        print(f"  GIÁ THỰC TẾ : {actual:>12,} VND / đêm")
        print(f"  GIÁ DỰ ĐOÁN : {pred_vnd:>12,} VND / đêm")
        print(f"  CHÊNH LỆCH  : {diff:>+12,} VND ({err_pct:.2f}%)")
        print("=" * 56)


def parse_args():
    parser = argparse.ArgumentParser(description="CLI dự đoán giá phòng Airbnb TP.HCM (XGBoost v2)")
    parser.add_argument("--demo", action="store_true", help="Chạy thử 3 phòng mẫu")
    parser.add_argument("--room-type", choices=ROOM_TYPES, help="Loại phòng")
    parser.add_argument("--search-area", default="District-1--Ho-Chi-Minh-City--Vietnam")
    parser.add_argument("--accommodates", type=int, default=2)
    parser.add_argument("--bedrooms", type=int, default=1)
    parser.add_argument("--beds", type=int, default=1)
    parser.add_argument("--bathrooms", type=float, default=1.0)
    parser.add_argument("--lat", type=float, default=CENTER_LAT)
    parser.add_argument("--lon", type=float, default=CENTER_LON)
    parser.add_argument("--reviews", type=int, default=15)
    parser.add_argument("--rating", type=float, default=4.85)
    parser.add_argument("--superhost", action="store_true")
    parser.add_argument("--pool", action="store_true")
    parser.add_argument("--gym", action="store_true")
    parser.add_argument("--balcony", action="store_true")
    parser.add_argument("--bbq", action="store_true")
    return parser.parse_args()


def main():
    args = parse_args()
    booster, config, meta = load_model_and_config()

    if args.demo:
        run_demo(booster, config, meta)
    else:
        room_type = args.room_type or "Entire home/apt"
        sample = {
            "latitude": args.lat,
            "longitude": args.lon,
            "dist_center_km": haversine_km(args.lat, args.lon),
            "accommodates": args.accommodates,
            "bedrooms": args.bedrooms,
            "beds": args.beds,
            "bathrooms": args.bathrooms,
            "review_scores_rating": args.rating if args.reviews > 0 else np.nan,
            "number_of_reviews": args.reviews,
            "host_is_superhost": int(args.superhost),
            "room_type": room_type,
            "search_area": args.search_area,
            "has_kitchen": 1,
            "has_pool": int(args.pool),
            "has_parking": 1,
            "has_washer": 1,
            "has_tv": 1,
            "has_workspace": 1,
            "has_elevator": 1,
            "has_gym": int(args.gym),
            "has_balcony": int(args.balcony),
            "has_bbq": int(args.bbq),
        }
        pred_vnd = predict_price(booster, config, sample)
        print_prediction(pred_vnd, meta)


if __name__ == "__main__":
    main()
