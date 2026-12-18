import { useEffect, useId, useState } from "react";
import { api } from "@/lib/api-client";
import { localDateTime, type OutingCriteria } from "@/lib/outings-contract";
import type { PlaceAreaSummary } from "@/lib/place-contract";
import { parseAreaList } from "@/lib/place-filter-contract";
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
  const area = String(data.get("area") ?? "");
  if (!purpose || !area.trim()) throw new Error("Hãy nhập mục đích và chọn khu vực của cuộc hẹn.");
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

function AreaField({ areas, savedArea, area, setArea, retry }: ReturnType<typeof useOutingArea>) {
  const id = useId();
  const loading = areas === null;
  const unavailable = areas?.length === 0;
  // Older outings may contain an area that predates the catalog.
  const showSavedArea = !!savedArea && !areas?.some(option => option.name === savedArea);

  return (
    <div className={styles.areaField}>
      <label htmlFor={id}>
        Khu vực
        <select id={id} name="area" required disabled={loading || unavailable}
          aria-describedby={unavailable ? `${id}-error` : undefined}
          value={loading || unavailable ? "" : area} onChange={event => setArea(event.target.value)}>
          <option value="" disabled>{loading ? "Đang tải khu vực…" : "Chọn khu vực"}</option>
          {showSavedArea && <option value={savedArea}>{savedArea}</option>}
          {areas?.map(option => <option key={option.id} value={option.name}>{option.name}</option>)}
        </select>
      </label>
      {unavailable && (
        <>
          <p id={`${id}-error`} className={styles.error} role="alert">Không tải được danh sách khu vực.</p>
          <button className={styles.button} type="button" onClick={retry}>Thử lại</button>
        </>
      )}
    </div>
  );
}

export function CriteriaFields({ area, initial, minimumSize = 2, suggestedSize = minimumSize, purpose, onPurposeChange }: {
  area: ReturnType<typeof useOutingArea>;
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
      <AreaField {...area} />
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
    </dl>
  );
}
