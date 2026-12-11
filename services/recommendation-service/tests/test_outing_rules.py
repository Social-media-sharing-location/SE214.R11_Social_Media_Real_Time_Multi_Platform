from datetime import UTC, datetime

from app.client.recommendation_inputs import PlaceInput
from app.outings.ranking import MemberTaste, eligibility, group_fit
from app.outings.schemas import Criteria
from app.outings.voting import tally
from app.recommendations.domain import CONFIG, Aspect, PlaceProfile, Preference, Taste
from app.recommendations.scoring import RankInput


def test_majority_ties_require_minimum_and_strict_majority():
    options = ["a", "b", "c"]
    ballots = [["a", "b"]] * 4 + [["a", "c"]] * 2 + [["b"]] * 2
    assert tally(options, ballots[:7], "majority", 12, 8).leaders == ()
    complete = tally(options, ballots, "majority", 12, 8)
    assert complete.leaders == ("a", "b")
    assert complete.approvals == {"a": 6, "b": 6, "c": 2}
    assert tally(options, ballots, "consensus", 12, None).leaders == ()
    assert tally(options, [["a"]] * 4 + [[]] * 4, "majority", 12, 8).leaders == ()


def test_consensus_requires_all_to_act_and_can_have_multiple_leaders():
    options = ["a", "b", "c"]
    assert tally(options, [["a", "b"]], "consensus", 2, None).leaders == ()
    assert tally(options, [["a", "b"], options], "consensus", 2, None).leaders == ("a", "b")
    assert tally(options, [["a", "b"], []], "consensus", 2, None).leaders == ()


def test_constraint_evidence_and_district_match_before_scoring():
    criteria = Criteria(
        purpose="sinh nhật",
        area="Q1",
        expected_size=20,
        budget_per_person=0,
        require_capacity=True,
        require_wheelchair=True,
        scheduled_at=datetime(2030, 1, 1, tzinfo=UTC),
    )
    venue = PlaceInput(
        place_id="test",
        name="Test",
        category_id="cafe",
        category_name="Cafe",
        record_status="ACTIVE",
        business_status="ACTIVE",
        review_count=5,
        reviews=[],
        address="45 Street, Q10",
        capacity=12,
        price_level="MODERATE",
    )
    assert set(eligibility(venue, criteria, 20)) == {
        "khu vực",
        "sức chứa đã xác nhận",
        "lối vào xe lăn đã xác nhận",
        "ngân sách mỗi người có thông tin kiểm chứng",
    }
    free = venue.model_copy(
        update={
            "address": "45 Street, Q1",
            "capacity": 20,
            "max_spend_per_person": 0,
            "wheelchair_accessible": True,
        }
    )
    assert eligibility(free, criteria, 20) == ()
    assert eligibility(free, criteria, 21) == ("sức chứa đã xác nhận",)
    paid = free.model_copy(update={"max_spend_per_person": 120_000})
    assert eligibility(paid, criteria.model_copy(update={"budget_per_person": 120_000}), 20) == ()
    assert eligibility(paid, criteria.model_copy(update={"budget_per_person": 119_999}), 20)


def test_compromise_ranks_above_a_place_that_only_suits_the_majority():
    quiet = MemberTaste(Taste({"quiet": Preference("Yên tĩnh", 1, 1)}), 1)
    lively = MemberTaste(Taste({"lively": Preference("Sôi động", 1, 1)}), 1)
    members = [quiet] * 7 + [lively]
    quiet_only = RankInput(
        "quiet",
        "cafe",
        4.5,
        30,
        PlaceProfile(
            {
                "quiet": Aspect(None, 10, 10, 5),
                "lively": Aspect(None, 10, 0, 2),
            }
        ),
    )
    compromise = RankInput(
        "compromise",
        "cafe",
        4.5,
        30,
        PlaceProfile(
            {
                "quiet": Aspect(None, 10, 10, 4.6),
                "lively": Aspect(None, 10, 10, 4.6),
            }
        ),
    )
    assert group_fit(compromise, members, {}, CONFIG, 8) > group_fit(quiet_only, members, {}, CONFIG, 8)
