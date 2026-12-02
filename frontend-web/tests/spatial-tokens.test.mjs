import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8').replace(/\r/g, '');

const block = (source, selector) => {
  const start = source.indexOf(`${selector} {`);
  assert.notEqual(start, -1, `${selector} block exists`);
  return source.slice(start, source.indexOf('}', start));
};

test('tokens.css defines Spatial Bento Mineral Mist light and Deep Sonar dark tokens', () => {
  const tokensCss = read('../src/app/tokens.css');
  const light = block(tokensCss, ':root,\n[data-theme="light"]');
  assert.match(light, /--surface-canvas:\s*#edf2f1/);
  assert.match(light, /--surface-card:\s*#ffffff/);
  assert.match(light, /--surface-subtle:\s*#e1eae8/);
  assert.match(light, /--text-main:\s*#0f172a/);
  assert.match(light, /--accent:\s*#0d9488/);
  assert.match(light, /--status-open:\s*#059669/);
  assert.match(light, /--score-amber:\s*#d97706/);

  const dark = block(tokensCss, '[data-theme="dark"]');
  assert.match(dark, /--surface-canvas:\s*#090e12/);
  assert.match(dark, /--surface-card:\s*#111921/);
  assert.match(dark, /--surface-subtle:\s*#19242f/);
  assert.match(dark, /--text-main:\s*#ecf4f6/);
  assert.match(dark, /--accent:\s*#2dd4bf/);
  assert.match(dark, /--status-open:\s*#34d399/);
  assert.match(dark, /--score-amber:\s*#fbbf24/);
});

test('legacy pastel fills are removed from legacy-layout.css and globals.css', () => {
  const legacy = read('../src/app/legacy-layout.css');
  const globals = read('../src/app/globals.css');
  assert.doesNotMatch(legacy, /#ddecff/i);
  assert.doesNotMatch(legacy, /#fff5e3/i);
  assert.doesNotMatch(globals, /#ddecff/i);
  assert.doesNotMatch(globals, /#fff5e3/i);
});

test('global styles enforce overflow-x: clip, Be Vietnam Pro font stack, and no transition: all', () => {
  const legacy = read('../src/app/legacy-layout.css');
  const globals = read('../src/app/globals.css');
  const tokensCss = read('../src/app/tokens.css');
  assert.match(globals, /@import\s+"\.\/tokens\.css";/);
  assert.match(tokensCss + '\n' + globals, /html,\s*body\s*\{[^}]*overflow-x:\s*clip/s);
  assert.match(tokensCss + '\n' + globals, /Be Vietnam Pro/);
  assert.doesNotMatch(globals, /"Segoe UI",\s*Arial/);
  assert.doesNotMatch(legacy, /transition:\s*all\b/);
  assert.doesNotMatch(globals, /transition:\s*all\b/);
  assert.doesNotMatch(tokensCss, /transition:\s*all\b/);
});

test('Spatial Bento cascade neutralizes legacy quick-nav, 200px thumbnail override, dialog override, screen-content cap, and login accents', () => {
  const globals = read('../src/app/globals.css');
  const loginCss = read('../src/app/login/login.css');

  // C1: .pill-dock .quick-nav neutralizes legacy mobile absolute positioning & hidden links
  assert.match(globals, /\.pill-dock\s+\.quick-nav\s*\{[^}]*position:\s*static/s);
  assert.match(globals, /\.pill-dock\s+\.quick-nav\s+a\s*\{[^}]*display:\s*inline-flex/s);

  // C2: legacy .post-photo-row / .post-photo-thumbnail rules do not clobber .bento-media-grid / .bento-media-item
  assert.match(globals, /\.post-photo-row:not\(\.bento-media-grid\)/);
  assert.match(globals, /\.post-photo-thumbnail:not\(\.bento-media-item\)/);

  // C3: .platform-dialog.comment-side-sheet overrides .platform-dialog later in globals.css
  const platformIdx = globals.indexOf('.platform-dialog[data-slot="dialog-content"]');
  const sheetIdx = globals.indexOf('.platform-dialog.comment-side-sheet[data-slot="dialog-content"]');
  assert.ok(platformIdx !== -1 && sheetIdx > platformIdx, 'comment-side-sheet rule must follow .platform-dialog');

  // I6: .screen-content max-width cap overridden
  assert.match(globals, /\.screen-content\s*\{[^}]*max-width:\s*none/s);

  // I2: login.css uses Spatial Bento tokens instead of legacy #282a32 / #b8463b / #ac453e
  assert.doesNotMatch(loginCss, /\.login-submit\s*\{[^}]*background:\s*#282a32/s);
  assert.doesNotMatch(loginCss, /\.brand-period\s*\{[^}]*color:\s*#b8463b/s);
  assert.doesNotMatch(loginCss, /\.world-content\s+h2\s+em\s*\{[^}]*color:\s*#ac453e/s);
  assert.doesNotMatch(loginCss, /\.login-form-content\s+h1\s*>\s*span\s*\{[^}]*color:\s*#ac453e/s);

  // Dark-mode WCAG AA tokens on /login error, help, divider, and dialog description
  assert.match(loginCss, /\.login-error\s*\{[^}]*color:\s*var\(--danger/s);
  assert.match(loginCss, /\.login-help\s*\{[^}]*color:\s*var\(--text-sub/s);
  assert.match(loginCss, /\.login-help-dialog\s+\[data-slot="dialog-description"\]\s*\{[^}]*color:\s*var\(--text-sub/s);

  // Pill dock badge allows multi-digit unread counts & comment-side-sheet is not duplicated in tokens.css
  assert.match(globals, /\.pill-dock\s+\.nav-item\s+\.badge\s*\{[^}]*width:\s*auto\s*!important[^}]*min-width:\s*18px\s*!important/s);
  // Desktop pill dock wraps #navMenu cleanly instead of clipping trailing/admin nav links
  assert.match(globals, /@media\s*\(min-width:\s*1024px\)\s*\{[^}]*\.pill-dock\s+#navMenu\s*\{[^}]*flex-wrap:\s*wrap\s*!important[^}]*overflow-x:\s*visible/s);
  const tokensCss = read('../src/app/tokens.css');
  assert.doesNotMatch(tokensCss, /\.comment-side-sheet\[data-slot="dialog-content"\]/);
});
