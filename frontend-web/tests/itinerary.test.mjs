import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import * as jsxRuntime from "react/jsx-runtime";
import ts from "typescript";
import { ApiClient, ApiError } from "../src/lib/api-client.ts";
import { parseChatbotStream } from "../src/lib/chatbot-api.ts";
import { parseChatbotItinerary } from "../src/lib/chatbot-contract.ts";
import { createItineraryApi, itineraryError } from "../src/lib/itinerary-api.ts";
import { translate } from "../src/lib/i18n.ts";
import * as route from "../src/lib/itinerary.ts";

const id = "aa111111-1111-4111-8111-111111111111";
const venue = (placeId, name, latitude, categoryId = "cafe") => ({
  placeId, name, latitude, longitude: 106, categoryId, address: "Số 9 & 11, [Thủ Đức] #2",
  rating: 4.5, priceLevel: "BUDGET", link: `/places/${placeId}`,
  reviewCount: 1, area: null, aspects: [], attributes: [],
});
const a = venue("a", "Cà phê Mây", 10);
const b = venue("b", "Bún & Cơm | Nhà [An] #3", 10.01, "restaurant-food");
const c = venue("c", "Tiệm Áo", 10.02, "fashion-store");
const d = venue("d", "Sách | Trà", 10.03);
const e = venue("e", "Cà phê Gió", 10.05);
const stop = (activity, choices, categoryId = "cafe", suggested = false, time = null) =>
  ({ activity, choices, categoryId, suggested, time });
const plan = {
  areaName: "Thủ Đức",
  stops: [
    stop("Học bài", [a, d, e], "cafe", false, "14:00"),
    stop("Ăn tối", [b], "restaurant-food"),
    stop("Mua áo", [c], "fashion-store", true),
    stop("Uống cà phê", [d, a]),
  ],
  options: [
    { kind: "taste", placeIds: ["a", "b", "c", "d"] },
    { kind: "fresh", placeIds: ["e", "b", "c", "a"] },
  ],
  notes: [{ code: "UNSUPPORTED_ACTIVITY", items: ["xem phim"] }],
};
const selection = route.selectOption(plan.options[0]);
const chosen = route.selectedStops(plan, selection);

test("SSE accepts prioritized itineraries and rejects invalid routes, times, venues and legacy cards", async () => {
  const text = `event: itinerary\ndata: ${JSON.stringify(plan)}\n\n`;
  const stream = new ReadableStream({ start(controller) {
    controller.enqueue(new TextEncoder().encode(text));
    controller.close();
  } });
  const events = [];
  for await (const event of parseChatbotStream(stream)) events.push(event);
  assert.deepEqual(events, [{ type: "itinerary", itinerary: { ...plan, startsNearUser: false } }]);
  const withFirstStop = change => ({ ...plan, stops: [{ ...plan.stops[0], ...change }, ...plan.stops.slice(1)] });
  for (const bad of [
    { stops: [{ activity: "Học bài", categoryId: "cafe", place: a }] },
    { ...plan, options: [{ kind: "fresh", placeIds: ["a", "b", "c", "a"] }] },
    { ...plan, options: [{ kind: "fresh", placeIds: ["a", "b", "a", "d"] }] },
    { ...plan, options: [{ kind: "fresh", placeIds: ["a", "b", "c", null] }] },
    { ...plan, notes: [{ code: "UNKNOWN", items: [] }] },
    withFirstStop({ time: "25:00" }),
    withFirstStop({ choices: [{ ...a, latitude: Infinity }, d, e] }),
    withFirstStop({ choices: [{ ...a, link: "https://example.com" }, d, e] }),
  ]) assert.equal(parseChatbotItinerary(bad), null);
  const empty = { ...plan, stops: [stop("Uống cà phê", [])], options: [] };
  assert.deepEqual(parseChatbotItinerary(empty), { ...empty, startsNearUser: false });
});

