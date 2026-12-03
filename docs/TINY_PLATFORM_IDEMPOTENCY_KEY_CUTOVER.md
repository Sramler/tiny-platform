# HTTP 账号幂等键升级

平台账号的新请求按活动租户或平台、稳定账号 ID、操作和请求键去重。同一账号通过 Session 或 Bearer 重试时会占用同一条 `http-account` 记录。旧 `http` 条目保留原有效期。历史拼写只用于判断是否已有请求占用，新处理不会采纳其状态或回放其内容。普通 SDK、自定义解析器以及 MQ、Job 继续使用自己的键。

## 发布顺序

1. 先停止所有旧实例接收受保护的写请求，等在途请求执行完毕。核对同一存储上的其他写者，包括运营工具和允许自定义键或延长 TTL 的应用。整个放行检查期间保持旧写者停止。新旧写者并行时，旧程序无法看见新命名空间。
2. 运行与部署目标对应的只读检查。命令成功且摘要中 `ready=true` 方可放行。退出码 2 表示仍有未覆盖记录，1 表示没有取到可靠结果。检查不会删除旧记录。
3. 使用同一份审核配置启动新版本，再恢复流量。当审核配置中尚有未到期旧键对应的别名时，保留这些别名，并将后续改名纳入相同检查。
4. 回退到旧程序前同样停止新写入并等待所有有效的 `http-account:` 记录过期。旧程序无法识别这些记录。对 JDBC 查询该前缀的最大实际 `expire_time`，对 Redis 核对该前缀主键及状态键的实际 PTTL。

## 三种存储

| 存储 | 如何核对 |
| --- | --- |
| 本机默认 MySQL | 运行 `node scripts/platform/check-idempotent-account-cutover.mjs mysql --database tiny_web`。如使用已配置的只读 MySQL login path，追加 `--login-path 名称`。客户端会话时区必须与写入 `expire_time` 的应用时区一致。查询只读 `sys_idempotent_token`，用真实过期时间比较，输出计数和最长剩余毫秒数。 |
| Redis | 运行 `node scripts/platform/check-idempotent-account-cutover.mjs redis --host HOST --port PORT --db N`，TLS 环境追加 `--tls`。使用既有受控连接凭据。每个目标逻辑库、每个主分片分别运行，迁槽期间不作放行结论。`SCAN` 配合 `PTTL` 同时核对主键和状态键。任何无过期时间的旧键都需要单独处理。 |
| 内存 | 每个旧 JVM 单独保存占用记录。停收写请求并排空后保留原进程，等待部署中所有生产者可设置的最长实际 TTL（包括延长和可选 SDK 接口）；将最后写入时间、TTL 上界和放行时刻记入发布记录。无法证明上界时，从原 JVM 的受控运维快照核实有效期。仅重启进程不能证明旧请求已经到期。 |

## 提前放行已核实的旧键

管理员可使用 SHA-256 摘要、原作用域、账号 ID 和原拼写逐笔记录已核实归属的旧键。摘要针对 UTF-8 编码的完整旧键，例如 `http:7|before-rename|POST /orders:client-key`；Redis 摘要排除存储前缀 `idempotent:`。Redis 的 `:state` 键如需提前放行，独立记录其完整摘要。保留原审核依据，数字拼写也需要确认实际归属。

以下结构使用示例值。将专用 JSON 文件同时用于检查命令的 `--review FILE` 和 Spring Boot 标准的 `SPRING_APPLICATION_JSON` 配置，确保部署没有更高优先级设置覆盖 `tiny.idempotent.legacy-actor-aliases`。

```json
{
  "tiny": {"idempotent": {"legacy-actor-aliases": {"42": ["before-rename"]}}},
  "idempotentCutover": {
    "reviewedKeys": [{
      "sha256": "<以实际旧键的 64 位十六进制 SHA-256 替换>",
      "accountId": "42", "alias": "before-rename", "tenantId": "7"
    }]
  }
}
```

平台使用 `tenantId: null`。门禁同时核对完整摘要、作用域、账号拼写和当次部署可用的别名。未提交审核清单时，门禁等待全部现存的旧 HTTP 键按原期限自然到期。`ready=true` 的结论只针对检查时的存储实例和逻辑库。
