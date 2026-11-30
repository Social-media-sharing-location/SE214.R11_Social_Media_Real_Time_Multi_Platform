import http.server
import json
import os
from pathlib import Path
import socketserver
import subprocess
import sys
import tempfile
import threading
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import smoke_production  # noqa: E402


class _FakeGatewayState:
    def __init__(
        self,
        expose_actuator=False,
        redirect_actuator=False,
        login_ok=True,
        review_error_code=None,
        places=None,
    ):
        self.expose_actuator = expose_actuator
        self.redirect_actuator = redirect_actuator
        self.login_ok = login_ok
        self.review_error_code = review_error_code
        self.places = (
            places
            if places is not None
            else [{"id": "place-prod-1", "name": "Cafe Smoke", "businessStatus": "ACTIVE"}]
        )
        self.token = "eyJhbGciOiJIUzI1NiJ9.super-secret-smoke-token.sig"
        self.posts = {}
        self.deleted = []
        self.seen_paths = []


def _start_server(state):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, format, *args):
            return

        def _send(self, code, payload=None, extra_headers=None):
            raw = json.dumps(payload).encode("utf-8") if payload is not None else b""
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()
            if raw:
                self.wfile.write(raw)

        def _auth_ok(self):
            return self.headers.get("Authorization") == f"Bearer {state.token}"

        def do_GET(self):
            state.seen_paths.append(self.path)
            path = self.path.split("?", 1)[0]
            if path == "/actuator/health":
                if state.redirect_actuator:
                    self._send(302, None, extra_headers={"Location": "/not-found"})
                    return
                self._send(200 if state.expose_actuator else 404, {"status": "UP"})
                return
            if path == "/not-found":
                self._send(404, {"success": False, "message": "Not found"})
                return
            if path.startswith("/internal/"):
                self._send(404, {"success": False, "message": "Not found"})
                return
            if path == "/api/users/me":
                if self._auth_ok():
                    self._send(200, {"success": True, "data": {"id": "smoke-user"}})
                else:
                    self._send(401, {"success": False, "message": "Unauthorized"})
                return
            if path == "/api/places":
                self._send(
                    200,
                    {
                        "success": True,
                        "data": {
                            "content": state.places,
                        },
                    },
                )
                return
            if path.startswith("/api/places/"):
                self._send(200, {"success": True, "data": {"id": "place-prod-1"}})
                return
            if path.startswith("/api/posts/"):
                pid = path.rsplit("/", 1)[-1]
                if self._auth_ok() and pid in state.posts:
                    self._send(200, {"success": True, "data": state.posts[pid]})
                else:
                    self._send(404, {"success": False})
                return
            self._send(404, {"success": False})

        def do_POST(self):
            length = int(self.headers.get("Content-Length", "0"))
            body = json.loads(self.rfile.read(length).decode("utf-8")) if length else {}
            if self.path == "/api/auth/login":
                if state.login_ok and body.get("email") == "smoke@example.com" and body.get("password") == "S3cret!Pass":
                    self._send(200, {"success": True, "data": {"accessToken": state.token}})
                else:
                    self._send(401, {"success": False, "message": "Invalid credentials"})
                return
            if self.path == "/api/posts":
                if not self._auth_ok() or not self.headers.get("Idempotency-Key"):
                    self._send(401 if not self._auth_ok() else 400, {"success": False})
                    return
                if body.get("postType") == "REVIEW" and state.review_error_code:
                    self._send(409, {"success": False, "code": state.review_error_code, "message": "Conflict"})
                    return
                pid = f"post-{len(state.posts) + 1}"
                state.posts[pid] = {"postId": pid, "postType": body.get("postType"), "placeId": body.get("placeId")}
                self._send(201, {"success": True, "data": state.posts[pid]})
                return
            self._send(404, {"success": False})

        def do_DELETE(self):
            if self.path.startswith("/api/posts/") and self._auth_ok():
                pid = self.path.rsplit("/", 1)[-1]
                state.posts.pop(pid, None)
                state.deleted.append(pid)
                self._send(200, {"success": True})
                return
            self._send(403, {"success": False})

    server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), Handler)
    server.daemon_threads = True
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server, f"http://127.0.0.1:{server.server_address[1]}"


