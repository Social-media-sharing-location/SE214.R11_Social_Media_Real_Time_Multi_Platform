import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';
import * as contract from '../src/lib/fanpage-contract.ts';

const jsx = (type, props) => ({ type, props });
const flatten = tree =>
  Array.isArray(tree)
    ? tree.flatMap(flatten)
    : tree && typeof tree === 'object'
      ? [tree, ...flatten(tree.props?.children)]
      : [];

const textOf = node =>
  flatten(node)
    .flatMap(n => {
      const c = n.props?.children;
      if (typeof c === 'string' || typeof c === 'number') return [String(c)];
      if (Array.isArray(c)) return c.filter(x => typeof x === 'string' || typeof x === 'number').map(String);
      return [];
    })
    .join(' ');

function loadTsx(relativePath, mocks = {}) {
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
        if (name.endsWith('.css')) return {};
        if (name in mocks) return mocks[name];
        return new Proxy({}, { get: (_, key) => key });
      },
    },
  );
  return exports;
}

function makeStateHarness(initialStates = []) {
  let idx = 0;
  const states = [...initialStates];
  const useState = init => {
    const i = idx++;
    if (!(i in states)) states[i] = typeof init === 'function' ? init() : init;
    const setter = next => {
      states[i] = typeof next === 'function' ? next(states[i]) : next;
    };
    return [states[i], setter];
  };
  return {
    reset() {
      idx = 0;
    },
    states,
    react: {
      useState,
      useEffect() {},
      useRef: v => ({ current: v }),
      useCallback: fn => fn,
      useMemo: fn => fn(),
    },
  };
}

const samplePending = {
  id: 'ver-1',
  fanpageId: 'pg-2',
  placeId: 'place-cafe-1',
  applicantId: 'u-2',
  status: 'PENDING',
  evidenceMediaIds: ['m-1', 'm-2'],
  businessCategory: 'cafe',
  businessRegistration: null,
  contactPhone: null,
  contactEmail: null,
  note: null,
  rejectionReason: null,
  reviewedBy: null,
  reviewedAt: null,
  createdAt: '2026-11-25T00:00:00Z',
  updatedAt: null,
};

test('FanpageVerificationAdmin denies non-admin with role="alert" and never calls listAdminVerifications', () => {
  let listCalled = false;
  const harness = makeStateHarness();
  const mod = loadTsx('../src/components/fanpage-verification-admin.tsx', {
    react: harness.react,
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ locale: 'vi', setLocale() {} }) },
    './system-admin-access': {
      useSystemAdminAccess: () => ({ version: 1, authorized: false, loading: false, error: '', retry() {} }),
    },
    '@/lib/api-client': { api: { getVersion: () => 1 } },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/fanpage-api': {
      listAdminVerifications: async () => {
        listCalled = true;
        return { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true };
      },
      getVerification: async () => samplePending,
      decideVerification: async () => samplePending,
      getMediaMetadata: async () => ({ id: 'm-1', url: '/api/media/m-1/content/a.png' }),
      getFanpage: async () => ({ id: 'pg-2', name: 'Clone' }),
      getOfficialPlace: async () => null,
    },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });

  const tree = mod.FanpageVerificationAdmin();
  const nodes = flatten(tree);
  assert.ok(nodes.some(n => n.props?.role === 'alert'), 'renders access denied alert');
  assert.equal(listCalled, false);
});

