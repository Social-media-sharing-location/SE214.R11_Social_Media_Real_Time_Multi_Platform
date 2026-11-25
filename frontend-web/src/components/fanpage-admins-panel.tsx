"use client";

import { useState, type FormEvent } from "react";
import {
  Crown,
  Search,
  Shield,
  Trash2,
  UserPlus,
} from "lucide-react";
import "@/app/pages/fanpage.css";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import type { ProfileDto } from "@/lib/backend";
import {
  addOrUpdateFanpageAdmin,
  removeFanpageAdmin,
  searchUsers,
} from "@/lib/fanpage-api";
import {
  ASSIGNABLE_ADMIN_ROLES,
  mapFanpageError,
  validateAddAdminInput,
  type AssignableAdminRole,
  type FanpageDto,
  type PageAdminDto,
} from "@/lib/fanpage-contract";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import { useSocial } from "./social-provider";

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

export function FanpageAdminsPanel({
  page,
  isOwner,
}: {
  page: FanpageDto;
  isOwner: boolean;
}) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);

  const [userQuery, setUserQuery] = useState("");
  const [searchResults, setSearchResults] = useState<ProfileDto[]>([]);
  const [userId, setUserId] = useState("");
  const [role, setRole] = useState<AssignableAdminRole>("EDITOR");
  const [sessionAdmins, setSessionAdmins] = useState<PageAdminDto[]>([]);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");

  async function handleSearchUsers() {
    setError("");
    if (!userQuery.trim()) {
      setSearchResults([]);
      return;
    }
    try {
      const res = await searchUsers(userQuery.trim(), 0, 10);
      setSearchResults(
        (res.content ?? []).filter((user) => user.id !== page.ownerId),
      );
    } catch (cause) {
      setError(mapFanpageError(cause, "general", locale));
    }
  }

  async function handleAssign(event: FormEvent) {
    event.preventDefault();
    setError("");
    setNotice("");
    const trimmedUserId = userId.trim();
    const validation = validateAddAdminInput(trimmedUserId, role, locale);
    if (validation) {
      setError(validation);
      return;
    }
    if (trimmedUserId === page.ownerId) {
      setError(t("fanpage.adminsAntiEscalation"));
      return;
    }
    setPending(true);
    try {
      const saved = await addOrUpdateFanpageAdmin(page.id, {
        userId: trimmedUserId,
        role,
      });
      setSessionAdmins((prev) => [
        saved,
        ...prev.filter((item) => item.userId !== saved.userId),
      ]);
      setNotice(
        t("fanpage.adminsAddedOk", {
          role: saved.role,
          userId: saved.userId,
        }),
      );
    } catch (cause) {
      setError(mapFanpageError(cause, "manage_admins", locale));
    } finally {
      setPending(false);
    }
  }

  async function handleRemove(targetUserId: string) {
    setError("");
    setNotice("");
    const trimmed = targetUserId.trim();
    if (!trimmed) {
      setError(
        locale === "en"
          ? "Please enter a user ID to remove."
          : "Vui lòng nhập mã người dùng cần gỡ quyền.",
      );
      return;
    }
    if (trimmed === page.ownerId) {
      setError(t("fanpage.adminsAntiEscalation"));
      return;
    }
    setPending(true);
    try {
      await removeFanpageAdmin(page.id, trimmed);
      setSessionAdmins((prev) => prev.filter((item) => item.userId !== trimmed));
      setNotice(t("fanpage.adminsRemovedOk", { userId: trimmed }));
    } catch (cause) {
      setError(mapFanpageError(cause, "manage_admins", locale));
    } finally {
      setPending(false);
    }
  }

  return (
    <div className="bento-shell">
      <section className="bento-core p-4 sm:p-5 flex flex-col gap-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2
            className="m-0 text-base font-bold flex items-center gap-2"
            style={{ color: "var(--text-main)" }}
          >
            <Shield size={16} aria-hidden="true" />
            <span>{t("fanpage.adminsHeading")}</span>
          </h2>
        </div>

        {/* Immutable OWNER Row */}
        <div
          data-testid="fanpage-owner-row"
          className="rounded-2xl border p-3.5 flex flex-wrap items-center justify-between gap-2 min-w-0"
          style={{
            backgroundColor: "var(--surface-subtle)",
            borderColor: "var(--border-accent)",
          }}
        >
          <div className="flex items-center gap-2 min-w-0">
            <Crown size={15} className="shrink-0" style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
            <span className="text-sm font-bold fanpage-wrap tabular-nums">
              {page.ownerId}
            </span>
          </div>
          <span className="fanpage-status-pill" data-status="APPROVED">
            {t("fanpage.adminsOwnerBadge")}
          </span>
        </div>

        <p
          className="m-0 text-xs fanpage-wrap"
          style={{ color: "var(--text-sub)" }}
        >
          {t("fanpage.adminsAntiEscalation")}
        </p>

        {!isOwner ? (
          <div role="status" className="fanpage-status-banner fanpage-wrap">
            {t("fanpage.adminsOwnerOnlyNotice")}
          </div>
        ) : (
          <>
            {error && (
              <div role="alert" className="fanpage-alert fanpage-wrap">
                {error}
              </div>
            )}
            {notice && (
              <div role="status" className="fanpage-status-banner fanpage-wrap">
                {notice}
              </div>
            )}

            {/* User Search Picker */}
            <div className="flex flex-col gap-2">
              <label
                htmlFor="fanpage-admin-user-search"
                className="text-xs font-semibold uppercase tracking-wide"
                style={{ color: "var(--text-sub)" }}
              >
                {t("fanpage.adminsSearchLabel")}
              </label>
              <div className="flex flex-wrap sm:flex-nowrap gap-2">
                <Input
                  id="fanpage-admin-user-search"
                  value={userQuery}
                  onChange={(event) => setUserQuery(event.target.value)}
                  placeholder={t("fanpage.adminsSearchPlaceholder")}
                  className="fanpage-input flex-1"
                  disabled={pending}
                />
                <Button
                  type="button"
                  variant="secondary"
                  className="rounded-full shrink-0"
                  disabled={pending}
                  onClick={() => void handleSearchUsers()}
                >
                  <Search size={14} aria-hidden="true" />
                  <span>{t("fanpage.searchSubmit")}</span>
                </Button>
              </div>
              {searchResults.length > 0 && (
                <div className="flex flex-wrap gap-1.5">
                  {searchResults.map((user) => (
                    <button
                      key={user.id}
                      type="button"
                      onClick={() => setUserId(user.id)}
                      className="rounded-full px-3 py-1 text-xs font-semibold border cursor-pointer"
                      style={{
                        backgroundColor: "var(--surface-subtle)",
                        borderColor: "var(--border-subtle)",
                        color: "var(--text-main)",
                      }}
                    >
                      {user.fullName ? `${user.fullName} (${user.id})` : user.id}
                    </button>
                  ))}
                </div>
              )}
            </div>

            {/* Assign / Remove Form */}
            <form
              data-form="fanpage-admins"
              onSubmit={handleAssign}
              className="flex flex-col gap-3"
            >
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div className="flex flex-col gap-1.5">
                  <label
                    htmlFor="fanpage-admin-userid"
                    className="text-xs font-semibold uppercase tracking-wide"
                    style={{ color: "var(--text-sub)" }}
                  >
                    {t("fanpage.adminsUserIdLabel")}
                  </label>
                  <Input
                    id="fanpage-admin-userid"
                    data-testid="fanpage-admin-userid-input"
                    value={userId}
                    onChange={(event) => setUserId(event.target.value)}
                    placeholder="user-2"
                    className="fanpage-input"
                    disabled={pending}
                  />
                </div>

                <div className="flex flex-col gap-1.5">
                  <label
                    htmlFor="fanpage-admin-role"
                    className="text-xs font-semibold uppercase tracking-wide"
                    style={{ color: "var(--text-sub)" }}
                  >
                    {t("fanpage.adminsRoleLabel")}
                  </label>
                  <select
                    id="fanpage-admin-role"
                    data-testid="fanpage-admin-role-select"
                    value={role}
                    onChange={(event) =>
                      setRole(event.target.value as AssignableAdminRole)
                    }
                    className="fanpage-select"
                    disabled={pending}
                  >
                    {ASSIGNABLE_ADMIN_ROLES.map((assignableRole) => (
                      <option key={assignableRole} value={assignableRole}>
                        {assignableRole}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <Button
                  type="submit"
                  data-testid="fanpage-admin-assign-submit"
                  className="rounded-full"
                  disabled={pending}
                  style={{
                    backgroundColor: "var(--accent)",
                    color: "var(--accent-fg)",
                  }}
                >
                  <UserPlus size={14} aria-hidden="true" />
                  <span>{t("fanpage.adminsAddSubmit")}</span>
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  data-testid="fanpage-admin-remove-by-id"
                  className="rounded-full"
                  disabled={pending}
                  onClick={() => void handleRemove(userId)}
                >
                  <Trash2 size={14} aria-hidden="true" />
                  <span>{t("fanpage.adminsRemoveById")}</span>
                </Button>
              </div>
            </form>

            {/* Session-Managed Admins */}
            {sessionAdmins.length > 0 && (
              <div className="flex flex-col gap-2 pt-2 border-t" style={{ borderColor: "var(--border-subtle)" }}>
                <h3
                  className="m-0 text-xs font-bold uppercase tracking-wide"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("fanpage.adminsCurrentList")}
                </h3>
                {sessionAdmins.map((admin) => (
                  <div
                    key={admin.userId}
                    data-testid={`fanpage-admin-row-${admin.userId}`}
                    className="rounded-2xl border p-3 flex flex-wrap items-center justify-between gap-2 min-w-0"
                    style={{
                      backgroundColor: "var(--surface-subtle)",
                      borderColor: "var(--border-subtle)",
                    }}
                  >
                    <div className="flex items-center gap-2 min-w-0">
                      <span className="text-sm font-semibold tabular-nums fanpage-wrap">
                        {admin.userId}
                      </span>
                      <span className="fanpage-status-pill" data-status="PENDING">
                        {admin.role}
                      </span>
                    </div>
                    {admin.role !== "OWNER" && (
                      <Button
                        type="button"
                        variant="ghost"
                        size="sm"
                        data-testid={`fanpage-admin-remove-${admin.userId}`}
                        disabled={pending}
                        onClick={() => void handleRemove(admin.userId)}
                        style={{ color: "var(--danger)" }}
                      >
                        <Trash2 size={14} aria-hidden="true" />
                        <span>{t("fanpage.adminsRemove")}</span>
                      </Button>
                    )}
                  </div>
                ))}
              </div>
            )}
          </>
        )}
      </section>
    </div>
  );
}
