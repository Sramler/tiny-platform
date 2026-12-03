# 有限字段与生命周期验收脚本：独立复核

2026-11-10，只读复核最终候选；本复核没有运行脚本、HTTP、浏览器、数据库或 Maven，也没有修改账号、角色、来源或业务数据。结论限本轮 `session_console.py` 的固定范围、恢复、未决写及清理编排，不代替正式验收和数据库残留回执。

最终复核文件与证据：

| 文件 | SHA-256 |
| --- | --- |
| `session_console.py` | `e3ffdcab3c9b0f8420b3ab81c0425067e5377c8714d1e1cb5ded5f82aad2a0d1` |
| `test_session_console.py` | `4dc4b0c85b99accc303a1c54efb5a26627d0bb5cf9065e3939198abb6804ad67` |
| `session-console-offline-tests.log` | `c41bfee692b9ac4624d5ba75ecdff26ae24941563a8aa064ac51ad3dff77006b` |

作者提供的最终离线日志记录 41 项通过；复核者核对了日志和文件摘要，没有重复运行测试。先前两条增量守卫已逐行核对：底层 raw call 不能重新提交已记录的 A/A2/B 阶段；D 已绑定后，保存旧 initial draft 也不能恢复 create 来源。下方原流程行号对应首次复核候选，最新增量使后续行号顺延；以方法名及上述最终摘要定位。

最后的有限字段增量也已复核：`fixed_field_operation` 的管理员 seed 仅使用原批准范围，在同 D、CODE、本轮产品名标记核对后，提交单个 `apiKey="fixture-marker-not-a-credential"`；不得覆盖其他已有值。tester 负例仅允许当前 A/row 阶段的专用操作准备单个 `apiKey="forbidden-field-probe"`，只有 403 才记录预期拒绝；命令在发请求前进入持久禁止提交名单。若错误接受 prepare 200，不保存可提交 preview，立即进入 cleanupOnly 并记录安全失败；所有 commit 路径均拒绝该命令。正常 T create 仍只提交 11 必填字段。浏览器 ref 仅扩为受限 `(?:f[0-9]+)?e[1-9][0-9]*`，支持 `f1e16`，未开放任意选择器或脚本。

在本轮范围内，未发现最终候选仍扩大主体、动作、数据范围或期限的阻断问题：

- `session_console.py:80` 固定唯一运行和绝对期限：首次 A/A2 到期为原开始时间 +10 分钟，替代 B 为 +25 分钟，工作窗口为 +30 分钟；不覆盖已有 journal。`session_console.py:512` 恢复重新核对这三个原期限、run 时间前缀、用户名、稳定编码及两角色编码，只进入清理模式。
- `session_console.py:96` 写入白名单仅允许本轮新 T、R/R2、单行 D 和已准备的精确阶段命令；禁止共享角色写入、授予上限和旧来源复活。创建受既有允许产品码 `RV20261031DEMOAUTH`、本轮产品名标记及固定字段集合限制；取得 D 后不能再提交第二个 create。产品名只是归属核验标记，不充当 PBAC 可信属性。
- `session_console.py:126` 审批固定申请人 1481 与独立审批人 3289；申请正文、原绝对截止及确认摘要不能改写。精确撤销保持原 assignmentId 与 generation；B 必须在 A 的精确 REVOKE 已 APPLIED 后新建，旧请求不改指向替代来源。
- `session_console.py:192` 发写前持久化未决记录；未知结果阻止后续写入。`session_console.py:543` 结果确认核对原 commandId、verb 和最小回执；update 还核对原目标和历史修订。403、UNKNOWN 和缺席不等于未执行；未获得 prepare 响应的命令只弃置，不发 commit。
- `session_console.py:609` 清理前通过当前正式 GET 独立核对 T 的用户名/稳定编码/非内置状态、R/R2 的完整原定义/平台作用域，以及四个 permissionCode 与 ID。不能只凭 journal 内的 ID 清理既有对象。
- `session_console.py:638` 先取消本轮未批准 GRANT，再按精确来源撤销；PBAC 过滤后的 role options 缺席本身不能证明已撤销，必须有原精确 REVOKE 的 APPLIED 回执。之后只清空两测试角色的已知来源和导航，再停用，保留审计。
- `session_console.py:682` 覆盖浏览器 create 已成功但尚未 bind-data 的窗口：首次 GRANT 的正常响应、丢响应恢复及清理当前读均保存 browserCreatePending；只有精确来源已撤销、两角色来源清空并停用后，才用管理员现有权限读取该产品码的 0/1 条残留，并核对本轮标记、锁定 D 后正常删除。此处只证明残留归属/清理，不把历史未知命令改判为 NOT_APPLIED_FINAL。
- `session_console.py:716` 仅写入 `httpCleanupComplete` 和 `awaitingIndependentDbReceipt`。真实 DTO 已对齐：角色 PUT 为 204、申请取消状态为 CANCELED、demo 分页列表为 rows。

仍需保留的边界：

- 清理以当前正式权限和独立审批可用为前提。若发生不可确认的写入、目标漂移或来源不可见且没有精确撤销回执，脚本停止并保留未决状态，不能宣称已清理。
- 重启不保存或恢复 tester 密码/Session。若 tester commit 未知且原主体会话已丢失，不能由管理员冒充原 actor 查询结果；需原会话或独立只读事实核验处理，不能自动重放或新增命令。
- 来源关闭后的残留读取不是历史提交结果查询，也不代替数据库真值。最终仍由主任务按精确 T/R/R2/D、分配来源 ID 和保护表基线执行独立只读核验；本复核未执行或验证 `restricted_db_receipt.py` 的真实运行结果。
- 离线 41 项与本静态复核不证明实际 SpringLiquibase 启动、正式 UI/HTTP 字段限制、自然到期撤权或真实并发锁行为。字段 403 应结合当时同对象 description 正向许可、响应拒绝理由及 D 修订/摘要不变核验；不能只凭任意 403 证明字段层拒绝。正式计时和实际授权写入状态以主任务 journal 与回执为准。
