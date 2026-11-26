import type { Locale } from "./i18n.ts";
import { CATEGORY_ATTRIBUTES } from "./place-post-contract.ts";
import { PROPOSAL_CATEGORIES } from "./proposal-contract.ts";

export const PLACE_RATING_THRESHOLDS = [3, 3.5, 4, 4.5] as const;
export type PlaceRatingThreshold = (typeof PLACE_RATING_THRESHOLDS)[number];

export type PlaceFilterQuery = {
  q?: string;
  categoryId?: string | null;
  minRating?: number | null;
  attributeIds?: readonly string[];
  amenityIds?: readonly string[];
  page?: number;
  size?: number;
};

export type PlaceFilterCapabilities = {
  attributesEnabled: boolean;
  amenitiesEnabled: boolean;
};

export const DEFAULT_PLACE_FILTER_CAPABILITIES: PlaceFilterCapabilities = {
  attributesEnabled: false,
  amenitiesEnabled: false,
};

export const AMENITY_SEAM_OPTIONS: readonly { id: string; labelVi: string; labelEn: string }[] = [
  { id: "wifi", labelVi: "Wi-Fi miễn phí", labelEn: "Free Wi-Fi" },
  { id: "parking", labelVi: "Chỗ giữ xe", labelEn: "Parking" },
  { id: "air-conditioning", labelVi: "Điều hòa", labelEn: "Air conditioning" },
  { id: "power-outlets", labelVi: "Ổ cắm điện", labelEn: "Power outlets" },
];

const ATTRIBUTE_LABELS_EN: Record<string, string> = {
  "drink-quality": "Drink quality",
  "quiet-space": "Quiet space",
  "study-work-friendly": "Study & work friendly",
  "service-quality": "Service quality",
  "food-quality": "Food quality",
  hygiene: "Hygiene",
  "comfortable-space": "Comfortable space",
  "staff-attitude": "Staff attitude",
  "style-variety": "Style variety",
  "value-for-money": "Value for money",
  "fitting-room": "Fitting room",
  "fashion-staff-attitude": "Staff attitude",
};

const MAX_QUERY_CODE_POINTS = 200;
const MAX_QUERY_KEYWORDS = 10;
const UNICODE_WHITESPACE_RE = /[\s\p{Z}]+/u;

export function attributeSeamOptionsForCategory(
  categoryId: string | null | undefined,
  locale: Locale,
): { id: string; label: string }[] {
  const source =
    categoryId && categoryId !== "all" && categoryId in CATEGORY_ATTRIBUTES
      ? CATEGORY_ATTRIBUTES[categoryId]
      : PROPOSAL_CATEGORIES.flatMap(category => CATEGORY_ATTRIBUTES[category.id] ?? []);
  return source.map(attr => ({
    id: attr.id,
    label: locale === "en" ? ATTRIBUTE_LABELS_EN[attr.id] ?? attr.label : attr.label,
  }));
}

export function validatePlaceSearchQuery(q: string, locale: Locale = "vi"): string | null {
  if ([...q].length > MAX_QUERY_CODE_POINTS) {
    return locale === "en"
      ? `Search query must be at most ${MAX_QUERY_CODE_POINTS} characters.`
      : `Từ khóa tìm kiếm tối đa ${MAX_QUERY_CODE_POINTS} ký tự.`;
  }
  const trimmed = q.trim();
  if (!trimmed) return null;
  const uniqueWords = new Set(trimmed.split(UNICODE_WHITESPACE_RE).filter(Boolean));
  if (uniqueWords.size > MAX_QUERY_KEYWORDS) {
    return locale === "en"
      ? `Search query supports at most ${MAX_QUERY_KEYWORDS} distinct keywords.`
      : `Tìm kiếm hỗ trợ tối đa ${MAX_QUERY_KEYWORDS} từ khóa khác nhau.`;
  }
  return null;
}

export function hasActivePlaceFilters(
  filter: Pick<PlaceFilterQuery, "q" | "categoryId" | "minRating" | "attributeIds" | "amenityIds">,
): boolean {
  if (typeof filter.q === "string" && filter.q.trim().length > 0) return true;
  if (typeof filter.categoryId === "string" && filter.categoryId.trim().length > 0 && filter.categoryId !== "all") {
    return true;
  }
  if (filter.minRating !== undefined && filter.minRating !== null) return true;
  if (filter.attributeIds && filter.attributeIds.length > 0) return true;
  if (filter.amenityIds && filter.amenityIds.length > 0) return true;
  return false;
}

function uniqueNonBlank(values?: readonly string[]): string[] {
  if (!values?.length) return [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const item of values) {
    if (typeof item !== "string") continue;
    const trimmed = item.trim();
    if (!trimmed || seen.has(trimmed)) continue;
    seen.add(trimmed);
    result.push(trimmed);
  }
  return result;
}

export function buildPlaceSearchPath(
  filter: PlaceFilterQuery,
  capabilities: PlaceFilterCapabilities = DEFAULT_PLACE_FILTER_CAPABILITIES,
): string {
  const page = filter.page ?? 0;
  const size = filter.size ?? 12;
  if (!Number.isSafeInteger(page) || page < 0) {
    throw new RangeError("page must be a non-negative integer");
  }
  if (!Number.isSafeInteger(size) || size < 1 || size > 100) {
    throw new RangeError("size must be an integer between 1 and 100");
  }
  if (filter.minRating !== undefined && filter.minRating !== null) {
    if (typeof filter.minRating !== "number" || !Number.isFinite(filter.minRating) || filter.minRating < 1 || filter.minRating > 5) {
      throw new RangeError("minRating must be a finite number between 1 and 5");
    }
  }

  const pairs: string[] = [];
  const q = typeof filter.q === "string" ? filter.q.trim() : "";
  if (q) {
    pairs.push(`q=${encodeURIComponent(q)}`);
  }
  const categoryId = typeof filter.categoryId === "string" ? filter.categoryId.trim() : "";
  if (categoryId && categoryId !== "all") {
    pairs.push(`categoryId=${encodeURIComponent(categoryId)}`);
  }
  if (filter.minRating !== undefined && filter.minRating !== null) {
    pairs.push(`minRating=${encodeURIComponent(String(filter.minRating))}`);
  }
  if (capabilities.attributesEnabled) {
    for (const id of uniqueNonBlank(filter.attributeIds)) {
      pairs.push(`attributeIds=${encodeURIComponent(id)}`);
    }
  }
  if (capabilities.amenitiesEnabled) {
    for (const id of uniqueNonBlank(filter.amenityIds)) {
      pairs.push(`amenityIds=${encodeURIComponent(id)}`);
    }
  }
  pairs.push(`page=${page}`, `size=${size}`);
  return `/api/places?${pairs.join("&")}`;
}
