"""LLM · Decorators · wrap each chat call with retry, fallback and usage logging."""

import asyncio
import logging
from collections.abc import Awaitable, Callable
from dataclasses import replace

from app.llm.base import ChatModel, Message, ProviderError, Reply, ToolSpec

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
        remaining_wait = TOTAL_RETRY_WAIT
        for attempt in range(self._attempts - 1):
            try:
                return await self._model.chat(messages, tools)
            except ProviderError as failure:
                if not failure.transient or remaining_wait <= 0:
                    raise
                delay = failure.retry_after
                if delay is None:
                    delay = self._delay * 2**attempt
                # A provider-directed wait still has to fit the per-retry and total wait budgets.
                wait = min(delay, MAX_RETRY_WAIT, remaining_wait)
                await self._sleep(wait)
                remaining_wait -= wait
        return await self._model.chat(messages, tools)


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


class CostTracking:
    def __init__(self, model: ChatModel, prices: dict[str, tuple[float, float]]) -> None:
        self._model = model
        self._prices = prices

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        reply = await self._model.chat(messages, tools)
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
        return reply
