# SE214-51 Sprint 2 Backend-to-Frontend UI Wiring Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Wire Community Rating (`SE214-31`), 2-edit typed `SHARE`/`REVIEW` editing (`SE214-32`, `SE214-63`), and Place closure enforcement (`SE214-60`) into the Spatial Bento `frontend-web` UI with full VI/EN i18n, Light/Dark styling, unit coverage, and connected Chrome E2E tests.

**Architecture:** Extend `api-client.ts`, `place-contract.ts`, `place-post-contract.ts`, `backend.ts`, `types.ts`, `adapters.ts`, and grouped `i18n.ts` contracts first, then expose typed edit, community rating, and place summary refresh actions from `SocialProvider`. Mount a shared `ReviewCommunityRating` widget in both `PostCard` and `PlaceDetail` (`FULL` `REVIEW` cards only), restore typed `SHARE`/`REVIEW` edit dialogs in `PostCard` with live `2 - editCount` tracking and closure guards, add closure banners/guards across `PlaceDetail`, `PostCard`, and `Composer`, and verify against an updated `backend-fixture.mjs` + `node:test` + Chrome E2E.

**Tech Stack:** Next.js 16.4.3 App Router (`--webpack`), React 19.3, TypeScript 6.0, Tailwind CSS 4, Radix UI / shadcn (`Dialog`, `Button`, `Textarea`), `lucide-react`, `node --experimental-strip-types --test`, Python 3.12 Chrome CDP (`tests/run_connected.py`).

**Spec:** `docs/superpowers/specs/2026-11-25-se214-51-sprint2-ui-wiring-design.md`

## Global Constraints

- **Worktree & Boundaries:** Implement inside `D:\SocialMediaPlatform\wt-se214-51` (branch `SE214-51`). ONLY modify `frontend-web/**` and `docs/superpowers/**`. NEVER modify `services/**`, `infra/**`, `frontend-web/src/components/app-shell.tsx`, or anything under `frontend-web/src/app/pages/**`.
- **RAM-Saving Verification Guard:** Run lightweight `npm run test:unit` (or targeted `node --experimental-strip-types --test ...`) per task. Run heavy `npm run build` and `npm run test:connected` (Chrome E2E) ONLY at the end (Task 7) with `$env:NODE_OPTIONS='--max-old-space-size=1536'`, and NEVER run builds or Chrome concurrently with another worktree.
- **Isolated `i18n.ts` Edits:** Keep all new `VI_DICTIONARY` and `EN_DICTIONARY` keys grouped under a single `// Sprint 2 UI wiring: rating, edit, closure` comment block in `frontend-web/src/lib/i18n.ts` with 100% key parity (`i18n.test.mjs`).
- **Commit Rules (`.github/scripts/validate_pr.py`):** Every commit subject MUST match `(?:feat|fix|refactor|chore|docs|test|perf|build)(?:\([a-z0-9][a-z0-9_-]*\))?!?: \S.*` (lowercase scope, no trailing period).
- **Exact Backend Contract Limits:**
  - `PUT /api/reviews/{id}/community-rating`: required `Idempotency-Key` (1–128 chars; `400 BAD_REQUEST` if missing/blank), exact body `{ "score": integer 1..5 }` (`422 INVALID_REVIEW_SCORE` otherwise); response `{ reviewId, authorScore, communityCount, communityAverage, reviewScore, weight, myScore?, summaryVersion }`.
  - `PATCH /api/shares/{id}`: required `Idempotency-Key`, strict fields `{ expectedVersion, content?, mediaIds? }` (`422 INVALID_POST_PAYLOAD` on blank `content`, empty patch, or extra fields like `placeId`/`visibility`/`postType`/`review`), max `2` edits, allowed on `ACTIVE` and `TEMPORARILY_CLOSED` when `recordStatus === "ACTIVE"`.
  - `PATCH /api/reviews/{id}`: required `Idempotency-Key`, fields `{ expectedVersion, content?, authorScore?, attributes? }` (<= 12 unique attributes, **NO `mediaIds`**, blank `content` -> `422 INVALID_POST_PAYLOAD`, immutable field changes -> `422 IMMUTABLE_FIELD`), max `2` edits, allowed ONLY on `ACTIVE` (`recordStatus === "ACTIVE"` and `businessStatus === "ACTIVE"`).
  - Closure behavior: `TEMPORARILY_CLOSED` allows `SHARE` create/edit, comments, reactions, community rating, and `FRIENDS -> PUBLIC` upgrade, while blocking `REVIEW` create/edit (`409 PLACE_CLOSED`). `PERMANENTLY_CLOSED`, `RELOCATED`, or non-`ACTIVE` `recordStatus` block all new posts, edits, ratings, comments, reactions, and visibility upgrades while keeping readable history intact.
- **`node:vm` Hook & SSR Harness Compatibility:** `review-community-rating.tsx`, `post-card.tsx`, and `place-detail.tsx` MUST ONLY use `useState`, `useRef`, `useEffect` (plus existing `useSyncExternalStore` in `place-detail.tsx`) — NEVER `useMemo`, `useCallback`, or `useId` — and MUST tolerate mocked `useSocial()` omitting optional new fields/methods (`placesById`, `session`, `editSharePost`, `editReviewPost`, `submitCommunityRating`, `refreshPlaceSummary`, `reviewRatingRevisions`, `loadPost`, `uploadMedia`) and SSR (`renderToStaticMarkup` in `shared-post.test.mjs`, `friends-profile-privacy.test.mjs`).
- **No Unapproved Dependencies & Full Theme/Locale/Responsive Parity:** Reuse `@/components/ui/dialog`, `@/components/ui/button`, `@/components/ui/textarea`, `DeepReviewSection`, and Spatial Bento CSS vars (`--surface-subtle`, `--border-subtle`, `--accent`, `--score-amber`, `--danger`) across light/dark themes, `vi`/`en`, `1440×900` desktop, and `375×812` mobile with zero horizontal overflow.

## Review Focus

