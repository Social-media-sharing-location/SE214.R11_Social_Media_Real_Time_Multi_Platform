"""SE214-26 smoke test against native JARs and disposable PostgreSQL/Redis.

Build with mvn package first. Requires Java 17, psql/createdb/dropdb and redis-server.
Uses PGHOST/PGPORT/PGUSER/PGPASSWORD for the local PostgreSQL connection.
"""
import base64
import argparse
import hashlib
import hmac
import json
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import uuid

ROOT = Path(__file__).resolve().parents[1]
SECRET = "native-smoke-only-secret-at-least-32-bytes"


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def token(actor):
    def encode(value):
        return base64.urlsafe_b64encode(value).rstrip(b"=")
    head = encode(b'{"alg":"HS256","typ":"JWT"}')
    payload = encode(json.dumps({"sub": actor, "type": "access", "roles": ["ADMIN" if actor == "admin" else "USER"],
                                 "iat": int(time.time()), "exp": int(time.time()) + 600}).encode())
    signed = head + b"." + payload
    return (signed + b"." + encode(hmac.new(SECRET.encode(), signed, hashlib.sha256).digest())).decode()


def request(port, path, method="GET", body=None, actor=None, key=None, headers=None):
    headers = dict(headers or {})
    if actor:
        headers["Authorization"] = "Bearer " + token(actor)
    if key:
        headers["Idempotency-Key"] = key
    if body is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(f"http://127.0.0.1:{port}{path}",
                                 data=None if body is None else json.dumps(body).encode(),
                                 method=method, headers=headers)
    try:
        response = urllib.request.urlopen(req, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        raw = response.read()
        return response.status, json.loads(raw) if raw else {}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--proposal-decisions", action="store_true", help="Also exercise SE214-25 approval/rejection via Gateway")
    options = parser.parse_args()
    database = "issue10_smoke_" + uuid.uuid4().hex
    temp_base = Path(os.environ.get("TMPDIR", tempfile.gettempdir())) / "opencode"
    temp_base.mkdir(exist_ok=True)
    log_dir = Path(tempfile.mkdtemp(prefix="issue10-native-", dir=temp_base))
    processes, logs = [], []
    created = False
    host = os.environ.get("PGHOST", "127.0.0.1")
    pg_port = os.environ.get("PGPORT", "5432")
    user = os.environ.get("PGUSER", os.environ.get("USER", "postgres"))
    password = os.environ.get("PGPASSWORD", "")
    env = dict(os.environ, PGHOST=host, PGPORT=pg_port, PGUSER=user, PGPASSWORD=password)
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else shutil.which("java")

    def sql(statement):
        return subprocess.check_output(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-d", database, "-At", "-c", statement], env=env, text=True).strip()

    def start(name, args, extra_env=None):
        log = open(log_dir / (name + ".log"), "w")
        logs.append(log)
        process = subprocess.Popen(args, env=dict(env, **(extra_env or {})), stdout=log, stderr=subprocess.STDOUT)
        processes.append(process)
        return process

    def jar(name, port, schema=None, extra=None):
        config = {
            "server.port": port, "server.address": "127.0.0.1", "jwt.secret": SECRET,
            "spring.config.import": "", "spring.cloud.config.enabled": False,
            "eureka.client.enabled": False, "spring.kafka.listener.auto-startup": False,
            "management.health.defaults.enabled": False,
            "management.tracing.enabled": False,
        }
        if schema:
            config.update({"spring.datasource.url": f"jdbc:postgresql://{host}:{pg_port}/{database}?currentSchema={schema}",
                           "spring.datasource.username": user, "spring.datasource.password": password,
                           "spring.flyway.default-schema": schema, "spring.jpa.properties.hibernate.default_schema": schema})
        config.update(extra or {})
        folder = "infra" if name == "api-gateway" else "services"
        process = start(name, [java, "-Xmx192m", "-jar", str(ROOT / folder / name / "target" / (name + ".jar"))],
                        {"SPRING_APPLICATION_JSON": json.dumps(config)})
        deadline = time.monotonic() + 75
        while time.monotonic() < deadline:
            if process.poll() is not None:
                raise RuntimeError(f"{name} exited; inspect {log_dir}")
            try:
                status, _ = request(port, "/actuator/health")
                if status == 200:
                    return
            except (OSError, urllib.error.URLError):
                pass
            time.sleep(0.2)  # Readiness polling, bounded by deadline and child liveness.
        raise RuntimeError(f"{name} did not become ready; inspect {log_dir}")

    try:
        subprocess.run(["createdb", database], env=env, check=True)
        created = True
        sql("create schema smoke_auth; create schema smoke_user; create schema smoke_post;")
        auth, users, posts, gateway, redis = [free_port() for _ in range(5)]
        start("redis", ["redis-server", "--bind", "127.0.0.1", "--port", str(redis), "--save", "", "--appendonly", "no", "--dir", str(log_dir)])
        jar("auth-service", auth, "smoke_auth")
        jar("user-service", users, "smoke_user")
        jar("post-service", posts, "smoke_post", {
            "spring.cloud.openfeign.client.config.postAccountClient.url": f"http://127.0.0.1:{auth}",
            "spring.cloud.openfeign.client.config.postRelationshipClient.url": f"http://127.0.0.1:{users}",
            "post.outbox.delay-ms": 3600000,
        })
        jar("api-gateway", gateway, extra={
            "spring.data.redis.port": redis,
            "spring.cloud.gateway.routes": [{"id": "post-smoke", "uri": f"http://127.0.0.1:{posts}",
                "predicates": ["Path=/api/posts/**,/api/place-proposals/**"], "filters": [{"name": "RequestRateLimiter", "args": {
                    "redis-rate-limiter.replenishRate": 100, "redis-rate-limiter.burstCapacity": 200,
                    "key-resolver": "#{@userOrIpKeyResolver}"}}]}],
        })
        sql("""insert into smoke_auth.accounts(id,email,password_hash,status,full_name,created_at)
               values ('actor','actor@test.invalid','unused','ACTIVE','Actor',now()),
                      ('other','other@test.invalid','unused','ACTIVE','Other',now());
               insert into smoke_auth.account_roles values ('actor','USER'),('other','USER');
               insert into smoke_post.places(id,name,primary_category_id) values ('place','Cafe','cafe');
               insert into smoke_post.place_proposals(id,proposer_id,name,primary_category_id)
               values ('proposal','actor','Cafe','cafe');""")
        body = {"postType": "REVIEW", "visibility": "PUBLIC", "placeId": "place", "content": "Native cafe test", "review": {"authorScore": 5}}
        status, first = request(gateway, "/api/posts", "POST", body, "actor", "create", {"X-User-Id": "forged"})
        assert status == 201, (status, first)
        post_id = first["data"]["postId"]
        assert sql("select author_id from smoke_post.posts where id='" + post_id + "'") == "actor"
        status, replay = request(gateway, "/api/posts", "POST", body, "actor", "create")
        assert status == 201 and replay["data"] == first["data"]
        assert request(gateway, "/api/posts/" + post_id)[0] == 200
        assert request(gateway, "/api/posts/" + post_id, actor="other")[0] == 200
        sql("insert into smoke_user.blocks(id,blocker_id,blocked_id,created_at) values ('block','other','actor',now())")
        assert request(gateway, "/api/posts/" + post_id, actor="other")[0] == 404
        body = {"postType": "SHARE", "visibility": "PUBLIC", "placeProposalId": "proposal", "content": "Pending native cafe"}
        status, pending = request(gateway, "/api/posts", "POST", body, "actor", "pending")
        assert status == 201, (status, pending)
        pending_id = pending["data"]["postId"]
        assert request(gateway, "/api/posts/" + pending_id)[0] == 404
        status, owner = request(gateway, "/api/posts/" + pending_id, actor="actor")
        assert status == 200 and owner["data"]["accessMode"] == "OWNER_STATE"
        status, batch = request(gateway, "/api/posts/batch?ids=" + pending_id, actor="actor")
        assert status == 200 and batch["data"] == []
        status, denied = request(gateway, "/api/posts/" + post_id, "PUT", {"content": "Bypass"}, "actor")
        assert status == 409 and denied["code"] == "USE_TYPED_PATCH"
        assert sql("select count(*) from smoke_post.posts") == "2"
        assert sql("select count(*) from smoke_post.review_creation_ledger") == "1"
        assert sql("select count(*) from smoke_post.post_outbox") == "1"
        print("PASS: native Gateway/Auth/User/Post; identity stripping, create/replay, Block, pending owner/batch visibility, legacy PUT guard and final DB/outbox state")
        if options.proposal_decisions:
            sql("""insert into smoke_auth.accounts(id,email,password_hash,status,full_name,created_at)
                   values ('admin','admin@test.invalid','unused','ACTIVE','Admin',now());
                   insert into smoke_auth.account_roles values ('admin','ADMIN');
                   update smoke_post.place_proposals set address='Confirmed',latitude=10,longitude=106 where id='proposal';
                   insert into smoke_post.proposal_images values ('proposal','image');
                   insert into smoke_post.place_proposals(id,proposer_id,name,primary_category_id,address,latitude,longitude)
                   values ('rejected-proposal','actor','Rejected cafe','cafe','Address',10,106);
                   insert into smoke_post.proposal_images values ('rejected-proposal','image');""")
            approval = {"decision": "APPROVE"}
            path = "/api/place-proposals/proposal/decision"
            assert request(gateway, path, "POST", approval, "actor", "forbidden", {"X-User-Roles": "ADMIN"})[0] == 403
            assert request(gateway, path, "POST", approval, headers={"X-User-Id": "admin", "X-User-Roles": "ADMIN"})[0] == 401
            status, decision = request(gateway, path, "POST", approval, "admin", "approve")
            assert status == 200 and decision["data"]["status"] == "APPROVED", (status, decision)
            status, replay = request(gateway, path, "POST", approval, "admin", "approve")
            assert status == 200 and replay["data"] == decision["data"]
            assert request(gateway, path, "POST", {"decision": "REJECT", "reason": "Opposite"}, "admin", "opposite")[0] == 409

            def wait_state(post_id, expected):
                deadline = time.monotonic() + 15
                while time.monotonic() < deadline:
                    if sql("select publish_status from smoke_post.posts where id='" + post_id + "'") == expected:
                        return
                    time.sleep(0.1)  # Poll final DB state, not a fixed synchronization delay.
                raise AssertionError("Post did not reach " + expected)

            wait_state(pending_id, "PUBLISHED")
            assert request(gateway, "/api/posts/" + pending_id)[0] == 200
            body = {"postType": "REVIEW", "visibility": "FRIENDS", "placeProposalId": "rejected-proposal",
                    "content": "Rejected pending review", "review": {"authorScore": 5}}
            status, rejected = request(gateway, "/api/posts", "POST", body, "actor", "pending-rejection")
            assert status == 201, (status, rejected)
            rejected_id = rejected["data"]["postId"]
            status, rejection = request(gateway, "/api/place-proposals/rejected-proposal/decision", "POST",
                                        {"decision": "REJECT", "reason": "Cannot verify location"}, "admin", "reject")
            assert status == 200 and rejection["data"]["status"] == "REJECTED", (status, rejection)
            wait_state(rejected_id, "DISCARDED")
            assert request(gateway, "/api/posts/" + rejected_id)[0] == 404
            assert request(gateway, "/api/posts/" + rejected_id, actor="actor")[1]["data"]["publishStatus"] == "DISCARDED"
            assert sql("select count(*) from smoke_post.places") == "2"
            assert sql("select count(*) from smoke_post.post_outbox where event_type='POST_CREATED'") == "2"
            assert sql("select count(*) from smoke_post.post_outbox where event_type='POST_DISCARDED'") == "1"
            assert sql("select payload->>'recipientId' from smoke_post.post_outbox where event_type='POST_DISCARDED'") == "actor"
            print("PASS: SE214-25 native decisions; real Auth ADMIN check, spoofing denied, approval/replay/conflict, async publish, rejection/discard and notification outbox")
        print("Logs:", log_dir)
    finally:
        for process in reversed(processes):
            if process.poll() is None:
                process.terminate()
        for process in processes:
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()
        for log in logs:
            log.close()
        if created:
            subprocess.run(["dropdb", database], env=env, check=True)


if __name__ == "__main__":
    main()
