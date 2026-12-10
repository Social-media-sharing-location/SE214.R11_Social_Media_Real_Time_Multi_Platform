"""Tools · recommendations Command · return personalized places on demand."""

from app.clients.recommendation_service import Intent, RecommendationService
from app.tools.base import Arguments, Command, PlaceFacts, ToolResult


class RecommendationArguments(Arguments):
    intent: Intent | None = None


class MyRecommendations(Command[RecommendationArguments]):
    name = "my_recommendations"
    description = "Get the caller's personalized recommendations. Optional intent: study, date, quick, chill."
    status = "Đang tìm gợi ý dành cho bạn..."
    arguments = RecommendationArguments

    def __init__(self, recommendations: RecommendationService) -> None:
        self._recommendations = recommendations

    async def run(self, caller: str, arguments: RecommendationArguments) -> ToolResult:
        places = await self._recommendations.recommendations(caller, arguments.intent)
        return ToolResult(places=[PlaceFacts(**place.model_dump()) for place in places])