1. **`SHARE`/`REVIEW` patch schema & blank-content traps (`422 INVALID_POST_PAYLOAD` / `IMMUTABLE_FIELD`) & legacy external URLs:** Backend `PlaceLinkedPostPayload` rejects `content: ""` on BOTH `SHARE` and `REVIEW` (`validationSharePatchError:65`, `validationReviewPatchError:95`), rejects `mediaIds` on `PATCH /api/reviews/{id}`, and replaces all `mediaUrls` from `mediaIds` on `PATCH /api/shares/{id}`. Both `buildSharePatchBody` and `buildReviewPatchBody` block clearing non-blank text to blank, reject mixed external-URL + media edits (while allowing content-only edits or full external-URL removal on `SHARE`), emit `attributes: []` only when clearing previously saved attributes, and return `null` body on no-op. *(Pinned in Tasks 2, 5)*
2. **Incomplete Feed/Profile DTOs & `409 CONCURRENT_MODIFICATION` / stale `version`:** Live Java Feed/Profile DTOs omit `editCount`, `version`, and `reviewAttributes`, and another tab may advance `version` or `editCount`, or `placesById[placeId]` may not be loaded yet when opening `REVIEW` Edit (leaving `DeepReviewSection` without `categoryId`). `loadPost(id)` returns `Promise<Post | null>`, `PostCard.openEditDialog` hydrates `loadPost` + `refreshPlaceSummary` before seeding draft state, and `editSharePost`/`editReviewPost` await `loadPost` on `409 CONCURRENT_MODIFICATION` or `*_EDIT_LIMIT_REACHED` before rethrowing. *(Pinned in Tasks 3, 5)*
3. **Self-rating, guest, `ANONYMOUS_READ_ONLY`, and silent `404`/`401`/`501` guards on Community Rating:** `ReviewCommunityRating` is never mounted on `ANONYMOUS_READ_ONLY` cards (where `GET /api/reviews/{id}/rating-summary` returns `404`), never renders interactive `[data-community-rate-score]` buttons when `own`, `!authenticated`, `!canRate`, or `placeClosed`, keeps `onSummaryChange` in a ref (preventing render/fetch loops), and degrades silently without `role="alert"` when `GET /rating-summary` returns `404`/`401`/`501`. *(Pinned in Tasks 1, 4, 6)*
4. **`TEMPORARILY_CLOSED` vs `PERMANENTLY_CLOSED`/`RELOCATED` interaction & localized error splits:** `TEMPORARILY_CLOSED` keeps `SHARE` create/edit, community rating, comments, reactions, and visibility upgrade enabled while switching/locking `REVIEW` in `Composer` and `PostCard`; `PERMANENTLY_CLOSED`/`RELOCATED` locks all writes/interactions with `role="status"` banners (`post-closure-banner`, `place-closure-banner`), preserves prior comments, and routes `409 PLACE_CLOSED` in `PostCard.runAction` through `mapTypedPostError` instead of leaking raw English from `mapRelationshipError`. *(Pinned in Tasks 2, 5, 6)*
5. **`node:vm` & SSR test harness resilience (`friends-profile-privacy`, `shared-post`, `bento-post-card`, `post-visibility-upgrade`, `block-cross-module-ux`, `place-detail`, `composer-share-review`):** All modified components restrict hooks to `useState`/`useRef`/`useEffect`, keep new `SocialContextValue` members optional, and wire `@/lib/place-contract` / `./review-community-rating` / `./deep-review-section` into existing VM test `require` shims cleanly. *(Pinned in Tasks 1, 3, 4, 5, 6)*

---

## File Structure Map

| File | Action | Responsibility |
| --- | --- | --- |
| `frontend-web/src/lib/api-client.ts` | Modify | Capture `envelope.details` on `ApiError` (`currentVersion`, `editCount`, `businessStatus`) |
| `frontend-web/src/lib/place-contract.ts` | Modify | `ReviewRatingSummary`, `parseReviewRatingSummary`, `isPlaceInteractionClosed`, localized `businessStatusLabel`, `editCount`/`version` on `PlacePostFull` |
| `frontend-web/src/lib/backend.ts`, `types.ts`, `adapters.ts` | Modify | Hydrate `editCount` and `reviewAttributes` onto `Post` |
| `frontend-web/src/lib/i18n.ts` | Modify | Grouped `// Sprint 2 UI wiring: rating, edit, closure` VI/EN keys |
| `frontend-web/src/lib/place-post-contract.ts` | Modify | Typed edit builders/validators (`SharePatchBody`, `ReviewPatchBody`), `extractMediaIdFromUrl`, `getTypedEditEligibility`, closure-aware `canUpgradeVisibility`, localized `mapTypedPostError` |
| `frontend-web/src/components/social-provider.tsx` | Modify | Return `Post \| null` from `loadPost`, `refreshPlaceSummary`, `editSharePost`, `editReviewPost`, `submitCommunityRating`, `reviewRatingRevisions` |
| `frontend-web/src/components/review-community-rating.tsx` | Create | Shared Bento Community Rating breakdown (`A`, `C`, `n`, `P`, `w`) & 1–5 star `myScore` widget |
| `frontend-web/src/components/post-card.tsx` | Modify | Typed `SHARE`/`REVIEW` Edit modal (2-edit counter, media/attributes), `ReviewCommunityRating`, closure archive banner & `PLACE_CLOSED` error handling |
| `frontend-web/src/components/place-detail.tsx` | Modify | Closure banners (`TEMPORARILY_CLOSED`, `PERMANENTLY_CLOSED`, `RELOCATED`), localized status labels, `ReviewCommunityRating` on `FULL` `REVIEW` cards + Place rating reload |
| `frontend-web/src/components/composer.tsx` | Modify | Switch `REVIEW -> SHARE` on `TEMPORARILY_CLOSED`, disable `REVIEW` tab + closure notice, lock submit on `PERMANENTLY_CLOSED`/`RELOCATED`, localize submit errors |
| `frontend-web/tests/backend-fixture.mjs` | Modify | Mirror `error.details`, Community Rating (`PUT`/`GET`), `ReviewScoring`-based `/places/{id}/rating`, `PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`, closure enforcement |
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
  - `export function isPlaceInteractionClosed(place: { businessStatus?: string; recordStatus?: string } | null | undefined): boolean`
  - `export function businessStatusLabel(status: PlaceBusinessStatus, locale?: Locale): string` (with `"en"` labels: `ACTIVE: "Active"`, `TEMPORARILY_CLOSED: "Temporarily closed"`, `PERMANENTLY_CLOSED: "Permanently closed"`, `RELOCATED: "Relocated"`, defaulting to `locale = "vi"`)
  - `PlacePostFull` gains optional `editCount?: number; version?: number` parsed by `parsePlacePostRead` when present (preserving exact equality when absent).
