"use client";

import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { Armchair, Bookmark, BookOpen, ChevronDown, Compass, Dice5, Footprints, GitCompareArrows, Heart, Map, Users, Utensils, X } from "lucide-react";
import { placeHref, PlaceIcon } from "@/components/for-you/place-cards";
import { TasteDrawer } from "@/components/for-you/taste-drawer";
import { useSocial } from "@/components/social-provider";
import { resolveLocaleTools } from "@/lib/i18n";
import { dismissRecommendation, getRecommendations, logRecommendationEvents, undoRecommendationDismissal, type Origin } from "@/lib/recommendation-api";
import { useSavedPlaces } from "./saved-places";
import type { Intent, PlaceSummary, RecommendationResult } from "@/lib/recommendation-contract";
import { rankedPlaces, snapshotMetadata } from "./ranked-places";
import styles from "./discovery.module.css";

const actions = [
  ["study", BookOpen, "Học tập", "Study"], ["date", Heart, "Hẹn hò", "Date night"],
  ["quick", Utensils, "Ăn nhanh", "Quick bite"], ["chill", Armchair, "Thư giãn", "Unwind"],
  ["nearby", Footprints, "Gần tôi", "Nearby"], ["random", Dice5, "Chọn ngẫu nhiên", "Surprise me"],
] as const;
type Action = Intent | "nearby" | "random";
const prompts = [
  [Users, "Bạn bè", "Friends", "Bạn bè tôi thích những quán nào?", "Which places do my friends like?"],
  [GitCompareArrows, "So sánh", "Compare", "Giúp tôi so sánh hai quán phù hợp với gu của tôi.", "Help me compare two places that match my taste."],
  [Map, "Lịch trình", "Itinerary", "Lên lịch trình đi chơi nửa ngày theo gu của tôi.", "Plan a half-day outing around places I would enjoy."],
] as const;

function VisibleRow({ children, onSeen }: { children: React.ReactNode; onSeen: () => void }) {
  const ref = useRef<HTMLLIElement>(null);
  useEffect(() => {
    const element = ref.current;
    if (!element || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) { onSeen(); observer.disconnect(); }
    }, { threshold: 0.25 });
    observer.observe(element);
    return () => observer.disconnect();
  }, [onSeen]);
  return <li ref={ref}>{children}</li>;
}

export function DiscoveryPanel(props: { onAsk: (message: string) => void; busy: boolean; compact: boolean }) {
  const { locale, t } = resolveLocaleTools(useSocial());
  return <Panel key={locale} {...props} locale={locale} t={t} />;
}

