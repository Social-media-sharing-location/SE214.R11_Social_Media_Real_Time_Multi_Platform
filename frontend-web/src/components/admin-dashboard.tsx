"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  AlertTriangle,
  ArrowUpRight,
  BarChart3,
  CheckCircle2,
  ClipboardList,
  RefreshCw,
  ShieldAlert,
  ShieldCheck,
  Trash2,
  UserCheck,
  UserX,
} from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import {
  fetchAdminQueueOverview,
  getModerationReport,
  listAdminAuditLogs,
  listModerationReports,
  resolveModerationReport,
  banAccount,
  unbanAccount,
  type AdminQueueOverview,
} from "@/lib/admin-dashboard-api";
import {
  ACCOUNT_REASON_MAX_LENGTH,
  ADMIN_METRIC_SOURCES,
  REPORT_REASONS,
  REPORT_STATUSES,
  REPORT_TARGET_TYPES,
  buildChartWindowInfo,
  canGoToNextPage,
  canGoToPreviousPage,
  isRetiredReportTargetType,
  mapAdminError,
  resolveClampedPage,
  summarizeAuditLogs,
  summarizeReports,
  validateAccountReason,
  type AdminAuditLogDto,
  type AdminChartWindowInfo,
  type AuditSummaryBreakdown,
  type ModerationAction,
  type ModerationReportDto,
  type ReportStatus,
  type ReportSummaryBreakdown,
  type ReportTargetType,
} from "@/lib/admin-dashboard-contract";
import { api } from "@/lib/api-client";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import { useSocial } from "./social-provider";
import { useSystemAdminAccess } from "./system-admin-access";

type AdminTab = "reports" | "audit" | "accounts";
type StatusFilter = ReportStatus | "ALL";
type TargetFilter = ReportTargetType | "ALL";

type AdminErrorState =
  | { kind: "api"; cause: unknown }
  | { kind: "key"; key: CopyKey }
  | { kind: "accountReason"; reason: string };

type AdminNoticeState =
  | { kind: "key"; key: CopyKey; params?: Record<string, string | number> }
  | null;

type DistributionEntry = {
  key: string;
  label: string;
  count: number;
  tone: "accent" | "open" | "amber" | "danger";
};

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(
      social as { locale?: unknown; setLocale?: (next: Locale) => void },
    );
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) =>
      typeof translate === "function"
        ? translate(DEFAULT_LOCALE, key, params)
        : String(key),
  };
}

function statusPillStyle(status: string): {
  backgroundColor: string;
  color: string;
  borderColor: string;
} {
  if (status === "PENDING") {
    return {
      backgroundColor: "var(--score-amber-soft)",
      color: "var(--score-amber)",
      borderColor: "var(--score-amber)",
    };
  }
  if (status === "ACTION_TAKEN" || status === "SUCCESS" || status === "ACTIVE") {
    return {
      backgroundColor: "var(--status-open-soft)",
      color: "var(--status-open)",
      borderColor: "var(--status-open)",
    };
  }
  if (status === "DENIED" || status === "FAILED" || status === "BANNED") {
    return {
      backgroundColor: "var(--surface-subtle)",
      color: "var(--danger)",
      borderColor: "var(--danger)",
    };
  }
  return {
    backgroundColor: "var(--accent-soft)",
    color: "var(--accent-ink)",
    borderColor: "var(--border-accent)",
  };
}

function toneColor(tone: DistributionEntry["tone"]): string {
  switch (tone) {
    case "open":
      return "var(--status-open)";
    case "amber":
      return "var(--score-amber)";
    case "danger":
      return "var(--danger)";
    default:
      return "var(--accent)";
  }
}

function isPermissionDeniedError(cause: unknown): boolean {
  if (typeof cause !== "object" || cause === null) return false;
  const err = cause as { status?: number; code?: string };
  return err.status === 403 || String(err.code ?? "").toUpperCase() === "PERMISSION_DENIED";
}

function KpiMetricCard({
  testId,
  label,
  value,
  endpoint,
  formula,
  sourceLabel,
  formulaLabel,
}: {
  testId: string;
  label: string;
  value: string;
  endpoint: string;
  formula: string;
  sourceLabel: string;
  formulaLabel: string;
}) {
  return (
    <div className="bento-shell">
      <article
        data-testid={testId}
        className="bento-core p-4 flex flex-col gap-2 h-full min-w-0"
      >
        <span
          className="text-xs font-semibold uppercase tracking-wide"
          style={{ color: "var(--text-sub)" }}
        >
          {label}
        </span>
        <strong
          className="text-2xl sm:text-3xl font-bold tabular-nums leading-none"
          style={{ color: "var(--text-main)" }}
        >
          {value}
        </strong>
        <div
          className="mt-auto pt-2 border-t flex flex-col gap-1 text-[11px] min-w-0"
          style={{ borderColor: "var(--border-subtle)", color: "var(--text-sub)" }}
        >
          <span className="tabular-nums break-words [overflow-wrap:anywhere]">
            <strong>{sourceLabel}:</strong> {endpoint}
          </span>
          <span className="tabular-nums break-words [overflow-wrap:anywhere]">
            <strong>{formulaLabel}:</strong> {formula}
          </span>
        </div>
      </article>
    </div>
  );
}

function DistributionCard({
  testId,
  title,
  entries,
  total,
  windowInfo,
  truncatedText,
}: {
  testId: string;
  title: string;
  entries: DistributionEntry[];
  total: number;
  windowInfo?: AdminChartWindowInfo;
  truncatedText?: string;
}) {
  return (
    <div className="bento-shell">
      <section
        data-testid={testId}
        aria-label={title}
        className="bento-core p-4 flex flex-col gap-3 h-full min-w-0"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h3 className="m-0 text-xs font-bold uppercase tracking-wide" style={{ color: "var(--text-sub)" }}>
            {title}
          </h3>
          <div className="flex flex-wrap items-center gap-1.5">
            {windowInfo?.truncated && truncatedText && (
              <span
                data-testid={`${testId}-truncated`}
                className="rounded-full px-2 py-0.5 text-[11px] font-semibold border tabular-nums"
                style={{
                  backgroundColor: "var(--surface-subtle)",
                  borderColor: "var(--border-accent)",
                  color: "var(--accent-ink)",
                }}
              >
                {truncatedText}
              </span>
            )}
            <span className="text-xs font-semibold tabular-nums" style={{ color: "var(--text-sub)" }}>
              n={total}
            </span>
          </div>
        </div>
        <div className="flex flex-col gap-2">
          {entries.map((entry) => {
            const pct = total > 0 ? Math.round((entry.count / total) * 100) : 0;
            return (
              <div key={entry.key} className="flex flex-col gap-1 min-w-0">
                <div className="flex items-center justify-between gap-2 text-xs min-w-0">
                  <span className="font-medium truncate" style={{ color: "var(--text-main)" }}>
                    {entry.label}
                  </span>
                  <span className="tabular-nums shrink-0" style={{ color: "var(--text-sub)" }}>
                    {entry.count} ({pct}%)
                  </span>
                </div>
                <div
                  role="progressbar"
                  aria-label={entry.label}
                  aria-valuemin={0}
                  aria-valuemax={Math.max(1, total)}
                  aria-valuenow={entry.count}
                  className="w-full h-2 rounded-full overflow-hidden"
                  style={{ backgroundColor: "var(--surface-subtle)" }}
                >
                  <div
                    className="h-full rounded-full"
                    style={{
                      width: `${pct}%`,
                      minWidth: entry.count > 0 ? "6px" : "0px",
                      backgroundColor: toneColor(entry.tone),
                      transition: "width 0.25s var(--ease-spring)",
                    }}
                  />
                </div>
              </div>
            );
          })}
        </div>
      </section>
    </div>
  );
}

