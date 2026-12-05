"use client";

import Link from "next/link";
import { useEffect, useState, type ChangeEvent, type FormEvent } from "react";
import {
  BadgeCheck,
  ImagePlus,
  Mail,
  MapPin,
  Send,
  Store,
  UserCheck,
  UserPlus,
  Users,
  X,
} from "lucide-react";
import "@/app/pages/fanpage.css";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import type { PostDto } from "@/lib/backend";
import {
  createPagePost,
  followFanpage,
  getFanpage,
  getOfficialPlace,
  isFollowingFanpage,
  isManagedFanpage,
  listFanpageFollowers,
  listPagePosts,
  unfollowFanpage,
  uploadFanpageMedia,
} from "@/lib/fanpage-api";
import {
  FANPAGE_IMAGE_TYPES,
  isSafeMediaUrl,
  mapFanpageError,
  validateFanpageImageFile,
  type FanpageDto,
  type FanpageErrorContext,
  type PageFollowerDto,
} from "@/lib/fanpage-contract";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import { categoryLabel, type PlaceDetail } from "@/lib/place-contract";
import { FanpageAdminsPanel } from "./fanpage-admins-panel";
import { FanpageInfoPanel } from "./fanpage-info-panel";
import { FanpagePromotionsPanel } from "./fanpage-promotions-panel";
import { FanpageVerificationPanel } from "./fanpage-verification-panel";
import { SecureImage } from "./secure-media";
import { useSocial } from "./social-provider";

type DetailTab = "posts" | "promotions" | "info" | "verification" | "admins" | "followers";
type DetailError = { cause: unknown; context: FanpageErrorContext };

function formatFanpageTimestamp(value: string | null | undefined, locale: Locale): string {
  if (!value) return "";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString(locale === "en" ? "en-US" : "vi-VN");
}

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(
      social as { locale?: unknown; setLocale?: (next: Locale) => void },
    );
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) =>
      typeof translate === "function"
        ? translate(DEFAULT_LOCALE, key, params)
        : String(key),
  };
}

