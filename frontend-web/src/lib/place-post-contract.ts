import type { ApiError } from "./api-client.ts";
import type { PlaceDetail } from "./place-contract.ts";
import { parseProposalView, type ProposalView } from "./proposal-contract.ts";

export const POST_TYPES = ["SHARE", "REVIEW"] as const;
export type PostType = (typeof POST_TYPES)[number];

export const POST_VISIBILITIES = ["PUBLIC", "FRIENDS"] as const;
export type PostVisibility = (typeof POST_VISIBILITIES)[number];

/** Audience labels the product still shows. `PRIVATE` / "Only Me" is retired for new posts (FR-09). */
export const AUDIENCE_OPTIONS = ["Public", "Friends"] as const;
export type AudiencePreference = (typeof AUDIENCE_OPTIONS)[number];

export type ReviewAttributeOption = {
  id: string;
  label: string;
  categoryId: string;
};

/**
 * SRS v1.4 §6.1 / D-04 attribute catalog. The Backend seeds these row IDs in
 * `attribute_definitions`; keep this list in sync with that migration (BR-31).
 */
export const CATEGORY_ATTRIBUTES: Record<string, readonly ReviewAttributeOption[]> = {
  cafe: [
    { id: "drink-quality", label: "Chất lượng đồ uống", categoryId: "cafe" },
    { id: "quiet-space", label: "Không gian yên tĩnh", categoryId: "cafe" },
    { id: "study-work-friendly", label: "Phù hợp học tập/làm việc", categoryId: "cafe" },
    { id: "service-quality", label: "Chất lượng phục vụ", categoryId: "cafe" },
  ],
  "restaurant-food": [
    { id: "food-quality", label: "Chất lượng món ăn", categoryId: "restaurant-food" },
    { id: "hygiene", label: "Vệ sinh", categoryId: "restaurant-food" },
    { id: "comfortable-space", label: "Không gian thoải mái", categoryId: "restaurant-food" },
    { id: "staff-attitude", label: "Thái độ nhân viên", categoryId: "restaurant-food" },
  ],
  "fashion-store": [
    { id: "style-variety", label: "Đa dạng mẫu mã", categoryId: "fashion-store" },
    { id: "value-for-money", label: "Tương xứng giá – chất lượng", categoryId: "fashion-store" },
    { id: "fitting-room", label: "Trải nghiệm phòng thử", categoryId: "fashion-store" },
    { id: "fashion-staff-attitude", label: "Thái độ nhân viên", categoryId: "fashion-store" },
  ],
};

export type PlaceTarget =
  | { kind: "place"; place: PlaceDetail }
  | { kind: "proposal"; proposal: ProposalView };

/** A deep-review row may be unset (score `null`); it is never defaulted to 3 (BR-41). */
export type DeepReviewDraftRow = { attributeId: string; score: number | null };

export type ReviewAttributeAnswer = { attributeId: string; score: number };

export type TypedPostDraft = {
  postType: PostType;
  target: PlaceTarget | null;
  visibility: PostVisibility | string;
  content: string;
  mediaIds: string[];
  authorScore: number | null;
  attributes: readonly DeepReviewDraftRow[];
};

export type TypedPostValidationErrors = {
  target?: string;
  mediaIds?: string;
  authorScore?: string;
  contentOrMedia?: string;
  visibility?: string;
  attributes?: string;
};

export type ShareCreate = {
  postType: "SHARE";
  visibility: PostVisibility;
  placeId?: string;
  placeProposalId?: string;
  content?: string;
  mediaIds?: string[];
};

export type ReviewCreate = {
  postType: "REVIEW";
  visibility: PostVisibility;
  placeId?: string;
  placeProposalId?: string;
  content?: string;
  mediaIds?: string[];
  review: { authorScore: number; attributes?: ReviewAttributeAnswer[] };
};

export type CreateTypedPostBody = ShareCreate | ReviewCreate;

export type TypedPostPublishStatus = "PENDING_PLACE" | "PUBLISHING" | "PUBLISHED" | "DISCARDED" | "DELETED";

