/**
 * Pure profile contract for `user-service`.
 *
 * Two hard backend constraints drive this file:
 * 1. `UpdateProfileRequest` binds `LocalDate dob` and `Gender gender`, so Spring/Jackson answers
 *    HTTP 400 for `""`. Blank values are omitted instead of serialized.
 * 2. `MediaService.java:56-61` keeps `AVATAR`/`COVER` image-only and <= 10 MB, so the browser
 *    rejects anything else before it reaches `/api/media/upload`.
 */

export const PROFILE_GENDERS = ["MALE", "FEMALE", "OTHER"] as const;
export type ProfileGender = (typeof PROFILE_GENDERS)[number];

export const PROFILE_IMAGE_MAX_BYTES = 10 * 1024 * 1024;
export const PROFILE_IMAGE_TYPES = ["image/jpeg", "image/png", "image/gif", "image/webp"] as const;
export type ProfileImageType = (typeof PROFILE_IMAGE_TYPES)[number];

export type ProfileMediaKind = "AVATAR" | "COVER";

export type ProfileUpdateInput = {
  name: string;
  bio: string;
  location: string;
  dob?: string;
  gender?: string;
  workplace?: string;
  readReceiptsEnabled?: boolean;
};

/** Wire shape of `PUT /api/users/me`. `dob`/`gender` are absent rather than blank. */
export type ProfileUpdatePayload = {
  fullName: string;
  bio: string;
  location: string;
  dob?: string;
  gender?: ProfileGender;
  workplace?: string;
  readReceiptsEnabled?: boolean;
};

export type ProfileUpdateResult = { ok: true; payload: ProfileUpdatePayload } | { ok: false; error: string };

export type ProfileErrorContext = "save" | "avatar" | "cover" | "post-access";

const PROFILE_TEXT_LIMITS = { name: 60, bio: 240, location: 80, workplace: 120 } as const;

const MEDIA_LABEL: Record<ProfileMediaKind, string> = { AVATAR: "Ảnh đại diện", COVER: "Ảnh bìa" };

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

export const PROFILE_GENDER_LABEL: Record<ProfileGender, string> = { MALE: "Nam", FEMALE: "Nữ", OTHER: "Khác" };

export const POST_ACCESS_DENIED_MESSAGE = "Bài viết không tồn tại hoặc bạn không có quyền xem.";

export function parseProfileGender(value: unknown): ProfileGender | undefined {
  return typeof value === "string" && (PROFILE_GENDERS as readonly string[]).includes(value) ? (value as ProfileGender) : undefined;
}

/**
 * True only for a real calendar day. `2002-02-30` and `2026-99-99` fail the round-trip, so a typed
 * `LocalDate` can never be built from a date the browser merely rendered.
 */
function calendarDate(value: string): Date | null {
  const match = ISO_DATE.exec(value);
  if (!match) return null;
  const [, year, month, day] = match.map(Number) as unknown as [string, number, number, number];
  const date = new Date(Date.UTC(year, month - 1, day));
  if (date.getUTCFullYear() !== year || date.getUTCMonth() !== month - 1 || date.getUTCDate() !== day) return null;
  return date;
}

