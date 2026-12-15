"""Seed DEMO data on a deployed environment through the public API only.

Purpose: give the AI services (recommendation, chatbot) demo users, places, reviews and
friendships to work on. The script never touches a database and never calls /internal.

WARNING: only demo accounts (@example.test); never use real user data.

Run (secrets come from the environment, never from the command line or the source):
    $env:SEED_ADMIN_EMAIL = '<existing admin account>'
    $env:SEED_ADMIN_PASSWORD = '<admin password>'
    $env:SEED_USER_PASSWORD = '<password given to every demo user>'
    python infra/azure/seed_demo.py --base-url https://<backend-host> [--dry-run]

The Admin account must already exist: the script does not bootstrap one.
Re-running is safe: existing users, places, reviews and friendships are detected and skipped.

Flow:
    Bước 1: validate arguments / environment, log in the Admin account.
    Bước 2: register (or log in) the demo users.
    Bước 3: create each demo place through the real flow (user proposes -> Admin approves ->
            Admin sets price level / area / outing facts); skip places that already exist.
    Bước 4: post the demo reviews as their authors.
    Bước 5: create the friendships (request + accept).
    Bước 6: print a summary; exit code is non-zero when any item failed.

AI analysis happens when each demo user opens "Gu của bạn" / "Khám phá" (or when Kafka events
are consumed), so recommendations only appear after that.
"""
import argparse
from dataclasses import dataclass
import json
import os
import struct
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import urlencode, urlsplit
import uuid
import zlib

CREATED, EXISTED, FAILED = "created", "existed", "failed"
KINDS = ("users", "places", "reviews", "friendships")
REQUIRED_ENV = ("SEED_ADMIN_EMAIL", "SEED_ADMIN_PASSWORD", "SEED_USER_PASSWORD")
RETRYABLE_STATUSES = {429, 500, 502, 503, 504}
MAX_ATTEMPTS = 4
LOOPBACK_HOSTS = {"127.0.0.1", "localhost", "::1"}


@dataclass(frozen=True)
class Place:
    key: str
    name: str
    category: str
    address: str
    latitude: float
    longitude: float
    price_level: str


@dataclass(frozen=True)
class User:
    key: str
    full_name: str
    email: str
    phone: str


@dataclass(frozen=True)
class Review:
    user: str
    place: str
    stars: int
    visibility: str
    content: str
    attributes: dict


PLACES = [
    Place("demo-cafe-thu-vien", "Cà phê Thư Viện (demo)", "cafe", "15 Lý Tự Trọng, Quận 1", 10.7769, 106.7009, "MODERATE"),
    Place("demo-cafe-may", "Mây Coffee (demo)", "cafe", "33 Nguyễn Thị Minh Khai, Quận 1", 10.7790, 106.6950, "MODERATE"),
    Place("demo-cafe-ban-cong", "Ban Công Cafe (demo)", "cafe", "9 Đồng Khởi, Quận 1", 10.7760, 106.7040, "UPSCALE"),
    Place("demo-cafe-sach", "Góc Sách (demo)", "cafe", "41 Võ Văn Tần, Quận 3", 10.7765, 106.6905, "BUDGET"),
    Place("demo-cafe-o-to", "Cà phê Ồn Ào (demo)", "cafe", "70 Bùi Viện, Quận 1", 10.7673, 106.6935, "BUDGET"),
    Place("demo-cafe-xanh", "Xanh Garden (demo)", "cafe", "12 Kha Vạn Cân, Thủ Đức", 10.8492, 106.7610, "MODERATE"),
    Place("demo-pho-gia", "Phở Gia Truyền (demo)", "restaurant-food", "49 Bát Đàn, Quận 1", 10.7701, 106.6950, "BUDGET"),
    Place("demo-com-tam", "Cơm Tấm Sài Gòn (demo)", "restaurant-food", "84 Đặng Văn Bi, Thủ Đức", 10.8510, 106.7580, "BUDGET"),
    Place("demo-lau-nam", "Lẩu Nấm Xanh (demo)", "restaurant-food", "120 Pasteur, Quận 3", 10.7800, 106.6930, "MODERATE"),
    Place("demo-sushi", "Sushi Mộc (demo)", "restaurant-food", "5 Thái Văn Lung, Quận 1", 10.7790, 106.7050, "UPSCALE"),
    Place("demo-banh-mi", "Bánh Mì Phố (demo)", "restaurant-food", "26 Lê Thánh Tôn, Quận 1", 10.7795, 106.7010, "BUDGET"),
    Place("demo-shop-moc", "Shop Mộc (demo)", "fashion-store", "60 Lê Lợi, Quận 1", 10.7730, 106.7000, "MODERATE"),
    Place("demo-shop-linen", "Linen House (demo)", "fashion-store", "18 Nguyễn Trãi, Quận 1", 10.7680, 106.6920, "UPSCALE"),
    Place("demo-shop-street", "Street Vibe (demo)", "fashion-store", "88 Võ Văn Ngân, Thủ Đức", 10.8500, 106.7700, "BUDGET"),
]

