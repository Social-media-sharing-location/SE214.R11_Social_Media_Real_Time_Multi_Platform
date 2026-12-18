import { useEffect, useId, useState } from "react";
import { api } from "@/lib/api-client";
import type { Locale } from "@/lib/i18n";
import { localDateTime, type OutingCriteria } from "@/lib/outings-contract";
import type { PlaceAreaSummary } from "@/lib/place-contract";
import { parseAreaList } from "@/lib/place-filter-contract";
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
  const area = String(data.get("area") ?? "");
  if (!purpose || !area.trim()) {
    throw new Error(
      isEn
        ? "Please enter the outing purpose and select an area."
        : "Hãy nhập mục đích và chọn khu vực của cuộc hẹn.",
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
    requireCapacity: false,
    requireWheelchair: false,
  };
}

export function useOutingArea(savedArea = "", enabled = true) {
  const [areas, setAreas] = useState<PlaceAreaSummary[] | null>(null);
  const [selection, setArea] = useState<string | null>(null);

  useEffect(() => {
    if (!enabled || areas !== null) return;
    const controller = new AbortController();
    void api.request<unknown>("/api/areas", { signal: controller.signal })
      .then(raw => {
        if (!controller.signal.aborted) setAreas(parseAreaList(raw) ?? []);
      })
      .catch(() => {
        if (!controller.signal.aborted) setAreas([]);
      });
    return () => controller.abort();
  }, [areas, enabled]);

  const area = selection ?? savedArea;
  return {
    areas,
    savedArea,
    area,
    setArea,
    canSubmit: !!areas?.length && !!area.trim(),
    retry() {
      setAreas(null);
    },
  };
}

function AreaField({
  areas,
  savedArea,
  area,
  setArea,
  retry,
  locale = "vi",
}: ReturnType<typeof useOutingArea> & { locale?: Locale }) {
  const isEn = locale === "en";
  const id = useId();
  const loading = areas === null;
  const unavailable = areas?.length === 0;
  // Older outings may contain an area that predates the catalog.
  const showSavedArea = !!savedArea && !areas?.some(option => option.name === savedArea);

  return (
    <div className={styles.areaField}>
      <label htmlFor={id}>
        {isEn ? "Area" : "Khu vực"}
        <select id={id} name="area" required disabled={loading || unavailable}
          aria-describedby={unavailable ? `${id}-error` : undefined}
          value={loading || unavailable ? "" : area} onChange={event => setArea(event.target.value)}>
          <option value="" disabled>
            {loading
              ? (isEn ? "Loading areas…" : "Đang tải khu vực…")
              : (isEn ? "Select area" : "Chọn khu vực")}
          </option>
          {showSavedArea && <option value={savedArea}>{savedArea}</option>}
          {areas?.map(option => <option key={option.id} value={option.name}>{option.name}</option>)}
        </select>
      </label>
      {unavailable && (
        <>
          <p id={`${id}-error`} className={styles.error} role="alert">
            {isEn ? "Could not load area list." : "Không tải được danh sách khu vực."}
          </p>
          <button className={styles.button} type="button" onClick={retry}>
            {isEn ? "Retry" : "Thử lại"}
          </button>
        </>
      )}
    </div>
  );
}

export function CriteriaFields({
  area,
  initial,
  minimumSize = 2,
  suggestedSize = minimumSize,
  purpose,
  onPurposeChange,
  locale = "vi",
}: {
  area: ReturnType<typeof useOutingArea>;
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
      <AreaField {...area} locale={locale} />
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
    </dl>
  );
}
