"""Production smoke & gateway security boundary probe for SE214-52 (#93).

Runs an end-to-end Auth -> Place -> Post -> Review smoke sequence against the public
API Gateway without printing or saving credentials, tokens, or private user payloads.
"""
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import re
import ssl
import urllib.error
import urllib.request
from urllib.parse import quote, urlsplit
import uuid

SENSITIVE_KEY_PATTERN = re.compile(
    r"(token|password|secret|authorization|cookie|credential|api[_-]?key|private[_-]?key)",
    re.IGNORECASE,
)
LOOPBACK_HOSTS = {"127.0.0.1", "localhost", "::1"}


def validate_base_url(value, allow_http_loopback=False):
    parts = urlsplit(value)
    if not parts.hostname or parts.username or parts.password or parts.query or parts.fragment:
        raise ValueError("Base URL must not include credentials, query string, or fragment")
    if parts.path not in ("", "/"):
        raise ValueError("Base URL must be an origin without a path")
    if parts.scheme == "https":
        return value.rstrip("/")
    if parts.scheme == "http" and allow_http_loopback and parts.hostname in LOOPBACK_HOSTS:
        return value.rstrip("/")
    raise ValueError("Production smoke requires an HTTPS origin (use --allow-http-loopback only for local loopback)")


def sanitize_value(obj):
    if isinstance(obj, dict):
        cleaned = {}
        for key, val in obj.items():
            if SENSITIVE_KEY_PATTERN.search(str(key)):
                cleaned[key] = "[REDACTED]"
            else:
                cleaned[key] = sanitize_value(val)
        return cleaned
    if isinstance(obj, list):
        return [sanitize_value(item) for item in obj]
    return obj


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def http_json(base_url, method, path, headers=None, body=None, timeout=15, ssl_context=None):
    req_headers = {"Accept": "application/json"}
    if headers:
        req_headers.update(headers)
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        req_headers.setdefault("Content-Type", "application/json")
    request = urllib.request.Request(
        base_url + path,
        data=data,
        headers=req_headers,
        method=method,
    )
    handlers = [_NoRedirectHandler()]
    if ssl_context is not None:
        handlers.append(urllib.request.HTTPSHandler(context=ssl_context))
    opener = urllib.request.build_opener(*handlers)
    try:
        with opener.open(request, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            status = resp.status
    except urllib.error.HTTPError as err:
        raw = err.read().decode("utf-8", errors="replace")
        status = err.code
    parsed = None
    if raw:
        try:
            parsed = json.loads(raw)
        except json.JSONDecodeError:
            parsed = None
    return status, parsed


def extract_access_token(payload):
    if not isinstance(payload, dict):
        return None
    data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    for key in ("accessToken", "token"):
        token = data.get(key)
        if isinstance(token, str) and token.strip():
            return token.strip()
    return None


def _extract_place_items(payload):
    if not isinstance(payload, dict):
        return []
    data = payload.get("data")
    if isinstance(data, dict) and isinstance(data.get("content"), list):
        return data["content"]
    if isinstance(data, list):
        return data
    return []


def extract_first_place_id(payload):
    items = _extract_place_items(payload)
    for item in items:
        if isinstance(item, dict) and item.get("id"):
            if item.get("businessStatus") in (None, "ACTIVE"):
                return str(item["id"])
    return None


def extract_error_code(payload):
    if not isinstance(payload, dict):
        return None
    for container in (payload, payload.get("data") if isinstance(payload.get("data"), dict) else None):
        if not isinstance(container, dict):
            continue
        for key in ("code", "errorCode", "error"):
            val = container.get(key)
            if isinstance(val, str) and re.fullmatch(r"[A-Za-z0-9_.:-]{1,64}", val.strip()):
                return val.strip()
    return None


def extract_post_id(payload):
    if not isinstance(payload, dict):
        return None
    data = payload.get("data") if isinstance(payload.get("data"), dict) else payload
    for key in ("postId", "id"):
        val = data.get(key)
        if isinstance(val, str) and val.strip():
            return val.strip()
    return None


def run_smoke(
    base_url,
    email,
    password,
    commit_sha=None,
    place_id=None,
    review_place_id=None,
    write_smoke=False,
    cleanup_post=True,
    allow_http_loopback=False,
    timeout=15,
):
    origin = validate_base_url(base_url, allow_http_loopback=allow_http_loopback)
    ssl_ctx = ssl.create_default_context() if origin.startswith("https://") else None
    steps = []
    overall_ok = True

    def record(name, passed, status_code=None, detail=None):
        nonlocal overall_ok
        if not passed:
            overall_ok = False
        entry = {"step": name, "status": "PASS" if passed else "FAIL"}
        if status_code is not None:
            entry["httpStatus"] = status_code
        if detail:
            entry["detail"] = detail
        steps.append(entry)

    # 1. Gateway security boundary: public proxy must NOT expose actuator/internal or accept forged headers.
    try:
        st_act, _ = http_json(origin, "GET", "/actuator/health", timeout=timeout, ssl_context=ssl_ctx)
        record(
            "gateway_blocks_public_actuator",
            st_act in (401, 403, 404),
            st_act,
            "Expected 401/403/404 on public proxy /actuator/health",
        )
    except Exception as exc:
        record("gateway_blocks_public_actuator", False, detail=f"Request error: {type(exc).__name__}")

    try:
        st_int, _ = http_json(
            origin,
            "GET",
            "/internal/pages/probe/is-official/probe",
            timeout=timeout,
            ssl_context=ssl_ctx,
        )
        record(
            "gateway_blocks_internal_routes",
            st_int in (401, 403, 404),
            st_int,
            "Expected 401/403/404 on /internal/** through public proxy",
        )
    except Exception as exc:
        record("gateway_blocks_internal_routes", False, detail=f"Request error: {type(exc).__name__}")

    try:
        st_forged, _ = http_json(
            origin,
            "GET",
            "/api/users/me",
            headers={"X-User-Id": "forged-admin", "X-User-Roles": "ADMIN"},
            timeout=timeout,
            ssl_context=ssl_ctx,
        )
        record(
            "gateway_rejects_unauthenticated_forged_identity",
            st_forged == 401,
            st_forged,
            "Expected 401 on /api/users/me without valid JWT",
        )
    except Exception as exc:
        record("gateway_rejects_unauthenticated_forged_identity", False, detail=f"Request error: {type(exc).__name__}")

    # 2. Auth login (token kept strictly in RAM, never serialized to report or logs).
    token = None
    try:
        st_login, body_login = http_json(
            origin,
            "POST",
            "/api/auth/login",
            body={"email": email, "password": password},
            timeout=timeout,
            ssl_context=ssl_ctx,
        )
        token = extract_access_token(body_login) if st_login == 200 else None
        record(
            "auth_login",
            st_login == 200 and token is not None,
            st_login,
            "Access token issued" if token else "Login failed or missing accessToken",
        )
    except Exception as exc:
        record("auth_login", False, detail=f"Request error: {type(exc).__name__}")

    auth_headers = {"Authorization": f"Bearer {token}"} if token else {}

    # 3. Place read (Guest + Authenticated) -> detail, rating, attributes, posts.
    resolved_place_id = place_id
    try:
        st_guest_places, body_guest_places = http_json(
            origin, "GET", "/api/places?page=0&size=5", timeout=timeout, ssl_context=ssl_ctx
        )
        guest_place_items = _extract_place_items(body_guest_places) if st_guest_places == 200 else []
        if not resolved_place_id and st_guest_places == 200:
            resolved_place_id = extract_first_place_id(body_guest_places)
        if resolved_place_id:
            place_list_detail = f"Resolved placeId={resolved_place_id}"
        elif guest_place_items:
            statuses = sorted(
                {str(item.get("businessStatus")) for item in guest_place_items if isinstance(item, dict)}
            )
            place_list_detail = (
                f"No ACTIVE place found on page 1 (observed statuses={','.join(statuses)}); "
                "pass --place-id explicitly"
            )
        else:
            place_list_detail = "No ACTIVE place returned on page 1"
        record(
            "place_list_guest_read",
            st_guest_places == 200,
            st_guest_places,
            place_list_detail,
        )
    except Exception as exc:
        record("place_list_guest_read", False, detail=f"Request error: {type(exc).__name__}")

    if resolved_place_id:
        encoded_place_id = quote(str(resolved_place_id), safe="")
        for step_name, endpoint in (
            ("place_detail_read", f"/api/places/{encoded_place_id}"),
            ("place_rating_read", f"/api/places/{encoded_place_id}/rating"),
            ("place_attributes_read", f"/api/places/{encoded_place_id}/attributes"),
            ("place_posts_read", f"/api/places/{encoded_place_id}/posts?page=0&size=5"),
        ):
            try:
                st, _ = http_json(
                    origin,
                    "GET",
                    endpoint,
                    headers=auth_headers if token else None,
                    timeout=timeout,
                    ssl_context=ssl_ctx,
                )
                record(step_name, st == 200, st)
            except Exception as exc:
                record(step_name, False, detail=f"Request error: {type(exc).__name__}")
    else:
        record(
            "place_detail_read",
            False,
            detail="Skipped: no ACTIVE placeId available for Place/Post/Review checks (pass --place-id)",
        )

    # 4. Authenticated profile check.
    if token:
        try:
            st_me, _ = http_json(origin, "GET", "/api/users/me", headers=auth_headers, timeout=timeout, ssl_context=ssl_ctx)
            record("auth_session_me", st_me == 200, st_me)
        except Exception as exc:
            record("auth_session_me", False, detail=f"Request error: {type(exc).__name__}")

    # 5. Optional live write smoke (Auth -> Place -> Post SHARE -> Review) when --write-smoke is enabled.
    created_share_id = None
    created_review_id = None
    if write_smoke:
        if not token or not resolved_place_id:
            record("post_share_write_smoke", False, detail="Requires valid login token and placeId")
        else:
            share_key = f"se214-52-smoke-share-{uuid.uuid4()}"
            try:
                st_share, body_share = http_json(
                    origin,
                    "POST",
                    "/api/posts",
                    headers={**auth_headers, "Idempotency-Key": share_key},
                    body={
                        "postType": "SHARE",
                        "visibility": "FRIENDS",
                        "placeId": resolved_place_id,
                        "content": "SE214-52 production smoke check (auto-cleanup)",
                    },
                    timeout=timeout,
                    ssl_context=ssl_ctx,
                )
                created_share_id = extract_post_id(body_share) if st_share in (200, 201) else None
                share_err_code = None if created_share_id else extract_error_code(body_share)
                share_detail = (
                    f"Created shareId={created_share_id}"
                    if created_share_id
                    else (
                        f"SHARE creation failed (code={share_err_code})"
                        if share_err_code
                        else "SHARE creation failed"
                    )
                )
                record(
                    "post_share_write_smoke",
                    st_share in (200, 201) and created_share_id is not None,
                    st_share,
                    share_detail,
                )
            except Exception as exc:
                record("post_share_write_smoke", False, detail=f"Request error: {type(exc).__name__}")

            if created_share_id:
                encoded_share_id = quote(str(created_share_id), safe="")
                try:
                    st_get, _ = http_json(
                        origin,
                        "GET",
                        f"/api/posts/{encoded_share_id}",
                        headers=auth_headers,
                        timeout=timeout,
                        ssl_context=ssl_ctx,
                    )
                    record("post_share_readback", st_get == 200, st_get)
                except Exception as exc:
                    record("post_share_readback", False, detail=f"Request error: {type(exc).__name__}")

                if cleanup_post:
                    try:
                        st_del, _ = http_json(
                            origin,
                            "DELETE",
                            f"/api/posts/{encoded_share_id}",
                            headers=auth_headers,
                            timeout=timeout,
                            ssl_context=ssl_ctx,
                        )
                        record("post_share_cleanup", st_del in (200, 204), st_del)
                    except Exception as exc:
                        record("post_share_cleanup", False, detail=f"Request error: {type(exc).__name__}")

            target_review_place = review_place_id or resolved_place_id
            review_key = f"se214-52-smoke-review-{uuid.uuid4()}"
            try:
                st_rev, body_rev = http_json(
                    origin,
                    "POST",
                    "/api/posts",
                    headers={**auth_headers, "Idempotency-Key": review_key},
                    body={
                        "postType": "REVIEW",
                        "visibility": "FRIENDS",
                        "placeId": target_review_place,
                        "content": "SE214-52 production review smoke check",
                        "review": {"authorScore": 4},
                    },
                    timeout=timeout,
                    ssl_context=ssl_ctx,
                )
                created_review_id = extract_post_id(body_rev) if st_rev in (200, 201) else None
                review_err_code = None if created_review_id else extract_error_code(body_rev)
                review_detail = (
                    f"Created reviewId={created_review_id}"
                    if created_review_id
                    else (
                        f"REVIEW creation failed (code={review_err_code})"
                        if review_err_code
                        else "REVIEW creation failed"
                    )
                )
                record(
                    "review_write_smoke",
                    st_rev in (200, 201) and created_review_id is not None,
                    st_rev,
                    review_detail,
                )
            except Exception as exc:
                record("review_write_smoke", False, detail=f"Request error: {type(exc).__name__}")

            if created_review_id:
                encoded_review_id = quote(str(created_review_id), safe="")
                try:
                    st_get_rev, _ = http_json(
                        origin,
                        "GET",
                        f"/api/posts/{encoded_review_id}",
                        headers=auth_headers,
                        timeout=timeout,
                        ssl_context=ssl_ctx,
                    )
                    record("review_readback", st_get_rev == 200, st_get_rev)
                except Exception as exc:
                    record("review_readback", False, detail=f"Request error: {type(exc).__name__}")

                if cleanup_post:
                    try:
                        st_del_rev, _ = http_json(
                            origin,
                            "DELETE",
                            f"/api/posts/{encoded_review_id}",
                            headers=auth_headers,
                            timeout=timeout,
                            ssl_context=ssl_ctx,
                        )
                        record("review_smoke_cleanup", st_del_rev in (200, 204), st_del_rev)
                    except Exception as exc:
                        record("review_smoke_cleanup", False, detail=f"Request error: {type(exc).__name__}")

    report = {
        "ticket": "SE214-52",
        "observed_at": datetime.now(timezone.utc).isoformat(),
        "base_url": origin,
        "commit_sha": commit_sha,
        "mode": "write-smoke" if write_smoke else "read-only-smoke",
        "place_id": resolved_place_id,
        "overall_status": "PASS" if overall_ok else "FAIL",
        "steps": steps,
    }
    return sanitize_value(report)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="Public HTTPS Gateway origin")
    parser.add_argument("--commit-sha", help="Expected deployed commit SHA for the receipt")
    parser.add_argument("--place-id", help="Optional ACTIVE place ID; defaults to first ACTIVE place from /api/places")
    parser.add_argument("--review-place-id", help="Optional dedicated place ID for REVIEW smoke when --write-smoke is set")
    parser.add_argument("--write-smoke", action="store_true", help="Create and clean up a smoke SHARE & REVIEW")
    parser.add_argument("--no-cleanup", action="store_true", help="Keep created smoke posts for inspection")
    parser.add_argument("--allow-http-loopback", action="store_true", help="Allow http://127.0.0.1 or localhost for local tests")
    parser.add_argument("--timeout", type=int, default=15, help="Per-request HTTP timeout in seconds")
    parser.add_argument("--output", required=True, help="Path to write sanitized JSON smoke receipt")
    args = parser.parse_args()

    email = os.environ.get("SMOKE_EMAIL", "").strip()
    password = os.environ.get("SMOKE_PASSWORD", "")
    if not email or not password:
        raise SystemExit("SMOKE_EMAIL and SMOKE_PASSWORD environment variables are required")

    try:
        report = run_smoke(
            base_url=args.base_url,
            email=email,
            password=password,
            commit_sha=args.commit_sha,
            place_id=args.place_id,
            review_place_id=args.review_place_id,
            write_smoke=args.write_smoke,
            cleanup_post=not args.no_cleanup,
            allow_http_loopback=args.allow_http_loopback,
            timeout=args.timeout,
        )
    except ValueError as exc:
        raise SystemExit(f"Invalid smoke configuration: {exc}")

    out_path = Path(args.output)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    print(report["overall_status"])
    if report["overall_status"] != "PASS":
        raise SystemExit(1)


if __name__ == "__main__":
    main()
