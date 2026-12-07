import Link from "next/link";
import {
  Armchair, ArrowRight, BookOpen, Bookmark, ChevronDown, Coffee, Coins, Gift, HandHeart,
  MapPin, Music, Plug, Shirt, Sparkles, Utensils, VolumeX, Wifi, X,
} from "lucide-react";
import { motion, useReducedMotion } from "motion/react";
import { useId, useRef, useState } from "react";
import type { CopyKey } from "@/lib/i18n";
import type { AspectChip, FriendPraise, Recommendation, ReviewPreview, SuggestedPlace } from "@/lib/recommendation-contract";
import styles from "./for-you.module.css";

type Translate = (key: CopyKey, params?: Record<string, string | number>) => string;
type BookmarkProps = { saved: boolean; disabled: boolean; toggle: () => void };

const aspectIcons: Partial<Record<string, typeof Sparkles>> = {
  quiet: VolumeX, plug: Plug, wifi: Wifi, coffee: Coffee, food: Utensils, coins: Coins,
  seat: Armchair, study: BookOpen, service: HandHeart, music: Music, sparkle: Sparkles,
};

function AspectPill({ aspect }: { aspect: AspectChip }) {
  const Icon = Object.hasOwn(aspectIcons, aspect.icon) ? aspectIcons[aspect.icon] ?? Sparkles : Sparkles;
  return <span className={styles.aspectPill}><Icon size={14} aria-hidden="true" />{aspect.label}</span>;
}

function InitialAvatar({ name }: { name: string }) {
  return <span className={styles.initialAvatar} aria-hidden="true">{Array.from(name.toLocaleUpperCase())[0]}</span>;
}

function FriendPill({ praise, t, numbers }: { praise: FriendPraise; t: Translate; numbers: Intl.NumberFormat }) {
  // The chip uses the first word of the display name. The review byline shows the full display name.
  const name = praise.names[0]?.split(/\s+/u)[0];
  const label = name
    ? praise.count === 1 ? t("forYou.friendPraise", { name })
      : t("forYou.multipleFriendsPraise", { name, count: numbers.format(praise.count - 1) })
    : praise.count === 1 ? t("forYou.unnamedFriendPraise")
      : t("forYou.unnamedFriendsPraise", { count: numbers.format(praise.count) });
  return <span className={styles.friendPill}>{name && <InitialAvatar name={name} />}{label}</span>;
}

function ratingAndCount(item: SuggestedPlace, t: Translate, numbers: Intl.NumberFormat) {
  const count = t("forYou.reviewCount", { count: numbers.format(item.reviewCount) });
  return item.rating === null ? count : `${numbers.format(item.rating)}★ · ${count}`;
}

function ReviewText({ review }: { review: ReviewPreview }) {
  // Split on every stored span boundary in Unicode code points. Complaints take precedence where spans overlap.
  const chars = Array.from(review.text);
  const points = [...new Set([0, chars.length, ...review.highlights.flatMap(span => [span.start, span.end])])];
  points.sort((a, b) => a - b);
  return <p className={styles.reviewText}>{points.slice(0, -1).map((start, index) => {
    const end = points[index + 1];
    const spans = review.highlights.filter(span => span.start <= start && span.end >= end);
    const text = chars.slice(start, end).join("");
    const sentiment = spans.some(span => span.sentiment === "negative") ? "negative" : spans[0]?.sentiment;
    return sentiment ? <mark key={start} data-sentiment={sentiment}>{text}</mark> : text;
  })}</p>;
}

function ReviewPreviews({ reviews, t, numbers }: { reviews: ReviewPreview[]; t: Translate; numbers: Intl.NumberFormat }) {
  return (
    <>
      {reviews.some(review => review.highlights.length > 0) && (
        <p className={styles.legend}>
          <mark data-sentiment="positive">{t("forYou.praise")}</mark>
          <span aria-hidden="true">/</span>
          <mark data-sentiment="negative">{t("forYou.complaint")}</mark>
        </p>
      )}
      <ul className={styles.reviewList}>
        {reviews.map((review, index) => (
          <li key={index}>
            <p className={styles.reviewByline}>
              {review.authorName
                ? <><InitialAvatar name={review.authorName} /><strong>{review.authorName}</strong> <span>{t("forYou.friendReview")} · {numbers.format(review.rating)}★</span></>
                : <span>{t("forYou.anonymousReview")} · {numbers.format(review.rating)}★</span>}
            </p>
            {review.text && <ReviewText review={review} />}
          </li>
        ))}
      </ul>
    </>
  );
}

export function PlaceIcon({ category, size }: { category: string; size: number }) {
  switch (category) {
    case "cafe": return <Coffee size={size} aria-hidden="true" />;
    case "restaurant-food": return <Utensils size={size} aria-hidden="true" />;
    case "fashion-store": return <Shirt size={size} aria-hidden="true" />;
    default: return <MapPin size={size} aria-hidden="true" />;
  }
}

export function placeHref(placeId: string) {
  return `/places/${encodeURIComponent(placeId)}`;
}

function BookmarkButton({ bookmark, t, name }: { bookmark: BookmarkProps; t: Translate; name: string }) {
  return (
    <button type="button" className={styles.iconButton} aria-pressed={bookmark.saved}
      aria-label={t("forYou.saveAria", { name })} title={t(bookmark.saved ? "forYou.unsave" : "forYou.save")}
      disabled={bookmark.disabled} onClick={bookmark.toggle}>
      <Bookmark size={17} fill={bookmark.saved ? "currentColor" : "none"} aria-hidden="true" />
    </button>
  );
}