export type TypedPostCreatedResponse = {
  postId: string;
  postType: PostType;
  visibility: PostVisibility;
  placeId?: string;
  placeProposalId?: string;
  publishStatus: TypedPostPublishStatus;
  editCount: number;
  version: number;
};

export type VisibilityPatchBody = { visibility: "PUBLIC"; expectedVersion: number };

const ATTRIBUTE_IDS = new Set(Object.values(CATEGORY_ATTRIBUTES).flat().map(attribute => attribute.id));
const PROPOSAL_STATUSES = new Set(["PENDING", "APPROVED", "REJECTED"]);
const PUBLISH_STATUSES = new Set<TypedPostPublishStatus>([
  "PENDING_PLACE",
  "PUBLISHING",
  "PUBLISHED",
  "DISCARDED",
  "DELETED",
]);

/** Categories a place can no longer receive new posts for (FR-08 / AT-05). */
export const MAX_POST_MEDIA = 20;
const CLOSED_FOR_POSTING = new Set(["PERMANENTLY_CLOSED", "RELOCATED"]);

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isNonBlankString(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0;
}

function isStarScore(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 1 && value <= 5;
}

export function attributesForCategory(categoryId: string | null | undefined): readonly ReviewAttributeOption[] {
  if (typeof categoryId !== "string") return [];
  return CATEGORY_ATTRIBUTES[categoryId] ?? [];
}

export function targetCategoryId(target: PlaceTarget | null | undefined): string | null {
  if (!target) return null;
  const categoryId = target.kind === "place" ? target.place.primaryCategoryId : target.proposal.primaryCategoryId;
  return isNonBlankString(categoryId) ? categoryId : null;
}

export function canPostToTarget(target: PlaceTarget, postType: PostType): { allowed: true } | { allowed: false; reason: string } {
  if (target.kind === "proposal") {
    return target.proposal.status === "PENDING"
      ? { allowed: true }
      : { allowed: false, reason: "Đề xuất này đã được xử lý. Chọn đề xuất khác đang chờ duyệt." };
  }
  const status = target.place.businessStatus;
  if (CLOSED_FOR_POSTING.has(status)) {
    return { allowed: false, reason: "Địa điểm đã đóng cửa hoặc chuyển chỗ nên không nhận bài viết mới." };
  }
  if (status === "TEMPORARILY_CLOSED" && postType === "REVIEW") {
    return { allowed: false, reason: "Địa điểm đang tạm đóng cửa nên chỉ có thể chia sẻ, chưa thể đánh giá." };
  }
  return { allowed: true };
}

function validateAttributes(draft: TypedPostDraft): string | undefined {
  const categoryId = targetCategoryId(draft.target);
  const allowed = new Set(attributesForCategory(categoryId).map(attribute => attribute.id));
  const seen = new Set<string>();
  for (const row of draft.attributes) {
    if (!isPlainObject(row) || !isNonBlankString(row.attributeId)) return "Thuộc tính đánh giá không hợp lệ.";
    if (!allowed.has(row.attributeId)) return "Thuộc tính không thuộc lĩnh vực của địa điểm đã chọn.";
    if (seen.has(row.attributeId)) return "Mỗi thuộc tính chỉ được đánh giá một lần.";
    seen.add(row.attributeId);
    if (row.score !== null && !isStarScore(row.score)) return "Điểm thuộc tính phải là số sao nguyên từ 1 đến 5.";
  }
  return undefined;
}