- Produces (`backend.ts` / `types.ts` / `adapters.ts`): `PostDto` adds `editCount?: number`; `Post` adds `editCount?: number; reviewAttributes?: { attributeId: string; score: number }[]` hydrated by `toPost`.
- Produces (`i18n.ts`): Grouped `// Sprint 2 UI wiring: rating, edit, closure` keys in both `VI_DICTIONARY` and `EN_DICTIONARY`:
  - `rating.effectiveLabel`, `rating.authorLabel`, `rating.communityLabel`, `rating.communityEmpty`, `rating.weightLabel`, `rating.ratePrompt`, `rating.yourRating`, `rating.ownDisabled`, `rating.guestPrompt`, `rating.closedDisabled`, `rating.anonymousDisabled`, `rating.savedToast`
  - `post.editRemaining`, `post.editLimitReached`, `post.editReviewMediaLocked`, `post.editNoChanges`, `post.editClosedDisabled`, `post.editScoreLabel`, `post.editMediaLabel`, `post.editAddMedia`, `post.editLoading`, `post.editUpdatedToast`
  - `place.closureTempBanner`, `place.closurePermBanner`, `place.closureRelocatedBanner`, `place.writeShareOnly`
  - `post.closurePermBanner`, `post.closureRelocatedBanner`
  - `composer.closureTempNotice`, `composer.closurePermNotice`, `composer.closureRelocatedNotice`

- [ ] **Step 1: Write failing unit tests in `api.test.mjs`, `place-contract.test.mjs`, and `i18n.test.mjs`**

1. In `frontend-web/tests/api.test.mjs`:
   - Test error envelope `{ success: false, code: 'CONCURRENT_MODIFICATION', message: 'stale', details: { currentVersion: 3, editCount: 1 } }` rejects with `ApiError` where `error.details` equals `{ currentVersion: 3, editCount: 1 }`, while non-object `details` is omitted.
   - Test `adapters.toPost` hydrates `editCount: 1` and `reviewAttributes: [{ attributeId: 'drink-quality', score: 5 }]` when present on `PostDto`, and omits them when absent.
2. In `frontend-web/tests/place-contract.test.mjs`:
   - Test `parseReviewRatingSummary`: accepts `{ reviewId: 'r1', authorScore: 5, communityCount: 0, communityAverage: null, reviewScore: 5, weight: 1, summaryVersion: 1 }` (guest omitting `myScore`), accepts `{ ..., communityCount: 1, communityAverage: 3, reviewScore: 4, weight: 2, myScore: 3, summaryVersion: 2 }` and `myScore: null`, and returns `null` for `authorScore: 0`, `communityCount: 0` with non-null `communityAverage`, `myScore: 6`, or missing `reviewId`.
   - Test `isPlaceInteractionClosed`: `false` for `null`/`undefined`, `ACTIVE`, and `TEMPORARILY_CLOSED`; `true` for `PERMANENTLY_CLOSED`, `RELOCATED`, and `recordStatus: 'ARCHIVED'` / `'MERGED'`.
   - Test `businessStatusLabel('TEMPORARILY_CLOSED', 'en') === 'Temporarily closed'` and `'ACTIVE', 'en' === 'Active'`, while default `businessStatusLabel('TEMPORARILY_CLOSED') === 'Tạm đóng cửa'`.
   - Test `parsePlacePostRead` preserves `editCount` (`0..2`) and `version` (`>= 1`) when present on `FULL` posts without altering existing fixtures where omitted.
3. In `frontend-web/tests/i18n.test.mjs`:
   - Assert every new `rating.*`, `post.edit*`, `post.closure*`, `place.closure*`, `place.writeShareOnly`, `composer.closure*` key exists in both `DICTIONARY.vi` and `DICTIONARY.en`.

- [ ] **Step 2: Run targeted unit tests to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/api.test.mjs tests/place-contract.test.mjs tests/i18n.test.mjs
```
Expected: FAIL because `parseReviewRatingSummary`, `isPlaceInteractionClosed`, `ApiError.details`, hydrated `editCount`/`reviewAttributes`, and new `i18n` keys do not exist yet.

- [ ] **Step 3: Implement contract & i18n updates across `api-client.ts`, `place-contract.ts`, `backend.ts`, `types.ts`, `adapters.ts`, and `i18n.ts`**

1. In `api-client.ts`, add `readonly details?: Record<string, unknown>` to `ApiError` and populate it when `envelope.details` is a plain object (`typeof raw === "object" && raw !== null && !Array.isArray(raw)`).
2. In `place-contract.ts`, implement `ReviewRatingSummary`, `parseReviewRatingSummary`, `isPlaceInteractionClosed`, `businessStatusLabel(status, locale = "vi")`, and optional `editCount` (0..2) / `version` (>=1) parsing in `parsePlacePostRead`.
3. In `backend.ts`, `types.ts`, and `adapters.ts`, add and hydrate `editCount` and `reviewAttributes` (importing `ReviewAttributeAnswer` type or matching `{ attributeId: string; score: number }`).
4. In `i18n.ts`, add the single grouped `// Sprint 2 UI wiring: rating, edit, closure` block inside both `VI_DICTIONARY` and `EN_DICTIONARY` with all keys listed in **Interfaces**.

- [ ] **Step 4: Run targeted unit tests to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/api.test.mjs tests/place-contract.test.mjs tests/i18n.test.mjs
```
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/lib/api-client.ts frontend-web/src/lib/place-contract.ts frontend-web/src/lib/backend.ts frontend-web/src/lib/types.ts frontend-web/src/lib/adapters.ts frontend-web/src/lib/i18n.ts frontend-web/tests/api.test.mjs frontend-web/tests/place-contract.test.mjs frontend-web/tests/i18n.test.mjs
git commit -m "feat(contracts): add rating summary, closure, and edit metadata contracts"
```

---

### Task 2: Typed Edit Builders, Closure-Aware Visibility Guard & Error Mapping

**Files:**
- Modify: `frontend-web/src/lib/place-post-contract.ts:108-123,296-342`
- Modify: `frontend-web/tests/place-post-contract.test.mjs`

