import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { cpSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';
import { build, complete, hash } from './inventory.mjs';
import { httpCollections } from './collections.mjs';
import { requestScripts, verifyExportBoundaryRedirects, verifyHttpNamesAndOrder } from './http-sync-verification.mjs';
import { exportGuideCollection, guideCollection, guideDocumentId, guideFile, pushBoundGuide,
  exportGuideFlowName, repairExportGuideLinks, syncGuideLinks } from './guide-links.mjs';
import { exportBoundaryFolderNames } from './export-test-data.mjs';
import { files, grpc, json, leaves, read, verify, write } from './assets.mjs';

const root = fileURLToPath(new URL('../../', import.meta.url));
const inventory = name => join(root, 'postman/inventory', name + '.json');
const collections = join(root, 'postman/collections');
const exportsDir = join(root, 'postman/exports');
const devEnvironment = join(root,'postman/environments/dev.environment.yaml');
const run = (command, args, cwd = root) => execFileSync(command, args, { cwd, stdio: 'inherit', timeout: 240_000 });
const postman = (args, cwd = root) => JSON.parse(execFileSync('postman', args, { cwd, encoding: 'utf8', maxBuffer: 16 * 1024 * 1024, timeout: 240_000 }));
const print = value => console.log(JSON.stringify(value, null, 2));

function generate(temp) {
  const managed = inventory('generated-files');
  for (const [name, digest] of Object.entries(json(managed))) {
    assert.equal(hash(read(join(root, name))), digest, 'Generated file edited outside generator: ' + name);
  }
  const ast = join(temp, 'ast.json');
  run('java', ['scripts/postman/ExtractJavaApi.java', root, ast]);
  const parsed = json(ast);
  const source = build(root, parsed);
  const all = complete(source, json(inventory('runtime-routes')));
  const http = httpCollections(all, parsed.classes);
  const prepared = join(temp, 'collections');
  const portable = join(temp, 'exports');
  for (const collection of http.collections) {
    const slug = collection.info._postman_id.slice(0,8);
    const file = join(portable, slug + '.postman_collection.json');
    write(file, collection);
    run('postman', ['collection', 'migrate', file, '-o', join(prepared, slug)]);
  }
  const rpcs = grpc(root, join(prepared,'grpc'));
  // Replace only the generated trees after every collection has been produced.
  for (const [destination, staging] of [[collections,prepared],[exportsDir,portable]]) {
    rmSync(destination, { recursive: true });
    cpSync(staging, destination, { recursive: true });
  }
  for (const [name, value] of Object.entries({ 'source-routes': source, 'all-http-routes': all,
    'collection-coverage': http.coverage, 'grpc-routes': { rpcs } })) write(inventory(name), value);
  const generated = [...files(collections), ...files(exportsDir)].sort().map(f => [relative(root,f), hash(read(f))]);
  write(managed,Object.fromEntries(generated));
  completeVariableDefinitions();
  print(verify(root));
  run('postman', ['workspace','lint','--fail-severity','warning']);
}

function bindings(target) {
  const manifest = read(join(root,'.postman/resources.yaml'));
  const [, workspace] = manifest.match(/^workspace:\n  id: ([\w-]+)$/m);
  const entries = [...manifest.matchAll(/^    \.\.\/postman\/collections\/([\w-]+): ([\w-]+)$/gm)].map(([,name,id]) => [name,id]);
  assert.equal(new Set(entries.map(([,id]) => id)).size, entries.length, 'Duplicate cloud collection bindings');
  assert.deepEqual(new Set(entries.map(([name]) => name)), new Set(readdirSync(collections)), 'Generated collections and bindings differ');
  const selected = target ? entries.filter(([name]) => name === target) : entries;
  assert.ok(selected.length, 'Collection directory is not bound: ' + target);
  return { workspace, entries: selected };
}

function completeVariableDefinitions() {
  const referenced = new Set();
  function scan(value) {
    if (typeof value === 'string') {
      for (const [,key] of value.matchAll(/\{\{\s*([\w.-]+)\s*\}\}/g)) referenced.add(key);
      for (const [,key] of value.matchAll(/\bpm\.(?:variables|environment|collectionVariables)\.(?:get|has|set)\(\s*['"]([\w.-]+)['"]/g)) referenced.add(key);
    } else if (value && typeof value === 'object') {
      for (const child of Object.values(value)) scan(child);
    }
  }
  for (const file of files(exportsDir)) scan(json(file));
  for (const file of files(join(collections,'grpc'))) {
    if (/\.(?:request|example)\.yaml$/.test(file)) scan(json(file));
  }
  const template = read(devEnvironment);
  const defined = new Set([...template.matchAll(/^  - key: ([\w.-]+)$/gm)].map(([,key])=>key));
  const added = [...referenced].filter(key=>!defined.has(key)).sort();
  if (added.length) writeFileSync(devEnvironment,template.trimEnd()+'\n'
    + added.map(key=>"  - key: "+key+"\n    value: ''\n").join(''));
  return new Set([...defined,...added]);
}

function syncDevEnvironment(temp, mode, elements, workspace) {
  const manifest = read(join(root,'.postman/resources.yaml'));
  const [,id] = manifest.match(/^    \.\.\/postman\/environments\/dev\.environment\.yaml: ([\w-]+)$/m);
  assert.ok(elements.environments.includes(id),'Bound development environment is missing');
  const get = () => {
    const result = postman(['environment','get',id,'--json']);
    const environment = result.environment ?? result;
    assert.equal(environment.name,'tiny-platform dev');
    assert.ok(id === environment.id || id.endsWith('-'+environment.id),'Unexpected development environment ID');
    return environment;
  };
  const before = get();
  const defined = new Set(before.values.map(({key})=>key));
  const keys = [...completeVariableDefinitions()];
  const missing = keys.filter(key=>!defined.has(key));
  print({environment:before.name,variableDefinitions:keys.length,missing});
  if (mode !== 'apply' || !missing.length) return;

  // Use an environment-only update. Preserve cloud entries, including custom values.
  // For richer entries that cannot be round-tripped, use the CLI's one-key update.
  const simple = before.values.every(row => Object.keys(row).every(key =>
    ['key','value','enabled','description','type'].includes(key))
    && (row.type == null || row.type === 'default') && typeof row.value === 'string');
  if (simple) {
    const staging = join(temp,'environment-upload');
    const values = before.values.map(({key,value,enabled,description})=>({
      key,value,...(enabled===false?{disabled:true}:{}),...(description==null?{}:{description}),
    }));
    values.push(...missing.map(key=>({key,value:''})));
    write(join(staging,'postman/environments/dev.environment.yaml'),{name:before.name,values});
    mkdirSync(join(staging,'.postman'),{recursive:true});
    writeFileSync(join(staging,'.postman/resources.yaml'),
      'workspace:\n  id: '+workspace+'\ncloudResources:\n  environments:\n    ../postman/environments/dev.environment.yaml: '+id+'\n');
    const report = postman(['workspace','push','--no-prepare','--yes','--no-report-events','--json'],staging);
    for (const key of ['created','deleted','failed','blocked']) assert.equal(report.counts[key],0,key);
    assert.equal(report.counts.updated,1);
  } else {
    for (const key of missing) postman(['environment','var','set',key,'','-e',id,'--json']);
  }
  const after = get();
  const byKey = new Map(after.values.map(row=>[row.key,row]));
  for (const row of before.values) {
    const saved = byKey.get(row.key);
    assert.ok(saved && Object.entries(row).every(([key,value])=>Object.is(saved[key],value)
      || (value && typeof value==='object' && JSON.stringify(saved[key])===JSON.stringify(value))),
    'Existing environment variable changed: '+row.key);
  }
  for (const key of missing) assert.ok(byKey.get(key)?.value === '', 'Missing or nonempty new variable: '+key);
  print({environment:after.name,added:missing.length,verified:keys.length});
}

function push(temp, mode, target) {
  const { workspace, entries } = bindings(target);
  const { elements } = postman(['workspace','get',workspace,'--elements','--json']);
  const current = new Set([...elements.collections, ...(elements.extensibleCollections ?? [])]);
  for (const [, id] of entries) assert.ok(current.has(id), 'Bound collection is missing: ' + id);
  syncDevEnvironment(temp,mode,elements,workspace);
  const staging = join(temp,'upload');
  for (const [name] of entries) {
    const target = join(staging,'postman/collections',name);
    cpSync(join(collections,name),target,{ recursive: true });
    for (const file of [...files(target)].filter(f => f.endsWith('.yaml'))) {
      const text = read(file);
      if (text.trimStart().startsWith('{')) {
        const entity = JSON.parse(text);
        delete entity.id;
        write(file,entity);
      } else writeFileSync(file,text.replace(/^id: [^\n]*\n/gm,''));
    }
  }
  const metadata = join(staging,'.postman');
  mkdirSync(metadata, { recursive: true });
  const rows = entries.map(([name,id]) => '    ../postman/collections/' + name + ': ' + id).join('\n');
  writeFileSync(join(metadata,'resources.yaml'),'workspace:\n  id: ' + workspace + '\ncloudResources:\n  collections:\n' + rows + '\n');
  const command = ['workspace', mode === 'preview' ? 'diff' : 'push', '--push-strategy','default','--json'];
  if (mode === 'apply') command.push('--no-prepare','--yes','--no-report-events');
  const report = postman(command,staging);
  print(report);
  if (mode === 'apply') {
    for (const key of ['created','deleted','failed','blocked']) assert.equal(report.counts[key],0,key);
    assert.equal(report.counts.updated, entries.length);
  }
}

const rows = values => (values ?? []).map(({ type, ...row }) => {
  if (row.disabled === false) delete row.disabled;
  return row;
});

function syncGuide(temp, workspace, slug, cloud) {
  const binding = read(join(root,'.postman/resources.yaml'));
  const [, environment] = binding.match(/^    \.\.\/postman\/environments\/dev\.environment\.yaml: ([\w-]+)$/m);
  const origin = execFileSync('git',['remote','get-url','origin'],{cwd:root,encoding:'utf8'}).trim();
  const guideBinding = documentId => '    ../' + guideFile + ': ' + documentId;
  const stage = (name,documentId) => {
    const dir = join(temp,slug,name);
    mkdirSync(join(dir,'.postman'),{recursive:true});
    writeFileSync(join(dir,'.postman/resources.yaml'),
      'workspace:\n  id: ' + workspace + '\ncloudResources:\n  documents:\n' + guideBinding(documentId) + '\n');
    return dir;
  };
  const readGuide = (documentId,phase) => {
    const dir = stage('guide-' + phase,documentId);
    run('git',['init','-q'],dir);
    run('git',['remote','add','origin',origin],dir);
    const report = postman(['workspace','pull','--yes','--json'],dir);
    assert.equal(report.sourceWorkspaceId,workspace);
    assert.equal(report.counts.failed,0,'Workspace guide pull failed');
    assert.equal(report.counts.sourceErrors,0,'Workspace guide source errors');
    assert.ok(read(join(dir,'.postman/resources.yaml')).split('\n').includes(guideBinding(documentId)),
      'The pulled guide is not the bound document');
    return read(join(dir,guideFile));
  };
  const updateGuide = (documentId,markdown) => {
    const dir = stage('guide-upload',documentId);
    const path = join(dir,guideFile);
    mkdirSync(dirname(path),{recursive:true});
    writeFileSync(path,markdown);
    pushBoundGuide({
      workspace,documentId,
      preview: () => postman(['workspace','diff','--push-strategy','default','--json'],dir),
      push: () => postman(['workspace','push','--push-strategy','default','--no-prepare','--yes','--no-report-events','--json'],dir),
    });
  };
  const exportFlow = slug === exportGuideCollection ? (() => {
    let result;
    try {
      result = postman(['flows','list','--workspace',workspace,'--filter','^' + exportGuideFlowName + '$','--json']);
    } catch {
      // The export guide's existing Runner links remain repairable when Flow discovery is unavailable.
      return null;
    }
    const flows = Array.isArray(result) ? result : result.flows ?? result.data ?? [];
    const matches = flows.filter(flow => flow.name === exportGuideFlowName && typeof flow.id === 'string');
    assert.ok(matches.length <= 1,'Ambiguous native export Flow in the bound workspace');
    return matches[0] ?? null;
  })() : null;
  const repairLinks = slug === exportGuideCollection
    ? (markdown,collection,workspaceId) => repairExportGuideLinks(markdown,collection,workspaceId,exportBoundaryFolderNames,exportFlow)
    : undefined;
  const result = syncGuideLinks({documentId:guideDocumentId,cloud,workspace,environment,readGuide,updateGuide,repairLinks});
  print({documentId:guideDocumentId,guide:'用例运行指南',...result});
}

function verifyCloud(cache, target, temp) {
  const results = [];
  const {workspace,entries} = bindings(target);
  const guideCollections = new Map();
  for (const [slug,id] of entries) {
    const get = () => cache ? json(join(cache,'tiny-cloud-' + slug + '.json')) : postman(['collection','get',id,'--json']);
    let cloud = get();
    assert.equal(cloud.id,id);
    let examples = 0;
    if (slug === 'grpc') {
      const actual = [...leaves(cloud.items,'items')];
      const expected = [...files(join(collections,slug))].filter(f => f.endsWith('.request.yaml'));
      const index = new Map(actual.map(r => [r.methodPath,r]));
      assert.equal(index.size,actual.length);
      assert.equal(index.size,expected.length);
      for (const file of expected) {
        const item = json(file);
        const remote = index.get(item.methodPath);
        for (const key of ['$kind','description','url','methodPath','methodDescriptor','message','metadata','settings']) assert.deepEqual(remote?.[key],item[key],item.methodPath + ' ' + key);
        assert.deepEqual(remote.scripts ?? [],item.scripts ?? []);
        const folder = join(dirname(file),'.resources',basename(file,'.request.yaml') + '.resources','examples');
        const localExamples = existsSync(folder) ? [...files(folder)].filter(f => f.endsWith('.example.yaml')).map(json) : [];
        const grpcExample = ({name,request,response}) => ({name,content:request.message.content,code:response.code,
          messages:response.messages.map(({type,content})=>({type,content}))});
        const comparableExamples = examples => examples.map(grpcExample).sort((left,right) => left.name.localeCompare(right.name));
        assert.deepEqual(comparableExamples(remote.examples ?? []),comparableExamples(localExamples),item.methodPath + ' examples');
        examples += localExamples.length;
      }
    } else {
      const local = json(join(exportsDir,slug + '.postman_collection.json'));
      const verified = verifyHttpNamesAndOrder(local,cloud,temp ? {postman,get,workspace} : undefined);
      cloud = verified.cloud;
      if (slug === exportGuideCollection) verifyExportBoundaryRedirects(cloud,exportBoundaryFolderNames);
      if (verified.correctedNames) print({collection:cloud.name, correctedNames:verified.correctedNames});
      const actual = [...leaves(cloud.items,'items')];
      const expected = [...leaves(local.item,'item')];
      assert.equal(actual.length,expected.length);
      // Folder hierarchy and sibling order have already been checked. Different cases reuse the same step names.
      for (const [position,item] of expected.entries()) {
        const req = item.request, remote = actual[position];
        assert.equal(remote?.$kind,'http-request',item.name);
        assert.equal(remote.name,item.name);
        assert.equal(remote.method,req.method,item.name);
        assert.equal(remote.url,req.url.raw,item.name);
        assert.equal(remote.description ?? '',req.description ?? '',item.name);
        assert.deepEqual(rows(remote.headers),rows(req.header),item.name);
        assert.deepEqual(rows(remote.queryParams),rows(req.url.query),item.name);
        assert.deepEqual(rows(remote.pathVariables),rows(req.url.variable),item.name);
        const auth = { type: req.auth.type };
        if (auth.type !== 'noauth') auth.credentials = rows(req.auth[auth.type]);
        assert.deepEqual(remote.auth,auth,item.name);
        if (req.body) {
          const { mode } = req.body;
          assert.equal(remote.body.type,mode === 'raw' ? (req.body.options?.raw?.language ?? 'text') : mode,item.name);
          if (mode === 'raw') assert.equal(remote.body.content,req.body.raw,item.name);
          else assert.deepEqual(rows(remote.body.content),rows(req.body[mode]),item.name);
        } else assert.ok(!remote.body,item.name);
        assert.deepEqual(remote.scripts ?? [],requestScripts(item),item.name);
        const byName = (a,b) => a.name.localeCompare(b.name);
        const cloudExamples = (remote.examples ?? []).map(({name,response}) => ({
          name,code:response.statusCode,status:response.statusText,headers:rows(response.headers),body:response.body?.content ?? '',
        })).sort(byName);
        const localExamples = (item.response ?? []).map(({name,code,status,header,body}) => ({
          name,code,status,headers:rows(header),body:body ?? '',
        })).sort(byName);
        assert.deepEqual(cloudExamples,localExamples,item.name + ' examples');
        examples += localExamples.length;
      }
    }
    if (slug === guideCollection || slug === exportGuideCollection) guideCollections.set(slug,cloud);
    results.push({ name: cloud.name, cloudId: id, requests: [...leaves(cloud.items,'items')].length, examples, result: 'pass' });
  }
  const total = results.reduce((count,r) => count + r.requests,0);
  if (!target) assert.equal(total,json(inventory('coverage-report')).totalRequests);
  const report = { verifiedAt: new Date().toISOString(), sourceDigest: json(inventory('source-routes')).sourceDigest,
    collections: results, totalRequests: total, result: 'pass' };
  if (!target) write(inventory('cloud-verification'),report);
  print(report);
  if (temp) {
    for (const [slug,cloud] of guideCollections) syncGuide(temp,workspace,slug,cloud);
  }
}

const [mode, cache] = process.argv.slice(2);
if (mode === 'verify') verifyCloud(cache);
else if (mode === 'guide') {
  assert.ok([guideCollection,exportGuideCollection].includes(cache),'Expected a collection with a managed guide');
  const {workspace,entries:[[slug,id]]} = bindings(cache);
  const cloud = postman(['collection','get',id,'--json']);
  assert.equal(cloud.id,id,'Unexpected cloud collection');
  const temp = mkdtempSync(join(tmpdir(),'tiny-postman-guide-'));
  try {
    syncGuide(temp,workspace,slug,cloud);
  } finally {
    rmSync(temp,{recursive:true,force:true});
  }
}
else if (['generate','preview','apply'].includes(mode)) {
  const temp = mkdtempSync(join(tmpdir(),'tiny-postman-'));
  try {
    generate(temp);
    if (mode !== 'generate') push(temp,mode,cache);
    if (mode === 'apply') verifyCloud(undefined,cache,temp);
  } finally {
    rmSync(temp,{ recursive: true,force: true });
  }
} else throw new Error('Expected generate, preview, apply, verify or guide');
