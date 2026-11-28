import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test as nodeTest } from 'node:test';
const test = (name, run) => nodeTest(name, { timeout: 1000 }, run);
import ts from 'typescript';
import { createProposalLocationPicker } from '../src/lib/proposal-location-picker.ts';

const A = { latitude: 10.75, longitude: 106.66 };
const B = { latitude: 10.77, longitude: 106.69 };
const latLng = point => ({ lat: () => point.latitude, lng: () => point.longitude });
const tick = async () => { for (let i = 0; i < 12; i++) await Promise.resolve(); };

function sdkHarness({ loaded = true } = {}) {
  const maps = [], markers = [], scripts = [], timers = new Map(), delays = [];
  let timerId = 0;
  const settings = {};
  class Events {
    listeners = new Map();
    addListener(name, callback) {
      const entries = this.listeners.get(name) ?? new Set();
      this.listeners.set(name, entries);
      entries.add(callback);
      return { remove: () => entries.delete(callback) };
    }
    emit(name, event) { for (const callback of this.listeners.get(name) ?? []) callback(event); }
    callback(name) { return [...this.listeners.get(name)][0]; }
    count() { return [...this.listeners.values()].reduce((count, entries) => count + entries.size, 0); }
  }
  class FakeMap extends Events {
    constructor(element, options) {
      super();
      if (settings.mapError) throw new Error('map initialization');
      this.options = options;
      this.center = latLng({ latitude: options.center.lat, longitude: options.center.lng });
      maps.push(this);
      if (settings.authInConstructor) host.gm_authFailure();
    }
    getCenter() { return this.center; }
    pan(point) { this.center = latLng(point); this.emit('center_changed'); this.emit('idle'); }
  }
  class FakeMarker extends Events {
    constructor(options) {
      super();
      if (settings.markerError) throw new Error('marker initialization');
      Object.assign(this, options);
      markers.push(this);
    }
  }
  const sdk = { Map: FakeMap, marker: { AdvancedMarkerElement: FakeMarker }, importLibrary: async name => {
    if (settings.authInImport) host.gm_authFailure();
    if (settings.libraryError) throw new Error('marker library');
    if (settings.libraryWait) await settings.libraryWait;
    return name === 'maps' ? { Map: FakeMap } : { AdvancedMarkerElement: FakeMarker };
  } };
  const host = {
    google: loaded ? { maps: sdk } : undefined,
    setTimeout: (callback, delay) => { const id = ++timerId; timers.set(id, callback); delays.push(delay); return id; },
    clearTimeout: id => timers.delete(id),
    document: {
      querySelector: () => scripts.find(script => !script.removed) ?? null,
      querySelectorAll: () => scripts.filter(script => !script.removed),
      createElement: () => {
        const events = new Map();
        return {
          addEventListener: (name, callback) => events.set(name, callback),
          removeEventListener: name => events.delete(name),
          remove() { this.removed = true; },
          emit: name => events.get(name)?.(),
          get listenerCount() { return events.size; },
        };
      },
      head: { appendChild: script => scripts.push(script) },
    },
  };
  function open(value = null, extra = {}) {
    const calls = [], statuses = [], element = { replaceChildren() {} };
    const picker = createProposalLocationPicker({ element, value, apiKey: 'test-key', mapId: 'test-map-id', host,
      onChange: point => { calls.push(point); picker.setValue(point); }, onStatus: status => statuses.push(status), ...extra });
    return { picker, calls, statuses, element };
  }
  return { host, sdk, maps, markers, scripts, timers, delays, settings, open,
    load() { host.google ??= { maps: sdk }; scripts.at(-1).emit('load'); },
    expire() { for (const callback of [...timers.values()]) callback(); },
  };
}

test('real picker listeners: open and pan emit nothing; click A then drop marker B emits exact axes', async () => {
  const h = sdkHarness(), s = h.open(); await s.picker.ready;
  assert.equal(h.markers[0].map, null);
  h.maps[0].pan(B);
  assert.deepEqual(s.calls, []);
  h.maps[0].emit('click', { latLng: latLng(A) });
  assert.deepEqual(s.calls, [A]);
  assert.deepEqual(h.markers[0].position, { lat: A.latitude, lng: A.longitude });
  h.markers[0].position = latLng(B);
  h.markers[0].emit('dragend', { latLng: latLng(A) });
  assert.deepEqual(s.calls, [A, { latitude: 10.77, longitude: 106.69 }]);
  assert.equal(h.maps[0].options.mapId, 'test-map-id');
  assert.equal(h.markers[0].gmpDraggable, true);
  s.picker.dispose();
});

