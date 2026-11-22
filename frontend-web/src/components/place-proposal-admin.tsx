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

const pathFor = (id: string) => `/api/place-proposals/${encodeURIComponent(id)}`;
const coordinatePattern = /^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/;

export function PlaceProposalAdmin() {
  const access = useProposalAdminAccess();
  if (access.loading) return <p role="status">Checking authenticated system roles…</p>;
  if (access.error) return <div><p role="alert">{access.error}</p><Button onClick={access.retry}>Retry role check</Button></div>;
  if (!access.authorized) return <p role="alert">System ADMIN permission is required to review proposals.</p>;
  return <AdminProposalReview key={access.version} version={access.version} />;
}

export function AdminProposalReview({ version }: { version: number }) {
  const [items, setItems] = useState<ProposalView[]>([]);
  const [proposalId, setProposalId] = useState("");
  const [proposal, setProposal] = useState<ProposalView | null>(null);
  const [mediaItems, setMediaItems] = useState<ProposalMediaMetadata[]>([]);
  const [mediaError, setMediaError] = useState("");
  const [location, setLocation] = useState({ address: "", latitude: "", longitude: "" });
  const [busy, setBusy] = useState(true);
  const [unresolved, setUnresolved] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const pending = useRef(false);
  const alive = useRef(true);
  const selected = useRef<ProposalView | null>(null);
  const latestLocation = useRef(location);
  const uncertainId = useRef<string | null>(null);
  const mediaRequestSeq = useRef(0);
  const approvalIntent = useRef<{ signature: string; key: string } | null>(null);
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
      setItems(values => values.filter(item => item.id !== data.id));
      setNotice(`APPROVED · Place ID: ${data.placeId}`);
    } else if (data.status === "REJECTED") {
      approvalIntent.current = null;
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
      if (data.status === "PENDING") setNotice("PENDING confirmed. Check the address and coordinates and explicitly approve to retry.");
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

  return <section className="mx-auto w-full max-w-3xl space-y-5 p-4" aria-labelledby="admin-proposal-heading">
    <h2 id="admin-proposal-heading" className="sr-only">Review place proposals</h2>
    <p className="text-sm text-muted-foreground">Pending queue and detail use the SE214-22 API; approval follows the OpenAPI PB-02 contract (backend decision endpoint tracked in SE214-25).</p>
    {busy && <p role="status">Loading proposal data…</p>}
    <h3 className="text-lg font-semibold">Pending proposals</h3>
    <ul className="space-y-1.5">{items.map(item => <li key={item.id} className="min-w-0"><Button type="button" variant={proposal?.id === item.id ? "secondary" : "ghost"} aria-current={proposal?.id === item.id ? "true" : undefined} className="h-auto w-full min-w-0 max-w-full shrink justify-start whitespace-normal [overflow-wrap:anywhere] py-2 text-left" data-proposal={item.id} disabled={busy || unresolved} onClick={() => void open(item.id)}>{item.name} · {item.id}</Button></li>)}</ul>
    {!busy && !items.length && <p>No pending proposals loaded. Open a proposal by ID to read its current state.</p>}
    <form data-form="proposal-lookup" className="space-y-2" onSubmit={event => { event.preventDefault(); return open(proposalId); }}>
      <div className="flex flex-col gap-1.5">
        <label htmlFor="admin-proposal-id" className="!my-0 !block !font-medium">Proposal ID</label>
        <input id="admin-proposal-id" name="proposalId" value={proposalId} onChange={event => setProposalId(event.target.value)} disabled={busy || unresolved} className="w-full rounded-md border bg-background px-3 py-2" />
      </div>
      <Button type="submit" disabled={busy || unresolved || !proposalId.trim()}>Open proposal by ID</Button>
    </form>
    {proposal && <article data-proposal-id={proposal.id} className="space-y-4 rounded-lg border border-border p-4">
      <dl className="grid grid-cols-1 gap-3 sm:grid-cols-2">{Object.entries({
        id: proposal.id,
        name: proposal.name,
        primaryCategoryId: proposal.primaryCategoryId,
        address: proposal.address ?? "None",
        latitude: proposal.latitude !== undefined ? String(proposal.latitude) : "Not provided",
        longitude: proposal.longitude !== undefined ? String(proposal.longitude) : "Not provided",
        status: proposal.status,
        placeId: proposal.placeId ?? "None",
      }).map(([field, value]) => <div key={field} className="min-w-0 space-y-0.5 rounded-md bg-secondary/40 px-3 py-2"><dt className="text-xs font-semibold text-muted-foreground">{field}</dt><dd data-field={field} className={value === "None" || value === "Not provided" ? "[overflow-wrap:anywhere] text-sm text-muted-foreground" : "[overflow-wrap:anywhere] text-sm font-medium"}>{value}</dd></div>)}</dl>
      {mediaItems.map(item => (
        <div key={item.id} data-media-id={item.id}>
          <SecureImage
            src={item.url}
            alt={`Proposal: ${proposal.name}`}
            className="max-h-64 max-w-full rounded-md object-cover"
          />
        </div>
      ))}
      {mediaError && <p role="status" className="text-sm text-muted-foreground">{mediaError}</p>}
      <form data-form="proposal-decision" onSubmit={approve} className="space-y-3">
        {proposal.status === "PENDING" && <>
          <p>Verify the street address and coordinates. Approval explicitly confirms this location; Maps is not required.</p>
          <div className="flex flex-col gap-1.5">
            <label htmlFor="admin-address" className="!my-0 !block !font-medium">Address</label>
            <input id="admin-address" name="address" type="text" value={location.address} onChange={event => edit("address", event.target.value)} disabled={busy || unresolved} aria-invalid={error ? true : undefined} aria-describedby={error ? "admin-proposal-error" : undefined} className="w-full rounded-md border bg-background px-3 py-2" />
          </div>
          {(["latitude", "longitude"] as const).map(axis => <div key={axis} className="flex flex-col gap-1.5">
            <label htmlFor={`admin-${axis}`} className="!my-0 !block !font-medium">{axis === "latitude" ? "Latitude" : "Longitude"}</label>
            <input id={`admin-${axis}`} name={axis} type="text" inputMode="decimal" value={location[axis]} onChange={event => edit(axis, event.target.value)} disabled={busy || unresolved} aria-invalid={error ? true : undefined} aria-describedby={error ? "admin-proposal-error" : undefined} className="w-full rounded-md border bg-background px-3 py-2" />
          </div>)}
        </>}
        <Button type="submit" data-action="approve-proposal" disabled={busy || proposal.status !== "PENDING"}>{busy ? "Checking…" : unresolved ? "Read decision result" : "Approve verified location"}</Button>
      </form>
    </article>}
    {error && <p id="admin-proposal-error" role="alert" className="text-sm text-destructive">{error}</p>}
    {unresolved && <p role="status" className="text-sm text-muted-foreground">Decision unresolved. Location fields are locked until this proposal ID is read successfully.</p>}
    {notice && <p role="status" className="text-sm font-medium">{notice}</p>}
  </section>;
}
