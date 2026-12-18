"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { ApiError, api } from "@/lib/api-client";
import { Button } from "@/components/ui/button";
import { SecureImage } from "./secure-media";
import {
  isValidCoordinatePair,
  parseMediaMetadata,
  parseProposalView,
  type ApproveProposalBody,
  type ProposalMediaMetadata,
  type ProposalView,
} from "@/lib/proposal-contract";
import { useProposalAdminAccess } from "./proposal-admin-access";
import { useSocial } from "./social-provider";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";

const pathFor = (id: string) => `/api/place-proposals/${encodeURIComponent(id)}`;
const coordinatePattern = /^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/;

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

export function PlaceProposalAdmin() {
  const access = useProposalAdminAccess();
  const social = useSocial();
  const { locale } = safeLocale(social);
  const isEn = locale === "en";
  if (access.loading) {
    return (
      <div className="bento-shell mx-auto w-full max-w-5xl">
        <div className="bento-core p-6">
          <p role="status" className="text-sm text-muted-foreground">
            {isEn ? "Checking authenticated system roles…" : "Đang kiểm tra quyền quản trị hệ thống…"}
          </p>
        </div>
      </div>
    );
  }
  if (access.error) {
    return (
      <div className="bento-shell mx-auto w-full max-w-5xl">
        <div className="bento-core flex flex-col items-start gap-3 p-6">
          <p role="alert" className="text-sm text-destructive">{access.error}</p>
          <Button
            type="button"
            className="rounded-full px-5 disabled:opacity-50"
            style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
            onClick={access.retry}
          >
            {isEn ? "Retry role check" : "Thử kiểm tra lại"}
          </Button>
        </div>
      </div>
    );
  }
  if (!access.authorized) {
    return (
      <div className="bento-shell mx-auto w-full max-w-5xl">
        <div className="bento-core p-6">
          <p role="alert" className="text-sm text-destructive">
            {isEn ? "System ADMIN permission is required to review proposals." : "Cần quyền System ADMIN để duyệt đề xuất địa điểm."}
          </p>
        </div>
      </div>
    );
  }
  return <AdminProposalReview key={access.version} version={access.version} />;
}

