import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  AMENITY_SEAM_OPTIONS,
  attributeSeamOptionsForCategory,
  buildPlaceSearchPath,
  DEFAULT_PLACE_FILTER_CAPABILITIES,
  hasActivePlaceFilters,
  PLACE_RATING_THRESHOLDS,
  validatePlaceSearchQuery,
} from '../src/lib/place-filter-contract.ts';

test('buildPlaceSearchPath omits defaults and serializes combined filters with %20 spaces', () => {
  assert.equal(buildPlaceSearchPath({}), '/api/places?page=0&size=12');
  assert.equal(
    buildPlaceSearchPath({ q: '   ', categoryId: 'all', minRating: null, page: 0, size: 12 }),
    '/api/places?page=0&size=12',
  );
  assert.equal(
    buildPlaceSearchPath({ q: '  Cà phê Lê Lợi  ', categoryId: 'cafe', minRating: 4.5, page: 1, size: 12 }),
    '/api/places?q=C%C3%A0%20ph%C3%AA%20L%C3%AA%20L%E1%BB%A3i&categoryId=cafe&minRating=4.5&page=1&size=12',
  );
  assert.deepEqual([...PLACE_RATING_THRESHOLDS], [3, 3.5, 4, 4.5]);
});

test('buildPlaceSearchPath rejects invalid minRating, page, and size bounds', () => {
  for (const bad of [0, 0.99, 5.1, 5.5, Number.NaN, Number.POSITIVE_INFINITY]) {
    assert.throws(() => buildPlaceSearchPath({ minRating: bad }), RangeError);
  }
  assert.throws(() => buildPlaceSearchPath({ page: -1 }), RangeError);
  assert.throws(() => buildPlaceSearchPath({ size: 0 }), RangeError);
  assert.throws(() => buildPlaceSearchPath({ size: 101 }), RangeError);
});

test('Phase 2 capability flags gate attributeIds and amenityIds on the wire', () => {
  assert.deepEqual(DEFAULT_PLACE_FILTER_CAPABILITIES, {
    attributesEnabled: false,
    amenitiesEnabled: false,
  });
  const filter = {
    categoryId: 'cafe',
    attributeIds: ['quiet-space', 'quiet-space', 'drink-quality'],
    amenityIds: ['wifi', 'parking', 'wifi'],
  };
  assert.equal(buildPlaceSearchPath(filter), '/api/places?categoryId=cafe&page=0&size=12');
  assert.equal(
    buildPlaceSearchPath(filter, { attributesEnabled: true, amenitiesEnabled: true }),
    '/api/places?categoryId=cafe&attributeIds=quiet-space&attributeIds=drink-quality&amenityIds=wifi&amenityIds=parking&page=0&size=12',
  );
  assert.ok(AMENITY_SEAM_OPTIONS.some(item => item.id === 'wifi'));
  assert.equal(attributeSeamOptionsForCategory('cafe', 'vi').length, 4);
  assert.equal(attributeSeamOptionsForCategory('all', 'en').length, 12);
});

test('validatePlaceSearchQuery enforces <= 200 Unicode code points and <= 10 unique words', () => {
  assert.equal(validatePlaceSearchQuery('   ', 'vi'), null);
  assert.equal(validatePlaceSearchQuery('1 2 3 4 5 6 7 8 9 10', 'vi'), null);
  assert.equal(validatePlaceSearchQuery('a a b b c c d d e e f g h i j', 'en'), null);
  assert.equal(validatePlaceSearchQuery('😀'.repeat(200), 'vi'), null);

  assert.ok(validatePlaceSearchQuery('1 2 3 4 5 6 7 8 9 10 11', 'vi'));
  assert.ok(validatePlaceSearchQuery('1 2 3 4 5 6 7 8 9 10 11', 'en'));
  assert.ok(validatePlaceSearchQuery('😀'.repeat(201), 'vi'));
  assert.ok(validatePlaceSearchQuery('x'.repeat(201), 'en'));

  assert.equal(hasActivePlaceFilters({}), false);
  assert.equal(hasActivePlaceFilters({ q: '', categoryId: 'all', minRating: null }), false);
  assert.equal(hasActivePlaceFilters({ q: 'cafe' }), true);
  assert.equal(hasActivePlaceFilters({ categoryId: 'cafe' }), true);
  assert.equal(hasActivePlaceFilters({ minRating: 4 }), true);
});
