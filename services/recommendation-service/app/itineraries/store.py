"""Saved itinerary persistence.

Bước 1: Scope reads and writes to the caller.
Bước 2: Lock the owner quota on create and the itinerary row on edits.
Bước 3: Commit the complete itinerary in one transaction.
"""

from collections.abc import Iterator
from contextlib import contextmanager
from uuid import UUID

from sqlalchemy import func, select
from sqlalchemy.orm import Session

from app.db import SessionFactory
from app.errors import ApiError, NotFoundError
from app.models import SavedItinerary

_LIMIT = 50


class ItineraryStore:
    def __init__(self, sessions: SessionFactory) -> None:
        self._sessions = sessions

    @staticmethod
    def _find(session: Session, owner: str, itinerary_id: UUID, *, lock: bool = False) -> SavedItinerary:
        # BR-09: An unknown ID and a different owner's ID have the same result.
        query = select(SavedItinerary).where(SavedItinerary.id == itinerary_id, SavedItinerary.owner_id == owner)
        row = session.scalar(query.with_for_update() if lock else query)
        if row is None:
            raise NotFoundError("Không tìm thấy lịch trình.")
        return row

    def get(self, owner: str, itinerary_id: UUID) -> SavedItinerary:
        with self._sessions() as session:
            return self._find(session, owner, itinerary_id)

    def list(self, owner: str, limit: int, offset: int) -> list[SavedItinerary]:
        with self._sessions() as session:
            query = (
                select(SavedItinerary)
                .where(SavedItinerary.owner_id == owner)
                .order_by(SavedItinerary.created_at.desc(), SavedItinerary.id.desc())
                .limit(limit)
                .offset(offset)
            )
            return list(session.scalars(query))

    def create(self, row: SavedItinerary) -> None:
        with self._sessions() as session, session.begin():
            # Also works for a caller's first save: the transaction lock does not depend on an existing row.
            # For example, at 49 rows, one creator reaches 50 before the next creator counts and gets 409.
            key = func.hashtextextended(f"saved-itinerary:{row.owner_id}", 0)
            session.execute(select(func.pg_advisory_xact_lock(key)))
            count = session.scalar(
                select(func.count()).select_from(SavedItinerary).where(SavedItinerary.owner_id == row.owner_id)
            )
            if count is not None and count >= _LIMIT:
                raise ApiError(409, "Bạn chỉ có thể lưu tối đa 50 lịch trình.")
            session.add(row)

    @contextmanager
    def edit(self, owner: str, itinerary_id: UUID) -> Iterator[SavedItinerary]:
        with self._sessions() as session, session.begin():
            yield self._find(session, owner, itinerary_id, lock=True)

    def delete(self, owner: str, itinerary_id: UUID) -> None:
        with self._sessions() as session, session.begin():
            session.delete(self._find(session, owner, itinerary_id, lock=True))
