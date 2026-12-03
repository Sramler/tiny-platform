# 角色授权并发读取核查

2026-11-04：确认授权弹窗的父组件 ResourceTransfer 挂载时读取角色 permissions，嵌套 NavigationGrantEditor 同时挂载也读取相同接口。因此一次打开产生两个并发 GET `/sys/roles/{id}/permissions`，不是业务需要两次授权。5秒来自 ui-infrastructure/utils/request.ts 的通用请求超时，不能据此认定服务端权限拒绝。

最小修复在 api/role.ts 合并相同角色、当前主体、作用域、租户及授权版本的在途读取。请求成功或失败即移除，不保留结果缓存。权限增删、条件授权及导航组合写入，在请求前和结束后都使在途键失效，写后读取不会复用写前或写入中的未决响应。既有组件仍分别执行迟到响应和草稿保护。

未增加通用超时，未重启后端，未操作账号或授权。先取得实际验收工作者确认无待保留草稿后才修改，避免HMR损失。

验证：role-permission-read.test.ts 4项覆盖合并/不缓存、主体作用域版本隔离、写入前后失效、失败不缓存；现有role-navigation及ResourceTransfer测试11项通过；全量type-check退出0。日志 `/private/tmp/role-permissions-coalesce-new.log`、`/private/tmp/role-permissions-coalesce.log`、`/private/tmp/role-permissions-type.log`。实际UI网络次数未重复采集，不把单测当真实网络截图。
