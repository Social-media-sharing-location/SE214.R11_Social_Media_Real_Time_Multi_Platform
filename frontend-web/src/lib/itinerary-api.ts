import { api, ApiError, type RequestOptions } from "./api-client.ts";
import { isSavedItinerary, type ItineraryInput } from "./itinerary.ts";

const base = "/api/recommendations/itineraries";
const pathFor = (id: string) => `${base}/${encodeURIComponent(id)}`;
const invalidResponse = () => new ApiError("INVALID_ITINERARY_RESPONSE", 502);

export function createItineraryApi(client: Pick<typeof api, "request">) {
  async function read(path: string, options?: RequestOptions) {
    const data = await client.request<unknown>(path, options);
    if (!isSavedItinerary(data)) throw invalidResponse();
    return data;
  }

  return {
    async list(signal?: AbortSignal) {
      const data = await client.request<unknown>(`${base}?limit=50&offset=0`, { signal });
      if (!Array.isArray(data) || data.length > 50 || !data.every(isSavedItinerary) ||
          new Set(data.map(row => row.id)).size !== data.length) throw invalidResponse();
      return data.sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt));
    },
    get(id: string, signal?: AbortSignal) {
      return read(pathFor(id), { signal });
    },
    save(body: ItineraryInput, id?: string) {
      return read(id ? pathFor(id) : base, { method: id ? "PUT" : "POST", body });
    },
    /** Update the saved copy. If it was deleted on the list page meanwhile, save the draft as a new itinerary. */
    async saveAgain(body: ItineraryInput, id: string) {
      try {
        return await read(pathFor(id), { method: "PUT", body });
      } catch (error) {
        // The API answers 404 for a deleted itinerary and for a missing place. In the second case POST fails with 404 too.
        if (!(error instanceof ApiError) || error.status !== 404) throw error;
        return read(base, { method: "POST", body });
      }
    },
    async remove(id: string) {
      await client.request(pathFor(id), { method: "DELETE" });
    },
  };
}

export function itineraryError(error: unknown, action: "load" | "save" | "delete") {
  const status = error instanceof ApiError ? error.status : undefined;
  if (action === "save" && (status === 400 || status === 404)) return "itinerary.placeGone";
  if (status === 404) return "itinerary.notFound";
  if (status === 409) return "itinerary.limit";
  if (status === 503) return "itinerary.unavailable";
  if (status === 0) return "itinerary.network";
  if (action === "load") return "itinerary.loadError";
  return action === "save" ? "itinerary.saveError" : "itinerary.deleteError";
}

export const itineraryApi = createItineraryApi(api);
