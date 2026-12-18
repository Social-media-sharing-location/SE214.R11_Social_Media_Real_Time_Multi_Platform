"use client";

import { useEffect, useRef, useState } from "react";
import { X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { getMyTaste, hideTasteAspect } from "@/lib/taste-api";
import {
  LOW_CONFIDENCE,
  isHabit,
  percent,
  sentimentTone,
  strictnessTone,
  type TasteAspect,
  type TasteProfileDto,
} from "@/lib/taste-contract";
import { resolveLocaleTools, type CopyKey } from "@/lib/i18n";
import { useSocial } from "./social-provider";

type LoadState =
  | { status: "loading" }
  | { status: "error" }
  | { status: "ready"; taste: TasteProfileDto };

/**
 * "Gu của bạn": what the AI learned from the user's own reviews, with a "Không đúng" button per aspect.
 *
 * Flow: load the profile once -> render aspects (interest bar, strictness/sentiment wording, evidence quotes)
 * -> "Không đúng" calls the backend first, and only after it succeeded removes the aspect from the screen,
 * so what is shown always matches what is stored.
 */
export function TasteProfile({ onCorrection }: { onCorrection?: () => void } = {}) {
  const { t } = resolveLocaleTools(useSocial());
  const [state, setState] = useState<LoadState>({ status: "loading" });
  const [hideError, setHideError] = useState(false);
  const [hidingKeys, setHidingKeys] = useState<ReadonlySet<string>>(() => new Set());
  const [attempt, setAttempt] = useState(0);
  const pendingHideKeys = useRef<Set<string>>(new Set());

  useEffect(() => {
    let cancelled = false;
    getMyTaste().then(
      taste => { if (!cancelled) setState({ status: "ready", taste }); },
      () => { if (!cancelled) setState({ status: "error" }); },
    );
    return () => { cancelled = true; };
  }, [attempt]);

  function retry() {
    setState({ status: "loading" });
    setAttempt(previous => previous + 1);
  }

  async function hide(key: string) {
    if (pendingHideKeys.current.has(key)) return;
    pendingHideKeys.current.add(key);
    setHidingKeys(previous => new Set(previous).add(key));
    setHideError(false);
    try {
      await hideTasteAspect(key);
      setState(current =>
        current.status === "ready"
          ? { status: "ready", taste: { ...current.taste, aspects: current.taste.aspects.filter(a => a.key !== key) } }
          : current,
      );
      onCorrection?.();
    } catch {
      setHideError(true);
    } finally {
      pendingHideKeys.current.delete(key);
      setHidingKeys(previous => {
        if (!previous.has(key)) return previous;
        const next = new Set(previous);
        next.delete(key);
        return next;
      });
    }
  }

  return (
    <section className="space-y-4 text-sm" data-testid="taste-page" aria-label={t("taste.title")}>
      {state.status === "loading" && (
        <p role="status" data-testid="taste-loading">{t("taste.loading")}</p>
      )}
      {state.status === "error" && (
        <div role="alert" data-testid="taste-error" className="space-y-2">
          <p>{t("taste.loadError")}</p>
          <Button type="button" className="secondary-btn h-auto rounded-full" onClick={retry}>
            {t("shell.retry")}
          </Button>
        </div>
      )}
      {state.status === "ready" && (
        <TasteBody taste={state.taste} t={t} onHide={hide} hidingKeys={hidingKeys} hideError={hideError} />
      )}
    </section>
  );
}

type Translate = (key: CopyKey, params?: Record<string, string | number>) => string;

function TasteBody({
  taste,
  t,
  onHide,
  hidingKeys,
  hideError,
}: {
  taste: TasteProfileDto;
  t: Translate;
  onHide: (key: string) => void;
  hidingKeys: ReadonlySet<string>;
  hideError: boolean;
}) {
  return (
    <>
      {!taste.aiConfigured && (
        <p role="note" data-testid="taste-ai-off" className="page-intro">{t("taste.aiOff")}</p>
      )}
      {taste.aiConfigured && taste.analyzedReviews < taste.totalReviews && (
        <p role="status" data-testid="taste-progress" className="page-intro">
          {t("taste.progress", { analyzed: taste.analyzedReviews, total: taste.totalReviews })}
        </p>
      )}
      {taste.totalReviews === 0 && (
        <p data-testid="taste-empty">{t("taste.empty")}</p>
      )}
      {taste.categoryMix.length > 0 && (
        <div data-testid="taste-category-mix" className="space-y-2">
          <h2 className="text-sm font-semibold">{t("taste.categoryMixTitle")}</h2>
          <ul className="flex flex-wrap gap-2">
            {taste.categoryMix.map(category => (
              <li
                key={category.categoryId}
                className="rounded-full border px-3 py-1 text-xs font-medium"
                style={{
                  backgroundColor: "var(--surface-subtle)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-main)",
                }}
              >
                {`${category.label} · ${percent(category.share)}%`}
              </li>
            ))}
          </ul>
        </div>
      )}
      {hideError && (
        <p role="alert" data-testid="taste-hide-error" style={{ color: "var(--danger)" }}>
          {t("taste.hideFailed")}
        </p>
      )}
      {taste.totalReviews > 0 && taste.aspects.length === 0 && (
        <p data-testid="taste-no-aspects">{t("taste.noAspects")}</p>
      )}
      <ul className="space-y-3">
        {taste.aspects.map(aspect => (
          <AspectCard
            key={aspect.key}
            aspect={aspect}
            t={t}
            onHide={onHide}
            hiding={hidingKeys.has(aspect.key)}
          />
        ))}
      </ul>
    </>
  );
}

function AspectCard({
  aspect,
  t,
  onHide,
  hiding,
}: {
  aspect: TasteAspect;
  t: Translate;
  onHide: (key: string) => void;
  hiding: boolean;
}) {
  const strictness = strictnessTone(aspect);
  const sentiment = sentimentTone(aspect);
  return (
    <li
      data-testid={`taste-aspect-${aspect.key}`}
      className="space-y-2 rounded-xl border p-3.5"
      style={{
        backgroundColor: "var(--surface-solid)",
        borderColor: "var(--border-subtle)",
        color: "var(--text-main)",
      }}
    >
      <div className="flex items-center justify-between gap-2">
        <h3 className="font-semibold">{aspect.label}</h3>
        <Button
          type="button"
          variant="ghost"
          className="h-auto rounded-full"
          disabled={hiding}
          data-testid={`taste-hide-${aspect.key}`}
          aria-label={t("taste.notRightAria", { aspect: aspect.label })}
          onClick={() => onHide(aspect.key)}
        >
          <X size={14} aria-hidden="true" />
          {t("taste.notRight")}
        </Button>
      </div>
      <div
        role="meter"
        aria-label={t("taste.interestLabel", { percent: percent(aspect.interest) })}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={percent(aspect.interest)}
        className="h-2 w-full overflow-hidden rounded-full"
        style={{ backgroundColor: "var(--accent-soft)" }}
      >
        <div
          data-testid={`taste-bar-${aspect.key}`}
          className="h-full rounded-full"
          style={{ width: `${percent(aspect.interest)}%`, backgroundColor: "var(--accent)" }}
        />
      </div>
      <p className="text-xs" style={{ color: "var(--text-sub)" }}>
        {t("taste.interestLabel", { percent: percent(aspect.interest) })}
        {aspect.confidence < LOW_CONFIDENCE && ` · ${t("taste.lowConfidence")}`}
      </p>
      {strictness === "demanding" && <p className="text-sm">{t("taste.strictDemanding", { aspect: aspect.label })}</p>}
      {strictness === "easygoing" && <p className="text-sm">{t("taste.strictEasygoing", { aspect: aspect.label })}</p>}
      {sentiment === "negative" && (
        <p className="text-sm">{t(isHabit(aspect) ? "taste.sentimentNegative" : "taste.sentimentNegativeOnce", { aspect: aspect.label })}</p>
      )}
      {sentiment === "positive" && (
        <p className="text-sm">{t(isHabit(aspect) ? "taste.sentimentPositive" : "taste.sentimentPositiveOnce", { aspect: aspect.label })}</p>
      )}
      {aspect.evidence.map(quote => (
        <blockquote
          key={quote}
          className="border-l-2 pl-2.5 text-xs italic"
          style={{ borderColor: "var(--border-accent)", color: "var(--text-sub)" }}
        >
          {t("taste.evidence", { quote })}
        </blockquote>
      ))}
    </li>
  );
}
