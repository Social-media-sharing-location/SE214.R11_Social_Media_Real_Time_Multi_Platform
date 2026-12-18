import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as placePostContract from '../src/lib/place-post-contract.ts';

const jsx = (type, props) => ({ type, props });
const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : [];

function loadSpatialMapRail({ posts = [], placesById = {}, people = [], friends = [], following = [], blocked = [], locale = 'vi', activePlaceId = null } = {}) {
  let geoCalled = 0;
  let openedPlace = null;
  let selectedPlace = null;
  const social = {
    self: { id: 'u1', name: 'Nguyễn Minh Quân', avatar: 'share_avatar_circle.png' },
    feedPosts: posts,
    placesById,
    people,
    friends,
    following,
    blocked,
    locale,
    setLocale() {},
    openComposerForPlace(place) { openedPlace = place; },
    toggleFollow: async () => {},
    setToast() {},
  };
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL('../src/components/spatial-map-rail.tsx', import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
    }).outputText,
    {
      exports,
      navigator: {
        get geolocation() {
          geoCalled += 1;
          return {};
        },
      },
      require: name => {
        if (name === 'react') return { useState: v => [v, () => {}], useMemo: fn => fn(), useRef: v => ({ current: v }) };
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name === 'next/link') return { default: 'a' };
        if (name === './social-provider') return { useSocial: () => social };
        if (name === '@/lib/i18n') return i18n;
        if (name === '@/lib/place-contract') return placeContract;
        if (name === '@/lib/place-post-contract') return placePostContract;
        if (name === '@/lib/adapters') return { assetUrl: v => v };
        if (name === '@/lib/social-relationship-contract') return { mapRelationshipError: () => 'err' };
        if (name === './ui/button') return { Button: 'button' };
        return new Proxy({}, { get: (_, key) => key });
      },
    },
  );
  const tree = exports.SpatialMapRail({
    activePlaceId,
    onSelectPlace: id => { selectedPlace = id; },
  });
  return { exports, nodes: flatten(tree), getGeoCalled: () => geoCalled, getOpenedPlace: () => openedPlace, getSelectedPlace: () => selectedPlace };
}

test('deriveSpatialSpots extracts real place-linked posts and hydrated places without fake landmarks or geolocation', () => {
  const { exports, getGeoCalled } = loadSpatialMapRail();
  const emptySpots = exports.deriveSpatialSpots([], 'vi');
  assert.equal(emptySpots.length, 0, 'never fabricates synthetic landmarks when no real backend places exist');
  assert.equal(getGeoCalled(), 0, 'never accesses navigator.geolocation');

  const posts = [
    { id: 'p1', placeId: 'place-cafe-1', location: 'Cà phê Góc Sân', authorScore: 5, postType: 'REVIEW', author: 'A', text: 'Ngon', theme: 'blue', time: 'now', likes: 2, comments: [] },
    { id: 'p2', placeId: 'place-cafe-1', location: 'Cà phê Góc Sân', authorScore: 4, postType: 'REVIEW', author: 'B', text: 'Ổn', theme: 'blue', time: 'now', likes: 1, comments: [] },
  ];
  const merged = exports.deriveSpatialSpots(posts, 'vi');
  assert.equal(merged.length, 1);
  assert.equal(merged[0].id, 'place-cafe-1');
  assert.equal(merged[0].name, 'Cà phê Góc Sân');
  assert.equal(merged[0].reviewCount, 2);
  assert.equal(merged[0].score, 4.5);
  assert.equal(merged[0].isLandmark, false, 'feed-derived spot is a real backend place');
  assert.equal(merged[0].latitude, null, 'feed-derived spot never fabricates unrelated landmark coordinates');
  assert.equal(merged[0].longitude, null);
});

test('SpatialMapRail renders honest empty state without synthetic landmarks and links real backend places cleanly', () => {
  const emptyState = loadSpatialMapRail({
    people: [
      { id: 'u1', name: 'Nguyễn Minh Quân', avatar: 'a.png', bio: '', location: '' },
      { id: 'u2', name: 'Trần Nguyễn Phương Anh', avatar: 'b.png', bio: '', location: '' },
    ],
  });
  assert.equal(emptyState.getGeoCalled(), 0);
  assert.ok(emptyState.nodes.some(n => n.props?.['data-testid'] === 'spatial-map-empty'), 'renders honest empty state when DB has no places');
  assert.ok(!emptyState.nodes.some(n => typeof n.props?.href === 'string' && n.props.href.startsWith('/places/saigon-')), 'never links synthetic landmark to 404 /places/saigon-*');
  const stackedSpans = emptyState.nodes.filter(n => typeof n.props?.className === 'string' && n.props.className.includes('name-line'));
  assert.equal(stackedSpans.length, 0, 'never splits Vietnamese person names into vertical name-line spans');
  const suggestionName = emptyState.nodes.find(n => n.props?.children === 'Trần Nguyễn Phương Anh');
  assert.ok(suggestionName, 'renders full multi-word Vietnamese name on a single element');

  const withRealPlace = loadSpatialMapRail({
    posts: [
      { id: 'p1', placeId: 'place-1', location: 'Cà phê Góc Sân', authorScore: 5, postType: 'REVIEW', author: 'A', text: 'Ngon', theme: 'blue', time: 'now', likes: 2, comments: [] },
    ],
  });
  assert.ok(withRealPlace.nodes.some(n => n.props?.href === '/places/place-1'), 'links real feed place to /places/place-1');
  assert.ok(!withRealPlace.nodes.some(n => n.props?.['data-testid'] === 'spatial-directions-link'), 'omits fabricated directions when feed DTO has no coordinates');
});

