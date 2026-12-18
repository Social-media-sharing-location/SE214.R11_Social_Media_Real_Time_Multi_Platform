"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { ArrowRight, CalendarDays, MapPin, Plus, Search, UsersRound } from "lucide-react";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { useSocial } from "@/components/social-provider";
import type { Locale } from "@/lib/i18n";
import { outingsApi } from "@/lib/outings-api";
import { outingHref, type Outing } from "@/lib/outings-contract";
import { CriteriaFields, formatOutingDate, purposeLabel, readCriteria, useOutingArea } from "./outing-criteria";
import { errorMessage, LoadingPanel } from "./outing-shared";
import styles from "./outings.module.css";

function statusLabel(outing: Outing, locale: Locale = "vi") {
  const isEn = locale === "en";
  if (outing.cancelled) return isEn ? "Cancelled" : "Đã hủy";
  if (outing.memberStatus === "invited") return isEn ? "New invite" : "Lời mời mới";
  if (outing.memberStatus === "declined") return isEn ? "Declined" : "Đã từ chối";
  if (outing.memberStatus === "withdrawn") return isEn ? "Left group" : "Đã rời nhóm";
  if (outing.round?.status === "finalized") return isEn ? "Finalized" : "Đã chốt quán";
  if (outing.round?.needsNewRound) return isEn ? "Needs new round" : "Cần lượt mới";
  if (outing.round?.status === "open") return isEn ? "Voting open" : "Đang bình chọn";
  return isEn ? "Gathering group" : "Đang tập hợp nhóm";
}