# Reserved demo phone range 0911000181-0911000186 (same as the local seed).
USERS = [
    User("minh", "Minh Học Bài", "minh.demo@example.test", "0911000181"),
    User("lan", "Lan Ăn Ngon", "lan.demo@example.test", "0911000182"),
    User("hung", "Hùng Thời Trang", "hung.demo@example.test", "0911000183"),
    User("vy", "Vy Thích Chill", "vy.demo@example.test", "0911000184"),
    User("khoa", "Khoa Tiết Kiệm", "khoa.demo@example.test", "0911000185"),
    User("mai", "Mai Đa Năng", "mai.demo@example.test", "0911000186"),
]

# The two FRIENDS reviews (lan/demo-lau-nam, mai/demo-shop-moc) are kept to exercise BR-09.
REVIEWS = [
    Review("minh", "demo-cafe-thu-vien", 5, "PUBLIC", "Không gian rất yên tĩnh, ngồi học cả buổi không ai làm phiền. Nhiều ổ cắm, wifi mạnh.", {"quiet-space": 5, "study-work-friendly": 5}),
    Review("minh", "demo-cafe-sach", 5, "PUBLIC", "Quán nhỏ nhưng yên, có kệ sách, giá rẻ, rất hợp để ôn thi.", {"quiet-space": 5, "study-work-friendly": 5, "drink-quality": 3}),
    Review("minh", "demo-cafe-o-to", 2, "PUBLIC", "Nhạc mở quá to, không thể tập trung học được. Đồ uống bình thường.", {"quiet-space": 1, "study-work-friendly": 1}),
    Review("minh", "demo-cafe-may", 4, "PUBLIC", "Khá yên tĩnh buổi sáng, cà phê muối ngon, ổ cắm hơi ít.", {"quiet-space": 4, "drink-quality": 5}),
    Review("lan", "demo-pho-gia", 5, "PUBLIC", "Nước dùng đậm đà, thịt mềm, đúng vị phở Bắc. Quán hơi chật nhưng sạch sẽ.", {"food-quality": 5, "hygiene": 4}),
    Review("lan", "demo-sushi", 5, "PUBLIC", "Cá rất tươi, trình bày đẹp, nhân viên phục vụ chu đáo. Giá hơi cao.", {"food-quality": 5, "staff-attitude": 5}),
    Review("lan", "demo-banh-mi", 4, "PUBLIC", "Bánh mì giòn, pate ngon, giá rẻ. Chỗ ngồi hơi ít.", {"food-quality": 5}),
    Review("lan", "demo-lau-nam", 4, "FRIENDS", "Lẩu nấm thanh, nhiều rau, không gian thoải mái cho nhóm bạn.", {"food-quality": 4, "comfortable-space": 5}),
    Review("lan", "demo-cafe-ban-cong", 5, "PUBLIC", "Đồ uống ngon, view ban công nhìn ra phố rất chill, hơi ồn buổi tối.", {"drink-quality": 5, "quiet-space": 3}),
    Review("hung", "demo-shop-moc", 5, "PUBLIC", "Mẫu mã đa dạng, chất liệu tốt, phòng thử rộng và sáng.", {"style-variety": 5, "fitting-room": 5}),
    Review("hung", "demo-shop-linen", 4, "PUBLIC", "Đồ linen đẹp, nhân viên tư vấn nhiệt tình nhưng giá khá cao.", {"fashion-staff-attitude": 5, "value-for-money": 3}),
    Review("hung", "demo-shop-street", 3, "PUBLIC", "Giá rẻ, nhiều mẫu streetwear nhưng phòng thử chật và nóng.", {"style-variety": 4, "fitting-room": 2, "value-for-money": 5}),
    Review("vy", "demo-cafe-ban-cong", 5, "PUBLIC", "View đẹp, nhạc acoustic nhẹ nhàng, hợp hẹn hò buổi tối.", {"drink-quality": 4}),
    Review("vy", "demo-cafe-xanh", 5, "PUBLIC", "Sân vườn nhiều cây xanh, mát mẻ, ngồi chill cả chiều cuối tuần.", {"quiet-space": 4, "drink-quality": 4}),
    Review("vy", "demo-sushi", 4, "PUBLIC", "Không gian ấm cúng, hợp đi hẹn hò, món ăn ngon.", {"food-quality": 4}),
    Review("vy", "demo-lau-nam", 4, "PUBLIC", "Không gian rộng rãi thoải mái, đồ ăn ổn, nhân viên dễ thương.", {"comfortable-space": 5, "staff-attitude": 4}),
    Review("khoa", "demo-com-tam", 5, "PUBLIC", "Cơm tấm sườn nướng thơm, giá sinh viên, phục vụ nhanh.", {"food-quality": 5, "hygiene": 4}),
    Review("khoa", "demo-banh-mi", 5, "PUBLIC", "Rẻ mà no, bánh nóng giòn, ăn nhanh trước giờ học.", {"food-quality": 5}),
    Review("khoa", "demo-cafe-sach", 4, "PUBLIC", "Giá rẻ, yên tĩnh, có ổ cắm, hơi ít chỗ ngồi giờ cao điểm.", {"quiet-space": 4, "study-work-friendly": 4}),
    Review("khoa", "demo-shop-street", 4, "PUBLIC", "Đồ rẻ, mẫu hợp sinh viên, đáng tiền.", {"value-for-money": 5}),
    Review("mai", "demo-cafe-thu-vien", 4, "PUBLIC", "Yên tĩnh, phù hợp làm việc, cà phê hơi nhạt.", {"quiet-space": 5, "drink-quality": 3}),
    Review("mai", "demo-pho-gia", 4, "PUBLIC", "Phở ngon nhưng bàn ghế hơi bẩn, phải chờ lâu.", {"food-quality": 5, "hygiene": 2}),
    Review("mai", "demo-shop-moc", 4, "FRIENDS", "Đồ đẹp, phòng thử thoải mái, giá hợp lý.", {"fitting-room": 4, "value-for-money": 4}),
    Review("mai", "demo-cafe-o-to", 2, "PUBLIC", "Quá ồn, nhạc to, không ngồi lâu được.", {"quiet-space": 1}),
    Review("mai", "demo-com-tam", 4, "PUBLIC", "Cơm ngon, quán sạch, giá rẻ.", {"food-quality": 4, "hygiene": 4}),
]

