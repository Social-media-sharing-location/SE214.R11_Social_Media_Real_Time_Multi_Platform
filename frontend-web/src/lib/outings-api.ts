import { api, ApiError, type RequestOptions } from "./api-client.ts";
import { isOuting, type Ballot, type MembershipStatus, type Outing, type OutingCriteria, type RoundInput } from "./outings-contract.ts";

type RequestClient = { request<T>(path: string, options?: RequestOptions): Promise<T> };
type MembershipInput = { status: Exclude<MembershipStatus, "invited">; useTasteProfile?: boolean; preferences?: string[] };

const base = "/api/recommendations/outings";
const outingPath = (id: string) => `${base}/${encodeURIComponent(id)}`;
const roundPath = (id: string, round: number) => `${outingPath(id)}/rounds/${round}`;
const invalidResponse = () => new ApiError("Máy chủ trả dữ liệu cuộc hẹn không hợp lệ.", 502);

export function createOutingsApi(client: RequestClient) {
  async function readOuting(path: string, options?: RequestOptions): Promise<Outing> {
    const value = await client.request<unknown>(path, options);
    if (!isOuting(value)) throw invalidResponse();
    return value;
  }

  return {
    async list(signal?: AbortSignal): Promise<Outing[]> {
      const value = await client.request<unknown>(base, { signal });
      if (!Array.isArray(value) || !value.every(isOuting)) throw invalidResponse();
      return value;
    },
    get(id: string, signal?: AbortSignal) {
      return readOuting(outingPath(id), { signal });
    },
    create(inviteeIds: string[], criteria: OutingCriteria) {
      return readOuting(base, { method: "POST", body: { inviteeIds, criteria } });
    },
    membership(id: string, input: MembershipInput) {
      return readOuting(`${outingPath(id)}/membership`, { method: "POST", body: input });
    },
    openRound(id: string, input: RoundInput) {
      return readOuting(`${outingPath(id)}/rounds`, { method: "POST", body: input });
    },
    saveBallot(id: string, round: number, ballot: Ballot) {
      return readOuting(`${roundPath(id, round)}/ballot`, { method: "PUT", body: ballot });
    },
    finalize(id: string, round: number) {
      return readOuting(`${roundPath(id, round)}/finalize`, { method: "POST", body: {} });
    },
    extendDeadline(id: string, round: number, deadline: string) {
      return readOuting(`${roundPath(id, round)}/deadline`, { method: "PATCH", body: { deadline } });
    },
    cancel(id: string) {
      return readOuting(`${outingPath(id)}/cancel`, { method: "POST", body: {} });
    },
    addInvitees(id: string, inviteeIds: string[]) {
      return readOuting(`${outingPath(id)}/invitees`, { method: "POST", body: { inviteeIds } });
    },
  };
}

export const outingsApi = createOutingsApi(api);
