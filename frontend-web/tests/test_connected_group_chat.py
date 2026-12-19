"""Three real browser profiles exercise SE214-155 group chat against the fixture.

Accounts log in through the UI. No session seeding, React internals, or live Java claim.
Covers friend-only creation, group STOMP delivery, reload persistence, block behavior,
owner transfer on leave, and last-member cleanup.
"""
import asyncio
import json

from run_connected import chrome, control
from test_connected_screens import navigate, server_check
from test_next import BASE_URL, check, click, input_text, poll, submit

FORM = '[data-form="message"]'
INPUT = FORM + ' [name="message"]'
GROUP_NAME = "Nhóm Demo E2E"


def conversation_selector(group_key):
    return f'a.conversation[href="/messages/{group_key}"]'


async def login(browser, email):
    await navigate(browser, "/login", "#login-email")
    await click(browser, '[aria-label="Hiện mật khẩu"]')
    await check(browser, 'document.querySelector("#login-password").type === "text"', "login is hydrated: " + email)
    await input_text(browser, "#login-email", email)
    await input_text(browser, "#login-password", "Passw0rd!test")
    await submit(browser, ".login-form")
    await poll(browser, "location.pathname === '/' && document.querySelector('.nav-item')", "login " + email, timeout=30)
    await navigate(browser, "/messages", '[data-action="new-group"]')


def bubble_count(text, outgoing=None):
    selector = ".chat-history .message-bubble" + (".outgoing" if outgoing is True else ":not(.outgoing)" if outgoing is False else "")
    return f'[...document.querySelectorAll({json.dumps(selector)})].filter(el => el.querySelector("p")?.textContent === {json.dumps(text)}).length'


def sender_bubble(text, sender_name):
    return (f'[...document.querySelectorAll(".chat-history .message-bubble:not(.outgoing)")]'
            f'.some(el => el.querySelector("p")?.textContent === {json.dumps(text)} && '
            f'(el.querySelector("span")?.textContent || "").includes({json.dumps(sender_name)}))')


async def send_message(sender, text):
    await poll(sender, f'!document.querySelector({json.dumps(INPUT)}).disabled', "message sender ready")
    await input_text(sender, INPUT, text)
    await submit(sender, FORM)
    await check(sender, bubble_count(text, True) + " === 1", "sender echo appears exactly once")
    await check(sender, f'document.querySelector({json.dumps(INPUT)}).value === ""', "draft clears after sender echo")


async def open_group_from_list(browser, group_key):
    link = conversation_selector(group_key)
    await poll(browser, f'document.querySelector({json.dumps(link)}) !== null', "group appears in conversation list", timeout=15)
    await click(browser, link)
    await poll(browser, f'location.pathname === {json.dumps("/messages/" + group_key)} && document.querySelector(".chat-header strong")?.textContent === {json.dumps(GROUP_NAME)} && document.querySelector({json.dumps(INPUT)}) !== null', "open group conversation", timeout=15)


