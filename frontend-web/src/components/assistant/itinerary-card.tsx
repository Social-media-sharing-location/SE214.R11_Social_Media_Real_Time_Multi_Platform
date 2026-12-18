/* Choose a route, adjust its stops, review the draft, then save or reopen it. */

import Link from "next/link";
import { useEffect, useId, useRef } from "react";
import type { ChatbotItinerary } from "@/lib/chatbot-contract";
import { itineraryApi } from "@/lib/itinerary-api";
import {
  itineraryInput, routeDistances, routeMapsLink, selectedStops, selectOption, type CardDraft,
} from "@/lib/itinerary";
import { ItineraryReview, StartLocationRow, type ReviewTools } from "@/components/itineraries/itinerary-review";
import { useItineraryAction } from "@/components/itineraries/use-itinerary-action";
import styles from "@/components/itineraries/itinerary.module.css";
import { ItineraryAdjust } from "./itinerary-adjust";

const steps = ["choose", "adjust", "review", "saved"] as const;
const initialDraft: CardDraft = { step: "choose", selections: [] };

export function ItineraryCard({ itinerary, draft = initialDraft, onDraft, ...tools }: ReviewTools & {
  itinerary: ChatbotItinerary;
  draft?: CardDraft;
  onDraft: (draft: CardDraft) => void;
}) {
  const { t, numbers } = tools;
  const { busy, notice, setNotice, run } = useItineraryAction();
  const headingId = useId();
  const heading = useRef<HTMLHeadingElement>(null);
  const previousStep = useRef(draft.step);
  const { step, selections, savedId } = draft;
  const { startsNearUser } = itinerary;
  const title = draft.title ?? Array.from(t("itinerary.defaultTitle", { areaName: itinerary.areaName })).slice(0, 120).join("");
  const stops = selectedStops(itinerary, selections);
  const distance = routeDistances(stops, startsNearUser).total;
  const body = itineraryInput(title, itinerary.areaName, stops, startsNearUser);

  useEffect(() => {
    if (previousStep.current !== step) heading.current?.focus();
    previousStep.current = step;
  }, [step]);

  if (!itinerary.options.length) return null;

  function go(next: CardDraft["step"]) {
    setNotice(null);
    onDraft({ ...draft, step: next });
  }

  function save() {
    if (!body) {
      setNotice("itinerary.invalid");
      return;
    }
    void run("save", async () => {
      const saved = await (savedId ? itineraryApi.saveAgain(body, savedId) : itineraryApi.save(body));
      onDraft({ ...draft, title: saved.title, step: "saved", savedId: saved.id });
    });
  }

  async function copy() {
    const lines = [title, ...(startsNearUser ? [t("itinerary.userLocation")] : []), ...stops.map(({ activity, time, venue }) =>
      [time, activity, venue?.name, venue?.address].filter(Boolean).join(" · "))];
    const routeLink = routeMapsLink(stops, startsNearUser);
    if (routeLink) lines.push(routeLink);
    try {
      await navigator.clipboard.writeText(lines.join("\n"));
      setNotice("itinerary.copied");
    } catch {
      setNotice("itinerary.copyError");
    }
  }

  return <section className={styles.card} aria-labelledby={headingId}>
    <ol className={styles.steps} aria-label={t("itinerary.steps")}>
      {steps.filter(name => name !== "saved" || savedId).map(name =>
        <li key={name} aria-current={name === step ? "step" : undefined}>{t(`itinerary.${name}`)}</li>)}
    </ol>
    <h2 id={headingId} tabIndex={-1} ref={heading}>{t(`itinerary.${step}`)}</h2>
    {step === "choose" && <ul className={styles.options}>
      {itinerary.options.map(option => {
        const selection = selectOption(option);
        const route = selectedStops(itinerary, selection);
        const { total: km, legs } = routeDistances(route, startsNearUser);
        const first = route.findIndex(stop => stop.venue !== null);
        return <li key={option.kind} className={styles.option}>
          <strong>{t(`itinerary.${option.kind}`)}</strong>
          {km !== null && <p className={styles.meta}>
            {t(startsNearUser ? "itinerary.approxDistance" : "itinerary.distance", { km: numbers.format(km) })}
          </p>}
          {startsNearUser ? <ol className={styles.stopList}>
            <StartLocationRow t={t} />
            {route.map(({ venue }, index) => venue && <li key={venue.placeId}>
              {venue.name}
              {index === first && legs[index] !== null && <p className={styles.meta}>
                {t("itinerary.fromUser", { km: numbers.format(legs[index]) })}
              </p>}
            </li>)}
          </ol> : <p>{route.flatMap(stop => stop.venue ? [stop.venue.name] : []).join(" → ")}</p>}
          <button type="button" className={styles.primary}
            aria-label={`${t("itinerary.pick")} · ${t(`itinerary.${option.kind}`)}`}
            onClick={() => onDraft({ ...draft, step: "adjust", selections: selection })}>{t("itinerary.pick")}</button>
        </li>;
      })}
    </ul>}
    {step === "adjust" && <>
      <ItineraryAdjust itinerary={itinerary} selections={selections} stops={stops}
        onChange={next => onDraft({ ...draft, selections: next })} {...tools} />
      {distance !== null && <strong aria-live="polite">
        {t(startsNearUser ? "itinerary.approxTotal" : "itinerary.total", { km: numbers.format(distance) })}
      </strong>}
      <div className={styles.actions}>
        <button type="button" className={styles.button} onClick={() => go("choose")}>{t("itinerary.back")}</button>
        <button type="button" className={styles.primary} onClick={() => go("review")}>{t("itinerary.review")}</button>
      </div>
    </>}
    {step === "review" && <>
      <label className={styles.field}>{t("itinerary.title")}
        <input value={title} maxLength={120} disabled={busy}
          onChange={event => onDraft({ ...draft, title: event.target.value })} />
      </label>
      <ItineraryReview stops={stops} startsNearUser={startsNearUser} {...tools} />
      <div className={styles.actions}>
        <button type="button" className={styles.button} disabled={busy} onClick={() => go("adjust")}>{t("itinerary.edit")}</button>
        <button type="button" className={styles.button} disabled={busy} onClick={() => void copy()}>{t("itinerary.copy")}</button>
        <button type="button" className={styles.primary} disabled={busy} onClick={save}>{t("itinerary.save")}</button>
      </div>
    </>}
    {step === "saved" && savedId && <div className={styles.actions}>
      <Link className={styles.primary} href={`/itineraries/${savedId}`}>{t("itinerary.savedLink")}</Link>
      <button type="button" className={styles.button} onClick={() => go("adjust")}>{t("itinerary.edit")}</button>
    </div>}
    <div className={styles.feedback} aria-live="polite">{notice && t(notice)}</div>
  </section>;
}
