"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import {
  BadgeCheck,
  Plus,
  Search,
  ShieldCheck,
  Store,
  Users,
} from "lucide-react";
import "@/app/pages/fanpage.css";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  listFanpages,
  listMyFollowedFanpages,
  listMyManagedFanpages,
  listMyVerifications,
} from "@/lib/fanpage-api";
import {
  mapFanpageError,
  type FanpageDto,
  type VerificationDto,
  type VerificationStatus,
} from "@/lib/fanpage-contract";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import { categoryLabel } from "@/lib/place-contract";
import { FanpageCreateDialog } from "./fanpage-create-dialog";
import { useSocial } from "./social-provider";
import { useSystemAdminAccess } from "./system-admin-access";

type HubTab = "discover" | "managed" | "followed" | "verifications";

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

function statusLabel(
  status: VerificationStatus,
  t: (key: CopyKey) => string,
): string {
  switch (status) {
    case "APPROVED":
      return t("fanpage.statusApproved");
    case "REJECTED":
      return t("fanpage.statusRejected");
    case "CONFLICT":
      return t("fanpage.statusConflict");
    default:
      return t("fanpage.statusPending");
  }
}

export function FanpageHub() {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const { authorized: isSystemAdmin } = useSystemAdminAccess();

  const [activeTab, setActiveTab] = useState<HubTab>("discover");
  const [searchInput, setSearchInput] = useState("");
  const [searchQuery, setSearchQuery] = useState("");
  const [discoverItems, setDiscoverItems] = useState<FanpageDto[]>([]);
  const [managedItems, setManagedItems] = useState<FanpageDto[]>([]);
  const [followedItems, setFollowedItems] = useState<FanpageDto[]>([]);
  const [verifications, setVerifications] = useState<VerificationDto[]>([]);
  const [loading, setLoading] = useState(false);
  const [errorCause, setErrorCause] = useState<{ cause: unknown } | null>(null);
  const [createOpen, setCreateOpen] = useState(false);

  useEffect(() => {
    let alive = true;
    const load = async () => {
      await Promise.resolve();
      if (!alive) return;
      setLoading(true);
      setErrorCause(null);
      try {
        if (activeTab === "discover") {
          const res = await listFanpages({ name: searchQuery || undefined, page: 0, size: 20 });
          if (alive) setDiscoverItems(res.content);
        } else if (activeTab === "managed") {
          const res = await listMyManagedFanpages(0, 20);
          if (alive) setManagedItems(res.content);
        } else if (activeTab === "followed") {
          const res = await listMyFollowedFanpages(0, 20);
          if (alive) setFollowedItems(res.content);
        } else {
          const res = await listMyVerifications(0, 20);
          if (alive) setVerifications(res.content);
        }
      } catch (cause) {
        if (alive) setErrorCause({ cause });
      } finally {
        if (alive) setLoading(false);
      }
    };
    void load();
    return () => {
      alive = false;
    };
  }, [activeTab, searchQuery]);

  const error = errorCause
    ? mapFanpageError(errorCause.cause, "general", locale)
    : "";

  function handleSearchSubmit(event: FormEvent) {
    event.preventDefault();
    setActiveTab("discover");
    setSearchQuery(searchInput.trim());
  }

  const displayedPages =
    activeTab === "discover"
      ? discoverItems
      : activeTab === "managed"
        ? managedItems
        : followedItems;

  const tabs: { id: HubTab; label: string }[] = [
    { id: "discover", label: t("fanpage.tabDiscover") },
    { id: "managed", label: t("fanpage.tabManaged") },
    { id: "followed", label: t("fanpage.tabFollowed") },
    { id: "verifications", label: t("fanpage.tabVerifications") },
  ];

  return (
    <div className="flex flex-col gap-4 min-w-0">
      <div className="bento-shell">
        <section className="bento-core p-4 sm:p-5 flex flex-col gap-4">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="flex flex-col gap-1 min-w-0">
              <p
                className="m-0 text-sm fanpage-wrap"
                style={{ color: "var(--text-sub)" }}
              >
                {t("fanpage.hubSubtitle")}
              </p>
            </div>
            <div className="flex flex-wrap items-center gap-2 shrink-0">
              {isSystemAdmin && (
                <Link
                  href="/pages/verifications/admin"
                  data-testid="fanpage-hub-admin-link"
                  className="inline-flex items-center gap-1.5 rounded-full px-3.5 h-9 text-xs font-semibold border no-underline"
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    borderColor: "var(--border-accent)",
                    color: "var(--accent-ink)",
                  }}
                >
                  <ShieldCheck size={14} aria-hidden="true" />
                  <span>{t("fanpage.adminShortcut")}</span>
                </Link>
              )}
              <Button
                type="button"
                data-testid="fanpage-open-create"
                className="rounded-full"
                onClick={() => setCreateOpen(true)}
                style={{
                  backgroundColor: "var(--accent)",
                  color: "var(--accent-fg)",
                }}
              >
                <Plus size={15} aria-hidden="true" />
                <span>{t("fanpage.createButton")}</span>
              </Button>
            </div>
          </div>

          <form
            data-form="fanpage-search"
            onSubmit={handleSearchSubmit}
            className="flex flex-wrap sm:flex-nowrap items-center gap-2"
          >
            <label htmlFor="fanpage-search-input" className="sr-only">
              {t("fanpage.searchPlaceholder")}
            </label>
            <div className="relative flex-1 min-w-[180px]">
              <Input
                id="fanpage-search-input"
                type="search"
                value={searchInput}
                onChange={(event) => setSearchInput(event.target.value)}
                placeholder={t("fanpage.searchPlaceholder")}
                className="fanpage-input"
              />
            </div>
            <Button
              type="submit"
              variant="secondary"
              className="rounded-full shrink-0"
            >
              <Search size={14} aria-hidden="true" />
              <span>{t("fanpage.searchSubmit")}</span>
            </Button>
            {searchQuery && (
              <Button
                type="button"
                variant="ghost"
                className="rounded-full shrink-0"
                onClick={() => {
                  setSearchInput("");
                  setSearchQuery("");
                }}
              >
                {t("fanpage.searchClear")}
              </Button>
            )}
          </form>

          <div
            role="tablist"
            aria-label={t("nav.pages")}
            className="fanpage-tabs"
          >
            {tabs.map((tab) => (
              <button
                key={tab.id}
                type="button"
                role="tab"
                data-tab={tab.id}
                aria-selected={activeTab === tab.id}
                className="fanpage-tab-btn"
                onClick={() => setActiveTab(tab.id)}
              >
                {tab.label}
              </button>
            ))}
          </div>
        </section>
      </div>

      {error && (
        <div role="alert" className="fanpage-alert fanpage-wrap">
          {error}
        </div>
      )}

      {loading && (
        <p
          role="status"
          className="text-xs px-3 py-2 rounded-full inline-flex self-start"
          style={{
            backgroundColor: "var(--surface-subtle)",
            color: "var(--text-sub)",
          }}
        >
          {t("fanpage.loading")}
        </p>
      )}

      {activeTab !== "verifications" ? (
        displayedPages.length === 0 && !loading ? (
          <div className="bento-shell">
            <div
              className="bento-core p-6 text-center text-sm"
              style={{ color: "var(--text-sub)" }}
            >
              {activeTab === "discover"
                ? t("fanpage.emptyDiscover")
                : activeTab === "managed"
                  ? t("fanpage.emptyManaged")
                  : t("fanpage.emptyFollowed")}
            </div>
          </div>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-4 min-w-0">
            {displayedPages.map((page) => (
              <div key={page.id} className="bento-shell">
                <article
                  data-testid="fanpage-card"
                  className="bento-core p-4 flex flex-col justify-between gap-3 h-full"
                >
                  <div className="flex items-start justify-between gap-3 min-w-0">
                    <div className="flex items-start gap-3 min-w-0">
                      <span
                        className="w-10 h-10 rounded-2xl flex items-center justify-center shrink-0 font-bold text-sm"
                        style={{
                          backgroundColor: "var(--accent-soft)",
                          color: "var(--accent-ink)",
                        }}
                        aria-hidden="true"
                      >
                        <Store size={18} />
                      </span>
                      <div className="min-w-0">
                        <Link
                          href={`/pages/${encodeURIComponent(page.id)}`}
                          className="text-base font-bold no-underline fanpage-wrap block"
                          style={{ color: "var(--text-main)" }}
                        >
                          {page.name}
                        </Link>
                        {page.category && (
                          <span
                            className="inline-block text-xs font-medium mt-0.5"
                            style={{ color: "var(--text-sub)" }}
                          >
                            {categoryLabel(page.category)}
                          </span>
                        )}
                      </div>
                    </div>
                    {page.verified && (
                      <span
                        data-testid="fanpage-verified-badge"
                        data-status="VERIFIED"
                        className="fanpage-status-pill shrink-0"
                      >
                        <BadgeCheck size={13} aria-hidden="true" />
                        {t("fanpage.officialBadge")}
                      </span>
                    )}
                  </div>

                  {page.description && (
                    <p
                      className="m-0 text-sm fanpage-wrap line-clamp-2"
                      style={{ color: "var(--text-sub)" }}
                    >
                      {page.description}
                    </p>
                  )}

                  <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
                    <span
                      className="inline-flex items-center gap-1.5 text-xs font-semibold tabular-nums"
                      style={{ color: "var(--text-sub)" }}
                    >
                      <Users size={13} aria-hidden="true" />
                      {t("fanpage.followersCount", { count: page.followerCount })}
                    </span>
                    <Link
                      href={`/pages/${encodeURIComponent(page.id)}`}
                      className="inline-flex items-center rounded-full px-3 py-1 text-xs font-semibold no-underline"
                      style={{
                        backgroundColor: "var(--accent-soft)",
                        color: "var(--accent-ink)",
                      }}
                    >
                      {t("fanpage.viewDetail")}
                    </Link>
                  </div>
                </article>
              </div>
            ))}
          </div>
        )
      ) : verifications.length === 0 && !loading ? (
        <div className="bento-shell">
          <div
            className="bento-core p-6 text-center text-sm"
            style={{ color: "var(--text-sub)" }}
          >
            {t("fanpage.emptyVerifications")}
          </div>
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4 min-w-0">
          {verifications.map((item) => (
            <div key={item.id} className="bento-shell">
              <article className="bento-core p-4 flex flex-col gap-2.5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <Link
                    href={`/pages/${encodeURIComponent(item.fanpageId)}`}
                    className="text-sm font-bold no-underline fanpage-wrap"
                    style={{ color: "var(--text-main)" }}
                  >
                    {item.fanpageId}
                  </Link>
                  <span
                    className="fanpage-status-pill"
                    data-status={item.status}
                  >
                    {statusLabel(item.status, t)}
                  </span>
                </div>
                <p
                  className="m-0 text-xs fanpage-wrap tabular-nums"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("fanpage.verifyCardMeta", { placeId: item.placeId, count: item.evidenceMediaIds.length })}
                </p>
                {item.rejectionReason && (
                  <p className="m-0 text-xs fanpage-wrap" style={{ color: "var(--danger)" }}>
                    {item.rejectionReason}
                  </p>
                )}
              </article>
            </div>
          ))}
        </div>
      )}

      <FanpageCreateDialog
        open={createOpen}
        onOpenChange={setCreateOpen}
        onCreated={(created) => {
          setDiscoverItems((prev) => [created, ...prev.filter((p) => p.id !== created.id)]);
          setManagedItems((prev) => [created, ...prev.filter((p) => p.id !== created.id)]);
        }}
      />
    </div>
  );
}
