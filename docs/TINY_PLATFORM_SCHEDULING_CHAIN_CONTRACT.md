# 任务链对外路径

- 页面主入口：`/scheduling/chain`、`/platform/scheduling/chain`。
- 详情与历史：主入口后追加 `/detail`、`/history`。
- 旧 `/scheduling/dag` 页面及详情、历史重定向到 Chain，保留 query/hash。
- API 主入口：`/scheduling/chain`；所有原 DAG 子路径保持相同参数和 DTO。
- `/scheduling/dag` API 暂保留兼容，通过同一 Controller 方法执行，权限及租户隔离不变。
- Liquibase 266 复制旧接口完整 requirement 分组，并迁移菜单路径、更新 MENU_CONFIG 版本。
- 权限码继续使用现有 scheduling 控制台及运行控制权限，不新增第二套授权语义。
- 数据库表、内部 DAG 算法、dagId 字段和内部类名保持不变；本次不做存储迁移。

回归必须覆盖新旧接口授权等价、租户隔离、菜单及深链导航、保存/发布/运行历史。

## 本地验证（2026-09-12）

- boot reactor 构建成功，最新后端启动成功，SpringLiquibase 266 执行成功。
- 53 项前端定向测试通过（API、幂等请求、平台路径、管理页签、路由守卫与旧链接跳转）。
- 真实库：160 条 Chain 载体；缺失别名 0，主权限差异 0，缺失 requirement 0。
- `verify-api-endpoint-controller-drift.sh` 已运行但未通过：测试上下文加载两个同名 `apiEndpointEntryRepository` Bean 后终止，未执行映射断言。不能以 SQL 比对替代该门禁。
- 尚未完成认证后的浏览器保存、发布、运行以及跨租户 real-link 回归。
