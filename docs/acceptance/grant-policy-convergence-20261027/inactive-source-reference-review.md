# 未生效来源引用交叉核查（只读）

核查日期：2026-10-27。实际源：tiny_web，dongkangdeMacBook-Pro.local:3306。未写库、未激活来源、未修改账号。

## 结论

65 条无 source_authorization 的角色权限绑定涉及 49 个动作：24 条平台工作流发起来源、41 条 tenant=7/role=1397 来源。49 个动作均能从当前编译的 CodeOwnedMetadataCatalog.declarations() 解析出 OperationRegistry 定义与执行点；65 条绑定对应的权限均仍被至少一个启用的按钮或 API 访问要求引用。因此本轮没有一条达到“动作退休、无有效引用且替代关系已证实”的完整归档标准。不能以缺少激活证明、同名权限或缺少页面入口判定冗余，也不能因此补激活。

平台八种 workflow start 仍由 WorkflowBusinessMetadata.FAMILIES/OPERATIONS 声明，WorkflowBusinessDelegationResourceResolver 按动作映射 family/phase 并构造最终业务对象事实。它们不是策略发布的 policy:propose/approve 的旧别名；流程发起与流程最终业务命令也不能互相替代。24 条均有启用的 UI action 引用，其中 tenant-onboarding 另有两条 API requirement。剩余 workflow start 未直接挂专用 API requirement 不等于无执行入口，通用流程接口仍由业务家族最终检查。

角色1397为“租户管理员 (bench-1m2)”，所属租户7为“E2E tenant (bench-1m2)”且 ACTIVE，角色enabled=1。查询未发现该角色的 role_assignment，也未发现 tenant=7 的 pbac_tenant_baseline 回执。因此它是没有当前分配证据的旧租户角色，不能证明是当前受审模板实例，也不能仅凭 bench 名称断言可删除。41 个动作全部有启用 API requirement；现阶段保留未激活状态，并在独立数据生命周期治理中核验租户归属、业务数据和清理授权。

## 最小处置

- 这65条保持现有未激活状态；不新增授权、替代权限或普遍 ALLOW。
- 如业务确需启用，以正式授权命令重新明确主体、范围和条件，生成独立来源证明；不能由“菜单引用仍存在”推导授权。
- 如需归档role1397或tenant7，先确认其业务/数据生命周期和完整引用；本次不足以批准清理。
- 平台工作流来源需核验历史允许策略缺失的业务原因；保留processKey条件，不以策略治理来源替换流程发起来源。

## 逐项证据

M/U/A分别为该权限ID被启用目录页面/页签按钮/API访问要求引用的计数；只表示资源引用，不表示主体已获授权。下表均为保留未激活，不存在已证实替代动作。

