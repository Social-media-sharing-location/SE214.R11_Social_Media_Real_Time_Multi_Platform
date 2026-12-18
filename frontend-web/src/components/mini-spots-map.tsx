"use client";

import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { MapPin } from "lucide-react";
import {
  createMultiSpotsMap,
  type MapStatus,
  type MultiSpotEntry,
} from "@/lib/leaflet-map";

export type MultiSpotMarker = MultiSpotEntry;

export function MiniSpotsMap({
  spots,
  activePlaceId,
  onSelectSpot,
  ariaLabel,
}: {
  spots: readonly MultiSpotMarker[];
  activePlaceId: string | null;
  onSelectSpot: (id: string) => void;
  ariaLabel: string;
}) {
  const containerRef = useRef<HTMLDivElement>(null);
  const sessionRef = useRef<ReturnType<typeof createMultiSpotsMap> | null>(null);
  const latestRef = useRef({ spots, activePlaceId, onSelectSpot });
  const [status, setStatus] = useState<MapStatus>({
    phase: "loading",
    message: "Loading map…",
  });

  const spotsSignature = spots
    .map(spot => `${spot.id}:${spot.latitude}:${spot.longitude}:${spot.name}:${spot.score ?? ""}`)
    .join("|");
  const activeSpot = spots.find(spot => spot.id === activePlaceId) ?? spots[0] ?? null;

  useLayoutEffect(() => {
    latestRef.current = { spots, activePlaceId, onSelectSpot };
  }, [spots, activePlaceId, onSelectSpot]);

  useEffect(() => {
    const el = containerRef.current;
    const currentSpots = latestRef.current.spots;
    if (!el || currentSpots.length === 0) return;

    const session = createMultiSpotsMap({
      element: el,
      spots: currentSpots,
      activePlaceId: latestRef.current.activePlaceId,
      onSelectSpot: id => latestRef.current.onSelectSpot(id),
      onStatus: next => setStatus(next),
    });
    sessionRef.current = session;

    return () => {
      session.dispose();
      sessionRef.current = null;
    };
  }, [spotsSignature]);

  useEffect(() => {
    sessionRef.current?.setActive(activePlaceId);
  }, [activePlaceId]);

  if (!activeSpot) return null;

  if (status.phase === "error") {
    return (
      <div
        role="region"
        aria-label={ariaLabel}
        data-testid="spatial-live-map"
        className="flex items-center gap-2.5 rounded-xl border px-3.5 py-3 text-xs"
        style={{
          borderColor: "var(--border-subtle)",
          backgroundColor: "var(--surface-subtle)",
          color: "var(--text-sub)",
        }}
      >
        <MapPin
          size={15}
          className="shrink-0"
          style={{ color: "var(--accent-ink)" }}
          aria-hidden="true"
        />
        <div className="min-w-0 flex-1">
          <strong className="block truncate font-semibold" style={{ color: "var(--text-main)" }}>
            {activeSpot.name}
          </strong>
          <span className="block truncate tabular-nums">
            {activeSpot.latitude.toFixed(4)}, {activeSpot.longitude.toFixed(4)}
          </span>
        </div>
      </div>
    );
  }

  return (
    <div
      role="region"
      aria-label={ariaLabel}
      aria-busy={status.phase === "loading"}
      data-testid="spatial-live-map"
      className="relative isolate z-0 h-52 w-full overflow-hidden rounded-xl border"
      style={{
        borderColor: "var(--border-subtle)",
        backgroundColor: "var(--map-land)",
      }}
    >
      <div ref={containerRef} className="vs-leaflet-map h-full w-full" />
      {status.phase === "loading" && (
        <div
          aria-hidden="true"
          data-testid="mini-spots-map-skeleton"
          className="pointer-events-none absolute inset-0 flex items-center justify-center animate-pulse motion-reduce:animate-none"
          style={{ backgroundColor: "var(--map-land)" }}
        >
          <span
            className="h-7 w-7 rounded-full border-2"
            style={{
              borderColor: "var(--border-accent)",
              backgroundColor: "var(--accent-soft)",
            }}
          />
        </div>
      )}
    </div>
  );
}
