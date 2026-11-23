import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';

const jsx = (type, props) => ({ type, props });
const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : [];

function renderShell({ pathname, session = null, ready = true, selfId = '' }) {
  const redirects = [];
  const effects = [];
  const social = {
    self: { id: selfId, name: selfId ? 'Thiên Sơn' : '', avatar: 'share_avatar_circle.png' },
    people: [], following: [], requests: [], conversations: {}, notifications: [],
    theme: 'light', setTheme() {}, toast: '', shareFlight: null, clearShareFlight() {},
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
        if (name === 'react') return { useRef: v => ({ current: v }), useState: v => [v, () => {}], useEffect: cb => effects.push(cb) };
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name === 'next/navigation') return { usePathname: () => pathname, useRouter: () => ({ replace: to => redirects.push(to) }) };
        if (name === 'next/link') return { default: 'a' };
        if (name === 'motion/react') return { motion: { div: 'div' }, useAnimationControls: () => ({ set() {}, start: async () => {} }) };
        if (name === './social-provider') return { useSocial: () => social };
        if (name === '@/lib/adapters') return { assetUrl: v => v };
        if (name === '@/lib/route') return { decodeRoute: v => decodeURIComponent(v) };
        if (name === './proposal-admin-access') return { useProposalAdminAccess: () => ({ authorized: false }) };
        if (name === './ui/button') return { Button: 'button' };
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
