import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  buildGoogleMapsDirectionsUrl,
  businessStatusLabel,
  categoryDisplayName,
  categoryLabel,
  formatCoordinate,
  isPlaceInteractionClosed,
  parsePlaceDetail,
  parsePlacePostPage,
  parsePlacePostRead,
  parsePlaceRating,
  parseReviewRatingSummary,
} from '../src/lib/place-contract.ts';

test('AT-43 buildGoogleMapsDirectionsUrl produces exact Google Maps URL and normalizes -0 and small exponents', () => {
  assert.equal(
    buildGoogleMapsDirectionsUrl(10.7735, 106.6590),
    'https://www.google.com/maps/dir/?api=1&destination=10.7735%2C106.659',
  );
  assert.equal(formatCoordinate(-0), '0');
  assert.equal(formatCoordinate(1e-7), '0.0000001');
  assert.equal(
    buildGoogleMapsDirectionsUrl(-0, 1e-7),
    'https://www.google.com/maps/dir/?api=1&destination=0%2C0.0000001',
  );
  assert.equal(buildGoogleMapsDirectionsUrl(null, null), null);
  assert.equal(buildGoogleMapsDirectionsUrl(10.77, null), null);
  assert.equal(buildGoogleMapsDirectionsUrl(91, 106), null);
  assert.equal(buildGoogleMapsDirectionsUrl(Number.NaN, 106), null);
});

test('parsePlaceDetail accepts valid Place with coords or both-null coords and rejects one-sided null or bad enums', () => {
  const valid = {
    id: 'place/a b#1',
    name: 'Cà phê Góc Sân',
    primaryCategoryId: 'cafe',
    secondaryCategoryIds: ['restaurant-food'],
    businessStatus: 'ACTIVE',
    recordStatus: 'ACTIVE',
    location: { address: '227 Nguyễn Văn Cừ', latitude: 10.7735, longitude: 106.659 },
  };
  assert.deepEqual(parsePlaceDetail(valid), valid);
  assert.equal(parsePlaceDetail({ ...valid, location: { address: '227 NVC', latitude: null, longitude: null } })?.location.latitude, null);
  assert.equal(parsePlaceDetail({ ...valid, location: { address: '227 NVC', latitude: 10.77, longitude: null } }), null);
  assert.equal(parsePlaceDetail({ ...valid, businessStatus: 'UNKNOWN' }), null);
  assert.equal(parsePlaceDetail({ ...valid, secondaryCategoryIds: ['cafe', 'cafe'] }), null);
  assert.equal(categoryLabel('cafe'), 'Café');
  assert.equal(categoryLabel('future-cat'), 'future-cat');
  assert.equal(businessStatusLabel('TEMPORARILY_CLOSED'), 'Tạm đóng cửa');
});

test('parsePlaceRating enforces PB-02 rating/nReview invariant', () => {
  assert.deepEqual(parsePlaceRating({ placeId: 'place-1', rating: 4.5, nReview: 2, summaryVersion: 1 }), {
    placeId: 'place-1', rating: 4.5, nReview: 2, summaryVersion: 1,
  });
  assert.equal(parsePlaceRating({ placeId: 'place-1', rating: null, nReview: 0, summaryVersion: 1 })?.rating, null);
  assert.equal(parsePlaceRating({ placeId: 'place-1', rating: 4, nReview: 0, summaryVersion: 1 }), null);
  assert.equal(parsePlaceRating({ placeId: 'place-1', rating: null, nReview: 1, summaryVersion: 1 }), null);
  assert.equal(parsePlaceRating({ placeId: 'place-1', rating: 5.5, nReview: 1, summaryVersion: 1 }), null);
});