export function localTodayIso(now = new Date()): string {
  const year = String(now.getFullYear()).padStart(4, "0");
  const month = String(now.getMonth() + 1).padStart(2, "0");
  const day = String(now.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function todayUtc(): Date {
  const now = new Date();
  return new Date(Date.UTC(now.getFullYear(), now.getMonth(), now.getDate()));
}

export function buildProfileUpdatePayload(input: ProfileUpdateInput): ProfileUpdateResult {
  const fullName = input.name.trim();
  if (!fullName) return { ok: false, error: "Tên hiển thị không được để trống." };
  if (fullName.length > PROFILE_TEXT_LIMITS.name) {
    return { ok: false, error: `Tên hiển thị tối đa ${PROFILE_TEXT_LIMITS.name} ký tự.` };
  }
  const bio = input.bio.trim();
  if (bio.length > PROFILE_TEXT_LIMITS.bio) return { ok: false, error: `Giới thiệu tối đa ${PROFILE_TEXT_LIMITS.bio} ký tự.` };
  const location = input.location.trim();
  if (location.length > PROFILE_TEXT_LIMITS.location) {
    return { ok: false, error: `Vị trí tối đa ${PROFILE_TEXT_LIMITS.location} ký tự.` };
  }
  const payload: ProfileUpdatePayload = { fullName, bio, location };

  const workplace = input.workplace?.trim();
  if (workplace !== undefined) {
    if (workplace.length > PROFILE_TEXT_LIMITS.workplace) {
      return { ok: false, error: `Nơi làm việc tối đa ${PROFILE_TEXT_LIMITS.workplace} ký tự.` };
    }
    // An emptied field is a real clear, and `String workplace` accepts it on the wire.
    payload.workplace = workplace;
  }

  const dob = input.dob?.trim();
  if (dob) {
    const parsed = calendarDate(dob);
    if (!parsed) return { ok: false, error: "Ngày sinh phải theo định dạng YYYY-MM-DD và là ngày có thật." };
    if (parsed.getTime() > todayUtc().getTime()) return { ok: false, error: "Ngày sinh không được ở tương lai." };
    payload.dob = dob;
  }

  const gender = input.gender?.trim();
  if (gender) {
    const parsed = parseProfileGender(gender);
    if (!parsed) return { ok: false, error: "Giới tính không hợp lệ." };
    payload.gender = parsed;
  }

  if (typeof input.readReceiptsEnabled === "boolean") payload.readReceiptsEnabled = input.readReceiptsEnabled;
  return { ok: true, payload };
}

/** `null` means the file may be uploaded; anything else is the Vietnamese reason it may not. */
export function validateProfileImageFile(file: { type: string; size: number; name?: string }, kind: ProfileMediaKind): string | null {
  const label = MEDIA_LABEL[kind] ?? MEDIA_LABEL.AVATAR;
  if (!(PROFILE_IMAGE_TYPES as readonly string[]).includes(file.type)) {
    return `${label} chỉ nhận ảnh JPG, PNG, GIF hoặc WebP.`;
  }
  if (!(file.size > 0)) return `${label} không được để trống (tệp rỗng).`;
  if (file.size > PROFILE_IMAGE_MAX_BYTES) return `${label} phải nhỏ hơn hoặc bằng 10 MB.`;
  return null;
}

export function genderLabel(gender?: ProfileGender): string {
  return gender ? PROFILE_GENDER_LABEL[gender] || "" : "";
}

export function formatProfileDob(dob?: string): string {
  if (!dob) return "";
  const match = ISO_DATE.exec(dob.trim());
  if (!match) return "";
  const [, year, month, day] = match;
  if (!calendarDate(dob.trim())) return "";
  return `${day}/${month}/${year}`;
}

function statusOf(error: unknown): number {
  const status = (error as { status?: unknown } | null)?.status;
  return typeof status === "number" ? status : 0;
}

/** Client copy only: the raw backend message never reaches the screen. */
export function mapProfileError(error: unknown, context: ProfileErrorContext): string {
  const status = statusOf(error);
  if (context === "post-access") {
    if (status === 403 || status === 404) return POST_ACCESS_DENIED_MESSAGE;
    return "Không thể tải bài viết ngay bây giờ. Vui lòng thử lại.";
  }
  const label = context === "avatar" ? MEDIA_LABEL.AVATAR : context === "cover" ? MEDIA_LABEL.COVER : "";
  if (context === "avatar" || context === "cover") {
    if (status === 413) return `${label} phải nhỏ hơn hoặc bằng 10 MB.`;
    if (status === 415) return `${label} chỉ nhận ảnh JPG, PNG, GIF hoặc WebP.`;
    if (status === 401) return "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.";
    return `Không thể cập nhật ${label.toLowerCase()}. Vui lòng thử lại.`;
  }
  if (status === 400) return "Thông tin hồ sơ chưa hợp lệ. Vui lòng kiểm tra lại ngày sinh và giới tính.";
  if (status === 401) return "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.";
  if (status === 403) return "Bạn không có quyền cập nhật hồ sơ này.";
  return "Không thể lưu hồ sơ. Vui lòng thử lại.";
}
