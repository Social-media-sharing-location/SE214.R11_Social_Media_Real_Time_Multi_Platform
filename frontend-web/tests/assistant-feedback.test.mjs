import assert from "node:assert/strict";
import test from "node:test";
import { parseChatbotStream } from "../src/lib/chatbot-api.ts";

const ranking = { requestId: "5adc4445-0d66-4ba9-a870-66d8c45d98b0", modelVersion: "default", position: 3 };

async function read(feedback) {
  const places = ["a", "b"].map(placeId => ({
    placeId, name: "Cafe", link: "/places/" + placeId, rating: 4, reviewCount: 10,
    categoryId: "cafe", address: null, area: null, priceLevel: null, attributes: [], aspects: [],
  }));
  const data = JSON.stringify({ places, feedback });
  const stream = new Response("event: places\ndata: " + data + "\n\n").body;
  for await (const event of parseChatbotStream(stream)) return event.places;
  assert.fail("Missing place event");
}

test("rank metadata is bound by place id, not the visible slot", async () => {
  const [first, second] = await read({ b: { ...ranking, ignored: true } });
  assert.equal(first.feedback, undefined);
  assert.deepEqual(second.feedback, ranking);
});

test("malformed ranking context never prevents a place being shown", async () => {
  const places = await read({ a: { ...ranking, position: 0 }, b: { ...ranking, requestId: "bad" } });
  assert.deepEqual(places.map(row => row.feedback), [undefined, undefined]);
});
