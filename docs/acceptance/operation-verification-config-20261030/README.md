# 显式安全配置与近期认证期限一致性验收

日期：2026-10-30。范围：敏感操作二次认证配置、适用策略近期性条件、通用挑战组件及手动提交。不得据此认定RBAC3/ABAC所有问题已修复。

## 实现边界

- 新增 `PolicyFactDependencies`，统一遍历条件AST，并按当前主体、作用域、动作、资源类型、来源有效时间及正式/历史策略语义选择适用规则。`TrustedRiskDependencies`复用该遍历后再选择可信风险属性。
- 普通交互链仅在适用规则实际引用旧近期认证属性时，使用该事实的真实截止时间约束事务。未配置、未引用时，原TOTP近期状态不再暗中缩短来源期限。
- 菜单/载体复合动作重新捕获真实事实，并分别按子动作策略约束；角色授权、分配、审计、组织、租户、字典、幂等、编号及调度等已确认同类调用接入共享判断。调用文件清单见 `policy-dependency-callers.txt`，该清单是代码接入索引，不等同每个入口真实HTTP验收。
- 资源配置的独立验证仍由原统一gate执行，回执绑定动作/配置修订/原始会话与凭据材料，方法及有效期从配置读取；实际事务围栏在提交前拒绝过期回执。不能以丢弃返回deadline为由认为提交保护不存在。
- 原始凭据、授权来源期限、对象权限、显式拒绝、职责约束、事务及幂等保护保持。
- PASSWORD/TOTP挑战提交瞬间刷新时钟，防止倒计时未tick却提交过期挑战；失败不自动重试凭据。
- 导航授权不再将403文本猜测为登录MFA要求，结构化428进入通用二次认证；草稿、范围和命令意图保留，验证完成不重放，需用户再次保存。

## 保留的独立协议

本人改密、已有因子换绑/解绑等真实凭据协议继续保留旧密码、验证码及材料世代检查。Export/NativeDemo签名委托中的原始TOTP与300秒契约，以及调度固定工作负载/原始委托租约，不在本轮普通交互期限迁移范围内；未擅自修改签名协议，不能宣称全项目所有固定TOTP均已删除。

## 自动化证据

- Java21下79模块依赖链最终编译成功：`/tmp/stepup-config-driven-final-compile.log`。
- 17个后端测试类，92项通过、失败0、错误0、跳过0。结果明细见 `backend-test-results.json`；日志 `/tmp/stepup-config-driven-tests-final.log`。
- 重点覆盖：未引用TOTP跨精确期限仍可执行；适用来源、正向限制、DENY或平台约束引用时到期拒绝；提交前到期拒绝；来源期限始终约束；无关scope/action/subject/来源不污染；资源配置PASSWORD回执独立到期保护。
- `ResourceTransactionPolicyDeadlineTest`12个参数化用例覆盖菜单、载体、展示投影真实current工厂与beforeCommit；调度、编号测试一个@Test分别循环12/2个边界场景，不将循环数冒充JUnit测试条数。
- 前端4文件42项通过：`/tmp/stepup-ui-boundary-tests.log`。覆盖PASSWORD/TOTP精确到期、失效挑战手动重取、草稿/范围/命令ID保留及验证后不自动提交。
- `npm run type-check`通过：`/tmp/stepup-freshness-typecheck.log`。
- 退休授权机制只读门禁通过；未回流旧权限兜底。

## 本地真实验收状态

- 初始MySQL与dev DEBUG、前端均停止。用户恢复原tiny_web MySQL后重新记录 `configuration-before.tsv`；原IDEA DEBUG进程18604已启动，Tomcat9000；原npm run dev恢复5173。
- 初始四条二次认证配置均关闭：API列表rev10、API访问要求保存rev4、统一账号修改rev2、策略提案rev5。原值记录仅用于恢复核验，不修改账号。
- 本轮实际PASSWORD配置与草稿/手动提交闭环已完成，结果如下。未配置TOTP临界与适用策略TOTP临界由定向自动化覆盖，不冒充真实TOTP绑定或账号变更验收。

## 实际页面与接口闭环结果

1. 使用现有platform_admin登录，账号没有启用TOTP；按现有可选登录流程继续，不生成二维码、不绑定因子、不修改账号。
2. 正式页面读取接口21325（PUT /sys/api-endpoints/{id}/requirements）的业务动作 `access:api-endpoint:requirements:change`，初始关闭、修订4。
3. 临时启用PASSWORD/30秒，保存回读为修订5。无独立回执时保存触发通用二次认证弹窗，原表单保留。证据 `required-draft-retained.png`。
4. 用已有密码完成独立验证，页面提示“验证已完成，请返回原表单再次确认提交”，不自动提交；数据库仍修订5，见 `verified-before-manual-submit.tsv` 和 `verified-manual-submit.png`。
5. 等真实30秒回执自然过期，再次手动保存返回428；CDP读取实际响应码与结构化code=`OPERATION_VERIFICATION_REQUIRED`、action已脱敏记录在 `expired-428.json`。草稿保持，见 `expired-draft-retained.png`。
6. 再次独立验证后，明确点击保存才提交，数据库修订6（`manual-submit-committed.tsv`）；策略发布版本仍14。未把验证事件当作重新执行命令。
7. 恢复草稿置为关闭，用户当次确认后提交；旧回执过期再次428，重新验证仍保留关闭草稿，再手动保存成功为修订7。
8. 关闭后再次保存相同关闭值成功，未出现验证弹窗（旧回执也已因配置修订失配），最终修订8、方式空、有效期0。页面证据 `configuration-restored.png`。
9. 实际tiny_web对账：四条原配置的作用域/动作/启用/方式/有效期全部与基线一致，只有该临时动作修订4→8以及正常审计历史保留；另外三条修订未变。策略版本14→14。对账见 `configuration-after.tsv`、`restore-reconciliation.json`。

本轮不调用账号创建、修改、删除、重置密码或角色授权接口；没有新增业务权限、发布策略或恢复历史授权来源。仅临时安全配置走正式保存并恢复。不存在新测试资源需删除；挑战按原协议的失效/消费机制保留，安全审计不回滚删除。
