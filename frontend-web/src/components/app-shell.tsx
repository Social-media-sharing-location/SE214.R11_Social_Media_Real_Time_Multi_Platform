"use client";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { createContext, useContext, useEffect, useRef, useState, type Context, type ReactNode } from "react";
import { motion, useAnimationControls } from "motion/react";
import { Button as AntButton, Modal as AntModal, Tooltip as AntTooltip } from "antd";
import {
  BarChart3,
  Compass,
  Flag,
  Mail,
  Users,
  Bell,
  Settings,
  Sun,
  Moon,
  ArrowLeft,
  Send,
  LogOut,
  MapPin,
  Menu,
  Plus,
  ShieldCheck,
  Sparkles,
  Bot,
  Store,
  X,
} from "lucide-react";
import { Button } from "./ui/button";
import { useSocial } from "./social-provider";
import { Composer } from "./composer";
import { Viewers } from "./viewers";
import { SpatialMapRail } from "./spatial-map-rail";
import { decodeRoute } from "@/lib/route";
import { assetUrl } from "@/lib/adapters";
import { monogramAvatarDataUrl, resolveAvatarSrc } from "@/lib/avatar";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import { useProposalAdminAccess } from "./proposal-admin-access";
import { useSystemAdminAccess } from "./system-admin-access";
import { FanpageAdminNavItem } from "./fanpage-admin-nav";
import { AdminDashboardNavItem } from "./admin-dashboard-nav";

export type SpatialFocusValue = {
  activePlaceId: string | null;
  setActivePlaceId: (id: string | null) => void;
};

export const SpatialFocusContext: Context<SpatialFocusValue> =
  typeof createContext === "function"
    ? createContext<SpatialFocusValue>({
        activePlaceId: null,
        setActivePlaceId: () => {},
      })
    : ({
        Provider: ({ children }: { children?: ReactNode }) => children,
      } as unknown as Context<SpatialFocusValue>);

export function useSpatialFocus(): SpatialFocusValue {
  return useContext(SpatialFocusContext);
}

function safeLocale(social: unknown): {
  locale: Locale;
  setLocale: (next: Locale) => void;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void });
  }
  return {
    locale: DEFAULT_LOCALE,
    setLocale: () => {},
    t: (key, params) => (typeof translate === "function" ? translate(DEFAULT_LOCALE, key, params) : String(key)),
  };
}

function safeAvatarSrc(avatar?: string, name?: string): string {
  if (typeof resolveAvatarSrc === "function") return resolveAvatarSrc(avatar, name);
  return typeof assetUrl === "function" ? assetUrl(avatar) : avatar || "";
}

