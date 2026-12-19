import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  createLeafletGeocoderClient,
  formatPhotonAddress,
  isPointInVietnam,
  parseGeocodeProxyResponse,
  parsePhotonFeatures,
} from '../src/lib/leaflet-geocoder.ts';

test('formatPhotonAddress deduplicates overlapping street/district parts cleanly in NFC', () => {
  const formatted = formatPhotonAddress({
    name: 'Trường ĐH Khoa học Tự nhiên',
    housenumber: '227',
    street: 'Nguyễn Văn Cừ',
    district: 'Quận 5',
    city: 'Thành phố Hồ Chí Minh',
    countrycode: 'VN',
  });
  assert.equal(formatted.mainText, 'Trường ĐH Khoa học Tự nhiên');
  assert.equal(formatted.description, 'Trường ĐH Khoa học Tự nhiên, 227 Nguyễn Văn Cừ, Quận 5, Thành phố Hồ Chí Minh');
  assert.equal(formatted.secondaryText, '227 Nguyễn Văn Cừ, Quận 5, Thành phố Hồ Chí Minh');
});

test('parsePhotonFeatures filters strictly to Vietnam bounding box and VN countrycode', () => {
  const items = parsePhotonFeatures({
    features: [
      {
        geometry: { coordinates: [106.6820152, 10.7626203] },
        properties: {
          osm_type: 'W',
          osm_id: 12345,
          name: 'ĐH KHTN',
          housenumber: '227',
          street: 'Nguyễn Văn Cừ',
          district: 'Quận 5',
          city: 'TP.HCM',
          countrycode: 'VN',
        },
      },
      {
        // Outside Vietnam (Paris) must be rejected
        geometry: { coordinates: [2.3522, 48.8566] },
        properties: {
          osm_type: 'N',
          osm_id: 99999,
          name: 'Paris',
          countrycode: 'FR',
        },
      },
      {
        // Inside bbox but foreign countrycode must be rejected
        geometry: { coordinates: [104.92, 11.55] },
        properties: {
          osm_type: 'N',
          osm_id: 88888,
          name: 'Phnom Penh',
          countrycode: 'KH',
        },
      },
    ],
  });
  assert.equal(items.length, 1);
  assert.equal(items[0].point.latitude, 10.7626203);
  assert.equal(items[0].point.longitude, 106.6820152);
  assert.match(items[0].placeId, /^osm:W:12345:/);
  assert.equal(isPointInVietnam({ latitude: 10.7769, longitude: 106.7009 }), true);
  assert.equal(isPointInVietnam({ latitude: 48.8566, longitude: 2.3522 }), false);
});

test('parseGeocodeProxyResponse validates payload shape strictly', () => {
  assert.equal(parseGeocodeProxyResponse(null), null);
  assert.equal(parseGeocodeProxyResponse({ status: 'ERROR', items: [] }), null);
  assert.deepEqual(parseGeocodeProxyResponse({ status: 'ZERO_RESULTS', items: [] }), {
    status: 'ZERO_RESULTS',
    items: [],
  });
});

test('createLeafletGeocoderClient handles suggestions, cached selectPrediction, zero_results, reverseGeocode, and unavailable', async () => {
  const calls = [];
  const fakeFetch = async url => {
    calls.push(String(url));
    const parsed = new URL(String(url), 'http://localhost');
    const mode = parsed.searchParams.get('mode');
    const q = parsed.searchParams.get('q') || '';
    if (q.includes('offline')) {
      return { ok: false, status: 503, async json() { return { error: 'down' }; } };
    }
    if (mode === 'reverse') {
      return {
        ok: true,
        status: 200,
        async json() {
          return {
            status: 'OK',
            items: [{
              placeId: 'osm:W:1:10.776900,106.700900',
              description: '15 Lý Tự Trọng, Quận 1, TP.HCM',
              mainText: '15 Lý Tự Trọng',
              secondaryText: 'Quận 1, TP.HCM',
              point: { latitude: 10.7769, longitude: 106.7009 },
            }],
          };
        },
      };
    }
    if (q.includes('Không Có Thật')) {
      return { ok: true, status: 200, async json() { return { status: 'ZERO_RESULTS', items: [] }; } };
    }
    return {
      ok: true,
      status: 200,
      async json() {
        return {
          status: 'OK',
          items: [{
            placeId: 'osm:W:227:10.762620,106.682015',
            description: '227 Nguyễn Văn Cừ, Quận 5, TP.HCM',
            mainText: '227 Nguyễn Văn Cừ',
            secondaryText: 'Quận 5, TP.HCM',
            point: { latitude: 10.76262, longitude: 106.682015 },
          }],
        };
      },
    };
  };

  const client = createLeafletGeocoderClient({ fetchImpl: fakeFetch });

  // Short queries skip network
  assert.deepEqual(await client.getSuggestions('12'), []);
  assert.equal(calls.length, 0);

  // Suggestions populate cache -> selectPrediction resolves with zero extra fetch
  const suggestions = await client.getSuggestions('227 Nguyễn Văn Cừ');
  assert.equal(suggestions.length, 1);
  assert.equal(suggestions[0].mainText, '227 Nguyễn Văn Cừ');
  const fetchCountAfterSuggest = calls.length;

  const picked = await client.selectPrediction(suggestions[0].placeId);
  assert.deepEqual(picked, {
    ok: true,
    point: { latitude: 10.76262, longitude: 106.682015 },
    formattedAddress: '227 Nguyễn Văn Cừ, Quận 5, TP.HCM',
  });
  assert.equal(calls.length, fetchCountAfterSuggest, 'selectPrediction uses cached suggestion without extra HTTP call');

  // Direct geocode for real address -> ok
  const found = await client.geocodeAddress('227 Nguyễn Văn Cừ, Quận 5');
  assert.equal(found.ok, true);
  if (found.ok) {
    assert.deepEqual(found.point, { latitude: 10.76262, longitude: 106.682015 });
  }

  // Direct geocode for gibberish -> zero_results (blocks proposal submit)
  const missing = await client.geocodeAddress('99999 Đường Không Có Thật');
  assert.deepEqual(missing, { ok: false, reason: 'zero_results' });

  // Upstream 503 -> unavailable
  const down = await client.geocodeAddress('offline address');
  assert.deepEqual(down, { ok: false, reason: 'unavailable' });

  // Reverse geocode
  const reversed = await client.reverseGeocode({ latitude: 10.7769, longitude: 106.7009 });
  assert.equal(reversed, '15 Lý Tự Trọng, Quận 1, TP.HCM');
});