test('SpatialMapRail respects hydrated PlaceDetail businessStatus and posting guard', () => {
  const closedPlace = {
    id: 'place-closed',
    name: 'Quán Đã Đóng',
    primaryCategoryId: 'restaurant-food',
    secondaryCategoryIds: [],
    businessStatus: 'PERMANENTLY_CLOSED',
    recordStatus: 'ACTIVE',
    location: { address: '12 Lê Lợi', latitude: 10.77, longitude: 106.70 },
  };
  const closedRail = loadSpatialMapRail({
    posts: [{ id: 'p1', placeId: 'place-closed', author: 'A', text: 'Từng ngon', theme: 'blue', time: 'now', likes: 1, comments: [] }],
    placesById: { 'place-closed': closedPlace },
  });
  const closedBtn = closedRail.nodes.find(n => n.props?.['data-testid'] === 'spatial-write-review-btn');
  assert.equal(closedBtn?.props?.disabled, true, 'disables CTA for PERMANENTLY_CLOSED place');
  closedBtn.props.onClick();
  assert.equal(closedRail.getOpenedPlace(), null, 'never opens composer for closed place');
  assert.ok(JSON.stringify(closedRail.nodes).includes('Đóng cửa vĩnh viễn'), 'displays real closed businessStatus');

  const tempPlace = { ...closedPlace, id: 'place-temp', name: 'Quán Tạm Nghỉ', businessStatus: 'TEMPORARILY_CLOSED' };
  const tempRail = loadSpatialMapRail({
    posts: [{ id: 'p2', placeId: 'place-temp', author: 'A', text: 'Check', theme: 'blue', time: 'now', likes: 1, comments: [] }],
    placesById: { 'place-temp': tempPlace },
    locale: 'en',
  });
  const tempBtn = tempRail.nodes.find(n => n.props?.['data-testid'] === 'spatial-write-review-btn');
  assert.equal(tempBtn?.props?.disabled, false);
  tempBtn.props.onClick();
  assert.deepEqual(tempRail.getOpenedPlace(), tempPlace, 'passes real hydrated PlaceDetail to openComposerForPlace');
  assert.ok(JSON.stringify(tempRail.nodes).includes('Temporarily closed'));
});

test('C-09: SpatialMapRail prefers authoritative place.rating over feed post average and excludes friends/following from suggestions', () => {
  const rail = loadSpatialMapRail({
    posts: [
      { id: 'p1', placeId: 'pl-auth', location: 'Auth Cafe', authorScore: 2, postType: 'REVIEW', author: 'A', text: 'Ok', theme: 'blue', time: 'now', likes: 1, comments: [] },
    ],
    placesById: {
      'pl-auth': {
        id: 'pl-auth',
        name: 'Auth Cafe',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'ACTIVE',
        rating: 4.7,
        location: { address: '1 Nguyễn Huệ', latitude: 10.77, longitude: 106.7 },
      },
    },
    people: [
      { id: 'u1', name: 'Self', avatar: '', bio: '', location: '' },
      { id: 'u-friend', name: 'Already Friend', avatar: '', bio: '', location: '' },
      { id: 'u-followed', name: 'Already Followed', avatar: '', bio: '', location: '' },
      { id: 'u-stranger', name: 'Fresh Stranger', avatar: '', bio: '', location: '' },
    ],
    friends: ['u-friend'],
    following: ['u-followed'],
  });

  const spots = rail.exports.deriveSpatialSpots(
    [{ id: 'p1', placeId: 'pl-auth', location: 'Auth Cafe', authorScore: 2, postType: 'REVIEW', author: 'A', text: 'Ok', theme: 'blue', time: 'now', likes: 1, comments: [] }],
    'vi',
    {
      'pl-auth': {
        id: 'pl-auth',
        name: 'Auth Cafe',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'ACTIVE',
        rating: 4.7,
        location: { address: '1 Nguyễn Huệ', latitude: 10.77, longitude: 106.7 },
      },
    },
  );
  assert.equal(spots[0]?.score, 4.7, 'authoritative PlaceDetail.rating wins over single-post authorScore');
  const treeJson = JSON.stringify(rail.nodes);
  assert.equal(treeJson.includes('Already Friend'), false, 'friends excluded from suggestions');
  assert.equal(treeJson.includes('Already Followed'), false, 'already-followed excluded from suggestions');
  assert.equal(treeJson.includes('Fresh Stranger'), true, 'unconnected user appears in suggestions');
});
