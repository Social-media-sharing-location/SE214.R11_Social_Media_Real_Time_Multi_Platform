import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
import ts from 'typescript';
import {
  CARTO_VOYAGER_TILE_URL,
  HCMC_DEFAULT_CENTER,
  createLeafletLocationPicker,
} from '../src/lib/leaflet-map.ts';

const test = (name, run) => nodeTest(name, { timeout: 1500 }, run);
const A = { latitude: 10.75, longitude: 106.66 };
const B = { latitude: 10.77, longitude: 106.69 };
const tick = async () => { for (let i = 0; i < 12; i++) await Promise.resolve(); };

function pickerLeafletHarness({ failLoad = false, failMap = false } = {}) {
  const maps = [];
  const markers = [];
  const tileLayers = [];
  const divIcons = [];
  const settings = { failLoad, failMap, loadWait: null };

  class Events {
    listeners = new Map();
    on(name, cb) {
      const set = this.listeners.get(name) ?? new Set();
      this.listeners.set(name, set);
      set.add(cb);
      return this;
    }
    off(name, cb) {
      if (!cb) this.listeners.delete(name);
      else this.listeners.get(name)?.delete(cb);
      return this;
    }
    emit(name, event) {
      for (const cb of [...(this.listeners.get(name) ?? [])]) cb(event);
    }
    callback(name) {
      return [...(this.listeners.get(name) ?? [])][0];
    }
    listenerCount() {
      return [...this.listeners.values()].reduce((sum, s) => sum + s.size, 0);
    }
  }

  class FakeMap extends Events {
    constructor(element, options) {
      super();
      if (settings.failMap) throw new Error('map init failed');
      this.element = element;
      this.options = options;
      this.center = options.center;
      this.zoom = options.zoom;
      this.removed = false;
      this.viewMoves = 0;
      maps.push(this);
    }
    getCenter() {
      return { lat: this.center[0], lng: this.center[1] };
    }
    getZoom() {
      return this.zoom;
    }
    setView(center, zoom) {
      this.viewMoves += 1;
      this.center = center;
      if (zoom !== undefined) this.zoom = zoom;
      return this;
    }
    flyTo(center, zoom) {
      this.viewMoves += 1;
      this.center = center;
      if (zoom !== undefined) this.zoom = zoom;
      return this;
    }
    pan(point) {
      this.center = [point.latitude, point.longitude];
    }
    invalidateSize() {
      return this;
    }
    remove() {
      this.removed = true;
      return this;
    }
  }

  class FakeMarker extends Events {
    constructor(latlng, options) {
      super();
      this.latlng = latlng;
      this.options = options;
      this.addedTo = null;
      this.removed = false;
      this.dragEnabled = Boolean(options?.draggable);
      this.dragging = {
        enable: () => { this.dragEnabled = true; },
        disable: () => { this.dragEnabled = false; },
      };
      markers.push(this);
    }
    addTo(map) {
      this.addedTo = map;
      return this;
    }
    setLatLng(latlng) {
      this.latlng = latlng;
      return this;
    }
    getLatLng() {
      return { lat: this.latlng[0], lng: this.latlng[1] };
    }
    remove() {
      this.removed = true;
      this.addedTo = null;
      return this;
    }
  }

  const L = {
    map: (element, options) => new FakeMap(element, options),
    tileLayer: (url, options) => {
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
    divIcon: options => {
      divIcons.push(options);
      return options;
    },
    marker: (latlng, options) => new FakeMarker(latlng, options),
  };

  const loadLeaflet = async () => {
    if (settings.loadWait) await settings.loadWait;
    if (settings.failLoad) throw new Error('leaflet chunk error');
    return L;
  };

  function open(value = null, extra = {}) {
    const calls = [];
    const statuses = [];
    const element = { replaceChildren() {} };
    const picker = createLeafletLocationPicker({
      element,
      value,
      onChange: point => {
        calls.push(point);
        picker.setValue(point);
      },
      onStatus: status => statuses.push(status),
      loadLeaflet,
      ...extra,
    });
    return { picker, calls, statuses, element };
  }

  return { L, maps, markers, tileLayers, divIcons, settings, loadLeaflet, open };
}

test('defaults to HCMC (10.7769, 106.7009) with CartoDB Voyager tiles; click and drag emit exact coordinates', async () => {
  const h = pickerLeafletHarness();
  const s = h.open();
  await s.picker.ready;

  assert.equal(h.tileLayers.length, 1);
  assert.equal(h.tileLayers[0].url, CARTO_VOYAGER_TILE_URL);
  assert.deepEqual(h.maps[0].center, [HCMC_DEFAULT_CENTER.latitude, HCMC_DEFAULT_CENTER.longitude]);
  assert.equal(h.markers.length, 0, 'no marker until user selects a point');
  assert.equal(s.statuses.at(-1).phase, 'ready');
  assert.doesNotMatch(s.statuses.at(-1).message, /Google Maps|API key/i);

  h.maps[0].pan(B);
  assert.deepEqual(s.calls, []);

  // Click map to place draggable pin at A
  h.maps[0].emit('click', { latlng: { lat: A.latitude, lng: A.longitude } });
  assert.deepEqual(s.calls, [A]);
  assert.equal(h.markers.length, 1);
  assert.equal(h.markers[0].options.draggable, true);
  assert.deepEqual(h.markers[0].latlng, [A.latitude, A.longitude]);
  assert.match(h.divIcons[0].html, /#8b6d4b/);
  assert.doesNotMatch(h.divIcons[0].html, /\.png/i);

  // Drag marker to B
  h.markers[0].setLatLng([B.latitude, B.longitude]);
  h.markers[0].emit('dragend');
  assert.deepEqual(s.calls, [A, B]);
  assert.deepEqual(h.markers[0].latlng, [B.latitude, B.longitude]);

  s.picker.dispose();
  assert.equal(h.maps[0].removed, true);
  assert.equal(h.markers[0].removed, true);
});

test('explicit keyboard placeAtCenter places pin at current center; setValue syncs without re-emitting', async () => {
  const h = pickerLeafletHarness();
  const s = h.open();
  await s.picker.ready;

  h.maps[0].pan(B);
  s.picker.placeAtCenter();
  assert.deepEqual(s.calls, [B]);
  assert.deepEqual(h.markers[0].latlng, [B.latitude, B.longitude]);

  s.picker.setValue(A);
  assert.deepEqual(h.markers[0].latlng, [A.latitude, A.longitude]);
  s.picker.setValue(null);
  assert.equal(h.markers[0].removed, true);
  assert.equal(s.calls.length, 1);

  s.picker.dispose();
});

test('dispose removes map and marker listeners and ignores stale callbacks or mid-load completion', async () => {
  const h = pickerLeafletHarness();
  const first = h.open(A);
  await first.picker.ready;
  const staleClick = h.maps[0].callback('click');
  const staleDrag = h.markers[0].callback('dragend');
  first.picker.dispose();

  assert.equal(h.maps[0].listenerCount() + h.markers[0].listenerCount(), 0);
  staleClick({ latlng: { lat: B.latitude, lng: B.longitude } });
  staleDrag();
  first.picker.placeAtCenter();
  assert.deepEqual(first.calls, []);

  // Dispose while loadLeaflet is pending
  let release;
  h.settings.loadWait = new Promise(resolve => { release = resolve; });
  const pending = h.open(B);
  await tick();
  pending.picker.dispose();
  const statusCount = pending.statuses.length;
  release();
  await pending.picker.ready;
  assert.equal(h.maps.length, 1);
  assert.equal(pending.statuses.length, statusCount);
});

test('ignores absent, non-finite, or out-of-range points while preserving 0,0 and boundaries', async () => {
  const h = pickerLeafletHarness();
  const s = h.open();
  await s.picker.ready;

  h.maps[0].emit('click', {});
  for (const lat of [Number.NaN, Number.POSITIVE_INFINITY, 91, -91]) {
    h.maps[0].emit('click', { latlng: { lat, lng: 0 } });
  }
  assert.deepEqual(s.calls, []);

  for (const point of [{ latitude: 0, longitude: 0 }, { latitude: -90, longitude: 180 }]) {
    h.maps[0].emit('click', { latlng: { lat: point.latitude, lng: point.longitude } });
  }
  assert.deepEqual(s.calls, [{ latitude: 0, longitude: 0 }, { latitude: -90, longitude: 180 }]);
  s.picker.dispose();
});

function componentHarness(h) {
  const slots = [];
  const pendingLayout = [];
  const pendingEffects = [];
  const sessions = [];
  let cursor = 0;
  let activeElement = null;
  const dom = new Map();

  const effect = queue => (callback, deps) => {
    const index = cursor++;
    const old = slots[index];
    if (!old || deps.some((value, i) => !Object.is(value, old.deps[i]))) {
      slots[index] = { deps, cleanup: old?.cleanup };
      queue.push(() => {
        slots[index].cleanup?.();
        slots[index].cleanup = callback();
      });
    }
  };

  const hooks = {
    useRef: initial => {
      const i = cursor++;
      return (slots[i] ??= { current: initial });
    },
    useState: initial => {
      const i = cursor++;
      if (!(i in slots)) slots[i] = initial;
      return [
        slots[i],
        value => {
          slots[i] = typeof value === 'function' ? value(slots[i]) : value;
        },
      ];
    },
    useId: () => 'picker-description',
    useLayoutEffect: effect(pendingLayout),
    useEffect: effect(pendingEffects),
  };

  const exports = {};
  const jsx = (type, props) => ({ type, props });
  runInNewContext(
    ts.transpileModule(
      readFileSync(new URL('../src/components/proposal-location-picker.tsx', import.meta.url), 'utf8'),
      { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } },
    ).outputText,
    {
      exports,
      process: { env: {} },
      require: name =>
        name === 'react'
          ? hooks
          : name === 'react/jsx-runtime'
            ? { jsx, jsxs: jsx }
            : name.includes('ui/button')
              ? { Button: 'button' }
              : {
                  createLeafletLocationPicker: options => {
                    const session = createLeafletLocationPicker({
                      ...options,
                      loadLeaflet: h.loadLeaflet,
                    });
                    sessions.push(session);
                    return session;
                  },
                },
    },
  );

  const flatten = tree => [
    tree,
    ...(Array.isArray(tree?.props?.children)
      ? tree.props.children
      : [tree?.props?.children]
    )
      .filter(child => child && typeof child === 'object')
      .flatMap(flatten),
  ];

  return {
    sessions,
    get activeElement() {
      return activeElement;
    },
    render(props) {
      cursor = 0;
      const tree = exports.ProposalLocationPicker(props);
      const rendered = flatten(tree);
      const mounted = new Set();
      for (let index = 0; index < rendered.length; index++) {
        const node = rendered[index];
        const key = node.type + ':' + index;
        if (!dom.has(key)) {
          dom.set(key, {
            replaceChildren() {},
            focus() {
              activeElement = this;
            },
          });
        }
        node.dom = dom.get(key);
        mounted.add(node.dom);
        if (node.props?.ref) node.props.ref.current = node.dom;
      }
      if (!mounted.has(activeElement)) activeElement = null;
      for (const queue of [pendingLayout, pendingEffects]) {
        for (const run of queue.splice(0)) run();
      }
      return flatten(tree);
    },
    close() {
      for (const slot of slots) slot?.cleanup?.();
    },
  };
}

for (const value of [A, null]) {
  for (const event of ['click', 'dragend']) {
    test(
      'ProposalLocationPicker reconciles when parent declines ' +
        (value ? 'A' : 'null') +
        ' to B after ' +
        event,
      async () => {
        if (value === null && event === 'dragend') return;
        const h = pickerLeafletHarness();
        const c = componentHarness(h);
        const calls = [];
        const props = { value, onChange: point => calls.push(point) };
        c.render(props);
        await c.sessions[0].ready;
        c.render(props);

        if (event === 'click') {
          h.maps[0].emit('click', { latlng: { lat: B.latitude, lng: B.longitude } });
        } else {
          h.markers[0].setLatLng([B.latitude, B.longitude]);
          h.markers[0].emit('dragend');
        }

        assert.deepEqual(calls, [B]);
        if (value) {
          assert.deepEqual(h.markers[0].latlng, [value.latitude, value.longitude]);
          assert.equal(h.markers[0].removed, false);
        } else {
          assert.equal(h.markers.length, 0);
        }
        const nodes = c.render(props);
        assert.ok(
          nodes.some(node =>
            String(node.props?.children).includes(
              value ? '10.75, 106.66' : 'No pin selected',
            ),
          ),
        );
        c.close();
      },
    );
  }
}

test('ProposalLocationPicker accepts successive clicks and drags and updates selected pin display', async () => {
  const h = pickerLeafletHarness();
  const c = componentHarness(h);
  const calls = [];
  let props = {
    value: null,
    onChange: point => {
      calls.push(point);
      props = { ...props, value: point };
    },
  };
  let nodes = c.render(props);
  assert.ok(nodes.find(n => n.props?.['data-testid'] === 'proposal-picker-skeleton'));
  await c.sessions[0].ready;
  nodes = c.render(props);
  assert.equal(nodes.find(n => n.props?.['data-testid'] === 'proposal-picker-skeleton'), undefined);

  h.maps[0].emit('click', { latlng: { lat: A.latitude, lng: A.longitude } });
  c.render(props);
  assert.deepEqual(h.markers[0].latlng, [A.latitude, A.longitude]);

  h.maps[0].emit('click', { latlng: { lat: B.latitude, lng: B.longitude } });
  c.render(props);
  h.markers[0].setLatLng([A.latitude, A.longitude]);
  h.markers[0].emit('dragend');
  c.render(props);
  h.markers[0].setLatLng([B.latitude, B.longitude]);
  h.markers[0].emit('dragend');
  nodes = c.render(props);

  assert.deepEqual(calls, [A, B, A, B]);
  assert.deepEqual(h.markers[0].latlng, [B.latitude, B.longitude]);
  assert.ok(nodes.some(node => String(node.props?.children).includes('10.77, 106.69')));
  c.close();
});

test('ProposalLocationPicker disabled prop locks buttons, map clicks/drags, and unlocks cleanly on re-enable', async () => {
  const h = pickerLeafletHarness();
  const c = componentHarness(h);
  const calls = [];
  const onChange = point => calls.push(point);
  let props = { value: B, onChange, disabled: true };

  let nodes = c.render(props);
  let mapRegion = nodes.find(node => node.props?.role === 'region');
  let centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, true);
  assert.equal(mapRegion.props.inert, true);
  assert.match(mapRegion.props.className, /pointer-events-none/);
  assert.match(mapRegion.props.className, /opacity-60/);

  await c.sessions[0].ready;
  nodes = c.render(props);
  assert.equal(h.markers[0].dragEnabled, false);

  centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  centerBtn.props.onClick?.();
  h.maps[0].emit('click', { latlng: { lat: A.latitude, lng: A.longitude } });
  h.markers[0].setLatLng([A.latitude, A.longitude]);
  h.markers[0].emit('dragend');
  assert.deepEqual(calls, []);
  assert.deepEqual(h.markers[0].latlng, [B.latitude, B.longitude]);

  props = { value: B, onChange, disabled: false };
  nodes = c.render(props);
  mapRegion = nodes.find(node => node.props?.role === 'region');
  centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, false);
  assert.equal(mapRegion.props.inert, undefined);
  assert.doesNotMatch(mapRegion.props.className, /pointer-events-none/);
  assert.equal(h.markers[0].dragEnabled, true);

  h.maps[0].emit('click', { latlng: { lat: A.latitude, lng: A.longitude } });
  assert.deepEqual(calls, [A]);
  c.close();
});

