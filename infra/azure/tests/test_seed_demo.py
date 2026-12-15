import contextlib
import io
import json
from pathlib import Path
import re
import sys
import unittest
from urllib.parse import parse_qs, urlsplit

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import seed_demo  # noqa: E402

BASE = "https://backend.example.test"
ADMIN_PASSWORD = "admin-secret-pw-111"
USER_PASSWORD = "user-secret-pw-222"
ENV = {
    "SEED_ADMIN_EMAIL": "admin@example.test",
    "SEED_ADMIN_PASSWORD": ADMIN_PASSWORD,
    "SEED_USER_PASSWORD": USER_PASSWORD,
}


class FakeBackend:
    """Stateful in-memory stand-in for the gateway; also records every request it receives."""

    def __init__(self):
        self.requests = []
        self.accounts = {ENV["SEED_ADMIN_EMAIL"]: {"id": "acc-admin", "password": ADMIN_PASSWORD, "admin": True}}
        self.tokens = {}
        self.media = {}
        self.proposals = {}
        self.places = {}
        self.reviews = {}
        self.friendships = {}
        self.outing_facts = {}
        self.fail_accepts = 0
        self.fail_proposals_for = None
        self.flaky_logins = 0

    def __call__(self, method, url, headers, body):
        parts = urlsplit(url)
        assert url.startswith(BASE), url
        content_type = headers.get("Content-Type", "")
        payload = json.loads(body) if body and content_type == "application/json" else None
        self.requests.append((method, parts.path, headers, payload if payload is not None else body))
        actor = self._actor(headers)
        route = getattr(self, "_" + method.lower() + "_" + self._route(parts.path), None)
        if route is None:
            return 404, None
        return route(parts, headers, payload, body, actor)

    @staticmethod
    def _route(path):
        segments = [s for s in path.split("/") if s][1:]
        names = ["id" if re.fullmatch(r"acc-\w+|(place|prop|fr)-\d+", s) else s.replace("-", "") for s in segments]
        return "_".join(names)

    def _actor(self, headers):
        token = headers.get("Authorization", "").removeprefix("Bearer ")
        return self.tokens.get(token)

    @staticmethod
    def _ok(data, status=200):
        return status, {"success": True, "data": data}

    def _post_auth_register(self, parts, headers, payload, body, actor):
        if payload["email"] in self.accounts:
            return 409, {"success": False}
        self.accounts[payload["email"]] = {"id": "acc-" + payload["email"].split(".")[0],
                                           "password": payload["password"], "admin": False}
        return self._ok({}, 201)

    def _post_auth_login(self, parts, headers, payload, body, actor):
        if self.flaky_logins:
            self.flaky_logins -= 1
            return 503, None
        account = self.accounts.get(payload["email"])
        if not account or account["password"] != payload["password"]:
            return 401, None
        token = "tok-secret-" + account["id"]
        self.tokens[token] = account
        return self._ok({"accountId": account["id"], "accessToken": token})

    def _get_places(self, parts, headers, payload, body, actor):
        q = parse_qs(parts.query)["q"][0].lower()
        found = [p for p in self.places.values() if q.split()[0] in p["name"].lower()]
        return self._ok({"content": found})

    def _post_media_upload(self, parts, headers, payload, body, actor):
        assert headers["Content-Type"].startswith("multipart/form-data; boundary=")
        assert b'name="purpose"\r\n\r\nPOST\r\n' in body and body.count(b"\x89PNG") == 1
        media_id = f"media-{len(self.media) + 1}"
        self.media[media_id] = actor["id"]
        return self._ok({"id": media_id}, 201)

    def _post_placeproposals(self, parts, headers, payload, body, actor):
        assert headers.get("Idempotency-Key")
        if payload["name"] == self.fail_proposals_for:
            return 500, None
        assert set(payload) == {"name", "primaryCategoryId", "imageIds", "address", "latitude", "longitude"}
        assert self.media[payload["imageIds"][0]] == actor["id"]
        proposal_id = f"prop-{len(self.proposals) + 1}"
        self.proposals[proposal_id] = dict(payload, status="PENDING")
        return self._ok({"id": proposal_id}, 201)

    def _post_placeproposals_id_decision(self, parts, headers, payload, body, actor):
        assert headers.get("Idempotency-Key")
        assert actor["admin"], "decision needs Admin"
        assert set(payload) == {"decision", "location"}
        assert set(payload["location"]) == {"address", "latitude", "longitude"}
        proposal = self.proposals[parts.path.split("/")[3]]
        place_id = f"place-{len(self.places) + 1}"
        self.places[place_id] = {"id": place_id, "name": proposal["name"], "priceLevel": None, "area": None}
        return self._ok({"id": parts.path.split("/")[3], "status": "APPROVED", "placeId": place_id})

    def _put_places_id_outingfacts(self, parts, headers, payload, body, actor):
        assert actor["admin"]
        assert set(payload) == {"capacity", "wheelchairAccessible", "maxSpendPerPerson"}
        assert payload["capacity"] > 0 and payload["maxSpendPerPerson"] >= 0
        assert isinstance(payload["wheelchairAccessible"], bool)
        self.outing_facts[parts.path.split("/")[3]] = payload
        return self._ok(payload)

    def _patch_places_id(self, parts, headers, payload, body, actor):
        assert actor["admin"]
        assert set(payload) == {"priceLevel", "areaId"}
        place = self.places[parts.path.split("/")[3]]
        place["priceLevel"], place["area"] = payload["priceLevel"], {"id": payload["areaId"]}
        return self._ok(place)

    def _post_posts(self, parts, headers, payload, body, actor):
        assert headers.get("Idempotency-Key")
        assert set(payload) == {"postType", "visibility", "placeId", "content", "review"}
        assert payload["postType"] == "REVIEW" and payload["visibility"] in ("PUBLIC", "FRIENDS")
        assert set(payload["review"]) == {"authorScore", "attributes"}
        assert 1 <= payload["review"]["authorScore"] <= 5
        assert all(set(a) == {"attributeId", "score"} for a in payload["review"]["attributes"])
        key = (actor["id"], payload["placeId"])
        if key in self.reviews:
            return 409, {"success": False, "code": "REVIEW_COOLDOWN"}
        self.reviews[key] = payload
        return self._ok({"id": f"post-{len(self.reviews)}"}, 201)

    def _post_users_id_friendrequest(self, parts, headers, payload, body, actor):
        target = parts.path.split("/")[3]
        pair = frozenset((actor["id"], target))
        if pair in self.friendships:
            return 409, {"success": False}
        self.friendships[pair] = {"id": f"fr-{len(self.friendships) + 1}", "accepted": False, "to": target}
        return self._ok({"id": self.friendships[pair]["id"]})

    def _get_users_id_friendshipstatus(self, parts, headers, payload, body, actor):
        pair = frozenset((actor["id"], parts.path.split("/")[3]))
        friendship = self.friendships.get(pair)
        if friendship is None:
            return self._ok({"status": "NONE", "friendshipId": None})
        if friendship["accepted"]:
            status = "FRIENDS"
        else:
            status = "PENDING_RECEIVED" if friendship["to"] == actor["id"] else "PENDING_SENT"
        return self._ok({"status": status, "friendshipId": friendship["id"]})

    def _put_users_friendrequests_id_accept(self, parts, headers, payload, body, actor):
        if self.fail_accepts:
            self.fail_accepts -= 1
            return 403, None  # not retryable, so the request stays PENDING
        friendship = next(f for f in self.friendships.values() if f["id"] == parts.path.split("/")[4])
        assert friendship["to"] == actor["id"], "only the receiver can accept"
        friendship["accepted"] = True
        return self._ok({"id": friendship["id"]})


