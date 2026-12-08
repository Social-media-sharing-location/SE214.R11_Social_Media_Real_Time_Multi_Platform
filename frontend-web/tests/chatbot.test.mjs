import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import * as jsxRuntime from "react/jsx-runtime";
import ts from "typescript";
import { ApiClient } from "../src/lib/api-client.ts";
import { chatbotError, parseChatbotStream, streamChatbot } from "../src/lib/chatbot-api.ts";
import * as contract from "../src/lib/chatbot-contract.ts";
import { translate } from "../src/lib/i18n.ts";

const place = {
  placeId: "cafe-a", name: "Cà phê A", link: "/places/cafe-a", rating: 4.5, reviewCount: 12,
  categoryId: "cafe", address: null, area: { id: "thu-duc", name: "Thủ Đức" }, priceLevel: null,
  attributes: [{ attributeId: "quiet", name: "Yên tĩnh", averageScore: 4.7 }],
  aspects: [{ label: "Không gian", praiseCount: 2, complaintCount: 0 }],
};
const usage = { promptTokens: 3, completionTokens: 5, totalTokens: 8 };
const encoder = new TextEncoder();
const { mergePlaces, parseChatbotEvent } = contract;

function stream(chunks) {
  return new ReadableStream({ start(controller) {
    chunks.forEach(chunk => controller.enqueue(chunk));
    controller.close();
  } });
}

test("SSE preserves split lines and UTF-8 and consumes several events in one chunk", async () => {
  const bytes = encoder.encode(
    ': keepalive\r\nevent: status\r\ndata: {"message":"Đang tìm quán..."}\r\n\r\n' +
    'event: delta\rdata: {"text":\rdata: " Mây "}\r\r' +
    'event: unknown\ndata: {}\n\nevent: delta\ndata: {"text":1}\n\n' +
    `event: done\ndata: ${JSON.stringify({ usage })}\n\n`,
  );
  const events = [];
  const split = 70;
  for await (const event of parseChatbotStream(stream([
    ...Array.from(bytes.slice(0, split), byte => Uint8Array.of(byte)), bytes.slice(split),
  ]))) events.push(event);
  assert.deepEqual(events, [
    { type: "status", message: "Đang tìm quán..." }, { type: "delta", text: " Mây " }, { type: "done", usage },
  ]);
});

test("event validation checks nested facts and projects the fields the UI uses", () => {
  assert.deepEqual(parseChatbotEvent("places", { places: [{ ...place, ignored: true }] }), { type: "places", places: [place] });
  assert.deepEqual(parseChatbotEvent("comparison", { places: [{ ...place, rating: null }] })?.places[0].rating, null);
  assert.deepEqual(parseChatbotEvent("error", { code: "FUTURE_ERROR" }), { type: "error", code: "FUTURE_ERROR" });
  for (const invalid of [
    { ...place, link: "https://example.test/cafe-a" }, { ...place, link: "/places/another" },
    { ...place, rating: 6 }, { ...place, reviewCount: 1.5 }, { ...place, area: "Thủ Đức" },
    { ...place, attributes: [{ ...place.attributes[0], averageScore: "4.7" }] },
    { ...place, aspects: [{ ...place.aspects[0], complaintCount: -1 }] },
  ]) assert.equal(parseChatbotEvent("places", { places: [invalid] }), null);
  assert.equal(parseChatbotEvent("done", { usage: { ...usage, totalTokens: -1 } }), null);
});

test("later place events update an existing place without moving it", () => {
  const other = { ...place, placeId: "cafe-b", link: "/places/cafe-b" };
  const update = { ...place, reviewCount: 14 };
  assert.deepEqual(mergePlaces([place, other], [update]), [update, other]);
  assert.deepEqual(mergePlaces([], [place, update, other]), [update, other]);
});

