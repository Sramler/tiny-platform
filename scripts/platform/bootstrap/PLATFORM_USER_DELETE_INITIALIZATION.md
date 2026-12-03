# 单次平台用户删除来源与导航安装

本离线安装入口只用于已批准的 `ROLE_SUPER_ADMIN` (1040) 首份 `platform:user:delete` 来源及按钮5804。策略必须已经通过正常双方独立审批发布为 epoch10；工具不写策略、不签发认证、不把1040变成受管治理角色，也不修改旧426/428/455回执。

## 精确边界

- 明确安装主体1481、角色1040、权限21913、按钮5804；不按用户名推导。
- 来源为角色原生 `Constant(true)`，没有 SUBJECT 用户白名单。1040的所有合法当前/未来持有人遵循同一角色授权语义；Plan完整摘要当前及未来生效的ACTIVE分配与账号/平台状态，提交前漂移即拒绝。
- 最终已发布业务策略仍要求 RECENT，后端仍执行原始凭据、真实TOTP、本人/内置用户保护、逐对象PBAC、版本、角色及待批申请边界。
- UI5804必须是现存启用的 `/platform/users` batch-delete按钮，只依赖既有POST `/platform/users/batch-delete` 和permission21913。它的每级父UI、页面和目录必须已经显式授予1040；缺失则拒绝，不自动补父。
- 新关系、显式条件、导航5804、角色导航revision、PLATFORM MENU_CONFIG、审计及唯一456回执原子写入。后续撤权保留永久回执，入口永不重新开放；不使用426治理回执保护整个1040角色。

## 前置与操作

456须由真实SpringLiquibase加载。停止所有应用写入方并排空 tiny_web 连接；工具检查本机固定数据库/服务器UUID及提交前PROCESSLIST。密码只从DB_PASSWORD环境读取，DB_USER可显式指定。

```text
PlatformUserDeleteInitialization prepare PLAN 1481 1040 21913 5804 OPERATOR TICKET
PlatformUserDeleteInitialization verify-rollback PLAN
PlatformUserDeleteInitialization apply PLAN
```

Plan创建为新普通0600文件，绑定操作人/票据、服务器UUID、epoch10和摘要、统一GLOBAL身份与真实1040分配及来源世代、完整角色持有人快照、按钮/API/父链映射、显式导航与版本、实际Java可执行文件/全classpath/工具源码/456及master源码摘要。Plan操作期限30分钟只用于本次审核文件有效性，不是业务角色分配期限。

verify-rollback执行全部命令后回滚，核对关系/条件/导航/导航revision/MENU_CONFIG/审计/回执和策略head恢复原基线。apply写后回验关系、条件、来源世代与导航版本；策略head始终10。正式结构迁移、审计及永久回执保留。

编译单独工具目录：PlatformUserCreateInitialization.java、冻结的PolicyGovernanceRecovery.java、PlatformUserDeleteInitialization.java及PlatformUserDeleteInitializationTest.java；使用已核验的完整runtime classpath，不需要Maven install。纯测试验证精确目标、角色Constant(true)、无SUBJECT白名单、通用RECENT策略及审核文件期限；不连接数据库。真实库verify-rollback/apply与后续浏览器闭环由主流程单独执行。
