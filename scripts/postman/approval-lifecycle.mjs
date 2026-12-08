import { readFileSync } from 'node:fs';

const source = readFileSync(new URL('./approval-lifecycle.sandbox.js', import.meta.url), 'utf8').trim();
const script = action => ('(async () => {\n' + source + '\nawait execute(' + JSON.stringify(action) + ');\n})();').split('\n');

export function approvalLifecycleSteps() {
  return [
    ['GET /csrf','建立申请人会话','requesterCsrf'],
    ['POST /login','登录审批申请人','requesterLogin'],
    ['GET /csrf','建立独立审批人会话','reviewerCsrf'],
    ['POST /login','登录独立审批人','reviewerLogin'],
    ['GET /csrf','建立普通租户会话','tenantCsrf'],
    ['POST /login','登录普通租户账号','tenantLogin'],
    ['GET /csrf','发起、批准、撤销并核对分配','lifecycle'],
    ['POST /auth/logout','结束普通租户会话','tenantLogout'],
    ['POST /auth/logout','结束独立审批人会话','reviewerLogout'],
    ['POST /auth/logout','结束申请人会话','requesterLogout'],
  ].map(([key,label,action]) => ({
    key,label,idSuffix:'/approval-' + action,
    configure(item) {
      item.protocolProfileBehavior = {followRedirects:false,disableCookies:true};
      item.event = ['prerequest','test'].map(listen => ({
        listen,script:{type:'text/javascript',exec:script(action + ':' + listen)},
      }));
    },
  }));
}
