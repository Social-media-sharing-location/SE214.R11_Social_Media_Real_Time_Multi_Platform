import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
import ts from 'typescript';
import {
  CARTO_VOYAGER_MAX_ZOOM,
  CARTO_VOYAGER_SUBDOMAINS,
  CARTO_VOYAGER_TILE_URL,
  createEditorialPinIcon,
  createEditorialPinMarkup,
  createMultiSpotsMap,
  createVoyagerTileLayer,
  ensureLeafletThemeStyles,
  escapeMapHtml,
  geoPointFromLatLng,
  isValidGeoPoint,
  loadLeafletClient,
  watchTileLayerAvailability,
} from '../src/lib/leaflet-map.ts';

const test = (name, run) => nodeTest(name, { timeout: 1500 }, run);

const SPOTS = [
  { id: 'spot-1', name: 'Cà phê Góc Sân', latitude: 10.7735, longitude: 106.659, category: 'cafe', score: 4.8 },
  { id: 'spot-2', name: 'Bếp Nhà <b>Sài Gòn</b>', latitude: 10.7798, longitude: 106.7012, category: 'restaurant-food', score: 4.5 },
  { id: 'spot-3', name: 'Tiệm Vải Thảo Điền', latitude: 10.8031, longitude: 106.7335, category: 'fashion-store', score: null },
];

