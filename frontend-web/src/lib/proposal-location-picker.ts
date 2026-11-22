export type ProposalPoint = { latitude: number; longitude: number };
type LatLng = { lat(): number; lng(): number };
type Position = LatLng | { lat: number; lng: number };
type Listener = { remove(): void };
type PickerMap = {
  getCenter(): LatLng | undefined;
  addListener(name: string, callback: (event: { latLng?: LatLng }) => void): Listener;
};
type PickerMarker = {
  position: Position | null;
  map: PickerMap | null;
  addListener(name: string, callback: () => void): Listener;
};
type MapConstructor = new (element: HTMLElement, options: object) => PickerMap;
type MarkerConstructor = new (options: object) => PickerMarker;
type Maps = {
  Map?: MapConstructor;
  marker?: { AdvancedMarkerElement: MarkerConstructor };
  importLibrary?(name: "maps"): Promise<{ Map: MapConstructor }>;
  importLibrary?(name: "marker"): Promise<{ AdvancedMarkerElement: MarkerConstructor }>;
};
type MapsWindow = Window & {
  google?: { maps?: Maps };
  gm_authFailure?: () => void;
};
export type PickerStatus = { phase: "loading" | "ready"; message: string }
  | { phase: "error"; message: string; retryable: boolean };

const authMessage = "Google Maps authentication failed. You can still use a street address. Check your API key configuration, billing, and access restrictions; save your draft before reloading the page.";
const loadMessage = "Unable to load Google Maps. You can still use a street address or retry the map.";
const missingKeyMessage = "Google Maps is not configured. You can still use a street address.";
const loads = new WeakMap<MapsWindow, {
  pending?: Promise<Maps>;
  failedScripts: WeakSet<HTMLScriptElement>;
  authFailed: boolean;
  subscribers: Set<() => void>;
  authPrevious?: () => void;
  authHook?: () => void;
}>();

function loaderState(host: MapsWindow) {
  let state = loads.get(host);
  if (!state) {
    state = { authFailed: false, failedScripts: new WeakSet(), subscribers: new Set() };
    loads.set(host, state);
  }
  return state;
}

function watchAuth(host: MapsWindow, callback: () => void) {
  const state = loaderState(host);
  // Share the hook across open pickers and preserve another consumer's handler.
  if (!state.subscribers.size) {
    state.authPrevious = host.gm_authFailure;
    const hook = () => {
      if (host.gm_authFailure !== hook) return;
      state.authFailed = true;
      const previous = state.authPrevious;
      for (const subscriber of [...state.subscribers]) subscriber();
      previous?.();
    };
    state.authHook = hook;
    host.gm_authFailure = hook;
  }
  state.subscribers.add(callback);
  return () => {
    state.subscribers.delete(callback);
    if (!state.subscribers.size && host.gm_authFailure === state.authHook) {
      host.gm_authFailure = state.authPrevious;
    }
  };
}

function loadMaps(host: MapsWindow, apiKey: string): Promise<Maps> {
  const state = loaderState(host);
  if (state.authFailed) return Promise.reject(new Error(authMessage));
  if (state.pending) return state.pending;
  if (host.google?.maps?.Map || host.google?.maps?.importLibrary) return Promise.resolve(host.google.maps);
  if (!apiKey.trim()) return Promise.reject(new Error(missingKeyMessage));

  const existing = [...host.document.querySelectorAll<HTMLScriptElement>('script[src^="https://maps.googleapis.com/maps/api/js"]')]
    .find(script => !state.failedScripts.has(script));
  const script = existing ?? host.document.createElement("script");
  if (!existing) {
    script.src = "https://maps.googleapis.com/maps/api/js?key=" + encodeURIComponent(apiKey) + "&v=weekly&libraries=marker";
  }
  const pending = new Promise<Maps>((resolve, reject) => {
    let settled = false;
    const finish = (error?: Error) => {
      if (settled) return;
      settled = true;
      host.clearTimeout(timer);
      script.removeEventListener("load", loaded);
      script.removeEventListener("error", failed);
      unwatch();
      if (error || !(host.google?.maps?.Map || host.google?.maps?.importLibrary)) {
        state.failedScripts.add(script);
        // Only remove our own tag, and never remove an executed SDK.
        if (!existing && !host.google?.maps) script.remove();
        reject(error ?? new Error(loadMessage));
      } else resolve(host.google.maps);
    };
    const loaded = () => finish(state.authFailed ? new Error(authMessage) : undefined);
    const failed = () => finish(new Error(loadMessage));
    const unwatch = watchAuth(host, () => finish(new Error(authMessage)));
    const timer = host.setTimeout(failed, 15000);
    script.addEventListener("load", loaded);
    script.addEventListener("error", failed);
    if (!existing) {
      script.async = true;
      script.defer = true;
      host.document.head.appendChild(script);
    }
  }).finally(() => {
    if (state.pending === pending) state.pending = undefined;
  });
  state.pending = pending;
  return pending;
}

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
  let map: PickerMap | undefined;
  let marker: PickerMarker | undefined;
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
  const unwatch = watchAuth(host, () => fail(authMessage, false));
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
      const maps = await loadMaps(host, apiKey);
      if (!active || failure !== "none") return;
      let timer: number | undefined;
      const deadline = new Promise<never>((_, reject) => {
        cancelInitialization = () => {
          host.clearTimeout(timer);
          reject(new Error(loadMessage));
        };
        timer = host.setTimeout(cancelInitialization, 15000);
      });
      const libraries = (async () => {
        const Map = maps.Map ?? (await maps.importLibrary?.("maps"))?.Map;
        if (!active || failure !== "none") throw new Error(loadMessage);
        const Marker = maps.marker?.AdvancedMarkerElement ?? (await maps.importLibrary?.("marker"))?.AdvancedMarkerElement;
        if (!Map || !Marker) throw new Error(loadMessage);
        return { Map, Marker };
      })();
      let constructors;
      try {
        constructors = await Promise.race([libraries, deadline]);
      } finally {
        host.clearTimeout(timer);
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
      const authFailed = loaderState(host).authFailed;
      fail(authFailed ? authMessage : error instanceof Error && error.message === missingKeyMessage ? missingKeyMessage : loadMessage, !authFailed);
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
