import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "@/lib/api-client";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import type { Outing } from "@/lib/outings-contract";
import { errorMessage } from "./outing-shared";

export type MutateOuting = (action: () => Promise<Outing>, success?: string) => Promise<boolean>;

export function useOuting(id: string, locale: Locale = "vi") {
  const [outing, setOuting] = useState<Outing | null>(null);
  const [loadError, setLoadError] = useState("");
  const [notice, setNotice] = useState<{ text: string; error: boolean } | null>(null);
  const [busy, setBusy] = useState(false);
  const request = useRef<AbortController | null>(null);
  const writing = useRef(false);
  const mounted = useRef(false);
  const localeRef = useRef(locale);
  useEffect(() => {
    localeRef.current = locale;
  }, [locale]);

  const refresh = useCallback(async () => {
    if (writing.current || request.current) return;
    const controller = new AbortController();
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(20_000)]);
    request.current = controller;
    try {
      const next = await outingsApi.get(id, signal);
      if (!controller.signal.aborted) {
        setOuting(next);
        setLoadError("");
      }
    } catch (error) {
      if (controller.signal.aborted) return;
      if (error instanceof ApiError && [401, 403, 404].includes(error.status)) setOuting(null);
      const loc = localeRef.current;
      setLoadError(
        errorMessage(
          error,
          loc === "en" ? "Could not load this outing." : "Không tải được cuộc hẹn.",
          loc,
        ),
      );
    } finally {
      if (request.current === controller) request.current = null;
    }
  }, [id]);

  useEffect(() => {
    mounted.current = true;
    const check = () => {
      if (document.visibilityState === "visible") void refresh();
    };
    const initial = window.setTimeout(() => void refresh(), 0);
    const timer = window.setInterval(check, 12_000);
    document.addEventListener("visibilitychange", check);
    window.addEventListener("focus", check);
    return () => {
      mounted.current = false;
      clearTimeout(initial);
      clearInterval(timer);
      document.removeEventListener("visibilitychange", check);
      window.removeEventListener("focus", check);
      request.current?.abort();
      request.current = null;
    };
  }, [refresh]);

  const mutate: MutateOuting = async (action, success) => {
    if (writing.current) return false;
    writing.current = true;
    request.current?.abort();
    request.current = null;
    setBusy(true);
    setNotice(null);
    let shouldRefresh = false;
    let succeeded = false;
    try {
      const next = await action();
      if (!mounted.current) return true;
      setOuting(next);
      setLoadError("");
      if (success) setNotice({ text: success, error: false });
      succeeded = true;
    } catch (error) {
      if (!mounted.current) return false;
      const loc = localeRef.current;
      setNotice({
        text: errorMessage(
          error,
          loc === "en" ? "Could not update this outing." : "Không cập nhật được cuộc hẹn.",
          loc,
        ),
        error: true,
      });
      shouldRefresh = error instanceof ApiError && [403, 404, 409, 422].includes(error.status);
    } finally {
      writing.current = false;
      if (mounted.current) {
        setBusy(false);
        if (shouldRefresh) void refresh();
      }
    }
    return succeeded;
  };

  return { outing, loadError, notice, busy, refresh, mutate };
}
