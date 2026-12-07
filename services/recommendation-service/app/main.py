"""Application wiring: settings -> database -> AI providers -> services -> HTTP routes."""

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from datetime import timedelta
from typing import Any

import httpx
from fastapi import FastAPI

from app import access_log, eureka, migrations
from app.ai import build_providers
from app.ai.base import AspectExtractor, EmbeddingProvider
from app.analysis.canonicalizer import AspectCanonicalizer
from app.analysis.claims import AnalysisClaims
from app.analysis.service import ReviewAnalysisService
from app.analysis.store import AnalysisStore
from app.client.post_service import PostTasteClient, TasteInputSource
from app.client.recommendation_inputs import (
    PlaceInputSource,
    PostRecommendationClient,
    RelationshipSource,
    UserRecommendationClient,
)
from app.config import Settings, get_settings
from app.db import SessionFactory, make_engine, make_session_factory
from app.errors import install_error_handlers
from app.recommendations.candidates import Composite, Friends, Nearby, NewPlaces, Quality, TasteMatch
from app.recommendations.place_profiles import PlaceProfiles
from app.recommendations.router import router as recommendation_router
from app.recommendations.service import RecommendationService
from app.recommendations.store import RecommendationStore
from app.taste.router import router as taste_router
from app.taste.service import TasteProfileService
from app.training.logistic import fit_weights
from app.training.postgres import ActiveModelCache, PostgresTrainingStore
from app.training.router import router as training_router
from app.training.service import TrainingService

log = logging.getLogger(__name__)


def compose_training(sessions: SessionFactory) -> tuple[TrainingService, ActiveModelCache]:
    store = PostgresTrainingStore(sessions)
    cache = ActiveModelCache(store)
    return TrainingService(store, fit_weights, cache.invalidate), cache


def create_app(
    settings: Settings | None = None,
    *,
    ai: tuple[AspectExtractor, EmbeddingProvider] | None = None,
    post_service: TasteInputSource | None = None,
    place_input: PlaceInputSource | None = None,
    relationships: RelationshipSource | None = None,
) -> FastAPI:
    """Production wires service clients and providers. Tests can supply fakes at those boundaries."""
    settings = settings or get_settings()
    access_log.install()

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        migrations.upgrade_to_head(settings.database_url())  # like Flyway: schema is current before serving
        engine = make_engine(settings.database_url())
        sessions = make_session_factory(engine)
        extractor, embeddings = ai or build_providers(settings)
        post_http = httpx.Client(
            timeout=httpx.Timeout(settings.post_service_read_timeout, connect=settings.post_service_connect_timeout)
        )
        directory = eureka.ServiceDirectory(settings, post_http)

        canonicalizer = AspectCanonicalizer(sessions, embeddings)
        claims = AnalysisClaims(sessions, timedelta(seconds=settings.taste_analysis_claim_timeout_seconds))
        analysis = ReviewAnalysisService(
            extractor, embeddings, canonicalizer, AnalysisStore(sessions), claims, settings.taste_max_new_analyses
        )
        app.state.sessions = sessions
        app.state.taste_service = TasteProfileService(
            post_service or PostTasteClient(post_http, directory.post_service_url), analysis, canonicalizer, sessions
        )
        store = RecommendationStore(sessions)
        app.state.training_service, active_model = compose_training(sessions)
        app.state.retrain_token = settings.recommendation_retrain_token.get_secret_value()
        app.state.recommendation_service = RecommendationService(
            app.state.taste_service,
            place_input or PostRecommendationClient(post_http, directory.post_service_url),
            relationships or UserRecommendationClient(post_http, lambda: directory.resolve("USER-SERVICE")),
            PlaceProfiles(analysis, store),
            Composite(TasteMatch(), Quality(), Nearby(), Friends(), NewPlaces()),
            store,
            active_model.get,
        )
        registration = await eureka.register(settings) if settings.eureka_enabled else None
        try:
            yield
        finally:
            if registration is not None:
                await registration.stop()
            post_http.close()
            engine.dispose()

    app = FastAPI(title="recommendation-service", lifespan=lifespan)
    install_error_handlers(app)
    app.include_router(taste_router)
    app.include_router(recommendation_router)
    app.include_router(training_router)

    @app.get("/actuator/health")
    def health() -> dict[str, str]:
        return {"status": "UP"}

    @app.get("/actuator/info")
    def info() -> dict[str, Any]:
        return {}

    return app