export function AdminProposalReview({ version }: { version: number }) {
  const social = useSocial();
  const { locale, t } = safeLocale(social);
  const isEn = locale === "en";
  const [items, setItems] = useState<ProposalView[]>([]);
  const [proposalId, setProposalId] = useState("");
  const [proposal, setProposal] = useState<ProposalView | null>(null);
  const [mediaItems, setMediaItems] = useState<ProposalMediaMetadata[]>([]);
  const [mediaError, setMediaError] = useState("");
  const [location, setLocation] = useState({ address: "", latitude: "", longitude: "" });
  const [rejectionReason, setRejectionReason] = useState("");
  const [busy, setBusy] = useState(true);
  const [unresolved, setUnresolved] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const pending = useRef(false);
  const alive = useRef(true);
  const selected = useRef<ProposalView | null>(null);
  const latestLocation = useRef(location);
  const latestReason = useRef("");
  const uncertainId = useRef<string | null>(null);
  const mediaRequestSeq = useRef(0);
  const approvalIntent = useRef<{ signature: string; key: string } | null>(null);
  const rejectionIntent = useRef<{ signature: string; key: string } | null>(null);
  const current = () => alive.current && api.getVersion() === version;

  useEffect(() => {
    alive.current = true;
    let active = true;
    void api.request<unknown>("/api/place-proposals?page=0&size=20").then(data => {
      if (!Array.isArray(data)) throw new Error("Invalid pending proposal list.");
      const parsed = data.map(parseProposalView);
      if (parsed.some(item => item === null || item.status !== "PENDING")) {
        throw new Error("Invalid pending proposal list.");
      }
      if (active && api.getVersion() === version) setItems(parsed as ProposalView[]);
    }).catch(cause => {
      if (active && api.getVersion() === version) setError(cause instanceof Error ? cause.message : "Unable to load proposals.");
    }).finally(() => { if (active && api.getVersion() === version) setBusy(false); });
    return () => {
      active = false;
      alive.current = false;
    };
  }, [version]);

  async function read(id: string): Promise<ProposalView> {
    const raw = await api.request<unknown>(pathFor(id));
    const parsed = parseProposalView(raw);
    if (!parsed || parsed.id !== id) throw new Error("Invalid proposal detail response.");
    return parsed;
  }

  async function loadMedia(data: ProposalView) {
    const seq = ++mediaRequestSeq.current;
    setMediaItems([]);
    setMediaError("");
    const resolved: ProposalMediaMetadata[] = [];
    let failed = false;
    for (const mediaId of data.imageIds) {
      if (!current() || seq !== mediaRequestSeq.current) return;
      try {
        const raw = await api.request<unknown>(`/api/media/${encodeURIComponent(mediaId)}`);
        if (!current() || seq !== mediaRequestSeq.current) return;
        const parsed = parseMediaMetadata(raw, mediaId);
        if (!parsed) {
          failed = true;
          continue;
        }
        resolved.push(parsed);
      } catch {
        if (!current() || seq !== mediaRequestSeq.current) return;
        failed = true;
      }
    }
    if (!current() || seq !== mediaRequestSeq.current) return;
    setMediaItems(resolved);
    if (failed) setMediaError("Unable to load one or more proposal images.");
  }

  function show(data: ProposalView, prefill = false) {
    selected.current = data;
    setProposal(data);
    if (prefill) {
      const next = {
        address: data.address ?? "",
        latitude: data.latitude !== undefined ? String(data.latitude) : "",
        longitude: data.longitude !== undefined ? String(data.longitude) : "",
      };
      latestLocation.current = next;
      setLocation(next);
    }
    if (data.status === "APPROVED") {
      approvalIntent.current = null;
      rejectionIntent.current = null;
      setItems(values => values.filter(item => item.id !== data.id));
      setNotice(`APPROVED · Place ID: ${data.placeId}`);
    } else if (data.status === "REJECTED") {
      approvalIntent.current = null;
      rejectionIntent.current = null;
      setItems(values => values.filter(item => item.id !== data.id));
      setNotice("REJECTED confirmed.");
    }
  }

  async function open(id: string) {
    if (!current() || pending.current || uncertainId.current || !id.trim()) return;
    const trimmed = id.trim();
    pending.current = true; setBusy(true); setError(""); setNotice("");
    mediaRequestSeq.current++;
    approvalIntent.current = null;
    rejectionIntent.current = null;
    latestReason.current = "";
    setRejectionReason("");
    selected.current = null; setProposal(null); setMediaItems([]); setMediaError(""); setProposalId(trimmed);
    try {
      const data = await read(trimmed);
      if (current()) {
        show(data, true);
        void loadMedia(data);
      }
    } catch (cause) {
      if (current()) setError(cause instanceof Error ? cause.message : "Unable to load proposal.");
    } finally {
      if (current()) { pending.current = false; setBusy(false); }
    }
  }

  async function reconcile(id: string) {
    // Read-by-ID is authoritative. Never POST from this recovery action.
    try {
      const data = await read(id);
      if (!current()) return;
      show(data);
      uncertainId.current = null;
      setUnresolved(false);
      setError("");
      if (data.status === "PENDING") setNotice("PENDING confirmed. Review the proposal details and submit your decision to retry.");
    } catch (cause) {
      if (current()) setError(`Decision unresolved. Read the same ID before retrying. ${cause instanceof Error ? cause.message : "Read failed."}`);
    }
  }

  async function approve(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!current() || pending.current) return;
    if (uncertainId.current) {
      pending.current = true; setBusy(true);
      try { await reconcile(uncertainId.current); }
      finally { if (current()) { pending.current = false; setBusy(false); } }
      return;
    }
    const data = selected.current;
    if (!data || data.status !== "PENDING") return;
    const verifiedAddress = latestLocation.current.address.trim();
    const latitudeText = latestLocation.current.latitude.trim();
    const longitudeText = latestLocation.current.longitude.trim();
    const rawLatitude = Number(latitudeText);
    const rawLongitude = Number(longitudeText);
    const latitude = rawLatitude === 0 ? 0 : rawLatitude;
    const longitude = rawLongitude === 0 ? 0 : rawLongitude;
    setError(""); setNotice("");
    if (
      !verifiedAddress ||
      !coordinatePattern.test(latitudeText) ||
      !coordinatePattern.test(longitudeText) ||
      !isValidCoordinatePair(latitude, longitude)
    ) {
      setError("Enter a non-empty address and both latitude and longitude as finite numbers in [-90,90] and [-180,180].");
      return;
    }
    const signature = JSON.stringify([data.id, verifiedAddress, latitude, longitude]);
    if (approvalIntent.current?.signature !== signature) {
      approvalIntent.current = { signature, key: window.crypto.randomUUID() };
    }
    const idempotencyKey = approvalIntent.current.key;
    const body: ApproveProposalBody = {
      decision: "APPROVE",
      location: { address: verifiedAddress, latitude, longitude },
    };
    pending.current = true; setBusy(true);
    try {
      const rawResult = await api.request<unknown>(pathFor(data.id) + "/decision", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body,
      });
      const result = parseProposalView(rawResult);
      if (
        !result ||
        result.id !== data.id ||
        result.status !== "APPROVED" ||
        result.address !== verifiedAddress ||
        result.latitude !== latitude ||
        result.longitude !== longitude ||
        !result.placeId
      ) {
        throw new Error("Invalid approval response.");
      }
      if (current()) show(result);
    } catch (cause) {
      if (!current()) return;
      if (cause instanceof ApiError && cause.status >= 400 && cause.status < 500 && cause.status !== 409) {
        setError(cause.message);
      } else {
        uncertainId.current = data.id; setUnresolved(true);
        await reconcile(data.id);
      }
    } finally {
      if (current()) { pending.current = false; setBusy(false); }
    }
  }

  function edit(field: "address" | "latitude" | "longitude", value: string) {
    if (!current() || pending.current || uncertainId.current) return;
    latestLocation.current = { ...latestLocation.current, [field]: value };
    setLocation(latestLocation.current);
  }

  function editReason(value: string) {
    if (!current() || pending.current || uncertainId.current) return;
    latestReason.current = value;
    setRejectionReason(value);
  }

  async function rejectProposal() {
    if (!current() || pending.current) return;
    if (uncertainId.current) {
      pending.current = true; setBusy(true);
      try { await reconcile(uncertainId.current); }
      finally { if (current()) { pending.current = false; setBusy(false); } }
      return;
    }
    const data = selected.current;
    if (!data || data.status !== "PENDING") return;
    const trimmedReason = latestReason.current.trim();
    setError(""); setNotice("");
    if (!trimmedReason) {
      setError(
        isEn
          ? "Enter a rejection reason before rejecting this proposal."
          : "Vui lòng nhập lý do trước khi từ chối đề xuất này.",
      );
      return;
    }
    const signature = JSON.stringify([data.id, trimmedReason]);
    if (rejectionIntent.current?.signature !== signature) {
      rejectionIntent.current = { signature, key: window.crypto.randomUUID() };
    }
    const idempotencyKey = rejectionIntent.current.key;
    pending.current = true; setBusy(true);
    try {
      const rawResult = await api.request<unknown>(pathFor(data.id) + "/decision", {
        method: "POST",
        headers: { "Idempotency-Key": idempotencyKey },
        body: { decision: "REJECT", reason: trimmedReason },
      });
      const result = parseProposalView(rawResult);
      if (!result || result.id !== data.id || result.status !== "REJECTED") {
        throw new Error("Invalid rejection response.");
      }
      if (current()) show(result);
    } catch (cause) {
      if (!current()) return;
      if (cause instanceof ApiError && cause.status >= 400 && cause.status < 500 && cause.status !== 409) {
        setError(cause.message);
      } else {
        uncertainId.current = data.id; setUnresolved(true);
        await reconcile(data.id);
      }
    } finally {
      if (current()) { pending.current = false; setBusy(false); }
    }
  }

  const fieldLabel = (field: string): string => {
    const labels: Record<string, [string, string]> = {
      id: ["Mã đề xuất", "Proposal ID"],
      name: ["Tên địa điểm", "Place name"],
      primaryCategoryId: ["Danh mục chính", "Primary category"],
      address: ["Địa chỉ", "Address"],
      latitude: ["Vĩ độ", "Latitude"],
      longitude: ["Kinh độ", "Longitude"],
      status: ["Trạng thái", "Status"],
      placeId: ["Mã địa điểm", "Place ID"],
    };
    const pair = labels[field];
    return pair ? (isEn ? pair[1] : pair[0]) : field;
  };

  return <section className="bento-shell mx-auto w-full max-w-5xl" aria-labelledby="admin-proposal-heading">
    <div className="bento-core flex flex-col gap-6 p-5 sm:p-6">
      <header className="flex flex-col gap-2.5 border-b border-border pb-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="admin-proposal-heading" className="sr-only">
            {isEn ? "Review place proposals" : t("proposals.adminTitle")}
          </h2>
          <span
            className="rounded-full px-3 py-1 text-xs font-semibold"
            style={{ backgroundColor: "var(--accent-soft)", color: "var(--accent-ink)" }}
          >
            {t("proposals.adminBadge")}
          </span>
        </div>
        <p className="text-xs leading-relaxed text-muted-foreground">
          {isEn
            ? "Review submitted photos, address, and coordinates before approving or rejecting a place proposal."
            : "Kiểm tra ảnh minh họa, địa chỉ và tọa độ trước khi phê duyệt hoặc từ chối đề xuất địa điểm."}
        </p>
      </header>
      {busy && (
        <p role="status" className="text-xs font-medium text-muted-foreground">
          {isEn ? "Loading proposal data…" : "Đang tải dữ liệu đề xuất…"}
        </p>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        <div className="lg:col-span-5 flex flex-col gap-4 min-w-0">
          <h3 className="text-base font-bold tracking-tight text-foreground">
            {isEn ? "Pending proposals" : "Đề xuất chờ duyệt"}
          </h3>
          <ul className="space-y-1.5 list-none p-0 m-0">
            {items.map(item => (
              <li key={item.id} className="min-w-0">
                <Button
                  type="button"
                  variant={proposal?.id === item.id ? "secondary" : "ghost"}
                  aria-current={proposal?.id === item.id ? "true" : undefined}
                  className="h-auto w-full min-w-0 max-w-full shrink justify-start whitespace-normal [overflow-wrap:anywhere] rounded-xl py-2.5 px-3 text-left"
                  data-proposal={item.id}
                  disabled={busy || unresolved}
                  onClick={() => void open(item.id)}
                >
                  {item.name} · {item.id}
                </Button>
              </li>
            ))}
          </ul>
          {!busy && !items.length && (
            <div className="rounded-2xl border border-dashed border-border bg-secondary/35 p-4">
              <p className="text-sm leading-relaxed text-muted-foreground">
                {isEn
                  ? "No pending proposals loaded. Open a proposal by ID to read its current state."
                  : "Chưa có đề xuất chờ duyệt nào. Nhập mã đề xuất để xem trạng thái hiện tại."}
              </p>
            </div>
          )}
          <form data-form="proposal-lookup" className="flex flex-col gap-3 pt-4 border-t border-border" onSubmit={event => { event.preventDefault(); return open(proposalId); }}>
            <div className="flex flex-col gap-1.5">
              <label htmlFor="admin-proposal-id" className="!my-0 !block !font-medium">
                {isEn ? "Proposal ID" : "Mã đề xuất"}
              </label>
              <input
                id="admin-proposal-id"
                name="proposalId"
                value={proposalId}
                onChange={event => setProposalId(event.target.value)}
                disabled={busy || unresolved}
                className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-[var(--accent)]/30"
              />
            </div>
            <Button
              type="submit"
              className="self-start rounded-full px-5 font-semibold disabled:opacity-50"
              style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
              disabled={busy || unresolved || !proposalId.trim()}
            >
              {isEn ? "Open proposal by ID" : "Mở đề xuất theo mã"}
            </Button>
          </form>
        </div>

        <div className="lg:col-span-7 min-w-0 flex flex-col gap-4">
          {proposal && (
            <article data-proposal-id={proposal.id} className="space-y-4 rounded-lg border border-border p-4 bg-background/50">
              <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2 m-0">
                {Object.entries({
                  id: proposal.id,
                  name: proposal.name,
                  primaryCategoryId: proposal.primaryCategoryId,
                  address: proposal.address ?? "None",
                  latitude: proposal.latitude !== undefined ? String(proposal.latitude) : "Not provided",
                  longitude: proposal.longitude !== undefined ? String(proposal.longitude) : "Not provided",
                  status: proposal.status,
                  placeId: proposal.placeId ?? "None",
                }).map(([field, value]) => (
                  <div key={field} className="min-w-0 space-y-0.5 rounded-xl bg-secondary/40 px-3 py-2">
                    <dt className="text-xs font-semibold text-muted-foreground">{fieldLabel(field)}</dt>
                    <dd
                      data-field={field}
                      className={
                        value === "None" || value === "Not provided"
                          ? "m-0 [overflow-wrap:anywhere] text-sm text-muted-foreground"
                          : "m-0 [overflow-wrap:anywhere] text-sm font-medium tabular-nums"
                      }
                    >
                      {value}
                    </dd>
                  </div>
                ))}
              </dl>
              {mediaItems.map(item => (
                <div key={item.id} data-media-id={item.id}>
                  <SecureImage
                    src={item.url}
                    alt={`Proposal: ${proposal.name}`}
                    className="max-h-64 max-w-full rounded-2xl object-cover"
                  />
                </div>
              ))}
              {mediaError && <p role="status" className="text-sm text-muted-foreground">{mediaError}</p>}
              <form data-form="proposal-decision" onSubmit={approve} className="space-y-4 pt-2 border-t border-border">
                {proposal.status === "PENDING" && (
                  <>
                    <p className="text-sm leading-relaxed text-muted-foreground">
                      {isEn
                        ? "Verify the street address and coordinates. Approval explicitly confirms this location; Maps is not required."
                        : "Xác minh địa chỉ và tọa độ. Phê duyệt sẽ xác nhận trực tiếp vị trí này."}
                    </p>
                    <div className="flex flex-col gap-1.5">
                      <label htmlFor="admin-address" className="!my-0 !block !font-medium">
                        {isEn ? "Address" : t("proposals.addressLabel")}
                      </label>
                      <input id="admin-address" name="address" type="text" value={location.address} onChange={event => edit("address", event.target.value)} disabled={busy || unresolved} aria-invalid={error ? true : undefined} aria-describedby={error ? "admin-proposal-error" : undefined} className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm" />
                    </div>
                    {(["latitude", "longitude"] as const).map(axis => (
                      <div key={axis} className="flex flex-col gap-1.5">
                        <label htmlFor={`admin-${axis}`} className="!my-0 !block !font-medium">
                          {axis === "latitude" ? (isEn ? "Latitude" : "Vĩ độ") : (isEn ? "Longitude" : "Kinh độ")}
                        </label>
                        <input id={`admin-${axis}`} name={axis} type="text" inputMode="decimal" value={location[axis]} onChange={event => edit(axis, event.target.value)} disabled={busy || unresolved} aria-invalid={error ? true : undefined} aria-describedby={error ? "admin-proposal-error" : undefined} className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm tabular-nums" />
                      </div>
                    ))}
                  </>
                )}
                <div className="flex flex-wrap items-center gap-3">
                  <Button
                    type="submit"
                    className="rounded-full px-5 font-semibold disabled:opacity-50"
                    style={{ backgroundColor: "var(--accent)", color: "var(--accent-fg)" }}
                    data-action="approve-proposal"
                    disabled={busy || proposal.status !== "PENDING"}
                  >
                    {busy
                      ? (isEn ? "Checking…" : "Đang kiểm tra…")
                      : unresolved
                        ? (isEn ? "Read decision result" : "Đọc kết quả duyệt")
                        : (isEn ? "Approve verified location" : "Phê duyệt vị trí đã xác minh")}
                  </Button>
                </div>
                {proposal.status === "PENDING" && (
                  <div className="space-y-2.5 pt-3 border-t border-border">
                    <div className="flex flex-col gap-1.5">
                      <label htmlFor="admin-rejection-reason" className="!my-0 !block !font-medium">
                        {isEn ? "Rejection reason" : "Lý do từ chối"}
                      </label>
                      <textarea
                        id="admin-rejection-reason"
                        name="rejectionReason"
                        rows={2}
                        value={rejectionReason}
                        onChange={event => editReason(event.target.value)}
                        disabled={busy || unresolved}
                        placeholder={
                          isEn
                            ? "Explain why this proposal cannot be approved…"
                            : "Nhập lý do nếu từ chối đề xuất này…"
                        }
                        className="w-full rounded-xl border border-border bg-background px-3 py-2 text-sm text-foreground focus:outline-none focus:ring-2 focus:ring-[var(--accent)]/30"
                      />
                    </div>
                    <Button
                      type="button"
                      variant="outline"
                      data-action="reject-proposal"
                      disabled={busy || proposal.status !== "PENDING"}
                      onClick={() => void rejectProposal()}
                      className="rounded-full px-5 font-semibold border-destructive/40 text-destructive hover:bg-destructive/10 disabled:opacity-50"
                    >
                      {busy
                        ? (isEn ? "Checking…" : "Đang kiểm tra…")
                        : unresolved
                          ? (isEn ? "Read decision result" : "Đọc kết quả duyệt")
                          : (isEn ? "Reject proposal" : "Từ chối đề xuất")}
                    </Button>
                  </div>
                )}
              </form>
            </article>
          )}
          {error && <p id="admin-proposal-error" role="alert" className="rounded-xl border border-destructive/25 bg-destructive/10 px-3.5 py-2.5 text-sm text-destructive">{error}</p>}
          {unresolved && (
            <p role="status" className="rounded-xl border border-border bg-secondary/50 px-3.5 py-2.5 text-sm text-muted-foreground">
              {isEn
                ? "Decision unresolved. Editing is temporarily locked until this proposal ID is read successfully."
                : "Kết quả duyệt chưa xác định. Tạm khóa chỉnh sửa cho đến khi đọc lại đề xuất thành công."}
            </p>
          )}
          {notice && <p role="status" className="rounded-xl border border-border bg-secondary/50 px-3.5 py-2.5 text-sm font-medium">{notice}</p>}
        </div>
      </div>
    </div>
  </section>;
}
