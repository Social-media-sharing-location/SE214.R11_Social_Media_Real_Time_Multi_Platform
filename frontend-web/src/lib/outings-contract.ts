export type OutingCriteria = {
  purpose: string;
  area: string;
  scheduledAt: string;
  budgetPerPerson: number | null;
  expectedSize: number;
  requireCapacity: boolean;
  requireWheelchair: boolean;
};

export type MembershipStatus = "invited" | "joined" | "declined" | "withdrawn";
export type VotingRule = "consensus" | "majority";
export type RoundStatus = "open" | "needs_new_round" | "finalized";
export type Ballot = { optionIds: string[]; anyOption: boolean };
export type RoundInput = { criteria?: OutingCriteria; rule: VotingRule; minResponses?: number; deadline?: string };

export type OutingOption = {
  placeId: string;
  name: string;
  categoryName: string;
  fitPercent: number;
  coverageCount: number;
  participantCount: number;
  reasons: string[];
  tradeoffs: string[];
  placeUrl: string;
  mapUrl: string | null;
  approvalCount: number;
};

export type OutingRound = {
  number: number;
  status: RoundStatus;
  rule: VotingRule;
  minResponses: number | null;
  deadline: string | null;
  participantCount: number;
  responseCount: number;
  canVote: boolean;
  canFinalize: boolean;
  canExtendDeadline: boolean;
  finalistCount: number;
  needsNewRound: boolean;
  options: OutingOption[];
  ballot: Ballot | null;
  result: OutingOption | null;
};

export type OutingParticipant = {
  userId: string;
  status: MembershipStatus;
};

export type Outing = {
  id: string;
  creatorId: string;
  criteria: OutingCriteria;
  createdAt: string;
  memberStatus: MembershipStatus;
  useTasteProfile: boolean;
  preferences: string[];
  invitedCount: number;
  joinedCount: number;
  consentedCount: number;
  participants?: OutingParticipant[];
  cancelled?: boolean;
  cancelledAt?: string | null;
  round: OutingRound | null;
  shortage: string | null;
};

export const outingHref = (id: string) => `/outings/${encodeURIComponent(id)}`;
export const outingPlaceHref = (id: string) => `/places/${encodeURIComponent(id)}`;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isCount(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function isTextList(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(item => typeof item === "string");
}

function isDate(value: unknown): value is string {
  return typeof value === "string" && Number.isFinite(Date.parse(value));
}

function isCriteria(value: unknown): value is OutingCriteria {
  return isRecord(value) && typeof value.purpose === "string" && typeof value.area === "string" &&
    isDate(value.scheduledAt) && (value.budgetPerPerson == null || isCount(value.budgetPerPerson)) &&
    isCount(value.expectedSize) && value.expectedSize >= 2 &&
    typeof value.requireCapacity === "boolean" && typeof value.requireWheelchair === "boolean";
}

function isOption(value: unknown): value is OutingOption {
  return isRecord(value) && typeof value.placeId === "string" && !!value.placeId &&
    typeof value.name === "string" && typeof value.categoryName === "string" &&
    typeof value.fitPercent === "number" && value.fitPercent >= 0 && value.fitPercent <= 100 &&
    isCount(value.coverageCount) && isCount(value.participantCount) && value.coverageCount <= value.participantCount &&
    isTextList(value.reasons) && isTextList(value.tradeoffs) && typeof value.placeUrl === "string" &&
    (value.mapUrl == null || typeof value.mapUrl === "string") && isCount(value.approvalCount);
}

function isRound(value: unknown): value is OutingRound {
  return isRecord(value) && isCount(value.number) && value.number > 0 &&
    (value.status === "open" || value.status === "needs_new_round" || value.status === "finalized") &&
    (value.rule === "consensus" || value.rule === "majority") &&
    (value.minResponses == null || isCount(value.minResponses)) &&
    (value.deadline == null || isDate(value.deadline)) &&
    isCount(value.participantCount) && isCount(value.responseCount) && value.responseCount <= value.participantCount &&
    typeof value.canVote === "boolean" && typeof value.canFinalize === "boolean" &&
    typeof value.canExtendDeadline === "boolean" && isCount(value.finalistCount) && typeof value.needsNewRound === "boolean" &&
    Array.isArray(value.options) && value.options.every(isOption) &&
    (value.ballot == null || (isRecord(value.ballot) && isTextList(value.ballot.optionIds) && typeof value.ballot.anyOption === "boolean")) &&
    (value.result == null || isOption(value.result));
}

function isMemberStatus(value: unknown): value is MembershipStatus {
  return value === "invited" || value === "joined" || value === "declined" || value === "withdrawn";
}

function isParticipant(value: unknown): value is OutingParticipant {
  return isRecord(value) && typeof value.userId === "string" && !!value.userId && isMemberStatus(value.status);
}

export function isOuting(value: unknown): value is Outing {
  return isRecord(value) && typeof value.id === "string" && !!value.id && typeof value.creatorId === "string" &&
    isCriteria(value.criteria) && isDate(value.createdAt) &&
    isMemberStatus(value.memberStatus) &&
    typeof value.useTasteProfile === "boolean" && isTextList(value.preferences) &&
    isCount(value.invitedCount) && isCount(value.joinedCount) && isCount(value.consentedCount) &&
    (value.participants === undefined || (Array.isArray(value.participants) && value.participants.every(isParticipant))) &&
    (value.cancelled === undefined || typeof value.cancelled === "boolean") &&
    (value.cancelledAt === undefined || value.cancelledAt === null || isDate(value.cancelledAt)) &&
    (value.round == null || isRound(value.round)) && (value.shortage == null || typeof value.shortage === "string");
}

export function localDateTime(value: string): string {
  const date = new Date(value);
  const shifted = new Date(date.getTime() - date.getTimezoneOffset() * 60_000);
  return shifted.toISOString().slice(0, 16);
}

export function googleMapHref(value: string | null): string | null {
  if (!value) return null;
  try {
    const url = new URL(value);
    return url.protocol === "https:" &&
      (url.hostname === "maps.google.com" ||
        (url.hostname === "www.google.com" && /^\/maps(?:\/|$)/.test(url.pathname)))
      ? url.href : null;
  } catch {
    return null;
  }
}