**Interfaces:**
- Consumes: `PlaceBusinessStatus`, `PlaceRecordStatus` (`place-contract.ts`), `Locale` (`i18n.ts`), `ApiError` (`api-client.ts`).
- Produces (`place-post-contract.ts`):
  - `export const MAX_TYPED_POST_EDITS = 2`
  - `export type SharePatchBody = { expectedVersion: number; content?: string; mediaIds?: string[] }`
  - `export type ReviewPatchBody = { expectedVersion: number; content?: string; authorScore?: number; attributes?: ReviewAttributeAnswer[] }`
  - `export type SharePatchResponse = { postId: string; postType: "SHARE"; editCount: number; remainingEdits: number; version: number; content?: string; mediaUrls: string[] }`
  - `export type ReviewPatchResponse = { reviewId: string; postId: string; editCount: number; remainingEdits: number; version: number; ratingRecalculation: string }`
  - `export type TypedEditEligibility = { allowed: true; remainingEdits: number } | { allowed: false; reasonCode: "NOT_TYPED" | "NOT_OWNER" | "NOT_PUBLISHED" | "EDIT_LIMIT_REACHED" | "PLACE_CLOSED"; remainingEdits: number }`
  - `export function extractMediaIdFromUrl(url: string): string | null`
  - `export function getTypedEditEligibility(post: { own?: boolean; postType?: string; publishStatus?: string; editCount?: number }, placeBusinessStatus?: PlaceBusinessStatus | null, placeRecordStatus?: PlaceRecordStatus | null): TypedEditEligibility`
  - `export function buildSharePatchBody(input: { expectedVersion: number; initialContent: string; nextContent: string; initialMediaIds: readonly string[]; nextMediaIds: readonly string[]; initialExternalUrls?: readonly string[]; nextExternalUrls?: readonly string[] }): { body: SharePatchBody | null; error?: string }`
  - `export function buildReviewPatchBody(input: { expectedVersion: number; initialContent: string; nextContent: string; initialAuthorScore: number; nextAuthorScore: number | null; initialAttributes: readonly ReviewAttributeAnswer[]; nextAttributes: readonly DeepReviewDraftRow[]; categoryId: string | null }): { body: ReviewPatchBody | null; error?: string }`
  - `export function canUpgradeVisibility(post: { own?: boolean; audience?: string; postType?: string; publishStatus?: string; version?: number }, placeBusinessStatus?: PlaceBusinessStatus | null): boolean`
  - `export type TypedPostErrorContext = "create" | "visibility" | "edit" | "rating" | "interact"`
  - `export function mapTypedPostError(error: unknown, context?: TypedPostErrorContext, locale?: Locale): string`

