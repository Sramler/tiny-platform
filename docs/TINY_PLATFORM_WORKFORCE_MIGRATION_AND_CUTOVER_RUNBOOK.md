# Tiny Platform 人员核心模型迁移与切换手册

> 状态：目标态运行手册；尚未执行迁移  
> 实施任务：`TINY_PLATFORM_WORKFORCE_IMPLEMENTATION_TASK_CARDS.md`

## 1. 不变量

1. 不静默猜测人员类型、法人、岗位或授权来源。
2. 不长期双写；旧表冻结写后，新表为唯一新写真相源。
3. 主读链完全切换前不 Drop user_unit。
4. 每次数据库变更追加新 changeset，不改已执行 changeset。
5. fresh DB 与已执行历史库升级都必须验证。
6. 每阶段可对账、可停止；Contract 阶段前保持可恢复数据备份。

## 2. 迁移状态

```text
LEGACY_READ_WRITE
NEW_WRITE_LEGACY_READ
NEW_READ_WRITE
LEGACY_CONTRACTED
```

非法组合阻断应用启动。状态是发布级全局/租户批次保护，不用于同租户随机分流。

## 3. Anomaly 目录

```text
WF-A001 USER_WITHOUT_TENANT_MEMBERSHIP
WF-A002 DUPLICATE_ACTIVE_TENANT_MEMBERSHIP
WF-A010 USER_UNIT_NO_PRIMARY
WF-A011 USER_UNIT_MULTIPLE_PRIMARY
WF-A012 USER_UNIT_PRIMARY_LEFT
WF-A013 USER_UNIT_ORPHAN_USER
WF-A014 USER_UNIT_ORPHAN_UNIT
WF-A015 USER_UNIT_CROSS_TENANT
WF-A016 PRIMARY_UNIT_TYPE_NOT_ALLOWED
WF-A020 ORG_PARENT_ORPHAN
WF-A021 ORG_TREE_CYCLE
WF-A022 ORG_SCOPE_TYPE_MISMATCH
WF-A023 ORG_UNIT_TYPE_AMBIGUOUS
WF-A030 ROLE_ASSIGNMENT_WITHOUT_SOURCE
WF-A031 ROLE_SCOPE_ORPHAN_UNIT
WF-A032 DATASCOPE_CUSTOM_ORPHAN_TARGET
WF-A040 PERSON_MATCH_AMBIGUOUS
WF-A041 RELATIONSHIP_TYPE_UNKNOWN
WF-A042 LEGAL_ENTITY_UNKNOWN
WF-A050 POSITION_SOURCE_UNAVAILABLE
```

每个 anomaly 保存 tenant、source table/id、code、脱敏摘要、blocking、resolution、resolved_by/at。阻断项不得靠 default 值清零。

## 4. 映射规则

| 旧数据 | 新数据 | 规则 |
|---|---|---|
| user | person + user.person_id | 一 user 一 person 起步；服务账号跳过；不按姓名合并 |
| tenant_user ACTIVE | relationship candidate | 类型/法人需确认或权威规则 |
| user_unit primary ACTIVE | ADMINISTRATIVE membership | unit 类型允许且唯一 |
| user_unit non-primary ACTIVE | AFFILIATED candidate | 需要配置/人工确认 |
| user_unit LEFT | 历史 membership 可选迁移 | 按历史需求，不进入当前投影 |
| role_assignment | source | 回填 IMPORT/MANUAL + migration item id |
| organization_unit ORG | 具体类型 | 依据明确映射，不能全部默认 BUSINESS_UNIT |
| organization_unit DEPT | DEPARTMENT/SECTION/TEAM | 依据层级和人工映射 |
| 无岗位权威源 | 无 Position/Assignment | 允许只有 membership |

## 5. Expand

1. 运行 readiness 审计和容量基线。
2. 备份目标表与迁移输入，记录 binlog/备份恢复点。
3. 追加新表、列、索引、FK 和 Outbox changeset。
4. 真实 SpringLiquibase fresh DB 和 upgrade DB 启动验证。
5. 发布只读新模型代码和迁移管理端，不改变运行读链。
6. 分租户生成 migration batch 和 anomaly。

## 6. Backfill

顺序固定：

