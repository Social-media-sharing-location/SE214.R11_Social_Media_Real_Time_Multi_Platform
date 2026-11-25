import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';
import * as contract from '../src/lib/fanpage-contract.ts';
import * as placeContract from '../src/lib/place-contract.ts';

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
      URL: { createObjectURL: () => 'blob:mock-preview', revokeObjectURL() {} },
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

const samplePage = {
  id: 'pg-1',
  name: 'Sài Gòn Roastery',
  category: 'cafe',
  description: 'Specialty coffee',
  avatarUrl: null,
  coverUrl: null,
  ownerId: 'u1',
  followerCount: 10,
  verified: true,
  officialPlaceId: 'place-cafe-1',
  verifiedAt: '2026-11-25T00:00:00Z',
  createdAt: '2026-11-25T00:00:00Z',
};

const samplePlace = {
  id: 'place-cafe-1',
  name: 'Roastery Flagship',
  primaryCategoryId: 'cafe',
  secondaryCategoryIds: [],
  businessStatus: 'ACTIVE',
  recordStatus: 'ACTIVE',
  location: { address: '12 Nguyễn Huệ, Quận 1', latitude: 10.774, longitude: 106.703 },
};

test('BR-18 & BR-28: FanpageInfoPanel separates canonical Place data from self-declared info with zero rating leaks', () => {
  let fetchCalled = false;
  const origFetch = globalThis.fetch;
  globalThis.fetch = () => {
    fetchCalled = true;
    throw new Error('Must not fetch /rating');
  };
  try {
    const harness = makeStateHarness([
      {
        selfDeclared: {
          openingHours: '07:00 - 22:00',
          photos: [],
          menuOrCatalogUrls: [],
          amenities: ['Wi-Fi', 'Outdoor Seating'],
        },
        pendingCanonicalRequest: null,
        editableViaBackend: false,
      },
    ]);

    const loadPanel = locale =>
      loadTsx('../src/components/fanpage-info-panel.tsx', {
        react: harness.react,
        'next/link': { __esModule: true, default: 'a' },
        'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
        './social-provider': { useSocial: () => ({ locale, setLocale() {} }) },
        '@/lib/i18n': i18n,
        '@/lib/fanpage-contract': contract,
        '@/lib/fanpage-api': {
          defaultFanpagePlaceInfoAdapter: {
            async loadInfo() {
              return harness.states[0];
            },
          },
        },
        '@/lib/place-contract': placeContract,
      });

    harness.reset();
    const treeVi = loadPanel('vi').FanpageInfoPanel({
      page: samplePage,
      officialPlace: samplePlace,
      isOwner: true,
    });
    const nodesVi = flatten(treeVi);
    const canonical = nodesVi.find(n => n.props?.['data-testid'] === 'fanpage-canonical-info');
    const selfDeclared = nodesVi.find(n => n.props?.['data-testid'] === 'fanpage-self-declared-info');
    assert.ok(canonical, 'Section A canonical panel rendered');
    assert.ok(selfDeclared, 'Section B self-declared panel rendered');

    const canonicalText = textOf(canonical);
    assert.match(canonicalText, /Roastery Flagship/);
    assert.match(canonicalText, /12 Nguyễn Huệ/);
    assert.match(canonicalText, /10\.774/);
    assert.match(canonicalText, /Cần Admin duyệt khi thay đổi/);

    const selfText = textOf(selfDeclared);
    assert.match(selfText, /Tách biệt hoàn toàn với đánh giá cộng đồng/);
    assert.match(selfText, /07:00 - 22:00/);
    assert.match(selfText, /Wi-Fi/);
    assert.match(selfText, /SE214-42/);
    assert.doesNotMatch(selfText, /PlaceRating|PlaceAttributeSummary|\/rating/i);

    harness.reset();
    const treeEn = loadPanel('en').FanpageInfoPanel({
      page: samplePage,
      officialPlace: samplePlace,
      isOwner: false,
    });
    assert.match(textOf(treeEn), /Requires Admin approval/);
    assert.match(textOf(treeEn), /Strictly separated from community ratings/);
    assert.equal(fetchCalled, false);
  } finally {
    globalThis.fetch = origFetch;
  }
});

