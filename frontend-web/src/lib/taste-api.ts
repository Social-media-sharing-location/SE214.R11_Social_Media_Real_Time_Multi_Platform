import { api, ApiError, type RequestOptions } from "./api-client.ts";
import { parseTasteProfile, type TasteProfileDto } from "./taste-contract.ts";

export type TasteRequestClient = {
  request<T>(path: string, options?: RequestOptions): Promise<T>;
};

export function createTasteApi(client: TasteRequestClient) {
  async function getMyTaste(): Promise<TasteProfileDto> {
    const raw = await client.request<unknown>("/api/recommendations/me/taste");
    const parsed = parseTasteProfile(raw);
    if (!parsed) throw new ApiError("Invalid taste profile response from server.", 502);
    return parsed;
  }

  /** "Không đúng": the aspect disappears from the user's own profile and stays hidden after reload. */
  async function hideTasteAspect(key: string): Promise<void> {
    await client.request<void>(`/api/recommendations/me/taste/aspects/${encodeURIComponent(key)}`, {
      method: "PUT",
      body: { hidden: true },
    });
  }

  return { getMyTaste, hideTasteAspect };
}

export const { getMyTaste, hideTasteAspect } = createTasteApi(api);
