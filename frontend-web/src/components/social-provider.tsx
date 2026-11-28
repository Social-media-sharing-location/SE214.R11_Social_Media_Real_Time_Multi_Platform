"use client";
import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, useSyncExternalStore, type ReactNode } from "react";
import { MotionConfig } from "motion/react";
import { api, ApiError, SessionChangedError } from "@/lib/api-client";
import { normalizePostDto, privacyToApi, toComment, toMessage, toPerson, toPost } from "@/lib/adapters";
import { buildProfileUpdatePayload, validateProfileImageFile, type ProfileUpdateInput } from "@/lib/profile-contract";
import { StompConnection } from "@/lib/realtime";
import { notificationHref } from "@/lib/notification-link";
import {
  normalizeAudiencePreference,
  openComposerDraftForPlace,
  parseTypedPostCreated,
  type CreateTypedPostBody,
  type ReviewPatchBody,
  type ReviewPatchResponse,
  type SharePatchBody,
  type SharePatchResponse,
  type TypedPostCreatedResponse,
  type TypedPostDraft,
} from "@/lib/place-post-contract";
import {
  parsePlaceDetail,
  parsePlaceRating,
  parseReviewRatingSummary,
  type PlaceDetail,
  type ReviewRatingSummary,
} from "@/lib/place-contract";
import type { CommentDto, ConversationDto, FollowStatusDto, FriendshipDto, FriendshipStatusDto, MessageDto, NotificationDto, PageDto, PostDto, ProfileDto } from "@/lib/backend";
import { NO_RELATION, mapRelationshipError, parseFollowStatus, parseFriendshipStatus, revokedPostIds, type FriendshipRelation } from "@/lib/social-relationship-contract";
import { parseSavedItemList, type ToggleSaveResult } from "@/lib/saved-contract";
import { DEFAULT_LOCALE, loadStoredLocale, normalizeLocale, saveStoredLocale, type Locale } from "@/lib/i18n";
import type { Attachment, ComposerDraft, Conversation, Message, Person, Post, Preview } from "@/lib/types";

/** Drafts persisted by older sessions may lack the typed fields; fill them before merging. */
function typedDraftOf(draft: ComposerDraft): ComposerDraft & TypedPostDraft {
  return {
    ...draft,
    postType: draft.postType === "REVIEW" ? "REVIEW" : "SHARE",
    target: draft.target ?? null,
    authorScore: draft.authorScore ?? null,
    attributes: draft.attributes ?? [],
    visibility: normalizeAudiencePreference(draft.audience) === "Friends" ? "FRIENDS" : "PUBLIC",
    content: draft.text,
    mediaIds: draft.attachments.map(attachment => attachment.mediaId).filter((id): id is string => !!id),
  };
}

const emptySelf: Person = { id: "", name: "", avatar: "share_avatar_circle.png", bio: "", location: "" };
export type ResolvedPlaceSummary = PlaceDetail & { rating?: number | null; reviewCount?: number };
const subscribeSession = (listener: () => void) => api.subscribe(listener);
const sessionSnapshot = () => api.getSession();
const serverSessionSnapshot = () => null;
type NotificationView = { id: string; actorId?: string; name: string; href: string; text: string; detail: string; unread: boolean };
type PendingSend = { text: string; mediaUrl?: string; knownIds: Set<string>; resolve: () => void; reject: (error: Error) => void; timeout: ReturnType<typeof setTimeout> };
const query = (values: Record<string, string | number>) => new URLSearchParams(Object.entries(values).map(([key, value]) => [key, String(value)])).toString();
const unique = <T extends { id: string }>(items: T[]) => [...new Map(items.map(item => [item.id, item])).values()];
const mergeMessages = (current: Message[], incoming: Message[]) => [...new Map([...current, ...incoming].map(message => [message.id || message, message])).values()]
  .sort((a, b) => new Date(a.sentAt || 0).getTime() - new Date(b.sentAt || 0).getTime());
