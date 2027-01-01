from __future__ import annotations

import os
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException

from app.predictor import PricePredictor
from app.schemas import HealthResponse, PricePredictionRequest, PricePredictionResponse

DEFAULT_MODELS_DIR = Path(__file__).resolve().parent.parent / "models"


def resolve_models_dir() -> Path:
    configured = os.getenv("MODELS_DIR")
    if configured:
        return Path(configured)
    return DEFAULT_MODELS_DIR


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.predictor = PricePredictor(resolve_models_dir())
    yield


app = FastAPI(
    title="Airbnb Price Prediction Service",
    version="2.0.0",
    lifespan=lifespan,
)


def get_predictor() -> PricePredictor:
    predictor = getattr(app.state, "predictor", None)
    if predictor is None:
        raise HTTPException(status_code=503, detail="Price prediction model is not loaded")
    return predictor


@app.get("/health", response_model=HealthResponse)
def health() -> HealthResponse:
    predictor = get_predictor()
    return HealthResponse(
        status="UP",
        modelVersion=predictor.model_version,
        nFeatures=predictor.n_features,
    )


@app.post("/internal/v1/predict", response_model=PricePredictionResponse)
def predict_price(request: PricePredictionRequest) -> PricePredictionResponse:
    predictor = get_predictor()
    return predictor.predict(request)
