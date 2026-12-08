"use client";

import type { GeoPoint, MapStatus } from "./place-map";
import type { PickerStatus, ProposalPoint } from "./proposal-location-picker";

const DEFAULT_HCMC_CENTER: [number, number] = [10.7769, 106.7009];
const OSM_TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
const ATTRIBUTION = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>';

function roundCoord(value: number): number {
  return Math.round(value * 1_000_000) / 1_000_000;
}

function createPinIcon(L: typeof import("leaflet"), active = true) {
  const fill = active ? "#d6b685" : "#6b6863";
  const stroke = active ? "#11100e" : "#f4f1ec";
  const dot = active ? "#11100e" : "#f4f1ec";
  const size = active ? 32 : 26;
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${Math.round(size * 1.25)}" viewBox="0 0 32 40"><path d="M16 1C8.27 1 2 7.27 2 15c0 9.75 12.1 22.36 13.15 23.43a1.2 1.2 0 0 0 1.7 0C17.9 37.36 30 24.75 30 15 30 7.27 23.73 1 16 1z" fill="${fill}" stroke="${stroke}" stroke-width="2"/><circle cx="16" cy="15" r="5" fill="${dot}"/></svg>`;
  return L.divIcon({
    className: "vibesocial-map-pin",
    html: svg,
    iconSize: [size, Math.round(size * 1.25)],
    iconAnchor: [Math.round(size / 2), Math.round(size * 1.2)],
    popupAnchor: [0, -Math.round(size * 1.05)],
  });
}

function attachThemedTiles(L: typeof import("leaflet"), map: import("leaflet").Map): () => void {
  L.tileLayer(OSM_TILES, {
    attribution: ATTRIBUTION,
    maxZoom: 19,
  }).addTo(map);
  return () => {};
}

export function createOsmPlaceMap({
  element,
  point,
  title,
  locale = "vi",
  onStatus,
}: {
  element: HTMLElement;
  point: GeoPoint;
  title: string;
  locale?: "vi" | "en";
  onStatus: (status: MapStatus) => void;
}) {
  let disposed = false;
  let map: import("leaflet").Map | null = null;
  let marker: import("leaflet").Marker | null = null;
  let stopThemeWatch: (() => void) | null = null;
  let currentPoint = point;
  let currentTitle = title;

  onStatus({
    phase: "loading",
    message: locale === "en" ? "Loading map…" : "Đang tải bản đồ…",
  });

  const ready = import("leaflet")
    .then((mod) => {
      if (disposed) return;
      const L = mod.default ?? mod;
      element.replaceChildren();
      map = L.map(element, {
        center: [currentPoint.latitude, currentPoint.longitude],
        zoom: 16,
        zoomControl: true,
        scrollWheelZoom: false,
      });
      stopThemeWatch = attachThemedTiles(L, map);
      marker = L.marker([currentPoint.latitude, currentPoint.longitude], {
        icon: createPinIcon(L, true),
        title: currentTitle,
      }).addTo(map);
      if (currentTitle) {
        marker.bindPopup(`<strong>${currentTitle.replace(/[<>&"']/g, "")}</strong>`);
      }
      setTimeout(() => map?.invalidateSize(), 60);
      onStatus({
        phase: "ready",
        message:
          locale === "en"
            ? "Interactive street map (OpenStreetMap)"
            : "Bản đồ đường phố tương tác · kéo hoặc phóng to để xem khu vực xung quanh.",
      });
    })
    .catch(() => {
      if (disposed) return;
      onStatus({
        phase: "error",
        message:
          locale === "en"
            ? "Unable to load interactive map right now."
            : "Không thể tải bản đồ tương tác lúc này.",
        retryable: true,
      });
    });

  return {
    ready,
    update(nextPoint: GeoPoint, nextTitle: string) {
      if (disposed) return;
      const coordsChanged =
        nextPoint.latitude !== currentPoint.latitude ||
        nextPoint.longitude !== currentPoint.longitude;
      currentPoint = nextPoint;
      currentTitle = nextTitle;
      if (marker && coordsChanged) {
        marker.setLatLng([nextPoint.latitude, nextPoint.longitude]);
      }
      if (map && coordsChanged) {
        map.setView([nextPoint.latitude, nextPoint.longitude], map.getZoom());
      }
      if (marker && nextTitle) {
        marker.bindPopup(`<strong>${nextTitle.replace(/[<>&"']/g, "")}</strong>`);
      }
    },
    dispose() {
      disposed = true;
      stopThemeWatch?.();
      stopThemeWatch = null;
      map?.remove();
      map = null;
      marker = null;
    },
  };
}

