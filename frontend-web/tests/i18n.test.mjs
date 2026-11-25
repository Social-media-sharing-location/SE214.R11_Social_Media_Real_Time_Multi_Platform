import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  DEFAULT_LOCALE,
  DICTIONARY,
  LOCALE_STORAGE_KEY,
  loadStoredLocale,
  normalizeLocale,
  resolveLocaleTools,
  saveStoredLocale,
  translate,
} from '../src/lib/i18n.ts';

test('DICTIONARY has 100% identical keys in vi and en with non-empty values', () => {
  const viKeys = Object.keys(DICTIONARY.vi).sort();
  const enKeys = Object.keys(DICTIONARY.en).sort();
  assert.deepEqual(viKeys, enKeys);
  assert.ok(viKeys.length >= 80, 'dictionary covers full app surface');
  for (const key of viKeys) {
    assert.ok(DICTIONARY.vi[key].trim().length > 0, `vi.${key} non-empty`);
    assert.ok(DICTIONARY.en[key].trim().length > 0, `en.${key} non-empty`);
  }
});

test('normalizeLocale and storage helpers tolerate invalid values and throwing storage', () => {
  assert.equal(DEFAULT_LOCALE, 'vi');
  assert.equal(normalizeLocale('en'), 'en');
  assert.equal(normalizeLocale('EN'), 'en');
  assert.equal(normalizeLocale('fr'), 'vi');
  assert.equal(normalizeLocale(null), 'vi');

  const brokenStorage = {
    getItem() { throw new Error('SecurityError'); },
    setItem() { throw new Error('QuotaExceededError'); },
  };
  assert.equal(loadStoredLocale(brokenStorage), 'vi');
  assert.doesNotThrow(() => saveStoredLocale('en', brokenStorage));

  const mem = new Map();
  const okStorage = { getItem: k => mem.get(k) ?? null, setItem: (k, v) => mem.set(k, v) };
  saveStoredLocale('en', okStorage);
  assert.equal(mem.get(LOCALE_STORAGE_KEY), 'en');
  assert.equal(loadStoredLocale(okStorage), 'en');
});

test('translate interpolates {count}/{name} and resolveLocaleTools works when social mock omits locale', () => {
  assert.match(translate('vi', 'comments.count', { count: 6 }), /6/);
  assert.match(translate('en', 'comments.count', { count: 6 }), /6/);
  const tools = resolveLocaleTools({});
  assert.equal(tools.locale, 'vi');
  assert.equal(tools.t('nav.feed'), DICTIONARY.vi['nav.feed']);
  assert.doesNotThrow(() => tools.setLocale('en'));
});
