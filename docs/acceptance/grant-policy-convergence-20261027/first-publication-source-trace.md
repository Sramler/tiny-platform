# 65条来源首发映射追溯（只读）

## 可证事实

首发回执 `22fe7ce9-b5b9-45c9-b545-539a5eee6a22` 数据库created_at为 `2026-10-11 07:10:27.766314`，epoch=1。本轮未写库、未补授权。

首发构建脚本 `scripts/platform/pbac/build_human_first_policy_candidate.py` 并不把所有role_permission都变成USER策略：

1. `entry.actors`为空直接跳过；本人self动作走独立来源。
2. 仅semantic review中 `FINITE_NATIVE_EFFECTS` 或 `FINITE_NAVIGATION_ONLY` 的sourceRelationId进入允许集合。
3. 同一个聚合条件的任一lineage不在允许集合，则整条聚合entry跳过，防止phase-only分支经共享union夹带执行授权。
4. 最终 `first_policy_publication.py` 再校验有限主体有同owner、启用角色/权限、ACTIVE USER分配，TENANT还需ACTIVE membership；这些条件不足时拒绝发布。该检查不是以角色名称推定超级管理员许可。

`owner_input_plan.py` 明确支持 `PRESERVE_PHASE_ONLY`：保留同动作原生grant与条件，但不得增加执行authority。故“转换后仍存在grant”与“首发产生USER允许策略”从设计上不是一回事。

## 24条平台工作流来源

不可变 `pbac_conversion_grant_lineage.original_source_document` 的代表项2789、2790均保存启用PLATFORM角色/权限、原生条件为空、legacyConditions为空，以及转换后的 `RESOURCE.processKey == platform_config_change` 条件；consumerEvidence指向当时 `/tmp/pbac-69-forward-review-20261008/workflow24-owner-semantic-review-20261009.json`，语义摘要 `14359eb5ebac1b27c9f9d8821234f70d1b67ca206da7aa3105b47106138634a9`。

首发不可变USER映射中，role1050的其他167个policy、role1040的其他33个policy对应有限主体集合均为 `[1301,1304,1481,1495]`。因此不能把24条工作流遗漏统称为“当时完全没有有效平台主体”。这份证据证明这些主体曾被首发接受用于其他能力，不代表自动具备八种workflow:start的独立语义审核。

当前role1050分配486→1304、574→1495、4145→1301均ACTIVE且开始时间早于首发；1077→1481已REVOKED，开始2026-04-20、结束2026-10-14。当前这四个账号enabled且platform profile ACTIVE。role1040现有4212→1481及4214→3287是10月14日之后；338→1与339→1299为TENANT/tenant1分配，不满足PLATFORM精确准入。当前无相关role_hierarchy。

**已闭合历史原因（恢复持久产物后更正）**：持久的actual417-execution-semantic-review-20261009.json已找到，摘要53e51ddcbde3e125e872a15ddcff3a7cf33beaf9bfa7194b6447a2a8c3934c0d与实际首发回执一致。24条workflow原来源均明确PRESERVE_PHASE_ONLY；2820还与原584的FINITE_NATIVE_EFFECTS合并，但混合条件组按原规则整体排除。部分组也没有actors。故不是仅凭角色/当前用户猜测，而是当时明确不授予执行ALLOW。原/tmp缺失判断现由持久证据取代。

## 41条tenant7/role1397来源

当前role1397为启用的“租户管理员 (bench-1m2)”，tenant7为ACTIVE的“E2E tenant (bench-1m2)”。当前无role1397的role_assignment、无关联继承、无tenant7 baseline回执；首发USER映射里role1397覆盖数为0。

代表来源50300不可变原始记录显示角色/权限启用、TENANT=7、原条件为空，转换条件为constant true；consumerEvidence是编号有限角色语义模板及其SHA，未记录当时分配主体。其他来源保留各自对象条件，不能以constant true概括所有41项。

**已闭合历史原因（恢复持久产物后更正）**：`deploy/standard_cluster/.local/pbac/actual417-source-aggregation-input-20261009.json` 的tenant7聚合正好41条，全部actors=[]。首发窗口2的 `first-policy-all-committed-source.json` 中role1397无role_assignment、无role_hierarchy，tenant7无tenant_user。human-component中tenant7策略0条。因此41条是首发时无有限主体而被 `if not entry['actors']` 显式过滤，不是仅凭当前库推断，也没有证据表明这些来源当时存在有效用户授权被遗漏。

源快照文件SHA256为 `3fb0ea75179223746e42c6573ff0628a34599515fd398de6c7ee14eeb51e1d94`，与同目录 `first-policy-human-components/local-input-pins.json` 的sourcesFileSha256一致；快照、human-component及实际不可变首发回执三项源摘要均一致：

- sourceSha256：`b192123f302ef4b661ac5b5d7fb0a44bff297e6fed8c7815ddce792bba291b70`
- sourceFenceSha256：`a3770bc3d208e2240e4e05229a046dbd2de1d796203594bf0b0032f0347f2919`
- workloadSourceSha256：`b2d721de032e22b364a993455ff1c4e9db8568f0a23c94763fabb563a1f65d1a`

human-component内容摘要存在于merge-review.APPROVED的componentSha256清单中。所有原始持久文件仅读取，未重写。此前仅搜索/tmp而写“原始aggregation未恢复”不完整；以上持久证据取代tenant7历史不确定结论。

## 结论与缺口

- 已证明首发存在显式语义过滤与有限主体过滤，不是遍历grant遗漏保存。
- 24条平台工作流不能仅按无人分配解释；41条tenant7已由首发持久快照证明当时无分配、继承及成员资格，41个actors列表均为空。
- 未发现足以宣称“错误丢失授权”的证据，也未发现可直接删/激活65条来源的依据。
- tenant7历史主体链与首发过滤原因已闭合。平台24条也已核对持久semantic review及回执摘要，确认属于阶段性保留而不授执行权；不能用当前用户资料替代当时资格。
