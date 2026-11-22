import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';

const jsx = (type, props) => ({ type, props });
function load(file, flag, mocks = {}) {
  const exports = {};
  runInNewContext(ts.transpileModule(readFileSync(new URL(file, import.meta.url), 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
  }).outputText, { exports, process: { env: { NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW: flag } }, require: name => {
    if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx };
    if (name in mocks) return mocks[name];
    return new Proxy({}, { get: (_, key) => key });
  } });
  return exports;
}
function nav(flag, authorized = false, path = '/proposals') {
  const social = { self: { id: 'user-1', name: 'Fixture User' }, people: [], following: [], requests: [], conversations: [], notifications: [], topics: [], categories: [], ready: true, session: {}, theme: 'light' };
  const component = load('../src/components/app-shell.tsx', flag, {
    'react': { useRef: value => ({ current: value }), useState: value => [value, () => {}], useEffect() {} },
    'next/navigation': { usePathname: () => '/', useRouter: () => ({}) },
    'motion/react': { motion: { div: 'div' }, useAnimationControls: () => ({}) },
    './social-provider': { useSocial: () => social }, '@/lib/adapters': { assetUrl: value => value },
    './proposal-admin-access': { useProposalAdminAccess: () => ({ authorized }) },
  });
  function flatten(tree) { return Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : []; }
  return flatten(component.AppShell({ children: null })).filter(node => node.props?.href === path);
}

test('fixture preview requires the exact build flag for both server route and navigation', () => {
  for (const flag of [undefined, '', '0', 'true', '1']) {
    const route = load('../src/app/proposals/page.tsx', flag, {
      'next/navigation': { notFound() { throw new Error('NEXT_HTTP_ERROR_FALLBACK;404'); } },
      '@/components/place-proposal-form': { PlaceProposalForm: 'proposal-form' },
    });
    if (flag === '1') assert.equal(route.default().type, 'proposal-form');
    else assert.throws(() => route.default(), /NEXT_HTTP_ERROR_FALLBACK;404/);
    assert.equal(nav(flag).length, flag === '1' ? 1 : 0);
  }
});

test('Admin preview server route stays default off and nav requires authenticated system ADMIN', () => {
  for (const flag of [undefined, '', '0', 'true', '1']) {
    const route = load('../src/app/proposals/admin/page.tsx', flag, {
      'next/navigation': { notFound() { throw new Error('NEXT_HTTP_ERROR_FALLBACK;404'); } },
      '@/components/place-proposal-admin': { PlaceProposalAdmin: 'proposal-admin' },
    });
    if (flag === '1') assert.equal(route.default().type, 'proposal-admin');
    else assert.throws(() => route.default(), /NEXT_HTTP_ERROR_FALLBACK;404/);
    for (const authorized of [false, true]) assert.equal(nav(flag, authorized, '/proposals/admin').length, flag === '1' && authorized ? 1 : 0);
  }
});

test('only the fixture CI job opts in; environment example stays default off', () => {
  const workflow = readFileSync(new URL('../../.github/workflows/ci-cd.yml', import.meta.url), 'utf8');
  assert.match(workflow.split('  build-and-test:')[0], /NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW: '1'/);
  assert.equal(workflow.match(/NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW/g)?.length, 1);
  assert.match(readFileSync(new URL('../.env.example', import.meta.url), 'utf8'), /^NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW=$/m);
});
