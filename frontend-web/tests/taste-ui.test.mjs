import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';
import * as contract from '../src/lib/taste-contract.ts';

const jsx = (type, props) => ({ type, props });
const flatten = tree => {
  if (Array.isArray(tree)) return tree.flatMap(flatten);
  if (!tree || typeof tree !== 'object') return [];
  if (typeof tree.type === 'function') return flatten(tree.type(tree.props ?? {}));
  return [tree, ...flatten(tree.props?.children)];
};
const textOf = tree =>
  flatten(tree)
    .flatMap(n => {
      const c = n.props?.children;
      const list = Array.isArray(c) ? c : [c];
      return list.filter(x => typeof x === 'string' || typeof x === 'number').map(String);
    })
    .join(' ');
const byTestId = (tree, id) => flatten(tree).find(n => n.props?.['data-testid'] === id);

function loadTsx(relativePath, mocks) {
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL(relativePath, import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
    }).outputText,
    {
      exports,
      process: { env: {} },
      require: name => {
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name in mocks) return mocks[name];
        return new Proxy({}, { get: (_, key) => key });
      },
    },
  );
  return exports;
}

/** Minimal hooks: state lives in an array, effects run when flushed. */
function makeHarness() {
  let stateIdx = 0;
  let refIdx = 0;
  const states = [];
  const refs = [];
  const effects = [];
  const useState = init => {
    const i = stateIdx++;
    if (!(i in states)) states[i] = typeof init === 'function' ? init() : init;
    return [states[i], next => { states[i] = typeof next === 'function' ? next(states[i]) : next; }];
  };
  const useRef = init => {
    const i = refIdx++;
    if (!(i in refs)) refs[i] = { current: init };
    return refs[i];
  };
  return {
    reset() { stateIdx = 0; refIdx = 0; },
    async flushEffects() {
      while (effects.length) effects.shift()();
      await new Promise(resolve => setTimeout(resolve, 15));
    },
    react: { useState, useRef, useEffect: cb => { if (!effects.length && !states.effectRan) { states.effectRan = true; effects.push(cb); } } },
  };
}

const quiet = {
  key: 'quiet-space', label: 'Không gian yên tĩnh', official: true, interest: 0.78, strictness: -1.2,
  sentiment: -0.8, confidence: 0.77, supportingReviews: 3, evidence: ['Nhạc to quá, không học được'],
};
const music = {
  key: 'free-1', label: 'nhạc', official: false, interest: 0.3, strictness: null,
  sentiment: -0.7, confidence: 0.3, supportingReviews: 1, evidence: ['Nhạc to quá'],
};
const baseTaste = {
  aiConfigured: true, analyzedReviews: 1, totalReviews: 1,
  categoryMix: [{ categoryId: 'cafe', label: 'Cà phê', share: 1 }], aspects: [quiet, music],
};

function setup(taste, { hideFails = false } = {}) {
  const harness = makeHarness();
  const calls = { hide: [], load: 0 };
  const mod = loadTsx('../src/components/taste-profile.tsx', {
    react: harness.react,
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    '@/components/ui/button': { Button: 'button' },
    '@/lib/taste-api': {
      getMyTaste: async () => { calls.load++; return structuredClone(taste); },
      hideTasteAspect: async key => { calls.hide.push(key); if (hideFails) throw new Error('boom'); },
    },
    '@/lib/taste-contract': contract,
    '@/lib/i18n': i18n,
    './social-provider': { useSocial: () => ({ locale: 'vi', setLocale() {} }) },
  });
  const render = () => { harness.reset(); return mod.TasteProfile(); };
  return { harness, calls, render };
}

test('renders aspects with interest bar, strictness wording, category mix and the user quote as evidence', async () => {
  const { harness, render } = setup(baseTaste);
  assert.ok(byTestId(render(), 'taste-loading'));
  await harness.flushEffects();

  const tree = render();
  const text = textOf(tree);
  assert.equal(byTestId(tree, 'taste-bar-quiet-space').props.style.width, '78%');
  assert.ok(text.includes('Bạn khá khó tính về Không gian yên tĩnh'));
  assert.ok(text.includes('Vì bạn từng viết: “Nhạc to quá, không học được”'));
  assert.ok(text.includes('Bạn từng phàn nàn về nhạc')); // one supporting review: not yet a habit
  assert.ok(!text.includes('Bạn thường phàn nàn về nhạc'));
  assert.ok(text.includes('chưa đủ dữ liệu để chắc chắn')); // confidence 0.3 < 0.5 on the free aspect
  assert.ok(text.includes('Cà phê · 100%'));
  assert.equal(byTestId(tree, 'taste-ai-off'), undefined);
});