function OutingList({ locale }: { locale: Locale }) {
  const isEn = locale === "en";
  const [outings, setOutings] = useState<Outing[] | null>(null);
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const signal = AbortSignal.any([controller.signal, AbortSignal.timeout(20_000)]);
    outingsApi.list(signal).then(setOutings, failure => {
      if (!controller.signal.aborted) {
        setLoadError(
          errorMessage(
            failure,
            isEn ? "Could not load outings." : "Không tải được danh sách cuộc hẹn.",
            locale,
          ),
        );
      }
    });
    return () => controller.abort();
  }, [attempt, isEn, locale]);

  return (
    <section className={styles.panel} aria-labelledby="outings-list">
      <div className={styles.sectionTitle}>
        <CalendarDays aria-hidden="true" size={20} />
        <h2 id="outings-list">{isEn ? "Your outings" : "Cuộc hẹn của bạn"}</h2>
      </div>
      {loadError ? (
        <div className={styles.stack}>
          <p role="alert" className={styles.error}>{loadError}</p>
          <button className={styles.button} type="button" onClick={() => { setLoadError(""); setAttempt(value => value + 1); }}>
            {isEn ? "Retry" : "Thử lại"}
          </button>
        </div>
      ) : outings === null ? (
        <LoadingPanel label={isEn ? "Loading outings…" : "Đang tải cuộc hẹn…"} />
      ) : outings.length === 0 ? (
        <div className={styles.empty}>
          <UsersRound aria-hidden="true" size={26} />
          <p>
            {isEn
              ? "No outings yet. Create one to invite friends and pick a place together."
              : "Chưa có cuộc hẹn. Tạo buổi hẹn để mời bạn bè cùng chọn quán."}
          </p>
        </div>
      ) : (
        <ul className={styles.outingList}>
          {outings.map(outing => (
            <li key={outing.id}>
              <Link href={outingHref(outing.id)} className={styles.outingRow}>
                <div>
                  <span className={styles.badge}>{statusLabel(outing, locale)}</span>
                  <h3>{purposeLabel(outing.criteria.purpose, locale)}</h3>
                  <p className={styles.inline}><MapPin size={14} aria-hidden="true" /> {outing.criteria.area}</p>
                  <p className={styles.muted}><time dateTime={outing.criteria.scheduledAt}>{formatOutingDate(outing.criteria.scheduledAt, locale)}</time></p>
                </div>
                <ArrowRight size={18} aria-hidden="true" />
              </Link>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function searchKey(value: string) {
  return value.toLocaleLowerCase("vi").normalize("NFD").replace(/\p{Diacritic}/gu, "").replace(/đ/g, "d");
}

function NewOutingForm({ locale }: { locale: Locale }) {
  const isEn = locale === "en";
  const { people, friends, loading, error, refreshData } = useSocial();
  const router = useRouter();
  const [selected, setSelected] = useState<string[]>([]);
  const [query, setQuery] = useState("");
  const [purpose, setPurpose] = useState("chill");
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState("");
  const area = useOutingArea();
  const running = useRef(false);
  const friendIds = new Set(friends);
  const allFriends = people.filter(person => friendIds.has(person.id));
  const activeSelected = selected.filter(id => friendIds.has(id));
  const displayed = allFriends.filter(person => searchKey(person.name).includes(searchKey(query.trim())));

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (running.current || !area.canSubmit) return;
    setFormError("");
    if (activeSelected.length === 0) {
      setFormError(isEn ? "Please select at least one friend." : "Hãy chọn ít nhất một người bạn.");
      return;
    }
    running.current = true;
    setSaving(true);
    try {
      const outing = await outingsApi.create(activeSelected, readCriteria(new FormData(event.currentTarget), locale));
      router.push(outingHref(outing.id));
    } catch (failure) {
      setFormError(
        errorMessage(
          failure,
          isEn ? "Could not create this outing." : "Không tạo được cuộc hẹn.",
          locale,
        ),
      );
      setSaving(false);
      running.current = false;
    }
  }

  return (
    <section className={styles.panel} aria-labelledby="new-outing">
      <div className={styles.sectionTitle}>
        <Plus aria-hidden="true" size={20} />
        <h2 id="new-outing">{isEn ? "Create outing" : "Tạo cuộc hẹn"}</h2>
      </div>
      <form className={styles.stack} onSubmit={submit} aria-busy={saving}>
        <fieldset disabled={saving} className={styles.stack}>
          <legend>{isEn ? "Invite friends" : "Mời bạn tham gia"}</legend>
          <label className={styles.searchLabel}>
            <span className={styles.srOnly}>{isEn ? "Search friends" : "Tìm trong danh sách bạn bè"}</span>
            <Search size={16} aria-hidden="true" />
            <input
              type="search"
              value={query}
              onChange={event => setQuery(event.target.value)}
              placeholder={isEn ? "Search friends" : "Tìm trong danh sách bạn bè"}
            />
          </label>
          <div className={styles.friendList}>
            {displayed.map(person => (
              <label key={person.id} className={styles.checkRow}>
                <input type="checkbox" checked={activeSelected.includes(person.id)} onChange={event => {
                  const checked = event.target.checked;
                  setSelected(current => checked ? [...current, person.id] : current.filter(id => id !== person.id));
                }} />
                {person.name}
              </label>
            ))}
            {displayed.length === 0 && (
              <p className={styles.muted}>
                {loading
                  ? (isEn ? "Loading friends…" : "Đang tải bạn bè…")
                  : allFriends.length === 0
                    ? (isEn ? "You have no friends to invite yet." : "Bạn chưa có bạn bè để mời.")
                    : (isEn ? "No matching friends found." : "Không tìm thấy bạn theo tên này.")}
              </p>
            )}
          </div>
          {error && allFriends.length === 0 && (
            <button className={styles.button} type="button" onClick={() => void refreshData()}>
              {isEn ? "Reload friends" : "Tải lại bạn bè"}
            </button>
          )}
          <p className={styles.muted} aria-live="polite">
            {isEn ? `${activeSelected.length} friend(s) selected` : `${activeSelected.length} bạn được chọn`}
          </p>
        </fieldset>
        <fieldset disabled={saving}>
          <legend>{isEn ? "Outing details" : "Thông tin cuộc hẹn"}</legend>
          <CriteriaFields area={area} suggestedSize={activeSelected.length + 1} purpose={purpose} onPurposeChange={setPurpose} locale={locale} />
        </fieldset>
        {formError && <p className={styles.error} role="alert">{formError}</p>}
        <button className={styles.primary} type="submit" disabled={saving || !area.canSubmit || allFriends.length === 0}>
          {saving
            ? (isEn ? "Sending invites…" : "Đang gửi lời mời…")
            : (isEn ? "Create & send invites" : "Tạo và gửi lời mời")}
          <ArrowRight size={16} aria-hidden="true" />
        </button>
      </form>
    </section>
  );
}

export function OutingHub() {
  const { session, locale: rawLocale } = useSocial();
  const locale: Locale = rawLocale === "en" ? "en" : "vi";
  const isEn = locale === "en";
  if (!session) return null;
  return (
    <section className={styles.page} aria-labelledby="outings-heading" lang={locale} key={session.accountId}>
      <header className={styles.hero}>
        <span className={styles.heroIcon}><MapPin size={26} aria-hidden="true" /></span>
        <div>
          <h1 id="outings-heading">{isEn ? "Group Outings" : "Chọn quán cùng bạn"}</h1>
          <p>
            {isEn
              ? "Invite friends, match group-friendly spots, and vote together."
              : "Mời bạn bè, tìm quán hợp nhóm và bình chọn cho buổi hẹn."}
          </p>
        </div>
      </header>
      <div className={styles.hubLayout}>
        <NewOutingForm locale={locale} />
        <OutingList locale={locale} />
      </div>
    </section>
  );
}
