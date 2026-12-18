import {
  createEditorialPinIcon,
  createVoyagerTileLayer,
  escapeMapHtml,
  isValidGeoPoint,
  loadLeafletClient,
  moveMapView,
  normalizeCoordinate,
  scheduleMapResize,
  watchTileLayerAvailability,
  type GeoPoint,
  type LeafletLoader,
  type LeafletMapLike,
  type LeafletMarkerLike,
  type MapLocale,
  type MapStatus,
} from "./leaflet-map.ts";

export type { GeoPoint, MapStatus } from "./leaflet-map.ts";

const PLACE_MAP_MESSAGES = {
  vi: {
    loading: "Đang tải bản đồ…",
    ready: "Đã hiển thị ghim vị trí địa điểm.",
    error:
      "Không thể tải bản đồ tương tác. Bạn vẫn có thể xem địa chỉ, dùng nút Chỉ đường hoặc thử tải lại bản đồ.",
  },
  en: {
    loading: "Loading map…",
    ready: "Place location pin displayed.",
    error:
      "Unable to load the interactive map. You can still view the address, use Directions, or retry.",
  },
} as const;

function buildPlacePopupHtml(title: string, point: GeoPoint): string {
  const safeTitle = escapeMapHtml(title.trim() || "Place");
  const coords = `${point.latitude.toFixed(5)}, ${point.longitude.toFixed(5)}`;
  return [
    '<div style="display:flex;flex-direction:column;gap:2px;min-width:120px">',
    `<strong style="font-weight:600;color:var(--text-main,#1c1917)">${safeTitle}</strong>`,
    `<span style="font-size:11px;color:var(--text-sub,#5c5852);font-variant-numeric:tabular-nums">${coords}</span>`,
    "</div>",
  ].join("");
}

export function createPlaceMap({
  element,
  point,
  title,
  locale = "vi",
  onStatus,
  loadLeaflet = loadLeafletClient,
}: {
  element: HTMLElement;
  point: GeoPoint;
  title: string;
  locale?: MapLocale;
  onStatus: (status: MapStatus) => void;
  loadLeaflet?: LeafletLoader;
}) {
  const copy = locale === "en" ? PLACE_MAP_MESSAGES.en : PLACE_MAP_MESSAGES.vi;
  let active = true;
  let failed = false;
  let currentPoint: GeoPoint = {
    latitude: normalizeCoordinate(point.latitude),
    longitude: normalizeCoordinate(point.longitude),
  };
  let currentTitle = title;
  let map: LeafletMapLike | undefined;
  let marker: LeafletMarkerLike | undefined;
  let cancelResize: (() => void) | undefined;
  let unwatchTiles: (() => void) | undefined;

  const syncMarkerAttributes = () => {
    if (!marker) {
      element.removeAttribute?.("data-marker-lat");
      element.removeAttribute?.("data-marker-lng");
      return;
    }
    const pos = marker.getLatLng();
    element.setAttribute?.("data-marker-lat", String(pos.lat));
    element.setAttribute?.("data-marker-lng", String(pos.lng));
  };

  const clearMap = () => {
    cancelResize?.();
    cancelResize = undefined;
    unwatchTiles?.();
    unwatchTiles = undefined;
    marker?.remove();
    marker = undefined;
    map?.remove();
    map = undefined;
    syncMarkerAttributes();
    element.replaceChildren?.();
  };

  const fail = () => {
    if (!active || failed) return;
    failed = true;
    clearMap();
    onStatus({ phase: "error", message: copy.error, retryable: true });
  };

  onStatus({ phase: "loading", message: copy.loading });

  const ready = (async () => {
    try {
      if (!isValidGeoPoint(currentPoint)) {
        throw new Error("Invalid place coordinates.");
      }
      const L = await loadLeaflet();
      if (!active || failed) return;

      element.replaceChildren?.();
      const latlng: [number, number] = [currentPoint.latitude, currentPoint.longitude];
      map = L.map(element, {
        center: latlng,
        zoom: 15,
        zoomControl: true,
        attributionControl: true,
        scrollWheelZoom: false,
        keyboard: true,
      });
      if (!active || failed) {
        clearMap();
        return;
      }

      const tileLayer = createVoyagerTileLayer(L).addTo(map);
      unwatchTiles = watchTileLayerAvailability(tileLayer, fail);
      marker = L.marker(latlng, {
        icon: createEditorialPinIcon(L, "primary"),
        draggable: false,
        title: currentTitle,
        alt: currentTitle,
        keyboard: true,
        zIndexOffset: 400,
      }).addTo(map);
      syncMarkerAttributes();

      marker.bindTooltip?.(escapeMapHtml(currentTitle), {
        direction: "top",
        offset: [0, -6],
        className: "vs-leaflet-tooltip",
        opacity: 0.98,
      });
      marker.bindPopup?.(buildPlacePopupHtml(currentTitle, currentPoint), {
        closeButton: true,
        offset: [0, -4],
        className: "vs-leaflet-popup",
      });

      if (!active || failed) {
        clearMap();
        return;
      }

      cancelResize = scheduleMapResize(map);
      onStatus({ phase: "ready", message: copy.ready });
    } catch {
      fail();
    }
  })();

  return {
    ready,
    update(nextPoint: GeoPoint, nextTitle: string) {
      if (!isValidGeoPoint(nextPoint)) return;
      const normalizedPoint: GeoPoint = {
        latitude: normalizeCoordinate(nextPoint.latitude),
        longitude: normalizeCoordinate(nextPoint.longitude),
      };
      const samePosition =
        currentPoint.latitude === normalizedPoint.latitude &&
        currentPoint.longitude === normalizedPoint.longitude;
      const sameTitle = currentTitle === nextTitle;
      currentPoint = normalizedPoint;
      currentTitle = nextTitle;
      if (!map || !marker || !active || failed) return;

      if (!samePosition) {
        moveMapView(map, currentPoint);
        marker.setLatLng([currentPoint.latitude, currentPoint.longitude]);
        syncMarkerAttributes();
      }
      if (!sameTitle) {
        marker.setTooltipContent?.(escapeMapHtml(currentTitle));
      }
      if (!samePosition || !sameTitle) {
        marker.setPopupContent?.(buildPlacePopupHtml(currentTitle, currentPoint));
      }
    },
    dispose() {
      active = false;
      clearMap();
    },
  };
}
