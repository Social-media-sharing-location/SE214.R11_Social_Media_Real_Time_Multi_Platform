"use client";

import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  createProposalLocationPicker,
  type PickerStatus,
  type ProposalPoint,
} from "@/lib/proposal-location-picker";

export type { ProposalPoint } from "@/lib/proposal-location-picker";

export function ProposalLocationPicker({
  value,
  onChange,
  disabled = false,
}: {
  value: ProposalPoint | null;
  onChange: (point: ProposalPoint) => void;
  disabled?: boolean;
}) {
  const mapElement = useRef<HTMLDivElement>(null);
  const statusElement = useRef<HTMLParagraphElement>(null);
  const picker = useRef<ReturnType<typeof createProposalLocationPicker> | null>(null);
  const latest = useRef({ value, onChange, disabled });
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<PickerStatus>({ phase: "loading", message: "Loading map…" });
  const descriptionId = useId();

  useLayoutEffect(() => {
    latest.current = { value, onChange, disabled };
    picker.current?.setValue(value);
  }, [value, onChange, disabled]);

  useEffect(() => {
    if (!mapElement.current) return;
    const session = createProposalLocationPicker({
      element: mapElement.current,
      value: latest.current.value,
      onChange: point => {
        if (!latest.current.disabled) latest.current.onChange(point);
      },
      onStatus: setStatus,
      apiKey: process.env.NEXT_PUBLIC_GOOGLE_MAPS_API_KEY ?? "",
      mapId: process.env.NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID || "DEMO_MAP_ID",
    });
    picker.current = session;
    return () => {
      session.dispose();
      picker.current = null;
    };
  }, [attempt]);

  return (
    <section className="space-y-3 rounded-lg border border-border bg-secondary/20 p-3" aria-label="Proposal location picker">
      <p
        ref={statusElement}
        id={descriptionId}
        tabIndex={-1}
        role={status.phase === "error" ? "alert" : "status"}
        className={status.phase === "error" ? "text-sm text-destructive" : "text-sm text-muted-foreground"}
      >
        {status.message}
      </p>
      <div
        ref={mapElement}
        className={disabled ? "h-80 w-full rounded-md border pointer-events-none opacity-60" : "h-80 w-full rounded-md border"}
        role="region"
        aria-label="Proposal location map"
        aria-describedby={descriptionId}
        aria-busy={status.phase === "loading"}
        inert={disabled || undefined}
        hidden={status.phase === "error"}
      />
      <div className="flex flex-wrap gap-2">
        <Button
          type="button"
          variant="outline"
          disabled={disabled || status.phase !== "ready"}
          onClick={() => {
            if (!disabled) picker.current?.placeAtCenter();
          }}
        >
          Place pin at map center
        </Button>
        {status.phase === "error" && status.retryable && (
          <Button
            type="button"
            variant="outline"
            disabled={disabled}
            onClick={() => {
              if (disabled) return;
              statusElement.current?.focus();
              setAttempt(current => current + 1);
            }}
          >
            Retry map
          </Button>
        )}
      </div>
      <p
        role="status"
        className={value ? "rounded-md border border-border bg-background px-3 py-2 text-sm font-medium" : "text-sm text-muted-foreground"}
      >
        {value
          ? "Selected pin: " + value.latitude + ", " + value.longitude
          : "No pin selected yet. You can still use a street address."}
      </p>
    </section>
  );
}
