"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, type FormEvent } from "react";
import {
  ArrowRight, ArrowUpRight, Eye, EyeOff, Flower2, Heart,
  LockKeyhole, Mail, Moon, Music2, Phone, ShieldCheck, Sparkles, Star, Sun, Trees, User,
} from "lucide-react";
import { Button } from "./ui/button";
import { Input } from "./ui/input";
import { PasswordResetDialog } from "./password-reset-dialog";
import { initialPeople } from "@/lib/data";
import { DEFAULT_LOCALE, resolveLocaleTools, translate, type CopyKey, type Locale } from "@/lib/i18n";
import { useSocial } from "./social-provider";

const vibesVi = [
  { name: "Chill thôi", icon: Music2, message: "Cứ thong thả. Tụi mình ở đây." },
  { name: "Sáng tạo", icon: Sparkles, message: "Một ý tưởng hay đang chờ bạn đấy." },
  { name: "Phiêu lưu", icon: Trees, message: "Đi đâu cũng vui, miễn là có nhau." },
];
const vibesEn = [
  { name: "Chill vibe", icon: Music2, message: "Take it slow. Your circle is right here." },
  { name: "Creative", icon: Sparkles, message: "A fresh story is waiting to be pinned." },
  { name: "Explorer", icon: Trees, message: "Every corner of Saigon feels better together." },
];

function safeLocale(social: unknown): {
  locale: Locale;
  setLocale: (next: Locale) => void;
  t: (key: CopyKey, params?: Record<string, string | number>) => string;
} {
  if (typeof resolveLocaleTools === "function") {
    return resolveLocaleTools(social as { locale?: unknown; setLocale?: (next: Locale) => void });
  }
  return {
    locale: DEFAULT_LOCALE,
    setLocale: () => {},
    t: (key, params) => (typeof translate === "function" ? translate(DEFAULT_LOCALE, key, params) : String(key)),
  };
}