export function HeroCard({ item, t, numbers, bookmark, onHide, hidePending, onVisit }: {
  item: Recommendation;
  t: Translate;
  numbers: Intl.NumberFormat;
  bookmark: BookmarkProps;
  onHide: () => void;
  hidePending: boolean;
  onVisit: () => void;
}) {
  const reduceMotion = useReducedMotion();
  const [expanded, setExpanded] = useState(false);
  const previewsId = useId();
  const reviewCount = item.reviewPreview.length;
  return (
    <motion.article className={`${styles.card} ${styles.hero}`} aria-labelledby="for-you-hero"
      initial={reduceMotion ? false : { opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }} transition={{ duration: reduceMotion ? 0 : 0.22 }}>
      <div className={styles.heroTop}>
        <div className={styles.heroPills}>
          {item.tier && <span className={styles.tier}>{t(`forYou.tier.${item.tier}`)}</span>}
          {item.friendPraise && <FriendPill praise={item.friendPraise} t={t} numbers={numbers} />}
        </div>
        <div className={styles.actions}>
          <BookmarkButton bookmark={bookmark} t={t} name={item.name} />
          <button type="button" className={styles.iconButton} disabled={hidePending}
            aria-label={t("forYou.dismissAria", { name: item.name })} onClick={onHide}>
            <X size={17} aria-hidden="true" />
          </button>
        </div>
      </div>
      <h2 id="for-you-hero">{item.name}</h2>
      <p className={styles.meta}>
        <PlaceIcon category={item.categoryId} size={16} />{item.categoryName} · {ratingAndCount(item, t, numbers)}
      </p>
      {item.aspectChips.length > 0 && (
        <div className={styles.aspectPills}>
          {item.aspectChips.map(aspect => <AspectPill key={aspect.key} aspect={aspect} />)}
        </div>
      )}
      {item.quote && <blockquote className={styles.quote}>“{item.quote}”</blockquote>}
      {reviewCount > 0 && (
        <button type="button" className={`${styles.textAction} ${styles.reviewToggle}`} aria-controls={previewsId}
          aria-expanded={expanded} onClick={() => setExpanded(value => !value)}>
          {expanded ? t("forYou.hideReviews") : t("forYou.showReviews", { count: numbers.format(reviewCount) })}
          <ChevronDown size={15} aria-hidden="true" />
        </button>
      )}
      <Link className={styles.visit} href={placeHref(item.placeId)}
        onClick={onVisit} onAuxClick={event => { if (event.button === 1) onVisit(); }}>
        {t("forYou.visit")}<ArrowRight size={17} aria-hidden="true" />
      </Link>
      {reviewCount > 0 && <div id={previewsId} className={styles.reviewPanel} hidden={!expanded}>
        {expanded && <ReviewPreviews reviews={item.reviewPreview} t={t} numbers={numbers} />}
      </div>}
    </motion.article>
  );
}

export function PlaceCard({ item, bookmark, t, numbers, onVisit }: {
  item: SuggestedPlace;
  bookmark: BookmarkProps;
  t: Translate;
  numbers: Intl.NumberFormat;
  onVisit: () => void;
}) {
  const reduceMotion = useReducedMotion();
  return (
    <motion.article className={`${styles.card} ${styles.place}`}
      whileHover={reduceMotion ? undefined : { y: -2 }} transition={{ duration: 0.18 }}>
      <div className={styles.placeIcon} data-category={item.categoryId}>
        <PlaceIcon category={item.categoryId} size={21} />
      </div>
      <BookmarkButton bookmark={bookmark} t={t} name={item.name} />
      <Link href={placeHref(item.placeId)} className={styles.placeLink} onClick={onVisit}
        onAuxClick={event => { if (event.button === 1) onVisit(); }}>{item.name}</Link>
      <div className={styles.gridDetail}>
        {item.friendPraise ? <FriendPill praise={item.friendPraise} t={t} numbers={numbers} />
          : item.aspectChips[0] ? <AspectPill aspect={item.aspectChips[0]} />
            : <p>{ratingAndCount(item, t, numbers)}</p>}
      </div>
    </motion.article>
  );
}

export function SurpriseCard({ item, t, numbers, onReveal, onVisit, bookmark }: {
  item: SuggestedPlace;
  t: Translate;
  numbers: Intl.NumberFormat;
  onReveal: () => void;
  onVisit: () => void;
  bookmark: BookmarkProps;
}) {
  const [revealed, setRevealed] = useState(false);
  const card = useRef<HTMLDivElement>(null);
  const reduceMotion = useReducedMotion();
  return (
    <div ref={card} className={styles.surpriseSlot}>
      {revealed ? (
        <PlaceCard item={item} bookmark={bookmark} t={t} numbers={numbers} onVisit={onVisit} />
      ) : (
        <motion.button type="button" className={styles.surprise}
          whileHover={reduceMotion ? undefined : { y: -2 }} transition={{ duration: 0.18 }}
          onClick={() => {
            setRevealed(true);
            onReveal();
            requestAnimationFrame(() => card.current?.querySelector("a")?.focus());
          }}>
          <Gift size={24} aria-hidden="true" />{t("forYou.surprise")}
        </motion.button>
      )}
    </div>
  );
}
