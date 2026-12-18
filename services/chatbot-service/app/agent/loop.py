"""Agent · orchestration · run one bounded place-discovery turn.

Bước 1 Assemble server instructions, sanitized history and the new question.
Bước 2 Check the budget and ask the chat Strategy to answer or pick tools.
Bước 3 Execute validated Commands, emit structured results and append tool-result messages.
Bước 4 Validate the final text through the output chain before returning it to the SSE route.
"""

import json
from collections.abc import AsyncIterator
from dataclasses import replace

from app.agent.events import ProgressEvent
from app.agent.prompts import SYSTEM_PROMPT
from app.llm.base import ChatModel, Message, ToolCall
from app.quota.budget import TurnBudget
from app.safety.chain import Chain
from app.safety.guardrails import check_input_guardrail
from app.safety.output_filters import Output
from app.tools.base import ToolRegistry, ToolResult
from app.tools.my_recommendations import infer_category_from_question

MAX_STEPS = 4
MAX_CALLS_PER_STEP = 4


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
        self, caller: str, question: str, history: list[Message], budget: TurnBudget
    ) -> AsyncIterator[ProgressEvent | str]:
        if (refusal := check_input_guardrail(question)) is not None:
            yield refusal
            return
        inferred_category = infer_category_from_question(question)
        messages = [Message("system", SYSTEM_PROMPT), *history, Message("user", question)]
        specs = self._tools.specs
        results: list[ToolResult] = []
        answer = ""
        for _ in range(MAX_STEPS):
            # A previous model step may have spent the remaining allowance.
            budget.check()
            reply = await self._model.chat(messages, specs)
            budget.usage += reply.usage
            message = reply.message
            if not message.calls:
                answer = message.text.strip()[:4000]
                break
            messages.append(message)
            for index, call in enumerate(message.calls):
                if index >= MAX_CALLS_PER_STEP:
                    result = ToolResult(error="TOO_MANY_TOOL_CALLS")
                else:
                    status = self._tools.status(call.name)
                    if status:
                        yield ProgressEvent("status", {"message": status})
                    effective_call = _inject_recommendation_category(call, inferred_category)
                    result = await self._tools.execute(effective_call, caller)
                messages.append(Message("tool", result.model_text(), tool_call=call))
                if result.error is None:
                    results.append(result)
                    yield ProgressEvent(result.kind, result.event_payload())

        output = Output(question, answer, results)
        await self._safety.run(output)
        yield output.answer
