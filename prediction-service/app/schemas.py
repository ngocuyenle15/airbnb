from __future__ import annotations

from typing import Literal
from pydantic import BaseModel, Field

RoomTypeValue = Literal["Entire home/apt", "Private room"]
SearchAreaValue = Literal[
    "District-1--Ho-Chi-Minh-City--Vietnam",
    "District-3--Ho-Chi-Minh-City--Vietnam",
    "Binh-Thanh-District--Ho-Chi-Minh-City--Vietnam",
    "Phu-Nhuan-District--Ho-Chi-Minh-City--Vietnam",
    "District-2--Ho-Chi-Minh-City--Vietnam",
    "Ho-Chi-Minh-City--Vietnam",
]


class PricePredictionRequest(BaseModel):
    roomType: RoomTypeValue = Field(..., description="Normalized room type matching model categories")
    searchArea: SearchAreaValue = Field(
        default="Ho-Chi-Minh-City--Vietnam",
        description="Resolved HCMC search area slug",
    )
    latitude: float = Field(..., ge=-90.0, le=90.0)
    longitude: float = Field(..., ge=-180.0, le=180.0)
    accommodates: int = Field(..., ge=1, le=50)
    bedrooms: int = Field(..., ge=0, le=50)
    beds: int = Field(..., ge=1, le=50)
    bathrooms: float = Field(..., ge=0.5, le=50.0)

    reviewScoresRating: float | None = Field(default=None, ge=1.0, le=5.0)
    numberOfReviews: int = Field(default=0, ge=0)
    hostIsSuperhost: bool = Field(default=False)

    hasKitchen: bool = Field(default=False)
    hasPool: bool = Field(default=False)
    hasParking: bool = Field(default=False)
    hasWasher: bool = Field(default=False)
    hasTv: bool = Field(default=False)
    hasWorkspace: bool = Field(default=False)
    hasElevator: bool = Field(default=False)
    hasGym: bool = Field(default=False)
    hasBalcony: bool = Field(default=False)
    hasBbq: bool = Field(default=False)


class PricePredictionResponse(BaseModel):
    predictedPrice: int
    suggestedPrice: int
    minPrice: int
    maxPrice: int
    currency: str = "VND"
    mapePercent: float
    modelVersion: str
    distCenterKm: float
    resolvedSearchArea: str


class HealthResponse(BaseModel):
    status: str
    modelVersion: str
    nFeatures: int
