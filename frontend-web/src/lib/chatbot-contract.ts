/* API contract · event and place validation · check stream and storage inputs before rendering. */

export type ChatbotHistoryEntry = { role: "user" | "assistant"; text: string };
export type ChatbotLocation = { latitude: number; longitude: number };
export type ChatbotRequest = { message: string; history: ChatbotHistoryEntry[]; location?: ChatbotLocation };

type Area = { id: string; name: string };
type Attribute = { attributeId: string; name: string; averageScore: number };
type Aspect = { label: string; praiseCount: number; complaintCount: number };
type Usage = { promptTokens: number; completionTokens: number; totalTokens: number };

export type ChatbotPlace = {
  placeId: string;
  name: string;
  link: string;
  rating: number | null;
  reviewCount: number;
  categoryId: string | null;
  address: string | null;
  area: Area | null;
  priceLevel: string | null;
  attributes: Attribute[];
  aspects: Aspect[];
  distanceMeters?: number;
};

type ItineraryCategory = "cafe" | "restaurant-food" | "fashion-store";
type ItineraryStop = { activity: string; categoryId: ItineraryCategory; place: ChatbotPlace | null };
type ItineraryOrder = { stops: ItineraryStop[]; legKm: number[]; totalKm: number; mapsUrl: string | null };
export type ChatbotItinerary = ItineraryOrder & { alternative?: ItineraryOrder };

