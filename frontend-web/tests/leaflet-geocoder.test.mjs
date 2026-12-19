import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createGeocodeRateLimiter, resolveClientIp } from '../src/lib/geocode-rate-limit.ts';
import {
  createLeafletGeocoderClient,
  detectCandidateProvince,
  detectVietnamProvince,
  extractAddressParts,
  formatPhotonAddress,
  isPointInVietnam,
  matchGeocodeCandidate,
  parseGeocodeProxyResponse,
  parsePhotonFeatures,
} from '../src/lib/leaflet-geocoder.ts';

test('formatPhotonAddress deduplicates overlapping street/district parts cleanly in NFC and keeps structured street/houseNumber', () => {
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
  assert.equal(formatted.street, 'Nguyễn Văn Cừ');
  assert.equal(formatted.houseNumber, '227');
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
        geometry: { coordinates: [2.3522, 48.8566] },
        properties: {
          osm_type: 'N',
          osm_id: 99999,
          name: 'Paris',
          countrycode: 'FR',
        },
      },
      {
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
  assert.equal(items[0].street, 'Nguyễn Văn Cừ');
  assert.equal(items[0].houseNumber, '227');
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

test('PR #266 review: rejects unrelated Photon fuzzy hit for fake address and returns ambiguous suggestions when house number mismatches', async () => {
  assert.deepEqual(extractAddressParts('99999 Đường Không Có Thật'), {
    houseNumber: '99999',
    streetPhrase: 'khong co that',
    streetTokens: ['khong', 'co', 'that'],
    areaTokens: [],
    requestedProvince: null,
  });
  assert.deepEqual(extractAddressParts('123 Nguyễn Văn Cừ, Quận 5'), {
    houseNumber: '123',
    streetPhrase: 'nguyen van cu',
    streetTokens: ['nguyen', 'van', 'cu'],
    areaTokens: [],
    requestedProvince: null,
  });

  // Case 1: Real Photon response for "99999 Đường Không Có Thật" -> Tan Son Nhat police station must be rejected as zero_results
  const fakeAddressCandidate = {
    placeId: 'osm:W:tsn',
    description: 'Đồn Công an Cảng hàng không quốc tế Tân Sơn Nhất, Đường A75, Tân Sơn Hòa, Thành phố Hồ Chí Minh',
    mainText: 'Đồn Công an Cảng hàng không quốc tế Tân Sơn Nhất',
    secondaryText: 'Đường A75, Tân Sơn Hòa, Thành phố Hồ Chí Minh',
    street: 'Đường A75',
    point: { latitude: 10.8185, longitude: 106.6588 },
  };
  assert.equal(matchGeocodeCandidate('99999 Đường Không Có Thật', fakeAddressCandidate), 'mismatch');

  // Case 2: Real Photon response for "123 Nguyễn Văn Cừ, Quận 5" -> "Hẻm 53 Nguyễn Văn Cừ" matches street only (house number 123 != 53)
  const hem53Candidate = {
    placeId: 'osm:W:hem53',
    description: 'Hẻm 53 Nguyễn Văn Cừ, Chợ Quán, Thành phố Hồ Chí Minh',
    mainText: 'Hẻm 53 Nguyễn Văn Cừ',
    secondaryText: 'Chợ Quán, Thành phố Hồ Chí Minh',
    point: { latitude: 10.7554, longitude: 106.6853 },
  };
  const unrelatedStreetCandidate = {
    placeId: 'osm:W:nvt',
    description: 'Thuế cơ sở 13, 145/5 Hẻm 145 Nguyễn Văn Trỗi, Phú Nhuận, Thành phố Hồ Chí Minh',
    mainText: 'Thuế cơ sở 13',
    secondaryText: '145/5 Hẻm 145 Nguyễn Văn Trỗi, Phú Nhuận, Thành phố Hồ Chí Minh',
    street: 'Hẻm 145 Nguyễn Văn Trỗi',
    houseNumber: '145/5',
    point: { latitude: 10.7942, longitude: 106.6762 },
  };
  assert.equal(matchGeocodeCandidate('123 Nguyễn Văn Cừ, Quận 5', hem53Candidate), 'street_only');
  assert.equal(matchGeocodeCandidate('123 Nguyễn Văn Cừ, Quận 5', unrelatedStreetCandidate), 'mismatch');

  // Exact match examples: matching house number + street, alley number in mainText, or landmark without number
  const exact227 = {
    placeId: 'osm:W:227',
    description: 'ĐH KHTN, 227 Nguyễn Văn Cừ, Chợ Quán, Thành phố Hồ Chí Minh',
    mainText: 'ĐH KHTN',
    secondaryText: '227 Nguyễn Văn Cừ, Chợ Quán, Thành phố Hồ Chí Minh',
    street: 'Nguyễn Văn Cừ',
    houseNumber: '227',
    point: { latitude: 10.76262, longitude: 106.682015 },
  };
  const exactHem88 = {
    placeId: 'osm:W:88',
    description: 'Hẻm 88 Võ Văn Ngân, Thủ Đức, Thành phố Hồ Chí Minh',
    mainText: 'Hẻm 88 Võ Văn Ngân',
    secondaryText: 'Thủ Đức, Thành phố Hồ Chí Minh',
    point: { latitude: 10.85031, longitude: 106.75986 },
  };
  const exactLandmark = {
    placeId: 'osm:W:bt',
    description: 'Chợ Bến Thành, Lê Lợi, Bến Thành, Thành phố Hồ Chí Minh',
    mainText: 'Chợ Bến Thành',
    secondaryText: 'Lê Lợi, Bến Thành, Thành phố Hồ Chí Minh',
    street: 'Lê Lợi',
    point: { latitude: 10.7726, longitude: 106.6992 },
  };
  assert.equal(matchGeocodeCandidate('227 Nguyễn Văn Cừ, Quận 5', exact227), 'exact');
  assert.equal(matchGeocodeCandidate('88 Võ Văn Ngân, Thủ Đức', exactHem88), 'exact');
  assert.equal(matchGeocodeCandidate('Chợ Bến Thành', exactLandmark), 'exact');

  // Verify end-to-end client behavior on both reviewer cases
  const client = createLeafletGeocoderClient({
    fetchImpl: async url => {
      const q = new URL(String(url), 'http://localhost').searchParams.get('q') || '';
      if (q.includes('Không Có Thật')) {
        return { ok: true, status: 200, async json() { return { status: 'OK', items: [fakeAddressCandidate] }; } };
      }
      if (q.includes('123 Nguyễn Văn Cừ')) {
        return {
          ok: true,
          status: 200,
          async json() { return { status: 'OK', items: [hem53Candidate, unrelatedStreetCandidate] }; },
        };
      }
      return { ok: true, status: 200, async json() { return { status: 'OK', items: [exact227] }; } };
    },
  });

  assert.deepEqual(await client.geocodeAddress('99999 Đường Không Có Thật'), {
    ok: false,
    reason: 'zero_results',
  });

  const ambiguous = await client.geocodeAddress('123 Nguyễn Văn Cừ, Quận 5');
  assert.equal(ambiguous.ok, false);
  if (!ambiguous.ok && ambiguous.reason === 'ambiguous') {
    assert.equal(ambiguous.suggestions.length, 1, 'filters out unrelated Nguyễn Văn Trỗi');
    assert.equal(ambiguous.suggestions[0].placeId, 'osm:W:hem53');
    // User can explicitly pick the suggested item afterwards
    const confirmed = await client.selectPrediction('osm:W:hem53');
    assert.equal(confirmed.ok, true);
  } else {
    assert.fail('Expected ambiguous outcome for mismatched house number');
  }
});

test('createLeafletGeocoderClient handles suggestions, cached selectPrediction, reverseGeocode, and unavailable', async () => {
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
              street: 'Lý Tự Trọng',
              houseNumber: '15',
              point: { latitude: 10.7769, longitude: 106.7009 },
            }],
          };
        },
      };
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
            street: 'Nguyễn Văn Cừ',
            houseNumber: '227',
            point: { latitude: 10.76262, longitude: 106.682015 },
          }],
        };
      },
    };
  };

  const client = createLeafletGeocoderClient({ fetchImpl: fakeFetch });

  assert.deepEqual(await client.getSuggestions('12'), []);
  assert.equal(calls.length, 0);

  const suggestions = await client.getSuggestions('227 Nguyễn Văn Cừ');
  assert.equal(suggestions.length, 1);
  const fetchCountAfterSuggest = calls.length;

  const picked = await client.selectPrediction(suggestions[0].placeId);
  assert.deepEqual(picked, {
    ok: true,
    point: { latitude: 10.76262, longitude: 106.682015 },
    formattedAddress: '227 Nguyễn Văn Cừ, Quận 5, TP.HCM',
  });
  assert.equal(calls.length, fetchCountAfterSuggest);

  const found = await client.geocodeAddress('227 Nguyễn Văn Cừ, Quận 5');
  assert.equal(found.ok, true);

  const down = await client.geocodeAddress('offline address');
  assert.deepEqual(down, { ok: false, reason: 'unavailable' });

  const reversed = await client.reverseGeocode({ latitude: 10.7769, longitude: 106.7009 });
  assert.equal(reversed, '15 Lý Tự Trọng, Quận 1, TP.HCM');
});

