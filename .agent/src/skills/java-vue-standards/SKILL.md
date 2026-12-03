# Java & Vue 3 编码规范（Skill）

> 放长示例、模板、代码片段、常见坑；Rules 只保留红线与裁决。

## Java 模板

### DTO / VO 约定

```java
public class UserDTO {
    private Long id;
    private String username;
    private String email;
}

public class UserVO {
    private Long id;
    private String username;
}
```

### 接口响应与异常

- 业务成功响应沿用该接口的 DTO、分页结构或空响应。示例是租户详情的 `ResponseEntity<TenantResponseDto>`，以及生命周期命令的 `204 No Content`。[租户接口](../../../../tiny-tenant-management-web/src/main/java/com/tiny/platform/tenantmanagement/adapter/web/TenantController.java) · [生命周期命令](../../../../tiny-tenant-management-web/src/main/java/com/tiny/platform/tenantmanagement/adapter/web/TenantLifecycleController.java)
- 通用 MVC 异常复用项目的 `ProblemDetail` 处理。PBAC 拒绝由专用处理器提供 HTTP 403 和稳定的 `reason`。[公共异常处理器](../../../../tiny-web-spring-boot-starter/src/main/java/com/tiny/platform/infrastructure/core/exception/base/BaseExceptionHandler.java) · [PBAC 异常处理器](../../../../tiny-access-control-web/src/main/java/com/tiny/platform/accesscontrol/adapter/web/pbac/PbacAuthorizationExceptionHandler.java)
- 兼容接口保留已有响应包装及字段。OAuth2 标准端点继续使用协议响应。修改现有接口时，同步检查调用方与契约测试。[HTTP 接口规则](../../rules/80-api.rules.md)

### 单测模板

```java
@ExtendWith(MockitoExtension.class)
class UserServiceTest {
    @Mock private UserRepository userRepository;
    @InjectMocks private UserService userService;

    @Test
    void shouldFindUser() {
        when(userRepository.findById(1L)).thenReturn(Optional.of(new User()));
        assertNotNull(userService.getUserById(1L));
    }
}
```

## Vue 3 模板

### Web 会话与按钮展示

1. 复用现有 Web 请求客户端。浏览器通过同源 HttpOnly Session Cookie 建立身份，业务写请求由共享客户端附带当前会话的 CSRF 请求头。无需新建客户端或使用浏览器可读的访问令牌。[请求客户端](../../../../tiny-platform-ui/packages/ui-infrastructure/src/utils/request.ts)
2. 登录和刷新后的会话恢复沿用 `/sys/users/current` 及现有启动编排。路由展示由当前会话和导航状态驱动。[启动编排](../../../../tiny-platform-ui/docs/features/STARTUP_AUTH_BOOTSTRAP.md)
3. 按钮可见性复用 `useUiActionProjection` 对 `/sys/navigation/ui-actions` 的页面投影。后端仍按当前主体、作用域、动作及对象事实判定请求。[按钮投影](../../../../tiny-platform-ui/packages/access-control-ui/src/composables/useUiActionProjection.ts) · [授权规则](../../rules/93-tiny-platform-authorization-model.rules.md)

## Ant Design Vue 模板

### 表格

```vue
<a-table :columns="columns" :data-source="data" row-key="id" />
```

### 表单

```vue
<a-form :model="form" @finish="onSubmit">
  <a-form-item name="name" label="Name">
    <a-input v-model:value="form.name" />
  </a-form-item>
</a-form>
```

### 弹窗

```vue
<a-modal v-model:open="open" title="Edit" @ok="onOk">
  <EditForm />
</a-modal>
```
