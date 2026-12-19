"""Connected browser E2E suite for SE214-51 Sprint 2 UI wiring:
- Community Rating (SE214-31) on /places/[id] and /post/[id]
- Typed 2-Edit SHARE & REVIEW (SE214-32, SE214-63)
- Place Closure Rules (SE214-60) across TEMPORARILY_CLOSED & PERMANENTLY_CLOSED,
  light/dark themes, VI/EN locales, desktop (1440x900) and mobile (375x812).
"""
import json
import os
import urllib.error
import urllib.request

from test_connected_screens import navigate
from test_next import BASE_URL, check, click, escape, input_text, poll

FIXTURE = os.environ.get("FIXTURE_URL", "http://127.0.0.1:3399")
USER1_TOKEN = "access-user-1"
USER2_TOKEN = "access-user-2"

ACTIVE_PLACE = {
    "id": "place-s2-active",
    "name": "Cà phê Sprint 2",
    "primaryCategoryId": "cafe",
    "secondaryCategoryIds": [],
    "businessStatus": "ACTIVE",
    "recordStatus": "ACTIVE",
    "location": {"address": "227 Nguyễn Văn Cừ", "latitude": 10.77, "longitude": 106.66},
}

TEMP_CLOSED_PLACE = {
    "id": "place-s2-temp",
    "name": "Quán Tạm Đóng",
    "primaryCategoryId": "cafe",
    "secondaryCategoryIds": [],
    "businessStatus": "TEMPORARILY_CLOSED",
    "recordStatus": "ACTIVE",
    "location": {"address": "12 Lê Lợi", "latitude": 10.78, "longitude": 106.70},
}

PERM_CLOSED_PLACE = {
    "id": "place-s2-perm",
    "name": "Quán Đóng Vĩnh Viễn",
    "primaryCategoryId": "cafe",
    "secondaryCategoryIds": [],
    "businessStatus": "PERMANENTLY_CLOSED",
    "recordStatus": "ACTIVE",
    "location": {"address": "88 Đồng Khởi", "latitude": 10.775, "longitude": 106.705},
}


def req(path, body=None, method="POST", token=None, idempotency_key=None):
    payload = None if body is None else json.dumps(body).encode()
    headers = {"Content-Type": "application/json", **({"Authorization": f"Bearer {token}"} if token else {})}
    if idempotency_key:
        headers["Idempotency-Key"] = idempotency_key
    request_obj = urllib.request.Request(FIXTURE + path, data=payload, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request_obj, timeout=10) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        return error.code, json.load(error)


def state():
    return req("/__test/state", method="GET")[1]


def seed_place(place):
    status, _ = req("/__test/seed-place", {"place": place})
    assert status == 200, (place["id"], status)


def rating_puts():
    return [r for r in state()["requests"] if r["method"] == "PUT" and r["path"].endswith("/community-rating")]


DIALOG = '[data-testid="rating-confirm-dialog"]'


async def login(browser, email):
    await browser.evaluate("if (location.origin && location.origin.startsWith('http')) sessionStorage.clear()")
    await navigate(browser, "/login", "#login-email")
    await input_text(browser, "#login-email", email)
    await input_text(browser, "#login-password", "Passw0rd!test")
    await click(browser, ".login-submit")
    await poll(browser, "location.pathname === '/' && document.querySelector('#composerToggle')", f"login {email}", timeout=30)


async def open_menu_edit(browser, post_id):
    await click(browser, f"#post{post_id} .card-more-btn")
    await poll(browser, "document.querySelector('[role=menuitem][data-menu-action=\"edit\"]') !== null", "edit item visible")
    disabled = await browser.evaluate(
        "Boolean(document.querySelector('[role=menuitem][data-menu-action=\"edit\"]')?.getAttribute('data-disabled') !== null || document.querySelector('[role=menuitem][data-menu-action=\"edit\"]')?.getAttribute('aria-disabled') === 'true')"
    )
    label = await browser.evaluate(
        "document.querySelector('[role=menuitem][data-menu-action=\"edit\"]')?.textContent.trim() || ''"
    )
    return disabled, label


