// Contract of "Gu của bạn" (SE214-80): GET /api/recommendations/me/taste.
// The server computes everything; this file only validates the reply and holds the display rules.

export type TasteAspect = {
  key: string;
  label: string;
  official: boolean;
  /** 0..1: how much the user cares (already shrunk towards the platform habit by the server). */
  interest: number;
  /** Official attributes only: mean of (user's score - place average). Negative = demanding. */
  strictness: number | null;
  /** -1..1: mean sentiment of what the user wrote about it; null if never mentioned in text. */
  sentiment: number | null;
  /** 0..1: how much evidence backs `interest`. */
  confidence: number;
  /** How many of the user's reviews rated or mentioned it; 1 means a single data point. */
  supportingReviews: number;
  evidence: string[];
};

export type TasteCategoryShare = { categoryId: string; label: string; share: number };

export type TasteProfileDto = {
  aiConfigured: boolean;
  analyzedReviews: number;
  totalReviews: number;
  categoryMix: TasteCategoryShare[];
  aspects: TasteAspect[];
};

/** |strictness| (rating points) from which wording like "khó tính" is justified. */
export const STRICTNESS_THRESHOLD = 0.5;
/** |sentiment| from which "hay khen / hay phàn nàn" is justified. */
export const SENTIMENT_THRESHOLD = 0.3;
/** From this many supporting reviews on, wording may say "thường" (usually) instead of "từng" (once). */
export const HABIT_MIN_REVIEWS = 2;
/** Below this confidence the UI tells the user the AI is still unsure. */
export const LOW_CONFIDENCE = 0.5;

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isFraction(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= 0 && value <= 1;
}

function nullableNumber(value: unknown): number | null | undefined {
  if (value === undefined || value === null) return null;
  return typeof value === "number" && Number.isFinite(value) ? value : undefined;
}

function parseAspect(value: unknown): TasteAspect | null {
  if (!isPlainObject(value)) return null;
  const { key, label, official, interest, confidence, supportingReviews, evidence } = value;
  const strictness = nullableNumber(value.strictness);
  const sentiment = nullableNumber(value.sentiment);
  if (
    typeof key !== "string" || !key ||
    typeof label !== "string" || !label ||
    typeof official !== "boolean" ||
    !isFraction(interest) || !isFraction(confidence) ||
    !Number.isSafeInteger(supportingReviews) || (supportingReviews as number) < 0 ||
    strictness === undefined || sentiment === undefined ||
    !Array.isArray(evidence) || !evidence.every(quote => typeof quote === "string")
  ) {
    return null;
  }
  return { key, label, official, interest, strictness, sentiment, confidence, supportingReviews: supportingReviews as number, evidence };
}

function parseCategoryShare(value: unknown): TasteCategoryShare | null {
  if (!isPlainObject(value)) return null;
  const { categoryId, label, share } = value;
  if (typeof categoryId !== "string" || typeof label !== "string" || !isFraction(share)) return null;
  return { categoryId, label, share };
}

function parseList<T>(value: unknown, parseItem: (item: unknown) => T | null): T[] | null {
  if (!Array.isArray(value)) return null;
  const parsed = value.map(parseItem);
  return parsed.every(item => item !== null) ? (parsed as T[]) : null;
}

/** Returns null when the reply is not a valid taste profile, so callers can show an error instead of garbage. */
export function parseTasteProfile(value: unknown): TasteProfileDto | null {
  if (!isPlainObject(value)) return null;
  const { aiConfigured, analyzedReviews, totalReviews } = value;
  const categoryMix = parseList(value.categoryMix, parseCategoryShare);
  const aspects = parseList(value.aspects, parseAspect);
  if (
    typeof aiConfigured !== "boolean" ||
    !Number.isSafeInteger(analyzedReviews) || (analyzedReviews as number) < 0 ||
    !Number.isSafeInteger(totalReviews) || (totalReviews as number) < 0 ||
    !categoryMix || !aspects
  ) {
    return null;
  }
  return { aiConfigured, analyzedReviews: analyzedReviews as number, totalReviews: totalReviews as number, categoryMix, aspects };
}

export type StrictnessTone = "demanding" | "easygoing" | null;
export type SentimentTone = "negative" | "positive" | null;

/** Only official attributes have strictness; small gaps are not worth a label. */
export function strictnessTone(aspect: TasteAspect): StrictnessTone {
  if (aspect.strictness === null) return null;
  if (aspect.strictness <= -STRICTNESS_THRESHOLD) return "demanding";
  if (aspect.strictness >= STRICTNESS_THRESHOLD) return "easygoing";
  return null;
}

export function sentimentTone(aspect: TasteAspect): SentimentTone {
  if (aspect.sentiment === null) return null;
  if (aspect.sentiment <= -SENTIMENT_THRESHOLD) return "negative";
  if (aspect.sentiment >= SENTIMENT_THRESHOLD) return "positive";
  return null;
}

export function percent(fraction: number): number {
  return Math.round(fraction * 100);
}

/** "Bạn thường ..." needs a pattern; with a single supporting review only "Bạn từng ..." is honest. */
export function isHabit(aspect: TasteAspect): boolean {
  return aspect.supportingReviews >= HABIT_MIN_REVIEWS;
}
