"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import {
  Building2,
  Clock,
  Info,
  MapPin,
  ShieldAlert,
  Sparkles,
} from "lucide-react";
import "@/app/pages/fanpage.css";
import { defaultFanpagePlaceInfoAdapter } from "@/lib/fanpage-api";
import type {
  CanonicalPlaceChangeRequestView,
  FanpageDto,
  FanpagePlaceInfoAdapter,
  FanpageSelfDeclaredInfo,
} from "@/lib/fanpage-contract";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import {
  businessStatusLabel,
  categoryLabel,
  formatCoordinate,
  type PlaceDetail,
} from "@/lib/place-contract";
import { useSocial } from "./social-provider";

type LoadedAdapterState = {
  selfDeclared: FanpageSelfDeclaredInfo;
  pendingCanonicalRequest: CanonicalPlaceChangeRequestView | null;
  editableViaBackend: boolean;
};

const EMPTY_ADAPTER_STATE: LoadedAdapterState = {
  selfDeclared: {
    openingHours: null,
    photos: [],
    menuOrCatalogUrls: [],
    amenities: [],
  },
  pendingCanonicalRequest: null,
  editableViaBackend: false,
};

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(
      social as { locale?: unknown; setLocale?: (next: Locale) => void },
    );
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) =>
      typeof translate === "function"
        ? translate(DEFAULT_LOCALE, key, params)
        : String(key),
  };
}

