import assert from 'node:assert/strict';

function hierarchy(items,key) {
  return items.map(item => [item.name,item[key] ? hierarchy(item[key],key) : []]);
}
export const requestScripts = item => (item.event ?? []).map(event => ({
  type: event.listen === 'prerequest' ? 'beforeRequest' : 'afterResponse',
  code: event.script.exec.join('\n'), language: 'text/javascript'
}));

export function verifyExportBoundaryRedirects(cloud, folderNames) {
  assert.equal(folderNames.length,2,'Expected the synchronous and asynchronous export cases');
  assert.notEqual(folderNames[0],folderNames[1],'Export cases must use distinct folders');
  for (const name of folderNames) {
    const folders = cloud.items.filter(item => item.name === name && Array.isArray(item.items));
    assert.equal(folders.length,1,'Expected exactly one export folder: ' + name);
    for (const path of ['/login','/auth/logout']) {
      const label = name + ' / POST ' + path;
      const requests = folders[0].items.filter(item => item.method === 'POST' && item.url === '{{baseUrl}}' + path);
      assert.equal(requests.length,1,'Expected exactly one request: ' + label);
      assert.equal(requests[0].settings?.followRedirects,false,label + ' requires settings.followRedirects=false');
    }
  }
}

function pendingRenames(expected, actual, path) {
  assert.equal(actual.length,expected.length,path + ' item count');
  const changes = [];
  for (const [index, local] of expected.entries()) {
    const remote = actual[index];
    const label = path + ' / ' + local.name;
    assert.equal(Boolean(remote.items),Boolean(local.item),label + ' item type or order');
    if (local.item) {
      changes.push(...pendingRenames(local.item,remote.items,label));
    } else {
      assert.equal(remote.method,local.request.method,label + ' method or order');
      assert.equal(remote.url,local.request.url.raw,label + ' URL or order');
      assert.deepEqual(remote.scripts ?? [],requestScripts(local),label + ' scripts or order');
    }
    if (remote.name === local.name) continue;
    assert.ok(!actual.some((item, position) => position !== index && item.name === local.name
      && (local.item ? item.items : item.method === remote.method && item.url === remote.url)),
    label + ' order differs from the generated collection');
    assert.ok(remote.id,label + ' missing cloud ID');
    changes.push({local,remote});
  }
  return changes;
}

export function verifyHttpNamesAndOrder(local, cloud, {postman, get, workspace} = {}) {
  let correctedNames = 0;
  if (postman) {
    // A workspace push can move an entity while retaining its earlier display name.
    const renames = pendingRenames(local.item,cloud.items,local.info.name);
    for (const {local:item,remote} of renames) {
      const [kind, option] = item.item ? ['folder','--name'] : ['request','--rename'];
      postman(['collection',kind,'update',remote.id,'--collection',cloud.id,
        '--workspace',workspace,option,item.name,'--json']);
    }
    correctedNames = renames.length;
    if (correctedNames) {
      const updated = get();
      assert.equal(updated.id,cloud.id);
      cloud = updated;
    }
  }
  assert.deepEqual(hierarchy(cloud.items,'items'),hierarchy(local.item,'item'));
  return {cloud,correctedNames};
}
