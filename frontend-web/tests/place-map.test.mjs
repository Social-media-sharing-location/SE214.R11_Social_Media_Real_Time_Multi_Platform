import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
import ts from 'typescript';
import {
  CARTO_VOYAGER_MAX_ZOOM,
  CARTO_VOYAGER_SUBDOMAINS,
  CARTO_VOYAGER_TILE_URL,
} from '../src/lib/leaflet-map.ts';
import { createPlaceMap } from '../src/lib/place-map.ts';

const test = (name, run) => nodeTest(name, { timeout: 1500 }, run);
const POINT_A = { latitude: 10.7735, longitude: 106.659 };
const POINT_B = { latitude: 10.78, longitude: 106.7 };

function leafletHarness({ failLoad = false, failMap = false } = {}) {
  const maps = [];
  const tileLayers = [];
  const markers = [];
  const divIcons = [];
  let loadCalls = 0;

  const L = {
    map(element, options) {
      if (failMap) throw new Error('map init failed');
      const instance = {
        element,
        options,
        center: options.center,
        zoom: options.zoom,
        removed: false,
        viewCalls: 0,
        setView(center, zoom) {
          this.viewCalls += 1;
          this.center = center;
          if (zoom !== undefined) this.zoom = zoom;
          return this;
        },
        flyTo(center, zoom) {
          this.viewCalls += 1;
          this.center = center;
          if (zoom !== undefined) this.zoom = zoom;
          return this;
        },
        getCenter() {
          return { lat: this.center[0], lng: this.center[1] };
        },
        getZoom() {
          return this.zoom;
        },
        invalidateSize() {
          return this;
        },
        on() {
          return this;
        },
        off() {
          return this;
        },
        remove() {
          this.removed = true;
          return this;
        },
      };
      maps.push(instance);
      return instance;
    },
    tileLayer(url, options) {
      const layer = {
        url,
        options,
        addedTo: null,
        addTo(map) {
          this.addedTo = map;
          return this;
        },
      };
      tileLayers.push(layer);
      return layer;
    },
    divIcon(options) {
      divIcons.push(options);
      return options;
    },
    marker(latlng, options) {
      const m = {
        latlng,
        options,
        addedTo: null,
        removed: false,
        tooltip: null,
        popup: null,
        addTo(map) {
          this.addedTo = map;
          return this;
        },
        setLatLng(next) {
          this.latlng = next;
          return this;
        },
        getLatLng() {
          return { lat: this.latlng[0], lng: this.latlng[1] };
        },
        bindTooltip(content) {
          this.tooltip = content;
          return this;
        },
        setTooltipContent(content) {
          this.tooltip = content;
          return this;
        },
        bindPopup(content) {
          this.popup = content;
          return this;
        },
        setPopupContent(content) {
          this.popup = content;
          return this;
        },
        on() {
          return this;
        },
        off() {
          return this;
        },
        remove() {
          this.removed = true;
          return this;
        },
      };
      markers.push(m);
      return m;
    },
  };

  let shouldFailLoad = failLoad;
  const loadLeaflet = async () => {
    loadCalls += 1;
    if (shouldFailLoad) throw new Error('chunk load failed');
    return L;
  };

  return {
    L,
    maps,
    tileLayers,
    markers,
    divIcons,
    get loadCalls() {
      return loadCalls;
    },
    setFailLoad(next) {
      shouldFailLoad = next;
    },
    loadLeaflet,
  };
}

