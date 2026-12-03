# 标准 TraceId 与业务 CorrelationId

当前契约以 [Spring Boot 4.1 标准链路追踪](../../../../../../docs/TINY_PLATFORM_TRACING.md) 为准。

- 标准 `traceId/spanId` 由后端 Micrometer Tracing + OpenTelemetry 管理，跨服务只使用 W3C `traceparent/tracestate`。
- 前端 `src/utils/correlationId.ts` 生成会话业务 ID，存储为 `app_correlation_id`，请求发送 `X-Correlation-Id` 和独立 `X-Request-Id`。
- axios `request.ts` 与 auth/fetch 封装共用此工具；不得拼造 traceparent。
- 响应 `X-Trace-Id` 是实际请求 traceId，供日志定位与错误页展示；不能以会话 ID 兜底，也不写回会话。
- 浏览器路由未匹配时展示 correlationId；它不是后端 traceId。
- 不提供旧 traceId 工具别名，不迁移旧会话存储，不支持旧 X-Trace-Id/B3/query 作为追踪输入。

## 使用方式

```typescript
import { fetchWithCorrelationId } from '@/utils/correlationId'

const response = await fetchWithCorrelationId('/sys/users/current', {
  method: 'GET',
  credentials: 'include',
})
const traceId = response.headers.get('X-Trace-Id')
```

工具还提供 `generateCorrelationId`、`generateRequestId`、`getOrCreateCorrelationId`、
`createNewCorrelationId`、`clearCorrelationId`、`getCurrentCorrelationId`、
`addCorrelationIdToFetchOptions`。退出登录清理业务关联 ID。
会话、Cookie、CSRF、租户与权限语义不由 correlationId 决定。

## 回归

```sh
npm run test:unit -- src/utils/correlationId.test.ts src/utils/request.test.ts src/api/security.test.ts src/router/index.test.ts src/views/exception/404.test.ts
```
