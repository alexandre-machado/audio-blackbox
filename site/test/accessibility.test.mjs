import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {parse} from 'yaml';
import {attrs, decode} from './html.mjs';

const root = new URL('../', import.meta.url);
const languages = parse(readFileSync(new URL('../docs/_data/languages.yml', root), 'utf8'));
const normalize = text => text.replace(/\s+/g, ' ').trim();

// Small tree reader for our generated HTML, not a browser/CSS visibility engine.
// Check all non-hidden controls (even CSS-hidden ones), a stricter naming gate.
function readElements(html) {
  const elements = [];
  const stack = [];
  const voidTags = new Set('area base br col embed hr img input link meta param source track wbr'.split(' '));
  const markup = html.replace(/<!--[\s\S]*?-->|<(script|style)\b[^>]*>[\s\S]*?<\/\1>/gi, '');
  for (const [token] of markup.matchAll(/<[^>]+>|[^<]+/g)) {
    if (token.startsWith('</')) {
      const tag = token.match(/^<\/([\w-]+)/)?.[1].toLowerCase();
      const index = stack.findLastIndex(node => node.tag === tag);
      if (index >= 0) stack.length = index;
    } else if (/^<[a-z]/i.test(token)) {
      const tag = token.match(/^<([\w-]+)/)[1].toLowerCase();
      const node = {tag, attributes:attrs(token), parent:stack.at(-1), text:''};
      elements.push(node);
      if (!voidTags.has(tag)) stack.push(node);
    } else if (!token.startsWith('<')) {
      for (const node of stack) node.text += decode(token);
    }
  }
  return elements;
}

function accessibleName(control, elements) {
  const a = control.attributes;
  if (a['aria-labelledby']) {
    const references = a['aria-labelledby'].trim().split(/\s+/).map(id => elements.find(node => node.attributes.id === id));
    assert.ok(references.every(node => node && normalize(node.text)), `${a.id}: aria-labelledby must resolve to non-empty text`);
    return normalize(references.map(node => node.text).join(' '));
  }
  if (normalize(a['aria-label'] ?? '')) return normalize(a['aria-label']);
  const labels = elements.filter(node => node.tag === 'label' && a.id && node.attributes.for === a.id);
  for (let parent = control.parent; parent; parent = parent.parent) {
    if (parent.tag === 'label' && !parent.attributes.for && !labels.includes(parent)) labels.push(parent);
  }
  return normalize(labels.map(node => node.text).join(' '));
}

for (const language of languages) {
  test(language.lang + ': built specs-page controls have accessible names', () => {
    // Oracle: removing a production label association, emptying its text, or
    // including the adjacent format description in the preset name must fail.
    const html = readFileSync(new URL('dist/' + language.path.slice(1) + 'specs/index.html', root), 'utf8');
    const t = parse(readFileSync(new URL('../docs/_data/landing/' + language.lang.toLowerCase() + '.yml', root), 'utf8'));
    const elements = readElements(html);
    const controls = elements.filter(node => ['select','input','textarea'].includes(node.tag) && node.attributes.type?.toLowerCase() !== 'hidden');
    assert.ok(controls.length > 0, 'built specs page must contain controls');
    for (const control of controls) {
      assert.ok(accessibleName(control, elements), `${control.tag}#${control.attributes.id ?? '(no id)'} has no accessible name`);
    }
    const preset = controls.find(node => node.attributes.id === 'calc-rate-select');
    assert.ok(preset, 'quality preset select exists');
    const name = accessibleName(preset, elements);
    assert.equal(name, t.quality_label);
    const format = elements.find(node => node.attributes.id === 'calc-format-label');
    assert.ok(format && normalize(format.text), 'format description exists');
    assert.ok(!name.includes(normalize(format.text)), 'preset name excludes format description');
  });
}
