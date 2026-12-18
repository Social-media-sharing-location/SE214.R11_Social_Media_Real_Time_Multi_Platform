"use client";
import Link from "next/link";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { AnimatePresence, motion } from "motion/react";
import { Bookmark, Heart, ImagePlus, Lock, MapPin, MessageCircle, MoreHorizontal, Send, Share2, Star, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import {
  Popover,
  PopoverContent,
  PopoverTrigger,
} from "@/components/ui/popover";
import {
  DropdownMenu,
  DropdownMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
} from "@/components/ui/dropdown-menu";
import { useSocial } from "./social-provider";
import type { Post, PostComment, Attachment } from "@/lib/types";
import type { ApiError } from "@/lib/api-client";
import { assetUrl } from "@/lib/adapters";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import { SecureImage, SecureVideo } from "./secure-media";
import { ReviewCommunityRating } from "./review-community-rating";
import { FanpageRepliesList } from "./fanpage-review-replies";
import { DeepReviewSection } from "./deep-review-section";
import { isPlaceInteractionClosed, type ReviewRatingSummary } from "@/lib/place-contract";
import {
  MAX_POST_MEDIA,
  MAX_TYPED_POST_EDITS,
  buildReviewPatchBody,
  buildSharePatchBody,
  canLegacyEditPost,
  canUpgradeVisibility,
  createIdempotencyKey,
  extractMediaIdFromUrl,
  getTypedEditEligibility,
  mapTypedPostError,
  type DeepReviewDraftRow,
  type ReviewAttributeAnswer,
} from "@/lib/place-post-contract";
import { mapRelationshipError, type RelationshipActionContext } from "@/lib/social-relationship-contract";
import { canSavePost, mapSavedError } from "@/lib/saved-contract";

type EditableMediaItem = {
  id: string;
  url: string;
  name: string;
  type: "image" | "video" | "document";
  mediaId: string | null;
  file?: File;
};

const reactions = [
  ["like", "👍", "Like"],
  ["love", "❤️", "Love"],
  ["haha", "😂", "Haha"],
  ["sad", "😢", "Sad"],
  ["wow", "😮", "Wow"],
  ["angry", "😡", "Angry"],
];

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    const tools = resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void });
    return { locale: tools.locale, t: tools.t };
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) => (typeof translate === "function" ? translate(DEFAULT_LOCALE, key, params) : String(key)),
  };
}

const AVATAR_TONES = ["#4F4685", "#383D5B", "#274B6E", "#646982"] as const;

