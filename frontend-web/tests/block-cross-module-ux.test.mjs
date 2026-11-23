import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import * as postContract from '../src/lib/place-post-contract.ts';
import * as adapters from '../src/lib/adapters.ts';
import * as socialContract from '../src/lib/social-relationship-contract.ts';

/**
 * SE214-38 / AT-37 cross-module block UX. Both components run through a hooks/jsx
 * shim so the real render tree (not a copy of the logic) is asserted.
 */
function shim() {
  const slots = [];
  let cursor = 0;
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useCallback: callback => callback,
    useMemo: callback => callback(),
    useEffect: () => {},
  };
  return { hooks, reset: () => { cursor = 0; } };
}

/** Mirrors React's render: local function components are executed, host stubs stay as nodes. */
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
const tick = async () => { for (let i = 0; i < 16; i++) await Promise.resolve(); };
const jsx = (type, props) => ({ type, props });
const motionStub = {
  motion: new Proxy({}, { get: () => 'motion' }),
  AnimatePresence: 'animate-presence',
  useAnimationControls: () => ({ start: async () => {} }),
};
const iconsStub = new Proxy({}, { get: (_target, icon) => `icon:${String(icon)}` });
const uiStub = name => name.includes('ui/button') ? { Button: 'button' }
  : name.includes('ui/input') ? { Input: 'input' }
    : name.includes('ui/textarea') ? { Textarea: 'textarea' }
      : name.includes('ui/dialog') ? { Dialog: 'dialog', DialogContent: 'dialog-content', DialogHeader: 'dialog-header', DialogTitle: 'dialog-title', DialogDescription: 'dialog-description' }
        : name.includes('ui/popover') ? { Popover: 'popover', PopoverContent: 'popover-content', PopoverTrigger: 'popover-trigger' }
          : name.includes('ui/dropdown-menu') ? { DropdownMenu: 'dropdown', DropdownMenuTrigger: 'dropdown-trigger', DropdownMenuContent: 'dropdown-content', DropdownMenuItem: 'dropdown-item' }
            : null;

function makeRequire(hooks, social) {
  return name => hooks && name === 'react' ? hooks
    : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx, Fragment: 'fragment' }
      : name.includes('next/link') ? { default: 'link' }
        : name.includes('next/navigation') ? { useRouter: () => ({ push() {} }) }
          : name.includes('motion/react') ? motionStub
            : uiStub(name) || (name.includes('social-provider') ? { useSocial: () => social }
              : name.includes('post-card') ? { PostCard: 'post-card' }
                : name.includes('viewers') ? { MediaGrid: 'media-grid' }
                  : name.includes('relationship-actions') ? { RelationshipActions: 'relationship-actions' }
                    : name.includes('secure-media') ? { SecureImage: 'secure-image', SecureVideo: 'secure-video' }
                      : name.includes('lib/adapters') ? adapters
                        : name.includes('place-post-contract') ? postContract
                          : name.includes('social-relationship-contract') ? socialContract
                            : name.includes('lucide-react') ? iconsStub
                              : {});
}

const person = (id, name) => ({ id, name, avatar: 'share_avatar_circle.png', bio: '', location: '' });

function load(component, social) {
  const { hooks, reset } = shim();
  const exports = {};
  const file = `../src/components/${component}`;
  runInNewContext(ts.transpileModule(readFileSync(new URL(file, import.meta.url), 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX }, fileName: component,
  }).outputText, { exports, require: makeRequire(hooks, social) });
  let tree = [];
  return {
    render(element) { reset(); tree = flatten(element(exports)); return tree; },
    get nodes() { return tree; },
    find(predicate) { return tree.find(predicate); },
    alerts() { return tree.filter(node => node.props?.role === 'alert').map(textOf); },
    text() { return tree.map(textOf).join(' '); },
  };
}

const history = [{ id: 'message-1', text: 'Tin nhắn từ backend', own: false }];

function messageScreen({ blocked = [], sendMessage, messages = [] }) {
  const drafts = {};
  const social = {
    people: [person('user-1', 'Thiên Sơn'), person('user-2', 'Bạn Kiểm Thử')],
    self: person('user-1', 'Thiên Sơn'),
    conversations: { 'user-2': { id: 'conversation-1', participantId: 'user-2', unread: 0, messages } },
    blocked, messageDrafts: drafts,
    setMessageDrafts: update => { Object.assign(drafts, typeof update === 'function' ? update(drafts) : update); },
    loadProfile: async () => {},
    openConversation: async () => {}, searchPeople: async () => {}, unblockUser: async () => {},
    sendMessage,
  };
  const view = load('screens.tsx', social);
  return { ...view, open: () => view.render(exports => exports.MessagesScreen({ name: 'user-2' })) };
}

