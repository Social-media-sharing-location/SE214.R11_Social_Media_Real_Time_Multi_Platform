import { useState } from "react";
import {
  canRemoveStop, removeStop, routeDistances, swapChoices, swapStop, type RouteStop, type Selection,
} from "@/lib/itinerary";
import type { ChatbotItinerary } from "@/lib/chatbot-contract";
import { StartLocationRow, VenueFacts, type ReviewTools } from "@/components/itineraries/itinerary-review";
import styles from "@/components/itineraries/itinerary.module.css";

const hasPlace = ({ placeId }: Selection) => placeId !== null;

export function ItineraryAdjust({ itinerary, selections, stops, onChange, ...tools }: ReviewTools & {
  itinerary: ChatbotItinerary;
  selections: Selection[];
  stops: RouteStop[];
  onChange: (selections: Selection[]) => void;
}) {
  const [expanded, setExpanded] = useState<number | null>(null);
  const { t, numbers } = tools;
  const first = stops.findIndex(stop => stop.venue !== null);
  const { legs } = routeDistances(stops, itinerary.startsNearUser);

  return <ol className={styles.stopList}>
    {itinerary.startsNearUser && <StartLocationRow t={t} />}
    {selections.map((selection, position) => {
      const { index } = selection;
      const { activity, time, venue } = stops[position];
      const choices = swapChoices(itinerary, selections, selection);
      const open = expanded === index;
      const leg = legs[position];
      return <li key={index}><div className={styles.stop}>
        <strong>{time && <><time dateTime={time}>{time}</time>{" · "}</>}{activity}</strong>
        {itinerary.stops[index].suggested && <span className={styles.tag}>{t("itinerary.suggested")}</span>}
        <VenueFacts venue={venue} {...tools} />
        {itinerary.startsNearUser && position === first && leg !== null && <p className={styles.meta}>
          {t("itinerary.fromUser", { km: numbers.format(leg) })}
        </p>}
        <div className={styles.actions}>
          {!!choices.length && <button type="button" className={styles.button} aria-expanded={open}
            onClick={() => setExpanded(open ? null : index)}>{t("itinerary.swap")}</button>}
          {canRemoveStop(selections, position, hasPlace) && <button type="button" className={styles.button}
            onClick={() => onChange(removeStop(selections, position, hasPlace))}>{t("itinerary.remove")}</button>}
        </div>
        {open && <ul className={styles.choices}>
          {choices.map(choice => <li key={choice.placeId}>
            <button type="button" className={styles.button} onClick={event => {
              event.currentTarget.closest("ol > li")?.querySelector<HTMLButtonElement>("[aria-expanded]")?.focus();
              onChange(swapStop(itinerary, selections, index, choice.placeId));
              setExpanded(null);
            }}>{choice.name}{choice.address && ` · ${choice.address}`}</button>
          </li>)}
        </ul>}
      </div></li>;
    })}
  </ol>;
}
