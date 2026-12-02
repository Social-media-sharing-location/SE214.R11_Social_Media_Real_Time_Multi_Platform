"use client";
import { useEffect, useRef, useState } from "react";
import { Star } from "lucide-react";
import { api, ApiError, SessionChangedError } from "@/lib/api-client";
import { parseReviewRatingSummary, type ReviewRatingSummary } from "@/lib/place-contract";
import { createIdempotencyKey, mapTypedPostError } from "@/lib/place-post-contract";
import { normalizeLocale, translate, type Locale } from "@/lib/i18n";
import { Button } from "@/components/ui/button";

export type ReviewCommunityRatingProps = {
  reviewId: string;
  authorScore?: number;
  placeId?: string;
  own?: boolean;
  authenticated: boolean;
  canRate: boolean;
  placeClosed?: boolean;
  actingFanpageId?: string | null;
  fanpageModeHint?: string;
  locale?: Locale;
  refreshRevision?: number;
  onSummaryChange?: (summary: ReviewRatingSummary) => void;
  onRated?: (summary: ReviewRatingSummary) => void;
  submitRating?: (
    reviewId: string,
    score: number,
    idempotencyKey: string,
    placeId?: string,
  ) => Promise<ReviewRatingSummary>;
};

function formatDecimal(value: number): string {
  return Number.isInteger(value) ? `${value}.0` : value.toFixed(2).replace(/0$/, "");
}

