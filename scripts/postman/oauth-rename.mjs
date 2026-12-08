import { readFileSync } from 'node:fs';

const workflow = readFileSync(new URL('./oauth-rename.sandbox.js', import.meta.url), 'utf8').trimEnd();
const run = action => ('(async () => {\n' + workflow + '\nawait run(' + JSON.stringify(action) + ');\n})();').split('\n');

export function oauthRenameSteps() {
  return [
    ['GET /csrf', '建立原账号会话', 'tenantCsrf'],
    ['POST /login', '登录专用租户账号', 'tenantLogin'],
    ['GET /oauth2/authorize', '改名前取得授权', 'beforeAuthorization'],
    ['GET /csrf', '建立平台账号会话', 'platformCsrf'],
    ['POST /login', '登录平台账号', 'platformLogin'],
    ['GET /csrf', '改名并建立新账号会话', 'renamedCsrf'],
    ['POST /login', '以新用户名登录', 'renamedLogin'],
    ['GET /oauth2/authorize', '改名后静默授权及续签校验', 'afterAuthorization'],
    ['POST /auth/logout', '恢复原名并结束测试会话', 'cleanup'],
  ].map(([key, label, action]) => ({
    key, label, idSuffix: '/' + action,
    configure(item) {
      item.protocolProfileBehavior = { followRedirects: false, disableCookies: true };
      item.request.auth = { type: 'noauth' };
      item.event = [
        { listen: 'prerequest', script: { type: 'text/javascript', exec: run(action + ':before') } },
        { listen: 'test', script: { type: 'text/javascript', exec: run(action + ':after') } },
      ];
    },
  }));
}