test("selected stops enforce unique venues and keep two places through swaps and removals", () => {
  assert.deepEqual(route.swapChoices(plan, selection, selection[0]).map(choice => choice.placeId), ["e"]);
  assert.strictEqual(route.swapStop(plan, selection, 0, "d"), selection);
  assert.strictEqual(route.swapStop(plan, selection, 0, "b"), selection);
  const swapped = route.swapStop(plan, selection, 0, "e");
  const updated = route.selectedStops(plan, swapped);
  assert.equal(updated[0].venue.name, e.name);
  assert.notEqual(route.routeDistances(updated).total, route.routeDistances(chosen).total);
  assert.notEqual(route.placeMapsLink(updated[0].venue), route.placeMapsLink(chosen[0].venue));
  assert.notEqual(route.routeMapsLink(updated), route.routeMapsLink(chosen));
  const hasPlace = row => row.placeId !== null;
  const three = route.removeStop(swapped, 1, hasPlace);
  assert.notEqual(route.routeMapsLink(route.selectedStops(plan, three)), route.routeMapsLink(updated));
  const two = route.removeStop(three, 0, hasPlace);
  assert.strictEqual(route.removeStop(two, 0, hasPlace), two);
});

test("Maps uses catalog venue text, safely separates waypoints and falls back to coordinates", () => {
  const search = new URL(route.placeMapsLink(chosen[1].venue));
  assert.equal(search.origin, "https://www.google.com");
  assert.equal(search.pathname, "/maps/search/");
  assert.equal(search.searchParams.get("query"), `${b.name}, ${b.address}`);
  assert.match(search.search, /%26.*%7C.*%5B.*%5D.*%23/);
  assert.match(search.search, /%E1/);
  assert.equal(search.hash, "");
  const link = new URL(route.routeMapsLink(chosen));
  assert.equal(link.searchParams.get("origin"), `${a.name}, ${a.address}`);
  assert.equal(link.searchParams.get("destination"), `${d.name}, ${d.address}`);
  assert.deepEqual(link.searchParams.get("waypoints").split("|"), [
    `${b.name.replace("|", "｜")}, ${b.address}`, `${c.name}, ${c.address}`,
  ]);
  const fallback = new URL(route.placeMapsLink({ ...a, address: " ", available: true }));
  assert.equal(fallback.searchParams.get("query"), "10,106");
  assert.equal(route.placeMapsLink({ ...a, available: false }), null);
  assert.equal(route.routeMapsLink([{ ...chosen[0], venue: { ...a, available: false } }, ...chosen.slice(1)]), null);
});

test("straight-line legs skip empty stops and save mapping emits only writable fields", () => {
  const missing = { activity: "Ăn tối", time: null, venue: null };
  const stops = [chosen[0], missing, chosen[2]];
  const { total, legs } = route.routeDistances(stops);
  assert.equal(legs[0], null);
  assert.equal(legs[1], null);
  assert.ok(Math.abs(legs[2] - 2.2239) < 0.001);
  assert.equal(total, legs[2]);
  assert.deepEqual(route.itineraryInput(" Cuối tuần ", " Thủ Đức ", stops), {
    title: "Cuối tuần", areaName: "Thủ Đức", startsNearUser: false, stops: [
      { activity: "Học bài", time: "14:00", placeId: "a" },
      { activity: "Mua áo", time: null, placeId: "c" },
    ],
  });
  assert.equal(route.itineraryInput("   ", "Thủ Đức", stops), null);
  assert.equal(route.itineraryInput("Cuối tuần", "Thủ Đức", [chosen[0], chosen[0]]), null);
});

test("validated draft round-trips through storage and rejects corrupt or duplicate state", () => {
  const draft = { step: "saved", selections: selection, title: "Cuối tuần", savedId: id };
  assert.deepEqual(route.parseCardDraft(JSON.parse(JSON.stringify(draft)), plan), draft);
  assert.equal(route.parseCardDraft({ ...draft, savedId: "../other" }, plan), undefined);
  assert.equal(route.parseCardDraft({ ...draft, selections: [{ index: 100, placeId: "a" }] }, plan), undefined);
  assert.equal(route.parseCardDraft({ ...draft, selections: selection.map(row => row.index === 3 ? { ...row, placeId: "a" } : row) }, plan), undefined);
  assert.deepEqual(route.moveStop(selection, 0, 1).map(row => row.index), [1, 0, 2, 3]);
});