function safeMonogramFallback(name?: string): string {
  if (typeof monogramAvatarDataUrl === "function") return monogramAvatarDataUrl(name);
  const label = (name || "VS").trim().slice(0, 2).toUpperCase() || "VS";
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64"><rect width="64" height="64" rx="32" fill="#383d5b"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#f4f5f8" font-family="system-ui,sans-serif" font-size="24" font-weight="700">${label}</text></svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}

function internalPath(path: string | null | undefined) {
  return path?.startsWith("/") && !path.startsWith("//") && !path.includes("\\")
    ? path
    : null;
}

export function isPublicPlacePath(pathname: string): boolean {
  const segments = pathname.split("/").filter(Boolean);
  return (
    segments.length === 2 &&
    segments[0] === "places" &&
    decodeRoute(segments[1]).trim().length > 0
  );
}

function detailRoute(path: string) {
  const [, section, segment] = path.split("/");
  return (
    section === "post" ||
    section === "profile" ||
    (section === "places" && !!segment) ||
    (section === "outings" && !!segment) ||
    (section === "pages" && !!segment) ||
    (section === "messages" && !!segment)
  );
}

const destinations: readonly (readonly [string, CopyKey, typeof Compass])[] = [
  ["", "nav.feed", Compass],
  ["places", "nav.places", MapPin],
  ["for-you", "nav.forYou", Sparkles],
  ["assistant", "nav.assistant", Bot],
  ["outings", "nav.outings", Users],
  ["pages", "nav.pages", Store],
  ["messages", "nav.messages", Mail],
  ["friends", "nav.friends", Users],
  ["notifications", "nav.notifications", Bell],
  ["proposals", "nav.proposals", Flag],
  ["settings", "nav.settings", Settings],
];

function renderLocaleSwitch({
  locale,
  setLocale,
  ariaLabel,
}: {
  locale: Locale;
  setLocale: (next: Locale) => void;
  ariaLabel: string;
}) {
  return (
    <div
      data-testid="locale-toggle"
      role="group"
      aria-label={ariaLabel}
      className="inline-flex items-center rounded-full p-0.5 border shrink-0"
      style={{
        backgroundColor: "var(--surface-subtle)",
        borderColor: "var(--border-subtle)",
      }}
    >
      <button
        type="button"
        data-testid="locale-vi"
        aria-pressed={locale === "vi"}
        onClick={() => setLocale("vi")}
        className="px-1.5 sm:px-2 py-0.5 sm:py-1 rounded-full text-[10.5px] sm:text-[11px] font-bold tabular-nums border-0 cursor-pointer"
        style={{
          backgroundColor: locale === "vi" ? "var(--accent-soft)" : "transparent",
          borderColor: locale === "vi" ? "var(--border-accent)" : "transparent",
          color: locale === "vi" ? "var(--text-main)" : "var(--text-sub)",
          transition: "background-color 0.2s var(--ease-spring), border-color 0.2s var(--ease-spring), color 0.2s var(--ease-spring)",
        }}
      >
        VI
      </button>
      <button
        type="button"
        data-testid="locale-en"
        aria-pressed={locale === "en"}
        onClick={() => setLocale("en")}
        className="px-1.5 sm:px-2 py-0.5 sm:py-1 rounded-full text-[10.5px] sm:text-[11px] font-bold tabular-nums border cursor-pointer"
        style={{
          backgroundColor: locale === "en" ? "var(--accent-soft)" : "transparent",
          borderColor: locale === "en" ? "var(--border-accent)" : "transparent",
          color: locale === "en" ? "var(--text-main)" : "var(--text-sub)",
          transition: "background-color 0.2s var(--ease-spring), border-color 0.2s var(--ease-spring), color 0.2s var(--ease-spring)",
        }}
      >
        EN
      </button>
    </div>
  );
}

function ShareFlightOverlay({
  flight,
  onComplete,
}: {
  flight: { id: number; from: { x: number; y: number } } | null;
  onComplete: (id: number) => void;
}) {
  const controls = useAnimationControls();

  useEffect(() => {
    if (!flight) return;
    const target = Array.from(
      document.querySelectorAll<HTMLElement>(
        '[data-share-target="messages"]',
      ),
    ).find((element) => {
      const bounds = element.getBoundingClientRect();
      return (
        bounds.width > 0 &&
        bounds.height > 0 &&
        getComputedStyle(element).visibility !== "hidden"
      );
    });
    if (!target) {
      onComplete(flight.id);
      return () => controls.stop();
    }
    const bounds = target.getBoundingClientRect();
    const startX = flight.from.x - 12;
    const startY = flight.from.y - 12;
    const endX = bounds.left + bounds.width / 2 - 12;
    const endY = bounds.top + bounds.height / 2 - 12;
    const controlX = (startX + endX) / 2;
    const controlY = Math.min(startY, endY) - 56;
    void controls.start({
      x: [startX, controlX, endX],
      y: [startY, controlY, endY],
      opacity: [0, 1, 1, 0],
      scale: [0.65, 1.08, 0.82],
      rotate: [-18, 10, 0],
      transition: {
        duration: 0.72,
        ease: [0.32, 0.72, 0, 1],
      },
    });
    return () => controls.stop();
  }, [flight, controls, onComplete]);

  if (!flight) return null;
  return (
    <motion.div
      key={flight.id}
      className="share-flight"
      data-testid="share-flight"
      aria-hidden="true"
      initial={false}
      animate={controls}
      style={{ x: flight.from.x - 12, y: flight.from.y - 12, opacity: 0.65 }}
      onAnimationComplete={() => onComplete(flight.id)}
    >
      <Send size={18} strokeWidth={2.25} />
    </motion.div>
  );
}

function MobileAdminDrawerLinks({
  pathname,
  adminLabel,
  fanpageLabel,
  onClose,
}: {
  pathname: string;
  adminLabel: string;
  fanpageLabel: string;
  onClose: () => void;
}) {
  const { authorized } = useSystemAdminAccess();
  if (!authorized) return null;
  return (
    <>
      <Link
        href="/admin"
        onClick={onClose}
        className="flex items-center gap-2.5 rounded-xl px-3 min-h-[44px] text-sm font-medium no-underline"
        style={{
          backgroundColor: pathname === "/admin" ? "var(--accent-soft)" : "transparent",
          color: pathname === "/admin" ? "var(--accent-ink)" : "var(--text-main)",
        }}
      >
        <BarChart3 size={17} aria-hidden="true" />
        <span>{adminLabel}</span>
      </Link>
      <Link
        href="/pages/verifications/admin"
        onClick={onClose}
        className="flex items-center gap-2.5 rounded-xl px-3 min-h-[44px] text-sm font-medium no-underline"
        style={{
          backgroundColor: pathname === "/pages/verifications/admin" ? "var(--accent-soft)" : "transparent",
          color: pathname === "/pages/verifications/admin" ? "var(--accent-ink)" : "var(--text-main)",
        }}
      >
        <ShieldCheck size={17} aria-hidden="true" />
        <span>{fanpageLabel}</span>
      </Link>
    </>
  );
}

export function AppShell({ children }: { children: ReactNode }) {
  const proposalAdmin = useProposalAdminAccess();
  const social = useSocial();
  const { locale, setLocale, t } = safeLocale(social);
  const {
    self,
    requests,
    incomingChatRequests,
    conversations,
    notifications,
    theme,
    setTheme,
    toast,
    shareFlight,
    clearShareFlight,
    storageError,
    session,
    ready,
    loading,
    error,
    logout,
    refreshData,
    openComposer,
    composerSignal,
  } = social;

  const pathname = usePathname(),
    router = useRouter(),
    mainRef = useRef<HTMLElement>(null),
    navRef = useRef<HTMLElement>(null),
    currentPath = useRef(pathname),
    returning = useRef(false),
    screenMotion = useAnimationControls();

  const [returnPaths, setReturnPaths] = useState<Record<string, string>>({});
  const [pending, setPending] = useState("");
  const [activePlaceId, setActivePlaceId] = useState<string | null>(null);
  const [mobileShowMap, setMobileShowMap] = useState(false);
  const [mobileMoreOpen, setMobileMoreOpen] = useState(false);
  const [manualComposerOpen, setManualComposerOpen] = useState(false);
  const [dismissedComposerSignal, setDismissedComposerSignal] = useState(composerSignal ?? 0);
  const pendingRef = useRef(false);

  const spatialFocus: SpatialFocusValue = { activePlaceId, setActivePlaceId };

  async function runAction(key: string, action: () => Promise<void>) {
    if (pendingRef.current) return;
    pendingRef.current = true;
    setPending(key);
    try {
      await action();
    } catch {
      // Provider perform() already surfaces actionable error toast.
    } finally {
      pendingRef.current = false;
      setPending("");
    }
  }

  useEffect(() => {
    if (ready && !session && pathname !== "/login" && pathname !== "/register" && !isPublicPlacePath(pathname)) {
      router.replace("/login");
    }
  }, [ready, session, pathname, router]);

  const returnSource = internalPath(returnPaths[pathname]);
  const section = pathname.split("/")[1];
  const isSelf =
    section === "profile" &&
    (!pathname.split("/")[2] ||
      decodeRoute(pathname.split("/")[2]) === self.id);
  const composerVisible = pathname === "/";
  const composerModalOpen =
    !composerVisible &&
    (manualComposerOpen || (composerSignal ?? 0) > dismissedComposerSignal);

  function closeComposerModal() {
    setManualComposerOpen(false);
    setDismissedComposerSignal(composerSignal ?? 0);
  }

  const backHref = (() => {
    if (section === "post")
      return returnSource && !returnSource.startsWith("/post/") ? returnSource : "/";
    if (section === "places" && pathname !== "/places")
      return returnSource && !returnSource.startsWith("/places/") ? returnSource : "/places";
    if (section === "profile")
      return isSelf
        ? null
        : returnSource && !returnSource.startsWith("/profile")
          ? returnSource
          : "/friends";
    if (section === "pages" && pathname !== "/pages")
      return returnSource && !returnSource.startsWith("/pages/")
        ? returnSource
        : "/pages";
    if (section === "outings" && pathname !== "/outings") return "/outings";
    if (section === "messages" && pathname !== "/messages") return "/messages";
    return null;
  })();

  const active = isSelf
    ? null
    : section === "post"
      ? ""
      : section === "profile"
        ? "friends"
        : pathname === "/proposals/admin"
          ? "proposals/admin"
          : pathname === "/pages/verifications/admin"
            ? "pages/verifications/admin"
            : section;

  const title =
    (
      {
        messages: t("messages.title"),
        friends: t("friends.title"),
        outings: t("nav.outings"),
        notifications: t("notifications.title"),
        settings: t("settings.title"),
        profile: isSelf ? (locale === "en" ? "My profile" : "Trang cá nhân") : (locale === "en" ? "Profile" : "Hồ sơ"),
        post: t("nav.feed"),
        places: pathname === "/places" ? t("nav.places") : t("shell.guestPlaceHeading"),
        pages: pathname === "/pages/verifications/admin" ? t("fanpage.adminQueueTitle") : t("nav.pages"),
        proposals: pathname === "/proposals/admin" ? t("proposals.adminTitle") : t("proposals.pageTitle"),
        admin: t("admin.pageTitle"),
      } as Record<string, string>
    )[section] || t("post.notFound");

  useEffect(() => {
    mainRef.current?.focus({ preventScroll: true });
  }, [pathname]);

  useEffect(() => {
    navRef.current?.querySelector<HTMLElement>(".nav-item.active")?.scrollIntoView?.({
      inline: "nearest",
      block: "nearest",
    });
  }, [pathname, proposalAdmin.authorized]);

  useEffect(() => {
    if (currentPath.current !== pathname) {
      const source = currentPath.current;
      if (!returning.current) {
        setReturnPaths((current) => {
          if (detailRoute(source) && detailRoute(pathname)) {
            let parent: string | null = source;
            const visited = new Set<string>();
            while (parent && detailRoute(parent) && !visited.has(parent)) {
              if (parent === pathname) return current;
              visited.add(parent);
              parent = internalPath(current[parent]);
            }
          }
          return { ...current, [pathname]: source };
        });
      }
      currentPath.current = pathname;
      returning.current = false;
      if (pathname !== "/") setMobileShowMap(false);
    }
  }, [pathname]);

  useEffect(() => {
    const markReturn = () => {
      returning.current = true;
    };
    window.addEventListener("popstate", markReturn);
    return () => window.removeEventListener("popstate", markReturn);
  }, []);

  useEffect(() => {
    if (pathname === "/login") return;
    function legacy() {
      const hash = location.hash.slice(1);
      if (!hash || hash === "mainContent") return;
      const [page, ...parts] = hash.split("/");
      router.replace(
        page === "forums"
          ? "/"
          : `/${page === "feed" ? "" : page}${parts.length ? "/" + parts.join("/") : ""}`,
      );
    }
    function keyboard(event: KeyboardEvent) {
      if (
        event.key.toLowerCase() === "t" &&
        !event.ctrlKey &&
        !event.metaKey &&
        !event.altKey &&
        !(
          event.target instanceof HTMLElement &&
          event.target.closest("input,textarea,select,[contenteditable=true],[role=dialog]")
        )
      ) {
        setTheme((current) => (current === "dark" ? "light" : "dark"));
      }
    }
    legacy();
    window.addEventListener("hashchange", legacy);
    window.addEventListener("keydown", keyboard);
    return () => {
      window.removeEventListener("hashchange", legacy);
      window.removeEventListener("keydown", keyboard);
    };
  }, [pathname, router, setTheme]);

  const unread = Object.values(conversations).reduce((total, c) => total + c.unread, 0);
  const messageBadgeCount = unread + (incomingChatRequests?.length ?? 0);
  const unreadNotifications = notifications.filter((item) => item.unread).length;

  function triggerNewExperience() {
    if (!composerVisible) {
      openComposer?.();
      setManualComposerOpen(true);
      return;
    }
    const toggle = document.getElementById("composerToggle");
    const panel = document.getElementById("composerPanel");
    if (toggle && (!panel || panel.hidden)) {
      toggle.click();
    }
    const dock = document.getElementById("shareDock");
    dock?.scrollIntoView({ behavior: "smooth", block: "center" });
    if (typeof requestAnimationFrame === "function") {
      requestAnimationFrame(() => document.getElementById("shareTextInput")?.focus());
    } else {
      document.getElementById("shareTextInput")?.focus();
    }
  }

  if (pathname === "/login" || pathname === "/register") {
    return (
      <main ref={mainRef} id="mainContent" tabIndex={-1} className="login-page">
        {children}
      </main>
    );
  }

  if (ready && !session && isPublicPlacePath(pathname)) {
    return (
      <>
        {storageError && <p role="alert" className="storage-warning">{storageError}</p>}
        <a
          className="skip-link"
          href="#mainContent"
          onClick={(e) => {
            e.preventDefault();
            mainRef.current?.focus();
          }}
        >
          {locale === "en" ? "Skip to content" : "Chuyển đến nội dung chính"}
        </a>
        <div className="mx-auto flex min-h-screen w-full max-w-5xl flex-col px-3 sm:px-5 py-3">
          <header className="pill-dock sticky top-3 z-40 mb-5 flex flex-wrap items-center justify-between gap-2 rounded-full px-3 sm:px-4 py-2">
            <Link
              href="/login"
              className="flex items-center gap-2 font-semibold no-underline shrink-0"
              style={{ color: "var(--text-main)" }}
            >
              <span
                className="w-8 h-8 rounded-full flex items-center justify-center shrink-0"
                style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
              >
                <MapPin size={16} aria-hidden="true" />
              </span>
              <span className="leading-tight">
                <span className="block text-sm font-bold">{t("brand.name")}</span>
                <span className="block text-[10px] uppercase tracking-wider" style={{ color: "var(--text-sub)" }}>
                  {t("brand.tagline")}
                </span>
              </span>
            </Link>
            <div className="flex items-center gap-1.5 flex-wrap">
              {renderLocaleSwitch({ locale, setLocale, ariaLabel: t("shell.languageSwitch") })}
              <Button
                variant="ghost"
                className="theme-toggle rounded-full h-8 px-2.5 text-xs"
                aria-label={t("shell.toggleTheme")}
                onClick={() => setTheme(theme === "light" ? "dark" : "light")}
              >
                {theme === "light" ? <Moon size={15} /> : <Sun size={15} />}
                <span className="hidden sm:inline">
                  {theme === "light" ? t("shell.themeDark") : t("shell.themeLight")}
                </span>
              </Button>
              <Link
                href="/login"
                className="inline-flex items-center rounded-full px-3.5 py-1.5 text-xs font-semibold no-underline"
                style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
              >
                {t("shell.signIn")}
              </Link>
            </div>
          </header>
          <main
            ref={mainRef}
            id="mainContent"
            tabIndex={-1}
            className="w-full min-w-0 break-words [overflow-wrap:anywhere]"
          >
            <h1 className="sr-only">{t("shell.guestPlaceHeading")}</h1>
            {children}
          </main>
        </div>
      </>
    );
  }

  if (!ready || !session) {
    return (
      <main id="mainContent" className="empty-state" role="status">
        {t("shell.sessionLoading")}
      </main>
    );
  }

  if (!self.id) {
    return (
      <main id="mainContent" className="empty-state" role="status">
        {error ? (
          <>
            <p role="alert">{error}</p>
            <Button onClick={() => void runAction("retry", refreshData)} disabled={!!pending}>
              {t("shell.retry")}
            </Button>
          </>
        ) : (
          <p>{t("shell.sessionLoading")}</p>
        )}
        <Button variant="ghost" onClick={() => void runAction("logout", logout)} disabled={!!pending}>
          {t("shell.signOut")}
        </Button>
      </main>
    );
  }

  const isFeedRoute = pathname === "/";

  return (
    <SpatialFocusContext.Provider value={spatialFocus}>
      {storageError && <p role="alert" className="storage-warning">{storageError}</p>}
      <a
        className="skip-link"
        href="#mainContent"
        onClick={(e) => {
          e.preventDefault();
          mainRef.current?.focus();
        }}
      >
        {locale === "en" ? "Skip to content" : "Chuyển đến nội dung chính"}
      </a>

      {/* Mobile Top Header (< 1024px) */}
      <header className="pill-dock lg:hidden sticky top-0 z-40 w-full">
        <div className="px-3.5 h-14 flex items-center justify-between gap-2 min-w-0">
          <Link
            href="/"
            className="flex items-center gap-2 py-1 rounded-lg no-underline shrink-0"
            style={{ color: "var(--text-main)" }}
          >
            <span
              className="w-8 h-8 rounded-xl flex items-center justify-center shrink-0 vibe-cta"
              style={{ background: "var(--vibe-gradient)", color: "var(--cta-fg)" }}
            >
              <MapPin size={16} aria-hidden="true" />
            </span>
            <span className="font-editorial text-[17.5px] font-semibold tracking-[-0.025em]" translate="no">
              {t("brand.name")}
            </span>
          </Link>

          <div className="quick-nav flex flex-nowrap items-center gap-1.5 shrink-0">
            {isFeedRoute && (
              <button
                type="button"
                onClick={() => setMobileShowMap(v => !v)}
                aria-label={mobileShowMap ? t("shell.showFeed") : t("shell.showMap")}
                aria-pressed={mobileShowMap}
                className="inline-flex items-center justify-center gap-1 rounded-xl h-9 px-2.5 text-xs font-semibold border cursor-pointer shrink-0"
                style={{
                  backgroundColor: mobileShowMap ? "var(--accent-soft)" : "var(--surface-subtle)",
                  borderColor: mobileShowMap ? "var(--border-accent)" : "var(--border-subtle)",
                  color: mobileShowMap ? "var(--accent-ink)" : "var(--text-main)",
                }}
              >
                <Compass size={14} aria-hidden="true" />
                <span>{mobileShowMap ? t("shell.showFeed") : (locale === "en" ? "Explore" : "Khám phá")}</span>
              </button>
            )}

            <button
              type="button"
              aria-label={t("shell.newExperience")}
              onClick={triggerNewExperience}
              className="vibe-cta inline-flex items-center justify-center gap-1 rounded-xl h-9 px-3 text-xs font-semibold border-0 cursor-pointer shrink-0"
              style={{ background: "var(--vibe-gradient)", color: "var(--cta-fg)" }}
            >
              <Plus size={15} aria-hidden="true" />
              <span>{t("shell.newShort")}</span>
            </button>

            <Link
              href="/profile"
              aria-label={self.name || t("shell.viewProfile")}
              className="vibe-avatar-ring inline-flex items-center no-underline shrink-0"
            >
              <img
                className="w-7 h-7 rounded-full object-cover block"
                width={28}
                height={28}
                src={safeAvatarSrc(self.avatar, self.name)}
                alt={self.name}
                onError={e => {
                  e.currentTarget.onerror = null;
                  e.currentTarget.src = safeMonogramFallback(self.name);
                }}
              />
            </Link>
          </div>
        </div>
      </header>

      {/* True 3-Column Social Network Shell (Left Sticky Rail | Center Stream | Right Discovery) */}
      <div className="social-shell">
        <aside className="social-left-rail no-scrollbar" aria-label={t("nav.primaryLabel")}>
          {/* Brand Emblem */}
          <AntTooltip title={t("brand.name")} placement="right">
            <Link
              href="/"
              aria-label={t("brand.name")}
              className="w-10 h-10 rounded-2xl flex items-center justify-center no-underline shrink-0 mb-2 vibe-cta"
              style={{ background: "var(--vibe-gradient)", color: "var(--cta-fg)" }}
            >
              <MapPin size={19} strokeWidth={2.2} aria-hidden="true" />
            </Link>
          </AntTooltip>

          {/* Floating 64px Icon Dock (#navMenu) */}
          <nav
            ref={navRef}
            id="navMenu"
            aria-label={t("nav.primaryLabel")}
            className="flex flex-col items-center gap-1.5 flex-1 min-w-0 w-full"
          >
            {destinations.filter(([path]) => path !== "settings").map(([path, labelKey, Icon]) => {
              const isActive = active === path;
              const showGroupDivider = path === "messages";
              return (
                <div key={path} className="flex flex-col items-center">
                  {showGroupDivider && (
                    <span
                      aria-hidden="true"
                      className="w-6 h-px my-1.5 rounded-full shrink-0"
                      style={{ backgroundColor: "var(--border-subtle)" }}
                    />
                  )}
                  <AntTooltip title={t(labelKey)} placement="right">
                    <Link
                      className={`nav-item social-nav-link relative ${isActive ? "active" : ""}`}
                      href={`/${path}`}
                      aria-current={isActive ? "page" : undefined}
                      data-tab={path || "feed"}
                      data-share-target={path === "messages" ? "messages" : undefined}
                    >
                      {isActive && (
                        <motion.div
                          layoutId="left-nav-active-pill"
                          aria-hidden="true"
                          className="absolute inset-0 rounded-[14px] pointer-events-none"
                          style={{
                            background: "var(--accent-soft)",
                            border: "1px solid var(--border-accent)",
                          }}
                          transition={{ type: "spring", stiffness: 420, damping: 32 }}
                        />
                      )}
                      <Icon
                        size={20}
                        strokeWidth={isActive ? 2.25 : 1.85}
                        className="shrink-0 relative z-10"
                        style={isActive ? { color: "var(--accent-ink)" } : undefined}
                        aria-hidden="true"
                      />
                      <span className="nav-label">{t(labelKey)}</span>
                      {path === "messages" && messageBadgeCount > 0 && (
                        <span
                          className="badge tabular-nums absolute top-1 right-1 min-w-[16px] h-[16px] px-1 rounded-full text-[9.5px] leading-[16px] font-bold text-center z-20"
                          id="messagesBadge"
                          style={{ background: "var(--vibe-gradient)", color: "var(--cta-fg)" }}
                        >
                          {messageBadgeCount}
                        </span>
                      )}
                      {path === "friends" && requests.length > 0 && (
                        <span
                          className="badge tabular-nums absolute top-1 right-1 min-w-[16px] h-[16px] px-1 rounded-full text-[9.5px] leading-[16px] font-bold text-center z-20"
                          id="friendsBadge"
                          style={{ backgroundColor: "var(--status-open)", color: "var(--accent-fg)" }}
                        >
                          {requests.length}
                        </span>
                      )}
                      {path === "notifications" && unreadNotifications > 0 && (
                        <span
                          className="badge tabular-nums absolute top-1 right-1 min-w-[16px] h-[16px] px-1 rounded-full text-[9.5px] leading-[16px] font-bold text-center z-20"
                          id="notificationsBadge"
                          style={{ backgroundColor: "var(--score-amber)", color: "#11100e" }}
                        >
                          {unreadNotifications}
                        </span>
                      )}
                    </Link>
                  </AntTooltip>
                </div>
              );
            })}

            <span
              aria-hidden="true"
              className="w-6 h-px my-1.5 rounded-full shrink-0"
              style={{ backgroundColor: "var(--border-subtle)" }}
            />

            {/* Circular Champagne + Action Button (In-place Composer Modal) */}
            <AntTooltip title={t("shell.newExperience")} placement="right">
              <AntButton
                type="primary"
                size="large"
                shape="circle"
                data-testid="dock-new-experience"
                aria-label={t("shell.newExperience")}
                onClick={triggerNewExperience}
                icon={<Plus size={19} strokeWidth={2.4} aria-hidden="true" />}
                className="shrink-0"
              />
            </AntTooltip>

            <FanpageAdminNavItem
              active={pathname === "/pages/verifications/admin"}
              label={t("nav.fanpageAdmin")}
            />
            <AdminDashboardNavItem
              active={pathname === "/admin"}
              label={t("nav.adminDashboard")}
            />
            {proposalAdmin.authorized && (
              <AntTooltip title={t("nav.proposalsAdmin")} placement="right">
                <Link
                  className={`nav-item social-nav-link ${pathname === "/proposals/admin" ? "active" : ""}`}
                  href="/proposals/admin"
                  aria-current={pathname === "/proposals/admin" ? "page" : undefined}
                >
                  <Flag size={19} className="shrink-0" aria-hidden="true" />
                  <span className="nav-label">{t("nav.proposalsAdmin")}</span>
                </Link>
              </AntTooltip>
            )}

            {/* Bottom Utility Anchor: Settings + Profile Avatar */}
            <div
              className="mt-auto pt-2.5 border-t flex flex-col items-center gap-2 w-full shrink-0"
              style={{ borderColor: "var(--border-subtle)" }}
            >
              {(() => {
                const isSettingsActive = active === "settings";
                return (
                  <AntTooltip title={t("nav.settings")} placement="right">
                    <Link
                      className={`nav-item social-nav-link relative ${isSettingsActive ? "active" : ""}`}
                      href="/settings"
                      aria-current={isSettingsActive ? "page" : undefined}
                      data-tab="settings"
                    >
                      {isSettingsActive && (
                        <motion.div
                          layoutId="left-nav-active-pill"
                          aria-hidden="true"
                          className="absolute inset-0 rounded-[14px] pointer-events-none"
                          style={{
                            background: "var(--accent-soft)",
                            border: "1px solid var(--border-accent)",
                          }}
                          transition={{ type: "spring", stiffness: 420, damping: 32 }}
                        />
                      )}
                      <Settings
                        size={20}
                        strokeWidth={isSettingsActive ? 2.25 : 1.85}
                        className="shrink-0 relative z-10"
                        style={isSettingsActive ? { color: "var(--accent-ink)" } : undefined}
                        aria-hidden="true"
                      />
                      <span className="nav-label">{t("nav.settings")}</span>
                    </Link>
                  </AntTooltip>
                );
              })()}

              <AntTooltip title={self.name || t("shell.viewProfile")} placement="right">
                <Link
                  href="/profile"
                  aria-label={self.name || t("shell.viewProfile")}
                  className="inline-flex items-center justify-center p-1 rounded-full no-underline transition-transform hover:scale-105"
                  style={{ color: "var(--text-main)" }}
                >
                  <span className="vibe-avatar-ring inline-flex shrink-0">
                    <img
                      className="w-8 h-8 rounded-full object-cover block shrink-0"
                      width={32}
                      height={32}
                      src={safeAvatarSrc(self.avatar, self.name)}
                      alt={self.name}
                      onError={e => {
                        e.currentTarget.onerror = null;
                        e.currentTarget.src = safeMonogramFallback(self.name);
                      }}
                    />
                  </span>
                </Link>
              </AntTooltip>
            </div>
          </nav>
        </aside>

        {/* Center Stream + Right Discovery Rail */}
        <div className="spatial-workbench" data-split={isFeedRoute ? "true" : "false"}>
          <main
            ref={mainRef}
            id="mainContent"
            tabIndex={-1}
            className={`min-w-0 w-full flex flex-col gap-5 ${
              isFeedRoute && mobileShowMap ? "hidden lg:flex" : "flex"
            } ${pathname.startsWith("/post/") ? "max-w-[680px] mx-auto" : !isFeedRoute ? "max-w-5xl mx-auto" : ""}`}
          >
          {loading && (
            <p role="status" className="text-xs px-3 py-2 rounded-full inline-flex self-start" style={{ backgroundColor: "var(--surface-subtle)", color: "var(--text-sub)" }}>
              {t("feed.loading")}
            </p>
          )}
          {error && (
            <div
              role="alert"
              className="bento-core p-4 flex flex-wrap items-center justify-between gap-3"
            >
              <p className="m-0 text-sm">{error}</p>
              <Button disabled={loading || !!pending} onClick={() => void runAction("refresh", refreshData)}>
                {t("shell.retry")}
              </Button>
            </div>
          )}

          {!isFeedRoute && section !== "for-you" && section !== "assistant" && section !== "outings" && (
            <div className="flex items-center justify-between gap-3 flex-wrap">
              <div className="flex items-center gap-3 min-w-0">
                {backHref && (
                  <Link
                    className="back-link inline-flex items-center gap-1.5 rounded-full px-3.5 py-1.5 text-xs font-medium border no-underline shrink-0 backdrop-blur-xl hover:bg-[var(--surface-tray)] hover:border-[var(--border-strong)] transition-[background-color,border-color,transform] duration-150"
                    style={{
                      backgroundColor: "var(--surface-translucent)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-main)",
                    }}
                    href={backHref}
                    data-testid="detail-back-link"
                    onNavigate={() => {
                      returning.current = true;
                    }}
                  >
                    <ArrowLeft size={14} /> {backHref === "/" ? t("post.backToFeed") : locale === "en" ? "Back" : "Quay lại"}
                  </Link>
                )}
                <h1 className="font-editorial text-2xl sm:text-[26px] font-semibold tracking-[-0.02em] m-0 break-words" style={{ color: "var(--text-main)" }}>
                  {title}
                </h1>
              </div>
            </div>
          )}

          {composerVisible && <Composer visible={composerVisible} />}

          <motion.div
            className={isFeedRoute ? "min-w-0" : "screen-content min-w-0"}
            id={isFeedRoute ? undefined : "screenContent"}
            data-testid="screen-content"
            animate={screenMotion}
          >
            {children}
          </motion.div>
        </main>

        {isFeedRoute && (
          <div className={mobileShowMap ? "block min-w-0" : "hidden lg:block min-w-0"}>
            <SpatialMapRail
              activePlaceId={activePlaceId}
              onSelectPlace={placeId => setActivePlaceId(placeId)}
            />
          </div>
        )}
        </div>
      </div>

      {/* Mobile Bottom Tab Bar (< 1024px) — eliminates horizontal topbar overflow & ensures 44px+ touch targets */}
      <nav
        aria-label={locale === "en" ? "Mobile navigation" : "Điều hướng di động"}
        data-testid="mobile-bottom-nav"
        className="lg:hidden fixed bottom-0 inset-x-0 z-40 border-t"
        style={{
          backgroundColor: "var(--surface-card)",
          borderColor: "var(--border-subtle)",
          paddingBottom: "env(safe-area-inset-bottom, 0px)",
        }}
      >
        <div className="grid grid-cols-5 items-center max-w-lg mx-auto">
          {(
            [
              ["", "nav.feed", Compass],
              ["places", "nav.places", MapPin],
              ["pages", "nav.pages", Store],
              ["messages", "nav.messages", Mail],
            ] as readonly (readonly [string, CopyKey, typeof Compass])[]
          ).map(([path, labelKey, Icon]) => {
            const isActive = active === path;
            return (
              <Link
                key={`mobile-${path || "feed"}`}
                href={`/${path}`}
                onClick={() => setMobileMoreOpen(false)}
                aria-current={isActive ? "page" : undefined}
                className="relative flex flex-col items-center justify-center gap-0.5 min-h-[52px] px-1 text-[11px] font-medium no-underline"
                style={{ color: isActive ? "var(--accent-ink)" : "var(--text-sub)" }}
              >
                {isActive && (
                  <motion.div
                    layoutId="mobile-nav-active-bar"
                    aria-hidden="true"
                    className="absolute top-0 inset-x-4 h-[2.5px] rounded-full pointer-events-none"
                    style={{ background: "var(--vibe-gradient)" }}
                    transition={{ type: "spring", stiffness: 440, damping: 32 }}
                  />
                )}
                <Icon size={18} aria-hidden="true" />
                <span className="truncate max-w-full">{t(labelKey)}</span>
                {path === "messages" && messageBadgeCount > 0 && (
                  <span
                    className="absolute top-1.5 right-3 tabular-nums rounded-full px-1.5 text-[10px] font-bold leading-4"
                    style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                  >
                    {messageBadgeCount}
                  </span>
                )}
              </Link>
            );
          })}

          <button
            type="button"
            aria-expanded={mobileMoreOpen}
            aria-label={locale === "en" ? "More menu" : "Thêm mục"}
            onClick={() => setMobileMoreOpen(open => !open)}
            className="relative flex flex-col items-center justify-center gap-0.5 min-h-[52px] px-1 text-[11px] font-medium border-0 bg-transparent cursor-pointer"
            style={{ color: mobileMoreOpen ? "var(--accent-ink)" : "var(--text-sub)" }}
          >
            {mobileMoreOpen ? <X size={18} aria-hidden="true" /> : <Menu size={18} aria-hidden="true" />}
            <span>{locale === "en" ? "More" : "Thêm"}</span>
            {(unreadNotifications > 0 || requests.length > 0) && (
              <span
                className="absolute top-2 right-4 w-2 h-2 rounded-full"
                style={{ backgroundColor: "var(--score-amber)" }}
              />
            )}
          </button>
        </div>
      </nav>

      {mobileMoreOpen && (
        <div
          className="lg:hidden fixed inset-0 z-50 flex flex-col justify-end"
          style={{ backgroundColor: "rgba(0, 0, 0, 0.36)" }}
          onClick={() => setMobileMoreOpen(false)}
        >
          <div
            role="dialog"
            aria-label={locale === "en" ? "More destinations" : "Menu mở rộng"}
            className="rounded-t-2xl border-t p-3.5 space-y-1 max-h-[85dvh] overflow-y-auto"
            style={{
              backgroundColor: "var(--surface-card)",
              borderColor: "var(--border-subtle)",
              overscrollBehavior: "contain",
              paddingBottom: "calc(72px + env(safe-area-inset-bottom, 0px))",
            }}
            onClick={e => e.stopPropagation()}
          >
            <div className="flex items-center justify-between pb-2 border-b" style={{ borderColor: "var(--border-subtle)" }}>
              <span className="text-sm font-semibold" style={{ color: "var(--text-main)" }}>
                {locale === "en" ? "Menu" : "Danh mục khác"}
              </span>
              <div className="flex items-center gap-2">
                <button
                  type="button"
                  aria-label={locale === "en" ? "Close menu" : "Đóng menu"}
                  onClick={() => setMobileMoreOpen(false)}
                  className="inline-flex items-center justify-center w-9 h-9 rounded-lg border-0 bg-transparent cursor-pointer"
                  style={{ color: "var(--text-sub)" }}
                >
                  <X size={18} aria-hidden="true" />
                </button>
              </div>
            </div>

            {(
              [
                ["outings", "nav.outings", Users, 0],
                ["friends", "nav.friends", Users, requests.length],
                ["notifications", "nav.notifications", Bell, unreadNotifications],
                ["proposals", "nav.proposals", MapPin, 0],
                ["settings", "nav.settings", Settings, 0],
              ] as readonly (readonly [string, CopyKey, typeof Users, number])[]
            ).map(([path, labelKey, Icon, count]) => (
              <Link
                key={`drawer-${path}`}
                href={`/${path}`}
                onClick={() => setMobileMoreOpen(false)}
                className="flex items-center justify-between rounded-xl px-3 min-h-[44px] text-sm font-medium no-underline"
                style={{
                  backgroundColor: active === path ? "var(--accent-soft)" : "transparent",
                  color: active === path ? "var(--accent-ink)" : "var(--text-main)",
                }}
              >
                <span className="inline-flex items-center gap-2.5">
                  <Icon size={17} aria-hidden="true" />
                  <span>{t(labelKey)}</span>
                </span>
                {count > 0 && (
                  <span
                    className="tabular-nums rounded-full px-2 py-0.5 text-xs font-semibold"
                    style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                  >
                    {count}
                  </span>
                )}
              </Link>
            ))}

            <MobileAdminDrawerLinks
              pathname={pathname}
              adminLabel={t("nav.adminDashboard")}
              fanpageLabel={t("nav.fanpageAdmin")}
              onClose={() => setMobileMoreOpen(false)}
            />

            {proposalAdmin.authorized && (
              <Link
                href="/proposals/admin"
                onClick={() => setMobileMoreOpen(false)}
                className="flex items-center gap-2.5 rounded-xl px-3 min-h-[44px] text-sm font-medium no-underline"
                style={{ color: "var(--text-main)" }}
              >
                <MapPin size={17} aria-hidden="true" />
                <span>{t("nav.proposalsAdmin")}</span>
              </Link>
            )}

            <button
              type="button"
              disabled={!!pending}
              onClick={() => {
                setMobileMoreOpen(false);
                void runAction("logout", logout);
              }}
              className="w-full flex items-center gap-2.5 rounded-xl px-3 min-h-[44px] text-sm font-medium border-0 bg-transparent cursor-pointer"
              style={{ color: "var(--danger)" }}
            >
              <LogOut size={17} aria-hidden="true" />
              <span>{t("shell.signOut")}</span>
            </button>
          </div>
        </div>
      )}

      <AntModal
        open={composerModalOpen}
        onCancel={closeComposerModal}
        footer={null}
        centered
        width={600}
        zIndex={40}
        destroyOnHidden
        title={<span className="font-editorial text-base font-semibold">{t("composer.title")}</span>}
      >
        {composerModalOpen && (
          <div data-testid="composer-modal" className="pt-2">
            <Composer visible initialExpanded onPublished={closeComposerModal} />
          </div>
        )}
      </AntModal>

      <Viewers />
      <ShareFlightOverlay flight={shareFlight} onComplete={clearShareFlight} />
      {toast && (
        <div className="toast-container" role="status">
          <div className="toast">{toast}</div>
        </div>
      )}
    </SpatialFocusContext.Provider>
  );
}
