"use client";
import Link from "next/link";
import { useRef, useState } from "react";
import { Compass, ExternalLink, MapPin, PenSquare, RotateCcw, Star } from "lucide-react";
import { Button } from "./ui/button";
import { useSocial } from "./social-provider";
import { assetUrl } from "@/lib/adapters";
import { monogramAvatarDataUrl, resolveAvatarSrc } from "@/lib/avatar";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import {
  buildGoogleMapsDirectionsUrl,
  businessStatusLabel,
  formatCoordinate,
  type PlaceBusinessStatus,
  type PlaceDetail,
  type PlaceRecordStatus,
} from "@/lib/place-contract";
import { canPostToTarget } from "@/lib/place-post-contract";
import { mapRelationshipError } from "@/lib/social-relationship-contract";
import type { Post } from "@/lib/types";

export interface SpatialSpot {
  id: string;
  name: string;
  categoryId: string;
  address: string;
  latitude: number | null;
  longitude: number | null;
  score: number | null;
  reviewCount: number;
  businessStatus?: PlaceBusinessStatus;
  statusLabel?: string;
  isLandmark: boolean;
}

type LandmarkSeed = {
  id: string;
  name: string;
  categoryId: string;
  addressVi: string;
  addressEn: string;
  latitude: number;
  longitude: number;
  score: number;
  reviewCount: number;
};

const SAIGON_LANDMARKS: readonly LandmarkSeed[] = [
  {
    id: "saigon-goc-san",
    name: "Cà phê Góc Sân",
    categoryId: "cafe",
    addressVi: "18B Nguyễn Thị Minh Khai, Quận 1",
    addressEn: "18B Nguyen Thi Minh Khai, District 1",
    latitude: 10.7824,
    longitude: 106.7019,
    score: 4.8,
    reviewCount: 42,
  },
  {
    id: "saigon-dang-tat",
    name: "Tiệm Cơm Nhà Đặng Tất",
    categoryId: "restaurant-food",
    addressVi: "44 Đặng Tất, Tân Định, Quận 1",
    addressEn: "44 Dang Tat, Tan Dinh, District 1",
    latitude: 10.7908,
    longitude: 106.6914,
    score: 4.7,
    reviewCount: 29,
  },
  {
    id: "saigon-lua-nho",
    name: "Lụa Nhỏ Studio",
    categoryId: "fashion-store",
    addressVi: "26 Xuân Thủy, Thảo Điền, Thủ Đức",
    addressEn: "26 Xuan Thuy, Thao Dien, Thu Duc",
    latitude: 10.8037,
    longitude: 106.7341,
    score: 4.9,
    reviewCount: 18,
  },
  {
    id: "saigon-bun-bo-284",
    name: "Bún Bò Hẻm 284",
    categoryId: "restaurant-food",
    addressVi: "284 Trần Hưng Đạo, Quận 5",
    addressEn: "284 Tran Hung Dao, District 5",
    latitude: 10.7554,
    longitude: 106.6746,
    score: 4.6,
    reviewCount: 51,
  },
];

const PIN_POSITIONS: readonly { x: number; y: number }[] = [
  { x: 44, y: 34 },
  { x: 56, y: 40 },
  { x: 78, y: 27 },
  { x: 24, y: 55 },
  { x: 38, y: 48 },
  { x: 64, y: 31 },
];

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    const tools = resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void });
    return { locale: tools.locale, t: tools.t };
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) => (typeof translate === "function" ? translate(DEFAULT_LOCALE, key, params) : String(key)),
  };
}

function safeAvatarSrc(avatar?: string, name?: string): string {
  if (typeof resolveAvatarSrc === "function") return resolveAvatarSrc(avatar, name);
  return typeof assetUrl === "function" ? assetUrl(avatar) : avatar || "";
}

