import { api, ApiError, type RequestOptions } from "./api-client.ts";
import type { PageDto, PostDto, ProfileDto } from "./backend.ts";
import {
  isSafeMediaUrl,
  parseFanpage,
  parseFanpageMediaMetadata,
  parseFanpagePage,
  parsePageAdmin,
  parsePageFollower,
  parsePageFollowerPage,
  parseVerification,
  parseVerificationPage,
  type AssignableAdminRole,
  type CreateFanpageInput,
  type DecisionAction,
  type FanpageDto,
  type FanpageMediaMetadata,
  type FanpagePage,
  type FanpagePlaceInfoAdapter,
  type PageAdminDto,
  type PageFollowerDto,
  type PageFollowerPage,
  type SubmitVerificationInput,
  type VerificationDto,
  type VerificationPage,
  type VerificationStatus,
} from "./fanpage-contract.ts";
import {
  parsePlaceDetail,
  parsePlacePage,
  type PlaceDetail,
  type PlacePage,
} from "./place-contract.ts";

export type FanpageRequestClient = {
  request<T>(path: string, options?: RequestOptions): Promise<T>;
};

function requireParsed<T>(parsed: T | null, label: string): T {
  if (parsed === null) {
    throw new ApiError(`Invalid ${label} response from server.`, 502);
  }
  return parsed;
}

function buildQuery(params: Record<string, string | number | undefined>): string {
  const qs = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && String(value).length > 0) {
      qs.set(key, String(value));
    }
  }
  const encoded = qs.toString();
  return encoded ? `?${encoded}` : "";
}

function parseUploadResult(value: unknown): { id: string; url: string } | null {
  if (typeof value !== "object" || value === null || Array.isArray(value)) return null;
  const record = value as Record<string, unknown>;
  if (typeof record.id !== "string" || !record.id.trim()) return null;
  if (!isSafeMediaUrl(record.url)) return null;
  return { id: record.id.trim(), url: record.url.trim() };
}

export const defaultFanpagePlaceInfoAdapter: FanpagePlaceInfoAdapter = {
  async loadInfo() {
    return {
      selfDeclared: {
        openingHours: null,
        photos: [],
        menuOrCatalogUrls: [],
        amenities: [],
      },
      pendingCanonicalRequest: null,
      editableViaBackend: false,
    };
  },
};

