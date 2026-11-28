import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as apiClient from '../src/lib/api-client.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as placeFilterContract from '../src/lib/place-filter-contract.ts';
import * as proposalContract from '../src/lib/proposal-contract.ts';

const jsx = (type, props) => ({ type, props });
const flatten = tree =>
  Array.isArray(tree)
    ? tree.flatMap(flatten)
    : tree && typeof tree === 'object'
      ? [tree, ...flatten(tree.props?.children)]
      : [];
const textOf = node => {
  if (typeof node === 'string' || typeof node === 'number') return String(node);
  if (Array.isArray(node)) return node.map(textOf).join('');
  if (node && typeof node === 'object') return textOf(node.props?.children);
  return '';
};
const tick = async () => {
  for (let i = 0; i < 12; i++) await Promise.resolve();
};
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

const SAMPLE_PLACES = [
  {
    id: 'place-cafe-high',
    name: 'Cà phê Góc Sân',
    primaryCategoryId: 'cafe',
    secondaryCategoryIds: ['study'],
    businessStatus: 'ACTIVE',
    recordStatus: 'ACTIVE',
    location: { address: '86 Lê Lợi, Q.1, TP.HCM', latitude: 10.77, longitude: 106.7 },
    primaryCategory: { id: 'cafe', name: 'Café' },
    secondaryCategories: [{ id: 'study', name: 'Học tập' }],
    rating: 4.5,
    reviewCount: 12,
  },
  {
    id: 'place-closed-unrated',
    name: 'Lụa Nhỏ Studio',
    primaryCategoryId: 'fashion-store',
    secondaryCategoryIds: [],
    businessStatus: 'TEMPORARILY_CLOSED',
    recordStatus: 'ACTIVE',
    location: { address: '26 Xuân Thủy, Thảo Điền', latitude: null, longitude: null },
    rating: null,
    reviewCount: 0,
  },
];

function pageOf(content, overrides = {}) {
  return {
    content,
    page: 0,
    size: 12,
    totalElements: content.length,
    totalPages: content.length ? 1 : 0,
    last: true,
    ...overrides,
  };
}

const DEFAULT_AMENITIES_RESPONSE = placeFilterContract.CANONICAL_AMENITY_OPTIONS.map(option => ({
  id: option.id,
  name: option.labelVi,
}));

function mountPlaceDiscovery({ responder, amenitiesResponder, locale = 'vi' } = {}) {
  const slots = [];
  const effects = [];
  const calls = [];
  const amenityCalls = [];
  let cursor = 0;
  let geoAccessed = 0;
  let nodes = [];
  const resolveAmenities = amenitiesResponder ?? (async () => DEFAULT_AMENITIES_RESPONSE);

  const hooks = {
    useRef: v => (slots[cursor++] ??= { current: v }),
    useState: v => {
      const i = cursor++;
      if (!(i in slots)) slots[i] = typeof v === 'function' ? v() : v;
      return [
        slots[i],
        next => {
          slots[i] = typeof next === 'function' ? next(slots[i]) : next;
        },
      ];
    },
    useEffect: (cb, deps) => {
      const i = cursor++;
      const prev = slots[i];
      if (!prev || !deps || deps.some((d, idx) => !Object.is(d, prev.deps[idx]))) {
        slots[i] = { deps, cleanup: prev?.cleanup };
        effects.push(() => {
          slots[i].cleanup?.();
          slots[i].cleanup = cb();
        });
      }
    },
  };

  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL('../src/components/place-discovery.tsx', import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
    }).outputText,
    {
      exports,
      Error,
      Promise,
      AbortController,
      setTimeout,
      clearTimeout,
      navigator: {
        get geolocation() {
          geoAccessed += 1;
          return {};
        },
      },
      require: name => {
        if (name === 'react') return hooks;
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name === 'next/link') return { __esModule: true, default: 'a' };
        if (name === '@/lib/api-client') return { api: { request: async () => ({}) }, ApiError: apiClient.ApiError, SessionChangedError: apiClient.SessionChangedError };
        if (name === './social-provider' || name === '@/components/social-provider') {
          return { useSocial: () => ({ locale, setLocale() {} }) };
        }
        if (name === '@/lib/i18n') return i18n;
        if (name === '@/lib/place-contract') return placeContract;
        if (name === '@/lib/place-filter-contract') return placeFilterContract;
        if (name === '@/lib/proposal-contract') return proposalContract;
        if (name === './ui/button' || name === '@/components/ui/button') return { Button: 'button' };
        if (name === './ui/input' || name === '@/components/ui/input') return { Input: 'input' };
        return new Proxy({}, { get: (_, k) => String(k) });
      },
    },
  );

  const h = {
    calls,
    amenityCalls,
    getGeoAccessed: () => geoAccessed,
    render() {
      cursor = 0;
      const tree = exports.PlaceDiscovery({
        requestPlaces: async (path, options) => {
          calls.push({ path, options });
          return responder(path, options);
        },
        requestAmenities: async options => {
          amenityCalls.push({ options });
          return resolveAmenities(options);
        },
      });
      for (const run of effects.splice(0)) run();
      nodes = flatten(tree);
      return nodes;
    },
    byTestId: id => nodes.find(n => n.props?.['data-testid'] === id),
    allByTestIdPrefix: prefix => nodes.filter(n => String(n.props?.['data-testid'] ?? '').startsWith(prefix)),
    nodes: () => nodes,
    text: () => textOf(nodes),
  };

  h.render();
  return h;
}

