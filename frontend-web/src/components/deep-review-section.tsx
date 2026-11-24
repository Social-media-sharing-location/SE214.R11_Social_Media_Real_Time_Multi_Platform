"use client";

import { useEffect, useRef, useState } from "react";
import { ChevronDown, Plus, Star, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { attributesForCategory, type DeepReviewDraftRow } from "@/lib/place-post-contract";

function firstUnselected(categoryId: string | null, rows: readonly DeepReviewDraftRow[]): string | null {
  const taken = new Set(rows.map(row => row.attributeId));
  return attributesForCategory(categoryId).find(attribute => !taken.has(attribute.id))?.id ?? null;
}

/**
 * Progressive deep review (FR-14 / BR-31 / BR-41).
 * Collapsed by default; opening suggests exactly one attribute for the target's
 * `primaryCategoryId` with an unset score — never a default 3 stars.
 */
export function DeepReviewSection({
  categoryId,
  rows,
  onChange,
  disabled,
}: {
  categoryId: string | null;
  rows: readonly DeepReviewDraftRow[];
  onChange: (next: DeepReviewDraftRow[]) => void;
  disabled?: boolean;
}) {
  const [expanded, setExpanded] = useState(false);
  const previousCategory = useRef(categoryId);

  useEffect(() => {
    if (previousCategory.current === categoryId) return;
    previousCategory.current = categoryId;
    const allowed = new Set(attributesForCategory(categoryId).map(attribute => attribute.id));
    const kept = rows.filter(row => allowed.has(row.attributeId));
    const dropped = kept.length !== rows.length;
    const suggestion = expanded ? firstUnselected(categoryId, kept) : null;
    const next = suggestion ? [...kept, { attributeId: suggestion, score: null }] : kept;
    if (dropped || next.length !== rows.length) onChange(next);
  }, [categoryId, expanded, rows, onChange]);

  const options = attributesForCategory(categoryId);
  const labels = new Map(options.map(attribute => [attribute.id, attribute.label]));
  const available = options.filter(attribute => !rows.some(row => row.attributeId === attribute.id));
  const unratedCount = rows.filter(row => row.score === null).length;

  function update(next: DeepReviewDraftRow[]) {
    onChange(next);
  }

  function toggle() {
    const opening = !expanded;
    setExpanded(opening);
    if (opening && rows.length === 0) {
      const suggestion = firstUnselected(categoryId, rows);
      if (suggestion) update([{ attributeId: suggestion, score: null }]);
    }
  }

  function addAttribute() {
    const next = firstUnselected(categoryId, rows);
    if (next) update([...rows, { attributeId: next, score: null }]);
  }

  return (
    <section className="deep-review-section space-y-2 rounded-lg border border-border p-3" aria-label="Đánh giá chuyên sâu">
      <Button
        type="button"
        id="deepReviewToggle"
        variant="ghost"
        className="h-auto w-full justify-between p-0"
        aria-expanded={expanded}
        aria-controls="deepReviewPanel"
        disabled={disabled}
        onClick={toggle}
      >
        <span>Đánh giá chuyên sâu (tùy chọn)</span>
        <ChevronDown size={16} aria-hidden="true" />
      </Button>

      {expanded && (
        <div id="deepReviewPanel" className="flex flex-col gap-2">
          {rows.length === 0 && (
            <p className="text-sm text-muted-foreground">
              Chưa chọn thuộc tính nào. Bài đánh giá chỉ gửi điểm sao tổng.
            </p>
          )}
          {rows.map(row => {
            const label = labels.get(row.attributeId) ?? row.attributeId;
            return (
              <div key={row.attributeId} className="flex flex-wrap items-center gap-2" data-attribute-id={row.attributeId}>
                <span className="text-sm font-medium">{label}</span>
                <div role="group" aria-label={`Điểm cho ${label}`} className="flex items-center gap-0.5">
                  {[1, 2, 3, 4, 5].map(score => (
                    <Button
                      key={score}
                      type="button"
                      variant="ghost"
                      size="icon"
                      className="h-7 w-7"
                      data-score={score}
                      aria-label={`${label} ${score} sao`}
                      aria-pressed={row.score === score}
                      disabled={disabled}
                      onClick={() => update(rows.map(item => (item.attributeId === row.attributeId ? { ...item, score } : item)))}
                    >
                      <Star size={14} aria-hidden="true" fill={row.score !== null && score <= row.score ? "currentColor" : "none"} />
                    </Button>
                  ))}
                </div>
                {row.score === null && (
                  <span data-attribute-unrated="true" className="text-xs text-muted-foreground">
                    Chưa chọn sao — sẽ không gửi kèm
                  </span>
                )}
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  className="h-auto p-0"
                  aria-label={`Bỏ ${label}`}
                  disabled={disabled}
                  onClick={() => update(rows.filter(item => item.attributeId !== row.attributeId))}
                >
                  <X size={14} aria-hidden="true" />
                  <span>Bỏ</span>
                </Button>
              </div>
            );
          })}
          {unratedCount > 0 && (
            <p role="status" data-testid="deep-review-unrated-summary" className="text-xs text-muted-foreground">
              {`Có ${unratedCount} thuộc tính chưa chọn sao — các mục này sẽ bị bỏ qua khi đăng.`}
            </p>
          )}
          <Button
            type="button"
            id="deepReviewAdd"
            variant="outline"
            size="sm"
            className="h-auto self-start"
            disabled={disabled || available.length === 0}
            onClick={addAttribute}
          >
            <Plus size={14} aria-hidden="true" />
            <span>Thêm thuộc tính</span>
          </Button>
        </div>
      )}
    </section>
  );
}
