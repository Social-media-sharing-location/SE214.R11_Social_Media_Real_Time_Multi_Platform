"use client";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { motion, useAnimationControls } from "motion/react";
import { Segmented, Tag } from "antd";
import { Coffee, Compass, MapPin, Plus, ShoppingBag, Users, UtensilsCrossed } from "lucide-react";
import { Button } from "./ui/button";
import { FeedForYouStrip } from "./feed-for-you-strip";
import { PostCard } from "./post-card";
import { useSocial } from "./social-provider";
import { useSpatialFocus } from "./app-shell";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import type { Post } from "@/lib/types";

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

export type CategoryFilter = "all" | "cafe" | "restaurant-food" | "fashion-store";

export function matchesCategory(
  post: Post,
  category: CategoryFilter,
  placesById?: Record<string, { primaryCategoryId?: string }>,
): boolean {
  if (category === "all") return true;
  const resolvedCategory = post.placeId ? placesById?.[post.placeId]?.primaryCategoryId : undefined;
  if (resolvedCategory) return resolvedCategory === category;
  const haystack = `${post.location ?? ""} ${post.text ?? ""}`.toLowerCase();
  if (category === "cafe") return /cà phê|cafe|coffee|trà|latte|matcha/.test(haystack);
  if (category === "restaurant-food") return /cơm|bún|phở|cháo|quán ăn|nhà hàng|food|restaurant|bánh|lẩu/.test(haystack);
  if (category === "fashion-store") {
    return /studio|lụa|thời trang|fashion|shop|boutique|(?:^|[\s,.;:!?()\-/"'])(?:áo|váy|quần|giày)(?=$|[\s,.;:!?()\-/"'])/.test(haystack);
  }
  return true;
}

function hasVisualMedia(post: Post): boolean {
  return Boolean(post.media?.some((m) => m.type === "image" || m.type === "video"));
}

function isFeaturedPost(post: Post, index: number): boolean {
  const media = hasVisualMedia(post);
  const longReview = post.postType === "REVIEW" && (post.text?.trim().length ?? 0) >= 90;
  const leadHighlight = index === 0 && (post.postType === "REVIEW" || media);
  return media || longReview || leadHighlight;
}

export function computeBentoSpans(posts: readonly Post[]): string[] {
  const spans: string[] = [];
  let i = 0;
  let pairIndex = 0;
  while (i < posts.length) {
    const cur = posts[i];
    if (isFeaturedPost(cur, i)) {
      spans.push("xl:col-span-12");
      i += 1;
      continue;
    }
    const next = posts[i + 1];
    if (!next || isFeaturedPost(next, i + 1)) {
      spans.push("xl:col-span-12");
      i += 1;
      continue;
    }
    const curHeavier =
      cur.postType === "REVIEW" && next.postType !== "REVIEW"
        ? true
        : next.postType === "REVIEW" && cur.postType !== "REVIEW"
          ? false
          : (cur.text?.length ?? 0) !== (next.text?.length ?? 0)
            ? (cur.text?.length ?? 0) > (next.text?.length ?? 0)
            : pairIndex % 2 === 0;
    if (curHeavier) {
      spans.push("xl:col-span-6 2xl:col-span-7", "xl:col-span-6 2xl:col-span-5");
    } else {
      spans.push("xl:col-span-6 2xl:col-span-5", "xl:col-span-6 2xl:col-span-7");
    }
    pairIndex += 1;
    i += 2;
  }
  return spans;
}

export function Feed() {
  const social = useSocial();
  const { t } = safeLocale(social);
  const { feedPosts: posts, friends = [], placesById = {}, loading, hasMoreFeed, loadMoreFeed, setToast } = social;
  const { activePlaceId, setActivePlaceId } = useSpatialFocus();
  const [loadingMore, setLoadingMore] = useState(false);
  const loadingMoreRef = useRef(false);
  const [filter, setFilter] = useState<"recents" | "friends" | "popular">("recents");
  const [category, setCategory] = useState<CategoryFilter>("all");
  const contentMotion = useAnimationControls();
  const previousFilter = useRef(filter);

  async function loadMore() {
    if (loadingMoreRef.current) return;
    loadingMoreRef.current = true;
    setLoadingMore(true);
    try {
      await loadMoreFeed();
    } catch (cause) {
      setToast(
        cause instanceof Error ? cause.message : t("shell.loadFailed"),
        true,
      );
    } finally {
      loadingMoreRef.current = false;
      setLoadingMore(false);
    }
  }

  useEffect(() => {
    if (previousFilter.current === filter) return;
    previousFilter.current = filter;
    void contentMotion.start({
      opacity: [0.96, 1],
      y: [4, 0],
      transition: { duration: 0.24, ease: [0.32, 0.72, 0, 1] },
    });
  }, [contentMotion, filter]);

  const byCategory = posts.filter((post) => matchesCategory(post, category, placesById));
  const list =
    filter === "popular"
      ? [...byCategory].sort((a, b) => b.likes - a.likes)
      : filter === "friends"
        ? byCategory.filter((post) => friends.includes(post.authorId || ""))
        : byCategory;

  const displayList = list;

  const filterTabs: readonly (readonly ["recents" | "friends" | "popular", CopyKey])[] = [
    ["recents", "feed.filterRecents"],
    ["friends", "feed.filterFriends"],
    ["popular", "feed.filterPopular"],
  ];

  const categoryTabs: readonly (readonly [CategoryFilter, CopyKey, typeof Compass])[] = [
    ["all", "feed.catAll", Compass],
    ["cafe", "feed.catCafe", Coffee],
    ["restaurant-food", "feed.catFood", UtensilsCrossed],
    ["fashion-store", "feed.catFashion", ShoppingBag],
  ];

  return (
    <section className="flex flex-col gap-4 min-w-0">
      <header className="flex flex-wrap items-center justify-between gap-3 min-w-0">
        <div className="flex items-center gap-2.5 min-w-0">
          <h1 className="feed-title font-editorial text-2xl sm:text-[26px] font-semibold tracking-[-0.02em] m-0" style={{ color: "var(--text-main)" }}>
            {t("feed.title")}
          </h1>
          <Tag
            variant="filled"
            style={{
              margin: 0,
              borderRadius: 999,
              fontSize: 11,
              fontWeight: 600,
              color: "var(--accent-ink)",
              backgroundColor: "var(--accent-soft)",
            }}
          >
            {t("feed.countSummary", { shown: displayList.length, total: posts.length })}
          </Tag>
        </div>

        <nav className="feed-filter-tabs" aria-label="Feed filters">
          <Segmented<"recents" | "friends" | "popular">
            shape="round"
            value={filter}
            onChange={(value) => setFilter(value)}
            options={filterTabs.map(([value, labelKey]) => ({
              value,
              label: <span data-filter={value}>{t(labelKey)}</span>,
            }))}
          />
        </nav>
      </header>

      {/* Category Filter via Ant Design Segmented */}
      <div className="overflow-x-auto no-scrollbar pb-0.5">
        <Segmented<CategoryFilter>
          shape="round"
          value={category}
          onChange={(value) => setCategory(value)}
          options={categoryTabs.map(([value, labelKey, CatIcon]) => ({
            value,
            label: (
              <span data-category={value} className="inline-flex items-center gap-1.5 py-0.5">
                <CatIcon size={13} aria-hidden="true" />
                <span>{t(labelKey)}</span>
              </span>
            ),
          }))}
        />
      </div>

      <FeedForYouStrip />

      <div id="feedStream" className="w-full min-w-0 flex flex-col gap-5">
        <motion.div
          id="dynamicPostsFeed"
          className="flex flex-col gap-5 min-w-0"
          animate={contentMotion}
        >
          {displayList.length ? (
            displayList.map((post, idx) => (
              <motion.div
                key={post.id}
                className="min-w-0 w-full"
                initial={{ opacity: 0, y: 12 }}
                animate={{ opacity: 1, y: 0 }}
                transition={{ duration: 0.28, delay: Math.min(idx * 0.04, 0.2), ease: [0.22, 1, 0.36, 1] }}
              >
                <PostCard
                  post={post}
                  isActive={Boolean(post.placeId && post.placeId === activePlaceId)}
                  onFocusPlace={setActivePlaceId}
                />
              </motion.div>
            ))
          ) : loading ? (
            <div
              role="status"
              aria-busy="true"
              data-testid="feed-loading-skeleton"
              className="flex flex-col gap-5 min-w-0"
            >
              <span className="sr-only">{t("feed.loading")}</span>
              {[0, 1, 2].map((idx) => (
                <div
                  key={idx}
                  aria-hidden="true"
                  className="rounded-2xl border p-5 flex flex-col gap-4"
                  style={{
                    backgroundColor: "var(--surface-card)",
                    borderColor: "var(--border-subtle)",
                  }}
                >
                  <div className="flex items-center justify-between gap-3">
                    <div className="flex items-center gap-3 min-w-0 flex-1">
                      <div
                        className="w-10 h-10 rounded-full shrink-0 animate-pulse motion-reduce:animate-none"
                        style={{ backgroundColor: "var(--surface-tray)" }}
                      />
                      <div className="flex flex-col gap-2 min-w-0 flex-1">
                        <div
                          className="h-3.5 w-36 rounded-full animate-pulse motion-reduce:animate-none"
                          style={{ backgroundColor: "var(--surface-tray)" }}
                        />
                        <div
                          className="h-3 w-24 rounded-full animate-pulse motion-reduce:animate-none"
                          style={{ backgroundColor: "var(--surface-subtle)" }}
                        />
                      </div>
                    </div>
                    <div
                      className="h-6 w-20 rounded-full shrink-0 animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--accent-soft)" }}
                    />
                  </div>
                  <div className="flex flex-col gap-2">
                    <div
                      className="h-3.5 w-11/12 rounded-full animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                    <div
                      className="h-3.5 w-4/5 rounded-full animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                  </div>
                  {idx !== 1 && (
                    <div
                      className="h-48 w-full rounded-xl animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                  )}
                  <div
                    className="flex items-center gap-3 pt-2 border-t"
                    style={{ borderColor: "var(--border-subtle)" }}
                  >
                    <div
                      className="h-7 w-16 rounded-full animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                    <div
                      className="h-7 w-20 rounded-full animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                    <div
                      className="h-7 w-16 rounded-full animate-pulse motion-reduce:animate-none"
                      style={{ backgroundColor: "var(--surface-subtle)" }}
                    />
                  </div>
                </div>
              ))}
            </div>
          ) : (
            <div className="bento-shell" data-feed-empty role="status">
              <div className="bento-core p-8 text-center flex flex-col items-center gap-3">
                <span
                  className="w-12 h-12 rounded-2xl inline-flex items-center justify-center"
                  style={{ backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" }}
                  aria-hidden="true"
                >
                  <MapPin size={22} />
                </span>
                <div className="space-y-1 max-w-md">
                  <h2 className="text-base font-bold m-0" style={{ color: "var(--text-main)" }}>
                    {t("feed.empty")}
                  </h2>
                  <p className="text-xs leading-relaxed m-0" style={{ color: "var(--text-sub)" }}>
                    Khám phá những quán cà phê, quán ăn hay cửa hàng quanh bạn, hoặc chia sẻ trải nghiệm đầu tiên cho bạn bè.
                  </p>
                </div>
                <div className="flex flex-wrap items-center justify-center gap-2 pt-1">
                  {(category !== "all" || filter !== "recents") ? (
                    <Button
                      type="button"
                      variant="outline"
                      className="rounded-xl h-10"
                      onClick={() => {
                        setCategory("all");
                        setFilter("recents");
                      }}
                    >
                      {t("feed.catAll")}
                    </Button>
                  ) : (
                    <>
                      <Link
                        href="/places"
                        className="inline-flex items-center gap-1.5 rounded-xl px-4 h-10 text-xs font-semibold no-underline"
                        style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                      >
                        <Compass size={14} aria-hidden="true" />
                        <span>{t("places.discoverCta")}</span>
                      </Link>
                      <Link
                        href="/proposals"
                        className="inline-flex items-center gap-1.5 rounded-xl px-4 h-10 text-xs font-semibold border no-underline"
                        style={{
                          backgroundColor: "var(--surface-card)",
                          borderColor: "var(--border-strong)",
                          color: "var(--text-main)",
                        }}
                      >
                        <Plus size={14} aria-hidden="true" />
                        <span>Đề xuất địa điểm</span>
                      </Link>
                      <Link
                        href="/friends/suggestions"
                        className="inline-flex items-center gap-1.5 rounded-xl px-4 h-10 text-xs font-semibold border no-underline"
                        style={{
                          backgroundColor: "var(--surface-card)",
                          borderColor: "var(--border-strong)",
                          color: "var(--text-main)",
                        }}
                      >
                        <Users size={14} aria-hidden="true" />
                        <span>Tìm bạn bè</span>
                      </Link>
                    </>
                  )}
                </div>
              </div>
            </div>
          )}
        </motion.div>

        {hasMoreFeed && (
          <Button
            variant="outline"
            className="self-center rounded-full px-5"
            disabled={loadingMore || loading}
            onClick={loadMore}
          >
            {loadingMore ? t("feed.loading") : t("feed.loadMore")}
          </Button>
        )}
      </div>
    </section>
  );
}
