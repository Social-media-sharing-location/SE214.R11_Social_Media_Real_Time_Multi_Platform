"""Create scripted model replies for provider tests."""

from app.llm.base import Message, Reply, Usage


def answer(text: str) -> Reply:
    return Reply("fake-v1", Message("assistant", text), Usage(25, 10))
