"use client";

import Link from "next/link";
import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { ExternalLink, MapPin, Star } from "lucide-react";
import { api, ApiError, SessionChangedError } from "@/lib/api-client";
import { useSocial } from "@/components/social-provider";
import { PlaceMap } from "@/components/place-map";
import { SecureImage } from "@/components/secure-media";
import { Button } from "@/components/ui/button";
import {
  buildGoogleMapsDirectionsUrl,
  businessStatusLabel,
  categoryLabel,
  formatCoordinate,
  parsePlaceDetail,
  parsePlacePostPage,
  parsePlaceRating,
  type PlaceDetail as PlaceDetailData,
  type PlacePostPage,
  type PlacePostRead,
  type PlaceRating,
} from "@/lib/place-contract";
import { canPostToTarget } from "@/lib/place-post-contract";

type PrimaryState =
  | { key: string; status: "loading" }
  | { key: string; status: "not_found" }
  | { key: string; status: "error"; message: string }
  | { key: string; status: "ready"; data: PlaceDetailData };

type SubSectionState<T> =
  | { key: string; status: "loading" }
  | { key: string; status: "unavailable" }
  | { key: string; status: "error"; message: string }
  | { key: string; status: "ready"; data: T };

function formatPublishedAt(value?: string): string | null {
  if (!value) return null;
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString("vi-VN");
}

function isAbortError(error: unknown): boolean {
  return error instanceof Error && error.name === "AbortError";
}

function renderPlacePostCard(post: PlacePostRead, authenticated: boolean) {
  if (post.accessMode === "ANONYMOUS_READ_ONLY") {
    return (
      <article key={post.postId} className="space-y-2 rounded-lg border border-border bg-card p-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <span className="font-medium text-foreground">{post.authorDisplay}</span>
          <span className="rounded-full bg-secondary px-2.5 py-0.5 text-xs text-muted-foreground">
            Chỉ đọc · Bạn bè
          </span>
        </div>
        {post.content && <p className="whitespace-pre-wrap text-sm text-foreground">{post.content}</p>}
      </article>
    );
  }

  const canViewAuthor = post.permissions.canViewAuthor;
  const authorLabel = canViewAuthor
    ? post.author.displayName || post.author.id
    : "Người dùng ẩn danh";
  const publishedLabel = formatPublishedAt(post.publishedAt);
  const visibleMedia = (post.mediaUrls ?? []).filter(url =>
    url.startsWith("/api/media/") ? authenticated : /^https?:\/\//.test(url),
  );

  return (
    <article key={post.postId} className="space-y-3 rounded-lg border border-border bg-card p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          {authenticated && canViewAuthor ? (
            <Link
              href={`/profile/${encodeURIComponent(post.author.id)}`}
              className="font-medium text-foreground hover:underline"
            >
              {authorLabel}
            </Link>
          ) : (
            <span className="font-medium text-foreground">{authorLabel}</span>
          )}
          <span className="rounded-full bg-secondary px-2.5 py-0.5 text-xs font-medium text-foreground">
            {post.postType === "REVIEW" ? "Đánh giá" : "Chia sẻ"}
          </span>
          {post.postType === "REVIEW" && post.review && (
            <span className="inline-flex items-center gap-1 rounded-full bg-primary/10 px-2.5 py-0.5 text-xs font-semibold text-primary">
              <Star size={12} aria-hidden="true" />
              {post.review.authorScore}/5
            </span>
          )}
          <span className="rounded-full border border-border px-2 py-0.5 text-xs text-muted-foreground">
            {post.visibility === "PUBLIC" ? "Công khai" : "Bạn bè"}
          </span>
        </div>
        {publishedLabel && (
          <time dateTime={post.publishedAt} className="text-xs text-muted-foreground">
            {publishedLabel}
          </time>
        )}
      </div>

      {post.content && <p className="whitespace-pre-wrap text-sm text-foreground">{post.content}</p>}

      {visibleMedia.length > 0 && (
        <div className="grid grid-cols-2 gap-2 sm:grid-cols-3">
          {visibleMedia.map((url, index) =>
            url.startsWith("/api/media/") ? (
              <SecureImage
                key={`${post.postId}-media-${index}`}
                src={url}
                alt={`Ảnh bài viết của ${authorLabel}`}
                className="h-36 w-full rounded-md border border-border object-cover"
              />
            ) : (
              <img
                key={`${post.postId}-media-${index}`}
                src={url}
                alt={`Ảnh bài viết của ${authorLabel}`}
                className="h-36 w-full rounded-md border border-border object-cover"
              />
            ),
          )}
        </div>
      )}

      {authenticated && (
        <div>
          <Link
            href={`/post/${encodeURIComponent(post.postId)}`}
            className="text-sm font-medium text-primary hover:underline"
          >
            Xem chi tiết
          </Link>
        </div>
      )}
    </article>
  );
}

