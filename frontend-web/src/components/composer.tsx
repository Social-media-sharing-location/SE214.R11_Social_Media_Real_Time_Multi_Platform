"use client";

import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { motion } from "motion/react";
import {
  ChevronDown,
  FileText,
  Globe,
  ImagePlus,
  MapPin,
  Minus,
  Plus,
  Smile,
  Star,
  X,
} from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import {
  Popover,
  PopoverContent,
  PopoverTrigger,
} from "@/components/ui/popover";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useSocial } from "@/components/social-provider";
import type { ApiError } from "@/lib/api-client";
import { PlaceTargetPicker } from "@/components/place-target-picker";
import { DeepReviewSection } from "@/components/deep-review-section";
import { emojiGroups, normalize } from "@/lib/data";
import type { Attachment } from "@/lib/types";
import { assetUrl } from "@/lib/adapters";
import {
  AUDIENCE_OPTIONS,
  buildCreateTypedPostBody,
  createIdempotencyKey,
  mapTypedPostError,
  normalizeAudiencePreference,
  targetCategoryId,
  validateTypedPostDraft,
  type DeepReviewDraftRow,
  type PlaceTarget,
  type PostType,
  type TypedPostValidationErrors,
} from "@/lib/place-post-contract";

const MAX_ATTACHMENTS = 20;
const MAX_FILE_BYTES = 50 * 1024 * 1024;
const ACCEPTED_FILE_TYPES = [
  "image/jpeg",
  "image/png",
  "image/gif",
  "image/webp",
  "video/mp4",
  "video/webm",
  "video/quicktime",
];
const POST_TYPE_LABELS: Record<PostType, string> = { SHARE: "Chia sẻ", REVIEW: "Đánh giá" };

const emojis = emojiGroups.flatMap(([id, , group, records]) =>
  records.split("|").map((record) => {
    const [emoji, ...words] = record.split(" ");
    return { id, group, emoji, name: words.join(" ") };
  }),
);

function EmojiPicker({
  rememberSelection,
  onInsert,
  restoreSelection,
}: {
  rememberSelection: () => void;
  onInsert: (emoji: string) => void;
  restoreSelection: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [group, setGroup] = useState("faces");
  const [search, setSearch] = useState("");
  const inserted = useRef(false);
  const searchInput = useRef<HTMLInputElement>(null);
  const query = normalize(search.trim());
  const matches = emojis.filter((item) =>
    query
      ? normalize(`${item.name} ${item.group} ${item.emoji}`).includes(query)
      : item.id === group,
  );

  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        if (next) rememberSelection();
        setOpen(next);
      }}
    >
      <PopoverTrigger asChild>
        <Button
          id="emojiPickerBtn"
          type="button"
          variant="ghost"
          size="icon"
          className="emoji-picker-btn h-7 w-7 shrink-0"
          aria-label="Add Emoji"
          aria-controls="emojiMenu"
          aria-expanded={open}
        >
          <Smile aria-hidden="true" />
        </Button>
      </PopoverTrigger>
      <PopoverContent
        id="emojiMenu"
        className="emoji-menu z-[70] overflow-y-auto"
        side="top"
        align="end"
        sideOffset={12}
        collisionPadding={16}
        style={{
          position: "relative",
          bottom: "auto",
          right: "auto",
          width: "min(360px, calc(100vw - 32px))",
          maxHeight: "var(--radix-popover-content-available-height)",
        }}
        aria-label="Emoji picker"
        onOpenAutoFocus={(event) => {
          event.preventDefault();
          searchInput.current?.focus();
        }}
        onCloseAutoFocus={(event) => {
          if (inserted.current) {
            event.preventDefault();
            inserted.current = false;
            restoreSelection();
          }
        }}
      >
        <div className="emoji-heading">
          <strong>Emoji</strong>
          <span>{emojis.length} to choose from</span>
        </div>
        <Input
          ref={searchInput}
          type="search"
          className="emoji-search"
          aria-label="Search emoji"
          placeholder="Search emoji…"
          value={search}
          onChange={(event) => setSearch(event.target.value)}
          autoComplete="off"
        />
        <nav
          className="emoji-categories"
          aria-label="Emoji categories"
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(9, minmax(0, 1fr))",
          }}
        >
          {emojiGroups.map(([id, icon, name]) => (
            <Button
              key={id}
              type="button"
              variant="ghost"
              size="icon"
              data-action="emoji-group"
              data-value={id}
              aria-label={name}
              title={name}
              aria-pressed={group === id}
              style={{ width: "100%", minWidth: 0 }}
              onClick={() => {
                setSearch("");
                setGroup(id);
              }}
            >
              {icon}
            </Button>
          ))}
        </nav>
        <p className="emoji-group-label" role="status">
          {query
            ? `${matches.length} results`
            : emojiGroups.find((item) => item[0] === group)?.[2]}
        </p>
        <div className="emoji-grid">
          {matches.map(({ id, emoji, name }, index) => (
            <Button
              key={`${id}-${index}`}
              type="button"
              variant="ghost"
              className="emoji-option"
              data-action="emoji"
              data-value={emoji}
              aria-label={name}
              title={name}
              onClick={() => {
                inserted.current = true;
                onInsert(emoji);
                setOpen(false);
              }}
            >
              {emoji}
            </Button>
          ))}
          {!matches.length && <p className="emoji-empty">No emoji found.</p>}
        </div>
      </PopoverContent>
    </Popover>
  );
}

