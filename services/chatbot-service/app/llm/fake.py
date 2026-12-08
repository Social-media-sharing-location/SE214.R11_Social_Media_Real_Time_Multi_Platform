"""LLM · scripted Strategy · supply deterministic replies in tests."""

from collections import deque
from collections.abc import Iterable

from app.llm.base import Message, ProviderError, Reply, ToolSpec


class FakeChat:
    def __init__(self, replies: Iterable[Reply | ProviderError]) -> None:
        self._replies = deque(replies)
        self.requests: list[tuple[list[Message], list[ToolSpec]]] = []

    async def chat(self, messages: list[Message], tools: list[ToolSpec]) -> Reply:
        self.requests.append((list(messages), list(tools)))
        reply = self._replies.popleft()
        if isinstance(reply, ProviderError):
            raise reply
        return reply
