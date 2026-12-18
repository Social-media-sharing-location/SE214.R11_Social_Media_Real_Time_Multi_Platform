import { RefreshCw, Vote } from "lucide-react";
import { useState, type FormEvent } from "react";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import type { Outing, OutingCriteria, VotingRule } from "@/lib/outings-contract";
import { CriteriaFields, initialPurpose, readCriteria, useOutingArea } from "./outing-criteria";
import type { MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

export function OutingRoundForm({
  outing,
  busy,
  mutate,
  locale = "vi",
}: {
  outing: Outing;
  busy: boolean;
  mutate: MutateOuting;
  locale?: Locale;
}) {
  const isEn = locale === "en";
  const [expanded, setExpanded] = useState(false);
  const [rule, setRule] = useState<VotingRule>("consensus");
  const [purpose, setPurpose] = useState(initialPurpose(outing.criteria));
  const [formError, setFormError] = useState("");
  const ready = outing.joinedCount >= 2;
  const area = useOutingArea(outing.criteria.area, ready && expanded);
  const nextRound = outing.round !== null && outing.round !== undefined;

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy || !area.canSubmit) return;
    setFormError("");
    const data = new FormData(event.currentTarget);
    let criteria: OutingCriteria;
    try {
      criteria = readCriteria(data, locale);
    } catch (error) {
      setFormError(
        error instanceof Error
          ? error.message
          : isEn
            ? "Please check the outing details."
            : "Hãy kiểm tra thông tin cuộc hẹn.",
      );
      return;
    }
    const deadline = rule === "majority" ? new Date(String(data.get("deadline"))) : null;
    if (deadline && (deadline.getTime() <= Date.now() || deadline.getTime() > Date.parse(criteria.scheduledAt))) {
      setFormError(
        isEn
          ? "Response deadline must be in the future and before the meeting time."
          : "Hạn phản hồi phải ở trong tương lai và không sau thời gian gặp.",
      );
      return;
    }
    void mutate(() => outingsApi.openRound(outing.id, {
      criteria,
      rule,
      ...(deadline && { deadline: deadline.toISOString(), minResponses: Number(data.get("minResponses")) }),
    }));
  }

  return (
    <section className={styles.panel} aria-labelledby="open-round-title">
      <div className={styles.sectionTitle}>
        {nextRound ? <RefreshCw aria-hidden="true" size={20} /> : <Vote aria-hidden="true" size={20} />}
        <h2 id="open-round-title">
          {nextRound
            ? (isEn ? "Open new round" : "Mở lượt mới")
            : (isEn ? "Open voting" : "Mở bình chọn")}
        </h2>
      </div>
      {!ready && (
        <p className={styles.muted}>
          {isEn
            ? "At least 2 joined members are needed to open voting."
            : "Cần ít nhất 2 người tham gia để mở bình chọn."}
        </p>
      )}
      {ready && !expanded && (
        <button className={styles.button} disabled={busy} type="button" onClick={() => setExpanded(true)}>
          {isEn ? "Review criteria & voting rule" : "Xem tiêu chí và chọn luật"}
        </button>
      )}
      {ready && expanded && (
        <form className={styles.stack} onSubmit={submit} aria-busy={busy}>
          {nextRound && (
            <p className={styles.muted}>
              {isEn
                ? "The new round uses current joined members and criteria. Previous votes belong to earlier rounds."
                : "Lượt mới sẽ dùng danh sách người tham gia và tiêu chí hiện tại. Phiếu đã gửi thuộc về lượt trước."}
            </p>
          )}
          <fieldset disabled={busy}>
            <legend>{isEn ? "Round criteria" : "Tiêu chí của lượt"}</legend>
            <CriteriaFields
              area={area}
              initial={outing.criteria}
              minimumSize={outing.joinedCount}
              purpose={purpose}
              onPurposeChange={setPurpose}
              locale={locale}
            />
          </fieldset>
          <fieldset className={styles.stack} disabled={busy}>
            <legend>{isEn ? "Decision rule" : "Luật chốt quán"}</legend>
            <label className={styles.checkRow}>
              <input type="radio" name="rule" checked={rule === "consensus"} onChange={() => setRule("consensus")} />
              {isEn
                ? "Consensus · Everyone in the round approves the same place"
                : "Đồng thuận · Mọi người trong lượt đều duyệt quán"}
            </label>
            <label className={styles.checkRow}>
              <input type="radio" name="rule" checked={rule === "majority"} onChange={() => setRule("majority")} />
              {isEn
                ? "Majority · More than half of respondents approve the same place"
                : "Đa số · Hơn một nửa số người phản hồi duyệt quán"}
            </label>
            {rule === "majority" && (
              <div className={styles.formGrid}>
                <label>
                  {isEn ? "Minimum responses" : "Số phản hồi tối thiểu"}
                  <input name="minResponses" type="number" min={2} max={outing.joinedCount} step={1} defaultValue={outing.joinedCount} required />
                </label>
                <label>
                  {isEn ? "Response deadline" : "Hạn phản hồi"}
                  <input name="deadline" type="datetime-local" required />
                </label>
              </div>
            )}
          </fieldset>
          {formError && <p className={styles.error} role="alert">{formError}</p>}
          <div className={styles.actions}>
            <button className={styles.primary} disabled={busy || !area.canSubmit} type="submit">
              <Vote size={16} aria-hidden="true" />{" "}
              {busy
                ? (isEn ? "Finding places…" : "Đang tìm quán…")
                : nextRound
                  ? (isEn ? "Open new voting round" : "Mở lượt bình chọn mới")
                  : (isEn ? "Find places & open voting" : "Tìm quán và mở bình chọn")}
            </button>
            <button
              className={styles.textButton}
              type="button"
              disabled={busy}
              onClick={() => {
                area.setArea(null);
                setExpanded(false);
              }}
            >
              {isEn ? "Cancel" : "Hủy"}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}