test('explicit keyboard action places first pin at actual map center; prop sync does not emit', async () => {
  const h = sdkHarness(), s = h.open(); await s.picker.ready;
  h.maps[0].pan(B); s.picker.placeAtCenter();
  assert.deepEqual(s.calls, [B]);
  s.picker.setValue(A);
  assert.deepEqual(h.markers[0].position, { lat: 10.75, lng: 106.66 });
  s.picker.setValue(null);
  assert.equal(h.markers[0].map, null);
  assert.equal(s.calls.length, 1);
  s.picker.dispose();
});

test('close removes SDK listeners and stale callbacks; reopen emits once per action', async () => {
  const h = sdkHarness(); let previousCalls = 0;
  const previous = () => previousCalls++; h.host.gm_authFailure = previous;
  const first = h.open(A); await first.picker.ready;
  const staleClick = h.maps[0].callback('click'), staleDrag = h.markers[0].callback('dragend');
  first.picker.dispose();
  assert.equal(h.maps[0].count() + h.markers[0].count(), 0);
  assert.equal(h.markers[0].map, null);
  assert.equal(h.host.gm_authFailure, previous);
  const second = h.open(A); await second.picker.ready;
  staleClick({ latLng: latLng(B) }); staleDrag(); first.picker.placeAtCenter();
  h.maps[1].emit('click', { latLng: latLng(B) });
  assert.deepEqual(first.calls, []); assert.deepEqual(second.calls, [B]);
  second.picker.dispose(); assert.equal(previousCalls, 0);
});

test('previous auth hook and external script listeners survive ownership-safe retries', async () => {
  const h = sdkHarness({ loaded: false });
  const external = h.host.document.createElement('script'); h.scripts.push(external);
  const first = h.open(B); assert.equal(h.scripts.length, 1);
  external.emit('error'); await first.picker.ready;
  assert.equal(external.removed, undefined); first.picker.dispose();
  const second = h.open(B); assert.equal(h.scripts.length, 2);
  h.load(); await second.picker.ready;
  const staleAuth = h.host.gm_authFailure; second.picker.dispose();
  const third = h.open(B); await third.picker.ready; staleAuth();
  assert.equal(third.statuses.at(-1).phase, 'ready'); third.picker.dispose();
});

test('missing key fails accessibly with retryable false without loading or losing chosen value; existing SDK needs no key', async () => {
  const h = sdkHarness({ loaded: false }), s = h.open(B, { apiKey: '' }); await s.picker.ready;
  assert.equal(s.statuses.at(-1).phase, 'error');
  assert.equal(s.statuses.at(-1).retryable, false);
  assert.match(s.statuses.at(-1).message, /not configured/i);
  assert.equal(h.scripts.length, 0); assert.deepEqual(s.calls, []); s.picker.dispose();
  h.host.google = { maps: h.sdk };
  const reuse = h.open(B, { apiKey: '' }); await reuse.picker.ready;
  assert.equal(reuse.statuses.at(-1).phase, 'ready');
  assert.deepEqual(h.markers[0].position, { lat: 10.77, lng: 106.69 }); reuse.picker.dispose();
});

test('concurrent sessions share one script and reopen reuses loaded SDK', async () => {
  const h = sdkHarness({ loaded: false }), first = h.open(), second = h.open();
  assert.equal(h.scripts.length, 1); assert.equal(h.timers.size, 1);
  assert.match(h.scripts[0].src, /libraries=marker/); assert.doesNotMatch(h.scripts[0].src, /places/);
  h.load(); await Promise.all([first.picker.ready, second.picker.ready]);
  assert.equal(h.timers.size, 0); assert.equal(h.scripts[0].listenerCount, 0);
  first.picker.dispose(); second.picker.dispose();
  const third = h.open(); await third.picker.ready; assert.equal(h.scripts.length, 1); third.picker.dispose();
});