test('PlaceDiscovery renders interactive Phase-2 attribute and amenity chips, bilingual labels, and zero price/area filters', async () => {
  for (const locale of ['vi', 'en']) {
    const h = mountPlaceDiscovery({
      locale,
      responder: async () => pageOf(SAMPLE_PLACES),
    });
    await tick();
    h.render();

    assert.equal(h.getGeoAccessed(), 0, 'never accesses navigator.geolocation');
    assert.ok(h.byTestId('place-filter-search'), 'renders search input');
    assert.ok(h.byTestId('place-filter-category-all'));
    assert.ok(h.byTestId('place-filter-category-cafe'));
    assert.ok(h.byTestId('place-filter-category-restaurant-food'));
    assert.ok(h.byTestId('place-filter-category-fashion-store'));
    assert.ok(h.byTestId('place-filter-rating-any'));
    assert.ok(h.byTestId('place-filter-rating-3'));
    assert.ok(h.byTestId('place-filter-rating-3.5'));
    assert.ok(h.byTestId('place-filter-rating-4'));
    assert.ok(h.byTestId('place-filter-rating-4.5'));

    assert.equal(h.byTestId('place-filter-upcoming-seams'), undefined);
    assert.equal(h.allByTestIdPrefix('place-seam-attr-').length, 0);
    assert.equal(h.allByTestIdPrefix('place-seam-amenity-').length, 0);
    assert.ok(h.byTestId('place-filter-attributes-group'));
    assert.ok(h.byTestId('place-filter-amenities-group'));
    const attrChips = h.allByTestIdPrefix('place-filter-attr-');
    const amenityChips = h.allByTestIdPrefix('place-filter-amenity-');
    assert.equal(attrChips.length, 12);
    assert.equal(amenityChips.length, 10);
    assert.ok(attrChips.every(n => !n.props?.disabled));
    assert.ok(amenityChips.every(n => !n.props?.disabled));
    assert.equal(h.allByTestIdPrefix('place-filter-price-').length, 0);
    assert.equal(h.allByTestIdPrefix('place-filter-area-').length, 0);

    const renderedText = h.text();
    assert.ok(renderedText.includes('Cà phê Góc Sân'));
    assert.ok(renderedText.includes('4.5'));
    assert.ok(renderedText.includes(locale === 'vi' ? 'Chưa có đánh giá' : 'Unrated'));
    assert.ok(renderedText.includes(locale === 'vi' ? 'Tạm đóng cửa' : 'Temporarily closed'));
    assert.equal(h.byTestId('place-card-view-place-cafe-high')?.props?.href, '/places/place-cafe-high');
    assert.ok(h.byTestId('place-card-directions-place-cafe-high')?.props?.href?.includes('10.77%2C106.7'));
    assert.equal(h.byTestId('place-card-directions-place-closed-unrated'), undefined);
  }
});

