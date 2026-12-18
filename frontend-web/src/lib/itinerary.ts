import {
  isCoordinate, isItineraryPlaceId, isStopTime,
  type ChatbotItinerary, type ItineraryOption,
} from "./chatbot-contract.ts";

export type Venue = {
  placeId: string; name: string; categoryId: string | null; available: boolean | null;
  address: string | null; latitude: number | null; longitude: number | null;
  priceLevel: string | null; rating: number | null;
  distanceMeters?: number;
};
export type RouteStop = { activity: string; time: string | null; venue: Venue | null };
export type ItineraryInput = {
  title: string; areaName: string; startsNearUser: boolean;
  stops: { activity: string; time: string | null; placeId: string }[];
};
type SavedStop = Omit<Venue, "categoryId" | "distanceMeters"> & { categoryId: string; activity: string; time: string | null };
export type SavedItinerary = {
  id: string; title: string; areaName: string; startsNearUser?: boolean; createdAt: string; updatedAt: string; stops: SavedStop[];
};
export type Selection = { index: number; placeId: string | null };
export type CardDraft = {
  step: "choose" | "adjust" | "review" | "saved"; selections: Selection[]; title?: string; savedId?: string;
};

function record(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function boundedText(value: unknown, max: number): value is string {
  return typeof value === "string" && Boolean(value.trim()) && Array.from(value.trim()).length <= max;
}

function nullableText(value: unknown) {
  return value === null || typeof value === "string";
}

export function isItineraryId(value: unknown): value is string {
  return typeof value === "string" && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.exec(value)?.[0] === value;
}

function isSavedStop(value: unknown): value is SavedStop {
  if (!record(value)) return false;
  const { activity, time, placeId, name, categoryId, available, address, latitude, longitude, priceLevel, rating } = value;
  return boundedText(activity, 60) && isStopTime(time) && isItineraryPlaceId(placeId) &&
    typeof name === "string" && Boolean(name.trim()) && typeof categoryId === "string" &&
    (available === null || typeof available === "boolean") && nullableText(address) && nullableText(priceLevel) &&
    (latitude === null || isCoordinate(latitude, 90)) && (longitude === null || isCoordinate(longitude, 180)) &&
    (rating === null || (typeof rating === "number" && rating >= 0 && rating <= 5));
}

function isDate(value: unknown) {
  return typeof value === "string" && Number.isFinite(Date.parse(value));
}

export function isSavedItinerary(value: unknown): value is SavedItinerary {
  if (!record(value)) return false;
  const { id, title, areaName, startsNearUser, createdAt, updatedAt, stops } = value;
  return isItineraryId(id) && boundedText(title, 120) && boundedText(areaName, 120) &&
    (startsNearUser === undefined || typeof startsNearUser === "boolean") &&
    isDate(createdAt) && isDate(updatedAt) && Array.isArray(stops) && stops.length >= 2 &&
    stops.length <= 4 && stops.every(isSavedStop) && new Set(stops.map(stop => stop.placeId)).size === stops.length;
}

export function parseCardDraft(value: unknown, itinerary: ChatbotItinerary): CardDraft | undefined {
  if (!record(value) || !itinerary.options.length) return;
  const { step, selections, title, savedId } = value;
  if ((step !== "choose" && step !== "adjust" && step !== "review" && step !== "saved") ||
      (savedId !== undefined && !isItineraryId(savedId)) || (step === "saved" && !savedId) ||
      (title !== undefined && (typeof title !== "string" || Array.from(title).length > 120)) ||
      !Array.isArray(selections) || selections.length > itinerary.stops.length) return;
  const parsed: Selection[] = [];
  for (const selection of selections) {
    if (!record(selection)) return;
    const { index, placeId } = selection;
    if (typeof index !== "number" || !Number.isInteger(index) || index <= (parsed.at(-1)?.index ?? -1)) return;
    const stop = itinerary.stops[index];
    if (!stop || (placeId !== null && !isItineraryPlaceId(placeId))) return;
    if (placeId === null ? stop.choices.length !== 0 :
      !stop.choices.some(choice => choice.placeId === placeId) || parsed.some(row => row.placeId === placeId)) return;
    parsed.push({ index, placeId });
  }
  if ((step !== "choose" || parsed.length) && parsed.filter(row => row.placeId !== null).length < 2) return;
  return { step, selections: parsed, title, savedId };
}

export function selectOption(option: ItineraryOption): Selection[] {
  return option.placeIds.map((placeId, index) => ({ index, placeId }));
}

export function swapChoices(itinerary: ChatbotItinerary, selections: Selection[], selection: Selection) {
  return itinerary.stops[selection.index].choices.filter(choice =>
    choice.placeId !== selection.placeId && !selections.some(row => row.placeId === choice.placeId));
}

export function swapStop(itinerary: ChatbotItinerary, selections: Selection[], index: number, placeId: string) {
  const current = selections.find(row => row.index === index);
  if (!current || !swapChoices(itinerary, selections, current).some(choice => choice.placeId === placeId)) return selections;
  return selections.map(row => row === current ? { index, placeId } : row);
}

export function canRemoveStop<T>(stops: T[], index: number, hasVenue: (stop: T) => boolean) {
  return stops.filter((stop, position) => position !== index && hasVenue(stop)).length >= 2;
}

export function removeStop<T>(stops: T[], index: number, hasVenue: (stop: T) => boolean) {
  return canRemoveStop(stops, index, hasVenue) ? stops.filter((_, position) => position !== index) : stops;
}

export function moveStop<T>(stops: T[], index: number, direction: -1 | 1): T[] {
  const next = index + direction;
  if (index < 0 || index >= stops.length || next < 0 || next >= stops.length) return stops;
  const reordered = [...stops];
  [reordered[index], reordered[next]] = [reordered[next], reordered[index]];
  return reordered;
}

export function selectedStops(itinerary: ChatbotItinerary, selections: Selection[]): RouteStop[] {
  return selections.map(({ index, placeId }) => {
    const { activity, time, choices } = itinerary.stops[index];
    const choice = choices.find(place => place.placeId === placeId);
    return { activity, time, venue: choice ? { ...choice, available: true } : null };
  });
}

export function savedStops(itinerary: SavedItinerary): RouteStop[] {
  // NFR-15: saved routes only have distance inputs for the legs between public venues.
  return itinerary.stops.map(({ activity, time, placeId, name, categoryId, available, address, latitude, longitude,
    priceLevel, rating }) => ({
    activity, time, venue: { placeId, name, categoryId, available, address, latitude, longitude, priceLevel, rating },
  }));
}

export function itineraryInput(title: string, areaName: string, stops: RouteStop[], startsNearUser = false): ItineraryInput | null {
  const bodyStops = stops.flatMap(({ activity, time, venue }) => venue ? [{ activity, time, placeId: venue.placeId }] : []);
  if (!boundedText(title, 120) || !boundedText(areaName, 120) || bodyStops.length < 2 || bodyStops.length > 4 ||
      new Set(bodyStops.map(stop => stop.placeId)).size !== bodyStops.length ||
      !bodyStops.every(stop => boundedText(stop.activity, 60) && isStopTime(stop.time) && isItineraryPlaceId(stop.placeId))) {
    return null;
  }
  return { title: title.trim(), areaName: areaName.trim(), startsNearUser, stops: bodyStops };
}

function coordinates(venue: Venue): [number, number] | null {
  const { latitude, longitude } = venue;
  return venue.available !== false && latitude !== null && longitude !== null ? [latitude, longitude] : null;
}

function distance(a: Venue, b: Venue): number | null {
  const from = coordinates(a);
  const to = coordinates(b);
  if (!from || !to) return null;
  const [lat1, lng1] = from.map(value => value * Math.PI / 180);
  const [lat2, lng2] = to.map(value => value * Math.PI / 180);
  // Haversine uses the mean Earth radius and clamps the chord for rounding near antipodes.
  const chord = Math.sin((lat2 - lat1) / 2) ** 2 + Math.cos(lat1) * Math.cos(lat2) * Math.sin((lng2 - lng1) / 2) ** 2;
  return 2 * 6371 * Math.asin(Math.sqrt(Math.min(1, chord)));
}

export function routeDistances(stops: RouteStop[], startsNearUser = false) {
  let previous: Venue | null = null;
  let total: number | null = 0;
  const legs: (number | null)[] = [];
  for (const { venue } of stops) {
    const fromUser = startsNearUser && !previous ? venue?.distanceMeters : undefined;
    const leg = fromUser === undefined ? (previous && venue ? distance(previous, venue) : null) : fromUser / 1000;
    legs.push(leg);
    if (!venue) continue;
    // FR-14: A rounded 1,200 m first leg plus 2 km between stops displays as approximately 3.2 km.
    if (fromUser !== undefined) total = fromUser / 1000;
    if (previous) total = total === null || leg === null ? null : total + leg;
    previous = venue;
  }
  return { legs, total };
}

function mapsQuery(venue: Venue): string | null {
  if (venue.available === false) return null;
  return venue.address?.trim() ? `${venue.name}, ${venue.address}` : coordinates(venue)?.join(",") ?? null;
}

export function placeMapsLink(venue: Venue) {
  const query = mapsQuery(venue);
  return query ? `https://www.google.com/maps/search/?${new URLSearchParams({ api: "1", query })}` : null;
}

export function routeMapsLink(stops: RouteStop[], startsNearUser = false) {
  const points: string[] = [];
  for (const { venue } of stops) {
    if (!venue) continue;
    const point = mapsQuery(venue);
    if (!point) return null;
    points.push(point);
  }
  if (points.length < (startsNearUser ? 1 : 2)) return null;
  const params = new URLSearchParams({ api: "1", destination: points[points.length - 1] });
  // NFR-15: Google Maps can use the device location when origin is omitted.
  if (!startsNearUser) params.set("origin", points[0]);
  const waypoints = points.slice(startsNearUser ? 0 : 1, -1);
  // Maps splits the decoded waypoints value on ASCII pipes. Preserve venue words and addresses with a lookalike.
  if (waypoints.length) params.set("waypoints", waypoints.map(point => point.replaceAll("|", "｜")).join("|"));
  return `https://www.google.com/maps/dir/?${params}`;
}
