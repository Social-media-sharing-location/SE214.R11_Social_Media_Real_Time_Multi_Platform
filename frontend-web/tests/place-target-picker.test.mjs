import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as apiClient from '../src/lib/api-client.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as proposalContract from '../src/lib/proposal-contract.ts';
import * as postContract from '../src/lib/place-post-contract.ts';
import * as uiError from '../src/lib/ui-error.ts';

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

const place = (overrides = {}) => ({
  id: 'place-1', name: 'Cà phê Góc Sân', primaryCategoryId: 'cafe', secondaryCategoryIds: [],
  businessStatus: 'ACTIVE', recordStatus: 'ACTIVE',
  location: { address: '227 Nguyễn Văn Cừ', latitude: 10.77, longitude: 106.66 }, ...overrides,
});
const proposal = (overrides = {}) => ({
  id: 'proposal-1', status: 'PENDING', name: 'Quán chờ duyệt', primaryCategoryId: 'cafe',
  imageIds: ['media-1'], address: '12 Lê Lợi', createdAt: '2026-11-23T00:00:00Z', ...overrides,
});
const placePage = content => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1, last: true });

function memoryStorage(seed = {}) {
  const data = new Map(Object.entries(seed));
  return { getItem: key => data.get(key) ?? null, setItem: (key, value) => data.set(key, String(value)), removeItem: key => data.delete(key) };
}

function pickerHarness({ respond, postType = 'SHARE', selected = null, accountId = 'user-1', locale = 'vi', sessionStorage = memoryStorage() } = {}) {
  const slots = [], effects = [], calls = [], chosen = [];
  let cursor = 0, nodes = [];
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useCallback: fn => fn,
    useMemo: fn => fn(),
    useEffect: (callback, deps) => {
      const i = cursor++, old = slots[i];
      if (!old || deps.some((value, index) => !Object.is(value, old.deps[index]))) {
        slots[i] = { deps, cleanup: old?.cleanup };
        effects.push(() => { slots[i].cleanup?.(); slots[i].cleanup = callback(); });
      }
    },
  };
  const api = {
    async request(path, options = {}) {
      calls.push({ path, ...options });
      return respond(path, options);
    },
  };
  const exports = {}, jsx = (type, props) => ({ type, props });
  const icon = name => `icon:${name}`;
  runInNewContext(ts.transpileModule(readFileSync(new URL('../src/components/place-target-picker.tsx', import.meta.url), 'utf8'),
    { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } }).outputText, {
    exports, Error, URL, setTimeout, clearTimeout, AbortController, Promise, queueMicrotask,
    window: { sessionStorage }, require: name => name === 'react' ? hooks
      : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx, Fragment: 'fragment' }
      : name.includes('api-client') ? { api, ApiError: apiClient.ApiError, SessionChangedError: apiClient.SessionChangedError }
      : name.includes('lib/i18n') ? i18n
      : name.includes('place-contract') ? placeContract
      : name.includes('proposal-contract') ? proposalContract
      : name.includes('place-post-contract') ? postContract
      : name.includes('ui-error') ? uiError
      : name.includes('ui/button') ? { Button: 'button' }
      : name.includes('ui/input') ? { Input: 'input' }
      : name.includes('ui/dialog') ? { Dialog: 'dialog', DialogContent: 'dialog-content', DialogHeader: 'dialog-header', DialogDescription: 'dialog-description', DialogTitle: 'dialog-title' }
      : name.includes('lucide-react') ? { Check: icon('check'), MapPin: icon('pin'), Search: icon('search') }
      : {},
  });
  function flatten(tree) { return Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : []; }
  function textOf(node) {
    const parts = [];
    const walk = value => {
      if (typeof value === 'string' || typeof value === 'number') parts.push(String(value));
      else if (Array.isArray(value)) value.forEach(walk);
      else if (value && typeof value === 'object') walk(value.props?.children);
    };
    walk(node.props?.children);
    return parts.join(' ');
  }
  const h = {
    calls,
    chosen,
    postType,
    render() {
      cursor = 0;
      nodes = flatten(exports.PlaceTargetPicker({
        open: true, onOpenChange: () => {}, postType: h.postType, selected,
        accountId, locale, onSelect: target => chosen.push(target),
      }));
      for (const run of effects.splice(0)) run();
      return nodes;
    },
    nodes: (predicate = () => true) => nodes.filter(predicate),
    node: predicate => nodes.find(predicate),
    placeButtons() { return nodes.filter(node => node.type === 'button' && node.props?.['data-place-id']); },
    async type(value) {
      nodes.find(node => node.props?.id === 'placeTargetSearch').props.onChange({ target: { value } });
      h.render();
      await sleep(340);
      h.render();
      await sleep(0);
      h.render();
    },
    openProposalTab() {
      nodes.find(node => node.props?.id === 'placeTargetTabProposal').props.onClick();
      h.render();
    },
    async verifyProposal(id) {
      nodes.find(node => node.props?.id === 'proposalTargetInput').props.onChange({ target: { value: id } });
      h.render();
      const verify = nodes.find(node => node.props?.id === 'proposalTargetVerify');
      if (typeof verify.props.onClick === 'function') verify.props.onClick();
      else nodes.find(node => node.type === 'form').props.onSubmit({ preventDefault() {} });
      for (let i = 0; i < 5; i++) { await sleep(0); h.render(); }
    },
    text(role) { return nodes.filter(node => node.props?.role === role).map(textOf).join(' '); },
    alerts() { return nodes.filter(node => node.props?.role === 'alert').map(textOf); },
  };
  h.render(); h.render();
  return h;
}

