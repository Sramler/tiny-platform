import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

export const verbs = ['GET', 'HEAD', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS', 'TRACE'];
export const hash = data => createHash('sha256').update(data).digest('hex');
export const compare = (a, b) => a < b ? -1 : a > b ? 1 : 0;
export const sortBy = (...keys) => (a, b) => keys.reduce((order, key) => order || compare(a[key], b[key]), 0);
const short = name => name.split('.').at(-1);
export const annotation = (node, name) => node.annotations.find(a => short(a.name) === name)?.args;
const list = value => Array.isArray(value) ? value : [value];
const qualifiers = ['params', 'headers', 'consumes', 'produces'];
const mappings = Object.fromEntries(verbs.filter(v => v !== 'TRACE').map(v => [v[0] + v.slice(1).toLowerCase() + 'Mapping', v]));
mappings.RequestMapping = null;

function mapping(node) {
  const found = node.annotations.filter(a => Object.hasOwn(mappings, short(a.name)));
  if (found.length > 1) throw new Error('Multiple mapping annotations: ' + node.name);
  if (!found.length) return null;
  const { name, args } = found[0];
  const paths = list(args.path ?? args.value ?? '');
  if (paths.some(p => typeof p !== 'string')) throw new Error('Unresolved mapping path: ' + node.name);
  const verb = mappings[short(name)];
  return { paths, methods: verb ? [verb] : args.method ? list(args.method).map(m => short(m.expression)) : [],
    ...Object.fromEntries(qualifiers.filter(k => k in args).map(k => [k, args[k]])) };
}

// Preserve the route identity encoding used by existing collection IDs.
function identityJson(value) {
  if (Array.isArray(value)) return '[' + value.map(identityJson).join(', ') + ']';
  if (value && typeof value === 'object') return '{' + Object.keys(value).sort().map(k => identityJson(k) + ': ' + identityJson(value[k])).join(', ') + '}';
  return JSON.stringify(value).replace(/[\u007f-\uffff]/g, c => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'));
}

export function build(root, parsed) {
  const classes = parsed.classes;
  const byName = new Map(classes.map(c => [c.package + '.' + c.name, c]));
  const signature = m => JSON.stringify([m.name, m.parameters.map(p => p.type)]);
  function methods(c) {
    let inherited = [];
    if (c.extends) {
      const candidates = [...byName].filter(([name]) => name.endsWith('.' + c.extends));
      const parent = byName.get(c.package + '.' + c.extends) ?? byName.get(c.extends) ?? (candidates.length === 1 ? candidates[0][1] : null);
      if (!parent) throw new Error('Unresolved controller parent: ' + c.name);
      const own = new Set(c.methods.map(signature));
      inherited = methods(parent).filter(([m]) => !own.has(signature(m)));
    }
    return [...inherited, ...c.methods.map(m => [m, c])];
  }

  const routes = [], controllers = new Set();
  for (const c of classes) {
    if (!(annotation(c, 'Controller') || annotation(c, 'RestController')) || c.modifiers.includes('abstract')) continue;
    controllers.add(c.source);
    const base = mapping(c) ?? { paths: [''], methods: [] };
    for (const [m, owner] of methods(c)) {
      const local = mapping(m);
      if (!local) continue;
      const explicit = local.methods.length ? local.methods : base.methods;
      for (const first of base.paths) for (const second of local.paths) for (const method of explicit.length ? explicit : verbs) {
        const path = '/' + [first, second].map(x => x.replace(/^\/+|\/+$/g, '')).filter(Boolean).join('/');
        const controller = c.package + '.' + c.name;
        const mapping = Object.fromEntries(qualifiers.filter(k => k in local || k in base).map(k => [k, local[k] ?? base[k]]));
        const route = { method, path, controller, handler: m.name, source: owner.source, line: m.line, module: c.source.split('/')[0],
          conditions: [...c.annotations, ...m.annotations].filter(a => short(a.name).startsWith('Conditional') || short(a.name) === 'Profile'),
          parameters: m.parameters, returnType: m.returnType, annotations: m.annotations, description: m.doc, mapping,
          unrestrictedMethod: !explicit.length, deprecated: Boolean(annotation(c, 'Deprecated') || annotation(m, 'Deprecated')), runtimeStatus: 'not-verified' };
        route.id = hash(identityJson([method, path, controller, m.name, mapping])).slice(0, 16);
        routes.push(route);
      }
    }
  }
  const digest = createHash('sha256');
  for (const source of [...new Set(classes.map(c => c.source))].sort()) {
    digest.update(source + '\0').update(readFileSync(join(root, source))).update('\0');
  }
  routes.sort(sortBy('path', 'method', 'controller', 'id'));
  return { formatVersion: 1, sourceDigest: digest.digest('hex'), sourceFiles: parsed.sourceFiles,
    controllerFiles: [...controllers].sort(), routeVariants: routes.length,
    uniqueMethodPaths: new Set(routes.map(r => r.method + ' ' + r.path)).size, routes };
}
    const protocols = [
  ['OAuth2AuthorizationEndpointFilter', ['GET', 'POST'], '/oauth2/authorize', '授权请求/同意；需要已登记 client_id、redirect_uri、scope、state 与 PKCE。'],
  ['OAuth2TokenEndpointFilter', ['POST'], '/oauth2/token', '按已登记客户端选择 grant_type 与客户端认证，表单换票。'],
  ['OAuth2TokenIntrospectionEndpointFilter', ['POST'], '/oauth2/introspect', '客户端认证 + token 表单；不保存真实 token。'],
  ['OAuth2TokenRevocationEndpointFilter', ['POST'], '/oauth2/revoke', '客户端认证 + token 表单；撤销有副作用。'],
  ['NimbusJwkSetEndpointFilter', ['GET'], '/oauth2/jwks', '公开 JWK 元数据。'],
  ['OidcUserInfoEndpointFilter', ['GET', 'POST'], '/userinfo', 'OIDC access token，与 Web 控制面 Session 用途分开。'],
  ['OidcLogoutEndpointFilter', ['GET', 'POST'], '/connect/logout', 'OIDC 退出有副作用，GET 也需显式开启执行。'],
  ['OidcProviderConfigurationEndpointFilter', ['GET'], '/.well-known/openid-configuration', 'OIDC discovery。'],
  ['OAuth2AuthorizationServerMetadataEndpointFilter', ['GET'], '/.well-known/oauth-authorization-server', 'OAuth 授权服务器元数据。'],
  ['OAuth2ProtectedResourceMetadataFilter', ['GET'], '/.well-known/oauth-protected-resource', '受保护资源元数据。'],
    ]

export function complete(source, runtime) {
  const key = (method, path) => method + ' ' + path;
  const active = new Map();
  for (const row of runtime.routes) for (const method of row.methods.length ? row.methods : verbs) {
    for (const path of row.paths) active.set(key(method, path), { row, method, path });
  }
  const routes = source.routes.map(route => {
    const registered = active.get(key(route.method, route.path));
    let runtimeStatus;
    if (registered) {
      if (route.controller !== registered.row.handlerClass) throw new Error('Runtime handler drift: ' + route.path);
      runtimeStatus = 'registered-in-dev';
    } else if (route.module === 'tiny-web') runtimeStatus = 'separate-application';
    else if (route.conditions.length) runtimeStatus = 'conditional-not-registered-in-dev';
    else throw new Error('Unexplained source route missing at runtime: ' + route.method + ' ' + route.path);
    return { ...route, runtimeStatus,
      ...(route.method === 'GET' && route.path === '/idempotent/token' ? {requiresOptIn:true} : {}) };
  });
  const indexed = new Set(routes.map(r => key(r.method, r.path)));
  function add(method, path, controller, runtimeStatus, description, options = {}) {
    const { module = 'framework', source = 'postman/inventory/runtime-routes.json', ...extra } = options;
    routes.push({ id: hash([module, method, path, controller].join(':')).slice(0,16), method, path, controller,
      handler: 'framework', source, line: 1, module, conditions: [], parameters: [], returnType: 'Framework-defined response',
      annotations: [], description, mapping: {}, unrestrictedMethod: false, deprecated: false, runtimeStatus, ...extra });
  }
  for (const { row, method, path } of active.values()) {
    if (!indexed.has(key(method, path))) add(method, path, row.handlerClass, 'registered-in-dev',
      path === '/error' ? '真实 dev MVC 路由；媒体类型：' + row.produces + '。错误入口支持未限定 HTTP 方法，不应当作业务接口使用。'
        : '真实 dev Actuator 路由；保留现有安全守卫。');
  }
  const config = 'tiny-identity-access-oauth-server/src/main/java/com/tiny/platform/core/oauth/config/';
  const filters = new Set(runtime.filters.map(name => short(name.split(':').slice(1).join(':'))));
  for (const filter of filters) {
    if (filter.endsWith('EndpointFilter') && !protocols.some(([name]) => name === filter)) throw new Error('Review new endpoint filter: ' + filter);
  }
  for (const [name, methods, path, description] of protocols) {
    if (!filters.has(name)) throw new Error('Expected protocol filter absent: ' + name);
    for (const method of methods) {
      const options = { source: config + 'AuthorizationServerConfig.java', protocol: true, requiresOptIn: ['/connect/logout', '/oauth2/authorize'].includes(path) };
      add(method, path, name, 'filter-registered-in-dev', description, options);
      if (path !== '/.well-known/oauth-protected-resource') {
        const tenant = path === '/.well-known/oauth-authorization-server' ? path + '/{issuerKey}' : '/{issuerKey}' + path;
        add(method, tenant, name, 'filter-registered-in-dev', description + ' 多 issuer 模板；issuerKey 为已登记租户编码或 platform，作用域仍由后端校验。', options);
      }
      if (!name.startsWith('Oidc')) add(method, path, name, 'separate-application', description, {
        module: 'tiny-web', source: 'tiny-web/src/main/java/com/tiny/web/oauth2/config/OAuth2AuthorizationServerConfig.java',
        protocol: true, requiresOptIn: path === '/oauth2/authorize'
      });
    }
  }
  add('GET', '/.well-known/oauth-protected-resource/{resourcePath}', 'OAuth2ProtectedResourceMetadataFilter', 'filter-registered-in-dev',
    '资源路径元数据模板；resourcePath 可含多段路径。', { protocol: true });
  for (const [path, filter] of [['/auth/login', 'UsernamePasswordAuthenticationFilter'], ['/auth/logout', 'LogoutFilter']]) {
    add('POST', path, filter, 'filter-registered-in-dev', '表单会话认证协议，使用 CSRF 和 Cookie jar。',
      { source: config + 'DefaultSecurityConfig.java', protocol: true });
  }
  for (const path of ['/login', '/logout']) for (const method of ['GET', 'POST']) {
    add(method, path, 'SpringSecurityDefaultLoginLogout', 'separate-application', 'tiny-web 默认表单登录/退出；GET /logout 为确认页。',
      { module: 'tiny-web', source: 'tiny-web/src/main/java/com/tiny/web/config/SecurityConfig.java', protocol: true });
  }
  routes.sort(sortBy('module', 'path', 'method', 'id'));
  return { sourceDigest: source.sourceDigest, runtimeCollectedAt: runtime.collectedAt, sourceRouteCount: source.routeVariants,
    runtimeMvcMethodPaths: active.size, routes };
}
