"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Check, MapPin } from "lucide-react";
import { api, ApiError, SessionChangedError } from "@/lib/api-client";
import { DEFAULT_LOCALE, normalizeLocale, type Locale } from "@/lib/i18n";
import {
  businessStatusLabel,
  categoryDisplayName,
  parsePlacePage,
  type PlaceDetail,
} from "@/lib/place-contract";
import { sanitizeUiError } from "@/lib/ui-error";
import { parseProposalView, type ProposalView } from "@/lib/proposal-contract";
import {
  canPostToTarget,
  loadRecentPendingProposals,
  type PlaceTarget,
  type PostType,
} from "@/lib/place-post-contract";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

const SEARCH_DEBOUNCE_MS = 250;
const SEARCH_PAGE_SIZE = 20;

type RequestFn = (path: string, options?: { signal?: AbortSignal }) => Promise<unknown>;

/** Live `GET /api/places` search used by the SHARE/REVIEW target picker (FR-08). */
export async function searchPlaces(query: string, request: RequestFn, signal?: AbortSignal): Promise<PlaceDetail[]> {
  const term = query.trim();
  // Browsing (empty query) must not send `q=`, which some gateways treat as a literal filter.
  const search = term ? `q=${encodeURIComponent(term)}&` : "";
  const path = `/api/places?${search}page=0&size=${SEARCH_PAGE_SIZE}`;
  const raw = await request(path, signal ? { signal } : {});
  const parsed = parsePlacePage(raw);
  if (!parsed) throw new ApiError("Dữ liệu địa điểm từ máy chủ không hợp lệ.", 0);
  return parsed.content;
}

/** Verify a manually entered proposal ID; only `PENDING` proposals may receive new posts. */
export async function verifyPendingProposal(proposalId: string, request: RequestFn): Promise<ProposalView> {
  const id = proposalId.trim();
  if (!id) throw new ApiError("Nhập mã đề xuất cần kiểm tra.", 0);
  const raw = await request(`/api/place-proposals/${encodeURIComponent(id)}`);
  const parsed = parseProposalView(raw);
  if (!parsed || parsed.id !== id) throw new ApiError("Đề xuất không hợp lệ hoặc không thuộc tài khoản này.", 0);
  if (parsed.status !== "PENDING") {
    throw new ApiError("Đề xuất này đã được xử lý. Chỉ chọn được đề xuất đang chờ duyệt.", 0);
  }
  return parsed;
}

function targetId(target: PlaceTarget | null): string | null {
  if (!target) return null;
  return target.kind === "place" ? target.place.id : target.proposal.id;
}