test('createGeocodeRateLimiter enforces per-IP and global sliding-window limits and resolves client IP safely', () => {
  const limiter = createGeocodeRateLimiter({ windowMs: 10_000, perClientLimit: 2, globalLimit: 3 });

  assert.deepEqual(limiter.consume('1.1.1.1', 1000), { allowed: true });
  assert.deepEqual(limiter.consume('1.1.1.1', 2000), { allowed: true });
  // 3rd hit from same IP blocked by perClientLimit
  const ipBlocked = limiter.consume('1.1.1.1', 3000);
  assert.equal(ipBlocked.allowed, false);
  if (!ipBlocked.allowed) assert.equal(ipBlocked.retryAfterSeconds, 8);

  // Another IP gets the 3rd global slot
  assert.deepEqual(limiter.consume('2.2.2.2', 4000), { allowed: true });
  // 4th global slot blocked even for a fresh IP
  const globalBlocked = limiter.consume('3.3.3.3', 5000);
  assert.equal(globalBlocked.allowed, false);

  // After window expires, requests are allowed again
  assert.deepEqual(limiter.consume('1.1.1.1', 12_000), { allowed: true });

  assert.equal(resolveClientIp(new Headers({ 'x-real-ip': '203.0.113.5' })), '203.0.113.5');
  assert.equal(resolveClientIp(new Headers({ 'x-forwarded-for': '198.51.100.7, 10.0.0.1' })), '198.51.100.7');
  assert.equal(resolveClientIp(new Headers()), 'unknown');
});

