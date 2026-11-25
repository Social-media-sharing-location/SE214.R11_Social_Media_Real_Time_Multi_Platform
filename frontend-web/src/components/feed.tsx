"use client";
import { useEffect, useRef, useState } from "react";
import { motion, useAnimationControls } from "motion/react";
import { Button } from "./ui/button";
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
  const spans = computeBentoSpans(displayList);

  const filterTabs: readonly (readonly ["recents" | "friends" | "popular", CopyKey])[] = [
    ["recents", "feed.filterRecents"],
    ["friends", "feed.filterFriends"],
    ["popular", "feed.filterPopular"],
  ];

  const categoryTabs: readonly (readonly [CategoryFilter, CopyKey])[] = [
    ["all", "feed.catAll"],
    ["cafe", "feed.catCafe"],
    ["restaurant-food", "feed.catFood"],
    ["fashion-store", "feed.catFashion"],
  ];

  return (
    <section className="flex flex-col gap-4 min-w-0">
      <header className="flex flex-wrap items-center justify-between gap-2.5 px-0.5 min-w-0">
        <div className="flex items-center gap-2 min-w-0">
          <h1 className="feed-title text-lg sm:text-xl font-bold tracking-tight m-0" style={{ color: "var(--text-main)" }}>
            {t("feed.title")}
          </h1>
          <span className="text-xs tabular-nums" style={{ color: "var(--text-sub)" }}>
            {t("feed.countSummary", { shown: displayList.length, total: posts.length })}
          </span>
        </div>

        <nav className="feed-filter-tabs flex items-center gap-1 rounded-full p-1 border" style={{ backgroundColor: "var(--surface-card)", borderColor: "var(--border-subtle)" }} aria-label="Feed filters">
          {filterTabs.map(([value, labelKey]) => {
            const active = filter === value;
            return (
              <Button
                key={value}
                variant="ghost"
                className={`filter-tab rounded-full px-3 h-7 text-xs font-semibold ${active ? "active" : ""}`}
                data-filter={value}
                aria-pressed={active}
                style={{
                  backgroundColor: active ? "var(--accent)" : "transparent",
                  color: active ? "var(--accent-fg)" : "var(--text-sub)",
                }}
                onClick={() => setFilter(value)}
              >
                {t(labelKey)}
              </Button>
            );
          })}
        </nav>
      </header>

      {/* Category Pills */}
      <div className="flex items-center gap-1.5 overflow-x-auto no-scrollbar pb-0.5">
        {categoryTabs.map(([value, labelKey]) => {
          const active = category === value;
          return (
            <button
              key={value}
              type="button"
              data-category={value}
              aria-pressed={active}
              onClick={() => setCategory(value)}
              className="shrink-0 rounded-full px-3 py-1 text-xs font-semibold border cursor-pointer"
              style={{
                backgroundColor: active ? "var(--accent-soft)" : "var(--surface-card)",
                borderColor: active ? "var(--border-accent)" : "var(--border-subtle)",
                color: active ? "var(--accent-ink)" : "var(--text-sub)",
              }}
            >
              {t(labelKey)}
            </button>
          );
        })}
      </div>

      <div id="feedStream" className="w-full min-w-0 flex flex-col gap-4">
        <motion.div
          id="dynamicPostsFeed"
          className="grid grid-cols-1 xl:grid-cols-12 gap-4 items-stretch min-w-0"
          style={{ display: "grid" }}
          animate={contentMotion}
        >
          {displayList.length ? (
            displayList.map((post, idx) => (
              <div key={post.id} className={`min-w-0 flex ${spans[idx] ?? "xl:col-span-12"}`}>
                <PostCard
                  post={post}
                  isActive={Boolean(post.placeId && post.placeId === activePlaceId)}
                  onFocusPlace={setActivePlaceId}
                />
              </div>
            ))
          ) : (
            <div
              className="xl:col-span-12 bento-shell"
              data-feed-empty
              role="status"
            >
              <div className="bento-core p-8 text-center flex flex-col items-center gap-2">
                <span className="text-2xl" aria-hidden="true" style={{ color: "var(--accent)" }}>
                  ✳
                </span>
                <h2 className="text-base font-bold m-0" style={{ color: "var(--text-main)" }}>
                  {loading ? t("feed.loading") : t("feed.empty")}
                </h2>
                {(category !== "all" || filter !== "recents") && (
                  <Button
                    type="button"
                    variant="outline"
                    className="rounded-full mt-2"
                    onClick={() => {
                      setCategory("all");
                      setFilter("recents");
                    }}
                  >
                    {t("feed.catAll")}
                  </Button>
                )}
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
