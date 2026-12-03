# TOTP 生命周期固定近期认证门禁收敛（2026-11-01）

## 范围与结果

绑定、激活、换绑和解绑不再直接调用 requireRecentPassword / requireRecentTotp。移除 NativeIdentityAuthority 中对应方法、NativeTotpCommands.RecentPasswordRequired 及 Controller 的专用 428 返回，定向清理增量编译遗留 class。平台和租户均经 NativeIdentityAuthority.Context.decide → PbacExecutionService → TrustedRiskFactsPip.verifyOperation 使用当前显式资源配置；未配置不追加近期密码/TOTP要求。缺少可信验证提供器仍拒绝执行，不提供默认放行。

通用 428 / OPERATION_VERIFICATION_REQUIRED 由既有 request 拦截器打开 App.vue 全局 OperationVerificationHost。绑定与激活表单保留原意图、二维码、验证码；解绑保留确认勾选。验证成功不重放原命令，需用户再次手动提交。其他失败及二维码真实过期继续沿用原有清理/拒绝规则。

登录 MFA 配置、可选绑定引导和登录动态码验证未更改。原始凭据有效性、当前主体/作用域、材料归属和世代、修订号、幂等回执、真实激活验证码、错误次数及锁定、对象鉴权、审计回滚和全账号强失效保留。资源安全配置的只读协议说明同步去掉固定近期密码/TOTP表述。

## 自动化

- 后端生命周期/Controller/账号边界回归：31 项通过。日志 /tmp/totp-config-final.log。
- 平台/租户六个执行点的真实 Context 最终 PEP 测试：无登录近期因子时仍调用配置验证；配置验证拒绝向调用者传播；缺提供器拒绝。包含在上述31项。
- 通用验证执行、配置协议及 PASSWORD/TOTP、过期/配置变化回归：17 项通过。日志 /tmp/totp-config-gate-final.log。
- Setting 与 TotpBind：27 项通过；通用挑战组件与错误判别：16 项通过。日志 /tmp/totp-config-ui.log、/tmp/totp-config-host.log。
- vue-tsc --noEmit -p tsconfig.app.json、生产 build-only、Web Session-only 边界检查通过。
- 规则源91同步，生成物通过正式 build/validate 生成和校验，没有手改生成物。

## 实际页面（只读）

原 IDEA dev DEBUG 重启，PID 8820，12:35:01 启动成功，连接实际 tiny_web；前端 Vite5173。

platform_admin 通过现有密码登录；仍进入由登录配置决定的可选绑定页。点击现有“暂不设置，继续访问”，进入个人设置安全页。

GET /self/identity/totp 返回200，subject1481、PLATFORM、credential DISABLED、generation3、enrollment ACTIVATED；页面显示“绑定两步验证”，没有擅自绑定或解除因子。截图：

- login-mfa-preserved.png：登录 MFA 可选绑定流程保持。
- settings-readonly.png：真实个人设置安全页。

invariants-before.json 与 invariants-after.json 的12项摘要完全相同；未新增授权、未改账号、未改资源验证配置，未提交绑定、激活、解绑业务请求，因此没有需恢复的测试配置或因子数据。

## 验收边界

本轮实际页面仅完成真实登录、登录MFA流程和安全状态读取。配置开启后真实绑定/激活/解绑的写入、真实挑战验证及随后手动提交，未在个人账号执行；这部分不能标为真实写入闭环通过。草稿保留、不重放、手动再次提交及配置门禁传播由自动化测试证明。自有临时数据库的破坏性 MySqlIT 未运行，未另建数据库。

本记录取代旧文案修复记录中“保留固定近期密码/TOTP门禁”的实现结论；旧记录保留为历史证据。