# (sender, receiver) demo user keys; the local-only "an" account does not exist on production.
FRIENDSHIPS = [("minh", "lan"), ("minh", "mai"), ("lan", "vy"), ("hung", "khoa"), ("vy", "mai")]

# Verified venue facts per price level: (capacity, wheelchairAccessible, maxSpendPerPerson in VND).
OUTING_FACTS = {
    "BUDGET": (30, False, 80_000),
    "MODERATE": (50, True, 200_000),
    "UPSCALE": (80, True, 500_000),
    "LUXURY": (120, True, 1_500_000),
}


class SeedError(Exception):
    """One seed item failed; the run records it and moves on to the next item."""


@dataclass
class Response:
    status: int
    payload: object

    @property
    def data(self):
        return self.payload.get("data") if isinstance(self.payload, dict) else None


def http_transport(method, url, headers, body):
    """Real HTTP call. Tests replace this with a fake so no network is used."""
    request = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=30) as resp:
            raw, status = resp.read(), resp.status
    except urllib.error.HTTPError as err:
        raw, status = err.read(), err.code
    try:
        payload = json.loads(raw.decode("utf-8")) if raw else None
    except ValueError:
        payload = None
    return status, payload


class Api:
    """Thin client for the public gateway: auth header, JSON/multipart bodies and bounded retry."""

    def __init__(self, base_url, transport=http_transport, sleep=time.sleep):
        self.base_url = base_url
        self.transport = transport
        self.sleep = sleep

    def call(self, method, path, token=None, body=None, headers=None, raw_body=None):
        req_headers = {"Accept": "application/json"}
        data = raw_body
        if body is not None:
            data = json.dumps(body).encode("utf-8")
            req_headers["Content-Type"] = "application/json"
        if token:
            req_headers["Authorization"] = f"Bearer {token}"
        req_headers.update(headers or {})
        for attempt in range(1, MAX_ATTEMPTS + 1):
            try:
                status, payload = self.transport(method, self.base_url + path, req_headers, data)
            except OSError:
                status, payload = 0, None
            transient = status == 0 or status in RETRYABLE_STATUSES
            if not transient or attempt == MAX_ATTEMPTS:
                return Response(status, payload)
            self.sleep(1.5 * attempt)

    def expect(self, response, path, ok=(200, 201)):
        if response.status not in ok:
            raise SeedError(f"{path} -> HTTP {response.status}")
        return response


