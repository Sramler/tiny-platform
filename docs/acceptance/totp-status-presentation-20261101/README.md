# 个人设置TOTP状态误展示修复（2026-11-01）

状态：前端修复、15项回归、应用类型检查、真实已启用及已停用账号页面验收通过。

## 原因与修复

租户default/admin（主体1）通过本人TOTP登录，GET /self/identity/totp也返回credential.state=ACTIVE、enrollment.state=ACTIVATED。个人设置使用数组getter监听auth.user；主体快照整体替换时，即使身份、作用域及授权版本不变，新的数组引用也触发清空TOTP状态，且未重新读取。读取失败也没有单独未知状态，最终落入“绑定两步验证”分支。因此登录MFA标签与设置中的绑定入口矛盾，不代表用户需要重复绑定。

Setting.vue改为使用identityContext的规范化稳定键，仅真正的主体／作用域／授权版本变化才失效旧状态并重新读取；等价快照刷新保留已确认状态。请求递增序号加原有身份上下文校验拒绝迟到响应，旧请求不得清空新请求的状态或loading。卸载使请求失效。

未读取成功时明确显示状态不可确认及“重新读取状态”，不把网络错误或未知状态解释为未绑定。加载成功后依当前受控凭据判断已开启、待激活或未绑定，保留原绑定与撤销协议，没有按会话MFA标签猜测绑定状态。

## 验证

15项前端回归通过（frontend-tests.log），新增等价主体快照替换、真实授权版本变化后重读／旧响应丢弃、读取失败不显示绑定入口及只读重试。原ACTIVE、PENDING、ABSENT和撤销命令绑定当前代次等测试保留。测试框架补全每例卸载，避免新响应式主体mock使旧wrapper消费后例请求。vue-tsc --noEmit -p tsconfig.app.json通过。

本轮仅前端展示变更，使用原IDEA dev DEBUG PID383、5173与真实tiny_web，无需再次重启或迁移。

实际租户主体1：TOTP接口200、ACTIVE/ACTIVATED，安全设置稳定显示“两步验证已开启”和“解绑两步验证”，没有“绑定两步验证”入口；见tenant-acceptance.json、tenant-totp-active.png。

实际平台主体1481：接口200、DISABLED（既有已停用凭据，历史enrollment仍为ACTIVATED），仍正常显示绑定入口，没有误显示已开启；见platform-acceptance.json、platform-totp-disabled.png。没有点击绑定、解绑、修改密码或下线会话。

第一次页面复测受到一个用户信息请求超时影响并跳转503，未作为通过证据；待自动化回归结束后重新加载，确认页面完成读取并仍停留/profile/setting，截图和最终两份JSON均为成功复测结果。没有放宽超时或认证校验来绕过。

before/after-fingerprints.json十二组一致，账号、角色、展示选择、业务权限、来源及基线配置不变。没有认证因子写入，正常登录／读取审计保留。此次没有重做登录MFA的动态码验收，也没有实际执行绑定或解绑；已开启状态来自权威读取，与用户此前完成的登录TOTP相符。