for (const failure of ['network', 'timeout', 'missing SDK']) {
  test(failure + ' load failure permits retry and preserves supplied point', async () => {
    const h = sdkHarness({ loaded: false }), s = h.open(B);
    if (failure === 'network') h.scripts[0].emit('error');
    else if (failure === 'timeout') [...h.timers.values()][0]();
    else h.scripts[0].emit('load');
    await s.picker.ready;
    assert.equal(s.statuses.at(-1).phase, 'error'); assert.deepEqual(s.calls, []);
    assert.equal(h.timers.size, 0); assert.equal(h.scripts[0].listenerCount, 0); s.picker.dispose();
    const retry = h.open(B); assert.equal(h.scripts.length, 2); h.load(); await retry.picker.ready;
    assert.equal(retry.statuses.at(-1).phase, 'ready');
    assert.deepEqual(h.markers.at(-1).position, { lat: 10.77, lng: 106.69 }); retry.picker.dispose();
  });
}

for (const failure of ['mapError', 'markerError', 'libraryError']) {
  test(failure + ' initialization failure permits retry without changing selection', async () => {
    const h = sdkHarness(); h.settings[failure] = true;
    if (failure === 'libraryError') delete h.sdk.marker;
    const s = h.open(B); await s.picker.ready;
    assert.equal(s.statuses.at(-1).phase, 'error'); assert.deepEqual(s.calls, []); s.picker.dispose();
    h.settings[failure] = false;
    const retry = h.open(B); await retry.picker.ready;
    assert.equal(retry.statuses.at(-1).phase, 'ready'); assert.deepEqual(retry.calls, []); retry.picker.dispose();
  });
}

test('late gm_authFailure retains selection and actionable error without reloading executed SDK', async () => {
  const h = sdkHarness(); let previousCalls = 0; const previous = () => previousCalls++;
  h.host.gm_authFailure = previous;
  const s = h.open(); await s.picker.ready;
  h.maps[0].emit('click', { latLng: latLng(B) }); const staleClick = h.maps[0].callback('click');
  h.host.gm_authFailure();
  assert.equal(previousCalls, 1); assert.equal(s.statuses.at(-1).phase, 'error');
  assert.match(s.statuses.at(-1).message, /authentication/i);
  assert.equal(h.maps[0].count() + h.markers[0].count(), 0);
  staleClick({ latLng: latLng(A) }); s.picker.placeAtCenter(); assert.deepEqual(s.calls, [B]); s.picker.dispose();
  assert.equal(h.host.gm_authFailure, previous);
  const google = h.host.google, sdk = h.host.google.maps;
  const retry = h.open(s.calls.at(-1)); await retry.picker.ready;
  assert.equal(h.scripts.length, 0); assert.equal(h.host.google, google); assert.equal(h.host.google.maps, sdk);
  assert.equal(retry.statuses.at(-1).phase, 'error');
  assert.match(retry.statuses.at(-1).message, /configuration.*reload/i);
  assert.deepEqual(retry.calls, []); assert.equal(h.maps.length, 1); retry.picker.dispose();
});

test('authentication during script loading and synchronous map initialization never reaches ready', async () => {
  for (const duringLoad of [true, false]) {
    const h = sdkHarness({ loaded: !duringLoad }); h.settings.authInConstructor = !duringLoad;
    const s = h.open(B); if (duringLoad) h.host.gm_authFailure(); await s.picker.ready;
    assert.equal(s.statuses.at(-1).phase, 'error'); assert.deepEqual(s.calls, []);
    assert.ok(s.statuses.every(status => status.phase !== 'ready')); s.picker.dispose();
  }
});

test('close while loading or importing marker library prevents stale initialization and status updates', async () => {
  for (const duringLoad of [true, false]) {
    const h = sdkHarness({ loaded: !duringLoad }); let release;
    if (!duringLoad) { delete h.sdk.marker; h.settings.libraryWait = new Promise(resolve => { release = resolve; }); }
    const s = h.open(); await tick(); s.picker.dispose(); const statuses = s.statuses.length;
    if (duringLoad) h.load(); else release();
    await s.picker.ready;
    assert.equal(h.maps.length, 0); assert.equal(s.statuses.length, statuses); assert.deepEqual(s.calls, []);
  }
});

