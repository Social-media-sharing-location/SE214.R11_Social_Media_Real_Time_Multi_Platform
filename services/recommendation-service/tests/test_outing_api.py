"""Exercise HTTP, ranking, locks and the outbox against PostgreSQL with fake upstreams."""

import json
from concurrent.futures import ThreadPoolExecutor
from datetime import UTC, datetime, timedelta
from threading import Barrier, Event
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import func, select

from app.client.post_service import ReviewTasteInput, SelectionRate
from app.client.recommendation_inputs import Relationships
from app.main import create_app
from app.models import OutingBallot, OutingNotification, OutingRound
from app.outings import service as outing_service
from app.outings.notifications import OutingOutbox
from tests.test_recommendation_api import FakePlaces, FakeRelationships, _place, _review

ROOT = "/api/recommendations/outings"
NOW = datetime(2027, 1, 1, tzinfo=UTC)


@pytest.fixture
def harness(sessions, settings, extractor, embeddings, post_service):
    places = FakePlaces()
    places.rows = [
        _place(
            place_id,
            _review(f"r-{place_id}", attribute="quiet"),
            area_id="district",
            capacity=30,
            max_spend_per_person=80_000,
            wheelchair_accessible=True,
        )
        for place_id in ("a", "b", "c")
    ]
    relationships = FakeRelationships()
    relationships.by_user["host"] = Relationships(
        friend_ids={f"person-{index}" for index in range(1, 30)},
        blocked_ids={"blocked"},
    )
    app = create_app(
        settings,
        ai=(extractor, embeddings),
        post_service=post_service,
        place_input=places,
        relationships=relationships,
    )
    with TestClient(app) as client:
        clock = SimpleNamespace(now=NOW)
        app.state.outing_service._clock = lambda: clock.now
        yield SimpleNamespace(
            client=client,
            app=app,
            clock=clock,
            places=places,
            taste=post_service,
            extractor=extractor,
            sessions=sessions,
            relationships=relationships,
        )


def _call(harness, method, path, user, body=None, status=200):
    kwargs = {"json": body} if body is not None else {}
    response = harness.client.request(method, ROOT + path, headers={"X-User-Id": user}, **kwargs)
    assert response.status_code == status, response.text
    return response.json().get("data")


def _criteria(size, **values):
    return {
        "purpose": "học nhóm",
        "area": "district",
        "expectedSize": size,
        "requireCapacity": True,
        "requireWheelchair": True,
        "scheduledAt": (NOW + timedelta(days=1)).isoformat(),
        "budgetPerPerson": 80_000,
    } | values


def _outing(harness, size, *, joined=None, preferences=0):
    invitees = [f"person-{index}" for index in range(1, size)]
    created = _call(harness, "POST", "", "host", {"inviteeIds": invitees, "criteria": _criteria(size)}, 201)
    path = "/" + created["id"]
    if preferences:
        _call(harness, "POST", path + "/membership", "host", {"status": "joined", "preferences": ["quiet"]})
    for index, user in enumerate(invitees[: None if joined is None else joined - 1], 1):
        body = {"status": "joined", "preferences": ["quiet"] if index < preferences else []}
        _call(harness, "POST", path + "/membership", user, body)
    return path


@pytest.mark.parametrize("size", [2, 3, 8, 30])
def test_consensus_scales_and_sends_one_event_to_each_recipient(harness, size):
    path = _outing(harness, size)
    opened = _call(harness, "POST", path + "/rounds", "host", {})
    assert opened["round"]["participantCount"] == size
    assert len(opened["round"]["options"]) == 3
    assert opened["round"]["options"][0]["coverageCount"] == 0
    ballot = path + "/rounds/1/ballot"
    _call(harness, "PUT", ballot, "host", {"optionIds": ["a"]})
    for index in range(1, size):
        response = _call(harness, "PUT", ballot, f"person-{index}", {"anyOption": True})
        assert response["round"]["responseCount"] == index + 1
    final = _call(harness, "POST", path + "/rounds/1/finalize", "person-1")
    assert final["round"]["result"]["placeId"] == "a"
    assert final["round"]["result"]["placeUrl"] == "/places/a"
    assert final["round"]["result"]["mapUrl"].startswith("https://www.google.com/maps/search/")
    with harness.sessions() as session:
        counts = dict(
            session.execute(select(OutingNotification.kind, func.count()).group_by(OutingNotification.kind))
            .tuples()
            .all()
        )
        assert counts == {"invited": size - 1, "voting_opened": size, "finalized": size}


