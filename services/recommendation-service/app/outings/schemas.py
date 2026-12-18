"""Outing transport contracts. A member sees only their own private inputs."""

from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, StringConstraints, model_validator
from pydantic.alias_generators import to_camel

MemberStatus = Literal["invited", "joined", "declined", "withdrawn"]
Rule = Literal["consensus", "majority"]
RoundStatus = Literal["open", "needs_new_round", "finalized"]
EventKind = Literal["invited", "voting_opened", "finalized"]
Identifier = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=255)]
PreferenceLabel = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]


class Dto(BaseModel):
    model_config = ConfigDict(
        alias_generator=to_camel, populate_by_name=True, extra="forbid", str_strip_whitespace=True
    )


class Criteria(Dto):
    purpose: str = Field(min_length=1, max_length=120)
    area: str = Field(min_length=1, max_length=200)
    scheduled_at: AwareDatetime
    budget_per_person: int | None = Field(default=None, ge=0)
    expected_size: int = Field(ge=2)
    require_capacity: bool = False
    require_wheelchair: bool = False


class CreateOuting(Dto):
    criteria: Criteria
    invitee_ids: list[Identifier] = Field(min_length=1)


class AddInvitees(Dto):
    invitee_ids: list[Identifier] = Field(min_length=1)


class ParticipantStatus(Dto):
    user_id: str
    status: MemberStatus


class JoinOuting(Dto):
    status: Literal["joined", "declined", "withdrawn"]
    use_taste_profile: bool | None = None
    preferences: list[PreferenceLabel] | None = Field(default=None, max_length=20)


class OpenRound(Dto):
    criteria: Criteria | None = None
    rule: Rule = "consensus"
    min_responses: int | None = Field(default=None, ge=1)
    deadline: AwareDatetime | None = None

    @model_validator(mode="after")
    def validate_rule(self) -> "OpenRound":
        if self.rule == "majority" and (self.min_responses is None or self.deadline is None):
            raise ValueError("Majority requires a minimum response count and a deadline")
        if self.rule == "consensus" and (self.min_responses is not None or self.deadline is not None):
            raise ValueError("Consensus uses participation by everyone in the round")
        return self


class ExtendDeadline(Dto):
    deadline: AwareDatetime


class Ballot(Dto):
    option_ids: list[Identifier] = Field(default_factory=list, max_length=3)
    any_option: bool = False

    @model_validator(mode="after")
    def validate_ballot(self) -> "Ballot":
        if self.any_option and self.option_ids:
            raise ValueError("Choose any option or select individual options")
        if len(self.option_ids) != len(set(self.option_ids)):
            raise ValueError("Each option can be approved once")
        return self


class Option(Dto):
    place_id: str
    name: str
    category_name: str
    fit_percent: int
    coverage_count: int
    participant_count: int
    reasons: list[str]
    tradeoffs: list[str]
    place_url: str
    map_url: str | None
    approval_count: int = 0


class RoundView(Dto):
    number: int
    status: RoundStatus
    rule: Rule
    min_responses: int | None
    deadline: datetime | None
    participant_count: int
    response_count: int
    can_vote: bool
    can_finalize: bool
    can_extend_deadline: bool
    finalist_count: int
    needs_new_round: bool
    options: list[Option]
    ballot: Ballot | None
    result: Option | None


class OutingView(Dto):
    id: UUID
    creator_id: str
    criteria: Criteria
    created_at: datetime
    cancelled: bool = False
    cancelled_at: datetime | None = None
    member_status: MemberStatus
    use_taste_profile: bool
    preferences: list[str]
    invited_count: int
    joined_count: int
    consented_count: int
    participants: list[ParticipantStatus] = Field(default_factory=list)
    round: RoundView | None
    shortage: str | None
