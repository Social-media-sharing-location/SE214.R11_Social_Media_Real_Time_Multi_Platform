import { Armchair, BookOpen, Heart, LocateFixed, Zap } from "lucide-react";
import type { CopyKey } from "@/lib/i18n";
import type { Intent } from "@/lib/recommendation-contract";
import styles from "./for-you.module.css";

const OPTIONS = [
  ["study", "forYou.intent.study", BookOpen],
  ["date", "forYou.intent.date", Heart],
  ["quick", "forYou.intent.quick", Zap],
  ["chill", "forYou.intent.chill", Armchair],
] as const;

export function IntentChips({ t, intent, onSelect, onLocate, locating }: {
  t: (key: CopyKey) => string;
  intent: Intent | undefined;
  onSelect: (intent: Intent) => void;
  onLocate: () => void;
  locating: boolean;
}) {
  return (
    <div className={styles.intents}>
      <p id="for-you-intent-label">{t("forYou.intent")}</p>
      <div className={styles.chips} role="group" aria-labelledby="for-you-intent-label">
        {OPTIONS.map(([value, key, Icon]) => (
          <button key={value} type="button" aria-pressed={intent === value} onClick={() => onSelect(value)}>
            <Icon size={15} aria-hidden="true" />{t(key)}
          </button>
        ))}
      </div>
      <button className={styles.textAction} type="button" onClick={onLocate} disabled={locating}>
        <LocateFixed size={15} aria-hidden="true" />{t(locating ? "forYou.locating" : "forYou.location")}
      </button>
    </div>
  );
}
