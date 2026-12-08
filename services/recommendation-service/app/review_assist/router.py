"""Authenticated review draft score suggestions."""

from typing import Annotated, Any

from fastapi import APIRouter, Depends, Request, Response
from pydantic import BaseModel, ConfigDict, Field, StringConstraints

from app.errors import success
from app.identity import current_user_id
from app.review_assist.service import ReviewAssistService

router = APIRouter(prefix="/api/recommendations/review-assist")
UserId = Annotated[str, Depends(current_user_id)]


class ReviewDraft(BaseModel):
    model_config = ConfigDict(extra="forbid")

    place_id: Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=255)] = Field(
        alias="placeId"
    )
    content: Annotated[str, StringConstraints(pattern=r"\S")]


def _service(request: Request) -> ReviewAssistService:
    return request.app.state.review_assist_service


@router.post("/scores")
def scores(
    body: ReviewDraft,
    user_id: UserId,
    service: Annotated[ReviewAssistService, Depends(_service)],
    response: Response,
) -> dict[str, Any]:
    response.headers["Cache-Control"] = "private, no-store"
    suggestions = service.suggest(user_id, body.place_id, body.content)
    return success([suggestion.model_dump(by_alias=True) for suggestion in suggestions])