test('AC1 / FR-08: Place search hits the live GET /api/places query and selects an approved place', async () => {
  const h = pickerHarness({ respond: () => placePage([place()]) });
  await h.type('Góc Sân');
  const search = h.calls.filter(call => call.path.startsWith('/api/places?')).at(-1);
  assert.equal(search.path, '/api/places?q=G%C3%B3c%20S%C3%A2n&page=0&size=20');
  const button = h.placeButtons().find(node => node.props['data-place-id'] === 'place-1');
  assert.ok(button, 'matching place is listed');
  assert.equal(button.props.disabled, false);
  button.props.onClick();
  assert.equal(h.chosen.length, 1);
  assert.equal(h.chosen[0].kind, 'place');
  assert.equal(h.chosen[0].place.id, 'place-1');
});

test('AC1 / Review Focus #3: closed places are blocked per business status and post type', async () => {
  const places = [
    place({ id: 'open', name: 'Quán mở' }),
    place({ id: 'temp', name: 'Quán tạm đóng', businessStatus: 'TEMPORARILY_CLOSED' }),
    place({ id: 'gone', name: 'Quán đóng hẳn', businessStatus: 'PERMANENTLY_CLOSED' }),
  ];
  const review = pickerHarness({ respond: () => placePage(places), postType: 'REVIEW' });
  await review.type('Quán');
  const byId = id => review.placeButtons().find(node => node.props['data-place-id'] === id);
  assert.equal(byId('open').props.disabled, false);
  assert.equal(byId('temp').props.disabled, true, 'REVIEW cannot post to a temporarily closed place');
  assert.equal(byId('gone').props.disabled, true);
  assert.equal(byId('temp').props['aria-describedby'], 'place-target-hint-temp');
  assert.ok(review.placeButtons().length === 3);

  const share = pickerHarness({ respond: () => placePage(places), postType: 'SHARE' });
  await share.type('Quán');
  const shareTemp = share.placeButtons().find(node => node.props['data-place-id'] === 'temp');
  const shareGone = share.placeButtons().find(node => node.props['data-place-id'] === 'gone');
  assert.equal(shareTemp.props.disabled, false, 'SHARE is allowed on a temporarily closed place');
  assert.equal(shareGone.props.disabled, true);
});

test('AC1 / Review Focus #3: proposal tab lists recent PENDING proposals and rejects non-PENDING IDs', async () => {
  const recent = proposal();
  const storage = memoryStorage({ 'vibesocial.recentProposals.user-1': JSON.stringify([recent]) });
  const h = pickerHarness({
    accountId: 'user-1',
    sessionStorage: storage,
    respond: path => (path === '/api/place-proposals/proposal-9'
      ? proposal({ id: 'proposal-9', status: 'APPROVED', placeId: 'place-9', latitude: 10.77, longitude: 106.7 })
      : proposal({ id: 'proposal-8' })),
  });
  h.openProposalTab();
  const recentButton = h.nodes().find(node => node.props?.['data-proposal-id'] === 'proposal-1');
  assert.ok(recentButton, 'recent pending proposal is listed from sessionStorage');
  recentButton.props.onClick();
  assert.equal(h.chosen.at(-1).kind, 'proposal');

  await h.verifyProposal('proposal-9');
  assert.ok(h.alerts().some(text => /đã được xử lý/.test(text)), 'decided proposal is rejected with an alert');
  assert.equal(h.chosen.length, 1, 'rejected proposal is never selected');

  await h.verifyProposal('proposal-8');
  assert.equal(h.calls.at(-1).path, '/api/place-proposals/proposal-8');
  assert.equal(h.chosen.at(-1).proposal.id, 'proposal-8');
});

