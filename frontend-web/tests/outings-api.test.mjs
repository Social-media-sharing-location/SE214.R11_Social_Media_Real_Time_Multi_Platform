import assert from "node:assert/strict";
import test from "node:test";
import { ApiError } from "../src/lib/api-client.ts";
import { createOutingsApi } from "../src/lib/outings-api.ts";
import { googleMapHref, isOuting, outingHref, outingPlaceHref } from "../src/lib/outings-contract.ts";

const criteria = {
  purpose: "study",
  area: "Thủ Đức",
  scheduledAt: "2027-01-01T13:00:00Z",
  budgetPerPerson: null,
  expectedSize: 30,
  requireCapacity: true,
  requireWheelchair: false,
};
const candidate = {
  placeId: "place-1",
  name: "Giàn Giấy",
  categoryName: "Quán cà phê",
  fitPercent: 84,
  coverageCount: 12,
  participantCount: 18,
  reasons: ["Có không gian học tập"],
  tradeoffs: [],
  placeUrl: "/places/place-1",
  mapUrl: "https://www.google.com/maps/search/?api=1&query=10.84,106.8",
  approvalCount: 6,
};
const outing = {
  id: "group/session",
  creatorId: "owner",
  criteria,
  createdAt: "2026-12-10T00:00:00Z",
  memberStatus: "joined",
  useTasteProfile: false,
  preferences: ["quiet-space"],
  invitedCount: 29,
  joinedCount: 18,
  consentedCount: 12,
  shortage: null,
  round: {
    number: 2, status: "open", rule: "majority", minResponses: 8,
    deadline: "2026-12-31T00:00:00Z", participantCount: 18, responseCount: 8,
    canVote: true, canFinalize: true, canExtendDeadline: false, finalistCount: 2, needsNewRound: false,
    options: [candidate], ballot: null, result: null,
  },
};

test("routes the authenticated invitation, consent, majority ballot and finalize contract", async () => {
  const calls = [];
  const client = createOutingsApi({
    request: async (path, options) => {
      calls.push([path, options.method ?? "GET", options.body]);
      return calls.length === 1 ? [outing] : outing;
    },
  });
  const root = "/api/recommendations/outings";
  const group = root + "/group%2Fsession";
  const vote = group + "/rounds/2";
  const invites = Array.from({ length: 29 }, (_, index) => `friend-${index + 1}`);
  const membership = { status: "joined", useTasteProfile: false, preferences: ["quiet-space"] };
  const round = { criteria, rule: "majority", minResponses: 8, deadline: outing.round.deadline };
  const ballot = { optionIds: [], anyOption: true };
  const deadline = "2026-12-31T12:00:00Z";
  assert.deepEqual(await client.list(), [outing]);
  assert.equal(await client.create(invites, criteria), outing);
  await client.get(outing.id);
  await client.membership(outing.id, membership);
  await client.openRound(outing.id, round);
  await client.saveBallot(outing.id, 2, ballot);
  await client.finalize(outing.id, 2);
  await client.extendDeadline(outing.id, 2, deadline);
  assert.deepEqual(calls, [
    [root, "GET", undefined],
    [root, "POST", { inviteeIds: invites, criteria }],
    [group, "GET", undefined],
    [group + "/membership", "POST", membership],
    [group + "/rounds", "POST", round],
    [vote + "/ballot", "PUT", ballot],
    [vote + "/finalize", "POST", {}],
    [vote + "/deadline", "PATCH", { deadline }],
  ]);
});

test("invalid group coverage or malformed payload never reaches the voting UI", async () => {
  assert.ok(isOuting(outing));
  assert.ok(isOuting({ ...outing, round: null, shortage: "Hãy mở rộng khu vực." }));
  assert.equal(isOuting({ ...outing, round: { ...outing.round, responseCount: 20 } }), false);
  assert.equal(isOuting({ ...outing, round: { ...outing.round, options: [{ ...candidate, coverageCount: 19 }] } }), false);
  const client = createOutingsApi({ request: async () => ({ id: "partial" }) });
  await assert.rejects(client.get("group"), error => error instanceof ApiError && error.status === 502);
});

test("renders only encoded internal routes and HTTPS map links", () => {
  assert.equal(outingHref("a/b?x"), "/outings/a%2Fb%3Fx");
  assert.equal(outingPlaceHref("//evil.example"), "/places/%2F%2Fevil.example");
  assert.equal(googleMapHref(candidate.mapUrl), candidate.mapUrl);
  assert.equal(googleMapHref("https://www.google.com/non-map"), null);
  assert.equal(googleMapHref("https://www.google.com.attacker.invalid/maps/"), null);
  assert.equal(googleMapHref("javascript:alert(1)"), null);
});

test("C-16: validates participants/cancelled fields and routes cancel & addInvitees endpoints", async () => {
  const withRsvp = {
    ...outing,
    participants: [
      { userId: "owner", status: "joined" },
      { userId: "friend-1", status: "invited" },
      { userId: "friend-2", status: "declined" },
    ],
    cancelled: false,
    cancelledAt: null,
  };
  assert.equal(isOuting(withRsvp), true);
  assert.equal(
    isOuting({ ...withRsvp, cancelled: true, cancelledAt: "2026-12-18T02:00:00Z" }),
    true,
  );
  assert.equal(
    isOuting({ ...withRsvp, participants: [{ userId: "owner", status: "bogus" }] }),
    false,
  );

  const calls = [];
  const client = createOutingsApi({
    request: async (path, options) => {
      calls.push([path, options.method ?? "GET", options.body]);
      return { ...withRsvp, cancelled: path.endsWith("/cancel") };
    },
  });
  const cancelledOuting = await client.cancel("group/session");
  assert.equal(cancelledOuting.cancelled, true);
  await client.addInvitees("group/session", ["friend-3", "friend-4"]);
  assert.deepEqual(calls, [
    ["/api/recommendations/outings/group%2Fsession/cancel", "POST", {}],
    ["/api/recommendations/outings/group%2Fsession/invitees", "POST", { inviteeIds: ["friend-3", "friend-4"] }],
  ]);
});
