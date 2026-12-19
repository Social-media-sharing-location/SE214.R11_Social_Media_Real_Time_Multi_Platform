import type {
  GeoPoint,
  GeocodeOutcome,
  PlaceSuggestion,
} from "./google-maps-loader.ts";
import { isValidGeoPoint, normalizeCoordinate } from "./leaflet-map.ts";

export const VIETNAM_BBOX = {
  minLon: 102.1,
  minLat: 8.1,
  maxLon: 109.5,
  maxLat: 23.4,
} as const;

export const HCMC_GEOCODE_BIAS = {
  lat: 10.7769,
  lon: 106.7009,
} as const;

export type GeocodedCandidate = {
  placeId: string;
  description: string;
  mainText: string;
  secondaryText: string;
  point: GeoPoint;
};

export type GeocodeProxyResponse = {
  status: "OK" | "ZERO_RESULTS";
  items: GeocodedCandidate[];
};

export type PhotonFeatureProperties = {
  osm_type?: unknown;
  osm_id?: unknown;
  name?: unknown;
  housenumber?: unknown;
  street?: unknown;
  suburb?: unknown;
  district?: unknown;
  county?: unknown;
  city?: unknown;
  state?: unknown;
  country?: unknown;
  countrycode?: unknown;
};

export type PhotonFeature = {
  geometry?: {
    coordinates?: unknown;
  };
  properties?: PhotonFeatureProperties;
};

export type PhotonPayload = {
  features?: unknown;
};

function cleanText(value: unknown): string {
  return typeof value === "string" ? value.normalize("NFC").trim() : "";
}

function foldForCompare(value: string): string {
  return value
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/[đĐ]/g, "d")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, " ")
    .trim();
}

export function isPointInVietnam(point: GeoPoint): boolean {
  return (
    isValidGeoPoint(point) &&
    point.latitude >= VIETNAM_BBOX.minLat &&
    point.latitude <= VIETNAM_BBOX.maxLat &&
    point.longitude >= VIETNAM_BBOX.minLon &&
    point.longitude <= VIETNAM_BBOX.maxLon
  );
}

function appendUniquePart(parts: string[], candidate: string): void {
  const trimmed = cleanText(candidate);
  if (!trimmed) return;
  const foldedCandidate = foldForCompare(trimmed);
  if (!foldedCandidate) return;
  const alreadyCovered = parts.some(existing => {
    const foldedExisting = foldForCompare(existing);
    return (
      foldedExisting === foldedCandidate ||
      foldedExisting.includes(foldedCandidate) ||
      foldedCandidate.includes(foldedExisting)
    );
  });
  if (!alreadyCovered) {
    parts.push(trimmed);
  }
}

export function formatPhotonAddress(props: PhotonFeatureProperties | undefined): {
  description: string;
  mainText: string;
  secondaryText: string;
} {
  if (!props) {
    return { description: "", mainText: "", secondaryText: "" };
  }
  const name = cleanText(props.name);
  const housenumber = cleanText(props.housenumber);
  const street = cleanText(props.street);
  const streetLine =
    housenumber && street
      ? `${housenumber} ${street}`
      : street || housenumber;

  const primaryParts: string[] = [];
  if (name) appendUniquePart(primaryParts, name);
  if (streetLine) appendUniquePart(primaryParts, streetLine);

  const areaParts: string[] = [];
  for (const field of [props.suburb, props.district, props.county, props.city, props.state]) {
    appendUniquePart(areaParts, cleanText(field));
  }

  const allParts: string[] = [];
  for (const part of [...primaryParts, ...areaParts]) {
    appendUniquePart(allParts, part);
  }

  const mainText = primaryParts[0] || areaParts[0] || "";
  const secondaryParts: string[] = [];
  for (const part of allParts) {
    if (foldForCompare(part) !== foldForCompare(mainText)) {
      secondaryParts.push(part);
    }
  }

  const description = allParts.join(", ");
  const secondaryText = secondaryParts.join(", ");
  return { description, mainText: mainText || description, secondaryText };
}

export function parsePhotonFeatures(payload: unknown): GeocodedCandidate[] {
  if (!payload || typeof payload !== "object") return [];
  const rawFeatures = (payload as PhotonPayload).features;
  if (!Array.isArray(rawFeatures)) return [];

  const results: GeocodedCandidate[] = [];
  const seen = new Set<string>();

  for (let index = 0; index < rawFeatures.length; index++) {
    const feature = rawFeatures[index] as PhotonFeature | null | undefined;
    if (!feature || typeof feature !== "object") continue;
    const coords = feature.geometry?.coordinates;
    if (!Array.isArray(coords) || coords.length < 2) continue;
    const lon = Number(coords[0]);
    const lat = Number(coords[1]);
    const point: GeoPoint = {
      latitude: normalizeCoordinate(lat),
      longitude: normalizeCoordinate(lon),
    };
    if (!isPointInVietnam(point)) continue;

    const props = feature.properties;
    const countryCode = cleanText(props?.countrycode).toUpperCase();
    if (countryCode && countryCode !== "VN") continue;

    const { description, mainText, secondaryText } = formatPhotonAddress(props);
    if (!description) continue;

    const dedupeKey = `${foldForCompare(description)}:${point.latitude.toFixed(4)},${point.longitude.toFixed(4)}`;
    if (seen.has(dedupeKey)) continue;
    seen.add(dedupeKey);

    const osmType = cleanText(props?.osm_type) || "P";
    const osmId =
      typeof props?.osm_id === "number" || typeof props?.osm_id === "string"
        ? String(props.osm_id)
        : String(index);
    const placeId = `osm:${osmType}:${osmId}:${point.latitude.toFixed(6)},${point.longitude.toFixed(6)}`;

    results.push({
      placeId,
      description,
      mainText,
      secondaryText,
      point,
    });
  }

  return results;
}

