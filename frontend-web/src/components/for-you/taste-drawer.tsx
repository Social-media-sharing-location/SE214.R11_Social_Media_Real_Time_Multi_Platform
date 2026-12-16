import Link from "next/link";
import { Bookmark, ChevronDown, SlidersHorizontal } from "lucide-react";
import { useEffect, useState } from "react";
import { TasteProfile } from "@/components/taste-profile";
import type { CopyKey, Locale } from "@/lib/i18n";
import { getProactivePreference, setProactivePreference } from "@/lib/recommendation-api";
import type { LearnedModel, PlaceSummary } from "@/lib/recommendation-contract";
import { percent } from "@/lib/taste-contract";
import { placeHref, PlaceIcon } from "./place-cards";
import styles from "./for-you.module.css";

type Translate = (key: CopyKey, params?: Record<string, string | number>) => string;

const RELATIVE_UNITS: [Intl.RelativeTimeFormatUnit, number][] = [
  ["year", 365 * 86400], ["month", 30 * 86400], ["day", 86400], ["hour", 3600], ["minute", 60],
];

function relativeTime(trainedAt: string, now: number, locale: Locale): string {
  const seconds = Math.max(0, (now - Date.parse(trainedAt)) / 1000);
  const [unit, size] = RELATIVE_UNITS.find(([, size]) => seconds >= size) ?? ["second", 1];
  return new Intl.RelativeTimeFormat(locale, { numeric: unit === "second" ? "auto" : "always" })
    .format(-Math.floor(seconds / size), unit);
}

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

function ProactiveToggle({ t }: { t: Translate }) {
  const [enabled, setEnabled] = useState<boolean | null>(null);
  const [saving, setSaving] = useState(false);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    getProactivePreference(controller.signal).then(
      value => { if (!controller.signal.aborted) setEnabled(value); },
      () => { if (!controller.signal.aborted) setFailed(true); },
    );
    return () => controller.abort();
  }, [attempt]);

  async function save(value: boolean) {
    setSaving(true);
    setFailed(false);
    try {
      setEnabled(await setProactivePreference(value));
    } catch {
      setFailed(true);
    } finally {
      setSaving(false);
    }
  }

  return (
    <div>
      <label className={styles.proactiveToggle}>
        <input type="checkbox" role="switch" checked={enabled ?? false} disabled={enabled === null || saving}
          onChange={event => void save(event.currentTarget.checked)} />
        {t("forYou.proactive")}
      </label>
      {failed && <p className={styles.caption} role="alert">
        {t(enabled === null ? "forYou.proactiveLoadError" : "forYou.proactiveSaveError")}
        {enabled === null && <> <button type="button" className="underline" onClick={() => {
          setFailed(false);
          setAttempt(attempt + 1);
        }}>{t("forYou.proactiveRetry")}</button></>}
      </p>}
    </div>
  );
}

export function TasteDrawer({ confidence, model, receivedAt, locale, saved, pending, onRemove, onCorrection, t, numbers }: {
  confidence: number | null;
  model?: LearnedModel | null;
  receivedAt: number;
  locale: Locale;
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
        <SlidersHorizontal className={styles.drawerIcon} size={18} strokeWidth={1.85} aria-hidden="true" />
        <span className={styles.drawerName}>{t("taste.title")}</span>
        <ChevronDown className={styles.drawerChevron} size={18} aria-hidden="true" />
        <span className={styles.confidence} title={t("forYou.confidenceHint")}>
          {t("forYou.confidence")}
          {value !== null && <>
            <progress max={100} value={value} aria-label={t("forYou.confidence")} />
            <span>{value}%</span>
          </>}
        </span>
        {model && <span className={styles.modelStatus}>{t("forYou.learnedModel", {
          samples: numbers.format(model.samples),
          time: relativeTime(model.trainedAt, receivedAt, locale),
        })}</span>}
      </summary>
      {opened && <div className={styles.drawerBody}>
        <p className={styles.caption}>{t("forYou.confidenceHint")}</p>
        <ProactiveToggle t={t} />
        <TasteProfile onCorrection={onCorrection} />
        <SavedList places={saved} pending={pending} onRemove={onRemove} t={t} numbers={numbers} />
      </div>}
    </details>
  );
}