function safeMonogramFallback(name?: string): string {
  if (typeof monogramAvatarDataUrl === "function") return monogramAvatarDataUrl(name);
  const label = (name || "VS").trim().slice(0, 2).toUpperCase() || "VS";
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64"><rect width="64" height="64" rx="32" fill="#0d9488"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#ffffff" font-family="system-ui,sans-serif" font-size="24" font-weight="700">${label}</text></svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}

export type PlaceMetadataRecord = {
  id?: string;
  name?: string;
  primaryCategoryId?: string;
  secondaryCategoryIds?: string[];
  businessStatus?: PlaceBusinessStatus;
  recordStatus?: PlaceRecordStatus;
  address?: string;
  latitude?: number | null;
  longitude?: number | null;
  location?: {
    address?: string;
    latitude?: number | null;
    longitude?: number | null;
  };
  rating?: number | null;
  reviewCount?: number;
};

function localizeBusinessStatus(status: PlaceBusinessStatus | undefined, locale: Locale, openLabel: string): string {
  if (!status || status === "ACTIVE") return openLabel;
  if (locale === "en") {
    if (status === "TEMPORARILY_CLOSED") return "Temporarily closed";
    if (status === "PERMANENTLY_CLOSED") return "Permanently closed";
    if (status === "RELOCATED") return "Relocated";
  }
  return typeof businessStatusLabel === "function" ? businessStatusLabel(status) : status;
}

function formatSpotDisplayName(spot: SpatialSpot, locale: Locale): string {
  const trimmed = spot.name.trim();
  if (!trimmed || (trimmed === spot.id && /^place[-_]/i.test(trimmed))) {
    return locale === "en" ? "Pinned place" : "Địa điểm đã gắn";
  }
  return trimmed;
}

export function deriveSpatialSpots(
  posts: readonly Post[],
  locale: Locale,
  placesById?: Record<string, PlaceMetadataRecord>,
): SpatialSpot[] {
  const safeLoc: Locale = locale === "en" ? "en" : "vi";
  const openLabel = typeof translate === "function"
    ? translate(safeLoc, "map.openNow")
    : safeLoc === "en"
      ? "Open now"
      : "Đang mở cửa";
  const cityFallback = typeof translate === "function"
    ? translate(safeLoc, "map.cityLabel")
    : safeLoc === "en"
      ? "Ho Chi Minh City"
      : "TP. Hồ Chí Minh";

  const bucket = new Map<
    string,
    { id: string; name: string; address: string; scores: number[]; count: number }
  >();

  for (const post of posts) {
    if (!post.placeId) continue;
    const existing = bucket.get(post.placeId);
    const label = post.location?.trim() || post.placeId;
    if (!existing) {
      bucket.set(post.placeId, {
        id: post.placeId,
        name: label,
        address: cityFallback,
        scores: typeof post.authorScore === "number" ? [post.authorScore] : [],
        count: post.postType === "REVIEW" ? 1 : 0,
      });
    } else {
      if (existing.name === existing.id && post.location?.trim()) {
        existing.name = post.location.trim();
      }
      if (typeof post.authorScore === "number") {
        existing.scores.push(post.authorScore);
      }
      if (post.postType === "REVIEW") {
        existing.count += 1;
      }
    }
  }

  const derived: SpatialSpot[] = [...bucket.values()].map(entry => {
    const resolved = placesById?.[entry.id];
    const resolvedName = resolved?.name?.trim();
    const resolvedAddress = resolved?.location?.address?.trim() || resolved?.address?.trim();
    const resolvedCategory = resolved?.primaryCategoryId?.trim();
    const rawLat = resolved?.location ? resolved.location.latitude : resolved?.latitude;
    const rawLng = resolved?.location ? resolved.location.longitude : resolved?.longitude;
    const hasCoords =
      typeof rawLat === "number" &&
      Number.isFinite(rawLat) &&
      typeof rawLng === "number" &&
      Number.isFinite(rawLng);

    const avg = entry.scores.length
      ? Math.round((entry.scores.reduce((sum, s) => sum + s, 0) / entry.scores.length) * 10) / 10
      : null;
    const fallbackScore =
      typeof resolved?.rating === "number" && Number.isFinite(resolved.rating)
        ? Math.round(resolved.rating * 10) / 10
        : null;
    const fallbackReviews =
      typeof resolved?.reviewCount === "number" && Number.isFinite(resolved.reviewCount)
        ? Math.max(0, Math.trunc(resolved.reviewCount))
        : 0;

    const resolvedStatus = resolved?.businessStatus;

    return {
      id: entry.id,
      name: resolvedName || entry.name,
      categoryId: resolvedCategory || "cafe",
      address: resolvedAddress || entry.address,
      latitude: hasCoords ? rawLat : null,
      longitude: hasCoords ? rawLng : null,
      score: avg ?? fallbackScore,
      reviewCount: Math.max(entry.count, fallbackReviews),
      businessStatus: resolvedStatus,
      statusLabel: localizeBusinessStatus(resolvedStatus, safeLoc, openLabel),
      isLandmark: false,
    };
  });

  if (derived.length < 3) {
    const sampleLabel = safeLoc === "en" ? "Featured sample" : "Gợi ý nổi bật";
    for (const seed of SAIGON_LANDMARKS) {
      if (derived.some(spot => spot.id === seed.id)) continue;
      derived.push({
        id: seed.id,
        name: seed.name,
        categoryId: seed.categoryId,
        address: safeLoc === "en" ? seed.addressEn : seed.addressVi,
        latitude: seed.latitude,
        longitude: seed.longitude,
        score: seed.score,
        reviewCount: seed.reviewCount,
        statusLabel: sampleLabel,
        isLandmark: true,
      });
      if (derived.length >= 4) break;
    }
  }

  return derived.slice(0, 6);
}

function toPlaceDetail(spot: SpatialSpot, locale: Locale): PlaceDetail {
  return {
    id: spot.id,
    name: formatSpotDisplayName(spot, locale),
    primaryCategoryId: spot.categoryId || "cafe",
    secondaryCategoryIds: [],
    businessStatus: spot.businessStatus ?? "ACTIVE",
    recordStatus: "ACTIVE",
    location: {
      address: spot.address,
      latitude: spot.latitude,
      longitude: spot.longitude,
    },
  };
}

export function SpatialMapRail({
  activePlaceId,
  onSelectPlace,
}: {
  activePlaceId: string | null;
  onSelectPlace: (placeId: string) => void;
}) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const {
    self,
    feedPosts = [],
    placesById = {},
    people = [],
    following = [],
    blocked = [],
    toggleFollow,
    openComposerForPlace,
    setToast,
  } = social;

  const [zoom, setZoom] = useState(1);
  const [pendingUser, setPendingUser] = useState("");
  const pendingRef = useRef(false);

  const spots = deriveSpatialSpots(feedPosts, locale, placesById);
  const activeSpot = spots.find(spot => spot.id === activePlaceId) ?? spots[0] ?? null;
  const resolvedActivePlace: PlaceDetail | null =
    activeSpot && !activeSpot.isLandmark
      ? (placesById[activeSpot.id] ?? toPlaceDetail(activeSpot, locale))
      : null;
  const sharePermission =
    resolvedActivePlace && typeof canPostToTarget === "function"
      ? canPostToTarget({ kind: "place", place: resolvedActivePlace }, "SHARE")
      : { allowed: true as const };
  const reviewPermission =
    resolvedActivePlace && typeof canPostToTarget === "function"
      ? canPostToTarget({ kind: "place", place: resolvedActivePlace }, "REVIEW")
      : { allowed: true as const };
  const isClosedSpot = Boolean(activeSpot?.businessStatus && activeSpot.businessStatus !== "ACTIVE");

  const suggestions = people
    .filter(person => person.id && person.id !== self.id && !blocked.includes(person.id))
    .slice(0, 3);

  const directionsUrl = activeSpot
    ? buildGoogleMapsDirectionsUrl(activeSpot.latitude, activeSpot.longitude)
    : null;

  async function handleFollow(userId: string) {
    if (pendingRef.current) return;
    pendingRef.current = true;
    setPendingUser(userId);
    try {
      await toggleFollow(userId);
    } catch (cause) {
      setToast(mapRelationshipError(cause, "follow"), true);
    } finally {
      pendingRef.current = false;
      setPendingUser("");
    }
  }

  const clampZoom = (next: number) => Math.min(1.6, Math.max(1, Math.round(next * 10) / 10));

  return (
    <aside
      data-testid="spatial-map-rail"
      className="flex flex-col gap-4 min-w-0 lg:sticky lg:top-[84px]"
      aria-label={t("map.ariaLabel")}
    >
      <div className="bento-shell">
        <div
          className="bento-core relative overflow-hidden flex flex-col justify-between min-h-[420px] sm:min-h-[480px] lg:h-[calc(100dvh-250px)] lg:max-h-[680px]"
          style={{ backgroundColor: "var(--map-land)" }}
        >
          {/* Top floating city telemetry & zoom controls */}
          <div className="relative z-20 p-3 flex items-start justify-between gap-2 pointer-events-none">
            <div className="flex flex-wrap items-center gap-1.5 pointer-events-auto min-w-0 max-w-[78%]">
              <div className="inspector-glass rounded-full px-3 py-1.5 flex items-center gap-2 min-w-0 max-w-full">
                <span
                  className="w-2 h-2 rounded-full shrink-0"
                  style={{ backgroundColor: "var(--status-open)" }}
                />
                <span className="text-xs font-semibold truncate" style={{ color: "var(--text-main)" }}>
                  {t("map.cityLabel")}
                </span>
                {activeSpot && activeSpot.latitude !== null && activeSpot.longitude !== null && (
                  <span
                    className="hidden sm:inline text-[11px] tabular-nums truncate"
                    style={{ color: "var(--text-sub)" }}
                  >
                    {formatCoordinate(activeSpot.latitude)}°N · {formatCoordinate(activeSpot.longitude)}°E
                  </span>
                )}
              </div>
              <Link
                href="/places"
                data-testid="spatial-explore-places-link"
                className="inspector-glass rounded-full px-3 py-1.5 inline-flex items-center gap-1.5 text-xs font-semibold no-underline shrink-0"
                style={{ color: "var(--accent-ink)" }}
              >
                <Compass size={12} aria-hidden="true" />
                <span>{t("places.discoverCta")}</span>
              </Link>
            </div>

            <div className="flex flex-col gap-1.5 pointer-events-auto shrink-0">
              <button
                type="button"
                className="inspector-glass w-8 h-8 rounded-full flex items-center justify-center tabular-nums text-sm font-semibold hover:opacity-90 active:scale-95"
                style={{ color: "var(--text-main)", transition: "transform 0.2s var(--ease-spring)" }}
                aria-label={t("map.zoomIn")}
                onClick={() => setZoom(current => clampZoom(current + 0.2))}
              >
                +
              </button>
              <button
                type="button"
                className="inspector-glass w-8 h-8 rounded-full flex items-center justify-center tabular-nums text-sm font-semibold hover:opacity-90 active:scale-95"
                style={{ color: "var(--text-main)", transition: "transform 0.2s var(--ease-spring)" }}
                aria-label={t("map.zoomOut")}
                onClick={() => setZoom(current => clampZoom(current - 0.2))}
              >
                −
              </button>
              <button
                type="button"
                className="inspector-glass w-8 h-8 rounded-full flex items-center justify-center hover:opacity-90 active:scale-95"
                style={{ color: "var(--text-sub)", transition: "transform 0.2s var(--ease-spring)" }}
                aria-label={t("map.zoomReset")}
                onClick={() => setZoom(1)}
              >
                <RotateCcw size={13} aria-hidden="true" />
              </button>
            </div>
          </div>

          {/* Interactive Saigon Vector SVG Stage */}
          <div
            className="absolute inset-0 w-full h-full"
            style={{
              transform: `scale(${zoom})`,
              transformOrigin: "50% 45%",
              transition: "transform 0.36s var(--ease-spring)",
            }}
          >
            <svg
              viewBox="0 0 640 820"
              preserveAspectRatio="xMidYMid slice"
              className="w-full h-full block"
              role="img"
              aria-label={t("map.ariaLabel")}
            >
              <defs>
                <pattern id="vibe-spatial-grid" width="32" height="32" patternUnits="userSpaceOnUse">
                  <path d="M 32 0 L 0 0 0 32" fill="none" stroke="var(--map-grid)" strokeWidth="1" />
                </pattern>
              </defs>
              <rect width="640" height="820" fill="var(--map-land)" />
              <rect width="640" height="820" fill="url(#vibe-spatial-grid)" />

              {/* Urban Blocks */}
              <g fill="var(--map-block)" opacity="0.92">
                <rect x="210" y="210" width="54" height="40" rx="6" />
                <rect x="274" y="205" width="66" height="44" rx="6" />
                <rect x="212" y="262" width="52" height="58" rx="6" />
                <rect x="274" y="262" width="64" height="52" rx="6" />
                <rect x="348" y="218" width="46" height="44" rx="6" />
                <rect x="348" y="274" width="48" height="48" rx="6" />
                <rect x="46" y="392" width="68" height="48" rx="8" />
                <rect x="124" y="396" width="60" height="46" rx="8" />
                <rect x="478" y="132" width="68" height="42" rx="8" />
                <rect x="498" y="186" width="74" height="46" rx="8" />
              </g>

              {/* Parks */}
              <g fill="var(--map-park)">
                <rect x="165" y="272" width="36" height="62" rx="14" />
                <path d="M 392 264 Q 418 274 422 332 L 404 344 Q 396 296 382 278 Z" />
                <circle cx="525" cy="112" r="24" />
              </g>

              {/* Saigon River & Canal */}
              <path
                d="M 655 55 C 535 58, 466 86, 446 154 C 425 224, 468 286, 448 364 C 426 446, 336 472, 330 554 C 324 636, 412 694, 464 835"
                fill="none"
                stroke="var(--map-water)"
                strokeWidth="58"
                strokeLinecap="round"
              />
              <path
                d="M 655 55 C 535 58, 466 86, 446 154 C 425 224, 468 286, 448 364 C 426 446, 336 472, 330 554 C 324 636, 412 694, 464 835"
                fill="none"
                stroke="var(--map-water-deep)"
                strokeWidth="18"
                strokeLinecap="round"
                strokeDasharray="14 20"
                opacity="0.65"
              />
              <path
                d="M 396 420 C 314 452, 224 494, 134 522 C 74 540, 26 544, -10 556"
                fill="none"
                stroke="var(--map-water)"
                strokeWidth="20"
                strokeLinecap="round"
              />

              {/* Streets & Bridges */}
              <g fill="none" stroke="var(--map-road-minor)" strokeWidth="2.5" strokeLinecap="round">
                <path d="M 184 165 L 404 185" />
                <path d="M 192 254 L 414 270" />
                <path d="M 268 158 L 258 418" />
                <path d="M 342 162 L 336 422" />
                <path d="M 468 178 L 604 176" />
              </g>
              <g fill="none" stroke="var(--map-road-major)" strokeWidth="5.5" strokeLinecap="round" strokeLinejoin="round">
                <path d="M -10 214 L 266 204 L 444 196 L 650 144" />
                <path d="M 14 384 L 210 384 L 414 380 L 584 328" />
                <path d="M 206 90 L 204 422 L 178 588" />
                <path d="M 396 120 L 398 378 L 280 518 L 194 652" />
                <path d="M 382 314 Q 446 306 508 326" strokeWidth="6.5" />
                <path d="M 378 198 Q 446 184 502 184" strokeWidth="6.5" />
              </g>

              {/* Dashed Accent Trajectory */}
              <path
                d="M 284 268 Q 332 232 356 298 T 520 202"
                fill="none"
                stroke="var(--accent)"
                strokeWidth="1.6"
                strokeDasharray="4 6"
                opacity="0.5"
              />

              {/* District Labels */}
              <g fontWeight="700" letterSpacing="0.14em" fill="var(--map-label)" fontSize="10.5">
                <text x="242" y="192">{t("map.district1")}</text>
                <text x="68" y="376">{t("map.district5")}</text>
                <text x="478" y="124">{t("map.thaoDien")}</text>
                <text x="412" y="470" fontSize="9.5" opacity="0.82" transform="rotate(-56 412 470)">
                  {t("map.saigonRiver")}
                </text>
              </g>
            </svg>

            {/* Interactive Sonar Pins */}
            <div className="absolute inset-0">
              {spots.map((spot, idx) => {
                const pos = PIN_POSITIONS[idx % PIN_POSITIONS.length];
                const isActive = activeSpot?.id === spot.id;
                const displayName = formatSpotDisplayName(spot, locale);
                return (
                  <button
                    key={spot.id}
                    type="button"
                    data-testid={`spatial-pin-${spot.id}`}
                    aria-pressed={isActive}
                    onClick={() => onSelectPlace(spot.id)}
                    style={{
                      left: `${pos.x}%`,
                      top: `${pos.y}%`,
                      transform: `translate(-50%, -100%) scale(${isActive ? 1.12 : 1})`,
                      transition: "transform 0.28s var(--ease-spring)",
                      zIndex: isActive ? 25 : 12,
                    }}
                    className="absolute cursor-pointer border-0 bg-transparent p-0"
                  >
                    <span className="relative inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-semibold shadow-md border"
                      style={{
                        backgroundColor: isActive ? "var(--accent)" : "var(--surface-card)",
                        color: isActive ? "var(--accent-fg)" : "var(--text-main)",
                        borderColor: isActive ? "var(--accent)" : "var(--border-strong)",
                      }}
                    >
                      {isActive && (
                        <span
                          aria-hidden="true"
                          className="pin-sonar-ring absolute -inset-1.5 rounded-full pointer-events-none"
                          style={{ border: "2px solid var(--accent)" }}
                        />
                      )}
                      <MapPin size={11} aria-hidden="true" />
                      <span className="max-w-[110px] truncate">{displayName}</span>
                      {spot.score !== null && (
                        <span className="tabular-nums opacity-90">{spot.score.toFixed(1)}</span>
                      )}
                    </span>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Floating Glass Place Inspector Card */}
          {activeSpot && (
            <div className="relative z-20 p-3 mt-auto">
              <div className="inspector-glass rounded-[20px] p-3.5 flex flex-col gap-2.5 min-w-0">
                <div className="flex items-start justify-between gap-2 min-w-0">
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-1.5 flex-wrap">
                      <span
                        className="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10.5px] font-semibold"
                        style={
                          isClosedSpot
                            ? { backgroundColor: "rgba(204, 61, 83, 0.14)", color: "var(--danger)" }
                            : activeSpot.isLandmark
                              ? { backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" }
                              : { backgroundColor: "var(--status-open-soft)", color: "var(--status-open)" }
                        }
                      >
                        <Compass size={11} aria-hidden="true" />
                        {activeSpot.statusLabel || t("map.openNow")}
                      </span>
                      <span className="text-[11px] tabular-nums" style={{ color: "var(--text-sub)" }}>
                        {t("map.reviewsCount", { count: activeSpot.reviewCount })}
                      </span>
                    </div>
                    <h3
                      className="mt-1 text-sm font-bold leading-snug break-words"
                      style={{ color: "var(--text-main)" }}
                    >
                      {formatSpotDisplayName(activeSpot, locale)}
                    </h3>
                    <p
                      className="text-xs leading-snug break-words"
                      style={{ color: "var(--text-sub)" }}
                    >
                      {activeSpot.address}
                    </p>
                  </div>
                  {activeSpot.score !== null && (
                    <div
                      className="shrink-0 inline-flex items-center gap-1 rounded-xl px-2.5 py-1 text-xs font-bold tabular-nums"
                      style={{
                        backgroundColor: "var(--score-amber-soft)",
                        color: "var(--score-amber)",
                      }}
                    >
                      <Star size={12} fill="currentColor" aria-hidden="true" />
                      <span>{activeSpot.score.toFixed(1)}</span>
                    </div>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-2 pt-0.5">
                  {!activeSpot.isLandmark && (
                    <Link
                      href={`/places/${encodeURIComponent(activeSpot.id)}`}
                      className="inline-flex items-center gap-1 rounded-full px-3 py-1.5 text-xs font-semibold border no-underline"
                      style={{
                        backgroundColor: "var(--surface-card)",
                        borderColor: "var(--border-subtle)",
                        color: "var(--text-main)",
                      }}
                    >
                      {t("map.viewPlace")}
                    </Link>
                  )}
                  {directionsUrl && (
                    <a
                      href={directionsUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      data-testid="spatial-directions-link"
                      className="inline-flex items-center gap-1 rounded-full px-3 py-1.5 text-xs font-semibold border no-underline"
                      style={{
                        backgroundColor: "var(--surface-subtle)",
                        borderColor: "var(--border-subtle)",
                        color: "var(--text-main)",
                      }}
                    >
                      <span>{t("map.directions")}</span>
                      <ExternalLink size={11} aria-hidden="true" />
                    </a>
                  )}
                  <button
                    type="button"
                    data-testid="spatial-write-review-btn"
                    disabled={!activeSpot.isLandmark && !sharePermission.allowed}
                    title={!activeSpot.isLandmark && !sharePermission.allowed ? sharePermission.reason : undefined}
                    onClick={() => {
                      if (!activeSpot.isLandmark) {
                        if (!sharePermission.allowed || !resolvedActivePlace) return;
                        openComposerForPlace(resolvedActivePlace);
                      } else if (typeof document !== "undefined") {
                        const toggle = document.getElementById("composerToggle");
                        const panel = document.getElementById("composerPanel");
                        if (toggle && (!panel || panel.hidden)) toggle.click();
                        document.getElementById("shareDock")?.scrollIntoView({ behavior: "smooth", block: "center" });
                      }
                    }}
                    className={`inline-flex items-center gap-1 rounded-full px-3 py-1.5 text-xs font-semibold border-0 ml-auto ${!activeSpot.isLandmark && !sharePermission.allowed ? "opacity-50 cursor-not-allowed" : "cursor-pointer"}`}
                    style={{
                      backgroundColor: "var(--accent)",
                      color: "var(--accent-fg)",
                    }}
                  >
                    <PenSquare size={12} aria-hidden="true" />
                    <span>
                      {!activeSpot.isLandmark && !sharePermission.allowed
                        ? (locale === "en" ? "Closed for posts" : "Không nhận bài mới")
                        : !activeSpot.isLandmark && !reviewPermission.allowed
                          ? (locale === "en" ? "Share here" : "Chia sẻ tại đây")
                          : t("map.writeReviewHere")}
                    </span>
                  </button>
                </div>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* Compact 1-line Suggestions Strip (single-line truncated Vietnamese names) */}
      <section className="bento-shell" aria-label={t("shell.suggestionsTitle")}>
        <div className="bento-core p-4">
          <div className="flex items-center justify-between gap-2 mb-3">
            <h3 className="text-xs font-bold uppercase tracking-wider m-0" style={{ color: "var(--text-sub)" }}>
              {t("shell.suggestionsTitle")}
            </h3>
            <Link
              className="text-xs font-semibold no-underline"
              style={{ color: "var(--accent-ink)" }}
              href="/friends/suggestions"
            >
              {t("friends.tabAll")}
            </Link>
          </div>
          {suggestions.length === 0 ? (
            <p className="text-xs m-0" style={{ color: "var(--text-sub)" }}>
              {t("shell.suggestionsEmpty")}
            </p>
          ) : (
            <div className="flex flex-col gap-2.5">
              {suggestions.map(person => {
                const isFollowing = following.includes(person.id);
                return (
                  <div key={person.id} className="flex items-center gap-2.5 min-w-0">
                    <Link
                      href={`/profile/${encodeURIComponent(person.id)}`}
                      className="shrink-0"
                    >
                      <img
                        className="w-9 h-9 rounded-full object-cover block border"
                        style={{ borderColor: "var(--border-subtle)" }}
                        src={safeAvatarSrc(person.avatar, person.name)}
                        alt={person.name}
                        onError={e => {
                          e.currentTarget.onerror = null;
                          e.currentTarget.src = safeMonogramFallback(person.name);
                        }}
                      />
                    </Link>
                    <Link
                      href={`/profile/${encodeURIComponent(person.id)}`}
                      className="min-w-0 flex-1 text-[13px] font-semibold truncate no-underline"
                      style={{ color: "var(--text-main)" }}
                      title={person.name}
                    >
                      {person.name}
                    </Link>
                    <Button
                      variant="ghost"
                      className={`follow-action-btn shrink-0 rounded-full px-3 h-7 text-[11px] font-semibold ${isFollowing ? "following" : ""}`}
                      data-user={person.id}
                      aria-pressed={isFollowing}
                      disabled={!!pendingUser}
                      onClick={() => void handleFollow(person.id)}
                    >
                      {isFollowing ? t("shell.following") : t("shell.follow")}
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </section>
    </aside>
  );
}
