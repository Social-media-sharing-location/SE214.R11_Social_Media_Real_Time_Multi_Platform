# SE214-51 Sprint 2 Backend-to-Frontend UI Wiring Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Wire Community Rating (`SE214-31`), 2-edit typed `SHARE`/`REVIEW` editing (`SE214-32`, `SE214-63`), and Place closure enforcement (`SE214-60`) into the Spatial Bento `frontend-web` UI with full VI/EN i18n, Light/Dark styling, unit coverage, and connected Chrome E2E tests.

**Architecture:** Extend `api-client.ts`, `place-contract.ts`, `place-post-contract.ts`, `adapters.ts`, and grouped `i18n.ts` contracts first, then expose typed edit, community rating, and place summary refresh actions from `SocialProvider`. Mount a shared `ReviewCommunityRating` widget in both `PostCard` and `PlaceDetail`, restore typed `SHARE`/`REVIEW` edit dialogs in `PostCard` with live `2 - editCount` tracking and closure guards, add closure banners/guards across `PlaceDetail`, `PostCard`, and `Composer`, and verify against an updated `backend-fixture.mjs` + `node:test` + Chrome E2E.

**Tech Stack:** Next.js 16.4.3 App Router (`--webpack`), React 19.3, TypeScript 6.0, Tailwind CSS 4, Radix UI / shadcn (`Dialog`, `Button`, `Textarea`), `lucide-react`, `node --experimental-strip-types --test`, Python 3.12 Chrome CDP (`tests/run_connected.py`).

**Spec:** `docs/superpowers/specs/2026-11-25-se214-51-sprint2-ui-wiring-design.md`

## Global Constraints

- **Worktree & Boundaries:** Implement inside `D:\SocialMediaPlatform\wt-se214-51` (branch `SE214-51`). ONLY modify `frontend-web/**` and `docs/superpowers/**`. NEVER modify `services/**`, `infra/**`, `frontend-web/src/components/app-shell.tsx`, or anything under `frontend-web/src/app/pages/**`.
- **Isolated `i18n.ts` Edits:** Keep all new `VI_DICTIONARY` and `EN_DICTIONARY` keys grouped under a dedicated `// Sprint 2 UI wiring: rating, edit, closure` comment block in `frontend-web/src/lib/i18n.ts` with 100% key parity (`i18n.test.mjs`).
- **Commit Rules (`.github/scripts/validate_pr.py`):** Every commit subject MUST match `(?:feat|fix|refactor|chore|docs|test|perf|build)(?:\([a-z0-9][a-z0-9_-]*\))?!?: \S.*` (lowercase scope, no trailing period).
- **Exact Backend Contract Limits:**
  - `PUT /api/reviews/{id}/community-rating`: required `Idempotency-Key` (1–128), exact body `{ "score": integer 1..5 }`; response `{ reviewId, authorScore, communityCount, communityAverage, reviewScore, weight, myScore?, summaryVersion }`.
  - `PATCH /api/shares/{id}`: required `Idempotency-Key`, strict fields `{ expectedVersion, content?, mediaIds? }`, max `2` edits, allowed on `ACTIVE` and `TEMPORARILY_CLOSED`.
  - `PATCH /api/reviews/{id}`: required `Idempotency-Key`, fields `{ expectedVersion, content?, authorScore?, attributes? }`, **NO `mediaIds`**, max `2` edits, allowed ONLY on `ACTIVE`.
  - Closure behavior: `TEMPORARILY_CLOSED` allows `SHARE` create/edit, comments, reactions, community rating, and `FRIENDS -> PUBLIC` upgrade, while blocking `REVIEW` create/edit (`409 PLACE_CLOSED`). `PERMANENTLY_CLOSED` and `RELOCATED` block all new posts, edits, ratings, comments, reactions, and visibility upgrades while keeping history readable.
- **Standalone `node:vm` Harness Compatibility:** Every component imported by `node:vm` unit tests (`post-card.tsx`, `place-detail.tsx`, `composer.tsx`, `review-community-rating.tsx`) must tolerate mocked `useSocial()` omitting optional new methods/fields and have its imports wired into the test harness `require` map.
- **No Unapproved Dependencies & Full Theme/Locale/Responsive Parity:** Reuse `@/components/ui/dialog`, `@/components/ui/button`, `@/components/ui/textarea`, `DeepReviewSection`, and Spatial Bento CSS vars (`--surface-subtle`, `--border-subtle`, `--accent`, `--score-amber`, `--danger`) across light/dark themes, `vi`/`en`, `1440×900` desktop, and `375×812` mobile.

## Review Focus

