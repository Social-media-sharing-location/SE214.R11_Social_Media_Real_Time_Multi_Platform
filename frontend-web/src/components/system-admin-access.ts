"use client";

import { useEffect, useState, useSyncExternalStore } from "react";
import { api } from "@/lib/api-client";

const subscribe = (listener: () => void) => api.subscribe(listener);
const snapshot = () => api.getVersion();

export function hasSystemAdminRole(roles: unknown): boolean {
  return (
    Array.isArray(roles) &&
    (roles.includes("ADMIN") || roles.includes("ROLE_ADMIN"))
  );
}

export function useSystemAdminAccess() {
  const version = useSyncExternalStore(subscribe, snapshot, () => -1);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState({
    version: -1,
    attempt: -1,
    authorized: false,
    error: "",
  });

  useEffect(() => {
    const session = api.getSession();
    if (!session) return;
    let active = true;
    const accountId = session.accountId;
    void api
      .request<{ id: string; roles: string[] }>("/api/auth/me")
      .then((me) => {
        if (
          !me ||
          me.id !== accountId ||
          !Array.isArray(me.roles) ||
          !me.roles.every((role) => typeof role === "string")
        ) {
          throw new Error("Invalid authenticated roles response.");
        }
        if (active && version === api.getVersion()) {
          setResult({
            version,
            attempt,
            authorized: hasSystemAdminRole(me.roles),
            error: "",
          });
        }
      })
      .catch((cause) => {
        if (active && version === api.getVersion()) {
          setResult({
            version,
            attempt,
            authorized: false,
            error:
              cause instanceof Error
                ? cause.message
                : "Unable to read authenticated roles.",
          });
        }
      });
    return () => {
      active = false;
    };
  }, [version, attempt]);

  const settled = result.version === version && result.attempt === attempt;
  return {
    version,
    authorized: settled && result.authorized,
    loading: !!api.getSession() && !settled,
    error: settled ? result.error : "",
    retry: () => setAttempt((value) => value + 1),
  };
}