test('search failures surface an alert instead of silently dropping the list', async () => {
  const h = pickerHarness({ respond: () => { throw new apiClient.ApiError('Không tải được danh sách địa điểm.', 500); } });
  await h.type('lỗi');
  assert.ok(h.alerts().some(text => text.includes('Không tải được danh sách địa điểm.')));
});

// --- SE214-27 deep review fixes -------------------------------------------------

test('Minor #12: an empty search omits the q parameter entirely', async () => {
  const h = pickerHarness({ respond: () => placePage([place()]) });
  await h.type('   ');
  const search = h.calls.filter(call => call.path.startsWith('/api/places?')).at(-1);
  assert.ok(search, 'the browse list still loads');
  assert.equal(search.path, '/api/places?page=0&size=20');
});

test('Minor #12: Enter in the proposal field verifies instead of doing nothing', async () => {
  const h = pickerHarness({
    respond: path => path.startsWith('/api/places') ? placePage([]) : { id: 'proposal-9', status: 'PENDING', name: 'Quán', primaryCategoryId: 'cafe', imageIds: ['media-1'], address: 'A', createdAt: '2026-11-23T00:00:00Z' },
  });
  h.openProposalTab();
  const input = h.node(node => node.props?.id === 'proposalTargetInput');
  input.props.onChange({ target: { value: 'proposal-9' } });
  h.render();
  const form = h.node(node => node.type === 'form');
  assert.ok(form, 'the proposal id field is wrapped in a form');
  form.props.onSubmit({ preventDefault() {} });
  for (let i = 0; i < 5; i++) { await sleep(0); h.render(); }
  assert.equal(h.chosen.length, 1, 'submitting the form verifies and selects the proposal');
  assert.equal(h.chosen[0].proposal.id, 'proposal-9');
});

test('F3 & F7: picker rows auto-expand with localized labels and sanitize 5xx server failures', async () => {
  const recent = proposal({ primaryCategoryId: 'restaurant-food' });
  const storage = memoryStorage({ 'vibesocial.recentProposals.user-1': JSON.stringify([recent]) });
  const vi = pickerHarness({
    locale: 'vi',
    sessionStorage: storage,
    respond: () => placePage([place({ primaryCategoryId: 'cafe' })]),
  });
  await vi.type('Góc');
  const placeBtn = vi.placeButtons()[0];
  assert.match(placeBtn.props.className, /\bh-auto\b/);
  assert.match(placeBtn.props.className, /\bwhitespace-normal\b/);
  assert.match(placeBtn.props.className, /\bitems-start\b/);
  assert.ok(JSON.stringify(placeBtn).includes('Cà phê'));
  assert.ok(JSON.stringify(placeBtn).includes('Đang hoạt động'));

  vi.openProposalTab();
  const proposalBtnVi = vi.node(node => node.props?.['data-proposal-id'] === 'proposal-1');
  assert.match(proposalBtnVi.props.className, /\bh-auto\b/);
  assert.match(proposalBtnVi.props.className, /\bwhitespace-normal\b/);
  assert.ok(JSON.stringify(proposalBtnVi).includes('Nhà hàng / Ẩm thực'));
  assert.ok(JSON.stringify(proposalBtnVi).includes('Đang chờ duyệt'));

  const en = pickerHarness({
    locale: 'en',
    sessionStorage: storage,
    respond: () => placePage([place({ primaryCategoryId: 'cafe' })]),
  });
  await en.type('Góc');
  const placeBtnEn = en.placeButtons()[0];
  assert.ok(JSON.stringify(placeBtnEn).includes('Café'));
  assert.ok(JSON.stringify(placeBtnEn).includes('Active'));
  en.openProposalTab();
  const proposalBtnEn = en.node(node => node.props?.['data-proposal-id'] === 'proposal-1');
  assert.ok(JSON.stringify(proposalBtnEn).includes('Pending review'));

  const leaky = pickerHarness({
    locale: 'vi',
    respond: () => {
      throw new apiClient.ApiError('Internal error: No fallback available.', 500);
    },
  });
  await leaky.type('lỗi');
  assert.ok(leaky.alerts().some(text => text.includes('Không tải được danh sách địa điểm.')));
  assert.equal(leaky.alerts().some(text => text.includes('No fallback available')), false);
});
