"""Private, read-only recommendation projections for other services."""

from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request, Response
from sqlalchemy.exc import DisconnectionError, InterfaceError, OperationalError, TimeoutError

from app.client.recommendation_inputs import RecommendationInputUnavailableError
from app.errors import ServiceUnavailableError
from app.identity import current_user_id
from app.recommendations.feed_posts import FeedPost

router = APIRouter(prefix="/internal/recommendations", include_in_schema=False)


@router.get("/feed-posts", response_model=None)
def feed_posts(
    viewer_id: Annotated[str, Depends(current_user_id)],
    request: Request,
    response: Response,
    limit: Annotated[int, Query(ge=1, le=100)] = 100,
) -> dict[str, list[FeedPost]]:
    headers = {"Cache-Control": "private, no-store"}
    try:
        items = request.app.state.feed_posts.for_viewer(viewer_id, limit)
    except (
        RecommendationInputUnavailableError,
        ServiceUnavailableError,
        DisconnectionError,
        InterfaceError,
        OperationalError,
        TimeoutError,
    ):
        raise ServiceUnavailableError("Feed recommendations are unavailable", headers=headers) from None
    response.headers.update(headers)
    return {"items": items}