const restView = {
  id, title: "Cuối tuần", areaName: plan.areaName,
  createdAt: "2026-12-18T12:00:00Z", updatedAt: "2026-12-18T12:00:00Z",
  stops: chosen.map(({ time, activity, venue: { link, reviewCount, area, aspects, attributes, ...details } }) =>
    ({ activity, time, ...details })),
};

test("near-user itinerary restores rounded distances and recomputes its first leg after swapping or removing", () => {
  const distances = { a: 1200, b: 300, c: 1700, d: 2000, e: 2500 };
  const nearby = {
    ...plan, startsNearUser: true, stops: plan.stops.map(stop => ({
      ...stop, choices: stop.choices.map(choice => ({ ...choice, distanceMeters: distances[choice.placeId] })),
    })),
  };
  const origin = { latitude: 10.123456789, longitude: 106.123456789 };
  const restored = parseChatbotItinerary(JSON.parse(JSON.stringify({ ...nearby, location: origin })));
  assert.deepEqual(restored, nearby);
  assert.equal(parseChatbotItinerary({ ...plan, startsNearUser: true }), null);
  assert.equal(parseChatbotItinerary({ ...nearby, startsNearUser: "true" }), null);
  const stops = route.selectedStops(restored, selection);
  const result = route.routeDistances(stops, true);
  assert.equal(result.legs[0], 1.2);
  assert.equal(result.total, route.routeDistances(stops).total + 1.2);
  const swapped = route.swapStop(restored, selection, 0, e.placeId);
  assert.equal(route.routeDistances(route.selectedStops(restored, swapped), true).legs[0], 2.5);
  const remaining = route.removeStop(swapped, 0, row => row.placeId !== null);
  assert.equal(route.routeDistances(route.selectedStops(restored, remaining), true).legs[0], 0.3);

  const link = new URL(route.routeMapsLink(stops, true));
  assert.equal(link.searchParams.has("origin"), false);
  assert.ok(link.searchParams.get("waypoints").startsWith(a.name));
  assert.ok(!link.href.includes(String(origin.latitude)));
  assert.equal(new URL(route.routeMapsLink(stops.slice(0, 1), true)).searchParams.get("destination"),
    `${a.name}, ${a.address}`);
  const input = route.itineraryInput("Cuối tuần", restored.areaName, stops, restored.startsNearUser);
  assert.equal(input.startsNearUser, true);
  assert.ok(!/latitude|longitude|distanceMeters/.test(JSON.stringify(input)));
  const saved = { ...restView, startsNearUser: true };
  assert.equal(route.isSavedItinerary(saved), true);
  assert.equal(route.routeDistances(route.savedStops(saved), true).total, route.routeDistances(stops).total);
  assert.ok(!new URL(route.routeMapsLink(route.savedStops(saved), saved.startsNearUser)).searchParams.has("origin"));
});

test("REST uses the outings envelope for list, create, reopen, update and delete", async context => {
  const client = new ApiClient({ baseUrl: "https://api.example.test", maxStartupWaitMs: 0 });
  const calls = [];
  context.mock.method(globalThis, "fetch", async (url, options) => {
    calls.push([new URL(url).pathname, new URL(url).search, options.method ?? "GET", options.body]);
    const data = new URL(url).search ? [
      { ...restView, id: "bb111111-1111-4111-8111-111111111111", createdAt: "2025-12-18T12:00:00Z" },
      restView,
    ] : restView;
    const body = options.method === "DELETE" ? {} : { data };
    return Response.json({ success: true, ...body }, { status: options.method === "POST" ? 201 : 200 });
  });
  const api = createItineraryApi(client);
  const input = route.itineraryInput(restView.title, restView.areaName, chosen);
  const saved = await api.save(input);
  assert.equal(saved.id, id);
  assert.equal((await api.list())[0].id, id);
  assert.deepEqual(await api.get(saved.id), restView);
  const updated = { ...input, stops: [...input.stops].reverse() };
  await api.save(updated, saved.id);
  await api.remove(saved.id);
  const base = "/api/recommendations/itineraries";
  assert.deepEqual(calls, [
    [base, "", "POST", JSON.stringify(input)],
    [base, "?limit=50&offset=0", "GET", undefined],
    [`${base}/${id}`, "", "GET", undefined],
    [`${base}/${id}`, "", "PUT", JSON.stringify(updated)],
    [`${base}/${id}`, "", "DELETE", undefined],
  ]);
});

