import {
  MAPS_AUTH_MESSAGE,
  MAPS_LOAD_MESSAGE,
  MAPS_MISSING_KEY_MESSAGE,
  isGoogleMapsAuthFailed,
  loadGoogleMaps,
  resolveMapConstructors,
  watchGoogleMapsAuth,
  type AdvancedMarker,
  type GeoPoint,
  type GoogleMap,
  type MapStatus,
  type MapsWindow,
} from "./google-maps-loader.ts";

export type { GeoPoint, MapStatus } from "./google-maps-loader.ts";

export function createPlaceMap({
  element,
  point,
  title,
  onStatus,
  apiKey,
  mapId,
  host = window as MapsWindow,
}: {
  element: HTMLElement;
  point: GeoPoint;
  title: string;
  onStatus: (status: MapStatus) => void;
  apiKey: string;
  mapId: string;
  host?: MapsWindow;
}) {
  let active = true;
  let failure: "none" | "transient" | "auth" = "none";
  let currentPoint = point;
  let currentTitle = title;
  let map: GoogleMap | undefined;
  let marker: AdvancedMarker | undefined;
  let cancelInitialization: (() => void) | undefined;

  const clearMap = () => {
    if (marker) marker.map = null;
    marker = undefined;
    map = undefined;
    element.replaceChildren();
  };

  const fail = (message: string, retryable = true) => {
    const next = retryable ? "transient" : "auth";
    if (!active || failure === "auth" || failure === next) return;
    failure = next;
    cancelInitialization?.();
    clearMap();
    onStatus({ phase: "error", message, retryable });
  };

  const unwatch = watchGoogleMapsAuth(host, () => fail(MAPS_AUTH_MESSAGE, false));

  const syncPosition = () => {
    if (!map || !marker || !active || failure !== "none") return;
    const position = { lat: currentPoint.latitude, lng: currentPoint.longitude };
    map.setCenter?.(position);
    marker.position = position;
    marker.title = currentTitle;
  };

  onStatus({ phase: "loading", message: "Đang tải bản đồ…" });

  const ready = (async () => {
    try {
      const maps = await loadGoogleMaps(host, apiKey);
      if (!active || failure !== "none") return;
      const resolution = resolveMapConstructors(maps, host, () => !active || failure !== "none");
      cancelInitialization = resolution.cancel;
      let constructors;
      try {
        constructors = await resolution.promise;
      } finally {
        cancelInitialization = undefined;
      }
      if (!active || failure !== "none") return;
      const { Map, Marker } = constructors;
      const position = { lat: currentPoint.latitude, lng: currentPoint.longitude };
      map = new Map(element, {
        center: position,
        zoom: 15,
        mapId,
        keyboardShortcuts: true,
        streetViewControl: false,
        mapTypeControl: false,
      });
      if (!active || failure !== "none") {
        clearMap();
        return;
      }
      marker = new Marker({
        map,
        position,
        gmpDraggable: false,
        title: currentTitle,
      });
      if (!active || failure !== "none") {
        clearMap();
        return;
      }
      onStatus({ phase: "ready", message: "Đã hiển thị ghim vị trí địa điểm." });
    } catch (error) {
      const authFailed = isGoogleMapsAuthFailed(host);
      const missingKey = error instanceof Error && error.message === MAPS_MISSING_KEY_MESSAGE;
      fail(
        authFailed
          ? MAPS_AUTH_MESSAGE
          : missingKey
            ? MAPS_MISSING_KEY_MESSAGE
            : MAPS_LOAD_MESSAGE,
        !authFailed && !missingKey,
      );
    }
  })();

  return {
    ready,
    update(nextPoint: GeoPoint, nextTitle: string) {
      currentPoint = nextPoint;
      currentTitle = nextTitle;
      syncPosition();
    },
    dispose() {
      active = false;
      cancelInitialization?.();
      unwatch();
      clearMap();
    },
  };
}
