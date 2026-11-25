import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import { ApiError, SessionChangedError } from '../src/lib/api-client.ts';
import * as adapters from '../src/lib/adapters.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as postContract from '../src/lib/place-post-contract.ts';

function renderPostCard({ post, locale = 'vi', openComments = false }) {
  const slots = [], effects = [];
  let cursor = 0, nodes = [];
  let focusedPlace = null;
  const hooks = {
    useRef: initial => { const i = cursor++; return slots[i] ??= { current: initial }; },
    useState: initial => { const i = cursor++; if (!(i in slots)) slots[i] = typeof initial === 'function' ? initial() : initial; return [slots[i], value => { slots[i] = typeof value === 'function' ? value(slots[i]) : value; }]; },
    useEffect: (callback, deps) => {
      const i = cursor++, old = slots[i];
      if (!old || !deps || deps.some((value, index) => !Object.is(value, old.deps?.[index]))) {
        slots[i] = { deps, cleanup: old?.cleanup };
        effects.push(() => { slots[i].cleanup?.(); slots[i].cleanup = callback(); });
      }
    },
  };
  const social = {
    people: [{ id: 'user-1', name: 'Nguyễn Thiên Sơn', avatar: 'a.png', bio: '', location: '' }],
    self: { id: 'viewer-1', name: 'Viewer', avatar: 'v.png', bio: '', location: '' },
    locale, setLocale() {},
    reactToPost: async () => {}, setPreview: () => {}, saved: [], toggleSave: async () => {},
    setToast() {}, deletePost: async () => {}, friends: [],
    sharePost: async () => {}, editPost: async () => {}, editComment: async () => {}, deleteComment: async () => {},
    reportPost: async () => {}, addComment: async () => {}, loadComments: async () => {},
    upgradePostVisibility: async () => {},
  };
  const exports = {}, jsx = (type, props) => ({ type, props });
  const fallback = new Proxy({}, { get: (_target, name) => String(name) });
  runInNewContext(ts.transpileModule(readFileSync(new URL('../src/components/post-card.tsx', import.meta.url), 'utf8'),
    { compilerOptions: { module: ts.ModuleKind.CommonJS, jsx: ts.JsxEmit.ReactJSX } }).outputText, {
    exports, Error, URL, setTimeout, clearTimeout, AbortController,
    window: { crypto: { randomUUID: () => 'key-1' }, location: { origin: 'http://localhost' } },
    navigator: { clipboard: { writeText: async () => {} } },
    require: name => name === 'react' ? hooks
      : name === 'react/jsx-runtime' ? { jsx, jsxs: jsx, Fragment: 'fragment' }
      : name === 'next/link' ? { default: 'a' }
      : name.includes('motion/react') ? { motion: new Proxy({}, { get: () => 'motion' }), AnimatePresence: 'animate-presence' }
      : name.includes('lucide-react') ? new Proxy({}, { get: (_t, icon) => `icon:${String(icon)}` })
      : name.includes('api-client') ? { ApiError, SessionChangedError }
      : name.includes('ui/dropdown-menu') ? {
        DropdownMenu: 'dropdown',
        DropdownMenuTrigger: 'dropdown-trigger',
        DropdownMenuContent: 'dropdown-content',
        DropdownMenuItem: 'dropdown-item',
      }
      : name.includes('ui/dialog') ? {
        Dialog: 'dialog',
        DialogContent: 'dialog-content',
        DialogDescription: 'dialog-description',
        DialogHeader: 'dialog-header',
        DialogTitle: 'dialog-title',
      }
      : name.includes('ui/popover') ? { Popover: 'popover', PopoverContent: 'popover-content', PopoverTrigger: 'popover-trigger' }
      : name.includes('ui/') ? new Proxy({}, { get: (_t, k) => `ui:${String(k)}` })
      : name.includes('social-provider') ? { useSocial: () => social }
      : name.includes('app-shell') ? { useSpatialFocus: () => ({ activePlaceId: focusedPlace, setActivePlaceId: id => { focusedPlace = id; } }) }
      : name.includes('secure-media') ? { SecureImage: 'secure-image', SecureVideo: 'secure-video' }
      : name.includes('lib/adapters') ? adapters
      : name.includes('lib/i18n') ? i18n
      : name.includes('place-post-contract') ? postContract
      : fallback,
  });
  function flatten(tree) { return Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : []; }
  const render = () => {
    cursor = 0;
    nodes = flatten(exports.PostCard({ post }));
    for (const run of effects.splice(0)) run();
    return nodes;
  };
  render();
  if (openComments) {
    const btn = nodes.find(n => n.props?.['data-testid'] === 'post-comment-trigger');
    btn?.props?.onClick?.();
    render();
  }
  return { nodes, getFocusedPlace: () => focusedPlace };
}