test('SDK events with absent, non-finite or out-of-range points emit nothing; zero and boundaries survive', async () => {
  const h = sdkHarness(), s = h.open(); await s.picker.ready;
  h.maps[0].emit('click', {});
  for (const latitude of [NaN, Infinity, 91]) h.maps[0].emit('click', { latLng: latLng({ latitude, longitude: 0 }) });
  assert.deepEqual(s.calls, []);
  for (const point of [{ latitude: 0, longitude: 0 }, { latitude: -90, longitude: 180 }]) h.maps[0].emit('click', { latLng: latLng(point) });
  assert.deepEqual(s.calls, [{ latitude: 0, longitude: 0 }, { latitude: -90, longitude: 180 }]); s.picker.dispose();
});

// Render the actual component with controlled hooks, as in provider-sync.test.mjs.
// The helper is real; only React scheduling, the DOM node, and Maps SDK are faked.
function componentHarness(h) {
  const slots = [], pendingLayout = [], pendingEffects = [], sessions = [];
  let cursor = 0, activeElement = null;
  const dom = new Map();
  const effect = queue => (callback, deps) => {
    const index = cursor++, old = slots[index];
    if (!old || deps.some((value, i) => !Object.is(value, old.deps[i]))) {
      slots[index] = { deps, cleanup: old?.cleanup };
      queue.push(() => { slots[index].cleanup?.(); slots[index].cleanup = callback(); });
    }
  };
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useId: () => 'picker-description', useLayoutEffect: effect(pendingLayout), useEffect: effect(pendingEffects),
  };
  const exports = {}, jsx = (type, props) => ({ type, props });
  runInNewContext(ts.transpileModule(readFileSync(new URL('../src/components/proposal-location-picker.tsx', import.meta.url), 'utf8'),
    { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } }).outputText, {
    exports, process: { env: { NEXT_PUBLIC_GOOGLE_MAPS_API_KEY: 'test-key' } }, require: name => name === 'react' ? hooks : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx } : name.includes('ui/button') ? { Button: 'button' } : {
      createProposalLocationPicker: options => { const session = createProposalLocationPicker({ ...options, host: h.host }); sessions.push(session); return session; },
    },
  });
  const nodes = tree => [tree, ...(Array.isArray(tree?.props?.children) ? tree.props.children : [tree?.props?.children]).filter(child => child && typeof child === 'object').flatMap(nodes)];
  return {
    sessions,
    get activeElement() { return activeElement; },
    render(props) {
      cursor = 0; const tree = exports.ProposalLocationPicker(props);
      const rendered = nodes(tree), mounted = new Set();
      for (let index = 0; index < rendered.length; index++) {
        const node = rendered[index], key = node.type + ':' + index;
        if (!dom.has(key)) dom.set(key, { replaceChildren() {}, focus() { activeElement = this; } });
        node.dom = dom.get(key); mounted.add(node.dom);
        if (node.props?.ref) node.props.ref.current = node.dom;
      }
      if (!mounted.has(activeElement)) activeElement = null;
      for (const queue of [pendingLayout, pendingEffects]) for (const run of queue.splice(0)) run();
      return nodes(tree);
    },
    close() { for (const slot of slots) slot?.cleanup?.(); },
  };
}

test('actual component preserves committed B and actionable auth alert without a fruitless Retry or reinjection', async () => {
  const h = sdkHarness(), c = componentHarness(h), first = [], latest = [];
  let props = { value: null, onChange: point => first.push(point) };
  c.render(props); await c.sessions[0].ready;
  props = { value: null, onChange: point => latest.push(point) };
  let nodes = c.render(props);
  const button = nodes.find(node => node.type === 'button'); assert.equal(button.props.type, 'button');
  assert.equal(button.props.disabled, false); h.maps[0].pan(B); button.props.onClick();
  assert.deepEqual(latest, [B]); assert.deepEqual(first, []); assert.equal(c.sessions.length, 1);
  props = { ...props, value: B }; c.render(props); h.host.gm_authFailure(); nodes = c.render(props);
  assert.ok(nodes.some(node => node.props?.role === 'alert'));
  assert.ok(nodes.some(node => String(node.props?.children).includes('10.77, 106.69')));
  assert.equal(nodes.find(node => node.type === 'button' && node.props.children === 'Retry map'), undefined);
  assert.match(nodes.find(node => node.props?.role === 'alert').props.children, /configuration.*save your draft.*reload/i);
  nodes.find(node => node.type === 'button').props.onClick();
  nodes = c.render(props);
  assert.equal(nodes.find(node => node.type === 'button').props.disabled, true);
  assert.equal(c.sessions.length, 1); assert.deepEqual(latest, [B]);
  assert.equal(h.scripts.length, 0); assert.ok(nodes.some(node => node.props?.role === 'alert'));
  assert.ok(nodes.some(node => node.props?.['aria-describedby'] === 'picker-description')); c.close();
  assert.equal(h.maps.at(-1).count() + h.markers.at(-1).count(), 0);
});

