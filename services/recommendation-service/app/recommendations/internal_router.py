"""Private, read-only projection of current PUBLIC review aspects for the place-discovery assistant."""

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Path, Request, Response

from app.client.recommendation_inputs import RecommendationInputUnavailableError
from app.errors import NotFoundError, ServiceUnavailableError, success
from app.identity import current_user_id

router = APIRouter(prefix="/internal/recommendations", include_in_schema=False)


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