const blockedPost = permissions => ({
  id: 'post-1', authorId: 'user-2', author: 'Bạn Kiểm Thử', text: 'Bài viết từ backend', theme: 'blue',
  time: '', likes: 2,
  comments: [{ id: 'comment-1', authorId: 'user-2', author: 'Bạn Kiểm Thử', text: 'Bình luận cũ', createdAt: '2026-11-23T08:00:00Z' }],
  audience: 'Public', permissions,
});

function postCard({ post, addComment, reactToPost }) {
  const social = {
    people: [person('user-1', 'Thiên Sơn'), person('user-2', 'Bạn Kiểm Thử')], self: person('user-1', 'Thiên Sơn'),
    saved: [], friends: ['user-2'], reactToPost, addComment, setPreview: () => {}, toggleSave: async () => {},
    setToast: () => {}, deletePost: async () => {}, sharePost: async () => ({}), editPost: async () => {},
    editComment: async () => {}, deleteComment: async () => {}, reportPost: async () => {},
    loadComments: async () => {}, upgradePostVisibility: async () => {},
  };
  const view = load('post-card.tsx', social);
  return { ...view, open: () => view.render(exports => exports.PostCard({ post })) };
}

test('AC3 / AT-37: a blocked conversation keeps every prior message and refuses new ones', async () => {
  const sent = [];
  const screen = messageScreen({ blocked: ['user-2'], messages: history, sendMessage: async (id, text) => { sent.push([id, text]); } });
  screen.open();
  assert.match(screen.text(), /Tin nhắn từ backend/, 'prior chat history stays readable');
  const input = screen.find(node => node.props?.name === 'message');
  const submit = screen.find(node => node.type === 'button' && node.props?.type === 'submit');
  assert.equal(input.props.disabled, true, 'the composer is disabled while blocked');
  assert.equal(submit.props.disabled, true, 'the send button is disabled while blocked');
  assert.match(screen.text(), /Bạn đã chặn/);
  assert.ok(screen.find(node => node.props?.['data-action'] === 'unblock'), 'unblock is offered inline');
  screen.find(node => node.props?.['data-form'] === 'message').props.onSubmit({ preventDefault() {} });
  await tick();
  assert.deepEqual(sent, [], 'no message is sent while blocked');
});

test('AC3 / AT-37: a remote-side block surfaces a clear message and never clears history', async () => {
  const screen = messageScreen({
    messages: history,
    sendMessage: async () => { throw Object.assign(new Error('Bạn không thể nhắn tin: đã bị chặn'), { status: 403 }); },
  });
  screen.open();
  screen.find(node => node.props?.name === 'message').props.onChange({ target: { value: 'Xin chào' } });
  screen.open();
  screen.find(node => node.props?.['data-form'] === 'message').props.onSubmit({ preventDefault() {} });
  await tick();
  screen.open();
  assert.ok(screen.alerts().some(text => /chặn/i.test(text)), `expected a block alert, got ${JSON.stringify(screen.alerts())}`);
  assert.match(screen.text(), /Tin nhắn từ backend/, 'existing messages survive the rejected send');
});

test('AC2: PostCard honours backend permissions for reactions and comments', () => {
  const card = postCard({
    post: blockedPost({ canViewAuthor: true, canReact: false, canComment: false, canRate: false }),
    addComment: async () => {}, reactToPost: async () => {},
  });
  card.open();
  assert.equal(card.find(node => node.props?.['data-testid'] === 'post-react').props.disabled, true, 'reactions are disabled');
  assert.equal(card.find(node => node.props?.['data-testid'] === 'post-comment-trigger').props.disabled, true, 'comments are disabled');
});

test('AC3 / AT-37: a blocked comment rejection is translated and keeps existing comments', async () => {
  const card = postCard({
    post: blockedPost({ canViewAuthor: true, canReact: true, canComment: true, canRate: true }),
    addComment: async () => { throw Object.assign(new Error('Blocked'), { status: 403 }); },
    reactToPost: async () => {},
  });
  card.open();
  card.find(node => node.props?.['data-testid'] === 'post-comment-trigger').props.onClick();
  await tick(); // the dialog's comment load has to settle before another action may start
  card.open();
  card.find(node => node.props?.className === 'comment-input').props.onChange({ target: { value: 'Bình luận mới' } });
  card.open();
  card.find(node => node.props?.className === 'comment-input-wrap').props.onSubmit({ preventDefault() {} });
  await tick();
  card.open();
  assert.ok(card.alerts().some(text => /chặn/i.test(text)), `expected a block alert, got ${JSON.stringify(card.alerts())}`);
  assert.match(card.text(), /Bình luận cũ/, 'existing comments are preserved');
});
