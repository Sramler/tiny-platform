# 日志与性能实践（Skill）

> 放长示例与实践模板；Rules 只保留红线与裁决。

## 日志实践模板

### 统一日志字段建议

- `traceId` / `spanId` / `correlationId` / `requestId` / `activeTenantId` / `userId` / `clientIp` 为默认字段
- trace/span 由官方 Micrometer Tracing 管理；业务 MDC 与追踪上下文分开维护，详见 `docs/TINY_PLATFORM_TRACING.md`。

### 后端：结构化日志与上下文

```java
log.info("User login", kv("userId", userId), kv("traceId", traceId));
```

### 前端：统一 logger

```typescript
import logger from '@/utils/logger'

logger.log('User logged in', { userId: user.id })
logger.warn('API request failed', { url, status })
logger.error('Failed to load data', error)
```

### 请求关联与链路追踪

复用 [Web 请求客户端](../../../../tiny-platform-ui/packages/ui-infrastructure/src/utils/request.ts)。`X-Correlation-Id` 用于业务关联，客户端 `X-Request-Id` 与后端每请求生成的 ID 分开记录。有效 W3C `traceparent` 由可信链路及追踪组件处理。在 HTTP observation 内从 Micrometer Span 读取 trace/span，响应的 `X-Trace-Id` 由服务端生成。字段生命周期及边界见[链路追踪规范](../../../../docs/TINY_PLATFORM_TRACING.md)。

### 日志脱敏示例

```java
public class LogMaskUtils {
    public static String maskUsername(String username) {
        if (username == null || username.length() <= 2) {
            return "***";
        }
        return username.substring(0, 1) + "***" + username.substring(username.length() - 1);
    }
}
```

## 性能实践模板

### 性能监控指标建议

- 接口耗时 P95 / P99
- 错误率与超时率
- 慢 SQL 统计
- 缓存命中率

### 日志采样建议

- 高频接口建议采样记录 INFO 日志
- ERROR 日志不采样

### 避免 N+1

```java
// ✅ 批量查询
userRepository.findAllById(ids);

// ❌ 循环中查询
ids.forEach(id -> userRepository.findById(id));
```

### 分页查询

```java
Page<User> users = userRepository.findAll(pageable);
```

### 批量写入

```java
userRepository.saveAll(users);
```

### 前端懒加载

```typescript
const routes = [
  { path: '/user', component: () => import('@/views/UserView.vue') }
]
```

### 大列表虚拟滚动

```vue
<a-table :data-source="largeDataSet" :scroll="{ y: 400 }" :virtual="true" />
```
