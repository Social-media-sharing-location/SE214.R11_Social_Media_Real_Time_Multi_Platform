# VibeSocial Spatial Bento UI/UX Overhaul & Bilingual (VI/EN) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Incrementally overhaul `frontend-web` on a fresh branch off `origin/main` into the **Spatial Bento (`Bản Đồ Sống`)** design system with live **Vietnamese / English (`VI ⇄ EN`)** switching, Light/Dark themes (`Mineral Mist` / `Deep Sonar`), a Floating Top Pill Dock, an interactive right-hand Saigon vector map & Place Inspector, distinct `REVIEW` vs `SHARE` Bento cards, safe `Ctrl+Enter` composing, Side-Sheet comments, full screen unification, green unit + connected Chrome E2E suites, and a validated GitHub PR with automated review resolution.

**Architecture:** Strangler-Fig 4-wave upgrade over `origin/main`'s existing Next.js App Router + `SocialProvider` + API/WebSocket adapters: (1) pure `src/lib/i18n.ts` dictionary + 3-layer `src/app/tokens.css` integrated into `globals.css`/`legacy-layout.css`; (2) `AppShell` Top Pill Dock + `SpatialMapRail` linked via `SpatialFocusContext`; (3) top-docked Bento `Composer` + asymmetric Bento `Feed` & `PostCard` with Side-Sheet comments; (4) screen-by-screen Spatial Bento & bilingual rollout across `Login`, `Places`, `Proposals`, `Messages`, `Friends`, `Notifications`, `Profile`, and `Settings`, followed by connected E2E verification and PR lifecycle automation.

**Tech Stack:** Next.js 16.4.3 App Router (`--webpack`), React 19.3, TypeScript 6.0, Tailwind CSS 4, Radix UI / shadcn primitives, `motion/react` 14.1, `lucide-react`, `node --experimental-strip-types --test`, Python 3.12 + `websockets` Chrome CDP connected suite (`tests/run_connected.py`), GitHub CLI (`gh`).

**Spec:** `docs/superpowers/specs/2026-11-25-spatial-bento-ui-redesign-design.md`

## Global Constraints

- **Isolated Worktree & `validate_pr.py` Branch Rule:** Never modify the existing `feature/8-google-maps-pin` checkout. Fetch `origin/main`, open or reuse a real GitHub Issue `#<ISSUE>` via `gh issue create`, and create a dedicated git worktree (`d:\SocialMediaPlatform\wt-spatial-bento`) on branch `feature/<ISSUE>-spatial-bento-ui` from `origin/main`.
- **Commit & PR Metadata (`validate_pr.py`):** Every non-merge commit subject and the PR title MUST match `(?:feat|fix|refactor|chore|docs|test|perf|build)(?:\([a-z0-9][a-z0-9_-]*\))?!?: \S.*` with **no trailing period**. The PR body MUST contain `Closes #<ISSUE>`.
- **Frontend-Only Boundary:** Do NOT modify `services/**`, `infra/**`, `.github/**`, or `package.json` dependencies. Do NOT use `next/font/google` network fetches that can fail offline builds; declare font stacks (`"Be Vietnam Pro", "Plus Jakarta Sans", "Segoe UI Variable Display", system-ui, -apple-system, sans-serif` and `"JetBrains Mono", "Cascadia Mono", ui-monospace, monospace`) purely in CSS.
- **Exact Spatial Bento Token Values:**
  - Light (`[data-theme="light"]`): `--surface-canvas: #edf2f1`, `--surface-card: #ffffff`, `--surface-subtle: #e1eae8`, `--surface-tray: rgba(15, 23, 42, 0.045)`, `--text-main: #0f172a`, `--text-sub: #52656e`, `--border-subtle: rgba(15, 23, 42, 0.09)`, `--accent: #0d9488`, `--accent-soft: rgba(13, 148, 136, 0.12)`, `--accent-fg: #ffffff`, `--status-open: #059669`, `--score-amber: #d97706`, `--danger: #cc3d53`, `--danger-hover-bg: #cc3d53`, `--danger-hover-text: #ffffff`.
  - Dark (`[data-theme="dark"]`): `--surface-canvas: #090e12`, `--surface-card: #111921`, `--surface-subtle: #19242f`, `--surface-tray: rgba(255, 255, 255, 0.05)`, `--text-main: #ecf4f6`, `--text-sub: #8fa3b3`, `--border-subtle: rgba(236, 244, 246, 0.09)`, `--accent: #2dd4bf`, `--accent-soft: rgba(45, 212, 191, 0.14)`, `--accent-fg: #042f2e`, `--status-open: #34d399`, `--score-amber: #fbbf24`, `--danger: #ff758f`, `--danger-hover-bg: #ff758f`, `--danger-hover-text: #090e12`.
- **`danger-tokens.test.mjs` Invariants:** `src/app/legacy-layout.css` MUST keep the exact `:root,\n[data-theme="light"] {` and `[data-theme="dark"] {` blocks defining `--danger`, `--danger-hover-bg`, `--danger-hover-text` with dark `--danger` achieving `>= 4.5:1` contrast against `#121318` (and `#090e12`). `src/app/globals.css` MUST retain `.relationship-badge[data-tone="blocked"]`, `.relationship-error`, `.danger-btn`, and `.danger-btn:hover` referencing `var(--danger*)` with zero `#cc3d53` literals.
- **Standalone `node:vm` Harness Compatibility:** Existing `.test.mjs` suites run components via `ts.transpileModule` + `node:vm` where unmocked `require(...)` calls return proxy strings/objects and `useSocial()` mocks omit `locale`/`setLocale`. Every component consuming i18n MUST wire `@/lib/i18n` into its corresponding `.test.mjs` `require` map AND guard `typeof resolveLocaleTools === "function"` with deterministic fallback (`"vi"` default, or explicit prop/social override) so no VM harness ever throws `TypeError: ... is not a function`.
- **DOM & Privacy Invariants:** Preserve `#mainContent`, `#navMenu`, `.nav-item`, `[data-share-target="messages"]`, `#shareDock`, `#composerToggle`, `#composerPanel`, `#placeTargetBtn`, `#placeTargetSearch`, `#shareTextInput`, `#sendPostBtn`, `#privacySelectBtn`, `#post${post.id}`, `[data-post-text]`, `[data-testid="post-react"]`, `[data-testid="post-comment-trigger"]`, `[data-testid="comment-dialog"]`, `[data-testid="comment-sort"]`, `.comment-text`, `[data-testid="post-upgrade-visibility"]`, `[data-testid="save-post-edit"]`, `[data-testid="delete-post-confirm"]`, `[data-testid="place-directions-link"]`, `[data-form="place-proposal"]`, `[data-form="settings"]`, and `[data-form="message"]`. Never call `navigator.geolocation` (`window.__geoCalls === 0`) or load Google Places SDK.
- **Performance & Motion Guardrails:** Set `overflow-x: clip` on `html, body`. Apply `backdrop-filter` ONLY to sticky/fixed bars or floating map inspector overlays, never to scrolling containers. Animate exclusively `transform` and `opacity` with `cubic-bezier(0.32, 0.72, 0, 1)`. Zero horizontal overflow across `1440×900`, `1024×768`, `820×1180`, `390×844`, and `320×640` in both themes and both locales.

