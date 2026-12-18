import { ShieldCheck, UserRoundCheck } from "lucide-react";
import { useState, type FormEvent } from "react";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import type { Outing } from "@/lib/outings-contract";
import type { MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

const preferences = [
  ["quiet-space", "Yên tĩnh", "Quiet space"],
  ["study-work-friendly", "Hợp học tập, làm việc", "Study / work friendly"],
  ["comfortable-space", "Chỗ ngồi thoải mái", "Comfortable seating"],
  ["drink-quality", "Đồ uống ngon", "Great drinks"],
  ["food-quality", "Đồ ăn ngon", "Great food"],
  ["value-for-money", "Đáng tiền", "Good value"],
] as const;

export function OutingMembership({ outing, owner, busy, mutate, locale = "vi" }: {
  outing: Outing;
  owner: boolean;
  busy: boolean;
  mutate: MutateOuting;
  locale?: Locale;
}) {
  const isEn = locale === "en";
  const [useTasteProfile, setUseTasteProfile] = useState(outing.useTasteProfile);
  const [selected, setSelected] = useState(outing.preferences.filter(value => preferences.some(([key]) => key === value)));
  const [extra, setExtra] = useState(outing.preferences.filter(value => !preferences.some(([key]) => key === value)).join("\n"));
  const [formError, setFormError] = useState("");
  const [confirmWithdraw, setConfirmWithdraw] = useState(false);
  const invited = outing.memberStatus === "invited";
  const joined = outing.memberStatus === "joined";
  const disabled = busy || Boolean(outing.cancelled);

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError("");
    const all = [...new Set([...selected, ...extra.split(/[,\n]/).map(value => value.trim()).filter(Boolean)])];
    if (all.length > 20 || all.some(value => value.length > 80)) {
      setFormError(
        isEn
          ? "You can add up to 20 preferences, each up to 80 characters."
          : "Bạn có thể nhập tối đa 20 sở thích, mỗi mục tối đa 80 ký tự.",
      );
      return;
    }
    void mutate(
      () => outingsApi.membership(outing.id, { status: "joined", useTasteProfile, preferences: all }),
      invited
        ? (isEn ? "You joined this outing." : "Bạn đã tham gia cuộc hẹn.")
        : (isEn ? "Your preferences were saved." : "Đã lưu sở thích của bạn."),
    );
  }

  if (!invited && !joined) {
    return (
      <section className={styles.panel} aria-labelledby="member-title">
        <div className={styles.sectionTitle}>
          <UserRoundCheck size={20} aria-hidden="true" />
          <h2 id="member-title">{isEn ? "Participation" : "Tham gia"}</h2>
        </div>
        <p>
          {outing.memberStatus === "declined"
            ? (isEn ? "You declined this invitation." : "Bạn đã từ chối lời mời này.")
            : (isEn ? "You left this outing." : "Bạn đã rời cuộc hẹn.")}
        </p>
      </section>
    );
  }

  return (
    <section className={styles.panel} aria-labelledby="member-title">
      <div className={styles.sectionTitle}>
        <ShieldCheck size={20} aria-hidden="true" />
        <h2 id="member-title">
          {invited
            ? (isEn ? "Invitation to join" : "Lời mời tham gia")
            : (isEn ? "Your preferences for this outing" : "Gu của bạn cho buổi hẹn")}
        </h2>
      </div>
      <form onSubmit={save} className={styles.stack}>
        <fieldset className={styles.stack} disabled={disabled}>
          <label className={styles.checkRow}>
            <input type="checkbox" checked={useTasteProfile} onChange={event => setUseTasteProfile(event.target.checked)} />
            {isEn ? "Allow using my taste profile for this outing" : "Cho phép dùng hồ sơ gu của tôi trong buổi này"}
          </label>
          <p className={styles.muted}>
            {isEn
              ? "The group only sees combined suggestions. You can join and vote without listing preferences."
              : "Nhóm chỉ thấy kết quả tổng hợp. Bạn có thể tham gia và bình chọn khi để trống phần sở thích."}
          </p>
          {outing.round?.canVote && (
            <p className={styles.muted}>
              {isEn
                ? "Changing preferences or taste profile consent will require opening a new round."
                : "Thay đổi sở thích hoặc quyền dùng hồ sơ gu sẽ cần mở lượt bình chọn mới."}
            </p>
          )}
          <fieldset>
            <legend>{isEn ? "Preferences for this outing" : "Sở thích cho riêng buổi này"}</legend>
            <div className={styles.preferenceGrid}>
              {preferences.map(([key, viLabel, enLabel]) => (
                <label className={styles.preference} key={key}>
                  <input type="checkbox" checked={selected.includes(key)} onChange={event => {
                    const checked = event.target.checked;
                    setSelected(current => checked ? [...current, key] : current.filter(value => value !== key));
                  }} /> {isEn ? enLabel : viLabel}
                </label>
              ))}
            </div>
          </fieldset>
          <label>
            {isEn ? "Other preferences (optional)" : "Sở thích khác (không bắt buộc)"}
            <textarea rows={2} value={extra} maxLength={1620} onChange={event => setExtra(event.target.value)}
              placeholder={isEn ? "One preference per line" : "Mỗi sở thích một dòng"} />
          </label>
        </fieldset>
        {formError && <p role="alert" className={styles.error}>{formError}</p>}
        <div className={styles.actions}>
          <button className={styles.primary} type="submit" disabled={disabled}>
            {invited ? (isEn ? "Join" : "Tham gia") : (isEn ? "Save preferences" : "Lưu sở thích")}
          </button>
          {invited && (
            <button className={styles.button} type="button" disabled={disabled}
              onClick={() =>
                void mutate(
                  () => outingsApi.membership(outing.id, { status: "declined" }),
                  isEn ? "Invitation declined." : "Đã từ chối lời mời.",
                )
              }>
              {isEn ? "Decline" : "Từ chối"}
            </button>
          )}
          {!invited && !owner && !confirmWithdraw && !outing.cancelled && outing.round?.status !== "finalized" && (
            <button className={styles.textButton} type="button" disabled={disabled} onClick={() => setConfirmWithdraw(true)}>
              {isEn ? "Leave outing" : "Rời cuộc hẹn"}
            </button>
          )}
        </div>
        {confirmWithdraw && (
          <div className={styles.notice}>
            <p>
              {isEn
                ? "If you leave, the group may need to open a new voting round."
                : "Nếu bạn rời đi, nhóm có thể cần mở lượt bình chọn mới."}
            </p>
            <div className={styles.actions}>
              <button className={styles.button} type="button" disabled={disabled} onClick={() => setConfirmWithdraw(false)}>
                {isEn ? "Stay" : "Ở lại"}
              </button>
              <button className={styles.button} type="button" disabled={disabled}
                onClick={() =>
                  void mutate(
                    () => outingsApi.membership(outing.id, { status: "withdrawn" }),
                    isEn ? "You left this outing." : "Bạn đã rời cuộc hẹn.",
                  )
                }>
                {isEn ? "Confirm leave" : "Xác nhận rời"}
              </button>
            </div>
          </div>
        )}
      </form>
    </section>
  );
}
