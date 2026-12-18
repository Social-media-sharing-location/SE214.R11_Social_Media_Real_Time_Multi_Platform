import { Accessibility, UsersRound } from "lucide-react";
import { useState } from "react";
import type { Locale } from "@/lib/i18n";
import { localDateTime, type OutingCriteria } from "@/lib/outings-contract";
import styles from "./outings.module.css";

const purposesVi: Record<string, string> = {
  study: "Học bài, làm việc",
  date: "Hẹn hò",
  quick: "Ghé nhanh",
  chill: "Gặp mặt, thư giãn",
  hangout: "Gặp mặt, thư giãn",
};

const purposesEn: Record<string, string> = {
  study: "Study / work",
  date: "Date",
  quick: "Quick bite",
  chill: "Hangout & chill",
  hangout: "Hangout & chill",
};

export function purposeLabel(value: string, locale: Locale = "vi") {
  const dict = locale === "en" ? purposesEn : purposesVi;
  return Object.hasOwn(dict, value) ? dict[value] : value;
}

export function formatOutingDate(value: string, locale: Locale = "vi") {
  return new Intl.DateTimeFormat(locale === "en" ? "en-US" : "vi-VN", {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(new Date(value));
}

export function readCriteria(data: FormData, locale: Locale = "vi"): OutingCriteria {
  const isEn = locale === "en";
  const selectedPurpose = String(data.get("purpose"));
  const purpose = selectedPurpose === "other" ? String(data.get("customPurpose")).trim() : selectedPurpose;
  const area = String(data.get("area")).trim();
  if (!purpose || !area) {
    throw new Error(
      isEn
        ? "Please enter the outing purpose and area."
        : "Hãy nhập mục đích và khu vực của cuộc hẹn.",
    );
  }
  const scheduledAt = new Date(String(data.get("scheduledAt")));
  if (!Number.isFinite(scheduledAt.getTime()) || scheduledAt.getTime() <= Date.now()) {
    throw new Error(
      isEn
        ? "Please choose a meeting time in the future."
        : "Hãy chọn thời gian gặp trong tương lai.",
    );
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

export function CriteriaFields({
  initial,
  minimumSize = 2,
  suggestedSize = minimumSize,
  purpose,
  onPurposeChange,
  locale = "vi",
}: {
  initial?: OutingCriteria;
  minimumSize?: number;
  suggestedSize?: number;
  purpose: string;
  onPurposeChange: (purpose: string) => void;
  locale?: Locale;
}) {
  const isEn = locale === "en";
  const dict = isEn ? purposesEn : purposesVi;
  const [editedSize, setEditedSize] = useState<string | null>(null);
  return (
    <div className={styles.formGrid}>
      <label>
        {isEn ? "Purpose" : "Mục đích"}
        <select name="purpose" value={purpose} onChange={event => onPurposeChange(event.target.value)}>
          {Object.entries(dict).filter(([key]) => key !== "hangout").map(([key, label]) => (
            <option key={key} value={key}>{label}</option>
          ))}
          <option value="other">{isEn ? "Other purpose" : "Mục đích khác"}</option>
        </select>
      </label>
      {purpose === "other" && (
        <label>
          {isEn ? "Group purpose" : "Mục đích của nhóm"}
          <input
            name="customPurpose"
            defaultValue={initial && !purposesVi[initial.purpose] ? initial.purpose : ""}
            maxLength={120}
            placeholder={isEn ? "e.g. Birthday, team dinner" : "Ví dụ Sinh nhật, liên hoan"}
            required
          />
        </label>
      )}
      <label>
        {isEn ? "Area" : "Khu vực"}
        <input
          name="area"
          defaultValue={initial?.area}
          maxLength={200}
          placeholder={isEn ? "e.g. District 1" : "Ví dụ Quận 1"}
          required
        />
      </label>
      <label>
        {isEn ? "Meeting time" : "Thời gian gặp"}
        <input type="datetime-local" name="scheduledAt" defaultValue={initial ? localDateTime(initial.scheduledAt) : undefined} required />
      </label>
      <label>
        {isEn ? "Expected group size" : "Số người dự kiến"}
        <input name="expectedSize" type="number" min={minimumSize} max={2147483647} step={1}
          value={editedSize ?? Math.max(initial?.expectedSize ?? suggestedSize, minimumSize)}
          onChange={event => setEditedSize(event.target.value)} required />
      </label>
      <label className={styles.spanFull}>
        {isEn ? "Max budget per person (₫)" : "Ngân sách tối đa mỗi người (₫)"}
        <input
          name="budget"
          type="number"
          min={0}
          max={Number.MAX_SAFE_INTEGER}
          step={1}
          defaultValue={initial?.budgetPerPerson ?? undefined}
          placeholder={isEn ? "No limit" : "Không giới hạn"}
        />
      </label>
      <fieldset className={styles.spanFull}>
        <legend>{isEn ? "Required criteria" : "Điều kiện bắt buộc"}</legend>
        <label className={styles.checkRow}>
          <input type="checkbox" name="requireCapacity" defaultChecked={initial?.requireCapacity} />
          <UsersRound size={16} aria-hidden="true" />{" "}
          {isEn ? "Verified group capacity" : "Đã xác nhận đủ chỗ"}
        </label>
        <label className={styles.checkRow}>
          <input type="checkbox" name="requireWheelchair" defaultChecked={initial?.requireWheelchair} />
          <Accessibility size={16} aria-hidden="true" />{" "}
          {isEn ? "Wheelchair accessible" : "Có lối vào cho xe lăn"}
        </label>
      </fieldset>
    </div>
  );
}

export function initialPurpose(initial: OutingCriteria) {
  if (initial.purpose === "hangout") return "chill";
  return Object.hasOwn(purposesVi, initial.purpose) ? initial.purpose : "other";
}

export function CriteriaSummary({ criteria, locale = "vi" }: { criteria: OutingCriteria; locale?: Locale }) {
  const isEn = locale === "en";
  const budget = criteria.budgetPerPerson == null
    ? (isEn ? "No limit" : "Không giới hạn")
    : new Intl.NumberFormat(isEn ? "en-US" : "vi-VN", { style: "currency", currency: "VND" }).format(criteria.budgetPerPerson);
  return (
    <dl className={styles.criteriaList}>
      <div><dt>{isEn ? "Purpose" : "Mục đích"}</dt><dd>{purposeLabel(criteria.purpose, locale)}</dd></div>
      <div><dt>{isEn ? "Area" : "Khu vực"}</dt><dd>{criteria.area}</dd></div>
      <div><dt>{isEn ? "Time" : "Thời gian"}</dt><dd><time dateTime={criteria.scheduledAt}>{formatOutingDate(criteria.scheduledAt, locale)}</time></dd></div>
      <div><dt>{isEn ? "Expected size" : "Số người dự kiến"}</dt><dd>{criteria.expectedSize}</dd></div>
      <div><dt>{isEn ? "Budget per person" : "Ngân sách mỗi người"}</dt><dd>{budget}</dd></div>
      <div><dt>{isEn ? "Capacity" : "Sức chứa"}</dt><dd>{criteria.requireCapacity ? (isEn ? "Confirmed capacity required" : "Phải xác nhận đủ chỗ") : (isEn ? "Flexible at venue" : "Có thể hỏi thêm tại quán")}</dd></div>
      <div><dt>{isEn ? "Wheelchair access" : "Lối vào xe lăn"}</dt><dd>{criteria.requireWheelchair ? (isEn ? "Required" : "Bắt buộc có") : (isEn ? "Not required" : "Không yêu cầu")}</dd></div>
    </dl>
  );
}
