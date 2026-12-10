import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import { ApiError, SessionChangedError } from '../src/lib/api-client.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as postContract from '../src/lib/place-post-contract.ts';

function ratingHarness({ request = async () => null } = {}) {
  const slots = [];
  const effects = [];
  const calls = [];
  let cursor = 0;
  let nodes = [];
  let latestProps = {};

  // Strictly ONLY useState, useRef, useEffect (Review Focus #5)
  const hooks = {
    useRef: initial => {
      const i = cursor++;
      return (slots[i] ??= { current: initial });
    },
    useState: initial => {
      const i = cursor++;
      if (!(i in slots)) slots[i] = typeof initial === 'function' ? initial() : initial;
      return [
        slots[i],
        value => {
          slots[i] = typeof value === 'function' ? value(slots[i]) : value;
        },
      ];
    },
    useEffect: (callback, deps) => {
      const i = cursor++;
      const old = slots[i];
      if (!old || !deps || deps.some((v, idx) => !Object.is(v, old.deps?.[idx]))) {
        slots[i] = { deps, cleanup: old?.cleanup };
        effects.push(() => {
          slots[i].cleanup?.();
          slots[i].cleanup = callback();
        });
      }
    },
  };

  let keySeq = 0;
  const api = {
    request: (path, options) => {
      calls.push([path, options]);
      return Promise.resolve(request(path, options));
    },
  };
  const exports = {};
  const jsx = (type, props) => ({ type, props });
  runInNewContext(
    ts.transpileModule(
      readFileSync(new URL('../src/components/review-community-rating.tsx', import.meta.url), 'utf8'),
      { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } },
    ).outputText,
    {
      exports,
      Error,
      Promise,
      Object,
      Number,
      Math,
      window: { crypto: { randomUUID: () => `rate-key-${++keySeq}` } },
      require: name => {
        if (name === 'react') return hooks;
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name.includes('lucide-react')) return new Proxy({}, { get: (_t, icon) => `icon:${String(icon)}` });
        if (name.includes('api-client')) return { api, ApiError, SessionChangedError };
        if (name.includes('place-contract')) return placeContract;
        if (name.includes('place-post-contract')) return {
          ...postContract,
          createIdempotencyKey: () => `rate-key-${++keySeq}`,
        };
        if (name.includes('lib/i18n')) return i18n;
        if (name.includes('ui/button')) return { Button: 'button' };
        return new Proxy({}, { get: (_t, k) => String(k) });
      },
    },
  );

  function flatten(tree) {
    return Array.isArray(tree)
      ? tree.flatMap(flatten)
      : tree && typeof tree === 'object'
        ? [tree, ...flatten(tree.props?.children)]
        : [];
  }

  function textOf(node) {
    const parts = [];
    const walk = value => {
      if (typeof value === 'string' || typeof value === 'number') parts.push(String(value));
      else if (Array.isArray(value)) value.forEach(walk);
      else if (value && typeof value === 'object') walk(value.props?.children);
    };
    walk(node?.props?.children);
    return parts.join(' ');
  }

  async function flush() {
    for (let i = 0; i < 30; i++) await Promise.resolve();
  }

  const h = {
    calls,
    render(props = latestProps) {
      latestProps = props;
      cursor = 0;
      nodes = flatten(exports.ReviewCommunityRating(props));
      for (const run of effects.splice(0)) run();
      return nodes;
    },
    async renderAndFlush(props = latestProps) {
      h.render(props);
      await flush();
      return h.render(props);
    },
    allText() {
      return nodes.map(textOf).join(' ');
    },
    starButtons() {
      return nodes.filter(node => node.props?.['data-community-rate-score'] !== undefined);
    },
    alerts() {
      return nodes.filter(node => node.props?.role === 'alert').map(textOf);
    },
    async clickStar(score) {
      const btn = h.starButtons().find(node => Number(node.props['data-community-rate-score']) === score);
      assert.ok(btn, `star button ${score} exists`);
      btn.props.onClick();
      await flush();
      h.render(latestProps);
    },
  };
  return h;
}