1. **`SHARE` vs `REVIEW` patch field boundary violations (`422 INVALID_POST_PAYLOAD` / `IMMUTABLE_FIELD`):** Sending `mediaIds` in `PATCH /api/reviews/{id}`, sending `placeId`/`visibility`/`postType` in `PATCH /api/shares/{id}`, or sending `{ expectedVersion }` with no changed fields triggers `422`. Both `buildSharePatchBody` and `buildReviewPatchBody` enforce strict field sets and return `null` on no-op. *(Pinned in Tasks 2, 5)*
2. **Incomplete Feed DTOs & `409 CONCURRENT_MODIFICATION` / stale `version`:** Feed/profile DTOs on live Java may omit `editCount`, `version`, or `reviewAttributes`, or another tab may advance `version`. Opening typed Edit hydrates `GET /api/posts/{id}` when metadata is absent, and `409 CONCURRENT_MODIFICATION` / `*_EDIT_LIMIT_REACHED` syncs the post from `GET /api/posts/{id}` before letting the user retry. *(Pinned in Tasks 3, 5)*
3. **Self-rating, guest, and `ANONYMOUS_READ_ONLY` Community Rating guards (`403 SELF_RATING_NOT_ALLOWED` / `422 REVIEW_NOT_RATEABLE`):** Owners (`own`), guests (`!authenticated`), outsiders on `FRIENDS` reviews (`!canRate`), and posts at `PERMANENTLY_CLOSED`/`RELOCATED` places must never render interactive rating buttons or call `PUT /api/reviews/{id}/community-rating`, while still rendering read-only score summaries (tolerating absent `myScore` for guests). *(Pinned in Tasks 1, 4, 6)*
4. **`TEMPORARILY_CLOSED` vs `PERMANENTLY_CLOSED`/`RELOCATED` interaction & copy splits:** `TEMPORARILY_CLOSED` keeps `SHARE` create/edit, community rating, comments, reactions, and visibility upgrade enabled while locking `REVIEW` create/edit; `PERMANENTLY_CLOSED`/`RELOCATED` locks all writes/interactions, shows read-only archive banners, preserves existing comments, and translates unexpected `409 PLACE_CLOSED` rejections in VI/EN instead of leaking raw English `mapRelationshipError` text. *(Pinned in Tasks 2, 5, 6)*
5. **`node:vm` harness resilience & parallel-branch `i18n.ts` isolation:** Updating `post-card.tsx` and `place-detail.tsx` must not break existing VM test stubs (`bento-post-card.test.mjs`, `post-visibility-upgrade.test.mjs`, `block-cross-module-ux.test.mjs`, `place-detail.test.mjs`, `composer-share-review.test.mjs`), and `i18n.ts` additions remain cleanly grouped in one section. *(Pinned in Tasks 1, 4, 5, 6, 7)*

---

## File Structure Map

| File | Action | Responsibility |
| --- | --- | --- |
| `frontend-web/src/lib/api-client.ts` | Modify | Capture `envelope.details` on `ApiError` (`currentVersion`, `editCount`, `businessStatus`) |
| `frontend-web/src/lib/place-contract.ts` | Modify | `ReviewRatingSummary`, `parseReviewRatingSummary`, `isPlaceInteractionClosed`, localized `businessStatusLabel`, `editCount`/`version` on `PlacePostFull` |
| `frontend-web/src/lib/place-post-contract.ts` | Modify | Typed edit builders/validators (`SharePatchBody`, `ReviewPatchBody`), `extractMediaIdFromUrl`, `getTypedEditEligibility`, closure-aware `canUpgradeVisibility`, localized `mapTypedPostError` |
| `frontend-web/src/lib/backend.ts`, `types.ts`, `adapters.ts` | Modify | Hydrate `editCount` and `reviewAttributes` onto `Post` |
| `frontend-web/src/lib/i18n.ts` | Modify | Grouped `// Sprint 2 UI wiring: rating, edit, closure` VI/EN keys |
| `frontend-web/src/components/social-provider.tsx` | Modify | `refreshPlaceSummary`, `editSharePost`, `editReviewPost`, `submitCommunityRating`, `reviewRatingRevisions` |
| `frontend-web/src/components/review-community-rating.tsx` | Create | Shared Bento Community Rating breakdown (`A`, `C`, `n`, `P`, `w`) & 1–5 star `myScore` widget |
| `frontend-web/src/components/post-card.tsx` | Modify | Typed `SHARE`/`REVIEW` Edit modal (2-edit counter, media/attributes), `ReviewCommunityRating`, closure archive banner & `PLACE_CLOSED` error handling |
| `frontend-web/src/components/place-detail.tsx` | Modify | Closure banners (`TEMPORARILY_CLOSED`, `PERMANENTLY_CLOSED`, `RELOCATED`), localized status labels, `ReviewCommunityRating` + Place rating reload |
| `frontend-web/src/components/composer.tsx` | Modify | Disable `REVIEW` tab on `TEMPORARILY_CLOSED` target + closure notice; lock submit on `PERMANENTLY_CLOSED`/`RELOCATED` |
| `frontend-web/tests/backend-fixture.mjs` | Modify | Mirror Community Rating (`PUT`/`GET`), `ReviewScoring` recalculation, `PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`, closure enforcement |
| `frontend-web/tests/*.test.mjs`, `test_connected_*.py`, `run_connected.py` | Create/Modify | Unit tests + Chrome connected E2E suites |

---

### Task 1: Error Details, Rating/Closure Contracts, DTO Hydration & Bilingual Keys

**Files:**
- Modify: `frontend-web/src/lib/api-client.ts:6-10,139-150`
- Modify: `frontend-web/src/lib/place-contract.ts:27-70,100-175,273-355`
- Modify: `frontend-web/src/lib/backend.ts:5-32`, `frontend-web/src/lib/types.ts:57-81`, `frontend-web/src/lib/adapters.ts:42-65`
- Modify: `frontend-web/src/lib/i18n.ts:260-265,520-527`
- Test: `frontend-web/tests/api.test.mjs`, `frontend-web/tests/place-contract.test.mjs`, `frontend-web/tests/i18n.test.mjs`

