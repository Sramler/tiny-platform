# 65 条未激活来源：转换谱系独立反证复核

日期：2026-10-27。范围：实际 `tiny_web` 当前有 `pbac_grant_condition`、没有 `pbac_source_authorization` 的 65 条 `role_permission`。仅执行 SELECT/SHOW；未写数据库、未激活、未删除任何来源。

## 结论

**不能把这 65 条当作无来源的垃圾清理，也不能据此自动激活。** 首份策略发布的 USER 映射为 0，只说明它们不在那份发布映射内；并不表示没有转换记录。65 条全部是 `pbac_conversion_grant_lineage.target_role_permission_id`，共 69 条谱系行。24 条平台工作流来源原地保留；41 条租户 7 来源包含 9 条原地保留和 32 条转换目标。转换目标不能误当作已被替代的旧权限删除。

这份结论补充 `inactive-source-migration-review.md` 和 `inactive-source-reference-review.md`，不推翻它们记录的“当前未激活”。缺少生效证明是执行状态，不是生命周期终结证明。

## 回执与谱系定位

所有下表谱系均属于转换批次/回执 `a133fd2b-9874-440b-b5a4-b30bde92b959`。批次回执表为 `pbac_conversion_batch_receipt`，主键为 `command_id`；谱系表没有独立数值 ID，其复合主键为 `(command_id, source_relation_id, target_action)`。下表逐项列出后两部分，因此每行可以唯一定位。所有行的 source_generation/target_generation 均为 1/1；不输出原始来源文档或凭据材料。