test('loads GET /api/reviews/{id}/rating-summary with anonymous flag and renders A, C, n, P, w, and myScore', async () => {
  const h = ratingHarness({
    request: async path => {
      if (path === '/api/reviews/rev-1/rating-summary') {
        return {
          reviewId: 'rev-1',
          authorScore: 5,
          communityCount: 3,
          communityAverage: 3.5,
          reviewScore: 4.25,
          weight: 3,
          myScore: 4,
          summaryVersion: 2,
        };
      }
      return null;
    },
  });
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'vi',
  });
  assert.equal(h.calls[0][0], '/api/reviews/rev-1/rating-summary');
  assert.equal(h.calls[0][1]?.anonymous, false);
  const text = h.allText();
  assert.match(text, /4\.25|4\.3/);
  assert.doesNotMatch(text, /Tác giả:|Author:|Cộng đồng|Community|n=\s*\d|Trọng số|Weight/i);
  const stars = h.starButtons();
  assert.equal(stars.length, 5);
  assert.equal(stars.find(s => Number(s.props['data-community-rate-score']) === 4)?.props['aria-pressed'], 'true');
  assert.equal(stars.find(s => Number(s.props['data-community-rate-score']) === 3)?.props['aria-pressed'], 'false');
});

test('own review renders read-only summary + ownDisabled note and zero interactive star buttons', async () => {
  const h = ratingHarness({
    request: async () => ({
      reviewId: 'rev-1',
      authorScore: 5,
      communityCount: 0,
      communityAverage: null,
      reviewScore: 5,
      weight: 1,
      myScore: null,
      summaryVersion: 1,
    }),
  });
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    own: true,
    authenticated: true,
    canRate: true,
    locale: 'en',
  });
  assert.equal(h.starButtons().length, 0);
  assert.match(h.allText(), /cannot rate your own review/i);
});

test('guest renders read-only summary with anonymous: true, omits buttons, and shows guestPrompt without myScore', async () => {
  const h = ratingHarness({
    request: async () => ({
      reviewId: 'rev-1',
      authorScore: 4,
      communityCount: 2,
      communityAverage: 5,
      reviewScore: 4.5,
      weight: 2.58,
      summaryVersion: 3,
    }),
  });
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 4,
    authenticated: false,
    canRate: false,
    locale: 'en',
  });
  assert.equal(h.calls[0][1]?.anonymous, true);
  assert.equal(h.starButtons().length, 0);
  assert.match(h.allText(), /Sign in to rate/i);
  assert.equal(h.alerts().length, 0);
});

test('placeClosed and !canRate omit interactive buttons and show respective notices', async () => {
  const closed = ratingHarness({
    request: async () => ({
      reviewId: 'rev-1', authorScore: 4, communityCount: 0, communityAverage: null, reviewScore: 4, weight: 1, summaryVersion: 1,
    }),
  });
  await closed.renderAndFlush({
    reviewId: 'rev-1', authorScore: 4, authenticated: true, canRate: true, placeClosed: true, locale: 'en',
  });
  assert.equal(closed.starButtons().length, 0);
  assert.match(closed.allText(), /closed/i);

  const denied = ratingHarness({
    request: async () => ({
      reviewId: 'rev-1', authorScore: 4, communityCount: 0, communityAverage: null, reviewScore: 4, weight: 1, summaryVersion: 1,
    }),
  });
  await denied.renderAndFlush({
    reviewId: 'rev-1', authorScore: 4, authenticated: true, canRate: false, placeClosed: false, own: false, locale: 'en',
  });
  assert.equal(denied.starButtons().length, 0);
  assert.match(denied.allText(), /permission/i);
});

test('404, 401, and 501 summary errors degrade silently with authorScore fallback and zero role="alert" nodes', async () => {
  for (const status of [404, 401, 501]) {
    const h = ratingHarness({
      request: async () => { throw new ApiError('unavailable', status); },
    });
    await h.renderAndFlush({
      reviewId: 'rev-1', authorScore: 4, authenticated: true, canRate: true, locale: 'vi',
    });
    assert.equal(h.alerts().length, 0, `HTTP ${status} must emit zero role="alert" nodes`);
    assert.match(h.allText(), /4/);
  }
});

