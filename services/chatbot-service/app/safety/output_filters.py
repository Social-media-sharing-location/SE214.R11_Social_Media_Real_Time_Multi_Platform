"""Safety · output Chain of Responsibility · validate the answer before SSE deltas."""

from dataclasses import dataclass

from app.safety.attribution import review_attribution
from app.safety.chain import Handler
from app.safety.guardrails import check_output_guardrail
from app.safety.links import clean_label, clean_links, linked_paths, place_name_pattern, place_reference
from app.safety.numbers import grounded_answer, verify_numbers
from app.safety.text import remaining_follow_up
from app.tools.base import PlaceFacts, ToolResult


@dataclass
class Output:
    question: str
    answer: str
    results: list[ToolResult]
    blocked: bool = False
    stable_answer: str | None = None

    @property
    def places(self) -> list[PlaceFacts]:
        return list({place.place_id: place for result in self.results for place in result.places}.values())


class ScopeAndLeakGuard(Handler[Output]):
    async def handle(self, context: Output) -> None:
        if (refusal := check_output_guardrail(context.question, context.answer)) is not None:
            context.answer = refusal
            context.blocked = True


class PlaceLinks(Handler[Output]):
    async def handle(self, context: Output) -> None:
        # IDs in client history and guessed slugs grant no link permission this turn.
        context.answer = clean_links(context.answer, {place.link for place in context.places})


class GroundedNumbers(Handler[Output]):
    async def handle(self, context: Output) -> None:
        if context.blocked:
            return
        places = context.places
        answer, lost_context = verify_numbers(context.question, context.answer, places)
        if not lost_context and any(char.isalnum() for char in answer):
            context.answer = answer
            return

        comparison = next((result.places for result in reversed(context.results) if result.kind == "comparison"), [])
        context.stable_answer = ""
        context.answer = grounded_answer(comparison or places[:6])
        if lost_context and (follow_up := remaining_follow_up(answer)):
            context.answer += "\n\n" + follow_up


class PlaceMentions(Handler[Output]):
    async def handle(self, context: Output) -> None:
        if context.blocked:
            return
        # A place mention can disappear during numeric filtering, so check the remaining answer.
        places = context.places
        if not places:
            return
        links = linked_paths(context.answer)
        if any(place.link in links for place in places):
            return
        names = [clean_label(place.name) for place in places]
        if place_name_pattern(names).search(" ".join(context.answer.split())):
            return

        references = [place_reference(place.link, name) for place, name in zip(places[:6], names[:6], strict=True)]
        if context.stable_answer is None:
            context.stable_answer = context.answer
        context.answer += "\n\nĐịa điểm: " + ", ".join(references)


class ReviewAttribution(Handler[Output]):
    async def handle(self, context: Output) -> None:
        if context.blocked:
            return
        if (answer := review_attribution(context.question, context.results)) is not None:
            context.stable_answer = ""
            context.answer = answer
