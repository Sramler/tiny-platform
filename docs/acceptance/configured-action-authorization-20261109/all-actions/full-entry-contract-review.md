# 全目标执行契约核查（2026-11-09）

> 此文保留初始工作单及逐点清单；当前完成结果见 [after513回读](full-entry-contract-after-513.json) 和 [范围复核](full-entry-contract-scope-review.md)。下表“待逐入口核查”是初始状态，不是当前待办。

基线为 `entry-contract-after.json` 的只读实际库结果：1607 个启用 API，404 个已核查载体、1181 个尚未核查载体、20 个非运行时模板、2 个认证协议；未核查载体按实际执行点去重为 305 点。523 个已安装点中含内部执行点，不能把未由 HTTP 引用的点算作 HTTP 漏项。

本文是实施工作单，只有明确代码证据、测试和最新实际库回读均对应的条目才能标完成；未知并不表示授权绕过。

## 分工及完整初始清单

| 模块 | 去重点 / 载体引用 | 负责人 | 当前初始状态 |
|---|---:|---|---|
| `authentication-audit-read` | 1 / 6 | identity/menu/role 工作单 | 待逐入口核查 |
| `authorization-audit-retention` | 1 / 6 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `export-task-query` | 4 / 12 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `grant-condition` | 2 / 18 | identity/menu/role 工作单 | 待逐入口核查 |
| `leaf-carriers` | 7 / 58 | identity/menu/role 工作单 | 待逐入口核查 |
| `managed-role-read` | 3 / 19 | identity/menu/role 工作单 | 待逐入口核查 |
| `menu` | 4 / 32 | identity/menu/role 工作单 | 待逐入口核查 |
| `menu-navigation` | 1 / 6 | identity/menu/role 工作单 | 待逐入口核查 |
| `native-avatar` | 6 / 36 | identity/menu/role 工作单 | 待逐入口核查 |
| `native-demo-usage` | 28 / 28 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `native-export` | 6 / 30 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `native-identity` | 7 / 11 | identity/menu/role 工作单 | 待逐入口核查 |
| `numbering-allocation` | 4 / 20 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `numbering-business-flow` | 4 / 20 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `numbering-governance` | 3 / 15 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `numbering-ledger` | 4 / 20 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `numbering-regulatory` | 5 / 25 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `numbering-rule` | 14 / 84 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `organization-affiliation` | 2 / 15 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `organization-definition` | 4 / 20 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `organization-query` | 2 / 15 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `permission-read` | 4 / 25 | identity/menu/role 工作单 | 待逐入口核查 |
| `permission-status` | 1 / 6 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-role-approval` | 5 / 5 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-role-catalog` | 1 / 1 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-role-change` | 2 / 2 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-tenant-directory` | 2 / 2 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-user-mutation` | 3 / 3 | identity/menu/role 工作单 | 待逐入口核查 |
| `platform-user-read` | 3 / 4 | identity/menu/role 工作单 | 待逐入口核查 |
| `policy-publication` | 3 / 4 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-constraint` | 8 / 24 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-constraint-mutation` | 16 / 48 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-constraint-violation` | 2 / 6 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-definitions` | 3 / 18 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-members` | 5 / 25 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-permission-change` | 1 / 12 | identity/menu/role 工作单 | 待逐入口核查 |
| `role-permission-read` | 1 / 12 | identity/menu/role 工作单 | 待逐入口核查 |
| `scheduling-audit` | 4 / 12 | 调度工作单 | 待逐入口核查 |
| `scheduling-chain` | 10 / 30 | 调度工作单 | 待逐入口核查 |
| `scheduling-chain-version` | 16 / 48 | 调度工作单 | 待逐入口核查 |
| `scheduling-cluster` | 1 / 1 | 调度工作单 | 待逐入口核查 |
| `scheduling-execution` | 16 / 24 | 调度工作单 | 待逐入口核查 |
| `scheduling-executor` | 2 / 6 | 调度工作单 | 待逐入口核查 |
| `scheduling-run-control` | 6 / 18 | 调度工作单 | 待逐入口核查 |
| `scheduling-runtime-read` | 12 / 66 | 调度工作单 | 待逐入口核查 |
| `scheduling-task` | 10 / 30 | 调度工作单 | 待逐入口核查 |
| `scheduling-task-type` | 10 / 30 | 调度工作单 | 待逐入口核查 |
| `tenant-authorization-summary` | 1 / 1 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-baseline-selection` | 2 / 2 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-lifecycle` | 4 / 5 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-membership` | 5 / 40 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-native-baseline-diff` | 1 / 1 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-profile` | 2 / 2 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-user-detail` | 1 / 5 | identity/menu/role 工作单 | 待逐入口核查 |
| `tenant-user-query` | 1 / 5 | identity/menu/role 工作单 | 待逐入口核查 |
| `token-inspection` | 1 / 1 | identity/menu/role 工作单 | 待逐入口核查 |
| `ui-action-navigation` | 1 / 6 | identity/menu/role 工作单 | 待逐入口核查 |
| `user-roles` | 1 / 5 | identity/menu/role 工作单 | 待逐入口核查 |
| `workflow-business` | 1 / 2 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-definition` | 4 / 23 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-deployment` | 3 / 16 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-engine` | 1 / 1 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-history` | 2 / 12 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-instance` | 4 / 30 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-model` | 8 / 48 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |
| `workflow-task` | 3 / 18 | 根代理：workflow/export/demo/numbering/其他 | 待逐入口核查 |

## 精确执行点（不按载体重复核查）

### authentication-audit-read

- `self-authentication-audit.list`

### authorization-audit-retention

- `authorization-audit.purge`

### export-task-query

- `platform.export.task.list`
- `platform.export.task.read`
- `tenant.export.task.list`
- `tenant.export.task.read`

### grant-condition

- `role.grant-condition.read`
- `role.grant-condition.write`

### leaf-carriers

- `api-endpoint.batch-delete`
- `api-endpoint.delete`
- `api-endpoint.list`
- `ui-action.batch-delete`
- `ui-action.delete`
- `ui-action.edit`
- `ui-action.list`

### managed-role-read

- `role.detail`
- `role.list`
- `role.options`

### menu

- `menu.carrier.batch-delete`
- `menu.carrier.delete`
- `menu.carrier.list`
- `menu.carrier.update`

### menu-navigation

- `menu.navigation.tree`

### native-avatar

- `avatar.delete`
- `avatar.read`
- `avatar.write`
- `platform-avatar.delete`
- `platform-avatar.read`
- `platform-avatar.write`

### native-demo-usage

- `demo.usage.native.platform.clear.commit`
- `demo.usage.native.platform.clear.prepare`
- `demo.usage.native.platform.create.commit`
- `demo.usage.native.platform.create.prepare`
- `demo.usage.native.platform.delete.commit`
- `demo.usage.native.platform.delete.prepare`
- `demo.usage.native.platform.generate.commit`
- `demo.usage.native.platform.generate.prepare`
- `demo.usage.native.platform.generate.status`
- `demo.usage.native.platform.list`
- `demo.usage.native.platform.read`
- `demo.usage.native.platform.update`
- `demo.usage.native.platform.update.commit`
- `demo.usage.native.platform.update.prepare`
- `demo.usage.native.tenant.clear.commit`
- `demo.usage.native.tenant.clear.prepare`
- `demo.usage.native.tenant.create.commit`
- `demo.usage.native.tenant.create.prepare`
- `demo.usage.native.tenant.delete.commit`
- `demo.usage.native.tenant.delete.prepare`
- `demo.usage.native.tenant.generate.commit`
- `demo.usage.native.tenant.generate.prepare`
- `demo.usage.native.tenant.generate.status`
- `demo.usage.native.tenant.list`
- `demo.usage.native.tenant.read`
- `demo.usage.native.tenant.update`
- `demo.usage.native.tenant.update.commit`
- `demo.usage.native.tenant.update.prepare`

### native-export

- `export.native.platform.download`
- `export.native.platform.submit.commit`
- `export.native.platform.submit.prepare`
- `export.native.tenant.download`
- `export.native.tenant.submit.commit`
- `export.native.tenant.submit.prepare`

### native-identity

- `identity.global.create`
- `identity.global.delete`
- `identity.global.edit-read`
- `identity.global.read`
- `identity.global.update`
- `identity.platform.provision`
- `identity.tenant.provision`

### numbering-allocation

- `numbering.allocation.manual`
- `numbering.allocation.release`
- `numbering.allocation.replace`
- `numbering.allocation.void`

### numbering-business-flow

- `numbering.flow.external.list`
- `numbering.flow.external.register`
- `numbering.flow.relation.link`
- `numbering.flow.relation.list`

### numbering-governance

- `numbering.governance.quota.read`
- `numbering.governance.template.derive`
- `numbering.governance.template.diff`

### numbering-ledger

- `numbering.ledger.export`
- `numbering.ledger.history`
- `numbering.ledger.list`
- `numbering.ledger.sequences`

### numbering-regulatory

- `numbering.regulatory.approve`
- `numbering.regulatory.list`
- `numbering.regulatory.post`
- `numbering.regulatory.reject`
- `numbering.regulatory.request`

### numbering-rule

- `numbering.audit.list`
- `numbering.rule.copy`
- `numbering.rule.delete`
- `numbering.rule.detailed-preview`
- `numbering.rule.list`
- `numbering.rule.preview`
- `numbering.rule.publish`
- `numbering.rule.retire`
- `numbering.rule.save`
- `numbering.rule.save-structured`
- `numbering.rule.schedule`
- `numbering.rule.structured`
- `numbering.rule.update-structured`
- `numbering.rule.versions`

### organization-affiliation

- `workforce.affiliation.read`
- `workforce.affiliation.write`

### organization-definition

- `workforce.organization.command.create`
- `workforce.organization.command.delete`
- `workforce.organization.command.read`
- `workforce.organization.command.update`

### organization-query

- `workforce.organization.list`
- `workforce.organization.read`

### permission-read

- `permission.detail`
- `permission.list`
- `permission.options`
- `permission.roles.read`

### permission-status

- `permission.status.update`

### platform-role-approval

- `role-approval.approve`
- `role-approval.cancel`
- `role-approval.precheck`
- `role-approval.reject`
- `role-approval.submit`

### platform-role-catalog

- `platform-role-catalog.read`

### platform-role-change

- `platform-user.roles.change`
- `platform-user.roles.precheck`

### platform-tenant-directory

- `platform-tenant.detail`
- `platform-tenant.list`

### platform-user-mutation

- `platform-user.profile.create`
- `platform-user.profile.delete`
- `platform-user.profile.status`

### platform-user-read

- `platform-user.detail`
- `platform-user.list`
- `platform-user.roles`

### policy-publication

- `policy-release.approve`
- `policy-release.propose`
- `policy-release.read`

### role-constraint

- `platform-role-constraint.cardinality`
- `platform-role-constraint.hierarchy`
- `platform-role-constraint.mutex`
- `platform-role-constraint.prerequisite`
- `tenant-role-constraint.cardinality`
- `tenant-role-constraint.hierarchy`
- `tenant-role-constraint.mutex`
- `tenant-role-constraint.prerequisite`

### role-constraint-mutation

- `platform-role-constraint.cardinality.delete`
- `platform-role-constraint.cardinality.upsert`
- `platform-role-constraint.hierarchy.delete`
- `platform-role-constraint.hierarchy.upsert`
- `platform-role-constraint.mutex.delete`
- `platform-role-constraint.mutex.upsert`
- `platform-role-constraint.prerequisite.delete`
- `platform-role-constraint.prerequisite.upsert`
- `tenant-role-constraint.cardinality.delete`
- `tenant-role-constraint.cardinality.upsert`
- `tenant-role-constraint.hierarchy.delete`
- `tenant-role-constraint.hierarchy.upsert`
- `tenant-role-constraint.mutex.delete`
- `tenant-role-constraint.mutex.upsert`
- `tenant-role-constraint.prerequisite.delete`
- `tenant-role-constraint.prerequisite.upsert`

### role-constraint-violation

- `platform-role-constraint.violations`
- `tenant-role-constraint.violations`

### role-definitions

- `role.create`
- `role.delete`
- `role.update`

### role-members

- `role.members.candidates`
- `role.members.change`
- `role.members.read`
- `user.roles.candidates`
- `user.roles.read`

### role-permission-change

- `role.permissions.change`

### role-permission-read

- `role.permissions.read`

### scheduling-audit

- `platform.scheduling.audit.list`
- `platform.scheduling.audit.read`
- `tenant.scheduling.audit.list`
- `tenant.scheduling.audit.read`

### scheduling-chain

- `platform.scheduling.chain.create`
- `platform.scheduling.chain.delete`
- `platform.scheduling.chain.list`
- `platform.scheduling.chain.read`
- `platform.scheduling.chain.update`
- `tenant.scheduling.chain.create`
- `tenant.scheduling.chain.delete`
- `tenant.scheduling.chain.list`
- `tenant.scheduling.chain.read`
- `tenant.scheduling.chain.update`

### scheduling-chain-version

- `platform.scheduling.chain-version.archive`
- `platform.scheduling.chain-version.create`
- `platform.scheduling.chain-version.delete`
- `platform.scheduling.chain-version.list`
- `platform.scheduling.chain-version.publish`
- `platform.scheduling.chain-version.read`
- `platform.scheduling.chain-version.update`
- `platform.scheduling.chain-viewport.update`
- `tenant.scheduling.chain-version.archive`
- `tenant.scheduling.chain-version.create`
- `tenant.scheduling.chain-version.delete`
- `tenant.scheduling.chain-version.list`
- `tenant.scheduling.chain-version.publish`
- `tenant.scheduling.chain-version.read`
- `tenant.scheduling.chain-version.update`
- `tenant.scheduling.chain-viewport.update`

### scheduling-cluster

- `platform.scheduling.cluster.read`

### scheduling-execution

- `platform.scheduling.chain.execute`
- `platform.scheduling.chain.retry`
- `platform.scheduling.chain.stop`
- `platform.scheduling.node.pause`
- `platform.scheduling.node.resume`
- `platform.scheduling.node.retry`
- `platform.scheduling.node.trigger`
- `platform.scheduling.task.execute`
- `tenant.scheduling.chain.execute`
- `tenant.scheduling.chain.retry`
- `tenant.scheduling.chain.stop`
- `tenant.scheduling.node.pause`
- `tenant.scheduling.node.resume`
- `tenant.scheduling.node.retry`
- `tenant.scheduling.node.trigger`
- `tenant.scheduling.task.execute`

### scheduling-executor

- `platform.scheduling.executor.list`
- `tenant.scheduling.executor.list`

### scheduling-run-control

- `platform.scheduling.run-control.pause`
- `platform.scheduling.run-control.read`
- `platform.scheduling.run-control.resume`
- `scheduling.run-control.pause`
- `scheduling.run-control.read`
- `scheduling.run-control.resume`

### scheduling-runtime-read

- `platform.scheduling.instance.list`
- `platform.scheduling.instance.read`
- `platform.scheduling.log.read`
- `platform.scheduling.run.list`
- `platform.scheduling.run.read`
- `platform.scheduling.stats.read`
- `tenant.scheduling.instance.list`
- `tenant.scheduling.instance.read`
- `tenant.scheduling.log.read`
- `tenant.scheduling.run.list`
- `tenant.scheduling.run.read`
- `tenant.scheduling.stats.read`

### scheduling-task

- `platform.scheduling.task.create`
- `platform.scheduling.task.delete`
- `platform.scheduling.task.list`
- `platform.scheduling.task.read`
- `platform.scheduling.task.update`
- `tenant.scheduling.task.create`
- `tenant.scheduling.task.delete`
- `tenant.scheduling.task.list`
- `tenant.scheduling.task.read`
- `tenant.scheduling.task.update`

### scheduling-task-type

- `platform.scheduling.task-type.create`
- `platform.scheduling.task-type.delete`
- `platform.scheduling.task-type.list`
- `platform.scheduling.task-type.read`
- `platform.scheduling.task-type.update`
- `tenant.scheduling.task-type.create`
- `tenant.scheduling.task-type.delete`
- `tenant.scheduling.task-type.list`
- `tenant.scheduling.task-type.read`
- `tenant.scheduling.task-type.update`

### tenant-authorization-summary

- `platform-tenant.authorization.summary`

### tenant-baseline-selection

- `tenant.baseline.list`
- `tenant.baseline.read`

### tenant-lifecycle

- `platform-tenant.lifecycle.decommission`
- `platform-tenant.lifecycle.delete`
- `platform-tenant.lifecycle.freeze`
- `platform-tenant.lifecycle.unfreeze`

### tenant-membership

- `tenant-membership.list`
- `tenant-membership.read`
- `tenant-membership.remove`
- `tenant-membership.resume`
- `tenant-membership.suspend`

### tenant-native-baseline-diff

- `tenant.baseline.diff`

### tenant-profile

- `platform-tenant.profile.edit-read`
- `platform-tenant.profile.update`

### tenant-user-detail

- `tenant-user.detail`

### tenant-user-query

- `tenant-user.list`

### token-inspection

- `platform-token.inspect`

### ui-action-navigation

- `ui-action.navigation.read`

### user-roles

- `user.roles.change`

### workflow-business

- `workflow-business.platform_tenant_onboarding.start`

### workflow-definition

- `workflow-definition.delete`
- `workflow-definition.list`
- `workflow-definition.read-xml`
- `workflow-definition.start`

### workflow-deployment

- `workflow-deployment.create`
- `workflow-deployment.delete`
- `workflow-deployment.list`

### workflow-engine

- `workflow-engine.read`

### workflow-history

- `workflow-history-instance.list`
- `workflow-history-task.list`

### workflow-instance

- `workflow-instance.activate`
- `workflow-instance.delete`
- `workflow-instance.list`
- `workflow-instance.suspend`

### workflow-model

- `workflow-model.create`
- `workflow-model.delete`
- `workflow-model.deploy`
- `workflow-model.groups`
- `workflow-model.list`
- `workflow-model.read-content`
- `workflow-model.update`
- `workflow-model.validate`

### workflow-task

- `workflow-task.claim`
- `workflow-task.complete`
- `workflow-task.list`

## 不能用主动作声明代替的动态路径

- 资源关联：`menu.carrier.list/update`、`ui-action.list/edit` 在存在 API 关联时还执行独立 `api-endpoint.list`；无关联分支不要求它。不得用无条件 AND 或 OR 批量覆盖条件分支。
- 载体删除：已有 requirements 时须执行 requirements-change 及逐旧权限授权；空 requirements 路径没有该步骤。不能仅登记 delete。
- 角色权限变更/成员变更：聚合命令、add/revoke 子动作取决于明确增减集合；纯撤销不能被新增审批或grant前置阻断。
- 角色/导航展示投影与编辑提示属于可选能力评估，缺少可选edit来源不能成为read拒绝前置。
- 复合动作只描述当前请求主体的功能动作，不证明两个不同对象的数据范围等价，也不替代逐对象 PEP、来源围栏、凭据或原委托协议。