function initialsOf(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function monogramDataUrl(name: string): string {
  const safeName = name.trim() || "?";
  const initials = initialsOf(safeName).replace(/[<>&"']/g, "") || "?";
  let hash = 0;
  for (let i = 0; i < safeName.length; i++) {
    hash = (hash * 31 + safeName.charCodeAt(i)) >>> 0;
  }
  const bg = AVATAR_TONES[hash % AVATAR_TONES.length];
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 80 80"><rect width="80" height="80" rx="40" fill="${bg}"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#ffffff" font-family="system-ui,-apple-system,sans-serif" font-size="30" font-weight="700">${initials}</text></svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}

function isBlankPlaceholderAvatar(raw?: string | null): boolean {
  const value = raw?.trim() ?? "";
  return (
    !value ||
    value.includes("share_avatar_circle.png") ||
    value.startsWith("http://fixture/") ||
    /\/media\/avatar\.png(?:$|[?#])/i.test(value)
  );
}

function resolveAvatarSrc(rawAvatar: string | undefined | null, displayName: string): string {
  if (isBlankPlaceholderAvatar(rawAvatar)) return monogramDataUrl(displayName);
  const resolved = typeof assetUrl === "function" ? assetUrl(rawAvatar ?? undefined) : rawAvatar ?? "";
  return isBlankPlaceholderAvatar(resolved) ? monogramDataUrl(displayName) : resolved;
}

function renderReviewScoreRing(score: number) {
  const clamped = Math.max(0, Math.min(5, score));
  const radius = 17;
  const circumference = 2 * Math.PI * radius;
  const offset = circumference * (1 - clamped / 5);
  return (
    <div
      data-testid="review-score-ring"
      className="relative inline-flex items-center justify-center w-11 h-11 shrink-0"
      aria-label={`${clamped}/5`}
    >
      <svg width="44" height="44" viewBox="0 0 44 44" aria-hidden="true" className="-rotate-90">
        <circle
          cx="22"
          cy="22"
          r={radius}
          fill="none"
          stroke="var(--surface-tray)"
          strokeWidth="2.5"
        />
        <circle
          cx="22"
          cy="22"
          r={radius}
          fill="none"
          stroke="var(--score-amber)"
          strokeWidth="2.5"
          strokeLinecap="round"
          strokeDasharray={circumference}
          strokeDashoffset={offset}
        />
      </svg>
      <span
        data-testid="post-review-score"
        className="font-editorial absolute text-[13px] font-semibold tabular-nums"
        style={{ color: "var(--score-amber)" }}
      >
        {clamped.toFixed(1)}
      </span>
    </div>
  );
}

function PostVideo({
  media,
  layoutId,
}: {
  media: Attachment;
  layoutId: string;
}) {
  const social = useSocial();
  const { locale } = safeLocale(social);
  const { setPreview } = social;
  const videoRef = useRef<HTMLVideoElement>(null),
    [failed, setFailed] = useState(false);
  useEffect(() => {
    const video = videoRef.current;
    return () => video?.pause();
  }, []);
  return (
    <motion.div layoutId={layoutId} className="post-media post-video rounded-2xl overflow-hidden">
      <SecureVideo
        ref={videoRef}
        src={media.url}
        controls
        playsInline
        preload="metadata"
        aria-label={media.name}
        onError={() => setFailed(true)}
      />
      <Button
        variant="ghost"
        onClick={() => setPreview({ ...media, layoutId })}
        aria-label={locale === "en" ? `Open ${media.name}` : `Mở ${media.name}`}
      >
        {locale === "en" ? "Open video preview" : "Mở xem trước video"}
      </Button>
      {failed && (
        <p className="media-error">
          {locale === "en"
            ? "This video format cannot be played in this browser. Try MP4 or WebM."
            : "Trình duyệt không phát được định dạng video này. Hãy thử MP4 hoặc WebM."}
        </p>
      )}
    </motion.div>
  );
}

export function PostCard({
  post,
  inFeed = false,
  isActive = false,
  onFocusPlace,
}: {
  post: Post;
  inFeed?: boolean;
  isActive?: boolean;
  onFocusPlace?: (placeId: string | null) => void;
}) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const {
    people,
    self,
    reactToPost,
    setPreview,
    saved,
    toggleSave,
    setToast,
    deletePost,
    friends,
    sharePost,
    editPost,
    editComment,
    deleteComment,
    reportPost,
    addComment,
    loadComments,
    upgradePostVisibility,
  } = social;

  const own = !!self.id && post.authorId === self.id;
  const person = own ? self : people.find((p) => p.id === post.authorId);
  const isReview = post.postType === "REVIEW";
  const isTypedPost = post.postType === "SHARE" || post.postType === "REVIEW";
  const variant = isReview ? "REVIEW" : "SHARE";
  const place = post.placeId ? social.placesById?.[post.placeId] : undefined;
  const placeInteractionClosed = isPlaceInteractionClosed(place);
  // AC2: Backend `permissions` are authoritative — a denied capability is never offered.
  const canViewAuthor = post.permissions?.canViewAuthor !== false;
  const canReact = !placeInteractionClosed && post.permissions?.canReact !== false;
  const canComment = !placeInteractionClosed && post.permissions?.canComment !== false;
  const canRate = !placeInteractionClosed && post.permissions?.canRate !== false;
  const isAuthenticated = Boolean(social.session || social.self?.id);
  const savedList = Array.isArray(saved) ? saved : [];
  const isSaved = savedList.includes(post.id);
  const saveEligibility = canSavePost({
    authenticated: isAuthenticated,
    isSaved,
    placeClosed: placeInteractionClosed,
  });
  const [liveRatingSummary, setLiveRatingSummary] = useState<ReviewRatingSummary | null>(null);
  const [pending, setPending] = useState("");
  const pendingRef = useRef(false);
  const [actionError, setActionError] = useState("");

  async function runAction(
    key: string,
    action: () => Promise<unknown>,
    context?: RelationshipActionContext,
  ): Promise<boolean> {
    if (pendingRef.current) return false;
    pendingRef.current = true;
    setPending(key);
    setActionError("");
    try {
      return (await action()) !== false;
    } catch (cause) {
      if (key === "save") {
        if ((cause as ApiError)?.code === "PLACE_CLOSED" && post.placeId && typeof social.refreshPlaceSummary === "function") {
          void social.refreshPlaceSummary(post.placeId).catch(() => null);
        }
        const saveMsg = mapSavedError(cause, locale);
        setToast(saveMsg, true);
        return false;
      }
      if ((cause as ApiError)?.code === "PLACE_CLOSED") {
        const closedMsg = mapTypedPostError(cause, context === "interact" ? "interact" : "edit", locale);
        if (post.placeId && typeof social.refreshPlaceSummary === "function") {
          void social.refreshPlaceSummary(post.placeId).catch(() => null);
        }
        setActionError(closedMsg);
        setToast(closedMsg, true);
        return false;
      }
      const message = context
        ? mapRelationshipError(cause, context)
        : cause instanceof Error && cause.message.trim()
          ? cause.message
          : "Thao tác không thực hiện được. Vui lòng thử lại.";
      setActionError(message);
      setToast(message, true);
      return false;
    } finally {
      pendingRef.current = false;
      setPending("");
    }
  }

  async function handleToggleSave() {
    if (!saveEligibility.allowed || typeof toggleSave !== "function") return;
    const wasSaved = savedList.includes(post.id);
    let nextSaved = !wasSaved;
    const ok = await runAction("save", async () => {
      const res = await toggleSave(post.id);
      if (res && typeof res === "object" && "saved" in res && typeof (res as { saved?: unknown }).saved === "boolean") {
        nextSaved = (res as { saved: boolean }).saved;
      }
      return true;
    });
    if (!ok) return;
    setToast(nextSaved ? t("saved.toastAdded") : t("saved.toastRemoved"));
  }

  const upgradeKey = useRef<{ scope: string; key: string } | null>(null);
  const canUpgrade = own && !placeInteractionClosed && canUpgradeVisibility(post, place?.businessStatus ?? null);
  const canEdit = own && canLegacyEditPost(post);
  const typedEditEligibility = isTypedPost
    ? getTypedEditEligibility(post, place?.businessStatus ?? null, place?.recordStatus ?? null)
    : null;
  const showTypedEdit = Boolean(
    own && isTypedPost && (!post.publishStatus || post.publishStatus === "PUBLISHED"),
  );

  async function upgradeVisibility() {
    if (pendingRef.current) return;
    if (typeof post.version !== "number" || !Number.isSafeInteger(post.version) || post.version < 1) return;
    const expectedVersion = post.version;
    const scope = `${post.id}:${expectedVersion}`;
    if (upgradeKey.current?.scope !== scope) upgradeKey.current = { scope, key: createIdempotencyKey() };
    pendingRef.current = true;
    setPending("visibility");
    try {
      await upgradePostVisibility(post.id, expectedVersion, upgradeKey.current.key);
      upgradeKey.current = null;
      setToast(
        locale === "en"
          ? "Post visibility upgraded to Public."
          : "Bài viết đã được chuyển sang Công khai.",
      );
    } catch (cause) {
      if ((cause as ApiError).code === "IDEMPOTENCY_KEY_REUSED") upgradeKey.current = null;
      if ((cause as ApiError).code === "PLACE_CLOSED" && post.placeId && typeof social.refreshPlaceSummary === "function") {
        void social.refreshPlaceSummary(post.placeId).catch(() => null);
      }
      setToast(mapTypedPostError(cause, "visibility", locale), true);
    } finally {
      pendingRef.current = false;
      setPending("");
    }
  }

  const moreRef = useRef<HTMLButtonElement>(null),
    commentTriggerRef = useRef<HTMLButtonElement>(null),
    shareSubmitRef = useRef<HTMLButtonElement>(null),
    closingDialog = useRef<"comments" | "copy" | "delete" | "report" | "edit" | null>(null),
    deleting = useRef(false);
  const [comment, setComment] = useState("");
  const [replyTo, setReplyTo] = useState<string | null>(null);
  const [editingComment, setEditingComment] = useState<string | null>(null);
  const [deletingComment, setDeletingComment] = useState<string | null>(null);
  const [editText, setEditText] = useState("");
  const [editHydrating, setEditHydrating] = useState(false);
  const [editInitialText, setEditInitialText] = useState("");
  const [editInitialMediaIds, setEditInitialMediaIds] = useState<string[]>([]);
  const [editInitialExternalUrls, setEditInitialExternalUrls] = useState<string[]>([]);
  const [editMedia, setEditMedia] = useState<EditableMediaItem[]>([]);
  const [editInitialScore, setEditInitialScore] = useState(5);
  const [editScore, setEditScore] = useState<number | null>(5);
  const [editInitialAttributes, setEditInitialAttributes] = useState<ReviewAttributeAnswer[]>([]);
  const [editAttributes, setEditAttributes] = useState<DeepReviewDraftRow[]>([]);
  const [editCategoryId, setEditCategoryId] = useState<string | null>(null);
  const [editExpectedVersion, setEditExpectedVersion] = useState(1);
  const [editCountSnapshot, setEditCountSnapshot] = useState(0);
  const [editError, setEditError] = useState("");
  const editIdemRef = useRef<{ signature: string; key: string } | null>(null);
  const editMediaSeqRef = useRef(0);
  const editMediaInputRef = useRef<HTMLInputElement>(null);

  function seedEditDraft(source: Post, categoryId: string | null) {
    setEditText(source.text || "");
    setEditInitialText(source.text || "");
    setEditExpectedVersion(typeof source.version === "number" && source.version >= 1 ? source.version : 1);
    setEditCountSnapshot(typeof source.editCount === "number" && source.editCount >= 0 ? source.editCount : 0);
    setEditCategoryId(categoryId);
    const items: EditableMediaItem[] = (source.media ?? []).map((media, idx) => ({
      id: `existing-${idx}-${media.url}`,
      url: media.url,
      name: media.name,
      type: media.type,
      mediaId: media.mediaId ?? extractMediaIdFromUrl(media.url),
    }));
    setEditMedia(items);
    setEditInitialMediaIds(items.map(item => item.mediaId).filter((id): id is string => Boolean(id)));
    setEditInitialExternalUrls(items.filter(item => !item.mediaId).map(item => item.url));
    const score = typeof source.authorScore === "number" ? source.authorScore : 5;
    setEditInitialScore(score);
    setEditScore(score);
    const attrs = Array.isArray(source.reviewAttributes)
      ? source.reviewAttributes.map(item => ({ attributeId: item.attributeId, score: item.score }))
      : [];
    setEditInitialAttributes(attrs);
    setEditAttributes(attrs.map(item => ({ attributeId: item.attributeId, score: item.score })));
  }

  async function openEditDialog() {
    setActionError("");
    setEditError("");
    editIdemRef.current = null;
    if (!isTypedPost) {
      setEditText(post.text);
      setDialog("edit");
      return;
    }
    seedEditDraft(post, place?.primaryCategoryId ?? null);
    setDialog("edit");
    const needsPostHydration =
      post.publishStatus === undefined ||
      post.editCount === undefined ||
      post.version === undefined ||
      (isReview && post.reviewAttributes === undefined);
    const needsPlaceHydration = Boolean(isReview && post.placeId && !place?.primaryCategoryId);
    const canHydratePost = needsPostHydration && typeof social.loadPost === "function";
    const canHydratePlace = needsPlaceHydration && typeof social.refreshPlaceSummary === "function";
    if (!canHydratePost && !canHydratePlace) return;
    setEditHydrating(true);
    try {
      const [hydratedPost, hydratedPlace] = await Promise.all([
        canHydratePost ? social.loadPost(post.id).catch(() => null) : Promise.resolve(null),
        canHydratePlace && post.placeId ? social.refreshPlaceSummary!(post.placeId).catch(() => null) : Promise.resolve(null),
      ]);
      const resolvedPost = hydratedPost ?? post;
      if (resolvedPost.publishStatus !== undefined && resolvedPost.publishStatus !== "PUBLISHED") {
        setDialog(null);
        setToast(mapTypedPostError(new Error(""), "edit", locale), true);
        return;
      }
      seedEditDraft(resolvedPost, hydratedPlace?.primaryCategoryId ?? place?.primaryCategoryId ?? null);
    } finally {
      setEditHydrating(false);
    }
  }

  async function submitTypedEdit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pendingRef.current || editHydrating) return;
    setEditError("");
    pendingRef.current = true;
    setPending("edit");
    try {
      if (post.postType === "SHARE") {
        const previewMediaIds = editMedia
          .map((item, idx) => item.mediaId ?? (item.file ? `__pending_${idx}__` : null))
          .filter((id): id is string => Boolean(id));
        const previewExternalUrls = editMedia.filter((item) => !item.mediaId && !item.file).map((item) => item.url);
        const precheck = buildSharePatchBody({
          expectedVersion: editExpectedVersion,
          initialContent: editInitialText,
          nextContent: editText,
          initialMediaIds: editInitialMediaIds,
          nextMediaIds: previewMediaIds,
          initialExternalUrls: editInitialExternalUrls,
          nextExternalUrls: previewExternalUrls,
        });
        if (precheck.error) {
          setEditError(precheck.error);
          return;
        }
        if (!precheck.body) {
          setDialog(null);
          setToast(t("post.editNoChanges"));
          return;
        }

        const resolvedMedia: EditableMediaItem[] = [];
        for (const item of editMedia) {
          if (item.file && !item.mediaId && typeof social.uploadMedia === "function") {
            const uploaded = await social.uploadMedia(item.file, "POST");
            resolvedMedia.push({
              ...item,
              url: uploaded.url,
              mediaId: uploaded.mediaId ?? extractMediaIdFromUrl(uploaded.url),
              file: undefined,
            });
          } else {
            resolvedMedia.push(item);
          }
        }
        setEditMedia(resolvedMedia);
        const nextMediaIds = resolvedMedia.map(item => item.mediaId).filter((id): id is string => Boolean(id));
        const nextExternalUrls = resolvedMedia.filter(item => !item.mediaId).map(item => item.url);
        const built = buildSharePatchBody({
          expectedVersion: editExpectedVersion,
          initialContent: editInitialText,
          nextContent: editText,
          initialMediaIds: editInitialMediaIds,
          nextMediaIds,
          initialExternalUrls: editInitialExternalUrls,
          nextExternalUrls,
        });
        if (built.error) {
          setEditError(built.error);
          return;
        }
        if (!built.body) {
          setDialog(null);
          setToast(t("post.editNoChanges"));
          return;
        }
        const signature = JSON.stringify(built.body);
        if (editIdemRef.current?.signature !== signature) {
          editIdemRef.current = { signature, key: createIdempotencyKey() };
        }
        await social.editSharePost?.(post.id, built.body, editIdemRef.current.key);
        editIdemRef.current = null;
        setDialog(null);
        setToast(t("post.editUpdatedToast"));
        return;
      }

      const built = buildReviewPatchBody({
        expectedVersion: editExpectedVersion,
        initialContent: editInitialText,
        nextContent: editText,
        initialAuthorScore: editInitialScore,
        nextAuthorScore: editScore,
        initialAttributes: editInitialAttributes,
        nextAttributes: editAttributes,
        categoryId: editCategoryId,
      });
      if (built.error) {
        setEditError(built.error);
        return;
      }
      if (!built.body) {
        setDialog(null);
        setToast(t("post.editNoChanges"));
        return;
      }
      const signature = JSON.stringify(built.body);
      if (editIdemRef.current?.signature !== signature) {
        editIdemRef.current = { signature, key: createIdempotencyKey() };
      }
      await social.editReviewPost?.(post.id, built.body, editIdemRef.current.key);
      editIdemRef.current = null;
      setDialog(null);
      setToast(t("post.editUpdatedToast"));
    } catch (cause) {
      const apiErr = cause as ApiError;
      if (apiErr?.code === "IDEMPOTENCY_KEY_REUSED") editIdemRef.current = null;
      if (typeof apiErr?.details?.currentVersion === "number") {
        setEditExpectedVersion(apiErr.details.currentVersion);
      }
      if (typeof apiErr?.details?.editCount === "number") {
        setEditCountSnapshot(apiErr.details.editCount);
      }
      setEditError(mapTypedPostError(cause, "edit", locale));
    } finally {
      pendingRef.current = false;
      setPending("");
    }
  }
  const commentInputRef = useRef<HTMLInputElement>(null);
  const commentDeleteTrigger = useRef<HTMLButtonElement>(null);
  const replyTarget = post.comments.find((item) => item.id === replyTo);
  const [commentSort, setCommentSort] = useState<"relevant" | "newest" | "all">("relevant");
  const [shareOpen, setShareOpen] = useState(false);
  const [shareRecipients, setShareRecipients] = useState<string[]>([]);
  const [picker, setPicker] = useState(false),
    [dismissed, setDismissed] = useState(false);
  const [dialog, setDialog] = useState<"report" | "copy" | "delete" | "comments" | "edit" | null>(null);
  const [floatKey, setFloatKey] = useState(0);
  const likeRef = useRef<HTMLButtonElement>(null),
    reactionRef = useRef<HTMLDivElement>(null);
  const selected = reactions.find((r) => r[0] === post.reaction);

  function withPostSource(media: Attachment, layoutId: string): Attachment & { layoutId: string } {
    return {
      ...media,
      layoutId,
      postId: post.id,
      ...(person ? { author: person } : {}),
    };
  }

  useEffect(() => {
    if (!picker) return;
    function close(event: PointerEvent) {
      if (!reactionRef.current?.contains(event.target as Node)) setPicker(false);
    }
    document.addEventListener("pointerdown", close);
    return () => document.removeEventListener("pointerdown", close);
  }, [picker]);

  async function react(key: string) {
    if (!canReact) return;
    if (!(await runAction("reaction", () => reactToPost(post.id, key), "interact"))) return;
    setDismissed(true);
    setPicker(false);
    setFloatKey((n) => n + 1);
    likeRef.current?.focus({ preventScroll: true });
  }

  async function copyLink() {
    try {
      await navigator.clipboard.writeText(`${location.origin}/post/${encodeURIComponent(post.id)}`);
      setToast(t("post.linkCopied"));
    } catch {
      setDialog("copy");
    }
  }

  async function submitComment(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!canComment) return;
    const text = comment.trim();
    if (!text || (replyTo && !replyTarget)) return;
    if (editingComment) {
      if (!(await runAction("comment", () => editComment(post.id, editingComment, text), "interact"))) return;
      setEditingComment(null);
      setComment("");
      commentInputRef.current?.focus();
      return;
    }
    if (!(await runAction("comment", () => addComment(post.id, text, replyTarget?.id), "interact"))) return;
    setComment("");
    setReplyTo(null);
    commentInputRef.current?.focus();
  }

  async function submitShare(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const button = shareSubmitRef.current;
    if (!button || !shareRecipients.length) return;
    const rect = button.getBoundingClientRect();
    const sent = await runAction(
      "share",
      () =>
        sharePost(post.id, shareRecipients, {
          x: rect.left + rect.width / 2,
          y: rect.top + rect.height / 2,
        }),
      "message",
    );
    if (sent) {
      setShareRecipients([]);
      setShareOpen(false);
    }
  }

  const replies = new Map<string, PostComment[]>();
  for (const item of post.comments) {
    if (item.parentId) replies.set(item.parentId, [...(replies.get(item.parentId) || []), item]);
  }
  const orderedComments = post.comments
    .map((commentItem, index) => ({ comment: commentItem, index }))
    .filter(({ comment: item }) => !item.parentId)
    .sort(({ comment: a, index: aIndex }, { comment: b, index: bIndex }) => {
      if (commentSort === "all") return aIndex - bIndex;
      const newestFirst = Date.parse(b.createdAt) - Date.parse(a.createdAt);
      if (commentSort === "newest") return newestFirst || aIndex - bIndex;
      return (replies.get(b.id)?.length || 0) - (replies.get(a.id)?.length || 0) || newestFirst || aIndex - bIndex;
    });

  function renderComment(item: PostComment, depth = 0) {
    const children = replies.get(item.id);
    const isPostAuthor = Boolean(item.authorId && item.authorId === post.authorId);
    const commenter =
      item.authorId && item.authorId === self.id
        ? self
        : people.find((p) => p.id === item.authorId);
    const commenterName = item.author?.trim() || commenter?.name || "User";
    const commentAvatarSrc = resolveAvatarSrc(commenter?.avatar, commenterName);
    return (
      <article
        className="comment-thread"
        key={item.id}
        data-testid="comment-item"
        data-comment-id={item.id}
        data-comment-author={item.author}
        data-parent-id={item.parentId}
        aria-label={`Comment by ${item.author}`}
      >
        <div className="comment-bubble rounded-2xl p-3" style={{ backgroundColor: "var(--surface-subtle)" }}>
          <div className="flex items-center gap-2 min-w-0">
            <img
              src={commentAvatarSrc}
              alt=""
              className="w-6 h-6 rounded-full object-cover shrink-0 border"
              style={{ borderColor: "var(--border-subtle)" }}
              onError={(event) => {
                const fallback = monogramDataUrl(commenterName);
                if (event.currentTarget.src !== fallback) event.currentTarget.src = fallback;
              }}
            />
            <strong className="comment-author truncate" style={{ color: "var(--text-main)" }}>
              {item.author}
            </strong>
            {isPostAuthor && (
              <span
                className="rounded-full px-2 py-0.5 text-[10px] font-semibold shrink-0"
                style={{ backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" }}
              >
                {t("comments.authorBadge")}
              </span>
            )}
          </div>
          <p className="comment-text break-words" data-testid="comment-text">
            {item.text}
          </p>
          <div className="flex flex-wrap items-center gap-1 mt-1">
            {canComment && (
              <Button
                disabled={!!pending}
                type="button"
                variant="ghost"
                className="comment-reply-btn"
                aria-label={`Reply to ${item.author}`}
                onClick={() => {
                  setEditingComment(null);
                  setReplyTo(item.id);
                  commentInputRef.current?.focus();
                }}
              >
                <MessageCircle aria-hidden="true" />
                {t("comments.reply")}
              </Button>
            )}
            {canComment && item.authorId === self.id && (
              <Button
                disabled={!!pending}
                type="button"
                variant="ghost"
                className="comment-reply-btn"
                data-action="edit-comment"
                aria-label={`Edit comment by ${item.author}`}
                onClick={() => {
                  setReplyTo(null);
                  setEditingComment(item.id);
                  setComment(item.text);
                  commentInputRef.current?.focus();
                }}
              >
                {t("comments.edit")}
              </Button>
            )}
            {item.authorId === self.id && (
              <Button
                disabled={!!pending}
                type="button"
                variant="ghost"
                className="comment-reply-btn"
                data-action="delete-comment"
                aria-label={`Delete comment by ${item.author}`}
                onClick={(event) => {
                  commentDeleteTrigger.current = event.currentTarget;
                  setDeletingComment(item.id);
                }}
              >
                {t("comments.delete")}
              </Button>
            )}
          </div>
          {deletingComment === item.id && (
            <div role="group" aria-label="Confirm comment deletion" className="mt-2 flex flex-wrap items-center gap-2">
              <p className="m-0 text-xs">{locale === "en" ? "Delete this comment?" : "Xóa bình luận này?"}</p>
              <Button
                disabled={!!pending}
                type="button"
                variant="outline"
                size="sm"
                data-testid="cancel-comment-delete"
                onClick={() => {
                  setDeletingComment(null);
                  commentDeleteTrigger.current?.focus();
                }}
              >
                {t("post.cancel")}
              </Button>
              <Button
                disabled={!!pending}
                type="button"
                variant="destructive"
                size="sm"
                data-testid="confirm-comment-delete"
                onClick={async () => {
                  if (!(await runAction("delete-comment", () => deleteComment(post.id, item.id), "interact"))) return;
                  setDeletingComment(null);
                  setEditingComment(null);
                  setReplyTo(null);
                  setComment("");
                  commentInputRef.current?.focus();
                }}
              >
                {t("comments.delete")}
              </Button>
            </div>
          )}
        </div>
        {children && (
          <div className={`comment-replies${depth >= 2 ? " comment-replies-flat" : ""}`}>
            {children.map((child) => renderComment(child, depth + 1))}
          </div>
        )}
      </article>
    );
  }

  const imageMedia = (post.media ?? [])
    .map((media, index) => ({ media, index }))
    .filter(({ media }) => media.type === "image");
  const audienceLabel =
    post.audience === "Friends"
      ? t("post.visibilityFriends")
      : post.audience === "Public"
        ? t("post.visibilityPublic")
        : post.audience;

  const authorName = own ? self.name : post.author;
  const authorDisplayName = (authorName !== post.authorId && authorName)
    || (person?.name !== post.authorId && person?.name)
    || t("post.unknownAuthor");
  const recommendationLabel = !inFeed ? null
    : post.recommendationReason === "TASTE" ? t("feed.recommendationTaste")
      : post.recommendationReason === "FRIEND_RATED" && (post.authorScore === 4 || post.authorScore === 5)
        ? t("feed.recommendationFriend", { score: post.authorScore })
        : null;
  const authorAvatarSrc = resolveAvatarSrc(
    person?.avatar ?? (post as { avatar?: string }).avatar,
    authorDisplayName,
  );
  const authorAvatarImg = (
    <img
      className="author-avatar w-10 h-10 rounded-full object-cover block shrink-0 border"
      style={{ borderColor: "var(--border-subtle)" }}
      src={authorAvatarSrc}
      alt={authorDisplayName}
      onError={(event) => {
        const fallback = monogramDataUrl(authorDisplayName);
        if (event.currentTarget.src !== fallback) event.currentTarget.src = fallback;
      }}
    />
  );

  return (
    <article
      id={`post${post.id}`}
      data-post-variant={variant}
      onMouseEnter={() => {
        if (post.placeId) onFocusPlace?.(post.placeId);
      }}
      onFocus={() => {
        if (post.placeId) onFocusPlace?.(post.placeId);
      }}
      className={`feed-card post-card bento-shell w-full flex flex-col ${isActive ? "is-active" : ""}${own ? " new-post" : ""}`}
    >
      <div className="bento-core p-5 sm:p-6 flex-1 flex flex-col gap-3.5 min-w-0">
        {/* Card Header: Author + Variant Pill + Score Ring (REVIEW) + Menu */}
        <div className="flex items-start justify-between gap-2.5 min-w-0">
          <div className="flex items-center gap-2.5 min-w-0 flex-1">
            {canViewAuthor ? (
              <Link
                href={`/profile/${encodeURIComponent(post.authorId || "")}`}
                aria-label={`View ${authorDisplayName} profile`}
                className={`shrink-0 ${isReview ? "vibe-avatar-ring inline-flex" : ""}`}
              >
                {authorAvatarImg}
              </Link>
            ) : (
              <span className={isReview ? "vibe-avatar-ring inline-flex shrink-0" : "inline-flex shrink-0"}>
                {authorAvatarImg}
              </span>
            )}

            <div className="min-w-0 flex-1">
              <div className="flex items-center gap-1.5 flex-wrap min-w-0">
                {canViewAuthor ? (
                  <Link
                    className="author-name text-sm font-bold truncate max-w-full"
                    href={`/profile/${encodeURIComponent(post.authorId || "")}`}
                  >
                    {authorDisplayName}
                  </Link>
                ) : (
                  <span className="author-name text-sm font-bold truncate max-w-full">
                    {authorDisplayName}
                  </span>
                )}
                <span
                  className="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold tracking-wide uppercase shrink-0"
                  style={{
                    backgroundColor: isReview ? "var(--score-amber-soft)" : "var(--accent-soft)",
                    color: isReview ? "var(--score-amber)" : "var(--accent-ink)",
                  }}
                >
                  {isReview ? t("post.badgeReview") : t("post.badgeShare")}
                </span>
              </div>
              <Link className="post-time block text-xs truncate" href={`/post/${post.id}`}>
                {post.time}
                {audienceLabel ? ` · ${audienceLabel}` : ""}
              </Link>
              {recommendationLabel && (
                <span className="block text-xs font-medium" data-testid="feed-recommendation-reason">
                  {recommendationLabel}
                </span>
              )}
            </div>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            {isReview && typeof (liveRatingSummary?.reviewScore ?? post.authorScore) === "number" &&
              renderReviewScoreRing((liveRatingSummary?.reviewScore ?? post.authorScore) as number)}
            <DropdownMenu>
              <DropdownMenuTrigger asChild>
                <Button
                  ref={moreRef}
                  variant="ghost"
                  size="icon"
                  className="card-more-btn h-8 w-8 rounded-full"
                  aria-label={t("post.moreActions")}
                  data-post-id={post.id}
                  disabled={!!pending}
                >
                  <MoreHorizontal size={16} />
                </Button>
              </DropdownMenuTrigger>
              <DropdownMenuContent align="end">
                <DropdownMenuItem data-menu-action="copy" onSelect={copyLink}>
                  {t("post.copyLink")}
                </DropdownMenuItem>
                <DropdownMenuItem
                  data-menu-action="save"
                  disabled={!!pending || !saveEligibility.allowed}
                  title={saveEligibility.reasonCode === "PLACE_CLOSED" ? t("saved.closedPlaceDisabled") : undefined}
                  onSelect={() => void handleToggleSave()}
                >
                  {isSaved ? t("post.unsave") : t("post.save")}
                </DropdownMenuItem>
                <DropdownMenuItem data-menu-action="report" onSelect={() => setDialog("report")}>
                  {t("post.report")}
                </DropdownMenuItem>
                {own && (
                  <>
                    {canUpgrade && (
                      <DropdownMenuItem
                        data-menu-action="upgrade"
                        data-testid="post-upgrade-visibility"
                        disabled={!!pending}
                        onSelect={() => void upgradeVisibility()}
                      >
                        {t("post.upgradeVisibility")}
                      </DropdownMenuItem>
                    )}
                    {canEdit && (
                      <DropdownMenuItem
                        data-menu-action="edit"
                        onSelect={() => void openEditDialog()}
                      >
                        {t("post.edit")}
                      </DropdownMenuItem>
                    )}
                    {showTypedEdit && typedEditEligibility && (
                      <DropdownMenuItem
                        data-menu-action="edit"
                        disabled={!typedEditEligibility.allowed || !!pending}
                        onSelect={() => {
                          if (typedEditEligibility.allowed) void openEditDialog();
                        }}
                      >
                        {typedEditEligibility.allowed
                          ? `${t("post.edit")} (${t("post.editRemaining", { remaining: typedEditEligibility.remainingEdits })})`
                          : typedEditEligibility.reasonCode === "EDIT_LIMIT_REACHED"
                            ? `${t("post.edit")} (${t("post.editLimitReached")})`
                            : typedEditEligibility.reasonCode === "PLACE_CLOSED"
                              ? `${t("post.edit")} (${t("post.editClosedDisabled")})`
                              : t("post.edit")}
                      </DropdownMenuItem>
                    )}
                    <DropdownMenuItem data-menu-action="delete" onSelect={() => setDialog("delete")}>
                      {t("post.delete")}
                    </DropdownMenuItem>
                  </>
                )}
              </DropdownMenuContent>
            </DropdownMenu>
          </div>
        </div>

        {/* Read-Only Closure Archive Banner */}
        {placeInteractionClosed && (
          <div
            role="status"
            data-testid="post-closure-banner"
            data-closure-status={place?.businessStatus ?? place?.recordStatus ?? "CLOSED"}
            className="flex items-start gap-2 rounded-2xl border px-3 py-2 text-xs font-medium"
            style={{
              backgroundColor: "color-mix(in srgb, var(--danger) 10%, var(--surface-subtle))",
              borderColor: "color-mix(in srgb, var(--danger) 35%, var(--border-subtle))",
              color: "var(--text-main)",
            }}
          >
            <Lock size={14} className="mt-0.5 shrink-0" style={{ color: "var(--danger)" }} aria-hidden="true" />
            <span>
              {place?.businessStatus === "RELOCATED"
                ? t("post.closureRelocatedBanner")
                : t("post.closurePermBanner")}
            </span>
          </div>
        )}

        {/* Bound Place Location Check-in Strip */}
        {post.placeId && (
          <Link
            className="group flex items-center gap-2.5 rounded-2xl px-3.5 py-2.5 no-underline border backdrop-blur-md transition-[border-color,background-color] duration-200 min-w-0 hover:border-[var(--border-accent)] hover:bg-[var(--surface-tray)]"
            style={{
              backgroundColor: "var(--surface-translucent)",
              borderColor: "var(--border-subtle)",
              color: "var(--text-main)",
            }}
            data-testid="post-place-link"
            href={`/places/${encodeURIComponent(post.placeId)}`}
          >
            <span
              className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-xl border border-[var(--border-subtle)]"
              style={{ backgroundColor: "var(--accent-soft)", color: "var(--accent-warm, var(--accent))" }}
              aria-hidden="true"
            >
              <MapPin size={14} />
            </span>
            <span className="min-w-0 flex-1 flex flex-col">
              <span className="truncate text-[13.5px] font-semibold leading-tight group-hover:underline">
                {post.location?.trim() || place?.name || (locale === "en" ? "View place" : "Xem địa điểm")}
              </span>
              {place?.location?.address && (
                <span className="truncate text-[11.5px] leading-tight mt-0.5" style={{ color: "var(--text-sub)" }}>
                  {place.location.address}
                </span>
              )}
            </span>
            <span
              className="shrink-0 text-[11px] font-semibold opacity-80 group-hover:opacity-100 group-hover:translate-x-0.5 transition-[opacity,transform] duration-150"
              style={{ color: "var(--accent-ink)" }}
              aria-hidden="true"
            >
              {locale === "en" ? "View →" : "Xem →"}
            </span>
          </Link>
        )}

        {/* Body Copy */}
        {post.text && (
          <div className="min-w-0">
            <p
              data-post-text
              className="m-0 text-[15.5px] leading-[1.68] break-words [overflow-wrap:anywhere] whitespace-pre-wrap"
              style={{ color: "var(--text-main)" }}
            >
              {post.text}
            </p>
          </div>
        )}

        {post.sharedPostId && (
          <div>
            <Link
              className="text-xs font-semibold underline"
              style={{ color: "var(--accent-ink)" }}
              href={`/post/${encodeURIComponent(post.sharedPostId)}`}
            >
              {locale === "en" ? "View original post" : "Xem bài viết gốc"}
            </Link>
          </div>
        )}

        {/* Edge-to-Edge Object-Cover Bento Photo Gallery */}
        {imageMedia.length > 0 && (
          <div
            className="post-photo-row bento-media-grid relative"
            data-count={Math.min(3, imageMedia.length)}
            role="group"
            aria-label="Post photos"
          >
            {imageMedia.map(({ media, index }) => (
              <motion.button
                layoutId={`post-${post.id}-${index}`}
                className="post-media post-photo-thumbnail bento-media-item"
                key={media.url}
                aria-label={`Open ${media.name}`}
                onClick={() => setPreview(withPostSource(media, `post-${post.id}-${index}`))}
              >
                <SecureImage src={media.url} alt={media.name} />
              </motion.button>
            ))}
            {!isReview && post.location?.trim() && (
              <span
                className="inspector-glass pointer-events-none absolute left-2.5 bottom-2.5 inline-flex items-center gap-1 rounded-full px-2.5 py-1 text-[11px] font-semibold max-w-[85%] truncate"
                style={{ color: "var(--text-main)" }}
              >
                <MapPin size={11} style={{ color: "var(--accent)" }} aria-hidden="true" />
                <span className="truncate">{post.location.trim()}</span>
              </span>
            )}
          </div>
        )}

        {/* Documents & Videos */}
        {post.media?.map((media, i) =>
          media.type === "image" ? null : media.type === "document" ? (
            <a
              className="post-file text-xs font-medium underline"
              key={media.url}
              href={media.url}
              download={media.name}
            >
              📎 {media.name}
            </a>
          ) : (
            <PostVideo
              key={media.url}
              media={withPostSource(media, `post-${post.id}-${i}`)}
              layoutId={`post-${post.id}-${i}`}
            />
          ),
        )}

        {post.location?.trim() && !post.placeId && (
          <p className="post-location text-xs m-0" style={{ color: "var(--text-sub)" }}>
            📍 {post.location.trim()}
          </p>
        )}

        {/* Community Rating Summary & Interactive Star Widget (published REVIEW only) */}
        {isReview && (!post.publishStatus || post.publishStatus === "PUBLISHED") && (
          <ReviewCommunityRating
            reviewId={post.id}
            authorScore={post.authorScore}
            placeId={post.placeId}
            own={own}
            authenticated={Boolean(social.session || social.self?.id)}
            canRate={canRate}
            placeClosed={placeInteractionClosed}
            locale={locale}
            refreshRevision={social.reviewRatingRevisions?.[post.id] ?? 0}
            onSummaryChange={setLiveRatingSummary}
            submitRating={social.submitCommunityRating}
          />
        )}

        {isReview &&
          (!post.publishStatus || post.publishStatus === "PUBLISHED") &&
          post.fanpageReplies &&
          post.fanpageReplies.length > 0 && (
            <FanpageRepliesList replies={post.fanpageReplies} locale={locale} />
          )}

        {/* Footer Actions */}
        <div
          className="post-actions-footer mt-auto pt-2.5 border-t flex items-center justify-between sm:justify-start gap-1 sm:gap-2 flex-nowrap"
          style={{ borderColor: "var(--border-subtle)" }}
        >
          <div
            ref={reactionRef}
            className={`post-reaction-control shrink-0 ${picker && !dismissed ? "touch-open" : ""} ${dismissed ? "picker-dismissed" : ""}`}
            onPointerEnter={(e) => {
              if (canReact && e.pointerType !== "touch") {
                setDismissed(false);
                setPicker(true);
              }
            }}
            onPointerLeave={(e) => {
              if (e.pointerType !== "touch") setPicker(false);
            }}
            onFocus={(e) => {
              if (canReact && !e.currentTarget.contains(e.relatedTarget)) {
                setDismissed(false);
                setPicker(true);
              }
            }}
            onBlur={(e) => {
              if (!e.currentTarget.contains(e.relatedTarget)) setPicker(false);
            }}
            onKeyDown={(e) => {
              if (e.key === "Escape") {
                setDismissed(true);
                setPicker(false);
                likeRef.current?.focus();
              }
            }}
          >
            <Button
              ref={likeRef}
              variant="ghost"
              className={`action-btn like-btn rounded-full h-8 px-2 sm:px-2.5 gap-1 sm:gap-1.5 text-xs font-semibold whitespace-nowrap shrink-0 ${selected ? "liked" : ""}`}
              data-testid="post-react"
              id={`likeBtn${post.id}`}
              data-reaction={post.reaction || ""}
              data-likes={post.likes}
              disabled={!!pending || !canReact}
              aria-pressed={!!selected}
              aria-expanded={picker && !dismissed}
              aria-label={
                selected
                  ? `${selected[2]} reaction selected. Click to remove`
                  : "React to post. Focus or hover for reactions"
              }
              onClick={(e) => {
                if (!canReact) return;
                if ((e.nativeEvent as PointerEvent).pointerType === "touch") {
                  setDismissed(false);
                  setPicker(true);
                  return;
                }
                react(post.reaction || "love");
              }}
            >
              <AnimatePresence mode="wait" initial={false}>
                <motion.span
                  key={selected?.[0] || "none"}
                  className="selected-reaction shrink-0"
                  initial={{ scale: 0.4 }}
                  animate={{ scale: 1 }}
                  exit={{ scale: 0.4 }}
                  transition={{ type: "spring", stiffness: 500, damping: 18 }}
                >
                  {selected?.[1] || <Heart className="action-svg heart-svg shrink-0" size={15} />}
                </motion.span>
              </AnimatePresence>
              <span className="btn-text tabular-nums">
                {t("post.react")}
                {post.likes > 0 ? ` (${post.likes})` : ""}
              </span>
            </Button>
            <AnimatePresence>
              {canReact && picker && !dismissed && (
                <motion.div
                  role="group"
                  aria-label={`React to ${authorDisplayName}'s post`}
                  className="post-reaction-picker motion-picker"
                  initial={{ opacity: 0, y: 8, scale: 0.94 }}
                  animate={{ opacity: 1, y: 0, scale: 1 }}
                  exit={{ opacity: 0, y: 6 }}
                  transition={{ duration: 0.14 }}
                >
                  {reactions.map(([key, emoji, label], i) => (
                    <motion.div
                      key={key}
                      initial={{ y: 6, opacity: 0 }}
                      animate={{ y: 0, opacity: 1 }}
                      transition={{ delay: i * 0.025 }}
                    >
                      <Button
                        variant="ghost"
                        className="reaction-option"
                        aria-label={label}
                        data-reaction={key}
                        disabled={!!pending || !canReact}
                        aria-pressed={post.reaction === key}
                        onClick={() => react(key)}
                      >
                        {emoji}
                      </Button>
                    </motion.div>
                  ))}
                </motion.div>
              )}
            </AnimatePresence>
            <AnimatePresence>
              {selected && floatKey > 0 && (
                <motion.span
                  key={floatKey}
                  aria-hidden
                  className="reaction-floater"
                  initial={{ opacity: 1, y: 0, scale: 0.7 }}
                  animate={{ opacity: 0, y: -65, scale: 1.3 }}
                  exit={{ opacity: 0 }}
                  transition={{ duration: 0.65 }}
                >
                  {selected[1]}
                </motion.span>
              )}
            </AnimatePresence>
          </div>

          <Button
            ref={commentTriggerRef}
            variant="ghost"
            className="action-btn comment-btn rounded-full h-8 px-2 sm:px-2.5 gap-1 sm:gap-1.5 text-xs font-semibold whitespace-nowrap shrink-0"
            data-testid="post-comment-trigger"
            aria-expanded={dialog === "comments"}
            aria-label={t("post.comment")}
            disabled={!!pending}
            onClick={() => {
              setDialog("comments");
              void runAction("load-comments", () => loadComments(post.id));
            }}
          >
            <MessageCircle className="action-svg shrink-0" size={15} />
            <span className="btn-text tabular-nums">
              {t("post.comment")}
              {(post.commentCount ?? post.comments.length) ? ` (${post.commentCount ?? post.comments.length})` : ""}
            </span>
          </Button>

          <Popover
            open={shareOpen}
            onOpenChange={(open) => {
              if (pendingRef.current) return;
              setShareOpen(open);
              if (!open) setShareRecipients([]);
            }}
          >
            <PopoverTrigger asChild>
              <Button
                variant="ghost"
                className="action-btn share-post-trigger rounded-full h-8 px-2 sm:px-2.5 gap-1 sm:gap-1.5 text-xs font-semibold whitespace-nowrap shrink-0"
                data-testid="share-post-trigger"
                aria-label={t("post.share")}
                disabled={!!pending}
              >
                <Share2 className="action-svg shrink-0" size={15} aria-hidden="true" />
                <span className="btn-text">{t("post.share")}</span>
              </Button>
            </PopoverTrigger>
            <PopoverContent className="share-post-popover" aria-label={t("post.shareDialogTitle")} align="end">
              <div className="share-post-heading">
                <strong>{t("post.shareDialogTitle")}</strong>
                <p>{locale === "en" ? "Choose one or more friends." : "Chọn một hoặc nhiều bạn bè."}</p>
              </div>
              {friends.length ? (
                <form className="share-post-form" onSubmit={submitShare}>
                  <div className="share-recipient-list">
                    {friends.map((friend) => (
                      <label className="share-recipient" key={friend}>
                        <input
                          type="checkbox"
                          data-share-recipient={friend}
                          aria-label={`Share with ${people.find((personItem) => personItem.id === friend)?.name || friend}`}
                          disabled={!!pending}
                          checked={shareRecipients.includes(friend)}
                          onChange={(event) =>
                            setShareRecipients((current) =>
                              event.target.checked
                                ? [...current, friend]
                                : current.filter((name) => name !== friend),
                            )
                          }
                        />
                        <span>{people.find((personItem) => personItem.id === friend)?.name || friend}</span>
                      </label>
                    ))}
                  </div>
                  <div className="share-post-actions">
                    <Button
                      type="button"
                      variant="ghost"
                      data-testid="share-post-cancel"
                      disabled={!!pending}
                      onClick={() => {
                        setShareRecipients([]);
                        setShareOpen(false);
                      }}
                    >
                      {t("post.cancel")}
                    </Button>
                    <Button
                      ref={shareSubmitRef}
                      type="submit"
                      data-testid="share-post-submit"
                      disabled={!!pending || !shareRecipients.length}
                    >
                      <Send aria-hidden="true" />
                      {t("post.shareSend")}
                    </Button>
                  </div>
                </form>
              ) : (
                <p className="share-recipient-empty">
                  {locale === "en" ? "No friends to share with yet." : "Chưa có bạn bè để chia sẻ."}
                </p>
              )}
            </PopoverContent>
          </Popover>

          {isAuthenticated && (
            <Button
              type="button"
              variant="ghost"
              data-testid="post-save-btn"
              data-saved={isSaved ? "true" : "false"}
              aria-pressed={isSaved}
              aria-label={isSaved ? t("post.unsave") : t("post.save")}
              title={
                saveEligibility.reasonCode === "PLACE_CLOSED"
                  ? t("saved.closedPlaceDisabled")
                  : isSaved
                    ? t("post.unsave")
                    : t("post.save")
              }
              disabled={!!pending || !saveEligibility.allowed}
              onClick={() => void handleToggleSave()}
              className={`action-btn save-btn sm:ml-auto rounded-full h-8 px-2 sm:px-2.5 gap-1 sm:gap-1.5 text-xs font-semibold whitespace-nowrap shrink-0 ${isSaved ? "saved" : ""}`}
              style={isSaved ? { backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" } : undefined}
            >
              <AnimatePresence mode="wait" initial={false}>
                <motion.span
                  key={isSaved ? "saved" : "unsaved"}
                  className="inline-flex items-center shrink-0"
                  initial={{ scale: 0.6 }}
                  animate={{ scale: 1 }}
                  exit={{ scale: 0.7 }}
                  transition={{ type: "spring", stiffness: 520, damping: 18 }}
                >
                  <Bookmark
                    className="action-svg shrink-0"
                    size={15}
                    fill={isSaved ? "currentColor" : "none"}
                    aria-hidden="true"
                  />
                </motion.span>
              </AnimatePresence>
              <span className="btn-text hidden sm:inline">
                {isSaved ? t("saved.buttonSaved") : t("saved.buttonSave")}
              </span>
            </Button>
          )}
        </div>
      </div>

      {/* Contextual Side-Sheet Comments & Post Action Dialogs */}
      <Dialog
        open={dialog !== null}
        onOpenChange={(open) => {
          if (pendingRef.current) return;
          if (!open) {
            closingDialog.current = dialog;
            setDialog(null);
          }
        }}
      >
        <DialogContent
          className={
            dialog === "comments"
              ? "platform-dialog comments-dialog comment-side-sheet top-auto right-0 bottom-0 left-0 md:top-0 md:right-0 md:bottom-0 md:left-auto translate-x-0 translate-y-0 max-w-full sm:max-w-[460px]"
              : "platform-dialog"
          }
          data-testid={dialog === "comments" ? "comment-dialog" : undefined}
          onCloseAutoFocus={(event) => {
            event.preventDefault();
            const closing = closingDialog.current;
            closingDialog.current = null;
            if (closing === "comments" && commentTriggerRef.current?.isConnected) {
              commentTriggerRef.current.focus({ preventScroll: true });
            } else if (deleting.current) {
              deleting.current = false;
              requestAnimationFrame(() =>
                document.getElementById("mainContent")?.focus({ preventScroll: true }),
              );
            } else if (moreRef.current?.isConnected) {
              moreRef.current.focus({ preventScroll: true });
            } else {
              document.getElementById("mainContent")?.focus({ preventScroll: true });
            }
          }}
        >
          <DialogHeader className={dialog === "comments" ? "pr-11" : undefined}>
            <DialogTitle>
              {dialog === "comments"
                ? t("comments.title")
                : dialog === "copy"
                  ? t("post.copyLink")
                  : dialog === "delete"
                    ? t("post.deleteDialogTitle")
                    : dialog === "edit"
                      ? t("post.editDialogTitle")
                      : t("post.reportDialogTitle")}
            </DialogTitle>
            <DialogDescription className="sr-only">
              {dialog === "comments"
                ? `Comments on ${authorDisplayName}'s post.`
                : "Review this post action before submitting."}
            </DialogDescription>
          </DialogHeader>

          {actionError && (
            <div role="alert">
              <p>{actionError}</p>
              {dialog === "comments" && (
                <Button disabled={!!pending} onClick={() => void runAction("load-comments", () => loadComments(post.id))}>
                  {t("shell.retry")}
                </Button>
              )}
            </div>
          )}

          {dialog === "comments" ? (
            <>
              {pending === "load-comments" && <p role="status">{t("feed.loading")}</p>}
              <label className="comment-sort-label pr-11 text-xs font-semibold flex items-center justify-between gap-2">
                <span>{t("comments.sortLabel")}</span>
                <select
                  className="comment-sort rounded-full px-2.5 py-1 text-xs border"
                  style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}
                  data-testid="comment-sort"
                  aria-label={t("comments.sortLabel")}
                  value={commentSort}
                  onChange={(event) =>
                    setCommentSort(event.target.value as "relevant" | "newest" | "all")
                  }
                >
                  <option value="relevant">{locale === "en" ? "Most relevant" : "Liên quan nhất"}</option>
                  <option value="newest">{t("comments.sortNewest")}</option>
                  <option value="all">{locale === "en" ? "All comments" : "Tất cả bình luận"}</option>
                </select>
              </label>
              <div
                className="comments-list flex flex-col gap-2.5"
                data-testid="comment-list"
                style={{ overflowY: "auto", flex: "1 1 auto", minHeight: 0 }}
              >
                {orderedComments.length === 0 && (
                  <p className="comment-empty text-sm" style={{ color: "var(--text-sub)" }}>
                    {t("comments.empty")}
                  </p>
                )}
                {orderedComments.map(({ comment: item }) => renderComment(item))}
              </div>
              {canComment ? (
                <>
                  {replyTarget && (
                    <div className="comment-reply-context" id={`reply-context-${post.id}`} aria-live="polite">
                      <span>
                        {t("comments.replyingTo", { name: replyTarget.author })}
                      </span>
                      <Button
                        disabled={!!pending}
                        type="button"
                        variant="ghost"
                        aria-label={t("comments.cancelReply")}
                        onClick={() => {
                          setReplyTo(null);
                          commentInputRef.current?.focus();
                        }}
                      >
                        {t("post.cancel")}
                      </Button>
                    </div>
                  )}
                  {editingComment && (
                    <div className="comment-reply-context" aria-live="polite">
                      <span>{locale === "en" ? "Editing your comment" : "Đang sửa bình luận"}</span>
                      <Button
                        disabled={!!pending}
                        type="button"
                        variant="ghost"
                        onClick={() => {
                          setEditingComment(null);
                          setComment("");
                          commentInputRef.current?.focus();
                        }}
                      >
                        {t("post.cancel")}
                      </Button>
                    </div>
                  )}
                  <form className="comment-input-wrap" onSubmit={submitComment}>
                    <Input
                      ref={commentInputRef}
                      className="comment-input"
                      aria-label={
                        editingComment
                          ? t("comments.edit")
                          : replyTarget
                            ? t("comments.replyingTo", { name: replyTarget.author })
                            : t("comments.placeholder")
                      }
                      aria-describedby={replyTarget ? `reply-context-${post.id}` : undefined}
                      placeholder={
                        replyTarget
                          ? `${t("comments.replyingTo", { name: replyTarget.author })}…`
                          : t("comments.placeholder")
                      }
                      maxLength={2000}
                      value={comment}
                      disabled={!!pending}
                      onChange={(event) => setComment(event.target.value)}
                    />
                    <Button
                      className="comment-send-btn"
                      type="submit"
                      disabled={!!pending || !comment.trim()}
                    >
                      {editingComment ? t("comments.save") : t("comments.send")}
                    </Button>
                  </form>
                </>
              ) : (
                <div className="relationship-notice" role="status" style={{ marginBottom: 0 }}>
                  <p>
                    {locale === "en"
                      ? "New comments are disabled on this post. Earlier comments remain visible."
                      : "Không thể bình luận mới trên bài viết này. Bình luận trước đó vẫn được giữ lại để xem."}
                  </p>
                </div>
              )}
            </>
          ) : dialog === "edit" ? (
            canEdit ? (
              <form
                className="grid gap-4"
                onSubmit={async (event) => {
                  event.preventDefault();
                  if (!canEdit) return;
                  if (await runAction("edit", () => editPost(post.id, editText))) {
                    setDialog(null);
                    setToast(locale === "en" ? "Post updated" : "Đã cập nhật bài viết");
                  }
                }}
              >
                <Textarea
                  disabled={!!pending}
                  data-testid="edit-post-textarea"
                  aria-label={t("post.editTextareaLabel")}
                  value={editText}
                  maxLength={10000}
                  onChange={(event) => setEditText(event.target.value)}
                  autoFocus
                />
                <div className="flex justify-end gap-2">
                  <Button disabled={!!pending} type="button" variant="outline" onClick={() => setDialog(null)}>
                    {t("post.cancel")}
                  </Button>
                  <Button
                    type="submit"
                    data-testid="save-post-edit"
                    disabled={!!pending || (!editText.trim() && !post.media?.length)}
                  >
                    {t("post.editSave")}
                  </Button>
                </div>
              </form>
            ) : showTypedEdit ? (
              <div className="grid gap-3" data-testid="typed-edit-dialog">
                <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                  <span
                    data-testid="edit-remaining-badge"
                    className="inline-flex items-center rounded-full px-2.5 py-0.5 font-semibold tabular-nums"
                    style={{ backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" }}
                  >
                    {Math.max(0, MAX_TYPED_POST_EDITS - editCountSnapshot) > 0
                      ? t("post.editRemaining", {
                          remaining: Math.max(0, MAX_TYPED_POST_EDITS - editCountSnapshot),
                        })
                      : t("post.editLimitReached")}
                  </span>
                  <span className="text-[var(--text-sub)] tabular-nums">v{editExpectedVersion}</span>
                </div>

                {editHydrating && (
                  <p role="status" className="m-0 text-xs text-[var(--text-sub)]">
                    {t("post.editLoading")}
                  </p>
                )}

                {editError && (
                  <p role="alert" className="m-0 rounded-xl border border-[var(--danger)] px-3 py-2 text-xs font-medium text-[var(--danger)]">
                    {editError}
                  </p>
                )}

                <form
                  className="grid gap-3"
                  data-testid="typed-edit-form"
                  onSubmit={(event) => void submitTypedEdit(event)}
                >
                  <Textarea
                    disabled={!!pending || editHydrating}
                    data-testid="edit-post-textarea"
                    aria-label={t("post.editTextareaLabel")}
                    value={editText}
                    maxLength={10000}
                    onChange={(event) => setEditText(event.target.value)}
                    autoFocus
                  />

                  {post.postType === "SHARE" ? (
                    <div className="grid gap-2 rounded-2xl border border-[var(--border-subtle)] bg-[var(--surface-subtle)] p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-xs font-semibold text-[var(--text-main)]">
                          {t("post.editMediaLabel")} ({editMedia.length}/{MAX_POST_MEDIA})
                        </span>
                        <input
                          ref={editMediaInputRef}
                          type="file"
                          accept="image/*,video/*"
                          multiple
                          className="sr-only"
                          data-testid="edit-media-input"
                          aria-label={t("post.editAddMedia")}
                          disabled={!!pending || editHydrating || editMedia.length >= MAX_POST_MEDIA}
                          onChange={(event) => {
                            const files = Array.from(event.target.files ?? []);
                            if (!files.length) return;
                            setEditMedia((current) => {
                              const room = Math.max(0, MAX_POST_MEDIA - current.length);
                              const added: EditableMediaItem[] = files.slice(0, room).map((file) => ({
                                id: `new-${++editMediaSeqRef.current}-${file.name}`,
                                url: "",
                                name: file.name,
                                type: file.type.startsWith("video/") ? "video" : "image",
                                mediaId: null,
                                file,
                              }));
                              return [...current, ...added];
                            });
                            event.target.value = "";
                          }}
                        />
                        <Button
                          type="button"
                          size="sm"
                          variant="outline"
                          disabled={!!pending || editHydrating || editMedia.length >= MAX_POST_MEDIA}
                          onClick={() => editMediaInputRef.current?.click()}
                        >
                          <ImagePlus size={14} aria-hidden="true" />
                          <span>{t("post.editAddMedia")}</span>
                        </Button>
                      </div>
                      {editMedia.length > 0 && (
                        <ul className="m-0 grid list-none gap-1.5 p-0">
                          {editMedia.map((item, idx) => (
                            <li
                              key={item.id}
                              className="flex items-center justify-between gap-2 rounded-xl border border-[var(--border-subtle)] bg-[var(--surface-card)] px-2.5 py-1.5 text-xs"
                            >
                              <span className="truncate">{item.name}</span>
                              <Button
                                type="button"
                                size="sm"
                                variant="ghost"
                                data-remove-edit-media={idx}
                                aria-label={t("composer.removeAttachment")}
                                disabled={!!pending || editHydrating}
                                onClick={() => setEditMedia((current) => current.filter((_, i) => i !== idx))}
                              >
                                <X size={14} aria-hidden="true" />
                              </Button>
                            </li>
                          ))}
                        </ul>
                      )}
                    </div>
                  ) : (
                    <div className="grid gap-3">
                      <div className="grid gap-1.5">
                        <span className="text-xs font-semibold text-[var(--text-main)]">
                          {t("post.editScoreLabel")}
                        </span>
                        <div className="flex flex-wrap items-center gap-1" role="group" aria-label={t("post.editScoreLabel")}>
                          {[1, 2, 3, 4, 5].map((star) => (
                            <Button
                              key={star}
                              type="button"
                              size="sm"
                              variant={editScore === star ? "default" : "outline"}
                              data-edit-author-score={star}
                              aria-pressed={editScore === star}
                              disabled={!!pending || editHydrating}
                              className="h-8 rounded-full px-2.5 text-xs tabular-nums"
                              onClick={() => setEditScore(star)}
                            >
                              <Star size={12} aria-hidden="true" className={editScore !== null && star <= editScore ? "fill-current" : ""} />
                              {star}
                            </Button>
                          ))}
                        </div>
                      </div>

                      <DeepReviewSection
                        categoryId={editCategoryId}
                        rows={editAttributes}
                        onChange={setEditAttributes}
                        disabled={!!pending || editHydrating}
                        locale={locale}
                      />

                      <p className="m-0 text-xs text-[var(--text-sub)]" data-testid="edit-review-media-locked">
                        {t("post.editReviewMediaLocked")}
                      </p>
                    </div>
                  )}

                  <div className="flex justify-end gap-2">
                    <Button disabled={!!pending} type="button" variant="outline" onClick={() => setDialog(null)}>
                      {t("post.cancel")}
                    </Button>
                    <Button
                      type="submit"
                      data-testid="save-post-edit"
                      disabled={!!pending || editHydrating}
                    >
                      {t("post.editSave")}
                    </Button>
                  </div>
                </form>
              </div>
            ) : null
          ) : dialog === "delete" ? (
            <div className="grid gap-4">
              <p>{t("post.deleteDialogBody")}</p>
              <div className="flex justify-end gap-2">
                <Button disabled={!!pending} variant="outline" onClick={() => setDialog(null)}>
                  {t("post.cancel")}
                </Button>
                <Button
                  variant="destructive"
                  data-testid="delete-post-confirm"
                  disabled={!!pending}
                  onClick={async () => {
                    if (!(await runAction("delete", () => deletePost(post.id)))) return;
                    deleting.current = true;
                    setDialog(null);
                    setToast(locale === "en" ? "Post deleted" : "Đã xóa bài viết");
                    requestAnimationFrame(() =>
                      document.getElementById("mainContent")?.focus({ preventScroll: true }),
                    );
                  }}
                >
                  {t("post.deleteConfirm")}
                </Button>
              </div>
            </div>
          ) : dialog === "copy" ? (
            <>
              <p>{locale === "en" ? "Copy this link to open the post directly." : "Sao chép liên kết bên dưới để mở trực tiếp bài viết."}</p>
              <Input
                aria-label="Post link"
                readOnly
                value={typeof location === "undefined" ? "" : `${location.origin}/post/${post.id}`}
              />
            </>
          ) : (
            <form
              className="grid gap-4"
              onSubmit={async (e) => {
                e.preventDefault();
                const formData = new FormData(e.currentTarget);
                const reason = String(formData.get("reason"));
                if (!reason) return;
                if (
                  !(await runAction("report", () =>
                    reportPost(post.id, reason, String(formData.get("details") ?? "").trim().slice(0, 500)),
                  ))
                )
                  return;
                setDialog(null);
                setToast(locale === "en" ? "Report submitted" : "Đã gửi báo cáo");
              }}
            >
              <p>{locale === "en" ? "Send this report to the moderation team." : "Gửi báo cáo này đến đội ngũ kiểm duyệt."}</p>
              <label>
                {locale === "en" ? "Reason" : "Lý do"}
                <select name="reason" required disabled={!!pending}>
                  <option value="">{locale === "en" ? "Select a reason" : "Chọn lý do"}</option>
                  <option value="SPAM">Spam</option>
                  <option value="HARASSMENT">{locale === "en" ? "Harassment" : "Quấy rối"}</option>
                  <option value="HATE_SPEECH">{locale === "en" ? "Hate speech" : "Ngôn từ thù ghét"}</option>
                  <option value="NUDITY">{locale === "en" ? "Nudity" : "Nội dung nhạy cảm"}</option>
                  <option value="VIOLENCE">{locale === "en" ? "Violence" : "Bạo lực"}</option>
                  <option value="MISINFORMATION">{locale === "en" ? "Misinformation" : "Thông tin sai lệch"}</option>
                  <option value="OTHER">{locale === "en" ? "Other" : "Khác"}</option>
                </select>
              </label>
              <label>
                {locale === "en" ? "More details" : "Chi tiết thêm"}
                <textarea
                  name="details"
                  maxLength={500}
                  disabled={!!pending}
                  placeholder={locale === "en" ? "Optional context" : "Thông tin bổ sung (tùy chọn)"}
                />
              </label>
              <Button type="submit" disabled={!!pending} className="primary-btn">
                {t("post.reportSubmit")}
              </Button>
            </form>
          )}
        </DialogContent>
      </Dialog>
    </article>
  );
}
