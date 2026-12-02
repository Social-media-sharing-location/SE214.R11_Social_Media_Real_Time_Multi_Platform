"""Connected Chrome E2E tests for SE214-59 Advanced Admin Dashboard (P1)."""
import json
import os
from pathlib import Path

from run_connected import control
from test_connected_fanpage import authed_post, check_viewport_and_theme, login, logout
from test_connected_screens import navigate
from test_next import check, click, input_text, poll, select_option, submit


async def authed_put(browser, path, body):
    return await browser.evaluate(
        '''(async () => {
          const session = JSON.parse(sessionStorage.getItem('vibesocial.session.v1'));
          const response = await fetch(%s, {
            method: 'PUT',
            headers: {
              Authorization: 'Bearer ' + session.accessToken,
              'Content-Type': 'application/json',
            },
            body: %s,
          });
          return { status: response.status, payload: await response.json() };
        })()''' % (json.dumps(path), json.dumps(json.dumps(body)))
    )


async def run(browser):
    # Seed 1 pending Place Proposal (read-only MVP queue count) and 1 retired legacy REEL report.
    control("/__test/seed-proposal", {
        "proposal": {
            "id": "proposal-admin-kpi-1",
            "proposerId": "user-2",
            "name": "Cà phê Bến Thành",
            "primaryCategoryId": "cafe",
            "imageIds": ["media-placeholder"],
            "address": "15 Lê Lợi, Q.1, TP.HCM",
        },
    })
    control("/__test/seed-report", {
        "report": {
            "id": "report-legacy-reel",
            "reporterId": "user-3",
            "targetType": "REEL",
            "targetId": "reel-legacy-1",
            "reason": "OTHER",
            "description": "Legacy P0 reel report",
            "status": "PENDING",
        },
    })

    # 1. Non-admin user creates public moderation reports and is strictly denied /admin access (AC1)
    await login(browser, "friend@example.test")
    await check(
        browser,
        '!document.querySelector(\'#navMenu a[data-tab="admin-dashboard"]\')',
        "non-admin does not see Admin Dashboard nav pill",
    )

    rep_post = await authed_post(browser, "/api/moderation/reports", {
        "targetType": "POST",
        "targetId": "post-1",
        "reason": "SPAM",
        "description": "Public promotional spam link",
    })
    assert rep_post["status"] == 201, rep_post
    post_report_id = rep_post["payload"]["data"]["id"]

    rep_comment = await authed_post(browser, "/api/moderation/reports", {
        "targetType": "COMMENT",
        "targetId": "comment-10",
        "reason": "HARASSMENT",
        "description": "Abusive public reply",
    })
    assert rep_comment["status"] == 201, rep_comment
    comment_report_id = rep_comment["payload"]["data"]["id"]

    # Backend 403 enforcement + DENIED audit recording for non-admin
    denied_resolve = await authed_put(
        browser,
        f"/api/moderation/reports/{post_report_id}/resolve",
        {"action": "DISMISS", "note": "Non-admin attempt"},
    )
    assert denied_resolve["status"] == 403, denied_resolve
    denied_ban = await authed_put(
        browser,
        "/api/auth/admin/accounts/user-4/ban",
        {"reason": "Non-admin ban attempt"},
    )
    assert denied_ban["status"] == 403, denied_ban

    req_before_denied_visit = len(control("/__test/state")["requests"])
    await navigate(browser, "/admin", '[data-testid="admin-access-denied"]')
    await check(
        browser,
        'document.querySelector(\'[data-testid="admin-access-denied"]\')?.getAttribute("role") === "alert"',
        "non-admin sees strict role=alert denial on /admin",
    )
    new_reqs = control("/__test/state")["requests"][req_before_denied_visit:]
    assert not any(
        (r["path"] == "/api/moderation/reports" and r["method"] == "GET")
        or r["path"].startswith("/api/moderation/audit-logs")
        or r["path"].startswith("/api/auth/admin/")
        for r in new_reqs
    ), f"Unauthorized /admin visit must not fetch admin APIs: {new_reqs}"

    # 2. System Admin (admin@example.test): Overview KPIs (AC2), quick links (AC3), Reports, Accounts, Audit Logs
    await logout(browser)
    await login(browser, "admin@example.test")
    await poll(
        browser,
        'Boolean(document.querySelector(\'#navMenu a[data-tab="admin-dashboard"][href="/admin"]\'))',
        "System Admin sees Admin Dashboard nav pill",
    )

    await navigate(browser, "/admin", '[data-testid="kpi-pending-reports"]')
    await check(
        browser,
        '(() => { const nav = document.querySelector("#navMenu"); const link = document.querySelector(\'#navMenu a[data-tab="admin-dashboard"]\'); if (!nav || !link) return false; const nr = nav.getBoundingClientRect(); const lr = link.getBoundingClientRect(); return nav.scrollWidth <= nav.clientWidth && lr.right <= nr.right + 1 && lr.left >= nr.left - 1 && lr.width > 0; })()',
        "desktop #navMenu wraps cleanly without clipping Admin Dashboard pill at 1440px",
    )
    await poll(
        browser,
        'document.querySelector(\'[data-testid="kpi-pending-reports"] strong\')?.innerText.trim() === "3"',
        "KPI pending reports reconciles with 3 seeded/created PENDING reports",
    )
    await check(
        browser,
        'document.querySelector(\'[data-testid="kpi-total-reports"] strong\')?.innerText.trim() === "3" && document.querySelector(\'[data-testid="kpi-pending-queues"] strong\')?.innerText.trim() === "1"',
        "KPI total reports (3) and pending MVP queues (1) reconcile with backend data",
    )
    await check(
        browser,
        'document.querySelector(\'[data-testid="kpi-pending-reports"]\').innerText.includes("/api/moderation/reports") && document.querySelector(\'[data-testid="kpi-audit-logs"]\').innerText.includes("/api/moderation/audit-logs")',
        "AC2 KPI cards display explicit source endpoints and formulas",
    )
    await check(
        browser,
        'Boolean(document.querySelector(\'[data-testid="admin-p1-scope-badge"]\')) && Boolean(document.querySelector(\'[data-testid="admin-privacy-notice"]\'))',
        "P1 PO scope badge and non-PII/non-FRIENDS notice rendered",
    )
    await check(
        browser,
        '!document.querySelector("#mainContent").innerText.includes("@example.test") && !document.querySelector("#mainContent").innerText.includes("Passw0rd")',
        "AC2 zero PII or secret leak in Admin Dashboard",
    )
    await check(
        browser,
        'document.querySelector(\'[data-testid="admin-quicklink-proposals"]\')?.getAttribute("href") === "/proposals/admin" && document.querySelector(\'[data-testid="admin-quicklink-verifications"]\')?.getAttribute("href") === "/pages/verifications/admin"',
        "AC3 quick links to existing MVP admin queues present",
    )

    screenshot_dir = os.environ.get("ADMIN_SCREENSHOT_DIR")
    if screenshot_dir:
        out_dir = Path(screenshot_dir)
        out_dir.mkdir(parents=True, exist_ok=True)
        await browser.send("Emulation.setDeviceMetricsOverride", {
            "width": 1440,
            "height": 900,
            "deviceScaleFactor": 1,
            "mobile": False,
        })
        await poll(browser, 'document.documentElement.getAttribute("data-theme") !== "dark" && getComputedStyle(document.body).backgroundColor === "rgb(237, 242, 241)"', "light theme settled")
        await browser.capture(out_dir / "admin-light-1440.png")
        await click(browser, ".theme-toggle")
        await poll(browser, 'document.documentElement.getAttribute("data-theme") === "dark" && getComputedStyle(document.body).backgroundColor === "rgb(9, 14, 18)"', "dark theme settled")
        await browser.capture(out_dir / "admin-dark-1440.png")
        await click(browser, ".theme-toggle")
        await poll(browser, 'document.documentElement.getAttribute("data-theme") !== "dark" && getComputedStyle(document.body).backgroundColor === "rgb(237, 242, 241)"', "restore light theme")

    # Reports filtering + retired REEL guard + REMOVE_CONTENT + DISMISS
    await select_option(browser, '[data-testid="reports-target-filter"]', "REEL")
    await poll(
        browser,
        f'document.querySelector(\'[data-testid="report-row-report-legacy-reel"]\') !== null && !document.querySelector(\'[data-testid="report-row-{post_report_id}"]\')',
        "filtered legacy REEL report visible and POST report filtered out",
    )
    await click(browser, '[data-testid="report-row-report-legacy-reel"]')
    await check(
        browser,
        'document.querySelector(\'[data-testid="report-remove-btn"]\')?.disabled === true',
        "REMOVE_CONTENT disabled for retired P0 targetType REEL",
    )

    await select_option(browser, '[data-testid="reports-target-filter"]', "ALL")
    await select_option(browser, '[data-testid="reports-status-filter"]', "PENDING")
    await poll(
        browser,
        f'document.querySelector(\'[data-testid="report-row-{post_report_id}"]\') !== null',
        "pending POST report visible",
    )
    await click(browser, f'[data-testid="report-row-{post_report_id}"]')
    await input_text(browser, '[data-testid="report-resolution-note"]', "Đã gỡ nội dung spam")
    await click(browser, '[data-testid="report-remove-btn"]')
    await poll(
        browser,
        f'document.querySelector(\'[data-testid="admin-notice-banner"]\') !== null && !document.querySelector(\'[data-testid="report-row-{post_report_id}"]\')',
        "POST report resolved via REMOVE_CONTENT and removed from PENDING filter",
    )

    await click(browser, f'[data-testid="report-row-{comment_report_id}"]')
    await input_text(browser, '[data-testid="report-resolution-note"]', "Không đủ cơ sở vi phạm")
    await click(browser, '[data-testid="report-dismiss-btn"]')
    await poll(
        browser,
        'document.querySelector(\'[data-testid="kpi-pending-reports"] strong\')?.innerText.trim() === "1"',
        "KPI pending reports decrements to 1 after 2 resolutions",
    )

    # Account Controls tab: blank reason guard, CANNOT_BAN_SELF, ban -> BANNED, 409 duplicate, unban -> ACTIVE
    await click(browser, '[data-admin-tab="accounts"]')
    await poll(browser, 'document.querySelector(\'[data-testid="account-id-input"]\') !== null', "accounts tab visible")
    await input_text(browser, '[data-testid="account-id-input"]', "admin-1")
    await click(browser, '[data-testid="account-ban-btn"]')
    await poll(browser, 'document.querySelector(\'[data-testid="admin-error-banner"]\') !== null', "blank reason rejected client-side")

    await input_text(browser, '[data-testid="account-reason-input"]', "Self ban test")
    await click(browser, '[data-testid="account-ban-btn"]')
    await poll(
        browser,
        'document.querySelector(\'[data-testid="admin-error-banner"]\')?.innerText.includes("tự khóa")',
        "CANNOT_BAN_SELF surfaces localized alert",
    )

    await input_text(browser, '[data-testid="account-id-input"]', "user-4")
    await input_text(browser, '[data-testid="account-reason-input"]', "Vi phạm spam nhiều lần")
    await click(browser, '[data-testid="account-ban-btn"]')
    await poll(
        browser,
        'document.querySelector(\'[data-testid="admin-notice-banner"]\')?.innerText.includes("BANNED")',
        "user-4 banned via UI",
    )
    assert control("/__test/state")["accountStatuses"]["user-4"] == "BANNED"

    await input_text(browser, '[data-testid="account-reason-input"]', "Ban lại lần hai")
    await click(browser, '[data-testid="account-ban-btn"]')
    await poll(
        browser,
        'document.querySelector(\'[data-testid="admin-error-banner"]\')?.innerText.includes("đã bị khóa")',
        "409 ACCOUNT_ALREADY_BANNED alert shown",
    )

    await input_text(browser, '[data-testid="account-reason-input"]', "Đã xác minh kháng cáo")
    await click(browser, '[data-testid="account-unban-btn"]')
    await poll(
        browser,
        'document.querySelector(\'[data-testid="admin-notice-banner"]\')?.innerText.includes("ACTIVE")',
        "user-4 unbanned via UI",
    )
    assert control("/__test/state")["accountStatuses"]["user-4"] == "ACTIVE"

    # Audit Logs tab: verify newest-first audit rows and multi-field filter
    await click(browser, '[data-admin-tab="audit"]')
    await poll(browser, 'document.querySelector(\'[data-form="audit-filter"]\') !== null', "audit tab visible")
    await input_text(browser, '[data-testid="audit-filter-target-type"]', "ACCOUNT")
    await input_text(browser, '[data-testid="audit-filter-target-id"]', "user-4")
    await input_text(browser, '[data-testid="audit-filter-action"]', "ACCOUNT_BAN")
    await submit(browser, '[data-form="audit-filter"]')
    await poll(
        browser,
        'document.querySelectorAll(\'[data-testid^="audit-row-"]\').length === 3',
        "filtered audit logs show DENIED, SUCCESS, and FAILED ACCOUNT_BAN rows for user-4",
    )

    # 3. Responsive (1440x900 & 375x812), Light/Dark & Bilingual (VI/EN) parity + zero interference with MVP admin pages
    for route in ("/admin", "/pages/verifications/admin", "/proposals/admin"):
        await check_viewport_and_theme(browser, route, 1440, 900, "light", "locale-vi")
        await check_viewport_and_theme(browser, route, 1440, 900, "dark", "locale-en")
        await check_viewport_and_theme(browser, route, 375, 812, "dark", "locale-vi")
        await check_viewport_and_theme(browser, route, 375, 812, "light", "locale-en")
