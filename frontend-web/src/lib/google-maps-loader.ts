export type GeoPoint = { latitude: number; longitude: number };
export type LatLng = { lat(): number; lng(): number };
export type Position = LatLng | { lat: number; lng: number };
export type Listener = { remove(): void };
export type GoogleMap = {
  getCenter(): LatLng | undefined;
  setCenter?(center: { lat: number; lng: number }): void;
  addListener(name: string, callback: (event: { latLng?: LatLng }) => void): Listener;
};
export type AdvancedMarker = {
  position: Position | null;
  map: GoogleMap | null;
  title?: string;
  addListener(name: string, callback: () => void): Listener;
};
export type MapConstructor = new (element: HTMLElement, options: object) => GoogleMap;
export type MarkerConstructor = new (options: object) => AdvancedMarker;
export type Maps = {
  Map?: MapConstructor;
  marker?: { AdvancedMarkerElement: MarkerConstructor };
  importLibrary?(name: "maps"): Promise<{ Map: MapConstructor }>;
  importLibrary?(name: "marker"): Promise<{ AdvancedMarkerElement: MarkerConstructor }>;
};
export type MapsWindow = Window & {
  google?: { maps?: Maps };
  gm_authFailure?: () => void;
};
export type MapStatus =
  | { phase: "loading" | "ready"; message: string }
  | { phase: "error"; message: string; retryable: boolean };

export const MAPS_AUTH_MESSAGE =
  "Google Maps authentication failed. You can still use a street address. Check your API key configuration, billing, and access restrictions; save your draft before reloading the page.";
export const MAPS_LOAD_MESSAGE =
  "Unable to load Google Maps. You can still use a street address or retry the map.";
export const MAPS_MISSING_KEY_MESSAGE =
  "Google Maps is not configured. You can still use a street address.";

type LoaderState = {
  pending?: Promise<Maps>;
  failedScripts: WeakSet<HTMLScriptElement>;
  authFailed: boolean;
  subscribers: Set<() => void>;
  authPrevious?: () => void;
  authHook?: () => void;
};

const loads = new WeakMap<MapsWindow, LoaderState>();

function loaderState(host: MapsWindow): LoaderState {
  let state = loads.get(host);
  if (!state) {
    state = { authFailed: false, failedScripts: new WeakSet(), subscribers: new Set() };
    loads.set(host, state);
  }
  return state;
}

export function isGoogleMapsAuthFailed(host: MapsWindow): boolean {
  return loaderState(host).authFailed;
}

export function watchGoogleMapsAuth(host: MapsWindow, callback: () => void): () => void {
  const state = loaderState(host);
  // Share the hook across consumers and preserve any pre-existing handler.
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

export function loadGoogleMaps(host: MapsWindow, apiKey: string): Promise<Maps> {
  const state = loaderState(host);
  if (state.authFailed) return Promise.reject(new Error(MAPS_AUTH_MESSAGE));
  if (state.pending) return state.pending;
  if (host.google?.maps?.Map || host.google?.maps?.importLibrary) {
    return Promise.resolve(host.google.maps);
  }
  if (!apiKey.trim()) return Promise.reject(new Error(MAPS_MISSING_KEY_MESSAGE));

  const existing = [
    ...host.document.querySelectorAll<HTMLScriptElement>(
      'script[src^="https://maps.googleapis.com/maps/api/js"]',
    ),
  ].find(script => !state.failedScripts.has(script));
  const script = existing ?? host.document.createElement("script");
  if (!existing) {
    script.src =
      "https://maps.googleapis.com/maps/api/js?key=" +
      encodeURIComponent(apiKey) +
      "&v=weekly&libraries=marker";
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
        reject(error ?? new Error(MAPS_LOAD_MESSAGE));
      } else {
        resolve(host.google.maps);
      }
    };
    const loaded = () => finish(state.authFailed ? new Error(MAPS_AUTH_MESSAGE) : undefined);
    const failed = () => finish(new Error(MAPS_LOAD_MESSAGE));
    const unwatch = watchGoogleMapsAuth(host, () => finish(new Error(MAPS_AUTH_MESSAGE)));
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

export function resolveMapConstructors(
  maps: Maps,
  host: MapsWindow,
  isCancelled: () => boolean,
  timeoutMs = 15000,
): { promise: Promise<{ Map: MapConstructor; Marker: MarkerConstructor }>; cancel: () => void } {
  let timer: number | undefined;
  let cancel = () => {};
  const deadline = new Promise<never>((_, reject) => {
    cancel = () => {
      host.clearTimeout(timer);
      reject(new Error(MAPS_LOAD_MESSAGE));
    };
    timer = host.setTimeout(cancel, timeoutMs);
  });
  const libraries = (async () => {
    const Map = maps.Map ?? (await maps.importLibrary?.("maps"))?.Map;
    if (isCancelled()) throw new Error(MAPS_LOAD_MESSAGE);
    const Marker =
      maps.marker?.AdvancedMarkerElement ??
      (await maps.importLibrary?.("marker"))?.AdvancedMarkerElement;
    if (!Map || !Marker) throw new Error(MAPS_LOAD_MESSAGE);
    return { Map, Marker };
  })();
  if (isCancelled()) cancel();
  const promise = Promise.race([libraries, deadline]).finally(() => {
    host.clearTimeout(timer);
  });
  return { promise, cancel };
}