test('"Không đúng" calls the backend with the aspect key and then removes only that aspect', async () => {
  const { harness, calls, render } = setup(baseTaste);
  render();
  await harness.flushEffects();

  await byTestId(render(), 'taste-hide-quiet-space').props.onClick();

  assert.deepEqual(calls.hide, ['quiet-space']);
  const tree = render();
  assert.equal(byTestId(tree, 'taste-aspect-quiet-space'), undefined);
  assert.ok(byTestId(tree, 'taste-aspect-free-1'));
});

test('a failed "Không đúng" keeps the aspect on screen and tells the user', async () => {
  const { harness, render } = setup(baseTaste, { hideFails: true });
  render();
  await harness.flushEffects();

  await byTestId(render(), 'taste-hide-quiet-space').props.onClick();

  const tree = render();
  assert.ok(byTestId(tree, 'taste-aspect-quiet-space'));
  assert.ok(byTestId(tree, 'taste-hide-error'));
});

test('a user without reviews sees guidance on what to do, not an empty screen', async () => {
  const { harness, render } = setup({ ...baseTaste, totalReviews: 0, analyzedReviews: 0, categoryMix: [], aspects: [] });
  render();
  await harness.flushEffects();

  const tree = render();
  assert.ok(textOf(byTestId(tree, 'taste-empty')).includes('Hãy viết vài đánh giá'));
  assert.equal(byTestId(tree, 'taste-category-mix'), undefined);
});

test('without an AI key the page says so clearly', async () => {
  const { harness, render } = setup({ ...baseTaste, aiConfigured: false, analyzedReviews: 0 });
  render();
  await harness.flushEffects();

  const notice = byTestId(render(), 'taste-ai-off');
  assert.ok(notice);
  assert.ok(textOf(notice).includes('AI chưa được bật'));
});

test('shows analysis progress while some reviews are still waiting for the AI', async () => {
  const { harness, render } = setup({ ...baseTaste, analyzedReviews: 3, totalReviews: 10 });
  render();
  await harness.flushEffects();

  assert.ok(textOf(byTestId(render(), 'taste-progress')).includes('Đã phân tích 3/10 bài đánh giá'));
});

test('"thường" wording needs at least two supporting reviews, otherwise "từng"', async () => {
  const praised = { ...music, key: 'free-2', label: 'view', sentiment: 0.9 };
  const { harness, render } = setup({
    ...baseTaste,
    aspects: [{ ...music, supportingReviews: 2 }, { ...music, key: 'free-3', label: 'giá', supportingReviews: 1 },
      { ...praised, supportingReviews: 2 }, { ...praised, key: 'free-4', label: 'bàn ghế', supportingReviews: 1 }],
  });
  render();
  await harness.flushEffects();

  const text = textOf(render());
  assert.ok(text.includes('Bạn thường phàn nàn về nhạc'));
  assert.ok(text.includes('Bạn từng phàn nàn về giá'));
  assert.ok(text.includes('Bạn thường khen view'));
  assert.ok(text.includes('Bạn từng khen bàn ghế'));
});

test('B-12 & A-11: rapid double-click on "Không đúng" sends one request and pills/cards have explicit border styling', async () => {
  const harness = makeHarness();
  let hideCalls = 0;
  let finishHide;
  const mod = loadTsx('../src/components/taste-profile.tsx', {
    react: harness.react,
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    '@/components/ui/button': { Button: 'button' },
    '@/lib/taste-api': {
      getMyTaste: async () => structuredClone(baseTaste),
      hideTasteAspect: async () => {
        hideCalls += 1;
        await new Promise(resolve => { finishHide = resolve; });
      },
    },
    '@/lib/taste-contract': contract,
    '@/lib/i18n': i18n,
    './social-provider': { useSocial: () => ({ locale: 'vi', setLocale() {} }) },
  });
  const render = () => { harness.reset(); return mod.TasteProfile(); };
  render();
  await harness.flushEffects();

  const tree = render();
  const card = byTestId(tree, 'taste-aspect-quiet-space');
  assert.match(String(card.props.className), /\bborder\b/);
  assert.equal(card.props.style.backgroundColor, 'var(--surface-solid)');

  const hideBtn = byTestId(tree, 'taste-hide-quiet-space');
  const first = hideBtn.props.onClick();
  const second = hideBtn.props.onClick();
  assert.equal(hideCalls, 1, 'synchronous ref lock blocks duplicate concurrent hide requests');
  finishHide();
  await Promise.all([first, second]);
  assert.equal(byTestId(render(), 'taste-aspect-quiet-space'), undefined);
});
