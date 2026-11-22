"use client";

import { useEffect, useState, useSyncExternalStore } from "react";
import { api } from "@/lib/api-client";

const subscribe = (listener: () => void) => api.subscribe(listener);
const snapshot = () => api.getVersion();

export function useProposalAdminAccess() {
  const version = useSyncExternalStore(subscribe, snapshot, () => -1);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState({ version: -1, attempt: -1, authorized: false, error: "" });
  useEffect(() => {
    if (process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW !== "1" || !api.getSession()) return;
    let active = true;
    const accountId = api.getSession()?.accountId;
    void api.request<{ id: string; roles: string[] }>("/api/auth/me").then(me => {
      if (!me || me.id !== accountId || !Array.isArray(me.roles) || !me.roles.every(role => typeof role === "string")) throw new Error("Invalid authenticated roles response.");
      if (active && version === api.getVersion()) setResult({ version, attempt, authorized: me.roles.includes("ADMIN"), error: "" });
    }).catch(cause => {
      if (active && version === api.getVersion()) setResult({ version, attempt, authorized: false, error: cause instanceof Error ? cause.message : "Unable to read authenticated roles." });
    });
    return () => { active = false; };
  }, [version, attempt]);
  const settled = result.version === version && result.attempt === attempt;
  return {
    version,
    authorized: settled && result.authorized,
    loading: !!api.getSession() && !settled,
    error: settled ? result.error : "",
    retry: () => setAttempt(value => value + 1),
  };
}
