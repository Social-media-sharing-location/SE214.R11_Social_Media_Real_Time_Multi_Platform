"""Chat · HTTP and SSE API · serve one stream per authenticated request.

Bước 1 Read the gateway identity and validate the request envelope.
Bước 2 Admit the turn through the input chain and check that Gemini is configured.
Bước 3 Forward tool progress while the agent runs, accounting for actual usage on exit.
Bước 4 Emit validated answer deltas and done, or a public terminal error code. Every failure path ends in `error`.
"""

import asyncio
import logging
from collections.abc import AsyncIterator
from contextlib import AsyncExitStack, aclosing
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, ConfigDict, Field
from redis.exceptions import RedisError

from app.agent.events import ProgressEvent
from app.agent.loop import Agent
from app.chat.events import answer_events, encode_event
from app.errors import ChatError, ErrorCode
from app.identity import current_user_id
from app.llm.base import ProviderError
from app.quota.budget import TURN_TIMEOUT_SECONDS
from app.safety.chain import Chain
from app.safety.input_filters import Input

router = APIRouter(prefix="/api/chatbot")
log = logging.getLogger(__name__)


class ChatBody(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    message: str
    history: list[Any] = Field(default_factory=list)


async def _stream(caller: str, body: ChatBody, inputs: Chain[Input], agent: Agent | None) -> AsyncIterator[str]:
    try:
        if agent is None:
            raise ChatError(ErrorCode.AI_NOT_CONFIGURED)
        async with AsyncExitStack() as resources:
            turn = Input(caller, body.message, body.history, resources)
            await inputs.run(turn)
            assert turn.budget is not None
            answer = ""
            async with (
                asyncio.timeout(TURN_TIMEOUT_SECONDS),
                aclosing(agent.run(caller, turn.message, turn.history, turn.budget)) as events,
            ):
                async for event in events:
                    if isinstance(event, ProgressEvent):
                        yield encode_event(event.name, event.data)
                    else:
                        answer = event
            usage = turn.budget.usage

        for frame in answer_events(answer, usage):
            yield frame
    except ChatError as failure:
        yield encode_event("error", {"code": failure.code})
    except (ProviderError, RedisError, TimeoutError) as failure:
        # NFR-06: upstream exception messages may contain request or review content.
        status = failure.status_code if isinstance(failure, ProviderError) else None
        log.warning("Chat turn unavailable (%s, status=%s)", type(failure).__name__, status)
        yield encode_event("error", {"code": ErrorCode.AI_UNAVAILABLE})
    except Exception as failure:
        # Last resort: a bug in a tool or filter must still end the stream with a terminal frame, never a dropped
        # connection. The AsyncExitStack above has already charged usage and released the lock. NFR-06: log only the
        # exception type, because its message may carry review text.
        log.error("Chat turn crashed (%s)", type(failure).__name__)
        yield encode_event("error", {"code": ErrorCode.AI_UNAVAILABLE})


@router.post(
    "/messages",
    response_class=StreamingResponse,
    responses={
        200: {"content": {"text/event-stream": {"schema": {"type": "string"}}}},
    },
)
async def messages(
    body: ChatBody, caller: Annotated[str, Depends(current_user_id)], request: Request
) -> StreamingResponse:
    return StreamingResponse(
        _stream(caller, body, request.app.state.chat_inputs, request.app.state.chat_agent),
        media_type="text/event-stream",
        headers={"Cache-Control": "private, no-store, no-transform", "X-Accel-Buffering": "no"},
    )