def test_coverage_consent_and_private_access(harness):
    path = _outing(harness, 18, preferences=12)
    harness.taste.returns("host", ReviewTasteInput(reviews=[], selection_rates=[]))
    _call(harness, "POST", path + "/membership", "host", {"status": "joined", "useTasteProfile": True})
    _call(harness, "GET", path, "outsider", status=404)
    assert _call(harness, "GET", "", "outsider") == []
    assert harness.client.get(ROOT).status_code == 401

    opened = _call(harness, "POST", path + "/rounds", "host", {})
    assert harness.taste.requested_authors == ["host"]
    assert opened["consentedCount"] == 1
    assert all(
        option["coverageCount"] == 12 and option["participantCount"] == 18 for option in opened["round"]["options"]
    )
    other = _call(harness, "GET", path, "person-17")
    assert other["preferences"] == []
    assert other["useTasteProfile"] is False
    assert "quiet" not in json.dumps(other)
    assert len(other["participants"]) == 18
    assert all(set(row.keys()) == {"userId", "status"} for row in other["participants"])
    assert other["participants"][0] == {"userId": "host", "status": "joined"}
    assert other["round"]["canVote"] is True
    ballot_path = path + "/rounds/1/ballot"
    _call(harness, "PUT", ballot_path, "person-17", {"optionIds": ["a", "b"]})
    assert _call(harness, "GET", path, "host")["round"]["ballot"] is None
    changed = _call(harness, "POST", path + "/membership", "host", {"status": "joined", "useTasteProfile": False})
    assert changed["round"]["status"] == "needs_new_round"
    assert changed["round"]["options"] == []


def test_saved_taste_uses_consented_current_evidence_without_a_new_ai_batch(harness):
    path = _outing(harness, 2)
    place = harness.places.rows[0]
    personal = _review("own-review", "Nội dung nhận xét riêng", attribute="quiet")
    harness.taste.returns(
        "host",
        ReviewTasteInput(
            reviews=[place.taste_review(personal)],
            selection_rates=[
                SelectionRate(
                    attribute_id="quiet",
                    attribute_name="Yên tĩnh",
                    category_id="cafe",
                    answered_reviews=30,
                    total_reviews=100,
                ),
            ],
        ),
    )
    harness.places.rows[1:] = [row.model_copy(update={"reviews": []}) for row in harness.places.rows[1:]]
    _call(harness, "POST", path + "/membership", "host", {"status": "joined", "useTasteProfile": True})
    opened = _call(harness, "POST", path + "/rounds", "host", {})
    options = opened["round"]["options"]
    assert options[0]["placeId"] == "a"
    assert options[0]["fitPercent"] > options[1]["fitPercent"]
    assert options[0]["coverageCount"] == 1
    assert harness.taste.requested_authors == ["host"]
    assert not harness.extractor.received_contents
    assert personal.content not in json.dumps(opened, ensure_ascii=False)


def test_majority_deadline_tie_and_competing_finalize(harness, monkeypatch):
    path = _outing(harness, 12)
    deadline = NOW + timedelta(minutes=5)
    _call(
        harness,
        "POST",
        path + "/rounds",
        "host",
        {
            "rule": "majority",
            "minResponses": 8,
            "deadline": deadline.isoformat(),
        },
    )
    ballot_path = path + "/rounds/1/ballot"
    for index in range(7):
        user = "host" if index == 0 else f"person-{index}"
        options = ["a", "b"] if index < 4 else ["a", "c"] if index < 6 else ["b"]
        response = _call(harness, "PUT", ballot_path, user, {"optionIds": options})
    assert response["round"]["canFinalize"] is False
    harness.clock.now = deadline
    _call(harness, "PUT", ballot_path, "person-7", {"optionIds": ["b"]}, status=409)
    expired = _call(harness, "GET", path, "host")
    assert expired["round"]["canExtendDeadline"] is True
    _call(
        harness,
        "PATCH",
        path + "/rounds/1/deadline",
        "host",
        {"deadline": (deadline + timedelta(minutes=5)).isoformat()},
    )
    ready = _call(harness, "PUT", ballot_path, "person-7", {"optionIds": ["b"]})
    assert ready["round"]["finalistCount"] == 2
    assert ready["round"]["canFinalize"] is True
    assert {row["placeId"]: row["approvalCount"] for row in ready["round"]["options"]} == {"a": 6, "b": 6, "c": 2}

    lockstep = Barrier(2)
    ranker = harness.app.state.outing_service._ranking
    verify = ranker.still_eligible
    draws = []

    def concurrent_check(*args):
        lockstep.wait(timeout=10)
        return verify(*args)

    def choose(leaders):
        draws.append(leaders)
        return leaders[-1]

    monkeypatch.setattr(ranker, "still_eligible", concurrent_check)
    monkeypatch.setattr(outing_service, "choice", choose)
    with ThreadPoolExecutor(max_workers=2) as workers:
        results = list(
            workers.map(lambda user: _call(harness, "POST", path + "/rounds/1/finalize", user), ["host", "person-1"])
        )
    assert draws == [("a", "b")]
    assert all(result["round"]["result"]["placeId"] == "b" for result in results)
    retry = _call(harness, "POST", path + "/rounds/1/finalize", "person-1")
    assert retry["round"]["result"]["placeId"] == "b"
    with harness.sessions() as session:
        assert session.scalar(select(func.count()).select_from(OutingRound)) == 1
        assert (
            session.scalar(
                select(func.count()).select_from(OutingNotification).where(OutingNotification.kind == "finalized")
            )
            == 12
        )