export function PlaceTargetPicker({
  open,
  onOpenChange,
  postType,
  selected,
  accountId,
  onSelect,
  locale,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  postType: PostType;
  selected: PlaceTarget | null;
  accountId?: string;
  onSelect: (target: PlaceTarget) => void;
  locale?: Locale;
}) {
  const safeLoc: Locale = typeof normalizeLocale === "function" ? normalizeLocale(locale) : DEFAULT_LOCALE;
  const isEn = safeLoc === "en";
  const [tab, setTab] = useState<"place" | "proposal">("place");
  const [query, setQuery] = useState("");
  const [results, setResults] = useState<PlaceDetail[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchError, setSearchError] = useState("");
  const [proposalId, setProposalId] = useState("");
  const [proposalError, setProposalError] = useState("");
  const [verifying, setVerifying] = useState(false);
  const searchSeq = useRef(0);
  const safeLocRef = useRef(safeLoc);
  useEffect(() => {
    safeLocRef.current = safeLoc;
  }, [safeLoc]);
  const selectedId = targetId(selected);

  const sessionStore = useMemo<Storage | undefined>(() => {
    try {
      return typeof window === "undefined" ? undefined : window.sessionStorage;
    } catch {
      return undefined;
    }
  }, []);
  const recent = useMemo<ProposalView[]>(
    () => (open && accountId ? loadRecentPendingProposals(accountId, sessionStore) : []),
    [open, accountId, sessionStore],
  );

  useEffect(() => {
    if (!open || tab !== "place") return;
    const seq = ++searchSeq.current;
    const controller = typeof AbortController === "function" ? new AbortController() : null;
    const timer = setTimeout(() => {
      setSearching(true);
      setSearchError("");
      void searchPlaces(query, (path, options) => api.request(path, options), controller?.signal)
        .then(places => {
          if (seq !== searchSeq.current) return;
          setResults(places);
        })
        .catch(error => {
          if (seq !== searchSeq.current) return;
          if (error instanceof SessionChangedError || (error instanceof Error && error.name === "AbortError")) return;
          setResults([]);
          const currentLocale = safeLocRef.current;
          setSearchError(
            sanitizeUiError(
              error,
              currentLocale === "en"
                ? "Could not load places."
                : "Không tải được danh sách địa điểm.",
              currentLocale,
            ),
          );
        })
        .finally(() => {
          if (seq === searchSeq.current) setSearching(false);
        });
    }, SEARCH_DEBOUNCE_MS);
    return () => {
      clearTimeout(timer);
      controller?.abort();
    };
  }, [open, tab, query]);

  const choose = useCallback((target: PlaceTarget) => {
    onSelect(target);
    onOpenChange(false);
  }, [onSelect, onOpenChange]);

  async function verifyProposal() {
    if (verifying) return;
    setVerifying(true);
    setProposalError("");
    try {
      const proposal = await verifyPendingProposal(proposalId, path => api.request(path));
      choose({ kind: "proposal", proposal });
    } catch (error) {
      if (error instanceof SessionChangedError) return;
      setProposalError(
        sanitizeUiError(
          error,
          isEn ? "Could not verify proposal." : "Không kiểm tra được đề xuất.",
          safeLoc,
        ),
      );
    } finally {
      setVerifying(false);
    }
  }

  function renderPlaceOption(place: PlaceDetail) {
    const verdict = canPostToTarget({ kind: "place", place }, postType);
    const hintId = `place-target-hint-${place.id}`;
    return (
      <li key={place.id}>
        <Button
          type="button"
          variant="ghost"
          data-place-id={place.id}
          className="w-full h-auto py-2.5 items-start justify-start whitespace-normal text-left"
          aria-current={selectedId === place.id ? "true" : undefined}
          aria-describedby={verdict.allowed ? undefined : hintId}
          disabled={!verdict.allowed}
          onClick={() => choose({ kind: "place", place })}
        >
          <span className="flex flex-col items-start gap-1 whitespace-normal min-w-0">
            <span className="inline-flex items-center gap-1.5 font-medium leading-snug">
              <MapPin size={14} aria-hidden="true" />
              {place.name}
              {selectedId === place.id && <Check size={14} aria-hidden="true" />}
            </span>
            <small className="text-muted-foreground leading-snug break-words">
              {place.location.address} · {categoryDisplayName(place.primaryCategoryId, safeLoc, place.primaryCategory?.name)} · {businessStatusLabel(place.businessStatus, safeLoc)}
            </small>
            {!verdict.allowed && (
              <small id={hintId} className="text-destructive">
                {verdict.reason}
              </small>
            )}
          </span>
        </Button>
      </li>
    );
  }

  function renderProposalOption(proposal: ProposalView) {
    return (
      <li key={proposal.id}>
        <Button
          type="button"
          variant="ghost"
          data-proposal-id={proposal.id}
          className="w-full h-auto py-2.5 items-start justify-start whitespace-normal text-left"
          aria-current={selectedId === proposal.id ? "true" : undefined}
          onClick={() => choose({ kind: "proposal", proposal })}
        >
          <span className="flex flex-col items-start gap-1 whitespace-normal min-w-0">
            <span className="inline-flex items-center gap-1.5 font-medium leading-snug">
              <MapPin size={14} aria-hidden="true" />
              {proposal.name}
              {selectedId === proposal.id && <Check size={14} aria-hidden="true" />}
            </span>
            <small className="text-muted-foreground leading-snug break-words">
              {categoryDisplayName(proposal.primaryCategoryId, safeLoc)} · {isEn ? "Pending review" : "Đang chờ duyệt"}
              {proposal.address ? ` · ${proposal.address}` : ""}
            </small>
          </span>
        </Button>
      </li>
    );
  }

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        // A reopened dialog must not show the previous attempt's error or id.
        if (next) {
          setProposalError("");
          setProposalId("");
        }
        onOpenChange(next);
      }}
    >
      <DialogContent
        className="platform-dialog place-target-dialog"
        style={{ width: "min(520px, calc(100vw - 32px))", maxHeight: "calc(100dvh - 32px)", overflowY: "auto" }}
      >
        <DialogHeader>
          <DialogTitle>{isEn ? "Choose a place for your post" : "Chọn địa điểm cho bài viết"}</DialogTitle>
          <DialogDescription>
            {isEn
              ? "Every share or review must attach to an approved place or a pending proposal."
              : "Mỗi bài chia sẻ hoặc đánh giá phải gắn với một địa điểm đã duyệt hoặc một đề xuất đang chờ duyệt."}
          </DialogDescription>
        </DialogHeader>

        <div role="tablist" aria-label={isEn ? "Place source" : "Nguồn địa điểm"} className="flex gap-2">
          <Button
            type="button"
            role="tab"
            id="placeTargetTabPlace"
            aria-selected={tab === "place"}
            variant={tab === "place" ? "default" : "ghost"}
            onClick={() => setTab("place")}
          >
            {isEn ? "Places" : "Địa điểm"}
          </Button>
          <Button
            type="button"
            role="tab"
            id="placeTargetTabProposal"
            aria-selected={tab === "proposal"}
            variant={tab === "proposal" ? "default" : "ghost"}
            onClick={() => setTab("proposal")}
          >
            {isEn ? "Pending proposals" : "Đề xuất chờ duyệt"}
          </Button>
        </div>

        {tab === "place" ? (
          <div className="space-y-3">
            <Input
              id="placeTargetSearch"
              type="search"
              aria-label={isEn ? "Search places" : "Tìm địa điểm"}
              placeholder={isEn ? "Search by name or address…" : "Tìm theo tên hoặc địa chỉ…"}
              autoComplete="off"
              value={query}
              onChange={event => setQuery(event.target.value)}
            />
            <p id="placeTargetStatus" className="text-sm text-muted-foreground" role="status">
              {searching
                ? isEn ? "Searching places…" : "Đang tìm địa điểm…"
                : results.length
                  ? isEn ? `${results.length} places` : `${results.length} địa điểm`
                  : isEn ? "No matching places yet." : "Chưa có địa điểm nào khớp."}
            </p>
            {searchError && (
              <p role="alert" className="text-sm text-destructive">
                {searchError}
              </p>
            )}
            <ul id="placeTargetResults" className="space-y-1" aria-busy={searching}>
              {results.map(renderPlaceOption)}
            </ul>
          </div>
        ) : (
          <div className="space-y-3">
            <div className="space-y-2">
              <p className="text-sm font-medium">{isEn ? "Recent proposals" : "Đề xuất gần đây"}</p>
              {recent.length ? (
                <ul id="proposalTargetRecent" className="space-y-1">
                  {recent.map(renderProposalOption)}
                </ul>
              ) : (
                <p className="text-sm text-muted-foreground">
                  {isEn ? "No pending proposals in this session yet." : "Chưa có đề xuất nào đang chờ duyệt trong phiên này."}
                </p>
              )}
            </div>
            <form
              className="space-y-2"
              onSubmit={event => {
                event.preventDefault();
                void verifyProposal();
              }}
            >
              <Input
                id="proposalTargetInput"
                aria-label={isEn ? "Proposal ID" : "Mã đề xuất"}
                placeholder={isEn ? "Enter a pending proposal ID" : "Nhập mã đề xuất đang chờ duyệt"}
                autoComplete="off"
                value={proposalId}
                onChange={event => setProposalId(event.target.value)}
              />
              <Button type="submit" id="proposalTargetVerify" disabled={verifying || !proposalId.trim()}>
                {verifying ? (isEn ? "Checking…" : "Đang kiểm tra…") : (isEn ? "Verify proposal" : "Kiểm tra đề xuất")}
              </Button>
              {proposalError && (
                <p role="alert" className="text-sm text-destructive">
                  {proposalError}
                </p>
              )}
            </form>
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