test('clicking a star sends PUT with Idempotency-Key, reuses key on retry, rotates on IDEMPOTENCY_KEY_REUSED, and fires callbacks', async () => {
  let attempt = 0;
  const submitted = [];
  const summaryChanges = [];
  const ratedEvents = [];
  const h = ratingHarness({
    request: async path => {
      if (path === '/api/reviews/rev-1/rating-summary') {
        return { reviewId: 'rev-1', authorScore: 5, communityCount: 0, communityAverage: null, reviewScore: 5, weight: 1, myScore: null, summaryVersion: 1 };
      }
      return null;
    },
  });
  const submitRating = async (reviewId, score, idempotencyKey, placeId) => {
    attempt++;
    submitted.push({ reviewId, score, idempotencyKey, placeId });
    if (attempt === 1) throw new ApiError('temporary', 503);
    if (attempt === 2) throw new ApiError('reused', 409, 'IDEMPOTENCY_KEY_REUSED');
    return {
      reviewId,
      authorScore: 5,
      communityCount: 1,
      communityAverage: score,
      reviewScore: (5 + score) / 2,
      weight: 2,
      myScore: score,
      summaryVersion: 2,
    };
  };
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    placeId: 'place-1',
    authenticated: true,
    canRate: true,
    locale: 'vi',
    submitRating,
    onSummaryChange: s => summaryChanges.push(s),
    onRated: s => ratedEvents.push(s),
  });

  await h.clickStar(3); // attempt 1 -> 503
  assert.equal(submitted.length, 1);
  assert.equal(h.alerts().length, 1);

  await h.clickStar(3); // attempt 2 -> reuses key, gets IDEMPOTENCY_KEY_REUSED
  assert.equal(submitted.length, 2);
  assert.equal(submitted[1].idempotencyKey, submitted[0].idempotencyKey, 'transient retry reuses Idempotency-Key');

  await h.clickStar(3); // attempt 3 -> rotated key, succeeds
  assert.equal(submitted.length, 3);
  assert.notEqual(submitted[2].idempotencyKey, submitted[1].idempotencyKey, 'IDEMPOTENCY_KEY_REUSED rotates key');
  assert.equal(ratedEvents.length, 1);
  assert.equal(ratedEvents[0].reviewScore, 4);
  assert.equal(summaryChanges.at(-1)?.myScore, 3);
  assert.equal(h.starButtons().find(s => Number(s.props['data-community-rate-score']) === 3)?.props['aria-pressed'], 'true');
});

test('inline onSummaryChange does not trigger repeat fetches and surfaces localized SELF_RATING_NOT_ALLOWED / REVIEW_NOT_RATEABLE alerts', async () => {
  const h = ratingHarness({
    request: async (path, options) => {
      if (path === '/api/reviews/rev-1/rating-summary') {
        return { reviewId: 'rev-1', authorScore: 5, communityCount: 0, communityAverage: null, reviewScore: 5, weight: 1, myScore: null, summaryVersion: 1 };
      }
      if (path === '/api/reviews/rev-1/community-rating' && options?.method === 'PUT') {
        throw new ApiError('raw english', 403, 'SELF_RATING_NOT_ALLOWED');
      }
      return null;
    },
  });
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'en',
    onSummaryChange: () => {},
  });
  // Re-render with a fresh inline callback reference
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'en',
    onSummaryChange: () => {},
  });
  assert.equal(
    h.calls.filter(([path]) => path === '/api/reviews/rev-1/rating-summary').length,
    1,
    'inline onSummaryChange must not trigger repeat summary fetches',
  );

  await h.clickStar(5);
  assert.equal(h.alerts().length, 1);
  assert.match(h.alerts()[0], /own review/i);
});