function mergeHydratedPost(existing: Post | undefined, incoming: Post): Post {
  if (!existing) return incoming;
  const preserveTyped = !incoming.postType && Boolean(existing.postType);
  return {
    ...(preserveTyped
      ? {
          postType: existing.postType,
          ...(existing.placeId ? { placeId: existing.placeId } : {}),
          ...(existing.placeProposalId ? { placeProposalId: existing.placeProposalId } : {}),
          ...(existing.publishStatus ? { publishStatus: existing.publishStatus } : {}),
          ...(typeof existing.version === "number" ? { version: existing.version } : {}),
          ...(typeof existing.editCount === "number" ? { editCount: existing.editCount } : {}),
          ...(typeof existing.authorScore === "number" ? { authorScore: existing.authorScore } : {}),
          ...(existing.reviewAttributes ? { reviewAttributes: existing.reviewAttributes } : {}),
          ...(existing.fanpageReplies ? { fanpageReplies: existing.fanpageReplies } : {}),
          ...(existing.accessMode ? { accessMode: existing.accessMode } : {}),
          ...(existing.permissions ? { permissions: existing.permissions } : {}),
        }
      : {}),
    ...incoming,
    comments: existing.comments || [],
  };
}
// A permission-filtered page can be empty while later pages still have items, so an empty page only
// ends the walk when the server sends no paging metadata. The cap guards against a server that never says last.
const MAX_PAGES = 200;
async function pages<T extends { id: string }>(path: string): Promise<T[]> {
  const result: T[] = [];
  for (let page = 0; page < MAX_PAGES; page++) {
    const data = await api.request<PageDto<T>>(`${path}${path.includes("?") ? "&" : "?"}page=${page}&size=50`);
    result.push(...data.content);
    const paged = data.last !== undefined || data.totalPages !== undefined;
    if (data.last || (data.totalPages !== undefined && page + 1 >= data.totalPages) || (!paged && !data.content.length)) break;
  }
  return unique(result);
}
function useSocialState() {
  const session = useSyncExternalStore(subscribeSession, sessionSnapshot, serverSessionSnapshot);
  const [ready, setReady] = useState(false), [loading, setLoading] = useState(false), [error, setError] = useState("");
  const [people, setPeople] = useState<Person[]>([emptySelf]), [posts, setPosts] = useState<Post[]>([]);
  const [feedIds, setFeedIds] = useState<string[]>([]), [hasMoreFeed, setHasMoreFeed] = useState(false);
  const feedPage = useRef(0), feedPending = useRef(false);
  const [conversations, setConversations] = useState<Record<string, Conversation>>({});
  const [friends, setFriends] = useState<string[]>([]), [requests, setRequests] = useState<string[]>([]), [following, setFollowing] = useState<string[]>([]);
  const [saved, setSaved] = useState<string[]>([]);
  const [savedSynced, setSavedSynced] = useState(false);
  const savedRef = useRef<string[]>([]);
  const savedLoadSeqRef = useRef(0);
  const savedInFlightRef = useRef(new Map<string, Promise<ToggleSaveResult>>());
  const updateSaved = useCallback((updater: string[] | ((current: string[]) => string[])) => {
    setSaved(current => {
      const next = typeof updater === "function" ? updater(current) : updater;
      savedRef.current = next;
      return next;
    });
  }, []);
  /** AC3/AT-37: users this account blocked, straight from `GET /api/users/me/blocked`. */
  const [blocked, setBlocked] = useState<string[]>([]);
  const [friendshipStatuses, setFriendshipStatuses] = useState<Record<string, FriendshipRelation>>({});
  /** AC2: exact ordered post ids of the latest `GET /api/posts/author/{id}` answer per profile. */
  const [profilePostIds, setProfilePostIds] = useState<Record<string, string[]>>({});
  const [placesById, setPlacesById] = useState<Record<string, ResolvedPlaceSummary>>({});
  const [placeRevisions, setPlaceRevisions] = useState<Record<string, number>>({});
  const [reviewRatingRevisions, setReviewRatingRevisions] = useState<Record<string, number>>({});
  const bumpPlaceRevision = useCallback((placeId?: string) => {
    if (!placeId) return;
    setPlaceRevisions(current => ({ ...current, [placeId]: (current[placeId] ?? 0) + 1 }));
  }, []);
  const fetchedPlaceIds = useRef(new Set<string>());
  // Latest committed post cache, read by purges that finish after an await (never a stale closure).
  const postCache = useRef<{ posts: Post[]; feedIds: string[]; profilePostIds: Record<string, string[]> }>({ posts: [], feedIds: [], profilePostIds: {} });
  const [notifications, setNotifications] = useState<NotificationView[]>([]);
  const [preferences, setPreferences] = useState({ audience: "Public", notifications: true }), [theme, setThemeState] = useState("light");
  const setTheme = useCallback((next: string | ((current: string) => string)) => {
    setThemeState(current => {
      const resolved = (typeof next === "function" ? next(current) : next) === "dark" ? "dark" : "light";
      try { localStorage.setItem("vibesocial_theme", resolved); } catch { /* ignore storage errors */ }
      if (typeof document !== "undefined") {
        document.documentElement.dataset.theme = resolved;
        document.documentElement.classList.toggle("dark", resolved === "dark");
      }
      return resolved;
    });
  }, []);
  const [locale, setLocaleState] = useState<Locale>(DEFAULT_LOCALE);
  const setLocale = useCallback((next: Locale | ((current: Locale) => Locale)) => {
    setLocaleState(current => {
      const resolved = normalizeLocale(typeof next === "function" ? next(current) : next);
      saveStoredLocale(resolved);
      if (typeof document !== "undefined") document.documentElement.lang = resolved;
      return resolved;
    });
  }, []);
  const [composerDraft, setComposerDraft] = useState<ComposerDraft>({ text: "", attachments: [], audience: null });
  const [composerSignal, setComposerSignal] = useState(0);
  const [messageDrafts, setMessageDrafts] = useState<Record<string, string>>({}), [draftAccount, setDraftAccount] = useState("");
  const [storageError, setStorageError] = useState("");
  const [toast, writeToast] = useState("");
  const [preview, writePreview] = useState<Preview | null>(null);
  const previewFocus = useRef<HTMLElement | null>(null);
  const [shareFlight, setShareFlight] = useState<{ id: number; from: { x: number; y: number } } | null>(null), shareCounter = useRef(0);
  const [chatConnected, setChatConnected] = useState(false);
  const profileCache = useRef(new Map<string, Person>()), profilePending = useRef(new Map<string, Promise<Person>>());
  const profileLoadSeqRef = useRef(new Map<string, number>());
  const blockedRef = useRef(new Set<string>());
  const requestCache = useRef(new Map<string, FriendshipDto>());
  const conversationIndex = useRef(new Map<string, string>());
  const knownMessageIds = useRef(new Set<string>());
  const chatSocket = useRef<StompConnection | null>(null), notificationSocket = useRef<StompConnection | null>(null);
  const pendingSends = useRef(new Map<string, PendingSend>()), objectURLs = useRef(new Map<string, Blob>());
  const uploadedFiles = useRef(new WeakMap<File, Map<string, Attachment>>());
  const refreshPending = useRef<{ version: number; promise: Promise<void> } | null>(null);
  const setToast = useCallback((message: string, always = false) => { if (always || preferences.notifications) writeToast(message); }, [preferences.notifications]);
  const perform = useCallback(async <T,>(operation: () => Promise<T>) => {
    try { return await operation(); } catch (failure) { if (!(failure instanceof SessionChangedError)) writeToast(failure instanceof Error ? failure.message : "Thao tác thất bại."); throw failure; }
  }, []);
  const syncPeople = useCallback(() => {
    const id = api.getSession()?.accountId, list = [...profileCache.current.values()];
    setPeople([list.find(person => person.id === id) || emptySelf, ...list.filter(person => person.id !== id)]);
  }, []);
  const ensureProfiles = useCallback(async (ids: (string | undefined)[]) => {
    const version = api.getVersion();
    await Promise.all([...new Set(ids.filter((id): id is string => !!id))].map(async id => {
      if (profileCache.current.has(id)) return;
      let pending = profilePending.current.get(id);
      if (!pending) { pending = api.request<ProfileDto>(`/api/users/${encodeURIComponent(id)}`).then(toPerson); profilePending.current.set(id, pending); }
      try { const person = await pending; if (api.getVersion() === version) profileCache.current.set(id, person); }
      catch (failure) { if (failure instanceof SessionChangedError) throw failure; }
      finally { profilePending.current.delete(id); }
    }));
    if (version !== api.getVersion()) throw new SessionChangedError();
    syncPeople(); return [...profileCache.current.values()];
  }, [syncPeople]);
  const hydratePosts = useCallback(async (data: PostDto[]) => {
    const incoming = data.map(normalizePostDto).filter((dto): dto is PostDto => dto !== null);
    const version = api.getVersion(), selfId = api.getSession()?.accountId || "", profiles = await ensureProfiles(incoming.map(post => post.authorId));
    const mapped = (await Promise.all(incoming.map(async dto => {
      const post = toPost(dto, profiles, selfId);
      // ANONYMOUS_READ_ONLY belongs to /places/[id]; never hydrate it into Feed/Profile state (AT-06/07).
      if (!post) return null;
      try { const reaction = await api.request<{ type: string } | undefined>(`/api/reactions/me?${query({ targetType: "POST", targetId: dto.id })}`); post.reaction = reaction?.type.toLowerCase(); }
      catch (failure) { if (failure instanceof SessionChangedError) throw failure; }
      return post;
    }))).filter((post): post is Post => post !== null);
    if (version !== api.getVersion()) throw new SessionChangedError();
    setPosts(current => { const next = new Map(current.map(post => [post.id, post])); for (const post of mapped) next.set(post.id, mergeHydratedPost(next.get(post.id), post)); return [...next.values()]; });
    return mapped;
  }, [ensureProfiles]);
  const hydrateSavedIds = useCallback(async (rawItems: unknown, version: number): Promise<string[]> => {
    const parsed = parseSavedItemList(rawItems);
    if (!parsed.length) return [];
    const targetIds = parsed.map(item => item.targetId);
    const authorizedSet = new Set<string>();
    for (let i = 0; i < targetIds.length; i += 50) {
      const chunk = targetIds.slice(i, i + 50);
      const batchDtos = await api.request<PostDto[]>(`/api/posts/batch?${query({ ids: chunk.join(",") })}`);
      if (version !== api.getVersion()) throw new SessionChangedError();
      const hydrated = await hydratePosts(Array.isArray(batchDtos) ? batchDtos : []);
      for (const post of hydrated) authorizedSet.add(post.id);
    }
    if (version !== api.getVersion()) throw new SessionChangedError();
    return targetIds.filter(id => authorizedSet.has(id));
  }, [hydratePosts]);
  const refreshSaved = useCallback(async (): Promise<string[]> => {
    if (!api.getSession()) {
      updateSaved([]);
      setSavedSynced(false);
      return [];
    }
    const version = api.getVersion();
    const seq = ++savedLoadSeqRef.current;
    const rows = await pages<{ id: string; targetId: string; targetType: string; createdAt?: string }>("/api/saved/mine");
    if (version !== api.getVersion()) throw new SessionChangedError();
    const reconciled = await hydrateSavedIds(rows, version);
    if (version !== api.getVersion()) throw new SessionChangedError();
    if (savedLoadSeqRef.current === seq) {
      updateSaved(reconciled);
      setSavedSynced(true);
    }
    return reconciled;
  }, [hydrateSavedIds, updateSaved]);
  const loadComments = useCallback((postId: string) => perform(async () => {
    const all = await pages<CommentDto>(`/api/comments?${query({ targetType: "POST", targetId: postId })}`);
    let level = [...all];
    while (level.length) {
      const replies = (await Promise.all(level.map(comment => pages<CommentDto>(`/api/comments/${encodeURIComponent(comment.id)}/replies`)))).flat(), seen = new Set(all.map(comment => comment.id));
      level = replies.filter(comment => !seen.has(comment.id)); all.push(...level);
    }
    const profiles = await ensureProfiles(all.map(comment => comment.authorId)), comments = all.map(comment => toComment(comment, profiles));
    setPosts(current => current.map(post => post.id === postId ? { ...post, comments, commentCount: comments.length } : post));
  }), [perform, ensureProfiles]);
  const loadPost = useCallback(async (id: string): Promise<Post | null> => {
    try {
      const hydrated = await hydratePosts([await api.request<PostDto>(`/api/posts/${encodeURIComponent(id)}`)]);
      return hydrated[0] ?? null;
    } catch (failure) {
      const status = (failure as { status?: unknown } | null)?.status;
      if (!(failure instanceof SessionChangedError) && status !== 403 && status !== 404) {
        writeToast(failure instanceof Error ? failure.message : "Thao tác thất bại.");
      }
      throw failure;
    }
  }, [hydratePosts]);
  const loadPlaceSummary = useCallback(async (placeId: string, version: number): Promise<ResolvedPlaceSummary | null> => {
    const encodedId = encodeURIComponent(placeId);
    const anonymous = !api.getSession();
    const [detailRes, ratingRes] = await Promise.allSettled([
      api.request<unknown>(`/api/places/${encodedId}`, { anonymous }),
      api.request<unknown>(`/api/places/${encodedId}/rating`, { anonymous }),
    ]);
    if (version !== api.getVersion()) return null;
    if (detailRes.status === "rejected") {
      const err = detailRes.reason;
      const status = err instanceof ApiError ? err.status : 0;
      // Allow retries after transient network/5xx errors; avoid retry storms on 404/403.
      if (status !== 404 && status !== 403) fetchedPlaceIds.current.delete(placeId);
      return null;
    }
    const rawDetail = detailRes.value;
    const rawRating = ratingRes.status === "fulfilled" ? ratingRes.value : null;
    const detailSource =
      rawDetail && typeof rawDetail === "object" && !Array.isArray(rawDetail) && "place" in rawDetail
        ? (rawDetail as { place: unknown }).place
        : rawDetail;
    const parsedDetail = parsePlaceDetail(detailSource);
    let resolved: ResolvedPlaceSummary | null = parsedDetail;
    if (!resolved && detailSource && typeof detailSource === "object" && !Array.isArray(detailSource)) {
      const rec = detailSource as Record<string, unknown>;
      if (typeof rec.id === "string" && rec.id.trim() && typeof rec.name === "string" && rec.name.trim()) {
        const loc =
          rec.location && typeof rec.location === "object" && !Array.isArray(rec.location)
            ? (rec.location as Record<string, unknown>)
            : rec;
        const lat = typeof loc.latitude === "number" && Number.isFinite(loc.latitude) ? loc.latitude : null;
        const lng = typeof loc.longitude === "number" && Number.isFinite(loc.longitude) ? loc.longitude : null;
        const validBusinessStatus =
          rec.businessStatus === "ACTIVE" ||
          rec.businessStatus === "TEMPORARILY_CLOSED" ||
          rec.businessStatus === "PERMANENTLY_CLOSED" ||
          rec.businessStatus === "RELOCATED"
            ? rec.businessStatus
            : "ACTIVE";
        const validRecordStatus =
          rec.recordStatus === "ACTIVE" ||
          rec.recordStatus === "MERGED" ||
          rec.recordStatus === "ARCHIVED"
            ? rec.recordStatus
            : "ACTIVE";
        resolved = {
          id: rec.id,
          name: rec.name,
          primaryCategoryId:
            typeof rec.primaryCategoryId === "string" && rec.primaryCategoryId.trim()
              ? rec.primaryCategoryId
              : "cafe",
          secondaryCategoryIds: Array.isArray(rec.secondaryCategoryIds)
            ? rec.secondaryCategoryIds.filter((item): item is string => typeof item === "string")
            : [],
          businessStatus: validBusinessStatus,
          recordStatus: validRecordStatus,
          location: {
            address: typeof loc.address === "string" ? loc.address : "",
            latitude: lat !== null && lng !== null ? lat : null,
            longitude: lat !== null && lng !== null ? lng : null,
          },
          ...(typeof rec.rating === "number" && Number.isFinite(rec.rating) ? { rating: rec.rating } : {}),
          ...(typeof rec.reviewCount === "number" && Number.isFinite(rec.reviewCount) ? { reviewCount: rec.reviewCount } : {}),
        };
      }
    }
    if (!resolved) return null;
    const ratingSource =
      rawRating ??
      (rawDetail && typeof rawDetail === "object" && !Array.isArray(rawDetail) && "rating" in rawDetail
        ? (rawDetail as { rating: unknown }).rating
        : null);
    const parsedRating = parsePlaceRating(ratingSource);
    const summary: ResolvedPlaceSummary = parsedRating
      ? { ...resolved, rating: parsedRating.rating, reviewCount: parsedRating.nReview }
      : resolved;
    setPlacesById(current => ({ ...current, [placeId]: summary }));
    return summary;
  }, []);
  const refreshPlaceSummary = useCallback(async (placeId: string): Promise<ResolvedPlaceSummary | null> => {
    if (!placeId) return null;
    fetchedPlaceIds.current.add(placeId);
    try {
      return await loadPlaceSummary(placeId, api.getVersion());
    } catch {
      fetchedPlaceIds.current.delete(placeId);
      return null;
    }
  }, [loadPlaceSummary]);
  const setRelation = useCallback((id: string, relation: FriendshipRelation) => setFriendshipStatuses(current => ({ ...current, [id]: relation })), []);
  const clearProfilePosts = useCallback((id: string) => {
    const selfId = api.getSession()?.accountId || "";
    if (!id || id === selfId) return;
    const nextSeq = (profileLoadSeqRef.current.get(id) ?? 0) + 1;
    profileLoadSeqRef.current.set(id, nextSeq);
    setProfilePostIds(current => {
      if (!(id in current)) return current;
      const next = { ...current };
      delete next[id];
      return next;
    });
  }, []);
  const loadProfile = useCallback((id: string) => {
    const isOther = id !== (api.getSession()?.accountId || "");
    const seq = (profileLoadSeqRef.current.get(id) ?? 0) + 1;
    profileLoadSeqRef.current.set(id, seq);
    if (isOther) {
      setProfilePostIds(current => {
        if (!(id in current)) return current;
        const next = { ...current };
        delete next[id];
        return next;
      });
    }
    return perform(async () => {
      const profile = await api.request<ProfileDto>(`/api/users/${encodeURIComponent(id)}`), authored = await pages<PostDto>(`/api/posts/author/${encodeURIComponent(id)}`);
      if (profileLoadSeqRef.current.get(id) !== seq) return;
      profileCache.current.set(id, toPerson(profile)); syncPeople(); const hydrated = await hydratePosts(authored);
      // AC2: the latest author response is the only authority on what this profile may render —
      // the global `posts` cache keeps older FRIENDS posts and must never decide this.
      if (profileLoadSeqRef.current.get(id) !== seq) return;
      setProfilePostIds(current => ({ ...current, [id]: hydrated.map(post => post.id) }));
      if (id === api.getSession()?.accountId) return;
      if (!blockedRef.current.has(id)) {
        try {
          const follow = parseFollowStatus(await api.request<FollowStatusDto>(`/api/users/${encodeURIComponent(id)}/follow-status`));
          if (profileLoadSeqRef.current.get(id) !== seq) return;
          if (follow && !blockedRef.current.has(id)) setFollowing(current => follow.following ? [...new Set([...current, id])] : current.filter(user => user !== id));
        } catch (failure) { if (failure instanceof SessionChangedError) throw failure; }
      }
      try {
        const relation = parseFriendshipStatus(await api.request<FriendshipStatusDto>(`/api/users/${encodeURIComponent(id)}/friendship-status`));
        if (profileLoadSeqRef.current.get(id) !== seq) return;
        if (relation) {
          const effective = blockedRef.current.has(id) ? NO_RELATION : relation;
          setRelation(id, effective);
          setFriends(current => effective.status === "FRIENDS"
            ? (current.includes(id) ? current : [...current, id])
            : current.filter(user => user !== id));
          if (effective.status === "PENDING_RECEIVED") {
            setRequests(current => current.includes(id) ? current : [...current, id]);
          } else {
            setRequests(current => current.filter(user => user !== id));
            requestCache.current.delete(id);
          }
        }
      } catch (failure) { if (failure instanceof SessionChangedError) throw failure; }
    });
  }, [perform, syncPeople, hydratePosts, setRelation]);
  const searchPeople = useCallback((text: string) => perform(async () => {
    if (!text.trim()) return;
    const result = await api.request<PageDto<ProfileDto>>(`/api/users/search?${query({ q: text.trim(), page: 0, size: 50 })}`);
    result.content.forEach(profile => profileCache.current.set(profile.id, toPerson(profile))); syncPeople();
  }), [perform, syncPeople]);
  const renderNotifications = useCallback(async (data: NotificationDto[]) => {
    await ensureProfiles(data.map(item => item.actorId ?? undefined));
    setNotifications(data.map(item => {
      const other = item.targetId ? conversationIndex.current.get(item.targetId) : undefined;
      const href = notificationHref(item, other);
      return { id: item.id, actorId: item.actorId ?? undefined, name: profileCache.current.get(item.actorId || "")?.name || "Thông báo", href, text: item.message || item.type, detail: new Date(item.createdAt).toLocaleString("vi"), unread: !item.read };
    }));
  }, [ensureProfiles]);
  const refreshNotifications = useCallback(async () => { await renderNotifications(await pages<NotificationDto>("/api/notifications/me")); }, [renderNotifications]);
  const loadConversations = useCallback(async () => {
    const selfId = api.getSession()?.accountId || "", data = await api.request<ConversationDto[]>("/api/chat/conversations"), chats = data.filter(item => item.type === "PRIVATE");
    await ensureProfiles(chats.flatMap(item => item.participantIds));
    const entries = await Promise.all(chats.map(async item => {
      const other = item.participantIds.find(id => id !== selfId)!;
      const data = await pages<MessageDto>(`/api/chat/conversations/${encodeURIComponent(item.id)}/messages`);
      const reading = window.location.pathname === `/messages/${encodeURIComponent(other)}`;
      if (reading) await api.request(`/api/chat/conversations/${encodeURIComponent(item.id)}/read`, { method: "POST" });
      data.forEach(message => knownMessageIds.current.add(message.id));
      conversationIndex.current.set(item.id, other);
      return [other, { id: item.id, participantId: other, unread: reading ? 0 : data.filter(message => message.senderId !== selfId && !message.readBy?.includes(selfId)).length, messages: data.slice().reverse().map(message => toMessage(message, selfId)) }] as const;
    }));
    setConversations(current => {
      const next = { ...current };
      for (const [other, snapshot] of entries) {
        const live = current[other]?.messages || [], ids = new Set(snapshot.messages.map(message => message.id));
        const reading = window.location.pathname === `/messages/${encodeURIComponent(other)}`;
        next[other] = { ...snapshot, messages: mergeMessages(live, snapshot.messages), unread: reading ? 0 : snapshot.unread + live.filter(message => !message.own && !ids.has(message.id)).length };
      }
      return next;
    });
  }, [ensureProfiles]);
  const refreshData = useCallback(async () => {
    if (!api.getSession()) return;
    const version = api.getVersion(); if (refreshPending.current?.version === version) return refreshPending.current.promise;
    const promise = (async () => {
      fetchedPlaceIds.current.clear();
      setLoading(true); setError("");
      try {
        const result = await Promise.allSettled([
          api.request<ProfileDto>("/api/users/me"), api.request<PostDto[]>("/api/feed/me?page=0&size=20"), pages<ProfileDto>("/api/users/me/friends"), pages<FriendshipDto>("/api/users/me/friend-requests"),
          api.request<{ profile: ProfileDto }[]>("/api/users/me/suggestions?limit=20"), pages<{ id: string; targetId: string; targetType: string }>("/api/saved/mine"),
          pages<ProfileDto>("/api/users/me/blocked"),
        ] as const);
        if (version !== api.getVersion()) throw new SessionChangedError();
        if (result[0].status === "rejected") throw result[0].reason;
        const value = <T,>(entry: PromiseSettledResult<T>, fallback: T): T => entry.status === "fulfilled" ? entry.value : fallback;
        const self = toPerson(result[0].value); profileCache.current.set(self.id, self);
        const friendProfiles = value(result[2], []), incoming = value(result[3], []), blockedProfiles = value(result[6], []);
        // AT-37: a block outranks every other relation, so nothing derived may keep the blocked ids.
        const blockedSet = new Set(blockedProfiles.map(profile => profile.id));
        [...friendProfiles, ...blockedProfiles, ...value(result[4], []).map(item => item.profile)].forEach(profile => profileCache.current.set(profile.id, toPerson(profile)));
        const activeFriends = friendProfiles.filter(profile => !blockedSet.has(profile.id));
        const activeIncoming = incoming.filter(item => !blockedSet.has(item.requesterId));
        requestCache.current = new Map(activeIncoming.map(item => [item.requesterId, item]));
        setFriends(activeFriends.map(profile => profile.id));
        setRequests(activeIncoming.map(item => item.requesterId));
        await ensureProfiles(activeIncoming.map(item => item.requesterId));
        blockedRef.current = blockedSet;
        setBlocked([...blockedSet]);
        setFollowing(current => { const kept = current.filter(id => !blockedSet.has(id)); return kept.length === current.length ? current : kept; });
        // Rebuilt, not merged: a FRIENDS or PENDING_RECEIVED entry the Backend no longer lists is stale
        // (the friendship was removed elsewhere). PENDING_SENT is client-owned — no endpoint lists outgoing
        // requests — and an explicit NONE is a resolved fact, so both survive unless the id is blocked.
        setFriendshipStatuses(current => {
          const next: Record<string, FriendshipRelation> = {};
          for (const [id, relation] of Object.entries(current)) {
            if (blockedSet.has(id)) continue;
            if (relation.status === "PENDING_SENT" || relation.status === "NONE") next[id] = relation;
          }
          for (const id of blockedSet) next[id] = NO_RELATION;
          // A block outranks the friendship it removed, even if a stale list still carries the id.
          for (const profile of friendProfiles) if (!blockedSet.has(profile.id)) next[profile.id] = { status: "FRIENDS", friendshipId: current[profile.id]?.friendshipId ?? null };
          for (const request of incoming) if (!blockedSet.has(request.requesterId)) next[request.requesterId] = { status: "PENDING_RECEIVED", friendshipId: request.id };
          return next;
        });
        const feed = value(result[1], []); const hydrated = await hydratePosts(feed); setFeedIds(hydrated.map(post => post.id)); feedPage.current = 0; setHasMoreFeed(feed.length === 20);
        if (result[5].status === "fulfilled") {
          const seq = ++savedLoadSeqRef.current;
          const reconciledSaved = await hydrateSavedIds(result[5].value, version);
          if (savedLoadSeqRef.current === seq) {
            updateSaved(reconciledSaved);
            setSavedSynced(true);
          }
        }
        const extra = await Promise.allSettled([refreshNotifications(), loadConversations(),
          // FriendshipService.block keeps the Follow row, so polling a blocked id would re-add it.
          ...[...profileCache.current.keys()].filter(id => id !== self.id && !blockedSet.has(id)).map(async id => { const status = await api.request<{ following: boolean }>(`/api/users/${encodeURIComponent(id)}/follow-status`); setFollowing(current => status.following ? [...new Set([...current, id])] : current.filter(user => user !== id)); }),
        ]);
        setFollowing(current => { const kept = current.filter(id => !blockedSet.has(id)); return kept.length === current.length ? current : kept; });
        if (version !== api.getVersion()) throw new SessionChangedError();
        const failures = [...result, ...extra].filter(entry => entry.status === "rejected"); if (failures.length) setError(`Có ${failures.length} phần dữ liệu chưa tải được. Bấm thử lại để tải từ backend.`);
      } catch (failure) { if (version === api.getVersion()) setError(failure instanceof Error ? failure.message : "Không tải được dữ liệu backend."); throw failure; }
      finally { if (version === api.getVersion()) setLoading(false); if (refreshPending.current?.version === version) refreshPending.current = null; }
    })(); refreshPending.current = { version, promise }; return promise;
  }, [ensureProfiles, hydratePosts, hydrateSavedIds, updateSaved, refreshNotifications, loadConversations]);
  const loadMoreFeed = useCallback(() => perform(async () => {
    if (feedPending.current) return;
    feedPending.current = true;
    try {
      const next = feedPage.current + 1, data = await api.request<PostDto[]>(`/api/feed/me?page=${next}&size=20`);
      const hydrated = await hydratePosts(data); setFeedIds(current => [...new Set([...current, ...hydrated.map(post => post.id)])]); feedPage.current = next; setHasMoreFeed(data.length === 20);
    } finally { feedPending.current = false; }
  }), [perform, hydratePosts]);
  const uploadMedia = useCallback((file: File, purpose: string) => perform(async (): Promise<Attachment> => {
    const previous = uploadedFiles.current.get(file)?.get(purpose);
    if (previous) return previous;
    // MediaService.java:56-61 keeps AVATAR/COVER image-only at <= 10 MB; fail here, not at the servlet.
    if (purpose === "AVATAR" || purpose === "COVER") {
      const rejection = validateProfileImageFile(file, purpose);
      if (rejection) throw new ApiError(rejection, 0);
    }
    const image = ["image/jpeg", "image/png", "image/gif", "image/webp"].includes(file.type), video = ["video/mp4", "video/webm", "video/quicktime"].includes(file.type);
    if (file.size >= 50 * 1024 * 1024 - 65536) throw new ApiError("Tệp phải nhỏ hơn 50 MB để gửi multipart.", 0);
    if (purpose !== "CHAT" && !image && !video) throw new ApiError("Mục này chỉ nhận ảnh JPEG/PNG/GIF/WebP hoặc video MP4/WebM/MOV.", 0);
    const body = new FormData(); body.append("file", file); body.append("purpose", purpose);
    const uploaded = await api.request<{ id: string; url: string }>("/api/media/upload", { method: "POST", body });
    const attachment: Attachment = { url: uploaded.url, mediaId: uploaded.id, name: file.name, type: image ? "image" : video ? "video" : "document" };
    const cached = uploadedFiles.current.get(file) || new Map<string, Attachment>();
    cached.set(purpose, attachment); uploadedFiles.current.set(file, cached);
    return attachment;
  }), [perform]);
  const createPost = useCallback((input: { text: string; attachment: Attachment | null; location?: string; audience?: string }) => perform(async () => {
    const attachment = input.attachment?.file ? await uploadMedia(input.attachment.file, "POST") : input.attachment;
    if (attachment?.url.startsWith("blob:")) throw new ApiError("Tệp chưa được upload lên server.", 0);
    const dto = await api.request<PostDto>("/api/posts", { method: "POST", body: { content: input.text.trim(), mediaUrls: attachment ? [attachment.url] : [], privacy: privacyToApi(input.audience) } });
    const [post] = await hydratePosts([dto]); setFeedIds(current => [post.id, ...current.filter(id => id !== post.id)]); return post;
  }), [perform, uploadMedia, hydratePosts]);
  const createTypedPost = useCallback((body: CreateTypedPostBody, idempotencyKey: string) => perform(async (): Promise<TypedPostCreatedResponse> => {
    const created = parseTypedPostCreated(await api.request<unknown>("/api/posts", {
      method: "POST", headers: { "Idempotency-Key": idempotencyKey }, body,
    }));
    if (!created) throw new ApiError("Máy chủ trả kết quả tạo bài không hợp lệ.", 0);
    // PENDING_PLACE stays out of the public Feed until the proposal is approved.
    if (created.publishStatus === "PUBLISHED" && created.placeId) {
      bumpPlaceRevision(created.placeId);
      void refreshPlaceSummary(created.placeId).catch(() => null);
      try {
        const raw = await api.request<PostDto>(`/api/posts/${encodeURIComponent(created.postId)}`);
        // The read-back PostFull carries the real version; fall back to the create response.
        const [post] = await hydratePosts([{ ...raw, version: raw?.version ?? created.version }]);
        if (post) setFeedIds(current => [post.id, ...current.filter(id => id !== post.id)]);
      } catch (failure) {
        if (failure instanceof SessionChangedError) throw failure;
        // The post exists on the server; a failed read must not invite a duplicate create.
        setToast("Đã tạo bài viết. Chưa tải lại được nội dung từ backend.");
      }
    }
    return created;
  }), [perform, bumpPlaceRevision, refreshPlaceSummary, hydratePosts, setToast]);
  const upgradePostVisibility = useCallback((postId: string, expectedVersion: number, idempotencyKey: string) => perform(async () => {
    const updated = await api.request<{ version?: number } | undefined>(`/api/posts/${encodeURIComponent(postId)}/visibility`, {
      method: "PATCH", headers: { "Idempotency-Key": idempotencyKey }, body: { visibility: "PUBLIC", expectedVersion },
    });
    const version = typeof updated?.version === "number" ? updated.version : expectedVersion + 1;
    setPosts(current => current.map(post => post.id === postId ? { ...post, audience: "Public", version } : post));
  }), [perform]);
  const openComposer = useCallback(() => {
    setComposerSignal(value => value + 1);
  }, []);
  const openComposerForPlace = useCallback((place: PlaceDetail) => {
    setComposerDraft(current => openComposerDraftForPlace(typedDraftOf(current), place));
    setComposerSignal(value => value + 1);
  }, []);
  const editPost = useCallback((id: string, text: string) => perform(async () => {
    const dto = await api.request<PostDto>(`/api/posts/${encodeURIComponent(id)}`, { method: "PUT", body: { content: text.trim() } }); await hydratePosts([dto]); return true;
  }), [perform, hydratePosts]);
  const editSharePost = useCallback(async (id: string, body: SharePatchBody, idempotencyKey: string): Promise<SharePatchResponse> => {
    const placeId = postCache.current.posts.find(post => post.id === id)?.placeId;
    try {
      const updated = await api.request<SharePatchResponse>(`/api/shares/${encodeURIComponent(id)}`, {
        method: "PATCH",
        headers: { "Idempotency-Key": idempotencyKey },
        body,
      });
      const nextMedia: Attachment[] = (updated.mediaUrls || []).map(url => ({
        url,
        type: /\.(mp4|webm|mov)(\?|$)/i.test(url) ? "video" : "image",
        name: decodeURIComponent(url.split("/").at(-1)?.split("?")[0] || "Media"),
      }));
      setPosts(current => current.map(post => post.id === id ? {
        ...post,
        text: updated.content !== undefined ? updated.content : post.text,
        media: nextMedia,
        editCount: updated.editCount,
        version: updated.version,
      } : post));
      bumpPlaceRevision(placeId);
      return updated;
    } catch (failure) {
      if (failure instanceof ApiError && (failure.code === "CONCURRENT_MODIFICATION" || failure.code === "SHARE_EDIT_LIMIT_REACHED")) {
        await loadPost(id).catch(() => null);
      } else if (failure instanceof ApiError && failure.code === "PLACE_CLOSED" && placeId) {
        await refreshPlaceSummary(placeId).catch(() => null);
      }
      throw failure;
    }
  }, [bumpPlaceRevision, loadPost, refreshPlaceSummary]);
  const editReviewPost = useCallback(async (id: string, body: ReviewPatchBody, idempotencyKey: string): Promise<ReviewPatchResponse> => {
    const placeId = postCache.current.posts.find(post => post.id === id)?.placeId;
    try {
      const updated = await api.request<ReviewPatchResponse>(`/api/reviews/${encodeURIComponent(id)}`, {
        method: "PATCH",
        headers: { "Idempotency-Key": idempotencyKey },
        body,
      });
      setPosts(current => current.map(post => post.id === id ? {
        ...post,
        text: body.content !== undefined ? body.content : post.text,
        authorScore: body.authorScore !== undefined ? body.authorScore : post.authorScore,
        reviewAttributes: body.attributes !== undefined ? body.attributes.map(item => ({ ...item })) : post.reviewAttributes,
        editCount: updated.editCount,
        version: updated.version,
      } : post));
      setReviewRatingRevisions(current => ({ ...current, [id]: (current[id] ?? 0) + 1 }));
      bumpPlaceRevision(placeId);
      if (body.authorScore !== undefined && placeId) {
        await refreshPlaceSummary(placeId).catch(() => null);
      }
      return updated;
    } catch (failure) {
      if (failure instanceof ApiError && (failure.code === "CONCURRENT_MODIFICATION" || failure.code === "REVIEW_EDIT_LIMIT_REACHED")) {
        await loadPost(id).catch(() => null);
      } else if (failure instanceof ApiError && failure.code === "PLACE_CLOSED" && placeId) {
        await refreshPlaceSummary(placeId).catch(() => null);
      }
      throw failure;
    }
  }, [bumpPlaceRevision, loadPost, refreshPlaceSummary]);
  const submitCommunityRating = useCallback(async (reviewId: string, score: number, idempotencyKey: string, placeId?: string): Promise<ReviewRatingSummary> => {
    const targetPlaceId = placeId || postCache.current.posts.find(post => post.id === reviewId)?.placeId;
    try {
      const raw = await api.request<unknown>(`/api/reviews/${encodeURIComponent(reviewId)}/community-rating`, {
        method: "PUT",
        headers: { "Idempotency-Key": idempotencyKey },
        body: { score },
      });
      const summary = parseReviewRatingSummary(raw);
      if (!summary) throw new ApiError("Máy chủ trả dữ liệu đánh giá cộng đồng không hợp lệ.", 0);
      if (targetPlaceId) {
        bumpPlaceRevision(targetPlaceId);
        await refreshPlaceSummary(targetPlaceId).catch(() => null);
      }
      return summary;
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === "PLACE_CLOSED" && targetPlaceId) {
        await refreshPlaceSummary(targetPlaceId).catch(() => null);
      }
      throw failure;
    }
  }, [bumpPlaceRevision, refreshPlaceSummary]);
  const deletePost = useCallback((id: string) => perform(async () => {
    const placeId = postCache.current.posts.find(post => post.id === id)?.placeId;
    await api.request(`/api/posts/${encodeURIComponent(id)}`, { method: "DELETE" });
    setPosts(current => current.filter(post => post.id !== id)); setFeedIds(current => current.filter(post => post !== id)); updateSaved(current => current.filter(post => post !== id));
    if (placeId) {
      bumpPlaceRevision(placeId);
      void refreshPlaceSummary(placeId).catch(() => null);
    }
  }), [perform, updateSaved, bumpPlaceRevision, refreshPlaceSummary]);
  const addComment = useCallback((postId: string, text: string, parentId?: string) => perform(async () => {
    // The backend resolves the post owner and checks access itself; a REVIEW reader never needs the reviewer's ID.
    const dto = await api.request<CommentDto>("/api/comments", { method: "POST", body: { targetType: "POST", targetId: postId, content: text.trim(), parentCommentId: parentId } });
    const comment = toComment(dto, [...profileCache.current.values()]);
    setPosts(current => current.map(item => item.id === postId ? { ...item, comments: unique([...item.comments, comment]), commentCount: (item.commentCount ?? item.comments.length) + 1 } : item));
    // The POST is confirmed. A failed synchronization must not invite a duplicate POST.
    void loadComments(postId).catch(failure => { if (!(failure instanceof SessionChangedError)) writeToast("Đã lưu bình luận. Chưa tải lại được danh sách từ backend."); });
  }), [perform, loadComments]);
  const editComment = useCallback((postId: string, commentId: string, text: string) => perform(async () => {
    const dto = await api.request<CommentDto>(`/api/comments/${encodeURIComponent(commentId)}`, { method: "PUT", body: { content: text.trim() } });
    const comment = toComment(dto, [...profileCache.current.values()]);
    setPosts(current => current.map(item => item.id === postId ? { ...item, comments: item.comments.map(existing => existing.id === commentId ? comment : existing) } : item));
    return true;
  }), [perform]);
  const deleteComment = useCallback((postId: string, commentId: string) => perform(async () => {
    await api.request(`/api/comments/${encodeURIComponent(commentId)}`, { method: "DELETE" });
    setPosts(current => current.map(post => post.id === postId ? { ...post, comments: post.comments.filter(comment => comment.id !== commentId) } : post));
  }), [perform]);
  const reactToPost = useCallback((id: string, reaction: string) => perform(async () => {
    const target = query({ targetType: "POST", targetId: id }), current = await api.request<{ type: string } | undefined>(`/api/reactions/me?${target}`), remove = current?.type === reaction.toUpperCase();
    await api.request(`/api/reactions${remove ? `?${target}` : ""}`, { method: remove ? "DELETE" : "PUT", body: remove ? undefined : { targetType: "POST", targetId: id, type: reaction.toUpperCase() } });
    setPosts(posts => posts.map(post => post.id === id ? { ...post, likes: Math.max(0, post.likes + (remove ? -1 : current ? 0 : 1)), reaction: remove ? undefined : reaction } : post));
    try {
      const summary = await api.request<{ total: number }>(`/api/reactions/summary?${target}`);
      setPosts(posts => posts.map(post => post.id === id ? { ...post, likes: summary.total } : post));
    } catch (failure) {
      if (failure instanceof SessionChangedError) throw failure;
      writeToast("Đã lưu phản ứng. Tổng số sẽ được cập nhật khi tải lại.");
    }
  }), [perform]);
  const toggleSave = useCallback((id: string): Promise<ToggleSaveResult> => {
    const inFlight = savedInFlightRef.current.get(id);
    if (inFlight) return inFlight;
    const flight = perform(async (): Promise<ToggleSaveResult> => {
      const version = api.getVersion();
      const wasSaved = savedRef.current.includes(id);
      const placeId = postCache.current.posts.find(post => post.id === id)?.placeId;
      const target = query({ targetType: "POST", targetId: id });
      let existing: { id: string } | undefined;
      try {
        existing = await api.request<{ id: string } | undefined>(`/api/saved/me?${target}`);
      } catch (lookupErr) {
        if (lookupErr instanceof ApiError && lookupErr.status === 404 && wasSaved) {
          try {
            await api.request(`/api/saved?${target}`, { method: "DELETE" });
          } catch (delErr) {
            if (!(delErr instanceof ApiError && delErr.status === 404)) throw delErr;
          }
          if (version === api.getVersion()) {
            updateSaved(current => current.filter(postId => postId !== id));
          }
          return { saved: false };
        }
        throw lookupErr;
      }
      try {
        if (existing) {
          await api.request(`/api/saved?${target}`, { method: "DELETE" });
          if (version === api.getVersion()) {
            updateSaved(current => current.filter(postId => postId !== id));
          }
          return { saved: false };
        }
        await api.request("/api/saved", { method: "PUT", body: { targetType: "POST", targetId: id } });
        if (version === api.getVersion()) {
          updateSaved(current => [id, ...current.filter(postId => postId !== id)]);
          if (!postCache.current.posts.some(post => post.id === id)) {
            void loadPost(id).catch(() => null);
          }
        }
        return { saved: true };
      } catch (mutErr) {
        if (mutErr instanceof ApiError && mutErr.code === "PLACE_CLOSED" && placeId) {
          await refreshPlaceSummary(placeId).catch(() => null);
        }
        throw mutErr;
      }
    }).finally(() => {
      savedInFlightRef.current.delete(id);
    });
    savedInFlightRef.current.set(id, flight);
    return flight;
  }, [perform, updateSaved, loadPost, refreshPlaceSummary]);
  const reportPost = useCallback((id: string, reason: string, details: string) => perform(async () => {
    await api.request("/api/moderation/reports", { method: "POST", body: { targetType: "POST", targetId: id, reason: ({ Spam: "SPAM", Harassment: "HARASSMENT", "Inappropriate content": "OTHER" } as Record<string, string>)[reason] || reason, description: details } });
  }), [perform]);
  const updateProfile = useCallback((input: ProfileUpdateInput) => perform(async () => {
    // Review Focus #1: never let `dob: ""` / `gender: ""` reach Spring's `LocalDate` / `Gender` binding.
    const built = buildProfileUpdatePayload(input);
    if (!built.ok) throw new ApiError(built.error, 0);
    const dto = await api.request<ProfileDto>("/api/users/me", { method: "PUT", body: built.payload }); profileCache.current.set(dto.id, toPerson(dto)); syncPeople();
    setPosts(current => current.map(post => ({ ...post, author: profileCache.current.get(post.authorId || "")?.name || post.author, comments: post.comments.map(comment => ({ ...comment, author: profileCache.current.get(comment.authorId || "")?.name || comment.author })) })));
  }), [perform, syncPeople]);
  /** `POST /api/media/upload (purpose=AVATAR)` then `PUT /api/users/me/avatar`. */
  const updateAvatar = useCallback((file: File) => perform(async () => {
    const rejection = validateProfileImageFile(file, "AVATAR");
    if (rejection) throw new ApiError(rejection, 0);
    const attachment = await uploadMedia(file, "AVATAR");
    const dto = await api.request<ProfileDto>("/api/users/me/avatar", { method: "PUT", body: { mediaUrl: attachment.url } });
    profileCache.current.set(dto.id, toPerson(dto)); syncPeople();
  }), [perform, syncPeople, uploadMedia]);
  /** `POST /api/media/upload (purpose=COVER)` then `PUT /api/users/me/cover`. */
  const updateCover = useCallback((file: File) => perform(async () => {
    const rejection = validateProfileImageFile(file, "COVER");
    if (rejection) throw new ApiError(rejection, 0);
    const attachment = await uploadMedia(file, "COVER");
    const dto = await api.request<ProfileDto>("/api/users/me/cover", { method: "PUT", body: { mediaUrl: attachment.url } });
    profileCache.current.set(dto.id, toPerson(dto)); syncPeople();
  }), [perform, syncPeople, uploadMedia]);
  const toggleFollow = useCallback((id: string) => perform(async () => {
    const status = await api.request<{ following: boolean }>(`/api/users/${encodeURIComponent(id)}/follow-status`); await api.request(`/api/users/${encodeURIComponent(id)}/follow`, { method: status.following ? "DELETE" : "POST" }); setFollowing(current => status.following ? current.filter(user => user !== id) : [...new Set([...current, id])]);
  }), [perform]);
  /**
   * Review Focus #2: accept/decline/cancel all address the same row. `FriendshipService.decline`
   * (`FriendshipService.java:91-113`) serves both addressee decline and requester cancel, so the
   * id comes from the pending-request cache, else the cached relation, else Backend on reload.
   */
  const friendshipIdOf = useCallback(async (id: string) => {
    const cached = requestCache.current.get(id)?.id || friendshipStatuses[id]?.friendshipId;
    if (cached) return cached;
    const relation = parseFriendshipStatus(await api.request<FriendshipStatusDto>(`/api/users/${encodeURIComponent(id)}/friendship-status`));
    if (relation?.friendshipId) return relation.friendshipId;
    throw new ApiError("Lời mời không còn tồn tại. Hãy tải lại.", 404);
  }, [friendshipStatuses]);
  const acceptFriend = useCallback((id: string) => perform(async () => {
    const friendshipId = await friendshipIdOf(id);
    await api.request(`/api/users/friend-requests/${encodeURIComponent(friendshipId)}/accept`, { method: "PUT" });
    setFriends(current => [...new Set([...current, id])]); setFollowing(current => [...new Set([...current, id])]); setRequests(current => current.filter(user => user !== id)); requestCache.current.delete(id); setRelation(id, { status: "FRIENDS", friendshipId });
  }), [perform, friendshipIdOf, setRelation]);
  const declineFriend = useCallback((id: string) => perform(async () => {
    const friendshipId = await friendshipIdOf(id);
    await api.request(`/api/users/friend-requests/${encodeURIComponent(friendshipId)}/decline`, { method: "PUT" });
    setRequests(current => current.filter(user => user !== id)); requestCache.current.delete(id); setRelation(id, NO_RELATION);
  }), [perform, friendshipIdOf, setRelation]);
  const cancelFriendRequest = useCallback((id: string) => perform(async () => {
    const friendshipId = await friendshipIdOf(id);
    await api.request(`/api/users/friend-requests/${encodeURIComponent(friendshipId)}/decline`, { method: "PUT" });
    setRequests(current => current.filter(user => user !== id)); requestCache.current.delete(id); setRelation(id, NO_RELATION);
  }), [perform, friendshipIdOf, setRelation]);
  const requestFriend = useCallback((id: string) => perform(async () => {
    const dto = await api.request<FriendshipDto>(`/api/users/${encodeURIComponent(id)}/friend-request`, { method: "POST" });
    setRelation(id, { status: "PENDING_SENT", friendshipId: dto?.id || null }); writeToast("Đã gửi lời mời kết bạn.");
  }), [perform, setRelation]);
  // AC2: a revoked relationship must drop what Backend just hid, not merely stop painting it.
  // The ids are read from the latest committed cache and the writes are functional, so a
  // hydratePosts/loadProfile commit that lands while the request is in flight survives.
  const purgeRelationship = useCallback((targetId: string, change: "unfriend" | "block") => {
    const revoked = revokedPostIds({ posts: postCache.current.posts, feedIds: postCache.current.feedIds, profilePostIds: postCache.current.profilePostIds }, targetId, change);
    if (revoked.size) {
      setPosts(current => current.filter(post => !revoked.has(post.id)));
      setFeedIds(current => current.filter(id => !revoked.has(id)));
      updateSaved(current => current.filter(id => !revoked.has(id)));
    }
    setProfilePostIds(current => {
      const cached = current[targetId];
      if (change === "block") return cached && !cached.length ? current : { ...current, [targetId]: [] };
      if (cached === undefined) return current;
      const kept = cached.filter(id => !revoked.has(id));
      return kept.length === cached.length ? current : { ...current, [targetId]: kept };
    });
  }, [updateSaved]);
  const removeFriend = useCallback((id: string) => perform(async () => {
    await api.request(`/api/users/friends/${encodeURIComponent(id)}`, { method: "DELETE" });
    setFriends(current => current.filter(user => user !== id)); setRelation(id, NO_RELATION); purgeRelationship(id, "unfriend");
    void refreshData().catch(() => { /* the purge already removed what Backend revoked */ });
  }), [perform, setRelation, purgeRelationship, refreshData]);
  const blockUser = useCallback((id: string) => perform(async () => {
    await api.request(`/api/users/${encodeURIComponent(id)}/block`, { method: "POST" });
    try {
      await api.request(`/api/users/${encodeURIComponent(id)}/follow`, { method: "DELETE" });
    } catch (failure) {
      if (failure instanceof SessionChangedError) throw failure;
    }
    blockedRef.current.add(id);
    setBlocked(current => [...new Set([...current, id])]); setFriends(current => current.filter(user => user !== id));
    setRequests(current => current.filter(user => user !== id)); setFollowing(current => current.filter(user => user !== id));
    requestCache.current.delete(id); setRelation(id, NO_RELATION);
    // AT-37: `conversations[id]` is deliberately untouched — prior chat history stays readable.
    purgeRelationship(id, "block");
    void refreshData().catch(() => { /* the purge already removed what Backend revoked */ });
    writeToast("Đã chặn người dùng. Tin nhắn và bình luận trước đó vẫn được giữ lại.");
  }), [perform, setRelation, purgeRelationship, refreshData]);
  const unblockUser = useCallback((id: string) => perform(async () => {
    await api.request(`/api/users/${encodeURIComponent(id)}/block`, { method: "DELETE" });
    blockedRef.current.delete(id);
    setBlocked(current => current.filter(user => user !== id));
    void refreshData().catch(() => { /* the blocked list already dropped the row */ });
    writeToast("Đã bỏ chặn người dùng.");
  }), [perform, refreshData]);
  const openConversation = useCallback((userId: string) => perform(async () => {
    const selfId = api.getSession()?.accountId || ""; await ensureProfiles([userId]);
    const dto = await api.request<ConversationDto>("/api/chat/conversations", { method: "POST", body: { participantIds: [userId] } }), data = await pages<MessageDto>(`/api/chat/conversations/${encodeURIComponent(dto.id)}/messages`);
    await api.request(`/api/chat/conversations/${encodeURIComponent(dto.id)}/read`, { method: "POST" }); conversationIndex.current.set(dto.id, userId);
    data.forEach(message => knownMessageIds.current.add(message.id));
    // ponytail: existing UI renders full history; add windowed pagination when conversations grow.
    setConversations(current => ({ ...current, [userId]: { id: dto.id, participantId: userId, unread: 0, messages: mergeMessages(current[userId]?.messages || [], data.slice().reverse().map(message => toMessage(message, selfId))) } }));
  }), [perform, ensureProfiles]);
  const receiveMessage = useCallback(async (dto: MessageDto) => {
    const selfId = api.getSession()?.accountId; if (!selfId) return;
    let userId = conversationIndex.current.get(dto.conversationId); if (!userId) { await loadConversations(); userId = conversationIndex.current.get(dto.conversationId); } if (!userId) return;
    const key = userId, message = toMessage(dto, selfId);
    knownMessageIds.current.add(dto.id);
    const reading = window.location.pathname === `/messages/${encodeURIComponent(key)}`;
    if (reading && !message.own) {
      void api.request(`/api/chat/conversations/${encodeURIComponent(dto.conversationId)}/read`, { method: "POST" }).catch(failure => {
        if (!(failure instanceof SessionChangedError)) writeToast("Đã nhận tin. Chưa đồng bộ được trạng thái đã đọc.");
      });
    }
    setConversations(current => { const chat = current[key] || { id: dto.conversationId, participantId: key, unread: 0, messages: [] }; if (chat.messages.some(item => item.id === dto.id)) return current; return { ...current, [key]: { ...chat, messages: [...chat.messages, message], unread: reading ? 0 : chat.unread + (message.own ? 0 : 1) } }; });
    const pending = pendingSends.current.get(dto.conversationId);
    if (pending && !pending.knownIds.has(dto.id) && dto.senderId === selfId && (dto.content || "") === pending.text && (dto.mediaUrl || undefined) === pending.mediaUrl) { clearTimeout(pending.timeout); pending.resolve(); pendingSends.current.delete(dto.conversationId); }
  }, [loadConversations]);
  const sendMessage = useCallback((userId: string, text: string, metadata: { mediaUrl?: string } = {}) => perform(async () => {
    await ensureProfiles([userId]); const conversation = await api.request<ConversationDto>("/api/chat/conversations", { method: "POST", body: { participantIds: [userId] } }); conversationIndex.current.set(conversation.id, userId);
    const socket = chatSocket.current; if (!socket) throw new ApiError("Chat đang khởi tạo kết nối. Nội dung vẫn được giữ lại, hãy thử lại.", 0); await socket.connect();
    if (pendingSends.current.has(conversation.id)) throw new ApiError("Tin nhắn trước đang chờ backend xác nhận.", 0);
    await new Promise<void>((resolve, reject) => {
      const timeout = setTimeout(() => { pendingSends.current.delete(conversation.id); reject(new ApiError("Chưa nhận được xác nhận gửi tin. Hãy kiểm tra lịch sử trước khi thử lại.", 0)); }, 12_000);
      pendingSends.current.set(conversation.id, { text: text.trim(), ...metadata, knownIds: new Set(knownMessageIds.current), resolve, reject, timeout });
      try { socket.send("/app/chat.send", { conversationId: conversation.id, content: text.trim(), ...metadata }); } catch (failure) { clearTimeout(timeout); pendingSends.current.delete(conversation.id); reject(failure); }
    });
  }), [perform, ensureProfiles]);
  const sharePost = useCallback((id: string, recipients: string[], from: { x: number; y: number }) => perform(async () => {
    const link = `${window.location.origin}/post/${encodeURIComponent(id)}`; for (const recipient of [...new Set(recipients)]) await sendMessage(recipient, link); setShareFlight({ id: ++shareCounter.current, from }); return true;
  }), [perform, sendMessage]);
  const readNotifications = useCallback((ids: string[]) => perform(async () => { await Promise.all(ids.map(id => api.request(`/api/notifications/${encodeURIComponent(id)}/read`, { method: "PUT" }))); setNotifications(current => current.map(item => ids.includes(item.id) ? { ...item, unread: false } : item)); }), [perform]);
  useEffect(() => {
    void Promise.resolve().then(() => {
      api.restoreSession();
      const storedLocale = loadStoredLocale();
      setLocaleState(storedLocale);
      if (typeof document !== "undefined") document.documentElement.lang = storedLocale;
      try {
        const storedTheme = localStorage.getItem("vibesocial_theme");
        if (storedTheme === "dark" || storedTheme === "light") setThemeState(storedTheme);
      } catch { /* ignore private-browsing storage errors */ }
      setReady(true);
    });
  }, []);
  useEffect(() => {
    if (!ready) return;
    let active = true;
    const urls = objectURLs.current;
    void Promise.resolve().then(async () => {
      if (!active) return;
      profileCache.current.clear(); profilePending.current.clear(); profileLoadSeqRef.current.clear(); blockedRef.current.clear(); conversationIndex.current.clear(); requestCache.current.clear();
      fetchedPlaceIds.current.clear();
      savedInFlightRef.current.clear();
      savedLoadSeqRef.current++;
      knownMessageIds.current.clear();
      uploadedFiles.current = new WeakMap();
      setPeople([emptySelf]); setPosts([]); setFeedIds([]); setConversations({}); setPlacesById({}); setPlaceRevisions({}); setReviewRatingRevisions({});
      setFriends([]); setRequests([]); setFollowing([]); updateSaved([]); setSavedSynced(false); setNotifications([]); setError(""); setLoading(false);
      // Review Focus #5: Account A's blocks and relations must never survive into Account B.
      setBlocked([]); setFriendshipStatuses({}); setProfilePostIds({});
      writePreview(null); setDraftAccount(""); setPreferences({ audience: "Public", notifications: true });
      if (!session?.accountId) { setComposerDraft({ text: "", attachments: [], audience: null }); setMessageDrafts({}); return; }
      try {
        const raw = localStorage.getItem(`vibesocial.drafts.${session.accountId}`), stored = raw ? JSON.parse(raw) : {};
        setComposerDraft({ text: typeof stored.text === "string" ? stored.text : "", attachments: [], audience: typeof stored.audience === "string" ? normalizeAudiencePreference(stored.audience) : null });
        setMessageDrafts(stored.messages && typeof stored.messages === "object" ? Object.fromEntries(Object.entries(stored.messages).filter((entry): entry is [string, string] => typeof entry[1] === "string")) : {});
        if (stored.preferences && typeof stored.preferences.audience === "string") setPreferences({ audience: normalizeAudiencePreference(stored.preferences.audience), notifications: stored.preferences.notifications !== false });
        setThemeState(localStorage.getItem("vibesocial_theme") === "dark" ? "dark" : "light");
      } catch { setStorageError("Không đọc được tùy chọn trình duyệt. Dữ liệu server không bị ảnh hưởng."); }
      setDraftAccount(session.accountId);
      try { await refreshData(); } catch { /* Retry banner displays errors; failed authentication clears the session. */ }
    });
    return () => { active = false; urls.forEach((_, url) => URL.revokeObjectURL(url)); urls.clear(); };
    // Only account identity owns the data lifecycle; token rotation must preserve loaded data.
  }, [ready, session?.accountId, refreshData, updateSaved]);
  useEffect(() => {
    if (!ready || !session?.accountId) return;
    let active = true;
    let bootRetry: ReturnType<typeof setTimeout> | undefined;
    const endpoint = (path: string) => {
      const base = process.env.NEXT_PUBLIC_WS_BASE_URL || api.baseUrl || window.location.origin, url = new URL(`${base.replace(/\/$/, "")}${path}/websocket`);
      url.protocol = url.protocol === "https:" || url.protocol === "wss:" ? "wss:" : "ws:"; url.searchParams.set("token", api.getSession()?.accessToken || ""); return url.toString();
    };
    const boot = () => { void api.request("/api/auth/me").then(() => {
      if (!active) return;
      const chat = new StompConnection({ url: () => endpoint("/ws"), destination: "/user/queue/messages", onStatus: connected => {
        setChatConnected(connected);
        if (connected) void loadConversations().catch(failure => { if (!(failure instanceof SessionChangedError)) writeToast("Đã nối lại chat. Chưa tải bù được lịch sử; hãy mở lại cuộc trò chuyện để thử lại."); });
        if (!connected) {
          pendingSends.current.forEach(pending => { clearTimeout(pending.timeout); pending.reject(new ApiError("Kết nối chat bị ngắt trước khi xác nhận. Nội dung vẫn được giữ lại.", 0)); });
          pendingSends.current.clear();
        }
      }, onMessage: data => { void receiveMessage(data as MessageDto).catch(() => {}); },
      // AT-37: a remote block arrives as a STOMP ERROR frame and the socket closes immediately after,
      // so the reason has to be attached to every in-flight send before onStatus(false) overwrites it
      // with the generic disconnect copy. A real network drop never carries a reason.
      onError: message => {
        const translated = mapRelationshipError(message, "message");
        writeToast(translated);
        const status = /block|blocked|chặn/i.test(message) ? 403 : 0;
        pendingSends.current.forEach(pending => { clearTimeout(pending.timeout); pending.reject(new ApiError(translated, status)); });
        pendingSends.current.clear();
      } });
      const notify = new StompConnection({ url: () => endpoint("/ws-notifications"), destination: "/user/queue/notifications", onMessage: () => { void refreshNotifications().catch(() => {}); } });
      chatSocket.current = chat; notificationSocket.current = notify; void chat.connect().catch(() => {}); void notify.connect().catch(() => {});
    }).catch(failure => {
      if (!active || !api.getSession()) return;
      if (!(failure instanceof SessionChangedError)) writeToast("Chưa kết nối được realtime. Đang thử lại; bản nháp vẫn được giữ.");
      bootRetry = setTimeout(boot, 5000);
    }); }; boot();
    const polling = setInterval(() => {
      if (!active || !api.getSession()) return;
      void refreshNotifications().catch(() => {}); if (!chatSocket.current?.isConnected()) void loadConversations().catch(() => {});
    }, 15_000);
    const sends = pendingSends.current;
    return () => {
      active = false; clearTimeout(bootRetry); clearInterval(polling); chatSocket.current?.disconnect(); notificationSocket.current?.disconnect(); chatSocket.current = null; notificationSocket.current = null;
      sends.forEach(pending => { clearTimeout(pending.timeout); pending.reject(new SessionChangedError()); }); sends.clear();
    };
    // Reconnect reads the latest token; do not restart sockets on token refresh.
  }, [ready, session?.accountId, receiveMessage, refreshNotifications, loadConversations]);
  useEffect(() => {
    if (!draftAccount || draftAccount !== session?.accountId) return;
    try { localStorage.setItem(`vibesocial.drafts.${draftAccount}`, JSON.stringify({ text: composerDraft.text, audience: composerDraft.audience, messages: messageDrafts, preferences })); }
    catch { /* A failed draft save must never replace server data. */ }
  }, [draftAccount, session?.accountId, composerDraft.text, composerDraft.audience, messageDrafts, preferences]);
  useEffect(() => { postCache.current = { posts, feedIds, profilePostIds }; savedRef.current = saved; }, [posts, feedIds, profilePostIds, saved]);
  useEffect(() => {
    if (!ready) return;
    const missingPlaceIds = [...new Set(
      posts
        .map(post => post.placeId)
        .filter((id): id is string => !!id && !fetchedPlaceIds.current.has(id)),
    )];
    if (!missingPlaceIds.length) return;
    missingPlaceIds.forEach(id => fetchedPlaceIds.current.add(id));
    const version = api.getVersion();
    void Promise.all(
      missingPlaceIds.map(async placeId => {
        try {
          await loadPlaceSummary(placeId, version);
        } catch {
          fetchedPlaceIds.current.delete(placeId);
        }
      }),
    );
  }, [ready, posts, loadPlaceSummary]);
  useEffect(() => { document.documentElement.dataset.theme = theme; document.documentElement.classList.toggle("dark", theme === "dark"); }, [theme]);
  useEffect(() => { document.documentElement.lang = locale; }, [locale]);
  useEffect(() => { if (!toast) return; const timer = setTimeout(() => writeToast(""), 4200); return () => clearTimeout(timer); }, [toast]);
  const setPreview = useCallback((value: Preview | null) => { if (value) previewFocus.current = document.activeElement as HTMLElement; writePreview(value); }, []);
  const trackObjectURL = useCallback((url: string, blob: Blob) => { objectURLs.current.set(url, blob); }, []);
  const releaseObjectURL = useCallback((url: string) => { if (objectURLs.current.delete(url)) URL.revokeObjectURL(url); }, []);
  const clearShareFlight = useCallback((id?: number) => setShareFlight(current => id === undefined || current?.id === id ? null : current), []);
  const login = useCallback(async (email: string, password: string) => { await api.login(email, password); }, []);
  const register = useCallback(async (input: { email: string; password: string; fullName: string; phone: string }) => { await api.register(input); }, []);
  const logout = useCallback(async () => { await api.logout(); }, []);
  const enrichedPosts = useMemo(
    () =>
      posts.map(post => {
        if (!post.placeId || post.location) return post;
        const placeName = placesById[post.placeId]?.name;
        return placeName ? { ...post, location: placeName } : post;
      }),
    [posts, placesById],
  );
  const feedPosts = useMemo(
    () =>
      feedIds
        .map(id => enrichedPosts.find(post => post.id === id))
        .filter((post): post is Post => !!post),
    [feedIds, enrichedPosts],
  );
  return {
    session, ready, loading: loading || !!session && people[0].id !== session.accountId, error, refreshData, login, register, logout,
    people, self: people.find(person => person.id === session?.accountId) || emptySelf,
    posts: enrichedPosts, feedPosts, placesById, placeRevisions, reviewRatingRevisions, hasMoreFeed, loadMoreFeed, conversations, friends, requests, following, saved, savedSynced, refreshSaved,
    blocked, friendshipStatuses, profilePostIds,
    notifications, preferences, setPreferences, theme, setTheme, locale, setLocale,
    preview, setPreview, previewFocus, composerDraft, setComposerDraft, messageDrafts, setMessageDrafts,
    storageStatus: locale === "en"
      ? "Drafts & preferences stay in this browser; account and social data live on the backend."
      : "Bản nháp/tùy chọn lưu theo tài khoản trên trình duyệt; dữ liệu nghiệp vụ lưu ở backend.", storageError,
    toast, setToast, shareFlight, clearShareFlight, chatConnected,
    createPost, createTypedPost, upgradePostVisibility, openComposer, openComposerForPlace, composerSignal,
    editPost, editSharePost, editReviewPost, submitCommunityRating, refreshPlaceSummary, deletePost, addComment, loadComments, editComment, deleteComment, reactToPost, toggleSave, reportPost,
    loadPost, loadProfile, clearProfilePosts, searchPeople, updateProfile, updateAvatar, updateCover, toggleFollow, acceptFriend, declineFriend, cancelFriendRequest, requestFriend, removeFriend, blockUser, unblockUser,
    openConversation, sendMessage, sharePost, readNotifications,
    uploadMedia, trackObjectURL, releaseObjectURL,
  };
}
type RawSocialState = ReturnType<typeof useSocialState>;
export type SocialContextValue = Omit<
  RawSocialState,
  | "clearProfilePosts"
  | "placesById"
  | "placeRevisions"
  | "openComposer"
  | "reviewRatingRevisions"
  | "refreshPlaceSummary"
  | "editSharePost"
  | "editReviewPost"
  | "submitCommunityRating"
  | "savedSynced"
  | "refreshSaved"
  | "toggleSave"
