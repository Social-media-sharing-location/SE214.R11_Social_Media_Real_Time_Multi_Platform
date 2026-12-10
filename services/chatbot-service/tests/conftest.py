"""Real HTTP clients backed by fake app-service responses."""

from typing import Any

import httpx
import pytest

from app.clients.http import ServiceReader
from app.clients.post_service import PostService
from app.clients.recommendation_service import RecommendationService
from app.tools.base import ToolRegistry
from app.tools.compare_places import ComparePlaces
from app.tools.my_recommendations import MyRecommendations
from app.tools.place_details import PlaceDetails
from app.tools.search_places import SearchPlaces

PLACE = {
    "id": "cafe-a",
    "name": "Mây",
    "rating": 4.3,
    "reviewCount": 12,
    "recordStatus": "ACTIVE",
    "businessStatus": "ACTIVE",
}
OTHER = {**PLACE, "id": "cafe-b", "name": "Lá", "rating": 4.6, "reviewCount": 24}
CLOSED = {**PLACE, "id": "cafe-closed", "businessStatus": "PERMANENTLY_CLOSED"}


class AppServices:
    def __init__(self) -> None:
        self.calls: list[httpx.Request] = []
        self.review_text = "Một nơi yên tĩnh."
        self.reviewer_name = "Nguyễn An"
        self.extra_reviews: list[dict[str, Any]] = []

    def handle(self, request: httpx.Request) -> httpx.Response:
        self.calls.append(request)
        caller = request.headers["X-User-Id"]
        path = request.url.path
        if path == "/api/areas":
            return self.reply([{"id": "hcm-thu-duc", "name": "TP. Thủ Đức", "city": "TP.HCM"}])
        if path == "/api/places":
            return self.reply({"content": [PLACE, CLOSED]})
        if path == "/api/recommendations":
            return self.reply(
                {
                    "items": [
                        {
                            "placeId": "cafe-b",
                            "name": "Lá",
                            "rating": 4.6,
                            "reviewCount": 24,
                            "reviewPreview": [{"text": "Excluded private preview"}],
                        }
                    ]
                }
            )
        if path == "/api/users/reviewer":
            return self.reply({"id": "reviewer", "fullName": self.reviewer_name})
        if path.startswith("/internal/recommendations"):
            return self.reply({"aspects": [{"label": "Không gian", "praiseCount": 3, "complaintCount": 1}]})
        parts = path.split("/")
        place = {row["id"]: row for row in (PLACE, OTHER, CLOSED)}[parts[3]]
        if len(parts) == 4:
            return self.reply(place)
        if parts[4] == "rating":
            return self.reply({"rating": place["rating"], "nReview": place["reviewCount"]})
        if parts[4] == "attributes":
            return self.reply(
                {
                    "advantages": [{"attributeId": "quiet-space", "name": "Không gian yên tĩnh", "averageScore": 4.7}],
                    "disadvantages": [],
                }
            )
        assert parts[4] == "posts"
        friend = caller == "friend"
        return self.reply(
            {
                "content": [
                    {
                        "postId": "review-a",
                        "postType": "REVIEW",
                        "visibility": "FRIENDS",
                        "content": self.review_text,
                        "author": {"id": "reviewer"} if friend else None,
                        "accessMode": "FULL" if friend else "ANONYMOUS_READ_ONLY",
                        "permissions": {"canViewAuthor": friend},
                    },
                    *self.extra_reviews,
                ]
            }
        )

    @staticmethod
    def reply(data: Any) -> httpx.Response:
        return httpx.Response(200, json={"success": True, "data": data})


@pytest.fixture
def services() -> AppServices:
    return AppServices()


@pytest.fixture
def registry(services: AppServices):
    async def base_url() -> str:
        return "http://services.invalid"

    async def tools():
        async with httpx.AsyncClient(transport=httpx.MockTransport(services.handle)) as http:
            reader = ServiceReader(http, base_url)
            post = PostService(reader, reader)
            recommendations = RecommendationService(reader)
            details = PlaceDetails(post, recommendations)
            yield ToolRegistry(SearchPlaces(post), MyRecommendations(recommendations), details, ComparePlaces(details))

    return tools
