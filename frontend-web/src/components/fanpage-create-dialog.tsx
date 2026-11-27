"use client";

import { useEffect, useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { createFanpage } from "@/lib/fanpage-api";
import {
  mapFanpageError,
  validateCreateFanpageInput,
  type FanpageDto,
} from "@/lib/fanpage-contract";
import {
  DEFAULT_LOCALE,
  resolveLocaleTools,
  translate,
  type CopyKey,
  type Locale,
} from "@/lib/i18n";
import { PROPOSAL_CATEGORIES } from "@/lib/proposal-contract";
import { useSocial } from "./social-provider";

function safeLocale(social: unknown): {
  locale: Locale;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(
      social as { locale?: unknown; setLocale?: (next: Locale) => void },
    );
  }
  return {
    locale: DEFAULT_LOCALE,
    t: (key, params) =>
      typeof translate === "function"
        ? translate(DEFAULT_LOCALE, key, params)
        : String(key),
  };
}

export function FanpageCreateDialog({
  open,
  onOpenChange,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onCreated?: (page: FanpageDto) => void;
}) {
  const router = useRouter();
  const social = useSocial();
  const { locale, t } = safeLocale(social);

  const [name, setName] = useState("");
  const [category, setCategory] = useState<string>("cafe");
  const [description, setDescription] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  function handleOpenChange(nextOpen: boolean) {
    setError("");
    onOpenChange(nextOpen);
  }

  useEffect(() => {
    if (!open) return;
    let active = true;
    void Promise.resolve().then(() => {
      if (active) setError("");
    });
    return () => {
      active = false;
    };
  }, [open]);

  async function handleSubmit(event: FormEvent) {
    event.preventDefault();
    setError("");
    const validation = validateCreateFanpageInput(
      { name, category, description },
      locale,
    );
    if (validation) {
      setError(validation);
      return;
    }
    setSubmitting(true);
    try {
      const created = await createFanpage({
        name: name.trim(),
        category: category || undefined,
        description: description.trim() || undefined,
      });
      setName("");
      setCategory("cafe");
      setDescription("");
      onOpenChange(false);
      onCreated?.(created);
      router.push(`/pages/${encodeURIComponent(created.id)}`);
    } catch (cause) {
      setError(mapFanpageError(cause, "create_fanpage", locale));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent
        data-testid="fanpage-create-dialog"
        className="sm:max-w-lg rounded-[24px] border"
        style={{
          backgroundColor: "var(--surface-card)",
          color: "var(--text-main)",
          borderColor: "var(--border-strong)",
        }}
      >
        <DialogHeader>
          <DialogTitle className="text-lg font-bold">
            {t("fanpage.createTitle")}
          </DialogTitle>
          <DialogDescription style={{ color: "var(--text-sub)" }}>
            {t("fanpage.createSubtitle")}
          </DialogDescription>
        </DialogHeader>

        <form
          onSubmit={handleSubmit}
          data-form="fanpage-create"
          className="flex flex-col gap-4"
        >
          {error && (
            <div role="alert" className="fanpage-alert fanpage-wrap">
              {error}
            </div>
          )}

          <div className="flex flex-col gap-1.5">
            <label
              htmlFor="fanpage-create-name"
              className="text-xs font-semibold uppercase tracking-wide"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.nameLabel")}
            </label>
            <Input
              id="fanpage-create-name"
              name="name"
              value={name}
              onChange={(event) => setName(event.target.value)}
              placeholder={t("fanpage.namePlaceholder")}
              className="fanpage-input"
              maxLength={120}
              disabled={submitting}
            />
          </div>

          <div className="flex flex-col gap-1.5">
            <label
              htmlFor="fanpage-create-category"
              className="text-xs font-semibold uppercase tracking-wide"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.categoryLabel")}
            </label>
            <select
              id="fanpage-create-category"
              name="category"
              value={category}
              onChange={(event) => setCategory(event.target.value)}
              className="fanpage-select"
              disabled={submitting}
            >
              {PROPOSAL_CATEGORIES.map((item) => (
                <option key={item.id} value={item.id}>
                  {item.label}
                </option>
              ))}
              <option value="other">{t("fanpage.categoryOther")}</option>
            </select>
          </div>

          <div className="flex flex-col gap-1.5">
            <label
              htmlFor="fanpage-create-description"
              className="text-xs font-semibold uppercase tracking-wide"
              style={{ color: "var(--text-sub)" }}
            >
              {t("fanpage.descriptionLabel")}
            </label>
            <Textarea
              id="fanpage-create-description"
              name="description"
              value={description}
              onChange={(event) => setDescription(event.target.value)}
              placeholder={t("fanpage.descriptionPlaceholder")}
              className="fanpage-textarea"
              rows={3}
              maxLength={500}
              disabled={submitting}
            />
          </div>

          <DialogFooter className="gap-2">
            <Button
              type="button"
              variant="ghost"
              onClick={() => handleOpenChange(false)}
              disabled={submitting}
            >
              {t("fanpage.cancel")}
            </Button>
            <Button
              type="submit"
              data-testid="fanpage-create-submit"
              disabled={submitting}
              style={{
                backgroundColor: "var(--accent)",
                color: "var(--accent-fg)",
              }}
            >
              {submitting ? t("fanpage.creating") : t("fanpage.createSubmit")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