## Review Focus

1. **`node:vm` proxy fallback crash when importing new modules:** In `app-shell-places.test.mjs`, `composer-share-review.test.mjs`, `post-visibility-upgrade.test.mjs`, and `place-proposal-form.test.mjs`, `require()` returns a dummy string/object for unknown paths; calling an unguarded imported helper throws at render time. Each task touching a VM-tested component must update that `.test.mjs` `require` map AND keep a defensive inline fallback. *(Pinned in Tasks 1, 3, 4, 5 & 6)*
2. **Corrupted or restricted `localStorage` on locale read/write:** Private-browsing `SecurityError` on `localStorage.getItem`/`setItem` or an unexpected stored value like `"fr"`/`""` must fall back cleanly to `"vi"` without crashing hydration or blocking live in-memory `VI ⇄ EN` toggling. *(Pinned in Task 1)*
3. **Plain `Enter` vs IME composition vs `Ctrl+Enter` in `Composer`:** Pressing `Enter` while typing multi-paragraph Vietnamese reviews (or during Vietnamese Telex/VNI IME composition `isComposing || keyCode === 229`) must NEVER auto-submit the post; only `Ctrl+Enter` / `Cmd+Enter` (when not composing) or clicking `#sendPostBtn` submits. *(Pinned in Task 4)*
4. **Long unbroken strings & Vietnamese names at `320px`/`390px`:** Long UUIDs, 80-char place names, and 4-word Vietnamese person names in Top Pill Dock, Bento `PostCard`, `SpatialMapRail` inspector, and `PlaceProposalAdmin` must wrap cleanly (`min-w-0`, `break-words`) with `0px` horizontal document overflow and never split names vertically word-by-word. *(Pinned in Tasks 3, 5 & 7)*
5. **Bilingual state survival across route navigation, Guest `/places/[id]`, and E2E suites:** Switching `VI → EN` on `AppShell` or `/login` must persist across reloads, localize Guest `/places/[id]` (`<h1>` `"Địa điểm"` in `vi` vs `"Place"` in `en`), and allow `test_connected_proposals.py` to execute its full English assertion suite in `"en"` while the other 9 connected suites execute in default `"vi"`. *(Pinned in Tasks 3, 6 & 7)*

---

### Task 1: Workspace Bootstrap, Bilingual Engine (`src/lib/i18n.ts`) & `SocialProvider` Locale State

**Files:**
- Create: `frontend-web/src/lib/i18n.ts`
- Modify: `frontend-web/src/components/social-provider.tsx`
- Modify: `frontend-web/src/lib/types.ts`
- Create Test: `frontend-web/tests/i18n.test.mjs`

**Interfaces:**
- Consumes: `SocialProvider` state/preferences pattern in `frontend-web/src/components/social-provider.tsx`.
- Produces (`frontend-web/src/lib/i18n.ts`):
  - `export type Locale = "vi" | "en"`
  - `export const DEFAULT_LOCALE: Locale = "vi"`
  - `export const LOCALE_STORAGE_KEY = "vibesocial.locale"`
  - `export const DICTIONARY: Record<Locale, Record<string, string>>` (complete namespace covering `nav.*`, `shell.*`, `map.*`, `composer.*`, `feed.*`, `post.*`, `comments.*`, `login.*`, `places.*`, `proposals.*`, `messages.*`, `friends.*`, `notifications.*`, `profile.*`, `settings.*`)
  - `export type CopyKey = keyof (typeof DICTIONARY)["vi"]`
  - `export function normalizeLocale(value: unknown): Locale`
  - `export function loadStoredLocale(storage?: Pick<Storage, "getItem"> | null): Locale`
  - `export function saveStoredLocale(locale: Locale, storage?: Pick<Storage, "setItem"> | null): void`
  - `export function translate(locale: Locale, key: CopyKey, params?: Record<string, string | number>): string`
  - `export function resolveLocaleTools(social?: { locale?: unknown; setLocale?: (next: Locale) => void } | null): { locale: Locale; setLocale: (next: Locale) => void; t: (key: CopyKey, params?: Record<string, string | number>) => string }`
- Produces (`frontend-web/src/components/social-provider.tsx`):
  - Exposes `locale: Locale` and `setLocale: (next: Locale | ((current: Locale) => Locale)) => void` on `useSocial()`, hydrating from `localStorage` (`"vibesocial.locale"`) on client mount and syncing `document.documentElement.lang = locale`.

- [ ] **Step 0: Open tracking GitHub Issue & create isolated worktree off `origin/main`**

