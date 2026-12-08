"""PostgreSQL adapter for AI profile caching and coordinate-free feedback (NFR-15)."""

from dataclasses import asdict, dataclass
from datetime import datetime
from typing import Literal

from sqlalchemy import delete, select
from sqlalchemy.dialects.postgresql import insert

from app.db import SessionFactory
from app.models import (
    CanonicalAspect,
    PlaceAiProfile,
    RecommendationDismissal,
    RecommendationEvent,
    RecommendationSavedPlace,
)
from app.recommendations.domain import Aspect, PlaceProfile


@dataclass(frozen=True)
class CachedProfile:
    fingerprint: str
    profile: PlaceProfile
    complete: bool


@dataclass(frozen=True)
class Interaction:
    place_id: str
    type: Literal["impression", "click", "dismiss", "save"]
    position: int | None


class RecommendationStore:
    def __init__(self, sessions: SessionFactory) -> None:
        self._sessions = sessions

    def canonical_keys(self, labels: set[str]) -> dict[str, str]:
        with self._sessions() as session:
            rows = session.execute(
                select(CanonicalAspect.normalized_label, CanonicalAspect.aspect_key).where(
                    CanonicalAspect.normalized_label.in_(labels)
                )
            )
            return {label: key for label, key in rows}

    def canonical_labels(self, keys: set[str]) -> dict[str, str]:
        if not keys:
            return {}
        with self._sessions() as session:
            rows = session.execute(
                select(CanonicalAspect.aspect_key, CanonicalAspect.label).where(CanonicalAspect.aspect_key.in_(keys))
            )
            return dict(rows.tuples().all())

    def profiles(self, place_ids: set[str]) -> dict[str, CachedProfile]:
        if not place_ids:
            return {}
        with self._sessions() as session:
            rows = session.scalars(select(PlaceAiProfile).where(PlaceAiProfile.place_id.in_(place_ids)))
            return {
                row.place_id: CachedProfile(
                    row.content_fingerprint,
                    PlaceProfile({key: Aspect(**aspect) for key, aspect in row.aspects.items()}, row.vector),
                    row.complete,
                )
                for row in rows
            }

    def save_profiles(self, profiles: dict[str, CachedProfile], started_at: datetime) -> None:
        if not profiles:
            return
        with self._sessions() as session, session.begin():
            values = [
                {
                    "place_id": place_id,
                    "content_fingerprint": cached.fingerprint,
                    "aspects": {key: asdict(value) for key, value in cached.profile.aspects.items()},
                    "vector": cached.profile.vector,
                    "complete": cached.complete,
                    "updated_at": started_at,
                }
                for place_id, cached in sorted(profiles.items())
            ]
            statement = insert(PlaceAiProfile)
            session.execute(
                statement.on_conflict_do_update(
                    index_elements=[PlaceAiProfile.place_id],
                    set_={column: statement.excluded[column] for column in values[0] if column != "place_id"},
                    # A slower request must never overwrite the result of a newer input snapshot.
                    where=PlaceAiProfile.updated_at <= statement.excluded.updated_at,
                ),
                values,
            )

    def dismissed(self, user_id: str) -> set[str]:
        with self._sessions() as session:
            query = select(RecommendationDismissal.place_id).where(RecommendationDismissal.user_id == user_id)
            return set(session.scalars(query))

    def dismiss(self, user_id: str, event: Interaction, at: datetime, model_version: str) -> None:
        with self._sessions() as session, session.begin():
            inserted = session.scalar(
                insert(RecommendationDismissal)
                .values(user_id=user_id, place_id=event.place_id, at=at)
                .on_conflict_do_nothing()
                .returning(RecommendationDismissal.place_id)
            )
            if inserted is not None:  # atomic with the first dismissal, including concurrent retries
                session.add(self._event(user_id, event, at, model_version))

    def undo_dismissal(self, user_id: str, place_id: str) -> None:
        with self._sessions() as session, session.begin():
            session.execute(delete(RecommendationDismissal).filter_by(user_id=user_id, place_id=place_id))

    def saved(self, user_id: str) -> dict[str, datetime]:
        with self._sessions() as session:
            query = (
                select(RecommendationSavedPlace.place_id, RecommendationSavedPlace.saved_at)
                .where(RecommendationSavedPlace.user_id == user_id)
                .order_by(RecommendationSavedPlace.saved_at.desc(), RecommendationSavedPlace.place_id)
            )
            return {place_id: saved_at for place_id, saved_at in session.execute(query)}

    def save(self, user_id: str, place_id: str, at: datetime, model_version: str) -> None:
        with self._sessions() as session, session.begin():
            inserted = session.scalar(
                insert(RecommendationSavedPlace)
                .values(user_id=user_id, place_id=place_id, saved_at=at)
                .on_conflict_do_nothing()
                .returning(RecommendationSavedPlace.place_id)
            )
            if inserted is not None:
                # The same transaction creates the bookmark and its learning signal, once per successful save.
                session.add(self._event(user_id, Interaction(place_id, "save", None), at, model_version))

    def unsave(self, user_id: str, place_id: str) -> None:
        with self._sessions() as session, session.begin():
            session.execute(delete(RecommendationSavedPlace).filter_by(user_id=user_id, place_id=place_id))

    def record(self, user_id: str, events: list[Interaction], at: datetime, model_version: str) -> None:
        with self._sessions() as session, session.begin():
            session.add_all(self._event(user_id, event, at, model_version) for event in events)

    @staticmethod
    def _event(user_id: str, event: Interaction, at: datetime, model_version: str) -> RecommendationEvent:
        return RecommendationEvent(
            user_id=user_id,
            place_id=event.place_id,
            type=event.type,
            position=event.position,
            at=at,
            model_version=model_version,
        )
