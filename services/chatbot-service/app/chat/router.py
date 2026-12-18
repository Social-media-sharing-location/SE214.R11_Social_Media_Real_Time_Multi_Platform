"""Chat · HTTP and SSE API · serve one stream per authenticated request.

Bước 1 Read the gateway identity and validate the request envelope.
Bước 2 Admit the turn through the input chain and check that Gemini is configured.
Bước 3 Forward tool progress while the agent runs, accounting for actual usage on exit.
Bước 4 Emit validated answer deltas and done, or a public terminal error code.
"""

import asyncio
import logging
from collections.abc import AsyncIterator
from contextlib import AsyncExitStack, aclosing
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Request
from fastapi.encoders import jsonable_encoder
from fastapi.exception_handlers import request_validation_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse, StreamingResponse
from pydantic import BaseModel, ConfigDict, Field
from redis.exceptions import RedisError

from app.agent.events import ProgressEvent
from app.agent.loop import Agent
from app.chat.events import done_event, encode_event
from app.errors import ChatError, DataUnavailableError, ErrorCode
from app.identity import current_user_id
from app.llm.base import ProviderError
from app.quota.budget import TURN_TIMEOUT_SECONDS
from app.safety.chain import Chain
from app.safety.input_filters import Input

router = APIRouter(prefix="/api/chatbot")
log = logging.getLogger(__name__)


class ViewerLocation(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid", allow_inf_nan=False)

    latitude: float = Field(ge=-90, le=90)
    longitude: float = Field(ge=-180, le=180)


class ChatBody(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    message: str
    history: list[Any] = Field(default_factory=list)
    location: ViewerLocation | None = Field(default=None, repr=False)


async def chat_validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
    errors = exc.errors()
    if any(error["loc"][:2] == ("body", "location") for error in errors):
        # NFR-15: omit the submitted fix. An overflowing number also cannot be encoded in a JSON response.
        errors = [{key: value for key, value in error.items() if key != "input"} for error in errors]
        return JSONResponse(status_code=422, content={"detail": jsonable_encoder(errors)})
    return await request_validation_exception_handler(request, exc)


async def _stream(caller: str, body: ChatBody, inputs: Chain[Input], agent: Agent | None) -> AsyncIterator[str]:
    try:
        if agent is None:
            raise ChatError(ErrorCode.AI_NOT_CONFIGURED)
        async with AsyncExitStack() as resources:
            turn = Input(caller, body.message, body.history, resources)
            await inputs.run(turn)
            assert turn.budget is not None
            location = (body.location.latitude, body.location.longitude) if body.location is not None else None
            async with (
                asyncio.timeout(TURN_TIMEOUT_SECONDS),
                aclosing(agent.run(caller, turn.message, turn.history, turn.budget, location=location)) as events,
            ):
                async for event in events:
                    if isinstance(event, ProgressEvent):
                        yield encode_event(event.name, event.data)
                    else:
                        yield encode_event("delta", {"text": event})
            usage = turn.budget.usage

        yield done_event(usage)
    except ChatError as failure:
        yield encode_event("error", {"code": failure.code})
    except TimeoutError as failure:
        log.warning("Chat turn unavailable (%s, status=%s)", type(failure).__name__, None)
        yield encode_event("error", {"code": ErrorCode.AI_TIMEOUT})
    except ProviderError as failure:
        # NFR-06: upstream exception messages may contain request or review content.
        log.warning("Chat turn unavailable (%s, status=%s)", type(failure).__name__, failure.status_code)
        code = ErrorCode.AI_TIMEOUT if failure.timed_out else ErrorCode.AI_PROVIDER_ERROR
        yield encode_event("error", {"code": code})
    except (RedisError, DataUnavailableError) as failure:
        log.warning("Chat turn unavailable (%s, status=%s)", type(failure).__name__, None)
        yield encode_event("error", {"code": ErrorCode.SERVICE_UNAVAILABLE})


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
