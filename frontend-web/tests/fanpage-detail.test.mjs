import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';
import * as contract from '../src/lib/fanpage-contract.ts';
import * as placeContract from '../src/lib/place-contract.ts';

const jsx = (type, props, key) => ({ type, props, key });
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

const samplePage = {
  id: 'pg-1',
  name: 'Sài Gòn Roastery',
  category: 'cafe',
  description: 'Specialty coffee',
  avatarUrl: null,
  coverUrl: null,
  ownerId: 'u-owner',
  followerCount: 18,
  verified: true,
  officialPlaceId: 'place-cafe-1',
  verifiedAt: '2026-11-25T00:00:00Z',
  createdAt: '2026-11-25T00:00:00Z',
};

test('AT-31 & F03: FanpageAdminsPanel displays immutable OWNER, restricts role dropdown to ADMIN/EDITOR, and hides actions from non-owners', () => {
  const renderAdmins = (isOwner, locale = 'vi') => {
    const harness = makeStateHarness();
    const mod = loadTsx('../src/components/fanpage-admins-panel.tsx', {
      react: harness.react,
      'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
      './social-provider': { useSocial: () => ({ locale, setLocale() {} }) },
      '@/lib/i18n': i18n,
      '@/lib/fanpage-contract': contract,
      '@/lib/fanpage-api': {
        addOrUpdateFanpageAdmin: async () => ({ id: 'a1', pageId: 'pg-1', userId: 'u2', role: 'ADMIN', addedAt: null }),
        removeFanpageAdmin: async () => {},
        searchUsers: async () => ({ content: [] }),
      },
      '@/components/ui/button': { Button: 'button' },
      '@/components/ui/input': { Input: 'input' },
    });
    harness.reset();
    const tree = mod.FanpageAdminsPanel({ page: samplePage, isOwner });
    return { tree, nodes: flatten(tree) };
  };

  const ownerView = renderAdmins(true, 'vi');
  assert.match(textOf(ownerView.tree), /u-owner/);
  assert.match(textOf(ownerView.tree), /OWNER/);
  const roleSelect = ownerView.nodes.find(n => n.props?.['data-testid'] === 'fanpage-admin-role-select');
  assert.ok(roleSelect, 'role select exists for OWNER');
  const options = flatten(roleSelect).filter(n => n.type === 'option').map(n => n.props?.value);
  assert.deepEqual(options, ['ADMIN', 'EDITOR']);
  assert.equal(options.includes('OWNER'), false, 'OWNER must never appear in assignable options');

  const nonOwnerView = renderAdmins(false, 'vi');
  assert.match(textOf(nonOwnerView.tree), /Chỉ OWNER mới được quản lý quản trị viên; không thể tự nâng lên OWNER/);
  assert.equal(nonOwnerView.nodes.some(n => n.props?.['data-testid'] === 'fanpage-admin-role-select'), false);
});

