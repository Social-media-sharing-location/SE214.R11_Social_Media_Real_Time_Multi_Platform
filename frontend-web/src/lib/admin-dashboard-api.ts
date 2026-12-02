import { api, ApiError, type RequestOptions } from "./api-client.ts";
import {
  ADMIN_AUDIT_MAX_PAGE_SIZE,
  parseAccountStatusResponse,
  parseAdminAuditLogPage,
  parseModerationReport,
  parseModerationReportPage,
  validateAccountReason,
  type AccountStatusResponseDto,
  type AdminAuditLogPage,
  type ModerationAction,
  type ModerationReportDto,
  type ModerationReportPage,
  type ReportStatus,
  type ReportTargetType,
} from "./admin-dashboard-contract.ts";

export type AdminRequestClient = {
  request<T>(path: string, options?: RequestOptions): Promise<T>;
};

export type AdminQueueCountState = {
  ok: boolean;
  count: number | null;
  truncated?: boolean;
  error?: unknown;
};

export type AdminQueueOverview = {
  pendingProposals: AdminQueueCountState;
  pendingVerifications: AdminQueueCountState;
};

function requireParsed<T>(parsed: T | null, label: string): T {
  if (parsed === null) {
    throw new ApiError(`Invalid ${label} response from server.`, 502);
  }
  return parsed;
}

function buildQuery(params: Record<string, string | number | undefined>): string {
  const qs = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && String(value).trim().length > 0) {
      qs.set(key, String(value).trim());
    }
  }
  const encoded = qs.toString();
  return encoded ? `?${encoded}` : "";
}

function parsePendingCount(raw: unknown, requestedSize: number): { count: number; truncated?: boolean } | null {
  if (Array.isArray(raw)) {
    return {
      count: raw.length,
      ...(raw.length >= requestedSize ? { truncated: true } : {}),
    };
  }
  if (
    typeof raw === "object" &&
    raw !== null &&
    !Array.isArray(raw) &&
    typeof (raw as Record<string, unknown>).totalElements === "number" &&
    Number.isSafeInteger((raw as Record<string, unknown>).totalElements) &&
    (raw as Record<string, unknown>).totalElements as number >= 0
  ) {
    return { count: (raw as Record<string, unknown>).totalElements as number };
  }
  return null;
}

export function createAdminDashboardApi(client: AdminRequestClient) {
  async function listModerationReports(
    params: {
      status?: ReportStatus;
      targetType?: ReportTargetType;
      page?: number;
      size?: number;
    } = {},
  ): Promise<ModerationReportPage> {
    const query = buildQuery({
      status: params.status,
      targetType: params.targetType,
      page: params.page ?? 0,
      size: params.size ?? 20,
    });
    const raw = await client.request<unknown>(`/api/moderation/reports${query}`);
    return requireParsed(parseModerationReportPage(raw), "ModerationReportPage");
  }

  async function getModerationReport(id: string): Promise<ModerationReportDto> {
    const cleanId = id.trim();
    if (!cleanId) throw new ApiError("Report ID is required.", 400);
    const raw = await client.request<unknown>(
      `/api/moderation/reports/${encodeURIComponent(cleanId)}`,
    );
    return requireParsed(parseModerationReport(raw), "ModerationReport");
  }

  async function resolveModerationReport(
    id: string,
    input: { action: ModerationAction; note?: string },
  ): Promise<ModerationReportDto> {
    const cleanId = id.trim();
    if (!cleanId) throw new ApiError("Report ID is required.", 400);
    const body: { action: ModerationAction; note?: string } = { action: input.action };
    if (input.note?.trim()) {
      body.note = input.note.trim();
    }
    const raw = await client.request<unknown>(
      `/api/moderation/reports/${encodeURIComponent(cleanId)}/resolve`,
      { method: "PUT", body },
    );
    return requireParsed(parseModerationReport(raw), "ModerationReport");
  }

  async function listAdminAuditLogs(
    params: {
      actorId?: string;
      targetType?: string;
      targetId?: string;
      action?: string;
      page?: number;
      size?: number;
    } = {},
  ): Promise<AdminAuditLogPage> {
    const requestedSize = params.size ?? 20;
    const boundedSize = Math.max(1, Math.min(Math.trunc(requestedSize), ADMIN_AUDIT_MAX_PAGE_SIZE));
    const boundedPage = Math.max(0, Math.trunc(params.page ?? 0));
    const query = buildQuery({
      actorId: params.actorId,
      targetType: params.targetType,
      targetId: params.targetId,
      action: params.action,
      page: boundedPage,
      size: boundedSize,
    });
    const raw = await client.request<unknown>(`/api/moderation/audit-logs${query}`);
    return requireParsed(parseAdminAuditLogPage(raw), "AdminAuditLogPage");
  }

  async function changeAccountStatus(
    accountId: string,
    operation: "ban" | "unban",
    reason: string,
  ): Promise<AccountStatusResponseDto> {
    const cleanId = accountId.trim();
    if (!cleanId) throw new ApiError("Account ID is required.", 400);
    const reasonError = validateAccountReason(reason, "en");
    if (reasonError) throw new ApiError(reasonError, 400);
    const raw = await client.request<unknown>(
      `/api/auth/admin/accounts/${encodeURIComponent(cleanId)}/${operation}`,
      { method: "PUT", body: { reason: reason.trim() } },
    );
    return requireParsed(parseAccountStatusResponse(raw), "AccountStatusResponse");
  }

  async function banAccount(accountId: string, reason: string): Promise<AccountStatusResponseDto> {
    return changeAccountStatus(accountId, "ban", reason);
  }

  async function unbanAccount(accountId: string, reason: string): Promise<AccountStatusResponseDto> {
    return changeAccountStatus(accountId, "unban", reason);
  }

  async function fetchAdminQueueOverview(): Promise<AdminQueueOverview> {
    const proposalSize = 100;
    const [proposalsResult, verificationsResult] = await Promise.allSettled([
      client.request<unknown>(`/api/place-proposals?status=PENDING&size=${proposalSize}`),
      client.request<unknown>("/api/fanpage-verifications?status=PENDING&size=1"),
    ]);

    const pendingProposals: AdminQueueCountState = (() => {
      if (proposalsResult.status === "rejected") {
        return { ok: false, count: null, error: proposalsResult.reason };
      }
      const parsed = parsePendingCount(proposalsResult.value, proposalSize);
      return parsed
        ? { ok: true, ...parsed }
        : { ok: false, count: null, error: new ApiError("Invalid proposals queue response.", 502) };
    })();

    const pendingVerifications: AdminQueueCountState = (() => {
      if (verificationsResult.status === "rejected") {
        return { ok: false, count: null, error: verificationsResult.reason };
      }
      const parsed = parsePendingCount(verificationsResult.value, 1);
      return parsed
        ? { ok: true, ...parsed }
        : { ok: false, count: null, error: new ApiError("Invalid verifications queue response.", 502) };
    })();

    return { pendingProposals, pendingVerifications };
  }

  return {
    listModerationReports,
    getModerationReport,
    resolveModerationReport,
    listAdminAuditLogs,
    banAccount,
    unbanAccount,
    fetchAdminQueueOverview,
  };
}

const defaultApi = createAdminDashboardApi(api);

export const {
  listModerationReports,
  getModerationReport,
  resolveModerationReport,
  listAdminAuditLogs,
  banAccount,
  unbanAccount,
  fetchAdminQueueOverview,
} = defaultApi;
