"""Agent · orchestration · run one bounded place-discovery turn.

Bước 1: Check the question and assemble the system instructions and history.
Bước 2: Check the budget, call the model and validate its streamed prose.
Bước 3: Execute validated Commands and emit structured results.
Bước 4: Complete a standalone itinerary or pass tool results back to the model.
"""

import asyncio
import json
from collections.abc import AsyncIterator
from contextlib import aclosing
from dataclasses import replace

from anyio import CancelScope

from app.agent.events import ProgressEvent
from app.agent.itinerary_answer import itinerary_answer
from app.agent.location_answer import asks_for_more_than_location, location_answer, location_denied_answer
from app.agent.prompts import system_prompt
from app.llm.base import ChatModel, Message, ProviderError, Reply, StreamState, ToolCall
from app.quota.budget import TurnBudget
from app.safety.chain import Chain
from app.safety.guardrails import check_input_guardrail, is_vietnamese
from app.safety.output_filters import Output
from app.safety.streaming import StreamingOutput
from app.tools.base import ToolContext, ToolRegistry, ToolResult
from app.tools.itinerary_result import ItineraryResult
from app.tools.itinerary_route import Coordinates
from app.tools.my_location import MyLocationResult
from app.tools.my_recommendations import infer_category_from_question

MAX_STEPS = 4
MAX_CALLS_PER_STEP = 4
_ENGLISH_TOOL_STATUS = {
    "search_places": "Finding places...",
    "place_details": "Checking place details...",
    "my_recommendations": "Finding recommendations for you...",
    "friends_reviews": "Finding places your friends rated highly...",
    "my_reviews": "Reading your reviews...",
    "my_location": "Checking your location...",
    "compare_places": "Comparing places...",
    "plan_itinerary": "Planning your outing...",
}


def _inject_recommendation_category(call: ToolCall, inferred_category: str | None) -> ToolCall:
    if call.name != "my_recommendations" or inferred_category is None:
        return call
    if isinstance(call.arguments, dict):
        if call.arguments.get("categoryId"):
            return call
        return replace(call, arguments={**call.arguments, "categoryId": inferred_category})
    if isinstance(call.arguments, str):
        try:
            parsed = json.loads(call.arguments)
        except ValueError:
            return call
        if not isinstance(parsed, dict) or parsed.get("categoryId"):
            return call
        return replace(call, arguments=json.dumps({**parsed, "categoryId": inferred_category}))
    return call


class Agent:
    def __init__(self, model: ChatModel, tools: ToolRegistry, safety: Chain[Output]) -> None:
        self._model = model
        self._tools = tools
        self._safety = safety

    async def run(
        self,
        caller: str,
        question: str,
        history: list[Message],
        budget: TurnBudget,
        *,
        location: Coordinates | None = None,
        location_denied: bool = False,
    ) -> AsyncIterator[ProgressEvent | str]:
        # Bước 1: Apply the existing input guardrails before preparing any model messages.
        if (refusal := check_input_guardrail(question)) is not None:
            yield refusal
            return
        inferred_category = infer_category_from_question(question)
        vietnamese = is_vietnamese(question)
        context = ToolContext(caller, location, vietnamese=vietnamese, location_denied=location_denied)
        messages = [
            Message("system", system_prompt(vietnamese=vietnamese, has_location=location is not None)),
            *history,
            Message("user", question),
        ]
        specs = self._tools.specs
        results: list[ToolResult] = []
        separator = ""
        for step in range(MAX_STEPS + 1):
            # Bước 2: A previous model step may have spent the remaining allowance.
            budget.check()
            step_specs = specs if step < MAX_STEPS else []
            state = StreamState()
            output = StreamingOutput(question, results, self._safety)
            async with aclosing(self._model.stream(messages, step_specs, state)) as stream:
                async for event in stream:
                    if isinstance(event, Reply):
                        reply = event
                        break
                    if event is None:
                        output.reset()
                    elif delta := await output.push(event):
                        state.released = True
                        yield separator + delta
                        separator = ""
                else:
                    raise ProviderError("AI stream ended without a reply")

            budget.usage += reply.usage
            message = reply.message
            if message.calls and step == MAX_STEPS:
                raise ProviderError("AI returned unexpected function calls")
            if (not message.calls or state.released) and (
                delta := await output.finish(
                    message.text, truncated=reply.finish_reason == "MAX_TOKENS", preamble=bool(message.calls)
                )
            ):
                yield separator + delta
            if not message.calls:
                return
            if state.released:
                separator = "\n\n"

            # Bước 3: Run the tools in parallel and keep their original call order.
            messages.append(message)
            calls = message.calls[:MAX_CALLS_PER_STEP]
            for call in calls:
                if status := self._tools.status(call.name):
                    yield ProgressEvent(
                        "status", {"message": status if vietnamese else _ENGLISH_TOOL_STATUS.get(call.name, status)}
                    )
            completed = await self._execute_tools(calls, context, inferred_category)
            if any(result.error == "LOCATION_REQUIRED" for result in completed):
                yield ProgressEvent("location_required", {})
                return
            if completed and all(result.error == "LOCATION_UNAVAILABLE" for result in completed):
                # Say how to allow the location instead of letting the model claim it can never read one.
                yield separator + location_denied_answer(vietnamese=vietnamese)
                return
            if (
                len(message.calls) == 1
                and isinstance(location_result := completed[0], MyLocationResult)
                and not asks_for_more_than_location(question)
            ):
                yield ProgressEvent("places", location_result.event_payload())
                yield separator + location_answer(location_result, vietnamese=vietnamese)
                return
            # Bước 4: Finish a successful standalone itinerary with the verified plan.
            if len(message.calls) == 1 and message.calls[0].name == "plan_itinerary":
                result = completed[0]
                if isinstance(result, ItineraryResult) and result.error is None:
                    # FR-14: Structured choices already contain the facts needed for the answer.
                    yield ProgressEvent("itinerary", result.event_payload())
                    yield separator + itinerary_answer(result, vietnamese=vietnamese)
                    return
            completed.extend(ToolResult(error="TOO_MANY_TOOL_CALLS") for _ in message.calls[len(calls) :])
            for call, result in zip(message.calls, completed, strict=True):
                messages.append(Message("tool", result.model_text(), tool_call=call))
                if result.error is None:
                    results.append(result)
                    # With another search in the turn, the cards must answer that search, not show every place nearby.
                    if not isinstance(result, MyLocationResult):
                        yield ProgressEvent(result.kind, result.event_payload())

    async def _execute_tools(
        self, calls: tuple[ToolCall, ...], context: ToolContext, inferred_category: str | None
    ) -> list[ToolResult]:
        tasks = [
            asyncio.create_task(self._tools.execute(_inject_recommendation_category(call, inferred_category), context))
            for call in calls
        ]
        try:
            # Gather preserves call order for Gemini's grouped function responses.
            return await asyncio.gather(*tasks)
        except BaseException:
            for task in tasks:
                if not task.done():
                    task.cancel()
            with CancelScope(shield=True):
                await asyncio.gather(*tasks, return_exceptions=True)
            raise
