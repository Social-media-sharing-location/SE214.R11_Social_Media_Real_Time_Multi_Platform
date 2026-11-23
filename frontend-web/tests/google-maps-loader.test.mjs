import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  MAPS_AUTH_MESSAGE,
  MAPS_MISSING_KEY_MESSAGE,
  isGoogleMapsAuthFailed,
  loadGoogleMaps,
  watchGoogleMapsAuth,
} from '../src/lib/google-maps-loader.ts';

test('shared loader fans out gm_authFailure across multiple consumers and restores previous handler', () => {
  const events = [];
  const prevHandler = () => events.push('prev');
  const host = {
    gm_authFailure: prevHandler,
    document: { querySelectorAll: () => [], createElement: () => ({}), head: { appendChild() {} } },
    setTimeout: () => 1,
    clearTimeout() {},
  };
  const unsub1 = watchGoogleMapsAuth(host, () => events.push('c1'));
  const unsub2 = watchGoogleMapsAuth(host, () => events.push('c2'));
  assert.equal(isGoogleMapsAuthFailed(host), false);
  host.gm_authFailure();
  assert.equal(isGoogleMapsAuthFailed(host), true);
  assert.deepEqual(events, ['c1', 'c2', 'prev']);
  unsub1();
  assert.notEqual(host.gm_authFailure, prevHandler);
  unsub2();
  assert.equal(host.gm_authFailure, prevHandler);
});

test('loadGoogleMaps rejects empty apiKey with missing key message when SDK absent and rejects after sticky auth failure', async () => {
  const host = {
    document: { querySelectorAll: () => [], createElement: () => ({}), head: { appendChild() {} } },
    setTimeout: () => 1,
    clearTimeout() {},
  };
  await assert.rejects(() => loadGoogleMaps(host, '   '), err => err.message === MAPS_MISSING_KEY_MESSAGE);
  const unsub = watchGoogleMapsAuth(host, () => {});
  host.gm_authFailure();
  await assert.rejects(() => loadGoogleMaps(host, 'valid-key'), err => err.message === MAPS_AUTH_MESSAGE);
  unsub();
});