def test_late_join_withdrawal_shortage_and_catalog_change_require_new_round(harness):
    path = _outing(harness, 4, joined=2)
    harness.places.rows = [place.model_copy(update={"capacity": 3}) for place in harness.places.rows]
    shortage = _call(harness, "POST", path + "/rounds", "host", {})
    assert shortage["round"] is None
    assert "sức chứa" in shortage["shortage"]
    _call(harness, "POST", path + "/rounds", "host", {"criteria": _criteria(3)})
    late = _call(harness, "POST", path + "/membership", "person-2", {"status": "joined"})
    assert late["round"]["participantCount"] == 2
    assert late["round"]["canVote"] is False
    _call(harness, "PUT", path + "/rounds/1/ballot", "person-2", {"anyOption": True}, status=403)
    _call(harness, "PUT", path + "/rounds/1/ballot", "host", {"optionIds": ["a"]})
    _call(harness, "POST", path + "/membership", "person-1", {"status": "withdrawn"})
    assert _call(harness, "GET", path, "host")["round"]["status"] == "needs_new_round"
    new = _call(harness, "POST", path + "/rounds", "host", {})
    assert new["round"]["number"] == 2
    assert new["round"]["responseCount"] == 0
    _call(harness, "PUT", path + "/rounds/2/ballot", "host", {"optionIds": ["a"]})
    _call(harness, "PUT", path + "/rounds/2/ballot", "person-2", {"optionIds": ["a"]})
    harness.places.rows[0] = harness.places.rows[0].model_copy(update={"business_status": "CLOSED"})
    rejected = _call(harness, "POST", path + "/rounds/2/finalize", "host")
    assert rejected["round"]["status"] == "needs_new_round"
    assert rejected["round"]["result"] is None
    with harness.sessions() as session:
        assert session.scalar(select(func.count()).select_from(OutingBallot).where(OutingBallot.round_number == 1)) == 1


def test_outbox_reuses_event_identity_after_failed_delivery(harness):
    _outing(harness, 2, joined=1)
    outbox = OutingOutbox(harness.sessions, clock=lambda: NOW)
    consumed = []

    def miss_ack(recipient, payload):
        consumed.append((recipient, json.loads(payload)))
        raise TimeoutError

    with pytest.raises(TimeoutError):
        outbox.deliver_next(miss_ack)
    assert outbox.deliver_next(lambda recipient, payload: consumed.append((recipient, json.loads(payload))))
    assert consumed[0] == consumed[1]
    recipient, event = consumed[1]
    assert recipient == "person-1"
    assert event["kind"] == "invited"
    assert not outbox.deliver_next(miss_ack)


def test_blocked_invitee_is_hidden_and_removed_from_new_ranking(harness):
    path = _outing(harness, 3, joined=2)
    source = harness.relationships.by_user
    source["host"].blocked_ids.add("person-2")
    source["person-2"] = Relationships(friend_ids=set(), blocked_ids={"host"})
    _call(harness, "POST", path + "/membership", "person-2", {"status": "joined"}, status=404)
    _call(harness, "GET", path, "person-2", status=404)
    assert _call(harness, "GET", "", "person-2") == []

    _call(
        harness,
        "POST",
        path + "/membership",
        "person-1",
        {"status": "joined", "useTasteProfile": True, "preferences": ["quiet"]},
    )
    source["host"].blocked_ids.add("person-1")
    source["person-1"] = Relationships(friend_ids=set(), blocked_ids={"host"})
    opened = _call(harness, "POST", path + "/rounds", "host", {})
    assert opened["joinedCount"] == 1
    assert opened["consentedCount"] == 0
    assert opened["round"] is None
    assert harness.taste.requested_authors == []


