import assert from "node:assert/strict";
import test from "node:test";
import { rankedPlaces } from "../src/components/discovery/ranked-places.ts";

const items = ["a", "b", "c", "d"].map(placeId => ({ placeId, shortReason: placeId }));
const result = { items, surprise: { placeId: "s" } };

test("hiding a place preserves feedback positions and undo restores the original order", () => {
  const hidden = new Set(["a"]);
  assert.deepEqual(rankedPlaces(result, false, hidden, 0).map(row => row.position), [2, 3, 4]);
  hidden.clear();
  assert.deepEqual(rankedPlaces(result, false, hidden, 0).map(row => row.position), [1, 2, 3]);
});

test("a surprise uses its dedicated feedback slot, then draws from remaining ranked places", () => {
  assert.equal(rankedPlaces(result, true, new Set(), .99)[0].position, 5);
  assert.equal(rankedPlaces(result, true, new Set(["s", "b"]), .99)[0].position, 4);
  assert.deepEqual(rankedPlaces({ items: [], surprise: null }, true, new Set(), .5), []);
});

test("nearby orders by known distances without changing the position used for feedback", () => {
  const items = [1250, null, 400, 850].map((distanceMeters, i) => ({ placeId: String(i), distanceMeters }));
  const rows = rankedPlaces({ items }, false, new Set(), 0, true);
  assert.deepEqual(rows.map(row => row.position), [3, 4, 1]);
  assert.deepEqual(rows.map(row => row.meters), [400, 850, 1250]);
});
