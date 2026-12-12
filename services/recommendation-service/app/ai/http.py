"""Helpers shared by the vendor adapters."""

import logging
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime
from math import isfinite
from random import uniform
from threading import BoundedSemaphore
from time import monotonic, sleep
from typing import Any

import httpx

from app.ai.base import AiProviderError
from app.config import Settings

logger = logging.getLogger(__name__)
RETRYABLE_STATUSES = {429, 500, 502, 503, 504}
RETRY_BUDGET_SECONDS = 17.5


class AiHttpClient(httpx.Client):
    """The shared vendor client. It also carries the process-wide cap on simultaneous vendor calls.

    The adapters are synchronous and run on worker threads (FastAPI's threadpool, the outing ``ThreadPoolExecutor``),
    so the cap is a ``threading.BoundedSemaphore``. Free-tier vendors answer a burst with 429s, and every 429 burns
    retry budget, so queueing callers here is cheaper than retrying them against the vendor.
    """

    def __init__(self, *, max_concurrent_calls: int, **kwargs: Any) -> None:
        super().__init__(**kwargs)
        self.call_slots = BoundedSemaphore(max_concurrent_calls)


def make_client(settings: Settings) -> AiHttpClient:
    """Create the shared vendor client with configurable HTTPX phase timeouts and concurrency cap."""
    timeout = httpx.Timeout(settings.ai_read_timeout, connect=settings.ai_connect_timeout)
    return AiHttpClient(timeout=timeout, max_concurrent_calls=settings.ai_max_concurrent_calls)


def post_json(client: httpx.Client, vendor: str, url: str, headers: dict[str, str], body: dict[str, Any]) -> Any:
    """Return parsed JSON or raise a payload-free ``AiProviderError``."""
    # 1. Set the retry deadline, wait for a free call slot, then POST within the remaining budget and parse the reply.
    # 2. Retry transport failures, throttling and selected 5xx responses because they can clear on their own.
    # 3. Log and back off (releasing the slot meanwhile) only when another attempt fits. Otherwise wrap the failure.
    # Three typical 5 s attempts plus backoff and jitter fit in 17 s. The 17.5 s budget
    # tightens later connect/read limits and leaves headroom before the frontend's 20 s abort.
    deadline = monotonic() + RETRY_BUDGET_SECONDS
    for attempt in range(1, 4):
        try:
            with _call_slot(client, vendor, deadline) as remaining:
                timeout = _attempt_timeout(client.timeout, remaining)
                with client.stream("POST", url, headers=headers, json=body, timeout=timeout) as response:
                    response.raise_for_status()
                    response.read()
                    return response.json()
        except (httpx.HTTPError, ValueError) as failure:
            last_failure = failure
            if attempt == 3:
                break

            retry_after = None
            if isinstance(failure, httpx.HTTPStatusError) and failure.response.status_code in RETRYABLE_STATUSES:
                reason = str(failure.response.status_code)
                retry_after = failure.response.headers.get("Retry-After")
            elif isinstance(failure, httpx.TransportError):  # Includes HTTPX timeouts.
                reason = type(failure).__name__
            else:
                break

            delay = _retry_delay(attempt, retry_after)
            if delay >= deadline - monotonic():
                break
            logger.warning("%s retry attempt %d after %s", vendor, attempt + 1, reason)
            sleep(delay)

    raise AiProviderError(f"{vendor} request failed: {type(last_failure).__name__}") from last_failure


@contextmanager
def _call_slot(client: httpx.Client, vendor: str, deadline: float) -> Iterator[float]:
    """Hold one concurrent-call slot, if the client has a cap, and yield the seconds left until ``deadline``."""
    slots = getattr(client, "call_slots", None)
    if slots is not None and not slots.acquire(timeout=max(0.0, deadline - monotonic())):
        raise AiProviderError(f"{vendor} request failed: no free call slot before the retry budget ended")
    try:
        yield deadline - monotonic()
    finally:
        if slots is not None:
            slots.release()


def _attempt_timeout(configured: httpx.Timeout, remaining: float) -> httpx.Timeout:
    # Allow up to 1 s each for pool acquisition and writing the JSON, then divide the rest
    # between connect and read. HTTPX applies these limits per operation, so a slow
    # response with multiple reads can take longer than the phase budget.
    overhead = min(1.0, remaining / 8)
    pool = min(configured.pool if configured.pool is not None else overhead, overhead)
    write = min(configured.write if configured.write is not None else overhead, overhead)
    io_budget = remaining - pool - write
    connect = min(configured.connect if configured.connect is not None else io_budget, io_budget / 3)
    read_budget = io_budget - connect
    read = min(configured.read if configured.read is not None else read_budget, read_budget)
    return httpx.Timeout(connect=connect, read=read, write=write, pool=pool)


def _retry_delay(attempt: int, retry_after: str | None) -> float:
    """Seconds to wait before the next attempt: the vendor's Retry-After when given, else exponential backoff."""
    # Backoff doubles per attempt (0.5 s, 1 s, ...) plus up to 0.25 s of jitter so parallel callers do not sync up.
    delay = 0.5 * 2 ** (attempt - 1) + uniform(0, 0.25)
    # The vendor knows when its quota resets, so honour a longer Retry-After. The caller compares the result with the
    # remaining budget and gives up instead of sleeping past it.
    return max(delay, _retry_after_seconds(retry_after))


def _retry_after_seconds(header: str | None) -> float:
    """Parse Retry-After, which is either delta-seconds ("10") or an HTTP date. Unusable values count as 0."""
    if header is None:
        return 0.0
    try:
        seconds = float(header)
    except ValueError:
        try:
            # "Wed, 21 Oct 2026 07:28:00 GMT" 10 s from now gives 10.
            seconds = (parsedate_to_datetime(header) - datetime.now(UTC)).total_seconds()
        except (TypeError, ValueError):
            return 0.0
    return seconds if isfinite(seconds) and seconds > 0 else 0.0


def embedding_values(values: Any) -> list[float]:
    """Reads the numeric array both vendors return for an embedding."""
    if not isinstance(values, list) or not values:
        raise AiProviderError("Embedding reply had no vector")
    return [float(value) for value in values]
