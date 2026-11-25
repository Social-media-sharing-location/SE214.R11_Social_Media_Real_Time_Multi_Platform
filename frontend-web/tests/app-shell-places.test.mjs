import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';

const jsx = (type, props) => ({ type, props });
const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : [];

function renderShell({ pathname, session = null, ready = true, selfId = '', locale = 'vi', people = [] }) {
  const redirects = [];
  const effects = [];
  const social = {
    self: { id: selfId, name: selfId ? 'Nguyễn Thiên Sơn' : '', avatar: 'share_avatar_circle.png' },
    people, following: [], blocked: [], requests: [], conversations: {}, notifications: [],
    feedPosts: [],
    theme: 'light', setTheme() {}, locale, setLocale() {}, toast: '', shareFlight: null, clearShareFlight() {},
    storageError: '', session, ready, loading: false, error: '', logout: async () => {},
    refreshData: async () => {}, setToast() {}, toggleFollow: async () => {},
  };
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL('../src/components/app-shell.tsx', import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
    }).outputText,
    {
      exports,
      process: { env: {} },
      require: name => {
        if (name === 'react') return {
          createContext: def => ({ Provider: 'provider', _defaultValue: def }),
          useContext: ctx => ctx?._defaultValue ?? { activePlaceId: null, setActivePlaceId() {} },
          useMemo: fn => fn(),
          useRef: v => ({ current: v }),
          useState: v => [v, () => {}],
          useEffect: cb => effects.push(cb),
        };
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name === 'next/navigation') return { usePathname: () => pathname, useRouter: () => ({ replace: to => redirects.push(to) }) };
        if (name === 'next/link') return { default: 'a' };
        if (name === 'motion/react') return { motion: { div: 'div' }, useAnimationControls: () => ({ set() {}, start: async () => {} }) };
        if (name === './social-provider') return { useSocial: () => social };
        if (name === '@/lib/i18n') return i18n;
        if (name === '@/lib/adapters') return { assetUrl: v => v };
        if (name === '@/lib/route') return { decodeRoute: v => decodeURIComponent(v) };
        if (name === './proposal-admin-access') return { useProposalAdminAccess: () => ({ authorized: false }) };
        if (name === './ui/button') return { Button: 'button' };
        if (name === './spatial-map-rail') return { SpatialMapRail: 'spatial-map-rail' };
        return new Proxy({}, { get: (_, key) => key });
      },
    },
  );
  const tree = exports.AppShell({ children: jsx('section', { 'data-testid': 'place-child' }) });
  for (const effect of effects) {
    try { effect(); } catch { /* ignore window listeners in node */ }
  }
  return { exports, nodes: flatten(tree), redirects };
}

test('isPublicPlacePath allows only single-segment /places/:id routes', () => {
  const { exports } = renderShell({ pathname: '/places/place-1' });
  assert.equal(exports.isPublicPlacePath('/places/place-1'), true);
  assert.equal(exports.isPublicPlacePath('/places/place%201'), true);
  assert.equal(exports.isPublicPlacePath('/places'), false);
  assert.equal(exports.isPublicPlacePath('/places/'), false);
  assert.equal(exports.isPublicPlacePath('/places/place-1/extra'), false);
  assert.equal(exports.isPublicPlacePath('/profile/user-2'), false);
});

test('Guest on /places/place-1 renders place content with login link, accessible h1, word-wrap main, and zero redirect', () => {
  const { nodes, redirects } = renderShell({ pathname: '/places/place-1', session: null, ready: true });
  assert.deepEqual(redirects, []);
  assert.ok(nodes.some(n => n.props?.['data-testid'] === 'place-child'));
  assert.ok(nodes.some(n => n.props?.href === '/login'));
  const main = nodes.find(n => n.type === 'main');
  assert.ok(main);
  assert.match(String(main.props?.className ?? ''), /\bbreak-words\b/);
  assert.match(String(main.props?.className ?? ''), /\[overflow-wrap:anywhere\]/);
  const h1 = nodes.find(n => n.type === 'h1');
  assert.equal(h1?.props?.children, 'Địa điểm');
});

test('Guest on /places or /profile/user-2 still redirects to /login', () => {
  for (const pathname of ['/places', '/places/a/b', '/profile/user-2']) {
    const { nodes, redirects } = renderShell({ pathname, session: null, ready: true });
    assert.deepEqual(redirects, ['/login']);
    assert.equal(nodes.some(n => n.props?.['data-testid'] === 'place-child'), false);
  }
});

test('Guest /places/place-1 switches h1 to Place when locale is en and exposes locale toggle', () => {
  const { nodes } = renderShell({ pathname: '/places/place-1', session: null, ready: true, locale: 'en' });
  const h1 = nodes.find(n => n.type === 'h1');
  assert.equal(h1?.props?.children, 'Place');
  assert.ok(nodes.some(n => n.props?.['data-testid'] === 'locale-toggle'));
});

test('Authenticated AppShell renders Floating Pill Dock, #navMenu, messages share target, locale toggle, and no stacked name spans', () => {
  const { nodes, exports } = renderShell({
    pathname: '/',
    session: { accountId: 'u1', accessToken: 'tok' },
    ready: true,
    selfId: 'u1',
    people: [{ id: 'u2', name: 'Lê Hoàng Minh Thư', avatar: 'b.png', bio: '', location: '' }],
  });
  assert.equal(typeof exports.useSpatialFocus, 'function');
  assert.ok(nodes.some(n => n.props?.id === 'navMenu'), 'keeps #navMenu');
  assert.ok(nodes.some(n => n.props?.['data-share-target'] === 'messages'), 'keeps messages share flight target');
  assert.ok(nodes.some(n => n.props?.['data-testid'] === 'locale-toggle'), 'renders bilingual VI/EN switch');
  assert.ok(nodes.some(n => n.props?.['data-testid'] === 'locale-vi') && nodes.some(n => n.props?.['data-testid'] === 'locale-en'));
  assert.ok(nodes.some(n => n.type === 'spatial-map-rail'), 'mounts SpatialMapRail on feed route');
  assert.equal(nodes.some(n => typeof n.props?.className === 'string' && n.props.className.includes('name-line')), false);
});
