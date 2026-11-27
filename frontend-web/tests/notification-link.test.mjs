import assert from 'node:assert/strict';
import { test } from 'node:test';
import { notificationHref } from '../src/lib/notification-link.ts';

test('restricted notifications never link to the withheld content', () => {
  assert.equal(notificationHref({ type: 'TAG', targetType: null, targetId: null, restricted: true }), '/notifications');
  // Even if a stale client still had the ids, the restricted flag wins.
  assert.equal(notificationHref({ type: 'TAG', targetType: 'POST', targetId: 'p1', actorId: 'alice', restricted: true }), '/notifications');
});

function withProposalsPreview(flag, run) {
  const previous = process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW;
  if (flag === undefined) delete process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW;
  else process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW = flag;
  try {
    return run();
  } finally {
    if (previous === undefined) delete process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW;
    else process.env.NEXT_PUBLIC_PROPOSALS_FIXTURE_PREVIEW = previous;
  }
}

test('post, place, proposal, profile, request and message links', () => {
  assert.equal(notificationHref({ type: 'COMMENT', targetType: 'POST', targetId: 'p 1' }), '/post/p%201');
  assert.equal(notificationHref({ type: 'PENDING_POST', targetType: 'POST', targetId: 'p2' }), '/post/p2');
  assert.equal(notificationHref({ type: 'PLACE_PROPOSAL', targetType: 'PLACE', targetId: 'place-1' }), '/places/place-1');
  for (const flag of [undefined, '', '0', 'true']) {
    withProposalsPreview(flag, () => {
      assert.equal(notificationHref({ type: 'PLACE_PROPOSAL', targetType: 'PROPOSAL', targetId: 'proposal-1' }), '/notifications');
    });
  }
  withProposalsPreview('1', () => {
    assert.equal(notificationHref({ type: 'PLACE_PROPOSAL', targetType: 'PROPOSAL', targetId: 'proposal-1' }), '/proposals');
  });
  assert.equal(notificationHref({ type: 'FOLLOW', targetType: 'USER', targetId: 'alice', actorId: 'alice' }), '/profile/alice');
  assert.equal(notificationHref({ type: 'FRIEND_REQUEST', actorId: 'alice' }), '/friends/requests');
  assert.equal(notificationHref({ type: 'MESSAGE', targetType: 'CONVERSATION', targetId: 'c1' }, 'bob'), '/messages/bob');
  assert.equal(notificationHref({ type: 'MESSAGE', targetType: 'CONVERSATION', targetId: 'c1' }), '/messages');
});

test('a POST notification without a target id stays on the list instead of /post/', () => {
  assert.equal(notificationHref({ type: 'TAG', targetType: 'POST', targetId: null }), '/notifications');
  assert.equal(notificationHref({ type: 'FOLLOW', targetType: 'USER' }), '/notifications');
});