test("saving again recreates an itinerary that was deleted, and keeps other failures", async () => {
  const input = route.itineraryInput(restView.title, restView.areaName, chosen);
  const methods = [];
  const failing = status => createItineraryApi({ request: async (_, { method }) => {
    methods.push(method);
    if (method === "PUT") throw new ApiError("FAILED", status);
    return restView;
  } });
  assert.equal((await failing(404).saveAgain(input, id)).id, id);
  assert.deepEqual(methods.splice(0), ["PUT", "POST"]);
  await assert.rejects(failing(503).saveAgain(input, id), error => error.status === 503);
  assert.deepEqual(methods, ["PUT"]);
});

test("REST rejects invalid views and save failures map to retryable localized copy", async () => {
  for (const bad of [
    { ...restView, createdAt: "invalid" },
    { ...restView, stops: [restView.stops[0], restView.stops[0]] },
    { ...restView, stops: restView.stops.map(stop => ({ ...stop, available: "false" })) },
  ]) {
    const client = createItineraryApi({ request: async () => bad });
    await assert.rejects(client.get(id), error => error.status === 502);
  }
  const statuses = { 0: "network", 400: "placeGone", 404: "placeGone", 409: "limit", 503: "unavailable" };
  for (const [status, suffix] of Object.entries(statuses)) {
    const key = itineraryError(new ApiError("raw server text", Number(status)), "save");
    assert.equal(key, `itinerary.${suffix}`);
    for (const locale of ["vi", "en"]) {
      assert.notEqual(translate(locale, key), key);
      assert.doesNotMatch(translate(locale, key), /raw server text|please|!/i);
    }
  }
  assert.equal(itineraryError(new ApiError("raw", 404), "load"), "itinerary.notFound");
  const statusView = { ...restView, stops: restView.stops.map((stop, index) => ({ ...stop, available: index ? null : false })) };
  assert.ok(route.isSavedItinerary(statusView));
  assert.equal(route.savedStops(statusView)[0].venue.available, false);
});

function loadComponent(path, imports) {
  const source = readFileSync(new URL(`../src/components/${path}`, import.meta.url), "utf8");
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  });
  const exports = {};
  runInNewContext(outputText, { exports, require: name => imports[name] ?? jsxRuntime });
  return exports;
}

test("save action blocks concurrent POST attempts and unlocks after failure", async () => {
  const notices = [];
  const { useItineraryAction } = loadComponent("itineraries/use-itinerary-action.ts", {
    react: { useRef: value => ({ current: value }), useState: () => [null, value => notices.push(value)] },
    "@/lib/itinerary-api": { itineraryError },
  });
  const { run } = useItineraryAction();
  let calls = 0;
  let reject;
  const first = run("save", () => {
    calls++;
    return new Promise((resolve, rejectPromise) => { reject = rejectPromise; });
  });
  await run("save", () => { calls++; });
  assert.equal(calls, 1);
  reject(new ApiError("raw server text", 503));
  await first;
  assert.ok(notices.includes("itinerary.unavailable"));
  await run("save", async () => { calls++; });
  assert.equal(calls, 2);
  assert.ok(notices.includes("itinerary.saved"));
});