for (const apiKey of ['', 'test-key']) {
  test('bootstrap-only importLibrary reuses returned constructors without global assignment: key=' + apiKey, async () => {
    const h = sdkHarness();
    const bootstrap = { importLibrary: h.sdk.importLibrary };
    h.host.google.maps = bootstrap;
    const s = h.open(B, { apiKey }); await s.picker.ready;
    assert.equal(s.statuses.at(-1).phase, 'ready'); assert.equal(h.scripts.length, 0);
    assert.equal(h.host.google.maps, bootstrap); assert.equal(bootstrap.Map, undefined); assert.equal(bootstrap.marker, undefined);
    assert.deepEqual(h.markers[0].position, { lat: B.latitude, lng: B.longitude });
    s.picker.dispose(); assert.equal(h.timers.size, 0);
  });
}

test('external failed A then owned failed B never re-adopts A; C is fresh and viable', async () => {
  const h = sdkHarness({ loaded: false });
  const a = h.host.document.createElement('script'); h.scripts.push(a);
  const first = h.open(B); a.emit('error'); await first.picker.ready; first.picker.dispose();
  const second = h.open(B); const b = h.scripts.at(-1); assert.notEqual(b, a);
  b.emit('error'); await second.picker.ready; second.picker.dispose();
  const third = h.open(B); assert.equal(h.scripts.length, 3); assert.equal(a.listenerCount, 0);
  assert.equal(a.removed, undefined); assert.equal(b.removed, true);
  h.load(); await third.picker.ready; assert.equal(third.statuses.at(-1).phase, 'ready');
  assert.deepEqual(h.markers[0].position, { lat: B.latitude, lng: B.longitude }); third.picker.dispose();
});

for (const library of ['maps', 'marker']) {
  for (const late of ['resolve', 'reject']) {
    test('stalled ' + library + ' import times out, retries existing SDK, ignores late ' + late, async () => {
      const h = sdkHarness(); let release, reject;
      h.settings.libraryWait = new Promise((resolve, fail) => { release = resolve; reject = fail; });
      if (library === 'maps') delete h.sdk.Map; else delete h.sdk.marker;
      const sdk = h.host.google.maps, s = h.open(B); await tick();
      assert.ok(h.timers.size > 0); assert.equal(h.delays.at(-1), 15000); h.expire(); await s.picker.ready;
      assert.equal(s.statuses.at(-1).phase, 'error'); assert.equal(h.timers.size, 0); assert.deepEqual(s.calls, []);
      const statuses = s.statuses.length; s.picker.dispose(); h.settings.libraryWait = null;
      const retry = h.open(B); await retry.picker.ready;
      assert.equal(retry.statuses.at(-1).phase, 'ready'); assert.equal(h.scripts.length, 0); assert.equal(h.host.google.maps, sdk);
      if (late === 'resolve') release(); else reject(new Error('late import failure'));
      await tick(); assert.equal(s.statuses.length, statuses); assert.equal(h.maps.length, 1);
      assert.deepEqual(h.markers[0].position, { lat: B.latitude, lng: B.longitude }); retry.picker.dispose();
      assert.equal(h.timers.size, 0);
    });
  }
}

test('disposing a stalled import settles ready and clears deadline before late completion', async () => {
  const h = sdkHarness(); delete h.sdk.marker; let release;
  h.settings.libraryWait = new Promise(resolve => { release = resolve; });
  const s = h.open(B); await tick(); assert.ok(h.timers.size > 0);
  s.picker.dispose(); assert.equal(h.timers.size, 0); await s.picker.ready;
  const statuses = s.statuses.length; release(); await tick();
  assert.equal(s.statuses.length, statuses); assert.equal(h.maps.length, 0);
});

