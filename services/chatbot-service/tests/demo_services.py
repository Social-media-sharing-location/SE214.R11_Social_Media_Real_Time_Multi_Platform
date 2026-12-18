"""Fixed catalog, reviews and taste for the demo acceptance suite and live evaluation."""

import httpx

from tests.conftest import OTHER, PLACE, AppServices
from tests.test_itinerary_api import _place
from tests.test_my_reviews_api import review

ORIGIN = {"latitude": 10.000123, "longitude": 106.000234}


class DemoServices(AppServices):
    def __init__(self) -> None:
        super().__init__()
        self.cold = False
        self.catalog = [
            _place(PLACE["id"], "cafe", 106.0, name=PLACE["name"]),
            _place(OTHER["id"], "cafe", 106.01, name=OTHER["name"]),
            _place("dinner", "restaurant-food", 106.02),
            _place("shop", "fashion-store", 106.03),
        ]
        self.own_reviews = [review(PLACE["id"], 2, 10), review(PLACE["id"], 5, 12)]
        self.labels = ["Không gian yên tĩnh", "Ánh sáng", "Wifi", "Chỗ ngồi", "Âm nhạc", "Mùi hương"]

    def handle(self, request: httpx.Request) -> httpx.Response:
        path, params = request.url.path, request.url.params
        caller = request.headers["X-User-Id"]
        assert caller == "viewer"
        if path == "/api/areas":
            self.calls.append(request)
            return self.reply([self.catalog[0]["area"], {"id": "hcm-thu-duc", "name": "TP. Thủ Đức"}])
        if path == "/api/places":
            self.calls.append(request)
            rows = [
                row
                for row in self.catalog
                if not params.get("categoryId") or row["primaryCategoryId"] == params["categoryId"]
            ]
            if query := params.get("q"):
                rows = [row for row in rows if query.casefold() in row["name"].casefold()]
            return self.reply({"content": rows})
        if path == "/api/posts/author/viewer":
            self.calls.append(request)
            return self.reply({"content": [] if self.cold or params["page"] != "0" else self.own_reviews})
        if path == "/api/recommendations/me/taste":
            self.calls.append(request)
            assert params["storedOnly"] == "true"
            return self.reply(
                {
                    "totalReviews": 0 if self.cold else len(self.own_reviews),
                    "categoryMix": [] if self.cold else [{"categoryId": "cafe", "share": 1}],
                    "aspects": [] if self.cold else [{"label": label} for label in self.labels],
                }
            )
        if path == "/api/recommendations":
            self.calls.append(request)
            assert params["storedOnly"] == "true"
            eligible = params.get("placeIds", ",".join(row["id"] for row in self.catalog)).split(",")
            excluded = {row["placeId"] for row in self.own_reviews} if not self.cold else set()
            english = params.get("locale") == "en"
            items = [
                {
                    **row,
                    "categoryId": row["primaryCategoryId"],
                    "placeId": row["id"],
                    "shortReason": "Fits your taste" if english else "Gần với gu bạn",
                    "reasons": [
                        "2 positive reviews about quiet space"
                        if english
                        else "2 bài đánh giá tích cực về không gian yên tĩnh"
                    ],
                }
                for row in self.catalog
                if row["id"] in eligible
                and row["id"] not in excluded
                and row["primaryCategoryId"] == params.get("categoryId", row["primaryCategoryId"])
            ]
            return self.reply({"items": items, "coldStart": self.cold})
        if path == "/internal/recommendations/friends-reviews":
            self.calls.append(request)
            return self.reply(
                {
                    "hasFriends": True,
                    "items": [
                        {
                            **OTHER,
                            "placeId": OTHER["id"],
                            "categoryId": "cafe",
                            "friendReviews": {
                                "count": 2,
                                "averageRating": 4.5,
                                "latestReviewAt": "2026-11-21T00:00:00+00:00",
                            },
                            "latestReview": {"reviewId": "review-a", "text": self.review_text},
                        }
                    ],
                }
            )
        try:
            return super().handle(request)
        except KeyError:
            return httpx.Response(404)