export function parseGeocodeProxyResponse(payload: unknown): GeocodeProxyResponse | null {
  if (!payload || typeof payload !== "object") return null;
  const record = payload as { status?: unknown; items?: unknown };
  if (record.status !== "OK" && record.status !== "ZERO_RESULTS") return null;
  if (!Array.isArray(record.items)) return null;

  const items: GeocodedCandidate[] = [];
  for (const raw of record.items) {
    if (!raw || typeof raw !== "object") continue;
    const item = raw as Partial<GeocodedCandidate>;
    const placeId = cleanText(item.placeId);
    const description = cleanText(item.description);
    const mainText = cleanText(item.mainText) || description;
    const secondaryText = cleanText(item.secondaryText);
    const point = item.point;
    if (!placeId || !description || !point || !isValidGeoPoint(point)) continue;
    items.push({
      placeId,
      description,
      mainText,
      secondaryText,
      point: {
        latitude: normalizeCoordinate(point.latitude),
        longitude: normalizeCoordinate(point.longitude),
      },
    });
  }
  return {
    status: items.length > 0 ? "OK" : "ZERO_RESULTS",
    items,
  };
}

export type LeafletGeocoderClient = {
  geocodeAddress(address: string): Promise<GeocodeOutcome>;
  selectPrediction(placeId: string): Promise<GeocodeOutcome>;
  getSuggestions(input: string): Promise<PlaceSuggestion[]>;
  reverseGeocode(point: GeoPoint): Promise<string | null>;
};

const MAX_CACHED_CANDIDATES = 64;

export function createLeafletGeocoderClient({
  endpoint = "/geocode",
  fetchImpl = typeof fetch === "function" ? fetch.bind(globalThis) : undefined,
}: {
  endpoint?: string;
  fetchImpl?: typeof fetch;
} = {}): LeafletGeocoderClient {
  const suggestionCache = new Map<string, GeocodedCandidate>();

  const rememberCandidate = (item: GeocodedCandidate) => {
    if (suggestionCache.has(item.placeId)) {
      suggestionCache.delete(item.placeId);
    }
    suggestionCache.set(item.placeId, item);
    while (suggestionCache.size > MAX_CACHED_CANDIDATES) {
      const oldest = suggestionCache.keys().next().value;
      if (oldest === undefined) break;
      suggestionCache.delete(oldest);
    }
  };

  const queryProxy = async (params: Record<string, string>): Promise<GeocodeProxyResponse | null> => {
    if (!fetchImpl) return null;
    const search = new URLSearchParams(params);
    try {
      const response = await fetchImpl(`${endpoint}?${search.toString()}`, {
        method: "GET",
        headers: { Accept: "application/json" },
      });
      if (!response.ok) return null;
      const body = await response.json();
      return parseGeocodeProxyResponse(body);
    } catch {
      return null;
    }
  };

  return {
    async getSuggestions(input: string): Promise<PlaceSuggestion[]> {
      const trimmed = input.normalize("NFC").trim();
      if (trimmed.length < 3) return [];
      const data = await queryProxy({ mode: "suggest", q: trimmed });
      if (!data || data.status !== "OK") return [];
      for (const item of data.items) {
        rememberCandidate(item);
      }
      return data.items.map(item => ({
        placeId: item.placeId,
        description: item.description,
        mainText: item.mainText,
        secondaryText: item.secondaryText,
      }));
    },

    async geocodeAddress(address: string): Promise<GeocodeOutcome> {
      const trimmed = address.normalize("NFC").trim();
      if (!trimmed) return { ok: false, reason: "zero_results" };
      const data = await queryProxy({ mode: "search", q: trimmed });
      if (!data) return { ok: false, reason: "unavailable" };
      if (data.status !== "OK" || data.items.length === 0) {
        return { ok: false, reason: "zero_results" };
      }
      const first = data.items[0];
      rememberCandidate(first);
      return {
        ok: true,
        point: first.point,
        formattedAddress: first.description,
      };
    },

    async selectPrediction(placeId: string): Promise<GeocodeOutcome> {
      const cached = suggestionCache.get(placeId);
      if (cached) {
        return {
          ok: true,
          point: cached.point,
          formattedAddress: cached.description,
        };
      }
      return { ok: false, reason: "unavailable" };
    },

    async reverseGeocode(point: GeoPoint): Promise<string | null> {
      if (!isValidGeoPoint(point)) return null;
      const data = await queryProxy({
        mode: "reverse",
        lat: String(normalizeCoordinate(point.latitude)),
        lng: String(normalizeCoordinate(point.longitude)),
      });
      if (!data || data.status !== "OK" || data.items.length === 0) {
        return null;
      }
      return data.items[0].description;
    },
  };
}
