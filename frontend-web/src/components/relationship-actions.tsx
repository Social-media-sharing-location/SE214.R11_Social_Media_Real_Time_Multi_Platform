"use client";
import Link from "next/link";
import { useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { useSocial } from "@/components/social-provider";
import { DEFAULT_LOCALE, resolveLocaleTools, type Locale } from "@/lib/i18n";
import {
  mapRelationshipError,
  relationshipBadgeText,
  type FriendshipRelationStatus,
  type RelationshipActionContext,
} from "@/lib/social-relationship-contract";
import type { Person } from "@/lib/types";

type Confirmation = "block" | "unfriend";

function safeLocaleOf(social: unknown): Locale {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void }).locale;
  }
  return DEFAULT_LOCALE;
}

export function RelationshipActions({ person }: { person: Person }) {
  const social = useSocial();
  const locale = safeLocaleOf(social);
  const isEn = locale === "en";
  const {
    friendshipStatuses,
    friends,
    following,
    blocked,
    requestFriend,
    cancelFriendRequest,
    acceptFriend,
    declineFriend,
    removeFriend,
    toggleFollow,
    blockUser,
    unblockUser,
    loadProfile,
  } = social;
  const [pending, setPending] = useState("");
  const [error, setError] = useState("");
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [confirmationKind, setConfirmationKind] = useState<Confirmation>("block");
  const trigger = useRef<HTMLButtonElement | null>(null);

  const isBlocked = blocked.includes(person.id);
  const relation = friendshipStatuses[person.id];
  const status: FriendshipRelationStatus = relation?.status ?? (friends.includes(person.id) ? "FRIENDS" : "NONE");
  const isFollowing = following.includes(person.id);
  const badge = relationshipBadgeText({
    friendship: { status, friendshipId: relation?.friendshipId ?? null },
    following: isFollowing,
    blockedBySelf: isBlocked,
  }, locale);

  async function run(key: string, context: RelationshipActionContext, action: () => Promise<unknown>) {
    if (pending) return;
    setPending(key);
    setError("");
    try {
      await action();
      setConfirmOpen(false);
      // The server just changed what this profile may show (AT-08), so re-read it rather than guess.
      void loadProfile(person.id).catch(() => { /* the badge already reflects the confirmed action */ });
    }
    catch (cause) { setError(mapRelationshipError(cause, context, locale)); }
    finally { setPending(""); }
  }

  function ask(kind: Confirmation, event: React.MouseEvent<HTMLButtonElement>) {
    trigger.current = event.currentTarget;
    setError("");
    setConfirmationKind(kind);
    setConfirmOpen(true);
  }

  const confirmUnfriend = confirmationKind === "unfriend";
  return (
    <div className="relationship-actions" data-relationship={badge.tone}>
      <span className="relationship-badge" data-tone={badge.tone}>
        {badge.label}
      </span>
      <p className="relationship-detail">{badge.detail}</p>
      <div className="relationship-buttons">
        {isBlocked ? (
          <Button
            type="button"
            data-action="unblock"
            data-value={person.id}
            className="primary-btn h-auto"
            disabled={!!pending}
            onClick={() => void run("unblock", "block", () => unblockUser(person.id))}
          >
            {isEn ? "Unblock" : "Bỏ chặn"}
          </Button>
        ) : (
          <>
            {status === "NONE" && (
              <Button
                type="button"
                data-action="friend-request"
                data-value={person.id}
                className="primary-btn h-auto rounded-full"
                disabled={!!pending}
                onClick={() => void run("friend", "friend", () => requestFriend(person.id))}
              >
                {isEn ? "Add friend" : "Kết bạn"}
              </Button>
            )}
            {status === "PENDING_SENT" && (
              <Button
                type="button"
                data-action="cancel-request"
                data-value={person.id}
                className="secondary-btn h-auto rounded-full"
                disabled={!!pending}
                onClick={() => void run("cancel", "friend", () => cancelFriendRequest(person.id))}
              >
                {isEn ? "Cancel request" : "Hủy lời mời"}
              </Button>
            )}
            {status === "PENDING_RECEIVED" && (
              <>
                <Button
                  type="button"
                  data-action="accept"
                  data-value={person.id}
                  className="primary-btn h-auto rounded-full"
                  disabled={!!pending}
                  onClick={() => void run("accept", "friend", () => acceptFriend(person.id))}
                >
                  {isEn ? "Accept" : "Chấp nhận"}
                </Button>
                <Button
                  type="button"
                  data-action="decline"
                  data-value={person.id}
                  className="secondary-btn h-auto rounded-full"
                  disabled={!!pending}
                  onClick={() => void run("decline", "friend", () => declineFriend(person.id))}
                >
                  {isEn ? "Decline" : "Từ chối"}
                </Button>
              </>
            )}
            {status === "FRIENDS" && (
              <Button
                type="button"
                data-action="unfriend"
                data-value={person.id}
                className="secondary-btn h-auto rounded-full"
                disabled={!!pending}
                onClick={(event) => ask("unfriend", event)}
              >
                {isEn ? "Unfriend" : "Hủy kết bạn"}
              </Button>
            )}
            <Button
              type="button"
              data-action="follow"
              data-value={person.id}
              className="secondary-btn h-auto rounded-full"
              aria-pressed={isFollowing}
              disabled={!!pending}
              onClick={() => void run("follow", "follow", () => toggleFollow(person.id))}
            >
              {isFollowing ? (isEn ? "Following" : "Đang theo dõi") : (isEn ? "Follow" : "Theo dõi")}
            </Button>
            <Button asChild className="secondary-btn h-auto rounded-full">
              <Link href={`/messages/${encodeURIComponent(person.id)}`}>{isEn ? "Message" : "Nhắn tin"}</Link>
            </Button>
            <Button
              type="button"
              data-action="block"
              data-value={person.id}
              className="danger-btn h-auto rounded-full"
              disabled={!!pending}
              onClick={(event) => ask("block", event)}
            >
              {isEn ? "Block" : "Chặn"}
            </Button>
          </>
        )}
      </div>
      {/* A rejection while the dialog is open must land inside it: the page copy sits behind the overlay. */}
      {error && !confirmOpen && <p className="relationship-error" role="alert">{error}</p>}
      {!isBlocked && (
        <Dialog open={confirmOpen} onOpenChange={(open) => { if (!open) setConfirmOpen(false); }}>
          <DialogContent
            className="platform-dialog"
            onCloseAutoFocus={(event) => {
              if (trigger.current?.isConnected) {
                event.preventDefault();
                trigger.current.focus();
              }
            }}
          >
            <DialogHeader className="dialog-heading">
              <DialogTitle>
                {confirmUnfriend
                  ? (isEn ? `Unfriend ${person.name}?` : `Hủy kết bạn với ${person.name}?`)
                  : (isEn ? `Block ${person.name}?` : `Chặn ${person.name}?`)}
              </DialogTitle>
            </DialogHeader>
            <DialogDescription>
              {confirmUnfriend
                ? (isEn
                    ? "Friends-only posts from this person will no longer appear on their profile once confirmed. You can still send a friend request again later."
                    : "Bài viết ở chế độ Bạn bè của người này sẽ không còn hiển thị trên trang cá nhân sau khi xác nhận. Bạn vẫn gửi lại lời mời kết bạn được sau đó.")
                : (isEn
                    ? "Blocking stops new friend requests, follows, comments, reactions, and messages between you two. Earlier history is preserved: previous messages remain readable and existing comments/reactions are not deleted."
                    : "Chặn sẽ dừng lời mời kết bạn, theo dõi, bình luận, cảm xúc và tin nhắn mới giữa hai bạn. Lịch sử trước đó vẫn được giữ lại: tin nhắn cũ vẫn đọc được, bình luận và cảm xúc đã có không bị xoá.")}
            </DialogDescription>
            {error && confirmOpen && <p className="relationship-error" role="alert">{error}</p>}
            <div className="dialog-actions">
              <Button
                type="button"
                className="secondary-btn h-auto"
                disabled={!!pending}
                onClick={() => setConfirmOpen(false)}
              >
                {isEn ? "Cancel" : "Giữ nguyên"}
              </Button>
              <Button
                type="button"
                className="danger-btn h-auto"
                data-action={confirmUnfriend ? "confirm-unfriend" : "confirm-block"}
                disabled={!!pending}
                onClick={() => void run(confirmUnfriend ? "unfriend" : "block", confirmUnfriend ? "friend" : "block",
                  () => confirmUnfriend ? removeFriend(person.id) : blockUser(person.id))}
              >
                {confirmUnfriend ? (isEn ? "Unfriend" : "Hủy kết bạn") : (isEn ? "Block user" : "Chặn người dùng")}
              </Button>
            </div>
          </DialogContent>
        </Dialog>
      )}
    </div>
  );
}
