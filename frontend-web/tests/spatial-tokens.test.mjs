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