test('Review Focus #3 & #4: FanpageDetail renders verified badge, follow toggle, 5 semantic tabs, manager-only legacy post composer', async () => {
  const createdPayloads = [];

  const renderDetail = ({ selfId, isManager = false, following = false, locale = 'vi', postDraft = 'Grand opening!' }) => {
    // State order in FanpageDetail:
    // 0: page, 1: officialPlace, 2: following, 3: isManager, 4: posts, 5: followers,
    // 6: activeTab, 7: loading, 8: error, 9: followPending,
    // 10: postContent, 11: postPrivacy, 12: postMediaUrls, 13: postPending, 14: postError
    const harness = makeStateHarness([
      samplePage,
      null,
      following,
      isManager,
      [],
      [],
      'posts',
      false,
      '',
      false,
      postDraft,
      'PUBLIC',
      [],
      false,
      '',
    ]);

    const mod = loadTsx('../src/components/fanpage-detail.tsx', {
      react: harness.react,
      'next/link': { __esModule: true, default: 'a' },
      'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
      './social-provider': { useSocial: () => ({ self: { id: selfId }, locale, setLocale() {} }) },
      '@/lib/i18n': i18n,
      '@/lib/fanpage-contract': contract,
      '@/lib/place-contract': placeContract,
      '@/lib/fanpage-api': {
        getFanpage: async () => samplePage,
        isFollowingFanpage: async () => following,
        isManagedFanpage: async () => isManager,
        followFanpage: async () => ({ id: 'f1', pageId: 'pg-1', userId: selfId, createdAt: null }),
        unfollowFanpage: async () => {},
        listFanpageFollowers: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
        listPagePosts: async () => ({ content: [] }),
        createPagePost: async input => {
          createdPayloads.push(input);
          return { id: 'post-9', authorId: selfId, pageId: input.pageId, content: input.content, privacy: input.privacy };
        },
        uploadFanpageMedia: async () => ({ id: 'm1', url: '/api/media/m1/content/a.png' }),
        getOfficialPlace: async () => null,
      },
      './fanpage-info-panel': { FanpageInfoPanel: 'fanpage-info-panel' },
      './fanpage-verification-panel': { FanpageVerificationPanel: 'fanpage-verification-panel' },
      './fanpage-admins-panel': { FanpageAdminsPanel: 'fanpage-admins-panel' },
      './secure-media': { SecureImage: 'img' },
      '@/components/ui/button': { Button: 'button' },
      '@/components/ui/textarea': { Textarea: 'textarea' },
    });

    harness.reset();
    const tree = mod.FanpageDetail({ id: 'pg-1' });
    return { tree, nodes: flatten(tree), harness };
  };

  // Owner view
  const owner = renderDetail({ selfId: 'u-owner', isManager: false, following: false, locale: 'vi' });
  const verifiedLink = owner.nodes.find(n => n.props?.href === '/places/place-cafe-1');
  assert.ok(verifiedLink, 'Official Verified badge links to /places/place-cafe-1');
  const ownerInboxLink = owner.nodes.find(n => n.props?.['data-testid'] === 'fanpage-inbox-link');
  assert.equal(ownerInboxLink?.props?.href, '/messages?fanpage=pg-1', 'Official owner sees Fanpage inbox shortcut');
  assert.match(textOf(owner.tree), /18/);
  assert.match(textOf(owner.tree), /Theo dõi/);

  // 5 semantic tabs
  assert.ok(owner.nodes.some(n => n.props?.role === 'tablist'));
  const tabs = owner.nodes.filter(n => n.props?.role === 'tab');
  assert.equal(tabs.length, 5);
  assert.equal(tabs.filter(n => n.props?.['aria-selected'] === true).length, 1);

  // Post composer visible for OWNER & submits legacy payload
  const form = owner.nodes.find(n => n.props?.['data-form'] === 'fanpage-post');
  assert.ok(form, 'OWNER sees page post composer');
  await form.props.onSubmit({ preventDefault() {} });
  assert.equal(createdPayloads.length, 1);
  assert.deepEqual(JSON.parse(JSON.stringify(createdPayloads[0])), {
    pageId: 'pg-1',
    content: 'Grand opening!',
    privacy: 'PUBLIC',
    mediaUrls: [],
  });
  for (const forbidden of ['postType', 'placeId', 'visibility', 'review', 'mediaIds']) {
    assert.equal(forbidden in createdPayloads[0], false);
  }

  // Non-owner Manager (ADMIN/EDITOR) also sees post composer and Official Fanpage inbox shortcut
  const manager = renderDetail({ selfId: 'u-editor', isManager: true, following: true, locale: 'en' });
  assert.ok(manager.nodes.some(n => n.props?.['data-form'] === 'fanpage-post'), 'Manager sees post composer');
  assert.equal(manager.nodes.find(n => n.props?.['data-testid'] === 'fanpage-inbox-link')?.props?.href, '/messages?fanpage=pg-1');
  assert.match(textOf(manager.tree), /Following/);

  // Plain Viewer does NOT see post composer or Fanpage inbox shortcut
  const viewer = renderDetail({ selfId: 'u-viewer', isManager: false, following: false, locale: 'en' });
  assert.equal(viewer.nodes.some(n => n.props?.['data-form'] === 'fanpage-post'), false, 'Viewer cannot see post composer');
  assert.equal(viewer.nodes.some(n => n.props?.['data-testid'] === 'fanpage-inbox-link'), false, 'Viewer cannot see Fanpage inbox shortcut');
  assert.match(textOf(viewer.tree), /Follow/);

  // Unverified / blank officialPlaceId page hides Fanpage inbox shortcut even for owner
  const unverifiedHarness = makeStateHarness([
    { ...samplePage, verified: false, officialPlaceId: '   ' },
    null, false, true, [], [], 'posts', false, '', false, '', 'PUBLIC', [], false, '',
  ]);
  const unverifiedMod = loadTsx('../src/components/fanpage-detail.tsx', {
    react: unverifiedHarness.react,
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ self: { id: 'u-owner' }, locale: 'vi', setLocale() {} }) },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/place-contract': placeContract,
    '@/lib/fanpage-api': {},
    './fanpage-info-panel': { FanpageInfoPanel: 'fanpage-info-panel' },
    './fanpage-verification-panel': { FanpageVerificationPanel: 'fanpage-verification-panel' },
    './fanpage-admins-panel': { FanpageAdminsPanel: 'fanpage-admins-panel' },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });
  unverifiedHarness.reset();
  const unverifiedNodes = flatten(unverifiedMod.FanpageDetail({ id: 'pg-1' }));
  assert.equal(unverifiedNodes.some(n => n.props?.['data-testid'] === 'fanpage-inbox-link'), false);
});

