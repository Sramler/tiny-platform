import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

const target = 'fixture-collection';

function runIsolatedSync(t, args, currentOrder) {
  const directory = mkdtempSync(join(tmpdir(),'tiny-postman-sync-'));
  t.after(() => rmSync(directory,{recursive:true,force:true}));

  const fixture = join(directory,'injected.test.mjs');
  const calls = join(directory,'calls.log');
  writeFileSync(calls,'');
  writeFileSync(fixture,`
import assert from 'node:assert/strict';
import {test} from 'node:test';
const steps = ${JSON.stringify(currentOrder)};
test('injected Postman order regression', () => {
  assert.deepEqual(steps,['current','logout']);
});
test('injected step uniqueness check', () => {
  assert.equal(new Set(steps).size,steps.length);
});
`);
  // Run only the injected fixture in the child, so it cannot recurse into this test.
  writeFileSync(join(directory,'node'),`#!/bin/sh
if [ "$1" = "--test" ]; then
  unset NODE_TEST_CONTEXT
  "$TINY_POSTMAN_TEST_NODE" --test --test-reporter=tap "$TINY_POSTMAN_TEST_FIXTURE" || exit "$?"
  printf '%s\\n' 'preflight passed' >> "$TINY_POSTMAN_TEST_CALLS"
  exit 0
fi
printf '%s\\n' 'node invocation' "$@" >> "$TINY_POSTMAN_TEST_CALLS"
`,{mode:0o700});
  for (const tool of ['java','postman']) {
    writeFileSync(join(directory,tool),`#!/bin/sh
printf '%s\\n' '${tool}' >> "$TINY_POSTMAN_TEST_CALLS"
exit 97
`,{mode:0o700});
  }

  const sync = fileURLToPath(new URL('./sync.sh',import.meta.url));
  const result = spawnSync('/bin/bash',[sync,...args],{
    encoding:'utf8',
    timeout:15_000,
    env:{
      ...process.env,
      PATH:directory + ':/usr/bin:/bin',
      TINY_POSTMAN_TEST_NODE:process.execPath,
      TINY_POSTMAN_TEST_FIXTURE:fixture,
      TINY_POSTMAN_TEST_CALLS:calls,
    },
  });
  const output = result.stdout + result.stderr;
  assert.ifError(result.error);
  assert.equal(result.signal,null,output);
  return {status:result.status,output,calls:readFileSync(calls,'utf8').split('\n').slice(0,-1)};
}

for (const mode of ['apply','preview']) {
  test(mode + ' exits nonzero on a test failure before running the workspace entry point or Postman', t => {
    const {status,output,calls} = runIsolatedSync(t,[mode,target],['logout','current']);
    assert.match(output,/not ok \d+ - injected Postman order regression/);
    assert.deepEqual(calls,[],mode + ' must stop before workspace, Java or Postman execution');
    assert.equal(status,1,output);
  });

  test(mode + ' starts workspace sync exactly once with the target collection after all preflight tests pass', t => {
    const {status,output,calls} = runIsolatedSync(t,[mode,target],['current','logout']);
    assert.equal(status,0,output);
    assert.match(output,/^# pass 2$/m);
    assert.deepEqual(calls,['preflight passed','node invocation','scripts/postman/workspace.mjs',mode,target]);
  });
}

test('sync without arguments previews once with an empty target after preflight passes', t => {
  const {status,output,calls} = runIsolatedSync(t,[],['current','logout']);
  assert.equal(status,0,output);
  assert.match(output,/^# pass 2$/m);
  assert.deepEqual(calls,['preflight passed','node invocation','scripts/postman/workspace.mjs','preview','']);
});
