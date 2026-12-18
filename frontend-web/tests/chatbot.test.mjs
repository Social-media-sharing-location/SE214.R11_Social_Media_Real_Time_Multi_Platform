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

const stops = [
  { activity: "Học bài", categoryId: "cafe", place },
  { activity: "Ăn tối", categoryId: "restaurant-food", place: null },
  { activity: "Mua áo", categoryId: "fashion-store", place: {
    ...place, placeId: "shop", link: "/places/shop", name: "Tiệm Áo", categoryId: "fashion-store",
  } },
  { activity: "Uống cà phê", categoryId: "cafe", place: {
    ...place, placeId: "last", link: "/places/last", name: "Cà phê B",
  } },
];
const mapsBase = "https://www.google.com/maps/dir/?api=1&origin=10%2C106";
const itinerary = {
  stops, legKm: [2, 1.4], totalKm: 3.4, mapsUrl: mapsBase + "&destination=10%2C106.01&waypoints=10%2C106.02",
  alternative: {
    stops: [stops[0], stops[1], stops[3], stops[2]], legKm: [1, 1.4], totalKm: 2.4,
    mapsUrl: mapsBase + "&destination=10%2C106.02&waypoints=10%2C106.01",
  },
};

test("SSE parses an itinerary with both routes and rejects invalid distances and Maps URLs", async () => {
  const events = [];
  const frames = `event: itinerary\ndata: ${JSON.stringify(itinerary)}\n\n`;
  for await (const event of parseChatbotStream(stream([encoder.encode(frames)]))) events.push(event);
  assert.deepEqual(events, [{ type: "itinerary", itinerary }]);
  for (const invalid of [
    { ...itinerary, mapsUrl: "https://www.google.com.example/maps/dir/?api=1" },
    { ...itinerary, mapsUrl: itinerary.mapsUrl + "&travelmode=walking" },
    { ...itinerary, legKm: [1] },
    { ...itinerary, totalKm: Infinity },
    { ...itinerary, alternative: { ...itinerary.alternative, mapsUrl: "javascript:alert(1)" } },
  ]) assert.equal(parseChatbotEvent("itinerary", invalid), null);
});

