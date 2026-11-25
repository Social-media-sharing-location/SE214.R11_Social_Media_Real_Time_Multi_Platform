import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  FANPAGE_EVIDENCE_MAX_FILES,
  FANPAGE_IMAGE_MAX_BYTES,
  isFanpagePlaceConflictError,
  isSafeMediaUrl,
  isVerifiablePlaceStatus,
  mapFanpageError,
  parseFanpage,
  parseFanpageMediaMetadata,
  parseFanpagePage,
  parsePageAdmin,
  parseVerification,
  parseVerificationPage,
  requiredEvidenceTypesForCategory,
  validateAddAdminInput,
  validateCreateFanpageInput,
  validateDecisionInput,
  validateFanpageImageFile,
  validateVerificationDraft,
} from '../src/lib/fanpage-contract.ts';

test('BR-15 requiredEvidenceTypesForCategory mirrors Java OR logic across place and business category', () => {
  assert.deepEqual(requiredEvidenceTypesForCategory('cafe', null), ['SPACE', 'MENU']);
  assert.deepEqual(requiredEvidenceTypesForCategory(null, 'Ẩm thực Việt'), ['SPACE', 'MENU']);
  assert.deepEqual(requiredEvidenceTypesForCategory('fashion-store', ''), ['SPACE', 'CATALOG']);
  assert.deepEqual(requiredEvidenceTypesForCategory('general', 'Thời trang nữ'), ['SPACE', 'CATALOG']);
  assert.deepEqual(requiredEvidenceTypesForCategory('cafe', 'fashion'), ['SPACE', 'MENU', 'CATALOG']);
  assert.deepEqual(requiredEvidenceTypesForCategory('bookstore', null), []);
});

test('Review Focus #1 & #5: verification draft blocks RELOCATED/PERMANENTLY_CLOSED, empty or missing BR-15 types, >10 files, and invalid media files', () => {
  assert.equal(isVerifiablePlaceStatus('ACTIVE'), true);
  assert.equal(isVerifiablePlaceStatus('TEMPORARILY_CLOSED'), true);
  assert.equal(isVerifiablePlaceStatus('PERMANENTLY_CLOSED'), false);
  assert.equal(isVerifiablePlaceStatus('RELOCATED'), false);

  assert.match(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'PERMANENTLY_CLOSED', placeCategory: 'cafe', evidence: [{ mediaId: 'm1', type: 'SPACE' }, { mediaId: 'm2', type: 'MENU' }] }, 'en') ?? '', /closed|relocated/i);
  assert.match(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'RELOCATED', placeCategory: 'cafe', evidence: [{ mediaId: 'm1', type: 'SPACE' }, { mediaId: 'm2', type: 'MENU' }] }, 'en') ?? '', /closed|relocated/i);
  assert.match(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'ACTIVE', placeCategory: 'cafe', evidence: [{ mediaId: 'm1', type: 'SPACE' }] }, 'en') ?? '', /MENU/);
  assert.match(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'ACTIVE', placeCategory: 'fashion-store', evidence: [{ mediaId: 'm1', type: 'SPACE' }] }, 'en') ?? '', /CATALOG/);
  assert.ok(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'ACTIVE', placeCategory: 'bookstore', evidence: [] }, 'en'));
  assert.equal(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'ACTIVE', placeCategory: 'cafe', evidence: [{ mediaId: 'm1', type: 'SPACE' }, { mediaId: 'm2', type: 'MENU' }] }, 'vi'), null);

  const tooMany = Array.from({ length: FANPAGE_EVIDENCE_MAX_FILES + 1 }, (_, i) => ({ mediaId: `m${i}`, type: 'SPACE' }));
  assert.ok(validateVerificationDraft({ placeId: 'p1', placeBusinessStatus: 'ACTIVE', placeCategory: 'other', evidence: tooMany }));

  assert.ok(validateFanpageImageFile({ type: 'video/mp4', size: 1024 }, 'en'));
  assert.ok(validateFanpageImageFile({ type: 'image/png', size: 0 }, 'en'));
  assert.ok(validateFanpageImageFile({ type: 'image/png', size: FANPAGE_IMAGE_MAX_BYTES + 1 }, 'en'));
  assert.equal(validateFanpageImageFile({ type: 'image/webp', size: 2048 }, 'vi'), null);
});

test('AT-31 & F03: validateAddAdminInput strictly rejects OWNER escalation and blank userId', () => {
  assert.ok(validateAddAdminInput('u2', 'OWNER', 'en'));
  assert.ok(validateAddAdminInput('   ', 'ADMIN', 'vi'));
  assert.equal(validateAddAdminInput('u2', 'ADMIN', 'vi'), null);
  assert.equal(validateAddAdminInput('u2', 'EDITOR', 'en'), null);
});

