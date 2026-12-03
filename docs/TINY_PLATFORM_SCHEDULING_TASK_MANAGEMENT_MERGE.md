# 调度任务管理业务合并

2026-09-10 修正：上一版只合并页面入口，未完成业务合并；以下为本轮实际实现。

- 平台调度页保留“任务管理”，移除独立的“任务类型”标签。
- 新建任务直接选择已注册 BEAN 执行器，填写参数与执行策略，不请求任务类型列表，不创建或要求 typeId。
- `scheduling_task` 新增 `executor` / `param_schema`，type_id 允许为空。参数与执行策略归当前任务所有。
- 旧任务按同租户类型复制执行器、Schema、有效超时/重试配置；旧 API 的 typeId 输入保留兼容，不能与 executor 同时提交。兼容路径仍校验租户归属。
- 服务端校验执行器注册、JSON 参数、Schema、非负超时/重试与并发策略。执行时使用任务自己的配置；入队仍固化快照，保留旧快照格式。
- Liquibase 255 关闭数据库任务类型菜单并推进 MENU_CONFIG 版本。旧 URL/动态菜单组件键保留为统一页面兼容入口，不再打开类型维护弹窗。

DAG 继续引用 taskId。没有引入在线 Java/Shell 源码编辑；后续白名单 Shell 实施与部署验收边界见文末及 `TINY_PLATFORM_SHELL_EXECUTOR.md`。

## 验证

在 `tiny-platform-ui` 目录执行：

```sh
npm run test:unit -- src/__tests__/module-pages/SchedulingTask.test.ts packages/runtime-ui/src/pages/runtime/PlatformSchedulingModule.test.ts src/__tests__/module-pages/TaskType.test.ts
npm run type-check
npm run verify:module-boundaries
```

完整本地联调入口（仓库根目录）：

```sh
bash scripts/platform/verify-platform-local-dev-stack.sh
```

后端定向回归（包含启动模块依赖构建）：

```sh
mvn -pl tiny-platform-boot -am -Dtest='*Scheduling*,TaskExecutorServiceExecutionContextTest,TaskWorkerServiceFairnessTest,TaskWorkerServiceCancellationTest,TaskExecutorRegistryTest' -Dsurefire.failIfNoSpecifiedTests=false -DfailIfNoTests=false install
```

本轮验证记录（工作区变更，非已提交 SHA）：

- 任务页面、平台入口及调度 API/幂等回归：4 个文件、32 项通过。调度后端相关回归及启动模块构建通过。
- UI 模块边界检查通过；`git diff --check` 通过。
- 新服务启动与迁移完成后重跑 `verify-platform-local-dev-stack.sh` 返回 0；认证 Tier1 通过，Tier2 未开启。
- 已重新启动 9000 后端，真实 SpringLiquibase 执行两条 255 changeset 成功；重启 5173 前端并使用 `--force`，清除旧 Vite 进程提供的软链接组件缓存。
- 真库 235 条旧任务中，234 条复制到了执行器；剩余任务 235 原类型本就没有执行器，未替它猜测执行器。编辑此历史任务时必须补齐有效执行器。
- 全量 `vue-tsc --build` 未通过：未修改的 `src/layouts/Sider.vue:360` 报 `Property 'url' does not exist on type 'never'`。
- 浏览器完成平台测试账号密码与 TOTP 登录，实际新建任务 704，编码 `merge-business-20260910-0946`，执行器 `upperCaseExecutor`，typeId 为空。
- 通过真实 API 创建单节点手动 DAG 460 并激活、触发：运行 475、实例 753 均 SUCCESS，日志包含 `MERGE BUSINESS VERIFIED`。浏览器运行历史页可见 SUCCESS 与节点记录；点击“查看日志”后也可见该完整输出。
- 保留上述无 Cron 的手动验证任务链作为本地可检查样例，不影响已有业务数据。租户隔离由后端回归覆盖；本轮真实浏览器闭环使用 PLATFORM 身份，不把历史失效租户登录态当作租户验收证据。

复验脚本（使用有效本地 Session storageState；不会打印 Cookie）：

```sh
node scripts/verify-task-management-merge.mjs tiny-platform-ui/e2e/.auth/task-merge-platform.json merge-business-20260910-0946 'MERGE BUSINESS VERIFIED'
```

脚本每次新增一个独立手动 DAG，并保留运行历史供检查。Session 过期时先通过 `tiny-platform-ui/e2e/setup/generate-auth-state.mjs` 重新登录。

## XXL-JOB 参考重构：独立执行闭环（2026-09-10）

