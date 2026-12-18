"use client";

import { useEffect, useState, useSyncExternalStore } from "react";
import { api } from "@/lib/api-client";

const subscribe = (listener: () => void) => api.subscribe(listener);
const snapshot = () => api.getVersion();

type AccessSnapshot = {
  version: number;
  accountId: string;
  authorized: boolean;
  error: string;
};

type InflightAccess = {
  version: number;
  accountId: string;
  controller: AbortController | null;
  consumers: number;
  promise: Promise<AccessSnapshot | null>;
};

let cachedAccess: AccessSnapshot | null = null;
let inflightAccess: InflightAccess | null = null;

function isAbortError(cause: unknown): boolean {
  return (
    typeof cause === "object" &&
    cause !== null &&
    "name" in cause &&
    (cause as { name?: unknown }).name === "AbortError"
  );
}

function getOrStartAccessRequest(version: number, accountId: string): InflightAccess {
  if (
    inflightAccess &&
    inflightAccess.version === version &&
    inflightAccess.accountId === accountId &&
    !inflightAccess.controller?.signal.aborted
  ) {
    inflightAccess.consumers += 1;
    return inflightAccess;
  }

  if (inflightAccess && inflightAccess.version !== version) {
    inflightAccess.controller?.abort();
    inflightAccess = null;
  }

  const controller = typeof AbortController === "function" ? new AbortController() : null;
  const entry: InflightAccess = {
    version,
    accountId,
    controller,
    consumers: 1,
    promise: Promise.resolve(null),
  };

  entry.promise = api
    .request<{ id: string; roles: string[] }>(
      "/api/auth/me",
      controller ? { signal: controller.signal } : undefined,
    )
    .then((me): AccessSnapshot | null => {
      if (controller?.signal.aborted || version !== api.getVersion()) return null;
      if (
        !me ||
        me.id !== accountId ||
        !Array.isArray(me.roles) ||
        !me.roles.every((role) => typeof role === "string")
      ) {
        throw new Error("Invalid authenticated roles response.");
      }
      const next: AccessSnapshot = {
        version,
        accountId,
        authorized: hasSystemAdminRole(me.roles),
        error: "",
      };
      cachedAccess = next;
      return next;
    })
    .catch((cause): AccessSnapshot | null => {
      if (controller?.signal.aborted || isAbortError(cause) || version !== api.getVersion()) {
        return null;
      }
      const next: AccessSnapshot = {
        version,
        accountId,
        authorized: false,
        error:
          cause instanceof Error
            ? cause.message
            : "Unable to read authenticated roles.",
      };
      const status =
        typeof cause === "object" && cause !== null && "status" in cause
          ? Number((cause as { status?: unknown }).status)
          : 0;
      const isPermanentDenial = status === 401 || status === 403;
      if (isPermanentDenial) {
        cachedAccess = next;
      }
      return next;
    })
    .finally(() => {
      if (inflightAccess === entry) {
        inflightAccess = null;
      }
    });

  inflightAccess = entry;
  return entry;
}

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

  const session = api.getSession();
  const cachedMatch =
    session &&
    cachedAccess &&
    cachedAccess.version === version &&
    cachedAccess.accountId === session.accountId
      ? cachedAccess
      : null;

  useEffect(() => {
    const currentSession = api.getSession();
    if (!currentSession) {
      if (inflightAccess) {
        inflightAccess.controller?.abort();
        inflightAccess = null;
      }
      cachedAccess = null;
      return;
    }

    const accountId = currentSession.accountId;
    if (
      cachedAccess &&
      cachedAccess.version === version &&
      cachedAccess.accountId === accountId
    ) {
      return;
    }

    let active = true;
    const entry = getOrStartAccessRequest(version, accountId);

    void entry.promise.then((resolved) => {
      if (!active || !resolved || version !== api.getVersion()) return;
      setResult({
        version,
        attempt,
        authorized: resolved.authorized,
        error: resolved.error,
      });
    });

    return () => {
      active = false;
      entry.consumers = Math.max(0, entry.consumers - 1);
      if (entry.consumers === 0) {
        entry.controller?.abort();
        if (inflightAccess === entry) {
          inflightAccess = null;
        }
      }
    };
  }, [version, attempt]);

  const settled = Boolean(cachedMatch) || (result.version === version && result.attempt === attempt);
  const authorized = cachedMatch ? cachedMatch.authorized : settled && result.authorized;
  const error = cachedMatch ? cachedMatch.error : settled ? result.error : "";

  return {
    version,
    authorized,
    loading: !!session && !settled,
    error,
    retry: () => {
      if (cachedAccess && cachedAccess.version === version) {
        cachedAccess = null;
      }
      setAttempt((value) => value + 1);
    },
  };
}