test("review renders bilingual route actions and an unavailable stop has no links", async () => {
  const { ItineraryReview } = loadComponent("itineraries/itinerary-review.tsx", {
    "next/link": props => createElement("a", props),
    "@/lib/itinerary": route,
    "@/lib/place-contract": await import("../src/lib/place-contract.ts"),
    "@/lib/place-filter-contract": await import("../src/lib/place-filter-contract.ts"),
    "./itinerary.module.css": {},
  });
  const markup = (locale, stops) => renderToStaticMarkup(createElement(ItineraryReview, {
    stops, locale, numbers: new Intl.NumberFormat(locale), t: (key, values) => translate(locale, key, values),
  }));
  assert.match(markup("vi", chosen), /Mở cả tuyến trên Google Maps/);
  assert.match(markup("en", chosen), /Open the full route in Google Maps/);
  assert.match(markup("vi", chosen), /target="_blank" rel="noopener noreferrer"/);
  const closed = markup("vi", [{ ...chosen[0], venue: { ...chosen[0].venue, available: false } }]);
  assert.match(closed, /Địa điểm không còn hoạt động/);
  assert.doesNotMatch(closed, /<a\b/);
  const unknown = markup("en", [{ ...chosen[0], venue: { ...chosen[0].venue, available: null } }]);
  assert.match(unknown, /Current venue details could not be loaded/);
});

test("assistant card chooses, reviews, saves and reuses its restored itinerary ID", async () => {
  const requests = [];
  const { ItineraryCard } = loadComponent("assistant/itinerary-card.tsx", {
    react: { useEffect: () => {}, useId: () => "card", useRef: current => ({ current }) },
    "next/link": props => createElement("a", props),
    "@/lib/itinerary": route,
    "@/lib/itinerary-api": { itineraryApi: {
      save: async body => { requests.push({ body }); return restView; },
      saveAgain: async (body, id) => { requests.push({ body, id }); return restView; },
    } },
    "@/components/itineraries/itinerary-review": { ItineraryReview: () => null },
    "@/components/itineraries/use-itinerary-action": {
      useItineraryAction: () => ({ busy: false, setNotice: () => {}, run: async (_, action) => action() }),
    },
    "@/components/itineraries/itinerary.module.css": {},
    "./itinerary-adjust": { ItineraryAdjust: () => null },
  });
  const tools = { t: (key, values) => translate("vi", key, values), locale: "vi", numbers: new Intl.NumberFormat("vi") };
  let draft;
  const props = { ...tools, itinerary: plan, onDraft: next => { draft = next; } };
  const view = () => ItineraryCard({ ...props, draft });
  const text = (node, value) => {
    if (Array.isArray(node)) return node.map(child => text(child, value)).find(Boolean);
    if (!node?.props) return;
    if (node.type === "button" && node.props.children === value) return node;
    return text(node.props.children, value);
  };
  const click = value => text(view(), value).props.onClick();
  assert.equal(ItineraryCard({ ...props, itinerary: { ...plan, options: [] } }), null);
  click("Chọn phương án này");
  assert.equal(draft.step, "adjust");
  click("Xem lại lịch trình");
  assert.equal(draft.step, "review");
  click("Chốt và lưu");
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(draft.savedId, id);
  assert.match(renderToStaticMarkup(view()), new RegExp(`href="/itineraries/${id}"`));
  draft = route.parseCardDraft(JSON.parse(JSON.stringify(draft)), plan);
  click("Sửa");
  click("Xem lại lịch trình");
  click("Chốt và lưu");
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(requests.length, 2);
  assert.equal(requests[0].id, undefined);
  assert.equal(requests[1].id, id);
  assert.deepEqual(requests[1].body.stops.map(stop => stop.placeId), ["a", "b", "c", "d"]);
});

test("the app shell knows the itinerary pages, so guests reach sign-in instead of a 404", () => {
  const shell = readFileSync(new URL("../src/components/app-shell.tsx", import.meta.url), "utf8");
  const known = shell.match(/KNOWN_APP_SECTIONS = new Set\(\[([\s\S]*?)\]\)/)[1];
  assert.match(known, /"itineraries"/);
  assert.match(shell, /section !== "itineraries" && \(/);
});
