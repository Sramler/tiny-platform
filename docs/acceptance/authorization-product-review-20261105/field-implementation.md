# 字段执行实现范围与验证状态

本文件记录分析之后的实施，不覆盖原分析基线。当前代码已接入、待主审统一编译与真实验收；不得以本文件宣称完成交付。

## 实现

- FieldAccess：可执行Capabilities与同来源Rules分别持有readable/writable稳定字段集合；没有mask虚假选项、没有通配未来字段。
- SourceAuthorization携带字段规则；Grant必须与签名来源规则相同，旧无字段源不自动获得字段许可。SourceAuthorization codec仅允许fieldRules缺失/null，保持原始五项required字段严格校验，未全局放宽JSON。
- FieldAccess.resolve先检查完整对象允许，再对每个来源逐阶段独立PDP；仅同来源在所有before/proposed/actual阶段允许才贡献字段。避免把PDP部分grantIds证据当完整授权，避免行与字段跨来源或前后状态拼接。
- NativeDemoUsageFields持有现有36字段唯一执行schema，原Definition校验及ExportOperationContracts复用，read仅可读、update可读写；没有把客户规则写成Java默认允许。
- 演示read/list输出definition按字段投影，Row返回fieldAccess.readable/writable；编辑读取仍用update动作。
- update/precheck对缺省字段保留服务端锁定旧值，未知字段拒绝；完整强类型校验后仅实际变化字段检查写权；最终实际值及幂等重放再次复核。
- 查询过滤productCode/status/usageDate只由拥有该字段读取规则的相同来源贡献行计划，避免通过过滤隐藏字段探测值。

## 范围边界

本次可执行字段目录仅demo read/update，覆盖普通列表read、编辑列表update、详情、预检及保存。create/delete/generate未宣称具有新字段规则，导出继续独立专用field动作链。其他业务对象尚无该执行契约，控制面必须显式不可配置。隐式从使用权限派生授予上限禁止；来源签名/上限/目录持久化与正式迁移由主审和后端工作者整合。

## 测试准备

FieldAccessTest8项（同来源行列、部分证明、前后切换、缺规则、投影/合并、显式拒绝、schema范围、签名不同规则）；NativeDemoUsageFieldProjectionTest3项（36字段边界、隐藏与保留、未知字段）；SourceAuthorizationCodecTest追加字段回执往返。最初定向FieldAccessTest使用错误二段action标识导致6项构造失败，现已改为三段规范值，待统一复跑；不把该次失败记成通过。

## 交付核查补充

- 字段拒绝在`Context.fields`、`verifyFieldUpdate`和最终实际值复核处均转为Spring `AccessDeniedException`，由现有全局处理器输出403；没有将领域`SecurityException`直接抛到Web层。真实HTTP拒绝仍须主审验收。
- 12份测试`OperationConfigurationFixture`从独立、明确的`test-operation-field-capabilities.tsv`读取4项demo字段能力，补齐测试配置与执行契约一致性，不增加生产运行时兜底。
- 配置读取测试同步第6列字段目录并按生产规则计入摘要，增加字段目录篡改摘要拒绝及执行点不支持字段目录的拒绝；发布测试同样拒绝未登记执行能力的字段配置。
- 创建、后台生成与导出分别有独立业务授权。当前新增字段规则不自动覆盖这些动作；read不可见不等于独立export字段动作被撤销。若需跨动作敏感字段约束，应显式配置并实现对应执行契约，不能由UI隐藏或从read规则隐式推导。本轮不能声称全部动作字段闭环已完成。