function Panel({ onAsk, busy, compact, locale, t }: Parameters<typeof DiscoveryPanel>[0] & Pick<ReturnType<typeof resolveLocaleTools>, "locale" | "t">) {
  const vi = locale === "vi";
  const [expanded, setExpanded] = useState(false);
  const [revealRequest, setRevealRequest] = useState(0);
  const drawerHost = useRef<HTMLDivElement>(null);
  useEffect(() => {
    function revealTaste() {
      if (window.location.hash !== "#taste") return;
      setExpanded(true);
      setRevealRequest(value => value + 1);
    }
    const frame = window.requestAnimationFrame(revealTaste);
    window.addEventListener("hashchange", revealTaste);
    return () => { window.cancelAnimationFrame(frame); window.removeEventListener("hashchange", revealTaste); };
  }, []);
  useEffect(() => {
    const drawer = drawerHost.current?.querySelector("details");
    if (revealRequest && drawer) {
      drawer.open = true;
      drawer.scrollIntoView({ block: "nearest" });
    }
  }, [revealRequest]);
  const [action, setAction] = useState<Action>();
  const [result, setResult] = useState<RecommendationResult>();
  const [metadata, setMetadata] = useState({ receivedAt: 0, draw: 0 });
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const { saved, pending, toggle } = useSavedPlaces();
  const [hidden, setHidden] = useState<ReadonlySet<string>>(new Set());
  const [undo, setUndo] = useState<string>();
  const [hiding, setHiding] = useState(false);
  const active = useRef<AbortController | null>(null);
  const seen = useRef(new Set<string>());
  useEffect(() => () => active.current?.abort(), []);

  async function choose(next: Action) {
    active.current?.abort();
    const request = new AbortController();
    active.current = request;
    setLoading(true); setAction(next); setResult(undefined); setError("");
    let origin: Origin | undefined;
    try {
      if (next === "nearby") {
        const position = await new Promise<GeolocationPosition>((resolve, reject) =>
          navigator.geolocation.getCurrentPosition(resolve, reject, { timeout: 10000 }));
        origin = { latitude: position.coords.latitude, longitude: position.coords.longitude };
      }
      if (request.signal.aborted) return;
      const response = await getRecommendations({ locale, intent: next === "nearby" || next === "random" ? undefined : next,
        origin, limit: next === "nearby" ? 10 : 5, signal: request.signal });
      if (!request.signal.aborted) {
        seen.current.clear();
        setResult(response); setMetadata(snapshotMetadata());
      }
    } catch {
      if (!request.signal.aborted) setError(t(next === "nearby" && !origin ? "forYou.locationError" : "forYou.error"));
    } finally {
      if (!request.signal.aborted) setLoading(false);
    }
  }
  function bookmark(place: PlaceSummary, position?: number) {
    return toggle(place, result && position ? { position, requestId: result.requestId, modelVersion: result.modelVersion } : undefined);
  }
  async function dismiss(id: string, position?: number) {
    setHiding(true); setError("");
    try {
      if (position && result) {
        await dismissRecommendation(id, position, result.modelVersion, result.requestId);
        setHidden(prev => new Set(prev).add(id)); setUndo(id);
      } else {
        await undoRecommendationDismissal(id);
        setHidden(prev => new Set([...prev].filter(value => value !== id))); setUndo(undefined);
      }
    } catch { setError(t(position ? "forYou.dismissError" : "forYou.undoError")); }
    finally { setHiding(false); }
  }
  function track(placeId: string, position: number, type: "click" | "impression") {
    if (!result || (type === "impression" && seen.current.has(placeId))) return;
    if (type === "impression") seen.current.add(placeId);
    void logRecommendationEvents(result.modelVersion, [{ placeId, position, type }], result.requestId).catch(() => {});
  }
  const rows = result ? rankedPlaces(result, action === "random", hidden, metadata.draw, action === "nearby") : [];
  const numbers = new Intl.NumberFormat(locale, { maximumFractionDigits: 1 });
  const title = vi ? "Khám phá địa điểm" : "Discover places";
  return <section className={styles.panel} aria-label={title}>
    {compact && <button className={styles.toggle} type="button" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
      <Compass size={17} />{title}<ChevronDown size={15} /></button>}
    {(!compact || expanded) && <>
      <div className={styles.actions}>{actions.map(([id, Icon, vn, en]) =>
        <button key={id} type="button" aria-pressed={id === action} onClick={() => void choose(id)}>
          <Icon size={16} />{vi ? vn : en}</button>)}
        {prompts.map(([Icon, vn, en, vnPrompt, enPrompt]) => <button key={en} type="button" disabled={busy}
          onClick={() => onAsk(vi ? vnPrompt : enPrompt)}><Icon size={16} />{vi ? vn : en}</button>)}
      </div>
      {loading && <p role="status">{t("forYou.loading")}</p>}
      {error && <p role="alert">{error} {action && !result && <button type="button" onClick={() => void choose(action)}>{t("shell.retry")}</button>}</p>}
      {result && !rows.length && <p role="status">{t("forYou.empty")}</p>}
      {!!rows.length && <ul className={styles.rows}>{rows.map(({ item, position, reason, meters }) => {
        const marked = saved?.some(row => row.placeId === item.placeId);
        return <VisibleRow key={item.placeId} onSeen={() => track(item.placeId, position, "impression")}>
          <Link href={placeHref(item.placeId)} onClick={() => track(item.placeId, position, "click")}>
            <span className={styles.icon}><PlaceIcon category={item.categoryId} size={19} /></span>
            <span><strong>{item.name}</strong><small>{item.categoryName}{item.rating !== null && ` · ★ ${numbers.format(item.rating)}`}</small>
            {action === "nearby" && meters != null && <small>{meters < 1000 ? numbers.format(meters) + " m" : numbers.format(meters / 1000) + " km"}</small>}
            {reason && <small>{reason}</small>}</span></Link>
          <button type="button" aria-pressed={!!marked} disabled={!saved || pending.has(item.placeId)}
            aria-label={t(marked ? "forYou.unsaveAria" : "forYou.saveAria", { name: item.name })} onClick={() => void bookmark(item, position)}>
            <Bookmark size={17} fill={marked ? "currentColor" : "none"} /></button>
          <button type="button" disabled={hiding} aria-label={t("forYou.dismissAria", { name: item.name })}
            onClick={() => void dismiss(item.placeId, position)}><X size={16} /></button>
        </VisibleRow>;
      })}</ul>}
      {undo && <div role="status">{vi ? "Đã ẩn gợi ý." : "Suggestion hidden."} <button type="button" disabled={hiding} onClick={() => void dismiss(undo)}>{t("forYou.undo")}</button></div>}
      <div id="taste" ref={drawerHost}><TasteDrawer confidence={result?.profileConfidence ?? null} receivedAt={metadata.receivedAt} model={result?.learnedModel}
        locale={locale} numbers={numbers} saved={saved} pending={pending} onRemove={place => void bookmark(place)}
        onCorrection={() => { if (action && action !== "nearby") void choose(action); }}
        t={(key, params) => key === "taste.title" ? (vi ? "Gu của tôi / Đã lưu" : "My taste / Saved") : t(key, params)} /></div>
    </>}
  </section>;
}
