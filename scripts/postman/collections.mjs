import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { annotation, compare } from './inventory.mjs';
import { oauthRenameSteps } from './oauth-rename.mjs';
import { approvalLifecycleSteps } from './approval-lifecycle.mjs';
import { exportTestDataScenarios } from './export-test-data.mjs';
import { createExportFlowRequests, exportFlowRequestFolderName } from './export-flow-requests.mjs';

const namespace = Buffer.from('3daf588a80504c2ba222969119132a3a', 'hex');
export function uuid(name) {
  const bytes = createHash('sha1').update(namespace).update(name).digest().subarray(0, 16);
  bytes[6] = (bytes[6] & 15) | 80;
  bytes[8] = (bytes[8] & 63) | 128;
  return bytes.toString('hex').replace(/^(........)(....)(....)(....)/, '$1-$2-$3-$4-');
}

const domains = {
  'tiny-access-control-web': '授权与资源', 'tiny-identity-access-web': '身份与账号',
  'tiny-identity-access-oauth-server': '认证与会话', 'tiny-tenant-management-web': '租户治理',
  'tiny-workforce': '组织', 'tiny-audit': '审计', 'tiny-dict': '字典', 'tiny-numbering': '编号',
  'tiny-export': '导出', 'tiny-scheduling': '调度', 'tiny-workflow': '工作流', 'tiny-idempotent': '幂等',
  'tiny-web': '独立 tiny-web 应用', framework: '框架与协议'
};
const starts = (s, list) => list.some(prefix => s.startsWith(prefix));
const ends = (s, list) => list.some(suffix => s.endsWith(suffix));
const variable = key => '{{' + key + '}}';
const pair = (key, value) => ({ key, value });
const identitySpec = JSON.parse(readFileSync(new URL('../../postman/specs/identity-projections.openapi.json', import.meta.url), 'utf8'));
const exportDeliverySpec = JSON.parse(readFileSync(new URL('../../postman/specs/export-delivery.openapi.json', import.meta.url), 'utf8'));
const demoGenerationSpec = JSON.parse(readFileSync(new URL('../../postman/specs/demo-generation.openapi.json', import.meta.url), 'utf8'));
const generationInputSchema = demoGenerationSpec.components.schemas.GenerationInput;

function addIdentityResponse(route, item, add, exampleName) {
  const operation = identitySpec.paths[route.path][route.method.toLowerCase()];
  const response = operation.responses['200'].content['application/json'];
  const schema = { ...response.schema, allOf: [identitySpec.components.schemas.AuthorizationFields] };
  item.request.description += '\n\n' + operation.description;
  saveExample(route, item, exampleName, 200, 'OK', response.example);
  add('test', [
    "pm.test('响应成功', () => pm.response.to.have.status(200));",
    "pm.test('业务权限、认证方式与角色符合契约', () => {",
    '  pm.response.to.have.jsonSchema(' + JSON.stringify(schema, null, 2) + ');',
    '});',
  ]);
}

const quotes = value => String.fromCharCode(96) + value + String.fromCharCode(96);
const describeJson = value => {
  if (Array.isArray(value)) return '[' + value.map(describeJson).join(', ') + ']';
  if (value && typeof value === 'object') return '{' + Object.entries(value).map(([k, v]) => JSON.stringify(k) + ': ' + describeJson(v)).join(', ') + '}';
  return JSON.stringify(value);
};

function group({ path, module, protocol }) {
  let scope = '租户及业务控制面';
  if (module === 'tiny-web') scope = '独立应用';
  else if (protocol) scope = '认证与本人会话';
  else if (module === 'framework') scope = '运维与条件接口';
  else if (path.startsWith('/platform/')) scope = '平台控制面';
  else if (starts(path, ['/self/', '/auth/']) || ['/csrf', '/login', '/'].includes(path)) scope = '认证与本人会话';
  else if (starts(path, ['/demo/', '/console', '/metrics/', '/idempotent']) || path.includes('token-debug')) scope = '运维与条件接口';
  if (!(module in domains)) throw new Error('Unknown API module: ' + module);
  if (module === 'tiny-export' && (path === '/demo/export-usage' || path.startsWith('/demo/export-usage/'))) {
    return [scope, '导出测试数据', '生成与数据维护'];
  }
  const segments = path.split('/').filter(p => p && !p.startsWith('{'));
  if (['platform', 'sys', 'self'].includes(segments[0])) segments.shift();
  return [scope, domains[module], segments.slice(0,2).join('/') || 'root'];
}

function types(classes) {
  const byName = new Map(classes.map(c => [c.package + '.' + c.name, c]));
  function resolve(name, owner) {
    const direct = [name, owner.package + '.' + name, owner.package + '.' + owner.name + '.' + name];
    for (const imp of owner.imports) {
      const path = imp.replace(/^import /, '').trim().replace(/;$/, '');
      if (path.endsWith('.*')) direct.push(path.slice(0,-1) + name);
      else if (path.split('.').at(-1) === name.split('.')[0]) direct.push(path + name.slice(name.split('.')[0].length));
    }
    for (const key of direct) if (byName.has(key)) return byName.get(key);
    const matches = classes.filter(c => (c.package + '.' + c.name).endsWith('.' + name));
    if (matches.length === 1) return matches[0];
  }
  function sample(type, owner, seen = [], fieldPath = []) {
    const key = fieldPath.length ? fieldPath.join('_') : 'requestValue';
    const name = type.replace(/@[\w.]+(?:\([^)]*\))?\s*/g, '').trim();
    if (['String', 'UUID', 'java.util.UUID', 'CharSequence'].includes(name)) return variable(key);
    if (['boolean', 'Boolean'].includes(name)) return false;
    if (/^(int|long|Integer|Long|short|Short|byte|Byte|double|float|Double|Float|BigDecimal|BigInteger)$/.test(name)) return 0;
    if (name.endsWith('[]')) return [sample(name.slice(0,-2), owner, seen, fieldPath)];
    if (starts(name, ['List<', 'Set<', 'Collection<'])) return [sample(name.slice(name.indexOf('<')+1,-1), owner, seen, fieldPath)];
    if (starts(name, ['Map<', 'java.util.Map<'])) return {};
    if (name.startsWith('Optional<')) return sample(name.slice(9,-1), owner, seen, fieldPath);
    const definition = resolve(name, owner);
    if (!definition || seen.includes(name) || seen.length >= 5) return variable(key);
    if (definition.kind === 'ENUM') return definition.fields.find(f => f.modifiers.includes('static'))?.name ?? variable(key);
    return Object.fromEntries(definition.fields.filter(f => !f.modifiers.includes('static') && !annotation(f,'JsonIgnore'))
      .map(f => {
        const label = annotation(f, 'JsonProperty')?.value ?? f.name;
        return [label, sample(f.type, definition, [...seen,name], [...fieldPath,label])];
      }));
  }
  function fields(type, owner) {
    const definition = resolve(type, owner);
    if (!definition || definition.kind === 'ENUM') return [];
    return definition.fields.filter(f => !f.modifiers.includes('static') && !annotation(f,'JsonIgnore')).map(f => {
      const json = annotation(f, 'JsonProperty');
      const constraints = f.annotations.filter(a => /^(NotNull|NotBlank|NotEmpty|Size|Min|Max|Positive|PositiveOrZero|Negative|NegativeOrZero|Pattern|Email|DecimalMin|DecimalMax)$/.test(a.name));
      const required = json?.required === true ? '，JSON 必填' : '';
      const validation = constraints.length ? '，校验声明 ' + quotes(describeJson(constraints)) : '';
      return '- ' + quotes(json?.value ?? f.name) + '：' + quotes(f.type) + required + validation;
    });
  }
  function declared(route) {
    return classes.find(c => c.source === route.source && c.methods.some(m => m.name === route.handler))
      ?? byName.get(route.controller) ?? { package: '', name: route.controller, imports: [] };
  }
  return { resolve, sample, fields, declared };
}

function protocolBody(route, request) {
  const { path, method } = route;
  let fields;
  if (path === '/login' && method === 'POST') {
    fields = [pair('username', variable('username')), pair('password', variable('password'))];
    if (route.module !== 'tiny-web') fields.push({ ...pair('tenantCode', variable('tenantCode')), disabled: true,
      description: '租户登录时显式启用；省略表示尝试平台登录，后端仍校验资格。' });
  } else if (ends(path, ['/oauth2/token', '/oauth2/introspect', '/oauth2/revoke'])) {
    fields = path.endsWith('/token') ? [pair('grant_type',variable('grantType')), pair('code',variable('authorizationCode')),
      pair('redirect_uri',variable('redirectUri')), pair('code_verifier',variable('codeVerifier'))]
      : [pair('token',variable('protocolToken')), pair('token_type_hint','access_token')];
    request.auth = { type: 'basic', basic: [pair('username',variable('clientId')),pair('password',variable('clientSecret'))] };
  } else if (path.endsWith('/userinfo')) request.auth = { type: 'bearer', bearer: [pair('token',variable('oidcAccessToken'))] };
  if (fields) request.body = { mode: 'urlencoded', urlencoded: fields };
}

export const normalizePath = path => path.replace(/\{([^}:]+)(?::[^}]+)?\}/g, ':$1').replaceAll('**', ':remainingPath');
function saveExample(route, item, name, code, status, body, input) {
  const originalRequest = structuredClone(item.request);
  if (input) originalRequest.body.raw = JSON.stringify(input, null, 2);
  item.response.push({id:uuid(route.id + ':example:' + name), name, code, status, originalRequest,
      header:body === undefined ? [pair('Cache-Control','no-store')]
        : [pair('Content-Type','application/json'), pair('Cache-Control','no-store')],
      body:body === undefined ? '' : JSON.stringify(body, null, 2)});
}

function numberingInterventionContract(route, item, add) {
  if (route.method !== 'POST') return;
  const action = route.path.match(/^\/sys\/numbering\/numbers\/\{allocationId\}\/(release|void)$/)?.[1];
  if (!action) return;
  const label = action === 'release' ? '释放' : '作废';
  const input = {requestId:'demo-number-' + action + '-42', reason:'演示' + label + '编号'};
  item.request.description += '\n\n路径 allocationId 必填，为已存在的正整数分配 ID。使用有权' + label
    + '目标的 Session 和同一会话的 CSRF token。requestId 和 reason 必填；成功返回 204，无响应体。示例 ID 仅作演示。';
  saveExample(route, item, label + '成功', 204, 'No Content', undefined, input);
  item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('编号操作成功且响应体为空', () => { pm.response.to.have.status(204); pm.expect(pm.response.text()).to.eql(''); });"]);
}

const numberingReadSamples = new Map([
  ['/sys/numbering/rules', {query:{offset:'0', limit:'20'}, notes:'offset 为非负整数，默认 0。limit 取 1–200，默认 50。'}],
  ['/sys/numbering/rules/audit', {query:{limit:'20', afterId:'0'}, notes:'ruleCode 和 action 可省略。limit 取 1–200，默认 50。afterId 为非负整数，默认 0。'}],
  ['/sys/numbering/rules/{ruleCode}/versions', {path:{ruleCode:'invoice'}, notes:'ruleCode 是实际编号规则编码。当前请求返回该规则的版本列表。'}],
  ['/sys/numbering/numbers', {query:{limit:'20', afterId:'0'}, notes:'limit 取 1–200，默认 50。afterId 默认为 0，下一页使用上一页最后一条记录的分配 ID。createdFrom 含边界，createdTo 不含边界，使用 ISO 日期时间。'}],
  ['/sys/numbering/numbers/sequence-states', {query:{limit:'20', afterId:'0'}, notes:'ruleCode 可省略。limit 取 1–200，默认 50。afterId 默认为 0，下一页使用上一页最后一条记录的 ID。'}],
  ['/sys/numbering/numbers/{allocationId}/history', {path:{allocationId:'42'}, notes:'allocationId 必须是正整数。请从编号台账选择当前作用域有权读取的分配。'}],
  ['/sys/numbering/business-flow/{aggregateType}/{aggregateId}/external-numbers', {path:{aggregateType:'invoice', aggregateId:'invoice-42'}, notes:'使用实际业务对象的类型和标识，返回该对象的外部编号映射。'}],
  ['/sys/numbering/business-flow/{aggregateType}/{aggregateId}/relations', {path:{aggregateType:'invoice', aggregateId:'invoice-42'}, notes:'使用实际业务对象的类型和标识，返回该对象的编号关系。'}],
  ['/sys/numbering/regulatory/entries', {query:{ledgerBook:'demo-book', fiscalPeriod:'2026', limit:'20'}, notes:'ledgerBook 和 fiscalPeriod 必填。使用已配置的账簿和会计期间，limit 默认 200。'}],
]);

function numberingReadContract(route, item, add) {
  if (route.method !== 'GET') return;
  const sample = numberingReadSamples.get(route.path);
  if (!sample) return;
  item.request.description += '\n\n' + sample.notes
    + ' 使用具备相应编号读取权限的会话。保存的示例展示成功且没有匹配记录的情况。';
  item.request.header.push(pair('Accept', 'application/json'));
  saveExample(route, item, '查询成功，结果为空', 200, 'OK', []);
  const url = item.response.at(-1).originalRequest.url;
  for (const [key, value] of Object.entries(sample.path ?? {})) {
    url.variable.find(parameter => parameter.key === key).value = value;
  }
  for (const [key, value] of Object.entries(sample.query ?? {})) {
    url.query.find(parameter => parameter.key === key).value = value;
  }
  const query = new URLSearchParams(url.query.filter(parameter => !parameter.disabled).map(({key,value}) => [key,value]));
  url.raw = url.raw.split('?')[0] + (query.size ? '?' + query.toString() : '');
  add('test', ["pm.test('编号查询返回 JSON 数组', () => { pm.response.to.have.status(200); pm.expect(pm.response.json()).to.be.an('array'); });"]);
}

const allocationResponse = {allocationId:42, value:'INV-MANUAL-42', sequence:0,
  periodKey:'MANUAL', partitionKey:'', ruleVersion:1};
const numberingExampleTime = '2026-12-02T05:00:00Z';
const externalNumberInput = {aggregateType:'invoice', aggregateId:'invoice-42', externalSystem:'demo-erp',
  externalType:'bill', externalNumber:'DEMO-BILL-42', requestId:'demo-external-42'};
const numberRelationInput = {relationType:'PUSH', sourceType:'invoice', sourceId:'invoice-42',
  targetType:'order', targetId:'order-42', requestId:'demo-link-42'};
const ledgerPostingInput = {ruleCode:'invoice', requestId:'demo-post-42', ledgerBook:'demo-book',
  fiscalPeriod:'2026', businessType:'invoice', businessId:'invoice-42'};
const pendingNumberingAction = {id:12, ledgerEntryId:7, actionType:'VOID', status:'PENDING',
  reason:'演示作废申请', requestedBy:'requester-demo',
  requestedAt:numberingExampleTime};
const decidedNumberingAction = {...pendingNumberingAction, approvedBy:'reviewer-demo', decidedAt:'2026-12-02T05:01:00Z'};
const draft = {ruleCode:'SO', version:1, lockVersion:0};
const rulePath = {ruleCode:'SO', version:'1'};
const structuredDraft = {
  ruleCode:'SO', encodingMode:'AUTO', duplicatePolicy:'REJECT', gapPolicy:'ALLOW_WITH_AUDIT',
  synchronizationPolicy:'SNAPSHOT_ON_GENERATE', identifier:true, resetCycle:'DAY', timezone:'UTC',
  initialValue:1, step:1, elements:[{elementId:'sequence', order:0, type:'SEQUENCE',
    length:6, paddingDirection:'LEFT', paddingChar:'0', overflowPolicy:'REJECT', includedInSequencePartition:false}],
};
const structuredVersion = {...structuredDraft, ...draft, versionLock:0, status:'DRAFT', compiledPattern:'{seq:6}'};
const draftAssertion = "pm.expect(body.ruleCode).to.be.a('string').and.not.empty; pm.expect(body.version).to.be.a('number').and.above(0); pm.expect(body.lockVersion).to.be.a('number');";
const structuredAssertion = draftAssertion + " pm.expect(body.elements).to.be.an('array').and.not.empty; pm.expect(body.compiledPattern).to.be.a('string').and.not.empty;";
const numberingObjectSamples = new Map([
  ['POST /sys/numbering/governance/derive-missing', {
    input:{templates:[{templateRuleId:'21', templateVersionId:'34'}]},
    output:{tenantId:'42', derivedRules:1, ruleCodes:['invoice']},
    notes:'templates 必填，包含 1–100 个选项。先从 template-diff 选择缺失规则对应的 templateRuleId 和 templateVersionId，再按原始字符串提交。每项仅允许这两个字段，不能用规则编码或 JSON 数字替代。响应 derivedRules 是派生数量，ruleCodes 是派生的规则编码。选择格式错误时返回 400 invalid_template_selection。',
    assertion:"pm.expect(body.ruleCodes).to.be.an('array'); pm.expect(body.derivedRules).to.eql(body.ruleCodes.length);",
  }],
  ['POST /sys/numbering/rules/{ruleCode}/versions/{version}/detailed-preview', {
    path:rulePath,
    input:{sampleSequence:42, variables:{}, at:numberingExampleTime},
    output:{value:'000042', compiledPattern:'{seq:6}', sampleSequence:42, at:numberingExampleTime,
      timezone:'UTC', length:6, missingVariables:[], elements:[{elementId:'sequence', type:'SEQUENCE',
        renderedValue:'000042', startInclusive:0, endExclusive:6}]},
    notes:'选择实际规则及正整数版本。sampleSequence 为非负 JSON 整数，variables 为至多 32 项的字符串键值，at 使用 ISO 8601。响应 value 是渲染结果，elements 给出各片段及其左闭右开位置，missingVariables 列出未提供的变量。',
    assertion:"pm.expect(body.value).to.be.a('string'); pm.expect(body.elements).to.be.an('array'); pm.expect(body.missingVariables).to.be.an('array');",
  }],
  ['POST /sys/numbering/rules/drafts', {
    input:{ruleCode:'PO', pattern:'PO-{seq:4}', resetCycle:'DAY', timezone:'UTC', initialValue:1, step:1, allowedVariables:[]},
    output:{...draft, ruleCode:'PO'},
    notes:'保存文本规则草稿。pattern 使用编号占位符，例中 seq 按 4 位补零。allowedVariables 为不重复字符串数组，可传空数组。',
    assertion:draftAssertion,
  }],
  ['POST /sys/numbering/rules/structured-drafts', {
    input:structuredDraft, output:draft,
    notes:'保存结构化草稿。elements 必须提供 1–64 个元素，示例使用单个 6 位补零流水元素。order、length、initialValue、step 必须用 JSON 数字。',
    assertion:draftAssertion,
  }],
  ['GET /sys/numbering/rules/{ruleCode}/versions/{version}/structured', {
    path:rulePath, output:structuredVersion,
    notes:'读取实际规则版本的结构、编译后的 pattern 和 versionLock，编辑前先读此接口。',
    assertion:structuredAssertion,
  }],
  ['PUT /sys/numbering/rules/{ruleCode}/versions/{version}/structured', {
    path:rulePath, query:{expectedVersionLock:'0'}, input:structuredDraft,
    output:{...structuredVersion, lockVersion:1, versionLock:1},
    notes:'提交完整草稿，expectedVersionLock 取目标版本最新的 versionLock，不能使用示例锁值替代。',
    assertion:structuredAssertion,
  }],
  ['POST /sys/numbering/rules/{ruleCode}/versions/{version}/copy-to-draft', {
    path:rulePath, output:{...draft, version:2},
    notes:'从指定规则版本复制出新草稿。请求体省略，响应 version 是新建草稿版本。',
    assertion:draftAssertion,
  }],
  ['POST /sys/numbering/rules/{ruleCode}/versions/{version}/publish', {
    path:rulePath, input:{expectedLockVersion:0}, output:{...draft, lockVersion:1},
    notes:'发布指定草稿。expectedLockVersion 为 JSON 非负整数，使用目标规则当前锁版本。发布会改变可用于生成编号的规则版本。',
    assertion:draftAssertion,
  }],
  ['POST /sys/numbering/rules/{ruleCode}/versions/{version}/schedule-publication', {
    path:rulePath, input:{expectedLockVersion:0, publishAt:'2030-01-01T00:00:00Z'}, output:{scheduleId:42},
    notes:'持久化定时发布委托。publishAt 使用 ISO 8601，填写实际获准的未来时间并符合当前认证和委托期限。scheduleId 标识创建的计划。',
    assertion:"pm.expect(body.scheduleId).to.be.a('number').and.above(0);",
  }],
  ['POST /sys/numbering/business-flow/external-numbers', {
    input:{...externalNumberInput, metadata:{}},
    output:{...externalNumberInput, id:'ext-42', metadataJson:'{}', createdAt:numberingExampleTime},
    notes:'登记实际业务对象的外部编号。metadata 为字符串键值，响应的 metadataJson 为序列化后的字符串。',
    assertion:"pm.expect(body.id).to.be.a('string').and.not.empty; pm.expect(body.externalNumber).to.eql(JSON.parse(pm.variables.replaceIn(pm.request.body.raw)).externalNumber);",
  }],
  ['POST /sys/numbering/business-flow/relations', {
    input:{...numberRelationInput, metadata:{}},
    output:{...numberRelationInput, id:'relation-42', metadataJson:'{}', createdAt:numberingExampleTime},
    notes:'使用实际来源与目标对象。两者均需获授权，relationType 使用枚举名称，例如 PUSH。',
    assertion:"const input = JSON.parse(pm.variables.replaceIn(pm.request.body.raw)); pm.expect(body.sourceId).to.eql(input.sourceId); pm.expect(body.targetId).to.eql(input.targetId); pm.expect(body.relationType).to.eql(input.relationType);",
  }],
  ['POST /sys/numbering/regulatory/postings', {
    input:{...ledgerPostingInput, variables:{}},
    output:{id:7, allocationId:42, number:'INV-202612-00042', ruleCode:ledgerPostingInput.ruleCode,
      ledgerBook:ledgerPostingInput.ledgerBook, fiscalPeriod:ledgerPostingInput.fiscalPeriod,
      businessType:ledgerPostingInput.businessType, businessId:ledgerPostingInput.businessId,
      status:'POSTED', postedBy:'requester-demo', postedAt:numberingExampleTime},
    notes:'使用已配置的监管规则、账簿与会计期间，按规则提供 variables。',
    assertion:"pm.expect(body.status).to.eql('POSTED'); pm.expect(body.businessId).to.eql(JSON.parse(pm.variables.replaceIn(pm.request.body.raw)).businessId);",
  }],
  ['POST /sys/numbering/regulatory/actions', {
    input:{ledgerEntryId:7, actionType:'VOID', reason:pendingNumberingAction.reason, requestId:'demo-action-42'},
    output:pendingNumberingAction,
    notes:'ledgerEntryId 指向已入账记录。actionType 为 VOID 或 REVERSE，提交会创建待审批申请。',
    assertion:"pm.expect(body.status).to.eql('PENDING'); pm.expect(body.ledgerEntryId).to.eql(JSON.parse(pm.variables.replaceIn(pm.request.body.raw)).ledgerEntryId);",
  }],
  ['POST /sys/numbering/regulatory/actions/{id}/approve', {
    path:{id:'12'}, input:{requestId:'demo-approve-42'},
    output:{...decidedNumberingAction, status:'APPROVED'},
    notes:'由独立审批人批准待决申请，id 是申请 ID。示例针对 VOID；审批 REVERSE 时需提供冲销业务字段。',
    assertion:"pm.expect(body.status).to.eql('APPROVED'); pm.expect(body.approvedBy).not.to.eql(body.requestedBy);",
  }],
  ['POST /sys/numbering/regulatory/actions/{id}/reject', {
    path:{id:'12'}, input:{requestId:'demo-reject-42', reason:'保留已入账记录'},
    output:{...decidedNumberingAction, status:'REJECTED'},
    notes:'由独立审批人拒绝待决申请，id 是申请 ID。响应的 reason 仍是原申请原因，拒绝原因单独记录。',
    assertion:"pm.expect(body.status).to.eql('REJECTED'); pm.expect(body.approvedBy).not.to.eql(body.requestedBy);",
  }],
  ['POST /sys/numbering/rules/{ruleCode}/versions/{version}/preview', {
    path:{ruleCode:'invoice', version:'1'},
    input:{sampleSequence:42, variables:{}, at:'2026-12-02T05:00:00Z'},
    output:{value:'INV-202612-00042'},
    notes:'选择已有规则及正整数版本。sampleSequence 为非负整数，variables 至多 32 项，按规则补齐变量；at 为 ISO 8601 时间。示例结果取决于规则配置。',
    assertion:"pm.expect(body.value).to.be.a('string').and.not.empty;",
  }],
  ['POST /sys/numbering/numbers/manual', {
    input:{ruleCode:'invoice', requestId:'demo-manual-42', businessType:'invoice', businessId:'invoice-42',
      number:'INV-MANUAL-42', reason:'演示手工登记'},
    output:allocationResponse,
    notes:'使用允许手工登记的规则。number 支持 1–128 个英文字母、数字或 . _ / -，reason 必填。',
    assertion:"pm.expect(body.value).to.eql(JSON.parse(pm.variables.replaceIn(pm.request.body.raw)).number);",
  }],
  ['POST /sys/numbering/numbers/{allocationId}/replace', {
    path:{allocationId:'42'},
    input:{ruleCode:'invoice', requestId:'demo-replace-42', reason:'演示替换编号', variables:{}},
    output:{...allocationResponse, allocationId:43, value:'INV-202612-00043', sequence:43, periodKey:'202612'},
    notes:'allocationId 指向可替换的原分配。使用适用的规则和本次命令的 requestId，variables 按规则提供字符串键值。',
    assertion:"pm.expect(body.allocationId).to.be.a('number').and.above(0); pm.expect(body.value).to.be.a('string').and.not.empty;",
  }],
  ['GET /sys/numbering/governance/quota', {
    output:{tenantId:'42', planCode:'demo', ruleLimit:10, monthlyAllocationLimit:1000, ruleUsage:2, monthlyAllocationUsage:42, usageMonth:'2026-12'},
    notes:'读取当前租户的编号额度和当月用量。示例额度为虚构值。',
    assertion:"pm.expect(body.tenantId).to.be.a('string'); pm.expect(body.monthlyAllocationUsage).to.be.a('number');",
  }],
  ['GET /sys/numbering/governance/template-diff', {
    output:{tenantId:'42', templateRules:1, tenantRules:1, missing:0, changed:0, extra:0, conflicts:0, entries:[]},
    notes:'比较当前租户的编号规则与模板。示例展示一条规则一致、无差异的情况。',
    assertion:"pm.expect(body.entries).to.be.an('array'); pm.expect(body.conflicts).to.be.a('number');",
  }],
]);

function numberingMediaContract(route, item, add) {
  const sample = numberingObjectSamples.get(route.method + ' ' + route.path);
  if (sample) {
    item.request.description += '\n\n' + sample.notes + ' 需要有相关权限的租户会话'
      + (route.method !== 'GET' ? '和同一会话的 CSRF token。示例业务值需替换。' : '。');
    item.request.header.push(pair('Accept', 'application/json'));
    if (sample.input && item.request.body?.raw === '{}') item.request.body.raw = JSON.stringify(sample.input,null,2);
    saveExample(route, item, '成功响应（示例数据）', 200, 'OK', sample.output, sample.input);
    if (route.path === '/sys/numbering/governance/derive-missing') {
      item.request.body.raw = JSON.stringify({templates:[{templateRuleId:variable('templateRuleId'),
        templateVersionId:variable('templateVersionId')}]}, null, 2);
      saveExample(route, item, '模板 ID 类型不正确', 400, 'Bad Request',
        {error:'invalid_template_selection'}, {templates:[{templateRuleId:21, templateVersionId:'34'}]});
    }
    const url = item.response[0].originalRequest.url;
    for (const [key, value] of Object.entries(sample.path ?? {})) {
      url.variable.find(parameter => parameter.key === key).value = value;
    }
    if (sample.query) {
      for (const [key, value] of Object.entries(sample.query)) {
        url.query.find(parameter => parameter.key === key).value = value;
      }
      url.raw = url.raw.split('?')[0] + '?' + new URLSearchParams(
        url.query.filter(parameter => !parameter.disabled).map(({key,value}) => [key,value])).toString();
    }
    add('test', ["pm.test('编号接口返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); "
      + sample.assertion + " });"]);
    return;
  }
  if (route.method !== 'GET' || route.path !== '/sys/numbering/numbers/export') return;
  item.request.description += '\n\n使用具备台账导出权限的租户会话。过滤参数均可省略。createdFrom 含边界，createdTo 不含边界。无匹配记录时 CSV 仅含表头。';
  item.request.header.push(pair('Accept', 'text/csv'));
  saveExample(route, item, 'CSV 导出成功，无匹配记录', 200, 'OK');
  const example = item.response.at(-1);
  example.header.push(pair('Content-Type', 'text/csv'), pair('Content-Disposition', 'attachment; filename=numbering-log.csv'));
  example.body = 'allocationId,number,ruleCode,ruleVersion,sequence,status,sourceType,businessType,businessId,requestId,callEntry,actorId,correlationId,nodeId,createdAt,boundAt,terminalAt,terminalReason\n';
  add('test', ["pm.test('返回编号台账 CSV', () => { pm.response.to.have.status(200); pm.expect(pm.response.headers.get('Content-Type')).to.include('text/csv'); pm.expect(pm.response.text()).to.match(/^allocationId,number,ruleCode,/); });"]);
}

function numberingRuleLifecycleContract(route, item, add) {
  const key = route.method + ' ' + route.path;
  const base = '/sys/numbering/rules/{ruleCode}/versions/{version}';
  const action = key === 'DELETE ' + base ? '删除草稿'
    : key === 'POST ' + base + '/retire' ? '退役版本' : null;
  if (!action) return;
  item.request.description += '\n\n使用有权' + action + '的租户 Session 和 CSRF token。ruleCode 为实际规则编码，version 为正整数。'
    + '先读取目标版本的锁版本，填写非负 expectedLockVersion 及 1–500 字符的非空 reason。成功返回 204。';
  saveExample(route, item, action + '成功', 204, 'No Content', undefined,
    {expectedLockVersion:0, reason:'演示' + action});
  const url = item.response.at(-1).originalRequest.url;
  url.variable.find(parameter => parameter.key === 'ruleCode').value = 'invoice';
  url.variable.find(parameter => parameter.key === 'version').value = '1';
  add('test', ["pm.test('编号规则操作成功且响应体为空', () => { pm.response.to.have.status(204); pm.expect(pm.response.text()).to.eql(''); });"]);
}

function sessionManagementContract(route, item, add) {
  const operation = route.method + ' ' + route.path;
  const samples = {
    'GET /self/security/sessions': {
      notes:'无路径参数、查询参数或请求体。content 是当前用户在活动作用域可见的活跃会话，current 标记本次会话。currentSessionId 用于识别应保留的会话。sessionId 为敏感标识，仅在本地使用。',
      response:{success:true, currentSessionId:'demo-current-session', content:[
        {sessionId:'demo-current-session', current:true, authenticationProvider:'LOCAL',
          authenticationFactor:'MFA', createdAt:'2026-12-02T13:30:00', lastSeenAt:'2026-12-02T13:31:00',
          expiresAt:'2026-12-02T14:00:00'}]},
      assertion:"pm.expect(body.content).to.be.an('array'); pm.expect(body.currentSessionId).to.be.a('string');",
    },
    'DELETE /self/security/sessions/{sessionId}': {
      notes:'从会话列表取 sessionId，选择当前作用域下自己的其他活跃会话。路径参数必填，无请求体。当前会话应走正常退出流程；尝试强制下线当前会话返回 400。目标不存在或不可下线时返回 404。',
      response:{success:true,message:'会话已强制下线'},
      assertion:"pm.expect(body.message).to.eql('会话已强制下线');",
    },
    'POST /self/security/sessions/revoke-others': {
      notes:'无路径参数、查询参数或请求体。下线同一活动作用域下自己的其他活跃会话，保留当前会话。revokedCount 为本次下线数量；0 仍是成功。',
      response:{success:true,message:'当前没有其他活跃会话',revokedCount:0},
      assertion:"pm.expect(body.revokedCount).to.be.a('number').and.at.least(0);",
    },
  };
  const sample = samples[operation];
  if (!sample) return;
  item.request.description = '使用有效的同源会话 Cookie' + (route.method === 'GET' ? '。' : '及该会话的 CSRF 请求头。')
    + '\n\n' + sample.notes + '\n\n示例为平台会话，标识均为虚构。租户会话也会返回活动租户与作用域标识。';
  item.request.header.push(pair('Accept','application/json'));
  const scope = {activeScopeType:'PLATFORM'};
  saveExample(route,item,'会话操作成功',200,'OK',{...sample.response,...scope});
  if (route.method === 'DELETE') {
    item.response[0].originalRequest.url.variable[0].value = 'demo-other-session';
    saveExample(route,item,'当前会话需正常退出',400,'Bad Request',
      {success:false,error:'当前会话请使用正常退出登录流程',...scope});
    item.response.at(-1).originalRequest.url.variable[0].value = 'demo-current-session';
    saveExample(route,item,'目标会话不可下线',404,'Not Found',
      {success:false,error:'未找到可下线的活跃会话',...scope});
    item.response.at(-1).originalRequest.url.variable[0].value = 'demo-missing-session';
  }
  add('test', ["pm.test('会话接口返回预期结果', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.success).to.eql(true); "
    + sample.assertion + " });"]);
}

function exportContract(route, item, add) {
  const task = route.method === 'GET' && route.path.match(/^\/(sys|platform)\/export\/tasks(\/\{taskId\})?$/);
  const prepare = route.method === 'POST' && route.path.match(/^\/export\/prepare\/(async|sync)$/);
  const deliveryOperation = exportDeliverySpec.paths[route.path]?.[route.method.toLowerCase()];
  const submit = route.method === 'POST' && route.path === '/export/async';
  const download = route.method === 'GET' && route.path === '/export/task/{taskId}/download';
  const sync = route.method === 'POST' && route.path === '/export/sync';
  if (!(task || prepare || submit || download || sync)) return;
  const id = '00000000-0000-4000-8000-000000000047';
  const commandId = '00000000-0000-4000-8000-000000000048';
  const previewId = '00000000-0000-4000-8000-000000000049';
  const request = item.request;
  const taskPath = '/sys/export/tasks/' + id;
  const commit = {commandId,previewId};
  const xlsx = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
  let body, input, notes, assertion, accept = 'application/json';
  const code = submit ? 202 : 200;
  if (task) {
    const row = {id,taskId:id,recordedRequester:'demo-user',status:'DELIVERED',progress:100,
      totalRows:'1',processedRows:'1',sheetCount:1,createdAt:'2026-12-02T13:00:00',updatedAt:'2026-12-02T13:00:00'};
    if (task[1] === 'sys') row.tenantId = '3';
    body = task[2] ? row : [row];
    notes = '使用' + (task[1] === 'sys' ? '租户' : '平台') + '活动作用域，无查询参数或请求体。'
      + (task[2] ? 'taskId 必填，取异步提交返回的 UUID 或 Location 末段。' : '返回当前权限和作用域可见的任务数组。')
      + 'status 为 DELIVERED 时表示文件已完整交付，后台清理后任务仍可查询并保留进度与行数。PUBLISHED 表示文件已发布，可按权限下载。EXPIRED 表示到期。totalRows 和 processedRows 是字符串。recordedRequester 是历史显示信息。';
    assertion = task[2] ? "pm.expect(body.taskId).to.be.a('string').and.not.empty; pm.expect(body.status).to.be.a('string');"
      : "pm.expect(body).to.be.an('array');";
  } else if (prepare) {
    input = {commandId,expectedActorId:'42',expectedScopeType:'TENANT',expectedScopeId:'3',
      request:{fileName:'owned',pageSize:16,sheets:[{name:'users',dataset:'user',filters:{},
        columns:[{title:'Username',field:'username',children:[],metadata:{}}],aggregate:null, options:{}}]}};
    body = {commandId,previewId,mode:prepare[1].toUpperCase(),inputHash:'a'.repeat(64),
      sourceHash:'b'.repeat(64),releaseEpoch:'7',expiresAt:'2026-12-02T05:10:00Z'};
    notes = '仅提交 commandId（小写 UUID）、expectedActorId、expectedScopeType、expectedScopeId 及 request。'
      + '将本次命令 UUID 填入本地 exportCommandId；从当前会话读取操作者和活动租户 ID，分别填入 exportActorId 和 exportScopeId。'
      + '模板使用 TENANT，平台会话将 expectedScopeType 改为 PLATFORM，并将 expectedScopeId 改为 JSON null。'
      + 'request.fileName 为文件名，pageSize 为分页大小，sheets 为工作表数组；每个工作表按所选已登记 dataset 填写 name、filters 和 columns。'
      + '将响应 previewId 填入同一环境的 exportPreviewId，保留原 exportCommandId，再发送对应的同步或异步确认。expiresAt 是确认期限。预检本身不提交导出任务。';
    assertion = "pm.expect(body.previewId).to.be.a('string').and.not.empty; pm.expect(body.mode).to.eql('" + body.mode + "'); pm.expect(body.inputHash).to.match(/^[0-9a-f]{64}$/);";
    if (deliveryOperation) {
      input.delivery = 'AUTO';
      notes = deliveryOperation.description + ' 使用当前会话的 exportActorId 和活动租户的 exportScopeId。平台会话传 PLATFORM 和 null。确认时只提交同一次准备返回的 previewId 和 commandId。';
      const modes = exportDeliverySpec.components.schemas.Prepared.properties.mode.enum;
      assertion = "const sent = JSON.parse(pm.variables.replaceIn(pm.request.body.raw)); pm.expect(body.commandId).to.eql(sent.commandId); pm.expect(body.previewId).to.be.a('string').and.not.empty; pm.expect(body.mode).to.be.oneOf(sent.delivery === 'AUTO' ? "
        + JSON.stringify(modes) + " : ['ASYNC']); pm.expect(body.inputHash).to.match(/^[0-9a-f]{64}$/);";
    } else {
      notes += ' 显式同步导出最多支持 100,000 行和 2,500,000 个值单元格。超限时返回 422，自动交付请使用 delivery=AUTO 的准备请求。';
    }
  } else if (submit) {
    input = commit;
    body = {taskId:id,scopeType:'TENANT',scopeId:'3',subjectId:'42',status:'PENDING',authorityUntil:'2026-12-02T05:10:00Z'};
    notes = '仅提交同一次异步预检返回的 previewId 和 commandId，分别取本地 exportPreviewId 和 exportCommandId。202 表示任务已受理。使用 Location 查询状态，taskId 用于后续下载。';
    assertion = "pm.expect(body.taskId).to.be.a('string').and.not.empty; pm.expect(pm.response.headers.get('Location')).to.include(body.taskId);";
  } else {
    input = sync ? commit : undefined;
    accept = xlsx;
    notes = sync ? '仅提交同一次同步预检返回的 previewId 和 commandId，分别取本地 exportPreviewId 和 exportCommandId。'
      : 'taskId 必填，取已完成、未过期且仍有权下载的任务 UUID。无查询参数或请求体。';
    notes += ' 响应为 XLSX 附件。按二进制下载处理，不解析 JSON。保存示例仅展示响应头，省略文件字节。';
  }
  if (submit || sync) notes += ' ' + exportDeliverySpec.paths[submit ? '/export/async' : '/export/sync'].post.description;
  request.description = '使用获准的同源会话 Cookie' + (route.method === 'POST' ? '及同一会话的 CSRF。' : '。')
    + '\n\n' + notes + '\n\n示例标识为虚构，执行前替换。';
  request.header.push(pair('Accept',accept));
  if (prepare) {
    request.body.raw = JSON.stringify({...input,commandId:variable('exportCommandId'),
      expectedActorId:variable('exportActorId'),expectedScopeId:variable('exportScopeId')},null,2);
  } else if (submit || sync) {
    request.body.raw = JSON.stringify({commandId:variable('exportCommandId'),previewId:variable('exportPreviewId')},null,2);
  }
  saveExample(route,item,accept === xlsx ? 'XLSX 下载成功（仅响应头）' : '成功响应（虚构数据）',
    code,submit ? 'Accepted' : 'OK',body,input);
  const example = item.response.at(-1);
  for (const parameter of example.originalRequest.url.variable) parameter.value = id;
  if (submit) example.header.push(pair('Location',taskPath));
  if (prepare && deliveryOperation) {
    saveExample(route, item, '自动选择直接下载（虚构数据）', 200, 'OK', {...body, mode:'SYNC'}, input);
    const {delivery, ...legacy} = input;
    saveExample(route, item, '兼容既有异步准备（虚构数据）', 200, 'OK', body, legacy);
    const capacity = deliveryOperation.responses['422'].content['application/problem+json'].example;
    saveExample(route, item, '导出范围超过后台容量（虚构数据）', 422, 'Unprocessable Content', capacity, input);
    item.response.at(-1).header.find(header => header.key === 'Content-Type').value = 'application/problem+json';
  }
  if (submit || sync) {
    const retention = exportDeliverySpec.components.responses.RetentionCapacityExhausted.content['application/problem+json'].example;
    saveExample(route, item, '导出保留空间不足（虚构数据）', 429, 'Too Many Requests', retention, input);
    item.response.at(-1).header.find(header => header.key === 'Content-Type').value = 'application/problem+json';
    const failure = exportDeliverySpec.components.responses.DelegationProofTooLarge.content['application/problem+json'].example;
    saveExample(route, item, '导出授权凭证超出容量（虚构数据）', 500, 'Internal Server Error', failure, input);
    item.response.at(-1).header.find(header => header.key === 'Content-Type').value = 'application/problem+json';
  }
  if (accept === xlsx) {
    example.header.push(pair('Content-Type',xlsx),pair('Content-Disposition','attachment; filename="owned.xlsx"'),
      pair('X-Content-Type-Options','nosniff'));
    add('test', ["pm.test('返回 XLSX 附件', () => { pm.response.to.have.status(200); pm.expect(pm.response.headers.get('Content-Type')).to.include('" + xlsx + "'); pm.expect(pm.response.headers.get('Content-Disposition')).to.include('attachment'); });"]);
  } else {
    add('test', ["pm.test('导出接口返回预期结构', () => { pm.response.to.have.status(" + code + "); const body = pm.response.json(); " + assertion + " });"]);
  }
}

function auditContract(route, item, add) {
  const match = route.path.match(/^\/(sys|platform)\/audit\/(authentication|authorization)(.*)$/);
  if (!match) return;
  const [, scope, domain, suffix] = match;
  const authn = domain === 'authentication';
  const request = item.request;
  let body, notes, assertion, accept = 'application/json';
  const query = {};
  if (suffix === '/purge' && route.method === 'DELETE') {
    notes = '仅允许 retentionDays 查询参数，整数 1–3650，默认 90。清理范围由服务端根据当前作用域决定。该操作删除超过保留期限的记录，调用前确认授权和保留策略。无请求体。deleted 表示删除条数。';
    body = {deleted:0,retentionDays:90};
    assertion = "pm.expect(body.deleted).to.be.a('number').and.at.least(0); pm.expect(body.retentionDays).to.be.a('number');";
  } else if (route.method !== 'GET') return;
  else if (suffix === '/summary') {
    notes = '提交可选过滤条件，返回匹配记录的总数、各结果类别计数及按 eventType 汇总的列表。';
    body = authn ? {totalCount:0,successCount:0,failureCount:0,loginSuccessCount:0,loginFailureCount:0,eventTypeCounts:[]}
      : {totalCount:0,decisionAllowCount:0,decisionDenyCount:0,sourceRejectedCount:0,mutationSuccessCount:0,otherCount:0,eventTypeCounts:[]};
    assertion = "pm.expect(body.totalCount).to.be.a('number').and.at.least(0); pm.expect(body.eventTypeCounts).to.be.an('array');";
  } else if (suffix === '/export') {
    accept = 'text/csv';
    notes = '下载匹配记录的 UTF-8 CSV 附件。带上本次导出的实际理由 reason 和工单 ticketId，服务端会审计并执行导出权限和限额检查。响应不是 JSON。';
    query.reason = '预期审计核查';
    query.ticketId = 'DEMO-42';
    body = '\uFEFF' + (authn
      ? 'ID,TenantId,UserId,Username,EventType,Success,AuthenticationProvider,AuthenticationFactor,IpAddress,UserAgent,SessionReference,TokenId,TenantResolutionCode,TenantResolutionSource,CreatedAt'
      : 'ID,TenantId,EventType,ActorUserId,TargetUserId,ScopeType,ScopeId,RoleId,Module,ResourcePermission,Result,ResultReason,IpAddress,CreatedAt,EventDetail')
      .split(',').map(column => '"' + column + '"').join(',') + '\n';
  } else if (suffix === '/by-user/{userId}') {
    notes = 'userId 必填，是查询对象的正整数用户 ID。返回对此对象可见的授权审计记录数组，可能为空。无请求体。';
    body = [];
    assertion = "pm.expect(body).to.be.an('array');";
  } else if (!suffix || suffix === '/by-event-type') {
    notes = 'page 从 0 开始，默认 0；size 取 1–200，默认 20，page × size 不超过 100000。响应 content 为当前页，number 为当前页码，totalElements 为匹配条数。';
    if (suffix) {
      notes += ' eventType 必填，使用系统实际审计事件类型。';
      query.eventType = 'PBAC_DECISION';
    } else {
      notes += ' sort 可省略，仅支持 createdAt 或 id 倒序。';
      request.url.query.push({...pair('sort','createdAt,desc'),disabled:true,description:'可选，审计排序字段只接受倒序'});
    }
    body = {content:[],number:0,size:20,totalElements:0,totalPages:0,first:true,last:true,empty:true,numberOfElements:0,
      sort:{empty:false,sorted:true,unsorted:false},pageable:{pageNumber:0,pageSize:20,offset:0,paged:true,unpaged:false,
        sort:{empty:false,sorted:true,unsorted:false}}};
    assertion = "pm.expect(body.content).to.be.an('array'); pm.expect(body.totalElements).to.be.a('number').and.at.least(body.content.length);";
  } else return;
  if (['','/summary','/export'].includes(suffix)) {
    notes += ' 支持按时间范围和业务字段过滤。startTime、endTime 使用 ISO 本地日期时间。'
      + (authn ? ' 可按用户 ID、用户名、事件类型和成功状态过滤。'
        : ' 可按操作人、目标用户、事件、结果、资源权限、决策原因和载体条件过滤。');
  }
  request.description = '使用与接口匹配的' + (scope === 'platform' ? '平台' : '租户') + '活动作用域和获授权的同源会话。'
    + (route.method === 'DELETE' ? '写请求需同一会话的 CSRF。' : '') + '\n\n' + notes + '\n\n示例使用虚构条件或空结果。';
  request.header.push(pair('Accept',accept));
  saveExample(route,item,'操作成功（示例数据）',200,'OK',body);
  const example = item.response.at(-1);
  example.header = [pair('Content-Type',accept)];
  for (const parameter of example.originalRequest.url.variable) parameter.value = '42';
  const url = example.originalRequest.url;
  for (const parameter of url.query) {
    if (!Object.hasOwn(query,parameter.key)) continue;
    parameter.disabled = false;
    parameter.value = query[parameter.key];
  }
  const search = new URLSearchParams(url.query.filter(parameter => !parameter.disabled).map(({key,value}) => [key,value]));
  url.raw = url.raw.split('?')[0] + (search.size ? '?' + search.toString() : '');
  if (accept === 'text/csv') {
    example.body = body;
    example.header = [pair('Content-Type','text/csv;charset=UTF-8'),
      pair('Content-Disposition','attachment; filename="' + domain + '-audit-20261202_130000.csv"')];
    add('test', ["pm.test('返回审计 CSV 附件', () => { pm.response.to.have.status(200); pm.expect(pm.response.headers.get('Content-Type')).to.include('text/csv'); pm.expect(pm.response.headers.get('Content-Disposition')).to.include('attachment'); });"]);
  } else {
    add('test', ["pm.test('审计接口返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); " + assertion + " });"]);
  }
}

function dictionaryWriteContract(route, item, add) {
  const path = route.path.replace(/^\/platform/, '');
  const kind = path.match(/^\/dict\/(types|items|overlays)(?:\/|$)/)?.[1];
  const mutation = route.method + ' ' + path;
  if (!kind) return;
  const base = '/dict/' + kind;
  const create = mutation === 'POST ' + base;
  const update = mutation === 'PUT ' + base + '/{id}';
  const remove = mutation === 'DELETE ' + base + '/{id}';
  const batch = kind !== 'overlays' && mutation === 'POST ' + base + '/batch/delete';
  if (!(create || update || remove || batch)) return;
  const id = kind === 'types' ? 42 : 71;
  let input, notes;
  if (batch) {
    input = {ids:[id]};
    notes = 'ids 必填，是含 1–100 个互不重复的正整数 ID 的 JSON 数组。ID 来自对应资源列表。';
  } else if (remove) {
    notes = '路径 id 必填，使用对应资源的正整数 ID。无请求体。';
  } else if (kind === 'types') {
    input = {dictCode:'DEMO_STATUS',dictName:'演示状态',enabled:true,sortOrder:0};
    notes = 'dictCode、dictName、enabled 和 sortOrder 必填。dictCode 最长 64 字符，由大写字母、数字及下划线组成，首字符不能为数字。dictName 最长 128 字符。enabled 为布尔值，sortOrder 为 0–9999 的整数。description 可选，最长 255 字符。categoryId 可选，取实际分类的正整数 ID。';
  } else if (kind === 'items') {
    input = {dictTypeId:42,value:'1',label:'启用',enabled:true,sortOrder:0};
    notes = 'dictTypeId、value、label、enabled 和 sortOrder 必填。dictTypeId 取所属字典类型的正整数 ID。value 和 label 分别最多 64、128 字符，enabled 为布尔值，sortOrder 为 0–9999 的整数。description 可选，最长 255 字符。';
  } else {
    input = create ? {baselineItemId:70,label:'租户自定义标签'} : {label:'租户自定义标签'};
    notes = create ? 'baselineItemId 取可覆盖字典项列表中的原始字典项 ID。label 必填，最长 128 字符。'
      : 'label 必填，最长 128 字符。路径 id 是租户覆盖记录 ID。';
  }
  const request = item.request;
  request.description = '使用具备相应权限的' + (route.path.startsWith('/platform/') ? '平台' : '租户')
    + '会话和同一会话的 CSRF 请求头。\n\n' + (update && kind !== 'overlays' ? '路径 id 取要修改的资源 ID。' : '')
    + notes + (create ? ' 成功返回 201，id 是新记录 ID。' : ' 成功返回 204，无响应体。')
    + '\n\n示例仅使用虚构值。调用前替换为实际且有权操作的记录。';
  if (create) request.header.push(pair('Accept','application/json'));
  saveExample(route,item,create ? '创建成功' : '修改成功，无响应体',create ? 201 : 204,
    create ? 'Created' : 'No Content',create ? {id} : undefined,input);
  const example = item.response.at(-1);
  example.header = create ? [pair('Content-Type','application/json')] : [];
  for (const parameter of example.originalRequest.url.variable) parameter.value = String(id);
  add('test', [create
    ? "pm.test('创建字典记录并返回 ID', () => { pm.response.to.have.status(201); pm.expect(pm.response.json().id).to.be.a('number').and.above(0); });"
    : "pm.test('字典操作成功且无响应体', () => { pm.response.to.have.status(204); pm.expect(pm.response.text()).to.eql(''); });"]);
}

function dictionaryReadContract(route, item, add) {
  if (route.method !== 'GET' || !/^\/(platform\/)?dict\//.test(route.path)) return;
  const request = item.request;
  const platform = route.path.startsWith('/platform/');
  const path = route.path.replace(/^\/platform/, '');
  const type = {id:42,dictCode:'DEMO_STATUS',dictName:'演示状态',enabled:true,sortOrder:0};
  const row = {id:71,dictTypeId:42,dictCode:type.dictCode,value:'1',label:'启用',enabled:true,sortOrder:0};
  const params = {id:path.startsWith('/dict/types/') ? '42' : '71',dictTypeId:'42',
    dictCode:type.dictCode,value:'1',tenantId:'3'};
  let body, notes, assertion;
  if (path === '/dict/types' || path === '/dict/items') {
    const types = path.endsWith('/types');
    const filters = types
      ? {dictCode:'字典编码（字符串）',dictName:'字典名称（字符串）',enabled:'启用状态（布尔值）'}
      : {dictTypeId:'字典类型 ID（整数）',value:'字典项值（字符串）',label:'标签（字符串）',enabled:'启用状态（布尔值）'};
    for (const [key, description] of Object.entries(filters)) {
      if (!request.url.query.some(parameter => parameter.key === key)) {
        request.url.query.push({...pair(key,variable(key)),disabled:true,description:'可选，' + description});
      }
    }
    notes = 'page 从 0 开始，默认 0。size 为 1–100，默认 10。可选过滤项：'
      + Object.entries(filters).map(([key,label]) => key + ' ' + label).join('、')
      + '。响应的 content 是当前页，totalElements 是总条数，totalPages 是总页数，pageNumber 和 pageSize 描述当前页。';
    body = {content:[types ? type : row],totalElements:1,totalPages:1,pageNumber:0,pageSize:10};
    assertion = "pm.expect(body.content).to.be.an('array'); pm.expect(body.totalElements).to.be.a('number').and.at.least(body.content.length); pm.expect(body.pageNumber).to.be.a('number');";
  } else if (path === '/dict/items/label/{dictCode}/{value}') {
    notes = 'dictCode 是字典编码，value 是选项的业务值。返回显示标签的纯文本，可直接渲染为文本。';
    body = row.label;
    assertion = null;
  } else if (path === '/dict/items/map/{dictCode}') {
    notes = 'dictCode 必填。响应是以字典项 value 为键、label 为值的 JSON 对象。';
    body = {'1':'启用','0':'禁用'};
    assertion = "pm.expect(body).to.be.an('object'); pm.expect(Object.values(body).every(value => typeof value === 'string')).to.eql(true);";
  } else if (/ResponseEntity<List</.test(route.returnType)) {
    const listTypes = path.endsWith('/current');
    const overrides = path.includes('/overrides');
    notes = listTypes ? '读取当前可用的字典类型，无请求参数。'
      : overrides ? 'dictTypeId 取平台字典类型 ID。明细接口还需指定 tenantId。响应可能为空数组。'
      : path.endsWith('overlay-candidates') ? 'dictTypeId 取可用字典类型 ID，返回当前租户可覆盖的字典项。'
      : path.includes('{dictCode}') ? 'dictCode 取字典类型编码，返回该编码下的字典项。'
      : 'dictTypeId 取字典类型列表返回的 ID，返回该类型下的字典项。';
    body = overrides || path.endsWith('overlay-candidates') ? [] : [listTypes ? type : row];
    assertion = "pm.expect(body).to.be.an('array');";
  } else if (/ResponseEntity<Dict(Type|Item)ResponseDto>/.test(route.returnType)) {
    const types = path.startsWith('/dict/types/');
    notes = (path.includes('{dictCode}') ? 'dictCode 取字典编码。' : 'id 取相应列表或详情提供的记录 ID。')
      + '找到时返回对象，找不到时返回 404。';
    body = types ? type : path.startsWith('/dict/overlays/') ? {...row,baselineItemId:70} : row;
    assertion = "pm.expect(body.id).to.be.a('number');";
  } else return;
  request.description = '使用当前' + (platform ? '平台' : '租户') + '作用域下有权读取该资源的同源会话。\n\n' + notes
    + '\n\n示例编码及 ID 均为虚构，调用时替换为当前作用域内的实际值。';
  request.header.push(pair('Accept', assertion ? 'application/json' : 'text/plain'));
  saveExample(route,item,'查询成功（虚构数据）',200,'OK',body);
  const example = item.response.at(-1);
  for (const parameter of example.originalRequest.url.variable) parameter.value = params[parameter.key];
  if (/ResponseEntity<Dict(Type|Item)ResponseDto>/.test(route.returnType)) {
    saveExample(route,item,'记录不存在',404,'Not Found');
    item.response.at(-1).header = [];
    for (const parameter of item.response.at(-1).originalRequest.url.variable) {
      parameter.value = parameter.key === 'dictCode' ? 'DEMO_MISSING' : '999999';
    }
  }
  if (assertion) {
    add('test', ["pm.test('字典读取返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); " + assertion + " });"]);
  } else {
    example.body = body;
    example.header = [pair('Content-Type','text/plain')];
    add('test', ["pm.test('返回字典项标签文本', () => { pm.response.to.have.status(200); pm.expect(pm.response.headers.get('Content-Type')).to.include('text/plain'); pm.expect(pm.response.text()).to.be.a('string'); });"]);
  }
}

function avatarContract(route, item, add) {
  const base = '/sys/users/current/avatar';
  const operation = route.method + ' ' + route.path;
  const scope = {userId:'42',scopeType:'TENANT',scopeId:'3',profileRevision:'3'};
  const commandId = '00000000-0000-4000-8000-000000000045';
  const previewId = '00000000-0000-4000-8000-000000000046';
  const prepared = {commandId,previewId,sourceHash:'a'.repeat(64),releaseEpoch:'7',expiresAt:'2026-12-02T05:10:00Z'};
  const expected = {commandId,expectedRevision:'1',expectedActorId:'42',expectedScopeType:'TENANT',expectedScopeId:'3'};
  const read = route.method === 'GET' && [base, '/sys/users/{id}/avatar'].includes(route.path);
  const prepareUpload = operation === 'POST ' + base + '/prepare';
  const prepareDelete = operation === 'POST ' + base + '/delete-prepare';
  const upload = operation === 'POST ' + base;
  const remove = operation === 'DELETE ' + base;
  if (!(read || prepareUpload || prepareDelete || upload || remove)) return;
  const request = item.request;
  request.description = '发送同源会话 Cookie' + (read ? '。' : '及该会话的 CSRF 请求头。');
  if (read) {
    request.description += '\n\n' + (route.path === base ? '无路径参数。' : 'id 必填，取当前作用域下有权查看的用户 ID。')
      + '无查询参数或请求体。200 返回 image/png 二进制，请按图片读取；204 表示没有头像；携带匹配的 If-None-Match 时可返回 304。'
      + '使用 X-Avatar-Revision 取得头像修订号，并通过 X-Avatar-User-Id、X-Avatar-Profile-Revision 和 X-Avatar-Scope 核对响应归属。';
    request.header.push({...pair('If-None-Match',variable('avatarEtag')),disabled:true,description:'可选，使用上次读取同一对象时收到的 ETag'});
    saveExample(route,item,'没有头像',204,'No Content');
    const example = item.response.at(-1);
    if (route.path !== base) example.originalRequest.url.variable[0].value = scope.userId;
    example.header = [pair('Cache-Control','no-store, private'),pair('Vary','Cookie, Authorization'),
      pair('X-Avatar-Revision','1'),pair('X-Avatar-User-Id',scope.userId),
      pair('X-Avatar-Profile-Revision',scope.profileRevision),pair('X-Avatar-Scope','TENANT:3')];
    add('test', ["pm.test('头像读取返回图像或空响应', () => { pm.expect(pm.response.code).to.be.oneOf([200,204,304]); pm.expect(pm.response.headers.get('X-Avatar-Revision')).to.be.a('string').and.not.empty; if (pm.response.code === 200) pm.expect(pm.response.headers.get('Content-Type')).to.match(/^image\\//); else pm.expect(pm.response.text()).to.eql(''); });"]);
    return;
  }
  const preflight = prepareUpload || prepareDelete;
  const multipart = prepareUpload || upload;
  const input = preflight ? expected : {commandId,previewId};
  const variables = {commandId:'avatarCommandId',previewId:'avatarPreviewId',expectedRevision:'avatarRevision',
    expectedActorId:'avatarActorId',expectedScopeId:'avatarScopeId'};
  const template = Object.fromEntries(Object.entries(input).map(([key,value]) =>
    [key, variables[key] ? variable(variables[key]) : value]));
  request.description += '\n\n无路径或查询参数。' + (multipart
    ? '使用 multipart/form-data，把下述字段和一个 file 文件放入表单。文件必须非空且不超过 1 MiB，支持 PNG、JPEG、GIF 或 WebP（须匹配实际格式及服务端解码能力）。提交时使用预检的同一图片。'
    : '使用 application/json 请求体。');
  request.description += preflight
    ? ' commandId 为本次命令的小写 UUID，expectedRevision 取读取响应的 X-Avatar-Revision。expectedActorId、expectedScopeType、expectedScopeId 取当前会话身份和作用域。平台作用域在表单中省略 expectedScopeId，JSON 中可传 null。响应的 previewId 用于确认提交，expiresAt 是确认期限。'
    : ' commandId 和 previewId 取对应预检响应并原样提交。成功响应的 present 表示现在是否有头像，revision 是更新后的头像修订号。';
  request.description += preflight
    ? ' 本地变量 avatarCommandId、avatarRevision、avatarActorId、avatarScopeId 分别对应上述命令、修订号、操作者和租户。模板默认 TENANT，平台调用改为 PLATFORM。'
    : ' 将预检返回的两个值填入本地 avatarCommandId 和 avatarPreviewId，再发送。';
  if (multipart) {
    request.url.query = [];
    request.url.raw = request.url.raw.split('?')[0];
    request.body.formdata = [...Object.entries(template).map(([key,value]) => ({...pair(key,value), type:'text',
      ...(key === 'expectedScopeId' ? {description:'租户必填，平台请禁用'} : {})})), {key:'file',type:'file',src:[]}];
  } else request.body.raw = JSON.stringify(template,null,2);
  saveExample(route,item,preflight ? '预检成功，等待用户确认' : '头像操作成功',200,'OK',
    preflight ? prepared : {...scope, success:true, present:upload, revision:'2'},multipart ? undefined : input);
  const example = item.response.at(-1);
  if (multipart) {
    for (const field of example.originalRequest.body.formdata) {
      if (Object.hasOwn(input,field.key)) field.value = input[field.key];
    }
  }
  example.header = [pair('Content-Type','application/json'),pair('Cache-Control','private, no-store'),pair('Vary','Cookie, Authorization')];
  const check = preflight ? "pm.expect(body.previewId).to.be.a('string').and.not.empty; pm.expect(body.expiresAt).to.be.a('string');"
    : "pm.expect(body.success).to.eql(true); pm.expect(body.present).to.eql(" + upload + ");";
  add('test', ["pm.test('头像操作返回预期结果', () => { pm.response.to.have.status(200); const body = pm.response.json(); " + check + " });"]);
}

function selfIdentityContract(route, item, add) {
  const operation = route.method + ' ' + route.path;
  const profile = {displayName:'演示用户', email:'demo@example.invalid', phone:'5550100'};
  const commandId = '00000000-0000-4000-8000-000000000044';
  const readProfile = {userId:'42', revision:'3', profile};
  const samples = {
    'GET /self/identity/profile': {
      notes:'无输入参数。profile 包含显示名称 displayName、电子邮件 email 和电话 phone。修改前读取 revision 并保留原始字符串。',
      output:readProfile,
      assertion:"pm.expect(body.revision).to.be.a('string').and.match(/^[1-9][0-9]*$/); pm.expect(body.profile).to.be.an('object');",
    },
    'PUT /self/identity/profile': {
      notes:'commandId 为小写 UUID，expectedRevision 为读取接口返回的正整数十进制字符串。profile 提供完整资料，displayName、email、phone 分别最多 100、254、50 字符，不能含控制字符。成功后使用响应的新 revision。',
      input:{commandId,expectedRevision:'3',profile:{...profile,displayName:'更新后的演示用户'}},
      output:{...readProfile,revision:'4',profile:{...profile,displayName:'更新后的演示用户'}},
      assertion:"const input = JSON.parse(pm.variables.replaceIn(pm.request.body.raw)); pm.expect(body.profile.displayName).to.eql(input.profile.displayName); pm.expect(body.revision).to.be.a('string');",
    },
    'GET /self/identity/credential': {
      notes:'无输入参数。state 描述全局密码凭据状态，ABSENT 时没有 credentialId 且 generation 为 "0"。canChangePassword 表示当前凭据是否可修改。按 newPasswordRules 校验新密码，不读取或显示密码材料。',
      output:{userId:'42',credentialId:'91',generation:'2',realmKey:'GLOBAL',state:'ACTIVE',
        sharedAcrossScopes:true,canChangePassword:true,newPasswordRules:{minLength:12,maxUtf8Bytes:72}},
      assertion:"pm.expect(body.canChangePassword).to.be.a('boolean'); pm.expect(body.generation).to.be.a('string'); pm.expect(body.newPasswordRules.minLength).to.be.a('number'); pm.expect(body).not.to.have.property('password');",
    },
    'POST /self/identity/password': {
      notes:'先查本人凭据，确认 canChangePassword，使用返回的 credentialId 和 generation 作为 expectedCredentialId、expectedGeneration，两者为正整数十进制字符串。commandId 为小写 UUID。oldPassword 与 newPassword 仅使用本地私有变量，新密码至少 12 字符、最多 72 UTF-8 字节且不含控制字符。confirmAccountChange 为布尔 true，表示确认修改整个账号的密码。成功后按 requiresRelogin 重新登录。',
      input:{commandId,expectedCredentialId:'91',expectedGeneration:'2',oldPassword:variable('oldPassword'),
        newPassword:variable('newPassword'),confirmAccountChange:true},
      output:{requiresRelogin:true,affectedRealm:'GLOBAL'},
      assertion:"pm.expect(body.requiresRelogin).to.eql(true); pm.expect(body.affectedRealm).to.eql('GLOBAL');",
    },
  };
  const sample = samples[operation];
  if (!sample) return;
  item.request.description = '使用本人同源会话 Cookie' + (route.method === 'GET' ? '。' : '及同一会话的 CSRF 请求头。')
    + '\n\n' + sample.notes + '\n\n返回 subjectId、scopeType、permissionsVersion 和可用的 tenantId，供前端确认响应仍属于当前授权上下文。';
  item.request.header.push(pair('Accept','application/json'));
  saveExample(route,item,'成功响应（虚构数据）',200,'OK',
    {subjectId:'42',scopeType:'TENANT',tenantId:'3',permissionsVersion:'example-version',...sample.output},sample.input);
  add('test', ["pm.test('本人账号接口返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.subjectId).to.be.a('string'); "
    + sample.assertion + " });"]);
}

function globalIdentityDeletionContract(route, item, add) {
  if (route.method !== 'POST' || route.path !== '/platform/identities/{userId}/deletion') return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.url.variable[0].value = variable('deleteIdentityUserId');
  request.description = '使用有删除权限的平台会话。路径 userId 必填，为待删除测试账号的正整数 ID。先读取同一目标的 GET /platform/identities/{userId}，确认 userId 匹配、builtin 和 deleted 均为 false。目标不能是当前操作者。无查询参数。'
    + '\n\nJSON 只包含必填的 commandId（小写 UUID）和 expectedRevision（读取响应中的正整数十进制字符串）。填入本地 deleteIdentityRevision。启用 allowWrites 后前置脚本取得当前会话的 CSRF。按服务端要求完成二次验证，再确认目标。'
    + '\n\n成功返回 200，deleted 为 true，revision 为删除后的新修订号，定义中的四个账号状态标志均为 false。操作会回收目标账号的会话。提交结果不明时重新读取目标。';
  const input = {commandId:'00000000-0000-4000-8000-000000000054',expectedRevision:'3'};
  request.body.raw = JSON.stringify({commandId:'{{$guid}}',expectedRevision:variable('deleteIdentityRevision')},null,2);
  saveExample(route,item,'账号删除成功（虚构数据）',200,'OK',
    {subjectId:'11',scopeType:'PLATFORM',tenantId:null,permissionsVersion:'example-version',userId:'42',
      revision:'4',builtin:false,deleted:true,editPresentation:{state:'UNAVAILABLE',editableFields:[]},
      definition:{username:'postman.demo',userCode:'postman-demo',enabled:false,
        accountNonExpired:false,accountNonLocked:false,credentialsNonExpired:false}},input);
  item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('删除响应确认目标账号状态', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.userId).to.eql(pm.variables.get('deleteIdentityUserId')); pm.expect(body.deleted).to.eql(true); pm.expect(body.definition.enabled).to.eql(false); });"]);
}

function platformPasswordResetContract(route, item, add) {
  if (route.path !== '/platform/identities/{userId}/password-reset') return;
  const read = route.method === 'GET';
  const request = item.request;
  const context = {subjectId:'11',scopeType:'PLATFORM',tenantId:null,permissionsVersion:'example-version'};
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有相应权限的平台会话。路径 userId 必填，从平台用户列表取得目标账号的正整数 ID。目标必须是另一账号。无查询参数。';
  if (read) {
    request.description += '\n\n无请求体。200 响应包含目标 userId、全局凭据 credentialId、generation、realmKey、state 和 sharedAcrossScopes。credentialId 与 generation 为十进制字符串，提交时使用同一次读取的两个值。';
    saveExample(route,item,'读取凭据状态（虚构数据）',200,'OK',
      {...context,userId:'42',credentialId:'91',generation:'2',realmKey:'GLOBAL',state:'ACTIVE',sharedAcrossScopes:true});
  } else {
    request.description += '\n\n先读取同一目标的密码重置查询。Body 中 commandId 为小写 UUID，expectedCredentialId 和 expectedGeneration 是查询返回的正整数十进制字符串，confirmAccountChange 为布尔 true。'
      + 'newPassword 为本地私有测试值，长度为 12–1024 个 UTF-16 代码单元且不含控制字符。原始 JSON 中的引号或反斜杠需要正确转义。'
      + '\n\n启用 allowWrites 后前置脚本取得同一会话的 CSRF。成功返回 200，targetUserId 为目标账号，affectedRealm 为 GLOBAL，targetRequiresRelogin 为 true。';
    const input = {commandId:'00000000-0000-4000-8000-000000000053',expectedCredentialId:'91',expectedGeneration:'2',
      newPassword:variable('newPassword'),confirmAccountChange:true};
    request.body.raw = JSON.stringify({...input,commandId:'{{$guid}}',
      expectedCredentialId:variable('resetCredentialId'),expectedGeneration:variable('resetCredentialGeneration')},null,2);
    saveExample(route,item,'重置成功（虚构数据）',200,'OK',
      {...context,targetUserId:'42',affectedRealm:'GLOBAL',targetRequiresRelogin:true},input);
  }
  item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('密码重置接口返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.scopeType).to.eql('PLATFORM'); "
    + (read ? "pm.expect(body.realmKey).to.eql('GLOBAL'); pm.expect(body.generation).to.be.a('string');"
      : "pm.expect(body.affectedRealm).to.eql('GLOBAL'); pm.expect(body.targetRequiresRelogin).to.eql(true);") + " });"]);
}

function globalIdentityContract(route, item, add) {
  const base = '/platform/identities';
  const target = base + '/{userId}';
  const create = route.method === 'POST' && route.path === base;
  const update = route.method === 'PUT' && route.path === target;
  const read = route.method === 'GET' && [target,target + '/edit'].includes(route.path);
  if (!create && !update && !read) return;
  const request = item.request;
  const definition = {username:'postman.demo',userCode:'postman-demo',enabled:true,accountNonExpired:true,
    accountNonLocked:true,credentialsNonExpired:true};
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有操作权限的平台会话 Cookie。无查询参数。';
  if (!create) request.description += '路径参数 userId 必填，从平台用户列表取得目标用户的正整数 ID。';
  if (read) {
    request.description += '\n\n无请求体。普通读取用于查看定义，/edit 读取用于编辑并返回当前修订号。根据 editPresentation.state 和 editableFields 确定可编辑字段，保存仍以服务端授权为准。';
  } else {
    request.description += '\n\nBody 必填。commandId 为本次提交的小写 UUID，重试同一提交时沿用原 UUID。definition 为完整对象，username 和 userCode 分别为 1–50 和 1–64 字符的字符串。两者可用字母、数字、点、下划线和横线，username 还允许 @。enabled、accountNonExpired、accountNonLocked、credentialsNonExpired 均为必填布尔值。'
      + '\n\n启用 allowWrites 后，前置脚本将取得当前会话的 CSRF。按服务端要求完成必要的二次验证。';
    if (update) request.description += '\n\n先发送同一目标的 GET /platform/identities/{userId}/edit。expectedRevision 必填，将其返回的 revision 字符串放入本地 identityRevision，复制返回的完整 definition，再编辑获准的字段。userCode 保持不变，内置账号不能改用户名。';
    else request.description += '\n\n为待创建的测试账号填写未占用的 username 和 userCode。此请求创建共享身份定义。';
    request.body.raw = JSON.stringify({commandId:'{{$guid}}',
      ...(update ? {expectedRevision:variable('identityRevision')} : {}),definition},null,2);
  }
  const status = create ? 201 : 200;
  request.description += '\n\n成功返回 ' + status + '，包含 userId、revision、definition、builtin、deleted、editPresentation 和会话上下文字段。userId 与 revision 均为字符串。';
  const input = read ? undefined : {commandId:'00000000-0000-4000-8000-000000000046',
    ...(update ? {expectedRevision:'3'} : {}),definition};
  saveExample(route,item,'成功响应（虚构数据）',status,create?'Created':'OK',
    {subjectId:'11',scopeType:'PLATFORM',tenantId:null,permissionsVersion:'example-version',userId:'42',
      revision:create?'1':update?'4':'3',definition,builtin:false,deleted:false,
      editPresentation:read?{state:'AVAILABLE',editableFields:Object.keys(definition).filter(field=>field!=='userCode')}
        :{state:'UNAVAILABLE',editableFields:[]}},input);
  if (!create) item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('共享身份响应符合预期', () => { pm.response.to.have.status(" + status + "); const body = pm.response.json(); pm.expect(body.scopeType).to.eql('PLATFORM'); pm.expect(body.userId).to.be.a('string'); pm.expect(body.revision).to.be.a('string'); pm.expect(body.definition).to.be.an('object'); });"]);
}

function identityProvisionContract(route, item, add) {
  const platform = route.path === '/platform/user-provisions';
  if (route.method !== 'POST' || (!platform && route.path !== '/sys/user-provisions')) return;
  const profile = {displayName:'演示账号',email:'provision-demo@example.invalid',phone:null};
  const input = {commandId:'{{$guid}}',username:variable('provisionUsername'),userCode:variable('provisionUserCode'),
    profile,initialPassword:variable('initialPassword')};
  const scopeType = platform ? 'PLATFORM' : 'TENANT';
  item.request.header.push(pair('Accept','application/json'));
  item.request.body.raw = JSON.stringify(input,null,2);
  item.request.description = '使用有创建权限的' + (platform ? '平台' : '当前租户')
    + '会话。无路径参数和查询参数。准备好测试账号及补偿后启用 allowWrites，前置脚本会取得同一会话的 CSRF。'
    + '\n\nBody 为 JSON。commandId 必填，是小写 UUID。同一提交重试时保留原 UUID 和原请求内容。'
    + 'username 必填，1–50 字符，可用字母、数字、点、下划线、@ 和横线。userCode 必填，1–64 字符，可用字母、数字、点、下划线和横线。填写实际可用的测试账号标识。'
    + 'profile 必填，displayName、email、phone 可用字符串或 null，不能含控制字符，长度上限分别为 '
    + (platform ? '64' : '100') + '、254、50。initialPassword 必填，使用本地私有测试值，不含控制字符，'
    + (platform ? '至少 12 个 UTF-16 代码单元，最多 72 个 UTF-8 字节。' : '长度为 12–1024 个 UTF-16 代码单元。')
    + '若在原始 JSON 模板中使用含引号或反斜杠的变量值，须保留有效的 JSON 转义。'
    + '\n\n成功返回 201。userId 为新建用户的字符串 ID，revision 为资料修订号，profile 为保存后的资料。'
    + 'subjectId 为当前操作者，scopeType、tenantId 和 permissionsVersion 描述调用上下文。';
  saveExample(route,item,'创建成功（虚构数据）',201,'Created',
    {subjectId:'11',scopeType,tenantId:platform?null:'3',permissionsVersion:'example-version',
      userId:'42',revision:'1',profile},
    {...input,commandId:'00000000-0000-4000-8000-000000000045',username:'postman.provision.demo',userCode:'postman-provision-demo'});
  add('test', ["pm.test('账号创建响应符合预期', () => { pm.response.to.have.status(201); const body = pm.response.json(); pm.expect(body.scopeType).to.eql('" + scopeType + "'); pm.expect(body.userId).to.be.a('string'); pm.expect(body.revision).to.be.a('string'); pm.expect(body.profile).to.be.an('object'); });"]);
}

function tenantProfileContract(route, item, add) {
  const base = '/sys/users/{userId}/profile';
  const editing = route.path === base + '/edit' && route.method === 'GET';
  if (!editing && route.path !== base) return;
  const writing = route.method === 'PUT';
  const profile = {displayName:'演示用户',email:'demo@example.invalid',phone:'5550100'};
  const request = item.request;
  request.url.variable[0].description = '必填。当前租户内目标用户的正整数十进制 ID，从用户列表取得。';
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有权访问目标用户的租户会话。路径参数 userId 必填，从当前租户用户列表取得正整数 ID。无查询参数。';
  if (writing) {
    request.description += '\n\n发送前先读取同一用户的 GET /sys/users/{userId}/profile/edit，将响应 revision 放入 profileRevision 本地变量。启用 allowWrites 后，前置脚本会读取当前会话的 CSRF token。\n\n'
      + 'Body 必填。commandId 是本次命令的小写 UUID，模板每次发送时生成；重试同一命令时请保留原 UUID。expectedRevision 是必填的正整数十进制字符串。profile 是必填对象，提交完整资料。displayName、email、phone 为字符串，最多分别 100、254、50 字符，不能包含控制字符。';
    request.body.raw = JSON.stringify({commandId:'{{$guid}}',expectedRevision:variable('profileRevision'),profile},null,2);
  } else {
    request.description += editing ? '\n\n读取用于编辑的资料和 revision，保存时传入 expectedRevision。' : '\n\n读取目标用户资料。';
  }
  request.description += '\n\n成功返回 200。subjectId 是会话主体，userId 是目标用户。tenantId、scopeType 和 permissionsVersion 描述当前授权上下文。revision 为字符串，profile 含 displayName、email 和 phone。';
  saveExample(route,item,'成功响应（虚构数据）',200,'OK',
    {subjectId:'11',scopeType:'TENANT',tenantId:'3',permissionsVersion:'example-version',
      userId:'42',revision:writing?'4':'3',profile},
    writing ? {commandId:'00000000-0000-4000-8000-000000000044',expectedRevision:'3',profile} : undefined);
  item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('租户用户资料响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.scopeType).to.eql('TENANT'); pm.expect(body.userId).to.be.a('string'); pm.expect(body.revision).to.be.a('string'); pm.expect(body.profile).to.be.an('object'); });"]);
}

function totpManagementContract(route, item, add) {
  const base = '/self/identity/totp';
  const commandId = '00000000-0000-4000-8000-000000000042';
  const enrollmentId = '00000000-0000-4000-8000-000000000043';
  const credential = {userId:'42', generation:'0', realmKey:'GLOBAL', state:'ABSENT', sharedAcrossScopes:true};
  const enrollment = {enrollmentId, revision:'1', state:'PENDING', expiresAt:'2026-12-02T05:10:00Z', baseCredentialGeneration:'0'};
  const setup = route.path === base + '/enrollments';
  const activate = route.path === base + '/enrollments/{enrollmentId}/activate';
  const revoke = route.path === base + '/revoke';
  const read = route.method === 'GET' && route.path === base;
  if (!(read || setup || activate || revoke)) return;
  const request = item.request;
  request.description = '使用本人同源会话 Cookie' + (read ? '。' : '及同一会话的 CSRF 请求头。')
    + '\n\n响应中的 subjectId、scopeType、tenantId（租户会话）与 permissionsVersion 用于核对当前授权上下文。';
  request.header.push(pair('Accept','application/json'));
  const context = {subjectId:'42',scopeType:'TENANT',tenantId:'3',permissionsVersion:'example-version'};
  let input, output, assertion;
  if (read) {
    request.description += '\n\n无输入参数。credential 表示当前账号的全局 TOTP 凭据；generation 是字符串世代号，ABSENT 时为 "0" 且无 credentialId。enrollment 给出登记状态、ID、revision 和过期时间。响应不含绑定 URI 或密钥。';
    output = {credential, enrollment};
    assertion = "pm.expect(body.credential.realmKey).to.eql('GLOBAL'); pm.expect(body.enrollment).to.be.an('object'); pm.expect(body).not.to.have.property('otpauthUri');";
  } else {
    request.description += '\n\ncommandId 是本次命令的小写 UUID。世代号和修订号必须使用十进制字符串，从本人 TOTP 查询取当前值。按服务端资源配置完成所需附加验证。';
    if (setup) {
      input = {commandId, expectedCredentialGeneration:'0', expectedEnrollmentId:null, expectedEnrollmentRevision:'0'};
      output = {view:{credential,enrollment}, otpauthUri:'{{localOnlyEnrollmentUri}}'};
      request.description += '\n\nexpectedCredentialGeneration 填当前 credential.generation。首次登记且无既有登记时，expectedEnrollmentId 为 null，expectedEnrollmentRevision 为 "0"；已有登记时使用其 ID 和 revision。只有本响应返回敏感 otpauthUri，用于当场生成二维码，不写日志或共享变量。示例 URI 为占位符。';
      assertion = "pm.expect(body.view.enrollment.enrollmentId).to.be.a('string').and.not.empty; pm.expect(body.otpauthUri).to.match(/^otpauth:/);";
    } else if (activate) {
      input = {commandId,expectedEnrollmentRevision:'1',expectedCredentialGeneration:'0',totpCode:'{{totpCode}}'};
      request.description += '\n\n路径 enrollmentId 来自登记响应，expectedEnrollmentRevision 使用该登记的 revision，expectedCredentialGeneration 使用凭据当前世代。totpCode 必须为当期六位数字字符串。422 TOTP_ENROLLMENT_CODE_REJECTED 表示验证码未通过或尝试次数受限。';
    } else {
      input = {commandId,expectedCredentialId:'91',expectedCredentialGeneration:'2',confirmAccountRevocation:true};
      request.description += '\n\nexpectedCredentialId 和 expectedCredentialGeneration 取当前凭据的 ID 与世代。confirmAccountRevocation 是 JSON 布尔值，明确同意撤销整个账号的 TOTP 时填 true。';
    }
    if (!setup) {
      output = {requiresRelogin:true};
      assertion = "pm.expect(body.requiresRelogin).to.eql(true);";
      request.description += '\n\n成功后旧会话失效，按 requiresRelogin 重新登录。';
    }
  }
  saveExample(route,item,'成功响应（虚构数据）',200,'OK',{...context,...output},input);
  if (activate) {
    saveExample(route,item,'登记验证码未通过或受限',422,'Unprocessable Content',
      {code:'TOTP_ENROLLMENT_CODE_REJECTED',message:'验证码未通过或尝试次数受限，请核对当前绑定二维码对应的验证码后重试'},input);
    for (const example of item.response) example.originalRequest.url.variable[0].value = enrollmentId;
  }
  add('test', ["pm.test('本人 TOTP 接口返回预期结构', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.subjectId).to.be.a('string'); "
    + assertion + " });"]);
}

function sessionContract(route, item, add) {
  const token = route.method + ' ' + route.path;
  const request = item.request;
  if (token === 'GET /' && route.controller.endsWith('.IndexController')) {
    request.description = '主应用根路径。无路径参数、查询参数或请求体。请求通过安全链并到达控制器时返回 200，无响应体。';
    saveExample(route,item,'根路径响应',200,'OK');
    add('test', ["pm.test('根路径返回空响应', () => { pm.response.to.have.status(200); pm.expect(pm.response.text()).to.eql(''); });"]);
    return;
  }
  const loginPage = token === 'GET /login' && route.controller.endsWith('.LoginController') && route.module !== 'tiny-web';
  if (loginPage || ['GET /self/security/totp-bind','GET /self/security/totp-verify'].includes(token)) {
    const binding = route.path.endsWith('/totp-bind');
    request.description = (loginPage ? '打开登录页面。' : '使用已通过密码校验的同源会话，打开' + (binding ? 'TOTP 绑定' : 'TOTP 验证') + '页面。')
      + '无路径参数和请求体。查询参数 redirect 可选，传入同源站内路径，默认 /。';
    if (loginPage) request.description += 'error 和 message 是可选的页面提示字符串。登录凭据通过 POST /login 提交。';
    request.description += '\n\n开发配置返回 302，Location 指向配置的 Vite 页面并携带处理后的查询参数。生产配置转发到 SPA，返回 200 和 HTML。页面操作继续通过浏览器完成。';
    request.header.push(pair('Accept','text/html'));
    if (loginPage) {
      request.url.query = [pair('redirect','%2F'),{...pair('error','true'),disabled:true},
        {...pair('message',variable('loginPageMessage')),disabled:true}];
      request.url.raw += '?redirect=%2F';
    } else {
      request.url.query.find(param=>param.key==='redirect').value = '%2F';
      request.url.raw = request.url.raw.replace(/([?&]redirect=)\/(?=&|$)/, '$1%2F');
    }
    item.protocolProfileBehavior = {followRedirects:false};
    saveExample(route,item,'开发环境页面跳转',302,'Found');
    item.response.at(-1).header = [pair('Location','http://localhost:5173' + route.path + '?redirect=%2F')];
    saveExample(route,item,'生产环境页面转发（简化 HTML）',200,'OK');
    item.response.at(-1).header = [pair('Content-Type','text/html')];
    item.response.at(-1).body = '<!doctype html><html><body><div id="app"></div></body></html>';
    add('test', ["pm.test('返回页面或开发跳转', () => { pm.expect(pm.response.code).to.be.oneOf([200,302]); if (pm.response.code === 302) pm.expect(pm.response.headers.get('Location')).to.include('" + route.path + "'); else pm.expect(pm.response.headers.get('Content-Type')).to.include('text/html'); });"]);
    return;
  }
  if (token === 'GET /self/security/status') {
    request.description = '读取当前会话的 MFA 状态。发送同源会话 Cookie，无路径参数、查询参数或请求体。已完成密码但等待 TOTP 的会话也可读取。\n\n'
      + '200 返回布尔字段 totpBound（已绑定）、totpActivated（已激活）、forceMfa（策略要求 MFA）、disableMfa（策略禁用 MFA）和 requireTotp（当前会话还需完成 TOTP）。'
      + '前端根据 requireTotp 决定是否继续验证，根据绑定和激活状态选择验证页或绑定页。租户会话还会返回活动租户和作用域标识。';
    request.header.push(pair('Accept','application/json'));
    saveExample(route,item,'平台会话仍需完成 TOTP',200,'OK',
      {totpBound:true,totpActivated:true,forceMfa:true,disableMfa:false,requireTotp:true,activeScopeType:'PLATFORM'});
    add('test', ["pm.test('返回 MFA 状态且不含凭据材料', () => { pm.response.to.have.status(200); const body = pm.response.json(); for (const field of ['totpBound','totpActivated','forceMfa','disableMfa','requireTotp']) pm.expect(body[field], field).to.be.a('boolean'); for (const field of ['secret','secretKey','otpauthUri','password']) pm.expect(body).not.to.have.property(field); });"]);
    return;
  }
  if (token === 'POST /auth/logout') {
    request.description = '退出当前 Web 会话。发送同源 Cookie 和该会话的 CSRF 请求头。无路径参数、查询参数或请求体。'
      + '\n\n成功时服务端使当前会话失效，并清理 JSESSIONID 和 XSRF-TOKEN。浏览器按 302 Location 导航到登录页。可再次请求 GET /sys/users/current 确认旧会话已被拒绝。';
    item.protocolProfileBehavior = {followRedirects:false};
    item.response.push({id:uuid(route.id + ':example:logout'), name:'退出后导航到登录页', code:302, status:'Found',
      originalRequest:structuredClone(request), header:[pair('Location','/login?logout')], body:''});
    add('test', ["pm.test('退出后导航至登录页', () => { pm.response.to.have.status(302); pm.expect(pm.response.headers.get('Location') || '').to.match(/(?:^|\\/)login\\?logout(?:&|$)/); });"]);
    return;
  }
  if (token === 'POST /self/security/totp/check') {
    request.description = '在已有密码会话中验证当前 TOTP。发送同源 Cookie 和 CSRF 请求头。JSON 仅需 totpCode，必须是 6 位数字字符串，保留前导零。\n\n'
      + '200 时读取 success。true 表示会话验证通过，随后读取当前用户；false 表示验证未通过。400 表示格式有误，401 表示没有有效认证或认证被拒绝。不要把验证码保存在共享环境。';
    request.body.raw = JSON.stringify({totpCode:variable('totpCode')}, null, 2);
    request.header.push(pair('Accept','application/json'));
    saveExample(route, item, 'TOTP 验证通过', 200, 'OK',
      {success:true, activeTenantId:3, activeScopeType:'TENANT', activeScopeId:3}, {totpCode:'012345'});
    saveExample(route, item, '验证码格式错误', 400, 'Bad Request',
      {success:false,error:'验证码格式错误'}, {totpCode:'12345'});
    add('test', ["pm.test('TOTP 已验证', () => { pm.response.to.have.status(200); pm.expect(pm.response.json().success).to.eql(true); });"]);
    return;
  }
  if (token === 'POST /self/security/totp/check-form') {
    request.description = '提交 TOTP 登录页面的表单。使用已有密码会话的同源 Cookie 和 CSRF。表单必填 totpCode（6 位数字，保留前导零）和 redirect（站内相对路径，例 /）。浏览器也可用 GET /csrf 得到的 parameterName 和 token 放入隐藏表单字段。\n\n'
      + '查看 302 的 Location。普通站内跳转示例先到 /bootstrap，再进入目标页。跳回登录或验证页时保留错误提示并按页面处理。完成后重新读取当前用户确认会话。';
    request.url.query = [];
    request.url.raw = request.url.raw.split('?')[0];
    request.header.push(pair('Content-Type','application/x-www-form-urlencoded'));
    request.body = {mode:'urlencoded', urlencoded:[
      {...pair('totpCode',variable('totpCode')),description:'必填，当前六位验证码，仅在本地私有变量提供'},
      {...pair('redirect','/'),description:'必填，站内相对路径'}]};
    item.protocolProfileBehavior = {followRedirects:false};
    for (const [name, location] of [['验证成功，进入会话启动页','/bootstrap?redirect=%2F'],
      ['会话未能升级，重新登录','/login?redirect=%2F&error=' + encodeURIComponent('登录状态更新失败，请重新登录')]]) {
      item.response.push({id:uuid(route.id + ':example:' + name), name, code:302, status:'Found',
        originalRequest:structuredClone(request), header:[pair('Location',location)], body:''});
    }
    add('test', ["pm.test('表单验证后进入启动页', () => { pm.response.to.have.status(302); pm.expect(pm.response.headers.get('Location') || '').to.match(/(?:^|\\/)bootstrap(?:[?]|$)/); });"]);
    return;
  }
  if (token === 'POST /login' && route.module !== 'tiny-web') {
    request.description = [
      '主应用使用 GET /login 打开登录页，通过本请求 POST /login 提交凭据并建立 Web 会话。原 POST /auth/login 已移除。',
      '请求体使用 application/x-www-form-urlencoded。username、password 必填，仅在本地私有变量填写。tenantCode 可选：租户登录填有效租户编码，平台登录省略该字段。redirect 可选，填站内相对路径，例如 /。',
      '点击 Send 时，前置脚本自动从同源 GET /csrf 获取 token，并在同一 Cookie 会话中发送响应指定的 CSRF 请求头。登录无需开启 allowWrites。',
      '此接口通过 Location 导航。302 可能跳转到目标页、TOTP 验证或绑定页，或者 /login?error=true。不能只凭 302 判断登录成功。完成所需 MFA 后，使用同一 Cookie 会话请求 GET /sys/users/current 确认身份。',
    ].join('\n\n');
    const fields = request.body.urlencoded;
    for (const [key, description] of [['username','必填，账号名'],['password','必填，账号密码，仅保存在私有变量']]) {
      fields.find(field => field.key === key).description = description;
    }
    fields.push({...pair('redirect', '/'), disabled:true, description:'可选，站内相对路径'});
    item.protocolProfileBehavior = {followRedirects:false};
    for (const [name, location] of [['登录获准继续导航','/'],['认证失败，返回登录页','/login?error=true']]) {
      item.response.push({id:uuid(route.id + ':example:' + name), name, code:302, status:'Found',
        originalRequest:structuredClone(request), header:[pair('Location',location)], body:''});
    }
    const tenantRequest = structuredClone(request);
    tenantRequest.body.urlencoded.find(field => field.key === 'tenantCode').disabled = false;
    item.response.push({id:uuid(route.id + ':example:tenant-totp'), name:'租户密码验证后进入 TOTP 挑战',
      code:302, status:'Found', originalRequest:tenantRequest,
      header:[pair('Location','/self/security/totp-verify?redirect=%2F')], body:''});
    saveExample(route, item, '未携带 CSRF 请求头', 403, 'Forbidden',
      {timestamp:'2026-12-02T06:32:49Z', status:403, error:'Forbidden', message:'Forbidden', path:'/login'});
    item.response.at(-1).header = [pair('Content-Type','application/json')];
    item.response.at(-1).originalRequest.header.push(pair('Accept','application/json'));
    add('test', ["pm.test('登录返回导航响应', () => { pm.response.to.have.status(302); pm.expect(pm.response.headers.get('Location')).to.be.a('string').and.not.empty; });",
      "pm.test('密码认证未返回登录错误', () => { pm.expect(pm.response.headers.get('Location') || '').not.to.match(/(?:[?&])error=true(?:&|$)/); });"]);
    return;
  }
  if (token === 'GET /csrf') {
    request.description = [
      '取得同源 Web 请求使用的 CSRF token。',
      '请求：GET /csrf。无需路径参数、查询参数、请求体或 CSRF 请求头。浏览器在同源请求中处理 Cookie。',
      '成功响应：200，JSON 对象。\n- token（字符串）：后续写请求中的 CSRF 值。\n- headerName（字符串）：发送 token 时使用的请求头名，例如 X-XSRF-TOKEN。\n- parameterName（字符串）：表单字段名，例如 _csrf。',
      '调用顺序：先请求 /csrf，再在同源 POST、PUT、PATCH 或 DELETE 中设置响应指定的请求头。例如 fetch(url, { method: "POST", headers: { [headerName]: token } })。业务接口所需的会话、权限及请求体仍按各自契约提供。',
      '保存的响应示例使用占位 token，实际请求须从服务端获取。',
    ].join('\n\n');
    saveExample(route, item, '当前会话 CSRF（占位内容）', 200, 'OK',
      {token:'example-token-not-for-execution', parameterName:'_csrf', headerName:'X-XSRF-TOKEN'});
    return;
  }
  if (token === 'GET /sys/users/current') {
    request.header.push(pair('Accept', 'application/json'));
    addIdentityResponse(route, item, add, '当前账号（主要字段）');
    saveExample(route, item, '访问令牌已撤销', 401, 'Unauthorized',
      {error:'token_revoked', error_description:'authenticated strong token state is no longer valid'});
    const revoked = item.response.at(-1);
    revoked.originalRequest.header.push(pair('Authorization', 'Bearer example-access-token'));
    revoked.header.push(pair('WWW-Authenticate', identitySpec.components.headers.InvalidBearer.example));
    return;
  }
  if (token === 'GET /sys/users/current/login-history') {
    request.description = '查询当前账号在当前活动作用域的登录历史。使用同源 Session Cookie，无路径参数或请求体。\n\n'
      + 'page 从 0 开始，默认 0。size 默认 20，最大 100，起始偏移 page × size 不得超过 100000。sort 可省略，只接受 createdAt,desc。接口不接受其他过滤参数。'
      + '\n\n200 返回 content（本页记录）、totalElements（总条数）、totalPages（总页数）、number（页码）和 size（页大小）。';
    request.url.query.push({...pair('sort','createdAt,desc'),disabled:true,description:'可选，仅接受 createdAt,desc'});
    request.header.push(pair('Accept','application/json'));
    saveExample(route,item,'登录历史为空',200,'OK',
      {success:true,content:[],totalElements:0,totalPages:0,number:0,size:20});
    add('test', ["pm.test('返回当前账号的登录历史分页', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.success).to.eql(true); pm.expect(body.content).to.be.an('array'); for (const field of ['totalElements','totalPages','number','size']) pm.expect(body[field], field).to.be.a('number').and.at.least(0); pm.expect(body.content.length).to.be.at.most(body.size); });"]);
    return;
  }
  const reauthenticate = token === 'POST /sys/users/current/active-scope/reauthenticate';
  if (token !== 'POST /sys/users/current/active-scope' && !reauthenticate) return;
  request.description += '\n\n使用有效 Web Session 和同一会话的 CSRF token。scopeType 必填，为 TENANT 或 PLATFORM。scopeId 字段必须提供：TENANT 使用正整数的十进制字符串（如 "3"，最大为有符号 64 位整数）；PLATFORM 使用 JSON null。目标需要有效资格。成功后会改变当前 Session 的作用域，请重新读取 GET /sys/users/current。403 表示目标不可用，409 表示需要重新验证目标凭据。保存的示例使用虚构资料，不应直接提交。';
  request.header.push(pair('Accept', 'application/json'));
  const credentials = reauthenticate ? {password:variable('targetScopePassword')} : {};
  if (reauthenticate) request.description += '\n\n仅在目标要求重新验证时使用，password 为该目标所需的原始密码，非空且最多 1024 字符。在本地私有环境填写。验证失败返回 403 TARGET_VERIFICATION_FAILED，当前作用域保留。';
  request.body.raw = JSON.stringify({scopeType: 'TENANT', scopeId: variable('targetTenantId'), ...credentials}, null, 2);
  add('test', ["pm.test('确认会话切换到请求的作用域', () => { pm.response.to.have.status(200); const input = JSON.parse(pm.variables.replaceIn(pm.request.body.raw)); const body = pm.response.json(); pm.expect(body.success).to.eql(true); pm.expect(body.activeScopeType).to.eql(input.scopeType); pm.expect(body.activeScopeId).to.eql(input.scopeId); pm.expect(body.bearerAuthorizationRequired).to.eql(false); });"]);
  for (const [name, code, status, body] of [
    ['租户切换成功', 200, 'OK', {success:true, activeScopeType:'TENANT', newActiveScopeType:'TENANT', activeScopeId:'3', newActiveScopeId:'3', activeTenantId:'3', bearerAuthorizationRequired:false}],
    ['目标作用域不可用', 403, 'Forbidden', {code:'TARGET_SCOPE_UNAVAILABLE'}],
    reauthenticate ? ['目标密码验证失败',403,'Forbidden',{code:'TARGET_VERIFICATION_FAILED'}]
      : ['目标需要重新验证凭据', 409, 'Conflict', {code:'TARGET_REAUTHENTICATION_REQUIRED', scopeType:'TENANT', scopeId:'3'}],
  ]) {
    saveExample(route, item, name, code, status, body, {scopeType:'TENANT', scopeId:'3', ...credentials});
  }
}


function platformUserContract(route, item, add) {
  const key = route.method + ' ' + route.path.slice('/platform/users'.length);
  if (!/^\/platform\/users(?:\/|$)/.test(route.path)) return;
  const account = {userId:'42',username:'example-user',nickname:'演示',displayName:'演示账号',userEnabled:true,builtin:false,
    platformStatus:'ACTIVE',hasPlatformRoleAssignment:false,updatedAt:'2026-12-02T12:00:00'};
  const revision = 'example-revision';
  const choices = {
    'GET ': ['Query：page 为从 0 开始的页码，size 默认 10。前端将 current 减一后传 page。keyword、enabled（布尔值）、status（ACTIVE、DISABLED 或 REMOVED）可省略。响应 content 的 userId 用于详情和角色请求，revision 用于批量移除。', {content:[{...account,revision}],totalElements:'1',totalPages:1,pageNumber:0,pageSize:10}, 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'],
    'GET /reference-options': ['Query：keyword 必填，去掉首尾空白后为 1–128 字符。返回最多 20 条可读的账号引用。userId 为字符串，用于审批表单的目标账号。', [{userId:'42',username:account.username,displayName:account.displayName}], 'pm.expect(body).to.be.an("array");'],
    'GET /{id}': ['Path：id 必填，取平台用户列表的 content[].userId。无查询参数或请求体。找不到该账号时返回 404。', {...account,accountNonExpired:true,accountNonLocked:true,credentialsNonExpired:true}, 'pm.expect(body).to.have.property("userId"); pm.expect(body.platformStatus).to.be.a("string");'],
    'GET /{id}/roles': ['Path：id 必填，取平台用户列表的 content[].userId。响应为平台角色数组，roleId 可用于角色差量请求。', [{roleId:'7',code:'example-role',name:'演示角色',enabled:true,builtin:false}], 'pm.expect(body).to.be.an("array");'],
    'POST ': ['Body：userId 为正整数，取要授予平台资格的既有统一账号 ID。displayName、status 为可选字符串。成功返回 204。', undefined, '', {userId:42,displayName:account.displayName,status:'ACTIVE'}],
    'PATCH /{id}/status': ['Path：id 取平台用户列表。Body：status 必填，前端启用或停用时分别提交 ACTIVE 或 DISABLED。成功后重新读取平台用户列表。', undefined, '', {status:'DISABLED'}],
    'POST /{id}/roles/precheck': ['Path：id 取平台用户列表。Body：addRoleIds 和 removeRoleIds 为平台角色 ID 数组，空差量一侧传空数组。角色 ID 来自角色选择项或当前角色列表。预检通过返回 204。', undefined, '', {addRoleIds:[7],removeRoleIds:[]}],
    'PATCH /{id}/roles': ['Path：id 取平台用户列表。Body：提交与预检一致的 addRoleIds、removeRoleIds。activationReviewDigest 为适用的激活审查摘要，有审查要求时使用前端取得的值。成功后重新查询角色。', undefined, '', {addRoleIds:[7],removeRoleIds:[]}],
    'POST /batch-delete': ['Body：commandId 是本次操作的 UUID。targets 为待移除列表，每项的 userId 和 expectedRevision 来自同一批列表记录的 userId 和 revision。仅移除平台资格，保留统一账号和租户成员关系。', undefined, '', {commandId:'00000000-0000-4000-8000-000000000051',targets:[{userId:42,expectedRevision:revision}]}],
  };
  const contract = choices[key];
  if (!contract) return;
  const [notes, response, check, input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用获准的平台活动作用域。写请求需要同一会话的 CSRF。示例中的账号、角色及修订号为虚构值。';
  if (key === 'GET /reference-options') {
    const keyword = request.url.query.find(q => q.key === 'keyword');
    keyword.value = 'example';
    request.url.raw = request.url.raw.split('?')[0] + '?keyword=example';
  }
  if (input) {
    const actual = structuredClone(input);
    if (key === 'POST ') actual.userId = variable('platformTargetUserId');
    if (key.endsWith('/roles') || key.endsWith('/roles/precheck')) actual.addRoleIds = [variable('platformRoleId')];
    if (key === 'POST /batch-delete') {
      actual.commandId = '{{$guid}}';
      actual.targets = [{userId:variable('platformUserId'),expectedRevision:variable('platformUserRevision')}];
    }
    request.body.raw = JSON.stringify(actual,null,2)
      .replace(/"(\{\{platform(?:TargetUserId|RoleId|UserId)\}\})"/g, '$1');
  }
  const code = response === undefined ? 204 : 200;
  saveExample(route,item,'平台用户契约成功（虚构示例）',code,code === 200 ? 'OK' : 'No Content',response,input);
  for (const path of item.response.at(-1).originalRequest.url.variable) path.value = '42';
  const assertion = code === 204 ? 'pm.expect(pm.response.text()).to.eql("");' : 'const body = pm.response.json(); ' + check;
  add('test',['pm.test("平台用户响应符合契约", () => { pm.response.to.have.status(' + code + '); ' + assertion + ' });']);
}

function membershipContract(route, item, add) {
  const platform = route.path.startsWith('/platform/tenants/{tenantId}/');
  const local = '/sys/tenant-memberships';
  if (!platform && !(route.path === local || route.path.startsWith(local + '/'))) return;
  const suffix = route.path.slice(platform ? '/platform/tenants/{tenantId}'.length : local.length);
  const platformLookup = platform && route.method === 'GET' && ['/users', '/users/{userId}'].includes(suffix);
  if (platform && !platformLookup && !['/memberships/join','/memberships/{membershipId}/remove'].includes(suffix)) return;
  const ids = {tenantId:'3',userId:'42',id:'71',membershipId:'71'};
  const membership = {membershipId:ids.membershipId, userId:ids.userId, tenantId:ids.tenantId, status:'ACTIVE', revision:'4'};
  const summary = {id:ids.userId,userCode:'EXAMPLE',username:'example-user',displayName:'演示成员',
    membershipId:ids.membershipId,membershipStatus:'ACTIVE',effectiveActive:true,membershipRevision:membership.revision};
  const request = item.request;
  let notes, output, input, template, error;
  let status = 200;
  if (platformLookup && suffix === '/users') {
    const query = request.url.query;
    for (const [key, value, description] of [
      ['username','example','可选，账号名，最多 50 字符'],
      ['displayName','演示','可选，显示名，最多 100 字符'],
      ['sort','id,desc','可选，前端字段为 id、username、userCode、displayName，方向为 asc 或 desc'],
    ]) if (!query.some(q => q.key === key)) query.push({...pair(key,value),description,disabled:true});
    notes = 'Path tenantId 从平台租户列表取得。Query page 从 0 开始，size 默认 10、范围 1–100，page × size 不超过 10000。前端把当前页减一作为 page，可发送 username、displayName 或 sort。';
    output = {content:[summary],totalElements:'1',totalPages:1,pageNumber:0,pageSize:10};
  } else if (platformLookup) {
    notes = 'Path tenantId 取目标租户 ID，userId 取该租户成员列表 content[].id。成员不存在或不可读取时返回 404。';
    output = summary;
  } else if (route.method === 'GET' && suffix === '') {
    notes = 'Query page 默认 0，size 默认 20、范围 1–100，page × size 不超过 10000。响应 items[] 的 membershipId 和 revision 用于后续单笔或批量操作。';
    output = {items:[membership],total:'1'};
    error = 'invalid_membership_page';
  } else if (route.method === 'GET' && suffix === '/{id}') {
    notes = 'Path id 是成员关系 ID，来自列表 items[].membershipId。响应 revision 用于后续变更。';
    output = membership;
  } else if (suffix === '/join' || suffix === '/memberships/join') {
    notes = 'Body 只提交 userId，必填，使用目标统一账号标识的正十进制字符串，范围不超过有符号 64 位整数。返回新成员关系和 revision。';
    input = {userId:ids.userId};
    template = {userId:variable('userId')};
    output = {...membership,revision:'0'};
    status = 201;
    error = platform ? 'invalid_platform_membership_command' : 'invalid_membership_join';
  } else if (suffix === '/invitations' || suffix === '/invitations/accept') {
    const create = suffix === '/invitations';
    const invitationId = '00000000-0000-4000-8000-000000000071';
    const expiresAt = '2026-12-03T08:00:00Z';
    notes = create ? 'Body 只传 userId 和 expiresAt。userId 是正十进制字符串，expiresAt 使用未来的 ISO-8601 Instant。返回 invitationId 供受邀账号使用。'
      : 'Body 只传发起邀请响应中的 invitationId，必填，小写 UUID。由受邀账号接受。';
    input = create ? {userId:ids.userId,expiresAt} : {invitationId};
    template = create ? {userId:variable('userId'),expiresAt:variable('membershipInvitationExpiresAt')} : {invitationId:variable('membershipInvitationId')};
    output = create ? {invitationId,tenantId:ids.tenantId,userId:ids.userId,expiresAt} : {...membership,revision:'0'};
    status = 201;
    error = 'invalid_membership_invitation';
  } else {
    const operation = suffix.split('/').at(-1);
    if (!['suspend','resume','remove'].includes(operation)) return;
    const batch = suffix.startsWith('/batch/');
    const changed = {...membership,status:{suspend:'SUSPENDED',resume:'ACTIVE',remove:'LEFT'}[operation],revision:'5'};
    input = batch ? {members:[{membershipId:ids.membershipId,expectedRevision:membership.revision}]} : {expectedRevision:membership.revision};
    template = batch ? {members:[{membershipId:variable('membershipId'),expectedRevision:variable('membershipRevision')}]} : {expectedRevision:variable('membershipRevision')};
    notes = (batch ? 'Body members 包含 1–50 个不同成员，每项只传 membershipId 和 expectedRevision。'
      : 'Path 使用成员关系 ID。Body 只传 expectedRevision。')
      + ' 成员 ID 和修订号取同一条最新记录。expectedRevision 为非负十进制字符串，最大为有符号 64 位整数。变更后刷新列表并使用新 revision。';
    output = batch ? [changed] : changed;
    error = platform ? 'invalid_platform_membership_command' : 'invalid_membership_revision';
  }
  if (platform && !platformLookup) notes = 'Path tenantId 取目标平台租户。移除时 membershipId 和 expectedRevision 分别对应成员列表的 membershipId 和 membershipRevision。' + notes;
  request.description += '\n\n前端调用契约：' + notes
    + '\n\n使用获准的同源 Session。' + (route.method === 'POST' ? '提交使用该会话的 CSRF。' : '')
    + '保存示例中的 ID、修订号和邀请截止时间为虚构值。';
  if (template) request.body.raw = JSON.stringify(template,null,2);
  saveExample(route,item,'成功（虚构示例）',status,status === 201 ? 'Created' : 'OK',output,input);
  if (error) {
    if (template) saveExample(route,item,'字段校验失败',400,'Bad Request',{error},{});
    else {
      saveExample(route,item,'分页超出限制',400,'Bad Request',{error});
      const url = item.response.at(-1).originalRequest.url;
      url.query.find(q => q.key === 'size').value = '101';
      url.raw = url.raw.split('?')[0] + '?page=0&size=101';
    }
  }
  for (const example of item.response) for (const path of example.originalRequest.url.variable) if (ids[path.key]) path.value = ids[path.key];
  const check = Array.isArray(output) ? 'pm.expect(body).to.be.an("array");'
    : Array.isArray(output.content) ? 'pm.expect(body.content).to.be.an("array");'
    : Array.isArray(output.items) ? 'pm.expect(body.items).to.be.an("array");'
    : 'pm.expect(body[' + JSON.stringify(Object.keys(output)[0]) + ']).to.be.a("string").and.not.empty;';
  add('test',['pm.test("成员管理响应符合契约", () => { pm.response.to.have.status(' + status + '); const body = pm.response.json(); ' + check + ' });']);
}

function tenantUserContract(route, item, add) {
  const token = route.method + ' ' + route.path;
  const user = {id:'42',userCode:'EXAMPLE',username:'example-user',displayName:'演示成员',
    membershipId:'71',membershipStatus:'ACTIVE',effectiveActive:true};
  const assignment = {assignmentId:'81',roleId:'7',roleName:'演示角色',status:'ACTIVE',startsAt:null,endsAt:null};
  const contracts = {
    'GET /sys/users': ['Query：page 从 0 开始，size 默认 10，范围 1–100，page × size 不超过 10000。username 和 displayName 可选，最多分别 50 和 100 字符。sort 形如 id,desc，前端支持 id、username、userCode、displayName。响应只包含当前租户可读成员。',
      {content:[user],totalElements:'1',totalPages:1,pageNumber:0,pageSize:10}, 'pm.expect(body.content).to.be.an("array");'],
    'GET /sys/users/{id}': ['Path：id 取用户列表的 content[].id。查不到可读成员时返回 404。无查询参数或请求体。',
      user, 'pm.expect(body.id).to.be.a("string"); pm.expect(body.membershipId).to.be.a("string");'],
    'GET /sys/users/{id}/role-assignments': ['Path：id 取用户列表的 content[].id。无查询参数。响应中的 assignmentId 是分配关系 ID，用于移除。roleId 用于展示和关联角色。',
      [assignment], 'pm.expect(body).to.be.an("array");'],
    'GET /sys/users/{id}/role-candidates': ['Path：id 取用户列表的 content[].id。Query：roleCode 可省略，limit 默认 100，范围 1–100。响应 roleId 用于添加角色。',
      [{roleId:'9',roleName:'候选角色'}], 'pm.expect(body).to.be.an("array");'],
    'PATCH /sys/users/{id}/role-assignments': ['Path：id 取用户列表的 content[].id。Body：addRoleIds 与 removeAssignmentIds 均必填，每个数组最多 100 项，未变更的一侧传空数组。添加取候选角色的 roleId，移除取现有关系的 assignmentId。前端把这些 ID 转成正的安全 JSON 整数。需要激活审查时传 activationReviewDigest。成功返回 204。',
      undefined, 'pm.expect(pm.response.text()).to.eql("");', {addRoleIds:[9],removeAssignmentIds:[81]}],
  };
  const contract = contracts[token];
  if (!contract) return;
  const [notes, response, check, input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用获准的租户活动作用域，示例标识为虚构值。';
  if (token === 'GET /sys/users') {
    for (const [key,value,description] of [
      ['username','example','可选，最多 50 字符'],['displayName','演示','可选，最多 100 字符'],
      ['sort','id,desc','可选，排序字段和方向'],
    ]) if (!request.url.query.some(q => q.key === key)) request.url.query.push({...pair(key,value),description,disabled:true});
  }
  if (input) request.body.raw = '{\n  "addRoleIds": [{{tenantCandidateRoleId}}],\n  "removeAssignmentIds": [{{tenantRoleAssignmentId}}]\n}';
  const code = input ? 204 : 200;
  saveExample(route,item,'租户用户操作成功（虚构示例）',code,input ? 'No Content' : 'OK',response,input);
  for (const parameter of item.response.at(-1).originalRequest.url.variable) parameter.value = user.id;
  const parse = input ? '' : 'const body = pm.response.json(); ';
  add('test',['pm.test("租户用户响应符合契约", () => { pm.response.to.have.status(' + code + '); ' + parse + check + ' });']);
}

function platformRoleApprovalContract(route, item, add) {
  const base = '/platform/role-assignment-requests';
  if (route.path !== base && !route.path.startsWith(base + '/')) return;
  const key = route.method + ' ' + route.path.slice(base.length);
  const id = '51';
  const reason = '演示授权申请';
  const comment = '演示审批意见';
  const grant = {targetUserId:42,roleIds:[7],actionType:'GRANT',reason};
  const revoke = {targetUserId:42,roleIds:[7],actionType:'REVOKE',reason:'演示撤销申请',
    assignmentTargets:[{roleId:7,assignmentId:'81',expectedRevision:'4'}]};
  const row = {id,targetUserId:'42',targetUsername:'example-user',targetDisplayName:'演示账号',roleId:'7',
    roleCode:'example-role',roleName:'演示角色',actionType:'GRANT',status:'PENDING',requestedBy:'43',
    requestedAt:'2026-12-02T11:00:00',requestedEndTime:null,reason,allowedActions:['cancel']};
  const reviewed = status => ({...row,status,reviewedBy:'44',reviewedAt:'2026-12-02T11:10:00',
    reviewComment:comment,allowedActions:[],...(status === 'APPLIED' ? {appliedAt:'2026-12-02T11:10:00'} : {})});
  const submitNotes = 'Body：targetUserId 从账号搜索结果取得，roleIds 取选中的角色 ID，actionType 为 GRANT 或 REVOKE。reason 可用于说明申请。仅用于流程候选的角色会在预校验的 workflowCandidates 中显示流程用途；核对后按返回摘要确认。'
    + ' GRANT 可传 requestedEndTime，使用带 Z 或偏移、秒精度的绝对时间。REVOKE 须对每个 roleId 提供 assignmentTargets 中的一条确切关系，assignmentId 和 expectedRevision 均为字符串。需要激活审查时传 activationReviewDigest。';
  const contract = {
    'GET ': ['Query：page 从 0 开始，size 默认 20，targetUserId 和 status 可省略。返回分页 content。记录 id 用于详情和后续决定操作。', {content:[row],totalElements:'1',totalPages:1,pageNumber:0,pageSize:20}],
    'GET /{id}': ['Path：id 取列表或提交响应中的申请 ID。allowedActions 用于按钮展示，实际提交仍由后端授权。', row],
    'POST /precheck': [submitNotes + ' 预检通过返回 204，正式提交时仍会重新检查。', undefined, grant],
    'POST ': [submitNotes + ' 返回申请数组。正式提交使用与预检一致的申请内容。', [row], grant],
    'POST /{id}/approve': ['Path：id 取申请记录。Body：comment 可为 null，需要激活审查时另传 activationReviewDigest。返回审批后的申请。', reviewed('APPLIED'), {comment}],
    'POST /{id}/reject': ['Path：id 取申请记录。Body：只需 comment，可为 null。返回拒绝后的申请。', reviewed('REJECTED'), {comment}],
    'POST /{id}/cancel': ['Path：id 取待处理申请记录。无请求体，成功返回 204，再刷新列表。', undefined],
  }[key];
  if (!contract) return;
  const [notes, response, input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用获准的平台活动作用域。POST 需要同一会话的 CSRF。示例 ID、审查意见和修订号为虚构值。';
  if (input === grant) request.body.raw = '{\n  "targetUserId": {{approvalTargetUserId}},\n  "roleIds": [{{approvalRoleId}}],\n  "actionType": "GRANT",\n  "reason": "请填写申请原因"\n}';
  else if (input) request.body.raw = JSON.stringify({comment:null},null,2);
  const code = response === undefined ? 204 : 200;
  const label = code === 204 ? 'No Content' : 'OK';
  saveExample(route,item,'成功（虚构示例）',code,label,response,input);
  if (input === grant) {
    const revocation = {...row,actionType:'REVOKE',reason:revoke.reason,targetAssignmentId:'81',targetAssignmentRevision:'4'};
    saveExample(route,item,'撤销申请（虚构示例）',code,label,code === 204 ? undefined : [revocation],revoke);
  }
  for (const example of item.response) for (const param of example.originalRequest.url.variable) param.value = id;
  const check = response === undefined ? 'pm.expect(pm.response.text()).to.eql("");'
    : 'const body = pm.response.json(); ' + (Array.isArray(response) ? 'pm.expect(body).to.be.an("array");'
      : response.content ? 'pm.expect(body.content).to.be.an("array");'
      : 'pm.expect(body.id).to.be.a("string").and.not.empty; pm.expect(body.allowedActions).to.be.an("array");');
  add('test',['pm.test("角色审批响应符合契约", () => { pm.response.to.have.status(' + code + '); ' + check + ' });']);
}

function roleCatalogContract(route, item, add) {
  const request = item.request;
  const tenant = route.path.startsWith('/sys/role-constraints/');
  const base = tenant ? '/sys/role-constraints/' : '/platform/role-constraints/';
  const scope = tenant ? 'TENANT' : 'PLATFORM';
  let body, input, notes, check;
  const code = route.method === 'DELETE' ? 204 : 200;
  if (route.method === 'GET' && route.path === '/platform/roles/options') {
    const role = {roleId:'7',code:'example-role',name:'演示角色',enabled:true,builtin:false,approvalMode:'NONE'};
    notes = 'Query：keyword 可省略，limit 默认 200。通用选择只传 keyword、limit。审批候选查询同时发送 targetUserId 和 actionType（GRANT 或 REVOKE），此时 limit 为 1–500。撤销候选的 assignmentId 和 assignmentRevision 为字符串，提交时保留原值。';
    saveExample(route,item,'可见角色选项（虚构示例）',code,'OK',[role]);
    saveExample(route,item,'撤销候选（虚构示例）',code,'OK',[{...role,assignmentId:'81',assignmentRevision:'4',assignmentStatus:'ACTIVE'}]);
    const url = item.response.at(-1).originalRequest.url;
    for (const [key,value] of [['targetUserId','42'],['actionType','REVOKE']]) {
      Object.assign(url.query.find(q => q.key === key),{value,disabled:false});
    }
    url.raw += (url.raw.includes('?') ? '&' : '?') + 'targetUserId=42&actionType=REVOKE';
    check = 'pm.expect(pm.response.json()).to.be.an("array");';
  } else if (route.path.startsWith(base)) {
    const kind = route.path.slice(base.length);
    const rule = {
      hierarchy: [{childRoleId:7,parentRoleId:8},{childRoleId:'7',parentRoleId:'8'}],
      mutex: [{roleIdA:7,roleIdB:8},{leftRoleId:'7',rightRoleId:'8'}],
      prerequisite: [{roleId:7,requiredRoleId:8},{roleId:'7',requiredRoleId:'8'}],
      cardinality: [{roleId:7,scopeType:scope,maxAssignments:5},{roleId:'7',scopeType:scope,maxAssignments:5}],
    }[kind];
    if (!rule && kind !== 'violations') return;
    if (kind === 'violations') {
      notes = 'Query：前端发送 page（从 0 开始）与 size（后端上限 200）。可选过滤项与类型见 Query 表。createdAtFrom、createdAtTo 使用 ISO 本地日期时间。响应返回 content 和分页字段。';
      body = {content:[],totalElements:'0',totalPages:0,pageNumber:0,pageSize:10};
      check = 'pm.expect(pm.response.json().content).to.be.an("array");';
    } else {
      const [command,view] = rule;
      if (route.method === 'GET') {
        notes = '无查询参数或请求体。返回规则数组，角色 ID 为字符串。';
        body = [view];
        check = 'pm.expect(pm.response.json()).to.be.an("array");';
      } else {
        const keys = Object.keys(command).filter(key => route.method !== 'DELETE' || key !== 'maxAssignments');
        notes = (route.method === 'POST' ? 'Body' : 'Query') + ' 必填字段：' + keys.join('、') + '。角色 ID 取选项或现有规则。';
        if (kind === 'mutex') notes += ' 列表中的 leftRoleId 和 rightRoleId 在提交时分别对应 roleIdA 和 roleIdB。';
        if (kind === 'cardinality') notes += ' scopeType 使用规则作用域类型，前端默认 ' + scope + '，创建时 maxAssignments 为数量上限。';
        notes += ' 使用同源 Session、CSRF 和前端的 X-Idempotency-Key。相同提交重试沿用同一幂等键。';
        request.header.push({...pair('X-Idempotency-Key',variable('roleConstraintCommandKey')),description:'为一次独立提交填写幂等键，重试时复用'});
        if (route.method === 'POST') {
          input = command;
          const template = Object.fromEntries(keys.map(key => [key,key.endsWith('Id') ? variable(key) : command[key]]));
          request.body.raw = JSON.stringify(template,null,2).replace(/"(\{\{\w+Id\}\})"/g,'$1');
        }
        check = 'pm.expect(pm.response.text()).to.eql("");';
      }
    }
    saveExample(route,item,'规则操作成功（虚构示例）',code,code === 204 ? 'No Content' : 'OK',body,input);
    if (route.method === 'DELETE') {
      const url = item.response.at(-1).originalRequest.url;
      for (const q of url.query) {
        if (Object.hasOwn(rule[0],q.key)) q.value = String(rule[0][q.key]);
      }
      url.raw = url.raw.split('?')[0] + '?' + url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value).join('&');
    }
  } else return;
  const access = tenant ? '使用当前租户活动作用域，会话确定租户。' : '使用获准的平台活动作用域。';
  request.description += '\n\n前端调用契约：' + access + notes + '\n\n示例标识为虚构值。';
  add('test',['pm.test("角色规则或选项响应符合契约", () => { pm.response.to.have.status(' + code + '); ' + check + ' });']);
}

function tenantRoleContract(route, item, add) {
  const key = route.method + ' ' + route.path;
  const id = '7';
  const definition = {code:'example_role',name:'演示角色',description:'Postman 示例',enabled:true,builtin:false,riskLevel:'NORMAL',approvalMode:'NONE'};
  const role = {id,recordTenantId:'3',...definition};
  const fields = 'Body：code 和 name 为角色编码及名称，description 为说明，enabled、builtin 为布尔值。riskLevel 可选 LOW、NORMAL、HIGH、CRITICAL，approvalMode 可选 NONE、ONE_STEP。前端仅提交角色定义字段，角色成员及权限有独立接口。';
  const contracts = {
    'GET /sys/roles': [200,'Query：page 从 0 开始，size 为页大小。name、code 可选，来自页面筛选框。响应 content[].id 用于详情及后续操作。',
      {content:[role],totalElements:'1',totalPages:1,pageNumber:0,pageSize:10}],
    'GET /sys/roles/all': [200,'无查询参数，返回供选择的角色数组。', [role]],
    'GET /sys/roles/{id}': [200,'Path id 取列表的 content[].id。查不到可读角色时返回 404。',role],
    'GET /sys/roles/{id}/edit': [200,'Path id 取所编辑角色。使用此响应填充编辑表单。',definition],
    'POST /sys/roles': [201,fields + ' 响应 id 用于读取新角色。',{id},definition],
    'PUT /sys/roles/{id}': [204,'Path id 取所编辑角色。' + fields,undefined,definition],
    'DELETE /sys/roles/{id}': [204,'Path id 取所选角色。无请求体，删除后刷新列表。'],
    'GET /sys/roles/{id}/members': [200,'Path id 为角色 ID。无查询参数，返回当前可见直接成员。assignmentId 用于移除成员。', [{assignmentId:'81',userId:'42',username:'example-user',status:'ACTIVE',startsAt:null,endsAt:null}]],
    'GET /sys/roles/{id}/member-candidates': [200,'Path id 为角色 ID。Query username 可选，前端发送 limit=100。使用候选的 userId 添加成员。',[{userId:'43',username:'example-candidate'}]],
    'PATCH /sys/roles/{id}/members': [204,'Path id 为角色 ID。Body addUserIds 和 removeAssignmentIds 均必填，每侧最多 100 个整数，未变更的一侧传空数组。分别取候选的 userId 和现有成员的 assignmentId。需要激活审查时传 activationReviewDigest。',undefined,{addUserIds:[43],removeAssignmentIds:[81]}],
    'GET /sys/roles/{id}/permissions': [200,'Path id 为角色 ID。响应是当前权限 ID 数组，前端读取后转换为安全整数。',['19']],
    'PATCH /sys/roles/{id}/permissions': [204,'Path id 为角色 ID。Body addPermissionIds 和 removePermissionIds 均必填，每侧最多 100 个权限整数 ID，未变更的一侧传空数组。添加取权限选项，移除取当前权限数组。',undefined,{addPermissionIds:[20],removePermissionIds:[19]}],
  };
  const contract = contracts[key];
  if (!contract) return;
  const [code, notes, output, input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用获准的租户活动作用域。示例角色、成员和权限为虚构值。';
  if (key === 'GET /sys/roles') {
    for (const [name,value] of [['name','演示'],['code','example_role']]) {
      if (!request.url.query.some(q => q.key === name)) request.url.query.push({...pair(name,value),disabled:true,description:'可选，角色筛选条件'});
    }
  }
  if (input) {
    const placeholders = {addUserIds:'memberUserId',removeAssignmentIds:'memberAssignmentId',addPermissionIds:'grantPermissionId',removePermissionIds:'revokePermissionId'};
    const template = Object.fromEntries(Object.entries(input).map(([field,value]) =>
      [field,placeholders[field] ? [variable(placeholders[field])] : field === 'code' || field === 'name' ? variable('role' + field[0].toUpperCase() + field.slice(1)) : value]));
    request.body.raw = JSON.stringify(template,null,2).replace(/"(\{\{\w+Id\}\})"/g,'$1');
  }
  saveExample(route,item,'角色操作成功（虚构示例）',code,{200:'OK',201:'Created',204:'No Content'}[code],output,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const check = code === 204 ? 'pm.expect(pm.response.text()).to.eql("");' :
    Array.isArray(output) ? 'pm.expect(pm.response.json()).to.be.an("array");' :
    output.content ? 'pm.expect(pm.response.json().content).to.be.an("array");' :
    code === 201 ? 'pm.expect(pm.response.json().id).to.be.a("string");' : 'pm.expect(pm.response.json().name).to.be.a("string");';
  add('test',['pm.test("租户角色响应符合契约", () => { pm.response.to.have.status(' + code + '); ' + check + ' });']);
}

function roleGrantEditorContract(route, item, add) {
  const navigation = route.path === '/sys/roles/{id}/navigation-grants';
  const batch = route.path === '/sys/roles/{roleId}/permission-grants';
  const single = route.path === '/sys/roles/{roleId}/permission-grants/{permissionId}';
  if (!navigation && !batch && !single) return;
  const write = route.method === 'PUT';
  const commandId = '00000000-0000-4000-8000-000000000081';
  const condition = '{"kind":"constant","value":false}';
  const hash = 'a'.repeat(64);
  const view = {roleId:'7',permissionId:'19',revision:'4',conditionDocument:condition,attributes:[],
    grantLimitsDocument:null,resourceType:null,fieldRulesDocument:null,readableFields:[],writableFields:[],fieldLabels:{},grantLimitsRequired:false};
  const snapshot = {revision:'4',catalogRevision:hash,nodes:[],selectedKeys:[],businessPermissionIds:['19'],
    businessRevision:'b'.repeat(64),standalonePermissionIds:['19']};
  const request = item.request;
  let body, input, template, notes, check;
  if (navigation) {
    body = write ? {...snapshot,revision:'5'} : snapshot;
    notes = 'Path id 为角色 ID。响应 revision 对应 expectedRevision，catalogRevision 对应同名字段，businessRevision 用于含业务权限修改时的 expectedBusinessRevision。nodes 和 selectedKeys 用于编辑界面。';
    check = 'pm.expect(body.revision).to.be.a("string"); pm.expect(body.catalogRevision).to.match(/^[0-9a-f]{64}$/); pm.expect(body.nodes).to.be.an("array");';
    if (write) {
      input = {commandId,expectedRevision:'3',catalogRevision:hash,addKeys:[],removeKeys:[],
        expectedBusinessRevision:'b'.repeat(64),businessConditions:[{permissionId:'19',expectedRevision:'3',conditionDocument:condition}]};
      template = {commandId:variable('roleGrantCommandId'),expectedRevision:variable('navigationRevision'),
        catalogRevision:variable('navigationCatalogRevision'),addKeys:[],removeKeys:[],
        expectedBusinessRevision:variable('roleBusinessRevision'),businessConditions:[{permissionId:variable('permissionId'),expectedRevision:variable('permissionGrantRevision'),conditionDocument:condition}]};
      notes += ' Body 必填 commandId、expectedRevision、catalogRevision、addKeys、removeKeys，增删键须互斥，节点 key 取同次读取。修改业务权限时按需传 businessConditions、removeBusinessPermissionIds 和 expectedBusinessRevision。explicitBusinessPermissionIds 用于明确业务选项，sharedScopes 仅在编辑器显式配置共享范围时携带。';
    }
  } else {
    body = batch ? {grants:[view],removedPermissionIds:[]} : view;
    notes = 'Path roleId 为角色 ID。单条路径的 permissionId 取权限目录。读取响应 revision 用于下一次提交，ABSENT 表示尚无授权记录。attributes 和读写字段信息用于构建编辑器。';
    check = batch ? 'pm.expect(body.grants).to.be.an("array"); pm.expect(body.removedPermissionIds).to.be.an("array");'
      : 'pm.expect(body.revision).to.be.a("string"); pm.expect(body.permissionId).to.be.a("string");';
    if (write) {
      const change = {expectedRevision:'3',conditionDocument:condition};
      const liveChange = {...change,expectedRevision:variable('permissionGrantRevision')};
      input = batch ? {commandId,additions:[{permissionId:'19',...change}],removePermissionIds:[]} : {commandId,...change};
      template = batch ? {commandId:variable('roleGrantCommandId'),additions:[{permissionId:variable('permissionId'),...liveChange}],removePermissionIds:[]}
        : {commandId:variable('roleGrantCommandId'),...liveChange};
      notes += batch ? ' Body 只传 commandId、additions、removePermissionIds。添加和移除 ID 必须为十进制字符串，增删合计 1–100 项，互斥且不得重复。每条添加包含 permissionId、expectedRevision、conditionDocument。'
        : ' Body 必填 commandId、expectedRevision、conditionDocument。';
      notes += ' conditionDocument 是 JSON 文档字符串。需要配置授予上限或字段规则时，分别传 grantLimitsDocument、fieldRulesDocument，均为 JSON 文档字符串。';
    }
  }
  if (template) request.body.raw = JSON.stringify(template,null,2);
  request.description += '\n\n前端调用契约：' + notes
    + (write ? ' 使用本次编辑的 UUID 作为 commandId，同一意图重试时复用，重新编辑时换新。提交需要当前会话的 CSRF。' : '')
    + '\n\n示例值为虚构数据，实际请求使用同一角色的最新读取结果。';
  saveExample(route,item,'授权编辑成功（虚构示例）',200,'OK',body,input);
  if (write && navigation) {
    saveExample(route,item,'快照修订冲突',409,'Conflict',{status:409,code:'ROLE_AUTHORIZATION_VERSION_CONFLICT'},{...input,expectedRevision:'0'});
  } else if (write) {
    saveExample(route,item,'授权字段校验失败',400,'Bad Request',{status:400,code:'INVALID_GRANT_CONFIGURATION'},{});
  }
  for (const example of item.response) for (const param of example.originalRequest.url.variable) {
    param.value = param.key === 'permissionId' ? '19' : '7';
  }
  add('test',['pm.test("角色授权响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function permissionDirectoryContract(route, item, add) {
  const key = route.method + ' ' + route.path;
  const option = {id:'19',permissionCode:'example:record:read',permissionName:'读取演示记录'};
  const entry = {...option,moduleCode:'example',enabled:true,updatedAt:'2026-12-02T12:00:00'};
  const contract = {
    'GET /sys/permissions': [200,'Query：keyword、moduleCode、enabled 均可省略。enabled 是布尔筛选值。响应为权限目录数组，前端使用 id 关联权限，并展示 permissionCode、permissionName、moduleCode 与 enabled。',[entry]],
    'GET /sys/permissions/options': [200,'Query：keyword 可省略，limit 默认 50。响应为权限选项数组，只包含 id、permissionCode、permissionName。选项 id 供角色或导航授权界面使用。',[option]],
    'GET /sys/permissions/{id}': [200,'Path：id 取目录或选项的 id。无查询参数或请求体。找不到可读权限时返回 404。',entry],
    'GET /sys/permissions/{id}/roles': [200,'Path：id 取目录的 id。无查询参数或请求体。响应列出该权限在当前访问范围内可读的角色关联。',[{roleId:'7',roleCode:'example_role',roleName:'演示角色'}]],
    'PATCH /sys/permissions/{id}/enabled': [204,'Path：id 取权限目录的 id。Body 只传 enabled，必填布尔值。使用当前会话 CSRF。成功返回 204，随后刷新权限目录。',undefined,{enabled:false}],
  }[key];
  if (!contract) return;
  const [status, notes, body, input] = contract;
  const request = item.request;
  request.description += '\n\n调用契约：' + notes + '\n\n示例 ID 和编码为虚构值。';
  if (input) request.body.raw = JSON.stringify(input,null,2);
  saveExample(route,item,'权限目录操作成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  if (key === 'GET /sys/permissions/{id}') {
    saveExample(route,item,'找不到可读权限',404,'Not Found');
  }
  for (const example of item.response) for (const param of example.originalRequest.url.variable) param.value = option.id;
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : Array.isArray(body) ? 'pm.expect(pm.response.json()).to.be.an("array");'
    : 'const body = pm.response.json(); pm.expect(body.id).to.be.a("string"); pm.expect(body.enabled).to.be.a("boolean");';
  add('test',['pm.test("权限目录响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function navigationReadContract(route, item, add) {
  if (route.method !== 'GET') return;
  const request = item.request;
  const page = '/system/user';
  const menu = {id:'31',tenantId:'3',resourceLevel:'TENANT',name:'exampleUsers',title:'演示用户管理',
    url:page,type:1,parentId:null,enabled:true,leaf:true,children:[],projectionKind:'MENU',presentation:'PAGE'};
  const runtime = {id:menu.id,name:menu.name,title:menu.title,url:page,type:1,children:[]};
  const contracts = {
    '/sys/navigation/ui-actions': ['Query：pagePath 必填，传当前页面路由路径，例如 /system/user。以 / 开头，最多 200 字符，不含查询串、片段或百分号。响应 items 是当前会话的按钮展示投影，执行接口时仍由后端授权。',
      {actorId:'42',tenantId:'3',policyEpoch:'7',validUntil:'2026-12-02T13:00:00Z',items:[]}],
    '/sys/menus': ['Query：前端可传 name、title、parentId、enabled，未选择父菜单时省略 parentId。后端另支持 url、limit（1–200）、offset（0–10000）。返回菜单数组。',[menu]],
    '/sys/menus/tree': ['前端加载当前会话可见的导航树，无查询参数。可传上次读到的 If-None-Match。未变化时返回 304 和空响应体，前端复用同一会话及作用域下的缓存。',[runtime]],
    '/sys/menus/tree/all': ['管理页读取完整可见树，无查询参数。children 包含下级菜单，id 用于详情与编辑。',[menu]],
    '/sys/menus/{id}': ['Path id 取菜单列表的 id。无查询参数或请求体。',menu],
    '/sys/menus/{id}/edit': ['Path id 取管理页选中的菜单 ID。响应填充编辑表单。',menu],
    '/sys/menus/parent/{parentId}': ['Path parentId 取父菜单 ID。返回其可读子菜单数组。',[{...menu,parentId:'30'}]],
    '/sys/menus/check-name': ['Query name 必填。编辑时可用 excludeId 排除当前菜单。响应 exists 表示名称是否已被占用。',{exists:false}],
    '/sys/menus/check-url': ['Query url 必填，传表单中的菜单路径。编辑时可带 excludeId。响应 exists 表示路径是否已被占用。',{exists:false}],
  };
  const contract = contracts[route.path];
  if (!contract) return;
  const [notes, body] = contract;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用当前同源会话，示例标识为虚构。';
  const query = {pagePath:page,name:'exampleUsers',url:page};
  if (['/sys/navigation/ui-actions','/sys/menus/check-name','/sys/menus/check-url'].includes(route.path)) {
    const field = request.url.query.find(q => !q.disabled && Object.hasOwn(query,q.key));
    field.value = query[field.key];
    request.url.raw = request.url.raw.split('?')[0] + '?' + field.key + '=' + field.value;
  }
  if (route.path === '/sys/menus') for (const [key,value] of Object.entries({name:'example',title:'演示',parentId:'31',enabled:'true',url:page,limit:'20',offset:'0'})) {
    if (!request.url.query.some(q => q.key === key)) request.url.query.push({...pair(key,value),disabled:true,description:'可选，菜单筛选或分页'});
  }
  saveExample(route,item,'导航查询成功（虚构示例）',200,'OK',body);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = param.key === 'parentId' ? '30' : menu.id;
  const tree = route.path === '/sys/menus/tree';
  if (tree) {
    const tag = '"example-menu-version"';
    item.response.at(-1).header.push(pair('ETag',tag));
    saveExample(route,item,'当前菜单未变化',304,'Not Modified');
    const example = item.response.at(-1);
    const header = example.originalRequest.header.find(h => h.key.toLowerCase() === 'if-none-match');
    Object.assign(header,{value:tag,disabled:false});
    example.header.push(pair('ETag',tag));
  }
  const check = Array.isArray(body) ? 'pm.expect(pm.response.json()).to.be.an("array");'
    : body.items ? 'pm.expect(pm.response.json().items).to.be.an("array");'
    : 'pm.expect(pm.response.json().' + (Object.hasOwn(body,'exists') ? 'exists).to.be.a("boolean");' : 'id).to.be.a("string");');
  const assertion = tree ? 'pm.expect(pm.response.code).to.be.oneOf([200,304]); if (pm.response.code === 304) { pm.expect(pm.response.text()).to.eql(""); } else { ' + check + ' }'
    : 'pm.response.to.have.status(200); ' + check;
  add('test',['pm.test("导航响应符合契约", () => { ' + assertion + ' });']);
}

function menuWriteContract(route,item,add) {
  const key = route.method + ' ' + route.path;
  const definition = {name:'example_menu',title:'演示菜单',url:'/example-menu',icon:'',showIcon:false,
    sort:10,component:'',redirect:'',hidden:false,keepAlive:false,type:0,parentId:null,enabled:true,presentation:'PAGE'};
  const definitionNotes = 'Body 只传 definition。name 是菜单编码，title 是标题，url 为站内路径且不含查询或片段。type 为 0（目录）或 1（页面），sort 为 0–9999，parentId 取父菜单 ID 或 null。showIcon、hidden、keepAlive、enabled 必须是布尔值。TAB 仅用于有父页面的页面。引用其他内容页时，contentSource 传 PAGE，contentPageId 取目标页面 ID，component 和 redirect 留空。权限要求通过独立接口保存。';
  const requirement = {requiredPermissionId:19,group:0,negated:false};
  const contract = {
    'POST /sys/menus': [200,definitionNotes + ' 响应 id 用于回读。',{id:'31'},{definition}],
    'PUT /sys/menus/{id}': [204,definitionNotes,undefined,{definition}],
    'DELETE /sys/menus/{id}': [204,'无请求体。删除后刷新菜单树。'],
    'POST /sys/menus/batch/delete': [204,'Body ids 必填，包含 1–100 个不同的正 JSON 整数，取选中菜单的 id。',undefined,{ids:[31]}],
    'PUT /sys/menus/{id}/sort': [204,'Body sort 必填，必须为 0–9999 的 JSON 整数。',undefined,{sort:10}],
    'GET /sys/menus/{id}/requirements': [200,'无请求体。响应 revision 用于下次写入。values 包含权限 ID、分组、否定标记及可用的权限说明。',
      {revision:'4',values:[{...requirement,requiredPermissionId:'19',permissionCode:'example:read',permissionName:'读取演示记录'}]}],
    'PUT /sys/menus/{id}/requirements': [204,'Body expectedRevision 取同一菜单 requirements 读回的 revision，保留字符串。values 为完整替换列表，最多 64 项，每项传正整数 requiredPermissionId、0–15 整数 group、布尔 negated，可选 JSON 文档字符串 fixedGrantCondition。相同分组不能重复权限；固定条件只允许在单一分组且该条不得取反。权限 ID 取目录选项，权限名称和编码不提交。',
      undefined,{expectedRevision:'4',values:[requirement]}],
  }[key];
  if (!contract) return;
  const [status,notes,body,input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (route.path.includes('{id}') ? 'Path id 取菜单列表或创建响应。' : '') + notes
    + (route.method === 'GET' ? '' : ' 使用当前会话及其 CSRF。') + '\n\n示例数据为虚构值。';
  if (input) {
    const template = structuredClone(input);
    if (template.definition) {
      template.definition.name = variable('menuName');
      template.definition.title = variable('menuTitle');
      template.definition.url = variable('menuUrl');
    }
    if (template.ids) template.ids = [variable('menuId')];
    if (template.values) {
      template.expectedRevision = variable('menuRequirementsRevision');
      template.values[0].requiredPermissionId = variable('menuPermissionId');
    }
    request.body.raw = JSON.stringify(template,null,2).replace(/"(\{\{menu(?:Id|PermissionId)\}\})"/g,'$1');
  }
  saveExample(route,item,'菜单操作成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = '31';
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : body.values ? 'const body = pm.response.json(); pm.expect(body.revision).to.be.a("string"); pm.expect(body.values).to.be.an("array");'
    : 'pm.expect(pm.response.json().id).to.be.a("string");';
  add('test',['pm.test("菜单响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function resourceReferenceContract(route,item,add) {
  const dependencies = /^\/sys\/(menus|ui-actions)\/\{id\}\/api-dependencies$/.test(route.path);
  const references = route.path === '/sys/menus/{id}/usage-references';
  const reverse = route.path === '/sys/api-endpoints/{id}/dependents';
  if (!dependencies && !references && !reverse) return;
  const write = route.method === 'PUT';
  const revision = '9';
  const usage = {targetMenuId:'32',apiEndpointId:'71',usage:'REFERENCE_PICKER'};
  const link = {apiEndpointId:71,purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION',businessAction:'example:read'};
  const request = item.request;
  let body, input, template, notes, assertion;
  if (dependencies) {
    notes = 'Path id 取菜单或按钮目录中的记录 ID。GET 返回 revision、declared、scope、endpoints、links、optionalGestureEndpointIds 和 executionProvidedByReference。links 的验证字段用于展示。';
    body = {revision,declared:true,scope:'TENANT',endpoints:[],links:[],optionalGestureEndpointIds:[],executionProvidedByReference:false};
    assertion = 'pm.expect(body.revision).to.be.a("string"); pm.expect(body.links).to.be.an("array");';
    if (write) {
      input = {expectedRevision:revision,declared:true,links:[link]};
      template = {expectedRevision:variable('apiDependencyRevision'),declared:true,links:[{
        apiEndpointId:variable('dependencyApiEndpointId'),purpose:'AUXILIARY_READ',authorizationRelation:'CURRENT_ACTION',
        businessAction:variable('dependencyBusinessAction')
      }]};
      notes += ' PUT 的 expectedRevision 取同一对象的 GET revision，declared 必须是布尔值。links 最多 100 项，apiEndpointId 必须是不同的正 JSON 整数。每项提交 purpose、authorizationRelation 和业务动作，适用时带 executionPoint。declared 为 false 时 links 必须为空。';
    }
  } else if (references) {
    notes = 'Path id 为源页面菜单 ID。GET 返回 revision、references、targets、endpoints、candidates、incoming 和 sources。candidates 供前端选择，incoming 仅展示被引用关系。';
    body = {revision,references:[],targets:[],endpoints:[],candidates:[],incoming:[],sources:[]};
    assertion = 'pm.expect(body.revision).to.be.a("string"); for (const field of ["references","targets","endpoints","candidates","incoming","sources"]) pm.expect(body[field],field).to.be.an("array");';
    if (write) {
      input = {expectedRevision:revision,references:[usage]};
      template = {expectedRevision:variable('menuUsageRevision'),references:[{
        targetMenuId:variable('referenceTargetMenuId'),apiEndpointId:variable('referenceApiEndpointId'),usage:'REFERENCE_PICKER'
      }]};
      notes += ' PUT 带同一页面最新 revision 作为 expectedRevision。references 最多 100 条且不能重复。每条从可选候选组合取 targetMenuId 和 apiEndpointId，按前端保留为字符串，usage 为 REFERENCE_PICKER。';
    }
  } else {
    notes = 'Path id 取 API 端点目录 ID。响应 owners 为可见引用方，restricted 表示存在调用者看不到的引用。无查询参数或请求体。';
    body = {owners:[],restricted:false};
    assertion = 'pm.expect(body.owners).to.be.an("array"); pm.expect(body.restricted).to.be.a("boolean");';
  }
  request.description += '\n\n前端调用契约：' + notes
    + (write ? ' 使用同源会话及其 CSRF，成功返回 204，再刷新读取。' : '') + '\n\n保存示例使用虚构标识。';
  if (template) request.body.raw = JSON.stringify(template,null,2).replace(/"(\{\{dependencyApiEndpointId\}\})"/g,'$1');
  const status = write ? 204 : 200;
  saveExample(route,item,'引用管理成功（虚构示例）',status,write ? 'No Content' : 'OK',write ? undefined : body,input);
  item.response.at(-1).originalRequest.url.variable[0].value = reverse ? '71' : '31';
  const check = write ? 'pm.expect(pm.response.text()).to.eql("");' : 'const body = pm.response.json(); ' + assertion;
  add('test',['pm.test("引用管理响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function carrierDirectoryContract(route,item,add) {
  const match = route.path.match(/^\/sys\/(ui-actions|api-endpoints)(.*)$/);
  if (!match) return;
  const ui = match[1] === 'ui-actions';
  const id = ui ? '31' : '71';
  const definition = ui ? {name:'example_button',title:'演示按钮',actionKey:'example_read',pagePath:'/system/user',
    presentationKind:'UI_ACTION',parentMenuId:30,parentUiActionId:null,sort:10,enabled:true}
    : {name:'example_read',title:'演示读取',uri:'/example/items/{id}',method:'GET',enabled:true};
  const entry = {...definition,id,tenantId:'3',kind:ui ? 'UI_ACTION' : 'API_ENDPOINT'};
  if (ui) entry.parentMenuId = '30';
  const fields = ui
    ? 'Body 直接提交按钮定义。name、title、actionKey、pagePath、presentationKind、parentMenuId、sort、enabled 必填。parentMenuId 取菜单 ID。parentUiActionId 可省略。TAB 必须挂在页面下且不得指定按钮父项。sort 是 0–9999 的整数。'
    : 'Body 直接提交端点定义。name、title、uri、method、enabled 必填。uri 为站内路径模板，路径变量独占一段，例如 /example/items/{id}。method 为大写 HTTP 方法，enabled 为布尔值。';
  const requirement = {requiredPermissionId:19,group:0,negated:false};
  const key = route.method + ' ' + match[2];
  const contract = {
    'GET ': [200,'Query paged=true 返回分页对象。limit 默认 50，范围 1–200，offset 默认 0，范围 0–10000。name、enabled 可选。'
      + (ui ? '按钮可按 identifier 筛选，并使用 referenceSourceId 或 referenceTargetId 查询引用，二者不能同时使用。' : '端点可按 keyword 或大写 method 筛选。'),
      {content:[entry],totalElements:'1'}],
    'GET /{id}': [200,'读取所选记录，无查询参数或请求体。',entry],
    'GET /{id}/edit': [200,'读取编辑表单所需记录，无查询参数或请求体。',entry],
    'POST ': [200,fields + ' 成功返回 id。',{id},definition],
    'PUT /{id}': [204,fields,undefined,definition],
    'DELETE /{id}': [204,'无请求体。成功后刷新目录。'],
    'POST /batch/delete': [204,'Body ids 包含 1–100 个不同的正 JSON 整数，取选中记录的 ID。',undefined,{ids:[Number(id)]}],
    'GET /{id}/requirements': [200,'读取权限要求及其 revision，保存时使用同一记录的修订号。',{revision:'4',values:[{...requirement,requiredPermissionId:'19'}]}],
    'PUT /{id}/requirements': [204,'Body expectedRevision 为读取所得的字符串修订号。values 是完整列表，最多 64 条，每条按权限选项填写正整数 requiredPermissionId、0–15 整数 group 和布尔 negated。',undefined,{expectedRevision:'4',values:[requirement]}],
  }[key];
  if (!contract) return;
  const [status,notes,body,input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (match[2].includes('{id}') ? 'Path id 取同类目录记录的 ID。' : '') + notes
    + (route.method === 'GET' ? '' : ' 使用当前同源会话及其 CSRF。') + '\n\n保存例中的标识与定义为虚构值。';
  if (key === 'GET ') {
    const paged = request.url.query.find(q => q.key === 'paged');
    paged.value = 'true';
    for (const [key,value] of [['limit','50'],['offset','0']]) Object.assign(request.url.query.find(q => q.key === key),{value,disabled:false});
    request.url.raw = request.url.raw.split('?')[0] + '?' + request.url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value).join('&');
  }
  if (input) {
    const template = structuredClone(input);
    if (template.name) template.name = variable('carrierName');
    if (template.parentMenuId) template.parentMenuId = variable('carrierParentMenuId');
    if (template.ids) template.ids = [variable('carrierId')];
    if (template.values) {
      template.expectedRevision = variable('carrierRequirementsRevision');
      template.values[0].requiredPermissionId = variable('carrierPermissionId');
    }
    request.body.raw = JSON.stringify(template,null,2).replace(/"(\{\{carrier\w*Id\}\})"/g,'$1');
  }
  saveExample(route,item,'资源操作成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  if (key === 'GET ') {
    saveExample(route,item,'资源非分页列表（虚构示例）',200,'OK',[entry]);
    const url = item.response.at(-1).originalRequest.url;
    url.query.find(q => q.key === 'paged').value = 'false';
    url.raw = url.raw.replace('paged=true','paged=false');
  }
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : key === 'GET ' ? 'const body = pm.response.json(); pm.expect(Array.isArray(body) ? body : body.content).to.be.an("array");'
    : body.values ? 'pm.expect(pm.response.json().values).to.be.an("array");'
    : 'pm.expect(pm.response.json().id).to.be.a("string");';
  add('test',['pm.test("资源目录响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function workloadDependencyContract(route, item) {
  const role = route.path === '/sys/roles/{id}/navigation-grants';
  const endpoints = new Map([
    ['/sys/api-endpoints', 'Array.isArray(body) ? body : body.content'],
    ['/sys/api-endpoints/{id}', '[body]'],
    ['/sys/api-endpoints/{id}/edit', '[body]'],
    ['/sys/ui-actions/{id}/api-dependencies', 'body.endpoints'],
    ['/sys/menus/{id}/api-dependencies', 'body.endpoints'],
    ['/sys/menus/{id}/usage-references', 'body.endpoints'],
  ]);
  if (!(role && ['GET', 'PUT'].includes(route.method)) && !(route.method === 'GET' && endpoints.has(route.path))) return;
  const source = role ? 'nodes[].workloadDependencies' : 'httpResource.variants[] 的 tenantOperation、platformOperation 及 executionCommands[] 中各作用域操作的 workloadDependencies';
  item.request.description += '\n\n后台执行依赖：' + source
    + ' 是只读数组，每项包含 executionPoint、workloadCode、displayName、phase。SUBMIT 表示提交业务命令时需要该后台身份。空数组表示没有已核实的声明，旧版响应可能缺此字段。服务的实时授权由后台独立判断。';
  if (route.path.startsWith('/sys/api-endpoints')) {
    for (const example of item.response) {
      const body = JSON.parse(example.body);
      for (const entry of Array.isArray(body) ? body : body.content ?? [body]) {
        entry.httpResource = {status:'UNREGISTERED', attributesAvailable:false, variants:[]};
      }
      example.body = JSON.stringify(body, null, 2);
    }
  }
  const test = item.event.find(event => event.listen === 'test').script.exec;
  test.push(
    'pm.test("后台依赖按执行点返回只读声明", () => {',
    '  const body = pm.response.json();',
    '  function check(owner, point) {',
    '    pm.expect(owner.workloadDependencies).to.be.an("array");',
    '    for (const dependency of owner.workloadDependencies) {',
    '      for (const key of ["executionPoint", "workloadCode", "displayName"]) pm.expect(dependency[key], key).to.be.a("string").and.not.empty;',
    '      pm.expect(dependency.phase).to.eql("SUBMIT");',
    '      if (point !== undefined) pm.expect(dependency.executionPoint).to.eql(point);',
    '    }',
    '  }',
    ...(role ? ['  for (const node of body.nodes) check(node);'] : [
      '  const endpoints = ' + endpoints.get(route.path) + ';',
      '  for (const endpoint of endpoints) {',
      '    for (const variant of endpoint.httpResource.variants) {',
      '      for (const group of [variant, ...variant.executionCommands]) {',
      '        for (const operation of [group.tenantOperation, group.platformOperation]) if (operation) check(operation, operation.executionPoint);',
      '      }',
      '    }',
      '  }',
    ]),
    '});'
  );
  if (route.method !== 'GET' || !(role || route.path === '/sys/api-endpoints/{id}')) return;
  const executionPoint = 'demo.usage.native.platform.generate.commit';
  const workloadDependencies = [{executionPoint, workloadCode:'demo-generator', displayName:'测试数据生成服务', phase:'SUBMIT'}];
  const body = role
    ? {...JSON.parse(item.response[0].body), nodes:[{key:'UI_ACTION:31', title:'生成测试数据', workloadDependencies}]}
    : {id:'71', kind:'API_ENDPOINT', method:'POST', uri:'/demo/export-usage/commit/generate', httpResource:{variants:[{
      method:'POST', template:'/demo/export-usage/commit/generate', platformOperation:{executionPoint, workloadDependencies}, executionCommands:[]}]}};
  saveExample(route, item, '提交生成所需服务（响应字段节选，虚构 ID）', 200, 'OK', body);
  const url = item.response.at(-1).originalRequest.url;
  const id = role ? '7' : '71';
  url.raw = url.raw.replace('/:id', '/' + id);
  url.path = url.path.map(part => part === ':id' ? id : part);
  url.variable = [];
}

function operationVerificationContract(route,item,add) {
  const config = route.path === '/sys/api-endpoints/{id}/operation-verification';
  const self = route.path === '/self/security/operation-verification';
  if (!config && !self) return;
  const request = item.request;
  const action = 'example:item:update';
  const nonce = '00000000-0000-4000-8000-000000000091';
  const requirement = {action,revision:'4',required:true,methods:['TOTP'],maxAgeSeconds:120};
  let notes, body, input, template, failure;
  const status = route.method === 'DELETE' ? 204 : 200;
  if (config && route.method === 'GET') {
    notes = 'Path id 为 API 端点 ID。Query action 必填，取已登记的业务动作。响应 mandatoryChecks 为只读说明，revision 用于保存。';
    body = {...requirement,mandatoryChecks:[]};
  } else if (config) {
    notes = 'Path id 为同一 API 端点。Body 提交 action、revision、required、methods、maxAgeSeconds。revision 取读取响应，保留为字符串。开启时 methods 至少一项，可用 PASSWORD 或 TOTP，maxAgeSeconds 为 30–1800。关闭时 methods 为空数组且 maxAgeSeconds 为 0。mandatoryChecks 不提交。409 时重新读取配置再决定是否重提。';
    input = requirement;
    template = {...input,action:variable('operationAction'),revision:variable('operationVerificationRevision')};
    body = {...requirement,revision:'5'};
    failure = [409,'Conflict',{code:'OPERATION_VERIFICATION_CHANGED',message:'配置已变更，请重新读取'}];
  } else if (route.method === 'GET') {
    notes = 'Query action 必填，取触发二次验证的原操作动作。服务端为当前会话创建短时单次挑战。响应 nonce 用于验证或取消，availableMethods 决定可用验证方式，expiresAt 为挑战过期时间。';
    body = {nonce,action,revision:'4',availableMethods:['TOTP'],maxAgeSeconds:120,
      expiresAt:'2026-12-02T12:02:00Z',unavailableReason:''};
  } else if (route.method === 'POST') {
    notes = 'Body 提交同一会话的 nonce、availableMethods 中的 method，以及 secret。secret 从本地私有变量填写，TOTP 验证码保留为字符串。验证成功后原操作需手动重新确认，失败时重新获取挑战。';
    input = {nonce,method:'TOTP',secret:variable('operationVerificationSecret')};
    template = {...input,nonce:variable('operationVerificationNonce')};
    body = {verified:true,manualResubmitRequired:true};
    failure = [403,'Forbidden',{code:'OPERATION_VERIFICATION_FAILED',message:'验证失败或当前验证请求已失效，请重新发起验证'}];
  } else {
    notes = 'Query nonce 取同一会话中希望取消的挑战。无请求体，成功返回 204。';
  }
  request.description += '\n\n前端调用契约：' + notes + ' 使用同源会话。'
    + (route.method === 'GET' ? '' : ' 请求需要该会话的 CSRF。') + ' 示例仅使用虚构数据和占位符。';
  if (template) request.body.raw = JSON.stringify(template,null,2);
  if (self && route.method === 'GET') {
    add('prerequest',[guard]);
  }
  const field = request.url.query.find(q => q.key === 'action' || q.key === 'nonce');
  if (field) {
    field.value = variable(field.key === 'action' ? 'operationAction' : 'operationVerificationNonce');
    request.url.raw = request.url.raw.split('?')[0] + '?' + field.key + '=' + field.value;
  }
  saveExample(route,item,'操作验证成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  if (failure) saveExample(route,item,'操作验证未完成',...failure,config ? {...input,revision:'3'} : input);
  for (const example of item.response) {
    if (config) example.originalRequest.url.variable[0].value = '71';
    if (field) {
      const value = field.key === 'action' ? action : nonce;
      example.originalRequest.url.query.find(q => q.key === field.key).value = value;
      example.originalRequest.url.raw = example.originalRequest.url.raw.split('?')[0] + '?' + field.key + '=' + value;
    }
  }
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : config ? 'pm.expect(pm.response.json().revision).to.be.a("string");'
    : route.method === 'GET' ? 'const body = pm.response.json(); pm.expect(body.nonce).to.be.a("string"); pm.expect(body.availableMethods).to.be.an("array"); pm.variables.set("operationVerificationNonce",body.nonce);'
    : 'const body = pm.response.json(); pm.expect(body.verified).to.eql(true); pm.expect(body.manualResubmitRequired).to.eql(true);';
  add('test',['pm.test("操作验证响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function tenantDirectoryContract(route,item,add) {
  const key = route.method + ' ' + route.path;
  const id = '3';
  const tenant = {id,code:'example',name:'演示租户',enabled:true,lifecycleStatus:'ACTIVE'};
  const changes = {name:'演示租户（更新）'};
  const commands = {
    'GET /sys/tenants': [200,'Query 可传 code、name、domain、enabled、lifecycleStatus、includeDeleted。page 从 0 开始，size 为每页条数。工作负载租户选项使用 enabled=true、lifecycleStatus=ACTIVE、size=20；响应 content 中的 id 用于读取所选租户。',
      {content:[tenant],totalElements:'1',totalPages:1,pageNumber:0,pageSize:10}],
    'GET /sys/tenants/{id}': [200,'读取可见租户详情。无查询参数或请求体。查不到时返回 404。',tenant],
    'GET /sys/tenants/{id}/edit': [200,'读取编辑表单，保存时使用 profileRevision。',{...tenant,profileRevision:'4'}],
    'GET /sys/tenants/{id}/permission-summary': [200,'无查询参数或请求体。返回角色总数和启用数、权限总数和已分配数、资源载体总数和已绑定数，以及菜单、按钮、API 端点各自的计数。tenantId 和计数按十进制字符串返回。',
      {tenantId:id,totalRoles:'2',enabledRoles:'1',totalPermissions:'3',assignedPermissions:'2',totalCarriers:'4',boundCarriers:'3',menuCarriers:'1',uiActionCarriers:'1',apiEndpointCarriers:'2'}],
    'GET /sys/tenants/{id}/platform-template/diff': [200,'无查询参数或请求体。summary 汇总差异，diffs 列出 MISSING_IN_TENANT、EXTRA_IN_TENANT 或 CHANGED。fieldDiffs 以字段名为键，记录平台值和租户值。该结果用于治理对照。',
      {tenantId:id,summary:{totalPlatformEntries:1,totalTenantEntries:1,missingInTenant:0,extraInTenant:0,changed:1},
        diffs:[{carrierType:'menu',key:'example_menu',platformCarrierId:null,tenantCarrierId:'32',diffType:'CHANGED',fieldDiffs:{title:{platformValue:JSON.stringify('模板菜单'),tenantValue:JSON.stringify('租户菜单')}}}]}],
    'PUT /sys/tenants/{id}': [204,'Body 只传 expectedRevision 和 changes。expectedRevision 取同一租户编辑响应的 profileRevision 字符串。changes 仅携带已修改的资料字段，例如 name、联系人、套餐或配额。生命周期状态使用独立操作。',undefined,{expectedRevision:'4',changes}],
    'POST /sys/tenants/{id}/freeze': [204,'冻结选中租户，无请求体。完成后重新读取生命周期状态。'],
    'POST /sys/tenants/{id}/unfreeze': [204,'解冻选中租户，无请求体。完成后重新读取生命周期状态。'],
    'POST /sys/tenants/{id}/decommission': [204,'对选中租户发起退役，无请求体。完成后重新读取生命周期状态。'],
    'DELETE /sys/tenants/{id}': [204,'删除选中租户，无请求体。完成后刷新列表。'],
    'POST /sys/tenants/batch-delete': [204,'Body 只提交 ids，前端将选中租户 ID 原样转为正十进制字符串数组。完成后刷新列表。',undefined,{ids:[id]}],
  }[key];
  if (!commands) return;
  const [status,notes,body,input] = commands;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (route.path.includes('{id}') ? 'Path id 取平台租户列表中选中记录的 id。' : '') + notes
    + '\n\n使用获准的同源会话。' + (route.method === 'GET' ? '' : '提交需要同一会话的 CSRF。') + '保存示例使用虚构数据。';
  if (key === 'GET /sys/tenants') for (const [name,value] of Object.entries({
    code:'example',name:'演示',domain:'example.invalid',enabled:'true',lifecycleStatus:'ACTIVE',includeDeleted:'false'
  })) {
    if (!request.url.query.some(q => q.key === name)) request.url.query.push({...pair(name,value),disabled:true,description:'可选的租户筛选项'});
  }
  if (input) {
    const template = input.ids ? {ids:[variable('targetTenantId')]} : {expectedRevision:variable('tenantProfileRevision'),changes};
    request.body.raw = JSON.stringify(template,null,2);
  }
  saveExample(route,item,'租户操作成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  if (key === 'GET /sys/tenants/{id}') saveExample(route,item,'找不到可读租户',404,'Not Found');
  if (key === 'PUT /sys/tenants/{id}') saveExample(route,item,'资料请求字段不合法',400,'Bad Request',{error:'invalid_tenant_profile'},{changes});
  for (const example of item.response) for (const param of example.originalRequest.url.variable) param.value = id;
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : body.content ? 'pm.expect(pm.response.json().content).to.be.an("array");'
    : body.diffs ? 'const body = pm.response.json(); pm.expect(body.tenantId).to.be.a("string"); pm.expect(body.summary.changed).to.be.a("number"); pm.expect(body.diffs).to.be.an("array");'
    : Object.hasOwn(body,'totalRoles') ? 'const body = pm.response.json(); pm.expect(body.tenantId).to.be.a("string"); pm.expect(body.totalRoles).to.match(/^\\d+$/); pm.expect(body.boundCarriers).to.match(/^\\d+$/);'
    : 'pm.expect(pm.response.json().id).to.be.a("string");';
  add('test',['pm.test("租户目录响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function tenantProvisionContract(route,item,add) {
  const key = route.method + ' ' + route.path;
  const processKey = 'platform_tenant_onboarding';
  const definition = processKey + ':1:example';
  const confirmationId = '00000000-0000-4000-8000-000000000093';
  const publication = {templateAssetId:'12',templateVersion:'1',templateKey:'example',templateSha256:'a'.repeat(64)};
  const input = {requestId:'00000000-0000-4000-8000-000000000092',requestTitle:'演示租户开通',
    requestReason:'Postman 演示',tenantCode:'example',tenantName:'演示租户',planCode:'standard',
    maxUsers:10,maxStorageGb:1,initialAdminUsername:'example-admin',
    initialAdminPassword:variable('tenantInitialAdminPassword'),initialAdminConfirmPassword:variable('tenantInitialAdminPassword'),
    templateAssetId:publication.templateAssetId,templateVersion:publication.templateVersion,templateSha256:publication.templateSha256};
  if (key === 'GET /process/definitions' && !route.controller.endsWith('.ProcessController')) return;
  const contract = {
    'GET /process/definitions': [200,'Query：name 和 processKey 可选，page 从 0 开始，size 默认 20。租户向导使用 processKey=platform_tenant_onboarding、page=0、size=100，取该 key 的定义 ID。',
      {content:[{id:definition,key:processKey,name:'租户开通',version:1,deploymentId:'example-deployment',recordTenantId:null,
        created:'',suspended:false,allowedActions:[]}],totalElements:'1',number:0,size:100}],
    'GET /platform/tenant-baselines': [200,'Query page 默认 0，size 默认 20。选择 items 中的 templateAssetId 和 templateVersion 读取基线原文。保存所选基线的 templateSha256。',{total:'1',page:0,size:20,items:[publication]}],
    'GET /platform/tenant-baselines/{id}': [200,'Path id 取列表的 templateAssetId，Query version 取同条记录的 templateVersion。向导比较响应 publication 的 ID、版本及 SHA-256 再继续。payload 的结构由所选基线决定。',{publication,payload:{}}],
    'POST /sys/tenants/precheck': [200,'Body 外层提交 expectedDefinitionId 和 input。定义 ID 取流程定义查询。input 包含 requestId（新申请 UUID）、requestTitle、requestReason、tenantCode、tenantName、planCode、maxUsers、maxStorageGb、initialAdminUsername、两次一致的初始密码，以及基线详情的 templateAssetId、templateVersion、templateSha256。密码使用本机私有变量。预检响应的 confirmationId 和 processDefinitionId 用于确认提交。',
      {confirmationId,processDefinitionId:definition,inputHash:'b'.repeat(64),scopeType:'PLATFORM',recordTenantId:null,preview:{tenantCode:'example',tenantName:'演示租户'}},
      {expectedDefinitionId:definition,input}],
    'POST /sys/tenants': [202,'Body 只提交同一会话预检响应的 processDefinitionId（作为 expectedDefinitionId）及 confirmationId。202 PENDING_APPROVAL 表示已进入审批，尚未创建租户。',
      {status:'PENDING_APPROVAL',requestId:input.requestId,processInstanceId:'example-process-instance'}, {expectedDefinitionId:definition,confirmationId}],
  }[key];
  if (!contract) return;
  const [status, notes, body, payload] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n在获准的会话中调用。租户向导使用平台活动作用域。'
    + (payload ? 'POST 需要同一会话的 CSRF。' : '') + '保存示例使用虚构数据。';
  const setQuery = (target,values) => {
    for (const field of target.url.query) if (Object.hasOwn(values,field.key)) Object.assign(field,{value:values[field.key],disabled:false});
    target.url.raw = target.url.raw.split('?')[0] + '?' + target.url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value).join('&');
  };
  if (key === 'GET /platform/tenant-baselines/{id}') setQuery(request,{version:variable('tenantBaselineVersion')});
  if (payload) {
    const live = {...payload,expectedDefinitionId:variable('tenantProvisionDefinitionId')};
    if (live.input) live.input = {...input,requestId:'{{$guid}}',tenantCode:variable('newTenantCode'),
      tenantName:variable('newTenantName'),templateAssetId:variable('tenantBaselineId'),
      templateVersion:variable('tenantBaselineVersion'),templateSha256:variable('tenantBaselineSha256')};
    else live.confirmationId = variable('tenantProvisionConfirmationId');
    request.body.raw = JSON.stringify(live,null,2);
  }
  saveExample(route,item,'租户开通流程响应（虚构示例）',status,status === 202 ? 'Accepted' : 'OK',body,payload);
  const example = item.response.at(-1).originalRequest;
  if (key === 'GET /process/definitions') setQuery(example,{processKey,page:'0',size:'100'});
  if (key === 'GET /platform/tenant-baselines/{id}') {
    example.url.variable[0].value = publication.templateAssetId;
    setQuery(example,{version:publication.templateVersion});
  }
  const check = status === 202 ? 'pm.expect(body.status).to.eql("PENDING_APPROVAL"); pm.expect(body.processInstanceId).to.be.a("string");'
    : payload ? 'pm.expect(body.scopeType).to.eql("PLATFORM"); pm.expect(body.confirmationId).to.be.a("string"); pm.variables.set("tenantProvisionConfirmationId",body.confirmationId); pm.variables.set("tenantProvisionDefinitionId",body.processDefinitionId);'
    : body.publication ? 'pm.expect(body.publication.templateSha256).to.match(/^[0-9a-f]{64}$/);'
    : 'pm.expect(body.' + (body.items ? 'items' : 'content') + ').to.be.an("array");';
  add('test',['pm.test("开通流程响应符合契约", () => { pm.response.to.have.status(' + status + '); const body = pm.response.json(); ' + check + ' });']);
}

const exampleBpmnXml = '<?xml version="1.0" encoding="UTF-8"?>\n'
    + '<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="urn:tiny:example">\n'
    + '  <process id="example_process" isExecutable="true">\n'
    + '    <startEvent id="start"/><endEvent id="end"/>\n'
    + '    <sequenceFlow id="flow" sourceRef="start" targetRef="end"/>\n'
    + '  </process>\n</definitions>';

function workflowDefinitionContract(route,item,add) {
  if (!route.controller.endsWith('.ProcessController')) return;
  const key = route.method + ' ' + route.path;
  const xml = exampleBpmnXml;
  const result = {success:true,valid:true,message:'校验通过',warnings:[],fixedBpmnXml:null};
  const deployment = {id:'example-deployment',name:'演示流程',source:'MANUAL_UPLOAD',recordTenantId:'3',deploymentTime:'2026-12-02T12:00:00',allowedActions:[]};
  const contract = {
    'GET /process/definition/{processDefinitionId}/xml': ['Path processDefinitionId 取流程定义列表 content[].id。响应 bpmnXml 是 XML 字符串，用于查看定义。',{success:true,bpmnXml:xml}],
    'DELETE /process/definition/{processDefinitionId}': ['Path processDefinitionId 取所选定义，使用租户活动作用域。无请求体。删除不会级联删除运行中的实例或同部署的其他定义。',{success:true,message:'流程定义删除成功'}],
    'GET /process/deployments': ['Query name、source 可省略，page 从 0 开始，size 默认 20。平台会话仅查询平台部署，租户会话仅查询当前租户部署。响应 content[].id 用于部署操作。',
      {content:[deployment],totalElements:'1',number:0,size:20}],
    'POST /process/deploy': ['Body 是 JSON，只提交 name 和 bpmnXml，其中 bpmnXml 为完整 XML 字符串。成功返回 deploymentId。',{success:true,deploymentId:deployment.id,message:'流程部署成功'},{name:deployment.name,bpmnXml:xml}],
    'DELETE /process/deployment/{deploymentId}': ['Path deploymentId 取部署列表 content[].id。无请求体。仅删除当前作用域内通过授权的部署。存在实例、业务历史，或仍关联平台流程模型的部署返回 409。',{success:true,message:'部署删除成功'}],
    'POST /process/validate': ['Body 为原始 BPMN XML，Content-Type 为 application/xml，与前端校验调用一致。通过 valid 判断是否通过，warnings 提供附加信息。',result],
    'POST /process/fix-validation-errors': ['Body 为原始 BPMN XML。读取 fixedBpmnXml 获取规范化结果；此请求只处理内容。',{...result,fixedBpmnXml:xml}],
    'POST /process/instance/{instanceId}/suspend': ['Path instanceId 取实例列表 ID。无请求体。成功后刷新实例状态。',{success:true,message:'流程实例已挂起'}],
    'POST /process/instance/{instanceId}/activate': ['Path instanceId 取已挂起实例 ID。无请求体。成功后刷新实例状态。',{success:true,message:'流程实例已激活'}],
  }[key];
  if (!contract) return;
  const [notes,body,input] = contract;
  const request = item.request;
  request.description += '\n\n调用契约：' + notes + '\n\n使用同源会话。' + (route.method === 'GET' ? '' : '提交需要当前会话的 CSRF。') + '示例数据为虚构。';
  if (key === 'POST /process/validate' || key === 'POST /process/fix-validation-errors') {
    request.body = {mode:'raw',raw:xml,options:{raw:{language:'xml'}}};
    request.header = request.header.filter(h => h.key.toLowerCase() !== 'content-type');
    request.header.push(pair('Content-Type','application/xml'));
  }
  if (input) request.body.raw = JSON.stringify(input,null,2);
  saveExample(route,item,'工作流请求成功（虚构示例）',200,'OK',body,input);
  if (route.path.endsWith('/suspend') || route.path.endsWith('/activate')) {
    saveExample(route,item,'无法变更实例状态',400,'Bad Request',{success:false,error:'示例：实例状态不支持此操作'});
  }
  const ids = {processDefinitionId:'example_process:1:example',deploymentId:deployment.id,instanceId:'example-instance'};
  for (const example of item.response) for (const p of example.originalRequest.url.variable) p.value = ids[p.key];
  const check = key === 'GET /process/engine/info' ? 'pm.expect(body.engine).to.eql("camunda"); pm.expect(body.version).to.be.a("string");'
    : key === 'GET /process/health' ? 'pm.expect(body.status).to.eql("UP"); pm.expect(body.timestamp).to.be.a("number");'
    : body.content ? 'pm.expect(body.content).to.be.an("array");'
    : Object.hasOwn(body,'valid') ? 'pm.expect(body.valid).to.be.a("boolean"); pm.expect(body.warnings).to.be.an("array");'
    : 'pm.expect(body.success).to.eql(true);';
  add('test',['pm.test("工作流响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function workflowDisabledContract(route, item, add) {
  if (!route.controller.endsWith('.ProcessDisabledFallbackController')) return;
  const request = item.request;
  const wildcard = route.path.endsWith('/**');
  request.header.push(pair('Accept','application/json'));
  request.description += '\n\n仅在 camunda.bpm.enabled=false 且请求通过安全链时由此控制器处理。无业务查询参数或请求体。'
    + (wildcard ? '路径变量 remainingPath 填写 /process/ 后的实际子路径，例如 health。' : '')
    + '\n\n预期返回 503，error 为 workflow_engine_disabled，path 为实际请求路径。';
  if (wildcard) request.url.variable[0].value = 'health';
  saveExample(route,item,'流程引擎已禁用',503,'Service Unavailable',
    {success:false,error:'workflow_engine_disabled',message:'当前运行环境未启用流程引擎，流程管理接口不可用',
      path:wildcard?'/process/health':'/process'});
  add('test', ["pm.test('工作流禁用回退返回预期状态', () => { pm.response.to.have.status(503); const body = pm.response.json(); pm.expect(body.success).to.eql(false); pm.expect(body.error).to.eql('workflow_engine_disabled'); });"]);
}

function workflowRuntimeContract(route,item,add) {
  if (!route.controller.endsWith('.ProcessController')) return;
  const key = route.method + ' ' + route.path;
  const instanceId = 'example-instance', taskId = 'example-task', definitionId = 'example_process:1:example';
  const commandId = '00000000-0000-4000-8000-000000000097';
  const scope = {subjectId:'42',scopeType:'TENANT',scopeId:'3'};
  const preview = {instanceId,definitionId,engineRevision:'4',requestRevision:null,...scope,
    authorityStamp:'a'.repeat(64),authorityUntil:'2026-12-02T12:02:00Z',businessStatus:null};
  const cancel = {commandId,expectedDefinitionId:definitionId,expectedEngineRevision:'4',expectedRequestRevision:null,
    expectedAuthorityStamp:preview.authorityStamp,reason:'演示取消'};
  const page = content => ({content,totalElements:String(content.length),number:0,size:20});
  const contract = {
    'GET /process/engine/info': ['无路径或查询参数，无请求体。使用有工作流引擎读取权限的会话。engine 是引擎标识，version 是运行版本。',
      {engine:'camunda',version:'7.24.0'}],
    'GET /process/health': ['无路径或查询参数，无请求体。工作流控制器可用时返回 status、message 和 Unix 毫秒时间戳 timestamp。',
      {status:'UP',message:'流程引擎运行正常',timestamp:1796169600000}],
    'GET /process/instances': ['Query 可选 instanceId、processKey、state。page 从 0 开始，size 默认 20。content[].id 用于实例操作。allowedActions 用于展示。',
      page([{id:instanceId,processDefinitionId:definitionId,processKey:'example_process',processDefinitionName:'演示流程',
        recordTenantId:'3',suspended:false,state:'ACTIVE',allowedActions:[]}])],
    'GET /process/tasks': ['Query 可选 name、processInstanceId、assignee、status（assigned 或 unassigned）。page 从 0 开始，size 默认 20。查询本人已指派待办时使用当前登录人的 assignee 和 status=assigned，已启用指派授权的流程返回本人被直接指派的有效任务，以及当前平台角色有资格办理的共享候选任务。content[].id 为任务 ID。',
      page([{id:taskId,name:'演示任务',assignee:'',createTime:'',dueDate:'',priority:50,processInstanceId:instanceId,recordTenantId:'3',allowedActions:[]}])],
    'POST /process/task/{taskId}/claim': ['Path taskId 取任务列表，无请求体。领取后重新查询任务。',{success:true,message:'任务已领取'}],
    'POST /process/task/{taskId}/complete': ['Path taskId 取当前由本人办理的任务。对已启用指派授权的流程，直接指派和共享候选任务无需单独领取。办理时复核指派或候选角色，并在同一事务中完成任务。Body 直接发送该任务的 variables 对象，字段由流程定义决定。无流程变量时可用空对象。完成后重新查询任务。可核实办理资格的用户再次办理已结束待办时，返回 HTTP 409 和 WORKFLOW_TASK_ENDED；无权办理返回 403。导出测试单据审批使用 result=APPROVE 或 RETURN（即 DemoUsageDocument.Transition 枚举名，旧值 approved/rejected 已不再接受），批准可填写 comment，退回必须填写 comment（去除首尾空白后不超过 500 字符），意见写入单据流转历史。',{success:true,message:'任务完成'},{}],
    'GET /process/history/instances': ['Query 可选 processInstanceId、processKey、ended；page 从 0 开始，size 默认 20。响应 content 为历史实例摘要。',page([])],
    'GET /process/history/tasks': ['Query processInstanceId 必填，取实例或历史实例列表的 id。ended 可选，page 从 0 开始，size 默认 20。',page([])],
    'GET /process/instance/{instanceId}/cancellation-preview': ['Path instanceId 取待取消实例。返回 definitionId、engineRevision、requestRevision、authorityStamp 和 authorityUntil，提交取消前需检查此预览。',preview],
    'DELETE /process/instance/{instanceId}': ['Path 使用预览时的 instanceId。Body 带 commandId（新操作 UUID）、reason（非空，最多 512 字符）、expectedDefinitionId、expectedEngineRevision、expectedAuthorityStamp。后三项分别取预览的 definitionId、engineRevision、authorityStamp。有业务请求修订号时原样传 expectedRequestRevision，否则传 null 或省略。重试同一次操作沿用 commandId。',
      {commandId,instanceId,definitionId,requestId:null,requestRevision:null,...scope,cause:'USER_CANCEL',businessStatus:null,completedAt:'2026-12-02T12:01:00Z'},cancel],
  }[key];
  if (!contract) return;
  const [notes,body,input] = contract;
  const request = item.request;
  const taskWrite = route.method === 'POST';
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用同源会话。'
    + (route.method === 'GET' ? '' : '提交需同一会话的 CSRF。')
    + (taskWrite ? '前端通过 X-Idempotency-Key 提交，重试同一操作时复用键。' : '') + '示例使用虚构数据。';
  if (taskWrite) request.header.push({...pair('X-Idempotency-Key',variable('workflowTaskCommandKey')),description:'同一次提交重试沿用该键'});
  if (input === cancel) request.body.raw = JSON.stringify({...cancel,commandId:variable('workflowCancelCommandId'),
    expectedDefinitionId:variable('cancelDefinitionId'),expectedEngineRevision:variable('cancelEngineRevision'),
    expectedAuthorityStamp:variable('cancelAuthorityStamp')},null,2);
  else if (input) request.body.raw = JSON.stringify(input,null,2);
  saveExample(route,item,'工作流操作成功（虚构示例）',200,'OK',body,input);
  if (taskWrite) saveExample(route,item,'任务状态不支持提交',400,'Bad Request',{success:false,error:'示例：任务已结束'},input);
  for (const example of item.response) for (const param of example.originalRequest.url.variable) param.value = param.key === 'taskId' ? taskId : instanceId;
  if (key === 'GET /process/history/tasks') {
    const url = item.response.at(-1).originalRequest.url;
    url.query.find(q => q.key === 'processInstanceId').value = instanceId;
    url.raw = url.raw.split('?')[0] + '?' + url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value).join('&');
  }
  const check = body.content ? 'pm.expect(body.content).to.be.an("array");'
    : taskWrite ? 'pm.expect(body.success).to.eql(true);'
    : 'pm.expect(body.instanceId).to.be.a("string"); pm.expect(body.definitionId).to.be.a("string");';
  add('test',['pm.test("工作流操作响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function workflowModelContract(route,item,add) {
  if (!route.controller.endsWith('.ProcessModelController')) return;
  const key = route.method + ' ' + route.path;
  const id = '51', modelKey = 'example_process', name = '演示流程模型';
  const create = {modelKey,name,description:'演示',version:1,bpmnXml:exampleBpmnXml};
  const update = {name,description:'演示修订',bpmnXml:exampleBpmnXml,lockVersion:'0'};
  const summary = {id,modelKey,name,description:'演示',scopeType:'TENANT',recordTenantId:'3',status:'DRAFT',
    runtimeState:'NOT_DEPLOYED',version:1,validationStatus:'NOT_VALIDATED',lockVersion:'0',allowedActions:[]};
  const detail = {...summary,bpmnXml:exampleBpmnXml};
  const page = entry => ({content:[entry],totalElements:'1',number:0,size:20});
  const list = 'Query 可选 name（最多 200 字符）、modelKey（最多 128 字符）、page（0–10000，默认 0）和 size（1–100，默认 20）。读取当前作用域内可见模型。';
  const contract = {
    'GET /process/models': [200,list + ' content[].id 用于读取明细，列表不含 BPMN XML。',page(summary)],
    'GET /process/models/groups': [200,list + ' result.content 按 modelKey 分组；需要单组版本时按 modelKey 查询模型列表。',
      page({modelKey,name,scopeType:'TENANT',recordTenantId:'3',latestVersion:1,latestDesignVersion:1,latestStatus:'DRAFT',
        currentRuntimeVersion:null,currentDeploymentId:null,hasUndeployedChanges:true,versionCount:'1',latestModel:summary,versions:[]})],
    'GET /process/models/{id}': [200,'Path id 取模型列表或创建结果。响应 bpmnXml、svg 用于设计器，lockVersion 用于下一次保存。',detail],
    'POST /process/models': [200,'Body 提交 BPMN XML 字符串 bpmnXml，可带 modelKey、name、description、version（正整数）及 svg。返回保存后的模型及 id。',detail,create],
    'PUT /process/models/{id}': [200,'Path id 取所编辑模型。Body 提交 bpmnXml 和当前 lockVersion，可带 name、description、svg。前端原样传回读取的 lockVersion；保存后使用响应中的新修订值。',{...detail,description:update.description,lockVersion:'1'},update],
    'POST /process/models/{id}/validate': [200,'Path id 取已保存模型，无请求体。使用 valid、validationStatus 和 warnings 展示校验结果。',
      {id,valid:true,message:'校验通过',warnings:[],validationStatus:'PASSED'}],
    'POST /process/models/{id}/deploy': [200,'Path id 取准备发布的模型，无请求体。响应 deploymentId 和 processDefinitionKey 用于回读部署信息。',
      {id,deploymentId:'example-deployment',processDefinitionKey:modelKey,status:'DEPLOYED',message:'部署成功'}],
    'DELETE /process/models/{id}': [204,'Path id 取所选模型，无请求体。成功后重新读取列表。'],
  }[key];
  if (!contract) return;
  const [status,notes,body,input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + '\n\n使用获准的同源会话。'
    + (route.method === 'GET' ? '' : '提交须携带本会话 CSRF。') + '示例数据为虚构。';
  if (input) {
    const template = {...input};
    if (key.startsWith('PUT ')) template.lockVersion = variable('processModelLockVersion');
    request.body.raw = JSON.stringify(template,null,2);
  }
  saveExample(route,item,'流程模型操作成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const assertion = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : body.content ? 'pm.expect(pm.response.json().content).to.be.an("array");'
    : Object.hasOwn(body,'valid') ? 'pm.expect(pm.response.json().valid).to.be.a("boolean");'
    : 'pm.expect(pm.response.json().id).to.be.a("string");';
  add('test',['pm.test("流程模型响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + assertion + ' });']);
}

function workflowStartContract(route,item,add) {
  if (route.method !== 'POST' || route.path !== '/process/start' || !route.controller.endsWith('.ProcessController')) return;
  const request = item.request;
  const processKey = 'platform_config_change';
  const definitionId = processKey + ':1:example';
  const confirmationId = '00000000-0000-4000-8000-000000000099';
  const configKey = 'workflow.business.maxSubmittedInputBytes';
  const input = {requestId:'00000000-0000-4000-8000-000000000098',requestTitle:'演示配置申请',
    requestReason:'演示预检与确认',configKey,changeType:'UPDATE',rollbackPlan:'恢复此前发布版本',
    assetKey:configKey,assetName:'工作流输入上限',expectedRevision:'4',assetVersion:'5',assetPayload:{value:16384}};
  const started = {success:true,instanceId:'example-instance',message:'流程实例启动成功'};
  const prepared = {success:true,prepared:{confirmationId,processDefinitionId:definitionId,inputHash:'a'.repeat(64),
    scopeType:'PLATFORM',recordTenantId:null,preview:input}};
  const query = (target,values) => {
    for (const field of target.url.query) if (Object.hasOwn(values,field.key)) field.value = values[field.key];
    target.url.raw = target.url.raw.split('?')[0] + '?' + target.url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value).join('&');
  };
  query(request,{processKey:variable('workflowStartKey'),expectedDefinitionId:variable('workflowStartDefinitionId'),phase:'COMMIT'});
  request.description += '\n\n前端调用契约：Query 的 processKey、expectedDefinitionId 取同一条流程定义的 key、id，phase 为 PREPARE 或 COMMIT。'
    + '已登记业务流程先用 PREPARE，Body 直接传对应业务输入对象，包含申请编号、标题、理由及流程专属字段。预检返回 prepared，并记录待确认申请。'
    + '随后保持同一会话、活动作用域和流程定义，用 COMMIT，只传 prepared.confirmationId。修改申请字段时须创建新的申请并重新预检。普通流程直接 COMMIT，Body 为流程变量对象。'
    + '\n\n使用同源会话及其 CSRF。请求默认展示业务确认提交模板。单独点击 Send 时，将预检响应的 prepared.confirmationId 填入本地 workflowStartConfirmationId，然后用 COMMIT 发送。另存有业务预检和普通启动示例。示例版本、修订及标识为虚构值。';
  request.body.raw = JSON.stringify({confirmationId:variable('workflowStartConfirmationId')},null,2);
  for (const [name, phase, key, id, body, payload] of [
    ['业务预检（虚构配置申请）','PREPARE',processKey,definitionId,prepared,input],
    ['业务确认启动（虚构示例）','COMMIT',processKey,definitionId,started,{confirmationId}],
    ['普通流程启动（虚构示例）','COMMIT','example_process','example_process:1:example',started,{}],
  ]) {
    saveExample(route,item,name,200,'OK',body,payload);
    query(item.response.at(-1).originalRequest,{processKey:key,expectedDefinitionId:id,phase});
  }
  add('test',['pm.test("流程启动阶段响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.success).to.eql(true); const phase = pm.request.url.query.get("phase"); if (phase === "PREPARE") { pm.expect(body.prepared.confirmationId).to.match(/^[0-9a-f-]{36}$/); pm.expect(body.prepared.inputHash).to.match(/^[0-9a-f]{64}$/); pm.variables.set("workflowStartConfirmationId",body.prepared.confirmationId); } else { pm.expect(body.instanceId).to.be.a("string").and.not.empty; } });']);
}

function workflowAccessSnapshotContract(route,item,add) {
  const match = route.path.match(/^\/sys\/(roles|permissions)\/\{id\}\/workflow-snapshot$/);
  if (route.method !== 'GET' || !match) return;
  const role = match[1] === 'roles';
  const id = role ? '7' : '19';
  const response = role ? {roleId:id,expectedRevision:'4',expectedBindingsSha256:'a'.repeat(64),
    roleDefinition:{code:'example_role',name:'演示角色',description:null,enabled:true,builtin:false,riskLevel:'NORMAL',approvalMode:'NONE'},
    bindings:[{permissionId:'19',expectedPermissionRevision:'3',expectedConditionRevision:'2',expectedBindingGeneration:'1',conditionDocument:'{"kind":"constant","value":false}'}]}
    : {permissionId:id,expectedRevision:'3',permissionDefinition:{action:'example:record:read',name:'读取演示记录',moduleCode:'example',actionCode:'read',permissionType:'API',description:null,enabled:true,builtin:false}};
  item.request.description += '\n\n前端调用契约：Path id 为正十进制字符串，取待申请变更的平台' + (role ? '角色' : '权限')
    + '标识。无 Query 或 Body。使用获准的平台会话。读取响应后，前端将标识、expectedRevision 和定义字段带入该业务申请。'
    + (role ? ' expectedBindingsSha256 随角色申请提交。bindings 用于展示当前关系；变更通过 addPermissionGrants 和 removePermissionGrants 提交。' : '')
    + '\n\n示例数据为虚构值。';
  saveExample(route,item,'读取工作流目标快照（虚构示例）',200,'OK',response);
  item.response.at(-1).originalRequest.url.variable[0].value = id;
  const expected = role ? 'roleId' : 'permissionId';
  const check = role ? 'pm.expect(body.bindings).to.be.an("array"); pm.expect(body.expectedBindingsSha256).to.match(/^[0-9a-f]{64}$/);'
    : 'pm.expect(body.permissionDefinition).to.be.an("object");';
  add('test',['pm.test("工作流授权快照符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.' + expected + ').to.match(/^[1-9][0-9]*$/); pm.expect(body.expectedRevision).to.be.a("string"); ' + check + ' });']);
}

function executionHandlerControlContract(route,item,add) {
  if (route.path !== '/scheduling/execution-log/{instanceId}/control') return;
  const read = route.method === 'GET';
  const request = item.request;
  const command = {commandId:'00000000-0000-4000-8000-000000000121',action:'PAUSE',expectedVersion:'4',reason:'演示暂停'};
  const dispose = {...command,action:'DISCARD_RESULT',resultDisposition:'DISCARD_AND_ISOLATE',expectedAttempt:'1',
    expectedExecutionEpoch:'3',expectedReconcileRevision:'2',expectedResultDigest:'a'.repeat(64),reason:'演示处置结果'};
  const body = {enabled:true,supported:true,version:read ? '4' : '5',phase:read ? 'NONE' : 'REQUESTED',executionEpoch:'3',
    attemptNo:1,executionPhase:'RUNNING',localExited:false,blockedReason:'',allowedActions:read ? ['PAUSE','TERMINATE'] : [],
    reconciliation:null,pendingResult:null,capabilities:{protocolVersion:1,pauseMode:'CHECKPOINT_EXIT',checkpointResumable:true,
      checkpointSchemaVersion:'1',terminationMode:'COOPERATIVE_CANCEL',confirmationMode:'QUERY',checkpointPortable:false}};
  const notes = read ? '无 Query 或 Body。version 是后续控制命令使用的修订号。allowedActions、capabilities、pendingResult 用于判断页面可展示的动作。'
    : '普通控制 Body 只传 commandId、action、expectedVersion、reason。action 为 PAUSE、RESUME 或 TERMINATE，reason 必填且不超过 512 字符。expectedVersion 来自同一实例最新状态；202 表示命令已受理。'
      + ' 若 pendingResult 允许处置，另有 DISCARD_RESULT 示例。expectedAttempt 和 expectedExecutionEpoch 取 attemptNo、executionEpoch，expectedReconcileRevision 和 expectedResultDigest 取 pendingResult。快照字段以字符串提交，resultDisposition 为 DISCARD_AND_ISOLATE。处置成功返回 200。';
  request.description += '\n\n前端调用契约：Path instanceId 取执行日志列表的实例 ID。' + notes
    + ' 使用获准的同源会话。' + (read ? '' : '提交须携带会话 CSRF。同一次操作重试复用 UUID。') + '保存示例为虚构值。';
  if (!read) request.body.raw = JSON.stringify({...command,commandId:variable('executionControlCommandId'),expectedVersion:variable('executionControlVersion')},null,2);
  saveExample(route,item,read ? '控制状态（虚构示例）' : '暂停请求已受理（虚构示例）',read ? 200 : 202,read ? 'OK' : 'Accepted',body,read ? undefined : command);
  if (!read) {
    saveExample(route,item,'待确认结果已处置（虚构示例）',200,'OK',{...body,phase:'NONE',allowedActions:[]},dispose);
    saveExample(route,item,'控制命令字段不合法',400,'Bad Request',{error:'INVALID_NATIVE_CONTROL_COMMAND'},{});
  }
  for (const example of item.response) example.originalRequest.url.variable[0].value = '83';
  const status = read ? '200' : '(JSON.parse(pm.request.body.raw).action === "DISCARD_RESULT" ? 200 : 202)';
  add('test',['pm.test("执行控制响应符合契约", () => { pm.response.to.have.status(' + status + '); const body = pm.response.json(); pm.expect(body.version).to.be.a("string"); pm.expect(body.allowedActions).to.be.an("array"); pm.expect(body.capabilities).to.be.an("object"); });']);
}

function schedulingAuditContract(route,item,add) {
  const match = route.path.match(/^\/(sys|platform)\/scheduling\/audits(\/\{id\})?$/);
  if (route.method !== 'GET' || !match) return;
  const platform = match[1] === 'platform';
  const detail = Boolean(match[2]);
  const record = {id:'91',recordTenantId:platform ? null : '3',objectType:'TASK',objectId:'86',action:'UPDATE',performedBy:'42',createdAt:'2026-12-02T12:00:00'};
  const result = detail ? {record,detail:null} : {content:[record],totalElements:'1',number:0,size:10};
  const notes = detail ? 'Path id 取审计列表中的记录 ID。无 Query 或 Body。响应 record 为原记录摘要，detail 为字符串或 null。'
    : 'Query 可选 objectType、action；page 从 0 开始，size 默认 10、范围 1–200，page × size 不超过 100000。content[].id 用于详情。totalElements 是十进制字符串。';
  item.request.description += '\n\n前端调用契约：' + notes + ' 使用获准的' + (platform ? '平台' : '租户') + '会话。'
    + (platform ? '平台记录的 recordTenantId 为 null。' : 'recordTenantId 取当前租户，不能通过查询参数覆盖。') + '示例使用虚构数据。';
  saveExample(route,item,'调度审计查询成功（虚构示例）',200,'OK',result);
  if (detail) item.response.at(-1).originalRequest.url.variable[0].value = record.id;
  const check = (detail ? 'pm.expect(body.detail === null || typeof body.detail === "string").to.eql(true); const records = [body.record];'
    : 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/); const records = body.content;')
    + ' for (const row of records) { pm.expect(row.id).to.match(/^[1-9][0-9]*$/); pm.expect(row.objectType).to.be.a("string"); pm.expect(row.recordTenantId, "recordTenantId").to.'
    + (platform ? 'eql(null);' : 'match(/^[1-9][0-9]*$/);') + ' }';
  add('test',['pm.test("调度审计响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingInfrastructureContract(route,item,add) {
  const cluster = route.path === '/platform/scheduling/cluster';
  const executor = ['/platform/scheduling/executors','/sys/scheduling/executors'].includes(route.path);
  if (route.method !== 'GET' || (!cluster && !executor)) return;
  const body = cluster ? {observedAt:'2026-12-02 12:00:00.000',schedulerNodes:[],workerNodes:[],runtimeNodes:[],
    platformBacklog:{dueSchedules:'0',oldestDueSeconds:'0',pendingExecutions:'0'},failureAlerts:[],blockedAlerts:[],
    workerHeartbeatTimeoutSeconds:60,notificationMode:'DASHBOARD_ONLY',legacyTaskPolicyCount:'0'} : [];
  const scope = route.path.startsWith('/platform/') ? '平台' : '租户';
  item.request.description += '\n\n前端调用契约：使用获准的' + scope + '活动作用域和同源会话。无 Path、Query 或 Body。'
    + (cluster ? ' observedAt 为采样时间，schedulerNodes、workerNodes、runtimeNodes 为节点列表。platformBacklog 表示平台任务积压，failureAlerts 和 blockedAlerts 用于仪表盘告警。'
      : ' 返回当前作用域可见的执行器数组。每条包含 id、mode、resultMode、queryable、cancellable，空数组表示当前没有可选择的执行器。');
  saveExample(route,item,cluster ? '集群采样为空（虚构示例）' : '没有可见执行器',200,'OK',body);
  const check = cluster ? 'pm.expect(body.observedAt).to.be.a("string"); for (const field of ["schedulerNodes","workerNodes","runtimeNodes","failureAlerts","blockedAlerts"]) pm.expect(body[field],field).to.be.an("array"); pm.expect(body.platformBacklog).to.be.an("object");'
    : 'pm.expect(body).to.be.an("array"); for (const row of body) { for (const field of ["id","mode","resultMode"]) pm.expect(row[field],field).to.be.a("string"); for (const field of ["queryable","cancellable"]) pm.expect(row[field],field).to.be.a("boolean"); }';
  add('test',['pm.test("调度查询响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingRunControlContract(route,item,add) {
  const match = route.path.match(/^(\/platform)?\/scheduling\/chain\/\{chainId\}\/run\/\{runId\}\/(control(?:\/(?:pause|resume))?|stop|retry|node\/\{nodeId\}\/(?:trigger|retry|pause|resume))$/);
  if (!match) return;
  const operation = match[2];
  const control = operation.startsWith('control');
  const node = operation.startsWith('node/');
  const read = route.method === 'GET';
  const status = read || !control ? 200 : 202;
  const commandId = '00000000-0000-4000-8000-000000000111';
  const input = read ? undefined : control ? {commandId,expectedVersion:'4',reason:'演示运行控制'}
    : {commandId,expectedRunRevision:'4',...(node ? {instanceId:'83',expectedInstanceRevision:'2'} : {})};
  const body = control ? {version:read ? '4' : '5',phase:read ? 'NONE' : operation.endsWith('/pause') ? 'PAUSING' : 'RESUMED',
    inheritedPause:false,activeExecutions:'1',runStatus:'RUNNING'}
    : {id:node ? '83' : '82',revision:'5',kind:node ? 'task-instance' : 'chain-run'};
  const request = item.request;
  const notes = control ? (read ? '读取运行控制状态，version 用于下次操作的 expectedVersion。'
    : 'Body 只传 commandId、expectedVersion、reason，均为字符串。expectedVersion 取同一路径的控制状态。202 表示命令已受理，暂停可能仍在排空执行中，请重新读取控制状态。')
    : 'Body 提交 commandId 和 expectedRunRevision，后者取运行详情 revision。'
      + (node ? ' nodeId 取该运行固定版本的节点，instanceId 与 expectedInstanceRevision 分别取当前节点尝试的 id 和 commandRevision。': '');
  request.description += '\n\n前端调用契约：Path chainId、runId 取调度链和运行记录。' + notes
    + ' 使用获准的' + (match[1] ? '平台' : '租户') + '活动作用域。'
    + (read ? '无请求体。' : '使用同源会话及其 CSRF。修订号为字符串。同一次命令重试复用 UUID，不改变请求内容。')
    + '\n\n示例 ID 和修订号为虚构值。';
  if (input) request.body = {mode:'raw',options:{raw:{language:'json'}},raw:JSON.stringify(Object.fromEntries(
    Object.entries(input).map(([key,value]) => [key,key === 'reason' ? value : variable('scheduling' + key[0].toUpperCase() + key.slice(1))]
  )),null,2)};
  if (input && !request.header.some(h => h.key.toLowerCase() === 'content-type')) request.header.push(pair('Content-Type','application/json'));
  saveExample(route,item,'运行控制成功（虚构示例）',status,status === 202 ? 'Accepted' : 'OK',body,input);
  for (const parameter of item.response.at(-1).originalRequest.url.variable) parameter.value = {chainId:'81',runId:'82',nodeId:'84'}[parameter.key];
  const fields = control ? ['version','phase','runStatus'] : ['id','revision','kind'];
  add('test',['pm.test("运行控制响应符合契约", () => { pm.response.to.have.status(' + status + '); const body = pm.response.json(); for (const field of ' + JSON.stringify(fields) + ') pm.expect(body[field],field).to.be.a("string"); });']);
}

function schedulingTriggerContract(route,item,add) {
  const task = route.path === '/scheduling/task/{id}/trigger';
  const chain = route.path === '/scheduling/chain/{chainId}/trigger';
  const versions = /^\/(sys|platform)\/scheduling\/chains\/\{chainId\}\/versions$/.test(route.path);
  if (!(versions && route.method === 'GET' || (task || chain) && route.method === 'POST')) return;
  const version = {id:'85',revision:'5',publishedBodyRevision:'3',chainId:'81',chainRevision:'4',versionNo:'1',status:'ACTIVE',activatedAt:'2026-12-02T12:00:00'};
  const request = item.request;
  let input, body, notes;
  if (versions) {
    notes = 'Path chainId 取所选链。Query page 从 0 开始，size 默认 10，前端选择已发布版本时传 200。content 包含版本 id、revision、status、activatedAt、publishedBodyRevision；只有唯一 ACTIVE 且有 activatedAt 的版本可用于触发。';
    body = {content:[version],totalElements:'1',number:0,size:200};
    request.url.query.find(q => q.key === 'size').value = '200';
    request.url.raw = request.url.raw.replace(/([?&]size=)10(?=&|$)/,(_,prefix) => prefix + '200');
  } else {
    const commandId = '00000000-0000-4000-8000-000000000112';
    input = task ? {commandId,expectedTaskRevision:'4'}
      : {commandId,expectedRootRevision:'4',versionId:version.id,expectedPublishedBodyRevision:version.publishedBodyRevision};
    body = {id:task ? '83' : '82',revision:'0',kind:task ? 'task-instance' : 'chain-run'};
    notes = task ? 'Path id 取任务详情。Body 的 expectedTaskRevision 取详情 revision。响应 id 为任务实例 ID。'
      : 'Path chainId 取链详情。Body 的 expectedRootRevision 取链详情 revision，versionId 和 expectedPublishedBodyRevision 取唯一已发布激活版本的 id、publishedBodyRevision。响应 id 为链运行 ID。';
    notes += ' Body 还需 commandId（新操作 UUID），字段均为字符串。相同命令重试复用 UUID。使用同一会话 CSRF。';
    request.body = {mode:'raw',options:{raw:{language:'json'}},raw:JSON.stringify(Object.fromEntries(Object.keys(input).map(key => [key,variable('trigger' + key[0].toUpperCase() + key.slice(1))])),null,2)};
  }
  request.description += '\n\n前端调用契约：' + notes + ' 示例标识与修订号为虚构值。';
  saveExample(route,item,'调度请求成功（虚构示例）',200,'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = task ? '86' : '81';
  const check = versions ? 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'
    : 'pm.expect(body.id).to.match(/^[1-9][0-9]*$/); pm.expect(body.revision).to.be.a("string"); pm.expect(body.kind).to.eql(' + JSON.stringify(body.kind) + ');';
  add('test',['pm.test("调度触发响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingTaskTypeContract(route,item,add) {
  const path = route.path.match(/^\/(sys|platform)\/scheduling\/task-types(\/\{id\})?$/);
  if (!path) return;
  const read = route.method === 'GET', create = route.method === 'POST', remove = route.method === 'DELETE';
  const id = '87';
  const fields = {code:'example_type',name:'演示任务类型',executor:'example-executor',enabled:true,defaultTimeoutSec:60,defaultMaxRetry:0};
  const details = {description:null,paramSchema:'{"type":"object"}'};
  const record = {...fields,id,revision:'4',recordTenantId:path[1] === 'sys' ? '3' : null,createdBy:'42',createdAt:'2026-12-02T12:00:00',updatedAt:'2026-12-02T12:00:00'};
  const body = read ? (path[2] ? {record,...details} : {content:[record],totalElements:'1',number:0,size:10})
    : {id,revision:create ? '0' : '5'};
  const input = read ? undefined : {commandId:'00000000-0000-4000-8000-000000000117',
    ...(!create ? {expectedRevision:record.revision} : {}),...(!remove ? {...fields,...details} : {})};
  const notes = read ? (path[2] ? '无 Query 或 Body。record.revision 用于后续写入，description 与 paramSchema 在外层返回。'
    : 'Query 可选 code、name；page 从 0 开始，size 默认 10。content[].id 用于详情。')
    : 'Body commandId 为本次操作 UUID，重试时复用。' + (create ? '' : 'expectedRevision 取详情 record.revision，保留字符串。')
      + (remove ? '删除仅传命令 ID 和修订号。' : 'code、name、executor、enabled、defaultTimeoutSec、defaultMaxRetry、description、paramSchema 在 Body 顶层。executor 取同作用域执行器选项 id；paramSchema 为 JSON 对象字符串或 null。');
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (path[2] ? 'Path id 取任务类型目录中的 ID。' : '') + notes
    + ' 使用获准的' + (path[1] === 'sys' ? '租户' : '平台') + '活动作用域。' + (read ? '' : '提交需同一会话 CSRF。') + '示例数据为虚构。';
  if (input) request.body.raw = JSON.stringify({...input,commandId:variable('taskTypeCommandId'),
    ...(!create ? {expectedRevision:variable('taskTypeRevision')} : {}),
    ...(!remove ? {code:variable('taskTypeCode'),name:variable('taskTypeName'),executor:variable('taskExecutorId')} : {})},null,2);
  saveExample(route,item,'任务类型操作成功（虚构示例）',200,'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const check = body.content ? 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'
    : 'const record = body.record || body; pm.expect(record.id).to.be.a("string"); pm.expect(record.revision).to.be.a("string");';
  add('test',['pm.test("任务类型响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingTaskDirectoryContract(route,item,add) {
  const path = route.path.match(/^\/(sys|platform)\/scheduling\/tasks(\/\{id\})?$/);
  if (!path) return;
  const read = route.method === 'GET', create = route.method === 'POST', remove = route.method === 'DELETE';
  const id = '86';
  const definition = {code:'example_task',name:'演示任务',description:null,executor:'example-executor',owner:null,
    params:'{}',paramSchema:null,timeoutSec:60,maxRetry:0,retryPolicy:null,blockStrategy:'WAIT',routeStrategy:'FIRST',enabled:true,
    scheduleType:'NONE',autoScheduleEnabled:false,scheduleConfig:'',scheduleTimezone:'UTC',misfireStrategy:'DO_NOTHING',executionAuthorityUntil:null};
  const {description,params,paramSchema,retryPolicy,...columns} = definition;
  const record = {...columns,id,revision:'4',recordTenantId:path[1] === 'sys' ? '3' : null,typeId:null,createdBy:'42',concurrencyPolicy:'SINGLETON'};
  const body = read ? (path[2] ? {record,description,params,paramSchema,retryPolicy} : {content:[record],totalElements:'1',number:0,size:10})
    : {id,revision:create ? '0' : '5'};
  const input = read ? undefined : {commandId:'00000000-0000-4000-8000-000000000116',
    ...(!create ? {expectedRevision:record.revision} : {}),...(!remove ? {definition} : {})};
  let notes = read ? (path[2] ? '无 Query 或 Body。record.revision 用于后续写入，description、params、paramSchema、retryPolicy 在外层返回。'
    : 'Query 可选 typeId、code、name；page 从 0 开始，size 默认 10。返回 content 和分页字段，content[].id 用于详情。')
    : 'Body 提交本次操作的 commandId（UUID），重试时复用。' + (create ? '' : 'expectedRevision 取详情 record.revision，保留字符串。')
      + (remove ? '删除只传命令 ID 和修订号。' : 'definition 是完整任务定义。executor 取同作用域执行器选项 id。params、paramSchema、retryPolicy 按示例传 JSON 对象字符串或契约允许的 null。timeoutSec 为 0–86400，maxRetry 为 0–100。NONE 模式下关闭自动调度，scheduleConfig 为空字符串，executionAuthorityUntil 为 null；开启自动调度时必须给出 UTC 截止时间。');
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (path[2] ? 'Path id 取任务定义列表中的 ID。' : '') + notes
    + ' 使用获准的' + (path[1] === 'sys' ? '租户' : '平台') + '活动作用域。' + (read ? '' : '提交需同一会话 CSRF。') + '示例数据为虚构。';
  if (input) request.body.raw = JSON.stringify({...input,commandId:variable('taskCommandId'),
    ...(!create ? {expectedRevision:variable('taskRevision')} : {}),
    ...(!remove ? {definition:{...definition,code:variable('taskCode'),name:variable('taskName'),executor:variable('taskExecutorId')}} : {})},null,2);
  saveExample(route,item,'调度任务操作成功（虚构示例）',200,'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const check = body.content ? 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'
    : 'const record = body.record || body; pm.expect(record.id).to.be.a("string"); pm.expect(record.revision).to.be.a("string");';
  add('test',['pm.test("调度任务响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingChainDirectoryContract(route,item,add) {
  const path = route.path.match(/^\/(sys|platform)\/scheduling\/chains(\/\{id\})?$/);
  if (!path) return;
  const read = route.method === 'GET';
  const create = route.method === 'POST';
  const remove = route.method === 'DELETE';
  const id = '81';
  const definition = {code:'example_chain',name:'演示调度链',description:null,enabled:true,cronExpression:null,
    cronTimezone:'UTC',fixedRateSeconds:null,executionStrategy:'NEW',misfireStrategy:'DO_NOTHING',failureScheduleStrategy:'STOP',
    chainParams:'{}',parameterStrategy:'MERGE',batchDateOffset:0,executionAuthorityUntil:null};
  const {description,chainParams,...listFields} = definition;
  const record = {...listFields,id,revision:'4',recordTenantId:path[1] === 'sys' ? '3' : null,createdBy:'42',
    currentVersionId:null,currentVersionNo:null,draftVersionNo:null,publicationStatus:'UNPUBLISHED'};
  const body = read ? (path[2] ? {record,description,chainParams} : {content:[record],totalElements:'1',number:0,size:10})
    : {id,revision:create ? '0' : '5'};
  const input = read ? undefined : {commandId:'00000000-0000-4000-8000-000000000115',
    ...(!create ? {expectedRevision:record.revision} : {}),...(!remove ? {definition} : {})};
  const notes = read ? (path[2] ? '无 Query 或 Body。响应 record.revision 用于更新或删除，description 和 chainParams 在外层返回。'
    : 'Query 可传 code、name；page 从 0 开始，size 默认 10。content[].id 用于详情，totalElements 为十进制字符串。')
    : 'Body 提交 commandId（新操作 UUID），同一命令重试时复用。' + (create ? '' : 'expectedRevision 取详情 record.revision，保留字符串。')
      + (remove ? '删除不提交 definition。' : 'definition 传完整定义，包括编码、名称、开关、调度策略和参数。chainParams 为 JSON 对象字符串。cronExpression 和 fixedRateSeconds 互斥；手动链两者均为 null。启用自动调度时还须传 UTC executionAuthorityUntil，手动链该字段为 null。');
  const request = item.request;
  request.description += '\n\n前端调用契约：' + (path[2] ? 'Path id 为链列表的记录 ID。' : '') + notes
    + ' 使用获准的' + (path[1] === 'sys' ? '租户' : '平台') + '活动作用域。' + (read ? '' : '提交需同一会话 CSRF。') + '示例数据为虚构。';
  if (input) request.body.raw = JSON.stringify({...input,commandId:variable('chainCommandId'),
    ...(!create ? {expectedRevision:variable('chainRootRevision')} : {}),
    ...(!remove ? {definition:{...definition,code:variable('chainCode'),name:variable('chainName')}} : {})},null,2);
  saveExample(route,item,'调度链操作成功（虚构示例）',200,'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const check = body.content ? 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'
    : 'const row = body.record || body; pm.expect(row.id).to.be.a("string"); pm.expect(row.revision).to.be.a("string");';
  add('test',['pm.test("调度链响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function schedulingVersionWriteContract(route,item,add) {
  if (!route.controller.endsWith('.SchedulingChainVersionCommandController')) return;
  const suffix = route.path.split('/versions')[1];
  const verb = suffix.endsWith('/publish') ? 'publish' : suffix.endsWith('/archive') ? 'archive'
    : route.method === 'DELETE' ? 'delete' : route.method === 'PUT' ? 'update' : 'create';
  const graph = {definition:{editor:'diagram-js',controlFlow:{version:1,start:{x:0,y:0},end:{x:250,y:0},edges:[
    {fromNodeCode:'__chain_start__',toNodeCode:'example_task'},{fromNodeCode:'example_task',toNodeCode:'__chain_end__'}
  ]}},nodes:[{nodeCode:'example_task',nodeType:'TASK',taskId:'86',childVersionId:null,name:'演示任务',overrideParams:null,
    timeoutSec:null,maxRetry:null,parallelGroup:null,meta:null,controlConfig:null}],edges:[]};
  const input = {commandId:'00000000-0000-4000-8000-000000000114',expectedChainRevision:'4'};
  if (verb !== 'create') input.expectedRevision = '5';
  if (['create','update','publish'].includes(verb)) input.graph = graph;
  const template = {...input,commandId:variable('chainVersionCommandId'),expectedChainRevision:variable('chainRootRevision')};
  if (input.expectedRevision) template.expectedRevision = variable('chainVersionRevision');
  if (input.graph) {
    template.graph = structuredClone(graph);
    template.graph.nodes[0].taskId = variable('chainGraphTaskId');
  }
  const request = item.request;
  request.body.raw = JSON.stringify(template,null,2);
  request.description += '\n\n前端调用契约：Path chainId、versionId 来自当前链和版本列表。Body commandId 为本次操作的 UUID，expectedChainRevision 取链修订号。'
    + (verb === 'create' ? '' : 'expectedRevision 取同一版本的 revision。')
    + (input.graph ? 'graph 包含 definition、nodes 和 edges。definition 使用 diagram-js 及 controlFlow；节点 taskId 或 childVersionId 按类型取已选任务或子链版本。发布使用完整的图。' : '本操作只提交命令及修订字段。')
    + '修订号和节点引用 ID 保留为字符串，重试同一操作复用命令 UUID。使用同源会话及其 CSRF。示例数据为虚构值。';
  const status = {publish:'ACTIVE',archive:'ARCHIVED',delete:'DELETED'}[verb] ?? 'DRAFT';
  saveExample(route,item,'链版本命令成功（虚构示例）',200,'OK',{id:'85',revision:verb === 'create' ? '0' : '6',chainRevision:'5',status},input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = param.key === 'chainId' ? '81' : '85';
  add('test',['pm.test("链版本命令响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); for (const field of ["id","revision","chainRevision"]) pm.expect(body[field],field).to.be.a("string"); pm.expect(body.status).to.eql(' + JSON.stringify(status) + '); });']);
}

function schedulingVersionViewportContract(route,item,add) {
  const match = route.path.match(/^\/(sys|platform)\/scheduling\/chains\/\{chainId\}\/versions\/\{versionId\}(\/viewport)?$/);
  if (!match || route.method !== (match[2] ? 'PUT' : 'GET')) return;
  const write = Boolean(match[2]);
  const version = {id:'85',chainId:'81',chainRevision:'4',revision:'5',publishedBodyRevision:null,versionNo:'1',
    status:'DRAFT',activatedAt:null,recordTenantId:match[1] === 'sys' ? '3' : null};
  const input = write ? {commandId:'00000000-0000-4000-8000-000000000113',expectedVersionRevision:version.revision,
    expectedViewportRevision:'0',viewport:{x:0,y:0,scale:1}} : undefined;
  const body = write ? {versionId:version.id,viewportRevision:'1'} : {record:version,
    definition:JSON.stringify({editor:'diagram-js',controlFlow:{version:1,start:{x:0,y:0},end:null,edges:[]}}),
    viewport:null,viewportRevision:'0',nodes:[],edges:[]};
  const notes = write ? 'Body 只传 commandId、expectedVersionRevision、expectedViewportRevision、viewport。两项修订号取同一版本详情的 record.revision 和 viewportRevision。命令 UUID 在同一请求重试时复用。viewport 可为 null（清除个人布局），或仅含有限数值 x、y、scale 的对象，坐标绝对值不超过 10000000，scale 为 0.01–10。保存成功后使用响应的新 viewportRevision。'
    : '无 Query 或 Body。record 是版本摘要，definition 是 JSON 字符串，nodes 和 edges 是图关系。viewport 为当前用户布局的 JSON 字符串或 null，viewportRevision 用于后续保存个人视角。';
  const request = item.request;
  request.description += '\n\n前端调用契约：Path chainId、versionId 取链详情和版本列表的 ID。' + notes
    + ' 使用获准的' + (match[1] === 'sys' ? '租户' : '平台') + '活动作用域。'
    + (write ? '保存需同源会话及其 CSRF。' : '') + '示例 ID 与修订号为虚构值。';
  if (input) request.body.raw = JSON.stringify({...input,commandId:variable('viewportCommandId'),
    expectedVersionRevision:variable('chainVersionRevision'),expectedViewportRevision:variable('chainViewportRevision')},null,2);
  saveExample(route,item,'链版本操作成功（虚构示例）',200,'OK',body,input);
  if (write) saveExample(route,item,'清除个人视角（虚构示例）',200,'OK',body,{...input,viewport:null});
  for (const example of item.response) for (const param of example.originalRequest.url.variable) {
    param.value = param.key === 'chainId' ? version.chainId : version.id;
  }
  const check = write ? 'pm.expect(body.versionId).to.be.a("string");'
    : 'pm.expect(body.record.revision).to.be.a("string"); pm.expect(body.definition).to.be.a("string"); pm.expect(body.nodes).to.be.an("array"); pm.expect(body.edges).to.be.an("array");';
  add('test',['pm.test("链版本响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.viewportRevision).to.be.a("string"); ' + check + ' });']);
}

function schedulingRuntimeReadContract(route,item,add) {
  if (route.method !== 'GET' || !route.controller.endsWith('.SchedulingController')) return;
  const run = {id:'82',chainId:'81',versionId:'85',chainVersionId:'85',recordTenantId:'3',status:'RUNNING',revision:'4'};
  const instance = {id:'83',taskId:'86',chainId:'81',runId:'82',chainRunId:'82',recordTenantId:'3',
    status:'RUNNING',dispatchStatus:'RUNNING',source:'CHAIN',attemptNo:1,attempt:1,revision:'2',commandRevision:'2'};
  const page = (entry,size) => ({content:[entry],totalElements:'1',number:0,size});
  const runs = 'Query 可选 status、triggerType、runNo、startTimeFrom、startTimeTo。page 从 0 开始，size 默认 10。响应 content[].id 用于运行详情，totalElements 为十进制字符串。';
  const log = {instance:{...instance,controlCleanup:null},attempts:[],selectedAttempt:1,diagnostic:null,handler:null,events:[],nextCursor:'0',hasMore:false};
  const logNotes = 'Path instanceId 取实例列表 id。Query attempt 可选，省略时取当前尝试，after 默认 0。后续读取使用 nextCursor 作为 after，hasMore 表示是否还有事件。';
  const entry = {
    '/scheduling/task/{id}/runs': ['Path id 为任务定义 ID。Query page 从 0 开始，size 默认 10。content[].id 是实例 ID，用于查看执行日志。',page(instance,10)],
    '/scheduling/chain/runs': ['不限定单条调度链。' + runs,page(run,10)],
    '/scheduling/chain/{chainId}/runs': ['Path chainId 取所选调度链 ID。' + runs,page(run,10)],
    '/scheduling/chain/{chainId}/run/{runId}': ['Path chainId、runId 取所选运行。revision 用于运行命令，chainVersionId 用于读取此运行固定的链定义版本。',{...run,chainParamsSnapshot:null,failureScheduleStrategySnapshot:null,metrics:null}],
    '/scheduling/chain/{chainId}/run/{runId}/nodes': ['Path chainId、runId 取所选运行。前端从 page=0 开始，以 size=200 逐页读取。id 与 commandRevision 对应实例命令中的 instanceId 和 expectedInstanceRevision。',page(instance,200)],
    '/scheduling/chain/{chainId}/run/{runId}/node/{nodeId}': ['Path chainId、runId 取所选运行。该读取接口的 nodeId 参数按后端实例标识查询，取节点运行列表里的实例 id。提交节点命令时，路径上的节点 ID 则取固定版本的图节点。',{...instance,params:null,executionSnapshot:null,result:null,errorMessage:null,controlCleanup:null}],
    '/scheduling/chain/{chainId}/stats': ['Path chainId 取调度链 ID。响应 total、success、failed 为十进制字符串，没有可统计的时长时平均和分位时长为 null。',{total:'0',success:'0',failed:'0',avgDurationMs:null,p95DurationMs:null,p99DurationMs:null}],
    '/scheduling/execution-log': ['Query 可选 taskId、chainId、status、mode、worker、source、from、to。page 从 0 开始，size 默认 20。content[].id 用于读取执行详情。',page(instance,20)],
    '/scheduling/execution-log/{instanceId}': [logNotes,log],
    '/scheduling/task-instance/{instanceId}/log': [logNotes,log],
  }[route.path];
  if (!entry) return;
  const [notes,body] = entry;
  item.request.description += '\n\n前端调用契约：' + notes + ' 使用获准的同源会话，查询由当前活动作用域决定。保存示例中的标识为虚构值。';
  saveExample(route,item,'运行查询成功（虚构示例）',200,'OK',body);
  for (const param of item.response.at(-1).originalRequest.url.variable) {
    param.value = {id:'86',chainId:'81',runId:'82',nodeId:'83',instanceId:'83'}[param.key];
  }
  const check = body.content ? 'pm.expect(body.content).to.be.an("array"); pm.expect(body.totalElements).to.match(/^\\d+$/);'
    : body.events ? 'pm.expect(body.events).to.be.an("array"); pm.expect(body.nextCursor).to.be.a("string"); pm.expect(body.hasMore).to.be.a("boolean");'
    : Object.hasOwn(body,'total') ? 'pm.expect(body.total).to.match(/^\\d+$/);'
    : 'pm.expect(body.id).to.be.a("string"); pm.expect(body.revision).to.be.a("string");';
  add('test',['pm.test("调度运行查询响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function organizationContract(route,item,add) {
  const key = route.method + ' ' + route.path;
  const commandId = '00000000-0000-4000-8000-000000000119';
  const definition = {unitType:'DEPT',code:'EXAMPLE',name:'演示部门',parentId:'30',sortOrder:10,status:'ACTIVE'};
  const unit = {id:'31',tenantId:'3',...definition,createdAt:'2026-12-02T12:00:00',createdBy:'42',updatedAt:'2026-12-02T12:00:00'};
  const editable = {id:unit.id,tenantId:unit.tenantId,revision:'4',definition};
  const affiliation = {tenantId:unit.tenantId,userId:'42',unitId:unit.id,revision:'2',administrativePrimary:false,status:'ACTIVE',joinedAt:'2026-12-02T12:00:00',leftAt:null};
  const contract = {
    'GET /sys/org/list': [200,'无查询参数，返回可见组织的平面数组。',[unit]],
    'GET /sys/org/tree': [200,'无查询参数，返回可见组织树，children 为下级组织。',[{...unit,id:'30',parentId:null,unitType:'ORG',code:'EXAMPLE_ROOT',name:'演示组织',children:[{...unit,children:[]}]}]],
    'GET /sys/org/{id}': [200,'Path id 取组织列表。返回组织查询投影。',unit],
    'GET /sys/organization-commands/{id}': [200,'Path id 取组织列表。读取 definition 和 revision，用于编辑及删除。',editable],
    'POST /sys/organization-commands': [200,'Body commandId 为 UUID，创建时 expectedRevision 为 ABSENT。definition 传 unitType、code、name、parentId、sortOrder、status。parentId 为选中的父组织字符串 ID 或 null。',{...editable,revision:'1'},{commandId,expectedRevision:'ABSENT',definition}],
    'PUT /sys/organization-commands/{id}': [200,'Path id 取编辑对象。Body 提交命令 UUID、读取所得 expectedRevision 和完整 definition，保留父组织 ID 字符串。',{...editable,revision:'5'},{commandId,expectedRevision:'4',definition}],
    'DELETE /sys/organization-commands/{id}': [204,'Path id 取待删除组织。Body 只传命令 UUID 和当前定义的 expectedRevision。',undefined,{commandId,expectedRevision:'4'}],
    'GET /sys/organization-affiliations/unit/{unitId}': [200,'Path unitId 取组织 ID。返回该组织的可见归属关系及修订号。',[affiliation]],
    'GET /sys/organization-affiliations/user/{userId}': [200,'Path userId 取租户成员的账号 ID。返回账号的可见组织归属及修订号。',[affiliation]],
    'PUT /sys/organization-affiliations/user/{userId}/unit/{unitId}': [200,'Path 使用账号和组织 ID。Body 只传 commandId、expectedRevision、administrativePrimary、status。已有关系使用最新 revision，新关系使用 ABSENT；INACTIVE 时不能设置为主归属。',
      {...affiliation,revision:'3',status:'INACTIVE',leftAt:'2026-12-02T12:05:00'},{commandId,expectedRevision:'2',administrativePrimary:false,status:'INACTIVE'}],
  }[key];
  if (!contract) return;
  const [status,notes,body,input] = contract;
  item.request.description += '\n\n前端调用契约：' + notes + ' 使用当前获准的租户会话。'
    + (input ? '提交需要会话 CSRF，重试同一意图复用命令 UUID。' : '') + '示例数据为虚构。';
  if (input) item.request.body.raw = JSON.stringify({...input,commandId:variable('organizationCommandId'),
    expectedRevision:input.expectedRevision === 'ABSENT' ? 'ABSENT' : variable('organizationRevision')},null,2);
  saveExample(route,item,'组织请求成功（虚构示例）',status,status === 204 ? 'No Content' : 'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = param.key === 'userId' ? affiliation.userId : unit.id;
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");' : Array.isArray(body) ? 'pm.expect(pm.response.json()).to.be.an("array");'
    : 'pm.expect(pm.response.json().' + (body.revision ? 'revision' : 'id') + ').to.be.a("string");';
  add('test',['pm.test("组织响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function policyProposalContract(route,item,add) {
  const key = route.method + ' ' + route.path;
  const id = '00000000-0000-4000-8000-000000000123';
  const digest = 'a'.repeat(64);
  const document = variable('reviewedPolicyDocument');
  const proposal = {id,baseEpoch:'4',digest,proposedBy:'42',status:'PENDING',createdAt:'2026-12-02T12:00:00Z',
    expiresAt:'2026-12-02T13:00:00Z',document,approvedEpoch:null,allowedActions:['view'],policyEpoch:'4'};
  const contract = {
    'GET /platform/policies/proposals': [200,'Query page 从 0 开始，size 默认 20。items[].id 用于详情，policyEpoch 用于提案的 expectedEpoch。',
      {items:[{...proposal,document:null}],page:0,size:20,allowedActions:['propose'],policyEpoch:'4',configurationDocument:null}],
    'GET /platform/policies/proposals/{id}': [200,'Path id 来自提案列表。读取并审查 document，保存同一份响应中的 digest 用于独立审批。',proposal],
    'POST /platform/policies/proposals': [201,'Body expectedEpoch 取当前列表 policyEpoch，按前端保留为字符串。document 是完整策略发布 JSON 的字符串，由治理表单生成。返回提案 ID 和摘要。',proposal,{expectedEpoch:'4',document}],
    'POST /platform/policies/proposals/{id}/approve': [204,'Path id 取当前提案。Body 只传 reviewedDigest，使用实际审阅过的详情响应中的 digest。由获授权的独立审批人使用其会话提交。',undefined,{reviewedDigest:digest}],
  }[key];
  if (!contract) return;
  const [status,notes,body,input] = contract;
  item.request.description += '\n\n前端调用契约：' + notes + ' 使用获准的平台会话。'
    + (input ? '提交需同一会话的 CSRF。' : '') + '示例标识与摘要为虚构值，document 占位符须用经审阅的文档替换。';
  if (input) item.request.body.raw = JSON.stringify(input.document ? {...input,expectedEpoch:variable('policyEpoch')}
    : {reviewedDigest:variable('policyReviewedDigest')},null,2);
  saveExample(route,item,'策略提案操作成功（虚构示例）',status,{200:'OK',201:'Created',204:'No Content'}[status],body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = id;
  const check = status === 204 ? 'pm.expect(pm.response.text()).to.eql("");'
    : body.items ? 'pm.expect(pm.response.json().items).to.be.an("array");'
    : 'const body = pm.response.json(); pm.expect(body.id).to.be.a("string"); pm.expect(body.digest).to.match(/^[0-9a-f]{64}$/);';
  add('test',['pm.test("策略提案响应符合契约", () => { pm.response.to.have.status(' + status + '); ' + check + ' });']);
}

function workloadSourceContract(route,item,add) {
  const base = '/platform/workload-sources';
  if (route.path !== base && !route.path.startsWith(base + '/')) return;
  const key = route.method + ' ' + route.path.slice(base.length);
  const sourceId = '00000000-0000-4000-8000-000000000125';
  const proposalId = '00000000-0000-4000-8000-000000000126';
  const principalId = 'example-workload';
  const dates = {startsAt:'2026-12-02T12:00:00Z',endsAt:'2026-12-02T13:00:00Z'};
  const digest = 'a'.repeat(64);
  const grant = {scopeType:'PLATFORM',scopeId:null,action:'example:item:read',resourceType:'example-item',conditionDocument:'{"kind":"constant","value":false}'};
  const draft = {principalId,expectedHeadRevision:'4',...dates,grants:[grant]};
  const proposal = {...draft,proposalId,sourceId,policyEpoch:'7',proposerId:'42',definitionSha256:digest,
    expiresAt:'2026-12-02T12:30:00Z',status:'PENDING',allowedActions:[]};
  const receipt = {receiptId:'00000000-0000-4000-8000-000000000127',sourceId,principalId,generation:'2',definitionSha256:digest,recordedAt:'2026-12-02T12:15:00Z'};
  const contract = {
    'GET ': ['无 Query 或 Body。返回可见提案数组，proposalId 用于读取提案。',[proposal]],
    'GET /workloads': ['Query targetScopeType 必填。PLATFORM 省略 targetScopeId，TENANT 同时传正整数 targetScopeId。响应 items 供选择，actions 提供可选动作和字段；headRevision 用于提案，currentSource 用于撤销。',
      {items:[{principalId,headRevision:'4',currentSource:{sourceId,generation:'1',revision:'3',status:'ACTIVE',...dates},allowedActions:[],conditionalActions:[]}],actions:[]}],
    'POST /proposals': ['Body：principalId 和 expectedHeadRevision 取同一候选记录。startsAt、endsAt 为带时区的时间。demo-generator 的单项平台生成授权和 export-worker 沿用既有范围的平台导出授权可显式提交 untilRevoked=true、endsAt=null，仍须独立审批。grants 中的 action、resourceType 取目录，按所选目标作用域填 scopeType 和 scopeId，conditionDocument 为 JSON 文档字符串。',proposal,draft],
    'GET /proposals/{id}': ['Path id 取列表中的 proposalId。审阅定义后，使用同一提案响应中的 definitionSha256 与 expectedHeadRevision。',proposal],
    'POST /proposals/{id}/approve': ['Path id 取已审阅提案的 proposalId。Body 只传审阅过的 definitionSha256 和 expectedHeadRevision。由获准审批人在其会话中提交。',receipt,{definitionSha256:digest,expectedHeadRevision:'4'}],
    'POST /revoke': ['Body sourceId、generation、expectedRevision 来自同一个 currentSource，其中 expectedRevision 对应 revision。reason 为撤销理由。提交后重新读取目录。',receipt,{sourceId,generation:'1',expectedRevision:'3',reason:'演示撤销'}],
  }[key];
  if (!contract) return;
  const [notes,body,input] = contract;
  const request = item.request;
  request.description += '\n\n前端调用契约：' + notes + ' 使用获准的平台会话。' + (input ? '提交需同一会话 CSRF。' : '') + '示例数据为虚构。';
  if (key === 'GET /workloads') {
    request.url.query.find(q => q.key === 'targetScopeType').value = 'PLATFORM';
    request.url.raw = request.url.raw.split('?')[0] + '?targetScopeType=PLATFORM';
  }
  if (input) {
    const live = Object.fromEntries(Object.entries(input).map(([field,value]) => [field,
      field === 'grants' || field === 'reason' ? value : variable('workload' + field[0].toUpperCase() + field.slice(1))]));
    if (live.grants) live.grants = [{...grant,action:variable('workloadAction'),resourceType:variable('workloadResourceType')}];
    request.body.raw = JSON.stringify(live,null,2);
  }
  saveExample(route,item,'工作负载来源操作成功（虚构示例）',200,'OK',body,input);
  for (const param of item.response.at(-1).originalRequest.url.variable) param.value = proposalId;
  const check = Array.isArray(body) ? 'pm.expect(body).to.be.an("array");'
    : body.items ? 'pm.expect(body.items).to.be.an("array"); pm.expect(body.actions).to.be.an("array");'
    : 'pm.expect(body.' + (body.receiptId ? 'receiptId' : 'proposalId') + ').to.be.a("string"); pm.expect(body.definitionSha256).to.match(/^[0-9a-f]{64}$/);';
  add('test',['pm.test("工作负载来源响应符合契约", () => { pm.response.to.have.status(200); const body = pm.response.json(); ' + check + ' });']);
}

function demoExportUsageReservationContract(route, item, add) {
  const base = '/demo/export-usage/reserve/generate';
  const reserve = route.method === 'POST' && route.path === base;
  const read = route.method === 'GET' && route.path === base + '/{commandId}';
  const cancel = route.method === 'POST' && route.path === '/demo/export-usage/reservations/generate/{jobId}/cancel';
  if (!reserve && !read && !cancel) return;
  const request = item.request;
  const commandId = '00000000-0000-4000-8000-000000000051';
  const jobId = '00000000-0000-4000-8000-000000000052';
  const expiresAt = '2026-12-02T12:05:00Z';
  const [input, targetInput] = generationInputSchema.examples;
  const scope = {expectedActorId:'7',expectedScopeType:'TENANT',expectedScopeId:'11'};
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有权限的同源会话。无查询参数。';
  let exampleInput;
  if (read) {
    request.url.variable[0].value = variable('demoCommandId');
    request.description += '\n\n路径 commandId 必填，为本人的原命令小写 UUID。无请求体。显式预留和直接 prepare 的命令都可在原作用域读取。响应丢失时用原 UUID 查询 preparation，按其中的 previewId 和原 commandId 恢复提交。结果未确认时继续使用原命令。';
  } else {
    request.description += '\n\nJSON 必填字段为 commandId（小写 UUID）、expectedActorId（会话主体 ID 字符串）、expectedScopeType（TENANT 或 PLATFORM）和 expectedScopeId（租户 ID 字符串，平台传 null）。启用 allowWrites 后前置脚本取得 CSRF。';
    exampleInput = {commandId,...scope};
    const template = {commandId:variable('demoCommandId'),...scope,
      expectedActorId:variable('demoActorId'),expectedScopeId:variable('demoScopeId')};
    if (reserve) {
      request.description += '\n\n首次预留使用新的 commandId。input 包含 firstDate（YYYY-MM-DD）、days（整数 1–366）和 rowsPerDay（整数 1–10000）。产品编码由服务端按命令生成。'
        + generationInputSchema.description + 'expiresAt 为未来 ISO 8601 时间，精度至多微秒，且须在当前授权和认证有效期内。重试原命令须保持输入和截止时间。';
      Object.assign(exampleInput,{input,expiresAt});
      Object.assign(template,{input,expiresAt:variable('demoReservationExpiresAt')});
    } else {
      request.url.variable[0].value = variable('demoReservationJobId');
      request.description += '\n\n路径 jobId 必填，取预留响应的 plan.jobId。Body 中 commandId 必须是 plan.commandId，即原预留命令。取消尚未提交的预留后，检查返回状态是否为 CANCELLED。';
    }
    request.body.raw = JSON.stringify(template,null,2);
  }
  request.description += '\n\n成功返回 200。plan 包含预留任务 ID、命令 ID、行数、预留行 ID 范围和计划摘要。status 为 RESERVED、EXPIRED、CANCELLED 或 SUBMITTED。准备提交后，查询也可能返回 preparation。预留与实际生成分别确认。';
  saveExample(route,item,cancel?'预留已取消（虚构数据）':'读取预留（虚构数据）',200,'OK',
    {plan:{jobId,commandId,productCode:input.productCode ?? ('DEMO-' + commandId),expectedRows:'2',firstRowId:'42',lastRowId:'43',
      inputHash:'a'.repeat(64),definitionHash:'b'.repeat(64)},status:cancel?'CANCELLED':'RESERVED',
      expiresAt,sourceHash:'c'.repeat(64),releaseEpoch:'1',preparation:null},exampleInput);
  if (!reserve) item.response.at(-1).originalRequest.url.variable[0].value = read ? commandId : jobId;
  if (reserve) {
    const targetPlan = {jobId,commandId,productCode:targetInput.productCode ?? ('DEMO-' + commandId),expectedRows:String(targetInput.targetRows),
      firstRowId:'42',lastRowId:String(42 + targetInput.targetRows - 1),inputHash:'d'.repeat(64),definitionHash:'e'.repeat(64)};
    saveExample(route,item,'指定十万行的预留（虚构数据）',200,'OK',
      {plan:targetPlan,status:'RESERVED',expiresAt,sourceHash:'c'.repeat(64),releaseEpoch:'1',preparation:null},
      {...exampleInput,input:targetInput});
    add('test', [
      "pm.test('预留命令和行数与本次输入一致', () => {",
      "  pm.response.to.have.status(200);",
      "  const request = JSON.parse(pm.variables.replaceIn(pm.request.body.raw));",
      "  const input = request.input, plan = pm.response.json().plan;",
      "  pm.expect(plan.commandId).to.eql(request.commandId);",
      "  pm.expect(String(plan.expectedRows)).to.eql(String(input.targetRows || input.days * input.rowsPerDay));",
      "});"
    ]);
  }
}

function demoExportUsageGenerationContract(route, item, add) {
  const base = '/demo/export-usage/generate/{jobId}';
  const read = route.method === 'GET' && route.path === base;
  const retry = route.method === 'POST' && route.path === base + '/retry';
  if (!read && !retry) return;
  const request = item.request;
  const jobId = '00000000-0000-4000-8000-000000000049';
  request.header.push(pair('Accept','application/json'));
  request.url.variable[0].value = variable('demoGenerationJobId');
  request.description = '使用有权限的同源会话。路径 jobId 必填，填写生成提交返回的 generation.jobId，格式为小写 UUID。无查询参数。';
  if (read) {
    request.description += '\n\n无请求体。成功返回 200。status 可为 PENDING、RUNNING、PUBLISHED、FAILED、EXPIRED；expectedRows 与 stagedRows 分别是预计和已暂存行数。authorityUntil 为授权截止时间。dispatchState 和 cleanupState 描述分发与清理阶段，相关修订号以字符串返回。retryEligible 为 true 时可尝试重试。';
    saveExample(route,item,'读取可重试任务（虚构数据）',200,'OK',
      {jobId,revision:'4',status:'PENDING',expectedRows:2,stagedRows:0,authorityUntil:'2026-12-02T12:05:00Z',
        dispatchState:'BLOCKED',dispatchRevision:'2',dispatchReason:null,dispatchNextAt:null,retryEligible:true,
        cleanupState:null,cleanupRevision:null,cleanupReason:null,cleanupNextAt:null,privateRowsRemaining:null});
  } else {
    request.description += '\n\n先读取该任务，确认 retryEligible 为 true。JSON 中 commandId 为本次命令的小写 UUID，expectedGenerationRevision 和 expectedDispatchRevision 分别来自查询响应的 revision 和 dispatchRevision，均为必填的正整数十进制字符串。启用 allowWrites 后前置脚本获取 CSRF。'
      + '\n\n成功返回 200，包含 generationRevision、dispatchRevision 和 dispatchState。若收到 409 RETRY_COMMAND_ALREADY_RECORDED，刷新任务状态再操作。';
    request.body.raw = JSON.stringify({commandId:'{{$guid}}',expectedGenerationRevision:variable('demoGenerationRevision'),
      expectedDispatchRevision:variable('demoDispatchRevision')},null,2);
    const commandId = '00000000-0000-4000-8000-000000000050';
    saveExample(route,item,'重新调度成功（虚构数据）',200,'OK',
      {commandId,jobId,generationRevision:'4',dispatchRevision:'3',dispatchState:'READY'},
      {commandId,expectedGenerationRevision:'4',expectedDispatchRevision:'2'});
  }
  item.response.at(-1).originalRequest.url.variable[0].value = jobId;
  add('test', ["pm.test('生成任务响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.jobId).to.eql(pm.variables.replaceIn('{{demoGenerationJobId}}')); "
    + (read ? "pm.expect(body.revision).to.be.a('string'); pm.expect(body.retryEligible).to.be.a('boolean');"
      : "pm.expect(body.generationRevision).to.be.a('string'); pm.expect(body.dispatchRevision).to.be.a('string');") + " });"]);
}

function demoExportUsageConfirmationContract(route, item, add) {
  const operation = route.method + ' ' + route.path;
  const prepare = 'POST /demo/export-usage/prepare/{verb:create|update|delete|bulk-delete|generate}';
  const commit = 'POST /demo/export-usage/commit/{verb:create|update|delete|bulk-delete|generate}';
  const result = 'GET /demo/export-usage/commands/{verb:create|update}/{commandId}/result';
  if (![prepare,commit,result].includes(operation)) return;
  const request = item.request;
  request.url.variable.find(param => param.key === 'verb').value = 'update';
  request.header.push(pair('Accept','application/json'));
  request.description = '使用当前有授权的同源会话。无查询参数。';
  const commandId = '00000000-0000-4000-8000-000000000047';
  const previewId = '00000000-0000-4000-8000-000000000048';
  const mutation = {commandId,resultRevision:'4',affectedIds:['42']};
  const updateInput = {id:'42',expectedRevision:'3',definition:{description:'导出演示更新'}};
  let input;
  if (operation === prepare) {
    request.description += '\n\n路径 verb 必填，取 create、update、delete、bulk-delete 或 generate。JSON 必填字段为 commandId（小写 UUID）、expectedActorId（会话主体 ID 字符串）、expectedScopeType（TENANT 或 PLATFORM）、expectedScopeId（租户 ID 字符串，平台作用域传 null）和 input（对象）。主体和作用域从当前会话读取。'
      + '\n\ninput 按 verb 提供字段。create 传 definition，含 usageDate、productCode、productName、planTier、unit、usageQty、unitPrice、amount、currency、billable、status。日期为 YYYY-MM-DD，数量与金额为 JSON 数字，billable 为布尔，其余为字符串。'
      + 'update 传 id、expectedRevision 和 definition，从编辑详情取得 ID 和修订号字符串，definition 仅包含要改动的可写字段。'
      + '\n\n单据流转也使用 update。input 传 id、expectedRevision、transition。transition 为 SUBMIT 或 WITHDRAW。使用同一作用域的更新权限。提交创建本轮审批实例，并将待办直接指派给当前作用域配置的审核人。待审核时申请人可撤回，审核人按待办权限直接办理，由流程结果回写单据状态。'
      + 'delete 或 bulk-delete 传 targets 数组，元素为 id、revision 字符串。delete 恰好一个，bulk-delete 为 1–64 个不同目标。generate 直接传 firstDate、days、rowsPerDay 和可选的 targetRows，产品编码由服务端按命令生成，无需先调用预留接口。'
      + generationInputSchema.description
      + '\n\n返回 200。记录 previewId 和 commandId，在 expiresAt 前用同一会话和 verb 提交。启用 allowWrites 后自动获取 CSRF。模板示范 update。';
    input = {commandId,input:updateInput,expectedActorId:'7',expectedScopeType:'TENANT',expectedScopeId:'11'};
    request.body.raw = JSON.stringify({...input,commandId:variable('demoCommandId'),
      input:{...updateInput,id:variable('demoUsageId'),expectedRevision:variable('demoUsageRevision')},
      expectedActorId:variable('demoActorId'),expectedScopeId:variable('demoScopeId')},null,2);
    saveExample(route,item,'更新预览成功（虚构数据）',200,'OK',
      {previewId,commandId,verb:'update',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),
        releaseEpoch:'1',expiresAt:'2026-12-02T12:05:00Z',generationPlan:null},input);
    saveExample(route,item,'提交审核预览成功（虚构数据）',200,'OK',
      {previewId,commandId,verb:'update',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),
        releaseEpoch:'1',expiresAt:'2026-12-02T12:05:00Z',generationPlan:null},
      {...input,input:{id:'42',expectedRevision:'3',transition:'SUBMIT'}});
    const target = generationInputSchema.examples[1];
    saveExample(route,item,'直接准备十万行（虚构数据）',200,'OK',
      {previewId,commandId,verb:'generate',inputHash:'a'.repeat(64),sourceHash:'b'.repeat(64),
        releaseEpoch:'1',expiresAt:'2026-12-02T12:05:00Z',generationPlan:{
          jobId:'00000000-0000-4000-8000-000000000052',commandId,productCode:target.productCode ?? ('DEMO-' + commandId),
          expectedRows:String(target.targetRows),firstRowId:'42',lastRowId:String(42 + target.targetRows - 1),
          inputHash:'d'.repeat(64),definitionHash:'e'.repeat(64)}},{...input,input:target});
    const targetUrl = item.response.at(-1).originalRequest.url;
    targetUrl.raw = targetUrl.raw.replace(':verb','generate');
    targetUrl.path[targetUrl.path.length - 1] = 'generate';
    targetUrl.variable = [];
    add('test', [
      "const request = JSON.parse(pm.variables.replaceIn(pm.request.body.raw));",
      "if (request.input.firstDate !== undefined) {",
      "  pm.test('直接准备返回本命令和确切的生成总数', () => {",
      "    pm.response.to.have.status(200);",
      "    const prepared = pm.response.json();",
      "    pm.expect(prepared.verb).to.eql('generate');",
      "    pm.expect(prepared.commandId).to.eql(request.commandId);",
      "    pm.expect(prepared.generationPlan.commandId).to.eql(request.commandId);",
      "    pm.expect(String(prepared.generationPlan.expectedRows)).to.eql(String(request.input.targetRows || request.input.days * request.input.rowsPerDay));",
      "  });",
      "}"
    ]);
  } else if (operation === commit) {
    request.description += '\n\n路径 verb 与预览一致。JSON 仅包含 previewId 和 commandId，均为预览返回的 UUID。保持同一会话和作用域，启用 allowWrites 后自动获取 CSRF。'
      + '\n\ncreate、update、delete、bulk-delete 成功返回 200 及 mutation（commandId、resultRevision、affectedIds）。generate 成功接受任务时返回 202 及 generation。';
    request.body.raw = JSON.stringify({previewId:variable('demoPreviewId'),commandId:variable('demoCommandId')},null,2);
    saveExample(route,item,'更新提交成功（虚构数据）',200,'OK',{mutation,generation:null},{previewId,commandId});
  } else {
    request.description += '\n\n路径 verb 为 create 或 update。commandId 为原提交 UUID。无请求体。提交结果不明确时，用同一会话查询原命令。'
      + '\n\n返回 200。status 为 APPLIED、NOT_APPLIED_FINAL 或 UNKNOWN。APPLIED 包含 mutation，UNKNOWN 时仍无法确认是否执行。';
    saveExample(route,item,'确认更新已应用（虚构数据）',200,'OK',{commandId,verb:'update',status:'APPLIED',mutation});
    request.url.variable.find(param=>param.key==='commandId').value = variable('demoCommandId');
    item.response.at(-1).originalRequest.url.variable.find(param=>param.key==='commandId').value = commandId;
  }
}

function demoExportUsageReadContract(route, item, add) {
  if (route.method !== 'GET') return;
  const base = '/demo/export-usage';
  const detail = base + '/{id:[1-9][0-9]*}';
  const list = route.path === base || route.path === base + '/edit-candidates';
  if (!list && ![detail,detail+'/edit'].includes(route.path)) return;
  const editing = route.path.endsWith('/edit') || route.path.endsWith('/edit-candidates');
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有权访问导出演示数据的同源会话 Cookie。无请求体。';
  const row = {id:'42',revision:'3',definition:{productCode:'DEMO',description:'导出演示'},
    documentStatus:'OPEN',documentTransitions:['SUBMIT'],documentHistory:[],
    fieldAccess:{readable:['productCode','description'],writable:editing?['description']:[]}};
  if (list) {
    const fields = [
      ['page','0','可选整数，零基页码，范围 0–100000，默认 0。'],
      ['size','10','可选整数，每页行数 1–100，默认 10。'],
      ['productCode','DEMO','可选字符串，产品编码，最多 64 字符。'],
      ['status',variable('demoUsageStatus'),'可选字符串，数据状态，最多 20 字符。'],
      ['documentStatus','APPROVED','可选单据状态，OPEN、PENDING_REVIEW、APPROVED 或 RETURNED。'],
      ['startDate','2026-12-01','可选日期，YYYY-MM-DD。'],
      ['endDate','2026-12-31','可选日期，YYYY-MM-DD。'],
    ];
    if (!editing) fields.push(['purpose','view','可选字符串，view（默认）或 edit。前端通过独立 edit-candidates 请求查询编辑候选。']);
    request.url.query = fields.map(([key,value,description],index)=>({key,value,description,disabled:index>1}));
    request.url.raw += '?page=0&size=10';
    request.description += '\n\n查询参数各字段最多传一次。\n'
      + fields.map(([key,,description])=>'- '+key+' '+description).join('\n')
      + '\n\n返回 total 和当前页 rows。' + (editing?'仅返回可进入编辑流程的候选。':'筛选先于分页。');
  } else {
    request.url.variable[0].description = '必填，从列表或编辑候选读取目标的正整数十进制 ID。';
    request.description += '\n\n路径参数 id 必填，从列表取得正整数 ID。'
      + (editing ? '无查询参数。保存时使用返回的 revision 和可写字段。' : '可选 approvalInstanceId，填写本单据 OPEN_DOCUMENT 或 SUBMIT 事件绑定的实例 ID。传入时返回该实例部署的原始 BPMN 模型和流程版本，仍按同一单据查看权限校验。实例未绑定或模型已不可用时返回 404。');
  }
  request.description += '\n\n记录的 id、revision 均为十进制字符串。definition 按当前授权投影返回，fieldAccess.readable 和 writable 表示可读与可写字段。documentStatus 为单据状态，documentTransitions 表示当前状态与申请人关系允许的动作，执行时还需更新功能权限。查看详情时 documentHistory 返回最近流转优先的记录，审批事件包含 workflowInstanceId 和当前作用域内可用的 actorDisplayName，生命周期单据开立、提交、撤回及重提共享实例 ID，旧单据保留各轮原实例。';
  const instanceId = 'demo-approval-instance';
  const diagramRequest = !list && !editing;
  if (diagramRequest) {
    request.url.query = [{key:'approvalInstanceId',value:instanceId,disabled:true,
      description:'可选。填写从实际单据 SUBMIT 历史取得的实例 ID 后启用。'}];
    row.documentHistory = [{transition:'SUBMIT',actorId:'7',actorDisplayName:'样例申请人',
      occurredAt:'2026-12-08T10:00:00',reason:null,workflowInstanceId:instanceId}];
    row.documentStatus = 'PENDING_REVIEW';
    row.documentTransitions = ['WITHDRAW'];
  }
  saveExample(route,item,'查询成功（虚构数据）',200,'OK',list?{total:1,rows:[row]}:row);
  if (!list) item.response.at(-1).originalRequest.url.variable[0].value = row.id;
  if (diagramRequest) {
    saveExample(route,item,'查看审批原图（虚构数据）',200,'OK',{
      processDefinitionId:'tiny_demo_usage_approval:1:example',version:1,
      bpmnXml:'<definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL" targetNamespace="urn:example"><process id="tiny_demo_usage_approval"><startEvent id="submitted" /></process></definitions>',
    });
    const exampleUrl = item.response.at(-1).originalRequest.url;
    exampleUrl.variable[0].value = row.id;
    exampleUrl.query = [{key:'approvalInstanceId',value:instanceId}];
    exampleUrl.raw += '?approvalInstanceId=' + instanceId;
  }
  add('test', ["pm.test('导出演示查询响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); "
    + (list ? "pm.expect(body.total).to.be.a('number'); pm.expect(body.rows).to.be.an('array');"
      : diagramRequest ? "if (pm.request.url.query.all().some(param => param.key === 'approvalInstanceId' && !param.disabled)) { pm.expect(body.bpmnXml).to.be.a('string'); pm.expect(body.processDefinitionId).to.be.a('string'); pm.expect(body.version).to.be.a('number'); } else { pm.expect(body.id).to.be.a('string'); pm.expect(body.revision).to.be.a('string'); pm.expect(body.definition).to.be.an('object'); }"
      : "pm.expect(body.id).to.be.a('string'); pm.expect(body.revision).to.be.a('string'); pm.expect(body.definition).to.be.an('object');") + " });"]);
}

function authorizationEventsContract(route, item) {
  if (route.method !== 'GET' || route.path !== '/self/authorization/events') return;
  item.request.header.push(pair('Accept','text/event-stream'));
  item.request.description = '使用已登录的平台或租户会话 Cookie。无路径参数、查询参数和请求体。服务端按当前会话确定作用域。'
    + '\n\n点击 Send 后查看持续返回的 SSE 数据，收到 recheck 后即可断开。连接建立时发送 recheck，相关配置变化后也会发送 recheck。空闲时可收到 heartbeat。两种事件的 data 均为 {}。前端收到 recheck 后重新读取授权投影。'
    + '\n\n成功建立连接返回 200 和 text/event-stream。连接约 60 秒后关闭，浏览器 EventSource 会重新连接。控制器按登录状态、活动作用域和连接限额分别返回 401、403 或 429。';
  saveExample(route,item,'连接建立并收到 recheck',200,'OK');
  const example = item.response.at(-1);
  example.header.push(pair('Content-Type','text/event-stream'),pair('X-Accel-Buffering','no'));
  example.body = 'event:recheck\ndata:{}\n\n';
}

function idempotentExecuteContract(route, item, add) {
  if (route.method !== 'POST' || route.path !== '/idempotent/execute') return;
  const request = item.request;
  const key = 'http:postman-demo:example-command';
  const payload = {message:'演示执行'};
  request.header.push(pair('Accept','application/json'));
  request.body.raw = JSON.stringify({key:variable('idempotentExecutionKey'),payload},null,2);
  request.description = '仅在 tiny.idempotent.http-api.enabled=true 时可用。使用当前同源会话，启用 allowWrites 后前置脚本会获取 CSRF。无路径和查询参数。'
    + '\n\nJSON 中 key 为必填字符串，格式 namespace:scope:uniqueKey。为本次测试使用独立 key。ttl 为可选整数，单位秒，省略使用服务端配置。failOpen 为可选布尔值，省略使用服务端策略。payload 可选，提供时作为执行结果返回。bizContext 为兼容字段，当前执行逻辑未使用。'
    + '\n\n新 key 成功执行时返回 200，result 为 payload 或默认消息。重复使用同一 key 触发幂等冲突时返回 409。';
  saveExample(route,item,'执行成功（虚构数据）',200,'OK',{success:true,key,result:payload},{key,payload});
  saveExample(route,item,'幂等冲突（虚构数据）',409,'Conflict',
    {code:'IDEMPOTENT_CONFLICT',message:'示例：同一 key 已处理',status:409},{key,payload});
  add('test', ["pm.test('幂等执行返回成功或冲突', () => { pm.expect(pm.response.code).to.be.oneOf([200,409]); const body = pm.response.json(); if (pm.response.code === 200) { pm.expect(body.success).to.eql(true); pm.expect(body.key).to.be.a('string'); } else pm.expect(body.code).to.eql('IDEMPOTENT_CONFLICT'); });"]);
}

function idempotentTokenContract(route, item, add) {
  if (!route.controller.endsWith('.IdempotentTokenController')) return;
  const request = item.request;
  const issued = route.path.endsWith('/token');
  const validate = route.path.endsWith('/validate');
  const token = 'http:default:00000000000040008000000000000056';
  request.header.push(pair('Accept','application/json'));
  request.description = '仅在 tiny.idempotent.http-api.enabled=true 的环境可用。使用当前会话并启用 allowWrites。';
  if (issued) {
    request.description += '\n\nGET 和 POST 都会创建令牌。无请求体。scope 为可选查询字符串，省略时使用 default。成功返回 200，token 用于后续校验或释放，ttl 单位为秒，expireAt 为服务端本地日期时间。';
    saveExample(route,item,'创建令牌（虚构数据）',200,'OK',
      {success:true,token,ttl:300,expireAt:'2026-12-02T12:05:00'});
  } else {
    request.body.raw = JSON.stringify({token:variable('idempotentToken')},null,2);
    request.description += '\n\n无查询参数。Body 中 token 为必填非空字符串，从同一环境的令牌创建响应取得完整值。'
      + (validate?'成功返回 200 和布尔字段 valid。':'成功返回 200，释放该测试令牌并回显 token。');
    saveExample(route,item,validate?'校验成功（虚构数据）':'释放成功（虚构数据）',200,'OK',
      {success:true,token,...(validate?{valid:true}:{message:'Token 已释放'})},{token});
  }
  add('test', ["pm.test('幂等令牌响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.success).to.eql(true); pm.expect(body.token).to.be.a('string');"
    + (validate?" pm.expect(body.valid).to.be.a('boolean');":"") + " });"]);
}

function idempotentConsoleWriteContract(route, item, add) {
  const rule = {scope:'postman.demo',scene:'demo',bizCode:'export',enabled:false,ttlSeconds:60};
  const ruleNotes = 'JSON 中 scope 为必填非空字符串，最多 256 字符。scene 和 bizCode 可省略，各最多 64 字符。enabled 为必填布尔值。ttlSeconds 可省略，提供时须为正整数。';
  const batchNotes = 'JSON 中 ids 为必填数组，包含 1–100 个不重复的正整数。ID 从规则列表取得。';
  const samples = {
    'POST /console/rules': [200,ruleNotes,rule],
    'PUT /console/rules/{id}': [204,ruleNotes,rule,'consoleRuleId'],
    'DELETE /console/rules/{id}': [204,'无请求体。',undefined,'consoleRuleId'],
    'POST /console/rules/enable': [204,batchNotes,{ids:[42]}],
    'POST /console/rules/disable': [204,batchNotes,{ids:[42]}],
    'POST /console/blacklist': [200,'JSON 中 keyPattern 为必填非空字符串，最多 512 字符。reason 为可选字符串，最多 256 字符。',
      {keyPattern:'postman:demo:blocked',reason:'演示条目'}],
    'DELETE /console/blacklist/{id}': [204,'无请求体。',undefined,'consoleBlacklistId'],
    'POST /console/records/retry': [204,'JSON 中 key 为必填非空字符串，最多 512 字符。从执行记录列表选取 state 为 FAILED 的记录并复制完整 key。此操作移除失败记录，使原业务请求可以再次提交。',
      {key:'postman:demo:failed'}],
  };
  const sample = samples[route.method + ' ' + route.path];
  if (!sample) return;
  const [status,notes,input,target] = sample;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.description = '使用有相应权限的平台会话。无查询参数。准备好测试目标和补偿后，临时启用 allowWrites，前置脚本会取得当前会话的 CSRF。'
    + '\n\n' + notes;
  if (target) {
    request.url.variable[0].value = variable(target);
    request.description += '路径 id 必填，为对应列表返回的正整数 ID。';
  }
  if (input) request.body.raw = JSON.stringify(input,null,2);
  request.description += status === 200 ? '\n\n成功返回 200，id 为新记录的数字 ID。'
    : '\n\n成功返回 204，无响应体。';
  saveExample(route,item,'操作成功（虚构数据）',status,status===200?'OK':'No Content',status===200?{id:42}:undefined,input);
  if (target) item.response.at(-1).originalRequest.url.variable[0].value = '42';
  add('test', ["pm.test('控制台操作响应符合预期', () => { pm.response.to.have.status(" + status + "); "
    + (status===200?"pm.expect(pm.response.json().id).to.be.a('number');":"pm.expect(pm.response.text()).to.eql('');") + " });"]);
}

function idempotentConsoleReadContract(route, item, add) {
  if (route.method !== 'GET') return;
  const samples = {
    '/console/rules': [
      'scene 和 bizCode 均为可选字符串，按大小写精确匹配。可返回规则 ID、作用范围、场景、业务编码、启用状态和 TTL 秒数。',
      {id:42,scope:'GLOBAL',scene:'demo',bizCode:'export',enabled:true,ttlSeconds:60}],
    '/console/records': [
      'key 和 status 均为可选字符串。key 按大小写匹配记录键前缀，status 按大小写精确匹配记录状态。返回行使用 state 字段表示状态。',
      {key:'demo:export:42',state:'SUCCESS',expireAt:'2026-12-01T08:01:00Z'}],
    '/console/blacklist': ['支持分页。返回黑名单 ID、keyPattern 和 reason。',
      {id:42,keyPattern:'demo:export:blocked',reason:'演示规则'}],
  };
  const sample = samples[route.path];
  if (!sample) return;
  const [notes,row] = sample;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.description += '\n\n使用有权读取该控制台资源的平台会话。无请求体。'
    + '\n\npage 为可选整数，零基页码 0–10000，默认 0。size 为可选整数，范围 1–100，默认 10。'
    + notes + (route.path === '/console/blacklist' ? '' : '筛选字符串最多 512 字符。')
    + '\n\n成功返回 200，content 为当前页数组，totalElements 和 totalPages 为总条数和总页数，pageNumber 和 pageSize 为当前分页参数。'
    + '查询期间选中记录发生变化时可返回 409，重新读取当前页。';
  const createdAt = '2026-12-01T08:00:00Z';
  saveExample(route,item,'控制台查询成功（虚构数据）',200,'OK',{content:[{...row,createdAt,
    ...(route.path === '/console/rules' ? {updatedAt:createdAt} : {})}],
    totalElements:1,totalPages:1,pageNumber:0,pageSize:10});
  add('test', ["pm.test('控制台分页响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.content).to.be.an('array'); pm.expect(body.totalElements).to.be.a('number'); pm.expect(body.pageNumber).to.be.a('number'); });"]);
}

function idempotentMetricsContract(route, item, add) {
  if (route.method !== 'GET') return;
  const window = {windowMinutes:60,windowStartEpochMillis:1741431600000,windowEndEpochMillis:1741435200000};
  const samples = {
    '/metrics/idempotent': ['查看幂等执行统计。各计数和比率均针对响应给定的统计窗口。',
      {passCount:12,hitCount:1,successCount:11,failureCount:1,storeErrorCount:0,validationRejectCount:0,
        rejectCount:0,totalCheckCount:13,conflictRate:1/13,storageErrorRate:0},'totalCheckCount'],
    '/metrics/idempotent/top-keys': ['limit 为可选整数，范围 1–100。HTTP 默认 10，前端默认发 5。topKeys 中每项包含 key 和 count。',
      {limit:5,topKeys:[{key:'POST /sys/users',count:1}]},'topKeys'],
    '/metrics/idempotent/mq': ['查看 MQ 幂等处理统计。successCount、failureCount 和 duplicateRate 均针对响应给定的统计窗口。',
      {successCount:11,failureCount:1,duplicateRate:1/13},'duplicateRate'],
  };
  const sample = samples[route.path];
  if (!sample) return;
  const [notes, data, field] = sample;
  const request = item.request;
  request.description = '使用有权限的平台会话 Cookie，按当前授权策略完成必要的验证。无请求体。'
    + '\n\n查询参数 activeTenantId 可选，填写租户列表中的正整数 ID；省略时请求平台汇总。'
    + '\n\n' + notes + '\n\n成功返回 200，activeTenantId 表示筛选目标，平台汇总时为 null。窗口起止时间为 Unix 毫秒。';
  request.header.push(pair('Accept','application/json'));
  const limit = request.url.query.find(param => param.key === 'limit');
  if (limit) {
    limit.value = '5';
    request.url.raw = request.url.raw.replace(/([?&]limit=)10(?=&|$)/,'$15');
  }
  saveExample(route,item,'平台汇总成功（虚构数据）',200,'OK',
    {success:true,message:'OK',activeTenantId:null,...window,...data});
  add('test', ["pm.test('幂等指标响应符合预期', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.success).to.eql(true); pm.expect(body.windowMinutes).to.be.a('number'); pm.expect(body).to.have.property('" + field + "'); });"]);
}

function platformTokenInspectionContract(route, item, add) {
  if (route.method !== 'POST' || route.path !== '/sys/platform/token-debug/decode') return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.body.raw = JSON.stringify({token:variable('inspectionToken')},null,2);
  request.description = '使用有令牌诊断权限的平台会话，按当前策略完成必要的 TOTP 验证。启用 allowWrites 后前置脚本获取 CSRF。无路径或查询参数。'
    + '\n\nJSON 只传 token，必填非空字符串，最多 16384 个字符。填写由服务端信任的发行者签发且尚未过期的测试令牌。使用本地私有变量 inspectionToken。';
  addIdentityResponse(route, item, add, '令牌诊断成功（虚构数据）');
}

function frameworkErrorContract(route, item) {
  if (route.module !== 'framework' || route.path !== '/error') return;
  const request = item.request;
  const statuses = {GET:500,HEAD:401,OPTIONS:401,TRACE:405};
  const code = statuses[route.method] ?? 403;
  const status = {500:'Internal Server Error',401:'Unauthorized',405:'Method Not Allowed',403:'Forbidden'}[code];
  const timestamp = '2026-12-02T08:29:03.301Z';
  const body = code === 401 ? undefined : code === 500
    ? {timestamp,status:999,error:'None',message:'No message available'}
    : {timestamp,status:code,error:status,message:code===405?'TRACE method is not allowed':'Forbidden',path:'/error'};
  request.header.push(pair('Accept','application/json'));
  request.description = '框架错误分派入口。无业务路径参数、查询参数或请求体。应用内部错误分派时，HTTP 状态及响应字段取决于原始错误。'
    + '\n\n本地 dev 匿名直接访问时，' + route.method + ' 实测返回 ' + code
    + '。该示例用于识别直接访问行为。POST、PUT、PATCH 和 DELETE 的集合请求仍受发送保护。';
  saveExample(route,item,'匿名直接访问（本地响应格式）',code,status,body);
}

function actuatorContract(route, item) {
  if (route.module !== 'framework' || route.method !== 'GET') return;
  const notes = {
    '/actuator':'列出当前环境暴露的管理端点。',
    '/actuator/health':'查看应用总体健康状态。',
    '/actuator/health/**':'查看指定健康组或组件。路径参数 remainingPath 必填，按实际暴露的健康组或组件填写。',
    '/actuator/info':'查看当前实例公开的应用信息。',
    '/actuator/metrics':'查询当前实例已注册的指标名称，详情请求使用该名称。',
    '/actuator/metrics/{requiredMetricName}':'查看指标详情。路径参数 requiredMetricName 必填，从指标列表取得。可用重复的 tag 查询项按 key:value 筛选。',
    '/actuator/threaddump':'获取当前实例的线程快照。',
  }[route.path];
  if (!notes) return;
  const request = item.request;
  request.description = notes + '\n\n无请求体。主应用 dev 实例的匿名请求返回 401 和 Bearer 认证挑战。使用环境认可的管理端点访问凭据后再检查实际响应。';
  const [segment] = request.url.variable;
  if (segment) segment.value = segment.key === 'remainingPath' ? 'liveness' : 'jvm.memory.used';
  if (route.path === '/actuator/metrics/{requiredMetricName}') request.url.query.push({...pair('tag','area:heap'),disabled:true});
  saveExample(route,item,'未提供访问凭据（本地实测状态）',401,'Unauthorized');
  item.response.at(-1).header = [pair('WWW-Authenticate','Bearer resource_metadata="http://localhost:9000/.well-known/oauth-protected-resource"')];
}

function standaloneFormSessionContract(route, item, add) {
  if (route.module !== 'tiny-web' || !['/login','/logout'].includes(route.path)) return;
  const request = item.request;
  const login = route.path === '/login';
  const read = route.method === 'GET';
  request.description = '先设置 tinyWebBaseUrl，使用独立应用的同源 Cookie jar。无路径参数。';
  item.protocolProfileBehavior = {followRedirects:false};
  if (read) {
    request.header.push(pair('Accept','text/html'));
    request.description += login
      ? '\n\n打开默认登录表单。无必填查询参数或请求体。成功返回 200 HTML。从表单隐藏字段读取当前会话的 _csrf。'
      : '\n\n使用已登录会话打开退出确认页。无查询参数或请求体。成功返回 200 HTML。从表单隐藏字段读取当前会话的 _csrf。';
    saveExample(route,item,login?'登录表单（简化 HTML）':'退出表单（简化 HTML）',200,'OK');
    const example = item.response.at(-1);
    example.header = [pair('Content-Type','text/html')];
    example.body = '<form method="post" action="' + route.path + '">'
      + (login?'<input name="username"><input name="password" type="password">':'')
      + '<input type="hidden" name="_csrf" value="example-csrf"></form>';
    add('test', ["pm.test('独立应用返回表单', () => { pm.response.to.have.status(200); pm.expect(pm.response.headers.get('Content-Type')).to.include('text/html'); pm.expect(pm.response.text()).to.include('_csrf'); });"]);
  } else {
    const csrf = pair('_csrf',variable('tinyWebCsrf'));
    request.body = {mode:'urlencoded',urlencoded:login
      ? [pair('username',variable('tinyWebUsername')),pair('password',variable('tinyWebPassword')),csrf] : [csrf]};
    const location = login ? '/' : '/login?logout';
    request.description += '\n\n无查询参数。用同一 Cookie jar 先打开 GET ' + route.path + '，再以 URL 编码表单提交 _csrf。'
      + (login?'用户名 username 和密码 password 均必填，使用本地私有变量。':'退出当前会话。')
      + '临时启用 allowWrites 后发送。成功返回 302，Location 指向 ' + location + '。';
    saveExample(route,item,login?'表单登录成功':'表单退出成功',302,'Found');
    item.response.at(-1).header = [pair('Location','http://localhost:8080'+location)];
    add('test', ["pm.test('独立应用返回会话跳转', () => { pm.response.to.have.status(302); pm.expect(pm.response.headers.get('Location')).to.match(/"
      + (login ? "\\/$" : "\\/login\\?logout$") + "/); });"]);
  }
}

function standaloneJsonLoginContract(route, item, add) {
  if (route.module !== 'tiny-web' || route.method !== 'POST' || route.path !== '/authentication/login') return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.body.raw = JSON.stringify({userName:variable('tinyWebUsername'),password:variable('tinyWebPassword')},null,2);
  request.description = '独立 tiny-web 的 JSON 登录控制器。设置 tinyWebBaseUrl，并按应用安全链准备当前会话与 CSRF 后发送。无路径或查询参数。启用 allowWrites 后可发送。'
    + '\n\nJSON 传入非空字符串 userName 和 password，注意 userName 的大小写。凭据使用本地私有变量。若变量含 JSON 特殊字符，发送前确保正确转义。'
    + '\n\n控制器认证成功时返回 200。data.sessionId 是敏感的会话标识，示例使用占位值。当前实现的 data.accessToken 和 data.refreshToken 均为空字符串。';
  saveExample(route,item,'控制器认证成功（虚构数据）',200,'OK',
    {code:200,message:'操作成功',data:{accessToken:'',refreshToken:'',sessionId:'example-session-id'}});
  add('test', ["pm.test('独立应用登录返回控制器响应', () => { pm.response.to.have.status(200); const {code,data} = pm.response.json(); pm.expect(code).to.eql(200); pm.expect(data.sessionId).to.be.a('string'); pm.expect(data.accessToken).to.eql(''); pm.expect(data.refreshToken).to.eql(''); });"]);
}

function assetUsageSyncContract(route, item, add) {
  if (route.module !== 'tiny-web' || route.method !== 'POST' || route.path !== '/asset-sync/usage-location') return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.body.raw = JSON.stringify({dryRun:true},null,2);
  request.description = '先设置 tinyWebBaseUrl，并使用独立应用的已认证会话与该会话的 CSRF 请求头。无路径和查询参数。启用 allowWrites 后可发送。'
    + '\n\nJSON 可选。dataDate 是 YYYY-MM-DD 格式的日期，不得晚于当前日期，省略时使用服务端昨天日期。dryRun 为可选布尔值，后端默认 false。模板设置为 true，预览不更新资产，但仍会产出失败日志。'
    + '\n\n200 响应的 data 包含同步批次 ID syncRunId、处理日期、预览标记，以及源记录、匹配、缺失、待更新、已更新和日志行数。发现同一天存在重复资产编码时返回 400，先清理源数据。';
  const dataDate = '2026-12-01';
  saveExample(route,item,'同步预览成功（虚构数据）',200,'OK',{code:200,message:'操作成功',
    data:{syncRunId:'00000000-0000-4000-8000-000000000055',dataDate,dryRun:true,sourceRows:2,sourceDistinctAssets:2,
      matchedRows:1,targetNotFoundRows:1,targetDetailNotFoundRows:0,changedRows:1,updatedRows:0,loggedRows:1}},
    {dataDate,dryRun:true});
  add('test', ["pm.test('资产同步返回批次统计', () => { pm.response.to.have.status(200); const {code,data} = pm.response.json(); pm.expect(code).to.eql(200); pm.expect(data.syncRunId).to.be.a('string'); if (data.dryRun) pm.expect(data.updatedRows).to.eql(0); });"]);
}

function oidcLogoutContract(route, item) {
  if (!route.protocol || !['GET','POST'].includes(route.method) || !route.path.endsWith('/connect/logout')) return;
  const request = item.request;
  const fields = [pair('id_token_hint',variable('oidcIdToken')),
    pair('post_logout_redirect_uri',variable('oidcLogoutRedirectUri')),pair('state',variable('oidcLogoutState'))];
  if (route.method === 'GET') {
    request.url.query = fields;
    request.url.raw += '?' + fields.map(({key,value})=>key+'='+value).join('&');
  } else request.body = {mode:'urlencoded',urlencoded:fields};
  item.protocolProfileBehavior = {followRedirects:false};
  request.description = '从 OpenID 配置取得 end_session_endpoint，并使用同一发行者的会话 Cookie。带 issuerKey 的路径须填写对应发行者。'
    + '\n\n' + (route.method === 'GET' ? '使用查询参数，无请求体。' : '使用 URL 编码表单，无查询参数。')
    + 'id_token_hint 建议提供本次会话由同一发行者签发的 ID Token。post_logout_redirect_uri 可选，须为客户端已登记的退出回调。state 可选，用于与回调核对。使用本地私有变量保存令牌。'
    + '\n\nGET 和 POST 均可能结束当前会话，启用 allowWrites 后可发送。退出完成且回调获准时，查看 302 Location 并核对 state。';
  saveExample(route,item,'退出后跳转回调（占位数据）',302,'Found');
  item.response.at(-1).header = [pair('Location','https://client.example.invalid/signed-out?state=example-state')];
}

function oauthAuthorizationContract(route, item) {
  if (!route.protocol || !['GET','POST'].includes(route.method) || !route.path.endsWith('/oauth2/authorize')) return;
  const request = item.request;
  const start = route.method === 'GET';
  const client = pair('client_id',variable('clientId'));
  const scope = pair('scope','openid');
  request.description = '浏览器授权端点，使用同一发行者的会话。带 issuerKey 的路径须填写发现文档对应的发行者。'
    + '\n\n客户端须事先登记回调地址和授予范围。启用 allowWrites 后可发送。保留原始跳转响应以核对 Location。';
  if (route.module !== 'tiny-web') request.description += '\n\n平台按完整 issuer、注册客户端和稳定账号保存同意。历史同意记录缺少发行方与账号归属时，按客户端配置重新征求同意。';
  item.protocolProfileBehavior = {followRedirects:false};
  if (start) {
    request.url.query = [pair('response_type','code'),client,pair('redirect_uri',variable('redirectUri')),scope,
      pair('state',variable('oauthState')),pair('code_challenge',variable('oauthCodeChallenge')),pair('code_challenge_method','S256')];
    request.url.raw += '?' + request.url.query.map(({key,value})=>key+'='+value).join('&');
    if (route.module !== 'tiny-web') {
      request.url.query.push({...pair('resource','urn:tiny-platform:resource:numbering-api'),disabled:true});
      request.description += '\n\nresource 可选。省略时用户 Access Token 面向平台 HTTP API。调用编号服务时启用此参数，令牌将面向编号 API。一次授权选择一个资源。未知、空值或重复的 resource 在授权端点返回 invalid_target，有效回调通过 Location 接收错误及 state。';
    }
    request.description += '\n\n无请求体。查询参数 response_type 使用 code，client_id 为已登记客户端，redirect_uri 为其回调。scope 是空格分隔的范围，OIDC 请求包含 openid。state 使用本次请求的随机值。模板按 S256 提供 code_challenge，保存原始 verifier 供令牌交换。';
  } else {
    request.body = {mode:'urlencoded',urlencoded:[client,pair('state',variable('oauthConsentState')),scope]};
    request.description += '\n\n无查询参数。仅在发行者返回同意页时提交，按实际表单发送 client_id、同意页生成的 state 和获准的 scope 表单值。使用同一浏览器会话。';
  }
  request.description += '\n\n授权完成后，302 的 Location 指向登记回调并包含 code。核对回调 state 与原授权请求一致，再以 code 交换令牌。中间也可能先导航到登录或同意页。';
  saveExample(route,item,'授权完成后跳转回调（占位数据）',302,'Found');
  item.response.at(-1).header = [pair('Location','https://client.example.invalid/callback?code=example-code&state=example-state')];
  if (start && route.module !== 'tiny-web') {
    saveExample(route,item,'资源参数无效（占位数据）',302,'Found');
    const example = item.response.at(-1);
    example.header = [pair('Location','https://client.example.invalid/callback?error=invalid_target&state=example-state')];
    const resource = example.originalRequest.url.query.find(parameter => parameter.key === 'resource');
    resource.value = 'urn:tiny-platform:resource:unknown';
    delete resource.disabled;
    example.originalRequest.url.raw += '&resource=' + resource.value;
  }
}

function oauthCodeExchangeContract(route, item, add) {
  if (!route.protocol || route.method !== 'POST' || !route.path.endsWith('/oauth2/token')) return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  const fields = request.body.urlencoded;
  fields.find(field=>field.key==='grant_type').value = 'authorization_code';
  if (route.module !== 'tiny-web') {
    fields.push(
      {...pair('client_id',variable('clientId')),disabled:true},
      {...pair('resource','urn:tiny-platform:resource:numbering-api'),disabled:true}
    );
  }
  request.description = '从发行者发现文档获取 token_endpoint。无查询参数。'
    + (request.url.variable.length ? '路径参数 issuerKey 必填，使用同一发行者的路径段。' : '')
    + '\n\n模板演示授权码交换。使用 URL 编码表单。grant_type 固定为 authorization_code，code 填写同一客户端回调收到的新授权码。redirect_uri 必须与授权请求中的回调地址一致。授权请求使用 PKCE 时，code_verifier 必须是原始校验值。未使用 PKCE 时禁用该表单项。'
    + '\n\n模板使用 HTTP Basic。按客户端登记方式配置认证，并将凭据和授权码存放在本地私有变量。启用 allowWrites 后发送。'
    + (route.module === 'tiny-web' ? '' : '\n\n平台端的 OAuth client_id 按注册值精确匹配，包括大小写。填写协议 client_id，内部注册记录主键用于服务端关联。公开客户端使用 No Auth，在表单启用 client_id 并提供 PKCE verifier。当前授权服务器对公开客户端的授权码交换不返回 refresh_token，到期后重新授权。')
    + '\n\n成功返回 200 和 JSON，包含 access_token 和 token_type，expires_in 以秒计。是否返回 refresh_token 或 id_token 取决于授权流程和配置。示例使用占位令牌。'
    + '\n\nID Token 向发起认证的客户端证明登录身份。RP 验证完整 iss、签名、有效期、包含自身 client_id 的 aud，以及本次请求携带的 nonce。业务 API 使用 access_token。'
    + (route.module === 'tiny-web' ? '' : '用户 JWT Access Token 的 JOSE typ 为 at+jwt，aud 指向授权请求选定的资源，client_id 表示注册客户端。平台 API 和编号 API 分别验证自己的受众。令牌交换或续签时如提供 resource，必须与原授权一致。authorities 表达业务权限，roles 表达角色。amr 中 pwd 表示密码，otp 表示一次性密码。');
  saveExample(route,item,'授权码交换成功（占位令牌）',200,'OK',
    {access_token:'example-access-token',token_type:'Bearer',expires_in:300});
  item.response.at(-1).header.push(pair('Pragma','no-cache'));
  add('test', ["pm.test('授权码交换返回令牌响应', () => { pm.response.to.have.status(200); const body = pm.response.json(); pm.expect(body.access_token).to.be.a('string').and.not.be.empty; pm.expect(body.token_type).to.be.a('string'); });"]);
}

function oidcUserInfoContract(route, item, add) {
  if (!route.protocol || !['GET','POST'].includes(route.method)
    || !['/userinfo','/{issuerKey}/userinfo'].includes(route.path)) return;
  const request = item.request;
  request.header.push(pair('Accept','application/json'));
  request.description = '从同一发行者的 OpenID 配置获取 userinfo_endpoint。使用 openid 授权流程签发的访问令牌，将令牌放入本地私有变量 oidcAccessToken。模板通过 Authorization 使用 Bearer 认证。无查询参数和请求体。'
    + (request.url.variable.length ? '路径参数 issuerKey 必填，填写发现文档中对应的发行者路径段。' : '')
    + (route.method === 'POST' ? '集合启用 allowWrites 后才会发送 POST。' : '')
    + '\n\n成功返回 200 和用户声明。客户端以发行者 iss 和固定的 sub 识别账号。账号改名后 sub 保持原值。客户端应核对本次 UserInfo 的 sub 与同一授权的 ID Token 完全一致。其他声明按已授予范围和服务端配置返回。';
  saveExample(route,item,'用户声明（虚构数据）',200,'OK',{sub:'example-subject'});
  add('test', ["pm.test('UserInfo 返回主体标识', () => { pm.response.to.have.status(200); pm.expect(pm.response.json().sub).to.be.a('string').and.not.be.empty; });"]);
}

function oauthTokenManagementContract(route, item, add) {
  if (!route.protocol || route.method !== 'POST') return;
  const introspection = route.path.endsWith('/oauth2/introspect');
  if (!introspection && !route.path.endsWith('/oauth2/revoke')) return;
  const request = item.request;
  request.description = '使用该发行者已登记的客户端认证方式。模板使用 HTTP Basic，通过本地私有变量 clientId 和 clientSecret 提供凭据。无查询参数。';
  if (request.url.variable.length) request.description += '路径参数 issuerKey 必填，从发行者发现文档取得。';
  request.description += '\n\nURL 编码表单中 token 必填，填入本地 protocolToken。token_type_hint 可省略，常用 access_token 或 refresh_token。启用 allowWrites 后发送。'
    + (introspection ? '\n\n成功返回 200，active 为布尔值。令牌无效时可返回 active=false。'
      : '\n\n成功返回 200 和空响应体。无效令牌也可返回 200。请使用专门签发的测试令牌，以免撤销正在使用的凭据。');
  request.body.urlencoded.find(field=>field.key==='token_type_hint').description = '可选，令牌类型提示';
  if (introspection) request.header.push(pair('Accept','application/json'));
  saveExample(route,item,introspection?'令牌非活动':'撤销响应',200,'OK',introspection?{active:false}:undefined);
  add('test', ["pm.test('令牌管理响应符合协议', () => { pm.response.to.have.status(200); "
    + (introspection ? "pm.expect(pm.response.json().active).to.be.a('boolean');" : "pm.expect(pm.response.text()).to.eql('');") + " });"]);
}

function oauthJwksContract(route, item, add) {
  if (!['framework','tiny-web'].includes(route.module) || route.method !== 'GET'
    || !['/oauth2/jwks','/{issuerKey}/oauth2/jwks'].includes(route.path)) return;
  const request = item.request;
  const [issuer] = request.url.variable;
  if (issuer) issuer.value = 'example';
  request.header.push(pair('Accept','application/json'));
  request.description = '公开的签名公钥集合，无查询参数和请求体。'
    + (issuer ? '路径参数 issuerKey 必填，使用目标发行者的路径段。' : '从发现响应的 jwks_uri 取得当前环境的端点。')
    + '\n\n成功返回 200 和 keys 数组。RSA 公钥的 kty 为 RSA，kid 为密钥标识，n 和 e 分别是 Base64URL 编码的模数和指数。按实际令牌头的 kid 选择公钥。示例中的 n 是格式占位符。';
  if (route.module === 'tiny-web') request.description += '\n\n先将 tinyWebBaseUrl 设置为独立应用地址。';
  saveExample(route,item,'RSA 公钥集合（格式示例）',200,'OK',
    {keys:[{kty:'RSA',kid:'example-key',n:'exampleModulus',e:'AQAB'}]});
  add('test', ["pm.test('JWKS 返回公开签名密钥', () => { pm.response.to.have.status(200); const keys = pm.response.json().keys; pm.expect(keys).to.be.an('array'); for (const key of keys) { pm.expect(key.kty).to.be.a('string'); pm.expect(key).not.to.have.property('d'); } });"]);
}

function oauthDiscoveryContract(route, item, add) {
  if (!['framework','tiny-web'].includes(route.module) || route.method !== 'GET' || !route.path.includes('/.well-known/')) return;
  const standalone = route.module === 'tiny-web';
  const resource = route.path.includes('oauth-protected-resource');
  const oidc = route.path.includes('openid-configuration');
  if (!resource && !oidc && !route.path.includes('oauth-authorization-server')) return;
  const request = item.request;
  const [segment] = request.url.variable;
  if (segment) segment.value = 'example';
  const base = (standalone?'http://localhost:8080':'http://localhost:9000') + (segment ? '/example' : '');
  request.header.push(pair('Accept','application/json'));
  request.description = '公开发现请求，无查询参数及请求体。' + (segment
    ? '路径参数 ' + segment.key + ' 必填。用于发现指定' + (resource?'资源':'发行者') + '路径的元数据。'
    : '无需填写路径参数。') + '\n\n成功返回 200 和 JSON。' + (resource
    ? 'resource 标识资源地址，bearer_methods_supported 描述访问令牌传递方式。'
      + (standalone ? '' : '主平台通过 Bearer 请求头接收令牌，tls_client_certificate_bound_access_tokens 为 false。授权请求的 resource 参数使用已登记的资源 URN。')
    : 'issuer 标识发行者。authorization_endpoint、token_endpoint 和 jwks_uri 指向当前环境的协议端点。');
  const response = resource ? {resource:base,bearer_methods_supported:['header'],tls_client_certificate_bound_access_tokens:standalone}
    : {issuer:base,authorization_endpoint:base+'/oauth2/authorize',token_endpoint:base+'/oauth2/token',
      jwks_uri:base+'/oauth2/jwks',code_challenge_methods_supported:['S256'],response_types_supported:['code'],
      ...(oidc?{userinfo_endpoint:base+'/userinfo',end_session_endpoint:base+'/connect/logout',scopes_supported:['openid']}: {})};
  if (standalone) request.description += '\n\n先将 tinyWebBaseUrl 设置为独立应用地址。授权服务器配置的 issuer 为 http://localhost:8080。';
  saveExample(route,item,standalone?'独立应用发现响应（主要字段）':'本地发现响应（主要字段）',200,'OK',response);
  add('test', ["pm.test('发现端点返回元数据', () => { pm.response.to.have.status(200); pm.expect(pm.response.json()."
    + (resource?'resource':'issuer') + ").to.be.a('string'); });",
    ...(resource && !standalone ? ["pm.test('资源元数据声明 Bearer 令牌能力', () => { const body = pm.response.json(); pm.expect(body.bearer_methods_supported).to.include('header'); pm.expect(body.tls_client_certificate_bound_access_tokens).to.equal(false); });"] : [])]);
}

function requestItem(route, model) {
  const owner = model.declared(route);
  const request = { method: route.method, header: [], auth: { type: 'noauth' } };
  const base = variable(route.module === 'tiny-web' ? 'tinyWebBaseUrl' : 'baseUrl');
  const path = normalizePath(route.path);
  const url = { raw: base + path, host: [base], path: path === '/' ? [] : path.replace(/^\/+/, '').split('/'), query: [],
    variable: [...path.matchAll(/:(\w+)/g)].map(([, key]) => pair(key, variable(key))) };
  const pathParameters = new Map(route.parameters.flatMap(parameter => {
    const binding = annotation(parameter,'PathVariable');
    return binding ? [[binding.name ?? binding.value ?? parameter.name,parameter.type]] : [];
  }));
  for (const parameter of url.variable) {
    const type = pathParameters.get(parameter.key);
    const constraint = [...route.path.matchAll(/\{([^}:]+):([^}]+)\}/g)]
      .find(([,name])=>name===parameter.key)?.[2];
    parameter.description = ['必填',type && 'Java 类型 ' + type,constraint && '路径匹配 ' + constraint].filter(Boolean).join(' · ');
  }
  const description = [route.description || route.method + ' ' + route.path];
  if (!route.protocol && route.module !== 'tiny-web' && route.module !== 'framework') {
    description.push(['GET','HEAD','OPTIONS'].includes(route.method)
      ? 'Web 调用使用同源会话 Cookie。是否允许访问取决于当前作用域和接口授权。'
      : 'Web 调用使用同源会话 Cookie 和该会话的 CSRF token。是否允许操作取决于当前作用域和接口授权。');
  }
  if (route.conditions.length) description.push('启用条件：' + quotes(describeJson(route.conditions)));
  if (route.deprecated) description.push('已标注 Deprecated；替代入口需按源码说明核对。');
  const form = [];
  for (const param of route.parameters) {
    for (const kind of ['RequestParam','RequestHeader','CookieValue','RequestPart']) {
      const meta = annotation(param, kind);
      if (!meta) continue;
      let key = meta.name ?? meta.value ?? param.name;
      if (typeof key === 'object') {
        if (key.expression !== 'HttpHeaders.IF_NONE_MATCH') throw new Error('Unresolved parameter: ' + key.expression);
        key = 'If-None-Match';
      }
      const optional = meta.required === false || param.type.startsWith('Optional<');
      const requirement = meta.defaultValue != null ? '可选，默认 ' + String(meta.defaultValue) : optional ? '可选' : '必填';
      const field = { key, value: meta.defaultValue == null ? variable(key) : String(meta.defaultValue),
        description: [param.type, meta.defaultValue != null ? '可选，默认 ' + String(meta.defaultValue)
          : optional ? '可选' : '必填'].join(' · '),
        disabled: optional && meta.defaultValue == null };
      const file = { key, type: 'file', src: [] };
      if (kind === 'RequestParam') {
        if (param.type.includes('Map<') && !('name' in meta) && !('value' in meta)) continue;
        if (param.type.includes('MultipartFile')) {
          form.push(file);
          description.push('表单文件 ' + quotes(key) + '（' + requirement + '）。');
        } else {
          url.query.push(field);
          description.push('查询参数 ' + quotes(key) + '（' + field.description + '）。');
        }
      } else if (kind === 'RequestHeader') {
        request.header.push(field);
        description.push('请求头 ' + quotes(key) + '（' + field.description + '）。');
      } else if (kind === 'CookieValue') {
        description.push('Cookie ' + quotes(key) + '（' + requirement + '）。');
      } else if (kind === 'RequestPart') {
        form.push(param.type.includes('MultipartFile') ? file : { ...field, type: 'text' });
        description.push('表单字段 ' + quotes(key) + '（' + field.description + '）。');
      }
    }
    const body = annotation(param, 'RequestBody');
    if (body) {
      request.body = { mode: 'raw', raw: JSON.stringify(model.sample(param.type, owner), null, 2), options: { raw: { language: 'json' } } };
      request.header.push(pair('Content-Type', 'application/json'));
      description.push('JSON 请求体' + (body.required === false ? '可省略。' : '必填。'));
      const fields = model.fields(param.type, owner);
      if (fields.length) description.push('JSON 字段（Java 类型及源码声明）\n' + fields.join('\n'));
    }
    if (annotation(param, 'ModelAttribute')) {
      for (const field of model.resolve(param.type, owner)?.fields ?? []) {
        if (!field.modifiers.includes('static')) url.query.push({ ...pair(field.name, variable(field.name)), disabled: true, description: field.type });
      }
    }
    if (param.type.endsWith('Pageable')) {
      const meta = annotation(param, 'PageableDefault') ?? {};
      for (const [key, fallback] of [['page',0],['size',10]]) {
        if (!url.query.some(q => q.key === key)) url.query.push(pair(key, String(meta[key] ?? fallback)));
      }
    }
  }
  if (form.length) request.body = { mode: 'formdata', formdata: form };
  if (route.protocol) protocolBody(route, request);
  if (url.variable.length) description.push('路径参数\n' + url.variable.map(({key,description}) => '- ' + quotes(key) + '（' + description + '）').join('\n'));
  if (!request.body) description.push('此请求模板未配置请求体。');
  const query = url.query.filter(q => !q.disabled).map(q => q.key + '=' + q.value);
  if (query.length) url.raw += '?' + query.join('&');
  request.url = url;
  request.description = description.join('\n\n');
  const item = { id: uuid(route.id), name: route.method + ' ' + route.path, request, response: [] };
  const add = (listen, exec) => (item.event ??= []).push({ listen, script: { type: 'text/javascript', exec } });
  if (route.method === 'POST' && route.path === '/login' && route.module !== 'tiny-web') {
    add('prerequest', [csrfBefore]);
  } else if (!['GET','HEAD','OPTIONS'].includes(route.method) || route.requiresOptIn) {
    const web = route.module !== 'tiny-web' && (!route.protocol || route.path.startsWith('/auth/'));
    add('prerequest', [guard, web ? 'else { ' + csrfBefore + ' }' : protocolBefore]);
  }
  if (route.path === '/csrf' && route.method === 'GET') add('test', csrfAfter);
  sessionContract(route, item, add);
  totpManagementContract(route, item, add);
  selfIdentityContract(route, item, add);
  tenantProfileContract(route, item, add);
  identityProvisionContract(route, item, add);
  globalIdentityContract(route, item, add);
  platformPasswordResetContract(route, item, add);
  globalIdentityDeletionContract(route, item, add);
  avatarContract(route, item, add);
  dictionaryReadContract(route, item, add);
  dictionaryWriteContract(route, item, add);
  auditContract(route, item, add);
  exportContract(route, item, add);
  platformUserContract(route, item, add);
  membershipContract(route, item, add);
  tenantUserContract(route, item, add);
  platformRoleApprovalContract(route, item, add);
  roleCatalogContract(route, item, add);
  tenantRoleContract(route, item, add);
  roleGrantEditorContract(route, item, add);
  permissionDirectoryContract(route, item, add);
  navigationReadContract(route, item, add);
  menuWriteContract(route, item, add);
  resourceReferenceContract(route, item, add);
  carrierDirectoryContract(route, item, add);
  workloadDependencyContract(route, item);
  operationVerificationContract(route, item, add);
  tenantDirectoryContract(route, item, add);
  tenantProvisionContract(route, item, add);
  workflowDefinitionContract(route, item, add);
  workflowRuntimeContract(route, item, add);
  workflowDisabledContract(route, item, add);
  workflowModelContract(route, item, add);
  workflowStartContract(route, item, add);
  workflowAccessSnapshotContract(route, item, add);
  schedulingInfrastructureContract(route, item, add);
  schedulingAuditContract(route, item, add);
  executionHandlerControlContract(route, item, add);
  schedulingRunControlContract(route, item, add);
  schedulingRuntimeReadContract(route, item, add);
  schedulingTriggerContract(route, item, add);
  schedulingVersionViewportContract(route, item, add);
  schedulingVersionWriteContract(route, item, add);
  schedulingChainDirectoryContract(route, item, add);
  schedulingTaskDirectoryContract(route, item, add);
  schedulingTaskTypeContract(route, item, add);
  organizationContract(route, item, add);
  policyProposalContract(route, item, add);
  workloadSourceContract(route, item, add);
  oauthDiscoveryContract(route, item, add);
  oauthJwksContract(route, item, add);
  oauthTokenManagementContract(route, item, add);
  oidcUserInfoContract(route, item, add);
  oauthCodeExchangeContract(route, item, add);
  oauthAuthorizationContract(route, item);
  oidcLogoutContract(route, item);
  assetUsageSyncContract(route, item, add);
  standaloneJsonLoginContract(route, item, add);
  standaloneFormSessionContract(route, item, add);
  actuatorContract(route, item);
  frameworkErrorContract(route, item);
  platformTokenInspectionContract(route, item, add);
  idempotentMetricsContract(route, item, add);
  idempotentConsoleReadContract(route, item, add);
  idempotentConsoleWriteContract(route, item, add);
  idempotentTokenContract(route, item, add);
  idempotentExecuteContract(route, item, add);
  authorizationEventsContract(route, item);
  demoExportUsageReadContract(route, item, add);
  demoExportUsageConfirmationContract(route, item, add);
  demoExportUsageGenerationContract(route, item, add);
  demoExportUsageReservationContract(route, item, add);
  sessionManagementContract(route, item, add);
  numberingInterventionContract(route, item, add);
  numberingReadContract(route, item, add);
  numberingMediaContract(route, item, add);
  numberingRuleLifecycleContract(route, item, add);
  request.description += '\n\n实现来源：' + quotes(route.source + ':' + route.line)
    + '。路由登记状态：' + route.runtimeStatus + '。';
  return item;
}

export function httpCollections(inventory, classes) {
  const model = types(classes);
  const tree = {}, coverage = [], scenarioSources = new Map();
  const demoMaintenance = [], demoDelivery = [];
  const demoFolderPath = '平台控制面/导出测试数据';
  const demoAlias = (item, label = item.name) => ({ ...structuredClone(item),
    id: uuid(demoFolderPath + '/' + item.id + '/' + label), name: label, response: [] });
  const sessionScope = '认证与本人会话';
  const scenarioDefinitions = [
    ...sessionScenarios, ...oauthScenarios,
    ...exportTestDataScenarios.map(scenario => ({...scenario, scope:'平台控制面'})),
  ];
  const scenarioKeys = new Set(scenarioDefinitions.flatMap(({steps}) => steps.map(({key}) => key)));
  for (const route of inventory.routes) {
    const [scope, domain, resource] = group(route);
    const item = requestItem(route, model);
    const key = route.method + ' ' + route.path;
    if (route.module === 'tiny-export') {
      if (route.path === '/demo/export-usage' || route.path.startsWith('/demo/export-usage/')) {
        const target = /^\/demo\/export-usage\/(reserve|reservations|generate)(?:\/|$)/.test(route.path)
          ? demoDelivery : demoMaintenance;
        target.push(demoAlias(item));
        if (route.path.startsWith('/demo/export-usage/prepare/{verb:') || route.path.startsWith('/demo/export-usage/commit/{verb:')) {
          const preparing = route.path.includes('/prepare/');
          for (const [verb, title, items] of [['generate', '生成测试数据', demoDelivery], ['bulk-delete', '批量删除已选记录', demoMaintenance]]) {
            const operation = demoAlias(item, title + (preparing ? ' · 预检' : ' · 提交'));
            const url = operation.request.url;
            url.raw = url.raw.replace(':verb', verb);
            url.path[url.path.length - 1] = verb;
            url.variable = url.variable.filter(param => param.key !== 'verb');
            if (preparing) {
              const input = verb === 'generate' ? {...generationInputSchema.examples[0],clearExisting:false}
                : {targets:[{id:variable('demoUsageId'),revision:variable('demoUsageRevision')}]};
              operation.request.body.raw = JSON.stringify({commandId:variable('demoCommandId'),
                expectedActorId:variable('demoActorId'),expectedScopeType:'PLATFORM',expectedScopeId:null,input},null,2);
            }
            operation.request.description = title + (preparing ? '。预检后记录 commandId 和 previewId，使用同一会话提交。' : '。输入对应预检返回的 commandId 和 previewId。');
            items.push(operation);
          }
        }
      } else if (route.path.startsWith('/export/') || route.path.startsWith('/platform/export/tasks')) {
        demoDelivery.push(demoAlias(item));
      }
    }
    if (scenarioKeys.has(key) && route.module !== 'tiny-web') scenarioSources.set(key, item);
    (((tree[scope] ??= {})[domain] ??= {})[resource] ??= []).push(item);
    coverage.push({ routeId: route.id, requestId: item.id, collection: scope, folder: domain + '/' + resource });
  }
  const folder = (name, path, item) => ({ id: uuid(path), name, item });
  const sorted = object => Object.entries(object).sort(([a],[b]) => compare(a,b));
  const scenarioFolders = new Map();
  for (const {scope = sessionScope, name, description, steps} of scenarioDefinitions) {
    const items = steps.map(({key, idSuffix, label, checks = [], mode, configure}, index) => {
      const item = structuredClone(scenarioSources.get(key));
      item.id = uuid(name + '/' + key + (idSuffix ?? ''));
      item.name = (index + 1) + '. ' + (label ? label + '：' : '') + key;
      item.response = [];
      if (mode === 'logout') {
        const before = item.event.find(({listen}) => listen === 'prerequest');
        before.script.exec = [csrfBefore];
        item.request.description += '\n\n此步骤用于结束 Runner 中刚建立的会话，自动获取新的 CSRF。';
      }
      if (mode === 'unauthorized') {
        item.event = [];
        item.protocolProfileBehavior = {followRedirects:false};
        item.request.description = '复用本次运行的 Cookie jar，确认注销后接口返回 401。';
      }
      configure?.(item);
      if (checks.length) item.event.push({listen:'test', script:{type:'text/javascript', exec:checks}});
      return item;
    });
    if (!scenarioFolders.has(scope)) scenarioFolders.set(scope, []);
    scenarioFolders.get(scope).push({...folder(name, scope + '/' + name, items), description});
  }
  const flowRequests = createExportFlowRequests();
  const flowRequestIds = flowRequests.map(({id}) => id);
  const completeDemoFlow = flowRequests.map(item => demoAlias(item));
  const demoFolder = folder('导出测试数据', demoFolderPath, [
    folder('数据维护', demoFolderPath + '/数据维护', demoMaintenance),
    folder('生成与导出', demoFolderPath + '/生成与导出', demoDelivery),
    {...folder('完整用例', demoFolderPath + '/完整用例', completeDemoFlow),
      description:'沿用 100/101 行 Native Flow 的请求与验证逻辑。生成本轮样本，导出并校验 XLSX，然后精确批量删除并回查清零。按同步或异步分支运行。'},
  ]);
  return {
    coverage: { sourceDigest: inventory.sourceDigest, requests: coverage,
      scenarioRequestIds: [...scenarioFolders.values()].flat().flatMap(({item}) => item.map(step => step.id))
        .concat(flowRequestIds),
      aliasRequestIds: [...demoMaintenance, ...demoDelivery, ...completeDemoFlow].map(({id}) => id) },
    collections: Object.entries(tree).map(([scope, domains]) => ({
    info: { _postman_id: uuid(scope), name: 'tiny-platform · ' + scope,
      schema: 'https://schema.getpostman.com/json/collection/v2.1.0/collection.json',
      description: '由当前 Java 源码与真实 dev 路由清单生成。按业务域/资源归档；来源见 postman/inventory/all-http-routes.json。写请求默认跳过，单次明确执行前设置 allowWrites=true 并准备清理措施。路由登记核验不代表所有业务操作已执行。' },
    variable: [pair('baseUrl','http://localhost:9000'),pair('tinyWebBaseUrl',''),pair('allowWrites','false')],
    item: [
      ...sorted(domains).map(([domain, resources]) => folder(domain, scope + '/' + domain,
        sorted(resources).map(([name, items]) => folder(name, scope + '/' + domain + '/' + name, items)))),
      ...(scenarioFolders.get(scope) ?? []),
      ...(scope === '平台控制面' ? [demoFolder] : []),
      ...(scope === '平台控制面' ? [{...folder(exportFlowRequestFolderName,
        scope + '/' + exportFlowRequestFolderName, flowRequests),
        description:'供 Postman Native Flow 选择的 100/101 行导出请求。脚本仅在 tiny-platform dev 环境及 localhost:9000 运行，并使用本地环境凭据。'}] : []),
    ],
    }))
  };
}
const workbenchChecks = new Map([
  ['POST /login', [
    "const location = pm.response.headers.get('Location') || '';",
    "const entersWorkbench = pm.response.code === 302 && /^(?:https?:\\/\\/[^/]+)?\\/$/.test(location);",
    "pm.test('登录重定向到工作台', () => { pm.expect(entersWorkbench, '预期 302 至 /，请检查凭据或 TOTP 要求').to.be.true; });",
    "if (!entersWorkbench) pm.execution.setNextRequest(null);",
  ]],
  ['GET /sys/users/current', [
    "pm.test('当前账号是 platform_admin，活动作用域是 PLATFORM', () => { pm.response.to.have.status(200); const user = pm.response.json(); pm.expect(user.username).to.eql('platform_admin'); pm.expect(user.activeScopeType).to.eql('PLATFORM'); });",
  ]],
  ['GET /self/security/status', [
    "pm.test('当前会话无需完成 TOTP', () => { pm.response.to.have.status(200); pm.expect(pm.response.json().requireTotp).to.eql(false); });",
  ]],
  ['GET /sys/menus/tree', [
    "pm.test('当前作用域的菜单树可加载', () => { pm.response.to.have.status(200); pm.expect(pm.response.json()).to.be.an('array'); });",
  ]],
]);
const parallelWorkbenchReads = [
  "if (entersWorkbench) {",
  "  const reads = [",
  "    ['/sys/users/current', body => { pm.expect(body.username).to.eql('platform_admin'); pm.expect(body.activeScopeType).to.eql('PLATFORM'); }],",
  "    ['/self/security/status', body => pm.expect(body.requireTotp).to.eql(false)],",
  "    ['/sys/menus/tree', body => pm.expect(body).to.be.an('array')],",
  "  ];",
  "  for (const [path, check] of reads) {",
  "    pm.sendRequest({ method: 'GET', url: pm.variables.replaceIn('{{baseUrl}}' + path), header: { Accept: 'application/json' } }, (error, response) => {",
  "      pm.test('并发 GET ' + path + ' 返回 200 且响应符合预期', () => {",
  "        pm.expect(error).to.not.exist;",
  "        pm.expect(response).to.have.property('code', 200);",
  "        check(response.json());",
  "      });",
  "    });",
  "  }",
  "}",
];
const logoutSteps = [
  {key:'POST /auth/logout', mode:'logout'},
  {key:'GET /sys/users/current', idSuffix:'/after-logout', label:'注销后', mode:'unauthorized', checks:[
    "pm.test('注销后同一 Cookie jar 请求返回 401', () => { pm.response.to.have.status(401); });",
  ]},
];
const approvalDetailKey = 'GET /platform/role-assignment-requests/{id}';
const savedApprovalDetail = {
  key:approvalDetailKey, label:'读回已生效申请',
  configure(item) {
    item.request.url.variable.find(parameter => parameter.key === 'id').value = variable('approvalEvidenceId');
  },
  checks:[
    "pm.test('指定申请已生效且由独立审批人批准', () => { const row = pm.response.json(); pm.expect(String(row.id)).to.eql(pm.variables.get('approvalEvidenceId')); pm.expect(row.status).to.eql('APPLIED'); pm.expect(row.requestedBy).to.exist; pm.expect(row.reviewedBy).to.exist; pm.expect(String(row.reviewedBy)).to.not.eql(String(row.requestedBy)); });",
  ],
};
const approvalReadback = {
  name:'用例 · 平台审批终态与会话隔离',
  description:'以平台账号登录后读取已生效的专用 dev 申请，核对发起人与审批人不同。注销后用同一 Cookie jar 重读详情，预期 401。本用例只读审批业务数据。',
  steps:[
    {key:'POST /login', label:'建立审批读取会话', checks:workbenchChecks.get('POST /login')},
    {key:'GET /sys/users/current', label:'确认审批读取会话', checks:workbenchChecks.get('GET /sys/users/current')},
    savedApprovalDetail,
    {...logoutSteps[0],label:'结束审批读取会话'},
    {
      ...savedApprovalDetail, label:'注销后重读申请', idSuffix:'/after-logout',
      configure(item) {
        savedApprovalDetail.configure(item);
        item.event = [];
        item.protocolProfileBehavior = {followRedirects:false};
      },
      checks:["pm.test('注销后不能读取审批详情', () => pm.response.to.have.status(401));"],
    },
  ],
};
const sessionScenarios = [
  approvalReadback,
  {
    name:'用例 · 平台角色审批写入与精确撤销',
    description:'仅在 localhost dev 对专用账号 3290 的低风险测试角色 4093 运行整组。配置本机申请人、独立审批人和普通租户账号凭据，使用仅本机启用的 approvalLifecycleEnabled。验证通过后精确撤销本轮分配。测试授权设置短时截止。',
    steps:approvalLifecycleSteps(),
  },
  {
    name: '用例 · 平台登录到工作台并注销',
    description: '使用 tiny-platform dev 在 Collection Runner 中运行此文件夹。使用已有的本地账号凭据，只登录一次。整轮共享同一个 Cookie jar，验证账号、作用域、MFA 状态和菜单树。登录及注销前自动获取 CSRF，注销后身份接口应返回 401。',
    steps: [
      ...[...workbenchChecks].map(([key, checks]) => ({key, checks})),
      ...logoutSteps,
    ],
  },
  {
    name: '用例 · 登录后并发读取工作台接口',
    description: '使用 tiny-platform dev 在 Collection Runner 中运行此文件夹。只提交一次登录。登录后响应脚本通过同一 Cookie jar 并发读取当前用户、MFA 状态和菜单树。三个响应均须返回 200。Runner 等三个请求完成后再注销，随后验证当前用户接口返回 401。',
    steps: [
      {key:'POST /login', label:'登录并发读取', checks:[
        ...workbenchChecks.get('POST /login'), ...parallelWorkbenchReads,
      ]},
      ...logoutSteps,
    ],
  },
];
const guard = "if (pm.variables.get('allowWrites') !== 'true') { pm.execution.skipRequest(); }";
const csrfBefore = "pm.sendRequest({url: pm.variables.replaceIn('{{baseUrl}}/csrf'), method: 'GET'}, function (error, response) { if (error || !response || response.code !== 200) { pm.execution.skipRequest(); throw new Error('Cannot obtain CSRF token for this session'); } const token = response.json(); if (!token.headerName || !token.token) { pm.execution.skipRequest(); throw new Error('Invalid CSRF response'); } pm.request.headers.upsert({key: token.headerName, value: token.token}); });";
const protocolBefore = "else if (pm.variables.get('csrfToken') && pm.variables.get('csrfHeaderName')) { pm.request.headers.upsert({key: pm.variables.get('csrfHeaderName'), value: pm.variables.get('csrfToken')}); }";
const csrfAfter = [
                "pm.test('CSRF endpoint returns token and header name', function () { pm.response.to.have.status(200); const b = pm.response.json(); pm.expect(b.token).to.be.a('string').and.not.empty; pm.expect(b.headerName).to.be.a('string').and.not.empty; });",
                "if (pm.response.code === 200) { const b = pm.response.json(); pm.variables.set('csrfToken', b.token); pm.variables.set('csrfHeaderName', b.headerName); }"
];

const oauthInput = name => variable(name);
const oauthStatus = (name, status, detail = '') =>
  ["pm.test(" + JSON.stringify(name) + ", () => { pm.response.to.have.status(" + status + "); " + detail + " });"];
const oauthBearer = (key, token, status, name, detail, label) => ({
  key, label, idSuffix: '/' + token, checks: oauthStatus(name, status, detail),
  configure(item) {
    item.event = [];
    item.request.auth = {type:'bearer', bearer:[{key:'token',type:'string',value:oauthInput(token)}]};
    item.protocolProfileBehavior = {followRedirects:false,disableCookies:true};
  },
});
function oauthRefresh(token, status, label, checks) {
  return {
    key:'POST /oauth2/token', idSuffix:'/' + label, label,
    checks:[...oauthStatus(label, status), ...checks],
    configure(item) {
      item.event = [{listen:'prerequest',script:{type:'text/javascript',exec:[guard]}}];
      item.request.auth = {type:'basic',basic:[
        {key:'username',type:'string',value:oauthInput('oauthRegressionClientId')},
        {key:'password',type:'string',value:oauthInput('oauthRegressionClientSecret')},
      ]};
      item.request.body = {mode:'urlencoded',urlencoded:[
        pair('grant_type','refresh_token'),pair('refresh_token',oauthInput(token)),
      ]};
      item.request.description = '使用本地私有机密客户端和已签发的刷新令牌。开启 allowWrites 后运行。';
    },
  };
}
const subjectCheck = "pm.expect(pm.response.json().sub).to.eql(pm.variables.get('oauthExpectedSubject'));";
const invalidGrantCheck = "pm.expect(pm.response.json().error).to.eql('invalid_grant');";
const oauthScenarios = [
  {
    name:'用例 · OAuth 资源受众隔离',
    description:'从同一 issuer 取得平台令牌、编号令牌及 ID Token，仅填本地私有值。oauthExpectedSubject 取自同一授权的 ID Token。编号 gRPC 验证使用现有 gRPC 集合的 ListRegulatoryEntries。',
    steps:[
      oauthBearer('GET /sys/users/current','oauthPlatformAccessToken',200,'平台令牌可访问当前用户'),
      oauthBearer('GET /userinfo','oauthPlatformAccessToken',200,'UserInfo 与 ID Token 的 sub 一致',subjectCheck),
      oauthBearer('GET /sys/users/current','numberingGrpcToken',401,'编号令牌不能访问平台 API'),
      oauthBearer('GET /userinfo','numberingGrpcToken',401,'编号令牌不能访问 UserInfo'),
      oauthBearer('GET /sys/users/current','oauthRegressionIdToken',401,'ID Token 不能访问平台 API'),
    ],
  },
  {
    name:'用例 · OAuth 机密客户端续签',
    description:'先用专用机密客户端完成授权码交换，将初始刷新令牌填入本地 oauthInitialRefreshToken。每轮使用新令牌，开启 allowWrites。用例轮转令牌并验证旧令牌不可重放。',
    steps:[
      oauthRefresh('oauthInitialRefreshToken',200,'刷新令牌轮转',[
        "pm.test('刷新返回新的 Access Token 和 Refresh Token', () => { const token = pm.response.json(); pm.expect(token.access_token).to.be.a('string').and.not.empty; pm.expect(token.refresh_token).to.be.a('string').and.not.empty; pm.expect(token.refresh_token).to.not.eql(pm.variables.get('oauthInitialRefreshToken')); });",
      ]),
      oauthRefresh('oauthInitialRefreshToken',400,'拒绝旧刷新令牌',oauthStatus('旧刷新令牌失效',400,invalidGrantCheck)),
    ],
  },
  {
    name:'用例 · OAuth 改名后主体与续签校验',
    description:'在 tiny-platform dev 的 Runner 中运行整组。使用本地已配置的专用账号及已有同意记录，自动登录、改名、静默授权、校验旧令牌及恢复原名。最后一步负责失败后的恢复。',
    steps: oauthRenameSteps(),
  },
];
