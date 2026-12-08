import assert from 'node:assert/strict';
import { readdirSync, readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { compileFunction } from 'node:vm';
import { hash } from './inventory.mjs';
import { normalizePath, uuid } from './collections.mjs';

export const read = path => readFileSync(path, 'utf8');
export const json = path => JSON.parse(read(path));
export function write(path, value) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, JSON.stringify(value, null, 2) + '\n');
}
export function* files(dir, ignore = new Set()) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (ignore.has(entry.name)) continue;
    const path = join(dir, entry.name);
    if (entry.isDirectory()) yield* files(path, ignore);
    else if (entry.isFile()) yield path;
  }
}
export function* leaves(items, key) {
  for (const item of items) {
    if (item[key]) yield* leaves(item[key], key);
    else yield item;
  }
}

const grpcDescription = '全部仓库 protobuf RPC。编号服务须启用 tiny.numbering.grpc.enabled，使用独立 Bearer 凭据与最终 PBAC；调度 Job 为 opt-in 示例。未启动这些服务，也未执行业务写入。地址默认未配置，避免误发。';
const numberingReadExamples = {
  ListExternalNumbers: { aggregateType: 'invoice', aggregateId: '42' },
  ListBusinessRelations: { aggregateType: 'invoice', aggregateId: '42' },
  ListRegulatoryEntries: { ledgerBook: 'demo-book', fiscalPeriod: '2026-12', limit: 20 },
};
const documentNumber = {
  value: 'INV-202612-00042', sequence: '42', periodKey: '202612',
  partitionKey: '', ruleVersion: 1, allocationId: '42',
};
const createdAt = '2026-12-02T05:00:00Z';
const external = {aggregateType:'invoice', aggregateId:'invoice-42', externalSystem:'demo-erp',
  externalType:'bill', externalNumber:'DEMO-BILL-42', requestId:'demo-external-42'};
const relation = {relationType:'PUSH', sourceType:'invoice', sourceId:'invoice-42',
  targetType:'order', targetId:'order-42', requestId:'demo-link-42'};
const posting = {ruleCode:'invoice', requestId:'demo-post-42', ledgerBook:'demo-book',
  fiscalPeriod:'2026', businessType:'invoice', businessId:'invoice-42'};
const governance = {id:'12', ledgerEntryId:'7', actionType:'VOID', status:'PENDING',
  reason:'演示作废申请', requestedBy:'requester-demo', requestedAt:createdAt};
