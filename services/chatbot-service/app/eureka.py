"""Shared · service discovery · register at startup and resolve app service URLs on demand."""

import asyncio
import random
import socket
import time
from urllib.parse import urlsplit

import httpx
import py_eureka_client.eureka_client as eureka_client

from app.config import Settings


class ServiceDirectory:
    def __init__(self, settings: Settings, http: httpx.AsyncClient) -> None:
        self._uri = settings.eureka_uri.rstrip("/")
        self._http = http
        self._cache: dict[str, tuple[float, str]] = {}

    async def resolve(self, name: str, fixed_url: str) -> str:
        if fixed_url:
            return fixed_url.rstrip("/")
        cached = self._cache.get(name)
        if cached and time.monotonic() - cached[0] < 30:
            return cached[1]
        response = await self._http.get(f"{self._uri}/apps/{name}", headers={"Accept": "application/json"})
        response.raise_for_status()
        instances = response.json()["application"]["instance"]
        available = [entry for entry in instances if entry.get("status") == "UP"]
        if not available:
            raise LookupError("No active service instance")
        entry = random.choice(available)
        host = entry.get("hostName") or entry["ipAddr"]
        host = f"[{host}]" if ":" in host else host
        url = f"http://{host}:{entry['port']['$']}"
        self._cache[name] = (time.monotonic(), url)
        return url


def _own_host(settings: Settings) -> str:
    if settings.eureka_instance_host:
        return settings.eureka_instance_host
    host = urlsplit(settings.eureka_uri).hostname or "localhost"
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect((host, 80))  # Select the interface without sending traffic.
            return probe.getsockname()[0]
    except OSError:
        return "127.0.0.1"


async def register(settings: Settings) -> eureka_client.EurekaClient:
    host = await asyncio.to_thread(_own_host, settings)
    return await eureka_client.init_async(
        eureka_server=settings.eureka_uri,
        app_name="CHATBOT-SERVICE",
        instance_host=host,
        instance_ip=host,
        instance_port=settings.server_port,
        health_check_url=f"http://{host}:{settings.server_port}/actuator/health",
        status_page_url=f"http://{host}:{settings.server_port}/actuator/info",
        should_discover=False,
    )