export function validateTypedPostDraft(draft: TypedPostDraft): TypedPostValidationErrors | null {
  const errors: TypedPostValidationErrors = {};
  if (!draft.target) {
    errors.target = "Chọn một địa điểm hoặc đề xuất đang chờ duyệt để gắn vào bài viết.";
  } else {
    const verdict = canPostToTarget(draft.target, draft.postType);
    if (!verdict.allowed) errors.target = verdict.reason;
  }
  if (!POST_VISIBILITIES.includes(draft.visibility as PostVisibility)) {
    errors.visibility = "Chế độ hiển thị chỉ có thể là Công khai hoặc Bạn bè.";
  }
  if (draft.postType === "REVIEW" && !isStarScore(draft.authorScore)) {
    errors.authorScore = "Đánh giá cần số sao nguyên từ 1 đến 5.";
  }
  const hasContent = typeof draft.content === "string" && draft.content.trim().length > 0;
  const hasMedia = Array.isArray(draft.mediaIds) && draft.mediaIds.length > 0;
  if (!hasContent && !hasMedia) errors.contentOrMedia = "Nhập nội dung hoặc đính kèm ít nhất một ảnh/video.";
  if (Array.isArray(draft.mediaIds) && draft.mediaIds.length > MAX_POST_MEDIA) {
    errors.mediaIds = `Mỗi bài viết chỉ được đính kèm tối đa ${MAX_POST_MEDIA} ảnh/video.`;
  }
  if (draft.postType === "REVIEW") {
    const attributeError = validateAttributes(draft);
    if (attributeError) errors.attributes = attributeError;
  }
  return Object.keys(errors).length ? errors : null;
}

export function buildCreateTypedPostBody(draft: TypedPostDraft): CreateTypedPostBody {
  const visibility = (POST_VISIBILITIES.includes(draft.visibility as PostVisibility)
    ? draft.visibility
    : "PUBLIC") as PostVisibility;
  const shared: Omit<ShareCreate, "postType"> = { visibility };
  if (draft.target?.kind === "place") shared.placeId = draft.target.place.id;
  else if (draft.target?.kind === "proposal") shared.placeProposalId = draft.target.proposal.id;
  const content = typeof draft.content === "string" ? draft.content.trim() : "";
  if (content) shared.content = content;
  const mediaIds = Array.isArray(draft.mediaIds) ? [...new Set(draft.mediaIds.filter(isNonBlankString))] : [];
  if (mediaIds.length) shared.mediaIds = mediaIds;

  if (draft.postType === "SHARE") return { postType: "SHARE", ...shared };

  const answers: ReviewAttributeAnswer[] = [];
  const seen = new Set<string>();
  for (const row of draft.attributes) {
    if (!isPlainObject(row) || !isNonBlankString(row.attributeId)) continue;
    if (!ATTRIBUTE_IDS.has(row.attributeId) || !isStarScore(row.score) || seen.has(row.attributeId)) continue;
    seen.add(row.attributeId);
    answers.push({ attributeId: row.attributeId, score: row.score });
  }
  // REVIEW always sends an integer authorScore; unset deep-review rows are omitted (BR-41).
  const review: ReviewCreate["review"] = { authorScore: isStarScore(draft.authorScore) ? draft.authorScore : 0 };
  if (answers.length) review.attributes = answers;
  return { postType: "REVIEW", ...shared, review };
}

export function parseTypedPostCreated(value: unknown): TypedPostCreatedResponse | null {
  if (!isPlainObject(value)) return null;
  const { postId, postType, visibility, placeId, placeProposalId, publishStatus, editCount, version } = value;
  if (!isNonBlankString(postId)) return null;
  if (postType !== "SHARE" && postType !== "REVIEW") return null;
  if (visibility !== "PUBLIC" && visibility !== "FRIENDS") return null;
  if (typeof publishStatus !== "string" || !PUBLISH_STATUSES.has(publishStatus as TypedPostPublishStatus)) return null;
  if (typeof editCount !== "number" || !Number.isSafeInteger(editCount) || editCount < 0 || editCount > 2) return null;
  if (typeof version !== "number" || !Number.isSafeInteger(version) || version < 1) return null;
  const hasPlace = isNonBlankString(placeId);
  const hasProposal = isNonBlankString(placeProposalId);
  if (hasPlace === hasProposal) return null;
  if (publishStatus === "PENDING_PLACE" && !hasProposal) return null;
  if (publishStatus === "PUBLISHED" && !hasPlace) return null;
  const parsed: TypedPostCreatedResponse = {
    postId,
    postType,
    visibility,
    publishStatus: publishStatus as TypedPostPublishStatus,
    editCount,
    version,
  };
  if (hasPlace) parsed.placeId = placeId as string;
  if (hasProposal) parsed.placeProposalId = placeProposalId as string;
  return parsed;
}