| 角色 ID | 原绑定 ID | 原权限 ID | 目标绑定 ID | 目标权限 ID | 目标动作 | 关系 |
|---|---|---|---|---|---|---|
| 1040 | 2789 | 1941 | 2789 | 1941 | workflow:platform:config-change:start | 原地保留 |
| 1040 | 2795 | 1935 | 2795 | 1935 | workflow:platform:connector-publish:start | 原地保留 |
| 1040 | 2801 | 1929 | 2801 | 1929 | workflow:platform:permission-publish:start | 原地保留 |
| 1040 | 2807 | 1932 | 2807 | 1932 | workflow:platform:role-baseline-change:start | 原地保留 |
| 1040 | 2813 | 1938 | 2813 | 1938 | workflow:platform:template-publish:start | 原地保留 |
| 1040 | 2819 | 1920 | 2819 | 1920 | workflow:platform:tenant-onboarding:start | 原地保留 |
| 1040 | 2825 | 1923 | 2825 | 1923 | workflow:platform:tenant-plan-change:start | 原地保留 |
| 1040 | 2831 | 1926 | 2831 | 1926 | workflow:platform:tenant-suspend-restore:start | 原地保留 |
| 1050 | 2790 | 1941 | 2790 | 1941 | workflow:platform:config-change:start | 原地保留 |
| 1050 | 2796 | 1935 | 2796 | 1935 | workflow:platform:connector-publish:start | 原地保留 |
| 1050 | 2802 | 1929 | 2802 | 1929 | workflow:platform:permission-publish:start | 原地保留 |
| 1050 | 2808 | 1932 | 2808 | 1932 | workflow:platform:role-baseline-change:start | 原地保留 |
| 1050 | 2814 | 1938 | 2814 | 1938 | workflow:platform:template-publish:start | 原地保留 |
| 1050 | 584 | 194 | 2820 | 1920 | workflow:platform:tenant-onboarding:start | 转换目标（非旧载体） |
| 1050 | 2820 | 1920 | 2820 | 1920 | workflow:platform:tenant-onboarding:start | 原地保留 |
| 1050 | 2826 | 1923 | 2826 | 1923 | workflow:platform:tenant-plan-change:start | 原地保留 |
| 1050 | 2832 | 1926 | 2832 | 1926 | workflow:platform:tenant-suspend-restore:start | 原地保留 |
| 1397 | 50300 | 18760 | 50300 | 18760 | numbering:rule:publish | 原地保留 |
| 1397 | 50301 | 18761 | 50301 | 18761 | numbering:rule:preview | 原地保留 |
| 1397 | 50302 | 18762 | 50302 | 18762 | numbering:rule:create | 原地保留 |
| 1397 | 50309 | 18771 | 50309 | 18771 | numbering:rule:read | 原地保留 |
| 1397 | 50316 | 18780 | 50316 | 18780 | numbering:rule:update | 原地保留 |
| 1397 | 50348 | 18819 | 50348 | 18819 | numbering:rule:retire | 原地保留 |
| 1397 | 50349 | 18820 | 50349 | 18820 | numbering:rule:delete | 原地保留 |
| 1397 | 50405 | 18972 | 50405 | 18972 | numbering:regulatory:post | 原地保留 |
| 1397 | 50413 | 18971 | 50413 | 18971 | numbering:regulatory:request | 原地保留 |
| 1397 | 533 | 188 | 51285 | 21026 | workforce:organization:list | 转换目标（非旧载体） |
| 1397 | 534 | 189 | 51285 | 21026 | workforce:organization:list | 转换目标（非旧载体） |
| 1397 | 533 | 188 | 51286 | 21033 | workforce:organization:read | 转换目标（非旧载体） |
| 1397 | 534 | 189 | 51286 | 21033 | workforce:organization:read | 转换目标（非旧载体） |
| 1397 | 533 | 188 | 51287 | 21352 | workforce:affiliation:read | 转换目标（非旧载体） |
| 1397 | 534 | 189 | 51287 | 21352 | workforce:affiliation:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51566 | 21217 | scheduling:chain-version:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51567 | 21224 | scheduling:chain-version:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51568 | 21169 | scheduling:chain:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51569 | 21176 | scheduling:chain:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51570 | 21073 | scheduling:executor:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51571 | 21385 | scheduling:instance:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51572 | 21393 | scheduling:instance:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51573 | 21401 | scheduling:log:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51574 | 21005 | scheduling:run-control:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51575 | 21369 | scheduling:run:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51576 | 21377 | scheduling:run:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51577 | 21409 | scheduling:stats:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51578 | 21081 | scheduling:task-type:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51579 | 21088 | scheduling:task-type:read | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51580 | 21121 | scheduling:task:list | 转换目标（非旧载体） |
| 1397 | 3954 | 3106 | 51581 | 21128 | scheduling:task:read | 转换目标（非旧载体） |
| 1397 | 50309 | 18771 | 51643 | 20597 | numbering:rule:audit:read | 转换目标（非旧载体） |
| 1397 | 50323 | 18798 | 51652 | 20844 | numbering:allocation:export | 转换目标（非旧载体） |
| 1397 | 50323 | 18798 | 51653 | 20837 | numbering:allocation:history:read | 转换目标（非旧载体） |
| 1397 | 50323 | 18798 | 51654 | 20830 | numbering:allocation:list | 转换目标（非旧载体） |
| 1397 | 50323 | 18798 | 51655 | 20851 | numbering:sequence:read | 转换目标（非旧载体） |
| 1397 | 50375 | 18925 | 51658 | 20963 | numbering:governance:template:derive | 转换目标（非旧载体） |
| 1397 | 50379 | 18926 | 51663 | 20949 | numbering:governance:quota:read | 转换目标（非旧载体） |
| 1397 | 50379 | 18926 | 51664 | 20956 | numbering:governance:template:diff | 转换目标（非旧载体） |
| 1397 | 50390 | 18944 | 51669 | 20935 | numbering:flow:external:list | 转换目标（非旧载体） |
| 1397 | 50390 | 18944 | 51670 | 20942 | numbering:flow:relation:list | 转换目标（非旧载体） |
| 1397 | 50394 | 18943 | 51675 | 20921 | numbering:flow:external:register | 转换目标（非旧载体） |
| 1397 | 50394 | 18943 | 51676 | 20928 | numbering:flow:relation:link | 转换目标（非旧载体） |
| 1397 | 50409 | 18973 | 51679 | 20914 | numbering:regulatory:list | 转换目标（非旧载体） |
| 2018 | 2848 | 1920 | 2848 | 1920 | workflow:platform:tenant-onboarding:start | 原地保留 |
| 2018 | 2850 | 1923 | 2850 | 1923 | workflow:platform:tenant-plan-change:start | 原地保留 |
| 2018 | 2853 | 1935 | 2853 | 1935 | workflow:platform:connector-publish:start | 原地保留 |
| 2018 | 2855 | 1938 | 2855 | 1938 | workflow:platform:template-publish:start | 原地保留 |
| 2019 | 2862 | 1941 | 2862 | 1941 | workflow:platform:config-change:start | 原地保留 |
| 2020 | 2864 | 1926 | 2864 | 1926 | workflow:platform:tenant-suspend-restore:start | 原地保留 |
| 2020 | 2866 | 1929 | 2866 | 1929 | workflow:platform:permission-publish:start | 原地保留 |
| 2020 | 2868 | 1932 | 2868 | 1932 | workflow:platform:role-baseline-change:start | 原地保留 |