function makeEffectHarness(initialStates = []) {
  let stateIdx = 0;
  let effectIdx = 0;
  const states = [...initialStates];
  const prevDeps = [];
  const cleanups = [];
  const pendingEffects = [];
  const capturedDeps = [];

  const useState = init => {
    const i = stateIdx++;
    if (!(i in states)) states[i] = typeof init === 'function' ? init() : init;
    const setter = next => {
      states[i] = typeof next === 'function' ? next(states[i]) : next;
    };
    return [states[i], setter];
  };

  const useEffect = (cb, deps) => {
    const i = effectIdx++;
    if (deps) capturedDeps[i] = deps;
    const prev = prevDeps[i];
    const changed =
      !prev ||
      !deps ||
      prev.length !== deps.length ||
      deps.some((d, j) => !Object.is(d, prev[j]));
    if (changed) {
      prevDeps[i] = deps ? [...deps] : undefined;
      pendingEffects.push({ i, cb });
    }
  };

  return {
    reset() {
      stateIdx = 0;
      effectIdx = 0;
    },
    states,
    capturedDeps,
    async flushEffects() {
      while (pendingEffects.length > 0) {
        const { i, cb } = pendingEffects.shift();
        if (typeof cleanups[i] === 'function') cleanups[i]();
        cleanups[i] = cb();
      }
      await new Promise(resolve => setTimeout(resolve, 15));
    },
    react: {
      useState,
      useEffect,
      useRef: v => ({ current: v }),
      useCallback: fn => fn,
      useMemo: fn => fn(),
    },
  };
}

