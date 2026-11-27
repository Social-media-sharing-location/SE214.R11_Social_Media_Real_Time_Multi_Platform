// Where a notification row links to. The backend withholds actor and target of a notification
// whose content the viewer may no longer read (restricted); such a row never links to content.
export type NotificationLinkInput = {
  type: string;
  actorId?: string | null;
  targetType?: string | null;
  targetId?: string | null;
  restricted?: boolean;
};

export function notificationHref(item: NotificationLinkInput, conversationPeer?: string): string {
  if (item.restricted) return "/notifications";
  const id = item.targetId ? encodeURIComponent(item.targetId) : "";
  if (item.type === "FRIEND_REQUEST") return "/friends/requests";
  if (item.type === "MESSAGE") return conversationPeer ? `/messages/${encodeURIComponent(conversationPeer)}` : "/messages";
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
