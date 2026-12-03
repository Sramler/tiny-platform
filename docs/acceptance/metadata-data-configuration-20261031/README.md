# Metadata 客户配置数据化验收

日期：2026-10-31。原 IDEA dev DEBUG、前端5173、实际 tiny_web。

## 实现范围

79个 Metadata 收敛为业务执行点、对象事实及属性类型契约，411个业务动作、520个执行点映射和4组24条账号基线规则由数据库配置提供；10个业务模块提供唯一执行契约。移除集中重复权限目录和Java账号基线允许规则，缺失或冲突配置拒绝加载，不保留Java运行时兜底。冻结JSON仅供不可变正式迁移，不作为运行时配置回退。

配置读取、提案及独立审批复用原正式流程，当前修订号、摘要、策略版本和双方原始来源证明在发布事务内复核。对象鉴权、显式拒绝、原始凭据协议和并发撤权检查保留。受已有来源引用的动作重映射、扩大租户模板适用范围仍须专用转换证明，不能借普通配置发布重新解释历史授权或扩权。

485已由真实SpringLiquibase执行：411动作、520执行点、4基线头、24规则，账号与既有授权不变。迁移回执及真实启动见 after-migration-database.tsv、runtime-migration-startup.txt。

## 真实正式发布与恢复

管理员1481与独立审批人3289的实际会话分别确认。双方通过正式页面完成以下两次发布，没有新增角色权限、复活旧来源或修改账号：

- 关闭测试：提案 a642dbab-d705-4c6b-8649-469e42c3e3f4，201提交、204批准，发布版本16。仅关闭 SELF_SERVICE/PLATFORM，基线修订2；头像接口403，当前身份200。
- 恢复：提案 e85661ee-3f89-4cee-b6a5-8aa610be9983，201提交、204批准，发布版本17。原规则恢复启用，基线修订3；头像接口204，PENDING=0。
- 两次生效之间没有重启，证明数据配置被真实执行链消费。不可变回执见 publication-receipts.tsv；细节见 runtime-acceptance.json。
- 未登记执行点提案400，原页面和草稿保留，未新增提案；管理员直接批准接口403。原DEBUG退出后已恢复原调试配置（PID18064），再次确认审批人3289直接提交403；旧基线revision1提交409、草稿保留。版本17、提案总数6、PENDING0，拒绝请求未新增提案。
- before-publication-fingerprints.json 与 after-restoration-fingerprints.json逐项完全相同：账号、角色权限、来源、条件、业务动作/执行点及基线规则语义/启用状态均恢复。只保留正式迁移、发布历史和审计回执。

## 测试与实际发现的修复

- 后端118项定向回归通过，tests.json。随后HTTP快照读取改动另有定向测试通过，/tmp/metadata-http-snapshot-tests.log。
- 前端90项定向测试通过，vue-tsc无错误。提案/审批可处理写错误留在原表单，401/作用域失效/二次验证仍按统一安全流程处理，不自动重放。
- 执行配置按当前事务固定不可变快照；完整HTTP路由校验一次捕获目录，避免每条路由重复读取配置头。真实请求性能恢复；没有缓存授权结论或对象事实。见runtime-route-snapshot-reload.txt。
- 源码守卫、冻结种子等价检查、规则生成校验通过；离线工具的可执行自检与未提供输入的缺口见offline-tool-compatibility.md。

## 截图

- configuration-rejection-draft-preserved.png：400拒绝后原草稿保留。
- independent-review-before-off.png：独立审批人审阅关闭提案。
- restored-published-version.png：恢复发布后的页面。
- stale-configuration-draft-preserved.png：409配置冲突后保留草稿。
- resource-api-after-restoration.png：重启后资源管理API页签。

最终状态：版本17、原配置已恢复、待审批0。恢复原DEBUG后资源管理四页签逐项打开成功；页签/按钮和API列表接口均200。最终指纹final-fingerprints.json与测试前完全一致。
