import { api, ApiError, type RequestOptions } from "./api-client.ts";
import {
  parseRecommendations, parseSavedPlaces, type FeedbackContext, type Intent, type PlaceSummary, type RecommendationEvent,
  type RecommendationResult,
} from "./recommendation-contract.ts";
import type { Locale } from "./i18n.ts";

type RequestClient = { request<T>(path: string, options?: RequestOptions): Promise<T> };
export type Origin = { latitude: number; longitude: number };

type RecommendationQuery = {
  intent?: Intent;
  origin?: Origin;
  locale?: Locale;
  limit?: number;
  signal?: AbortSignal;
};

export function createRecommendationApi(client: RequestClient) {
  async function getRecommendations(query: RecommendationQuery = {}): Promise<RecommendationResult> {
    // NFR-15: the browser sends the pair in a request header so proxy error URLs never contain it.
    const { origin, intent, locale, limit, signal } = query;
    const headers = origin ? { "X-Recommendation-Origin": `${origin.latitude},${origin.longitude}` } : undefined;
    const params = new URLSearchParams();
    if (intent) params.set("intent", intent);
    if (locale) params.set("locale", locale);
    if (limit) params.set("limit", String(limit));
    const raw = await client.request<unknown>(`/api/recommendations${params.size ? `?${params}` : ""}`, { headers, signal });
    const parsed = parseRecommendations(raw);
    if (!parsed) throw new ApiError("Invalid recommendation response from server.", 502);
    return parsed;
  }

  async function dismissRecommendation(placeId: string, position: number, modelVersion: string, requestId?: string): Promise<void> {
    await client.request<void>(`/api/recommendations/${encodeURIComponent(placeId)}/dismiss`, {
      method: "POST",
      body: { position, modelVersion, ...(requestId && { requestId }) },
    });
  }

  async function undoRecommendationDismissal(placeId: string): Promise<void> {
    await client.request<void>(`/api/recommendations/${encodeURIComponent(placeId)}/dismiss`, { method: "DELETE" });
  }

  async function getSavedPlaces(signal?: AbortSignal): Promise<PlaceSummary[]> {
    const raw = await client.request<unknown>("/api/recommendations/saved", { signal });
    const parsed = parseSavedPlaces(raw);
    if (!parsed) throw new ApiError("Invalid saved places response from server.", 502);
    return parsed;
  }

  async function setSavedPlace(placeId: string, saved: boolean, context?: FeedbackContext): Promise<void> {
    await client.request<void>(`/api/recommendations/saved/${encodeURIComponent(placeId)}`, {
      method: saved ? "PUT" : "DELETE",
      ...(saved && context && { body: context }),
    });
  }

  async function readProactivePreference(options?: RequestOptions): Promise<boolean> {
    const result = await client.request<{ enabled?: unknown } | null>("/api/recommendations/me/proactive", options);
    if (typeof result?.enabled !== "boolean") throw new ApiError("Invalid proactive preference response.", 502);
    return result.enabled;
  }

  function getProactivePreference(signal?: AbortSignal): Promise<boolean> {
    return readProactivePreference({ signal });
  }

  function setProactivePreference(enabled: boolean): Promise<boolean> {
    return readProactivePreference({ method: "PUT", body: { enabled } });
  }

  async function logRecommendationEvents(
    modelVersion: string, events: RecommendationEvent[], requestId?: string,
  ): Promise<void> {
    if (events.length === 0) return;
    await client.request<void>("/api/recommendations/events", {
      method: "POST",
      body: { modelVersion, events, ...(requestId && { requestId }) },
      keepalive: true,
    });
  }

  return {
    getRecommendations, dismissRecommendation, undoRecommendationDismissal, getSavedPlaces, setSavedPlace,
    logRecommendationEvents, getProactivePreference, setProactivePreference,
  };
}

export const {
  getRecommendations, dismissRecommendation, undoRecommendationDismissal, getSavedPlaces, setSavedPlace,
  logRecommendationEvents, getProactivePreference, setProactivePreference,
} = createRecommendationApi(api);
