"""Connected Chrome E2E tests for SE214-43 Fanpage UI (FR-17, BR-15, BR-16, BR-18, BR-28, AT-31, AT-32)."""
import base64
import json
from pathlib import Path
import tempfile

from run_connected import control
from test_connected_screens import navigate
from test_next import check, click, input_text, poll, select_option, submit

PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+ip1sAAAAASUVORK5CYII="


async def logout(browser):
    await click(browser, '[data-action="sign-out"]')
    await poll(browser, 'location.pathname === "/login" && document.querySelector("#login-email") !== null', "sign out to /login", timeout=20)


async def login(browser, email):
    await navigate(browser, "/login", "#login-email")
    await click(browser, '[aria-label="Hiện mật khẩu"]')
    await check(browser, 'document.querySelector("#login-password").type === "text"', "login controls hydrated")
    await input_text(browser, "#login-email", email)
    await input_text(browser, "#login-password", "Passw0rd!test")
    await submit(browser, ".login-form")
    await poll(browser, "location.pathname === '/' && document.querySelector('.nav-item')", f"login {email}", timeout=30)


async def upload_evidence(browser, evidence_type, file_path, expected_count):
    await select_option(browser, '[data-testid="fanpage-evidence-type"]', evidence_type)
    doc = await browser.send("DOM.getDocument")
    node = await browser.send("DOM.querySelector", {
        "nodeId": doc["root"]["nodeId"],
        "selector": '[data-testid="fanpage-evidence-file"]',
    })
    assert node["nodeId"], "Evidence file input must exist"
    await browser.send("DOM.setFileInputFiles", {"nodeId": node["nodeId"], "files": [str(file_path)]})
    await poll(
        browser,
        f'document.querySelectorAll(".fanpage-evidence-grid img").length === {expected_count}',
        f"evidence {evidence_type} preview added ({expected_count})",
    )


async def authed_post(browser, path, body):
    return await browser.evaluate(
        '''(async () => {
          const session = JSON.parse(sessionStorage.getItem('vibesocial.session.v1'));
          const response = await fetch(%s, {
            method: 'POST',
            headers: {
              Authorization: 'Bearer ' + session.accessToken,
              'Content-Type': 'application/json',
            },
            body: %s,
          });
          return { status: response.status, payload: await response.json() };
        })()''' % (json.dumps(path), json.dumps(json.dumps(body)))
    )


async def create_fanpage_via_ui(browser, name, category="cafe", description="Không gian cà phê Sài Gòn"):
    await navigate(browser, "/pages", '[data-testid="fanpage-open-create"]')
    await click(browser, '[data-testid="fanpage-open-create"]')
    await poll(browser, 'document.querySelector(\'[data-form="fanpage-create"]\') !== null', "create dialog opened")
    await input_text(browser, "#fanpage-create-name", name)
    await select_option(browser, "#fanpage-create-category", category)
    await input_text(browser, "#fanpage-create-description", description)
    await submit(browser, '[data-form="fanpage-create"]')
    await poll(
        browser,
        'location.pathname.startsWith("/pages/") && document.querySelector(\'[data-testid="fanpage-detail-name"]\') !== null',
        f"redirected to created fanpage {name}",
        timeout=20,
    )
    return await browser.evaluate('location.pathname.split("/")[2]')


async def check_viewport_and_theme(browser, route, width, height, theme, locale_btn):
    await browser.send("Emulation.setDeviceMetricsOverride", {
        "width": width,
        "height": height,
        "deviceScaleFactor": 1,
        "mobile": width < 768,
    })
    await navigate(browser, route, "#mainContent")
    await click(browser, f'[data-testid="{locale_btn}"]')
    expected_lang = "en" if locale_btn == "locale-en" else "vi"
    await poll(browser, f'document.documentElement.lang === "{expected_lang}"', f"locale {expected_lang} on {route}")
    current_theme = await browser.evaluate('document.documentElement.getAttribute("data-theme") || "light"')
    if current_theme != theme:
        await click(browser, ".theme-toggle")
        await poll(browser, f'document.documentElement.getAttribute("data-theme") === "{theme}"', f"theme {theme} on {route}")
    await check(
        browser,
        'document.documentElement.scrollWidth <= window.innerWidth',
        f"zero horizontal overflow on {route} at {width}x{height} ({theme}/{expected_lang})",
    )