test("the itinerary toggle updates the stop list, distances and full Google Maps link", () => {
  const source = readFileSync(new URL("../src/components/assistant/itinerary-card.tsx", import.meta.url), "utf8");
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  });
  const exports = {};
  let selection = null;
  const imports = {
    "next/link": props => createElement("a", props),
    "react": { useState: () => [selection, value => { selection = value; }] },
    "react/jsx-runtime": jsxRuntime,
    "./assistant.module.css": {},
  };
  runInNewContext(outputText, { exports, require: name => imports[name] });
  const props = { itinerary, t: (key, values) => translate("vi", key, values), numbers: new Intl.NumberFormat("vi") };
  const withMarkup = () => {
    const view = exports.ItineraryCard(props);
    const [toggle, list, footer] = view.props.children;
    const markup = renderToStaticMarkup(view);
    assert.match(markup, /Không tìm thấy địa điểm/);
    assert.match(markup, /target="_blank" rel="noopener noreferrer"/);
    return { toggle, list, footer, markup };
  };
  const original = withMarkup();
  assert.match(original.markup, /Giữ thứ tự của bạn · 3,4 km/);
  assert.match(original.markup, /Đường ngắn nhất · 2,4 km/);
  assert.match(original.markup, /Tổng quãng đường · 3,4 km/);
  assert.match(renderToStaticMarkup(original.list), /Học bài.*Ăn tối.*Mua áo.*Uống cà phê/);
  assert.equal(original.footer.props.children[1].props.href, itinerary.mapsUrl);

  const shortestButton = original.toggle.props.children[1];
  assert.equal(shortestButton.props["aria-pressed"], false);
  shortestButton.props.onClick();
  const shortest = withMarkup();
  assert.match(renderToStaticMarkup(shortest.list), /Học bài.*Ăn tối.*Uống cà phê.*Mua áo/);
  assert.match(shortest.markup, /Tổng quãng đường · 2,4 km/);
  assert.equal(shortest.footer.props.children[1].props.href, itinerary.alternative.mapsUrl);
  assert.equal(shortest.toggle.props.children[1].props["aria-pressed"], true);

  shortest.toggle.props.children[0].props.onClick();
  assert.equal(withMarkup().footer.props.children[1].props.href, itinerary.mapsUrl);
  const withoutAlternative = renderToStaticMarkup(exports.ItineraryCard({
    ...props, itinerary: { ...itinerary, alternative: undefined },
  }));
  assert.doesNotMatch(withoutAlternative, /<button/);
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

  const rich = [
    "## Gợi ý *Quận 1*",
    "1. [Góc Sân](/places/p1) — `4.8/5`",
    "2. Thứ tự hai",
    "",
    "| Quán | Điểm |",
    "| --- | --- |",
    "| Góc Sân | 4.8 |",
    "",
    "```",
    "<img src=x onerror=alert(1)>",
    "```",
  ].join("\n");
  const richHtml = renderToStaticMarkup(createElement(exports.AnswerMarkdown, { text: rich }));
  assert.match(richHtml, /<h3>Gợi ý <em>Quận 1<\/em><\/h3>/);
  assert.match(richHtml, /<ol><li><a href="\/places\/p1">Góc Sân<\/a> — <code>4\.8\/5<\/code><\/li><li>Thứ tự hai<\/li><\/ol>/);
  assert.match(richHtml, /<table><thead><tr><th scope="col">Quán<\/th><th scope="col">Điểm<\/th><\/tr><\/thead><tbody><tr><td>Góc Sân<\/td><td>4\.8<\/td><\/tr><\/tbody><\/table>/);
  assert.match(richHtml, /<pre><code>&lt;img src=x onerror=alert\(1\)&gt;<\/code><\/pre>/);

  const nestedOrdered = [
    "1. [Góc Sân](/places/p1)",
    "   - Địa chỉ: Quận 1",
    "   - Yên tĩnh",
    "2. Thứ tự hai",
  ].join("\n");
  const nestedHtml = renderToStaticMarkup(createElement(exports.AnswerMarkdown, { text: nestedOrdered }));
  assert.equal((nestedHtml.match(/<ol>/g) || []).length, 1, "nested bullets keep one continuous ordered list");
  assert.match(
    nestedHtml,
    /<ol><li><a href="\/places\/p1">Góc Sân<\/a><ul><li>Địa chỉ: Quận 1<\/li><li>Yên tĩnh<\/li><\/ul><\/li><li>Thứ tự hai<\/li><\/ol>/,
  );
});

test("chatbot errors use localized public copy and a transient retry policy", () => {
  for (const [status, code, viCopy, enCopy, retryable] of [
    [200, "AI_NOT_CONFIGURED", "Trợ lý AI chưa được cấu hình.", "The AI assistant hasn’t been configured.", false],
    [200, "QUOTA_EXCEEDED", "Bạn đã dùng hết lượt trợ lý AI hôm nay.", "You’ve reached today’s AI assistant limit.", false],
    [429, undefined, "Bạn gửi hơi nhanh, thử lại sau vài giây.", "You’re sending messages too quickly. Try again in a few seconds.", true],
    [200, "AI_PROVIDER_ERROR", "Dịch vụ AI tạm gặp sự cố. Bạn thử lại sau vài giây nhé.", "The AI provider ran into a temporary issue. Please try again shortly.", true],
    [200, "AI_TIMEOUT", "Trợ lý AI phản hồi quá lâu. Bạn thử lại hoặc rút gọn câu hỏi nhé.", "The AI assistant took too long to respond. Please try again or shorten your question.", true],
    [504, undefined, "Trợ lý AI phản hồi quá lâu. Bạn thử lại hoặc rút gọn câu hỏi nhé.", "The AI assistant took too long to respond. Please try again or shorten your question.", true],
    [200, "SERVICE_UNAVAILABLE", "Hệ thống tạm thời gián đoạn. Bạn thử lại sau vài giây nhé.", "The service is temporarily unavailable. Please try again shortly.", true],
    [200, "AI_UNAVAILABLE", "Trợ lý AI đang bận, thử lại sau.", "The AI assistant is busy. Try again later.", true],
    [undefined, undefined, "Trợ lý AI đang bận, thử lại sau.", "The AI assistant is busy. Try again later.", true],
  ]) {
    const error = chatbotError(status, code);
    assert.equal(translate("vi", error.key), viCopy);
    assert.equal(translate("en", error.key), enCopy);
    assert.equal(error.retryable, retryable);
  }
});

