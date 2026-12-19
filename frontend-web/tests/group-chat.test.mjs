import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as adapters from '../src/lib/adapters.ts';
import * as groupChat from '../src/lib/group-chat-contract.ts';
import * as profileContract from '../src/lib/profile-contract.ts';
import * as socialContract from '../src/lib/social-relationship-contract.ts';
import * as chatRequestContract from '../src/lib/chat-request-contract.ts';
import * as fanpageContract from '../src/lib/fanpage-contract.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as postContract from '../src/lib/place-post-contract.ts';
import * as savedContract from '../src/lib/saved-contract.ts';

const tick = async () => { for (let i = 0; i < 20; i++) await Promise.resolve(); };
const person = (id, name) => ({ id, name, avatar: 'share_avatar_circle.png', bio: '', location: '' });
const flatten = tree => Array.isArray(tree) ? tree.flatMap(flatten)
  : tree && typeof tree === 'object'
    ? typeof tree.type === 'function' ? flatten(tree.type(tree.props)) : [tree, ...flatten(tree.props?.children)]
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
const jsx = (type, props) => ({ type, props });
const iconsStub = new Proxy({}, { get: (_target, icon) => `icon:${String(icon)}` });
const motionStub = { motion: new Proxy({}, { get: () => 'motion' }), useAnimationControls: () => ({ start: async () => {} }) };
const uiStub = name => name.includes('ui/button') ? { Button: 'button' }
  : name.includes('ui/input') ? { Input: 'input' }
    : name.includes('ui/textarea') ? { Textarea: 'textarea' }
      : name.includes('ui/dialog') ? { Dialog: 'dialog', DialogContent: 'dialog-content', DialogHeader: 'dialog-header', DialogTitle: 'dialog-title', DialogDescription: 'dialog-description' }
        : null;

function loadScreen(social, pushes) {
  const slots = [];
  let cursor = 0;
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = typeof initial === 'function' ? initial() : initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useCallback: callback => callback,
    useMemo: callback => callback(),
    useEffect: () => {},
  };
  const exports = {};
  const require = name => name === 'react' ? hooks
    : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx, Fragment: 'fragment' }
      : name.includes('next/link') ? { default: 'link' }
        : name.includes('next/navigation') ? { useRouter: () => ({ push: value => pushes.push(value) }) }
          : name.includes('motion/react') ? motionStub
            : uiStub(name) || (name.includes('social-provider') ? { useSocial: () => social }
              : name.includes('post-card') ? { PostCard: 'post-card' }
                : name.includes('viewers') ? { MediaGrid: 'media-grid' }
                  : name.includes('relationship-actions') ? { RelationshipActions: 'relationship-actions' }
                    : name.includes('lib/adapters') ? adapters
                      : name.includes('chat-request-contract') ? chatRequestContract
                      : name.includes('chat-request-') ? { ChatRequestInbox: 'chat-request-inbox', ChatRequestGate: 'chat-request-gate' }
                      : name.includes('fanpage-contract') ? fanpageContract
                      : name.includes('lib/i18n') ? i18n
                      : name.includes('saved-contract') ? savedContract
                      : name.includes('place-post-contract') ? postContract
                      : name.includes('place-contract') ? placeContract
                      : name.includes('group-chat-contract') ? groupChat
                        : name.includes('profile-contract') ? profileContract
                          : name.includes('social-relationship-contract') ? socialContract
                            : name.includes('lucide-react') ? iconsStub
                              : {});
  runInNewContext(ts.transpileModule(readFileSync(new URL('../src/components/screens.tsx', import.meta.url), 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX }, fileName: 'screens.tsx',
  }).outputText, { exports, require, setTimeout, clearTimeout, URL, URLSearchParams });
  let tree = [];
  return {
    render(element) { cursor = 0; tree = flatten(element(exports)); return tree; },
    find(predicate) { return tree.find(predicate); },
    list(predicate) { return tree.filter(predicate); },
    text() { return tree.map(textOf).join(' '); },
  };
}

test('group chat contract: key helpers and member/name boundaries', () => {
  assert.equal(groupChat.groupConversationKey('g1'), 'group-g1');
  assert.equal(groupChat.isGroupConversationKey('group-g1'), true);
  assert.equal(groupChat.isGroupConversationKey('user-2'), false);
  assert.equal(groupChat.groupConversationId('group-g1'), 'g1');

  assert.match(groupChat.validateGroupDraft('   ', ['u2', 'u3']), /Nhập tên nhóm/);
  assert.match(groupChat.validateGroupDraft('x'.repeat(101), ['u2', 'u3']), /100 ký tự/);
  assert.equal(groupChat.validateGroupDraft('x'.repeat(100), ['u2', 'u3']), null);
  assert.match(groupChat.validateGroupDraft('Team', []), /ít nhất 2/);
  assert.match(groupChat.validateGroupDraft('Team', ['u2']), /ít nhất 2/);
  assert.equal(groupChat.validateGroupDraft('Team', ['u2', 'u3']), null);
  const maxFriends = Array.from({ length: 99 }, (_, i) => `u${i}`);
  assert.equal(groupChat.validateGroupDraft('Team', maxFriends), null, 'creator + 99 friends = 100 members');
  assert.match(groupChat.validateGroupDraft('Team', [...maxFriends, 'extra']), /tối đa 100/);
});