test('AT-42 & AT-46: renders Leaflet CartoDB Voyager map with non-draggable editorial SVG pin, escaped popup/tooltip, and zero API key', async () => {
  const h = leafletHarness();
  const statuses = [];
  const session = createPlaceMap({
    element: { replaceChildren() {} },
    point: POINT_A,
    title: 'Cà phê <Góc Sân> & Bạn',
    locale: 'vi',
    onStatus: s => statuses.push(s),
    loadLeaflet: h.loadLeaflet,
  });

  assert.equal(statuses[0].phase, 'loading');
  await session.ready;

  assert.equal(statuses.at(-1).phase, 'ready');
  assert.doesNotMatch(statuses.at(-1).message, /Google Maps|chưa được cấu hình/i);
  assert.equal(h.tileLayers.length, 1);
  assert.equal(h.tileLayers[0].url, CARTO_VOYAGER_TILE_URL);
  assert.doesNotMatch(h.tileLayers[0].url, /cartocdn\.com/i);
  assert.equal(h.tileLayers[0].options.subdomains, CARTO_VOYAGER_SUBDOMAINS);
  assert.equal(h.tileLayers[0].options.maxZoom, CARTO_VOYAGER_MAX_ZOOM);
  assert.match(h.tileLayers[0].options.attribution, /OpenStreetMap/);
  assert.match(h.tileLayers[0].options.attribution, /Humanitarian OpenStreetMap Team/);

  assert.deepEqual(h.maps[0].center, [POINT_A.latitude, POINT_A.longitude]);
  assert.deepEqual(h.markers[0].latlng, [POINT_A.latitude, POINT_A.longitude]);
  assert.equal(h.markers[0].options.draggable, false);
  assert.match(h.divIcons[0].html, /#8b6d4b/);
  assert.match(h.divIcons[0].html, /#ffffff/);
  assert.doesNotMatch(h.divIcons[0].html, /\.png/i);

  assert.match(h.markers[0].tooltip, /Cà phê &lt;Góc Sân&gt; &amp; Bạn/);
  assert.doesNotMatch(h.markers[0].popup, /<Góc Sân>/);
  assert.match(h.markers[0].popup, /10\.77350, 106\.65900/);

  session.dispose();
  assert.equal(h.markers[0].removed, true);
  assert.equal(h.maps[0].removed, true);
});

test('update() with identical coordinates never re-centers; changing title or coordinates updates smoothly', async () => {
  const h = leafletHarness();
  const session = createPlaceMap({
    element: { replaceChildren() {} },
    point: POINT_A,
    title: 'Cà phê Góc Sân',
    onStatus: () => {},
    loadLeaflet: h.loadLeaflet,
  });
  await session.ready;
  assert.equal(h.maps[0].viewCalls, 0);

  session.update({ latitude: POINT_A.latitude, longitude: POINT_A.longitude }, 'Cà phê Góc Sân');
  assert.equal(h.maps[0].viewCalls, 0);

  session.update({ latitude: POINT_A.latitude, longitude: POINT_A.longitude }, 'Tên Cập Nhật');
  assert.equal(h.maps[0].viewCalls, 0);
  assert.equal(h.markers[0].tooltip, 'Tên Cập Nhật');
  assert.match(h.markers[0].popup, /Tên Cập Nhật/);

  session.update(POINT_B, 'Tên Cập Nhật');
  assert.equal(h.maps[0].viewCalls, 1);
  assert.deepEqual(h.maps[0].center, [POINT_B.latitude, POINT_B.longitude]);
  assert.deepEqual(h.markers[0].latlng, [POINT_B.latitude, POINT_B.longitude]);

  session.dispose();
});

test('dispose() during pending load cancels initialization cleanly without stale status updates', async () => {
  const h = leafletHarness();
  let release;
  const statuses = [];
  const session = createPlaceMap({
    element: { replaceChildren() {} },
    point: POINT_A,
    title: 'Cà phê Góc Sân',
    onStatus: s => statuses.push(s),
    loadLeaflet: () => new Promise(resolve => { release = () => resolve(h.L); }),
  });
  session.dispose();
  const statusCount = statuses.length;
  release();
  await session.ready;
  assert.equal(h.maps.length, 0);
  assert.equal(statuses.length, statusCount);
});

test('PlaceMap component renders no-coordinates message without initializing Leaflet when point is null', () => {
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
          useState: v => {
            const i = cursor++;
            if (!(i in slots)) slots[i] = v;
            return [slots[i], x => { slots[i] = typeof x === 'function' ? x(slots[i]) : x; }];
          },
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

test('PlaceMap component shows loading skeleton, transitions to ready, and recovers cleanly via retry on transient error', async () => {
  const h = leafletHarness({ failLoad: true });
  const slots = [];
  const pendingLayout = [];
  const pendingEffects = [];
  const sessions = [];
  const statusChanges = [];
  let cursor = 0;
  const jsx = (type, props) => ({ type, props });
  const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : [];
  const queueEffect = queue => (cb, deps) => {
    const i = cursor++, prev = slots[i];
    if (!prev || !deps || deps.some((d, idx) => !Object.is(d, prev.deps[idx]))) {
      slots[i] = { deps, cleanup: prev?.cleanup };
      queue.push(() => { slots[i].cleanup?.(); slots[i].cleanup = cb(); });
    }
  };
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
          useState: v => {
            const i = cursor++;
            if (!(i in slots)) slots[i] = v;
            return [slots[i], x => { slots[i] = typeof x === 'function' ? x(slots[i]) : x; }];
          },
          useId: () => 'place-map-status',
          useLayoutEffect: queueEffect(pendingLayout),
          useEffect: queueEffect(pendingEffects),
        }
        : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx }
          : name.includes('ui/button') ? { Button: 'button' }
            : {
              createPlaceMap: opts => {
                const s = createPlaceMap({ ...opts, loadLeaflet: h.loadLeaflet });
                sessions.push(s);
                return s;
              },
            },
    },
  );
  const render = () => {
    cursor = 0;
    const tree = exports.PlaceMap({
      point: POINT_A,
      placeName: 'Cà phê Góc Sân',
      locale: 'vi',
      onStatusChange: next => statusChanges.push(next),
    });
    const nodes = flatten(tree);
    for (const node of nodes) {
      if (node.props?.ref && !node.props.ref.current) {
        node.props.ref.current = { replaceChildren() {}, focus() {} };
      }
    }
    for (const q of [pendingLayout, pendingEffects]) for (const fn of q.splice(0)) fn();
    return nodes;
  };

  let nodes = render();
  assert.ok(nodes.find(n => n.props?.['data-testid'] === 'place-map-skeleton'), 'renders loading skeleton initially');
  await sessions[0].ready;
  nodes = render();
  const alertNode = nodes.find(n => n.props?.role === 'alert');
  assert.ok(alertNode);
  assert.doesNotMatch(alertNode.props.children, /Google Maps|chưa được cấu hình/i);
  const retryBtn = nodes.find(n => n.type === 'button' && n.props?.children === 'Thử tải lại bản đồ');
  assert.ok(retryBtn);

  h.setFailLoad(false);
  retryBtn.props.onClick();
  render();
  await sessions[1].ready;
  nodes = render();
  assert.equal(nodes.find(n => n.props?.role === 'alert'), undefined);
  assert.equal(nodes.find(n => n.props?.['data-testid'] === 'place-map-skeleton'), undefined);
  assert.equal(statusChanges.at(-1)?.phase, 'ready');
  assert.deepEqual(h.markers.at(-1).latlng, [POINT_A.latitude, POINT_A.longitude]);
  for (const slot of slots) slot?.cleanup?.();
});
