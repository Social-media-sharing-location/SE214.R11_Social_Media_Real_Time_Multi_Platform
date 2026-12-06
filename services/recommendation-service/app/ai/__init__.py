"""AI providers: ``AI_PROVIDER`` picks the Adapter pair (Strategy)."""

import httpx

from app.ai.base import AspectExtractor, EmbeddingProvider
from app.ai.gemini import GeminiAspectExtractor, GeminiEmbeddingProvider
from app.ai.http import make_client
from app.ai.openai import OpenAiAspectExtractor, OpenAiEmbeddingProvider
from app.config import Settings


def build_providers(
    settings: Settings, client: httpx.Client | None = None
) -> tuple[AspectExtractor, EmbeddingProvider]:
    http = client or make_client(settings)
    if settings.ai_provider == "openai":
        return OpenAiAspectExtractor(http, settings), OpenAiEmbeddingProvider(http, settings)
    return GeminiAspectExtractor(http, settings), GeminiEmbeddingProvider(http, settings)
