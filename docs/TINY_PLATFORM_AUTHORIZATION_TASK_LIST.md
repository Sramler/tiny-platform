# 授权实施状态与验收索引

> 文档治理状态：当前实施状态唯一入口；分支：`sb4`；更新：2026-11-19（六项验收与 479 来源状态）。
> 各状态以对应验收窗口为准；历史版本、数量和测试结果不自动代表当前运行态。
> 语义：[PBAC目标](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)；实现：[授权基线](./TINY_PLATFORM_AUTHORIZATION_MODEL.md)；规格：[PBAC实施任务卡](./TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md)。

## 1. 当前优先级与未闭环边界

1. **现有资源与授权闭环优先**：逐业务核查入口/动作关联、授予生效、撤销、对象条件和直接API行为；已有切片成功不等于所有业务已验收。
2. **数据权限配置与字段执行**：角色数据条件及授予上限仍需统一可读配置体验；可信属性不是业务字段目录。通用行×字段组合、输出/写入/导出及跨角色反例尚不能认定全量闭环。
3. **全量一致性和部署**：逐动作预算/一致性等级、主业务集群切换、故障/冷热容量和多节点撤权仍需对应交付制品证据；旧集群切片不能替代当前验收。
4. **保留已明确的限制**：TOTP生命周期本轮未对个人账号实际变更因子；本人改密仅记录，不新增授权。平台专用短期分配自然到期已实测，但不外推租户、多节点或后台委托，也不把验证回执到期当成角色来源到期。
5. **业务对象/模板/AI**：当前为设计讨论，不是已批准实施或授权闭环的新前置。先按实际场景补必要执行映射，避免扩展为整套业务建模平台。

上述未闭环不是断言已有越权；修复必须由可复现代码/运行证据支持，不能靠重复补权或直接激活旧来源。

## 2. 最近已验证切片（按主题读，不默认读取全过程）

- **六项授权收敛（约定的业务授权范围已验收并清理）**：交付库已验证审批锁、自然到期与精确撤销、真实页面保存及拒绝保留草稿、后台拒绝停止重试及后续任务发布。未来生效及停用分配撤销、原委托手动恢复及实际发布的证据来自隔离 MySQL。字段权限另行记账，旧 dev 历史任务未用于恢复实测。当前状态、限制、场景和证据统一见[总验收记录](./acceptance/authorization-six-items-20261110/README.md)。