Run:
```powershell
git fetch origin main
$issueUrl = gh issue create --repo robinson1712/SE214.R11_Social_Media_Real_Time_Multi_Platform --title "[UI] Spatial Bento UI/UX overhaul and bilingual VI/EN support" --body "Incremental 4-wave UI/UX redesign of frontend-web to Spatial Bento with live VI/EN bilingual toggle, Top Pill Dock, interactive Spatial Map Rail, distinct REVIEW/SHARE Bento cards, safe Ctrl+Enter composer, and Side-Sheet comments."
$issueNum = ($issueUrl -split '/')[-1].Trim()
git worktree add -b "feature/$issueNum-spatial-bento-ui" "d:\SocialMediaPlatform\wt-spatial-bento" origin/main
Copy-Item "d:\SocialMediaPlatform\SE214.R11_Social_Media_Real_Time_Multi_Platform\docs\superpowers\specs\2026-11-25-spatial-bento-ui-redesign-design.md" "d:\SocialMediaPlatform\wt-spatial-bento\docs\superpowers\specs\" -Force
Copy-Item "d:\SocialMediaPlatform\SE214.R11_Social_Media_Real_Time_Multi_Platform\docs\superpowers\plans\2026-11-25-spatial-bento-ui-redesign.md" "d:\SocialMediaPlatform\wt-spatial-bento\docs\superpowers\plans\" -Force
Push-Location "d:\SocialMediaPlatform\wt-spatial-bento\frontend-web"
npm ci --no-audit --no-fund
```
Expected: Worktree `d:\SocialMediaPlatform\wt-spatial-bento` is on `feature/<ISSUE>-spatial-bento-ui` at `origin/main`, dependencies installed cleanly. Execute all subsequent commands inside `d:\SocialMediaPlatform\wt-spatial-bento\frontend-web` (or repo root of that worktree).

