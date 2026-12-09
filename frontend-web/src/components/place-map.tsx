"use client";

import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { createPlaceMap, type GeoPoint, type MapStatus } from "@/lib/place-map";
import type { Locale } from "@/lib/i18n";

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
  const mapElement = useRef<HTMLDivElement>(null);
  const statusElement = useRef<HTMLParagraphElement>(null);
  const mapSession = useRef<ReturnType<typeof createPlaceMap> | null>(null);
  const latest = useRef({ point, placeName, onStatusChange });
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<MapStatus>({
    phase: "loading",
    message: isEn ? "Loading map…" : "Đang tải bản đồ…",
  });
  const descriptionId = useId();
  const hasPoint = point !== null;
  const latitude = point?.latitude ?? null;
  const longitude = point?.longitude ?? null;

  useLayoutEffect(() => {
    const nextPoint = latitude !== null && longitude !== null ? { latitude, longitude } : null;
    latest.current = { point: nextPoint, placeName, onStatusChange };
    if (nextPoint) {
      mapSession.current?.update(nextPoint, placeName);
    }
  }, [latitude, longitude, placeName, onStatusChange]);

  useEffect(() => {
    if (!hasPoint || !latest.current.point || !mapElement.current) return;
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
  }, [attempt, hasPoint, apiKey]);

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
            ? "text-sm text-destructive m-0"
            : "text-sm text-muted-foreground m-0"
        }
      >
        {status.message}
      </p>
      <div
        ref={mapElement}
        className="h-72 w-full rounded-xl border border-border"
        role="region"
        aria-label={isEn ? `Map location for ${placeName}` : `Vị trí bản đồ của ${placeName}`}
        aria-describedby={descriptionId}
        aria-busy={status.phase === "loading"}
        hidden={status.phase === "error"}
      />
      {status.phase === "error" && status.retryable && (
        <Button
          type="button"
          variant="outline"
          className="rounded-full"
          onClick={() => {
            statusElement.current?.focus();
            setAttempt(current => current + 1);
          }}
        >
          {isEn ? "Retry map" : "Thử tải lại bản đồ"}
        </Button>
      )}
    </section>
  );
}
