import Link from "next/link";
import { ArrowUpRight, CalendarDays, Dice6, MapPin, Trophy, Vote } from "lucide-react";
import { useState } from "react";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import { googleMapHref, outingPlaceHref, type OutingOption, type OutingRound } from "@/lib/outings-contract";
import { formatOutingDate } from "./outing-criteria";
import type { MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

function OptionCard({ option, vote, locale = "vi" }: {
  option: OutingOption;
  vote?: { selected: boolean; onChange: (checked: boolean) => void; disabled: boolean };
  locale?: Locale;
}) {
  const isEn = locale === "en";
  return (
    <article className={styles.optionCard}>
      <div className={styles.optionHeader}>
        <div>
          <p className={styles.muted}>{option.categoryName}</p>
          <h3><Link href={outingPlaceHref(option.placeId)}>{option.name}<ArrowUpRight size={14} aria-hidden="true" /></Link></h3>
        </div>
        <div className={styles.score}>
          <strong>{option.fitPercent}%</strong>
          <span>{isEn ? "Estimated fit" : "Ước tính phù hợp"}</span>
        </div>
      </div>
      <p className={styles.coverage}>
        {isEn
          ? `Preference coverage from ${option.coverageCount}/${option.participantCount} members`
          : `Có dữ liệu sở thích từ ${option.coverageCount}/${option.participantCount} người tham gia`}
      </p>
      {option.reasons.length > 0 && <ul className={styles.reasons}>{option.reasons.map((reason, index) => <li key={index}>{reason}</li>)}</ul>}
      {option.tradeoffs.length > 0 && (
        <ul className={styles.tradeoffs}>{option.tradeoffs.map((reason, index) => <li key={index}>{reason}</li>)}</ul>
      )}
      <div className={styles.optionFooter}>
        <span className={styles.badge}>
          {isEn ? `${option.approvalCount} approvals` : `${option.approvalCount} lượt duyệt`}
        </span>
        {vote && (
          <label className={styles.checkRow}>
            <input type="checkbox" checked={vote.selected} onChange={event => vote.onChange(event.target.checked)} disabled={vote.disabled} />
            {isEn ? "Approve" : "Duyệt quán"}<span className={styles.srOnly}> {option.name}</span>
          </label>
        )}
      </div>
    </article>
  );
}

function FinalChoice({ option, locale = "vi" }: { option: OutingOption; locale?: Locale }) {
  const isEn = locale === "en";
  const map = googleMapHref(option.mapUrl) ??
    `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(option.name)}`;
  return (
    <div className={styles.result}>
      <span className={styles.heroIcon}><Trophy size={24} aria-hidden="true" /></span>
      <div className={styles.stack}>
        <p className={styles.resultLabel}>{isEn ? "Finalized place" : "Địa điểm đã chốt"}</p>
        <h3>{option.name}</h3>
        <div className={styles.actions}>
          <Link className={styles.button} href={outingPlaceHref(option.placeId)}>
            {isEn ? "View place" : "Xem địa điểm"}
          </Link>
          <a className={styles.primary} href={map} target="_blank" rel="noopener noreferrer">
            <MapPin size={16} aria-hidden="true" /> {isEn ? "Open Maps" : "Mở bản đồ"}{" "}
            <span className={styles.srOnly}>{isEn ? "(opens in new tab)" : "(mở thẻ mới)"}</span>
          </a>
        </div>
      </div>
    </div>
  );
}

function DeadlineExtension({ id, round, busy, mutate, locale = "vi" }: {
  id: string; round: OutingRound; busy: boolean; mutate: MutateOuting; locale?: Locale;
}) {
  const isEn = locale === "en";
  const [formError, setFormError] = useState("");
  return (
    <form className={styles.stack} onSubmit={event => {
      event.preventDefault();
      setFormError("");
      const deadline = new Date(String(new FormData(event.currentTarget).get("deadline")));
      if (deadline.getTime() <= Math.max(Date.now(), round.deadline ? Date.parse(round.deadline) : 0)) {
        setFormError(
          isEn
            ? "New deadline must be after the current deadline and in the future."
            : "Hạn mới phải sau hạn hiện tại và ở trong tương lai.",
        );
        return;
      }
      void mutate(
        () => outingsApi.extendDeadline(id, round.number, deadline.toISOString()),
        isEn ? "Voting deadline extended." : "Đã gia hạn bình chọn.",
      );
    }}>
      <label>
        {isEn ? "New response deadline" : "Hạn phản hồi mới"}
        <input type="datetime-local" name="deadline" disabled={busy} required />
      </label>
      {formError && <p className={styles.error} role="alert">{formError}</p>}
      <button className={styles.button} type="submit" disabled={busy}>
        {isEn ? "Extend deadline" : "Gia hạn bình chọn"}
      </button>
    </form>
  );
}

function VoteOptions({ id, round, busy, mutate, locale = "vi" }: {
  id: string; round: OutingRound; busy: boolean; mutate: MutateOuting; locale?: Locale;
}) {
  const isEn = locale === "en";
  const [anyOption, setAnyOption] = useState(round.ballot?.anyOption ?? false);
  const [selected, setSelected] = useState<string[]>(round.ballot?.optionIds ?? []);
  return (
    <form onSubmit={event => {
      event.preventDefault();
      void mutate(() => outingsApi.saveBallot(id, round.number, {
        optionIds: anyOption ? [] : selected,
        anyOption,
      }), isEn ? "Your ballot was saved." : "Đã lưu phiếu của bạn.");
    }} className={styles.stack} aria-busy={busy}>
      <p className={styles.muted}>
        {isEn
          ? "You can approve multiple places and update your ballot while this round is open."
          : "Bạn có thể duyệt nhiều quán và sửa phiếu khi lượt còn mở."}
      </p>
      <label className={styles.checkRow}>
        <input type="checkbox" disabled={busy} checked={anyOption} onChange={event => setAnyOption(event.target.checked)} />
        {isEn ? "Any option works for me" : "Quán nào cũng được"}
      </label>
      {round.options.map(option => (
        <OptionCard key={option.placeId} option={option} locale={locale} vote={{
          selected: anyOption || selected.includes(option.placeId),
          disabled: busy || anyOption,
          onChange: checked => setSelected(current => checked ? [...current, option.placeId] : current.filter(id => id !== option.placeId)),
        }} />
      ))}
      <div className={styles.actions}>
        <button className={styles.primary} type="submit" disabled={busy}>
          {!anyOption && selected.length === 0
            ? (isEn ? "Submit with no approvals" : "Gửi phiếu không duyệt quán nào")
            : (isEn ? "Save ballot" : "Lưu phiếu")}
        </button>
        {round.ballot && <span className={styles.muted}>{isEn ? "You have responded" : "Bạn đã phản hồi"}</span>}
      </div>
    </form>
  );
}

export function OutingBallot({ id, round, busy, isJoined, mutate, locale = "vi" }: {
  id: string; round: OutingRound; busy: boolean; isJoined: boolean; mutate: MutateOuting; locale?: Locale;
}) {
  const isEn = locale === "en";
  return (
    <section className={styles.panel} aria-labelledby="ballot-title">
      <div className={styles.sectionTitle}>
        <Vote size={20} aria-hidden="true" />
        <h2 id="ballot-title">{isEn ? `Voting round ${round.number}` : `Bình chọn lượt ${round.number}`}</h2>
      </div>
      <div className={styles.roundMeta}>
        <span className={styles.badge}>
          {round.rule === "consensus" ? (isEn ? "Consensus" : "Đồng thuận") : (isEn ? "Majority" : "Đa số")}
        </span>
        <span aria-live="polite">
          {isEn
            ? `${round.responseCount}/${round.participantCount} responded`
            : `${round.responseCount}/${round.participantCount} đã phản hồi`}
        </span>
        <span>
          {isEn
            ? `${round.participantCount - round.responseCount} pending`
            : `${round.participantCount - round.responseCount} chưa phản hồi`}
        </span>
      </div>
      <p className={styles.muted}>
        {round.rule === "consensus"
          ? (isEn
              ? "All participants in this round must approve the same place."
              : "Cần tất cả người tham gia lượt duyệt cùng một quán.")
          : (isEn
              ? `Requires at least ${round.minResponses} responses and over half approving the same place.`
              : `Cần ít nhất ${round.minResponses} phản hồi và hơn một nửa trong số đó duyệt cùng một quán.`)}
      </p>
      {round.deadline && (
        <p className={styles.inline}>
          <CalendarDays size={16} aria-hidden="true" /> {isEn ? "Deadline" : "Hạn phản hồi"}{" "}
          <time dateTime={round.deadline}>{formatOutingDate(round.deadline, locale)}</time>
        </p>
      )}
      {round.result ? <FinalChoice option={round.result} locale={locale} /> : (
        <>
          {round.needsNewRound && (
            <p className={styles.notice}>
              {isEn ? "Cannot finalize a place in this round yet. " : "Chưa thể chốt quán trong lượt này. "}
              {round.canExtendDeadline
                ? (isEn ? "Extend the deadline or open a new round." : "Có thể gia hạn hoặc mở lượt mới.")
                : (isEn ? "The group can adjust criteria and open a new round." : "Nhóm có thể điều chỉnh tiêu chí và mở lượt mới.")}
            </p>
          )}
          {!round.canVote && !round.needsNewRound && !round.ballot && isJoined && round.status === "open" &&
            !round.canExtendDeadline && !round.canFinalize && (
              <p className={styles.notice}>
                {isEn ? "You can vote starting from the next round." : "Bạn có thể bình chọn từ lượt tiếp theo."}
              </p>
            )}
          {!round.canVote && round.canExtendDeadline && (
            <p className={styles.notice}>{isEn ? "The response deadline has passed." : "Đã hết hạn phản hồi."}</p>
          )}
          {round.canVote ? (
            <VoteOptions key={JSON.stringify([round.number, round.ballot])} id={id} round={round} busy={busy} mutate={mutate} locale={locale} />
          ) : (
            round.options.map(option => <OptionCard key={option.placeId} option={option} locale={locale} />)
          )}
          {round.canFinalize && (
            <div className={styles.finish}>
              <p>
                {round.finalistCount > 1
                  ? (isEn
                      ? `${round.finalistCount} places are tied and eligible to finalize.`
                      : `${round.finalistCount} quán đang đồng hạng đủ điều kiện chốt.`)
                  : (isEn ? "A place is ready to finalize." : "Đã có quán đủ điều kiện chốt.")}
              </p>
              <button className={styles.primary} type="button" disabled={busy}
                onClick={() => void mutate(() => outingsApi.finalize(id, round.number))}>
                {round.finalistCount > 1
                  ? <><Dice6 size={17} aria-hidden="true" /> {isEn ? "Pick randomly to finalize" : "Bốc thăm chốt quán"}</>
                  : (isEn ? "Finalize place" : "Chốt quán")}
              </button>
            </div>
          )}
          {round.canExtendDeadline && <DeadlineExtension key={round.deadline} id={id} round={round} busy={busy} mutate={mutate} locale={locale} />}
        </>
      )}
    </section>
  );
}
