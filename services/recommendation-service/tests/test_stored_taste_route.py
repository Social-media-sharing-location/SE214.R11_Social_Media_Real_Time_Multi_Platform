"""Verify the taste endpoint selects stored analysis without a database or live AI."""

from types import SimpleNamespace
from unittest.mock import Mock

from fastapi import FastAPI
from fastapi.testclient import TestClient

from app.taste.router import router
from app.taste.schemas import TasteResponse


def test_stored_only_uses_the_callers_snapshot_and_preserves_default_refresh():
    empty = TasteResponse(
        ai_configured=True,
        total_reviews=0,
        analyzed_reviews=0,
        category_mix=[],
        aspects=[],
    )
    service = Mock()
    service.snapshot.return_value = SimpleNamespace(response=empty)
    service.my_taste.return_value = empty
    app = FastAPI()
    app.state.taste_service = service
    app.include_router(router)
    with TestClient(app) as client:
        response = client.get("/api/recommendations/me/taste?storedOnly=true", headers={"X-User-Id": "viewer"})
        service.snapshot.assert_called_once_with("viewer", refresh_analysis=False)
        service.my_taste.assert_not_called()
        assert response.status_code == 200
        assert response.json()["data"]["totalReviews"] == 0
        assert client.get("/api/recommendations/me/taste", headers={"X-User-Id": "viewer"}).status_code == 200
        service.my_taste.assert_called_once_with("viewer")
