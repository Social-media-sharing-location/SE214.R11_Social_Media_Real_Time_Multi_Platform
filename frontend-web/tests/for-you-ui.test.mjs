import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { runInNewContext } from "node:vm";
import ts from "typescript";
import * as i18n from "../src/lib/i18n.ts";

const jsx = (type, props) => ({ type, props });

function renderModule(path, mocks, globals = {}) {
  const exports = {};
  const output = ts.transpileModule(readFileSync(new URL(`../src/components/${path}`, import.meta.url), "utf8"), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
  }).outputText;
  runInNewContext(output, {
    exports, AbortController, ...globals,
    require: name => {
      if (name === "react/jsx-runtime") return { jsx, jsxs: jsx };
      if (name in mocks) return mocks[name];
      return new Proxy({}, { get: (_, key) => key === "__esModule" ? false : key });
    },
  });
  return exports;
}

function hookHarness() {
  const slots = [];
  const effects = [];
  let index = 0;
  const slot = initial => {
    const position = index++;
    if (!(position in slots)) slots[position] = initial;
    return slots[position];
  };
  const useRef = current => slot({ current });
  const changed = (previous, next) => !previous || next.some((value, pos) => !Object.is(previous[pos], value));

  return {
    reset: () => { index = 0; },
    flush: async () => {
      effects.splice(0).forEach(effect => effect());
      await Promise.resolve();
    },
    react: {
      useRef,
      useId: () => "preview-panel",
      useState: initial => {
        const cell = useRef(initial);
        return [cell.current, next => { cell.current = typeof next === "function" ? next(cell.current) : next; }];
      },
      useCallback: (fn, deps) => {
        const cell = slot({});
        if (changed(cell.deps, deps)) Object.assign(cell, { deps, fn });
        return cell.fn;
      },
      useMemo: compute => compute(),
      useEffect: (effect, deps) => {
        const cell = slot({});
        if (changed(cell.deps, deps)) {
          cell.deps = deps;
          effects.push(() => { cell.cleanup?.(); cell.cleanup = effect(); });
        }
      },
    },
  };
}

function find(node, predicate) {
  if (Array.isArray(node)) return node.map(child => find(child, predicate)).find(Boolean);
  if (!node || typeof node !== "object") return undefined;
  if (predicate(node)) return node;
  return find(node.props?.children, predicate);
}

function renderChildren(node) {
  if (Array.isArray(node)) return node.map(renderChildren);
  if (!node || typeof node !== "object") return node;
  if (typeof node.type === "function") return renderChildren(node.type(node.props));
  return { ...node, props: { ...node.props, children: renderChildren(node.props?.children) } };
}

