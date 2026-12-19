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
  street?: string;
  houseNumber?: string;
  district?: string;
  city?: string;
  state?: string;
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

export type ParsedQueryAddress = {
  houseNumber: string | null;
  streetPhrase: string;
  streetTokens: string[];
  areaTokens: string[];
  requestedProvince: string | null;
};

export type CandidateMatchKind = "exact" | "street_only" | "partial_token" | "mismatch";

const ROAD_PREFIX_RE = /^(?:duong|d|pho|hem|ngo|kiet|so|cong\s+truong|street|st|road|rd|avenue|ave|lane|ln)\s+/;
const TRAILING_ADMIN_SPLIT_RE =
  /\s+(?:(?:quan|q|phuong|p|xa|thi\s+tran|huyen|thi\s+xa|tx|thanh\s+pho|tp|tinh)\s+.+|(?:tphcm|hcm|ho\s+chi\s+minh|sai\s+gon|ha\s+noi|hanoi|da\s+nang|can\s+tho|hai\s+phong|thu\s+duc|hue))$/;

const GENERIC_AREA_TOKENS = new Set([
  "quan", "q", "phuong", "p", "thanh", "tp", "tphcm", "hcm", "viet", "nam", "vn", "district", "ward", "city", "tinh",
]);

const DISTINCTIVE_TOKEN_STOPWORDS = new Set([
  "duong", "pho", "hem", "ngo", "kiet", "so", "cong", "xa", "phuong", "quan", "huyen", "tinh",
  "thanh", "viet", "nam", "khong", "co", "that", "gia", "moi", "truong", "nha", "khu", "cho",
  "street", "road", "avenue", "lane", "ward", "district", "city",
]);

// Canonical Vietnam province/city aliases (sorted longest-first at lookup time).
const PROVINCE_ALIASES: ReadonlyArray<readonly [string, readonly string[]]> = [
  ["ho-chi-minh", ["thanh pho ho chi minh", "ho chi minh city", "tp ho chi minh", "ho chi minh", "tphcm", "tp hcm", "hcm", "sai gon", "saigon"]],
  ["ha-noi", ["thanh pho ha noi", "tp ha noi", "ha noi", "hanoi"]],
  ["hue", ["thanh pho hue", "thua thien hue", "tp hue", "hue"]],
  ["da-nang", ["thanh pho da nang", "tp da nang", "da nang", "danang"]],
  ["can-tho", ["thanh pho can tho", "tp can tho", "can tho"]],
  ["hai-phong", ["thanh pho hai phong", "tp hai phong", "hai phong", "haiphong"]],
  ["dong-nai", ["thanh pho dong nai", "tinh dong nai", "dong nai", "bien hoa"]],
  ["binh-duong", ["tinh binh duong", "binh duong", "thu dau mot", "di an", "thuan an"]],
  ["lam-dong", ["tinh lam dong", "lam dong", "da lat", "dalat", "bao loc"]],
  ["khanh-hoa", ["tinh khanh hoa", "khanh hoa", "nha trang", "cam ranh"]],
  ["ba-ria-vung-tau", ["ba ria vung tau", "vung tau", "ba ria"]],
  ["quang-nam", ["quang nam", "hoi an", "tam ky"]],
  ["quang-ninh", ["quang ninh", "ha long", "halong"]],
  ["kien-giang", ["kien giang", "phu quoc", "rach gia"]],
  ["an-giang", ["an giang", "long xuyen", "chau doc"]],
  ["bac-giang", ["bac giang"]],
  ["bac-kan", ["bac kan"]],
  ["bac-lieu", ["bac lieu"]],
  ["bac-ninh", ["bac ninh"]],
  ["ben-tre", ["ben tre"]],
  ["binh-dinh", ["binh dinh", "quy nhon"]],
  ["binh-phuoc", ["binh phuoc"]],
  ["binh-thuan", ["binh thuan", "phan thiet", "mui ne"]],
  ["ca-mau", ["ca mau"]],
  ["cao-bang", ["cao bang"]],
  ["dak-lak", ["dak lak", "buon ma thuot"]],
  ["dak-nong", ["dak nong"]],
  ["dien-bien", ["dien bien"]],
  ["dong-thap", ["dong thap", "cao lanh"]],
  ["gia-lai", ["gia lai", "pleiku"]],
  ["ha-giang", ["ha giang"]],
  ["ha-nam", ["ha nam"]],
  ["ha-tinh", ["ha tinh"]],
  ["hai-duong", ["hai duong"]],
  ["hau-giang", ["hau giang"]],
  ["hoa-binh", ["hoa binh"]],
  ["hung-yen", ["hung yen"]],
  ["kon-tum", ["kon tum"]],
  ["lai-chau", ["lai chau"]],
  ["lang-son", ["lang son"]],
  ["lao-cai", ["lao cai", "sa pa", "sapa"]],
  ["long-an", ["long an", "tan an"]],
  ["nam-dinh", ["nam dinh"]],
  ["nghe-an", ["nghe an", "tp vinh"]],
  ["ninh-binh", ["ninh binh"]],
  ["ninh-thuan", ["ninh thuan", "phan rang"]],
  ["phu-tho", ["phu tho", "viet tri"]],
  ["phu-yen", ["phu yen", "tuy hoa"]],
  ["quang-binh", ["quang binh", "dong hoi"]],
  ["quang-ngai", ["quang ngai"]],
  ["quang-tri", ["quang tri", "dong ha"]],
  ["soc-trang", ["soc trang"]],
  ["son-la", ["son la"]],
  ["tay-ninh", ["tay ninh"]],
  ["thai-binh", ["thai binh"]],
  ["thai-nguyen", ["thai nguyen"]],
  ["thanh-hoa", ["thanh hoa"]],
  ["tien-giang", ["tien giang", "my tho"]],
  ["tra-vinh", ["tra vinh"]],
  ["tuyen-quang", ["tuyen quang"]],
  ["vinh-long", ["vinh long"]],
  ["vinh-phuc", ["vinh phuc"]],
  ["yen-bai", ["yen bai"]],
];