test('Finding #1: FanpageDetail does not refetch or unmount tabs on VI->EN toggle, translates errors on render, and /pages/[id] keys by decodedId', async () => {
  let locale = 'vi';
  let getFanpageCalls = 0;
  const harness = makeEffectHarness();

  const mod = loadTsx('../src/components/fanpage-detail.tsx', {
    react: harness.react,
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ self: { id: 'u-owner' }, locale, setLocale() {} }) },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/place-contract': placeContract,
    '@/lib/fanpage-api': {
      getFanpage: async () => {
        getFanpageCalls++;
        return samplePage;
      },
      isFollowingFanpage: async () => false,
      isManagedFanpage: async () => true,
      followFanpage: async () => ({ id: 'f1', pageId: 'pg-1', userId: 'u-owner', createdAt: null }),
      unfollowFanpage: async () => {},
      listFanpageFollowers: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
      listPagePosts: async () => ({ content: [] }),
      createPagePost: async () => ({ id: 'p1' }),
      uploadFanpageMedia: async () => ({ id: 'm1', url: '/api/media/m1/content/a.png' }),
      getOfficialPlace: async () => null,
    },
    './fanpage-info-panel': { FanpageInfoPanel: 'fanpage-info-panel' },
    './fanpage-verification-panel': { FanpageVerificationPanel: 'fanpage-verification-panel' },
    './fanpage-admins-panel': { FanpageAdminsPanel: 'fanpage-admins-panel' },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });

  // Initial mount in VI
  harness.reset();
  mod.FanpageDetail({ id: 'pg-1' });
  await harness.flushEffects();
  assert.equal(getFanpageCalls, 1);

  // Switch to verification tab and render
  harness.states[6] = 'verification';
  harness.reset();
  const viTree = mod.FanpageDetail({ id: 'pg-1' });
  await harness.flushEffects();
  assert.ok(flatten(viTree).some(n => n.type === 'fanpage-verification-panel'), 'verification tab mounted');

  // Toggle locale VI -> EN: must NOT refetch, must NOT enter loading, must keep verification tab mounted
  locale = 'en';
  harness.reset();
  const enTree = mod.FanpageDetail({ id: 'pg-1' });
  await harness.flushEffects();
  assert.equal(getFanpageCalls, 1, 'locale toggle must not trigger redundant getFanpage refetch');
  assert.equal(harness.states[7], false, 'loading must remain false on locale toggle');
  assert.ok(flatten(enTree).some(n => n.type === 'fanpage-verification-panel'), 'verification tab must stay mounted');
  for (const deps of harness.capturedDeps) {
    assert.equal(deps.includes('vi') || deps.includes('en'), false, 'fetch useEffect deps must not include locale');
  }

  // Error path: toggling VI -> EN dynamically translates visible fetch error without refetching
  let errLocale = 'vi';
  let errCalls = 0;
  const errHarness = makeEffectHarness();
  const errMod = loadTsx('../src/components/fanpage-detail.tsx', {
    react: errHarness.react,
    'next/link': { __esModule: true, default: 'a' },
    'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
    './social-provider': { useSocial: () => ({ self: { id: 'u-owner' }, locale: errLocale, setLocale() {} }) },
    '@/lib/i18n': i18n,
    '@/lib/fanpage-contract': contract,
    '@/lib/place-contract': placeContract,
    '@/lib/fanpage-api': {
      getFanpage: async () => {
        errCalls++;
        throw { status: 404 };
      },
      isFollowingFanpage: async () => false,
      isManagedFanpage: async () => false,
      followFanpage: async () => ({ id: 'f1', pageId: 'pg-1', userId: 'u-owner', createdAt: null }),
      unfollowFanpage: async () => {},
      listFanpageFollowers: async () => ({ content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true }),
      listPagePosts: async () => ({ content: [] }),
      createPagePost: async () => ({ id: 'p1' }),
      uploadFanpageMedia: async () => ({ id: 'm1', url: '/api/media/m1/content/a.png' }),
      getOfficialPlace: async () => null,
    },
    './fanpage-info-panel': { FanpageInfoPanel: 'fanpage-info-panel' },
    './fanpage-verification-panel': { FanpageVerificationPanel: 'fanpage-verification-panel' },
    './fanpage-admins-panel': { FanpageAdminsPanel: 'fanpage-admins-panel' },
    './secure-media': { SecureImage: 'img' },
    '@/components/ui/button': { Button: 'button' },
    '@/components/ui/textarea': { Textarea: 'textarea' },
  });

  errHarness.reset();
  errMod.FanpageDetail({ id: 'missing-id' });
  await errHarness.flushEffects();
  errHarness.reset();
  const viErrTree = errMod.FanpageDetail({ id: 'missing-id' });
  assert.match(textOf(viErrTree), /Không tìm thấy/);

  errLocale = 'en';
  errHarness.reset();
  const enErrTree = errMod.FanpageDetail({ id: 'missing-id' });
  await errHarness.flushEffects();
  assert.equal(errCalls, 1, 'error locale toggle must not refetch');
  assert.match(textOf(enErrTree), /not found/i);

  // /pages/[id]/page.tsx passes key={decodedId} to FanpageDetail
  const routeMod = loadTsx('../src/app/pages/[id]/page.tsx', {
    '@/components/fanpage-detail': { FanpageDetail: 'FanpageDetail' },
    '@/lib/route': { decodeRoute: v => decodeURIComponent(v) },
  });
  const routeEl = await routeMod.default({ params: Promise.resolve({ id: 'pg%2042' }) });
  assert.equal(routeEl.key, 'pg 42', 'FanpageDetail must be keyed by decodedId');
  assert.equal(routeEl.props.id, 'pg 42');
});