for (const value of [A, null]) {
  for (const event of ['click', 'dragend']) {
    test('actual component parent declines ' + (value ? 'A' : 'null') + ' to B after ' + event + ' with stable props', async () => {
      const h = sdkHarness(), c = componentHarness(h), calls = [];
      const props = { value, onChange: point => calls.push(point) };
      c.render(props); await c.sessions[0].ready; c.render(props);
      if (event === 'click') h.maps[0].emit('click', { latLng: latLng(B) });
      else { h.markers[0].position = latLng(B); h.markers[0].emit('dragend'); }
      assert.deepEqual(calls, [B]);
      assert.deepEqual(h.markers[0].position, value ? { lat: value.latitude, lng: value.longitude } : null);
      assert.equal(h.markers[0].map, value ? h.maps[0] : null);
      const nodes = c.render(props);
      assert.ok(nodes.some(node => String(node.props?.children).includes(value ? '10.75, 106.66' : 'No pin selected')));
      c.close();
    });
  }
}

test('actual component accepts immediate successive clicks and drag with exact final B', async () => {
  const h = sdkHarness(), c = componentHarness(h), calls = [];
  let props = { value: null, onChange: point => { calls.push(point); props = { ...props, value: point }; } };
  c.render(props); await c.sessions[0].ready;
  h.maps[0].emit('click', { latLng: latLng(A) }); c.render(props);
  assert.deepEqual(h.markers[0].position, { lat: A.latitude, lng: A.longitude });
  h.maps[0].emit('click', { latLng: latLng(B) }); c.render(props);
  h.markers[0].position = latLng(A); h.markers[0].emit('dragend'); c.render(props);
  h.markers[0].position = latLng(B); h.markers[0].emit('dragend'); const nodes = c.render(props);
  assert.deepEqual(calls, [A, B, A, B]); assert.deepEqual(calls.at(-1), { latitude: 10.77, longitude: 106.69 });
  assert.deepEqual(h.markers[0].position, { lat: 10.77, lng: 106.69 });
  assert.ok(nodes.some(node => String(node.props?.children).includes('10.77, 106.69'))); c.close();
});

test('actual component retry moves keyboard focus to persistent status while loading and ready', async () => {
  const h = sdkHarness(), c = componentHarness(h), props = { value: B, onChange() {} };
  h.settings.mapError = true; c.render(props); await c.sessions[0].ready;
  let nodes = c.render(props), retry = nodes.find(node => node.type === 'button' && node.props.children === 'Retry map');
  retry.dom.focus(); assert.equal(c.activeElement, retry.dom);
  h.settings.mapError = false; retry.props.onClick(); c.render(props); nodes = c.render(props);
  const status = nodes.find(node => node.props?.id === 'picker-description');
  assert.equal(status.props.tabIndex, -1); assert.equal(c.activeElement, status.dom);
  await c.sessions[1].ready; nodes = c.render(props);
  assert.equal(c.activeElement, nodes.find(node => node.props?.id === 'picker-description').dom); c.close();
});

for (const failure of ['network', 'mapError', 'markerError', 'libraryError']) {
  test('actual component retains Retry and committed B after transient ' + failure, async () => {
    const h = sdkHarness({ loaded: failure !== 'network' }), c = componentHarness(h), calls = [];
    const props = { value: B, onChange: point => calls.push(point) };
    if (failure !== 'network') h.settings[failure] = true;
    if (failure === 'libraryError') delete h.sdk.marker;
    c.render(props);
    if (failure === 'network') h.scripts[0].emit('error');
    await c.sessions[0].ready;
    const retry = c.render(props).find(node => node.type === 'button' && node.props.children === 'Retry map');
    assert.ok(retry); assert.notEqual(retry.props.disabled, true);
    h.settings[failure] = false; retry.props.onClick(); c.render(props);
    if (failure === 'network') h.load();
    await c.sessions[1].ready;
    const nodes = c.render(props);
    assert.equal(nodes.find(node => node.props?.role === 'alert'), undefined);
    assert.equal(nodes.find(node => node.type === 'button').props.disabled, false);
    assert.deepEqual(h.markers.at(-1).position, { lat: B.latitude, lng: B.longitude });
    assert.deepEqual(calls, []); c.close();
  });
}

