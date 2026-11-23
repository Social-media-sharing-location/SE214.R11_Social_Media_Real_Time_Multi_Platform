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
import {
  NO_RELATION,
  mapRelationshipError,
  relationshipBadgeText,
  type FriendshipRelationStatus,
  type RelationshipActionContext,
} from "@/lib/social-relationship-contract";
import type { Person } from "@/lib/types";

type Confirmation = "block" | "unfriend";

/**
 * The whole two-way friend / one-way follow / block surface for one other user.
 * `Follow` (`data-action="follow"`) is deliberately separate from Friendship:
 * following never promotes the badge to "Bạn bè" and never unlocks FRIENDS posts (AT-08).
 * Destructive actions (block, unfriend) run through an explicit confirmation dialog
 * that states what is lost — and, for a block, what is deliberately kept (AT-37).
 */
export function RelationshipActions({ person }: { person: Person }) {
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
  } = useSocial();
  const [pending, setPending] = useState("");
  const [error, setError] = useState("");
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
  const trigger = useRef<HTMLButtonElement | null>(null);

  const isBlocked = blocked.includes(person.id);
  const relation = friendshipStatuses[person.id] ?? NO_RELATION;
  const status: FriendshipRelationStatus = friends.includes(person.id) ? "FRIENDS" : relation.status;
  const isFollowing = following.includes(person.id);
  const badge = relationshipBadgeText({
    friendship: { status, friendshipId: relation.friendshipId },
    following: isFollowing,
    blockedBySelf: isBlocked,
  });

  async function run(key: string, context: RelationshipActionContext, action: () => Promise<unknown>) {
    if (pending) return;
    setPending(key);
    setError("");
    try {
      await action();
      setConfirmation(null);
      // The Backend just changed what this profile may show (AT-08), so re-read it rather than guess.
      void loadProfile(person.id).catch(() => { /* the badge already reflects the confirmed action */ });
    }
    catch (cause) { setError(mapRelationshipError(cause, context)); }
    finally { setPending(""); }
  }

  function ask(kind: Confirmation, event: React.MouseEvent<HTMLButtonElement>) {
    trigger.current = event.currentTarget;
    setError("");
    setConfirmation(kind);
  }

  const confirmUnfriend = confirmation === "unfriend";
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
            Bỏ chặn
          </Button>
        ) : (
          <>
            {status === "NONE" && (
              <Button
                type="button"
                data-action="friend-request"
                data-value={person.id}
                className="primary-btn h-auto"
                disabled={!!pending}
                onClick={() => void run("friend", "friend", () => requestFriend(person.id))}
              >
                Kết bạn
              </Button>
            )}
            {status === "PENDING_SENT" && (
              <Button
                type="button"
                data-action="cancel-request"
                data-value={person.id}
                className="secondary-btn h-auto"
                disabled={!!pending}
                onClick={() => void run("cancel", "friend", () => cancelFriendRequest(person.id))}
              >
                Hủy lời mời
              </Button>
            )}
            {status === "PENDING_RECEIVED" && (
              <>
                <Button
                  type="button"
                  data-action="accept"
                  data-value={person.id}
                  className="primary-btn h-auto"
                  disabled={!!pending}
                  onClick={() => void run("accept", "friend", () => acceptFriend(person.id))}
                >
                  Chấp nhận
                </Button>
                <Button
                  type="button"
                  data-action="decline"
                  data-value={person.id}
                  className="secondary-btn h-auto"
                  disabled={!!pending}
                  onClick={() => void run("decline", "friend", () => declineFriend(person.id))}
                >
                  Từ chối
                </Button>
              </>
            )}
            {status === "FRIENDS" && (
              <Button
                type="button"
                data-action="unfriend"
                data-value={person.id}
                className="secondary-btn h-auto"
                disabled={!!pending}
                onClick={(event) => ask("unfriend", event)}
              >
                Hủy kết bạn
              </Button>
            )}
            <Button
              type="button"
              data-action="follow"
              data-value={person.id}
              className="secondary-btn h-auto"
              aria-pressed={isFollowing}
              disabled={!!pending}
              onClick={() => void run("follow", "follow", () => toggleFollow(person.id))}
            >
              {isFollowing ? "Đang theo dõi" : "Theo dõi"}
            </Button>
            <Button asChild className="secondary-btn h-auto">
              <Link href={`/messages/${encodeURIComponent(person.id)}`}>Nhắn tin</Link>
            </Button>
            <Button
              type="button"
              data-action="block"
              data-value={person.id}
              className="danger-btn h-auto"
              disabled={!!pending}
              onClick={(event) => ask("block", event)}
            >
              Chặn
            </Button>
          </>
        )}
      </div>
      {/* A rejection while the dialog is open must land inside it: the page copy sits behind the overlay. */}
      {error && confirmation === null && <p className="relationship-error" role="alert">{error}</p>}
      {!isBlocked && (
        <Dialog open={confirmation !== null} onOpenChange={(open) => { if (!open) setConfirmation(null); }}>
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
                {confirmUnfriend ? `Hủy kết bạn với ${person.name}?` : `Chặn ${person.name}?`}
              </DialogTitle>
            </DialogHeader>
            <DialogDescription>
              {confirmUnfriend
                ? "Bài viết ở chế độ Bạn bè của người này sẽ biến mất khỏi trang cá nhân ngay khi backend xác nhận. Bạn vẫn gửi lại lời mời kết bạn được sau đó."
                : "Chặn sẽ dừng lời mời kết bạn, theo dõi, bình luận, cảm xúc và tin nhắn mới giữa hai bạn. Lịch sử trước đó vẫn được giữ lại: tin nhắn cũ vẫn đọc được, bình luận và cảm xúc đã có không bị xoá."}
            </DialogDescription>
            {error && <p className="relationship-error" role="alert">{error}</p>}
            <div className="dialog-actions">
              <Button
                type="button"
                className="secondary-btn h-auto"
                disabled={!!pending}
                onClick={() => setConfirmation(null)}
              >
                Giữ nguyên
              </Button>
              <Button
                type="button"
                className="danger-btn h-auto"
                data-action={confirmUnfriend ? "confirm-unfriend" : "confirm-block"}
                disabled={!!pending}
                onClick={() => void run(confirmUnfriend ? "unfriend" : "block", confirmUnfriend ? "friend" : "block",
                  () => confirmUnfriend ? removeFriend(person.id) : blockUser(person.id))}
              >
                {confirmUnfriend ? "Hủy kết bạn" : "Chặn người dùng"}
              </Button>
            </div>
          </DialogContent>
        </Dialog>
      )}
    </div>
  );
}