export function createFanpageApi(client: FanpageRequestClient) {
  async function createFanpage(input: CreateFanpageInput): Promise<FanpageDto> {
    const body: Record<string, string> = { name: input.name.trim() };
    if (input.category?.trim()) body.category = input.category.trim();
    if (input.description?.trim()) body.description = input.description.trim();
    const raw = await client.request<unknown>("/api/pages", {
      method: "POST",
      body,
    });
    return requireParsed(parseFanpage(raw), "Fanpage");
  }

  async function listFanpages(
    params: { name?: string; page?: number; size?: number } = {},
  ): Promise<FanpagePage> {
    const query = buildQuery({
      name: params.name?.trim() || undefined,
      page: params.page ?? 0,
      size: params.size ?? 20,
    });
    const raw = await client.request<unknown>(`/api/pages${query}`);
    return requireParsed(parseFanpagePage(raw), "FanpagePage");
  }

  async function getFanpage(id: string): Promise<FanpageDto> {
    const raw = await client.request<unknown>(`/api/pages/${encodeURIComponent(id)}`);
    return requireParsed(parseFanpage(raw), "Fanpage");
  }

  async function listMyManagedFanpages(page = 0, size = 20): Promise<FanpagePage> {
    const raw = await client.request<unknown>(
      `/api/pages/me/managed${buildQuery({ page, size })}`,
    );
    return requireParsed(parseFanpagePage(raw), "FanpagePage");
  }

  async function listMyFollowedFanpages(page = 0, size = 20): Promise<FanpagePage> {
    const raw = await client.request<unknown>(
      `/api/pages/me/followed${buildQuery({ page, size })}`,
    );
    return requireParsed(parseFanpagePage(raw), "FanpagePage");
  }

  async function scanFanpageList(
    fetcher: (page: number, size: number) => Promise<FanpagePage>,
    pageId: string,
  ): Promise<boolean> {
    const pageSize = 50;
    const maxPages = 20;
    for (let page = 0; page < maxPages; page++) {
      const result = await fetcher(page, pageSize);
      if (result.content.some((item) => item.id === pageId)) return true;
      if (
        result.last ||
        result.content.length === 0 ||
        page + 1 >= result.totalPages
      ) {
        return false;
      }
    }
    return false;
  }

  async function isFollowingFanpage(pageId: string): Promise<boolean> {
    return scanFanpageList(listMyFollowedFanpages, pageId);
  }

  async function isManagedFanpage(pageId: string): Promise<boolean> {
    return scanFanpageList(listMyManagedFanpages, pageId);
  }

  async function followFanpage(id: string): Promise<PageFollowerDto> {
    const raw = await client.request<unknown>(
      `/api/pages/${encodeURIComponent(id)}/follow`,
      { method: "POST" },
    );
    return requireParsed(parsePageFollower(raw), "PageFollower");
  }

  async function unfollowFanpage(id: string): Promise<void> {
    await client.request<null>(`/api/pages/${encodeURIComponent(id)}/follow`, {
      method: "DELETE",
    });
  }

  async function listFanpageFollowers(
    id: string,
    page = 0,
    size = 20,
  ): Promise<PageFollowerPage> {
    const raw = await client.request<unknown>(
      `/api/pages/${encodeURIComponent(id)}/followers${buildQuery({ page, size })}`,
    );
    return requireParsed(parsePageFollowerPage(raw), "PageFollowerPage");
  }

  async function addOrUpdateFanpageAdmin(
    pageId: string,
    input: { userId: string; role: AssignableAdminRole },
  ): Promise<PageAdminDto> {
    const raw = await client.request<unknown>(
      `/api/pages/${encodeURIComponent(pageId)}/admins`,
      {
        method: "POST",
        body: { userId: input.userId.trim(), role: input.role },
      },
    );
    return requireParsed(parsePageAdmin(raw), "PageAdmin");
  }

  async function removeFanpageAdmin(pageId: string, userId: string): Promise<void> {
    await client.request<null>(
      `/api/pages/${encodeURIComponent(pageId)}/admins/${encodeURIComponent(userId)}`,
      { method: "DELETE" },
    );
  }

  async function uploadFanpageMedia(
    file: File,
    purpose: "PAGE" | "POST" = "PAGE",
  ): Promise<{ id: string; url: string }> {
    const formData = new FormData();
    formData.append("file", file);
    formData.append("purpose", purpose);
    const raw = await client.request<unknown>("/api/media/upload", {
      method: "POST",
      body: formData,
    });
    return requireParsed(parseUploadResult(raw), "MediaUpload");
  }

  async function getMediaMetadata(mediaId: string): Promise<FanpageMediaMetadata> {
    const raw = await client.request<unknown>(
      `/api/media/${encodeURIComponent(mediaId)}`,
    );
    return requireParsed(parseFanpageMediaMetadata(raw), "FanpageMediaMetadata");
  }

  async function submitPageVerification(
    pageId: string,
    input: SubmitVerificationInput,
  ): Promise<VerificationDto> {
    const body: Record<string, unknown> = {
      fanpageId: pageId,
      placeId: input.placeId.trim(),
      evidence: input.evidence.map((item) => ({
        mediaId: item.mediaId,
        type: item.type,
      })),
    };
    if (input.businessCategory?.trim()) {
      body.businessCategory = input.businessCategory.trim();
    }
    if (input.businessRegistration?.trim()) {
      body.businessRegistration = input.businessRegistration.trim();
    }
    if (input.contactPhone?.trim()) {
      body.contactPhone = input.contactPhone.trim();
    }
    if (input.contactEmail?.trim()) {
      body.contactEmail = input.contactEmail.trim();
    }
    if (input.note?.trim()) {
      body.note = input.note.trim();
    }
    const raw = await client.request<unknown>(
      `/api/pages/${encodeURIComponent(pageId)}/verifications`,
      { method: "POST", body },
    );
    return requireParsed(parseVerification(raw), "Verification");
  }

  async function listMyVerifications(page = 0, size = 20): Promise<VerificationPage> {
    const raw = await client.request<unknown>(
      `/api/fanpage-verifications/me${buildQuery({ page, size })}`,
    );
    return requireParsed(parseVerificationPage(raw), "VerificationPage");
  }

  async function getVerification(id: string): Promise<VerificationDto> {
    const raw = await client.request<unknown>(
      `/api/fanpage-verifications/${encodeURIComponent(id)}`,
    );
    return requireParsed(parseVerification(raw), "Verification");
  }

  async function listAdminVerifications(
    params: { status?: VerificationStatus; page?: number; size?: number } = {},
  ): Promise<VerificationPage> {
    const query = buildQuery({
      status: params.status,
      page: params.page ?? 0,
      size: params.size ?? 20,
    });
    const raw = await client.request<unknown>(`/api/fanpage-verifications${query}`);
    return requireParsed(parseVerificationPage(raw), "VerificationPage");
  }

  async function decideVerification(
    id: string,
    input: { action: DecisionAction; rejectionReason?: string },
  ): Promise<VerificationDto> {
    const body: Record<string, string> = { action: input.action };
    if (input.rejectionReason?.trim()) {
      body.rejectionReason = input.rejectionReason.trim();
    }
    const raw = await client.request<unknown>(
      `/api/fanpage-verifications/${encodeURIComponent(id)}/decision`,
      { method: "POST", body },
    );
    return requireParsed(parseVerification(raw), "Verification");
  }

  async function searchPlaces(q = "", page = 0, size = 20): Promise<PlacePage> {
    const query = buildQuery({
      q: q.trim() || undefined,
      page,
      size,
    });
    const raw = await client.request<unknown>(`/api/places${query}`);
    return requireParsed(parsePlacePage(raw), "PlacePage");
  }

  async function getOfficialPlace(placeId: string): Promise<PlaceDetail> {
    const raw = await client.request<unknown>(
      `/api/places/${encodeURIComponent(placeId)}`,
    );
    return requireParsed(parsePlaceDetail(raw), "PlaceDetail");
  }

  async function listPagePosts(
    pageId: string,
    page = 0,
    size = 20,
  ): Promise<PageDto<PostDto>> {
    return client.request<PageDto<PostDto>>(
      `/api/posts/page/${encodeURIComponent(pageId)}${buildQuery({ page, size })}`,
    );
  }

  async function createPagePost(input: {
    pageId: string;
    content: string;
    mediaUrls?: string[];
    privacy?: "PUBLIC" | "FRIENDS";
  }): Promise<PostDto> {
    // Strictly legacy PostController fields only (omitting PlaceLinkedPostPayload typed fields).
    const body: {
      content: string;
      privacy: "PUBLIC" | "FRIENDS";
      pageId: string;
      mediaUrls?: string[];
    } = {
      content: input.content.trim(),
      privacy: input.privacy ?? "PUBLIC",
      pageId: input.pageId,
    };
    const cleanedMedia = (input.mediaUrls ?? []).filter((url) => isSafeMediaUrl(url));
    if (cleanedMedia.length > 0) {
      body.mediaUrls = cleanedMedia;
    }
    return client.request<PostDto>("/api/posts", {
      method: "POST",
      body,
    });
  }

  async function searchUsers(
    q: string,
    page = 0,
    size = 20,
  ): Promise<PageDto<ProfileDto>> {
    const query = buildQuery({
      q: q.trim() || undefined,
      page,
      size,
    });
    return client.request<PageDto<ProfileDto>>(`/api/users/search${query}`);
  }

  return {
    createFanpage,
    listFanpages,
    getFanpage,
    listMyManagedFanpages,
    listMyFollowedFanpages,
    isFollowingFanpage,
    isManagedFanpage,
    followFanpage,
    unfollowFanpage,
    listFanpageFollowers,
    addOrUpdateFanpageAdmin,
    removeFanpageAdmin,
    uploadFanpageMedia,
    getMediaMetadata,
    submitPageVerification,
    listMyVerifications,
    getVerification,
    listAdminVerifications,
    decideVerification,
    searchPlaces,
    getOfficialPlace,
    listPagePosts,
    createPagePost,
    searchUsers,
  };
}

const defaultApi = createFanpageApi(api);

export const {
  createFanpage,
  listFanpages,
  getFanpage,
  listMyManagedFanpages,
  listMyFollowedFanpages,
  isFollowingFanpage,
  isManagedFanpage,
  followFanpage,
  unfollowFanpage,
  listFanpageFollowers,
  addOrUpdateFanpageAdmin,
  removeFanpageAdmin,
  uploadFanpageMedia,
  getMediaMetadata,
  submitPageVerification,
  listMyVerifications,
  getVerification,
  listAdminVerifications,
  decideVerification,
  searchPlaces,
  getOfficialPlace,
  listPagePosts,
  createPagePost,
  searchUsers,
} = defaultApi;