|绑定ID|角色ID|权限ID|作用域|动作|M/U/A|注册资源类型|
|---|---|---|---|---|---|---|
|2789|1040|1941|PLATFORM|workflow:platform:config-change:start|0/1/0|workflow-business-request|
|2790|1050|1941|PLATFORM|workflow:platform:config-change:start|0/1/0|workflow-business-request|
|2795|1040|1935|PLATFORM|workflow:platform:connector-publish:start|0/1/0|workflow-business-request|
|2796|1050|1935|PLATFORM|workflow:platform:connector-publish:start|0/1/0|workflow-business-request|
|2801|1040|1929|PLATFORM|workflow:platform:permission-publish:start|0/1/0|workflow-business-request|
|2802|1050|1929|PLATFORM|workflow:platform:permission-publish:start|0/1/0|workflow-business-request|
|2807|1040|1932|PLATFORM|workflow:platform:role-baseline-change:start|0/1/0|workflow-business-request|
|2808|1050|1932|PLATFORM|workflow:platform:role-baseline-change:start|0/1/0|workflow-business-request|
|2813|1040|1938|PLATFORM|workflow:platform:template-publish:start|0/1/0|workflow-business-request|
|2814|1050|1938|PLATFORM|workflow:platform:template-publish:start|0/1/0|workflow-business-request|
|2819|1040|1920|PLATFORM|workflow:platform:tenant-onboarding:start|0/2/2|workflow-business-request|
|2820|1050|1920|PLATFORM|workflow:platform:tenant-onboarding:start|0/2/2|workflow-business-request|
|2825|1040|1923|PLATFORM|workflow:platform:tenant-plan-change:start|0/1/0|workflow-business-request|
|2826|1050|1923|PLATFORM|workflow:platform:tenant-plan-change:start|0/1/0|workflow-business-request|
|2831|1040|1926|PLATFORM|workflow:platform:tenant-suspend-restore:start|0/1/0|workflow-business-request|
|2832|1050|1926|PLATFORM|workflow:platform:tenant-suspend-restore:start|0/1/0|workflow-business-request|
|2848|2018|1920|PLATFORM|workflow:platform:tenant-onboarding:start|0/2/2|workflow-business-request|
|2850|2018|1923|PLATFORM|workflow:platform:tenant-plan-change:start|0/1/0|workflow-business-request|
|2853|2018|1935|PLATFORM|workflow:platform:connector-publish:start|0/1/0|workflow-business-request|
|2855|2018|1938|PLATFORM|workflow:platform:template-publish:start|0/1/0|workflow-business-request|
|2862|2019|1941|PLATFORM|workflow:platform:config-change:start|0/1/0|workflow-business-request|
|2864|2020|1926|PLATFORM|workflow:platform:tenant-suspend-restore:start|0/1/0|workflow-business-request|
|2866|2020|1929|PLATFORM|workflow:platform:permission-publish:start|0/1/0|workflow-business-request|
|2868|2020|1932|PLATFORM|workflow:platform:role-baseline-change:start|0/1/0|workflow-business-request|
|50300|1397|18760|TENANT:7|numbering:rule:publish|0/0/2|numbering-rule|
|50301|1397|18761|TENANT:7|numbering:rule:preview|0/0/2|numbering-rule|
|50302|1397|18762|TENANT:7|numbering:rule:create|0/0/3|numbering-rule|
|50309|1397|18771|TENANT:7|numbering:rule:read|0/0/3|numbering-rule|
|50316|1397|18780|TENANT:7|numbering:rule:update|0/0/1|numbering-rule|
|50348|1397|18819|TENANT:7|numbering:rule:retire|0/0/1|numbering-rule|
|50349|1397|18820|TENANT:7|numbering:rule:delete|0/0/1|numbering-rule|
|50405|1397|18972|TENANT:7|numbering:regulatory:post|0/0/1|numbering-regulatory|
|50413|1397|18971|TENANT:7|numbering:regulatory:request|0/0/1|numbering-regulatory|
|51285|1397|21026|TENANT:7|workforce:organization:list|0/0/2|organization-unit|
|51286|1397|21033|TENANT:7|workforce:organization:read|0/0/1|organization-unit|
|51287|1397|21352|TENANT:7|workforce:affiliation:read|0/0/2|organization-affiliation|
|51566|1397|21217|TENANT:7|scheduling:chain-version:list|0/0/1|scheduling-chain-version|
|51567|1397|21224|TENANT:7|scheduling:chain-version:read|0/0/1|scheduling-chain-version|
|51568|1397|21169|TENANT:7|scheduling:chain:list|0/0/1|scheduling-chain|
|51569|1397|21176|TENANT:7|scheduling:chain:read|0/0/1|scheduling-chain|
|51570|1397|21073|TENANT:7|scheduling:executor:list|0/0/1|scheduling-executor|
|51571|1397|21385|TENANT:7|scheduling:instance:list|0/0/3|scheduling-runtime|
|51572|1397|21393|TENANT:7|scheduling:instance:read|0/0/1|scheduling-runtime|
|51573|1397|21401|TENANT:7|scheduling:log:read|0/0/3|scheduling-runtime|
|51574|1397|21005|TENANT:7|scheduling:run-control:read|0/0/1|scheduling-run-control|
|51575|1397|21369|TENANT:7|scheduling:run:list|0/0/2|scheduling-runtime|
|51576|1397|21377|TENANT:7|scheduling:run:read|0/0/1|scheduling-runtime|
|51577|1397|21409|TENANT:7|scheduling:stats:read|0/0/1|scheduling-runtime|
|51578|1397|21081|TENANT:7|scheduling:task-type:list|0/0/1|scheduling-task-type|
|51579|1397|21088|TENANT:7|scheduling:task-type:read|0/0/1|scheduling-task-type|
|51580|1397|21121|TENANT:7|scheduling:task:list|0/0/1|scheduling-task|
|51581|1397|21128|TENANT:7|scheduling:task:read|0/0/1|scheduling-task|
|51643|1397|20597|TENANT:7|numbering:rule:audit:read|0/0/1|numbering-rule-audit|
|51652|1397|20844|TENANT:7|numbering:allocation:export|0/0/1|numbering-allocation|
|51653|1397|20837|TENANT:7|numbering:allocation:history:read|0/0/1|numbering-allocation-history|
|51654|1397|20830|TENANT:7|numbering:allocation:list|0/0/1|numbering-allocation|
|51655|1397|20851|TENANT:7|numbering:sequence:read|0/0/1|numbering-sequence|
|51658|1397|20963|TENANT:7|numbering:governance:template:derive|0/0/1|numbering-governance|
|51663|1397|20949|TENANT:7|numbering:governance:quota:read|0/0/1|numbering-governance|
|51664|1397|20956|TENANT:7|numbering:governance:template:diff|0/0/1|numbering-governance|
|51669|1397|20935|TENANT:7|numbering:flow:external:list|0/0/1|numbering-business-flow|
|51670|1397|20942|TENANT:7|numbering:flow:relation:list|0/0/1|numbering-business-flow|
|51675|1397|20921|TENANT:7|numbering:flow:external:register|0/0/1|numbering-business-flow|
|51676|1397|20928|TENANT:7|numbering:flow:relation:link|0/0/1|numbering-business-flow|
|51679|1397|20914|TENANT:7|numbering:regulatory:list|0/0/1|numbering-regulatory|

