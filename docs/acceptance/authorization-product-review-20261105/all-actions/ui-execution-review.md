# 界面关联动作执行点复核

本轮矩阵共264个UI_LINKED动作。`ui-action-execution-candidates.tsv`扫描1306个生产Java文件，提供直接HTTP映射和精确执行点字符串引用候选；声明目录命中不等于实际PEP执行证明，未核查部分不能列为通过。

## 已追踪路径

| 模块 | 证据 | 结论 |
|---|---|---|
| 平台字典类型/条目读取 | PlatformDictController → PbacPlatformDictionaryService → PlatformDictionaryQueries:29/36/43/51 → PlatformDictionaryTransaction.plan:60、queryAudit:65 | 原实现已有当前来源围栏和SQL范围过滤，但查询审计直接构造ALLOW，没有经过最终PEP和通用验证Gate。已补实际SQL行→类型化事实→authorizeRead→PEP，再生成DTO；待统一测试和HTTP验证。 |
| 租户字典读取 | TenantDictionaryQueries:29/36/39/45/52 → TenantDictionaryTransaction.queryAudit:66 | 相同手造查询ALLOW模式，尚未证明通用Gate执行，待独立修复；不得据此声称没有行范围过滤。 |
| 平台字典覆盖查询 | PlatformDictionaryOverrides:30/42 → PlatformDictionaryTransaction.queryAudit | 待核查真实聚合对象的最终PEP与Gate，不直接照搬类型/条目事实。 |
| 幂等指标 | IdempotentMetricsController:39/67/92 → PbacIdempotentMetricsQueries，实际汇总回调位于PbacExecutionService.execute内 | 静态已见当前来源围栏、目标租户状态加载及最终PEP；未做本轮真实负向请求。 |
| Token诊断 | PlatformTokenDebugController:13 → PbacTokenInspectionService:53真实JwtDecoder、61–69可信目标事实、73最终PEP | 不属于仅HTTP作用域放行，静态有对象校验；未做本轮真实负向请求。 |
| 组织读取 | OrganizationQueryController:11–13 → JdbcOrganizationQueries:37–54 | 有SQL范围过滤及逐真实行最终PEP；38行仍整租户组织锁与10001预算，属于独立性能/可用性遗留，不是已证实授权绕过。 |

## 保留边界

平台字典查询现有全平台dict_type/item共享锁及10001预算（PlatformDictionaryQueries原74–75）未在本补丁顺便重构。分页返回正计数但当前页为空时仍需以真实匹配行执行验证；完全无范围结果不虚构对象来取得授权。矩阵快照未采集HTTP authenticationCheck列，不能仅凭SCOPE_ONLY名称或Controller没有鉴权字样认定绕过；实际应用调用链和真实请求仍需继续核验。

## 后续实施（待统一回归）

租户字典与平台覆盖查询已按同一口径补实际输出对象PEP，提取`DictionaryReadFacts`复用既有SQL列绑定与schema；两处手造`queryAudit`已删除。租户合并后的基线/覆盖结果仍使用合并SQL输出的真实ownerKind、ownerTenantId、baselineItemId等事实，不按用户传入值授权。

零结果也不能跳过显式动作认证要求：`JdbcOperationVerificationService.checkCurrent`按subjectScope/action读取配置，不依赖RESOURCE.id。因此在查询计划入口独立调用通用verifyOperation，并登记验证截止时间提交检查；这不产生对象ALLOW，也不制造虚拟id。实际可见行继续执行最终PEP，正计数但超出页码的空页读取真实匹配行验证计数输出；真实0范围保持空集合。新增平台/租户/覆盖查询验证门禁和显式拒绝测试，未在worker运行Maven，交主线程统一验证。
