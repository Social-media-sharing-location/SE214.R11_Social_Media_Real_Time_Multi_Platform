import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
import ts from 'typescript';
import * as placeContract from '../src/lib/place-contract.ts';

const test = (name, run) => nodeTest(name, { timeout: 1500 }, run);
const jsx = (type, props) => ({ type, props });
const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : [];
const tick = async () => { for (let i = 0; i < 12; i++) await Promise.resolve(); };

function mountPlaceDetail({ responder, session = null }) {
  const slots = [], pendingEffects = [], calls = [];
  let cursor = 0, version = 1;
  const hooks = {
    useRef: v => (slots[cursor++] ??= { current: v }),
    useState: v => {
      const i = cursor++;
      if (!(i in slots)) slots[i] = typeof v === 'function' ? v() : v;
      return [slots[i], next => { slots[i] = typeof next === 'function' ? next(slots[i]) : next; }];
    },
    useEffect: (cb, deps) => {
      const i = cursor++, prev = slots[i];
      if (!prev || !deps || deps.some((d, idx) => !Object.is(d, prev.deps[idx]))) {
        slots[i] = { deps, cleanup: prev?.cleanup };
        pendingEffects.push(() => { slots[i].cleanup?.(); slots[i].cleanup = cb(); });
      }
    },
  };
  class ApiError extends Error { constructor(m, status) { super(m); this.status = status; } }
  class SessionChangedError extends Error {}
  const api = {
    getVersion: () => version,
    getSession: () => session,
    request: async path => { calls.push(path); return responder(path); },
  };
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL('../src/components/place-detail.tsx', import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
    }).outputText,
    {
      exports,
      process: { env: {} },
      require: name => {
        if (name === 'react') return hooks;
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name === 'next/link') return { default: 'a' };
        if (name === '@/lib/api-client') return { api, ApiError, SessionChangedError };
        if (name === './social-provider' || name === '@/components/social-provider') return { useSocial: () => ({ session }) };
        if (name === './place-map' || name === '@/components/place-map') return { PlaceMap: 'PlaceMap' };
        if (name === './secure-media' || name === '@/components/secure-media') return { SecureImage: 'SecureImage' };
        if (name === '@/components/ui/button' || name === './ui/button') return { Button: 'button' };
        if (name === '@/lib/place-contract') return placeContract;
        return new Proxy({}, { get: (_, k) => k });
      },
    },
  );
  return {
    calls, ApiError,
    bumpVersion: () => { version++; },
    render(id) {
      cursor = 0;
      const tree = exports.PlaceDetail({ id });
      for (const run of pendingEffects.splice(0)) run();
      return flatten(tree);
    },
  };
}

const PLACE_A = {
  id: 'place/a b', name: 'Cà phê Góc Sân', primaryCategoryId: 'cafe', secondaryCategoryIds: [],
  businessStatus: 'ACTIVE', recordStatus: 'ACTIVE',
  location: { address: '227 Nguyễn Văn Cừ', latitude: 10.7735, longitude: 106.659 },
};

test('renders Place details, exact AT-43 directions href, SE214 rating, and read-only ANONYMOUS_READ_ONLY without leaking author/actions', async () => {
  const m = mountPlaceDetail({
    responder: async path => {
      if (path === '/api/places/place%2Fa%20b') return PLACE_A;
      if (path === '/api/places/place%2Fa%20b/rating') return { placeId: PLACE_A.id, rating: 4.5, nReview: 2, summaryVersion: 1 };
      if (path.startsWith('/api/places/place%2Fa%20b/posts')) {
        return {
          content: [{
            postId: 'rev-anon', postType: 'REVIEW', visibility: 'FRIENDS', placeId: PLACE_A.id,
            accessMode: 'ANONYMOUS_READ_ONLY', author: null, authorDisplay: 'Người dùng ẩn danh',
            content: 'Review bạn bè ẩn danh', publishStatus: 'PUBLISHED',
            permissions: { canViewAuthor: false, canReact: false, canComment: false, canRate: false },
          }],
          page: 0, size: 20, totalElements: 1, totalPages: 1, last: true,
        };
      }
      throw new m.ApiError('Not found', 404);
    },
  });
  m.render(PLACE_A.id);
  await tick();
  const nodes = m.render(PLACE_A.id);
  const text = JSON.stringify(nodes);
  assert.ok(text.includes('Cà phê Góc Sân'));
  assert.ok(text.includes('227 Nguyễn Văn Cừ'));
  assert.ok(text.includes('4.5'));
  assert.ok(text.includes('Người dùng ẩn danh'));
  assert.ok(text.includes('Review bạn bè ẩn danh'));
  const dirLink = nodes.find(n => n.type === 'a' && n.props?.href?.startsWith('https://www.google.com/maps/dir/'));
  assert.equal(dirLink?.props.href, 'https://www.google.com/maps/dir/?api=1&destination=10.7735%2C106.659');
  assert.equal(dirLink?.props.target, '_blank');
  assert.equal(dirLink?.props.rel, 'noopener noreferrer');
  assert.equal(nodes.some(n => n.props?.href?.startsWith('/profile/')), false);
});

test('degrades cleanly when /rating and /posts return 404 (BE #38/#41 not merged yet) without hiding Place info or Directions', async () => {
  const m = mountPlaceDetail({
    responder: async path => {
      if (path === '/api/places/place-1') return { ...PLACE_A, id: 'place-1' };
      throw new m.ApiError('Not found', 404);
    },
  });
  m.render('place-1');
  await tick();
  const nodes = m.render('place-1');
  const text = JSON.stringify(nodes);
  assert.ok(text.includes('Cà phê Góc Sân'));
  assert.ok(text.includes('227 Nguyễn Văn Cừ'));
  assert.equal(nodes.some(n => n.props?.role === 'alert'), false);
});

test('Review Focus #3: stale Place A response resolving after switching to Place B never overwrites Place B', async () => {
  let resolveA;
  const m = mountPlaceDetail({
    responder: async path => {
      if (path === '/api/places/place-a') return new Promise(r => { resolveA = r; });
      if (path === '/api/places/place-b') return { ...PLACE_A, id: 'place-b', name: 'Quán B Mới' };
      throw new m.ApiError('Not found', 404);
    },
  });
  m.render('place-a');
  m.render('place-b');
  await tick();
  resolveA({ ...PLACE_A, id: 'place-a', name: 'Quán A Cũ' });
  await tick();
  const text = JSON.stringify(m.render('place-b'));
  assert.ok(text.includes('Quán B Mới'));
  assert.equal(text.includes('Quán A Cũ'), false);
});
