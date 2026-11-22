export const PROPOSAL_CATEGORIES = [
  { id: "cafe", label: "Café" },
  { id: "restaurant-food", label: "Restaurant/Food" },
  { id: "fashion-store", label: "Fashion Store" },
] as const;

export type ProposalCategoryId = (typeof PROPOSAL_CATEGORIES)[number]["id"];
export type ProposalStatus = "PENDING" | "APPROVED" | "REJECTED";

export type ProposalView = {
  id: string;
  status: ProposalStatus;
  name: string;
  primaryCategoryId: string;
  secondaryCategoryIds?: string[];
  imageIds: string[];
  address?: string;
  latitude?: number;
  longitude?: number;
  createdAt: string;
  placeId?: string;
  rejectionReason?: string;
};

export type CreateProposalBody = {
  name: string;
  primaryCategoryId: string;
  imageIds: string[];
  secondaryCategoryIds?: string[];
  address?: string;
  latitude?: number;
  longitude?: number;
};

export type ApproveProposalBody = {
  decision: "APPROVE";
  location: {
    address: string;
    latitude: number;
    longitude: number;
  };
};

export type ProposalMediaMetadata = {
  id: string;
  url: string;
  contentType?: string;
};

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isNonBlankString(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0;
}

function isUniqueNonBlankStrings(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(isNonBlankString) && new Set(value).size === value.length;
}

export function isValidCoordinatePair(latitude: unknown, longitude: unknown): boolean {
  return (
    typeof latitude === "number" &&
    typeof longitude === "number" &&
    Number.isFinite(latitude) &&
    Number.isFinite(longitude) &&
    Math.abs(latitude) <= 90 &&
    Math.abs(longitude) <= 180
  );
}

export function parseProposalView(value: unknown): ProposalView | null {
  if (!isPlainObject(value)) return null;
  const {
    id,
    status,
    name,
    primaryCategoryId,
    secondaryCategoryIds,
    imageIds,
    address,
    latitude,
    longitude,
    createdAt,
    placeId,
    rejectionReason,
  } = value;

  if (!isNonBlankString(id) || !isNonBlankString(name) || !isNonBlankString(primaryCategoryId) || !isNonBlankString(createdAt)) {
    return null;
  }
  if (status !== "PENDING" && status !== "APPROVED" && status !== "REJECTED") {
    return null;
  }
  if (!isUniqueNonBlankStrings(imageIds) || imageIds.length < 1 || imageIds.length > 20) {
    return null;
  }
  if (secondaryCategoryIds !== undefined) {
    if (!isUniqueNonBlankStrings(secondaryCategoryIds) || secondaryCategoryIds.includes(primaryCategoryId)) {
      return null;
    }
  }
  if (address !== undefined && !isNonBlankString(address)) {
    return null;
  }

  const hasLat = latitude !== undefined;
  const hasLon = longitude !== undefined;
  if (hasLat !== hasLon) return null;
  if (hasLat && !isValidCoordinatePair(latitude, longitude)) return null;
  if (address === undefined && !hasLat) return null;

  if (status === "PENDING") {
    if (placeId !== undefined) return null;
  } else if (status === "APPROVED") {
    if (!isNonBlankString(placeId) || address === undefined || !hasLat) return null;
  } else {
    if (placeId !== undefined) return null;
    if (rejectionReason !== undefined && typeof rejectionReason !== "string") return null;
  }

  if (rejectionReason !== undefined && typeof rejectionReason !== "string") {
    return null;
  }

  const parsed: ProposalView = {
    id,
    status,
    name,
    primaryCategoryId,
    imageIds: [...imageIds],
    createdAt,
  };
  if (secondaryCategoryIds !== undefined) parsed.secondaryCategoryIds = [...secondaryCategoryIds];
  if (address !== undefined) parsed.address = address;
  if (hasLat) {
    parsed.latitude = latitude as number;
    parsed.longitude = longitude as number;
  }
  if (placeId !== undefined) parsed.placeId = placeId as string;
  if (rejectionReason !== undefined) parsed.rejectionReason = rejectionReason;
  return parsed;
}

function sameStringSet(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false;
  const sortedA = [...a].sort();
  const sortedB = [...b].sort();
  return sortedA.every((value, index) => value === sortedB[index]);
}

export function matchesCreatedProposal(proposal: ProposalView, body: CreateProposalBody): boolean {
  if (proposal.status !== "PENDING" || proposal.placeId !== undefined) return false;
  if (proposal.name !== body.name.trim() || proposal.primaryCategoryId !== body.primaryCategoryId) return false;
  if (!sameStringSet(proposal.imageIds, body.imageIds)) {
    return false;
  }
  if (body.secondaryCategoryIds !== undefined) {
    if (!proposal.secondaryCategoryIds || !sameStringSet(proposal.secondaryCategoryIds, body.secondaryCategoryIds)) {
      return false;
    }
  } else if (proposal.secondaryCategoryIds !== undefined && proposal.secondaryCategoryIds.length > 0) {
    return false;
  }
  const expectedAddress = body.address !== undefined ? body.address.trim() : undefined;
  if (proposal.address !== expectedAddress) return false;

  const bodyHasCoords = body.latitude !== undefined || body.longitude !== undefined;
  const proposalHasCoords = proposal.latitude !== undefined || proposal.longitude !== undefined;
  if (bodyHasCoords !== proposalHasCoords) return false;
  if (bodyHasCoords) {
    if (!isValidCoordinatePair(body.latitude, body.longitude) || !isValidCoordinatePair(proposal.latitude, proposal.longitude)) {
      return false;
    }
    if (proposal.latitude !== body.latitude || proposal.longitude !== body.longitude) return false;
  }
  return true;
}

export function parseMediaMetadata(value: unknown, expectedId: string): ProposalMediaMetadata | null {
  if (!isPlainObject(value)) return null;
  const { id, url, contentType } = value;
  if (!isNonBlankString(id) || id !== expectedId || !isNonBlankString(url)) return null;
  if (!url.startsWith("/api/media/") && !/^https?:\/\//.test(url)) return null;
  if (contentType !== undefined && typeof contentType !== "string") return null;
  return contentType !== undefined ? { id, url, contentType } : { id, url };
}

export function parseUploadResponse(value: unknown): { id: string; url: string } | null {
  if (!isPlainObject(value)) return null;
  const { id, url } = value;
  if (!isNonBlankString(id) || !isNonBlankString(url)) return null;
  return { id, url };
}