参考本机 `/Users/bliu/code/xxl-job`，提交 `c2bbb46`：

- `xxl-job-admin/.../business/model/XxlJobInfo.java` 区分执行器组、Handler、参数和触发配置。
- `xxl-job-admin/.../business/controller/JobInfoController.java` 将任务保存、定时启停和手动触发分开。
- `xxl-job-admin/.../business/scheduler/type/ScheduleTypeEnum.java` 当前启用 NONE、CRON、FIX_RATE；FIX_DELAY 为注释状态，不能仅根据历史说明照搬选项。

本阶段实际落地：

- 新增 `POST /scheduling/task/{id}/trigger`，使用运行控制权限、CSRF/Session 和 fail-closed 幂等门禁；同一幂等键重复提交返回 409。
- 独立触发直接持久化任务实例及执行快照，不创建隐藏 DAG。Worker 对完全没有 DAG 关联的实例免除依赖检查，完成后不释放任何下游节点。
- 新增 `GET /scheduling/task/{id}/runs`，按任务及当前运行域隔离，仅查询独立实例。任务链节点记录仍从任务链历史查看。
- 页面增加确认后的“执行一次”、分页执行记录、刷新状态和执行日志。将当前本地执行器准确标为 JobHandler，不冒充远程执行器集群。
- 修正 Worker 重试次数边界：`maxRetry=N` 代表首次执行之外最多重试 N 次，总尝试上限 N+1。此修正同时适用于 DAG 节点；原配置为 1 的任务现在确实会重试一次。
- Liquibase 256 为新端点建立平台和已有租户的权限载体及 requirement，复用已有权限，不新增越权通道。

本节阶段未实现：独立任务 CRON/FIX_RATE 定时启停、执行器注册发现及路由、告警投递、在线 GLUE。定时触发仍归现有 DAG 配置所有。历史 Shell 占位实现已在后续白名单 Shell 阶段移除，部署状态见文末。

工作区验证证据（非提交 SHA 验收）：

- 调度定向 Maven reactor 测试及 install 通过；任务 Service 66 项、新 Controller 2 项通过。Worker 重试/取消 12 项通过，覆盖 0/1/2 次重试耗尽边界。
- 前端任务页、平台入口、API 和幂等：4 文件 34 项通过。
- 真实 SpringLiquibase 执行 256 成功，9000 后端与 5173 前端已重启。
- PLATFORM real-link API：独立任务成功、编辑后既有快照不变、重复提交拒绝、禁用任务拒绝、失败后重试一次并以 attemptNo=2 结束全部通过。最后一轮临时任务 710、成功实例 762；执行完成后对称清理任务、实例、执行历史及调度审计。
- Playwright CLI 真实页面：任务 704 的确认执行 → 实例 759 PENDING → 刷新 SUCCESS → 日志 `MERGE BUSINESS VERIFIED`。已删除本轮实例 759 及其历史和触发审计，保留原任务 704 和原 DAG 460/运行 475。
- 真实跨租户浏览器验收未执行；跨租户拒绝由定向 Service 回归覆盖。
- `verify-api-endpoint-controller-drift.sh` 已运行但未通过：现有全上下文扫描加载两个审计测试的 TestConfig，导致 `apiEndpointEntryRepository` Bean 重复注册，尚未执行载体断言。不能将真实平台接口成功替代该全量门禁。
- 全量 type-check 仍被 `src/layouts/Sider.vue:360` 的既有 `url`/`never` 错误阻塞。
- 最终 local-dev-stack 验证返回 0（已完成 reactor install 后使用 SKIP_MVN=1，认证 Tier1 通过、Tier2 未开启）；UI 模块边界检查通过。专用验证 Session 已通过 `/auth/logout` 注销，旧 Session 返回 401，本轮生成的认证状态文件已删除。

新增可重复 real-link API 验证入口（需已导出的本地 DB/E2E_DB 环境及真实登录生成的 Session 文件）：

```sh
node scripts/verify-standalone-task.mjs /absolute/path/to/real-login-state.json
```

此脚本不创建任务链，不使用 Bearer 或业务 API mock；默认 finally 清理专属任务数据。若失败时实例仍在排队/运行，会报错并保留该精确任务 ID，避免与 Worker 竞争删除活跃数据。Session 在本地后端重启后可能失效，应重新真实登录。源码变更可回滚；256 为仅新增端点权限载体的迁移，回滚代码不需要删除业务任务数据。

## 任务参数双模式编辑（2026-09-10）

