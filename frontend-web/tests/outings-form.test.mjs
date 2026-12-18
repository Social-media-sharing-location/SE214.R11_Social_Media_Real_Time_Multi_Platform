import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import ts from 'typescript';
import * as outingsContract from '../src/lib/outings-contract.ts';
import * as placeFilterContract from '../src/lib/place-filter-contract.ts';

const areas = [
  { id: 'hcm-quan-1', name: 'Quận 1', city: 'TP.HCM' },
  { id: 'hcm-thu-duc', name: 'TP. Thủ Đức', city: 'TP.HCM' },
];
const legacyCriteria = {
  purpose: 'chill', area: 'Quận 1 cũ', scheduledAt: '2099-01-01T12:00:00Z',
  expectedSize: 2, budgetPerPerson: null, requireCapacity: true, requireWheelchair: true,
};

const jsx = (type, props) => ({ type, props });
const flatten = tree => {
  if (Array.isArray(tree)) return tree.flatMap(flatten);
  if (!tree || typeof tree !== 'object') return [];
  if (typeof tree.type === 'function') return flatten(tree.type(tree.props));
  return [tree, ...flatten(tree.props?.children)];
};
const textOf = tree => {
  if (Array.isArray(tree)) return tree.map(textOf).join('');
  if (typeof tree === 'string') return tree;
  return tree?.props ? textOf(tree.props.children) : '';
};

function mount(form, requestAreas = async () => areas) {
  const slots = [];
  const effects = [];
  const requests = [];
  const writes = [];
  let cursor = 0;
  const hooks = {
    useRef: value => (slots[cursor++] ??= { current: value }),
    useState(value) {
      const index = cursor++;
      if (!(index in slots)) slots[index] = typeof value === 'function' ? value() : value;
      return [slots[index], next => { slots[index] = typeof next === 'function' ? next(slots[index]) : next; }];
    },
    useEffect(run, deps) {
      const index = cursor++;
      const previous = slots[index];
      if (!previous || deps.some((dep, i) => !Object.is(dep, previous.deps[i]))) {
        effects.push(() => {
          previous?.cleanup?.();
          slots[index] = { deps, cleanup: run() };
        });
      }
    },
    useId: () => `field-${cursor++}`,
  };
  const modules = new Map();
  function load(name) {
    if (modules.has(name)) return modules.get(name);
    const exports = {};
    const source = readFileSync(new URL(`../src/components/outings/${name}`, import.meta.url), 'utf8');
    runInNewContext(ts.transpileModule(source, {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX },
    }).outputText, {
      exports, AbortController, AbortSignal, Error,
      FormData: function (data) { return data; },
      require(path) {
        if (path === 'react') return hooks;
        if (path === 'react/jsx-runtime') return { jsx, jsxs: jsx };
        if (path === 'next/navigation') return { useRouter: () => ({ push() {} }) };
        if (path === '@/components/social-provider') {
          return { useSocial: () => ({ session: { accountId: 'owner' }, people: [{ id: 'friend', name: 'Bạn A' }], friends: ['friend'] }) };
        }
        if (path === '@/lib/api-client') {
          return { api: { request: async (...args) => { requests.push(args); return requestAreas(); } } };
        }
        if (path === '@/lib/outings-contract') return outingsContract;
        if (path === '@/lib/place-filter-contract') return placeFilterContract;
        if (path === '@/lib/outings-api') {
          return { outingsApi: {
            list: async () => [],
            create: async (_invitees, criteria) => { writes.push(criteria); return { id: 'outing' }; },
            openRound: async (_id, { criteria }) => { writes.push(criteria); },
          } };
        }
        if (path === './outing-shared') return { LoadingPanel: 'LoadingPanel' };
        if (path === './outing-criteria') return load('outing-criteria.tsx');
        return new Proxy({}, { get: (_, key) => String(key) });
      },
    });
    modules.set(name, exports);
    return exports;
  }
  return {
    requests, writes,
    render() {
      cursor = 0;
      const tree = form === 'create'
        ? load('outing-hub.tsx').OutingHub()
        : load('outing-round-form.tsx').OutingRoundForm({
          outing: { id: 'outing', criteria: legacyCriteria, joinedCount: 2, round: { number: 1 } },
          busy: false, mutate: action => action(),
        });
      const nodes = flatten(tree);
      effects.splice(0).forEach(run => run());
      return nodes;
    },
    summary: () => load('outing-criteria.tsx').CriteriaSummary({ criteria: legacyCriteria }),
  };
}

const find = (nodes, type, props = {}) => nodes.find(node =>
  node.type === type && Object.entries(props).every(([key, value]) => node.props[key] === value));
const settle = () => new Promise(resolve => setImmediate(resolve));
const areaSelect = nodes => find(nodes, 'select', { name: 'area' });
const submitButton = nodes => find(nodes, 'button', { type: 'submit' });

