"""Huấn luyện và đóng gói mô hình XGBoost dự đoán giá phòng Airbnb TP.HCM (v2).

Thay đổi chuẩn hóa để khớp 100% với backend `listing-service`:
- Chỉ giữ 2 loại phòng: `Entire home/apt` (ENTIRE_PLACE) và `Private room` (PRIVATE_ROOM).
- Thay `amenity_count` thô bằng `core_amenity_count` = tổng 10 cờ tiện ích chuẩn (`has_*`).
- Xuất artifact không phụ thuộc pickle (`xgb_model.json` + `preprocessing_config.json` + `metadata.json`),
  giúp `price-prediction-service` chạy độc lập hoàn toàn với phiên bản Python / scikit-learn.
"""

from __future__ import annotations

import json
import math
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
import pandas as pd
import xgboost as xgb
from sklearn.base import BaseEstimator, TransformerMixin, clone
from sklearn.compose import ColumnTransformer
from sklearn.impute import SimpleImputer
from sklearn.metrics import mean_absolute_error, mean_squared_error, r2_score
from sklearn.model_selection import KFold, RandomizedSearchCV, train_test_split
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import OneHotEncoder
from xgboost import XGBRegressor

MODEL_VERSION = "2.0.0"
CENTER_LAT = 10.7769
CENTER_LON = 106.7009

ALLOWED_ROOM_TYPES = ["Entire home/apt", "Private room"]
CORE_AMENITY_FLAGS = [
    "has_kitchen",
    "has_pool",
    "has_parking",
    "has_washer",
    "has_tv",
    "has_workspace",
    "has_elevator",
    "has_gym",
    "has_balcony",
    "has_bbq",
]

NUMERIC_FEATURES = [
    "latitude",
    "longitude",
    "dist_center_km",
    "accommodates",
    "bedrooms",
    "beds",
    "bathrooms",
    "review_scores_rating",
    "number_of_reviews",
    "host_is_superhost",
    *CORE_AMENITY_FLAGS,
    "has_reviews",
    "core_amenity_count",
    "log_number_of_reviews",
    "guests_per_bedroom",
    "beds_per_bedroom",
    "bathrooms_per_bedroom",
]
CATEGORICAL_FEATURES = ["room_type", "search_area"]


class AirbnbFeatureEngineer(BaseEstimator, TransformerMixin):
    """Tạo các đặc trưng dẫn xuất nhất quán 100% giữa tập train và backend."""

    def fit(self, X, y=None):
        return self

    def transform(self, X):
        df_out = X.copy()
        df_out["has_reviews"] = (df_out["number_of_reviews"] > 0).astype(int)
        df_out["core_amenity_count"] = df_out[CORE_AMENITY_FLAGS].sum(axis=1).astype(int)
        df_out["log_number_of_reviews"] = np.log1p(df_out["number_of_reviews"])

        denom = df_out["bedrooms"].clip(lower=1)
        df_out["guests_per_bedroom"] = df_out["accommodates"] / denom
        df_out["beds_per_bedroom"] = df_out["beds"] / denom
        df_out["bathrooms_per_bedroom"] = df_out["bathrooms"] / denom

        return df_out[NUMERIC_FEATURES + CATEGORICAL_FEATURES]


def compute_metrics(y_true: np.ndarray, y_pred: np.ndarray) -> dict:
    rmse = float(math.sqrt(mean_squared_error(y_true, y_pred)))
    mae = float(mean_absolute_error(y_true, y_pred))
    mape = float(np.mean(np.abs((y_true - y_pred) / y_true)) * 100.0)
    r2 = float(r2_score(y_true, y_pred))
    return {
        "RMSE (VND)": int(round(rmse)),
        "MAE (VND)": int(round(mae)),
        "MAPE (%)": round(mape, 2),
        "R2": round(r2, 4),
    }


