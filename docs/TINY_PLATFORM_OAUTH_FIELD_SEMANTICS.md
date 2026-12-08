# tiny-platform OAuth 与 OIDC 字段语义

授权流程与客户端凭据使用 [OAuth 2.0](https://www.rfc-editor.org/rfc/rfc6749)，授权码保护使用 [PKCE](https://www.rfc-editor.org/rfc/rfc7636)，资源认证使用 [Bearer Token](https://www.rfc-editor.org/rfc/rfc6750)，安全要求参照 [OAuth 安全最佳实践](https://www.rfc-editor.org/rfc/rfc9700)。身份认证和 UserInfo 采用 [OIDC Core 1.0 Errata 2](https://openid.net/specs/openid-connect-core-1_0.html)。资源受众设计参考 [JWT Access Token Profile](https://www.rfc-editor.org/rfc/rfc9068) 与 [Resource Indicators](https://www.rfc-editor.org/rfc/rfc8707)。

## 主应用 Web 登录

- `GET /login` 提供登录页。`POST /login` 接收表单字段 `username` 和 `password`，使用同源 Cookie 和 CSRF。租户登录显式提交 `tenantCode`，平台登录省略该字段。
- 登录响应通过 `302 Location` 导航。按需要完成 MFA 后，通过 `GET /sys/users/current` 核对当前账号和活动作用域。退出仍使用 `POST /auth/logout`。
- 原 `POST /auth/login` 已移除。独立 tiny-web 继续使用自己的 JSON 接口 `POST /authentication/login`。OAuth 与 OIDC 的授权、令牌和发现端点沿用原协议路径。

## 客户端与主体

- `RegisteredClient.getId()` 对应 `oauth2_registered_client.id`。Spring 用它关联授权记录及授权同意记录的 `registered_client_id`。
- `RegisteredClient.getClientId()` 对应协议字段 `client_id` 和数据库列 `oauth2_registered_client.client_id`。当前平台与租户 issuer 共用注册表。迁移 615 对全表保证唯一性并采用精确比较。已有客户端必须使用登记的原始值，包括大小写。迁移遇到历史排序规则下的歧义会中止，由部署方核对注册数据。
- `userId` 对应统一账号主键。OIDC 客户端通过完整 `iss` 和公开 `sub` 识别用户。公开主体绑定由 `oidc_subject_binding` 保存。
- `oauth2_authorization.principal_name` 保存 Spring 授权主体名。该列记录授权建立时的框架主体名。用户令牌续签从持久化的原始认证凭证取得账号主键，按主键重新读取当前用户名，并核对已签发的公开主体。正式全局身份管理命令修改用户名时会撤销该账号的既有令牌。旧刷新令牌的预期结果是 `invalid_grant`。账号重新登录并授权时，同一发行者下的公开 `sub` 由稳定账号主键绑定。
- Spring Security 7.2 仍以当前 `Authentication.getName()` 调用同意服务。平台适配器核对当前认证主体，并以完整 issuer、内部客户端主键、已验证的稳定账号 ID 读写 `oauth2_issuer_subject_consent`。同一账号改名并重新登录后，以新名称查找同一条同意绑定。是否需要再次展示同意页，还取决于客户请求的 scope 与已有同意。旧表缺少可证明的 issuer 和稳定账号主键，原记录留作历史证据，首次使用新契约时按客户端配置重新征求同意。同意绑定是否可复用与旧刷新令牌是否有效是两个独立判断。

## 令牌和权限

- ID Token 的 `aud` 面向 OIDC 客户端。RP 校验完整 `iss`、客户端受众、签名、有效期和适用的 `nonce`，并核对 UserInfo 的 `sub`。
- 主平台用户 JWT Access Token 签发 `typ=at+jwt`。平台和编号资源端同时要求 Access Token 类型与目标受众匹配，类型亦可表示为 `application/at+jwt`。OIDC ID Token 保持客户端受众和原有 JOSE 头。切换后，缺少 Access Token 类型的旧 JWT 须续签或重新授权。
- 主平台用户 JWT Access Token 带单一资源受众。授权码请求省略 `resource` 时使用 `urn:tiny-platform:resource:platform-api`。编号 HTTP/gRPC 客户端须在授权时提交 `resource=urn:tiny-platform:resource:numbering-api`。令牌交换及续签传入该参数时，值须与原授权一致。授权端点在写入授权记录或展示同意页之前拒绝未知、空值和重复的资源参数。令牌端点拒绝变更授权资源。两处均使用 `invalid_target`。Spring 的授权记录保留原请求的资源参数。JWT 的 `client_id` 继续标识发起授权的客户端。
- 更新资源端前须协调签发端与客户端部署。持有有效刷新令牌的客户端可以通过续签替换旧的客户端受众 JWT。旧授权没有资源参数时，续签签发平台受众。Spring 当前对使用认证方式 `none` 的公开客户端在授权码交换时不签发刷新令牌，即使注册记录列出了 `refresh_token`，此类客户端须重新授权。编号客户端须重新授权并明确请求编号资源。
- `oauth2_registered_client.scopes` 记录可申请范围，`oauth2_authorization.authorized_scopes` 记录本次授权批准的范围，`access_token_scopes` 记录对应访问令牌的范围。授权记录中的令牌元数据通过框架 Jackson 映射持久化，可以包含令牌声明。
- `roles`、`authorities`、`permissionsVersion` 来自当前平台授权上下文，分别描述角色、业务动作和授权快照版本。它们由项目代码加入用户 Access Token。

- 受保护资源发现文档按 RFC 9728 返回资源 URL 和 Bearer 传递方式。主平台把 `tls_client_certificate_bound_access_tokens` 发布为 `false`，业务访问使用 Bearer 请求头。主平台授权请求的 RFC 8707 `resource` 使用上面列出的资源 URN。

- 编号 gRPC 由服务专用拦截器核验编号受众、issuer、原始凭据和当前安全状态。Spring gRPC 的全局认证拦截器应用于其他 gRPC 服务，避免编号 RPC 被 HTTP 平台受众规则提前拒绝。
