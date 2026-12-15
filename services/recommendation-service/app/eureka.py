"""Eureka: this service registers as RECOMMENDATION-SERVICE (so the gateway route ``lb://RECOMMENDATION-SERVICE``
works) and finds post-service through it."""

import logging
import random
import socket
import time
from urllib.parse import urlsplit

import httpx
import py_eureka_client.eureka_client as eureka_client

from app.config import Settings

log = logging.getLogger(__name__)

_CACHE_SECONDS = 30.0


class ServiceDirectory:
    """Looks up an UP instance of a service in Eureka; answers are cached briefly."""

    def __init__(self, settings: Settings, http: httpx.Client) -> None:
        self._eureka_uri = settings.eureka_uri.rstrip("/")
        self._fixed_post_service = settings.post_service_url.rstrip("/")
        self._http = http
        self._cache: dict[str, tuple[float, str]] = {}

    def post_service_url(self) -> str:
        return self._fixed_post_service or self.resolve("POST-SERVICE")

    def resolve(self, app_name: str) -> str:
        cached = self._cache.get(app_name)
        if cached is not None and time.monotonic() - cached[0] < _CACHE_SECONDS:
            return cached[1]
        response = self._http.get(f"{self._eureka_uri}/apps/{app_name}", headers={"Accept": "application/json"})
        response.raise_for_status()
        instances = response.json()["application"]["instance"]
        up = [instance for instance in instances if instance.get("status") == "UP"]
        if not up:
            raise LookupError(f"no UP instance of {app_name}")
        chosen = random.choice(up)
        host = chosen.get("hostName") or chosen["ipAddr"]
        host = f"[{host}]" if ":" in host else host
        url = f"http://{host}:{chosen['port']['$']}"
        self._cache[app_name] = (time.monotonic(), url)
        return url


def _own_host(settings: Settings) -> str:
    """The address other services (the gateway) use to reach this one."""
    if settings.eureka_instance_host:
        return settings.eureka_instance_host
    eureka_host = urlsplit(settings.eureka_uri).hostname or "localhost"
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect((eureka_host, 80))  # UDP connect sends nothing; it only selects the outgoing interface
            return probe.getsockname()[0]
    except OSError:
        return "127.0.0.1"


async def register(settings: Settings) -> eureka_client.EurekaClient:
    host = _own_host(settings)
    client = await eureka_client.init_async(
        eureka_server=settings.eureka_uri,
        app_name="recommendation-service",
        instance_host=host,
        instance_ip=host,
        instance_port=settings.server_port,
        health_check_url=f"http://{host}:{settings.server_port}/actuator/health",
        status_page_url=f"http://{host}:{settings.server_port}/actuator/info",
        should_discover=False,
    )
    log.info("Registered in Eureka as recommendation-service on port %s", settings.server_port)
    return client
