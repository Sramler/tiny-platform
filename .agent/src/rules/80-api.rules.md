# 80 REST API 设计规范

## 适用范围

- 适用于：`**/controller/**`、`**/*Controller.java`、Controller 相关代码
- 不适用于：OAuth2 标准端点（由框架自动处理）
- 下文 Postman 同步要求覆盖项目登记的 HTTP 与 gRPC 接口，包括框架端点的项目配置变更。

## 总体策略

1. **RESTful 设计**：遵循 REST 原则，使用资源名词和 HTTP 方法表示操作。
2. **响应契约**：业务接口按 HTTP 状态与各端点定义返回 DTO、分页结构或空响应。公共 MVC 错误映射复用项目异常处理器。
3. **版本管理**：API 版本通过路径（如 `/v1/users`）或 Header（如 `Accept: application/vnd.api+json;version=1`）管理。

---

## 禁止（Must Not）

### 1) 路径设计

- ❌ 路径使用动词（应使用资源名词：`/scheduling/task-type` 而非 `/scheduling/getTaskType`）。
- ❌ 路径使用 `/api/` 前缀（项目不使用此前缀）。
- ❌ 路径使用驼峰命名（应使用 kebab-case：`/task-type` 而非 `/taskType`）。

### 2) 响应格式

- ❌ Controller 中手动返回错误格式（业务异常由对应的项目异常处理器映射）。
- ❌ 使用 `Map.of("success", false, "error", "...")` 等临时格式。
- ❌ 在没有更新接口契约及调用方的情况下改变现有响应结构；避免为新端点引入额外公共包装。
- ❌ 返回纯文本错误信息（应返回结构化错误响应）。

### 3) HTTP 方法

- ❌ 使用 GET 请求修改数据（应使用 POST/PUT/DELETE）。
- ❌ 使用 POST 请求查询数据（应使用 GET，复杂查询可使用 POST `/resource/query`）。

---

## 必须（Must）

### 1) RESTful 设计

- ✅ RESTful 路径：资源名词（`/scheduling`、`/process`、`/user`），HTTP 方法表示操作（GET/POST/PUT/DELETE）。
- ✅ HTTP 方法语义：
  - `GET`：查询资源（幂等、安全）
  - `POST`：创建资源（非幂等）
  - `PUT`：更新资源（幂等，全量更新）
  - `PATCH`：部分更新资源（非幂等）
  - `DELETE`：删除资源（幂等）

### 2) 响应格式

- ✅ 成功按端点契约返回 DTO、分页结构或空响应。保留兼容接口已有的 `GlobalResponse<T>` 等包装。
- ✅ 公共 MVC 错误复用现有 `ProblemDetail` 响应；保留已有特殊错误契约。与调用方对齐 HTTP 状态、响应媒体类型及错误扩展字段。
- ✅ HTTP 状态码：按语义使用 200（成功）、201（已创建）、202（已接受）、204（无内容）、400（参数错误）、401（未通过认证）、403（无权限）、404（不存在）和 500（服务器错误）。

### 3) 参数规范

- ✅ 参数命名：请求/响应参数使用 camelCase（Java 标准）。
- ✅ 路径参数：使用 `@PathVariable`，命名与路径一致。
- ✅ 查询参数：使用 `@RequestParam`，提供默认值和校验。

### 4) 异常处理

- ✅ 异常处理：Service 层抛出异常，由对应的现有 MVC 异常处理器映射为 HTTP 响应。
- ✅ 错误码：复用对应模块的现有语义错误码，例如公共处理器使用的 `ErrorCode`。

### 5) 请求验证

- ✅ 请求验证：使用 `@Valid` 和 Bean Validation 验证请求参数。
- ✅ 参数校验：所有外部输入必须验证，防止注入攻击。

---

## 应该（Should）

### 1) 分页与排序

- ⚠️ 分页参数：统一使用 `page`（页码，从 1 开始）和 `size`（每页数量），返回 `Page<T>` 或 `PageResponse<T>`。
- ⚠️ 查询参数：列表查询支持 `sort`（排序字段）、`order`（asc/desc）、`keyword`（关键词搜索）。
- ⚠️ 分页默认值：`page=1`，`size=20`，最大 `size=100`。

### 2) 响应头

- ⚠️ 响应头：跨域、缓存控制等通过 `ResponseEntity` 的 `HttpHeaders` 设置。
- ⚠️ 内容类型：按响应契约设置，例如业务 JSON 使用 `application/json`、问题详情使用 `application/problem+json`。

### 3) API 文档

- ⚠️ 文档：使用 Swagger/OpenAPI 注解（`@ApiOperation`、`@ApiParam`）标注接口。
- ⚠️ 接口说明：每个接口必须有清晰的说明、参数说明、返回值说明。

### 4) 版本管理

- ⚠️ API 版本：通过路径（`/v1/users`）或 Header（`Accept`）管理版本。
- ⚠️ 向后兼容：新版本应保持向后兼容，破坏性变更使用新版本号。

---

## 可以（May）

- 💡 批量操作：支持批量创建/更新/删除，路径 `/scheduling/task/batch`，请求体为数组。
- 💡 条件查询：复杂查询使用 POST `/scheduling/task/query`，请求体包含查询条件。
- 💡 导出功能：导出接口使用 GET `/export/task`，返回文件流。
- 💡 字段过滤：使用 `fields` 参数控制返回字段（如 `?fields=id,name,email`）。

---

## Postman 同步（必须）

- 接口新增、删除、废弃，或路径、方法、请求参数、DTO、响应契约、认证方式、启用条件、gRPC 定义有变化时，执行开发任务的 AI 必须主动识别影响，并在同一变更中同步受影响的 Postman 请求、说明和样例。仅影响内部实现的重构无需同步。
- 接口源码、配置和 protobuf 定义是生成依据。运行 `scripts/postman/sync.sh preview`，检查覆盖、结构和差异，并将受影响的生成资产纳入同一交付。生成器未覆盖的契约信息应补在生成依据或生成逻辑中。路由注册变化时，按实际环境核对并更新运行态快照。
- AI 在交付前自行执行生成和校验。已获授权的云端同步由 AI 运行 `scripts/postman/sync.sh apply` 完成，更新已绑定的集合并读回核验。保持现有集合 ID，避免重复创建。已有授权无需重复确认。遇到权限、环境或登录阻塞时，先完成本地同步，报告具体阻塞及云端状态。
- 新增 Postman 变量引用时，同次交付运行同步脚本。生成阶段补齐开发环境定义，`preview` 显示云端缺项，`apply` 向已绑定的 `tiny-platform dev` 追加空值并读回核验。保留原变量与值。密码、令牌等凭据只填本地私有值。
- 维护命令和验证说明见 [Postman 接口资产](../../../postman/README.md)。

## 例外与裁决

### OAuth2 端点

- OAuth2 标准端点（`/oauth2/authorize`、`/oauth2/token`）遵循 OAuth2 规范，不受本规范约束。

### 文件操作

- 文件上传/下载：可使用 `MultipartFile` 和 `ResponseEntity<Resource>`。
- 文件上传路径：使用 POST `/upload` 或 POST `/resource/{id}/upload`。

### 冲突裁决

- 平台特定规则（90+）优先于本规范。
- API 规范与业务规范冲突时，优先保证 API 一致性和可维护性。

---

## 已有实现

- `TenantController` 展示 DTO、分页结构和 `202 Accepted`。
- `TenantLifecycleController` 展示 `204 No Content`。
- `BaseExceptionHandler` 与 `PbacAuthorizationExceptionHandler` 分别展示通用问题详情及授权拒绝。