test('PlaceDiscovery builds combined /api/places queries and clears filters on Clear click', async () => {
  const h = mountPlaceDiscovery({
    responder: async () => pageOf([SAMPLE_PLACES[0]]),
  });
  await tick();
  h.render();

  h.byTestId('place-filter-category-cafe').props.onClick();
  h.render();
  await tick();
  h.render();

  h.byTestId('place-filter-rating-4.5').props.onClick();
  h.render();
  await tick();
  h.render();

  h.byTestId('place-filter-search').props.onChange({ target: { value: 'Cà phê' } });
  h.render();
  h.byTestId('place-filter-form').props.onSubmit({ preventDefault() {} });
  h.render();
  await tick();
  h.render();

  assert.equal(
    h.calls.at(-1).path,
    '/api/places?q=C%C3%A0%20ph%C3%AA&categoryId=cafe&minRating=4.5&page=0&size=12',
  );

  h.byTestId('place-filter-clear').props.onClick();
  h.render();
  await tick();
  h.render();

  assert.equal(h.byTestId('place-filter-search').props.value, '');
  assert.equal(h.calls.at(-1).path, '/api/places?page=0&size=12');
});

test('Review Focus #4: out-of-order slow response never overwrites newer filter and input stays mounted while loading', async () => {
  let resolveSlow;
  const h = mountPlaceDiscovery({
    responder: async path => {
      if (path.includes('categoryId=cafe')) {
        return new Promise(resolve => {
          resolveSlow = resolve;
        });
      }
      if (path.includes('categoryId=fashion-store')) {
        return pageOf([SAMPLE_PLACES[1]]);
      }
      return pageOf(SAMPLE_PLACES);
    },
  });
  await tick();
  h.render();

  h.byTestId('place-filter-category-cafe').props.onClick();
  h.render();
  assert.ok(h.byTestId('place-filter-search'), 'search input stays mounted while loading');
  assert.ok(h.byTestId('place-discovery-loading'), 'loading status shown');

  h.byTestId('place-filter-category-fashion-store').props.onClick();
  h.render();
  await tick();
  h.render();
  assert.ok(h.text().includes('Lụa Nhỏ Studio'));

  resolveSlow(pageOf([SAMPLE_PLACES[0]]));
  await tick();
  h.render();
  assert.ok(h.text().includes('Lụa Nhỏ Studio'));
  assert.equal(h.text().includes('Cà phê Góc Sân'), false);
});

test('PlaceDiscovery renders empty state, error retry, and client-side query validation alert', async () => {
  let shouldFail = true;
  const h = mountPlaceDiscovery({
    responder: async path => {
      if (shouldFail) throw new apiClient.ApiError('Server down', 503);
      if (path.includes('categoryId=cafe')) return pageOf([]);
      return pageOf([SAMPLE_PLACES[0]]);
    },
  });
  await tick();
  h.render();

  const alert = h.nodes().find(n => n.props?.role === 'alert');
  assert.ok(alert && textOf(alert).includes('Server down'));
  assert.ok(h.byTestId('place-discovery-retry'));

  shouldFail = false;
  h.byTestId('place-discovery-retry').props.onClick();
  h.render();
  await tick();
  h.render();
  assert.ok(h.text().includes('Cà phê Góc Sân'));

  h.byTestId('place-filter-category-cafe').props.onClick();
  h.render();
  await tick();
  h.render();
  assert.ok(h.byTestId('place-discovery-empty'));

  const beforeValidationCalls = h.calls.length;
  h.byTestId('place-filter-search').props.onChange({ target: { value: '1 2 3 4 5 6 7 8 9 10 11' } });
  h.render();
  await sleep(300);
  h.render();
  assert.equal(h.calls.length, beforeValidationCalls, 'does not send invalid >10 keyword query');
  assert.ok(h.byTestId('place-filter-validation'));
});
