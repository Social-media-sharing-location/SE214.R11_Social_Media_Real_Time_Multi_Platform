import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  createFanpageApi,
  defaultFanpagePlaceInfoAdapter,
} from '../src/lib/fanpage-api.ts';

function sampleFanpage(overrides = {}) {
  return {
    id: 'pg-1',
    name: 'Sài Gòn Roastery',
    category: 'cafe',
    description: 'Specialty coffee',
    avatarUrl: null,
    coverUrl: null,
    ownerId: 'u-1',
    followerCount: 1,
    verified: false,
    officialPlaceId: null,
    verifiedAt: null,
    createdAt: '2026-11-25T00:00:00Z',
    ...overrides,
  };
}

function sampleVerification(overrides = {}) {
  return {
    id: 'ver-1',
    fanpageId: 'pg-1',
    placeId: 'pl-1',
    applicantId: 'u-1',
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
    ...overrides,
  };
}

test('Review Focus #1: submitPageVerification always includes fanpageId in request body', async () => {
  const calls = [];
  const client = {
    async request(path, options) {
      calls.push({ path, options });
      return sampleVerification();
    },
  };
  const fanpageApi = createFanpageApi(client);
  const res = await fanpageApi.submitPageVerification('pg-1', {
    placeId: 'pl-1',
    businessCategory: 'cafe',
    evidence: [
      { mediaId: 'm-1', type: 'SPACE' },
      { mediaId: 'm-2', type: 'MENU' },
    ],
  });
  assert.equal(res.id, 'ver-1');
  assert.equal(calls.length, 1);
  assert.equal(calls[0].path, '/api/pages/pg-1/verifications');
  assert.equal(calls[0].options.method, 'POST');
  assert.equal(calls[0].options.body.fanpageId, 'pg-1');
  assert.equal(calls[0].options.body.placeId, 'pl-1');
});

test('uploadFanpageMedia sends FormData with default purpose="PAGE" to /api/media/upload', async () => {
  const calls = [];
  const client = {
    async request(path, options) {
      calls.push({ path, options });
      return { id: 'm-99', url: '/api/media/m-99/content/photo.png' };
    },
  };
  const fanpageApi = createFanpageApi(client);
  const file = new File([new Uint8Array([137, 80, 78, 71])], 'photo.png', { type: 'image/png' });
  const uploaded = await fanpageApi.uploadFanpageMedia(file);
  assert.deepEqual(uploaded, { id: 'm-99', url: '/api/media/m-99/content/photo.png' });
  assert.equal(calls[0].path, '/api/media/upload');
  assert.equal(calls[0].options.method, 'POST');
  assert.ok(calls[0].options.body instanceof FormData);
  assert.equal(calls[0].options.body.get('purpose'), 'PAGE');
  assert.ok(calls[0].options.body.get('file'));
});

test('Review Focus #3: createPagePost sends strictly legacy fields with no PlaceLinkedPostPayload keys', async () => {
  const calls = [];
  const client = {
    async request(path, options) {
      calls.push({ path, options });
      return { id: 'post-1', authorId: 'u-1', pageId: 'pg-1', content: 'Hello', privacy: 'PUBLIC' };
    },
  };
  const fanpageApi = createFanpageApi(client);
  await fanpageApi.createPagePost({ pageId: 'pg-1', content: 'Hello' });
  const body = calls[0].options.body;
  assert.deepEqual(Object.keys(body).sort(), ['content', 'pageId', 'privacy']);
  assert.equal(body.privacy, 'PUBLIC');
  assert.equal(body.pageId, 'pg-1');
  for (const forbidden of ['postType', 'placeId', 'placeProposalId', 'visibility', 'review', 'mediaIds', 'authorId', 'groupId']) {
    assert.equal(forbidden in body, false, `must omit ${forbidden}`);
  }

  await fanpageApi.createPagePost({
    pageId: 'pg-1',
    content: 'With photo',
    mediaUrls: ['/api/media/m-1/content/a.png'],
    privacy: 'FRIENDS',
  });
  assert.deepEqual(calls[1].options.body.mediaUrls, ['/api/media/m-1/content/a.png']);
  assert.equal(calls[1].options.body.privacy, 'FRIENDS');
});

test('listAdminVerifications encodes optional status query accurately', async () => {
  const paths = [];
  const client = {
    async request(path) {
      paths.push(path);
      return { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0, last: true };
    },
  };
  const fanpageApi = createFanpageApi(client);
  await fanpageApi.listAdminVerifications({ status: 'CONFLICT' });
  await fanpageApi.listAdminVerifications();
  assert.equal(paths[0], '/api/fanpage-verifications?status=CONFLICT&page=0&size=20');
  assert.equal(paths[1], '/api/fanpage-verifications?page=0&size=20');
});

test('isManagedFanpage and isFollowingFanpage paginate safely and terminate cleanly', async () => {
  const paths = [];
  const client = {
    async request(path) {
      paths.push(path);
      if (path.includes('page=0')) {
        return { content: [sampleFanpage({ id: 'pg-0' })], page: 0, size: 50, totalElements: 2, totalPages: 2, last: false };
      }
      return { content: [sampleFanpage({ id: 'pg-target' })], page: 1, size: 50, totalElements: 2, totalPages: 2, last: true };
    },
  };
  const fanpageApi = createFanpageApi(client);
  assert.equal(await fanpageApi.isManagedFanpage('pg-target'), true);
  assert.equal(paths.length, 2);

  paths.length = 0;
  assert.equal(await fanpageApi.isFollowingFanpage('pg-missing'), false);
  assert.equal(paths.length, 2);
});

test('Decision 1A: defaultFanpagePlaceInfoAdapter performs zero HTTP calls and returns editableViaBackend=false', async () => {
  const originalFetch = globalThis.fetch;
  let fetchCalled = false;
  globalThis.fetch = () => {
    fetchCalled = true;
    throw new Error('fetch must not be called');
  };
  try {
    const info = await defaultFanpagePlaceInfoAdapter.loadInfo(sampleFanpage(), null);
    assert.equal(fetchCalled, false);
    assert.equal(info.editableViaBackend, false);
    assert.equal(info.pendingCanonicalRequest, null);
    assert.deepEqual(info.selfDeclared, {
      openingHours: null,
      photos: [],
      menuOrCatalogUrls: [],
      amenities: [],
    });
  } finally {
    globalThis.fetch = originalFetch;
  }
});
