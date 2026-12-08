import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createTasteApi } from '../src/lib/taste-api.ts';
import { isHabit, parseTasteProfile, sentimentTone, strictnessTone, percent } from '../src/lib/taste-contract.ts';

const aspect = overrides => ({
  key: 'quiet-space',
  label: 'Không gian yên tĩnh',
  official: true,
  interest: 0.78,
  strictness: -1.2,
  sentiment: -0.8,
  confidence: 0.77,
  supportingReviews: 3,
  evidence: ['Nhạc to quá, không học được'],
  ...overrides,
});

const profile = overrides => ({
  aiConfigured: true,
  analyzedReviews: 1,
  totalReviews: 1,
  categoryMix: [{ categoryId: 'cafe', label: 'Cà phê', share: 1 }],
  aspects: [aspect()],
  ...overrides,
});

test('parseTasteProfile accepts a valid reply, including null strictness/sentiment for free aspects', () => {
  const parsed = parseTasteProfile(profile({ aspects: [aspect(), aspect({ key: 'free-1', label: 'nhạc', official: false, strictness: null, sentiment: undefined })] }));
  assert.equal(parsed.aspects.length, 2);
  assert.equal(parsed.aspects[1].strictness, null);
  assert.equal(parsed.aspects[1].sentiment, null);
});

test('parseTasteProfile rejects malformed replies instead of rendering garbage', () => {
  assert.equal(parseTasteProfile(null), null);
  assert.equal(parseTasteProfile([]), null);
  assert.equal(parseTasteProfile(profile({ aiConfigured: 'yes' })), null);
  assert.equal(parseTasteProfile(profile({ totalReviews: -1 })), null);
  assert.equal(parseTasteProfile(profile({ aspects: [aspect({ interest: 1.5 })] })), null);
  assert.equal(parseTasteProfile(profile({ aspects: [aspect({ supportingReviews: undefined })] })), null);
  assert.equal(parseTasteProfile(profile({ aspects: [aspect({ evidence: [1] })] })), null);
  assert.equal(parseTasteProfile(profile({ categoryMix: [{ categoryId: 'cafe' }] })), null);
});

test('strictness and sentiment wording only appears when the signal is clear', () => {
  assert.equal(strictnessTone(aspect({ strictness: -0.5 })), 'demanding');
  assert.equal(strictnessTone(aspect({ strictness: 0.7 })), 'easygoing');
  assert.equal(strictnessTone(aspect({ strictness: -0.2 })), null);
  assert.equal(strictnessTone(aspect({ strictness: null })), null);
  assert.equal(sentimentTone(aspect({ sentiment: -0.8 })), 'negative');
  assert.equal(sentimentTone(aspect({ sentiment: 0.9 })), 'positive');
  assert.equal(sentimentTone(aspect({ sentiment: 0.1 })), null);
  assert.equal(percent(0.784), 78);
  assert.equal(isHabit(aspect({ supportingReviews: 1 })), false);
  assert.equal(isHabit(aspect({ supportingReviews: 2 })), true);
});

test('taste api reads the own profile and hides an aspect through the exact backend routes', async () => {
  const calls = [];
  const api = createTasteApi({
    async request(path, options) {
      calls.push({ path, options });
      return path === '/api/recommendations/me/taste' ? profile() : undefined;
    },
  });

  const taste = await api.getMyTaste();
  await api.hideTasteAspect('free-ab 12');

  assert.equal(taste.aspects[0].key, 'quiet-space');
  assert.deepEqual(calls[0], { path: '/api/recommendations/me/taste', options: undefined });
  assert.equal(calls[1].path, '/api/recommendations/me/taste/aspects/free-ab%2012');
  assert.equal(calls[1].options.method, 'PUT');
  assert.deepEqual(calls[1].options.body, { hidden: true });
});

test('taste api surfaces an invalid server reply as an error', async () => {
  const api = createTasteApi({ async request() { return { nope: true }; } });
  await assert.rejects(api.getMyTaste(), /Invalid taste profile/);
});
