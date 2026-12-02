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
  type Listener,
  type MapStatus,
  type MapsWindow,
  type Position,
} from "./google-maps-loader.ts";

export type ProposalPoint = GeoPoint;
export type PickerStatus = MapStatus;

function pointFrom(position: Position | null | undefined): ProposalPoint | null {
  if (!position) return null;
  const latitude = typeof position.lat === "function" ? position.lat() : position.lat;
  const longitude = typeof position.lng === "function" ? position.lng() : position.lng;
  return Number.isFinite(latitude) && Number.isFinite(longitude) &&
    Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180
    ? { latitude, longitude } : null;
}

// The component's actual SDK wiring lives here so node:test can drive SDK events.
export function createProposalLocationPicker({
  element, value, onChange, onStatus, apiKey, mapId,
  host = window as MapsWindow,
}: {
  element: HTMLElement;
  value: ProposalPoint | null;
  onChange: (point: ProposalPoint) => void;
  onStatus: (status: PickerStatus) => void;
  apiKey: string;
  mapId: string;
  host?: MapsWindow;
}) {
  let active = true;
  let failure: "none" | "transient" | "auth" = "none";
  let selected = value;
  let map: GoogleMap | undefined;
  let marker: AdvancedMarker | undefined;
  let cancelInitialization: (() => void) | undefined;
  const listeners: Listener[] = [];
  const clearMap = () => {
    for (const listener of listeners.splice(0)) listener.remove();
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
  const syncMarker = () => {
    if (!marker || !map) return;
    marker.position = selected ? { lat: selected.latitude, lng: selected.longitude } : null;
    marker.map = selected ? map : null;
  };
  const choose = (point: ProposalPoint | null) => {
    if (!active || failure !== "none") return;
    // Only setValue commits selection; native dragging must also be reconciled.
    try { if (point) onChange(point); } finally { syncMarker(); }
  };
  onStatus({ phase: "loading", message: "Loading map…" });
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
      map = new Map(element, {
        center: selected ? { lat: selected.latitude, lng: selected.longitude } : { lat: 10.75, lng: 106.66 },
        zoom: 14, mapId, keyboardShortcuts: true, streetViewControl: false, mapTypeControl: false,
      });
      // Authentication may fail synchronously inside SDK constructors.
      if (!active || failure !== "none") { clearMap(); return; }
      marker = new Marker({ map: null, gmpDraggable: true, title: "Proposed location" });
      if (!active || failure !== "none") { clearMap(); return; }
      syncMarker();
      listeners.push(map.addListener("click", event => choose(pointFrom(event.latLng))));
      listeners.push(marker.addListener("dragend", () => choose(pointFrom(marker?.position))));
      onStatus({ phase: "ready", message: "Click the map or place a pin at center, then drag the pin to adjust the location." });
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
    setValue(point: ProposalPoint | null) {
      selected = point;
      if (!active || failure !== "none") return;
      syncMarker();
    },
    placeAtCenter() { choose(pointFrom(map?.getCenter())); },
    dispose() { active = false; cancelInitialization?.(); unwatch(); clearMap(); },
  };
}