**Interfaces:**
- Produces (`api-client.ts`): `ApiError` gains `readonly details?: Record<string, unknown>` (4th optional constructor param `details?: Record<string, unknown>`).
- Produces (`place-contract.ts`):
  - `export type ReviewRatingSummary = { reviewId: string; authorScore: number; communityCount: number; communityAverage: number | null; reviewScore: number; weight: number; myScore?: number | null; summaryVersion: number }`
  - `export function parseReviewRatingSummary(value: unknown): ReviewRatingSummary | null`
  - `export function isPlaceInteractionClosed(place: Pick<PlaceDetail, "businessStatus" | "recordStatus"> | { businessStatus?: string; recordStatus?: string } | null | undefined): boolean`
  - `export function businessStatusLabel(status: PlaceBusinessStatus, locale?: Locale): string`
  - `PlacePostFull` gains optional `editCount?: number; version?: number` parsed by `parsePlacePostRead`.
- Produces (`types.ts` / `adapters.ts`): `Post` gains `editCount?: number; reviewAttributes?: { attributeId: string; score: number }[]`.

- [ ] **Step 1: Write failing unit tests for `ApiError.details`, `parseReviewRatingSummary`, `isPlaceInteractionClosed`, localized `businessStatusLabel`, and `PostDto` hydration**

Add tests to `frontend-web/tests/api.test.mjs` (verifying `envelope.details` attaches to `ApiError`), `frontend-web/tests/place-contract.test.mjs` (verifying `parseReviewRatingSummary` with `communityCount: 0` & `> 0`, guest omitted `myScore`, invalid scores/types returning `null`, `isPlaceInteractionClosed` returning `true` only for `PERMANENTLY_CLOSED`, `RELOCATED`, or non-`ACTIVE` `recordStatus`, and `false` for `ACTIVE`/`TEMPORARILY_CLOSED`, and `businessStatusLabel(status, 'en')`), and `frontend-web/tests/place-post-contract.test.mjs` (verifying `toPost` hydrates `editCount` and `reviewAttributes`).

- [ ] **Step 2: Run targeted unit tests to verify failure**

Run: `node --experimental-strip-types --test tests/api.test.mjs tests/place-contract.test.mjs tests/i18n.test.mjs`
Expected: FAIL because `parseReviewRatingSummary`, `isPlaceInteractionClosed`, `ApiError.details` are not implemented yet.

- [ ] **Step 3: Implement contract & i18n updates across `api-client.ts`, `place-contract.ts`, `backend.ts`, `types.ts`, `adapters.ts`, and `i18n.ts`**

1. In `api-client.ts`, store optional `details` when `envelope.details` is a plain object.
2. In `place-contract.ts`, implement `parseReviewRatingSummary` (validating `authorScore` int 1..5, `communityCount >= 0`, `communityAverage === null` when `communityCount === 0` else finite 1..5, finite `reviewScore` 1..5, finite `weight >= 1`, optional `myScore` null or int 1..5, `summaryVersion >= 1`), `isPlaceInteractionClosed`, `businessStatusLabel(status, locale = "vi")`, and optional `editCount` (0..2) / `version` (>=1) parsing in `parsePlacePostRead`.
3. In `backend.ts`, `types.ts`, and `adapters.ts`, add and hydrate `editCount` and `reviewAttributes`.
4. In `i18n.ts`, add a single grouped `// Sprint 2 UI wiring: rating, edit, closure` block inside both `VI_DICTIONARY` and `EN_DICTIONARY` with keys for:
   - `rating.effectiveLabel`, `rating.authorLabel`, `rating.communityLabel`, `rating.communityEmpty`, `rating.weightLabel`, `rating.ratePrompt`, `rating.yourRating`, `rating.ownDisabled`, `rating.guestPrompt`, `rating.closedDisabled`, `rating.savedToast`
   - `post.editRemaining`, `post.editLimitReached`, `post.editReviewMediaLocked`, `post.editNoChanges`, `post.editClosedDisabled`
   - `place.closureTempBanner`, `place.closurePermBanner`, `place.closureRelocatedBanner`, `place.writeShareOnly`
   - `post.closurePermBanner`, `post.closureRelocatedBanner`

- [ ] **Step 4: Run targeted unit tests to verify pass**

Run: `node --experimental-strip-types --test tests/api.test.mjs tests/place-contract.test.mjs tests/i18n.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/lib/api-client.ts frontend-web/src/lib/place-contract.ts frontend-web/src/lib/backend.ts frontend-web/src/lib/types.ts frontend-web/src/lib/adapters.ts frontend-web/src/lib/i18n.ts frontend-web/tests/api.test.mjs frontend-web/tests/place-contract.test.mjs frontend-web/tests/i18n.test.mjs
git commit -m "feat(contracts): add rating summary, closure, and edit metadata contracts"
```

---

### Task 2: Typed Edit Builders, Closure-Aware Visibility Guard & Error Mapping

**Files:**
- Modify: `frontend-web/src/lib/place-post-contract.ts:108-123,296-343`
- Modify: `frontend-web/tests/place-post-contract.test.mjs`

