/* Check the session, load saved routes, then open or confirm deletion. */

"use client";

import Link from "next/link";
import { useSocial } from "@/components/social-provider";
import { LoadingPanel } from "@/components/outings/outing-shared";
import { resolveLocaleTools } from "@/lib/i18n";
import { itineraryApi } from "@/lib/itinerary-api";
import { useItineraryAction } from "./use-itinerary-action";
import { useSavedItinerary } from "./use-saved-itinerary";
import styles from "./itinerary.module.css";

export function SavedItineraries() {
  const social = useSocial();
  if (!social.session) return null;
  return <SavedItinerariesContent key={social.session.accountId} {...resolveLocaleTools(social)} />;
}

function SavedItinerariesContent({ t, locale }: ReturnType<typeof resolveLocaleTools>) {
  const { data, setData, error, retry } = useSavedItinerary(itineraryApi.list);
  const { busy, notice, run } = useItineraryAction();
  const date = new Intl.DateTimeFormat(locale, { dateStyle: "medium" });

  return <section className={styles.page} aria-labelledby="itinerary-library">
    <h1 id="itinerary-library">{t("itinerary.library")}</h1>
    {error && <div className={styles.panel}>
      <p role="alert">{t(error)}</p>
      <div><button type="button" className={styles.button} onClick={retry}>{t("shell.retry")}</button></div>
    </div>}
    {!data && !error && <LoadingPanel label={t("itinerary.load")} />}
    <p className={styles.feedback} aria-live="polite">{notice && t(notice)}</p>
    {data?.length === 0 && <div className={styles.panel}>
      <p>{t("itinerary.empty")}</p>
      <div><Link className={styles.link} href="/assistant">{t("itinerary.start")}</Link></div>
    </div>}
    {!!data?.length && <ul className={styles.options}>
      {data.map(item => <li key={item.id} className={styles.panel}>
        <h2>{item.title}</h2>
        <p className={styles.meta}>{item.areaName} · <time dateTime={item.createdAt}>{date.format(new Date(item.createdAt))}</time></p>
        <p>{item.stops.map(stop => stop.name).join(" → ")}</p>
        <div className={styles.actions}>
          <Link className={styles.primary} href={`/itineraries/${item.id}`}
            aria-label={`${t("itinerary.open")} · ${item.title}`}>{t("itinerary.open")}</Link>
          <button type="button" className={styles.button} disabled={busy}
            aria-label={`${t("itinerary.delete")} · ${item.title}`} onClick={() => {
              if (!window.confirm(t("itinerary.confirmDelete", { title: item.title }))) return;
              void run("delete", async () => {
                await itineraryApi.remove(item.id);
                setData(current => current?.filter(row => row.id !== item.id) ?? null);
              });
            }}>{t("itinerary.delete")}</button>
        </div>
      </li>)}
    </ul>}
  </section>;
}
