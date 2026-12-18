"""LLM · Decorators · wrap each chat call with retry, fallback and usage logging."""

import asyncio
import logging
from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import aclosing
from dataclasses import replace

from app.llm.base import ChatModel, Message, ProviderError, Reply, StreamEvent, StreamState, ToolSpec

log = logging.getLogger(__name__)
MAX_RETRY_WAIT = 8
TOTAL_RETRY_WAIT = 15


class Retry:
    def __init__(
        self,
        model: ChatModel,
        *,
        attempts: int = 3,
        delay: float = 1,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        self._model = model
        self._attempts = max(1, attempts)
        self._delay = delay
        self._sleep = sleep

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        async def once():
            yield await self._model.chat(messages, tools)

        async with aclosing(self._retry(once, StreamState())) as events:
            async for event in events:
                if isinstance(event, Reply):
                    return event
        raise ProviderError()

    def stream(self, messages: list[Message], tools: list[ToolSpec], state: StreamState) -> AsyncIterator[StreamEvent]:
        return self._retry(lambda: self._model.stream(messages, tools, state), state)

    async def _retry(
        self, run: Callable[[], AsyncIterator[StreamEvent]], state: StreamState
    ) -> AsyncIterator[StreamEvent]:
        remaining_wait = TOTAL_RETRY_WAIT
        for attempt in range(self._attempts):
            try:
                async with aclosing(run()) as events:
                    async for event in events:
                        yield event
                return
            except ProviderError as failure:
                if state.released or not failure.transient or remaining_wait <= 0 or attempt + 1 == self._attempts:
                    raise
                delay = failure.retry_after
                if delay is None:
                    delay = self._delay * 2**attempt
                # A provider-directed wait still has to fit the per-retry and total wait budgets.
                wait = min(delay, MAX_RETRY_WAIT, remaining_wait)
                await self._sleep(wait)
                remaining_wait -= wait
                yield None


class Fallback:
    def __init__(self, primary: ChatModel, secondary: ChatModel) -> None:
        self._primary = primary
        self._secondary = secondary

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        # Stay with the secondary if it already issued a tool call. The primary may require its own signed calls.
        if not any(message.from_fallback for message in messages):
            try:
                return await self._primary.chat(messages, tools)
            except ProviderError:
                pass
        reply = await self._secondary.chat(messages, tools)
        return replace(reply, message=replace(reply.message, from_fallback=True))

    async def stream(
        self, messages: list[Message], tools: list[ToolSpec], state: StreamState
    ) -> AsyncIterator[StreamEvent]:
        if not any(message.from_fallback for message in messages):
            try:
                async with aclosing(self._primary.stream(messages, tools, state)) as events:
                    async for event in events:
                        yield event
                return
            except ProviderError:
                if state.released:
                    raise
                yield None
        async with aclosing(self._secondary.stream(messages, tools, state)) as events:
            async for event in events:
                if isinstance(event, Reply):
                    event = replace(event, message=replace(event.message, from_fallback=True))
                yield event


class CostTracking:
    def __init__(self, model: ChatModel, prices: dict[str, tuple[float, float]]) -> None:
        self._model = model
        self._prices = prices

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        reply = await self._model.chat(messages, tools)
        self._record(reply)
        return reply

    async def stream(
        self, messages: list[Message], tools: list[ToolSpec], state: StreamState
    ) -> AsyncIterator[StreamEvent]:
        async with aclosing(self._model.stream(messages, tools, state)) as events:
            async for event in events:
                if isinstance(event, Reply):
                    self._record(event)
                yield event

    def _record(self, reply: Reply) -> None:
        prompt, completion = reply.usage.prompt_tokens, reply.usage.completion_tokens
        price = self._prices.get(reply.model)
        # Provider rates are USD per million tokens and differ for prompt and completion.
        cost = "unknown" if price is None else f"{(prompt * price[0] + completion * price[1]) / 1_000_000:.8f}"
        # NFR-06: model and counts only. Messages, tool arguments/results and provider errors can contain private data.
        log.info(
            "model=%s prompt_tokens=%d completion_tokens=%d estimated_cost_usd=%s",
            reply.model,
            prompt,
            completion,
            cost,
        )
