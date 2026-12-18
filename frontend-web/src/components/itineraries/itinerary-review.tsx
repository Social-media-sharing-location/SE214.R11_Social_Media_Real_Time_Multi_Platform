import Link from "next/link";
import { placeMapsLink, routeDistances, routeMapsLink, type RouteStop, type Venue } from "@/lib/itinerary";
import type { resolveLocaleTools } from "@/lib/i18n";
import { categoryDisplayName } from "@/lib/place-contract";
import { priceLevelDisplayLabel } from "@/lib/place-filter-contract";
import styles from "./itinerary.module.css";

export type ReviewTools = Pick<ReturnType<typeof resolveLocaleTools>, "locale" | "t"> & { numbers: Intl.NumberFormat };

export function VenueFacts({ venue, locale, t, numbers }: ReviewTools & { venue: Venue | null }) {
  if (!venue) return <p className={styles.meta}>{t("itinerary.noPlace")}</p>;
  const details = [
    venue.categoryId && categoryDisplayName(venue.categoryId, locale),
    venue.priceLevel && priceLevelDisplayLabel(venue.priceLevel, locale),
    venue.rating !== null && `${t("assistant.rating")} ${numbers.format(venue.rating)}/5`,
  ].filter(Boolean);
  return <div className={styles.venue}>
    {venue.available === false
      ? <strong>{venue.name}</strong>
      : <Link className={styles.link} href={`/places/${venue.placeId}`}>{venue.name}</Link>}
    {venue.available !== true && <p className={styles.meta}>
      {t(venue.available === false ? "itinerary.closed" : "itinerary.unknown")}
    </p>}
    {venue.address && <p>{venue.address}</p>}
    {!!details.length && <p className={styles.meta}>{details.join(" · ")}</p>}
  </div>;
}

function MapsLink({ href, label }: { href: string; label: string }) {
  return <a className={styles.link} href={href} target="_blank" rel="noopener noreferrer">{label}</a>;
}

export function StartLocationRow({ t }: Pick<ReviewTools, "t">) {
  return <li><div className={styles.stop}><strong>{t("itinerary.userLocation")}</strong></div></li>;
}

export function ItineraryReview({ stops, startsNearUser = false, saved = false, ...tools }: ReviewTools & {
  stops: RouteStop[];
  startsNearUser?: boolean;
  saved?: boolean;
}) {
  const { t, numbers } = tools;
  const { legs, total } = routeDistances(stops, startsNearUser);
  const routeLink = routeMapsLink(stops, startsNearUser);
  const first = stops.findIndex(stop => stop.venue !== null);
  const totalKey = startsNearUser ? (saved ? "itinerary.betweenStops" : "itinerary.approxTotal") : "itinerary.total";

  return <div className={styles.stack}>
    <ol className={styles.stopList}>
      {startsNearUser && <StartLocationRow t={t} />}
      {stops.map(({ activity, time, venue }, index) => {
        const href = venue && placeMapsLink(venue);
        const leg = legs[index];
        return <li key={venue?.placeId ?? `missing-${index}`}>
          <div className={styles.stop}>
            <strong>{time && <><time dateTime={time}>{time}</time>{" · "}</>}{activity}</strong>
            <VenueFacts venue={venue} {...tools} />
            {leg !== null && <p className={styles.meta}>
              {t(startsNearUser && index === first ? "itinerary.fromUser" : "itinerary.leg", { km: numbers.format(leg) })}
            </p>}
            {href && <MapsLink href={href} label={t("itinerary.placeMaps")} />}
          </div>
        </li>;
      })}
    </ol>
    {total !== null && <strong>{t(totalKey, { km: numbers.format(total) })}</strong>}
    {routeLink && <div><MapsLink href={routeLink} label={t("itinerary.routeMaps")} /></div>}
    <p className={styles.meta}>{t("itinerary.hours")}</p>
  </div>;
}
