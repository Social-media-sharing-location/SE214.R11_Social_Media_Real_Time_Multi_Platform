import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import ts from 'typescript';
import { ApiError } from '../src/lib/api-client.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as postContract from '../src/lib/place-post-contract.ts';

const content = 'Quán ồn nhưng cà phê ngon. Mình là nhân viên ca tối ở đây.';
const scores = [
  { attributeId: 'quiet-space', attributeName: 'Không gian yên tĩnh', suggestedScore: 1, evidence: 'Quán ồn' },
  { attributeId: 'drink-quality', attributeName: 'Chất lượng đồ uống', suggestedScore: 5, evidence: 'cà phê ngon' },
];
const hint = { kind: 'WORKPLACE', evidence: 'Mình là nhân viên ca tối ở đây' };
const copy = value => JSON.parse(JSON.stringify(value));
const source = ts.transpileModule(readFileSync(new URL('../src/components/review-ai-assist.tsx', import.meta.url), 'utf8'), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
}).outputText;

function flatten(tree) {
  return Array.isArray(tree) ? tree.flatMap(flatten) : tree?.props ? [tree, ...flatten(tree.props.children)] : [tree];
}

function textOf(tree) {
  return flatten(tree).filter(value => typeof value === 'string' || typeof value === 'number').join(' ');
}

function harness({ api = {}, ...overrides } = {}) {
  const calls = [], slots = [];
  let cursor = 0, cleanup, tree;
  let props = {
    placeId: 'place-1', categoryId: 'cafe', content, friends: false, locale: 'vi',
    rows: scores.map(({ attributeId }) => ({ attributeId, score: null })),
    unavailable: false,
    onUnavailable: () => { props.unavailable = true; },
    onChange: rows => { props.rows = rows; },
    ...overrides,
  };
  const jsx = (type, props) => ({ type, props });
  const hooks = {
    useRef: initial => { const slot = cursor++; return slots[slot] ??= { current: initial }; },
    useState: initial => {
      const slot = cursor++;
      if (!(slot in slots)) slots[slot] = initial;
      return [slots[slot], value => { slots[slot] = value; }];
    },
    useLayoutEffect: effect => { cleanup ??= effect(); },
  };
  const exports = {};
  runInNewContext(source, {
    exports, AbortController,
    require: name => ({
      react: hooks,
      'react/jsx-runtime': { jsx, jsxs: jsx, Fragment: 'fragment' },
      '@/components/ui/button': { Button: 'button' },
      '@/lib/api-client': { ApiError },
      '@/lib/i18n': i18n,
      '@/lib/place-post-contract': postContract,
      '@/lib/review-assist-api': {
        suggestScores: async (...args) => { calls.push(['scores', ...args]); return api.suggestScores ? api.suggestScores(...args) : scores; },
        checkReviewPrivacy: async (...args) => { calls.push(['privacy', ...args]); return api.checkReviewPrivacy ? api.checkReviewPrivacy(...args) : [hint]; },
      },
    })[name],
  });

  function render() {
    cursor = 0;
    tree = exports.ReviewAiAssist(props);
  }
  render();
  return {
    calls, render,
    get text() { return textOf(tree); },
    get rows() { return copy(props.rows); },
    get unavailable() { return props.unavailable; },
    unmount: () => cleanup(),
    button(label, index = 0) {
      const button = flatten(tree).filter(node => node?.type === 'button' && textOf(node) === label)[index];
      assert.ok(button, `missing ${label} button`);
      return button.props;
    },
    async request() {
      const task = this.button('AI gợi ý').onClick();
      render();
      await task;
      render();
    },
  };
}

test('review assist renders cafe scores without changing rows until apply', async () => {
  const h = harness();
  await h.request();
  assert.match(h.text, /Không gian yên tĩnh\s+1 sao\s+“Quán ồn”/);
  assert.match(h.text, /Chất lượng đồ uống\s+5 sao\s+“cà phê ngon”/);
  assert.deepEqual(h.rows.map(row => row.score), [null, null]);

  h.button('Áp dụng').onClick();
  h.render();
  assert.deepEqual(h.rows.map(row => row.score), [1, null]);
  h.button('Áp dụng tất cả').onClick();
  assert.deepEqual(h.rows.map(row => row.score), [1, 5]);
});

test('review assist applies only existing rows in the selected category', async () => {
  const h = harness({ rows: [{ attributeId: 'drink-quality', score: null }, { attributeId: 'food-quality', score: 3 }],
    api: { suggestScores: () => [...scores, { ...scores[0], attributeId: 'food-quality' }] } });
  await h.request();
  assert.equal(h.button('Áp dụng').disabled, true);
  assert.equal(h.button('Áp dụng', 2).disabled, true);
  h.button('Áp dụng tất cả').onClick();
  assert.deepEqual(h.rows, [{ attributeId: 'drink-quality', score: 5 }, { attributeId: 'food-quality', score: 3 }]);
});

test('review assist checks Friends privacy in parallel and shows its quote, while Public requests only scores', async () => {
  const friends = harness({ friends: true, api: { suggestScores: () => new Promise(() => {}) } });
  void friends.request();
  assert.deepEqual(friends.calls.map(call => call.slice(0, -1)), [['scores', 'place-1', content], ['privacy', content, 'FRIENDS']]);
  friends.unmount();

  const complete = harness({ friends: true });
  await complete.request();
  assert.match(complete.text, /Nơi làm việc.*“Mình là nhân viên ca tối ở đây”/);
  assert.match(complete.text, /Bạn bè vẫn có thể nhận ra bạn/);

  const publicDraft = harness();
  await publicDraft.request();
  assert.deepEqual(publicDraft.calls.map(call => call[0]), ['scores']);
  assert.doesNotMatch(publicDraft.text, /Nơi làm việc/);
});

test('review assist disables the button for 503 and never renders scores from a partial result', async () => {
  const h = harness({ friends: true, api: { checkReviewPrivacy() { throw new ApiError('AI chưa được cấu hình', 503); } } });
  await h.request();
  assert.equal(h.button('AI gợi ý').disabled, true);
  assert.match(h.text, /AI chưa được cấu hình/);
  assert.doesNotMatch(h.text, /Áp dụng|Không gian yên tĩnh/);
  assert.deepEqual(h.rows.map(row => row.score), [null, null]);
});

test('review assist reports a retryable failure and preserves a successful privacy warning', async () => {
  const h = harness({ friends: true, api: { suggestScores() { throw new ApiError('AI failure', 502); } } });
  await h.request();
  assert.equal(h.button('AI gợi ý').disabled, false);
  assert.match(h.text, /Vui lòng thử lại/);
  assert.match(h.text, /Nơi làm việc/);
  assert.doesNotMatch(h.text, /Áp dụng/);
});

test('review assist aborts an outdated request and ignores its late 503', async () => {
  let rejectScores;
  const h = harness({ api: { suggestScores: () => new Promise((_, reject) => { rejectScores = reject; }) } });
  const pending = h.request();
  h.unmount();
  assert.equal(h.calls[0].at(-1).aborted, true);
  rejectScores(new ApiError('AI chưa được cấu hình', 503));
  await pending;
  assert.equal(h.unavailable, false);
});

test('review assist requires a place and nonblank text', () => {
  assert.equal(harness({ placeId: null }).button('AI gợi ý').disabled, true);
  assert.equal(harness({ content: '  \n ' }).button('AI gợi ý').disabled, true);
});
