"""A transactional outbox for the platform's SE214-75 notification consumer."""

import json
import logging
from collections.abc import Callable, Iterable
from datetime import datetime
from threading import Event
from uuid import NAMESPACE_URL, uuid5

from sqlalchemy import select
from sqlalchemy.orm import Session

from app.analysis.claims import Clock, utc_now
from app.db import SessionFactory
from app.models import GroupOuting, OutingNotification
from app.outings.schemas import EventKind

log = logging.getLogger(__name__)
TOPIC = "outing-events"
TYPE_HEADER = ("__TypeId__", b"com.socialapp.common.event.OutingEvent")


def queue_notifications(
    session: Session, outing: GroupOuting, recipients: Iterable[str], kind: EventKind, round_number: int, now: datetime
) -> None:
    for recipient in recipients:
        event_id = uuid5(NAMESPACE_URL, json.dumps(["outing", str(outing.id), round_number, recipient, kind]))
        session.add(
            OutingNotification(
                id=event_id,
                outing_id=outing.id,
                recipient_id=recipient,
                round_number=round_number,
                kind=kind,
                occurred_at=now,
                payload={
                    "eventId": str(event_id),
                    "recipientId": recipient,
                    "outingId": str(outing.id),
                    "kind": kind,
                    "occurredAt": now.isoformat(),
                    "actorId": outing.creator_id,
                },
            )
        )


class OutingOutbox:
    def __init__(self, sessions: SessionFactory, clock: Clock = utc_now) -> None:
        self._sessions = sessions
        self._clock = clock

    def deliver_next(self, publish: Callable[[str, bytes], None]) -> bool:
        with self._sessions() as session, session.begin():
            pending = session.scalar(
                select(OutingNotification)
                .where(OutingNotification.sent_at.is_(None))
                .order_by(OutingNotification.occurred_at, OutingNotification.id)
                .limit(1)
                .with_for_update(skip_locked=True)
            )
            if pending is None:
                return False
            # Keep the same event ID if a successful send loses its acknowledgment before this transaction commits.
            publish(pending.recipient_id, json.dumps(pending.payload).encode("utf-8"))
            pending.sent_at = self._clock()
            return True


class OutingNotificationWorker:
    def __init__(self, bootstrap_servers: str, outbox: OutingOutbox) -> None:
        self._servers = [server.strip() for server in bootstrap_servers.split(",") if server.strip()]
        self._outbox = outbox

    def run(self, stop: Event) -> None:
        backoff = 1
        while not stop.is_set():
            try:
                self._connected(stop)
            except Exception as failure:
                log.warning("Outing notification worker will retry in %ss (%s)", backoff, type(failure).__name__)
                stop.wait(backoff)
                backoff = min(30, backoff * 2)

    def _connected(self, stop: Event) -> None:
        from kafka import KafkaProducer

        producer = KafkaProducer(
            bootstrap_servers=self._servers,
            bootstrap_timeout_ms=3000,
            acks="all",
            max_block_ms=5000,
            request_timeout_ms=6000,
            delivery_timeout_ms=10000,
        )
        try:

            def publish(recipient: str, value: bytes) -> None:
                producer.send(TOPIC, key=recipient.encode(), value=value, headers=[TYPE_HEADER]).get(timeout=12)

            while not stop.is_set():
                if not self._outbox.deliver_next(publish):
                    stop.wait(0.5)
        finally:
            producer.close(timeout=1)