## 不能据替代关系删除目标的具体证据

- 平台绑定 2820 除原地保留谱系外，还接收旧绑定 584 / 权限 194 的转换。合并来源不表示目标 2820 冗余。
- 租户绑定 51285–51287 接收旧绑定 533、534 的转换，形成组织列表、组织详情、归属读取三个不同动作；两个旧绑定已不存在、旧权限 188/189 已停用。当前三条是替代目标。
- 51566–51581 来自旧绑定 3954 / 权限 3106，拆分为 16 个调度读取动作；旧绑定已不存在、旧权限已停用。不能再删除拆分后的目标来“去重”。
- 50309 / 权限 18771 保留 `numbering:rule:read`，同时派生 51643 / 权限 20597 的 `numbering:rule:audit:read`。这是能力拆分；审计读取并不替代规则读取。
- 50323、50375、50379、50390、50394、50409 这些旧绑定已不存在，其旧权限已停用；下表中的编号分配、治理、外部流程和监管目标是转换结果。查询没有发现这些旧源的独立 retirement receipt；已存在的转换谱系仍须保留，不能补写或伪造历史回执。

## 运行与历史引用的删除风险

1. `JdbcRolePermissionChanges` 的解绑属于逐角色、逐权限授权的正式命令；缺少 proof 不是可绕过治理的删除条件。直接删除还会级联影响当前 condition/proof，不能将“当前不允许执行”理解为“配置没有意义”。
2. `JdbcAuthorizationSourceProofReader` 将 assignment/role/role_permission/permission/condition 及 generation 组成持久来源证明。删除再建不能保持原世代，历史委托、审批原始证明可能因此永久失效；应保留不可变回执和世代记录。此项为真实执行链的风险判断，不声称已逐份解密/枚举全部历史委托。
3. 角色 1040、1050 当前有实际 PLATFORM 分配；24 条工作流 start 是独立业务动作，不等于策略提案或批准权限。其当前无 ALLOW 覆盖，不证明动作退休。
4. 租户 7 的角色 1397 当前无分配、无当前 `pbac_tenant_baseline` 回执，但租户/角色仍有效，41 条已有转换谱系和有效载体引用。bench/E2E 名称不是删除授权。`JdbcTenantBaselineInstantiation` 的显式模板初始化、`JdbcTenantBaselineDiff` 和授权摘要读取也说明：来源配置与模板/运行配置关系应通过正式生命周期处理，不能凭无当前使用者自动删掉。

## 处理建议与边界

本轮保持 65 条未激活状态，保留绑定、条件和谱系。若业务方确认某角色或租户整体退役，另走该对象生命周期与逐项撤销命令，并保留回执；若要求某能力实际可用，则需独立明确范围的正式授权治理，不能依据历史转换自动授予。当前没有证据支持把这 65 条中的任何一条认定为“已被另一个有效权限完整替代、可以直接删除”。

## 可复核查询口径

```sql
SELECT rp.role_id, l.command_id, l.source_relation_id, l.source_permission_id,
       l.target_role_permission_id, l.target_permission_id, l.target_action
FROM role_permission rp
JOIN pbac_grant_condition c ON c.role_permission_id = rp.id
LEFT JOIN pbac_source_authorization a ON a.role_permission_id = rp.id
JOIN pbac_conversion_grant_lineage l ON l.target_role_permission_id = rp.id
WHERE a.role_permission_id IS NULL
ORDER BY rp.role_id, rp.id, l.source_relation_id;
```

本报告只建立谱系与清理风险证据，不替代权限激活验收、业务审批或页面验收。
