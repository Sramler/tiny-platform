# 授权文档统一入口

> 文档治理状态：生效的文档职责与读取契约；分支：`sb4`；更新：2026-11-02。
> 最终演进目标：PBAC。目标、现有实现、实际验收与历史记录分开；不因文档收敛声明业务已全部完成。

## 1. 默认只读三份短文

1. [当前授权基线](./TINY_PLATFORM_AUTHORIZATION_MODEL.md)：来源、执行、资源、数据与安全配置边界。
2. [状态与验收索引](./TINY_PLATFORM_AUTHORIZATION_TASK_LIST.md)：当前未闭环项及最近已验证切片，实施状态唯一入口。
3. 涉及开发时读[执行入口](./TINY_PLATFORM_AUTHORIZATION_EXECUTION_ENTRY.md)：HTTP与最终对象检查、可信端口及草稿/手动提交。

需要改变授权语义时，按对应章节读[PBAC目标设计](./TINY_PLATFORM_PBAC_TARGET_DESIGN.md)；需要实施规格时按卡读[PBAC直接演进任务卡](./TINY_PLATFORM_PBAC_IMPLEMENTATION_TASK_CARDS.md)。禁止为一个局部问题默认读完整历史或全部专题。

## 2. 按任务选择专题

- [分层摘要](./TINY_PLATFORM_AUTHORIZATION_LAYERED_MODEL.md)：资源展示、业务许可、数据执行与授予治理。
- [PBAC 表结构复杂度评审与上手地图](./TINY_PLATFORM_PBAC_SCHEMA_COMPLEXITY_REVIEW.md)：70 张 `pbac_` 表按域拆解、读路径仅 2 张表、L0–L5 分层；静态盘点，不改变运行时语义。
- [授权域标准化 / 规范化评审](./TINY_PLATFORM_AUTHORIZATION_STANDARDIZATION_REVIEW.md)：对照 NIST / XACML / Zanzibar / OWASP / RFC 9700 / NN-g，按架构 · 产品 UX · 测试给出成熟度与差距清单；外部对照评审，不构成实施授权。
- [权限标识](./TINY_PLATFORM_PERMISSION_IDENTIFIER_SPEC.md)：标识规范。
- [Session/Bearer](./TINY_PLATFORM_SESSION_BEARER_AUTH_MATRIX.md)：认证来源与M4读写边界。
- [API覆盖](./TINY_PLATFORM_API_ENDPOINT_GUARD_COVERAGE.md)：登记与覆盖证据，不等于全部业务授权。
- [租户治理](./TINY_PLATFORM_TENANT_GOVERNANCE.md)：资格、生命周期和平台边界。
- [Workforce派生授权](./TINY_PLATFORM_WORKFORCE_DERIVED_AUTHORIZATION.md)：仅相关人员来源场景；不作为直接授权全局前置。
- [模块化DDD](./TINY_PLATFORM_MODULAR_DDD_REFACTOR.md)：模块与依赖边界。
- [测试手册](./TINY_PLATFORM_TESTING_PLAYBOOK.md)、[BFF集群](../deploy/bff/README.md)：环境与验证；不能互相替代对象/撤权验收。

## 3. 历史不进入默认上下文

旧Scope/DataScope阶段设计、Phase1/2、已收敛迁移过程及早期PBAC日志已归档到[历史目录](./history/authorization/20261102/README.md)。原路径保留短跳转，完整正文及摘要仍可追溯；不是可直接重放的操作指令。

[实施证据入口](./TINY_PLATFORM_PBAC_IMPLEMENTATION_EVIDENCE.md)只导航，不堆叠新日志。[后续工作入口](./TINY_PLATFORM_AUTHORIZATION_NEXT_PHASE_AND_IMPROVEMENTS.md)不另建路线图。`PERMISSION_REFACTOR_*.md`等其余旧资料保留历史标记，不作为当前设计依据。

## 4. 冲突与维护

- 应如何设计：PBAC目标及适用认证/租户契约；自动规则唯一源`.agent/src/**`。
- 当前怎样运行：对应版本源码、有效迁移与可复现测试；与文档不符要登记差异，不把存在的代码当作正确性证明。
- 做到哪一步：只更新任务清单，链接专题验收；没有实际证据保持未验证，不以归档消除待办。
- 新过程写专题验收，主文只保留最终行为、仍有的限制与证据链接；后续结论取代旧结论时同步移除相反待办，不再追加多轮相互矛盾的“当前状态”。
- 历史按需搜索标题和片段，不默认全读；业务对象/模板与BIP评审不是新增实施授权。

## 5. 校验

`python3 scripts/platform/verify-pbac-doc-contract.py`检查职责、链接和已知冲突；`bash scripts/platform/verify-authorization-doc-current-state-drift.sh`为启发式提醒，均不能证明运行安全。