function setup({ locale = "vi", learnedModel, preference = { enabled: true } } = {}) {
  const harness = hookHarness();
  const items = ["Lặng", "Góc Sách"].map(name => ({
    placeId: name, name, categoryId: "cafe", categoryName: "Cà phê", rating: 4.7,
    score: 0.6, tier: "strong", quote: "Ngồi học rất yên tĩnh.", reviewCount: 4,
    friendPraise: name === "Lặng" ? { names: ["Minh Học Bài"], count: 1 } : null,
    aspectChips: [{ key: "quiet", label: "Yên tĩnh", icon: "quiet" }, { key: "socket", label: "Nhiều ổ cắm", icon: "plug" }],
    reviewPreview: [
      { authorName: "Minh Học Bài", rating: 5, text: "😀 Yên tĩnh, hơi nóng.", highlights: [
        { start: 2, end: 10, sentiment: "positive" }, { start: 12, end: 20, sentiment: "negative" },
      ] },
      { authorName: null, rating: 4, text: "Có chỗ ngồi.", highlights: [] },
    ],
    distanceMeters: null, reasons: ["4 bài đánh giá tích cực"], shortReason: "4 đánh giá tốt",
  }));
  const queries = [];
  const writes = [];
  let confirmHide;
  let confirmUndo;
  let locationCallback;
  const api = {
    getProactivePreference: async () => preference.enabled,
    setProactivePreference: async enabled => {
      writes.push(["proactive", enabled]);
      preference.enabled = enabled;
      return enabled;
    },
    getRecommendations: async query => {
      queries.push(query);
      return { items, surprise: null, profileConfidence: 0.4, modelVersion: "test", learnedModel };
    },
    getSavedPlaces: async () => [],
    logRecommendationEvents: async () => {},
    dismissRecommendation: async id => {
      writes.push(["dismiss", id]);
      await new Promise(resolve => { confirmHide = resolve; });
    },
    undoRecommendationDismissal: async id => {
      writes.push(["undo", id]);
      await new Promise(resolve => { confirmUndo = resolve; });
    },
  };
  const { useForYou } = renderModule("for-you/use-for-you.ts", {
    react: harness.react, "@/lib/recommendation-api": api,
  }, { navigator: { geolocation: { getCurrentPosition: callback => { locationCallback = callback; } } } });
  const components = {
    "./for-you/intent-chips": renderModule("for-you/intent-chips.tsx", {}),
    "./for-you/place-cards": renderModule("for-you/place-cards.tsx", {
      react: harness.react,
      "motion/react": { motion: { article: "article" }, useReducedMotion: () => true },
    }),
    "./for-you/undo-toast": renderModule("for-you/undo-toast.tsx", {}),
    "./for-you/taste-drawer": renderModule("for-you/taste-drawer.tsx", {
      react: harness.react,
      "@/lib/taste-contract": { percent: value => Math.round(value * 100) },
      "@/lib/recommendation-api": api,
    }),
  };
  const { ForYouRecommendations } = renderModule("for-you-recommendations.tsx", {
    "@/lib/i18n": i18n,
    "@/components/social-provider": { useSocial: () => ({ locale }) },
    "./for-you/use-for-you": { useForYou },
    ...components,
  });
  function render() {
    harness.reset();
    const page = ForYouRecommendations();
    const child = component => {
      const node = find(page, value => value.type === component);
      return node && component(node.props);
    };
    return {
      hero: child(components["./for-you/place-cards"].HeroCard),
      chips: child(components["./for-you/intent-chips"].IntentChips),
      toast: child(components["./for-you/undo-toast"].UndoToast),
      grid: child(components["./for-you/place-cards"].PlaceCard),
      drawer: child(components["./for-you/taste-drawer"].TasteDrawer),
    };
  }
  async function start() {
    render();
    await harness.flush();
  }
  return {
    start, render, queries, writes, items, flush: harness.flush,
    confirmHide: () => confirmHide(),
    confirmUndo: () => confirmUndo(),
    requestLocation: () => locationCallback,
  };
}

const byText = (tree, type, label) => find(tree, node => node.type === type && node.props.children?.includes?.(label));
const settle = () => new Promise(resolve => setImmediate(resolve));

test("the collapsed taste drawer shows localized model status only for an active learned model", async () => {
  const defaults = setup({ learnedModel: null });
  await defaults.start();
  assert.equal(find(defaults.render().drawer, node => typeof node.props?.children === "string" &&
    node.props.children.includes("Gợi ý đã học")), undefined);

  const trainedAt = new Date(Date.now() - (48 * 60 + 5) * 60_000).toISOString();
  for (const [locale, label] of [
    ["vi", "Gợi ý đã học từ 450 lượt tương tác · cập nhật 2 ngày trước"],
    ["en", "Recommendations learned from 450 interactions · updated 2 days ago"],
  ]) {
    const ui = setup({ locale, learnedModel: { samples: 450, trainedAt } });
    await ui.start();
    const drawer = ui.render().drawer;
    assert.equal(drawer.type, "details");
    assert.equal(drawer.props.open, undefined);
    assert.ok(byText(find(drawer, node => node.type === "summary"), "span", label));
  }
});

test("the taste drawer loads a default-on switch, saves opt-out and reloads the saved value", async () => {
  const preference = { enabled: true };
  const toggle = tree => find(tree, node => node.props?.role === "switch");
  async function open(ui) {
    await ui.start();
    assert.equal(toggle(renderChildren(ui.render().drawer)), undefined);
    ui.render().drawer.props.onToggle({ currentTarget: { open: true } });
    const loading = renderChildren(ui.render().drawer);
    assert.ok(byText(loading, "label", "Báo khi có quán mới hợp gu"));
    assert.equal(toggle(loading).props.disabled, true);
    await ui.flush();
  }

  const ui = setup({ preference });
  await open(ui);
  const input = toggle(renderChildren(ui.render().drawer));
  assert.equal(input.props.checked, true);
  assert.equal(input.props.disabled, false);
  input.props.onChange({ currentTarget: { checked: false } });
  await settle();
  assert.equal(toggle(renderChildren(ui.render().drawer)).props.checked, false);
  assert.deepEqual(ui.writes, [["proactive", false]]);

  const reopened = setup({ preference });
  await open(reopened);
  assert.equal(toggle(renderChildren(reopened.render().drawer)).props.checked, false);
});

