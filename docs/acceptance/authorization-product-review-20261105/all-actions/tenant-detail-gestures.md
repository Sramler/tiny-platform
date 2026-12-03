# 租户详情可选功能入口收敛

2026-11-05。实际库 17:23:22 快照显示 PLATFORM 页面 646 下无“权限摘要”“模板差异”展示资源。原页面仅检查业务权限且自动读取两个独立能力，不能把它们伪装为菜单 OPTIONAL_GESTURE（菜单依赖始终为 REQUIRED）。

503 新增两个真实 UI_ACTION：tenant-permission-summary、tenant-template-diff，归属 646；分别使用已有权限 20820、21441 和已有 API 20、24。两功能内部依赖为 REQUIRED，页面基本详情不依赖它们。迁移只登记资源/访问要求/接口关联并推进 MENU_CONFIG，不修改角色、业务授权、来源、账号或菜单父链。

TenantDetail 同时要求展示投影和既有业务权限，首次进入基本详情不请求可选接口；点击或合法 section 参数才加载。缺展示授权时隐藏入口，section 参数不能绕过。投影撤销、身份/目标租户变化及刷新立即清空结果、使迟到响应失效；后端对象鉴权不变。

验证：TenantDetail.test.ts 11/11 通过（/private/tmp/tenant-detail-503-tests.log），npx vue-tsc --noEmit 通过（/private/tmp/tenant-detail-503-typecheck.log）。旧测试 principal 使用 authorities，已改为运行态实际 permissions，未删既有断言。新增 TenantDetailGestureMigrationTest 守卫无授权写入、父链/执行绑定及独立 API 依赖，等待主线程统一运行。

实际 SpringLiquibase 执行及重启后页面验收仍由主线程进行，本记录不声称已完成。既有角色不会自动取得新展示入口；如有业务权但无展示权，明确记录为展示授权尚未配置，不能以迁移默认选中补齐。