- [ ] **Step 1: Write failing unit tests in `frontend-web/tests/place-post-contract.test.mjs` (Review Focus #1 & #4)**

Assert all of the following:
1. `extractMediaIdFromUrl('/api/media/abc-123/content/media.png') === 'abc-123'`, `extractMediaIdFromUrl('/api/media/abc-123/content/pic.jpg?v=1') === 'abc-123'`, while `'https://cdn.example/pic.jpg'` and `'/assets/a.png'` return `null`.
2. `getTypedEditEligibility`: allows own published `SHARE`/`REVIEW` with `editCount` `0`, `1`, or `undefined` (`remainingEdits` `2`/`1`/`2`); rejects `editCount >= 2` (`EDIT_LIMIT_REACHED`, `remainingEdits: 0`); allows `SHARE` on `TEMPORARILY_CLOSED` while rejecting `REVIEW` on `TEMPORARILY_CLOSED` (`PLACE_CLOSED`); rejects both on `PERMANENTLY_CLOSED`, `RELOCATED`, or non-`ACTIVE` `recordStatus` (`PLACE_CLOSED`).
3. `buildSharePatchBody`:
   - Returns `{ body: null }` (no `error`) when content and media set (order-insensitive!) are unchanged.
   - Omits `mediaIds` if only `content` changed; omits `content` if only `mediaIds` changed.
   - Rejects clearing existing non-blank `initialContent` to `""` (`error` set, even when `nextMediaIds` is non-empty — matching `PlaceLinkedPostPayload.validationSharePatchError:65`!).
   - Allows `nextContent: ""` when `initialContent` was `""` and `nextMediaIds` has `>= 1` item (omitting `content`); rejects `""` content when no media remains (`error` set).
   - Preserves `initialExternalUrls` cleanly on content-only edit (`nextExternalUrls` equals `initialExternalUrls` -> omits `mediaIds`, returns `{ expectedVersion, content }`); rejects adding/removing `mediaIds` while keeping any `nextExternalUrls` (`error` set); allows `mediaIds` replacement once `nextExternalUrls` is emptied.
   - Rejects `> 20` `mediaIds`, and never emits `postType`/`placeId`/`visibility`/`review`.
4. `buildReviewPatchBody`:
   - Returns `{ body: null }` (no `error`) when content, `authorScore`, and normalized sorted rated attributes are unchanged (including when `DeepReviewSection` has unrated `score: null` rows and `initialAttributes` is `[]`).
   - **Never emits `mediaIds`**, `postType`, `placeId`, `placeProposalId`, or `visibility`.
   - Emits `attributes: []` when previously saved attributes are removed; rejects clearing non-empty `initialContent` to blank; allows unchanged blank `initialContent` when `authorScore` or `attributes` changed; rejects wrong-category attributes or `> 12` attributes.
5. `canUpgradeVisibility` returns `false` when `placeBusinessStatus` is `PERMANENTLY_CLOSED` or `RELOCATED`, and `true` for `ACTIVE`, `TEMPORARILY_CLOSED`, or omitted.
6. `mapTypedPostError` translates `SHARE_EDIT_LIMIT_REACHED`, `REVIEW_EDIT_LIMIT_REACHED`, `IMMUTABLE_FIELD`, `SELF_RATING_NOT_ALLOWED`, `REVIEW_NOT_RATEABLE`, `PLACE_CLOSED` (in `"interact"`, `"edit"`, `"rating"`, `"create"`, `"visibility"`), and `CONCURRENT_MODIFICATION` in both `"vi"` (preserving existing tests) and `"en"`.

- [ ] **Step 2: Run unit tests to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/place-post-contract.test.mjs
```
Expected: FAIL on missing exports.

- [ ] **Step 3: Implement typed edit builders, closure guards, and error mappings in `frontend-web/src/lib/place-post-contract.ts`**

Use one table of `{ vi, en }` messages for `mapTypedPostError` and shared validation helpers (`sameStringSet`, `normalizeReviewAnswers`) so there is zero duplicated logic.

- [ ] **Step 4: Run unit tests to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/place-post-contract.test.mjs tests/post-visibility-upgrade.test.mjs
```
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add frontend-web/src/lib/place-post-contract.ts frontend-web/tests/place-post-contract.test.mjs
git commit -m "feat(contracts): add typed share and review edit builders and error mappings"
```

---

### Task 3: `SocialProvider` Typed Edit, Community Rating & Place Summary Refresh

**Files:**
- Modify: `frontend-web/src/components/social-provider.tsx:62-63,153-163,372-392,582-610,663-807`
- Modify: `frontend-web/tests/provider-sync.test.mjs`

**Interfaces:**
- Consumes: `SharePatchBody`, `ReviewPatchBody`, `SharePatchResponse`, `ReviewPatchResponse` (`place-post-contract.ts`), `ReviewRatingSummary`, `parseReviewRatingSummary` (`place-contract.ts`), `ApiError`, `SessionChangedError`.
- Produces (`useSocial()` — all new fields/methods optional on `SocialContextValue` so existing VM mocks keep working):
  - `loadPost(id: string): Promise<Post | null>` (returns hydrated `Post | null`, preserves existing throw behavior on errors)
  - `refreshPlaceSummary(placeId: string): Promise<ResolvedPlaceSummary | null>`
  - `editSharePost(id: string, body: SharePatchBody, idempotencyKey: string): Promise<SharePatchResponse>`
  - `editReviewPost(id: string, body: ReviewPatchBody, idempotencyKey: string): Promise<ReviewPatchResponse>`
  - `submitCommunityRating(reviewId: string, score: number, idempotencyKey: string, placeId?: string): Promise<ReviewRatingSummary>`
  - `reviewRatingRevisions: Record<string, number>`

- [ ] **Step 1: Write failing tests in `frontend-web/tests/provider-sync.test.mjs` (Review Focus #2)**

Test:
1. `loadPost('post-1')` returns the hydrated `Post` object (including `editCount`, `version`, `reviewAttributes`).
2. `refreshPlaceSummary('place-1')` requests `GET /api/places/place-1` and `GET /api/places/place-1/rating` and updates `placesById['place-1']` (rating, `reviewCount`, `businessStatus`).
3. `editSharePost` sends `PATCH /api/shares/{id}` with `Idempotency-Key`, updates `posts` (`text`, `media`, `editCount`, `version`), and on `409 CONCURRENT_MODIFICATION` or `SHARE_EDIT_LIMIT_REACHED` awaits `GET /api/posts/{id}` to re-sync stale `version`/`editCount` (without emitting a duplicate raw English toast), and on `409 PLACE_CLOSED` refreshes `placesById[placeId]`.
4. `editReviewPost` sends `PATCH /api/reviews/{id}` with `Idempotency-Key`, updates `posts` (`text`, `authorScore`, `reviewAttributes`, `editCount`, `version`), bumps `reviewRatingRevisions[id]`, and calls `refreshPlaceSummary(placeId)` when `authorScore` changed; on `409 CONCURRENT_MODIFICATION`/`REVIEW_EDIT_LIMIT_REACHED` awaits `loadPost(id)`.
5. `submitCommunityRating` sends `PUT /api/reviews/{id}/community-rating` with `{ score }` and `Idempotency-Key`, parses `ReviewRatingSummary`, and refreshes `placesById[placeId]` rating.
6. Account reset clears `reviewRatingRevisions` back to `{}`.

- [ ] **Step 2: Run provider sync test to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/provider-sync.test.mjs
```
Expected: FAIL because new methods do not exist on `useSocialState()`.

- [ ] **Step 3: Implement shared place-summary fetcher and typed edit / rating actions in `frontend-web/src/components/social-provider.tsx`**

1. Extract one internal helper `loadPlaceSummary(placeId, version)` reused by BOTH the `useEffect` (`missingPlaceIds`) and `refreshPlaceSummary(placeId)`, passing `{ anonymous: !api.getSession() }` to `/api/places/{id}` and `/api/places/{id}/rating`.
2. Return `hydrated[0] ?? null` from `loadPost(id)`.
3. Implement `editSharePost`, `editReviewPost`, `submitCommunityRating`, and `reviewRatingRevisions` state (reset in the `session?.accountId` effect). Do NOT wrap these 3 actions in `perform(...)` so callers (`PostCard` / `ReviewCommunityRating`) surface a single localized `mapTypedPostError` message without a raw English toast flash. On `409 CONCURRENT_MODIFICATION` / `*_EDIT_LIMIT_REACHED`, await `loadPost(id).catch(() => null)` before rethrowing; on `409 PLACE_CLOSED`, await `refreshPlaceSummary(placeId).catch(() => null)` if `placeId` is known.
4. Expose new members on `SocialContextValue` as optional properties (`?:`) alongside `placesById?`, `clearProfilePosts?`, `openComposer?`.

- [ ] **Step 4: Run provider sync & dependent tests to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/provider-sync.test.mjs tests/friends-profile-privacy.test.mjs tests/shared-post.test.mjs
```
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
- Consumes: `api`, `ApiError`, `SessionChangedError` (`@/lib/api-client`), `ReviewRatingSummary`, `parseReviewRatingSummary` (`@/lib/place-contract`), `createIdempotencyKey`, `mapTypedPostError` (`@/lib/place-post-contract`), `resolveLocaleTools`, `translate`, `Locale` (`@/lib/i18n`), `Button` (`@/components/ui/button`).
- Produces (`review-community-rating.tsx`):
  - `export function ReviewCommunityRating(props: { reviewId: string; authorScore?: number; placeId?: string; own?: boolean; authenticated: boolean; canRate: boolean; placeClosed?: boolean; locale?: Locale; refreshRevision?: number; onSummaryChange?: (summary: ReviewRatingSummary) => void; onRated?: (summary: ReviewRatingSummary) => void; submitRating?: (reviewId: string, score: number, idempotencyKey: string, placeId?: string) => Promise<ReviewRatingSummary> })`

- [ ] **Step 1: Write failing unit tests in `frontend-web/tests/review-community-rating.test.mjs` (Review Focus #3 & #5)**

Test inside `node:vm` (restricting hook shim to ONLY `useState`, `useRef`, `useEffect`!):
1. Loads `GET /api/reviews/rev-1/rating-summary` (`anonymous: false` when authenticated, `anonymous: true` when guest), renders `authorScore` ($A$), `communityAverage` ($C$) & `communityCount` ($n$), `reviewScore` ($P$), `weight` ($w$), and `myScore` highlighted stars (`aria-pressed="true"`).
2. When `own: true` -> renders read-only summary + `rating.ownDisabled` note and zero interactive `[data-community-rate-score]` buttons.
3. When `authenticated: false` -> omits `[data-community-rate-score]` buttons and renders `rating.guestPrompt` cleanly even when `myScore` is absent in the API response.
4. When `placeClosed: true` -> omits interactive buttons and shows `rating.closedDisabled`; when `canRate: false && !placeClosed && authenticated && !own` -> omits interactive buttons and shows `rating.anonymousDisabled`.
5. When `GET /api/reviews/rev-1/rating-summary` returns `404`, `401`, or `501` -> degrades cleanly using `authorScore` fallback and emits ZERO `role="alert"` nodes.
6. Clicking a star calls `PUT /api/reviews/rev-1/community-rating` (or `props.submitRating`) with exact body `{ score }` and `Idempotency-Key`, reuses key on transient retry for the same score, rotates key on `IDEMPOTENCY_KEY_REUSED`, updates displayed `P`, `C`, `n`, `w`, `myScore`, and fires `onSummaryChange` + `onRated`.
7. Surfaces localized VI/EN `role="alert"` on `SELF_RATING_NOT_ALLOWED` or `REVIEW_NOT_RATEABLE` without crashing on stale out-of-order fetch resolutions, and passes an inline `onSummaryChange` callback without triggering repeat fetches.

- [ ] **Step 2: Run new test to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/review-community-rating.test.mjs
```
Expected: FAIL because `review-community-rating.tsx` does not exist.

- [ ] **Step 3: Implement `frontend-web/src/components/review-community-rating.tsx`**

Use ONLY `useState`, `useRef`, `useEffect` (no `useMemo`/`useCallback`/`useId`). Store `onSummaryChange` in a ref (`onSummaryChangeRef.current = onSummaryChange`) so inline callbacks never re-trigger `GET /api/reviews/{id}/rating-summary`. Guard `if (!reviewId || typeof api?.request !== "function") return;` in `useEffect` for SSR/mock safety. Degrade silently (zero `role="alert"`) on `404`/`401`/`501` summary loads. Use Spatial Bento CSS tokens (`--surface-subtle`, `--border-subtle`, `--score-amber`, `--score-amber-soft`, `tabular-nums`) and responsive wrapping for 375px mobile.

- [ ] **Step 4: Run test to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/review-community-rating.test.mjs
```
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
- Modify: `frontend-web/tests/post-visibility-upgrade.test.mjs`
- Modify: `frontend-web/tests/block-cross-module-ux.test.mjs`

**Interfaces:**
- Consumes: `ReviewCommunityRating` (`./review-community-rating`), `DeepReviewSection` (`./deep-review-section`), `getTypedEditEligibility`, `extractMediaIdFromUrl`, `buildSharePatchBody`, `buildReviewPatchBody`, `canUpgradeVisibility`, `mapTypedPostError`, `MAX_POST_MEDIA` (`@/lib/place-post-contract`), `isPlaceInteractionClosed` (`@/lib/place-contract`), `social.placesById`, `social.editSharePost`, `social.editReviewPost`, `social.submitCommunityRating`, `social.refreshPlaceSummary`, `social.reviewRatingRevisions`, `social.loadPost`, `social.uploadMedia`, `social.session`.
- Produces (`post-card.tsx`):
  - `data-menu-action="edit"` enabled for own legacy posts AND own published typed `SHARE`/`REVIEW` posts when `getTypedEditEligibility(post, place?.businessStatus, place?.recordStatus).allowed` is true; rendered `disabled` with remaining-count / closed-place label when `editCount >= 2` or Place closure blocks that post type.
  - Typed Edit modal (`data-testid="typed-edit-dialog"`) showing remaining edits (`data-testid="edit-remaining-badge"`), `SHARE` content + media attachments (add/remove up to 20, preserving legacy external URLs on content-only edits) OR `REVIEW` content + 1–5 `authorScore` (`data-edit-author-score`) + `DeepReviewSection` (with read-only media notice), and `[data-testid="save-post-edit"]`.
  - Archive banner (`data-testid="post-closure-banner"`, `data-closure-status={place.businessStatus}`, `role="status"`) and hard UI lock (`canReact = false`, `canComment = false`, `canRate = false`) when `isPlaceInteractionClosed(place)` is true.
  - `<ReviewCommunityRating>` inside published `REVIEW` cards + header score ring updating to live `reviewScore`.

- [ ] **Step 1: Update `bento-post-card.test.mjs`, `post-visibility-upgrade.test.mjs`, `block-cross-module-ux.test.mjs`, and create `post-typed-edit.test.mjs` (Review Focus #1, #2, #4, #5)**

1. Wire `@/lib/place-contract`, `./review-community-rating`, and `./deep-review-section` into `require` shims of `bento-post-card.test.mjs`, `post-visibility-upgrade.test.mjs`, and `block-cross-module-ux.test.mjs`.
2. In `bento-post-card.test.mjs`: replace the obsolete commit-`7ef0fde` test (`Edit Post is shown for own legacy posts and hidden for own typed SHARE/REVIEW posts`) with assertions that own published `SHARE`/`REVIEW` shows `data-menu-action="edit"` enabled with `2/2` remaining when `editCount: 0`, disabled when `editCount: 2` (`0/2`) or Place is `PERMANENTLY_CLOSED`, `REVIEW` edit is disabled on `TEMPORARILY_CLOSED` while `SHARE` edit remains enabled, and published `REVIEW` mounts `ReviewCommunityRating`.
3. In `block-cross-module-ux.test.mjs`: add test asserting `409 PLACE_CLOSED` on reaction/comment renders localized VI/EN copy via `mapTypedPostError` instead of raw English `"Place is closed..."` while keeping historical comments intact.
4. Create `post-typed-edit.test.mjs`:
   - Test opening `SHARE` edit (`content` + add/remove `/api/media/{id}/content/...` attachments -> `editSharePost` receives `{ expectedVersion, content?, mediaIds? }` without `postType`/`placeId`/`visibility`); test no-op save skips API call and shows `post.editNoChanges`; test clearing existing non-blank `content` is blocked with alert; test content-only edit on a `SHARE` with legacy external URL preserves media by omitting `mediaIds`.
   - Test opening `REVIEW` edit (`authorScore` + `DeepReviewSection` -> `editReviewPost` NEVER emits `mediaIds`, `placeId`, `visibility`, or `postType`).
   - Test opening typed edit when Feed DTO omitted `editCount`/`version`/`reviewAttributes`/`placesById[placeId]` awaits `loadPost(post.id)` + `refreshPlaceSummary(post.placeId)` and seeds draft from the returned `Post`.
   - Test handling `409 CONCURRENT_MODIFICATION` & `SHARE_EDIT_LIMIT_REACHED`, and `canUpgradeVisibility` locking on `PERMANENTLY_CLOSED`.

- [ ] **Step 2: Run `PostCard` tests to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/bento-post-card.test.mjs tests/post-typed-edit.test.mjs tests/post-visibility-upgrade.test.mjs tests/block-cross-module-ux.test.mjs tests/shared-post.test.mjs tests/friends-profile-privacy.test.mjs
```
Expected: FAIL on missing typed edit dialog, closure banner, and rating wiring.

- [ ] **Step 3: Implement typed edit modal, `ReviewCommunityRating`, and closure guards in `frontend-web/src/components/post-card.tsx`**

1. Keep `useState`, `useRef`, `useEffect` only (NO `useMemo`/`useCallback`/`useId`).
2. Keep legacy `editPost` path intact when `!post.postType`.
3. Add `openEditDialog()` for typed posts: open dialog, set `editHydrating = true` when `post.editCount === undefined || post.version === undefined || (isReview && post.reviewAttributes === undefined)` or `(isReview && post.placeId && !place?.primaryCategoryId)`, await `loadPost` (using its returned `Post`) and `refreshPlaceSummary(post.placeId)` as needed before seeding draft (`editText`, `editAttachments` with `extractMediaIdFromUrl`, `editScore`, `editAttributes`, `editInitialAttributes`, `editExpectedVersion`, `editInitialEditCount`).
4. On save: upload any new `File` attachments via `social.uploadMedia(file, "POST")` for `SHARE`, call `buildSharePatchBody` or `buildReviewPatchBody`, close with `post.editNoChanges` toast on `body === null && !error`, enforce `Idempotency-Key` reuse/rotation, and surface localized `mapTypedPostError(cause, "edit", locale)`.
5. Pass `place?.businessStatus` into `canUpgradeVisibility(post, place?.businessStatus ?? null)` and check `!placeInteractionClosed`. In `upgradeVisibility()`, pass `locale` into `mapTypedPostError(cause, "visibility", locale)` and refresh `placeId` on `PLACE_CLOSED`.
6. Update `runAction`: if `(cause as ApiError)?.code === "PLACE_CLOSED"`, map via `mapTypedPostError(cause, context === "interact" ? "interact" : "edit", locale)` and refresh `post.placeId` instead of letting `mapRelationshipError` leak raw English.
7. Mount `<ReviewCommunityRating>` inside published `REVIEW` cards (`!post.publishStatus || post.publishStatus === "PUBLISHED"`) using `authenticated={Boolean(social.session || social.self?.id)}` and `onSummaryChange` updating header `renderReviewScoreRing`.
8. Render `data-testid="post-closure-banner"` (`role="status"`, `data-closure-status={place?.businessStatus}`) when `placeInteractionClosed` is true.

- [ ] **Step 4: Run all `PostCard` & SSR unit tests to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/bento-post-card.test.mjs tests/post-typed-edit.test.mjs tests/post-visibility-upgrade.test.mjs tests/block-cross-module-ux.test.mjs tests/shared-post.test.mjs tests/friends-profile-privacy.test.mjs
```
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
- Modify: `frontend-web/src/components/composer.tsx:319-325,518-530,620-646,850-1005`
- Modify: `frontend-web/tests/place-detail.test.mjs`
- Modify: `frontend-web/tests/composer-share-review.test.mjs`

**Interfaces:**
- Consumes: `ReviewCommunityRating` (`@/components/review-community-rating`), `isPlaceInteractionClosed`, `businessStatusLabel` (`@/lib/place-contract`), `canPostToTarget`, `mapTypedPostError` (`@/lib/place-post-contract`).
- Produces (`place-detail.tsx`):
  - Renders `data-testid="place-closure-banner"` (`role="status"`, `data-closure-status={place.businessStatus}`) whenever `place.businessStatus !== "ACTIVE" || place.recordStatus !== "ACTIVE"`.
  - Renders `<ReviewCommunityRating>` ONLY inside `FULL` `REVIEW` cards (`post.accessMode === "FULL" && post.postType === "REVIEW" && post.review`), passing `own={Boolean(session?.accountId && post.author.id === session.accountId)}`, `canRate={post.permissions.canRate}`, `placeClosed={isPlaceInteractionClosed(place)}`, `submitRating={social.submitCommunityRating}`, and `onRated={() => setRatingReload(c => c + 1)}` so `GET /api/places/{id}/rating` immediately refreshes.
  - Localizes `businessStatusLabel(place.businessStatus, locale)` and `#placeWritePostBtn` copy (`t("place.writeShareOnly")` when `TEMPORARILY_CLOSED`, hidden when `isPlaceInteractionClosed(place)`).
- Produces (`composer.tsx`):
  - `setTarget` switches `REVIEW -> SHARE` and clears `authorScore`/`attributes` when selecting a `TEMPORARILY_CLOSED` Place.
  - When `target?.kind === "place"` is `TEMPORARILY_CLOSED`: `#postTypeTabREVIEW` is `disabled` and `data-testid="composer-closure-notice"` (`role="status"`) is visible.
  - When `target?.kind === "place"` is `PERMANENTLY_CLOSED` / `RELOCATED`: `data-testid="composer-closure-notice"` (`role="alert"`) is visible and both `#postTypeTabREVIEW` and `#sendPostBtn` are `disabled`.
  - Passes `locale` to `mapTypedPostError(cause, "create", locale)`.

- [ ] **Step 1: Write failing tests in `place-detail.test.mjs` and `composer-share-review.test.mjs` (Review Focus #3, #4, #5)**

- In `place-detail.test.mjs`:
  1. Wire `@/components/review-community-rating` in the VM `require` shim (capturing props and firing `onRated` in tests, while keeping zero spurious `role="alert"` on existing tests!).
  2. Test `TEMPORARILY_CLOSED` Place renders `data-testid="place-closure-banner"` (`data-closure-status="TEMPORARILY_CLOSED"`), keeps `#placeWritePostBtn` visible with share-only copy in both `vi` and `en`, localizes `businessStatusLabel(place.businessStatus, 'en')`, and mounts `ReviewCommunityRating` on `FULL` `REVIEW` cards with `placeClosed: false` (and NEVER on `ANONYMOUS_READ_ONLY` cards!).
  3. Test `PERMANENTLY_CLOSED` and `RELOCATED` Places render read-only archive `place-closure-banner` (`role="status"`), hide `#placeWritePostBtn`, keep historical posts/ratings readable, and pass `placeClosed: true` to `ReviewCommunityRating`.
  4. Test `ReviewCommunityRating`'s `onRated` callback increments `ratingReload` and re-fetches `/api/places/{id}/rating`.
- In `composer-share-review.test.mjs`:
  1. Test selecting a `TEMPORARILY_CLOSED` Place while on `REVIEW` switches to `SHARE`, disables `#postTypeTabREVIEW`, and shows `composer-closure-notice` (`role="status"`).
  2. Test selecting a `PERMANENTLY_CLOSED` or `RELOCATED` Place disables `#sendPostBtn` and `#postTypeTabREVIEW` and shows `composer-closure-notice` (`role="alert"`).

- [ ] **Step 2: Run targeted unit tests to verify failure**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/place-detail.test.mjs tests/composer-share-review.test.mjs
```
Expected: FAIL on missing banners, disabled tab/button states, localized status, and `ReviewCommunityRating` mount.

- [ ] **Step 3: Implement closure UX & rating refresh wiring in `place-detail.tsx` and `composer.tsx`**

Implement all `PlaceDetail` and `Composer` behaviors from **Interfaces** above, keeping hooks in `place-detail.tsx` limited to `useState`/`useRef`/`useEffect`/`useSyncExternalStore`.

- [ ] **Step 4: Run targeted unit tests to verify pass**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
node --experimental-strip-types --test tests/place-detail.test.mjs tests/composer-share-review.test.mjs tests/spatial-map-rail.test.mjs
```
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
  - Forward `error.details` in HTTP error envelopes (`reply(...)` / `catch`).
  - Handle anonymous or authenticated `GET /api/reviews/{id}/rating-summary` BEFORE the token gate (returning `myScore` when authenticated, omitting `myScore` for guests, returning `404` for `FRIENDS` outsider/guest or blocked).
  - Exact mirrors of `PUT /api/reviews/{id}/community-rating`, `ReviewScoring`-based `GET /api/places/{id}/rating` (preserving seeded `state.placeRatings` fallback when no published `REVIEW` exists in `state.posts` for `test_connected_places.py`), `PATCH /api/shares/{id}`, `PATCH /api/reviews/{id}`, `PLACE_CLOSED` on `PATCH /api/posts/{id}/visibility` & `PUT /api/comments/{id}`, and `permissions.canRate = canInteract && actor !== post.authorId && post.postType === 'REVIEW'`.
- Produces (`test_connected_sprint2_wiring.py`): End-to-end headless Chrome tests covering:
  1. Community Rating: author sees read-only rating (`SELF_RATING_NOT_ALLOWED` prevented); second user rates `3★` then updates to `5★` (verifying `n = 1` stays 1, $P = 0.5 A + 0.5 C$ and Place rating update live on `/places/[id]` and `/post/[id]`); guest sees read-only summary (`myScore` omitted).
  2. Typed 2-Edit `SHARE` & `REVIEW`: edit `SHARE` text + media twice (`2/2 -> 1/2 -> 0/2` disabled), edit `REVIEW` `authorScore` + attributes twice (`0/2` disabled), verify `PATCH` payloads (no `mediaIds` on `REVIEW`) and Place score update.
  3. Closure Rules (`TEMPORARILY_CLOSED` vs `PERMANENTLY_CLOSED`): `TEMPORARILY_CLOSED` banner, `REVIEW` tab disabled in Composer, `SHARE` create & edit allowed, community rating still allowed; `PERMANENTLY_CLOSED` archive banner on `/places/[id]` & `PostCard`, write/edit/rating/comment/reaction controls locked while historical posts & comments remain visible, verified in both `vi`/`en` and `light`/`dark` across desktop (`1440×900`) and mobile (`375×812`) viewports with zero horizontal overflow.

- [ ] **Step 1: Update `backend-fixture.mjs` and `test_connected_share_review.py`, and add `test_connected_sprint2_wiring.py` registered in `run_connected.py`**

Update `test_connected_share_review.py` lines 153-155, 175-177, 200-202 to expect typed Edit (`any('Chỉnh sửa bài viết' in item or 'Edit Post' in item for item in menu)`), implement all Sprint 2 endpoints & `details` envelope in `backend-fixture.mjs`, and author `test_connected_sprint2_wiring.py` registered in `run_connected.py`.

- [ ] **Step 2: Run full frontend static & unit verification suite**

Run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web`:
```bash
npm run lint && npm run typecheck && npm run test:unit
```
Expected: 0 lint errors, 0 TypeScript errors, 100% unit tests PASS.

- [ ] **Step 3: Build production bundle with RAM cap and run connected Chrome E2E suite (single worktree only!)**

Verify no other worktree is running `next build` or Chrome, then run inside `D:\SocialMediaPlatform\wt-se214-51\frontend-web` (PowerShell):
```pwsh
$env:NODE_OPTIONS='--max-old-space-size=1536'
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
