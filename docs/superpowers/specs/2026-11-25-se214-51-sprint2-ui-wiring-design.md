# SE214-51 Sprint 2 Backend-to-Frontend UI Wiring Design Spec

**Date:** 2026-11-25  
**Branch / Worktree:** `SE214-51` (`D:\SocialMediaPlatform\wt-se214-51`, branched from `origin/main` `9f553ba`)  
**Jira / Sprint 2 Features Wired:**
- `SE214-31` — Community Rating on `REVIEW` posts & Place score refresh (`FR-12`, `FR-13`)
- `SE214-32` & `SE214-63` — Typed `SHARE` & `REVIEW` Editing (max 2 edits, `expectedVersion`, `Idempotency-Key`)
- `SE214-60` — Place Closure Rules (`TEMPORARILY_CLOSED`, `PERMANENTLY_CLOSED`, `RELOCATED`) across UI surfaces (`FR-21`, `BR-37`, `BR-40`, `AT-23`, `AT-49`)

---

## 1. Intent & Context

Sprint 2 Java backend services (`post-service`, `comment-service`, `reaction-service`) on `origin/main` already enforce Community Rating (`PUT /api/reviews/{id}/community-rating`, `GET /api/reviews/{id}/rating-summary`, `GET /api/places/{id}/rating`), typed post editing with a strict 2-edit cap (`PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`), and Place closure rules (`TEMPORARILY_CLOSED` vs `PERMANENTLY_CLOSED` / `RELOCATED`). On the Spatial Bento frontend (`PR #76`, VI/EN i18n, Light/Dark themes), `PostCard` still hides edit on typed `SHARE`/`REVIEW` posts (leftover from commit `7ef0fde`), Community Rating has no UI, and closed-place archive states lack explicit card/detail banners and client-side guards.

This spec wires all three merged Sprint 2 backend capabilities cleanly into `frontend-web/` while respecting strict parallel-branch isolation with Track B (`SE214-43`).

---

## 2. Verified Live Java Backend Contracts

All endpoints, status codes, headers, and field schemas below were verified directly against `services/post-service`, `services/comment-service`, and `services/reaction-service` on `origin/main`:

### 2.1 Community Rating (`ReviewRatingController`, `ReviewRatingService`, `ReviewScoring`)
- **`PUT /api/reviews/{id}/community-rating`**
  - Headers: `Authorization: Bearer ...`, `Idempotency-Key` (1–128 chars; `400 BAD_REQUEST` if missing/invalid).
  - Body: **strictly** `{ "score": integer 1..5 }` (`body.size() != 1` or out-of-range -> `422 INVALID_REVIEW_SCORE`).
  - Behavior: 1 rating per `(review_post_id, rater_id)`. Updating changes the existing row without incrementing `communityCount`. Repeating the identical score does not bump `summaryVersion`.
  - Response (`200 OK`, `Cache-Control: no-store, private`): `ReviewRatingSummary`
    - `reviewId: string`
    - `authorScore: number` ($A$, 1..5)
    - `communityCount: number` ($n \ge 0$)
    - `communityAverage: number | null` ($C$; `null` when $n = 0$)
    - `reviewScore: number` ($P = A$ when $n = 0$; $P = 0.5 A + 0.5 C$ when $n > 0$)
    - `weight: number` ($w = 1 + \log_2(1 + n)$)
    - `myScore?: number | null` (present for authenticated personal viewer; omitted for guests)
    - `summaryVersion: number`
  - Error codes: `401 UNAUTHENTICATED`, `400 BAD_REQUEST`, `403 SELF_RATING_NOT_ALLOWED`, `403 PERMISSION_DENIED`, `404 RESOURCE_NOT_FOUND`, `409 IDEMPOTENCY_KEY_REUSED`, `422 INVALID_REVIEW_SCORE`, `422 REVIEW_NOT_RATEABLE` (`ANONYMOUS_READ_ONLY` outsider on `FRIENDS` review, or non-interactive Place), `503 SERVICE_UNAVAILABLE`.
