import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import { ApiError, SessionChangedError } from '../src/lib/api-client.ts';
import * as adapters from '../src/lib/adapters.ts';
import * as data from '../src/lib/data.ts';
import * as postContract from '../src/lib/place-post-contract.ts';

const copy = value => JSON.parse(JSON.stringify(value));
const ACTIVE_PLACE = {
  id: 'place-1', name: 'Cà phê Góc Sân', primaryCategoryId: 'cafe', secondaryCategoryIds: [],
  businessStatus: 'ACTIVE', recordStatus: 'ACTIVE',
  location: { address: '227 Nguyễn Văn Cừ', latitude: 10.77, longitude: 106.66 },
};

async function settle() { for (let i = 0; i < 30; i++) await Promise.resolve(); }

function composerHarness({ responses = [], draft = {} } = {}) {
  const slots = [], effects = [], calls = [], toasts = [];
  let cursor = 0, nodes = [];
  const queue = [...responses];
  let composerDraft = { text: '', attachments: [], audience: null, postType: 'SHARE', target: null, authorScore: null, attributes: [], ...draft };
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = typeof initial === 'function' ? initial() : initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useCallback: fn => fn,
    useMemo: fn => fn(),
    useEffect: (callback, deps) => {
      const i = cursor++, old = slots[i];
      if (!old || !deps || deps.some((value, index) => !Object.is(value, old.deps?.[index]))) {
        slots[i] = { deps, cleanup: old?.cleanup };
        effects.push(() => { slots[i].cleanup?.(); slots[i].cleanup = callback(); });
      }
    },
    useLayoutEffect: (callback, deps) => {
      const i = cursor++, old = slots[i];
      if (!old || !deps || deps.some((value, index) => !Object.is(value, old.deps?.[index]))) {
        slots[i] = { deps, cleanup: old?.cleanup };
        effects.push(() => { slots[i].cleanup?.(); slots[i].cleanup = callback(); });
      }
    },
  };
  const social = {
    self: { id: 'user-1', name: 'Thiên Sơn', avatar: 'share_avatar_circle.png', bio: '', location: '' },
    session: { accountId: 'user-1', email: 'son@example.test', accessToken: 'access-user-1', refreshToken: 'refresh-user-1' },
    preferences: { audience: 'Public', notifications: true },
    preview: null, setPreview() {},
    trackObjectURL() {}, releaseObjectURL() {},
    setToast: message => toasts.push(message),
    get composerDraft() { return composerDraft; },
    setComposerDraft: update => { composerDraft = typeof update === 'function' ? update(composerDraft) : update; },
    composerSignal: 0,
    async uploadMedia() { return { mediaId: 'media-uploaded-1', url: '/api/media/media-uploaded-1/content/tiny.png', name: 'tiny.png', type: 'image' }; },
    async createTypedPost(body, key) {
      calls.push({ body, key });
      const next = queue.shift();
      if (typeof next === 'function') return next(body, key);
      if (next instanceof Error) throw next;
      return next ?? { postId: 'post-new', postType: body.postType, visibility: body.visibility, placeId: body.placeId, publishStatus: 'PUBLISHED', editCount: 0, version: 1 };
    },
  };
  const exports = {}, jsx = (type, props) => ({ type, props });
  const fallback = new Proxy({}, { get: (_target, name) => `x:${String(name)}` });
  runInNewContext(ts.transpileModule(readFileSync(new URL('../src/components/composer.tsx', import.meta.url), 'utf8'),
    { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } }).outputText, {
    exports, Error, URL: { createObjectURL: file => `blob:${file.name}`, revokeObjectURL() {} }, setTimeout, clearTimeout, AbortController,
    window: { crypto: { randomUUID: (() => { let n = 0; return () => `key-${++n}`; })() } },
    require: name => name === 'react' ? hooks
      : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx, Fragment: 'fragment' }
      : name.includes('api-client') ? { ApiError, SessionChangedError }
      : name.includes('motion/react') ? { motion: new Proxy({}, { get: () => 'motion' }), MotionConfig: 'motion-config' }
      : name.includes('lucide-react') ? new Proxy({}, { get: (_t, icon) => `icon:${String(icon)}` })
      : name.includes('ui/dropdown-menu') ? {
        DropdownMenu: 'dropdown',
        DropdownMenuTrigger: 'dropdown-trigger',
        DropdownMenuContent: 'dropdown-content',
        DropdownMenuRadioGroup: 'radio-group',
        DropdownMenuRadioItem: 'radio-item',
      }
      : name.includes('ui/popover') ? { Popover: 'popover', PopoverContent: 'popover-content', PopoverTrigger: 'popover-trigger' }
      : name.includes('ui/dialog') ? fallback
      : name.includes('ui/') ? new Proxy({}, { get: () => 'ui' })
      : name.includes('social-provider') ? { useSocial: () => social }
      : name.includes('place-target-picker') ? { PlaceTargetPicker: 'place-target-picker' }
      : name.includes('deep-review-section') ? { DeepReviewSection: 'deep-review' }
      : name.includes('lib/data') ? data
      : name.includes('lib/adapters') ? adapters
      : name.includes('place-post-contract') ? postContract
      : fallback,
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
    calls, toasts,
    get draft() { return composerDraft; },
    render() {
      cursor = 0;
      nodes = flatten(exports.Composer({ visible: true }));
      for (const run of effects.splice(0)) run();
      return nodes;
    },
    node(predicate) { return nodes.find(predicate); },
    byId(id) { return nodes.find(node => node.props?.id === id); },
    list(predicate) { return nodes.filter(predicate); },
    alerts() { return nodes.filter(node => node.props?.role === 'alert').map(textOf); },
    statuses() { return nodes.filter(node => node.props?.role === 'status').map(textOf); },
    click(id) { const node = h.byId(id); assert.ok(node, `missing #${id}`); node.props.onClick({ detail: 1 }); h.render(); },
    type(value) { h.byId('shareTextInput').props.onChange({ target: { value } }); h.render(); },
    selectTarget(target) { nodes.find(node => node.type === 'place-target-picker').props.onSelect(target); h.render(); },
    async send() { h.byId('sendPostBtn').props.onClick(); await settle(); h.render(); },
  };
  h.render(); h.render();
  return h;
}