const numberingCommandExamples = {
  RegisterExternalNumber: {
    request: {...external, metadata:{}},
    response: {...external, id:'ext-42', metadataJson:'{}', createdAt},
    prerequisite: '登记实际业务对象的外部编号，metadata 为字符串键值映射。',
  },
  LinkBusinessNumber: {
    request: {...relation, metadata:{}},
    response: {...relation, id:'relation-42', metadataJson:'{}', createdAt},
    prerequisite: '对来源和目标对象分别取得授权。relationType 使用枚举名称，例如 PUSH。',
  },
  PostRegulatoryNumber: {
    request: {...posting, variables:{}},
    response: {id:'7', allocationId:'42', number:documentNumber.value, ruleCode:posting.ruleCode,
      ledgerBook:posting.ledgerBook, fiscalPeriod:posting.fiscalPeriod, businessType:posting.businessType,
      businessId:posting.businessId, status:'POSTED', postedBy:'requester-demo', postedAt:createdAt},
    prerequisite: '使用已配置的监管规则、账簿和会计期间。',
  },
  RequestRegulatoryAction: {
    request: {ledgerEntryId:'7', actionType:'VOID', reason:governance.reason, requestId:'demo-void-request'},
    response: governance,
    prerequisite: '目标须为 POSTED 账簿记录。actionType 为 VOID 或 REVERSE，成功创建待审批申请。',
  },
  ApproveRegulatoryAction: {
    request: {governanceRequestId:'12', requestId:'demo-approve'},
    response: {...governance, status:'APPROVED', approvedBy:'reviewer-demo', decidedAt:'2026-12-02T05:01:00Z'},
    prerequisite: '示例处理 VOID 申请。由有审批权的独立审批人执行，REVERSE 还需提供冲销业务字段。',
  },
  RejectRegulatoryAction: {
    request: {governanceRequestId:'12', reason:'保留已入账记录', requestId:'demo-reject'},
    response: {...governance, status:'REJECTED', approvedBy:'reviewer-demo', decidedAt:'2026-12-02T05:01:00Z'},
    prerequisite: '由有审批权的独立审批人拒绝待决申请。示例是批准之外的独立场景。',
  },
  GenerateAndBind: {
    request: {ruleCode:'invoice', requestId:'demo-generate-42', businessType:'invoice', businessId:'invoice-42', variables:{}},
    response: documentNumber,
    prerequisite: '规则须启用自动生成，且授权对目标单据分配并绑定编号。',
  },
  RegisterManualAndBind: {
    request: {ruleCode:'invoice', requestId:'demo-manual-42', businessType:'invoice', businessId:'invoice-42', number:'INV-MANUAL-42', reason:'演示手工登记'},
    response: {...documentNumber, value:'INV-MANUAL-42', sequence:'0', periodKey:'MANUAL'},
    prerequisite: '规则须允许手工登记，目标编号须满足该规则。',
  },
  Reserve: {
    request: {ruleCode:'invoice', requestId:'demo-reserve-42', businessType:'invoice', variables:{}, expiresAt:'2030-01-01T00:00:00Z'},
    response: documentNumber,
    prerequisite: '使用允许预留的规则，将 expiresAt 改为实际允许的未来时间。',
  },
  Bind: {
    request: {allocationId:'42', businessType:'invoice', businessId:'invoice-42', requestId:'demo-bind-42'},
    response: documentNumber,
    prerequisite: '从预留结果取得 allocationId，并确认预留仍可绑定到目标单据。',
  },
  Release: {
    request: {allocationId:'42', reason:'演示释放预留', requestId:'demo-release-42'},
    response: {},
    prerequisite: '选择允许释放的编号分配。成功返回 google.protobuf.Empty。',
  },
  VoidNumber: {
    request: {allocationId:'42', reason:'演示作废编号', requestId:'demo-void-42'},
    response: {},
    prerequisite: '选择允许作废的编号分配。成功返回 google.protobuf.Empty。',
  },
  Replace: {
    request: {originalAllocationId:'42', ruleCode:'invoice', requestId:'demo-replace-42', reason:'演示重新编号', variables:{}},
    response: {...documentNumber, allocationId:'43', sequence:'43', value:'INV-202612-00043'},
    prerequisite: '选择允许替换的原分配和适用规则。响应是新分配。',
  },
};
export function grpc(root, target) {
  const inventory = [];
  write(join(target, '.resources/definition.yaml'), { $kind: 'collection', id: uuid('grpc'),
    name: 'tiny-platform · gRPC', description: grpcDescription, variables: { numberingGrpcUrl: '', demoGrpcUrl: '', allowGrpcWrites: 'false' } });
  const skip = new Set(['target','node_modules','.git','.idea']);
  for (const file of [...files(root, skip)].filter(f => f.endsWith('.proto')).sort()) {
    const text = read(file), source = relative(root, file);
    const pack = text.match(/\bpackage\s+([\w.]+)\s*;/)?.[1];
    const demo = source.startsWith('examples/');
    const messages = new Map([...text.matchAll(/\bmessage\s+(\w+)\s*\{([^{}]*(?:\{[^{}]*\}[^{}]*)*)\}/g)].map(([, name, body]) => [name,body]));
    const messageFields = type => [...(messages.get(type) ?? '').matchAll(/\b(repeated\s+)?(map\s*<[^>]+>|[\w.]+)\s+(\w+)\s*=\s*\d+/g)]
      .map(([, repeated, kind, name]) => ({ repeated: Boolean(repeated), kind, name,
        key: name.replace(/_([a-z])/g, (_, c) => c.toUpperCase()) }));
    const describeMessage = type => {
      if (type === 'google.protobuf.Empty') return '空消息 {}';
      if (type === 'google.protobuf.StringValue') return 'ProtoJSON 字符串';
      const fields = messageFields(type);
      assert.ok(fields.length, 'Missing protobuf fields for ' + type + ' in ' + source);
      return fields.map(({key, kind, repeated}) => key + '（' + kind + (repeated ? ' 数组' : '') + '）').join('、');
    };
    for (const [, service, content] of text.matchAll(/\bservice\s+(\w+)\s*\{([^}]+)\}/g)) {
      assert.ok(pack, 'Missing package in ' + source);
      const qualified = pack + '.' + service;
      const folder = join(target, qualified);
      write(join(folder, '.resources/definition.yaml'), { $kind: 'collection', id: uuid(qualified), name: qualified });
      const methods = [...content.matchAll(/\brpc\s+(\w+)\s*\(\s*([\w.]+)\s*\)\s*returns\s*\(\s*([\w.]+)\s*\)/g)];
      assert.equal(methods.length, [...content.matchAll(/\brpc\s+\w+\s*\(/g)].length, 'Unsupported RPC declaration in ' + source);
      for (const [, method, input, output] of methods) {
        const methodPath = qualified + '/' + method;
        const sample = {};
        for (const { repeated, kind, key } of messageFields(input)) {
          let value = '{{' + key + '}}';
          if (kind.startsWith('map')) value = {};
          else if (kind === 'bool') value = false;
          else if (/^(int|uint|sint|fixed|sfixed)64$/.test(kind)) value = '0';
          else if (/^(int|uint|sint|fixed|sfixed)/.test(kind)) value = 0;
          sample[key] = repeated ? [value] : value;
        }
        const item = { $kind: 'grpc-request', id: uuid(methodPath),
          description: ['来源：' + source, '输入：' + input + ' · ' + describeMessage(input), '输出：' + output + ' · ' + describeMessage(output),
            demo ? '可选调度示例，必须先启动示例服务。' : '启用条件 tiny.numbering.grpc.enabled=true；authorization metadata 必须为单一 Bearer，JWT typ 为 at+jwt，aud 为 urn:tiny-platform:resource:numbering-api。每次回调重验身份与最终 PBAC。',
            '消息是编辑模板，发送前填写实际业务值与清理措施。'].join('\n'),
          url: demo ? '{{demoGrpcUrl}}' : '{{numberingGrpcUrl}}', methodPath, methodDescriptor: text,
          message: { content: JSON.stringify(input === 'google.protobuf.StringValue' ? '{{demoPayload}}' : sample, null, 2) },
          metadata: demo ? [] : [{ key: 'authorization', value: 'Bearer {{numberingGrpcToken}}' }],
          settings: { secureConnection: true, strictSSL: true } };
        if (!method.startsWith('List')) item.scripts = [{ type: 'beforeInvoke', language: 'text/javascript',
          code: "if (pm.variables.get('allowGrpcWrites') !== 'true') { throw new Error('Set allowGrpcWrites=true only for an explicitly prepared invocation'); }" }];
        const readExample = numberingReadExamples[method];
        const demoExample = qualified === 'tiny.demo.Job' && method === 'Execute';
        const example = demoExample ? {
          request: JSON.stringify({secret:'{{demoServiceSecret}}', id:42, attempt:1, op:'query'}),
          response: JSON.stringify({phase:'UNKNOWN', remoteId:'42:1', result:null, errorCode:'DEMO_STATE_MISSING'}),
          prerequisite: 'StringValue 包装 JSON 字符串。以本地私有变量提供示例服务密钥。查询未登记的任务时，传输成功但业务状态为 UNKNOWN。',
        } : qualified === 'tiny.numbering.v1.NumberingService' &&
          (readExample ? {request:readExample, response:{items:[]}} : numberingCommandExamples[method]);
        if (example) {
          if (demoExample) {
            assert.equal(input, 'google.protobuf.StringValue');
            assert.equal(output, input);
          } else {
            assert.ok(Object.keys(example.request).every(key => Object.hasOwn(sample, key)), methodPath);
            const outputKeys = new Set(messageFields(output).map(({key}) => key));
            assert.ok(Object.keys(example.response).every(key => outputKeys.has(key)), methodPath);
          }
          const location = '.resources/' + method + '.resources/examples';
          item.examples = './' + location;
          item.description += '\n使用已获授权的业务对象。保存的示例使用虚构数据。';
          if (example.prerequisite) item.description += '\n' + example.prerequisite;
          if (method === 'ListRegulatoryEntries') {
            item.description += '\nlimit 为 0 或未提供时，服务端使用 200。以有账簿权限的 TENANT 会话申请编号令牌，填写本地 numberingGrpcToken，预期 gRPC OK (0)。使用平台令牌在本地替换同一变量后重发，预期 UNAUTHENTICATED (16)。验证完成后清理本次使用的本地令牌。';
            write(join(folder, location, 'wrong-audience.example.yaml'), {
              $kind:'grpc-example',id:uuid(methodPath+':wrong-audience'),name:'平台令牌被拒绝（受众隔离）',
              request:{message:{content:JSON.stringify(example.request,null,2)}},
              response:{code:16,messages:[]},
            });
          }
          const scenario = readExample ? 'empty-result' : 'success';
          write(join(folder, location, scenario + '.example.yaml'), {
            $kind: 'grpc-example', id: uuid(methodPath + ':' + scenario), name: readExample ? '查询成功，结果为空' : '成功响应（示例数据）',
            request: { message: { content: JSON.stringify(example.request, null, 2) } },
            response: { code: 0, messages: [{ id: uuid(methodPath + ':' + scenario + ':message'), type: 'incoming',
              content: JSON.stringify(example.response, null, 2) }] },
          });
        }
        write(join(folder, method + '.request.yaml'), item);
        inventory.push({ methodPath, requestId: item.id, source, sourceDigest: hash(text), input, output,
          status: demo ? 'optional-demo' : 'conditional-service', ...(example ? { successExample: true } : {}) });
      }
    }
  }
  return inventory;
}

