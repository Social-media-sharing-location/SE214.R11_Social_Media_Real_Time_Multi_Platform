"use client";

import { useEffect, useRef, useState, type ChangeEvent, type FormEvent } from "react";
import { ApiError, SessionChangedError, api } from "@/lib/api-client";
import { Button } from "@/components/ui/button";
import { ProposalLocationPicker, type ProposalPoint } from "@/components/proposal-location-picker";
import { useSocial } from "@/components/social-provider";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import {
  PROPOSAL_CATEGORIES,
  isValidCoordinatePair,
  matchesCreatedProposal,
  parseProposalView,
  parseUploadResponse,
  type CreateProposalBody,
  type ProposalView,
} from "@/lib/proposal-contract";
import { rememberPendingProposal } from "@/lib/place-post-contract";

type UploadedMedia = { id: string; url: string };
type FrozenProposalRequest = { key: string; body: CreateProposalBody };
const imageTypes = ["image/jpeg", "image/png", "image/gif", "image/webp"];
const pendingStorageKey = (accountId: string) => `vibesocial.proposal.pending.${accountId}`;

function getSessionStorage(): Storage | undefined {
  try {
    return typeof window === "undefined" ? undefined : window.sessionStorage;
  } catch {
    return undefined;
  }
}

function currentAccountId(): string | undefined {
  if (typeof api.getSession !== "function") return undefined;
  const accountId = api.getSession()?.accountId;
  return typeof accountId === "string" && accountId.trim() ? accountId : undefined;
}

function parseFrozenRequest(raw: string | null): FrozenProposalRequest | null {
  if (!raw) return null;
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
    const { key, body } = parsed as { key?: unknown; body?: unknown };
    if (typeof key !== "string" || key.trim().length === 0 || key.length > 128) return null;
    if (!body || typeof body !== "object" || Array.isArray(body)) return null;
    const { name, primaryCategoryId, imageIds, address, latitude, longitude } = body as Record<string, unknown>;
    if (typeof name !== "string" || !name.trim() || name.trim().length > 255) return null;
    if (typeof primaryCategoryId !== "string" || !PROPOSAL_CATEGORIES.some(item => item.id === primaryCategoryId)) return null;
    if (
      !Array.isArray(imageIds) ||
      imageIds.length < 1 ||
      imageIds.length > 20 ||
      !imageIds.every(id => typeof id === "string" && id.trim().length > 0) ||
      new Set(imageIds).size !== imageIds.length
    ) {
      return null;
    }
    if (address !== undefined && (typeof address !== "string" || !address.trim())) return null;
    const hasLat = latitude !== undefined;
    const hasLon = longitude !== undefined;
    if (hasLat !== hasLon) return null;
    if (hasLat && !isValidCoordinatePair(latitude, longitude)) return null;
    if (address === undefined && !hasLat) return null;
    const normalizedBody: CreateProposalBody = {
      name: name.trim(),
      primaryCategoryId,
      imageIds: [...imageIds],
      ...(address !== undefined ? { address: address.trim() } : {}),
      ...(hasLat ? { latitude: latitude as number, longitude: longitude as number } : {}),
    };
    return { key, body: normalizedBody };
  } catch {
    return null;
  }
}

function savePendingRequest(accountId: string | undefined, frozen: FrozenProposalRequest) {
  if (!accountId) return;
  try {
    getSessionStorage()?.setItem(pendingStorageKey(accountId), JSON.stringify(frozen));
  } catch { /* Memory pendingRequest still protects the active page when storage is unavailable. */ }
}

function clearPendingRequest(accountId: string | undefined) {
  if (!accountId) return;
  try {
    getSessionStorage()?.removeItem(pendingStorageKey(accountId));
  } catch { /* Best-effort cleanup. */ }
}

