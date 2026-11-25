# SE214-43 — Fanpage UI Design Spec (Finalized)

**Date:** 2026-11-25  
**Branch / Worktree:** `SE214-43` @ `D:\SocialMediaPlatform\wt-se214-43` (synced to `origin/main` `9f553ba`, including PR `#76` Spatial Bento UI + VI/EN i18n and PR `#77`)  
**Jira:** [SE214-43](https://edison001002019.atlassian.net/browse/SE214-43) — Fanpage UI · Sprint 3 · Scope P0 · 5 SP  
**SRS & Checklist References:** `FR-17`, `BR-15`, `BR-16`, `BR-17`, `BR-18`, `BR-28`, `UC-FAN-01`, `UC-FAN-02`, `UC-FAN-03`, `UC-FAN-06`, `F03`, `AT-31`, `AT-32` (`PB-08_SRS_v1.4_Ban_sach.docx`, `PB-62_Checklist_AC_Test_Cases_v1.4_Ban_sach.docx` §3 `[835-842]`)  
**Related Tickets:**
- **`SE214-41`** (PR `#54`, **MERGED**) — `fanpage-service`: Fanpage CRUD, follow/unfollow, `OWNER`/`ADMIN`/`EDITOR` guards, branch Place verification (`BR-15`, `AT-31`, `AT-32`).
- **`SE214-42`** (Sprint 3, Backend — Hoàng, **NOT yet merged**) — Fanpage `REVIEW` reply (`AT-33`, `AT-34`, `AT-48`) and self-declared/canonical Place update backend endpoints (`BR-18`).

---

## 1. Intent & Why

`fanpage-service` (`SE214-41`) and gateway routes (`/api/pages/**`, `/api/fanpage-verifications/**`) are already merged on `origin/main`, while `frontend-web` (now running the Spatial Bento design system with VI/EN i18n from PR `#76`) currently exposes zero UI for Fanpages.

`SE214-43` delivers the complete Fanpage user, owner, and System Admin experience inside Spatial Bento:
1. Authenticated users can discover, search, create, follow/unfollow Fanpages, and read Fanpage posts.
2. Fanpage `OWNER`s can apply for Official Place verification per branch with `BR-15` category-specific image evidence (`SPACE` + `MENU` for Café/Food; `SPACE` + `CATALOG` for Fashion), track verification statuses (`PENDING` / `APPROVED` / `REJECTED` / `CONFLICT`), and manage `ADMIN`/`EDITOR` roles with zero UI path to assign or escalate to `OWNER` (`BR-16`, `F03`, `AT-31`).
3. Page Managers (`OWNER`, `ADMIN`, `EDITOR`) can publish Fanpage posts (`POST /api/posts` with `pageId`).
4. System `ADMIN`s can review verification requests at `/pages/verifications/admin`, inspect evidence images, reject with a required reason, or approve while enforcing at most one Official Fanpage per Place (`AT-32` / `409 FANPAGE_PLACE_CONFLICT`).
5. `/pages/[id]` provides a dedicated **Information & Amenities** tab implementing `BR-18` and `BR-28` separation grounded 100% in live backend APIs (`GET /api/pages/{id}` + `GET /api/places/{officialPlaceId}`) with an explicit typed adapter seam ready for `SE214-42`.

---

## 2. Locked Design Decisions

1. **Decision 1A (`BR-18` / `BR-28` Information & Amenities Panel):** Ship the separated Canonical Place Info (`Thông tin chuẩn của Địa điểm · Cần Admin duyệt khi thay đổi`) vs. Self-Declared Fanpage Info (`Thông tin & Tiện ích tự khai · Tách biệt hoàn toàn với đánh giá cộng đồng`) tab grounded 100% in live `GET /api/pages/{id}` + `GET /api/places/{officialPlaceId}`, backed by an explicit typed adapter interface (`FanpagePlaceInfoAdapter`) ready for `SE214-42`. Zero fake backend endpoints that would 404 against live Java services.
2. **Decision 2A (System Admin Verification Queue):** Include `/pages/verifications/admin` inside `SE214-43`, powered by live `GET /api/fanpage-verifications` and `POST /api/fanpage-verifications/{id}/decision` so `AT-32` (`409 FANPAGE_PLACE_CONFLICT`) is verifiable end-to-end.
3. **Decision 3A (`AppShell` Navigation Visibility):** Expose `"Fanpage"` / `"Fanpages"` (`/pages`) directly in `AppShell`'s primary `#navMenu` pill bar (unflagged, bilingual VI/EN via `src/lib/i18n.ts`), and conditionally render `"Duyệt Fanpage"` / `"Fanpage Admin"` (`/pages/verifications/admin`) only when `useSystemAdminAccess().authorized === true`.

---

## 3. Spatial Bento & Design Craft Standards

All UI files (`frontend-web/src/components/fanpage-*.tsx`, `frontend-web/src/app/pages/**`) MUST integrate seamlessly into PR `#76`'s Spatial Bento design system and follow the installed craft skills (`impeccable`, `design-taste-frontend`, `high-end-visual-design`, `shadcn`, `ui-ux-pro-max`, `a11y-debugging`):
- **Surface & Token System:** Use `src/app/tokens.css` variables exclusively (`--surface-canvas`, `--surface-card`, `--surface-subtle`, `--border-subtle`, `--border-strong`, `--border-accent`, `--text-main`, `--text-sub`, `--accent`, `--accent-soft`, `--accent-fg`, `--accent-ink`, `--status-open`, `--status-open-soft`, `--score-amber`, `--score-amber-soft`, `--danger`) and `.bento-shell` / `.bento-core` / `.tabular-nums` framing. Never hardcode `#cc3d53` or pastel post backgrounds.
- **UI Primitives:** Reuse `@/components/ui/button`, `@/components/ui/input`, `@/components/ui/textarea`, `@/components/ui/dialog`, and `@/components/secure-media` (`SecureImage`).
- **Isolated Stylesheet:** Place any Fanpage-specific structural styles (status tone pills, wrapping guards) in `frontend-web/src/app/pages/fanpage.css` imported only by Fanpage components/routes. Do not edit `globals.css`, `tokens.css`, or `legacy-layout.css`.
- **Theme, Bilingual & Viewport Parity:** Full VI (`"vi"`, default) / EN (`"en"`) translations via `resolveLocaleTools(useSocial())`, dark/light WCAG AA contrast parity, explicit `<label>` associations, semantic `role="tablist"` / `role="tab"` / `aria-selected`, `role="alert"` / `role="status"` announcements, and **zero horizontal overflow** (`scrollWidth <= innerWidth`) at **`1440×900` desktop** and **`375×812` / `320×640` mobile** with `[overflow-wrap:anywhere]` and `min-w-0` on long IDs/names.
- **No Unrelated Shared Edits:** Strictly preserve existing Feed, Map Rail, Composer, PostCard, PlaceDetail, SocialProvider, Friends, Messages, Notifications, Profile, and Settings hooks.

---

## 4. Verified Live Backend Contracts (`origin/main` @ `9f553ba`)

All paths below were verified directly against `services/fanpage-service`, `services/post-service`, `services/media-service`, `common/common-lib`, and `infra/api-gateway`:

| Endpoint | Method | Auth / Role | Exact Request Contract | Live Response / Error Contract |
|---|---|---|---|---|
| `/api/pages` | `POST` | Authenticated | `{ name (@NotBlank), category?, description? }` | `201 ApiResponse<Fanpage>` (creator gets `PageAdmin(OWNER)`); `400` blank name or profanity |
| `/api/pages` | `GET` | Authenticated | `?name=&page=0&size=20` | `200 ApiResponse<PageResponse<Fanpage>>` |
| `/api/pages/{id}` | `GET` | Authenticated | Path `id` | `200 ApiResponse<Fanpage>`: `{ id, name, category, description, avatarUrl, coverUrl, ownerId, followerCount, verified, officialPlaceId, verifiedAt, createdAt }`; `404` |
| `/api/pages/me/managed` | `GET` | Authenticated | `?page=0&size=20` | `200 ApiResponse<PageResponse<Fanpage>>` (every page where viewer is `OWNER`, `ADMIN`, or `EDITOR`) |
| `/api/pages/me/followed` | `GET` | Authenticated | `?page=0&size=20` | `200 ApiResponse<PageResponse<Fanpage>>` |
| `/api/pages/{id}/follow` | `POST` | Authenticated | — | `201 ApiResponse<PageFollower({ id, pageId, userId, createdAt })>`; `409` if already following; `404` page missing |
| `/api/pages/{id}/follow` | `DELETE` | Authenticated | — | `200 ApiResponse<null>`; `404` if not following |
| `/api/pages/{id}/followers` | `GET` | Authenticated | `?page=0&size=20` | `200 ApiResponse<PageResponse<PageFollower>>` |
| `/api/pages/{id}/admins` | `POST` | **Page `OWNER` only** | `{ userId (@NotBlank), role: "ADMIN" \| "EDITOR" }` | `200 ApiResponse<PageAdmin({ id, pageId, userId, role, addedAt })>`; **`403`** if caller ≠ `OWNER` or `role === "OWNER"` (`AT-31`/F03) |
| `/api/pages/{id}/admins/{userId}` | `DELETE` | **Page `OWNER` only** | Path `id`, `userId` | `200 ApiResponse<null>`; `403` non-owner; `400` removing `OWNER`; `404` target not an admin |
| `/api/pages/{id}/verifications` | `POST` | **Page `OWNER` only** | `{ fanpageId (@NotBlank = id), placeId (@NotBlank), businessCategory?, evidence: [{ mediaId, type }], businessRegistration?, contactPhone?, contactEmail?, note? }` (1–10 items; `type ∈ SPACE \| MENU \| CATALOG \| LICENSE \| LEASE \| OTHER`) | `201 ApiResponse<VerificationResponse>`; `400` missing `BR-15` evidence / >10 items / Place service error; `403` non-owner; `404` page/place not found; **`409` (`code="PLACE_CLOSED"`)** if Place is `PERMANENTLY_CLOSED` or `RELOCATED`; **`409`** if duplicate `PENDING` or already verified official for that Place |
| `/api/fanpage-verifications/me` | `GET` | Authenticated | `?page=0&size=20` | `200 ApiResponse<PageResponse<VerificationResponse>>` (filtered by `applicantId == currentUserId`) |
| `/api/fanpage-verifications/{id}` | `GET` | Authenticated | Path `id` | `200 ApiResponse<VerificationResponse>`: `{ id, fanpageId, placeId, applicantId, status, evidenceMediaIds, businessCategory, businessRegistration, contactPhone, contactEmail, note, rejectionReason, reviewedBy, reviewedAt, createdAt, updatedAt }` |
| `/api/fanpage-verifications` | `GET` | **System `ADMIN` only** | `?status=PENDING\|APPROVED\|REJECTED\|CONFLICT&page=0&size=20` | `200 ApiResponse<PageResponse<VerificationResponse>>`; `403` non-admin |
| `/api/fanpage-verifications/{id}/decision` | `POST` | **System `ADMIN` only** | `{ action: "APPROVE" \| "REJECT", rejectionReason? }` | `200 ApiResponse<VerificationResponse>`; `400` missing `rejectionReason` on `REJECT`; `409` (`code="PLACE_CLOSED"`) on `PERMANENTLY_CLOSED`/`RELOCATED` Place; **`409`** (`message` contains `"FANPAGE_PLACE_CONFLICT"`, **no `code` field**, **persists `status="CONFLICT"`**) when Place already has an active Official Fanpage (`AT-32`) |
| `/api/media/upload` | `POST` | Authenticated | `multipart/form-data` (`file` + `purpose="PAGE"`) | **`200`** `ApiResponse<{ id, url }>`; image-only (`image/jpeg`, `image/png`, `image/gif`, `image/webp`), non-empty, `<= 10 MB` |
| `/api/media/{id}` | `GET` | Authenticated | Path `id` | `200 ApiResponse<{ id, ownerId, url, contentType, purpose, sizeBytes, createdAt }>` |
| `/api/posts/page/{pageId}` | `GET` | Authenticated | `?page=0&size=20` | `200 ApiResponse<PageResponse<Post>>` |
| `/api/posts` | `POST` | Page `OWNER`/`ADMIN`/`EDITOR` | **Legacy fields ONLY:** `{ content, mediaUrls?, privacy, pageId }` (must omit `postType`/`placeId`/`visibility`/`mediaIds`) | `201 ApiResponse<Post>`; `403` non-manager; `400` blank/profane |
| `/api/places` & `/api/places/{id}` | `GET` | Public / Auth | `?q=&categoryId=&page=0&size=20` | `200 ApiResponse<PageResponse<PlaceResponse>>` / `PlaceResponse` |
| `/api/users/search` | `GET` | Authenticated | `?q=&page=0&size=20` | `200 ApiResponse<PageResponse<UserProfileResponse>>` (used by Admin picker convenience) |
| `/api/auth/me` | `GET` | Authenticated | — | `200 ApiResponse<{ id, email, roles, status }>` (`roles` includes `"ADMIN"` or `"ROLE_ADMIN"`) |

### Backend Nuances Accounted for by Design
1. **`fanpageId` Required in Body (`FanpageVerificationController.java:40-43`):** Spring `@Valid` validates `SubmitVerificationRequest.fanpageId` (`@NotBlank`) before `withFanpageId(id)` executes. Frontend MUST always send `fanpageId: pageId` in the JSON payload.
2. **Place Status Block (`FanpageVerificationService.java:266-270`):** Both `PERMANENTLY_CLOSED` AND `RELOCATED` are rejected with `409 PLACE_CLOSED` during both submission and Admin approval.
3. **`BR-15` Category Matching (`FanpageVerificationService.java:70-73, 282-292`):** Uses logical OR across `place.primaryCategoryId` and `request.businessCategory`:
   - Café/Food (`caf | food | quán | nhà hàng | ẩm thực`) → requires `≥ 1 SPACE` and `≥ 1 MENU`.
   - Fashion (`fashion | thời trang | quần áo`) → requires `≥ 1 SPACE` and `≥ 1 CATALOG`.
   - Other → requires `≥ 1` evidence item (`SPACE | MENU | CATALOG | LICENSE | LEASE | OTHER`).
4. **`409 FANPAGE_PLACE_CONFLICT` Persistence & Envelope (`GlobalExceptionHandler.java:18`, `FanpageVerificationService.java:193`):** Thrown via 1-arg `ConflictException`, so `envelope.code` is undefined and `"FANPAGE_PLACE_CONFLICT"` appears in `ApiError.message`, while `@Transactional(noRollbackFor = ConflictException.class)` saves `status = "CONFLICT"`. On `409`, the Admin Queue MUST detect `"FANPAGE_PLACE_CONFLICT"` from `code` or `message` AND reload `GET /api/fanpage-verifications/{id}` to reflect `status = "CONFLICT"`.
5. **Legacy `POST /api/posts` Dispatch (`PlaceLinkedPostPayload.isTyped`):** `PostController` treats any payload containing `postType`, `placeId`, `placeProposalId`, `visibility`, `review`, or `mediaIds` as a Place-linked typed post and rejects `pageId`. Fanpage post creation uses strictly `{ content, mediaUrls?, privacy, pageId }`.
6. **Manager Role Inference Without `GET /api/pages/{id}/admins`:** `Fanpage` carries `ownerId` (`OWNER` check: `page.ownerId === self.id`), while `/api/pages/me/managed` identifies non-owner Page Managers (`ADMIN`/`EDITOR`). Thus non-owner managers see the Fanpage post composer while receiving clear `OWNER`-only guidance on Verification and Admin tabs; unauthorized mutations surface honest server `403` errors.

---

## 5. Goals, Non-Goals & Anti-Goals

### Goals
- **G-1 (`/pages` Hub):** Search/browse all Fanpages, switch between **Khám phá / Discover**, **Trang của tôi / My Pages**, **Đang theo dõi / Following**, and **Hồ sơ xác minh của tôi / My Verifications**, create new Fanpages (`POST /api/pages`) with `PROPOSAL_CATEGORIES` + profanity feedback and auto-redirect to `/pages/[id]`, plus conditional System Admin shortcut.
- **G-2 (`/pages/[id]` Detail, Follow & Posts):** Display Fanpage identity, Official Verified badge (`verified && officialPlaceId` linking to `/places/[officialPlaceId]`), follower count, Follow/Unfollow toggle (`POST`/`DELETE /api/pages/{id}/follow` synced via `/api/pages/me/followed`), Fanpage post feed (`GET /api/posts/page/{id}`), Manager post composer (`POST /api/posts` with `pageId`), and Followers list.
- **G-3 (Branch Verification — `UC-FAN-01`, `BR-15`):** `OWNER`-only form with live Place picker (`GET /api/places?q=`), `PERMANENTLY_CLOSED`/`RELOCATED` guard, dynamic `BR-15` evidence checklist (`1..10` items, `purpose="PAGE"` image-only `<= 10 MB`), submission (`POST /api/pages/{id}/verifications`), and applicant status tracking (`PENDING`/`APPROVED`/`REJECTED`/`CONFLICT`).
- **G-4 (Role Management & Anti-Escalation — `UC-FAN-06`, `BR-16`, `AT-31`, `F03`):** `OWNER`-only add/update (`ADMIN` | `EDITOR`) and removal (`DELETE /api/pages/{id}/admins/{userId}`), strictly excluding `OWNER` from selectable roles, plus user search/ID input and explicit `403` / `OWNER`-only guidance.
- **G-5 (System Admin Queue — `UC-FAN-02`, `AT-32`):** `/pages/verifications/admin` gated on `useSystemAdminAccess()`, status tabs (`PENDING`/`APPROVED`/`REJECTED`/`CONFLICT`/All), evidence media preview (`GET /api/media/{id}` + `SecureImage`), Approve (`409 FANPAGE_PLACE_CONFLICT` recovery), and Reject with mandatory reason.
- **G-6 (`BR-18` & `BR-28` Info & Amenities Separation):** Dedicated Information & Amenities tab in `/pages/[id]` separating Canonical Place data (`Cần Admin duyệt khi thay đổi`) from Self-Declared Fanpage info (`Tách biệt hoàn toàn với đánh giá cộng đồng`) through a typed `FanpagePlaceInfoAdapter` ready for `SE214-42`.

### Non-Goals
- Modifying Java microservices (`services/**`), API Gateway (`infra/**`), or GitHub workflows (`.github/**`).
- Modifying Sprint 2 / Track A shared components (`post-card.tsx`, `place-detail.tsx`, `composer.tsx`, `social-provider.tsx`, `place-post-contract.ts`).
- Implementing Fanpage `REVIEW` replies (`SE214-42`), Chat Requests (`SE214-44`/`45`), or P1 ownership transfer (`SE214-66`).
- Adding npm packages or modifying `package.json`.

### Anti-Goals
- Never expose `"OWNER"` as an assignable option in Admin role controls (`AT-31` / `F03`).
- Never fetch or display community `PlaceRating` or community `PlaceAttributeSummary` inside the Self-Declared Amenities panel (`BR-28`).
- Never call non-existent `SE214-42` endpoints against live BE (`Decision 1A`).
- Never break existing `node:vm` test harnesses (`app-shell-places.test.mjs`, `proposals-preview.test.mjs`) by adding unguarded hook imports inside `app-shell.tsx`.

---

## 6. Architecture & File Map

### Isolated Modules (New Files)
| File | Responsibility |
|---|---|
| `frontend-web/src/lib/fanpage-contract.ts` | Pure zero-React DTO types, constants, runtime parsers, `BR-15` category rules, `AT-31`/`BR-16` validators, `BR-18`/`BR-28` adapter types, error mapper |
| `frontend-web/src/lib/fanpage-api.ts` | Typed wrappers over `@/lib/api-client` (`api.request`) for all live Fanpage, Verification, Media (`purpose="PAGE"`), Place, User Search, and Page Post APIs + `defaultFanpagePlaceInfoAdapter` |
| `frontend-web/src/components/system-admin-access.ts` | Live-safe `useSystemAdminAccess()` calling `/api/auth/me` whenever authenticated (`ADMIN` or `ROLE_ADMIN`) |
| `frontend-web/src/components/fanpage-admin-nav.tsx` | Self-contained `<FanpageAdminNavItem />` mounted in `AppShell` `#navMenu` so existing `node:vm` `AppShell` tests keep passing untouched |
| `frontend-web/src/app/pages/fanpage.css` | Isolated Bento helper styles for Fanpage status pills and overflow wrapping |
| `frontend-web/src/components/fanpage-create-dialog.tsx` | Accessible Create Fanpage modal dialog (`Dialog`, `Input`, `Textarea`, `Button`) |
| `frontend-web/src/components/fanpage-hub.tsx` | `/pages` hub (Discover, My Pages, Following, My Verifications, Create trigger, Admin link) |
| `frontend-web/src/components/fanpage-info-panel.tsx` | `BR-18` & `BR-28` separated Canonical Place Info + Self-Declared Amenities tab |
| `frontend-web/src/components/fanpage-verification-panel.tsx` | `BR-15` `OWNER` branch Place verification workflow, evidence uploader, and status history |
| `frontend-web/src/components/fanpage-admins-panel.tsx` | `AT-31` `OWNER`-only `ADMIN`/`EDITOR` manager + anti-escalation notices |
| `frontend-web/src/components/fanpage-detail.tsx` | `/pages/[id]` hero, Official Verified badge, Follow toggle, Page post composer & feed, Followers & tabs |
| `frontend-web/src/components/fanpage-verification-admin.tsx` | System `ADMIN` verification review queue + evidence gallery + `409 FANPAGE_PLACE_CONFLICT` handling |
| `frontend-web/src/app/pages/page.tsx` | Route entry for `/pages` |
| `frontend-web/src/app/pages/[id]/page.tsx` | Route entry for `/pages/[id]` using `decodeRoute(id)` |
| `frontend-web/src/app/pages/verifications/admin/page.tsx` | Route entry for `/pages/verifications/admin` |

### Minimal Shared Touchpoints (4 Files Only)
1. `frontend-web/src/lib/i18n.ts` — append `nav.pages`, `nav.fanpageAdmin`, and `fanpage.*` keys at the end of `VI_DICTIONARY` and `EN_DICTIONARY`.
2. `frontend-web/src/components/app-shell.tsx` — add `["pages", "nav.pages", Store]` to `destinations`, mount `<FanpageAdminNavItem />`, and handle `section === "pages"` in `detailRoute`, `backHref`, `active`, and `title`.
3. `frontend-web/tests/backend-fixture.mjs` — append `/api/pages/**`, `/api/fanpage-verifications/**`, and `pageId` manager authorization on `POST /api/posts`.
4. `frontend-web/tests/run_connected.py` — register `'test_connected_fanpage'` in `supported_modules`.

---

## 7. Verification Strategy

1. **Unit & Component Tests (`npm run test:unit`):**
   - `tests/fanpage-contract.test.mjs`: `BR-15` rules (`SPACE+MENU`, `SPACE+CATALOG`, >10 files, `PERMANENTLY_CLOSED`/`RELOCATED`), `AT-31` `OWNER` rejection, `REJECT` reason check, `409 FANPAGE_PLACE_CONFLICT` message parsing, `0`-byte / >10 MB / video file rejection, strict DTO parsers.
   - `tests/fanpage-api.test.mjs`: exact endpoints, `fanpageId` body inclusion on `/api/pages/{id}/verifications`, `purpose="PAGE"` `FormData` upload (`200` handling), legacy-only `POST /api/posts`, `defaultFanpagePlaceInfoAdapter` zero-404 read-only behavior.
   - `tests/fanpage-nav.test.mjs`: `useSystemAdminAccess` (`ADMIN`, `ROLE_ADMIN`, `USER`), `<FanpageAdminNavItem />`, `AppShell` nav/title/backHref for `/pages`, `/pages/[id]`, `/pages/verifications/admin`.
   - `tests/fanpage-hub.test.mjs`, `tests/fanpage-verification-info.test.mjs`, `tests/fanpage-detail.test.mjs`, `tests/fanpage-admin.test.mjs`: component render/role-matrix/`BR-15`/`BR-18`/`BR-28`/`AT-31`/`AT-32`/bilingual VI⇄EN coverage.
   - Existing `i18n.test.mjs`, `danger-tokens.test.mjs`, `app-shell-places.test.mjs`, `proposals-preview.test.mjs` remain 100% green.
2. **Connected Chrome E2E (`tests/test_connected_fanpage.py`):**
   - Full flow in fixture-backed production Next (`npm run build` + `python tests/run_connected.py test_connected_fanpage`): Create Fanpage → Follow/Unfollow → Create Page Post → Upload `SPACE`+`MENU` (`purpose="PAGE"`) & Submit Verification → System `ADMIN` Approve → Verified Badge & `/places/[id]` link + `BR-18`/`BR-28` Info tab → Second Fanpage submits for same Place → System `ADMIN` Approve hits `409 FANPAGE_PLACE_CONFLICT` (`AT-32`) & updates status to `CONFLICT` → `OWNER` adds/removes `ADMIN`/`EDITOR`, non-owner & `OWNER` paths blocked (`AT-31`) → Responsive & theme checks at `1440×900` & `375×812` in light & dark themes, VI & EN.
3. **Standard Quality Gates:** `npm run lint`, `npm run typecheck`, `npm run test:unit`, `npm run build`, `python tests/run_connected.py`, and `.github/scripts/validate_pr.py`.
