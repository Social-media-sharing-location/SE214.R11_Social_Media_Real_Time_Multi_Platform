# VibeSocial Spatial Bento UI/UX Overhaul & Bilingual (VI/EN) Design Spec

**Date:** 2026-11-25  
**Base Branch:** `origin/main`  
**Target Branch Pattern (`validate_pr.py`):** `feature/<github-issue>-spatial-bento-ui`  
**Approved Interactive Reference:** `C:\Users\habayakka\.gemini\antigravity\brain\ae6da691-79fa-4c81-bead-211e19996df8\draft_2_spatial_bento.html`

---

## 1. Intent & Why

VibeSocial's backend and frontend contracts on `origin/main` already support SE214's core differentiating domain — place-linked `SHARE` and `REVIEW` posts, progressive 12-attribute deep reviews (`FR-14`), one-way `FRIENDS → PUBLIC` upgrades (`FR-09`), Place detail maps (`AT-42`–`AT-46`), proposals (`SE214-22`/`23`), real-time STOMP chat/notifications, and relationship/privacy matrices. However, the visual UI and UX remain trapped inside a 3,365-line legacy 3-column Facebook-clone stylesheet (`legacy-layout.css`) with inconsistent aesthetics across `/login`, `AppShell`, and newer CRUD forms, mixed English/Vietnamese strings, broken vertical Vietnamese name wrapping in `Suggestions`, a floating `+` composer that blocks feed reading and submits prematurely on `Enter`, and a center modal comment dialog that obscures post photos.

This design executes an incremental 4-wave overhaul directly on top of the existing `frontend-web/` architecture into **Style 2 — Spatial Bento (`Bản Đồ Sống`)** with full **Bilingual (`VI ⇄ EN`)** switching and **Light / Dark** themes (`Mineral Mist` / `Deep Sonar`), while keeping 100% of backend APIs, `node:vm` unit contracts, and all 10 connected Chrome E2E suites green.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- **G1 — Bilingual (`VI ⇄ EN`) System (`src/lib/i18n.ts`):** Instant switching between cohesive Vietnamese (`"vi"`, default) and cohesive English (`"en"`), persisted in `localStorage` (`"vibesocial.locale"`), synced to `<html lang>`, and safe inside standalone `node:vm` unit harnesses.
- **G2 — Spatial Bento Token Architecture (`src/app/tokens.css`):** Replace Segoe UI and arbitrary pastel blue/yellow post fills (`#ddecff` / `#fff5e3`) with a 3-layer CSS variable system (`Mineral Mist #EDF2F1` light / `Deep Sonar #090E12` dark, `Mineral Teal #0D9488` / `#2DD4BF` primary accent, `Emerald #059669` / `#34D399` open/verified status, `Amber #D97706` / `#FBBF24` review rating), Double-Bezel Bento card framing (`28px` outer / `22px` inner), and WCAG AA danger tokens (`danger-tokens.test.mjs`).
- **G3 — Floating Dynamic Pill Dock & Live Spatial Map Rail (`AppShell` + `SpatialMapRail`):** Replace the classic left sidebar and broken right `Suggestions` rail with a sticky top glass Pill Dock (`#navMenu` preserved) and a sticky right 42% interactive Saigon vector map & Place Inspector synced bidirectionally with place-linked feed cards (zero `navigator.geolocation` calls).
- **G4 — Safe Bento Studio Composer (`Composer`):** Dock `#shareDock` cleanly at the top of the feed stream as an expandable Bento Studio card (`SHARE` vs `REVIEW`, `PlaceTargetPicker`, `DeepReviewSection`), changing `Enter` to insert newlines naturally while `Ctrl+Enter` / `Cmd+Enter` submits.
- **G5 — Asymmetric Bento Feed, Distinct `REVIEW`/`SHARE` Cards & Side-Sheet Comments (`Feed` + `PostCard`):** Render an asymmetric 12-column Bento grid with category/filter pills, circular SVG score ring + 2×2 deep-attribute chips on `REVIEW` cards, edge-to-edge `object-cover` visuals + GPS/Place pill on `SHARE` cards, and a right-docked contextual Side-Sheet comment drawer that never blurs out the post on desktop.
- **G6 — Whole-App Screen Unification:** Apply Spatial Bento surfaces, responsive rhythm (`0px` overflow at `1440px`, `1024px`, `820px`, `390px`, `320px`), and `VI ⇄ EN` copy across `/login`, `/places/[id]`, `/proposals`, `/proposals/admin`, `/messages`, `/friends`, `/notifications`, `/profile`, `/settings`, and `/post/[id]`.

### Non-Goals
- Modifying any Java microservice (`services/**`), gateway (`infra/**`), or CI workflow (`.github/**`).
- Adding new npm dependencies or runtime Google Fonts network fetches during `next build --webpack`.

### Anti-Goals
- Calling `navigator.geolocation` or loading the Google Places SDK (`D-07`, `AT-46`).
- Breaking `danger-tokens.test.mjs` CSS block selectors (`:root,\n[data-theme="light"]`, `[data-theme="dark"]`) or contrast ratios (`>= 4.5:1`).
- Breaking `node:vm` component unit harnesses (`app-shell-places.test.mjs`, `composer-share-review.test.mjs`, `post-visibility-upgrade.test.mjs`, `place-detail.test.mjs`, `place-proposal-*.test.mjs`, `profile-*.test.mjs`, `relationship-actions.test.mjs`).
- Breaking DOM hooks required by `tests/run_connected.py` (`#mainContent`, `#navMenu`, `.nav-item`, `[data-share-target="messages"]`, `#shareDock`, `#composerToggle`, `#composerPanel`, `#placeTargetBtn`, `#placeTargetSearch`, `#shareTextInput`, `#sendPostBtn`, `#privacySelectBtn`, `[data-testid="post-react"]`, `[data-testid="post-comment-trigger"]`, `[data-testid="post-upgrade-visibility"]`, `[data-testid="place-directions-link"]`, `[data-form="place-proposal"]`, `[data-form="settings"]`, `[data-form="message"]`).
- Applying `backdrop-filter` to scrolling containers or animating layout-triggering properties (`width`, `height`, `top`, `left`).

---

## 3. Architectural Summary

1. **Incremental 4-Wave Rollout on One Feature Branch (`feature/<issue>-spatial-bento-ui`):**
   - **Wave 1 (Tasks 1–2):** `i18n.ts` + `SocialProvider` locale state + `tokens.css` / `globals.css` / `legacy-layout.css` Spatial Bento theme foundation.
   - **Wave 2 (Task 3):** `SpatialMapRail` + `AppShell` Top Pill Dock, Guest `/places/[id]` public chrome, and bidirectional `SpatialFocusContext` card-to-map pin highlight.
   - **Wave 3 (Tasks 4–5):** `Composer` top Bento Studio (`Ctrl+Enter` submit) + `Feed` asymmetric Bento grid + `PostCard` (`REVIEW` SVG ring gauge vs `SHARE` postcard + right-docked Side-Sheet comments).
   - **Wave 4 (Tasks 6–8):** Screen-by-screen Spatial Bento & bilingual unification (`Login`, `PlaceDetail`, `Proposals`, `Messages`, `Friends`, `Notifications`, `Profile`, `Settings`), connected Chrome E2E suite alignment (`10/10` pass across `vi` and `en`), PR creation satisfying `validate_pr.py`, and CI/review resolution loop.