export function LoginScreen() {
  const router = useRouter();
  const social = useSocial();
  const { locale, setLocale, t } = safeLocale(social);
  const { login, register, session, ready, theme, setTheme } = social;
  const isEn = locale === "en";
  const vibes = isEn ? vibesEn : vibesVi;
  const [vibe, setVibe] = useState(0);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [passwordFocused, setPasswordFocused] = useState(false);
  const [error, setError] = useState("");
  const [registering, setRegistering] = useState(() => {
    if (typeof window === "undefined") return false;
    return new URLSearchParams(window.location.search).get("mode") === "register";
  });
  const [fullName, setFullName] = useState("");
  const [phone, setPhone] = useState("");
  const [isPending, setPending] = useState(false);
  const submitting = useRef(false);
  const passwordRef = useRef<HTMLInputElement>(null);
  const stageRef = useRef<HTMLDivElement>(null);
  const isPrivate = showPassword;
  const isSurprised = passwordFocused && !showPassword;

  useEffect(() => {
    if (typeof window === "undefined") return;
    if (new URLSearchParams(window.location.search).get("mode") !== "register") return;
    const timer = window.setTimeout(() => setRegistering(true), 0);
    return () => window.clearTimeout(timer);
  }, []);

  useEffect(() => { if (ready && session) router.replace("/"); }, [ready, session, router]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting.current) return;
    submitting.current = true;
    setPending(true);
    setError("");
    try {
      if (registering) await register({ email: email.trim(), password, fullName: fullName.trim(), phone: phone.trim() });
      else await login(email.trim(), password);
      setPassword("");
      router.replace("/");
    } catch (cause) {
      const raw = cause instanceof Error ? cause.message : "";
      const localized = !isEn && /invalid credentials|bad credentials|unauthorized/i.test(raw)
        ? "Email hoặc mật khẩu chưa đúng. Vui lòng kiểm tra lại."
        : raw || (isEn ? "Could not connect. Please try again." : "Không thể kết nối. Hãy thử lại.");
      setError(localized);
      passwordRef.current?.focus();
    } finally { submitting.current = false; setPending(false); }
  }

  return (
    <div
        className="login-layout" lang={locale}
        onPointerMove={(event) => {
          if (event.pointerType === "touch" || !stageRef.current) return;
          const box = stageRef.current.getBoundingClientRect();
          const dx = event.clientX - (box.left + box.width / 2);
          const dy = event.clientY - (box.top + box.height / 2);
          const angle = Math.atan2(dy, dx);
          const distance = Math.min(Math.hypot(dx, dy) / 100, 1);
          event.currentTarget.style.setProperty("--eye-x", `${Math.cos(angle) * distance * 5.5}px`);
          event.currentTarget.style.setProperty("--eye-y", `${Math.sin(angle) * distance * 6.5}px`);
        }}
        onPointerLeave={(event) => {
          event.currentTarget.style.removeProperty("--eye-x");
          event.currentTarget.style.removeProperty("--eye-y");
        }}
      >
      <section
        className={`login-world vibe-${vibe}${isPrivate ? " is-private" : ""}${isSurprised ? " is-surprised" : ""}`}
        aria-labelledby="world-title"
      >
        <Link className="login-brand" href="/" aria-label="VibeSocial">
          <span className="login-brand-mark"><Flower2 aria-hidden="true" /></span>
          vibe<span>social</span><span className="brand-period">.</span>
        </Link>

        <div className="world-content">
          <div className="world-eyebrow"><span /> {t("login.heroBadge")}</div>
          <h2 id="world-title">
            {isEn ? (
              <>Right place.<br />Right <em>vibe.</em></>
            ) : (
              <>Đúng người.<br />Đúng <em>vibe.</em></>
            )}
          </h2>
          <p className="world-intro">{t("login.heroSubtitle")}</p>

          <div className="vibe-stage" ref={stageRef} aria-hidden="true">
            <div className="stage-orbit" />
            <Star className="stage-star" />
            <div className="hello-bubble">
              {isPrivate
                ? (isEn ? "Eyes closed!" : "Tụi mình nhắm mắt rồi!")
                : isSurprised
                  ? (isEn ? "Oh, a secret!" : "Ồ, một bí mật!")
                  : (isEn ? "Hey there!" : "Ê, chào bạn!")}
              <Heart />
            </div>
            <div className="friends-ground" />
            {[["blue", "sad"], ["purple", "anxious"], ["coral", "angry"], ["yellow", "joy"]].map(([color, emotion]) => (
              <div className={`vibe-friend friend-${color} friend-${emotion}`} key={color}>
                <span className="friend-hair" />
                <div className="friend-face">
                  <div className="friend-brows"><span /><span /></div>
                  <div className="friend-eyes">
                    {[0, 1].map((eye) => (
                      <span className="friend-eye" key={eye}>
                        <span className="friend-pupil" />
                      </span>
                    ))}
                  </div>
                  <span className="friend-smile" />
                  <span className="friend-surprise-mouth" />
                  <span className="friend-cheek" />
                </div>
              </div>
            ))}
            <span className="stage-sticker"><Sparkles /> {isEn ? "live map." : "bản đồ sống."}</span>
            <Flower2 className="stage-flower" />
          </div>

          <p className="world-caption" aria-live="polite">
            {isPrivate
              ? (isEn ? "Not peeking at your password, promise." : "Không nhìn trộm mật khẩu đâu, hứa luôn.")
              : vibes[vibe].message}
          </p>
          <fieldset className="vibe-picker">
            <legend>{isEn ? "What vibe are you bringing today?" : "Hôm nay, bạn mang vibe gì?"}</legend>
            <div>
              {vibes.map(({ name, icon: Icon }, index) => (
                <Button key={name} type="button" variant="ghost" aria-pressed={vibe === index}
                  onClick={() => setVibe(index)}>
                  <Icon aria-hidden="true" />{name}
                </Button>
              ))}
            </div>
          </fieldset>
        </div>

        <div className="world-footer">
          <div className="world-avatars" aria-hidden="true">
            {initialPeople.slice(1, 5).map((person) => (
              <img key={person.name} src={`/assets/${person.avatar}`} alt="" width={34} height={34} />
            ))}
          </div>
          <p>{isEn ? "Room for every version of your story." : "Có chỗ cho mọi phiên bản của bạn."}</p>
          <Heart aria-hidden="true" />
        </div>
      </section>

      <section className="login-form-side" aria-labelledby="login-title">
        <div className="login-guest-link flex-wrap">
          <div
            data-testid="locale-toggle"
            role="group"
            aria-label={t("shell.languageSwitch")}
            className="inline-flex items-center rounded-full p-0.5 border"
            style={{ backgroundColor: "var(--surface-subtle)", borderColor: "var(--border-subtle)" }}
          >
            <button
              type="button"
              data-testid="locale-vi"
              aria-pressed={locale === "vi"}
              onClick={() => setLocale("vi")}
              className="px-2 py-0.5 rounded-full text-[11px] font-bold border-0 cursor-pointer"
              style={{
                backgroundColor: locale === "vi" ? "var(--accent)" : "transparent",
                color: locale === "vi" ? "var(--accent-fg)" : "var(--text-sub)",
              }}
            >
              VI
            </button>
            <button
              type="button"
              data-testid="locale-en"
              aria-pressed={locale === "en"}
              onClick={() => setLocale("en")}
              className="px-2 py-0.5 rounded-full text-[11px] font-bold border-0 cursor-pointer"
              style={{
                backgroundColor: locale === "en" ? "var(--accent)" : "transparent",
                color: locale === "en" ? "var(--accent-fg)" : "var(--text-sub)",
              }}
            >
              EN
            </button>
          </div>
          <Button
            type="button"
            variant="ghost"
            size="icon"
            className="theme-toggle h-8 w-8 rounded-full"
            aria-label={t("shell.toggleTheme")}
            onClick={() => setTheme(theme === "dark" ? "light" : "dark")}
          >
            {theme === "dark" ? <Sun size={15} aria-hidden="true" /> : <Moon size={15} aria-hidden="true" />}
          </Button>
          <span>{isEn ? "Just visiting?" : "Chỉ ghé thăm?"}</span>
          <Link href="/">{isEn ? "Explore" : "Khám phá trước"} <ArrowUpRight aria-hidden="true" /></Link>
        </div>

        <div className="login-form-content">
          <div className="login-greeting" aria-hidden="true"><Sparkles /></div>
          <span className="login-kicker">{registering ? (isEn ? "JOIN THE MAP" : "CÙNG KẾT NỐI") : (isEn ? "WELCOME BACK" : "MỪNG BẠN TRỞ LẠI")}</span>
          <h1 id="login-title">{registering ? t("login.createAccount") : t("login.welcomeBack")}<span>!</span></h1>
          <p className="login-subtitle">{isEn ? "Every place story is better with you here." : "Những câu chuyện hay hơn khi có bạn."}</p>

          <Button type="button" variant="outline" className="login-demo-button" disabled={isPending} onClick={() => { setRegistering(!registering); setError(""); }}>
            <Sparkles aria-hidden="true" />
            {registering
              ? (isEn ? "Already have an account? Sign in" : "Đã có tài khoản? Đăng nhập")
              : (isEn ? "New here? Create an account" : "Chưa có tài khoản? Đăng ký")}
            <ArrowUpRight aria-hidden="true" />
          </Button>
          <div className="login-divider"><span />{isEn ? "enter your details" : "nhập thông tin của bạn"}<span /></div>

          <form onSubmit={submit} className="login-form" aria-busy={isPending}>
            {registering && <div className="login-field"><label htmlFor="login-full-name">{t("login.fullNameLabel")}</label><div className="login-input-wrap"><User aria-hidden="true" /><Input id="login-full-name" name="fullName" autoComplete="name" placeholder={isEn ? "Nguyen Van An" : "Nguyễn Văn An"} required maxLength={100} value={fullName} disabled={isPending} onChange={(event) => setFullName(event.target.value)} /></div></div>}
            {registering && <div className="login-field"><label htmlFor="login-phone">{t("login.phoneLabel")}</label><div className="login-input-wrap"><Phone aria-hidden="true" /><Input id="login-phone" name="phone" type="tel" autoComplete="tel" inputMode="tel" placeholder="0901234567" required pattern="\+?[0-9 .\-]{8,20}" maxLength={20} value={phone} disabled={isPending} onChange={(event) => { setPhone(event.target.value); setError(""); }} /></div></div>}
            <div className="login-field">
              <label htmlFor="login-email">{t("login.emailLabel")}</label>
              <div className="login-input-wrap">
                <Mail aria-hidden="true" />
                <Input id="login-email" name="email" type="email" autoComplete="username"
                  placeholder="ban@vidu.com" required maxLength={254} value={email} disabled={isPending}
                  aria-invalid={!!error} aria-describedby={error ? "login-error" : undefined}
                  onChange={(event) => { setEmail(event.target.value); setError(""); }} />
              </div>
            </div>
            <div className="login-field">
              <div className="login-password-label">
                <label htmlFor="login-password">{t("login.passwordLabel")}</label>
                {!registering && <PasswordResetDialog initialEmail={email} locale={locale} />}
              </div>
              <div className="login-input-wrap"
                onFocus={() => setPasswordFocused(true)}
                onBlur={(event) => { if (!event.currentTarget.contains(event.relatedTarget)) setPasswordFocused(false); }}>
                <LockKeyhole aria-hidden="true" />
                <Input ref={passwordRef} id="login-password" name="password"
                  type={showPassword ? "text" : "password"} autoComplete={registering ? "new-password" : "current-password"}
                  placeholder={isEn ? "Your password" : "Bí mật nhỏ của bạn"} required minLength={registering ? 8 : undefined} maxLength={128} value={password} disabled={isPending}
                  aria-invalid={!!error} aria-describedby={error ? "login-error login-demo-note" : "login-demo-note"}
                  onChange={(event) => { setPassword(event.target.value); setError(""); }} />
                <Button type="button" variant="ghost" size="icon" className="login-eye-toggle"
                  aria-label={showPassword ? t("login.hidePassword") : t("login.showPassword")} aria-pressed={showPassword}
                  onPointerDown={(event) => { if (event.button === 0) event.preventDefault(); }}
                  onClick={() => setShowPassword((visible) => !visible)}>
                  {showPassword ? <EyeOff aria-hidden="true" /> : <Eye aria-hidden="true" />}
                </Button>
              </div>
            </div>
            {error && <p className="login-error" id="login-error" role="alert">{error}</p>}
            <Button type="submit" className="login-submit" disabled={isPending}>
              {isPending ? t("login.submitting") : registering ? t("login.submitRegister") : t("login.submitSignIn")}<ArrowRight aria-hidden="true" />
            </Button>
          </form>

          <p className="login-demo-note" id="login-demo-note"><ShieldCheck aria-hidden="true" />{isEn ? "Sign in with your VibeSocial account." : "Đăng nhập bằng tài khoản VibeSocial của bạn."}</p>
          <div className="login-small-note"><span />{isEn ? "Less mindless scrolling. More real places." : "Ít lướt vô thức. Nhiều kết nối thật hơn."}</div>
        </div>

        <footer className="login-footer"><span>© 2026 VibeSocial</span><span>{isEn ? "Made for good company" : "Dành cho những cuộc gặp gỡ thật"} <Flower2 aria-hidden="true" /></span></footer>
      </section>
    </div>
  );
}
