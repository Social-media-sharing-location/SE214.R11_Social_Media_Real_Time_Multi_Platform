import { ShieldCheck, UserRoundCheck } from "lucide-react";
import { useState, type FormEvent } from "react";
import { outingsApi } from "@/lib/outings-api";
import type { Outing } from "@/lib/outings-contract";
import type { MutateOuting } from "./use-outing";
import styles from "./outings.module.css";

const preferences = [
  ["quiet-space", "Yên tĩnh"],
  ["study-work-friendly", "Hợp học tập, làm việc"],
  ["comfortable-space", "Chỗ ngồi thoải mái"],
  ["drink-quality", "Đồ uống ngon"],
  ["food-quality", "Đồ ăn ngon"],
  ["value-for-money", "Đáng tiền"],
] as const;

export function OutingMembership({ outing, owner, busy, mutate }: {
  outing: Outing;
  owner: boolean;
  busy: boolean;
  mutate: MutateOuting;
}) {
  const [useTasteProfile, setUseTasteProfile] = useState(outing.useTasteProfile);
  const [selected, setSelected] = useState(outing.preferences.filter(value => preferences.some(([key]) => key === value)));
  const [extra, setExtra] = useState(outing.preferences.filter(value => !preferences.some(([key]) => key === value)).join("\n"));
  const [formError, setFormError] = useState("");
  const [confirmWithdraw, setConfirmWithdraw] = useState(false);
  const invited = outing.memberStatus === "invited";
  const joined = outing.memberStatus === "joined";

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFormError("");
    const all = [...new Set([...selected, ...extra.split(/[,\n]/).map(value => value.trim()).filter(Boolean)])];
    if (all.length > 20 || all.some(value => value.length > 80)) {
      setFormError("Bạn có thể nhập tối đa 20 sở thích, mỗi mục tối đa 80 ký tự.");
      return;
    }
    void mutate(() => outingsApi.membership(outing.id, { status: "joined", useTasteProfile, preferences: all }),
      invited ? "Bạn đã tham gia cuộc hẹn." : "Đã lưu sở thích của bạn.");
  }

  if (!invited && !joined) {
    return (
      <section className={styles.panel} aria-labelledby="member-title">
        <div className={styles.sectionTitle}><UserRoundCheck size={20} aria-hidden="true" /><h2 id="member-title">Tham gia</h2></div>
        <p>{outing.memberStatus === "declined" ? "Bạn đã từ chối lời mời này." : "Bạn đã rời cuộc hẹn."}</p>
      </section>
    );
  }

  return (
    <section className={styles.panel} aria-labelledby="member-title">
      <div className={styles.sectionTitle}>
        <ShieldCheck size={20} aria-hidden="true" />
        <h2 id="member-title">{invited ? "Lời mời tham gia" : "Gu của bạn cho buổi hẹn"}</h2>
      </div>
      <form onSubmit={save} className={styles.stack}>
        <fieldset className={styles.stack} disabled={busy}>
          <label className={styles.checkRow}>
            <input type="checkbox" checked={useTasteProfile} onChange={event => setUseTasteProfile(event.target.checked)} />
            Cho phép dùng hồ sơ gu của tôi trong buổi này
          </label>
          <p className={styles.muted}>Nhóm chỉ thấy kết quả tổng hợp. Bạn có thể tham gia và bình chọn khi để trống phần sở thích.</p>
          {outing.round?.canVote && <p className={styles.muted}>Thay đổi sở thích hoặc quyền dùng hồ sơ gu sẽ cần mở lượt bình chọn mới.</p>}
          <fieldset>
            <legend>Sở thích cho riêng buổi này</legend>
            <div className={styles.preferenceGrid}>
              {preferences.map(([key, label]) => (
                <label className={styles.preference} key={key}>
                  <input type="checkbox" checked={selected.includes(key)} onChange={event => {
                    const checked = event.target.checked;
                    setSelected(current => checked ? [...current, key] : current.filter(value => value !== key));
                  }} /> {label}
                </label>
              ))}
            </div>
          </fieldset>
          <label>
            Sở thích khác (không bắt buộc)
            <textarea rows={2} value={extra} maxLength={1620} onChange={event => setExtra(event.target.value)}
              placeholder="Mỗi sở thích một dòng" />
          </label>
        </fieldset>
        {formError && <p role="alert" className={styles.error}>{formError}</p>}
        <div className={styles.actions}>
          <button className={styles.primary} type="submit" disabled={busy}>{invited ? "Tham gia" : "Lưu sở thích"}</button>
          {invited && (
            <button className={styles.button} type="button" disabled={busy}
              onClick={() => void mutate(() => outingsApi.membership(outing.id, { status: "declined" }), "Đã từ chối lời mời.")}>Từ chối</button>
          )}
          {!invited && !owner && !confirmWithdraw && outing.round?.status !== "finalized" && (
            <button className={styles.textButton} type="button" disabled={busy} onClick={() => setConfirmWithdraw(true)}>Rời cuộc hẹn</button>
          )}
        </div>
        {confirmWithdraw && (
          <div className={styles.notice}>
            <p>Nếu bạn rời đi, nhóm có thể cần mở lượt bình chọn mới.</p>
            <div className={styles.actions}>
              <button className={styles.button} type="button" disabled={busy} onClick={() => setConfirmWithdraw(false)}>Ở lại</button>
              <button className={styles.button} type="button" disabled={busy}
                onClick={() => void mutate(() => outingsApi.membership(outing.id, { status: "withdrawn" }), "Bạn đã rời cuộc hẹn.")}>Xác nhận rời</button>
            </div>
          </div>
        )}
      </form>
    </section>
  );
}