test('parsePlacePostRead enforces strict PostFull vs ANONYMOUS_READ_ONLY privacy boundary', () => {
  const anon = {
    postId: 'rev-1', postType: 'REVIEW', visibility: 'FRIENDS', placeId: 'place-1',
    accessMode: 'ANONYMOUS_READ_ONLY', author: null, authorDisplay: 'Người dùng ẩn danh',
    content: 'Quán yên tĩnh', publishStatus: 'PUBLISHED',
    permissions: { canViewAuthor: false, canReact: false, canComment: false, canRate: false },
  };
  assert.deepEqual(parsePlacePostRead(anon), anon);
  // Leaky ANONYMOUS_READ_ONLY variants must be rejected
  assert.equal(parsePlacePostRead({ ...anon, author: { id: 'u1' } }), null);
  assert.equal(parsePlacePostRead({ ...anon, mediaUrls: ['/api/media/m1/content/a.png'] }), null);
  assert.equal(parsePlacePostRead({ ...anon, permissions: { ...anon.permissions, canReact: true } }), null);
  assert.equal(parsePlacePostRead({ ...anon, authorDisplay: 'Real Name' }), null);

  const fullReview = {
    postId: 'rev-2', postType: 'REVIEW', visibility: 'PUBLIC', placeId: 'place-1',
    accessMode: 'FULL', author: { id: 'u2', displayName: 'Bạn Kiểm Thử' },
    content: 'Đồ uống ngon', publishedAt: '2026-11-22T10:00:00Z', mediaUrls: [],
    publishStatus: 'PUBLISHED',
    permissions: { canViewAuthor: true, canReact: true, canComment: true, canRate: true },
    review: { authorScore: 5, attributes: [{ attributeId: 'drink-quality', score: 5 }] },
  };
  assert.deepEqual(parsePlacePostRead(fullReview), fullReview);
  assert.equal(parsePlacePostRead({ ...fullReview, review: undefined }), null);
  assert.equal(parsePlacePostRead({ ...fullReview, postType: 'SHARE' }), null);
  assert.equal(parsePlacePostRead({ ...fullReview, review: { authorScore: 4.5 } }), null);
  assert.equal(
    parsePlacePostRead({ ...fullReview, review: { authorScore: 5, attributes: [{ attributeId: 'drink-quality', score: 4.5 }] } }),
    null,
  );

  const page = parsePlacePostPage({ content: [anon, fullReview], page: 0, size: 20, totalElements: 2, totalPages: 1, last: true });
  assert.equal(page?.content.length, 2);
  assert.equal(parsePlacePostPage({ content: [{ bad: true }], page: 0, size: 20, totalElements: 1, totalPages: 1, last: true }), null);

  const withEditMeta = parsePlacePostRead({ ...fullReview, editCount: 1, version: 3 });
  assert.equal(withEditMeta?.editCount, 1);
  assert.equal(withEditMeta?.version, 3);
  assert.equal(parsePlacePostRead({ ...fullReview, editCount: 3 }), null);
  assert.equal(parsePlacePostRead({ ...fullReview, version: 0 }), null);
});

test('parseReviewRatingSummary validates guest, authenticated, and malformed summaries', () => {
  const guest = {
    reviewId: 'r1',
    authorScore: 5,
    communityCount: 0,
    communityAverage: null,
    reviewScore: 5,
    weight: 1,
    summaryVersion: 1,
  };
  assert.deepEqual(parseReviewRatingSummary(guest), guest);

  const rated = {
    reviewId: 'r1',
    authorScore: 5,
    communityCount: 1,
    communityAverage: 3,
    reviewScore: 4,
    weight: 2,
    myScore: 3,
    summaryVersion: 2,
  };
  assert.deepEqual(parseReviewRatingSummary(rated), rated);
  assert.deepEqual(parseReviewRatingSummary({ ...rated, myScore: null }), { ...rated, myScore: null });

  assert.equal(parseReviewRatingSummary({ ...guest, authorScore: 0 }), null);
  assert.equal(parseReviewRatingSummary({ ...guest, communityCount: 0, communityAverage: 4 }), null);
  assert.equal(parseReviewRatingSummary({ ...rated, myScore: 6 }), null);
  assert.equal(parseReviewRatingSummary({ ...guest, reviewId: '' }), null);
});