function AdminPaginationBar({
  testIdPrefix,
  page,
  totalPages,
  totalElements,
  last,
  loading,
  onPageChange,
  t,
}: {
  testIdPrefix: string;
  page: number;
  totalPages: number;
  totalElements: number;
  last: boolean;
  loading: boolean;
  onPageChange: (nextPage: number) => void;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
}) {
  if (totalPages <= 1 && page === 0) return null;
  const safeTotalPages = Math.max(1, totalPages);
  const canPrev = !loading && canGoToPreviousPage(page);
  const canNext = !loading && canGoToNextPage(page, safeTotalPages, last);

  return (
    <div data-testid={`${testIdPrefix}-pagination`} className="bento-shell">
      <div className="bento-core px-3.5 py-2.5 flex flex-wrap items-center justify-between gap-2 text-xs min-w-0">
        <span className="font-medium tabular-nums" style={{ color: "var(--text-sub)" }}>
          {t("admin.paginationStatus", {
            page: page + 1,
            totalPages: safeTotalPages,
            total: totalElements,
          })}
        </span>
        <div className="flex items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid={`${testIdPrefix}-prev-btn`}
            className="rounded-full"
            disabled={!canPrev}
            style={{
              backgroundColor: "var(--surface-subtle)",
              color: "var(--text-main)",
              borderColor: "var(--border-strong)",
            }}
            onClick={() => {
              if (canGoToPreviousPage(page)) onPageChange(page - 1);
            }}
          >
            {t("admin.paginationPrev")}
          </Button>
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid={`${testIdPrefix}-next-btn`}
            className="rounded-full"
            disabled={!canNext}
            style={{
              backgroundColor: "var(--surface-subtle)",
              color: "var(--text-main)",
              borderColor: "var(--border-strong)",
            }}
            onClick={() => {
              if (canGoToNextPage(page, safeTotalPages, last)) onPageChange(page + 1);
            }}
          >
            {t("admin.paginationNext")}
          </Button>
        </div>
      </div>
    </div>
  );
}

