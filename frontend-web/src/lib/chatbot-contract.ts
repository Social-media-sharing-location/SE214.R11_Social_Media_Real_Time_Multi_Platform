/* API contract · event and place validation · check stream and storage inputs before rendering. */

export type ChatbotHistoryEntry = { role: "user" | "assistant"; text: string };
export type ChatbotLocation = { latitude: number; longitude: number };
export type ChatbotRequest = {
  message: string; history: ChatbotHistoryEntry[]; location?: ChatbotLocation; locationDenied?: boolean;
};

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

export type ItineraryChoice = ChatbotPlace & { latitude: number; longitude: number };
export type ItineraryStop = {
  activity: string; categoryId: string; suggested: boolean; time: string | null; choices: ItineraryChoice[];
};
export type ItineraryOption = { kind: "taste" | "rated" | "nearby" | "fresh"; placeIds: (string | null)[] };
type ItineraryNote = { code: "UNSUPPORTED_ACTIVITY" | "LEFT_OUT" | "BUDGET_NOT_MET" | "NO_PLACE"; items: string[] };
export type ChatbotItinerary = {
  areaName: string; startsNearUser: boolean; stops: ItineraryStop[]; options: ItineraryOption[]; notes: ItineraryNote[];
};

export type ChatbotEvent =
  | { type: "status"; message: string }
  | { type: "location_required" }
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

export function isStopTime(value: unknown): value is string | null {
  return value === null || (typeof value === "string" && /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/.exec(value)?.[0] === value);
}

export function isCoordinate(value: unknown, limit: number): value is number {
  return typeof value === "number" && Math.abs(value) <= limit;
}

export function isItineraryPlaceId(value: unknown): value is string {
  return typeof value === "string" && /^[A-Za-z0-9][A-Za-z0-9_-]{0,254}$/.exec(value)?.[0] === value;
}

function isNote(value: unknown): value is ItineraryNote {
  if (!isRecord(value)) return false;
  const { code, items } = value;
  return (code === "UNSUPPORTED_ACTIVITY" || code === "LEFT_OUT" || code === "BUDGET_NOT_MET" || code === "NO_PLACE") &&
    Array.isArray(items) && items.every(item => typeof item === "string");
}

export function parseChatbotItinerary(value: unknown): ChatbotItinerary | null {
  if (!isRecord(value)) return null;
  const { areaName, startsNearUser = false, stops, options, notes } = value;
  if (typeof areaName !== "string" || !areaName.trim() || Array.from(areaName).length > 120 ||
      typeof startsNearUser !== "boolean" ||
      !Array.isArray(stops) || stops.length < 1 || stops.length > 4 ||
      !Array.isArray(options) || options.length > 3 || !Array.isArray(notes) || !notes.every(isNote)) return null;

  const parsedStops: ItineraryStop[] = [];
  for (const stop of stops) {
    if (!isRecord(stop)) return null;
    const { activity, categoryId, suggested, time, choices } = stop;
    if (typeof activity !== "string" || !activity.trim() || Array.from(activity).length > 60 ||
        typeof categoryId !== "string" || !categoryId || typeof suggested !== "boolean" ||
        !isStopTime(time) || !Array.isArray(choices) || choices.length > 5) return null;
    const parsedChoices: ItineraryChoice[] = [];
    for (const choice of choices) {
      const place = parsePlace(choice);
      if (!place || !place.name.trim() || !isItineraryPlaceId(place.placeId) || !isRecord(choice) ||
          !isCoordinate(choice.latitude, 90) || !isCoordinate(choice.longitude, 180) ||
          (startsNearUser && (place.distanceMeters === undefined || place.distanceMeters > 30_000 ||
            place.distanceMeters % 50 !== 0)) ||
          parsedChoices.some(existing => existing.placeId === place.placeId)) return null;
      parsedChoices.push({ ...place, latitude: choice.latitude, longitude: choice.longitude });
    }
    parsedStops.push({ activity, categoryId, suggested, time, choices: parsedChoices });
  }

  const parsedOptions: ItineraryOption[] = [];
  for (const option of options) {
    if (!isRecord(option)) return null;
    const { kind, placeIds } = option;
    if ((kind !== "taste" && kind !== "rated" && kind !== "nearby" && kind !== "fresh") ||
        !Array.isArray(placeIds) || placeIds.length !== parsedStops.length) return null;
    const selected = placeIds.filter(id => id !== null);
    if (selected.length < 2 || new Set(selected).size !== selected.length || parsedOptions.some(row => row.kind === kind) ||
        !parsedStops.every(({ choices }, index) => choices.length
          ? choices.some(choice => choice.placeId === placeIds[index]) : placeIds[index] === null)) return null;
    parsedOptions.push({ kind, placeIds });
  }
  return { areaName, startsNearUser, stops: parsedStops, options: parsedOptions, notes };
}

export function parseChatbotEvent(type: string, value: unknown): ChatbotEvent | null {
  if (!isRecord(value)) return null;
  switch (type) {
    case "status": return typeof value.message === "string" ? { type, message: value.message } : null;
    case "location_required": return Object.keys(value).length === 0 ? { type } : null;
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
