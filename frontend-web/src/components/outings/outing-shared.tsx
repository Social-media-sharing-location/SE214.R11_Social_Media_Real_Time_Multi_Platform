import { ApiError } from "@/lib/api-client";
import styles from "./outings.module.css";

export function errorMessage(error: unknown, fallback: string) {
  if (!(error instanceof ApiError)) return fallback;
  if (error.status === 404) return "Không tìm thấy cuộc hẹn hoặc bạn chưa có quyền xem.";
  if (error.status === 403) return "Bạn không có quyền thực hiện thao tác này.";
  return error.message || fallback;
}

export function LoadingPanel({ label }: { label: string }) {
  return <p className={styles.loading} role="status">{label}</p>;
}
