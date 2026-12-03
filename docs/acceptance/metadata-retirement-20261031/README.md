# Metadata 配置类完整退休

日期：2026-10-31。本记录接续上一轮配置数据化；上一轮79类仍保留，只能证明数据化，不能证明类退休。

## 本轮实际删除

- 删除 application.pbac 下79个独立Metadata类，包括权限查询转发、属性常量和重复契约容器，没有新建79个Contract替身。
- 原10个业务模块Provider直接提供唯一可执行点、对象类型和可信事实类型；客户权限映射、基线规则和安全配置仍由已迁移的数据库仓储读取。类型契约不签发授权，不提供Java默认允许。
- 调用者直接读取配置注册表；执行所需事实在实际业务执行处构造。完整多点组校验、对象PEP、显式拒绝、并发撤权及凭据协议保留。
- NativeAuthenticationProtocolMetadata合并现有DefaultSecurityConfig，保留精确27项认证协议；NumberingInvocationMetadata合入已有NumberingFacade.Invocation审计值，原字段验证及core线程上下文不变。
- 必要载体/角色约束枚举成为真正业务领域值；幂等Kind/View、工作流Family/Phase并入已有命令/查询模型，工作流家族从当前完整执行点解析，不再维护重复静态权限目录。
- 固定81个退休类型清单：retired-types.txt。构建限定清理旧class及内部类，不删除无关target，不允许旧源码、引用或编译类回流。

## 交叉复核及真实发现的修复

501个字面点逐一核对原资源/类型，其余16个调度循环点与3个策略发布点保留，合计520点、411动作、80模块。直接模块查询替代重复模块重建。

- 租户资料只抽取原12个业务字段，配对Present辅助标志不成为新业务字段。
- 租户初始化多点合并时保留原有确定选择顺序。
- 实际启动发现工作流Deployment/Model查询误用创建类型契约，已改为各自准确list契约；补充真实SQL Bindings初始化、身份查询、调度查询及平台/租户导出数据集隔离测试，不以schema union放宽检查。

## 验证

退休门禁见retirement-guard.txt，逐点等价见provider-equivalence.txt，最终测试见tests.json/backend-tests.log。80模块已完成源码及测试编译；规则源重新生成并校验，见rules-build.log、rules-validate.log。

51份离线脚本Java编译通过；两个历史只读codec桥改显式实际schema及审核摘要输入，退休写入口仍拒绝使用，不执行写库。详见offline-script-compatibility.md。

## 最终实际验收

最终201项测试全部通过，0失败/错误/跳过。原IDEA dev DEBUG PID27014真实启动，SpringLiquibase确认数据库已是最新，无本轮额外数据迁移。

四个资源管理页签逐项打开；页签/按钮及API列表、API11和按钮330受控详情均200，本人头像204，当前身份1481。发布版本保持17、PENDING0，未发布额外策略或重新授权。

before-runtime-fingerprints.json与after-runtime-fingerprints.json八项逐项完全一致，账号18、角色权限940、授权来源875、执行配置411动作/520点及4组24规则语义保持不变；没有修改账号或扩大权限。

运行证据见runtime-startup.txt、runtime-acceptance.json及resource-management-final.png。本轮没有进行新增/修改/删除账号或资源的写入验收；配置发布/恢复的证据仍属于前一轮metadata-data-configuration-20261031，不将其冒充本轮写入。

## 打包与交付残留检查

最终Maven package通过，检查72个项目JAR，81个退休类型及内部类残留为0；见artifact-retirement.json。最终源与编译类退休门禁通过，独立Metadata.java文件数为0。规则生成物与源一致；51份维护脚本最终javac通过，未执行历史写工具。
