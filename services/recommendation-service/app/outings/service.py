"""Outing membership, immutable round snapshots and transactional voting."""

from collections.abc import Iterator
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from datetime import datetime
from secrets import choice
from uuid import UUID, uuid4

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.analysis.claims import Clock, utc_now
from app.client.recommendation_inputs import RecommendationInputUnavailableError, Relationships, RelationshipSource
from app.db import SessionFactory
from app.errors import ApiError, NotFoundError, ServiceUnavailableError
from app.models import GroupOuting, OutingBallot, OutingMember, OutingRound
from app.outings.notifications import queue_notifications
from app.outings.ranking import MemberInput, OutingRanker
from app.outings.schemas import (
    AddInvitees,
    Ballot,
    CreateOuting,
    Criteria,
    JoinOuting,
    OpenRound,
    OutingView,
)
from app.outings.views import ballots_for, current_round, expired_at, list_views, members_for, outing_view, round_tally


def _conflict(message: str) -> ApiError:
    return ApiError(409, message)


class OutingService:
    def __init__(
        self, sessions: SessionFactory, relationships: RelationshipSource, ranking: OutingRanker, clock: Clock = utc_now
    ) -> None:
        self._sessions = sessions
        self._relationships = relationships
        self._ranking = ranking
        self._clock = clock

    def _relationships_for(self, user_id: str) -> Relationships:
        try:
            return self._relationships.relationships(user_id)
        except RecommendationInputUnavailableError as failure:
            raise ServiceUnavailableError("Chưa lấy được danh sách bạn bè. Vui lòng thử lại.") from failure

    def _creator_visible(self, outing_id: UUID, user_id: str) -> str:
        with self._sessions() as session:
            outing, _ = self._find(session, outing_id, user_id)
            creator_id = outing.creator_id
        # user-service's blockedIds includes both directions.
        if creator_id != user_id and creator_id in self._relationships_for(user_id).blocked_ids:
            raise NotFoundError("Không tìm thấy cuộc hẹn.")
        return creator_id

    @contextmanager
    def _locked(self, outing_id: UUID, user_id: str) -> Iterator[tuple[Session, GroupOuting, OutingMember]]:
        # Every state transition locks the same row, including membership, deadline, ballot and draw.
        with self._sessions() as session, session.begin():
            outing, caller = self._find(session, outing_id, user_id, lock=True)
            yield session, outing, caller

    @staticmethod
    def _find(
        session: Session, outing_id: UUID, user_id: str, *, lock: bool = False
    ) -> tuple[GroupOuting, OutingMember]:
        query = (
            select(GroupOuting, OutingMember)
            .join(OutingMember, OutingMember.outing_id == GroupOuting.id)
            .where(GroupOuting.id == outing_id, OutingMember.user_id == user_id)
        )
        if lock:
            # Read membership after obtaining the lock, so a wait for another transaction cannot yield stale consent.
            outing = session.scalar(query.with_only_columns(GroupOuting).with_for_update(of=GroupOuting))
            caller = session.get(OutingMember, (outing_id, user_id)) if outing is not None else None
            if outing is None or caller is None:
                raise NotFoundError("Không tìm thấy cuộc hẹn.")
            return outing, caller
        row = session.execute(query).one_or_none()
        if row is None:
            raise NotFoundError("Không tìm thấy cuộc hẹn.")
        return row[0], row[1]

    def _render(self, session: Session, outing: GroupOuting, user_id: str) -> OutingView:
        round_ = current_round(session, outing)
        return outing_view(
            outing,
            members_for(session, outing),
            round_,
            ballots_for(session, round_) if round_ else [],
            user_id,
            self._clock(),
        )

    def create(self, user_id: str, body: CreateOuting) -> OutingView:
        invitees = set(body.invitee_ids)
        if user_id in invitees or len(invitees) != len(body.invitee_ids):
            raise ApiError(400, "Chọn mỗi người bạn một lần.")
        now = self._clock()
        if body.criteria.scheduled_at <= now:
            raise ApiError(400, "Chọn thời gian hẹn trong tương lai.")
        relationships = self._relationships_for(user_id)
        if invitees - (relationships.friend_ids - relationships.blocked_ids):
            raise ApiError(400, "Chỉ có thể mời bạn bè đủ điều kiện.")
        with self._sessions() as session, session.begin():
            outing = GroupOuting(
                id=uuid4(),
                creator_id=user_id,
                criteria=body.criteria.model_dump(mode="json"),
                created_at=now,
                revision=0,
                round_number=0,
            )
            members = [
                OutingMember(
                    outing_id=outing.id,
                    user_id=member_id,
                    status="joined" if member_id == user_id else "invited",
                    use_taste_profile=False,
                    preferences=[],
                )
                for member_id in [user_id, *sorted(invitees)]
            ]
            session.add(outing)
            session.flush()
            session.add_all(members)
            session.flush()
            queue_notifications(session, outing, invitees, "invited", 0, now)
            return outing_view(outing, members, None, [], user_id, now)

    def list_for_member(self, user_id: str, limit: int, offset: int) -> list[OutingView]:
        blocked_ids = self._relationships_for(user_id).blocked_ids
        with self._sessions() as session:
            return list_views(session, user_id, blocked_ids, limit, offset, self._clock())

    def get(self, outing_id: UUID, user_id: str) -> OutingView:
        self._creator_visible(outing_id, user_id)
        with self._sessions() as session:
            outing, _ = self._find(session, outing_id, user_id)
            return self._render(session, outing, user_id)

    def membership(self, outing_id: UUID, user_id: str, body: JoinOuting) -> OutingView:
        self._creator_visible(outing_id, user_id)
        with self._locked(outing_id, user_id) as (session, outing, caller):
            self._require_not_cancelled(outing)
            round_ = current_round(session, outing)
            if round_ and round_.status == "finalized":
                raise _conflict("Cuộc hẹn đã chốt địa điểm.")
            if caller.status == "joined" and body.status == "declined":
                raise _conflict("Hãy rút khỏi cuộc hẹn nếu bạn đã tham gia.")
            if caller.status in {"invited", "declined"} and body.status == "withdrawn":
                raise _conflict("Bạn chưa tham gia cuộc hẹn.")
            previous = (caller.status, caller.use_taste_profile, caller.preferences)
            caller.status = body.status
            if body.status == "joined":
                if body.use_taste_profile is not None:
                    caller.use_taste_profile = body.use_taste_profile
                if body.preferences is not None:
                    caller.preferences = list(dict.fromkeys(body.preferences))
            else:
                caller.use_taste_profile = False
                caller.preferences = []
            if previous != (caller.status, caller.use_taste_profile, caller.preferences):
                outing.revision += 1
                if round_ and round_.status == "open":
                    self._check_membership_change(session, outing, round_, caller)
            return self._render(session, outing, user_id)

    @staticmethod
    def _check_membership_change(
        session: Session, outing: GroupOuting, round_: OutingRound, caller: OutingMember
    ) -> None:
        criteria = Criteria.model_validate(round_.criteria)
        # A withdrawal or privacy change by a snapshotted voter invalidates the round. A late join can only
        # invalidate it when the larger group exceeds the size previously used to verify required capacity.
        changed_participant = caller.user_id in round_.participant_ids
        outgrew_capacity = (
            criteria.require_capacity
            and caller.status == "joined"
            and sum(member.status == "joined" for member in members_for(session, outing))
            > max(criteria.expected_size, len(round_.participant_ids))
        )
        if changed_participant or outgrew_capacity:
            round_.status = "needs_new_round"
            outing.shortage = "Thành viên hoặc sở thích đã thay đổi. Hãy mở vòng mới."

    @staticmethod
    def _require_owner(
        outing: GroupOuting,
        user_id: str,
        message: str = "Chỉ người tạo mới có thể quản lý vòng bình chọn.",
    ) -> None:
        if outing.creator_id != user_id:
            raise ApiError(403, message)

    @staticmethod
    def _require_not_cancelled(outing: GroupOuting) -> None:
        if outing.cancelled_at is not None:
            raise _conflict("Cuộc hẹn đã bị hủy.")

    def cancel(self, outing_id: UUID, user_id: str) -> OutingView:
        creator_id = self._creator_visible(outing_id, user_id)
        if creator_id != user_id:
            raise ApiError(403, "Chỉ người tạo mới có thể hủy cuộc hẹn.")
        with self._locked(outing_id, user_id) as (session, outing, _):
            self._require_owner(outing, user_id, "Chỉ người tạo mới có thể hủy cuộc hẹn.")
            if outing.cancelled_at is not None:
                return self._render(session, outing, user_id)
            round_ = current_round(session, outing)
            if round_ and round_.status == "finalized":
                raise _conflict("Cuộc hẹn đã chốt địa điểm, không thể hủy.")
            outing.cancelled_at = self._clock()
            outing.revision += 1
            return self._render(session, outing, user_id)

    def add_invitees(self, outing_id: UUID, user_id: str, body: AddInvitees) -> OutingView:
        invitees = set(body.invitee_ids)
        if user_id in invitees or len(invitees) != len(body.invitee_ids):
            raise ApiError(400, "Chọn mỗi người bạn một lần.")
        creator_id = self._creator_visible(outing_id, user_id)
        if creator_id != user_id:
            raise ApiError(403, "Chỉ người tạo mới có thể mời thêm thành viên.")
        relationships = self._relationships_for(user_id)
        if invitees - (relationships.friend_ids - relationships.blocked_ids):
            raise ApiError(400, "Chỉ có thể mời bạn bè đủ điều kiện.")
        now = self._clock()
        with self._locked(outing_id, user_id) as (session, outing, _):
            self._require_owner(outing, user_id, "Chỉ người tạo mới có thể mời thêm thành viên.")
            self._require_not_cancelled(outing)
            round_ = current_round(session, outing)
            if round_ and round_.status == "finalized":
                raise _conflict("Cuộc hẹn đã chốt địa điểm.")
            existing_ids = {member.user_id for member in members_for(session, outing)}
            if invitees & existing_ids:
                raise _conflict("Một số người dùng đã có trong cuộc hẹn.")
            ordered = sorted(invitees)
            new_members = [
                OutingMember(
                    outing_id=outing.id,
                    user_id=member_id,
                    status="invited",
                    use_taste_profile=False,
                    preferences=[],
                )
                for member_id in ordered
            ]
            session.add_all(new_members)
            session.flush()
            outing.revision += 1
            queue_notifications(session, outing, ordered, "invited", 0, now)
            return self._render(session, outing, user_id)

    @staticmethod
    def _withdraw_blocked(
        outing: GroupOuting, round_: OutingRound | None, members: list[OutingMember], blocked_ids: set[str]
    ) -> bool:
        departed = []
        for member in members:
            if member.user_id in blocked_ids and member.status in {"invited", "joined"}:
                member.status = "withdrawn"
                member.use_taste_profile = False
                member.preferences = []
                departed.append(member.user_id)
        if departed:
            outing.revision += 1
            if round_ and round_.status == "open" and set(departed).intersection(round_.participant_ids):
                round_.status = "needs_new_round"
                outing.shortage = "Danh sách thành viên đã thay đổi. Hãy mở vòng mới."
        return bool(departed)

    def open_round(self, outing_id: UUID, user_id: str, body: OpenRound) -> OutingView:
        creator_id = self._creator_visible(outing_id, user_id)
        if creator_id != user_id:
            raise ApiError(403, "Chỉ người tạo mới có thể quản lý vòng bình chọn.")
        blocked = self._relationships_for(user_id).blocked_ids
        with self._locked(outing_id, user_id) as (session, outing, _):
            self._require_owner(outing, user_id)
            self._require_not_cancelled(outing)
            round_ = current_round(session, outing)
            if round_ and round_.status == "finalized":
                raise _conflict("Cuộc hẹn đã chốt địa điểm.")
            members = members_for(session, outing)
            roster_changed = self._withdraw_blocked(outing, round_, members, blocked)
            participants = [
                MemberInput(member.user_id, member.use_taste_profile, member.preferences)
                for member in members
                if member.status == "joined"
            ]
            if len(participants) < 2:
                if roster_changed:
                    outing.shortage = "Cần ít nhất hai thành viên đã tham gia."
                    return self._render(session, outing, user_id)
                raise _conflict("Cần ít nhất hai thành viên đã tham gia.")
            criteria = body.criteria or Criteria.model_validate(outing.criteria)
            revision = outing.revision
        if body.min_responses is not None and body.min_responses > len(participants):
            raise ApiError(400, "Số phản hồi tối thiểu vượt số thành viên đã tham gia.")
        self._validate_timing(criteria, body.deadline)
        # Resolve inputs off the outing lock. Apply the result only if the consent and roster snapshot still match.
        participant_ids = [member.user_id for member in participants]
        with ThreadPoolExecutor(max_workers=4) as workers:
            relationships = workers.map(self._relationships_for, participant_ids)
            blocked_ids = {user_id for row in relationships for user_id in row.blocked_ids}
        shortlist = self._ranking.shortlist(criteria, participants, blocked_ids)
        blocked = self._relationships_for(user_id).blocked_ids
        with self._locked(outing_id, user_id) as (session, outing, _):
            self._require_not_cancelled(outing)
            if outing.revision != revision:
                raise _conflict("Cuộc hẹn vừa thay đổi. Vui lòng tải lại trước khi mở vòng.")
            now = self._validate_timing(criteria, body.deadline)
            current = current_round(session, outing)
            if self._withdraw_blocked(outing, current, members_for(session, outing), blocked):
                outing.shortage = "Danh sách thành viên đã thay đổi. Hãy mở vòng mới."
                return self._render(session, outing, user_id)
            if current:
                if current.status == "finalized":
                    raise _conflict("Cuộc hẹn đã chốt địa điểm.")
                current.status = "needs_new_round"
            outing.revision += 1
            outing.criteria = criteria.model_dump(mode="json")
            outing.shortage = shortlist.shortage
            if shortlist.options:
                outing.round_number += 1
                session.add(
                    OutingRound(
                        outing_id=outing.id,
                        number=outing.round_number,
                        criteria=outing.criteria,
                        status="open",
                        participant_ids=participant_ids,
                        options=[option.model_dump(mode="json") for option in shortlist.options],
                        rule=body.rule,
                        min_responses=body.min_responses,
                        deadline=body.deadline,
                    )
                )
                queue_notifications(session, outing, participant_ids, "voting_opened", outing.round_number, now)
            session.flush()
            return self._render(session, outing, user_id)

    def _validate_timing(self, criteria: Criteria, deadline: datetime | None) -> datetime:
        now = self._clock()
        if criteria.scheduled_at <= now:
            raise ApiError(400, "Chọn thời gian hẹn trong tương lai.")
        if deadline is not None and not now < deadline <= criteria.scheduled_at:
            raise ApiError(400, "Hạn bình chọn phải trong tương lai và không sau thời gian hẹn.")
        return now

    def _require_current(self, session: Session, outing: GroupOuting, number: int) -> OutingRound:
        round_ = current_round(session, outing)
        if round_ is None or round_.number != number:
            raise _conflict("Vòng bình chọn đã thay đổi. Vui lòng tải lại.")
        return round_

    @staticmethod
    def _require_participant(round_: OutingRound, caller: OutingMember) -> None:
        if caller.status != "joined" or caller.user_id not in round_.participant_ids:
            raise ApiError(403, "Bạn chưa tham gia vòng bình chọn này.")

    def ballot(self, outing_id: UUID, number: int, user_id: str, body: Ballot) -> OutingView:
        self._creator_visible(outing_id, user_id)
        with self._locked(outing_id, user_id) as (session, outing, caller):
            self._require_not_cancelled(outing)
            round_ = self._require_current(session, outing, number)
            self._require_participant(round_, caller)
            if round_.status != "open" or expired_at(round_, self._clock()):
                raise _conflict("Vòng bình chọn đã đóng.")
            if set(body.option_ids) - {option["place_id"] for option in round_.options}:
                raise ApiError(400, "Địa điểm bình chọn không thuộc vòng này.")
            session.merge(
                OutingBallot(
                    outing_id=outing_id,
                    round_number=number,
                    user_id=user_id,
                    option_ids=body.option_ids,
                    any_option=body.any_option,
                )
            )
            return self._render(session, outing, user_id)

    def extend(self, outing_id: UUID, number: int, user_id: str, deadline: datetime) -> OutingView:
        self._creator_visible(outing_id, user_id)
        with self._locked(outing_id, user_id) as (session, outing, _):
            self._require_owner(outing, user_id)
            self._require_not_cancelled(outing)
            round_ = self._require_current(session, outing, number)
            now = self._validate_timing(Criteria.model_validate(round_.criteria), deadline)
            if round_.deadline == deadline:
                return self._render(session, outing, user_id)
            if (
                round_.status != "open"
                or not expired_at(round_, now)
                or round_tally(round_, ballots_for(session, round_)).leaders
            ):
                raise _conflict("Chỉ gia hạn khi vòng đa số đã hết hạn và chưa đủ điều kiện chốt.")
            round_.deadline = deadline
            return self._render(session, outing, user_id)

    def finalize(self, outing_id: UUID, number: int, user_id: str) -> OutingView:
        creator_id = self._creator_visible(outing_id, user_id)
        blocked = self._relationships_for(creator_id).blocked_ids
        with self._locked(outing_id, user_id) as (session, outing, caller):
            self._require_not_cancelled(outing)
            round_ = self._require_current(session, outing, number)
            self._require_participant(round_, caller)
            if round_.status == "finalized":
                return self._render(session, outing, user_id)
            if (
                self._withdraw_blocked(outing, round_, members_for(session, outing), blocked)
                and round_.status != "open"
            ):
                return self._render(session, outing, user_id)
            leaders = self._leaders(session, round_)
            criteria = Criteria.model_validate(round_.criteria)
            participant_count = len(round_.participant_ids)
        eligible = self._ranking.still_eligible(set(leaders), criteria, participant_count)
        blocked = self._relationships_for(creator_id).blocked_ids
        with self._locked(outing_id, user_id) as (session, outing, caller):
            self._require_not_cancelled(outing)
            round_ = self._require_current(session, outing, number)
            self._require_participant(round_, caller)
            if round_.status == "finalized":
                return self._render(session, outing, user_id)
            if (
                self._withdraw_blocked(outing, round_, members_for(session, outing), blocked)
                and round_.status != "open"
            ):
                return self._render(session, outing, user_id)
            if self._leaders(session, round_) != leaders:
                raise _conflict("Kết quả bình chọn vừa thay đổi. Vui lòng thử lại.")
            if not eligible:
                round_.status = "needs_new_round"
                outing.shortage = "Một địa điểm dẫn đầu không còn đủ điều kiện. Hãy mở vòng mới."
                outing.revision += 1
                return self._render(session, outing, user_id)
            # The exclusive outing lock protects the draw, result and per-recipient outbox write as one commit.
            round_.result_place_id = choice(leaders)
            round_.status = "finalized"
            outing.revision += 1
            queue_notifications(
                session,
                outing,
                [member.user_id for member in members_for(session, outing) if member.status == "joined"],
                "finalized",
                number,
                self._clock(),
            )
            return self._render(session, outing, user_id)

    @staticmethod
    def _leaders(session: Session, round_: OutingRound) -> tuple[str, ...]:
        if round_.status == "open" and (leaders := round_tally(round_, ballots_for(session, round_)).leaders):
            return leaders
        raise _conflict("Vòng bình chọn chưa đủ điều kiện để chốt.")