async def run(browser):
    # 1. Seed ACTIVE, PERMANENTLY_CLOSED, and RELOCATED Places
    for place in [
        {
            "id": "place-cafe-1",
            "name": "Cà phê Roastery Quận 1",
            "primaryCategoryId": "cafe",
            "secondaryCategoryIds": [],
            "businessStatus": "ACTIVE",
            "recordStatus": "ACTIVE",
            "location": {"address": "12 Nguyễn Huệ, Q.1, TP.HCM", "latitude": 10.774, "longitude": 106.703},
        },
        {
            "id": "place-closed-1",
            "name": "Quán Cũ Đóng Cửa",
            "primaryCategoryId": "cafe",
            "secondaryCategoryIds": [],
            "businessStatus": "PERMANENTLY_CLOSED",
            "recordStatus": "ACTIVE",
            "location": {"address": "99 Lê Lợi, Q.1, TP.HCM", "latitude": 10.772, "longitude": 106.700},
        },
        {
            "id": "place-relocated-1",
            "name": "Quán Đã Chuyển Địa Điểm",
            "primaryCategoryId": "cafe",
            "secondaryCategoryIds": [],
            "businessStatus": "RELOCATED",
            "recordStatus": "ACTIVE",
            "location": {"address": "88 Đồng Khởi, Q.1, TP.HCM", "latitude": 10.775, "longitude": 106.704},
        },
    ]:
        control("/__test/seed-place", {"place": place, "posts": []})

    with tempfile.TemporaryDirectory(prefix="connected-fanpage-") as tmpdir:
        space_png = Path(tmpdir) / "space.png"
        menu_png = Path(tmpdir) / "menu.png"
        png_bytes = base64.b64decode(PNG)
        space_png.write_bytes(png_bytes)
        menu_png.write_bytes(png_bytes)

        # 2. User 1 (son@example.test): Discover -> Create -> Post -> Info -> BR-15 Verify -> AT-31 Admins
        await login(browser, "son@example.test")
        await check(browser, 'Boolean(document.querySelector(\'#navMenu a[href="/pages"]\'))', "/pages visible in #navMenu")
        await check(browser, '!document.querySelector(\'#navMenu a[href="/pages/verifications/admin"]\')', "non-admin does not see Duyệt Fanpage nav")

        page1_id = await create_fanpage_via_ui(browser, "Sài Gòn Roastery", "cafe", "Specialty coffee roastery")

        # Post a Fanpage status update (legacy POST /api/posts with pageId)
        await input_text(browser, '[data-testid="fanpage-post-textarea"]', "Khai trương chi nhánh mới tại Quận 1!")
        await submit(browser, '[data-form="fanpage-post"]')
        await poll(
            browser,
            'document.body.innerText.includes("Khai trương chi nhánh mới tại Quận 1!")',
            "Fanpage post published and rendered",
        )
        state = control("/__test/state")
        post_reqs = [r for r in state["requests"] if r["method"] == "POST" and r["path"] == "/api/posts"]
        assert post_reqs and post_reqs[-1]["body"].get("pageId") == page1_id, post_reqs
        for forbidden in ("postType", "placeId", "visibility", "review", "mediaIds"):
            assert forbidden not in post_reqs[-1]["body"], f"Unexpected typed field {forbidden}"

        # BR-18 / BR-28 Info & Amenities tab
        await click(browser, 'button[role="tab"][data-tab="info"]')
        await poll(
            browser,
            'document.querySelector(\'[data-testid="fanpage-canonical-info"]\') !== null && document.querySelector(\'[data-testid="fanpage-self-declared-info"]\') !== null',
            "BR-18 separated Info panels rendered",
        )
        await check(
            browser,
            'document.querySelector(\'[data-testid="fanpage-self-declared-info"]\').innerText.includes("Tách biệt hoàn toàn với đánh giá cộng đồng")',
            "BR-28 separation badge displayed",
        )

        # BR-15 Verification tab: CLOSED/RELOCATED blocked + SPACE/MENU submitted
        await click(browser, 'button[role="tab"][data-tab="verification"]')
        await poll(browser, 'document.querySelector(\'[data-testid="verify-place-option-place-closed-1"]\') !== null', "Places loaded in verification picker")
        await click(browser, '[data-testid="verify-place-option-place-closed-1"]')
        await poll(browser, 'document.querySelector(\'[data-form="fanpage-verification"] [role="alert"]\') !== null && document.querySelector(\'[data-testid="fanpage-verify-submit"]\').disabled === true', "PERMANENTLY_CLOSED blocked")
        await click(browser, '[data-testid="verify-place-option-place-relocated-1"]')
        await poll(browser, 'document.querySelector(\'[data-form="fanpage-verification"] [role="alert"]\') !== null && document.querySelector(\'[data-testid="fanpage-verify-submit"]\').disabled === true', "RELOCATED blocked")
        await click(browser, '[data-testid="verify-place-option-place-cafe-1"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-verify-submit"]\').disabled === false', "ACTIVE place selectable")
        await upload_evidence(browser, "SPACE", space_png, 1)
        await upload_evidence(browser, "MENU", menu_png, 2)
        await submit(browser, '[data-form="fanpage-verification"]')
        await poll(browser, 'document.querySelectorAll(\'[data-testid="fanpage-verification-history-item"]\').length >= 1', "verification 1 submitted")

        state = control("/__test/state")
        verif_reqs = [r for r in state["requests"] if r["method"] == "POST" and r["path"] == f"/api/pages/{page1_id}/verifications"]
        assert verif_reqs and verif_reqs[-1]["body"].get("fanpageId") == page1_id, verif_reqs
        assert any(u["purpose"] == "PAGE" for u in state["uploads"]), "Evidence uploaded with purpose=PAGE"

        # AT-31 Admin roles management & anti-escalation
        await click(browser, 'button[role="tab"][data-tab="admins"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-admin-role-select"]\') !== null', "admins panel visible for OWNER")
        await check(
            browser,
            'Array.from(document.querySelectorAll(\'[data-testid="fanpage-admin-role-select"] option\')).map(o => o.value).join(",") === "ADMIN,EDITOR"',
            "AT-31 role select strictly excludes OWNER",
        )
        await input_text(browser, '[data-testid="fanpage-admin-userid-input"]', "user-2")
        await select_option(browser, '[data-testid="fanpage-admin-role-select"]', "EDITOR")
        await submit(browser, '[data-form="fanpage-admins"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-admin-row-user-2"]\')?.innerText.includes("EDITOR")', "user-2 added as EDITOR")
        await select_option(browser, '[data-testid="fanpage-admin-role-select"]', "ADMIN")
        await submit(browser, '[data-form="fanpage-admins"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-admin-row-user-2"]\')?.innerText.includes("ADMIN")', "user-2 updated to ADMIN")
        await click(browser, '[data-testid="fanpage-admin-remove-user-2"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-admin-row-user-2"]\') === null', "user-2 removed")
        esc_res = await authed_post(browser, f"/api/pages/{page1_id}/admins", {"userId": "user-2", "role": "OWNER"})
        assert esc_res["status"] == 403, f"AT-31 direct OWNER escalation must return 403, got {esc_res}"

        # 3. User 2 (friend@example.test): Follow/Unfollow/Re-follow, read-only OWNER guards, create 2 competing fanpages
        await logout(browser)
        await login(browser, "friend@example.test")
        await navigate(browser, f"/pages/{page1_id}", '[data-testid="fanpage-follow-toggle"]')
        await click(browser, '[data-testid="fanpage-follow-toggle"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-follower-count"]\').innerText.includes("1")', "follow increments count to 1")
        await click(browser, '[data-testid="fanpage-follow-toggle"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-follower-count"]\').innerText.includes("0")', "unfollow decrements count to 0")
        await click(browser, '[data-testid="fanpage-follow-toggle"]')
        await poll(browser, 'document.querySelector(\'[data-testid="fanpage-follower-count"]\').innerText.includes("1")', "re-follow increments count to 1")

        await check(browser, 'document.querySelector(\'[data-form="fanpage-post"]\') === null', "non-manager viewer has no post composer")
        await click(browser, 'button[role="tab"][data-tab="verification"]')
        await poll(browser, 'document.body.innerText.includes("Chỉ chủ sở hữu (OWNER)") && document.querySelector(\'[data-form="fanpage-verification"]\') === null', "non-owner verification read-only")
        await click(browser, 'button[role="tab"][data-tab="admins"]')
        await poll(browser, 'document.body.innerText.includes("Chỉ OWNER mới được quản lý quản trị viên") && document.querySelector(\'[data-form="fanpage-admins"]\') === null', "non-owner admins read-only")

        for clone_name in ("Roastery Clone", "Roastery Reject Target"):
            cid = await create_fanpage_via_ui(browser, clone_name, "cafe", "Competing branch")
            await click(browser, 'button[role="tab"][data-tab="verification"]')
            await poll(browser, 'document.querySelector(\'[data-testid="verify-place-option-place-cafe-1"]\') !== null', f"places loaded for {cid}")
            await click(browser, '[data-testid="verify-place-option-place-cafe-1"]')
            await upload_evidence(browser, "SPACE", space_png, 1)
            await upload_evidence(browser, "MENU", menu_png, 2)
            await submit(browser, '[data-form="fanpage-verification"]')
            await poll(browser, 'document.querySelectorAll(\'[data-testid="fanpage-verification-history-item"]\').length >= 1', f"verification submitted for {cid}")

        state = control("/__test/state")
        verifs = state["fanpageVerifications"]
        v1 = next(v for v in verifs if v["fanpageId"] == page1_id)
        v2 = next(v for v in verifs if v["fanpageId"] != page1_id)
        v3 = next(v for v in verifs if v["id"] not in (v1["id"], v2["id"]))

        # 4. System Admin (admin@example.test): Approve #1 -> Verified badge -> Approve #2 -> 409 CONFLICT (AT-32) -> Reject #3
        await logout(browser)
        await login(browser, "admin@example.test")
        await poll(browser, 'Boolean(document.querySelector(\'#navMenu a[href="/pages/verifications/admin"]\'))', "System Admin sees Duyệt Fanpage nav")
        await navigate(browser, "/pages/verifications/admin", f'[data-testid="admin-verification-item-{v1["id"]}"]')

        # Approve v1
        await click(browser, f'[data-testid="admin-verification-item-{v1["id"]}"]')
        await poll(browser, 'document.querySelectorAll(\'[data-testid="fanpage-admin-detail"] img\').length >= 2', "evidence images rendered in admin queue")
        await click(browser, '[data-testid="fanpage-admin-approve"]')
        await poll(browser, 'document.querySelector(\'[data-testid="admin-selected-status"]\')?.dataset.status === "APPROVED"', "v1 approved")

        # Verify Official Verified badge + BR-18 canonical info on /pages/[page1_id]
        await navigate(browser, f"/pages/{page1_id}", '[data-testid="fanpage-official-verified-link"]')
        await check(
            browser,
            'document.querySelector(\'[data-testid="fanpage-official-verified-link"]\')?.getAttribute("href") === "/places/place-cafe-1"',
            "Official Verified badge links to /places/place-cafe-1",
        )
        await click(browser, 'button[role="tab"][data-tab="info"]')
        await poll(
            browser,
            'document.querySelector(\'[data-testid="fanpage-canonical-info"]\')?.innerText.includes("12 Nguyễn Huệ, Q.1, TP.HCM")',
            "Canonical Place address rendered after approval",
        )

        # Approve v2 -> AT-32 409 FANPAGE_PLACE_CONFLICT + synced CONFLICT status
        await navigate(browser, "/pages/verifications/admin", f'[data-testid="admin-verification-item-{v2["id"]}"]')
        await click(browser, f'[data-testid="admin-verification-item-{v2["id"]}"]')
        await click(browser, '[data-testid="fanpage-admin-approve"]')
        await poll(
            browser,
            'document.querySelector(\'[role="alert"]\')?.innerText.includes("FANPAGE_PLACE_CONFLICT") && document.querySelector(\'[data-testid="admin-selected-status"]\')?.dataset.status === "CONFLICT"',
            "AT-32 409 FANPAGE_PLACE_CONFLICT alert and synced CONFLICT status",
        )

        # Reject v3 -> blank reason blocked, valid reason persists REJECTED
        await click(browser, f'[data-testid="admin-verification-item-{v3["id"]}"]')
        await submit(browser, '[data-form="fanpage-admin-reject"]')
        await poll(browser, 'document.querySelector(\'[role="alert"]\') !== null', "blank rejection reason shows alert")
        await input_text(browser, '[data-testid="fanpage-admin-reject-reason"]', "Thiếu ảnh bảng hiệu rõ nét")
        await submit(browser, '[data-form="fanpage-admin-reject"]')
        await poll(
            browser,
            'document.querySelector(\'[data-testid="admin-selected-status"]\')?.dataset.status === "REJECTED" && document.querySelector(\'[data-testid="fanpage-admin-detail"]\').innerText.includes("Thiếu ảnh bảng hiệu rõ nét")',
            "v3 rejected with persisted reason",
        )

        # 5. Responsive, Theme (light/dark) & Bilingual (VI/EN) parity checks at 1440x900 & 375x812
        for route in ("/pages", f"/pages/{page1_id}", "/pages/verifications/admin"):
            await check_viewport_and_theme(browser, route, 1440, 900, "light", "locale-vi")
            await check_viewport_and_theme(browser, route, 1440, 900, "dark", "locale-en")
            await check_viewport_and_theme(browser, route, 375, 812, "dark", "locale-vi")
            await check_viewport_and_theme(browser, route, 375, 812, "light", "locale-en")