- 新建/编辑任务使用共享 `JsonParameterEditor`，在 JSON 源码和顶层字段编辑间切换；支持新增、删除、改名及明确的 string/number/boolean/null/object/array 类型。
- 对象和数组的字段值仍以嵌套 JSON 编辑，不声称已实现递归树编辑或 Schema 自动生成表单。日期保持字符串，不自动转换；大整数保留原始数字文本，切换不会经过 Number 再序列化。
- 空参数等价空对象；语法错误、任意嵌套层级的重复键、错误类型和 Schema 不匹配显示错误并阻止保存。字段模式中无效草稿不会覆盖已生效参数，也不能静默切回源码丢掉草稿。
- “整理格式”整理顶层字段布局，并保持嵌套值的原始数值字面量。参数与 Schema 的后端存储和执行快照契约不变。
- 内部输入使用 Form.ItemRest 隔离，只通过复合控件通知外层表单变更，避免一个 Form.Item 收集多个字段的问题。
- 本阶段只接入任务新建/编辑；任务链、节点覆盖参数复用和敏感参数密钥引用能力尚未实施。
- 自动化：6 个测试文件、41 项通过，包括真实 Ant Design Form.Item 组件交互、精度保留、重复键及 Schema 错误。开发栈基线和 UI 模块边界通过；全量 type-check 仍有既有 `Sider.vue:360` 错误。
- Playwright 实际新建弹窗验证源码→字段→源码：布尔值、大整数及嵌套对象保持原值，最终页面 0 errors（2 项原有 warnings）。取消未保存草稿，没有新增业务数据；专用 Session 已注销且认证状态文件已删除。

复验：在 `tiny-platform-ui` 下运行 `npm run test:unit -- --run src/__tests__/JsonParameterEditor.test.ts src/__tests__/jsonParameters.test.ts src/__tests__/module-pages/SchedulingTask.test.ts`。

## 基础配置负责人（2026-09-10）

- 增加可选 `owner` 文本字段（最长 128 字符），基础配置保持编码/名称、描述/负责人两行双列；详情同步展示。
- DTO、实体、前端 payload、创建和更新同步接入。保存去首尾空格；更新不传 owner 保留旧值，传空字符串清空。旧任务默认 NULL，不从 createdBy 猜测业务负责人。
- owner 不绑定账号、不授予权限、不替代 createdBy，不改变执行快照。
- Liquibase 257 已通过真实应用启动执行；真库确认 `owner varchar(128) NULL`，前后端健康接口均返回 200。
- Service 67 项及 Controller 定向回归通过，任务页 10 项通过（覆盖负责人编辑回填和提交）。前后端已重启加载最新制品。

## BEAN / 白名单 Shell（2026-09-10）

> 历史实施记录：下述本机 `sudo`/`timeout` 方案已移除。当前 Shell 模式仅走 SSH 介质，见 [Shell 任务执行边界](TINY_PLATFORM_SHELL_EXECUTOR.md)。

后续高级配置的 WAIT/DISCARD 策略、重试间隔及验收边界见 [任务阻塞策略](TINY_PLATFORM_TASK_BLOCK_STRATEGY.md)。覆盖执行仍未开放。

- 任务配置保持双列，运行模式切换 BEAN / Shell；Shell 只能选择当前运行域获授权、携带完整内容摘要的脚本标识。参数继续使用 JSON 编辑器，不开放命令、文件路径或源码输入。
- 新增部署配置 `tiny.scheduling.shell`，默认关闭；服务端登记脚本、校验 SHA-256、参数 Schema 与运行域，在执行时再次校验。任务/快照复用现有 executor 字段，无新增数据库迁移和 API 路由。
- 移除历史 Shell 占位成功行为；实际子进程退出码、输出、超时和失败接入现有执行结果/重试链路。完整部署说明见 [Shell 白名单执行器](TINY_PLATFORM_SHELL_EXECUTOR.md)。
- 验证：后端调度定向 reactor install 成功；Shell 专项 6 项通过（含授权过滤、真实子进程及取消）；任务页面与参数编辑共 19 项通过。前后端重启成功，真实 MySQL 应用启动完成。
- real-link BEAN 回归通过成功执行、幂等、禁用拒绝、快照隔离及失败重试（attemptNo=2）；测试任务、实例、历史及审计已清理。真实执行器目录确认 BEAN 可用、关闭的 Shell 与旧别名不暴露；验证 Session 注销后返回401，认证状态文件已删除。
- **尚未验收**：Linux 专用账户下 sudo/GNU timeout 的 Shell 端到端执行。本机 macOS 无所需执行环境，保持关闭；没有修改系统账户/sudoers，没有把同账户子进程单测当成部署验收。本阶段不宣称 Shell 已在本机业务启用。
