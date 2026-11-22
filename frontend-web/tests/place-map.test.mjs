import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
import ts from 'typescript';
import { createPlaceMap } from '../src/lib/place-map.ts';

const test = (name, run) => nodeTest(name, { timeout: 1000 }, run);
const POINT_A = { latitude: 10.7735, longitude: 106.659 };
const POINT_B = { latitude: 10.78, longitude: 106.7 };

function mapHarness({ loaded = true } = {}) {
  const maps = [], markers = [], scripts = [], timers = new Map();
  let timerId = 0, geoCalls = 0;
  const settings = {};
  class FakeMap {
    constructor(element, options) {
      if (settings.mapError) throw new Error('map init failed');
      this.element = element; this.options = options; this.center = options.center;
      maps.push(this);
      if (settings.authInConstructor) host.gm_authFailure();
    }
    setCenter(center) { this.center = center; }
  }
  class FakeMarker {
    constructor(options) {
      if (settings.markerError) throw new Error('marker init failed');
      Object.assign(this, options);
      markers.push(this);
    }
  }
  const sdk = {
    Map: FakeMap,
    marker: { AdvancedMarkerElement: FakeMarker },
    importLibrary: async name => name === 'maps' ? { Map: FakeMap } : { AdvancedMarkerElement: FakeMarker },
  };
  const host = {
    google: loaded ? { maps: sdk } : undefined,
    navigator: { geolocation: { getCurrentPosition() { geoCalls++; }, watchPosition() { geoCalls++; } } },
    setTimeout: (cb, ms) => { const id = ++timerId; timers.set(id, cb); return id; },
    clearTimeout: id => timers.delete(id),
    document: {
      querySelectorAll: () => scripts.filter(s => !s.removed),
      createElement: () => {
        const events = new Map();
        return {
          addEventListener: (n, cb) => events.set(n, cb),
          removeEventListener: n => events.delete(n),
          remove() { this.removed = true; },
          emit: n => events.get(n)?.(),
        };
      },
      head: { appendChild: s => scripts.push(s) },
    },
  };
  return { host, maps, markers, scripts, timers, settings, get geoCalls() { return geoCalls; } };
}

test('AT-42 & AT-46: renders non-draggable marker at exact saved coords, never calls geolocation, never loads places', async () => {
  const h = mapHarness({ loaded: false });
  const statuses = [];
  const session = createPlaceMap({
    element: { replaceChildren() {} }, point: POINT_A, title: 'Cà phê Góc Sân',
    onStatus: s => statuses.push(s), apiKey: 'k', mapId: 'm', host: h.host,
  });
  assert.equal(h.scripts.length, 1);
  assert.match(h.scripts[0].src, /libraries=marker/);
  assert.doesNotMatch(h.scripts[0].src, /places/);
  h.host.google = { maps: { importLibrary: async n => n === 'maps' ? { Map: class { constructor(_, o) { this.options = o; h.maps.push(this); } setCenter(c) { this.center = c; } } } : { AdvancedMarkerElement: class { constructor(o) { Object.assign(this, o); h.markers.push(this); } } } } };
  h.scripts[0].emit('load');
  await session.ready;
  assert.equal(statuses.at(-1).phase, 'ready');
  assert.deepEqual(h.maps[0].options.center, { lat: 10.7735, lng: 106.659 });
  assert.deepEqual(h.markers[0].position, { lat: 10.7735, lng: 106.659 });
  assert.equal(h.markers[0].gmpDraggable, false);
  assert.equal(h.markers[0].title, 'Cà phê Góc Sân');
  assert.equal(h.geoCalls, 0);
  session.update(POINT_B, 'Quán Mới');
  assert.deepEqual(h.markers[0].position, { lat: 10.78, lng: 106.7 });
  assert.equal(h.markers[0].title, 'Quán Mới');
  session.dispose();
  assert.equal(h.markers[0].map, null);
});

test('AT-45: missing key and gm_authFailure emit accessible non-retryable or retryable errors cleanly', async () => {
  const h = mapHarness({ loaded: false });
  const statuses = [];
  const s1 = createPlaceMap({
    element: { replaceChildren() {} }, point: POINT_A, title: 'Place',
    onStatus: s => statuses.push(s), apiKey: '', mapId: 'm', host: h.host,
  });
  await s1.ready;
  assert.equal(statuses.at(-1).phase, 'error');
  assert.equal(h.scripts.length, 0);
  s1.dispose();

  const h2 = mapHarness({ loaded: true });
  const statuses2 = [];
  const s2 = createPlaceMap({
    element: { replaceChildren() {} }, point: POINT_A, title: 'Place',
    onStatus: s => statuses2.push(s), apiKey: 'k', mapId: 'm', host: h2.host,
  });
  await s2.ready;
  h2.host.gm_authFailure();
  assert.equal(statuses2.at(-1).phase, 'error');
  assert.equal(statuses2.at(-1).retryable, false);
  assert.equal(h2.markers[0].map, null);
  s2.dispose();
});

test('PlaceMap component renders no-coordinates message without initializing SDK when point is null', () => {
  const created = [];
  const slots = [];
  let cursor = 0;
  const jsx = (type, props) => ({ type, props });
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL('../src/components/place-map.tsx', import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
    }).outputText,
    {
      exports,
      process: { env: {} },
      require: name => name === 'react'
        ? {
          useRef: v => (slots[cursor++] ??= { current: v }),
          useState: v => { const i = cursor++; if (!(i in slots)) slots[i] = v; return [slots[i], x => { slots[i] = typeof x === 'function' ? x(slots[i]) : x; }]; },
          useId: () => 'place-map-status',
          useEffect: cb => cb(),
          useLayoutEffect: cb => cb(),
        }
        : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx }
          : name.includes('ui/button') ? { Button: 'button' }
            : { createPlaceMap: opts => { created.push(opts); return { ready: Promise.resolve(), update() {}, dispose() {} }; } },
    },
  );
  const tree = exports.PlaceMap({ point: null, placeName: 'No Pin Cafe' });
  assert.equal(created.length, 0);
  assert.match(JSON.stringify(tree), /chưa có tọa độ/i);
});
