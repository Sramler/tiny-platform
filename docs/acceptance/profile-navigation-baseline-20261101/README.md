# 个人中心／个人设置403：自服务来源投影修复（2026-11-01）

状态：代码、回归、原IDEA dev DEBUG启动及平台／租户真实页面与接口验收通过。

## 原因

原default/admin（主体1、租户1）的角色21、4075均已显式选择个人页3、个人中心12和个人设置13；三个资源启用且父链完整。个人中心要求system:self:profile:read，个人设置还要求system:self:credential:read、system:self:totp:read，动作均启用，SELF_SERVICE/TENANT基线也启用。

MenuTransaction.navigationSources只读取角色授权来源；MenuTransaction上下文仅合并NAVIGATION基线，所以PbacMenuNavigation依赖评估没有看到账号自服务基线提供的来源和允许策略。已选择的页面因此被菜单投影过滤，前端正常执行菜单路由守卫后返回“当前服务端菜单未开放此页面”。不是角色缺少展示选择，也不是本次创建空角色撤销了旧授权。

## 最小修复

在既有NAVIGATION事务、账号资格／原始凭据围栏和当前发布策略之内，读取当前作用域SELF_SERVICE持久配置，只取请求依赖中已启用配置覆盖的动作，合并对应来源及有效策略供依赖投影使用。NavigationSources携带同一次读取编译的bundle，PbacMenuNavigation对这些来源使用该bundle评估。

没有按/profile路径特判，没有Java默认业务权限，没有前端白名单或路由豁免，没有数据库补权或重启补导航。显式导航完整父链检查、页面最终导航PEP、源期限和事务提交校验保持。自服务基线关闭或未覆盖动作时不产生基线来源；发布的DENY及平台约束继续拒绝；对象条件保留CONDITIONAL，展示结果不代替实际接口的对象授权。

此修复针对菜单依赖投影，不宣称其它展示投影或全部业务入口均已重新审计。

## 自动化验证

后端48项通过（backend-tests.log、tests.json），失败／跳过0。新增MenuSelfServiceProjectionTest共12项覆盖PLATFORM/TENANT两作用域下启用、关闭、显式拒绝、平台约束、未知对象条件及无关业务动作不获权；保留原导航父链、显式选择、角色展示授权、相关事实期限等回归。

前端路由22项通过（frontend-tests.log），个人页面无服务端菜单时仍403，未登录仍进入登录流程；没有放开前端判断。

## 真实运行验收

原IDEA dev DEBUG PID383，于11:48:51完成启动；真实SpringLiquibase确认无待执行迁移（runtime-startup.txt），未新增结构或授权迁移。原5173前端及实际tiny_web。

平台主体1481：菜单投影200，含/profile、/profile/center、/profile/setting；两个页面均实际渲染。/self/identity/profile、/self/identity/credential、/self/identity/totp均200。

租户主体1、租户1：同样三条菜单正确返回，两个页面实际渲染，三个自服务读取接口均200。重启后用户本人完成既有登录TOTP，未绑定、解绑或关闭认证因子，未将其混同于业务二次验证。

结构化证据：platform-acceptance.json、tenant-acceptance.json。截图：platform-center.png、platform-setting.png、tenant-center.png、tenant-setting.png；实际检查了租户个人中心截图，资料已加载，未停在骨架或错误页。

## 数据及范围

before-fingerprints.json和after-fingerprints.json十二组完全相同，覆盖账号、角色、导航选择／修订、成员、业务权限、来源／条件和基线／动作配置。不修改账号资料、密码或授权，没有测试资源需清理；正常登录与访问审计保留。最终自服务读写仍由各原接口独立执行PBAC和安全协议。本轮只验收读取，不宣称资料保存或密码变更验收。
