"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { ArrowLeft, Ban, Flag, MapPin, RefreshCw, UserPlus, UsersRound } from "lucide-react";
import { useSocial } from "@/components/social-provider";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import type { MembershipStatus, Outing } from "@/lib/outings-contract";
import type { Person } from "@/lib/types";
import { OutingBallot } from "./outing-ballot";
import { CriteriaSummary, formatOutingDate, purposeLabel } from "./outing-criteria";
import { OutingMembership } from "./outing-membership";
import { OutingRoundForm } from "./outing-round-form";
import { LoadingPanel } from "./outing-shared";
import { useOuting, type MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

function rsvpStatusLabel(status: MembershipStatus, locale: Locale): string {
  const isEn = locale === "en";
  switch (status) {
    case "joined":
      return isEn ? "Joined" : "Đã tham gia";
    case "invited":
      return isEn ? "Invited" : "Đã mời";
    case "declined":
      return isEn ? "Declined" : "Đã từ chối";
    case "withdrawn":
      return isEn ? "Left" : "Đã rời nhóm";
    default:
      return status;
  }
}

function OutingStats({
  outing,
  people,
  selfId,
  locale,
}: {
  outing: Outing;
  people: Person[];
  selfId: string;
  locale: Locale;
}) {
  const isEn = locale === "en";
  const participants = outing.participants ?? [];
  const nameById = new Map(people.map((person) => [person.id, person.name]));
  return (
    <section className={styles.panel} aria-labelledby="outing-stats">
      <div className={styles.sectionTitle}>
        <UsersRound size={20} aria-hidden="true" />
        <h2 id="outing-stats">{isEn ? "Members" : "Thành viên"}</h2>
      </div>
      <dl className={styles.groupStats}>
        <div><dt>{isEn ? "Invited" : "Được mời"}</dt><dd>{outing.invitedCount}</dd></div>
        <div><dt>{isEn ? "Joined" : "Tham gia"}</dt><dd>{outing.joinedCount}</dd></div>
        <div><dt>{isEn ? "Taste consented" : "Đồng ý dùng gu"}</dt><dd>{outing.consentedCount}</dd></div>
      </dl>
      {participants.length > 0 && (
        <ul
          data-testid="outing-participants-roster"
          className="m-0 mt-3 p-0 list-none flex flex-col gap-1.5 border-t pt-3"
          style={{ borderColor: "var(--border-subtle)" }}
        >
          {participants.map((member) => {
            const isSelf = member.userId === selfId;
            const resolved = nameById.get(member.userId);
            const displayName = isSelf
              ? (resolved ? `${resolved} (${isEn ? "You" : "Bạn"})` : (isEn ? "You" : "Bạn"))
              : (resolved || (isEn ? `Member #${member.userId.slice(0, 6)}` : `Thành viên #${member.userId.slice(0, 6)}`));
            return (
              <li
                key={member.userId}
                data-participant-status={member.status}
                className="flex items-center justify-between gap-2 text-xs"
              >
                <span className="truncate font-medium" style={{ color: "var(--text-main)" }}>
                  {displayName}
                </span>
                <span className={styles.badge}>{rsvpStatusLabel(member.status, locale)}</span>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}

function OwnerOutingControls({
  outing,
  people,
  friends,
  busy,
  mutate,
  locale,
}: {
  outing: Outing;
  people: Person[];
  friends: string[];
  busy: boolean;
  mutate: MutateOuting;
  locale: Locale;
}) {
  const isEn = locale === "en";
  const [inviteOpen, setInviteOpen] = useState(false);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [confirmCancel, setConfirmCancel] = useState(false);

  const existingIds = new Set([
    outing.creatorId,
    ...(outing.participants ?? []).map((item) => item.userId),
  ]);
  const friendSet = new Set(friends);
  const availableFriends = people.filter(
    (person) => friendSet.has(person.id) && !existingIds.has(person.id),
  );

  function submitInvitees(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!selectedIds.length) return;
    void mutate(
      () => outingsApi.addInvitees(outing.id, selectedIds),
      isEn ? "Additional friends invited." : "Đã mời thêm bạn bè vào cuộc hẹn.",
    ).then((ok) => {
      if (ok) {
        setSelectedIds([]);
        setInviteOpen(false);
      }
    });
  }

  return (
    <section className={styles.panel} aria-labelledby="owner-controls-title" data-testid="outing-owner-controls">
      <div className={styles.sectionTitle}>
        <UserPlus size={20} aria-hidden="true" />
        <h2 id="owner-controls-title">{isEn ? "Organizer controls" : "Quản lý cuộc hẹn"}</h2>
      </div>
      <div className={styles.stack}>
        {!inviteOpen ? (
          <button
            type="button"
            className={styles.button}
            data-testid="outing-add-invitees-toggle"
            disabled={busy || availableFriends.length === 0}
            onClick={() => setInviteOpen(true)}
          >
            <UserPlus size={15} aria-hidden="true" />
            {availableFriends.length > 0
              ? (isEn ? "Invite more friends" : "Mời thêm bạn bè")
              : (isEn ? "All friends already invited" : "Đã mời hết bạn bè")}
          </button>
        ) : (
          <form onSubmit={submitInvitees} className={styles.stack} data-testid="outing-add-invitees-form">
            <div className={styles.friendList}>
              {availableFriends.map((friend) => (
                <label key={friend.id} className={styles.checkRow}>
                  <input
                    type="checkbox"
                    disabled={busy}
                    checked={selectedIds.includes(friend.id)}
                    onChange={(event) => {
                      const checked = event.target.checked;
                      setSelectedIds((curr) =>
                        checked ? [...curr, friend.id] : curr.filter((id) => id !== friend.id),
                      );
                    }}
                  />
                  {friend.name}
                </label>
              ))}
            </div>
            <div className={styles.actions}>
              <button
                type="submit"
                className={styles.primary}
                data-testid="outing-add-invitees-submit"
                disabled={busy || selectedIds.length === 0}
              >
                {isEn ? "Send invites" : "Gửi lời mời"}
              </button>
              <button
                type="button"
                className={styles.textButton}
                disabled={busy}
                onClick={() => {
                  setInviteOpen(false);
                  setSelectedIds([]);
                }}
              >
                {isEn ? "Cancel" : "Hủy"}
              </button>
            </div>
          </form>
        )}

        {!confirmCancel ? (
          <button
            type="button"
            className={styles.textButton}
            data-testid="outing-cancel-trigger"
            disabled={busy}
            style={{ color: "var(--danger)" }}
            onClick={() => setConfirmCancel(true)}
          >
            <Ban size={15} aria-hidden="true" /> {isEn ? "Cancel outing" : "Hủy cuộc hẹn"}
          </button>
        ) : (
          <div className={styles.notice} data-testid="outing-cancel-confirm-box">
            <p>
              {isEn
                ? "Cancel this outing? Members will no longer be able to join or vote."
                : "Bạn chắc chắn muốn hủy cuộc hẹn này? Mọi người sẽ không thể tiếp tục tham gia hay bình chọn."}
            </p>
            <div className={styles.actions}>
              <button
                type="button"
                className={styles.button}
                disabled={busy}
                onClick={() => setConfirmCancel(false)}
              >
                {isEn ? "Keep outing" : "Giữ lại"}
              </button>
              <button
                type="button"
                className={styles.primary}
                data-testid="outing-cancel-confirm"
                disabled={busy}
                style={{ backgroundColor: "var(--danger)", color: "var(--danger-hover-text)" }}
                onClick={() =>
                  void mutate(
                    () => outingsApi.cancel(outing.id),
                    isEn ? "Outing cancelled." : "Đã hủy cuộc hẹn.",
                  ).then((ok) => {
                    if (ok) setConfirmCancel(false);
                  })
                }
              >
                {isEn ? "Confirm cancel" : "Xác nhận hủy"}
              </button>
            </div>
          </div>
        )}
      </div>
    </section>
  );
}

function OutingDetailContent({ id, accountId }: { id: string; accountId: string }) {
  const { locale: rawLocale, people = [], friends = [], ensureProfiles } = useSocial();
  const locale: Locale = rawLocale === "en" ? "en" : "vi";
  const isEn = locale === "en";
  const { outing, notice, loadError, busy, refresh, mutate } = useOuting(id, locale);
  const participantIdsKey = (outing?.participants ?? []).map((item) => item.userId).join(",");

  useEffect(() => {
    if (!participantIdsKey || typeof ensureProfiles !== "function") return;
    const ids = participantIdsKey.split(",").filter(Boolean);
    if (ids.length) void ensureProfiles(ids).catch(() => {});
  }, [participantIdsKey, ensureProfiles]);

  const owner = outing?.creatorId === accountId;
  const round = outing?.round;
  const joined = outing?.memberStatus === "joined";
  const isCancelled = Boolean(outing?.cancelled);
  const canOpenRound = owner && !isCancelled && round?.status !== "finalized";
  const canManageOuting = owner && !isCancelled && round?.status !== "finalized";
  const membership = outing && !isCancelled && (
    <OutingMembership
      key={JSON.stringify([outing.memberStatus, outing.useTasteProfile, outing.preferences])}
      outing={outing}
      owner={owner}
      busy={busy}
      mutate={mutate}
      locale={locale}
    />
  );

  return (
    <section className={styles.page} aria-labelledby="outing-title" lang={locale}>
      <div className={styles.toolbar}>
        <Link href="/outings" className={styles.textButton}>
          <ArrowLeft size={16} aria-hidden="true" /> {isEn ? "Your outings" : "Cuộc hẹn của bạn"}
        </Link>
        {outing && (
          <button type="button" className={styles.button} disabled={busy} onClick={() => void refresh()}>
            <RefreshCw size={15} aria-hidden="true" /> {isEn ? "Refresh" : "Làm mới"}
          </button>
        )}
      </div>
      <header className={styles.hero}>
        <span className={styles.heroIcon}><MapPin size={26} aria-hidden="true" /></span>
        <div>
          <h1 id="outing-title">
            {outing
              ? purposeLabel(outing.criteria.purpose, locale)
              : (isEn ? "Outing details" : "Chi tiết cuộc hẹn")}
          </h1>
          {outing && (
            <p>
              {outing.criteria.area} ·{" "}
              <time dateTime={outing.criteria.scheduledAt}>
                {formatOutingDate(outing.criteria.scheduledAt, locale)}
              </time>
            </p>
          )}
        </div>
      </header>
      {loadError && (
        <div className={styles.notice}>
          <p className={styles.error} role="alert">{loadError}</p>
          {!outing && (
            <button type="button" className={styles.button} onClick={() => void refresh()}>
              {isEn ? "Retry" : "Thử lại"}
            </button>
          )}
        </div>
      )}
      {!outing && !loadError && <LoadingPanel label={isEn ? "Loading outing…" : "Đang tải cuộc hẹn…"} />}
      <div className={styles.live} aria-live="polite">{notice && !notice.error && <p className={styles.notice}>{notice.text}</p>}</div>
      {notice?.error && <p className={styles.error} role="alert">{notice.text}</p>}
      {outing && isCancelled && (
        <div className={styles.notice} role="status" data-testid="outing-cancelled-banner">
          {isEn
            ? "This outing has been cancelled by its creator."
            : "Cuộc hẹn này đã được người tạo hủy."}
        </div>
      )}
      {outing && (
        <div className={styles.detailLayout}>
          <div className={styles.stack}>
            {!joined && membership}
            {outing.shortage && <p className={styles.notice} role="status">{outing.shortage}</p>}
            {round && (
              <OutingBallot
                key={round.number}
                id={id}
                round={round}
                isJoined={joined}
                busy={busy || isCancelled}
                mutate={mutate}
                locale={locale}
              />
            )}
            {!round && !isCancelled && joined && !owner && (
              <div className={styles.panel} role="status">
                {isEn
                  ? "Waiting for the organizer to open voting."
                  : "Đang chờ người tạo mở bình chọn."}
              </div>
            )}
            {canOpenRound && (
              <OutingRoundForm
                key={JSON.stringify([round?.number, outing.criteria])}
                outing={outing}
                busy={busy}
                mutate={mutate}
                locale={locale}
              />
            )}
          </div>
          <aside className={styles.stack} aria-label={isEn ? "Group info" : "Thông tin nhóm"}>
            <section className={styles.panel} aria-labelledby="outing-criteria">
              <div className={styles.sectionTitle}>
                <Flag size={20} aria-hidden="true" />
                <h2 id="outing-criteria">{isEn ? "Outing criteria" : "Tiêu chí cuộc hẹn"}</h2>
              </div>
              <CriteriaSummary criteria={outing.criteria} locale={locale} />
            </section>
            <OutingStats outing={outing} people={people} selfId={accountId} locale={locale} />
            {canManageOuting && (
              <OwnerOutingControls
                outing={outing}
                people={people}
                friends={friends}
                busy={busy}
                mutate={mutate}
                locale={locale}
              />
            )}
            {joined && !isCancelled && round?.status !== "finalized" && membership}
          </aside>
        </div>
      )}
    </section>
  );
}

export function OutingDetail({ id }: { id: string }) {
  const { session } = useSocial();
  if (!session) return null;
  return <OutingDetailContent key={`${session.accountId}/${id}`} id={id} accountId={session.accountId} />;
}
