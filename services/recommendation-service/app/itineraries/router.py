"""Gateway-authenticated saved itinerary routes."""

from typing import Annotated, Any
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request, Response
from starlette.middleware.base import RequestResponseEndpoint

from app.errors import success
from app.identity import current_user_id
from app.itineraries.schemas import ItineraryInput, ItineraryView
from app.itineraries.service import ItineraryService

_PREFIX = "/api/recommendations/itineraries"
router = APIRouter(prefix=_PREFIX)
UserId = Annotated[str, Depends(current_user_id)]


async def private_itineraries(request: Request, call_next: RequestResponseEndpoint) -> Response:
    response = await call_next(request)
    path = request.scope["path"]
    if path == _PREFIX or path.startswith(f"{_PREFIX}/"):
        response.headers["Cache-Control"] = "private, no-store"
    return response


def _service(request: Request) -> ItineraryService:
    return request.app.state.itinerary_service


Service = Annotated[ItineraryService, Depends(_service)]


def _response(view: ItineraryView) -> dict[str, Any]:
    return success(view.model_dump(by_alias=True, mode="json"))


@router.get("")
def list_itineraries(
    user_id: UserId,
    service: Service,
    limit: Annotated[int, Query(ge=1, le=50)] = 50,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> dict[str, Any]:
    return success([view.model_dump(by_alias=True, mode="json") for view in service.list(user_id, limit, offset)])


@router.post("", status_code=201)
def create(body: ItineraryInput, user_id: UserId, service: Service) -> dict[str, Any]:
    return _response(service.create(user_id, body))


@router.get("/{itinerary_id}")
def get(itinerary_id: UUID, user_id: UserId, service: Service) -> dict[str, Any]:
    return _response(service.get(user_id, itinerary_id))


@router.put("/{itinerary_id}")
def replace(itinerary_id: UUID, body: ItineraryInput, user_id: UserId, service: Service) -> dict[str, Any]:
    return _response(service.replace(user_id, itinerary_id, body))


@router.delete("/{itinerary_id}")
def delete(itinerary_id: UUID, user_id: UserId, service: Service) -> dict[str, Any]:
    service.delete(user_id, itinerary_id)
    return success()