export function ReviewCommunityRating({
  reviewId,
  authorScore,
  placeId,
  own = false,
  authenticated,
  canRate,
  placeClosed = false,
  actingFanpageId,
  fanpageModeHint,
  locale: localeProp,
  refreshRevision = 0,
  onSummaryChange,
  onRated,
  submitRating,
}: ReviewCommunityRatingProps) {
  const locale = normalizeLocale(localeProp);
  const t = (key: Parameters<typeof translate>[1], params?: Record<string, string | number>) =>
    translate(locale, key, params);

  const normalizedFanpageId = actingFanpageId?.trim() || null;
  const summaryKey = `${reviewId}:${normalizedFanpageId ?? ""}`;

  const [summaryState, setSummaryState] = useState<{ key: string; summary: ReviewRatingSummary } | null>(null);
  const [uiState, setUiState] = useState<{
    key: string;
    submitting: boolean;
    error: string;
    savedNotice: string;
  }>({ key: summaryKey, submitting: false, error: "", savedNotice: "" });

  const summary = summaryState?.key === summaryKey ? summaryState.summary : null;
  const submitting = uiState.key === summaryKey ? uiState.submitting : false;
  const error = uiState.key === summaryKey ? uiState.error : "";
  const savedNotice = uiState.key === summaryKey ? uiState.savedNotice : "";

  const onSummaryChangeRef = useRef(onSummaryChange);
  const onRatedRef = useRef(onRated);
  const latestKeyRef = useRef(summaryKey);
  const pendingKeyRef = useRef<{ reviewId: string; score: number; key: string } | null>(null);
  const fetchSeqRef = useRef(0);

  useEffect(() => {
    onSummaryChangeRef.current = onSummaryChange;
    onRatedRef.current = onRated;
  }, [onSummaryChange, onRated]);

  useEffect(() => {
    latestKeyRef.current = summaryKey;
    if (!reviewId || typeof api?.request !== "function") return;
    let active = true;
    const seq = ++fetchSeqRef.current;
    const targetKey = summaryKey;
    const query = normalizedFanpageId
      ? `?actingFanpageId=${encodeURIComponent(normalizedFanpageId)}`
      : "";
    void api
      .request<unknown>(`/api/reviews/${encodeURIComponent(reviewId)}/rating-summary${query}`, {
        anonymous: !authenticated && !normalizedFanpageId,
      })
      .then(raw => {
        if (!active || seq !== fetchSeqRef.current) return;
        const parsed = parseReviewRatingSummary(raw);
        if (parsed) {
          setSummaryState({ key: targetKey, summary: parsed });
          onSummaryChangeRef.current?.(parsed);
        }
      })
      .catch(cause => {
        if (!active || seq !== fetchSeqRef.current) return;
        if (cause instanceof SessionChangedError) return;
        const status = cause instanceof ApiError ? cause.status : 0;
        // Degrade silently when endpoint is unmounted, unauthenticated, or unreadable.
        if (status === 404 || status === 401 || status === 501) return;
      });
    return () => {
      active = false;
    };
  }, [reviewId, authenticated, normalizedFanpageId, summaryKey, refreshRevision]);

  const effectiveAuthorScore = summary?.authorScore ?? (typeof authorScore === "number" ? authorScore : null);
  const effectiveReviewScore = summary?.reviewScore ?? effectiveAuthorScore;
  const communityCount = summary?.communityCount ?? 0;
  const communityAverage = summary?.communityAverage ?? null;
  const weight = summary?.weight ?? 1;
  const myScore = summary?.myScore ?? null;
  const interactive = authenticated && !own && canRate && !placeClosed && !normalizedFanpageId;

  if (effectiveReviewScore === null && !summary) return null;

  async function handleRate(score: number) {
    if (!interactive || submitting) return;
    const targetReviewId = reviewId;
    const targetKey = summaryKey;
    setUiState({ key: targetKey, submitting: true, error: "", savedNotice: "" });
    const key =
      pendingKeyRef.current?.reviewId === targetReviewId && pendingKeyRef.current.score === score
        ? pendingKeyRef.current.key
        : createIdempotencyKey();
    pendingKeyRef.current = { reviewId: targetReviewId, score, key };
    try {
      const next = submitRating
        ? await submitRating(targetReviewId, score, key, placeId)
        : parseReviewRatingSummary(
            await api.request<unknown>(`/api/reviews/${encodeURIComponent(targetReviewId)}/community-rating`, {
              method: "PUT",
              headers: { "Idempotency-Key": key },
              body: { score },
            }),
          );
      if (!next) throw new ApiError("Invalid rating summary", 0);
      if (pendingKeyRef.current?.reviewId === targetReviewId && pendingKeyRef.current.key === key) {
        pendingKeyRef.current = null;
      }
      if (latestKeyRef.current !== targetKey) return;
      setSummaryState({ key: targetKey, summary: next });
      setUiState({ key: targetKey, submitting: false, error: "", savedNotice: t("rating.savedToast") });
      onSummaryChangeRef.current?.(next);
      onRatedRef.current?.(next);
    } catch (cause) {
      if (cause instanceof SessionChangedError) return;
      if (
        (cause as ApiError)?.code === "IDEMPOTENCY_KEY_REUSED" &&
        pendingKeyRef.current?.reviewId === targetReviewId &&
        pendingKeyRef.current.key === key
      ) {
        pendingKeyRef.current = null;
      }
      if (latestKeyRef.current !== targetKey) return;
      setUiState(prev =>
        prev.key === targetKey
          ? { ...prev, submitting: false, error: mapTypedPostError(cause, "rating", locale), savedNotice: "" }
          : prev,
      );
    } finally {
      if (latestKeyRef.current === targetKey) {
        setUiState(prev => (prev.key === targetKey && prev.submitting ? { ...prev, submitting: false } : prev));
      }
    }
  }

  let statusHint = "";
  if (placeClosed) statusHint = t("rating.closedDisabled");
  else if (normalizedFanpageId && fanpageModeHint) statusHint = fanpageModeHint;
  else if (own) statusHint = t("rating.ownDisabled");
  else if (!authenticated) statusHint = t("rating.guestPrompt");
  else if (!canRate) statusHint = t("rating.anonymousDisabled");

  return (
    <section
      className="mt-3 rounded-[16px] border border-[var(--border-subtle)] bg-[var(--surface-subtle)] p-3 text-xs text-[var(--text-main)]"
      data-testid="review-community-rating"
      data-review-id={reviewId}
    >
      <div className="flex flex-wrap items-center gap-x-3 gap-y-1.5 tabular-nums">
        {effectiveReviewScore !== null && (
          <span
            className="inline-flex items-center gap-1 rounded-full bg-[var(--score-amber-soft)] px-2.5 py-0.5 font-semibold text-[var(--score-amber)]"
            data-testid="rating-effective-score"
          >
            <Star className="size-3 fill-current" aria-hidden="true" />
            {t("rating.effectiveLabel")}: {formatDecimal(effectiveReviewScore)}/5
          </span>
        )}
        {effectiveAuthorScore !== null && (
          <span className="text-[var(--text-sub)]" data-testid="rating-author-score">
            {t("rating.authorLabel")}: <strong className="text-[var(--text-main)]">{effectiveAuthorScore}/5</strong>
          </span>
        )}
        <span className="text-[var(--text-sub)]" data-testid="rating-community-average">
          {communityCount > 0 && communityAverage !== null ? (
            <>
              {t("rating.communityLabel", { count: communityCount })}:{" "}
              <strong className="text-[var(--text-main)]">{formatDecimal(communityAverage)}/5</strong>
            </>
          ) : (
            t("rating.communityEmpty")
          )}
        </span>
        <span className="text-[var(--text-sub)]" data-testid="rating-community-count">
          n={communityCount}
        </span>
        <span className="text-[var(--text-sub)]" data-testid="rating-weight">
          {t("rating.weightLabel")}: <strong className="text-[var(--text-main)]">{formatDecimal(weight)}</strong>
        </span>
      </div>

      {interactive ? (
        <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2 border-t border-[var(--border-subtle)] pt-2">
          <span className="text-[11px] font-medium text-[var(--text-sub)]" data-testid="rating-my-status">
            {myScore !== null ? t("rating.yourRating", { score: myScore }) : t("rating.ratePrompt")}
          </span>
          <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("rating.ratePrompt")}>
            {[1, 2, 3, 4, 5].map(score => {
              const active = myScore === score;
              return (
                <Button
                  key={score}
                  type="button"
                  size="sm"
                  variant={active ? "default" : "outline"}
                  disabled={submitting}
                  data-community-rate-score={score}
                  aria-pressed={active ? "true" : "false"}
                  aria-label={t("composer.starAria", { score })}
                  className="h-7 min-w-8 rounded-full px-2 text-xs tabular-nums"
                  onClick={() => void handleRate(score)}
                >
                  {score}★
                </Button>
              );
            })}
          </div>
        </div>
      ) : statusHint ? (
        <p className="mt-2 border-t border-[var(--border-subtle)] pt-2 text-[11px] text-[var(--text-sub)]" data-testid="rating-readonly-hint">
          {statusHint}
        </p>
      ) : null}

      {savedNotice && !error && (
        <p className="mt-1.5 text-[11px] font-medium text-[var(--accent-ink)]" role="status">
          {savedNotice}
        </p>
      )}
      {error && (
        <p className="mt-1.5 text-[11px] font-medium text-[var(--danger)]" role="alert">
          {error}
        </p>
      )}
    </section>
  );
}
