"use client";

import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { createPlaceMap, type GeoPoint, type MapStatus } from "@/lib/place-map";
import type { Locale } from "@/lib/i18n";

function buildGoogleMapsEmbedUrl(point: GeoPoint, locale: Locale): string {
  const coords = `${point.latitude},${point.longitude}`;
  const hl = locale === "en" ? "en" : "vi";
  return `https://maps.google.com/maps?q=${encodeURIComponent(coords)}&z=16&hl=${hl}&output=embed`;
}

export function PlaceMap({
  point,
  placeName,
  locale = "vi",
  onStatusChange,
}: {
  point: GeoPoint | null;
  placeName: string;
  locale?: Locale;
  onStatusChange?: (status: MapStatus) => void;
}) {
  const isEn = locale === "en";
  const apiKey = (process.env.NEXT_PUBLIC_GOOGLE_MAPS_API_KEY ?? "").trim();
  const hasInjectedGoogleMaps =
    typeof window !== "undefined" &&
    Boolean((window as { google?: { maps?: { importLibrary?: unknown } } }).google?.maps?.importLibrary);
  const useGoogleEmbed = !apiKey && !hasInjectedGoogleMaps;
  const mapElement = useRef<HTMLDivElement>(null);
  const statusElement = useRef<HTMLParagraphElement>(null);
  const mapSession = useRef<ReturnType<typeof createPlaceMap> | null>(null);
  const latest = useRef({ point, placeName, onStatusChange });
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<MapStatus>(() =>
    useGoogleEmbed
      ? {
          phase: "ready",
          message: isEn
            ? "Google Maps location preview"
            : "Bản đồ Google Maps · phóng to hoặc bấm Chỉ đường để mở lộ trình.",
        }
      : {
          phase: "loading",
          message: isEn ? "Loading map…" : "Đang tải bản đồ…",
        },
  );
  const descriptionId = useId();
  const hasPoint = point !== null;
  const latitude = point?.latitude ?? null;
  const longitude = point?.longitude ?? null;

  useLayoutEffect(() => {
    const nextPoint = latitude !== null && longitude !== null ? { latitude, longitude } : null;
    latest.current = { point: nextPoint, placeName, onStatusChange };
    if (nextPoint && !useGoogleEmbed) {
      mapSession.current?.update(nextPoint, placeName);
    }
  }, [latitude, longitude, placeName, onStatusChange, useGoogleEmbed]);

  useEffect(() => {
    if (!hasPoint || !latest.current.point) return;
    if (useGoogleEmbed) {
      latest.current.onStatusChange?.({
        phase: "ready",
        message: isEn
          ? "Google Maps location preview"
          : "Bản đồ Google Maps · phóng to hoặc bấm Chỉ đường để mở lộ trình.",
      });
      return;
    }
    if (!mapElement.current) return;
    const session = createPlaceMap({
      element: mapElement.current,
      point: latest.current.point,
      title: latest.current.placeName,
      onStatus: next => {
        setStatus(next);
        latest.current.onStatusChange?.(next);
      },
      apiKey,
      mapId: process.env.NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID || "DEMO_MAP_ID",
    });
    mapSession.current = session;
    return () => {
      session.dispose();
      mapSession.current = null;
    };
  }, [attempt, hasPoint, useGoogleEmbed, apiKey, isEn]);

  if (!point) {
    return (
      <section
        className="space-y-2 rounded-2xl border border-border bg-secondary/20 p-3.5"
        aria-label={isEn ? "Place map" : "Bản đồ địa điểm"}
      >
        <p role="status" className="text-sm text-muted-foreground m-0">
          {isEn ? "This place has no pinned coordinates yet." : "Địa điểm chưa có tọa độ ghim trên bản đồ."}
        </p>
      </section>
    );
  }

  if (useGoogleEmbed) {
    const embedSrc = buildGoogleMapsEmbedUrl(point, locale);
    return (
      <section
        className="space-y-2.5 rounded-2xl border border-border bg-secondary/20 p-3.5"
        aria-label={isEn ? "Place map" : "Bản đồ địa điểm"}
      >
        <p
          id={descriptionId}
          role="status"
          className="text-xs text-muted-foreground m-0"
        >
          {isEn
            ? "Google Maps · zoom or open Directions for turn-by-turn navigation."
            : "Bản đồ Google Maps · phóng to hoặc bấm Chỉ đường để mở lộ trình."}
        </p>
        <div
          className="h-72 w-full overflow-hidden rounded-xl border border-border bg-background"
          role="region"
          aria-label={isEn ? `Google Maps location for ${placeName}` : `Bản đồ Google Maps của ${placeName}`}
          aria-describedby={descriptionId}
        >
          <iframe
            title={isEn ? `Google Maps - ${placeName}` : `Bản đồ Google Maps - ${placeName}`}
            src={embedSrc}
            className="h-full w-full border-0"
            loading="eager"
            referrerPolicy="no-referrer-when-downgrade"
            allowFullScreen
          />
        </div>
      </section>
    );
  }

  return (
    <section
      className="space-y-3 rounded-2xl border border-border bg-secondary/20 p-3.5"
      aria-label={isEn ? "Place map" : "Bản đồ địa điểm"}
    >
      <p
        ref={statusElement}
        id={descriptionId}
        tabIndex={-1}
        role={status.phase === "error" ? "alert" : "status"}
        className={
          status.phase === "error"
            ? "text-sm text-destructive"
            : "text-sm text-muted-foreground"
        }
      >
        {status.message}
      </p>
      <div
        ref={mapElement}
        className="h-72 w-full rounded-md border border-border"
        role="region"
        aria-label={isEn ? `Location map for ${placeName}` : `Bản đồ vị trí ${placeName}`}
        aria-describedby={descriptionId}
        aria-busy={status.phase === "loading"}
        hidden={status.phase === "error"}
      />
      {status.phase === "error" && status.retryable && (
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            statusElement.current?.focus();
            setAttempt(current => current + 1);
          }}
        >
          {isEn ? "Retry loading map" : "Thử tải lại bản đồ"}
        </Button>
      )}
    </section>
  );
}
