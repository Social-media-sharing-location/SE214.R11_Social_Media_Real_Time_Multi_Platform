import { Accessibility, UsersRound } from "lucide-react";
import { useState } from "react";
import { localDateTime, type OutingCriteria } from "@/lib/outings-contract";
import styles from "./outings.module.css";

const purposes: Record<string, string> = {
  study: "Học bài, làm việc",
  date: "Hẹn hò",
  quick: "Ghé nhanh",
  chill: "Gặp mặt, thư giãn",
  hangout: "Gặp mặt, thư giãn",
};

export function purposeLabel(value: string) {
  return Object.hasOwn(purposes, value) ? purposes[value] : value;
}

export function formatOutingDate(value: string) {
  return new Intl.DateTimeFormat("vi-VN", {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(new Date(value));
}

export function readCriteria(data: FormData): OutingCriteria {
  const selectedPurpose = String(data.get("purpose"));
  const purpose = selectedPurpose === "other" ? String(data.get("customPurpose")).trim() : selectedPurpose;
  const area = String(data.get("area")).trim();
  if (!purpose || !area) throw new Error("Hãy nhập mục đích và khu vực của cuộc hẹn.");
  const scheduledAt = new Date(String(data.get("scheduledAt")));
  if (!Number.isFinite(scheduledAt.getTime()) || scheduledAt.getTime() <= Date.now()) {
    throw new Error("Hãy chọn thời gian gặp trong tương lai.");
  }
  const budget = String(data.get("budget") ?? "").trim();
  return {
    purpose,
    area,
    scheduledAt: scheduledAt.toISOString(),
    budgetPerPerson: budget === "" ? null : Number(budget),
    expectedSize: Number(data.get("expectedSize")),
    requireCapacity: data.get("requireCapacity") === "on",
    requireWheelchair: data.get("requireWheelchair") === "on",
  };
}

export function CriteriaFields({ initial, minimumSize = 2, suggestedSize = minimumSize, purpose, onPurposeChange }: {
  initial?: OutingCriteria;
  minimumSize?: number;
  suggestedSize?: number;
  purpose: string;
  onPurposeChange: (purpose: string) => void;
}) {
  const [editedSize, setEditedSize] = useState<string | null>(null);
  return (
    <div className={styles.formGrid}>
      <label>
        Mục đích
        <select name="purpose" value={purpose} onChange={event => onPurposeChange(event.target.value)}>
          {Object.entries(purposes).filter(([key]) => key !== "hangout").map(([key, label]) => (
            <option key={key} value={key}>{label}</option>
          ))}
          <option value="other">Mục đích khác</option>
        </select>
      </label>
      {purpose === "other" && (
        <label>
          Mục đích của nhóm
          <input name="customPurpose" defaultValue={initial && !purposes[initial.purpose] ? initial.purpose : ""} maxLength={120}
            placeholder="Ví dụ Sinh nhật, liên hoan" required />
        </label>
      )}
      <label>
        Khu vực
        <input name="area" defaultValue={initial?.area} maxLength={200} placeholder="Ví dụ Quận 1" required />
      </label>
      <label>
        Thời gian gặp
        <input type="datetime-local" name="scheduledAt" defaultValue={initial ? localDateTime(initial.scheduledAt) : undefined} required />
      </label>
      <label>
        Số người dự kiến
        <input name="expectedSize" type="number" min={minimumSize} max={2147483647} step={1}
          value={editedSize ?? Math.max(initial?.expectedSize ?? suggestedSize, minimumSize)}
          onChange={event => setEditedSize(event.target.value)} required />
      </label>
      <label className={styles.spanFull}>
        Ngân sách tối đa mỗi người (₫)
        <input name="budget" type="number" min={0} max={Number.MAX_SAFE_INTEGER} step={1}
          defaultValue={initial?.budgetPerPerson ?? undefined} placeholder="Không giới hạn" />
      </label>
      <fieldset className={styles.spanFull}>
        <legend>Điều kiện bắt buộc</legend>
        <label className={styles.checkRow}>
          <input type="checkbox" name="requireCapacity" defaultChecked={initial?.requireCapacity} />
          <UsersRound size={16} aria-hidden="true" /> Đã xác nhận đủ chỗ
        </label>
        <label className={styles.checkRow}>
          <input type="checkbox" name="requireWheelchair" defaultChecked={initial?.requireWheelchair} />
          <Accessibility size={16} aria-hidden="true" /> Có lối vào cho xe lăn
        </label>
      </fieldset>
    </div>
  );
}

export function initialPurpose(initial: OutingCriteria) {
  if (initial.purpose === "hangout") return "chill";
  return Object.hasOwn(purposes, initial.purpose) ? initial.purpose : "other";
}

export function CriteriaSummary({ criteria }: { criteria: OutingCriteria }) {
  const budget = criteria.budgetPerPerson == null ? "Không giới hạn" :
    new Intl.NumberFormat("vi-VN", { style: "currency", currency: "VND" }).format(criteria.budgetPerPerson);
  return (
    <dl className={styles.criteriaList}>
      <div><dt>Mục đích</dt><dd>{purposeLabel(criteria.purpose)}</dd></div>
      <div><dt>Khu vực</dt><dd>{criteria.area}</dd></div>
      <div><dt>Thời gian</dt><dd><time dateTime={criteria.scheduledAt}>{formatOutingDate(criteria.scheduledAt)}</time></dd></div>
      <div><dt>Số người dự kiến</dt><dd>{criteria.expectedSize}</dd></div>
      <div><dt>Ngân sách mỗi người</dt><dd>{budget}</dd></div>
      <div><dt>Sức chứa</dt><dd>{criteria.requireCapacity ? "Phải xác nhận đủ chỗ" : "Có thể hỏi thêm tại quán"}</dd></div>
      <div><dt>Lối vào xe lăn</dt><dd>{criteria.requireWheelchair ? "Bắt buộc có" : "Không yêu cầu"}</dd></div>
    </dl>
  );
}