test('BR-15 & Review Focus #1/#5: FanpageVerificationPanel enforces OWNER guard, closed/relocated block, category checklist, and file validation', async () => {
  let submitCalls = 0;
  let uploadCalls = 0;

  const renderPanel = ({ isOwner, states = [], locale = 'vi' }) => {
    const harness = makeStateHarness(states);
    const mod = loadTsx('../src/components/fanpage-verification-panel.tsx', {
      react: harness.react,
      'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
      './social-provider': { useSocial: () => ({ locale, setLocale() {} }) },
      '@/lib/i18n': i18n,
      '@/lib/fanpage-contract': contract,
      '@/lib/place-contract': placeContract,
      '@/lib/fanpage-api': {
        searchPlaces: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
        listMyVerifications: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
        uploadFanpageMedia: async () => {
          uploadCalls++;
          return { id: 'm-1', url: '/api/media/m-1/content/a.png' };
        },
        submitPageVerification: async () => {
          submitCalls++;
          return { id: 'v-1' };
        },
      },
      '@/components/ui/button': { Button: 'button' },
      '@/components/ui/input': { Input: 'input' },
      '@/components/ui/textarea': { Textarea: 'textarea' },
    });
    harness.reset();
    const tree = mod.FanpageVerificationPanel({ page: samplePage, isOwner });
    return { tree, nodes: flatten(tree), harness };
  };

  // 1. Non-owner sees OWNER-only read-only notice and no submit form
  const nonOwner = renderPanel({ isOwner: false });
  assert.match(textOf(nonOwner.tree), /Chỉ chủ sở hữu \(OWNER\)/);
  assert.equal(nonOwner.nodes.some(n => n.props?.['data-form'] === 'fanpage-verification'), false);

  // State order:
  // 0: history, 1: places, 2: placeQuery, 3: selectedPlace, 4: businessCategory,
  // 5: evidenceType, 6: evidenceItems, 7: businessRegistration, 8: contactPhone,
  // 9: contactEmail, 10: note, 11: submitting, 12: error, 13: notice

  // 2. RELOCATED Place shows inline alert warning and blocks submission
  const relocatedPlace = { ...samplePlace, id: 'pl-rel', businessStatus: 'RELOCATED' };
  const relocated = renderPanel({
    isOwner: true,
    states: [[], [relocatedPlace], '', relocatedPlace, '', 'SPACE', [{ localId: 'e1', type: 'SPACE', file: null, previewUrl: 'blob:1', mediaId: 'm1' }, { localId: 'e2', type: 'MENU', file: null, previewUrl: 'blob:2', mediaId: 'm2' }], '', '', '', '', false, '', ''],
  });
  assert.ok(relocated.nodes.some(n => n.props?.role === 'alert'), 'RELOCATED place renders inline alert');
  const relocatedForm = relocated.nodes.find(n => n.props?.['data-form'] === 'fanpage-verification');
  await relocatedForm.props.onSubmit({ preventDefault() {} });
  assert.equal(submitCalls, 0, 'RELOCATED place cannot be submitted');

  // 3. Cafe Place shows SPACE + MENU checklist; fashion-store shows SPACE + CATALOG; missing required type blocked
  const cafeState = renderPanel({
    isOwner: true,
    locale: 'en',
    states: [[], [samplePlace], '', samplePlace, '', 'SPACE', [{ localId: 'e1', type: 'SPACE', file: null, previewUrl: 'blob:1', mediaId: 'm1' }], '', '', '', '', false, '', ''],
  });
  assert.match(textOf(cafeState.tree), /SPACE/);
  assert.match(textOf(cafeState.tree), /MENU/);
  const cafeForm = cafeState.nodes.find(n => n.props?.['data-form'] === 'fanpage-verification');
  await cafeForm.props.onSubmit({ preventDefault() {} });
  assert.equal(submitCalls, 0, 'missing MENU blocks submitPageVerification');
  assert.match(String(cafeState.harness.states[12]), /MENU/);

  const fashionPlace = { ...samplePlace, id: 'pl-fash', primaryCategoryId: 'fashion-store' };
  const fashionState = renderPanel({
    isOwner: true,
    locale: 'en',
    states: [[], [fashionPlace], '', fashionPlace, '', 'SPACE', [], '', '', '', '', false, '', ''],
  });
  assert.match(textOf(fashionState.tree), /SPACE/);
  assert.match(textOf(fashionState.tree), /CATALOG/);

  // 4. Invalid media files (non-image, 0-byte, >10 MB) show alert without uploading
  const fileInput = fashionState.nodes.find(n => n.props?.type === 'file');
  assert.ok(fileInput, 'evidence file input exists');
  await fileInput.props.onChange({
    target: { files: [{ type: 'video/mp4', size: 1000, name: 'clip.mp4' }], value: 'x' },
  });
  assert.ok(String(fashionState.harness.states[12]).length > 0);
  await fileInput.props.onChange({
    target: { files: [{ type: 'image/png', size: 0, name: 'empty.png' }], value: 'x' },
  });
  assert.ok(String(fashionState.harness.states[12]).length > 0);
  await fileInput.props.onChange({
    target: { files: [{ type: 'image/png', size: contract.FANPAGE_IMAGE_MAX_BYTES + 1, name: 'big.png' }], value: 'x' },
  });
  assert.ok(String(fashionState.harness.states[12]).length > 0);
  assert.equal(uploadCalls, 0, 'invalid files never call uploadFanpageMedia');
});