function expandRound(nodes) {
  nodes.find(node => node.type === 'button' && textOf(node) === 'Xem tiêu chí và chọn luật').props.onClick();
}

function submit(nodes, area) {
  const data = new FormData();
  data.set('purpose', 'chill');
  data.set('scheduledAt', legacyCriteria.scheduledAt);
  data.set('expectedSize', '2');
  // Even stale form fields must not reintroduce the old constraints.
  data.set('requireCapacity', 'on');
  data.set('requireWheelchair', 'on');
  if (area !== undefined) data.set('area', area);
  return find(nodes, 'form').props.onSubmit({ preventDefault() {}, currentTarget: data });
}

test('AC1: both outing forms offer area names from GET /api/areas', async () => {
  for (const form of ['create', 'round']) {
    const view = mount(form);
    const initial = view.render();
    if (form === 'round') expandRound(initial);
    view.render();
    await settle();
    const nodes = view.render();
    assert.equal(find(nodes, 'input', { name: 'area' }), undefined);
    const select = areaSelect(nodes);
    assert.ok(select?.props.required);
    assert.ok(select.props.id);
    assert.match(textOf(find(nodes, 'label', { htmlFor: select.props.id })), /Khu vực/u);
    const options = flatten(select).filter(node => node.type === 'option');
    assert.deepEqual(options.filter(node => areas.some(area => area.name === node.props.value))
      .map(node => [node.props.value, textOf(node)]), areas.map(area => [area.name, area.name]));
    assert.equal(view.requests[0][0], '/api/areas');
  }
});

test('AC2: forms and summary omit mandatory conditions and both write paths send false', async () => {
  for (const form of ['create', 'round']) {
    const view = mount(form);
    const initial = view.render();
    if (form === 'round') expandRound(initial);
    else find(initial, 'input', { type: 'checkbox' }).props.onChange({ target: { checked: true } });
    view.render();
    await settle();
    let nodes = view.render();
    areaSelect(nodes).props.onChange({ target: { value: areas[0].name } });
    nodes = view.render();
    assert.ok(!nodes.some(node => node.type === 'legend' && textOf(node) === 'Điều kiện bắt buộc'));
    assert.doesNotMatch(textOf(view.summary()), /Điều kiện bắt buộc|Sức chứa|Lối vào xe lăn/u);
    assert.equal(find(nodes, 'input', { name: 'requireCapacity' }), undefined);
    assert.equal(find(nodes, 'input', { name: 'requireWheelchair' }), undefined);
    await submit(nodes, areas[0].name);
    assert.equal(view.writes[0]?.area, areas[0].name);
    assert.equal(view.writes[0]?.requireCapacity, false);
    assert.equal(view.writes[0]?.requireWheelchair, false);
  }
});

test('AC3: the saved Quận 1 cũ area stays visible and preselected in the new round', async () => {
  const view = mount('round');
  assert.match(textOf(view.summary()), /Quận 1 cũ/u);
  expandRound(view.render());
  view.render();
  await settle();
  const nodes = view.render();
  const select = areaSelect(nodes);
  assert.equal(select?.props.value ?? select?.props.defaultValue, legacyCriteria.area);
  assert.equal(flatten(select).filter(node => node.type === 'option' && node.props.value === legacyCriteria.area).length, 1);
  await submit(nodes, legacyCriteria.area);
  assert.equal(view.writes[0]?.area, legacyCriteria.area);
});

test('AC4: area failure and empty results block submission until retry loads options', async () => {
  let attempt = 0;
  const view = mount('create', async () => {
    attempt++;
    if (attempt === 1) throw new Error('Unavailable');
    return attempt === 2 ? [] : areas;
  });
  const initial = view.render();
  find(initial, 'input', { type: 'checkbox' }).props.onChange({ target: { checked: true } });
  assert.equal(areaSelect(initial)?.props.disabled, true);
  assert.match(textOf(areaSelect(initial)), /Đang tải khu vực/u);
  for (let i = 0; i < 2; i++) {
    await settle();
    const nodes = view.render();
    assert.ok(nodes.some(node => node.props.role === 'alert' && /khu vực/u.test(textOf(node))));
    assert.equal(submitButton(nodes).props.disabled, true);
    await submit(nodes);
    assert.equal(view.writes.length, 0);
    const retry = nodes.find(node => node.type === 'button' && textOf(node) === 'Thử lại');
    assert.equal(retry?.props.type, 'button');
    retry.props.onClick();
    assert.equal(areaSelect(view.render()).props.disabled, true);
  }
  await settle();
  const nodes = view.render();
  assert.equal(areaSelect(nodes).props.disabled, false);
  await submit(nodes);
  assert.equal(view.writes.length, 0);
  areaSelect(nodes).props.onChange({ target: { value: areas[1].name } });
  const selected = view.render();
  assert.equal(submitButton(selected).props.disabled, false);
  await submit(selected, areas[1].name);
  assert.equal(view.writes[0]?.area, areas[1].name);
  assert.equal(view.requests.length, 3);
});
