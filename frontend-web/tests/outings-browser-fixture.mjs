import { createFixture } from "./backend-fixture.mjs";

const fixture = createFixture({ port: Number(process.env.FIXTURE_PORT ?? 3499) });
const [regularRoute] = fixture.server.listeners("request");
const prefix = "/api/recommendations/outings";
const groupId = "59b63bd9-857a-4d5d-93a6-13c45312b716";
const members = new Map();
const ballots = new Map();
let criteria;
let round;
let result;

const options = [
  {
    placeId: "place-1", name: "Giàn Giấy", categoryName: "Quán cà phê", fitPercent: 84,
    coverageCount: 1, participantCount: 2, reasons: ["Không gian phù hợp để học nhóm"],
    tradeoffs: ["Cần xác nhận sức chứa với quán"], placeUrl: "/places/place-1",
    mapUrl: "https://www.google.com/maps/search/?api=1&query=10.84,106.8",
  },
  {
    placeId: "place-2", name: "Sân Hiên", categoryName: "Quán cà phê", fitPercent: 79,
    coverageCount: 1, participantCount: 2, reasons: ["Có đồ uống trong ngân sách"],
    tradeoffs: [], placeUrl: "/places/place-2", mapUrl: "https://www.google.com/maps/search/?api=1&query=10.85,106.8",
  },
];

function view(actor) {
  const joined = [...members.values()].filter(member => member.status === "joined");
  const member = members.get(actor);
  const votes = options.map(option => ({
    ...option,
    approvalCount: [...ballots.values()].filter(ballot => ballot.anyOption || ballot.optionIds.includes(option.placeId)).length,
  }));
  const finalistCount = votes.filter(option => option.approvalCount === 2).length;
  return {
    id: groupId, creatorId: "user-1", criteria, createdAt: "2026-11-01T00:00:00Z",
    memberStatus: member.status, useTasteProfile: member.useTasteProfile, preferences: member.preferences,
    invitedCount: members.size - 1, joinedCount: joined.length,
    consentedCount: joined.filter(member => member.useTasteProfile).length,
    shortage: null,
    round: round && member.status === "joined" ? {
      number: 1, status: result ? "finalized" : "open", rule: round.rule, minResponses: round.minResponses ?? null,
      deadline: round.deadline ?? null, participantCount: 2, responseCount: ballots.size,
      canVote: !result, canFinalize: !result && finalistCount > 0, canExtendDeadline: false,
      needsNewRound: false, finalistCount, options: votes, ballot: ballots.get(actor) ?? null,
      result: votes.find(option => option.placeId === result) ?? null,
    } : null,
  };
}

fixture.server.removeListener("request", regularRoute);
fixture.server.on("request", async (request, response) => {
  if (!request.url.startsWith(prefix)) return regularRoute(request, response);
  const path = new URL(request.url, "http://localhost").pathname.slice(prefix.length);
  const actor = request.headers.authorization?.replace("Bearer access-", "");
  const reply = (status, payload) => {
    response.writeHead(status, { "Content-Type": "application/json" });
    response.end(JSON.stringify(payload));
  };
  const success = (data, status = 200) => reply(status, { success: true, data });
  if (!["user-1", "user-2"].includes(actor)) return reply(401, { success: false, message: "Yêu cầu đăng nhập." });
  let input = "";
  for await (const chunk of request) input += chunk;
  const body = input ? JSON.parse(input) : null;
  if (!path && request.method === "GET") return success(members.has(actor) ? [view(actor)] : []);
  if (!path && request.method === "POST" && actor === "user-1") {
    criteria = body.criteria;
    members.set(actor, { status: "joined", useTasteProfile: false, preferences: [] });
    for (const invitee of body.inviteeIds) members.set(invitee, { status: "invited", useTasteProfile: false, preferences: [] });
    return success(view(actor), 201);
  }
  if (!path.startsWith(`/${groupId}`) || !members.has(actor)) return reply(404, { success: false, message: "Không tìm thấy nhóm." });
  const segment = path.slice(groupId.length + 1);
  if (!segment && request.method === "GET") return success(view(actor));
  if (segment === "/membership") members.set(actor, { ...members.get(actor), ...body });
  else if (segment === "/rounds" && members.get("user-2")?.status === "joined" && actor === "user-1") round = body;
  else if (segment === "/rounds/1/ballot" && round) ballots.set(actor, body);
  else if (segment === "/rounds/1/finalize" && view(actor).round?.canFinalize) result = "place-1";
  else return reply(409, { success: false, message: "Chưa thể chuyển sang bước này." });
  return success(view(actor));
});

await fixture.listen();
console.log("Outing browser fixture ready");
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => fixture.close().then(() => process.exit(0)));