```text
Person
-> OrganizationStructure/Unit type
-> WorkforceRelationship
-> OrganizationMembership
-> Position/Assignment（仅权威来源）
-> RoleAssignmentSource
-> 查询投影
```

每批：预检、写入、行数/摘要对账、标记完成。使用稳定 migrationBatchId/migrationItemId 幂等，重复执行不得产生重复事实。

## 7. 冻结旧写

G3 前完成所有阻断 anomaly。随后：

- 状态切到 NEW_WRITE_LEGACY_READ；
- 后端拒绝旧 UserUnit 写 API；
- 用户 DTO 不再接受旧字段，或在正式前端切换卡中同步删除；
- 数据库可增加审计触发/门禁检测意外 user_unit 写，但不建立永久双写触发器；
- 监控旧写调用并要求为零。

## 8. Switch Reads

按任务卡逐条切：

1. 组织成员查询投影；
2. RoleAssignmentSyncService；
3. DataScope 锚点；
4. 可见人员集合；
5. active assignment/context；
6. TenantContextFilter scope 准入；
7. permissionsVersion/securityVersion；
8. 单据/待办责任连续性。

每切一条运行对比模式：新旧结果只记录脱敏差异，不让旧结果覆盖新安全裁决。出现新模型更宽权限时立即阻断切换并调查。

## 9. API/Frontend Cutover

- 发布新 Person/Relationship/Membership/Position/Assignment 页面；
- 旧 UserUnit API 返回 410；
- 删除 unitIds/primaryUnitId；
- endpoint、permission、menu、ui_action 和 requirement 同批补齐；
- API/TS/表单测试和真实浏览器业务闭包通过。

## 10. UNIT Cutover

独立批次完成：

1. 预检所有 ORG/DEPT scope 引用；
2. Expand UNIT 数据载体；
3. 回填并双算对比，但运行裁决只读旧或新其中一套；
4. 同一发布切换数据库读取、JWT/Session、active scope、RBAC3、DataScope、审计、缓存和前端；
5. 旧 token 明确失效/刷新；
6. ORG/DEPT 运行残留清零；
7. 状态进入唯一 PLATFORM/TENANT/UNIT 语义。

## 11. Contract

仅 G6 通过后：

1. 删除 UserUnit Java/DTO/前端/API；
2. 源码和运行查询残留为零；
3. 备份 user_unit 及对账摘要；
4. 追加 Drop changeset；
5. fresh/upgrade 启动验证；
6. 删除迁移开关和永久兼容分支；
7. 当前态文档切换；
8. 状态为 LEGACY_CONTRACTED。

## 12. 回滚

### Expand/Backfill

停止 batch、保留新表，修复后幂等重跑；不需要回写旧表。

### NEW_WRITE_LEGACY_READ

若新写链失败：停止新写、从新模型事实生成经审计的恢复批次，而不是重新开启双写。是否允许短期回退旧读取决于新旧数据是否仍一致，必须经对账批准。

### NEW_READ_WRITE

安全裁决异常时优先 fail closed；回滚应用前先验证新写数据能否被旧代码理解。不能只回滚二进制而忽略 schema/data。

### Contract 后

依赖备份和恢复 changeset，不承诺在线无损回滚。Drop 前必须明确不可逆窗口和维护通知。

## 13. 生产执行清单

```text
[ ] 交付 SHA 固定
[ ] 备份/恢复点验证
[ ] DB 空间与 binlog 容量
[ ] anomaly blocking=0
[ ] migration reconciliation=PASS
[ ] old write traffic=0
[ ] outbox lag within threshold
[ ] Session/Bearer tests PASS
[ ] Liquibase real startup PASS
[ ] frontend/API carrier closure PASS
[ ] orphan responsibility=0
[ ] rollback owner and decision window confirmed
```

## 14. 验证命令

默认入口：

```text
bash scripts/platform/verify-platform-local-dev-stack.sh
```

补充顺序门禁和残留：

```text
bash scripts/platform/mvn-platform-boot-gate-sequential.sh
bash scripts/platform/verify-authorization-doc-current-state-drift.sh
bash scripts/platform/verify-api-endpoint-controller-drift.sh
bash scripts/platform/verify-test-db-residuals.sh
bash scripts/platform/verify-workforce-migration-readiness.sh
```

最后一个脚本属于目标任务，未实现前不能声称迁移已验证。