- **编辑动作与共享命令授权收敛（按钮/API受限生命周期已验收）**：编辑专用读取复用原编辑动作，独立查看保持独立；多命令关联显式选执行点，角色闭包与二次验证按该动作解析。HTTP 使用标准 `AuthorizationManager`，资源对象事务使用 `verify`，其他业务复用同一 `PbacExecutionService`。507/508 已经真实启动执行；API 页面保存回读/恢复、无权403、错执行点400、旧草稿409保留均通过。经两次明确有限授权，专用主体分别完成按钮及API资源“仅编辑、无独立查看”的页面保存回读、越界403；撤编辑后原会话仍200、编辑读写403、独立查看200。审批27/28、29/30完成分配与撤销；测试角色清空停用、测试账号软删除、测试按钮删除、API原值恢复，既存账号和授权未变。该结果不代表全产品409动作均已完成真实验收。见[本轮记录](./acceptance/configured-action-authorization-20261109/README.md)。
- **资源业务权限与接口关联语义**：定义表单与业务权限独立维护，关联显式表达用途、当前动作及独立前置，角色范围同步区分；505真实迁移、专用页面关联/业务权限保存回读与拒绝保草稿已通过，测试资源已清理。后续已按正式流程补齐仅主体1481的按钮配置读取权，实际保存回读、409拒绝保草稿和清理通过；506完成965条历史关联分类及归档，见[补齐验收](./acceptance/resource-action-relations-closure-20261106/README.md)。真实428与新增角色授权本轮未执行。见[本轮记录](./acceptance/resource-action-relations-20261106/README.md)，不将映射一致外推为全部复合命令执行覆盖。
- **全动作契约、锁范围及字典展示**：525安装执行点中456点已核对HTTP契约；1607条启用API行=1585条一致、2条认证协议、20条非运行模板，未审及不一致均0。512修复72条API/120项要求，513/514真实迁移后配置修订6、策略epoch17。423项锁/契约回归与真实MySQL12项分别保留证据；字典三页签已正式补齐既有展示选择并实际验收，未增业务权。916/920有限行政处置及原命令幂等重放均200，唯一回执3/4；两轮正式来源经独立审批和撤销清理，01:05:08已无残留，未延长原01:19:39截止。同会话撤权后两命令403，保留结果和占用，未改账号或复活旧来源。结构一致不外推所有业务生命周期，见[当前记录](./acceptance/configured-action-authorization-20261109/all-actions/README.md)。
- **正式来源统一生效**：479/480迁移及API编辑、保存回读、冲突回滚已有真实验证；原 65 条未激活来源均已复核并维持未激活。逐项处置与租户 7 冻结前置见[总验收记录](./acceptance/authorization-six-items-20261110/README.md#479-原-65-条未激活来源复核总账)。见[来源复核](./acceptance/grant-policy-convergence-20261027/inactive-source-lineage-review.md)和[历史追溯](./acceptance/grant-policy-convergence-20261027/first-publication-source-trace.md)。
- **角色分配生效范围**：四条分配链统一接收人资格、继承闭包、来源证明及手动确认；见[角色分配](./acceptance/role-assignment-effects-20261028/README.md)。
- **资源编辑/关联**：页签按钮读取编辑、页面/按钮API关联与表格选择器见[按钮编辑](./acceptance/ui-action-edit-20261028/README.md)、[资源关联](./acceptance/resource-relations-20261028/README.md)、[接口选择](./acceptance/api-table-picker-20261029/README.md)。范围以各记录为准。
- **HTTP执行点一致性**：快照核对最终执行点，见[验收](./acceptance/http-execution-point-validation-20261030/README.md)。
- **审批型角色纯撤销**：允许、无权限拒绝及混合变更原子性见[撤销验收](./acceptance/tenant-role-revocation-20261030/README.md)。
- **局部认证入口及固定门禁**：统一显式资源配置，见[执行一致性](./acceptance/authorization-execution-consistency-20261031/README.md)、[历史TOTP条件迁移](./acceptance/legacy-totp-resource-security-20261031/README.md)。
- **整域锁收敛**：主体继承闭包、分页返回对象、唯一性/拓扑和动作锚点已收敛，追加角色约束、组织、编号及五类工作流查询的当前读复核。423项定向回归含12项真实MySQL只读/回滚案例，真实Session读取另验；非空与空范围、并发证据边界见[本轮记录](./acceptance/configured-action-authorization-20261109/all-actions/full-goal-lock-review.md)，历史[首轮记录](./acceptance/remaining-local-lock-scope-20261031/README.md)保留，不外推所有模块竞争。
- **受保护账号编辑提示**：服务端对象提示与前端字段只读，见[编辑展示](./acceptance/identity-edit-presentation-20261031/README.md)；不替代最终鉴权。
- **授予上限及后台委托**：正式子集允许、越界/混合回滚、变更/撤销，以及后台验证配置恢复与清理见[收尾验收](./acceptance/grant-and-generation-closure-20261031/README.md)；规则定义见[上限配置](./acceptance/grant-authority-limits-20261031/README.md)。
- **管理员普通账号治理及测试身份清理**：见[账号治理](./acceptance/platform-account-administration-20261031/README.md)，不重开临时授权。
- **Metadata数据化及退休**：485迁移、正式配置发布/恢复与独立类删除分别见[配置迁移](./acceptance/metadata-data-configuration-20261031/README.md)、[完整退休](./acceptance/metadata-retirement-20261031/README.md)。前一阶段“保留Metadata”已被后一记录取代。
- **角色基础设施与授权入口**：见[角色收敛](./acceptance/role-authorization-consolidation-20261031/README.md)、[公共对象与结构化配置](./acceptance/authorization-entry-simplification-20261101/README.md)。公共端口接入不代表所有模块均已迁移。
- **创建空角色**：平台/租户真实创建、读取与清理通过；不再自动补四节点导航，见[验收](./acceptance/empty-role-creation-20261101/README.md)。
- **个人中心/设置**：导航基线、状态展示、登录历史及会话本人隔离见[导航](./acceptance/profile-navigation-baseline-20261101/README.md)、[因子状态](./acceptance/totp-status-presentation-20261101/README.md)、[租户登录历史](./acceptance/tenant-self-login-history-20261101/README.md)、[本人功能复核](./acceptance/self-functions-review-20261102/README.md)。
- **TOTP生命周期附加验证**：固定近期门禁退役、显式配置与通用挑战接入见[记录](./acceptance/totp-configured-lifecycle-20261101/README.md)；该记录不宣称个人因子真实写入完成。

## 3. PBAC规格卡状态摘要

以下是实现/证据覆盖摘要，完整规格与依赖仍在[任务卡](./TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md)。不沿用旧阶段默认完成，不以旧记录中PID、epoch或计数表示当前运行状态。

- **PBAC-01**：入口及动作目录已有盘点；逐动作契约、完整覆盖与预算验收仍需当前工件证据。
- **PBAC-02**：动作/执行点/可信事实已统一配置与校验，独立Metadata退役；完整当前准入矩阵未据此关闭。
- **PBAC-03**：角色、继承、来源生效与分配已多轮收敛；未来人员关系派生授权另按对应模型治理。
- **PBAC-04**：策略内核及SQL子集已有测试和业务切片；全场景对象/字段/查询一致性待逐项验收。
- **PBAC-05**：本地正式发布与独立审批已有记录；主集群首次发行及故障恢复需独立证据。
- **PBAC-06**：旧运行链退役门禁保留；全入口及异步边界不可仅由源码扫描认定完成。
- **PBAC-07**：平台治理、独立审批及角色授权已有实际切片；当前来源与对象条件继续重验。
- **PBAC-08**：查询、对象写与复合边界已集成；字段能力和完整业务矩阵不外推。
- **PBAC-09**：有限委托、多阶段验证及用户/工作负载策略已实现；真实生成切片不代表全部异步任务。
- **PBAC-10**：展示投影、草稿保护及手动提交已有验收；全页面依赖和动态失效须当前UI工件验证。
- **PBAC-11**：历史容量/双节点证据保留；正式资源预算、故障及冷热矩阵不认定全量完成。
- **PBAC-12**：真实来源转换及前向修复已有证据；不重复转换、不激活无证明历史来源。
- **PBAC-13**：本地原IDEA/Vite实际业务切片持续验收；主业务集群全范围切换未据现有记录关闭。
- **PBAC-14**：风险事实与显式资源验证已接入；登录MFA、凭据协议与业务附加验证分开。未配置不预选方式或期限，旧事实只按适用策略依赖约束。

## 4. 完成证据要求

G0–G6与S01–S22的定义只在[PBAC目标](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)维护。完整场景仍需逐项记录代码 SHA（脏工作区需注明）、命令、环境、结果及工件；不能把注册匹配、页面可见或测试数量当作全量业务通过。

新增验收只在`docs/acceptance/<专题>/`保存过程与回执，本清单保留一条状态和边界链接；旧问题被后续验收关闭后，移除本清单相反的待办。验收文件中的时间、失败和真实清理证据不追改。

本轮[资源使用与角色授权验收](./acceptance/resource-role-lifecycle-20261104/README.md)分别记录资源登记、组合授权、受限主体执行和清理结果。
角色 1040 的展示入口、业务权限、对象范围及运行时核对见[角色 1040 逐项审计](./acceptance/role-1040-resource-audit/README.md)。

## 历史

[归档前完整正文](./history/authorization/20261102/TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)包含旧阶段任务和多轮日志，仅追溯时读取；早期整套Workforce前置、旧DataScope与固定导航不作为当前待办。

全部内置角色的职责、来源、关联及本轮修复状态见[内置角色全量审计](./acceptance/builtin-role-audit/README.md)；正式迁移与每个角色的真实会话覆盖以该记录为准，不从配置读取成功外推。
