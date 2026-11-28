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

export type AmenityDefinition = {
  id: string;
  name: string;
};

export const DEFAULT_PLACE_FILTER_CAPABILITIES: PlaceFilterCapabilities = {
  attributesEnabled: false,
  amenitiesEnabled: false,
};

export const AMENITY_SEAM_OPTIONS: readonly { id: string; labelVi: string; labelEn: string }[] = [
  { id: "wifi", labelVi: "Wi-Fi miễn phí", labelEn: "Free Wi-Fi" },
  { id: "parking", labelVi: "Chỗ đỗ xe", labelEn: "Parking" },
  { id: "air-conditioning", labelVi: "Máy lạnh", labelEn: "Air conditioning" },
  { id: "power-outlets", labelVi: "Ổ cắm điện", labelEn: "Power outlets" },
  { id: "outdoor-seating", labelVi: "Chỗ ngồi ngoài trời", labelEn: "Outdoor seating" },
  { id: "card-payment", labelVi: "Thanh toán thẻ / QR", labelEn: "Card / QR payment" },
  { id: "delivery", labelVi: "Giao hàng", labelEn: "Delivery" },
  { id: "takeaway", labelVi: "Mang đi", labelEn: "Takeaway" },
  { id: "fitting-room", labelVi: "Phòng thử đồ", labelEn: "Fitting room" },
  { id: "pet-friendly", labelVi: "Thân thiện thú cưng", labelEn: "Pet-friendly" },
];

export const CANONICAL_AMENITY_OPTIONS = AMENITY_SEAM_OPTIONS;

const AMENITY_LABELS_VI: Record<string, string> = Object.fromEntries(
  CANONICAL_AMENITY_OPTIONS.map(option => [option.id, option.labelVi]),
);

const AMENITY_LABELS_EN: Record<string, string> = Object.fromEntries(
  CANONICAL_AMENITY_OPTIONS.map(option => [option.id, option.labelEn]),
);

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
  "fitting-room": "Fitting room experience",
  "fashion-staff-attitude": "Staff attitude",
};

const ALL_CATEGORY_DISAMBIGUATED_ATTRS: Record<string, { vi: string; en: string }> = {
  "staff-attitude": {
    vi: "Thái độ nhân viên (Ẩm thực)",
    en: "Staff attitude (Food)",
  },
  "fashion-staff-attitude": {
    vi: "Thái độ nhân viên (Thời trang)",
    en: "Staff attitude (Fashion)",
  },
};

const MAX_QUERY_CODE_POINTS = 200;
const MAX_QUERY_KEYWORDS = 10;
const MAX_FILTER_IDS = 20;
const UNICODE_WHITESPACE_RE = /[\s\p{Z}]+/u;

export function parseAmenityList(value: unknown): AmenityDefinition[] | null {
  if (!Array.isArray(value) || value.length === 0) return null;
  const seen = new Set<string>();
  const result: AmenityDefinition[] = [];
  for (const item of value) {
    if (typeof item !== "object" || item === null || Array.isArray(item)) return null;
    const rawId = (item as { id?: unknown }).id;
    const rawName = (item as { name?: unknown }).name;
    if (typeof rawId !== "string" || typeof rawName !== "string") return null;
    const id = rawId.trim().toLowerCase();
    const name = rawName.trim();
    if (!id || !name) return null;
    if (seen.has(id)) continue;
    seen.add(id);
    result.push({ id, name });
  }
  return result.length > 0 ? result : null;
}

export function amenityDisplayName(id: string, serverName: string | undefined, locale: Locale): string {
  const normalizedId = id.trim().toLowerCase();
  const trimmedServer = serverName?.trim();
  if (locale === "en") {
    return AMENITY_LABELS_EN[normalizedId] ?? (trimmedServer || normalizedId);
  }
  return trimmedServer || AMENITY_LABELS_VI[normalizedId] || normalizedId;
}

export function attributeSeamOptionsForCategory(
  categoryId: string | null | undefined,
  locale: Locale,
): { id: string; label: string }[] {
  const isAll = !categoryId || categoryId === "all" || !(categoryId in CATEGORY_ATTRIBUTES);
  const source = isAll
    ? PROPOSAL_CATEGORIES.flatMap(category => CATEGORY_ATTRIBUTES[category.id] ?? [])
    : CATEGORY_ATTRIBUTES[categoryId];
  return source.map(attr => {
    if (isAll && attr.id in ALL_CATEGORY_DISAMBIGUATED_ATTRS) {
      const labels = ALL_CATEGORY_DISAMBIGUATED_ATTRS[attr.id];
      return { id: attr.id, label: locale === "en" ? labels.en : labels.vi };
    }
    return {
      id: attr.id,
      label: locale === "en" ? ATTRIBUTE_LABELS_EN[attr.id] ?? attr.label : attr.label,
    };
  });
}

export const attributeOptionsForCategory = attributeSeamOptionsForCategory;

export function pruneAttributeIdsForCategory(selected: readonly string[], categoryId: string): string[] {
  if (!categoryId || categoryId === "all" || !(categoryId in CATEGORY_ATTRIBUTES)) {
    return [...selected];
  }
  const allowed = new Set(CATEGORY_ATTRIBUTES[categoryId].map(attr => attr.id));
  return selected.filter(id => allowed.has(id));
}

export function toggleFilterId(selected: readonly string[], id: string): string[] {
  return selected.includes(id) ? selected.filter(item => item !== id) : [...selected, id];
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
  if (uniqueNonBlank(filter.attributeIds).length > 0) return true;
  if (uniqueNonBlank(filter.amenityIds, true).length > 0) return true;
  return false;
}

function uniqueNonBlank(values?: readonly string[], lowercase = false): string[] {
  if (!values?.length) return [];
  const seen = new Set<string>();
  const result: string[] = [];
  for (const item of values) {
    if (typeof item !== "string") continue;
    const trimmed = item.trim();
    if (!trimmed) continue;
    const normalized = lowercase ? trimmed.toLowerCase() : trimmed;
    if (seen.has(normalized)) continue;
    seen.add(normalized);
    result.push(normalized);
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
    const attrs = uniqueNonBlank(filter.attributeIds);
    if (attrs.length > MAX_FILTER_IDS) {
      throw new RangeError(`attributeIds must have at most ${MAX_FILTER_IDS} items`);
    }
    for (const id of attrs) {
      pairs.push(`attributeIds=${encodeURIComponent(id)}`);
    }
  }
  if (capabilities.amenitiesEnabled) {
    const amens = uniqueNonBlank(filter.amenityIds, true);
    if (amens.length > MAX_FILTER_IDS) {
      throw new RangeError(`amenityIds must have at most ${MAX_FILTER_IDS} items`);
    }
    for (const id of amens) {
      pairs.push(`amenityIds=${encodeURIComponent(id)}`);
    }
  }
  pairs.push(`page=${page}`, `size=${size}`);
  return `/api/places?${pairs.join("&")}`;
}
