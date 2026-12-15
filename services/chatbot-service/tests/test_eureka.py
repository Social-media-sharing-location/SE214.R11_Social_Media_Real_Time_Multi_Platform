import asyncio

import httpx

from app.config import Settings
from app.eureka import ServiceDirectory


def test_service_directory_prefers_hostname_and_falls_back_to_ip() -> None:
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/apps/POST-SERVICE"):
            return httpx.Response(
                200,
                json={
                    "application": {
                        "instance": [
                            {"status": "UP", "hostName": "127.0.0.1", "ipAddr": "10.0.0.4", "port": {"$": 8084}},
                        ]
                    }
                },
            )
        if request.url.path.endswith("/apps/USER-SERVICE"):
            return httpx.Response(
                200,
                json={
                    "application": {
                        "instance": [
                            {"status": "UP", "ipAddr": "10.0.0.5", "port": {"$": 8082}},
                        ]
                    }
                },
            )
        return httpx.Response(404)

    async def run() -> tuple[str, str]:
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as http:
            directory = ServiceDirectory(Settings(eureka_uri="http://eureka:8761/eureka/"), http)
            post_url = await directory.resolve("POST-SERVICE", "")
            user_url = await directory.resolve("USER-SERVICE", "")
            return post_url, user_url

    post_url, user_url = asyncio.run(run())
    assert post_url == "http://127.0.0.1:8084"
    assert user_url == "http://10.0.0.5:8082"
