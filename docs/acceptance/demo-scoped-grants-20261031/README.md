# 管理员专用演示数据正式授权与CRUD验收

2026-10-31，sb4工作区。用户明确授权为platform_admin补齐仅限专用测试数据的演示CRUD、读取及展示，禁止激活旧来源、修改账号或扩大其他权限。

## 正式授权范围

通过现有原子命令 PUT `/sys/roles/1040/navigation-grants` 保存业务条件与导航选择。命令与完整回执为 `grant-command.json`、`grant-response.txt`，traceId `c6e3f5f6c199e84f0ae7b011d137668d`。保存200，导航revision24→25；目录MENU322原已选中，仅新增MENU306及UI_ACTION9572/9573/9574/9577。

五项业务动作均限SUBJECT.id=1481、PLATFORM作用域。read/create/update/delete额外要求RESOURCE.tenantId=PLATFORM及productCode精确等于`RV20261031DEMOAUTH`；list仅允许该作用域dataset对象，实际返回行及计数仍由独立read来源过滤。不允许生成、批量clear、同步或异步导出。不因角色1040与平台3287、租户1/1299共享而授予它们业务能力：当前来源scope为PLATFORM且主体固定1481。

权限定义及新绑定：list21721→52157，read21722→52158，create22025→52159，update22027→52160，delete22029→52161。五份证明均为GRANT_COMMAND，来源条件revision0；完整不可变receipt ID及条件见`grants-readback.tsv`。未重复追加正向允许策略，发布版本保持15。原未激活65条不变，不恢复任何旧角色/来源。

原数据0，绑定935、正式来源870、未激活65，见`baseline.tsv`。本次新增正式测试范围授权按用户要求保留，测试业务数据完成后删除，必要回执和审计留存。

## 验收中确认并修复的执行问题

1. 演示页面原无条件显示生成、批量删除和导出按钮。复用现有useUiActionProjection展示投影，只有明确展示选择才渲染对应按钮；不以权限字符串回退，不改变后端授权。
2. 页面监听每次principal刷新都创建新数组，即使身份、作用域和permissionsVersion相同也会清空草稿。改为比较序列化后的稳定字段值；相同快照刷新保留草稿，真实身份/授权版本变化仍关闭旧草稿。
3. 全局Web Jackson NON_NULL内容策略导致持久化准备单的完整定义丢失null字段，提交时完整字段校验拒绝。只对准备单和业务命令回执采用保留null字段的派生mapper；HTTP展示规则、旧业务摘要算法、完整字段校验和最终PEP不变。首次提交失败且没有插入数据，见`create-readback.txt`；该失败准备单保留作技术证据，过期后不可提交。
4. 专用条件暴露平台tenantId对象事实为PLATFORM、SQL物理存储为NULL的不一致：创建和独立详情已成功，但列表SQL将NULL与PLATFORM比较，过滤掉了合法记录。为列表增加按同一行ID关联的scope投影，保留d基表共享锁、物理作用域隔离、完整SQL过滤与最终逐对象PEP，不删授权条件。真实MySQL只读投影结果见`scope-projection-mysql.tsv`。

## 自动化与环境

Java21：`mvn -pl tiny-platform-boot -am -Dtest=NativeDemoMissingRowTest,NativeDemoCommandJsonTest,NativeDemoSourceRejectionTest,NativeDemoUsageAuthorityVerificationTest,NativeDemoPreparedExpiryTest,NativeDemoSourceControllerContractTest -Dsurefire.failIfNoSpecifiedTests=false test`，6类9项通过，见`backend-tests.log`。覆盖持久化null定义及回执往返、类型化来源拒绝、最终Gate及期限回归。

前端三个文件22项通过：testData.test.ts、demoExportUsage.test.ts、useUiActionProjection.test.ts，见`ui-tests.log`。覆盖不展示未授权按钮、同身份刷新保留草稿、授权版本变化关闭旧草稿、命令预览及跨作用域拒绝等。