test('validateCreateFanpageInput & validateDecisionInput enforce required fields', () => {
  assert.ok(validateCreateFanpageInput({ name: '   ' }, 'en'));
  assert.equal(validateCreateFanpageInput({ name: 'Góc Sân Coffee', category: 'cafe' }, 'vi'), null);
  assert.ok(validateDecisionInput('REJECT', '   ', 'en'));
  assert.equal(validateDecisionInput('REJECT', 'Missing signage photo', 'en'), null);
  assert.equal(validateDecisionInput('APPROVE', '', 'vi'), null);
});

test('Review Focus #2: AT-32 409 FANPAGE_PLACE_CONFLICT detected via message even when code is absent', () => {
  const err409 = { status: 409, message: 'FANPAGE_PLACE_CONFLICT: Place already has an active official fanpage' };
  assert.equal(isFanpagePlaceConflictError(err409), true);
  assert.match(mapFanpageError(err409, 'decide_verification', 'vi'), /Official Fanpage/i);
  assert.match(mapFanpageError({ status: 409, code: 'PLACE_CLOSED', message: 'Cannot verify' }, 'submit_verification', 'en'), /closed|relocated/i);
  assert.match(mapFanpageError({ status: 403, message: 'Only page owner may perform this action' }, 'manage_admins', 'en'), /owner/i);
});

test('Strict runtime parsers validate live backend DTO shapes and safe media URLs', () => {
  const page = parseFanpage({ id: 'pg-1', name: 'Cafe', category: 'cafe', description: null, avatarUrl: null, coverUrl: null, ownerId: 'u1', followerCount: 3, verified: true, officialPlaceId: 'pl-1', verifiedAt: '2026-11-25T00:00:00Z', createdAt: '2026-11-25T00:00:00Z' });
  assert.equal(page?.officialPlaceId, 'pl-1');
  assert.equal(parseFanpage({ id: '', name: 'x', ownerId: 'u1' }), null);
  assert.equal(parseFanpagePage({ content: [page], page: 0, size: 20, totalElements: 1, totalPages: 1, last: true })?.content.length, 1);

  const verif = parseVerification({ id: 'v1', fanpageId: 'pg-1', placeId: 'pl-1', applicantId: 'u1', status: 'CONFLICT', evidenceMediaIds: ['m1'], businessCategory: 'cafe', rejectionReason: 'Conflict', createdAt: '2026-11-25T00:00:00Z' });
  assert.equal(verif?.status, 'CONFLICT');
  assert.equal(parseVerificationPage({ content: [verif], page: 0, size: 20, totalElements: 1, totalPages: 1, last: true })?.totalElements, 1);
  assert.equal(parsePageAdmin({ id: 'a1', pageId: 'pg-1', userId: 'u2', role: 'EDITOR', addedAt: '2026-11-25T00:00:00Z' })?.role, 'EDITOR');

  assert.equal(isSafeMediaUrl('https://cdn.example.test/a.png'), true);
  assert.equal(isSafeMediaUrl('/api/media/m1/content/a.png'), true);
  assert.equal(isSafeMediaUrl('javascript:alert(1)'), false);
  assert.equal(isSafeMediaUrl('data:image/svg+xml,<svg/>'), false);
  assert.equal(parseFanpageMediaMetadata({ id: 'm1', url: 'https://cdn.example.test/a.png' })?.id, 'm1');
  assert.equal(parseFanpageMediaMetadata({ id: 'm1', url: 'javascript:alert(1)' }), null);
});

test('parseFanpageMediaMetadata accepts ownerId: null for MediaFileResponse.withoutOwner', () => {
  const withoutOwner = parseFanpageMediaMetadata({
    id: 'm2',
    ownerId: null,
    url: '/api/media/m2/content/evidence.png',
    contentType: 'image/png',
    purpose: 'PAGE',
    sizeBytes: 1024,
    createdAt: '2026-11-25T00:00:00Z',
  });
  assert.deepEqual(withoutOwner, {
    id: 'm2',
    ownerId: null,
    url: '/api/media/m2/content/evidence.png',
    contentType: 'image/png',
    purpose: 'PAGE',
    sizeBytes: 1024,
    createdAt: '2026-11-25T00:00:00Z',
  });
  assert.equal(parseFanpageMediaMetadata({ id: 'm3', ownerId: 'u1', url: 'https://cdn.example.test/b.png' })?.ownerId, 'u1');
  assert.equal(parseFanpageMediaMetadata({ id: 'm4', ownerId: 123, url: 'https://cdn.example.test/c.png' }), null);
});