export function FanpageDetail({ id }: { id: string }) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const selfId = social?.self?.id ?? "";

  const [page, setPage] = useState<FanpageDto | null>(null);
  const [officialPlace, setOfficialPlace] = useState<PlaceDetail | null>(null);
  const [following, setFollowing] = useState(false);
  const [isManager, setIsManager] = useState(false);
  const [posts, setPosts] = useState<PostDto[]>([]);
  const [followers, setFollowers] = useState<PageFollowerDto[]>([]);
  const [activeTab, setActiveTab] = useState<DetailTab>("posts");
  const [loading, setLoading] = useState(true);
  const [errorCause, setErrorCause] = useState<DetailError | null>(null);
  const [followPending, setFollowPending] = useState(false);
  const [postContent, setPostContent] = useState("");
  const [postPrivacy, setPostPrivacy] = useState<"PUBLIC" | "FRIENDS">("PUBLIC");
  const [postMediaUrls, setPostMediaUrls] = useState<string[]>([]);
  const [postPending, setPostPending] = useState(false);
  const [postError, setPostError] = useState("");

  useEffect(() => {
    let alive = true;
    void (async () => {
      await Promise.resolve();
      if (!alive) return;
      setLoading(true);
      setErrorCause(null);
      try {
        const loadedPage = await getFanpage(id);
        if (!alive) return;
        setPage(loadedPage);

        const [followRes, managedRes, postsRes, followersRes, placeRes] =
          await Promise.allSettled([
            isFollowingFanpage(loadedPage.id),
            isManagedFanpage(loadedPage.id),
            listPagePosts(loadedPage.id, 0, 20),
            listFanpageFollowers(loadedPage.id, 0, 50),
            loadedPage.verified && loadedPage.officialPlaceId
              ? getOfficialPlace(loadedPage.officialPlaceId)
              : Promise.resolve(null),
          ]);

        if (!alive) return;
        if (followRes.status === "fulfilled") setFollowing(followRes.value);
        if (managedRes.status === "fulfilled") setIsManager(managedRes.value);
        if (postsRes.status === "fulfilled") setPosts(postsRes.value.content ?? []);
        if (followersRes.status === "fulfilled") {
          setFollowers(followersRes.value.content ?? []);
        }
        if (placeRes.status === "fulfilled") setOfficialPlace(placeRes.value);
      } catch (cause) {
        if (alive) setErrorCause({ cause, context: "general" });
      } finally {
        if (alive) setLoading(false);
      }
    })();
    return () => {
      alive = false;
    };
  }, [id]);

  const error = errorCause
    ? mapFanpageError(errorCause.cause, errorCause.context, locale)
    : "";

  if (loading) {
    return (
      <p
        role="status"
        className="text-xs px-3 py-2 rounded-full inline-flex"
        style={{
          backgroundColor: "var(--surface-subtle)",
          color: "var(--text-sub)",
        }}
      >
        {t("fanpage.loading")}
      </p>
    );
  }

  if (error || !page) {
    return (
      <div role="alert" className="fanpage-alert fanpage-wrap">
        {error || t("fanpage.notFound")}
      </div>
    );
  }

  const isOwner = Boolean(selfId) && page.ownerId === selfId;
  const canPost = isOwner || isManager;
  const isOfficial = Boolean(page.verified && page.officialPlaceId?.trim());

  async function handleToggleFollow() {
    if (!page || followPending) return;
    setFollowPending(true);
    setErrorCause(null);
    try {
      if (following) {
        await unfollowFanpage(page.id);
        setFollowing(false);
        setPage((prev) =>
          prev
            ? { ...prev, followerCount: Math.max(0, prev.followerCount - 1) }
            : prev,
        );
        setFollowers((prev) => prev.filter((item) => item.userId !== selfId));
      } else {
        const created = await followFanpage(page.id);
        setFollowing(true);
        setPage((prev) =>
          prev ? { ...prev, followerCount: prev.followerCount + 1 } : prev,
        );
        setFollowers((prev) => [
          created,
          ...prev.filter((item) => item.userId !== created.userId),
        ]);
      }
    } catch (cause) {
      setErrorCause({
        cause,
        context: following ? "unfollow_fanpage" : "follow_fanpage",
      });
    } finally {
      setFollowPending(false);
    }
  }

  async function handlePostImageSelect(event: ChangeEvent<HTMLInputElement>) {
    setPostError("");
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) return;
    const validation = validateFanpageImageFile(file, locale);
    if (validation) {
      setPostError(validation);
      return;
    }
    setPostPending(true);
    try {
      const uploaded = await uploadFanpageMedia(file, "PAGE");
      setPostMediaUrls((prev) => [...prev, uploaded.url]);
    } catch (cause) {
      setPostError(mapFanpageError(cause, "upload_media", locale));
    } finally {
      setPostPending(false);
    }
  }

  async function handleCreatePost(event: FormEvent) {
    event.preventDefault();
    if (!page) return;
    setPostError("");
    const trimmed = postContent.trim();
    if (!trimmed) {
      setPostError(
        locale === "en"
          ? "Post content cannot be empty."
          : "Nội dung bài viết không được để trống.",
      );
      return;
    }
    setPostPending(true);
    try {
      const created = await createPagePost({
        pageId: page.id,
        content: trimmed,
        privacy: postPrivacy,
        mediaUrls: postMediaUrls,
      });
      setPosts((prev) => [created, ...prev]);
      setPostContent("");
      setPostMediaUrls([]);
    } catch (cause) {
      setPostError(mapFanpageError(cause, "create_post", locale));
    } finally {
      setPostPending(false);
    }
  }

  const tabs: { id: DetailTab; label: string }[] = [
    { id: "posts", label: t("fanpage.tabPosts") },
    { id: "promotions", label: t("fanpage.tabPromotions") },
    { id: "info", label: t("fanpage.tabInfo") },
    { id: "verification", label: t("fanpage.tabVerification") },
    { id: "admins", label: t("fanpage.tabAdmins") },
    { id: "followers", label: t("fanpage.tabFollowers") },
  ];

  const initials = page.name.trim().slice(0, 2).toUpperCase() || "FP";

  return (
    <div className="flex flex-col gap-4 min-w-0">
      {/* Hero Bento Card */}
      <div className="bento-shell">
        <section className="bento-core p-4 sm:p-6 flex flex-col gap-4">
          <div className="flex flex-wrap items-start justify-between gap-4 min-w-0">
            <div className="flex items-start gap-3.5 min-w-0">
              {isSafeMediaUrl(page.avatarUrl) ? (
                <SecureImage
                  src={page.avatarUrl}
                  alt={page.name}
                  className="w-14 h-14 rounded-2xl object-cover shrink-0 border"
                  style={{ borderColor: "var(--border-subtle)" }}
                />
              ) : (
                <span
                  aria-hidden="true"
                  className="w-14 h-14 rounded-2xl flex items-center justify-center shrink-0 font-bold text-lg"
                  style={{
                    backgroundColor: "var(--accent-soft)",
                    color: "var(--accent-ink)",
                  }}
                >
                  {initials}
                </span>
              )}

              <div className="flex flex-col gap-1.5 min-w-0">
                <div className="flex flex-wrap items-center gap-2">
                  <h2
                    data-testid="fanpage-detail-name"
                    className="m-0 text-xl font-bold tracking-tight fanpage-wrap"
                    style={{ color: "var(--text-main)" }}
                  >
                    {page.name}
                  </h2>
                  {page.verified && page.officialPlaceId ? (
                    <Link
                      href={`/places/${encodeURIComponent(page.officialPlaceId)}`}
                      data-testid="fanpage-official-verified-link"
                      className="fanpage-status-pill no-underline"
                      data-status="VERIFIED"
                    >
                      <BadgeCheck size={13} aria-hidden="true" />
                      <span>{t("fanpage.officialBadge")}</span>
                    </Link>
                  ) : (
                    <span className="fanpage-status-pill" data-status="PENDING">
                      <Store size={12} aria-hidden="true" />
                      {t("fanpage.unverifiedBadge")}
                    </span>
                  )}
                </div>

                <div className="flex flex-wrap items-center gap-3 text-xs" style={{ color: "var(--text-sub)" }}>
                  {page.category && (
                    <span className="font-semibold">
                      {categoryLabel(page.category)}
                    </span>
                  )}
                  <span
                    data-testid="fanpage-follower-count"
                    className="inline-flex items-center gap-1 font-semibold tabular-nums"
                  >
                    <Users size={13} aria-hidden="true" />
                    {t("fanpage.followersCount", { count: page.followerCount })}
                  </span>
                  {page.verified && page.officialPlaceId && (
                    <Link
                      href={`/places/${encodeURIComponent(page.officialPlaceId)}`}
                      className="inline-flex items-center gap-1 font-semibold no-underline hover:underline"
                      style={{ color: "var(--accent-ink)" }}
                    >
                      <MapPin size={12} aria-hidden="true" />
                      {officialPlace?.name ?? page.officialPlaceId}
                    </Link>
                  )}
                </div>
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2 shrink-0">
              {page.verified && page.officialPlaceId && canPost && (
                <Link
                  href={`/places/${encodeURIComponent(page.officialPlaceId)}?actingFanpageId=${encodeURIComponent(page.id)}`}
                  data-testid="fanpage-goto-branch-reviews"
                  className="inline-flex items-center gap-1.5 rounded-full px-3.5 py-2 text-xs font-semibold border transition-colors"
                  style={{
                    borderColor: "var(--border-accent)",
                    backgroundColor: "var(--accent-soft)",
                    color: "var(--accent-ink)",
                  }}
                >
                  {t("fanpage.gotoBranchReviews")}
                </Link>
              )}

              {canPost && isOfficial && (
                <Link
                  href={`/messages?fanpage=${encodeURIComponent(page.id)}`}
                  data-testid="fanpage-inbox-link"
                  className="inline-flex items-center gap-1.5 rounded-full px-3.5 py-2 text-xs font-semibold border no-underline shrink-0"
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    borderColor: "var(--border-accent)",
                    color: "var(--accent-ink)",
                  }}
                >
                  <Mail size={14} aria-hidden="true" />
                  <span>{t("fanpage.openInbox")}</span>
                </Link>
              )}
              <Button
                type="button"
                data-testid="fanpage-follow-toggle"
                className="rounded-full shrink-0"
                disabled={followPending}
                variant={following ? "outline" : "default"}
                onClick={() => void handleToggleFollow()}
                style={
                  following
                    ? {
                        borderColor: "var(--border-accent)",
                        color: "var(--accent-ink)",
                      }
                    : {
                        backgroundColor: "var(--accent)",
                        color: "var(--accent-fg)",
                      }
                }
              >
                {following ? (
                  <UserCheck size={14} aria-hidden="true" />
                ) : (
                  <UserPlus size={14} aria-hidden="true" />
                )}
                <span>
                  {following ? t("fanpage.following") : t("fanpage.follow")}
                </span>
              </Button>
            </div>
          </div>

          {page.description && (
            <p
              className="m-0 text-sm fanpage-wrap"
              style={{ color: "var(--text-sub)" }}
            >
              {page.description}
            </p>
          )}

          {/* Semantic 5-Tab Bar */}
          <div
            role="tablist"
            aria-label={page.name}
            className="fanpage-tabs pt-2 border-t"
            style={{ borderColor: "var(--border-subtle)" }}
          >
            {tabs.map((tab) => (
              <button
                key={tab.id}
                type="button"
                role="tab"
                data-tab={tab.id}
                aria-selected={activeTab === tab.id}
                className="fanpage-tab-btn"
                onClick={() => setActiveTab(tab.id)}
              >
                {tab.label}
              </button>
            ))}
          </div>
        </section>
      </div>

      {/* Active Tab Content */}
      {activeTab === "posts" && (
        <div className="flex flex-col gap-4 min-w-0">
          {canPost && (
            <div className="bento-shell">
              <form
                data-form="fanpage-post"
                onSubmit={handleCreatePost}
                className="bento-core p-4 sm:p-5 flex flex-col gap-3"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <label
                    htmlFor="fanpage-post-content"
                    className="text-sm font-bold"
                    style={{ color: "var(--text-main)" }}
                  >
                    {t("fanpage.postComposerTitle")}
                  </label>
                  <select
                    aria-label={t("composer.privacyLabel")}
                    value={postPrivacy}
                    onChange={(event) =>
                      setPostPrivacy(event.target.value as "PUBLIC" | "FRIENDS")
                    }
                    className="fanpage-select !w-auto text-xs"
                    disabled={postPending}
                  >
                    <option value="PUBLIC">{t("composer.privacyPublic")}</option>
                    <option value="FRIENDS">{t("composer.privacyFriends")}</option>
                  </select>
                </div>

                {postError && (
                  <div role="alert" className="fanpage-alert fanpage-wrap">
                    {postError}
                  </div>
                )}

                <Textarea
                  id="fanpage-post-content"
                  data-testid="fanpage-post-textarea"
                  value={postContent}
                  onChange={(event) => setPostContent(event.target.value)}
                  placeholder={t("fanpage.postPlaceholder")}
                  rows={3}
                  className="fanpage-textarea"
                  disabled={postPending}
                />

                {postMediaUrls.length > 0 && (
                  <div className="fanpage-evidence-grid">
                    {postMediaUrls.map((url, index) => (
                      <div key={`${url}-${index}`} className="relative">
                        <SecureImage
                          src={url}
                          alt={page.name}
                          className="w-full h-24 object-cover rounded-xl block"
                        />
                        <button
                          type="button"
                          data-testid={`fanpage-post-media-remove-${index}`}
                          aria-label={t("fanpage.verifyEvidenceRemove")}
                          disabled={postPending}
                          onClick={() =>
                            setPostMediaUrls((prev) => prev.filter((_, idx) => idx !== index))
                          }
                          className="absolute top-1.5 right-1.5 inline-flex items-center justify-center size-6 rounded-full border cursor-pointer"
                          style={{
                            backgroundColor: "var(--surface-card)",
                            borderColor: "var(--border-subtle)",
                            color: "var(--danger)",
                          }}
                        >
                          <X size={12} aria-hidden="true" />
                        </button>
                      </div>
                    ))}
                  </div>
                )}

                <div className="flex flex-wrap items-center justify-between gap-2">
                  <label
                    htmlFor="fanpage-post-image"
                    className="inline-flex items-center gap-1.5 text-xs font-semibold cursor-pointer px-3 py-1.5 rounded-full border"
                    style={{
                      backgroundColor: "var(--surface-subtle)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-main)",
                    }}
                  >
                    <ImagePlus size={14} aria-hidden="true" />
                    <span>{t("fanpage.postAddImage")}</span>
                    <input
                      id="fanpage-post-image"
                      type="file"
                      accept={FANPAGE_IMAGE_TYPES.join(",")}
                      onChange={(event) => void handlePostImageSelect(event)}
                      className="sr-only"
                      disabled={postPending}
                    />
                  </label>

                  <Button
                    type="submit"
                    data-testid="fanpage-post-submit"
                    className="rounded-full"
                    disabled={postPending}
                    style={{
                      backgroundColor: "var(--accent)",
                      color: "var(--accent-fg)",
                    }}
                  >
                    <Send size={14} aria-hidden="true" />
                    <span>
                      {postPending
                        ? t("fanpage.postPublishing")
                        : t("fanpage.postPublish")}
                    </span>
                  </Button>
                </div>
              </form>
            </div>
          )}

          {posts.length === 0 ? (
            <div className="bento-shell">
              <div
                className="bento-core p-6 text-center text-sm"
                style={{ color: "var(--text-sub)" }}
              >
                {t("fanpage.postEmpty")}
              </div>
            </div>
          ) : (
            <div className="flex flex-col gap-3 min-w-0">
              {posts.map((post) => {
                const postId = post.id || post.postId || "";
                const rawPostTime = post.createdAt || post.publishedAt || "";
                const safeMedia = (post.mediaUrls ?? []).filter((url) =>
                  isSafeMediaUrl(url),
                );
                return (
                  <div key={postId} className="bento-shell">
                    <article
                      data-testid="fanpage-post-card"
                      className="bento-core p-4 flex flex-col gap-3"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2 text-xs" style={{ color: "var(--text-sub)" }}>
                        <span className="font-bold" style={{ color: "var(--text-main)" }}>
                          {page.name}
                        </span>
                        {rawPostTime && (
                          <time dateTime={rawPostTime} className="tabular-nums">
                            {formatFanpageTimestamp(rawPostTime, locale)}
                          </time>
                        )}
                      </div>
                      {post.content && (
                        <p className="m-0 text-sm whitespace-pre-wrap fanpage-wrap">
                          {post.content}
                        </p>
                      )}
                      {safeMedia.length > 0 && (
                        <div className="fanpage-evidence-grid">
                          {safeMedia.map((url) => (
                            <SecureImage
                              key={url}
                              src={url}
                              alt={page.name}
                              className="w-full max-h-64 object-cover rounded-xl block"
                            />
                          ))}
                        </div>
                      )}
                      {postId && (
                        <div>
                          <Link
                            href={`/post/${encodeURIComponent(postId)}`}
                            className="text-xs font-semibold no-underline hover:underline"
                            style={{ color: "var(--accent-ink)" }}
                          >
                            {t("fanpage.postOpen")}
                          </Link>
                        </div>
                      )}
                    </article>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      )}

      {activeTab === "promotions" && (
        <FanpagePromotionsPanel
          page={page}
          officialPlace={officialPlace}
          isOwner={isOwner}
          isManager={isManager}
          onOpenVerification={() => setActiveTab("verification")}
        />
      )}

      {activeTab === "info" && (
        <FanpageInfoPanel
          page={page}
          officialPlace={officialPlace}
          isOwner={isOwner}
          isManager={isManager}
        />
      )}

      {activeTab === "verification" && (
        <FanpageVerificationPanel page={page} isOwner={isOwner} />
      )}

      {activeTab === "admins" && (
        <FanpageAdminsPanel
          page={page}
          isOwner={isOwner}
          isManager={isManager}
          onPageUpdated={setPage}
          onSelfLeft={() => setIsManager(false)}
        />
      )}

      {activeTab === "followers" && (
        <div className="bento-shell">
          <section className="bento-core p-4 sm:p-5 flex flex-col gap-3">
            <h3
              className="m-0 text-sm font-bold uppercase tracking-wide"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.tabFollowers")} ({followers.length})
            </h3>
            {followers.length === 0 ? (
              <p className="m-0 text-sm" style={{ color: "var(--text-sub)" }}>
                {t("fanpage.followersEmpty")}
              </p>
            ) : (
              <ul className="m-0 p-0 list-none flex flex-col gap-2">
                {followers.map((follower) => (
                  <li
                    key={follower.id}
                    className="rounded-2xl border p-3 flex flex-wrap items-center justify-between gap-2 text-sm min-w-0"
                    style={{
                      backgroundColor: "var(--surface-subtle)",
                      borderColor: "var(--border-subtle)",
                    }}
                  >
                    <Link
                      href={`/profile/${encodeURIComponent(follower.userId)}`}
                      className="font-semibold no-underline hover:underline fanpage-wrap tabular-nums"
                      style={{ color: "var(--text-main)" }}
                    >
                      {follower.userId}
                    </Link>
                    {follower.createdAt && (
                      <time
                        dateTime={follower.createdAt}
                        className="text-xs tabular-nums"
                        style={{ color: "var(--text-sub)" }}
                      >
                        {formatFanpageTimestamp(follower.createdAt, locale)}
                      </time>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>
      )}
    </div>
  );
}
