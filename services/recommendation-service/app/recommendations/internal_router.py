"""Private, read-only review projections for the place-discovery assistant."""

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Path, Query, Request, Response
from sqlalchemy.exc import DisconnectionError, InterfaceError, OperationalError, TimeoutError

from app.client.recommendation_inputs import RecommendationInputUnavailableError
from app.errors import NotFoundError, ServiceUnavailableError, success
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


@router.get("/friends-reviews")
def friends_reviews(
    viewer_id: Annotated[str, Depends(current_user_id)],
    request: Request,
    response: Response,
    category_id: Annotated[str | None, Query(alias="categoryId", min_length=1, max_length=255)] = None,
    limit: Annotated[int, Query(ge=1, le=30)] = 6,
) -> dict[str, Any]:
    headers = {"Cache-Control": "private, no-store"}
    try:
        data = request.app.state.friends_reviews.for_viewer(viewer_id, category_id, limit)
    except RecommendationInputUnavailableError:
        raise ServiceUnavailableError("Friend reviews are unavailable", headers=headers) from None
    response.headers.update(headers)
    return success(data)


@router.get("/places/{place_id}/aspects")
def public_aspects(
    place_id: Annotated[str, Path(min_length=1, max_length=255)],
    _: Annotated[str, Depends(current_user_id)],
    request: Request,
    response: Response,
) -> dict[str, Any]:
    response.headers["Cache-Control"] = "private, no-store"
    try:
        # The post-service snapshot is keyset-paged, and this read stops at the requested place.
        place = next((row for row in request.app.state.place_catalog.places() if row.place_id == place_id), None)
    except RecommendationInputUnavailableError:
        raise ServiceUnavailableError("Place catalog is unavailable") from None
    if place is None or not place.is_active():
        raise NotFoundError("Place not found")
    rows = request.app.state.place_profiles.public_aspects(place)
    return success(
        {
            "aspects": [
                {"label": row.label, "praiseCount": row.praise_count, "complaintCount": row.complaint_count}
                for row in rows
            ]
        }
    )
