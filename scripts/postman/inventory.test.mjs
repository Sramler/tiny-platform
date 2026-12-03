import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { build } from './inventory.mjs';

const ann = (name, args = {}) => ({ name, args });
const method = (name, ...annotations) => ({ name, annotations, parameters: [], returnType: 'void', line: 1, doc: '' });
const cls = (name, methods, annotations = [], parent = '') => ({ name, package: 'example',
  source: 'module/src/main/java/' + name + '.java', methods, annotations, extends: parent, modifiers: [] });
const controller = ann('RestController');
function inventory(...classes) {
  const root = mkdtempSync(join(tmpdir(),'postman-test-'));
  try {
    for (const c of classes) {
      const path = join(root,c.source);
      mkdirSync(dirname(path),{ recursive: true });
      writeFileSync(path,c.name);
    }
    return build(root,{ classes, sourceFiles: classes.length });
  } finally {
    rmSync(root,{ recursive: true,force: true });
  }
}

test('inherited routes use the concrete controller prefix', () => {
  const base = cls('Base',[method('list',ann('GetMapping'))]);
  const child = cls('Tenant',[],[controller,ann('RequestMapping',{ value: '/tenant' })],'Base');
  const other = cls('Platform',[],[controller,ann('RequestMapping',{ value: '/platform' })],'Base');
  const { routes } = inventory(base,child,other);
  assert.deepEqual(routes.map(r => r.path), ['/platform','/tenant']);
  assert.ok(routes.every(r => r.source === base.source));
});
test('route aliases and methods expand the Cartesian product', () => {
  const mapping = ann('RequestMapping',{ path: ['/x','/y'], method: ['GET','POST'].map(v => ({ expression: 'RequestMethod.' + v })) });
  const c = cls('Aliases',[method('read',mapping)],[controller,ann('RequestMapping',{ value: ['/a','/b'] })]);
  assert.equal(inventory(c).uniqueMethodPaths,8);
});
test('an unresolved path fails generation', () => {
  const c = cls('Dynamic',[method('read',ann('GetMapping',{ value: { expression: 'Routes.PATH' } }))],[controller]);
  assert.throws(() => inventory(c),/Unresolved mapping path/);
});
test('conditions and deprecation are retained', () => {
  const c = cls('Optional',[method('read',ann('GetMapping',{ value: '/optional' }),ann('Deprecated'))],
    [controller,ann('ConditionalOnProperty',{ name: 'feature', havingValue: 'true' })]);
  const [route] = inventory(c).routes;
  assert.equal(route.deprecated,true);
  assert.equal(route.conditions[0].args.name,'feature');
});
test('an override replaces the inherited mapping', () => {
  const base = cls('Base',[method('read',ann('GetMapping',{ value: '/old' }))]);
  const child = cls('Child',[method('read',ann('GetMapping',{ value: '/new' }))],[controller],'Base');
  assert.deepEqual(inventory(base,child).routes.map(r => r.path),['/new']);
});
