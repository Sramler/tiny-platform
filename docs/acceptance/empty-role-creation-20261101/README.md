# 平台／租户空角色创建验收（2026-11-01）

状态：实施、定向回归、原IDEA dev DEBUG实际启动、平台与租户真实页面创建／回读／清理通过。

## 改动及边界

移除RoleInitialNavigation源码和只验证四个固定节点的旧测试，删除JdbcRoleDefinitions新建分支的固定导航查询、四节点插入、初始导航修订写入及initialNavigationKeys审计附加字段。角色定义与最终PBAC、作用域、原始认证事实、提交期限和创建审计保持。新角色没有导航、业务权限、成员或授权来源；创建后走现有“展示与业务授权”。无导航修订记录按既有契约读取0，首次明确授权时再建立修订。

存量角色导航、业务权限及成员没有迁移或撤销。没有新增模板初始化入口，也没有把默认四路径搬到另一份配置。新建表单说明空角色语义，成功提示引导继续显式授权。POM增量清理退休源码／测试编译类，结构测试证明旧类不能加载。

规则源93原四节点默认条款已替换，AGENTS补充高频契约；通过正式构建同步cursor生成物并校验一致性，没有手改生成物。

## 自动化验证

后端47项通过（backend-tests.log、tests.json），失败／跳过0：公共创建链路分别验证PLATFORM／TENANT仅写角色定义及审计；真实最终PDP拒绝时不插入；修改已有角色不读取或重写导航／权限／成员；现有显示授权完整父链、条件、撤销、组合命令和HTTP错误处理回归通过。

前端24项通过（frontend-tests.log），包括新建说明、不隐式加载或替换成员／权限、创建调用及既有导航协议。原role API用例对既有permissionGrantWriteForbiddenLocally第三参数的断言落后于实现，本轮仅同步测试预期，没有更改授权请求行为。

应用类型检查vue-tsc --noEmit -p tsconfig.app.json通过；规则构建及validate通过（rules-validation.log）。RoleInitialNavigation及旧测试的target编译残留为0。

## 本机真实验收

使用原IDEA dev DEBUG（PID95594）、实际tiny_web及5173前端。真实SpringLiquibase确认无待执行迁移，见runtime-startup.txt。本轮没有DDL、直接改库写入、角色分配、额外授权或账号修改。

平台：现有主体1481创建ROLE_EMPTY_ACCEPT_PLATFORM，生成角色4189，POST /sys/roles返回201；详情、导航授权和业务权限读取均200，导航revision="0"、selectedKeys=[]、permissions=[]。

租户：使用用户明确指定的default/admin现有会话，主体1、租户1；没有补账号、成员资格或权限。创建ROLE_EMPTY_ACCEPT_TENANT，生成角色4188，返回201；详情、导航授权、业务权限及成员读取均200，revision="0"、selectedKeys=[]、permissions=[]、members=[]。

两侧实际进入“展示与业务授权”抽屉，未勾选或保存任何授权。数据库只读核验两角色的navigation_count、permission_count、assignment_count全为0。截图：platform-create.png、tenant-create.png、platform-explicit-authorization.png、tenant-explicit-authorization.png。创建截图为清理后重新打开并取消的表单预览，准确展示最终空角色说明；创建和回读回执以两个result.json为准。

最初带数字的专用标识被现有前端格式校验拦截、没有提交；改用符合现有规范的标识后实际创建。未借此扩大本轮到标识规范重构。平台成员接口不作为租户成员接口的替代：平台无成员以真实库关系计数证明。

## 清理与存量保护

两角色均通过页面正常删除确认及DELETE接口清理，返回204。cleanup.txt核验role、navigation、revision、permission、assignment五类残留全部0；四条创建／删除PBAC_MUTATION审计保留，ID1510236、1510526、1511478、1511687（mutation-audit.txt），创建审计没有initialNavigationKeys。

role-baseline.json与after-fingerprints.json共12组指纹完全一致，覆盖账号、存量角色、导航、修订、成员、角色权限、授权来源、条件及操作／基础能力配置。自增ID和必要审计不回滚。发布版本仍17、PENDING提案0。现有正式授权与账号信息保持不变。
