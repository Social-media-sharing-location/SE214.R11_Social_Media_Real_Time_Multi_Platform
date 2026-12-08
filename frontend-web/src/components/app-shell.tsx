"use client";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { createContext, useContext, useEffect, useRef, useState, type Context, type ReactNode } from "react";
import { motion, useAnimationControls } from "motion/react";
import {
  Compass,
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
  Plus,
  Sparkles,
  Bot,
  Store,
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
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64"><rect width="64" height="64" rx="32" fill="#0d9488"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#ffffff" font-family="system-ui,sans-serif" font-size="24" font-weight="700">${label}</text></svg>`;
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
    (section === "pages" && !!segment) ||
    (section === "messages" && !!segment)
  );
}

const destinations: readonly (readonly [string, CopyKey, typeof Compass])[] = [
  ["", "nav.feed", Compass],
  ["places", "nav.places", MapPin],
  ["for-you", "nav.forYou", Sparkles],
  ["assistant", "nav.assistant", Bot],
  ["pages", "nav.pages", Store],
  ["messages", "nav.messages", Mail],
  ["friends", "nav.friends", Users],
  ["notifications", "nav.notifications", Bell],
  ["proposals", "nav.proposals", MapPin],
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
          backgroundColor: locale === "vi" ? "var(--accent)" : "transparent",
          color: locale === "vi" ? "var(--accent-fg)" : "var(--text-sub)",
          transition: "background-color 0.2s var(--ease-spring), color 0.2s var(--ease-spring)",
        }}
      >
        VI
      </button>
      <button
        type="button"
        data-testid="locale-en"
        aria-pressed={locale === "en"}
        onClick={() => setLocale("en")}
        className="px-1.5 sm:px-2 py-0.5 sm:py-1 rounded-full text-[10.5px] sm:text-[11px] font-bold tabular-nums border-0 cursor-pointer"
        style={{
          backgroundColor: locale === "en" ? "var(--accent)" : "transparent",
          color: locale === "en" ? "var(--accent-fg)" : "var(--text-sub)",
          transition: "background-color 0.2s var(--ease-spring), color 0.2s var(--ease-spring)",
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
    if (ready && !session && pathname !== "/login" && !isPublicPlacePath(pathname)) {
      router.replace("/login");
    }
  }, [ready, session, pathname, router]);

  const returnSource = internalPath(returnPaths[pathname]);
  const section = pathname.split("/")[1];
  const isSelf =
    section === "profile" &&
    (!pathname.split("/")[2] ||
      decodeRoute(pathname.split("/")[2]) === self.id);
  const composerVisible = pathname === "/" || isSelf || isPublicPlacePath(pathname);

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
    if (pathname === "/for-you") {
      // The recommendation cards own this route's entrance and honor reduced motion.
      screenMotion.stop();
      screenMotion.set({ opacity: 1, y: 0 });
      return;
    }
    screenMotion.set({ opacity: 0, y: 8 });
    void screenMotion.start({
      opacity: 1,
      y: 0,
      transition: { duration: 0.24, ease: [0.32, 0.72, 0, 1] },
    });
  }, [pathname, screenMotion]);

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
      router.push("/");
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

  if (pathname === "/login") {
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

      {/* Floating Dynamic Pill Dock */}
      <header className="sticky top-0 z-40 px-2 sm:px-4 pt-2 sm:pt-2.5 pb-1">
        <div className="mx-auto max-w-[1520px]">
          <div className="pill-dock rounded-[22px] lg:rounded-[26px] px-2 sm:px-3.5 py-1.5 flex flex-wrap lg:flex-nowrap items-center justify-between gap-1.5 sm:gap-2 min-w-0">
            {/* Brand Mark */}
            <Link
              href="/"
              className="flex items-center gap-2 pl-0.5 pr-1 py-0.5 rounded-full no-underline shrink-0 order-1"
              style={{ color: "var(--text-main)" }}
            >
              <span
                className="w-7 h-7 sm:w-8 sm:h-8 rounded-full flex items-center justify-center shrink-0"
                style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
              >
                <MapPin size={15} aria-hidden="true" />
              </span>
              <span className="leading-tight hidden sm:block">
                <span className="block text-[13.5px] font-bold tracking-tight">{t("brand.name")}</span>
                <span
                  className="block text-[10px] font-semibold uppercase tracking-wider"
                  style={{ color: "var(--text-sub)" }}
                >
                  {t("brand.tagline")}
                </span>
              </span>
            </Link>

            {/* Single Responsive Primary Navigation Pills (#navMenu) */}
            <nav
              ref={navRef}
              id="navMenu"
              aria-label={t("nav.primaryLabel")}
              className="flex flex-nowrap lg:flex-wrap items-center gap-1 overflow-x-auto lg:overflow-visible no-scrollbar px-0.5 min-w-0 basis-full lg:basis-auto w-full lg:w-auto order-3 lg:order-2"
            >
              {destinations.map(([path, labelKey, Icon]) => {
                const isActive = active === path;
                return (
                  <Link
                    key={path}
                    className={`nav-item inline-flex items-center gap-1.5 rounded-full px-2.5 sm:px-3 h-8 lg:h-9 text-xs lg:text-[12.5px] font-semibold shrink-0 no-underline ${isActive ? "active" : ""}`}
                    href={`/${path}`}
                    aria-current={isActive ? "page" : undefined}
                    data-tab={path || "feed"}
                    data-share-target={path === "messages" ? "messages" : undefined}
                    style={{
                      backgroundColor: isActive ? "var(--accent-soft)" : "transparent",
                      color: isActive ? "var(--accent-ink)" : "var(--text-main)",
                    }}
                  >
                    <Icon size={14} className="shrink-0" aria-hidden="true" />
                    <span className="nav-label whitespace-nowrap">{t(labelKey)}</span>
                    {path === "messages" && messageBadgeCount > 0 && (
                      <span
                        className="badge tabular-nums rounded-full px-1.5 text-[10.5px] font-bold"
                        id="messagesBadge"
                        style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                      >
                        {messageBadgeCount}
                      </span>
                    )}
                    {path === "friends" && requests.length > 0 && (
                      <span
                        className="badge tabular-nums rounded-full px-1.5 text-[10.5px] font-bold"
                        id="friendsBadge"
                        style={{ backgroundColor: "var(--status-open)", color: "var(--accent-fg)" }}
                      >
                        {requests.length}
                      </span>
                    )}
                    {path === "notifications" && unreadNotifications > 0 && (
                      <span
                        className="badge tabular-nums rounded-full px-1.5 text-[10.5px] font-bold"
                        id="notificationsBadge"
                        style={{ backgroundColor: "var(--score-amber)", color: "var(--accent-fg)" }}
                      >
                        {unreadNotifications}
                      </span>
                    )}
                  </Link>
                );
              })}
              <FanpageAdminNavItem
                active={pathname === "/pages/verifications/admin"}
                label={t("nav.fanpageAdmin")}
              />
              <AdminDashboardNavItem
                active={pathname === "/admin"}
                label={t("nav.adminDashboard")}
              />
              {proposalAdmin.authorized && (
                <Link
                  className={`nav-item inline-flex items-center gap-1.5 rounded-full px-2.5 sm:px-3 h-8 lg:h-9 text-xs lg:text-[12.5px] font-semibold shrink-0 no-underline ${pathname === "/proposals/admin" ? "active" : ""}`}
                  href="/proposals/admin"
                  aria-current={pathname === "/proposals/admin" ? "page" : undefined}
                  style={{
                    backgroundColor: pathname === "/proposals/admin" ? "var(--accent-soft)" : "transparent",
                    color: pathname === "/proposals/admin" ? "var(--accent-ink)" : "var(--text-main)",
                  }}
                >
                  <MapPin size={14} className="shrink-0" aria-hidden="true" />
                  <span className="nav-label whitespace-nowrap">{t("nav.proposalsAdmin")}</span>
                </Link>
              )}
            </nav>

            {/* Right Controls */}
            <div className="quick-nav flex flex-nowrap items-center gap-1 sm:gap-1.5 shrink-0 order-2 lg:order-3">
              {isFeedRoute && (
                <button
                  type="button"
                  onClick={() => setMobileShowMap(v => !v)}
                  aria-label={mobileShowMap ? t("shell.showFeed") : t("shell.showMap")}
                  aria-pressed={mobileShowMap}
                  className="lg:hidden inline-flex items-center justify-center gap-1 rounded-full w-8 h-8 p-0 sm:w-auto sm:px-2.5 text-xs font-semibold border cursor-pointer shrink-0"
                  style={{
                    backgroundColor: "var(--surface-subtle)",
                    borderColor: "var(--border-subtle)",
                    color: "var(--text-main)",
                  }}
                >
                  <MapPin size={13} aria-hidden="true" />
                  <span className="hidden sm:inline">{mobileShowMap ? t("shell.showFeed") : t("shell.showMap")}</span>
                </button>
              )}

              <button
                type="button"
                data-testid="dock-new-experience"
                aria-label={t("shell.newExperience")}
                title={t("shell.newExperience")}
                onClick={triggerNewExperience}
                className="inline-flex items-center justify-center gap-1 rounded-full w-8 h-8 p-0 sm:w-auto sm:px-3.5 text-xs font-semibold border-0 cursor-pointer shrink-0"
                style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
              >
                <Plus size={14} aria-hidden="true" />
                <span className="hidden sm:inline">{t("shell.newExperience")}</span>
              </button>

              {renderLocaleSwitch({ locale, setLocale, ariaLabel: t("shell.languageSwitch") })}

              <Button
                variant="ghost"
                className="theme-toggle w-8 h-8 rounded-full p-0 shrink-0"
                aria-label={t("shell.toggleTheme")}
                onClick={() => setTheme(theme === "light" ? "dark" : "light")}
              >
                {theme === "light" ? <Moon size={15} /> : <Sun size={15} />}
              </Button>

              <Link
                href="/profile"
                aria-label={self.name || t("shell.viewProfile")}
                title={self.name}
                className="inline-flex items-center gap-1.5 rounded-full p-0.5 pr-0 xl:pr-2 border no-underline shrink-0"
                style={{
                  backgroundColor: "var(--surface-subtle)",
                  borderColor: "var(--border-subtle)",
                  color: "var(--text-main)",
                }}
              >
                <img
                  className="w-7 h-7 rounded-full object-cover block shrink-0"
                  src={safeAvatarSrc(self.avatar, self.name)}
                  alt={self.name}
                  onError={e => {
                    e.currentTarget.onerror = null;
                    e.currentTarget.src = safeMonogramFallback(self.name);
                  }}
                />
                <span className="hidden xl:inline text-xs font-semibold max-w-[110px] truncate">
                  {self.name}
                </span>
              </Link>

              <Button
                variant="ghost"
                className="sign-in-link !w-8 !h-8 rounded-full p-0 shrink-0"
                data-action="sign-out"
                aria-label={t("shell.signOut")}
                title={t("shell.signOut")}
                disabled={!!pending}
                onClick={() => void runAction("logout", logout)}
              >
                <LogOut size={15} aria-hidden="true" />
              </Button>
            </div>
          </div>
        </div>
      </header>

      {/* Spatial Workbench */}
      <div className="spatial-workbench" data-split={isFeedRoute ? "true" : "false"}>
        <main
          ref={mainRef}
          id="mainContent"
          tabIndex={-1}
          className={`min-w-0 w-full flex flex-col gap-4 ${
            isFeedRoute && mobileShowMap ? "hidden lg:flex" : "flex"
          } ${!isFeedRoute ? "max-w-5xl mx-auto" : ""}`}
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

          {!isFeedRoute && section !== "for-you" && section !== "assistant" && (
            <div className="flex items-center justify-between gap-3 flex-wrap">
              <div className="flex items-center gap-2.5 min-w-0">
                {backHref && (
                  <Link
                    className="back-link inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-semibold border no-underline shrink-0"
                    style={{
                      backgroundColor: "var(--surface-card)",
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
                <h1 className="text-xl sm:text-2xl font-bold tracking-tight m-0 break-words" style={{ color: "var(--text-main)" }}>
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
