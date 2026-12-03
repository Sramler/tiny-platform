# 用户治理账号修改与密码重置验收（2026-10-21）

## 状态与边界

**本轮业务验证已闭环**：测试账号创建、修改保存回读、密码重置、旧密码拒绝、新密码登录、原会话强制失效均通过。测试账号已通过业务接口禁用并移除平台资格；保留系统逻辑删除所需的身份、凭据关联及审计记录，不代表物理清空数据库。

用户随后授权使用本轮专用测试账号完成写操作闭环并清理；禁止修改管理员 1481（platform_admin）和审批人 3289（platform_governance_reviewer）。管理员只作为操作主体。

## 原始问题与修复过程

原始问题是用户治理页面“修改账号”“重置密码”按钮不可见。排查涉及角色授权范围及当前业务策略投影：角色 1040 对相关四项权限的范围已保存、回读确认，四项业务策略通过正式独立提案/审批流程发布后，按钮恢复可见。不能把只读接口成功等同于最终写入 PEP 已通过。

修复期间另有两个独立阻塞：临时治理来源缺少策略发布页面必要导航；IDEA 后端停止期间前端出现 502/503。它们不是原始按钮不可见问题的同一原因。

有限治理来源仅授予指定的提案人和审批人及必要导航，发布后永久撤销；未以临时来源替代四项正式业务策略。

## 发布证据

- 策略版本：10 → **11**。
- 提案 ID：`d39c533d-cead-473e-9552-76a908eee589`，最终状态 `APPLIED`，`approvedEpoch=11`。
- 文档 SHA-256：`8353be6263793c62235b67d1bda2d3078d006fa29ef0138417f7a5ba842383d2`。
- 提案人 1481；独立审批人 3289。以接口返回的实际主体核验，不以浏览器会话名称推断身份。
- 新增动作：`platform:identity:read`、`platform:identity:update`、`platform:identity:password:read`、`platform:identity:password:reset`。
- 新增业务策略限定主体 1481、PLATFORM 作用域、native-identity；修改和重置仍要求近期 TOTP。保留原策略和平台约束。

## 按钮与只读验收

管理员查看目标 3289：两个按钮可见；修改账号弹窗正常加载，密码重置表单正常显示；均关闭且未保存。

- `GET /platform/identities/3289`：200。
- `GET /platform/identities/3289/password-reset`：200。
- 撤销后再次打开两个弹窗、复验上述读取接口为 200。
- 本阶段没有发送账号修改或密码重置命令。

截图（相对项目根目录）：

- `output/playwright/account-policy-11-edit.png`
- `output/playwright/account-policy-11-password.png`
- `output/playwright/account-policy-11-revoked-edit.png`
- `output/playwright/account-policy-11-revoked-password.png`

## 临时授权撤销

本轮有限来源窗口为上海时间 21:39:59–22:09:59；实际在窗口结束前永久撤销。按规则源 93，用户停止 IDEA DEBUG，核验 tiny_web 其他连接数为 0 后，执行绑定原计划与运行摘要的专用撤销工具。

| 角色 | 主体 | 分配 ID | 最终状态 | 撤销回执 command_id |
| --- | --- | --- | --- | --- |
| 4170 | 1481 | 4237 | enabled=0，REVOKED | `1af9cd95-37dc-3402-b057-da4db425243c` |
| 4171 | 3289 | 4238 | enabled=0，REVOKED | `e809d7a6-c7bf-31e0-8d43-b741254fd09d` |

回执 UTC 时间分别为 `2026-10-21 13:55:55.672031`、`2026-10-21 13:55:55.679875`（上海时间 21:55:55）。每份分配对应一份 REVOKE 回执。临时导航随来源失效；策略版本 11 及摘要未变。

后端恢复后，管理员提案列表接口返回 403；实际身份 3289 的审批人会话访问提案列表与上述提案详情均返回 403。这里只验证读取拒绝，未重新提交提案或审批命令。

## 专用测试账号写入闭环：已完成（上海时间约 22:52–23:03）

### 实际写入与新增缺陷（按执行顺序）

