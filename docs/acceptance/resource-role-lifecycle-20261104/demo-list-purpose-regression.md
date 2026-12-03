# 编辑功能列表用途回归

2026-11-04，核对 purpose=edit 前后端回归。后端未再次改动；上一轮 `/private/tmp/demo-list-purpose-tests.log` 显示 BUILD SUCCESS：NativeDemoUsageHttpAuthorizationTest 8项，export-spring五类9项，export-web两类8项，合计25项，失败/错误/跳过均0。

前端发现并修复唯一类型错误：列表用途 computed 推断为普通string，与接口仅接收view/edit不一致。改为显式 `computed<'view' | 'edit'>`，没有改授权判断或请求用途选择。

修复后两项定向文件（testData.test.ts、demoExportUsage.test.ts）16项通过；全量 `npm run type-check` 退出0。证据 `/private/tmp/demo-list-purpose-ui-final.log`、`/private/tmp/demo-list-purpose-type-final.log`。不启动替代服务，不增加授权，不修改账号。
