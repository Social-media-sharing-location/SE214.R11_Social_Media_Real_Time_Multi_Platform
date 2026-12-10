"use client";

import { useEffect, useRef, useState } from "react";
import { MapPin } from "lucide-react";
import {
  loadGoogleMaps,
  resolveMapConstructors,
  type AdvancedMarker,
  type GoogleMap,
  type MapsWindow,
} from "@/lib/google-maps-loader";

export interface MultiSpotMarker {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  category?: string;
}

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
  const apiKey = (process.env.NEXT_PUBLIC_GOOGLE_MAPS_API_KEY ?? "").trim();
  const useGoogleEmbed = !apiKey;
  const containerRef = useRef<HTMLDivElement>(null);
  const gmapRef = useRef<{ map: GoogleMap; markers: AdvancedMarker[] } | null>(null);
  const latestSelect = useRef(onSelectSpot);
  const [sdkError, setSdkError] = useState(false);
  const spotsSignature = spots.map((s) => `${s.id}:${s.latitude}:${s.longitude}`).join("|");
  const activeSpot = spots.find((s) => s.id === activePlaceId) ?? spots[0] ?? null;

  useEffect(() => {
    latestSelect.current = onSelectSpot;
  }, [onSelectSpot]);

  useEffect(() => {
    if (useGoogleEmbed || !containerRef.current || spots.length === 0) return;
    if (typeof window === "undefined") return;
    let cancelled = false;
    let cancelResolve: (() => void) | null = null;
    const host = window as MapsWindow;
    const el = containerRef.current;
    const previousAuthFailure = host.gm_authFailure;
    const handleAuthFailure = () => {
      if (!cancelled) setSdkError(true);
      previousAuthFailure?.();
    };
    host.gm_authFailure = handleAuthFailure;

    void loadGoogleMaps(host, apiKey)
      .then((maps) => {
        if (cancelled) return;
        const resolved = resolveMapConstructors(maps, host, () => cancelled);
        cancelResolve = resolved.cancel;
        return resolved.promise;
      })
      .then((ctors) => {
        if (cancelled || !ctors || !el) return;
        setSdkError(false);
        el.replaceChildren();
        const initial = spots.find((s) => s.id === activePlaceId) ?? spots[0];
        const map = new ctors.Map(el, {
          center: { lat: initial.latitude, lng: initial.longitude },
          zoom: 13,
          mapId: process.env.NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID || "DEMO_MAP_ID",
          mapTypeControl: false,
          streetViewControl: false,
          fullscreenControl: false,
        });
        const markers: AdvancedMarker[] = spots.map((spot) => {
          const marker = new ctors.Marker({
            map,
            position: { lat: spot.latitude, lng: spot.longitude },
            title: spot.name,
          });
          marker.addListener("click", () => latestSelect.current(spot.id));
          return marker;
        });
        gmapRef.current = { map, markers };
      })
      .catch(() => {
        if (!cancelled) setSdkError(true);
      });

    return () => {
      cancelled = true;
      cancelResolve?.();
      if (host.gm_authFailure === handleAuthFailure) {
        host.gm_authFailure = previousAuthFailure;
      }
      if (gmapRef.current) {
        for (const m of gmapRef.current.markers) m.map = null;
        gmapRef.current = null;
      }
    };
    // Re-mount only when the coordinate set changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [spotsSignature, useGoogleEmbed, apiKey]);

  useEffect(() => {
    if (gmapRef.current && activePlaceId) {
      const active = spots.find((s) => s.id === activePlaceId);
      if (active) {
        gmapRef.current.map.setCenter?.({ lat: active.latitude, lng: active.longitude });
      }
    }
  }, [spots, activePlaceId]);

  if (!activeSpot) return null;

  if (useGoogleEmbed || sdkError) {
    return (
      <div
        role="region"
        aria-label={ariaLabel}
        data-testid="spatial-live-map"
        className="rounded-xl border px-3.5 py-3 flex items-center gap-2.5 text-xs"
        style={{
          borderColor: "var(--border-subtle)",
          backgroundColor: "var(--surface-subtle)",
          color: "var(--text-sub)",
        }}
      >
        <MapPin size={15} className="shrink-0" style={{ color: "var(--accent-ink)" }} aria-hidden="true" />
        <span className="truncate">
          <strong style={{ color: "var(--text-main)" }}>{activeSpot.name}</strong>
          {" · "}
          <span className="tabular-nums">
            {activeSpot.latitude.toFixed(4)}, {activeSpot.longitude.toFixed(4)}
          </span>
        </span>
      </div>
    );
  }

  return (
    <div
      ref={containerRef}
      role="region"
      aria-label={ariaLabel}
      data-testid="spatial-live-map"
      className="h-48 w-full rounded-xl border overflow-hidden"
      style={{
        borderColor: "var(--border-subtle)",
        backgroundColor: "var(--surface-subtle)",
      }}
    />
  );
}