test('isPlaceInteractionClosed and localized businessStatusLabel enforce closure rules', () => {
  assert.equal(isPlaceInteractionClosed(null), false);
  assert.equal(isPlaceInteractionClosed(undefined), false);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'ACTIVE', recordStatus: 'ACTIVE' }), false);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'TEMPORARILY_CLOSED', recordStatus: 'ACTIVE' }), false);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'PERMANENTLY_CLOSED', recordStatus: 'ACTIVE' }), true);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'RELOCATED', recordStatus: 'ACTIVE' }), true);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'ACTIVE', recordStatus: 'ARCHIVED' }), true);
  assert.equal(isPlaceInteractionClosed({ businessStatus: 'ACTIVE', recordStatus: 'MERGED' }), true);

  assert.equal(businessStatusLabel('TEMPORARILY_CLOSED', 'en'), 'Temporarily closed');
  assert.equal(businessStatusLabel('ACTIVE', 'en'), 'Active');
  assert.equal(businessStatusLabel('PERMANENTLY_CLOSED', 'en'), 'Permanently closed');
  assert.equal(businessStatusLabel('RELOCATED', 'en'), 'Relocated');
  assert.equal(businessStatusLabel('TEMPORARILY_CLOSED'), 'Tạm đóng cửa');
});

test('SE214-36: parsePlaceDetail preserves optional category summaries and rating fields while enforcing invariants', () => {
  const base = {
    id: 'place-1',
    name: 'Highlands Coffee',
    primaryCategoryId: 'cafe',
    secondaryCategoryIds: ['study'],
    businessStatus: 'ACTIVE',
    recordStatus: 'ACTIVE',
    location: { address: '86 Lê Lợi', latitude: 10.77, longitude: 106.7 },
  };
  assert.deepEqual(parsePlaceDetail(base), base);

  const enriched = {
    ...base,
    primaryCategory: { id: 'cafe', name: 'Café' },
    secondaryCategories: [{ id: 'study', name: 'Học tập' }],
    rating: 4.5,
    reviewCount: 2,
  };
  assert.deepEqual(parsePlaceDetail(enriched), enriched);

  const unrated = { ...base, rating: null, reviewCount: 0 };
  assert.deepEqual(parsePlaceDetail(unrated), unrated);

  assert.equal(parsePlaceDetail({ ...base, rating: 4.5, reviewCount: 0 }), null);
  assert.equal(parsePlaceDetail({ ...base, rating: null, reviewCount: 2 }), null);
  assert.equal(parsePlaceDetail({ ...base, rating: 0.5, reviewCount: 1 }), null);
  assert.equal(parsePlaceDetail({ ...base, rating: 5.5, reviewCount: 1 }), null);
  assert.equal(parsePlaceDetail({ ...base, rating: Number.NaN, reviewCount: 1 }), null);
  assert.equal(parsePlaceDetail({ ...base, rating: null, reviewCount: -1 }), null);
  assert.equal(parsePlaceDetail({ ...base, primaryCategory: { id: 'restaurant-food', name: 'Food' } }), null);
  assert.equal(parsePlaceDetail({ ...base, secondaryCategories: [{ id: 'bakery', name: 'Bánh' }] }), null);
});

test('SE214-36: categoryDisplayName localizes known categories and falls back cleanly', () => {
  assert.equal(categoryDisplayName('cafe', 'vi'), 'Cà phê');
  assert.equal(categoryDisplayName('cafe', 'en'), 'Café');
  assert.equal(categoryDisplayName('restaurant-food', 'vi'), 'Nhà hàng / Ẩm thực');
  assert.equal(categoryDisplayName('restaurant-food', 'en'), 'Restaurant/Food');
  assert.equal(categoryDisplayName('fashion-store', 'vi'), 'Cửa hàng thời trang');
  assert.equal(categoryDisplayName('fashion-store', 'en'), 'Fashion Store');
  assert.equal(categoryDisplayName('study', 'vi', 'Học tập'), 'Học tập');
  assert.equal(categoryDisplayName('study', 'vi'), 'study');
});
