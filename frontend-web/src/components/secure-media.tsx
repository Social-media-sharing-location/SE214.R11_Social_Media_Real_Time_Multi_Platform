"use client";
import { useEffect, useState, useSyncExternalStore, type ComponentProps } from "react";
import { api } from "@/lib/api-client";

const subscribeSession = (listener: () => void) => api.subscribe(listener);
const sessionVersion = () => api.getVersion();
const serverVersion = () => -1;
type Source = { path: string; epoch: number; url?: string; error?: string };

let cachedEpoch = -1;
let epochController: AbortController | null = null;
const blobCache = new Map<string, Blob>();
const inflightBlobs = new Map<string, Promise<Blob>>();

function ensureEpochCache(epoch: number): AbortSignal {
  if (cachedEpoch !== epoch) {
    epochController?.abort();
    epochController = new AbortController();
    blobCache.clear();
    inflightBlobs.clear();
    cachedEpoch = epoch;
  }
  if (!epochController) epochController = new AbortController();
  return epochController.signal;
}

async function fetchProtectedBlob(path: string, epoch: number): Promise<Blob> {
  const signal = ensureEpochCache(epoch);
  const existing = blobCache.get(path);
  if (existing) return existing;
  const inflight = inflightBlobs.get(path);
  if (inflight) return inflight;

  const task = (async () => {
    try {
      const blob = await api.requestBlob(path, { signal });
      if (api.getVersion() === epoch) blobCache.set(path, blob);
      return blob;
    } catch (error) {
      const status = typeof error === "object" && error && "status" in error ? (error as { status?: number }).status : 0;
      if (status === 429 && !signal.aborted && api.getVersion() === epoch) {
        await new Promise((resolve) => setTimeout(resolve, 450));
        if (!signal.aborted && api.getVersion() === epoch) {
          const retryBlob = await api.requestBlob(path, { signal });
          if (api.getVersion() === epoch) blobCache.set(path, retryBlob);
          return retryBlob;
        }
      }
      throw error;
    } finally {
      inflightBlobs.delete(path);
    }
  })();
  inflightBlobs.set(path, task);
  return task;
}

function useMediaSource(path: string): { url?: string; error?: string } {
  const epoch = useSyncExternalStore(subscribeSession, sessionVersion, serverVersion);
  const [source, setSource] = useState<Source | null>(null);
  const protectedMedia = path.startsWith("/api/media/");
  useEffect(() => {
    if (!protectedMedia || !api.getSession()) return;
    let active = true, objectUrl: string | undefined;
    const dispose = () => {
      active = false;
      if (objectUrl) { URL.revokeObjectURL(objectUrl); objectUrl = undefined; }
    };
    const unsubscribe = api.subscribe(() => {
      if (api.getVersion() !== epoch) {
        ensureEpochCache(api.getVersion());
        dispose();
      }
    });
    void fetchProtectedBlob(path, epoch).then(blob => {
      if (!active || api.getVersion() !== epoch) return;
      objectUrl = URL.createObjectURL(blob);
      setSource({ path, epoch, url: objectUrl });
    }).catch(error => {
      if (active && api.getVersion() === epoch) {
        setSource({ path, epoch, error: error instanceof Error ? error.message : "Không tải được ảnh." });
      }
    });
    return () => { unsubscribe(); dispose(); };
  }, [path, epoch, protectedMedia]);
  if (!protectedMedia) return { url: path };
  // Guard the render too: effects may not have cleaned up yet after a URL/account change.
  return source?.path === path && source.epoch === epoch && epoch === api.getVersion() ? source : {};
}

export function SecureImage({ src, alt, className, style, ...props }: Omit<ComponentProps<"img">, "src"> & { src: string }) {
  const source = useMediaSource(src);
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