test('synchronous authentication failure inside stalled import settles and clears its deadline', async () => {
  const h = sdkHarness(); delete h.sdk.marker; let release;
  h.settings.authInImport = true;
  h.settings.libraryWait = new Promise(resolve => { release = resolve; });
  const s = h.open(B); await tick();
  assert.equal(s.statuses.at(-1).phase, 'error'); assert.equal(h.timers.size, 0);
  await s.picker.ready; const statuses = s.statuses.length; release(); await tick();
  assert.equal(h.maps.length, 0); assert.equal(s.statuses.length, statuses); s.picker.dispose();
});

test('auth retry preserves the executed owned SDK tag and namespace without live recovery claims', async () => {
  const h = sdkHarness({ loaded: false }), s = h.open(B);
  h.load(); await s.picker.ready;
  const script = h.scripts[0], google = h.host.google, sdk = google.maps;
  h.host.gm_authFailure(); s.picker.dispose();
  const retry = h.open(B); await retry.picker.ready;
  assert.equal(retry.statuses.at(-1).phase, 'error'); assert.match(retry.statuses.at(-1).message, /save your draft.*reload/i);
  assert.equal(h.scripts.length, 1); assert.equal(script.removed, undefined); assert.equal(script.listenerCount, 0);
  assert.equal(h.host.google, google); assert.equal(h.host.google.maps, sdk);
  assert.equal(h.maps.length, 1); assert.deepEqual(retry.calls, []); retry.picker.dispose(); assert.equal(h.timers.size, 0);
});

for (const failure of ['network', 'mapError', 'libraryError']) {
  test('late gm_authFailure after transient ' + failure + ' switches to sticky non-retryable auth without reinjection', async () => {
    const h = sdkHarness({ loaded: failure !== 'network' });
    if (failure !== 'network') h.settings[failure] = true;
    if (failure === 'libraryError') delete h.sdk.marker;
    const s = h.open(B);
    if (failure === 'network') h.scripts[0].emit('error');
    await s.picker.ready;
    assert.deepEqual(s.statuses.at(-1), { phase: 'error', message: s.statuses.at(-1).message, retryable: true });
    assert.deepEqual(s.calls, []);
    const scriptsBefore = h.scripts.length;
    h.host.gm_authFailure();
    assert.equal(s.statuses.at(-1).phase, 'error');
    assert.equal(s.statuses.at(-1).retryable, false);
    assert.match(s.statuses.at(-1).message, /configuration.*save your draft.*reload/i);
    const authStatusCount = s.statuses.length;
    h.host.gm_authFailure();
    assert.equal(s.statuses.length, authStatusCount);
    assert.deepEqual(s.calls, []);
    s.picker.dispose();
    h.settings[failure] = false;
    const reopen = h.open(B); await reopen.picker.ready;
    assert.equal(reopen.statuses.at(-1).phase, 'error');
    assert.equal(reopen.statuses.at(-1).retryable, false);
    assert.match(reopen.statuses.at(-1).message, /configuration.*save your draft.*reload/i);
    assert.equal(h.scripts.length, scriptsBefore);
    assert.equal(h.maps.length, 0);
    assert.deepEqual(reopen.calls, []);
    reopen.picker.dispose();
  });
}

for (const failure of ['network', 'mapError', 'libraryError']) {
  test('actual component removes Retry and switches to sticky auth alert on late gm_authFailure after transient ' + failure, async () => {
    const h = sdkHarness({ loaded: failure !== 'network' }), c = componentHarness(h), calls = [];
    const props = { value: B, onChange: point => calls.push(point) };
    if (failure !== 'network') h.settings[failure] = true;
    if (failure === 'libraryError') delete h.sdk.marker;
    c.render(props);
    if (failure === 'network') h.scripts[0].emit('error');
    await c.sessions[0].ready;
    let nodes = c.render(props);
    assert.ok(nodes.find(node => node.type === 'button' && node.props.children === 'Retry map'));
    assert.ok(nodes.some(node => String(node.props?.children).includes('10.77, 106.69')));
    const scriptsBefore = h.scripts.length;
    h.host.gm_authFailure();
    nodes = c.render(props);
    assert.equal(nodes.find(node => node.type === 'button' && node.props.children === 'Retry map'), undefined);
    assert.match(nodes.find(node => node.props?.role === 'alert').props.children, /configuration.*save your draft.*reload/i);
    assert.ok(nodes.some(node => String(node.props?.children).includes('10.77, 106.69')));
    assert.equal(nodes.find(node => node.type === 'button').props.disabled, true);
    assert.equal(c.sessions.length, 1);
    assert.equal(h.scripts.length, scriptsBefore);
    assert.deepEqual(calls, []);
    c.close();
  });
}

