import assert from 'node:assert/strict';
import { test } from 'node:test';
import { verifyHttpNamesAndOrder } from './http-sync-verification.mjs';

const workspace = 'fixture-workspace';
const collection = 'fixture-collection';

function fixture() {
  const current = {id:'current', name:'1. Current user', method:'GET', url:'{{baseUrl}}/current'};
  const menu = {id:'menu', name:'2. Menu tree', method:'GET', url:'{{baseUrl}}/menu'};
  const logout = {id:'logout', name:'3. Logout', method:'POST', url:'{{baseUrl}}/logout'};
  const movedMenu = {...menu,name:'1. Moved menu tree'};
  const original = [
    {id:'workbench',name:'Workbench',items:[current,menu,logout]},
    {id:'checks',name:'Checks',items:[]},
  ];
  const moved = [
    {id:'workbench',name:'Workbench',items:[current,logout]},
    {id:'checks',name:'Checks',items:[movedMenu]},
  ];
  return {original,moved,menu,movedMenu};
}

function generated(items) {
  return items.map(item => item.items
    ? {name:item.name,item:generated(item.items)}
    : {name:item.name,request:{method:item.method,url:{raw:item.url}}});
}

function simulatedReadback(before, events, {persist = true} = {}) {
  const cloud = structuredClone(before);
  return {
    workspace,
    postman(args) {
      events.push(args);
      if (!persist) return;
      const target = cloud.items.flatMap(folder => folder.items).find(item => item.id === args[3]);
      assert.ok(target, 'Update must identify an existing request by cloud ID');
      target.name = args[9];
    },
    get() {
      events.push('read back');
      return cloud;
    },
  };
}

test('repairs a moved request with a stale name in both directions and rechecks order', () => {
  const {original,moved,menu,movedMenu} = fixture();
  for (const [expected, stale, desired] of [[moved,menu,movedMenu],[original,movedMenu,menu]]) {
    const items = structuredClone(expected);
    items.flatMap(folder => folder.items).find(item => item.id === stale.id).name = stale.name;
    const before = {id:collection,items};
    const local = {info:{name:'Fixture'},item:generated(expected)};
    const events = [];
    const result = verifyHttpNamesAndOrder(local,before,simulatedReadback(before,events));
    assert.equal(result.correctedNames,1);
    assert.deepEqual(result.cloud,{id:collection,items:expected});
    assert.deepEqual(events,[
      ['collection','request','update','menu','--collection',collection,
        '--workspace',workspace,'--rename',desired.name,'--json'],
      'read back',
    ]);
    assert.deepEqual(verifyHttpNamesAndOrder(local,result.cloud),{cloud:result.cloud,correctedNames:0});
  }
});

test('rejects reordered siblings before applying any corrections', () => {
  const {original} = fixture();
  const items = structuredClone(original);
  items[0].items[0].name = 'Old current user';
  [items[0].items[1],items[0].items[2]] = [items[0].items[2],items[0].items[1]];
  const local = {info:{name:'Fixture'},item:generated(original)};
  const before = {id:collection,items};
  const events = [];
  assert.throws(() => verifyHttpNamesAndOrder(local,before,simulatedReadback(before,events)),/order/);
  assert.deepEqual(events,[]);
  assert.throws(() => verifyHttpNamesAndOrder(local,before),assert.AssertionError);
});

test('fails if a rename succeeds at the command level but the next read still has the old name', () => {
  const {moved,menu} = fixture();
  const items = structuredClone(moved);
  items[1].items[0].name = menu.name;
  const local = {info:{name:'Fixture'},item:generated(moved)};
  const before = {id:collection,items};
  const events = [];
  assert.throws(() => verifyHttpNamesAndOrder(local,before,simulatedReadback(before,events,{persist:false})),
    assert.AssertionError);
  assert.equal(events.at(-1),'read back');
});