test('PR #266 round-2 review: enforces structured city/state province match (Huế vs Đồng Nai, Hà Nội vs Bánh mì Hà Nội in HCMC)', async () => {
  assert.equal(detectVietnamProvince('Huế'), 'hue');
  assert.equal(detectVietnamProvince('Hà Nội'), 'ha-noi');
  assert.equal(detectVietnamProvince('Thành phố Hồ Chí Minh'), 'ho-chi-minh');

  // Case 1: "Lê Lợi, Huế" must NOT auto-pin to "Nguyễn Huệ 1, Xã Gia Kiệm, Lê Lợi, Đồng Nai"
  const dongNaiCandidate = {
    placeId: 'osm:N:dongnai',
    description: 'Nguyễn Huệ 1, Xã Gia Kiệm, Lê Lợi, Thành phố Đồng Nai',
    mainText: 'Nguyễn Huệ 1',
    secondaryText: 'Xã Gia Kiệm, Lê Lợi, Thành phố Đồng Nai',
    city: 'Lê Lợi',
    state: 'Thành phố Đồng Nai',
    point: { latitude: 11.012, longitude: 107.123 },
  };
  assert.equal(detectCandidateProvince(dongNaiCandidate), 'dong-nai');
  assert.equal(matchGeocodeCandidate('Lê Lợi, Huế', dongNaiCandidate), 'street_only');

  // Case 2: "Nguyễn Trãi, Hà Nội" must NOT auto-pin to "Bánh mì Hà Nội, 563A Nguyen Trai Street" in HCMC
  // even though "Hà Nội" appears inside the shop name!
  const banhMiHaNoiInHcmc = {
    placeId: 'osm:N:bmhn',
    description: 'Bánh mì Hà Nội, 563A Đường Nguyễn Trãi, An Đông, Thành phố Hồ Chí Minh',
    mainText: 'Bánh mì Hà Nội',
    secondaryText: '563A Đường Nguyễn Trãi, An Đông, Thành phố Hồ Chí Minh',
    street: 'Đường Nguyễn Trãi',
    houseNumber: '563A',
    district: 'An Đông',
    city: 'Thành phố Hồ Chí Minh',
    point: { latitude: 10.754, longitude: 106.669 },
  };
  assert.equal(detectCandidateProvince(banhMiHaNoiInHcmc), 'ho-chi-minh');
  assert.equal(matchGeocodeCandidate('Nguyễn Trãi, Hà Nội', banhMiHaNoiInHcmc), 'street_only');

  const clientWrongProvince = createLeafletGeocoderClient({
    fetchImpl: async url => {
      const q = new URL(String(url), 'http://localhost').searchParams.get('q') || '';
      if (q.includes('Huế')) {
        return { ok: true, status: 200, async json() { return { status: 'OK', items: [dongNaiCandidate] }; } };
      }
      return { ok: true, status: 200, async json() { return { status: 'OK', items: [banhMiHaNoiInHcmc] }; } };
    },
  });

  const hueOutcome = await clientWrongProvince.geocodeAddress('Lê Lợi, Huế');
  assert.equal(hueOutcome.ok, false);
  assert.equal(hueOutcome.reason, 'ambiguous');

  const hnOutcome = await clientWrongProvince.geocodeAddress('Nguyễn Trãi, Hà Nội');
  assert.equal(hnOutcome.ok, false);
  assert.equal(hnOutcome.reason, 'ambiguous');
});