export function AdminDashboardContent({ version }: { version: number }) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);

  const [activeTab, setActiveTab] = useState<AdminTab>("reports");
  const [refreshTick, setRefreshTick] = useState(0);

  // Overview metrics
  const [overviewLoading, setOverviewLoading] = useState(true);
  const [pendingReportsCount, setPendingReportsCount] = useState<number | null>(null);
  const [totalReportsCount, setTotalReportsCount] = useState<number | null>(null);
  const [auditLogsCount, setAuditLogsCount] = useState<number | null>(null);
  const [reportSummary, setReportSummary] = useState<ReportSummaryBreakdown>(() => summarizeReports([]));
  const [auditSummary, setAuditSummary] = useState<AuditSummaryBreakdown>(() => summarizeAuditLogs([]));
  const [queueOverview, setQueueOverview] = useState<AdminQueueOverview | null>(null);

  // Reports tab state
  const [reportStatusFilter, setReportStatusFilter] = useState<StatusFilter>("ALL");
  const [reportTargetFilter, setReportTargetFilter] = useState<TargetFilter>("ALL");
  const [reportsLoading, setReportsLoading] = useState(true);
  const [reports, setReports] = useState<ModerationReportDto[]>([]);
  const [selectedReport, setSelectedReport] = useState<ModerationReportDto | null>(null);
  const [resolutionNote, setResolutionNote] = useState("");
  const [resolving, setResolving] = useState(false);

  // Audit logs tab state
  const [auditActorInput, setAuditActorInput] = useState("");
  const [auditTargetTypeInput, setAuditTargetTypeInput] = useState("");
  const [auditTargetIdInput, setAuditTargetIdInput] = useState("");
  const [auditActionInput, setAuditActionInput] = useState("");
  const [appliedAuditFilters, setAppliedAuditFilters] = useState({
    actorId: "",
    targetType: "",
    targetId: "",
    action: "",
  });
  const [auditLoading, setAuditLoading] = useState(true);
  const [auditLogs, setAuditLogs] = useState<AdminAuditLogDto[]>([]);

  // Account controls tab state
  const [targetAccountId, setTargetAccountId] = useState("");
  const [accountReason, setAccountReason] = useState("");
  const [accountSubmitting, setAccountSubmitting] = useState(false);

  // Shared feedback banners
  const [errorState, setErrorState] = useState<AdminErrorState | null>(null);
  const [noticeState, setNoticeState] = useState<AdminNoticeState>(null);

  // Pagination state (appended after existing useState declarations for hook-order compatibility)
  const [reportsPage, setReportsPage] = useState(0);
  const [reportsTotalPages, setReportsTotalPages] = useState(1);
  const [reportsTotalElements, setReportsTotalElements] = useState(0);
  const [reportsLast, setReportsLast] = useState(true);
  const [auditPage, setAuditPage] = useState(0);
  const [auditTotalPages, setAuditTotalPages] = useState(1);
  const [auditTotalElements, setAuditTotalElements] = useState(0);
  const [auditLast, setAuditLast] = useState(true);

  const aliveRef = useRef(true);
  const detailSeqRef = useRef(0);
  const mutationPendingRef = useRef(false);

  useEffect(() => {
    aliveRef.current = true;
    return () => {
      aliveRef.current = false;
    };
  }, []);

  // Load KPI overview & distributions
  useEffect(() => {
    let active = true;
    void (async () => {
      await Promise.resolve();
      if (!active || api.getVersion() !== version) return;
      setOverviewLoading(true);
      const [pendingRes, allReportsRes, auditRes, queuesRes] = await Promise.allSettled([
        listModerationReports({ status: "PENDING", page: 0, size: 1 }),
        listModerationReports({ page: 0, size: 100 }),
        listAdminAuditLogs({ page: 0, size: 100 }),
        fetchAdminQueueOverview(),
      ]);
      if (!active || !aliveRef.current || api.getVersion() !== version) return;

      if (pendingRes.status === "fulfilled") {
        setPendingReportsCount(pendingRes.value.totalElements);
      } else {
        setPendingReportsCount(null);
        if (isPermissionDeniedError(pendingRes.reason)) {
          setErrorState({ kind: "api", cause: pendingRes.reason });
        }
      }

      if (allReportsRes.status === "fulfilled") {
        setTotalReportsCount(allReportsRes.value.totalElements);
        setReportSummary(summarizeReports(allReportsRes.value.content));
      } else {
        setTotalReportsCount(null);
        if (isPermissionDeniedError(allReportsRes.reason)) {
          setErrorState({ kind: "api", cause: allReportsRes.reason });
        }
      }

      if (auditRes.status === "fulfilled") {
        setAuditLogsCount(auditRes.value.totalElements);
        setAuditSummary(summarizeAuditLogs(auditRes.value.content));
      } else {
        setAuditLogsCount(null);
        if (isPermissionDeniedError(auditRes.reason)) {
          setErrorState({ kind: "api", cause: auditRes.reason });
        }
      }

      if (queuesRes.status === "fulfilled") {
        setQueueOverview(queuesRes.value);
      }
      setOverviewLoading(false);
    })();
    return () => {
      active = false;
    };
  }, [version, refreshTick]);

  // Load filtered moderation reports
  useEffect(() => {
    let active = true;
    void (async () => {
      await Promise.resolve();
      if (!active || api.getVersion() !== version) return;
      setReportsLoading(true);
      try {
        const res = await listModerationReports({
          status: reportStatusFilter === "ALL" ? undefined : reportStatusFilter,
          targetType: reportTargetFilter === "ALL" ? undefined : reportTargetFilter,
          page: reportsPage,
          size: 30,
        });
        if (!active || !aliveRef.current || api.getVersion() !== version) return;
        const clampedPage = resolveClampedPage(reportsPage, res.content.length, res.totalPages);
        if (clampedPage !== reportsPage) {
          setReportsPage(clampedPage);
          return;
        }
        setReports(res.content);
        setReportsTotalPages(res.totalPages);
        setReportsTotalElements(res.totalElements);
        setReportsLast(res.last);
        setSelectedReport((current) => {
          if (current) {
            const match = res.content.find((item) => item.id === current.id);
            if (match) return match;
          }
          return res.content[0] ?? null;
        });
      } catch (cause) {
        if (!active || !aliveRef.current || api.getVersion() !== version) return;
        setErrorState({ kind: "api", cause });
      } finally {
        if (active && aliveRef.current && api.getVersion() === version) {
          setReportsLoading(false);
        }
      }
    })();
    return () => {
      active = false;
    };
  }, [version, refreshTick, reportStatusFilter, reportTargetFilter, reportsPage]);

  // Load filtered audit logs
  useEffect(() => {
    let active = true;
    void (async () => {
      await Promise.resolve();
      if (!active || api.getVersion() !== version) return;
      setAuditLoading(true);
      try {
        const res = await listAdminAuditLogs({
          actorId: appliedAuditFilters.actorId || undefined,
          targetType: appliedAuditFilters.targetType || undefined,
          targetId: appliedAuditFilters.targetId || undefined,
          action: appliedAuditFilters.action || undefined,
          page: auditPage,
          size: 50,
        });
        if (!active || !aliveRef.current || api.getVersion() !== version) return;
        const clampedPage = resolveClampedPage(auditPage, res.content.length, res.totalPages);
        if (clampedPage !== auditPage) {
          setAuditPage(clampedPage);
          return;
        }
        setAuditLogs(res.content);
        setAuditTotalPages(res.totalPages);
        setAuditTotalElements(res.totalElements);
        setAuditLast(res.last);
      } catch (cause) {
        if (!active || !aliveRef.current || api.getVersion() !== version) return;
        setErrorState({ kind: "api", cause });
      } finally {
        if (active && aliveRef.current && api.getVersion() === version) {
          setAuditLoading(false);
        }
      }
    })();
    return () => {
      active = false;
    };
  }, [
    version,
    refreshTick,
    appliedAuditFilters.actorId,
    appliedAuditFilters.targetType,
    appliedAuditFilters.targetId,
    appliedAuditFilters.action,
    auditPage,
  ]);

  const errorMessage = (() => {
    if (!errorState) return "";
    if (errorState.kind === "api") return mapAdminError(errorState.cause, locale);
    if (errorState.kind === "accountReason") {
      return validateAccountReason(errorState.reason, locale) ?? "";
    }
    return t(errorState.key);
  })();

  const noticeMessage = noticeState ? t(noticeState.key, noticeState.params) : "";

  function syncReportRecord(updated: ModerationReportDto) {
    setReports((prev) => prev.map((item) => (item.id === updated.id ? updated : item)));
    setSelectedReport((prev) => (prev && prev.id === updated.id ? updated : prev));
  }

  async function handleSelectReport(item: ModerationReportDto) {
    if (item.id !== selectedReport?.id) {
      setResolutionNote("");
    }
    setSelectedReport(item);
    setErrorState(null);
    setNoticeState(null);
    const seq = ++detailSeqRef.current;
    try {
      const fresh = await getModerationReport(item.id);
      if (!aliveRef.current || seq !== detailSeqRef.current || api.getVersion() !== version) return;
      syncReportRecord(fresh);
    } catch {
      // Keep list snapshot if detail refresh fails transiently.
    }
  }

  async function handleResolveReport(action: ModerationAction) {
    if (!selectedReport || mutationPendingRef.current) return;
    mutationPendingRef.current = true;
    setResolving(true);
    setErrorState(null);
    setNoticeState(null);
    try {
      const updated = await resolveModerationReport(selectedReport.id, {
        action,
        note: resolutionNote,
      });
      if (!aliveRef.current || api.getVersion() !== version) return;
      syncReportRecord(updated);
      setResolutionNote("");
      setNoticeState({ kind: "key", key: "admin.reportResolvedSuccess" });
      setRefreshTick((n) => n + 1);
    } catch (cause) {
      if (!aliveRef.current || api.getVersion() !== version) return;
      setErrorState({ kind: "api", cause });
      if (
        typeof cause === "object" &&
        cause !== null &&
        ((cause as { status?: number }).status === 409 ||
          (cause as { code?: string }).code === "REPORT_ALREADY_RESOLVED")
      ) {
        try {
          const fresh = await getModerationReport(selectedReport.id);
          if (aliveRef.current && api.getVersion() === version) {
            syncReportRecord(fresh);
          }
        } catch {
          /* preserve 409 error alert */
        }
      }
    } finally {
      mutationPendingRef.current = false;
      if (aliveRef.current && api.getVersion() === version) setResolving(false);
    }
  }

  function handleAuditFilterSubmit(event: FormEvent) {
    event.preventDefault();
    setErrorState(null);
    setAuditPage(0);
    setAppliedAuditFilters({
      actorId: auditActorInput.trim(),
      targetType: auditTargetTypeInput.trim(),
      targetId: auditTargetIdInput.trim(),
      action: auditActionInput.trim(),
    });
  }

  function handleClearAuditFilters() {
    setAuditActorInput("");
    setAuditTargetTypeInput("");
    setAuditTargetIdInput("");
    setAuditActionInput("");
    setAuditPage(0);
    setAppliedAuditFilters({ actorId: "", targetType: "", targetId: "", action: "" });
  }

  async function handleAccountAction(operation: "ban" | "unban") {
    if (mutationPendingRef.current) return;
    setErrorState(null);
    setNoticeState(null);
    if (!targetAccountId.trim()) {
      setErrorState({ kind: "key", key: "admin.accountIdRequired" });
      return;
    }
    const reasonValidation = validateAccountReason(accountReason, locale);
    if (reasonValidation) {
      setErrorState({ kind: "accountReason", reason: accountReason });
      return;
    }
    mutationPendingRef.current = true;
    setAccountSubmitting(true);
    try {
      const result =
        operation === "ban"
          ? await banAccount(targetAccountId, accountReason)
          : await unbanAccount(targetAccountId, accountReason);
      if (!aliveRef.current || api.getVersion() !== version) return;
      setNoticeState({
        kind: "key",
        key: operation === "ban" ? "admin.accountBanSuccess" : "admin.accountUnbanSuccess",
        params: { accountId: result.accountId, status: result.status },
      });
      setAccountReason("");
      setRefreshTick((n) => n + 1);
    } catch (cause) {
      if (!aliveRef.current || api.getVersion() !== version) return;
      setErrorState({ kind: "api", cause });
      setRefreshTick((n) => n + 1);
    } finally {
      mutationPendingRef.current = false;
      if (aliveRef.current && api.getVersion() === version) setAccountSubmitting(false);
    }
  }

  const proposalsCount = queueOverview?.pendingProposals.ok
    ? queueOverview.pendingProposals.count
    : null;
  const verificationsCount = queueOverview?.pendingVerifications.ok
    ? queueOverview.pendingVerifications.count
    : null;
  const combinedQueueCount = (() => {
    if (proposalsCount === null && verificationsCount === null) return "—";
    const total = (proposalsCount ?? 0) + (verificationsCount ?? 0);
    return queueOverview?.pendingProposals.truncated ? `${total}+` : String(total);
  })();

  const sourceMap = Object.fromEntries(ADMIN_METRIC_SOURCES.map((item) => [item.id, item]));

  const statusEntries: DistributionEntry[] = [
    { key: "PENDING", label: "PENDING", count: reportSummary.byStatus.PENDING, tone: "amber" },
    { key: "ACTION_TAKEN", label: "ACTION_TAKEN", count: reportSummary.byStatus.ACTION_TAKEN, tone: "open" },
    { key: "DISMISSED", label: "DISMISSED", count: reportSummary.byStatus.DISMISSED, tone: "accent" },
  ];

  const targetEntries: DistributionEntry[] = REPORT_TARGET_TYPES.filter(
    (type) => !isRetiredReportTargetType(type) || reportSummary.byTargetType[type] > 0,
  ).map((type) => ({
    key: type,
    label: type === "FANPAGE_PROMOTION" ? t("admin.targetFanpagePromotion") : type,
    count: reportSummary.byTargetType[type],
    tone: isRetiredReportTargetType(type) ? "amber" : "accent",
  }));

  const reasonEntries: DistributionEntry[] = REPORT_REASONS.map((reason) => ({
    key: reason,
    label: reason,
    count: reportSummary.byReason[reason],
    tone: reason === "SPAM" || reason === "OTHER" ? "accent" : "danger",
  }));

  const auditOutcomeEntries: DistributionEntry[] = [
    { key: "SUCCESS", label: "SUCCESS", count: auditSummary.byOutcome.SUCCESS, tone: "open" },
    { key: "DENIED", label: "DENIED", count: auditSummary.byOutcome.DENIED, tone: "amber" },
    { key: "FAILED", label: "FAILED", count: auditSummary.byOutcome.FAILED, tone: "danger" },
  ];

  const selectStyle = {
    backgroundColor: "var(--surface-card)",
    color: "var(--text-main)",
    borderColor: "var(--border-strong)",
  };

  return (
    <div className="flex flex-col gap-4 min-w-0">
      {/* Header & P1 Governance Banner */}
      <div className="bento-shell">
        <section className="bento-core p-4 flex flex-col gap-3 min-w-0">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="flex flex-col gap-1 min-w-0">
              <p className="m-0 text-sm break-words [overflow-wrap:anywhere]" style={{ color: "var(--text-sub)" }}>
                {t("admin.pageSubtitle")}
              </p>
              <div className="flex flex-wrap items-center gap-2">
                <span
                  data-testid="admin-p1-scope-badge"
                  className="inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold border"
                  style={{
                    backgroundColor: "var(--accent-soft)",
                    color: "var(--accent-ink)",
                    borderColor: "var(--border-accent)",
                  }}
                >
                  <ShieldCheck size={13} aria-hidden="true" />
                  <span>{t("admin.p1ScopeBadge")}</span>
                </span>
                <span
                  data-testid="admin-privacy-notice"
                  className="inline-flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-medium border"
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    color: "var(--text-sub)",
                    borderColor: "var(--border-subtle)",
                  }}
                >
                  <ShieldAlert size={13} aria-hidden="true" />
                  <span>{t("admin.privacyNotice")}</span>
                </span>
              </div>
            </div>
            <Button
              type="button"
              variant="outline"
              data-testid="admin-refresh-btn"
              className="rounded-full shrink-0"
              disabled={overviewLoading}
              style={{
                backgroundColor: "var(--surface-subtle)",
                color: "var(--text-main)",
                borderColor: "var(--border-strong)",
              }}
              onClick={() => {
                setErrorState(null);
                setNoticeState(null);
                setRefreshTick((n) => n + 1);
              }}
            >
              <RefreshCw size={14} aria-hidden="true" />
              <span>{t("admin.refresh")}</span>
            </Button>
          </div>
        </section>
      </div>

      {errorMessage && (
        <div
          role="alert"
          data-testid="admin-error-banner"
          className="rounded-2xl border px-4 py-3 text-sm font-semibold break-words [overflow-wrap:anywhere]"
          style={{
            backgroundColor: "var(--surface-subtle)",
            borderColor: "var(--danger)",
            color: "var(--danger)",
          }}
        >
          {errorMessage}
        </div>
      )}

      {noticeMessage && (
        <div
          role="status"
          data-testid="admin-notice-banner"
          className="rounded-2xl border px-4 py-3 text-sm font-semibold break-words [overflow-wrap:anywhere]"
          style={{
            backgroundColor: "var(--accent-soft)",
            borderColor: "var(--border-accent)",
            color: "var(--accent-ink)",
          }}
        >
          {noticeMessage}
        </div>
      )}

      {/* 4 KPI Cards with Source/Formula Badges (AC2) */}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-3.5 min-w-0">
        <KpiMetricCard
          testId="kpi-pending-reports"
          label={t("admin.kpiPendingReports")}
          value={pendingReportsCount === null ? "—" : String(pendingReportsCount)}
          endpoint={sourceMap.pendingReports.endpoint}
          formula={sourceMap.pendingReports.formula}
          sourceLabel={t("admin.sourceLabel")}
          formulaLabel={t("admin.formulaLabel")}
        />
        <KpiMetricCard
          testId="kpi-total-reports"
          label={t("admin.kpiTotalReports")}
          value={totalReportsCount === null ? "—" : String(totalReportsCount)}
          endpoint={sourceMap.totalReports.endpoint}
          formula={sourceMap.totalReports.formula}
          sourceLabel={t("admin.sourceLabel")}
          formulaLabel={t("admin.formulaLabel")}
        />
        <KpiMetricCard
          testId="kpi-audit-logs"
          label={t("admin.kpiAuditLogs")}
          value={auditLogsCount === null ? "—" : String(auditLogsCount)}
          endpoint={sourceMap.auditLogs.endpoint}
          formula={sourceMap.auditLogs.formula}
          sourceLabel={t("admin.sourceLabel")}
          formulaLabel={t("admin.formulaLabel")}
        />
        <KpiMetricCard
          testId="kpi-pending-queues"
          label={t("admin.kpiPendingQueues")}
          value={combinedQueueCount}
          endpoint={sourceMap.pendingQueues.endpoint}
          formula={sourceMap.pendingQueues.formula}
          sourceLabel={t("admin.sourceLabel")}
          formulaLabel={t("admin.formulaLabel")}
        />
      </div>

      {/* Quick Links to Existing MVP Admin Queues (AC3) */}
      <div className="bento-shell">
        <section className="bento-core p-4 flex flex-col gap-3 min-w-0">
          <h2 className="m-0 text-xs font-bold uppercase tracking-wide" style={{ color: "var(--text-sub)" }}>
            {t("admin.quickLinksTitle")}
          </h2>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3 min-w-0">
            <Link
              href="/proposals/admin"
              data-testid="admin-quicklink-proposals"
              className="rounded-2xl border p-3.5 flex items-center justify-between gap-3 no-underline min-w-0"
              style={{
                backgroundColor: "var(--surface-subtle)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-main)",
              }}
            >
              <div className="flex flex-col gap-0.5 min-w-0">
                <span className="text-sm font-bold break-words">{t("admin.quickLinkProposals")}</span>
                <span className="text-xs tabular-nums" style={{ color: "var(--text-sub)" }}>
                  {proposalsCount !== null
                    ? t("admin.queueCountValue", {
                        count: queueOverview?.pendingProposals.truncated
                          ? `${proposalsCount}+`
                          : proposalsCount,
                      })
                    : t("admin.queueUnavailable")}
                </span>
              </div>
              <ArrowUpRight size={16} className="shrink-0" style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
            </Link>

            <Link
              href="/pages/verifications/admin"
              data-testid="admin-quicklink-verifications"
              className="rounded-2xl border p-3.5 flex items-center justify-between gap-3 no-underline min-w-0"
              style={{
                backgroundColor: "var(--surface-subtle)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-main)",
              }}
            >
              <div className="flex flex-col gap-0.5 min-w-0">
                <span className="text-sm font-bold break-words">{t("admin.quickLinkVerifications")}</span>
                <span className="text-xs tabular-nums" style={{ color: "var(--text-sub)" }}>
                  {verificationsCount !== null
                    ? t("admin.queueCountValue", { count: verificationsCount })
                    : t("admin.queueUnavailable")}
                </span>
              </div>
              <ArrowUpRight size={16} className="shrink-0" style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
            </Link>
          </div>
        </section>
      </div>

      {/* Distribution Bars */}
      <div className="flex flex-col gap-2 min-w-0">
        <div className="flex items-center gap-2 px-1">
          <BarChart3 size={14} style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
          <h2 className="m-0 text-xs font-bold uppercase tracking-wide" style={{ color: "var(--text-sub)" }}>
            {t("admin.chartsTitle")}
          </h2>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3.5 min-w-0">
          <DistributionCard
            testId="chart-reports-status"
            title={t("admin.chartByStatus")}
            entries={statusEntries}
            total={reportSummary.total}
            windowInfo={buildChartWindowInfo(reportSummary.total, totalReportsCount)}
            truncatedText={t("admin.windowTruncatedBadge", {
              loaded: reportSummary.total,
              total: totalReportsCount ?? reportSummary.total,
            })}
          />
          <DistributionCard
            testId="chart-audit-outcomes"
            title={t("admin.chartAuditOutcomes")}
            entries={auditOutcomeEntries}
            total={auditSummary.total}
            windowInfo={buildChartWindowInfo(auditSummary.total, auditLogsCount)}
            truncatedText={t("admin.windowTruncatedBadge", {
              loaded: auditSummary.total,
              total: auditLogsCount ?? auditSummary.total,
            })}
          />
          <DistributionCard
            testId="chart-reports-target"
            title={t("admin.chartByTargetType")}
            entries={targetEntries}
            total={reportSummary.total}
            windowInfo={buildChartWindowInfo(reportSummary.total, totalReportsCount)}
            truncatedText={t("admin.windowTruncatedBadge", {
              loaded: reportSummary.total,
              total: totalReportsCount ?? reportSummary.total,
            })}
          />
          <DistributionCard
            testId="chart-reports-reason"
            title={t("admin.chartByReason")}
            entries={reasonEntries}
            total={reportSummary.total}
            windowInfo={buildChartWindowInfo(reportSummary.total, totalReportsCount)}
            truncatedText={t("admin.windowTruncatedBadge", {
              loaded: reportSummary.total,
              total: totalReportsCount ?? reportSummary.total,
            })}
          />
        </div>
      </div>

      {/* Interactive Tabs */}
      <div className="bento-shell">
        <div className="bento-core p-3 flex flex-wrap items-center gap-2 min-w-0" role="tablist" aria-label={t("admin.pageTitle")}>
          {(
            [
              ["reports", "admin.tabReports", AlertTriangle],
              ["audit", "admin.tabAuditLogs", ClipboardList],
              ["accounts", "admin.tabAccounts", UserX],
            ] as const
          ).map(([tabKey, labelKey, Icon]) => {
            const selected = activeTab === tabKey;
            return (
              <button
                key={tabKey}
                type="button"
                role="tab"
                data-admin-tab={tabKey}
                aria-selected={selected}
                onClick={() => {
                  setActiveTab(tabKey);
                  setErrorState(null);
                  setNoticeState(null);
                }}
                className="inline-flex items-center gap-1.5 rounded-full px-3.5 py-2 text-xs sm:text-sm font-semibold border cursor-pointer"
                style={{
                  backgroundColor: selected ? "var(--accent-soft)" : "var(--surface-subtle)",
                  color: selected ? "var(--accent-ink)" : "var(--text-main)",
                  borderColor: selected ? "var(--border-accent)" : "var(--border-subtle)",
                }}
              >
                <Icon size={14} aria-hidden="true" />
                <span>{t(labelKey)}</span>
              </button>
            );
          })}
        </div>
      </div>

      {/* Tab 1: Moderation Reports */}
      {activeTab === "reports" && (
        <div className="flex flex-col gap-4 min-w-0" data-testid="admin-panel-reports">
          <div className="bento-shell">
            <div className="bento-core p-4 flex flex-wrap items-end gap-3 min-w-0">
              <label className="flex flex-col gap-1 text-xs font-semibold min-w-[160px] flex-1">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.filterStatus")}</span>
                <select
                  data-testid="reports-status-filter"
                  value={reportStatusFilter}
                  onChange={(event) => {
                    setReportStatusFilter(event.target.value as StatusFilter);
                    setReportsPage(0);
                    setErrorState(null);
                    setNoticeState(null);
                  }}
                  className="h-9 rounded-xl border px-3 text-sm"
                  style={selectStyle}
                >
                  <option value="ALL">{t("admin.filterAll")}</option>
                  {REPORT_STATUSES.map((status) => (
                    <option key={status} value={status}>
                      {status}
                    </option>
                  ))}
                </select>
              </label>

              <label className="flex flex-col gap-1 text-xs font-semibold min-w-[160px] flex-1">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.filterTargetType")}</span>
                <select
                  data-testid="reports-target-filter"
                  value={reportTargetFilter}
                  onChange={(event) => {
                    setReportTargetFilter(event.target.value as TargetFilter);
                    setReportsPage(0);
                    setErrorState(null);
                    setNoticeState(null);
                  }}
                  className="h-9 rounded-xl border px-3 text-sm"
                  style={selectStyle}
                >
                  <option value="ALL">{t("admin.filterAll")}</option>
                  {REPORT_TARGET_TYPES.map((targetType) => (
                    <option key={targetType} value={targetType}>
                      {targetType === "FANPAGE_PROMOTION" ? t("admin.targetFanpagePromotion") : targetType}
                    </option>
                  ))}
                </select>
              </label>
            </div>
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 min-w-0">
            <div className="lg:col-span-5 flex flex-col gap-2.5 min-w-0">
              {reportsLoading ? (
                <p role="status" className="text-xs px-3 py-2 rounded-full inline-flex self-start" style={{ backgroundColor: "var(--surface-subtle)", color: "var(--text-sub)" }}>
                  {t("admin.loadingOverview")}
                </p>
              ) : reports.length === 0 ? (
                <div className="bento-shell">
                  <div className="bento-core p-5 text-sm text-center" style={{ color: "var(--text-sub)" }}>
                    {t("admin.reportsEmpty")}
                  </div>
                </div>
              ) : (
                reports.map((item) => {
                  const isSelected = selectedReport?.id === item.id;
                  return (
                    <div key={item.id} className={`bento-shell ${isSelected ? "is-active" : ""}`}>
                      <button
                        type="button"
                        data-testid={`report-row-${item.id}`}
                        onClick={() => void handleSelectReport(item)}
                        className="bento-core w-full text-left p-3.5 flex flex-col gap-1.5 cursor-pointer border-0 min-w-0"
                        style={{ color: "var(--text-main)" }}
                      >
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <span className="text-xs font-bold tabular-nums break-words [overflow-wrap:anywhere]">
                            {item.id}
                          </span>
                          <span
                            data-testid={`report-status-${item.id}`}
                            className="rounded-full px-2.5 py-0.5 text-[11px] font-bold border"
                            style={statusPillStyle(item.status)}
                          >
                            {item.status}
                          </span>
                        </div>
                        <span className="text-xs font-semibold tabular-nums break-words [overflow-wrap:anywhere]">
                          {item.targetType}:{item.targetId} · {item.reason}
                        </span>
                        <span className="text-[11px] tabular-nums" style={{ color: "var(--text-sub)" }}>
                          {t("admin.reportReporter")}: {item.reporterId}
                        </span>
                      </button>
                    </div>
                  );
                })
              )}
              <AdminPaginationBar
                testIdPrefix="reports"
                page={reportsPage}
                totalPages={reportsTotalPages}
                totalElements={reportsTotalElements}
                last={reportsLast}
                loading={reportsLoading}
                onPageChange={setReportsPage}
                t={t}
              />
            </div>

            <div className="lg:col-span-7 min-w-0">
              <div className="bento-shell">
                <section data-testid="report-detail-panel" className="bento-core p-4 sm:p-5 flex flex-col gap-4 min-w-0">
                  {!selectedReport ? (
                    <p className="m-0 text-sm" style={{ color: "var(--text-sub)" }}>
                      {t("admin.reportSelectPrompt")}
                    </p>
                  ) : (
                    <>
                      <div className="flex flex-wrap items-center justify-between gap-2 pb-3 border-b" style={{ borderColor: "var(--border-subtle)" }}>
                        <div className="min-w-0">
                          <h3 className="m-0 text-base font-bold tabular-nums break-words [overflow-wrap:anywhere]">
                            {t("admin.reportDetailTitle")} · {selectedReport.id}
                          </h3>
                          <p className="m-0 text-xs tabular-nums break-words [overflow-wrap:anywhere]" style={{ color: "var(--text-sub)" }}>
                            {selectedReport.createdAt ?? ""}
                          </p>
                        </div>
                        <span
                          data-testid="selected-report-status"
                          data-status={selectedReport.status}
                          className="rounded-full px-3 py-1 text-xs font-bold border"
                          style={statusPillStyle(selectedReport.status)}
                        >
                          {selectedReport.status}
                        </span>
                      </div>

                      <dl className="grid grid-cols-1 sm:grid-cols-2 gap-3 m-0 text-xs">
                        <div className="rounded-2xl border p-3 flex flex-col gap-1 min-w-0" style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}>
                          <dt className="font-semibold uppercase" style={{ color: "var(--text-sub)" }}>{t("admin.reportTarget")}</dt>
                          <dd className="m-0 font-bold tabular-nums break-words [overflow-wrap:anywhere]">
                            {selectedReport.targetType}:{selectedReport.targetId}
                          </dd>
                        </div>
                        <div className="rounded-2xl border p-3 flex flex-col gap-1 min-w-0" style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}>
                          <dt className="font-semibold uppercase" style={{ color: "var(--text-sub)" }}>{t("admin.reportReason")}</dt>
                          <dd className="m-0 font-bold tabular-nums break-words [overflow-wrap:anywhere]">{selectedReport.reason}</dd>
                        </div>
                        <div className="rounded-2xl border p-3 flex flex-col gap-1 min-w-0" style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}>
                          <dt className="font-semibold uppercase" style={{ color: "var(--text-sub)" }}>{t("admin.reportReporter")}</dt>
                          <dd className="m-0 font-semibold tabular-nums break-words [overflow-wrap:anywhere]">{selectedReport.reporterId}</dd>
                        </div>
                        <div className="rounded-2xl border p-3 flex flex-col gap-1 min-w-0" style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}>
                          <dt className="font-semibold uppercase" style={{ color: "var(--text-sub)" }}>{t("admin.reportReviewedBy")}</dt>
                          <dd className="m-0 font-semibold tabular-nums break-words [overflow-wrap:anywhere]">
                            {selectedReport.reviewedBy ?? "—"}
                          </dd>
                        </div>
                      </dl>

                      {selectedReport.description && (
                        <div className="rounded-2xl border p-3 text-xs flex flex-col gap-1" style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}>
                          <span className="font-semibold uppercase" style={{ color: "var(--text-sub)" }}>{t("admin.reportDescription")}</span>
                          <p className="m-0 break-words [overflow-wrap:anywhere]">{selectedReport.description}</p>
                        </div>
                      )}

                      {selectedReport.resolutionNote && (
                        <div className="rounded-2xl border p-3 text-xs flex flex-col gap-1" style={{ backgroundColor: "var(--accent-soft)", borderColor: "var(--border-accent)", color: "var(--accent-ink)" }}>
                          <span className="font-semibold uppercase">{t("admin.reportResolutionNote")}</span>
                          <p className="m-0 break-words [overflow-wrap:anywhere]">{selectedReport.resolutionNote}</p>
                        </div>
                      )}

                      {selectedReport.status === "PENDING" && (
                        <div className="flex flex-col gap-3 pt-3 border-t" style={{ borderColor: "var(--border-subtle)" }}>
                          {isRetiredReportTargetType(selectedReport.targetType) && (
                            <p role="note" className="m-0 text-xs font-medium" style={{ color: "var(--score-amber)" }}>
                              {t("admin.reportRetiredHint")}
                            </p>
                          )}
                          <label className="flex flex-col gap-1.5 text-xs font-semibold">
                            <span style={{ color: "var(--text-sub)" }}>{t("admin.reportResolutionNote")}</span>
                            <Textarea
                              data-testid="report-resolution-note"
                              value={resolutionNote}
                              onChange={(event) => setResolutionNote(event.target.value)}
                              placeholder={t("admin.reportNotePlaceholder")}
                              rows={2}
                              disabled={resolving}
                            />
                          </label>
                          <div className="flex flex-wrap gap-2">
                            <Button
                              type="button"
                              variant="outline"
                              data-testid="report-dismiss-btn"
                              className="rounded-full"
                              disabled={resolving}
                              style={{
                                backgroundColor: "var(--surface-subtle)",
                                color: "var(--text-main)",
                                borderColor: "var(--border-strong)",
                              }}
                              onClick={() => void handleResolveReport("DISMISS")}
                            >
                              <CheckCircle2 size={14} aria-hidden="true" />
                              <span>{t("admin.reportDismiss")}</span>
                            </Button>
                            <Button
                              type="button"
                              variant="destructive"
                              data-testid="report-remove-btn"
                              className="rounded-full"
                              disabled={resolving || isRetiredReportTargetType(selectedReport.targetType)}
                              style={{
                                backgroundColor: "var(--danger)",
                                color: "#ffffff",
                              }}
                              onClick={() => void handleResolveReport("REMOVE_CONTENT")}
                            >
                              <Trash2 size={14} aria-hidden="true" />
                              <span>{t("admin.reportRemoveContent")}</span>
                            </Button>
                          </div>
                        </div>
                      )}
                    </>
                  )}
                </section>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Tab 2: Audit Logs */}
      {activeTab === "audit" && (
        <div className="flex flex-col gap-4 min-w-0" data-testid="admin-panel-audit">
          <div className="bento-shell">
            <form
              data-form="audit-filter"
              onSubmit={handleAuditFilterSubmit}
              className="bento-core p-4 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3 items-end min-w-0"
            >
              <label className="flex flex-col gap-1 text-xs font-semibold">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.auditActorFilter")}</span>
                <Input
                  data-testid="audit-filter-actor"
                  value={auditActorInput}
                  onChange={(event) => setAuditActorInput(event.target.value)}
                  placeholder="admin-1"
                />
              </label>
              <label className="flex flex-col gap-1 text-xs font-semibold">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.auditTargetTypeFilter")}</span>
                <Input
                  data-testid="audit-filter-target-type"
                  value={auditTargetTypeInput}
                  onChange={(event) => setAuditTargetTypeInput(event.target.value)}
                  placeholder="REPORT / ACCOUNT"
                />
              </label>
              <label className="flex flex-col gap-1 text-xs font-semibold">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.auditTargetIdFilter")}</span>
                <Input
                  data-testid="audit-filter-target-id"
                  value={auditTargetIdInput}
                  onChange={(event) => setAuditTargetIdInput(event.target.value)}
                  placeholder="rep-1 / user-2"
                />
              </label>
              <label className="flex flex-col gap-1 text-xs font-semibold">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.auditActionFilter")}</span>
                <Input
                  data-testid="audit-filter-action"
                  value={auditActionInput}
                  onChange={(event) => setAuditActionInput(event.target.value)}
                  placeholder="ACCOUNT_BAN"
                />
              </label>
              <div className="sm:col-span-2 lg:col-span-4 flex flex-wrap gap-2">
                <Button
                  type="submit"
                  data-testid="audit-filter-submit"
                  className="rounded-full"
                  style={{
                    backgroundColor: "var(--accent)",
                    color: "var(--accent-fg)",
                  }}
                >
                  {t("admin.auditApplyFilter")}
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  data-testid="audit-filter-clear"
                  className="rounded-full"
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    color: "var(--text-main)",
                    borderColor: "var(--border-strong)",
                  }}
                  onClick={handleClearAuditFilters}
                >
                  {t("admin.auditClearFilter")}
                </Button>
              </div>
            </form>
          </div>

          <div className="flex flex-col gap-2.5 min-w-0">
            {auditLoading ? (
              <p role="status" className="text-xs px-3 py-2 rounded-full inline-flex self-start" style={{ backgroundColor: "var(--surface-subtle)", color: "var(--text-sub)" }}>
                {t("admin.loadingOverview")}
              </p>
            ) : auditLogs.length === 0 ? (
              <div className="bento-shell">
                <div className="bento-core p-5 text-sm text-center" style={{ color: "var(--text-sub)" }}>
                  {t("admin.auditEmpty")}
                </div>
              </div>
            ) : (
              auditLogs.map((log) => (
                <div key={log.id} className="bento-shell">
                  <article
                    data-testid={`audit-row-${log.id}`}
                    className="bento-core p-3.5 flex flex-col gap-1.5 text-xs min-w-0"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="font-bold tabular-nums break-words [overflow-wrap:anywhere]">
                        {log.action} · {log.targetType}:{log.targetId}
                      </span>
                      <span
                        className="rounded-full px-2.5 py-0.5 text-[11px] font-bold border"
                        style={statusPillStyle(log.outcome)}
                      >
                        {log.outcome}
                      </span>
                    </div>
                    <div className="flex flex-wrap gap-x-4 gap-y-1 tabular-nums" style={{ color: "var(--text-sub)" }}>
                      <span>actor={log.actorId}</span>
                      <span>service={log.sourceService}</span>
                      <span>{log.occurredAt}</span>
                    </div>
                    {(log.reason || log.detail) && (
                      <p className="m-0 break-words [overflow-wrap:anywhere]" style={{ color: "var(--text-main)" }}>
                        {[log.reason, log.detail].filter(Boolean).join(" · ")}
                      </p>
                    )}
                  </article>
                </div>
              ))
            )}
            <AdminPaginationBar
              testIdPrefix="audit"
              page={auditPage}
              totalPages={auditTotalPages}
              totalElements={auditTotalElements}
              last={auditLast}
              loading={auditLoading}
              onPageChange={setAuditPage}
              t={t}
            />
          </div>
        </div>
      )}

      {/* Tab 3: Account Controls */}
      {activeTab === "accounts" && (
        <div className="bento-shell" data-testid="admin-panel-accounts">
          <section className="bento-core p-4 sm:p-5 flex flex-col gap-4 min-w-0">
            <div className="flex flex-col gap-1">
              <h2 className="m-0 text-base font-bold">{t("admin.accountTitle")}</h2>
              <p className="m-0 text-xs break-words [overflow-wrap:anywhere]" style={{ color: "var(--text-sub)" }}>
                {t("admin.accountHint")}
              </p>
            </div>

            <form
              data-form="account-status"
              onSubmit={(event) => event.preventDefault()}
              className="flex flex-col gap-3 max-w-xl"
            >
              <label className="flex flex-col gap-1.5 text-xs font-semibold">
                <span style={{ color: "var(--text-sub)" }}>{t("admin.accountIdLabel")}</span>
                <Input
                  data-testid="account-id-input"
                  value={targetAccountId}
                  onChange={(event) => setTargetAccountId(event.target.value)}
                  placeholder={t("admin.accountIdPlaceholder")}
                  disabled={accountSubmitting}
                />
              </label>

              <label className="flex flex-col gap-1.5 text-xs font-semibold">
                <div className="flex items-center justify-between gap-2">
                  <span style={{ color: "var(--text-sub)" }}>{t("admin.accountReasonLabel")}</span>
                  <span className="tabular-nums" style={{ color: "var(--text-sub)" }}>
                    {accountReason.trim().length}/{ACCOUNT_REASON_MAX_LENGTH}
                  </span>
                </div>
                <Textarea
                  data-testid="account-reason-input"
                  value={accountReason}
                  onChange={(event) => setAccountReason(event.target.value)}
                  placeholder={t("admin.accountReasonPlaceholder")}
                  rows={3}
                  disabled={accountSubmitting}
                />
              </label>

              <div className="flex flex-wrap gap-2.5 pt-1">
                <Button
                  type="button"
                  variant="destructive"
                  data-testid="account-ban-btn"
                  className="rounded-full"
                  disabled={accountSubmitting}
                  style={{
                    backgroundColor: "var(--danger)",
                    color: "#ffffff",
                  }}
                  onClick={() => void handleAccountAction("ban")}
                >
                  <UserX size={14} aria-hidden="true" />
                  <span>{t("admin.accountBanBtn")}</span>
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  data-testid="account-unban-btn"
                  className="rounded-full"
                  disabled={accountSubmitting}
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    color: "var(--text-main)",
                    borderColor: "var(--border-strong)",
                  }}
                  onClick={() => void handleAccountAction("unban")}
                >
                  <UserCheck size={14} aria-hidden="true" />
                  <span>{t("admin.accountUnbanBtn")}</span>
                </Button>
              </div>
            </form>
          </section>
        </div>
      )}
    </div>
  );
}

