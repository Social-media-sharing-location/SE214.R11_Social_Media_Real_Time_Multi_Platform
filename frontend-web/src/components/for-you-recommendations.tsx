"use client";

import { resolveLocaleTools } from "@/lib/i18n";
import type { PlaceSummary } from "@/lib/recommendation-contract";
import { useSocial } from "@/components/social-provider";
import { IntentChips } from "./for-you/intent-chips";
import { HeroCard, PlaceCard, SurpriseCard } from "./for-you/place-cards";
import { TasteDrawer } from "./for-you/taste-drawer";
import { UndoToast } from "./for-you/undo-toast";
import { useForYou } from "./for-you/use-for-you";
import styles from "./for-you/for-you.module.css";

// Flow: intent and nearby controls fetch a ranked snapshot, then the hero and grid render its first cards.
// The collapsed taste drawer reuses the profile editor and shares saved state with every bookmark.
export function ForYouRecommendations() {
  const { t, locale } = resolveLocaleTools(useSocial());
  const data = useForYou(locale);
  const [hero, ...grid] = data.cards;
  const { surprise } = data;
  const surprisePosition = (data.state.result?.items.length ?? 0) + 1;
  const numbers = new Intl.NumberFormat(locale, { maximumFractionDigits: 1 });

  function bookmark(place: PlaceSummary, position: number) {
    return {
      saved: data.saved?.some(row => row.placeId === place.placeId) ?? false,
      disabled: data.saved === null || data.savePending.has(place.placeId),
      toggle: () => void data.toggleSaved(place, position),
    };
  }

  return (
    <section className={styles.page} aria-labelledby="for-you-title">
      <header><h1 id="for-you-title">{t("forYou.title")}</h1></header>
      <IntentChips t={t} intent={data.intent} onSelect={data.selectIntent} onLocate={data.prioritizeNearby}
        locating={data.locationStatus === "locating"} />
      {data.locationStatus === "error" && <p role="alert">{t("forYou.locationError")}</p>}
      {data.state.status === "loading" && <p role="status">{t("forYou.loading")}</p>}
      {data.state.status === "error" && (
        <p role="alert">{t("forYou.error")}{" "}
          <button type="button" className={styles.textAction} onClick={data.refresh}>{t("shell.retry")}</button>
        </p>
      )}
      {data.state.result && !hero && !surprise && <p role="status">{t("forYou.empty")}</p>}
      {hero && <HeroCard key={hero.item.placeId} item={hero.item} t={t} numbers={numbers}
        bookmark={bookmark(hero.item, hero.position)} hidePending={data.hidePending}
        onHide={() => void data.hide(hero.item.placeId, hero.position)}
        onVisit={() => data.track(hero.item.placeId, hero.position, "click")} />}
      {(grid.length > 0 || surprise) && (
        <div className={styles.grid}>
          {grid.map(({ item, position }) => <PlaceCard key={item.placeId} item={item} t={t} numbers={numbers}
            bookmark={bookmark(item, position)} onVisit={() => data.track(item.placeId, position, "click")} />)}
          {surprise && <SurpriseCard key={surprise.placeId} item={surprise} t={t} numbers={numbers}
            bookmark={bookmark(surprise, surprisePosition)}
            onReveal={() => data.track(surprise.placeId, surprisePosition, "impression")}
            onVisit={() => data.track(surprise.placeId, surprisePosition, "click")} />}
        </div>
      )}
      {data.savedError && <p role="alert">{t(data.saved === null ? "forYou.savedError" : "forYou.saveError")}{" "}
        {data.saved === null && <button type="button" className={styles.textAction} onClick={data.retrySaved}>{t("shell.retry")}</button>}
      </p>}
      <TasteDrawer confidence={data.state.result?.profileConfidence ?? null}
        model={data.state.result?.learnedModel} receivedAt={data.state.status === "ready" ? data.state.receivedAt : 0}
        locale={locale}
        saved={data.saved} pending={data.savePending} onRemove={place => void data.toggleSaved(place)}
        onCorrection={data.refresh} t={t} numbers={numbers} />
      {data.hideError && <p role="alert">{t(data.hideError === "undo" ? "forYou.undoError" : "forYou.dismissError")}</p>}
      {data.undoTarget && <UndoToast t={t} undo={() => void data.undo()} pending={data.hidePending} />}
    </section>
  );
}