export function verify(root) {
  const inventory = name => json(join(root, 'postman/inventory', name + '.json'));
  const source = inventory('source-routes'), all = inventory('all-http-routes'), coverage = inventory('collection-coverage'), rpc = inventory('grpc-routes').rpcs;
  assert.equal(source.sourceDigest, all.sourceDigest);
  assert.equal(source.sourceDigest, coverage.sourceDigest);
  const routes = new Map(all.routes.map(r => [r.id,r]));
  assert.equal(routes.size, all.routes.length);
  for (const route of source.routes) assert.ok(routes.has(route.id), route.id);
  assert.deepEqual(new Set(routes.keys()), new Set(coverage.requests.map(r => r.routeId)));
  const requests = new Map(), collections = {};
  for (const file of files(join(root,'postman/exports'))) {
    const value = json(file);
    const items = [...leaves(value.item, 'item')];
    collections[value.info.name] = items.length;
    for (const item of items) {
      assert.ok(!requests.has(item.id), item.id);
      requests.set(item.id, item);
    }
  }
  assert.deepEqual(new Set(requests.keys()),
    new Set([...coverage.requests.map(link => link.requestId), ...coverage.scenarioRequestIds, ...(coverage.aliasRequestIds ?? [])]));
  let guarded = 0;
  let checkedHttpScripts = 0;
  for (const id of [...coverage.scenarioRequestIds, ...(coverage.aliasRequestIds ?? [])]) {
    for (const {script} of requests.get(id).event ?? []) {
      compileFunction(script.exec.join('\n'), [], { filename: requests.get(id).name });
      checkedHttpScripts++;
    }
  }
  for (const link of coverage.requests) {
    const route = routes.get(link.routeId), item = requests.get(link.requestId);
    assert.equal(item.request.method, route.method);
    assert.equal(item.request.url.raw.split('?')[0], (route.module === 'tiny-web' ? '{{tinyWebBaseUrl}}' : '{{baseUrl}}') + normalizePath(route.path));
    for (const {listen,script} of item.event ?? []) {
      compileFunction(script.exec.join('\n'), [], { filename: route.method + ' ' + route.path + ' ' + listen });
      checkedHttpScripts++;
    }
    const hasGuard = item.event?.some(event => {
      if (event.listen !== 'prerequest') return false;
      const script = event.script.exec.join('\n');
      return script.includes("pm.variables.get('allowWrites') !== 'true'") && script.includes('pm.execution.skipRequest()');
    }) ?? false;
    if (route.method === 'POST' && route.path === '/login' && route.module !== 'tiny-web') {
      const script = item.event?.find(event=>event.listen==='prerequest')?.script.exec.join('\n') ?? '';
      assert.ok(!script.includes('allowWrites') && script.includes('{{baseUrl}}/csrf')
        && script.includes('pm.request.headers.upsert'), 'Login must acquire CSRF without the write guard');
    } else if (!['GET','HEAD','OPTIONS'].includes(route.method) || route.requiresOptIn) assert.ok(hasGuard, route.id);
    if (hasGuard) guarded++;
  }
  const nativeIds = [...files(join(root,'postman/collections'))].filter(f => f.endsWith('.request.yaml')).map(f => {
    const text = read(f);
    return text.startsWith('{') ? JSON.parse(text).id : text.match(/^id: ['"]?([\da-f-]+)/m)?.[1];
  });
  assert.equal(nativeIds.length, new Set(nativeIds).size);
  assert.deepEqual(new Set(nativeIds), new Set([...requests.keys(), ...rpc.map(r => r.requestId)]));
  const isSuccessExample = (route,{code,header}) => {
    if (code >= 200 && code < 300) return true;
    if (code !== 302) return false;
    const location = header?.find(({key}) => key.toLowerCase() === 'location')?.value;
    if (!location) return false;
    const expected = {
      '/login':'/',
      '/auth/logout':'/login?logout',
      '/self/security/totp/check-form':'/bootstrap?redirect=%2F',
      ...(route.module === 'tiny-web' ? {'/login':'http://localhost:8080/','/logout':'http://localhost:8080/login?logout'} : {}),
    };
    if (route.method === 'POST' && location === expected[route.path]) return true;
    if (!route.protocol || !['GET','POST'].includes(route.method)) return false;
    const callback = URL.parse(location);
    if (callback?.hostname !== 'client.example.invalid' || !callback.searchParams.get('state')) return false;
    if (route.path.endsWith('/oauth2/authorize')) return callback.pathname === '/callback' && !!callback.searchParams.get('code');
    return route.path.endsWith('/connect/logout') && callback.pathname === '/signed-out';
  };
  const missingHttpSuccessExamples = coverage.requests
    .filter(({requestId, routeId}) => !(requests.get(requestId).response ?? []).some(example => isSuccessExample(routes.get(routeId),example)))
    .map(({routeId}) => routeId);
  const missingHttpResponseExamples = coverage.requests
    .filter(({requestId}) => !requests.get(requestId).response?.length)
    .map(({routeId}) => routeId);
  const missingHttpAssertions = coverage.requests
    .filter(({requestId}) => !(requests.get(requestId).event ?? []).some(({listen}) => listen === 'test'))
    .map(({routeId}) => routeId);
  const documentedWorkflowDisabledResponses = coverage.requests
    .filter(({routeId,requestId}) => routes.get(routeId).controller.endsWith('.ProcessDisabledFallbackController')
      && (requests.get(requestId).response ?? []).some(({code,body}) =>
        code === 503 && JSON.parse(body).error === 'workflow_engine_disabled'))
    .map(({routeId}) => routeId);
  write(join(root,'postman/inventory/example-gaps.json'), {
    missingHttpResponseExamples,
    missingHttpSuccessExamples,
    documentedWorkflowDisabledResponses,
    missingHttpAssertions,
    missingGrpcSuccessExamples: rpc.filter(r => !r.successExample).map(({methodPath}) => methodPath),
  });
  const report = { sourceDigest: source.sourceDigest, sourceHttpRoutes: source.routes.length, httpRequests: requests.size,
    scenarioRequests: coverage.scenarioRequestIds.length,
    grpcRequests: rpc.length, totalRequests: nativeIds.length, guardedHttpRequests: guarded, checkedHttpScripts, collections,
    runtimeMvcMethodPaths: all.runtimeMvcMethodPaths, runtimeSnapshot: all.runtimeCollectedAt, result: 'pass' };
  write(join(root,'postman/inventory/coverage-report.json'), report);
  return report;
}
