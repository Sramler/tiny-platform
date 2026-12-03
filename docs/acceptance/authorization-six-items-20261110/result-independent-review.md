# create/update 结果查询：独立摘要复核与真实验收请求

2026-11-10，仅静态读取源码、归档和摘要；没有发送 HTTP、运行验收脚本、访问数据库或改变运行服务。主任务报告已重启 dev 制品并加载 517/518；本记录不将该报告替代实际启动日志和 Liquibase 回执。

旧 [manifest](result-evidence/manifest.json) 保留不变，其 SHA-256 为 `38c9243b74450993567a9efac0529faa835f29e6cfd1d92cb07e6c79dbb3dfb2`。重新核对所列 29 个文件，28 个摘要仍匹配，包括全部结果查询生产类、测试、前端文件、517 迁移类与 YAML。唯一变化为 `tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml`：归档摘要 `a06e176ee7d0dbd69181ab90e7193d396973f1c2e70f891e8cd774d7f4b6391e`，当前摘要 `587b3e555257cf537004d49372735ba1d015a0bfa97d26c5ec1ff103a2a87ee9`。当前清单第 1943 行包含 517，第 1947 行包含 518。旧 master 正文未归档，因此这里只证明该文件已变及当前 include 状态，不凭摘要断言差异只有 518。旧 48 项后端、163 项前端证据仍只代表原记录对应的运行，不自动延伸为新制品的整体验收。

准确 HTTP 契约见 `tiny-export/tiny-export-web/src/main/java/com/tiny/platform/infrastructure/export/demo/NativeDemoUsageController.java:20` 至相邻方法，以及 `tiny-export/tiny-export-api/src/main/java/com/tiny/platform/infrastructure/export/core/NativeDemoUsageConfirmation.java:12`：

- `POST /demo/export-usage/prepare/update` 的正文仅含 `commandId`、`input`、`expectedActorId`、`expectedScopeType`、`expectedScopeId`。更新 `input` 仅含字符串 `id`、字符串 `expectedRevision` 和本次显式修改的 `definition`。
- prepare 返回裸对象 `{previewId,commandId,verb,inputHash,sourceHash,releaseEpoch,expiresAt}`；UUID 为小写标准形式，`releaseEpoch` 是字符串，`expiresAt` 是绝对 Instant。不得用客户端估计的五分钟替代响应值。
- `POST /demo/export-usage/commit/update` 的正文仅含 `{commandId,previewId}`；成功返回裸 `{mutation,generation}`，本轮 mutation 非空、generation 为 null。
- `GET /demo/export-usage/commands/{create|update}/{commandId}/result` 无正文、无 actor/scope/preview 参数，使用原主体当前正式 Session 与作用域。返回裸 `{commandId,verb,status,mutation}`；没有 `data` 包装。`mutation` 只含 `{commandId,resultRevision,affectedIds}`，修订号和对象 ID 均为字符串；历史 resultRevision 不能作为当前保存修订号。
- Controller 设置 `Cache-Control: no-store` 与 `Vary: Cookie, Authorization`。结果不含输入、preview、来源证明或业务字段。403 是错误响应，不是 `Result` 的第四种状态；具体 ProblemDetail 的 reason/code 随实际拒绝层而定，不应硬编码一种错误正文。

最小真实场景只使用已批准的 T、R/R2、D 和原绝对窗口，不增加行、动作或来源。优先使用 update 完成四态验证，避免为了查询 create 而保留已应撤下的创建来源。令 `C_DONE` 为 T 已通过 UI 成功提交的 description-only update 命令，`C_IDLE` 为另一个新 UUID，只准备同一 D 的允许 description 更新、不发送 commit。准备时使用 D 的当前 revision：

```json
{"op":"call","actor":"tester","path":"/demo/export-usage/prepare/update","body":{"commandId":"<C_IDLE小写UUID>","input":{"id":"<D字符串>","expectedRevision":"<D当前revision字符串>","definition":{"description":"<本轮虚构草稿标记>"}},"expectedActorId":"<T字符串>","expectedScopeType":"PLATFORM","expectedScopeId":null}}
```

这只准备原生预览，不发布业务更新。应在剩余有效授权超过 300 秒时准备，且最终确认响应 `expiresAt` 严格早于当前主体认证/授权来源的到期时间。若预览和来源同时到期，之后 403 是正确结果，不能将其记为 NOT_APPLIED_FINAL 验收失败或延长原窗口。

四个结果请求如下；示例使用现有 console 的正式 Session，均为 GET，没有自动写重放：

```json
{"op":"call","actor":"tester","method":"GET","path":"/demo/export-usage/commands/update/<C_DONE>/result"}
```

预期 200，`commandId=C_DONE`、`verb="update"`、`status="APPLIED"`，`mutation.commandId=C_DONE`、`mutation.affectedIds=[D]`、`mutation.resultRevision` 等于该次原 update 的历史结果修订。此请求必须发生在当前 update 授权仍有效且 D 仍存在时。

```json
{"op":"call","actor":"tester","method":"GET","path":"/demo/export-usage/commands/update/<C_IDLE>/result"}
```

在准备响应的 `expiresAt` 之前、从未发送 commit，预期 200，`status="UNKNOWN"`、原 commandId/verb 匹配、`mutation=null`。随机不存在 UUID 不适合此用例：缺少原准备时应拒绝，不能证明 UNKNOWN 或未执行。

```json
{"op":"call","actor":"tester","method":"GET","path":"/demo/export-usage/commands/update/<C_IDLE>/result"}
```

等原 `expiresAt` 自然到达后再手动发送，当前 update 授权及 D 仍有效时，预期 200，`status="NOT_APPLIED_FINAL"`、原 commandId/verb 匹配、`mutation=null`。不改服务端时钟，不修改准备记录，不重新 prepare 同一命令续期。

```json
{"op":"call","actor":"tester","method":"GET","path":"/demo/export-usage/commands/update/<C_DONE>/result"}
```

按既定阶段撤除 T 的 update 来源、保留独立 read 后再次发送，预期 403；原命令仍是 APPLIED 历史事实，但当前主体无权取得结果。若页面中有对应 pending marker，应保留 marker/草稿，不自动 prepare、commit 或生成新 commandId。来源变更后的 Session 授权版本可能先要求正常授权上下文刷新；完成该现有只读刷新后手动检查结果，不能把刷新中间响应当最终对象 403。

若还需覆盖 create 分支，用原创建的 commandId 在撤下 create 来源之前手动 GET `/demo/export-usage/commands/create/<原创建commandId>/result`，应返回 APPLIED、`resultRevision="1"`、`affectedIds=[D]`。这只是现有创建的回执读取，不另建第二行，也不为查询恢复 create 来源。

`JdbcNativeDemoConfirmation.java:30` 的执行顺序保持当前来源围栏、prepared 当前锁、receipt 当前锁、当前对象锁与 PEP。NOT_APPLIED_FINAL 仅在 READY、无回执/已消费结果且不可变期限已过时成立。上述四次 HTTP 验收不能单独证明两个并发 MySQL 事务的互斥；实际锁竞争仍须独立证据。
