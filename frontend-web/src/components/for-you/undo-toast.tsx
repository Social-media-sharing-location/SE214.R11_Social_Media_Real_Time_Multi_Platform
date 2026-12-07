import { Undo2 } from "lucide-react";
import type { CopyKey } from "@/lib/i18n";
import styles from "./for-you.module.css";

export function UndoToast({ t, undo, pending }: { t: (key: CopyKey) => string; undo: () => void; pending: boolean }) {
  return (
    <div className={styles.toast}>
      <span role="status">{t("forYou.hidden")}</span>
      <span aria-hidden="true">·</span>
      <button type="button" onClick={undo} disabled={pending}>
        <Undo2 size={16} aria-hidden="true" />{t("forYou.undo")}
      </button>
    </div>
  );
}
