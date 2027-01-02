import test from 'node:test';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {chmodSync,mkdtempSync,readFileSync,rmSync,writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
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
  assert.ok(android['run-name'].includes("${{ inputs.final_candidate && ' final candidate' || '' }}"));
  assert.ok(android.jobs['deploy-playstore'].steps.some(s=>s.name==='Upload to Google Play'));
  // A draft, halted or staged production release must not end in "· production".
  assert.ok(android['run-name'].trim().endsWith("${{ inputs.status && inputs.status != 'completed' && format(' ({0})', inputs.status) || '' }}"));
});
test('internal final_candidate builds the final bundle without touching the listing or site',()=>{
  // Oracle: flipping AB_TEST_VERSION, letting final_candidate reach the store listing, allowing
  // invalid track/sync_only combinations, or interpolating inputs directly in run: fails.
  const android=parse(readFileSync(new URL('../../.github/workflows/android.yml',import.meta.url),'utf8'));
  assert.deepEqual(android.on.workflow_dispatch.inputs.final_candidate,{
    description:'Build the final store version for the internal track only (no listing change)',
    required:false,
    default:false,
    type:'boolean',
  });
  assert.equal(
    android.env.AB_TEST_VERSION,
    "${{ !(github.event_name == 'workflow_dispatch' && (inputs.track == 'production' || (inputs.track == 'internal' && inputs.final_candidate))) }}",
  );
  // Never interpolate workflow_dispatch inputs directly inside any run: script.
  for(const [jobId,job] of Object.entries(android.jobs)) {
    for(const step of job.steps) {
      assert.doesNotMatch(step.run??'',/\$\{\{\s*(inputs|github\.event\.inputs)\./,`${jobId}/${step.name}`);
    }
  }
  const deploySteps=android.jobs['deploy-playstore'].steps;
  for(const name of ['Set up Python','Sync Store Listing Metadata']) {
    const step=deploySteps.find(s=>s.name===name);
    assert.ok(step,name);
    assert.equal(step.if,"${{ !inputs.final_candidate && (inputs.track == 'production' || inputs.sync_only) }}");
  }
  for(const jobId of ['build','instrumented-tests','deploy-playstore']) {
    const first=android.jobs[jobId].steps[0];
    assert.equal(first.name,'Validate dispatch inputs',jobId);
    assert.equal(first.if,"${{ github.event_name == 'workflow_dispatch' }}",jobId);
    assert.equal(first.env.PLAY_TRACK,'${{ inputs.track }}',jobId);
    assert.equal(first.env.FINAL_CANDIDATE,'${{ inputs.final_candidate }}',jobId);
    assert.equal(first.env.SYNC_ONLY,'${{ inputs.sync_only }}',jobId);
  }
  const buildStep=deploySteps.find(s=>s.name==='Build Release Bundle');
  assert.ok(buildStep);
  assert.equal(buildStep.env.EVENT_NAME,'${{ github.event_name }}');
  assert.equal(buildStep.env.PLAY_TRACK,'${{ inputs.track }}');
  assert.equal(buildStep.env.FINAL_CANDIDATE,'${{ inputs.final_candidate }}');
  assert.equal(buildStep.env.SYNC_ONLY,'${{ inputs.sync_only }}');
  assert.doesNotMatch(buildStep.run,/\$\{\{/);
  const validateScript=deploySteps[0].run;
  const runBash=(script,env,cwd)=>{
    try {
      execFileSync('bash',['-euo','pipefail','-c',script],{cwd,env:{PATH:process.env.PATH,...env},stdio:'pipe'});
      return true;
    } catch {
      return false;
    }
  };
  // Validate dispatch inputs rejects invalid final_candidate combinations and accepts valid ones.
  for(const valid of [
    {PLAY_TRACK:'internal',FINAL_CANDIDATE:'false',SYNC_ONLY:'false'},
    {PLAY_TRACK:'internal',FINAL_CANDIDATE:'true',SYNC_ONLY:'false'},
    {PLAY_TRACK:'production',FINAL_CANDIDATE:'false',SYNC_ONLY:'false'},
    {PLAY_TRACK:'internal',FINAL_CANDIDATE:'false',SYNC_ONLY:'true'},
    {PLAY_TRACK:'production',FINAL_CANDIDATE:'false',SYNC_ONLY:'true'},
  ]) assert.equal(runBash(validateScript,valid),true,JSON.stringify(valid));
  for(const invalid of [
    {PLAY_TRACK:'alpha',FINAL_CANDIDATE:'true',SYNC_ONLY:'false'},
    {PLAY_TRACK:'beta',FINAL_CANDIDATE:'true',SYNC_ONLY:'false'},
    {PLAY_TRACK:'production',FINAL_CANDIDATE:'true',SYNC_ONLY:'false'},
    {PLAY_TRACK:'internal',FINAL_CANDIDATE:'true',SYNC_ONLY:'true'},
    {PLAY_TRACK:'production',FINAL_CANDIDATE:'true',SYNC_ONLY:'true'},
  ]) assert.equal(runBash(validateScript,invalid),false,JSON.stringify(invalid));
  // Build Release Bundle enforces AB_TEST_VERSION and rejects invalid combinations before gradlew runs.
  const dir=mkdtempSync(join(tmpdir(),'abb-workflow-test-'));
  try {
    const marker=join(dir,'gradlew-ran');
    writeFileSync(join(dir,'gradlew'),`#!/usr/bin/env bash\ntouch "${marker}"\n`);
    chmodSync(join(dir,'gradlew'),0o755);
    const cases=[
      {name:'push main',env:{EVENT_NAME:'push',PLAY_TRACK:'',FINAL_CANDIDATE:'',SYNC_ONLY:'',AB_TEST_VERSION:'true'},ok:true},
      {name:'push main wrong flag',env:{EVENT_NAME:'push',PLAY_TRACK:'',FINAL_CANDIDATE:'',SYNC_ONLY:'',AB_TEST_VERSION:'false'},ok:false},
      {name:'dispatch internal',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'internal',FINAL_CANDIDATE:'false',SYNC_ONLY:'false',AB_TEST_VERSION:'true'},ok:true},
      {name:'dispatch internal wrong flag',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'internal',FINAL_CANDIDATE:'false',SYNC_ONLY:'false',AB_TEST_VERSION:'false'},ok:false},
      {name:'dispatch internal final candidate',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'internal',FINAL_CANDIDATE:'true',SYNC_ONLY:'false',AB_TEST_VERSION:'false'},ok:true},
      {name:'dispatch internal final candidate wrong flag',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'internal',FINAL_CANDIDATE:'true',SYNC_ONLY:'false',AB_TEST_VERSION:'true'},ok:false},
      {name:'dispatch production',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'production',FINAL_CANDIDATE:'false',SYNC_ONLY:'false',AB_TEST_VERSION:'false'},ok:true},
      {name:'dispatch production wrong flag',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'production',FINAL_CANDIDATE:'false',SYNC_ONLY:'false',AB_TEST_VERSION:'true'},ok:false},
      {name:'invalid final candidate on production',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'production',FINAL_CANDIDATE:'true',SYNC_ONLY:'false',AB_TEST_VERSION:'false'},ok:false},
      {name:'invalid final candidate on alpha',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'alpha',FINAL_CANDIDATE:'true',SYNC_ONLY:'false',AB_TEST_VERSION:'true'},ok:false},
      {name:'invalid final candidate with sync_only',env:{EVENT_NAME:'workflow_dispatch',PLAY_TRACK:'internal',FINAL_CANDIDATE:'true',SYNC_ONLY:'true',AB_TEST_VERSION:'false'},ok:false},
    ];
    for(const c of cases) {
      rmSync(marker,{force:true});
      assert.equal(runBash(buildStep.run,c.env,dir),c.ok,c.name);
      let ran=false;
      try { readFileSync(marker); ran=true; } catch {}
      assert.equal(ran,c.ok,`${c.name}: gradlew invocation mismatch`);
    }
  } finally {
    rmSync(dir,{recursive:true,force:true});
  }
});
