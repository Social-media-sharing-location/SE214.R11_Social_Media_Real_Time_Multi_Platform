import { assetUrl } from "./adapters.ts";

const AVATAR_PALETTES: readonly (readonly [string, string])[] = [
  ["#0f766e", "#0d9488"], // teal
  ["#047857", "#059669"], // emerald
  ["#0e7490", "#0891b2"], // cyan
  ["#3730a3", "#4f46e5"], // indigo
  ["#b45309", "#d97706"], // amber
  ["#1e293b", "#475569"], // slate
];

function hashSeed(input: string): number {
  let hash = 2166136261;
  for (let i = 0; i < input.length; i += 1) {
    hash ^= input.charCodeAt(i);
    hash = Math.imul(hash, 16777619);
  }
  return hash >>> 0;
}

export function extractMonogramInitials(name?: string): string {
  const tokens = (name ?? "").trim().match(/[\p{L}\p{N}]+/gu) ?? [];
  if (!tokens.length) return "VS";
  const initials = tokens
    .slice(0, 2)
    .map(token => Array.from(token)[0] ?? "")
    .join("")
    .toLocaleUpperCase("vi");
  return initials || "VS";
}

export function monogramAvatarDataUrl(name?: string): string {
  const trimmed = (name ?? "").trim();
  const initials = extractMonogramInitials(trimmed);
  const [from, to] = AVATAR_PALETTES[hashSeed(trimmed || initials) % AVATAR_PALETTES.length];
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="64" height="64" viewBox="0 0 64 64"><defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="${from}"/><stop offset="100%" stop-color="${to}"/></linearGradient></defs><rect width="64" height="64" rx="32" fill="url(#g)"/><text x="50%" y="52%" dominant-baseline="central" text-anchor="middle" fill="#ffffff" font-family="Be Vietnam Pro, system-ui, sans-serif" font-size="24" font-weight="700" letter-spacing="-0.02em">${initials}</text></svg>`;
  return `data:image/svg+xml;utf8,${encodeURIComponent(svg)}`;
}

export function isPlaceholderAvatar(value?: string): boolean {
  const trimmed = value?.trim();
  if (!trimmed) return true;
  return (
    trimmed.includes("share_avatar_circle.png") ||
    trimmed.startsWith("http://fixture/") ||
    /\/media\/avatar\.png(?:$|[?#])/i.test(trimmed)
  );
}

export function resolveAvatarSrc(avatar?: string, name?: string): string {
  if (isPlaceholderAvatar(avatar)) return monogramAvatarDataUrl(name);
  const resolved = assetUrl(avatar);
  return isPlaceholderAvatar(resolved) ? monogramAvatarDataUrl(name) : resolved;
}
