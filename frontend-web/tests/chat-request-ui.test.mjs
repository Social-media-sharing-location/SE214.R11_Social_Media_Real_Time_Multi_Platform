import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as chatRequestContract from '../src/lib/chat-request-contract.ts';
import * as i18n from '../src/lib/i18n.ts';

function shim() {
  const slots = [];
  let cursor = 0;
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => {
      const i = cursor++;
      if (!(i in slots)) slots[i] = typeof initial === 'function' ? initial() : initial;
      return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }];
    },
    useCallback: callback => callback,
    useMemo: callback => callback(),
    useEffect: () => {},
  };
  return { hooks, reset: () => { cursor = 0; } };
}

const flatten = tree =>
  Array.isArray(tree)
    ? tree.flatMap(flatten)
    : tree && typeof tree === 'object'
      ? typeof tree.type === 'function'
        ? flatten(tree.type(tree.props))
        : [tree, ...flatten(tree.props?.children)]
      : [];

const textOf = node => {
  const parts = [];
  const walk = value => {
    if (typeof value === 'string' || typeof value === 'number') parts.push(String(value));
    else if (Array.isArray(value)) value.forEach(walk);
    else if (value && typeof value === 'object') walk(value.props?.children);
  };
  walk(node);
  return parts.join(' ').replace(/\s+/g, ' ').trim();
};

const jsx = (type, props, key) => ({ type, props, key });
const iconsStub = new Proxy({}, { get: (_t, icon) => `icon:${String(icon)}` });

function loadComponent(relativePath) {
  const { hooks, reset } = shim();
  const exports = {};
  runInNewContext(
    ts.transpileModule(readFileSync(new URL(relativePath, import.meta.url), 'utf8'), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX, esModuleInterop: true },
    }).outputText,
    {
      exports,
      process: { env: {} },
      require: name => {
        if (name === 'react') return hooks;
        if (name === 'react/jsx-runtime') return { jsx, jsxs: jsx, Fragment: 'fragment' };
        if (name.includes('chat-request-contract')) return chatRequestContract;
        if (name.includes('lib/i18n')) return i18n;
        if (name.includes('ui/button')) return { Button: 'button' };
        if (name.includes('ui/textarea')) return { Textarea: 'textarea' };
        if (name.includes('ui/input')) return { Input: 'input' };
        if (name.includes('lucide-react')) return iconsStub;
        return {};
      },
    },
  );
  return {
    render(fn) {
      reset();
      const tree = fn(exports);
      return { tree, nodes: flatten(tree), text: textOf(tree) };
    },
  };
}

const sampleIncoming = {
  id: 'cr-in-1',
  senderId: 'user-4',
  fanpageId: null,
  recipientId: 'user-1',
  note: 'Mình muốn hỏi quán',
  status: 'PENDING',
  conversationId: null,
  createdAt: '2026-11-28T01:00:00Z',
  respondedAt: null,
};

test('ChatRequestGate never renders [data-form="message"] in any non-active state', () => {
  const gate = loadComponent('../src/components/chat-request-gate.tsx');
  const states = [
    { kind: 'request_required', lastRejected: null, hasHistory: false },
    { kind: 'outgoing_request', request: { ...sampleIncoming, id: 'cr-out-1', senderId: 'user-1', recipientId: 'user-4' } },
    { kind: 'incoming_request', request: sampleIncoming },
    { kind: 'fanpage_revoked' },
  ];

  for (const state of states) {
    const view = gate.render(exp =>
      exp.ChatRequestGate({
        state,
        targetName: 'Người lạ',
        locale: 'vi',
        onSendRequest: async () => {},
        onAccept: async () => {},
        onReject: async () => {},
      }),
    );
    assert.equal(view.nodes.some(n => n.props?.['data-form'] === 'message'), false, `no composer for ${state.kind}`);
  }
});

test('ChatRequestGate validates note <= 500 client-side, submits trimmed note, and renders incoming Accept/Reject', async () => {
  const sentNotes = [];
  const acceptedIds = [];
  const rejectedIds = [];
  const gate = loadComponent('../src/components/chat-request-gate.tsx');
  const renderReq = (pending = false) =>
    gate.render(exp =>
      exp.ChatRequestGate({
        state: { kind: 'request_required', lastRejected: null, hasHistory: false },
        targetName: 'Người lạ',
        locale: 'vi',
        pending,
        onSendRequest: async note => { sentNotes.push(note); },
        onAccept: async () => {},
        onReject: async () => {},
      }),
    );

  let view = renderReq();
  const textarea = view.nodes.find(n => n.type === 'textarea' && n.props?.id === 'chat-request-note');
  assert.ok(textarea, 'textarea with explicit id exists');
  assert.ok(view.nodes.some(n => n.type === 'label' && n.props?.htmlFor === 'chat-request-note'), 'explicit label association');

  // > 500 chars fails client-side validation
  textarea.props.onChange({ target: { value: 'x'.repeat(501) } });
  view = renderReq();
  view.nodes.find(n => n.type === 'form').props.onSubmit({ preventDefault() {} });
  view = renderReq();
  assert.deepEqual(sentNotes, [], 'must not invoke onSendRequest when note > 500');
  assert.ok(view.nodes.some(n => n.props?.role === 'alert'), 'renders validation alert');

  // Valid trimmed note submits
  view.nodes.find(n => n.type === 'textarea').props.onChange({ target: { value: '  Xin chào  ' } });
  view = renderReq();
  await view.nodes.find(n => n.type === 'form').props.onSubmit({ preventDefault() {} });
  assert.deepEqual(sentNotes, ['Xin chào']);

  // Incoming request Accept/Reject
  const incomingGate = loadComponent('../src/components/chat-request-gate.tsx');
  const inView = incomingGate.render(exp =>
    exp.ChatRequestGate({
      state: { kind: 'incoming_request', request: sampleIncoming },
      targetName: 'Người lạ',
      locale: 'vi',
      onSendRequest: async () => {},
      onAccept: async r => { acceptedIds.push(r.id); },
      onReject: async r => { rejectedIds.push(r.id); },
    }),
  );
  inView.nodes.find(n => n.props?.['data-action'] === 'accept-chat-request').props.onClick();
  inView.nodes.find(n => n.props?.['data-action'] === 'reject-chat-request').props.onClick();
  assert.deepEqual(acceptedIds, ['cr-in-1']);
  assert.deepEqual(rejectedIds, ['cr-in-1']);
});

