"use client";

import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import { useSocial } from "@/components/social-provider";
import { resolveLocaleTools } from "@/lib/i18n";
import { getSavedPlaces, setSavedPlace } from "@/lib/recommendation-api";
import type { FeedbackContext, PlaceSummary } from "@/lib/recommendation-contract";

type SavedPlaces = {
  saved: PlaceSummary[] | null;
  pending: ReadonlySet<string>;
  toggle: (place: PlaceSummary, context?: FeedbackContext) => Promise<void>;
  error: boolean;
  retry: () => void;
};
const Context = createContext<SavedPlaces | null>(null);

export function useSavedPlaces() {
  const value = useContext(Context);
  if (!value) throw new Error("useSavedPlaces requires SavedPlacesProvider");
  return value;
}

export function SavedPlacesProvider({ children }: { children: ReactNode }) {
  const social = useSocial();
  return <AccountSavedPlaces key={social.session?.accountId} t={resolveLocaleTools(social).t}>{children}</AccountSavedPlaces>;
}

function AccountSavedPlaces({ children, t }: { children: ReactNode; t: ReturnType<typeof resolveLocaleTools>["t"] }) {
  const [saved, setSaved] = useState<PlaceSummary[] | null>(null);
  const [pending, setPending] = useState<ReadonlySet<string>>(new Set());
  const writes = useRef(new Set<string>());
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const request = new AbortController();
    getSavedPlaces(request.signal).then(rows => {
      if (!request.signal.aborted) { setSaved(rows); setError(false); }
    }, () => { if (!request.signal.aborted) setError(true); });
    return () => request.abort();
  }, [attempt]);

  async function toggle(place: PlaceSummary, context?: FeedbackContext) {
    if (!saved || writes.current.has(place.placeId)) return;
    writes.current.add(place.placeId);
    setPending(new Set(writes.current));
    const add = !saved.some(row => row.placeId === place.placeId);
    try {
      await setSavedPlace(place.placeId, add, context);
      setSaved(prev => add ? [place, ...(prev ?? [])] : (prev ?? []).filter(row => row.placeId !== place.placeId));
      setError(false);
    } catch { setError(true); }
    finally { writes.current.delete(place.placeId); setPending(new Set(writes.current)); }
  }
  const retry = () => setAttempt(value => value + 1);
  return <Context.Provider value={{ saved, pending, toggle, error, retry }}>
    {children}
    {error && <p role="alert">{t(saved ? "forYou.saveError" : "forYou.savedError")} {!saved && <button type="button" onClick={retry}>{t("shell.retry")}</button>}</p>}
  </Context.Provider>;
}
