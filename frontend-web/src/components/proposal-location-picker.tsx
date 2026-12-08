"use client";

import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  createProposalLocationPicker,
  type PickerStatus,
  type ProposalPoint,
} from "@/lib/proposal-location-picker";
import type { Locale } from "@/lib/i18n";

export type { ProposalPoint } from "@/lib/proposal-location-picker";

export function ProposalLocationPicker({
  value,
  onChange,
  disabled = false,
  locale = "en",
  onStatusChange,
}: {
  value: ProposalPoint | null;
  onChange: (point: ProposalPoint) => void;
  disabled?: boolean;
  locale?: Locale;
  onStatusChange?: (status: PickerStatus) => void;
}) {
  const isVi = locale === "vi";
  const mapElement = useRef<HTMLDivElement>(null);
  const statusElement = useRef<HTMLParagraphElement>(null);
  const picker = useRef<ReturnType<typeof createProposalLocationPicker> | null>(null);
  const latest = useRef({ value, onChange, disabled, onStatusChange });
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<PickerStatus>({ phase: "loading", message: "Loading map…" });
  const descriptionId = useId();

  useLayoutEffect(() => {
    latest.current = { value, onChange, disabled, onStatusChange };
    picker.current?.setValue(value);
  }, [value, onChange, disabled, onStatusChange]);

  useEffect(() => {
    if (!mapElement.current) return;
    const apiKey = (process.env.NEXT_PUBLIC_GOOGLE_MAPS_API_KEY ?? "").trim();
    const hasInjectedGoogleMaps =
      typeof window !== "undefined" &&
      Boolean((window as { google?: { maps?: { importLibrary?: unknown } } }).google?.maps?.importLibrary);
    if (!apiKey && !hasInjectedGoogleMaps && typeof window !== "undefined") {
      let cancelled = false;
      let osmPicker: {
        setValue(v: ProposalPoint | null): void;
        placeAtCenter(): void;
        dispose(): void;
      } | null = null;
      void import("@/lib/osm-leaflet-map").then(({ createOsmLocationPicker }) => {
        if (cancelled || !mapElement.current) return;
        osmPicker = createOsmLocationPicker({
          element: mapElement.current,
          value: latest.current.value,
          locale: isVi ? "vi" : "en",
          onChange: point => {
            if (!latest.current.disabled) latest.current.onChange(point);
          },
          onStatus: next => {
            setStatus(next);
            latest.current.onStatusChange?.(next);
          },
        });
        picker.current = {
          ready: Promise.resolve(),
          setValue: v => osmPicker?.setValue(v),
          placeAtCenter: () => osmPicker?.placeAtCenter(),
          dispose: () => osmPicker?.dispose(),
        };
      });
      return () => {
        cancelled = true;
        osmPicker?.dispose();
        osmPicker = null;
        picker.current = null;
      };
    }

    const session = createProposalLocationPicker({
      element: mapElement.current,
      value: latest.current.value,
      onChange: point => {
        if (!latest.current.disabled) latest.current.onChange(point);
      },
      onStatus: next => {
        setStatus(next);
        latest.current.onStatusChange?.(next);
      },
      apiKey,
      mapId: process.env.NEXT_PUBLIC_GOOGLE_MAPS_MAP_ID || "DEMO_MAP_ID",
    });
    picker.current = session;
    return () => {
      session.dispose();
      picker.current = null;
    };
  }, [attempt, isVi]);

  return (
    <section className="space-y-3 rounded-2xl border border-border bg-secondary/20 p-3.5" aria-label={isVi ? "Chọn vị trí đề xuất" : "Proposal location picker"}>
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
        className={disabled ? "h-80 w-full rounded-xl border pointer-events-none opacity-60" : "h-80 w-full rounded-xl border"}
        role="region"
        aria-label={isVi ? "Bản đồ chọn vị trí đề xuất" : "Proposal location map"}
        aria-describedby={descriptionId}
        aria-busy={status.phase === "loading"}
        inert={disabled || undefined}
        hidden={status.phase === "error"}
      />
      <div className="flex flex-wrap gap-2">
        <Button
          type="button"
          variant="outline"
          className="rounded-full"
          disabled={disabled || status.phase !== "ready"}
          onClick={() => {
            if (!disabled) picker.current?.placeAtCenter();
          }}
        >
          {isVi ? "Đặt ghim ở tâm bản đồ" : "Place pin at map center"}
        </Button>
        {status.phase === "error" && status.retryable && (
          <Button
            type="button"
            variant="outline"
            className="rounded-full"
            disabled={disabled}
            onClick={() => {
              if (disabled) return;
              statusElement.current?.focus();
              setAttempt(current => current + 1);
            }}
          >
            {isVi ? "Thử tải lại bản đồ" : "Retry map"}
          </Button>
        )}
      </div>
      <p
        role="status"
        className={value ? "rounded-xl border border-border bg-background px-3 py-2 text-sm font-medium tabular-nums" : "text-sm text-muted-foreground"}
      >
        {value
          ? `${isVi ? "Ghim đã chọn: " : "Selected pin: "}${value.latitude}, ${value.longitude}`
          : isVi
            ? "Chưa chọn ghim. Bạn vẫn có thể nhập địa chỉ đường."
            : "No pin selected yet. You can still use a street address."}
      </p>
    </section>
  );
}
