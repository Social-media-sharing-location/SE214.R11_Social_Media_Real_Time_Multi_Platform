"use client";

import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  createLeafletLocationPicker,
  type GeoPoint,
  type MapStatus,
} from "@/lib/leaflet-map";
import type { Locale } from "@/lib/i18n";

export type ProposalPoint = GeoPoint;
export type PickerStatus = MapStatus;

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
  const picker = useRef<ReturnType<typeof createLeafletLocationPicker> | null>(null);
  const latest = useRef({ value, onChange, disabled, locale, onStatusChange });
  const lastCoords = useRef<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [status, setStatus] = useState<PickerStatus>({
    phase: "loading",
    message: isVi ? "Đang tải bản đồ…" : "Loading map…",
  });
  const descriptionId = useId();
  const coordsKey = value ? `${value.latitude},${value.longitude}` : null;

  useLayoutEffect(() => {
    latest.current = { value, onChange, disabled, locale, onStatusChange };
    picker.current?.setDisabled(disabled);
    if (lastCoords.current !== coordsKey) {
      lastCoords.current = coordsKey;
      picker.current?.setValue(value);
    }
  }, [value, coordsKey, onChange, disabled, locale, onStatusChange]);

  useEffect(() => {
    if (!mapElement.current) return;
    const session = createLeafletLocationPicker({
      element: mapElement.current,
      value: latest.current.value,
      disabled: latest.current.disabled,
      locale: latest.current.locale,
      onChange: point => {
        if (!latest.current.disabled) latest.current.onChange(point);
      },
      onStatus: next => {
        setStatus(next);
        latest.current.onStatusChange?.(next);
      },
    });
    picker.current = session;
    return () => {
      session.dispose();
      picker.current = null;
    };
  }, [attempt, locale]);

  return (
    <section
      className="space-y-3 rounded-2xl border p-3.5"
      style={{
        borderColor: "var(--border-subtle)",
        backgroundColor: "var(--surface-raised)",
      }}
      aria-label={isVi ? "Chọn vị trí đề xuất" : "Proposal location picker"}
    >
      <p
        ref={statusElement}
        id={descriptionId}
        tabIndex={-1}
        role={status.phase === "error" ? "alert" : "status"}
        className={
          status.phase === "error"
            ? "m-0 text-sm text-destructive"
            : "m-0 text-sm text-muted-foreground"
        }
      >
        {status.message}
      </p>
      <div
        className="relative isolate z-0 overflow-hidden rounded-xl border"
        style={{
          borderColor: "var(--border-subtle)",
          backgroundColor: "var(--map-land)",
        }}
        hidden={status.phase === "error"}
      >
        <div
          data-testid="proposal-map-canvas"
          data-map-ready={status.phase === "ready" ? "true" : "false"}
          data-map-lat={value ? String(value.latitude) : undefined}
          data-map-lng={value ? String(value.longitude) : undefined}
          data-map-draggable={disabled ? "false" : "true"}
          className={
            disabled
              ? "h-80 w-full pointer-events-none opacity-60"
              : "h-80 w-full cursor-crosshair"
          }
          role="region"
          aria-label={isVi ? "Bản đồ chọn vị trí đề xuất" : "Proposal location map"}
          aria-describedby={descriptionId}
          aria-busy={status.phase === "loading"}
          inert={disabled || undefined}
        >
          <div ref={mapElement} className="vs-leaflet-map h-full w-full" />
        </div>
        {status.phase === "loading" && (
          <div
            aria-hidden="true"
            data-testid="proposal-picker-skeleton"
            className="pointer-events-none absolute inset-0 flex items-center justify-center animate-pulse motion-reduce:animate-none"
            style={{ backgroundColor: "var(--map-land)" }}
          >
            <span
              className="h-9 w-9 rounded-full border-2"
              style={{
                borderColor: "var(--border-accent)",
                backgroundColor: "var(--accent-soft)",
              }}
            />
          </div>
        )}
      </div>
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
        className={
          value
            ? "m-0 rounded-xl border border-border bg-background px-3 py-2 text-sm font-medium tabular-nums"
            : "m-0 text-sm text-muted-foreground"
        }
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
