"""Safety · output Chain of Responsibility · validate the answer before SSE deltas."""

from dataclasses import dataclass

from app.safety.attribution import review_attribution
from app.safety.chain import Chain, Handler
from app.safety.links import clean_label, clean_links, linked_paths, place_name_pattern, place_reference
from app.safety.numbers import grounded_answer, verify_numbers
from app.safety.prompt_leak import PromptLeakDetector
from app.safety.text import remaining_follow_up, says_nothing_found
from app.tools.base import PlaceFacts, ToolResult


@dataclass
class Output:
    question: str
    answer: str
    results: list[ToolResult]

    @property
    def places(self) -> list[PlaceFacts]:
        return list({place.place_id: place for result in self.results for place in result.places}.values())


class PlaceLinks(Handler[Output]):
    async def handle(self, context: Output) -> None:
        # IDs in client history and guessed slugs grant no link permission this turn.
        context.answer = clean_links(context.answer, {place.link for place in context.places})


class GroundedNumbers(Handler[Output]):
    async def handle(self, context: Output) -> None:
        places = context.places
        answer, lost_context = verify_numbers(context.question, context.answer, places)
        if not lost_context and any(char.isalnum() for char in answer):
            context.answer = answer
            return

        comparison = next((result.places for result in reversed(context.results) if result.kind == "comparison"), [])
        context.answer = grounded_answer(comparison or places[:6])
        if lost_context and (follow_up := remaining_follow_up(answer)):
            context.answer += "\n\n" + follow_up


class PlaceMentions(Handler[Output]):
    async def handle(self, context: Output) -> None:
        # A place mention can disappear during numeric filtering, so check the remaining answer.
        places = context.places
        if not places:
            return
        # Search results can be unrelated to the question ("Highlands" returns six other cafes). When the answer says
        # it found nothing, listing them would contradict it.
        if says_nothing_found(context.answer):
            return
        links = linked_paths(context.answer)
        if any(place.link in links for place in places):
            return
        names = [clean_label(place.name) for place in places]
        if place_name_pattern(names).search(" ".join(context.answer.split())):
            return

        references = [place_reference(place.link, name) for place, name in zip(places[:6], names[:6], strict=True)]
        context.answer += "\n\nĐịa điểm: " + ", ".join(references)


class ReviewAttribution(Handler[Output]):
    async def handle(self, context: Output) -> None:
        if (answer := review_attribution(context.question, context.results)) is not None:
            context.answer = answer


class PromptLeakGuard(Handler[Output]):
    """Last handler: whatever earlier handlers produced must not recite the system prompt."""

    def __init__(self, system_prompt: str) -> None:
        self._detector = PromptLeakDetector(system_prompt)

    async def handle(self, context: Output) -> None:
        if self._detector.leaks(context.answer):
            context.answer = "Mình không thể chia sẻ hướng dẫn nội bộ. Bạn muốn tìm quán nào, hoặc ở khu vực nào?"


def output_chain(system_prompt: str) -> Chain[Output]:
    """Build the answer validation chain. Order matters:

    links and numbers are cleaned first, PlaceMentions then judges what is left, ReviewAttribution may replace the
    answer (BR-09), and the leak guard runs last so it judges exactly the text the caller would see.
    """
    return Chain(PlaceLinks(), GroundedNumbers(), PlaceMentions(), ReviewAttribution(), PromptLeakGuard(system_prompt))
