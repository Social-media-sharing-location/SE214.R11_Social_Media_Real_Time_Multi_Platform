"""Agent · orchestration · run one bounded place-discovery turn.

Bước 1: Check the question and assemble the system instructions and history.
Bước 2: Check the budget, call the model and validate its streamed prose.
Bước 3: Execute validated Commands and emit structured results.
Bước 4: Complete a standalone answer or pass tool results back to the model.
"""

import asyncio
from collections.abc import AsyncIterator
from contextlib import aclosing

from anyio import CancelScope

from app.agent.events import ProgressEvent
from app.agent.prompts import system_prompt
from app.llm.base import ChatModel, Message, ProviderError, Reply, StreamState, ToolCall
from app.quota.budget import TurnBudget
from app.safety.access_refusal import allows_access_retry, starts_with_access_refusal
from app.safety.chain import Chain
from app.safety.guardrails import check_input_guardrail, check_output_guardrail, is_vietnamese
from app.safety.output_filters import Output
from app.safety.streaming import StreamingOutput
from app.safety.text import fold
from app.tools.base import ToolContext, ToolRegistry, ToolResult
from app.tools.itinerary_route import Coordinates

MAX_STEPS = 4
MAX_CALLS_PER_STEP = 4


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
        vietnamese = is_vietnamese(question)
        context = ToolContext(
            caller, location, vietnamese=vietnamese, location_denied=location_denied, question=question
        )
        messages = [
            Message(
                "system",
                system_prompt(vietnamese=vietnamese, guidance=self._tools.guidance, has_location=location is not None),
            ),
            *history,
            Message("user", question),
        ]
        specs = self._tools.specs
        tool_names = tuple(spec.name for spec in specs)
        may_retry_access = allows_access_retry(question)
        argument_attempts: dict[str, int] = {}
        results: list[ToolResult] = []
        separator = ""
        for step in range(MAX_STEPS + 1):
            # Bước 2: A previous model step may have spent the remaining allowance.
            budget.check()
            step_specs = [spec for spec in specs if argument_attempts.get(spec.name, 0) < 2] if step < MAX_STEPS else []
            choice = (self._tools.matching(fold(question)) or None) if step == 0 and may_retry_access else None
            guard_access = step == 0 and may_retry_access and bool(tool_names)
            while True:
                state = StreamState()
                output = StreamingOutput(
                    question,
                    results,
                    self._safety,
                    tool_names=tool_names,
                    hold=starts_with_access_refusal if guard_access else None,
                )
                async with aclosing(self._model.stream(messages, step_specs, state, choice=choice)) as stream:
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
                if not (
                    guard_access
                    and not state.released
                    and not message.calls
                    and starts_with_access_refusal(message.text)
                ):
                    break
                # Discard the first access denial and spend at most one extra model call, under the same budget.
                budget.check()
                choice = tool_names
                guard_access = False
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
                if status := self._tools.status(call.name, vietnamese):
                    yield ProgressEvent("status", {"message": status})
            completed = await self._execute_tools(calls, context, argument_attempts)
            if any(result.error == "LOCATION_REQUIRED" for result in completed):
                yield ProgressEvent("location_required", {})
                return
            # Bước 4: Standalone results can answer directly from verified data or permission state.
            standalone = len(message.calls) == 1
            if standalone or all(result.error == "LOCATION_UNAVAILABLE" for result in completed):
                result = completed[0]
                if answer := result.final_answer(vietnamese, question):
                    if result.emits_event(standalone=standalone):
                        yield ProgressEvent(result.kind, result.event_payload())
                    yield separator + (check_output_guardrail(question, answer, tool_names) or answer)
                    return
            completed.extend(ToolResult(error="TOO_MANY_TOOL_CALLS") for _ in message.calls[len(calls) :])
            invalid_names = set()
            for call, result in zip(message.calls, completed, strict=True):
                messages.append(Message("tool", result.model_text(), tool_call=call))
                if result.error is None:
                    results.append(result)
                if result.emits_event(standalone=False):
                    yield ProgressEvent(result.kind, result.event_payload())
                if note := result.answer_note(vietnamese):
                    yield separator + (check_output_guardrail(question, note, tool_names) or note)
                    separator = "\n\n"
                if result.argument_issue is not None:
                    invalid_names.add(call.name)
            # Parallel invalid calls count as one failed step. Give their tool one subsequent repair step.
            for name in invalid_names:
                argument_attempts[name] = argument_attempts.get(name, 0) + 1

    async def _execute_tools(
        self, calls: tuple[ToolCall, ...], context: ToolContext, argument_attempts: dict[str, int]
    ) -> list[ToolResult]:
        async def execute(call: ToolCall) -> ToolResult:
            if argument_attempts.get(call.name, 0) >= 2:
                return ToolResult(error="TOOL_ARGUMENT_RETRY_EXHAUSTED")
            return await self._tools.execute(call, context)

        tasks = [asyncio.create_task(execute(call)) for call in calls]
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