async function isActualImage(file: File) {
  if (!imageTypes.includes(file.type) || file.size === 0 || file.size > 10 * 1024 * 1024) return false;
  const bytes = new Uint8Array(await file.slice(0, 12).arrayBuffer());
  const signature = file.type === "image/png" ? bytes.length >= 8 && [137, 80, 78, 71, 13, 10, 26, 10].every((value, index) => bytes[index] === value)
    : file.type === "image/jpeg" ? bytes.length >= 3 && bytes[0] === 255 && bytes[1] === 216 && bytes[2] === 255
    : file.type === "image/gif" ? bytes.length >= 6 && ["GIF87a", "GIF89a"].includes(String.fromCharCode(...bytes.slice(0, 6)))
    : bytes.length >= 12 && String.fromCharCode(...bytes.slice(0, 4)) === "RIFF" && String.fromCharCode(...bytes.slice(8, 12)) === "WEBP";
  if (!signature) return false;
  const bitmap = await createImageBitmap(file);
  try { return bitmap.width > 0 && bitmap.height > 0; }
  finally { bitmap.close(); }
}

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    const tools = resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void });
    return { locale: tools.locale, t: tools.t };
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) => (typeof translate === "function" ? translate(DEFAULT_LOCALE, key, params) : String(key)),
  };
}

