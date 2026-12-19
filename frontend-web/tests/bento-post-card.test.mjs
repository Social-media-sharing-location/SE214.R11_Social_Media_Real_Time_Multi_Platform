import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';
import { test } from 'node:test';
import ts from 'typescript';
import { ApiError, SessionChangedError } from '../src/lib/api-client.ts';
import * as adapters from '../src/lib/adapters.ts';
import * as i18n from '../src/lib/i18n.ts';
import * as placeContract from '../src/lib/place-contract.ts';
import * as postContract from '../src/lib/place-post-contract.ts';
import * as savedContract from '../src/lib/saved-contract.ts';

function renderPostCard({ post, locale = 'vi', openComments = false, placesById = {}, inFeed = false, people }) {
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
    people: people ?? [{ id: 'user-1', name: 'Nguyễn Thiên Sơn', avatar: 'a.png', bio: '', location: '' }],
    self: { id: 'viewer-1', name: 'Viewer', avatar: 'v.png', bio: '', location: '' },
    placesById,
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
      : name.includes('review-community-rating') ? { ReviewCommunityRating: 'review-community-rating' }
      : name.includes('fanpage-review-replies') ? { FanpageRepliesList: 'fanpage-replies-list' }
      : name.includes('deep-review-section') ? { DeepReviewSection: 'deep-review-section' }
      : name.includes('lib/adapters') ? adapters
      : name.includes('lib/i18n') ? i18n
      : name.includes('place-contract') ? placeContract
      : name.includes('place-post-contract') ? postContract
      : name.includes('saved-contract') ? savedContract
      : fallback,
  });
  function flatten(tree) { return Array.isArray(tree) ? tree.flatMap(flatten) : tree && typeof tree === 'object' ? [tree, ...flatten(tree.props?.children)] : []; }
  const render = () => {
    cursor = 0;
    nodes = flatten(exports.PostCard({ post, inFeed }));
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

test('feed reason labels are localized and an unresolved author ID stays out of visible text', () => {
  const authorId = '72f613ab-4431-46f3-9913-49fcc38eaaed';
  const dto = { id: sampleReview.id, authorId, review: { authorScore: 5 }, feedReason: 'DISCOVER' };
  const post = adapters.toPost(dto, [], 'viewer-1');
  const label = nodes => nodes.find(n => n.props?.['data-testid'] === 'feed-reason')?.props?.children;
  for (const [locale, discover, friend, liked] of [
    ['vi', 'Từ cộng đồng', 'Bạn bè đánh giá 5★', 'Bạn bè đã thích'],
    ['en', 'From the community', 'Rated 5★ by a friend', 'Liked by a friend'],
  ]) {
    const { nodes } = renderPostCard({ post, locale, inFeed: true });
    assert.equal(label(nodes), discover);
    assert.equal(label(renderPostCard({ post: { ...post, feedReason: 'FRIEND_RATED' }, locale, inFeed: true }).nodes), friend);
    assert.equal(label(renderPostCard({ post: { ...post, feedReason: 'FRIEND_LIKED' }, locale, inFeed: true }).nodes), liked);
    assert.ok(nodes.some(n => n.props?.className?.includes?.('author-name') && n.props.children !== authorId));
  }
  assert.equal(label(renderPostCard({ post }).nodes), undefined);
  assert.equal(label(renderPostCard({ post: { ...post, feedReason: 'UNKNOWN' }, inFeed: true }).nodes), undefined);
  assert.equal(label(renderPostCard({ post: { ...post, feedReason: undefined }, inFeed: true }).nodes), undefined);

  const people = [adapters.toPerson({ id: authorId, fullName: 'Lan', avatarUrl: '/lan.png' })];
  const { nodes } = renderPostCard({ post: adapters.toPost(dto, people, 'viewer-1'), people, inFeed: true });
  assert.ok(nodes.some(n => n.props?.className?.includes?.('author-name') && n.props.children === 'Lan'));
  assert.ok(nodes.some(n => n.type === 'img' && n.props?.src === '/lan.png'));
});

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

test('SE214-51: own published SHARE/REVIEW exposes typed edit with remaining count, respects 2-edit cap and closure rules, and mounts ReviewCommunityRating', () => {
  const activePlaces = { 'place-1': { id: 'place-1', name: 'Góc Sân', primaryCategoryId: 'cafe', secondaryCategoryIds: [], businessStatus: 'ACTIVE', recordStatus: 'ACTIVE', location: { address: 'A', latitude: null, longitude: null } } };
  const tempPlaces = { 'place-1': { ...activePlaces['place-1'], businessStatus: 'TEMPORARILY_CLOSED' } };
  const permPlaces = { 'place-1': { ...activePlaces['place-1'], businessStatus: 'PERMANENTLY_CLOSED' } };

  const activeReview = renderPostCard({ post: { ...sampleReview, editCount: 0 }, placesById: activePlaces });
  const editItem = activeReview.nodes.find(n => n.type === 'dropdown-item' && n.props?.['data-menu-action'] === 'edit');
  assert.ok(editItem, 'own published REVIEW shows edit menu item');
  assert.equal(Boolean(editItem.props.disabled), false);
  assert.match(JSON.stringify(editItem.props.children), /2\/2/);
  assert.ok(activeReview.nodes.some(n => n.type === 'review-community-rating'), 'published REVIEW mounts ReviewCommunityRating');

  const exhaustedReview = renderPostCard({ post: { ...sampleReview, editCount: 2 }, placesById: activePlaces });
  const exhaustedEdit = exhaustedReview.nodes.find(n => n.type === 'dropdown-item' && n.props?.['data-menu-action'] === 'edit');
  assert.equal(exhaustedEdit?.props?.disabled, true, 'edit disabled at 2/2 edits');

  const tempReview = renderPostCard({ post: { ...sampleReview, editCount: 0 }, placesById: tempPlaces });
  assert.equal(tempReview.nodes.find(n => n.type === 'dropdown-item' && n.props?.['data-menu-action'] === 'edit')?.props?.disabled, true, 'REVIEW edit disabled on TEMPORARILY_CLOSED');

  const tempShare = renderPostCard({ post: { ...sampleShare, editCount: 0 }, placesById: tempPlaces });
  assert.equal(Boolean(tempShare.nodes.find(n => n.type === 'dropdown-item' && n.props?.['data-menu-action'] === 'edit')?.props?.disabled), false, 'SHARE edit stays enabled on TEMPORARILY_CLOSED');

  const permShare = renderPostCard({ post: { ...sampleShare, editCount: 0 }, placesById: permPlaces });
  assert.equal(permShare.nodes.find(n => n.type === 'dropdown-item' && n.props?.['data-menu-action'] === 'edit')?.props?.disabled, true, 'SHARE edit disabled on PERMANENTLY_CLOSED');
  const banner = permShare.nodes.find(n => n.props?.['data-testid'] === 'post-closure-banner');
  assert.ok(banner, 'PERMANENTLY_CLOSED post renders post-closure-banner');
  assert.equal(banner.props.role, 'status');
  assert.equal(banner.props['data-closure-status'], 'PERMANENTLY_CLOSED');
});

test('SE214-43 Task 13: PostCard renders FanpageRepliesList on published REVIEW cards with replies and omits on empty/SHARE', () => {
  const sampleReply = {
    id: 'rep-1',
    reviewId: 'post-rev-1',
    placeId: 'place-1',
    fanpageId: 'pg-1',
    fanpageName: 'Góc Sân Official',
    official: true,
    content: 'Thanks for your review!',
    createdAt: '2026-11-28T08:00:00.000Z',
    updatedAt: '2026-11-28T08:00:00.000Z',
  };

  const reviewWithReplies = renderPostCard({
    post: { ...sampleReview, fanpageReplies: [sampleReply] },
    locale: 'en',
  });
  const repliesNode = reviewWithReplies.nodes.find(n => n.type === 'fanpage-replies-list');
  assert.ok(repliesNode, 'Published REVIEW with replies renders FanpageRepliesList');
  assert.equal(repliesNode.props.replies.length, 1);
  assert.equal(repliesNode.props.locale, 'en');

  const reviewWithoutReplies = renderPostCard({
    post: { ...sampleReview, fanpageReplies: [] },
  });
  assert.equal(reviewWithoutReplies.nodes.some(n => n.type === 'fanpage-replies-list'), false);

  const shareWithReplies = renderPostCard({
    post: { ...sampleShare, fanpageReplies: [sampleReply] },
  });
  assert.equal(shareWithReplies.nodes.some(n => n.type === 'fanpage-replies-list'), false);
});

test('A-11 / C-13 / B-02: PostCard caps gallery at 4 tiles with +N badge, renders Fanpage pageId identity, and does not flash Report when closed', () => {
  const sixPhotos = Array.from({ length: 6 }, (_, i) => ({
    type: 'image',
    url: `/api/media/img-${i}/content/photo-${i}.jpg`,
    name: `photo-${i}.jpg`,
  }));
  const galleryCard = renderPostCard({
    post: {
      ...sampleShare,
      id: 'post-gallery-6',
      pageId: 'fp-roastery',
      media: sixPhotos,
    },
  });
  const thumbs = galleryCard.nodes.filter(n => String(n.props?.className ?? '').includes('post-photo-thumbnail'));
  assert.equal(thumbs.length, 4, 'gallery renders at most 4 image thumbnails');
  assert.ok(
    galleryCard.nodes.some(n => {
      const ch = n.props?.children;
      const text = Array.isArray(ch) ? ch.join('') : String(ch ?? '');
      return text === '+2';
    }),
    '4th thumbnail shows +2 overflow count for 6 images',
  );
  assert.ok(
    galleryCard.nodes.some(n => n.props?.href === '/pages/fp-roastery'),
    'C-13: Fanpage post links author identity to /pages/{pageId}',
  );
  // B-02: before opening any dialog, Report title must not render
  const titleNode = galleryCard.nodes.find(n => n.type === 'dialog-title');
  assert.notEqual(titleNode?.props?.children, 'Báo cáo bài viết');
});
