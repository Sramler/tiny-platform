# 租户角色列表 403 修复记录

## 流程建模后续修复（252 / 253）

`/process/models/groups` 排查发现本地整个模型接口组没有载体。按 ProcessModelController 补齐 8 个 method+URI：读取列表/分组/详情使用 workflow:console:view；创建/更新/校验/部署/删除使用 workflow:console:config。仅按各作用域已有启用权限生成，不新增角色授权。

252 在集群 SpringLiquibase 执行成功，但本地因临时表默认 general_ci 与业务表 0900_ai_ci 冲突在插入前失败。保留已执行 252 原文；主入口改为幂等替代 253，显式指定临时表排序规则。253 已在本地真实执行成功；集群当前仍是 252 已执行，253 将在后续迁移时执行（预期不新增现有载体）。

两边直接查询均确认 PLATFORM、default TENANT 各 8 个接口及 8 条 requirement。临时 Java 校验器的 PASS 文案仍是角色读取断言，不能作为流程 HTTP 证据；流程数据证据为独立 SQL 查询。尚未完成真实登录 HTTP 验收、写入业务操作和全主 changelog fresh DB 回归。

## 后续共性修复：251

历史 197 只补 PLATFORM 基础控制面载体，已有租户缺少对应记录；原 Controller 漂移测试按跨作用域汇总检查，不能发现“平台存在但租户缺失”。251 针对 197 的角色、菜单、资源基础控制面目录，使用各租户已有启用权限补齐缺失载体。只处理源载体具有单一正向 canonical requirement 的情况，不降级复杂条件，不覆盖已存在或禁用的载体，也不新增 role_permission。

本地与集群均经真实 SpringLiquibase 成功执行，各新增 35 个载体及 35 个 requirement。本地复跑显示 Run=0；两边执行 `verify-tenant-foundation-carriers.sql` 都返回零行。本地可执行门禁 `verify-tenant-foundation-carriers.sh` 返回 PASS。门禁需要显式 E2E_DB_* 连接变量，退出码 0/1/2 分别为通过/缺口/环境失败。

新租户代码 `JpaTenantCarrierTemplateStore` 会派生这些平台模板；`PlatformControlPlaneCarrierPolicy` 未将角色、菜单、资源接口列为平台独占。本轮未改动派生代码，也未完成新租户真实创建回归。新增门禁尚未接入 CI，检查范围仅为基础控制面目录，不代表所有业务模块全覆盖。

页面 HTTP、无权限拒绝和跨租户隔离仍需真实身份验收；不能用零行缺口查询替代。应用镜像无需为了当前数据库查询生效而重启，但后续制品需包含新增 251 changelog。下文为 250 的历史记录。

## 原因及范围

本地和集群 `tiny_web` 的 `GET /sys/roles` 原先仅有 PLATFORM 载体；default（tenant_id=1）已有启用的 `system:role:list` 权限，但没有 TENANT 载体。集群 traceId `61637ee1949eaae454a28b1fc5dc75e6` 在模板匹配阶段被拒绝。

新增尾部迁移 `250-tenant-role-list-api-carrier.yaml`，已接入主 changelog。继续复用同一 Controller 和 URL，只为已有启用权限的租户补齐 GET 列表载体及 requirement；不授予账号权限、不修改平台载体、不开放写操作、不覆盖已有载体的限制。

## 已验证

- 本地：真实 SpringLiquibase 执行成功，关联数量断言为 1。
- 集群：真实 SpringLiquibase 执行成功；转发在随后校验连接时断开，改用 MySQL Pod 内只读查询核实：迁移记录 EXECUTED，TENANT 载体 id=20104，权限 `system:role:list`，negated=0；原 PLATFORM 载体 id=575 保持不变。
- 未调整应用账号来源网段限制；未更改密码、角色授权或停用鉴权。
- 集群重复执行验证未完成，不能声称已实测幂等；迁移含 NOT EXISTS，后续 Liquibase 依据已执行记录跳过。

## 验收缺口

尚未完成授权用户浏览器请求恢复、无权限用户拒绝、跨租户隔离的完整 HTTP 验收。修复数据已生效，但不能仅凭数据库正确宣称页面验收通过。

本次不包含角色详情、创建、修改等其他载体；也未完成新租户初始化路径回归。当前运行镜像未重打包，新迁移源已进入仓库主 changelog，后续构建应包含它。

## 回滚原则

优先追加补偿迁移，仅针对本次新增租户载体和 requirement，先核对是否已发生后续变更。不得删除原平台记录或已执行的 Liquibase 历史，不直接改写已执行 changeset。
