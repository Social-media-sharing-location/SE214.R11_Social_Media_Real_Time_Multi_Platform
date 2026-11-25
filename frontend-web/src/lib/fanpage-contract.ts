import type { Locale } from "./i18n.ts";
import type { PlaceBusinessStatus, PlaceDetail } from "./place-contract.ts";

export type PageAdminRole = "OWNER" | "ADMIN" | "EDITOR";
export type AssignableAdminRole = "ADMIN" | "EDITOR";
export type EvidenceType = "SPACE" | "MENU" | "CATALOG" | "LICENSE" | "LEASE" | "OTHER";
export type VerificationStatus = "PENDING" | "APPROVED" | "REJECTED" | "CONFLICT";
export type DecisionAction = "APPROVE" | "REJECT";

export type EvidenceItem = {
  mediaId: string;
  type: EvidenceType;
};

export type FanpageDto = {
  id: string;
  name: string;
  category: string | null;
  description: string | null;
  avatarUrl: string | null;
  coverUrl: string | null;
  ownerId: string;
  followerCount: number;
  verified: boolean;
  officialPlaceId: string | null;
  verifiedAt: string | null;
  createdAt: string | null;
};

export type FanpagePage = {
  content: FanpageDto[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
};

export type PageAdminDto = {
  id: string;
  pageId: string;
  userId: string;
  role: PageAdminRole;
  addedAt: string | null;
};

export type PageFollowerDto = {
  id: string;
  pageId: string;
  userId: string;
  createdAt: string | null;
};

export type PageFollowerPage = {
  content: PageFollowerDto[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
};

export type VerificationDto = {
  id: string;
  fanpageId: string;
  placeId: string;
  applicantId: string;
  status: VerificationStatus;
  evidenceMediaIds: string[];
  businessCategory: string | null;
  businessRegistration: string | null;
  contactPhone: string | null;
  contactEmail: string | null;
  note: string | null;
  rejectionReason: string | null;
  reviewedBy: string | null;
  reviewedAt: string | null;
  createdAt: string | null;
  updatedAt: string | null;
};

export type VerificationPage = {
  content: VerificationDto[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
};

export type FanpageMediaMetadata = {
  id: string;
  url: string;
  ownerId?: string | null;
  contentType?: string;
  purpose?: string;
  sizeBytes?: number;
  createdAt?: string;
};

export type CreateFanpageInput = {
  name: string;
  category?: string;
  description?: string;
};

export type SubmitVerificationInput = {
  placeId: string;
  businessCategory?: string;
  evidence: EvidenceItem[];
  businessRegistration?: string;
  contactPhone?: string;
  contactEmail?: string;
  note?: string;
};

export type FanpageSelfDeclaredInfo = {
  openingHours: string | null;
  photos: string[];
  menuOrCatalogUrls: string[];
  amenities: string[];
};

export type CanonicalPlaceChangeRequestView = {
  id: string;
  status: "PENDING" | "APPROVED" | "REJECTED";
  summary: string;
  createdAt: string;
};

export type FanpagePlaceInfoAdapter = {
  loadInfo: (
    page: FanpageDto,
    officialPlace: PlaceDetail | null,
  ) => Promise<{
    selfDeclared: FanpageSelfDeclaredInfo;
    pendingCanonicalRequest: CanonicalPlaceChangeRequestView | null;
    editableViaBackend: boolean;
  }>;
};

export type FanpageErrorContext =
  | "create_fanpage"
  | "follow_fanpage"
  | "unfollow_fanpage"
  | "manage_admins"
  | "submit_verification"
  | "decide_verification"
  | "create_post"
  | "upload_media"
  | "general";

export const FANPAGE_EVIDENCE_MAX_FILES = 10;
export const FANPAGE_IMAGE_MAX_BYTES = 10 * 1024 * 1024;
export const FANPAGE_IMAGE_TYPES = [
  "image/jpeg",
  "image/png",
  "image/gif",
  "image/webp",
] as const;
export const EVIDENCE_TYPES = [
  "SPACE",
  "MENU",
  "CATALOG",
  "LICENSE",
  "LEASE",
  "OTHER",
] as const;
export const ASSIGNABLE_ADMIN_ROLES = ["ADMIN", "EDITOR"] as const;

const PAGE_ADMIN_ROLES = new Set<PageAdminRole>(["OWNER", "ADMIN", "EDITOR"]);
const VERIFICATION_STATUSES = new Set<VerificationStatus>([
  "PENDING",
  "APPROVED",
  "REJECTED",
  "CONFLICT",
]);
const ALLOWED_IMAGE_TYPES = new Set<string>(FANPAGE_IMAGE_TYPES);

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function isNonBlankString(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0;
}

function isNonNegativeInt(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function optionalNullableString(value: unknown): string | null | undefined {
  if (value === undefined || value === null) return null;
  return typeof value === "string" ? value : undefined;
}

export function isSafeMediaUrl(url: unknown): url is string {
  if (!isNonBlankString(url)) return false;
  const trimmed = url.trim();
  if (trimmed.startsWith("/api/media/") || trimmed.startsWith("/media/")) {
    return !trimmed.startsWith("//");
  }
  return /^https?:\/\/\S+$/i.test(trimmed);
}

export function parseFanpage(value: unknown): FanpageDto | null {
  if (!isPlainObject(value)) return null;
  const { id, name, ownerId } = value;
  if (!isNonBlankString(id) || !isNonBlankString(name) || !isNonBlankString(ownerId)) {
    return null;
  }
  const category = optionalNullableString(value.category);
  const description = optionalNullableString(value.description);
  const avatarUrl = optionalNullableString(value.avatarUrl);
  const coverUrl = optionalNullableString(value.coverUrl);
  const officialPlaceId = optionalNullableString(value.officialPlaceId);
  const verifiedAt = optionalNullableString(value.verifiedAt);
  const createdAt = optionalNullableString(value.createdAt);
  if (
    category === undefined ||
    description === undefined ||
    avatarUrl === undefined ||
    coverUrl === undefined ||
    officialPlaceId === undefined ||
    verifiedAt === undefined ||
    createdAt === undefined
  ) {
    return null;
  }
  const followerCount =
    value.followerCount === undefined ? 0 : value.followerCount;
  if (!isNonNegativeInt(followerCount)) return null;
  const verified = value.verified === undefined ? false : value.verified;
  if (typeof verified !== "boolean") return null;

  return {
    id,
    name,
    category,
    description,
    avatarUrl,
    coverUrl,
    ownerId,
    followerCount,
    verified,
    officialPlaceId,
    verifiedAt,
    createdAt,
  };
}

function parsePageEnvelope<T>(
  value: unknown,
  itemParser: (item: unknown) => T | null,
): {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
} | null {
  if (!isPlainObject(value)) return null;
  const { content, page, size, totalElements, totalPages, last } = value;
  if (
    !Array.isArray(content) ||
    !isNonNegativeInt(page) ||
    !isNonNegativeInt(size) ||
    !isNonNegativeInt(totalElements) ||
    !isNonNegativeInt(totalPages) ||
    typeof last !== "boolean"
  ) {
    return null;
  }
  const items: T[] = [];
  for (const raw of content) {
    const parsed = itemParser(raw);
    if (!parsed) return null;
    items.push(parsed);
  }
  return { content: items, page, size, totalElements, totalPages, last };
}

export function parseFanpagePage(value: unknown): FanpagePage | null {
  return parsePageEnvelope(value, parseFanpage);
}

export function parsePageAdmin(value: unknown): PageAdminDto | null {
  if (!isPlainObject(value)) return null;
  const { id, pageId, userId, role } = value;
  if (!isNonBlankString(id) || !isNonBlankString(pageId) || !isNonBlankString(userId)) {
    return null;
  }
  if (typeof role !== "string" || !PAGE_ADMIN_ROLES.has(role as PageAdminRole)) {
    return null;
  }
  const addedAt = optionalNullableString(value.addedAt);
  if (addedAt === undefined) return null;
  return {
    id,
    pageId,
    userId,
    role: role as PageAdminRole,
    addedAt,
  };
}

export function parsePageFollower(value: unknown): PageFollowerDto | null {
  if (!isPlainObject(value)) return null;
  const { id, pageId, userId } = value;
  if (!isNonBlankString(id) || !isNonBlankString(pageId) || !isNonBlankString(userId)) {
    return null;
  }
  const createdAt = optionalNullableString(value.createdAt);
  if (createdAt === undefined) return null;
  return { id, pageId, userId, createdAt };
}

export function parsePageFollowerPage(value: unknown): PageFollowerPage | null {
  return parsePageEnvelope(value, parsePageFollower);
}

export function parseVerification(value: unknown): VerificationDto | null {
  if (!isPlainObject(value)) return null;
  const { id, fanpageId, placeId, applicantId, status, evidenceMediaIds } = value;
  if (
    !isNonBlankString(id) ||
    !isNonBlankString(fanpageId) ||
    !isNonBlankString(placeId) ||
    !isNonBlankString(applicantId)
  ) {
    return null;
  }
  if (
    typeof status !== "string" ||
    !VERIFICATION_STATUSES.has(status as VerificationStatus)
  ) {
    return null;
  }
  if (!Array.isArray(evidenceMediaIds) || !evidenceMediaIds.every(isNonBlankString)) {
    return null;
  }

  const businessCategory = optionalNullableString(value.businessCategory);
  const businessRegistration = optionalNullableString(value.businessRegistration);
  const contactPhone = optionalNullableString(value.contactPhone);
  const contactEmail = optionalNullableString(value.contactEmail);
  const note = optionalNullableString(value.note);
  const rejectionReason = optionalNullableString(value.rejectionReason);
  const reviewedBy = optionalNullableString(value.reviewedBy);
  const reviewedAt = optionalNullableString(value.reviewedAt);
  const createdAt = optionalNullableString(value.createdAt);
  const updatedAt = optionalNullableString(value.updatedAt);

  if (
    businessCategory === undefined ||
    businessRegistration === undefined ||
    contactPhone === undefined ||
    contactEmail === undefined ||
    note === undefined ||
    rejectionReason === undefined ||
    reviewedBy === undefined ||
    reviewedAt === undefined ||
    createdAt === undefined ||
    updatedAt === undefined
  ) {
    return null;
  }

  return {
    id,
    fanpageId,
    placeId,
    applicantId,
    status: status as VerificationStatus,
    evidenceMediaIds: [...evidenceMediaIds],
    businessCategory,
    businessRegistration,
    contactPhone,
    contactEmail,
    note,
    rejectionReason,
    reviewedBy,
    reviewedAt,
    createdAt,
    updatedAt,
  };
}

export function parseVerificationPage(value: unknown): VerificationPage | null {
  return parsePageEnvelope(value, parseVerification);
}

export function parseFanpageMediaMetadata(value: unknown): FanpageMediaMetadata | null {
  if (!isPlainObject(value)) return null;
  const { id, url, ownerId, contentType, purpose, sizeBytes, createdAt } = value;
  if (!isNonBlankString(id) || !isSafeMediaUrl(url)) return null;
  if (ownerId !== undefined && ownerId !== null && typeof ownerId !== "string") return null;
  if (contentType !== undefined && typeof contentType !== "string") return null;
  if (purpose !== undefined && typeof purpose !== "string") return null;
  if (sizeBytes !== undefined && !isNonNegativeInt(sizeBytes)) return null;
  if (createdAt !== undefined && typeof createdAt !== "string") return null;

  const parsed: FanpageMediaMetadata = { id, url: url.trim() };
  if (ownerId !== undefined) parsed.ownerId = ownerId;
  if (contentType !== undefined) parsed.contentType = contentType;
  if (purpose !== undefined) parsed.purpose = purpose;
  if (sizeBytes !== undefined) parsed.sizeBytes = sizeBytes;
  if (createdAt !== undefined) parsed.createdAt = createdAt;
  return parsed;
}

const FOOD_CATEGORY_RE = /(caf|food|quán|nhà hàng|ẩm thực)/i;
const FASHION_CATEGORY_RE = /(fashion|thời trang|quần áo)/i;

export function requiredEvidenceTypesForCategory(
  placeCategory?: string | null,
  businessCategory?: string | null,
): EvidenceType[] {
  const combined = [placeCategory ?? "", businessCategory ?? ""]
    .map((part) => part.trim())
    .filter(Boolean)
    .join(" ");
  if (!combined) return [];
  const required: EvidenceType[] = [];
  const pushUnique = (type: EvidenceType) => {
    if (!required.includes(type)) required.push(type);
  };
  if (FOOD_CATEGORY_RE.test(combined)) {
    pushUnique("SPACE");
    pushUnique("MENU");
  }
  if (FASHION_CATEGORY_RE.test(combined)) {
    pushUnique("SPACE");
    pushUnique("CATALOG");
  }
  return required;
}

export function isVerifiablePlaceStatus(
  status?: PlaceBusinessStatus | string | null,
): boolean {
  if (!status) return true;
  return status !== "PERMANENTLY_CLOSED" && status !== "RELOCATED";
}

export function validateCreateFanpageInput(
  input: CreateFanpageInput,
  locale: Locale = "vi",
): string | null {
  if (!input.name || input.name.trim().length === 0) {
    return locale === "en"
      ? "Fanpage name is required."
      : "Vui lòng nhập tên Fanpage.";
  }
  return null;
}

export function validateFanpageImageFile(
  file: { type: string; size: number },
  locale: Locale = "vi",
): string | null {
  if (!ALLOWED_IMAGE_TYPES.has((file.type || "").toLowerCase())) {
    return locale === "en"
      ? "Only JPEG, PNG, GIF, or WebP images are supported."
      : "Chỉ hỗ trợ ảnh định dạng JPEG, PNG, GIF hoặc WebP.";
  }
  if (!Number.isFinite(file.size) || file.size <= 0) {
    return locale === "en"
      ? "Image file cannot be empty (0 bytes)."
      : "Tệp ảnh không được rỗng (0 byte).";
  }
  if (file.size > FANPAGE_IMAGE_MAX_BYTES) {
    return locale === "en"
      ? "Image exceeds the 10 MB maximum size."
      : "Ảnh vượt quá dung lượng tối đa 10 MB.";
  }
  return null;
}

export function validateVerificationDraft(
  draft: {
    placeId: string;
    placeBusinessStatus?: PlaceBusinessStatus | string | null;
    placeCategory?: string | null;
    businessCategory?: string | null;
    evidence: EvidenceItem[];
    contactEmail?: string;
    contactPhone?: string;
  },
  locale: Locale = "vi",
): string | null {
  if (!draft.placeId || draft.placeId.trim().length === 0) {
    return locale === "en"
      ? "Please select a branch Place to verify."
      : "Vui lòng chọn địa điểm chi nhánh cần xác minh.";
  }
  if (!isVerifiablePlaceStatus(draft.placeBusinessStatus)) {
    return locale === "en"
      ? "Cannot verify a permanently closed or relocated Place."
      : "Không thể gửi xác minh cho địa điểm đã đóng cửa vĩnh viễn hoặc đã chuyển địa điểm.";
  }
  if (!Array.isArray(draft.evidence) || draft.evidence.length === 0) {
    return locale === "en"
      ? "Please attach at least 1 evidence image."
      : "Vui lòng đính kèm ít nhất 1 ảnh minh chứng.";
  }
  if (draft.evidence.length > FANPAGE_EVIDENCE_MAX_FILES) {
    return locale === "en"
      ? `You can attach at most ${FANPAGE_EVIDENCE_MAX_FILES} evidence images.`
      : `Chỉ được đính kèm tối đa ${FANPAGE_EVIDENCE_MAX_FILES} ảnh minh chứng.`;
  }
  const required = requiredEvidenceTypesForCategory(
    draft.placeCategory,
    draft.businessCategory,
  );
  const present = new Set(draft.evidence.map((item) => item.type));
  const missing = required.filter((type) => !present.has(type));
  if (missing.length > 0) {
    return locale === "en"
      ? `Missing required BR-15 evidence types: ${missing.join(", ")}.`
      : `Thiếu loại ảnh minh chứng bắt buộc theo BR-15: ${missing.join(", ")}.`;
  }
  if (draft.contactEmail && draft.contactEmail.trim().length > 0) {
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(draft.contactEmail.trim())) {
      return locale === "en"
        ? "Contact email format is invalid."
        : "Email liên hệ không đúng định dạng.";
    }
  }
  if (draft.contactPhone && draft.contactPhone.trim().length > 0) {
    if (!/^[0-9+\-\s().]{7,20}$/.test(draft.contactPhone.trim())) {
      return locale === "en"
        ? "Contact phone number format is invalid."
        : "Số điện thoại liên hệ không hợp lệ.";
    }
  }
  return null;
}

export function validateAddAdminInput(
  userId: string,
  role: string,
  locale: Locale = "vi",
): string | null {
  if (!userId || userId.trim().length === 0) {
    return locale === "en"
      ? "Please enter or select a user ID."
      : "Vui lòng nhập hoặc chọn mã người dùng.";
  }
  if (role === "OWNER" || (role !== "ADMIN" && role !== "EDITOR")) {
    return locale === "en"
      ? "Only ADMIN or EDITOR roles may be assigned. Escalating to OWNER is forbidden."
      : "Chỉ được gán vai trò ADMIN hoặc EDITOR. Không thể gán hoặc nâng lên OWNER.";
  }
  return null;
}

export function validateDecisionInput(
  action: DecisionAction,
  rejectionReason?: string,
  locale: Locale = "vi",
): string | null {
  if (action === "REJECT" && (!rejectionReason || rejectionReason.trim().length === 0)) {
    return locale === "en"
      ? "Please provide a rejection reason."
      : "Vui lòng nhập lý do từ chối.";
  }
  return null;
}

type ErrorLike = {
  status?: number;
  code?: string;
  message?: string;
};

function asErrorLike(error: unknown): ErrorLike {
  if (typeof error === "object" && error !== null) {
    return error as ErrorLike;
  }
  return { message: typeof error === "string" ? error : undefined };
}

export function isFanpagePlaceConflictError(error: unknown): boolean {
  const err = asErrorLike(error);
  if (err.status !== 409) return false;
  const code = (err.code ?? "").toUpperCase();
  const message = (err.message ?? "").toUpperCase();
  return code === "FANPAGE_PLACE_CONFLICT" || message.includes("FANPAGE_PLACE_CONFLICT");
}

export function mapFanpageError(
  error: unknown,
  context: FanpageErrorContext,
  locale: Locale = "vi",
): string {
  const err = asErrorLike(error);
  const status = err.status;
  const code = (err.code ?? "").toUpperCase();
  const rawMessage = typeof err.message === "string" ? err.message.trim() : "";

  if (isFanpagePlaceConflictError(err)) {
    return locale === "en"
      ? "Conflict (FANPAGE_PLACE_CONFLICT): This Place already has an active Official Fanpage. The request status has been updated to CONFLICT."
      : "Xung đột (FANPAGE_PLACE_CONFLICT): Địa điểm này đã có Official Fanpage đang hoạt động. Trạng thái hồ sơ đã chuyển sang CONFLICT.";
  }

  if (status === 409 && (code === "PLACE_CLOSED" || /PLACE_CLOSED/i.test(rawMessage))) {
    return locale === "en"
      ? "This Place is permanently closed or relocated and cannot be verified."
      : "Địa điểm này đã đóng cửa vĩnh viễn hoặc đã chuyển địa điểm nên không thể xác minh.";
  }

  if (status === 409) {
    if (context === "follow_fanpage") {
      return locale === "en"
        ? "You are already following this Fanpage."
        : "Bạn đã theo dõi Fanpage này rồi.";
    }
    if (context === "submit_verification") {
      return locale === "en"
        ? "A pending verification or active official verification already exists for this Fanpage and Place."
        : "Fanpage này đã có hồ sơ xác minh đang chờ duyệt hoặc đã là Official Fanpage của địa điểm này.";
    }
  }

  if (status === 403) {
    if (context === "manage_admins") {
      return locale === "en"
        ? "Only the Fanpage owner (OWNER) can manage admins, and assigning OWNER is forbidden."
        : "Chỉ chủ sở hữu (OWNER) mới được quản lý quản trị viên và không thể gán vai trò OWNER.";
    }
    if (context === "submit_verification") {
      return locale === "en"
        ? "Only the Fanpage owner (OWNER) can submit branch verification."
        : "Chỉ chủ sở hữu (OWNER) mới có quyền gửi hồ sơ xác minh chi nhánh.";
    }
    if (context === "decide_verification") {
      return locale === "en"
        ? "System ADMIN permission is required to review Fanpage verifications."
        : "Cần quyền Quản trị hệ thống (System ADMIN) để duyệt hồ sơ xác minh Fanpage.";
    }
    if (context === "create_post") {
      return locale === "en"
        ? "Only Fanpage managers (OWNER, ADMIN, EDITOR) can publish posts on this page."
        : "Chỉ quản trị viên Fanpage (OWNER, ADMIN, EDITOR) mới được đăng bài cho trang này.";
    }
  }

  if (status === 404) {
    if (context === "unfollow_fanpage") {
      return locale === "en"
        ? "You are not currently following this Fanpage."
        : "Bạn hiện chưa theo dõi Fanpage này.";
    }
    return rawMessage || (locale === "en"
      ? "Requested Fanpage resource was not found."
      : "Không tìm thấy tài nguyên Fanpage được yêu cầu.");
  }

  if (status === 400 && rawMessage) {
    return rawMessage;
  }

  if (rawMessage) {
    return rawMessage;
  }

  return locale === "en"
    ? "Action failed. Please check your input and try again."
    : "Thao tác thất bại. Vui lòng kiểm tra lại thông tin và thử lại.";
}