test('AC1: missing target or REVIEW without stars blocks the submit with field alerts and no network call', async () => {
  const h = composerHarness();
  h.click('composerToggle');
  h.type('Bài viết chưa gắn địa điểm');
  await h.send();
  assert.equal(h.calls.length, 0, 'no POST without a Place or Proposal');
  assert.ok(h.alerts().some(text => /địa điểm hoặc đề xuất/.test(text)));

  h.selectTarget({ kind: 'place', place: ACTIVE_PLACE });
  h.click('postTypeTabREVIEW');
  await h.send();
  assert.equal(h.calls.length, 0, 'REVIEW requires an integer authorScore');
  assert.ok(h.alerts().some(text => /số sao nguyên/.test(text)), h.alerts().join(' | '));
});

test('AC2: audience options are only Public and Friends, and SHARE never sends a review object', async () => {
  const h = composerHarness();
  h.click('composerToggle');
  const options = h.list(node => node.type === 'radio-item').map(node => node.props.value);
  assert.deepEqual(options, ['Public', 'Friends'], 'legacy "Only Me" is gone from the composer');

  h.type('Ghé quán');
  h.selectTarget({ kind: 'place', place: ACTIVE_PLACE });
  await h.send();
  assert.equal(h.calls.length, 1);
  const body = copy(h.calls[0].body);
  assert.equal('review' in body, false, 'SHARE payload must not contain review');
  assert.equal(body.postType, 'SHARE');
  assert.equal(body.placeId, 'place-1');
  assert.equal(body.visibility, 'PUBLIC');
  assert.ok(typeof h.calls[0].key === 'string' && h.calls[0].key.length > 0, 'POST carries an Idempotency-Key');
  assert.equal(h.draft.text, '', 'draft clears after a published post');
});

test('AC1 / Review Focus #2: REVIEW sends authorScore with attributes; retry reuses the key and editing rotates it', async () => {
  let attempt = 0;
  const h = composerHarness({
    responses: [
      () => { attempt++; throw new ApiError('Fixture: POST /api/posts failed', 500); },
      () => { attempt++; throw new ApiError('Fixture: POST /api/posts failed', 500); },
    ],
  });
  h.click('composerToggle');
  h.click('postTypeTabREVIEW');
  h.type('Quán ngon, yên tĩnh');
  h.selectTarget({ kind: 'place', place: ACTIVE_PLACE });
  h.node(node => node.type === 'deep-review').props.onChange([{ attributeId: 'drink-quality', score: 5 }, { attributeId: 'quiet-space', score: null }]);
  h.render();
  h.list(node => node.props?.['data-author-score'] === 4)[0].props.onClick();
  h.render();

  await h.send();
  assert.equal(attempt, 1);
  assert.ok(h.alerts().some(text => text.includes('Fixture: POST /api/posts failed')));
  assert.equal(h.draft.text, 'Quán ngon, yên tĩnh', 'failed submit keeps the draft');

  await h.send();
  assert.equal(h.calls.length, 2);
  assert.equal(h.calls[1].key, h.calls[0].key, 'identical retry reuses the same Idempotency-Key');
  assert.equal(attempt, 2);
  const reviewBody = copy(h.calls[1].body);
  assert.deepEqual(reviewBody.review, { authorScore: 4, attributes: [{ attributeId: 'drink-quality', score: 5 }] });
  assert.equal(reviewBody.postType, 'REVIEW');

  h.type('Quán ngon, yên tĩnh, giá hợp lý');
  h.selectTarget({ kind: 'place', place: ACTIVE_PLACE });
  h.node(node => node.type === 'deep-review').props.onChange([]);
  h.render();
  const scoreFour = h.list(node => node.props?.['data-author-score'] === 4)[0];
  assert.equal(scoreFour.props['aria-pressed'], true, 'authorScore survives a failed submit');
  await h.send();
  assert.equal(h.calls.length, 3);
  assert.notEqual(h.calls[2].key, h.calls[0].key, 'editing the payload rotates the key');
});

