"use client";

import { useEffect, useRef } from "react";
import type { MultiSpotMarker } from "@/lib/osm-leaflet-map";
import {
  loadGoogleMaps,
  resolveMapConstructors,
  type AdvancedMarker,
  type GoogleMap,
  type MapsWindow,
} from "@/lib/google-maps-loader";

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

    void loadGoogleMaps(host, apiKey)
      .then((maps) => {
        if (cancelled) return;
        const resolved = resolveMapConstructors(maps, host, () => cancelled);
        cancelResolve = resolved.cancel;
        return resolved.promise;
      })
      .then((ctors) => {
        if (cancelled || !ctors || !el) return;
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
        // Keep empty container silently if SDK fails
      });

    return () => {
      cancelled = true;
      cancelResolve?.();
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

  if (useGoogleEmbed) {
    const coords = `${activeSpot.latitude},${activeSpot.longitude}`;
    const embedSrc = `https://maps.google.com/maps?q=${encodeURIComponent(coords)}&z=15&hl=vi&output=embed`;
    return (
      <div
        role="region"
        aria-label={ariaLabel}
        data-testid="spatial-live-map"
        className="h-48 w-full rounded-xl border overflow-hidden"
        style={{
          borderColor: "var(--border-subtle)",
          backgroundColor: "var(--surface-subtle)",
        }}
      >
        <iframe
          key={activeSpot.id}
          title={`Google Maps - ${activeSpot.name}`}
          src={embedSrc}
          className="h-full w-full border-0"
          loading="lazy"
          referrerPolicy="no-referrer-when-downgrade"
          allowFullScreen
        />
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