test("answer Markdown renders safe elements and only links to individual places", () => {
  const source = readFileSync(new URL("../src/components/assistant/answer-markdown.tsx", import.meta.url), "utf8");
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  });
  const exports = {};
  const imports = {
    "next/link": props => createElement("a", props),
    "react/jsx-runtime": jsxRuntime,
    "@/lib/chatbot-contract": contract,
    "./assistant.module.css": {},
  };
  runInNewContext(outputText, { exports, require: name => imports[name] });
  const text = "[x](http://evil) [x](/places/abc) [up](/places/%2e%2e) <script>alert(1)</script>\n\n" +
    "- **Cà phê**\n  - Yên tĩnh\n- [Góc Sách](/places/abc?next=evil)";
  const markup = renderToStaticMarkup(createElement(exports.AnswerMarkdown, { text }));
  assert.match(markup, /<p>x <a href="\/places\/abc">x<\/a> up &lt;script&gt;alert\(1\)&lt;\/script&gt;<\/p>/);
  assert.match(markup, /<ul><li><strong>Cà phê<\/strong><ul><li>Yên tĩnh<\/li><\/ul><\/li><li>Góc Sách<\/li><\/ul>/);
  assert.equal((markup.match(/<a /g) || []).length, 1);
});

test("chatbot errors use localized public copy and a transient retry policy", () => {
  for (const [status, code, copy, retryable] of [
    [200, "AI_NOT_CONFIGURED", "Trợ lý AI chưa được cấu hình.", false],
    [200, "QUOTA_EXCEEDED", "Bạn đã dùng hết lượt trợ lý AI hôm nay.", false],
    [429, undefined, "Bạn gửi hơi nhanh, thử lại sau vài giây.", true],
    [200, "AI_UNAVAILABLE", "Trợ lý AI đang bận, thử lại sau.", true],
    [undefined, undefined, "Trợ lý AI đang bận, thử lại sau.", true],
  ]) {
    const error = chatbotError(status, code);
    assert.equal(translate("vi", error.key), copy);
    assert.equal(error.retryable, retryable);
  }
});

test("chatbot retries one 401 through the shared session refresh flow", async t => {
  const client = new ApiClient({ baseUrl: "http://gateway.test" });
  client.setSession({ accountId: "u", email: "u@example.test", accessToken: "expired", refreshToken: "refresh" });
  const calls = [];
  t.mock.method(globalThis, "fetch", async (url, options) => {
    calls.push([url, new Headers(options.headers).get("Authorization"), JSON.parse(options.body)]);
    if (url.endsWith("/refresh")) return Response.json({ success: true, data: { accessToken: "renewed" } });
    if (calls.length === 1) return new Response(null, { status: 401 });
    return new Response(`event: done\ndata: ${JSON.stringify({ usage })}\n\n`, { headers: { "Content-Type": "text/event-stream" } });
  });
  const body = { message: "Có quán nào yên tĩnh?", history: [{ role: "user", text: "Xin chào" }] };
  const events = [];
  await streamChatbot(body, event => events.push(event), new AbortController().signal, client);
  assert.deepEqual(calls, [
    ["http://gateway.test/api/chatbot/messages", "Bearer expired", body],
    ["http://gateway.test/api/auth/refresh", null, { refreshToken: "refresh" }],
    ["http://gateway.test/api/chatbot/messages", "Bearer renewed", body],
  ]);
  assert.deepEqual(events, [{ type: "done", usage }]);
});

test("the app shell links to the assistant route in Vietnamese and English", () => {
  const shell = readFileSync(new URL("../src/components/app-shell.tsx", import.meta.url), "utf8");
  const route = readFileSync(new URL("../src/app/assistant/page.tsx", import.meta.url), "utf8");
  assert.match(shell, /\["assistant", "nav.assistant", Bot\]/);
  assert.match(route, /title: "Trợ lý AI · VibeSocial"/);
  assert.equal(translate("vi", "nav.assistant"), "Trợ lý AI");
  assert.equal(translate("en", "nav.assistant"), "AI Assistant");
});
