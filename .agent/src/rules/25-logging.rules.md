# 25 日志规范

## 适用范围

- 适用于：`**/*.java`、`**/*.ts`、`**/*.vue`、日志相关代码
- 不适用于：第三方库日志（但使用时应遵循日志级别配置）

## 总体策略

1. **分离标识语义**：标准 `traceId/spanId` 由 Micrometer Tracing 管理；`correlationId` 是独立的会话/业务关联 ID，`requestId` 标识服务端单次请求。
2. **可追溯可定位**：关键链路日志可快速按用户或请求定位。

---

## 禁止（Must Not）

### 1) 内容与隐私

- ❌ 日志中输出敏感信息：密码、密钥、Token、Cookie、私钥、完整证件号/银行卡号等。
- ❌ 使用 `printStackTrace()`、`System.out/err`。

### 2) 级别与堆栈

- ❌ 生产环境输出 DEBUG 日志。
- ❌ ERROR 日志不包含异常对象（必须携带 throwable）。

---

## 必须（Must）

### 1) 追踪与上下文

- ✅ 所有 HTTP 请求必须包含 `traceId` 与 `requestId`。
- ✅ 前端统一注入 `X-Correlation-Id` / `X-Request-Id`；不得发送会话级 `X-Trace-Id` 或用随机会话 ID 拼造 `traceparent`。
- ✅ 跨服务追踪只使用官方 W3C `traceparent/tracestate` 传播；不兼容旧 `X-Trace-Id` / B3 / `trace_id` query 输入。
- ✅ `traceId/spanId` 的生成、解析、MDC 生命周期交给官方 Tracer；业务代码只读当前 Span，响应 `X-Trace-Id` 与审计、异常中的实际 traceId 一致。
- ✅ 后端维护业务 MDC：`requestId`、`correlationId`、`userId`、`activeTenantId`、`clientIp`；这些日志字段不得成为认证或租户授权依据。
- ✅ 会话 correlationId 不得用作请求失败时 traceId 的兜底；前端只显示服务端返回的实际 traceId。
- ✅ 迁移说明、导出开关与验证入口见 `docs/TINY_PLATFORM_TRACING.md`；未经配置不得默认向外部 Collector 导出。

### 2) 统一日志体系

- ✅ 统一使用 SLF4J 门面，后端用 Logback 或 Log4j2，前端用统一 logger 工具。
- ✅ 日志脱敏：密码、密钥、Token、完整证件号必须脱敏或省略。

---

## 应该（Should）

### 1) 级别与输出

- ⚠️ DEBUG 仅限开发环境，生产环境默认 INFO/WARN/ERROR。
- ⚠️ 关键链路记录用户与请求上下文（不含敏感信息）。

### 2) 聚合与结构化

- ⚠️ 日志建议结构化（JSON）并支持集中收集。

---

## 可以（May）

- 💡 使用日志采样：高频日志可采样记录，避免日志量过大。
- 💡 使用异步日志：高性能场景可使用异步日志，提升性能。

---

## 例外与裁决

### 第三方库日志

- 第三方库日志：可通过日志级别配置控制，不强制修改第三方库日志。

### 调试日志

- 开发环境：开发环境可输出 DEBUG 日志，但必须通过配置控制。
- 生产环境：生产环境必须关闭 DEBUG 日志。

### 冲突裁决

- 安全规范（40-security）优先于本规范（日志脱敏）。
- 平台特定规则（90+）优先于本规范。

---

## 示例

长示例与模板已迁移至 Skill：`logging-performance`。