export type ChatbotEvent =
  | { type: "status"; message: string }
  | { type: "places" | "comparison"; places: ChatbotPlace[] }
  | { type: "itinerary"; itinerary: ChatbotItinerary }
  | { type: "delta"; text: string }
  | { type: "done"; usage: Usage }
  | { type: "error"; code: string };

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isCount(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function isRating(value: unknown): value is number {
  return typeof value === "number" && value >= 0 && value <= 5;
}

function isNullableString(value: unknown): value is string | null {
  return value === null || typeof value === "string";
}

// Matches "/places/cafe". Skips "/places/cafe/reviews".
const PLACE_HREF = /^\/places\/([^/?#\s]+)$/;
// Matches a decoded slash, backslash, whitespace or control character. Skips "cafe-1".
const UNSAFE_DECODED_ID_CHARACTER = /[/\\\s\p{Cc}]/u;

export function isPlaceHref(href: string): boolean {
  const match = PLACE_HREF.exec(href);
  if (!match || match[0] !== href) return false;
  try {
    // Decoded dot segments and separators can change the destination during navigation.
    const id = decodeURIComponent(match[1]);
    return !UNSAFE_DECODED_ID_CHARACTER.test(id) && id !== "." && id !== "..";
  } catch {
    return false;
  }
}

function isArea(value: unknown): value is Area {
  return isRecord(value) && typeof value.id === "string" && typeof value.name === "string";
}

function isAttribute(value: unknown): value is Attribute {
  return isRecord(value) && typeof value.attributeId === "string" && typeof value.name === "string" &&
    isRating(value.averageScore);
}

function isAspect(value: unknown): value is Aspect {
  return isRecord(value) && typeof value.label === "string" && isCount(value.praiseCount) && isCount(value.complaintCount);
}

function parsePlace(value: unknown): ChatbotPlace | null {
  if (!isRecord(value)) return null;
  const { placeId, name, link, rating, reviewCount, categoryId = null, address = null, area = null,
    priceLevel = null, attributes, aspects, distanceMeters } = value;
  if (typeof placeId !== "string" || typeof name !== "string" || typeof link !== "string" ||
      link !== `/places/${placeId}` || !isPlaceHref(link) || (rating !== null && !isRating(rating)) ||
      !isCount(reviewCount) || !isNullableString(categoryId) || !isNullableString(address) ||
      (area !== null && !isArea(area)) || !isNullableString(priceLevel) ||
      (distanceMeters !== undefined && !isCount(distanceMeters)) ||
      !Array.isArray(attributes) || !attributes.every(isAttribute) || !Array.isArray(aspects) || !aspects.every(isAspect)) {
    return null;
  }
  return {
    placeId, name, link, rating, reviewCount, categoryId, address, area, priceLevel, attributes, aspects,
    ...(distanceMeters === undefined ? {} : { distanceMeters }),
  };
}

export function parseChatbotPlaces(value: unknown): ChatbotPlace[] | null {
  if (!Array.isArray(value)) return null;
  const places: ChatbotPlace[] = [];
  for (const row of value) {
    const place = parsePlace(row);
    if (!place) return null;
    places.push(place);
  }
  return places;
}

function isDistance(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value) && value >= 0;
}

// Matches the encoded "10.77%2C106.7". Skips addresses and unencoded separators.
const MAP_POINT = "-?\\d+(?:\\.\\d+)?(?:e[+-]\\d+)?";
const MAP_COORDINATES = `${MAP_POINT}%2C${MAP_POINT}`;

function isMapsUrl(value: unknown, found: number): value is string | null {
  if (found < 2) return value === null;
  if (typeof value !== "string") return false;
  const stops = `origin=${MAP_COORDINATES}&destination=${MAP_COORDINATES}`;
  const waypoints = found > 2 ? `&waypoints=${Array(found - 2).fill(MAP_COORDINATES).join("%7C")}` : "";
  const url = new RegExp(`^https://www\\.google\\.com/maps/dir/\\?api=1&${stops}${waypoints}$`);
  return url.exec(value)?.[0] === value;
}

function parseItineraryOrder(value: unknown): ItineraryOrder | null {
  if (!isRecord(value)) return null;
  const { stops, legKm, totalKm, mapsUrl } = value;
  if (!Array.isArray(stops) || stops.length < 2 || stops.length > 4 ||
      !Array.isArray(legKm) || !legKm.every(isDistance) || !isDistance(totalKm)) return null;

  const parsed: ItineraryStop[] = [];
  let found = 0;
  for (const stop of stops) {
    if (!isRecord(stop)) return null;
    const { activity, categoryId } = stop;
    if (typeof activity !== "string" || !activity.trim() || activity.length > 120 ||
        (categoryId !== "cafe" && categoryId !== "restaurant-food" && categoryId !== "fashion-store")) return null;
    const place = parsePlace(stop.place);
    if (!place && stop.place !== null) return null;
    if (place) found++;
    parsed.push({ activity, categoryId, place });
  }
  if (legKm.length !== Math.max(0, found - 1) || !isMapsUrl(mapsUrl, found)) return null;
  return { stops: parsed, legKm, totalKm, mapsUrl };
}

export function parseChatbotItinerary(value: unknown): ChatbotItinerary | null {
  if (!isRecord(value)) return null;
  const original = parseItineraryOrder(value);
  if (!original || value.alternative === undefined) return original;
  const alternative = parseItineraryOrder(value.alternative);
  return alternative ? { ...original, alternative } : null;
}

export function parseChatbotEvent(type: string, value: unknown): ChatbotEvent | null {
  if (!isRecord(value)) return null;
  switch (type) {
    case "status": return typeof value.message === "string" ? { type, message: value.message } : null;
    case "delta": return typeof value.text === "string" ? { type, text: value.text } : null;
    case "error": return typeof value.code === "string" && value.code ? { type, code: value.code } : null;
    case "places":
    case "comparison": {
      const places = parseChatbotPlaces(value.places);
      return places ? { type, places } : null;
    }
    case "itinerary": {
      const itinerary = parseChatbotItinerary(value);
      return itinerary ? { type, itinerary } : null;
    }
    case "done": {
      if (!isRecord(value.usage)) return null;
      const { promptTokens, completionTokens, totalTokens } = value.usage;
      return isCount(promptTokens) && isCount(completionTokens) && isCount(totalTokens)
        ? { type, usage: { promptTokens, completionTokens, totalTokens } } : null;
    }
    default: return null;
  }
}

export function mergePlaces(current: ChatbotPlace[], incoming: ChatbotPlace[]): ChatbotPlace[] {
  const places = new Map(current.map(place => [place.placeId, place]));
  for (const place of incoming) {
    const distanceMeters = place.distanceMeters ?? places.get(place.placeId)?.distanceMeters;
    places.set(place.placeId, distanceMeters === undefined ? place : { ...place, distanceMeters });
  }
  return [...places.values()].sort((a, b) =>
    (a.distanceMeters ?? Number.MAX_SAFE_INTEGER) - (b.distanceMeters ?? Number.MAX_SAFE_INTEGER),
  );
}
