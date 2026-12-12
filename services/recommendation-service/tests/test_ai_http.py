import json
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from datetime import UTC, datetime, timedelta
from email.utils import format_datetime
from unittest.mock import Mock

import httpx
import pytest
import respx

from app.ai import http
from app.ai.base import AiProviderError
from app.config import Settings

URL = "https://vendor.invalid/chat"
KEY = "private-api-key"
REVIEW = "private-review-content"
REPLY = {"answer": "ok"}


@pytest.fixture
def sleep(monkeypatch):
    mock = Mock()
    monkeypatch.setattr(http, "sleep", mock)
    return mock


@pytest.fixture
def call_vendor():
    with ExitStack() as stack:

        def call(*results):
            handler = Mock(side_effect=results)
            client = stack.enter_context(httpx.Client(transport=httpx.MockTransport(handler)))
            return handler, lambda: http.post_json(client, "Gemini", URL, {"x-goog-api-key": KEY}, {"review": REVIEW})

        yield call


def test_two_overload_responses_then_success(call_vendor, sleep):
    handler, post = call_vendor(httpx.Response(503), httpx.Response(503), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert handler.call_count == 3
    first, second = [call.args[0] for call in sleep.call_args_list]
    assert 0.5 <= first <= 0.75
    assert 1.0 <= second <= 1.25


def test_exhausted_retries_raise_from_last_failure(call_vendor, sleep):
    last_response = httpx.Response(503, text=REVIEW)
    handler, post = call_vendor(httpx.Response(503), httpx.Response(503), last_response)

    with pytest.raises(AiProviderError, match=r"^Gemini request failed: HTTPStatusError$") as error:
        post()

    assert isinstance(error.value.__cause__, httpx.HTTPStatusError)
    assert error.value.__cause__.response is last_response
    assert handler.call_count == 3
    assert sleep.call_count == 2


@pytest.mark.parametrize("status", [400, 401, 403, 404])
def test_permanent_http_errors_do_not_retry(call_vendor, sleep, status):
    handler, post = call_vendor(httpx.Response(status))

    with pytest.raises(AiProviderError, match=r"^Gemini request failed: HTTPStatusError$"):
        post()

    assert handler.call_count == 1
    sleep.assert_not_called()


def test_invalid_json_does_not_retry(call_vendor, sleep):
    handler, post = call_vendor(httpx.Response(200, text="not json"))

    with pytest.raises(AiProviderError, match=r"^Gemini request failed: JSONDecodeError$") as error:
        post()

    assert isinstance(error.value.__cause__, json.JSONDecodeError)
    assert handler.call_count == 1
    sleep.assert_not_called()


@pytest.mark.parametrize("exception", [httpx.ReadTimeout, httpx.ConnectError])
def test_transport_failure_then_success(call_vendor, sleep, exception):
    handler, post = call_vendor(exception(REVIEW), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert handler.call_count == 2
    sleep.assert_called_once()


@pytest.mark.parametrize("status", [429, 500, 502, 503, 504])
def test_retry_after_longer_than_backoff_is_honored_within_budget(call_vendor, sleep, status):
    handler, post = call_vendor(httpx.Response(status, headers={"Retry-After": "10"}), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert handler.call_count == 2
    sleep.assert_called_once_with(10.0)


def test_retry_after_shorter_than_backoff_keeps_the_backoff(call_vendor, sleep):
    _, post = call_vendor(httpx.Response(429, headers={"Retry-After": "0.1"}), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert 0.5 <= sleep.call_args.args[0] <= 0.75


def test_retry_after_http_date_is_honored(call_vendor, sleep):
    when = format_datetime(datetime.now(UTC) + timedelta(seconds=6), usegmt=True)
    _, post = call_vendor(httpx.Response(429, headers={"Retry-After": when}), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert 4.0 <= sleep.call_args.args[0] <= 6.0  # the header has whole-second resolution


@pytest.mark.parametrize("header", ["soon", "-5", "nan", "inf", "Wed, 21 Oct 2015 07:28:00 GMT"])
def test_unusable_retry_after_falls_back_to_backoff(call_vendor, sleep, header):
    _, post = call_vendor(httpx.Response(429, headers={"Retry-After": header}), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert 0.5 <= sleep.call_args.args[0] <= 0.75


def test_retry_after_beyond_the_budget_fails_without_sleeping(call_vendor, sleep):
    handler, post = call_vendor(httpx.Response(429, headers={"Retry-After": "3600"}), httpx.Response(200, json=REPLY))

    with pytest.raises(AiProviderError, match=r"^Gemini request failed: HTTPStatusError$"):
        post()

    assert handler.call_count == 1
    sleep.assert_not_called()


@respx.mock
def test_429_with_retry_after_then_success_through_respx(sleep):
    route = respx.post(URL).mock(
        side_effect=[httpx.Response(429, headers={"Retry-After": "3"}), httpx.Response(200, json=REPLY)]
    )
    with http.make_client(Settings()) as client:
        assert http.post_json(client, "Gemini", URL, {}, {}) == REPLY

    assert route.call_count == 2
    sleep.assert_called_once_with(3.0)


def test_backoff_doubles_per_attempt():
    first, second = http._retry_delay(1, None), http._retry_delay(2, None)
    assert 0.5 <= first <= 0.75
    assert 1.0 <= second <= 1.25


@pytest.mark.parametrize("limit", [1, 3])
@respx.mock
def test_concurrent_calls_never_exceed_the_limit(limit):
    active, peak, lock = 0, 0, threading.Lock()

    def slow_vendor(request):
        nonlocal active, peak
        with lock:
            active += 1
            peak = max(peak, active)
        time.sleep(0.05)
        with lock:
            active -= 1
        return httpx.Response(200, json=REPLY)

    respx.post(URL).mock(side_effect=slow_vendor)
    with (
        http.make_client(Settings(ai_max_concurrent_calls=limit)) as client,
        ThreadPoolExecutor(max_workers=8) as callers,
    ):
        results = list(callers.map(lambda _: http.post_json(client, "Gemini", URL, {}, {}), range(12)))

    assert results == [REPLY] * 12
    assert peak == limit


def test_slot_is_released_after_a_failure_and_while_backing_off(sleep):
    handler = Mock(side_effect=[httpx.Response(503), httpx.Response(200, json=REPLY)])
    with http.AiHttpClient(max_concurrent_calls=1, transport=httpx.MockTransport(handler)) as client:
        assert http.post_json(client, "Gemini", URL, {}, {}) == REPLY
        # Both attempts finished, so the single slot must be free again.
        assert client.call_slots.acquire(blocking=False)


def test_no_free_slot_before_the_budget_ends_raises_the_existing_error(monkeypatch):
    monkeypatch.setattr(http, "RETRY_BUDGET_SECONDS", 0.05)
    handler = Mock(return_value=httpx.Response(200, json=REPLY))
    with http.AiHttpClient(max_concurrent_calls=1, transport=httpx.MockTransport(handler)) as client:
        assert client.call_slots.acquire(blocking=False)  # another caller holds the only slot
        with pytest.raises(AiProviderError, match=r"^Gemini request failed: no free call slot"):
            http.post_json(client, "Gemini", URL, {}, {})

    handler.assert_not_called()


def test_concurrency_limit_default_and_environment_override(monkeypatch):
    monkeypatch.delenv("AI_MAX_CONCURRENT_CALLS", raising=False)
    assert Settings().ai_max_concurrent_calls == 4

    monkeypatch.setenv("AI_MAX_CONCURRENT_CALLS", "2")
    assert Settings().ai_max_concurrent_calls == 2


def test_retry_logs_only_vendor_attempt_and_failure_kind(call_vendor, sleep, caplog):
    _, post = call_vendor(httpx.Response(503, text=REVIEW), httpx.ReadTimeout(REVIEW), httpx.Response(200, json=REPLY))

    assert post() == REPLY
    assert caplog.messages == ["Gemini retry attempt 2 after 503", "Gemini retry attempt 3 after ReadTimeout"]
    assert REVIEW not in caplog.text
    assert KEY not in caplog.text
    assert URL not in caplog.text


def test_retry_shrinks_timeouts_and_stops_when_backoff_will_not_fit(monkeypatch, sleep):
    clock = Mock(side_effect=[0, 0, 9, 11, 17])
    monkeypatch.setattr(http, "monotonic", clock)
    handler = Mock(side_effect=[httpx.ReadTimeout("first"), httpx.Response(503, headers={"Retry-After": "10"})])
    with (
        httpx.Client(transport=httpx.MockTransport(handler), timeout=httpx.Timeout(8.0, connect=5.0)) as client,
        pytest.raises(AiProviderError, match=r"^Gemini request failed: HTTPStatusError$"),
    ):
        http.post_json(client, "Gemini", URL, {}, {})

    first, second = [call.args[0].extensions["timeout"] for call in handler.call_args_list]
    assert first["read"] == 8.0
    assert second["read"] < first["read"]
    assert second["connect"] < first["connect"]
    assert sum(second.values()) <= 6.5
    sleep.assert_called_once()


def test_read_timeout_default_and_environment_override(monkeypatch):
    monkeypatch.delenv("AI_READ_TIMEOUT", raising=False)
    assert Settings().ai_read_timeout == 8.0

    monkeypatch.setenv("AI_READ_TIMEOUT", "6.5")
    with http.make_client(Settings()) as client:
        assert client.timeout.read == 6.5