**Interfaces:**
- Consumes: `PlaceBusinessStatus`, `PlaceDetail` from `place-contract.ts`, `Locale` from `i18n.ts`, `ApiError` from `api-client.ts`.
- Produces (`place-post-contract.ts`):
  - `export const MAX_TYPED_POST_EDITS = 2`
  - `export type SharePatchBody = { expectedVersion: number; content?: string; mediaIds?: string[] }`
  - `export type ReviewPatchBody = { expectedVersion: number; content?: string; authorScore?: number; attributes?: ReviewAttributeAnswer[] }`
  - `export type SharePatchResponse = { postId: string; postType: "SHARE"; editCount: number; remainingEdits: number; version: number; content?: string; mediaUrls: string[] }`
  - `export type ReviewPatchResponse = { reviewId: string; postId: string; editCount: number; remainingEdits: number; version: number; ratingRecalculation: string }`
  - `export type TypedEditEligibility = { allowed: true; remainingEdits: number } | { allowed: false; reasonCode: "NOT_TYPED" | "NOT_OWNER" | "NOT_PUBLISHED" | "EDIT_LIMIT_REACHED" | "PLACE_CLOSED"; remainingEdits: number }`
  - `export function extractMediaIdFromUrl(url: string): string | null`
  - `export function getTypedEditEligibility(post: { own?: boolean; postType?: string; publishStatus?: string; editCount?: number }, placeBusinessStatus?: PlaceBusinessStatus | null): TypedEditEligibility`
  - `export function buildSharePatchBody(input: { expectedVersion: number; initialContent: string; nextContent: string; initialMediaIds: readonly string[]; nextMediaIds: readonly string[]; hasLegacyExternalMedia?: boolean }): { body: SharePatchBody | null; error?: string }`
  - `export function buildReviewPatchBody(input: { expectedVersion: number; initialContent: string; nextContent: string; initialAuthorScore: number; nextAuthorScore: number | null; initialAttributes: readonly ReviewAttributeAnswer[]; nextAttributes: readonly DeepReviewDraftRow[]; categoryId: string | null }): { body: ReviewPatchBody | null; error?: string }`
  - `export function canUpgradeVisibility(post: { own?: boolean; audience?: string; postType?: string; publishStatus?: string; version?: number }, placeBusinessStatus?: PlaceBusinessStatus | null): boolean`
  - `export type TypedPostErrorContext = "create" | "visibility" | "edit" | "rating" | "interact"`
  - `export function mapTypedPostError(error: unknown, context?: TypedPostErrorContext, locale?: Locale): string`