async def assert_no_overflow(browser, label):
    overflow = await browser.evaluate("document.documentElement.scrollWidth - document.documentElement.clientWidth")
    assert overflow <= 1, f"horizontal overflow on {label}: {overflow}px"


async def run(browser):
    seed_place(ACTIVE_PLACE)
    seed_place(TEMP_CLOSED_PLACE)
    seed_place(PERM_CLOSED_PLACE)

    # Seed published REVIEW + SHARE by user-1 on ACTIVE_PLACE
    s, env = req(
        "/api/posts",
        {
            "postType": "REVIEW",
            "placeId": ACTIVE_PLACE["id"],
            "visibility": "PUBLIC",
            "content": "Đánh giá ban đầu Sprint 2",
            "review": {"authorScore": 3, "attributes": [{"attributeId": "drink-quality", "score": 3}]},
        },
        token=USER1_TOKEN,
        idempotency_key="seed-s2-review-1",
    )
    assert s == 201, (s, env)
    review_id = env["data"]["postId"]

    s, env = req(
        "/api/posts",
        {
            "postType": "SHARE",
            "placeId": ACTIVE_PLACE["id"],
            "visibility": "PUBLIC",
            "content": "Chia sẻ ban đầu Sprint 2",
        },
        token=USER1_TOKEN,
        idempotency_key="seed-s2-share-1",
    )
    assert s == 201, (s, env)
    share_id = env["data"]["postId"]

    # Seed historical post + comment on PERMANENTLY_CLOSED place (seeded while ACTIVE, then closed)
    seed_place({**PERM_CLOSED_PLACE, "businessStatus": "ACTIVE"})
    s, env = req(
        "/api/posts",
        {
            "postType": "REVIEW",
            "placeId": PERM_CLOSED_PLACE["id"],
            "visibility": "PUBLIC",
            "content": "Bài đánh giá lịch sử trước khi đóng cửa",
            "review": {"authorScore": 5},
        },
        token=USER1_TOKEN,
        idempotency_key="seed-s2-perm-review",
    )
    assert s == 201, (s, env)
    perm_review_id = env["data"]["postId"]
    s, _ = req(
        "/api/comments",
        {"targetType": "POST", "targetId": perm_review_id, "content": "Bình luận lịch sử vẫn đọc được"},
        token=USER2_TOKEN,
    )
    assert s == 201, s
    seed_place(PERM_CLOSED_PLACE)

    # --- 1. Community Rating: author read-only, second user rates 3★ -> 5★, guest read-only ---
    await login(browser, "son@example.test")
    await navigate(browser, f"/places/{ACTIVE_PLACE['id']}", '[data-testid="review-community-rating"]')
    await poll(
        browser,
        "document.querySelector('[data-testid=\"rating-readonly-hint\"]') !== null && document.querySelectorAll('[data-community-rate-score]').length === 0",
        "author sees read-only rating on own review",
    )
    print("PASS SE214-31: author cannot self-rate on /places/[id]", flush=True)

    await login(browser, "friend@example.test")
    await navigate(browser, f"/places/{ACTIVE_PLACE['id']}", '[data-community-rate-score="3"]')
    puts_before = len(rating_puts())
    # SE214 #275: choosing/changing stars, cancel and Esc never write.
    await click(browser, '[data-community-rate-score="3"]')
    await poll(browser, f"document.querySelector('{DIALOG}') !== null && document.querySelector('{DIALOG}').textContent.includes('Cà phê')", "confirm dialog shows place name")
    await click(browser, '[data-community-dialog-score="4"]')
    await poll(browser, f"document.querySelector('[data-testid=\"rating-confirm-selected\"]')?.textContent.includes('4/5')", "dialog shows changed selection")
    await click(browser, '[data-testid="rating-confirm-cancel"]')
    await poll(browser, f"document.querySelector('{DIALOG}') === null && document.activeElement?.getAttribute('data-community-rate-score') === '3'", "cancel closes dialog and returns focus to the star trigger")
    await click(browser, '[data-community-rate-score="3"]')
    await poll(browser, f"document.querySelector('{DIALOG}') !== null", "dialog reopens")
    await escape(browser)
    await poll(browser, f"document.querySelector('{DIALOG}') === null", "Esc closes dialog")
    assert len(rating_puts()) == puts_before, "cancel/Esc must not send PUT"
    await poll(browser, "document.querySelector('[data-community-rate-score=\"3\"]')?.getAttribute('aria-pressed') === 'false'", "displayed score unchanged after cancel")
    print("PASS SE214-275: choose/cancel/Esc send no PUT", flush=True)

    await click(browser, '[data-community-rate-score="3"]')
    await click(browser, '[data-testid="rating-confirm-submit"]')
    await poll(
        browser,
        "document.querySelector('[data-community-rate-score=\"3\"]')?.getAttribute('aria-pressed') === 'true' && document.querySelector('[data-testid=\"review-community-rating\"]')?.getAttribute('data-community-count') === '1'",
        "user-2 rates 3 stars and n=1",
        timeout=15,
    )
    assert len(rating_puts()) == puts_before + 1
    # 429 keeps the saved score, shows one readable error in the dialog and allows retry.
    await click(browser, '[data-community-rate-score="5"]')
    req("/__test/fail-next", {"path": f"/api/reviews/{review_id}/community-rating", "method": "PUT", "status": 429})
    await click(browser, '[data-testid="rating-confirm-submit"]')
    await poll(browser, f"document.querySelectorAll('{DIALOG} [role=\"alert\"]').length === 1 && document.querySelector('{DIALOG} [role=\"alert\"]').textContent.includes('nhanh')", "429 shows friendly error inside dialog", timeout=15)
    await poll(browser, "document.querySelector('[data-community-rate-score=\"3\"]')?.getAttribute('aria-pressed') === 'true'", "saved score kept after failure")
    # Double click on Confirm sends exactly one PUT.
    puts_before = len(rating_puts())
    await browser.evaluate("(() => { const b = document.querySelector('[data-testid=\"rating-confirm-submit\"]'); b.click(); b.click(); })()")
    await poll(browser, f"document.querySelector('{DIALOG}') === null", "dialog closes after successful retry", timeout=15)
    assert len(rating_puts()) == puts_before + 1, "double click sends one PUT"
    await poll(
        browser,
        "document.querySelector('[data-community-rate-score=\"5\"]')?.getAttribute('aria-pressed') === 'true' && document.querySelector('[data-testid=\"review-community-rating\"]')?.getAttribute('data-community-count') === '1' && document.querySelector('[data-testid=\"rating-effective-score\"]')?.textContent.includes('4.0')",
        "user-2 updates to 5 stars, n stays 1, P = 0.5*3 + 0.5*5 = 4.0",
        timeout=15,
    )
    await poll(
        browser,
        "document.body.textContent.includes('4.0 / 5')",
        "Place rating refreshes live to 4.0 / 5",
        timeout=15,
    )

    # Verify on /post/[id] too
    await navigate(browser, f"/post/{review_id}", '[data-testid="review-community-rating"]')
    await poll(
        browser,
        "document.querySelector('[data-community-rate-score=\"5\"]')?.getAttribute('aria-pressed') === 'true' && document.querySelector('[data-testid=\"post-review-score\"]')?.textContent.includes('4.0')",
        "post detail shows live effective score 4.0 and myScore 5",
        timeout=15,
    )

    # Guest sees read-only summary (no star buttons, no myScore)
    await browser.evaluate("sessionStorage.clear()")
    await browser.send("Page.navigate", {"url": BASE_URL + f"/places/{ACTIVE_PLACE['id']}"})
    await poll(
        browser,
        "document.querySelector('[data-testid=\"review-community-rating\"]') !== null && document.querySelectorAll('[data-community-rate-score]').length === 0",
        "guest sees read-only community rating",
        timeout=25,
    )
    print("PASS SE214-31: community rating create/update, live place refresh, and guest read-only", flush=True)

    # --- 2. Typed 2-Edit SHARE & REVIEW ---
    await login(browser, "son@example.test")
    await navigate(browser, f"/post/{share_id}", f"#post{share_id}")

    # SHARE edit 1/2 -> 1 remaining
    disabled, label = await open_menu_edit(browser, share_id)
    assert not disabled and "2/2" in label, (disabled, label)
    await click(browser, '[role="menuitem"][data-menu-action="edit"]')
    await poll(browser, "document.querySelector('[data-testid=\"typed-edit-dialog\"]') !== null", "SHARE edit dialog opens")
    await input_text(browser, '[data-testid="edit-post-textarea"]', "Chia sẻ đã sửa lần 1")
    await click(browser, '[data-testid="save-post-edit"]')
    await poll(
        browser,
        "document.querySelector('[data-testid=\"typed-edit-dialog\"]') === null && document.querySelector('[data-post-text]')?.textContent.includes('Chia sẻ đã sửa lần 1')",
        "SHARE edit 1 saved",
        timeout=15,
    )

    # SHARE edit 2/2 -> 0 remaining (disabled afterwards)
    disabled, label = await open_menu_edit(browser, share_id)
    assert not disabled and "1/2" in label, (disabled, label)
    await click(browser, '[role="menuitem"][data-menu-action="edit"]')
    await poll(browser, "document.querySelector('[data-testid=\"typed-edit-dialog\"]') !== null", "SHARE edit dialog 2 opens")
    await input_text(browser, '[data-testid="edit-post-textarea"]', "Chia sẻ đã sửa lần 2")
    await click(browser, '[data-testid="save-post-edit"]')
    await poll(
        browser,
        "document.querySelector('[data-testid=\"typed-edit-dialog\"]') === null && document.querySelector('[data-post-text]')?.textContent.includes('Chia sẻ đã sửa lần 2')",
        "SHARE edit 2 saved",
        timeout=15,
    )
    disabled, label = await open_menu_edit(browser, share_id)
    assert disabled, f"SHARE edit must be disabled after 2 edits: {label}"
    await escape(browser)
    await poll(browser, "getComputedStyle(document.body).pointerEvents !== 'none'", "menu closes")

    # REVIEW edit 1/2 + 2/2 (authorScore + content, never sending mediaIds)
    await navigate(browser, f"/post/{review_id}", f"#post{review_id}")
    for idx, (new_text, new_score) in enumerate([("Đánh giá sửa lần 1", 5), ("Đánh giá sửa lần 2", 4)], start=1):
        disabled, _ = await open_menu_edit(browser, review_id)
        assert not disabled, f"REVIEW edit {idx} should be enabled"
        await click(browser, '[role="menuitem"][data-menu-action="edit"]')
        await poll(browser, "document.querySelector('[data-testid=\"typed-edit-dialog\"]') !== null", f"REVIEW edit dialog {idx}")
        await input_text(browser, '[data-testid="edit-post-textarea"]', new_text)
        await click(browser, f'[data-edit-author-score="{new_score}"]')
        await click(browser, '[data-testid="save-post-edit"]')
        await poll(
            browser,
            f"document.querySelector('[data-testid=\"typed-edit-dialog\"]') === null && document.querySelector('[data-post-text]')?.textContent.includes({json.dumps(new_text)})",
            f"REVIEW edit {idx} saved",
            timeout=15,
        )
    disabled, label = await open_menu_edit(browser, review_id)
    assert disabled, f"REVIEW edit must be disabled after 2 edits: {label}"
    await escape(browser)
    await poll(browser, "getComputedStyle(document.body).pointerEvents !== 'none'", "menu closes")

    review_patches = [r for r in state()["requests"] if r["method"] == "PATCH" and r["path"] == f"/api/reviews/{review_id}"]
    assert len(review_patches) == 2, review_patches
    for patch in review_patches:
        assert "mediaIds" not in patch["body"], patch["body"]
        assert patch["headers"]["idempotencyKey"], patch
    print("PASS SE214-32/63: 2-edit cap enforced on SHARE and REVIEW without mediaIds on REVIEW", flush=True)

    # --- 3. Closure Rules: TEMPORARILY_CLOSED vs PERMANENTLY_CLOSED + VI/EN + Light/Dark + Desktop/Mobile ---
    await navigate(browser, f"/places/{TEMP_CLOSED_PLACE['id']}", '[data-testid="place-closure-banner"]')
    await check(
        browser,
        "document.querySelector('[data-testid=\"place-closure-banner\"]')?.dataset.closureStatus === 'TEMPORARILY_CLOSED'",
        "TEMPORARILY_CLOSED banner rendered",
    )
    await click(browser, "#placeWritePostBtn")
    await poll(
        browser,
        "document.querySelector('#composerPanel')?.getClientRects().length > 0 && document.querySelector('#postTypeTabREVIEW')?.disabled === true && document.querySelector('[data-testid=\"composer-closure-notice\"]')?.getAttribute('role') === 'status'",
        "TEMPORARILY_CLOSED disables REVIEW tab in Composer with status notice",
        timeout=15,
    )

    await navigate(browser, f"/places/{PERM_CLOSED_PLACE['id']}", '[data-testid="place-closure-banner"]')
    await check(
        browser,
        "document.querySelector('[data-testid=\"place-closure-banner\"]')?.dataset.closureStatus === 'PERMANENTLY_CLOSED' && !document.querySelector('#placeWritePostBtn')",
        "PERMANENTLY_CLOSED archive banner hides write CTA",
    )
    await check(
        browser,
        "document.body.textContent.includes('Bài đánh giá lịch sử trước khi đóng cửa') && document.querySelectorAll('[data-community-rate-score]').length === 0",
        "PERMANENTLY_CLOSED preserves historical posts and locks community rating",
    )

    # Check PostCard closure archive banner + locked interactions + preserved comment
    await navigate(browser, f"/post/{perm_review_id}", '[data-testid="post-closure-banner"]')
    await check(
        browser,
        "document.querySelector('[data-testid=\"post-closure-banner\"]')?.getAttribute('role') === 'status' && document.querySelector('[data-testid=\"post-react\"]')?.disabled === true",
        "PostCard shows archive banner and locks reactions",
    )
    await click(browser, '[data-testid="post-comment-trigger"]')
    await poll(
        browser,
        "document.querySelector('[data-testid=\"comment-dialog\"]')?.textContent.includes('Bình luận lịch sử vẫn đọc được') && !document.querySelector('.comment-input-wrap')",
        "historical comments stay readable while new comment form is hidden",
        timeout=15,
    )
    await escape(browser)
    await poll(browser, "document.querySelector('[data-testid=\"comment-dialog\"]') === null", "comments dialog closes")

    # Verify responsive + Light/Dark + VI/EN with zero horizontal overflow
    for locale_val, theme_val, width, height in [
        ("vi", "light", 1440, 900),
        ("en", "dark", 1440, 900),
        ("en", "dark", 375, 812),
        ("vi", "light", 375, 812),
    ]:
        await browser.send(
            "Emulation.setDeviceMetricsOverride",
            {"width": width, "height": height, "deviceScaleFactor": 1, "mobile": width < 500},
        )
        await browser.evaluate(
            f"localStorage.setItem('vibesocial.locale', {json.dumps(locale_val)}); localStorage.setItem('vibesocial_theme', {json.dumps(theme_val)});"
        )
        await browser.send("Page.navigate", {"url": BASE_URL + f"/places/{PERM_CLOSED_PLACE['id']}"})
        await poll(browser, "document.querySelector('[data-testid=\"place-closure-banner\"]') !== null", f"place {locale_val}/{theme_val}/{width}")
        await assert_no_overflow(browser, f"place {locale_val}/{theme_val}/{width}x{height}")

        await browser.send("Page.navigate", {"url": BASE_URL + f"/post/{perm_review_id}"})
        await poll(browser, "document.querySelector('[data-testid=\"post-closure-banner\"]') !== null", f"post {locale_val}/{theme_val}/{width}")
        await assert_no_overflow(browser, f"post {locale_val}/{theme_val}/{width}x{height}")

    # Restore desktop viewport & default VI/light preferences for subsequent tests
    await browser.send(
        "Emulation.setDeviceMetricsOverride",
        {"width": 1440, "height": 900, "deviceScaleFactor": 1, "mobile": False},
    )
    await browser.evaluate("localStorage.setItem('vibesocial.locale', 'vi'); localStorage.setItem('vibesocial_theme', 'light');")
    print("PASS SE214-60: closure rules verified across VI/EN, Light/Dark, Desktop/Mobile with 0 overflow", flush=True)
