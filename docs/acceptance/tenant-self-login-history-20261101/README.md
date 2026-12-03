# 租户本人登录历史真实页面验收（2026-11-01）

## 环境与主体

继续使用原IDEA dev DEBUG / Vite5173 / 实际tiny_web。未重启后端、未改变配置或授权。

独立浏览器tenant-login-history，以既有default/admin完成密码登录，进入原有登录TOTP页；本人在窗口完成MFA后，工具读取GET /sys/users/current确认200、稳定主体1、TENANT、activeTenantId1。未关闭/绕过登录MFA，未绑定/解绑或改动账号。

## 实际结果

1. 个人中心→登录历史正常加载真实数据行，截图history-loaded.png。
2. 实际点击第2页暴露旧缺陷：AntD每次翻页均传pageSize，旧代码无条件把页码重置为1。已在Profile.vue改为仅每页条数真正改变时重置首页；修复后页面第2页保持页码2，实际page1/size20返回200、20行，等待首行出现后截图history-page2.png。由第2页改为50条/页，page0/size50返回200、50行且页码为1，截图history-size50.png。
3. 独立只读GET按size100读取4页，状态均200；总数335，返回335个不重复记录ID，覆盖此次查询全部记录。摘要与ID集合保存read-results.json、returned-ids.txt，不保存完整登录审计内容或凭据。
4. 数据库按这335个ID逐一核对：全部user_id1、tenant_id1、event_type LOGIN，unexpected=0；同期数据库该主体该租户LOGIN总数335，与返回集合一致。
5. 隔离对照：当前租户有其他用户LOGIN记录58条；租户外LOGIN记录880条。返回集合未包含这些记录。主体1当前没有其他租户/平台的LOGIN样本，本轮不新造跨租户历史，未将这一维度写成有正对照样本的测试；现有样本逐条归属、参数拒绝及已有范围单测共同限定结论。
6. 在同一真实会话额外传userId1481返回400；传tenantId3返回400。其后当前主体/作用域仍是1/TENANT/1；不发送Cookie读取返回401。

## 角色到期独立性

历史本人角色4075的分配4197：主体1、租户1、status ACTIVE，但end_time仍2026-10-12 13:43:00，数据库expired=1。未续期或重授。

对当前有效角色及递归继承链只读查询，account:login-history:read有效绑定数0，见current-role-bindings.txt。旧来源到期、没有有效角色历史读取绑定时，实际接口和页面仍200，来源为486已登记的SELF_SERVICE/TENANT基线修订2。发布epoch仍17。证据见scope-and-expiry-check.txt。

## 未变更与清理

invariants-before.json和invariants-after.json全部12类摘要一致：账号、角色、分配、角色权限、授权来源及条件、操作与执行绑定、导航、账号基线规则及启用状态未改变。未新增测试账号/资源/授权或业务记录，没有需要清理的测试数据；正常登录和读取审计按设计保留。

真实页面翻页发现每次收到pageSize即重置首页的缺陷，已修正为仅在每页条数实际改变时重置，并补定向回归。Profile前端8项测试、实际vue-tsc应用类型检查及build-only通过；日志/tmp/tenant-history-ui-tests.log、/tmp/tenant-history-typecheck.log、/tmp/tenant-history-build.log。没有修改后端、迁移或安全配置。此前平台/租户基线定向测试及486真实SpringLiquibase证据仍见../self-login-history-baseline-20261101/README.md，本记录补齐其此前明确未完成的租户真实浏览器部分。
