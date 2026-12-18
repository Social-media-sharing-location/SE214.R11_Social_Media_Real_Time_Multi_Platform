import { canRemoveStop, moveStop, removeStop, type RouteStop } from "@/lib/itinerary";
import { StartLocationRow, VenueFacts, type ReviewTools } from "./itinerary-review";
import styles from "./itinerary.module.css";

const hasVenue = (stop: RouteStop) => stop.venue !== null;

export function SavedItineraryEditor({ stops, title, startsNearUser, busy, onTitle, onStops, onSave, onCancel, ...tools }: ReviewTools & {
  stops: RouteStop[];
  title: string;
  startsNearUser?: boolean;
  busy: boolean;
  onTitle: (title: string) => void;
  onStops: (stops: RouteStop[]) => void;
  onSave: () => void;
  onCancel: () => void;
}) {
  const { t } = tools;
  return <form className={styles.stack} onSubmit={event => {
    event.preventDefault();
    onSave();
  }}>
    <label className={styles.field}>{t("itinerary.title")}
      <input required maxLength={120} value={title} disabled={busy} onChange={event => onTitle(event.target.value)} />
    </label>
    <ol className={styles.stopList}>
      {startsNearUser && <StartLocationRow t={t} />}
      {stops.map((stop, index) => {
        const name = stop.venue?.name ?? stop.activity;
        return <li key={stop.venue?.placeId ?? index}><div className={styles.stop}>
          <strong>{stop.activity}</strong>
          <VenueFacts venue={stop.venue} {...tools} />
          <label className={styles.field}>{t("itinerary.stopTime", { name })}
            <input type="time" value={stop.time ?? ""} disabled={busy} onChange={event => {
              const time = event.target.value || null;
              onStops(stops.map((row, position) => position === index ? { ...row, time } : row));
            }} />
          </label>
          <div className={styles.actions}>
            <button type="button" className={styles.button} aria-label={t("itinerary.moveUp", { name })}
              disabled={busy || index === 0} onClick={() => onStops(moveStop(stops, index, -1))}>{t("itinerary.up")}</button>
            <button type="button" className={styles.button} aria-label={t("itinerary.moveDown", { name })}
              disabled={busy || index === stops.length - 1}
              onClick={() => onStops(moveStop(stops, index, 1))}>{t("itinerary.down")}</button>
            <button type="button" className={styles.button} disabled={busy || !canRemoveStop(stops, index, hasVenue)}
              onClick={() => onStops(removeStop(stops, index, hasVenue))}>{t("itinerary.remove")}</button>
          </div>
        </div></li>;
      })}
    </ol>
    <div className={styles.actions}>
      <button type="button" className={styles.button} disabled={busy} onClick={onCancel}>{t("post.cancel")}</button>
      <button type="submit" className={styles.primary} disabled={busy}>{t("settings.save")}</button>
    </div>
  </form>;
}
