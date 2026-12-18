"""Run with the Next dev server on 3400 and a fresh outings-browser-fixture.mjs on 3499."""
import asyncio
from contextlib import asynccontextmanager
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

import websockets

os.environ.setdefault("BASE_URL", "http://127.0.0.1:3400")

from run_connected import ConnectedBrowser, SCREENSHOTS, wait_chrome_page  # noqa: E402
from test_next import BASE_URL, poll  # noqa: E402

GROUP_PATH = "/outings/59b63bd9-857a-4d5d-93a6-13c45312b716"


@asynccontextmanager
async def chrome():
    executable = os.environ.get("CHROME_PATH") or str(
        Path(os.environ.get("PROGRAMFILES", r"C:\Program Files")) / "Google/Chrome/Application/chrome.exe"
    )
    with TemporaryDirectory(prefix="outings-chrome-", ignore_cleanup_errors=True) as profile:
        process = subprocess.Popen([
            executable, "--headless", "--disable-gpu", "--disable-extensions", "--no-first-run",
            "--remote-debugging-port=0", f"--user-data-dir={profile}", "--window-size=1440,900", "about:blank",
        ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            page = await wait_chrome_page(profile, process)
            async with websockets.connect(page["webSocketDebuggerUrl"]) as socket:
                browser = ConnectedBrowser(socket)
                await browser.send("Runtime.enable")
                await browser.send("Page.enable")
                await measure(browser, 1440, 900)
                try:
                    yield browser
                    assert not browser.errors, browser.errors
                finally:
                    try:
                        await asyncio.wait_for(browser.send("Browser.close"), timeout=5)
                    except (TimeoutError, websockets.ConnectionClosed):
                        pass
        finally:
            try:
                await asyncio.to_thread(process.wait, 5)
            except subprocess.TimeoutExpired:
                process.terminate()
                await asyncio.to_thread(process.wait, 5)


async def node_id(browser, selector):
    root = await browser.send("DOM.getDocument")
    response = await browser.send("DOM.querySelector", {"nodeId": root["root"]["nodeId"], "selector": selector})
    assert response["nodeId"], selector
    return response["nodeId"]


async def click(browser, selector):
    node = await node_id(browser, selector)
    await browser.send("DOM.scrollIntoViewIfNeeded", {"nodeId": node})
    box = (await browser.send("DOM.getBoxModel", {"nodeId": node}))["model"]["border"]
    point = {"x": (box[0] + box[4]) / 2, "y": (box[1] + box[5]) / 2, "button": "left", "clickCount": 1}
    for kind in ("mousePressed", "mouseReleased"):
        await browser.send("Input.dispatchMouseEvent", {"type": kind, **point})


async def fill(browser, selector, value):
    await browser.send("DOM.focus", {"nodeId": await node_id(browser, selector)})
    await browser.send("Input.insertText", {"text": value})


async def key(browser, value, text=""):
    for kind in ("keyDown", "keyUp"):
        await browser.send("Input.dispatchKeyEvent", {"type": kind, "key": value, "text": text if kind == "keyDown" else ""})


async def visit(browser, path):
    await browser.send("Page.navigate", {"url": BASE_URL + path})
    await poll(browser, f"location.pathname === {json.dumps(path)} && document.readyState === 'complete'", f"open {path}", timeout=60)


async def body_contains(browser, text):
    await poll(browser, f"document.body.innerText.includes({json.dumps(text)})", text, timeout=45)


async def login(browser, email):
    await visit(browser, "/login")
    await poll(browser, "!!document.querySelector('#login-email:not(:disabled)')", "login input ready", timeout=30)
    await fill(browser, "#login-email", email)
    await fill(browser, "#login-password", "Passw0rd!test")
    await click(browser, ".login-form button[type=submit]")
    await poll(browser, "location.pathname === '/' && !!document.querySelector('.nav-item')", "log in through fixture", timeout=60)


async def measure(browser, width, height):
    await browser.send("Emulation.setDeviceMetricsOverride", {"width": width, "height": height, "mobile": width < 700, "deviceScaleFactor": 1})
    await poll(browser, f"innerWidth === {width} && document.fonts.status === 'loaded'", f"{width}px viewport")
    assert await browser.evaluate("document.documentElement.scrollWidth <= innerWidth"), f"overflow at {width}px"


async def run():
    async with chrome() as owner, chrome() as friend:
        await login(owner, "son@example.test")
        await visit(owner, "/outings")
        await body_contains(owner, "Chưa có cuộc hẹn")
        checkbox = "section[aria-labelledby='new-outing'] input[type=checkbox]"
        await poll(owner, f"!!document.querySelector({json.dumps(checkbox)})", "friend lookup")
        await click(owner, checkbox)
        await poll(owner, """!!document.querySelector('select[name=area]:not(:disabled) option[value="TP. Thủ Đức"]')""",
                   "area catalog ready")
        await owner.evaluate("""(() => {
            const select = document.querySelector('select[name=area]');
            select.value = 'TP. Thủ Đức';
            select.dispatchEvent(new Event('change', { bubbles: true }));
        })()""")
        date = "input[name=scheduledAt]"
        await owner.send("DOM.focus", {"nodeId": await node_id(owner, date)})
        for char in "12312030":
            await key(owner, char, char)
        await key(owner, "ArrowRight")
        for char in "0600":
            await key(owner, char, char)
        await key(owner, "p", "p")
        assert await owner.evaluate(f"document.querySelector({json.dumps(date)}).validity.valid"), "complete date and time"
        await measure(owner, 390, 844)
        await measure(owner, 768, 960)
        await measure(owner, 1024, 900)
        await measure(owner, 1440, 900)
        await owner.capture(SCREENSHOTS / "outings-hub-desktop.png")
        await click(owner, "section[aria-labelledby='new-outing'] button[type=submit]")
        await body_contains(owner, "Cần ít nhất 2 người")

        await login(friend, "friend@example.test")
        await visit(friend, GROUP_PATH)
        await body_contains(friend, "Lời mời tham gia")
        await click(friend, "section[aria-labelledby='member-title'] fieldset fieldset label:first-of-type input")
        await click(friend, "section[aria-labelledby='member-title'] button[type=submit]")
        await body_contains(friend, "Bạn đã tham gia cuộc hẹn.")
        await click(owner, "button:has(svg.lucide-refresh-cw)")
        await body_contains(owner, "Xem tiêu chí và chọn luật")
        await click(owner, "section[aria-labelledby='open-round-title'] button")
        await poll(owner, """document.querySelector('select[name=area]:not(:disabled)')?.value === 'TP. Thủ Đức'""",
                   "saved area selected")
        await measure(owner, 390, 844)
        await measure(owner, 1440, 900)
        await click(owner, "section[aria-labelledby='open-round-title'] button[type=submit]")
        await body_contains(owner, "1/2 người tham gia")
        await click(owner, "section[aria-labelledby='ballot-title'] article input[type=checkbox]")
        await click(owner, "section[aria-labelledby='ballot-title'] button[type=submit]")
        await body_contains(owner, "1 lượt duyệt")
        await click(owner, "section[aria-labelledby='ballot-title'] form > label input[type=checkbox]")
        await click(owner, "section[aria-labelledby='ballot-title'] button[type=submit]")
        await body_contains(owner, "1/2 đã phản hồi")
        await poll(owner,
                   "Array.from(document.querySelectorAll(\"section[aria-labelledby='ballot-title'] form article\")).filter(article => article.innerText.includes('1 lượt duyệt')).length === 2",
                   "edited ballot approves both options")

        await visit(friend, GROUP_PATH)
        await body_contains(friend, "1/2 đã phản hồi")
        await click(friend, "section[aria-labelledby='ballot-title'] form > label input[type=checkbox]")
        await click(friend, "section[aria-labelledby='ballot-title'] button[type=submit]")
        await body_contains(friend, "Bốc thăm chốt quán")
        await measure(friend, 390, 844)
        tree = await friend.send("Accessibility.getFullAXTree")
        assert any(node.get("name", {}).get("value") == "Bốc thăm chốt quán" for node in tree["nodes"])
        await friend.capture(SCREENSHOTS / "outings-voting-mobile.png")
        await measure(friend, 320, 640)
        await click(friend, "section[aria-labelledby='ballot-title'] button[type=button]")
        await body_contains(friend, "Địa điểm đã chốt")
        await visit(owner, GROUP_PATH)
        await body_contains(owner, "Địa điểm đã chốt")
        links = [await browser.evaluate("document.querySelector('a[href^=\"https://www.google.com/maps/\"]').href")
                 for browser in (owner, friend)]
        assert links[0] == links[1]
        await owner.capture(SCREENSHOTS / "outings-final-desktop.png")


if __name__ == "__main__":
    asyncio.run(run())
