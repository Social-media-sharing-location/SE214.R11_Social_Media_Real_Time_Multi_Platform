/* Check the session, load the itinerary, then review, edit, or confirm deletion. */

"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { LoadingPanel } from "@/components/outings/outing-shared";
import { useSocial } from "@/components/social-provider";
import { resolveLocaleTools } from "@/lib/i18n";
import { itineraryApi } from "@/lib/itinerary-api";
import { isItineraryId, itineraryInput, savedStops, type RouteStop } from "@/lib/itinerary";
import { ApiError } from "@/lib/api-client";
import { ItineraryReview } from "./itinerary-review";
import { SavedItineraryEditor } from "./saved-itinerary-editor";
import { useItineraryAction } from "./use-itinerary-action";
import { useSavedItinerary } from "./use-saved-itinerary";
import styles from "./itinerary.module.css";

type EditDraft = { title: string; stops: RouteStop[] };

export function SavedItineraryDetail({ id }: { id: string }) {
  const social = useSocial();
  if (!social.session) return null;
  return <SavedItineraryContent key={`${social.session.accountId}/${id}`} id={id} {...resolveLocaleTools(social)} />;
}

function SavedItineraryContent({ id, t, locale }: ReturnType<typeof resolveLocaleTools> & { id: string }) {
  const router = useRouter();
  const load = useCallback(async (signal: AbortSignal) => {
    if (!isItineraryId(id)) throw new ApiError("ITINERARY_NOT_FOUND", 404);
    return itineraryApi.get(id, signal);
  }, [id]);
  const { data, setData, error, retry } = useSavedItinerary(load);
  const { busy, notice, setNotice, run } = useItineraryAction();
  const [draft, setDraft] = useState<EditDraft | null>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const editing = draft !== null;
  const previous = useRef(editing);
  const tools = { t, locale, numbers: new Intl.NumberFormat(locale, { maximumFractionDigits: 1 }) };

  useEffect(() => {
    if (previous.current !== editing) heading.current?.focus();
    previous.current = editing;
  }, [editing]);

  function save() {
    if (!data || !draft) return;
    const body = itineraryInput(draft.title, data.areaName, draft.stops, data.startsNearUser);
    if (!body) {
      setNotice("itinerary.invalid");
      return;
    }
    void run("save", async () => {
      setData(await itineraryApi.save(body, id));
      setDraft(null);
    });
  }

  return <section className={styles.page} aria-labelledby="itinerary-detail">
    <div><Link className={styles.link} href="/itineraries">{t("itinerary.library")}</Link></div>
    <header>
      <h1 id="itinerary-detail" tabIndex={-1} ref={heading}>
        {editing ? t("itinerary.editHeading") : data?.title ?? t("itinerary.detail")}
      </h1>
      {data && <p className={styles.meta}>{data.areaName}</p>}
    </header>
    {error && <div className={styles.panel}>
      <p role="alert">{t(error)}</p>
      <div><button type="button" className={styles.button} onClick={retry}>{t("shell.retry")}</button></div>
    </div>}
    {!data && !error && <LoadingPanel label={t("itinerary.load")} />}
    <p className={styles.feedback} aria-live="polite">{notice && t(notice)}</p>
    {data && <div className={styles.panel}>
      {draft ? <SavedItineraryEditor {...draft} {...tools} startsNearUser={data.startsNearUser} busy={busy}
        onTitle={title => setDraft({ ...draft, title })} onStops={stops => setDraft({ ...draft, stops })}
        onSave={save} onCancel={() => { setDraft(null); setNotice(null); }} /> : <>
        <ItineraryReview stops={savedStops(data)} startsNearUser={data.startsNearUser} saved {...tools} />
        <div className={styles.actions}>
          <button type="button" className={styles.primary} disabled={busy} onClick={() => {
            setNotice(null);
            setDraft({ title: data.title, stops: savedStops(data) });
          }}>{t("itinerary.edit")}</button>
          <button type="button" className={styles.button} disabled={busy} onClick={() => {
            if (!window.confirm(t("itinerary.confirmDelete", { title: data.title }))) return;
            void run("delete", async () => {
              await itineraryApi.remove(id);
              router.replace("/itineraries");
            });
          }}>{t("itinerary.delete")}</button>
        </div>
      </>}
    </div>}
  </section>;
}
