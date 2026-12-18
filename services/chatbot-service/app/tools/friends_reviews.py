"""Tools · Command · find places positively reviewed by the caller's friends."""

from pydantic import Field

from app.clients.models import CategoryId
from app.clients.recommendation_service import RecommendationService
from app.tools.base import Arguments, Command, PlaceFacts, ToolContext, ToolResult


class FriendsReviewsArguments(Arguments):
    category_id: CategoryId | None = Field(default=None, alias="categoryId")
    limit: int = Field(default=6, ge=1, le=6)


class FriendsReviews(Command[FriendsReviewsArguments]):
    name = "friends_reviews"
    description = (
        "Find places rated 4-5 stars by the caller's friends using only visible reviews. "
        "Use for questions about places friends liked or reviewed well. No area is required."
    )
    status = "Đang tìm quán được bạn bè đánh giá cao..."
    arguments = FriendsReviewsArguments

    def __init__(self, recommendations: RecommendationService) -> None:
        self._recommendations = recommendations

    async def run(self, context: ToolContext, arguments: FriendsReviewsArguments) -> ToolResult:
        reply = await self._recommendations.friends_reviews(
            context.caller, category_id=arguments.category_id, limit=arguments.limit
        )
        items = reply.items[: arguments.limit]
        if not items:
            return ToolResult(empty_reason="NO_FRIEND_REVIEWS" if reply.has_friends else "NO_FRIENDS")
        return ToolResult(
            places=[PlaceFacts(**item.model_dump(exclude={"latest_review"})) for item in items],
            reviews=[item.latest_review.model_copy(update={"place_id": item.place_id}) for item in items],
        )