- [ ] **Step 1: Write failing unit tests for `i18n.ts` key parity, parameter interpolation, storage errors & VM fallback (Review Focus #1 & #2)**

Create `frontend-web/tests/i18n.test.mjs`:
```javascript
import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  DEFAULT_LOCALE,
  DICTIONARY,
  LOCALE_STORAGE_KEY,
  loadStoredLocale,
  normalizeLocale,
  resolveLocaleTools,
  saveStoredLocale,
  translate,
} from '../src/lib/i18n.ts';

test('DICTIONARY has 100% identical keys in vi and en with non-empty values', () => {
  const viKeys = Object.keys(DICTIONARY.vi).sort();
  const enKeys = Object.keys(DICTIONARY.en).sort();
  assert.deepEqual(viKeys, enKeys);
  assert.ok(viKeys.length >= 80, 'dictionary covers full app surface');
  for (const key of viKeys) {
    assert.ok(DICTIONARY.vi[key].trim().length > 0, `vi.${key} non-empty`);
    assert.ok(DICTIONARY.en[key].trim().length > 0, `en.${key} non-empty`);
  }
});

test('normalizeLocale and storage helpers tolerate invalid values and throwing storage', () => {
  assert.equal(DEFAULT_LOCALE, 'vi');
  assert.equal(normalizeLocale('en'), 'en');
  assert.equal(normalizeLocale('EN'), 'en');
  assert.equal(normalizeLocale('fr'), 'vi');
  assert.equal(normalizeLocale(null), 'vi');

  const brokenStorage = {
    getItem() { throw new Error('SecurityError'); },
    setItem() { throw new Error('QuotaExceededError'); },
  };
  assert.equal(loadStoredLocale(brokenStorage), 'vi');
  assert.doesNotThrow(() => saveStoredLocale('en', brokenStorage));

  const mem = new Map();
  const okStorage = { getItem: k => mem.get(k) ?? null, setItem: (k, v) => mem.set(k, v) };
  saveStoredLocale('en', okStorage);
  assert.equal(mem.get(LOCALE_STORAGE_KEY), 'en');
  assert.equal(loadStoredLocale(okStorage), 'en');
});

test('translate interpolates {count}/{name} and resolveLocaleTools works when social mock omits locale', () => {
  assert.match(translate('vi', 'comments.count', { count: 6 }), /6/);
  assert.match(translate('en', 'comments.count', { count: 6 }), /6/);
  const tools = resolveLocaleTools({});
  assert.equal(tools.locale, 'vi');
  assert.equal(tools.t('nav.feed'), DICTIONARY.vi['nav.feed']);
  assert.doesNotThrow(() => tools.setLocale('en'));
});
```

- [ ] **Step 2: Run `i18n.test.mjs` to verify it fails**

Run: `node --experimental-strip-types --test tests/i18n.test.mjs`
Expected: FAIL (`ERR_MODULE_NOT_FOUND` for `../src/lib/i18n.ts`).

- [ ] **Step 3: Implement `frontend-web/src/lib/i18n.ts` and wire `locale` / `setLocale` into `SocialProvider` & `layout.tsx`**

Create `frontend-web/src/lib/i18n.ts` with complete `vi` and `en` dictionaries covering every screen's chrome, menus, composer controls, Place Radar labels, empty/error states, and proposal/settings forms (keeping exact Proposal English strings in `DICTIONARY.en` such as `"Proposal image"`, `"Selected place"`, `"Proposal location map"`, `"Select a valid JPEG, PNG, GIF, or WebP image up to 10 MB."`, and `"System ADMIN"` so `en` mode satisfies every existing English proposal contract). Wire `locale` + `setLocale` into `frontend-web/src/components/social-provider.tsx` and set default `<html lang="vi" suppressHydrationWarning>` in `frontend-web/src/app/layout.tsx`.

- [ ] **Step 4: Run unit tests and typecheck**

Run: `npm run test:unit && npm run typecheck`
Expected: PASS (all existing unit tests plus `i18n.test.mjs` pass).

- [ ] **Step 5: Commit Task 1**

```powershell
git add docs/superpowers/specs/2026-11-25-spatial-bento-ui-redesign-design.md docs/superpowers/plans/2026-11-25-spatial-bento-ui-redesign.md frontend-web/src/lib/i18n.ts frontend-web/src/lib/types.ts frontend-web/src/components/social-provider.tsx frontend-web/src/app/layout.tsx frontend-web/tests/i18n.test.mjs
git commit -m "feat(ui): add bilingual vi/en i18n engine and provider locale persistence"
```

---

### Task 2: `Spatial Bento` 3-Layer Design Tokens (`tokens.css`, `globals.css`, `legacy-layout.css`)

**Files:**
- Create: `frontend-web/src/app/tokens.css`
- Modify: `frontend-web/src/app/legacy-layout.css`
- Modify: `frontend-web/src/app/globals.css`
- Create Test: `frontend-web/tests/spatial-tokens.test.mjs`
- Verify Existing Test: `frontend-web/tests/danger-tokens.test.mjs`

**Interfaces:**
- Consumes: Exact hex/rgba values and `danger-tokens.test.mjs` constraints in Global Constraints.
- Produces (`frontend-web/src/app/tokens.css` & `globals.css`):
  - Semantic CSS variables `--surface-canvas`, `--surface-card`, `--surface-subtle`, `--surface-tray`, `--text-main`, `--text-sub`, `--border-subtle`, `--accent`, `--accent-soft`, `--accent-fg`, `--status-open`, `--status-open-soft`, `--score-amber`, `--score-amber-soft`, `--radius-bento-outer` (`28px`), `--radius-bento-inner` (`22px`), `--ease-spring` (`cubic-bezier(0.32, 0.72, 0, 1)`).
  - Reusable utility classes: `.bento-shell`, `.bento-core`, `.pill-dock`, `.tabular-nums`, `.spatial-workbench`, `.comment-side-sheet`.

- [ ] **Step 1: Write failing token & anti-pattern tests (`spatial-tokens.test.mjs`)**

Create `frontend-web/tests/spatial-tokens.test.mjs` asserting:
1. `tokens.css` defines `--surface-canvas: #edf2f1` and `--accent: #0d9488` under `[data-theme="light"]`, and `--surface-canvas: #090e12` and `--accent: #2dd4bf` under `[data-theme="dark"]`.
2. Legacy arbitrary pastel card fills `#ddecff` and `#fff5e3` are completely removed from `legacy-layout.css` and `globals.css`.
3. `html, body` sets `overflow-x: clip`, font family omits bare `Segoe UI, Arial` default in favor of `"Be Vietnam Pro"`, and no rule uses `transition: all`.

- [ ] **Step 2: Run `spatial-tokens.test.mjs` to verify it fails**

Run: `node --experimental-strip-types --test tests/spatial-tokens.test.mjs`
Expected: FAIL (`tokens.css` missing and `#ddecff` still present).

- [ ] **Step 3: Implement `tokens.css` and update `legacy-layout.css` & `globals.css`**

Import `./tokens.css` at the top of `globals.css` right after `@import "tw-animate-css";`. Map `--bg-window`, `--bg-sidebar`, `--bg-feed`, `--card-blue`, `--card-yellow`, and `@theme inline` tokens (`--color-background`, `--color-card`, `--color-primary`, `--color-ring`, `--font-sans`, `--font-mono`) to the new Spatial Bento semantic variables while preserving the exact `:root,\n[data-theme="light"]` and `[data-theme="dark"]` blocks in `legacy-layout.css` with `--danger: #cc3d53` (light) and `--danger: #ff758f` (dark, contrast `> 6.8:1` on both `#121318` and `#090e12`). Replace `transition: all` in `legacy-layout.css` with explicit `transform`/`opacity`/`background-color`/`color` transitions using `var(--ease-spring)`.

- [ ] **Step 4: Run token tests, full unit suite, and lint**

Run: `node --experimental-strip-types --test tests/spatial-tokens.test.mjs tests/danger-tokens.test.mjs && npm run test:unit && npm run lint`
Expected: PASS.

- [ ] **Step 5: Commit Task 2**

```powershell
git add frontend-web/src/app/tokens.css frontend-web/src/app/legacy-layout.css frontend-web/src/app/globals.css frontend-web/tests/spatial-tokens.test.mjs
git commit -m "feat(ui): introduce spatial bento 3-layer tokens and mineral/sonar themes"
```

---

### Task 3: Floating Dynamic Pill Dock (`AppShell`) & Interactive Saigon `SpatialMapRail`

**Files:**
- Create: `frontend-web/src/components/spatial-map-rail.tsx`
- Modify: `frontend-web/src/components/app-shell.tsx`
- Modify Test: `frontend-web/tests/app-shell-places.test.mjs`
- Create Test: `frontend-web/tests/spatial-map-rail.test.mjs`

**Interfaces:**
- Consumes: `resolveLocaleTools`, `Locale` from `src/lib/i18n.ts`; `buildGoogleMapsDirectionsUrl`, `formatCoordinate` from `src/lib/place-contract.ts`; `useSocial()` from `src/components/social-provider.tsx`.
- Produces (`frontend-web/src/components/spatial-map-rail.tsx`):
  - `export interface SpatialSpot { id: string; name: string; categoryId: string; address: string; latitude: number | null; longitude: number | null; score: number | null; reviewCount: number; statusLabel?: string }`
  - `export function deriveSpatialSpots(posts: readonly Post[], locale: Locale): SpatialSpot[]` (extracts unique place-linked spots from `feedPosts` supplemented by deterministic Saigon landmarks when feed has `< 3` places, with zero `navigator.geolocation` usage)
  - `export function SpatialMapRail({ activePlaceId, onSelectPlace }: { activePlaceId: string | null; onSelectPlace: (placeId: string) => void }): JSX.Element` (renders interactive SVG Saigon river/district/grid stage, zoom `+ / - / reset` buttons, sonar-pulsing pins, Floating Glass Place Inspector with `[data-testid="spatial-directions-link"]` + `/places/{id}` link + `"Viết đánh giá tại đây"` action that opens Composer pre-focused, plus compact 1-line Friend Suggestions strip below with single-line truncated names)
- Produces (`frontend-web/src/components/app-shell.tsx`):
  - `export const SpatialFocusContext` + `export function useSpatialFocus(): { activePlaceId: string | null; setActivePlaceId: (id: string | null) => void }`
  - Sticky **Floating Dynamic Pill Dock** header containing: Brand badge (`VibeSocial · Bản Đồ Sống / Live Map`), `<nav id="navMenu">` with `.nav-item` pills (`Feed`, `Messages`, `Friends`, `Notifications`, conditional `Proposals` & `Admin`, `Settings`, retaining `data-share-target="messages"`), `+ Trải nghiệm mới` trigger button, segmented `[data-testid="locale-toggle"]` (`[data-testid="locale-vi"]` / `[data-testid="locale-en"]`), theme toggle, crisp avatar monogram/photo chip (no square `splash_logo.png` overlap!), and sign-out button.
  - Responsive 58% / 42% Spatial Workbench grid on `/` (Feed + `SpatialMapRail`), expanding main content cleanly on full-width routes (`/messages`, `/proposals/admin`, `/places/[id]`) while keeping mobile navigation accessible at `320px`/`390px`.
  - Guest `/places/[id]` chrome retains `isPublicPlacePath`, `<main className="... break-words [overflow-wrap:anywhere]">`, localized `<h1>` (`"Địa điểm"` in `vi`, `"Place"` in `en`), `/login` link, `VI | EN` switch, and theme toggle.

- [ ] **Step 1: Write failing unit tests in `spatial-map-rail.test.mjs` and extend `app-shell-places.test.mjs` (Review Focus #1, #4 & #5)**

Add tests verifying:
1. `deriveSpatialSpots` extracts place-linked posts, formats coordinates cleanly, never touches `navigator.geolocation`, and returns localized fallback Saigon spots when feed is empty.
2. `AppShell` renders `#navMenu`, `[data-share-target="messages"]`, `[data-testid="locale-toggle"]`, never splits multi-word Vietnamese names into vertical `<span>` stacks, keeps Guest `/places/place-1` `<h1>` equal to `'Địa điểm'` in `'vi'` and `'Place'` when `social.locale = 'en'`, and runs inside `app-shell-places.test.mjs` VM harness with `@/lib/i18n` wired in `require`.

- [ ] **Step 2: Run `spatial-map-rail.test.mjs` and `app-shell-places.test.mjs` to verify failure**

Run: `node --experimental-strip-types --test tests/spatial-map-rail.test.mjs tests/app-shell-places.test.mjs`
Expected: FAIL (`spatial-map-rail.ts` missing and `locale-toggle` absent).

- [ ] **Step 3: Implement `spatial-map-rail.tsx` and overhaul `app-shell.tsx`**

Build `spatial-map-rail.tsx` (stylized Saigon vector map with District 1 / District 5 / Thảo Điền labels, Saigon River curve, zoom state `1..1.6`, interactive pin buttons, bottom glass inspector card, and compact 1-line `Suggestions` card). Refactor `app-shell.tsx` to render the Floating Dynamic Pill Dock + `SpatialFocusContext.Provider` + `SpatialMapRail` on desktop `/` while keeping mobile bottom/compact pill navigation overflow-free at `320px`.

- [ ] **Step 4: Run unit tests, typecheck, and lint**

Run: `npm run test:unit && npm run typecheck && npm run lint`
Expected: PASS.

- [ ] **Step 5: Commit Task 3**

```powershell
git add frontend-web/src/components/spatial-map-rail.tsx frontend-web/src/components/app-shell.tsx frontend-web/tests/spatial-map-rail.test.mjs frontend-web/tests/app-shell-places.test.mjs
git commit -m "feat(ui): replace legacy rails with floating pill dock and spatial map stage"
```

---

### Task 4: Top-Docked Bento Studio `Composer` & Safe `Ctrl+Enter` Publishing

**Files:**
- Modify: `frontend-web/src/components/composer.tsx`
- Modify: `frontend-web/src/components/place-target-picker.tsx`
- Modify: `frontend-web/src/components/deep-review-section.tsx`
- Modify: `frontend-web/src/components/app-shell.tsx` (mount `<Composer visible={composerVisible} />` at the top of `#mainContent` stream instead of fixed bottom overlay)
- Modify Tests: `frontend-web/tests/composer-share-review.test.mjs`, `frontend-web/tests/place-target-picker.test.mjs`, `frontend-web/tests/deep-review-section.test.mjs`

**Interfaces:**
- Consumes: `resolveLocaleTools` from `src/lib/i18n.ts`; existing typed post contracts in `src/lib/place-post-contract.ts`.
- Produces:
  - `#shareDock` rendered as a Double-Bezel Bento Studio card at the top of Feed / self Profile (never covering post footers on scroll), retaining `#composerToggle`, `#composerPanel`, `#placeTargetBtn`, `#placeTargetSearch`, `#shareTextInput`, `#sendPostBtn`, `#privacySelectBtn`, and `[aria-label^="Đổi địa điểm"]` (in `vi`) / `[aria-label^="Change place"]` (in `en`).
  - Keyboard contract on `#shareTextInput`: plain `Enter` does NOT call `preventDefault()` or `publish()` (allows multi-line paragraphs); `(event.ctrlKey || event.metaKey) && event.key === "Enter"` (when `!event.nativeEvent.isComposing && event.nativeEvent.keyCode !== 229`) calls `event.preventDefault()` and `publish()`.

- [ ] **Step 1: Add failing tests in `composer-share-review.test.mjs` for plain `Enter` vs `Ctrl+Enter` & IME guard + `VI/EN` labels (Review Focus #1 & #3)**

Update `composer-share-review.test.mjs` (and wire `@/lib/i18n` into `composerHarness`, `place-target-picker.test.mjs`, and `deep-review-section.test.mjs` `require` maps):
1. Firing `onKeyDown({ key: 'Enter', ctrlKey: false, metaKey: false, shiftKey: false, nativeEvent: { isComposing: false, keyCode: 13 }, preventDefault() {} })` on `#shareTextInput` triggers **0** `createTypedPost` calls.
2. Firing `onKeyDown` with `ctrlKey: true, key: 'Enter'` while `isComposing: true` triggers **0** calls.
3. Firing `onKeyDown` with `ctrlKey: true, key: 'Enter', isComposing: false` submits the valid draft (**1** `createTypedPost` call).

- [ ] **Step 2: Run composer unit suites to verify failure**

Run: `node --experimental-strip-types --test tests/composer-share-review.test.mjs tests/place-target-picker.test.mjs tests/deep-review-section.test.mjs`
Expected: FAIL (plain `Enter` currently calls `publish()`).

- [ ] **Step 3: Implement Bento Studio `Composer`, `Ctrl+Enter` shortcut, top-of-stream placement, and `VI/EN` copy**

Move `<Composer visible={composerVisible} />` above route children on `/` in `app-shell.tsx` (and above `#profilePosts` or top of self profile stream), restyle `#shareDock` into a sleek Double-Bezel Bento card with pill mode switch (`SHARE` vs `REVIEW`), interactive star pills, localized `PlaceTargetPicker` & `DeepReviewSection`, and explicit `"Ctrl + Enter để đăng"` / `"Ctrl + Enter to post"` hint.

- [ ] **Step 4: Run unit tests, typecheck, and lint**

Run: `npm run test:unit && npm run typecheck && npm run lint`
Expected: PASS.

- [ ] **Step 5: Commit Task 4**

```powershell
git add frontend-web/src/components/composer.tsx frontend-web/src/components/place-target-picker.tsx frontend-web/src/components/deep-review-section.tsx frontend-web/src/components/app-shell.tsx frontend-web/tests/composer-share-review.test.mjs frontend-web/tests/place-target-picker.test.mjs frontend-web/tests/deep-review-section.test.mjs
git commit -m "feat(composer): dock bento studio inline with safe ctrl+enter submit and i18n"
```

---

### Task 5: Asymmetric Bento `Feed`, Distinct `REVIEW`/`SHARE` `PostCard` & Side-Sheet Comments

**Files:**
- Modify: `frontend-web/src/components/feed.tsx`
- Modify: `frontend-web/src/components/post-card.tsx`
- Modify: `frontend-web/src/components/post-detail.tsx`
- Modify Test: `frontend-web/tests/post-visibility-upgrade.test.mjs`
- Create Test: `frontend-web/tests/bento-post-card.test.mjs`

**Interfaces:**
- Consumes: `useSpatialFocus()` from `src/components/app-shell.tsx`; `resolveLocaleTools` from `src/lib/i18n.ts`; `Post` model in `src/lib/types.ts` (`postType`, `placeId`, `placeName`, `authorScore`, `attributes`, `media`, `audience`, `publishStatus`).
- Produces:
  - `Feed`: Filter & Category pill bar (`recents`, `friends`, `popular` + category filter pills `all`, `cafe`, `restaurant-food`, `fashion-store`) + 12-column Bento grid (`#dynamicPostsFeed` with `grid-cols-1 xl:grid-cols-12 gap-4`, `minmax(0, 1fr)` safety, `xl:col-span-7` for `REVIEW` or multi-media cards, `xl:col-span-5` for compact `SHARE` cards, or full-width when filtered/single). Hovering/focusing a card with `post.placeId` calls `setActivePlaceId(post.placeId)`.
  - `PostCard`:
    - **When `post.postType === "REVIEW"`:** Double-Bezel Bento card with `ĐÁNH GIÁ / REVIEW` badge, circular SVG score ring gauge (`authorScore` `/5` in `tabular-nums`), Place link (`/places/{placeId}`), `object-cover` aspect-ratio photo gallery (replacing `200×160` `scale-down` strip), and 2×2 Deep Review attribute chips when present.
    - **When `post.postType !== "REVIEW"` (`SHARE` / general):** Clean visual Bento card with `CHIA SẺ / SHARE` pill, full-bleed `object-cover` media frame with floating Place/location overlay chip, zero star clutter.
    - **Contextual Side-Sheet Comments:** `[data-testid="comment-dialog"]` styled via `.comment-side-sheet` (docked right on desktop `>= 768px`, bottom sheet on mobile `< 768px`, light translucent overlay so the post & photos remain visible beside the discussion!), rendering commenter avatar monograms/images, author badge, `[data-testid="comment-sort"]`, `.comment-text`, and reply/edit/delete actions.
    - **Menu actions:** Carry `data-menu-action="copy" | "save" | "upgrade" | "report" | "edit" | "delete"` alongside localized `VI / EN` labels (`Lưu bài viết` / `Save Post`, `Báo cáo` / `Report`, `Chỉnh sửa bài viết` / `Edit Post`, `Xóa bài viết` / `Delete Post`, `Chuyển sang Công khai` / `Make Public`).

- [ ] **Step 1: Write failing unit tests in `bento-post-card.test.mjs` and update `post-visibility-upgrade.test.mjs` (Review Focus #1 & #4)**

Create `frontend-web/tests/bento-post-card.test.mjs` verifying:
1. `REVIEW` post renders the SVG score ring (`data-testid="review-score-ring"`) with `authorScore` and never renders pastel `post-theme-blue`/`post-theme-yellow` backgrounds.
2. `SHARE` post omits `review-score-ring` and renders the `SHARE` Bento variant.
3. Menu items expose stable `data-menu-action` attributes and switch labels cleanly between `vi` (`"Lưu bài viết"`, `"Xóa bài viết"`) and `en` (`"Save Post"`, `"Delete Post"`).
4. Comment dialog carries `comment-side-sheet` class while keeping `data-testid="comment-dialog"` and `data-testid="comment-sort"`.

- [ ] **Step 2: Run `bento-post-card.test.mjs` and `post-visibility-upgrade.test.mjs` to verify failure**

Run: `node --experimental-strip-types --test tests/bento-post-card.test.mjs tests/post-visibility-upgrade.test.mjs`
Expected: FAIL.

- [ ] **Step 3: Implement Bento `Feed`, `PostCard` (`REVIEW` vs `SHARE`), Side-Sheet Comments, and `PostDetail`**

Update `feed.tsx`, `post-card.tsx`, and `post-detail.tsx` (plus `.comment-side-sheet` and `.bento-media-grid` styles in `globals.css`). Ensure `object-cover` galleries handle 1, 2, and 3+ photos cleanly with `min-w-0` and `break-words` on all text blocks.

- [ ] **Step 4: Run unit tests, typecheck, and lint**

Run: `npm run test:unit && npm run typecheck && npm run lint`
Expected: PASS.

- [ ] **Step 5: Commit Task 5**

```powershell
git add frontend-web/src/components/feed.tsx frontend-web/src/components/post-card.tsx frontend-web/src/components/post-detail.tsx frontend-web/src/app/globals.css frontend-web/tests/bento-post-card.test.mjs frontend-web/tests/post-visibility-upgrade.test.mjs
git commit -m "feat(feed): build asymmetric bento feed, review gauge cards, and side-sheet comments"
```

---

### Task 6: Whole-App Spatial Bento & Bilingual Unification (`Login`, `Places`, `Proposals`, `Messages`, `Friends`, `Notifications`, `Profile`, `Settings`)

**Files:**
- Modify: `frontend-web/src/components/login-screen.tsx`
- Modify: `frontend-web/src/app/login/login.css`
- Modify: `frontend-web/src/components/password-reset-dialog.tsx`
- Modify: `frontend-web/src/components/place-detail.tsx`
- Modify: `frontend-web/src/components/place-map.tsx`
- Modify: `frontend-web/src/components/place-proposal-form.tsx`
- Modify: `frontend-web/src/components/place-proposal-admin.tsx`
- Modify: `frontend-web/src/components/proposal-location-picker.tsx`
- Modify: `frontend-web/src/components/relationship-actions.tsx`
- Modify: `frontend-web/src/components/screens.tsx`
- Modify Tests: `frontend-web/tests/place-detail.test.mjs`, `frontend-web/tests/place-proposal-form.test.mjs`, `frontend-web/tests/place-proposal-admin.test.mjs`, `frontend-web/tests/profile-access-ui.test.mjs`, `frontend-web/tests/profile-settings.test.mjs`, `frontend-web/tests/friends-profile-privacy.test.mjs`, `frontend-web/tests/block-cross-module-ux.test.mjs`, `frontend-web/tests/relationship-actions.test.mjs`

**Interfaces:**
- Consumes: `resolveLocaleTools` from `src/lib/i18n.ts`; Spatial Bento classes (`.bento-shell`, `.bento-core`) & CSS variables from `src/app/tokens.css`.
- Produces:
  - `/login` (`LoginScreen` + `PasswordResetDialog`): Harmonized `Mineral Mist / Deep Sonar` split-stage palette (keeping interactive eye-tracking characters!), live `VI | EN` + `Light | Dark` toggles in top-right bar, preserving `#login-email`, `#login-password`, `.login-form`, `.login-submit`, and `[aria-label="Hiện mật khẩu"]` (in `vi`) / `"Show password"` (in `en`).
  - `/places/[id]` (`PlaceDetail` + `PlaceMap`): Double-Bezel Bento Place Hero + SVG Rating summary card + Map & Directions Bento card + Bento review list, localized in `VI ⇄ EN` while preserving `[data-testid="place-directions-link"]`, `[aria-label="Bản đồ địa điểm"]` (in `vi`), `'Người dùng ẩn danh'` (in `vi`), `'Không tìm thấy địa điểm'` (in `vi`), and `'chưa có tọa độ'` (in `vi`).
  - `/proposals` & `/proposals/admin` (`PlaceProposalForm`, `PlaceProposalAdmin`, `ProposalLocationPicker`): Double-Bezel Bento form & 2-column Admin queue/inspector with `VI ⇄ EN` support — preserving **100% exact English strings/labels when `locale === "en"`** (`aria-label="Proposal image"`, `alt="Selected place"`, `aria-label="Proposal location map"`, `"Select a valid..."`, `"System ADMIN"`, `[data-field="..."]`, `[data-action="approve-proposal"]`) AND full Vietnamese translations when `locale === "vi"`.
  - `screens.tsx` (`MessagesScreen`, `FriendsScreen`, `NotificationsScreen`, `ProfileScreen`, `SettingsScreen`): Upgraded into Spatial Bento cards/grids with full `VI ⇄ EN` copy, adding a `Language / Ngôn ngữ` (`Tiếng Việt` / `English`) selector inside `SettingsScreen` alongside `Theme`, while preserving `[data-form="settings"]`, `[data-form="message"]`, `.message-bubble`, `.profile-heading h2`, `.profile-heading a[href="/messages/..."]`, and all `data-action` / `data-testid` hooks.

- [ ] **Step 1: Update VM unit harnesses to wire `@/lib/i18n` and add bilingual assertions across `place-detail`, `place-proposal-*`, and `profile-settings` tests (Review Focus #1 & #5)**

Wire `name.includes('lib/i18n') ? i18n` into the `require` handlers of the 8 `.test.mjs` files listed above. Set `social.locale = 'en'` in `place-proposal-form.test.mjs` and `place-proposal-admin.test.mjs` default harness options (plus add a dedicated `'vi'` test case in each!) so all existing English unit assertions remain intact while also proving Vietnamese localization. Add a test in `profile-settings.test.mjs` verifying `SettingsScreen` renders and updates `locale` (`vi` / `en`).

- [ ] **Step 2: Run `npm run test:unit` to verify the new assertions fail before component updates**

Run: `npm run test:unit`
Expected: FAIL on the new bilingual assertions in `place-proposal-form.test.mjs` / `profile-settings.test.mjs`.

- [ ] **Step 3: Implement Spatial Bento styling and `VI ⇄ EN` copy across `LoginScreen`, `PlaceDetail`, `Proposals`, `RelationshipActions`, and `screens.tsx`**

Apply `.bento-shell` / `.bento-core` framing, responsive Bento grids, dark-mode contrast fixes on `/login` (`login.css` reading Spatial Bento dark tokens when `[data-theme="dark"]`!), and `t(...)` dictionary lookups across all remaining screens.

- [ ] **Step 4: Run full unit suite, typecheck, lint, and production build**

Run: `npm run lint && npm run test:unit && npm run typecheck && npm run build`
Expected: PASS (0 lint errors, 0 TS errors, all unit tests pass, Next.js webpack production build succeeds).

- [ ] **Step 5: Commit Task 6**

```powershell
git add frontend-web/src/components/ frontend-web/src/app/login/login.css frontend-web/tests/
git commit -m "feat(ui): unify login, places, proposals, chat, friends, profile, and settings in spatial bento"
```

---

### Task 7: Connected Chrome E2E Suite Alignment (`10/10` Groups) & Responsive/Theme/Locale Matrix Audit

**Files:**
- Modify: `frontend-web/tests/test_connected_posts.py`
- Modify: `frontend-web/tests/test_connected_proposals.py`
- Modify: `frontend-web/tests/test_connected_screens.py`

**Interfaces:**
- Consumes: All UI components from Tasks 1–6; `tests/run_connected.py` + `tests/backend-fixture.mjs`.
- Produces:
  - `10/10` passing connected E2E groups in `tests/connected_results.json` exercising both default `"vi"` and live-toggled `"en"` locales, plus `0px` overflow assertions across desktop (`1440×900`) and mobile (`390×844`, `320×640`) in `light` and `dark` themes.

- [ ] **Step 1: Align `test_connected_posts.py` and `test_connected_proposals.py`, and add bilingual + responsive matrix checks to `test_connected_screens.py` (Review Focus #3, #4 & #5)**

1. In `frontend-web/tests/test_connected_posts.py`: update `menu(browser, post_id, action_or_label)` to match either `[data-menu-action]` or localized `"vi"` menu text (`"Lưu bài viết"`, `"Báo cáo"`, `"Chỉnh sửa bài viết"`, `"Xóa bài viết"`), update edit textarea selector to `[data-testid="edit-post-textarea"], [aria-label="Chỉnh sửa nội dung bài viết"], [aria-label="Edit post text"]`, and add an assertion that pressing plain `Enter` in `#shareTextInput` inserts `\n` without posting whereas `#sendPostBtn` / `Ctrl+Enter` posts.
2. In `frontend-web/tests/test_connected_proposals.py`: right after login (and in secondary browser contexts before navigating to `/proposals`), click `[data-testid="locale-en"]` so the full 265-line proposal & admin flow runs end-to-end in live `"en"` mode!
3. In `frontend-web/tests/test_connected_screens.py`: add assertions toggling `[data-testid="locale-en"]` → verifying English nav/headings + reload persistence → toggling `[data-testid="locale-vi"]` back to Vietnamese, plus checking `document.documentElement.scrollWidth <= window.innerWidth` at `1440×900`, `390×844`, and `320×640` in both `light` and `dark` modes.

- [ ] **Step 2: Build production Next.js artifact with CI fixture env vars**

Run:
```powershell
$env:GATEWAY_UPSTREAM = "http://127.0.0.1:3399"
$env:NEXT_PUBLIC_WS_BASE_URL = "http://127.0.0.1:3399"
$env:NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW = "1"
npm run build
```
Expected: Production build exits `0`.

- [ ] **Step 3: Run Chrome startup check and all 10 connected E2E groups**

Run:
```powershell
node --test ../infra/no-docker/nextjs/run.test.mjs
python -m unittest discover -s tests -p "test_chrome_startup.py" -v
python tests/run_connected.py
```
Expected: `10/10 groups passed: .../tests/connected_results.json` with exit code `0`. If any group fails, inspect `tests/connected_FAIL_<module>.png`, fix root cause, rebuild, and re-run until `10/10` pass. Do not commit generated PNG/log artifacts that are gitignored or untracked test dumps.

- [ ] **Step 4: Commit Task 7**

```powershell
git status --short
git add frontend-web/tests/test_connected_posts.py frontend-web/tests/test_connected_proposals.py frontend-web/tests/test_connected_screens.py
git commit -m "test(e2e): verify spatial bento responsive matrix and bilingual vi/en flows"
```

---

### Task 8: PR Validation, Push, Pull Request Creation & Automated CI / Review-Fix Loop

**Files:**
- Verify: `.github/scripts/validate_pr.py`, `.github/scripts/test_validate_pr.py`

**Interfaces:**
- Consumes: Clean branch `feature/<ISSUE>-spatial-bento-ui` passing all local checks from Tasks 1–7.
- Produces: Open GitHub PR against `main` with all GitHub Actions checks green and any automated/human review comments addressed.

- [ ] **Step 1: Verify `validate_pr.py` rules locally against all branch commits and planned PR title/body**

Run:
```powershell
Push-Location "d:\SocialMediaPlatform\wt-spatial-bento"
python .github/scripts/test_validate_pr.py -v
python -c "
import subprocess, sys
sys.path.insert(0, '.github/scripts')
import validate_pr
branch = subprocess.check_output(['git', 'rev-parse', '--abbrev-ref', 'HEAD'], text=True).strip()
issue = branch.split('/')[1].split('-')[0]
title = 'feat(ui): overhaul frontend to spatial bento design system with vi/en i18n'
body = f'Closes #{issue}\n\nIncremental 4-wave Spatial Bento UI/UX overhaul with VI/EN bilingual support.'
validate_pr.validate_metadata(branch, title, body)
for s in subprocess.check_output(['git', 'log', '--no-merges', '--format=%s', 'origin/main..HEAD'], text=True).splitlines():
    validate_pr.validate_message(s)
print('LOCAL PR VALIDATION PASSED:', branch)
"
```
Expected: `LOCAL PR VALIDATION PASSED: feature/<ISSUE>-spatial-bento-ui`.

- [ ] **Step 2: Push branch and create Pull Request via `gh pr create`**

Run:
```powershell
$branch = (git rev-parse --abbrev-ref HEAD).Trim()
$issue = ($branch -split '/')[1].Split('-')[0]
$prBody = @"
Closes #$issue

## Summary
- Wave 1: Spatial Bento 3-layer CSS token system (Mineral Mist / Deep Sonar) + pure VI/EN bilingual engine (vibesocial.locale)
- Wave 2: Floating Top Pill Dock (AppShell) + interactive Saigon SpatialMapRail with zero geolocation calls
- Wave 3: Inline top Bento Studio Composer (safe Ctrl+Enter submit) + asymmetric Bento Feed, distinct REVIEW gauge vs SHARE cards, and Side-Sheet comments
- Wave 4: Full Spatial Bento & VI/EN unification across Login, Place Detail, Proposals, Messages, Friends, Notifications, Profile, and Settings

## Verification
- npm run lint, npm run test:unit, npm run typecheck, npm run build
- python tests/run_connected.py (10/10 connected browser suites passing across VI & EN, Light & Dark, 1440px-320px)
"@
git push -u origin HEAD
$prBody | gh pr create --base main --title "feat(ui): overhaul frontend to spatial bento design system with vi/en i18n" --body-file -
```
Expected: Prints PR URL `https://github.com/robinson1712/SE214.R11_Social_Media_Real_Time_Multi_Platform/pull/<PR_NUM>`.

- [ ] **Step 3: Watch GitHub Actions CI checks to completion & inspect PR review comments**

Run:
```powershell
gh pr checks --watch
$prNum = gh pr view --json number -q .number
gh api "repos/robinson1712/SE214.R11_Social_Media_Real_Time_Multi_Platform/pulls/$prNum/reviews"
gh api "repos/robinson1712/SE214.R11_Social_Media_Real_Time_Multi_Platform/pulls/$prNum/comments"
gh api "repos/robinson1712/SE214.R11_Social_Media_Real_Time_Multi_Platform/issues/$prNum/comments"
```
Expected: All required CI jobs (`Validate PR workflow`, `Test and build native Next.js UI`, etc.) succeed (`pass`).

- [ ] **Step 4: Execute Review/CI Fix Loop (if any check fails or any review feedback exists)**

If any CI job fails (`gh run view <run-id> --log-failed`) OR any bot/reviewer leaves actionable feedback on the PR:
1. Reproduce locally with a regression test first.
2. Implement the minimal root-cause fix respecting Global Constraints.
3. Re-run `npm run lint && npm run test:unit && npm run typecheck && npm run build && python tests/run_connected.py`.
4. Commit with a valid Conventional Commit message (no trailing period), `git push`, and re-run Step 3 until all checks are green and zero unresolved review issues remain.
