import type { RecommendationResult, SuggestedPlace } from "@/lib/recommendation-contract";

export function rankedPlaces(result: RecommendationResult, random: boolean, hidden: ReadonlySet<string>, draw: number, nearby = false) {
  const ranked = result.items.map((item, index) => ({ item: item as SuggestedPlace, position: index + 1, reason: item.shortReason, meters: item.distanceMeters }));
  const available = ranked.filter(({ item }) => !hidden.has(item.placeId));
  if (nearby) return available.filter(row => row.meters != null).sort((a, b) => Number(a.meters) - Number(b.meters)).slice(0, 3);
  if (!random) return available.slice(0, 3);
  if (result.surprise && !hidden.has(result.surprise.placeId)) {
    return [{ item: result.surprise, position: ranked.length + 1, reason: "", meters: null }];
  }
  return available.length ? [available[Math.floor(draw * available.length)]] : [];
}

export function snapshotMetadata() {
  return { receivedAt: Date.now(), draw: Math.random() };
}
