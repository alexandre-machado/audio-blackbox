import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {parse} from 'yaml';
const source=readFileSync(new URL('../../.github/workflows/site.yml',import.meta.url),'utf8');
const workflow=parse(source);
test('PR workflow is read-only, credential-free and runs the complete Node gate',()=>{
  // Oracle: adding a credential/deploy capability or dropping a validation step fails.
  assert.ok('pull_request' in workflow.on);
  const job=workflow.jobs['test-pr'];
  assert.equal(job.if,"github.event_name == 'pull_request'");
  assert.deepEqual(job.permissions,{contents:'read'});
  const steps=JSON.stringify(job.steps);
  assert.doesNotMatch(steps,/secrets\.|environment|deploy-pages/);
  for(const command of ['npm test --prefix site','npm test --prefix cloudflare','bash scripts/ci/stage-cloudflare-site.sh','wrangler deploy --dry-run']) assert.ok(steps.includes(command),command);
  for(const [id,other] of Object.entries(workflow.jobs)) if(id!=='test-pr') assert.ok(other.if.includes("github.event_name != 'pull_request'"),id);
  for(const path of ['site/**','scripts/ci/stage-cloudflare-site.sh']) assert.ok(workflow.on.push.paths.includes(path));
});
test('deployment stages with the tested script and checks files before upload',()=>{
  // Oracle: reverting to inline staging or removing the pre-upload guard fails.
  for(const id of ['validate-cloudflare','deploy-cloudflare']){
    const steps=workflow.jobs[id].steps.map(step=>step.run??'').join('\n');
    assert.ok(steps.includes('bash "$WORK_DIR/stage-cloudflare-site.sh" "$ARTIFACT_DIR"'));
    assert.doesNotMatch(steps,/cp .*404\.html/);
  }
  const steps=workflow.jobs['build-cloudflare'].steps;
  const guard=steps.findIndex(s=>s.run?.includes('find site/dist ! -type f ! -type d'));
  assert.ok(guard>=0&&guard<steps.findIndex(s=>s.uses?.startsWith('actions/upload-artifact@')));
  for(const job of Object.values(workflow.jobs)) for(const step of job.steps) {
    for(const match of (step.run??'').matchAll(/npm ci([^\n&]*)/g)) assert.ok(match[1].includes('--ignore-scripts'));
  }
});
test('the deployed site takes its app images from the version in production, and the image tooling never sees a token',()=>{
  // Oracle: building the site before the media step, or giving the token to the step that runs sharp, fails.
  const job=workflow.jobs['build-cloudflare'];
  assert.deepEqual(job.permissions,{contents:'read',actions:'read'});
  const at=text=>job.steps.findIndex(s=>s.run?.includes(text));
  const [find,media,build]=['site-production-release.sh','site-production-media.sh','npm test'].map(at);
  assert.ok(find>=0&&find<media&&media<build);
  assert.ok(!job.steps[find].run.includes('|'),'a pipe would hide a failure: the default shell has no pipefail');
  job.steps.forEach((step,i)=>{if(i!==find) assert.doesNotMatch(JSON.stringify(step),/github\.token|secrets\./);});
  assert.ok(workflow.on.push.paths.includes('scripts/ci/site-production-*.sh'));
});
test('only a successful production release dispatched from main publishes the site again',()=>{
  // Oracle: dropping any condition, above all the event check (a PR title is part of the run title), fails.
  const release=parse(readFileSync(new URL('../../.github/workflows/site-after-release.yml',import.meta.url),'utf8'));
  const android=parse(readFileSync(new URL('../../.github/workflows/android.yml',import.meta.url),'utf8'));
  assert.deepEqual(release.on.workflow_run,{workflows:[android.name],types:['completed'],branches:['main']});
  assert.deepEqual(release.permissions,{});
  const [job]=Object.values(release.jobs);
  assert.deepEqual(job.permissions,{actions:'write'});
  for(const check of ["workflow_run.event == 'workflow_dispatch'","workflow_run.conclusion == 'success'","workflow_run.head_branch == 'main'","endsWith(github.event.workflow_run.display_title, ' · production')"]) assert.ok(job.if.includes(check),check);
  assert.equal(job.steps.length,1);
  // The names the release script relies on.
  assert.match(android['run-name'],/· \$\{\{ github\.event_name == 'pull_request' && 'checks' \|\| \(inputs\.sync_only && 'listing sync' \|\| \(inputs\.track/);
  assert.ok(android.jobs['deploy-playstore'].steps.some(s=>s.name==='Upload to Google Play'));
  // A draft, halted or staged production release must not end in "· production".
  assert.ok(android['run-name'].trim().endsWith("${{ inputs.status && inputs.status != 'completed' && format(' ({0})', inputs.status) || '' }}"));
});