function groupSocial(overrides = {}) {
  const drafts = {};
  const calls = { createGroupConversation: [], leaveGroupConversation: [], sendMessage: [], openConversation: [] };
  const people = [person('user-1', 'Thiên Sơn'), person('user-2', 'Bạn Kiểm Thử'), person('user-3', 'Người Bạn'), person('user-4', 'Không Phải Bạn')];
  const social = {
    people, self: people[0], friends: ['user-2', 'user-3'],
    blocked: [],
    conversations: {
      'group-g1': {
        id: 'g1', type: 'GROUP', name: 'Team Demo', ownerId: 'user-1',
        participantIds: ['user-1', 'user-2', 'user-3'], unread: 0,
        messages: [{ id: 'm1', conversationId: 'g1', senderId: 'user-2', text: 'Xin chào nhóm', own: false, sentAt: '2026-12-19T08:00:00Z' }],
      },
      'user-3': { id: 'c1', type: 'PRIVATE', participantId: 'user-3', unread: 0, messages: [] },
    },
    messageDrafts: drafts,
    setMessageDrafts: update => { Object.assign(drafts, typeof update === 'function' ? update(drafts) : update); },
    loadProfile: async () => {},
    openConversation: async key => { calls.openConversation.push(key); },
    searchPeople: async () => {}, unblockUser: async () => {},
    createGroupConversation: async (name, ids) => { calls.createGroupConversation.push([name, [...ids]]); return 'group-g2'; },
    leaveGroupConversation: async key => { calls.leaveGroupConversation.push(key); },
    sendMessage: async (key, text) => { calls.sendMessage.push([key, text]); },
    ...overrides,
  };
  return { social, calls, drafts };
}

test('group thread renders group name, member count, sender name and stays open when a member is blocked', async () => {
  const { social } = groupSocial({ blocked: ['user-2'] });
  const screen = loadScreen(social, []);
  screen.render(exports => exports.MessagesScreen({ name: 'group-g1' }));
  assert.match(screen.text(), /Team Demo/);
  assert.match(screen.text(), /3 thành viên/);
  assert.match(screen.text(), /Xin chào nhóm/);
  assert.match(screen.text(), /Bạn Kiểm Thử/);
  assert.equal(screen.find(node => node.props?.name === 'message').props.disabled, false, 'the backend decides about blocks; the group thread itself is not locked');
  assert.ok(screen.find(node => node.props?.['data-action'] === 'leave-group'));
  const groupLink = screen.find(node => node.props?.href === '/messages/group-g1');
  assert.ok(groupLink, 'group appears in the conversation list under its group key');
  assert.match(textOf(groupLink), /Team Demo/);
});

test('group thread sends messages through the group key', async () => {
  const { social, calls } = groupSocial();
  const screen = loadScreen(social, []);
  screen.render(exports => exports.MessagesScreen({ name: 'group-g1' }));
  screen.find(node => node.props?.name === 'message').props.onChange({ target: { value: 'Chào cả nhóm' } });
  screen.render(exports => exports.MessagesScreen({ name: 'group-g1' }));
  screen.find(node => node.props?.['data-form'] === 'message').props.onSubmit({ preventDefault() {} });
  await tick();
  assert.deepEqual(calls.sendMessage, [['group-g1', 'Chào cả nhóm']]);
});

test('new group dialog offers only friends, requires a name and 2 friends, then creates and navigates', async () => {
  const { social, calls } = groupSocial();
  const pushes = [];
  const screen = loadScreen(social, pushes);
  screen.render(exports => exports.MessagesScreen({ name: '' }));
  screen.find(node => node.props?.['data-action'] === 'new-group').props.onClick();
  screen.render(exports => exports.MessagesScreen({ name: '' }));

  const memberChoices = screen.list(node => String(node.props?.className || '').includes('group-member-choice'));
  assert.deepEqual(memberChoices.map(textOf), ['Bạn Kiểm Thử', 'Người Bạn'], 'only friends are offered; non-friends are excluded');
  assert.equal(screen.find(node => node.props?.['data-action'] === 'create-group').props.disabled, true);

  screen.find(node => node.props?.name === 'group-name').props.onChange({ target: { value: '  Team Mới  ' } });
  screen.render(exports => exports.MessagesScreen({ name: '' }));
  assert.equal(screen.find(node => node.props?.['data-action'] === 'create-group').props.disabled, true, 'still needs 2 friends');

  const checkboxes = screen.list(node => node.type === 'input' && node.props?.type === 'checkbox');
  assert.equal(checkboxes.length, 2);
  checkboxes[0].props.onChange();
  screen.render(exports => exports.MessagesScreen({ name: '' }));
  assert.equal(screen.find(node => node.props?.['data-action'] === 'create-group').props.disabled, true, 'one friend is not enough');
  screen.list(node => node.type === 'input' && node.props?.type === 'checkbox')[1].props.onChange();
  screen.render(exports => exports.MessagesScreen({ name: '' }));
  const createButton = screen.find(node => node.props?.['data-action'] === 'create-group');
  assert.equal(createButton.props.disabled, false);

  createButton.props.onClick();
  await tick();
  assert.deepEqual(calls.createGroupConversation, [['Team Mới', ['user-2', 'user-3']]]);
  assert.deepEqual(pushes, ['/messages/group-g2']);
});

test('leaving a group calls the provider and returns to the conversation list', async () => {
  const { social, calls } = groupSocial();
  const pushes = [];
  const screen = loadScreen(social, pushes);
  screen.render(exports => exports.MessagesScreen({ name: 'group-g1' }));
  screen.find(node => node.props?.['data-action'] === 'leave-group').props.onClick();
  await tick();
  assert.deepEqual(calls.leaveGroupConversation, [], 'leaving needs a confirmation');
  screen.render(exports => exports.MessagesScreen({ name: 'group-g1' }));
  screen.find(node => node.props?.['data-action'] === 'confirm-leave-group').props.onClick();
  await tick();
  assert.deepEqual(calls.leaveGroupConversation, ['group-g1']);
  assert.deepEqual(pushes, ['/messages']);
});
