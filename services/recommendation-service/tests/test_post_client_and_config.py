"""post-service client, Eureka lookup and the cloud-profile database URL."""

import httpx
import pytest
import respx

from app.client.post_service import PostServiceUnavailableError, PostTasteClient
from app.config import Settings
from app.eureka import ServiceDirectory

TASTE_REPLY = {
    "reviews": [
        {
            "reviewId": "r1",
            "placeId": "p1",
            "primaryCategoryId": "cafe",
            "primaryCategoryName": "Cà phê",
            "content": "ngon",
            "publishedAt": "2026-12-06T07:31:49.247829400Z",
            "contentVersion": 1,
            "attributeAnswers": [
                {"attributeId": "quiet-space", "attributeName": "Yên tĩnh", "score": 2, "placeAverageScore": 4.0}
            ],
        }
    ],
    "selectionRates": [
        {
            "attributeId": "quiet-space",
            "attributeName": "Yên tĩnh",
            "categoryId": "cafe",
            "answeredReviews": 40,
            "totalReviews": 100,
        }
    ],
}


@respx.mock
def test_the_client_reads_the_internal_endpoint_with_the_author_id_and_parses_the_reply() -> None:
    route = respx.get("http://post/internal/reviews/taste-input").respond(json=TASTE_REPLY)

    result = PostTasteClient(httpx.Client(), lambda: "http://post").taste_input("u1")

    assert route.calls.last.request.url.params["authorId"] == "u1"
    assert result.reviews[0].attribute_answers[0].place_average_score == 4
    assert result.selection_rates[0].total_reviews == 100


@respx.mock
@pytest.mark.parametrize("failure", [httpx.ConnectTimeout("slow"), httpx.Response(503), httpx.Response(200, text="x")])
def test_any_post_service_failure_becomes_one_error(failure: object) -> None:
    route = respx.get("http://post/internal/reviews/taste-input")
    if isinstance(failure, Exception):
        route.mock(side_effect=failure)
    else:
        route.mock(return_value=failure)

    with pytest.raises(PostServiceUnavailableError):
        PostTasteClient(httpx.Client(), lambda: "http://post").taste_input("u1")


@respx.mock
def test_post_service_is_discovered_through_eureka_and_cached() -> None:
    route = respx.get("http://eureka:8761/eureka/apps/POST-SERVICE").respond(
        json={
            "application": {
                "instance": [
                    {"status": "DOWN", "ipAddr": "10.0.0.9", "port": {"$": 1}},
                    {"status": "UP", "ipAddr": "10.0.0.5", "port": {"$": 8084}},
                ]
            }
        }
    )
    directory = ServiceDirectory(Settings(eureka_uri="http://eureka:8761/eureka/"), httpx.Client())

    assert directory.post_service_url() == "http://10.0.0.5:8084"
    assert directory.post_service_url() == "http://10.0.0.5:8084"
    assert route.call_count == 1


@respx.mock
def test_eureka_discovery_prefers_hostname_over_private_ip() -> None:
    respx.get("http://eureka:8761/eureka/apps/POST-SERVICE").respond(
        json={
            "application": {
                "instance": [
                    {"status": "UP", "hostName": "127.0.0.1", "ipAddr": "10.0.0.4", "port": {"$": 8084}},
                ]
            }
        }
    )
    directory = ServiceDirectory(Settings(eureka_uri="http://eureka:8761/eureka/"), httpx.Client())

    assert directory.post_service_url() == "http://127.0.0.1:8084"


def test_a_fixed_post_service_url_bypasses_eureka() -> None:
    directory = ServiceDirectory(Settings(post_service_url="http://fixed:1/"), httpx.Client())

    assert directory.post_service_url() == "http://fixed:1"


def test_the_local_database_url_uses_the_service_defaults() -> None:
    url = Settings(db_host="h", db_user="u", db_password="p", db_port=1, db_name="d").database_url()

    assert url.render_as_string(hide_password=False) == "postgresql+psycopg://u:p@h:1/d"


def test_the_cloud_profile_jdbc_url_is_translated_with_its_schema() -> None:
    settings = Settings(
        cloud_postgres_jdbc_url="jdbc:postgresql://db.example:6543/postgres?sslmode=require&currentSchema=sma_recommendation",
        cloud_postgres_username="svc",
        cloud_postgres_password="pw",
    )

    url = settings.database_url()

    assert (url.host, url.port, url.database, url.username) == ("db.example", 6543, "postgres", "svc")
    assert dict(url.query) == {"sslmode": "require", "options": "-c search_path=sma_recommendation"}
