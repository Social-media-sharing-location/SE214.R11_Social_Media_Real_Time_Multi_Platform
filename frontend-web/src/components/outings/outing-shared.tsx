import { ApiError } from "@/lib/api-client";
import type { Locale } from "@/lib/i18n";
import { sanitizeUiError } from "@/lib/ui-error";
import styles from "./outings.module.css";

export function errorMessage(error: unknown, fallback: string, locale: Locale = "vi") {
  const isEn = locale === "en";
  if (!(error instanceof ApiError)) {
    const raw = error instanceof Error ? error.message : "";
    return typeof sanitizeUiError === "function" ? sanitizeUiError(raw, fallback, locale) : fallback;
  }
  if (error.status === 404) {
    return isEn
      ? "Outing not found or you do not have permission to view it."
      : "Không tìm thấy cuộc hẹn hoặc bạn chưa có quyền xem.";
  }
  if (error.status === 403) {
    return isEn
      ? "You do not have permission to perform this action."
      : "Bạn không có quyền thực hiện thao tác này.";
  }
  if (error.status === 409) {
    return isEn
      ? "This outing state has changed. Refresh to see the latest update."
      : "Trạng thái cuộc hẹn đã thay đổi. Vui lòng làm mới để xem cập nhật mới nhất.";
  }
  const raw = error.message || fallback;
  return typeof sanitizeUiError === "function" ? sanitizeUiError(raw, fallback, locale) : raw;
}

export function LoadingPanel({ label }: { label: string }) {
  return <p className={styles.loading} role="status">{label}</p>;
}