const sampleReview = {
  id: 'post-rev-1', authorId: 'viewer-1', author: 'Viewer', text: 'Quán cà phê cực chill', theme: 'blue', time: 'vừa xong',
  likes: 5, comments: [], audience: 'Public', own: true, postType: 'REVIEW', placeId: 'place-1',
  publishStatus: 'PUBLISHED', version: 1, authorScore: 5, location: 'Cà phê Góc Sân',
};

const sampleShare = {
  id: 'post-shr-1', authorId: 'viewer-1', author: 'Viewer', text: 'Góc nắng chiều', theme: 'yellow', time: 'vừa xong',
  likes: 3, comments: [], audience: 'Public', own: true, postType: 'SHARE', placeId: 'place-1',
  publishStatus: 'PUBLISHED', version: 1, location: 'Cà phê Góc Sân',
};

test('REVIEW post renders SVG score ring gauge without legacy pastel theme classes', () => {
  const { nodes } = renderPostCard({ post: sampleReview });
  const article = nodes.find(n => n.type === 'article' && n.props?.id === 'postpost-rev-1');
  assert.ok(article, 'article rendered with #post<id>');
  assert.doesNotMatch(String(article.props.className ?? ''), /post-theme-blue|post-theme-yellow/);
  const ring = nodes.find(n => n.props?.['data-testid'] === 'review-score-ring');
  assert.ok(ring, 'REVIEW card renders circular SVG review-score-ring');
});

test('SHARE post omits review-score-ring and renders SHARE Bento variant', () => {
  const { nodes } = renderPostCard({ post: sampleShare });
  assert.equal(nodes.find(n => n.props?.['data-testid'] === 'review-score-ring'), undefined);
  assert.ok(nodes.some(n => n.props?.['data-post-variant'] === 'SHARE'));
});

test('Menu actions expose data-menu-action attributes and switch cleanly between VI and EN', () => {
  const vi = renderPostCard({ post: sampleReview, locale: 'vi' }).nodes.filter(n => n.type === 'dropdown-item');
  assert.equal(vi.find(n => n.props?.['data-menu-action'] === 'save')?.props?.children, 'Lưu bài viết');
  assert.equal(vi.find(n => n.props?.['data-menu-action'] === 'delete')?.props?.children, 'Xóa bài viết');

  const en = renderPostCard({ post: sampleReview, locale: 'en' }).nodes.filter(n => n.type === 'dropdown-item');
  assert.equal(en.find(n => n.props?.['data-menu-action'] === 'save')?.props?.children, 'Save Post');
  assert.equal(en.find(n => n.props?.['data-menu-action'] === 'delete')?.props?.children, 'Delete Post');
});

test('Comments dialog uses comment-side-sheet class while keeping comment-dialog and comment-sort testids', () => {
  const { nodes } = renderPostCard({ post: sampleReview, openComments: true });
  const dialog = nodes.find(n => n.props?.['data-testid'] === 'comment-dialog');
  assert.ok(dialog, 'comment-dialog rendered');
  assert.match(String(dialog.props?.className ?? ''), /\bcomment-side-sheet\b/);
  assert.ok(nodes.some(n => n.props?.['data-testid'] === 'comment-sort'));
});

test('Mixed [video, image] post preserves original media indices for layoutId without collisions', () => {
  const mixed = {
    ...sampleShare,
    id: 'post-mixed',
    media: [
      { type: 'video', url: '/api/media/v1/content/clip.mp4', name: 'clip.mp4' },
      { type: 'image', url: '/api/media/i1/content/pic.jpg', name: 'pic.jpg' },
    ],
  };
  const { nodes } = renderPostCard({ post: mixed });
  const imgBtn = nodes.find(n => n.props?.className?.includes?.('post-photo-thumbnail'));
  assert.equal(imgBtn?.props?.layoutId, 'post-post-mixed-1', 'image uses original post.media index 1, not filtered index 0');
  const videoNode = nodes.find(n => n.props?.layoutId === 'post-post-mixed-0');
  assert.ok(videoNode, 'video keeps original post.media index 0');
});
