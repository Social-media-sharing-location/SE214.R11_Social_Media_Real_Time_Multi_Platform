import Link from "next/link";
import { Bookmark, ChevronDown, Sparkles } from "lucide-react";
import { useState } from "react";
import { TasteProfile } from "@/components/taste-profile";
import type { CopyKey } from "@/lib/i18n";
import type { PlaceSummary } from "@/lib/recommendation-contract";
import { percent } from "@/lib/taste-contract";
import { placeHref, PlaceIcon } from "./place-cards";
import styles from "./for-you.module.css";

type Translate = (key: CopyKey, params?: Record<string, string | number>) => string;

function SavedList({ places, pending, onRemove, t, numbers }: {
  places: PlaceSummary[] | null;
  pending: ReadonlySet<string>;
  onRemove: (place: PlaceSummary) => void;
  t: Translate;
  numbers: Intl.NumberFormat;
}) {
  return (
    <section className={styles.savedList} aria-labelledby="for-you-saved">
      <h3 id="for-you-saved">{t("forYou.savedTitle")}</h3>
      {places?.length === 0 && <p>{t("forYou.savedEmpty")}</p>}
      {places && places.length > 0 && <ul>
        {places.map(place => (
          <li key={place.placeId}>
            <PlaceIcon category={place.categoryId} size={18} />
            <Link href={placeHref(place.placeId)}>
              <strong>{place.name}</strong>
              <small>{place.categoryName}{place.rating !== null && ` · ${numbers.format(place.rating)}★`}</small>
            </Link>
            <button className={styles.iconButton} type="button" aria-pressed="true" disabled={pending.has(place.placeId)}
              aria-label={t("forYou.unsaveAria", { name: place.name })} onClick={() => onRemove(place)}>
              <Bookmark size={16} fill="currentColor" aria-hidden="true" />
            </button>
          </li>
        ))}
      </ul>}
    </section>
  );
}

export function TasteDrawer({ confidence, saved, pending, onRemove, onCorrection, t, numbers }: {
  confidence: number | null;
  saved: PlaceSummary[] | null;
  pending: ReadonlySet<string>;
  onRemove: (place: PlaceSummary) => void;
  onCorrection: () => void;
  t: Translate;
  numbers: Intl.NumberFormat;
}) {
  const [opened, setOpened] = useState(false);
  const value = confidence === null ? null : percent(confidence);
  return (
    <details className={`${styles.card} ${styles.drawer}`} onToggle={event => {
      if (event.currentTarget.open) setOpened(true);
    }}>
      <summary>
        <Sparkles className={styles.drawerIcon} size={22} aria-hidden="true" />
        <span className={styles.drawerName}>{t("taste.title")}</span>
        <ChevronDown className={styles.drawerChevron} size={18} aria-hidden="true" />
        <span className={styles.confidence} title={t("forYou.confidenceHint")}>
          {t("forYou.confidence")}
          {value !== null && <>
            <progress max={100} value={value} aria-label={t("forYou.confidence")} />
            <span>{value}%</span>
          </>}
        </span>
      </summary>
      {opened && <div className={styles.drawerBody}>
        <p className={styles.caption}>{t("forYou.confidenceHint")}</p>
        <TasteProfile onCorrection={onCorrection} />
        <SavedList places={saved} pending={pending} onRemove={onRemove} t={t} numbers={numbers} />
      </div>}
    </details>
  );
}
