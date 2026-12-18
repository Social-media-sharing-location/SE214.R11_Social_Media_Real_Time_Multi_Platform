/* Presentation · place results · link structured discovery results to place pages. */

import Link from "next/link";
import { ArrowUpRight, Bookmark, X } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { useSavedPlaces } from "@/components/discovery/saved-places";
import { dismissRecommendation, logRecommendationEvents, undoRecommendationDismissal } from "@/lib/recommendation-api";
import type { FeedbackContext } from "@/lib/recommendation-contract";
import type { ChatbotPlace } from "@/lib/chatbot-contract";
import type { resolveLocaleTools } from "@/lib/i18n";
import { categoryDisplayName } from "@/lib/place-contract";
import styles from "./assistant.module.css";
import card from "./place-actions.module.css";

type LocaleTools = ReturnType<typeof resolveLocaleTools>;

type Props = Pick<LocaleTools, "locale" | "t"> & {
  places: (ChatbotPlace & { feedback?: FeedbackContext })[];
  numbers: Intl.NumberFormat;
};

export function PlaceChips(props: Props) {
  if (!props.places.length) return null;
  if (props.places.some(place => place.feedback)) return <RankedPlaces {...props} />;
  return <ul className={styles.places} aria-label={props.t("assistant.places")}>
    {props.places.map(place => <li key={place.placeId}><PlaceLink {...props} place={place} /></li>)}
  </ul>;
}

function PlaceLink({ place, locale, numbers, t }: Props & { place: Props["places"][number] }) {
  const { feedback, placeId } = place;
  const category = place.categoryId ? categoryDisplayName(place.categoryId, locale) : null;
  // Prefer the catalog area for a short label and use the address when it is missing.
  const location = [category, place.area?.name || place.address].filter(Boolean).join(" · ");
  const distance = place.distanceMeters;
  const formattedDistance = distance === undefined ? null : distance < 1000
    ? `${numbers.format(distance)} m`
    : `${numbers.format(distance / 1000)} km`;
  return (
    <Link className={styles.place} href={place.link} onClick={() => feedback && track(placeId, feedback, "click")}>
      <strong>{place.name}<ArrowUpRight size={15} aria-hidden="true" /></strong>
      {location && <span className={styles.meta}>{location}</span>}
      {formattedDistance && <span className={styles.meta}>
        {locale === "vi" ? `cách ${formattedDistance}` : `${formattedDistance} away`}
      </span>}
      <span className={styles.meta}>
        {place.rating === null ? t("assistant.noRating") : `${numbers.format(place.rating)} ★`}
        {" · "}{t("assistant.reviews", { count: numbers.format(place.reviewCount) })}
      </span>
      {place.aspects.length > 0 && <span className={styles.aspects}>
        {place.aspects.slice(0, 3).map(({ label }, index) => <span key={index}>{label}</span>)}
      </span>}
    </Link>
  );
}

function RankedPlaces(props: Props) {
  const { places, locale, t } = props;
  const { saved, pending, toggle } = useSavedPlaces();
  const [hidden, setHidden] = useState<Set<string>>(new Set());
  const [writing, setWriting] = useState(false);
  const [failed, setFailed] = useState(false);
  const list = useRef<HTMLUListElement>(null);
  const seen = useRef(new Set<string>());
  useEffect(() => {
    if (!list.current || typeof IntersectionObserver === "undefined") return;
    const observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        const id = entry.target.getAttribute("data-place");
        const feedback = places.find(p => p.placeId === id)?.feedback;
        if (!id || !feedback) continue;
        const key = feedback.requestId + "/" + id;
        if (!seen.current.has(key)) {
          seen.current.add(key);
          track(id, feedback, "impression");
        }
        observer.unobserve(entry.target);
      }
    });
    list.current.querySelectorAll("[data-place]").forEach(node => observer.observe(node));
    return () => observer.disconnect();
  }, [places, hidden]);

  async function hide(id: string, feedback: FeedbackContext, undo: boolean) {
    setWriting(true);
    setFailed(false);
    try {
      if (undo) await undoRecommendationDismissal(id);
      else await dismissRecommendation(id, feedback.position, feedback.modelVersion, feedback.requestId);
      const next = new Set(hidden);
      if (undo) next.delete(id);
      else next.add(id);
      setHidden(next);
    } catch { setFailed(true); }
    finally { setWriting(false); }
  }
  if (!places.length) return null;
  return <ul ref={list} className={styles.places} aria-label={t("assistant.places")}>
    {places.map(place => {
      const { feedback, placeId, name, rating } = place;
      const marked = !!saved?.some(row => row.placeId === placeId);
      if (feedback && hidden.has(placeId)) return <li className={card.hidden} key={placeId}>
        {locale === "vi" ? "Đã ẩn" : "Hidden"} · {name}
        <button type="button" disabled={writing} onClick={() => void hide(placeId, feedback, true)}>{t("forYou.undo")}</button>
      </li>;
      return <li key={placeId} className={card.item} data-place={feedback ? placeId : undefined}>
        <PlaceLink {...props} place={place} />
        <div className={card.actions}>
          <button type="button" aria-pressed={marked} aria-label={t(marked ? "forYou.unsaveAria" : "forYou.saveAria", { name })}
            disabled={!saved || pending.has(placeId)}
            onClick={() => void toggle({ placeId, name, rating, categoryId: place.categoryId ?? "", categoryName: place.categoryId ? categoryDisplayName(place.categoryId, locale) : "" }, feedback)}>
            <Bookmark size={15} fill={marked ? "currentColor" : "none"} />
            {locale === "vi" ? (marked ? "Đã lưu" : "Lưu") : (marked ? "Saved" : "Save")}
          </button>
          {feedback && <button type="button" disabled={writing} aria-label={t("forYou.dismissAria", { name })}
            onClick={() => void hide(placeId, feedback, false)}><X size={15} />{locale === "vi" ? "Không hợp" : "Hide"}</button>}
        </div>
      </li>;
    })}
    {failed && <li role="alert">{locale === "vi" ? "Chưa thể cập nhật. Hãy thử lại." : "Update failed. Please retry."}</li>}
  </ul>;
}

function track(placeId: string, feedback: FeedbackContext, type: "impression" | "click") {
  void logRecommendationEvents(feedback.modelVersion, [{ placeId, type, position: feedback.position }], feedback.requestId).catch(() => {});
}
