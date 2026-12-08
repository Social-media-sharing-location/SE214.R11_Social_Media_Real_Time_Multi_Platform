import Link from "next/link";
import { useState } from "react";
import type { ChatbotItinerary } from "@/lib/chatbot-contract";
import type { resolveLocaleTools } from "@/lib/i18n";
import styles from "./assistant.module.css";

export function ItineraryCard({ itinerary, t, numbers }: {
  itinerary: ChatbotItinerary;
  t: ReturnType<typeof resolveLocaleTools>["t"];
  numbers: Intl.NumberFormat;
}) {
  const [selected, setSelected] = useState<ChatbotItinerary | null>(null);
  const { alternative } = itinerary;
  const showShortest = selected === itinerary && !!alternative;
  const order = showShortest ? alternative : itinerary;
  let found = 0;

  return <section className={styles.itinerary} aria-label={t("assistant.itinerary")}>
    {alternative && <div className={styles.routeOptions} role="group" aria-label={t("assistant.routeOrder")}>
      <button type="button" className={styles.secondary} aria-pressed={!showShortest} onClick={() => setSelected(null)}>
        {t("assistant.originalOrder", { km: numbers.format(itinerary.totalKm) })}
      </button>
      <button type="button" className={styles.secondary} aria-pressed={showShortest} onClick={() => setSelected(itinerary)}>
        {t("assistant.shortestOrder", { km: numbers.format(alternative.totalKm) })}
      </button>
    </div>}
    <ol className={styles.itineraryStops}>
      {order.stops.map((stop, index) => {
        // Missing stops have no leg. Connect successive found stops across any gaps.
        const leg = stop.place ? order.legKm[found++ - 1] : undefined;
        return <li key={index}>
          <strong>{stop.activity}</strong>
          {stop.place
            ? <Link href={stop.place.link}>{stop.place.name}</Link>
            : <span className={styles.meta}>{t("assistant.noPlaceFound")}</span>}
          {leg !== undefined && <span className={styles.meta}>
            {t("assistant.legDistance", { km: numbers.format(leg) })}
          </span>}
        </li>;
      })}
    </ol>
    <div className={styles.itineraryFooter}>
      <strong>{t("assistant.totalDistance", { km: numbers.format(order.totalKm) })}</strong>
      {order.mapsUrl && <a className={styles.send} href={order.mapsUrl} target="_blank" rel="noopener noreferrer">
        {t("assistant.openMaps")}
      </a>}
    </div>
  </section>;
}
