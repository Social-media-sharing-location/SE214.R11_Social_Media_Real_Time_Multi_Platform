/** Pure helpers and validation rules shared by the group-chat UI and provider. */
export const GROUP_CONVERSATION_PREFIX = "group-";
export const GROUP_MIN_MEMBERS = 3;
export const GROUP_MAX_MEMBERS = 100;
export const GROUP_NAME_MAX_LENGTH = 100;

export const groupConversationKey = (conversationId: string) => `${GROUP_CONVERSATION_PREFIX}${conversationId}`;
export const isGroupConversationKey = (key: string) => key.startsWith(GROUP_CONVERSATION_PREFIX);
export const groupConversationId = (key: string) => key.slice(GROUP_CONVERSATION_PREFIX.length);

/** Group-only fields of a backend conversation, in the shape the UI state keeps. */
export function groupFields(dto: { name?: string | null; ownerId?: string | null; participantIds: string[] }) {
  return {
    type: "GROUP" as const,
    name: dto.name || undefined,
    ownerId: dto.ownerId || undefined,
    participantIds: dto.participantIds,
  };
}

/** Returns a user-facing error, or null when the draft can be sent. The creator counts as a member. */
export function validateGroupDraft(name: string, selectedFriendIds: string[], locale: "vi" | "en" = "vi"): string | null {
  const en = locale === "en";
  const trimmed = name.trim();
  if (!trimmed) return en ? "Enter a group name." : "Nhập tên nhóm.";
  if (trimmed.length > GROUP_NAME_MAX_LENGTH) return en ? "Group names are limited to 100 characters." : "Tên nhóm tối đa 100 ký tự.";
  const members = new Set(selectedFriendIds.filter(Boolean)).size + 1;
  if (members < GROUP_MIN_MEMBERS) return en ? "Choose at least 2 friends." : "Chọn ít nhất 2 người bạn để tạo nhóm (tối thiểu 3 thành viên).";
  if (members > GROUP_MAX_MEMBERS) return en ? "A group can have at most 100 members." : "Nhóm tối đa 100 thành viên.";
  return null;
}
