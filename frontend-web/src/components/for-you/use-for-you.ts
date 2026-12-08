import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { Locale } from "@/lib/i18n";
import {
  dismissRecommendation, getRecommendations, getSavedPlaces, logRecommendationEvents, setSavedPlace,
  undoRecommendationDismissal, type Origin,
} from "@/lib/recommendation-api";
import type { Intent, PlaceSummary, RecommendationResult } from "@/lib/recommendation-contract";

type State =
  | { status: "loading" | "error"; result?: undefined }
  | { status: "ready"; result: RecommendationResult; receivedAt: number };

const GRID_SIZE = 3;

// Flow: request the rank for the current intent, record visible cards, and update saved/hidden state
// after the server confirms each change. Keep the ranked snapshot so undo can restore the same card.
export function useForYou(locale: Locale) {
  const [state, setState] = useState<State>({ status: "loading" });
  const [intent, setIntent] = useState<Intent>();
  const [locationStatus, setLocationStatus] = useState<"idle" | "locating" | "error">("idle");
  const [dismissed, setDismissed] = useState<ReadonlySet<string>>(new Set());
  const [undoTarget, setUndoTarget] = useState<string | null>(null);
  const [hidePending, setHidePending] = useState(false);
  const [hideError, setHideError] = useState<"hide" | "undo" | null>(null);
  const [saved, setSaved] = useState<PlaceSummary[] | null>(null);
  const [savedError, setSavedError] = useState(false);
  const [savePending, setSavePending] = useState<ReadonlySet<string>>(new Set());
  const activeRequest = useRef<AbortController | null>(null);
  const currentIntent = useRef<Intent | undefined>(undefined);
  const reported = useRef<{ result: RecommendationResult; ids: Set<string> } | null>(null);

  const load = useCallback((nextIntent?: Intent, origin?: Origin) => {
    activeRequest.current?.abort();
    const request = new AbortController();
    activeRequest.current = request;
    getRecommendations({ intent: nextIntent, origin, locale, limit: GRID_SIZE + 2, signal: request.signal }).then(
      result => { if (!request.signal.aborted) setState({ status: "ready", result, receivedAt: Date.now() }); },
      () => { if (!request.signal.aborted) setState({ status: "error" }); },
    );
  }, [locale]);

  const loadSaved = useCallback((signal?: AbortSignal) => {
    getSavedPlaces(signal).then(
      rows => { if (!signal?.aborted) setSaved(rows); },
      () => { if (!signal?.aborted) setSavedError(true); },
    );
  }, []);

  useEffect(() => {
    load(currentIntent.current);
    return () => activeRequest.current?.abort();
  }, [load]);

  useEffect(() => {
    const request = new AbortController();
    loadSaved(request.signal);
    return () => request.abort();
  }, [loadSaved]);

  const result = state.result;
  const surprise = result?.surprise ?? null;
  const cards = useMemo(() => (result?.items ?? [])
    .map((item, index) => ({ item, position: index + 1 }))
    .filter(({ item }) => !dismissed.has(item.placeId) && item.placeId !== surprise?.placeId)
    .slice(0, GRID_SIZE + 1), [result, dismissed, surprise]);

  useEffect(() => {
    if (!result) return;
    if (reported.current?.result !== result) reported.current = { result, ids: new Set() };
    const ids = reported.current.ids;
    const events = cards.flatMap(({ item, position }) => {
      if (ids.has(item.placeId)) return [];
      ids.add(item.placeId);
      return [{ placeId: item.placeId, type: "impression" as const, position }];
    });
    void logRecommendationEvents(result.modelVersion, events, result.requestId).catch(() => {});
  }, [result, cards]);

  function refresh() {
    setState({ status: "loading" });
    setLocationStatus("idle");
    load(currentIntent.current);
  }

  function selectIntent(value: Intent) {
    const next = currentIntent.current === value ? undefined : value;
    currentIntent.current = next;
    setIntent(next);
    refresh();
  }

  function prioritizeNearby() {
    if (!navigator.geolocation) {
      setLocationStatus("error");
      return;
    }
    setLocationStatus("locating");
    const pageRequest = activeRequest.current;
    // NFR-15: this click alone requests location. Use the coordinates in one request header, then discard them.
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        if (pageRequest?.signal.aborted) return;
        setLocationStatus("idle");
        setState({ status: "loading" });
        load(currentIntent.current, { latitude: coords.latitude, longitude: coords.longitude });
      },
      () => { if (!pageRequest?.signal.aborted) setLocationStatus("error"); },
      { timeout: 10_000 },
    );
  }

  async function hide(placeId: string, position: number) {
    if (!result || hidePending) return;
    setHidePending(true);
    setHideError(null);
    try {
      await dismissRecommendation(placeId, position, result.modelVersion, result.requestId);
      setDismissed(previous => new Set(previous).add(placeId));
      setUndoTarget(placeId);
    } catch {
      setHideError("hide");
    } finally {
      setHidePending(false);
    }
  }

  async function undo() {
    if (!undoTarget || hidePending) return;
    setHidePending(true);
    setHideError(null);
    const rankedRequest = activeRequest.current;
    try {
      await undoRecommendationDismissal(undoTarget);
      setDismissed(previous => new Set([...previous].filter(id => id !== undoTarget)));
      setUndoTarget(null);
      // A rank request started during undo can still reflect the dismissal it read before the DELETE.
      if (rankedRequest !== activeRequest.current || !result?.items.some(item => item.placeId === undoTarget)) refresh();
    } catch {
      setHideError("undo");
    } finally {
      setHidePending(false);
    }
  }

  async function toggleSaved(place: PlaceSummary, position?: number) {
    if (!saved || savePending.has(place.placeId)) return;
    const isSaved = saved.some(row => row.placeId === place.placeId);
    setSavedError(false);
    setSavePending(previous => new Set(previous).add(place.placeId));
    try {
      const context = result && position !== undefined
        ? { modelVersion: result.modelVersion, requestId: result.requestId, position }
        : undefined;
      await setSavedPlace(place.placeId, !isSaved, context);
      setSaved(previous => {
        const remaining = (previous ?? []).filter(row => row.placeId !== place.placeId);
        return isSaved ? remaining : [place, ...remaining];
      });
    } catch {
      setSavedError(true);
    } finally {
      setSavePending(previous => new Set([...previous].filter(id => id !== place.placeId)));
    }
  }

  function track(placeId: string, position: number, type: "impression" | "click") {
    if (result) void logRecommendationEvents(result.modelVersion, [{ placeId, type, position }], result.requestId).catch(() => {});
  }

  return {
    state, intent, selectIntent, prioritizeNearby, locationStatus, refresh, cards, surprise,
    hide, undo, undoTarget, hidePending, hideError, track,
    saved, savedError, savePending, toggleSaved,
    retrySaved: () => { setSavedError(false); loadSaved(); },
  };
}
