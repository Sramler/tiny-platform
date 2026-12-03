# 引用分类

- 资源标识迁移：菜单21、按钮15、API141条，明确ID/归属/路径/方法；冲突0。
- 同步当前消费者：PlatformControlPlaneCarrierPolicy、PlatformControlPlaneResourcePolicy、idempotent-ops E2E菜单fixture、调度迁移检查。
- 平台控制面仍识别旧idempotentOps，只用于阻止不可变历史模板被复制到普通租户，不授予权限；当前资源使用idempotent-ops。
- identity.*业务执行检查点（NativeIdentityMetadata/NativeTotpMetadata/HTTP绑定）、权限码、路由/组件标识不属于carrier.name，不改写。
- platformUsers/tenantStewardship为前端内部页签值和路径构造协议，非资源管理action_key，保持原值。
- 已执行迁移、归档回执、历史data.sql参考seed及历史转换测试原文保留。
- 当前关联清单按路径、方法、当前action_key匹配，资源name变化不改变关系。
