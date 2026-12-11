import Link from "next/link";
import { ArrowUpRight, CalendarDays, Dice6, MapPin, Trophy, Vote } from "lucide-react";
import { useState } from "react";
import { outingsApi } from "@/lib/outings-api";
import { googleMapHref, outingPlaceHref, type OutingOption, type OutingRound } from "@/lib/outings-contract";
import { formatOutingDate } from "./outing-criteria";
import type { MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

function OptionCard({ option, vote }: {
  option: OutingOption;
  vote?: { selected: boolean; onChange: (checked: boolean) => void; disabled: boolean };
}) {
  return (
    <article className={styles.optionCard}>
      <div className={styles.optionHeader}>
        <div>
          <p className={styles.muted}>{option.categoryName}</p>
          <h3><Link href={outingPlaceHref(option.placeId)}>{option.name}<ArrowUpRight size={14} aria-hidden="true" /></Link></h3>
        </div>
        <div className={styles.score}><strong>{option.fitPercent}%</strong><span>Ước tính phù hợp</span></div>
      </div>
      <p className={styles.coverage}>Có dữ liệu sở thích từ {option.coverageCount}/{option.participantCount} người tham gia</p>
      {option.reasons.length > 0 && <ul className={styles.reasons}>{option.reasons.map((reason, index) => <li key={index}>{reason}</li>)}</ul>}
      {option.tradeoffs.length > 0 && (
        <ul className={styles.tradeoffs}>{option.tradeoffs.map((reason, index) => <li key={index}>{reason}</li>)}</ul>
      )}
      <div className={styles.optionFooter}>
        <span className={styles.badge}>{option.approvalCount} lượt duyệt</span>
        {vote && (
          <label className={styles.checkRow}>
            <input type="checkbox" checked={vote.selected} onChange={event => vote.onChange(event.target.checked)} disabled={vote.disabled} />
            Duyệt quán<span className={styles.srOnly}> {option.name}</span>
          </label>
        )}
      </div>
    </article>
  );
}

function FinalChoice({ option }: { option: OutingOption }) {
  const map = googleMapHref(option.mapUrl) ??
    `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(option.name)}`;
  return (
    <div className={styles.result}>
      <span className={styles.heroIcon}><Trophy size={24} aria-hidden="true" /></span>
      <div className={styles.stack}>
        <p className={styles.resultLabel}>Địa điểm đã chốt</p>
        <h3>{option.name}</h3>
        <div className={styles.actions}>
          <Link className={styles.button} href={outingPlaceHref(option.placeId)}>Xem địa điểm</Link>
          <a className={styles.primary} href={map} target="_blank" rel="noopener noreferrer">
            <MapPin size={16} aria-hidden="true" /> Mở bản đồ <span className={styles.srOnly}>(mở thẻ mới)</span>
          </a>
        </div>
      </div>
    </div>
  );
}

function DeadlineExtension({ id, round, busy, mutate }: {
  id: string; round: OutingRound; busy: boolean; mutate: MutateOuting;
}) {
  const [formError, setFormError] = useState("");
  return (
    <form className={styles.stack} onSubmit={event => {
      event.preventDefault();
      setFormError("");
      const deadline = new Date(String(new FormData(event.currentTarget).get("deadline")));
      if (deadline.getTime() <= Math.max(Date.now(), round.deadline ? Date.parse(round.deadline) : 0)) {
        setFormError("Hạn mới phải sau hạn hiện tại và ở trong tương lai.");
        return;
      }
      void mutate(() => outingsApi.extendDeadline(id, round.number, deadline.toISOString()), "Đã gia hạn bình chọn.");
    }}>
      <label>Hạn phản hồi mới<input type="datetime-local" name="deadline" disabled={busy} required /></label>
      {formError && <p className={styles.error} role="alert">{formError}</p>}
      <button className={styles.button} type="submit" disabled={busy}>Gia hạn bình chọn</button>
    </form>
  );
}

function VoteOptions({ id, round, busy, mutate }: {
  id: string; round: OutingRound; busy: boolean; mutate: MutateOuting;
}) {
  const [anyOption, setAnyOption] = useState(round.ballot?.anyOption ?? false);
  const [selected, setSelected] = useState<string[]>(round.ballot?.optionIds ?? []);
  return (
    <form onSubmit={event => {
      event.preventDefault();
      void mutate(() => outingsApi.saveBallot(id, round.number, {
        optionIds: anyOption ? [] : selected,
        anyOption,
      }), "Đã lưu phiếu của bạn.");
    }} className={styles.stack} aria-busy={busy}>
      <p className={styles.muted}>Bạn có thể duyệt nhiều quán và sửa phiếu khi lượt còn mở.</p>
      <label className={styles.checkRow}>
        <input type="checkbox" disabled={busy} checked={anyOption} onChange={event => setAnyOption(event.target.checked)} />
        Quán nào cũng được
      </label>
      {round.options.map(option => (
        <OptionCard key={option.placeId} option={option} vote={{
          selected: anyOption || selected.includes(option.placeId),
          disabled: busy || anyOption,
          onChange: checked => setSelected(current => checked ? [...current, option.placeId] : current.filter(id => id !== option.placeId)),
        }} />
      ))}
      <div className={styles.actions}>
        <button className={styles.primary} type="submit" disabled={busy}>
          {!anyOption && selected.length === 0 ? "Gửi phiếu không duyệt quán nào" : "Lưu phiếu"}
        </button>
        {round.ballot && <span className={styles.muted}>Bạn đã phản hồi</span>}
      </div>
    </form>
  );
}

export function OutingBallot({ id, round, busy, isJoined, mutate }: {
  id: string; round: OutingRound; busy: boolean; isJoined: boolean; mutate: MutateOuting;
}) {
  return (
    <section className={styles.panel} aria-labelledby="ballot-title">
      <div className={styles.sectionTitle}><Vote size={20} aria-hidden="true" /><h2 id="ballot-title">Bình chọn lượt {round.number}</h2></div>
      <div className={styles.roundMeta}>
        <span className={styles.badge}>{round.rule === "consensus" ? "Đồng thuận" : "Đa số"}</span>
        <span aria-live="polite">{round.responseCount}/{round.participantCount} đã phản hồi</span>
        <span>{round.participantCount - round.responseCount} chưa phản hồi</span>
      </div>
      <p className={styles.muted}>
        {round.rule === "consensus" ? "Cần tất cả người tham gia lượt duyệt cùng một quán." :
          `Cần ít nhất ${round.minResponses} phản hồi và hơn một nửa trong số đó duyệt cùng một quán.`}
      </p>
      {round.deadline && <p className={styles.inline}><CalendarDays size={16} aria-hidden="true" /> Hạn phản hồi <time dateTime={round.deadline}>{formatOutingDate(round.deadline)}</time></p>}
      {round.result ? <FinalChoice option={round.result} /> : (
        <>
          {round.needsNewRound && <p className={styles.notice}>Chưa thể chốt quán trong lượt này. {round.canExtendDeadline ? "Có thể gia hạn hoặc mở lượt mới." : "Nhóm có thể điều chỉnh tiêu chí và mở lượt mới."}</p>}
          {!round.canVote && !round.needsNewRound && !round.ballot && isJoined && round.status === "open" &&
            !round.canExtendDeadline && !round.canFinalize && <p className={styles.notice}>Bạn có thể bình chọn từ lượt tiếp theo.</p>}
          {!round.canVote && round.canExtendDeadline && <p className={styles.notice}>Đã hết hạn phản hồi.</p>}
          {round.canVote ? <VoteOptions key={JSON.stringify([round.number, round.ballot])} id={id} round={round} busy={busy} mutate={mutate} /> :
            round.options.map(option => <OptionCard key={option.placeId} option={option} />)}
          {round.canFinalize && (
            <div className={styles.finish}>
              <p>{round.finalistCount > 1 ? `${round.finalistCount} quán đang đồng hạng đủ điều kiện chốt.` : "Đã có quán đủ điều kiện chốt."}</p>
              <button className={styles.primary} type="button" disabled={busy}
                onClick={() => void mutate(() => outingsApi.finalize(id, round.number))}>
                {round.finalistCount > 1 ? <><Dice6 size={17} aria-hidden="true" /> Bốc thăm chốt quán</> : "Chốt quán"}
              </button>
            </div>
          )}
          {round.canExtendDeadline && <DeadlineExtension key={round.deadline} id={id} round={round} busy={busy} mutate={mutate} />}
        </>
      )}
    </section>
  );
}