def test_ballot_change_while_revalidating_winner_requires_a_new_draw(harness, monkeypatch):
    path = _outing(harness, 2)
    _call(harness, "POST", path + "/rounds", "host", {})
    ballot = path + "/rounds/1/ballot"
    _call(harness, "PUT", ballot, "host", {"optionIds": ["a", "b"]})
    _call(harness, "PUT", ballot, "person-1", {"optionIds": ["a", "b"]})
    checking = Event()
    changed = Event()
    ranker = harness.app.state.outing_service._ranking
    verify = ranker.still_eligible

    def pause_check(*args):
        checking.set()
        assert changed.wait(timeout=10)
        return verify(*args)

    monkeypatch.setattr(ranker, "still_eligible", pause_check)
    final_path = path + "/rounds/1/finalize"
    with ThreadPoolExecutor(max_workers=1) as worker:
        draw = worker.submit(_call, harness, "POST", final_path, "host", status=409)
        try:
            assert checking.wait(timeout=10)
            _call(harness, "PUT", ballot, "person-1", {"optionIds": ["b"]})
        finally:
            changed.set()
        draw.result(timeout=10)
    assert _call(harness, "POST", final_path, "host")["round"]["result"]["placeId"] == "b"


def test_participants_roster_and_creator_cancel_before_finalization(harness):
    path = _outing(harness, 4, joined=2)
    _call(harness, "POST", path + "/membership", "person-2", {"status": "declined"})
    view = _call(harness, "GET", path, "person-1")
    assert view["cancelled"] is False
    assert view["cancelledAt"] is None
    assert view["participants"] == [
        {"userId": "host", "status": "joined"},
        {"userId": "person-1", "status": "joined"},
        {"userId": "person-2", "status": "declined"},
        {"userId": "person-3", "status": "invited"},
    ]

    # Non-creator and outsider cannot cancel.
    _call(harness, "POST", path + "/cancel", "person-1", status=403)
    _call(harness, "POST", path + "/cancel", "outsider", status=404)

    # Open a voting round, then creator cancels before finalization.
    _call(harness, "POST", path + "/rounds", "host", {})
    cancelled = _call(harness, "POST", path + "/cancel", "host")
    assert cancelled["cancelled"] is True
    assert cancelled["cancelledAt"] is not None
    assert cancelled["round"]["canVote"] is False
    assert cancelled["round"]["canFinalize"] is False

    # Cancel is idempotent for the creator.
    cancelled_again = _call(harness, "POST", path + "/cancel", "host")
    assert cancelled_again["cancelled"] is True
    assert cancelled_again["cancelledAt"] == cancelled["cancelledAt"]

    # Cancelled outings block further mutations.
    _call(harness, "POST", path + "/membership", "person-3", {"status": "joined"}, status=409)
    _call(harness, "POST", path + "/rounds", "host", {}, status=409)
    _call(harness, "PUT", path + "/rounds/1/ballot", "host", {"optionIds": ["a"]}, status=409)
    _call(harness, "POST", path + "/rounds/1/finalize", "host", status=409)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["person-5"]}, status=409)


def test_cannot_cancel_after_finalization(harness):
    path = _outing(harness, 2)
    _call(harness, "POST", path + "/rounds", "host", {})
    _call(harness, "PUT", path + "/rounds/1/ballot", "host", {"optionIds": ["a"]})
    _call(harness, "PUT", path + "/rounds/1/ballot", "person-1", {"optionIds": ["a"]})
    _call(harness, "POST", path + "/rounds/1/finalize", "host")
    _call(harness, "POST", path + "/cancel", "host", status=409)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["person-2"]}, status=409)


def test_creator_can_invite_additional_unblocked_friends_only(harness):
    path = _outing(harness, 3, joined=2)
    # Non-creator cannot invite.
    _call(harness, "POST", path + "/invitees", "person-1", {"inviteeIds": ["person-4"]}, status=403)
    # Rejects self, duplicates, non-friends, blocked users, and already-invited members.
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["host"]}, status=400)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["person-4", "person-4"]}, status=400)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["stranger"]}, status=400)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["blocked"]}, status=400)
    _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["person-1"]}, status=409)

    updated = _call(harness, "POST", path + "/invitees", "host", {"inviteeIds": ["person-5", "person-4"]})
    assert updated["invitedCount"] == 4
    assert updated["participants"] == [
        {"userId": "host", "status": "joined"},
        {"userId": "person-1", "status": "joined"},
        {"userId": "person-2", "status": "invited"},
        {"userId": "person-4", "status": "invited"},
        {"userId": "person-5", "status": "invited"},
    ]

    # Newly invited friends can view and join, and received an 'invited' notification outbox entry.
    joined = _call(harness, "POST", path + "/membership", "person-4", {"status": "joined"})
    assert joined["memberStatus"] == "joined"
    assert joined["joinedCount"] == 3
    with harness.sessions() as session:
        invited_recipients = set(
            session.scalars(select(OutingNotification.recipient_id).where(OutingNotification.kind == "invited")).all()
        )
        assert {"person-1", "person-2", "person-4", "person-5"} == invited_recipients
