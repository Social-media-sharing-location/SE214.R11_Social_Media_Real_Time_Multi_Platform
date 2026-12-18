/* Presentation · message composer · submit a draft or stop the active turn. */

import { Send, Square } from "lucide-react";
import { useState, type RefObject } from "react";
import { flushSync } from "react-dom";
import { DiscoveryPanel } from "@/components/discovery/discovery-panel";
import type { resolveLocaleTools } from "@/lib/i18n";
import styles from "./assistant.module.css";

type Props = {
  t: ReturnType<typeof resolveLocaleTools>["t"];
  draft: string;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  streaming: boolean;
  onDraft: (value: string) => void;
  onSend: () => void;
  onStop: () => void;
};

export function Composer({ t, draft, inputRef, streaming, onDraft, onSend, onStop }: Props) {
  const [compact, setCompact] = useState(false);
  function ask(message: string) {
    if (streaming) return;
    // Use the same submit path as typed questions, preserving any unfinished draft.
    flushSync(() => onDraft(message));
    inputRef.current?.form?.requestSubmit();
    if (draft) onDraft(draft);
  }
  return (
    <>
    <DiscoveryPanel busy={streaming} compact={compact || streaming} onAsk={ask} />
    <form className={styles.composer} onSubmit={event => {
      event.preventDefault();
      if (!streaming && draft.trim()) {
        setCompact(true);
        onSend();
      }
    }}>
      <div className={styles.composeRow}>
        <textarea ref={inputRef} value={draft} rows={2}
          aria-label={t("assistant.inputLabel")} aria-describedby="assistant-footnote"
          placeholder={t("assistant.placeholder")} onChange={event => onDraft(event.currentTarget.value)}
          onKeyDown={event => {
            // Enter can commit an IME candidate or, with Shift, add a newline.
            if (event.key !== "Enter" || event.shiftKey || event.nativeEvent.isComposing) return;
            event.preventDefault();
            event.currentTarget.form?.requestSubmit();
          }} />
        {streaming ? (
          <button className={styles.secondary} type="button" onClick={onStop}>
            <Square size={15} aria-hidden="true" />{t("assistant.stop")}
          </button>
        ) : (
          <button className={styles.send} type="submit" disabled={!draft.trim()}>
            <Send size={15} aria-hidden="true" />{t("assistant.send")}
          </button>
        )}
      </div>
      <p id="assistant-footnote" className={styles.footnote}>{t("assistant.footnote")}</p>
    </form>
    </>
  );
}
