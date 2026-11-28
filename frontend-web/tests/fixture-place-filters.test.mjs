import assert from 'node:assert/strict';
import { after, before, beforeEach, test } from 'node:test';
import { createFixture } from './backend-fixture.mjs';

let fixture;
let origin;

async function call(path, { body, token, method = 'GET', idempotencyKey } = {}) {
  const headers = {
    ...(body === undefined ? {} : { 'Content-Type': 'application/json' }),
    ...(token === undefined ? {} : { Authorization: `Bearer ${token}` }),
    ...(idempotencyKey === undefined ? {} : { 'Idempotency-Key': idempotencyKey }),
  };
  const response = await fetch(origin + path, {
    method,
    headers,
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  return { response, payload: await response.json() };
}

before(async () => {
  fixture = createFixture({ port: 0 });
  await fixture.listen();
  const address = fixture.server.address();
  origin = `http://127.0.0.1:${address.port}`;
});

after(async () => {
  await fixture.close();
});

beforeEach(() => {
  fixture.reset();
});

async function seedPlaces() {
  const places = [
    {
      place: {
        id: 'hl-loi',
        name: 'Highlands Coffee',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: ['bakery', 'study'],
        businessStatus: 'ACTIVE',
        recordStatus: 'ACTIVE',
        location: { address: '86 Lê Lợi, Quận 1, TP.HCM', latitude: 10.77, longitude: 106.7 },
      },
    },
    {
      place: {
        id: 'hl-hue',
        name: 'Highlands Coffee',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'ACTIVE',
        location: { address: '12 Nguyễn Huệ, Quận 1, TP.HCM', latitude: 10.774, longitude: 106.703 },
      },
    },
    {
      place: {
        id: 'muoi',
        name: 'Cà Phê Muối Chú Long',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'TEMPORARILY_CLOSED',
        recordStatus: 'ACTIVE',
        location: { address: '25 Đường 3 Tháng 2, Đà Lạt', latitude: null, longitude: null },
      },
      rating: { placeId: 'muoi', rating: 4.6, nReview: 5, summaryVersion: 1 },
    },
    {
      place: {
        id: 'closed',
        name: 'Tiệm Bánh Đà Lạt',
        primaryCategoryId: 'restaurant-food',
        secondaryCategoryIds: [],
        businessStatus: 'PERMANENTLY_CLOSED',
        recordStatus: 'ACTIVE',
        location: { address: '1 Phan Đình Phùng, Đà Lạt', latitude: null, longitude: null },
      },
      rating: { placeId: 'closed', rating: 3.0, nReview: 1, summaryVersion: 1 },
    },
    {
      place: {
        id: 'merged',
        name: 'Highlands Coffee cũ',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'MERGED',
        location: { address: '86 Lê Lợi, Quận 1', latitude: null, longitude: null },
      },
      rating: { placeId: 'merged', rating: 5.0, nReview: 9, summaryVersion: 1 },
    },
    {
      place: {
        id: 'archived',
        name: 'Cà Phê Muối lưu trữ',
        primaryCategoryId: 'cafe',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'ARCHIVED',
        location: { address: 'Đà Lạt', latitude: null, longitude: null },
      },
      rating: { placeId: 'archived', rating: 5.0, nReview: 4, summaryVersion: 1 },
    },
    {
      place: {
        id: 'percent-shop',
        name: 'Shop 100%_A',
        primaryCategoryId: 'fashion-store',
        secondaryCategoryIds: [],
        businessStatus: 'ACTIVE',
        recordStatus: 'ACTIVE',
        location: { address: 'Phố Huế, Hà Nội', latitude: null, longitude: null },
      },
    },
  ];
  for (const body of places) {
    const res = await call('/__test/seed-place', { method: 'POST', body });
    assert.equal(res.response.status, 200);
  }
}

test('GET /api/places excludes MERGED/ARCHIVED, ranks Vietnamese folded queries, treats %/_ literally, and never reads post content', async () => {
  await seedPlaces();
  await call('/api/posts', {
    method: 'POST',
    token: 'access-user-1',
    idempotencyKey: 'share-leak-check',
    body: { postType: 'SHARE', visibility: 'PUBLIC', placeId: 'percent-shop', content: 'Cà phê 5 sao yên tĩnh' },
  });

  assert.equal((await call('/api/places/merged')).response.status, 404);
  assert.equal((await call('/api/places/archived')).response.status, 404);

  const daLat = await call('/api/places?q=' + encodeURIComponent('ĐÀ LẠT'));
  assert.equal(daLat.response.status, 200);
  assert.deepEqual(daLat.payload.data.content.map(p => p.id), ['closed', 'muoi']);

  const folded = await call('/api/places?q=' + encodeURIComponent('ca phe le loi'));
  assert.equal(folded.response.status, 200);
  assert.deepEqual(folded.payload.data.content.map(p => p.id), []);

  const leLoi = await call('/api/places?q=' + encodeURIComponent('highlands le loi'));
  assert.deepEqual(leLoi.payload.data.content.map(p => p.id), ['hl-loi']);

  const literalPct = await call('/api/places?q=' + encodeURIComponent('100%_'));
  assert.deepEqual(literalPct.payload.data.content.map(p => p.id), ['percent-shop']);

  const noPostLeak = await call('/api/places?q=' + encodeURIComponent('yên tĩnh'));
  assert.equal(noPostLeak.payload.data.totalElements, 0);
});

test('GET /api/places filters by categoryId + minRating using ReviewScoring parity and exposes rating fields', async () => {
  await seedPlaces();
  // Create two reviews at hl-loi by user-1 (latest replaces earlier) + community rating -> 0.5*5 + 0.5*3 = 4.0
  const r1 = await call('/api/posts', {
    method: 'POST',
    token: 'access-user-1',
    idempotencyKey: 'r-loi-1',
    body: { postType: 'REVIEW', visibility: 'PUBLIC', placeId: 'hl-loi', content: 'Ổn', review: { authorScore: 2 } },
  });
  assert.equal(r1.response.status, 201);
  // Ensure timestamp difference by editing/adding second author or explicit createdAt on state.posts
  fixture.state.posts.find(p => p.id === r1.payload.data.postId).createdAt = '2026-11-20T10:00:00.000Z';
  const r2 = await call('/api/posts', {
    method: 'POST',
    token: 'access-user-1',
    idempotencyKey: 'r-loi-2',
    body: { postType: 'REVIEW', visibility: 'PUBLIC', placeId: 'hl-loi', content: 'Tuyệt', review: { authorScore: 5 } },
  });
  fixture.state.posts.find(p => p.id === r2.payload.data.postId).createdAt = '2026-11-21T10:00:00.000Z';
  const rate = await call(`/api/reviews/${r2.payload.data.postId}/community-rating`, {
    method: 'PUT',
    token: 'access-user-2',
    idempotencyKey: 'cr-loi-1',
    body: { score: 3 },
  });
  assert.equal(rate.response.status, 200);

  // hl-hue: user-1 score 5 (w=1), user-2 score 4 with 3 community ratings of 4 (w=3) -> 4.25
  const h1 = await call('/api/posts', {
    method: 'POST',
    token: 'access-user-1',
    idempotencyKey: 'r-hue-1',
    body: { postType: 'REVIEW', visibility: 'PUBLIC', placeId: 'hl-hue', content: 'Ngon', review: { authorScore: 5 } },
  });
  const h2 = await call('/api/posts', {
    method: 'POST',
    token: 'access-user-2',
    idempotencyKey: 'r-hue-2',
    body: { postType: 'REVIEW', visibility: 'PUBLIC', placeId: 'hl-hue', content: 'Khá', review: { authorScore: 4 } },
  });
  for (const uid of ['user-1', 'user-3', 'user-4']) {
    const cr = await call(`/api/reviews/${h2.payload.data.postId}/community-rating`, {
      method: 'PUT',
      token: `access-${uid}`,
      idempotencyKey: `cr-hue-${uid}`,
      body: { score: 4 },
    });
    assert.equal(cr.response.status, 200);
  }
  assert.ok(h1.payload.data.postId);

  const min4 = await call('/api/places?minRating=4');
  assert.equal(min4.response.status, 200);
  assert.deepEqual(min4.payload.data.content.map(p => p.id), ['muoi', 'hl-hue', 'hl-loi']);
  assert.equal(min4.payload.data.content[0].rating, 4.6);
  assert.equal(min4.payload.data.content[0].reviewCount, 5);
  assert.equal(min4.payload.data.content[1].rating, 4.25);
  assert.equal(min4.payload.data.content[1].reviewCount, 2);
  assert.equal(min4.payload.data.content[2].rating, 4);
  assert.equal(min4.payload.data.content[2].reviewCount, 1);
  assert.equal(min4.payload.data.content[2].primaryCategory.name, 'Café');
  assert.deepEqual(min4.payload.data.content[2].secondaryCategories.map(c => c.id), ['bakery', 'study']);

  const bySecondaryAndRating = await call('/api/places?categoryId=study&minRating=4');
  assert.deepEqual(bySecondaryAndRating.payload.data.content.map(p => p.id), ['hl-loi']);

  const min1 = await call('/api/places?minRating=1');
  assert.deepEqual(min1.payload.data.content.map(p => p.id), ['muoi', 'hl-hue', 'hl-loi', 'closed']);

  const unratedDetail = await call('/api/places/percent-shop');
  assert.equal(unratedDetail.payload.data.rating, null);
  assert.equal(unratedDetail.payload.data.reviewCount, 0);
});

test('GET /api/places rejects unknown attributeIds/amenityIds, unknown/duplicate params, bad minRating, and oversized q with 400', async () => {
  await seedPlaces();
  assert.equal((await call('/api/places?attributeIds=quiet-space')).response.status, 200);
  assert.equal((await call('/api/places?amenityIds=wifi')).response.status, 200);
  const badQueries = [
    '/api/places?attributeIds=unknown-attr',
    '/api/places?amenityIds=unknown-amenity',
    '/api/places?unknown=1',
    '/api/places?minRating=3&minRating=4',
    '/api/places?q=a&q=b',
    '/api/places?minRating=0',
    '/api/places?minRating=5.5',
    '/api/places?minRating=NaN',
    '/api/places?minRating=Infinity',
    '/api/places?minRating=',
    '/api/places?q=' + encodeURIComponent('x'.repeat(201)),
    '/api/places?q=' + encodeURIComponent('1 2 3 4 5 6 7 8 9 10 11'),
  ];
  for (const path of badQueries) {
    const res = await call(path);
    assert.equal(res.response.status, 400, `expected 400 for ${path}`);
    assert.equal(res.payload.success, false);
  }
});