export function normalizeAudiencePreference(value: unknown): AudiencePreference {
  if (value === "Friends") return "Friends";
  if (value === "Public") return "Public";
  // Legacy "Only Me" / PRIVATE drafts migrate to Friends instead of failing (FR-09).
  if (typeof value === "string" && ["Only Me", "PRIVATE", "Private", "CUSTOM", "Custom"].includes(value.trim())) return "Friends";
  return "Public";
}

export function visibilityFromAudience(audience: AudiencePreference | string | null | undefined): PostVisibility {
  return normalizeAudiencePreference(audience) === "Friends" ? "FRIENDS" : "PUBLIC";
}

/** Merge a Place chosen elsewhere (e.g. `/places/[id]` CTA) into the current composer draft. */
export function openComposerDraftForPlace<T extends TypedPostDraft>(current: T, place: PlaceDetail): T {
  const next: T = { ...current, target: { kind: "place", place } };
  const categoryChanged = targetCategoryId(current.target) !== targetCategoryId({ kind: "place", place });
  if (categoryChanged) {
    // Attribute IDs are category-scoped; stale rows would fail INVALID_ATTRIBUTE on the server.
    next.attributes = [];
    next.authorScore = null;
  }
  if (place.businessStatus === "TEMPORARILY_CLOSED" && next.postType === "REVIEW") {
    // REVIEW is blocked on a temporarily closed Place; do not strand the user on a locked tab.
    next.postType = "SHARE";
    next.authorScore = null;
    next.attributes = [];
  }
  return next;
}

