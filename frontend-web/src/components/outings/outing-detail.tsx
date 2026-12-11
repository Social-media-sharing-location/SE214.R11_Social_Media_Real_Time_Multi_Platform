"use client";

import Link from "next/link";
import { ArrowLeft, Flag, MapPin, RefreshCw, UsersRound } from "lucide-react";
import { useSocial } from "@/components/social-provider";
import type { Outing } from "@/lib/outings-contract";
import { OutingBallot } from "./outing-ballot";
import { CriteriaSummary, formatOutingDate, purposeLabel } from "./outing-criteria";
import { OutingMembership } from "./outing-membership";
import { OutingRoundForm } from "./outing-round-form";
import { LoadingPanel } from "./outing-shared";
import { useOuting } from "./use-outing";
import styles from "./outings.module.css";

function OutingStats({ outing }: { outing: Outing }) {
  return (
    <section className={styles.panel} aria-labelledby="outing-stats">
      <div className={styles.sectionTitle}><UsersRound size={20} aria-hidden="true" /><h2 id="outing-stats">Thành viên</h2></div>
      <dl className={styles.groupStats}>
        <div><dt>Được mời</dt><dd>{outing.invitedCount}</dd></div>
        <div><dt>Tham gia</dt><dd>{outing.joinedCount}</dd></div>
        <div><dt>Đồng ý dùng gu</dt><dd>{outing.consentedCount}</dd></div>
      </dl>
    </section>
  );
}

function OutingDetailContent({ id, accountId }: { id: string; accountId: string }) {
  const { outing, notice, loadError, busy, refresh, mutate } = useOuting(id);
  const owner = outing?.creatorId === accountId;
  const round = outing?.round;
  const joined = outing?.memberStatus === "joined";
  const canOpenRound = owner && round?.status !== "finalized";
  const membership = outing && (
    <OutingMembership key={JSON.stringify([outing.memberStatus, outing.useTasteProfile, outing.preferences])}
      outing={outing} owner={owner} busy={busy} mutate={mutate} />
  );

  return (
    <section className={styles.page} aria-labelledby="outing-title" lang="vi">
      <div className={styles.toolbar}>
        <Link href="/outings" className={styles.textButton}><ArrowLeft size={16} aria-hidden="true" /> Cuộc hẹn của bạn</Link>
        {outing && (
          <button type="button" className={styles.button} disabled={busy} onClick={() => void refresh()}>
            <RefreshCw size={15} aria-hidden="true" /> Làm mới
          </button>
        )}
      </div>
      <header className={styles.hero}>
        <span className={styles.heroIcon}><MapPin size={26} aria-hidden="true" /></span>
        <div>
          <h1 id="outing-title">{outing ? purposeLabel(outing.criteria.purpose) : "Chi tiết cuộc hẹn"}</h1>
          {outing && <p>{outing.criteria.area} · <time dateTime={outing.criteria.scheduledAt}>{formatOutingDate(outing.criteria.scheduledAt)}</time></p>}
        </div>
      </header>
      {loadError && (
        <div className={styles.notice}>
          <p className={styles.error} role="alert">{loadError}</p>
          {!outing && <button type="button" className={styles.button} onClick={() => void refresh()}>Thử lại</button>}
        </div>
      )}
      {!outing && !loadError && <LoadingPanel label="Đang tải cuộc hẹn…" />}
      <div className={styles.live} aria-live="polite">{notice && !notice.error && <p className={styles.notice}>{notice.text}</p>}</div>
      {notice?.error && <p className={styles.error} role="alert">{notice.text}</p>}
      {outing && (
        <div className={styles.detailLayout}>
          <div className={styles.stack}>
            {!joined && membership}
            {outing.shortage && <p className={styles.notice} role="status">{outing.shortage}</p>}
            {round && <OutingBallot key={round.number} id={id} round={round} isJoined={joined} busy={busy} mutate={mutate} />}
            {!round && joined && !owner && (
              <div className={styles.panel} role="status">Đang chờ người tạo mở bình chọn.</div>
            )}
            {canOpenRound && (
              <OutingRoundForm key={JSON.stringify([round?.number, outing.criteria])} outing={outing} busy={busy} mutate={mutate} />
            )}
          </div>
          <aside className={styles.stack} aria-label="Thông tin nhóm">
            <section className={styles.panel} aria-labelledby="outing-criteria">
              <div className={styles.sectionTitle}><Flag size={20} aria-hidden="true" /><h2 id="outing-criteria">Tiêu chí cuộc hẹn</h2></div>
              <CriteriaSummary criteria={outing.criteria} />
            </section>
            <OutingStats outing={outing} />
            {joined && round?.status !== "finalized" && membership}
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