class ProductionSmokeTests(unittest.TestCase):
    def test_read_only_smoke_passes_and_redacts_secrets(self):
        state = _FakeGatewayState()
        server, base_url = _start_server(state)
        try:
            with tempfile.TemporaryDirectory() as tmp:
                out_file = Path(tmp) / "smoke.json"
                env = {**os.environ, "SMOKE_EMAIL": "smoke@example.com", "SMOKE_PASSWORD": "S3cret!Pass"}
                res = subprocess.run(
                    [
                        sys.executable,
                        str(Path(__file__).resolve().parents[1] / "smoke_production.py"),
                        "--base-url",
                        base_url,
                        "--commit-sha",
                        "a" * 40,
                        "--allow-http-loopback",
                        "--output",
                        str(out_file),
                    ],
                    env=env,
                    capture_output=True,
                    text=True,
                )
                self.assertEqual(res.returncode, 0, res.stderr + res.stdout)
                self.assertEqual(res.stdout.strip(), "PASS")
                raw_report = out_file.read_text(encoding="utf-8")
                self.assertNotIn("S3cret!Pass", raw_report)
                self.assertNotIn(state.token, raw_report)
                report = json.loads(raw_report)
                self.assertEqual(report["overall_status"], "PASS")
                self.assertEqual(report["place_id"], "place-prod-1")
        finally:
            server.shutdown()
            server.server_close()

    def test_write_smoke_exercises_auth_place_post_review_and_cleans_up(self):
        state = _FakeGatewayState()
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                commit_sha="b" * 40,
                write_smoke=True,
                cleanup_post=True,
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "PASS")
            step_names = [s["step"] for s in report["steps"]]
            self.assertIn("post_share_write_smoke", step_names)
            self.assertIn("post_share_readback", step_names)
            self.assertIn("post_share_cleanup", step_names)
            self.assertIn("review_write_smoke", step_names)
            self.assertIn("review_readback", step_names)
            self.assertIn("review_smoke_cleanup", step_names)
            self.assertLess(step_names.index("review_readback"), step_names.index("review_smoke_cleanup"))
            self.assertEqual(len(state.deleted), 2)
            self.assertEqual(state.posts, {})
        finally:
            server.shutdown()
            server.server_close()

    def test_exposed_actuator_fails_smoke(self):
        state = _FakeGatewayState(expose_actuator=True)
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "FAIL")
            act = [s for s in report["steps"] if s["step"] == "gateway_blocks_public_actuator"][0]
            self.assertEqual(act["status"], "FAIL")
            self.assertEqual(act["httpStatus"], 200)
        finally:
            server.shutdown()
            server.server_close()

    def test_non_https_public_url_is_rejected(self):
        with self.assertRaises(ValueError):
            smoke_production.validate_base_url("http://doan1-165c7def.centralindia.cloudapp.azure.com", allow_http_loopback=True)
        with self.assertRaises(ValueError):
            smoke_production.validate_base_url("https://user:pass@example.com")

    def test_failed_login_writes_sanitized_fail_receipt(self):
        state = _FakeGatewayState(login_ok=False)
        server, base_url = _start_server(state)
        try:
            with tempfile.TemporaryDirectory() as tmp:
                out_file = Path(tmp) / "fail.json"
                env = {**os.environ, "SMOKE_EMAIL": "smoke@example.com", "SMOKE_PASSWORD": "Wrong!Password"}
                res = subprocess.run(
                    [
                        sys.executable,
                        str(Path(__file__).resolve().parents[1] / "smoke_production.py"),
                        "--base-url",
                        base_url,
                        "--allow-http-loopback",
                        "--output",
                        str(out_file),
                    ],
                    env=env,
                    capture_output=True,
                    text=True,
                )
                self.assertNotEqual(res.returncode, 0)
                raw = out_file.read_text(encoding="utf-8")
                self.assertNotIn("Wrong!Password", raw)
                self.assertEqual(json.loads(raw)["overall_status"], "FAIL")
        finally:
            server.shutdown()
            server.server_close()

    def test_sanitize_value_redacts_nested_secrets(self):
        data = {
            "accessToken": "tok-1",
            "nested": {"password": "pw", "api_key": "k1", "safe": "ok"},
            "items": [{"Authorization": "Bearer xyz"}],
        }
        cleaned = smoke_production.sanitize_value(data)
        self.assertEqual(cleaned["accessToken"], "[REDACTED]")
        self.assertEqual(cleaned["nested"]["password"], "[REDACTED]")
        self.assertEqual(cleaned["nested"]["api_key"], "[REDACTED]")
        self.assertEqual(cleaned["nested"]["safe"], "ok")
        self.assertEqual(cleaned["items"][0]["Authorization"], "[REDACTED]")

    def test_redirect_on_security_probe_is_not_followed(self):
        state = _FakeGatewayState(redirect_actuator=True)
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "FAIL")
            act = [s for s in report["steps"] if s["step"] == "gateway_blocks_public_actuator"][0]
            self.assertEqual(act["status"], "FAIL")
            self.assertEqual(act["httpStatus"], 302)
            self.assertNotIn("/not-found", state.seen_paths)
        finally:
            server.shutdown()
            server.server_close()

    def test_write_smoke_surfaces_review_cooldown_error_code(self):
        state = _FakeGatewayState(review_error_code="REVIEW_COOLDOWN")
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                write_smoke=True,
                cleanup_post=True,
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "FAIL")
            rev = [s for s in report["steps"] if s["step"] == "review_write_smoke"][0]
            self.assertEqual(rev["status"], "FAIL")
            self.assertEqual(rev["httpStatus"], 409)
            self.assertIn("REVIEW_COOLDOWN", rev["detail"])
        finally:
            server.shutdown()
            server.server_close()

    def test_closed_only_places_does_not_fallback_silently(self):
        state = _FakeGatewayState(
            places=[
                {"id": "place-closed-1", "name": "Old Cafe", "businessStatus": "PERMANENTLY_CLOSED"},
                {"id": "place-moved-2", "name": "Moved Cafe", "businessStatus": "RELOCATED"},
            ]
        )
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "FAIL")
            self.assertIsNone(report["place_id"])
            list_step = [s for s in report["steps"] if s["step"] == "place_list_guest_read"][0]
            self.assertIn("No ACTIVE place found on page 1", list_step["detail"])
            self.assertIn("PERMANENTLY_CLOSED", list_step["detail"])
        finally:
            server.shutdown()
            server.server_close()

    def test_place_id_is_url_encoded_in_requests(self):
        state = _FakeGatewayState()
        server, base_url = _start_server(state)
        try:
            report = smoke_production.run_smoke(
                base_url=base_url,
                email="smoke@example.com",
                password="S3cret!Pass",
                place_id="place/1?x=2",
                allow_http_loopback=True,
            )
            self.assertEqual(report["overall_status"], "PASS")
            self.assertIn("/api/places/place%2F1%3Fx%3D2", state.seen_paths)
            self.assertIn("/api/places/place%2F1%3Fx%3D2/rating", state.seen_paths)
        finally:
            server.shutdown()
            server.server_close()


if __name__ == "__main__":
    unittest.main()
