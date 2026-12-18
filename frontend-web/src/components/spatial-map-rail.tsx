"use client";
import Link from "next/link";
import { useRef, useState } from "react";
import { Badge as AntBadge, Button as AntButton, Card as AntCard } from "antd";
import { Coffee, Compass, ExternalLink, MapPin, PenSquare, Search, ShoppingBag, Star, UtensilsCrossed } from "lucide-react";
import { Button } from "./ui/button";
import { MiniSpotsMap } from "./mini-spots-map";
import { useSocial } from "./social-provider";
import { assetUrl } from "@/lib/adapters";
import { monogramAvatarDataUrl, resolveAvatarSrc } from "@/lib/avatar";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import {
  buildGoogleMapsDirectionsUrl,
  businessStatusLabel,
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
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64"><rect width="64" height="64" rx="32" fill="#383d5b"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#f4f5f8" font-family="system-ui,sans-serif" font-size="24" font-weight="700">${label}</text></svg>`;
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
      score: fallbackScore ?? avg,
      reviewCount: Math.max(entry.count, fallbackReviews),
      businessStatus: resolvedStatus,
      statusLabel: localizeBusinessStatus(resolvedStatus, safeLoc, openLabel),
      isLandmark: false,
    };
  });

  if (placesById) {
    for (const [id, resolved] of Object.entries(placesById)) {
      if (!id || bucket.has(id)) continue;
      const name = resolved?.name?.trim();
      if (!name) continue;
      const resolvedAddress = resolved?.location?.address?.trim() || resolved?.address?.trim();
      const rawLat = resolved?.location ? resolved.location.latitude : resolved?.latitude;
      const rawLng = resolved?.location ? resolved.location.longitude : resolved?.longitude;
      const hasCoords =
        typeof rawLat === "number" &&
        Number.isFinite(rawLat) &&
        typeof rawLng === "number" &&
        Number.isFinite(rawLng);
      const fallbackScore =
        typeof resolved?.rating === "number" && Number.isFinite(resolved.rating)
          ? Math.round(resolved.rating * 10) / 10
          : null;
      const fallbackReviews =
        typeof resolved?.reviewCount === "number" && Number.isFinite(resolved.reviewCount)
          ? Math.max(0, Math.trunc(resolved.reviewCount))
          : 0;
      derived.push({
        id,
        name,
        categoryId: resolved?.primaryCategoryId?.trim() || "cafe",
        address: resolvedAddress || cityFallback,
        latitude: hasCoords ? rawLat : null,
        longitude: hasCoords ? rawLng : null,
        score: fallbackScore,
        reviewCount: fallbackReviews,
        businessStatus: resolved?.businessStatus,
        statusLabel: localizeBusinessStatus(resolved?.businessStatus, safeLoc, openLabel),
        isLandmark: false,
      });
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
    friends = [],
    following = [],
    blocked = [],
    toggleFollow,
    openComposerForPlace,
    setToast,
  } = social;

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
    .filter(
      person =>
        person.id &&
        person.id !== self.id &&
        !blocked.includes(person.id) &&
        !friends.includes(person.id) &&
        !following.includes(person.id),
    )
    .slice(0, 4);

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
      setToast(mapRelationshipError(cause, "follow", locale), true);
    } finally {
      pendingRef.current = false;
      setPendingUser("");
    }
  }

  return (
    <aside
      data-testid="spatial-map-rail"
      className="flex flex-col gap-4 min-w-0 lg:sticky lg:top-[76px]"
      aria-label={t("map.ariaLabel")}
    >
      {/* Places Spotlight Card (Ant Design Card) */}
      <AntCard
        size="small"
        aria-label={locale === "en" ? "Featured places" : "Địa điểm đang được nhắc tới"}
        title={
          <span className="inline-flex items-center gap-2 text-sm font-semibold">
            <AntBadge color="var(--accent)" />
            <span>{locale === "en" ? "Places on feed" : "Địa điểm trên bảng tin"}</span>
          </span>
        }
        extra={
          <Link
            href="/places"
            className="text-xs font-semibold no-underline"
            style={{ color: "var(--accent-ink)" }}
          >
            {locale === "en" ? "See all" : "Xem tất cả"}
          </Link>
        }
        styles={{
          body: { display: "flex", flexDirection: "column", gap: 12, padding: 14 },
        }}
      >

          {spots.length === 0 ? (
            <div data-testid="spatial-map-empty" className="rounded-xl p-4 flex flex-col gap-2.5" style={{ backgroundColor: "var(--surface-subtle)" }}>
              <p className="m-0 text-xs font-semibold" style={{ color: "var(--text-main)" }}>
                {locale === "en" ? "No pinned places yet" : "Chưa có địa điểm nào trên bảng tin"}
              </p>
              <p className="m-0 text-xs leading-relaxed" style={{ color: "var(--text-sub)" }}>
                {locale === "en"
                  ? "Browse local branches or propose your favorite spot to start."
                  : "Khám phá danh sách quán hoặc đề xuất địa điểm quen của bạn."}
              </p>
              <div className="flex flex-wrap gap-2 pt-0.5">
                <Link
                  href="/proposals"
                  className="inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold no-underline"
                  style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                >
                  <PenSquare size={12} aria-hidden="true" />
                  <span>{locale === "en" ? "Propose a place" : "Đề xuất địa điểm"}</span>
                </Link>
                <Link
                  href="/places"
                  data-testid="spatial-explore-places-link"
                  className="inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-medium border no-underline"
                  style={{
                    backgroundColor: "var(--surface-solid)",
                    borderColor: "var(--border-strong)",
                    color: "var(--text-main)",
                  }}
                >
                  <Search size={12} aria-hidden="true" style={{ color: "var(--accent-ink)" }} />
                  <span>{t("places.discoverCta")}</span>
                </Link>
              </div>
            </div>
          ) : (
            <>
              <Link
                href="/places"
                data-testid="spatial-explore-places-link"
                className="inline-flex items-center gap-1.5 text-xs font-medium no-underline self-start"
                style={{ color: "var(--accent-ink)" }}
              >
                <Search size={12} aria-hidden="true" />
                <span>{t("places.discoverCta")}</span>
              </Link>
              {(() => {
                const mappedSpots = spots
                  .filter(
                    (spot): spot is SpatialSpot & { latitude: number; longitude: number } =>
                      typeof spot.latitude === "number" &&
                      Number.isFinite(spot.latitude) &&
                      Math.abs(spot.latitude) <= 90 &&
                      typeof spot.longitude === "number" &&
                      Number.isFinite(spot.longitude) &&
                      Math.abs(spot.longitude) <= 180,
                  )
                  .map(spot => ({
                    id: spot.id,
                    name: formatSpotDisplayName(spot, locale),
                    latitude: spot.latitude,
                    longitude: spot.longitude,
                    category: spot.categoryId,
                    score: spot.score,
                  }));
                return mappedSpots.length > 0 ? (
                  <MiniSpotsMap
                    spots={mappedSpots}
                    activePlaceId={activeSpot?.id ?? null}
                    onSelectSpot={onSelectPlace}
                    ariaLabel={locale === "en" ? "Places map" : "Bản đồ các địa điểm trên bảng tin"}
                  />
                ) : null;
              })()}
              <div className="flex flex-col gap-1.5">
                {spots.map(spot => {
                  const isActive = activeSpot?.id === spot.id;
                  const displayName = formatSpotDisplayName(spot, locale);
                  return (
                    <button
                      key={spot.id}
                      type="button"
                      data-testid={`spatial-pin-${spot.id}`}
                      aria-pressed={isActive}
                      onClick={() => onSelectPlace(spot.id)}
                      className="w-full text-left flex items-center justify-between gap-2.5 rounded-xl px-3 py-2.5 border cursor-pointer transition-colors"
                      style={{
                        backgroundColor: isActive ? "var(--accent-soft)" : "var(--surface-subtle)",
                        borderColor: isActive ? "var(--border-accent)" : "transparent",
                      }}
                    >
                      <div className="flex items-center gap-2.5 min-w-0 flex-1">
                        <span
                          className="w-8 h-8 rounded-lg inline-flex items-center justify-center shrink-0"
                          style={{
                            backgroundColor: isActive ? "var(--accent)" : "var(--surface-card)",
                            color: isActive ? "var(--accent-fg)" : "var(--accent-ink)",
                          }}
                        >
                          <MapPin size={14} aria-hidden="true" />
                        </span>
                        <div className="min-w-0 flex-1">
                          <span className="block text-[13px] font-semibold truncate" style={{ color: "var(--text-main)" }}>
                            {displayName}
                          </span>
                          <span className="block text-[11px] truncate" style={{ color: "var(--text-sub)" }}>
                            {spot.address}
                          </span>
                        </div>
                      </div>
                      {spot.score !== null && (
                        <span
                          className="shrink-0 inline-flex items-center gap-0.5 rounded-lg px-2 py-0.5 text-xs font-bold tabular-nums"
                          style={{ backgroundColor: "var(--score-amber-soft)", color: "var(--score-amber)" }}
                        >
                          <Star size={11} fill="currentColor" aria-hidden="true" />
                          {spot.score.toFixed(1)}
                        </span>
                      )}
                    </button>
                  );
                })}
              </div>

              {activeSpot && (
                <div
                  className="rounded-xl p-3.5 border flex flex-col gap-2.5"
                  style={{
                    backgroundColor: "var(--surface-canvas)",
                    borderColor: "var(--border-subtle)",
                  }}
                >
                  <div className="flex items-center justify-between gap-2 flex-wrap">
                    <span
                      className="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] font-semibold"
                      style={
                        isClosedSpot
                          ? { backgroundColor: "rgba(204, 61, 83, 0.14)", color: "var(--danger)" }
                          : { backgroundColor: "var(--status-open-soft)", color: "var(--status-open)" }
                      }
                    >
                      <Compass size={11} aria-hidden="true" />
                      {activeSpot.statusLabel || t("map.openNow")}
                    </span>
                    <span className="text-[11px] font-medium tabular-nums" style={{ color: "var(--text-sub)" }}>
                      {t("map.reviewsCount", { count: activeSpot.reviewCount })}
                    </span>
                  </div>

                  <div className="flex flex-wrap items-center gap-1.5">
                    {!activeSpot.isLandmark && (
                      <Link
                        href={`/places/${encodeURIComponent(activeSpot.id)}`}
                        className="inline-flex items-center gap-1 rounded-lg px-2.5 py-1.5 text-xs font-semibold border no-underline"
                        style={{
                          backgroundColor: "var(--surface-card)",
                          borderColor: "var(--border-strong)",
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
                        className="inline-flex items-center gap-1 rounded-lg px-2.5 py-1.5 text-xs font-semibold border no-underline"
                        style={{
                          backgroundColor: "var(--surface-card)",
                          borderColor: "var(--border-subtle)",
                          color: "var(--text-main)",
                        }}
                      >
                        <span>{t("map.directions")}</span>
                        <ExternalLink size={11} aria-hidden="true" />
                      </a>
                    )}
                    <AntButton
                      type="primary"
                      size="small"
                      shape="round"
                      data-testid="spatial-write-review-btn"
                      disabled={!activeSpot.isLandmark && !sharePermission.allowed}
                      title={!activeSpot.isLandmark && !sharePermission.allowed ? sharePermission.reason : undefined}
                      icon={<PenSquare size={12} aria-hidden="true" />}
                      className="ml-auto"
                      onClick={() => {
                        if (!activeSpot.isLandmark) {
                          if (!sharePermission.allowed || !resolvedActivePlace) return;
                          openComposerForPlace(resolvedActivePlace);
                        }
                      }}
                    >
                      {!activeSpot.isLandmark && !sharePermission.allowed
                        ? (locale === "en" ? "Closed" : "Đã đóng")
                        : !activeSpot.isLandmark && !reviewPermission.allowed
                          ? (locale === "en" ? "Share" : "Chia sẻ")
                          : t("map.writeReviewHere")}
                    </AntButton>
                  </div>
                </div>
              )}
            </>
          )}
      </AntCard>

      {/* Explore by Domain Shortcuts (Ant Design Card) */}
      <AntCard
        size="small"
        aria-label={locale === "en" ? "Explore categories" : "Khám phá theo lĩnh vực"}
        title={
          <span className="text-sm font-semibold">
            {locale === "en" ? "Explore by vibe" : "Khám phá theo lĩnh vực"}
          </span>
        }
        styles={{ body: { padding: 14 } }}
      >
          <div className="grid grid-cols-3 gap-2">
            {(
              [
                [Coffee, locale === "en" ? "Café" : "Cà phê", "/places?category=cafe"],
                [UtensilsCrossed, locale === "en" ? "Food" : "Ẩm thực", "/places?category=restaurant-food"],
                [ShoppingBag, locale === "en" ? "Fashion" : "Thời trang", "/places?category=fashion-store"],
              ] as const
            ).map(([Icon, label, href]) => (
              <Link
                key={label}
                href={href}
                className="flex flex-col items-center justify-center gap-1.5 rounded-xl p-3 text-xs font-semibold no-underline border transition-colors hover:border-[var(--border-accent)]"
                style={{
                  backgroundColor: "var(--surface-subtle)",
                  borderColor: "transparent",
                  color: "var(--text-main)",
                }}
              >
                <Icon size={17} style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
                <span className="truncate max-w-full">{label}</span>
              </Link>
            ))}
          </div>
      </AntCard>

      {/* People to Follow */}
      <section className="bento-shell" aria-label={t("shell.suggestionsTitle")}>
        <div className="bento-core p-4">
          <div className="flex items-center justify-between gap-2 mb-3">
            <h3 className="text-sm font-bold m-0" style={{ color: "var(--text-main)" }}>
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
            <div className="flex flex-col gap-3">
              {suggestions.map(person => {
                const isFollowing = following.includes(person.id);
                return (
                  <div key={person.id} className="flex items-center gap-2.5 min-w-0">
                    <Link href={`/profile/${encodeURIComponent(person.id)}`} className="shrink-0">
                      <img
                        className="w-10 h-10 rounded-full object-cover block border"
                        style={{ borderColor: "var(--border-subtle)" }}
                        width={40}
                        height={40}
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
                      className="min-w-0 flex-1 text-[13.5px] font-semibold truncate no-underline"
                      style={{ color: "var(--text-main)" }}
                      title={person.name}
                    >
                      {person.name}
                    </Link>
                    <Button
                      variant="ghost"
                      className={`follow-action-btn shrink-0 rounded-full px-3 h-8 text-xs font-semibold ${isFollowing ? "following" : ""}`}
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
