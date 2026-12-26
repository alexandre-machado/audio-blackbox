import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, existsSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { join, dirname } from 'node:path';

// Oracle: the committed web derivatives (docs/assets/img) are only changed by scripts/build-images.mjs.
//  - Derived outputs and the icon are owned by this site: a hand edit, a missing file or a changed icon fails.
//  - The store captures under distribution/** are owned by Android CI (AGENTS.md section 9), which refreshes them on
//    UI PRs. A PR that only changes those captures must not turn the Site check red, so a drifted capture is
//    only a diagnostic. The published site does not depend on it: the deploy rebuilds the app images from the
//    captures of the version in production (scripts/ci/site-production-media.sh).
// No sharp is needed: it only compares sha256 values.
const root = join(dirname(fileURLToPath(import.meta.url)), '../..');
const manifest = JSON.parse(readFileSync(join(root, 'docs/assets/img/manifest.json'), 'utf8'));
const sha = path => createHash('sha256').update(readFileSync(path)).digest('hex');
const hint = 'rerun: npm --prefix site/tools/images ci && node site/scripts/build-images.mjs, then commit docs/assets/img';
const ciOwned = path => path.startsWith('distribution/');

test('image sources exist; the icon matches the manifest; CI-owned captures only report drift', t => {
  for (const [path, expected] of Object.entries(manifest.sources)) {
    assert.ok(existsSync(join(root, path)), `${path} missing`);
    if (sha(join(root, path)) === expected) continue;
    if (ciOwned(path)) {
      t.diagnostic(`${path} is newer than the committed derivatives (used only in local and PR builds); ${hint}`);
    }
    else assert.fail(`${path} changed since the derivatives were built; ${hint}`);
  }
});
test('image derivatives are untouched: every output matches the manifest', () => {
  assert.ok(Object.keys(manifest.outputs).length >= 24);
  for (const [path, expected] of Object.entries(manifest.outputs)) {
    assert.ok(existsSync(join(root, path)), `${path} missing; ${hint}`);
    assert.equal(sha(join(root, path)), expected, `${path} was modified outside the pipeline; ${hint}`);
  }
});