使用原IDEA dev DEBUG、正常npm run dev 5173及tiny_web；服务器UUID dc67ad14-9914-11f0-8286-9863279b9310。真实SQL投影及实际HTTP/UI分别记账，不以Mock替代正式授权生效或页面验收。

## 实际验收进展

限定授权后页面列表200，只有新建及按行查看/编辑/删除入口，未显示生成、批量clear和导出。真实新建输入精确测试编码，prepare和commit均200，生成对象2、revision1。独立GET `/demo/export-usage/2`返回200，产品编码与保存字段相符，见`create-success.txt`和`create-detail-readback.txt`。当时列表过滤不一致已明确记录并修复，后续回读及清理结果续记。

## 正向闭环及范围拒绝结果

- 对象2通过真实新增表单保存，prepare/commit均200，revision1；独立详情200。
- 修正SQL范围映射后列表200/total1。通过真实行编辑修改产品名称为“RV 专用授权验收 已修改”、数量2、金额2，prepare/commit均200，revision2；独立列表与详情回读一致，见`update-and-list-readback.txt`。
- 对产品编码RV20261031OUTSIDE的新增及修改准备请求均403，未获得生成和clear的准备请求均403。同一修改commit回执重放200，修订仍2，见`range-denials-and-replay.txt`。
- 通过行删除与确认弹窗完成prepare/commit200，删除结果revision3。独立列表200/total0，真实业务表0行，专用编码0行，见`delete-and-final-readback.txt`及`final-database.tsv`。
- 绑定935→940，证明870→875，恰好新增五项；原未激活65不变，策略仍15；1481和3289账号状态未变。失败准备单按项目Asia/Shanghai存储时区比较已过期，留作技术证据；三份成功确认单及命令审计回执保留，未直接删库中审计。
- 截图：`create-draft.png`、`updated-row.png`、`cleaned-empty-list.png`。

## 最后收尾状态

删除后详情探测曾返回500（空决策审计拒绝），并非删除失败，业务行已不存在。已将不存在/删除对象改为明确AccessDenied，避免没有对象事实时伪造允许决定；NativeDemoMissingRowTest及9项后端定向回归通过。此前IDEA不可操作导致的最终加载阻塞已于下述实际复验解除。正向CRUD及数据清理记录保留。


前端另修正分页Long总数序列化为字符串与严格Number校验不一致的问题，接受规范十进制安全整数，仍拒绝前导零、科学计数和超过安全精度的值；相应API测试已加入。

独立运行时展示回读200：actor1481、policyEpoch15，仅9572/9573/9574/9577四项conditional操作，导航revision25；生成、clear和导出未选中，见`navigation-final-readback.txt`。已尝试激活和重新显示同一IDEA项目，菜单仍不可读取（-1719），未用替代服务绕过最后复验。

## 最终重启复验完成（2026-10-31 16:03，上海时间）

用户恢复窗口后，工具重启原IDEA dev DEBUG，于16:02:37启动完成；真实部署仍为tiny_web、dev DEBUG、策略15。部署记录为`restart-final-runtime.json`，源码SHA256与已回归版本一致。

真实Session先核对GET /sys/users/current=200、主体1481、PLATFORM，再读取已删除对象2：GET /demo/export-usage/2=403、code40301、detail为Current published owned demo row required，证明命中缺失对象拒绝而非未登录或来源缺失；不再误报500。traceId `c674ff835223bbddb798fb1183cc9516`，requestId `6bad2b72ef634bb7afed163d8e97e8e9`。完整证据见`post-delete-final-refusal.txt`。

独立列表200、total0、rows空；当前按钮投影仍只有新增/修改/删除/查看四项，导航revision25、策略15。真实页面空列表截图为`restart-final-empty-list.png`。数据库只读复核为演示数据0、绑定940、证明875、旧未激活65，1481和3289启用状态及内置标志未变，见`restart-final-database.tsv`。

本轮仅重启、正常密码登录及只读复验，没有重新补权、发布策略、写业务数据、修改账号或认证因子。正式专用测试范围授权按原要求保留。`verification.json`已标记最终受控拒绝验证通过，验收收尾完成。