const subscribeVersion = (listener: () => void) => api.subscribe(listener);
const getVersionSnapshot = () => api.getVersion();
const getServerVersionSnapshot = () => -1;

export function PlaceDetail({ id }: { id: string }) {
  const { session, openComposerForPlace } = useSocial();
  const authenticated = Boolean(session);
  const version = useSyncExternalStore(
    subscribeVersion,
    getVersionSnapshot,
    getServerVersionSnapshot,
  );
  const sessionKey = `${session?.accountId ?? "guest"}:${version}`;
  const requestSeq = useRef(0);
  const ratingSeq = useRef(0);
  const postsSeq = useRef(0);

  const [primaryReload, setPrimaryReload] = useState(0);
  const [ratingReload, setRatingReload] = useState(0);
  const [postsReload, setPostsReload] = useState(0);

  const primaryKey = `${id}:${sessionKey}:${primaryReload}`;
  const ratingKey = `${id}:${sessionKey}:${ratingReload}`;
  const postsKey = `${id}:${sessionKey}:${postsReload}`;

  const [rawPlaceState, setPlaceState] = useState<PrimaryState | null>(null);
  const [rawRatingState, setRatingState] = useState<SubSectionState<PlaceRating> | null>(null);
  const [rawPostsState, setPostsState] = useState<SubSectionState<PlacePostPage> | null>(null);

  const placeState: PrimaryState =
    rawPlaceState && rawPlaceState.key === primaryKey
      ? rawPlaceState
      : { key: primaryKey, status: "loading" };
  const ratingState: SubSectionState<PlaceRating> =
    rawRatingState && rawRatingState.key === ratingKey
      ? rawRatingState
      : { key: ratingKey, status: "loading" };
  const postsState: SubSectionState<PlacePostPage> =
    rawPostsState && rawPostsState.key === postsKey
      ? rawPostsState
      : { key: postsKey, status: "loading" };

  useEffect(() => {
    let active = true;
    const seq = ++requestSeq.current;
    const epoch = api.getVersion();
    const controller = typeof AbortController === "function" ? new AbortController() : null;
    const encodedId = encodeURIComponent(id);

    void api
      .request<unknown>(
        `/api/places/${encodedId}`,
        controller
          ? { signal: controller.signal, anonymous: !authenticated }
          : { anonymous: !authenticated },
      )
      .then(raw => {
        if (!active || seq !== requestSeq.current || epoch !== api.getVersion()) return;
        const parsed = parsePlaceDetail(raw);
        if (!parsed || parsed.id !== id) {
          setPlaceState({ key: primaryKey, status: "error", message: "Dữ liệu địa điểm từ máy chủ không hợp lệ." });
          return;
        }
        setPlaceState({ key: primaryKey, status: "ready", data: parsed });
      })
      .catch(error => {
        if (!active || seq !== requestSeq.current || epoch !== api.getVersion()) return;
        if (error instanceof SessionChangedError || isAbortError(error)) return;
        if (error instanceof ApiError && error.status === 404) {
          setPlaceState({ key: primaryKey, status: "not_found" });
          return;
        }
        setPlaceState({
          key: primaryKey,
          status: "error",
          message: error instanceof Error ? error.message : "Không thể tải thông tin địa điểm.",
        });
      });

    return () => {
      active = false;
      controller?.abort();
    };
  }, [id, primaryKey, authenticated]);

  useEffect(() => {
    let active = true;
    const seq = ++ratingSeq.current;
    const epoch = api.getVersion();
    const controller = typeof AbortController === "function" ? new AbortController() : null;
    const encodedId = encodeURIComponent(id);

    void api
      .request<unknown>(
        `/api/places/${encodedId}/rating`,
        controller
          ? { signal: controller.signal, anonymous: !authenticated }
          : { anonymous: !authenticated },
      )
      .then(raw => {
        if (!active || seq !== ratingSeq.current || epoch !== api.getVersion()) return;
        const parsed = parsePlaceRating(raw);
        if (!parsed || parsed.placeId !== id) {
          setRatingState({ key: ratingKey, status: "error", message: "Dữ liệu điểm đánh giá không hợp lệ." });
          return;
        }
        setRatingState({ key: ratingKey, status: "ready", data: parsed });
      })
      .catch(error => {
        if (!active || seq !== ratingSeq.current || epoch !== api.getVersion()) return;
        if (error instanceof SessionChangedError || isAbortError(error)) return;
        if (
          error instanceof ApiError &&
          (error.status === 404 || error.status === 501 || (!authenticated && error.status === 401))
        ) {
          setRatingState({ key: ratingKey, status: "unavailable" });
          return;
        }
        setRatingState({
          key: ratingKey,
          status: "error",
          message: error instanceof Error ? error.message : "Không thể tải điểm đánh giá.",
        });
      });

    return () => {
      active = false;
      controller?.abort();
    };
  }, [id, ratingKey, authenticated]);

  useEffect(() => {
    let active = true;
    const seq = ++postsSeq.current;
    const epoch = api.getVersion();
    const controller = typeof AbortController === "function" ? new AbortController() : null;
    const encodedId = encodeURIComponent(id);

    void api
      .request<unknown>(
        `/api/places/${encodedId}/posts?page=0&size=20`,
        controller
          ? { signal: controller.signal, anonymous: !authenticated }
          : { anonymous: !authenticated },
      )
      .then(raw => {
        if (!active || seq !== postsSeq.current || epoch !== api.getVersion()) return;
        const parsed = parsePlacePostPage(raw);
        if (!parsed || parsed.content.some(item => item.placeId !== id)) {
          setPostsState({ key: postsKey, status: "error", message: "Dữ liệu bài viết tại địa điểm không hợp lệ." });
          return;
        }
        setPostsState({ key: postsKey, status: "ready", data: parsed });
      })
      .catch(error => {
        if (!active || seq !== postsSeq.current || epoch !== api.getVersion()) return;
        if (error instanceof SessionChangedError || isAbortError(error)) return;
        if (
          error instanceof ApiError &&
          (error.status === 404 || error.status === 501 || (!authenticated && error.status === 401))
        ) {
          setPostsState({ key: postsKey, status: "unavailable" });
          return;
        }
        setPostsState({
          key: postsKey,
          status: "error",
          message: error instanceof Error ? error.message : "Không thể tải bài viết tại địa điểm.",
        });
      });

    return () => {
      active = false;
      controller?.abort();
    };
  }, [id, postsKey, authenticated]);

  if (placeState.status === "loading") {
    return (
      <section className="empty-state" role="status">
        Đang tải thông tin địa điểm…
      </section>
    );
  }

  if (placeState.status === "not_found") {
    return (
      <section className="empty-state" role="status">
        <p>Không tìm thấy địa điểm.</p>
      </section>
    );
  }

  if (placeState.status === "error") {
    return (
      <section className="empty-state space-y-3" role="alert">
        <p>{placeState.message}</p>
        <Button
          type="button"
          variant="outline"
          onClick={() => {
            setPrimaryReload(c => c + 1);
            if (ratingState.status === "error") setRatingReload(c => c + 1);
            if (postsState.status === "error") setPostsReload(c => c + 1);
          }}
        >
          Thử tải lại
        </Button>
      </section>
    );
  }

  const place = placeState.data;
  const hasCoords = place.location.latitude !== null && place.location.longitude !== null;
  const mapPoint = hasCoords
    ? { latitude: place.location.latitude as number, longitude: place.location.longitude as number }
    : null;
  const directionsUrl = buildGoogleMapsDirectionsUrl(place.location.latitude, place.location.longitude);
  const canWriteHere = canPostToTarget({ kind: "place", place }, "SHARE").allowed;

  return (
    <div className="space-y-6 pb-8">
      <section className="space-y-3 rounded-xl border border-border bg-card p-5" aria-label="Thông tin địa điểm">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-2">
            <h2 className="text-2xl font-bold tracking-tight text-foreground">{place.name}</h2>
            <div className="flex flex-wrap items-center gap-2">
              <span className="rounded-full bg-primary/10 px-3 py-0.5 text-xs font-medium text-primary">
                {categoryLabel(place.primaryCategoryId)}
              </span>
              {place.secondaryCategoryIds.map(categoryId => (
                <span
                  key={categoryId}
                  className="rounded-full bg-secondary px-3 py-0.5 text-xs text-muted-foreground"
                >
                  {categoryLabel(categoryId)}
                </span>
              ))}
              <span className="rounded-full border border-border px-3 py-0.5 text-xs font-medium text-foreground">
                {businessStatusLabel(place.businessStatus)}
              </span>
            </div>
          </div>

          <div className="rounded-lg border border-border bg-secondary/20 px-3 py-2 text-sm">
            {ratingState.status === "ready" && (
              <p className="inline-flex items-center gap-1.5 font-medium text-foreground">
                <Star size={15} aria-hidden="true" />
                <span>
                  {ratingState.data.rating !== null
                    ? `${ratingState.data.rating.toFixed(1)} / 5 (${ratingState.data.nReview} đánh giá)`
                    : "Chưa có đánh giá"}
                </span>
              </p>
            )}
            {ratingState.status === "loading" && (
              <p role="status" className="text-muted-foreground">Đang tải điểm đánh giá…</p>
            )}
            {ratingState.status === "unavailable" && (
              <p className="text-muted-foreground">Chưa có dữ liệu điểm đánh giá</p>
            )}
            {ratingState.status === "error" && (
              <div role="alert" className="space-y-1.5">
                <p className="text-destructive">{ratingState.message}</p>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  onClick={() => setRatingReload(c => c + 1)}
                >
                  Thử tải lại
                </Button>
              </div>
            )}
          </div>
        </div>
      </section>

      <section className="space-y-4 rounded-xl border border-border bg-card p-5" aria-label="Vị trí và chỉ đường">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="space-y-1">
            <h3 className="text-base font-semibold text-foreground">Vị trí</h3>
            <p className="flex items-start gap-2 text-sm text-foreground">
              <MapPin size={16} className="mt-0.5 shrink-0 text-muted-foreground" aria-hidden="true" />
              <span>{place.location.address}</span>
            </p>
            {hasCoords && (
              <p className="text-xs text-muted-foreground">
                Tọa độ: {formatCoordinate(place.location.latitude as number)},{" "}
                {formatCoordinate(place.location.longitude as number)}
              </p>
            )}
          </div>

          {authenticated && canWriteHere && (
            <Button
              type="button"
              id="placeWritePostBtn"
              className="h-auto"
              onClick={() => openComposerForPlace(place)}
            >
              Viết bài tại địa điểm này
            </Button>
          )}
          {directionsUrl && (
            <a
              href={directionsUrl}
              target="_blank"
              rel="noopener noreferrer"
              data-testid="place-directions-link"
              className="inline-flex items-center gap-1.5 rounded-md bg-primary px-3.5 py-2 text-sm font-medium text-primary-foreground hover:opacity-90"
            >
              <span>Chỉ đường</span>
              <ExternalLink size={14} aria-hidden="true" />
            </a>
          )}
        </div>

        <PlaceMap key={place.id} point={mapPoint} placeName={place.name} />
      </section>

      <section className="space-y-3" aria-label="Bài viết và đánh giá">
        <h3 className="text-base font-semibold text-foreground">Bài viết &amp; Đánh giá</h3>
        {postsState.status === "loading" && (
          <p role="status" className="text-sm text-muted-foreground">
            Đang tải bài viết…
          </p>
        )}
        {postsState.status === "unavailable" && (
          <p className="text-sm text-muted-foreground">
            Chưa có bài viết nào tại địa điểm này.
          </p>
        )}
        {postsState.status === "error" && (
          <div role="alert" className="space-y-2 rounded-lg border border-border bg-card p-4">
            <p className="text-sm text-destructive">{postsState.message}</p>
            <Button type="button" variant="outline" size="sm" onClick={() => setPostsReload(c => c + 1)}>
              Thử tải lại
            </Button>
          </div>
        )}
        {postsState.status === "ready" && postsState.data.content.length === 0 && (
          <p className="text-sm text-muted-foreground">
            Chưa có bài viết nào tại địa điểm này.
          </p>
        )}
        {postsState.status === "ready" && postsState.data.content.length > 0 && (
          <div className="space-y-3">
            {postsState.data.content.map(post => renderPlacePostCard(post, authenticated))}
          </div>
        )}
      </section>
    </div>
  );
}