export function FanpageInfoPanel({
  page,
  officialPlace,
  isOwner,
  adapter = defaultFanpagePlaceInfoAdapter,
}: {
  page: FanpageDto;
  officialPlace: PlaceDetail | null;
  isOwner: boolean;
  adapter?: FanpagePlaceInfoAdapter;
}) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const [infoState, setInfoState] =
    useState<LoadedAdapterState>(EMPTY_ADAPTER_STATE);

  useEffect(() => {
    let alive = true;
    void adapter
      .loadInfo(page, officialPlace)
      .then((loaded) => {
        if (alive) setInfoState(loaded);
      })
      .catch(() => {
        if (alive) setInfoState(EMPTY_ADAPTER_STATE);
      });
    return () => {
      alive = false;
    };
  }, [adapter, page, officialPlace]);

  const { selfDeclared, pendingCanonicalRequest, editableViaBackend } = infoState;
  const hasSelfDeclared =
    Boolean(selfDeclared.openingHours) ||
    selfDeclared.amenities.length > 0 ||
    selfDeclared.photos.length > 0 ||
    selfDeclared.menuOrCatalogUrls.length > 0;

  return (
    <section
      aria-label={t("fanpage.tabInfo")}
      className="grid grid-cols-1 lg:grid-cols-2 gap-4 min-w-0"
    >
      {/* Section A: Canonical Place Information (BR-18) */}
      <div className="bento-shell">
        <div
          data-testid="fanpage-canonical-info"
          className="bento-core p-4 sm:p-5 flex flex-col gap-3.5 h-full"
        >
          <div className="flex flex-wrap items-start justify-between gap-2">
            <h2
              className="m-0 text-base font-bold flex items-center gap-2"
              style={{ color: "var(--text-main)" }}
            >
              <Building2 size={16} aria-hidden="true" />
              <span>{t("fanpage.infoCanonicalHeading")}</span>
            </h2>
            <span
              className="fanpage-status-pill"
              data-status="PENDING"
            >
              <ShieldAlert size={12} aria-hidden="true" />
              {t("fanpage.infoCanonicalBadge")}
            </span>
          </div>

          {officialPlace ? (
            <dl className="m-0 flex flex-col gap-2.5 text-sm min-w-0">
              <div className="flex flex-col gap-0.5">
                <dt
                  className="text-xs font-semibold uppercase tracking-wide"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("fanpage.linkedPlace")}
                </dt>
                <dd className="m-0 font-bold fanpage-wrap">
                  <Link
                    href={`/places/${encodeURIComponent(officialPlace.id)}`}
                    className="no-underline hover:underline"
                    style={{ color: "var(--accent-ink)" }}
                  >
                    {officialPlace.name}
                  </Link>
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt
                  className="text-xs font-semibold uppercase tracking-wide"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("fanpage.categoryLabel")}
                </dt>
                <dd className="m-0 fanpage-wrap" style={{ color: "var(--text-main)" }}>
                  {categoryLabel(officialPlace.primaryCategoryId)}
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt
                  className="text-xs font-semibold uppercase tracking-wide"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("fanpage.infoBusinessStatus")}
                </dt>
                <dd className="m-0">
                  <span
                    className="fanpage-status-pill"
                    data-status={
                      officialPlace.businessStatus === "ACTIVE"
                        ? "APPROVED"
                        : officialPlace.businessStatus === "TEMPORARILY_CLOSED"
                          ? "PENDING"
                          : "CLOSED"
                    }
                  >
                    {businessStatusLabel(officialPlace.businessStatus)}
                  </span>
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt
                  className="text-xs font-semibold uppercase tracking-wide flex items-center gap-1"
                  style={{ color: "var(--text-sub)" }}
                >
                  <MapPin size={12} aria-hidden="true" />
                  {t("fanpage.infoAddress")}
                </dt>
                <dd className="m-0 fanpage-wrap" style={{ color: "var(--text-main)" }}>
                  {officialPlace.location.address}
                </dd>
              </div>

              {officialPlace.location.latitude !== null &&
                officialPlace.location.longitude !== null && (
                  <div className="flex flex-col gap-0.5">
                    <dt
                      className="text-xs font-semibold uppercase tracking-wide"
                      style={{ color: "var(--text-sub)" }}
                    >
                      {t("fanpage.infoCoordinates")}
                    </dt>
                    <dd
                      className="m-0 text-xs tabular-nums fanpage-wrap"
                      style={{ color: "var(--text-sub)" }}
                    >
                      {formatCoordinate(officialPlace.location.latitude)},{" "}
                      {formatCoordinate(officialPlace.location.longitude)}
                    </dd>
                  </div>
                )}

              {pendingCanonicalRequest && (
                <div role="status" className="fanpage-status-banner fanpage-wrap">
                  {pendingCanonicalRequest.summary} ({pendingCanonicalRequest.status})
                </div>
              )}
            </dl>
          ) : (
            <p
              className="m-0 text-sm fanpage-wrap"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.infoCanonicalUnlinked")}
            </p>
          )}
        </div>
      </div>

      {/* Section B: Self-Declared Fanpage Info & Amenities (BR-18 / BR-28) */}
      <div className="bento-shell">
        <div
          data-testid="fanpage-self-declared-info"
          className="bento-core p-4 sm:p-5 flex flex-col gap-3.5 h-full"
        >
          <div className="flex flex-wrap items-start justify-between gap-2">
            <h2
              className="m-0 text-base font-bold flex items-center gap-2"
              style={{ color: "var(--text-main)" }}
            >
              <Sparkles size={16} aria-hidden="true" />
              <span>{t("fanpage.infoSelfDeclaredHeading")}</span>
            </h2>
            <span
              className="fanpage-status-pill"
              data-status="APPROVED"
            >
              {t("fanpage.infoSelfDeclaredBadge")}
            </span>
          </div>

          {page.description && (
            <p
              className="m-0 text-sm fanpage-wrap"
              style={{ color: "var(--text-main)" }}
            >
              {page.description}
            </p>
          )}

          {hasSelfDeclared ? (
            <div className="flex flex-col gap-3 text-sm">
              {selfDeclared.openingHours && (
                <div className="flex items-start gap-2">
                  <Clock size={15} className="shrink-0 mt-0.5" aria-hidden="true" />
                  <div className="min-w-0">
                    <div
                      className="text-xs font-semibold uppercase tracking-wide"
                      style={{ color: "var(--text-sub)" }}
                    >
                      {t("fanpage.infoOpeningHours")}
                    </div>
                    <div className="font-semibold fanpage-wrap">
                      {selfDeclared.openingHours}
                    </div>
                  </div>
                </div>
              )}

              {selfDeclared.amenities.length > 0 && (
                <div className="flex flex-col gap-1.5">
                  <div
                    className="text-xs font-semibold uppercase tracking-wide"
                    style={{ color: "var(--text-sub)" }}
                  >
                    {t("fanpage.infoAmenities")}
                  </div>
                  <div className="flex flex-wrap gap-1.5">
                    {selfDeclared.amenities.map((item) => (
                      <span
                        key={item}
                        className="inline-flex items-center rounded-full px-2.5 py-1 text-xs font-semibold border"
                        style={{
                          backgroundColor: "var(--surface-subtle)",
                          borderColor: "var(--border-subtle)",
                          color: "var(--text-main)",
                        }}
                      >
                        {item}
                      </span>
                    ))}
                  </div>
                </div>
              )}
            </div>
          ) : (
            <p
              className="m-0 text-sm fanpage-wrap"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.infoSelfDeclaredEmpty")}
            </p>
          )}

          {!editableViaBackend && (
            <div
              role="status"
              className="mt-auto rounded-2xl border p-3 text-xs flex items-start gap-2 fanpage-wrap"
              style={{
                backgroundColor: "var(--surface-subtle)",
                borderColor: "var(--border-subtle)",
                color: "var(--text-sub)",
              }}
            >
              <Info size={14} className="shrink-0 mt-0.5" aria-hidden="true" />
              <span>
                {t("fanpage.infoAdapterReadOnly")}
                {isOwner
                  ? locale === "en"
                    ? " (Owner view)"
                    : " (Góc nhìn OWNER)"
                  : ""}
              </span>
            </div>
          )}
        </div>
      </div>
    </section>
  );
}