test('actual component disabled prop locks buttons, map clicks/drags, loading and auth states, and unlocks on re-enable', async () => {
  const h = sdkHarness(), c = componentHarness(h), calls = [];
  const onChange = point => calls.push(point);
  let props = { value: B, onChange, disabled: true };

  // Loading phase with disabled: true
  let nodes = c.render(props);
  let mapRegion = nodes.find(node => node.props?.role === 'region');
  let centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, true);
  assert.equal(mapRegion.props.inert, true);
  assert.match(mapRegion.props.className, /pointer-events-none/);
  assert.match(mapRegion.props.className, /opacity-60/);

  // Ready phase with disabled: true
  await c.sessions[0].ready;
  nodes = c.render(props);
  mapRegion = nodes.find(node => node.props?.role === 'region');
  centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, true);
  assert.equal(mapRegion.props.inert, true);
  assert.match(mapRegion.props.className, /pointer-events-none/);
  assert.ok(nodes.some(node => String(node.props?.children).includes('Selected pin: 10.77, 106.69')));

  // Map click, marker dragend, and direct button handler call must not emit while disabled
  centerBtn.props.onClick?.();
  h.maps[0].emit('click', { latLng: latLng(A) });
  h.markers[0].position = latLng(A);
  h.markers[0].emit('dragend');
  assert.deepEqual(calls, []);
  assert.deepEqual(h.markers[0].position, { lat: B.latitude, lng: B.longitude });

  // Re-enabling via disabled: false restores map interaction and center button
  props = { value: B, onChange, disabled: false };
  nodes = c.render(props);
  mapRegion = nodes.find(node => node.props?.role === 'region');
  centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, false);
  assert.equal(mapRegion.props.inert, undefined);
  assert.doesNotMatch(mapRegion.props.className, /pointer-events-none/);
  h.maps[0].emit('click', { latLng: latLng(A) });
  assert.deepEqual(calls, [A]);

  // gm_authFailure with disabled: true keeps center button locked and pin visible
  props = { value: B, onChange, disabled: true };
  c.render(props);
  h.host.gm_authFailure();
  nodes = c.render(props);
  centerBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Place pin at map center');
  assert.equal(centerBtn.props.disabled, true);
  assert.equal(nodes.find(node => node.type === 'button' && node.props.children === 'Retry map'), undefined);
  assert.match(nodes.find(node => node.props?.role === 'alert').props.className, /text-destructive/);
  assert.ok(nodes.some(node => String(node.props?.children).includes('Selected pin: 10.77, 106.69')));
  assert.deepEqual(calls, [A]);
  c.close();

  // Transient error with disabled: true locks retry button and ignores click handler
  const hErr = sdkHarness({ loaded: false }), cErr = componentHarness(hErr), errCalls = [];
  const errProps = { value: B, onChange: point => errCalls.push(point), disabled: true };
  cErr.render(errProps);
  hErr.scripts[0].emit('error');
  await cErr.sessions[0].ready;
  nodes = cErr.render(errProps);
  const retryBtn = nodes.find(node => node.type === 'button' && node.props.children === 'Retry map');
  assert.ok(retryBtn);
  assert.equal(retryBtn.props.disabled, true);
  retryBtn.props.onClick?.();
  nodes = cErr.render(errProps);
  assert.equal(cErr.sessions.length, 1);
  assert.match(nodes.find(node => node.props?.role === 'alert').props.className, /text-destructive/);
  assert.deepEqual(errCalls, []);
  cErr.close();
});
