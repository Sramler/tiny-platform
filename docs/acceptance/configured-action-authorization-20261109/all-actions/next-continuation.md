# 授权执行契约与旧模板链收敛

本轮完成旧隐式模板链退役和三组已核对 API 的完整动作契约补充。没有新增角色来源、扩大数据范围或修改账号；**不代表全部动作已经完成运行验收**。

## 实际变更

1. **旧模板链退出运行制品。** 移除 31 个生产类型及 4 个对应旧测试类型，包括历史平台租户推导、自动复制模板、从载体访问要求推导角色权限的链路。精确路径见[退役清单](../../../../scripts/platform/retired-tenant-template-types.txt)。各所属模块 Maven 生命周期清理退休顶层及内部类，[退役门禁](../../../../scripts/platform/verify-tenant-template-retirement.sh) 防止源码、引用和编译残留回流。残留启用旧自动初始化配置时明确启动失败，不静默忽略或恢复旧逻辑。
2. **正式 Native 模板保持显式。** [NativeTenantBaseline](../../../../tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/pbac/NativeTenantBaseline.java) 继续要求明确的已发布模板 ID、版本与摘要；[正式实例化](../../../../tiny-tenant-management-spring/src/main/java/com/tiny/platform/tenantmanagement/infrastructure/spring/pbac/JdbcTenantBaselineInstantiation.java) 只为模板显式 grants 创建来源，访问 requirements 不推导授权。不自动授予导航；当前模板契约不支持的 navigation 字段明确拒绝。当前授权、来源回执、来源摘要及提交前重验保留。
3. **已核对动作检查集合进入模块契约。** [字典](../../../../tiny-dict/tiny-dict-api/src/main/java/com/tiny/platform/authorization/contracts/DictionaryOperationContracts.java) 42 点（平台 19、租户 23）、[幂等](../../../../tiny-idempotent/tiny-idempotent-api/src/main/java/com/tiny/platform/authorization/contracts/IdempotentOperationContracts.java) 13 点、[审计](audit-entry-contract-review.md) 16 点，共增加 71 个已核对执行点。声明只记录真实当前主体的执行检查，业务权限码从数据配置取得。对象条件、显式拒绝、源失效、凭据协议和事务边界不因标记完整契约而省略；没有把动态或异步路径统一猜成一个主动作。

## 验证结果与适用范围

[最终测试回执](next-continuation-test-receipt.json) 独立核对最终日志及 19 份 Surefire XML：**154 项通过，0 失败、0 错误、0 跳过**，完成时间为 2026-11-09 20:34:54 +08:00。回执绑定每份报告、测试源码及关键生产源码 SHA。31 个生产类型和 4 个旧测试的源码及编译残留均不存在，DDD 门禁通过。

154 是本轮定向运行总数，包含此前用例，不能与上一阶段总数相加。Native 测试使用记录型 JDBC 和真实事务回调，不等于真实租户创建或 MySQL 并发验收。

[只读真实库复核](entry-contract-after.json) 使用 read-only / rollback，核对实际库及服务器身份，调用生产 API 要求校验器：

| 项目 | 结果 |
| --- | ---: |
| 已安装执行点 | 523 |
| 已有完整动作契约的执行点 | 123 |
| 启用 API 载体行 | 1607 |
| 已核对且配置一致的 API 行 | 404 |
| 尚未核对完整执行检查的 API 行 | 1181 |
| 认证协议行 | 2 |
| 非运行态的历史租户模板行 | 20 |
| 本次实际配置不一致 | 0 |

初版 probe 的 22 条报告来自 **20 条 TENANT 模板被错误当成 PLATFORM 运行载体，加上 2 条认证协议被错误套用业务契约**。最终按 `resource_level` 区分模板，并复用真实 `DefaultSecurityConfig` 认证协议分类；两类都保留在结果中，未删除记录绕过校验。初版 lambda 编译问题也仅在测试探针中修正；[初版结果](entry-contract-initial-probe.json) 保留，不作为最终验收。

## 重启后实际页面与接口

原dev按原命令重启为72092，于20:37:47.197完成启动，591条Liquibase变更集已最新，见[启动回执](next-continuation-restart.json)。当前主体1481、PLATFORM作用域的[实际证据](next-continuation-ui.json)确认：

- API31两次手动添加未执行的额外权限并保存，均返回400 / INVALID_RESOURCE_CONFIGURATION。独立GET仍为20526单项、修订0；拒绝后两行草稿保留，重新加载清理为一行、保存禁用。
- 认证审计与授权审计的列表、摘要均返回200；幂等三个指标接口均返回200。这是本轮现有主体的页面读取验收，不扩展成受限主体、导出或全部写入生命周期已通过。
- 字典列表接口200、总数25，但页面323下的9435、9436、9437页签虽启用，角色1040未作展示选择，投影返回空集合。该边界与[既有角色审计](../../role-1040-resource-audit/permission-review.md)一致；未自动补权，字典页面验收仍未通过。

## 未被本轮结果覆盖

- 1181 条未核对 API 行仍显式标记 `UNREVIEWED`，不是已证实缺陷，也不能算闭环完成。只读一致性不替代页面保存、受限范围、撤权后旧会话拒绝及并发回滚验收。
- 以上页面读取和API31拒绝验收没有覆盖字典页签、全部业务增删改、受限主体或异步生命周期。
- [调度 916 / 920](scheduling-disposition-evidence.md) 缺少可追溯的原执行退出证明及不覆盖原结果的正式处置协议，仍未处置。不能解除现有 TERMINATE 门禁或补写终态来清账。
- 审计查询原有全租户锁及已下线租户导出条件本轮未调整；幂等 `console.list` 仍有整表共享锁及 10000 条预算，不以契约补充或指标读取成功声称这些安全配置与性能边界均已解决。

本轮[环境基线](next-continuation-before.json)与[保护集合基线](next-continuation-protected-before.json.gz)对照[最终九类保护回执](next-continuation-protected-after.json)，新增及原行变更/缺失均为0。[最终只读回读](next-continuation-final-readback.json)的策略、配置、509摘要及任务保护检查全部为true；API31原值由上文独立GET核对。未新增授权、恢复旧来源或修改账号。