@dataclass
class Summary:
    counts: dict

    @classmethod
    def empty(cls):
        return cls({kind: {CREATED: 0, EXISTED: 0, FAILED: 0} for kind in KINDS})

    def add(self, kind, outcome):
        self.counts[kind][outcome] += 1

    @property
    def failed(self):
        return sum(c[FAILED] for c in self.counts.values())

    def render(self):
        lines = [f"{'kind':<13}{CREATED:>9}{EXISTED:>9}{FAILED:>9}"]
        for kind, c in self.counts.items():
            lines.append(f"{kind:<13}{c[CREATED]:>9}{c[EXISTED]:>9}{c[FAILED]:>9}")
        return "\n".join(lines)


def attempt(summary, kind, label, action):
    """Run one seed item. Returns (ok, value); a failure is logged and counted, never raised."""
    try:
        outcome, value = action()
    except SeedError as err:
        print(f"  [{FAILED}] {kind} {label}: {err}")
        summary.add(kind, FAILED)
        return False, None
    print(f"  [{outcome}] {kind} {label}")
    summary.add(kind, outcome)
    return True, value


def unavailable(reason):
    """Fail an item whose prerequisite (user or place) could not be prepared earlier."""
    raise SeedError(reason)


def tiny_png(width=8, height=8, rgb=(120, 160, 200)):
    """A small valid solid-colour PNG, built in memory so the script ships no binary asset."""
    def chunk(tag, payload):
        body = tag + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    row = b"\x00" + bytes(rgb) * width
    return (b"\x89PNG\r\n\x1a\n"
            + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(row * height))
            + chunk(b"IEND", b""))


def multipart_body(purpose, filename, content):
    boundary = uuid.uuid4().hex
    parts = (
        f'--{boundary}\r\nContent-Disposition: form-data; name="purpose"\r\n\r\n{purpose}\r\n'.encode()
        + f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{filename}"\r\n'
          f"Content-Type: image/png\r\n\r\n".encode()
        + content + f"\r\n--{boundary}--\r\n".encode()
    )
    return parts, f"multipart/form-data; boundary={boundary}"


def area_for(address):
    """Map a demo address to a seeded area id (post-service migration V9); Quan 1 is the default."""
    if "Thủ Đức" in address:
        return "hcm-thu-duc"
    if "Quận 3" in address:
        return "hcm-quan-3"
    return "hcm-quan-1"


def idempotency_header():
    # A fresh key per logical operation: a re-run is then answered by the server's own
    # duplicate rules (409 / existing place) instead of replaying a cached response.
    return {"Idempotency-Key": str(uuid.uuid4())}


def login(api, email, password):
    path = "/api/auth/login"
    response = api.expect(api.call("POST", path, body={"email": email, "password": password}), path)
    return response.data["accountId"], response.data["accessToken"]


def ensure_user(api, user, password):
    path = "/api/auth/register"
    registered = api.call("POST", path, body={
        "fullName": user.full_name, "email": user.email, "phone": user.phone, "password": password})
    # 409 means the account already exists from an earlier run: just log in.
    if registered.status not in (200, 201, 409):
        raise SeedError(f"{path} -> HTTP {registered.status}")
    outcome = EXISTED if registered.status == 409 else CREATED
    return outcome, login(api, user.email, password)


def find_place(api, name):
    """Exact-name lookup; `q` is a fuzzy keyword search so the result is filtered again."""
    path = "/api/places?" + urlencode({"q": name, "size": 100})
    items = (api.expect(api.call("GET", path), path).data or {}).get("content", [])
    return next((item for item in items if item.get("name") == name), None)