test('ProposalLocationPicker retries cleanly on transient failure and preserves focus and committed pin', async () => {
  const h = pickerLeafletHarness({ failLoad: true });
  const c = componentHarness(h);
  const props = { value: B, onChange() {}, locale: 'vi' };

  c.render(props);
  await c.sessions[0].ready;
  let nodes = c.render(props);
  const retry = nodes.find(node => node.type === 'button' && node.props.children === 'Thử tải lại bản đồ');
  assert.ok(retry);
  assert.doesNotMatch(nodes.find(node => node.props?.role === 'alert').props.children, /Google Maps/i);
  retry.dom.focus();
  assert.equal(c.activeElement, retry.dom);

  h.settings.failLoad = false;
  retry.props.onClick();
  c.render(props);
  nodes = c.render(props);
  const status = nodes.find(node => node.props?.id === 'picker-description');
  assert.equal(status.props.tabIndex, -1);
  assert.equal(c.activeElement, status.dom);

  await c.sessions[1].ready;
  nodes = c.render(props);
  assert.equal(nodes.find(node => node.props?.role === 'alert'), undefined);
  assert.deepEqual(h.markers.at(-1).latlng, [B.latitude, B.longitude]);
  assert.ok(nodes.some(node => String(node.props?.children).includes('Ghim đã chọn: 10.77, 106.69')));
  c.close();
});