test('PR #266 round-2 review: supports comma-less address, Đ. prefix, English OSM name suggestions, and HTTP 429 rate_limited', async () => {
  const exact227 = {
    placeId: 'osm:W:227',
    description: 'ĐH KHTN, 227 Nguyễn Văn Cừ, Chợ Quán, Ho Chi Minh City',
    mainText: 'ĐH KHTN',
    secondaryText: '227 Nguyễn Văn Cừ, Chợ Quán, Ho Chi Minh City',
    street: 'Nguyễn Văn Cừ',
    houseNumber: '227',
    district: 'Chợ Quán',
    city: 'Ho Chi Minh City',
    point: { latitude: 10.76262, longitude: 106.682015 },
  };
  assert.equal(matchGeocodeCandidate('227 Nguyễn Văn Cừ Quận 5', exact227), 'exact');
  assert.equal(matchGeocodeCandidate('227 Đ. Nguyễn Văn Cừ, Quận 5', exact227), 'exact');

  // "1 Công xã Paris, Quận 1" when Photon returns English "Paris Commune Square" -> partial_token (ambiguous suggestions, NOT zero_results)
  const englishParisSquare = {
    placeId: 'osm:W:paris',
    description: 'Saigon Notre-Dame Basilica, 1 Paris Commune Square, District 1, Ho Chi Minh City',
    mainText: 'Saigon Notre-Dame Basilica',
    secondaryText: '1 Paris Commune Square, District 1, Ho Chi Minh City',
    street: 'Paris Commune Square',
    houseNumber: '1',
    district: 'District 1',
    city: 'Ho Chi Minh City',
    point: { latitude: 10.7798, longitude: 106.699 },
  };
  assert.equal(matchGeocodeCandidate('1 Công xã Paris, Quận 1', englishParisSquare), 'partial_token');

  // HTTP 429 from /geocode must map to rate_limited (NOT unavailable)
  const limitedClient = createLeafletGeocoderClient({
    fetchImpl: async () => ({
      ok: false,
      status: 429,
      headers: new Headers({ 'Retry-After': '12' }),
      async json() { return { error: 'Too many geocoding requests' }; },
    }),
  });
  assert.deepEqual(await limitedClient.geocodeAddress('227 Nguyễn Văn Cừ, Quận 5'), {
    ok: false,
    reason: 'rate_limited',
    retryAfterSeconds: 12,
  });
});