def put_outing_facts(api, admin_token, place, place_id):
    """Full-replace PUT, so repeating it is harmless."""
    capacity, wheelchair, max_spend = OUTING_FACTS[place.price_level]
    path = f"/api/places/{place_id}/outing-facts"
    api.expect(api.call("PUT", path, admin_token, {
        "capacity": capacity, "wheelchairAccessible": wheelchair, "maxSpendPerPerson": max_spend}), path)


def patch_price_area(api, admin_token, place, place_id):
    path = f"/api/places/{place_id}"
    api.expect(api.call("PATCH", path, admin_token, {
        "priceLevel": place.price_level, "areaId": area_for(place.address)}), path)


def ensure_place(api, admin_token, proposer_token, place):
    existing = find_place(api, place.name)
    if existing:
        # Outing facts cannot be read back from the public API, so a place with price/area may still lack
        # them (an earlier run died between the two calls). The PUT is an idempotent full replace: always re-send.
        put_outing_facts(api, admin_token, place, existing["id"])
        if existing.get("priceLevel") is None or existing.get("area") is None:
            patch_price_area(api, admin_token, place, existing["id"])
        return EXISTED, existing["id"]

    body, content_type = multipart_body("POST", "demo.png", tiny_png())
    path = "/api/media/upload"
    image_id = api.expect(api.call("POST", path, proposer_token, headers={"Content-Type": content_type},
                                   raw_body=body), path).data["id"]
    address = f"{place.address}, TP.HCM"
    path = "/api/place-proposals"
    proposal_id = api.expect(api.call("POST", path, proposer_token, {
        "name": place.name, "primaryCategoryId": place.category, "imageIds": [image_id],
        "address": address, "latitude": place.latitude, "longitude": place.longitude,
    }, idempotency_header()), path).data["id"]
    path = f"/api/place-proposals/{proposal_id}/decision"
    place_id = api.expect(api.call("POST", path, admin_token, {
        "decision": "APPROVE",
        "location": {"address": address, "latitude": place.latitude, "longitude": place.longitude},
    }, idempotency_header()), path).data["placeId"]
    # Facts first, price/area last: if this run dies in between, the next run still sees price/area missing.
    put_outing_facts(api, admin_token, place, place_id)
    patch_price_area(api, admin_token, place, place_id)
    return CREATED, place_id


def post_review(api, token, place_id, review):
    path = "/api/posts"
    response = api.call("POST", path, token, {
        "postType": "REVIEW", "visibility": review.visibility, "placeId": place_id, "content": review.content,
        "review": {"authorScore": review.stars,
                   "attributes": [{"attributeId": k, "score": v} for k, v in review.attributes.items()]},
    }, idempotency_header())
    # One REVIEW per (author, place) every 30 days: 409 REVIEW_COOLDOWN means it was already posted.
    if response.status == 409:
        return EXISTED, None
    api.expect(response, path)
    return CREATED, None


def befriend(api, sender, receiver):
    path = f"/api/users/{receiver[0]}/friend-request"
    sent = api.call("POST", path, sender[1])
    if sent.status == 409:
        # 409 only says "a relationship exists": it may be a request an earlier run sent but failed to accept.
        # Ask the receiver for the real status and finish the accept instead of reporting it done.
        return settle_existing_friendship(api, sender, receiver)
    api.expect(sent, path)
    accept_request(api, receiver[1], sent.data["id"])
    return CREATED, None


def accept_request(api, addressee_token, friendship_id):
    path = f"/api/users/friend-requests/{friendship_id}/accept"
    api.expect(api.call("PUT", path, addressee_token), path)


def settle_existing_friendship(api, sender, receiver):
    path = f"/api/users/{sender[0]}/friendship-status"
    data = api.expect(api.call("GET", path, receiver[1]), path).data or {}
    status, friendship_id = data.get("status"), data.get("friendshipId")
    if status == "FRIENDS":
        return EXISTED, None
    if status in ("PENDING_RECEIVED", "PENDING_SENT") and friendship_id:
        # Only the addressee may accept: the receiver, unless the receiver had sent the request to the sender.
        accept_request(api, (receiver if status == "PENDING_RECEIVED" else sender)[1], friendship_id)
        return CREATED, None
    raise SeedError(f"{path} -> unexpected friendship status {status!r}")


