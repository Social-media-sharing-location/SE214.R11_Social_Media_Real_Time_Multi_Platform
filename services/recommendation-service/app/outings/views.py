"""Assemble private member views from the persisted round snapshots."""

from collections import defaultdict
from datetime import UTC, datetime
from typing import cast
from uuid import UUID

from sqlalchemy import select, tuple_
from sqlalchemy.orm import Session

from app.models import GroupOuting, OutingBallot, OutingMember, OutingRound
from app.outings.schemas import (
    Ballot,
    Criteria,
    MemberStatus,
    Option,
    OutingView,
    ParticipantStatus,
    RoundStatus,
    RoundView,
    Rule,
)
from app.outings.voting import Tally, tally


def members_for(session: Session, outing: GroupOuting) -> list[OutingMember]:
    return list(session.scalars(select(OutingMember).filter_by(outing_id=outing.id).order_by(OutingMember.user_id)))


def current_round(session: Session, outing: GroupOuting) -> OutingRound | None:
    return session.get(OutingRound, (outing.id, outing.round_number)) if outing.round_number else None


def ballots_for(session: Session, round_: OutingRound) -> list[OutingBallot]:
    return list(session.scalars(select(OutingBallot).filter_by(outing_id=round_.outing_id, round_number=round_.number)))


def round_tally(round_: OutingRound, ballots: list[OutingBallot]) -> Tally:
    option_ids = [option["place_id"] for option in round_.options]
    return tally(
        option_ids,
        [option_ids if ballot.any_option else ballot.option_ids for ballot in ballots],
        cast(Rule, round_.rule),
        len(round_.participant_ids),
        round_.min_responses,
    )


def expired_at(round_: OutingRound, now: datetime) -> bool:
    return round_.deadline is not None and now >= round_.deadline


def _round_view(
    round_: OutingRound,
    ballots: list[OutingBallot],
    caller: OutingMember,
    is_owner: bool,
    now: datetime,
    *,
    cancelled: bool = False,
) -> RoundView:
    votes = round_tally(round_, ballots)
    options = [
        Option.model_validate(option | {"approval_count": votes.approvals[option["place_id"]]})
        for option in round_.options
        if round_.status != "needs_new_round"
    ]
    open_ = round_.status == "open" and not cancelled
    participant = caller.status == "joined" and caller.user_id in round_.participant_ids
    expired = expired_at(round_, now)
    personal_ballot = next((ballot for ballot in ballots if ballot.user_id == caller.user_id), None)
    return RoundView(
        number=round_.number,
        status=cast(RoundStatus, round_.status),
        rule=cast(Rule, round_.rule),
        min_responses=round_.min_responses,
        deadline=round_.deadline,
        participant_count=len(round_.participant_ids),
        response_count=len(ballots),
        can_vote=participant and open_ and not expired,
        can_finalize=participant and open_ and bool(votes.leaders),
        can_extend_deadline=is_owner and open_ and expired and not votes.leaders,
        finalist_count=len(votes.leaders) if open_ else 0,
        needs_new_round=not cancelled
        and (round_.status == "needs_new_round" or (open_ and expired and not votes.leaders)),
        options=options,
        ballot=Ballot(option_ids=personal_ballot.option_ids, any_option=personal_ballot.any_option)
        if personal_ballot
        else None,
        result=next((option for option in options if option.place_id == round_.result_place_id), None),
    )


def outing_view(
    outing: GroupOuting,
    members: list[OutingMember],
    round_: OutingRound | None,
    ballots: list[OutingBallot],
    user_id: str,
    now: datetime,
) -> OutingView:
    caller = next(member for member in members if member.user_id == user_id)
    joined = [member for member in members if member.status == "joined"]
    is_owner = caller.user_id == outing.creator_id
    can_view_round = caller.status == "joined" or is_owner
    cancelled = outing.cancelled_at is not None
    ordered_members = sorted(members, key=lambda member: (member.user_id != outing.creator_id, member.user_id))
    # Expose only non-private RSVP status per member — never individual preferences, ballots or taste consent.
    participants = [
        ParticipantStatus(user_id=member.user_id, status=cast(MemberStatus, member.status))
        for member in ordered_members
    ]
    return OutingView(
        id=outing.id,
        creator_id=outing.creator_id,
        criteria=Criteria.model_validate(outing.criteria),
        created_at=outing.created_at,
        cancelled=cancelled,
        cancelled_at=outing.cancelled_at.astimezone(UTC) if outing.cancelled_at is not None else None,
        member_status=cast(MemberStatus, caller.status),
        use_taste_profile=caller.use_taste_profile,
        preferences=caller.preferences,
        invited_count=len(members) - 1,
        joined_count=len(joined),
        consented_count=sum(member.use_taste_profile for member in joined),
        participants=participants,
        round=_round_view(round_, ballots, caller, is_owner, now, cancelled=cancelled)
        if round_ and can_view_round
        else None,
        shortage=outing.shortage if can_view_round else None,
    )


def list_views(
    session: Session, user_id: str, blocked_ids: set[str], limit: int, offset: int, now: datetime
) -> list[OutingView]:
    outings = list(
        session.scalars(
            select(GroupOuting)
            .join(OutingMember, OutingMember.outing_id == GroupOuting.id)
            .where(OutingMember.user_id == user_id, GroupOuting.creator_id.not_in(blocked_ids))
            .order_by(GroupOuting.created_at.desc(), GroupOuting.id)
            .limit(limit)
            .offset(offset)
        )
    )
    if not outings:
        return []
    members: defaultdict[UUID, list[OutingMember]] = defaultdict(list)
    users = select(OutingMember).where(OutingMember.outing_id.in_([outing.id for outing in outings]))
    for member in session.scalars(users):
        members[member.outing_id].append(member)
    round_keys = tuple_(OutingRound.outing_id, OutingRound.number).in_(
        [(outing.id, outing.round_number) for outing in outings]
    )
    rounds = {row.outing_id: row for row in session.scalars(select(OutingRound).where(round_keys))}
    ballots: defaultdict[UUID, list[OutingBallot]] = defaultdict(list)
    if rounds:
        latest = tuple_(OutingBallot.outing_id, OutingBallot.round_number).in_(
            [(row.outing_id, row.number) for row in rounds.values()]
        )
        for ballot in session.scalars(select(OutingBallot).where(latest)):
            ballots[ballot.outing_id].append(ballot)
    return [outing_view(o, members[o.id], rounds.get(o.id), ballots[o.id], user_id, now) for o in outings]