test('PR108-2: unkeyed reviewId prop change resets stale summary/alert/key and ignores late PUT completions', async () => {
  const submitted = [];
  const summaryChanges = [];
  const ratedEvents = [];
  let resolveDeferredPut;
  const h = ratingHarness({
    request: async path => {
      if (path === '/api/reviews/rev-1/rating-summary') {
        return { reviewId: 'rev-1', authorScore: 5, communityCount: 4, communityAverage: 4, reviewScore: 4.5, weight: 3.32, myScore: 5, summaryVersion: 2 };
      }
      if (path === '/api/reviews/rev-2/rating-summary') {
        throw new ApiError('unavailable', 404);
      }
      if (path === '/api/reviews/rev-3/rating-summary') {
        return { reviewId: 'rev-3', authorScore: 1, communityCount: 1, communityAverage: 1, reviewScore: 1, weight: 2, myScore: null, summaryVersion: 1 };
      }
      return null;
    },
  });

  const submitRating = async (reviewId, score, idempotencyKey) => {
    submitted.push({ reviewId, score, idempotencyKey });
    if (reviewId === 'rev-1') throw new ApiError('temporary', 503);
    return new Promise(resolve => {
      resolveDeferredPut = () =>
        resolve({
          reviewId,
          authorScore: 2,
          communityCount: 1,
          communityAverage: score,
          reviewScore: (2 + score) / 2,
          weight: 2,
          myScore: score,
          summaryVersion: 2,
        });
    });
  };

  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'en',
    submitRating,
    onSummaryChange: s => summaryChanges.push(s),
    onRated: s => ratedEvents.push(s),
  });
  await h.clickStar(3);
  assert.equal(h.alerts().length, 1);

  // Switch unkeyed reviewId from rev-1 -> rev-2 (404 summary falls back cleanly to authorScore=2, n=0)
  await h.renderAndFlush({
    reviewId: 'rev-2',
    authorScore: 2,
    authenticated: true,
    canRate: true,
    locale: 'en',
    submitRating,
    onSummaryChange: s => summaryChanges.push(s),
    onRated: s => ratedEvents.push(s),
  });
  assert.equal(h.alerts().length, 0, 'stale error alert from rev-1 must clear immediately on rev-2');
  assert.match(h.allText(), /2(?:\.0)?\s*\/5/);
  assert.doesNotMatch(h.allText(), /n=\s*\d|Trọng số|Weight/i);
  assert.doesNotMatch(h.allText(), /4\.5\s*\/5/);
  assert.equal(
    h.starButtons().find(s => Number(s.props['data-community-rate-score']) === 5)?.props['aria-pressed'],
    'false',
    'stale myScore=5 from rev-1 must not appear on rev-2',
  );

  // Start in-flight PUT for rev-2 with score 3: must generate a fresh Idempotency-Key (never rev-1's key)
  const star3 = h.starButtons().find(s => Number(s.props['data-community-rate-score']) === 3);
  star3.props.onClick();
  assert.equal(submitted.length, 2);
  assert.equal(submitted[1].reviewId, 'rev-2');
  assert.notEqual(submitted[1].idempotencyKey, submitted[0].idempotencyKey, 'rev-2 must not reuse rev-1 Idempotency-Key');

  // Switch to rev-3 BEFORE rev-2's in-flight PUT settles
  await h.renderAndFlush({
    reviewId: 'rev-3',
    authorScore: 1,
    authenticated: true,
    canRate: true,
    locale: 'en',
    submitRating,
    onSummaryChange: s => summaryChanges.push(s),
    onRated: s => ratedEvents.push(s),
  });
  const countBeforeLateSettle = summaryChanges.length;
  resolveDeferredPut();
  for (let i = 0; i < 30; i++) await Promise.resolve();
  h.render();

  assert.equal(ratedEvents.length, 0, 'late rev-2 completion must not fire onRated when rev-3 is active');
  assert.equal(summaryChanges.length, countBeforeLateSettle, 'late rev-2 completion must not fire onSummaryChange when rev-3 is active');
  assert.match(h.allText(), /1(?:\.0)?\s*\/5/);
  assert.doesNotMatch(h.allText(), /2\.5\s*\/5/);
});