## 代码证据入口

- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/CodeOwnedMetadataCatalog.java`
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/WorkflowBusinessMetadata.java`
- `tiny-workflow/tiny-workflow-spring/src/main/java/com/tiny/platform/infrastructure/workflow/pbac/WorkflowBusinessDelegationResourceResolver.java`
- `tiny-access-control/src/main/java/com/tiny/platform/accesscontrol/application/pbac/NumberingRegulatoryMetadata.java`及编号、调度、人员组织各Metadata模块。

本轮使用已编译目录执行49项requireAction读取，并和源码模块声明交叉核对；不把声明命中单独当作真实HTTP执行成功证据。本记录不包含这些业务动作实际调用验收。

## 可复核证据文件

- `inactive-source-carrier-references.json`：包含实际只读SQL与65条具体访问要求引用，覆盖49个权限ID；逐条列出载体类型/主键/name/路由或URI/HTTP方法、requirement主键/分组/排序/negated/租户。一个权限的所有启用载体引用均保留。
- `inactive-source-carrier-references.tsv`：上述引用的表格副本。
- `inactive-source-refs.tsv`：65条绑定的原始只读计数结果及role1397/tenant7身份摘要。
- `ReviewInactiveRegistry.java` 与 `inactive-registry.tsv`：注册目录检查程序和49项实际结果。49项全部成功，无MISSING。

实际执行命令（仓库根目录，退出码0）：

```sh
/Users/bliu/software/java/jdk-21.0.5.jdk/Contents/Home/bin/java --class-path tiny-access-control/target/classes docs/acceptance/grant-policy-convergence-20261027/ReviewInactiveRegistry.java docs/acceptance/grant-policy-convergence-20261027/inactive-source-refs.tsv > docs/acceptance/grant-policy-convergence-20261027/inactive-registry.tsv
```

该命令在本机Java进程加载实际已编译的共享注册目录，不是调用dev服务的HTTP注册目录端点；不能替代HTTP执行验收。`CodeOwnedMetadataCatalog.class` SHA256：`1a867e9c5744fb452a19e5aa5aa0be892e6ee25aee7b9d7fa03599fa45dc6630`。结果文件SHA256：`6530418103ae0417dda8ca0dcc1c8eac698a6cc10002a64e9993eca09fb74867`。
