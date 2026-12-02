import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';

// Oracle: the committed web derivatives are a pure function of the source captures. If a store capture or the
// icon changes (CI refreshes the captures, AGENTS.md section 9) without rerunning scripts/build-images.mjs,
// or if a derivative is edited by hand, this fails. No sharp is needed: it only compares sha256 values.
const root = join(dirname(fileURLToPath(import.meta.url)), '../..');
const manifest = JSON.parse(readFileSync(join(root, 'docs/assets/img/manifest.json'), 'utf8'));
const sha = path => createHash('sha256').update(readFileSync(path)).digest('hex');
const hint = 'rerun: npm --prefix site/tools/images ci --ignore-scripts && node site/scripts/build-images.mjs, then commit docs/assets/img';

test('image derivatives are fresh: every source capture matches the manifest', () => {
  for (const [path, expected] of Object.entries(manifest.sources)) {
    assert.ok(existsSync(join(root, path)), `${path} missing`);
    assert.equal(sha(join(root, path)), expected, `${path} changed since the derivatives were built; ${hint}`);
  }
});
test('image derivatives are untouched: every output matches the manifest', () => {
  assert.ok(Object.keys(manifest.outputs).length >= 24);
  for (const [path, expected] of Object.entries(manifest.outputs)) {
    assert.ok(existsSync(join(root, path)), `${path} missing; ${hint}`);
    assert.equal(sha(join(root, path)), expected, `${path} was modified outside the pipeline; ${hint}`);
  }
});