export function AdminDashboard() {
  const social = useSocial();
  const { t } = safeLocale(social);
  const access = useSystemAdminAccess();

  if (access.loading) {
    return (
      <p
        role="status"
        data-testid="admin-loading-access"
        className="text-xs px-3 py-2 rounded-full inline-flex"
        style={{ backgroundColor: "var(--surface-subtle)", color: "var(--text-sub)" }}
      >
        {t("admin.loadingAccess")}
      </p>
    );
  }

  if (access.error) {
    return (
      <div className="bento-shell">
        <div
          role="alert"
          data-testid="admin-access-error"
          className="bento-core p-4 flex flex-wrap items-center justify-between gap-3"
        >
          <span className="text-sm break-words [overflow-wrap:anywhere]">{access.error}</span>
          <Button
            type="button"
            variant="secondary"
            className="rounded-full"
            style={{
              backgroundColor: "var(--surface-subtle)",
              color: "var(--text-main)",
              borderColor: "var(--border-strong)",
            }}
            onClick={access.retry}
          >
            <RefreshCw size={14} aria-hidden="true" />
            <span>{t("admin.retry")}</span>
          </Button>
        </div>
      </div>
    );
  }

  if (!access.authorized) {
    return (
      <div
        role="alert"
        data-testid="admin-access-denied"
        className="rounded-2xl border px-4 py-3 text-sm font-semibold break-words [overflow-wrap:anywhere]"
        style={{
          backgroundColor: "var(--surface-subtle)",
          borderColor: "var(--danger)",
          color: "var(--danger)",
        }}
      >
        {t("admin.accessDenied")}
      </div>
    );
  }

  return <AdminDashboardContent key={access.version} version={access.version} />;
}