- [ ] **Step 1: Write failing unit tests in `frontend-web/tests/place-post-contract.test.mjs` (Review Focus #1 & #4)**

Test:
1. `extractMediaIdFromUrl('/api/media/abc-123/content/media.png') === 'abc-123'`, non-matching external URLs return `null`.
2. `getTypedEditEligibility`: allows published own `SHARE`/`REVIEW` with `editCount` `0` or `1` (`remainingEdits` `2`/`1`), rejects `editCount >= 2` (`EDIT_LIMIT_REACHED`), allows `SHARE` on `TEMPORARILY_CLOSED` while rejecting `REVIEW` on `TEMPORARILY_CLOSED` (`PLACE_CLOSED`), rejects both on `PERMANENTLY_CLOSED`/`RELOCATED` (`PLACE_CLOSED`).
3. `buildSharePatchBody`: returns `null` when content and media set (order-insensitive!) are unchanged; omits `mediaIds` if only content changed; omits `content` if only media changed; rejects blank content when no media remains (`error` set); never emits `postType`/`placeId`/`visibility`/`review`.
4. `buildReviewPatchBody`: returns `null` when content, `authorScore`, and normalized sorted attributes are unchanged; **never emits `mediaIds`**, `postType`, `placeId`, or `visibility`; rejects clearing non-empty `content` to blank; strips unrated (`score: null`) rows and rejects wrong-category attributes.
5. `canUpgradeVisibility` returns `false` when `placeBusinessStatus` is `PERMANENTLY_CLOSED` or `RELOCATED`, `true` for `ACTIVE` or `TEMPORARILY_CLOSED` or omitted.
6. `mapTypedPostError` translates `SHARE_EDIT_LIMIT_REACHED`, `REVIEW_EDIT_LIMIT_REACHED`, `IMMUTABLE_FIELD`, `SELF_RATING_NOT_ALLOWED`, `REVIEW_NOT_RATEABLE`, `PLACE_CLOSED` (in `"interact"`, `"edit"`, `"rating"`, `"create"`, `"visibility"`), and `CONCURRENT_MODIFICATION` in both `"vi"` (default, preserving existing tests) and `"en"`.

- [ ] **Step 2: Run unit tests to verify failure**

Run: `node --experimental-strip-types --test tests/place-post-contract.test.mjs`
Expected: FAIL on missing exports.

- [ ] **Step 3: Implement typed edit builders, closure guards, and error mappings in `frontend-web/src/lib/place-post-contract.ts`**

Add clean helpers with zero code duplication between `VI` and `EN` message maps.

- [ ] **Step 4: Run unit tests to verify pass**

Run: `node --experimental-strip-types --test tests/place-post-contract.test.mjs tests/post-visibility-upgrade.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/lib/place-post-contract.ts frontend-web/tests/place-post-contract.test.mjs
git commit -m "feat(contracts): add typed share and review edit builders and error mappings"
```

---

### Task 3: `SocialProvider` Typed Edit, Community Rating & Place Summary Refresh

**Files:**
- Modify: `frontend-web/src/components/social-provider.tsx:62-63,372-392,663-800`
- Modify: `frontend-web/tests/provider-sync.test.mjs`

**Interfaces:**
- Consumes: `SharePatchBody`, `ReviewPatchBody`, `SharePatchResponse`, `ReviewPatchResponse` (`place-post-contract.ts`), `ReviewRatingSummary`, `parseReviewRatingSummary` (`place-contract.ts`), `ApiError`, `SessionChangedError`.
- Produces (`useSocial()`):
  - `refreshPlaceSummary(placeId: string): Promise<ResolvedPlaceSummary | null>`
  - `editSharePost(id: string, body: SharePatchBody, idempotencyKey: string): Promise<SharePatchResponse>`
  - `editReviewPost(id: string, body: ReviewPatchBody, idempotencyKey: string): Promise<ReviewPatchResponse>`
  - `submitCommunityRating(reviewId: string, score: number, idempotencyKey: string, placeId?: string): Promise<ReviewRatingSummary>`
  - `reviewRatingRevisions: Record<string, number>`

- [ ] **Step 1: Write failing tests in `frontend-web/tests/provider-sync.test.mjs` (Review Focus #2)**

Test:
1. `refreshPlaceSummary('place-1')` requests `GET /api/places/place-1` and `GET /api/places/place-1/rating` and updates `placesById['place-1']` (rating, `reviewCount`, `businessStatus`).
2. `editSharePost` sends `PATCH /api/shares/{id}` with `Idempotency-Key`, updates `posts` (`text`, `media`, `editCount`, `version`), and on `409 CONCURRENT_MODIFICATION` or `SHARE_EDIT_LIMIT_REACHED` automatically calls `GET /api/posts/{id}` to re-sync stale `version`/`editCount`.
3. `editReviewPost` sends `PATCH /api/reviews/{id}` with `Idempotency-Key`, updates `posts` (`text`, `authorScore`, `reviewAttributes`, `editCount`, `version`), bumps `reviewRatingRevisions[id]`, and triggers `refreshPlaceSummary(placeId)` when `authorScore` changed.
4. `submitCommunityRating` sends `PUT /api/reviews/{id}/community-rating` with `{ score }` and `Idempotency-Key`, parses `ReviewRatingSummary`, and refreshes `placesById[placeId]` rating.

- [ ] **Step 2: Run provider sync test to verify failure**

Run: `node --experimental-strip-types --test tests/provider-sync.test.mjs`
Expected: FAIL because new methods do not exist on `useSocialState()`.

- [ ] **Step 3: Implement shared place-summary fetcher and typed edit / rating actions in `frontend-web/src/components/social-provider.tsx`**

Extract a single internal helper `loadPlaceSummary(placeId)` reused by BOTH the `useEffect` (`missingPlaceIds`) and `refreshPlaceSummary(placeId)` (so no duplicated fetch/parse logic exists!). Implement `editSharePost`, `editReviewPost`, `submitCommunityRating`, and `reviewRatingRevisions` state. Note: bypass `perform`'s generic raw-English toast in typed actions if caller handles localized `mapTypedPostError` toast/alert, OR let caller catch and present localized errors cleanly — specifically, do direct `api.request` inside `editSharePost`/`editReviewPost`/`submitCommunityRating` (only calling `writeToast` when not handled, or matching `upgradePostVisibility`'s pattern where callers surface `mapTypedPostError` — check `perform` vs `upgradePostVisibility`: `upgradePostVisibility` currently uses `perform`, which triggers `writeToast` AND rethrows; wait — in `editSharePost`/`editReviewPost`/`submitCommunityRating`, throwing `ApiError` cleanly without emitting a duplicate raw English toast allows `PostCard` / `ReviewCommunityRating` to emit one clean localized toast/alert!).

- [ ] **Step 4: Run provider sync test to verify pass**

Run: `node --experimental-strip-types --test tests/provider-sync.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/components/social-provider.tsx frontend-web/tests/provider-sync.test.mjs
git commit -m "feat(provider): wire typed edit, community rating, and place summary refresh"
```

---

### Task 4: Shared `ReviewCommunityRating` Component

**Files:**
- Create: `frontend-web/src/components/review-community-rating.tsx`
- Create: `frontend-web/tests/review-community-rating.test.mjs`

**Interfaces:**
- Consumes: `api`, `ApiError`, `SessionChangedError` (`@/lib/api-client`), `ReviewRatingSummary`, `parseReviewRatingSummary` (`@/lib/place-contract`), `createIdempotencyKey`, `mapTypedPostError` (`@/lib/place-post-contract`), `resolveLocaleTools`, `translate` (`@/lib/i18n`), `Button` (`@/components/ui/button`).
- Produces (`review-community-rating.tsx`):
  - `export function ReviewCommunityRating(props: { reviewId: string; authorScore: number; placeId?: string; own?: boolean; authenticated: boolean; canRate: boolean; placeClosed?: boolean; locale?: Locale; refreshRevision?: number; onSummaryChange?: (summary: ReviewRatingSummary) => void; onRated?: (summary: ReviewRatingSummary) => void; submitRating?: (reviewId: string, score: number, idempotencyKey: string, placeId?: string) => Promise<ReviewRatingSummary> })`

- [ ] **Step 1: Write failing unit tests in `frontend-web/tests/review-community-rating.test.mjs` (Review Focus #3 & #5)**

Test inside `node:vm`:
1. Loads `GET /api/reviews/rev-1/rating-summary` (`anonymous: false` when authenticated, `anonymous: true` when guest), renders `authorScore` ($A$), `communityAverage` ($C$) & `communityCount` ($n$), `reviewScore` ($P$), `weight` ($w$), and `myScore` highlighted stars.
2. When `own: true` -> renders read-only summary + `rating.ownDisabled` note and zero interactive star rating buttons (`[data-community-rate-score]` absent).
3. When `authenticated: false` -> omits interactive buttons and renders `rating.guestPrompt` cleanly even when `myScore` is absent in the API response.
4. When `placeClosed: true` or `canRate: false` -> disables or omits interactive star rating and shows `rating.closedDisabled`.
5. Clicking a star calls `PUT /api/reviews/rev-1/community-rating` with exact body `{ score }` and header `Idempotency-Key`, reuses key on transient error retry, rotates key on `IDEMPOTENCY_KEY_REUSED`, updates displayed `P`, `C`, `n`, `w`, `myScore`, and fires `onRated(summary)`.
6. Surfaces localized VI/EN alert on `SELF_RATING_NOT_ALLOWED` or `REVIEW_NOT_RATEABLE` without crashing on stale out-of-order fetch resolutions.

- [ ] **Step 2: Run new test to verify failure**

Run: `node --experimental-strip-types --test tests/review-community-rating.test.mjs`
Expected: FAIL because `review-community-rating.tsx` does not exist.

- [ ] **Step 3: Implement `frontend-web/src/components/review-community-rating.tsx`**

Keep the card compact using Spatial Bento tokens (`--surface-subtle`, `--border-subtle`, `--score-amber`, `--score-amber-soft`, `tabular-nums`), responsive flex/grid wrapping for 375px mobile, defensive `safeLocale` fallback, sequence/epoch guard on `GET /api/reviews/{id}/rating-summary`, and single-flight `pendingRef` + `Idempotency-Key` protection on `PUT`.

- [ ] **Step 4: Run test to verify pass**

Run: `node --experimental-strip-types --test tests/review-community-rating.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/components/review-community-rating.tsx frontend-web/tests/review-community-rating.test.mjs
git commit -m "feat(ui): add ReviewCommunityRating component with score breakdown"
```

---

### Task 5: `PostCard` Typed Edit Modal, Community Rating & Closure Archive Banner

**Files:**
- Modify: `frontend-web/src/components/post-card.tsx:189-310,630-725,803-950,1210-1246`
- Modify: `frontend-web/tests/bento-post-card.test.mjs`
- Create: `frontend-web/tests/post-typed-edit.test.mjs`
- Modify: `frontend-web/tests/post-visibility-upgrade.test.mjs` (wire `@/lib/place-contract` / `review-community-rating` / `deep-review-section` stubs if needed)
- Modify: `frontend-web/tests/block-cross-module-ux.test.mjs` (wire stubs + assert localized `409 PLACE_CLOSED` handling)

**Interfaces:**
- Consumes: `ReviewCommunityRating` (`./review-community-rating`), `DeepReviewSection` (`./deep-review-section`), `getTypedEditEligibility`, `extractMediaIdFromUrl`, `buildSharePatchBody`, `buildReviewPatchBody`, `canUpgradeVisibility`, `mapTypedPostError`, `attributesForCategory` (`@/lib/place-post-contract`), `isPlaceInteractionClosed`, `businessStatusLabel` (`@/lib/place-contract`), `social.placesById`, `social.editSharePost`, `social.editReviewPost`, `social.submitCommunityRating`, `social.refreshPlaceSummary`, `social.reviewRatingRevisions`, `social.loadPost`, `social.uploadMedia`, `social.session`.
- Produces (`post-card.tsx`):
  - `data-menu-action="edit"` enabled for own legacy posts AND own published typed `SHARE`/`REVIEW` posts when `getTypedEditEligibility(post, place?.businessStatus).allowed` is true; disabled with explicit remaining-count / closed-place reason when `editCount >= 2` or Place closure blocks that post type.
  - Typed Edit modal (`data-testid="typed-edit-dialog"`) showing remaining edits (`data-testid="edit-remaining-badge"`), `SHARE` content + media attachments (add/remove up to 20) OR `REVIEW` content + 1–5 `authorScore` + `DeepReviewSection` (with read-only media notice), and `[data-testid="save-post-edit"]`.
  - Archive banner (`data-testid="post-closure-banner"`, `data-closure-status={place.businessStatus}`) and hard UI lock (`canReact = false`, `canComment = false`, `canRate = false`) when `isPlaceInteractionClosed(place)` is true.
  - `<ReviewCommunityRating>` inside published `REVIEW` cards + header score ring updating to live `reviewScore`.

- [ ] **Step 1: Update `bento-post-card.test.mjs`, `block-cross-module-ux.test.mjs`, and create `post-typed-edit.test.mjs` (Review Focus #1, #2, #4, #5)**

- Update `bento-post-card.test.mjs`: replace the obsolete commit-`7ef0fde` test (`Edit Post is shown for own legacy posts and hidden for own typed SHARE/REVIEW posts`) with assertions that own `SHARE`/`REVIEW` shows `edit` with `2/2` remaining when `editCount: 0`, disabled `edit` when `editCount: 2` (`0/2`) or Place is `PERMANENTLY_CLOSED`, `REVIEW` is disabled on `TEMPORARILY_CLOSED` while `SHARE` remains enabled, and published `REVIEW` mounts `ReviewCommunityRating`.
- Create `post-typed-edit.test.mjs`: test opening typed edit on `SHARE` (content + add/remove media -> `editSharePost` receives `{ expectedVersion, content?, mediaIds? }` without `postType`/`placeId`/`visibility`), `REVIEW` (`authorScore` + `DeepReviewSection` -> `editReviewPost` NEVER sends `mediaIds`, immutable fields omitted), hydrating `loadPost` when `editCount`/`version` is absent, handling `409 CONCURRENT_MODIFICATION` & `SHARE_EDIT_LIMIT_REACHED`, and `409 PLACE_CLOSED` on reaction/comment in `block-cross-module-ux.test.mjs` translating to VI/EN without leaking raw English.

- [ ] **Step 2: Run `PostCard` tests to verify failure**

Run: `node --experimental-strip-types --test tests/bento-post-card.test.mjs tests/post-typed-edit.test.mjs tests/post-visibility-upgrade.test.mjs tests/block-cross-module-ux.test.mjs`
Expected: FAIL on missing typed edit dialog, closure banner, and rating wiring.

- [ ] **Step 3: Implement typed edit modal, `ReviewCommunityRating`, and closure guards in `frontend-web/src/components/post-card.tsx`**

1. Extract clean local helper logic (reusing `ACCEPTED_FILE_TYPES`, `MAX_FILE_BYTES`, `MAX_POST_MEDIA`, `DeepReviewSection`, `ReviewCommunityRating`, `Dialog`).
2. Keep legacy `editPost` path intact when `!post.postType`.
3. Add `openEditDialog()` for typed posts: if `editCount === undefined || version === undefined || (isReview && post.reviewAttributes === undefined)`, call `loadPost(post.id)` first before seeding local draft state (`editText`, `editAttachments` with `extractMediaIdFromUrl`, `editScore`, `editAttributes`).
4. Pass `place?.businessStatus` into `canUpgradeVisibility(post, place?.businessStatus)` so `FRIENDS -> PUBLIC` upgrade works identically on `ACTIVE`/`TEMPORARILY_CLOSED` and hides/locks on `PERMANENTLY_CLOSED`/`RELOCATED`.
5. Update `runAction` so `PLACE_CLOSED`, `SELF_RATING_NOT_ALLOWED`, `REVIEW_NOT_RATEABLE`, `SHARE_EDIT_LIMIT_REACHED`, `REVIEW_EDIT_LIMIT_REACHED`, and `CONCURRENT_MODIFICATION` map through `mapTypedPostError(cause, context, locale)` and trigger `refreshPlaceSummary` / `loadPost` where appropriate.
6. Update `post-visibility-upgrade.test.mjs` `require` stubs if new modules are imported by `post-card.tsx`.

- [ ] **Step 4: Run all `PostCard` unit tests to verify pass**

Run: `node --experimental-strip-types --test tests/bento-post-card.test.mjs tests/post-typed-edit.test.mjs tests/post-visibility-upgrade.test.mjs tests/block-cross-module-ux.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/components/post-card.tsx frontend-web/tests/bento-post-card.test.mjs frontend-web/tests/post-typed-edit.test.mjs frontend-web/tests/post-visibility-upgrade.test.mjs frontend-web/tests/block-cross-module-ux.test.mjs
git commit -m "feat(ui): restore typed share and review edit modal and closure guards in PostCard"
```

---

### Task 6: `PlaceDetail` & `Composer` Closure Banners and Place Rating Refresh

**Files:**
- Modify: `frontend-web/src/components/place-detail.tsx:90-198,442-558,649-684`
- Modify: `frontend-web/src/components/composer.tsx:319-325,620-646,850-1005`
- Modify: `frontend-web/tests/place-detail.test.mjs`
- Modify: `frontend-web/tests/composer-share-review.test.mjs`

**Interfaces:**
- Consumes: `ReviewCommunityRating` (`@/components/review-community-rating`), `isPlaceInteractionClosed`, `businessStatusLabel` (`@/lib/place-contract`), `canPostToTarget` (`@/lib/place-post-contract`).
- Produces (`place-detail.tsx`):
  - Renders `data-testid="place-closure-banner"` with `data-closure-status={place.businessStatus}` whenever `place.businessStatus !== "ACTIVE"`.
  - Renders `<ReviewCommunityRating>` inside `FULL` `REVIEW` cards with `onRated={() => setRatingReload(c => c + 1)}` so `GET /api/places/{id}/rating` immediately updates.
  - Localizes `businessStatusLabel(place.businessStatus, locale)` and `#placeWritePostBtn` copy (`place.writeShareOnly` when `TEMPORARILY_CLOSED`).
- Produces (`composer.tsx`):
  - When `target?.kind === "place"` is `TEMPORARILY_CLOSED`: `#postTypeTabREVIEW` is `disabled` and `data-testid="composer-closure-notice"` (`role="status"`) is visible.
  - When `target?.kind === "place"` is `PERMANENTLY_CLOSED` / `RELOCATED`: `data-testid="composer-closure-notice"` (`role="alert"`) is visible and `#sendPostBtn` is `disabled`.

- [ ] **Step 1: Write failing tests in `place-detail.test.mjs` and `composer-share-review.test.mjs` (Review Focus #3, #4, #5)**

- In `place-detail.test.mjs`:
  1. Test `TEMPORARILY_CLOSED` Place renders `data-testid="place-closure-banner"` (`data-closure-status="TEMPORARILY_CLOSED"`), keeps `#placeWritePostBtn` visible (in both `vi` and `en`), and mounts `ReviewCommunityRating` on `FULL` `REVIEW` cards with `placeClosed: false`.
  2. Test `PERMANENTLY_CLOSED` and `RELOCATED` Places render read-only archive `place-closure-banner`, hide `#placeWritePostBtn`, keep historical posts/ratings readable, and pass `placeClosed: true` to `ReviewCommunityRating`.
  3. Test `ReviewCommunityRating`'s `onRated` callback increments `ratingReload` and re-fetches `/api/places/{id}/rating`.
- In `composer-share-review.test.mjs`:
  1. Test selecting a `TEMPORARILY_CLOSED` Place disables `#postTypeTabREVIEW` and shows `composer-closure-notice`.
  2. Test selecting a `PERMANENTLY_CLOSED` Place disables `#sendPostBtn` and shows `composer-closure-notice`.

- [ ] **Step 2: Run targeted unit tests to verify failure**

Run: `node --experimental-strip-types --test tests/place-detail.test.mjs tests/composer-share-review.test.mjs`
Expected: FAIL on missing banners, disabled tab/button states, and `ReviewCommunityRating` mount.

- [ ] **Step 3: Implement closure UX & rating refresh wiring in `place-detail.tsx` and `composer.tsx`**

Wire `ReviewCommunityRating` in `place-detail.tsx` (passing `submitRating={social.submitCommunityRating}` if available, else using internal `api.request`), add `place-closure-banner`, localize `businessStatusLabel(place.businessStatus, locale)`, update `composer.tsx` tab/submit guards + `composer-closure-notice`, and wire `review-community-rating` stub in `place-detail.test.mjs`.

- [ ] **Step 4: Run targeted unit tests to verify pass**

Run: `node --experimental-strip-types --test tests/place-detail.test.mjs tests/composer-share-review.test.mjs tests/spatial-map-rail.test.mjs`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/components/place-detail.tsx frontend-web/src/components/composer.tsx frontend-web/tests/place-detail.test.mjs frontend-web/tests/composer-share-review.test.mjs
git commit -m "feat(ui): add place closure banners and rating refresh in PlaceDetail and Composer"
```

---

### Task 7: Fixture Parity, Connected E2E Regressions & Full Verification Gate

**Files:**
- Modify: `frontend-web/tests/backend-fixture.mjs`
- Modify: `frontend-web/tests/test_connected_share_review.py:153-157,175-182,200-204`
- Create: `frontend-web/tests/test_connected_sprint2_wiring.py`
- Modify: `frontend-web/tests/run_connected.py:248-252`

**Interfaces:**
- Consumes: `PlaceDetail`, `PostCard`, `Composer`, `ReviewCommunityRating` live rendered DOM selectors.
- Produces (`backend-fixture.mjs`):
  - Exact mirrors of `PUT /api/reviews/{id}/community-rating`, `GET /api/reviews/{id}/rating-summary`, `ReviewScoring`-based `GET /api/places/{id}/rating`, `PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`, and `PERMANENTLY_CLOSED` / `TEMPORARILY_CLOSED` / `RELOCATED` enforcement in comments, reactions, edits, and ratings.
- Produces (`test_connected_sprint2_wiring.py`): End-to-end headless Chrome tests covering:
  1. Community Rating: author sees read-only rating (`SELF_RATING_NOT_ALLOWED` prevented); second user rates `3★` then updates to `5★` (verifying `n = 1` stays 1, $P = 0.5 A + 0.5 C$ and Place rating update live on `/places/[id]` and `/post/[id]`).
  2. Typed 2-Edit `SHARE` & `REVIEW`: edit `SHARE` text + media twice (`2/2 -> 1/2 -> 0/2` disabled), edit `REVIEW` `authorScore` + attributes twice (`0/2` disabled), verify `PATCH` payloads and Place score update.
  3. Closure Rules (`TEMPORARILY_CLOSED` vs `PERMANENTLY_CLOSED`): `TEMPORARILY_CLOSED` banner, `REVIEW` tab disabled in Composer, `SHARE` create & edit allowed, community rating still allowed; `PERMANENTLY_CLOSED` archive banner on `/places/[id]` & `PostCard`, write/edit/rating/comment/reaction controls locked while historical posts & comments remain visible, verified in both `vi`/`en` and `light`/`dark` across desktop (`1440×900`) and mobile (`375×812`) viewports with zero horizontal overflow.

- [ ] **Step 1: Update `backend-fixture.mjs` and `test_connected_share_review.py`, and add `test_connected_sprint2_wiring.py` registered in `run_connected.py`**

Update `test_connected_share_review.py` lines 153-155, 175-177, 200-202 to expect typed Edit (`Chỉnh sửa bài viết` / `Edit Post`) instead of hidden Edit, implement the exact Sprint 2 endpoints in `backend-fixture.mjs`, and author `test_connected_sprint2_wiring.py`.

- [ ] **Step 2: Run full frontend static & unit verification suite**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
npm run lint && npm run typecheck && npm run test:unit
```
Expected: 0 lint errors, 0 TypeScript errors, 100% unit tests PASS.

- [ ] **Step 3: Build production bundle with fixture env and run connected Chrome E2E suite**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
$env:GATEWAY_UPSTREAM='http://127.0.0.1:3399'
$env:NEXT_PUBLIC_WS_BASE_URL='http://127.0.0.1:3399'
$env:NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW='1'
npm run build && npm run test:connected
```
Expected: All connected Chrome suites in `tests/run_connected.py` PASS (`tests/connected_results.json` shows all groups `PASS`), zero uncaught browser errors, zero horizontal overflow in desktop/mobile + light/dark + VI/EN checks.

- [ ] **Step 4: Commit**

```bash
git add frontend-web/tests/backend-fixture.mjs frontend-web/tests/test_connected_share_review.py frontend-web/tests/test_connected_sprint2_wiring.py frontend-web/tests/run_connected.py
git commit -m "test(e2e): verify Sprint 2 community rating, 2-edit limit, and closure rules"
```