> & {
  clearProfilePosts?: RawSocialState["clearProfilePosts"];
  placesById?: RawSocialState["placesById"];
  placeRevisions?: RawSocialState["placeRevisions"];
  openComposer?: RawSocialState["openComposer"];
  reviewRatingRevisions?: RawSocialState["reviewRatingRevisions"];
  refreshPlaceSummary?: RawSocialState["refreshPlaceSummary"];
  editSharePost?: RawSocialState["editSharePost"];
  editReviewPost?: RawSocialState["editReviewPost"];
  submitCommunityRating?: RawSocialState["submitCommunityRating"];
  savedSynced?: RawSocialState["savedSynced"];
  refreshSaved?: RawSocialState["refreshSaved"];
  toggleSave: (id: string) => Promise<ToggleSaveResult | void>;
};
const SocialContext = createContext<SocialContextValue | null>(null);
export function SocialProvider({ children }: { children: ReactNode }) {
  const state = useSocialState();
  return <SocialContext.Provider value={state}><MotionConfig reducedMotion="user">{state.ready ? children : <main className="empty-state" role="status" aria-busy="true">Đang khôi phục phiên…</main>}</MotionConfig></SocialContext.Provider>;
}
export function useSocial() { const state = useContext(SocialContext); if (!state) throw new Error("SocialProvider missing"); return state; }
