/* Load the signed-in view, cancel stale requests, and retry failed reads. */

import { useEffect, useState } from "react";
import type { CopyKey } from "@/lib/i18n";
import { itineraryError } from "@/lib/itinerary-api";

export function useSavedItinerary<T>(load: (signal: AbortSignal) => Promise<T>) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<CopyKey | null>(null);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(20_000)]);
    void load(signal).then(next => {
      if (!controller.signal.aborted) setData(next);
    }).catch(issue => {
      if (!controller.signal.aborted) setError(itineraryError(issue, "load"));
    });
    return () => controller.abort();
  }, [load, attempt]);

  function retry() {
    setError(null);
    setAttempt(value => value + 1);
  }

  return { data, setData, error, retry };
}