def run_main(argv, backend=None, env=ENV, sleeps=None):
    out, err = io.StringIO(), io.StringIO()
    backend = backend if backend is not None else FakeBackend()
    with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = seed_demo.main(argv, env=env, transport=backend,
                              sleep=(sleeps.append if sleeps is not None else lambda s: None))
    return code, out.getvalue(), err.getvalue(), backend


class SeedDemoTests(unittest.TestCase):
    def test_missing_env_sends_no_request(self):
        for env in ({}, {"SEED_ADMIN_EMAIL": "a@example.test"}):
            code, _, err, backend = run_main(["--base-url", BASE], env=env)
            self.assertNotEqual(code, 0)
            self.assertIn("SEED_ADMIN_PASSWORD", err)
            self.assertEqual(backend.requests, [])

    def test_missing_base_url_sends_no_request(self):
        code, _, err, backend = run_main([])
        self.assertNotEqual(code, 0)
        self.assertIn("--base-url", err)
        self.assertEqual(backend.requests, [])

    def test_dry_run_prints_plan_without_env_or_requests(self):
        code, out, _, backend = run_main(["--dry-run"], env={})
        self.assertEqual(code, 0)
        for line in ("users:       6", "places:      14", "reviews:     25", "friendships: 5"):
            self.assertIn(line, out)
        self.assertEqual(backend.requests, [])

    def test_full_run_creates_everything_with_expected_payloads(self):
        code, out, _, backend = run_main(["--base-url", BASE])
        self.assertEqual(code, 0, out)
        self.assertEqual(len(backend.places), 14)
        self.assertEqual(len(backend.reviews), 25)
        self.assertEqual(len(backend.friendships), 5)
        self.assertTrue(all(f["accepted"] for f in backend.friendships.values()))
        self.assertEqual(len([a for a in backend.accounts.values() if not a["admin"]]), 6)
        self.assertTrue(all(p["priceLevel"] and p["area"] for p in backend.places.values()))
        areas = {p["name"]: p["area"]["id"] for p in backend.places.values()}
        self.assertEqual(areas["Xanh Garden (demo)"], "hcm-thu-duc")
        self.assertEqual(areas["Góc Sách (demo)"], "hcm-quan-3")
        self.assertEqual(areas["Mây Coffee (demo)"], "hcm-quan-1")
        self.assertEqual(sum(1 for r in backend.reviews.values() if r["visibility"] == "FRIENDS"), 2)

    def test_second_run_creates_no_duplicates(self):
        _, _, _, backend = run_main(["--base-url", BASE])
        before = (len(backend.places), len(backend.reviews), len(backend.friendships), len(backend.accounts),
                  len(backend.proposals))
        code, out, _, _ = run_main(["--base-url", BASE], backend=backend)
        after = (len(backend.places), len(backend.reviews), len(backend.friendships), len(backend.accounts),
                 len(backend.proposals))
        self.assertEqual(code, 0, out)
        self.assertEqual(before, after)
        self.assertNotIn("[failed]", out)
        self.assertIn("[existed] reviews", out)

    def test_existing_place_without_price_is_completed(self):
        backend = FakeBackend()
        backend.places["place-900"] = {"id": "place-900", "name": "Phở Gia Truyền (demo)", "priceLevel": None, "area": None}
        code, _, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 0)
        self.assertEqual(backend.places["place-900"]["priceLevel"], "BUDGET")
        self.assertEqual(len([p for p in backend.places.values() if p["name"] == "Phở Gia Truyền (demo)"]), 1)

    def test_pending_friend_request_is_accepted_on_rerun(self):
        backend = FakeBackend()
        backend.fail_accepts = 1  # first accept of the first run fails, leaving that request PENDING
        code, out, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 1)
        self.assertEqual([f["accepted"] for f in backend.friendships.values()].count(False), 1)
        code, out, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 0, out)
        self.assertNotIn("[failed]", out)
        self.assertTrue(all(f["accepted"] for f in backend.friendships.values()))

    def test_existing_friends_are_not_accepted_again(self):
        _, _, _, backend = run_main(["--base-url", BASE])
        backend.requests.clear()
        code, out, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 0, out)
        self.assertFalse([r for r in backend.requests if r[1].endswith("/accept")])
        self.assertIn("[existed] friendships", out)

    def test_existing_place_with_price_but_no_outing_facts_gets_facts_without_patch(self):
        backend = FakeBackend()
        backend.places["place-900"] = {"id": "place-900", "name": "Phở Gia Truyền (demo)",
                                       "priceLevel": "BUDGET", "area": {"id": "hcm-quan-1"}}
        code, _, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 0)
        self.assertEqual(backend.outing_facts["place-900"]["capacity"], 30)
        self.assertFalse([r for r in backend.requests if r[0] == "PATCH" and r[1] == "/api/places/place-900"])

    def test_output_never_contains_passwords_or_tokens(self):
        _, out, err, backend = run_main(["--base-url", BASE])
        _, out2, err2, _ = run_main(["--base-url", BASE], backend=backend)
        combined = out + err + out2 + err2
        self.assertTrue(backend.tokens)
        for secret in [ADMIN_PASSWORD, USER_PASSWORD, *backend.tokens]:
            self.assertNotIn(secret, combined)

    def test_transient_errors_are_retried_with_bounded_backoff(self):
        backend = FakeBackend()
        backend.flaky_logins = 2
        sleeps = []
        code, _, _, _ = run_main(["--base-url", BASE], backend=backend, sleeps=sleeps)
        self.assertEqual(code, 0)
        self.assertEqual(sleeps, [1.5, 3.0])

    def test_retry_gives_up_after_max_attempts(self):
        calls = []

        def always_503(method, url, headers, body):
            calls.append(url)
            return 503, None

        sleeps = []
        response = seed_demo.Api(BASE, always_503, sleeps.append).call("GET", "/api/places")
        self.assertEqual(response.status, 503)
        self.assertEqual(len(calls), seed_demo.MAX_ATTEMPTS)
        self.assertEqual(len(sleeps), seed_demo.MAX_ATTEMPTS - 1)

    def test_failed_place_is_recorded_and_run_continues(self):
        backend = FakeBackend()
        backend.fail_proposals_for = "Sushi Mộc (demo)"
        code, out, _, _ = run_main(["--base-url", BASE], backend=backend)
        self.assertEqual(code, 1)
        self.assertEqual(len(backend.places), 13)
        self.assertIn("[failed] places Sushi Mộc (demo)", out)
        # lan's and vy's sushi reviews fail, every other review still goes through.
        self.assertEqual(len(backend.reviews), 23)
        self.assertIn("Bước 6: summary", out)

    def test_admin_login_failure_aborts_with_error(self):
        env = dict(ENV, SEED_ADMIN_PASSWORD="wrong-password")
        code, _, err, backend = run_main(["--base-url", BASE], env=env)
        self.assertEqual(code, 1)
        self.assertNotIn("wrong-password", err)
        self.assertEqual([r[1] for r in backend.requests], ["/api/auth/login"])

    def test_base_url_must_be_https_origin(self):
        for bad in ("http://backend.example.test", "https://backend.example.test/api", "backend.example.test"):
            code, _, err, backend = run_main(["--base-url", bad])
            self.assertEqual(code, 2, bad)
            self.assertEqual(backend.requests, [])

    def test_generated_png_is_valid(self):
        png = seed_demo.tiny_png()
        self.assertTrue(png.startswith(b"\x89PNG\r\n\x1a\n"))
        self.assertTrue(png.endswith(b"IEND\xaeB`\x82"))

    def test_review_attributes_belong_to_the_place_category(self):
        allowed = {
            "cafe": {"drink-quality", "quiet-space", "study-work-friendly", "service-quality"},
            "restaurant-food": {"food-quality", "hygiene", "comfortable-space", "staff-attitude"},
            "fashion-store": {"style-variety", "value-for-money", "fitting-room", "fashion-staff-attitude"},
        }
        categories = {p.key: p.category for p in seed_demo.PLACES}
        for review in seed_demo.REVIEWS:
            self.assertLessEqual(set(review.attributes), allowed[categories[review.place]], review)


if __name__ == "__main__":
    unittest.main()
