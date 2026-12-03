# 新增功能授权链核查

2026-11-05。本轮仅检查代码、实际 tiny_web 关联数据及定向自动化测试；未新增授权、修改账号或写入业务数据。

## 已确认

- 平台作用域、启用且标题含“新增”的13个按钮共30条API关联，均解析到业务动作及执行点。范围是上述筛选集合，不代表所有动作或租户资源全量验收。原始证据：`delivery-after/create-link-audit.json`。
- 示例新增按钮9572关联列表20055、预检新增22161、提交新增22163。后两者均映射 `platform:demo:usage:create`，列表为独立 `platform:demo:usage:list`。
- `JdbcNavigationBusinessRequirements` 将已关联的必需API动作及API访问要求与入口要求合并；无效映射生成问题，关联变化进入摘要。可选手势校验引用但不隐式授予。
- `RoleNavigationGrants` 在同一事务内写入业务条件与展示选择，复核来源修订、授予权、完整父链及完整要求分支。关联本身不授予业务权限。
- `TinyAuthorizationManager.validate(routes, operations)` 校验适用作用域的执行点存在。HTTP准入不是最终对象许可。
- `JdbcNativeDemoConfirmation` 新增预检调用create决策；`JdbcNativeDemoUsageRows.createPreparedHeld` 在插入前和实际记录回读后再次决策。提交校验原主体、作用域、来源摘要、策略版本和有效期，不能只凭按钮可见提交。

## 确认缺口与限制

1. **新增字段授权尚未接入。** 495仅覆盖示例read/update；实际新增动作的fieldCapabilities为空。create路径执行记录条件与业务字段格式校验，没有update路径的FieldAccess写字段集合检查。不能宣称“禁止写入字段”的新增验收已完成，也不据此认定现有对象授权被绕过。
2. **关联检查覆盖已登记关系，不能证明未登记调用不存在。** 当前闭包读取依赖关系表，不是前端真实网络调用清单。合法但业务用途错误的API关联、遗漏的辅助接口，不能仅凭执行点存在排除。需逐功能真实请求与声明对账，不能以30条映射非空认定完整。
3. **一次范围配置有明确边界。** SharedScope仅允许同对象、同属性结构的正向分支；不同对象辅助读取不能复制同一条件。示例列表dataset与新增row需要各自适用范围/固定前置定义，尚不能将所有新增功能宣称为客户只配置一次范围。
4. **真实负向闭环未完成。** 本轮测试未创建受限用户，未实测新增范围内成功、越界/禁止字段拒绝、拒绝后零写入及撤权后旧会话拒绝并保留独立查看。此前管理员只读接口200不构成这些证明。

## 自动化复核

定向Maven35项通过：NavigationBusinessRequirements4、SharedFunctionScope5、ApiDependencies5、ApiDependencyReference2、NativeDemoUsageHttpAuthorization8、NativeDemoSourceRejection2、FieldAccess9。零失败、零跳过，构建成功。

这些是单元/组件级证据；HTTP绑定测试验证路由及原始身份边界，不等于真实SecurityFilterChain与数据库提交闭环。

## 交付门槛

为新增动作显式定义字段能力与同源写字段约束；为辅助读取定义适用范围，未知映射保持拒绝而非ALL；逐功能比较页面实际请求和API声明；使用专用受限主体完成正向保存回读、越界/字段拒绝零副作用、撤权旧会话拒绝及独立查看保留，清理后核对残留。未完成这些前，不将业务授权和数据授权整体标为交付完成。