- **`GET /api/reviews/{id}/rating-summary`**
  - Anonymous allowed for `PUBLIC` `PUBLISHED` `REVIEW`s; returns `ReviewRatingSummary` (`myScore` omitted when unauthenticated).
  - `404 RESOURCE_NOT_FOUND` for unreadable, unpublished, non-`REVIEW`, or blocked targets.
- **`GET /api/places/{id}/rating`**
  - Response (`200 OK`): `{ placeId, rating: number | null, nReview: number, summaryVersion: number }`.
  - Refreshes automatically when a `REVIEW` is community-rated or edited (`authorScore` updated).

### 2.2 Typed Edits (`ShareController`, `ReviewController`, `PlaceLinkedPostPayload`, `PlaceLinkedPostService`)
- **`PATCH /api/shares/{id}`**
  - Headers: `Authorization: Bearer ...`, `Idempotency-Key` (1–128 chars).
  - Body (`SHARE_PATCH_FIELDS` strict allowlist): `{ expectedVersion: number (>= 1), content?: string (non-blank), mediaIds?: string[] (<= 20 unique) }`. Sending `postType`, `placeId`, `placeProposalId`, `visibility`, `review`, a blank `content`, or an empty `{ expectedVersion }` returns `422 INVALID_POST_PAYLOAD`. Note: because `content` cannot be sent blank and omitting `content` retains the existing text, an already non-blank `SHARE.content` cannot be cleared to blank; a media-only `SHARE` that started blank must omit `content` unless adding new text.
  - Rules: max `2` edits total across `content` + `mediaIds`; changing both in one save consumes `1` edit; saving no effective change consumes `0` edits; Place `recordStatus` must be `ACTIVE` and `businessStatus` must be `ACTIVE` or `TEMPORARILY_CLOSED` (`PERMANENTLY_CLOSED` / `RELOCATED` -> `409 PLACE_CLOSED`).
  - Response (`200 OK`): `{ postId, postType: "SHARE", editCount, remainingEdits, version, content?, mediaUrls }`.
- **`PATCH /api/reviews/{id}`**
  - Headers: `Authorization: Bearer ...`, `Idempotency-Key` (1–128 chars).
  - Body (`REVIEW_PATCH_FIELDS`): `{ expectedVersion: number (>= 1), content?: string (non-blank), authorScore?: number (1..5), attributes?: { attributeId: string, score: number (1..5) }[] (<= 12 unique) }`. **`mediaIds` is forbidden** (`422 INVALID_POST_PAYLOAD`); blank `content` returns `422 INVALID_POST_PAYLOAD` (so existing non-blank `content` cannot be cleared to blank); changing `postType`, `placeId`, `placeProposalId`, or `visibility` returns `422 IMMUTABLE_FIELD`.
  - Rules: max `2` edits combined across `content`, `authorScore`, `attributes`; no-op consumes `0` edits; Place `recordStatus` must be `ACTIVE` and `businessStatus` must be strictly `ACTIVE` (`TEMPORARILY_CLOSED`, `PERMANENTLY_CLOSED`, `RELOCATED` -> `409 PLACE_CLOSED`).
  - Response (`200 OK`): `{ reviewId, postId, editCount, remainingEdits, version, ratingRecalculation: "NOT_NEEDED" }` (Place rating refreshes on read via `GET /api/places/{id}/rating`).
- **Shared Edit Error Codes:** `400 BAD_REQUEST`, `401 UNAUTHENTICATED`, `403 PERMISSION_DENIED`, `404 RESOURCE_NOT_FOUND` / `PLACE_NOT_FOUND`, `409 CONCURRENT_MODIFICATION` (`details: { currentVersion, editCount }`), `409 SHARE_EDIT_LIMIT_REACHED` / `REVIEW_EDIT_LIMIT_REACHED` (`details: { currentVersion, editCount }`), `409 PLACE_CLOSED` (`details: { businessStatus }`), `409 IDEMPOTENCY_KEY_REUSED`, `422 INVALID_POST_PAYLOAD` / `INVALID_REVIEW_SCORE` / `INVALID_ATTRIBUTE` / `IMMUTABLE_FIELD`.
- **One-way Visibility Upgrade (`PATCH /api/posts/{id}/visibility`)**: Still restricted to `FRIENDS -> PUBLIC` on `PUBLISHED` typed posts when Place is `ACTIVE` or `TEMPORARILY_CLOSED` (`PERMANENTLY_CLOSED` / `RELOCATED` -> `409 PLACE_CLOSED`).

