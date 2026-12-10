"use client";

import Link from "next/link";
import { BarChart3 } from "lucide-react";
import { useSystemAdminAccess } from "./system-admin-access";

export function AdminDashboardNavItem({
  active,
  label,
}: {
  active: boolean;
  label: string;
}) {
  const { authorized } = useSystemAdminAccess();
  if (!authorized) return null;
  return (
    <Link
      className={`nav-item social-nav-link inline-flex items-center gap-1.5 rounded-full px-2.5 sm:px-3 h-8 lg:h-9 text-xs lg:text-[12.5px] font-semibold shrink-0 no-underline ${active ? "active" : ""}`}
      href="/admin"
      title={label}
      aria-label={label}
      aria-current={active ? "page" : undefined}
      data-tab="admin-dashboard"
      style={{
        backgroundColor: active ? "var(--accent-soft)" : "transparent",
        borderColor: active ? "var(--border-accent)" : "transparent",
        color: active ? "var(--accent-ink)" : "var(--text-sub)",
      }}
    >
      <BarChart3 size={19} className="shrink-0" aria-hidden="true" />
      <span className="nav-label whitespace-nowrap">{label}</span>
    </Link>
  );
}