test('ChatRequestInbox hides senderId whenever fanpageId != null and displays Fanpage name + Official badge', () => {
  const inbox = loadComponent('../src/components/chat-request-inbox.tsx');
  const fanpageReqWithSecret = {
    id: 'cr-fp-1',
    senderId: 'secret-manager-id',
    fanpageId: 'fp-1',
    recipientId: 'user-4',
    note: 'Chào bạn từ Fanpage',
    status: 'PENDING',
    conversationId: null,
    createdAt: '2026-11-28T01:00:00Z',
    respondedAt: null,
  };
  const fanpageProfiles = {
    'fp-1': {
      id: 'fp-1',
      name: 'Sài Gòn Roastery',
      verified: true,
      officialPlaceId: 'pl-1',
      ownerId: 'secret-manager-id',
      followerCount: 10,
      category: 'cafe',
      description: null,
      avatarUrl: null,
      coverUrl: null,
      verifiedAt: null,
      createdAt: null,
    },
  };
  const view = inbox.render(exp =>
    exp.ChatRequestInbox({
      mode: 'personal',
      incoming: [fanpageReqWithSecret],
      outgoing: [],
      people: [{ id: 'secret-manager-id', name: 'Secret Manager Name', avatar: '', bio: '', location: '' }],
      fanpageProfiles,
      locale: 'vi',
      onAccept: () => {},
      onReject: () => {},
      onOpenConversation: () => {},
    }),
  );
  const serialized = JSON.stringify(view.tree);
  assert.equal(serialized.includes('secret-manager-id'), false, 'must NEVER render senderId when fanpageId != null');
  assert.equal(serialized.includes('Secret Manager Name'), false, 'must NEVER leak manager personal name');
  assert.match(view.text, /Sài Gòn Roastery/);
  assert.match(view.text, /Official Verified/);
});

test('ChatRequestInbox personal mode filters out fanpageId != null from Outgoing, locks pending buttons, and shows terminal statuses', () => {
  const inbox = loadComponent('../src/components/chat-request-inbox.tsx');
  const personalOut = { ...sampleIncoming, id: 'cr-p-out', senderId: 'user-1', recipientId: 'user-4', fanpageId: null };
  const fanpageOut = { ...sampleIncoming, id: 'cr-fp-out', senderId: 'user-1', recipientId: 'user-4', fanpageId: 'fp-1', note: 'FP leaked note' };
  const decidedAccepted = { ...sampleIncoming, id: 'cr-dec-acc', status: 'ACCEPTED', conversationId: 'dm:user-1:user-4' };
  const decidedRejected = { ...sampleIncoming, id: 'cr-dec-rej', senderId: 'user-5', status: 'REJECTED' };

  const renderInbox = (props = {}) =>
    inbox.render(exp =>
      exp.ChatRequestInbox({
        mode: 'personal',
        incoming: [sampleIncoming],
        outgoing: [personalOut, fanpageOut],
        sessionDecided: [decidedAccepted, decidedRejected],
        people: [
          { id: 'user-4', name: 'Khách B', avatar: '', bio: '', location: '' },
          { id: 'user-5', name: 'Khách C', avatar: '', bio: '', location: '' },
        ],
        fanpageProfiles: {},
        locale: 'vi',
        pendingId: 'cr-in-1',
        onAccept: () => {},
        onReject: () => {},
        onOpenConversation: () => {},
        ...props,
      }),
    );

  // Incoming tab: pending button lock + terminal statuses
  let view = renderInbox();
  const acceptBtn = view.nodes.find(n => n.props?.['data-action'] === 'accept-chat-request');
  const rejectBtn = view.nodes.find(n => n.props?.['data-action'] === 'reject-chat-request');
  assert.equal(acceptBtn?.props?.disabled, true);
  assert.equal(rejectBtn?.props?.disabled, true);
  assert.ok(view.nodes.some(n => n.props?.['data-request-status'] === 'ACCEPTED'));
  assert.ok(view.nodes.some(n => n.props?.['data-action'] === 'open-accepted-conversation'));
  assert.ok(view.nodes.some(n => n.props?.['data-request-status'] === 'REJECTED'));

  // Switch to Outgoing tab -> fanpageOut MUST be excluded
  view.nodes.find(n => n.props?.['data-subtab'] === 'outgoing').props.onClick();
  view = renderInbox();
  assert.equal(view.nodes.some(n => n.props?.['data-request-id'] === 'cr-p-out'), true);
  assert.equal(view.nodes.some(n => n.props?.['data-request-id'] === 'cr-fp-out'), false, 'personal outgoing strictly ignores fanpageId != null');
});