- 近期 TOTP 完成后，`POST /platform/user-provisions` 返回 201，创建测试账号 **3294**，初始用户名 `identity_accept_user_1021224842_7a17d8`，未授予业务角色。
- 真实点击“保存账号”发现无 HTTP 请求。`GlobalIdentityEditor.vue` 的 `a-form` 未提供 `model`，而实际安装的 Ant Design Vue `Form.handleSubmit` 只在存在 model 时触发 finish。此前测试直接 `$emit('finish')`，遗漏真实表单提交条件。
- 最小修复为绑定 `:model="definition"`；定向测试改为真实 form submit 事件，替身遵守无 model 不发 finish 的契约。
- 修复并刷新页面后，`PUT /platform/identities/3294` 返回 200，用户名保存为 `identity_accept_user_1021224842_7a17d8_edit`，修订号 1 → 2；独立 GET 回读断言一致。截图：`output/playwright/account-write-saved.png`。
- 测试账号使用原密码完成平台登录，`GET /sys/users/current` 返回 200、主体 3294；按页面允许的“暂不设置”继续，不创建 TOTP 材料。浏览器停在 about:blank 保留原 Cookie，避免页面自动处理掩盖旧会话失效验证。
- 首次实际重置提交返回 428 / `RECENT_TOTP_REQUIRED`：修复表单期间超过 5 分钟近期认证期限。此请求未确认密码变更，等待管理员再次本人 TOTP 后重读并重试。
- 该阶段曾存在待清理账号 3294；最终清理结果见下节，不使用创建前 0 行作为清理证据。

### 最终断言与清理证据

| 检查项 | 实际结果 |
| --- | --- |
| 创建专用账号 | POST /platform/user-provisions → 201，userId=3294 |
| 修改并保存 | PUT /platform/identities/3294 → 200，username 增加 _edit，revision=2 |
| 独立回读 | GET 返回修改后的 username 和 revision=2，断言一致 |
| 重置前原密码登录 | 当前主体接口 200，id=3294 |
| 正式密码重置 | POST /platform/identities/3294/password-reset → 200，affectedRealm=GLOBAL，targetRequiresRelogin=true |
| 重置前真实会话重放 | 保留原 Cookie、未先登出或清空，当前主体接口 → 401 token_revoked，original credential evidence missing or outdated |
| 旧密码重新登录 | 真实登录表单返回 error=true，当前主体接口 401 |
| 新密码登录 | 真实登录表单成功，当前主体接口 200、id=3294、修改后的用户名 |
| 清理：禁用账号 | 正式修改表单 PUT → 200，enabled=false，revision=3 |
| 清理：移除平台资格 | 仅勾选 3294，正式批量删除确认 POST → 204 |
| 清理后会话 | 新密码建立的会话访问当前主体接口 → 401 token_revoked |
| 清理后新密码登录 | 登录表单 error=true，当前主体接口 401 |

数据库最终核验：user 3294 enabled=0；platform_user_profile.status=REMOVED、revision=2；该主体 role_assignment=0、tenant_user=0。资格移除回执：`5b7b2e8f-9cc0-43fa-8e95-cf5c1d9261fd`，操作主体 1481。账号及其密码材料属于保留的逻辑删除关联记录，没有物理删除；没有可用登录资格或业务角色。保留必要安全审计。

策略 head 仍为 11，临时角色 4170/4171 仍为 disabled；未重新开启有限授权窗口。管理员与审批人均不是账号修改或密码重置的目标。

新增截图（相对项目根目录）：

- `output/playwright/account-write-saved.png`：修改保存后页面。
- `output/playwright/account-old-password-rejected.png`：旧密码登录失败。
- `output/playwright/account-new-password-login.png`：新密码通过后进入安全设置提示页；身份 API 已另外断言 3294，不能只据截图判定登录。
- `output/playwright/account-write-cleanup.png`：资格移除后页面。
- `output/playwright/account-cleanup-login-rejected.png`：清理后新密码也无法登录。

修复文件：`tiny-platform-ui/packages/identity-ui/src/pages/platform/users/components/GlobalIdentityEditor.vue`；定向回归：同目录 `GlobalIdentityEditor.test.ts`。真实 form submit 取代直接触发 finish，避免再次跳过实际组件契约。

验证命令（在 tiny-platform-ui 执行）：

```sh
npm run test:unit -- packages/identity-ui/src/pages/platform/users/components/GlobalIdentityEditor.test.ts
npm run type-check
```

结果：7/7 定向测试通过；类型检查退出 0。真实浏览器保存与回读同样通过。测试口令不写入本文或仓库；本轮私有临时口令文件和含口令脚本/日志在收尾时删除。

附带观察：登录失败页面将 `error=true` 展示为 `true`，失败本身已由 401 验证；该提示文案不影响本轮失效断言，未在本次改动中处理。