### 2.3 Place Closure Rules (`PlaceClosureRulesTest`, `PlaceLinkedPostService`, `CommentTargetAccessService`, `ReactionTargetAccessService`)
| Place `businessStatus` | Create `SHARE` | Create `REVIEW` | Edit `SHARE` | Edit `REVIEW` | Visibility Upgrade | Comments / Reactions / Community Rating | History Read |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `ACTIVE` | Allowed | Allowed (30d cooldown) | Allowed (<=2) | Allowed (<=2) | Allowed (`FRIENDS -> PUBLIC`) | Allowed (subject to privacy/block/self-rating) | Allowed |
| `TEMPORARILY_CLOSED` | Allowed | **Blocked** (`409 PLACE_CLOSED`) | Allowed (<=2) | **Blocked** (`409 PLACE_CLOSED`) | Allowed (`FRIENDS -> PUBLIC`) | Allowed (`interactive` = true) | Allowed |
| `PERMANENTLY_CLOSED` / `RELOCATED` | **Blocked** (`409 PLACE_CLOSED`) | **Blocked** (`409 PLACE_CLOSED`) | **Blocked** (`409 PLACE_CLOSED`) | **Blocked** (`409 PLACE_CLOSED`) | **Blocked** (`409 PLACE_CLOSED`) | **Blocked** (`409 PLACE_CLOSED` / `422 REVIEW_NOT_RATEABLE`) | **Allowed** (privacy & blocks preserved) |

---

## 3. Architectural Design (Ponytail Minimalism)

1. **Contract & Error Boundary (`src/lib/*`):**
   - Extend `ApiError` in `api-client.ts` to preserve `details?: Record<string, unknown>` from error envelopes.
   - Add `ReviewRatingSummary`, `parseReviewRatingSummary`, `isPlaceInteractionClosed`, localized `businessStatusLabel(status, locale)`, and optional `editCount`/`version` parsing on `PlacePostFull` in `place-contract.ts`.
   - Keep `canLegacyEditPost(post)` unchanged for legacy posts; add `getTypedEditEligibility`, `extractMediaIdFromUrl` (`/api/media/{id}/content/...`), `buildSharePatchBody`, `buildReviewPatchBody`, closure-aware `canUpgradeVisibility(post, placeBusinessStatus?)`, and localized `mapTypedPostError(error, context, locale)` in `place-post-contract.ts`.
   - Hydrate `editCount` and `reviewAttributes` onto `Post` in `backend.ts` / `types.ts` / `adapters.ts`.
   - Group all new bilingual keys in `src/lib/i18n.ts` under a single `// Sprint 2 UI wiring: rating, edit, closure` section in both `VI_DICTIONARY` and `EN_DICTIONARY`.

2. **Provider Actions (`src/components/social-provider.tsx`):**
   - Return the hydrated `Post | null` from `loadPost(id)`.
   - Add `refreshPlaceSummary(placeId)` to re-fetch `/api/places/{id}` + `/api/places/{id}/rating` and update `placesById`.
   - Add `editSharePost(id, body, idempotencyKey)`, `editReviewPost(id, body, idempotencyKey)` (syncing `posts`, re-fetching `GET /api/posts/{id}` when needed, refreshing place summary and bumping a per-review `ratingRevision` on score change), and `submitCommunityRating(reviewId, score, idempotencyKey, placeId?)` (refreshing place summary).
   - Sync `loadPost(id)` automatically before rethrowing on `409 CONCURRENT_MODIFICATION` or `*_EDIT_LIMIT_REACHED`, and `refreshPlaceSummary(placeId)` on `409 PLACE_CLOSED`.