test('AC1: PENDING_PLACE creation shows a pending notice and never claims a published post', async () => {
  const h = composerHarness({
    responses: [{
      postId: 'post-pending', postType: 'REVIEW', placeProposalId: 'proposal-1', visibility: 'FRIENDS',
      publishStatus: 'PENDING_PLACE', editCount: 0, version: 1,
    }],
  });
  h.click('composerToggle');
  h.click('postTypeTabREVIEW');
  h.type('Bài chờ duyệt địa điểm');
  h.selectTarget({
    kind: 'proposal',
    proposal: {
      id: 'proposal-1', status: 'PENDING', name: 'Quán chờ duyệt', primaryCategoryId: 'cafe',
      imageIds: ['media-1'], address: '12 Lê Lợi', latitude: 10.77, longitude: 106.7, createdAt: '2026-11-23T00:00:00Z',
    },
  });
  h.list(node => node.props?.['data-author-score'] === 5)[0].props.onClick();
  h.render();
  await h.send();
  const body = copy(h.calls[0].body);
  assert.equal(body.placeProposalId, 'proposal-1');
  assert.equal('placeId' in body, false);
  assert.ok(h.statuses().some(text => /chờ duyệt địa điểm/.test(text)), h.statuses().join(' | '));
  assert.ok(h.toasts.some(text => /chờ duyệt/.test(text)));
  assert.equal(h.alerts().length, 0);
});

test('AC1: a media-only post uploads first and sends mediaIds from POST /api/media/upload', async () => {
  const h = composerHarness();
  h.click('composerToggle');
  h.selectTarget({ kind: 'place', place: ACTIVE_PLACE });
  const file = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'tiny.png', { type: 'image/png' });
  h.byId('imageAttachmentInput').props.onChange({ target: { files: [file], value: '' } });
  h.render();
  await h.send();
  assert.equal(h.calls.length, 1, 'media-only post passes content-or-media validation');
  const body = copy(h.calls[0].body);
  assert.deepEqual(body.mediaIds, ['media-uploaded-1']);
  assert.equal('content' in body, false);
});

test('AC3 / AT-06/07: adapters refuse ANONYMOUS_READ_ONLY projections from Feed or Profile hydration', () => {
  const anonymous = adapters.toPost({
    id: 'post-anon', authorId: 'user-2', content: 'Ẩn danh', postType: 'REVIEW',
    placeId: 'place-1', publishStatus: 'PUBLISHED', accessMode: 'ANONYMOUS_READ_ONLY', authorDisplay: 'Người dùng ẩn danh',
  }, [], 'user-1');
  assert.equal(anonymous, null, 'anonymous place projection must never hydrate into Feed state');

  assert.equal(adapters.normalizePostDto({ postId: 'p-full', author: { id: 'user-2' }, postType: 'SHARE' }).id, 'p-full');
  assert.equal(adapters.normalizePostDto({ content: 'no ids' }), null);
  const typed = adapters.toPost(adapters.normalizePostDto({ postId: 'p-full', author: { id: 'user-2', displayName: 'Bạn' }, postType: 'REVIEW', placeId: 'place-1', review: { authorScore: 5 } }), [], 'user-1');
  assert.equal(typed.id, 'p-full');
  assert.equal(typed.authorId, 'user-2');
  assert.equal(typed.authorScore, 5);

  const full = adapters.toPost({
    id: 'post-full', authorId: 'user-2', content: 'Công khai', postType: 'REVIEW', placeId: 'place-1',
    publishStatus: 'PUBLISHED', version: 2, accessMode: 'FULL', review: { authorScore: 4 },
  }, [], 'user-1');
  assert.equal(full.postType, 'REVIEW');
  assert.equal(full.placeId, 'place-1');
  assert.equal(full.authorScore, 4);
  assert.equal(full.version, 2);
});