function multiSpotHarness({ failLoad = false } = {}) {
  const maps = [];
  const tileLayers = [];
  const markers = [];
  const icons = [];

  const L = {
    map(element, options) {
      const m = {
        element,
        options,
        center: options.center,
        zoom: options.zoom,
        fitBoundsCalls: [],
        flyToCalls: [],
        setViewCalls: [],
        removed: false,
        fitBounds(bounds, opts) {
          this.fitBoundsCalls.push({ bounds, opts });
          return this;
        },
        flyTo(center, zoom) {
          this.flyToCalls.push({ center, zoom });
          this.center = center;
          if (zoom !== undefined) this.zoom = zoom;
          return this;
        },
        setView(center, zoom) {
          this.setViewCalls.push({ center, zoom });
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
      maps.push(m);
      return m;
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
      icons.push(options);
      return options;
    },
    marker(latlng, options) {
      const listeners = new Map();
      const mk = {
        latlng,
        options,
        icon: options.icon,
        zIndexOffset: options.zIndexOffset,
        tooltip: null,
        addedTo: null,
        removed: false,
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
        setIcon(icon) {
          this.icon = icon;
          return this;
        },
        setZIndexOffset(offset) {
          this.zIndexOffset = offset;
          return this;
        },
        bindTooltip(content) {
          this.tooltip = content;
          return this;
        },
        on(type, fn) {
          const set = listeners.get(type) ?? new Set();
          listeners.set(type, set);
          set.add(fn);
          return this;
        },
        off(type, fn) {
          if (!fn) listeners.delete(type);
          else listeners.get(type)?.delete(fn);
          return this;
        },
        emit(type) {
          for (const fn of [...(listeners.get(type) ?? [])]) fn();
        },
        listenerCount() {
          return [...listeners.values()].reduce((acc, s) => acc + s.size, 0);
        },
        remove() {
          this.removed = true;
          return this;
        },
      };
      markers.push(mk);
      return mk;
    },
  };

  return {
    L,
    maps,
    tileLayers,
    markers,
    icons,
    loadLeaflet: async () => {
      if (failLoad) throw new Error('failed to load leaflet');
      return L;
    },
  };
}

test('loadLeafletClient is SSR-safe and rejects cleanly when window is absent', async () => {
  await assert.rejects(() => loadLeafletClient(), /browser environment/i);
});

test('OpenStreetMap HOT tile layer, editorial SVG pins, coordinate guards, and style injection work cleanly', () => {
  const h = multiSpotHarness();
  const layer = createVoyagerTileLayer(h.L);
  assert.equal(layer.url, CARTO_VOYAGER_TILE_URL);
  assert.doesNotMatch(layer.url, /cartocdn\.com/i);
  assert.equal(layer.options.subdomains, CARTO_VOYAGER_SUBDOMAINS);
  assert.equal(layer.options.maxZoom, CARTO_VOYAGER_MAX_ZOOM);
  assert.match(layer.options.attribution, /OpenStreetMap/);
  assert.match(layer.options.attribution, /Humanitarian OpenStreetMap Team/);

  for (const variant of ['primary', 'active', 'muted', 'draggable']) {
    const svg = createEditorialPinMarkup(variant);
    assert.match(svg, /<svg /);
    assert.match(svg, /#ffffff/);
    assert.doesNotMatch(svg, /\.png/i);
    if (variant === 'muted') {
      assert.match(svg, /#1c1917/);
    } else {
      assert.match(svg, /#8b6d4b/);
    }
    const icon = createEditorialPinIcon(h.L, variant);
    assert.match(icon.className, new RegExp(`vs-leaflet-pin--${variant}`));
  }

  assert.equal(escapeMapHtml('<script>"&\'</script>'), '&lt;script&gt;&quot;&amp;&#39;&lt;/script&gt;');
  assert.equal(isValidGeoPoint({ latitude: 10.77, longitude: 106.7 }), true);
  assert.equal(isValidGeoPoint({ latitude: 95, longitude: 106.7 }), false);
  assert.deepEqual(geoPointFromLatLng({ lat: -0, lng: 0 }), { latitude: 0, longitude: 0 });
  assert.equal(geoPointFromLatLng({ lat: Number.NaN, lng: 0 }), null);

  const appended = [];
  const fakeDoc = {
    head: { appendChild: node => appended.push(node) },
    getElementById: id => appended.find(n => n.id === id) ?? null,
    createElement: tag => ({ tag, id: '', textContent: '' }),
  };
  ensureLeafletThemeStyles(fakeDoc);
  ensureLeafletThemeStyles(fakeDoc);
  assert.equal(appended.length, 1, 'theme stylesheet is injected once idempotently');
  assert.match(appended[0].textContent, /prefers-reduced-motion/);
});

test('createMultiSpotsMap renders all spots, highlights active pin, selects on click, and pans smoothly on active change', async () => {
  const h = multiSpotHarness();
  const selected = [];
  const statuses = [];
  const session = createMultiSpotsMap({
    element: { replaceChildren() {} },
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: id => selected.push(id),
    onStatus: st => statuses.push(st),
    loadLeaflet: h.loadLeaflet,
  });

  await session.ready;

  assert.equal(statuses.at(-1).phase, 'ready');
  assert.equal(h.tileLayers[0].url, CARTO_VOYAGER_TILE_URL);
  assert.equal(h.markers.length, 3);
  assert.equal(h.maps[0].fitBoundsCalls.length, 1);

  assert.match(h.markers[0].icon.className, /vs-leaflet-pin--active/);
  assert.equal(h.markers[0].zIndexOffset, 500);
  assert.match(h.markers[1].icon.className, /vs-leaflet-pin--muted/);
  assert.equal(h.markers[1].zIndexOffset, 100);
  assert.match(h.markers[1].tooltip, /Bếp Nhà &lt;b&gt;Sài Gòn&lt;\/b&gt;/);

  // Clicking marker 2 emits its spot id
  h.markers[1].emit('click');
  assert.deepEqual(selected, ['spot-2']);

  // Updating active spot swaps icon highlight & smoothly pans without remounting
  session.setActive('spot-2');
  assert.equal(h.maps.length, 1);
  assert.match(h.markers[0].icon.className, /vs-leaflet-pin--muted/);
  assert.match(h.markers[1].icon.className, /vs-leaflet-pin--active/);
  assert.equal(h.markers[1].zIndexOffset, 500);
  assert.equal(h.maps[0].flyToCalls.length, 1);
  assert.deepEqual(h.maps[0].flyToCalls[0].center, [SPOTS[1].latitude, SPOTS[1].longitude]);

  // Setting identical active id is a no-op
  session.setActive('spot-2');
  assert.equal(h.maps[0].flyToCalls.length, 1);

  session.dispose();
  assert.equal(h.maps[0].removed, true);
  assert.equal(h.markers.every(m => m.removed && m.listenerCount() === 0), true);
});

import * as googleLoader from '../src/lib/google-maps-loader.ts';
import { createGoogleMultiSpotsMap } from '../src/lib/place-map.ts';

test('MiniSpotsMap mounts Google Maps once, updates markers in-place on name/score ticks, and falls back on error', async () => {
  function googleSpotsHarness({ failLoad = false } = {}) {
    const maps = [];
    const markers = [];
    class FakeMap {
      constructor(el, options) {
        this.el = el;
        this.options = options;
        this.center = options.center;
        maps.push(this);
      }
      getCenter() { return { lat: () => this.center.lat, lng: () => this.center.lng }; }
      setCenter(c) { this.center = c; }
      panTo(c) { this.center = c; }
      setZoom() {}
      fitBounds() {}
      addListener() { return { remove() {} }; }
    }
    class FakeMarker {
      constructor(options) {
        this.listeners = new Map();
        Object.assign(this, options);
        markers.push(this);
      }
      addListener(name, cb) {
        const set = this.listeners.get(name) ?? new Set();
        this.listeners.set(name, set);
        set.add(cb);
        return { remove: () => set.delete(cb) };
      }
      emit(name) {
        for (const cb of [...(this.listeners.get(name) ?? [])]) cb();
      }
    }
    const host = {
      google: failLoad ? undefined : {
        maps: {
          LatLngBounds: class { extend() {} },
          importLibrary: async name => name === 'maps' ? { Map: FakeMap } : { AdvancedMarkerElement: FakeMarker },
        },
      },
      document: {
        querySelectorAll: () => [],
        createElement: tag => {
          if (tag === 'script') {
            const listeners = new Map();
            const el = {
              src: '',
              async: false,
              defer: false,
              addEventListener(n, fn) { listeners.set(n, fn); },
              removeEventListener(n) { listeners.delete(n); },
              remove() {},
            };
            queueMicrotask(() => listeners.get('error')?.());
            return el;
          }
          return { style: {}, innerHTML: '', setAttribute() {} };
        },
        head: { appendChild() {} },
      },
      setTimeout: () => 1,
      clearTimeout() {},
    };
    return { host, maps, markers };
  }

  function mountMiniSpots(harness) {
    const slots = [];
    const pendingLayout = [];
    const pendingEffects = [];
    const sessions = [];
    let cursor = 0;
    const jsx = (type, props) => ({ type, props });
    const flatten = tree =>
      Array.isArray(tree)
        ? tree.flatMap(flatten)
        : tree && typeof tree === 'object'
          ? [tree, ...flatten(tree.props?.children)]
          : [];
    const queueEffect = queue => (cb, deps) => {
      const i = cursor++;
      const prev = slots[i];
      if (!prev || !deps || deps.some((d, idx) => !Object.is(d, prev.deps[idx]))) {
        slots[i] = { deps, cleanup: prev?.cleanup };
        queue.push(() => {
          slots[i].cleanup?.();
          slots[i].cleanup = cb();
        });
      }
    };
    const exports = {};
    runInNewContext(
      ts.transpileModule(
        readFileSync(new URL('../src/components/mini-spots-map.tsx', import.meta.url), 'utf8'),
        { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } },
      ).outputText,
      {
        exports,
        process: { env: { NEXT_PUBLIC_GOOGLE_MAPS_API_KEY: 'test-key' } },
        require: name =>
          name === 'react'
            ? {
                useRef: v => (slots[cursor++] ??= { current: v }),
                useState: v => {
                  const i = cursor++;
                  if (!(i in slots)) slots[i] = v;
                  return [
                    slots[i],
                    x => {
                      slots[i] = typeof x === 'function' ? x(slots[i]) : x;
                    },
                  ];
                },
                useLayoutEffect: queueEffect(pendingLayout),
                useEffect: queueEffect(pendingEffects),
              }
            : name === 'react/jsx-runtime'
              ? { jsx, jsxs: jsx }
              : name === 'lucide-react'
                ? { MapPin: 'MapPin' }
                : name.includes('google-maps-loader')
                  ? {
                      ...googleLoader,
                      resolveGoogleMapsApiKey: () => harness.apiKey ?? 'test-key',
                      resolveGoogleMapsMapId: () => 'map-id',
                    }
                  : name.includes('leaflet-map')
                    ? {
                        createMultiSpotsMap: opts => {
                          const s = createMultiSpotsMap({
                            ...opts,
                            loadLeaflet: harness.loadLeaflet,
                          });
                          sessions.push(s);
                          return s;
                        },
                      }
                    : {
                        createGoogleMultiSpotsMap: opts => {
                          const s = createGoogleMultiSpotsMap({
                            ...opts,
                            host: harness.host,
                          });
                          sessions.push(s);
                          return s;
                        },
                      },
      },
    );

    return {
      sessions,
      render(props) {
        cursor = 0;
        const tree = exports.MiniSpotsMap(props);
        const nodes = flatten(tree);
        for (const node of nodes) {
          if (node.props?.ref && !node.props.ref.current) {
            node.props.ref.current = { replaceChildren() {} };
          }
        }
        for (const q of [pendingLayout, pendingEffects]) {
          for (const fn of q.splice(0)) fn();
        }
        return nodes;
      },
      close() {
        for (const slot of slots) slot?.cleanup?.();
      },
    };
  }

  // Happy path with Google Maps + in-place update on name/score ticks
  const h = googleSpotsHarness();
  const c = mountMiniSpots(h);
  const picked = [];
  let nodes = c.render({
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: id => picked.push(id),
    ariaLabel: 'Places map',
  });
  const liveMap = nodes.find(n => n.props?.['data-testid'] === 'spatial-live-map');
  assert.ok(liveMap);
  assert.equal(liveMap.props['data-map-provider'], 'google');
  assert.equal(liveMap.props.style?.isolation, 'isolate');
  assert.ok(nodes.find(n => n.props?.['data-testid'] === 'mini-spots-map-skeleton'));
  await c.sessions[0].ready;
  nodes = c.render({
    spots: SPOTS.map((s, idx) => (idx === 0 ? { ...s, name: 'Góc Sân Mới', score: 4.9 } : s)),
    activePlaceId: 'spot-1',
    onSelectSpot: id => picked.push(id),
    ariaLabel: 'Places map',
  });
  assert.equal(nodes.find(n => n.props?.['data-testid'] === 'mini-spots-map-skeleton'), undefined);
  assert.equal(c.sessions.length, 1, 'name/score ticks do not dispose/recreate MiniSpotsMap');
  assert.equal(h.maps.length, 1);
  assert.match(h.markers[0].title, /Góc Sân Mới.*4\.9/);
  h.markers[2].emit('click');
  assert.deepEqual(picked, ['spot-3']);
  c.close();

  // Error fallback path
  const hErr = googleSpotsHarness({ failLoad: true });
  const cErr = mountMiniSpots(hErr);
  cErr.render({
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: () => {},
    ariaLabel: 'Places map',
  });
  await cErr.sessions[0].ready;
  const errNodes = cErr.render({
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: () => {},
    ariaLabel: 'Places map',
  });
  assert.ok(JSON.stringify(errNodes).includes('Cà phê Góc Sân'));
  assert.ok(JSON.stringify(errNodes).includes('10.7735'));
  cErr.close();

  // Blocker #1: Zero-key production fallback uses Leaflet cleanly instead of failing with missing key
  const lh = multiSpotHarness();
  const cZeroKey = mountMiniSpots({ apiKey: '', loadLeaflet: async () => lh.L });
  let zeroNodes = cZeroKey.render({
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: () => {},
    ariaLabel: 'Places map',
  });
  assert.equal(zeroNodes.find(n => n.props?.['data-testid'] === 'spatial-live-map')?.props?.['data-map-provider'], 'leaflet');
  await cZeroKey.sessions[0].ready;
  zeroNodes = cZeroKey.render({
    spots: SPOTS,
    activePlaceId: 'spot-1',
    onSelectSpot: () => {},
    ariaLabel: 'Places map',
  });
  assert.equal(zeroNodes.find(n => n.props?.['data-testid'] === 'mini-spots-map-skeleton'), undefined);
  assert.equal(lh.maps.length, 1);
  assert.equal(lh.markers.length, 3);
  cZeroKey.close();
});

test('watchTileLayerAvailability reports error only when all visible tiles fail and detaches listeners on cleanup', async () => {
  const makeLayer = () => {
    const listeners = new Map();
    return {
      addTo() { return this; },
      on(type, fn) {
        const set = listeners.get(type) ?? new Set();
        listeners.set(type, set);
        set.add(fn);
        return this;
      },
      off(type, fn) {
        listeners.get(type)?.delete(fn);
        return this;
      },
      emit(type) {
        for (const fn of [...(listeners.get(type) ?? [])]) fn();
      },
      listenerCount() {
        return [...listeners.values()].reduce((acc, set) => acc + set.size, 0);
      },
    };
  };

  // All tiles fail -> triggers once after microtask so Leaflet finishes _tileReady safely
  const failedLayer = makeLayer();
  let unavailableCalls = 0;
  const unwatchFailed = watchTileLayerAvailability(failedLayer, () => { unavailableCalls += 1; });
  failedLayer.emit('tileerror');
  failedLayer.emit('tileerror');
  failedLayer.emit('load');
  assert.equal(unavailableCalls, 0);
  await Promise.resolve();
  failedLayer.emit('load');
  await Promise.resolve();
  assert.equal(unavailableCalls, 1);
  unwatchFailed();
  assert.equal(failedLayer.listenerCount(), 0);

  // Disposing before the microtask runs cancels the deferred unavailable callback
  const disposedLayer = makeLayer();
  let disposedCalls = 0;
  const unwatchDisposed = watchTileLayerAvailability(disposedLayer, () => { disposedCalls += 1; });
  disposedLayer.emit('tileerror');
  disposedLayer.emit('load');
  unwatchDisposed();
  await Promise.resolve();
  assert.equal(disposedCalls, 0);

  // Partial tile error with at least one loaded tile -> stays healthy
  const partialLayer = makeLayer();
  let partialUnavailable = 0;
  const unwatchPartial = watchTileLayerAvailability(partialLayer, () => { partialUnavailable += 1; });
  partialLayer.emit('tileerror');
  partialLayer.emit('tileload');
  partialLayer.emit('load');
  await Promise.resolve();
  assert.equal(partialUnavailable, 0);
  unwatchPartial();
  assert.equal(partialLayer.listenerCount(), 0);
});