export function PlaceProposalForm() {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const isEn = locale === "en";
  const [name, setName] = useState("");
  const [primaryCategoryId, setPrimaryCategoryId] = useState("");
  const [address, setAddress] = useState("");
  const [coordinates, setCoordinates] = useState<ProposalPoint | null>(null);
  const [pickerOpen, setPickerOpen] = useState(true);
  const [file, setFile] = useState<File | null>(null);
  const [uploadedMedia, setUploadedMedia] = useState<UploadedMedia | null>(null);
  const [previewUrl, setPreviewUrl] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const imageInput = useRef<HTMLInputElement>(null);
  const requestId = useRef<string | null>(null);
  const lastRejectedBody = useRef<string | null>(null);
  const pendingRequest = useRef<FrozenProposalRequest | null>(null);
  const latestCoordinates = useRef<ProposalPoint | null>(null);
  const imageVersion = useRef(0);
  const imageValidating = useRef(false);
  const submitting = useRef(false);
  const alive = useRef(true);
  const objectUrl = useRef("");
  const pickerWrapperRef = useRef<HTMLDivElement>(null);
  const [pickerStatus, setPickerStatus] = useState<"loading" | "ready" | "unconfigured" | "error">("loading");

  useEffect(() => {
    const container = pickerWrapperRef.current;
    if (!pickerOpen || !container || typeof MutationObserver !== "function") return;
    let active = true;
    const syncPickerStatus = () => {
      if (!active) return;
      const region = container.querySelector('[role="region"]');
      const alertEl = container.querySelector('[role="alert"]');
      if (region && !region.hasAttribute("hidden") && region.getAttribute("aria-busy") === "false") {
        setPickerStatus("ready");
        return;
      }
      if (alertEl) {
        const message = alertEl.textContent || "";
        if (message.includes("not configured") || message.includes("chưa được cấu hình")) {
          setPickerStatus("unconfigured");
        } else {
          setPickerStatus("error");
        }
        return;
      }
      setPickerStatus("loading");
    };
    void Promise.resolve().then(syncPickerStatus);
    const observer = new MutationObserver(syncPickerStatus);
    observer.observe(container, { childList: true, subtree: true, attributes: true, characterData: true });
    return () => {
      active = false;
      observer.disconnect();
    };
  }, [pickerOpen]);

  function selectPoint(point: ProposalPoint | null) {
    if (submitting.current || pendingRequest.current) return;
    latestCoordinates.current = point;
    setCoordinates(point);
  }

  const isEnRef = useRef(isEn);
  useEffect(() => {
    isEnRef.current = isEn;
  }, [isEn]);

  useEffect(() => {
    alive.current = true;
    let active = true;
    void Promise.resolve().then(() => {
      if (!active || !alive.current || submitting.current || pendingRequest.current) return;
      const accountId = currentAccountId();
      const storage = getSessionStorage();
      if (!accountId || !storage) return;
      const raw = storage.getItem(pendingStorageKey(accountId));
      const restored = parseFrozenRequest(raw);
      if (restored) {
        pendingRequest.current = restored;
        requestId.current = restored.key;
        latestCoordinates.current =
          restored.body.latitude !== undefined && restored.body.longitude !== undefined
            ? { latitude: restored.body.latitude, longitude: restored.body.longitude }
            : null;
        setName(restored.body.name);
        setPrimaryCategoryId(restored.body.primaryCategoryId);
        setAddress(restored.body.address ?? "");
        setCoordinates(latestCoordinates.current);
        setUploadedMedia({ id: restored.body.imageIds[0], url: "" });
        setUncertain(true);
        setError(
          isEnRef.current
            ? "Submission result is uncertain. Your draft is preserved; retry with the same request key."
            : "Kết quả gửi chưa xác định. Bản nháp đã được giữ lại; hãy thử gửi lại với cùng khóa yêu cầu.",
        );
      } else if (raw !== null) {
        clearPendingRequest(accountId);
      }
    });
    return () => {
      active = false;
      alive.current = false;
      URL.revokeObjectURL(objectUrl.current);
    };
  }, []);

  function previewImage(selected: File | null) {
    URL.revokeObjectURL(objectUrl.current);
    objectUrl.current = selected ? URL.createObjectURL(selected) : "";
    setPreviewUrl(objectUrl.current);
  }

  async function selectImage(event: ChangeEvent<HTMLInputElement>) {
    if (submitting.current || pendingRequest.current) return;
    const input = event.currentTarget, selected = input.files?.[0] ?? null;
    const version = ++imageVersion.current;
    const epoch = api.getVersion();
    imageValidating.current = !!selected;
    requestId.current = null;
    lastRejectedBody.current = null;
    setError(""); setNotice(""); setUploadedMedia(null); setFile(null); previewImage(null);
    if (!selected) return;
    let valid = false;
    try { valid = await isActualImage(selected); } catch { /* Unreadable files are rejected like invalid images. */ }
    if (!alive.current || version !== imageVersion.current || api.getVersion() !== epoch) return;
    imageValidating.current = false;
    if (!valid) {
      input.value = "";
      setError(
        isEn
          ? "Select a valid JPEG, PNG, GIF, or WebP image up to 10 MB."
          : "Chọn ảnh JPEG, PNG, GIF hoặc WebP hợp lệ tối đa 10 MB.",
      );
      return;
    }
    setFile(selected);
    previewImage(selected);
  }

  function clearDraft(proposal: ProposalView, accountId: string | undefined) {
    pendingRequest.current = null;
    lastRejectedBody.current = null;
    clearPendingRequest(accountId);
    // Cache the PENDING proposal so the SHARE/REVIEW composer can pick it immediately.
    if (accountId) rememberPendingProposal(accountId, proposal, getSessionStorage());
    setName(""); setPrimaryCategoryId(""); setAddress(""); setCoordinates(null); latestCoordinates.current = null;
    setFile(null); setUploadedMedia(null); setUncertain(false); requestId.current = null;
    previewImage(null);
    if (imageInput.current) imageInput.current.value = "";
    setError("");
    setNotice(isEn ? "Proposal submitted and confirmed by the server." : "Đã gửi đề xuất và máy chủ đã xác nhận.");
    return proposal;
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting.current) return;
    const existingFrozen = pendingRequest.current;
    if (!existingFrozen) {
      if (imageValidating.current) {
        setError(
          isEn
            ? "Validating image. Please submit again once the image is ready."
            : "Đang kiểm tra ảnh. Vui lòng gửi lại khi ảnh sẵn sàng.",
        );
        return;
      }
      const point = latestCoordinates.current;
      const placeName = name.trim(), placeCategory = primaryCategoryId.trim(), placeAddress = address.trim();
      setError(""); setNotice("");
      if (!placeName || !placeCategory || !PROPOSAL_CATEGORIES.some(item => item.id === placeCategory)) {
        setError(isEn ? "Enter a place name and category." : "Vui lòng nhập tên địa điểm và danh mục.");
        return;
      }
      if (file && imageInput.current?.files?.[0] !== file) {
        setError(
          isEn
            ? "The selected image changed. Check the image and submit again."
            : "Ảnh đã chọn vừa thay đổi. Kiểm tra lại ảnh rồi gửi lại.",
        );
        return;
      }
      if (!file && !uploadedMedia) {
        setError(isEn ? "Select a place image before submitting." : "Vui lòng chọn ảnh địa điểm trước khi gửi.");
        return;
      }
      if (!placeAddress && !point) {
        setError(
          isEn
            ? "Enter a street address or select a map pin."
            : "Vui lòng nhập địa chỉ đường hoặc chọn ghim trên bản đồ.",
        );
        return;
      }
    } else {
      setError(""); setNotice("");
    }

    submitting.current = true; setBusy(true);
    const epoch = api.getVersion();
    const accountId = currentAccountId();
    const current = () => alive.current && api.getVersion() === epoch;
    let creating = false;
    let activeRequest: FrozenProposalRequest | null = existingFrozen;
    try {
      if (!activeRequest) {
        const point = latestCoordinates.current;
        const placeName = name.trim(), placeCategory = primaryCategoryId.trim(), placeAddress = address.trim();
        let media = uploadedMedia;
        if (!media && file) {
          const form = new FormData();
          form.append("file", file);
          form.append("purpose", "POST");
          const rawMedia = await api.request<unknown>("/api/media/upload", { method: "POST", body: form });
          if (!current()) return;
          const parsedMedia = parseUploadResponse(rawMedia);
          if (!parsedMedia) throw new Error("Invalid image upload response.");
          media = parsedMedia;
          setUploadedMedia(media);
        }
        if (!media) throw new Error("Uploaded image was not found. Please select the image again.");

        const body: CreateProposalBody = {
          name: placeName,
          primaryCategoryId: placeCategory,
          imageIds: [media.id],
          ...(placeAddress ? { address: placeAddress } : {}),
          ...(point ? { latitude: point.latitude, longitude: point.longitude } : {}),
        };
        const serializedBody = JSON.stringify(body);
        if (lastRejectedBody.current !== null && lastRejectedBody.current !== serializedBody) {
          requestId.current = null;
          lastRejectedBody.current = null;
        }
        const key = requestId.current ?? (requestId.current = window.crypto.randomUUID());
        activeRequest = { key, body };
        pendingRequest.current = activeRequest;
        savePendingRequest(accountId, activeRequest);
      }

      creating = true;
      const rawProposal = await api.request<unknown>("/api/place-proposals", {
        method: "POST",
        headers: { "Idempotency-Key": activeRequest.key },
        body: activeRequest.body,
      });
      if (!current()) {
        pendingRequest.current = existingFrozen;
        return;
      }
      const proposal = parseProposalView(rawProposal);
      if (!proposal || !matchesCreatedProposal(proposal, activeRequest.body)) {
        throw new Error("Invalid proposal creation response.");
      }
      clearDraft(proposal, accountId);
    } catch (cause) {
      if (!current() || cause instanceof SessionChangedError) {
        pendingRequest.current = existingFrozen;
        return;
      }
      if (
        creating &&
        cause instanceof ApiError &&
        cause.status >= 400 &&
        cause.status < 500 &&
        cause.status !== 408 &&
        cause.status !== 409 &&
        cause.status !== 429
      ) {
        pendingRequest.current = null;
        clearPendingRequest(accountId);
        lastRejectedBody.current = activeRequest ? JSON.stringify(activeRequest.body) : null;
        setUncertain(false);
        setError(cause.message);
      } else if (creating) {
        setUncertain(true);
        if (cause instanceof ApiError && cause.status === 409) {
          setError("Request key was already used with different data; your draft is preserved to avoid duplicate submission.");
        } else {
          setError("Submission result is uncertain. Your draft is preserved; retry with the same request key.");
        }
      } else {
        setError(cause instanceof Error ? cause.message : "Unable to submit proposal. Please try again.");
      }
    } finally {
      if (current()) {
        submitting.current = false;
        setBusy(false);
      }
    }
  }

  return (
    <section className="bento-shell mx-auto w-full max-w-3xl" aria-labelledby="proposal-heading">
      <div className="bento-core space-y-5 p-5 sm:p-6">
        <header className="space-y-1.5">
          <h2 id="proposal-heading" className="sr-only">
            {isEn ? "Suggest a place" : t("proposals.pageTitle")}
          </h2>
          <p className="page-intro !mb-1">
            {isEn
              ? "Share a place with a photo and either a map pin or a street address."
              : "Chia sẻ một địa điểm với hình ảnh cùng ghim bản đồ hoặc địa chỉ đường."}
          </p>
          <p className="text-xs text-muted-foreground m-0">
            {isEn
              ? "Proposal form submits to the SE214-22 Place Proposal API with Idempotency-Key protection."
              : "Biểu mẫu gửi đến API Đề xuất địa điểm SE214-22 với cơ chế bảo vệ Idempotency-Key."}
          </p>
        </header>
        <form data-form="place-proposal" className="space-y-5" onSubmit={submit}>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="proposal-image" className="!my-0 !block !font-medium">
              {isEn ? "Place image *" : "Ảnh địa điểm *"}
            </label>
            <input
              ref={imageInput}
              id="proposal-image"
              name="image"
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              aria-label={t("proposals.imageLabel")}
              aria-invalid={error ? true : undefined}
              aria-describedby={error ? "proposal-form-error" : undefined}
              className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground file:mr-3 file:rounded-full file:border-0 file:bg-secondary file:px-3.5 file:py-1.5 file:text-xs file:font-semibold file:text-foreground hover:file:bg-secondary/80 cursor-pointer"
              onChange={event => void selectImage(event)}
              disabled={busy || uncertain}
            />
            {previewUrl && <img src={previewUrl} alt={t("proposals.imageAlt")} className="max-h-64 max-w-full self-start rounded-2xl object-cover border border-border" />}
            {!previewUrl && uploadedMedia && (
              <p data-preserved-media={uploadedMedia.id} className="text-sm text-muted-foreground">
                {isEn ? `Uploaded image preserved (${uploadedMedia.id}).` : `Đã giữ ảnh tải lên (${uploadedMedia.id}).`}
              </p>
            )}
          </div>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="proposal-name" className="!my-0 !block !font-medium">
              {isEn ? "Place name *" : `${t("proposals.nameLabel")} *`}
            </label>
            <input id="proposal-name" name="name" aria-label={t("proposals.nameLabel")} aria-invalid={error ? true : undefined} aria-describedby={error ? "proposal-form-error" : undefined} className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-[var(--accent)]/30" value={name} onChange={event => { if (!submitting.current && !pendingRequest.current) setName(event.target.value); }} disabled={busy || uncertain} />
          </div>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="proposal-category" className="!my-0 !block !font-medium">
              {isEn ? "Category *" : `${t("proposals.categoryLabel")} *`}
            </label>
            <select id="proposal-category" name="primaryCategoryId" aria-label={t("proposals.categoryLabel")} aria-invalid={error ? true : undefined} aria-describedby={error ? "proposal-form-error" : undefined} className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-[var(--accent)]/30" value={primaryCategoryId} onChange={event => { if (!submitting.current && !pendingRequest.current) setPrimaryCategoryId(event.target.value); }} disabled={busy || uncertain}>
              <option value="">{isEn ? "Select a category" : "Chọn danh mục"}</option>
              {PROPOSAL_CATEGORIES.map(item => (
                <option key={item.id} value={item.id}>{item.label}</option>
              ))}
            </select>
          </div>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="proposal-address" className="!my-0 !block !font-medium">
              {isEn ? "Address (required if no map pin is selected)" : "Địa chỉ (bắt buộc nếu chưa chọn ghim bản đồ)"}
            </label>
            <input id="proposal-address" name="address" aria-label={t("proposals.addressLabel")} aria-invalid={error ? true : undefined} aria-describedby={error ? "proposal-form-error" : undefined} className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-[var(--accent)]/30" value={address} onChange={event => { if (!submitting.current && !pendingRequest.current) setAddress(event.target.value); }} disabled={busy || uncertain} />
          </div>
          <div className="flex flex-wrap gap-2">
            <Button type="button" variant="outline" className="rounded-full" data-action="toggle-proposal-map" aria-expanded={pickerOpen} aria-controls="proposal-location" onClick={() => setPickerOpen(open => !open)} disabled={busy || uncertain}>
              {pickerOpen ? (isEn ? "Hide map" : "Ẩn bản đồ") : (isEn ? "Show map" : "Hiện bản đồ")}
            </Button>
            {coordinates && (
              <Button type="button" variant="outline" className="rounded-full" data-action="remove-proposal-pin" onClick={() => selectPoint(null)} disabled={busy || uncertain}>
                {isEn ? "Remove pin" : "Bỏ ghim"}
              </Button>
            )}
          </div>
          <div
            id="proposal-location"
            ref={pickerWrapperRef}
            data-selected-location={coordinates ? "true" : "false"}
            data-picker-status={pickerOpen ? pickerStatus : "closed"}
            className={
              pickerOpen
                ? [
                    "space-y-3",
                    "[&_section]:!border-[var(--border-subtle)] [&_section]:!bg-[var(--surface-subtle)]",
                    pickerStatus === "error"
                      ? "[&_[role='alert']]:!text-[var(--danger)]"
                      : !isEn && pickerStatus === "unconfigured"
                        ? "[&_[role='alert']]:sr-only"
                        : "[&_[role='alert']]:!text-[var(--text-sub)]",
                  ].join(" ")
                : undefined
            }
          >
            {pickerOpen && pickerStatus === "unconfigured" && (
              <div
                className="relative overflow-hidden rounded-2xl border p-4"
                style={{
                  background: "radial-gradient(circle at 82% 22%, rgba(13, 148, 136, 0.14), transparent 55%), var(--surface-subtle)",
                  borderColor: "var(--border-subtle)",
                }}
              >
                <svg
                  aria-hidden="true"
                  viewBox="0 0 420 120"
                  className="pointer-events-none absolute inset-0 h-full w-full opacity-35"
                >
                  <path d="M0 30 H420 M0 65 H420 M0 98 H420 M70 0 V120 M170 0 V120 M280 0 V120 M360 0 V120" stroke="var(--map-grid)" strokeWidth="1" />
                  <path d="M-10 88 C 80 72, 165 104, 260 66 S 365 40, 430 58" fill="none" stroke="var(--map-water-deep)" strokeWidth="8" strokeLinecap="round" opacity="0.55" />
                  <circle cx="245" cy="64" r="6" fill="var(--accent)" />
                  <circle cx="245" cy="64" r="14" fill="var(--accent)" opacity="0.2" />
                </svg>
                <div className="relative flex flex-wrap items-center justify-between gap-2">
                  <span
                    className="inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-[11px] font-semibold"
                    style={{
                      backgroundColor: "var(--surface-card)",
                      borderColor: "var(--border-subtle)",
                      color: "var(--text-sub)",
                    }}
                  >
                    <span className="h-1.5 w-1.5 rounded-full" style={{ backgroundColor: "var(--accent)" }} />
                    {isEn ? "Saigon Map · Offline Preview" : "Bản đồ Sài Gòn · Chế độ địa chỉ"}
                  </span>
                  <span className="text-xs font-medium" style={{ color: "var(--text-sub)" }}>
                    {isEn
                      ? "Street address fallback active"
                      : "Google Maps chưa được cấu hình · Dùng địa chỉ đường ở trên"}
                  </span>
                </div>
              </div>
            )}
            {pickerOpen && <ProposalLocationPicker value={coordinates} onChange={selectPoint} disabled={busy || uncertain} locale={locale} />}
            {!pickerOpen && coordinates && (
              <p className="rounded-xl border border-border bg-background px-3 py-2 text-sm font-medium tabular-nums">
                {isEn ? "Selected pin:" : "Ghim đã chọn:"} {coordinates.latitude}, {coordinates.longitude}
              </p>
            )}
          </div>
          {error && <p id="proposal-form-error" role="alert" className="rounded-xl border border-destructive/25 bg-destructive/10 px-3.5 py-2.5 text-sm text-destructive">{error}</p>}
          {uncertain && (
            <p role="status" className="rounded-xl border border-border bg-secondary/50 px-3.5 py-2.5 text-sm text-muted-foreground">
              {isEn ? "Draft is temporarily locked to replay the same request key." : "Bản nháp đang tạm khóa để gửi lại cùng khóa yêu cầu."}
            </p>
          )}
          {notice && <p role="status" className="rounded-xl border border-border bg-secondary/50 px-3.5 py-2.5 text-sm font-medium">{notice}</p>}
          <Button
            type="submit"
            className="rounded-full px-5 font-semibold disabled:opacity-50"
            style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
            data-action="submit-proposal"
            disabled={busy}
          >
            {busy
              ? (isEn ? "Sending…" : t("proposals.submitting"))
              : uncertain
                ? (isEn ? "Retry with same request key" : "Thử lại với cùng khóa yêu cầu")
                : (isEn ? "Submit proposal" : t("proposals.submit"))}
          </Button>
        </form>
      </div>
    </section>
  );
}
