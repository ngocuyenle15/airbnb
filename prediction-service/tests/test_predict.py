from fastapi.testclient import TestClient

from app.main import app


def test_health_endpoint():
    with TestClient(app) as client:
        response = client.get("/health")
        assert response.status_code == 200
        body = response.json()
        assert body["status"] == "UP"
        assert body["modelVersion"] == "2.0.0"
        assert body["nFeatures"] == 34


def test_predict_new_listing_without_reviews():
    payload = {
        "roomType": "Entire home/apt",
        "searchArea": "District-1--Ho-Chi-Minh-City--Vietnam",
        "latitude": 10.7769,
        "longitude": 106.7009,
        "accommodates": 4,
        "bedrooms": 2,
        "beds": 2,
        "bathrooms": 2.0,
        "reviewScoresRating": None,
        "numberOfReviews": 0,
        "hostIsSuperhost": False,
        "hasKitchen": True,
        "hasPool": True,
        "hasParking": True,
        "hasWasher": True,
        "hasTv": True,
        "hasWorkspace": True,
        "hasElevator": True,
        "hasGym": True,
        "hasBalcony": True,
        "hasBbq": False,
    }
    with TestClient(app) as client:
        response = client.post("/internal/v1/predict", json=payload)
        assert response.status_code == 200
        body = response.json()
        assert body["currency"] == "VND"
        assert body["predictedPrice"] > 0
        assert body["suggestedPrice"] % 10_000 == 0
        assert body["minPrice"] <= body["suggestedPrice"] <= body["maxPrice"]
        assert body["distCenterKm"] == 0.0


def test_predict_studio_with_zero_bedrooms_and_existing_reviews():
    payload = {
        "roomType": "Private room",
        "searchArea": "Binh-Thanh-District--Ho-Chi-Minh-City--Vietnam",
        "latitude": 10.8038,
        "longitude": 106.7091,
        "accommodates": 2,
        "bedrooms": 0,
        "beds": 1,
        "bathrooms": 1.0,
        "reviewScoresRating": 4.9,
        "numberOfReviews": 25,
        "hostIsSuperhost": True,
        "hasTv": True,
        "hasWasher": True,
    }
    with TestClient(app) as client:
        response = client.post("/internal/v1/predict", json=payload)
        assert response.status_code == 200
        body = response.json()
        assert body["predictedPrice"] > 0
        assert body["distCenterKm"] > 0


def test_predict_rejects_invalid_room_type():
    payload = {
        "roomType": "Shared room",
        "searchArea": "Ho-Chi-Minh-City--Vietnam",
        "latitude": 10.7769,
        "longitude": 106.7009,
        "accommodates": 2,
        "bedrooms": 1,
        "beds": 1,
        "bathrooms": 1.0,
    }
    with TestClient(app) as client:
        response = client.post("/internal/v1/predict", json=payload)
        assert response.status_code == 422
