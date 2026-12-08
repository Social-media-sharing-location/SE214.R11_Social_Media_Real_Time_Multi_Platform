import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

import { createRecommendationApi } from "../src/lib/recommendation-api.ts";
import { parseRecommendations } from "../src/lib/recommendation-contract.ts";

const result = {
  items: [{
    placeId: "cafe a", name: "Cà phê A", categoryId: "cafe", categoryName: "Cà phê",
    score: 0.62, reasons: ["2 bài đánh giá tích cực về yên tĩnh"], distanceMeters: null,
    rating: 4.6, reviewCount: 40, shortReason: "2 đánh giá tốt", evidenceQuote: "Rất yên tĩnh", tier: "strong",
    quote: "Ở đây rất yên tĩnh.", friendPraise: { names: ["Minh"], count: 1 },
    aspectChips: [{ key: "quiet-space", label: "Yên tĩnh", icon: "quiet" }],
    reviewPreview: [{ authorName: "Minh", rating: 5, text: "😊 Yên tĩnh", highlights: [
      { start: 2, end: 10, sentiment: "positive" },
    ] }],
  }],
  surprise: null,
  coldStart: false,
  profileConfidence: 0.4,
  modelVersion: "se214-81-v1",
};

test("validates recommendation evidence, null coordinates and official display ratings", () => {
  assert.deepEqual(parseRecommendations(result), result);
  assert.equal(parseRecommendations({ ...result, items: [{ ...result.items[0], distanceMeters: -1 }] }), null);
  assert.equal(parseRecommendations({ ...result, items: [{ ...result.items[0], rating: 6 }] }), null);
  assert.equal(parseRecommendations({ ...result, items: [{ ...result.items[0], reasons: [5] }] }), null);
  assert.equal(parseRecommendations({ ...result, items: [{ ...result.items[0], tier: "99%" }] }), null);
  const preview = result.items[0].reviewPreview[0];
  assert.equal(parseRecommendations({ ...result, items: [{ ...result.items[0], reviewPreview: [{ ...preview,
    highlights: [{ start: 2, end: 11, sentiment: "positive" }],
  }] }] }), null);
  assert.equal(parseRecommendations({ ...result, profileConfidence: 40 }), null);
});

test("coordinates are scoped to explicit location fetches; feedback only carries place, position and version", async () => {
  const calls = [];
  const client = createRecommendationApi({
    async request(path, options) {
      calls.push({ path, options });
      if (path === "/api/recommendations/saved") return [result.items[0]];
      if (path === "/api/recommendations" || path.startsWith("/api/recommendations?")) return result;
    },
  });
  assert.deepEqual(await client.getRecommendations(), result);
  assert.deepEqual(await client.getRecommendations({ origin: { latitude: 0, longitude: 106 }, intent: "study" }), result);
  await client.dismissRecommendation("cafe a", 1, result.modelVersion);
  await client.logRecommendationEvents(result.modelVersion, [
    { placeId: "cafe a", type: "impression", position: 1 },
    { placeId: "cafe a", type: "click", position: 1 },
  ]);
  await client.undoRecommendationDismissal("cafe a");
  await client.setSavedPlace("cafe a", true);
  await client.setSavedPlace("cafe a", false);
  assert.equal((await client.getSavedPlaces())[0].name, "Cà phê A");

  assert.equal(calls[0].path, "/api/recommendations");
  assert.equal(calls[0].options.headers, undefined);
  assert.equal(calls[1].path, "/api/recommendations?intent=study");
  assert.deepEqual(calls[1].options.headers, { "X-Recommendation-Origin": "0,106" });
  assert.equal(calls[2].path, "/api/recommendations/cafe%20a/dismiss");
  assert.deepEqual(calls[2].options.body, { position: 1, modelVersion: result.modelVersion });
  assert.equal(calls[3].path, "/api/recommendations/events");
  assert.equal(calls[3].options.keepalive, true);
  assert.deepEqual(Object.keys(calls[3].options.body), ["modelVersion", "events"]);
  assert.deepEqual(calls.slice(4).map(({ path, options }) => [path, options.method]), [
    ["/api/recommendations/cafe%20a/dismiss", "DELETE"],
    ["/api/recommendations/saved/cafe%20a", "PUT"],
    ["/api/recommendations/saved/cafe%20a", "DELETE"],
    ["/api/recommendations/saved", undefined],
  ]);
});

test("one navigation item opens the merged screen and legacy taste URLs redirect", () => {
  const page = readFileSync(new URL("../src/app/for-you/page.tsx", import.meta.url), "utf8");
  const component = readFileSync(new URL("../src/components/for-you-recommendations.tsx", import.meta.url), "utf8");
  const drawer = readFileSync(new URL("../src/components/for-you/taste-drawer.tsx", import.meta.url), "utf8");
  const shell = readFileSync(new URL("../src/components/app-shell.tsx", import.meta.url), "utf8");
  const legacy = readFileSync(new URL("../src/app/taste/page.tsx", import.meta.url), "utf8");
  assert.match(page, /<ForYouRecommendations \/>/);
  assert.equal([...shell.matchAll(/\["for-you", "nav\.forYou"/g)].length, 1);
  assert.doesNotMatch(shell, /\["taste",/);
  assert.match(legacy, /redirect\("\/for-you"\)/);
  assert.match(component, /<TasteDrawer/);
  assert.match(drawer, /<details[\s\S]*opened &&[\s\S]*<TasteProfile/);
});