function targetLabel(target: PlaceTarget | null): string | null {
  if (!target) return null;
  return target.kind === "place" ? target.place.name : `${target.proposal.name} (chờ duyệt)`;
}

export function Composer({ visible }: { visible: boolean }) {
  const {
    self,
    session,
    createTypedPost,
    uploadMedia,
    preferences,
    preview,
    setPreview,
    trackObjectURL,
    releaseObjectURL,
    setToast,
    composerDraft,
    setComposerDraft,
    composerSignal,
  } = useSocial();
  const [expanded, setExpanded] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const publishingRef = useRef(false);
  const { text, attachments, audience: selectedAudience } = composerDraft;
  const postType: PostType = composerDraft.postType ?? "SHARE";
  const target = composerDraft.target ?? null;
  const authorScore = composerDraft.authorScore ?? null;
  const attributes = useMemo<DeepReviewDraftRow[]>(
    () => composerDraft.attributes ?? [],
    [composerDraft.attributes],
  );
  const setText = (next: string) => setComposerDraft((draft) => ({ ...draft, text: next }));
  const setAttachments = (next: Attachment[]) => setComposerDraft((draft) => ({ ...draft, attachments: next }));
  const setSelectedAudience = (next: string | null) => setComposerDraft((draft) => ({ ...draft, audience: next }));
  const setPostType = (next: PostType) => setComposerDraft((draft) => ({ ...draft, postType: next }));
  const setAuthorScore = (next: number | null) => setComposerDraft((draft) => ({ ...draft, authorScore: next }));
  const setAttributes = (next: DeepReviewDraftRow[]) => setComposerDraft((draft) => ({ ...draft, attributes: next }));
  const setTarget = (next: PlaceTarget) =>
    setComposerDraft((draft) => ({
      ...draft,
      target: next,
      // A target from another category cannot keep deep-review attributes (422 INVALID_ATTRIBUTE).
      attributes: targetCategoryId(next) === targetCategoryId(draft.target ?? null) ? draft.attributes ?? [] : [],
    }));
  const [keyboardFocus, setKeyboardFocus] = useState(false);
  const [pickerOpen, setPickerOpen] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<TypedPostValidationErrors | null>(null);
  const [submitError, setSubmitError] = useState("");
  const [notice, setNotice] = useState("");
  const audience = normalizeAudiencePreference(selectedAudience ?? preferences.audience);
  const input = useRef<HTMLTextAreaElement>(null);
  const toggle = useRef<HTMLButtonElement>(null);
  const mediaInput = useRef<HTMLInputElement>(null);
  const selection = useRef({ start: 0, end: 0 });
  const focusTarget = useRef<"input" | "toggle" | null>(null);
  const retiredURLs = useRef(new Set<string>());
  const idempotency = useRef<{ fingerprint: string; key: string } | null>(null);
  const lastHandledSignal = useRef(0);

  useLayoutEffect(() => {
    if (!visible || !focusTarget.current) return;
    const { start, end } = selection.current;
    const targetElement = focusTarget.current === "input" ? input.current : toggle.current;
    targetElement?.focus({ preventScroll: true });
    if (focusTarget.current === "input")
      input.current?.setSelectionRange(start, end);
    focusTarget.current = null;
  }, [expanded, visible]);

  // `/places/[id]` opens the dock with that Place already bound.
  useEffect(() => {
    if (!visible || !composerSignal || composerSignal === lastHandledSignal.current) return;
    const timer = setTimeout(() => {
      lastHandledSignal.current = composerSignal;
      setExpanded(true);
      setNotice("");
      input.current?.focus({ preventScroll: true });
    }, 0);
    return () => clearTimeout(timer);
  }, [visible, composerSignal]);

  useEffect(() => {
    // A replaced attachment remains valid for as long as the viewer uses it.
    for (const url of retiredURLs.current) {
      if (preview?.url !== url) {
        releaseObjectURL(url);
        retiredURLs.current.delete(url);
      }
    }
  }, [preview, releaseObjectURL]);

  function rememberSelection() {
    if (input.current)
      selection.current = {
        start: input.current.selectionStart,
        end: input.current.selectionEnd,
      };
  }

  function insertEmoji(emoji: string) {
    const { start, end } = selection.current;
    setText(text.slice(0, start) + emoji + text.slice(end));
    selection.current = {
      start: start + emoji.length,
      end: start + emoji.length,
    };
  }

  function restoreSelection() {
    const { start, end } = selection.current;
    input.current?.focus({ preventScroll: true });
    input.current?.setSelectionRange(start, end);
  }

  function retireAttachment(attachment: Attachment) {
    if (preview?.url === attachment.url) retiredURLs.current.add(attachment.url);
    else releaseObjectURL(attachment.url);
  }

  function attachFiles(files: FileList | null) {
    if (!files?.length) return;
    const room = MAX_ATTACHMENTS - attachments.length;
    if (room <= 0) {
      setToast(`Mỗi bài viết chỉ đính kèm tối đa ${MAX_ATTACHMENTS} tệp`, true);
      return;
    }
    const next: Attachment[] = [];
    for (const file of Array.from(files).slice(0, room)) {
      if (!ACCEPTED_FILE_TYPES.includes(file.type) || file.size >= MAX_FILE_BYTES) {
        setToast("Chọn tệp JPEG, PNG, GIF, WebP, MP4, WebM hoặc MOV dưới 50 MB", true);
        continue;
      }
      try {
        const url = URL.createObjectURL(file);
        trackObjectURL(url, file);
        next.push({
          type: file.type.startsWith("image/") ? "image" : file.type.startsWith("video/") ? "video" : "document",
          url,
          name: file.name,
          file,
        });
      } catch {
        setToast("Không đọc được tệp này. Chọn tệp khác.", true);
      }
    }
    if (next.length) setAttachments([...attachments, ...next]);
  }

  function removeAttachment(attachment: Attachment) {
    retireAttachment(attachment);
    if (preview?.url === attachment.url) setPreview(null);
    setAttachments(attachments.filter(item => item.url !== attachment.url));
    input.current?.focus({ preventScroll: true });
  }

  function clearDraft() {
    for (const attachment of attachments) retireAttachment(attachment);
    setAttachments([]);
    setText("");
    setPostType("SHARE");
    setAuthorScore(null);
    setAttributes([]);
    setComposerDraft((draft) => ({ ...draft, target: null }));
    selection.current = { start: 0, end: 0 };
  }

  async function resolveMediaIds(): Promise<string[]> {
    const ids: string[] = [];
    for (const attachment of attachments) {
      if (attachment.mediaId) ids.push(attachment.mediaId);
      else if (attachment.file) {
        const uploaded = await uploadMedia(attachment.file, "POST");
        if (!uploaded.mediaId) throw new Error("Máy chủ không trả mã tệp đã tải lên.");
        ids.push(uploaded.mediaId);
      } else if (attachment.url.startsWith("blob:")) {
        throw new Error("Tệp chưa được tải lên server.");
      }
    }
    return [...new Set(ids)];
  }

  async function publish() {
    if (publishingRef.current) return;
    const draft = {
      postType,
      target,
      visibility: audience === "Friends" ? "FRIENDS" : "PUBLIC",
      content: text,
      mediaIds: attachments.map(attachment => attachment.mediaId).filter((id): id is string => !!id),
      authorScore,
      attributes,
    };
    // Files that are not uploaded yet still satisfy the content-or-media rule.
    const pendingMedia = draft.mediaIds.length === 0 && attachments.length > 0;
    const errors = validateTypedPostDraft(pendingMedia ? { ...draft, mediaIds: ["pending-upload"] } : draft);
    if (errors) {
      setFieldErrors(errors);
      setSubmitError("");
      setNotice("");
      setToast("Kiểm tra lại thông tin bài viết trước khi gửi", true);
      if (errors.contentOrMedia) input.current?.focus({ preventScroll: true });
      return;
    }
    publishingRef.current = true;
    setPublishing(true);
    setFieldErrors(null);
    setSubmitError("");
    setNotice("");
    try {
      const mediaIds = await resolveMediaIds();
      const body = buildCreateTypedPostBody({ ...draft, mediaIds });
      // Retrying the same payload must reuse the same key; editing rotates it (409 IDEMPOTENCY_KEY_REUSED).
      const fingerprint = JSON.stringify(body);
      if (idempotency.current?.fingerprint !== fingerprint) {
        idempotency.current = { fingerprint, key: createIdempotencyKey() };
      }
      const created = await createTypedPost(body, idempotency.current.key);
      idempotency.current = null;
      const skippedAttributes = postType === "REVIEW" ? attributes.filter(row => row.score === null).length : 0;
      const skippedSuffix = skippedAttributes > 0 ? ` (đã bỏ qua ${skippedAttributes} thuộc tính chưa chấm sao)` : "";
      if (created.publishStatus === "PENDING_PLACE") {
        clearDraft();
        setNotice(`Bài viết đã được lưu ở trạng thái chờ duyệt địa điểm.${skippedSuffix}`);
        setToast(`Bài viết đang chờ duyệt địa điểm.${skippedSuffix}`);
      } else {
        clearDraft();
        setToast(`🎉 Bài viết đã được đăng lên bảng tin.${skippedSuffix}`);
      }
      input.current?.focus({ preventScroll: true });
    } catch (cause) {
      // Keep the draft and the idempotency key: the user retries the same payload.
      if ((cause as ApiError).code === "IDEMPOTENCY_KEY_REUSED") {
        // The server saw this key with a different payload; replaying it would deadlock the retry.
        idempotency.current = null;
      }
      setSubmitError(mapTypedPostError(cause));
      setToast(mapTypedPostError(cause), true);
    } finally {
      publishingRef.current = false;
      setPublishing(false);
    }
  }

  const targetText = targetLabel(target);

  return (
    <motion.div
      id="shareDock"
      role="region"
      aria-label="New post"
      hidden={!visible}
      className={`floating-share-dock ${expanded ? "" : "collapsed"}`}
      layout
      initial={false}
      transition={{ layout: { duration: 0.24, ease: [0.2, 0.8, 0.2, 1] } }}
      style={{ x: "-50%", borderRadius: expanded ? 16 : 30, transition: "none" }}
      onPointerDownCapture={() => setKeyboardFocus(false)}
      onKeyDownCapture={(event) => {
        if (event.key === "Tab") setKeyboardFocus(true);
      }}
    >
      <Button
        ref={toggle}
        id="composerToggle"
        type="button"
        variant="ghost"
        size="icon"
        className="composer-toggle"
        hidden={expanded}
        aria-label="Create a post"
        aria-expanded={expanded}
        aria-controls="composerPanel"
        onClick={(event) => {
          setKeyboardFocus(event.detail === 0);
          focusTarget.current = "input";
          setExpanded(true);
        }}
      >
        <Plus aria-hidden="true" style={{ width: 32, height: 32 }} />
      </Button>
      <div id="composerPanel" className="composer-panel" hidden={!expanded} style={{ animation: "none" }}>
        {visible && expanded && (
          <>
            <fieldset disabled={publishing} style={{ display: "contents" }} aria-busy={publishing}>
              <div className="composer-heading">
                <span>New post</span>
                <Button
                  id="minimizeComposer"
                  type="button"
                  variant="ghost"
                  size="icon"
                  className="minimize-composer"
                  aria-label="Minimize new post"
                  onClick={() => {
                    rememberSelection();
                    focusTarget.current = "toggle";
                    setExpanded(false);
                  }}
                >
                  <Minus aria-hidden="true" />
                </Button>
              </div>

              <div role="tablist" aria-label="Loại bài viết" className="flex gap-1.5 pb-1">
                {(["SHARE", "REVIEW"] as PostType[]).map(value => (
                  <Button
                    key={value}
                    type="button"
                    role="tab"
                    id={`postTypeTab${value}`}
                    aria-selected={postType === value}
                    variant={postType === value ? "default" : "ghost"}
                    size="sm"
                    className="h-auto"
                    disabled={publishing}
                    onClick={() => {
                      setPostType(value);
                      setFieldErrors(null);
                      if (value === "SHARE") setAttributes([]);
                    }}
                  >
                    {POST_TYPE_LABELS[value]}
                  </Button>
                ))}
              </div>

              <div
                className={`share-input-capsule ${keyboardFocus ? "focus-within:outline-2 focus-within:outline-offset-4 focus-within:outline-violet-500" : ""}`}
                style={{ height: "auto", minHeight: 32 }}
              >
                <img className="share-avatar-mini" src={assetUrl(self.avatar)} alt="" />
                <Textarea
                  ref={input}
                  id="shareTextInput"
                  className="share-text-input"
                  aria-label="Share something"
                  placeholder={postType === "REVIEW" ? "Cảm nhận của bạn về địa điểm" : "Chia sẻ điều gì đó về địa điểm"}
                  autoComplete="off"
                  rows={Math.min(4, text.split("\n").length)}
                  value={text}
                  disabled={publishing}
                  style={{
                    minHeight: 32,
                    resize: "none",
                    outline: "none",
                    boxShadow: "none",
                    border: 0,
                    borderRadius: 0,
                    padding: "6px 0",
                    lineHeight: "20px",
                  }}
                  onChange={(event) => {
                    setText(event.target.value);
                    rememberSelection();
                  }}
                  onSelect={rememberSelection}
                  onBlur={rememberSelection}
                  onKeyDown={(event) => {
                    if (
                      event.key === "Enter" &&
                      !event.shiftKey &&
                      !event.nativeEvent.isComposing &&
                      event.nativeEvent.keyCode !== 229
                    ) {
                      event.preventDefault();
                      void publish();
                    }
                  }}
                />
                <EmojiPicker
                  rememberSelection={rememberSelection}
                  onInsert={insertEmoji}
                  restoreSelection={restoreSelection}
                />
              </div>

              <div id="attachmentPreviewBar" className={`attachment-preview-bar ${attachments.length || targetText ? "has-items" : ""}`}>
                {attachments.map((attachment) => (
                  <div key={attachment.url} className="preview-pill" data-type={attachment.type === "document" ? "file" : "image"}>
                    {attachment.type === "document" ? (
                      <a className="preview-open-btn" href={attachment.url} download={attachment.name} aria-label={`Download ${attachment.name}`}>
                        <FileText aria-hidden="true" size={14} />
                        <span className="truncate">{attachment.name}</span>
                      </a>
                    ) : (
                      <motion.button
                        type="button"
                        className="preview-open-btn"
                        transition={{ duration: 0.2 }}
                        aria-label={`Preview ${attachment.name}`}
                        onClick={() => setPreview({ ...attachment })}
                      >
                        {attachment.type === "video" ? (
                          <video src={attachment.url} muted playsInline preload="metadata" aria-hidden="true" />
                        ) : (
                          <img src={attachment.url} alt="" />
                        )}
                        <span className="truncate">{attachment.name}</span>
                      </motion.button>
                    )}
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon"
                      className="preview-remove-btn h-6 w-6 shrink-0"
                      aria-label={`Remove attachment ${attachment.name}`}
                      disabled={publishing}
                      onClick={() => removeAttachment(attachment)}
                    >
                      <X aria-hidden="true" size={12} />
                    </Button>
                  </div>
                ))}
                {targetText && (
                  <div className="preview-pill" data-type="location">
                    <Button
                      type="button"
                      variant="ghost"
                      className="preview-open-btn h-auto"
                      aria-label={`Đổi địa điểm: ${targetText}`}
                      onClick={() => setPickerOpen(true)}
                    >
                      <MapPin aria-hidden="true" size={14} />
                      <span className="truncate">{targetText}</span>
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon"
                      className="preview-remove-btn h-6 w-6 shrink-0"
                      aria-label="Bỏ địa điểm đã chọn"
                      disabled={publishing}
                      onClick={() => {
                        setComposerDraft((draft) => ({ ...draft, target: null, attributes: [] }));
                        input.current?.focus({ preventScroll: true });
                      }}
                    >
                      <X aria-hidden="true" size={12} />
                    </Button>
                  </div>
                )}
              </div>

              {postType === "REVIEW" && (
                <div className="flex flex-wrap items-center gap-2" role="group" aria-label="Số sao đánh giá">
                  <span className="text-sm font-medium">Số sao</span>
                  {[1, 2, 3, 4, 5].map(score => (
                    <Button
                      key={score}
                      type="button"
                      variant="ghost"
                      size="icon"
                      className="h-7 w-7"
                      data-author-score={score}
                      aria-label={`${score} sao`}
                      aria-pressed={authorScore === score}
                      disabled={publishing}
                      onClick={() => setAuthorScore(authorScore === score ? null : score)}
                    >
                      <Star size={16} aria-hidden="true" fill={authorScore !== null && score <= authorScore ? "currentColor" : "none"} />
                    </Button>
                  ))}
                  {fieldErrors?.authorScore && (
                    <p id="composerAuthorScoreError" role="alert" className="text-sm text-destructive">
                      {fieldErrors.authorScore}
                    </p>
                  )}
                </div>
              )}

              {postType === "REVIEW" && (
                targetCategoryId(target) ? <DeepReviewSection
                  categoryId={targetCategoryId(target)}
                  rows={attributes}
                  onChange={setAttributes}
                  disabled={publishing}
                /> : (
                  <p id="composerReviewHint" role="status" className="text-sm text-muted-foreground">
                    Chọn địa điểm trước để xem các thuộc tính đánh giá.
                  </p>
                )
              )}

              {fieldErrors?.target && (
                <p id="composerTargetError" role="alert" className="text-sm text-destructive">
                  {fieldErrors.target}
                </p>
              )}
              {fieldErrors?.contentOrMedia && (
                <p id="composerContentError" role="alert" className="text-sm text-destructive">
                  {fieldErrors.contentOrMedia}
                </p>
              )}
              {fieldErrors?.mediaIds && (
                <p id="composerMediaError" role="alert" className="text-sm text-destructive">
                  {fieldErrors.mediaIds}
                </p>
              )}
              {fieldErrors?.attributes && (
                <p id="composerAttributesError" role="alert" className="text-sm text-destructive">
                  {fieldErrors.attributes}
                </p>
              )}
              {submitError && (
                <p id="composerSubmitError" role="alert" className="text-sm text-destructive">
                  {submitError}
                </p>
              )}
              {notice && (
                <p id="composerNotice" role="status" className="text-sm font-medium">
                  {notice}
                </p>
              )}

              <div className="share-actions-bar" style={{ height: "auto", minHeight: 30, flexWrap: "wrap" }}>
                <div className="share-tools-group" style={{ flexWrap: "wrap", columnGap: "clamp(5px, 2vw, 16px)", rowGap: 4 }}>
                  <Input
                    ref={mediaInput}
                    id="imageAttachmentInput"
                    type="file"
                    accept={ACCEPTED_FILE_TYPES.join(",")}
                    multiple
                    disabled={publishing}
                    hidden
                    aria-label="Attach image or video"
                    onChange={(event) => {
                      attachFiles(event.target.files);
                      event.target.value = "";
                    }}
                  />
                  <Button
                    type="button"
                    variant="ghost"
                    className="tool-btn h-auto p-0"
                    title="Attach Image or Video"
                    disabled={publishing || attachments.length >= MAX_ATTACHMENTS}
                    onClick={() => mediaInput.current?.click()}
                  >
                    <ImagePlus aria-hidden="true" />
                    <span>Media</span>
                  </Button>
                  <Button
                    id="placeTargetBtn"
                    type="button"
                    variant="ghost"
                    className="tool-btn h-auto p-0"
                    title="Chọn địa điểm"
                    aria-label={targetText ? `Địa điểm: ${targetText}` : "Chọn địa điểm"}
                    disabled={publishing}
                    onClick={() => setPickerOpen(true)}
                  >
                    <MapPin aria-hidden="true" />
                    <span>Địa điểm</span>
                  </Button>
                  <DropdownMenu>
                    <DropdownMenuTrigger asChild>
                      <Button
                        id="privacySelectBtn"
                        type="button"
                        variant="ghost"
                        className="tool-btn privacy-select-btn h-auto p-0"
                        title="Audience"
                        aria-label={`Audience: ${audience}`}
                      >
                        <Globe aria-hidden="true" />
                        <span id="privacyLabel">{audience}</span>
                        <ChevronDown className="chevron-svg" aria-hidden="true" />
                      </Button>
                    </DropdownMenuTrigger>
                    <DropdownMenuContent
                      id="privacyMenu"
                      className="privacy-menu show"
                      side="top"
                      align="start"
                      collisionPadding={16}
                      style={{ position: "relative", bottom: "auto", left: "auto" }}
                    >
                      <DropdownMenuRadioGroup
                        value={audience}
                        onValueChange={(value) => {
                          setSelectedAudience(value);
                          setToast(`Audience set to: ${value}`);
                        }}
                      >
                        {AUDIENCE_OPTIONS.map((value) => (
                          <DropdownMenuRadioItem
                            key={value}
                            value={value}
                            className={`privacy-opt ${audience === value ? "active" : ""}`}
                            style={{ paddingLeft: 28 }}
                          >
                            {value}
                          </DropdownMenuRadioItem>
                        ))}
                      </DropdownMenuRadioGroup>
                    </DropdownMenuContent>
                  </DropdownMenu>
                </div>
                <Button
                  id="sendPostBtn"
                  type="button"
                  className="send-post-btn ml-auto"
                  onClick={() => void publish()}
                  disabled={publishing}
                >
                  {publishing ? "Sending…" : "Send"}
                </Button>
              </div>
            </fieldset>
            <PlaceTargetPicker
              open={pickerOpen}
              onOpenChange={setPickerOpen}
              postType={postType}
              selected={target}
              accountId={session?.accountId}
              onSelect={setTarget}
            />
          </>
        )}
      </div>
    </motion.div>
  );
}
