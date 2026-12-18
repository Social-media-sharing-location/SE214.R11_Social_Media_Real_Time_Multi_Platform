/* Lock the write, report its result, and unlock for the next action. */

import { useRef, useState } from "react";
import type { CopyKey } from "@/lib/i18n";
import { itineraryError } from "@/lib/itinerary-api";

export function useItineraryAction() {
  const writing = useRef(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<CopyKey | null>(null);

  async function run(action: "save" | "delete", execute: () => Promise<void>) {
    // Lock synchronously so a second click cannot send a POST before React disables the button.
    if (writing.current) return;
    writing.current = true;
    setBusy(true);
    setNotice(action === "save" ? "itinerary.saving" : null);
    try {
      await execute();
      setNotice(action === "save" ? "itinerary.saved" : "itinerary.deleted");
    } catch (error) {
      setNotice(itineraryError(error, action));
    } finally {
      writing.current = false;
      setBusy(false);
    }
  }

  return { busy, notice, setNotice, run };
}