test('PR109-1 & PR109-3: FanpageDetail formats post/follower ISO timestamps via <time> and detaches draft media images', () => {
  const renderWithState = (activeTab, extra = {}) => {
    const harness = makeStateHarness([
      samplePage,
      null,
      false,
      true,
      [{ id: 'p-1', content: 'Hello', createdAt: '2026-11-25T14:30:00.000Z', mediaUrls: [] }],
      [{ id: 'f-1', pageId: 'pg-1', userId: 'u-2', createdAt: '2026-11-25T15:45:00.000Z' }],
      activeTab,
      false,
      '',
      false,
      '',
      'PUBLIC',
      extra.postMediaUrls ?? [],
      false,
      '',
    ]);
    const mod = loadTsx('../src/components/fanpage-detail.tsx', {
      react: harness.react,
      'next/link': { __esModule: true, default: 'a' },
      'lucide-react': new Proxy({}, { get: (_, k) => String(k) }),
      './social-provider': { useSocial: () => ({ self: { id: 'u-owner' }, locale: 'vi', setLocale() {} }) },
      '@/lib/i18n': i18n,
      '@/lib/fanpage-contract': contract,
      '@/lib/place-contract': placeContract,
      '@/lib/fanpage-api': {},
      './fanpage-info-panel': { FanpageInfoPanel: 'fanpage-info-panel' },
      './fanpage-verification-panel': { FanpageVerificationPanel: 'fanpage-verification-panel' },
      './fanpage-admins-panel': { FanpageAdminsPanel: 'fanpage-admins-panel' },
      './secure-media': { SecureImage: 'img' },
      '@/components/ui/button': { Button: 'button' },
      '@/components/ui/textarea': { Textarea: 'textarea' },
    });
    harness.reset();
    return { harness, nodes: flatten(mod.FanpageDetail({ id: 'pg-1' })) };
  };

  const postsView = renderWithState('posts', {
    postMediaUrls: ['/api/media/m1/content/a.png', '/api/media/m2/content/b.png'],
  });
  const postTime = postsView.nodes.find(n => n.type === 'time' && n.props?.dateTime === '2026-11-25T14:30:00.000Z');
  assert.ok(postTime, 'post timestamp rendered in <time dateTime=...>');
  assert.notEqual(textOf(postTime).trim(), '2026-11-25T14:30:00.000Z', 'raw ISO timestamp must be formatted');

  const removeFirst = postsView.nodes.find(n => n.props?.['data-testid'] === 'fanpage-post-media-remove-0');
  assert.ok(removeFirst, 'remove button exists for uploaded composer media');
  removeFirst.props.onClick();
  assert.deepEqual(Array.from(postsView.harness.states[12]), ['/api/media/m2/content/b.png']);

  const followersView = renderWithState('followers');
  const followerTime = followersView.nodes.find(n => n.type === 'time' && n.props?.dateTime === '2026-11-25T15:45:00.000Z');
  assert.ok(followerTime, 'follower timestamp rendered in <time dateTime=...>');
  assert.notEqual(textOf(followerTime).trim(), '2026-11-25T15:45:00.000Z');
});
