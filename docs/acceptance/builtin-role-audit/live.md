# 内置角色实际页面与接口验收

日期：2026-11-04。使用原 IDEA dev DEBUG（9000）及 Vite（5173）、实际 tiny_web。仅正常登录和读取；没有修改账号、补业务授权或撤销正式角色。

## 实际覆盖与边界

- PLATFORM 主体 platform_admin（1481）：实际读取角色管理、角色权限和展示授权；真实主体与请求证据见 `live-platform-subject.json`、`live-platform-menu-api.json`。
- TENANT 主体 default/admin（1，tenantId=1，ROLE_TENANT_ADMIN）：通过正常密码登录及可选提醒的“暂不设置，继续访问”进入；未绑定或绕过 MFA。证据见 `live-tenant-subject.json`。
- 管理员读取七个角色的配置，不等于以七个角色各自的账号执行了业务。未使用未知密码，未新建测试主体或授予权。角色 25、683、1050 的实际主体以及无现存主体的模板，不能用管理员会话替代验收。
- 1040 与 1050 的其他成员还受来源主体条件限制，不能把 1481 的允许结论外推给所有绑定者。

## 平台只读配置核对

实际在角色管理打开“展示与业务授权”，所有下列权限及展示配置 GET 均返回 200。无保存。

|角色|业务权限条数|显式展示选择数|
|---|---:|---:|
|1040|190|78|
|1050|176|47|
|1378|0|4|
|1396|117|23|
|2018|4|4|
|2019|1|4|
|2020|3|4|

证据：各 `live-role-{id}-permissions.json` / `live-role-{id}-navigation-grants.json`。展示选择只计 selected=true，不计整个可选树；1050 的树共 226 节点，实际选中 47 项。

平台字典 `/platform/dicts` 的投影 GET 200、items=[]；页面显示“当前没有可用的字典页签”，没有把已有业务权限自动转换成未选择的入口。见 `live-platform-dict-before.png`、`live-platform-dict-projection.json`。

## 租户正式迁移前

- `/system/dict`：投影 GET 200、items=[]，显示无可用页签，未调用类型/字典项业务列表。见 `live-tenant-dict-before.png`。
- `/system/role/constraint`：投影 GET 200、items=[]，显示权限空态。见 `live-tenant-constraints-before.png`。
- `/system/numbering`：投影返回 6 个已有写入口 5650–5655；页面读取配额被拒，创建/复制/派生不可用。`GET /sys/numbering/governance/quota` 返回 403，具体原因为 `Current enabled numbering subscription required`，不是据此推断缺角色授权。保留拒绝，没有创建订阅或补权。见 `live-tenant-numbering-quota.json`。
- 编号最终页面文案已通过 `live-tenant-projections-before.json` 记录；随后 HMR 回到 bootstrap 出现认证状态检查超时，截图单独保存为 `live-tenant-numbering-bootstrap-timeout.png`，不能把启动中快照当作业务结果。

## 其他租户页面（HMR 后，后端迁移前）

`/process/modeling` 已稳定进入页面，当前主体仍为 admin1/TENANT1，投影 200 items=[]，显示“当前没有可用的流程建模页签”；见 `live-tenant-modeling.json/png`。

流程部署、定义、实例、任务及调度任务的展示投影均 200 items=[]，但页面采集期间多次停在 bootstrap 或 8 秒认证检查超时，故 `live-tenant-flow-projections.json` 只证明投影读取，不记作这些页面验收通过。未执行任何流程/调度写操作。

此前 IDEA 窗口读取两次超时；随后用户恢复原 DEBUG，主审已核对 493/494 真实 SpringLiquibase EXECUTED。以下为重启后正常重新登录的结果。

## 迁移后最终采样

- 字典展示投影精确返回 9438/9439 两页签及 5820/5821/5818/5819 四增删入口，均非 conditional。类型与项页面可见新增、删除，编辑按钮均为 0。内置锁定数据的删除仍禁用；字典项未选择类型时新建仍禁用，未绕过这些对象条件。`live-tenant-dict-after.json`、`live-tenant-dict-items-after.json` 及相应 PNG 留证。
- 实际页面请求 `/dict/types`、`/dict/types/current`、`/dict/items` 均 200。类型新增表单正常打开并取消；完整监测该次草稿操作的 POST/PUT/PATCH/DELETE 为 0，见 `live-tenant-draft-cancel.json`。没有创建测试业务数据，无需清理。
- 流程部署页面实际加载，`GET /process/deployments?page=0&size=10` 200，页面无新增/删除等未选写入口。
- 调度任务页面实际加载 234 条当前范围记录，仅查询/重置/分页按钮，未选创建、编辑、删除及执行按钮均不展示。仅读取，未执行任何调度。
- 编号页面规则列表及模板差异 GET 200；配额 GET 403 仍为有效订阅条件，创建按钮被禁用，未选复制、派生操作不展示。未补订阅或业务授权。见 `live-pages-after.json`；其中调度首次 bootstrap 快照已由随后 `live-after-scheduling-task.png` 的稳定页面取代，不把首次快照算通过。

以上是指定真实主体的页面采样，不宣称 26 个内置角色逐一使用其本人会话执行了全部功能。

## 撤权证据使用范围

本轮没有为了验收撤销正式内置角色，也没有新增专用测试授权。复用既有 `../resource-role-lifecycle-20261104/RESTRICTED_USER_ACCEPTANCE.md` 的真实受限主体撤权证据：撤销编辑后同一旧会话的保存/预检/编辑读取均拒绝，独立查看仍可用；随后测试角色4192、用户3299和测试资源已清理，最终残留见该目录 `test-data-final.tsv`。

这属于历史真实证据复用，不代表本轮对所有内置角色重新做了撤权写入实测。当前轮迁移后的页面与接口结果另补，不以历史结果替代。
