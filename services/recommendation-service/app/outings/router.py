"""Gateway-authenticated SE214-99 routes."""

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Path, Query, Request, Response

from app.errors import success
from app.identity import current_user_id
from app.outings.schemas import AddInvitees, Ballot, CreateOuting, ExtendDeadline, JoinOuting, OpenRound, OutingView
from app.outings.service import OutingService

router = APIRouter(prefix="/api/recommendations/outings")
UserId = Annotated[str, Depends(current_user_id)]
RoundNumber = Annotated[int, Path(ge=1)]


def _service(request: Request, response: Response) -> OutingService:
    response.headers["Cache-Control"] = "private, no-store"
    return request.app.state.outing_service


Service = Annotated[OutingService, Depends(_service)]


def _response(view: OutingView) -> dict:
    return success(view.model_dump(by_alias=True, mode="json"))


@router.get("")
def outings(
    user_id: UserId,
    service: Service,
    limit: Annotated[int, Query(ge=1, le=100)] = 50,
    offset: Annotated[int, Query(ge=0)] = 0,
) -> dict:
    views = service.list_for_member(user_id, limit, offset)
    return success([view.model_dump(by_alias=True, mode="json") for view in views])


@router.post("", status_code=201)
def create(body: CreateOuting, user_id: UserId, service: Service) -> dict:
    return _response(service.create(user_id, body))


@router.get("/{outing_id}")
def get(outing_id: UUID, user_id: UserId, service: Service) -> dict:
    return _response(service.get(outing_id, user_id))


@router.post("/{outing_id}/membership")
def membership(outing_id: UUID, body: JoinOuting, user_id: UserId, service: Service) -> dict:
    return _response(service.membership(outing_id, user_id, body))


@router.post("/{outing_id}/rounds")
def open_round(outing_id: UUID, body: OpenRound, user_id: UserId, service: Service) -> dict:
    return _response(service.open_round(outing_id, user_id, body))


@router.put("/{outing_id}/rounds/{number}/ballot")
def ballot(outing_id: UUID, number: RoundNumber, body: Ballot, user_id: UserId, service: Service) -> dict:
    return _response(service.ballot(outing_id, number, user_id, body))


@router.patch("/{outing_id}/rounds/{number}/deadline")
def extend_deadline(
    outing_id: UUID, number: RoundNumber, body: ExtendDeadline, user_id: UserId, service: Service
) -> dict:
    return _response(service.extend(outing_id, number, user_id, body.deadline))


@router.post("/{outing_id}/rounds/{number}/finalize")
def finalize(outing_id: UUID, number: RoundNumber, user_id: UserId, service: Service) -> dict:
    return _response(service.finalize(outing_id, number, user_id))


@router.post("/{outing_id}/cancel")
def cancel(outing_id: UUID, user_id: UserId, service: Service) -> dict:
    return _response(service.cancel(outing_id, user_id))


@router.post("/{outing_id}/invitees")
def add_invitees(outing_id: UUID, body: AddInvitees, user_id: UserId, service: Service) -> dict:
    return _response(service.add_invitees(outing_id, user_id, body))