export function createIdempotencyKey(): string {
  try {
    if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") return crypto.randomUUID();
  } catch { /* Fall back for environments without Web Crypto. */ }
  return `idem-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

export function canUpgradeVisibility(
  post: { own?: boolean; audience?: string; postType?: string; publishStatus?: string; version?: number },
): boolean {
  // Only typed, published posts with a valid server version may be promoted (FR-09).
  const typed = post.postType === "SHARE" || post.postType === "REVIEW";
  const hasVersion = typeof post.version === "number" && Number.isSafeInteger(post.version) && post.version >= 1;
  return Boolean(post.own) && typed && post.audience === "Friends" && post.publishStatus === "PUBLISHED" && hasVersion;
}

export function canLegacyEditPost(post: { own?: boolean; postType?: string }): boolean {
  return Boolean(post.own) && post.postType !== "SHARE" && post.postType !== "REVIEW";
}

const ERROR_MESSAGES: Record<string, string> = {
  REVIEW_COOLDOWN: "Bạn vừa đánh giá địa điểm này. Vui lòng chờ hết thời gian cooldown rồi đăng lại.",
  PLACE_CLOSED: "Địa điểm này đã đóng cửa nên không nhận bài viết mới.",
  PROPOSAL_ALREADY_DECIDED: "Đề xuất này đã được duyệt hoặc từ chối. Chọn đề xuất khác đang chờ duyệt.",
  INVALID_ATTRIBUTE: "Thuộc tính đánh giá không khớp lĩnh vực của địa điểm. Kiểm tra lại danh sách thuộc tính.",
  INVALID_REVIEW_SCORE: "Số sao đánh giá phải là số nguyên từ 1 đến 5.",
  VISIBILITY_DOWNGRADE_NOT_ALLOWED: "Không thể chuyển bài về Bạn bè. Chỉ hỗ trợ chuyển một chiều sang Công khai.",
  IDEMPOTENCY_KEY_REUSED: "Yêu cầu trước đã dùng khóa này cho dữ liệu khác. Hãy gửi lại với nội dung hiện tại.",
  VISIBILITY_NOT_SUPPORTED: "Máy chủ chưa hỗ trợ đổi chế độ hiển thị. Bài viết vẫn giữ nguyên ở chế độ Bạn bè.",
  PLACE_NOT_FOUND: "Không tìm thấy địa điểm này. Chọn địa điểm khác rồi gửi lại.",
  RESOURCE_NOT_FOUND: "Không tìm thấy dữ liệu cần thiết. Tải lại trang rồi thử lại.",
  PERMISSION_DENIED: "Bạn không có quyền thực hiện thao tác này với bài viết hoặc địa điểm đó.",
  INVALID_POST_PAYLOAD: "Dữ liệu bài viết không hợp lệ. Kiểm tra lại nội dung, địa điểm và số sao.",
  INVALID_PLACE_REFERENCE: "Địa điểm hoặc đề xuất gắn vào bài viết không hợp lệ. Chọn lại giúp mình.",
  INVALID_VISIBILITY: "Chế độ hiển thị không hợp lệ. Chỉ hỗ trợ Công khai hoặc Bạn bè.",
  CONCURRENT_MODIFICATION: "Bài viết vừa được thay đổi ở nơi khác. Tải lại để lấy bản mới nhất.",
};

export type TypedPostErrorContext = "create" | "visibility";

export function mapTypedPostError(error: unknown, context: TypedPostErrorContext = "create"): string {
  if (error instanceof Error) {
    const code = (error as ApiError).code;
    if (typeof code === "string" && ERROR_MESSAGES[code]) return ERROR_MESSAGES[code];
    const status = (error as ApiError).status;
    // An unmounted PATCH endpoint only means "unsupported" for the visibility upgrade.
    if (context === "visibility" && (status === 404 || status === 501)) return ERROR_MESSAGES.VISIBILITY_NOT_SUPPORTED;
    if (status === 404) return ERROR_MESSAGES.RESOURCE_NOT_FOUND;
    if (status === 403) return ERROR_MESSAGES.PERMISSION_DENIED;
    if (status === 409) return ERROR_MESSAGES.CONCURRENT_MODIFICATION;
    if (typeof error.message === "string" && error.message.trim()) return error.message;
  }
  return "Không gửi được yêu cầu. Vui lòng thử lại.";
}

const RECENT_PROPOSALS_LIMIT = 10;
export const recentProposalsKey = (accountId: string) => `vibesocial.recentProposals.${accountId}`;

function resolveStorage(storage?: Storage): Storage | undefined {
  if (storage) return storage;
  try {
    return typeof window === "undefined" ? undefined : window.sessionStorage;
  } catch {
    return undefined;
  }
}

export function loadRecentPendingProposals(accountId: string, storage?: Storage): ProposalView[] {
  if (!accountId) return [];
  const store = resolveStorage(storage);
  if (!store) return [];
  try {
    const raw = store.getItem(recentProposalsKey(accountId));
    const parsed: unknown = raw ? JSON.parse(raw) : null;
    if (!Array.isArray(parsed)) return [];
    const seen = new Set<string>();
    const result: ProposalView[] = [];
    for (const item of parsed) {
      const proposal = parseProposalView(item);
      if (!proposal || proposal.status !== "PENDING" || seen.has(proposal.id)) continue;
      seen.add(proposal.id);
      result.push(proposal);
    }
    return result;
  } catch {
    return [];
  }
}

export function rememberPendingProposal(accountId: string, proposal: ProposalView, storage?: Storage): void {
  // Only PENDING proposals may receive posts, so only they are worth replaying.
  if (!accountId || proposal.status !== "PENDING" || !PROPOSAL_STATUSES.has(proposal.status)) return;
  const store = resolveStorage(storage);
  if (!store) return;
  try {
    const existing = loadRecentPendingProposals(accountId, store).filter(item => item.id !== proposal.id);
    const next = [proposal, ...existing].slice(0, RECENT_PROPOSALS_LIMIT);
    store.setItem(recentProposalsKey(accountId), JSON.stringify(next));
  } catch { /* Memory draft still works when browser storage is unavailable. */ }
}