test('Finding #2: pressing Enter in #fanpage-verify-place-search triggers searchPlaces and never submits verification form', async () => {
  const searchQueries = [];
  let submitCalls = 0;

  const harness = makeStateHarness([
    [], // 0: history
    [samplePlace], // 1: places
    'Roastery', // 2: placeQuery
    samplePlace, // 3: selectedPlace
    '', // 4: businessCategory
    'SPACE', // 5: evidenceType
    [
      { localId: 'e1', type: 'SPACE', file: null, previewUrl: 'blob:1', mediaId: 'm1' },
      { localId: 'e2', type: 'MENU', file: null, previewUrl: 'blob:2', mediaId: 'm2' },
    ], // 6: evidenceItems
    '', // 7: businessRegistration
    '', // 8: contactPhone
    '', // 9: contactEmail
    '', // 10: note
    false, // 11: submitting
    '', // 12: error
    '', // 13: notice
  ]);

  const mod = loadTsx('../src/components/fanpage-verification-panel.tsx', {
    react: harness.react,
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ locale: 'en', setLocale() {} }) },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/place-contract': placeContract,
    '@/lib/fanpage-api': {
      searchPlaces: async query => {
        searchQueries.push(query);
        return { content: [samplePlace], page: 0, size: 20, totalElements: 1, totalPages: 1, last: true };
      },
      listMyVerifications: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
      uploadFanpageMedia: async () => ({ id: 'm-1', url: '/api/media/m-1/content/a.png' }),
      submitPageVerification: async () => {
        submitCalls++;
        return { id: 'v-1' };
      },
    },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/input': { Input: 'input' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });

  harness.reset();
  const tree = mod.FanpageVerificationPanel({ page: samplePage, isOwner: true });
  const allNodes = flatten(tree);
  const searchInput = allNodes.find(n => n.props?.id === 'fanpage-verify-place-search');
  assert.ok(searchInput, '#fanpage-verify-place-search input exists');

  // Must not be nested inside <form data-form="fanpage-verification">
  const verificationForm = allNodes.find(n => n.props?.['data-form'] === 'fanpage-verification');
  assert.ok(verificationForm, 'verification form exists');
  const formNodes = flatten(verificationForm);
  assert.equal(
    formNodes.some(n => n.props?.id === 'fanpage-verify-place-search'),
    false,
    'place search input must live outside the verification submit form',
  );

  // Must define onKeyDown that intercepts Enter, calls searchPlaces, and never submits
  assert.equal(typeof searchInput.props.onKeyDown, 'function', 'place search input handles onKeyDown');
  let enterPrevented = false;
  searchInput.props.onKeyDown({
    key: 'Enter',
    preventDefault() {
      enterPrevented = true;
    },
  });
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.equal(enterPrevented, true, 'Enter must call preventDefault()');
  assert.deepEqual(searchQueries, ['Roastery'], 'Enter must invoke searchPlaces with current query');
  assert.equal(submitCalls, 0, 'Enter in place search must never invoke submitPageVerification');

  // Non-Enter key should not trigger preventDefault or extra search
  let otherPrevented = false;
  searchInput.props.onKeyDown({
    key: 'a',
    preventDefault() {
      otherPrevented = true;
    },
  });
  assert.equal(otherPrevented, false);
  assert.equal(searchQueries.length, 1);
});