3. **Reusable Community Rating Component (`src/components/review-community-rating.tsx`):**
   - Single shared component mounted inside both `PostCard` (published `REVIEW` cards) and `PlaceDetail` (only `FULL` `REVIEW` cards on `/places/[id]` — never `ANONYMOUS_READ_ONLY`, whose summary endpoint returns `404`).
   - Fetches `GET /api/reviews/{id}/rating-summary` (`anonymous: !authenticated`), renders compact Bento metrics (`reviewScore` $P$, `authorScore` $A$, `communityAverage` $C$ with `communityCount` $n$, `weight` $w$), degrades silently without `role="alert"` on `404`/`401`/`501`, and provides an interactive 1–5 star selector (`myScore`) with `Idempotency-Key` retry protection.
   - Disables or hides interactive stars when `own === true`, `!authenticated`, `canRate === false`, or `placeClosed === true`, with clear VI/EN status text and honest error handling.

4. **Typed Edit & Closure Archive UX (`post-card.tsx`, `place-detail.tsx`, `composer.tsx`):**
   - **`PostCard`:** Restores typed edit for published own `SHARE` & `REVIEW` posts alongside the existing `FRIENDS -> PUBLIC` one-way upgrade. Menu shows remaining edit count (`Còn X/2 lượt` / `X/2 edits left`) and disables cleanly at `editCount >= 2` or when Place closure blocks that post type (`TEMPORARILY_CLOSED` for `REVIEW`; `PERMANENTLY_CLOSED`/`RELOCATED` or non-`ACTIVE` `recordStatus` for both). Opening the dialog hydrates `editCount`/`version`/`reviewAttributes` via `loadPost(post.id)` when absent from feed/profile DTOs, and hydrates `placesById[post.placeId]` via `refreshPlaceSummary(post.placeId)` when `categoryId` is missing on a `REVIEW`. `SHARE` edit supports `content` + media add/remove (up to 20, preserving legacy external URLs on content-only edits, blocking mixed external+new media mutations, and allowing replacement once all legacy external URLs are removed); `REVIEW` edit supports `content` + `authorScore` (1–5) + existing `DeepReviewSection` (never sending `mediaIds`). Renders a read-only archive banner (`data-testid="post-closure-banner"`, `role="status"`) and disables reactions/new comments/reply/edit-comment when `isPlaceInteractionClosed(place)` is true, while preserving prior comments & localized `PLACE_CLOSED` error feedback.
   - **`PlaceDetail`:** Renders `data-testid="place-closure-banner"` (`role="status"`) for `TEMPORARILY_CLOSED` (amber notice: SHARE + existing interactions allowed, REVIEW blocked) and `PERMANENTLY_CLOSED` / `RELOCATED` (danger/archive notice: read-only archive, all new mutations locked), localizes status pills, updates `#placeWritePostBtn` copy for `TEMPORARILY_CLOSED`, and refreshes `/api/places/{id}/rating` immediately when a review is community-rated.
   - **`Composer`:** Switches `REVIEW -> SHARE` when selecting a `TEMPORARILY_CLOSED` Place, disables `#postTypeTabREVIEW` with `data-testid="composer-closure-notice"` (`role="status"`), and disables `#sendPostBtn` with a `role="alert"` banner if a `PERMANENTLY_CLOSED` / `RELOCATED` Place is targeted.

---

## 4. Strict File Boundaries & Scope Guard

- **Permitted paths:** `frontend-web/**` and `docs/superpowers/**` only.
- **Forbidden paths (zero edits):** `services/**`, `infra/**`, `frontend-web/src/components/app-shell.tsx`, `frontend-web/src/app/pages/**`.
- **Responsive, Theme & Accessibility Parity:** All new banners, rating widgets, and edit modal controls must use existing Spatial Bento CSS variables (`--surface-subtle`, `--border-subtle`, `--accent`, `--score-amber`, `--danger`) across both `light` (`Mineral Mist`) and `dark` (`Deep Sonar`) themes, both `vi` and `en` locales, desktop (`1440×900`) and mobile (`375×812`) with zero horizontal overflow.
- **RAM-Saving Verification Guard:** Run `npm run test:unit` after each task; run heavy `npm run build` and `npm run test:connected` (Chrome E2E) only at final verification with `NODE_OPTIONS=--max-old-space-size=1536`, never concurrently with another worktree.