test("streamChatbot delivers places before throwing a mid-stream error code", async t => {
  const client = new ApiClient({ baseUrl: "http://gateway.test" });
  client.setSession({ accountId: "u", email: "u@example.test", accessToken: "tok", refreshToken: "ref" });
  const sse =
    `event: places\ndata: ${JSON.stringify({ places: [place] })}\n\n` +
    `event: error\ndata: ${JSON.stringify({ code: "AI_PROVIDER_ERROR" })}\n\n`;
  t.mock.method(globalThis, "fetch", async () => new Response(sse, { headers: { "Content-Type": "text/event-stream" } }));
  const events = [];
  await assert.rejects(
    () => streamChatbot({ message: "Tìm quán yên tĩnh", history: [] }, event => events.push(event), new AbortController().signal, client),
    err => err && err.code === "AI_PROVIDER_ERROR",
  );
  assert.deepEqual(events, [{ type: "places", places: [place] }]);
});

test("MessageList preserves already-received place cards when a turn fails", () => {
  const source = readFileSync(new URL("../src/components/assistant/message-list.tsx", import.meta.url), "utf8");
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  });
  const exports = {};
  const imports = {
    "lucide-react": { MessageSquareText: () => null },
    "react": { useEffect: () => {}, useRef: initial => ({ current: initial }) },
    "react/jsx-runtime": jsxRuntime,
    "@/lib/chatbot-api": { chatbotError },
    "./answer-markdown": { AnswerMarkdown: ({ text }) => createElement("p", null, text) },
    "./comparison-table": { ComparisonTable: () => null },
    "./itinerary-card": { ItineraryCard: () => null },
    "./place-chips": {
      PlaceChips: ({ places }) => createElement(
        "ul",
        { "data-testid": "place-chips" },
        places.map(item => createElement("li", { key: item.placeId }, item.name)),
      ),
    },
    "./assistant.module.css": {},
  };
  runInNewContext(outputText, { exports, require: name => imports[name] });
  const markup = renderToStaticMarkup(createElement(exports.MessageList, {
    turns: [{
      id: "turn-1",
      question: "Tìm quán yên tĩnh",
      text: "",
      status: "",
      places: [place],
      comparison: [],
      phase: "failed",
      failure: { status: 200, code: "AI_PROVIDER_ERROR" },
    }],
    locale: "vi",
    t: (key, values) => translate("vi", key, values),
    onRetry: () => {},
  }));
  assert.match(markup, /Cà phê A/);
  assert.match(markup, /Dịch vụ AI tạm gặp sự cố/);
  assert.match(markup, /Thử lại/);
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

test("the assistant route stays intact with translations while hidden from primary shell navigation", () => {
  const shell = readFileSync(new URL("../src/components/app-shell.tsx", import.meta.url), "utf8");
  const route = readFileSync(new URL("../src/app/assistant/page.tsx", import.meta.url), "utf8");
  assert.doesNotMatch(shell, /\["assistant",\s*"nav\.assistant"/);
  assert.doesNotMatch(shell, /\["outings",\s*"nav\.outings"/);
  assert.match(route, /title: "Trợ lý AI · VibeSocial"/);
  assert.equal(translate("vi", "nav.assistant"), "Trợ lý AI");
  assert.equal(translate("en", "nav.assistant"), "AI Assistant");
});