def print_plan():
    print("Dry run - nothing is sent. Planned seed:")
    print(f"  users:       {len(USERS)}")
    print(f"  places:      {len(PLACES)}")
    print(f"  reviews:     {len(REVIEWS)}")
    print(f"  friendships: {len(FRIENDSHIPS)}")


def normalize_base_url(value):
    parts = urlsplit(value or "")
    local_http = parts.scheme == "http" and parts.hostname in LOOPBACK_HOSTS
    if not parts.hostname or (parts.scheme != "https" and not local_http) or parts.path not in ("", "/") \
            or parts.query or parts.fragment or parts.username or parts.password:
        raise ValueError("--base-url must be an https origin such as https://<backend-host>")
    return value.rstrip("/")


def run_seed(api, admin_email, admin_password, user_password):
    summary = Summary.empty()

    # Bước 1: log in the Admin account (needed to approve places).
    print("Bước 1: log in Admin")
    try:
        _, admin_token = login(api, admin_email, admin_password)
    except SeedError as err:
        print(f"Cannot log in the Admin account: {err}", file=sys.stderr)
        return None

    # Bước 2: demo users.
    print("Bước 2: demo users")
    accounts = {}
    for user in USERS:
        ok, account = attempt(summary, "users", user.email, lambda u=user: ensure_user(api, u, user_password))
        if ok:
            accounts[user.key] = account

    # Bước 3: demo places. A demo user proposes each place; the proposer rotates over the users.
    print("Bước 3: demo places")
    place_ids = {}
    proposers = [accounts[u.key] for u in USERS if u.key in accounts]
    for index, place in enumerate(PLACES):
        if not proposers:
            attempt(summary, "places", place.name, lambda: unavailable("no demo user available"))
            continue
        proposer = proposers[index % len(proposers)]
        ok, place_id = attempt(summary, "places", place.name,
                               lambda p=place, t=proposer[1]: ensure_place(api, admin_token, t, p))
        if ok:
            place_ids[place.key] = place_id

    # Bước 4: reviews, posted by their authors through the real API.
    print("Bước 4: reviews")
    for review in REVIEWS:
        label = f"{review.user} -> {review.place}"
        account, place_id = accounts.get(review.user), place_ids.get(review.place)
        if account is None or place_id is None:
            attempt(summary, "reviews", label, lambda: unavailable("user or place unavailable"))
            continue
        attempt(summary, "reviews", label, lambda a=account, p=place_id, r=review: post_review(api, a[1], p, r))

    # Bước 5: friendships.
    print("Bước 5: friendships")
    for sender_key, receiver_key in FRIENDSHIPS:
        label = f"{sender_key} <-> {receiver_key}"
        sender, receiver = accounts.get(sender_key), accounts.get(receiver_key)
        if sender is None or receiver is None:
            attempt(summary, "friendships", label, lambda: unavailable("user unavailable"))
            continue
        attempt(summary, "friendships", label, lambda s=sender, r=receiver: befriend(api, s, r))
    return summary


def main(argv=None, env=None, transport=http_transport, sleep=time.sleep):
    parser = argparse.ArgumentParser(description="Seed demo data through the public API.")
    parser.add_argument("--base-url", help="Backend origin, e.g. https://<backend-host>")
    parser.add_argument("--dry-run", action="store_true", help="Print the plan and send nothing")
    args = parser.parse_args(argv)
    env = os.environ if env is None else env

    if args.dry_run:
        print_plan()
        return 0

    missing = [name for name in REQUIRED_ENV if not env.get(name)]
    if missing or not args.base_url:
        if not args.base_url:
            print("Missing required argument: --base-url", file=sys.stderr)
        if missing:
            print("Missing required environment variables: " + ", ".join(missing), file=sys.stderr)
        return 2
    try:
        base_url = normalize_base_url(args.base_url)
    except ValueError as err:
        print(err, file=sys.stderr)
        return 2

    api = Api(base_url, transport, sleep)
    summary = run_seed(api, env["SEED_ADMIN_EMAIL"], env["SEED_ADMIN_PASSWORD"], env["SEED_USER_PASSWORD"])
    if summary is None:
        return 1

    # Bước 6: summary.
    print("Bước 6: summary")
    print(summary.render())
    print("AI analysis runs when each demo user opens the recommendation pages (or on Kafka events).")
    return 1 if summary.failed else 0


if __name__ == "__main__":
    # Item names are Vietnamese; make the console output safe on non-UTF-8 Windows code pages.
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