test("the hero hides after server confirmation and the toast restores it after undo", async () => {
  const ui = setup();
  await ui.start();
  const first = ui.render();
  assert.ok(byText(first.hero, "h2", "Lặng"));
  find(first.hero, node => node.props?.["aria-label"] === "Ẩn gợi ý Lặng").props.onClick();
  assert.ok(byText(ui.render().hero, "h2", "Lặng"));
  ui.confirmHide();
  await settle();
  const hidden = ui.render();
  assert.ok(byText(hidden.hero, "h2", "Góc Sách"));
  assert.ok(byText(hidden.toast, "span", "Đã ẩn"));
  byText(hidden.toast, "button", "Hoàn tác").props.onClick();
  assert.ok(byText(ui.render().hero, "h2", "Góc Sách"));
  ui.confirmUndo();
  await settle();
  const restored = ui.render();
  assert.ok(byText(restored.hero, "h2", "Lặng"));
  assert.equal(restored.toast, undefined);
  assert.deepEqual(ui.writes, [["dismiss", "Lặng"], ["undo", "Lặng"]]);
});

test("reduced motion disables hero entrance and only one quote is rendered", async () => {
  const ui = setup();
  await ui.start();
  const { hero } = ui.render();
  assert.equal(hero.props.initial, false);
  assert.equal(hero.props.transition.duration, 0);
  const quotes = hero.props.children.filter(node => node?.type === "blockquote");
  assert.equal(quotes.length, 1);
  assert.ok(byText(quotes[0], "blockquote", "Ngồi học rất yên tĩnh."));
});

test("hero shows the friend and aspect chips, then toggles review excerpts and stored highlights inline", async () => {
  const ui = setup();
  await ui.start();
  const collapsed = renderChildren(ui.render().hero);
  assert.ok(byText(collapsed, "span", "Minh khen"));
  assert.ok(byText(collapsed, "span", "Yên tĩnh"));
  assert.ok(byText(collapsed, "span", "Nhiều ổ cắm"));
  const toggle = byText(collapsed, "button", "Xem 2 review");
  assert.equal(toggle.props["aria-expanded"], false);
  const panelId = toggle.props["aria-controls"];
  assert.equal(find(collapsed, node => node.props?.id === panelId).props.hidden, true);
  toggle.props.onClick();

  const expanded = renderChildren(ui.render().hero);
  assert.equal(find(expanded, node => node.props?.id === panelId).props.hidden, false);
  assert.ok(byText(expanded, "strong", "Minh Học Bài"));
  assert.ok(byText(expanded, "span", "Một người dùng"));
  assert.equal(byText(expanded, "mark", "Yên tĩnh").props["data-sentiment"], "positive");
  assert.equal(byText(expanded, "mark", "hơi nóng").props["data-sentiment"], "negative");
  byText(expanded, "button", "Thu gọn").props.onClick();
  assert.equal(find(ui.render().hero, node => node.props?.id === panelId).props.hidden, true);
});

test("grid shows one specific chip and falls back to stars and review count", async () => {
  const ui = setup();
  await ui.start();
  const aspect = renderChildren(ui.render().grid);
  assert.ok(byText(aspect, "span", "Yên tĩnh"));
  assert.equal(byText(aspect, "span", "Nhiều ổ cắm"), undefined);
  ui.items[1].friendPraise = { names: ["Lan Ăn Ngon", "Minh Học Bài"], count: 2 };
  const friend = renderChildren(ui.render().grid);
  assert.ok(byText(friend, "span", "Lan và 1 bạn khen"));
  assert.equal(byText(friend, "span", "Yên tĩnh"), undefined);
  ui.items[1].friendPraise = null;
  ui.items[1].aspectChips = [];
  assert.ok(byText(renderChildren(ui.render().grid), "p", "4,7★ · 4 review"));
});

test("intent toggles and location is requested only by the nearby button", async () => {
  const ui = setup();
  await ui.start();
  assert.equal(ui.requestLocation(), undefined);
  byText(ui.render().chips, "button", "Học bài").props.onClick();
  await settle();
  assert.equal(ui.queries.at(-1).intent, "study");
  assert.equal(ui.requestLocation(), undefined);
  byText(ui.render().chips, "button", "Ưu tiên gần tôi").props.onClick();
  ui.requestLocation()({ coords: { latitude: 10, longitude: 106 } });
  await settle();
  assert.equal(ui.queries.at(-1).origin.latitude, 10);
  assert.equal(ui.queries.at(-1).intent, "study");
  byText(ui.render().chips, "button", "Học bài").props.onClick();
  await settle();
  assert.equal(ui.queries.at(-1).intent, undefined);
  assert.equal(ui.queries.at(-1).origin, undefined);
});