function cleanText(value: unknown): string {
  return typeof value === "string" ? value.normalize("NFC").trim() : "";
}

function foldForCompare(value: string): string {
  return value
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/[đĐ]/g, "d")
    .toLowerCase()
    .replace(/[^a-z0-9/]+/g, " ")
    .replace(/\s+/g, " ")
    .trim();
}

function escapeRegExp(value: string): string {
  return value.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function containsWholePhrase(haystack: string, needle: string): boolean {
  if (!haystack || !needle) return false;
  return new RegExp(`(?:^|\\s)${escapeRegExp(needle)}(?:$|\\s)`).test(haystack);
}

export function detectVietnamProvince(text: string): string | null {
  const folded = foldForCompare(text);
  if (!folded) return null;
  for (const [canonical, aliases] of PROVINCE_ALIASES) {
    for (const alias of aliases) {
      if (containsWholePhrase(folded, alias)) {
        return canonical;
      }
    }
  }
  return null;
}

export function detectCandidateProvince(candidate: GeocodedCandidate): string | null {
  // Check structured city/state fields ONLY (never shop/POI name like "Bánh mì Hà Nội").
  const fromCity = detectVietnamProvince(candidate.city ?? "");
  if (fromCity) return fromCity;
  const fromState = detectVietnamProvince(candidate.state ?? "");
  if (fromState) return fromState;
  if (!candidate.city && !candidate.state) {
    return detectVietnamProvince(candidate.district ?? "");
  }
  return null;
}

export function extractAddressParts(query: string): ParsedQueryAddress {
  const normalized = cleanText(query);
  const segments = normalized
    .split(",")
    .map(part => part.trim())
    .filter(Boolean);
  let primaryFolded = foldForCompare(segments[0] ?? normalized);
  let trailingAreaFolded = segments.slice(1).map(foldForCompare).filter(Boolean);

  // Handle comma-less addresses like "227 Nguyễn Văn Cừ Quận 5" or "Lê Lợi Huế".
  if (segments.length === 1) {
    const adminMatch = primaryFolded.match(TRAILING_ADMIN_SPLIT_RE);
    if (adminMatch && adminMatch.index !== undefined && adminMatch.index > 0) {
      const splitIndex = adminMatch.index;
      const suffix = primaryFolded.slice(splitIndex).trim();
      const head = primaryFolded.slice(0, splitIndex).trim();
      if (head) {
        primaryFolded = head;
        trailingAreaFolded = [suffix];
      }
    }
  }

  let houseNumber: string | null = null;
  let streetWork = primaryFolded;

  const leadingNum = streetWork.match(
    /^(?:(?:so|hem|ngo|kiet)\s+)?(\d+[a-z]?(?:\/\d+[a-z]?)*)(?:\s+(.*))?$/,
  );
  if (leadingNum) {
    houseNumber = leadingNum[1];
    streetWork = (leadingNum[2] ?? "").trim();
  }

  // Strip generic road prefixes like "duong", "d" (from "Đ."), "pho", "hem", "cong truong".
  let previous = "";
  while (streetWork && streetWork !== previous) {
    previous = streetWork;
    streetWork = streetWork.replace(ROAD_PREFIX_RE, "").trim();
  }

  const streetTokens = streetWork
    .split(" ")
    .filter(token => token.length > 0);

  const areaText = trailingAreaFolded.join(" ");
  const requestedProvince = detectVietnamProvince(areaText);
  const areaTokens = trailingAreaFolded
    .flatMap(seg => seg.split(" "))
    .filter(token => token.length >= 2 && !GENERIC_AREA_TOKENS.has(token));

  return {
    houseNumber,
    streetPhrase: streetWork,
    streetTokens,
    areaTokens,
    requestedProvince,
  };
}

function candidateHasHouseNumber(candidate: GeocodedCandidate, expectedHouseNumber: string): boolean {
  const expected = foldForCompare(expectedHouseNumber);
  if (!expected) return true;

  const candidateNum = foldForCompare(candidate.houseNumber ?? "");
  if (candidateNum) {
    if (candidateNum === expected) return true;
    const candidateParts = candidateNum.split(/[\s-]+/).filter(Boolean);
    if (candidateParts.includes(expected)) return true;
  }

  // Match alley/house numbers embedded directly in street or mainText (e.g. "Hẻm 88 Võ Văn Ngân").
  const streetAndMain = foldForCompare([candidate.street ?? "", candidate.mainText].join(" "));
  return containsWholePhrase(streetAndMain, expected);
}

export function matchGeocodeCandidate(
  query: string,
  candidate: GeocodedCandidate,
): CandidateMatchKind {
  const parsed = extractAddressParts(query);
  if (!parsed.streetPhrase) {
    return "mismatch";
  }

  const streetAndMainText = foldForCompare([candidate.street ?? "", candidate.mainText].join(" "));
  const candidateText = foldForCompare(
    [candidate.street ?? "", candidate.mainText, candidate.description].join(" "),
  );
  if (!candidateText) {
    return "mismatch";
  }

  const streetMatched = containsWholePhrase(candidateText, parsed.streetPhrase);
  const candidateProvince = detectCandidateProvince(candidate);
  const provinceMismatched = Boolean(
    parsed.requestedProvince &&
      (!candidateProvince || candidateProvince !== parsed.requestedProvince),
  );

  if (streetMatched) {
    if (provinceMismatched) {
      return "street_only";
    }
    if (!parsed.houseNumber) {
      return "exact";
    }
    return candidateHasHouseNumber(candidate, parsed.houseNumber) ? "exact" : "street_only";
  }

  // Partial distinctive token fallback (e.g. "1 Công xã Paris, Quận 1" vs English "1 Paris Commune Square").
  // Requires matching house number (if present) + at least one distinctive non-stopword token (>=4 chars) in street/mainText,
  // and no province conflict — so nonsense like "99999 Đường Không Có Thật" still returns mismatch.
  if (!provinceMismatched) {
    const distinctiveTokens = parsed.streetTokens.filter(
      token => token.length >= 4 && !DISTINCTIVE_TOKEN_STOPWORDS.has(token),
    );
    if (distinctiveTokens.length > 0) {
      const matchedTokens = distinctiveTokens.filter(token =>
        containsWholePhrase(streetAndMainText, token),
      );
      const houseOk = !parsed.houseNumber || candidateHasHouseNumber(candidate, parsed.houseNumber);
      if (houseOk && matchedTokens.length > 0 && matchedTokens.length / distinctiveTokens.length >= 0.5) {
        return "partial_token";
      }
    }
  }

  return "mismatch";
}

function areaOverlapScore(
  parsed: ParsedQueryAddress,
  candidate: GeocodedCandidate,
): number {
  let score = 0;
  const candidateProvince = detectCandidateProvince(candidate);
  if (parsed.requestedProvince && candidateProvince === parsed.requestedProvince) {
    score += 10;
  }
  const areaFields = foldForCompare(
    [candidate.district ?? "", candidate.city ?? "", candidate.state ?? ""].join(" "),
  );
  for (const token of parsed.areaTokens) {
    if (containsWholePhrase(areaFields, token)) score += 2;
  }
  return score;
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
  street?: string;
  houseNumber?: string;
  district?: string;
  city?: string;
  state?: string;
} {
  if (!props) {
    return { description: "", mainText: "", secondaryText: "" };
  }
  const name = cleanText(props.name);
  const housenumber = cleanText(props.housenumber);
  const street = cleanText(props.street);
  const district = cleanText(props.district) || cleanText(props.suburb) || cleanText(props.county);
  const city = cleanText(props.city);
  const state = cleanText(props.state);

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
  return {
    description,
    mainText: mainText || description,
    secondaryText,
    ...(street ? { street } : {}),
    ...(housenumber ? { houseNumber: housenumber } : {}),
    ...(district ? { district } : {}),
    ...(city ? { city } : {}),
    ...(state ? { state } : {}),
  };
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

    const { description, mainText, secondaryText, street, houseNumber, district, city, state } =
      formatPhotonAddress(props);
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
      ...(street ? { street } : {}),
      ...(houseNumber ? { houseNumber } : {}),
      ...(district ? { district } : {}),
      ...(city ? { city } : {}),
      ...(state ? { state } : {}),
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
    const street = cleanText(item.street);
    const houseNumber = cleanText(item.houseNumber);
    const district = cleanText(item.district);
    const city = cleanText(item.city);
    const state = cleanText(item.state);
    const point = item.point;
    if (!placeId || !description || !point || !isValidGeoPoint(point)) continue;
    items.push({
      placeId,
      description,
      mainText,
      secondaryText,
      ...(street ? { street } : {}),
      ...(houseNumber ? { houseNumber } : {}),
      ...(district ? { district } : {}),
      ...(city ? { city } : {}),
      ...(state ? { state } : {}),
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

function toSuggestion(item: GeocodedCandidate): PlaceSuggestion {
  return {
    placeId: item.placeId,
    description: item.description,
    mainText: item.mainText,
    secondaryText: item.secondaryText,
  };
}

type ProxyQueryResult =
  | { kind: "ok"; data: GeocodeProxyResponse }
  | { kind: "rate_limited"; retryAfterSeconds?: number }
  | { kind: "unavailable" };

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

  const queryProxy = async (params: Record<string, string>): Promise<ProxyQueryResult> => {
    if (!fetchImpl) return { kind: "unavailable" };
    const search = new URLSearchParams(params);
    try {
      const response = await fetchImpl(`${endpoint}?${search.toString()}`, {
        method: "GET",
        headers: { Accept: "application/json" },
      });
      if (response.status === 429) {
        const retryHeader = response.headers?.get?.("retry-after");
        const parsedRetry = retryHeader ? Number(retryHeader) : NaN;
        return {
          kind: "rate_limited",
          ...(Number.isFinite(parsedRetry) && parsedRetry > 0
            ? { retryAfterSeconds: Math.ceil(parsedRetry) }
            : {}),
        };
      }
      if (!response.ok) return { kind: "unavailable" };
      const body = await response.json();
      const parsed = parseGeocodeProxyResponse(body);
      return parsed ? { kind: "ok", data: parsed } : { kind: "unavailable" };
    } catch {
      return { kind: "unavailable" };
    }
  };

  return {
    async getSuggestions(input: string): Promise<PlaceSuggestion[]> {
      const trimmed = input.normalize("NFC").trim();
      if (trimmed.length < 3) return [];
      const result = await queryProxy({ mode: "suggest", q: trimmed });
      if (result.kind !== "ok" || result.data.status !== "OK") return [];
      for (const item of result.data.items) {
        rememberCandidate(item);
      }
      return result.data.items.map(toSuggestion);
    },

    async geocodeAddress(address: string): Promise<GeocodeOutcome> {
      const trimmed = address.normalize("NFC").trim();
      if (!trimmed) return { ok: false, reason: "zero_results" };
      const result = await queryProxy({ mode: "search", q: trimmed });
      if (result.kind === "rate_limited") {
        return {
          ok: false,
          reason: "rate_limited",
          ...(result.retryAfterSeconds !== undefined
            ? { retryAfterSeconds: result.retryAfterSeconds }
            : {}),
        };
      }
      if (result.kind !== "ok") return { ok: false, reason: "unavailable" };
      if (result.data.status !== "OK" || result.data.items.length === 0) {
        return { ok: false, reason: "zero_results" };
      }

      const parsed = extractAddressParts(trimmed);
      const exactMatches: GeocodedCandidate[] = [];
      const ambiguousMatches: GeocodedCandidate[] = [];

      for (const item of result.data.items) {
        const match = matchGeocodeCandidate(trimmed, item);
        if (match === "exact") exactMatches.push(item);
        else if (match === "street_only" || match === "partial_token") ambiguousMatches.push(item);
      }

      if (exactMatches.length > 0) {
        exactMatches.sort(
          (a, b) => areaOverlapScore(parsed, b) - areaOverlapScore(parsed, a),
        );
        const best = exactMatches[0];
        rememberCandidate(best);
        return {
          ok: true,
          point: best.point,
          formattedAddress: best.description,
        };
      }

      if (ambiguousMatches.length > 0) {
        ambiguousMatches.sort(
          (a, b) => areaOverlapScore(parsed, b) - areaOverlapScore(parsed, a),
        );
        for (const item of ambiguousMatches) {
          rememberCandidate(item);
        }
        return {
          ok: false,
          reason: "ambiguous",
          suggestions: ambiguousMatches.map(toSuggestion),
        };
      }

      return { ok: false, reason: "zero_results" };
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
      const result = await queryProxy({
        mode: "reverse",
        lat: String(normalizeCoordinate(point.latitude)),
        lng: String(normalizeCoordinate(point.longitude)),
      });
      if (result.kind !== "ok" || result.data.status !== "OK" || result.data.items.length === 0) {
        return null;
      }
      return result.data.items[0].description;
    },
  };
}
