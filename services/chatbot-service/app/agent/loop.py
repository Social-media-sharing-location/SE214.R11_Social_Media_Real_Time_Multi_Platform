"""Agent · orchestration · run one bounded place-discovery turn.

Bước 1 Assemble server instructions, sanitized history and the new question.
Bước 2 Check the budget and ask the chat Strategy to answer or pick tools.
Bước 3 Execute validated Commands, emit structured results and append tool-result messages.
Bước 4 Validate the final text through the output chain before returning it to the SSE route.
"""

from collections.abc import AsyncIterator

from app.agent.events import ProgressEvent
from app.agent.prompts import SYSTEM_PROMPT
from app.llm.base import ChatModel, Message
from app.quota.budget import TurnBudget
from app.safety.chain import Chain
from app.safety.output_filters import Output
from app.tools.base import ToolRegistry, ToolResult

MAX_STEPS = 4
MAX_CALLS_PER_STEP = 4


class Agent:
    def __init__(self, model: ChatModel, tools: ToolRegistry, safety: Chain[Output]) -> None:
        self._model = model
        self._tools = tools
        self._safety = safety

    async def run(
        self, caller: str, question: str, history: list[Message], budget: TurnBudget
    ) -> AsyncIterator[ProgressEvent | str]:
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
                    result = await self._tools.execute(call, caller)
                messages.append(Message("tool", result.model_text(), tool_call=call))
                if result.error is None:
                    results.append(result)
                    yield ProgressEvent(result.kind, {"places": [place.payload() for place in result.places]})

        output = Output(question, answer, results)
        await self._safety.run(output)
        yield output.answer
