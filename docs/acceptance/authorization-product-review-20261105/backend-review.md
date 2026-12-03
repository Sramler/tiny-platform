# 业务动作、事实属性与字段权限核查

2026-11-05，只读实际本机 tiny_web；先读规则93及当前授权基线。未修改业务代码、授权或账号。

## 覆盖

当前数据库411个动作、520个执行点绑定、9592个动作属性条目（重复出现按动作计）：RESOURCE 7188、ENVIRONMENT 1993、SUBJECT 411。10个业务执行契约提供器。501个字面量执行点的资源类型/属性集合与数据库逐项比较，无差异；其余19点已定位：16个调度循环生成执行点、3个策略发布共享契约。没有重新编译运行态Registry，因此这19点只记源码定位与人工检查，不冒充运行全量校验。

机器清单：[动作及属性](operation-attributes.json)、[执行点与提供器](execution-bindings.json)、[逐属性TSV](action-facts.tsv)、[覆盖口径](backend-coverage.json)。动作JSON含模块路径、action、resource_type、execution_points、provider_files、attributes和revision。

## 三种信息不能等同

- 对象事实：可信执行处提供给条件计算的RESOURCE属性，例如creatorId、builtin、proposedState。数据库定义类型，业务实现提供实际值。
- DTO字段：读写协议字段，包括修订号、请求命令ID、业务表单字段。此次未枚举全部DTO，因此不能声称9592条属性覆盖所有业务字段。
- 字段权限：决定具体业务字段可读、脱敏或可修改，需要字段语义、允许动作和真实输出/写入执行器。属性名可用于条件不等于具备该字段的读写权限控制。

导出已有专用field执行点（ExportOperationContracts.java:57、64），其RESOURCE.field是该专用裁决的对象事实；不能外推所有表单都有字段权限。本次没有证明通用字段管理、字段脱敏和写入白名单全量覆盖。

## 执行与编辑模型

`JdbcOperationConfiguration.java:71–95`读取operation_definition和operation_execution_binding，核验revision、digest、实际执行点集合、资源及属性类型。客户动作配置由数据提供，但客户不能仅增加一条任意属性就让业务实现产生可信事实。

`PolicyModel.java:141`的Grant明确保持来源、动作和对象条件不可分割。`PolicyDecisionPoint.java:62–114`按同一来源核对主体、作用域、动作、类型、期限及条件，正式来源自身策略也须满足；显式DENY及UNKNOWN仍拒绝。分开配置功能权限与数据权限不能导致分别合并权限并集与范围并集。

`RoleNavigationGrants.java:57–87`的入口授权保存接收businessConditions与removeBusinessPermissionIds，并调用同一GrantConditionCommands事务写入。它已经是业务条件编辑入口，名称若仍让用户以为仅控制展示，会产生误解。相同permissionId由多个入口共用时，修改条件影响共享动作，应显示影响范围。

## 最小产品收敛建议

功能选择和数据范围可分区或分页签；必须同源回显、明确对象/动作绑定及保存影响。重复勾选业务权限的两个编辑入口应建立一个主工作流。数据范围可复用，但不能自动应用所有动作。字段权限能力应按实际执行覆盖单独标记，未实现的对象不能展示一个看似可生效的字段配置开关。

本轮未完整验证跨角色范围合并、SQL谓词编译及字段输出执行，也未做写入实验；这些属于后续针对性验收，不可由静态全量清单替代。