test('Review Focus #2 & AT-32: FanpageVerificationQueue filters, validates rejection reason, and syncs CONFLICT on 409 FANPAGE_PLACE_CONFLICT', async () => {
  let decideCalls = 0;
  const reloadedIds = [];

  // State order in FanpageVerificationQueue:
  // 0: statusFilter, 1: items, 2: selected, 3: fanpageInfo, 4: placeInfo,
  // 5: mediaItems, 6: mediaWarning, 7: rejectionReason, 8: loading,
  // 9: deciding, 10: error, 11: notice
  const harness = makeStateHarness([
    'PENDING',
    [samplePending],
    samplePending,
    null,
    null,
    [],
    '',
    '   ',
    false,
    false,
    '',
    '',
  ]);

  const mod = loadTsx('../src/components/fanpage-verification-admin.tsx', {
    react: harness.react,
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ locale: 'vi', setLocale() {} }) },
    './system-admin-access': {
      useSystemAdminAccess: () => ({ version: 1, authorized: true, loading: false, error: '', retry() {} }),
    },
    '@/lib/api-client': { api: { getVersion: () => 1 } },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/fanpage-api': {
      listAdminVerifications: async () => ({ content: [samplePending], page: 0, size: 20, totalElements: 1, totalPages: 1, last: true }),
      getVerification: async id => {
        reloadedIds.push(id);
        return {
          ...samplePending,
          status: 'CONFLICT',
          rejectionReason: 'FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage',
        };
      },
      decideVerification: async (_id, input) => {
        decideCalls++;
        if (input.action === 'APPROVE') {
          throw { status: 409, message: 'FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage' };
        }
        return { ...samplePending, status: 'REJECTED', rejectionReason: input.rejectionReason };
      },
      getMediaMetadata: async id => ({ id, url: `/api/media/${id}/content/a.png` }),
      getFanpage: async () => ({ id: 'pg-2', name: 'Clone' }),
      getOfficialPlace: async () => null,
    },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });

  harness.reset();
  const tree = mod.FanpageVerificationQueue({ version: 1 });
  const nodes = flatten(tree);

  // Status filter buttons exist for PENDING, APPROVED, REJECTED, CONFLICT, ALL
  const filterButtons = nodes.filter(n => n.props?.['data-status-filter']);
  assert.deepEqual(
    filterButtons.map(n => n.props['data-status-filter']),
    ['PENDING', 'APPROVED', 'REJECTED', 'CONFLICT', 'ALL'],
  );

  // Rejecting with blank reason blocks decideVerification and sets inline error
  const rejectForm = nodes.find(n => n.props?.['data-form'] === 'fanpage-admin-reject');
  assert.ok(rejectForm);
  await rejectForm.props.onSubmit({ preventDefault() {} });
  assert.equal(decideCalls, 0, 'blank rejection reason must not invoke decideVerification');
  assert.ok(String(harness.states[10]).length > 0);

  // Approving when place already has an active official fanpage triggers 409 FANPAGE_PLACE_CONFLICT + getVerification re-read
  harness.states[10] = '';
  harness.reset();
  const tree2 = mod.FanpageVerificationQueue({ version: 1 });
  const approveBtn = flatten(tree2).find(n => n.props?.['data-testid'] === 'fanpage-admin-approve');
  assert.ok(approveBtn);
  await approveBtn.props.onClick();
  await new Promise(resolve => setTimeout(resolve, 10));

  assert.equal(decideCalls, 1);
  assert.deepEqual(reloadedIds, ['ver-1'], 're-reads verification after 409 conflict');
  assert.match(String(harness.states[10]), /FANPAGE_PLACE_CONFLICT/i);
  assert.equal(harness.states[2].status, 'CONFLICT', 'selected item synced to CONFLICT');
  assert.equal(harness.states[1][0].status, 'CONFLICT', 'list row synced to CONFLICT');
});

test('FanpageVerificationQueue useEffect dependency lists contain only stable primitive values (never unstable t closure)', () => {
  const capturedDeps = [];
  const harness = makeStateHarness(['PENDING', [samplePending], samplePending, null, null, [], '', '', false, false, '', '']);
  const mod = loadTsx('../src/components/fanpage-verification-admin.tsx', {
    react: {
      ...harness.react,
      useEffect: (_cb, deps) => {
        if (deps) capturedDeps.push(deps);
      },
    },
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ locale: 'vi', setLocale() {} }) },
    './system-admin-access': {
      useSystemAdminAccess: () => ({ version: 1, authorized: true, loading: false, error: '', retry() {} }),
    },
    '@/lib/api-client': { api: { getVersion: () => 1 } },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/fanpage-api': {
      listAdminVerifications: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
      getVerification: async () => samplePending,
      decideVerification: async () => samplePending,
      getMediaMetadata: async () => ({ id: 'm-1', url: '/api/media/m-1/content/a.png' }),
      getFanpage: async () => ({ id: 'pg-2', name: 'Clone' }),
      getOfficialPlace: async () => null,
    },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });
  harness.reset();
  mod.FanpageVerificationQueue({ version: 1 });
  assert.ok(capturedDeps.length >= 2);
  for (const depList of capturedDeps) {
    assert.equal(depList.some(d => typeof d === 'function'), false, 'effect deps must not contain unstable function closures');
  }
});
