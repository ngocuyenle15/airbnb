from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np
import xgboost as xgb

from app.schemas import PricePredictionRequest, PricePredictionResponse


def haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    earth_radius_km = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return round(2 * earth_radius_km * math.asin(math.sqrt(a)), 4)


def round_to_nearest_10k(amount_vnd: int) -> int:
    if amount_vnd <= 0:
        return 10_000
    return max(10_000, int(round(amount_vnd / 10_000.0) * 10_000))


class PricePredictor:
    """Nạp native XGBoost JSON + preprocessing_config.json và chạy suy luận không cần pickle."""

    def __init__(self, models_dir: Path):
        model_path = models_dir / "xgb_model.json"
        config_path = models_dir / "preprocessing_config.json"

        if not model_path.exists():
            raise FileNotFoundError(f"Model file not found: {model_path}")
        if not config_path.exists():
            raise FileNotFoundError(f"Preprocessing config not found: {config_path}")

        self.config: dict = json.loads(config_path.read_text(encoding="utf-8"))
        self.booster = xgb.Booster()
        self.booster.load_model(model_path)

        self.model_version: str = str(self.config.get("model_version", "unknown"))
        self.currency: str = str(self.config.get("currency", "VND"))
        self.center_lat: float = float(self.config["center_lat"])
        self.center_lon: float = float(self.config["center_lon"])
        self.mape_percent: float = float(self.config.get("mape_percent", 19.5))
        self.numeric_features: list[str] = list(self.config["numeric_features"])
        self.numeric_medians: dict[str, float] = {
            k: float(v) for k, v in self.config["numeric_medians"].items()
        }
        self.categorical_categories: dict[str, list[str]] = {
            k: list(v) for k, v in self.config["categorical_categories"].items()
        }
        self.n_features: int = len(self.config["feature_names_after_ohe"])

    def build_feature_vector(self, req: PricePredictionRequest) -> tuple[np.ndarray, float]:
        dist_center_km = haversine_km(
            req.latitude, req.longitude, self.center_lat, self.center_lon
        )

        # Chỉ dùng reviewScoresRating khi thực sự có review; ngược lại để None để impute median
        rating = req.reviewScoresRating if req.numberOfReviews > 0 else None
        has_reviews = 1.0 if req.numberOfReviews > 0 else 0.0
        log_reviews = math.log1p(req.numberOfReviews)

        flags = {
            "has_kitchen": 1.0 if req.hasKitchen else 0.0,
            "has_pool": 1.0 if req.hasPool else 0.0,
            "has_parking": 1.0 if req.hasParking else 0.0,
            "has_washer": 1.0 if req.hasWasher else 0.0,
            "has_tv": 1.0 if req.hasTv else 0.0,
            "has_workspace": 1.0 if req.hasWorkspace else 0.0,
            "has_elevator": 1.0 if req.hasElevator else 0.0,
            "has_gym": 1.0 if req.hasGym else 0.0,
            "has_balcony": 1.0 if req.hasBalcony else 0.0,
            "has_bbq": 1.0 if req.hasBbq else 0.0,
        }
        core_amenity_count = sum(flags.values())

        denom = max(1.0, float(req.bedrooms))
        numeric_map: dict[str, float | None] = {
            "latitude": float(req.latitude),
            "longitude": float(req.longitude),
            "dist_center_km": dist_center_km,
            "accommodates": float(req.accommodates),
            "bedrooms": float(req.bedrooms),
            "beds": float(req.beds),
            "bathrooms": float(req.bathrooms),
            "review_scores_rating": float(rating) if rating is not None else None,
            "number_of_reviews": float(req.numberOfReviews),
            "host_is_superhost": 1.0 if req.hostIsSuperhost else 0.0,
            **flags,
            "has_reviews": has_reviews,
            "core_amenity_count": core_amenity_count,
            "log_number_of_reviews": log_reviews,
            "guests_per_bedroom": float(req.accommodates) / denom,
            "beds_per_bedroom": float(req.beds) / denom,
            "bathrooms_per_bedroom": float(req.bathrooms) / denom,
        }

        values: list[float] = []
        for col in self.numeric_features:
            raw_val = numeric_map.get(col)
            if raw_val is None or (isinstance(raw_val, float) and math.isnan(raw_val)):
                values.append(self.numeric_medians[col])
            else:
                values.append(float(raw_val))

        cat_values = {
            "room_type": req.roomType,
            "search_area": req.searchArea,
        }
        for cat_col, categories in self.categorical_categories.items():
            val = cat_values.get(cat_col)
            for cat in categories:
                values.append(1.0 if val == cat else 0.0)

        return np.asarray([values], dtype=np.float32), dist_center_km

    def predict(self, req: PricePredictionRequest) -> PricePredictionResponse:
        vector, dist_center_km = self.build_feature_vector(req)
        dmatrix = xgb.DMatrix(vector)
        pred_log = float(self.booster.predict(dmatrix)[0])
        predicted_price = max(10_000, int(round(math.expm1(pred_log))))
        suggested_price = round_to_nearest_10k(predicted_price)

        margin_ratio = self.mape_percent / 100.0
        min_price = round_to_nearest_10k(int(round(predicted_price * (1.0 - margin_ratio))))
        max_price = round_to_nearest_10k(int(round(predicted_price * (1.0 + margin_ratio))))

        return PricePredictionResponse(
            predictedPrice=predicted_price,
            suggestedPrice=suggested_price,
            minPrice=min_price,
            maxPrice=max(max_price, suggested_price),
            currency=self.currency,
            mapePercent=self.mape_percent,
            modelVersion=self.model_version,
            distCenterKm=dist_center_km,
            resolvedSearchArea=req.searchArea,
        )
