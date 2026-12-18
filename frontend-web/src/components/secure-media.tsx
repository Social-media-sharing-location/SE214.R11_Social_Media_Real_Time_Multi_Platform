"use client";
import { useEffect, useState, useSyncExternalStore, type ComponentProps } from "react";
import { api } from "@/lib/api-client";

const subscribeSession = (listener: () => void) => api.subscribe(listener);
const sessionVersion = () => api.getVersion();
const serverVersion = () => -1;
type Source = { path: string; epoch: number; url?: string; error?: string };

interface InflightEntry {
  promise: Promise<Blob>;
  controller: AbortController;
  consumers: number;
}

let trackedEpoch = -1;
const inflightBlobs = new Map<string, InflightEntry>();

export function clearInflightMedia(nextEpoch = api.getVersion()): void {
  for (const entry of inflightBlobs.values()) {
    entry.controller.abort();
  }
  inflightBlobs.clear();
  trackedEpoch = nextEpoch;
}

function acquireProtectedBlob(
  path: string,
  epoch: number,
  allowAnonymous = false,
): { promise: Promise<Blob>; release: () => void } {
  if (trackedEpoch !== epoch) {
    clearInflightMedia(epoch);
  }

  const cacheKey = `${allowAnonymous ? "anon:" : "auth:"}${path}`;
  let entry = inflightBlobs.get(cacheKey);
  if (!entry) {
    const controller = new AbortController();
    const { signal } = controller;
    const promise = (async () => {
      try {
        return await api.requestBlob(path, { signal, anonymous: allowAnonymous && !api.getSession() });
      } catch (error) {
        const status =
          typeof error === "object" && error && "status" in error
            ? (error as { status?: number }).status
            : 0;
        if (status === 429 && !signal.aborted && api.getVersion() === epoch) {
          await new Promise((resolve) => setTimeout(resolve, 450));
          if (!signal.aborted && api.getVersion() === epoch) {
            return await api.requestBlob(path, { signal, anonymous: allowAnonymous && !api.getSession() });
          }
        }
        throw error;
      } finally {
        if (inflightBlobs.get(cacheKey)?.controller === controller) {
          inflightBlobs.delete(cacheKey);
        }
      }
    })();
    entry = { promise, controller, consumers: 0 };
    inflightBlobs.set(cacheKey, entry);
  }

  entry.consumers += 1;
  let released = false;
  const currentEntry = entry;
  return {
    promise: currentEntry.promise,
    release: () => {
      if (released) return;
      released = true;
      currentEntry.consumers -= 1;
      if (currentEntry.consumers <= 0 && inflightBlobs.get(cacheKey) === currentEntry) {
        currentEntry.controller.abort();
        inflightBlobs.delete(cacheKey);
      }
    },
  };
}

function useMediaSource(path: string, allowAnonymous = false): { url?: string; error?: string } {
  const epoch = useSyncExternalStore(subscribeSession, sessionVersion, serverVersion);
  const [source, setSource] = useState<Source | null>(null);
  const protectedMedia = path.startsWith("/api/media/");
  useEffect(() => {
    if (!protectedMedia || (!allowAnonymous && !api.getSession())) return;
    let active = true, objectUrl: string | undefined;
    const request = acquireProtectedBlob(path, epoch, allowAnonymous);
    const dispose = () => {
      active = false;
      request.release();
      if (objectUrl) { URL.revokeObjectURL(objectUrl); objectUrl = undefined; }
    };
    const unsubscribe = api.subscribe(() => {
      if (api.getVersion() !== epoch) {
        clearInflightMedia(api.getVersion());
        dispose();
      }
    });
    void request.promise.then(blob => {
      if (!active || api.getVersion() !== epoch) return;
      objectUrl = URL.createObjectURL(blob);
      setSource({ path, epoch, url: objectUrl });
    }).catch(error => {
      if (active && api.getVersion() === epoch) {
        setSource({ path, epoch, error: error instanceof Error ? error.message : "Không tải được ảnh." });
      }
    });
    return () => { unsubscribe(); dispose(); };
  }, [path, epoch, protectedMedia, allowAnonymous]);
  if (!protectedMedia) return { url: path };
  // Guard the render too: effects may not have cleaned up yet after a URL/account change.
  return source?.path === path && source.epoch === epoch && epoch === api.getVersion() ? source : {};
}

export function SecureImage({
  src,
  alt,
  className,
  style,
  allowAnonymous = false,
  ...props
}: Omit<ComponentProps<"img">, "src"> & { src: string; allowAnonymous?: boolean }) {
  const source = useMediaSource(src, allowAnonymous);
  return <>
    <img
      {...props}
      className={className}
      style={!source.url ? { ...style, display: "none" } : style}
      src={source.url}
      alt={alt}
      aria-busy={!source.url && !source.error || undefined}
    />
    {!source.url && !source.error && (
      <span
        aria-hidden="true"
        className={`block animate-pulse rounded-xl ${className ?? ""}`}
        style={{ backgroundColor: "var(--surface-subtle)", minHeight: "140px", ...style }}
      />
    )}
    {source.error && (
      <span
        className={`media-error flex items-center justify-center rounded-xl text-xs font-medium px-3 py-6 text-center ${className ?? ""}`}
        style={{
          backgroundColor: "var(--surface-subtle)",
          color: "var(--text-sub)",
          ...style,
        }}
        role="status"
      >
        {source.error}
      </span>
    )}
  </>;
}

export function SecureVideo({ src, ...props }: Omit<ComponentProps<"video">, "src"> & { src: string }) {
  const source = useMediaSource(src);
  return <>
    <video {...props} src={source.url} aria-busy={!source.url && !source.error || undefined} />
    {source.error && <span className="media-error" role="status">{source.error}</span>}
  </>;
}