def build_feature_vector_from_config(row: dict, config: dict) -> np.ndarray:
    """Tái tạo đúng vector đầu vào bằng NumPy thuần (giống hệt price-prediction-service)."""
    medians = config["numeric_medians"]
    num_features = config["numeric_features"]
    cat_categories = config["categorical_categories"]

    number_of_reviews = float(row["number_of_reviews"])
    bedrooms = float(row["bedrooms"])
    denom = max(1.0, bedrooms)

    core_amenity_count = sum(int(row[flag]) for flag in config["core_amenity_flags"])

    derived = {
        **row,
        "has_reviews": 1.0 if number_of_reviews > 0 else 0.0,
        "core_amenity_count": float(core_amenity_count),
        "log_number_of_reviews": math.log1p(max(0.0, number_of_reviews)),
        "guests_per_bedroom": float(row["accommodates"]) / denom,
        "beds_per_bedroom": float(row["beds"]) / denom,
        "bathrooms_per_bedroom": float(row["bathrooms"]) / denom,
    }

    values: list[float] = []
    for col in num_features:
        raw_val = derived.get(col)
        if raw_val is None or (isinstance(raw_val, float) and math.isnan(raw_val)):
            values.append(float(medians[col]))
        else:
            values.append(float(raw_val))

    for cat_col, categories in cat_categories.items():
        val = row.get(cat_col)
        for cat in categories:
            values.append(1.0 if val == cat else 0.0)

    return np.asarray([values], dtype=np.float32)


