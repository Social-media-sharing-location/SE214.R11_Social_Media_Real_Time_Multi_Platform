import { parseFanpageConversationId } from "./chat-request-contract.ts";

// Where a notification row links to. The backend withholds actor and target of a notification
// whose content the viewer may no longer read (restricted); such a row never links to content.
export type NotificationLinkInput = {
  type: string;
  actorId?: string | null;
  targetType?: string | null;
  targetId?: string | null;
  restricted?: boolean;
};

function fanpageConversationHref(
  targetId: string | null | undefined,
  selfId?: string,
): string | null {
  const target = parseFanpageConversationId(targetId);
  if (!target || !targetId) return null;
  const base = `/messages/${encodeURIComponent(targetId)}`;
  return selfId && target.recipientId !== selfId
    ? `${base}?fanpage=${encodeURIComponent(target.fanpageId)}`
    : base;
}

export function notificationHref(
  item: NotificationLinkInput,
  conversationPeer?: string,
  selfId?: string,
): string {
  if (item.restricted) return "/notifications";
  const id = item.targetId ? encodeURIComponent(item.targetId) : "";
  if (item.type === "FRIEND_REQUEST") return "/friends/requests";
  if (item.type === "CHAT_REQUEST") return "/messages?tab=requests";
  if (item.type === "CHAT_REQUEST_ACCEPTED") {
    const fanpageHref = fanpageConversationHref(item.targetId, selfId);
    if (fanpageHref) return fanpageHref;
    const peer = conversationPeer || item.actorId;
    return peer ? `/messages/${encodeURIComponent(peer)}` : "/messages";
  }
  if (item.type === "MESSAGE") {
    const fanpageHref = fanpageConversationHref(item.targetId, selfId);
    if (fanpageHref) return fanpageHref;
    return conversationPeer ? `/messages/${encodeURIComponent(conversationPeer)}` : "/messages";
  }
  if (item.targetType === "POST") return id ? `/post/${id}` : "/notifications";
  if (item.targetType === "PLACE") return id ? `/places/${id}` : "/notifications";
  if (item.targetType === "PROPOSAL") {
    return process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW === "1" ? "/proposals" : "/notifications";
  }
  if (item.targetType === "USER") {
    const user = item.actorId || item.targetId;
    return user ? `/profile/${encodeURIComponent(user)}` : "/notifications";
  }
  return "/notifications";
}