async def run(browser):
    async with chrome() as friend, chrome() as third:
        await login(browser, "son@example.test")
        await navigate(browser, "/friends/requests", '[data-action="accept"][data-value="user-3"]')
        await click(browser, '[data-action="accept"][data-value="user-3"]')
        await server_check(lambda state: any(f["id"] == "friendship-1" and f["status"] == "ACCEPTED" for f in state["friendships"]), "accept pending friend request for group member")
        await navigate(browser, "/messages", '[data-action="new-group"]')
        await login(friend, "friend@example.test")
        await login(third, "sender@example.test")

        # Dialog only offers accepted friends; creation requires a name and 2 friends.
        await click(browser, '[data-action="new-group"]')
        await poll(browser, 'document.querySelector(\'[name="group-name"]\') !== null', "new group dialog open")
        await check(browser, '(() => { const labels = [...document.querySelectorAll(".group-member-choice")].map(el => el.textContent.trim()); return labels.length === 2 && labels.includes("Bạn Kiểm Thử") && labels.includes("Người gửi lời mời") && !labels.includes("Người Lạ Kiểm Thử"); })()', "group dialog lists only accepted friends")
        await check(browser, 'document.querySelector(\'[data-action="create-group"]\').disabled', "create group is disabled without a valid draft")
        await input_text(browser, '[name="group-name"]', GROUP_NAME)
        await check(browser, 'document.querySelector(\'[data-action="create-group"]\').disabled', "create group still requires 2 friends")
        await click(browser, '.group-member-choice:nth-child(1) input[type="checkbox"]')
        await check(browser, 'document.querySelector(\'[data-action="create-group"]\').disabled', "one friend is not enough")
        await click(browser, '.group-member-choice:nth-child(2) input[type="checkbox"]')
        await check(browser, 'document.querySelectorAll(".group-member-choice input:checked").length === 2 && !document.querySelector(\'[data-action="create-group"]\').disabled', "valid draft enables create group")
        await click(browser, '[data-action="create-group"]')
        await poll(browser, f'location.pathname.startsWith("/messages/group-") && document.querySelector(".chat-header strong")?.textContent === {json.dumps(GROUP_NAME)}', "group created and opened", timeout=15)
        group_key = await browser.evaluate("location.pathname.split('/').pop()")
        link = conversation_selector(group_key)
        await check(browser, 'document.querySelector(".chat-header p")?.textContent === "3 thành viên"', "group header shows 3 members")
        await check(browser, f'Boolean(document.querySelector({json.dumps(link)}))', "group appears in conversation list")

        state = await server_check(lambda state: any(c.get("type") == "GROUP" and c.get("name") == GROUP_NAME for c in state["conversations"]), "group conversation persisted")
        group = next(c for c in state["conversations"] if c.get("type") == "GROUP" and c.get("name") == GROUP_NAME)
        assert group_key == "group-" + group["id"], (group_key, group["id"])
        assert set(group["participantIds"]) == {"user-1", "user-2", "user-3"}
        assert group["ownerId"] == "user-1"
        assert any(r["method"] == "POST" and r["path"] == "/api/chat/conversations" and 200 <= r["status"] < 300 and r["body"].get("name") == GROUP_NAME and set(r["body"].get("participantIds", [])) == {"user-2", "user-3"} for r in state["requests"]), "group create sends name and friend IDs"

        text1 = "Chào cả nhóm từ Sơn"
        await send_message(browser, text1)
        await server_check(lambda state: len([m for m in state["messages"] if m["content"] == text1]) == 1 and any(r["method"] == "STOMP" and r["path"] == "/app/chat.send" and r["body"].get("conversationId") == group["id"] and r["body"].get("content") == text1 for r in state["requests"]), "group SEND persists once with group conversation ID")

        # Members see the new group appear live, then open it and read history.
        for peer, label in ((friend, "friend"), (third, "third member")):
            await poll(peer, f'document.querySelector({json.dumps(link)}) !== null', "group appears live for " + label, timeout=15)
            await check(peer, f'document.querySelector({json.dumps(link + " strong")})?.textContent === {json.dumps(GROUP_NAME)}', "group name shown in list for " + label)
            await check(peer, f'document.querySelector({json.dumps(link + " .count-badge")})?.textContent.trim() === "1"', "unread badge for " + label)
            await open_group_from_list(peer, group_key)
            await check(peer, bubble_count(text1, False) + " === 1", "history shows live message once for " + label)
            await check(peer, sender_bubble(text1, "Thiên Sơn"), "sender name shown for " + label)
        await server_check(lambda state: all(any(m["content"] == text1 and uid in m["readBy"] for m in state["messages"]) for uid in ("user-2", "user-3")), "opening group marks message read for each member")
        await check(friend, '!document.querySelector(".conversation.selected .count-badge")', "selected group clears unread badge")

        text2 = "Phản hồi nhóm từ bạn"
        await send_message(friend, text2)
        await check(browser, bubble_count(text2, False) + " === 1", "owner gets exactly one live group reply")
        await check(browser, sender_bubble(text2, "Bạn Kiểm Thử"), "owner sees sender name on group reply")
        await check(third, bubble_count(text2, False) + " === 1", "third member gets exactly one live group reply")
        await check(third, sender_bubble(text2, "Bạn Kiểm Thử"), "third member sees sender name")
        await server_check(lambda state: len([m for m in state["messages"] if m["content"] == text2]) == 1 and any(m["content"] == text2 and "user-1" in m["readBy"] for m in state["messages"]), "group reply persists once and is marked read while selected")

        # Full reload restores the group header, member count, and saved history over HTTP.
        before = sum(r["path"] == f"/api/chat/conversations/{group['id']}/messages" for r in control("/__test/state")["requests"])
        previous_document = await browser.evaluate("performance.timeOrigin")
        await browser.send("Page.reload")
        await poll(browser, f'performance.timeOrigin !== {json.dumps(previous_document)} && location.pathname === {json.dumps("/messages/" + group_key)} && document.querySelector(".chat-header strong")?.textContent === {json.dumps(GROUP_NAME)} && document.querySelector({json.dumps(INPUT)}) !== null', "group page after reload", timeout=30)
        await check(browser, 'document.querySelector(".chat-header p")?.textContent === "3 thành viên"', "reloaded group keeps member count")
        await check(browser, bubble_count(text1, True) + " === 1", "reloaded history keeps one owner message")
        await check(browser, bubble_count(text2, False) + " === 1", "reloaded history keeps one reply")
        await server_check(lambda state: sum(r["path"] == f"/api/chat/conversations/{group['id']}/messages" for r in state["requests"]) > before, "reload reads group history through HTTP")

        # A block stops new messages in both chats; the group keeps its history and stays open (AT-37).
        await navigate(browser, "/profile/user-2", '[data-action="block"][data-value="user-2"]')
        await click(browser, '[data-action="block"][data-value="user-2"]')
        await click(browser, '[data-action="confirm-block"]')
        await server_check(lambda state: any(b["userId"] == "user-1" and b["targetId"] == "user-2" for b in state["blocks"]), "owner blocks friend through profile UI")
        await navigate(browser, "/messages/user-2", '.chat-blocked')
        await check(browser, f'document.querySelector({json.dumps(INPUT)}).disabled', "private chat remains disabled after block")
        await navigate(browser, "/messages/" + group_key, INPUT)
        await check(browser, '!document.querySelector(".chat-blocked")', "group chat has no blocked banner")
        await poll(browser, f'!document.querySelector({json.dumps(INPUT)}).disabled', "group thread stays open despite block")
        text3 = "Tin này bị từ chối do chặn"
        await input_text(browser, INPUT, text3)
        await submit(browser, FORM)
        await poll(browser, '(document.body.textContent || "").includes("một thành viên trong nhóm")', "sender is told why the group message was refused", timeout=15)
        await check(browser, bubble_count(text3) + " === 0", "refused message is not shown as sent")
        await check(browser, f'document.querySelector({json.dumps(INPUT)}).value === {json.dumps(text3)}', "draft is kept after refusal")
        await check(browser, bubble_count(text1, True) + " === 1", "group history stays readable after block")
        await server_check(lambda state: not any(m["content"] == text3 for m in state["messages"]), "refused group message is never stored")

        # Owner leaves: random remaining member becomes owner; group stays usable.
        await click(browser, '[data-action="leave-group"]')
        await click(browser, '[data-action="confirm-leave-group"]')
        await poll(browser, 'location.pathname === "/messages"', "owner redirected after leaving group", timeout=15)
        await poll(browser, f'document.querySelector({json.dumps(link)}) === null', "left group disappears from owner conversation list")
        state = await server_check(lambda state: any(r["method"] == "POST" and r["path"] == f"/api/chat/conversations/{group['id']}/leave" and 200 <= r["status"] < 300 for r in state["requests"]) and not any(c["id"] == group["id"] and "user-1" in c["participantIds"] for c in state["conversations"]), "leave request removes owner from group")
        remaining = next(c for c in state["conversations"] if c["id"] == group["id"])
        assert set(remaining["participantIds"]) == {"user-2", "user-3"}
        assert remaining["ownerId"] in ("user-2", "user-3")

        previous_document = await browser.evaluate("performance.timeOrigin")
        await browser.send("Page.navigate", {"url": BASE_URL + "/messages/" + group_key})
        await poll(browser, f'performance.timeOrigin !== {json.dumps(previous_document)} && location.pathname === {json.dumps("/messages/" + group_key)} && (document.querySelector(".chat-placeholder")?.textContent || "").includes("Không tìm thấy cuộc trò chuyện")', "left member cannot open group", timeout=30)
        await check(browser, f'!document.querySelector({json.dumps(FORM)})', "left member has no group composer")
        await server_check(lambda state: any(r["method"] == "GET" and r["path"] == f"/api/chat/conversations/{group['id']}/messages" and r["status"] == 403 for r in state["requests"]), "backend rejects history request from former member")

        previous_document = await friend.evaluate("performance.timeOrigin")
        await friend.send("Page.reload")
        await poll(friend, f'performance.timeOrigin !== {json.dumps(previous_document)} && location.pathname === {json.dumps("/messages/" + group_key)} && document.querySelector(".chat-header strong")?.textContent === {json.dumps(GROUP_NAME)} && document.querySelector({json.dumps(INPUT)}) !== null', "remaining member reloads group", timeout=30)
        await check(friend, 'document.querySelector(".chat-header p")?.textContent === "2 thành viên"', "group member count drops to 2 after owner leaves")
        text4 = "Nhóm tiếp tục sau khi chủ nhóm rời"
        await send_message(friend, text4)
        await check(third, bubble_count(text4, False) + " === 1", "third member still receives live message after owner transfer")
        await check(third, sender_bubble(text4, "Bạn Kiểm Thử"), "third member sees sender name after owner transfer")
        await server_check(lambda state: len([m for m in state["messages"] if m["content"] == text4]) == 1, "message after owner transfer persists once")

        # Remaining members leave; deleting the last member removes the empty group.
        await click(friend, '[data-action="leave-group"]')
        await click(friend, '[data-action="confirm-leave-group"]')
        await poll(friend, 'location.pathname === "/messages"', "friend redirected after leaving", timeout=15)
        await server_check(lambda state: any(c["id"] == group["id"] and c["participantIds"] == ["user-3"] and c["ownerId"] == "user-3" for c in state["conversations"]), "non-owner leave removes only that member")
        await click(third, '[data-action="leave-group"]')
        await click(third, '[data-action="confirm-leave-group"]')
        await poll(third, 'location.pathname === "/messages"', "last member redirected after leaving", timeout=15)
        await server_check(lambda state: not any(c["id"] == group["id"] for c in state["conversations"]), "last member leave deletes empty group")
        await poll(third, f'document.querySelector({json.dumps(link)}) === null', "left group disappears for last member")