def main():
    base_dir = Path(__file__).resolve().parent
    data_path = base_dir / "data" / "dataset.csv"
    models_dir = base_dir / "models"
    models_dir.mkdir(parents=True, exist_ok=True)

    df = pd.read_csv(data_path)
    df = df[df["room_type"].isin(ALLOWED_ROOM_TYPES)].reset_index(drop=True)
    print(f"Loaded dataset: {len(df)} rows (room_types={df['room_type'].value_counts().to_dict()})")

    # Stratified split 70 / 15 / 15 theo 5 phân vị giá
    price_bins = pd.qcut(df["price"], q=5, labels=False)
    train_df, temp_df = train_test_split(
        df, test_size=0.30, random_state=42, stratify=price_bins
    )
    temp_bins = pd.qcut(temp_df["price"], q=5, labels=False)
    val_df, test_df = train_test_split(
        temp_df, test_size=0.50, random_state=42, stratify=temp_bins
    )

    X_train = train_df.drop(columns=["price"]).reset_index(drop=True)
    y_train = train_df["price"].reset_index(drop=True)
    X_val = val_df.drop(columns=["price"]).reset_index(drop=True)
    y_val = val_df["price"].reset_index(drop=True)
    X_test = test_df.drop(columns=["price"]).reset_index(drop=True)
    y_test = test_df["price"].reset_index(drop=True)

    preprocessor = Pipeline(
        [
            ("fe", AirbnbFeatureEngineer()),
            (
                "ct",
                ColumnTransformer(
                    [
                        (
                            "num",
                            Pipeline([("imputer", SimpleImputer(strategy="median"))]),
                            NUMERIC_FEATURES,
                        ),
                        (
                            "cat",
                            Pipeline(
                                [
                                    ("imputer", SimpleImputer(strategy="most_frequent")),
                                    (
                                        "ohe",
                                        OneHotEncoder(
                                            handle_unknown="ignore", sparse_output=False
                                        ),
                                    ),
                                ]
                            ),
                            CATEGORICAL_FEATURES,
                        ),
                    ],
                    remainder="drop",
                ),
            ),
        ]
    )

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

    tune_pipeline = Pipeline(
        [
            ("prep", clone(preprocessor)),
            ("model", XGBRegressor(random_state=42, n_jobs=-1)),
        ]
    )

    search = RandomizedSearchCV(
        estimator=tune_pipeline,
        param_distributions=param_distributions,
        n_iter=60,
        scoring="neg_root_mean_squared_error",
        cv=KFold(n_splits=5, shuffle=True, random_state=42),
        random_state=42,
        n_jobs=-1,
    )
    search.fit(X_train, np.log1p(y_train))

    best_params = {k.replace("model__", ""): v for k, v in search.best_params_.items()}
    val_preds = np.expm1(search.best_estimator_.predict(X_val))
    val_metrics = compute_metrics(y_val.to_numpy(), val_preds)
    print(f"Best CV RMSE (log): {-search.best_score_:.4f}")
    print(f"Validation metrics: {val_metrics}")

    # Huấn luyện mô hình cuối trên toàn bộ Train + Val
    X_train_full = pd.concat([X_train, X_val], ignore_index=True)
    y_train_full = pd.concat([y_train, y_val], ignore_index=True)

    final_pipeline = Pipeline(
        [
            ("prep", clone(preprocessor)),
            ("model", XGBRegressor(random_state=42, n_jobs=-1, **best_params)),
        ]
    )
    final_pipeline.fit(X_train_full, np.log1p(y_train_full))

    train_val_preds = np.expm1(final_pipeline.predict(X_train_full))
    test_preds = np.expm1(final_pipeline.predict(X_test))

    train_val_metrics = compute_metrics(y_train_full.to_numpy(), train_val_preds)
    test_metrics = compute_metrics(y_test.to_numpy(), test_preds)
    print(f"Train+Val metrics ({len(X_train_full)} rows): {train_val_metrics}")
    print(f"Test metrics      ({len(X_test)} rows): {test_metrics}")

    # Trích xuất thông số tiền xử lý & lưu native XGBoost JSON
    fitted_ct = final_pipeline.named_steps["prep"].named_steps["ct"]
    fitted_num_imputer = fitted_ct.named_transformers_["num"].named_steps["imputer"]
    fitted_ohe = fitted_ct.named_transformers_["cat"].named_steps["ohe"]
    fitted_model: XGBRegressor = final_pipeline.named_steps["model"]

    numeric_medians = {
        col: float(val) for col, val in zip(NUMERIC_FEATURES, fitted_num_imputer.statistics_)
    }
    categorical_categories = {
        col: [str(c) for c in cats]
        for col, cats in zip(CATEGORICAL_FEATURES, fitted_ohe.categories_)
    }
    ohe_feature_names = list(fitted_ohe.get_feature_names_out(CATEGORICAL_FEATURES))
    all_feature_names = NUMERIC_FEATURES + ohe_feature_names

    xgb_model_path = models_dir / "xgb_model.json"
    fitted_model.save_model(xgb_model_path)

    preprocessing_config = {
        "model_version": MODEL_VERSION,
        "target_transform": "log1p / expm1",
        "currency": "VND",
        "center_lat": CENTER_LAT,
        "center_lon": CENTER_LON,
        "mape_percent": test_metrics["MAPE (%)"],
        "allowed_room_types": ALLOWED_ROOM_TYPES,
        "core_amenity_flags": CORE_AMENITY_FLAGS,
        "numeric_features": NUMERIC_FEATURES,
        "categorical_features": CATEGORICAL_FEATURES,
        "numeric_medians": numeric_medians,
        "categorical_categories": categorical_categories,
        "feature_names_after_ohe": all_feature_names,
    }
    config_path = models_dir / "preprocessing_config.json"
    config_path.write_text(
        json.dumps(preprocessing_config, indent=2, ensure_ascii=False), encoding="utf-8"
    )

    # Xác minh độ khớp 100% giữa Pipeline sklearn và native XGBoost JSON + NumPy thuần
    booster = xgb.Booster()
    booster.load_model(xgb_model_path)
    max_abs_diff = 0
    for idx in range(len(X_test)):
        row_dict = X_test.iloc[idx].to_dict()
        vec = build_feature_vector_from_config(row_dict, preprocessing_config)
        pred_native = int(round(float(np.expm1(booster.predict(xgb.DMatrix(vec))[0]))))
        pred_pipe = int(round(float(test_preds[idx])))
        max_abs_diff = max(max_abs_diff, abs(pred_native - pred_pipe))

    print(f"Verification (native JSON vs sklearn Pipeline) max abs diff on Test Set: {max_abs_diff} VND")
    if max_abs_diff > 1:
        raise RuntimeError(f"Exported native model diverges from sklearn pipeline by {max_abs_diff} VND!")

    importances = fitted_model.feature_importances_
    top_10 = [
        {"feature": name, "importance": round(float(imp), 4)}
        for name, imp in sorted(zip(all_feature_names, importances), key=lambda x: -x[1])[:10]
    ]

    metadata = {
        "model_version": MODEL_VERSION,
        "trained_at": datetime.now(timezone.utc).isoformat(),
        "model_type": "XGBRegressor",
        "artifact_format": "xgboost_json + preprocessing_config.json",
        "target_transform": "log1p / expm1",
        "dataset": "data/dataset.csv",
        "allowed_room_types": ALLOWED_ROOM_TYPES,
        "train_val_size": len(X_train_full),
        "test_size": len(X_test),
        "n_features_after_ohe": len(all_feature_names),
        "best_params": best_params,
        "val_metrics": val_metrics,
        "train_val_metrics": train_val_metrics,
        "test_metrics": test_metrics,
        "top_10_features": top_10,
    }
    meta_path = models_dir / "metadata.json"
    meta_path.write_text(json.dumps(metadata, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"Saved artifacts to {models_dir}: xgb_model.json, preprocessing_config.json, metadata.json")


if __name__ == "__main__":
    main()