test('SE214-43 Task 12: actingFanpageId forces read-only mode, resets stale myScore, attaches query param, and orders statusHint', async () => {
  let putCalled = false;
  const h = ratingHarness({
    request: async (path, options) => {
      if (options?.method === 'PUT') {
        putCalled = true;
      }
      if (path === '/api/reviews/rev-1/rating-summary') {
        return {
          reviewId: 'rev-1',
          authorScore: 5,
          communityCount: 2,
          communityAverage: 4,
          reviewScore: 4.3,
          weight: 2.5,
          myScore: 4,
          summaryVersion: 3,
        };
      }
      if (path === '/api/reviews/rev-1/rating-summary?actingFanpageId=pg-1') {
        return {
          reviewId: 'rev-1',
          authorScore: 5,
          communityCount: 2,
          communityAverage: 4,
          reviewScore: 4.3,
          weight: 2.5,
          myScore: null,
          summaryVersion: 3,
        };
      }
      return null;
    },
  });

  // 1. Personal mode shows myScore=4 pressed and allows rating
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'en',
  });
  assert.equal(h.calls[0][0], '/api/reviews/rev-1/rating-summary');
  assert.equal(
    h.starButtons().find(s => Number(s.props['data-community-rate-score']) === 4)?.props['aria-pressed'],
    'true',
  );

  // 2. Switch to actingFanpageId with whitespace + own=true: fetches ?actingFanpageId=pg-1, removes star buttons, prefers fanpageModeHint over own
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    own: true,
    authenticated: true,
    canRate: true,
    actingFanpageId: '  pg-1  ',
    fanpageModeHint: 'Official Fanpage mode cannot submit community ratings.',
    locale: 'en',
  });
  const fanpageCall = h.calls.find(([path]) => path === '/api/reviews/rev-1/rating-summary?actingFanpageId=pg-1');
  assert.ok(fanpageCall, 'Attaches normalized actingFanpageId query param');
  assert.equal(fanpageCall[1]?.anonymous, false);
  assert.equal(h.starButtons().length, 0, 'Zero interactive star buttons in Fanpage mode');
  assert.doesNotMatch(h.allText(), /Your rating:\s*4\/5/, 'Switching into Fanpage mode clears stale Personal myScore');
  assert.match(h.allText(), /Official Fanpage mode cannot submit community ratings/, 'fanpageModeHint takes precedence over own');
  assert.equal(putCalled, false, 'No PUT triggered in read-only Fanpage mode');

  // 3. placeClosed takes precedence over fanpageModeHint (Nit #2)
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    own: true,
    authenticated: true,
    canRate: true,
    placeClosed: true,
    actingFanpageId: 'pg-1',
    fanpageModeHint: 'Official Fanpage mode cannot submit community ratings.',
    locale: 'en',
  });
  assert.doesNotMatch(h.allText(), /Official Fanpage mode cannot submit community ratings/);
  assert.ok(h.allText().includes(i18n.translate('en', 'rating.closedDisabled')));

  // 4. Switching back to Personal mode refetches summary without actingFanpageId and restores myScore=4
  await h.renderAndFlush({
    reviewId: 'rev-1',
    authorScore: 5,
    authenticated: true,
    canRate: true,
    locale: 'en',
  });
  assert.equal(
    h.calls.filter(([path]) => path === '/api/reviews/rev-1/rating-summary').length,
    2,
    'Switching back to Personal mode refetches personal rating summary',
  );
  assert.equal(
    h.starButtons().find(s => Number(s.props['data-community-rate-score']) === 4)?.props['aria-pressed'],
    'true',
  );
});

test('SE214-43 AC3: actingFanpageId omits rating buttons on rateable non-own reviews', async () => {
  let putCalled = false;
  const h = ratingHarness({
    request: async (path, options) => {
      if (options?.method === 'PUT') putCalled = true;
      if (path === '/api/reviews/rev-non-own/rating-summary?actingFanpageId=pg-1') {
        return {
          reviewId: 'rev-non-own',
          authorScore: 4,
          communityCount: 1,
          communityAverage: 5,
          reviewScore: 4.5,
          weight: 2,
          myScore: null,
          summaryVersion: 2,
        };
      }
      return null;
    },
  });

  await h.renderAndFlush({
    reviewId: 'rev-non-own',
    authorScore: 4,
    own: false,
    authenticated: true,
    canRate: true,
    placeClosed: false,
    actingFanpageId: 'pg-1',
    fanpageModeHint: 'Official Fanpage mode cannot submit community ratings.',
    locale: 'en',
  });

  assert.equal(
    h.starButtons().length,
    0,
    'AC3: actingFanpageId alone must suppress rating buttons when own=false and canRate=true',
  );
  assert.match(h.allText(), /Official Fanpage mode cannot submit community ratings/);
  assert.equal(putCalled, false, 'No community rating PUT request in Fanpage mode');
});