export function createOsmLocationPicker({
  element,
  value,
  locale = "vi",
  onChange,
  onStatus,
}: {
  element: HTMLElement;
  value: ProposalPoint | null;
  locale?: "vi" | "en";
  onChange: (point: ProposalPoint) => void;
  onStatus: (status: PickerStatus) => void;
}) {
  let disposed = false;
  let LRef: typeof import("leaflet") | null = null;
  let map: import("leaflet").Map | null = null;
  let marker: import("leaflet").Marker | null = null;
  let stopThemeWatch: (() => void) | null = null;
  let currentValue = value;

  const ensureMarker = (point: ProposalPoint) => {
    if (!LRef || !map) return;
    if (!marker) {
      marker = LRef.marker([point.latitude, point.longitude], {
        icon: createPinIcon(LRef, true),
        draggable: true,
      }).addTo(map);
      marker.on("dragend", () => {
        if (!marker) return;
        const pos = marker.getLatLng();
        const next: ProposalPoint = {
          latitude: roundCoord(pos.lat),
          longitude: roundCoord(pos.lng),
        };
        currentValue = next;
        onChange(next);
      });
    } else {
      marker.setLatLng([point.latitude, point.longitude]);
    }
  };

  onStatus({
    phase: "loading",
    message: locale === "en" ? "Loading map…" : "Đang tải bản đồ chọn vị trí…",
  });

  const ready = import("leaflet")
    .then((mod) => {
      if (disposed) return;
      const L = mod.default ?? mod;
      LRef = L;
      element.replaceChildren();
      const center: [number, number] = currentValue
        ? [currentValue.latitude, currentValue.longitude]
        : DEFAULT_HCMC_CENTER;
      map = L.map(element, {
        center,
        zoom: currentValue ? 16 : 13,
        zoomControl: true,
      });
      stopThemeWatch = attachThemedTiles(L, map);
      if (currentValue) ensureMarker(currentValue);

      map.on("click", (event: import("leaflet").LeafletMouseEvent) => {
        const next: ProposalPoint = {
          latitude: roundCoord(event.latlng.lat),
          longitude: roundCoord(event.latlng.lng),
        };
        currentValue = next;
        ensureMarker(next);
        onChange(next);
      });

      setTimeout(() => map?.invalidateSize(), 60);
      onStatus({
        phase: "ready",
        message:
          locale === "en"
            ? "Click anywhere on the map or drag the pin to set the branch location."
            : "Nhấn trực tiếp lên bản đồ hoặc kéo ghim để đặt chính xác vị trí quán.",
      });
    })
    .catch(() => {
      if (disposed) return;
      onStatus({
        phase: "error",
        message:
          locale === "en"
            ? "Unable to load map right now. You can still enter a street address."
            : "Không thể tải bản đồ lúc này. Bạn vẫn có thể nhập địa chỉ đường.",
        retryable: true,
      });
    });

  return {
    ready,
    setValue(next: ProposalPoint | null) {
      currentValue = next;
      if (!next) {
        marker?.remove();
        marker = null;
        return;
      }
      ensureMarker(next);
      map?.panTo([next.latitude, next.longitude]);
    },
    placeAtCenter() {
      if (!map) return;
      const c = map.getCenter();
      const next: ProposalPoint = {
        latitude: roundCoord(c.lat),
        longitude: roundCoord(c.lng),
      };
      currentValue = next;
      ensureMarker(next);
      onChange(next);
    },
    dispose() {
      disposed = true;
      stopThemeWatch?.();
      stopThemeWatch = null;
      map?.remove();
      map = null;
      marker = null;
    },
  };
}

export type MultiSpotMarker = {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  score: number | null;
};

export function createOsmMultiSpotMap({
  element,
  spots,
  activePlaceId,
  onSelectSpot,
}: {
  element: HTMLElement;
  spots: readonly MultiSpotMarker[];
  activePlaceId: string | null;
  onSelectSpot: (id: string) => void;
}) {
  let disposed = false;
  let LRef: typeof import("leaflet") | null = null;
  let map: import("leaflet").Map | null = null;
  let stopThemeWatch: (() => void) | null = null;
  const markers = new Map<string, import("leaflet").Marker>();

  const renderMarkers = (list: readonly MultiSpotMarker[], activeId: string | null, fitBounds: boolean) => {
    if (!LRef || !map) return;
    for (const m of markers.values()) m.remove();
    markers.clear();

    const boundsCoords: [number, number][] = [];
    for (const spot of list) {
      const isActive = spot.id === activeId;
      const m = LRef.marker([spot.latitude, spot.longitude], {
        icon: createPinIcon(LRef, isActive),
        title: spot.name,
        zIndexOffset: isActive ? 500 : 0,
      }).addTo(map);
      m.on("click", () => onSelectSpot(spot.id));
      const safeName = spot.name.replace(/[<>&"']/g, "");
      const scoreHtml = spot.score !== null ? ` · ★ ${spot.score.toFixed(1)}` : "";
      m.bindTooltip(`${safeName}${scoreHtml}`, { direction: "top", offset: [0, -28] });
      markers.set(spot.id, m);
      boundsCoords.push([spot.latitude, spot.longitude]);
    }

    if (fitBounds && boundsCoords.length > 0) {
      if (boundsCoords.length === 1) {
        map.setView(boundsCoords[0], 15);
      } else {
        map.fitBounds(boundsCoords, { padding: [26, 26], maxZoom: 15 });
      }
    } else if (activeId) {
      const activeSpot = list.find((s) => s.id === activeId);
      if (activeSpot) {
        map.panTo([activeSpot.latitude, activeSpot.longitude], { animate: true });
      }
    }
  };

  void import("leaflet").then((mod) => {
    if (disposed) return;
    const L = mod.default ?? mod;
    LRef = L;
    element.replaceChildren();
    map = L.map(element, {
      center: spots.length > 0 ? [spots[0].latitude, spots[0].longitude] : DEFAULT_HCMC_CENTER,
      zoom: 13,
      zoomControl: true,
      scrollWheelZoom: false,
      attributionControl: false,
    });
    stopThemeWatch = attachThemedTiles(L, map);
    renderMarkers(spots, activePlaceId, true);
    setTimeout(() => map?.invalidateSize(), 60);
  });

  return {
    sync(nextSpots: readonly MultiSpotMarker[], nextActiveId: string | null) {
      if (disposed) return;
      renderMarkers(nextSpots, nextActiveId, false);
    },
    dispose() {
      disposed = true;
      stopThemeWatch?.();
      stopThemeWatch = null;
      markers.clear();
      map?.remove();
      map = null;
    },
  };
}
